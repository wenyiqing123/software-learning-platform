<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Check, CheckCircle2, ChevronDown, Clock3, Copy, Database, Info, Lightbulb, Network, Play, RotateCcw, Send, ShieldAlert, ShieldCheck, Sparkles, Square, Volume2, VolumeX } from '@lucide/vue'
import MarkdownContent from './MarkdownContent.vue'
import TutorAgentTracePanel from './TutorAgentTracePanel.vue'
import TutorExecutionPlanCard from './TutorExecutionPlanCard.vue'
import TutorHitlProposalCard from './TutorHitlProposalCard.vue'
import TutorJolCalibrationCard from './TutorJolCalibrationCard.vue'
import TutorCounterfactualChip from './TutorCounterfactualChip.vue'
import { learningApi } from '../api/client'
import type {
  AgentCheckpointSummary,
  FaithfulnessAuditView,
  FeynmanEvaluateResponse,
  HitlProposalItem,
  StudentUnresolvedQuestion,
  UnresolvedTriageResult,
} from '../api/types'
import { formatStopReasonLabel } from '../domain/agentRuntime'
import {
  buildCitationAlignment,
  formatQualifierKindLabel,
  formatTripleProvenanceSource,
  formatTripleProvenanceSubject,
  type NormalizedCitationTriple,
} from '../domain/citationAlignment'
import { stripLegacyModePrefix, type TutorAnswerResult } from '../domain/tutorChat'

const props = withDefaults(defineProps<{
  item: TutorAnswerResult
  canRegenerate?: boolean
  hintDisabled?: boolean
  isSpeaking?: boolean
  isSyncing?: boolean
  syncedText?: string
  autoSpeak?: boolean
  speechFallbackNotice?: string
  escalation?: StudentUnresolvedQuestion | null
  triageResult?: UnresolvedTriageResult | null
  escalationBusy?: boolean
  escalationError?: string
  hitlProposalOverrides?: Record<string, HitlProposalItem>
  hitlBusyIds?: Record<string, boolean>
  hitlErrorById?: Record<string, string>
  checkpoints?: AgentCheckpointSummary[]
  checkpointsLoading?: boolean
  checkpointsError?: string
  resumeBusy?: boolean
  resumeDisabled?: boolean
  resumeError?: string
  interactionBusy?: boolean
}>(), {
  canRegenerate: false,
  hintDisabled: false,
  isSpeaking: false,
  isSyncing: false,
  syncedText: '',
  autoSpeak: true,
  speechFallbackNotice: '',
  escalation: null,
  triageResult: null,
  escalationBusy: false,
  escalationError: '',
  hitlProposalOverrides: () => ({}),
  hitlBusyIds: () => ({}),
  hitlErrorById: () => ({}),
  checkpoints: () => [],
  checkpointsLoading: false,
  checkpointsError: '',
  resumeBusy: false,
  resumeDisabled: false,
  resumeError: '',
  interactionBusy: false,
})

const emit = defineEmits<{
  copy: [value: string]
  regenerate: []
  hint: []
  speak: [value: string]
  'toggle-sound': []
  'open-graph': [entity?: string]
  'inspect-citation': [payload: { index: number; triple: NormalizedCitationTriple; allTriples: NormalizedCitationTriple[]; entity?: string }]
  'open-teacher-qa': [questionId?: number]
  'retry-escalate': []
  'manual-escalate': []
  'mark-escalation-read': [questionId: number]
  'approve-hitl': [payload: { proposalId: string; overrides?: Record<string, unknown> }]
  'reject-hitl': [payload: { proposalId: string; reason?: string }]
  'open-hitl-target': [path: string]
  'rerun-intent': [intentHint: string]
  'revise-by-evidence': [audit: FaithfulnessAuditView]
  'load-checkpoints': [runId: string]
  'resume-run': [payload: { runId: string; fromStepIndex?: number; extraInstruction?: string }]
  'bailout-explain': []
  'prefill-reply': [text: string]
  'probe-missing-link': []
}>()

const copied = ref(false)
const evidenceOpen = ref(false)
const highlightedIndex = ref<number | null>(null)
const resumeInstruction = ref('')
const pmsInput = ref('')
const pmsBusy = ref(false)
const pmsError = ref('')
const pmsResult = ref<FeynmanEvaluateResponse | null>(null)
const jolMasked = ref(false)
const tripleElements = new Map<number, HTMLElement>()

let copyResetTimer: ReturnType<typeof setTimeout> | null = null
let highlightResetTimer: ReturnType<typeof setTimeout> | null = null

const cleanedAnswer = computed(() => stripLegacyModePrefix(props.item.answer || props.item.content || ''))
const isActiveReading = computed(() => Boolean(props.isSpeaking || props.isSyncing))
const displayedAnswer = computed(() => (props.isSyncing ? props.syncedText : cleanedAnswer.value))
const citationReport = computed(() => buildCitationAlignment(cleanedAnswer.value, props.item.triples))
const primaryEntity = computed(() => {
  const fromEntities = props.item.entities?.find(e => e.canonicalName)?.canonicalName
  if (fromEntities) return fromEntities
  return citationReport.value.triples.find(t => t.subject)?.subject || props.item.triples?.find(t => t.subject)?.subject
})
const resolvedHitlProposals = computed<HitlProposalItem[]>(() => {
  const raw = props.item.hitlProposals || []
  if (!raw.length) return []
  return raw.map(item => props.hitlProposalOverrides?.[item.proposalId] || item)
})
const resolvedCheckpoints = computed<AgentCheckpointSummary[]>(() => {
  if (props.checkpoints?.length) return props.checkpoints
  return props.item.checkpoints || []
})
const latestResumeStepIndex = computed(() => {
  const maxInList = resolvedCheckpoints.value.reduce(
    (max, item) => (typeof item.stepIndex === 'number' && item.stepIndex > max ? item.stepIndex : max),
    0,
  )
  const fromCount = typeof props.item.checkpointCount === 'number' && props.item.checkpointCount > 0
    ? props.item.checkpointCount
    : 0
  return Math.max(maxInList, fromCount, 1)
})
const canResumeRun = computed(() => Boolean(!props.item.error && props.item.resumable && props.item.runId))
const resumeReasonText = computed(() =>
  formatStopReasonLabel(props.item.stopReason) || '当前执行已在步级快照处安全暂停',
)
const activeScaffold = computed(() => {
  const s = props.item.metacognitiveScaffold
  if (!s || !s.stage || s.stage === 'NONE') return null
  return s
})
const scaffoldAdaptationLabel = computed(() => {
  switch ((activeScaffold.value?.adaptationMode || '').toUpperCase()) {
    case 'LOAD_REDUCED_CHUNKED':
      return '分段降载'
    case 'MISCONCEPTION_TARGETED':
      return '错因辨析'
    case 'EXPERTISE_FAST_FADE':
      return '熟练快退'
    default:
      return ''
  }
})
const showMixedInitiativeBar = computed(() => Boolean(
  !props.item.error
  && activeScaffold.value?.canBailoutToExplain
  && cleanedAnswer.value,
))
const probeBudgetText = computed(() => {
  const cur = activeScaffold.value?.probeTurnCount
  const max = activeScaffold.value?.maxProbeTurns
  if (typeof cur === 'number' && typeof max === 'number' && max > 0) {
    return `${Math.min(cur, max)}/${max}`
  }
  return ''
})
const quickReplyList = computed(() =>
  (activeScaffold.value?.quickReplyChips || [])
    .map(s => String(s || '').trim())
    .filter(Boolean)
    .slice(0, 3),
)
const isSelfBridgedTurn = computed(() => Boolean(!props.item.error && activeScaffold.value?.selfBridgedThisTurn))
const canProbeMissingLink = computed(() => Boolean(
  !props.item.error
  && props.canRegenerate
  && !activeScaffold.value?.canBailoutToExplain
  && (props.item.triples?.length || 0) >= 2,
))
const activeFaithfulness = computed<FaithfulnessAuditView | null>(() => {
  const audit = props.item.faithfulnessAudit
  if (props.item.error || !audit || !props.item.triples?.length || audit.totalClaims <= 0) {
    return null
  }
  return audit
})
const activeFaithfulnessPatch = computed(() => {
  const patch = props.item.faithfulnessPatch
  if (props.item.error || !patch || !props.item.triples?.length) {
    return null
  }
  if (!patch.summary && !patch.suggestedRevision && !patch.correctedClaims?.length) {
    return null
  }
  return patch
})
const faithfulnessToneClass = computed(() => {
  const risk = (activeFaithfulness.value?.riskLevel || '').toUpperCase()
  if (risk === 'VERIFIED') return 'is-verified'
  if (risk === 'CONTRADICTION_ALERT') return 'is-alert'
  return 'is-caution'
})
const faithfulnessRiskLabel = computed(() => {
  const risk = (activeFaithfulness.value?.riskLevel || '').toUpperCase()
  if (risk === 'VERIFIED') return '图谱核验通过'
  if (risk === 'CONTRADICTION_ALERT') return '存在证据冲突'
  return '部分待核查'
})
const canReviseByEvidence = computed(() => Boolean(
  props.canRegenerate
  && activeFaithfulness.value
  && (activeFaithfulness.value.unsupportedClaims > 0 || activeFaithfulness.value.contradictedClaims > 0),
))
function formatAuditPct(value?: number | null): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  return `${(value * 100).toFixed(1)}%`
}
function claimStatusLabel(status?: string): string {
  switch ((status || '').toUpperCase()) {
    case 'SUPPORTED':
      return '已支撑'
    case 'PARTIAL':
      return '部分支撑'
    case 'CONTRADICTED':
      return '存在矛盾'
    default:
      return '证据不足'
  }
}
function claimStatusClass(status?: string): string {
  switch ((status || '').toUpperCase()) {
    case 'SUPPORTED':
      return 'is-supported'
    case 'PARTIAL':
      return 'is-partial'
    case 'CONTRADICTED':
      return 'is-contradicted'
    default:
      return 'is-unsupported'
  }
}
function issueFlagLabel(flag?: string): string {
  switch ((flag || '').toUpperCase()) {
    case 'DIRECTION_INVERSION':
      return '方向反转'
    case 'NEGATION_CONFLICT':
      return '否定冲突'
    case 'QUALIFIER_OMITTED':
      return '限定词遗漏'
    case 'UNSUPPORTED_NUMBER':
      return '数值越界'
    case 'CITATION_MISMATCH':
      return '引用错位'
    default:
      return flag || ''
  }
}
const showPmsReflection = computed(() => Boolean(
  !props.item.error
  && cleanedAnswer.value
  && (props.item.metacognitiveScaffold?.stage === 'FADED'
    || ((props.item.triples?.length || 0) >= 3 && Boolean(primaryEntity.value))),
))
const showJolCalibration = computed(() => Boolean(
  !props.item.error
  && !props.isSyncing
  && cleanedAnswer.value
  && !activeScaffold.value?.canBailoutToExplain
  && (props.item.triples?.length || 0) >= 2,
))

watch(
  () => [props.item, showJolCalibration.value],
  ([, canShow]) => {
    if (!canShow && jolMasked.value) {
      jolMasked.value = false
    }
  },
)

async function submitPmsReflection() {
  const text = pmsInput.value.trim()
  if (!text || pmsBusy.value) return
  if (typeof learningApi?.evaluateFeynmanExplanation !== 'function') {
    pmsError.value = '当前环境暂未启用费曼微反思评估。'
    return
  }
  pmsBusy.value = true
  pmsError.value = ''
  try {
    const focus = primaryEntity.value || '课程概念'
    const res = await learningApi.evaluateFeynmanExplanation({
      knowledgePoint: focus,
      studentExplanation: text,
    })
    pmsResult.value = res
    if (typeof learningApi?.recordFeynmanDiagnosis === 'function' && primaryEntity.value) {
      await learningApi.recordFeynmanDiagnosis({
        knowledgePointName: primaryEntity.value,
        coveredCount: res.coveredPoints?.length ?? 0,
        missingCount: res.missingTriples?.length ?? 0,
        misconceptionCount: res.misconceptions?.length ?? 0,
      }).catch(() => {})
    }
    window.dispatchEvent(new Event('learning:changed'))
  } catch {
    pmsError.value = '微反思评估暂不可用，请稍后重试。'
  } finally {
    pmsBusy.value = false
  }
}

function triggerResumeFromBar() {
  if (!canResumeRun.value || !props.item.runId || props.resumeBusy || props.resumeDisabled) return
  const extra = resumeInstruction.value.trim()
  emit('resume-run', {
    runId: props.item.runId,
    fromStepIndex: resolvedCheckpoints.value.length ? latestResumeStepIndex.value : undefined,
    ...(extra ? { extraInstruction: extra } : {}),
  })
}

function setTripleRef(index: number, el: unknown) {
  if (el instanceof HTMLElement) {
    tripleElements.set(index, el)
  } else {
    tripleElements.delete(index)
  }
}

function onEvidenceToggle(event: Event) {
  const target = event.target as HTMLDetailsElement | null
  if (target) evidenceOpen.value = target.open
}

async function focusEvidenceCitation(citationIndex: number) {
  if (!citationReport.value.triples.length) return
  evidenceOpen.value = true
  highlightedIndex.value = citationIndex
  const matched = citationReport.value.triples.find(t => t.index === citationIndex)
  if (matched) {
    emit('inspect-citation', {
      index: citationIndex,
      triple: matched,
      allTriples: citationReport.value.triples,
      entity: matched.subject || primaryEntity.value,
    })
  }
  await nextTick()
  const el = tripleElements.get(citationIndex)
  el?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' })
  if (highlightResetTimer) clearTimeout(highlightResetTimer)
  highlightResetTimer = setTimeout(() => {
    highlightedIndex.value = null
  }, 2400)
}

function handleCopy() {
  if (!cleanedAnswer.value) return
  emit('copy', cleanedAnswer.value)
  copied.value = true
  if (copyResetTimer) clearTimeout(copyResetTimer)
  copyResetTimer = setTimeout(() => {
    copied.value = false
  }, 1800)
}

onBeforeUnmount(() => {
  if (copyResetTimer) clearTimeout(copyResetTimer)
  if (highlightResetTimer) clearTimeout(highlightResetTimer)
})
</script>

<template>
  <article
    class="tutor-answer-card"
    :class="{ 'answer-result-failed': item.error, 'is-reading-active': isActiveReading }"
    :data-speaking-active="isActiveReading ? 'true' : undefined"
  >
    <div v-if="isActiveReading && !item.error" class="tutor-reading-banner" role="status">
      <span class="tutor-reading-label">
        <span class="tutor-reading-wave" aria-hidden="true"><i></i><i></i><i></i></span>
        <span>{{ isSyncing && !displayedAnswer ? '正在同步语音准备讲解…' : (speechFallbackNotice || '正在同步朗读此回答') }}</span>
      </span>
      <button
        type="button"
        class="tutor-reading-sound-btn"
        :class="{ 'is-muted': !autoSpeak && !isSpeaking }"
        data-testid="tutor-reading-sound-toggle"
        :title="autoSpeak || isSpeaking ? '关闭声音并立即显示全文' : '开启声音'"
        @click="emit('toggle-sound')"
      >
        <VolumeX v-if="autoSpeak || isSpeaking" :size="13" aria-hidden="true" />
        <Volume2 v-else :size="13" aria-hidden="true" />
        <span>{{ autoSpeak || isSpeaking ? '关闭声音' : '开启声音' }}</span>
      </button>
    </div>

    <TutorAgentTracePanel
      v-if="(item.agentTrace?.length || item.intentRoute || item.finalLoopState || item.stopReason || item.loopTransitions?.length || resolvedCheckpoints.length) && !item.error"
      :steps="item.agentTrace || []"
      :socratic-mode="Boolean(item.socraticMode)"
      :intent-route="item.intentRoute || null"
      :scaffold="activeScaffold"
      :can-rerun-intent="canRegenerate"
      :run-id="item.runId || null"
      :final-loop-state="item.finalLoopState || null"
      :stop-reason="item.stopReason || null"
      :loop-transitions="item.loopTransitions || []"
      :checkpoints="resolvedCheckpoints"
      :checkpoint-count="item.checkpointCount ?? null"
      :checkpoints-loading="checkpointsLoading"
      :checkpoints-error="checkpointsError"
      :resumable="Boolean(item.resumable)"
      @rerun-intent="emit('rerun-intent', $event)"
      @load-checkpoints="emit('load-checkpoints', $event)"
      @resume-from-step="emit('resume-run', { runId: $event.runId, fromStepIndex: $event.fromStepIndex, extraInstruction: resumeInstruction.trim() || undefined })"
    />
    <div
      v-else-if="item.socraticMode && !item.error"
      class="tutor-socratic-pill"
      data-testid="tutor-answer-socratic-pill"
    >
      <Sparkles :size="13" aria-hidden="true" />
      <span>苏格拉底引导</span>
    </div>

    <div
      v-if="item.semanticCacheHit && !item.error"
      class="tutor-cache-pill"
      data-testid="tutor-semantic-cache-badge"
    >
      <Sparkles :size="12" aria-hidden="true" />
      <span>快取直出</span>
    </div>

    <div
      v-if="activeScaffold && !item.error"
      class="tutor-scaffold-badge"
      data-testid="tutor-scaffold-badge"
    >
      <Sparkles :size="13" aria-hidden="true" />
      <strong>元认知支架 · {{ activeScaffold.stageLabel }}</strong>
      <span v-if="activeScaffold.automationBiasGuarded" class="tutor-scaffold-guard-pill">
        防直接给答案引导
      </span>
      <span
        v-if="scaffoldAdaptationLabel"
        class="tutor-scaffold-adaptation-pill"
        data-testid="tutor-scaffold-adaptation-pill"
      >
        {{ scaffoldAdaptationLabel }}
      </span>
      <span
        v-if="isSelfBridgedTurn"
        class="tutor-self-bridged-pill"
        data-testid="tutor-self-bridged-badge"
      >
        <CheckCircle2 :size="12" aria-hidden="true" />
        <span>已自主补齐核心联系</span>
      </span>
      <span v-if="activeScaffold.summary" class="tutor-scaffold-summary">{{ activeScaffold.summary }}</span>
      <span
        v-if="activeScaffold.learnerSignalBasis"
        class="tutor-scaffold-basis"
        data-testid="tutor-scaffold-signal-basis"
      >
        依据：{{ activeScaffold.learnerSignalBasis }}
      </span>
    </div>

    <TutorExecutionPlanCard
      v-if="item.executionPlan && !item.error"
      :plan="item.executionPlan"
    />

    <!-- 知识图谱证据收纳为低调“引用来源胶囊”（默认折叠，点击正文 [k] 时联动展开高亮） -->
    <details
      v-if="item.triples?.length"
      class="evidence-block"
      :open="evidenceOpen"
      @toggle="onEvidenceToggle"
    >
      <summary class="evidence-capsule-summary">
        <Database :size="14" class="evidence-capsule-icon" />
        <span class="evidence-capsule-label">已参考 {{ item.triples.length }} 条课程图谱证据</span>
        <span v-if="citationReport.totalTripleCount" class="evidence-coverage-pill" data-testid="evidence-coverage-pill">
          {{ citationReport.coverageText }}
        </span>
        <ChevronDown :size="14" class="evidence-chevron" />
      </summary>
      <div class="evidence-panel">
        <div v-if="item.entities?.length || primaryEntity" class="evidence-panel-top">
          <div v-if="item.entities?.length" class="entity-tags">
            <button
              v-for="entity in item.entities"
              :key="entity.canonicalName"
              type="button"
              class="entity-tag-btn"
              @click="emit('open-graph', entity.canonicalName)"
            >
              {{ entity.canonicalName }}
            </button>
          </div>
          <button
            v-if="primaryEntity"
            type="button"
            class="evidence-graph-jump"
            @click="emit('open-graph', primaryEntity)"
          >
            <Network :size="13" />
            <span>在图谱中查看</span>
          </button>
        </div>
        <div class="evidence-triple-list">
          <div
            v-for="triple in citationReport.triples"
            :key="`${triple.index}-${triple.subject}-${triple.predicate}-${triple.object}`"
            :ref="el => setTripleRef(triple.index, el)"
            class="evidence-triple"
            :class="{ 'is-highlighted': highlightedIndex === triple.index }"
            :data-testid="`evidence-triple-${triple.index}`"
          >
            <span class="evidence-index-badge">[{{ triple.index }}]</span>
            <button
              type="button"
              class="triple-subject-link"
              :title="`在图谱中查看「${triple.subject}」`"
              @click="emit('open-graph', triple.subject)"
            >
              {{ triple.subject }}
            </button>
            <i class="triple-predicate">— {{ triple.predicate }} —</i>
            <span class="triple-object">{{ triple.object }}</span>
            <div
              v-if="formatTripleProvenanceSubject(triple.provenance) || formatTripleProvenanceSource(triple.provenance) || triple.provenance?.evidenceQuote || triple.provenance?.qualifiers?.length"
              class="evidence-triple-provenance"
              data-testid="evidence-triple-provenance"
            >
              <span v-if="formatTripleProvenanceSubject(triple.provenance)" class="evidence-triple-subject-badge" data-testid="evidence-triple-subject">
                {{ formatTripleProvenanceSubject(triple.provenance) }}
              </span>
              <span v-if="formatTripleProvenanceSource(triple.provenance)" class="evidence-triple-source">
                课件溯源 · {{ formatTripleProvenanceSource(triple.provenance) }}
              </span>
              <span
                v-for="(q, qIdx) in triple.provenance?.qualifiers || []"
                :key="`${q.kind}-${qIdx}`"
                class="evidence-triple-qualifier"
              >
                [{{ formatQualifierKindLabel(q.kind) }}] {{ q.text }}
              </span>
              <span v-if="triple.provenance?.evidenceQuote" class="evidence-triple-quote">
                “{{ triple.provenance.evidenceQuote }}”
              </span>
            </div>
          </div>
        </div>
      </div>
    </details>

    <!-- 失败或正常 Markdown 回答排版（带确定性内联引用标注与音文同步渲染） -->
    <p v-if="item.error" class="tutor-answer-error" role="alert">{{ item.error }}</p>
    <div v-else class="tutor-answer-prose" :class="{ 'is-jol-masked': jolMasked }">
      <MarkdownContent
        v-if="displayedAnswer"
        :content="displayedAnswer"
        :citations="citationReport.triples"
        @select-citation="focusEvidenceCitation"
        @open-graph="entity => emit('open-graph', entity)"
      />
      <span v-if="isSyncing" class="streaming-cursor" aria-hidden="true"></span>
    </div>

    <!-- EAPD 混合主动教学控制条：单关系追问阶段支持快捷思路填充与一键跳过追问看完整解释 -->
    <div
      v-if="showMixedInitiativeBar"
      class="tutor-mixed-initiative-bar"
      data-testid="tutor-mixed-initiative-bar"
    >
      <div class="tutor-mi-head">
        <span class="tutor-mi-move">
          <Lightbulb :size="13" aria-hidden="true" />
          <span>{{ activeScaffold?.pedagogicalMoveLabel || '启发式追问引导' }}</span>
        </span>
        <span v-if="probeBudgetText" class="tutor-mi-budget" data-testid="tutor-probe-budget">
          追问轮次 {{ probeBudgetText }}
        </span>
        <span v-if="activeScaffold?.targetLinkHint" class="tutor-mi-hint">
          聚焦：{{ activeScaffold.targetLinkHint }}
        </span>
      </div>
      <div class="tutor-mi-actions">
        <div v-if="quickReplyList.length" class="tutor-mi-chips">
          <button
            v-for="(chip, cIdx) in quickReplyList"
            :key="`mi-chip-${cIdx}`"
            type="button"
            class="tutor-mi-chip-btn"
            data-testid="tutor-quick-reply-chip"
            :disabled="interactionBusy"
            @click="emit('prefill-reply', chip)"
          >
            {{ chip }}
          </button>
        </div>
        <button
          type="button"
          class="tutor-mi-bailout-btn"
          data-testid="tutor-bailout-explain-btn"
          :disabled="interactionBusy"
          @click="emit('bailout-explain')"
        >
          <span>跳过追问，直接看完整解释</span>
        </button>
      </div>
    </div>

    <!-- 回复正文后零闪烁渲染 KG-FVA 符号证据忠实度（规则代理）审计卡（V19 零三元组自动隐藏） -->
    <details
      v-if="activeFaithfulness"
      class="tutor-faithfulness-card"
      :class="faithfulnessToneClass"
      data-testid="tutor-faithfulness-card"
    >
      <summary class="tutor-faithfulness-summary">
        <span class="tutor-faithfulness-risk">
          <ShieldCheck v-if="faithfulnessToneClass === 'is-verified'" :size="13" aria-hidden="true" />
          <ShieldAlert v-else :size="13" aria-hidden="true" />
          <span>{{ faithfulnessRiskLabel }}</span>
        </span>
        <span class="tutor-faithfulness-proxy-label">符号证据忠实度（规则代理）</span>
        <span class="tutor-faithfulness-metric">支持度 {{ formatAuditPct(activeFaithfulness.symbolicEntailment) }}</span>
        <span class="tutor-faithfulness-metric">净忠实度 {{ formatAuditPct(activeFaithfulness.netFidelity) }}</span>
        <span class="tutor-faithfulness-metric">三元组覆盖 {{ formatAuditPct(activeFaithfulness.tripleCoverage) }}</span>
        <span
          v-if="activeFaithfulness.qualifierPreservation != null"
          class="tutor-faithfulness-metric"
        >
          限定词保留 {{ formatAuditPct(activeFaithfulness.qualifierPreservation) }}
        </span>
        <span class="tutor-faithfulness-count">共 {{ activeFaithfulness.totalClaims }} 条声明</span>
        <ChevronDown :size="13" class="tutor-faithfulness-chevron" aria-hidden="true" />
      </summary>
      <div class="tutor-faithfulness-body">
        <ul
          v-if="activeFaithfulness.warningSummaries?.length"
          class="tutor-faithfulness-warnings"
          data-testid="tutor-faithfulness-warnings"
        >
          <li v-for="(warn, wIdx) in activeFaithfulness.warningSummaries" :key="`fw-${wIdx}`">
            {{ warn }}
          </li>
        </ul>
        <ul
          v-if="activeFaithfulness.claimVerdicts?.length"
          class="tutor-faithfulness-claims"
          data-testid="tutor-faithfulness-claims"
        >
          <li
            v-for="verdict in activeFaithfulness.claimVerdicts"
            :key="`claim-${verdict.claimIndex}`"
            class="tutor-faithfulness-claim-item"
          >
            <div class="tutor-faithfulness-claim-head">
              <span class="tutor-claim-status" :class="claimStatusClass(verdict.status)">
                {{ claimStatusLabel(verdict.status) }}
              </span>
              <span
                v-for="(flag, fIdx) in verdict.issueFlags || []"
                :key="`${verdict.claimIndex}-${flag}-${fIdx}`"
                class="tutor-claim-flag"
              >
                {{ issueFlagLabel(flag) }}
              </span>
              <button
                v-if="verdict.matchedTripleIndex != null"
                type="button"
                class="tutor-claim-cite-btn"
                :title="`定位到证据 [${verdict.matchedTripleIndex}]`"
                @click="focusEvidenceCitation(verdict.matchedTripleIndex)"
              >
                证据 [{{ verdict.matchedTripleIndex }}]
              </button>
            </div>
            <p class="tutor-claim-text">{{ verdict.claimText }}</p>
            <p v-if="verdict.reason" class="tutor-claim-reason">{{ verdict.reason }}</p>
          </li>
        </ul>
        <div
          v-if="activeFaithfulnessPatch"
          class="tutor-faithfulness-patch-card"
          data-testid="tutor-faithfulness-patch-card"
        >
          <div class="tutor-faithfulness-patch-head">
            <strong>图谱证据自动核校建议</strong>
            <span class="tutor-faithfulness-patch-badge" :class="activeFaithfulnessPatch.modelAssisted ? 'is-model' : 'is-rule'">
              {{ activeFaithfulnessPatch.modelAssisted ? '模型核校建议' : '规则核校提示' }}
            </span>
          </div>
          <p v-if="activeFaithfulnessPatch.summary" class="tutor-faithfulness-patch-summary">
            {{ activeFaithfulnessPatch.summary }}
          </p>
          <p
            v-if="activeFaithfulnessPatch.suggestedRevision"
            class="tutor-faithfulness-patch-revision"
            data-testid="tutor-faithfulness-patch-revision"
          >
            {{ activeFaithfulnessPatch.suggestedRevision }}
          </p>
          <ul v-if="activeFaithfulnessPatch.correctedClaims?.length" class="tutor-faithfulness-patch-list">
            <li v-for="(line, pIdx) in activeFaithfulnessPatch.correctedClaims" :key="`fp-${pIdx}`">
              {{ line }}
            </li>
          </ul>
          <div v-if="activeFaithfulnessPatch.citedIndices?.length" class="tutor-faithfulness-patch-cites">
            <button
              v-for="citeIdx in activeFaithfulnessPatch.citedIndices"
              :key="`fp-cite-${citeIdx}`"
              type="button"
              class="tutor-claim-cite-btn"
              @click="focusEvidenceCitation(citeIdx)"
            >
              定位证据 [{{ citeIdx }}]
            </button>
          </div>
        </div>
        <div v-if="canReviseByEvidence" class="tutor-faithfulness-actions">
          <button
            type="button"
            class="tutor-faithfulness-revise-btn"
            data-testid="tutor-faithfulness-revise-btn"
            @click="emit('revise-by-evidence', activeFaithfulness)"
          >
            <RotateCcw :size="13" aria-hidden="true" />
            <span>按图谱证据修订</span>
          </button>
        </div>
      </div>
    </details>

    <details
      v-if="!item.error && item.fullTextEvidence?.length"
      class="evidence-block tutor-fulltext-evidence"
      data-testid="tutor-fulltext-evidence"
    >
      <summary class="evidence-capsule-summary">
        <Database :size="14" class="evidence-capsule-icon" />
        <span class="evidence-capsule-label">已参考 {{ item.fullTextEvidence.length }} 条讲义/笔记全文佐证</span>
        <ChevronDown :size="14" class="evidence-chevron" />
      </summary>
      <div class="evidence-panel tutor-fulltext-list">
        <div
          v-for="(hit, hIdx) in item.fullTextEvidence"
          :key="`ft-${hIdx}-${hit.title}`"
          class="tutor-fulltext-item"
        >
          <div class="tutor-fulltext-head">
            <span class="tutor-fulltext-type">{{ hit.docTypeLabel || hit.docType }}</span>
            <strong class="tutor-fulltext-title">{{ hit.title }}</strong>
          </div>
          <p v-if="hit.snippet" class="tutor-fulltext-snippet">{{ hit.snippet }}</p>
        </div>
      </div>
    </details>

    <details
      v-if="!item.error && item.pedagogicalRubric"
      class="tutor-rubric-card"
      data-testid="tutor-pedagogical-rubric"
    >
      <summary class="tutor-rubric-summary">
        <ShieldCheck v-if="item.pedagogicalRubric.passed" :size="13" aria-hidden="true" />
        <Info v-else :size="13" aria-hidden="true" />
        <span>教学法八维评估 {{ item.pedagogicalRubric.overallScore }} 分</span>
        <span class="tutor-rubric-hint">{{ item.pedagogicalRubric.passed ? '已达标' : '可加强' }}</span>
        <ChevronDown :size="13" class="tutor-rubric-chevron" aria-hidden="true" />
      </summary>
      <div class="tutor-rubric-body">
        <p v-if="item.pedagogicalRubric.coachingHint" class="tutor-rubric-note">{{ item.pedagogicalRubric.coachingHint }}</p>
        <div class="tutor-rubric-grid">
          <div
            v-for="dim in item.pedagogicalRubric.dimensions"
            :key="dim.code"
            class="tutor-rubric-dim"
          >
            <div class="tutor-rubric-dim-head">
              <span>{{ dim.label }}</span>
              <span>{{ dim.score }}/{{ dim.maxScore }}</span>
            </div>
            <div class="tutor-rubric-bar">
              <span
                class="tutor-rubric-bar-fill"
                :style="{ width: `${dim.maxScore > 0 ? Math.round((dim.score / dim.maxScore) * 100) : 0}%` }"
              ></span>
            </div>
          </div>
        </div>
      </div>
    </details>

    <div v-if="!item.error && resolvedHitlProposals.length" class="tutor-hitl-stack" data-testid="tutor-hitl-stack">
      <TutorHitlProposalCard
        v-for="proposal in resolvedHitlProposals"
        :key="proposal.proposalId"
        :proposal="proposal"
        :busy="Boolean(hitlBusyIds?.[proposal.proposalId])"
        :error-message="hitlErrorById?.[proposal.proposalId] || ''"
        @approve="emit('approve-hitl', $event)"
        @reject="emit('reject-hitl', $event)"
        @open-target="emit('open-hitl-target', $event)"
      />
    </div>

    <div v-if="canResumeRun" class="tutor-resume-bar" data-testid="tutor-resume-bar">
      <div class="tutor-resume-head">
        <span class="tutor-resume-badge">
          <Clock3 :size="13" aria-hidden="true" />
          <span>{{ resumeReasonText }}</span>
        </span>
        <span class="tutor-resume-step-tag">已保留至第 {{ latestResumeStepIndex }} 步快照</span>
      </div>
      <div class="tutor-resume-controls">
        <input
          v-model="resumeInstruction"
          type="text"
          class="tutor-resume-input"
          data-testid="tutor-resume-input"
          maxlength="500"
          :disabled="resumeBusy || resumeDisabled"
          placeholder="可选：补充续跑要求（如“补充复杂度对比”）…"
          aria-label="断点续跑补充说明"
          @keydown.enter.prevent="triggerResumeFromBar"
        />
        <button
          type="button"
          class="tutor-resume-btn"
          data-testid="tutor-resume-btn"
          :disabled="resumeBusy || resumeDisabled"
          @click="triggerResumeFromBar"
        >
          <Play :size="13" aria-hidden="true" />
          <span>{{ resumeBusy ? '正在续跑…' : `从第 ${latestResumeStepIndex} 步继续执行` }}</span>
        </button>
      </div>
      <p v-if="resumeError" class="tutor-resume-error" role="alert" data-testid="tutor-resume-error">
        {{ resumeError }}
      </p>
    </div>

    <!-- 0 三元组未覆盖问题：优先复用教师既往答疑 / 寒暄拦截 / 自动转交状态 -->
    <div
      v-if="!item.error && (escalationBusy || escalationError || escalation || triageResult)"
      class="tutor-escalation-box"
      data-testid="tutor-escalation-box"
    >
      <div v-if="escalationBusy" class="tutor-escalation-pending" role="status">
        <Clock3 :size="14" aria-hidden="true" />
        <span>当前问题暂无图谱匹配证据，正在检索教师答疑知识库并准备转交...</span>
      </div>
      <div v-else-if="escalationError" class="tutor-escalation-failed" role="alert">
        <div>
          <strong>未能自动转交任课教师</strong>
          <small>{{ escalationError }}</small>
        </div>
        <button
          type="button"
          class="button button-outline button-small"
          data-testid="tutor-retry-escalate"
          @click="emit('retry-escalate')"
        >
          <Send :size="13" aria-hidden="true" />
          <span>一键重新提交给教师</span>
        </button>
      </div>
      <div v-else-if="escalation?.status === 'RESOLVED'" class="tutor-escalation-resolved" data-testid="tutor-escalation-resolved">
        <div class="tutor-escalation-head">
          <span class="tutor-escalation-badge is-resolved">
            <CheckCircle2 :size="13" aria-hidden="true" />
            <span>教师已解答 · {{ escalation.teacherName || escalation.repliedByName || '任课教师' }}</span>
          </span>
          <div class="tutor-escalation-head-actions">
            <button
              v-if="!escalation.studentRead"
              type="button"
              class="tutor-escalation-link"
              data-testid="tutor-mark-escalation-read"
              @click="emit('mark-escalation-read', escalation.id)"
            >
              标记已读
            </button>
            <button
              type="button"
              class="tutor-escalation-link"
              data-testid="tutor-open-teacher-qa"
              @click="emit('open-teacher-qa', escalation.id)"
            >
              在教师答疑中查看
            </button>
          </div>
        </div>
        <div class="tutor-escalation-reply-prose">
          <MarkdownContent :content="escalation.teacherReply || ''" />
        </div>
      </div>
      <div v-else-if="escalation" class="tutor-escalation-pending" data-testid="tutor-escalation-queued">
        <Clock3 :size="14" aria-hidden="true" />
        <span>已自动转交任课教师解答，教师回复后将实时推送给你。</span>
        <button
          type="button"
          class="tutor-escalation-link"
          data-testid="tutor-open-teacher-qa"
          @click="emit('open-teacher-qa', escalation.id)"
        >
          查看教师答疑队列
        </button>
      </div>
      <div
        v-else-if="triageResult?.outcome === 'MATCHED_RESOLVED' && triageResult.matchedAnswer"
        class="tutor-escalation-resolved"
        data-testid="tutor-escalation-matched"
      >
        <div class="tutor-escalation-head">
          <span class="tutor-escalation-badge is-resolved">
            <CheckCircle2 :size="13" aria-hidden="true" />
            <span>来自教师答疑知识库 · {{ triageResult.matchedAnswer.teacherName || '任课教师' }}</span>
          </span>
          <div class="tutor-escalation-head-actions">
            <button
              type="button"
              class="tutor-escalation-link"
              data-testid="tutor-matched-open-graph"
              @click="emit('open-graph', triageResult.matchedAnswer.knowledgePointHint || primaryEntity)"
            >
              在图谱中检索
            </button>
            <button
              type="button"
              class="tutor-escalation-link"
              data-testid="tutor-manual-escalate"
              @click="emit('manual-escalate')"
            >
              仍有疑问，转交教师
            </button>
          </div>
        </div>
        <small class="tutor-escalation-match-source">
          匹配往期提问：{{ triageResult.matchedAnswer.matchedQuestionText }}
        </small>
        <div class="tutor-escalation-reply-prose">
          <MarkdownContent :content="triageResult.matchedAnswer.teacherReply" />
        </div>
      </div>
      <div
        v-else-if="triageResult?.outcome === 'SKIPPED_CHITCHAT'"
        class="tutor-escalation-skipped"
        data-testid="tutor-escalation-skipped"
      >
        <Info :size="14" aria-hidden="true" />
        <span>{{ triageResult.notice }}</span>
        <div class="tutor-escalation-head-actions">
          <button
            type="button"
            class="tutor-escalation-link"
            @click="emit('open-graph', primaryEntity)"
          >
            前往知识图谱
          </button>
          <button
            type="button"
            class="tutor-escalation-link"
            data-testid="tutor-manual-escalate"
            @click="emit('manual-escalate')"
          >
            仍要提交给教师
          </button>
        </div>
      </div>
    </div>

    <!-- JOL 学习判断与 10 秒脱辅微测校准条（仅实质解释完成且 >= 2 条可辨析三元组时渲染） -->
    <TutorJolCalibrationCard
      v-if="showJolCalibration"
      :knowledge-point="primaryEntity || '课程核心概念'"
      :session-id="item.runId || ''"
      :triples="item.triples || []"
      :seed="`${primaryEntity || ''}|${cleanedAnswer.length}`"
      :disabled="interactionBusy"
      @mask-change="jolMasked = $event"
    />

    <!-- 反事实边界追问抗盲从微挑战（回复完成且 >= 2 条图谱三元组时渲染） -->
    <TutorCounterfactualChip
      v-if="!item.error && cleanedAnswer && (item.triples?.length || 0) >= 2"
      :triples="(item.triples || []).map(t => ({ subject: String(t.subject || ''), predicate: String(t.predicate || ''), object: String(t.object || '') }))"
      :disabled="interactionBusy"
    />

    <!-- 课后 PMS 一句话微费曼图式巩固折叠卡 -->
    <details
      v-if="showPmsReflection"
      class="pms-reflection-box"
      data-testid="pms-micro-reflection-card"
    >
      <summary class="pms-reflection-summary">
        <Sparkles :size="13" aria-hidden="true" />
        <span>课后图式巩固 · 一句话费曼微反思</span>
      </summary>
      <div class="pms-reflection-body">
        <p class="pms-reflection-hint">
          用自己的话概括「{{ primaryEntity || '当前核心概念' }}」的关键机制或边界条件，提交后可写入主观掌握诊断。
        </p>
        <div class="pms-reflection-form">
          <textarea
            v-model="pmsInput"
            class="pms-reflection-input"
            data-testid="pms-reflection-input"
            rows="2"
            maxlength="400"
            :disabled="pmsBusy"
            placeholder="例如：加工负责把输入数据变换为输出数据，通常用动宾短语命名……"
            aria-label="一句话费曼微反思"
          ></textarea>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="pms-reflection-submit"
            :disabled="pmsBusy || !pmsInput.trim()"
            @click="submitPmsReflection"
          >
            {{ pmsBusy ? '评估中…' : '提交微费曼复述' }}
          </button>
        </div>
        <p v-if="pmsError" class="pms-reflection-error" role="alert">{{ pmsError }}</p>
        <div v-if="pmsResult" class="pms-reflection-result" data-testid="pms-reflection-result">
          <span>覆盖 {{ pmsResult.coveredPoints?.length ?? 0 }} 项 · 遗漏 {{ pmsResult.missingTriples?.length ?? 0 }} 项 · 误区 {{ pmsResult.misconceptions?.length ?? 0 }} 处</span>
          <p v-if="pmsResult.followUpQuestion">追问：{{ pmsResult.followUpQuestion }}</p>
        </div>
      </div>
    </details>

    <!-- 回复底部轻量操作条（仅生成完成且无错时展示） -->
    <div v-if="!item.error && cleanedAnswer" class="tutor-answer-actions">
      <button
        type="button"
        class="tutor-action-btn"
        :title="copied ? '已复制全文' : '复制全文'"
        @click="handleCopy"
      >
        <Check v-if="copied" :size="14" />
        <Copy v-else :size="14" />
        <span>{{ copied ? '已复制' : '复制' }}</span>
      </button>
      <button
        v-if="canRegenerate"
        type="button"
        class="tutor-action-btn"
        title="重新生成回答"
        data-testid="tutor-regenerate"
        @click="emit('regenerate')"
      >
        <RotateCcw :size="14" />
        <span>重新生成</span>
      </button>
      <button
        type="button"
        class="tutor-action-btn"
        title="获取分步引导提示"
        :disabled="hintDisabled"
        @click="emit('hint')"
      >
        <Lightbulb :size="14" />
        <span>分步提示</span>
      </button>
      <button
        v-if="canProbeMissingLink"
        type="button"
        class="tutor-action-btn"
        data-testid="tutor-probe-link-btn"
        :disabled="interactionBusy"
        title="围绕当前图谱证据发起单点知识联系追问"
        @click="emit('probe-missing-link')"
      >
        <Sparkles :size="14" />
        <span>考考关键联系</span>
      </button>
      <button
        v-if="primaryEntity"
        type="button"
        class="tutor-action-btn"
        title="前往知识图谱查看结构关系"
        @click="emit('open-graph', primaryEntity)"
      >
        <Network :size="14" />
        <span>前往图谱</span>
      </button>
      <button
        type="button"
        class="tutor-action-btn"
        :class="{ 'is-speaking': isSpeaking }"
        :title="isSpeaking ? '停止朗读当前回答' : '朗读当前回答'"
        data-testid="tutor-speak"
        @click="emit('speak', cleanedAnswer)"
      >
        <Square v-if="isSpeaking" :size="13" />
        <Volume2 v-else :size="14" />
        <span>{{ isSpeaking ? '停止朗读' : '朗读' }}</span>
      </button>
    </div>
  </article>
</template>

<style scoped>
.tutor-answer-card {
  min-width: 0;
  display: grid;
  gap: 12px;
}

.answer-result-failed {
  padding-left: 12px;
  border-left: 3px solid var(--danger);
}

.tutor-answer-prose.is-jol-masked {
  opacity: 0.14;
  user-select: none;
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .tutor-answer-prose.is-jol-masked {
    opacity: 0.32;
    filter: blur(6px);
    transition: filter 180ms ease, opacity 180ms ease;
  }
}

.tutor-socratic-pill {
  justify-self: start;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 26px;
  padding: 2px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 20%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.evidence-block {
  min-width: 0;
  border-radius: var(--radius-sm);
}

.evidence-capsule-summary {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-height: 30px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  list-style: none;
  transition: background-color var(--motion), border-color var(--motion), color var(--motion);
}

.evidence-capsule-summary::-webkit-details-marker {
  display: none;
}

.evidence-capsule-summary:hover {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.evidence-capsule-icon {
  color: var(--accent);
  flex-shrink: 0;
}

.evidence-capsule-label {
  line-height: 1.4;
}

.evidence-coverage-pill {
  padding: 2px 8px;
  color: var(--accent-strong);
  background: color-mix(in srgb, var(--accent-soft) 75%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--accent) 18%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.evidence-chevron {
  color: var(--text-subtle);
  flex-shrink: 0;
  transition: transform var(--motion);
}

.evidence-block[open] .evidence-chevron {
  transform: rotate(180deg);
}

.evidence-panel {
  min-width: 0;
  margin-top: 8px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  display: grid;
  gap: 8px;
  overflow-wrap: anywhere;
}

.evidence-panel-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.entity-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.entity-tag-btn {
  min-height: 24px;
  padding: 2px 8px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid transparent;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.entity-tag-btn:hover {
  border-color: var(--border-focus);
}

.evidence-graph-jump {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 26px;
  padding: 2px 8px;
  color: var(--accent);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.evidence-graph-jump:hover {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.evidence-triple-list {
  display: grid;
  gap: 2px;
}

.evidence-triple {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto minmax(0, 1fr);
  gap: 6px 12px;
  align-items: baseline;
  padding: 7px 8px;
  border-top: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
  line-height: 1.5;
  overflow-wrap: anywhere;
  transition: background-color var(--motion), box-shadow var(--motion);
}

.evidence-triple:first-child {
  border-top: 0;
}

.evidence-triple.is-highlighted {
  background: var(--accent-soft);
  box-shadow: inset 3px 0 0 var(--accent);
}

.evidence-index-badge {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.triple-subject-link {
  padding: 0;
  color: var(--text);
  background: transparent;
  border: 0;
  text-align: left;
  font-size: inherit;
  font-weight: 600;
  cursor: pointer;
  overflow-wrap: anywhere;
}

.triple-subject-link:hover {
  color: var(--accent-strong);
  text-decoration: underline;
}

.triple-predicate {
  color: var(--accent-strong);
  font-style: normal;
  font-size: var(--fs-caption);
  text-align: center;
}

.triple-object {
  color: var(--text-muted);
}

.evidence-triple-provenance {
  grid-column: 1 / -1;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  padding: 4px 8px;
  background: var(--surface-soft);
  border-left: 2px solid var(--accent);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.evidence-triple-subject-badge {
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.evidence-triple-source {
  color: var(--accent-strong);
  font-weight: 600;
}

.evidence-triple-qualifier {
  padding: 1px 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.evidence-triple-quote {
  color: var(--text-muted);
  flex-basis: 100%;
}

.tutor-answer-error {
  min-width: 0;
  margin: 0;
  padding: 12px;
  color: var(--danger);
  background: var(--danger-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.tutor-answer-prose {
  min-width: 0;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-hitl-stack {
  min-width: 0;
  display: grid;
  gap: 10px;
}

.tutor-resume-bar {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  background: var(--warning-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.tutor-resume-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 10px;
  font-size: var(--fs-caption);
}

.tutor-resume-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--warning-strong);
  font-weight: 600;
}

.tutor-resume-step-tag {
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}

.tutor-resume-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.tutor-resume-input {
  flex: 1 1 200px;
  min-width: 0;
  min-height: 32px;
  padding: 5px 10px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
}

.tutor-resume-input:focus {
  outline: none;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring-soft);
}

.tutor-resume-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 4px 12px;
  white-space: nowrap;
  flex-shrink: 0;
  color: var(--on-accent);
  background: var(--accent);
  border: 1px solid transparent;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion);
}

.tutor-resume-btn:hover:not(:disabled) {
  background: var(--accent-strong);
}

.tutor-resume-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.tutor-resume-error {
  margin: 0;
  color: var(--danger-strong);
  font-size: var(--fs-caption);
}

.tutor-answer-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  opacity: 0.78;
  transition: opacity var(--motion);
}

.tutor-answer-card:hover .tutor-answer-actions,
.tutor-answer-card:focus-within .tutor-answer-actions {
  opacity: 1;
}

.tutor-action-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 3px 9px;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 500;
  cursor: pointer;
}

.tutor-action-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--surface-tint);
}

.tutor-action-btn.is-speaking {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutor-escalation-box {
  min-width: 0;
}

.tutor-escalation-pending,
.tutor-escalation-failed,
.tutor-escalation-resolved,
.tutor-escalation-skipped {
  min-width: 0;
  padding: 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.tutor-escalation-skipped {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
}

.tutor-escalation-match-source {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.tutor-escalation-pending {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--warning-strong);
  background: var(--warning-soft);
  border: 1px solid var(--border-soft);
}

.tutor-escalation-failed {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: var(--danger-strong);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
}

.tutor-escalation-failed strong {
  display: block;
  font-size: var(--fs-small);
}

.tutor-escalation-failed small {
  display: block;
  color: var(--text-muted);
}

.tutor-escalation-resolved {
  display: grid;
  gap: 8px;
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
}

.tutor-escalation-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.tutor-escalation-badge.is-resolved {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--accent-strong);
  font-weight: 700;
}

.tutor-escalation-head-actions {
  display: inline-flex;
  align-items: center;
  gap: 12px;
}

.tutor-escalation-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  text-decoration: underline;
}

.tutor-escalation-reply-prose {
  min-width: 0;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-reading-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 6px 12px;
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--border-focus) 36%, transparent);
  border-radius: var(--radius-sm);
}

.tutor-reading-label {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-reading-wave {
  display: inline-flex;
  align-items: flex-end;
  gap: 2px;
  height: 12px;
}

.tutor-reading-wave i {
  display: block;
  width: 2.5px;
  height: 100%;
  border-radius: 2px;
  background: var(--accent);
  animation: tutor-card-wave 0.9s ease-in-out infinite;
}

.tutor-reading-wave i:nth-child(2) {
  animation-delay: 0.18s;
}

.tutor-reading-wave i:nth-child(3) {
  animation-delay: 0.36s;
}

@keyframes tutor-card-wave {
  0%, 100% { transform: scaleY(0.35); }
  50% { transform: scaleY(1); }
}

.tutor-reading-sound-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 26px;
  padding: 3px 10px;
  color: var(--accent-strong);
  background: var(--surface);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.tutor-reading-sound-btn:hover {
  background: var(--surface-soft);
}

.tutor-reading-sound-btn.is-muted {
  color: var(--text-muted);
  border-color: var(--border-default);
}

.streaming-cursor {
  display: inline-block;
  width: 7px;
  height: 15px;
  margin-left: 3px;
  vertical-align: text-bottom;
  background: var(--accent);
  border-radius: 2px;
  animation: tutor-card-blink 0.9s steps(2, start) infinite;
}

@keyframes tutor-card-blink {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.15; }
}

@media (prefers-reduced-motion: reduce) {
  .tutor-reading-wave i,
  .streaming-cursor {
    animation: none;
  }
}

@media (max-width: 620px) {
  .evidence-panel,
  .tutor-escalation-pending,
  .tutor-escalation-failed,
  .tutor-escalation-resolved,
  .tutor-escalation-skipped {
    padding: var(--card-padding);
  }

  .evidence-triple {
    grid-template-columns: auto minmax(0, 1fr);
    gap: 2px 8px;
  }

  .triple-predicate,
  .triple-object {
    grid-column: 2;
    text-align: left;
  }
}

.tutor-scaffold-badge {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  padding: 6px 12px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  line-height: 1.4;
}

.tutor-scaffold-guard-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-scaffold-summary {
  color: var(--text-muted);
}

.pms-reflection-box {
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  overflow: hidden;
}

.pms-reflection-summary {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  padding: 9px 12px;
  font-size: var(--fs-caption);
  font-weight: 650;
  color: var(--accent-strong);
  cursor: pointer;
  list-style: none;
}

.pms-reflection-summary::-webkit-details-marker {
  display: none;
}

.pms-reflection-body {
  display: grid;
  gap: 8px;
  padding: 10px 12px 12px;
  border-top: 1px solid var(--border-soft);
}

.pms-reflection-hint {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.pms-reflection-form {
  display: grid;
  gap: 8px;
  justify-items: start;
}

.pms-reflection-input {
  width: 100%;
  min-height: 54px;
  padding: 8px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
  resize: vertical;
}

.pms-reflection-error {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--danger);
}

.pms-reflection-result {
  display: grid;
  gap: 4px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
  color: var(--text);
}

.pms-reflection-result p {
  margin: 0;
  color: var(--text-muted);
}

.tutor-scaffold-adaptation-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 26%, transparent);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-scaffold-basis {
  flex-basis: 100%;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.tutor-faithfulness-card {
  min-width: 0;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  overflow: hidden;
  font-variant-numeric: tabular-nums;
}

.tutor-faithfulness-card.is-verified {
  border-color: color-mix(in srgb, var(--accent) 26%, transparent);
}

.tutor-faithfulness-card.is-caution {
  border-color: color-mix(in srgb, var(--warning) 35%, transparent);
}

.tutor-faithfulness-card.is-alert {
  border-color: color-mix(in srgb, var(--danger) 40%, transparent);
}

.tutor-faithfulness-summary {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  padding: 8px 12px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
  cursor: pointer;
  list-style: none;
}

.tutor-faithfulness-summary::-webkit-details-marker {
  display: none;
}

.tutor-faithfulness-risk {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-weight: 600;
}

.tutor-faithfulness-card.is-verified .tutor-faithfulness-risk {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutor-faithfulness-card.is-caution .tutor-faithfulness-risk {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.tutor-faithfulness-card.is-alert .tutor-faithfulness-risk {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.tutor-faithfulness-proxy-label {
  color: var(--text);
  font-weight: 600;
}

.tutor-faithfulness-metric {
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text);
  font-size: var(--fs-caption);
}

.tutor-faithfulness-count {
  margin-left: auto;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.tutor-faithfulness-chevron {
  color: var(--text-subtle);
  flex-shrink: 0;
  transition: transform var(--motion);
}

.tutor-faithfulness-card[open] .tutor-faithfulness-chevron {
  transform: rotate(180deg);
}

.tutor-faithfulness-body {
  display: grid;
  gap: 8px;
  padding: 10px 12px 12px;
  border-top: 1px solid var(--border-soft);
}

.tutor-faithfulness-warnings {
  margin: 0;
  padding: 8px 10px 8px 24px;
  border-radius: var(--radius-xs);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.tutor-faithfulness-claims {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
}

.tutor-faithfulness-claim-item {
  display: grid;
  gap: 4px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.tutor-faithfulness-claim-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-claim-status {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-weight: 600;
  font-size: var(--fs-caption);
}

.tutor-claim-status.is-supported {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutor-claim-status.is-partial {
  color: var(--info-strong);
  background: var(--info-soft);
}

.tutor-claim-status.is-unsupported {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.tutor-claim-status.is-contradicted {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.tutor-claim-flag {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-claim-cite-btn {
  margin-left: auto;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.tutor-claim-cite-btn:hover {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.tutor-claim-text {
  margin: 0;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-claim-reason {
  margin: 0;
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.tutor-faithfulness-actions {
  display: flex;
  justify-content: flex-end;
}

.tutor-faithfulness-revise-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  border: 1px solid var(--border-focus);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion);
}

.tutor-faithfulness-revise-btn:hover {
  background: var(--accent-soft);
}

.tutor-faithfulness-patch-card {
  display: grid;
  gap: 6px;
  padding: 10px 12px;
  border-radius: var(--radius-xs);
  background: var(--surface-tint);
  border: 1px solid var(--border-soft);
}

.tutor-faithfulness-patch-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-caption);
  color: var(--text);
}

.tutor-faithfulness-patch-badge {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-faithfulness-patch-badge.is-model {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutor-faithfulness-patch-badge.is-rule {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.tutor-faithfulness-patch-summary,
.tutor-faithfulness-patch-revision {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.55;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-faithfulness-patch-revision {
  padding: 6px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  border-left: 2px solid var(--accent);
}

.tutor-faithfulness-patch-list {
  margin: 0;
  padding-left: 16px;
  display: grid;
  gap: 3px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.tutor-faithfulness-patch-cites {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-self-bridged-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  color: var(--accent-strong);
  background: color-mix(in srgb, var(--accent-soft) 85%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--accent) 28%, transparent);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-mixed-initiative-bar {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.tutor-mi-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.tutor-mi-move {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--accent-strong);
  font-weight: 600;
}

.tutor-mi-budget {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.tutor-mi-hint {
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.tutor-mi-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.tutor-mi-chips {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}

.tutor-mi-chip-btn {
  min-height: 28px;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  border: 1px solid var(--border-default);
  color: var(--text);
  font-size: var(--fs-caption);
  line-height: 1.4;
  text-align: left;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), color var(--motion);
}

.tutor-mi-chip-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.tutor-mi-bailout-btn {
  margin-left: auto;
  min-height: 28px;
  padding: 4px 11px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  border: 1px solid var(--border-focus);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion);
}

.tutor-mi-bailout-btn:hover:not(:disabled) {
  background: var(--accent-soft);
}

.tutor-mi-chip-btn:disabled,
.tutor-mi-bailout-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.tutor-cache-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  width: fit-content;
}

.tutor-fulltext-evidence {
  margin-top: 8px;
}

.tutor-fulltext-list {
  display: grid;
  gap: 8px;
}

.tutor-fulltext-item {
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.tutor-fulltext-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.tutor-fulltext-type {
  font-size: var(--fs-caption);
  color: var(--accent-strong);
  background: var(--accent-soft);
  padding: 1px 7px;
  border-radius: var(--radius-pill);
}

.tutor-fulltext-title {
  font-size: var(--fs-small);
  color: var(--text);
}

.tutor-fulltext-snippet {
  margin: 4px 0 0;
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--text-muted);
}

.tutor-rubric-card {
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
  background: var(--surface-soft);
  overflow: hidden;
}

.tutor-rubric-summary {
  list-style: none;
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 7px 11px;
  font-size: var(--fs-caption);
  color: var(--text);
  cursor: pointer;
}

.tutor-rubric-summary::-webkit-details-marker {
  display: none;
}

.tutor-rubric-hint {
  margin-left: auto;
  color: var(--text-muted);
}

.tutor-rubric-chevron {
  color: var(--text-muted);
  transition: transform var(--motion);
}

.tutor-rubric-card[open] .tutor-rubric-chevron {
  transform: rotate(180deg);
}

.tutor-rubric-body {
  padding: 8px 11px 11px;
  border-top: 1px solid var(--border-soft);
  display: grid;
  gap: 8px;
}

.tutor-rubric-note {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.tutor-rubric-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 8px;
}

.tutor-rubric-dim {
  display: grid;
  gap: 4px;
}

.tutor-rubric-dim-head {
  display: flex;
  justify-content: space-between;
  font-size: var(--fs-caption);
  color: var(--text);
}

.tutor-rubric-bar {
  height: 5px;
  border-radius: var(--radius-pill);
  background: var(--border-soft);
  overflow: hidden;
}

.tutor-rubric-bar-fill {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--accent);
}
</style>
