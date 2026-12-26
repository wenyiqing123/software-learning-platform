import type { TeachingDashboard } from '../api/types'

/** 每日学习活动行（兼容 Dashboard dailyActivity 与 LearningReport dailyActivity） */
export interface DailyActivityInput {
  date?: string
  day?: string
  attempts?: number
  readingCompleted?: number
  completedReads?: number
}

export interface StudyStreakSummary {
  currentStreak: number
  longestStreak: number
  activeDaysInWeek: number
  weeklyGoalDays: number
  goalProgressPct: number
}

const DAY_MS = 86_400_000

/** 按 Asia/Shanghai 日历时区将时间格式化为 YYYY-MM-DD */
export function toShanghaiDateKey(date: Date): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(date)
  const pick = (type: string) => parts.find((item) => item.type === type)?.value || '00'
  return `${pick('year')}-${pick('month')}-${pick('day')}`
}

function parseDateKeyUtc(key: string): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(key.trim())
  if (!m) return null
  const y = Number(m[1])
  const mo = Number(m[2])
  const d = Number(m[3])
  if (!Number.isFinite(y) || !Number.isFinite(mo) || !Number.isFinite(d)) return null
  return Date.UTC(y, mo - 1, d)
}

function formatUtcKey(ms: number): string {
  return new Date(ms).toISOString().slice(0, 10)
}

/**
 * 计算连续学习天数（Streak）、历史最长连学与近 7 天活跃天数。
 * 保签规则：今日未学但昨日已学时，当前连续天数仍保留至昨日计数。
 */
export function computeStudyStreak(
  rows: DailyActivityInput[],
  now: Date = new Date(),
  weeklyGoalDays = 5,
): StudyStreakSummary {
  const safeGoal = Math.max(1, Math.min(7, Math.round(weeklyGoalDays)))
  const activeKeys = new Set<string>()

  for (const row of rows || []) {
    const rawKey = (row.date || row.day || '').trim().slice(0, 10)
    if (!parseDateKeyUtc(rawKey)) continue
    const attempts = Number(row.attempts ?? 0)
    const reads = Number(row.readingCompleted ?? row.completedReads ?? 0)
    if ((Number.isFinite(attempts) && attempts > 0) || (Number.isFinite(reads) && reads > 0)) {
      activeKeys.add(rawKey)
    }
  }

  if (activeKeys.size === 0) {
    return {
      currentStreak: 0,
      longestStreak: 0,
      activeDaysInWeek: 0,
      weeklyGoalDays: safeGoal,
      goalProgressPct: 0,
    }
  }

  const sortedMs = Array.from(activeKeys)
    .map((key) => parseDateKeyUtc(key))
    .filter((ms): ms is number => ms !== null)
    .sort((a, b) => a - b)

  let longestStreak = 1
  let running = 1
  for (let i = 1; i < sortedMs.length; i++) {
    if (sortedMs[i]! - sortedMs[i - 1]! === DAY_MS) {
      running += 1
      if (running > longestStreak) longestStreak = running
    } else if (sortedMs[i]! !== sortedMs[i - 1]!) {
      running = 1
    }
  }

  const todayMs = parseDateKeyUtc(toShanghaiDateKey(now)) ?? Date.UTC(
    now.getUTCFullYear(),
    now.getUTCMonth(),
    now.getUTCDate(),
  )
  let currentStreak = 0
  let cursor = activeKeys.has(formatUtcKey(todayMs))
    ? todayMs
    : activeKeys.has(formatUtcKey(todayMs - DAY_MS))
      ? todayMs - DAY_MS
      : null
  while (cursor !== null && activeKeys.has(formatUtcKey(cursor))) {
    currentStreak += 1
    cursor -= DAY_MS
  }

  let activeDaysInWeek = 0
  for (let offset = 0; offset < 7; offset++) {
    if (activeKeys.has(formatUtcKey(todayMs - offset * DAY_MS))) {
      activeDaysInWeek += 1
    }
  }

  return {
    currentStreak,
    longestStreak,
    activeDaysInWeek,
    weeklyGoalDays: safeGoal,
    goalProgressPct: Math.min(100, Math.round((activeDaysInWeek / safeGoal) * 100)),
  }
}

/** CSV 单元格安全转义：拦截公式注入字符 (=, +, -, @, \t, \r) 并按 RFC 4180 转义双引号 */
export function escapeCsvCell(value: unknown): string {
  const raw = value == null ? '' : String(value)
  const needsPrefix = /^[=+\-@\t\r]/.test(raw) || /^[=+\-@\t\r]/.test(raw.trimStart())
  const safe = needsPrefix ? `'${raw}` : raw
  return `"${safe.replace(/"/g, '""')}"`
}

function csvRow(cells: unknown[]): string {
  return cells.map((cell) => escapeCsvCell(cell)).join(',')
}

/** 生成匿名聚合教学周报 CSV（不含任何学生身份、笔记正文或评价原文） */
export function buildTeachingReportCsv(dashboard: TeachingDashboard): string {
  const accuracyPct = dashboard.overview.attempts
    ? Math.round((dashboard.overview.correct / dashboard.overview.attempts) * 100)
    : 0
  const readingPct = dashboard.overview.totalSections
    ? Math.round((dashboard.overview.completedReads / dashboard.overview.totalSections) * 100)
    : 0
  const lines: string[] = [
    csvRow(['模块', '指标/日期/知识点', '数值/活跃人数', '答题/占比', '答对/次要指标', '补充说明']),
    csvRow(['匿名概况', '统计周期', `${dashboard.from} 至 ${dashboard.to}`, `近 ${dashboard.days} 天`, dashboard.courseName, '不含学生身份']),
    csvRow(['匿名概况', '活跃学习者', dashboard.overview.activeLearners, '', '', '统计周期内有答题记录']),
    csvRow(['匿名概况', '练习正确率', `${accuracyPct}%`, dashboard.overview.attempts, dashboard.overview.correct, '次答题 / 次答对']),
    csvRow(['匿名概况', '阅读完成', `${readingPct}%`, dashboard.overview.completedReads, dashboard.overview.totalSections, '已完成 / 总小节']),
    csvRow(['匿名概况', '平均掌握度', `${dashboard.overview.averageMastery}%`, '', '', '匿名平均值']),
    csvRow(['匿名概况', '待处理错题', dashboard.overview.openWrong, '', '', '当前课程未掌握错题']),
  ]

  for (const day of dashboard.dailyActivity || []) {
    lines.push(csvRow(['每日活动', day.date, day.activeLearners, day.attempts, day.correct, `阅读 ${day.completedReads}`]))
  }
  for (const wp of dashboard.weakPoints || []) {
    lines.push(csvRow(['薄弱知识点', wp.pointName, `${wp.averageMastery}%`, wp.attempts, wp.learners, '掌握度 / 答题数 / 学习者人数']))
  }
  for (const m of dashboard.commonMistakes || []) {
    lines.push(csvRow([
      '共性错因',
      m.questionStem,
      m.knowledgePointName,
      m.totalWrongCount,
      m.wrongLearners,
      `${m.commonErrorType}${m.topWrongOption ? ` · 误选 ${m.topWrongOption}` : ''}${m.stuckTriple ? ` · ${m.stuckTriple}` : ''}`,
    ]))
  }

  return lines.join('\r\n')
}

/** 生成匿名聚合教学周报 Markdown（严格脱敏，可直接发给教研备课使用） */
export function buildTeachingReportMarkdown(dashboard: TeachingDashboard): string {
  const accuracyPct = dashboard.overview.attempts
    ? Math.round((dashboard.overview.correct / dashboard.overview.attempts) * 100)
    : 0
  const readingPct = dashboard.overview.totalSections
    ? Math.round((dashboard.overview.completedReads / dashboard.overview.totalSections) * 100)
    : 0
  const lines: string[] = [
    '# 知序匿名教学周报',
    '',
    `- 统计周期：${dashboard.from} 至 ${dashboard.to}（近 ${dashboard.days} 天）`,
    `- 课程范围：${dashboard.courseName}`,
    '- 隐私声明：仅包含课程层面匿名聚合指标，不含学生个人身份、笔记或评价原文。',
    '',
    '## 一、核心聚合概况',
    '',
    `- 活跃学习者：${dashboard.overview.activeLearners} 人`,
    `- 练习正确率：${accuracyPct}%（${dashboard.overview.correct} / ${dashboard.overview.attempts} 次答题）`,
    `- 阅读完成率：${readingPct}%（${dashboard.overview.completedReads} / ${dashboard.overview.totalSections} 小节）`,
    `- 平均掌握度：${dashboard.overview.averageMastery}%`,
    `- 待处理错题：${dashboard.overview.openWrong} 次`,
    '',
    '## 二、每日学习活动',
    '',
  ]

  if (dashboard.dailyActivity?.length) {
    lines.push('| 日期 | 活跃人数 | 答题 | 答对 | 阅读 |', '| --- | ---: | ---: | ---: | ---: |')
    for (const row of dashboard.dailyActivity) {
      lines.push(`| ${row.date} | ${row.activeLearners} | ${row.attempts} | ${row.correct} | ${row.completedReads} |`)
    }
  } else {
    lines.push('_本周期暂无每日活动记录。_')
  }

  lines.push('', '## 三、薄弱知识点', '')
  if (dashboard.weakPoints?.length) {
    for (const wp of dashboard.weakPoints) {
      lines.push(`- **${wp.pointName}**：平均掌握度 ${wp.averageMastery}%（${wp.learners} 名学习者，${wp.attempts} 次答题）`)
    }
  } else {
    lines.push('_当前筛选范围暂无薄弱知识点。_')
  }

  if (dashboard.commonMistakes?.length) {
    lines.push('', '## 四、班级共性错因与卡壳三元组', '')
    for (const m of dashboard.commonMistakes) {
      lines.push(
        `- **${m.knowledgePointName}｜${m.commonErrorType}**：${m.questionStem}（错答 ${m.totalWrongCount} 次 / ${m.wrongLearners} 人${m.topWrongOption ? `，高频误选 ${m.topWrongOption}` : ''}${m.stuckTriple ? `，卡壳三元组：${m.stuckTriple}` : ''}）`,
      )
    }
  }

  lines.push('')
  return lines.join('\n')
}

/** 触发 UTF-8 文本/CSV 浏览器下载（CSV 自动前置 BOM 避免 Excel 中文乱码） */
export function triggerTextDownload(filename: string, content: string, mimeType: string) {
  if (typeof document === 'undefined' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') {
    return
  }
  const normalized = mimeType.includes('text/csv') && !content.startsWith('\uFEFF')
    ? `\uFEFF${content}`
    : content
  const blob = new Blob([normalized], { type: mimeType })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

export interface StudyGoalPrefs {
  weeklyGoalDays: number
  examDate: string
  examLabel: string
}

export interface FocusMinutesSummary {
  todayMinutes: number
  weekMinutes: number
}

function currentLocalUserBucket(): string {
  if (typeof localStorage === 'undefined') return 'guest'
  try {
    return (localStorage.getItem('slp-user-id') || 'guest').trim() || 'guest'
  } catch {
    return 'guest'
  }
}

function goalStorageKey(): string {
  return `slp:study-goal:${currentLocalUserBucket()}`
}

function focusLogStorageKey(): string {
  return `slp:focus-minutes:${currentLocalUserBucket()}`
}

/** 读取当前学生的每周活跃目标天数（3~7）与可选考试日期 */
export function readStudyGoalPrefs(): StudyGoalPrefs {
  const fallback: StudyGoalPrefs = { weeklyGoalDays: 5, examDate: '', examLabel: '' }
  if (typeof localStorage === 'undefined') return fallback
  try {
    const raw = localStorage.getItem(goalStorageKey())
    if (!raw) return fallback
    const parsed = JSON.parse(raw) as Partial<StudyGoalPrefs>
    const goal = Number(parsed?.weeklyGoalDays)
    return {
      weeklyGoalDays: Number.isFinite(goal) ? Math.min(7, Math.max(3, Math.round(goal))) : 5,
      examDate: typeof parsed?.examDate === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(parsed.examDate) ? parsed.examDate : '',
      examLabel: typeof parsed?.examLabel === 'string' ? parsed.examLabel.trim().slice(0, 32) : '',
    }
  } catch {
    return fallback
  }
}

/** 持久化当前学生的每周活跃目标天数（3~7）与可选考试日期 */
export function saveStudyGoalPrefs(prefs: StudyGoalPrefs): StudyGoalPrefs {
  const normalized: StudyGoalPrefs = {
    weeklyGoalDays: Number.isFinite(prefs.weeklyGoalDays)
      ? Math.min(7, Math.max(3, Math.round(prefs.weeklyGoalDays)))
      : 5,
    examDate: /^\d{4}-\d{2}-\d{2}$/.test((prefs.examDate || '').trim()) ? prefs.examDate.trim() : '',
    examLabel: (prefs.examLabel || '').trim().slice(0, 32),
  }
  if (typeof localStorage !== 'undefined') {
    try {
      localStorage.setItem(goalStorageKey(), JSON.stringify(normalized))
    } catch {
      // 忽略受限存储异常
    }
  }
  return normalized
}

/** 计算距离目标考试日期的剩余天数（按 Asia/Shanghai 日历天；已过期或格式非法返回 null） */
export function daysUntilExam(examDate: string, now: Date = new Date()): number | null {
  const targetMs = parseDateKeyUtc(examDate || '')
  const todayMs = parseDateKeyUtc(toShanghaiDateKey(now))
  if (targetMs === null || todayMs === null) return null
  const diffDays = Math.round((targetMs - todayMs) / DAY_MS)
  return diffDays >= 0 ? diffDays : null
}

function readRawFocusBuckets(): Record<string, number> {
  if (typeof localStorage === 'undefined') return {}
  try {
    const raw = localStorage.getItem(focusLogStorageKey())
    if (!raw) return {}
    const parsed = JSON.parse(raw) as Record<string, unknown>
    if (!parsed || typeof parsed !== 'object') return {}
    const clean: Record<string, number> = {}
    for (const [k, v] of Object.entries(parsed)) {
      const n = Number(v)
      if (parseDateKeyUtc(k) !== null && Number.isFinite(n) && n > 0) {
        clean[k] = Math.round(n)
      }
    }
    return clean
  } catch {
    return {}
  }
}

/** 记录一轮已完成专注分钟数（仅保留近 14 个日历天避免存储膨胀） */
export function recordFocusMinutes(minutes: number, now: Date = new Date()): FocusMinutesSummary {
  const add = Math.max(0, Math.round(Number(minutes) || 0))
  const todayKey = toShanghaiDateKey(now)
  const todayMs = parseDateKeyUtc(todayKey)
  const buckets = readRawFocusBuckets()
  if (add > 0) {
    buckets[todayKey] = (buckets[todayKey] || 0) + add
  }
  if (todayMs !== null) {
    for (const key of Object.keys(buckets)) {
      const ms = parseDateKeyUtc(key)
      if (ms === null || todayMs - ms > 13 * DAY_MS) {
        delete buckets[key]
      }
    }
  }
  if (typeof localStorage !== 'undefined') {
    try {
      localStorage.setItem(focusLogStorageKey(), JSON.stringify(buckets))
    } catch {
      // 忽略受限存储异常
    }
  }
  return summarizeFocusBuckets(buckets, now)
}

function summarizeFocusBuckets(buckets: Record<string, number>, now: Date): FocusMinutesSummary {
  const todayKey = toShanghaiDateKey(now)
  const todayMs = parseDateKeyUtc(todayKey)
  let weekMinutes = 0
  if (todayMs !== null) {
    for (let offset = 0; offset < 7; offset++) {
      weekMinutes += buckets[formatUtcKey(todayMs - offset * DAY_MS)] || 0
    }
  }
  return {
    todayMinutes: buckets[todayKey] || 0,
    weekMinutes,
  }
}

/** 读取当前学生今日与近 7 天累计专注分钟数 */
export function readFocusMinutesSummary(now: Date = new Date()): FocusMinutesSummary {
  return summarizeFocusBuckets(readRawFocusBuckets(), now)
}
