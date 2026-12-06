$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\', '/')
$projectRootNormalized = $projectRoot.Replace('/', '\')
$manifest = Join-Path $projectRoot 'logs/runtime-processes.json'
$allProcesses = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)
$ownedIds = [System.Collections.Generic.HashSet[int]]::new()
function Test-PathMatch([string]$CommandLine, [string]$Needle) {
    if ([string]::IsNullOrEmpty($CommandLine) -or [string]::IsNullOrEmpty($Needle)) { return $false }
    return ($CommandLine.Replace('/', '\').IndexOf($Needle, [StringComparison]::OrdinalIgnoreCase) -ge 0)
}
if (Test-Path -LiteralPath $manifest) {
    try {
        foreach ($entry in @(Get-Content -LiteralPath $manifest -Raw | ConvertFrom-Json)) {
            if (-not $entry.Id -or -not $entry.StartedAtUtc) { continue }
            $process = $allProcesses | Where-Object ProcessId -eq $entry.Id | Select-Object -First 1
            if ($process -and $process.CreationDate) {
                $expected = [DateTime]::Parse($entry.StartedAtUtc).ToUniversalTime()
                $actual = $process.CreationDate.ToUniversalTime()
                if ([Math]::Abs(($actual - $expected).TotalSeconds) -lt 3) { [void]$ownedIds.Add([int]$entry.Id) }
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
do {
    $added = $false
    foreach ($process in $allProcesses) {
        if ($ownedIds.Contains([int]$process.ParentProcessId) -and -not $ownedIds.Contains([int]$process.ProcessId)) { [void]$ownedIds.Add([int]$process.ProcessId); $added=$true }
    }
} while ($added)
foreach ($processId in $ownedIds) { Stop-Process -Id $processId -Force -ErrorAction SilentlyContinue }
if (Test-Path -LiteralPath $manifest) { Remove-Item -LiteralPath $manifest -Force -ErrorAction SilentlyContinue }
Write-Output ("Stopped " + $ownedIds.Count + ' project processes.')
