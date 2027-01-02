<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowRight, CheckCircle2, ChevronDown, ChevronUp, CircleX, ListChecks } from '@lucide/vue'
import { apiError } from '../api/client'
import { courseDomainApi } from '../api/domainServices'
import ContentSwapStage from './ContentSwapStage.vue'

interface QuizOption {
  key: string
  text: string
}
interface InlineQuestion {
  id: number
  type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | 'JUDGE'
  stem: string
  options: QuizOption[]
}
interface InlineSubmitOutcome {
  questionId: number
  selected: string[]
  correct: boolean
  correctAnswer: string[]
  explanation?: string
}

const props = defineProps<{
  knowledgePointId: number
  knowledgePointName: string
  hasNextSection: boolean
}>()

const emit = defineEmits<{
  'next-section': []
}>()

const expanded = ref(false)
const loading = ref(false)
const loadedForKpId = ref<number | null>(null)
const error = ref('')
const submitError = ref('')
const submitting = ref(false)
const questions = ref<InlineQuestion[]>([])
const currentIdx = ref(0)
const selectedById = ref<Record<number, string[]>>({})
const outcomesById = ref<Record<number, InlineSubmitOutcome>>({})
let reqSeq = 0

const currentQuestion = computed(() => questions.value[currentIdx.value] ?? null)
const isMultiple = computed(() => currentQuestion.value?.type === 'MULTIPLE')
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

function resetAll() {
  reqSeq++
  expanded.value = false
  loading.value = false
  loadedForKpId.value = null
  error.value = ''
  submitError.value = ''
  submitting.value = false
  questions.value = []
  currentIdx.value = 0
  selectedById.value = {}
  outcomesById.value = {}
}

watch(() => props.knowledgePointId, () => {
  resetAll()
})

async function loadInlineQuestions() {
  if (!props.knowledgePointId) return
  const seq = ++reqSeq
  loading.value = true
  error.value = ''
  try {
    const data = await courseDomainApi.getInlineQuizzes<InlineQuestion[]>({
      knowledgePointId: props.knowledgePointId,
    })
    if (seq !== reqSeq) return
    questions.value = Array.isArray(data) ? data.slice(0, 3) : []
    loadedForKpId.value = props.knowledgePointId
    currentIdx.value = 0
  } catch (cause) {
    if (seq === reqSeq) {
      error.value = apiError(cause, '本节自测题暂时无法加载，请稍后重试。')
    }
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

async function toggleExpand() {
  expanded.value = !expanded.value
  if (expanded.value && loadedForKpId.value !== props.knowledgePointId && !loading.value) {
    await loadInlineQuestions()
  }
}

function toggleOption(key: string) {
  const q = currentQuestion.value
  if (!q || submitting.value || currentOutcome.value) return
  const prev = selectedById.value[q.id] ?? []
  const next = isMultiple.value
    ? (prev.includes(key) ? prev.filter((item) => item !== key) : [...prev, key])
    : [key]
  selectedById.value = { ...selectedById.value, [q.id]: next }
  submitError.value = ''
}

async function submitCurrent() {
  const q = currentQuestion.value
  const answer = currentSelected.value
  if (!q || !answer.length || submitting.value || currentOutcome.value) return
  const seq = reqSeq
  submitting.value = true
  submitError.value = ''
  try {
    const data = await courseDomainApi.submitInlineQuiz<{
      questionId: number
      correct: boolean
      correctAnswer: string[]
      explanation?: string
    }>(q.id, answer)
    if (seq !== reqSeq) return
    window.dispatchEvent(new Event('learning:changed'))
    outcomesById.value = {
      ...outcomesById.value,
      [q.id]: {
        questionId: q.id,
        selected: [...answer],
        correct: Boolean(data.correct),
        correctAnswer: Array.isArray(data.correctAnswer) ? data.correctAnswer : [],
        explanation: data.explanation,
      },
    }
  } catch (cause) {
    if (seq === reqSeq) {
      submitError.value = apiError(cause, '提交自测答案失败，请稍后重试。')
    }
  } finally {
    if (seq === reqSeq) submitting.value = false
  }
}
</script>

<template>
  <section class="inline-quiz-card no-print" data-testid="course-inline-quiz" aria-label="本节即时微自测">
    <div class="inline-quiz-head">
      <div class="inline-quiz-title">
        <ListChecks :size="16" aria-hidden="true" />
        <div>
          <strong>本节即时自测 · {{ knowledgePointName }}</strong>
          <small v-if="questions.length">已核对 {{ answeredCount }}/{{ questions.length }} · 答对 {{ correctCount }} 题</small>
          <small v-else>读完顺手做 2~3 道同知识点快测，当场检验理解</small>
        </div>
      </div>
      <button
        type="button"
        class="button button-outline button-small"
        data-testid="course-inline-quiz-toggle"
        :aria-expanded="expanded"
        @click="toggleExpand"
      >
        <component :is="expanded ? ChevronUp : ChevronDown" :size="14" aria-hidden="true" />
        <span>{{ expanded ? '收起自测' : '展开自测' }}</span>
      </button>
    </div>

    <div v-if="expanded" class="inline-quiz-body">
      <p v-if="loading" class="inline-quiz-muted" role="status">正在读取本节自测题…</p>
      <div v-else-if="error" class="inline-quiz-error" role="alert">
        <span>{{ error }}</span>
        <button type="button" class="text-button" @click="loadInlineQuestions">重试</button>
      </div>
      <p v-else-if="!questions.length" class="inline-quiz-muted">本节暂未配置关联自测题。</p>
      <template v-else-if="currentQuestion">
        <div v-if="questions.length > 1" class="inline-quiz-tabs" role="tablist" aria-label="本节自测题切换">
          <button
            v-for="(q, idx) in questions"
            :key="q.id"
            type="button"
            class="inline-quiz-tab"
            :class="{
              active: idx === currentIdx,
              'is-correct': Boolean(outcomesById[q.id]?.correct),
              'is-wrong': Boolean(outcomesById[q.id] && !outcomesById[q.id]?.correct),
            }"
            :data-testid="`inline-quiz-step-${idx + 1}`"
            @click="currentIdx = idx"
          >
            第 {{ idx + 1 }} 题
          </button>
        </div>

        <ContentSwapStage
          class="inline-quiz-stage"
          :swap-key="currentIdx"
          :disabled="loading"
          variant="slide"
        >
        <div class="inline-quiz-question">
          <p class="inline-quiz-stem">
            <span class="inline-quiz-type">{{ isMultiple ? '多选' : (currentQuestion.type === 'SINGLE' ? '单选' : '判断') }}</span>
            {{ currentQuestion.stem }}
          </p>
          <div class="inline-quiz-options">
            <button
              v-for="opt in currentQuestion.options"
              :key="opt.key"
              type="button"
              class="inline-quiz-opt"
              :class="{
                selected: currentSelected.includes(opt.key),
                correct: Boolean(currentOutcome && currentOutcome.correctAnswer.includes(opt.key)),
                wrong: Boolean(currentOutcome && currentSelected.includes(opt.key) && !currentOutcome.correctAnswer.includes(opt.key)),
              }"
              :disabled="Boolean(currentOutcome) || submitting"
              :data-testid="`inline-quiz-opt-${opt.key}`"
              @click="toggleOption(opt.key)"
            >
              <span class="inline-opt-key">{{ opt.key }}</span>
              <span>{{ opt.text }}</span>
            </button>
          </div>
        </div>

        <p v-if="submitError" class="inline-quiz-error" role="alert">{{ submitError }}</p>

        <div v-if="currentOutcome" class="inline-quiz-verdict" :class="currentOutcome.correct ? 'is-correct' : 'is-wrong'">
          <div class="inline-verdict-head">
            <CheckCircle2 v-if="currentOutcome.correct" :size="15" aria-hidden="true" />
            <CircleX v-else :size="15" aria-hidden="true" />
            <strong>{{ currentOutcome.correct ? '回答正确' : `回答有误（正确答案：${currentOutcome.correctAnswer.join('、')}）` }}</strong>
          </div>
          <p v-if="currentOutcome.explanation">{{ currentOutcome.explanation }}</p>
        </div>

        <div class="inline-quiz-actions">
          <button
            v-if="!currentOutcome"
            type="button"
            class="button button-dark button-small"
            :disabled="!currentSelected.length || submitting"
            data-testid="inline-quiz-submit"
            @click="submitCurrent"
          >
            {{ submitting ? '判分中…' : '提交核对' }}
          </button>
          <button
            v-else-if="currentIdx + 1 < questions.length"
            type="button"
            class="button button-dark button-small"
            data-testid="inline-quiz-next"
            @click="currentIdx += 1"
          >
            <span>下一题</span>
            <ArrowRight :size="13" aria-hidden="true" />
          </button>
          <button
            v-else-if="hasNextSection"
            type="button"
            class="button button-dark button-small"
            data-testid="inline-quiz-next-section"
            @click="emit('next-section')"
          >
            <span>完成本节自测 · 进入下一节</span>
            <ArrowRight :size="13" aria-hidden="true" />
          </button>
        </div>
        </ContentSwapStage>
      </template>
    </div>
  </section>
</template>

<style scoped>
.inline-quiz-card {
  display: grid;
  gap: 12px;
  margin-top: 24px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
}
.inline-quiz-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}
.inline-quiz-title {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
}
.inline-quiz-title > div {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.inline-quiz-title small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.inline-quiz-body {
  display: grid;
  gap: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border-soft);
}
.inline-quiz-stage {
  min-width: 0;
}
.inline-quiz-stage :deep(.content-swap-body) {
  display: grid;
  gap: 12px;
}
.inline-quiz-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.inline-quiz-tab {
  padding: 4px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.inline-quiz-tab.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.inline-quiz-tab.is-correct {
  border-color: var(--border-focus);
  color: var(--accent-strong);
}
.inline-quiz-tab.is-wrong {
  border-color: var(--danger);
  color: var(--danger);
}
.inline-quiz-question {
  display: grid;
  gap: 10px;
}
.inline-quiz-stem {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.55;
  overflow-wrap: anywhere;
}
.inline-quiz-type {
  display: inline-block;
  margin-right: 6px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.inline-quiz-options {
  display: grid;
  gap: 8px;
}
.inline-quiz-opt {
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
.inline-quiz-opt:hover:not(:disabled) {
  border-color: var(--border-focus);
}
.inline-quiz-opt.selected {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.inline-quiz-opt.correct {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.inline-quiz-opt.wrong {
  border-color: var(--danger);
  background: var(--danger-soft);
  color: var(--danger);
}
.inline-opt-key {
  flex: none;
  font-weight: 700;
  font-size: var(--fs-caption);
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}
.inline-quiz-verdict {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.55;
}
.inline-quiz-verdict.is-correct {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.inline-quiz-verdict.is-wrong {
  background: var(--danger-soft);
  color: var(--danger);
}
.inline-verdict-head {
  display: flex;
  align-items: center;
  gap: 6px;
}
.inline-quiz-verdict p {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-caption);
}
.inline-quiz-muted {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.inline-quiz-error {
  margin: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: var(--fs-caption);
}
.inline-quiz-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
@media (prefers-reduced-motion: reduce) {
  .inline-quiz-opt {
    transition: none;
  }
}
</style>
