<script setup lang="ts">
import { computed, ref } from 'vue'
import { CheckCircle2, ChevronDown, CircleAlert, Clock3, Compass, Lightbulb, RefreshCw, Scissors, Sparkles } from '@lucide/vue'
import type { TutorAgentTraceStep, TutorIntentRoute } from '../api/types'

const props = withDefaults(defineProps<{
  steps: TutorAgentTraceStep[]
  streaming?: boolean
  socraticMode?: boolean
  intentRoute?: TutorIntentRoute | null
  canRerunIntent?: boolean
}>(), {
  streaming: false,
  socraticMode: false,
  intentRoute: null,
  canRerunIntent: false,
})

const emit = defineEmits<{
  'rerun-intent': [intentHint: string]
}>()

const rerunOpen = ref(false)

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
</script>

<template>
  <details
    v-if="steps.length || intentRoute"
    class="agent-trace-panel"
    data-testid="tutor-agent-trace"
  >
    <summary class="agent-trace-summary">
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
      <span v-if="uniqueAgents.length" class="agent-trace-roles">
        {{ uniqueAgents.join(' · ') }}
      </span>
      <span v-if="formattedTotalDuration" class="agent-trace-duration">
        {{ formattedTotalDuration }}
      </span>
      <ChevronDown :size="14" class="agent-trace-chevron" aria-hidden="true" />
    </summary>

    <div class="agent-trace-body">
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
  font-size: 12px;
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
  font-size: 12px;
  font-weight: 600;
}

.agent-trace-parallel-badge {
  color: var(--info-strong);
  background: var(--info-soft);
}

.agent-trace-roles {
  color: var(--text-muted);
  font-size: 12px;
}

.agent-trace-duration {
  padding: 1px 7px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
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
  font-size: 13px;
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
  font-size: 12px;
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
  font-size: 12px;
  font-style: normal;
  font-weight: 600;
}

.agent-trace-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}

.agent-trace-rerun-chip:hover,
.agent-trace-rerun-chip.is-current {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

@media (max-width: 720px) {
  .agent-trace-item {
    grid-template-columns: auto minmax(0, 1fr);
  }
}
</style>
