<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ArrowDown, ArrowRight, BookOpen, CircleAlert, Copy, Database, FileText, GraduationCap, Image as ImageIcon, Lightbulb, Network, RefreshCw, Sparkles, Volume2, VolumeX } from '@lucide/vue'
import MarkdownContent from './MarkdownContent.vue'
import TutorAnswerCard from './TutorAnswerCard.vue'
import TutorAgentTracePanel from './TutorAgentTracePanel.vue'
import TutorExecutionPlanCard from './TutorExecutionPlanCard.vue'
import HintEvidenceTable from './HintEvidenceTable.vue'
import TutorStepHintCard from './TutorStepHintCard.vue'
import RealProgressBar from './RealProgressBar.vue'
import ContentSkeleton from './ContentSkeleton.vue'
import type { ProgressStepMilestone } from '../composables/useObservableProgress'
import type {
  AgentCheckpointSummary,
  AgentLoopTransitionEvent,
  FaithfulnessAuditView,
  HitlProposalItem,
  MetacognitiveScaffoldView,
  StudentUnresolvedQuestion,
  TutorAgentTraceStep,
  TutorExecutionPlan,
  TutorHintResult,
  TutorIntentRoute,
  UnresolvedTriageResult,
} from '../api/types'
import type { NormalizedCitationTriple } from '../domain/citationAlignment'
import { expandedHintLevelsInTurn, stripLegacyModePrefix, type TutorAnswerResult, type TutorChatMessage, type TutorQuickPrompt } from '../domain/tutorChat'
import TutorHitlProposalCard from './TutorHitlProposalCard.vue'

const DEFAULT_PROMPTS: TutorQuickPrompt[] = [
  { tag: '软件测试', title: '黑盒与白盒测试', prompt: '黑盒测试与白盒测试的核心区别与适用场景是什么？' },
  { tag: '数据库', title: '事务 ACID 与隔离级别', prompt: 'MySQL 数据库事务的 ACID 特性与常见隔离级别是如何设计的？' },
  { tag: '图解网络', title: 'TCP 三次握手流程', prompt: '请结合课程知识，用 Mermaid 时序图展示 TCP 连接三次握手的交互过程。' },
  { tag: '后端架构', title: 'Spring Boot 自动装配', prompt: 'Spring Boot 自动装配的核心注解与启动加载流程是什么？' },
]

const props = withDefaults(defineProps<{
  messages: TutorChatMessage[]
  streamingAnswer: string
  streamingEvidence: { triples?: unknown[] } | null
  streamingStage?: 'idle' | 'connecting' | 'orchestrating' | 'routing' | 'knowledge' | 'planning' | 'generating' | 'streaming' | 'done'
  streamingHintText?: string
  streamingHintLevel?: number | null
  streamingHintStage?: 'idle' | 'retrieving' | 'generating'
  streamingHintEvidenceCount?: number
  syncTextWithAudio?: boolean
  streamingAgentTrace?: TutorAgentTraceStep[]
  streamingIntentRoute?: TutorIntentRoute | null
  streamingExecutionPlan?: TutorExecutionPlan | null
  streamingSocraticMode?: boolean
  streamingScaffold?: MetacognitiveScaffoldView | null
  requireL3SelfCheckGate?: boolean
  unlockedL3HintKeys?: string[]
  expandedL3AnalysisKeys?: string[]
  streamingHitlProposals?: HitlProposalItem[]
  streamingRunId?: string
  streamingLoopState?: string | null
  streamingStopReason?: string | null
  streamingLoopTransitions?: AgentLoopTransitionEvent[]
  streamingCheckpoints?: AgentCheckpointSummary[]
  streamingSteerNotice?: string
  checkpointsByRunId?: Record<string, AgentCheckpointSummary[]>
  checkpointsLoadingByRunId?: Record<string, boolean>
  checkpointsErrorByRunId?: Record<string, string>
  resumingRunId?: string
  resumeErrorByRunId?: Record<string, string>
  hitlProposalOverrides?: Record<string, HitlProposalItem>
  hitlBusyIds?: Record<string, boolean>
  hitlErrorById?: Record<string, string>
  loading: boolean
  loadingHistory?: boolean
  error: string
  retryQuestion?: string
  canRetry?: boolean
  retryMode?: string
  quickPrompts?: TutorQuickPrompt[]
  hintLoading?: boolean
  unresolvedByKey?: Record<string, StudentUnresolvedQuestion>
  triageByKey?: Record<string, UnresolvedTriageResult>
  escalationBusyKeys?: Record<string, boolean>
  escalationErrorKeys?: Record<string, string>
  speakingMessageKey?: string
  autoSpeak?: boolean
  isSpeaking?: boolean
  isSyncingText?: boolean
  isWaitingForFirstAudio?: boolean
  syncedMessageKey?: string
  syncedText?: string
  speechFallbackNotice?: string
}>(), {
  streamingStage: 'idle',
  streamingHintText: '',
  streamingHintLevel: null,
  streamingHintStage: 'idle',
  streamingHintEvidenceCount: 0,
  syncTextWithAudio: false,
  streamingAgentTrace: () => [],
  streamingIntentRoute: null,
  streamingExecutionPlan: null,
  streamingSocraticMode: false,
  streamingScaffold: null,
  requireL3SelfCheckGate: false,
  unlockedL3HintKeys: () => [],
  expandedL3AnalysisKeys: () => [],
  streamingHitlProposals: () => [],
  streamingRunId: '',
  streamingLoopState: null,
  streamingStopReason: null,
  streamingLoopTransitions: () => [],
  streamingCheckpoints: () => [],
  streamingSteerNotice: '',
  checkpointsByRunId: () => ({}),
  checkpointsLoadingByRunId: () => ({}),
  checkpointsErrorByRunId: () => ({}),
  resumingRunId: '',
  resumeErrorByRunId: () => ({}),
  hitlProposalOverrides: () => ({}),
  hitlBusyIds: () => ({}),
  hitlErrorById: () => ({}),
  quickPrompts: () => [],
  loadingHistory: false,
  hintLoading: false,
  unresolvedByKey: () => ({}),
  triageByKey: () => ({}),
  escalationBusyKeys: () => ({}),
  escalationErrorKeys: () => ({}),
  speakingMessageKey: '',
  autoSpeak: true,
  isSpeaking: false,
  isSyncingText: false,
  isWaitingForFirstAudio: false,
  syncedMessageKey: '',
  syncedText: '',
  speechFallbackNotice: '',
})

const emit = defineEmits<{
  retry: [question: string, mode: string]
  copy: [value: string]
  regenerate: [question: string]
  'request-hint': [question: string, level: number, sourceIndex: number]
  'open-graph': [entity?: string]
  'quick-prompt': [prompt: string]
  'inspect-citation': [payload: { index: number; triple: NormalizedCitationTriple; allTriples: NormalizedCitationTriple[]; entity?: string }]
  'open-teacher-qa': [questionId?: number]
  'retry-escalate': [messageIndex: number]
  'manual-escalate': [messageIndex: number]
  'mark-escalation-read': [questionId: number]
  'speak-message': [payload: { key: string; text: string }]
  'toggle-sound': []
  'approve-hitl': [payload: { proposalId: string; overrides?: Record<string, unknown> }]
  'reject-hitl': [payload: { proposalId: string; reason?: string }]
  'open-hitl-target': [path: string]
  'rerun-intent': [question: string, intentHint: string]
  'revise-by-evidence': [question: string, audit: FaithfulnessAuditView]
  'load-checkpoints': [runId: string]
  'resume-run': [payload: { runId: string; fromStepIndex?: number; extraInstruction?: string; messageIndex: number }]
  'unlock-hint-gate': [payload: { key: string; choice: string; note: string }]
  'streaming-hint-analysis-toggle': [open: boolean]
  'bailout-explain': [question: string]
  'prefill-reply': [text: string]
  'probe-missing-link': [question: string]
}>()

const streamingDisplayedAnswer = computed(() => {
  // 默认解耦文字流与首段语音等待：每个 SSE delta 立即显现，语音在后台并行播报
  if (props.syncTextWithAudio && props.isSyncingText && props.syncedMessageKey === '__stream__') {
    return props.syncedText
  }
  return props.streamingAnswer
})

const shouldHideStreamingHintText = computed(() =>
  Boolean(props.requireL3SelfCheckGate && props.streamingHintLevel === 3),
)

const streamingHintCardModel = computed<TutorHintResult | null>(() => {
  if (!props.streamingHintLevel || !props.streamingHintText) return null
  return {
    question: '',
    level: props.streamingHintLevel,
    content: props.streamingHintText,
    hasEvidence: (props.streamingHintEvidenceCount || 0) > 0,
    evidence: [],
    nextLevelAvailable: props.streamingHintLevel < 3,
    source: 'STREAMING',
  }
})

function messageEscalationKey(message: TutorChatMessage, index: number): string {
  return message.id != null ? `id:${message.id}` : `idx:${index}`
}

const scrollContainer = ref<HTMLElement | null>(null)
const isUserScrolledUp = ref(false)
const activePrompts = computed(() => props.quickPrompts.length ? props.quickPrompts : DEFAULT_PROMPTS)

const streamingMilestones = computed<ProgressStepMilestone[]>(() => {
  const effectiveStage = props.streamingStage && props.streamingStage !== 'idle'
    ? props.streamingStage
    : (props.streamingAnswer ? 'streaming' : props.streamingEvidence ? 'knowledge' : 'connecting')
  const tripleCount = props.streamingEvidence?.triples?.length || 0
  const charCount = props.streamingAnswer.length
  const traceCount = props.streamingAgentTrace?.length || 0
  const doneTraceCount = props.streamingAgentTrace?.filter(s => s.status !== 'running').length || 0

  const isPreDeltaStage = ['connecting', 'orchestrating', 'routing', 'knowledge', 'planning', 'generating'].includes(effectiveStage)
  const knowledgeDetail = traceCount > 0
    ? `已完成 ${doneTraceCount}/${traceCount} 步查证`
    : effectiveStage === 'routing'
      ? '正在识别意图路由'
      : effectiveStage === 'planning'
        ? '正在制定学习规划'
        : effectiveStage === 'generating'
          ? '证据已就绪，正在生成'
          : props.streamingEvidence
            ? `命中 ${tripleCount} 条证据`
            : (effectiveStage === 'connecting' ? '等待查证' : '完成')

  return [
    {
      key: 'connect',
      label: '连接服务',
      detail: effectiveStage === 'connecting' ? '正在建立流式通道' : '已连接',
      state: effectiveStage === 'connecting' ? 'active' : 'done',
    },
    {
      key: 'knowledge',
      label: '图谱与学情查证',
      detail: knowledgeDetail,
      state: effectiveStage === 'connecting'
        ? 'pending'
        : (isPreDeltaStage && !props.streamingAnswer ? 'active' : 'done'),
    },
    {
      key: 'delta',
      label: '流式生成',
      detail: charCount > 0 ? `已接收 ${charCount} 字` : (effectiveStage === 'generating' ? '等待首字输出' : '准备组织回答'),
      state: effectiveStage === 'done'
        ? 'done'
        : ((effectiveStage === 'streaming' || (effectiveStage === 'generating' && charCount > 0)) ? 'active' : 'pending'),
    },
    {
      key: 'done',
      label: '整理完成',
      state: effectiveStage === 'done' ? 'done' : 'pending',
    },
  ]
})

const lastAssistantIndex = computed(() => {
  for (let i = props.messages.length - 1; i >= 0; i--) {
    if (props.messages[i].role === 'ASSISTANT') return i
  }
  return -1
})

function resultsOf(message: TutorChatMessage): TutorAnswerResult[] {
  return message.metadata?.results || []
}

function hintOf(message: TutorChatMessage) {
  return message.metadata?.hint
}

function expandedLevelsAt(index: number): Set<number> {
  return expandedHintLevelsInTurn(props.messages, index)
}

function questionForMessage(index: number): string {
  for (let i = index - 1; i >= 0; i--) {
    if (props.messages[i].role === 'USER' && props.messages[i].content.trim()) {
      return props.messages[i].content.trim()
    }
  }
  return ''
}

function retry() {
  if (props.retryQuestion?.trim() || props.canRetry) {
    emit('retry', props.retryQuestion || '', 'RANKED')
  }
}

let pendingScrollRaf: number | null = null
let isProgrammaticScrolling = false
let lastTrackedScrollHeight = 0

function cancelPendingScroll() {
  if (pendingScrollRaf !== null) {
    if (typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
      window.cancelAnimationFrame(pendingScrollRaf)
    } else {
      clearTimeout(pendingScrollRaf)
    }
    pendingScrollRaf = null
  }
}

function onUserScrollIntent(event?: Event) {
  if (event && 'deltaY' in event) {
    if ((event as WheelEvent).deltaY < 0) {
      isProgrammaticScrolling = false
      cancelPendingScroll()
    }
    return
  }
  isProgrammaticScrolling = false
}

function onScroll() {
  const el = scrollContainer.value
  if (!el) return
  const distanceFromBottom = el.scrollHeight - el.scrollTop - el.clientHeight
  if (isProgrammaticScrolling) {
    if (distanceFromBottom <= 60) {
      isUserScrolledUp.value = false
    }
    return
  }
  if (distanceFromBottom > 60) {
    isUserScrolledUp.value = true
  } else if (distanceFromBottom <= 28) {
    isUserScrolledUp.value = false
  }
}

function scrollToBottom(smooth = true) {
  const el = scrollContainer.value
  if (!el) return
  cancelPendingScroll()
  isUserScrolledUp.value = false
  isProgrammaticScrolling = true
  lastTrackedScrollHeight = el.scrollHeight
  if (smooth && typeof el.scrollTo === 'function') {
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
  } else {
    el.scrollTop = el.scrollHeight
  }
  void Promise.resolve().then(() => {
    isProgrammaticScrolling = false
  })
}

function scheduleScrollToBottom() {
  if (isUserScrolledUp.value) return
  if (pendingScrollRaf !== null) return
  const run = () => {
    pendingScrollRaf = null
    if (isUserScrolledUp.value) return
    const el = scrollContainer.value
    if (!el) return
    const distanceFromBottom = el.scrollHeight - el.scrollTop - el.clientHeight
    if (el.scrollHeight !== lastTrackedScrollHeight || distanceFromBottom > 2) {
      scrollToBottom(false)
    }
  }
  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    pendingScrollRaf = window.requestAnimationFrame(run)
  } else {
    run()
  }
}

watch(
  () => [
    props.messages.length,
    props.streamingAnswer,
    props.streamingHintText,
    props.streamingStage,
    props.syncedText,
    props.loading,
    props.hintLoading,
    props.error,
  ],
  async () => {
    if (isUserScrolledUp.value) return
    await nextTick()
    scheduleScrollToBottom()
  }
)

onBeforeUnmount(() => {
  cancelPendingScroll()
})

defineExpose({ scrollToBottom })
</script>

<template>
  <section class="tutor-message-viewport" aria-label="学习助手对话">
    <div
      ref="scrollContainer"
      class="tutor-message-scroll"
      @scroll="onScroll"
      @wheel.passive="onUserScrollIntent"
      @touchmove.passive="onUserScrollIntent"
    >
      <div class="tutor-thread-container">
        <!-- 切换历史会话拉取记录期间展示扫光骨架屏，避免闪现空态欢迎页 -->
        <div
          v-if="loadingHistory && !messages.length"
          class="tutor-history-skeleton"
          data-testid="tutor-history-skeleton"
        >
          <ContentSkeleton variant="list" :rows="3" :delay-ms="0" label="正在加载会话记录" />
        </div>

        <!-- 居中现代空态欢迎页与 2x2 建议提问卡片 -->
        <div v-else-if="!messages.length && !loading && !hintLoading && !error" class="tutor-welcome">
          <div class="tutor-welcome-badge" aria-hidden="true">
            <GraduationCap :size="24" />
          </div>
          <h1 class="tutor-welcome-title">AI 学习助教</h1>
          <p class="section-description tutor-welcome-subtitle">基于课程知识图谱进行可溯源问答与分步思考引导</p>
          <div class="tutor-quick-grid" aria-label="推荐学习提问">
            <button
              v-for="item in activePrompts"
              :key="item.prompt"
              type="button"
              class="tutor-quick-card"
              data-testid="tutor-quick-prompt"
              @click="emit('quick-prompt', item.prompt)"
            >
              <span class="tutor-quick-tag">
                <BookOpen :size="12" aria-hidden="true" />
                {{ item.tag }}
              </span>
              <span class="tutor-quick-preview">{{ item.prompt }}</span>
            </button>
          </div>
        </div>

        <!-- 历史对话流 -->
        <div
          v-for="(message, index) in messages"
          :key="message.id || `${index}-${message.role}-${message.content.slice(0, 20)}`"
          class="tutor-message-row"
          :class="message.role === 'USER' ? 'is-user' : 'is-assistant'"
        >
          <template v-if="message.role === 'USER'">
            <div class="tutor-user-bubble">
              <div
                v-if="message.metadata?.attachments?.length || message.metadata?.localFiles?.length"
                class="tutor-user-attachments"
                data-testid="tutor-user-attachments"
              >
                <span
                  v-for="att in message.metadata?.attachments || []"
                  :key="att.id || att.name"
                  class="tutor-user-att-chip"
                >
                  <ImageIcon v-if="att.category === 'image'" :size="13" aria-hidden="true" />
                  <FileText v-else :size="13" aria-hidden="true" />
                  <span class="tutor-user-att-name">{{ att.name }}</span>
                </span>
                <span
                  v-for="lf in message.metadata?.localFiles || []"
                  :key="`local-${lf.filename}`"
                  class="tutor-user-att-chip"
                  data-testid="tutor-user-local-file-chip"
                >
                  <FileText :size="13" aria-hidden="true" />
                  <span class="tutor-user-att-name">本机 · {{ lf.filename }}</span>
                </span>
              </div>
              <p v-if="message.content" class="tutor-user-content">{{ message.content }}</p>
            </div>
          </template>
          <template v-else>
            <div class="tutor-assistant-avatar" aria-hidden="true">
              <Sparkles :size="15" />
            </div>
            <article class="tutor-assistant-body">
              <!-- 分步引导提示消息（第1级仅给方向不剧透，第2级直出结构化证据，第3级去重并保留轻量图谱入口） -->
              <template v-if="hintOf(message)">
                <div class="tutor-hint-badge">
                  <Lightbulb :size="13" />
                  <span>分步学习提示 · 第 {{ hintOf(message)!.level }} 级</span>
                </div>

                <!-- 第 2 级有结构化图谱证据时直接以三列表格呈现，直观清晰且无重复 -->
                <div
                  v-if="hintOf(message)!.level === 2 && hintOf(message)!.evidence?.length"
                  class="hint-evidence-direct"
                >
                  <div class="hint-evidence-header">
                    <span class="hint-evidence-count">
                      <Database :size="13" aria-hidden="true" />
                      <span>已定位 {{ hintOf(message)!.evidence.length }} 条课程图谱证据</span>
                    </span>
                    <button
                      v-if="hintOf(message)!.evidence[0]?.subject"
                      type="button"
                      class="hint-graph-jump"
                      @click="emit('open-graph', hintOf(message)!.evidence[0].subject)"
                    >
                      <Network :size="13" aria-hidden="true" />
                      <span>在图谱中查看</span>
                    </button>
                  </div>
                  <HintEvidenceTable
                    :evidence="hintOf(message)!.evidence"
                    @open-graph="emit('open-graph', $event)"
                  />
                </div>

                <!-- 第 1 级（优化思考方向 Markdown 层次）与第 3 级（区分核心结论与默认收起的要点解析） -->
                <TutorStepHintCard
                  v-else
                  :hint="hintOf(message)!"
                  :fallback-content="stripLegacyModePrefix(message.content)"
                  :require-self-check-gate="Boolean(requireL3SelfCheckGate && !unlockedL3HintKeys?.includes(messageEscalationKey(message, index)))"
                  :initial-analysis-open="Boolean(expandedL3AnalysisKeys?.includes(messageEscalationKey(message, index)))"
                  @self-check-unlocked="emit('unlock-hint-gate', { key: messageEscalationKey(message, index), ...$event })"
                />

                <!-- 仅当第 3 级所在轮次未展开第 2 级时，才保留可折叠来源胶囊；同轮已有第 2 级则不再重复 -->
                <details
                  v-if="hintOf(message)!.level >= 3 && hintOf(message)!.evidence?.length && !expandedLevelsAt(index).has(2)"
                  class="evidence-block"
                >
                  <summary class="evidence-capsule-summary">
                    <Database :size="14" class="evidence-capsule-icon" />
                    <span>查看本提示依据的 {{ hintOf(message)!.evidence.length }} 条图谱证据</span>
                  </summary>
                  <div class="hint-evidence-collapsed-body">
                    <HintEvidenceTable
                      :evidence="hintOf(message)!.evidence"
                      @open-graph="emit('open-graph', $event)"
                    />
                  </div>
                </details>

                <!-- 第 3 级完整解析下方提供轻量复制、图谱与声音开关 -->
                <div
                  v-if="hintOf(message)!.level >= 3"
                  class="tutor-plain-actions"
                  :data-speaking-active="speakingMessageKey === `${messageEscalationKey(message, index)}-hint` ? 'true' : undefined"
                >
                  <button
                    v-if="(hintOf(message)!.content || stripLegacyModePrefix(message.content)).trim()"
                    type="button"
                    class="tutor-plain-action-btn"
                    @click="emit('copy', hintOf(message)!.content || stripLegacyModePrefix(message.content))"
                  >
                    <Copy :size="13" aria-hidden="true" />
                    <span>复制</span>
                  </button>
                  <button
                    v-if="hintOf(message)!.evidence?.[0]?.subject"
                    type="button"
                    class="tutor-plain-action-btn"
                    @click="emit('open-graph', hintOf(message)!.evidence[0].subject)"
                  >
                    <Network :size="13" aria-hidden="true" />
                    <span>前往图谱</span>
                  </button>
                  <button
                    v-if="(hintOf(message)!.content || stripLegacyModePrefix(message.content)).trim() && speakingMessageKey !== `${messageEscalationKey(message, index)}-hint`"
                    type="button"
                    class="tutor-plain-action-btn"
                    data-testid="tutor-speak"
                    @click="emit('speak-message', { key: `${messageEscalationKey(message, index)}-hint`, text: hintOf(message)!.content || stripLegacyModePrefix(message.content) })"
                  >
                    <Volume2 :size="13" aria-hidden="true" />
                    <span>朗读</span>
                  </button>
                  <button
                    v-if="speakingMessageKey === `${messageEscalationKey(message, index)}-hint`"
                    type="button"
                    class="tutor-reading-sound-btn"
                    data-testid="tutor-reading-sound-toggle"
                    @click="emit('toggle-sound')"
                  >
                    <VolumeX :size="13" aria-hidden="true" />
                    <span>关闭声音</span>
                  </button>
                </div>

                <div
                  v-if="hintOf(message)!.nextLevelAvailable && !expandedLevelsAt(index).has(hintOf(message)!.level + 1)"
                  class="tutor-hint-next-row"
                >
                  <button
                    type="button"
                    class="button button-outline button-small"
                    :disabled="loading || hintLoading"
                    @click="emit('request-hint', hintOf(message)!.question || questionForMessage(index), hintOf(message)!.level + 1, index)"
                  >
                    <span>展开第 {{ hintOf(message)!.level + 1 }} 级提示</span>
                    <ArrowRight :size="14" />
                  </button>
                </div>
              </template>

              <!-- 常规回答（含多结果旧历史兼容渲染，隐藏实验模式词） -->
              <template v-else-if="resultsOf(message).length">
                <TutorAnswerCard
                  v-for="(result, rIdx) in resultsOf(message)"
                  :key="result.mode ? `${result.mode}-${rIdx}` : rIdx"
                  :item="result"
                  :can-regenerate="index === lastAssistantIndex && rIdx === resultsOf(message).length - 1 && !loading && Boolean(questionForMessage(index))"
                  :hint-disabled="hintLoading || loading || !questionForMessage(index) || expandedLevelsAt(index).has(1)"
                  :is-speaking="speakingMessageKey === `${messageEscalationKey(message, index)}-${rIdx}`"
                  :is-syncing="syncTextWithAudio && isSyncingText && syncedMessageKey === `${messageEscalationKey(message, index)}-${rIdx}`"
                  :synced-text="syncedMessageKey === `${messageEscalationKey(message, index)}-${rIdx}` ? syncedText : ''"
                  :auto-speak="autoSpeak"
                  :speech-fallback-notice="speechFallbackNotice"
                  :escalation="rIdx === 0 ? unresolvedByKey[messageEscalationKey(message, index)] : null"
                  :triage-result="rIdx === 0 ? triageByKey[messageEscalationKey(message, index)] : null"
                  :escalation-busy="rIdx === 0 ? Boolean(escalationBusyKeys[messageEscalationKey(message, index)]) : false"
                  :escalation-error="rIdx === 0 ? (escalationErrorKeys[messageEscalationKey(message, index)] || '') : ''"
                  :hitl-proposal-overrides="hitlProposalOverrides"
                  :hitl-busy-ids="hitlBusyIds"
                  :hitl-error-by-id="hitlErrorById"
                  :checkpoints="result.runId ? (checkpointsByRunId?.[result.runId] || result.checkpoints || []) : []"
                  :checkpoints-loading="Boolean(result.runId && checkpointsLoadingByRunId?.[result.runId])"
                  :checkpoints-error="result.runId ? (checkpointsErrorByRunId?.[result.runId] || '') : ''"
                  :resume-busy="Boolean(result.runId && resumingRunId === result.runId)"
                  :resume-disabled="Boolean(loading || hintLoading)"
                  :resume-error="result.runId ? (resumeErrorByRunId?.[result.runId] || '') : ''"
                  :interaction-busy="Boolean(loading || hintLoading)"
                  @copy="emit('copy', $event)"
                  @regenerate="emit('regenerate', questionForMessage(index))"
                  @hint="emit('request-hint', questionForMessage(index), 1, index)"
                  @speak="text => emit('speak-message', { key: `${messageEscalationKey(message, index)}-${rIdx}`, text })"
                  @toggle-sound="emit('toggle-sound')"
                  @open-graph="emit('open-graph', $event)"
                  @inspect-citation="emit('inspect-citation', $event)"
                  @open-teacher-qa="emit('open-teacher-qa', $event)"
                  @retry-escalate="emit('retry-escalate', index)"
                  @manual-escalate="emit('manual-escalate', index)"
                  @mark-escalation-read="emit('mark-escalation-read', $event)"
                  @approve-hitl="emit('approve-hitl', $event)"
                  @reject-hitl="emit('reject-hitl', $event)"
                  @open-hitl-target="emit('open-hitl-target', $event)"
                  @rerun-intent="emit('rerun-intent', questionForMessage(index), $event)"
                  @revise-by-evidence="emit('revise-by-evidence', questionForMessage(index), $event)"
                  @load-checkpoints="emit('load-checkpoints', $event)"
                  @resume-run="emit('resume-run', { ...$event, messageIndex: index })"
                  @bailout-explain="emit('bailout-explain', questionForMessage(index))"
                  @prefill-reply="emit('prefill-reply', $event)"
                  @probe-missing-link="emit('probe-missing-link', questionForMessage(index))"
                />
              </template>

              <!-- 纯文本历史降级渲染 -->
              <template v-else>
                <div
                  class="tutor-assistant-prose"
                  :data-speaking-active="speakingMessageKey === `${messageEscalationKey(message, index)}-plain` ? 'true' : undefined"
                >
                  <MarkdownContent :content="stripLegacyModePrefix(message.content)" />
                </div>
                <div v-if="stripLegacyModePrefix(message.content).trim()" class="tutor-plain-actions">
                  <button
                    type="button"
                    class="tutor-plain-action-btn"
                    @click="emit('copy', stripLegacyModePrefix(message.content))"
                  >
                    <Copy :size="14" />
                    <span>复制</span>
                  </button>
                  <button
                    v-if="speakingMessageKey !== `${messageEscalationKey(message, index)}-plain`"
                    type="button"
                    class="tutor-plain-action-btn"
                    data-testid="tutor-speak"
                    @click="emit('speak-message', { key: `${messageEscalationKey(message, index)}-plain`, text: stripLegacyModePrefix(message.content) })"
                  >
                    <Volume2 :size="14" aria-hidden="true" />
                    <span>朗读</span>
                  </button>
                  <button
                    v-if="speakingMessageKey === `${messageEscalationKey(message, index)}-plain`"
                    type="button"
                    class="tutor-reading-sound-btn"
                    data-testid="tutor-reading-sound-toggle"
                    @click="emit('toggle-sound')"
                  >
                    <VolumeX :size="13" aria-hidden="true" />
                    <span>关闭声音</span>
                  </button>
                </div>
              </template>
            </article>
          </template>
        </div>

        <!-- 实时流式生成状态（音文同步显现 + 紧邻声音开关） -->
        <div v-if="loading" class="tutor-message-row is-assistant is-streaming" aria-live="polite">
          <div class="tutor-assistant-avatar" aria-hidden="true">
            <Sparkles :size="15" />
          </div>
          <div
            class="tutor-assistant-body"
            :data-speaking-active="loading ? 'true' : undefined"
          >
            <div class="tutor-streaming-top-row">
              <div class="tutor-streaming-pill">
                <span class="streaming-dot" aria-hidden="true"></span>
                <span v-if="isWaitingForFirstAudio && streamingAnswer && !syncTextWithAudio">
                  <template v-if="streamingEvidence">已参考 {{ streamingEvidence.triples?.length || 0 }} 条证据 · </template>语音准备中，文字实时输出
                </span>
                <span v-else-if="isWaitingForFirstAudio && streamingAnswer">
                  已参考 {{ streamingEvidence?.triples?.length || 0 }} 条证据 · 正在同步语音准备讲解…
                </span>
                <span v-else-if="streamingStage === 'routing'">
                  正在识别提问意图路由…
                </span>
                <span v-else-if="streamingStage === 'planning'">
                  正在制定多步学习规划…
                </span>
                <span v-else-if="streamingStage === 'generating' && !streamingDisplayedAnswer">
                  图谱证据已就绪，正在组织回答…
                </span>
                <span v-else-if="streamingEvidence">
                  已参考 {{ streamingEvidence.triples?.length || 0 }} 条课程图谱证据{{ streamingDisplayedAnswer ? '' : '，正在组织回答…' }}
                </span>
                <span v-else-if="streamingAgentTrace?.length || streamingStage === 'orchestrating'">
                  多智能体正在协同分析学情与图谱证据…
                </span>
                <span v-else>正在检索课程知识图谱…</span>
              </div>
              <button
                type="button"
                class="tutor-reading-sound-btn"
                :class="{ 'is-muted': !autoSpeak }"
                data-testid="tutor-reading-sound-toggle"
                :title="autoSpeak ? '关闭声音' : '开启自动朗读'"
                @click="emit('toggle-sound')"
              >
                <VolumeX v-if="!autoSpeak" :size="13" aria-hidden="true" />
                <Volume2 v-else :size="13" aria-hidden="true" />
                <span>{{ autoSpeak ? '关闭声音' : '开启声音' }}</span>
              </button>
              <span
                v-if="streamingScaffold && streamingScaffold.stage !== 'NONE'"
                class="tutor-streaming-scaffold-pill"
                :class="{ 'is-guarded': streamingScaffold.automationBiasGuarded }"
                data-testid="tutor-streaming-scaffold-badge"
                :title="streamingScaffold.summary || streamingScaffold.stageLabel"
              >
                {{ streamingScaffold.stageLabel }}
                <template v-if="streamingScaffold.automationBiasGuarded"> · 防盲从已触发</template>
              </span>
            </div>
            <RealProgressBar
              data-testid="tutor-sse-progress"
              mode="stepped"
              size="compact"
              :show-percentage="false"
              :milestones="streamingMilestones"
              aria-label="AI 助教实时回答阶段"
            />
            <TutorAgentTracePanel
              v-if="streamingAgentTrace?.length || streamingIntentRoute || streamingLoopState || streamingLoopTransitions?.length"
              :steps="streamingAgentTrace || []"
              streaming
              :socratic-mode="streamingSocraticMode"
              :intent-route="streamingIntentRoute || null"
              :scaffold="streamingScaffold || null"
              :run-id="streamingRunId || null"
              :final-loop-state="streamingLoopState || null"
              :stop-reason="streamingStopReason || null"
              :loop-transitions="streamingLoopTransitions || []"
              :checkpoints="streamingCheckpoints || []"
              :checkpoint-count="streamingCheckpoints?.length || null"
              :steer-notice="streamingSteerNotice"
            />
            <TutorExecutionPlanCard
              v-if="streamingExecutionPlan"
              :plan="streamingExecutionPlan"
              streaming
            />
            <div v-if="streamingDisplayedAnswer" class="tutor-streaming-prose">
              <MarkdownContent :content="streamingDisplayedAnswer" streaming />
            </div>
            <div v-if="streamingHitlProposals?.length" class="tutor-streaming-hitl-list">
              <TutorHitlProposalCard
                v-for="proposal in streamingHitlProposals"
                :key="proposal.proposalId"
                :proposal="hitlProposalOverrides?.[proposal.proposalId] || proposal"
                :busy="Boolean(hitlBusyIds?.[proposal.proposalId])"
                :error-message="hitlErrorById?.[proposal.proposalId] || ''"
                @approve="emit('approve-hitl', $event)"
                @reject="emit('reject-hitl', $event)"
                @open-target="emit('open-hitl-target', $event)"
              />
            </div>
          </div>
        </div>

        <!-- 分步提示生成中占位与实时流式输出 -->
        <div v-if="hintLoading && !loading" class="tutor-message-row is-assistant is-streaming" aria-live="polite">
          <div class="tutor-assistant-avatar" aria-hidden="true">
            <Sparkles :size="15" />
          </div>
          <div class="tutor-assistant-body">
            <div class="tutor-streaming-pill">
              <span class="streaming-dot" aria-hidden="true"></span>
              <span v-if="shouldHideStreamingHintText">
                正在生成第 {{ streamingHintLevel }} 级解析（生成后需完成最小帮助确认）…
              </span>
              <span v-else-if="streamingHintStage === 'generating' && streamingHintLevel">
                已参考 {{ streamingHintEvidenceCount }} 条图谱证据 · 正在流式生成第 {{ streamingHintLevel }} 级提示…
              </span>
              <span v-else>正在结合课程知识图谱生成分步思考提示…</span>
            </div>
            <template v-if="streamingHintText && !shouldHideStreamingHintText">
              <div
                v-if="streamingHintCardModel && (streamingHintLevel === 1 || streamingHintLevel === 3)"
                class="tutor-hint-stream-card"
                data-testid="tutor-hint-stream-prose"
              >
                <TutorStepHintCard
                  :hint="streamingHintCardModel"
                  streaming
                  @analysis-open-change="emit('streaming-hint-analysis-toggle', $event)"
                />
              </div>
              <div
                v-else
                class="tutor-streaming-prose"
                data-testid="tutor-hint-stream-prose"
              >
                <MarkdownContent :content="streamingHintText" streaming />
              </div>
              <div
                v-if="streamingHintLevel === 3"
                class="tutor-hint-stream-footer"
                data-testid="tutor-hint-stream-footer"
              >
                <span>生成完成后可复制、前往图谱或语音朗读</span>
              </div>
            </template>
          </div>
        </div>

        <!-- 诚实错误或中断提示 -->
        <div v-if="error" class="tutor-message-error" role="alert">
          <CircleAlert :size="16" class="error-icon" />
          <span>{{ error }}</span>
          <button
            v-if="retryQuestion || canRetry"
            class="button button-outline button-small"
            type="button"
            data-testid="tutor-retry"
            @click="retry"
          >
            <RefreshCw :size="14" />
            <span>重试</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 用户主动上滑时浮现的回到底部按钮 -->
    <button
      v-show="isUserScrolledUp && (messages.length > 0 || loading || hintLoading)"
      type="button"
      class="tutor-scroll-bottom-btn"
      data-testid="tutor-scroll-bottom"
      aria-label="回到底部"
      title="回到底部"
      @click="scrollToBottom(true)"
    >
      <ArrowDown :size="16" />
    </button>
  </section>
</template>

<style scoped>
.tutor-message-viewport {
  position: relative;
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  min-width: 0;
}

.tutor-message-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-anchor: none;
  scrollbar-gutter: stable;
  padding: 24px 24px 28px;
  scrollbar-width: thin;
  scrollbar-color: var(--border-default) transparent;
}

.tutor-thread-container {
  display: flex;
  flex-direction: column;
  gap: 24px;
  max-width: 760px;
  width: 100%;
  min-width: 0;
  margin: 0 auto;
  min-height: 100%;
}

.tutor-welcome {
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 8px;
  flex: 1;
  margin: auto 0;
  padding: 12px 0;
  text-align: center;
}

.tutor-welcome-badge {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-md);
}

.tutor-welcome-title {
  margin: 4px 0 0;
  color: var(--text);
  font-size: var(--fs-display);
  line-height: 1.35;
  font-weight: 700;
  overflow-wrap: anywhere;
}

.tutor-welcome-subtitle {
  max-width: 52ch;
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.tutor-quick-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  width: 100%;
  margin-top: 14px;
}

.tutor-quick-card {
  display: grid;
  justify-items: start;
  align-content: start;
  gap: 5px;
  min-width: 0;
  padding: 12px 16px;
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion), transform var(--motion), box-shadow var(--motion);
}

.tutor-quick-card:hover {
  background: var(--surface);
  border-color: var(--border-focus);
  box-shadow: var(--shadow-xs);
}

@media (hover: hover) {
  .tutor-quick-card:hover {
    transform: translateY(-1px);
  }
}

.tutor-quick-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 650;
}

.tutor-quick-preview {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 500;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.tutor-message-row {
  display: flex;
  min-width: 0;
}

.tutor-message-row.is-user {
  justify-content: flex-end;
}

.tutor-user-bubble {
  min-width: 0;
  max-width: 76%;
  padding: 12px 16px;
  color: var(--text);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 16%, transparent);
  border-radius: var(--radius-md) var(--radius-md) 4px var(--radius-md);
}

.tutor-user-attachments {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}

.tutor-user-att-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  max-width: 100%;
  padding: 3px 9px;
  color: var(--accent-strong);
  background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--accent) 20%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 550;
}

.tutor-user-att-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 220px;
}

.tutor-user-content {
  margin: 0;
  font-size: var(--fs-reading);
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.tutor-message-row.is-assistant {
  align-items: flex-start;
  gap: 12px;
}

.tutor-assistant-avatar {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  margin-top: 2px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-sm);
}

.tutor-assistant-body {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 12px;
}

.tutor-assistant-body :deep(.tutor-answer-card + .tutor-answer-card) {
  margin-top: 8px;
  padding-top: 16px;
  border-top: 1px solid var(--border-soft);
}

.tutor-assistant-prose {
  min-width: 0;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-hint-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  width: max-content;
  max-width: 100%;
  min-height: 28px;
  padding: 3px 12px;
  color: var(--warning);
  background: var(--warning-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  line-height: 1.4;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.evidence-block {
  min-width: 0;
}

.evidence-capsule-summary {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 30px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  list-style: none;
}

.evidence-capsule-summary::-webkit-details-marker {
  display: none;
}

.evidence-capsule-icon {
  color: var(--accent);
}

.hint-evidence-direct {
  display: grid;
  gap: 8px;
}

.hint-evidence-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.hint-evidence-count {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.hint-graph-jump {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 3px 9px;
  color: var(--accent-strong);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.hint-graph-jump:hover {
  background: var(--accent-soft);
}

.hint-evidence-collapsed-body {
  margin-top: 8px;
}

.tutor-hint-next-row {
  display: flex;
  align-items: center;
}

.tutor-plain-actions {
  display: flex;
  align-items: center;
  gap: 6px;
}

.tutor-plain-action-btn {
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
  cursor: pointer;
}

.tutor-plain-action-btn:hover {
  color: var(--accent-strong);
  background: var(--surface-tint);
}

.tutor-plain-action-btn.is-speaking {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutor-streaming-top-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.tutor-streaming-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  width: max-content;
  max-width: 100%;
  min-height: 28px;
  padding: 3px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  line-height: 1.4;
  font-variant-numeric: tabular-nums;
}

.tutor-reading-sound-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 4px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.tutor-reading-sound-btn:hover {
  background: var(--surface);
}

.tutor-reading-sound-btn.is-muted {
  color: var(--text-muted);
  background: var(--surface-soft);
  border-color: var(--border-default);
}

.streaming-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
  animation: tutor-pulse 1.2s ease-in-out infinite;
}

@keyframes tutor-pulse {
  0%, 100% { opacity: 0.35; transform: scale(0.9); }
  50% { opacity: 1; transform: scale(1.1); }
}

.tutor-streaming-prose {
  min-width: 0;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-hint-stream-card {
  min-width: 0;
}

.tutor-hint-stream-footer {
  display: flex;
  align-items: center;
  min-height: 28px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.tutor-message-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  min-width: 0;
  padding: 12px 16px;
  color: var(--danger);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.error-icon {
  flex-shrink: 0;
}

.tutor-message-error span {
  flex: 1;
  min-width: 0;
}

.tutor-scroll-bottom-btn {
  position: absolute;
  left: 50%;
  bottom: 12px;
  transform: translateX(-50%);
  z-index: 5;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  min-height: 34px;
  padding: 0;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: 50%;
  box-shadow: var(--shadow-sm);
  cursor: pointer;
}

.tutor-scroll-bottom-btn:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.tutor-streaming-hitl-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.tutor-history-skeleton {
  max-width: 780px;
  margin: 24px auto;
  padding: 0 16px;
}

@media (prefers-reduced-motion: reduce) {
  .streaming-dot {
    animation: none;
    opacity: 1;
  }
}

.tutor-streaming-scaffold-pill {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  padding: 3px 10px;
  color: var(--info-strong);
  background: var(--info-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.tutor-streaming-scaffold-pill.is-guarded {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

@media (max-width: 620px) {
  .tutor-message-scroll {
    padding: 16px var(--card-padding) 12px;
  }

  .tutor-quick-grid {
    grid-template-columns: 1fr;
  }

  .tutor-quick-card {
    padding: var(--card-padding);
  }

  .tutor-user-bubble {
    max-width: 88%;
  }

  .tutor-assistant-avatar {
    display: none;
  }
}
</style>
