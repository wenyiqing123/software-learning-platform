<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import {
  ArrowRight,
  BookOpen,
  CheckSquare,
  ChevronDown,
  CircleAlert,
  CircleCheck,
  Database,
  GraduationCap,
  Layers,
  Network,
  RotateCcw,
  SendHorizontal,
  Sparkles,
  Trash2,
} from '@lucide/vue'
import {
  apiError,
  learningApi,
  type FeynmanEvaluateResponse,
  type FeynmanTuteeChallengeResponse,
  type FeynmanTuteeQuizResponse,
  type FeynmanTuteeVerifyResponse,
  type KnowledgePoint,
  type TuteeBeliefEdge,
  type TuteeBeliefStatus,
} from '../api/client'
import { buildMissingTripleRemediations } from '../domain/feynmanRemediation'
import MarkdownContent from './MarkdownContent.vue'
import RealProgressBar from './RealProgressBar.vue'
import { useDelayedLoading } from '../composables/useDelayedLoading'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

const props = withDefaults(defineProps<{
  initialKnowledgePoint?: string
  courseId?: number
  referenceExcerpt?: string
}>(), {
  initialKnowledgePoint: '',
  courseId: undefined,
  referenceExcerpt: '',
})

const emit = defineEmits<{
  'open-graph': [entity?: string]
}>()

const router = useRouter()

const FEYNMAN_DRAFT_KEY_PREFIX = 'slp:feynman-draft:'
function resolveFeynmanDraftScope(): string {
  if (typeof localStorage === 'undefined') return 'anon'
  return (
    localStorage.getItem('slp-user-id')?.trim()
    || localStorage.getItem('slp-user-name')?.trim()
    || 'anon'
  )
}
function resolveFeynmanDraftKey(scope = resolveFeynmanDraftScope()): string {
  return `${FEYNMAN_DRAFT_KEY_PREFIX}${scope}`
}

interface FeynmanDraftCache {
  topic: string
  explanation: string
  sessionId?: string
  sessionTopic?: string
}
interface FeynmanRoundSnapshot {
  round: number
  topic: string
  coveredCount: number
  newlyCoveredCount: number
  missingCount: number
  misconceptionCount: number
  sessionCompleted: boolean
  followUpQuestion: string
  time: string
}

let activeFeynmanScope = resolveFeynmanDraftScope()
let hadFeynmanToken = typeof localStorage !== 'undefined' && Boolean(localStorage.getItem('slp-access-token'))

function readDraftCache(scope = activeFeynmanScope): FeynmanDraftCache | null {
  try {
    const raw = window.sessionStorage?.getItem(resolveFeynmanDraftKey(scope))
    if (!raw) return null
    const parsed = JSON.parse(raw) as Partial<FeynmanDraftCache>
    if (typeof parsed.topic !== 'string' || typeof parsed.explanation !== 'string') return null
    return {
      topic: parsed.topic,
      explanation: parsed.explanation,
      ...(typeof parsed.sessionId === 'string' && parsed.sessionId.trim() ? { sessionId: parsed.sessionId.trim() } : {}),
      ...(typeof parsed.sessionTopic === 'string' && parsed.sessionTopic.trim() ? { sessionTopic: parsed.sessionTopic.trim() } : {}),
    }
  } catch {
    return null
  }
}

const savedDraft = readDraftCache()
const initialTopicTrimmed = props.initialKnowledgePoint.trim()
const sameSavedTopic = Boolean(savedDraft && (!initialTopicTrimmed || savedDraft.topic.trim() === initialTopicTrimmed))
const knowledgePoint = ref(initialTopicTrimmed || savedDraft?.topic || '')
const studentExplanation = ref(sameSavedTopic && savedDraft ? savedDraft.explanation : '')
const feynmanSessionId = ref(sameSavedTopic && savedDraft?.sessionId ? savedDraft.sessionId : '')
const sessionTopic = ref(sameSavedTopic && savedDraft?.sessionTopic ? savedDraft.sessionTopic : '')
const isComposing = ref(false)
const points = ref<KnowledgePoint[]>([])
const pointsLoading = ref(false)

const loading = ref(false)
const resettingSession = ref(false)
const error = ref('')
const result = ref<FeynmanEvaluateResponse | null>(null)
const diagnosisSynced = ref<{ knowledgePointName: string; comprehensionScore: number } | null>(null)
const rounds = ref<FeynmanRoundSnapshot[]>([])
const explanationRef = ref<HTMLTextAreaElement | null>(null)

const feynmanMode = ref<'examiner' | 'tutee'>('examiner')
const tuteeSessionId = ref('')
const tuteeLoading = ref(false)
const tuteeVerifying = ref(false)
const tuteeError = ref('')
const tuteeChallenge = ref<FeynmanTuteeChallengeResponse | null>(null)
const tuteeCritique = ref('')
const tuteeCritiqueRef = ref<HTMLTextAreaElement | null>(null)
const tuteeVerifyResult = ref<FeynmanTuteeVerifyResponse | null>(null)
const tuteeHintVisible = ref(false)
const tuteeQuizLoading = ref(false)
const tuteeQuizError = ref('')
const tuteeQuizResult = ref<FeynmanTuteeQuizResponse | null>(null)
const { showLoading: showTuteeProgress } = useDelayedLoading(
  () => tuteeLoading.value || tuteeVerifying.value || tuteeQuizLoading.value,
  { delayMs: 120, minDisplayMs: 180 },
)

watch([knowledgePoint, studentExplanation, feynmanSessionId, sessionTopic], ([nextTopic, nextExplanation, nextSid, nextSessionTopic]) => {
  const key = resolveFeynmanDraftKey(activeFeynmanScope)
  try {
    if (!nextTopic.trim() && !nextExplanation.trim() && !nextSid) {
      window.sessionStorage?.removeItem(key)
      return
    }
    window.sessionStorage?.setItem(
      key,
      JSON.stringify({
        topic: nextTopic,
        explanation: nextExplanation,
        ...(nextSid ? { sessionId: nextSid, sessionTopic: nextSessionTopic } : {}),
      }),
    )
  } catch {
    // 忽略隐私模式或配额导致的存储异常
  }
})

watch(
  () => props.initialKnowledgePoint,
  (next) => {
    const trimmed = next.trim()
    if (trimmed && !knowledgePoint.value.trim()) {
      knowledgePoint.value = trimmed
    }
  },
)

const trimmedTopic = computed(() => knowledgePoint.value.trim())
const trimmedExplanation = computed(() => studentExplanation.value.trim())
const trimmedLength = computed(() => trimmedExplanation.value.length)
const canSubmit = computed(
  () =>
    !loading.value
    && !resettingSession.value
    && trimmedTopic.value.length > 0
    && trimmedTopic.value.length <= 100
    && trimmedLength.value >= 10
    && studentExplanation.value.length <= 2000,
)

watch(trimmedTopic, (next) => {
  if (sessionTopic.value && next !== sessionTopic.value) {
    feynmanSessionId.value = ''
    sessionTopic.value = ''
    result.value = null
    diagnosisSynced.value = null
  }
  if (tuteeChallenge.value && next !== tuteeChallenge.value.knowledgePoint) {
    tuteeSessionId.value = ''
    tuteeChallenge.value = null
    tuteeCritique.value = ''
    tuteeVerifyResult.value = null
    tuteeError.value = ''
    tuteeHintVisible.value = false
    tuteeQuizResult.value = null
    tuteeQuizError.value = ''
    tuteeQuizLoading.value = false
  }
})

const topicOptions = computed(() => points.value.slice(0, 8))

async function loadCoursePoints() {
  pointsLoading.value = true
  try {
    const list = await learningApi.knowledgePoints(props.courseId)
    points.value = Array.isArray(list) ? list : []
  } catch {
    points.value = []
  } finally {
    pointsLoading.value = false
  }
}

function syncFeynmanSessionBoundary(forceWhenAnonymous = true) {
  const token = typeof localStorage !== 'undefined' ? localStorage.getItem('slp-access-token') : null
  const hasToken = Boolean(token)
  const nextScope = resolveFeynmanDraftScope()
  const loggedOutFromSession = hadFeynmanToken && !hasToken
  const scopeChanged = nextScope !== activeFeynmanScope
  const shouldSync = forceWhenAnonymous
    ? (!hasToken || scopeChanged)
    : (loggedOutFromSession || scopeChanged)

  hadFeynmanToken = hasToken
  if (!shouldSync) {
    return
  }

  activeFeynmanScope = nextScope
  if (!hasToken) {
    knowledgePoint.value = props.initialKnowledgePoint.trim()
    studentExplanation.value = ''
    feynmanSessionId.value = ''
    sessionTopic.value = ''
    error.value = ''
    result.value = null
    diagnosisSynced.value = null
    rounds.value = []
    tuteeSessionId.value = ''
    tuteeChallenge.value = null
    tuteeCritique.value = ''
    tuteeVerifyResult.value = null
    tuteeError.value = ''
    tuteeHintVisible.value = false
    tuteeQuizResult.value = null
    tuteeQuizError.value = ''
    tuteeQuizLoading.value = false
    return
  }
  const restored = readDraftCache(nextScope)
  const initialTrimmed = props.initialKnowledgePoint.trim()
  const matchesInitial = Boolean(restored && (!initialTrimmed || restored.topic.trim() === initialTrimmed))
  knowledgePoint.value = initialTrimmed || restored?.topic || ''
  studentExplanation.value = matchesInitial && restored ? restored.explanation : ''
  feynmanSessionId.value = matchesInitial && restored?.sessionId ? restored.sessionId : ''
  sessionTopic.value = matchesInitial && restored?.sessionTopic ? restored.sessionTopic : ''
  error.value = ''
  result.value = null
  diagnosisSynced.value = null
  rounds.value = []
  tuteeSessionId.value = ''
  tuteeChallenge.value = null
  tuteeCritique.value = ''
  tuteeVerifyResult.value = null
  tuteeError.value = ''
  tuteeHintVisible.value = false
  tuteeQuizResult.value = null
  tuteeQuizError.value = ''
  tuteeQuizLoading.value = false
}

function onFeynmanSessionEvent() {
  syncFeynmanSessionBoundary(true)
}

function onFeynmanStorageSync(event: StorageEvent) {
  if (event.key === null || event.key === 'slp-access-token' || event.key === 'slp-user-id' || event.key === 'slp-user-name') {
    syncFeynmanSessionBoundary(true)
  }
}

onMounted(() => {
  void loadCoursePoints()
  if (typeof window !== 'undefined') {
    window.addEventListener('session:changed', onFeynmanSessionEvent)
    window.addEventListener('storage', onFeynmanStorageSync)
  }
})

onActivated(() => {
  syncFeynmanSessionBoundary(false)
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('session:changed', onFeynmanSessionEvent)
    window.removeEventListener('storage', onFeynmanStorageSync)
  }
})

watch(() => props.courseId, () => {
  void loadCoursePoints()
})

function selectQuickTopic(point: KnowledgePoint) {
  knowledgePoint.value = (point.graphEntity || point.name || '').trim()
}

async function resetCurrentSession(clearTopicRounds = true) {
  if (resettingSession.value || loading.value) return
  const targetSessionId = feynmanSessionId.value
  const topicKey = sessionTopic.value || trimmedTopic.value
  resettingSession.value = true
  try {
    if (targetSessionId && typeof learningApi?.resetFeynmanSession === 'function') {
      try {
        await learningApi.resetFeynmanSession(targetSessionId)
      } catch {
        // 后端会话重置异常时仍安全清理本地状态，确保用户可重新发起第 1 轮自检
      }
    }
    feynmanSessionId.value = ''
    sessionTopic.value = ''
    studentExplanation.value = ''
    error.value = ''
    result.value = null
    diagnosisSynced.value = null
    tuteeQuizResult.value = null
    tuteeQuizError.value = ''
    tuteeQuizLoading.value = false
    if (clearTopicRounds) {
      rounds.value = rounds.value.filter(item => item.topic !== topicKey)
    }
    try {
      window.sessionStorage?.removeItem(resolveFeynmanDraftKey(activeFeynmanScope))
    } catch {
      // 忽略存储清理异常
    }
    await nextTick()
    explanationRef.value?.focus()
  } finally {
    resettingSession.value = false
  }
}

function clearForm() {
  void resetCurrentSession(true)
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !isComposing.value) {
    event.preventDefault()
    void submit()
  }
}

const currentTopicRounds = computed(() => {
  const key = result.value?.knowledgePoint || trimmedTopic.value
  return rounds.value.filter(item => item.topic === key)
})

const currentRoundNumber = computed(() => {
  if (typeof result.value?.round === 'number' && result.value.round > 0) {
    return result.value.round
  }
  const last = currentTopicRounds.value[currentTopicRounds.value.length - 1]
  return last ? last.round : 1
})

const displayCoveredPoints = computed(() => {
  if (!result.value) return []
  if (Array.isArray(result.value.cumulativeCoveredPoints) && result.value.cumulativeCoveredPoints.length > 0) {
    return result.value.cumulativeCoveredPoints
  }
  return result.value.coveredPoints ?? []
})

const newlyCoveredLookup = computed(() => new Set(
  (result.value?.newlyCoveredPoints ?? []).map(item => item.trim()).filter(Boolean),
))

const newlyCoveredCount = computed(() => (
  Array.isArray(result.value?.newlyCoveredPoints) ? result.value.newlyCoveredPoints.length : 0
))

const displayMissingCount = computed(() => (
  typeof result.value?.remainingMissingCount === 'number'
    ? result.value.remainingMissingCount
    : (result.value?.missingTriples.length ?? 0)
))

const isConverged = computed(() => Boolean(
  result.value?.sessionCompleted && (result.value?.evidenceTriples.length ?? 0) > 0,
))

const roundDelta = computed(() => {
  const list = currentTopicRounds.value
  if (list.length < 2) return null
  const prev = list[list.length - 2]
  const latest = list[list.length - 1]
  return {
    prevRound: prev.round,
    latestRound: latest.round,
    coveredDiff: latest.coveredCount - prev.coveredCount,
    missingDiff: latest.missingCount - prev.missingCount,
  }
})

const missingRemediations = computed(() => {
  if (!result.value) return []
  return buildMissingTripleRemediations(
    result.value.missingTriples,
    result.value.knowledgePoint || trimmedTopic.value,
    points.value,
    props.courseId,
  )
})

async function syncDiagnosisRecord(response: FeynmanEvaluateResponse, topicKey: string) {
  if (!response.evidenceTriples?.length || typeof learningApi?.recordFeynmanDiagnosis !== 'function') {
    diagnosisSynced.value = null
    return
  }
  const matchedPoint = points.value.find(
    p => p.graphEntity === topicKey || p.name === topicKey || p.name.includes(topicKey) || topicKey.includes(p.name),
  )
  const cumulativeCount = Array.isArray(response.cumulativeCoveredPoints) && response.cumulativeCoveredPoints.length > 0
    ? response.cumulativeCoveredPoints.length
    : (response.coveredPoints?.length ?? 0)
  const missingCount = typeof response.remainingMissingCount === 'number'
    ? response.remainingMissingCount
    : (response.missingTriples?.length ?? 0)
  try {
    const saved = await learningApi.recordFeynmanDiagnosis({
      ...(matchedPoint?.id ? { knowledgePointId: matchedPoint.id } : {}),
      knowledgePointName: topicKey,
      ...(props.courseId ? { courseId: props.courseId } : {}),
      coveredCount: cumulativeCount,
      missingCount,
      misconceptionCount: response.misconceptions?.length ?? 0,
    })
    if (saved && typeof saved.comprehensionScore === 'number') {
      diagnosisSynced.value = {
        knowledgePointName: saved.knowledgePointName || topicKey,
        comprehensionScore: saved.comprehensionScore,
      }
    }
  } catch {
    // 静默容错，不阻断费曼自检结果呈现
  }
}

async function submit() {
  if (!canSubmit.value) return
  loading.value = true
  error.value = ''
  diagnosisSynced.value = null
  const activeSessionId = feynmanSessionId.value && sessionTopic.value === trimmedTopic.value
    ? feynmanSessionId.value
    : ''
  try {
    const response = await learningApi.evaluateFeynmanExplanation({
      knowledgePoint: trimmedTopic.value,
      studentExplanation: trimmedExplanation.value,
      ...(props.courseId ? { courseId: props.courseId } : {}),
      ...(activeSessionId ? { sessionId: activeSessionId } : {}),
    })
    result.value = response
    const topicKey = response.knowledgePoint || trimmedTopic.value
    if (response.sessionId) {
      feynmanSessionId.value = response.sessionId
      sessionTopic.value = topicKey
    }
    const sameTopicCount = rounds.value.filter(item => item.topic === topicKey).length
    const resolvedRound = typeof response.round === 'number' && response.round > 0 ? response.round : sameTopicCount + 1
    const coveredTotal = Array.isArray(response.cumulativeCoveredPoints) && response.cumulativeCoveredPoints.length > 0
      ? response.cumulativeCoveredPoints.length
      : response.coveredPoints.length
    const newlyCount = Array.isArray(response.newlyCoveredPoints)
      ? response.newlyCoveredPoints.length
      : response.coveredPoints.length
    const missingTotal = typeof response.remainingMissingCount === 'number'
      ? response.remainingMissingCount
      : response.missingTriples.length
    rounds.value.push({
      round: resolvedRound,
      topic: topicKey,
      coveredCount: coveredTotal,
      newlyCoveredCount: newlyCount,
      missingCount: missingTotal,
      misconceptionCount: response.misconceptions.length,
      sessionCompleted: Boolean(response.sessionCompleted),
      followUpQuestion: response.followUpQuestion || '',
      time: new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }),
    })
    void syncDiagnosisRecord(response, topicKey)
  } catch (cause) {
    error.value = apiError(cause, '费曼图谱自检服务或知识检索暂不可用，已保留你的讲解草稿，请稍后重试。')
  } finally {
    loading.value = false
  }
}

async function applyFollowUpRevision() {
  if (!result.value?.followUpQuestion) return
  const cue = `补充回应追问（${result.value.followUpQuestion}）：`
  if (!studentExplanation.value.includes(cue)) {
    studentExplanation.value = studentExplanation.value.trimEnd()
      ? `${studentExplanation.value.trimEnd()}\n\n${cue}`
      : cue
  }
  await nextTick()
  explanationRef.value?.focus()
}

function jumpToGraph(entity: string) {
  emit('open-graph', entity)
  if (!entity) return
  void router.push({
    path: '/knowledge',
    query: {
      entity,
      ...(props.courseId ? { courseId: String(props.courseId) } : {}),
    },
  })
}

const canStartTutee = computed(() =>
  !tuteeLoading.value
  && !tuteeVerifying.value
  && trimmedTopic.value.length > 0
  && trimmedTopic.value.length <= 100,
)

const trimmedTuteeCritique = computed(() => tuteeCritique.value.trim())

const canVerifyTutee = computed(() =>
  !tuteeLoading.value
  && !tuteeVerifying.value
  && Boolean(tuteeChallenge.value?.available && tuteeSessionId.value)
  && trimmedTuteeCritique.value.length >= 4
  && tuteeCritique.value.length <= 2000,
)

async function requestTuteeChallenge(nextRound = false) {
  if (!canStartTutee.value || typeof learningApi?.startFeynmanTuteeChallenge !== 'function') return
  tuteeLoading.value = true
  tuteeError.value = ''
  tuteeVerifyResult.value = null
  tuteeCritique.value = ''
  tuteeHintVisible.value = false
  tuteeQuizResult.value = null
  tuteeQuizError.value = ''
  diagnosisSynced.value = null
  try {
    const res = await learningApi.startFeynmanTuteeChallenge({
      knowledgePoint: trimmedTopic.value,
      ...(nextRound && tuteeSessionId.value ? { sessionId: tuteeSessionId.value } : {}),
      nextRound,
    })
    tuteeChallenge.value = res
    tuteeSessionId.value = res.sessionId || ''
  } catch (cause) {
    tuteeError.value = apiError(cause, '学伴笔记生成或知识图谱检索暂不可用，请稍后重试。')
  } finally {
    tuteeLoading.value = false
  }
}

async function syncTuteeDiagnosisRecord(res: FeynmanTuteeVerifyResponse, topicKey: string) {
  if (typeof learningApi?.recordFeynmanDiagnosis !== 'function') return
  const matchedPoint = points.value.find(
    p => p.graphEntity === topicKey || p.name === topicKey || p.name.includes(topicKey) || topicKey.includes(p.name),
  )
  try {
    const saved = await learningApi.recordFeynmanDiagnosis({
      ...(matchedPoint?.id ? { knowledgePointId: matchedPoint.id } : {}),
      knowledgePointName: topicKey,
      ...(props.courseId ? { courseId: props.courseId } : {}),
      coveredCount: res.coveredCount,
      missingCount: res.missingCount,
      misconceptionCount: res.misconceptionCount,
    })
    if (saved && typeof saved.comprehensionScore === 'number') {
      diagnosisSynced.value = {
        knowledgePointName: saved.knowledgePointName || topicKey,
        comprehensionScore: saved.comprehensionScore,
      }
    }
  } catch {
    // 静默隔离认知画像同步异常
  }
}

async function submitTuteeCritique() {
  if (!canVerifyTutee.value || !tuteeChallenge.value || typeof learningApi?.verifyFeynmanTuteeCritique !== 'function') {
    return
  }
  tuteeVerifying.value = true
  tuteeError.value = ''
  try {
    const topicKey = tuteeChallenge.value.knowledgePoint || trimmedTopic.value
    const res = await learningApi.verifyFeynmanTuteeCritique({
      sessionId: tuteeSessionId.value,
      knowledgePoint: topicKey,
      studentCritique: trimmedTuteeCritique.value,
    })
    tuteeVerifyResult.value = res
    tuteeQuizResult.value = null
    tuteeQuizError.value = ''
    void syncTuteeDiagnosisRecord(res, topicKey)
  } catch (cause) {
    tuteeError.value = apiError(cause, '学伴挑错核验暂不可用，已保留你的纠偏文本，请稍后重试。')
  } finally {
    tuteeVerifying.value = false
  }
}

const activeBeliefGraph = computed<TuteeBeliefEdge[]>(() => {
  if (tuteeVerifyResult.value?.beliefGraph?.length) {
    return tuteeVerifyResult.value.beliefGraph
  }
  return tuteeChallenge.value?.beliefGraph ?? []
})

const activeMasteredEdgeCount = computed(() => {
  if (tuteeVerifyResult.value?.beliefGraph?.length && typeof tuteeVerifyResult.value.masteredEdgeCount === 'number') {
    return tuteeVerifyResult.value.masteredEdgeCount
  }
  if (typeof tuteeChallenge.value?.masteredEdgeCount === 'number') {
    return tuteeChallenge.value.masteredEdgeCount
  }
  return activeBeliefGraph.value.filter(edge => edge.status === 'LEARNED').length
})

const activeTotalEdgeCount = computed(() => {
  if (tuteeVerifyResult.value?.beliefGraph?.length && typeof tuteeVerifyResult.value.totalEdgeCount === 'number') {
    return tuteeVerifyResult.value.totalEdgeCount
  }
  if (typeof tuteeChallenge.value?.totalEdgeCount === 'number') {
    return tuteeChallenge.value.totalEdgeCount
  }
  return activeBeliefGraph.value.length
})

const activeBeliefProgressPct = computed(() => {
  if (!activeTotalEdgeCount.value) return 0
  return Math.min(100, Math.round((activeMasteredEdgeCount.value / activeTotalEdgeCount.value) * 100))
})

function beliefEdgeBadgeLabel(status: TuteeBeliefStatus): string {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return '已点亮'
    case 'MISCONCEIVED':
      return '待纠偏迷思'
    default:
      return '待讲解盲区'
  }
}

function beliefEdgeBadgeClass(status: TuteeBeliefStatus): string {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return 'tutee-belief-badge-learned'
    case 'MISCONCEIVED':
      return 'tutee-belief-badge-misconceived'
    default:
      return 'tutee-belief-badge-untested'
  }
}

function beliefEdgeItemClass(status: TuteeBeliefStatus): string {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return 'tutee-belief-item-learned'
    case 'MISCONCEIVED':
      return 'tutee-belief-item-misconceived'
    default:
      return 'tutee-belief-item-untested'
  }
}

function quizBeliefStatusLabel(status: TuteeBeliefStatus): string {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return '依赖已教会知识'
    case 'MISCONCEIVED':
      return '受未消除迷思误导'
    default:
      return '因尚未讲到而卡壳'
  }
}

function quizBeliefStatusClass(status: TuteeBeliefStatus): string {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return 'tutee-quiz-belief-learned'
    case 'MISCONCEIVED':
      return 'tutee-quiz-belief-misconceived'
    default:
      return 'tutee-quiz-belief-untested'
  }
}

async function applyTeachingHelperPrompt(promptText: string) {
  const snippet = promptText.trim()
  if (!snippet) return
  if (!tuteeCritique.value.includes(snippet)) {
    tuteeCritique.value = tuteeCritique.value.trimEnd()
      ? `${tuteeCritique.value.trimEnd()}；${snippet}`
      : snippet
  }
  await nextTick()
  tuteeCritiqueRef.value?.focus()
}

async function applyTuteeFollowUpThought(question: string) {
  const cue = `补充回应深层追问（${question}）：`
  if (!tuteeCritique.value.includes(cue)) {
    tuteeCritique.value = tuteeCritique.value.trimEnd()
      ? `${tuteeCritique.value.trimEnd()}\n${cue}`
      : cue
  }
  await nextTick()
  tuteeCritiqueRef.value?.focus()
}

async function startTuteeQuiz() {
  if (
    tuteeQuizLoading.value
    || tuteeLoading.value
    || tuteeVerifying.value
    || !tuteeSessionId.value
    || typeof learningApi?.runFeynmanTuteeQuiz !== 'function'
  ) {
    return
  }
  tuteeQuizLoading.value = true
  tuteeQuizError.value = ''
  try {
    const topicKey = tuteeChallenge.value?.knowledgePoint || trimmedTopic.value
    tuteeQuizResult.value = await learningApi.runFeynmanTuteeQuiz({
      sessionId: tuteeSessionId.value,
      knowledgePoint: topicKey,
    })
  } catch (cause) {
    tuteeQuizError.value = apiError(cause, '学伴随堂小测生成暂不可用，请稍后重试。')
  } finally {
    tuteeQuizLoading.value = false
  }
}

async function continueTeachingFromQuiz() {
  if (tuteeVerifyResult.value?.conceptRepaired && tuteeVerifyResult.value?.canTryAnotherFlaw) {
    await requestTuteeChallenge(true)
    return
  }
  await nextTick()
  tuteeCritiqueRef.value?.focus()
}
</script>

<template>
  <section class="feynman-scroll" aria-label="费曼以教促学自检区" data-testid="feynman-panel">
    <div class="feynman-shell">
      <header class="feynman-hero">
        <div class="feynman-hero-badge">
          <GraduationCap :size="15" aria-hidden="true" />
          <span>费曼学习法 · 图谱对照自检</span>
        </div>
        <h1 class="feynman-title">费曼“以教促学”自检</h1>
        <p class="section-description">
          请尝试用自己的话向初学者解释该概念的核心定义、作用与关联关系；系统将对照课程知识图谱三元组反馈已覆盖要点与遗漏关联。
        </p>
        <div v-if="referenceExcerpt" class="feynman-reference-box" data-testid="feynman-reference-excerpt">
          <small>课程阅读参考摘录：</small>
          <p>{{ referenceExcerpt }}</p>
        </div>
        <div class="feynman-mode-switcher" role="tablist" aria-label="费曼学习互动模式">
          <button
            type="button"
            role="tab"
            class="feynman-mode-btn"
            :class="{ active: feynmanMode === 'examiner' }"
            :aria-selected="feynmanMode === 'examiner'"
            data-testid="feynman-mode-examiner"
            @click="feynmanMode = 'examiner'"
          >
            自由主讲（考官挑漏）
          </button>
          <button
            type="button"
            role="tab"
            class="feynman-mode-btn"
            :class="{ active: feynmanMode === 'tutee' }"
            :aria-selected="feynmanMode === 'tutee'"
            data-testid="feynman-mode-tutee"
            @click="feynmanMode = 'tutee'"
          >
            给学伴挑错（迷思纠偏）
          </button>
        </div>
      </header>

      <template v-if="feynmanMode === 'examiner'">
      <form class="feynman-form-surface" @submit.prevent="submit">
        <div class="feynman-field-row">
          <label class="feynman-field-label" for="feynman-topic-input">目标知识点</label>
          <input
            id="feynman-topic-input"
            v-model="knowledgePoint"
            type="text"
            class="feynman-topic-input"
            maxlength="100"
            list="feynman-topic-suggestions"
            placeholder="输入或点击选择知识点，如：黑盒测试、SpringBoot、动态规划"
            data-testid="feynman-topic-input"
          />
          <datalist id="feynman-topic-suggestions">
            <option v-for="point in points" :key="point.id" :value="point.graphEntity || point.name">
              {{ point.name }}
            </option>
          </datalist>
          <div v-if="topicOptions.length" v-squash-track="{ itemSelector: '.feynman-chip-btn', variant: 'surface' }" v-floating-dock="{ itemSelector: '.feynman-chip-btn', variant: 'pill' }" class="feynman-topic-chips" aria-label="课程知识点快选">
            <button
              v-for="point in topicOptions"
              :key="point.id"
              type="button"
              class="feynman-chip-btn"
              :class="{ active: trimmedTopic === (point.graphEntity || point.name) }"
              :disabled="loading"
              @click="selectQuickTopic(point)"
            >
              <span class="dock-label">{{ point.name }}</span>
            </button>
          </div>
          <span v-else-if="pointsLoading" class="feynman-subhint">正在加载课程知识点列表…</span>
        </div>

        <div class="feynman-field-row">
          <label class="feynman-field-label" for="feynman-explanation-input">
            用自己的话向初学者解释（Ctrl/Cmd + Enter 提交）
          </label>
          <textarea
            id="feynman-explanation-input"
            ref="explanationRef"
            v-model="studentExplanation"
            class="feynman-textarea"
            rows="5"
            maxlength="2000"
            placeholder="例如：黑盒测试的核心在于不依赖内部源码实现，直接依据需求规格与外部接口设计等价类和边界值用例，重点验证正常路径与异常边界行为..."
            data-testid="feynman-explanation-input"
            @compositionstart="isComposing = true"
            @compositionend="isComposing = false"
            @keydown="onKeydown"
          ></textarea>
        </div>

        <div class="feynman-form-footer">
          <span class="feynman-char-count" :class="{ 'is-ready': trimmedLength >= 10 }">
            {{ trimmedLength }} / 2000 字（{{ trimmedLength >= 10 ? '已达自检字数要求' : '至少需输入 10 个有效字符' }}）
          </span>
          <div class="feynman-form-actions">
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="feynman-clear-btn"
              :disabled="loading || (!studentExplanation && !result)"
              @click="clearForm"
            >
              <Trash2 :size="14" aria-hidden="true" />
              <span>清空</span>
            </button>
            <button
              type="submit"
              class="button button-dark button-small"
              data-testid="feynman-submit-btn"
              :disabled="!canSubmit"
            >
              <SendHorizontal :size="14" aria-hidden="true" />
              <span>{{ loading ? '正在对照图谱评估…' : '开始图谱自检' }}</span>
            </button>
          </div>
        </div>
      </form>

      <div v-if="error" class="inline-notice" role="alert" data-testid="feynman-error">
        <CircleAlert :size="16" aria-hidden="true" />
        <span>{{ error }}</span>
        <button type="button" class="text-button" :disabled="!canSubmit" @click="submit">重试</button>
      </div>

      <RealProgressBar
        :visible="loading"
        mode="indeterminate"
        size="compact"
        :show-percentage="false"
        :label="`正在只读检索「${trimmedTopic}」课程知识图谱并生成诊断…`"
        detail="黑盒语义评估中，完成后将自动展开图谱对照反馈"
        data-testid="feynman-loading"
      />

      <section v-if="result" class="feynman-report" aria-label="费曼自检诊断结果" data-testid="feynman-result">
        <div class="feynman-report-head">
          <div class="feynman-report-title-group">
            <h2>图谱对照自检反馈 · {{ result.knowledgePoint }}</h2>
            <span class="feynman-round-badge" data-testid="feynman-round-badge">
              第 {{ currentRoundNumber }} 轮对照
            </span>
            <span v-if="isConverged" class="feynman-converged-badge" data-testid="feynman-converged-badge">
              已达成收敛
            </span>
          </div>
          <div class="feynman-report-actions">
            <button
              type="button"
              class="text-button"
              data-testid="feynman-reset-session-btn"
              :disabled="loading || resettingSession"
              @click="resetCurrentSession(true)"
            >
              <RotateCcw :size="14" aria-hidden="true" />
              <span>{{ resettingSession ? '正在重置…' : '重新开始本概念自检' }}</span>
            </button>
            <button
              type="button"
              class="text-button"
              @click="jumpToGraph(result.knowledgePoint)"
            >
              <Network :size="14" aria-hidden="true" />
              <span>在图谱中查看</span>
            </button>
          </div>
        </div>

        <div class="feynman-convergence-bar" data-testid="feynman-convergence-summary">
          <span>累计已覆盖要点 {{ displayCoveredPoints.length }} 项</span>
          <span>剩余遗漏图谱关联 {{ displayMissingCount }} 项</span>
          <span v-if="currentRoundNumber > 1 && newlyCoveredCount > 0" class="feynman-delta-pill">
            本轮新补齐 +{{ newlyCoveredCount }}
          </span>
          <span v-else-if="isConverged" class="feynman-delta-pill">
            当前图谱关联已全部覆盖
          </span>
        </div>

        <details
          v-if="currentTopicRounds.length"
          class="feynman-rounds-bar"
          data-testid="feynman-rounds-history"
        >
          <summary class="feynman-rounds-summary">
            <span class="feynman-rounds-label">历史轮次演进记录（{{ currentTopicRounds.length }} 轮）</span>
            <span v-if="roundDelta" class="feynman-round-delta">
              较第 {{ roundDelta.prevRound }} 轮：累计覆盖 {{ roundDelta.coveredDiff >= 0 ? `+${roundDelta.coveredDiff}` : roundDelta.coveredDiff }} · 遗漏 {{ roundDelta.missingDiff >= 0 ? `+${roundDelta.missingDiff}` : roundDelta.missingDiff }}
            </span>
            <ChevronDown :size="14" class="feynman-rounds-chevron" aria-hidden="true" />
          </summary>
          <div class="feynman-rounds-timeline">
            <div
              v-for="item in currentTopicRounds"
              :key="item.round"
              class="feynman-round-item"
              data-testid="feynman-round-item"
            >
              <div class="feynman-round-item-head">
                <span class="feynman-round-chip">
                  第 {{ item.round }} 轮（{{ item.time }}）：累计覆盖 {{ item.coveredCount }} · 遗漏 {{ item.missingCount }}
                </span>
                <span v-if="item.round > 1 && item.newlyCoveredCount > 0" class="feynman-new-badge">
                  本轮新增 +{{ item.newlyCoveredCount }}
                </span>
              </div>
              <p v-if="item.followUpQuestion" class="feynman-round-followup">
                追问焦点：{{ item.followUpQuestion }}
              </p>
            </div>
          </div>
        </details>

        <div class="feynman-grid">
          <article class="feynman-section-card" data-testid="feynman-covered">
            <h3>
              <CircleCheck :size="15" aria-hidden="true" />
              <span>已覆盖要点</span>
            </h3>
            <ul v-if="displayCoveredPoints.length" class="feynman-bullet-list">
              <li v-for="(point, idx) in displayCoveredPoints" :key="idx">
                <span>{{ point }}</span>
                <span
                  v-if="currentRoundNumber > 1 && newlyCoveredLookup.has(point.trim())"
                  class="feynman-new-badge"
                  data-testid="feynman-new-point-badge"
                >
                  本轮新增
                </span>
              </li>
            </ul>
            <p v-else class="feynman-empty-note">暂无明确匹配到图谱三元组的要点，建议结合核心定义再梳理一遍。</p>
          </article>

          <article class="feynman-section-card" data-testid="feynman-missing">
            <h3>
              <CircleAlert :size="15" aria-hidden="true" />
              <span>遗漏的图谱关联</span>
            </h3>
            <div v-if="missingRemediations.length" class="feynman-missing-list">
              <div
                v-for="(plan, idx) in missingRemediations"
                :key="`${idx}-${plan.triple.subject}-${plan.triple.predicate}-${plan.triple.object}`"
                class="feynman-missing-item"
              >
                <button
                  type="button"
                  class="feynman-triple-jump"
                  @click="jumpToGraph(plan.graphTarget)"
                >
                  <span class="feynman-triple-text">
                    <strong>{{ plan.triple.subject }}</strong> — {{ plan.triple.predicate }} — {{ plan.triple.object }}
                  </span>
                  <ArrowRight :size="14" aria-hidden="true" />
                </button>
                <div class="feynman-remediation-links" data-testid="feynman-remediation-links">
                  <RouterLink
                    v-if="plan.practiceTarget"
                    :to="plan.practiceTarget"
                    class="remediation-link-pill"
                    data-testid="feynman-remediate-practice"
                  >
                    <CheckSquare :size="12" aria-hidden="true" />
                    <span>练「{{ plan.matchedPoint?.name }}」</span>
                  </RouterLink>
                  <RouterLink
                    v-if="plan.courseTarget"
                    :to="plan.courseTarget"
                    class="remediation-link-pill"
                    data-testid="feynman-remediate-course"
                  >
                    <BookOpen :size="12" aria-hidden="true" />
                    <span>回看课程小节</span>
                  </RouterLink>
                  <RouterLink
                    :to="plan.flashcardsTarget"
                    class="remediation-link-pill"
                    data-testid="feynman-remediate-flashcard"
                  >
                    <Layers :size="12" aria-hidden="true" />
                    <span>复习闪卡</span>
                  </RouterLink>
                </div>
              </div>
            </div>
            <p v-else class="feynman-empty-note">本次未发现明显遗漏的检索图谱关联。</p>
          </article>
        </div>

        <article class="feynman-section-card" data-testid="feynman-misconceptions">
          <h3>
            <Sparkles :size="15" aria-hidden="true" />
            <span>易混纠偏与补充提示</span>
          </h3>
          <div v-if="result.misconceptions.length" class="feynman-markdown-list">
            <MarkdownContent
              v-for="(item, idx) in result.misconceptions"
              :key="idx"
              :content="item"
            />
          </div>
          <p v-else class="feynman-empty-note">暂未发现明显的术语混淆或概念偏差。</p>
        </article>

        <article class="feynman-followup-card" data-testid="feynman-followup">
          <div class="feynman-followup-copy">
            <span class="eyebrow">启发式追问</span>
            <p>{{ result.followUpQuestion }}</p>
          </div>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="feynman-refine-btn"
            @click="applyFollowUpRevision"
          >
            <RotateCcw :size="14" aria-hidden="true" />
            <span>基于追问继续完善讲解</span>
          </button>
        </article>

        <details
          v-if="result.evidenceTriples.length"
          class="evidence-block"
          data-testid="feynman-evidence-details"
        >
          <summary class="evidence-capsule-summary">
            <Database :size="14" class="evidence-capsule-icon" />
            <span class="evidence-capsule-label">本次对照的 {{ result.evidenceTriples.length }} 条真实图谱证据</span>
            <ChevronDown :size="14" class="evidence-chevron" />
          </summary>
          <div class="evidence-panel">
            <div class="evidence-triple-list">
              <div
                v-for="(triple, idx) in result.evidenceTriples"
                :key="`${idx}-${triple.subject}-${triple.object}`"
                class="evidence-triple"
              >
                <span class="evidence-index-badge">[{{ idx + 1 }}]</span>
                <button
                  type="button"
                  class="triple-subject-link"
                  @click="jumpToGraph(triple.subject)"
                >
                  {{ triple.subject }}
                </button>
                <i class="triple-predicate">— {{ triple.predicate }} —</i>
                <span class="triple-object">{{ triple.object }}</span>
              </div>
            </div>
          </div>
        </details>

        <div v-if="diagnosisSynced" class="feynman-diagnosis-sync" data-testid="feynman-diagnosis-synced">
          <span>
            <CircleCheck :size="14" aria-hidden="true" />
            本次概念复述理解分（{{ Math.round(diagnosisSynced.comprehensionScore) }}%）已同步至「{{ diagnosisSynced.knowledgePointName }}」个人认知诊断画像
          </span>
          <RouterLink class="feynman-sync-link" to="/recommendations">
            查看导学路径 <ArrowRight :size="13" aria-hidden="true" />
          </RouterLink>
        </div>

        <p class="feynman-disclaimer" data-testid="feynman-disclaimer">
          基于当前课程知识图谱三元组对照生成的辅助自检建议，仅供学习参考，不作为正式成绩评定。
        </p>
      </section>
      </template>

      <section v-else class="feynman-tutee-stack" aria-label="给学伴挑错迷思纠偏区" data-testid="feynman-tutee-panel">
        <div class="feynman-form-surface">
          <div class="feynman-field-row">
            <label class="feynman-field-label" for="feynman-tutee-topic-input">目标知识点</label>
            <input
              id="feynman-tutee-topic-input"
              v-model="knowledgePoint"
              type="text"
              class="feynman-topic-input"
              maxlength="100"
              list="feynman-topic-suggestions"
              placeholder="输入或选择知识点，让迷糊学伴先讲一段供你挑错"
              data-testid="feynman-tutee-topic-input"
            />
            <div v-if="topicOptions.length" class="feynman-topic-chips" aria-label="课程知识点快选">
              <button
                v-for="point in topicOptions"
                :key="point.id"
                type="button"
                class="feynman-chip-btn"
                :class="{ active: trimmedTopic === (point.graphEntity || point.name) }"
                :disabled="tuteeLoading || tuteeVerifying"
                @click="selectQuickTopic(point)"
              >
                <span>{{ point.name }}</span>
              </button>
            </div>
          </div>

          <div class="feynman-form-footer">
            <span class="feynman-subhint">学伴将基于真实图谱三元组混入一处典型认知破绽，请找出错误并指出正确关系。</span>
            <button
              type="button"
              class="button button-dark button-small"
              data-testid="feynman-tutee-start-btn"
              :disabled="!canStartTutee"
              @click="requestTuteeChallenge(Boolean(tuteeChallenge?.available))"
            >
              <Sparkles :size="14" aria-hidden="true" />
              <span>{{ tuteeLoading ? '学伴正在整理笔记…' : (tuteeChallenge?.available ? '换一处迷思再挑' : '让学伴先讲一段') }}</span>
            </button>
          </div>
        </div>

        <div v-if="tuteeError" class="inline-notice" role="alert" data-testid="feynman-tutee-error">
          <CircleAlert :size="16" aria-hidden="true" />
          <span>{{ tuteeError }}</span>
        </div>

        <RealProgressBar
          :visible="showTuteeProgress"
          mode="indeterminate"
          size="compact"
          :show-percentage="false"
          :label="tuteeLoading ? `正在检索「${trimmedTopic}」图谱证据生成学伴笔记…` : (tuteeQuizLoading ? '学伴正在基于当前已学心智信念独立作答…' : '正在核验你的挑错与关系修复…')"
          detail="对照课程知识图谱权威三元组判定中"
        />

        <article
          v-if="activeBeliefGraph.length"
          class="tutee-belief-card"
          data-testid="tutee-belief-graph"
        >
          <div class="tutee-belief-head">
            <strong class="tutee-belief-title">
              <Network :size="15" aria-hidden="true" />
              <span>学伴心智信念子图</span>
            </strong>
            <span class="tutee-belief-progress-meta">
              已教会点亮 {{ activeMasteredEdgeCount }} / {{ activeTotalEdgeCount }} 条概念关联
            </span>
          </div>
          <div class="tutee-belief-bar" aria-hidden="true">
            <i class="tutee-belief-bar-fill" :style="{ width: `${activeBeliefProgressPct}%` }"></i>
          </div>
          <div class="tutee-belief-list">
            <div
              v-for="edge in activeBeliefGraph"
              :key="edge.key"
              class="tutee-belief-item"
              :class="beliefEdgeItemClass(edge.status)"
            >
              <div class="tutee-belief-item-top">
                <span class="tutee-belief-triple">
                  <strong>{{ edge.subject }}</strong> — {{ edge.predicate }} → <strong>{{ edge.object }}</strong>
                </span>
                <span class="tutee-belief-badge" :class="beliefEdgeBadgeClass(edge.status)">
                  {{ beliefEdgeBadgeLabel(edge.status) }}
                </span>
              </div>
              <p class="tutee-belief-claim">「{{ edge.currentClaim }}」</p>
            </div>
          </div>
        </article>

        <article
          v-if="tuteeChallenge"
          class="feynman-tutee-card"
          data-testid="feynman-tutee-note"
        >
          <div class="feynman-tutee-card-head">
            <strong>同辈学伴的复习笔记 · 第 {{ tuteeChallenge.round }} 轮</strong>
            <button
              v-if="tuteeChallenge.available && tuteeChallenge.hintPrompt"
              type="button"
              class="text-button"
              data-testid="feynman-tutee-hint-btn"
              @click="tuteeHintVisible = !tuteeHintVisible"
            >
              {{ tuteeHintVisible ? '收起线索' : '查看非剧透线索' }}
            </button>
          </div>
          <p class="feynman-tutee-quote">{{ tuteeChallenge.tuteeNote }}</p>
          <p class="feynman-tutee-question">{{ tuteeChallenge.tuteeQuestion }}</p>
          <p v-if="tuteeHintVisible && tuteeChallenge.hintPrompt" class="feynman-tutee-hint">
            {{ tuteeChallenge.hintPrompt }}
          </p>

          <div v-if="tuteeChallenge.available" class="feynman-field-row">
            <label class="feynman-field-label" for="feynman-tutee-critique-input">
              指出学伴哪里记错了，并写出正确的概念关系
            </label>
            <textarea
              id="feynman-tutee-critique-input"
              ref="tuteeCritiqueRef"
              v-model="tuteeCritique"
              class="feynman-textarea"
              rows="4"
              maxlength="2000"
              placeholder="例如：这里先后方向颠倒了，并不是 B 输出 A，而是 A 阶段产出 B……"
              data-testid="feynman-tutee-critique-input"
            ></textarea>
            <div class="feynman-form-footer">
              <span class="feynman-char-count" :class="{ 'is-ready': trimmedTuteeCritique.length >= 4 }">
                {{ trimmedTuteeCritique.length }} / 2000 字
              </span>
              <button
                type="button"
                class="button button-dark button-small"
                data-testid="feynman-tutee-verify-btn"
                :disabled="!canVerifyTutee"
                @click="submitTuteeCritique"
              >
                <SendHorizontal :size="14" aria-hidden="true" />
                <span>{{ tuteeVerifying ? '核验中…' : '提交挑错与修复' }}</span>
              </button>
            </div>
          </div>
        </article>

        <article
          v-if="tuteeVerifyResult"
          class="feynman-tutee-result"
          data-testid="feynman-tutee-verify-result"
        >
          <div class="feynman-tutee-badges">
            <span class="feynman-tutee-pill" :class="tuteeVerifyResult.errorDetected ? 'is-ok' : 'is-warn'">
              {{ tuteeVerifyResult.errorDetected ? '破绽已识破' : '未识破破绽' }}
            </span>
            <span class="feynman-tutee-pill" :class="tuteeVerifyResult.conceptRepaired ? 'is-ok' : 'is-warn'">
              {{ tuteeVerifyResult.conceptRepaired ? '关系已修复' : '待补齐正确关系' }}
            </span>
            <span class="feynman-tutee-pill is-neutral">
              迷思类型：{{ tuteeVerifyResult.flawTypeLabel }}
            </span>
            <span class="feynman-tutee-pill is-neutral">
              纠偏理解分：{{ Math.round(tuteeVerifyResult.comprehensionScore) }}%
            </span>
          </div>
          <p class="feynman-tutee-reply">{{ tuteeVerifyResult.tuteeReply }}</p>
          <p class="feynman-tutee-diag">{{ tuteeVerifyResult.diagnosticFeedback }}</p>
          <div class="feynman-tutee-truth">
            <span>课程图谱权威证据：</span>
            <button
              type="button"
              class="feynman-triple-jump"
              @click="jumpToGraph(tuteeVerifyResult.groundTruthTriple.subject)"
            >
              <strong>{{ tuteeVerifyResult.groundTruthTriple.subject }} — {{ tuteeVerifyResult.groundTruthTriple.predicate }} → {{ tuteeVerifyResult.groundTruthTriple.object }}</strong>
              <ArrowRight :size="14" aria-hidden="true" />
            </button>
          </div>
          <div v-if="diagnosisSynced" class="feynman-diagnosis-sync" data-testid="feynman-diagnosis-synced">
            <span>
              <CircleCheck :size="14" aria-hidden="true" />
              本次迷思纠偏理解分（{{ Math.round(diagnosisSynced.comprehensionScore) }}%）已同步至「{{ diagnosisSynced.knowledgePointName }}」个人认知诊断画像
            </span>
            <RouterLink class="feynman-sync-link" to="/recommendations">
              查看导学路径 <ArrowRight :size="13" aria-hidden="true" />
            </RouterLink>
          </div>
        </article>

        <article
          v-if="tuteeVerifyResult && (tuteeVerifyResult.teachingHelper || tuteeVerifyResult.followUpThoughtQuestion)"
          class="tutee-helper-card"
          data-testid="tutee-teaching-helper"
        >
          <template v-if="tuteeVerifyResult.teachingHelper">
            <div class="tutee-helper-head">
              <strong>教学法督导反馈</strong>
              <span
                class="tutee-helper-badge"
                :class="tuteeVerifyResult.teachingHelper.tone === 'positive' ? 'tutee-helper-badge-positive' : 'tutee-helper-badge-warning'"
              >
                {{ tuteeVerifyResult.teachingHelper.patternLabel }}
              </span>
            </div>
            <p class="tutee-helper-guidance">{{ tuteeVerifyResult.teachingHelper.guidance }}</p>
            <div v-if="tuteeVerifyResult.teachingHelper.suggestedPrompts?.length" class="tutee-helper-chips">
              <button
                v-for="(promptItem, pIdx) in tuteeVerifyResult.teachingHelper.suggestedPrompts"
                :key="pIdx"
                type="button"
                class="tutee-helper-chip"
                :data-testid="`tutee-helper-prompt-${pIdx}`"
                @click="applyTeachingHelperPrompt(promptItem)"
              >
                <span>+ {{ promptItem }}</span>
              </button>
            </div>
          </template>
          <div v-if="tuteeVerifyResult.followUpThoughtQuestion" class="tutee-helper-followup">
            <div>
              <span class="eyebrow">苏格拉底延伸追问</span>
              <p>{{ tuteeVerifyResult.followUpThoughtQuestion }}</p>
            </div>
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="tutee-followup-fill-btn"
              @click="applyTuteeFollowUpThought(tuteeVerifyResult.followUpThoughtQuestion)"
            >
              围绕追问补充讲解
            </button>
          </div>
        </article>

        <div
          v-if="tuteeChallenge?.available && tuteeSessionId"
          class="tutee-quiz-trigger-bar"
        >
          <div class="tutee-quiz-trigger-copy">
            <strong>检验教学成效 · 派学伴参加随堂小测</strong>
            <small>学伴仅凭当前已点亮的心智信念独立完成 3 道概念辨析题，未教透的迷思或盲区将如实暴露。</small>
          </div>
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="tuteeQuizLoading || tuteeLoading || tuteeVerifying"
            data-testid="tutee-start-quiz-btn"
            @click="startTuteeQuiz"
          >
            <GraduationCap :size="14" aria-hidden="true" />
            <span>{{ tuteeQuizLoading ? '学伴正在独立作答…' : '派学伴参加随堂小测' }}</span>
          </button>
        </div>

        <div v-if="tuteeQuizError" class="inline-notice" role="alert" data-testid="tutee-quiz-error">
          <CircleAlert :size="16" aria-hidden="true" />
          <span>{{ tuteeQuizError }}</span>
        </div>

        <article
          v-if="tuteeQuizResult"
          class="tutee-quiz-card"
          data-testid="tutee-quiz-panel"
        >
          <div class="tutee-quiz-head">
            <strong>学伴独立随堂小测成绩单 · {{ tuteeQuizResult.knowledgePoint }}</strong>
            <span
              class="tutee-quiz-score-pill"
              :class="tuteeQuizResult.allPassed ? 'tutee-quiz-score-pass' : 'tutee-quiz-score-gap'"
            >
              答对 {{ tuteeQuizResult.correctCount }} / {{ tuteeQuizResult.totalQuestions }} 题（{{ tuteeQuizResult.masteryScorePercent }}%）
            </span>
          </div>
          <p class="tutee-quiz-summary">{{ tuteeQuizResult.summaryText }}</p>

          <div class="tutee-quiz-list">
            <div
              v-for="qItem in tuteeQuizResult.items"
              :key="qItem.index"
              class="tutee-quiz-item"
              :data-testid="`tutee-quiz-item-${qItem.index}`"
            >
              <div class="tutee-quiz-item-head">
                <strong>第 {{ qItem.index }} 题 · {{ qItem.targetRelationLabel }}</strong>
                <div class="feynman-tutee-badges">
                  <span
                    class="tutee-quiz-verdict"
                    :class="qItem.tuteeCorrect ? 'tutee-quiz-verdict-ok' : 'tutee-quiz-verdict-err'"
                  >
                    {{ qItem.tuteeCorrect ? '学伴答对' : '学伴答错' }}
                  </span>
                  <span class="tutee-quiz-belief" :class="quizBeliefStatusClass(qItem.beliefStatusUsed)">
                    {{ quizBeliefStatusLabel(qItem.beliefStatusUsed) }}
                  </span>
                </div>
              </div>
              <p class="tutee-quiz-stem">{{ qItem.stem }}</p>
              <ul class="tutee-quiz-options">
                <li
                  v-for="opt in qItem.options"
                  :key="opt.key"
                  class="tutee-quiz-option"
                  :class="{
                    'tutee-quiz-option-picked': opt.key === qItem.tuteeSelectedKey,
                    'tutee-quiz-option-picked-ok': opt.key === qItem.tuteeSelectedKey && qItem.tuteeCorrect,
                    'tutee-quiz-option-picked-err': opt.key === qItem.tuteeSelectedKey && !qItem.tuteeCorrect,
                  }"
                >
                  <strong>{{ opt.key }}.</strong>
                  <span>{{ opt.text }}</span>
                  <small v-if="opt.key === qItem.tuteeSelectedKey">（学伴选择）</small>
                </li>
              </ul>
              <p class="tutee-quiz-reasoning">学伴心声：「{{ qItem.tuteeReasoning }}」</p>
              <p v-if="!qItem.tuteeCorrect && qItem.remediationTip" class="tutee-quiz-tip">
                改进指引：{{ qItem.remediationTip }}
              </p>
            </div>
          </div>

          <div v-if="!tuteeQuizResult.allPassed" class="tutee-quiz-remediate-bar">
            <span>学伴仍有未消解的迷思或未讲到的关联盲区，请回到纠偏区补充原理解释后再测。</span>
            <button
              type="button"
              class="button button-dark button-small"
              data-testid="tutee-quiz-continue-teach-btn"
              @click="continueTeachingFromQuiz"
            >
              继续教学伴补齐薄弱关联
            </button>
          </div>
        </article>
      </section>
    </div>
  </section>
</template>

<style scoped>
.feynman-scroll {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 24px 36px;
}

.feynman-shell {
  width: 100%;
  max-width: 780px;
  min-width: 0;
  margin: 0 auto;
  display: grid;
  gap: 16px;
}

.feynman-hero {
  display: grid;
  gap: 6px;
}

.feynman-hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  width: max-content;
  padding: 4px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.feynman-title {
  margin: 0;
  font-size: 20px;
  line-height: 1.3;
  color: var(--text);
}

.feynman-mode-switcher {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  width: max-content;
  max-width: 100%;
  padding: 4px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
}

.feynman-mode-btn {
  min-height: 30px;
  padding: 4px 14px;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-pill);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 160ms ease, color 160ms ease, border-color 160ms ease;
}

.feynman-mode-btn.active {
  color: var(--accent-strong);
  background: var(--surface);
  border-color: var(--border-default);
}

.feynman-tutee-stack {
  display: grid;
  gap: 16px;
}

.feynman-tutee-card,
.feynman-tutee-result {
  display: grid;
  gap: 12px;
  padding: var(--card-padding);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.feynman-tutee-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 14px;
  color: var(--text);
}

.feynman-tutee-quote {
  margin: 0;
  padding: 10px 12px;
  color: var(--text);
  background: var(--surface);
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-sm);
  font-size: 14px;
  line-height: 1.6;
}

.feynman-tutee-question,
.feynman-tutee-reply,
.feynman-tutee-diag {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--text-muted);
}

.feynman-tutee-hint {
  margin: 0;
  padding: 8px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-sm);
  font-size: 12px;
  line-height: 1.5;
}

.feynman-tutee-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.feynman-tutee-pill {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.feynman-tutee-pill.is-ok {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.feynman-tutee-pill.is-warn {
  color: var(--warning);
  background: color-mix(in srgb, var(--warning) 14%, var(--surface));
}

.feynman-tutee-pill.is-neutral {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.feynman-tutee-truth {
  display: grid;
  gap: 6px;
  font-size: 12px;
  color: var(--text-muted);
}

.tutee-belief-card,
.tutee-helper-card,
.tutee-quiz-card {
  display: grid;
  gap: 12px;
  padding: var(--card-padding);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.tutee-belief-head,
.tutee-helper-head,
.tutee-quiz-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.tutee-belief-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: 14px;
}

.tutee-belief-progress-meta {
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutee-belief-bar {
  height: 6px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.tutee-belief-bar-fill {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
  transition: width 320ms var(--ease-out-expo);
}

.tutee-belief-list,
.tutee-quiz-list {
  display: grid;
  gap: 10px;
}

.tutee-belief-item {
  display: grid;
  gap: 6px;
  padding: 10px 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutee-belief-item-learned {
  border-color: color-mix(in srgb, var(--accent) 36%, var(--border-soft));
}

.tutee-belief-item-misconceived {
  border-color: color-mix(in srgb, var(--warning) 42%, var(--border-soft));
}

.tutee-belief-item-untested {
  border-style: dashed;
}

.tutee-belief-item-top,
.tutee-quiz-item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.tutee-belief-triple {
  color: var(--text);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.tutee-belief-badge,
.tutee-helper-badge,
.tutee-quiz-score-pill,
.tutee-quiz-verdict,
.tutee-quiz-belief {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutee-belief-badge-learned,
.tutee-helper-badge-positive,
.tutee-quiz-score-pass,
.tutee-quiz-verdict-ok,
.tutee-quiz-belief-learned {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutee-belief-badge-misconceived,
.tutee-helper-badge-warning,
.tutee-quiz-score-gap,
.tutee-quiz-belief-misconceived {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.tutee-belief-badge-untested,
.tutee-quiz-belief-untested {
  color: var(--text-muted);
  background: var(--surface-tint);
}

.tutee-quiz-verdict-err {
  color: var(--danger);
  background: var(--danger-soft);
}

.tutee-belief-claim {
  margin: 0;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.55;
}

.tutee-helper-guidance,
.tutee-quiz-summary {
  margin: 0;
  color: var(--text-muted);
  font-size: 13px;
  line-height: 1.6;
}

.tutee-helper-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.tutee-helper-chip {
  display: inline-flex;
  align-items: center;
  padding: 5px 12px;
  color: var(--accent-strong);
  background: var(--surface);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
  text-align: left;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion);
}

.tutee-helper-chip:hover {
  background: var(--accent-soft);
}

.tutee-helper-followup {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 14px;
  padding: 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutee-helper-followup p {
  margin: 2px 0 0;
  color: var(--text);
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
}

.tutee-quiz-trigger-bar,
.tutee-quiz-remediate-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-md);
}

.tutee-quiz-trigger-copy {
  display: grid;
  gap: 3px;
  min-width: 0;
  flex: 1 1 260px;
}

.tutee-quiz-trigger-copy strong {
  color: var(--text);
  font-size: 13px;
}

.tutee-quiz-trigger-copy small,
.tutee-quiz-remediate-bar span {
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.5;
}

.tutee-quiz-item {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutee-quiz-item-head strong {
  color: var(--text);
  font-size: 13px;
}

.tutee-quiz-stem {
  margin: 0;
  color: var(--text);
  font-size: 14px;
  font-weight: 600;
  line-height: 1.55;
}

.tutee-quiz-options {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 6px;
}

.tutee-quiz-option {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: 13px;
}

.tutee-quiz-option-picked {
  font-weight: 600;
  color: var(--text);
}

.tutee-quiz-option-picked-ok {
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 36%, transparent);
  color: var(--accent-strong);
}

.tutee-quiz-option-picked-err {
  background: var(--warning-soft);
  border-color: color-mix(in srgb, var(--warning) 36%, transparent);
  color: var(--warning-strong);
}

.tutee-quiz-reasoning,
.tutee-quiz-tip {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
}

.tutee-quiz-reasoning {
  color: var(--text-muted);
}

.tutee-quiz-tip {
  padding: 6px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-xs);
}

.feynman-form-surface {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.feynman-field-row {
  display: grid;
  gap: 8px;
}

.feynman-field-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.feynman-topic-input,
.feynman-textarea {
  width: 100%;
  padding: 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: 14px;
  line-height: 1.6;
}

.feynman-topic-input {
  min-height: 40px;
}

.feynman-textarea {
  resize: vertical;
  min-height: 120px;
}

.feynman-topic-input:focus,
.feynman-textarea:focus {
  outline: none;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
}

.feynman-topic-chips {
  display: flex;
  flex-wrap: nowrap;
  gap: 6px;
  padding: 12px 6px 8px;
  margin: -12px -6px;
  overflow-x: auto;
  scrollbar-width: none;
}

.feynman-chip-btn {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: 12px;
  cursor: pointer;
}

.feynman-chip-btn:hover:not(:disabled) {
  color: var(--dock-selected-text);
  border-color: var(--dock-selected-border);
}

.feynman-chip-btn.active {
  color: var(--dock-selected-text);
  background: var(--dock-selected-bg);
  border-color: var(--dock-selected-border);
  font-weight: 600;
}

.feynman-subhint {
  color: var(--text-muted);
  font-size: 12px;
}

.feynman-form-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
}

.feynman-char-count {
  color: var(--text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.feynman-char-count.is-ready {
  color: var(--accent-strong);
}

.feynman-form-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.feynman-loading-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 12px 16px;
  color: var(--text-muted);
  background: var(--surface-tint);
  border-radius: var(--radius-sm);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.feynman-report {
  display: grid;
  gap: 12px;
  min-width: 0;
}

.feynman-report-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.feynman-report-title-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.feynman-report-head h2 {
  margin: 0;
  font-size: 16px;
  color: var(--text);
}

.feynman-report-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.feynman-round-badge,
.feynman-converged-badge,
.feynman-delta-pill,
.feynman-new-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.feynman-round-badge {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.feynman-converged-badge,
.feynman-delta-pill {
  color: var(--accent-strong);
  background: color-mix(in srgb, var(--accent) 16%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--accent) 28%, transparent);
}

.feynman-new-badge {
  margin-left: 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.feynman-convergence-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
  min-width: 0;
  padding: 10px 12px;
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.feynman-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.feynman-section-card {
  display: grid;
  gap: 8px;
  align-content: start;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.feynman-section-card h3 {
  margin: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  color: var(--text);
}

.feynman-section-card h3 svg {
  color: var(--accent-strong);
}

.feynman-bullet-list {
  margin: 0;
  padding-left: 20px;
  display: grid;
  gap: 6px;
  font-size: 14px;
  color: var(--text);
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.feynman-missing-list {
  display: grid;
  gap: 8px;
}

.feynman-missing-item {
  display: grid;
  gap: 5px;
}

.feynman-remediation-links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding-inline-start: 2px;
}

.remediation-link-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  text-decoration: none;
  transition: background-color 150ms cubic-bezier(0.2,0,0,1), border-color 150ms cubic-bezier(0.2,0,0,1);
}

.remediation-link-pill:hover {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.feynman-triple-jump {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  padding: 8px 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  text-align: left;
  font-size: 13px;
  cursor: pointer;
}

.feynman-triple-jump:hover {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.feynman-triple-text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.feynman-empty-note {
  margin: 0;
  color: var(--text-muted);
  font-size: 13px;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.feynman-markdown-list {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.feynman-followup-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  min-width: 0;
  padding: 16px;
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-sm);
}

.feynman-followup-copy {
  display: grid;
  gap: 4px;
  min-width: 0;
  flex: 1 1 280px;
}

.feynman-followup-copy .eyebrow {
  margin: 0;
  color: var(--accent-strong);
}

.feynman-followup-copy p {
  margin: 0;
  color: var(--text);
  font-size: 14px;
  font-weight: 550;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.feynman-disclaimer {
  margin: 2px 0 0;
  color: var(--text-subtle);
  font-size: 12px;
  line-height: 1.5;
}

.evidence-block {
  min-width: 0;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
}

.evidence-capsule-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  cursor: pointer;
  list-style: none;
  color: var(--text-muted);
  font-size: 13px;
}

.evidence-capsule-summary::-webkit-details-marker {
  display: none;
}

.evidence-capsule-icon {
  color: var(--accent-strong);
  flex-shrink: 0;
}

.evidence-capsule-label {
  font-weight: 600;
  color: var(--text);
  font-variant-numeric: tabular-nums;
}

.evidence-chevron {
  margin-left: auto;
  transition: transform var(--motion);
}

.evidence-block[open] .evidence-chevron {
  transform: rotate(180deg);
}

.evidence-panel {
  padding: 0 12px 12px;
}

.evidence-triple-list {
  display: grid;
  gap: 6px;
}

.evidence-triple {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  padding: 6px 8px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.evidence-index-badge {
  color: var(--accent-strong);
  font-weight: 600;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.triple-subject-link {
  padding: 0;
  color: var(--accent-strong);
  background: transparent;
  border: 0;
  font-weight: 600;
  cursor: pointer;
}

.triple-subject-link:hover {
  text-decoration: underline;
}

.triple-predicate {
  color: var(--text-muted);
  font-style: normal;
}

.triple-object {
  color: var(--text);
}

.feynman-rounds-bar {
  display: grid;
  gap: 8px;
  min-width: 0;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.feynman-rounds-summary {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: 10px 12px;
  cursor: pointer;
  list-style: none;
}

.feynman-rounds-summary::-webkit-details-marker {
  display: none;
}

.feynman-rounds-chevron {
  margin-left: auto;
  color: var(--text-muted);
  transition: transform var(--motion);
}

.feynman-rounds-bar[open] .feynman-rounds-chevron {
  transform: rotate(180deg);
}

.feynman-rounds-label {
  color: var(--text);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.feynman-rounds-timeline {
  display: grid;
  gap: 8px;
  padding: 0 12px 12px;
}

.feynman-round-item {
  display: grid;
  gap: 4px;
  padding: 8px 10px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.feynman-round-item-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.feynman-round-chip {
  padding: 2px 8px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.feynman-round-followup {
  margin: 0;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.feynman-round-delta {
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.feynman-reference-box {
  min-width: 0;
  margin-top: 10px;
  padding: 12px;
  background: var(--surface-soft);
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-xs);
  text-align: left;
}

.feynman-reference-box small {
  display: block;
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 4px;
}

.feynman-reference-box p {
  margin: 0;
  color: var(--text-muted);
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.feynman-diagnosis-sync {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  min-width: 0;
  padding: 9px 12px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.feynman-diagnosis-sync span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.feynman-sync-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--accent-strong);
  font-weight: 600;
  text-decoration: none;
}

.feynman-sync-link:hover {
  text-decoration: underline;
}

@media (max-width: 780px) {
  .feynman-scroll {
    padding: 12px 16px 28px;
  }

  .feynman-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .feynman-scroll {
    padding: 12px var(--card-padding) 28px;
  }

  .feynman-section-card,
  .feynman-followup-card {
    padding: var(--card-padding);
  }
}
</style>
