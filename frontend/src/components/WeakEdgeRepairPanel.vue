<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { AlertCircle, CheckCircle2, Sparkles, Wrench } from '@lucide/vue'
import { learningApi, type WeakEdgeQuestionOption, type WeakKnowledgeEdgeItem } from '../api/client'
import ContentSwapStage from './ContentSwapStage.vue'

const props = defineProps<{
  loading: boolean
  error: string
  items: WeakKnowledgeEdgeItem[]
  selectedEdgeId: string
  repairedIds: string[]
}>()

const emit = defineEmits<{
  select: [id: string]
  repaired: [item: WeakKnowledgeEdgeItem]
  retry: []
  focusEntity: [entity: string]
}>()

const repairedSet = computed(() => new Set(props.repairedIds))
const unrepairedCount = computed(() => props.items.filter((item) => !repairedSet.value.has(item.id)).length)
const activeItem = computed<WeakKnowledgeEdgeItem | null>(() => {
  if (!props.items.length) return null
  return props.items.find((item) => item.id === props.selectedEdgeId) ?? props.items[0] ?? null
})

const clozePicked = ref('')
const step1Passed = ref(false)
const selectedAnswers = ref<string[]>([])
const submitting = ref(false)
const submitError = ref('')
const verifyFeedback = ref<{ correct: boolean; explanation: string } | null>(null)

watch(
  () => activeItem.value?.id,
  () => {
    clozePicked.value = ''
    step1Passed.value = false
    selectedAnswers.value = []
    submitting.value = false
    submitError.value = ''
    verifyFeedback.value = null
  },
  { immediate: true },
)

const isActiveRepaired = computed(() => Boolean(activeItem.value && repairedSet.value.has(activeItem.value.id)))
const repairSwapOrder = computed(() => props.items.flatMap((i) => [`${i.id}-false`, `${i.id}-true`]))

const normalizedQuestionOptions = computed<WeakEdgeQuestionOption[]>(() => {
  const q = activeItem.value?.verificationQuestion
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
  const raw = String(activeItem.value?.verificationQuestion?.type || 'SINGLE').toUpperCase()
  if (raw === 'MULTIPLE') return '多选题'
  if (raw === 'TRUE_FALSE' || raw === 'JUDGE') return '判断题'
  return '单选题'
})

function isMultipleQuestion(): boolean {
  return String(activeItem.value?.verificationQuestion?.type || '').toUpperCase() === 'MULTIPLE'
}

function chooseCloze(option: string) {
  if (!activeItem.value || isActiveRepaired.value) return
  clozePicked.value = option
  step1Passed.value = option.trim() === activeItem.value.predicate.trim()
}

function toggleAnswerOption(key: string) {
  if (submitting.value || isActiveRepaired.value) return
  if (isMultipleQuestion()) {
    if (selectedAnswers.value.includes(key)) {
      selectedAnswers.value = selectedAnswers.value.filter((item) => item !== key)
    } else {
      selectedAnswers.value = [...selectedAnswers.value, key].sort()
    }
  } else {
    selectedAnswers.value = [key]
  }
}

async function submitVerification() {
  const current = activeItem.value
  if (!current || !step1Passed.value || !selectedAnswers.value.length || submitting.value) return
  submitting.value = true
  submitError.value = ''
  try {
    const answerPayload = [...selectedAnswers.value]
    const result =
      current.remediationMode === 'WRONG_REMEDIATION' && typeof learningApi.submitWrongQuestionVerifyAttempt === 'function'
        ? await learningApi.submitWrongQuestionVerifyAttempt(current.sourceQuestionId, {
            attemptQuestionId: current.verificationQuestion.id,
            answer: answerPayload,
          })
        : await learningApi.submitAnswer(current.verificationQuestion.id, answerPayload)

    const passed = Boolean(result?.correct)
    const explanation =
      typeof result?.explanation === 'string' && result.explanation.trim()
        ? result.explanation.trim()
        : passed
          ? '服务端判分通过，薄弱知识边已点亮为实线。'
          : '作答尚未命中正确选项，请结合错因提示重新核对后再提交。'

    verifyFeedback.value = { correct: passed, explanation }
    if (passed) {
      emit('repaired', current)
      window.dispatchEvent(new Event('learning:changed'))
    }
  } catch {
    submitError.value = '判分提交暂时失败，请稍后重试。'
  } finally {
    submitting.value = false
  }
}

function selectNextUnrepaired() {
  const next = props.items.find((item) => !repairedSet.value.has(item.id))
  if (next) emit('select', next.id)
}
</script>

<template>
  <section class="weak-edge-panel" data-testid="weak-edge-repair-panel" aria-label="个人薄弱知识边诊断与修补">
    <header class="weak-edge-header">
      <div class="weak-edge-title-row">
        <Wrench :size="15" aria-hidden="true" />
        <h3>薄弱知识边靶向修补</h3>
      </div>
      <span v-if="items.length" class="weak-edge-badge">
        待修补 {{ unrepairedCount }} / {{ items.length }}
      </span>
    </header>

    <p v-if="loading" class="weak-edge-status">正在结合错题归因与 14 天保持度诊断薄弱知识边…</p>

    <div v-else-if="error" class="weak-edge-error" role="alert">
      <AlertCircle :size="15" aria-hidden="true" />
      <span>{{ error }}</span>
      <button type="button" class="button button-outline button-small" @click="emit('retry')">重试</button>
    </div>

    <p v-else-if="!items.length" class="weak-edge-empty">
      当前课程关联节点下暂无待修补薄弱知识边（保持度良好且无未攻克错题）。
    </p>

    <template v-else>
      <div class="weak-edge-list" role="list">
        <button
          v-for="item in items"
          :key="item.id"
          type="button"
          class="weak-edge-item"
          :class="{
            'is-active': activeItem?.id === item.id,
            'is-repaired': repairedSet.has(item.id),
          }"
          :data-testid="'weak-edge-item-' + item.id"
          @click="emit('select', item.id)"
        >
          <span class="weak-edge-triple">
            <strong>{{ item.subject }}</strong>
            <em class="weak-edge-pred">
              {{ repairedSet.has(item.id) || (activeItem?.id === item.id && step1Passed) ? item.predicate : '待校准' }}
            </em>
            <strong>{{ item.object }}</strong>
          </span>
          <span class="weak-edge-pill" :class="{ 'is-repaired-pill': repairedSet.has(item.id) }">
            {{
              repairedSet.has(item.id)
                ? '已点亮修补'
                : item.sourceKind === 'WRONG_QUESTION'
                  ? '错题待消错'
                  : `保持 ${Math.round(item.effectiveMastery)}%`
            }}
          </span>
        </button>
      </div>

      <ContentSwapStage
        v-if="activeItem"
        :swap-key="`${props.selectedEdgeId ?? ''}-${isActiveRepaired}`"
        :order="repairSwapOrder"
        variant="slide"
      >
        <div class="weak-repair-workspace">
        <div class="weak-repair-meta">
          <div class="weak-repair-kp-row">
            <span class="weak-repair-kp">关联知识点：{{ activeItem.knowledgePointName }}</span>
            <button type="button" class="text-button" @click="emit('focusEntity', activeItem.subject)">
              聚焦起点
            </button>
          </div>
          <p class="weak-repair-reason">{{ activeItem.reasonHint }}</p>
        </div>

        <div v-if="isActiveRepaired" class="weak-repaired-banner" data-testid="weak-edge-repaired-banner">
          <div class="weak-repaired-head">
            <CheckCircle2 :size="16" aria-hidden="true" />
            <strong>已点亮修补：虚线知识边已转为实线</strong>
          </div>
          <p v-if="verifyFeedback?.explanation" class="weak-repaired-detail">{{ verifyFeedback.explanation }}</p>
          <button
            v-if="unrepairedCount > 0"
            type="button"
            class="button button-outline button-small"
            @click="selectNextUnrepaired"
          >
            继续修补下一条（剩余 {{ unrepairedCount }} 条）
          </button>
        </div>

        <template v-else>
          <div class="weak-step-card">
            <p class="weak-step-title">步骤 1 · 符号关系完形校准</p>
            <div class="weak-cloze-prompt">
              <strong>{{ activeItem.subject }}</strong>
              <span class="weak-cloze-slot" :class="{ 'is-solved': step1Passed }">
                {{ step1Passed ? activeItem.predicate : '？' }}
              </span>
              <strong>{{ activeItem.object }}</strong>
            </div>
            <div class="weak-cloze-grid" role="group" aria-label="选择正确的知识关系谓词">
              <button
                v-for="opt in activeItem.clozeOptions"
                :key="opt"
                type="button"
                class="weak-cloze-btn"
                :class="{
                  'is-picked-right': clozePicked === opt && step1Passed,
                  'is-picked-wrong': clozePicked === opt && !step1Passed,
                }"
                :data-testid="'weak-cloze-opt-' + opt"
                @click="chooseCloze(opt)"
              >
                {{ opt }}
              </button>
            </div>
            <p
              v-if="clozePicked && !step1Passed"
              class="weak-feedback-warn"
              data-testid="weak-cloze-retry-hint"
            >
              关系谓词尚未匹配，请结合课程上下文重新辨析两个概念之间的语义关联。
            </p>
            <p v-else-if="step1Passed" class="weak-feedback-ok">
              关系校准通过，请继续完成步骤 2 真题实证检验以点亮该虚线边。
            </p>
          </div>

          <div v-if="step1Passed && activeItem.verificationQuestion" class="weak-step-card">
            <div class="weak-step-head">
              <p class="weak-step-title">步骤 2 · 关联真题实证检验</p>
              <span class="weak-qtype-tag">{{ questionTypeLabel }}</span>
            </div>
            <p class="weak-verify-stem">{{ activeItem.verificationQuestion.stem }}</p>
            <div class="weak-verify-options">
              <button
                v-for="opt in normalizedQuestionOptions"
                :key="opt.key"
                type="button"
                class="weak-verify-opt"
                :class="{ 'is-selected': selectedAnswers.includes(opt.key) }"
                :aria-pressed="selectedAnswers.includes(opt.key)"
                :data-testid="'weak-verify-opt-' + opt.key"
                @click="toggleAnswerOption(opt.key)"
              >
                <span class="weak-opt-key">{{ opt.key }}</span>
                <span class="weak-opt-text">{{ opt.text }}</span>
              </button>
            </div>
            <div class="weak-verify-actions">
              <button
                type="button"
                class="button button-small"
                :disabled="submitting || selectedAnswers.length === 0"
                data-testid="weak-verify-submit"
                @click="submitVerification"
              >
                <Sparkles :size="14" aria-hidden="true" />
                <span>{{ submitting ? '判分提交中…' : '提交实证检验并点亮边' }}</span>
              </button>
            </div>
            <p v-if="submitError" class="weak-feedback-warn" role="alert">{{ submitError }}</p>
            <p
              v-if="verifyFeedback && !verifyFeedback.correct"
              class="weak-feedback-warn"
              data-testid="weak-verify-retry-hint"
            >
              {{ verifyFeedback.explanation }}
            </p>
          </div>
        </template>
        </div>
      </ContentSwapStage>
    </template>
  </section>
</template>

<style scoped>
.weak-edge-panel {
  display: grid;
  gap: 10px;
  min-width: 0;
  margin-bottom: 14px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}
.weak-edge-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.weak-edge-title-row {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
}
.weak-edge-title-row h3 {
  margin: 0;
  font-size: var(--fs-body);
  font-weight: 700;
  line-height: 1.4;
}
.weak-edge-badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.weak-edge-status,
.weak-edge-empty {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.55;
  color: var(--text-muted);
}
.weak-edge-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--danger-border);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-caption);
}
.weak-edge-list {
  display: grid;
  gap: 6px;
  max-height: 184px;
  padding-right: 2px;
  overflow-y: auto;
  overscroll-behavior: contain;
}
.weak-edge-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  padding: 8px 10px;
  text-align: left;
  border-radius: var(--radius-xs);
  border: 1px dashed var(--danger-border);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}
.weak-edge-item:hover {
  border-color: var(--danger);
}
.weak-edge-item.is-active {
  border-style: solid;
  border-color: var(--border-focus);
  box-shadow: var(--shadow-xs);
}
.weak-edge-item.is-repaired {
  border-style: solid;
  border-color: var(--dock-selected-border);
  background: var(--accent-soft);
}
.weak-edge-triple {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.weak-edge-pred {
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-style: normal;
  font-size: var(--fs-caption);
}
.weak-edge-pill {
  flex-shrink: 0;
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.weak-edge-pill.is-repaired-pill {
  background: var(--surface);
  color: var(--accent-strong);
}
.weak-repair-workspace {
  display: grid;
  gap: 10px;
  min-width: 0;
}
.weak-repair-meta {
  display: grid;
  gap: 4px;
}
.weak-repair-kp-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.weak-repair-kp {
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--accent-strong);
}
.weak-repair-reason {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--text-muted);
}
.weak-repaired-banner {
  display: grid;
  gap: 8px;
  padding: 10px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--dock-selected-border);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
}
.weak-repaired-head {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.weak-repaired-detail {
  margin: 0;
  line-height: 1.55;
  color: var(--text);
}
.weak-step-card {
  display: grid;
  gap: 8px;
  padding: 10px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--border-soft);
  background: var(--surface);
}
.weak-step-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.weak-step-title {
  margin: 0;
  font-size: var(--fs-caption);
  font-weight: 700;
  color: var(--text);
}
.weak-qtype-tag {
  flex-shrink: 0;
  white-space: nowrap;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.weak-cloze-prompt {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 6px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  font-size: var(--fs-small);
}
.weak-cloze-slot {
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  border: 1px dashed var(--danger);
  background: var(--danger-soft);
  color: var(--danger-strong);
  font-size: var(--fs-caption);
  font-weight: 700;
}
.weak-cloze-slot.is-solved {
  border-style: solid;
  border-color: var(--dock-selected-border);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.weak-cloze-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}
.weak-cloze-btn {
  padding: 6px 8px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}
.weak-cloze-btn:hover {
  border-color: var(--border-strong);
  background: var(--surface-soft);
}
.weak-cloze-btn.is-picked-right {
  border-color: var(--dock-selected-border);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.weak-cloze-btn.is-picked-wrong {
  border-color: var(--danger);
  background: var(--danger-soft);
  color: var(--danger-strong);
}
.weak-verify-stem {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.55;
  color: var(--text);
}
.weak-verify-options {
  display: grid;
  gap: 6px;
}
.weak-verify-opt {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  padding: 7px 9px;
  text-align: left;
  border-radius: var(--radius-xs);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  line-height: 1.45;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}
.weak-verify-opt:hover {
  border-color: var(--border-strong);
  background: var(--surface-soft);
}
.weak-verify-opt.is-selected {
  border-color: var(--border-focus);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.weak-opt-key {
  flex-shrink: 0;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.weak-opt-text {
  min-width: 0;
}
.weak-verify-actions {
  display: flex;
  justify-content: flex-end;
}
.weak-feedback-warn {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--danger-strong);
}
.weak-feedback-ok {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--accent-strong);
}
@media (prefers-reduced-motion: reduce) {
  .weak-edge-item,
  .weak-cloze-btn,
  .weak-verify-opt {
    transition: none;
  }
}
</style>
