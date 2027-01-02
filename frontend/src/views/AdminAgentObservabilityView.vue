<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Activity, Check, ChevronLeft, ChevronRight, Copy, Cpu, Database, Download, FlaskConical, RefreshCw, ShieldCheck } from '@lucide/vue'
import { apiError, learningApi, type AgentObservabilityOverview, type GoldenEvalReport } from '../api/client'
import { formatBulkheadDomainLabel, formatStopReasonLabel, resolveStopCategoryBadge } from '../domain/agentRuntime'
import { buildGoldenEvalLatexTable, buildGoldenEvalMarkdown } from '../domain/goldenEvalExport'
import ObservabilitySimulacraPanel from '../components/ObservabilitySimulacraPanel.vue'
import { downloadBlobDelayed, triggerMarkdownDownload } from '../domain/studyExport'
import SectionHeading from '../components/SectionHeading.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import FeedbackState from '../components/FeedbackState.vue'
import { vSquashTrack } from '../directives/vSquashTrack'

defineProps<{ embedded?: boolean }>()

type ObsSectionTab = 'routing' | 'runtime' | 'pedagogy' | 'all'
const OBS_SECTION_ORDER: ReadonlyArray<ObsSectionTab> = ['routing', 'runtime', 'pedagogy', 'all']
const OBS_SECTION_TABS: ReadonlyArray<{ id: ObsSectionTab; label: string }> = [
  { id: 'routing', label: '总览与路由追踪' },
  { id: 'runtime', label: '运行时舱壁与容错' },
  { id: 'pedagogy', label: '教学策略与忠实度' },
  { id: 'all', label: '全部展开' },
]

const overview = ref<AgentObservabilityOverview | null>(null)
const limit = ref(30)
const obsSectionTab = ref<ObsSectionTab>('routing')
const tracePage = ref(1)
const TRACE_PAGE_SIZE = 8
const loading = ref(true)
const error = ref('')
const copiedTraceId = ref('')
const exportNotice = ref('')
const copyErrorNotice = ref('')
const goldenEvalReport = ref<GoldenEvalReport | null>(null)
const goldenEvalRunning = ref(false)
const goldenEvalError = ref('')
const goldenEvalNotice = ref('')
type TraceCrossFilter = {
  type: 'intent' | 'stopCategory' | 'stopReason' | 'stageTransition'
  value: string
  label: string
}
const activeTraceFilter = ref<TraceCrossFilter | null>(null)
let copyTimer: ReturnType<typeof setTimeout> | null = null
let loadSeq = 0

function toggleTraceFilter(next: TraceCrossFilter) {
  const cur = activeTraceFilter.value
  if (cur && cur.type === next.type && cur.value === next.value) {
    activeTraceFilter.value = null
  } else {
    activeTraceFilter.value = next
    if (obsSectionTab.value === 'pedagogy' && next.type === 'stageTransition') {
      obsSectionTab.value = 'all'
    }
  }
  tracePage.value = 1
}

function clearTraceFilter() {
  activeTraceFilter.value = null
  tracePage.value = 1
}

function isFilterActive(type: TraceCrossFilter['type'], value: string): boolean {
  return Boolean(activeTraceFilter.value && activeTraceFilter.value.type === type && activeTraceFilter.value.value === value)
}

const ACTIVITY_LABELS: Record<string, string> = {
  TUTOR_STREAM: '流式助教',
  TUTOR_ASK: '同步助教',
  HITL_DECISION: 'HITL 审批',
}

const INTENT_LABELS: Record<string, string> = {
  CONCEPT_QA: '概念辨析与图谱溯源',
  DOC_AUTHORING: '学习文档生成与修订',
  LOCAL_FILE_INSPECT: '本机文档审阅与修订',
  DIAGNOSIS_AND_PLAN: '学情诊断与学习规划',
  STUDY_ACTION_HITL: '学习闭环行动确认',
  SOCRATIC_OR_FEYNMAN: '苏格拉底启发与费曼引导',
}

const ROUTE_SOURCE_LABELS: Record<string, string> = {
  EXPLICIT: "'/' 指令",
  RULE: '规则路由',
  LLM: '轻量模型',
  FALLBACK: '兜底',
}

const PLAN_STATUS_LABELS: Record<string, string> = {
  COMPLETED: '已完成',
  RUNNING: '执行中',
  FAILED: '部分降级',
  PENDING: '待执行',
}

const HITL_ACTION_LABELS: Record<string, string> = {
  CREATE_LEARNING_NOTE: '保存学习笔记',
  CREATE_FLASHCARD: '加入概念闪卡',
  ADD_STUDY_PLAN_ITEM: '追加学习计划',
  SCHEDULE_WRONG_REVIEW: '优先错题复习',
}

const HITL_OUTCOME_LABELS: Record<string, string> = {
  PENDING: '待确认',
  APPROVED: '已执行',
  REJECTED: '已拒绝',
  EXPIRED: '已过期',
  FAILED: '执行失败',
}

function activityLabel(code: string) {
  if (code.startsWith('FEYNMAN_R')) {
    return `费曼第 ${code.slice('FEYNMAN_R'.length) || '1'} 轮`
  }
  return ACTIVITY_LABELS[code] || code
}

function statusLabel(status: string) {
  switch (String(status || '').toUpperCase()) {
    case 'SUCCESS':
      return '正常完成'
    case 'DEGRADED':
      return '降级运行'
    case 'ERROR':
      return '异常中断'
    default:
      return status || '未知'
  }
}

function statusClass(status: string) {
  switch (String(status || '').toUpperCase()) {
    case 'SUCCESS':
      return 'is-ok'
    case 'DEGRADED':
      return 'is-warn'
    case 'ERROR':
      return 'is-err'
    default:
      return 'is-muted'
  }
}

function studioBadgeText(status: string) {
  switch (String(status || '').toUpperCase()) {
    case 'CONNECTED':
      return 'Studio 已连接'
    case 'DEGRADED':
      return 'Studio 降级静默中'
    case 'CONNECTING':
      return 'Studio 连接中'
    default:
      return 'Studio 未启用'
  }
}

function formatTime(iso?: string | null) {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  return date.toLocaleTimeString('zh-CN', { hour12: false })
}

const toolTotals = computed(() => {
  const list = overview.value?.tools ?? []
  const totalCalls = list.reduce((sum, item) => sum + item.calls, 0)
  const pureOkCalls = list.reduce((sum, item) => sum + item.successCalls, 0)
  const completedCalls = list.reduce((sum, item) => sum + item.successCalls + item.askingCalls, 0)
  const askingCalls = list.reduce((sum, item) => sum + item.askingCalls, 0)
  const rate = totalCalls === 0 ? 0 : Math.round((pureOkCalls * 1000) / totalCalls) / 10
  const completionRate = totalCalls === 0 ? 0 : Math.round((completedCalls * 1000) / totalCalls) / 10
  return { totalCalls, rate, completionRate, askingCalls }
})

const hasAnySample = computed(() => {
  const data = overview.value
  if (!data) return false
  const resilience = data.runtimeResilience
  const hasResilienceSamples = Boolean(
    resilience
    && (
      resilience.bulkheads?.some(b => b.acceptedCount > 0 || b.rejectedCount > 0 || b.activeCount > 0)
      || Object.keys(resilience.stopReasons || {}).length > 0
      || (resilience.checkpointAndSteer?.checkpointSaves ?? 0) > 0
      || (resilience.contextOffload?.offloadCount ?? 0) > 0
      || (resilience.contextCompaction?.triggeredCount ?? 0) > 0
    ),
  )
  const scaf = data.scaffolding
  const hasScaffoldingSamples = Boolean(
    scaf
    && (scaf.planningTurns > 0
      || scaf.monitoringTurns > 0
      || scaf.adjustingTurns > 0
      || scaf.fadedTurns > 0
      || scaf.automationBiasInterceptions > 0
      || scaf.completedPmaLoops > 0
      || Object.values(scaf.pedagogicalMoves || {}).some(v => Number(v) > 0)),
  )
  const hasFaithfulnessSamples = Boolean((data.faithfulness?.auditedRuns ?? 0) > 0)
  const hasCalibrationSamples = Boolean((data.calibration?.totalChecks ?? 0) > 0)
  const hasSemanticCacheSamples = Boolean(((data.semanticCache?.hits ?? 0) + (data.semanticCache?.misses ?? 0)) > 0)
  const hasRubricSamples = Boolean((data.pedagogicalRubric?.auditedRuns ?? 0) > 0)
  return data.summary.totalRuns > 0 || data.hitl.totalProposals > 0 || data.recentTraces.length > 0 || hasResilienceSamples || hasScaffoldingSamples || hasFaithfulnessSamples || hasCalibrationSamples || hasSemanticCacheSamples || hasRubricSamples
})

const SCAFFOLD_MATRIX_STAGES = [
  { key: 'PLANNING', label: '规划 (P)' },
  { key: 'MONITORING', label: '监控 (M)' },
  { key: 'ADJUSTING', label: '调整 (A)' },
  { key: 'FADED', label: '渐隐 (F)' },
] as const

const PEDAGOGICAL_MOVE_ITEMS = [
  { key: 'DIRECT_EXPLAIN', label: '直接结构化解释' },
  { key: 'FOUNDATION_EXPLAIN_THEN_CHECK', label: '先讲基础再单点核验' },
  { key: 'TARGETED_LINK_PROBE', label: '单关系靶向追问' },
  { key: 'CONTRASTIVE_CHOICE_HINT', label: '误区反例二选一辨析' },
  { key: 'BUDGET_BAILOUT_EXPLAIN', label: '理解预算熔断直讲' },
] as const

const scaffoldingPanel = computed(() => {
  const raw = overview.value?.scaffolding
  if (!raw) return null
  const transitions = raw.stageTransitions || {}
  const matrixRows = SCAFFOLD_MATRIX_STAGES.map((fromStage) => ({
    key: fromStage.key,
    label: fromStage.label,
    cells: SCAFFOLD_MATRIX_STAGES.map((toStage) => ({
      key: `${fromStage.key}->${toStage.key}`,
      count: Number(transitions[`${fromStage.key}->${toStage.key}`] || 0),
    })),
  }))
  const entryFromNone = SCAFFOLD_MATRIX_STAGES
    .map((stage) => ({
      key: `NONE->${stage.key}`,
      label: `首次进入 ${stage.label}`,
      count: Number(transitions[`NONE->${stage.key}`] || 0),
    }))
    .filter((item) => item.count > 0)
  const maxCellCount = matrixRows.reduce(
    (max, row) => Math.max(max, ...row.cells.map((c) => c.count)),
    0,
  )
  const hasTransitionData = Object.values(transitions).some((v) => Number(v) > 0)
  const moveMap = raw.pedagogicalMoves || {}
  const moveTotal = PEDAGOGICAL_MOVE_ITEMS.reduce((sum, item) => sum + Number(moveMap[item.key] || 0), 0)
  const moveBars = PEDAGOGICAL_MOVE_ITEMS.map((item) => {
    const count = Number(moveMap[item.key] || 0)
    return {
      key: item.key,
      label: item.label,
      count,
      pct: moveTotal === 0 ? 0 : Math.round((count * 1000) / moveTotal) / 10,
    }
  })
  const hasEapdData = moveTotal > 0
    || (raw.selfBridgedLoops ?? 0) > 0
    || (raw.budgetBailoutLoops ?? 0) > 0
    || (raw.userDirectSkipLoops ?? 0) > 0
    || (raw.avgTurnsToConvergence ?? 0) > 0
  return {
    planningTurns: raw.planningTurns ?? 0,
    monitoringTurns: raw.monitoringTurns ?? 0,
    adjustingTurns: raw.adjustingTurns ?? 0,
    fadedTurns: raw.fadedTurns ?? 0,
    automationBiasInterceptions: raw.automationBiasInterceptions ?? 0,
    completedPmaLoops: raw.completedPmaLoops ?? 0,
    loadReducedTurns: raw.loadReducedTurns ?? 0,
    misconceptionTargetedTurns: raw.misconceptionTargetedTurns ?? 0,
    expertiseFastFadeTurns: raw.expertiseFastFadeTurns ?? 0,
    stallRecoveryRatePct: Math.round(((raw.stallRecoveryRate ?? 0) * 1000)) / 10,
    hasLearnerAdaptationData:
      raw.loadReducedTurns !== undefined
      || raw.misconceptionTargetedTurns !== undefined
      || raw.expertiseFastFadeTurns !== undefined
      || raw.stallRecoveryRate !== undefined,
    matrixRows,
    entryFromNone,
    maxCellCount,
    hasTransitionData,
    hasEapdData,
    moveBars,
    selfBridgedLoops: raw.selfBridgedLoops ?? 0,
    budgetBailoutLoops: raw.budgetBailoutLoops ?? 0,
    userDirectSkipLoops: raw.userDirectSkipLoops ?? 0,
    selfBridgedRatePct: Math.round(((raw.selfBridgedRate ?? 0) * 1000)) / 10,
    avgTurnsToConvergenceText: (raw.avgTurnsToConvergence ?? 0) > 0
      ? `${Math.round((raw.avgTurnsToConvergence ?? 0) * 10) / 10} 轮`
      : '—',
  }
})

function heatmapCellStyle(count: number, maxCount: number) {
  if (!count || maxCount <= 0) {
    return { backgroundColor: 'var(--surface-soft)' }
  }
  const intensity = Math.max(18, Math.min(48, Math.round((count / maxCount) * 48)))
  return {
    backgroundColor: `color-mix(in srgb, var(--accent) ${intensity}%, var(--surface-soft))`,
  }
}

const RUBRIC_DIMENSION_LABELS: Record<string, string> = {
  mistake_identification: '错因识别',
  mistake_location: '错位定位',
  providing_guidance: '启发引导',
  non_spoiler: '防直接泄密',
  actionability: '行动可执行性',
  coherence: '逻辑连贯',
  tone_humanness: '语气与鼓励',
  grounding_alignment: '证据锚定',
}

const semanticCachePanel = computed(() => {
  const raw = overview.value?.semanticCache
  if (!raw) return null
  const total = (raw.hits ?? 0) + (raw.misses ?? 0)
  if (total <= 0) return null
  return {
    hits: raw.hits ?? 0,
    misses: raw.misses ?? 0,
    total,
    hitRate: raw.hitRate ?? 0,
  }
})

const pedagogicalRubricPanel = computed(() => {
  const raw = overview.value?.pedagogicalRubric
  if (!raw || (raw.auditedRuns ?? 0) <= 0) return null
  const dims = Object.entries(RUBRIC_DIMENSION_LABELS).map(([code, label]) => {
    const avg = Number(raw.dimensionAverages?.[code] ?? 0)
    return {
      code,
      label,
      avgText: avg.toFixed(2),
      pct: Math.max(0, Math.min(100, Math.round((avg / 2) * 100))),
    }
  })
  return {
    auditedRuns: raw.auditedRuns ?? 0,
    passedRuns: raw.passedRuns ?? 0,
    avgScore: raw.avgScore ?? 0,
    passRate: raw.passRate ?? 0,
    dims,
  }
})

const calibrationPanel = computed(() => {
  const raw = overview.value?.calibration
  if (!raw || (raw.totalChecks ?? 0) <= 0) return null
  const overconfPct = Math.round(((raw.overconfidenceRate ?? 0) * 1000)) / 10
  const aceText = Number.isFinite(raw.meanAbsoluteCalibrationError)
    ? raw.meanAbsoluteCalibrationError.toFixed(2)
    : '0.00'
  const brierText = Number.isFinite(raw.meanBrierScore)
    ? raw.meanBrierScore.toFixed(2)
    : '0.00'
  return {
    totalChecks: raw.totalChecks,
    correctCount: raw.correctCount ?? 0,
    illusionCount: raw.illusionOfCompetenceCount ?? 0,
    underconfidentCount: raw.underconfidentCount ?? 0,
    overconfPct,
    aceText,
    brierText,
  }
})

const faithfulnessPanel = computed(() => {
  const raw = overview.value?.faithfulness
  if (!raw) return null
  const fmtPct = (v?: number) => `${Math.round(((Number.isFinite(v) ? (v as number) : 0) * 1000)) / 10}%`
  return {
    auditedRuns: raw.auditedRuns ?? 0,
    verifiedRuns: raw.verifiedRuns ?? 0,
    cautionRuns: raw.cautionRuns ?? 0,
    contradictionAlertRuns: raw.contradictionAlertRuns ?? 0,
    avgSymbolicEntailmentPct: fmtPct(raw.avgSymbolicEntailment),
    avgContradictionRatePct: fmtPct(raw.avgContradictionRate),
    avgNetFidelityPct: fmtPct(raw.avgNetFidelity),
    avgTripleCoveragePct: fmtPct(raw.avgTripleCoverage),
    directionInversionCount: raw.directionInversionCount ?? 0,
    negationConflictCount: raw.negationConflictCount ?? 0,
    qualifierOmittedCount: raw.qualifierOmittedCount ?? 0,
    unsupportedNumberCount: raw.unsupportedNumberCount ?? 0,
    cragCorrectCount: raw.cragCorrectCount ?? 0,
    cragAmbiguousCount: raw.cragAmbiguousCount ?? 0,
    cragIncorrectRewrittenCount: raw.cragIncorrectRewrittenCount ?? 0,
    cragIncorrectFallbackCount: raw.cragIncorrectFallbackCount ?? 0,
    patchTriggeredCount: raw.patchTriggeredCount ?? 0,
    patchEmittedCount: raw.patchEmittedCount ?? 0,
    hasCragOrPatchData:
      raw.cragCorrectCount !== undefined
      || raw.cragAmbiguousCount !== undefined
      || raw.cragIncorrectRewrittenCount !== undefined
      || raw.cragIncorrectFallbackCount !== undefined
      || raw.patchTriggeredCount !== undefined
      || raw.patchEmittedCount !== undefined,
  }
})

const resiliencePanel = computed(() => {
  const raw = overview.value?.runtimeResilience
  if (!raw) {
    return {
      present: false,
      bulkheads: [],
      stopCategories: [] as Array<{ key: string; label: string; count: number; tone: string }>,
      stopReasonItems: [] as Array<{ key: string; label: string; count: number; tone: string }>,
      toolGovernance: {
        preValidationRejects: 0,
        transientErrors: 0,
        validationErrors: 0,
        fatalErrors: 0,
        retryAttempts: 0,
        retrySuccesses: 0,
        loopDetections: 0,
        circuitBreaks: 0,
      },
      contextOffload: { offloadCount: 0, offloadReadCount: 0, totalOffloadedChars: 0 },
      contextCompaction: {
        triggeredCount: 0,
        droppedMessagesTotal: 0,
        charsBeforeTotal: 0,
        charsAfterTotal: 0,
        asyncRuns: 0,
        asyncSuccesses: 0,
        asyncFallbacks: 0,
      },
      checkpointAndSteer: {
        checkpointSaves: 0,
        steerAppendCount: 0,
        steerRedirectCount: 0,
        steerAbortCount: 0,
        resumeAttempts: 0,
        resumeSuccesses: 0,
      },
      totalAccepted: 0,
      totalRejected: 0,
    }
  }
  const bulkheads = (raw.bulkheads ?? []).map((b) => {
    const ratio = b.maxConcurrent > 0 ? Math.min(100, Math.round((b.activeCount * 1000) / b.maxConcurrent) / 10) : 0
    return {
      ...b,
      label: formatBulkheadDomainLabel(b.domain, b.displayLabel),
      utilizationPct: ratio,
    }
  })
  const totalAccepted = bulkheads.reduce((sum, b) => sum + (b.acceptedCount || 0), 0)
  const totalRejected = bulkheads.reduce((sum, b) => sum + (b.rejectedCount || 0), 0)

  const categoryTotals: Record<string, number> = {
    NORMAL_CONVERGED: 0,
    SAFETY_OR_BUDGET_LIMIT: 0,
    EXTERNAL_OR_HUMAN_INTERRUPT: 0,
    SYSTEM_ERROR: 0,
  }
  const stopReasonItems: Array<{ key: string; label: string; count: number; tone: string }> = []
  for (const [key, count] of Object.entries(raw.stopReasons || {})) {
    const safeCount = Number(count) || 0
    if (safeCount <= 0) continue
    const badge = resolveStopCategoryBadge(key)
    if (badge?.category === 'RUNNING') {
      continue
    }
    const cat = badge?.category || 'SYSTEM_ERROR'
    categoryTotals[cat] = (categoryTotals[cat] || 0) + safeCount
    stopReasonItems.push({
      key,
      label: formatStopReasonLabel(key),
      count: safeCount,
      tone: badge?.tone || 'error',
    })
  }
  const stopCategories = [
    { key: 'NORMAL_CONVERGED', label: '正常收敛', count: categoryTotals.NORMAL_CONVERGED, tone: 'converged' },
    { key: 'SAFETY_OR_BUDGET_LIMIT', label: '安全预算停机', count: categoryTotals.SAFETY_OR_BUDGET_LIMIT, tone: 'budget' },
    { key: 'EXTERNAL_OR_HUMAN_INTERRUPT', label: '人工与外部中断', count: categoryTotals.EXTERNAL_OR_HUMAN_INTERRUPT, tone: 'interrupt' },
    { key: 'SYSTEM_ERROR', label: '系统异常降级', count: categoryTotals.SYSTEM_ERROR, tone: 'error' },
  ]
  return {
    present: true,
    bulkheads,
    stopCategories,
    stopReasonItems,
    toolGovernance: raw.toolGovernance ?? {
      preValidationRejects: 0,
      transientErrors: 0,
      validationErrors: 0,
      fatalErrors: 0,
      retryAttempts: 0,
      retrySuccesses: 0,
      loopDetections: 0,
      circuitBreaks: 0,
    },
    contextOffload: raw.contextOffload ?? { offloadCount: 0, offloadReadCount: 0, totalOffloadedChars: 0 },
    contextCompaction: raw.contextCompaction ?? {
      triggeredCount: 0,
      droppedMessagesTotal: 0,
      charsBeforeTotal: 0,
      charsAfterTotal: 0,
      asyncRuns: 0,
      asyncSuccesses: 0,
      asyncFallbacks: 0,
    },
    checkpointAndSteer: raw.checkpointAndSteer ?? {
      checkpointSaves: 0,
      steerAppendCount: 0,
      steerRedirectCount: 0,
      steerAbortCount: 0,
      resumeAttempts: 0,
      resumeSuccesses: 0,
    },
    totalAccepted,
    totalRejected,
  }
})

const intentMetrics = computed(() => {
  const summary = overview.value?.summary
  const routedRuns = summary?.routedRuns ?? 0
  const prunedTotal = summary?.prunedToolCallsTotal ?? 0
  const planRuns = summary?.planRuns ?? 0
  const avgPruned = routedRuns === 0 ? 0 : Math.round((prunedTotal * 10) / routedRuns) / 10
  const planRatio = routedRuns === 0 ? 0 : Math.round((planRuns * 1000) / routedRuns) / 10
  const rawList = overview.value?.intents ?? []
  const intentTotal = rawList.reduce((sum, item) => sum + item.invocations, 0)
  const bars = rawList.map(item => ({
    ...item,
    label: item.displayLabel || INTENT_LABELS[item.intent] || item.intent,
    pct: intentTotal === 0 ? 0 : Math.round((item.invocations * 1000) / intentTotal) / 10,
  }))
  return {
    routedRuns,
    prunedTotal,
    avgPruned,
    planRuns,
    planRatio,
    intentTotal,
    bars,
    hasData: routedRuns > 0 || prunedTotal > 0 || planRuns > 0 || bars.length > 0,
  }
})

const hitlSegments = computed(() => {
  const hitl = overview.value?.hitl
  if (!hitl) return []
  const rows = [
    { key: 'approved', label: '已批准执行', count: hitl.approvedCount, cls: 'is-approved' },
    { key: 'rejected', label: '已拒绝', count: hitl.rejectedCount, cls: 'is-rejected' },
    { key: 'pending', label: '待学生确认', count: hitl.pendingCount, cls: 'is-pending' },
    { key: 'expired', label: '已过期', count: hitl.expiredCount, cls: 'is-expired' },
    { key: 'failed', label: '执行失败', count: hitl.failedCount, cls: 'is-failed' },
  ]
  const total = rows.reduce((sum, r) => sum + r.count, 0)
  return rows.map(r => ({
    ...r,
    pct: total === 0 ? 0 : Math.round((r.count * 1000) / total) / 10,
  }))
})

const filteredRecentTraces = computed(() => {
  const list = overview.value?.recentTraces ?? []
  const f = activeTraceFilter.value
  if (!f) return list
  return list.filter((item) => {
    if (f.type === 'intent') return item.routedIntent === f.value
    if (f.type === 'stopReason') return item.stopReason === f.value
    if (f.type === 'stopCategory') {
      const badge = item.stopReason ? resolveStopCategoryBadge(item.stopReason) : null
      return badge?.category === f.value
    }
    if (f.type === 'stageTransition') {
      return item.scaffoldTransition === f.value
    }
    return true
  })
})

const totalTracePages = computed(() => {
  const total = filteredRecentTraces.value.length
  return Math.max(1, Math.ceil(total / TRACE_PAGE_SIZE))
})

const pagedRecentTraces = computed(() => {
  const list = filteredRecentTraces.value
  const safePage = Math.min(Math.max(1, tracePage.value), totalTracePages.value)
  const start = (safePage - 1) * TRACE_PAGE_SIZE
  return list.slice(start, start + TRACE_PAGE_SIZE)
})

const showRoutingSection = computed(() => obsSectionTab.value === 'routing' || obsSectionTab.value === 'all')
const showRuntimeSection = computed(() => obsSectionTab.value === 'runtime' || obsSectionTab.value === 'all')
const showPedagogySection = computed(() => obsSectionTab.value === 'pedagogy' || obsSectionTab.value === 'all')
const showTracesSection = computed(() => obsSectionTab.value !== 'pedagogy')
const traceSwapKey = computed(() => {
  const f = activeTraceFilter.value
  const filterSig = f ? `${f.type}:${f.value}` : ''
  return `${filterSig}::${tracePage.value}::${limit.value}`
})

watch(totalTracePages, (maxPage) => {
  if (tracePage.value > maxPage) tracePage.value = maxPage
})

const hitlBarAriaLabel = computed(() => {
  const active = hitlSegments.value.filter(item => item.count > 0)
  if (!active.length) return 'HITL 审批状态比例条：暂无提案'
  return `HITL 审批状态比例条：${active.map(item => `${item.label} ${item.count} 项（${item.pct}%）`).join('，')}`
})

async function load() {
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  exportNotice.value = ''
  copyErrorNotice.value = ''
  try {
    const res = await learningApi.fetchAgentObservabilityOverview(limit.value)
    if (seq !== loadSeq) return
    overview.value = res
    tracePage.value = 1
    if (typeof learningApi.fetchLatestGoldenEval === 'function') {
      try {
        const latestEval = await learningApi.fetchLatestGoldenEval()
        if (seq === loadSeq && latestEval?.available && latestEval.report) {
          goldenEvalReport.value = latestEval.report
        }
      } catch {
        // 离线黄金集最新缓存不存在或未就绪时保持待执行空态
      }
    }
  } catch (cause) {
    if (seq !== loadSeq) return
    error.value = apiError(cause, '智能体运行观测数据暂不可用')
  } finally {
    if (seq === loadSeq) {
      loading.value = false
    }
  }
}

async function copyTraceId(traceId: string) {
  if (!traceId) return
  copyErrorNotice.value = ''
  try {
    if (!navigator.clipboard || typeof navigator.clipboard.writeText !== 'function') {
      throw new Error('Clipboard API unavailable')
    }
    await navigator.clipboard.writeText(traceId)
    copiedTraceId.value = traceId
    if (copyTimer) clearTimeout(copyTimer)
    copyTimer = setTimeout(() => {
      copiedTraceId.value = ''
    }, 1800)
  } catch {
    copiedTraceId.value = ''
    copyErrorNotice.value = '复制 Trace ID 失败，请检查浏览器剪贴板权限或手动选择复制'
  }
}

function exportObservabilitySnapshot() {
  if (!overview.value) return
  const snapshot = {
    schemaVersion: 'slp-agent-observability-v1',
    exportedAt: new Date().toISOString(),
    limit: limit.value,
    overview: overview.value,
  }
  const blob = new Blob([JSON.stringify(snapshot, null, 2)], { type: 'application/json;charset=utf-8' })
  downloadBlobDelayed(blob, `agent-observability-${new Date().toISOString().slice(0, 10)}.json`)
  exportNotice.value = '已导出脱敏智能体运行观测 JSON 快照'
}

async function executeGoldenEval() {
  if (goldenEvalRunning.value || typeof learningApi.runGoldenEval !== 'function') return
  goldenEvalRunning.value = true
  goldenEvalError.value = ''
  goldenEvalNotice.value = ''
  try {
    const res = await learningApi.runGoldenEval()
    if (res?.available && res.report) {
      goldenEvalReport.value = res.report
      goldenEvalNotice.value = `已完成 ${res.report.totalCases} 例黄金基准回归（通过 ${res.report.passedCases}/${res.report.totalCases}，耗时 ${res.report.durationMs} ms）`
    }
  } catch (cause) {
    goldenEvalError.value = apiError(cause, '执行离线黄金基准回归失败')
  } finally {
    goldenEvalRunning.value = false
  }
}

async function copyGoldenEvalLatex() {
  if (!goldenEvalReport.value) return
  goldenEvalError.value = ''
  copyErrorNotice.value = ''
  try {
    if (!navigator.clipboard || typeof navigator.clipboard.writeText !== 'function') {
      throw new Error('Clipboard API unavailable')
    }
    const latex = buildGoldenEvalLatexTable(goldenEvalReport.value)
    await navigator.clipboard.writeText(latex)
    goldenEvalNotice.value = '已复制论文第 5 章 LaTeX booktabs 三线实证表到剪贴板'
  } catch {
    copyErrorNotice.value = '复制 LaTeX 表格失败，请检查浏览器剪贴板权限或下载 Markdown 报告'
  }
}

function downloadGoldenEvalMd() {
  if (!goldenEvalReport.value) return
  const md = buildGoldenEvalMarkdown(goldenEvalReport.value)
  triggerMarkdownDownload(md, `agent-golden-eval-${new Date().toISOString().slice(0, 10)}.md`)
  goldenEvalNotice.value = '已下载 Markdown 黄金基准实证报告'
}

onMounted(() => void load())
onBeforeUnmount(() => {
  if (copyTimer) clearTimeout(copyTimer)
})
</script>

<template>
  <div class="page-stack agent-obs-page" data-testid="agent-observability-page">
    <SectionHeading
      :embedded="embedded"
      title="智能体运行观测台"
      description="多智能体委派、工具耗时、HITL 审批与脱敏执行追踪"
    >
      <div class="row-actions">
        <select
          v-model.number="limit"
          class="obs-limit-select"
          aria-label="最近追踪条数"
          data-testid="agent-obs-limit"
          @change="load"
        >
          <option :value="20">最近 20 条</option>
          <option :value="30">最近 30 条</option>
          <option :value="50">最近 50 条</option>
        </select>
        <button
          type="button"
          class="button button-outline"
          data-testid="agent-obs-export-json"
          :disabled="loading || !overview"
          @click="exportObservabilitySnapshot"
        >
          <Download :size="15" aria-hidden="true" />
          <span>导出快照 JSON</span>
        </button>
        <button
          type="button"
          class="button button-outline"
          data-testid="agent-obs-refresh"
          :disabled="loading"
          @click="load"
        >
          <RefreshCw :size="15" aria-hidden="true" />
          <span>刷新</span>
        </button>
      </div>
    </SectionHeading>

    <div v-if="error" class="inline-notice error-notice" role="alert">{{ error }}</div>
    <div v-if="copyErrorNotice" class="inline-notice" role="alert" data-testid="agent-obs-copy-error">{{ copyErrorNotice }}</div>
    <div v-if="exportNotice" class="inline-notice success" role="status" data-testid="agent-obs-export-notice">{{ exportNotice }}</div>

    <FeedbackState
      v-if="loading && !overview"
      loading
      :delay-ms="150"
      skeleton="list"
      :skeleton-rows="4"
      min-height="240px"
      loading-title="正在加载智能体运行指标"
    />

    <template v-else-if="overview">
      <section class="obs-runtime-strip" aria-label="运行时健康状态" data-testid="agent-obs-runtime-strip">
        <span class="obs-runtime-pill" :class="overview.runtime.agentscopeEnabled ? 'is-ok' : 'is-warn'">
          <Cpu :size="14" aria-hidden="true" />
          <span>{{ overview.runtime.agentscopeEnabled ? 'AgentScope 2.0.5 已启用' : '传统稳健链路' }}</span>
        </span>
        <span class="obs-runtime-pill is-neutral">
          <Database :size="14" aria-hidden="true" />
          <span>{{ overview.runtime.sessionStoreMode === 'redis' ? 'Redis 会话存储（ACL 安全）' : '本地有界内存存储' }}</span>
        </span>
        <span
          class="obs-runtime-pill"
          :class="overview.runtime.studioStatus === 'CONNECTED' ? 'is-ok' : overview.runtime.studioStatus === 'DEGRADED' ? 'is-warn' : 'is-neutral'"
          data-testid="agent-obs-studio-status"
        >
          <Activity :size="14" aria-hidden="true" />
          <span>{{ studioBadgeText(overview.runtime.studioStatus) }}</span>
        </span>
        <span v-if="overview.runtime.droppedStudioReports > 0" class="obs-runtime-meta">
          异步队列丢弃 {{ overview.runtime.droppedStudioReports }} 条
        </span>
        <span v-if="overview.runtime.lastStudioErrorSummary" class="obs-runtime-meta">
          {{ overview.runtime.lastStudioErrorSummary }}
        </span>
      </section>

      <section class="obs-kpi-grid" aria-label="核心运行指标" data-testid="agent-obs-kpi-grid">
        <article class="obs-kpi-card">
          <span class="obs-kpi-label">智能体总调用量</span>
          <strong class="obs-kpi-value">{{ overview.summary.totalRuns }}</strong>
          <small class="obs-kpi-sub">
            正常 {{ overview.summary.successRuns }} · 降级 {{ overview.summary.degradedRuns }} · 异常 {{ overview.summary.failedRuns }}
          </small>
        </article>
        <article class="obs-kpi-card">
          <span class="obs-kpi-label">工具纯成功率</span>
          <strong class="obs-kpi-value">{{ toolTotals.rate }}%</strong>
          <small class="obs-kpi-sub">
            共 {{ toolTotals.totalCalls }} 次调用 · 含待确认完成率 {{ toolTotals.completionRate }}%<template v-if="toolTotals.askingCalls > 0">（待确认 {{ toolTotals.askingCalls }}）</template> · {{ overview.summary.totalEstimatedTokens }} tok
          </small>
        </article>
        <article class="obs-kpi-card">
          <span class="obs-kpi-label">P95 响应耗时</span>
          <strong class="obs-kpi-value">{{ overview.summary.p95DurationMs }} ms</strong>
          <small class="obs-kpi-sub">
            平均 {{ overview.summary.avgDurationMs }} ms · 苏格拉底占比 {{ overview.summary.socraticRatio }}%<template v-if="overview.summary.ttftP50Ms || overview.summary.ttftP95Ms"> · TTFT P50/P95 {{ overview.summary.ttftP50Ms ?? 0 }}/{{ overview.summary.ttftP95Ms ?? 0 }} ms</template>
          </small>
        </article>
        <article class="obs-kpi-card">
          <span class="obs-kpi-label">HITL 审批通过率</span>
          <strong class="obs-kpi-value">{{ overview.hitl.approvalRate }}%</strong>
          <small class="obs-kpi-sub">共生成 {{ overview.hitl.totalProposals }} 项提案 · 已批准 {{ overview.hitl.approvedCount }}</small>
        </article>
      </section>

      <FeedbackState
        v-if="!hasAnySample"
        empty
        empty-title="暂无智能体运行样本"
        empty-text="当学生使用 AI 助教自由答疑、多轮费曼自检或审批行动提案后，将自动汇总脱敏指标与执行时间线。"
      />

      <template v-else>
        <div
          v-squash-track="{ itemSelector: '.obs-section-tab', variant: 'accent-soft' }"
          class="obs-section-tabs"
          role="tablist"
          aria-label="智能体观测视图分段"
          data-testid="agent-obs-section-tabs"
        >
          <button
            v-for="tab in OBS_SECTION_TABS"
            :key="tab.id"
            type="button"
            role="tab"
            class="obs-section-tab"
            :class="{ active: obsSectionTab === tab.id }"
            :aria-selected="obsSectionTab === tab.id"
            :data-testid="`agent-obs-tab-${tab.id}`"
            @click="obsSectionTab = tab.id"
          >
            {{ tab.label }}
          </button>
        </div>

        <ContentSwapStage
          :swap-key="obsSectionTab"
          :order="OBS_SECTION_ORDER"
          variant="slide"
        >
          <div class="obs-section-stage-stack">
            <section
              v-if="showRoutingSection"
              class="obs-panel"
              aria-label="意图路由与多步规划分布"
              data-testid="agent-obs-intent-panel"
            >
          <header class="obs-panel-head">
            <h2>混合意图路由与多步规划分布</h2>
            <span class="obs-feynman-badge">
              多步规划 {{ intentMetrics.planRuns }} 次 · 占比 {{ intentMetrics.planRatio }}%
            </span>
          </header>

          <div class="obs-intent-summary-row">
            <span class="obs-subagent-chip">
              <strong>路由执行次数</strong>
              <span>{{ intentMetrics.routedRuns }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>累计裁剪无关工具</strong>
              <span>{{ intentMetrics.prunedTotal }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>平均每次裁剪工具</strong>
              <span>{{ intentMetrics.avgPruned }} 个</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>多步规划触发</strong>
              <span>{{ intentMetrics.planRuns }} 次</span>
            </span>
          </div>

          <div v-if="intentMetrics.bars.length" class="obs-intent-bars">
            <button
              v-for="row in intentMetrics.bars"
              :key="row.intent"
              type="button"
              class="obs-intent-bar-row obs-filter-trigger"
              :class="{ 'is-filtered': isFilterActive('intent', row.intent) }"
              :aria-pressed="isFilterActive('intent', row.intent)"
              :title="`按「${row.label}」筛选最近追踪`"
              :data-testid="`agent-obs-intent-${row.intent}`"
              @click="toggleTraceFilter({ type: 'intent', value: row.intent, label: `意图：${row.label}` })"
            >
              <div class="obs-intent-bar-label">
                <span>{{ row.label }}</span>
                <span class="obs-intent-bar-count">{{ row.invocations }} 次 ({{ row.pct }}%)</span>
              </div>
              <div class="obs-intent-track">
                <span
                  class="obs-intent-fill"
                  :style="{ width: `${row.invocations > 0 ? Math.max(4, row.pct) : 0}%` }"
                ></span>
              </div>
            </button>
          </div>
          <p v-else class="obs-empty-inline">暂未产生混合意图路由统计样本。</p>
        </section>

        <section
          v-if="showRuntimeSection && resiliencePanel.present"
          class="obs-panel"
          aria-label="运行时调度、容错与续跑监控"
          data-testid="agent-obs-resilience-panel"
        >
          <header class="obs-panel-head">
            <h2>运行时调度、容错与续跑监控</h2>
            <span class="obs-feynman-badge">
              总放行 {{ resiliencePanel.totalAccepted }} · 限流拒绝 {{ resiliencePanel.totalRejected }}
            </span>
          </header>

          <div
            v-if="resiliencePanel.bulkheads.length"
            class="obs-bulkhead-grid"
            data-testid="agent-obs-bulkhead-grid"
          >
            <article
              v-for="bh in resiliencePanel.bulkheads"
              :key="bh.domain"
              class="obs-bulkhead-card"
              :data-testid="`agent-obs-bulkhead-${bh.domain}`"
            >
              <div class="obs-bulkhead-top">
                <strong class="obs-bulkhead-name">{{ bh.label }}</strong>
                <span class="obs-bulkhead-cap">{{ bh.activeCount }}/{{ bh.maxConcurrent }} 活跃</span>
              </div>
              <div class="obs-intent-track">
                <span
                  class="obs-intent-fill"
                  :style="{ width: `${bh.activeCount > 0 ? Math.max(6, bh.utilizationPct) : 0}%` }"
                ></span>
              </div>
              <div class="obs-bulkhead-meta">
                <span>排队 {{ bh.waiterCount }}</span>
                <span>通过 {{ bh.acceptedCount }}</span>
                <span>限流 {{ bh.rejectedCount }}</span>
                <span>P95 {{ bh.p95WaitMs }} ms</span>
              </div>
            </article>
          </div>

          <div class="obs-stop-section" data-testid="agent-obs-stop-reasons">
            <div class="obs-stop-categories">
              <button
                v-for="cat in resiliencePanel.stopCategories"
                :key="cat.key"
                type="button"
                class="obs-stop-cat-pill obs-filter-chip"
                :class="[`is-${cat.tone}`, { 'is-filtered': isFilterActive('stopCategory', cat.key) }]"
                :aria-pressed="isFilterActive('stopCategory', cat.key)"
                :data-testid="`agent-obs-stop-cat-${cat.key}`"
                @click="toggleTraceFilter({ type: 'stopCategory', value: cat.key, label: `停机分类：${cat.label}` })"
              >
                <span>{{ cat.label }}</span>
                <strong>{{ cat.count }}</strong>
              </button>
            </div>
            <div v-if="resiliencePanel.stopReasonItems.length" class="obs-stop-reason-list">
              <button
                v-for="sr in resiliencePanel.stopReasonItems"
                :key="sr.key"
                type="button"
                class="obs-subagent-chip obs-filter-chip"
                :class="{ 'is-filtered': isFilterActive('stopReason', sr.key) }"
                :aria-pressed="isFilterActive('stopReason', sr.key)"
                :data-testid="`agent-obs-stop-${sr.key}`"
                @click="toggleTraceFilter({ type: 'stopReason', value: sr.key, label: `停机原因：${sr.label}` })"
              >
                <strong>{{ sr.label }}</strong>
                <span>{{ sr.count }} 次</span>
              </button>
            </div>
          </div>

          <div class="obs-subagent-row" data-testid="agent-obs-governance-chips">
            <span class="obs-subagent-chip">
              <strong>预校验拦截</strong>
              <span>{{ resiliencePanel.toolGovernance.preValidationRejects }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>瞬时重试成功</strong>
              <span>{{ resiliencePanel.toolGovernance.retrySuccesses }}/{{ resiliencePanel.toolGovernance.retryAttempts }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>三分法错误(瞬/校/绝)</strong>
              <span>{{ resiliencePanel.toolGovernance.transientErrors }}/{{ resiliencePanel.toolGovernance.validationErrors }}/{{ resiliencePanel.toolGovernance.fatalErrors }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>防死循环 / 熔断</strong>
              <span>{{ resiliencePanel.toolGovernance.loopDetections }} / {{ resiliencePanel.toolGovernance.circuitBreaks }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>冷外存卸载 / 回读</strong>
              <span>{{ resiliencePanel.contextOffload.offloadCount }} / {{ resiliencePanel.contextOffload.offloadReadCount }} ({{ resiliencePanel.contextOffload.totalOffloadedChars }} 字)</span>
            </span>
            <span class="obs-subagent-chip" data-testid="agent-obs-compaction-chip">
              <strong>上下文压缩 / 净省</strong>
              <span>{{ resiliencePanel.contextCompaction.triggeredCount }} 次 / 折 {{ resiliencePanel.contextCompaction.droppedMessagesTotal }} 条（净省 {{ Math.max(0, resiliencePanel.contextCompaction.charsBeforeTotal - resiliencePanel.contextCompaction.charsAfterTotal) }} 字）</span>
            </span>
            <span class="obs-subagent-chip" data-testid="agent-obs-compaction-async-chip">
              <strong>异步语义摘要(成/降)</strong>
              <span>{{ resiliencePanel.contextCompaction.asyncSuccesses }}/{{ resiliencePanel.contextCompaction.asyncFallbacks }}（总 {{ resiliencePanel.contextCompaction.asyncRuns }}）</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>步级快照落盘</strong>
              <span>{{ resiliencePanel.checkpointAndSteer.checkpointSaves }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>中途 Steer(追/转/停)</strong>
              <span>{{ resiliencePanel.checkpointAndSteer.steerAppendCount }}/{{ resiliencePanel.checkpointAndSteer.steerRedirectCount }}/{{ resiliencePanel.checkpointAndSteer.steerAbortCount }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>断点续跑成功</strong>
              <span>{{ resiliencePanel.checkpointAndSteer.resumeSuccesses }}/{{ resiliencePanel.checkpointAndSteer.resumeAttempts }}</span>
            </span>
          </div>
        </section>

        <p
          v-else-if="obsSectionTab === 'runtime' && !resiliencePanel.present"
          class="obs-panel obs-empty-inline"
        >
          当前快照暂未记录四域舱壁与容错运行指标。
        </p>

        <section
          v-if="showPedagogySection && faithfulnessPanel"
          class="obs-panel"
          aria-label="符号证据忠实度核验与矛盾分布"
          data-testid="agent-obs-faithfulness-panel"
        >
          <header class="obs-panel-head">
            <h2>符号证据忠实度核验（规则代理）</h2>
            <span class="obs-feynman-badge">
              已核验 {{ faithfulnessPanel.auditedRuns }} 次 · 通过 {{ faithfulnessPanel.verifiedRuns }} / 复核 {{ faithfulnessPanel.cautionRuns }} / 冲突告警 {{ faithfulnessPanel.contradictionAlertRuns }}
            </span>
          </header>
          <div class="obs-subagent-row">
            <span class="obs-subagent-chip">
              <strong>平均支持度</strong>
              <span>{{ faithfulnessPanel.avgSymbolicEntailmentPct }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>平均矛盾率</strong>
              <span>{{ faithfulnessPanel.avgContradictionRatePct }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>平均净忠实度</strong>
              <span>{{ faithfulnessPanel.avgNetFidelityPct }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>平均三元组覆盖</strong>
              <span>{{ faithfulnessPanel.avgTripleCoveragePct }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>方向反转</strong>
              <span>{{ faithfulnessPanel.directionInversionCount }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>否定冲突</strong>
              <span>{{ faithfulnessPanel.negationConflictCount }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>限定词遗漏</strong>
              <span>{{ faithfulnessPanel.qualifierOmittedCount }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>数值越界</strong>
              <span>{{ faithfulnessPanel.unsupportedNumberCount }} 次</span>
            </span>
            <template v-if="faithfulnessPanel.hasCragOrPatchData">
              <span class="obs-subagent-chip" data-testid="agent-obs-crag-stats">
                <strong>CRAG 门控</strong>
                <span>直通 {{ faithfulnessPanel.cragCorrectCount }} · 裁剪 {{ faithfulnessPanel.cragAmbiguousCount }} · 改写 {{ faithfulnessPanel.cragIncorrectRewrittenCount }} · 降级 {{ faithfulnessPanel.cragIncorrectFallbackCount }}</span>
              </span>
              <span class="obs-subagent-chip" data-testid="agent-obs-patch-stats">
                <strong>流式核校建议</strong>
                <span>发出 {{ faithfulnessPanel.patchEmittedCount }} / 触发 {{ faithfulnessPanel.patchTriggeredCount }}</span>
              </span>
            </template>
          </div>
        </section>

        <section
          v-if="showPedagogySection && scaffoldingPanel"
          class="obs-panel"
          aria-label="元认知脚手架与防盲从统计"
          data-testid="agent-obs-scaffolding-panel"
        >
          <header class="obs-panel-head">
            <h2>元认知脚手架与跃迁分析</h2>
            <span class="obs-feynman-badge">
              完成闭环 {{ scaffoldingPanel.completedPmaLoops }} 次 · 防盲从拦截 {{ scaffoldingPanel.automationBiasInterceptions }} 次
            </span>
          </header>
          <div class="obs-subagent-row">
            <span class="obs-subagent-chip">
              <strong>规划（Planning）</strong>
              <span>{{ scaffoldingPanel.planningTurns }} 轮</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>监控（Monitoring）</strong>
              <span>{{ scaffoldingPanel.monitoringTurns }} 轮</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>调整（Adjusting）</strong>
              <span>{{ scaffoldingPanel.adjustingTurns }} 轮</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>渐隐（Faded）</strong>
              <span>{{ scaffoldingPanel.fadedTurns }} 轮</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>防盲从拦截</strong>
              <span>{{ scaffoldingPanel.automationBiasInterceptions }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>完成 P-M-A 闭环</strong>
              <span>{{ scaffoldingPanel.completedPmaLoops }} 次</span>
            </span>
            <span
              v-if="calibrationPanel"
              class="obs-subagent-chip"
              data-testid="agent-obs-calibration-stats"
            >
              <strong>JOL 元认知校准</strong>
              <span>{{ calibrationPanel.totalChecks }} 次 · 假懂预警 {{ calibrationPanel.overconfPct }}% · ACE {{ calibrationPanel.aceText }} · Brier {{ calibrationPanel.brierText }}</span>
            </span>
            <template v-if="scaffoldingPanel.hasLearnerAdaptationData">
              <span class="obs-subagent-chip" data-testid="agent-obs-stall-recovery">
                <strong>卡壳恢复率</strong>
                <span>{{ scaffoldingPanel.stallRecoveryRatePct }}%</span>
              </span>
              <span class="obs-subagent-chip">
                <strong>分段降载</strong>
                <span>{{ scaffoldingPanel.loadReducedTurns }} 轮</span>
              </span>
              <span class="obs-subagent-chip">
                <strong>错因辨析</strong>
                <span>{{ scaffoldingPanel.misconceptionTargetedTurns }} 轮</span>
              </span>
              <span class="obs-subagent-chip">
                <strong>熟练快退</strong>
                <span>{{ scaffoldingPanel.expertiseFastFadeTurns }} 轮</span>
              </span>
            </template>
          </div>
          <div class="obs-transition-section" data-testid="agent-obs-transition-heatmap">
            <div class="obs-transition-head">
              <strong>P → M → A → F 元认知行为跃迁热力矩阵</strong>
              <div v-if="scaffoldingPanel.entryFromNone.length" class="obs-transition-entries">
                <span
                  v-for="entry in scaffoldingPanel.entryFromNone"
                  :key="entry.key"
                  class="obs-pruned-tag"
                >
                  {{ entry.label }}：{{ entry.count }}
                </span>
              </div>
            </div>
            <div v-if="scaffoldingPanel.hasTransitionData" class="obs-table-wrap" role="region" aria-label="元认知阶段跃迁热力矩阵" tabindex="0">
              <table class="obs-heatmap-table">
                <thead>
                  <tr>
                    <th scope="col">起始 \ 目标</th>
                    <th v-for="col in SCAFFOLD_MATRIX_STAGES" :key="col.key" scope="col">{{ col.label }}</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in scaffoldingPanel.matrixRows" :key="row.key">
                    <th scope="row">{{ row.label }}</th>
                    <td
                      v-for="cell in row.cells"
                      :key="cell.key"
                      :style="heatmapCellStyle(cell.count, scaffoldingPanel.maxCellCount)"
                      :class="{ 'is-nonzero': cell.count > 0, 'is-filtered': isFilterActive('stageTransition', cell.key) }"
                      :title="`${cell.key}：${cell.count} 次`"
                    >
                      <button
                        type="button"
                        class="obs-heatmap-cell-btn"
                        :aria-pressed="isFilterActive('stageTransition', cell.key)"
                        :aria-label="`筛选跃迁 ${cell.key}（${cell.count} 次）`"
                        :data-testid="`agent-obs-heat-btn-${cell.key}`"
                        @click="toggleTraceFilter({ type: 'stageTransition', value: cell.key, label: `元认知跃迁：${cell.key}` })"
                      >
                        {{ cell.count }}
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-else class="obs-empty-inline">暂未产生阶段跃迁边样本。</p>
          </div>

          <div
            v-if="scaffoldingPanel.hasEapdData"
            class="obs-eapd-section"
            data-testid="agent-obs-eapd-section"
          >
            <div class="obs-eapd-head">
              <strong>理解证据驱动 5 类教学动作分布（EAPD）</strong>
              <div class="obs-subagent-row">
                <span class="obs-subagent-chip">
                  <strong>平均收敛轮次</strong>
                  <span>{{ scaffoldingPanel.avgTurnsToConvergenceText }}</span>
                </span>
                <span class="obs-subagent-chip">
                  <strong>知识联系自主补齐率</strong>
                  <span>{{ scaffoldingPanel.selfBridgedRatePct }}%（{{ scaffoldingPanel.selfBridgedLoops }} 次）</span>
                </span>
                <span class="obs-subagent-chip">
                  <strong>两轮熔断 / 主动跳过</strong>
                  <span>熔断 {{ scaffoldingPanel.budgetBailoutLoops }} · 跳过 {{ scaffoldingPanel.userDirectSkipLoops }}</span>
                </span>
              </div>
            </div>
            <div class="obs-intent-bars">
              <div
                v-for="bar in scaffoldingPanel.moveBars"
                :key="bar.key"
                class="obs-intent-bar-row"
                :data-testid="`agent-obs-move-${bar.key}`"
              >
                <div class="obs-intent-bar-label">
                  <span>{{ bar.label }}</span>
                  <span class="obs-intent-bar-count">{{ bar.count }} 次 ({{ bar.pct }}%)</span>
                </div>
                <div class="obs-intent-track">
                  <span
                    class="obs-intent-fill"
                    :style="{ width: `${bar.count > 0 ? Math.max(4, bar.pct) : 0}%` }"
                  ></span>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section
          v-if="showPedagogySection && !scaffoldingPanel && calibrationPanel"
          class="obs-panel"
          aria-label="学习判断元认知校准统计"
        >
          <div class="obs-subagent-row">
            <span class="obs-subagent-chip" data-testid="agent-obs-calibration-stats">
              <strong>JOL 元认知校准</strong>
              <span>{{ calibrationPanel.totalChecks }} 次 · 假懂预警 {{ calibrationPanel.overconfPct }}% · ACE {{ calibrationPanel.aceText }} · Brier {{ calibrationPanel.brierText }}</span>
            </span>
          </div>
        </section>

        <section
          v-if="showPedagogySection && (pedagogicalRubricPanel || semanticCachePanel)"
          class="obs-panel"
          aria-label="教学法八维审计与语义缓存命中"
          data-testid="agent-obs-rubric-cache-card"
        >
          <header class="obs-panel-head">
            <h2>MRBench 教学法八维审计与 MeanCache 语义缓存</h2>
            <span v-if="semanticCachePanel" class="obs-feynman-badge">
              缓存命中 {{ semanticCachePanel.hits }} / {{ semanticCachePanel.total }}（{{ semanticCachePanel.hitRate }}%）
            </span>
          </header>
          <div v-if="pedagogicalRubricPanel" class="obs-rubric-summary-row">
            <span class="obs-subagent-chip">
              <strong>在线审计样本</strong>
              <span>{{ pedagogicalRubricPanel.auditedRuns }} 次</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>平均综合得分</strong>
              <span>{{ pedagogicalRubricPanel.avgScore }} 分</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>八维达标率</strong>
              <span>{{ pedagogicalRubricPanel.passRate }}%</span>
            </span>
          </div>
          <div v-if="pedagogicalRubricPanel" class="obs-intent-bars">
            <div v-for="dim in pedagogicalRubricPanel.dims" :key="dim.code" class="obs-intent-bar-row">
              <div class="obs-intent-bar-label">
                <span>{{ dim.label }}</span>
                <span class="obs-intent-bar-count">{{ dim.avgText }} / 2.00</span>
              </div>
              <div class="obs-intent-track">
                <span class="obs-intent-fill" :style="{ width: `${dim.pct}%` }"></span>
              </div>
            </div>
          </div>
        </section>

        <p
          v-if="obsSectionTab === 'pedagogy' && !faithfulnessPanel && !scaffoldingPanel && !calibrationPanel && !pedagogicalRubricPanel && !semanticCachePanel"
          class="obs-panel obs-empty-inline"
        >
          当前快照暂未记录符号忠实度核验与元认知支架样本。
        </p>

        <section
          v-if="showRoutingSection"
          class="obs-panel"
          aria-label="SubAgent 与工具性能明细"
          data-testid="agent-obs-tools-panel"
        >
          <header class="obs-panel-head">
            <h2>智能体委派与工具调用明细</h2>
            <span class="obs-feynman-badge">
              费曼多轮 {{ overview.summary.feynmanRuns }} 次 · 收敛 {{ overview.summary.feynmanConvergedCount }} 次
            </span>
          </header>

          <div v-if="overview.subAgents.length" class="obs-subagent-row">
            <span v-for="sub in overview.subAgents" :key="sub.agentName" class="obs-subagent-chip">
              <strong>{{ sub.displayLabel }}</strong>
              <span>{{ sub.invocations }} 次</span>
            </span>
          </div>

          <div v-if="overview.tools.length" class="obs-table-wrap" role="region" aria-label="工具性能统计" tabindex="0">
            <table class="obs-table">
              <thead>
                <tr>
                  <th scope="col">工具名称</th>
                  <th scope="col">调用次数</th>
                  <th scope="col">成功率</th>
                  <th scope="col">拦截 / 待确认</th>
                  <th scope="col">平均耗时</th>
                  <th scope="col">P95 耗时</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="tool in overview.tools" :key="tool.toolName">
                  <th scope="row">
                    <span class="obs-tool-label">{{ tool.displayLabel }}</span>
                    <code class="obs-tool-code">{{ tool.toolName }}</code>
                  </th>
                  <td>{{ tool.calls }}</td>
                  <td>{{ tool.successRate }}%</td>
                  <td>{{ tool.blockedCalls }} / {{ tool.askingCalls }}</td>
                  <td>{{ tool.avgDurationMs }} ms</td>
                  <td>{{ tool.p95DurationMs }} ms</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="obs-empty-inline">暂未产生工具调用明细。</p>
        </section>

        <section
          v-if="showRoutingSection"
          class="obs-panel"
          aria-label="HITL 写提案审批状态分布"
          data-testid="agent-obs-hitl-panel"
        >
          <header class="obs-panel-head">
            <h2>HITL 写操作人工审批分布</h2>
            <span class="obs-hitl-total">总提案 {{ overview.hitl.totalProposals }}</span>
          </header>

          <div v-if="overview.hitl.totalProposals > 0" class="obs-hitl-bar" role="img" :aria-label="hitlBarAriaLabel">
            <span
              v-for="seg in hitlSegments.filter(item => item.count > 0)"
              :key="seg.key"
              class="obs-hitl-segment"
              :class="seg.cls"
              :style="{ width: `${Math.max(4, seg.pct)}%` }"
              :title="`${seg.label}：${seg.count}（${seg.pct}%）`"
            ></span>
          </div>

          <div class="obs-hitl-legend">
            <div v-for="seg in hitlSegments" :key="seg.key" class="obs-hitl-legend-item">
              <span class="obs-dot" :class="seg.cls" aria-hidden="true"></span>
              <span class="obs-legend-label">{{ seg.label }}</span>
              <strong class="obs-legend-count">{{ seg.count }}</strong>
              <span class="obs-legend-pct">{{ seg.pct }}%</span>
            </div>
          </div>
        </section>

        <section
          v-if="showTracesSection"
          class="obs-panel"
          aria-label="最近脱敏执行追踪时间线"
          data-testid="agent-obs-traces-panel"
        >
          <header class="obs-panel-head">
            <h2>最近脱敏执行追踪时间线</h2>
            <span v-if="overview.recentTraces.length" class="obs-hitl-total">
              {{ activeTraceFilter ? `命中 ${filteredRecentTraces.length} / ${overview.recentTraces.length} 条` : `共 ${overview.recentTraces.length} 条` }}
            </span>
          </header>

          <div
            v-if="activeTraceFilter"
            class="obs-trace-filter-bar"
            role="status"
            data-testid="agent-obs-trace-filter-bar"
          >
            <span>当前筛选：<strong>{{ activeTraceFilter.label }}</strong>（命中 {{ filteredRecentTraces.length }} / {{ overview.recentTraces.length }} 条）</span>
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="agent-obs-clear-filter"
              @click="clearTraceFilter"
            >
              清除筛选
            </button>
          </div>

          <ContentSwapStage :swap-key="traceSwapKey" variant="rise">
            <ul v-if="filteredRecentTraces.length" class="obs-trace-list">
              <li
                v-for="(item, idx) in pagedRecentTraces"
                :key="`${item.traceId}-${idx}`"
                class="obs-trace-row"
                data-testid="agent-obs-trace-row"
              >
                <div class="obs-trace-main">
                  <div class="obs-trace-badges">
                    <span class="obs-status-badge" :class="statusClass(item.status)">{{ statusLabel(item.status) }}</span>
                    <span class="obs-activity-tag">{{ activityLabel(item.activityType) }}</span>
                    <span v-if="item.routedIntent" class="obs-intent-tag" data-testid="agent-obs-trace-intent">
                      {{ INTENT_LABELS[item.routedIntent] || item.routedIntent }}
                      <template v-if="item.routeSource"> · {{ ROUTE_SOURCE_LABELS[item.routeSource] || item.routeSource }}</template>
                    </span>
                    <span v-if="item.prunedToolCount && item.prunedToolCount > 0" class="obs-pruned-tag">
                      已裁剪 {{ item.prunedToolCount }} 工具
                    </span>
                    <span v-if="item.planStatus" class="obs-plan-tag">
                      多步规划·{{ PLAN_STATUS_LABELS[item.planStatus] || item.planStatus }}
                    </span>
                    <span v-if="item.stopReason" class="obs-pruned-tag" data-testid="agent-obs-trace-stop-reason">
                      {{ formatStopReasonLabel(item.stopReason) }}
                    </span>
                    <span v-if="item.socraticMode" class="obs-socratic-tag">苏格拉底引导</span>
                    <span v-if="item.hitlActionType" class="obs-hitl-tag">
                      {{ HITL_ACTION_LABELS[item.hitlActionType] || item.hitlActionType }}
                      <template v-if="item.hitlOutcome">· {{ HITL_OUTCOME_LABELS[item.hitlOutcome] || item.hitlOutcome }}</template>
                    </span>
                  </div>
                  <div class="obs-trace-meta">
                    <span>会话 {{ item.anonSessionTag }}</span>
                    <span v-if="item.runId">{{ item.runId }}</span>
                    <span v-if="item.delegatedAgents.length">委派 {{ item.delegatedAgents.join(' / ') }}</span>
                    <span>工具 {{ item.toolCount }} 步</span>
                    <span>{{ item.durationMs }} ms</span>
                    <span v-if="item.estimatedTokens > 0">{{ item.estimatedTokens }} tok</span>
                    <span>{{ formatTime(item.timestamp) }}</span>
                  </div>
                </div>
                <div v-if="item.traceId" class="obs-trace-id-box">
                  <code class="obs-trace-id">{{ item.traceId }}</code>
                  <button
                    type="button"
                    class="obs-copy-btn"
                    data-testid="agent-obs-copy-trace"
                    :aria-label="`复制链路标识 ${item.traceId}`"
                    @click="copyTraceId(item.traceId)"
                  >
                    <Check v-if="copiedTraceId === item.traceId" :size="13" aria-hidden="true" />
                    <Copy v-else :size="13" aria-hidden="true" />
                    <span>{{ copiedTraceId === item.traceId ? '已复制' : '复制' }}</span>
                  </button>
                </div>
              </li>
            </ul>
            <p v-else-if="activeTraceFilter" class="obs-empty-inline" data-testid="agent-obs-filtered-empty">
              当前筛选条件下暂无脱敏轨迹记录，可点击「清除筛选」查看全部。
            </p>
            <p v-else-if="!overview.recentTraces.length" class="obs-empty-inline">暂无最近追踪记录。</p>
          </ContentSwapStage>
          <nav
            v-if="totalTracePages > 1"
            class="obs-traces-pagination no-print"
            data-testid="agent-obs-traces-pagination"
            aria-label="脱敏执行追踪分页"
          >
            <button
              type="button"
              class="button button-outline button-small"
              :disabled="tracePage <= 1"
              data-testid="agent-obs-traces-prev"
              @click="tracePage = Math.max(1, tracePage - 1)"
            >
              <ChevronLeft :size="14" />上一页
            </button>
            <span class="obs-traces-page-status">
              第 {{ tracePage }} / {{ totalTracePages }} 页 · 共 {{ filteredRecentTraces.length }} 条追踪
            </span>
            <button
              type="button"
              class="button button-outline button-small"
              :disabled="tracePage >= totalTracePages"
              data-testid="agent-obs-traces-next"
              @click="tracePage = Math.min(totalTracePages, tracePage + 1)"
            >
              下一页<ChevronRight :size="14" />
            </button>
          </nav>
        </section>
          </div>
        </ContentSwapStage>
      </template>

      <section
        class="obs-panel obs-golden-panel"
        aria-label="离线黄金基准一键回归与实证导表"
        data-testid="agent-obs-golden-eval-panel"
      >
        <header class="obs-panel-head">
          <div class="obs-golden-title-wrap">
            <h2>
              <FlaskConical :size="16" aria-hidden="true" />
              <span>确定性内核离线黄金基准回归（0 Token · 论文实证导表）</span>
            </h2>
            <p class="obs-golden-desc">
              直驱意图路由、CRAG 门控、KG-FVA 反事实微扰、死循环护栏、EAPD 策略、跨图拓扑、概念图对齐、KG-Rubric、变式题与 .mmd 建模、代码诊所与渐隐反事实、黑盒 EP/BVA、SRS 歧义诊所与图谱 Parsons 拼装共 13 套 96 例基准用例。
            </p>
          </div>
          <div class="obs-golden-actions">
            <button
              type="button"
              class="button button-dark button-small"
              :disabled="goldenEvalRunning"
              data-testid="agent-obs-golden-run-btn"
              @click="executeGoldenEval"
            >
              <RefreshCw :size="14" aria-hidden="true" />
              <span>{{ goldenEvalRunning ? '回归评测中…' : '运行 96 例黄金回归' }}</span>
            </button>
            <button
              v-if="goldenEvalReport"
              type="button"
              class="button button-outline button-small"
              data-testid="agent-obs-golden-copy-latex"
              @click="copyGoldenEvalLatex"
            >
              <Copy :size="14" aria-hidden="true" />
              <span>复制 LaTeX 三线表</span>
            </button>
            <button
              v-if="goldenEvalReport"
              type="button"
              class="button button-outline button-small"
              data-testid="agent-obs-golden-export-md"
              @click="downloadGoldenEvalMd"
            >
              <Download :size="14" aria-hidden="true" />
              <span>下载 Markdown 报告</span>
            </button>
          </div>
        </header>

        <p v-if="goldenEvalError" class="inline-notice error-notice" role="alert">{{ goldenEvalError }}</p>
        <p v-if="goldenEvalNotice" class="inline-notice success" role="status" data-testid="agent-obs-golden-notice">{{ goldenEvalNotice }}</p>

        <template v-if="goldenEvalReport">
          <div class="obs-intent-summary-row">
            <span class="obs-subagent-chip">
              <strong>基准版本</strong>
              <span>{{ goldenEvalReport.benchmarkVersion }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>总体通过</strong>
              <span>{{ goldenEvalReport.passedCases }} / {{ goldenEvalReport.totalCases }} ({{ (goldenEvalReport.passRate * 100).toFixed(1) }}%)</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>宏平均 F1 (Macro-F1)</strong>
              <span>{{ goldenEvalReport.macroF1.toFixed(4) }}</span>
            </span>
            <span class="obs-subagent-chip">
              <strong>全量执行耗时</strong>
              <span>{{ goldenEvalReport.durationMs }} ms · 0 Token</span>
            </span>
          </div>

          <div class="obs-golden-table-wrap">
            <table class="obs-golden-table">
              <thead>
                <tr>
                  <th scope="col">评测模块套件</th>
                  <th scope="col">通过 / 总数</th>
                  <th scope="col">准确率</th>
                  <th scope="col">Precision</th>
                  <th scope="col">Recall</th>
                  <th scope="col">F1</th>
                  <th scope="col">耗时</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="suite in goldenEvalReport.suites" :key="suite.suiteKey">
                  <td>{{ suite.suiteLabel }}</td>
                  <td>{{ suite.passedCases }} / {{ suite.totalCases }}</td>
                  <td>{{ (suite.accuracy * 100).toFixed(1) }}%</td>
                  <td>{{ suite.precision.toFixed(4) }}</td>
                  <td>{{ suite.recall.toFixed(4) }}</td>
                  <td><strong>{{ suite.f1Score.toFixed(4) }}</strong></td>
                  <td>{{ suite.durationMs }} ms</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
        <p v-else class="obs-empty-inline">
          尚未执行离线黄金基准回归；点击右上角「运行 96 例黄金回归」即可零 Token 生成可复现的模块级消融与回归实证表。
        </p>
      </section>

      <section class="obs-panel" data-testid="obs-pedagogy-labs-card" aria-label="工程实训专题统计">
        <header class="obs-panel-head">
          <div>
            <h2>工程实训专题统计（EP/BVA · SRS · Parsons · 诊所等）</h2>
            <p>汇总去标识化实训调用次数、通过率、均分与图谱降级次数，随观测快照持久化。</p>
          </div>
        </header>
        <div v-if="overview?.pedagogyLabStats?.length" class="obs-golden-table-wrap">
          <table class="obs-golden-table">
            <thead>
              <tr>
                <th scope="col">实训专题</th>
                <th scope="col">调用次数</th>
                <th scope="col">通过率</th>
                <th scope="col">平均得分</th>
                <th scope="col">图谱降级</th>
                <th scope="col">平均耗时</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="lab in overview.pedagogyLabStats" :key="lab.labKey">
                <td>{{ lab.labLabel }}</td>
                <td>{{ lab.totalRuns }}</td>
                <td>{{ lab.passRate.toFixed(1) }}%</td>
                <td>{{ lab.avgScore.toFixed(1) }}</td>
                <td>{{ lab.degradedRuns }}</td>
                <td>{{ lab.avgDurationMs }} ms</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="obs-empty-inline">
          暂无工程实训提交记录。学生完成代码走查、概念图对齐、黑盒 EP/BVA 测试、SRS 歧义诊所或 Parsons 拼装后将在此自动聚合。
        </p>
      </section>

      <ObservabilitySimulacraPanel />

      <p class="obs-compliance-note" data-testid="agent-obs-compliance-note">
        <ShieldCheck :size="14" aria-hidden="true" />
        <span>{{ overview.complianceNotice }}</span>
      </p>
    </template>
  </div>
</template>

<style scoped>
.agent-obs-page {
  min-width: 0;
  font-variant-numeric: tabular-nums;
}

.obs-limit-select {
  min-height: 36px;
  padding: 6px 10px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
}

.obs-runtime-strip {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
}

.obs-runtime-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 11px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-default);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.obs-runtime-pill.is-ok {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.obs-runtime-pill.is-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
  border-color: var(--border-default);
}

.obs-runtime-pill.is-neutral {
  color: var(--text-muted);
  background: var(--surface);
}

.obs-runtime-meta {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  overflow-wrap: anywhere;
}

.obs-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.obs-kpi-card {
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.obs-kpi-label {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.obs-kpi-value {
  color: var(--text);
  font-size: var(--fs-display-lg);
  font-weight: 700;
  line-height: 1.25;
}

.obs-kpi-sub {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.4;
}

.obs-section-stage-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.obs-section-tabs {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  width: fit-content;
  max-width: 100%;
  padding: 3px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.obs-section-tab {
  min-height: 32px;
  padding: 4px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
}

.obs-section-tab:hover:not(.active) {
  color: var(--text);
}

.obs-section-tab.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.obs-traces-pagination {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 12px;
  padding-top: 6px;
}

.obs-traces-page-status {
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.obs-panel {
  display: grid;
  gap: 14px;
  min-width: 0;
  padding: 18px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.obs-panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}

.obs-panel-head h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 650;
}

.obs-panel-head p {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.obs-feynman-badge,
.obs-hitl-total {
  display: inline-flex;
  align-items: center;
  padding: 4px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.obs-subagent-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.obs-subagent-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
}

.obs-subagent-chip strong {
  color: var(--text);
  font-weight: 600;
}

.obs-subagent-chip span {
  color: var(--accent-strong);
  font-weight: 600;
}

.obs-table-wrap {
  min-width: 0;
  overflow-x: auto;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.obs-table {
  width: 100%;
  min-width: 560px;
  border-collapse: collapse;
  border-top: 1px solid var(--border-soft);
  text-align: right;
}

.obs-table :is(th, td) {
  padding: 10px 12px;
  border-bottom: 1px solid var(--border-soft);
  font-size: var(--fs-small);
}

.obs-table thead th {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  background: var(--surface-soft);
  white-space: nowrap;
}

.obs-table thead th:first-child,
.obs-table tbody th {
  text-align: left;
}

.obs-table tbody th {
  background: transparent;
  font-weight: 600;
  color: var(--text);
}

.obs-table tbody tr:last-child :is(th, td) {
  border-bottom: 0;
}

.obs-tool-label {
  display: block;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.obs-tool-code {
  display: inline-block;
  margin-top: 2px;
  color: var(--text-subtle);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}

.obs-hitl-bar {
  display: flex;
  height: 10px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  gap: 2px;
}

.obs-hitl-segment {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
}

.obs-hitl-segment.is-approved,
.obs-dot.is-approved {
  background: var(--accent);
}

.obs-hitl-segment.is-rejected,
.obs-dot.is-rejected {
  background: var(--border-strong);
}

.obs-hitl-segment.is-pending,
.obs-dot.is-pending {
  background: var(--warning);
}

.obs-hitl-segment.is-expired,
.obs-dot.is-expired {
  background: var(--text-subtle);
}

.obs-hitl-segment.is-failed,
.obs-dot.is-failed {
  background: var(--danger);
}

.obs-hitl-legend {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}

.obs-hitl-legend-item {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 8px 10px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
}

.obs-dot {
  width: 8px;
  height: 8px;
  flex-shrink: 0;
  border-radius: 50%;
}

.obs-legend-label {
  color: var(--text-muted);
  white-space: nowrap;
}

.obs-legend-count {
  margin-left: auto;
  color: var(--text);
  font-weight: 700;
}

.obs-legend-pct {
  color: var(--text-subtle);
}

.obs-trace-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}

.obs-trace-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  min-width: 0;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.obs-trace-main {
  display: grid;
  gap: 6px;
  min-width: 0;
  flex: 1 1 360px;
}

.obs-trace-badges {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.obs-status-badge,
.obs-activity-tag,
.obs-socratic-tag,
.obs-hitl-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.obs-status-badge.is-ok {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.obs-status-badge.is-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.obs-status-badge.is-err {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.obs-status-badge.is-muted {
  color: var(--text-muted);
  background: transparent;
  border: 1px solid var(--border-soft);
}

.obs-activity-tag {
  color: var(--text);
  background: transparent;
  border: 1px solid var(--border-default);
}

.obs-socratic-tag {
  color: var(--info-strong);
  background: var(--info-soft);
}

.obs-hitl-tag {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.obs-trace-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.obs-trace-id-box {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.obs-trace-id {
  padding: 3px 7px;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}

.obs-copy-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 3px 8px;
  white-space: nowrap;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), color var(--motion);
}

.obs-copy-btn:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
  background: var(--surface-tint);
}

.obs-empty-inline {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.obs-compliance-note {
  margin: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.obs-intent-summary-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.obs-intent-bars {
  display: grid;
  gap: 8px;
}

.obs-intent-bar-row {
  display: grid;
  gap: 4px;
}

.obs-intent-bar-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-caption);
  color: var(--text);
}

.obs-intent-bar-count {
  color: var(--text-muted);
}

.obs-intent-track {
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  overflow: hidden;
}

.obs-intent-fill {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--accent);
  transition: width var(--motion);
}

.obs-intent-tag,
.obs-pruned-tag,
.obs-plan-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.obs-intent-tag {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.obs-pruned-tag {
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.obs-plan-tag {
  color: var(--info-strong);
  background: var(--info-soft);
}

.obs-bulkhead-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.obs-bulkhead-card {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.obs-bulkhead-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.obs-bulkhead-name {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.obs-bulkhead-cap {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.obs-bulkhead-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.obs-stop-section {
  display: grid;
  gap: 8px;
}

.obs-stop-categories,
.obs-stop-reason-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.obs-stop-cat-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.obs-stop-cat-pill.is-converged {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.obs-stop-cat-pill.is-budget,
.obs-stop-cat-pill.is-interrupt {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.obs-stop-cat-pill.is-error {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.obs-transition-section {
  display: grid;
  gap: 8px;
}

.obs-transition-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 10px;
  font-size: var(--fs-small);
  color: var(--text);
}

.obs-transition-entries {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.obs-heatmap-table {
  width: 100%;
  min-width: 440px;
  border-collapse: collapse;
  border-top: 1px solid var(--border-soft);
  text-align: center;
  font-variant-numeric: tabular-nums;
}

.obs-heatmap-table :is(th, td) {
  padding: 8px 10px;
  border-top: 1px solid var(--border-soft);
  border-right: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
}

.obs-heatmap-table :is(th, td):last-child {
  border-right: 0;
}

.obs-heatmap-table thead th {
  background: var(--surface-soft);
  color: var(--text-muted);
  font-weight: 600;
  white-space: nowrap;
}

.obs-heatmap-table tbody th {
  text-align: left;
  background: var(--surface-soft);
  color: var(--text);
  font-weight: 600;
  white-space: nowrap;
}

.obs-heatmap-table td {
  color: var(--text-muted);
  font-weight: 500;
}

.obs-heatmap-table td.is-nonzero {
  color: var(--text);
  font-weight: 700;
}

.obs-eapd-section {
  display: grid;
  gap: 10px;
  min-width: 0;
  padding-top: 10px;
  border-top: 1px solid var(--border-soft);
}

.obs-eapd-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  font-size: var(--fs-small);
  color: var(--text);
}

@media (max-width: 1180px) {
  .obs-bulkhead-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 1180px) {
  .obs-kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .obs-hitl-legend {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 620px) {
  .obs-bulkhead-grid,
  .obs-kpi-grid,
  .obs-hitl-legend {
    grid-template-columns: 1fr;
  }
}

.obs-filter-trigger {
  width: 100%;
  padding: 4px 6px;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}

.obs-filter-trigger:hover,
.obs-filter-trigger.is-filtered {
  border-color: var(--border-focus);
  background: color-mix(in srgb, var(--accent-soft) 55%, transparent);
}

.obs-filter-chip {
  cursor: pointer;
  transition: border-color var(--motion), box-shadow var(--motion);
}

.obs-filter-chip:hover,
.obs-filter-chip.is-filtered {
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring-soft);
}

.obs-heatmap-table td.is-filtered {
  outline: 2px solid var(--border-focus);
  outline-offset: -2px;
}

.obs-heatmap-cell-btn {
  width: 100%;
  height: 100%;
  min-height: 28px;
  padding: 2px 6px;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  cursor: pointer;
}

.obs-trace-filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding: 8px 12px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--text);
  font-size: var(--fs-small);
}

.obs-golden-panel {
  display: grid;
  gap: 12px;
}

.obs-golden-title-wrap h2 {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.obs-golden-desc {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.obs-golden-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.obs-golden-table-wrap {
  width: 100%;
  overflow-x: auto;
}

.obs-golden-table {
  width: 100%;
  border-collapse: collapse;
  border-top: 1px solid var(--border-soft);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.obs-golden-table th,
.obs-golden-table td {
  padding: 8px 10px;
  text-align: left;
  border-bottom: 1px solid var(--border-soft);
  white-space: nowrap;
}

.obs-golden-table th {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  background: var(--surface-soft);
}

.obs-rubric-summary-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}
</style>
