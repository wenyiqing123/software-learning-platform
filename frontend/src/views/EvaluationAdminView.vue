<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Download, RefreshCw } from '@lucide/vue'
import { apiError, learningApi, type EvaluationSummary } from '../api/client'
import SectionHeading from '../components/SectionHeading.vue'
import FeedbackState from '../components/FeedbackState.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import { useObservableProgress } from '../composables/useObservableProgress'

defineProps<{ embedded?: boolean }>()

const rows = ref<EvaluationSummary[]>([])
const condition = ref('')
const knownConditions = ref<string[]>([
  'METHODS',
  'QWEN_MATRIX',
  'LEARNING_TASK',
  'AMS_ADAPTIVE',
  'PMS_PLANNED',
  'HYBRID_AMS_PMS',
  'PAIRS_SRL_GUIDED',
])
const loading = ref(true)
const exporting = ref(false)
const exportProgress = useObservableProgress({ mode: 'determinate', delayMs: 150, completeHoldMs: 420 })
const error = ref('')

const CONDITION_LABELS: Record<string, string> = {
  METHODS: '问答方法对照',
  QWEN_MATRIX: 'Qwen 基座与 LoRA 对照',
  LEARNING_TASK: '课程学习任务',
  AMS_ADAPTIVE: '自适应元认知脚手架（AMS）',
  PMS_PLANNED: '任务后规划反思脚手架（PMS）',
  HYBRID_AMS_PMS: 'AMS + PMS 混合脚手架',
  PAIRS_SRL_GUIDED: '自主性分层与学习闭环（PAIRS-SRL）',
}

function conditionLabel(key: string) {
  return CONDITION_LABELS[key] || key
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await learningApi.evaluationSummary(condition.value || undefined)
    const merged = new Set(knownConditions.value)
    for (const row of rows.value) {
      if (row.conditionKey) merged.add(row.conditionKey)
    }
    knownConditions.value = [...merged]
  } catch (cause) {
    error.value = apiError(cause, '评估汇总暂时无法读取')
  } finally {
    loading.value = false
  }
}

async function download() {
  if (exporting.value) return
  exporting.value = true
  error.value = ''
  exportProgress.start({ mode: 'determinate', delayMs: 150, label: '正在导出匿名学习评估 CSV…' })
  try {
    const blob = await learningApi.exportEvaluationSummary(condition.value || undefined, (ev) => {
      exportProgress.setBytesProgress(ev.loaded, ev.total, '正在导出匿名学习评估 CSV…')
    })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = 'learning-evaluation-anonymized.csv'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
    exportProgress.complete({ label: '匿名学习评估 CSV 导出完成' })
  } catch (cause) {
    const msg = apiError(cause, '去标识化导出失败')
    error.value = msg
    exportProgress.fail('去标识化导出失败', msg)
  } finally {
    exporting.value = false
  }
}

onMounted(() => void load())
</script>

<template>
  <div class="page-stack evaluation-admin-page">
    <SectionHeading :embedded="embedded" title="去标识化学习评估汇总" description="按条件展示描述性统计；导出仅包含匿名编号及评估记录。">
      <div class="row-actions">
        <button class="button button-outline" :disabled="loading" @click="load"><RefreshCw :size="15" />刷新</button>
        <button class="button button-dark" :disabled="loading || exporting" @click="download"><Download :size="15" />{{ exporting ? '导出中…' : '导出匿名 CSV' }}</button>
      </div>
    </SectionHeading>
    <RealProgressBar
      :visible="exportProgress.visible.value"
      :mode="exportProgress.mode.value"
      :status="exportProgress.status.value"
      :value="exportProgress.displayProgress.value"
      :label="exportProgress.label.value"
      :detail="exportProgress.detail.value"
      size="compact"
    />
    <div v-if="error" class="inline-notice error-notice" role="alert">{{ error }}</div>
    <section class="workspace-toolbar evaluation-admin-filter" aria-label="评估筛选">
      <label>条件筛选
        <select v-model="condition" @change="load">
          <option value="">全部条件</option>
          <option v-for="item in knownConditions" :key="item" :value="item">{{ conditionLabel(item) }}</option>
        </select>
      </label>
      <span>成绩、心理努力与用时分开呈现。</span>
    </section>
    <FeedbackState
      v-if="loading"
      loading
      :delay-ms="150"
      skeleton="list"
      :skeleton-rows="4"
      min-height="240px"
      loading-title="正在读取汇总"
    />
    <div v-else-if="rows.length" class="evaluation-table" role="region" aria-label="按条件统计" tabindex="0">
      <table>
        <caption>去标识化学习评估分组描述性统计（均值/中位数，SD 标准差，IQR 四分位距）</caption>
        <thead>
          <tr>
            <th scope="col">实验条件</th>
            <th scope="col">样本量</th>
            <th scope="col">前测 (0–100)</th>
            <th scope="col">后测 (0–100)</th>
            <th scope="col">前后测增益</th>
            <th scope="col">延后测验 (0–100)</th>
            <th scope="col">Paas 心理努力 (1–9)</th>
            <th scope="col">ICL 均值 (1–7)</th>
            <th scope="col">ECL 均值 (1–7)</th>
            <th scope="col">GCL 均值 (1–7)</th>
            <th scope="col">用时 (秒)</th>
            <th scope="col">反馈数</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.conditionKey">
            <th scope="row">{{ row.conditionKey }}</th>
            <td>{{ row.sampleCount }}</td>
            <td>{{ row.meanPreScore ?? '—' }} / {{ row.medianPreScore ?? '—' }}<small>SD {{ row.stddevPreScore ?? '—' }} · IQR {{ row.iqrPreScore ?? '—' }}</small></td>
            <td>{{ row.meanPostScore ?? '—' }} / {{ row.medianPostScore ?? '—' }}<small>SD {{ row.stddevPostScore ?? '—' }} · IQR {{ row.iqrPostScore ?? '—' }}</small></td>
            <td>{{ row.meanGain != null ? (row.meanGain > 0 ? '+' : '') + row.meanGain : '—' }}</td>
            <td>{{ row.meanDelayedScore ?? '—' }} / {{ row.medianDelayedScore ?? '—' }}<small>SD {{ row.stddevDelayedScore ?? '—' }} · IQR {{ row.iqrDelayedScore ?? '—' }}</small></td>
            <td>{{ row.meanEffort ?? '—' }} / {{ row.medianEffort ?? '—' }}<small>SD {{ row.stddevEffort ?? '—' }} · IQR {{ row.iqrEffort ?? '—' }}</small></td>
            <td>{{ row.meanIcl ?? '—' }}</td>
            <td>{{ row.meanEcl ?? '—' }}</td>
            <td>{{ row.meanGcl ?? '—' }}</td>
            <td>{{ row.meanElapsedSeconds ?? '—' }} / {{ row.medianElapsedSeconds ?? '—' }} 秒<small>SD {{ row.stddevElapsedSeconds ?? '—' }} · IQR {{ row.iqrElapsedSeconds ?? '—' }}</small></td>
            <td>{{ row.feedbackCount }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <FeedbackState v-else-if="!error" empty empty-title="暂无已完成评估" empty-text="完成评估会进入匿名聚合汇总。" />
    <p class="evaluation-admin-note">单元格依次列出均值与中位数；SD 为标准差，IQR 为四分位距。统计为描述性结果，不作因果结论。</p>
  </div>
</template>

<style scoped>
.evaluation-admin-page {
  min-width: 0;
  font-variant-numeric: tabular-nums;
}

.evaluation-admin-filter > span,
.evaluation-admin-note {
  color: var(--text-muted);
  font-size: 13px;
}

.evaluation-admin-note {
  margin: 0;
  overflow-wrap: anywhere;
}

.evaluation-table {
  min-width: 0;
  overflow-x: auto;
  border-radius: var(--radius-md);
  font-variant-numeric: tabular-nums;
  background: var(--surface);
  border: 1px solid var(--border-default);
}

.evaluation-table table {
  width: 100%;
  min-width: 680px;
  border-collapse: collapse;
  text-align: right;
}

.evaluation-table caption {
  text-align: left;
  padding: 12px 16px;
  color: var(--text-muted);
  font-size: 12px;
  font-weight: 500;
  border-bottom: 1px solid var(--border-soft);
  background: var(--surface-soft);
}

.evaluation-table :is(th, td) {
  padding: 10px 8px;
  border-bottom: 1px solid var(--border-soft);
}

.evaluation-table thead th {
  color: var(--text-muted);
  font-size: 12px;
  font-weight: 600;
  background: var(--surface);
  white-space: normal;
  line-height: 1.35;
}

.evaluation-table thead th:first-child,
.evaluation-table tbody th {
  text-align: left;
}

.evaluation-table thead th:not(:first-child) {
  text-align: right;
}

.evaluation-table tbody th {
  font-weight: 600;
  color: var(--text);
  background: transparent;
  overflow-wrap: anywhere;
}

.evaluation-table tbody tr:last-child :is(th, td) {
  border-bottom: 0;
}

.evaluation-table small {
  display: block;
  margin-top: 3px;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.45;
}

@media (max-width: 620px) {
  .evaluation-table caption {
    padding: 12px var(--card-padding);
  }
}
</style>
