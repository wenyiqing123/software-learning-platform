<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  Award,
  CalendarDays,
  Check,
  ChevronLeft,
  ChevronRight,
  CircleAlert,
  Flame,
  Lightbulb,
  Sparkles,
  Star,
  X,
} from '@lucide/vue'
import type { CheckinActionResult, CheckinDayItem, CheckinSummary } from '../api/types'
import CheckinBadgeGrid from './CheckinBadgeGrid.vue'
import SpringModal from './SpringModal.vue'

interface CalendarDayCell {
  date: string
  day: number
  state: 'golden' | 'manual' | 'unchecked'
  isToday: boolean
  isFuture: boolean
  item: CheckinDayItem | null
  ariaLabel: string
}

const props = withDefaults(defineProps<{
  open: boolean
  summary: CheckinSummary | null
  loading?: boolean
  submitting?: boolean
  error?: string
  lastReward?: CheckinActionResult | null
}>(), {
  loading: false,
  submitting: false,
  error: '',
  lastReward: null,
})

const emit = defineEmits<{
  close: []
  checkin: []
  'change-month': [month: string]
}>()

const closeBtnRef = ref<HTMLButtonElement | null>(null)
const WEEKDAY_HEADERS = ['一', '二', '三', '四', '五', '六', '日']

const QUALIFIED_REASON_LABELS: Record<string, string> = {
  READING: '课程阅读',
  QUIZ: '练习答题',
  REVIEW: '到期复习',
  FLASHCARD: '概念闪卡',
}

function parseMonthKey(raw: string | undefined, fallbackDate: string | undefined): { year: number; month: number } {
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

function formatMonthKey(year: number, month: number): string {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}`
}

function shiftMonthKey(raw: string, delta: number, fallbackDate?: string): string {
  const { year, month } = parseMonthKey(raw, fallbackDate)
  const totalMonths = year * 12 + (month - 1) + delta
  const nextYear = Math.floor(totalMonths / 12)
  const nextMonth = (totalMonths % 12 + 12) % 12 + 1
  return formatMonthKey(nextYear, nextMonth)
}

function getQualifiedReasonLabel(reason?: string | null): string {
  if (!reason) return ''
  return QUALIFIED_REASON_LABELS[reason] ?? ''
}

const currentMonthParts = computed(() => parseMonthKey(props.summary?.month, props.summary?.today))

const displayMonthLabel = computed(() => {
  const { year, month } = currentMonthParts.value
  return `${year}年${String(month).padStart(2, '0')}月`
})

const todayMonthKey = computed(() => {
  const today = props.summary?.today
  if (today && /^\d{4}-\d{2}/.test(today)) {
    return today.slice(0, 7)
  }
  return formatMonthKey(currentMonthParts.value.year, currentMonthParts.value.month)
})

const currentMonthKey = computed(() => formatMonthKey(currentMonthParts.value.year, currentMonthParts.value.month))

const isCurrentOrFutureMonth = computed(() => currentMonthKey.value >= todayMonthKey.value)

interface CalendarSpacerCell {
  kind: 'spacer'
  key: string
  position: 'leading' | 'trailing'
}

type CalendarGridSlot = ({ kind: 'day' } & CalendarDayCell) | CalendarSpacerCell

// 计算当月 1 号在周一起始日历中的前置空白格数（周一=0，周日=6）
const leadingSpacerCount = computed(() => {
  const { year, month } = currentMonthParts.value
  const utcDay = new Date(Date.UTC(year, month - 1, 1)).getUTCDay()
  return (utcDay + 6) % 7
})

const calendarDays = computed<CalendarDayCell[]>(() => {
  const summary = props.summary
  if (!summary) return []

  const todayKey = summary.today.slice(0, 10)
  const { year, month } = currentMonthParts.value
  const daysInMonth = new Date(Date.UTC(year, month, 0)).getUTCDate()
  const monthPrefix = formatMonthKey(year, month)
  const dayMap = new Map<string, CheckinDayItem>()
  for (const entry of summary.days || []) {
    if (entry?.date) {
      dayMap.set(entry.date.slice(0, 10), entry)
    }
  }

  const cells: CalendarDayCell[] = []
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

    cells.push({
      date,
      day,
      state,
      isToday,
      isFuture,
      item,
      ariaLabel: labelParts.join('，'),
    })
  }
  return cells
})

// 按每周 7 格分组成 row，补齐首尾占位格以严格满足 WAI-ARIA grid -> row -> gridcell 层级
const calendarWeeks = computed<CalendarGridSlot[][]>(() => {
  const days = calendarDays.value
  if (!days.length) return []

  const slots: CalendarGridSlot[] = []
  for (let i = 0; i < leadingSpacerCount.value; i++) {
    slots.push({ kind: 'spacer', key: `leading-${i}`, position: 'leading' })
  }
  for (const cell of days) {
    slots.push({ kind: 'day', ...cell })
  }
  const remainder = slots.length % 7
  if (remainder !== 0) {
    const trailingCount = 7 - remainder
    for (let i = 0; i < trailingCount; i++) {
      slots.push({ kind: 'spacer', key: `trailing-${i}`, position: 'trailing' })
    }
  }

  const weeks: CalendarGridSlot[][] = []
  for (let i = 0; i < slots.length; i += 7) {
    weeks.push(slots.slice(i, i + 7))
  }
  return weeks
})

const showRewardBanner = computed(() => Boolean(props.lastReward && !props.lastReward.alreadyCheckedIn))

const newlyUnlockedNames = computed(() => {
  const badges = props.lastReward?.newlyUnlockedBadges ?? []
  return badges.map((badge) => badge.name).filter(Boolean).join('、')
})

const todayQualifiedReasonLabel = computed(() => getQualifiedReasonLabel(props.summary?.qualifiedReason))

const unlockedBadgeCount = computed(() => (props.summary?.badges ?? []).filter((badge) => badge.unlocked).length)

function handleClose() {
  if (props.submitting) return
  emit('close')
}

function handleCheckin() {
  if (props.submitting || props.loading) return
  emit('checkin')
}

function handlePrevMonth() {
  if (!props.summary || props.loading) return
  emit('change-month', shiftMonthKey(currentMonthKey.value, -1, props.summary.today))
}

function handleNextMonth() {
  if (!props.summary || props.loading || isCurrentOrFutureMonth.value) return
  emit('change-month', shiftMonthKey(currentMonthKey.value, 1, props.summary.today))
}
</script>

<template>
  <SpringModal
    :open="open"
    :z-index="1250"
    :busy="submitting"
    backdrop-test-id="checkin-calendar-backdrop"
    :initial-focus="() => closeBtnRef"
    @close="handleClose"
  >
    <section
      class="checkin-modal-card"
      role="dialog"
      aria-modal="true"
      aria-label="每日签到与学习日历"
      data-testid="checkin-calendar-dialog"
    >
      <header class="checkin-modal-head">
        <div class="checkin-modal-title-group">
          <span class="checkin-modal-icon" aria-hidden="true">
            <CalendarDays :size="18" />
          </span>
          <div class="checkin-modal-title-copy">
            <h2>每日签到与学习日历</h2>
            <div v-if="summary" class="checkin-modal-stats">
              <span class="checkin-stat-pill">
                <Flame :size="13" aria-hidden="true" />
                <span>连续签到 {{ summary.currentStreak }} 天</span>
              </span>
              <span class="checkin-stat-pill is-accent">
                <Award :size="13" aria-hidden="true" />
                <span>累计 {{ summary.totalPoints }} 积分</span>
              </span>
            </div>
          </div>
        </div>
        <button
          ref="closeBtnRef"
          type="button"
          class="checkin-modal-close"
          aria-label="关闭签到日历"
          data-testid="checkin-modal-close"
          :disabled="submitting"
          @click="handleClose"
        >
          <X :size="16" aria-hidden="true" />
        </button>
      </header>

      <div class="checkin-modal-body">
        <div v-if="error" class="checkin-alert is-error" role="alert">
          <CircleAlert :size="16" aria-hidden="true" />
          <span>{{ error }}</span>
        </div>

        <div
          v-if="showRewardBanner && lastReward"
          class="checkin-alert is-reward"
          role="status"
          aria-live="polite"
          data-testid="checkin-reward-banner"
        >
          <Sparkles :size="16" aria-hidden="true" />
          <div class="checkin-reward-copy">
            <strong>今日签到成功 +{{ lastReward.pointsAwarded }} 分</strong>
            <span v-if="newlyUnlockedNames">新解锁徽章：{{ newlyUnlockedNames }}</span>
          </div>
        </div>

        <div v-if="loading && !summary" class="loading-row" role="status">
          <span class="spinner" aria-hidden="true"></span>
          <span>正在加载签到日历…</span>
        </div>

        <template v-else-if="summary">
          <section class="checkin-today-strip" aria-label="今日签到状态">
            <template v-if="!summary.checkedInToday">
              <div class="checkin-today-info">
                <strong>今日尚未签到</strong>
                <p>完成 1 节阅读 / 3 题练习 / 1 次复习 / 1 次闪卡即可点亮金星再 +10 分。</p>
                <p v-if="summary.streakAtRisk" class="checkin-streak-risk">
                  <Flame :size="14" aria-hidden="true" />
                  <span>今日签到即可延续连续签到</span>
                </p>
              </div>
              <button
                type="button"
                class="button button-dark checkin-submit-btn"
                data-testid="checkin-modal-submit"
                :disabled="submitting || loading"
                @click="handleCheckin"
              >
                <span v-if="submitting" class="button-spinner" aria-hidden="true"></span>
                <span>{{ submitting ? '签到中…' : '立即签到 +5' }}</span>
              </button>
            </template>

            <div v-else-if="!summary.qualifiedToday" class="checkin-today-done is-manual">
              <span class="checkin-today-badge" aria-hidden="true">
                <Check :size="16" />
              </span>
              <div class="checkin-today-info">
                <strong>今日已基础签到 (+5)</strong>
                <p>再完成 1 节阅读 / 3 题练习 / 1 次复习 / 1 次闪卡即可点亮金星再 +10 分</p>
              </div>
            </div>

            <div v-else class="checkin-today-done is-golden">
              <span class="checkin-today-badge" aria-hidden="true">
                <Star :size="16" />
              </span>
              <div class="checkin-today-info">
                <strong>今日已点亮金星 (+15)</strong>
                <p v-if="todayQualifiedReasonLabel">达成来源：{{ todayQualifiedReasonLabel }}</p>
                <p v-else>今日实质学习目标已达成，保持好节奏。</p>
              </div>
            </div>
          </section>

          <section class="checkin-calendar-panel" aria-label="月度签到日历" :aria-busy="loading">
            <div class="checkin-month-bar">
              <button
                type="button"
                class="checkin-month-btn"
                aria-label="上一月"
                data-testid="checkin-prev-month"
                :disabled="loading"
                @click="handlePrevMonth"
              >
                <ChevronLeft :size="16" aria-hidden="true" />
              </button>
              <strong class="checkin-month-label">{{ displayMonthLabel }}</strong>
              <button
                type="button"
                class="checkin-month-btn"
                aria-label="下一月"
                data-testid="checkin-next-month"
                :disabled="loading || isCurrentOrFutureMonth"
                @click="handleNextMonth"
              >
                <ChevronRight :size="16" aria-hidden="true" />
              </button>
            </div>

            <div class="checkin-calendar-grid" role="grid" :aria-label="`${displayMonthLabel}签到记录`">
              <div class="checkin-weekday-row" role="row">
                <span
                  v-for="weekday in WEEKDAY_HEADERS"
                  :key="weekday"
                  class="checkin-weekday-cell"
                  role="columnheader"
                  :aria-label="`星期${weekday}`"
                >
                  {{ weekday }}
                </span>
              </div>

              <div
                v-for="(week, weekIdx) in calendarWeeks"
                :key="`week-${weekIdx}`"
                class="checkin-calendar-row"
                role="row"
              >
                <template v-for="slot in week" :key="slot.kind === 'spacer' ? slot.key : slot.date">
                  <span
                    v-if="slot.kind === 'spacer'"
                    class="checkin-day-spacer"
                    role="gridcell"
                    aria-disabled="true"
                    :data-spacer="slot.position"
                  ></span>

                  <div
                    v-else
                    role="gridcell"
                    class="checkin-day-cell"
                    :class="[
                      `is-${slot.state}`,
                      { 'is-today': slot.isToday, 'is-future': slot.isFuture },
                    ]"
                    :data-date="slot.date"
                    :aria-current="slot.isToday ? 'date' : undefined"
                    :aria-label="slot.ariaLabel"
                  >
                    <span class="checkin-day-num">{{ slot.day }}</span>
                    <span class="checkin-day-mark" aria-hidden="true">
                      <Star v-if="slot.state === 'golden'" :size="12" />
                      <Check v-else-if="slot.state === 'manual'" :size="12" />
                      <span v-else class="checkin-day-dot"></span>
                    </span>
                  </div>
                </template>
              </div>
            </div>

            <div class="checkin-legend" aria-label="日历图例">
              <span class="checkin-legend-item is-golden">
                <Star :size="12" aria-hidden="true" />
                <span>金星学习日</span>
              </span>
              <span class="checkin-legend-item is-manual">
                <Check :size="12" aria-hidden="true" />
                <span>基础签到日</span>
              </span>
              <span class="checkin-legend-item is-unchecked">
                <span class="checkin-day-dot" aria-hidden="true"></span>
                <span>未签到</span>
              </span>
            </div>
          </section>

          <p v-if="summary.dailyTip" class="checkin-daily-tip">
            <Lightbulb :size="15" aria-hidden="true" />
            <span>{{ summary.dailyTip }}</span>
          </p>

          <section class="checkin-badges-section" aria-label="学习徽章">
            <div class="checkin-badges-head">
              <h3>学习徽章</h3>
              <span class="checkin-badges-count">已解锁 {{ unlockedBadgeCount }} / {{ summary.badges.length }}</span>
            </div>
            <CheckinBadgeGrid :badges="summary.badges" compact />
          </section>
        </template>
      </div>
    </section>
  </SpringModal>
</template>

<style scoped>
.checkin-modal-card {
  width: min(640px, 100%);
  min-width: 0;
  max-height: min(88dvh, 780px);
  display: flex;
  flex-direction: column;
  background: var(--surface);
  color: var(--text);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.checkin-modal-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px;
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-soft);
}

.checkin-modal-title-group {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
}

.checkin-modal-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 36px;
  height: 36px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-sm);
}

.checkin-modal-title-copy {
  display: grid;
  gap: 6px;
  min-width: 0;
}

.checkin-modal-title-copy h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 650;
  line-height: 1.35;
  overflow-wrap: anywhere;
}

.checkin-modal-stats {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.checkin-stat-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.checkin-stat-pill.is-accent {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 24%, transparent);
}

.checkin-modal-close {
  display: grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  padding: 0;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.checkin-modal-close:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.checkin-modal-close:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.checkin-modal-body {
  display: grid;
  gap: 14px;
  padding: 16px 20px 20px;
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior: contain;
  min-width: 0;
}

.checkin-alert {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.checkin-alert > svg {
  flex: none;
  margin-top: 2px;
}

.checkin-alert.is-error {
  color: var(--danger);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
}

.checkin-alert.is-reward {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 28%, transparent);
}

.checkin-reward-copy {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.checkin-reward-copy strong {
  font-size: var(--fs-small);
  font-weight: 650;
}

.checkin-reward-copy span {
  font-size: var(--fs-caption);
}

.checkin-today-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
  min-width: 0;
}

.checkin-today-info {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.checkin-today-info strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  line-height: 1.35;
}

.checkin-today-info p {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.checkin-streak-risk {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  width: fit-content;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  color: var(--warning-strong);
  background: var(--warning-soft);
  font-weight: 600;
}

.checkin-submit-btn {
  flex: none;
  white-space: nowrap;
}

.checkin-today-done {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  min-width: 0;
}

.checkin-today-badge {
  display: grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-sm);
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.checkin-today-done.is-golden .checkin-today-badge {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.checkin-calendar-panel {
  display: grid;
  gap: 10px;
  padding: 14px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  min-width: 0;
}

.checkin-month-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.checkin-month-label {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}

.checkin-month-btn {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.checkin-month-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.checkin-month-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.checkin-calendar-grid {
  display: grid;
  gap: 6px;
  min-width: 0;
}

.checkin-weekday-row,
.checkin-calendar-row {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
  min-width: 0;
}

.checkin-weekday-cell {
  text-align: center;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 600;
  padding: 2px 0;
}

.checkin-day-spacer {
  min-width: 0;
}

.checkin-day-cell {
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 3px;
  min-width: 0;
  min-height: 46px;
  padding: 6px 4px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  color: var(--text-subtle);
  font-variant-numeric: tabular-nums;
}

.checkin-day-cell.is-future {
  background: transparent;
  border-style: dashed;
}

.checkin-day-cell.is-manual {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 28%, transparent);
}

.checkin-day-cell.is-golden {
  color: var(--warning-strong);
  background: var(--warning-soft);
  border-color: color-mix(in srgb, var(--warning) 36%, transparent);
}

.checkin-day-cell.is-today {
  border-color: var(--accent);
  box-shadow: inset 0 0 0 1px var(--accent);
}

.checkin-day-num {
  font-size: var(--fs-caption);
  font-weight: 600;
  line-height: 1.2;
}

.checkin-day-cell.is-today .checkin-day-num {
  font-weight: 700;
}

.checkin-day-mark {
  display: grid;
  place-items: center;
  height: 14px;
}

.checkin-day-dot {
  width: 5px;
  height: 5px;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  opacity: 0.6;
}

.checkin-legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding-top: 4px;
  border-top: 1px solid var(--border-soft);
}

.checkin-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.checkin-legend-item.is-golden svg {
  color: var(--warning-strong);
}

.checkin-legend-item.is-manual svg {
  color: var(--accent-strong);
}

.checkin-daily-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0;
  padding: 10px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.checkin-daily-tip svg {
  flex: none;
  margin-top: 2px;
  color: var(--warning);
}

.checkin-badges-section {
  display: grid;
  gap: 10px;
  min-width: 0;
}

.checkin-badges-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.checkin-badges-head h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
}

.checkin-badges-count {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

@media (max-width: 620px) {
  .checkin-modal-head {
    padding: 14px 16px;
  }

  .checkin-modal-body {
    padding: 14px 16px 16px;
    gap: 12px;
  }

  .checkin-today-strip {
    flex-direction: column;
    align-items: stretch;
  }

  .checkin-submit-btn {
    width: 100%;
  }

  .checkin-calendar-panel {
    padding: 10px;
  }

  .checkin-calendar-grid,
  .checkin-weekday-row,
  .checkin-calendar-row {
    gap: 4px;
  }

  .checkin-day-cell {
    min-height: 44px;
    padding: 4px 2px;
  }
}
</style>
