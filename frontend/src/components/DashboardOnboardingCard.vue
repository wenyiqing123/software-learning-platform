<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowRight, BookOpen, CalendarCheck, CheckCircle2, CircleX, Compass, Sparkles, X } from '@lucide/vue'
import { learningApi, type Course } from '../api/client'
import { rememberLearningContext } from '../domain/learningContext'
import ContentSwapStage from './ContentSwapStage.vue'

interface OnboardingPoint {
  id: number
  courseId?: number
  name: string
  graphEntity?: string
}
interface OnboardingOption {
  key: string
  text: string
}
interface OnboardingQuestion {
  id: number
  courseId?: number
  knowledgePointId?: number
  type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | string
  stem: string
  options: OnboardingOption[]
  knowledgePoint?: string
}
interface SubmitOutcome {
  questionId: number
  selected: string[]
  correct: boolean
  correctAnswer: string[]
  explanation?: string
}

const props = defineProps<{
  points: OnboardingPoint[]
}>()

const emit = defineEmits<{
  'session-started': []
  dismiss: []
}>()

const router = useRouter()

const loadingCourses = ref(false)
const courses = ref<Course[]>([])
const selectedCourseId = ref<number | null>(null)
const loadingQuestions = ref(false)
const questionsError = ref('')
const starterQuestions = ref<OnboardingQuestion[]>([])
const currentIdx = ref(0)
const questionDir = ref<1 | -1>(1)
const selectedById = ref<Record<number, string[]>>({})
const outcomesById = ref<Record<number, SubmitOutcome>>({})
const submitting = ref(false)
const submitError = ref('')
const generatingPlan = ref(false)

const displayCourses = computed<Course[]>(() => {
  if (courses.value.length > 0) return courses.value
  const map = new Map<number, Course>()
  for (const kp of props.points) {
    if (kp.courseId && !map.has(kp.courseId)) {
      map.set(kp.courseId, {
        id: kp.courseId,
        code: `C${kp.courseId}`,
        name: `课程 #${kp.courseId}`,
        term: '',
      })
    }
  }
  return Array.from(map.values())
})

watch(
  [selectedCourseId, currentIdx],
  ([nextCourseId, nextIdx], [prevCourseId, prevIdx]) => {
    if (nextCourseId !== prevCourseId) {
      const nextPos = displayCourses.value.findIndex((c) => c.id === nextCourseId)
      const prevPos = displayCourses.value.findIndex((c) => c.id === prevCourseId)
      questionDir.value = nextPos !== -1 && prevPos !== -1 && nextPos < prevPos ? -1 : 1
      return
    }
    if (nextIdx !== prevIdx) {
      questionDir.value = nextIdx > prevIdx ? 1 : -1
    }
  },
  { flush: 'sync' },
)

const selectedCourse = computed(() =>
  displayCourses.value.find((c) => c.id === selectedCourseId.value) ?? null,
)
const currentQuestion = computed(() => starterQuestions.value[currentIdx.value] ?? null)
const isMultiple = computed(() => String(currentQuestion.value?.type || '').toUpperCase() === 'MULTIPLE')
const currentSelected = computed(() =>
  currentQuestion.value ? selectedById.value[currentQuestion.value.id] ?? [] : [],
)
const currentOutcome = computed(() =>
  currentQuestion.value ? outcomesById.value[currentQuestion.value.id] ?? null : null,
)
const answeredCount = computed(() => Object.keys(outcomesById.value).length)
const correctCount = computed(() =>
  Object.values(outcomesById.value).filter((o) => o.correct).length,
)

const normalizedOptions = computed<OnboardingOption[]>(() => {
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

async function loadCoursesCatalog() {
  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.courses !== 'function') return
  loadingCourses.value = true
  try {
    const list = await (apiRecord.courses as () => Promise<Course[]>)()
    courses.value = Array.isArray(list) ? list : []
  } catch {
    courses.value = []
  } finally {
    loadingCourses.value = false
  }
}

async function chooseCourse(course: Course) {
  selectedCourseId.value = course.id
  emit('session-started')
  const firstKp = props.points.find((p) => p.courseId === course.id)
  rememberLearningContext({
    courseId: course.id,
    courseTitle: course.name,
    ...(firstKp ? { knowledgePointId: firstKp.id, knowledgePointTitle: firstKp.name, entity: firstKp.graphEntity || firstKp.name } : {}),
  })

  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.questions !== 'function') return
  loadingQuestions.value = true
  questionsError.value = ''
  starterQuestions.value = []
  currentIdx.value = 0
  selectedById.value = {}
  outcomesById.value = {}
  submitError.value = ''
  try {
    const list = await (apiRecord.questions as (kpId?: number, cId?: number) => Promise<OnboardingQuestion[]>)(undefined, course.id)
    starterQuestions.value = Array.isArray(list) ? list.slice(0, 3) : []
  } catch {
    questionsError.value = '首测定级题暂时无法加载，可直接进入课程章节阅读。'
  } finally {
    loadingQuestions.value = false
  }
}

function toggleOption(key: string) {
  const q = currentQuestion.value
  if (!q || submitting.value || currentOutcome.value) return
  const prev = selectedById.value[q.id] ?? []
  const next = isMultiple.value
    ? (prev.includes(key) ? prev.filter((item) => item !== key) : [...prev, key].sort())
    : [key]
  selectedById.value = { ...selectedById.value, [q.id]: next }
  submitError.value = ''
}

async function submitStarterAnswer() {
  const q = currentQuestion.value
  const answer = currentSelected.value
  if (!q || !answer.length || submitting.value || currentOutcome.value) return
  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.submitAnswer !== 'function') return
  submitting.value = true
  submitError.value = ''
  try {
    emit('session-started')
    const data = await (apiRecord.submitAnswer as (qId: number, ans: string[]) => Promise<{
      questionId?: number
      correct?: boolean
      correctAnswer?: string[]
      explanation?: string
    }>)(q.id, [...answer])
    outcomesById.value = {
      ...outcomesById.value,
      [q.id]: {
        questionId: q.id,
        selected: [...answer],
        correct: Boolean(data?.correct),
        correctAnswer: Array.isArray(data?.correctAnswer) ? data.correctAnswer : [],
        explanation: data?.explanation,
      },
    }
    window.dispatchEvent(new Event('learning:changed'))
  } catch {
    submitError.value = '判分请求暂时失败，请重试。'
  } finally {
    submitting.value = false
  }
}

async function generateStarterPlan() {
  if (generatingPlan.value) return
  const apiRecord = learningApi as Record<string, unknown>
  generatingPlan.value = true
  try {
    if (typeof apiRecord.generateStudyPlan === 'function') {
      await (apiRecord.generateStudyPlan as (mins: number) => Promise<unknown>)(15)
      window.dispatchEvent(new Event('learning:changed'))
    }
    void router.push('/study-plan')
  } catch {
    void router.push('/study-plan')
  } finally {
    generatingPlan.value = false
  }
}

function openSelectedCourseReading() {
  if (selectedCourseId.value) {
    void router.push({ path: '/courses', query: { courseId: String(selectedCourseId.value) } })
  } else {
    void router.push('/courses')
  }
}

onMounted(() => {
  void loadCoursesCatalog()
})
</script>

<template>
  <section class="onboarding-card" data-testid="dashboard-onboarding-card" aria-label="新学习者首测破冰引导">
    <header class="onboarding-head">
      <div class="onboarding-title-wrap">
        <span class="onboarding-badge"><Compass :size="14" aria-hidden="true" />首次学习引导</span>
        <h2>30 秒选课与首测破冰</h2>
        <p>选一门主力课程并完成 1~3 道定级快测，立即点亮个人掌握图谱、记忆保持度与今日学习计划。</p>
      </div>
      <button
        type="button"
        class="onboarding-dismiss"
        data-testid="onboarding-dismiss"
        aria-label="收起首次学习引导"
        @click="emit('dismiss')"
      >
        <X :size="15" aria-hidden="true" />
        <span>稍后再测</span>
      </button>
    </header>

    <div class="onboarding-step">
      <div class="onboarding-step-head">
        <strong>步骤 1 · 选择首门主力课程</strong>
        <span v-if="selectedCourse" class="onboarding-picked-hint">已选：{{ selectedCourse.name }}</span>
      </div>
      <p v-if="loadingCourses && !displayCourses.length" class="onboarding-muted">正在加载课程目录…</p>
      <div v-else class="onboarding-course-pills" role="group" aria-label="选择首门主力课程">
        <button
          v-for="course in displayCourses"
          :key="course.id"
          type="button"
          class="onboarding-course-pill"
          :class="{ active: selectedCourseId === course.id }"
          :aria-pressed="selectedCourseId === course.id"
          :data-testid="'onboarding-course-' + course.id"
          @click="chooseCourse(course)"
        >
          {{ course.name }}
        </button>
      </div>
    </div>

    <div v-if="selectedCourseId" class="onboarding-step onboarding-quiz-box">
      <div class="onboarding-step-head">
        <strong>步骤 2 · 定级快测（已核对 {{ answeredCount }}/{{ starterQuestions.length || 3 }} · 答对 {{ correctCount }} 题）</strong>
        <div v-if="starterQuestions.length > 1" class="onboarding-q-tabs" role="tablist" aria-label="破冰题切换">
          <button
            v-for="(q, idx) in starterQuestions"
            :key="q.id"
            type="button"
            class="onboarding-q-tab"
            :class="{
              active: idx === currentIdx,
              'is-right': Boolean(outcomesById[q.id]?.correct),
              'is-wrong': Boolean(outcomesById[q.id] && !outcomesById[q.id]?.correct),
            }"
            :data-testid="'onboarding-step-' + (idx + 1)"
            @click="currentIdx = idx"
          >
            第 {{ idx + 1 }} 题
          </button>
        </div>
      </div>

      <ContentSwapStage
        class="onboarding-quiz-stage"
        :swap-key="`${selectedCourseId ?? ''}-${currentIdx}`"
        :direction="questionDir"
        variant="slide"
      >
      <p v-if="loadingQuestions" class="onboarding-muted">正在抽选该课程核心定级真题…</p>
      <p v-else-if="questionsError" class="onboarding-error" role="alert">{{ questionsError }}</p>
      <template v-else-if="currentQuestion">
        <p class="onboarding-stem">
          <span class="onboarding-qtype">{{ isMultiple ? '多选' : (currentQuestion.type === 'SINGLE' ? '单选' : '判断') }}</span>
          {{ currentQuestion.stem }}
        </p>
        <div class="onboarding-options">
          <button
            v-for="opt in normalizedOptions"
            :key="opt.key"
            type="button"
            class="onboarding-opt"
            :class="{
              selected: currentSelected.includes(opt.key),
              correct: Boolean(currentOutcome && currentOutcome.correctAnswer.includes(opt.key)),
              wrong: Boolean(currentOutcome && currentSelected.includes(opt.key) && !currentOutcome.correctAnswer.includes(opt.key)),
            }"
            :disabled="Boolean(currentOutcome) || submitting"
            :data-testid="'onboarding-opt-' + opt.key"
            @click="toggleOption(opt.key)"
          >
            <span class="onboarding-opt-key">{{ opt.key }}</span>
            <span>{{ opt.text }}</span>
          </button>
        </div>

        <p v-if="submitError" class="onboarding-error" role="alert">{{ submitError }}</p>

        <div v-if="currentOutcome" class="onboarding-verdict" :class="currentOutcome.correct ? 'is-right' : 'is-wrong'">
          <div class="onboarding-verdict-head">
            <CheckCircle2 v-if="currentOutcome.correct" :size="15" aria-hidden="true" />
            <CircleX v-else :size="15" aria-hidden="true" />
            <strong>{{ currentOutcome.correct ? '回答正确 · 已同步点亮概览掌握度' : `回答有误（正确答案：${currentOutcome.correctAnswer.join('、')}）` }}</strong>
          </div>
          <p v-if="currentOutcome.explanation">{{ currentOutcome.explanation }}</p>
        </div>

        <div class="onboarding-actions">
          <button
            v-if="!currentOutcome"
            type="button"
            class="button button-dark button-small"
            :disabled="!currentSelected.length || submitting"
            data-testid="onboarding-submit"
            @click="submitStarterAnswer"
          >
            <Sparkles :size="14" aria-hidden="true" />
            <span>{{ submitting ? '判分中…' : '提交核对并点亮图谱' }}</span>
          </button>
          <button
            v-else-if="currentIdx + 1 < starterQuestions.length"
            type="button"
            class="button button-dark button-small"
            data-testid="onboarding-next-q"
            @click="currentIdx += 1"
          >
            <span>继续下一题（{{ currentIdx + 2 }}/{{ starterQuestions.length }}）</span>
            <ArrowRight :size="14" aria-hidden="true" />
          </button>

          <button
            type="button"
            class="button button-outline button-small"
            :disabled="generatingPlan"
            data-testid="onboarding-generate-plan"
            @click="generateStarterPlan"
          >
            <CalendarCheck :size="14" aria-hidden="true" />
            <span>{{ generatingPlan ? '生成计划中…' : '一键生成 15 分钟今日计划' }}</span>
          </button>
          <button
            type="button"
            class="text-button"
            data-testid="onboarding-open-course"
            @click="openSelectedCourseReading"
          >
            <BookOpen :size="14" aria-hidden="true" />
            <span>直接进入课程阅读</span>
          </button>
        </div>
      </template>
      </ContentSwapStage>
    </div>
  </section>
</template>

<style scoped>
.onboarding-card {
  display: grid;
  gap: 14px;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--dock-selected-border);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}
.onboarding-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.onboarding-title-wrap {
  display: grid;
  gap: 4px;
  min-width: 0;
}
.onboarding-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  width: fit-content;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.onboarding-title-wrap h2 {
  margin: 0;
  font-size: var(--fs-title-sm);
  font-weight: 700;
  color: var(--text);
}
.onboarding-title-wrap p {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.55;
  color: var(--text-muted);
}
.onboarding-dismiss {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 10px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: border-color var(--motion), color var(--motion);
}
.onboarding-dismiss:hover {
  border-color: var(--border-strong);
  color: var(--text);
}
.onboarding-step {
  display: grid;
  gap: 10px;
}
.onboarding-quiz-box {
  padding: 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}
.onboarding-quiz-stage {
  min-width: 0;
}
.onboarding-quiz-stage :deep(.content-swap-body) {
  display: grid;
  gap: 10px;
}
.onboarding-step-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-small);
  color: var(--text);
}
.onboarding-picked-hint {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.onboarding-course-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.onboarding-course-pill {
  padding: 6px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion), color var(--motion);
}
.onboarding-course-pill:hover {
  border-color: var(--border-focus);
}
.onboarding-course-pill.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.onboarding-q-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.onboarding-q-tab {
  padding: 3px 9px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.onboarding-q-tab.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.onboarding-q-tab.is-right {
  border-color: var(--border-focus);
  color: var(--accent-strong);
}
.onboarding-q-tab.is-wrong {
  border-color: var(--danger);
  color: var(--danger);
}
.onboarding-stem {
  margin: 0;
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.55;
  color: var(--text);
  overflow-wrap: anywhere;
}
.onboarding-qtype {
  display: inline-block;
  margin-right: 6px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.onboarding-options {
  display: grid;
  gap: 8px;
}
.onboarding-opt {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  padding: 8px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}
.onboarding-opt:hover:not(:disabled) {
  border-color: var(--border-focus);
}
.onboarding-opt.selected {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.onboarding-opt.correct {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.onboarding-opt.wrong {
  border-color: var(--danger);
  background: var(--danger-soft);
  color: var(--danger);
}
.onboarding-opt-key {
  flex: none;
  font-size: var(--fs-caption);
  font-weight: 700;
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}
.onboarding-verdict {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.55;
}
.onboarding-verdict.is-right {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.onboarding-verdict.is-wrong {
  background: var(--danger-soft);
  color: var(--danger);
}
.onboarding-verdict-head {
  display: flex;
  align-items: center;
  gap: 6px;
}
.onboarding-verdict p {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text);
}
.onboarding-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.onboarding-muted {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text-muted);
}
.onboarding-error {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--danger);
}
@media (prefers-reduced-motion: reduce) {
  .onboarding-dismiss,
  .onboarding-course-pill,
  .onboarding-opt {
    transition: none;
  }
}
</style>
