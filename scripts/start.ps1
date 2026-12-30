[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$ReuseRunning,
    [switch]$QwenMatrixForThisRun,
    [switch]$WithElasticsearch,
    [ValidateSet('Auto', 'Local', 'Docker')]
    [string]$ElasticsearchMode = 'Auto',
    [int]$StartupTimeoutSeconds = 90
)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$envFile = Join-Path $projectRoot '.env.local'
$logDirectory = Join-Path $projectRoot 'logs'
$manifestPath = Join-Path $logDirectory 'runtime-processes.json'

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
            if ($Process.HasExited) { throw "$Name exited during startup. Inspect logs/$Name.err.log and logs/$Name.out.log." }
        }
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 2
            if ($response.StatusCode -eq 200) { Write-Host "$Name is ready."; return }
        } catch { }
        Start-Sleep -Milliseconds 500
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "$Name did not become healthy at $Url. Inspect logs/$Name.out.log."
}
function Assert-ProjectPort([int]$Port) {
    $rootNormalized = $projectRoot.Replace('/', '\')
    $listeners = @(Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue)
    $isProject = $false
    foreach ($ownerId in @($listeners | Select-Object -ExpandProperty OwningProcess -Unique)) {
        $owner = Get-CimInstance Win32_Process -Filter "ProcessId=$ownerId" -ErrorAction SilentlyContinue
        if ($owner -and $owner.CommandLine -and $owner.CommandLine.Replace('/', '\').IndexOf($rootNormalized, [StringComparison]::OrdinalIgnoreCase) -ge 0) {
            $isProject = $true
        }
    }
    if (-not $isProject) { throw "Port $Port is occupied by another application. No process was stopped." }
}
function Test-QwenMatrixActive {
    try {
        $health = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/ai/matrix-health' -TimeoutSec 5
        return [bool]($health.status -eq 'UP' -and $health.qwenMatrixEnabled -and $health.qwenMatrixConfigured -and
            $health.qwenMatrixBaseModel -eq 'qwen35-base' -and $health.qwenMatrixAdapterModel -eq 'qwen35-ranked-lora')
    } catch { return $false }
}

# Check frontend first. Repeated one-click launches reuse this project's running processes.
$runningPorts = [System.Collections.Generic.HashSet[int]]::new()
foreach ($port in @(5173, 8081, 8082, 8080)) {
    if (Test-LocalPort $port) {
        if (-not $ReuseRunning) { throw "Port $port is occupied. Use -ReuseRunning to reuse this project's healthy services." }
        Assert-ProjectPort $port
        [void]$runningPorts.Add($port)
        Write-Host "Reusing project listener on port $port."
    }
}
if (-not (Test-Path -LiteralPath $envFile)) { throw 'Create .env.local from .env.example and set local credentials first.' }
foreach ($line in Get-Content -LiteralPath $envFile) {
    if ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
        $value = $matches[2]
        if ([string]::IsNullOrWhiteSpace($value)) { $value = $null }
        [Environment]::SetEnvironmentVariable($matches[1], $value, 'Process')
    }
}
function Get-ElasticsearchPort([string]$Uris) {
    if (-not [string]::IsNullOrWhiteSpace($Uris)) {
        $first = ($Uris -split ',')[0].Trim()
        try {
            $parsed = [Uri]$first
            if ($parsed.Port -gt 0) { return [int]$parsed.Port }
        } catch { }
    }
    return 9200
}
function Resolve-ElasticsearchBaseUri([int]$Port) {
    if (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_URIS)) {
        return (($env:ELASTICSEARCH_URIS -split ',')[0].Trim()).TrimEnd('/')
    }
    return "http://127.0.0.1:$Port"
}
function Invoke-DockerEsCommand([string[]]$Arguments) {
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $output = @(& $script:dockerExe @Arguments 2>&1)
        $code = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previousPreference }
    if ($code -ne 0) {
        throw ('Docker command failed: ' + (($output | ForEach-Object { $_.ToString() }) -join [Environment]::NewLine))
    }
    return @($output | ForEach-Object { $_.ToString() })
}
function Test-ElasticsearchReady([int]$Port) {
    if (-not (Test-LocalPort $Port)) { return $false }
    $baseUri = Resolve-ElasticsearchBaseUri -Port $Port
    $curlArgs = @('-sS', '-o', 'NUL', '-w', '%{http_code}', '--max-time', '3')
    if (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_CA_CERT_PATH) -and (Test-Path -LiteralPath $env:ELASTICSEARCH_CA_CERT_PATH)) {
        $curlArgs += @('--cacert', $env:ELASTICSEARCH_CA_CERT_PATH)
    }
    if (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_API_KEY)) {
        $curlArgs += @('-H', "Authorization: ApiKey $($env:ELASTICSEARCH_API_KEY)")
    } elseif (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_USERNAME) -and -not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_PASSWORD)) {
        $curlArgs += @('-u', "$($env:ELASTICSEARCH_USERNAME):$($env:ELASTICSEARCH_PASSWORD)")
    }
    $curlArgs += "$baseUri/_cluster/health"
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $httpCode = ((& curl.exe @curlArgs 2>$null) -join '').Trim()
        $exitCode = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previousPreference }
    if ($exitCode -eq 0 -and $httpCode -eq '200') { return $true }
    if ($exitCode -eq 0 -and $httpCode -eq '401') {
        Write-Warning "Elasticsearch responded HTTP 401 on $baseUri (check ELASTICSEARCH_PASSWORD / ELASTICSEARCH_API_KEY in .env.local, or pass -ElasticsearchMode Docker)."
        return $true
    }
    return $false
}
function Stop-ProcessTree([int]$RootPid) {
    if ($RootPid -le 0 -or $RootPid -eq $PID) { return }
    $snapshot = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)
    $ids = [System.Collections.Generic.HashSet[int]]::new()
    [void]$ids.Add($RootPid)
    do {
        $added = $false
        foreach ($proc in $snapshot) {
            $procId = [int]$proc.ProcessId
            $parentId = [int]$proc.ParentProcessId
            if ($procId -ne $PID -and $ids.Contains($parentId) -and -not $ids.Contains($procId)) {
                [void]$ids.Add($procId)
                $added = $true
            }
        }
    } while ($added)
    foreach ($id in $ids) { Stop-Process -Id $id -Force -ErrorAction SilentlyContinue }
}
$envEsEnabled = ($env:ELASTICSEARCH_ENABLED -match '^(?i:true|1|yes)$')
$shouldEnsureEs = [bool]($WithElasticsearch -or $envEsEnabled)
$esLocalHome = if (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_HOME)) { $env:ELASTICSEARCH_HOME } else { 'D:\develop\Elasticsearch\elasticsearch-9.5.4' }
$esLocalBat = Join-Path $esLocalHome 'bin\elasticsearch.bat'
$esComposeFile = Join-Path $projectRoot 'deploy/compose.es.local.yml'
$esPort = Get-ElasticsearchPort -Uris $env:ELASTICSEARCH_URIS
$effectiveEsMode = ''
if (-not $shouldEnsureEs) {
    Write-Host 'Elasticsearch is disabled (MySQL fallback active). Pass -WithElasticsearch or set ELASTICSEARCH_ENABLED=true in .env.local to launch it.'
} else {
    if ($ElasticsearchMode -in @('Docker', 'Local')) {
        $effectiveEsMode = $ElasticsearchMode
    } elseif ($envEsEnabled) {
        $isHttpsOrCa = ($env:ELASTICSEARCH_URIS -match '^(?i:https://)') -or (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_CA_CERT_PATH))
        if ($isHttpsOrCa) { $effectiveEsMode = 'Local' }
        elseif (Test-Path -LiteralPath $esComposeFile) { $effectiveEsMode = 'Docker' }
        else { $effectiveEsMode = 'Local' }
    } else {
        $hasLocalCreds = (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_PASSWORD)) -or (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_API_KEY))
        if ($hasLocalCreds -and (Test-Path -LiteralPath $esLocalBat)) { $effectiveEsMode = 'Local' }
        elseif (Test-Path -LiteralPath $esComposeFile) { $effectiveEsMode = 'Docker' }
        else { $effectiveEsMode = 'Local' }
    }
    if ($WithElasticsearch) {
        $env:ELASTICSEARCH_ENABLED = 'true'
        $isDockerHttpAlready = $envEsEnabled -and ($env:ELASTICSEARCH_URIS -match '^(?i:http://)') -and [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_CA_CERT_PATH)
        if ($effectiveEsMode -eq 'Docker' -and -not $isDockerHttpAlready) {
            $env:ELASTICSEARCH_URIS = "http://127.0.0.1:$esPort"
            [Environment]::SetEnvironmentVariable('ELASTICSEARCH_USERNAME', $null, 'Process')
            [Environment]::SetEnvironmentVariable('ELASTICSEARCH_PASSWORD', $null, 'Process')
            [Environment]::SetEnvironmentVariable('ELASTICSEARCH_API_KEY', $null, 'Process')
            [Environment]::SetEnvironmentVariable('ELASTICSEARCH_CA_CERT_PATH', $null, 'Process')
        }
    }
    Write-Host "Elasticsearch enabled for this run (mode=$effectiveEsMode, port=$esPort)."
}
if ($QwenMatrixForThisRun) {
    # Spring reads the ranked.matrix namespace. Keep the persistent .env.local switch untouched.
    $env:RANKED_MATRIX_ENABLED = 'true'
    # The one-click launcher owns the local inference process; do not reuse a stale remote URL.
    $env:RANKED_MODEL_BASE_URL = 'http://127.0.0.1:8998/v1'
    if (-not $env:RANKED_MATRIX_BASE_MODEL_NAME) { $env:RANKED_MATRIX_BASE_MODEL_NAME = 'qwen35-base' }
    if ($runningPorts.Contains(8082) -and -not (Test-QwenMatrixActive)) {
        # A reused AI process may have been started without the matrix flag. Restart only this project's AI process.
        Assert-ProjectPort 8082
        $aiOwner = Get-NetTCPConnection -State Listen -LocalPort 8082 -ErrorAction SilentlyContinue |
            Select-Object -First 1 -ExpandProperty OwningProcess
        $aiProcess = if ($aiOwner) { Get-CimInstance Win32_Process -Filter "ProcessId=$aiOwner" -ErrorAction SilentlyContinue } else { $null }
        if (-not $aiProcess -or -not $aiProcess.CommandLine -or $aiProcess.CommandLine.Replace('/', '\').IndexOf($projectRoot.Replace('/', '\'), [StringComparison]::OrdinalIgnoreCase) -lt 0) {
            throw 'Port 8082 is not owned by this project; refusing to restart it for Qwen matrix.'
        }
        Stop-Process -Id $aiOwner -Force
        Start-Sleep -Seconds 2
        [void]$runningPorts.Remove(8082)
        Write-Host 'Restarting project ai-service with Qwen matrix enabled.'
    }
}
$jdkDirectory = $env:JAVA21_HOME
if (-not $jdkDirectory) { $jdkDirectory = 'D:/develop/Java/temurin-21/jdk-21.0.13+9' }
$javaExecutable = Join-Path $jdkDirectory 'bin/java.exe'
if (-not (Test-Path -LiteralPath $javaExecutable)) { throw "JDK 21 not found: $jdkDirectory" }
foreach ($key in @('MYSQL_USERNAME','MYSQL_PASSWORD','JWT_SECRET','RABBITMQ_USERNAME','RABBITMQ_PASSWORD')) {
    if (-not [Environment]::GetEnvironmentVariable($key, 'Process')) { throw "Missing required local setting: $key" }
}
$env:JAVA_HOME = $jdkDirectory
$env:PATH = "$jdkDirectory/bin;$env:PATH"
New-Item -ItemType Directory -Path $logDirectory -Force | Out-Null
$services = @(
    @{ Name='learning-service'; Port=8081 }, @{ Name='ai-service'; Port=8082 }, @{ Name='learning-gateway'; Port=8080 }
)
$missingServices = @($services | Where-Object { -not $runningPorts.Contains($_.Port) })
if ($missingServices.Count -gt 0 -and -not $SkipBuild) {
    # Package only missing services; Windows may lock JARs belonging to reused JVMs.
    $modules = ($missingServices | ForEach-Object { $_.Name }) -join ','
    & mvn -f (Join-Path $projectRoot 'backend/pom.xml') -pl $modules -am '-DskipTests' package
    if ($LASTEXITCODE -ne 0) { throw 'Backend packaging failed.' }
}
if (-not $runningPorts.Contains(5173) -and -not (Test-Path -LiteralPath (Join-Path $projectRoot 'frontend/node_modules'))) {
    Push-Location (Join-Path $projectRoot 'frontend')
    try { & npm ci; if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed.' } } finally { Pop-Location }
}
$startedProcesses = [System.Collections.Generic.List[object]]::new()
$retainedProcesses = [System.Collections.Generic.List[object]]::new()
if ($ReuseRunning -and (Test-Path -LiteralPath $manifestPath)) {
    $parsedManifest = ConvertFrom-Json -InputObject (Get-Content -LiteralPath $manifestPath -Raw)
    $manifestItems = if ($parsedManifest -is [System.Array]) { $parsedManifest } elseif ($null -ne $parsedManifest) { @($parsedManifest) } else { @() }
    foreach ($entry in $manifestItems) {
        $process = Get-Process -Id $entry.Id -ErrorAction SilentlyContinue
        if ($process -and [Math]::Abs(($process.StartTime.ToUniversalTime() - ([DateTime]$entry.StartedAtUtc).ToUniversalTime()).TotalSeconds) -lt 3) {
            $retainedProcesses.Add($entry)
        }
    }
}
if ($WithElasticsearch -and $runningPorts.Contains(8081)) {
    $retainedLearning = $retainedProcesses | Where-Object { $_.Name -eq 'learning-service' } | Select-Object -First 1
    $matchesEs = ($null -ne $retainedLearning) -and ([bool]$retainedLearning.ElasticsearchEnabled) -and ($retainedLearning.ElasticsearchMode -eq $effectiveEsMode)
    if (-not $matchesEs) {
        Assert-ProjectPort 8081
        $learningOwner = Get-NetTCPConnection -State Listen -LocalPort 8081 -ErrorAction SilentlyContinue |
            Select-Object -First 1 -ExpandProperty OwningProcess
        $learningProcess = if ($learningOwner) { Get-CimInstance Win32_Process -Filter "ProcessId=$learningOwner" -ErrorAction SilentlyContinue } else { $null }
        if (-not $learningProcess -or -not $learningProcess.CommandLine -or $learningProcess.CommandLine.Replace('/', '\').IndexOf($projectRoot.Replace('/', '\'), [StringComparison]::OrdinalIgnoreCase) -lt 0) {
            throw 'Port 8081 is not owned by this project; refusing to restart it for Elasticsearch.'
        }
        Stop-Process -Id $learningOwner -Force
        Start-Sleep -Seconds 2
        [void]$runningPorts.Remove(8081)
        for ($i = $retainedProcesses.Count - 1; $i -ge 0; $i--) {
            if ($retainedProcesses[$i].Name -eq 'learning-service') { $retainedProcesses.RemoveAt($i) }
        }
        Write-Host "Restarting project learning-service with Elasticsearch enabled (mode=$effectiveEsMode)."
    }
}
function Save-RuntimeManifest {
    $entries = @($retainedProcesses.ToArray()) + @($startedProcesses.ToArray())
    ConvertTo-Json -InputObject $entries -Depth 4 | Set-Content -LiteralPath $manifestPath -Encoding UTF8
}
function Ensure-ElasticsearchReady {
    if (-not $shouldEnsureEs) { return }
    $esWaitSeconds = [Math]::Max(90, $StartupTimeoutSeconds)
    if (Test-LocalPort $esPort) {
        if (Test-ElasticsearchReady -Port $esPort) {
            Write-Host "Reusing Elasticsearch listener on port $esPort."
            return
        }
        throw "Port $esPort is occupied by a non-Elasticsearch process. No process was stopped."
    }
    if ($effectiveEsMode -eq 'Docker') {
        if (-not (Test-Path -LiteralPath $esComposeFile)) { throw "Missing Elasticsearch Docker compose file: $esComposeFile" }
        $dockerCmd = Get-Command docker.exe -ErrorAction SilentlyContinue
        $script:dockerExe = if ($dockerCmd) { $dockerCmd.Source } else { Join-Path $env:ProgramFiles 'Docker/Docker/resources/bin/docker.exe' }
        if (-not (Test-Path -LiteralPath $script:dockerExe)) { throw 'Docker CLI not found; cannot start Elasticsearch in Docker mode.' }
        $osType = ((Invoke-DockerEsCommand @('info', '--format', '{{.OSType}}')) -join '').Trim()
        if ($osType -ne 'linux') { throw 'Docker Linux engine is not ready; start Docker Desktop first or pass -ElasticsearchMode Local.' }
        Write-Host "Starting Docker Elasticsearch (slp-es) on port $esPort ..."
        Invoke-DockerEsCommand @('compose', '-p', 'slp-es', '-f', $esComposeFile, 'up', '-d', 'elasticsearch') | ForEach-Object {
            if (-not [string]::IsNullOrWhiteSpace($_)) { Write-Host "  $_" }
        }
        $deadline = [DateTime]::UtcNow.AddSeconds($esWaitSeconds)
        do {
            if (Test-ElasticsearchReady -Port $esPort) { Write-Host 'elasticsearch is ready.'; return }
            Start-Sleep -Seconds 2
        } while ([DateTime]::UtcNow -lt $deadline)
        throw "Docker Elasticsearch did not become healthy on port $esPort within ${esWaitSeconds}s."
    }
    if (-not (Test-Path -LiteralPath $esLocalBat)) { throw "Local Elasticsearch launcher not found: $esLocalBat" }
    Write-Host "Starting local Elasticsearch from $esLocalBat ..."
    $esOutLog = Join-Path $logDirectory 'elasticsearch.out.log'
    $esErrLog = Join-Path $logDirectory 'elasticsearch.err.log'
    $prevEsJavaHome = [Environment]::GetEnvironmentVariable('ES_JAVA_HOME', 'Process')
    try {
        # Let ES 9.5.4 use its bundled OpenJDK instead of project JDK 21.
        [Environment]::SetEnvironmentVariable('ES_JAVA_HOME', $null, 'Process')
        $esProcess = Start-Process -FilePath $env:ComSpec -ArgumentList @('/c', ('"' + $esLocalBat + '"')) -WorkingDirectory $esLocalHome -WindowStyle Hidden -PassThru -RedirectStandardOutput $esOutLog -RedirectStandardError $esErrLog
    } finally {
        [Environment]::SetEnvironmentVariable('ES_JAVA_HOME', $prevEsJavaHome, 'Process')
    }
    $startedProcesses.Add(@{ Id=$esProcess.Id; Name='elasticsearch'; StartedAtUtc=$esProcess.StartTime.ToUniversalTime().ToString('o') })
    Save-RuntimeManifest
    $deadline = [DateTime]::UtcNow.AddSeconds($esWaitSeconds)
    do {
        $esProcess.Refresh()
        if ($esProcess.HasExited) { throw "elasticsearch exited during startup. Inspect logs/elasticsearch.err.log and logs/elasticsearch.out.log." }
        if (Test-ElasticsearchReady -Port $esPort) { Write-Host 'elasticsearch is ready.'; return }
        Start-Sleep -Seconds 2
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Local Elasticsearch did not become healthy on port $esPort within ${esWaitSeconds}s. Inspect logs/elasticsearch.out.log."
}
try {
    Ensure-ElasticsearchReady
    foreach ($service in $services) {
        $url = 'http://127.0.0.1:' + $service.Port + '/actuator/health'
        if ($runningPorts.Contains($service.Port)) { Wait-Endpoint $url $service.Name; continue }
        $jar = Join-Path $projectRoot ('backend/' + $service.Name + '/target/' + $service.Name + '-0.1.0-SNAPSHOT.jar')
        if (-not (Test-Path -LiteralPath $jar)) { throw "Missing packaged JAR: $jar. Run without -SkipBuild." }
        $process = Start-Process -FilePath $javaExecutable -ArgumentList @('-jar', ('"' + $jar + '"')) -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logDirectory ($service.Name + '.out.log')) -RedirectStandardError (Join-Path $logDirectory ($service.Name + '.err.log'))
        $entry = @{ Id=$process.Id; Name=$service.Name; StartedAtUtc=$process.StartTime.ToUniversalTime().ToString('o') }
        if ($service.Name -eq 'learning-service') {
            $entry['ElasticsearchEnabled'] = $shouldEnsureEs
            $entry['ElasticsearchMode'] = $effectiveEsMode
        }
        $startedProcesses.Add($entry)
        Save-RuntimeManifest
        Wait-Endpoint $url $service.Name $process
    }
    if ($runningPorts.Contains(5173)) {
        Wait-Endpoint 'http://127.0.0.1:5173/login' 'frontend'
    } else {
        $frontend = Start-Process -FilePath $env:ComSpec -ArgumentList @('/c', 'npm run dev -- --host 127.0.0.1 --port 5173 --strictPort') -WorkingDirectory (Join-Path $projectRoot 'frontend') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logDirectory 'frontend.out.log') -RedirectStandardError (Join-Path $logDirectory 'frontend.err.log')
        $startedProcesses.Add(@{ Id=$frontend.Id; Name='frontend'; StartedAtUtc=$frontend.StartTime.ToUniversalTime().ToString('o') })
        Save-RuntimeManifest
        Wait-Endpoint 'http://127.0.0.1:5173/login' 'frontend' $frontend
    }
    Save-RuntimeManifest
} catch {
    foreach ($entry in $startedProcesses) { Stop-ProcessTree ([int]$entry.Id) }
    throw
}
Write-Host 'Ready: http://127.0.0.1:5173/login'
if ($QwenMatrixForThisRun) {
    $health = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/ai/matrix-health' -TimeoutSec 10
    if ($health.status -ne 'UP' -or -not $health.qwenMatrixEnabled -or -not $health.qwenMatrixConfigured -or
        $health.qwenMatrixBaseModel -ne 'qwen35-base' -or $health.qwenMatrixAdapterModel -ne 'qwen35-ranked-lora') {
        throw 'Qwen matrix is not active in this AI process. It may be reusing an AI service launched without -QwenMatrixForThisRun.'
    }
    Write-Host 'Qwen 2x3 comparison matrix is enabled in this process only; .env.local was not changed.'
}
if (-not $env:OPENAI_API_KEY) { Write-Warning 'Model is not configured. Configure OPENAI_* for live AI answers.' }
