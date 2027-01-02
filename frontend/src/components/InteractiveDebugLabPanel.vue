<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Bug, CheckCircle2, CircleAlert, Play, RotateCcw } from '@lucide/vue'
import {
  inspectDebugLabBreakpoints,
  listDebugLabCases,
  verifyDebugLab,
  type DebugLabCaseSummary,
  type DebugLabInspectResponse,
  type DebugLabVerifyResponse,
} from '../api/tutor'
import { apiError } from '../api/http'
import ContentSwapStage from './ContentSwapStage.vue'

const cases = ref<DebugLabCaseSummary[]>([])
const selectedCaseId = ref('')
const loading = ref(true)
const error = ref('')
const breakpoints = ref<number[]>([])
const inspectResult = ref<DebugLabInspectResponse | null>(null)
const inspecting = ref(false)
const suspectedLine = ref<number | null>(null)
const selectedFixId = ref('')
const verifyResult = ref<DebugLabVerifyResponse | null>(null)
const verifying = ref(false)

const currentCase = computed(() => cases.value.find((item) => item.caseId === selectedCaseId.value) ?? cases.value[0] ?? null)
const caseIds = computed(() => cases.value.map((item) => item.caseId))

function selectCase(caseId: string) {
  selectedCaseId.value = caseId
  breakpoints.value = []
  inspectResult.value = null
  suspectedLine.value = null
  selectedFixId.value = ''
  verifyResult.value = null
  error.value = ''
}

function toggleBreakpoint(lineNum: number) {
  const exists = breakpoints.value.includes(lineNum)
  if (exists) {
    breakpoints.value = breakpoints.value.filter((l) => l !== lineNum)
  } else if (breakpoints.value.length < 4) {
    breakpoints.value = [...breakpoints.value, lineNum].sort((a, b) => a - b)
  }
  suspectedLine.value = lineNum
}

async function runInspect() {
  if (!currentCase.value || !breakpoints.value.length || inspecting.value) return
  inspecting.value = true
  error.value = ''
  try {
    inspectResult.value = await inspectDebugLabBreakpoints({
      caseId: currentCase.value.caseId,
      lines: breakpoints.value,
    })
  } catch (cause) {
    error.value = apiError(cause, '断点观测暂时不可用，请稍后重试。')
  } finally {
    inspecting.value = false
  }
}

async function submitVerify() {
  if (!currentCase.value || !suspectedLine.value || !selectedFixId.value || verifying.value) return
  verifying.value = true
  error.value = ''
  try {
    verifyResult.value = await verifyDebugLab({
      caseId: currentCase.value.caseId,
      suspectedLine: suspectedLine.value,
      fixOptionId: selectedFixId.value,
      inspectedLines: breakpoints.value,
    })
  } catch (cause) {
    error.value = apiError(cause, '调试提交核验失败，请稍后重试。')
  } finally {
    verifying.value = false
  }
}

async function loadCases() {
  loading.value = true
  error.value = ''
  try {
    cases.value = await listDebugLabCases()
    if (cases.value.length && !selectedCaseId.value) {
      selectedCaseId.value = cases.value[0]!.caseId
    }
  } catch (cause) {
    error.value = apiError(cause, '调试病例加载失败，请稍后重试。')
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadCases()
})
</script>

<template>
  <section class="debug-lab-panel" data-testid="interactive-debug-lab-panel" aria-label="白盒交互式断点调试工坊">
    <div v-if="error" class="debug-lab-alert is-error" role="alert">
      <CircleAlert :size="15" aria-hidden="true" />
      <span>{{ error }}</span>
    </div>

    <div v-if="loading" class="debug-lab-loading" role="status">正在加载白盒调试病例…</div>

    <template v-else-if="currentCase">
      <div class="debug-lab-case-bar" role="group" aria-label="选择调试病例">
        <button
          v-for="item in cases"
          :key="item.caseId"
          type="button"
          class="debug-case-chip"
          :class="{ active: currentCase.caseId === item.caseId }"
          :data-testid="`debug-case-${item.caseId}`"
          @click="selectCase(item.caseId)"
        >
          <Bug :size="13" aria-hidden="true" />
          <span>{{ item.caseId }}</span>
        </button>
      </div>

      <ContentSwapStage
        :swap-key="selectedCaseId"
        :order="caseIds"
      >
        <article class="debug-lab-card">
        <header class="debug-lab-head">
          <div>
            <h3>{{ currentCase.title }}</h3>
            <p class="debug-lab-symptom">现象：{{ currentCase.symptom }}</p>
            <p class="debug-lab-input">复现输入：<code>{{ currentCase.sampleInput }}</code></p>
          </div>
          <span class="debug-lab-category">{{ currentCase.category }}</span>
        </header>

        <div class="debug-lab-code" role="group" aria-label="点击行号设置断点并选择可疑故障行">
          <button
            v-for="(line, idx) in currentCase.codeLines"
            :key="`${currentCase.caseId}-L${idx + 1}`"
            type="button"
            class="debug-code-line"
            :class="{
              'is-breakpoint': breakpoints.includes(idx + 1),
              'is-suspected': suspectedLine === idx + 1,
            }"
            :data-testid="`debug-line-${idx + 1}`"
            @click="toggleBreakpoint(idx + 1)"
          >
            <span class="debug-line-dot" aria-hidden="true"></span>
            <span class="debug-line-no">{{ idx + 1 }}</span>
            <code class="debug-line-text">{{ line }}</code>
          </button>
        </div>

        <div class="debug-lab-actions">
          <span class="debug-lab-hint">
            已设断点 {{ breakpoints.length }}/4 行；当前定位行：{{ suspectedLine ? `第 ${suspectedLine} 行` : '未选择' }}
          </span>
          <div class="debug-lab-btn-group">
            <button
              type="button"
              class="button button-outline button-small"
              :disabled="!breakpoints.length || inspecting"
              data-testid="debug-inspect-btn"
              @click="runInspect"
            >
              <Play :size="13" aria-hidden="true" />
              <span>{{ inspecting ? '观测中…' : '观测断点快照' }}</span>
            </button>
            <button
              type="button"
              class="button button-outline button-small"
              @click="selectCase(currentCase.caseId)"
            >
              <RotateCcw :size="13" aria-hidden="true" />
              <span>重置</span>
            </button>
          </div>
        </div>

        <div v-if="inspectResult" class="debug-lab-observations" data-testid="debug-observations">
          <strong>{{ inspectResult.guidance }}</strong>
          <ul>
            <li v-for="obs in inspectResult.observations" :key="obs.line" :class="{ 'is-key': obs.keyWindow }">
              <span class="debug-obs-line">L{{ obs.line }}</span>
              <div class="debug-obs-copy">
                <code>{{ obs.variables }}</code>
                <small>{{ obs.hint }}</small>
              </div>
            </li>
          </ul>
        </div>

        <div class="debug-lab-options" role="radiogroup" aria-label="选择最小修复方案">
          <strong class="debug-options-title">选择最小修复方案：</strong>
          <label
            v-for="opt in currentCase.fixOptions"
            :key="opt.optionId"
            class="debug-option-row"
            :class="{ selected: selectedFixId === opt.optionId }"
          >
            <input
              v-model="selectedFixId"
              type="radio"
              :name="`debug-fix-${currentCase.caseId}`"
              :value="opt.optionId"
              :data-testid="`debug-fix-${opt.optionId}`"
            />
            <span>{{ opt.label }}</span>
          </label>
        </div>

        <div class="debug-lab-submit-row">
          <button
            type="button"
            class="button button-dark button-small"
            :disabled="!suspectedLine || !selectedFixId || verifying"
            data-testid="debug-verify-btn"
            @click="submitVerify"
          >
            <CheckCircle2 :size="14" aria-hidden="true" />
            <span>{{ verifying ? '核验中…' : '提交定位与修复' }}</span>
          </button>
        </div>

        <div
          v-if="verifyResult"
          class="debug-lab-result"
          :class="verifyResult.passed ? 'is-pass' : 'is-fail'"
          role="status"
          data-testid="debug-verify-result"
        >
          <strong>{{ verifyResult.passed ? '排障通过' : '仍需排查' }} · {{ verifyResult.score }} 分</strong>
          <p>{{ verifyResult.feedback }}</p>
        </div>
        </article>
      </ContentSwapStage>
    </template>
  </section>
</template>

<style scoped>
.debug-lab-panel {
  display: grid;
  gap: 12px;
  min-width: 0;
}
.debug-lab-alert {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
}
.debug-lab-alert.is-error {
  color: var(--danger);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
}
.debug-lab-loading {
  color: var(--text-muted);
  font-size: var(--fs-small);
  padding: 12px 0;
}
.debug-lab-case-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.debug-case-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.debug-case-chip.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}
.debug-lab-card {
  display: grid;
  gap: 12px;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}
.debug-lab-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.debug-lab-head h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
}
.debug-lab-symptom,
.debug-lab-input {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}
.debug-lab-category {
  flex: none;
  padding: 3px 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.debug-lab-code {
  display: grid;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  overflow-x: auto;
}
.debug-code-line {
  display: grid;
  grid-template-columns: 12px 26px minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 5px 10px;
  border: 0;
  border-bottom: 1px solid var(--border-soft);
  background: transparent;
  color: var(--text);
  text-align: left;
  cursor: pointer;
}
.debug-code-line:last-child {
  border-bottom: 0;
}
.debug-code-line:hover {
  background: var(--surface-soft);
}
.debug-code-line.is-breakpoint {
  background: var(--warning-soft);
}
.debug-code-line.is-suspected {
  box-shadow: inset 3px 0 0 var(--accent);
}
.debug-line-dot {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: transparent;
}
.debug-code-line.is-breakpoint .debug-line-dot {
  background: var(--danger);
}
.debug-line-no {
  color: var(--text-subtle);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.debug-line-text {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  white-space: pre;
}
.debug-lab-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.debug-lab-hint {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.debug-lab-btn-group {
  display: inline-flex;
  gap: 8px;
}
.debug-lab-observations {
  display: grid;
  gap: 8px;
  padding: 12px;
  border-radius: var(--radius-sm);
  background: var(--surface);
  border: 1px solid var(--border-default);
  font-size: var(--fs-caption);
}
.debug-lab-observations ul {
  display: grid;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.debug-lab-observations li {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 6px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
}
.debug-lab-observations li.is-key {
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.debug-obs-line {
  flex: none;
  font-family: var(--font-mono);
  font-weight: 700;
}
.debug-obs-copy {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.debug-obs-copy small {
  color: var(--text-muted);
}
.debug-lab-options {
  display: grid;
  gap: 6px;
}
.debug-options-title {
  color: var(--text);
  font-size: var(--fs-caption);
}
.debug-option-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.debug-option-row.selected {
  border-color: var(--border-focus);
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.debug-lab-submit-row {
  display: flex;
  justify-content: flex-end;
}
.debug-lab-result {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  line-height: 1.5;
}
.debug-lab-result p {
  margin: 4px 0 0;
}
.debug-lab-result.is-pass {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
}
.debug-lab-result.is-fail {
  color: var(--warning-strong);
  background: var(--warning-soft);
  border: 1px solid var(--border-default);
}
</style>
