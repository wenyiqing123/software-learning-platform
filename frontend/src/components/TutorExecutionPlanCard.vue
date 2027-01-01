<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { CheckCircle2, ChevronDown, CircleAlert, Clock3, ListChecks, MinusCircle } from '@lucide/vue'
import type { TutorExecutionPlan, TutorExecutionPlanStep } from '../api/types'

const props = withDefaults(defineProps<{
  plan: TutorExecutionPlan
  streaming?: boolean
}>(), {
  streaming: false,
})

const isActive = computed(() => Boolean(props.streaming || props.plan.status === 'RUNNING'))
const isExpanded = ref(isActive.value)

watch(isActive, (active) => {
  if (active) {
    isExpanded.value = true
  }
})

const completedCount = computed(
  () => props.plan.steps.filter(step => step.status === 'COMPLETED').length,
)

const planStatusText = computed(() => {
  switch ((props.plan.status || '').toUpperCase()) {
    case 'RUNNING':
      return '多步执行中'
    case 'COMPLETED':
      return '规划已完成'
    case 'FAILED':
      return '部分降级'
    default:
      return '规划待执行'
  }
})

const planStatusClass = computed(() => {
  switch ((props.plan.status || '').toUpperCase()) {
    case 'RUNNING':
      return 'is-running'
    case 'COMPLETED':
      return 'is-completed'
    case 'FAILED':
      return 'is-failed'
    default:
      return 'is-pending'
  }
})

function stepStatusLabel(status?: string): string {
  switch ((status || '').toUpperCase()) {
    case 'RUNNING':
      return '执行中'
    case 'COMPLETED':
      return '已完成'
    case 'SKIPPED':
      return '已跳过'
    case 'FAILED':
      return '异常'
    default:
      return '待执行'
  }
}

function stepStatusClass(status?: string): string {
  switch ((status || '').toUpperCase()) {
    case 'RUNNING':
      return 'is-running'
    case 'COMPLETED':
      return 'is-completed'
    case 'SKIPPED':
      return 'is-skipped'
    case 'FAILED':
      return 'is-failed'
    default:
      return 'is-pending'
  }
}

function targetGroupLabel(group?: string): string {
  switch ((group || '').toUpperCase()) {
    case 'FANOUT_DUAL':
      return '并行查证'
    case 'LEARNER_CONTEXT':
      return '学情诊断'
    case 'GRAPH_EVIDENCE':
      return '图谱核查'
    case 'WORKSPACE_FILE':
      return '学习产物'
    case 'HITL_WRITE':
      return '待确认行动'
    case 'SYNTHESIZE':
      return '综合回答'
    default:
      return group || '协同步骤'
  }
}

function formatDuration(ms?: number | null): string {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return ''
  if (ms < 1000) return `${Math.round(ms)}ms`
  return `${(ms / 1000).toFixed(1)}s`
}

function stepKey(step: TutorExecutionPlanStep, index: number): string {
  return step.stepId || `${step.order || index}`
}

function onToggle(event: Event) {
  isExpanded.value = (event.target as HTMLDetailsElement).open
}
</script>

<template>
  <details
    class="tutor-plan-card"
    :open="isExpanded"
    data-testid="tutor-execution-plan"
    @toggle="onToggle"
  >
    <summary class="tutor-plan-summary" data-testid="tutor-execution-plan-summary">
      <ListChecks :size="14" class="tutor-plan-icon" aria-hidden="true" />
      <span class="tutor-plan-goal">{{ plan.goal || '多步学习规划' }}</span>
      <span class="tutor-plan-progress-badge" data-testid="tutor-execution-plan-count">
        {{ completedCount }}/{{ plan.steps.length }} 步
      </span>
      <span class="tutor-plan-status-pill" :class="planStatusClass" data-testid="tutor-execution-plan-status">
        {{ planStatusText }}
      </span>
      <span v-if="formatDuration(plan.totalDurationMs)" class="tutor-plan-duration">
        {{ formatDuration(plan.totalDurationMs) }}
      </span>
      <ChevronDown :size="14" class="tutor-plan-chevron" aria-hidden="true" />
    </summary>

    <ol class="tutor-plan-step-list">
      <li
        v-for="(step, idx) in plan.steps"
        :key="stepKey(step, idx)"
        class="tutor-plan-step-item"
        :class="stepStatusClass(step.status)"
        :data-testid="`tutor-plan-step-${step.stepId || idx + 1}`"
      >
        <span class="tutor-plan-step-order">{{ step.order || idx + 1 }}</span>
        <div class="tutor-plan-step-main">
          <div class="tutor-plan-step-top">
            <span class="tutor-plan-step-title">{{ step.title }}</span>
            <span class="tutor-plan-step-group">{{ targetGroupLabel(step.targetGroup) }}</span>
          </div>
          <p v-if="step.summary" class="tutor-plan-step-summary">{{ step.summary }}</p>
        </div>
        <span class="tutor-plan-step-state" :class="stepStatusClass(step.status)">
          <Clock3 v-if="step.status === 'RUNNING' || step.status === 'PENDING'" :size="12" aria-hidden="true" />
          <MinusCircle v-else-if="step.status === 'SKIPPED'" :size="12" aria-hidden="true" />
          <CircleAlert v-else-if="step.status === 'FAILED'" :size="12" aria-hidden="true" />
          <CheckCircle2 v-else :size="12" aria-hidden="true" />
          <span>{{ stepStatusLabel(step.status) }}</span>
        </span>
        <span v-if="formatDuration(step.durationMs)" class="tutor-plan-step-time">
          {{ formatDuration(step.durationMs) }}
        </span>
      </li>
    </ol>
  </details>
</template>

<style scoped>
.tutor-plan-card {
  margin: 0;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  overflow: hidden;
}

.tutor-plan-summary {
  list-style: none;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  padding: 8px 12px;
  cursor: pointer;
  user-select: none;
  font-size: var(--fs-small);
  transition: background-color var(--motion);
}

.tutor-plan-summary::-webkit-details-marker {
  display: none;
}

.tutor-plan-summary:hover {
  background: var(--surface);
}

.tutor-plan-icon {
  color: var(--accent);
  flex-shrink: 0;
}

.tutor-plan-goal {
  color: var(--text);
  font-weight: 600;
  min-width: 0;
  flex: 1;
}

.tutor-plan-progress-badge {
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutor-plan-status-pill {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-plan-status-pill.is-running,
.tutor-plan-step-state.is-running {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutor-plan-status-pill.is-completed,
.tutor-plan-step-state.is-completed {
  color: var(--success, var(--accent-strong));
  background: color-mix(in srgb, var(--success, var(--accent)) 12%, transparent);
}

.tutor-plan-status-pill.is-failed,
.tutor-plan-step-state.is-failed {
  color: var(--danger);
  background: color-mix(in srgb, var(--danger) 12%, transparent);
}

.tutor-plan-status-pill.is-pending,
.tutor-plan-step-state.is-pending,
.tutor-plan-step-state.is-skipped {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.tutor-plan-duration {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.tutor-plan-chevron {
  color: var(--text-muted);
  transition: transform var(--motion);
}

.tutor-plan-card[open] .tutor-plan-chevron {
  transform: rotate(180deg);
}

.tutor-plan-step-list {
  list-style: none;
  margin: 0;
  padding: 6px 12px 10px;
  border-top: 1px solid var(--border-soft);
  display: grid;
  gap: 6px;
}

.tutor-plan-step-item {
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 8px;
  padding: 5px 8px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutor-plan-step-item.is-running {
  border-color: var(--accent);
}

.tutor-plan-step-order {
  display: inline-grid;
  place-items: center;
  width: 20px;
  height: 20px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border-radius: 50%;
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-plan-step-main {
  min-width: 0;
  display: grid;
  gap: 2px;
}

.tutor-plan-step-top {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-plan-step-title {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 550;
}

.tutor-plan-step-group {
  padding: 0 6px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.tutor-plan-step-summary {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.tutor-plan-step-state {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.tutor-plan-step-time {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

@media (max-width: 620px) {
  .tutor-plan-step-item {
    grid-template-columns: 22px minmax(0, 1fr);
  }
}
</style>
