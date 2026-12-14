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
$probeQuestion = switch ($configuredSpaceId) {
    3 { '黑盒测试' }
    2 { '问题定义' }
    default { '订票' }
}
Write-Host "[检查] 实际检索 ${probeQuestion}（spaceId=$configuredSpaceId），等待评分模型首次加载 ..."
$body = @{ question=$probeQuestion; entities=@($probeQuestion); historyEntities=@(); historyMessages=@(); relation=$null; spaceId=$configuredSpaceId; topK=200 } | ConvertTo-Json -Compress
try {
    $result = Invoke-RestMethod -Method Post -Uri ($baseUrl + '/api/knowledge/retrieve') -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec $TimeoutSeconds
} catch {
    $errRecord = $_
    $statusCode = ''
    $rawDetail = ''
    try {
        if ($errRecord.Exception.Response) {
            if ($errRecord.Exception.Response.StatusCode) {
                $statusCode = [string][int]$errRecord.Exception.Response.StatusCode
            }
            $respStream = $errRecord.Exception.Response.GetResponseStream()
            if ($respStream) {
                if ($respStream.CanSeek) { [void]$respStream.Seek(0, [IO.SeekOrigin]::Begin) }
                $reader = New-Object System.IO.StreamReader($respStream, [Text.Encoding]::UTF8)
                try { $rawDetail = $reader.ReadToEnd() } finally { $reader.Dispose() }
            }
        }
    } catch { }
    if ([string]::IsNullOrWhiteSpace($rawDetail) -and $errRecord.ErrorDetails -and $errRecord.ErrorDetails.Message) {
        $rawDetail = [string]$errRecord.ErrorDetails.Message
    }
    $parsedDetail = ''
    if (-not [string]::IsNullOrWhiteSpace($rawDetail)) {
        try {
            $parsedJson = $rawDetail | ConvertFrom-Json -ErrorAction Stop
            if ($parsedJson.detail) { $parsedDetail = [string]$parsedJson.detail }
            elseif ($parsedJson.message) { $parsedDetail = [string]$parsedJson.message }
        } catch {
            $parsedDetail = $rawDetail.Trim()
        }
    }
    if ([string]::IsNullOrWhiteSpace($parsedDetail)) {
        $parsedDetail = [string]$errRecord.Exception.Message
    }
    $httpSummary = if ($statusCode) { "HTTP ${statusCode}：${parsedDetail}" } else { $parsedDetail }
    throw "Python Bridge 存活，但真实图谱检索失败（$httpSummary）。可能是 NebulaGraph 会话超时或服务重启导致旧连接失效；请重启 python-knowledge-bridge/run.ps1 或重新运行一键启动脚本自动恢复。详情见 logs/python-bridge.err.log。"
}
if (-not $result.hasEvidence -or @($result.triples).Count -eq 0) {
    throw "未检索到 ${probeQuestion}（spaceId=$configuredSpaceId）的知识证据，请检查图空间；不报告启动成功。"
}
Write-Host ("[图谱检索就绪] ${probeQuestion}（spaceId=$configuredSpaceId）返回 " + @($result.triples).Count + ' 条三元组。')
