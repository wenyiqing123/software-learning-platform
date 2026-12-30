[CmdletBinding()]
param(
    [ValidateSet('status', 'reindex', 'export-ndjson', 'import-ndjson')]
    [string]$Action = 'status',
    [string]$EnvFile = '.env.local',
    [string]$SnapshotFile = 'logs/es-snapshots/slp_longtext_v1.ndjson',
    [string]$ApiBaseUrl = 'http://127.0.0.1:8080',
    [string]$AdminToken = '',
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

function Read-DotEnv([string]$Path) {
    $map = @{}
    if (-not (Test-Path -LiteralPath $Path)) { return $map }
    foreach ($line in Get-Content -LiteralPath $Path -Encoding UTF8) {
        if ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
            $map[$matches[1]] = $matches[2]
        }
    }
    return $map
}

$resolvedEnvPath = if ([System.IO.Path]::IsPathRooted($EnvFile)) { $EnvFile } else { Join-Path $projectRoot $EnvFile }
$envMap = Read-DotEnv -Path $resolvedEnvPath

function Get-Cfg([string]$Key, [string]$DefaultVal) {
    $procVal = [Environment]::GetEnvironmentVariable($Key, 'Process')
    if (-not [string]::IsNullOrWhiteSpace($procVal)) { return $procVal }
    if ($envMap.ContainsKey($Key) -and -not [string]::IsNullOrWhiteSpace($envMap[$Key])) { return $envMap[$Key] }
    return $DefaultVal
}

$esEnabled = Get-Cfg 'ELASTICSEARCH_ENABLED' 'false'
$esUri = (Get-Cfg 'ELASTICSEARCH_URIS' 'http://127.0.0.1:9200').TrimEnd('/')
$esUser = Get-Cfg 'ELASTICSEARCH_USERNAME' ''
$esPass = Get-Cfg 'ELASTICSEARCH_PASSWORD' ''
$esApiKey = Get-Cfg 'ELASTICSEARCH_API_KEY' ''
$esCa = Get-Cfg 'ELASTICSEARCH_CA_CERT_PATH' ''
$esIndex = Get-Cfg 'ELASTICSEARCH_INDEX' 'slp_longtext_v1'
$resolvedSnapshot = if ([System.IO.Path]::IsPathRooted($SnapshotFile)) { $SnapshotFile } else { Join-Path $projectRoot $SnapshotFile }

Write-Host "[sync-es-index] Action   : $Action"
Write-Host "[sync-es-index] EnvFile  : $resolvedEnvPath"
Write-Host "[sync-es-index] Enabled  : $esEnabled"
Write-Host "[sync-es-index] Target   : $esUri/$esIndex"
if ($Action -in @('export-ndjson', 'import-ndjson')) {
    Write-Host "[sync-es-index] Snapshot : $resolvedSnapshot"
}
if ($esCa) {
    Write-Host "[sync-es-index] CA Cert  : $esCa (exists=$(Test-Path -LiteralPath $esCa))"
}

if ($DryRun) {
    Write-Host "[sync-es-index] DryRun enabled - no network requests or writes executed."
    exit 0
}

function Invoke-EsCurl([string]$Method, [string]$Path, [string]$BodyFile = '') {
    $args = @('-sS', '--fail-with-body', '-X', $Method)
    if ($esCa -and (Test-Path -LiteralPath $esCa)) {
        $args += @('--cacert', $esCa)
    }
    if ($esApiKey) {
        $args += @('-H', "Authorization: ApiKey $esApiKey")
    } elseif ($esUser) {
        $args += @('-u', "${esUser}:${esPass}")
    }
    if ($BodyFile) {
        $args += @('-H', 'Content-Type: application/x-ndjson', '--data-binary', "@$BodyFile")
    }
    $args += "$esUri$Path"
    $output = & curl.exe @args
    if ($LASTEXITCODE -ne 0) {
        throw "curl.exe failed ($LASTEXITCODE) for $Method $Path : $output"
    }
    return $output
}

switch ($Action) {
    'status' {
        $health = Invoke-EsCurl 'GET' '/_cluster/health'
        Write-Host "[sync-es-index] Cluster health: $health"
        try {
            $count = Invoke-EsCurl 'GET' "/$esIndex/_count"
            Write-Host "[sync-es-index] Index count ($esIndex): $count"
        } catch {
            Write-Host "[sync-es-index] Index $esIndex not yet created or unreachable."
        }
    }
    'reindex' {
        $headers = @{}
        if ($AdminToken) {
            $headers['Authorization'] = "Bearer $AdminToken"
        } else {
            throw 'Please pass -AdminToken <JWT> for admin /api/admin/search/reindex.'
        }
        $resp = Invoke-RestMethod -Method Post -Uri "$($ApiBaseUrl.TrimEnd('/'))/api/admin/search/reindex" -Headers $headers -TimeoutSec 120
        Write-Host ("[sync-es-index] Reindex completed: " + ($resp | ConvertTo-Json -Compress))
    }
    'export-ndjson' {
        $snapDir = Split-Path -Parent $resolvedSnapshot
        New-Item -ItemType Directory -Path $snapDir -Force | Out-Null
        $lines = [System.Collections.Generic.List[string]]::new()
        $searchAfter = $null
        $exported = 0
        do {
            $bodyObj = @{
                size = 200
                sort = @(@{ docId = 'asc' })
            }
            if ($null -ne $searchAfter) {
                $bodyObj['search_after'] = $searchAfter
            }
            $tmpReq = [System.IO.Path]::GetTempFileName()
            try {
                [System.IO.File]::WriteAllText($tmpReq, ($bodyObj | ConvertTo-Json -Depth 5 -Compress), [System.Text.Encoding]::UTF8)
                $curlArgs = @('-sS', '--fail-with-body', '-X', 'POST', '-H', 'Content-Type: application/json', '--data-binary', "@$tmpReq")
                if ($esCa -and (Test-Path -LiteralPath $esCa)) { $curlArgs += @('--cacert', $esCa) }
                if ($esApiKey) { $curlArgs += @('-H', "Authorization: ApiKey $esApiKey") }
                elseif ($esUser) { $curlArgs += @('-u', "${esUser}:${esPass}") }
                $curlArgs += "$esUri/$esIndex/_search"
                $raw = & curl.exe @curlArgs
                if ($LASTEXITCODE -ne 0) { throw "Export query failed: $raw" }
                $parsed = $raw | ConvertFrom-Json
                $hits = @($parsed.hits.hits)
                if ($hits.Count -eq 0) { break }
                foreach ($hit in $hits) {
                    $meta = (@{ index = @{ _index = $esIndex; _id = $hit._id } } | ConvertTo-Json -Compress)
                    $src = ($hit._source | ConvertTo-Json -Depth 12 -Compress)
                    $lines.Add($meta)
                    $lines.Add($src)
                    $exported++
                }
                $searchAfter = $hits[$hits.Count - 1].sort
            } finally {
                Remove-Item -LiteralPath $tmpReq -Force -ErrorAction SilentlyContinue
            }
        } while ($true)
        [System.IO.File]::WriteAllLines($resolvedSnapshot, $lines, [System.Text.UTF8Encoding]::new($false))
        Write-Host "[sync-es-index] Exported $exported document(s) to $resolvedSnapshot"
    }
    'import-ndjson' {
        if (-not (Test-Path -LiteralPath $resolvedSnapshot)) {
            throw "Snapshot file not found: $resolvedSnapshot"
        }
        $bulkResp = Invoke-EsCurl 'POST' '/_bulk?refresh=wait_for' $resolvedSnapshot
        $bulkJson = $bulkResp | ConvertFrom-Json
        if ($bulkJson.errors) {
            throw "[sync-es-index] Bulk import reported errors. Check snapshot and target index mapping."
        }
        $imported = @($bulkJson.items).Count
        Write-Host "[sync-es-index] Imported $imported document(s) into $esUri/$esIndex"
    }
}
