[CmdletBinding()]
param([switch]$KeepElasticsearch)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\', '/')
$projectRootNormalized = $projectRoot.Replace('/', '\')
$manifest = Join-Path $projectRoot 'logs/runtime-processes.json'
$esComposeFile = Join-Path $projectRoot 'deploy/compose.es.local.yml'
$esHomeNeedle = if (-not [string]::IsNullOrWhiteSpace($env:ELASTICSEARCH_HOME)) { $env:ELASTICSEARCH_HOME } else { 'D:\develop\Elasticsearch' }
$allProcesses = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)
$ownedIds = [System.Collections.Generic.HashSet[int]]::new()
$keptEntries = [System.Collections.Generic.List[object]]::new()
function Test-PathMatch([string]$CommandLine, [string]$Needle) {
    if ([string]::IsNullOrEmpty($CommandLine) -or [string]::IsNullOrEmpty($Needle)) { return $false }
    return ($CommandLine.Replace('/', '\').IndexOf($Needle.Replace('/', '\'), [StringComparison]::OrdinalIgnoreCase) -ge 0)
}
if (Test-Path -LiteralPath $manifest) {
    try {
        $parsedManifest = ConvertFrom-Json -InputObject (Get-Content -LiteralPath $manifest -Raw)
        $manifestItems = if ($parsedManifest -is [System.Array]) { $parsedManifest } elseif ($null -ne $parsedManifest) { @($parsedManifest) } else { @() }
        foreach ($entry in $manifestItems) {
            if (-not $entry.Id -or -not $entry.StartedAtUtc) { continue }
            $process = $allProcesses | Where-Object ProcessId -eq $entry.Id | Select-Object -First 1
            if ($process -and $process.CreationDate) {
                $expected = [DateTime]::Parse($entry.StartedAtUtc).ToUniversalTime()
                $actual = $process.CreationDate.ToUniversalTime()
                if ([Math]::Abs(($actual - $expected).TotalSeconds) -lt 3) {
                    if ($KeepElasticsearch -and $entry.Name -eq 'elasticsearch') {
                        $keptEntries.Add($entry)
                    } else {
                        [void]$ownedIds.Add([int]$entry.Id)
                    }
                }
            }
        }
    } catch { }
}
foreach ($process in $allProcesses) {
    if ($process.Name -in @('java.exe','node.exe','cmd.exe') -and (Test-PathMatch $process.CommandLine $projectRootNormalized)) {
        [void]$ownedIds.Add([int]$process.ProcessId)
    }
}
$byPid = @{}
foreach ($p in $allProcesses) { $byPid[[int]$p.ProcessId] = $p }
foreach ($port in @(5173, 8080, 8081, 8082)) {
    foreach ($conn in @(Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue)) {
        $owner = $byPid[[int]$conn.OwningProcess]
        if ($owner -and (Test-PathMatch $owner.CommandLine $projectRootNormalized)) {
            [void]$ownedIds.Add([int]$conn.OwningProcess)
        }
    }
}
if (-not $KeepElasticsearch) {
    foreach ($conn in @(Get-NetTCPConnection -State Listen -LocalPort 9200 -ErrorAction SilentlyContinue)) {
        $owner = $byPid[[int]$conn.OwningProcess]
        if ($owner -and $owner.CommandLine -and
            $owner.CommandLine.IndexOf('org.elasticsearch.bootstrap.Elasticsearch', [StringComparison]::OrdinalIgnoreCase) -ge 0 -and
            (Test-PathMatch $owner.CommandLine $esHomeNeedle)) {
            [void]$ownedIds.Add([int]$conn.OwningProcess)
        }
    }
}
do {
    $added = $false
    foreach ($process in $allProcesses) {
        if ($ownedIds.Contains([int]$process.ParentProcessId) -and -not $ownedIds.Contains([int]$process.ProcessId)) { [void]$ownedIds.Add([int]$process.ProcessId); $added=$true }
    }
} while ($added)
foreach ($processId in $ownedIds) { Stop-Process -Id $processId -Force -ErrorAction SilentlyContinue }
if ($KeepElasticsearch -and $keptEntries.Count -gt 0) {
    ConvertTo-Json -InputObject @($keptEntries.ToArray()) -Depth 4 | Set-Content -LiteralPath $manifest -Encoding UTF8
} elseif (Test-Path -LiteralPath $manifest) {
    Remove-Item -LiteralPath $manifest -Force -ErrorAction SilentlyContinue
}
if (-not $KeepElasticsearch -and (Test-Path -LiteralPath $esComposeFile)) {
    $dockerCmd = Get-Command docker.exe -ErrorAction SilentlyContinue
    $dockerExe = if ($dockerCmd) { $dockerCmd.Source } else { Join-Path $env:ProgramFiles 'Docker/Docker/resources/bin/docker.exe' }
    if (Test-Path -LiteralPath $dockerExe) {
        $previousPreference = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            $osType = ((& $dockerExe info --format '{{.OSType}}' 2>$null) -join '').Trim()
            if ($LASTEXITCODE -eq 0 -and $osType -eq 'linux') {
                $esCid = ((& $dockerExe compose -p slp-es -f $esComposeFile ps --quiet elasticsearch 2>$null) -join '').Trim()
                if ($LASTEXITCODE -eq 0 -and -not [string]::IsNullOrWhiteSpace($esCid)) {
                    Write-Output 'Stopping Docker Elasticsearch (slp-es)...'
                    & $dockerExe compose -p slp-es -f $esComposeFile stop elasticsearch | Out-Null
                    if ($LASTEXITCODE -eq 0) { Write-Output 'Stopped Docker Elasticsearch (slp-es); data volume preserved.' }
                }
            }
        } finally { $ErrorActionPreference = $previousPreference }
    }
}
Write-Output ("Stopped " + $ownedIds.Count + ' project processes.')
