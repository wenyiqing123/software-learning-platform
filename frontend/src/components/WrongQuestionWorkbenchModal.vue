<template>
  <SpringModal
    :open="open"
    backdrop-test-id="wq-workbench-backdrop"
    @close="emit('close')"
  >
    <section
      class="wq-workbench"
      role="dialog"
      aria-modal="true"
      aria-labelledby="wq-workbench-title"
      data-testid="wq-workbench-modal"
    >
      <header class="wq-modal-head">
        <div class="wq-modal-title-group">
          <h3 id="wq-workbench-title" class="wq-modal-title">{{ modalTitle }}</h3>
          <p class="wq-modal-subtitle">AI + 知识图谱三元组归因 · 同源相似题验证消错 · 记忆沉淀</p>
        </div>
        <button
          type="button"
          class="wq-modal-close"
          aria-label="关闭错题闭环工作台"
          data-testid="wq-workbench-close"
          @click="emit('close')"
        >
          <X :size="16" aria-hidden="true" />
        </button>
      </header>
      <div class="wq-workbench-head">
        <div class="wq-workbench-kp">
          <span class="wq-badge wq-badge--neutral">{{ context?.knowledgePointName || knowledgePoint || '核心知识点' }}</span>
          <span class="wq-badge" :class="statusBadgeClass">{{ statusLabel }}</span>
        </div>
        <div class="wq-workbench-progress">
          <span class="wq-progress-label">
            消错验证进度：<AnimatedNumber :value="verifiedCount" :ready="!loading" /> / <AnimatedNumber :value="targetVerifyCount" :ready="!loading" />
          </span>
          <RealProgressBar
            mode="stepped"
            :value="verifyProgressPercent"
            :current-step="verifiedCount"
            :total-steps="targetVerifyCount"
            :status="verifiedCount >= targetVerifyCount ? 'completed' : 'active'"
            size="compact"
            aria-label="错题验证消错进度"
          />
        </div>
      </div>

      <p v-if="questionStem" class="wq-stem-box">{{ questionStem }}</p>

      <SkeletonCrossfade :loading="loading" :has-content="!loading" :delay-ms="0" :min-display-ms="180">
        <template #skeleton="{ exiting }">
          <ContentSkeleton variant="list" :rows="4" :delay-ms="0" :exiting="exiting" label="正在加载错题闭环上下文" />
        </template>

        <div class="wq-sections">
          <!-- Step 1: AI 错因与三元组剖析 -->
          <section class="wq-section-card">
            <header class="wq-section-header">
              <h4>Step 1 · AI 错因与知识图谱三元组剖析</h4>
              <div class="wq-section-actions">
                <span
                  v-if="faithfulnessBadge"
                  class="wq-faithfulness-tag"
                  :class="faithfulnessBadge.cls"
                  data-testid="wq-faithfulness-badge"
                >
                  {{ faithfulnessBadge.label }}
                </span>
                <span v-if="analysis" class="wq-source-tag">
                  {{ analysis.source === 'LLM' ? 'AI 智能归因' : (analysis.source === 'RULE_FAITHFULNESS_GUARD' ? '图谱守卫归因' : '规则降级归因') }}
                </span>
                <button
                  type="button"
                  class="button button-small button-outline"
                  :disabled="analyzing"
                  data-testid="wq-analyze-btn"
                  @click="runAnalyze(Boolean(analysis))"
                >
                  {{ analyzing ? '剖析中…' : (analysis ? '重新分析' : '生成 AI 错因剖析') }}
                </button>
              </div>
            </header>

            <p v-if="analyzeError" class="wq-error-text">{{ analyzeError }}</p>

            <ContentSkeleton
              v-if="analyzing"
              variant="list"
              :rows="2"
              :delay-ms="0"
              label="正在结合知识图谱剖析错因"
              data-testid="wq-analyze-skeleton"
            />
            <div v-else-if="analysis" class="wq-analysis-body" data-testid="wq-analysis-body">
              <div class="wq-analysis-row">
                <span class="wq-error-type">{{ analysis.errorType }}</span>
                <p class="wq-root-cause">{{ analysis.rootCause }}</p>
              </div>
              <p v-if="analysis.conceptContrast" class="wq-contrast">
                <strong>概念辨析：</strong>{{ analysis.conceptContrast }}
              </p>

              <div v-if="analysis.relatedTriples?.length" class="wq-triples-grid">
                <button
                  v-for="(triple, idx) in analysis.relatedTriples"
                  :key="`${triple.subject}-${triple.object}-${idx}`"
                  type="button"
                  class="wq-triple-chip"
                  @click="jumpToKnowledge(triple.subject)"
                >
                  <span class="wq-triple-rel">{{ triple.subject }} → {{ triple.predicate }} → {{ triple.object }}</span>
                  <span class="wq-triple-note">{{ triple.interpretation }}</span>
                </button>
              </div>

              <ul v-if="analysis.remediationSteps?.length" class="wq-steps-list">
                <li v-for="(step, idx) in analysis.remediationSteps" :key="idx">{{ step }}</li>
              </ul>

              <div
                v-if="microCheckQuiz"
                class="wq-micro-check"
                data-testid="wq-triple-micro-check"
              >
                <div class="wq-micro-head">
                  <strong>脱字母图谱关系辨析微测</strong>
                  <span>不带原题 A/B/C/D 选项，检验真实概念联系</span>
                </div>
                <p class="wq-micro-prompt">
                  {{ microCheckQuiz.promptParts.left }} → {{ microCheckQuiz.promptParts.middle }} → {{ microCheckQuiz.promptParts.right }}
                </p>
                <div class="wq-micro-options">
                  <button
                    v-for="(opt, idx) in microCheckQuiz.options"
                    :key="opt.value"
                    type="button"
                    class="wq-micro-opt"
                    :class="{
                      'is-correct': microSelectedValue !== null && opt.value === microCheckQuiz.correctValue,
                      'is-wrong': microSelectedValue === opt.value && opt.value !== microCheckQuiz.correctValue
                    }"
                    :disabled="microSelectedValue !== null"
                    :data-testid="`wq-micro-option-${idx}`"
                    @click="chooseMicroOption(opt.value)"
                  >
                    {{ opt.value }}
                  </button>
                </div>
                <p
                  v-if="microSelectedValue !== null"
                  class="wq-micro-feedback"
                  :class="microSelectedValue === microCheckQuiz.correctValue ? 'is-pass' : 'is-fail'"
                  role="status"
                >
                  {{ microSelectedValue === microCheckQuiz.correctValue
                    ? '关系辨析准确！已同步推进跨会话易混记忆巩固进度。'
                    : `辨析有偏差：标准图谱关系为「${microCheckQuiz.subject} → ${microCheckQuiz.predicate} → ${microCheckQuiz.object}」，已记入跨会话易混记忆。` }}
                </p>
              </div>
            </div>
            <p v-else class="wq-muted-tip">点击右上角「生成 AI 错因剖析」，结合知识图谱三元组定位误选根因。</p>
          </section>

          <!-- Step 2: 同源相似题原地巩固 -->
          <section class="wq-section-card">
            <header class="wq-section-header">
              <h4>Step 2 · 同源相似题原地巩固与验证消错</h4>
              <span class="wq-muted-tip">答对 2 道相似题（或原题+1道相似题）自动消错</span>
            </header>

            <div v-if="verifyFeedback" class="wq-verify-banner" :class="verifyFeedback.correct ? 'is-pass' : 'is-fail'">
              <div class="wq-verify-title">
                <strong>{{ verifyFeedback.autoMastered ? '验证已消错！' : (verifyFeedback.correct ? '回答正确，继续巩固' : '本题仍有偏差') }}</strong>
                <span v-if="verifyFeedback.masteryDelta !== 0" class="wq-delta-pill" :class="{ 'is-negative': verifyFeedback.masteryDelta < 0 }">
                  掌握度 <AnimatedNumber :value="verifyFeedback.masteryDelta" :decimals="1" :show-plus-sign="true" suffix="%" />
                </span>
              </div>
              <p>{{ verifyFeedback.nextAction }}</p>
              <p v-if="verifyFeedback.explanation" class="wq-muted-tip">解析：{{ verifyFeedback.explanation }}</p>
              <div v-if="!verifyFeedback.correct && context?.knowledgePointId" class="wq-inline-links">
                <button type="button" class="button button-small button-outline" @click="jumpToKnowledge(context.knowledgePointName || '')">
                  查看先修知识图谱
                </button>
              </div>
            </div>

            <div v-if="similarQuestions.length" class="wq-similar-list">
              <article v-for="item in similarQuestions" :key="item.id" class="wq-similar-item">
                <div class="wq-similar-meta">
                  <span class="wq-match-tag">{{ matchTypeLabel(item.matchType) }}</span>
                  <span class="wq-muted-tip">{{ item.matchReason }}</span>
                </div>
                <p v-if="item.tripleEvidence" class="wq-triple-evidence">关联三元组：{{ item.tripleEvidence }}</p>
                <p class="wq-similar-stem">{{ item.stem }}</p>
                <div class="wq-options-list">
                  <label
                    v-for="opt in item.options"
                    :key="opt.key"
                    class="wq-option-row"
                    :class="{ 'is-selected': isOptionSelected(item.id, opt.key) }"
                  >
                    <input
                      :type="item.type === 'MULTIPLE' ? 'checkbox' : 'radio'"
                      :name="`wq-sim-${item.id}`"
                      :checked="isOptionSelected(item.id, opt.key)"
                      @change="toggleOption(item.id, item.type, opt.key)"
                    />
                    <span>{{ opt.key }}. {{ opt.text }}</span>
                  </label>
                </div>
                <div class="wq-similar-actions">
                  <button
                    type="button"
                    class="button button-small button-dark"
                    :disabled="submittingId !== null || !(selectedAnswers[item.id]?.length)"
                    @click="submitSimilar(item.id)"
                  >
                    {{ submittingId === item.id ? '判题中…' : '提交验证' }}
                  </button>
                </div>
              </article>
            </div>
            <p v-else class="wq-muted-tip">暂无同源相似题，可直接点击下方沉淀防错闪卡或错题笔记。</p>
            <p v-if="verifyError" class="wq-error-text" data-testid="wq-verify-error" role="alert">{{ verifyError }}</p>
          </section>

          <!-- Step 3: 一键沉淀与高阶检验 -->
          <section class="wq-section-card">
            <header class="wq-section-header">
              <h4>Step 3 · 记忆沉淀与高阶检验</h4>
            </header>
            <div class="wq-seed-actions">
              <button type="button" class="button button-small button-dark" data-testid="wq-speak-tutor" @click="speakInTutor">
                让数字人语音精讲
              </button>
              <button
                type="button"
                class="button button-small button-outline"
                :disabled="escalatingTeacher"
                data-testid="wq-escalate-teacher"
                @click="escalateToTeacher"
              >
                {{ escalatingTeacher ? '提交中…' : (teacherTicket ? '已转交教师答疑' : '仍未理解？转交教师答疑') }}
              </button>
              <button type="button" class="button button-small button-outline" :disabled="seedingFlashcard" data-testid="wq-seed-flashcard" @click="seedFlashcard">
                {{ seedingFlashcard ? '生成中…' : '一键生成防错闪卡' }}
              </button>
              <button type="button" class="button button-small button-outline" :disabled="seedingNote" data-testid="wq-seed-note" @click="seedNote">
                {{ seedingNote ? '保存中…' : '一键存入错题笔记' }}
              </button>
              <button
                v-if="(context?.wrongCount ?? wrongCount) >= 2 && context?.knowledgePointId"
                type="button"
                class="button button-small button-outline"
                @click="jumpToFeynman"
              >
                费曼复述过关
              </button>
            </div>
            <p v-if="seedFeedback" class="wq-seed-feedback">
              {{ seedFeedback.message }}
              <button type="button" class="btn-link" @click="router.push(seedFeedback.targetRoute)">立即查看</button>
            </p>
            <p v-if="seedError" class="wq-error-text" data-testid="wq-seed-error" role="alert">{{ seedError }}</p>
            <p v-if="teacherNotice" class="wq-seed-feedback" data-testid="wq-teacher-notice">
              {{ teacherNotice.message }}
              <button v-if="teacherNotice.ticketId" type="button" class="btn-link" @click="openTeacherTicket(teacherNotice.ticketId)">查看教师答疑</button>
            </p>
            <p v-if="teacherError" class="wq-error-text">{{ teacherError }}</p>
          </section>
        </div>
      </SkeletonCrossfade>
    </section>
  </SpringModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { X } from '@lucide/vue'
import SpringModal from './SpringModal.vue'
import SkeletonCrossfade from './SkeletonCrossfade.vue'
import ContentSkeleton from './ContentSkeleton.vue'
import RealProgressBar from './RealProgressBar.vue'
import AnimatedNumber from './AnimatedNumber.vue'
import {
  analyzeWrongQuestion,
  createWrongQuestionFlashcard,
  createWrongQuestionNote,
  getSimilarQuestions,
  getWrongQuestionRemediationContext,
  submitWrongQuestionVerifyAttempt
} from '../api/practice'
import { recordMemoryInteraction, submitUnresolvedQuestion } from '../api/tutor'
import { buildSingleTurnCalibrationCheck } from '../domain/kgTripleQuiz'
import type {
  RemediationStatus,
  SimilarQuestionItem,
  StudentUnresolvedQuestion,
  WrongQuestionAnalysis,
  WrongQuestionRemediationContext,
  WrongQuestionVerifyResult
} from '../api/types'

const props = withDefaults(defineProps<{
  open: boolean
  questionId: number | null
  questionStem?: string
  knowledgePoint?: string
  wrongCount?: number
}>(), {
  questionStem: '',
  knowledgePoint: '',
  wrongCount: 1
})

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'updated', payload: {
    questionId: number
    hasAnalysis: boolean
    remediationStatus: RemediationStatus
    verifiedCount: number
    targetVerifyCount: number
    mastered: boolean
  }): void
}>()

const router = useRouter()
const loading = ref(false)
const analyzing = ref(false)
const analyzeError = ref('')
const context = ref<WrongQuestionRemediationContext | null>(null)
const analysis = ref<WrongQuestionAnalysis | null>(null)
const similarQuestions = ref<SimilarQuestionItem[]>([])
const selectedAnswers = ref<Record<number, string[]>>({})
const submittingId = ref<number | null>(null)
const verifyFeedback = ref<WrongQuestionVerifyResult | null>(null)
const verifyingErrorFallback = '巩固验证提交失败，请稍后重试。'
const verifyError = ref('')
const seedingFlashcard = ref(false)
const seedingNote = ref(false)
const seedFeedback = ref<{ message: string; targetRoute: string } | null>(null)
const seedError = ref('')
const escalatingTeacher = ref(false)
const teacherTicket = ref<StudentUnresolvedQuestion | null>(null)
const teacherNotice = ref<{ message: string; ticketId?: number } | null>(null)
const teacherError = ref('')
const microSelectedValue = ref<string | null>(null)
let activeSessionSeq = 0

const faithfulnessBadge = computed(() => {
  const cur = analysis.value
  if (!cur) return null
  if (cur.source === 'RULE_FAITHFULNESS_GUARD' || cur.faithfulnessAudit?.guardTriggered) {
    return { label: 'KG-FVA 已拦截矛盾 · 图谱规则归因', cls: 'is-guarded' }
  }
  if (cur.source === 'LLM' && (cur.faithfulnessAudit || (cur.relatedTriples?.length ?? 0) > 0)) {
    return { label: 'KG-FVA 图谱证据核验通过', cls: 'is-verified' }
  }
  return null
})

const microCheckQuiz = computed(() =>
  buildSingleTurnCalibrationCheck(analysis.value?.relatedTriples, `wq-${props.questionId ?? 0}`),
)

function chooseMicroOption(value: string) {
  const quiz = microCheckQuiz.value
  if (!quiz || microSelectedValue.value !== null) return
  microSelectedValue.value = value
  const correct = value === quiz.correctValue
  if (typeof recordMemoryInteraction === 'function') {
    void recordMemoryInteraction({
      subject: quiz.sourceTriple.subject,
      predicate: quiz.sourceTriple.predicate,
      object: quiz.sourceTriple.object,
      knowledgePoint: context.value?.knowledgePointName || props.knowledgePoint || '课程概念',
      correct,
      source: 'WRONG_QUESTION_MICRO_CHECK',
    }).catch(() => undefined)
  }
}

function extractActionError(cause: unknown, fallback: string): string {
  const res = (cause as { response?: { data?: { message?: unknown; detail?: unknown } } } | null)?.response?.data
  if (typeof res?.message === 'string' && res.message.trim()) return res.message
  if (typeof res?.detail === 'string' && res.detail.trim()) return res.detail
  if (cause instanceof Error && cause.message.trim()) return cause.message
  return fallback
}

const verifiedCount = computed(() => context.value?.verifiedCount ?? 0)
const targetVerifyCount = computed(() => context.value?.targetVerifyCount ?? 2)
const verifyProgressPercent = computed(() => {
  const total = targetVerifyCount.value
  if (total <= 0) return 0
  return Math.min(100, Math.round((verifiedCount.value / total) * 100))
})
const modalTitle = computed(() => `错题闭环攻克工作台 #${props.questionId ?? ''}`)

const statusLabel = computed(() => {
  const s = context.value?.remediationStatus ?? 'PENDING'
  if (s === 'VERIFIED') return '验证已掌握'
  if (s === 'MANUAL_MASTERED') return '手动已掌握'
  if (s === 'VERIFYING') return `巩固验证中 ${verifiedCount.value}/${targetVerifyCount.value}`
  if (s === 'ANALYZED') return '已剖析'
  return '待攻克'
})

const statusBadgeClass = computed(() => {
  const s = context.value?.remediationStatus ?? 'PENDING'
  if (s === 'VERIFIED' || s === 'MANUAL_MASTERED') return 'wq-badge--success'
  if (s === 'VERIFYING' || s === 'ANALYZED') return 'wq-badge--accent'
  return 'wq-badge--warn'
})

watch(() => [props.open, props.questionId] as const, async ([isOpen, qId]) => {
  const seq = ++activeSessionSeq
  if (!isOpen || !qId) {
    loading.value = false
    analyzing.value = false
    submittingId.value = null
    seedingFlashcard.value = false
    seedingNote.value = false
    escalatingTeacher.value = false
    return
  }
  await loadWorkbench(qId, seq)
}, { immediate: true })

function isCurrentSession(seq: number, qId: number): boolean {
  return seq === activeSessionSeq && props.open && props.questionId === qId
}

async function loadWorkbench(qId: number, seq = activeSessionSeq) {
  loading.value = true
  analyzing.value = false
  submittingId.value = null
  seedingFlashcard.value = false
  seedingNote.value = false
  escalatingTeacher.value = false
  analyzeError.value = ''
  verifyError.value = ''
  seedError.value = ''
  verifyFeedback.value = null
  seedFeedback.value = null
  teacherTicket.value = null
  teacherNotice.value = null
  teacherError.value = ''
  microSelectedValue.value = null
  selectedAnswers.value = {}
  context.value = null
  analysis.value = null
  similarQuestions.value = []
  try {
    const [ctx, sims] = await Promise.all([
      getWrongQuestionRemediationContext(qId),
      getSimilarQuestions(qId, 4)
    ])
    if (!isCurrentSession(seq, qId)) return
    context.value = ctx
    analysis.value = ctx.analysis ?? null
    similarQuestions.value = sims
  } catch (err) {
    if (!isCurrentSession(seq, qId)) return
    analyzeError.value = extractActionError(err, '加载闭环上下文失败，请稍后重试。')
  } finally {
    if (seq === activeSessionSeq) {
      loading.value = false
    }
  }
}

async function runAnalyze(forceRefresh = false) {
  const qId = props.questionId
  if (!qId || !props.open || analyzing.value) return
  const seq = activeSessionSeq
  analyzing.value = true
  analyzeError.value = ''
  try {
    const res = await analyzeWrongQuestion(qId, forceRefresh)
    if (!isCurrentSession(seq, qId)) return
    analysis.value = res
    microSelectedValue.value = null
    if (context.value) {
      const nextStatus = context.value.remediationStatus === 'PENDING' ? 'ANALYZED' : context.value.remediationStatus
      context.value = { ...context.value, analysis: res, remediationStatus: nextStatus }
      emitUpdated(nextStatus, context.value.verifiedCount, context.value.targetVerifyCount, nextStatus === 'VERIFIED', qId)
    }
  } catch (err) {
    if (!isCurrentSession(seq, qId)) return
    analyzeError.value = extractActionError(err, 'AI 归因分析暂时不可用，请稍后再试。')
  } finally {
    if (seq === activeSessionSeq) {
      analyzing.value = false
    }
  }
}

function isOptionSelected(qId: number, key: string) {
  return (selectedAnswers.value[qId] ?? []).includes(key)
}

function toggleOption(qId: number, type: string, key: string) {
  const current = selectedAnswers.value[qId] ?? []
  if (type === 'MULTIPLE') {
    const next = current.includes(key) ? current.filter((k) => k !== key) : [...current, key]
    selectedAnswers.value = { ...selectedAnswers.value, [qId]: next }
  } else {
    selectedAnswers.value = { ...selectedAnswers.value, [qId]: [key] }
  }
}

async function submitSimilar(attemptQuestionId: number) {
  const qId = props.questionId
  if (!qId || !props.open || submittingId.value !== null) return
  const answer = selectedAnswers.value[attemptQuestionId] ?? []
  if (!answer.length) return
  const seq = activeSessionSeq
  submittingId.value = attemptQuestionId
  verifyError.value = ''
  try {
    const res = await submitWrongQuestionVerifyAttempt(qId, { attemptQuestionId, answer })
    if (!isCurrentSession(seq, qId)) return
    verifyFeedback.value = res
    if (context.value) {
      context.value = {
        ...context.value,
        verifiedCount: res.verifiedCount,
        targetVerifyCount: res.targetVerifyCount,
        remediationStatus: res.remediationStatus
      }
    }
    emitUpdated(res.remediationStatus, res.verifiedCount, res.targetVerifyCount, res.autoMastered, qId)
    if (res.autoMastered) {
      window.dispatchEvent(new Event('learning:changed'))
    }
  } catch (err) {
    if (!isCurrentSession(seq, qId)) return
    verifyError.value = extractActionError(err, verifyingErrorFallback)
  } finally {
    if (seq === activeSessionSeq) {
      submittingId.value = null
    }
  }
}

async function seedFlashcard() {
  const qId = props.questionId
  if (!qId || !props.open || seedingFlashcard.value) return
  const seq = activeSessionSeq
  seedingFlashcard.value = true
  seedError.value = ''
  try {
    const res = await createWrongQuestionFlashcard(qId)
    if (!isCurrentSession(seq, qId)) return
    if (!res.alreadyExists) {
      window.dispatchEvent(new Event('learning:changed'))
    }
    seedFeedback.value = {
      message: res.alreadyExists ? `提示：${res.message}` : res.message,
      targetRoute: '/flashcards'
    }
  } catch (err) {
    if (!isCurrentSession(seq, qId)) return
    seedError.value = extractActionError(err, '生成防错闪卡失败，请稍后重试。')
  } finally {
    if (seq === activeSessionSeq) {
      seedingFlashcard.value = false
    }
  }
}

async function seedNote() {
  const qId = props.questionId
  if (!qId || !props.open || seedingNote.value) return
  const seq = activeSessionSeq
  seedingNote.value = true
  seedError.value = ''
  try {
    const res = await createWrongQuestionNote(qId)
    if (!isCurrentSession(seq, qId)) return
    seedFeedback.value = {
      message: res.alreadyExists ? `提示：${res.message}` : res.message,
      targetRoute: '/notes'
    }
  } catch (err) {
    if (!isCurrentSession(seq, qId)) return
    seedError.value = extractActionError(err, '存入错题笔记失败，请稍后重试。')
  } finally {
    if (seq === activeSessionSeq) {
      seedingNote.value = false
    }
  }
}

function jumpToKnowledge(entity: string) {
  emit('close')
  router.push({ path: '/knowledge', query: entity ? { entity } : undefined })
}

function jumpToFeynman() {
  const entity = context.value?.knowledgePointName || props.knowledgePoint || ''
  const kpId = context.value?.knowledgePointId
  emit('close')
  router.push({
    path: '/tutor',
    query: {
      activity: 'feynman',
      ...(entity ? { entity } : {}),
      ...(kpId ? { knowledgePointId: String(kpId) } : {})
    }
  })
}

function speakInTutor() {
  const kpName = context.value?.knowledgePointName || props.knowledgePoint || ''
  const triples = (analysis.value?.relatedTriples ?? [])
    .slice(0, 3)
    .map((t) => `${t.subject}->${t.predicate}->${t.object}`)
    .join('；')
  const parts = [
    `请帮我语音精讲这道错题：${props.questionStem || `题目#${props.questionId}`}`,
    analysis.value?.lastWrongOption ? `我误选了选项 ${analysis.value.lastWrongOption}。` : '',
    analysis.value?.errorType ? `初步诊断错因：${analysis.value.errorType}，${analysis.value.rootCause}` : '',
    triples ? `相关图谱三元组：${triples}。` : '',
    '请用通俗对比举例帮我彻底理清并出一句记忆口诀。'
  ].filter(Boolean)
  emit('close')
  router.push({
    path: '/tutor',
    query: {
      activity: 'chat',
      prompt: parts.join('\n'),
      autoSpeak: '1',
      ...(kpName ? { entity: kpName } : {}),
      ...(context.value?.knowledgePointId ? { knowledgePointId: String(context.value.knowledgePointId) } : {})
    }
  })
}

async function escalateToTeacher() {
  const qId = props.questionId
  if (!qId || !props.open || escalatingTeacher.value) return
  if (teacherTicket.value) {
    teacherNotice.value = { message: '该错题已提交教师答疑工单，请勿重复提交。', ticketId: teacherTicket.value.id }
    return
  }
  const seq = activeSessionSeq
  escalatingTeacher.value = true
  teacherError.value = ''
  try {
    const kpName = context.value?.knowledgePointName || props.knowledgePoint || ''
    const questionText = `[错题工作台#${qId}] ${props.questionStem || '错题求助'}`
    const fallbackLines = [
      analysis.value?.errorType ? `错因类型：${analysis.value.errorType}` : '',
      analysis.value?.rootCause ? `AI剖析：${analysis.value.rootCause}` : '',
      analysis.value?.conceptContrast ? `概念辨析：${analysis.value.conceptContrast}` : ''
    ].filter(Boolean).join('\n')
    const ticket = await submitUnresolvedQuestion({
      questionText: questionText.slice(0, 2000),
      ...(fallbackLines ? { aiFallbackAnswer: fallbackLines } : {}),
      ...(kpName ? { knowledgePointHint: kpName.slice(0, 120) } : {})
    })
    if (!isCurrentSession(seq, qId)) return
    teacherTicket.value = ticket
    teacherNotice.value = {
      message: ticket.duplicate ? '该错题此前已提交过待解答工单，已为您关联原工单。' : '已提交给任课教师，教师解答后将实时通知您。',
      ticketId: ticket.id
    }
  } catch (err) {
    if (!isCurrentSession(seq, qId)) return
    teacherError.value = extractActionError(err, '提交教师答疑失败，请稍后重试。')
  } finally {
    if (seq === activeSessionSeq) {
      escalatingTeacher.value = false
    }
  }
}

function openTeacherTicket(ticketId: number) {
  emit('close')
  router.push({ path: '/tutor', query: { activity: 'teacher', questionId: String(ticketId) } })
}

function matchTypeLabel(type: string) {
  if (type === 'SAME_KP') return '同知识点'
  if (type === 'TRIPLE_NEIGHBOR') return '三元组邻域'
  if (type === 'PREREQUISITE') return '前置依赖'
  return '同类易错'
}

function emitUpdated(
  remediationStatus: RemediationStatus,
  vCount: number,
  tCount: number,
  mastered: boolean,
  targetQuestionId = props.questionId
) {
  if (!targetQuestionId) return
  emit('updated', {
    questionId: targetQuestionId,
    hasAnalysis: Boolean(analysis.value),
    remediationStatus,
    verifiedCount: vCount,
    targetVerifyCount: tCount,
    mastered
  })
}
</script>

<style scoped>
.wq-workbench {
  width: min(860px, calc(100vw - 32px));
  max-height: calc(100vh - 48px);
  overflow-y: auto;
  padding: 20px 24px;
  border-radius: var(--radius-lg);
  border: 1px solid var(--border-default);
  background: var(--surface);
  box-shadow: var(--shadow-lg);
  display: flex;
  flex-direction: column;
  gap: 14px;
  font-variant-numeric: tabular-nums;
}

.wq-modal-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-soft);
}

.wq-modal-title-group {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wq-modal-title {
  margin: 0;
  font-size: var(--fs-title);
  color: var(--text);
}

.wq-modal-subtitle {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text-muted);
}

.wq-modal-close {
  flex: none;
  display: inline-grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--text-muted);
  cursor: pointer;
}

.wq-modal-close:hover {
  border-color: var(--border-focus);
  color: var(--text);
}

.wq-workbench-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.wq-workbench-kp {
  display: flex;
  align-items: center;
  gap: 8px;
}

.wq-workbench-progress {
  min-width: 220px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wq-progress-label {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.wq-stem-box {
  margin: 0;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-body);
  color: var(--text);
}

.wq-sections {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.wq-section-card {
  padding: 14px;
  border-radius: var(--radius-md);
  border: 1px solid var(--border-soft);
  background: var(--surface);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wq-section-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.wq-section-header h4 {
  margin: 0;
  font-size: var(--fs-reading);
  color: var(--text);
}

.wq-section-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.wq-badge,
.wq-source-tag,
.wq-error-type,
.wq-match-tag,
.wq-delta-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.wq-badge--neutral,
.wq-source-tag {
  background: var(--surface-soft);
  color: var(--text-muted);
}

.wq-badge--accent,
.wq-match-tag {
  background: color-mix(in srgb, var(--accent) 14%, transparent);
  color: var(--accent);
}

.wq-badge--success,
.wq-delta-pill {
  background: color-mix(in srgb, var(--success) 16%, transparent);
  color: var(--success);
}

.wq-badge--warn,
.wq-error-type {
  background: color-mix(in srgb, var(--danger) 14%, transparent);
  color: var(--danger);
}

.wq-analysis-body,
.wq-analysis-row {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
}

.wq-root-cause,
.wq-contrast {
  margin: 0;
  font-size: var(--fs-body);
  color: var(--text);
  line-height: 1.55;
}

.wq-triples-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 8px;
}

.wq-triple-chip {
  text-align: left;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
  transition: border-color 160ms ease, transform 160ms ease;
}

.wq-triple-chip:hover {
  border-color: var(--accent);
  transform: translateY(-1px);
}

.wq-triple-rel {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--accent);
}

.wq-triple-note,
.wq-muted-tip,
.wq-triple-evidence {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.wq-steps-list {
  margin: 0;
  padding-left: 18px;
  font-size: var(--fs-small);
  color: var(--text-muted);
}

.wq-verify-banner {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wq-verify-banner.is-pass {
  background: color-mix(in srgb, var(--success) 10%, transparent);
  border-color: color-mix(in srgb, var(--success) 35%, transparent);
}

.wq-verify-banner.is-fail {
  background: color-mix(in srgb, var(--danger) 10%, transparent);
  border-color: color-mix(in srgb, var(--danger) 35%, transparent);
}

.wq-verify-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-body);
}

.wq-similar-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wq-similar-item {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.wq-similar-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.wq-similar-stem {
  margin: 0;
  font-size: var(--fs-body);
  color: var(--text);
}

.wq-options-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.wq-option-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
  cursor: pointer;
  font-size: var(--fs-small);
}

.wq-option-row.is-selected {
  border-color: var(--accent);
  background: color-mix(in srgb, var(--accent) 8%, transparent);
}

.wq-similar-actions,
.wq-seed-actions,
.wq-inline-links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.wq-seed-feedback {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--success);
  display: flex;
  align-items: center;
  gap: 8px;
}

.wq-error-text {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--danger);
}

.btn-link {
  border: 0;
  background: transparent;
  color: var(--accent);
  font-size: var(--fs-small);
  cursor: pointer;
  padding: 0;
  text-decoration: underline;
}

.wq-faithfulness-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.wq-faithfulness-tag.is-verified {
  color: var(--success-strong);
  background: var(--success-soft);
}

.wq-faithfulness-tag.is-guarded {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.wq-micro-check {
  display: grid;
  gap: 8px;
  margin-top: 8px;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.wq-micro-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 10px;
  font-size: var(--fs-caption);
}

.wq-micro-head strong {
  color: var(--text);
}

.wq-micro-head span {
  color: var(--text-muted);
}

.wq-micro-prompt {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.wq-micro-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.wq-micro-opt {
  padding: 5px 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion), color var(--motion);
}

.wq-micro-opt:hover:not(:disabled) {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.wq-micro-opt.is-correct {
  color: var(--success-strong);
  background: var(--success-soft);
  border-color: var(--success-strong);
}

.wq-micro-opt.is-wrong {
  color: var(--danger-strong);
  background: var(--danger-soft);
  border-color: var(--danger-strong);
}

.wq-micro-feedback {
  margin: 0;
  font-size: var(--fs-caption);
  font-weight: 500;
}

.wq-micro-feedback.is-pass {
  color: var(--success-strong);
}

.wq-micro-feedback.is-fail {
  color: var(--warning-strong);
}

@media (prefers-reduced-motion: reduce) {
  .wq-triple-chip {
    transition: none;
  }
}
</style>
