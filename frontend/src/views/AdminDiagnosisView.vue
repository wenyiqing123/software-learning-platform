<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { CircleAlert, Plus, Save, Trash2 } from '@lucide/vue'
import { api, apiError, type ConfiguredQuizDiagnosis } from '../api/client'
import { formatFeedbackSourceLabel, hasFeedbackContextSignal, parseTeachingFeedbackQuery } from '../domain/teachingFeedback'
import SectionHeading from '../components/SectionHeading.vue'
import FeedbackState from '../components/FeedbackState.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import { useObservableProgress } from '../composables/useObservableProgress'
import { useUnsavedChanges } from '../composables/useUnsavedChanges'

interface Course { id: number; name: string; term: string }
interface Point { id: number; name: string; enabled: boolean }
interface Option { key: string; text: string }
interface Question { id: number; courseId: number; knowledgePointId?: number; stem: string; options: Option[]; answer: string[]; enabled: boolean }
interface Draft { optionKey: string; knowledgePointId: number | null; rationale: string }

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const route = useRoute()
const feedbackContext = parseTeachingFeedbackQuery(route?.query as Record<string, unknown> | undefined)
const queryCourseId = feedbackContext.courseId ?? null
const feedbackDismissed = ref(false)
const showFeedbackBanner = computed(() => !feedbackDismissed.value && hasFeedbackContextSignal(feedbackContext))
const feedbackSourceLabel = formatFeedbackSourceLabel(feedbackContext.source)
let feedbackApplied = false

const loading = ref(true)
const initProgress = useObservableProgress({ mode: 'stepped', delayMs: 150, completeHoldMs: 360 })
const saving = ref(false)
const authorized = ref(false)
const forbidden = ref(false)
const error = ref('')
const notice = ref('')
const courses = ref<Course[]>([])
const points = ref<Point[]>([])
const questions = ref<Question[]>([])
const configurations = ref<ConfiguredQuizDiagnosis[]>([])
const courseId = ref<number | null>(null)
const questionId = ref<number | null>(null)
const drafts = ref<Draft[]>([])
const baselineDrafts = ref('')
let questionDataSeq = 0
let configurationSeq = 0

const isDirty = computed(() => baselineDrafts.value !== '' && JSON.stringify(drafts.value) !== baselineDrafts.value)
const { confirmIfDirty } = useUnsavedChanges(isDirty)

const selectedQuestion = computed(() => questions.value.find(question => question.id === questionId.value))
const distractors = computed(() => selectedQuestion.value?.options.filter(option => !selectedQuestion.value?.answer.includes(option.key)) ?? [])
const availablePoints = computed(() => points.value.filter(point => point.enabled))

function failure(cause: unknown) {
  const err = cause as { response?: { data?: { message?: unknown; detail?: unknown } } }
  const msg = err?.response?.data?.message || err?.response?.data?.detail
  return typeof msg === 'string' && msg.trim() ? msg : '错因关联配置暂时不可用，请稍后重试。'
}
function clearEditor() { configurations.value = []; drafts.value = []; baselineDrafts.value = ''; questionId.value = null }

async function loadQuestionData(onStep?: (label: string) => void) {
  const seq = ++questionDataSeq
  const selectedCourseId = courseId.value
  if (!selectedCourseId) { points.value = []; questions.value = []; clearEditor(); return }
  clearEditor(); error.value = ''
  try {
    const [pointResponse, questionResponse] = await Promise.all([
      api.get<Point[]>('/admin/knowledge-points', { params: { courseId: selectedCourseId } }).finally(() => onStep?.('正在加载知识点与题目…')),
      api.get<Question[]>('/admin/questions', { params: { courseId: selectedCourseId } }).finally(() => onStep?.('正在加载知识点与题目…')),
    ])
    if (seq !== questionDataSeq || courseId.value !== selectedCourseId) return
    points.value = pointResponse.data
    questions.value = questionResponse.data.filter(question => question.enabled)
    let targetQuestionId: number | null = null
    if (!feedbackApplied) {
      if (feedbackContext.questionId && questions.value.some(q => q.id === feedbackContext.questionId)) {
        targetQuestionId = feedbackContext.questionId
      } else if (feedbackContext.knowledgePointId) {
        targetQuestionId = questions.value.find(q => q.knowledgePointId === feedbackContext.knowledgePointId)?.id ?? null
      }
      if (!targetQuestionId && feedbackContext.knowledgePointName) {
        const targetKpName = feedbackContext.knowledgePointName.trim().toLowerCase()
        const matchedPoint = points.value.find(p =>
          p.name.trim().toLowerCase() === targetKpName || p.name.trim().toLowerCase().includes(targetKpName),
        )
        if (matchedPoint) {
          targetQuestionId = questions.value.find(q => q.knowledgePointId === matchedPoint.id)?.id ?? null
        }
        if (!targetQuestionId) {
          targetQuestionId = questions.value.find(q => q.stem.toLowerCase().includes(targetKpName))?.id ?? null
        }
      }
      feedbackApplied = true
    }
    questionId.value = targetQuestionId ?? questions.value[0]?.id ?? null
  } catch (cause) {
    if (seq === questionDataSeq) error.value = failure(cause)
  }
}

async function loadConfiguration(onStep?: (label: string) => void) {
  const seq = ++configurationSeq
  const selectedQuestionId = questionId.value
  if (!selectedQuestionId) { configurations.value = []; drafts.value = []; baselineDrafts.value = '[]'; onStep?.('错因配置初始化完成'); return }
  try {
    const response = (await api.get<ConfiguredQuizDiagnosis[]>('/admin/questions/' + selectedQuestionId + '/diagnostics')).data
    if (seq !== configurationSeq || questionId.value !== selectedQuestionId) return
    configurations.value = response
    drafts.value = configurations.value.map(item => ({ optionKey: item.optionKey, knowledgePointId: item.knowledgePointId, rationale: item.rationale }))
    baselineDrafts.value = JSON.stringify(drafts.value)
  } catch (cause) {
    if (seq === configurationSeq) error.value = failure(cause)
  }
  finally { onStep?.('已读取错因关联配置') }
}

function addDraft() {
  const key = distractors.value.find(option => !drafts.value.some(draft => draft.optionKey === option.key))?.key || ''
  drafts.value.push({ optionKey: key, knowledgePointId: availablePoints.value[0]?.id ?? null, rationale: '' })
}
function prefillFeedbackDraft() {
  if (!selectedQuestion.value || !distractors.value.length) return
  const preferredOption = feedbackContext.topWrongOption
    && distractors.value.some(option => option.key === feedbackContext.topWrongOption)
    && !drafts.value.some(draft => draft.optionKey === feedbackContext.topWrongOption)
    ? feedbackContext.topWrongOption
    : ''
  const key = preferredOption
    || distractors.value.find(option => !drafts.value.some(draft => draft.optionKey === option.key))?.key
    || ''
  if (!key) {
    notice.value = '当前题目的全部干扰项均已在编辑区中。'
    return
  }
  const targetKpName = feedbackContext.knowledgePointName?.trim().toLowerCase()
  const matchedKp = (feedbackContext.knowledgePointId
    ? availablePoints.value.find(p => p.id === feedbackContext.knowledgePointId)
    : undefined)
    ?? (targetKpName
      ? availablePoints.value.find(p =>
          p.name.trim().toLowerCase() === targetKpName || p.name.trim().toLowerCase().includes(targetKpName),
        )
      : undefined)
  const rationaleText = [
    feedbackContext.mistakeHint,
    feedbackContext.referenceSummary,
    feedbackContext.topic && feedbackContext.topic !== feedbackContext.mistakeHint ? `围绕提问「${feedbackContext.topic}」易混淆` : '',
  ].filter(Boolean).join('；') || '请教师补充该干扰项对应的混淆知识点与依据。'
  drafts.value.push({
    optionKey: key,
    knowledgePointId: matchedKp?.id ?? availablePoints.value[0]?.id ?? null,
    rationale: rationaleText.slice(0, 480),
  })
  notice.value = `已根据盲区上下文预填干扰项 ${key} 的错因草稿（未自动保存，请核对后点击保存配置）。`
}
function removeDraft(index: number) { drafts.value.splice(index, 1) }
async function save() {
  if (!questionId.value || saving.value) return
  if (drafts.value.some(draft => !draft.optionKey || !draft.knowledgePointId || !draft.rationale.trim())) { error.value = '每条错因关联都需要选择干扰项、混淆知识点并填写匹配依据。'; return }
  const targetQuestionId = questionId.value
  saving.value = true; error.value = ''; notice.value = ''
  try {
    const response = await api.put<ConfiguredQuizDiagnosis[]>('/admin/questions/' + targetQuestionId + '/diagnostics', { entries: drafts.value.map(draft => ({ optionKey: draft.optionKey, knowledgePointId: draft.knowledgePointId, rationale: draft.rationale.trim() })) })
    if (questionId.value !== targetQuestionId) return
    configurations.value = response.data
    baselineDrafts.value = JSON.stringify(drafts.value)
    notice.value = '错因关联已保存；学生端只会看到这些课程配置的匹配。'
  } catch (cause) { error.value = failure(cause) }
  finally { saving.value = false }
}

async function onCourseSelect(event: Event) {
  const target = event.target as HTMLSelectElement
  const newId = Number(target.value) || null
  if (newId === courseId.value) return
  if (isDirty.value) {
    const ok = await confirmIfDirty()
    if (!ok) {
      target.value = String(courseId.value ?? '')
      return
    }
  }
  courseId.value = newId
  await loadQuestionData()
  await loadConfiguration()
}

async function onQuestionSelect(event: Event) {
  const target = event.target as HTMLSelectElement
  const newId = Number(target.value) || null
  if (newId === questionId.value) return
  if (isDirty.value) {
    const ok = await confirmIfDirty()
    if (!ok) {
      target.value = String(questionId.value ?? '')
      return
    }
  }
  questionId.value = newId
  await loadConfiguration()
}

async function initialize() {
  loading.value = true; error.value = ''; forbidden.value = false
  let doneSteps = 0
  const totalSteps = 5
  const advance = (stepLabel: string) => {
    doneSteps = Math.min(totalSteps, doneSteps + 1)
    initProgress.setSteps(doneSteps, totalSteps, stepLabel)
  }
  initProgress.start({ mode: 'stepped', totalSteps, label: '正在校验管理员权限…' })
  try {
    const me = (await api.get<{ role: string }>('/auth/me')).data
    advance('正在读取课程清单…')
    if (me.role !== 'ADMIN') {
      forbidden.value = true
      initProgress.complete({ label: '权限校验完成' })
      return
    }
    authorized.value = true
    courses.value = (await api.get<Course[]>('/admin/courses')).data
    advance('正在加载知识点与启用题目…')
    courseId.value = (queryCourseId && courses.value.some(c => c.id === queryCourseId) ? queryCourseId : null) ?? courses.value[0]?.id ?? null
    if (!courseId.value) {
      initProgress.complete({ label: '错因配置加载完成' })
      return
    }
    await loadQuestionData(advance)
    await loadConfiguration(advance)
    if (error.value) {
      initProgress.fail('错因配置加载失败', error.value)
    } else {
      initProgress.complete({ label: '错因配置加载完成' })
    }
  } catch (cause) {
    const msg = failure(cause)
    error.value = msg
    initProgress.fail('错因配置加载失败', msg)
  }
  finally { loading.value = false }
}

onMounted(initialize)
</script>

<template>
  <div class="page-stack diagnosis-admin-page">
    <SectionHeading :embedded="props.embedded" eyebrow="教学管理" title="错因关联配置" description="为课程干扰项配置混淆知识点和补救依据；未配置项不会被系统确定性解释。">
      <span class="admin-badge">ADMIN</span>
    </SectionHeading>
    <RealProgressBar
      :visible="initProgress.visible.value"
      :mode="initProgress.mode.value"
      :status="initProgress.status.value"
      :value="initProgress.displayProgress.value"
      :current-step="initProgress.completedSteps.value"
      :total-steps="initProgress.totalSteps.value"
      :label="initProgress.label.value"
      :detail="initProgress.detail.value"
      size="compact"
    />
    <FeedbackState
      v-if="loading"
      :loading="loading"
      :delay-ms="150"
      skeleton="cards"
      :skeleton-rows="3"
      min-height="260px"
      loading-title="正在加载错因配置"
      loading-text="正在读取课程题目和已配置的混淆关系，请稍候。"
    />
    <div v-else-if="forbidden" class="admin-empty" role="alert"><strong>需要管理员权限</strong><span>请使用管理员账号登录。</span></div>
    <template v-else-if="authorized">
      <div v-if="error" class="admin-message error" role="alert"><CircleAlert :size="16" />{{ error }}</div>
      <div v-if="notice" class="admin-message success" role="status">{{ notice }}</div>
      <section v-if="showFeedbackBanner" class="diagnosis-feedback-banner" data-testid="diagnosis-feedback-banner">
        <div class="diagnosis-feedback-copy">
          <strong>{{ feedbackSourceLabel }}<template v-if="feedbackContext.knowledgePointName"> · {{ feedbackContext.knowledgePointName }}</template></strong>
          <span v-if="feedbackContext.mistakeHint || feedbackContext.topic">{{ feedbackContext.mistakeHint || feedbackContext.topic }}</span>
        </div>
        <div class="diagnosis-feedback-actions">
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="diagnosis-prefill-draft-btn"
            :disabled="saving || !selectedQuestion || drafts.length >= distractors.length"
            @click="prefillFeedbackDraft"
          >
            按盲区预填一条草稿（不自动保存）
          </button>
          <button type="button" class="text-button" @click="feedbackDismissed = true">收起</button>
        </div>
      </section>
      <section class="diagnosis-admin-panel">
        <div class="diagnosis-filters"><label>课程<select :value="courseId" :disabled="saving" aria-label="错因课程" @change="onCourseSelect"><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label><label>题目<select :value="questionId" :disabled="saving" aria-label="错因题目" @change="onQuestionSelect"><option v-for="question in questions" :key="question.id" :value="question.id">#{{ question.id }} · {{ question.stem }}</option></select></label></div>
        <div v-if="!selectedQuestion" class="admin-empty">当前课程没有可配置的启用题目。</div>
        <template v-else>
          <div class="diagnosis-question"><p class="eyebrow">{{ selectedQuestion.options.length - selectedQuestion.answer.length }} 个可配置干扰项</p><h2>{{ selectedQuestion.stem }}</h2><p>正确答案：{{ selectedQuestion.answer.join('、') }}。不要把正确答案配置为错因。</p></div>
          <div class="diagnosis-draft-list">
            <article v-for="(draft, index) in drafts" :key="index" class="diagnosis-draft">
              <div class="diagnosis-draft-heading"><strong>错因 {{ index + 1 }}</strong><button class="icon-button" :aria-label="'删除错因关联 ' + (index + 1)" :disabled="saving" @click="removeDraft(index)"><Trash2 :size="15" /></button></div>
              <label>干扰项<select v-model="draft.optionKey" :aria-label="'错因选项 ' + (index + 1)"><option v-for="option in distractors" :key="option.key" :value="option.key">{{ option.key }} · {{ option.text }}</option></select></label>
              <label>混淆知识点<select v-model.number="draft.knowledgePointId" :aria-label="'混淆知识点 ' + (index + 1)"><option :value="null" disabled>请选择知识点</option><option v-for="point in availablePoints" :key="point.id" :value="point.id">{{ point.name }}</option></select></label>
              <label>错因匹配依据<textarea v-model.trim="draft.rationale" :aria-label="'错因匹配依据 ' + (index + 1)" maxlength="500" rows="3" placeholder="说明该干扰项对应的混淆概念以及判断依据"></textarea></label>
            </article>
          </div>
          <div class="diagnosis-admin-actions"><button class="button button-outline" aria-label="添加错因关联" :disabled="saving || drafts.length >= distractors.length" @click="addDraft"><Plus :size="15" />添加关联</button><button class="button button-dark" aria-label="保存错因关联" :disabled="saving" @click="save"><Save :size="15" />{{ saving ? '保存中…' : '保存配置' }}</button></div>
          <p v-if="!drafts.length" class="form-hint">当前没有配置。未配置的干扰项不会在学生端被解释为确定性错因。</p>
        </template>
      </section>
    </template>
  </div>
</template>

<style scoped>
.diagnosis-admin-page { min-width: 0; font-variant-numeric: tabular-nums; }
.admin-badge { padding: 6px 12px; color: var(--accent-strong); background: var(--accent-soft); border-radius: var(--radius-sm); font-size: 12px; font-weight: 700; }
.diagnosis-admin-panel { min-width: 0; padding: 24px; background: var(--surface); border: 1px solid var(--border-default); border-radius: var(--radius-md); }
.diagnosis-filters { display: flex; align-items: center; flex-wrap: wrap; gap: 12px 16px; padding-bottom: 16px; border-bottom: 1px solid var(--border-soft); }
.diagnosis-filters label { display: flex; align-items: center; gap: 8px; min-width: 0; max-width: 100%; color: var(--text-muted); font-size: 13px; }
.diagnosis-filters select { flex: 1 1 220px; min-width: 0; max-width: min(460px, 100%); text-overflow: ellipsis; }
.diagnosis-draft label { display: grid; gap: 7px; color: var(--text-muted); font-size: 12px; }
.diagnosis-filters select,.diagnosis-draft select,.diagnosis-draft textarea { width: 100%; padding: 8px 12px; color: var(--text); background: var(--surface); border: 1px solid var(--border-default); border-radius: var(--radius-sm); font: inherit; line-height: 1.6; }
.diagnosis-question { padding: 20px 0 12px; }
.diagnosis-question .eyebrow { margin: 0 0 6px; color: var(--accent-strong); }
.diagnosis-question h2 { margin: 0 0 7px; color: var(--text); font-size: 16px; line-height: 1.6; overflow-wrap: anywhere; }
.diagnosis-question p:last-child { margin: 0; color: var(--text-muted); font-size: 12px; overflow-wrap: anywhere; }
.diagnosis-draft-list { display: grid; gap: 12px; }
.diagnosis-draft { min-width: 0; display: grid; gap: 12px; padding: 16px; background: var(--surface-soft); border: 1px solid var(--border-default); border-radius: var(--radius-md); }
.diagnosis-draft-heading { display: flex; justify-content: space-between; align-items: center; color: var(--text); font-size: 13px; }
.diagnosis-draft textarea { resize: vertical; }
.diagnosis-admin-actions { display: flex; flex-wrap: wrap; gap: 12px; margin-top: 16px; }
.admin-message { display: flex; align-items: center; gap: 8px; padding: 12px 16px; border-radius: var(--radius-sm); font-size: 13px; line-height: 1.7; overflow-wrap: anywhere; }
.admin-message.error { color: var(--danger); background: var(--danger-soft); }
.admin-message.success { color: var(--accent-strong); background: var(--accent-soft); }
.admin-empty { display: flex; flex-direction: column; align-items: center; gap: 8px; padding: 32px 16px; color: var(--text-muted); text-align: center; background: var(--surface); border: 1px solid var(--border-default); border-radius: var(--radius-md); font-size: 13px; }
.form-hint { margin: 16px 0 0; color: var(--text-muted); font-size: 12px; line-height: 1.8; }
.diagnosis-feedback-banner { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px 16px; padding: 12px 16px; background: var(--accent-soft); border: 1px solid var(--border-focus); border-radius: var(--radius-sm); }
.diagnosis-feedback-copy { display: grid; gap: 3px; min-width: 0; flex: 1 1 260px; overflow-wrap: anywhere; }
.diagnosis-feedback-copy strong { color: var(--accent-strong); font-size: 13px; }
.diagnosis-feedback-copy span { color: var(--text); font-size: 12px; }
.diagnosis-feedback-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.text-button { border: 0; background: transparent; color: var(--accent); cursor: pointer; font: inherit; font-size: 12px; }
@media(max-width:700px){.diagnosis-admin-panel{padding:16px}.diagnosis-filters{flex-direction:column;align-items:stretch}.diagnosis-filters label{flex-direction:column;align-items:stretch}.diagnosis-filters select{max-width:100%}}
@media(max-width:620px){.diagnosis-admin-panel,.diagnosis-draft{padding:var(--card-padding)}}
</style>
