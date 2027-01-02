<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  CircleAlert,
  Clock3,
  Flag,
  Network,
  RotateCcw,
  Send,
  Sparkles,
} from '@lucide/vue'
import { learningApi } from '../api/client'
import { readLastLearningContext } from '../domain/learningContext'
import {
  clearMockExamSnapshot,
  formatCountdown,
  pickExamQuestions,
  readMockExamSnapshot,
  saveMockExamSnapshot,
  summarizeMockExamResults,
  type MockExamOption,
  type MockExamOutcome,
  type MockExamQuestion,
  type MockExamSummary,
} from '../domain/mockExam'
import ContentSwapStage from './ContentSwapStage.vue'

interface CourseOption {
  id: number
  name: string
  term?: string
}

const props = defineProps<{
  presetQuestionIds?: number[]
  presetTitle?: string
}>()

const router = useRouter()

const hasPresetQuestions = computed(() => Array.isArray(props.presetQuestionIds) && props.presetQuestionIds.length > 0)
const effectivePresetTitle = computed(() => (props.presetTitle || '').trim() || '错题专测')

const PHASE_ORDER = ['setup', 'running', 'grading', 'result'] as const
const phase = ref<'setup' | 'running' | 'grading' | 'result'>('setup')
const courses = ref<CourseOption[]>([])
const loadingCourses = ref(false)
const selectedCourseId = ref<number | undefined>()
const targetQuestionCount = ref<6 | 12>(6)
const durationMinutes = ref<10 | 20>(10)
const setupError = ref('')
const starting = ref(false)

const examCourseName = ref('')
const examQuestions = ref<MockExamQuestion[]>([])
const currentIndex = ref(0)
const answersById = ref<Record<number, string[]>>({})
const flaggedIds = ref<number[]>([])
const outcomesById = ref<Record<number, MockExamOutcome>>({})
const examResult = ref<MockExamSummary | null>(null)
const handInReason = ref<'manual' | 'timeout'>('manual')
const gradingDone = ref(0)
const gradingTotal = ref(0)
const gradingError = ref('')

const remainingSeconds = ref(0)
let endTimeMs = 0
let timerHandle: ReturnType<typeof setInterval> | null = null
let activeSeq = 0

const currentQuestion = computed(() => examQuestions.value[currentIndex.value] ?? null)
const isMultiple = computed(() => String(currentQuestion.value?.type || '').toUpperCase() === 'MULTIPLE')
const currentSelected = computed(() =>
  currentQuestion.value ? answersById.value[currentQuestion.value.id] ?? [] : [],
)
const isFlagged = computed(() =>
  currentQuestion.value ? flaggedIds.value.includes(currentQuestion.value.id) : false,
)
const answeredTotal = computed(() =>
  examQuestions.value.filter((q) => (answersById.value[q.id] ?? []).length > 0).length,
)
const countdownLabel = computed(() => formatCountdown(remainingSeconds.value))
const isUrgentTime = computed(() => phase.value === 'running' && remainingSeconds.value <= 60)

const normalizedOptions = computed<MockExamOption[]>(() => {
  const q = currentQuestion.value
  if (!q) return []
  if (Array.isArray(q.options) && q.options.length > 0) return q.options
  const qType = String(q.type || '').toUpperCase()
  if (qType === 'TRUE_FALSE' || qType === 'JUDGE') {
    return [
      { key: 'TRUE', text: '正确' },
      { key: 'FALSE', text: '错误' },
    ]
  }
  return []
})

const questionTypeLabel = computed(() => {
  const raw = String(currentQuestion.value?.type || 'SINGLE').toUpperCase()
  if (raw === 'MULTIPLE') return '多选题'
  if (raw === 'TRUE_FALSE' || raw === 'JUDGE') return '判断题'
  return '单选题'
})

function stopTimer() {
  if (timerHandle !== null) {
    clearInterval(timerHandle)
    timerHandle = null
  }
}

function persistRunningSnapshot() {
  if (hasPresetQuestions.value) return
  if (phase.value !== 'running' || !selectedCourseId.value || !examQuestions.value.length) return
  saveMockExamSnapshot({
    courseId: selectedCourseId.value,
    courseName: examCourseName.value,
    durationMinutes: durationMinutes.value,
    questionCount: examQuestions.value.length,
    questions: examQuestions.value,
    answersById: answersById.value,
    flaggedIds: flaggedIds.value,
    currentIndex: currentIndex.value,
    endTimeMs,
  })
}

function tickCountdown() {
  if (phase.value !== 'running') {
    stopTimer()
    return
  }
  const left = Math.max(0, Math.ceil((endTimeMs - Date.now()) / 1000))
  remainingSeconds.value = left
  if (left <= 0) {
    stopTimer()
    void submitExam('timeout')
  }
}

function startTimer() {
  stopTimer()
  remainingSeconds.value = Math.max(0, Math.ceil((endTimeMs - Date.now()) / 1000))
  timerHandle = setInterval(tickCountdown, 1000)
}

async function loadCourses() {
  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.courses !== 'function') return
  loadingCourses.value = true
  try {
    const list = await (apiRecord.courses as () => Promise<CourseOption[]>)()
    courses.value = Array.isArray(list) ? list : []
    const lastCid = readLastLearningContext()?.courseId
    if (!selectedCourseId.value) {
      if (lastCid && courses.value.some((c) => c.id === lastCid)) {
        selectedCourseId.value = lastCid
      } else {
        selectedCourseId.value = courses.value[0]?.id
      }
    }
  } catch {
    courses.value = []
    setupError.value = '课程列表暂时无法加载，请稍后重试。'
  } finally {
    loadingCourses.value = false
  }
}

async function startExam() {
  if ((!selectedCourseId.value && !hasPresetQuestions.value) || starting.value) return
  const seq = ++activeSeq
  starting.value = true
  setupError.value = ''
  gradingError.value = ''
  try {
    const apiRecord = learningApi as Record<string, unknown>
    const pool = await (apiRecord.questions as (kpId?: number, cId?: number) => Promise<MockExamQuestion[]>)(
      undefined,
      hasPresetQuestions.value ? undefined : selectedCourseId.value,
    )
    if (seq !== activeSeq) return
    const validPool = Array.isArray(pool) ? pool : []
    if (!validPool.length) {
      setupError.value = hasPresetQuestions.value
        ? '当前待复习错题暂无法组卷，请返回错题本刷新后再试。'
        : '当前课程暂未配置可用练习题，请切换其他课程。'
      return
    }
    let picked: MockExamQuestion[]
    if (hasPresetQuestions.value) {
      const idSet = new Set(props.presetQuestionIds!)
      const byId = new Map<number, MockExamQuestion>()
      for (const q of validPool) {
        if (idSet.has(q.id)) byId.set(q.id, q)
      }
      picked = props.presetQuestionIds!
        .map((id) => byId.get(id))
        .filter((q): q is MockExamQuestion => Boolean(q))
      if (!picked.length) {
        setupError.value = '所选错题在当前题库中不可用，请刷新错题本后重试。'
        return
      }
      examCourseName.value = effectivePresetTitle.value
    } else {
      picked = pickExamQuestions(validPool, targetQuestionCount.value)
      const courseMeta = courses.value.find((c) => c.id === selectedCourseId.value)
      examCourseName.value = courseMeta?.name || `课程 #${selectedCourseId.value}`
    }
    examQuestions.value = picked
    currentIndex.value = 0
    answersById.value = {}
    flaggedIds.value = []
    outcomesById.value = {}
    examResult.value = null
    handInReason.value = 'manual'
    endTimeMs = Date.now() + durationMinutes.value * 60 * 1000
    phase.value = 'running'
    if (!hasPresetQuestions.value) persistRunningSnapshot()
    startTimer()
  } catch {
    if (seq === activeSeq) {
      setupError.value = '组卷请求暂时失败，请稍后重试。'
    }
  } finally {
    if (seq === activeSeq) starting.value = false
  }
}

function toggleOption(key: string) {
  const q = currentQuestion.value
  if (!q || phase.value !== 'running') return
  const prev = answersById.value[q.id] ?? []
  const next = isMultiple.value
    ? (prev.includes(key) ? prev.filter((item) => item !== key) : [...prev, key].sort())
    : [key]
  answersById.value = { ...answersById.value, [q.id]: next }
  persistRunningSnapshot()
}

function toggleFlag() {
  const q = currentQuestion.value
  if (!q || phase.value !== 'running') return
  if (flaggedIds.value.includes(q.id)) {
    flaggedIds.value = flaggedIds.value.filter((id) => id !== q.id)
  } else {
    flaggedIds.value = [...flaggedIds.value, q.id]
  }
  persistRunningSnapshot()
}

function jumpTo(idx: number) {
  if (idx < 0 || idx >= examQuestions.value.length) return
  currentIndex.value = idx
  persistRunningSnapshot()
}

async function submitExam(reason: 'manual' | 'timeout' = 'manual') {
  if (phase.value !== 'running') return
  stopTimer()
  handInReason.value = reason
  phase.value = 'grading'
  gradingError.value = ''
  const seq = activeSeq
  const toGrade = examQuestions.value.filter((q) => (answersById.value[q.id] ?? []).length > 0)
  gradingDone.value = 0
  gradingTotal.value = toGrade.length
  const nextOutcomes: Record<number, MockExamOutcome> = {}

  let failedCount = 0
  for (const q of toGrade) {
    if (seq !== activeSeq) return
    const answer = [...(answersById.value[q.id] ?? [])]
    try {
      const res = await learningApi.submitAnswer(q.id, answer)
      if (seq !== activeSeq) return
      nextOutcomes[q.id] = {
        questionId: q.id,
        selected: answer,
        correct: Boolean(res?.correct),
        correctAnswer: Array.isArray(res?.correctAnswer) ? res.correctAnswer : [],
        explanation: res?.explanation,
      }
    } catch {
      failedCount++
    } finally {
      gradingDone.value++
    }
  }

  if (seq !== activeSeq) return
  outcomesById.value = nextOutcomes
  examResult.value = summarizeMockExamResults(examQuestions.value, nextOutcomes)
  clearMockExamSnapshot()
  phase.value = 'result'
  if (failedCount > 0) {
    gradingError.value = `有 ${failedCount} 题判分请求网络异常，暂未计入得分，请检查连接后重试。`
  }
  window.dispatchEvent(new Event('learning:changed'))
}

function resetToSetup() {
  activeSeq++
  stopTimer()
  clearMockExamSnapshot()
  phase.value = 'setup'
  examQuestions.value = []
  answersById.value = {}
  flaggedIds.value = []
  outcomesById.value = {}
  examResult.value = null
  currentIndex.value = 0
  remainingSeconds.value = 0
  gradingError.value = ''
}

function openWeakGraph(entity?: string) {
  void router.push({
    path: '/knowledge',
    query: {
      weakEdges: '1',
      ...(entity ? { entity } : {}),
    },
  })
}

function openWrongBook() {
  void router.push('/wrong-book')
}

function onMockExamKeydown(event: KeyboardEvent) {
  if (phase.value !== 'running' || !currentQuestion.value) return
  const target = event.target as HTMLElement | null
  if (event.ctrlKey || event.metaKey || event.altKey || target?.closest('input, textarea, select, [contenteditable="true"]')) {
    return
  }
  const num = Number(event.key)
  if (Number.isInteger(num) && num >= 1 && num <= normalizedOptions.value.length) {
    const opt = normalizedOptions.value[num - 1]
    if (opt) {
      event.preventDefault()
      toggleOption(opt.key)
    }
  } else if (event.key === 'ArrowLeft') {
    event.preventDefault()
    jumpTo(currentIndex.value - 1)
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    jumpTo(currentIndex.value + 1)
  }
}

function onSessionChanged() {
  resetToSetup()
}

onMounted(async () => {
  window.addEventListener('keydown', onMockExamKeydown)
  window.addEventListener('session:changed', onSessionChanged)
  await loadCourses()

  if (hasPresetQuestions.value) return
  const restored = readMockExamSnapshot()
  if (restored && restored.questions.length > 0) {
    selectedCourseId.value = restored.courseId
    examCourseName.value = restored.courseName
    examQuestions.value = restored.questions
    answersById.value = restored.answersById || {}
    flaggedIds.value = Array.isArray(restored.flaggedIds) ? restored.flaggedIds : []
    currentIndex.value = Math.min(Math.max(0, restored.currentIndex || 0), restored.questions.length - 1)
    endTimeMs = restored.endTimeMs
    phase.value = 'running'
    if (endTimeMs <= Date.now()) {
      void submitExam('timeout')
    } else {
      startTimer()
    }
  }
})

onBeforeUnmount(() => {
  activeSeq++
  stopTimer()
  window.removeEventListener('keydown', onMockExamKeydown)
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="mock-exam-shell" data-testid="mock-exam-panel" aria-label="课程限时模拟考场">
    <ContentSwapStage
      class="mock-phase-stage"
      :swap-key="phase"
      :order="PHASE_ORDER"
      variant="slide"
    >
    <div v-if="phase === 'setup'" class="mock-setup-card">
      <div class="mock-setup-head">
        <h2>{{ hasPresetQuestions ? `${effectivePresetTitle}（共 ${props.presetQuestionIds!.length} 题）` : '课程限时模拟自测' }}</h2>
        <p>{{ hasPresetQuestions ? '基于错题本筛选题目组卷，期间屏蔽即时正误提示，交卷后统一判分巩固。' : '模拟考场期间屏蔽即时正误与解析剧透，倒计时结束自动交卷，交卷后由服务端统一判分生成薄弱知识点报告。' }}</p>
      </div>

      <div class="mock-setup-grid">
        <label v-if="!hasPresetQuestions" class="mock-field">
          <span>选择考试课程</span>
          <select v-model.number="selectedCourseId" data-testid="mock-exam-course" :disabled="loadingCourses">
            <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.name }}{{ c.term ? ` · ${c.term}` : '' }}</option>
          </select>
        </label>

        <div v-if="!hasPresetQuestions" class="mock-field">
          <span>试卷题量</span>
          <div class="mock-pill-row" role="group" aria-label="试卷题量">
            <button
              type="button"
              class="mock-pill"
              :class="{ active: targetQuestionCount === 6 }"
              data-testid="mock-exam-count-6"
              @click="targetQuestionCount = 6"
            >
              6 题速测
            </button>
            <button
              type="button"
              class="mock-pill"
              :class="{ active: targetQuestionCount === 12 }"
              data-testid="mock-exam-count-12"
              @click="targetQuestionCount = 12"
            >
              12 题整卷
            </button>
          </div>
        </div>

        <div class="mock-field">
          <span>考试限时</span>
          <div class="mock-pill-row" role="group" aria-label="考试限时">
            <button
              type="button"
              class="mock-pill"
              :class="{ active: durationMinutes === 10 }"
              data-testid="mock-exam-duration-10"
              @click="durationMinutes = 10"
            >
              10 分钟
            </button>
            <button
              type="button"
              class="mock-pill"
              :class="{ active: durationMinutes === 20 }"
              data-testid="mock-exam-duration-20"
              @click="durationMinutes = 20"
            >
              20 分钟
            </button>
          </div>
        </div>
      </div>

      <p v-if="setupError" class="mock-error" role="alert"><CircleAlert :size="15" />{{ setupError }}</p>

      <div class="mock-setup-actions">
        <button
          type="button"
          class="button button-dark"
          :disabled="(!selectedCourseId && !hasPresetQuestions) || starting"
          data-testid="mock-exam-start"
          @click="startExam"
        >
          <Sparkles :size="15" aria-hidden="true" />
          <span>{{ starting ? '正在组卷…' : hasPresetQuestions ? '开始限时错题专测' : '开始限时模拟考' }}</span>
        </button>
        <span class="mock-rule-hint">提示：答卷中支持数字键 1~4 选择选项、←/→ 切题，刷新当前标签页自动续考。</span>
      </div>
    </div>

    <template v-else-if="phase === 'running' && currentQuestion">
      <header class="mock-run-topbar">
        <div class="mock-run-meta">
          <strong>{{ examCourseName }} · 限时模拟考</strong>
          <span>已答 {{ answeredTotal }} / {{ examQuestions.length }} 题</span>
        </div>
        <div class="mock-run-controls">
          <span class="mock-countdown" :class="{ 'is-urgent': isUrgentTime }" data-testid="mock-exam-countdown">
            <Clock3 :size="15" aria-hidden="true" />
            {{ countdownLabel }}
          </span>
          <button
            type="button"
            class="button button-dark button-small"
            data-testid="mock-exam-submit"
            @click="submitExam('manual')"
          >
            <Send :size="14" aria-hidden="true" />
            <span>交卷判分</span>
          </button>
        </div>
      </header>

      <div class="mock-nav-strip" role="navigation" aria-label="模拟考答题卡">
        <button
          v-for="(q, idx) in examQuestions"
          :key="q.id"
          type="button"
          class="mock-slot"
          :class="{
            'is-current': idx === currentIndex,
            'is-answered': (answersById[q.id] ?? []).length > 0,
            'is-flagged': flaggedIds.includes(q.id),
          }"
          :data-testid="'mock-exam-slot-' + (idx + 1)"
          @click="jumpTo(idx)"
        >
          {{ String(idx + 1).padStart(2, '0') }}
        </button>
      </div>

      <ContentSwapStage :swap-key="currentIndex" variant="slide">
      <article class="mock-question-card">
        <div class="mock-q-head">
          <div class="mock-q-badges">
            <strong class="mock-q-num">{{ String(currentIndex + 1).padStart(2, '0') }} / {{ examQuestions.length }}</strong>
            <span class="mock-q-tag">{{ questionTypeLabel }}</span>
            <span v-if="currentQuestion.knowledgePoint" class="mock-q-tag is-kp">{{ currentQuestion.knowledgePoint }}</span>
          </div>
          <button
            type="button"
            class="button button-outline button-small"
            :class="{ 'is-flag-active': isFlagged }"
            data-testid="mock-exam-flag"
            @click="toggleFlag"
          >
            <Flag :size="13" aria-hidden="true" />
            <span>{{ isFlagged ? '已标存疑' : '标记存疑' }}</span>
          </button>
        </div>

        <h3 class="mock-q-stem">{{ currentQuestion.stem }}</h3>

        <div class="mock-options">
          <button
            v-for="opt in normalizedOptions"
            :key="opt.key"
            type="button"
            class="mock-opt"
            :class="{ 'is-selected': currentSelected.includes(opt.key) }"
            :aria-pressed="currentSelected.includes(opt.key)"
            :data-testid="'mock-exam-opt-' + opt.key"
            @click="toggleOption(opt.key)"
          >
            <span class="mock-opt-key">{{ opt.key }}</span>
            <span>{{ opt.text }}</span>
          </button>
        </div>

        <footer class="mock-q-foot">
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="currentIndex === 0"
            @click="jumpTo(currentIndex - 1)"
          >
            <ArrowLeft :size="14" aria-hidden="true" />上一题
          </button>
          <span class="mock-blind-note">考试进行中，答案与解析将在交卷后统一揭晓</span>
          <button
            v-if="currentIndex + 1 < examQuestions.length"
            type="button"
            class="button button-dark button-small"
            @click="jumpTo(currentIndex + 1)"
          >
            下一题<ArrowRight :size="14" aria-hidden="true" />
          </button>
          <button
            v-else
            type="button"
            class="button button-dark button-small"
            @click="submitExam('manual')"
          >
            <Send :size="14" aria-hidden="true" />完成并交卷
          </button>
        </footer>
      </article>
      </ContentSwapStage>
    </template>

    <div v-else-if="phase === 'grading'" class="mock-grading-card" role="status">
      <strong>正在由服务端逐题批改答卷…</strong>
      <span>已核验 {{ gradingDone }} / {{ gradingTotal }} 道已作答题目</span>
    </div>

    <div v-else-if="phase === 'result' && examResult" class="mock-result-wrap" data-testid="mock-exam-result">
      <header class="mock-result-head">
        <div>
          <span class="mock-result-badge">
            <CheckCircle2 :size="14" aria-hidden="true" />
            {{ handInReason === 'timeout' ? '已到时间自动交卷' : '模拟考场已交卷' }}
          </span>
          <h2>{{ examCourseName }} · 成绩单：{{ examResult.score }} 分</h2>
          <p>共 {{ examResult.totalQuestions }} 题 · 已答 {{ examResult.answeredCount }} 题 · 未作答 {{ examResult.unansweredCount }} 题 · 答对 {{ examResult.correctCount }} 题（正确率 {{ examResult.accuracy }}%）</p>
        </div>
        <div class="mock-result-actions">
          <button type="button" class="button button-outline button-small" @click="openWrongBook">查看错题本</button>
          <button type="button" class="button button-outline button-small" @click="openWeakGraph(examResult.missedItems[0]?.question.knowledgePoint)">
            <Network :size="14" aria-hidden="true" />修补薄弱知识边
          </button>
          <button type="button" class="button button-dark button-small" @click="resetToSetup">
            <RotateCcw :size="14" aria-hidden="true" />再考一轮
          </button>
        </div>
      </header>

      <p v-if="gradingError" class="mock-error" role="alert"><CircleAlert :size="15" />{{ gradingError }}</p>

      <div v-if="examResult.byKnowledgePoint.length" class="mock-kp-panel">
        <h3>分知识点得分分布</h3>
        <div class="mock-kp-grid">
          <div v-for="kp in examResult.byKnowledgePoint" :key="kp.name" class="mock-kp-row">
            <div class="mock-kp-meta">
              <strong>{{ kp.name }}</strong>
              <span>{{ kp.correct }} / {{ kp.total }} 题（{{ kp.accuracy }}%）</span>
            </div>
            <div class="mock-kp-bar">
              <i :style="{ width: kp.accuracy + '%' }"></i>
            </div>
          </div>
        </div>
      </div>

      <div v-if="examResult.missedItems.length" class="mock-missed-panel">
        <h3>错题与未作答复盘（{{ examResult.missedItems.length }} 题）</h3>
        <article v-for="item in examResult.missedItems" :key="item.question.id" class="mock-missed-item">
          <div class="mock-missed-top">
            <span class="mock-missed-tag">{{ item.outcome ? '答错' : '未作答' }}</span>
            <span v-if="item.question.knowledgePoint" class="mock-q-tag is-kp">{{ item.question.knowledgePoint }}</span>
          </div>
          <strong>{{ item.question.stem }}</strong>
          <p v-if="item.outcome" class="mock-missed-detail">
            你的作答：{{ item.outcome.selected.join('、') || '未选' }} ｜ 正确答案：{{ item.outcome.correctAnswer.join('、') }}
          </p>
          <p v-if="item.outcome?.explanation" class="mock-missed-explain">{{ item.outcome.explanation }}</p>
        </article>
      </div>
      <p v-else class="mock-perfect-note">太棒了！本轮模拟考全部题目均答对。</p>
    </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.mock-exam-shell {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.mock-phase-stage {
  min-width: 0;
}
.mock-phase-stage :deep(.content-swap-body) {
  display: grid;
  gap: 14px;
}
.mock-setup-card,
.mock-question-card,
.mock-grading-card,
.mock-result-wrap {
  display: grid;
  gap: 16px;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
}
.mock-setup-head h2,
.mock-result-head h2 {
  margin: 0;
  font-size: var(--fs-title);
  color: var(--text);
}
.mock-setup-head p,
.mock-result-head p {
  margin: 6px 0 0;
  font-size: var(--fs-small);
  line-height: 1.55;
  color: var(--text-muted);
}
.mock-setup-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 14px;
}
.mock-field {
  display: grid;
  gap: 8px;
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--text);
}
.mock-field select {
  height: var(--control-height);
  padding: 0 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
}
.mock-pill-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.mock-pill {
  padding: 7px 14px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion), color var(--motion);
}
.mock-pill.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.mock-setup-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.mock-rule-hint {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.mock-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  padding: 8px 12px;
  border-radius: var(--radius-sm);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-small);
}
.mock-run-topbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  padding: 12px 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
}
.mock-run-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  font-size: var(--fs-small);
  color: var(--text-muted);
}
.mock-run-meta strong {
  color: var(--text);
}
.mock-run-controls {
  display: flex;
  align-items: center;
  gap: 10px;
}
.mock-countdown {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 12px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-body);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.mock-countdown.is-urgent {
  background: var(--danger-soft);
  color: var(--danger-strong);
}
.mock-nav-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 10px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
}
.mock-slot {
  min-width: 38px;
  height: 32px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.mock-slot.is-answered {
  border-color: var(--dock-selected-border);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.mock-slot.is-flagged {
  border-color: var(--warning);
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.mock-slot.is-current {
  border-color: var(--accent);
  box-shadow: var(--focus-ring);
}
.mock-q-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mock-q-badges {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.mock-q-num {
  font-size: var(--fs-body);
  font-variant-numeric: tabular-nums;
  color: var(--accent-strong);
}
.mock-q-tag {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.mock-q-tag.is-kp {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.is-flag-active {
  border-color: var(--warning);
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.mock-q-stem {
  margin: 0;
  font-size: var(--fs-title-sm);
  line-height: 1.6;
  color: var(--text);
  overflow-wrap: anywhere;
}
.mock-options {
  display: grid;
  gap: 8px;
}
.mock-opt {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  padding: 11px 14px;
  text-align: left;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-body);
  line-height: 1.5;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}
.mock-opt:hover {
  border-color: var(--border-focus);
}
.mock-opt.is-selected {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.mock-opt-key {
  flex: none;
  font-weight: 700;
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}
.mock-q-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--border-soft);
}
.mock-blind-note {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.mock-grading-card {
  justify-items: center;
  text-align: center;
  padding: 36px 20px;
  color: var(--text);
  font-size: var(--fs-body);
}
.mock-grading-card span {
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}
.mock-result-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.mock-result-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-bottom: 6px;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.mock-result-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.mock-kp-panel,
.mock-missed-panel {
  display: grid;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--border-soft);
}
.mock-kp-panel h3,
.mock-missed-panel h3 {
  margin: 0;
  font-size: var(--fs-body);
  color: var(--text);
}
.mock-kp-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
}
.mock-kp-row {
  display: grid;
  gap: 6px;
  padding: 10px 12px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
}
.mock-kp-meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.mock-kp-bar {
  height: 6px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}
.mock-kp-bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
}
.mock-missed-item {
  display: grid;
  gap: 6px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
}
.mock-missed-top {
  display: flex;
  align-items: center;
  gap: 6px;
}
.mock-missed-tag {
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.mock-missed-detail {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.mock-missed-explain {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-caption);
  line-height: 1.55;
}
.mock-perfect-note {
  margin: 0;
  padding: 14px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 600;
}
@media (prefers-reduced-motion: reduce) {
  .mock-pill,
  .mock-opt {
    transition: none;
  }
}
</style>
