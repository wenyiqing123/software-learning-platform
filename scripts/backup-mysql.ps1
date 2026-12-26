[CmdletBinding()]
param(
    [string]$EnvFile = '',
    [string]$BackupDir = '',
    [int]$KeepLatest = 10,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\', '/')
$resolvedEnvFile = if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    Join-Path $projectRoot '.env.local'
} else {
    [IO.Path]::GetFullPath($EnvFile)
}
$resolvedBackupDir = if ([string]::IsNullOrWhiteSpace($BackupDir)) {
    Join-Path $projectRoot 'logs\mysql-backups'
} else {
    [IO.Path]::GetFullPath($BackupDir)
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
if ($KeepLatest -lt 1) {
    throw "KeepLatest 必须 >= 1，当前：$KeepLatest"
}

$dumpCmd = Get-Command 'mysqldump.exe' -ErrorAction SilentlyContinue
if (-not $dumpCmd) {
    $dumpCmd = Get-Command 'mysqldump' -ErrorAction SilentlyContinue
}
$dumpExe = if ($dumpCmd) {
    $dumpCmd.Source
} else {
    $candidate = Get-ChildItem -Path 'C:\Program Files\MySQL' -Recurse -Filter 'mysqldump.exe' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($candidate) { $candidate.FullName } else { '' }
}
if ([string]::IsNullOrWhiteSpace($dumpExe) -or -not (Test-Path -LiteralPath $dumpExe)) {
    throw '未找到 mysqldump.exe，请安装 MySQL Client 或将其加入 PATH。'
}

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$backupFile = Join-Path $resolvedBackupDir ("${dbName}-${stamp}.sql")
$hashFile = "$backupFile.sha256"

if ($DryRun) {
    Write-Host '[DryRun] MySQL 备份预检通过（未执行导出、未写入文件）：'
    Write-Host "  - 可执行文件 : $dumpExe"
    Write-Host "  - 连接目标   : ${dbUser}@${dbHost}:${dbPort}/${dbName}（密码经 MYSQL_PWD 进程级传递，已脱敏）"
    Write-Host "  - 目标快照   : $backupFile"
    Write-Host "  - 校验清单   : $hashFile"
    Write-Host "  - 保留份数   : 最近 $KeepLatest 份"
    return
}

New-Item -ItemType Directory -Path $resolvedBackupDir -Force | Out-Null
$prevPwd = [Environment]::GetEnvironmentVariable('MYSQL_PWD', 'Process')
$tempFile = "$backupFile.tmp"
try {
    if (-not [string]::IsNullOrEmpty($dbPass)) {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $dbPass, 'Process')
    }
    $argsList = @(
        "--host=$dbHost",
        "--port=$dbPort",
        "--user=$dbUser",
        '--single-transaction',
        '--no-tablespaces',
        '--routines',
        '--triggers',
        '--events',
        '--set-gtid-purged=OFF',
        '--default-character-set=utf8mb4',
        $dbName
    )
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $proc = Start-Process -FilePath $dumpExe -ArgumentList $argsList -NoNewWindow -Wait -PassThru -RedirectStandardOutput $tempFile
    $sw.Stop()
    if ($proc.ExitCode -ne 0) {
        Remove-Item -LiteralPath $tempFile -Force -ErrorAction SilentlyContinue
        throw "mysqldump 执行失败（退出码 $($proc.ExitCode)），请核对 MySQL 服务与凭据。"
    }
    $fileInfo = Get-Item -LiteralPath $tempFile
    if ($fileInfo.Length -le 0) {
        Remove-Item -LiteralPath $tempFile -Force -ErrorAction SilentlyContinue
        throw '生成的备份文件为空，已取消保存。'
    }
    Move-Item -LiteralPath $tempFile -Destination $backupFile -Force
    $hash = (Get-FileHash -LiteralPath $backupFile -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $(Split-Path -Leaf $backupFile)" | Set-Content -LiteralPath $hashFile -Encoding ASCII -NoNewline

    $oldBackups = @(Get-ChildItem -LiteralPath $resolvedBackupDir -Filter "${dbName}-*.sql" -File | Sort-Object LastWriteTime -Descending | Select-Object -Skip $KeepLatest)
    foreach ($old in $oldBackups) {
        Remove-Item -LiteralPath $old.FullName -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath "$($old.FullName).sha256" -Force -ErrorAction SilentlyContinue
    }

    Write-Host ("[完成] MySQL 快照导出成功：{0}（{1:N2} MB，耗时 {2:N2}s，SHA256={3}）" -f $backupFile, ($fileInfo.Length / 1MB), $sw.Elapsed.TotalSeconds, $hash.Substring(0, 12)) -ForegroundColor Green
} finally {
    if ($null -eq $prevPwd) {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $null, 'Process')
    } else {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $prevPwd, 'Process')
    }
    if (Test-Path -LiteralPath $tempFile) {
        Remove-Item -LiteralPath $tempFile -Force -ErrorAction SilentlyContinue
    }
}
