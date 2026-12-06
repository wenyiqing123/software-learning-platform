$ErrorActionPreference = "Stop"

$envFile = Join-Path (Split-Path -Parent $PSScriptRoot) ".env.local"
if (Test-Path -LiteralPath $envFile) {
    foreach ($line in Get-Content -LiteralPath $envFile -Encoding UTF8) {
        if ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
            $key = $matches[1]
            $value = $matches[2]
            if (-not [Environment]::GetEnvironmentVariable($key, 'Process') -and -not [string]::IsNullOrWhiteSpace($value)) {
                [Environment]::SetEnvironmentVariable($key, $value, 'Process')
            }
        }
    }
}

$env:BRIDGE_GRAPH_ROOT = $PSScriptRoot
$env:SCORING_MODEL_PATH = (Resolve-Path "$PSScriptRoot\models\scoring-model").Path

$localVenvScripts = Join-Path $PSScriptRoot ".venv\Scripts"
$pythonExe = Join-Path $localVenvScripts "python.exe"
$uvicornCmd = Join-Path $localVenvScripts "uvicorn.exe"

Set-Location $PSScriptRoot
if (Test-Path -LiteralPath $pythonExe) {
    & $pythonExe -m uvicorn app:app --host 127.0.0.1 --port 8999
} elseif (Test-Path -LiteralPath $uvicornCmd) {
    & $uvicornCmd app:app --host 127.0.0.1 --port 8999
} else {
    uvicorn app:app --host 127.0.0.1 --port 8999
}
