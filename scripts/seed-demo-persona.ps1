[CmdletBinding()]
param(
    [ValidateSet('Seed', 'Clean')]
    [string]$Action = 'Seed',
    [string]$Username = 'demo_learner',
    [string]$Password = 'Demo123456!',
    [string]$DisplayName = '林知序（立体学情沙箱）',
    [string]$ApiBaseUrl = 'http://127.0.0.1:8080/api'
)

$ErrorActionPreference = 'Stop'
if ($Username -in @('admin', 'student', 'teacher')) {
    throw "安全保护：禁止对内置基础账号 ($Username) 执行沙箱重置或清理，请使用独立的沙箱用户名（默认 demo_learner）。"
}
if ($Username -notmatch '^[A-Za-z0-9_]{3,32}$') {
    throw "非法的沙箱用户名格式：$Username"
}

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\', '/')
$envFile = Join-Path $projectRoot '.env.local'
$envMap = @{}
if (Test-Path -LiteralPath $envFile) {
    foreach ($line in Get-Content -LiteralPath $envFile) {
        if ($line -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
            $envMap[$matches[1]] = $matches[2]
        }
    }
}

$dbHost = if ($envMap['MYSQL_HOST']) { $envMap['MYSQL_HOST'] } else { '127.0.0.1' }
$dbPort = if ($envMap['MYSQL_PORT']) { $envMap['MYSQL_PORT'] } else { '3306' }
$dbName = if ($envMap['MYSQL_DATABASE']) { $envMap['MYSQL_DATABASE'] } else { 'software_learning' }
$dbUser = if ($envMap['MYSQL_USERNAME']) { $envMap['MYSQL_USERNAME'] } else { 'root' }
$dbPass = if ($envMap['MYSQL_PASSWORD']) { $envMap['MYSQL_PASSWORD'] } else { '' }

$mysqlExe = (Get-Command mysql.exe -ErrorAction SilentlyContinue).Source
if (-not $mysqlExe) {
    $cand = Get-ChildItem 'C:\Program Files\MySQL\MySQL Server*\bin\mysql.exe', 'D:\*\mysql*\bin\mysql.exe' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cand) { $mysqlExe = $cand.FullName }
}
if (-not $mysqlExe) {
    throw '未找到 mysql.exe 客户端，无法执行沙箱时间戳回拨与数据清理。'
}

function Invoke-MySql([string]$SqlText) {
    $env:MYSQL_PWD = $dbPass
    try {
        $out = @(& $mysqlExe -h $dbHost -P $dbPort -u $dbUser -D $dbName --batch --skip-column-names -e $SqlText 2>&1)
        if ($LASTEXITCODE -ne 0) {
            throw ("MySQL 执行失败：`n" + (($out | ForEach-Object { $_.ToString() }) -join "`n"))
        }
        return @($out | ForEach-Object { $_.ToString() })
    } finally {
        Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
    }
}

function Clear-UserSingleRedisKeys([long]$Uid) {
    $redisCli = (Get-Command redis-cli.exe -ErrorAction SilentlyContinue).Source
    if (-not $redisCli) { return }
    $redisPort = if ($envMap['REDIS_PORT']) { $envMap['REDIS_PORT'] } else { '6379' }
    $redisDb = if ($envMap['REDIS_DATABASE']) { $envMap['REDIS_DATABASE'] } else { '2' }
    $catVer = ''
    try {
        $rawVer = (& $redisCli -h 127.0.0.1 -p $redisPort -n $redisDb GET 'slp:ver:catalog' 2>$null | Out-String).Trim()
        if ($rawVer -and $rawVer -ne '(nil)') { $catVer = $rawVer.Trim('"') }
    } catch { }
    $keys = @(
        "slp:dashboard:overview:$Uid",
        "slp:recommendation:$Uid",
        "slp:diag:scaffold:$Uid",
        "slp:mastery-map:${Uid}:all"
    )
    if ($catVer) {
        $keys += "slp:dashboard:overview:${catVer}:$Uid"
        $keys += "slp:recommendation:${catVer}:$Uid"
    }
    foreach ($singleKey in $keys) {
        try { & $redisCli -h 127.0.0.1 -p $redisPort -n $redisDb DEL $singleKey 2>$null | Out-Null } catch { }
    }
}

function Remove-DemoPersonaAccount {
    $rows = @(Invoke-MySql "SELECT id FROM sys_user WHERE username = '$Username';")
    if ($rows.Count -eq 0 -or [string]::IsNullOrWhiteSpace($rows[0])) {
        Write-Host "[清理] 沙箱账号 $Username 当前不存在，零残留。"
        return
    }
    $uid = [long]($rows[0].Trim())
    $cleanSql = @"
SET FOREIGN_KEY_CHECKS = 0;
DELETE FROM ai_message WHERE session_id IN (SELECT id FROM ai_session WHERE user_id = $uid);
DELETE FROM ai_session WHERE user_id = $uid;
DELETE FROM auth_refresh_token WHERE user_id = $uid;
DELETE FROM cognitive_diagnosis_cycle WHERE user_id = $uid;
DELETE FROM course_study_progress WHERE user_id = $uid;
DELETE FROM daily_study_task WHERE user_id = $uid;
DELETE FROM daily_study_plan WHERE user_id = $uid;
DELETE FROM experiment_assignment WHERE user_id = $uid;
DELETE FROM ai_experiment_run WHERE user_id = $uid;
DELETE FROM feynman_diagnosis_record WHERE user_id = $uid;
DELETE FROM flashcard_review_state WHERE user_id = $uid;
DELETE FROM knowledge_mastery WHERE user_id = $uid;
DELETE FROM learning_evaluation_measurement WHERE user_id = $uid;
DELETE FROM learning_evaluation_session WHERE user_id = $uid;
DELETE FROM learning_event WHERE user_id = $uid;
DELETE FROM learning_note WHERE user_id = $uid;
DELETE FROM learning_point_bookmark WHERE user_id = $uid;
DELETE FROM learning_section_bookmark WHERE user_id = $uid;
DELETE FROM quiz_attempt WHERE user_id = $uid;
DELETE FROM recommendation_snapshot WHERE user_id = $uid;
DELETE FROM spaced_review_log WHERE user_id = $uid;
DELETE FROM spaced_review_schedule WHERE user_id = $uid;
DELETE FROM tutor_unresolved_question WHERE student_id = $uid;
DELETE FROM wrong_question_remediation_log WHERE user_id = $uid;
DELETE FROM wrong_question_analysis WHERE user_id = $uid;
DELETE FROM wrong_question WHERE user_id = $uid;
DELETE FROM sys_user WHERE id = $uid;
SET FOREIGN_KEY_CHECKS = 1;
"@
    [void](Invoke-MySql $cleanSql)
    Clear-UserSingleRedisKeys -Uid $uid
    Write-Host "[已清理] 已彻底移除沙箱账号 $Username (userId=$uid) 的全部学情记录。" -ForegroundColor Green
}

if ($Action -eq 'Clean') {
    Remove-DemoPersonaAccount
    return
}

# === Action = Seed ===
Remove-DemoPersonaAccount

Write-Host "[1/5] 正在通过网关注册立体学情沙箱账号 $Username ..."
$regBody = @{
    username = $Username
    password = $Password
    displayName = $DisplayName
} | ConvertTo-Json -Compress
$authResp = Invoke-RestMethod -Uri "$ApiBaseUrl/auth/register" -Method Post -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($regBody)) -TimeoutSec 15
$token = if ($authResp.accessToken) { $authResp.accessToken } else { $authResp.token }
if (-not $token) { throw '注册沙箱账号未返回有效 JWT 令牌。' }
$headers = @{ Authorization = "Bearer $token" }

$me = Invoke-RestMethod -Uri "$ApiBaseUrl/auth/me" -Headers $headers -TimeoutSec 10
$uid = [long]$me.id

Write-Host "[2/5] 正在推进课程阅读进度与跨学科真题正误作答 ..."
foreach ($cid in @(2, 3)) {
    try {
        $study = Invoke-RestMethod -Uri "$ApiBaseUrl/courses/$cid/study" -Headers $headers -TimeoutSec 15
        $sections = @($study.chapters | ForEach-Object { $_.sections } | Where-Object { $_ })
        if ($sections.Count -gt 0) {
            $firstSecId = $sections[0].id
            $progBody = @{ completed = $true } | ConvertTo-Json -Compress
            [void](Invoke-RestMethod -Uri "$ApiBaseUrl/courses/$cid/study/sections/$firstSecId/progress" -Method Put -Headers $headers -ContentType 'application/json' -Body $progBody -TimeoutSec 10)
        }
    } catch { }
}

$course2Qs = @((Invoke-RestMethod -Uri "$ApiBaseUrl/quizzes?courseId=2" -Headers $headers -TimeoutSec 15) | ForEach-Object { $_ } | Select-Object -First 5)
$course3Qs = @((Invoke-RestMethod -Uri "$ApiBaseUrl/quizzes?courseId=3" -Headers $headers -TimeoutSec 15) | ForEach-Object { $_ } | Select-Object -First 3)
$sampleQs = $course2Qs + $course3Qs

$idx = 0
foreach ($q in $sampleQs) {
    $idx++
    $ansJsonRows = @(Invoke-MySql "SELECT answer_json FROM quiz_question WHERE id = $($q.id);")
    $correctArr = if ($ansJsonRows.Count -gt 0 -and $ansJsonRows[0]) { @(ConvertFrom-Json $ansJsonRows[0]) } else { @('A') }
    # 前几题故意构造“部分答对 + 2 道典型错题”，形成错题本、到期复习与掌握度梯度
    $chosenAns = $correctArr
    if ($idx -in @(3, 6) -and $q.options -and $q.options.Count -gt 1) {
        $wrongOpt = @($q.options | Where-Object { $correctArr -notcontains $_.key } | Select-Object -First 1)
        if ($wrongOpt.Count -gt 0) { $chosenAns = @([string]$wrongOpt[0].key) }
    }
    $subBody = @{ answer = @($chosenAns) } | ConvertTo-Json -Compress
    [void](Invoke-RestMethod -Uri "$ApiBaseUrl/quizzes/$($q.id)/submit" -Method Post -Headers $headers -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($subBody)) -TimeoutSec 15)
}

Write-Host "[3/5] 正在创建学习笔记、收藏与生成 25 分钟今日学习计划 ..."
$firstKpId = if ($course2Qs.Count -gt 0 -and $course2Qs[0].knowledgePointId) { [long]$course2Qs[0].knowledgePointId } else { 4 }
$notePayload = @{
    knowledgePointId = $firstKpId
    title = '黑盒测试等价类与边界值核心笔记'
    content = "## 等价类与边界值协同要点`n- 先划分有效/无效等价类确认测试域，再对区间端点取上点、离点与内点补充边界值用例。`n- 关联知识图谱三元组：黑盒测试 — 依据 → 软件需求规格说明书。"
    tags = @('黑盒测试', '重点记忆', '图谱溯源')
} | ConvertTo-Json -Compress
[void](Invoke-RestMethod -Uri "$ApiBaseUrl/learning/notes" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($notePayload)) -TimeoutSec 10)

$bookmarkPayload = @{ knowledgePointId = $firstKpId; bookmarked = $true } | ConvertTo-Json -Compress
[void](Invoke-RestMethod -Uri "$ApiBaseUrl/learning/bookmarks" -Method Put -Headers $headers -ContentType 'application/json' -Body $bookmarkPayload -TimeoutSec 10)

$planPayload = @{ budgetMinutes = 25 } | ConvertTo-Json -Compress
[void](Invoke-RestMethod -Uri "$ApiBaseUrl/study-plans" -Method Post -Headers $headers -ContentType 'application/json' -Body $planPayload -TimeoutSec 15)

Write-Host "[4/5] 正在等待 Outbox/RabbitMQ 异步更新掌握度并构造 14 天半衰期遗忘预警梯度 ..."
$expectedAttempts = $sampleQs.Count
$waitDeadline = [DateTime]::UtcNow.AddSeconds(15)
do {
    $sumRows = @(Invoke-MySql "SELECT COALESCE(SUM(attempt_count), 0) FROM knowledge_mastery WHERE user_id = $uid;")
    $currentAttempts = if ($sumRows.Count -gt 0 -and -not [string]::IsNullOrWhiteSpace($sumRows[0])) { [int]$sumRows[0].Trim() } else { 0 }
    if ($currentAttempts -ge $expectedAttempts) { break }
    Start-Sleep -Milliseconds 500
} while ([DateTime]::UtcNow -lt $waitDeadline)
if ($currentAttempts -lt $expectedAttempts) {
    Write-Warning "异步掌握度消费当前为 $currentAttempts/$expectedAttempts，将继续执行后续时间戳构造。"
}
$masteryIds = @(Invoke-MySql "SELECT id FROM knowledge_mastery WHERE user_id = $uid ORDER BY id ASC;")
if ($masteryIds.Count -ge 1) {
    $m1 = [long]$masteryIds[0].Trim()
    [void](Invoke-MySql "UPDATE knowledge_mastery SET mastery_score = 86.00, peak_mastery = 86.00, last_studied_at = DATE_SUB(NOW(6), INTERVAL 15 DAY) WHERE id = $m1 AND user_id = $uid;")
}
if ($masteryIds.Count -ge 2) {
    $m2 = [long]$masteryIds[1].Trim()
    [void](Invoke-MySql "UPDATE knowledge_mastery SET mastery_score = 78.00, peak_mastery = 78.00, last_studied_at = DATE_SUB(NOW(6), INTERVAL 7 DAY) WHERE id = $m2 AND user_id = $uid;")
}

$ticketSql = @"
INSERT INTO tutor_unresolved_question
  (student_id, question_text, ai_fallback_answer, knowledge_point_hint, status, teacher_reply, replied_at, student_read)
VALUES
  ($uid, '契约测试在跨语言异构微服务网关升级时如何与黑盒回归测试衔接？', '当前课程知识图谱中暂无该扩展专题三元组，已为您转交任课教师进一步解答。', '黑盒测试', 'RESOLVED', '建议以消费者驱动契约（CDC）锁定网关出入参 Schema，再保留核心业务链路的端到端黑盒冒烟用例。', NOW(6), 0),
  ($uid, '形式化模型检验与传统白盒路径覆盖在工业落地中的边界如何划分？', '当前课程知识图谱中暂无该扩展专题三元组，已为您转交任课教师进一步解答。', '软件测试原则', 'PENDING', NULL, NULL, 0);
"@
[void](Invoke-MySql $ticketSql)
Clear-UserSingleRedisKeys -Uid $uid

Write-Host "[5/5] 正在核验沙箱账号实时概览指标 ..."
$overview = Invoke-RestMethod -Uri "$ApiBaseUrl/dashboard/overview" -Headers $headers -TimeoutSec 10
Write-Host ("=== 立体学情沙箱账号就绪 ===") -ForegroundColor Green
Write-Host ("  登录账号: {0}   密码: {1}" -f $Username, $Password)
Write-Host ("  累计答题: {0} 题 | 待消错错题: {1} 题 | 记录掌握度: {2}% (有效保持 {3}% / 历史峰值 {4}%)" -f $overview.completed, $overview.wrongCount, $overview.mastery, $overview.effectiveMastery, $overview.peakMastery)
Write-Host ("  如需一键无痕清除该沙箱账号，执行: powershell -ExecutionPolicy Bypass -File scripts/seed-demo-persona.ps1 -Action Clean")
