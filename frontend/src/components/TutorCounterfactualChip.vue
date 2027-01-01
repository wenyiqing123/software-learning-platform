<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { AlertCircle, CheckCircle2, Flame, RotateCcw, Send } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { CounterfactualChallengeResponse, CounterfactualVerifyResponse } from '../api/types'

const props = defineProps<{
  triples: Array<{ subject: string; predicate: string; object: string }>
  disabled?: boolean
}>()

const expanded = ref(false)
const loading = ref(false)
const verifying = ref(false)
const error = ref('')
const challenge = ref<CounterfactualChallengeResponse | null>(null)
const reasoning = ref('')
const verdict = ref<CounterfactualVerifyResponse | null>(null)
let genSeq = 0
let verifySeq = 0

function resetChallenge() {
  genSeq++
  verifySeq++
  loading.value = false
  verifying.value = false
  error.value = ''
  challenge.value = null
  reasoning.value = ''
  verdict.value = null
}

watch(
  () => props.triples.map((t) => `${t.subject}|${t.predicate}|${t.object}`).join(';;'),
  () => {
    resetChallenge()
    expanded.value = false
  },
)

async function loadChallenge() {
  if (typeof learningApi.generateCounterfactualChallenge !== 'function') return
  const seq = ++genSeq
  loading.value = true
  error.value = ''
  try {
    const res = await learningApi.generateCounterfactualChallenge({
      triples: props.triples.slice(0, 6),
    })
    if (seq !== genSeq) return
    challenge.value = res
  } catch (cause) {
    if (seq !== genSeq) return
    error.value = apiError(cause, '生成边界反转追问失败。')
  } finally {
    if (seq === genSeq) loading.value = false
  }
}

async function toggleOpen() {
  if (expanded.value) {
    expanded.value = false
    return
  }
  expanded.value = true
  if (challenge.value) return
  await loadChallenge()
}

async function submitReasoning() {
  if (!challenge.value || reasoning.value.trim().length < 4 || verifying.value) return
  const seq = ++verifySeq
  verifying.value = true
  error.value = ''
  try {
    const res = await learningApi.verifyCounterfactualChallenge({
      challengeId: challenge.value.challengeId,
      studentReasoning: reasoning.value.trim(),
    })
    if (seq !== verifySeq) return
    verdict.value = res
  } catch (cause) {
    if (seq !== verifySeq) return
    error.value = apiError(cause, '核验边界推理失败。')
  } finally {
    if (seq === verifySeq) verifying.value = false
  }
}

function onSessionChanged() {
  resetChallenge()
  expanded.value = false
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
})

onBeforeUnmount(() => {
  genSeq++
  verifySeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <div class="cf-wrap" data-testid="tutor-counterfactual-chip">
    <button
      type="button"
      class="cf-trigger"
      :disabled="disabled"
      :aria-expanded="expanded"
      data-testid="cf-trigger-btn"
      @click="toggleOpen"
    >
      <Flame :size="13" aria-hidden="true" />
      <span>{{ expanded ? '收起边界反转追问' : '反事实边界追问 · 抗盲从微挑战' }}</span>
    </button>

    <section v-if="expanded" class="cf-card" data-testid="cf-challenge-card">
      <div v-if="error" class="cf-error" role="alert">
        <AlertCircle :size="13" aria-hidden="true" />
        <span>{{ error }}</span>
        <button v-if="!challenge" type="button" class="cf-retry-btn" @click="loadChallenge">
          <RotateCcw :size="12" aria-hidden="true" />
          <span>重试</span>
        </button>
      </div>
      <p v-if="loading" class="cf-muted">正在提取约束关系并构造边界反转假设…</p>
      <template v-else-if="challenge">
        <p class="cf-scenario">{{ challenge.scenarioPrompt }}</p>
        <p class="cf-hint">{{ challenge.guidingHint }}</p>
        <div class="cf-form">
          <textarea
            v-model="reasoning"
            rows="2"
            maxlength="1000"
            data-testid="cf-reasoning-input"
            placeholder="例如：若取消该约束，系统会出现依赖断裂风险，应通过接口隔离与回归测试兜底……"
          ></textarea>
          <button
            type="button"
            class="cf-submit-btn"
            :disabled="verifying || reasoning.trim().length < 4"
            data-testid="cf-submit-btn"
            @click="submitReasoning"
          >
            <Send :size="13" aria-hidden="true" />
            <span>{{ verifying ? '核验中…' : '核验边界推理' }}</span>
          </button>
        </div>
        <div v-if="verdict" class="cf-verdict" :class="verdict.passed ? 'ok' : 'warn'" data-testid="cf-verdict">
          <CheckCircle2 v-if="verdict.passed" :size="14" aria-hidden="true" />
          <div>
            <strong>{{ verdict.score }} 分 · {{ verdict.feedback }}</strong>
            <p>{{ verdict.expectedMechanism }}</p>
          </div>
        </div>
      </template>
    </section>
  </div>
</template>

<style scoped>
.cf-wrap {
  display: grid;
  gap: 8px;
  margin-top: 8px;
}
.cf-trigger {
  display: inline-flex;
  align-items: center;
  justify-self: start;
  gap: 6px;
  min-height: 30px;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.cf-trigger:hover {
  border-color: var(--accent);
  color: var(--accent-strong);
}
.cf-card {
  display: grid;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-focus);
  background: var(--surface-soft);
}
.cf-scenario {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.5;
}
.cf-hint,
.cf-muted {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.cf-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.cf-retry-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 24px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.cf-form {
  display: grid;
  gap: 8px;
}
.cf-form textarea {
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-caption);
}
.cf-submit-btn {
  display: inline-flex;
  align-items: center;
  justify-self: start;
  gap: 5px;
  min-height: 30px;
  padding: 0 12px;
  border-radius: var(--radius-xs);
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.cf-submit-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.cf-verdict {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
}
.cf-verdict.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.cf-verdict.warn {
  background: color-mix(in srgb, var(--warning) 14%, transparent);
  color: var(--text);
}
.cf-verdict p {
  margin: 4px 0 0;
  color: var(--text-muted);
}
</style>
