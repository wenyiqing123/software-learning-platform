# Integration check: run against a healthy local stack. Never stops services.
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$parentDir = Split-Path -Parent $projectRoot
$launcher = @(
    (Join-Path $parentDir '本地项目脚本\一键启动学习平台.bat'),
    (Join-Path $parentDir '本地启动脚本\一键启动学习平台.bat'),
    (Join-Path $projectRoot 'scripts/start.ps1'),
    (Join-Path $parentDir '一键启动学习平台.bat')
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
$ports = @(5173, 8080, 8081, 8082, 8999)
function Get-Listeners {
    $result = @{}
    foreach ($port in $ports) {
        $ids = @(Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique | Sort-Object)
        if ($ids.Count -eq 0) { throw "Local stack prerequisite missing: port $port" }
        $result[$port] = $ids -join ','
    }
    return $result
}
$before = Get-Listeners
& (Join-Path $projectRoot 'scripts/start.ps1') -ReuseRunning -SkipBuild
foreach ($port in $ports) {
    if ((Get-Listeners)[$port] -ne $before[$port]) { throw "Service was unnecessarily restarted on port $port" }
}
Write-Output 'PASS: repeated backend/frontend startup keeps all existing process IDs.'
if (-not $launcher -or -not (Test-Path -LiteralPath $launcher)) { throw "Missing one-click launcher: $launcher" }
& $launcher -NoPause
if ($LASTEXITCODE -ne 0) { throw "One-click launcher failed with exit code $LASTEXITCODE" }
foreach ($port in $ports) {
    if ((Get-Listeners)[$port] -ne $before[$port]) { throw "One-click launcher unnecessarily restarted port $port" }
}
Write-Output 'PASS: one-click startup reuses frontend, backend, and Bridge.'
