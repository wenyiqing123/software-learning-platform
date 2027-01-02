<script setup lang="ts">
import { inject, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { routerKey } from 'vue-router'
import { AlertCircle, ArrowRight, CheckCircle2, Layers, X } from '@lucide/vue'
import SpringModal from './SpringModal.vue'
import ContentSkeleton from './ContentSkeleton.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { apiError, learningApi } from '../api/client'
import type { FadedExampleGenerateResponse, FadedExampleVerifyResponse } from '../api/types'

const props = defineProps<{
  open: boolean
  topic: string
}>()

const emit = defineEmits<{
  close: []
}>()

const router = inject(routerKey, null)
const loading = ref(false)
const verifying = ref(false)
const error = ref('')
const data = ref<FadedExampleGenerateResponse | null>(null)
const STAGE_ORDER = [1, 2, 3] as const
const currentStage = ref<1 | 2 | 3>(1)
const stage2Choice = ref('')
const stage3Choice = ref('')
const stage2Result = ref<FadedExampleVerifyResponse | null>(null)
const stage3Result = ref<FadedExampleVerifyResponse | null>(null)
let loadSeq = 0
let verifySeq = 0

function resetState() {
  loadSeq++
  verifySeq++
  loading.value = false
  verifying.value = false
  error.value = ''
  data.value = null
  currentStage.value = 1
  stage2Choice.value = ''
  stage3Choice.value = ''
  stage2Result.value = null
  stage3Result.value = null
}

async function loadExample() {
  const cleanTopic = props.topic.trim()
  if (!cleanTopic || typeof learningApi.generateFadedExample !== 'function') return
  resetState()
  const seq = loadSeq
  loading.value = true
  try {
    const res = await learningApi.generateFadedExample({ topic: cleanTopic })
    if (seq !== loadSeq) return
    data.value = res
  } catch (cause) {
    if (seq !== loadSeq) return
    error.value = apiError(cause, '生成渐隐式样例失败，请稍后重试。')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

watch(
  () => [props.open, props.topic] as const,
  ([isOpen]) => {
    if (isOpen) void loadExample()
    else resetState()
  },
  { immediate: true },
)

async function verifyStage(stage: 2 | 3) {
  if (!data.value || verifying.value) return
  const key = stage === 2 ? stage2Choice.value : stage3Choice.value
  if (!key) return
  const sessionId = data.value.sessionId
  const seq = ++verifySeq
  const currentLoadSeq = loadSeq
  verifying.value = true
  error.value = ''
  try {
    const res = await learningApi.verifyFadedExample({
      sessionId,
      stage,
      selectedKey: key,
    })
    if (seq !== verifySeq || currentLoadSeq !== loadSeq) return
    if (stage === 2) stage2Result.value = res
    else stage3Result.value = res
  } catch (cause) {
    if (seq !== verifySeq || currentLoadSeq !== loadSeq) return
    error.value = apiError(cause, '核验作答失败，请稍后重试。')
  } finally {
    if (seq === verifySeq) verifying.value = false
  }
}

function onTabKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowRight') {
    event.preventDefault()
    currentStage.value = currentStage.value === 3 ? 1 : ((currentStage.value + 1) as 1 | 2 | 3)
  } else if (event.key === 'ArrowLeft') {
    event.preventDefault()
    currentStage.value = currentStage.value === 1 ? 3 : ((currentStage.value - 1) as 1 | 2 | 3)
  }
}

function goPracticeTransfer() {
  emit('close')
  void router?.push({ path: '/practice', query: { mode: 'drill' } })
}

function onSessionChanged() {
  resetState()
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
})

onBeforeUnmount(() => {
  loadSeq++
  verifySeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <SpringModal :open="open" @close="emit('close')">
    <div
      class="fade-dialog-card"
      role="dialog"
      aria-modal="true"
      aria-labelledby="fade-dialog-title"
      data-testid="faded-worked-example-modal"
    >
      <header class="fade-dialog-head">
        <div class="fade-dialog-title-wrap">
          <h2 id="fade-dialog-title">渐隐式样例实训 · {{ topic }}</h2>
          <p class="fade-dialog-sub">三阶脚手架：完整示范 → 渐隐挖空 → 独立变式迁移</p>
        </div>
        <button
          type="button"
          class="fade-close-btn"
          aria-label="关闭渐隐式样例弹窗"
          data-testid="fade-modal-close-btn"
          @click="emit('close')"
        >
          <X :size="16" aria-hidden="true" />
        </button>
      </header>

      <div class="fade-modal-body">
        <div class="fade-stepper" role="tablist" aria-label="渐隐式样例三阶段" @keydown="onTabKeydown">
          <button
            id="fade-tab-1"
            type="button"
            role="tab"
            class="fade-step-btn"
            :class="{ active: currentStage === 1 }"
            :aria-selected="currentStage === 1"
            :tabindex="currentStage === 1 ? 0 : -1"
            aria-controls="fade-panel-1"
            @click="currentStage = 1"
          >
            1. 完整样例示范
          </button>
          <button
            id="fade-tab-2"
            type="button"
            role="tab"
            class="fade-step-btn"
            :class="{ active: currentStage === 2 }"
            :aria-selected="currentStage === 2"
            :tabindex="currentStage === 2 ? 0 : -1"
            aria-controls="fade-panel-2"
            data-testid="fade-tab-stage-2"
            @click="currentStage = 2"
          >
            2. 渐隐挖空补全
          </button>
          <button
            id="fade-tab-3"
            type="button"
            role="tab"
            class="fade-step-btn"
            :class="{ active: currentStage === 3 }"
            :aria-selected="currentStage === 3"
            :tabindex="currentStage === 3 ? 0 : -1"
            aria-controls="fade-panel-3"
            data-testid="fade-tab-stage-3"
            @click="currentStage = 3"
          >
            3. 独立变式迁移
          </button>
        </div>

        <p v-if="error" class="fade-error" role="alert">
          <AlertCircle :size="14" aria-hidden="true" />
          <span>{{ error }}</span>
        </p>
        <div v-if="loading" class="fade-skeleton-wrap">
          <ContentSkeleton variant="cards" :delay-ms="0" label="正在基于课程图谱多跳链合成三阶渐隐演练…" />
        </div>

        <template v-else-if="data">
          <ContentSwapStage
            :swap-key="currentStage"
            :order="STAGE_ORDER"
            variant="slide"
          >
          <div v-if="currentStage === 1" id="fade-panel-1" role="tabpanel" aria-labelledby="fade-tab-1" class="fade-stage">
            <p class="fade-intro">先通读以下锚点推导链，把握概念间的方向与承接关系：</p>
            <ol class="fade-chain">
              <li v-for="step in data.stage1Chain" :key="step.stepOrder" class="fade-chain-item">
                <div class="fade-triple-pill">
                  <Layers :size="13" aria-hidden="true" />
                  <strong>{{ step.subject }}</strong>
                  <span>— {{ step.predicate }} →</span>
                  <strong>{{ step.object }}</strong>
                </div>
                <p>{{ step.explanation }}</p>
              </li>
            </ol>
            <div class="fade-actions">
              <button type="button" class="fade-btn-primary" @click="currentStage = 2">
                <span>进入第 2 步：渐隐挖空</span>
                <ArrowRight :size="14" aria-hidden="true" />
              </button>
            </div>
          </div>

          <div v-else-if="currentStage === 2" id="fade-panel-2" role="tabpanel" aria-labelledby="fade-tab-2" class="fade-stage">
            <p class="fade-prompt">{{ data.stage2Prompt }}</p>
            <div class="fade-options">
              <button
                v-for="opt in data.stage2Options"
                :key="opt.key"
                type="button"
                class="fade-option-btn"
                :class="{ active: stage2Choice === opt.key }"
                :aria-pressed="stage2Choice === opt.key"
                :data-testid="`fade-s2-opt-${opt.key}`"
                @click="stage2Choice = opt.key"
              >
                <strong>{{ opt.key }}.</strong>
                <span>{{ opt.text }}</span>
              </button>
            </div>
            <div class="fade-actions">
              <button type="button" class="fade-btn-primary" :disabled="!stage2Choice || verifying" data-testid="fade-s2-verify-btn" @click="verifyStage(2)">
                核验挖空答案
              </button>
              <button v-if="stage2Result?.correct" type="button" class="fade-btn-outline" @click="currentStage = 3">
                进入第 3 步迁移
              </button>
            </div>
            <div v-if="stage2Result" class="fade-feedback" :class="stage2Result.correct ? 'ok' : 'warn'" data-testid="fade-s2-feedback">
              <CheckCircle2 v-if="stage2Result.correct" :size="14" aria-hidden="true" />
              <div>
                <strong>{{ stage2Result.feedback }}</strong>
                <p v-if="stage2Result.expectedHint">{{ stage2Result.expectedHint }}</p>
              </div>
            </div>
          </div>

          <div v-else id="fade-panel-3" role="tabpanel" aria-labelledby="fade-tab-3" class="fade-stage">
            <p class="fade-prompt">{{ data.stage3Prompt }}</p>
            <div class="fade-options">
              <button
                v-for="opt in data.stage3Options"
                :key="opt.key"
                type="button"
                class="fade-option-btn"
                :class="{ active: stage3Choice === opt.key }"
                :aria-pressed="stage3Choice === opt.key"
                :data-testid="`fade-s3-opt-${opt.key}`"
                @click="stage3Choice = opt.key"
              >
                <strong>{{ opt.key }}.</strong>
                <span>{{ opt.text }}</span>
              </button>
            </div>
            <div class="fade-actions">
              <button type="button" class="fade-btn-primary" :disabled="!stage3Choice || verifying" data-testid="fade-s3-verify-btn" @click="verifyStage(3)">
                提交迁移核验
              </button>
              <button v-if="stage3Result?.correct" type="button" class="fade-btn-outline" data-testid="fade-s3-go-practice" @click="goPracticeTransfer">
                <span>前往正式习题巩固</span>
                <ArrowRight :size="14" aria-hidden="true" />
              </button>
            </div>
            <div v-if="stage3Result" class="fade-feedback" :class="stage3Result.correct ? 'ok' : 'warn'" data-testid="fade-s3-feedback">
              <CheckCircle2 v-if="stage3Result.correct" :size="14" aria-hidden="true" />
              <div>
                <strong>{{ stage3Result.feedback }}</strong>
                <p v-if="stage3Result.expectedHint">{{ stage3Result.expectedHint }}</p>
              </div>
            </div>
          </div>
          </ContentSwapStage>

          <p class="fade-note">{{ data.academicNote }}</p>
        </template>
      </div>
    </div>
  </SpringModal>
</template>

<style scoped>
.fade-dialog-card {
  width: min(680px, calc(100vw - 32px));
  max-height: min(86vh, 760px);
  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  overflow: hidden;
  border-radius: var(--radius-lg);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  box-shadow: var(--shadow-lg);
}
.fade-dialog-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.fade-dialog-title-wrap {
  display: grid;
  gap: 3px;
  min-width: 0;
}
.fade-dialog-title-wrap h2 {
  margin: 0;
  font-size: var(--fs-title-sm);
  font-weight: 700;
  color: var(--text);
  overflow-wrap: anywhere;
}
.fade-dialog-sub {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.fade-close-btn {
  display: grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text-muted);
  cursor: pointer;
}
.fade-close-btn:hover {
  color: var(--text);
  border-color: var(--border-strong);
}
.fade-modal-body {
  display: grid;
  align-content: start;
  gap: 14px;
  padding: 18px 20px;
  overflow-y: auto;
}
.fade-skeleton-wrap {
  min-height: 160px;
}
.fade-stepper {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}
.fade-step-btn {
  min-height: 34px;
  padding: 4px 8px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.fade-step-btn.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}
.fade-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.fade-muted,
.fade-intro {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.fade-stage {
  display: grid;
  gap: 10px;
}
.fade-chain {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 8px;
}
.fade-chain-item {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.fade-triple-pill {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-small);
  color: var(--text);
}
.fade-chain-item p {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.fade-prompt {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text);
  line-height: 1.6;
}
.fade-options {
  display: grid;
  gap: 8px;
}
.fade-option-btn {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  text-align: left;
  font-size: var(--fs-small);
  cursor: pointer;
}
.fade-option-btn.active {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.fade-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.fade-btn-primary,
.fade-btn-outline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 0 14px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.fade-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}
.fade-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
}
.fade-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.fade-feedback {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
}
.fade-feedback.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.fade-feedback.warn {
  background: color-mix(in srgb, var(--warning) 14%, transparent);
  color: var(--text);
}
.fade-feedback p {
  margin: 4px 0 0;
  color: var(--text-muted);
}
.fade-note {
  margin: 0;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
</style>
