[CmdletBinding()]
param(
    [Uri]$BridgeBaseUrl = 'http://127.0.0.1:8999',
    [ValidateRange(1,240)][int]$TimeoutSeconds = 90
)
$ErrorActionPreference = 'Stop'
if (-not $BridgeBaseUrl.IsLoopback -or $BridgeBaseUrl.Scheme -ne 'http') {
    throw '图谱启动检查只允许本机 HTTP Bridge 地址。'
}
$baseUrl = $BridgeBaseUrl.AbsoluteUri.TrimEnd('/')
try {
    $health = Invoke-RestMethod -Uri ($baseUrl + '/health') -TimeoutSec 5
} catch {
    throw 'Python Bridge 未启动或健康检查失败，请运行 python-knowledge-bridge/run.ps1 启动项目内置服务。'
}
if ($health.status -ne 'UP') { throw 'Python Bridge 未就绪。' }
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$envFile = Join-Path $projectRoot '.env.local'
$configuredSpaceId = 1
if (Test-Path -LiteralPath $envFile) {
    foreach ($line in Get-Content -LiteralPath $envFile -Encoding UTF8) {
        if ($line -match '^\s*(?:PYTHON_KNOWLEDGE_SPACE_ID|NEBULA_SPACE_ID)\s*=\s*(\d+)\s*$') {
            $configuredSpaceId = [int]$matches[1]
        }
    }
}
$probeQuestion = if ($configuredSpaceId -eq 2) { '订票' } else { '需求分析' }
Write-Host "[检查] 实际检索 ${probeQuestion}（spaceId=$configuredSpaceId），等待评分模型首次加载 ..."
$body = @{ question=$probeQuestion; entities=@($probeQuestion); historyEntities=@(); historyMessages=@(); relation=$null; spaceId=$configuredSpaceId; topK=200 } | ConvertTo-Json -Compress
try {
    $result = Invoke-RestMethod -Method Post -Uri ($baseUrl + '/api/knowledge/retrieve') -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec $TimeoutSeconds
} catch {
    throw 'Python Bridge 存活，但真实图谱检索失败。NebulaGraph 重启后旧客户端可能失效；请重启 python-knowledge-bridge/run.ps1 后再双击启动。详情见 logs/python-bridge.err.log。'
}
if (-not $result.hasEvidence -or @($result.triples).Count -eq 0) {
    throw "未检索到 ${probeQuestion}（spaceId=$configuredSpaceId）的知识证据，请检查图空间；不报告启动成功。"
}
Write-Host ("[图谱检索就绪] ${probeQuestion}（spaceId=$configuredSpaceId）返回 " + @($result.triples).Count + ' 条三元组。')
