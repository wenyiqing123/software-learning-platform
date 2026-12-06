<template>
  <SpringModal
    :open="open"
    :title="modalTitle"
    subtitle="AI + 知识图谱三元组归因 · 同源相似题验证消错 · 记忆沉淀"
    max-width="860px"
    @close="emit('close')"
  >
    <div class="wq-workbench">
      <div class="wq-workbench-head">
        <div class="wq-workbench-kp">
          <span class="wq-badge wq-badge--neutral">{{ context?.knowledgePointName || knowledgePoint || '软件工程核心概念' }}</span>
          <span class="wq-badge" :class="statusBadgeClass">{{ statusLabel }}</span>
        </div>
        <div class="wq-workbench-progress">
          <span class="wq-progress-label">消错验证进度：{{ verifiedCount }} / {{ targetVerifyCount }}</span>
          <RealProgressBar
            mode="stepped"
            :current="verifiedCount"
            :total="targetVerifyCount"
            aria-label="错题验证消错进度"
          />
        </div>
      </div>

      <p v-if="questionStem" class="wq-stem-box">{{ questionStem }}</p>

      <SkeletonCrossfade :loading="loading">
        <template #skeleton>
          <ContentSkeleton preset="list" :rows="4" />
        </template>

        <div class="wq-sections">
          <!-- Step 1: AI 错因与三元组剖析 -->
          <section class="wq-section-card">
            <header class="wq-section-header">
              <h4>Step 1 · AI 错因与知识图谱三元组剖析</h4>
              <div class="wq-section-actions">
                <span v-if="analysis" class="wq-source-tag">
                  {{ analysis.source === 'LLM' ? 'AI 智能归因' : '规则降级归因' }}
                </span>
                <button
                  type="button"
                  class="button button-small button-outline"
                  :disabled="analyzing"
                  @click="runAnalyze(Boolean(analysis))"
                >
                  {{ analyzing ? '剖析中…' : (analysis ? '重新分析' : '生成 AI 错因剖析') }}
                </button>
              </div>
            </header>

            <p v-if="analyzeError" class="wq-error-text">{{ analyzeError }}</p>

            <div v-if="analysis" class="wq-analysis-body">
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
                <span v-if="verifyFeedback.masteryDelta !== 0" class="wq-delta-pill">
                  掌握度 <AnimatedNumber :value="verifyFeedback.masteryDelta" :decimals="1" prefix="+" suffix="%" />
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
                    :disabled="submittingId === item.id || !(selectedAnswers[item.id]?.length)"
                    @click="submitSimilar(item.id)"
                  >
                    {{ submittingId === item.id ? '判题中…' : '提交验证' }}
                  </button>
                </div>
              </article>
            </div>
            <p v-else class="wq-muted-tip">暂无同源相似题，可直接点击下方沉淀防错闪卡或错题笔记。</p>
          </section>

          <!-- Step 3: 一键沉淀与高阶检验 -->
          <section class="wq-section-card">
            <header class="wq-section-header">
              <h4>Step 3 · 记忆沉淀与高阶检验</h4>
            </header>
            <div class="wq-seed-actions">
              <button type="button" class="button button-small button-outline" :disabled="seedingFlashcard" @click="seedFlashcard">
                {{ seedingFlashcard ? '生成中…' : '一键生成防错闪卡' }}
              </button>
              <button type="button" class="button button-small button-outline" :disabled="seedingNote" @click="seedNote">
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
          </section>
        </div>
      </SkeletonCrossfade>
    </div>
  </SpringModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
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
import type {
  RemediationStatus,
  SimilarQuestionItem,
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
const seedingFlashcard = ref(false)
const seedingNote = ref(false)
const seedFeedback = ref<{ message: string; targetRoute: string } | null>(null)

const verifiedCount = computed(() => context.value?.verifiedCount ?? 0)
const targetVerifyCount = computed(() => context.value?.targetVerifyCount ?? 2)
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
  if (!isOpen || !qId) return
  await loadWorkbench(qId)
}, { immediate: true })

async function loadWorkbench(qId: number) {
  loading.value = true
  analyzeError.value = ''
  verifyFeedback.value = null
  seedFeedback.value = null
  selectedAnswers.value = {}
  try {
    const [ctx, sims] = await Promise.all([
      getWrongQuestionRemediationContext(qId),
      getSimilarQuestions(qId, 4)
    ])
    context.value = ctx
    analysis.value = ctx.analysis ?? null
    similarQuestions.value = sims
  } catch {
    analyzeError.value = '加载闭环上下文失败，请稍后重试。'
  } finally {
    loading.value = false
  }
}

async function runAnalyze(forceRefresh = false) {
  if (!props.questionId) return
  analyzing.value = true
  analyzeError.value = ''
  try {
    const res = await analyzeWrongQuestion(props.questionId, forceRefresh)
    analysis.value = res
    if (context.value) {
      const nextStatus = context.value.remediationStatus === 'PENDING' ? 'ANALYZED' : context.value.remediationStatus
      context.value = { ...context.value, analysis: res, remediationStatus: nextStatus }
      emitUpdated(nextStatus, context.value.verifiedCount, context.value.targetVerifyCount, nextStatus === 'VERIFIED')
    }
  } catch {
    analyzeError.value = 'AI 归因分析暂时不可用，请稍后再试。'
  } finally {
    analyzing.value = false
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
  if (!props.questionId) return
  const answer = selectedAnswers.value[attemptQuestionId] ?? []
  if (!answer.length) return
  submittingId.value = attemptQuestionId
  try {
    const res = await submitWrongQuestionVerifyAttempt(props.questionId, { attemptQuestionId, answer })
    verifyFeedback.value = res
    if (context.value) {
      context.value = {
        ...context.value,
        verifiedCount: res.verifiedCount,
        targetVerifyCount: res.targetVerifyCount,
        remediationStatus: res.remediationStatus
      }
    }
    emitUpdated(res.remediationStatus, res.verifiedCount, res.targetVerifyCount, res.autoMastered)
  } finally {
    submittingId.value = null
  }
}

async function seedFlashcard() {
  if (!props.questionId) return
  seedingFlashcard.value = true
  try {
    const res = await createWrongQuestionFlashcard(props.questionId)
    seedFeedback.value = {
      message: res.alreadyExists ? `提示：${res.message}` : res.message,
      targetRoute: '/flashcards'
    }
  } finally {
    seedingFlashcard.value = false
  }
}

async function seedNote() {
  if (!props.questionId) return
  seedingNote.value = true
  try {
    const res = await createWrongQuestionNote(props.questionId)
    seedFeedback.value = {
      message: res.alreadyExists ? `提示：${res.message}` : res.message,
      targetRoute: '/notes'
    }
  } finally {
    seedingNote.value = false
  }
}

function jumpToKnowledge(entity: string) {
  emit('close')
  router.push({ path: '/knowledge', query: entity ? { q: entity } : undefined })
}

function jumpToFeynman() {
  emit('close')
  router.push({
    path: '/knowledge',
    query: context.value?.knowledgePointId ? { feynmanKpId: String(context.value.knowledgePointId) } : undefined
  })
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
  mastered: boolean
) {
  if (!props.questionId) return
  emit('updated', {
    questionId: props.questionId,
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
  display: flex;
  flex-direction: column;
  gap: 14px;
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
  font-size: var(--fs-12);
  color: var(--text-secondary);
}

.wq-stem-box {
  margin: 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--surface-subtle);
  border: 1px solid var(--border-subtle);
  font-size: var(--fs-14);
  color: var(--text-primary);
}

.wq-sections {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.wq-section-card {
  padding: 14px;
  border-radius: 12px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-elevated);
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
  font-size: var(--fs-15);
  color: var(--text-primary);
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
  border-radius: 999px;
  font-size: var(--fs-12);
  font-weight: 600;
}

.wq-badge--neutral,
.wq-source-tag {
  background: var(--surface-subtle);
  color: var(--text-secondary);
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
  font-size: var(--fs-14);
  color: var(--text-primary);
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
  border-radius: 8px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-subtle);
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
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--accent);
}

.wq-triple-note,
.wq-muted-tip,
.wq-triple-evidence {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-secondary);
}

.wq-steps-list {
  margin: 0;
  padding-left: 18px;
  font-size: var(--fs-13);
  color: var(--text-secondary);
}

.wq-verify-banner {
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--border-subtle);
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
  font-size: var(--fs-14);
}

.wq-similar-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wq-similar-item {
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-subtle);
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
  font-size: var(--fs-14);
  color: var(--text-primary);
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
  border-radius: 8px;
  border: 1px solid transparent;
  cursor: pointer;
  font-size: var(--fs-13);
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
  font-size: var(--fs-13);
  color: var(--success);
  display: flex;
  align-items: center;
  gap: 8px;
}

.wq-error-text {
  margin: 0;
  font-size: var(--fs-13);
  color: var(--danger);
}

.btn-link {
  border: 0;
  background: transparent;
  color: var(--accent);
  font-size: var(--fs-13);
  cursor: pointer;
  padding: 0;
  text-decoration: underline;
}

@media (prefers-reduced-motion: reduce) {
  .wq-triple-chip {
    transition: none;
  }
}
</style>
