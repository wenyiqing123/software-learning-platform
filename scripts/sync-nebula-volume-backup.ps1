[CmdletBinding()]
param(
    [ValidateSet('SeedFromDesktop', 'ExportSnapshot', 'ImportSnapshot', 'Status')]
    [string]$Action = 'Status',
    [string]$DesktopDataDir = (Join-Path $env:APPDATA 'nebulagraph-desktop\.nebulagraph-desktop'),
    [string]$SnapshotPath = '',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\', '/')
$backupDir = Join-Path $projectRoot 'logs\nebula-backups'
$helperImage = 'vesoft/nebula-storaged:v3.8.0'
$metaVol = 'slp_nebula_meta'
$storageVol = 'slp_nebula_storage'

$dockerCmd = Get-Command docker.exe -ErrorAction SilentlyContinue
$dockerExe = if ($dockerCmd) { $dockerCmd.Source } else { Join-Path $env:ProgramFiles 'Docker\Docker\resources\bin\docker.exe' }
if (-not (Test-Path -LiteralPath $dockerExe)) {
    throw '未找到 Docker CLI，请先确认 Docker Desktop 已安装并启动。'
}

function Invoke-Docker([string[]]$ArgsList) {
    $prev = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $out = @(& $dockerExe @ArgsList 2>&1)
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    if ($code -ne 0) {
        throw ("Docker 执行失败: docker " + ($ArgsList -join ' ') + "`n" + (($out | ForEach-Object { $_.ToString() }) -join "`n"))
    }
    return @($out | ForEach-Object { $_.ToString() })
}

function Test-VolumeSeeded([string]$VolumeName) {
    $existing = @(Invoke-Docker @('volume', 'ls', '--quiet', '--filter', "name=^${VolumeName}$")) -join ''
    if ([string]::IsNullOrWhiteSpace($existing)) { return $false }
    $probe = @(Invoke-Docker @(
        'run', '--rm', '--entrypoint', 'sh',
        '-v', "${VolumeName}:/vol:ro",
        $helperImage,
        '-c', 'if [ -d /vol/nebula ] && ls -A /vol/nebula 2>/dev/null | grep -q .; then echo SEEDED; else echo EMPTY; fi'
    )) -join ''
    return ($probe.Trim() -eq 'SEEDED')
}

function Assert-NoRunningNebulaContainers {
    $running = @(Invoke-Docker @('ps', '--format', '{{.Names}}')) |
        Where-Object { $_ -match '^(slp-nebula-|nebulagraph-desktop-)(metad|storaged|graphd)' }
    if ($running.Count -gt 0) {
        throw ("检测到运行中的 NebulaGraph 容器（$($running -join ', ')），请先停止容器再执行数据卷克隆或恢复，以保证 RocksDB 一致性。")
    }
}

switch ($Action) {
    'Status' {
        $metaSeeded = Test-VolumeSeeded $metaVol
        $storageSeeded = Test-VolumeSeeded $storageVol
        Write-Host "NebulaGraph 原生 Linux 命名卷状态："
        Write-Host "  - $metaVol    : $(if ($metaSeeded) { '已就绪 (SEEDED)' } else { '未初始化 (EMPTY)' })"
        Write-Host "  - $storageVol : $(if ($storageSeeded) { '已就绪 (SEEDED)' } else { '未初始化 (EMPTY)' })"
        Write-Host "  - 桌面端原目录: $DesktopDataDir ($(if (Test-Path -LiteralPath $DesktopDataDir) { '存在，只读保留' } else { '未找到' }))"
        return
    }

    'SeedFromDesktop' {
        $metaSeeded = Test-VolumeSeeded $metaVol
        $storageSeeded = Test-VolumeSeeded $storageVol
        if ($metaSeeded -and $storageSeeded -and -not $Force) {
            Write-Host "  [复用] Docker 原生命名卷 ($metaVol / $storageVol) 已包含图谱数据，跳过首次克隆。"
            return
        }

        $srcMeta = Join-Path $DesktopDataDir 'meta'
        $srcStorage = Join-Path $DesktopDataDir 'storage'
        if (-not (Test-Path -LiteralPath $srcMeta) -or -not (Test-Path -LiteralPath $srcStorage)) {
            throw "未找到原 NebulaGraph Desktop 数据目录：$srcMeta 或 $srcStorage"
        }

        Assert-NoRunningNebulaContainers
        [void](Invoke-Docker @('volume', 'create', $metaVol))
        [void](Invoke-Docker @('volume', 'create', $storageVol))

        $srcMetaUnix = $srcMeta.Replace('\', '/')
        $srcStorageUnix = $srcStorage.Replace('\', '/')
        Write-Host "  [克隆] 正在从只读原目录无损迁入 Linux 原生命名卷（保留全部图空间 Space 1/2/3）..."
        $sw = [Diagnostics.Stopwatch]::StartNew()
        [void](Invoke-Docker @(
            'run', '--rm', '--entrypoint', 'sh',
            '-v', "${srcMetaUnix}:/src_meta:ro",
            '-v', "${srcStorageUnix}:/src_storage:ro",
            '-v', "${metaVol}:/dst_meta",
            '-v', "${storageVol}:/dst_storage",
            $helperImage,
            '-c', 'rm -rf /dst_meta/* /dst_storage/* && cp -a /src_meta/. /dst_meta/ && cp -a /src_storage/. /dst_storage/ && sync'
        ))
        $sw.Stop()
        Write-Host ("  [完成] 原生命名卷克隆成功（耗时 {0:N1}s，原 Windows 目录未做任何修改）。" -f $sw.Elapsed.TotalSeconds) -ForegroundColor Green
        return
    }

    'ExportSnapshot' {
        if (-not (Test-VolumeSeeded $metaVol) -or -not (Test-VolumeSeeded $storageVol)) {
            throw "命名卷 $metaVol 或 $storageVol 尚未初始化，无法导出快照。"
        }
        New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
        $outArchive = if (-not [string]::IsNullOrWhiteSpace($SnapshotPath)) {
            [IO.Path]::GetFullPath($SnapshotPath)
        } else {
            Join-Path $backupDir ("nebula-volumes-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + ".tar.gz")
        }
        $outDir = Split-Path -Parent $outArchive
        $outFile = Split-Path -Leaf $outArchive
        New-Item -ItemType Directory -Path $outDir -Force | Out-Null
        $outDirUnix = $outDir.Replace('\', '/')

        Write-Host "[备份] 正在导出命名卷快照至 $outArchive ..."
        [void](Invoke-Docker @(
            'run', '--rm', '--entrypoint', 'sh',
            '-v', "${metaVol}:/vol_meta:ro",
            '-v', "${storageVol}:/vol_storage:ro",
            '-v', "${outDirUnix}:/backup",
            $helperImage,
            '-c', "tar -czf /backup/${outFile} -C / vol_meta vol_storage"
        ))
        Write-Host "[完成] 快照导出成功：$outArchive" -ForegroundColor Green
        return
    }

    'ImportSnapshot' {
        if ([string]::IsNullOrWhiteSpace($SnapshotPath) -or -not (Test-Path -LiteralPath $SnapshotPath)) {
            throw "请通过 -SnapshotPath 指定有效的 .tar.gz 备份文件。"
        }
        Assert-NoRunningNebulaContainers
        $fullSnap = [IO.Path]::GetFullPath($SnapshotPath)
        $snapDirUnix = (Split-Path -Parent $fullSnap).Replace('\', '/')
        $snapFile = Split-Path -Leaf $fullSnap
        [void](Invoke-Docker @('volume', 'create', $metaVol))
        [void](Invoke-Docker @('volume', 'create', $storageVol))

        Write-Host "[恢复] 正在从快照 $fullSnap 恢复至命名卷 ..."
        [void](Invoke-Docker @(
            'run', '--rm', '--entrypoint', 'sh',
            '-v', "${metaVol}:/vol_meta",
            '-v', "${storageVol}:/vol_storage",
            '-v', "${snapDirUnix}:/backup:ro",
            $helperImage,
            '-c', "rm -rf /vol_meta/* /vol_storage/* && tar -xzf /backup/${snapFile} -C / && sync"
        ))
        Write-Host "[完成] 命名卷已从快照完整恢复。" -ForegroundColor Green
        return
    }
}
