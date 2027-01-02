<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { AlertCircle, CheckCircle2, Code2, GitCompare, RotateCcw, Send } from '@lucide/vue'
import ContentSkeleton from './ContentSkeleton.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { apiError, learningApi } from '../api/client'
import type { ClinicCasePublicView, ClinicEvaluateResponse } from '../api/types'

const cases = ref<ClinicCasePublicView[]>([])
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const activeCaseId = ref('')
const pickedLines = ref<number[]>([])
const selectedPrinciple = ref('')
const refactorIdea = ref('')
const result = ref<ClinicEvaluateResponse | null>(null)
const activeCase = computed(() => cases.value.find((c) => c.caseId === activeCaseId.value) ?? null)
const caseIds = computed(() => cases.value.map((c) => c.caseId))
let loadSeq = 0
let submitSeq = 0

async function loadCases() {
  if (typeof learningApi.listCodeClinicCases !== 'function') return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    const list = await learningApi.listCodeClinicCases()
    if (seq !== loadSeq) return
    cases.value = Array.isArray(list) ? list : []
    if (cases.value.length && !cases.value.some((c) => c.caseId === activeCaseId.value)) {
      selectCase(cases.value[0].caseId)
    }
  } catch (cause) {
    if (seq !== loadSeq) return
    error.value = apiError(cause, '加载代码走查诊所案例失败，请稍后重试。')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function selectCase(caseId: string) {
  submitSeq++
  submitting.value = false
  activeCaseId.value = caseId
  pickedLines.value = []
  selectedPrinciple.value = ''
  refactorIdea.value = ''
  result.value = null
  error.value = ''
}

function toggleLine(lineNo: number) {
  if (pickedLines.value.includes(lineNo)) {
    pickedLines.value = pickedLines.value.filter((n) => n !== lineNo)
  } else {
    pickedLines.value = [...pickedLines.value, lineNo].sort((a, b) => a - b)
  }
}

async function submitReview() {
  if (!activeCase.value || !selectedPrinciple.value || submitting.value) return
  const seq = ++submitSeq
  submitting.value = true
  error.value = ''
  try {
    const res = await learningApi.evaluateCodeClinic({
      caseId: activeCase.value.caseId,
      identifiedLines: pickedLines.value,
      selectedPrinciple: selectedPrinciple.value,
      refactorIdea: refactorIdea.value.trim(),
    })
    if (seq !== submitSeq) return
    result.value = res
  } catch (cause) {
    if (seq !== submitSeq) return
    error.value = apiError(cause, '提交代码走查诊断失败。')
  } finally {
    if (seq === submitSeq) submitting.value = false
  }
}

function onSessionChanged() {
  submitSeq++
  pickedLines.value = []
  selectedPrinciple.value = ''
  refactorIdea.value = ''
  result.value = null
  error.value = ''
  void loadCases()
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
  void loadCases()
})

onBeforeUnmount(() => {
  loadSeq++
  submitSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="clinic-panel" data-testid="code-review-clinic-panel" aria-label="代码坏味道与设计原则走查诊所">
    <header class="clinic-head">
      <div class="clinic-title-block">
        <div class="clinic-title-row">
          <Code2 :size="16" aria-hidden="true" />
          <h2>代码坏味道走查诊所</h2>
        </div>
        <p class="section-description clinic-sub">纯静态审查软件工程反模式代码：点选问题行、判断违背原则并填写重构思路，提交后查看反事实最小重构 Diff 与图谱依据。</p>
      </div>
      <div class="clinic-case-chips" role="group" aria-label="选择走查案例">
        <button
          v-for="item in cases"
          :key="item.caseId"
          type="button"
          class="clinic-chip"
          :class="{ active: item.caseId === activeCaseId }"
          :aria-pressed="item.caseId === activeCaseId"
          :data-testid="`clinic-case-${item.caseId}`"
          @click="selectCase(item.caseId)"
        >
          {{ item.title }}
        </button>
      </div>
    </header>

    <div v-if="error" class="clinic-error" role="alert">
      <AlertCircle :size="14" aria-hidden="true" />
      <span>{{ error }}</span>
      <button v-if="!cases.length" type="button" class="clinic-retry-btn" @click="loadCases">
        <RotateCcw :size="12" aria-hidden="true" />
        <span>重试加载</span>
      </button>
    </div>
    <ContentSkeleton v-if="loading && !cases.length" variant="cards" :delay-ms="0" label="正在加载软件工程代码走查案例…" />

    <ContentSwapStage
      v-else-if="activeCase"
      :swap-key="activeCaseId"
      :order="caseIds"
    >
      <div class="clinic-case-stage">
        <div class="clinic-scenario">
        <span class="clinic-meta-tag">{{ activeCase.difficulty }} · {{ activeCase.language }}</span>
        <span>{{ activeCase.scenario }}</span>
      </div>

      <div class="clinic-code-box" role="group" aria-label="点击行号标记疑似缺陷行">
        <button
          v-for="line in activeCase.lines"
          :key="line.lineNo"
          type="button"
          class="clinic-code-line"
          :aria-pressed="pickedLines.includes(line.lineNo)"
          :class="{
            'is-picked': pickedLines.includes(line.lineNo),
            'is-matched': result?.evaluation.matchedLines.includes(line.lineNo),
            'is-missed': result?.evaluation.missedLines.includes(line.lineNo),
          }"
          :data-testid="`clinic-line-${line.lineNo}`"
          @click="toggleLine(line.lineNo)"
        >
          <span class="clinic-line-no">{{ line.lineNo }}</span>
          <code class="clinic-line-text">{{ line.text }}</code>
        </button>
      </div>

      <div class="clinic-form">
        <label class="clinic-field">
          <span>违背的设计原则 / 工程规范</span>
          <select v-model="selectedPrinciple" data-testid="clinic-principle-select">
            <option value="">请选择…</option>
            <option v-for="opt in activeCase.principleOptions" :key="opt" :value="opt">{{ opt }}</option>
          </select>
        </label>
        <label class="clinic-field">
          <span>最小重构思路（静态走查说明，不会执行代码）</span>
          <textarea
            v-model="refactorIdea"
            data-testid="clinic-refactor-input"
            rows="2"
            maxlength="1000"
            placeholder="例如：抽取策略接口利用多态替代硬编码 if/else，或使用 PreparedStatement 参数化查询……"
          ></textarea>
        </label>
        <div class="clinic-submit-row">
          <span class="clinic-picked-hint">已标记行号：{{ pickedLines.length ? pickedLines.join(', ') : '尚未选择' }}</span>
          <button
            type="button"
            class="clinic-btn-primary"
            :disabled="!selectedPrinciple || submitting"
            data-testid="clinic-submit-btn"
            @click="submitReview"
          >
            <Send :size="14" aria-hidden="true" />
            <span>{{ submitting ? '评测中…' : '提交走查诊断' }}</span>
          </button>
        </div>
      </div>

      <section v-if="result" class="clinic-result" data-testid="clinic-result-panel" aria-live="polite">
        <div class="clinic-result-head">
          <CheckCircle2 :size="15" aria-hidden="true" />
          <strong>诊断得分：{{ result.evaluation.score }} 分</strong>
          <span class="clinic-meta-tag" :class="result.evaluation.principleMatched ? 'ok' : 'warn'">
            原则判断：{{ result.evaluation.principleMatched ? '正确' : `应为「${result.evaluation.expectedPrinciple}」` }}
          </span>
          <span class="clinic-meta-tag">行定位 F1：{{ (result.evaluation.lineF1 * 100).toFixed(0) }}%</span>
        </div>
        <p class="clinic-summary">{{ result.evaluation.diagnosisSummary }}</p>

        <div class="clinic-diff-grid">
          <article class="clinic-diff-card before">
            <strong>重构前（反模式）</strong>
            <p>{{ result.evaluation.beforeSnippet }}</p>
          </article>
          <article class="clinic-diff-card after">
            <div class="clinic-diff-head">
              <GitCompare :size="13" aria-hidden="true" />
              <strong>反事实最小重构方案</strong>
            </div>
            <p>{{ result.evaluation.afterSnippet }}</p>
          </article>
        </div>

        <p class="clinic-cf-note">{{ result.evaluation.counterfactualExplanation }}</p>

        <div v-if="result.evidenceTriples.length" class="clinic-ev-list">
          <span class="clinic-ev-label">课程图谱依据：</span>
          <span v-for="(ev, idx) in result.evidenceTriples" :key="idx" class="clinic-ev-pill">{{ ev }}</span>
        </div>
      </section>
      </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.clinic-panel {
  display: grid;
  gap: 14px;
  padding: var(--card-padding);
  border-radius: var(--radius-md);
  border: 1px solid var(--border-default);
  background: var(--surface);
}
.clinic-head {
  display: grid;
  gap: 10px;
}
.clinic-title-block {
  display: grid;
  gap: 2px;
}
.clinic-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text);
}
.clinic-title-row h2 {
  margin: 0;
  font-size: var(--fs-title-sm);
  font-weight: 600;
}
.clinic-sub {
  margin: 4px 0 0;
}
.clinic-case-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.clinic-chip {
  min-height: 30px;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.clinic-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}
.clinic-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.clinic-retry-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.clinic-empty {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.clinic-case-stage {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.clinic-scenario {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-small);
  color: var(--text);
}
.clinic-meta-tag {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.clinic-meta-tag.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
  border-color: var(--border-focus);
}
.clinic-meta-tag.warn {
  background: color-mix(in srgb, var(--warning) 16%, transparent);
  color: var(--warning);
}
.clinic-code-box {
  display: grid;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  overflow-x: auto;
}
.clinic-code-line {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  width: 100%;
  padding: 6px 12px;
  border: 0;
  border-bottom: 1px solid var(--border-soft);
  background: transparent;
  color: var(--text);
  text-align: left;
  cursor: pointer;
}
.clinic-code-line:last-child {
  border-bottom: 0;
}
.clinic-code-line.is-picked {
  background: var(--accent-soft);
}
.clinic-code-line.is-matched {
  background: color-mix(in srgb, var(--accent) 22%, transparent);
}
.clinic-code-line.is-missed {
  background: color-mix(in srgb, var(--warning) 18%, transparent);
}
.clinic-line-no {
  min-width: 24px;
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  text-align: right;
  user-select: none;
}
.clinic-line-text {
  font-family: var(--font-mono);
  font-size: var(--fs-small);
  white-space: pre;
}
.clinic-form {
  display: grid;
  gap: 10px;
}
.clinic-field {
  display: grid;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.clinic-field select,
.clinic-field textarea {
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
}
.clinic-submit-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.clinic-picked-hint {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.clinic-btn-primary {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 16px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
}
.clinic-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.clinic-result {
  display: grid;
  gap: 10px;
  padding: 12px 14px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-focus);
}
.clinic-result-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-small);
}
.clinic-summary,
.clinic-cf-note {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text);
  line-height: 1.6;
}
.clinic-diff-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.clinic-diff-card {
  display: grid;
  gap: 6px;
  padding: 10px 12px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
}
.clinic-diff-card.before {
  border-top: 3px solid var(--warning);
}
.clinic-diff-card.after {
  border-top: 3px solid var(--accent);
}
.clinic-diff-head {
  display: flex;
  align-items: center;
  gap: 6px;
}
.clinic-diff-card p {
  margin: 0;
  color: var(--text-muted);
  line-height: 1.5;
}
.clinic-ev-list {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
}
.clinic-ev-label {
  color: var(--text-muted);
}
.clinic-ev-pill {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
}
@media (max-width: 900px) {
  .clinic-diff-grid {
    grid-template-columns: 1fr;
  }
}
</style>
