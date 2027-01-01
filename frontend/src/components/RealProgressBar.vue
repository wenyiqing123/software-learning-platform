<script setup lang="ts">
import { computed } from 'vue'
import type {
  ObservableProgressMode,
  ObservableProgressStatus,
  ProgressSegmentDisplay,
  ProgressStepMilestone,
} from '../composables/useObservableProgress'

const props = withDefaults(defineProps<{
  visible?: boolean
  mode?: ObservableProgressMode
  status?: ObservableProgressStatus
  value?: number
  segments?: readonly ProgressSegmentDisplay[]
  currentStep?: number
  totalSteps?: number
  milestones?: readonly ProgressStepMilestone[]
  label?: string
  detail?: string
  showPercentage?: boolean
  size?: 'thin' | 'compact' | 'default'
  ariaLabel?: string
}>(), {
  visible: true,
  mode: 'determinate',
  status: 'active',
  value: 0,
  segments: () => [],
  currentStep: 0,
  totalSteps: 0,
  milestones: () => [],
  label: '',
  detail: '',
  showPercentage: undefined,
  size: 'default',
  ariaLabel: '',
})

const hasMilestones = computed(() => props.milestones.length > 0)

const clampedValue = computed(() => {
  const num = Number(props.value)
  if (!Number.isFinite(num)) return 0
  return Math.min(100, Math.max(0, num))
})

const hasNumericProgress = computed(() => (
  props.mode !== 'indeterminate' && !hasMilestones.value
))

const shouldShowPercentage = computed(() => {
  if (!hasNumericProgress.value) return false
  if (props.showPercentage === false) return false
  if (props.showPercentage === true) return true
  return props.size !== 'thin'
})

const formattedPercent = computed(() => `${Math.round(clampedValue.value)}%`)

const visibleSegments = computed(() =>
  props.segments.filter((seg) => seg.tone !== 'pending' && (seg.displayPercent > 0 || seg.targetPercent > 0)),
)

const legendSegments = computed(() =>
  props.segments.filter((seg) => seg.label && (seg.count > 0 || seg.tone !== 'pending')),
)

const hasHeader = computed(() => {
  if (props.size === 'thin') {
    return Boolean(props.label || props.detail || (shouldShowPercentage.value && props.label))
  }
  return Boolean(props.label || props.detail || shouldShowPercentage.value)
})

const statusToneClass = computed(() => {
  if (props.status === 'error') return 'is-error'
  if (props.status === 'canceled') return 'is-canceled'
  if (props.status === 'completed' || props.status === 'completing') return 'is-completed'
  return 'is-active'
})

const barTransformStyle = computed(() => ({
  transform: `scaleX(${clampedValue.value / 100})`,
}))

function segmentWidthStyle(segment: ProgressSegmentDisplay) {
  const pct = Math.min(100, Math.max(0, segment.displayPercent))
  return {
    width: `${pct.toFixed(2)}%`,
  }
}

function segmentToneClass(tone: ProgressSegmentDisplay['tone']): string {
  if (tone === 'success') return 'is-tone-success'
  if (tone === 'danger') return 'is-tone-danger'
  if (tone === 'active') return 'is-tone-active'
  return 'is-tone-pending'
}

function milestoneStateClass(state: ProgressStepMilestone['state']): string {
  if (state === 'done') return 'is-done'
  if (state === 'active') return 'is-current'
  if (state === 'error') return 'is-error'
  return 'is-pending'
}
</script>

<template>
  <Transition name="real-progress-fade">
    <div
      v-if="visible"
      class="real-progress-root"
      :class="[`is-size-${size}`, `is-mode-${mode}`, statusToneClass]"
      role="status"
      aria-live="polite"
    >
      <div v-if="hasHeader" class="real-progress-header">
        <div class="real-progress-title-wrap">
          <span v-if="label" class="real-progress-label">{{ label }}</span>
          <span v-if="detail" class="real-progress-detail">{{ detail }}</span>
        </div>
        <span
          v-if="shouldShowPercentage"
          class="real-progress-percent"
          data-testid="real-progress-percent"
        >
          {{ formattedPercent }}
        </span>
      </div>

      <!-- 离散阶段里程碑视图（例如 SSE 流式检索 -> 生成 -> 完成，不渲染假百分比） -->
      <ol
        v-if="hasMilestones"
        class="real-progress-milestones"
        data-testid="real-progress-milestones"
        :aria-label="ariaLabel || label || '处理阶段'"
      >
        <li
          v-for="(step, idx) in milestones"
          :key="step.key"
          class="real-progress-milestone-item"
          :class="milestoneStateClass(step.state)"
        >
          <span class="real-progress-milestone-dot" aria-hidden="true">{{ idx + 1 }}</span>
          <span class="real-progress-milestone-text">
            <strong>{{ step.label }}</strong>
            <small v-if="step.detail">{{ step.detail }}</small>
          </span>
        </li>
      </ol>

      <!-- 标准轨道进度条 -->
      <div
        v-else
        class="real-progress-track"
        role="progressbar"
        :aria-label="ariaLabel || label || '执行进度'"
        aria-valuemin="0"
        aria-valuemax="100"
        :aria-valuenow="hasNumericProgress ? Math.round(clampedValue) : undefined"
      >
        <div
          v-if="mode === 'indeterminate'"
          class="real-progress-indeterminate-bar"
          data-testid="real-progress-indeterminate"
        ></div>

        <div
          v-else-if="mode === 'segmented'"
          class="real-progress-segmented-row"
          data-testid="real-progress-segmented"
        >
          <span
            v-for="seg in visibleSegments"
            :key="seg.key"
            class="real-progress-segment"
            :class="segmentToneClass(seg.tone)"
            :style="segmentWidthStyle(seg)"
          ></span>
        </div>

        <div
          v-else
          class="real-progress-fill"
          :style="barTransformStyle"
          data-testid="real-progress-fill"
        ></div>
      </div>

      <!-- 批处理分段计数图例（默认尺寸下展示） -->
      <div
        v-if="mode === 'segmented' && size === 'default' && legendSegments.length"
        class="real-progress-legend"
      >
        <span
          v-for="seg in legendSegments"
          :key="`legend-${seg.key}`"
          class="real-progress-legend-item"
          :class="segmentToneClass(seg.tone)"
        >
          <i class="real-progress-legend-swatch" aria-hidden="true"></i>
          <span>{{ seg.label }} {{ seg.count }}</span>
        </span>
      </div>
    </div>
  </Transition>
</template>

<style scoped>
.real-progress-root {
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 10px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-variant-numeric: tabular-nums;
}

.real-progress-root.is-size-compact {
  gap: 5px;
  padding: 8px 12px;
}

.real-progress-root.is-size-thin {
  gap: 4px;
  padding: 6px 10px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.real-progress-root.is-error {
  background: var(--danger-soft);
  border-color: var(--danger-border);
}

.real-progress-root.is-canceled {
  background: var(--warning-soft);
  border-color: var(--border-default);
}

.real-progress-header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}

.real-progress-title-wrap {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px 10px;
  min-width: 0;
}

.real-progress-label {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  overflow-wrap: anywhere;
}

.real-progress-root.is-size-thin .real-progress-label {
  font-size: var(--fs-caption);
}

.real-progress-detail {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  overflow-wrap: anywhere;
}

.real-progress-percent {
  flex-shrink: 0;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.real-progress-root.is-error .real-progress-percent {
  color: var(--danger);
}

.real-progress-root.is-canceled .real-progress-percent {
  color: var(--warning);
}

.real-progress-track {
  position: relative;
  width: 100%;
  height: 7px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.real-progress-root.is-size-compact .real-progress-track {
  height: 5px;
}

.real-progress-root.is-size-thin .real-progress-track {
  height: 3px;
}

.real-progress-fill {
  width: 100%;
  height: 100%;
  transform-origin: left center;
  background: var(--accent);
  border-radius: inherit;
  will-change: transform;
}

.real-progress-root.is-completed .real-progress-fill {
  background: var(--accent-strong);
  will-change: auto;
}

.real-progress-root.is-canceled .real-progress-fill {
  background: var(--warning);
  will-change: auto;
}

.real-progress-root.is-error .real-progress-fill {
  background: var(--danger);
  will-change: auto;
}

.real-progress-segmented-row {
  display: flex;
  width: 100%;
  height: 100%;
  gap: 1px;
}

.real-progress-segment {
  position: relative;
  display: block;
  height: 100%;
  overflow: hidden;
  border-radius: var(--radius-pill);
}

.real-progress-segment.is-tone-success {
  background: var(--accent);
}

.real-progress-segment.is-tone-danger {
  background: var(--danger);
}

.real-progress-segment.is-tone-active {
  background: var(--info);
}

.real-progress-segment.is-tone-active::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, transparent 0%, var(--shimmer-highlight) 50%, transparent 100%);
  transform: translateX(-100%);
  animation: real-progress-sweep 1.25s linear infinite;
}

.real-progress-segment.is-tone-pending {
  background: transparent;
}

.real-progress-indeterminate-bar {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  width: 38%;
  background: var(--accent);
  border-radius: inherit;
  transform: translateX(-100%);
  animation: real-progress-sweep 1.35s var(--ease-out-expo) infinite;
  will-change: transform;
}

.real-progress-root.is-error .real-progress-indeterminate-bar {
  background: var(--danger);
  animation: none;
  width: 100%;
  transform: translateX(0);
}

.real-progress-milestones {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin: 0;
  padding: 2px 0 0;
  list-style: none;
}

.real-progress-milestone-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.real-progress-milestone-dot {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 700;
}

.real-progress-milestone-text {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
  flex-wrap: wrap;
}

.real-progress-milestone-text strong {
  font-weight: 600;
}

.real-progress-milestone-text small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.real-progress-milestone-item.is-done {
  color: var(--accent-strong);
}

.real-progress-milestone-item.is-done .real-progress-milestone-dot {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.real-progress-milestone-item.is-current {
  color: var(--text);
}

.real-progress-milestone-item.is-current .real-progress-milestone-dot {
  background: var(--accent);
  color: var(--on-accent);
}

.real-progress-milestone-item.is-error {
  color: var(--danger);
}

.real-progress-milestone-item.is-error .real-progress-milestone-dot {
  background: var(--danger-soft);
  color: var(--danger);
}

.real-progress-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.real-progress-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.real-progress-legend-swatch {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
}

.real-progress-legend-item.is-tone-success .real-progress-legend-swatch {
  background: var(--accent);
}

.real-progress-legend-item.is-tone-danger .real-progress-legend-swatch {
  background: var(--danger);
}

.real-progress-legend-item.is-tone-active .real-progress-legend-swatch {
  background: var(--info);
}

.real-progress-legend-item.is-tone-pending .real-progress-legend-swatch {
  background: var(--border-strong);
}

.real-progress-fade-enter-active,
.real-progress-fade-leave-active {
  transition: opacity 180ms var(--ease-out-expo), transform 180ms var(--ease-out-expo);
}

.real-progress-fade-enter-from,
.real-progress-fade-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: no-preference) {
  .real-progress-fade-enter-from,
  .real-progress-fade-leave-to {
    transform: translateY(-2px);
  }
}

@keyframes real-progress-sweep {
  0% {
    transform: translateX(-100%);
  }
  100% {
    transform: translateX(300%);
  }
}

@media (prefers-reduced-motion: reduce) {
  .real-progress-fill {
    will-change: auto;
  }

  .real-progress-indeterminate-bar,
  .real-progress-segment.is-tone-active::after {
    animation: none;
    transform: translateX(0);
    width: 100%;
    opacity: 0.72;
    will-change: auto;
  }

  .real-progress-fade-enter-active,
  .real-progress-fade-leave-active {
    transition: none;
  }
}
</style>
