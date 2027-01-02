<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { AlertCircle, CheckCircle2, FlaskConical, Plus, RotateCcw, Send, Trash2 } from '@lucide/vue'
import ContentSkeleton from './ContentSkeleton.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { apiError, learningApi } from '../api/client'
import type { BlackBoxCasePublicView, BlackBoxEvaluateResponse } from '../api/types'

const cases = ref<BlackBoxCasePublicView[]>([])
const activeCaseId = ref('')
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const rows = ref<Array<{ inputText: string; expectedBehavior: string }>>([
  { inputText: '', expectedBehavior: '' },
])
const result = ref<BlackBoxEvaluateResponse | null>(null)
let loadSeq = 0
let submitSeq = 0

const activeCase = computed(() => cases.value.find((c) => c.caseId === activeCaseId.value) ?? null)
const caseIds = computed(() => cases.value.map((c) => c.caseId))
const validRowCount = computed(() => rows.value.filter((r) => r.inputText.trim().length > 0).length)

async function loadCases() {
  if (typeof learningApi.listBlackBoxLabCases !== 'function') return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    const list = await learningApi.listBlackBoxLabCases()
    if (seq !== loadSeq) return
    cases.value = Array.isArray(list) ? list : []
    if (cases.value.length && !cases.value.some((c) => c.caseId === activeCaseId.value)) {
      selectCase(cases.value[0].caseId)
    }
  } catch (cause) {
    if (seq !== loadSeq) return
    error.value = apiError(cause, '加载黑盒测试规格用例失败，请稍后重试。')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function selectCase(caseId: string) {
  submitSeq++
  submitting.value = false
  activeCaseId.value = caseId
  rows.value = [{ inputText: '', expectedBehavior: '' }]
  result.value = null
  error.value = ''
}

function addRow() {
  if (rows.value.length >= 24) return
  rows.value.push({ inputText: '', expectedBehavior: '' })
}

function removeRow(idx: number) {
  if (rows.value.length <= 1) {
    rows.value[0] = { inputText: '', expectedBehavior: '' }
    return
  }
  rows.value.splice(idx, 1)
}

function fillExample() {
  if (!activeCase.value) return
  const firstEmpty = rows.value.find((r) => !r.inputText.trim())
  if (firstEmpty) {
    firstEmpty.inputText = activeCase.value.exampleInput
    firstEmpty.expectedBehavior = '有效等价类示例'
  } else if (rows.value.length < 24) {
    rows.value.push({ inputText: activeCase.value.exampleInput, expectedBehavior: '有效等价类示例' })
  }
}

async function submitLab() {
  if (!activeCase.value || submitting.value || validRowCount.value === 0) return
  const seq = ++submitSeq
  submitting.value = true
  error.value = ''
  try {
    const payload = rows.value
      .filter((r) => r.inputText.trim().length > 0)
      .map((r) => ({
        inputText: r.inputText.trim(),
        expectedBehavior: r.expectedBehavior.trim(),
      }))
    const res = await learningApi.evaluateBlackBoxLab({
      caseId: activeCase.value.caseId,
      testCases: payload,
    })
    if (seq !== submitSeq) return
    result.value = res
  } catch (cause) {
    if (seq !== submitSeq) return
    error.value = apiError(cause, '黑盒覆盖率评测失败，请稍后重试。')
  } finally {
    if (seq === submitSeq) submitting.value = false
  }
}

function categoryLabel(cat: string): string {
  if (cat === 'EP_VALID') return '有效等价类'
  if (cat === 'EP_INVALID') return '无效等价类'
  if (cat === 'BVA_ON') return '边界上点'
  if (cat === 'BVA_OFF') return '边界离点'
  if (cat === 'BVA_IN') return '边界内点'
  return cat
}

function onSessionChanged() {
  submitSeq++
  submitting.value = false
  rows.value = [{ inputText: '', expectedBehavior: '' }]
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
  <section class="bb-lab-panel" data-testid="blackbox-test-lab-panel" aria-label="黑盒等价类与边界值测试实验台">
    <header class="bb-head">
      <div class="bb-title-wrap">
        <div class="bb-title-row">
          <FlaskConical :size="16" aria-hidden="true" />
          <h3>黑盒测试实验台（等价类 EP + 边界值 BVA）</h3>
        </div>
        <p class="bb-sub">设计最小无冗余测试输入，自动核验有效/无效等价类与上点/离点/内点覆盖度。</p>
      </div>
      <div class="bb-case-chips" role="group" aria-label="选择测试规格">
        <button
          v-for="item in cases"
          :key="item.caseId"
          type="button"
          class="bb-chip"
          :class="{ active: item.caseId === activeCaseId }"
          :aria-pressed="item.caseId === activeCaseId"
          :data-testid="`bb-case-${item.caseId}`"
          @click="selectCase(item.caseId)"
        >
          {{ item.title }}
        </button>
      </div>
    </header>

    <div v-if="error" class="bb-error" role="alert">
      <AlertCircle :size="14" aria-hidden="true" />
      <span>{{ error }}</span>
      <button v-if="!cases.length" type="button" class="bb-btn-outline" @click="loadCases">
        <RotateCcw :size="12" aria-hidden="true" />
        <span>重试加载</span>
      </button>
    </div>

    <ContentSkeleton v-if="loading && !cases.length" variant="cards" :delay-ms="0" label="正在加载黑盒测试规格…" />

    <ContentSwapStage
      v-else-if="activeCase"
      :swap-key="activeCaseId"
      :order="caseIds"
    >
      <div class="bb-case-stage">
        <article class="bb-spec-card">
        <div class="bb-spec-meta">
          <span class="bb-badge">{{ activeCase.difficulty }}</span>
          <span class="bb-badge">有效类 {{ activeCase.validPartitionCount }}</span>
          <span class="bb-badge">无效类 {{ activeCase.invalidPartitionCount }}</span>
          <span class="bb-badge">边界目标 {{ activeCase.boundaryTargetCount }}</span>
        </div>
        <p class="bb-spec-text">{{ activeCase.specification }}</p>
        <div class="bb-spec-hint">
          <span>输入格式：{{ activeCase.inputFormatHint }}</span>
          <button type="button" class="bb-link-btn" data-testid="bb-fill-example-btn" @click="fillExample">填入示例输入（{{ activeCase.exampleInput }}）</button>
        </div>
      </article>

      <div class="bb-rows-wrap" role="group" aria-label="测试用例输入行">
        <div v-for="(row, idx) in rows" :key="idx" class="bb-row">
          <span class="bb-row-idx">#{{ idx + 1 }}</span>
          <input
            v-model="row.inputText"
            type="text"
            maxlength="120"
            class="bb-input"
            :placeholder="activeCase.inputFormatHint"
            :aria-label="`第 ${idx + 1} 条测试输入`"
            :data-testid="`bb-input-${idx}`"
          />
          <input
            v-model="row.expectedBehavior"
            type="text"
            maxlength="160"
            class="bb-input"
            placeholder="预期分类/边界说明（可选）"
            :aria-label="`第 ${idx + 1} 条预期说明`"
          />
          <button
            type="button"
            class="bb-icon-btn"
            :aria-label="`移除第 ${idx + 1} 条测试输入`"
            @click="removeRow(idx)"
          >
            <Trash2 :size="14" aria-hidden="true" />
          </button>
        </div>
      </div>

      <div class="bb-actions">
        <button type="button" class="bb-btn-outline" :disabled="rows.length >= 24" data-testid="bb-add-row-btn" @click="addRow">
          <Plus :size="14" aria-hidden="true" />
          <span>新增用例行</span>
        </button>
        <button
          type="button"
          class="bb-btn-primary"
          :disabled="validRowCount === 0 || submitting"
          data-testid="bb-submit-btn"
          @click="submitLab"
        >
          <Send :size="14" aria-hidden="true" />
          <span>{{ submitting ? '评测中…' : `核验覆盖率（${validRowCount} 条）` }}</span>
        </button>
      </div>

      <div v-if="result" class="bb-report" data-testid="bb-evaluation-report">
        <div class="bb-report-head">
          <span class="bb-score-pill" :class="result.evaluation.passed ? 'ok' : 'warn'">
            <CheckCircle2 v-if="result.evaluation.passed" :size="14" aria-hidden="true" />
            <span>{{ result.evaluation.score }} 分 · {{ result.evaluation.passed ? '覆盖达标' : '待补缺口' }}</span>
          </span>
          <span class="bb-stat-text">
            有效类 {{ Math.round(result.evaluation.validEpCoverage * 100) }}% ·
            无效类 {{ Math.round(result.evaluation.invalidEpCoverage * 100) }}% ·
            边界值 {{ Math.round(result.evaluation.bvaCoverage * 100) }}% ·
            冗余 {{ result.evaluation.redundantCaseCount }} 条
          </span>
        </div>

        <div class="bb-bars">
          <div class="bb-bar-row">
            <span>上点 (ON)</span>
            <div class="bb-bar-track"><i :style="{ width: Math.round(result.evaluation.onPointCoverage * 100) + '%' }"></i></div>
            <strong>{{ Math.round(result.evaluation.onPointCoverage * 100) }}%</strong>
          </div>
          <div class="bb-bar-row">
            <span>离点 (OFF)</span>
            <div class="bb-bar-track"><i :style="{ width: Math.round(result.evaluation.offPointCoverage * 100) + '%' }"></i></div>
            <strong>{{ Math.round(result.evaluation.offPointCoverage * 100) }}%</strong>
          </div>
          <div class="bb-bar-row">
            <span>内点 (IN)</span>
            <div class="bb-bar-track"><i :style="{ width: Math.round(result.evaluation.inPointCoverage * 100) + '%' }"></i></div>
            <strong>{{ Math.round(result.evaluation.inPointCoverage * 100) }}%</strong>
          </div>
        </div>

        <p class="bb-summary">{{ result.evaluation.summaryFeedback }}</p>

        <div class="bb-matrix">
          <span
            v-for="it in result.evaluation.items"
            :key="it.id"
            class="bb-item-pill"
            :class="it.covered ? 'is-hit' : 'is-miss'"
          >
            {{ categoryLabel(it.category) }} · {{ it.label }}
          </span>
        </div>

        <ul v-if="result.evaluation.missedHints.length" class="bb-hints">
          <li v-for="(h, i) in result.evaluation.missedHints" :key="i">{{ h }}</li>
        </ul>

        <div v-if="result.groundedEvidence.length" class="bb-evidence">
          <strong>关联图谱依据：</strong>
          <span v-for="(ev, i) in result.groundedEvidence" :key="i" class="bb-ev-pill">{{ ev }}</span>
        </div>
        <p class="bb-coaching">{{ result.coachingNote }}</p>
      </div>
      </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.bb-lab-panel {
  display: grid;
  gap: 14px;
  font-variant-numeric: tabular-nums;
}
.bb-head {
  display: grid;
  gap: 10px;
}
.bb-title-wrap {
  display: grid;
  gap: 4px;
}
.bb-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text);
}
.bb-title-row h3 {
  margin: 0;
  font-size: var(--fs-title-sm);
}
.bb-sub {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.bb-case-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.bb-chip {
  min-height: 30px;
  padding: 4px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.bb-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}
.bb-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.bb-case-stage {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.bb-spec-card {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.bb-spec-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.bb-badge {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-default);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.bb-spec-text {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}
.bb-spec-hint {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.bb-link-btn {
  border: 0;
  background: transparent;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  padding: 0;
}
.bb-rows-wrap {
  display: grid;
  gap: 8px;
}
.bb-row {
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) minmax(0, 1fr) 32px;
  align-items: center;
  gap: 8px;
}
.bb-row-idx {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.bb-input {
  min-width: 0;
  min-height: 36px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
}
.bb-icon-btn {
  display: grid;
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
.bb-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.bb-btn-primary,
.bb-btn-outline {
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
.bb-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}
.bb-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
}
.bb-btn-primary:disabled,
.bb-btn-outline:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.bb-report {
  display: grid;
  gap: 10px;
  padding: 14px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-focus);
  background: var(--surface-soft);
}
.bb-report-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.bb-score-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 700;
}
.bb-score-pill.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.bb-score-pill.warn {
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.bb-stat-text {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.bb-bars {
  display: grid;
  gap: 6px;
}
.bb-bar-row {
  display: grid;
  grid-template-columns: 78px minmax(0, 1fr) 44px;
  align-items: center;
  gap: 10px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.bb-bar-track {
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  overflow: hidden;
}
.bb-bar-track i {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
}
.bb-summary,
.bb-coaching {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.55;
}
.bb-coaching {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.bb-matrix {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.bb-item-pill {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
}
.bb-item-pill.is-hit {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.bb-item-pill.is-miss {
  background: var(--danger-soft);
  color: var(--danger);
}
.bb-hints {
  margin: 0;
  padding-left: 18px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  display: grid;
  gap: 4px;
}
.bb-evidence {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.bb-ev-pill {
  padding: 2px 6px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
}
@media (max-width: 900px) {
  .bb-row {
    grid-template-columns: 28px minmax(0, 1fr) 32px;
  }
  .bb-row .bb-input:nth-of-type(2) {
    grid-column: 2 / 3;
  }
}
</style>
