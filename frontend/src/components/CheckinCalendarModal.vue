<script setup lang="ts">
import { computed, ref, watch } from 'vue'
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
import type { CheckinActionResult, CheckinSummary } from '../api/types'
import {
  WEEKDAY_HEADERS,
  buildCalendarWeeks,
  formatMonthKey,
  formatMonthLabel,
  getQualifiedReasonLabel,
  parseMonthKey,
  resolveTodayMonthKey,
  shiftMonthKey,
} from '../domain/checkinCalendar'
import CheckinBadgeGrid from './CheckinBadgeGrid.vue'
import SpringModal from './SpringModal.vue'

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
const activeTab = ref<'calendar' | 'badges'>('calendar')
const calendarTabRef = ref<HTMLButtonElement | null>(null)
const badgesTabRef = ref<HTMLButtonElement | null>(null)

watch(() => props.open, (isOpen) => {
  if (isOpen) {
    activeTab.value = 'calendar'
  }
})

const currentMonthParts = computed(() => parseMonthKey(props.summary?.month, props.summary?.today))

const displayMonthLabel = computed(() => formatMonthLabel(currentMonthParts.value.year, currentMonthParts.value.month))

const todayMonthKey = computed(() => resolveTodayMonthKey(props.summary))

const currentMonthKey = computed(() => formatMonthKey(currentMonthParts.value.year, currentMonthParts.value.month))

const isCurrentOrFutureMonth = computed(() => currentMonthKey.value >= todayMonthKey.value)

// 记录切月方向：上一月向右滑出/左侧滑入，下一月向左滑出/右侧滑入
const monthSlideDirection = ref<'prev' | 'next'>('next')
watch(currentMonthKey, (nextKey, prevKey) => {
  if (!prevKey || nextKey === prevKey) return
  monthSlideDirection.value = nextKey < prevKey ? 'prev' : 'next'
})
const monthTransitionName = computed(() => (
  monthSlideDirection.value === 'prev' ? 'checkin-slide-prev' : 'checkin-slide-next'
))
const monthLabelTransitionName = computed(() => (
  monthSlideDirection.value === 'prev' ? 'checkin-label-prev' : 'checkin-label-next'
))

// 固定按 6 周 42 格构建并补齐邻月弱化日期，彻底消除切月时的高度与滚动条变化
const calendarWeeks = computed(() => buildCalendarWeeks(props.summary, { fixedWeeks: 6 }))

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
  monthSlideDirection.value = 'prev'
  emit('change-month', shiftMonthKey(currentMonthKey.value, -1, props.summary.today))
}

function handleNextMonth() {
  if (!props.summary || props.loading || isCurrentOrFutureMonth.value) return
  monthSlideDirection.value = 'next'
  emit('change-month', shiftMonthKey(currentMonthKey.value, 1, props.summary.today))
}

function selectTab(tab: 'calendar' | 'badges') {
  activeTab.value = tab
}

function onTabKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowRight' || event.key === 'ArrowLeft') {
    event.preventDefault()
    const next = activeTab.value === 'calendar' ? 'badges' : 'calendar'
    activeTab.value = next
    const targetRef = next === 'calendar' ? calendarTabRef : badgesTabRef
    targetRef.value?.focus()
  } else if (event.key === 'Home') {
    event.preventDefault()
    activeTab.value = 'calendar'
    calendarTabRef.value?.focus()
  } else if (event.key === 'End') {
    event.preventDefault()
    activeTab.value = 'badges'
    badgesTabRef.value?.focus()
  }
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

          <div class="checkin-modal-tabs" role="tablist" aria-label="签到弹窗内容切换" @keydown="onTabKeydown">
            <button
              id="checkin-tab-calendar"
              ref="calendarTabRef"
              type="button"
              role="tab"
              class="checkin-modal-tab"
              :class="{ 'is-active': activeTab === 'calendar' }"
              :aria-selected="activeTab === 'calendar'"
              aria-controls="checkin-panel-calendar"
              :tabindex="activeTab === 'calendar' ? 0 : -1"
              data-testid="checkin-tab-calendar"
              @click="selectTab('calendar')"
            >
              <CalendarDays :size="14" aria-hidden="true" />
              <span>月度日历</span>
            </button>
            <button
              id="checkin-tab-badges"
              ref="badgesTabRef"
              type="button"
              role="tab"
              class="checkin-modal-tab"
              :class="{ 'is-active': activeTab === 'badges' }"
              :aria-selected="activeTab === 'badges'"
              aria-controls="checkin-panel-badges"
              :tabindex="activeTab === 'badges' ? 0 : -1"
              data-testid="checkin-tab-badges"
              @click="selectTab('badges')"
            >
              <Award :size="14" aria-hidden="true" />
              <span>学习徽章</span>
              <span class="checkin-tab-count">{{ unlockedBadgeCount }}/{{ summary.badges.length }}</span>
            </button>
          </div>

          <div class="checkin-tab-panels">
            <section
              id="checkin-panel-calendar"
              role="tabpanel"
              aria-labelledby="checkin-tab-calendar"
              class="checkin-calendar-panel checkin-tab-panel"
              :class="{ 'is-hidden': activeTab !== 'calendar' }"
              :aria-hidden="activeTab !== 'calendar'"
              :inert="activeTab !== 'calendar' ? true : undefined"
              :aria-busy="loading"
              :data-slide-direction="monthSlideDirection"
            >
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
              <div class="checkin-month-label-viewport">
                <Transition :name="monthLabelTransitionName">
                  <strong :key="currentMonthKey" class="checkin-month-label">{{ displayMonthLabel }}</strong>
                </Transition>
              </div>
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

              <div class="checkin-calendar-viewport">
                <Transition :name="monthTransitionName">
                  <div :key="currentMonthKey" class="checkin-calendar-weeks" role="rowgroup">
                    <div
                      v-for="(week, weekIdx) in calendarWeeks"
                      :key="`${currentMonthKey}-week-${weekIdx}`"
                      class="checkin-calendar-row"
                      role="row"
                    >
                      <template v-for="slot in week" :key="slot.kind === 'spacer' ? slot.key : slot.date">
                        <div
                          v-if="slot.kind === 'spacer'"
                          class="checkin-day-spacer is-outside"
                          role="gridcell"
                          aria-disabled="true"
                          :data-spacer="slot.position"
                          :data-outside-date="slot.date"
                          :aria-label="slot.ariaLabel"
                        >
                          <span class="checkin-day-num">{{ slot.day }}</span>
                          <span class="checkin-day-mark" aria-hidden="true"></span>
                        </div>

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
                </Transition>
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

            <section
              id="checkin-panel-badges"
              role="tabpanel"
              aria-labelledby="checkin-tab-badges"
              class="checkin-badges-section checkin-tab-panel"
              :class="{ 'is-hidden': activeTab !== 'badges' }"
              :aria-hidden="activeTab !== 'badges'"
              :inert="activeTab !== 'badges' ? true : undefined"
            >
              <div class="checkin-badges-head">
                <h3>学习徽章</h3>
                <span class="checkin-badges-count">已解锁 {{ unlockedBadgeCount }} / {{ summary.badges.length }}</span>
              </div>
              <div class="checkin-badges-body">
                <CheckinBadgeGrid :badges="summary.badges" compact />
              </div>
            </section>
          </div>

          <p v-if="summary.dailyTip" class="checkin-daily-tip">
            <Lightbulb :size="15" aria-hidden="true" />
            <span>{{ summary.dailyTip }}</span>
          </p>
        </template>
      </div>
    </section>
  </SpringModal>
</template>

<style scoped>
.checkin-modal-card {
  width: min(640px, 100%);
  min-width: 0;
  max-height: min(94dvh, 820px);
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
  padding: 12px 20px;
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
  gap: 4px;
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
  gap: 8px;
  padding: 10px 20px 12px;
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior: contain;
  min-width: 0;
}

.checkin-modal-tabs {
  display: inline-grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: center;
  gap: 4px;
  width: 100%;
  padding: 3px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.checkin-modal-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 30px;
  padding: 3px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font: inherit;
  font-size: var(--fs-small);
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: background-color var(--motion), color var(--motion), box-shadow var(--motion);
}

.checkin-modal-tab:hover {
  color: var(--text);
}

.checkin-modal-tab.is-active {
  background: var(--surface);
  color: var(--accent-strong);
  font-weight: 600;
  box-shadow: var(--shadow-xs);
}

.checkin-tab-count {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  line-height: 1.3;
  font-variant-numeric: tabular-nums;
  color: var(--text-subtle);
  background: var(--surface-tint);
}

.checkin-modal-tab.is-active .checkin-tab-count {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.checkin-alert {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 7px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.45;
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
  padding: 8px 12px;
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

.checkin-tab-panels {
  display: grid;
  min-width: 0;
  overflow-x: clip;
}

.checkin-tab-panel {
  grid-area: 1 / 1;
  min-width: 0;
  opacity: 1;
  visibility: visible;
  transform: none;
}

.checkin-tab-panel.is-hidden {
  opacity: 0;
  visibility: hidden;
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .checkin-tab-panel {
    transition:
      opacity 220ms var(--ease-out-expo),
      transform 260ms var(--ease-out-expo),
      visibility 0s linear 0s;
  }

  .checkin-tab-panel.is-hidden {
    transition:
      opacity 180ms var(--ease-out-expo),
      transform 220ms var(--ease-out-expo),
      visibility 0s linear 220ms;
  }

  .checkin-calendar-panel.is-hidden {
    transform: translate3d(-12px, 0, 0);
  }

  .checkin-badges-section.is-hidden {
    transform: translate3d(12px, 0, 0);
  }
}

.checkin-calendar-panel {
  display: grid;
  align-content: space-between;
  gap: 6px;
  padding: 10px 14px;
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

.checkin-month-label-viewport {
  position: relative;
  flex: 1 1 auto;
  min-width: 0;
  height: 22px;
  display: grid;
  place-items: center;
  overflow: hidden;
}

.checkin-month-label {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.checkin-month-btn {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion), transform 150ms ease-out;
}

.checkin-month-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.checkin-month-btn:not(:disabled):active {
  transform: scale(0.96);
}

.checkin-month-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.checkin-calendar-grid {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.checkin-calendar-viewport {
  position: relative;
  overflow: hidden;
  padding-bottom: 1px;
  min-width: 0;
}

.checkin-calendar-weeks {
  display: grid;
  align-content: start;
  gap: 4px;
  width: 100%;
  min-width: 0;
}

/* 月份切换左右滑动：新旧月份并排同步位移，避免空白闪断 */
.checkin-slide-prev-enter-active,
.checkin-slide-prev-leave-active,
.checkin-slide-next-enter-active,
.checkin-slide-next-leave-active {
  transition: transform 280ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1)), opacity 220ms ease-out;
}

.checkin-slide-prev-leave-active,
.checkin-slide-next-leave-active {
  position: absolute;
  top: 0;
  left: 0;
  width: 100%;
  pointer-events: none;
}

.checkin-slide-prev-enter-from {
  transform: translateX(calc(-100% - 12px));
  opacity: 0.65;
}

.checkin-slide-prev-leave-to {
  transform: translateX(calc(100% + 12px));
  opacity: 0.65;
}

.checkin-slide-next-enter-from {
  transform: translateX(calc(100% + 12px));
  opacity: 0.65;
}

.checkin-slide-next-leave-to {
  transform: translateX(calc(-100% - 12px));
  opacity: 0.65;
}

/* 月份标题同步方向轻滑 */
.checkin-label-prev-enter-active,
.checkin-label-prev-leave-active,
.checkin-label-next-enter-active,
.checkin-label-next-leave-active {
  transition: transform 240ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1)), opacity 180ms ease-out;
}

.checkin-label-prev-leave-active,
.checkin-label-next-leave-active {
  position: absolute;
  pointer-events: none;
}

.checkin-label-prev-enter-from {
  transform: translateX(-18px);
  opacity: 0;
}

.checkin-label-prev-leave-to {
  transform: translateX(18px);
  opacity: 0;
}

.checkin-label-next-enter-from {
  transform: translateX(18px);
  opacity: 0;
}

.checkin-label-next-leave-to {
  transform: translateX(-18px);
  opacity: 0;
}

.checkin-weekday-row,
.checkin-calendar-row {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 4px;
  min-width: 0;
}

.checkin-weekday-cell {
  text-align: center;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 600;
  padding: 1px 0;
}

.checkin-day-spacer {
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 1px;
  min-width: 0;
  min-height: 36px;
  padding: 3px 4px;
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
  background: transparent;
  color: var(--text-subtle);
  opacity: 0.42;
  font-variant-numeric: tabular-nums;
  user-select: none;
}

.checkin-day-cell {
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 1px;
  min-width: 0;
  min-height: 36px;
  padding: 3px 4px;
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
  height: 12px;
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
  padding: 7px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.checkin-daily-tip svg {
  flex: none;
  margin-top: 2px;
  color: var(--warning);
}

.checkin-badges-section {
  display: grid;
  grid-template-rows: auto 1fr;
  gap: 10px;
  padding: 10px 14px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  min-width: 0;
}

.checkin-badges-body {
  display: grid;
  align-content: center;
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

@media (max-height: 760px) {
  .checkin-modal-head {
    padding: 10px 18px;
  }

  .checkin-modal-body {
    gap: 6px;
    padding: 8px 18px 10px;
  }

  .checkin-alert {
    padding: 6px 10px;
  }

  .checkin-today-strip {
    padding: 7px 12px;
  }

  .checkin-calendar-panel,
  .checkin-badges-section {
    padding: 8px 12px;
  }

  .checkin-day-spacer,
  .checkin-day-cell {
    min-height: 34px;
    padding: 2px;
  }

  .checkin-daily-tip {
    padding: 6px 10px;
  }
}

@media (max-width: 620px) {
  .checkin-modal-head {
    padding: 12px 16px;
  }

  .checkin-modal-body {
    padding: 12px 16px 14px;
    gap: 10px;
  }

  .checkin-today-strip {
    flex-direction: column;
    align-items: stretch;
  }

  .checkin-submit-btn {
    width: 100%;
  }

  .checkin-calendar-panel,
  .checkin-badges-section {
    padding: 10px;
  }

  .checkin-calendar-grid,
  .checkin-calendar-weeks,
  .checkin-weekday-row,
  .checkin-calendar-row {
    gap: 4px;
  }

  .checkin-day-spacer,
  .checkin-day-cell {
    min-height: 40px;
    padding: 4px 2px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .checkin-slide-prev-enter-active,
  .checkin-slide-prev-leave-active,
  .checkin-slide-next-enter-active,
  .checkin-slide-next-leave-active,
  .checkin-label-prev-enter-active,
  .checkin-label-prev-leave-active,
  .checkin-label-next-enter-active,
  .checkin-label-next-leave-active {
    transition: opacity 150ms ease-out;
  }

  .checkin-slide-prev-enter-from,
  .checkin-slide-prev-leave-to,
  .checkin-slide-next-enter-from,
  .checkin-slide-next-leave-to,
  .checkin-label-prev-enter-from,
  .checkin-label-prev-leave-to,
  .checkin-label-next-enter-from,
  .checkin-label-next-leave-to {
    transform: none;
    opacity: 0;
  }
}
</style>
