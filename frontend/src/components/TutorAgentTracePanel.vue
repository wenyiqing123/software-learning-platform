<script setup lang="ts">
import { computed, ref } from 'vue'
import { CheckCircle2, ChevronDown, CircleAlert, Clock3, Compass, History, Lightbulb, Play, RefreshCw, Scissors, ShieldAlert, Sparkles } from '@lucide/vue'
import type {
  AgentCheckpointSummary,
  AgentLoopTransitionEvent,
  MetacognitiveScaffoldView,
  TutorAgentTraceStep,
  TutorIntentRoute,
} from '../api/types'
import {
  compactLoopTransitions,
  formatLoopStateLabel,
  formatStopReasonLabel,
  resolveStopCategoryBadge,
} from '../domain/agentRuntime'

const props = withDefaults(defineProps<{
  steps: TutorAgentTraceStep[]
  streaming?: boolean
  socraticMode?: boolean
  intentRoute?: TutorIntentRoute | null
  scaffold?: MetacognitiveScaffoldView | null
  canRerunIntent?: boolean
  runId?: string | null
  finalLoopState?: string | null
  stopReason?: string | null
  loopTransitions?: AgentLoopTransitionEvent[]
  checkpoints?: AgentCheckpointSummary[]
  checkpointCount?: number | null
  checkpointsLoading?: boolean
  checkpointsError?: string
  resumable?: boolean
  steerNotice?: string
}>(), {
  streaming: false,
  socraticMode: false,
  intentRoute: null,
  scaffold: null,
  canRerunIntent: false,
  runId: null,
  finalLoopState: null,
  stopReason: null,
  loopTransitions: () => [],
  checkpoints: () => [],
  checkpointCount: null,
  checkpointsLoading: false,
  checkpointsError: '',
  resumable: false,
  steerNotice: '',
})

const emit = defineEmits<{
  'rerun-intent': [intentHint: string]
  'load-checkpoints': [runId: string]
  'resume-from-step': [payload: { runId: string; fromStepIndex: number }]
}>()

const detailsRef = ref<HTMLDetailsElement | null>(null)
const rerunOpen = ref(false)
let lastCheckpointLoadKey = ''

const RERUN_INTENT_OPTIONS = [
  { hint: 'qa', intent: 'CONCEPT_QA', label: '概念辨析' },
  { hint: 'doc', intent: 'DOC_AUTHORING', label: '生成讲义' },
  { hint: 'diff', intent: 'LOCAL_FILE_INSPECT', label: '审阅本机' },
  { hint: 'diag', intent: 'DIAGNOSIS_AND_PLAN', label: '学情诊断' },
  { hint: 'plan', intent: 'DIAGNOSIS_AND_PLAN', label: '多步规划' },
  { hint: 'action', intent: 'STUDY_ACTION_HITL', label: '行动提案' },
  { hint: 'socratic', intent: 'SOCRATIC_OR_FEYNMAN', label: '苏格拉底' },
]

function routeSourceLabel(source?: string): string {
  switch ((source || '').toUpperCase()) {
    case 'EXPLICIT':
      return "'/' 指令"
    case 'RULE':
      return '规则路由'
    case 'LLM':
      return '轻量模型'
    case 'FALLBACK':
      return '兜底'
    default:
      return ''
  }
}

function selectRerunIntent(hint: string) {
  rerunOpen.value = false
  emit('rerun-intent', hint)
}

const AGENT_LABELS: Record<string, string> = {
  TutorCoordinator: '总控助教',
  LearnerContextAnalyst: '学情诊断专员',
  GraphEvidenceCoach: '图谱核查专员',
}

const TOOL_LABELS: Record<string, string> = {
  call_learner_context_analyst: '委派学情诊断专员',
  call_graph_evidence_coach: '委派图谱核查专员',
  retrieve_course_knowledge_graph: '检索课程知识图谱',
  get_prerequisite_path: '查询先修依赖路径',
  get_published_micro_lesson: '读取已发布微课要点',
  get_student_mastery_map: '读取个人掌握度图谱',
  get_cognitive_learning_pathway: '读取认知诊断路径',
  get_wrong_book_summary: '检索个人错题本摘要',
  get_due_spaced_reviews: '读取到期间隔复习队列',
  get_today_study_plan: '读取今日学习计划',
  get_learning_recommendations: '读取规则推荐列表',
  propose_create_learning_note: '生成学习笔记待确认提案',
  propose_create_flashcard: '生成概念闪卡待确认提案',
  propose_add_study_plan_item: '生成今日计划待确认提案',
  propose_schedule_wrong_review: '生成错题复习待确认提案',
  workspace_write_file: '生成工作区学习产物',
  workspace_patch_file: '局部修订工作区产物',
  workspace_read_file: '读取工作区文件原文',
  workspace_list_files: '查看工作区产物清单',
  read_offloaded_context: '按需回读冷外存工具结果',
}

function agentLabel(name?: string): string {
  if (!name) return '总控助教'
  return AGENT_LABELS[name] || name
}

function stepDescription(step: TutorAgentTraceStep): string {
  if (step.summary && step.summary.trim()) {
    return step.summary.trim()
  }
  if (step.toolName) {
    return TOOL_LABELS[step.toolName] || step.toolName
  }
  return agentLabel(step.agentName)
}

function statusLabel(status?: string): string {
  switch ((status || '').toLowerCase()) {
    case 'running':
      return '执行中'
    case 'asking':
      return '待确认'
    case 'empty':
      return '未命中'
    case 'blocked':
      return '已拦截'
    case 'error':
      return '暂不可用'
    default:
      return '已完成'
  }
}

function statusClass(status?: string): string {
  switch ((status || '').toLowerCase()) {
    case 'running':
      return 'is-running'
    case 'asking':
      return 'is-asking'
    case 'empty':
      return 'is-empty'
    case 'blocked':
      return 'is-blocked'
    case 'error':
      return 'is-error'
    default:
      return 'is-success'
  }
}

function formatDuration(ms?: number): string {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return ''
  if (ms < 1000) return `${Math.round(ms)}ms`
  return `${(ms / 1000).toFixed(1)}s`
}

const uniqueAgents = computed(() => {
  const seen = new Set<string>()
  const names: string[] = []
  for (const step of props.steps) {
    const label = agentLabel(step.agentName)
    if (!seen.has(label)) {
      seen.add(label)
      names.push(label)
    }
  }
  return names
})

const totalDurationMs = computed(() => {
  const coordinatorDone = props.steps.find(
    step => step.kind === 'agent' && step.agentName === 'TutorCoordinator' && !step.toolName && typeof step.durationMs === 'number'
  )
  if (coordinatorDone && typeof coordinatorDone.durationMs === 'number') {
    return coordinatorDone.durationMs
  }
  const sum = props.steps.reduce((acc, step) => acc + (typeof step.durationMs === 'number' ? step.durationMs : 0), 0)
  return sum > 0 ? sum : undefined
})

const formattedTotalDuration = computed(() => formatDuration(totalDurationMs.value))

const parallelMetrics = computed(() => {
  const parallelSteps = props.steps.filter(step => step.executionMode === 'PARALLEL_FANOUT')
  if (!parallelSteps.length) return { active: false, wallClockLabel: '' }
  const maxWall = parallelSteps.reduce(
    (max, step) => (typeof step.wallClockMs === 'number' && step.wallClockMs > max ? step.wallClockMs : max),
    0,
  )
  return {
    active: true,
    wallClockLabel: maxWall > 0 ? formatDuration(maxWall) : '',
  }
})

const stopBadge = computed(() =>
  resolveStopCategoryBadge(props.stopReason, props.finalLoopState, props.streaming),
)

const stateRibbon = computed(() => compactLoopTransitions(props.loopTransitions))

const effectiveCheckpointCount = computed(() => {
  const fromProps = typeof props.checkpointCount === 'number' ? props.checkpointCount : 0
  return Math.max(fromProps, props.checkpoints?.length || 0)
})

function formatAdaptationModeLabel(mode?: string | null): string {
  switch ((mode || '').toUpperCase()) {
    case 'LOAD_REDUCED_CHUNKED':
      return '分段降载'
    case 'MISCONCEPTION_TARGETED':
      return '错因辨析'
    case 'EXPERTISE_FAST_FADE':
      return '熟练快退'
    default:
      return ''
  }
}

const scaffoldAdaptationLabel = computed(() => formatAdaptationModeLabel(props.scaffold?.adaptationMode))
const pedagogicalMoveText = computed(() => (props.scaffold?.pedagogicalMoveLabel || '').trim())
const evidenceLoadChipText = computed(() => {
  const u = props.scaffold?.understandingScore
  const l = props.scaffold?.interactionLoadScore
  const parts: string[] = []
  if (typeof u === 'number' && Number.isFinite(u)) {
    parts.push(`理解 U ${Math.round(u * 100)}%`)
  }
  if (typeof l === 'number' && Number.isFinite(l)) {
    parts.push(`负荷 L ${Math.round(l * 100)}%`)
  }
  return parts.join(' · ')
})

const hasRuntimeTrace = computed(() =>
  Boolean(
    props.steps.length
    || props.intentRoute
    || scaffoldAdaptationLabel.value
    || pedagogicalMoveText.value
    || evidenceLoadChipText.value
    || props.finalLoopState
    || props.stopReason
    || stateRibbon.value.length
    || effectiveCheckpointCount.value > 0
    || props.steerNotice,
  ),
)

function requestCheckpointsIfNeeded() {
  const targetRunId = props.runId
  if (
    !targetRunId
    || props.streaming
    || props.checkpointsLoading
    || !(effectiveCheckpointCount.value > 0 || props.resumable)
  ) {
    return
  }
  const expectedCount = typeof props.checkpointCount === 'number' ? props.checkpointCount : 0
  if (props.checkpoints.length > 0 && props.checkpoints.length >= expectedCount) {
    return
  }
  const loadKey = `${targetRunId}:${expectedCount}:${props.checkpoints.length}`
  if (lastCheckpointLoadKey === loadKey) return
  lastCheckpointLoadKey = loadKey
  emit('load-checkpoints', targetRunId)
}

function onSummaryClick() {
  if (detailsRef.value && !detailsRef.value.open) {
    requestCheckpointsIfNeeded()
  }
}

function onPanelToggle(event: Event) {
  const target = event.target as HTMLDetailsElement | null
  if (target?.open) {
    requestCheckpointsIfNeeded()
  }
}

function triggerStepResume(stepIndex: number) {
  if (!props.runId || props.streaming || !props.resumable) return
  emit('resume-from-step', { runId: props.runId, fromStepIndex: stepIndex })
}
</script>

<template>
  <details
    v-if="hasRuntimeTrace"
    ref="detailsRef"
    class="agent-trace-panel"
    data-testid="tutor-agent-trace"
    @toggle="onPanelToggle"
  >
    <summary class="agent-trace-summary" @click="onSummaryClick">
      <Sparkles :size="14" class="agent-trace-icon" aria-hidden="true" />
      <span class="agent-trace-title">
        {{ streaming ? '多智能体协作查证中' : '智能体协作轨迹' }}<template v-if="steps.length"> · {{ steps.length }} 步</template>
      </span>
      <span
        v-if="intentRoute"
        class="agent-trace-intent-badge"
        data-testid="tutor-trace-intent-badge"
      >
        <Compass :size="12" aria-hidden="true" />
        <span>{{ intentRoute.label }}</span>
        <span v-if="routeSourceLabel(intentRoute.source)" class="agent-trace-source-tag">
          {{ routeSourceLabel(intentRoute.source) }}
        </span>
      </span>
      <span
        v-if="intentRoute && intentRoute.prunedToolCount > 0"
        class="agent-trace-pruned-badge"
        data-testid="tutor-trace-pruned-badge"
        :title="`已动态裁剪 ${intentRoute.prunedToolCount} 个无关工具，仅保留所需能力组`"
      >
        <Scissors :size="12" aria-hidden="true" />
        <span>已裁剪 {{ intentRoute.prunedToolCount }}/{{ intentRoute.totalToolCount }} 工具</span>
      </span>
      <span
        v-if="parallelMetrics.active"
        class="agent-trace-parallel-badge"
        data-testid="tutor-trace-parallel-badge"
      >
        <span>并行查证</span>
        <template v-if="parallelMetrics.wallClockLabel"> · {{ parallelMetrics.wallClockLabel }}</template>
      </span>
      <span
        v-if="socraticMode"
        class="agent-trace-socratic-badge"
        data-testid="tutor-trace-socratic-badge"
      >
        <Lightbulb :size="11" aria-hidden="true" />
        <span>苏格拉底引导</span>
      </span>
      <span
        v-if="scaffoldAdaptationLabel"
        class="agent-trace-scaffold-badge"
        data-testid="tutor-trace-scaffold-adaptation"
        :title="scaffold?.learnerSignalBasis || scaffold?.summary || scaffoldAdaptationLabel"
      >
        <span>学情策略 · {{ scaffoldAdaptationLabel }}</span>
      </span>
      <span
        v-if="pedagogicalMoveText"
        class="agent-trace-scaffold-badge"
        data-testid="tutor-trace-pedagogical-move"
        :title="scaffold?.summary || pedagogicalMoveText"
      >
        <span>{{ pedagogicalMoveText }}</span>
      </span>
      <span
        v-if="evidenceLoadChipText"
        class="agent-trace-pruned-badge"
        data-testid="tutor-trace-evidence-metrics"
        title="图谱理解证据强度 U 与交互负荷指数 L（规则代理）"
      >
        <span>{{ evidenceLoadChipText }}</span>
      </span>
      <span v-if="uniqueAgents.length" class="agent-trace-roles">
        {{ uniqueAgents.join(' · ') }}
      </span>
      <span v-if="formattedTotalDuration" class="agent-trace-duration">
        {{ formattedTotalDuration }}
      </span>
      <span
        v-if="stopBadge"
        class="agent-trace-stop-badge"
        :class="`is-${stopBadge.tone}`"
        data-testid="tutor-trace-stop-badge"
        :title="stopBadge.reasonLabel"
      >
        <ShieldAlert v-if="stopBadge.tone === 'budget'" :size="11" aria-hidden="true" />
        <Clock3 v-else-if="stopBadge.tone === 'interrupt' || stopBadge.tone === 'running'" :size="11" aria-hidden="true" />
        <CircleAlert v-else-if="stopBadge.tone === 'error'" :size="11" aria-hidden="true" />
        <CheckCircle2 v-else :size="11" aria-hidden="true" />
        <span>{{ stopBadge.label }}</span>
      </span>
      <span
        v-if="effectiveCheckpointCount > 0"
        class="agent-trace-ckpt-badge"
        data-testid="tutor-trace-checkpoint-count"
      >
        <History :size="11" aria-hidden="true" />
        <span>快照 {{ effectiveCheckpointCount }}</span>
      </span>
      <ChevronDown :size="14" class="agent-trace-chevron" aria-hidden="true" />
    </summary>

    <div class="agent-trace-body">
      <div v-if="steerNotice" class="agent-trace-steer-notice" data-testid="tutor-trace-steer-notice">
        {{ steerNotice }}
      </div>

      <div v-if="stateRibbon.length" class="agent-trace-state-ribbon" data-testid="tutor-trace-state-ribbon">
        <span class="agent-trace-ribbon-title">状态机流转</span>
        <div class="agent-trace-ribbon-nodes">
          <template v-for="(node, nIdx) in stateRibbon" :key="node.key">
            <span v-if="nIdx > 0" class="agent-trace-ribbon-arrow" aria-hidden="true">→</span>
            <span
              class="agent-trace-state-chip"
              :class="{ 'has-ckpt': node.checkpointSaved }"
              :title="node.checkpointSaved ? `第 ${node.stepIndex} 步已落盘快照` : `第 ${node.stepIndex} 步`"
            >
              <span>{{ node.label }}</span>
              <span v-if="node.checkpointSaved" class="agent-trace-ckpt-dot" aria-hidden="true">●</span>
            </span>
          </template>
        </div>
      </div>

      <div
        v-if="intentRoute || canRerunIntent"
        class="agent-trace-intent-bar"
        data-testid="tutor-trace-intent-bar"
      >
        <span v-if="intentRoute?.reason" class="agent-trace-intent-reason">
          路由依据：{{ intentRoute.reason }}
        </span>
        <button
          v-if="canRerunIntent && !streaming"
          type="button"
          class="agent-trace-rerun-toggle"
          data-testid="tutor-trace-rerun-toggle"
          @click="rerunOpen = !rerunOpen"
        >
          <RefreshCw :size="12" aria-hidden="true" />
          <span>{{ rerunOpen ? '收起意图选项' : '切换意图重跑' }}</span>
        </button>
      </div>

      <div
        v-if="rerunOpen && canRerunIntent && !streaming"
        class="agent-trace-rerun-grid"
        data-testid="tutor-trace-rerun-grid"
      >
        <button
          v-for="opt in RERUN_INTENT_OPTIONS"
          :key="opt.hint"
          type="button"
          class="agent-trace-rerun-chip"
          :class="{ 'is-current': intentRoute?.intent === opt.intent }"
          :data-testid="`tutor-trace-rerun-${opt.hint}`"
          @click="selectRerunIntent(opt.hint)"
        >
          <span>/{{ opt.hint }}</span>
          <span>{{ opt.label }}</span>
        </button>
      </div>

      <ul v-if="steps.length" class="agent-trace-list">
        <li
          v-for="step in steps"
          :key="step.id"
          class="agent-trace-item"
          :class="{ 'is-parallel': step.executionMode === 'PARALLEL_FANOUT' }"
          data-testid="tutor-agent-trace-step"
        >
          <span class="agent-trace-role-chip">{{ agentLabel(step.agentName) }}</span>
          <span class="agent-trace-step-text">
            <em
              v-if="step.executionMode === 'PARALLEL_FANOUT'"
              class="agent-trace-step-parallel"
              data-testid="tutor-trace-step-parallel"
            >并行</em>
            {{ stepDescription(step) }}
          </span>
          <span class="agent-trace-status" :class="statusClass(step.status)">
            <Clock3 v-if="step.status === 'running' || step.status === 'asking'" :size="11" aria-hidden="true" />
            <CircleAlert v-else-if="step.status === 'error' || step.status === 'blocked'" :size="11" aria-hidden="true" />
            <CheckCircle2 v-else :size="11" aria-hidden="true" />
            <span>{{ statusLabel(step.status) }}</span>
          </span>
          <span v-if="formatDuration(step.durationMs)" class="agent-trace-step-duration">
            {{ formatDuration(step.durationMs) }}
          </span>
        </li>
      </ul>

      <div
        v-if="checkpoints.length || checkpointsLoading || checkpointsError"
        class="agent-trace-checkpoints"
        data-testid="tutor-trace-checkpoints"
      >
        <div class="agent-trace-ckpt-head">
          <span>步级执行快照时间线</span>
          <span v-if="stopReason" class="agent-trace-ckpt-reason">{{ formatStopReasonLabel(stopReason) }}</span>
        </div>
        <p v-if="checkpointsLoading" class="agent-trace-ckpt-meta">正在读取步级快照…</p>
        <p v-else-if="checkpointsError" class="agent-trace-ckpt-error">{{ checkpointsError }}</p>
        <ul v-else class="agent-trace-ckpt-list">
          <li
            v-for="ckpt in checkpoints"
            :key="`ckpt-${ckpt.stepIndex}`"
            class="agent-trace-ckpt-item"
            data-testid="tutor-trace-checkpoint-item"
          >
            <span class="agent-trace-ckpt-step">第 {{ ckpt.stepIndex }} 步</span>
            <span class="agent-trace-ckpt-state">{{ formatLoopStateLabel(ckpt.loopState) }}</span>
            <span class="agent-trace-ckpt-summary">{{ ckpt.summary || '已保存脱敏执行上下文快照' }}</span>
            <span v-if="ckpt.durationMs > 0" class="agent-trace-ckpt-meta">{{ formatDuration(ckpt.durationMs) }}</span>
            <button
              v-if="resumable && !streaming && runId && ckpt.hasAgentStateSnapshot"
              type="button"
              class="agent-trace-resume-step-btn"
              :data-testid="`tutor-trace-resume-step-${ckpt.stepIndex}`"
              @click="triggerStepResume(ckpt.stepIndex)"
            >
              <Play :size="11" aria-hidden="true" />
              <span>从此步续跑</span>
            </button>
          </li>
        </ul>
      </div>
    </div>
  </details>
</template>

<style scoped>
.agent-trace-panel {
  margin: 0;
}

.agent-trace-summary {
  list-style: none;
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  max-width: 100%;
  min-height: 30px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 550;
  cursor: pointer;
  user-select: none;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.agent-trace-summary::-webkit-details-marker {
  display: none;
}

.agent-trace-summary:hover {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.agent-trace-icon {
  color: var(--accent);
  flex-shrink: 0;
}

.agent-trace-title {
  color: var(--text);
  font-weight: 600;
}

.agent-trace-socratic-badge,
.agent-trace-parallel-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-parallel-badge {
  color: var(--info-strong);
  background: var(--info-soft);
}

.agent-trace-scaffold-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 7px;
  color: var(--accent-strong);
  background: color-mix(in srgb, var(--accent-soft) 80%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-roles {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.agent-trace-duration {
  padding: 1px 7px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.agent-trace-chevron {
  color: var(--text-muted);
  flex-shrink: 0;
  transition: transform var(--motion);
}

.agent-trace-panel[open] .agent-trace-chevron {
  transform: rotate(180deg);
}

.agent-trace-body {
  margin-top: 8px;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.agent-trace-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
}

.agent-trace-item {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 8px;
  padding: 4px 0;
  border-top: 1px solid var(--border-soft);
  font-size: var(--fs-small);
  line-height: 1.45;
}

.agent-trace-item:first-child {
  border-top: 0;
  padding-top: 0;
}

.agent-trace-role-chip {
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.agent-trace-step-text {
  color: var(--text);
  min-width: 0;
}

.agent-trace-item.is-parallel {
  padding-left: 8px;
  border-left: 2px solid var(--info);
}

.agent-trace-step-parallel {
  display: inline-block;
  margin-right: 6px;
  padding: 0 6px;
  color: var(--info-strong);
  background: var(--info-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-style: normal;
  font-weight: 600;
}

.agent-trace-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.agent-trace-status.is-success {
  color: var(--success, var(--accent-strong));
  background: color-mix(in srgb, var(--success, var(--accent)) 12%, transparent);
}

.agent-trace-status.is-running {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.agent-trace-status.is-asking {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.agent-trace-status.is-empty {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.agent-trace-status.is-blocked,
.agent-trace-status.is-error {
  color: var(--danger);
  background: color-mix(in srgb, var(--danger) 12%, transparent);
}

.agent-trace-step-duration {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.agent-trace-intent-badge,
.agent-trace-pruned-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-intent-badge {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.agent-trace-source-tag {
  padding: 0 5px;
  color: var(--text-muted);
  background: var(--surface);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.agent-trace-pruned-badge {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.agent-trace-intent-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
}

.agent-trace-intent-reason {
  color: var(--text-muted);
}

.agent-trace-rerun-toggle {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 9px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 550;
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.agent-trace-rerun-toggle:hover {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.agent-trace-rerun-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}

.agent-trace-rerun-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}

.agent-trace-rerun-chip:hover,
.agent-trace-rerun-chip.is-current {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.agent-trace-stop-badge,
.agent-trace-ckpt-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-stop-badge.is-converged {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.agent-trace-stop-badge.is-budget,
.agent-trace-stop-badge.is-interrupt {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.agent-trace-stop-badge.is-error {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.agent-trace-stop-badge.is-running {
  color: var(--info-strong);
  background: var(--info-soft);
}

.agent-trace-ckpt-badge {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-variant-numeric: tabular-nums;
}

.agent-trace-steer-notice {
  margin-bottom: 8px;
  padding: 6px 10px;
  color: var(--info-strong);
  background: var(--info-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-state-ribbon {
  display: grid;
  gap: 6px;
  margin-bottom: 8px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--border-soft);
}

.agent-trace-ribbon-title {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-ribbon-nodes {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
}

.agent-trace-ribbon-arrow {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.agent-trace-state-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 7px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.agent-trace-state-chip.has-ckpt {
  border-color: var(--border-focus);
}

.agent-trace-ckpt-dot {
  color: var(--accent);
  font-size: var(--fs-caption);
  line-height: 1;
}

.agent-trace-checkpoints {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
  display: grid;
  gap: 6px;
}

.agent-trace-ckpt-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.agent-trace-ckpt-reason {
  color: var(--warning-strong);
  font-weight: 600;
}

.agent-trace-ckpt-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
}

.agent-trace-ckpt-item {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  padding: 6px 8px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
}

.agent-trace-ckpt-step {
  padding: 1px 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.agent-trace-ckpt-state {
  color: var(--text);
  font-weight: 600;
}

.agent-trace-ckpt-summary {
  flex: 1 1 180px;
  min-width: 0;
  color: var(--text-muted);
}

.agent-trace-ckpt-meta {
  margin: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.agent-trace-ckpt-error {
  margin: 0;
  color: var(--danger-strong);
  font-size: var(--fs-caption);
}

.agent-trace-resume-step-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 24px;
  padding: 2px 8px;
  white-space: nowrap;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.agent-trace-resume-step-btn:hover {
  border-color: var(--border-focus);
  background: var(--surface-soft);
}

@media (max-width: 900px) {
  .agent-trace-item {
    grid-template-columns: auto minmax(0, 1fr);
  }
}
</style>
