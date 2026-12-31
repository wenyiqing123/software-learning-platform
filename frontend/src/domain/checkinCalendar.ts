import type { CheckinDayItem, CheckinSummary } from '../api/types'

export const WEEKDAY_HEADERS = ['一', '二', '三', '四', '五', '六', '日'] as const

export const QUALIFIED_REASON_LABELS: Record<string, string> = {
  READING: '课程阅读',
  QUIZ: '练习答题',
  REVIEW: '到期复习',
  FLASHCARD: '概念闪卡',
}

export interface CalendarDayCell {
  date: string
  day: number
  state: 'golden' | 'manual' | 'unchecked'
  isToday: boolean
  isFuture: boolean
  item: CheckinDayItem | null
  ariaLabel: string
}

export interface CalendarSpacerCell {
  kind: 'spacer'
  key: string
  position: 'leading' | 'trailing'
  date: string
  day: number
  ariaLabel: string
}

export interface BuildCalendarWeeksOptions {
  /** 固定渲染的周数（如传入 6 则统一补足 6 行 42 格，避免切月高度跳动） */
  fixedWeeks?: number
}

export type CalendarGridSlot = ({ kind: 'day' } & CalendarDayCell) | CalendarSpacerCell

export function getQualifiedReasonLabel(reason?: string | null): string {
  if (!reason) return ''
  return QUALIFIED_REASON_LABELS[reason] ?? ''
}

export function parseMonthKey(
  raw: string | undefined,
  fallbackDate: string | undefined,
): { year: number; month: number } {
  const candidate = raw && /^\d{4}-\d{2}$/.test(raw)
    ? raw
    : fallbackDate && /^\d{4}-\d{2}/.test(fallbackDate)
      ? fallbackDate.slice(0, 7)
      : '2026-01'
  const [yStr, mStr] = candidate.split('-')
  const year = Number(yStr)
  const month = Number(mStr)
  if (!Number.isFinite(year) || !Number.isFinite(month) || month < 1 || month > 12) {
    return { year: 2026, month: 1 }
  }
  return { year, month }
}

export function formatMonthKey(year: number, month: number): string {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}`
}

export function shiftMonthKey(raw: string, delta: number, fallbackDate?: string): string {
  const { year, month } = parseMonthKey(raw, fallbackDate)
  const totalMonths = year * 12 + (month - 1) + delta
  const nextYear = Math.floor(totalMonths / 12)
  const nextMonth = ((totalMonths % 12) + 12) % 12 + 1
  return formatMonthKey(nextYear, nextMonth)
}

export function formatMonthLabel(year: number, month: number): string {
  return `${year}年${String(month).padStart(2, '0')}月`
}

export function resolveTodayMonthKey(summary: Pick<CheckinSummary, 'month' | 'today'> | null | undefined): string {
  const today = summary?.today
  if (today && /^\d{4}-\d{2}/.test(today)) {
    return today.slice(0, 7)
  }
  const { year, month } = parseMonthKey(summary?.month, summary?.today)
  return formatMonthKey(year, month)
}

/**
 * 构建周一起始的 UTC 月度日历网格，首尾补邻月日期占位格以满足 WAI-ARIA grid -> row -> gridcell 结构。
 */
export function buildCalendarWeeks(
  summary: CheckinSummary | null | undefined,
  options?: BuildCalendarWeeksOptions,
): CalendarGridSlot[][] {
  if (!summary) return []

  const todayKey = summary.today.slice(0, 10)
  const { year, month } = parseMonthKey(summary.month, summary.today)
  const daysInMonth = new Date(Date.UTC(year, month, 0)).getUTCDate()
  const leadingSpacerCount = (new Date(Date.UTC(year, month - 1, 1)).getUTCDay() + 6) % 7
  const monthPrefix = formatMonthKey(year, month)
  const prevMonthKey = shiftMonthKey(monthPrefix, -1, summary.today)
  const { year: prevYear, month: prevMonth } = parseMonthKey(prevMonthKey, summary.today)
  const daysInPrevMonth = new Date(Date.UTC(prevYear, prevMonth, 0)).getUTCDate()
  const nextMonthKey = shiftMonthKey(monthPrefix, 1, summary.today)
  const { year: nextYear, month: nextMonth } = parseMonthKey(nextMonthKey, summary.today)

  const dayMap = new Map<string, CheckinDayItem>()
  for (const entry of summary.days || []) {
    if (entry?.date) {
      dayMap.set(entry.date.slice(0, 10), entry)
    }
  }

  const slots: CalendarGridSlot[] = []
  for (let i = 0; i < leadingSpacerCount; i++) {
    const day = daysInPrevMonth - leadingSpacerCount + 1 + i
    const date = `${prevMonthKey}-${String(day).padStart(2, '0')}`
    slots.push({
      kind: 'spacer',
      key: `leading-${date}`,
      position: 'leading',
      date,
      day,
      ariaLabel: `${prevYear}年${prevMonth}月${day}日（非本月）`,
    })
  }

  for (let day = 1; day <= daysInMonth; day++) {
    const date = `${monthPrefix}-${String(day).padStart(2, '0')}`
    const item = dayMap.get(date) ?? null
    const isToday = date === todayKey
    const isFuture = date > todayKey
    const state: CalendarDayCell['state'] = item
      ? item.studyQualified
        ? 'golden'
        : 'manual'
      : 'unchecked'

    const labelParts = [`${year}年${month}月${day}日`]
    if (isToday) labelParts.push('今天')
    if (state === 'golden') {
      labelParts.push('金星学习日')
      const reasonLabel = getQualifiedReasonLabel(item?.qualifiedReason)
      if (reasonLabel) labelParts.push(reasonLabel)
      if (item && item.pointsEarned > 0) labelParts.push(`+${item.pointsEarned} 分`)
    } else if (state === 'manual') {
      labelParts.push('基础签到日')
      if (item && item.pointsEarned > 0) labelParts.push(`+${item.pointsEarned} 分`)
    } else if (isFuture) {
      labelParts.push('未到日期')
    } else {
      labelParts.push('未签到')
    }

    slots.push({
      kind: 'day',
      date,
      day,
      state,
      isToday,
      isFuture,
      item,
      ariaLabel: labelParts.join('，'),
    })
  }

  const naturalWeeks = Math.ceil(slots.length / 7)
  const targetWeeks = options?.fixedWeeks && options.fixedWeeks > naturalWeeks
    ? options.fixedWeeks
    : naturalWeeks
  const trailingCount = targetWeeks * 7 - slots.length
  for (let i = 0; i < trailingCount; i++) {
    const day = i + 1
    const date = `${nextMonthKey}-${String(day).padStart(2, '0')}`
    slots.push({
      kind: 'spacer',
      key: `trailing-${date}`,
      position: 'trailing',
      date,
      day,
      ariaLabel: `${nextYear}年${nextMonth}月${day}日（非本月）`,
    })
  }

  const weeks: CalendarGridSlot[][] = []
  for (let i = 0; i < slots.length; i += 7) {
    weeks.push(slots.slice(i, i + 7))
  }
  return weeks
}
