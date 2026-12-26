[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$BackupFile,
    [string]$EnvFile = '',
    [switch]$SkipHashCheck,
    [switch]$ConfirmRestore,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\', '/')
$resolvedEnvFile = if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    Join-Path $projectRoot '.env.local'
} else {
    [IO.Path]::GetFullPath($EnvFile)
}
$resolvedBackupFile = [IO.Path]::GetFullPath($BackupFile)

if (-not (Test-Path -LiteralPath $resolvedBackupFile -PathType Leaf)) {
    throw "未找到备份文件：$resolvedBackupFile"
}
if ([IO.Path]::GetExtension($resolvedBackupFile).ToLowerInvariant() -ne '.sql') {
    throw "仅允许还原 .sql 备份文件：$resolvedBackupFile"
}

$fileInfo = Get-Item -LiteralPath $resolvedBackupFile
if ($fileInfo.Length -le 0) {
    throw "备份文件为空：$resolvedBackupFile"
}

$hashFile = "$resolvedBackupFile.sha256"
$actualHash = (Get-FileHash -LiteralPath $resolvedBackupFile -Algorithm SHA256).Hash.ToLowerInvariant()
if (-not $SkipHashCheck) {
    if (-not (Test-Path -LiteralPath $hashFile -PathType Leaf)) {
        throw "缺少校验清单文件 $hashFile；若确需跳过校验，请显式传入 -SkipHashCheck。"
    }
    $rawExpected = (Get-Content -LiteralPath $hashFile -Raw -Encoding ASCII).Trim()
    $expectedHash = ($rawExpected -split '\s+')[0].ToLowerInvariant()
    if ($expectedHash -ne $actualHash) {
        throw "SHA256 校验失败！预期=$expectedHash，实际=$actualHash（已中止还原以保护数据库）。"
    }
}

function Read-DotEnvFile([string]$Path) {
    $map = @{}
    if (-not (Test-Path -LiteralPath $Path)) { return $map }
    foreach ($line in Get-Content -LiteralPath $Path -Encoding UTF8) {
        if ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
            $k = $matches[1].Trim()
            $v = $matches[2].Trim()
            if (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'"))) {
                $v = $v.Substring(1, $v.Length - 2)
            }
            $map[$k] = $v
        }
    }
    return $map
}

function Resolve-ConfigValue([string]$Key, [hashtable]$DotEnv, [string]$DefaultValue = '') {
    $envVal = [Environment]::GetEnvironmentVariable($Key, 'Process')
    if (-not [string]::IsNullOrWhiteSpace($envVal)) { return $envVal }
    if ($DotEnv.ContainsKey($Key) -and -not [string]::IsNullOrWhiteSpace([string]$DotEnv[$Key])) {
        return [string]$DotEnv[$Key]
    }
    return $DefaultValue
}

$dotEnv = Read-DotEnvFile $resolvedEnvFile
$dbHost = Resolve-ConfigValue 'MYSQL_HOST' $dotEnv '127.0.0.1'
$dbPort = Resolve-ConfigValue 'MYSQL_PORT' $dotEnv '3306'
$dbName = Resolve-ConfigValue 'MYSQL_DATABASE' $dotEnv ''
$dbUser = Resolve-ConfigValue 'MYSQL_USERNAME' $dotEnv 'root'
$dbPass = Resolve-ConfigValue 'MYSQL_PASSWORD' $dotEnv ''

if ([string]::IsNullOrWhiteSpace($dbName)) {
    throw "未找到 MYSQL_DATABASE 配置（检查 $resolvedEnvFile 或进程环境变量）。"
}
if ($dbPort -notmatch '^\d+$' -or [int]$dbPort -lt 1 -or [int]$dbPort -gt 65535) {
    throw "MYSQL_PORT 非法：$dbPort"
}
if ($dbName -notmatch '^[A-Za-z0-9_]+$') {
    throw "MYSQL_DATABASE 含非法字符：$dbName"
}

$mysqlCmd = Get-Command 'mysql.exe' -ErrorAction SilentlyContinue
if (-not $mysqlCmd) {
    $mysqlCmd = Get-Command 'mysql' -ErrorAction SilentlyContinue
}
$mysqlExe = if ($mysqlCmd) {
    $mysqlCmd.Source
} else {
    $candidate = Get-ChildItem -Path 'C:\Program Files\MySQL' -Recurse -Filter 'mysql.exe' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($candidate) { $candidate.FullName } else { '' }
}
if ([string]::IsNullOrWhiteSpace($mysqlExe) -or -not (Test-Path -LiteralPath $mysqlExe)) {
    throw '未找到 mysql.exe，请安装 MySQL Client 或将其加入 PATH。'
}

if ($DryRun) {
    Write-Host '[DryRun] MySQL 还原预检通过（未修改数据库）：'
    Write-Host "  - 可执行文件 : $mysqlExe"
    Write-Host "  - 还原目标   : ${dbUser}@${dbHost}:${dbPort}/${dbName}（密码经 MYSQL_PWD 进程级传递，已脱敏）"
    Write-Host "  - 快照文件   : $resolvedBackupFile（$([math]::Round($fileInfo.Length / 1KB, 2)) KB）"
    Write-Host "  - SHA256     : $actualHash（$(if ($SkipHashCheck) { '已跳过校验' } else { '校验一致' })）"
    return
}

if (-not $ConfirmRestore) {
    throw '安全保护：还原操作会覆盖目标数据库内容。请先用 -DryRun 核验，再显式传入 -ConfirmRestore 执行。'
}

$prevPwd = [Environment]::GetEnvironmentVariable('MYSQL_PWD', 'Process')
try {
    if (-not [string]::IsNullOrEmpty($dbPass)) {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $dbPass, 'Process')
    }
    $argsList = @(
        "--host=$dbHost",
        "--port=$dbPort",
        "--user=$dbUser",
        '--default-character-set=utf8mb4',
        $dbName
    )
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $proc = Start-Process -FilePath $mysqlExe -ArgumentList $argsList -NoNewWindow -Wait -PassThru -RedirectStandardInput $resolvedBackupFile
    $sw.Stop()
    if ($proc.ExitCode -ne 0) {
        throw "mysql 还原失败（退出码 $($proc.ExitCode)），请核对日志与备份文件。"
    }
    Write-Host ("[完成] MySQL 快照还原成功：{0} <- {1}（耗时 {2:N2}s）" -f $dbName, (Split-Path -Leaf $resolvedBackupFile), $sw.Elapsed.TotalSeconds) -ForegroundColor Green
} finally {
    if ($null -eq $prevPwd) {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $null, 'Process')
    } else {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $prevPwd, 'Process')
    }
}
