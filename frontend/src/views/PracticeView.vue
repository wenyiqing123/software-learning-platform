<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowRight, ChevronDown, ChevronUp, CircleHelp, Filter, Flag, Lightbulb, ListChecks, RotateCcw, Sparkles } from '@lucide/vue'
import { learningApi, type QuizDiagnosis } from '../api/client'
import { useLearningMetrics } from '../composables/useLearningMetrics'
import { readLastLearningContext, rememberLearningContext } from '../domain/learningContext'
import SectionHeading from '../components/SectionHeading.vue'
import LearningContextActions from '../components/LearningContextActions.vue'
import WrongQuestionWorkbenchModal from '../components/WrongQuestionWorkbenchModal.vue'
import PracticeQuestionCard from '../components/PracticeQuestionCard.vue'
import PracticeMockExamPanel from '../components/PracticeMockExamPanel.vue'
import CaseRubricPracticePanel from '../components/CaseRubricPracticePanel.vue'
import CodeReviewClinicPanel from '../components/CodeReviewClinicPanel.vue'
import type { SeStudioSubTab } from '../components/SeLifecycleStudioPanel.vue'
const SeLifecycleStudioPanel = defineAsyncComponent(() => import('../components/SeLifecycleStudioPanel.vue'))
import ContentSkeleton from '../components/ContentSkeleton.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import {
  buildNavigatorSlots,
  computeReviewMatrix,
  computeSessionSummary,
  type PracticeQuestionOutcome,
  type PracticeReviewFilter,
} from '../domain/practiceSession'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'
import { vReveal } from '../directives/vReveal'

interface CourseOption { id: number; name: string; term?: string }
interface QuizOption { key: string; text: string }
interface QuizQuestion {
  id: number
  courseId?: number
  knowledgePointId?: number
  stem: string
  type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | 'JUDGE'
  options: QuizOption[]
  knowledgePoint?: string
}
interface SubmitResult { questionId: number; correct: boolean; correctAnswer: string[]; explanation?: string }
interface WrongItem { id: number; questionId: number; status?: string }
interface StoredPracticeProgress {
  draftsById: Record<number, string[]>
  outcomesById: Record<number, PracticeQuestionOutcome>
  flaggedIds: number[]
  diagnosesById: Record<number, QuizDiagnosis[]>
}
class QuestionLoadError extends Error {}
const NAV_FOLD_THRESHOLD = 24
const PRACTICE_STORAGE_PREFIX = 'slp:practice-progress:v1:'
const route = useRoute()
const router = useRouter()
const { overview } = useLearningMetrics()
const courses = ref<CourseOption[]>([])
const coursesLoaded = ref(false)
const courseChoiceInitialized = ref(false)
const selectedCourseId = ref<number | 'ALL'>('ALL')
const selectedKpFilter = ref<string>('ALL')
const selectedTypeFilter = ref<'ALL' | 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE'>('ALL')
const selectedStatusFilter = ref<'ALL' | 'UNANSWERED' | 'WRONG' | 'FLAGGED'>('ALL')
const navigatorExpanded = ref(false)
const rawQuestions = ref<QuizQuestion[]>([])
const index = ref(0)
const selected = ref<string[]>([])
const result = ref<SubmitResult | null>(null)
const loadingQuestions = ref(true)
const submitting = ref(false)
const serviceError = ref('')
const workbenchOpen = ref(false)
const submitError = ref('')
const wrongItemId = ref<number | undefined>()
const submissions = ref<boolean[]>([])
const diagnoses = ref<QuizDiagnosis[]>([])
const diagnosisLoading = ref(false)
const diagnosisError = ref('')
const draftsById = ref<Record<number, string[]>>({})
const outcomesById = ref<Record<number, PracticeQuestionOutcome>>({})
const flaggedIds = ref<number[]>([])
const diagnosesById = ref<Record<number, QuizDiagnosis[]>>({})
const reviewFilter = ref<PracticeReviewFilter>('all')
let loadId = 0

const targeted = computed(() => route.query.questionId !== undefined || route.query.wrongItemId !== undefined)
const batchIds = computed(() => parseQuestionIds(route.query.questionIds))
const isBatch = computed(() => batchIds.value.length > 0)
const isWrongBookTimedExam = computed(
  () => route.query.mode === 'exam' && route.query.source === 'wrong-book' && batchIds.value.length > 0,
)
const showFilterToolbar = computed(() => !targeted.value && !isBatch.value && route.query.knowledgePointId === undefined)
type PracticeMode = 'drill' | 'exam' | 'case-rubric' | 'code-clinic' | 'se-studio'
const PRACTICE_MODE_ORDER: ReadonlyArray<PracticeMode> = ['drill', 'exam', 'case-rubric', 'code-clinic', 'se-studio']
const BATCH_VIEW_ORDER: ReadonlyArray<boolean> = [false, true]
const REVIEW_FILTER_ORDER: ReadonlyArray<PracticeReviewFilter> = ['all', 'wrong', 'flagged']
const questionSwapDir = ref<1 | -1>(1)
const drillFilterKey = computed(() =>
  `${selectedCourseId.value}::${selectedKpFilter.value}::${selectedTypeFilter.value}::${selectedStatusFilter.value}`,
)
watch(index, (nextIdx, prevIdx) => {
  if (nextIdx !== prevIdx) {
    questionSwapDir.value = nextIdx > prevIdx ? 1 : -1
  }
}, { flush: 'sync' })
function resolvePracticeModeFromQuery(raw: unknown): PracticeMode {
  if (raw === 'exam' || raw === 'case-rubric' || raw === 'code-clinic' || raw === 'se-studio') {
    return raw
  }
  if (raw === 'blackbox-test' || raw === 'srs-clinic' || raw === 'parsons') {
    return 'se-studio'
  }
  return 'drill'
}
function resolveSeSubTabFromQuery(raw: unknown): SeStudioSubTab {
  if (raw === 'srs-clinic' || raw === 'parsons') return raw
  return 'blackbox-test'
}
const practiceMode = ref<PracticeMode>(resolvePracticeModeFromQuery(route.query.mode))
const seStudioInitialTab = computed<SeStudioSubTab>(() => resolveSeSubTabFromQuery(route.query.mode))
watch(() => route.query.mode, (next) => {
  if (showFilterToolbar.value) {
    practiceMode.value = resolvePracticeModeFromQuery(next)
  }
})

const kpFilterOptions = computed(() => {
  const seen = new Set<string>()
  for (const q of rawQuestions.value) {
    if (q.knowledgePoint && q.knowledgePoint.trim()) {
      seen.add(q.knowledgePoint.trim())
    }
  }
  return Array.from(seen)
})

const questions = computed(() => {
  if (!showFilterToolbar.value) return rawQuestions.value
  const activeResultId = result.value?.questionId
  return rawQuestions.value.filter((q) => {
    if (selectedKpFilter.value !== 'ALL' && (q.knowledgePoint || '').trim() !== selectedKpFilter.value) {
      return false
    }
    if (selectedTypeFilter.value !== 'ALL') {
      const normalizedType = q.type === 'JUDGE' ? 'TRUE_FALSE' : q.type
      if (normalizedType !== selectedTypeFilter.value) return false
    }
    if (selectedStatusFilter.value !== 'ALL' && q.id !== activeResultId) {
      const outcome = outcomesById.value[q.id]
      if (selectedStatusFilter.value === 'UNANSWERED' && outcome) return false
      if (selectedStatusFilter.value === 'WRONG' && (!outcome || outcome.correct)) return false
      if (selectedStatusFilter.value === 'FLAGGED' && !flaggedIds.value.includes(q.id)) return false
    }
    return true
  })
})

const question = computed(() => questions.value[index.value])
const options = computed(() => question.value?.options || [])
const progress = computed(() => questions.value.length ? ((index.value + 1) / questions.value.length) * 100 : 0)
const isMultiple = computed(() => question.value?.type === 'MULTIPLE')
const isTrueFalse = computed(() => question.value?.type === 'TRUE_FALSE' || question.value?.type === 'JUDGE')
const questionType = computed(() => ({ SINGLE: '单选题', MULTIPLE: '多选题', TRUE_FALSE: '判断题', JUDGE: '判断题' }[question.value?.type || 'SINGLE']))
const correctAnswers = computed(() => result.value?.correctAnswer || [])
const sessionAccuracy = computed(() => submissions.value.length ? Math.round(submissions.value.filter(Boolean).length / submissions.value.length * 100) + '%' : '—')
const batchCompleted = ref(false)
const batchOutcomes = ref<Array<{ questionId: number; stem: string; knowledgePoint?: string; correct: boolean }>>([])
const navigatorSlots = computed(() =>
  buildNavigatorSlots(questions.value, {
    currentIndex: index.value,
    draftsById: draftsById.value,
    outcomesById: outcomesById.value,
    flaggedIds: flaggedIds.value,
  }),
)
const shouldFoldNavigator = computed(() => navigatorSlots.value.length > NAV_FOLD_THRESHOLD)
const visibleNavigatorSlots = computed(() => {
  const all = navigatorSlots.value
  if (all.length <= NAV_FOLD_THRESHOLD || navigatorExpanded.value) return all
  const start = Math.max(0, Math.min(index.value - 11, all.length - NAV_FOLD_THRESHOLD))
  return all.slice(start, start + NAV_FOLD_THRESHOLD)
})
const hasStoredProgress = computed(() =>
  Object.keys(draftsById.value).length > 0
  || Object.keys(outcomesById.value).length > 0
  || flaggedIds.value.length > 0,
)
const sessionSummary = computed(() =>
  computeSessionSummary(questions.value, outcomesById.value, flaggedIds.value),
)
const reviewEntries = computed(() =>
  computeReviewMatrix(questions.value, outcomesById.value, flaggedIds.value, reviewFilter.value),
)
const isCurrentFlagged = computed(() =>
  question.value ? flaggedIds.value.includes(question.value.id) : false,
)
const batchCorrectCount = computed(() => sessionSummary.value.correctCount)
const batchAccuracy = computed(() => sessionSummary.value.accuracyLabel)
const missedPoints = computed(() => sessionSummary.value.missedPoints)

function practiceStorageKey(): string {
  try {
    const uid = localStorage.getItem('slp-user-id')?.trim() || 'guest'
    return `${PRACTICE_STORAGE_PREFIX}${uid}`
  } catch {
    return `${PRACTICE_STORAGE_PREFIX}guest`
  }
}

function savePracticeProgress() {
  try {
    const payload: StoredPracticeProgress = {
      draftsById: draftsById.value,
      outcomesById: outcomesById.value,
      flaggedIds: flaggedIds.value,
      diagnosesById: diagnosesById.value,
    }
    sessionStorage.setItem(practiceStorageKey(), JSON.stringify(payload))
  } catch {
    // 隐私模式或容量受限时忽略本地暂存失败
  }
}

function restorePracticeProgress() {
  try {
    const raw = sessionStorage.getItem(practiceStorageKey())
    if (!raw) return false
    const parsed = JSON.parse(raw) as Partial<StoredPracticeProgress>
    draftsById.value = parsed.draftsById && typeof parsed.draftsById === 'object' ? parsed.draftsById : {}
    outcomesById.value = parsed.outcomesById && typeof parsed.outcomesById === 'object' ? parsed.outcomesById : {}
    flaggedIds.value = Array.isArray(parsed.flaggedIds) ? parsed.flaggedIds.filter((id): id is number => typeof id === 'number') : []
    diagnosesById.value = parsed.diagnosesById && typeof parsed.diagnosesById === 'object' ? parsed.diagnosesById : {}
    submissions.value = Object.values(outcomesById.value).map((item) => Boolean(item.correct))
    return true
  } catch {
    return false
  }
}

function purgeAllPracticeStorage() {
  try {
    const keys: string[] = []
    for (let i = 0; i < sessionStorage.length; i++) {
      const key = sessionStorage.key(i)
      if (key && key.startsWith(PRACTICE_STORAGE_PREFIX)) keys.push(key)
    }
    for (const key of keys) sessionStorage.removeItem(key)
  } catch {
    // 忽略受限存储环境
  }
}

function clearPracticeSessionState(wipeStorage = true) {
  draftsById.value = {}
  outcomesById.value = {}
  flaggedIds.value = []
  diagnosesById.value = {}
  submissions.value = []
  batchOutcomes.value = []
  selected.value = []
  result.value = null
  diagnoses.value = []
  diagnosisError.value = ''
  submitError.value = ''
  if (wipeStorage) purgeAllPracticeStorage()
}

function onSessionChanged() {
  clearPracticeSessionState(true)
}

function applyQuestionSnapshot(targetQuestion: QuizQuestion | undefined) {
  if (!targetQuestion) {
    selected.value = []
    result.value = null
    diagnoses.value = []
    return
  }
  const outcome = outcomesById.value[targetQuestion.id]
  if (outcome) {
    selected.value = [...outcome.selected]
    result.value = {
      questionId: outcome.questionId,
      correct: outcome.correct,
      correctAnswer: outcome.correctAnswer,
      explanation: outcome.explanation,
    }
    diagnoses.value = diagnosesById.value[targetQuestion.id] ?? []
  } else {
    selected.value = [...(draftsById.value[targetQuestion.id] ?? [])]
    result.value = null
    diagnoses.value = []
  }
}

async function loadAdaptiveInline() {
  if (typeof (learningApi as { adaptivePractice?: (p: { limit: number; courseId?: number }) => Promise<Array<{ questionId: number }>> }).adaptivePractice !== 'function') return
  const params: { limit: number; courseId?: number } = { limit: 8 }
  if (typeof selectedCourseId.value === 'number') params.courseId = selectedCourseId.value
  serviceError.value = ''
  try {
    const list = await learningApi.adaptivePractice(params)
    const ids = (Array.isArray(list) ? list : []).map(item => item.questionId).filter(id => Number.isInteger(id) && id > 0)
    if (!ids.length) {
      serviceError.value = '当前筛选下暂无薄弱推荐题目，请尝试切换全部课程。'
      return
    }
    void router.push({ path: '/practice', query: { questionIds: ids.join(',') } })
  } catch {
    serviceError.value = '薄弱推荐题组暂时无法生成，请稍后重试。'
  }
}

async function ensureCoursesLoaded() {
  if (!coursesLoaded.value && typeof (learningApi as { courses?: () => Promise<CourseOption[]> }).courses === 'function') {
    try {
      const list = await (learningApi as { courses: () => Promise<CourseOption[]> }).courses()
      courses.value = Array.isArray(list) ? list : []
    } catch {
      courses.value = []
    } finally {
      coursesLoaded.value = true
    }
  }
  if (!courseChoiceInitialized.value) {
    courseChoiceInitialized.value = true
    const routeCid = route.query.courseId !== undefined && typeof route.query.courseId === 'string' && /^[1-9]\d*$/.test(route.query.courseId)
      ? Number(route.query.courseId)
      : undefined
    const preferredCid = routeCid ?? readLastLearningContext()?.courseId
    if (showFilterToolbar.value && preferredCid && courses.value.some((c) => c.id === preferredCid)) {
      selectedCourseId.value = preferredCid
    }
  }
}

function parseQuestionIds(value: unknown): number[] {
  if (typeof value !== 'string' || !value.trim()) return []
  const ids = value.split(',').map(part => part.trim()).filter(part => /^[1-9]\d*$/.test(part)).map(Number)
  return [...new Set(ids)].filter(id => Number.isSafeInteger(id) && id > 0)
}

function queryId(value: unknown): number | undefined {
  if (value === undefined) return undefined
  if (typeof value !== 'string' || !/^[1-9]\d*$/.test(value) || !Number.isSafeInteger(Number(value))) throw new QuestionLoadError('练习链接参数无效，请从课程或错题列表重新进入。')
  return Number(value)
}

async function loadQuestions() {
  const request = ++loadId
  rawQuestions.value = []
  index.value = 0
  selected.value = []
  result.value = null
  wrongItemId.value = undefined
  batchCompleted.value = false
  reviewFilter.value = 'all'
  diagnoses.value = []
  diagnosisError.value = ''
  serviceError.value = ''
  submitError.value = ''
  loadingQuestions.value = true
  submitting.value = false
  try {
    await ensureCoursesLoaded()
    if (request !== loadId) return
    const pointId = queryId(route.query.knowledgePointId)
    let targetId = queryId(route.query.questionId)
    const reviewId = queryId(route.query.wrongItemId)
    if (reviewId !== undefined) {
      const wrongItems: WrongItem[] = await learningApi.wrongBook()
      if (request !== loadId) return
      const item = wrongItems.find(item => item.id === reviewId && item.status !== 'MASTERED')
      if (!item || (targetId !== undefined && item.questionId !== targetId)) throw new QuestionLoadError('该复习链接不可用，错题可能已掌握，请从错题列表重新进入。')
      targetId = item.questionId
    }
    const effectiveCourseId = showFilterToolbar.value && selectedCourseId.value !== 'ALL'
      ? selectedCourseId.value
      : undefined
    const available: QuizQuestion[] = effectiveCourseId !== undefined
      ? await learningApi.questions(pointId, effectiveCourseId)
      : await learningApi.questions(pointId)
    if (request !== loadId) return
    if (!Array.isArray(available)) throw new QuestionLoadError('题库返回的数据不可用，请稍后重试。')
    let filtered = targetId === undefined ? available : available.filter(item => item.id === targetId)
    if (targetId === undefined && batchIds.value.length) {
      const order = new Map(batchIds.value.map((id, orderIndex) => [id, orderIndex]))
      filtered = available.filter(item => order.has(item.id)).sort((a, b) => (order.get(a.id) ?? 0) - (order.get(b.id) ?? 0))
      if (!filtered.length) throw new QuestionLoadError('未找到该题单中的有效题目，请重新从专项练习或错题列表进入。')
    }
    if (targetId !== undefined && !filtered.length) throw new QuestionLoadError('未找到目标题目，题目可能已停用或不属于所选知识点。')
    rawQuestions.value = filtered
    wrongItemId.value = reviewId
    if (!restorePracticeProgress()) {
      clearPracticeSessionState(false)
    }
    applyQuestionSnapshot(questions.value[0])
  } catch (cause) {
    if (request === loadId) serviceError.value = cause instanceof QuestionLoadError
      ? cause.message : '题库服务暂不可用，请检查网络后重试。'
  } finally {
    if (request === loadId) loadingQuestions.value = false
  }
}

function onAnswerKey(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  if (event.altKey || event.ctrlKey || event.metaKey || target?.closest('input, textarea, select, button, a, [contenteditable="true"]') || !/^[1-9]$/.test(event.key)) return
  const option = options.value[Number(event.key) - 1]
  if (option && !submitting.value && !result.value) { event.preventDefault(); toggleOption(option.key) }
}
function persistDraftForCurrent() {
  if (!question.value || result.value) return
  if (selected.value.length) {
    draftsById.value = { ...draftsById.value, [question.value.id]: [...selected.value] }
  } else {
    const next = { ...draftsById.value }
    delete next[question.value.id]
    draftsById.value = next
  }
  savePracticeProgress()
}

function goToQuestion(targetIndex: number) {
  if (submitting.value || targetIndex < 0 || targetIndex >= questions.value.length) return
  questionSwapDir.value = targetIndex >= index.value ? 1 : -1
  persistDraftForCurrent()
  workbenchOpen.value = false
  batchCompleted.value = false
  index.value = targetIndex
  submitError.value = ''
  diagnosisError.value = ''
  applyQuestionSnapshot(questions.value[targetIndex])
}

function toggleFlagCurrent() {
  const q = question.value
  if (!q) return
  flaggedIds.value = flaggedIds.value.includes(q.id)
    ? flaggedIds.value.filter(id => id !== q.id)
    : [...flaggedIds.value, q.id]
  savePracticeProgress()
}

function onCourseFilterChange() {
  selectedKpFilter.value = 'ALL'
  navigatorExpanded.value = false
  if (typeof selectedCourseId.value === 'number') {
    rememberLearningContext({ courseId: selectedCourseId.value })
  }
  void loadQuestions()
}

function onSubFilterChange() {
  persistDraftForCurrent()
  index.value = 0
  batchCompleted.value = false
  applyQuestionSnapshot(questions.value[0])
}

function resetCurrentPracticeProgress() {
  clearPracticeSessionState(true)
  index.value = 0
  applyQuestionSnapshot(questions.value[0])
}

function toggleOption(key: string) {
  if (submitting.value || result.value) return
  selected.value = isMultiple.value ? (selected.value.includes(key) ? selected.value.filter(item => item !== key) : [...selected.value, key]) : [key]
  persistDraftForCurrent()
  submitError.value = ''
}
async function submit() {
  if (!question.value || !selected.value.length || submitting.value || result.value) return
  const request = loadId
  const questionId = question.value.id
  const answer = [...selected.value]
  submitting.value = true
  submitError.value = ''
  try {
    const response: SubmitResult = wrongItemId.value !== undefined
      ? await learningApi.reviewWrong(wrongItemId.value, answer)
      : await learningApi.submitAnswer(questionId, answer)
    window.dispatchEvent(new Event('learning:changed'))
    if (request !== loadId) return
    if (!response || response.questionId !== questionId || typeof response.correct !== 'boolean' || !Array.isArray(response.correctAnswer)) throw new Error('Invalid submission response')
    result.value = response
    submissions.value.push(response.correct)
    const currentQ = question.value
    const savedOutcome: PracticeQuestionOutcome = {
      questionId,
      stem: currentQ?.stem || '',
      knowledgePoint: currentQ?.knowledgePoint,
      selected: answer,
      correct: response.correct,
      correctAnswer: response.correctAnswer,
      explanation: response.explanation,
    }
    outcomesById.value = { ...outcomesById.value, [questionId]: savedOutcome }
    const nextDrafts = { ...draftsById.value }
    delete nextDrafts[questionId]
    draftsById.value = nextDrafts
    savePracticeProgress()
    const nextOutcome = { questionId, stem: currentQ?.stem || '', knowledgePoint: currentQ?.knowledgePoint, correct: response.correct }
    const existingIdx = batchOutcomes.value.findIndex(item => item.questionId === questionId)
    if (existingIdx >= 0) batchOutcomes.value.splice(existingIdx, 1, nextOutcome)
    else batchOutcomes.value.push(nextOutcome)
    if (!response.correct) await loadDiagnosis(questionId, answer, request)
  } catch {
    if (request === loadId) submitError.value = '暂时无法确认提交结果，当前未显示判分。请检查连接后重试，或返回概览查看最新答题记录。'
  } finally {
    if (request === loadId) submitting.value = false
  }
}
async function loadDiagnosis(questionId: number, answer: string[], request: number) {
  diagnosisLoading.value = true
  diagnosisError.value = ''
  diagnoses.value = []
  try {
    const matches = await learningApi.diagnoseAnswer(questionId, answer)
    if (request === loadId) {
      const safeMatches = Array.isArray(matches) ? matches : []
      diagnoses.value = safeMatches
      diagnosesById.value = { ...diagnosesById.value, [questionId]: safeMatches }
      savePracticeProgress()
    }
  } catch {
    if (request === loadId) diagnosisError.value = '暂时无法读取错因关联，请稍后重试。'
  } finally {
    if (request === loadId) diagnosisLoading.value = false
  }
}
function openReviewSummary() {
  persistDraftForCurrent()
  reviewFilter.value = 'all'
  batchCompleted.value = true
}
function nextQuestion() {
  if (targeted.value) { void router.push(wrongItemId.value !== undefined ? '/wrong-book' : '/recommendations'); return }
  if (index.value + 1 >= questions.value.length) {
    if (isBatch.value || questions.value.length > 1) {
      openReviewSummary()
      return
    }
    void router.push('/recommendations')
    return
  }
  goToQuestion(index.value + 1)
}
function retryQuestion() {
  const q = question.value
  if (q) {
    const nextOutcomes = { ...outcomesById.value }
    delete nextOutcomes[q.id]
    outcomesById.value = nextOutcomes
    const nextDiag = { ...diagnosesById.value }
    delete nextDiag[q.id]
    diagnosesById.value = nextDiag
    savePracticeProgress()
  }
  selected.value = []
  result.value = null
  diagnoses.value = []
  diagnosisError.value = ''
  submitError.value = ''
}
function restartBatch() { void loadQuestions() }
function askTutorForQuestion(entry: { stem: string; knowledgePoint?: string; outcome?: PracticeQuestionOutcome }) {
  const chosen = entry.outcome?.selected?.join('、') || '未选'
  const expected = entry.outcome?.correctAnswer?.join('、') || ''
  void router.push({
    path: '/tutor',
    query: {
      ...(entry.knowledgePoint ? { entity: entry.knowledgePoint } : {}),
      ...(route.query.knowledgePointId ? { knowledgePointId: String(route.query.knowledgePointId) } : {}),
      prompt: `我在练习时遇到以下题目想进一步弄清：\n题干：${entry.stem}\n我的作答：${chosen}${expected ? `\n参考答案：${expected}` : ''}\n请帮我结合知识图谱梳理关键辨析点。`,
    },
  })
}
function openKnowledge() {
  void router.push({ path: '/knowledge', query: question.value?.knowledgePoint ? { entity: question.value.knowledgePoint } : undefined })
}
watch(() => [route.query.knowledgePointId, route.query.questionId, route.query.wrongItemId, route.query.questionIds], () => { void loadQuestions() }, { immediate: true })
onMounted(() => {
  window.addEventListener('keydown', onAnswerKey)
  window.addEventListener('session:changed', onSessionChanged)
})
onBeforeUnmount(() => {
  loadId++
  window.removeEventListener('keydown', onAnswerKey)
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal :title="isWrongBookTimedExam ? '限时错题专测' : wrongItemId !== undefined ? '重新练习这道错题' : '课程练习'" description="服务端实时判分并同步错题状态">
      <div
        v-if="showFilterToolbar"
        v-squash-track="{ variant: 'surface' }"
        class="practice-mode-switch"
        role="tablist"
        aria-label="练习模式切换"
      >
        <button
          type="button"
          role="tab"
          class="practice-mode-btn"
          :class="{ active: practiceMode === 'drill' }"
          :aria-selected="practiceMode === 'drill'"
          data-testid="practice-mode-drill"
          @click="practiceMode = 'drill'"
        >
          逐题精练
        </button>
        <button
          type="button"
          role="tab"
          class="practice-mode-btn"
          :class="{ active: practiceMode === 'exam' }"
          :aria-selected="practiceMode === 'exam'"
          data-testid="practice-mode-exam"
          @click="practiceMode = 'exam'"
        >
          限时模拟考场
        </button>
        <button
          type="button"
          role="tab"
          class="practice-mode-btn"
          :class="{ active: practiceMode === 'case-rubric' }"
          :aria-selected="practiceMode === 'case-rubric'"
          data-testid="practice-mode-case-rubric"
          @click="practiceMode = 'case-rubric'"
        >
          案例简答自测
        </button>
        <button
          type="button"
          role="tab"
          class="practice-mode-btn"
          :class="{ active: practiceMode === 'code-clinic' }"
          :aria-selected="practiceMode === 'code-clinic'"
          data-testid="practice-mode-code-clinic"
          @click="practiceMode = 'code-clinic'"
        >
          代码走查诊所
        </button>
        <button
          type="button"
          role="tab"
          class="practice-mode-btn"
          :class="{ active: practiceMode === 'se-studio' }"
          :aria-selected="practiceMode === 'se-studio'"
          data-testid="practice-mode-se-studio"
          @click="practiceMode = 'se-studio'"
        >
          V 模型工坊
        </button>
      </div>
    </SectionHeading>
    <ContentSwapStage
      :swap-key="practiceMode"
      :order="PRACTICE_MODE_ORDER"
    >
      <PracticeMockExamPanel
        v-if="isWrongBookTimedExam"
        :preset-question-ids="batchIds"
        preset-title="错题专测"
      />
      <PracticeMockExamPanel v-else-if="showFilterToolbar && practiceMode === 'exam'" />
      <CaseRubricPracticePanel v-else-if="showFilterToolbar && practiceMode === 'case-rubric'" :default-topic="kpFilterOptions[0] || undefined" />
      <CodeReviewClinicPanel v-else-if="showFilterToolbar && practiceMode === 'code-clinic'" />
      <SeLifecycleStudioPanel v-else-if="showFilterToolbar && practiceMode === 'se-studio'" :initial-sub-tab="seStudioInitialTab" />
      <div v-else class="page-stack">
    <section
      v-if="showFilterToolbar && (courses.length > 0 || rawQuestions.length > 1)"
      class="practice-filter-bar workspace-toolbar"
      data-testid="practice-filter-bar"
      aria-label="课程练习筛选"
    >
      <label v-if="courses.length > 0">
        <Filter :size="14" aria-hidden="true" />课程
        <select v-model="selectedCourseId" data-testid="practice-filter-course" @change="onCourseFilterChange">
          <option value="ALL">全部启用课程</option>
          <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.name }}{{ c.term ? ` · ${c.term}` : '' }}</option>
        </select>
      </label>
      <label v-if="kpFilterOptions.length > 1">
        知识点
        <select v-model="selectedKpFilter" data-testid="practice-filter-kp" @change="onSubFilterChange">
          <option value="ALL">全部知识点</option>
          <option v-for="kp in kpFilterOptions" :key="kp" :value="kp">{{ kp }}</option>
        </select>
      </label>
      <label>
        题型
        <select v-model="selectedTypeFilter" data-testid="practice-filter-type" @change="onSubFilterChange">
          <option value="ALL">全部题型</option>
          <option value="SINGLE">单选题</option>
          <option value="MULTIPLE">多选题</option>
          <option value="TRUE_FALSE">判断题</option>
        </select>
      </label>
      <label>
        状态
        <select v-model="selectedStatusFilter" data-testid="practice-filter-status" @change="onSubFilterChange">
          <option value="ALL">全部状态</option>
          <option value="UNANSWERED">仅未作答</option>
          <option value="WRONG">仅已答错</option>
          <option value="FLAGGED">仅已标存疑</option>
        </select>
      </label>
      <span class="practice-filter-summary">当前共 {{ questions.length }} 题</span>
      <button
        type="button"
        class="text-button"
        data-testid="practice-load-adaptive-btn"
        @click="loadAdaptiveInline"
      >
        <Sparkles :size="13" aria-hidden="true" />
        <span>载入薄弱推荐题组</span>
      </button>
      <button
        v-if="hasStoredProgress"
        type="button"
        class="text-button practice-reset-btn"
        data-testid="practice-reset-session"
        @click="resetCurrentPracticeProgress"
      >
        <RotateCcw :size="13" aria-hidden="true" />
        <span>清空暂存记录</span>
      </button>
    </section>
    <div v-if="serviceError" class="inline-notice" role="alert"><CircleHelp :size="16" />{{ serviceError }}<button class="text-button" @click="loadQuestions">重试</button><button v-if="targeted" class="text-button" @click="router.push('/wrong-book')">返回错题列表</button></div>
    <SkeletonCrossfade
      :loading="loadingQuestions"
      :has-content="!loadingQuestions"
      :delay-ms="150"
      :min-display-ms="220"
      min-height="260px"
      label="正在加载练习题目"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="cards" :rows="1" :delay-ms="0" :exiting="exiting" label="正在加载练习题目" />
      </template>
      <ContentSwapStage
        :swap-key="batchCompleted"
        :order="BATCH_VIEW_ORDER"
        :filter-key="drillFilterKey"
      >
      <section v-if="batchCompleted" class="content-section practice-batch-summary" data-testid="practice-batch-summary">
      <div class="batch-summary-header">
        <h2>本轮题单复盘与知识点巩固</h2>
        <button type="button" class="text-button" data-testid="practice-back-to-quiz" @click="goToQuestion(index)">
          返回做题视图
        </button>
      </div>
      <div class="batch-summary-stats">
        <div><span>作答题数</span><strong>{{ sessionSummary.answeredCount }} / {{ questions.length }} 题</strong></div>
        <div><span>答对题数</span><strong>{{ batchCorrectCount }} 题</strong></div>
        <div><span>本轮正确率</span><strong>{{ batchAccuracy }}</strong></div>
        <div><span>标记存疑</span><strong>{{ sessionSummary.flaggedCount }} 题</strong></div>
      </div>
      <div v-if="missedPoints.length" class="batch-missed-points">
        <span>建议巩固知识点：</span>
        <button
          v-for="point in missedPoints"
          :key="point"
          type="button"
          class="notes-tag-pill-btn"
          @click="router.push({ path: '/knowledge', query: { entity: point } })"
        >
          {{ point }}
        </button>
      </div>

      <section class="practice-review-panel" data-testid="practice-review-panel" aria-label="逐题复盘清单">
        <div class="practice-review-head">
          <div class="practice-review-title">
            <ListChecks :size="16" aria-hidden="true" />
            <strong>逐题复盘清单</strong>
          </div>
          <div v-squash-track="{ itemSelector: '.review-filter-pill', variant: 'accent-soft-bordered' }" v-floating-dock="{ itemSelector: '.review-filter-pill', variant: 'pill', singleRowScroll: false, expandContainer: false, maxScale: 1.12, maxLiftPx: 3.5, maxMarginBonusPx: 2.5, maxTotalExpandPx: 14 }" class="practice-review-filters" role="group" aria-label="复盘题目筛选">
            <button type="button" class="review-filter-pill" :class="{ active: reviewFilter === 'all' }" data-testid="review-filter-all" @click="reviewFilter = 'all'">
              <span class="dock-label">全部 ({{ questions.length }})</span>
            </button>
            <button type="button" class="review-filter-pill" :class="{ active: reviewFilter === 'wrong' }" data-testid="review-filter-wrong" @click="reviewFilter = 'wrong'">
              <span class="dock-label">仅看错题 ({{ sessionSummary.wrongCount }})</span>
            </button>
            <button type="button" class="review-filter-pill" :class="{ active: reviewFilter === 'flagged' }" data-testid="review-filter-flagged" @click="reviewFilter = 'flagged'">
              <span class="dock-label">仅看存疑 ({{ sessionSummary.flaggedCount }})</span>
            </button>
          </div>
        </div>

        <ContentSwapStage
          :swap-key="reviewFilter"
          :order="REVIEW_FILTER_ORDER"
        >
          <div v-if="!reviewEntries.length" class="practice-review-empty">当前筛选条件下暂无题目。</div>
          <div v-else class="practice-review-list">
            <article
              v-for="entry in reviewEntries"
              :key="entry.questionId"
              class="practice-review-item"
              :data-testid="`review-entry-${entry.questionId}`"
            >
              <div class="review-item-meta">
                <span class="review-index-tag">Q{{ entry.numberLabel }}</span>
                <span v-if="entry.knowledgePoint" class="review-kp-tag">{{ entry.knowledgePoint }}</span>
                <span v-if="entry.flagged" class="review-flag-tag"><Flag :size="11" aria-hidden="true" /> 存疑</span>
                <span
                  class="review-status-badge"
                  :class="!entry.outcome ? 'is-pending' : entry.outcome.correct ? 'is-correct' : 'is-wrong'"
                >
                  {{ !entry.outcome ? '未提交' : entry.outcome.correct ? '回答正确' : '回答有误' }}
                </span>
              </div>
              <p class="review-item-stem">{{ entry.stem }}</p>
              <div v-if="entry.outcome" class="review-item-detail">
                <span>我的选择：<strong>{{ entry.outcome.selected.join('、') }}</strong></span>
                <span>正确答案：<strong>{{ entry.outcome.correctAnswer.join('、') }}</strong></span>
                <p v-if="entry.outcome.explanation" class="review-item-explanation">{{ entry.outcome.explanation }}</p>
              </div>
              <p v-else class="review-item-pending-note">本题尚未提交判分，提交后才会展示参考答案与解析。</p>
              <div class="review-item-actions">
                <button type="button" class="text-button" @click="goToQuestion(entry.index)">
                  {{ entry.outcome ? '回看本题' : '去作答此题' }}
                </button>
                <button v-if="entry.outcome" type="button" class="text-button" @click="askTutorForQuestion(entry)">
                  <Sparkles :size="13" aria-hidden="true" />带题干问助教
                </button>
              </div>
            </article>
          </div>
        </ContentSwapStage>
      </section>

      <div class="batch-summary-actions">
        <button class="button button-dark" @click="restartBatch">重刷本组题目</button>
        <button class="button button-outline" @click="router.push('/wrong-book')">查看错题本</button>
        <button class="button button-outline" @click="router.push('/review')">打开到期复习</button>
        <button class="text-button" @click="router.push('/recommendations')">查看学习建议 <ArrowRight :size="14" /></button>
      </div>
    </section>
    <div v-else-if="question" class="page-stack">
      <section v-if="questions.length > 1" class="practice-navigator" data-testid="practice-navigator" aria-label="答题卡题号导航">
        <div class="navigator-head">
          <div class="navigator-legend">
            <strong>答题卡</strong>
            <span>已答 {{ sessionSummary.answeredCount }}/{{ sessionSummary.total }}</span>
            <span v-if="sessionSummary.flaggedCount">存疑 {{ sessionSummary.flaggedCount }}</span>
            <i class="legend-chip is-draft">待提交</i>
            <i class="legend-chip is-correct">对</i>
            <i class="legend-chip is-wrong">错</i>
            <i class="legend-chip is-flagged">存疑</i>
          </div>
          <div class="navigator-head-actions">
            <button
              v-if="shouldFoldNavigator"
              type="button"
              class="text-button navigator-fold-btn"
              data-testid="practice-nav-collapse-toggle"
              @click="navigatorExpanded = !navigatorExpanded"
            >
              <component :is="navigatorExpanded ? ChevronUp : ChevronDown" :size="14" aria-hidden="true" />
              <span>{{ navigatorExpanded ? '收起答题卡' : `展开全部 (${navigatorSlots.length})` }}</span>
            </button>
            <button
              v-if="sessionSummary.answeredCount > 0"
              type="button"
              class="button button-outline button-small"
              data-testid="practice-open-review-btn"
              @click="openReviewSummary"
            >
              <ListChecks :size="14" aria-hidden="true" />
              <span>查看本轮复盘</span>
            </button>
          </div>
        </div>
        <div
          v-squash-track="{ itemSelector: '.navigator-slot-btn', activeClass: 'current', variant: 'nav-sub', durationMs: 320 }"
          v-floating-dock="{
            itemSelector: '.navigator-slot-btn',
            variant: 'pill',
            axis: 'x',
            multiRow: true,
            expandContainer: false,
            neighborMode: 'adjacent',
            itemOrigin: 'center center',
            singleRowScroll: false,
            maxScale: 1.18,
            maxLiftPx: 3.5,
            radiusPx: 24.5,
            maxMarginBonusPx: 1.1,
            maxTotalExpandPx: 8,
          }"
          class="navigator-slots"
        >
          <button
            v-for="slot in visibleNavigatorSlots"
            :key="slot.questionId"
            type="button"
            class="navigator-slot-btn"
            :class="[`status-${slot.status}`, { current: slot.isCurrent, 'is-active': slot.isCurrent, flagged: slot.flagged }]"
            :aria-label="`第 ${slot.index + 1} 题${slot.flagged ? '（已标记存疑）' : ''}`"
            :aria-current="slot.isCurrent ? 'step' : undefined"
            :data-testid="`practice-nav-slot-${slot.index + 1}`"
            @click="goToQuestion(slot.index)"
          >
            <span class="dock-label">{{ slot.numberLabel }}</span>
            <i v-if="slot.flagged" class="slot-flag-dot" aria-hidden="true"></i>
          </button>
        </div>
      </section>
      <ContentSwapStage
        :swap-key="question?.id ?? index"
        :direction="questionSwapDir"
      >
      <section class="quiz-layout">
        <PracticeQuestionCard
          :question="question"
          :index="index"
          :total="questions.length"
          :question-type="questionType"
          :progress="progress"
          :is-multiple="isMultiple"
          :is-true-false="isTrueFalse"
          :selected="selected"
          :correct-answers="correctAnswers"
          :result="result"
          :submitting="submitting"
          :submit-error="submitError"
          :wrong-item-id="wrongItemId"
          :diagnoses="diagnoses"
          :diagnosis-loading="diagnosisLoading"
          :diagnosis-error="diagnosisError"
          :is-batch="isBatch"
          :flagged="isCurrentFlagged"
          :show-flag-button="questions.length > 1"
          @toggle="toggleOption"
          @submit="submit"
          @retry-submit="submit"
          @retry-question="retryQuestion"
          @next="nextQuestion"
          @toggle-flag="toggleFlagCurrent"
        />
        <aside class="quiz-side"><div class="quiz-side-mark"><Lightbulb :size="19" /></div><p class="eyebrow">学习提示</p><h3>{{ question.knowledgePoint || '先理解，再作答' }}</h3><p>先独立作答，再查看服务端返回的正确答案与解析。需要补充概念时，可以打开关联知识图谱。</p><button v-if="result && !result.correct" type="button" class="button button-dark button-small" data-testid="practice-open-workbench" @click="workbenchOpen = true">立即 AI 归因并做同类变式题</button><button class="text-button" @click="openKnowledge">查看相关知识 <ArrowRight :size="14" /></button><LearningContextActions compact :context="{ knowledgePointId: Number(route.query.knowledgePointId) || undefined, entity: question.knowledgePoint }" /><div class="side-separator"></div><div class="side-stat"><span>本次正确率</span><strong>{{ sessionAccuracy }}</strong></div><div class="side-stat"><span>本次已保存</span><strong>{{ submissions.length }} 次</strong></div><div class="side-stat"><span>待复习错题</span><strong>{{ overview?.wrongCount ?? '—' }}</strong></div></aside>
      </section>
      </ContentSwapStage>
    </div>
    <div v-else-if="!serviceError" class="empty-state"><CircleHelp :size="24" /><strong>当前范围暂无可用题目</strong><span>可返回课程列表选择其他知识点。</span><button class="text-button" @click="router.push('/courses')">查看课程 <ArrowRight :size="14" /></button></div>
      </ContentSwapStage>
    </SkeletonCrossfade>
      </div>
    </ContentSwapStage>
    <WrongQuestionWorkbenchModal
      :open="workbenchOpen"
      :question-id="question?.id ?? null"
      :question-stem="question?.stem"
      :knowledge-point="question?.knowledgePoint"
      @close="workbenchOpen = false"
    />
  </div>
</template>

<style scoped>
.practice-filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
}
.practice-filter-bar label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.practice-filter-bar select {
  min-width: 0;
  max-width: 240px;
}
.practice-filter-summary {
  margin-left: auto;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.practice-reset-btn,
.navigator-fold-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.navigator-head-actions {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.practice-batch-summary {
  display: grid;
  gap: 16px;
}
.practice-batch-summary h2 {
  margin: 0;
  font-size: var(--fs-display);
}
.batch-summary-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px 12px;
}
.batch-summary-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.practice-navigator {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
}
.navigator-head,
.navigator-legend,
.practice-review-head,
.practice-review-title,
.practice-review-filters,
.review-item-meta,
.review-item-detail,
.review-item-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}
.navigator-head,
.practice-review-head {
  justify-content: space-between;
}
.navigator-legend {
  font-size: var(--fs-caption);
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}
.navigator-legend strong {
  color: var(--text);
  font-size: var(--fs-small);
}
.legend-chip {
  font-style: normal;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  border: 1px solid var(--border-default);
  background: var(--surface);
}
.legend-chip.is-draft {
  background: var(--info-soft);
  color: var(--info);
}
.legend-chip.is-correct {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.legend-chip.is-wrong {
  background: var(--danger-soft);
  color: var(--danger);
}
.legend-chip.is-flagged {
  background: var(--warning-soft);
  color: var(--warning);
}
.navigator-slots {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}
.navigator-slot-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 36px;
  height: 32px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition:
    scale 120ms cubic-bezier(0.2, 0, 0, 1),
    background-color 150ms cubic-bezier(0.2, 0, 0, 1),
    border-color 150ms cubic-bezier(0.2, 0, 0, 1),
    color 150ms cubic-bezier(0.2, 0, 0, 1),
    box-shadow 180ms var(--ease-out-expo);
}
@media (prefers-reduced-motion: no-preference) {
  .navigator-slot-btn:not(:disabled):active {
    scale: 0.96;
  }
}
.navigator-slots.dock-track.squash-track[data-floating-dock="ready"] > :deep(.squash-thumb) {
  background: var(--dock-selected-bg);
  border: 1.5px solid var(--accent);
  box-shadow: var(--focus-ring);
  border-radius: var(--radius-sm);
}
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn:hover:not([data-dock-selected="true"]),
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn:focus-visible:not([data-dock-selected="true"]) {
  color: var(--dock-selected-text);
  background: color-mix(in srgb, var(--accent-soft) 52%, var(--surface));
  border-color: color-mix(in srgb, var(--dock-selected-border) 68%, var(--border-default));
  box-shadow: var(--shadow-sm);
}
.navigator-slot-btn.status-draft,
.navigator-slots.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .navigator-slot-btn.status-draft[data-dock-selected="true"] {
  background: var(--info-soft);
  color: var(--info);
  border-color: var(--info);
}
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.status-draft:hover:not([data-dock-selected="true"]),
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.status-draft:focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--info);
  background: color-mix(in srgb, var(--info-soft) 80%, var(--info) 20%);
  color: var(--info-strong);
  box-shadow: var(--shadow-sm);
}
.navigator-slot-btn.status-correct,
.navigator-slots.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .navigator-slot-btn.status-correct[data-dock-selected="true"] {
  background: var(--accent-soft);
  color: var(--accent-strong);
  border-color: var(--border-focus);
}
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.status-correct:hover:not([data-dock-selected="true"]),
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.status-correct:focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--accent);
  background: color-mix(in srgb, var(--accent-soft) 78%, var(--accent) 22%);
  color: var(--accent-strong);
  box-shadow: var(--shadow-sm);
}
.navigator-slot-btn.status-wrong,
.navigator-slots.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .navigator-slot-btn.status-wrong[data-dock-selected="true"] {
  background: var(--danger-soft);
  color: var(--danger);
  border-color: var(--danger-border);
}
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.status-wrong:hover:not([data-dock-selected="true"]),
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.status-wrong:focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--danger);
  background: color-mix(in srgb, var(--danger-soft) 80%, var(--danger) 20%);
  color: var(--danger-strong);
  box-shadow: var(--shadow-sm);
}
.navigator-slot-btn.flagged,
.navigator-slots.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .navigator-slot-btn.flagged[data-dock-selected="true"] {
  border-color: var(--warning);
}
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.flagged:not(.status-draft):not(.status-correct):not(.status-wrong):hover:not([data-dock-selected="true"]),
.navigator-slots.dock-track[data-floating-dock="ready"] .navigator-slot-btn.flagged:not(.status-draft):not(.status-correct):not(.status-wrong):focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--warning);
  background: var(--warning-soft);
  color: var(--warning-strong);
  box-shadow: var(--shadow-sm);
}
.navigator-slot-btn.current {
  box-shadow: var(--focus-ring);
  color: var(--text);
  border-color: var(--accent);
}
.slot-flag-dot {
  position: absolute;
  top: 3px;
  right: 3px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--warning);
}
.practice-review-panel {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
}
.practice-review-title {
  color: var(--text);
  font-size: var(--fs-body);
}
.practice-review-filters {
  flex-wrap: nowrap;
  gap: 8px;
  padding: 6px 10px;
  margin: -6px -10px 0;
}
.review-filter-pill {
  min-height: 28px;
  padding: 4px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.review-filter-pill.active {
  background: var(--dock-selected-bg);
  color: var(--dock-selected-text);
  border-color: var(--dock-selected-border);
  font-weight: 600;
}
.practice-review-empty {
  font-size: var(--fs-small);
  color: var(--text-muted);
  padding: 8px 0;
}
.practice-review-list {
  display: grid;
  gap: 12px;
}
.practice-review-item {
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}
.review-index-tag {
  font-weight: 700;
  font-size: var(--fs-caption);
  color: var(--text);
  font-variant-numeric: tabular-nums;
}
.review-kp-tag,
.review-flag-tag,
.review-status-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 3px 12px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.review-kp-tag {
  background: var(--surface-tint);
  color: var(--text-muted);
}
.review-flag-tag {
  background: var(--warning-soft);
  color: var(--warning);
}
.review-status-badge.is-correct {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.review-status-badge.is-wrong {
  background: var(--danger-soft);
  color: var(--danger);
}
.review-status-badge.is-pending {
  background: var(--surface-tint);
  color: var(--text-muted);
}
.review-item-stem {
  margin: 0;
  font-size: var(--fs-body);
  color: var(--text);
  line-height: 1.55;
  overflow-wrap: anywhere;
}
.review-item-detail,
.review-item-pending-note {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text-muted);
  overflow-wrap: anywhere;
}
.review-item-explanation {
  flex-basis: 100%;
  margin: 2px 0 0;
  line-height: 1.55;
}
.batch-summary-stats > div {
  display: grid;
  gap: 4px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}
.batch-summary-stats span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.batch-summary-stats strong {
  color: var(--text);
  font-size: var(--fs-display);
  font-variant-numeric: tabular-nums;
}
.batch-missed-points {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-small);
  color: var(--text-muted);
}
.notes-tag-pill-btn {
  min-height: 28px;
  padding: 4px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.practice-mode-switch {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
}
.practice-mode-btn {
  padding: 6px 14px;
  border: 0;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion);
}
.practice-mode-btn.active {
  color: var(--accent-strong);
  background: var(--surface);
  box-shadow: var(--shadow-xs);
}
.batch-summary-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
@media (max-width: 900px) {
  .batch-summary-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 620px) {
  .practice-navigator,
  .practice-review-panel {
    padding: var(--card-padding);
  }
  .batch-summary-stats {
    grid-template-columns: 1fr;
  }
}
</style>
