<script setup lang="ts">
import { ref, watch } from 'vue'
import { AlertCircle, ArrowRight, CheckCircle2, Layers } from '@lucide/vue'
import SpringModal from './SpringModal.vue'
import { apiError, learningApi } from '../api/client'
import type { FadedExampleGenerateResponse, FadedExampleVerifyResponse } from '../api/types'

const props = defineProps<{
  open: boolean
  topic: string
}>()

const emit = defineEmits<{
  close: []
}>()

const loading = ref(false)
const verifying = ref(false)
const error = ref('')
const data = ref<FadedExampleGenerateResponse | null>(null)
const currentStage = ref<1 | 2 | 3>(1)
const stage2Choice = ref('')
const stage3Choice = ref('')
const stage2Result = ref<FadedExampleVerifyResponse | null>(null)
const stage3Result = ref<FadedExampleVerifyResponse | null>(null)

async function loadExample() {
  const cleanTopic = props.topic.trim()
  if (!cleanTopic || typeof learningApi.generateFadedExample !== 'function') return
  loading.value = true
  error.value = ''
  data.value = null
  currentStage.value = 1
  stage2Choice.value = ''
  stage3Choice.value = ''
  stage2Result.value = null
  stage3Result.value = null
  try {
    data.value = await learningApi.generateFadedExample({ topic: cleanTopic })
  } catch (cause) {
    error.value = apiError(cause, '生成渐隐式样例失败，请稍后重试。')
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.open, props.topic] as const,
  ([isOpen]) => {
    if (isOpen) void loadExample()
  },
  { immediate: true },
)

async function verifyStage(stage: 2 | 3) {
  if (!data.value || verifying.value) return
  const key = stage === 2 ? stage2Choice.value : stage3Choice.value
  if (!key) return
  verifying.value = true
  error.value = ''
  try {
    const res = await learningApi.verifyFadedExample({
      sessionId: data.value.sessionId,
      stage,
      selectedKey: key,
    })
    if (stage === 2) stage2Result.value = res
    else stage3Result.value = res
  } catch (cause) {
    error.value = apiError(cause, '核验作答失败，请稍后重试。')
  } finally {
    verifying.value = false
  }
}
</script>

<template>
  <SpringModal :open="open" :title="`渐隐式样例实训 · ${topic}`" max-width="680px" @close="emit('close')">
    <div class="fade-modal-body" data-testid="faded-worked-example-modal">
      <div class="fade-stepper" role="tablist" aria-label="渐隐式样例三阶段">
        <button type="button" role="tab" class="fade-step-btn" :class="{ active: currentStage === 1 }" :aria-selected="currentStage === 1" @click="currentStage = 1">
          1. 完整样例示范
        </button>
        <button type="button" role="tab" class="fade-step-btn" :class="{ active: currentStage === 2 }" :aria-selected="currentStage === 2" data-testid="fade-tab-stage-2" @click="currentStage = 2">
          2. 渐隐挖空补全
        </button>
        <button type="button" role="tab" class="fade-step-btn" :class="{ active: currentStage === 3 }" :aria-selected="currentStage === 3" data-testid="fade-tab-stage-3" @click="currentStage = 3">
          3. 独立变式迁移
        </button>
      </div>

      <p v-if="error" class="fade-error" role="alert">
        <AlertCircle :size="14" aria-hidden="true" />
        <span>{{ error }}</span>
      </p>
      <p v-if="loading" class="fade-muted">正在基于课程图谱多跳链合成三阶渐隐演练…</p>

      <template v-else-if="data">
        <div v-if="currentStage === 1" class="fade-stage">
          <p class="fade-intro">先通读以下完整推导链，把握概念间的方向与承接关系：</p>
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

        <div v-else-if="currentStage === 2" class="fade-stage">
          <p class="fade-prompt">{{ data.stage2Prompt }}</p>
          <div class="fade-options">
            <button
              v-for="opt in data.stage2Options"
              :key="opt.key"
              type="button"
              class="fade-option-btn"
              :class="{ active: stage2Choice === opt.key }"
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

        <div v-else class="fade-stage">
          <p class="fade-prompt">{{ data.stage3Prompt }}</p>
          <div class="fade-options">
            <button
              v-for="opt in data.stage3Options"
              :key="opt.key"
              type="button"
              class="fade-option-btn"
              :class="{ active: stage3Choice === opt.key }"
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
          </div>
          <div v-if="stage3Result" class="fade-feedback" :class="stage3Result.correct ? 'ok' : 'warn'" data-testid="fade-s3-feedback">
            <CheckCircle2 v-if="stage3Result.correct" :size="14" aria-hidden="true" />
            <div>
              <strong>{{ stage3Result.feedback }}</strong>
              <p v-if="stage3Result.expectedHint">{{ stage3Result.expectedHint }}</p>
            </div>
          </div>
        </div>

        <p class="fade-note">{{ data.academicNote }}</p>
      </template>
    </div>
  </SpringModal>
</template>

<style scoped>
.fade-modal-body {
  display: grid;
  gap: 14px;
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
  font-size: 12px;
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
  font-size: 12px;
}
.fade-muted,
.fade-intro {
  margin: 0;
  color: var(--text-muted);
  font-size: 13px;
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
  font-size: 13px;
  color: var(--text);
}
.fade-chain-item p {
  margin: 0;
  font-size: 12px;
  color: var(--text-muted);
}
.fade-prompt {
  margin: 0;
  font-size: 13px;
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
  font-size: 13px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
}
</style>
