[CmdletBinding()]
param(
    [string[]]$Services = @('learning-service', 'ai-service', 'learning-gateway'),
    [switch]$SkipBuild,
    [switch]$DryRun,
    [int]$StartupTimeoutSeconds = 90
)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$envFile = Join-Path $projectRoot '.env.local'
$logDirectory = Join-Path $projectRoot 'logs'
$manifestPath = Join-Path $logDirectory 'runtime-processes.json'

$serviceMap = @{
    'learning-service' = 8081
    'ai-service'       = 8082
    'learning-gateway' = 8080
}

$targets = @()
foreach ($name in $Services) {
    $trimmed = $name.Trim()
    if (-not $serviceMap.ContainsKey($trimmed)) {
        throw "Unknown backend service: $trimmed. Allowed: $($serviceMap.Keys -join ', ')"
    }
    $targets += @{ Name = $trimmed; Port = $serviceMap[$trimmed] }
}

function Get-ProjectPortOwner([int]$Port) {
    $rootNormalized = $projectRoot.Replace('/', '\')
    $listeners = @(Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue)
    foreach ($ownerId in @($listeners | Select-Object -ExpandProperty OwningProcess -Unique)) {
        $owner = Get-CimInstance Win32_Process -Filter "ProcessId=$ownerId" -ErrorAction SilentlyContinue
        if ($owner -and $owner.CommandLine -and $owner.CommandLine.Replace('/', '\').IndexOf($rootNormalized, [StringComparison]::OrdinalIgnoreCase) -ge 0) {
            return $ownerId
        }
    }
    return $null
}

function Test-LocalPort([int]$Port) {
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $pending = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        return ($pending.AsyncWaitHandle.WaitOne(400) -and $client.Connected)
    } catch { return $false } finally { $client.Dispose() }
}

function Wait-Endpoint([string]$Url, [string]$Name, [System.Diagnostics.Process]$Process = $null) {
    $deadline = [DateTime]::UtcNow.AddSeconds($StartupTimeoutSeconds)
    do {
        if ($null -ne $Process) {
            $Process.Refresh()
            if ($Process.HasExited) { throw "$Name exited during startup. Inspect logs/$Name.err.log." }
        }
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 2
            if ($response.StatusCode -eq 200) { Write-Host "$Name is ready."; return }
        } catch { }
        Start-Sleep -Milliseconds 500
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "$Name did not become healthy at $Url. Inspect logs/$Name.out.log."
}

$modulesArg = ($targets | ForEach-Object { $_.Name }) -join ','
Write-Host "[rebuild-backend] Project root : $projectRoot"
Write-Host "[rebuild-backend] Target modules: $modulesArg (Docker/Bridge/Vite untouched)"

$stopPlan = @()
foreach ($svc in $targets) {
    $ownerId = Get-ProjectPortOwner -Port $svc.Port
    if ($ownerId) {
        $stopPlan += @{ Name = $svc.Name; Port = $svc.Port; Pid = $ownerId }
        Write-Host "[rebuild-backend] Found project $($svc.Name) on port $($svc.Port) (PID $ownerId)."
    } elseif (Test-LocalPort -Port $svc.Port) {
        throw "Port $($svc.Port) is occupied by another application outside $projectRoot. Refusing to stop it."
    } else {
        Write-Host "[rebuild-backend] $($svc.Name) (port $($svc.Port)) is not currently listening."
    }
}

if ($DryRun) {
    Write-Host "[rebuild-backend] DryRun plan:"
    Write-Host "  1. Stop project PIDs: $(if ($stopPlan.Count) { ($stopPlan | ForEach-Object { "$($_.Name):$($_.Pid)" }) -join ', ' } else { 'none' })"
    if (-not $SkipBuild) {
        Write-Host "  2. Run: mvn -f backend/pom.xml -pl $modulesArg -am `"-DskipTests`" package"
    } else {
        Write-Host "  2. SkipBuild enabled (no Maven packaging)."
    }
    Write-Host "  3. Restart $($targets.Count) service(s) and probe /actuator/health."
    exit 0
}

if (-not (Test-Path -LiteralPath $envFile)) { throw 'Create .env.local from .env.example first.' }
foreach ($line in Get-Content -LiteralPath $envFile) {
    if ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
        $val = $matches[2]
        if ([string]::IsNullOrWhiteSpace($val)) { $val = $null }
        [Environment]::SetEnvironmentVariable($matches[1], $val, 'Process')
    }
}
$jdkDirectory = if ($env:JAVA21_HOME) { $env:JAVA21_HOME } else { 'D:/develop/Java/temurin-21/jdk-21.0.13+9' }
$javaExecutable = Join-Path $jdkDirectory 'bin/java.exe'
if (-not (Test-Path -LiteralPath $javaExecutable)) { throw "JDK 21 not found: $jdkDirectory" }
$env:JAVA_HOME = $jdkDirectory
$env:PATH = "$jdkDirectory/bin;$env:PATH"

foreach ($item in $stopPlan) {
    Write-Host "Stopping project $($item.Name) (PID $($item.Pid))..."
    Stop-Process -Id $item.Pid -Force -ErrorAction SilentlyContinue
}
if ($stopPlan.Count -gt 0) { Start-Sleep -Seconds 2 }

if (-not $SkipBuild) {
    & mvn -f (Join-Path $projectRoot 'backend/pom.xml') -pl $modulesArg -am '-DskipTests' package
    if ($LASTEXITCODE -ne 0) { throw 'Incremental backend packaging failed.' }
}

New-Item -ItemType Directory -Path $logDirectory -Force | Out-Null
$existingEntries = @()
if (Test-Path -LiteralPath $manifestPath) {
    $rawManifest = Get-Content -LiteralPath $manifestPath -Raw
    if ($rawManifest) {
        $targetNames = @($targets | ForEach-Object { $_.Name })
        foreach ($entry in ($rawManifest | ConvertFrom-Json)) {
            if ($targetNames -notcontains $entry.Name) { $existingEntries += $entry }
        }
    }
}

$started = @()
foreach ($svc in $targets) {
    $jar = Join-Path $projectRoot ('backend/' + $svc.Name + '/target/' + $svc.Name + '-0.1.0-SNAPSHOT.jar')
    if (-not (Test-Path -LiteralPath $jar)) { throw "Missing JAR: $jar" }
    $proc = Start-Process -FilePath $javaExecutable -ArgumentList @('-jar', ('"' + $jar + '"')) `
        -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput (Join-Path $logDirectory ($svc.Name + '.out.log')) `
        -RedirectStandardError (Join-Path $logDirectory ($svc.Name + '.err.log'))
    $started += @{ Id = $proc.Id; Name = $svc.Name; StartedAtUtc = $proc.StartTime.ToUniversalTime().ToString('o') }
    $url = 'http://127.0.0.1:' + $svc.Port + '/actuator/health'
    Wait-Endpoint -Url $url -Name $svc.Name -Process $proc
}

$merged = @($existingEntries) + @($started)
ConvertTo-Json -InputObject $merged -Depth 4 | Set-Content -LiteralPath $manifestPath -Encoding UTF8
Write-Host "[rebuild-backend] Completed successfully."
