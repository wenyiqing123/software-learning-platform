<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { Play, Copy, Check, AlertCircle, RotateCcw } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { SimulacraReport } from '../api/types'

const loading = ref(false)
const error = ref('')
const report = ref<SimulacraReport | null>(null)
const copied = ref(false)
let runSeq = 0

async function loadLatest() {
  if (typeof learningApi.fetchLatestSimulacra !== 'function') return
  const seq = ++runSeq
  try {
    const res = await learningApi.fetchLatestSimulacra()
    if (seq !== runSeq) return
    if (res?.available && res.report) {
      report.value = res.report
    }
  } catch {
    // 无缓存时保持空态
  }
}

async function runSimulacra() {
  if (loading.value || typeof learningApi.runSimulacraSimulation !== 'function') return
  const seq = ++runSeq
  loading.value = true
  error.value = ''
  copied.value = false
  try {
    const res = await learningApi.runSimulacraSimulation()
    if (seq !== runSeq) return
    report.value = res?.report ?? null
  } catch (cause) {
    if (seq !== runSeq) return
    error.value = apiError(cause, '模拟学生多轮策略仿真执行失败。')
  } finally {
    if (seq === runSeq) loading.value = false
  }
}

async function copyLatex() {
  if (!report.value?.latexTable) return
  try {
    await navigator.clipboard.writeText(report.value.latexTable)
    copied.value = true
  } catch {
    error.value = '剪贴板不可用，请手动展开下方源码复制。'
  }
}

function onSessionChanged() {
  runSeq++
  loading.value = false
  error.value = ''
  copied.value = false
  report.value = null
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
  void loadLatest()
})

onBeforeUnmount(() => {
  runSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="obs-simulacra-panel" data-testid="obs-simulacra-panel">
    <div class="sim-head">
      <div class="sim-title-wrap">
        <h3>多画像模拟学生策略压测（Classroom Simulacra）</h3>
        <p class="sim-sub">4 类典型学习者画像 × 3 臂教学策略 × 4 轮确定性状态机仿真（零 Token、可复现）</p>
      </div>
      <div class="sim-actions">
        <button
          type="button"
          class="sim-btn-primary"
          :disabled="loading"
          data-testid="obs-simulacra-run-btn"
          @click="runSimulacra"
        >
          <Play :size="14" aria-hidden="true" />
          <span>{{ loading ? '仿真运行中…' : '运行 4×3 策略仿真' }}</span>
        </button>
        <button
          v-if="report?.latexTable"
          type="button"
          class="sim-btn-outline"
          data-testid="obs-simulacra-copy-latex"
          @click="copyLatex"
        >
          <Check v-if="copied" :size="14" aria-hidden="true" />
          <Copy v-else :size="14" aria-hidden="true" />
          <span>{{ copied ? '已复制 LaTeX' : '复制 LaTeX 三线表' }}</span>
        </button>
      </div>
    </div>

    <p v-if="error" class="sim-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <div v-if="!report" class="sim-empty">
      尚未运行仿真。点击右上角按钮即可在毫秒级生成三臂教学策略消融对比矩阵与论文 LaTeX 表格。
    </div>

    <template v-else>
      <div class="sim-table-wrap">
        <table class="sim-table">
          <thead>
            <tr>
              <th>教学策略臂</th>
              <th>终态理解证据 U</th>
              <th>平均增益 ΔU</th>
              <th>平均交互负荷 L</th>
              <th>迷思纠偏率</th>
              <th>过载触发率</th>
              <th>平均收敛轮次</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="arm in report.armSummaries" :key="arm.armKey">
              <td>{{ arm.armLabel }}</td>
              <td class="sim-num">{{ arm.avgFinalUnderstanding.toFixed(3) }}</td>
              <td class="sim-num">+{{ arm.avgDeltaUnderstanding.toFixed(3) }}</td>
              <td class="sim-num">{{ arm.avgInteractionLoad.toFixed(3) }}</td>
              <td class="sim-num">{{ (arm.misconceptionRepairRate * 100).toFixed(1) }}%</td>
              <td class="sim-num">{{ (arm.overloadRate * 100).toFixed(1) }}%</td>
              <td class="sim-num">{{ arm.avgConvergedTurn.toFixed(2) }} 轮</td>
            </tr>
          </tbody>
        </table>
      </div>
      <details class="sim-latex-details">
        <summary>展开查看 LaTeX booktabs 三线表源码（共 {{ report.totalSimulatedTurns }} 模拟轮次）</summary>
        <pre class="sim-latex-code">{{ report.latexTable }}</pre>
      </details>
      <p class="sim-note">{{ report.boundaryNote }}</p>
    </template>
  </section>
</template>

<style scoped>
.obs-simulacra-panel {
  display: grid;
  gap: 12px;
  padding: 18px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  font-variant-numeric: tabular-nums;
}

.sim-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.sim-title-wrap h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-reading);
}

.sim-sub {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.sim-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.sim-btn-primary,
.sim-btn-outline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 0 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.sim-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}

.sim-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
}

.sim-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.sim-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.sim-empty {
  padding: 14px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.sim-table-wrap {
  overflow-x: auto;
}

.sim-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-caption);
}

.sim-table th,
.sim-table td {
  padding: 8px 10px;
  border-bottom: 1px solid var(--border-soft);
  text-align: left;
  color: var(--text);
  white-space: nowrap;
}

.sim-table th {
  background: var(--surface-soft);
  color: var(--text-muted);
  font-weight: 600;
}

.sim-num {
  text-align: right;
}

.sim-latex-details {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.sim-latex-details summary {
  cursor: pointer;
  color: var(--accent);
}

.sim-latex-code {
  margin: 8px 0 0;
  padding: 10px 12px;
  overflow-x: auto;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.sim-note {
  margin: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}
</style>
