# Regression: a successful launcher must leave the actual read-only graph retrieval usable.
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$parentDir = Split-Path -Parent $projectRoot
$launcher = @(
    (Join-Path $parentDir '本地项目脚本\一键启动学习平台.bat'),
    (Join-Path $parentDir '本地启动脚本\一键启动学习平台.bat'),
    (Join-Path $parentDir '一键启动学习平台.bat')
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $launcher) { throw "Missing one-click launcher under $parentDir" }
& $launcher -NoPause
if ($LASTEXITCODE -ne 0) { throw "One-click launcher failed with exit code $LASTEXITCODE" }
$configuredSpaceId = 1
foreach ($line in Get-Content -LiteralPath (Join-Path $projectRoot '.env.local')) {
    if ($line -match '^\s*(?:PYTHON_KNOWLEDGE_SPACE_ID|NEBULA_SPACE_ID)\s*=\s*(\d+)\s*$') {
        $configuredSpaceId = [int]$matches[1]
    }
    elseif ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
    }
}
$probeEntity = if ($configuredSpaceId -eq 2) { '订票' } else { '需求分析' }
$body = @{ question=$probeEntity; entities=@($probeEntity); historyEntities=@(); historyMessages=@(); spaceId=$configuredSpaceId; topK=200 } | ConvertTo-Json -Compress
$result = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8999/api/knowledge/retrieve' -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 30
if (-not $result.hasEvidence -or @($result.triples).Count -eq 0) { throw 'Launcher returned without usable software-engineering graph evidence.' }
Write-Output ("PASS: launcher left real graph retrieval ready (spaceId=$configuredSpaceId); triples=" + @($result.triples).Count)
$suffix = [Guid]::NewGuid().ToString('N').Substring(0, 12)
$registerBody = @{username="readiness_$suffix"; password=('test_' + [Guid]::NewGuid().ToString('N')); displayName='Readiness Check'} | ConvertTo-Json -Compress
$login = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:5173/api/auth/register' -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($registerBody))
try {
    $query = [Uri]::EscapeDataString($probeEntity)
    $graph = Invoke-RestMethod -Uri ('http://127.0.0.1:5173/api/knowledge/graph?entity=' + $query) -Headers @{Authorization='Bearer ' + $login.accessToken} -TimeoutSec 30
    if (-not $graph.available -or @($graph.edges).Count -eq 0) { throw 'Frontend graph URL returned no real edges.' }
    Write-Output ('PASS: frontend graph URL status=200; nodes=' + @($graph.nodes).Count + '; edges=' + @($graph.edges).Count)
} finally {
    $logoutBody = @{refreshToken=$login.refreshToken} | ConvertTo-Json -Compress
    Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:5173/api/auth/logout' -ContentType 'application/json' -Body $logoutBody | Out-Null
}
