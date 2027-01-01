<script setup lang="ts">
import { inject, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { routerKey } from 'vue-router'
import {
  ArrowRight,
  BellRing,
  BookOpenCheck,
  CheckCircle2,
  Coffee,
  Pause,
  Play,
  RotateCcw,
  Timer,
} from '@lucide/vue'
import { useFocusTimer, type FocusablePlanTask } from '../composables/useFocusTimer'
import { vSquashTrack } from '../directives/vSquashTrack'

export type { FocusablePlanTask }

const props = withDefaults(
  defineProps<{
    tasks?: FocusablePlanTask[]
  }>(),
  {
    tasks: () => [],
  },
)

const router = inject(routerKey, null)
const timer = useFocusTimer()
const cardRef = ref<HTMLElement | null>(null)
let isReportingVisible = false
let visibilityObserver: IntersectionObserver | null = null

function reportHostVisibility(next: boolean) {
  if (next === isReportingVisible) return
  isReportingVisible = next
  timer.setInlineHostVisible(next)
}

onMounted(() => {
  if (typeof IntersectionObserver !== 'undefined' && cardRef.value) {
    visibilityObserver = new IntersectionObserver(
      (entries) => {
        const visible = entries.some((entry) => entry.isIntersecting)
        reportHostVisibility(visible)
      },
      { threshold: 0.05 },
    )
    visibilityObserver.observe(cardRef.value)
  } else {
    reportHostVisibility(true)
  }
})

onBeforeUnmount(() => {
  if (visibilityObserver) {
    visibilityObserver.disconnect()
    visibilityObserver = null
  }
  reportHostVisibility(false)
})

watch(
  () => props.tasks,
  (next) => {
    timer.syncTasks(next || [])
  },
  { immediate: true, deep: true },
)

function onTaskSelectChange(event: Event) {
  const raw = (event.target as HTMLSelectElement).value
  timer.selectTask(raw === '' ? null : Number(raw))
}

function formatTaskOptionLabel(item: FocusablePlanTask): string {
  if (item.state === 'COMPLETED') return `${item.title}（已完成·复盘）`
  if (item.state === 'SKIPPED') return `${item.title}（已跳过）`
  return item.title
}

function jumpToTask(path?: string) {
  if (!path || !router || typeof router.push !== 'function') return
  void router.push(path)
}
</script>

<template>
  <section ref="cardRef" class="pomodoro-card no-print" data-testid="pomodoro-timer" aria-label="学习专注番茄钟">
    <div class="pomodoro-head">
      <div class="pomodoro-title-group">
        <span class="pomodoro-icon"><Timer :size="17" /></span>
        <h3>番茄专注计时</h3>
      </div>

      <div
        v-squash-track="{ itemSelector: '.pomodoro-preset-btn', variant: 'surface' }"
        class="pomodoro-presets"
        role="group"
        aria-label="专注时长预设"
      >
        <button
          v-for="preset in timer.presets"
          :key="preset.key"
          type="button"
          class="pomodoro-preset-btn"
          :class="{ active: timer.selectedPresetKey.value === preset.key }"
          :data-testid="`pomodoro-preset-${preset.key}`"
          @click="timer.selectPreset(preset.key)"
        >
          {{ preset.label }}
        </button>
      </div>
    </div>

    <div class="pomodoro-body">
      <div class="pomodoro-clock-wrap">
        <strong class="pomodoro-clock" data-testid="pomodoro-clock">
          {{ timer.formattedClock.value }}
        </strong>
        <div class="pomodoro-bar">
          <i :style="{ width: `${timer.progressPct.value}%` }"></i>
        </div>
      </div>

      <div class="pomodoro-controls">
        <label class="pomodoro-task-picker">
          <span>关联任务</span>
          <select
            :value="timer.selectedTaskId.value ?? ''"
            aria-label="专注关联任务"
            data-testid="pomodoro-task-select"
            @change="onTaskSelectChange"
          >
            <option value="">自由专注（不绑定具体计划项）</option>
            <option
              v-for="t in timer.selectableTasks.value"
              :key="t.id"
              :value="t.id"
            >
              {{ formatTaskOptionLabel(t) }}
            </option>
          </select>
        </label>
        <div class="pomodoro-actions">
          <button
            type="button"
            class="button button-dark button-small"
            data-testid="pomodoro-toggle"
            @click="timer.toggleRun()"
          >
            <Pause v-if="timer.running.value" :size="14" />
            <Play v-else :size="14" />
            <span>
              {{
                timer.running.value
                  ? '暂停'
                  : timer.phase.value === 'paused' &&
                      timer.remainingSeconds.value < timer.totalDurationSeconds.value
                    ? '继续计时'
                    : '开始专注'
              }}
            </span>
          </button>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="pomodoro-reset"
            @click="timer.resetTimer()"
          >
            <RotateCcw :size="14" />重置
          </button>
        </div>
      </div>
    </div>

    <div class="pomodoro-stats-bar" data-testid="focus-minutes-summary">
      <span>今日已专注 <strong>{{ timer.focusMinutesSummary.value.todayMinutes }}</strong> 分钟</span>
      <span>近 7 天累计 <strong>{{ timer.focusMinutesSummary.value.weekMinutes }}</strong> 分钟</span>
    </div>

    <div v-if="timer.focusedTask.value && !timer.finishedNotice.value" class="pomodoro-focus-row">
      <p class="pomodoro-subcopy">
        正在围绕「{{ timer.focusedTaskTitle.value }}」保持专注 · 切往其他页面后自动切换为右下角全局悬浮倒计时，计时结束不会跳过真实学习验收校验。
      </p>
      <div class="pomodoro-focus-meta">
        <span
          v-if="timer.focusedTask.value.state === 'COMPLETED'"
          class="pomodoro-done-chip"
        >
          <CheckCircle2 :size="12" aria-hidden="true" />已完成
        </span>
        <button
          v-if="timer.focusedTask.value.path"
          type="button"
          class="pomodoro-jump-link"
          data-testid="pomodoro-jump-task"
          @click="jumpToTask(timer.focusedTask.value.path)"
        >
          <span>前往该任务学习页</span>
          <ArrowRight :size="13" aria-hidden="true" />
        </button>
      </div>
    </div>
    <p v-else-if="timer.isActiveSession.value && !timer.finishedNotice.value" class="pomodoro-subcopy">
      自由专注进行中 · 切换到课程阅读、练习或 AI 助教页时将自动显示悬浮倒计时。
    </p>

    <div
      v-if="timer.verificationFeedback.value"
      class="pomodoro-verify-banner"
      :class="`is-${timer.verificationFeedback.value.kind}`"
      role="status"
    >
      <span>{{ timer.verificationFeedback.value.message }}</span>
      <button
        v-if="
          timer.verificationFeedback.value.kind === 'blocked' &&
          timer.verificationFeedback.value.taskPath
        "
        type="button"
        class="pomodoro-jump-link"
        @click="jumpToTask(timer.verificationFeedback.value.taskPath)"
      >
        <span>前往完成学习</span>
        <ArrowRight :size="13" aria-hidden="true" />
      </button>
    </div>

    <div
      v-if="timer.finishedNotice.value"
      class="pomodoro-finish-alert"
      role="status"
      data-testid="pomodoro-finish-alert"
    >
      <div class="pomodoro-finish-copy">
        <BellRing :size="14" aria-hidden="true" />
        <span>{{ timer.finishedNotice.value }}</span>
      </div>
      <div class="pomodoro-finish-actions">
        <template v-if="!timer.currentPreset.value.isBreak">
          <button
            v-if="timer.focusedTask.value && timer.focusedTask.value.state === 'PENDING'"
            type="button"
            class="button button-dark button-small"
            :disabled="timer.verifyingTask.value"
            data-testid="pomodoro-verify-complete"
            @click="timer.completeFocusedTask()"
          >
            <BookOpenCheck :size="14" />
            <span>{{ timer.verifyingTask.value ? '核验中…' : '核验并标记完成' }}</span>
          </button>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="pomodoro-start-break"
            @click="timer.startBreak()"
          >
            <Coffee :size="14" />
            <span>休息 5 分钟</span>
          </button>
        </template>
        <button
          v-else
          type="button"
          class="button button-dark button-small"
          data-testid="pomodoro-next-round"
          @click="timer.startNextFocusRound()"
        >
          <Play :size="14" />
          <span>开始下一轮专注</span>
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.pomodoro-card {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}
.pomodoro-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
}
.pomodoro-title-group {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.pomodoro-icon {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.pomodoro-title-group h3,
.pomodoro-title-group p {
  margin: 0;
}
.pomodoro-title-group h3 {
  font-size: var(--fs-reading);
  color: var(--text);
}
.pomodoro-presets {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 3px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}
.pomodoro-preset-btn {
  padding: 4px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.pomodoro-preset-btn.active {
  color: var(--accent-strong);
  background: var(--surface);
  box-shadow: var(--shadow-xs);
}
.pomodoro-presets.squash-ready .pomodoro-preset-btn.active {
  background: transparent;
  box-shadow: none;
}
.pomodoro-stats-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 18px;
  padding: 6px 12px;
  border-radius: var(--radius-xs);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.pomodoro-stats-bar strong {
  color: var(--accent-strong);
}
.pomodoro-body {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 20px;
  min-width: 0;
}
.pomodoro-clock-wrap {
  display: grid;
  gap: 6px;
  min-width: 140px;
}
.pomodoro-clock {
  font-size: 28px;
  line-height: 1.1;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  color: var(--text);
}
.pomodoro-bar {
  height: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
}
.pomodoro-bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
  transition: width 250ms linear;
}
.pomodoro-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  min-width: 0;
}
.pomodoro-task-picker {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: var(--fs-small);
  color: var(--text-muted);
}
.pomodoro-task-picker select {
  min-height: var(--control-height-small);
  max-width: 240px;
  min-width: 0;
}
.pomodoro-actions {
  display: flex;
  gap: 8px;
}
.pomodoro-focus-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}
.pomodoro-focus-meta {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.pomodoro-done-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.pomodoro-jump-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border: 0;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.pomodoro-jump-link:hover {
  background: var(--surface-tint);
}
.pomodoro-subcopy {
  margin: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.pomodoro-verify-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: 8px 12px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 600;
}
.pomodoro-verify-banner.is-blocked,
.pomodoro-verify-banner.is-error {
  background: var(--warning-soft);
  color: var(--warning);
}
.pomodoro-finish-alert {
  margin: 0;
  padding: 10px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 14px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.pomodoro-finish-copy {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.pomodoro-finish-actions {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
@media (max-width: 620px) {
  .pomodoro-presets {
    width: 100%;
  }
  .pomodoro-preset-btn {
    flex: 1 1 auto;
    text-align: center;
  }
  .pomodoro-task-picker {
    width: 100%;
    flex-wrap: wrap;
  }
  .pomodoro-task-picker select {
    width: 100%;
    max-width: 100%;
  }
}
</style>
