<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type * as echarts from 'echarts'
import { Download, RefreshCw } from '@lucide/vue'
import {
  apiError,
  learningApi,
  type AgentObservabilityOverview,
  type EvaluationCalibrationQuadrantItem,
  type EvaluationComparisonReport,
  type EvaluationLoadCalibrationReport,
  type EvaluationSummary,
} from '../api/client'
import { buildResearchEvidencePackJson, buildResearchEvidencePackMarkdown } from '../domain/researchEvidencePack'
import { triggerTextDownload } from '../domain/studyStreak'
import { exportChartAsPng, safeDisposeChart, syncChartInstance } from '../domain/chartExport'
import { buildPaasEfficiencyScatterOption, extractPaasQuadrantPoints } from '../domain/paasEfficiencyChart'
import { useTheme } from '../composables/useTheme'
import SectionHeading from '../components/SectionHeading.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import FeedbackState from '../components/FeedbackState.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import { useObservableProgress } from '../composables/useObservableProgress'

defineProps<{ embedded?: boolean }>()

const rows = ref<EvaluationSummary[]>([])
const condition = ref('')
const appliedCondition = ref('')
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
const exportingPack = ref(false)
const packWarning = ref('')
const exportProgress = useObservableProgress({ mode: 'determinate', delayMs: 150, completeHoldMs: 420 })
const error = ref('')
let loadSeq = 0
const compareConditionA = ref('')
const compareConditionB = ref('')
const compareLoading = ref(false)
const compareError = ref('')
const compareReport = ref<EvaluationComparisonReport | null>(null)
const compareTableSwapKey = computed(() => (
  compareReport.value
    ? `${compareReport.value.conditionA}-${compareReport.value.conditionB}`
    : `${compareConditionA.value}-${compareConditionB.value}`
))
const calibrationReport = ref<EvaluationLoadCalibrationReport | null>(null)
const { isDark } = useTheme()
const paasChartHost = ref<HTMLElement | null>(null)
let paasChartInstance: echarts.ECharts | null = null
let paasResizeObserver: ResizeObserver | null = null

const compareOptions = computed(() => {
  const merged = new Set(knownConditions.value)
  for (const row of rows.value) {
    if (row.conditionKey) merged.add(row.conditionKey)
  }
  return [...merged]
})

function formatNum(value?: number | null, digits = 2): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  return value.toFixed(digits)
}

function formatRatioPct(value?: number | null): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  return `${(value * 100).toFixed(1)}%`
}

function formatPValue(value?: number | null): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  if (value < 0.001) return '< 0.001'
  return value.toFixed(4)
}

function orderBalanceLabel(status?: string | null): string {
  switch ((status || '').toUpperCase()) {
    case 'BALANCED':
      return '顺序平衡'
    case 'IMBALANCED':
      return '顺序失衡'
    default:
      return '未分配顺序'
  }
}

function orderBalanceClass(status?: string | null): string {
  switch ((status || '').toUpperCase()) {
    case 'BALANCED':
      return 'is-balanced'
    case 'IMBALANCED':
      return 'is-imbalanced'
    default:
      return 'is-unassigned'
  }
}

function cliffsMagnitudeLabel(mag?: string | null): string {
  switch ((mag || '').toUpperCase()) {
    case 'NEGLIGIBLE':
      return '可忽略'
    case 'SMALL':
      return '小'
    case 'MEDIUM':
      return '中'
    case 'LARGE':
      return '大'
    default:
      return ''
  }
}

const DEFAULT_CALIBRATION_QUADRANTS: Array<{ code: string; label: string }> = [
  { code: 'OPTIMAL_GERMANE_SYNERGY', label: '高效关联投入' },
  { code: 'PRODUCTIVE_INTRINSIC_CHALLENGE', label: '高挑战有效攻坚' },
  { code: 'ILLUSION_OF_COMPETENCE', label: '低负荷低增益预警' },
  { code: 'EXTRANEOUS_FRICTION_OVERLOAD', label: '外在负荷摩擦预警' },
]

const normalizedCalibrationQuadrants = computed(() => {
  const report = calibrationReport.value
  if (!report) return []
  const rawList = Array.isArray(report.quadrants) ? report.quadrants : []
  const totalCalibrated = Number(report.calibratedThreeDimSessions ?? 0)
  return DEFAULT_CALIBRATION_QUADRANTS.map((preset) => {
    const matched = rawList.find((q: EvaluationCalibrationQuadrantItem) => {
      const code = (q.quadrantCode || q.code || '').toUpperCase()
      const label = (q.quadrantLabel || q.label || '').trim()
      return code === preset.code || label === preset.label
    })
    const count = Number(matched?.count ?? matched?.sampleCount ?? 0)
    let sharePct = matched?.sharePercent ?? matched?.percentage
    if (typeof sharePct !== 'number' && typeof matched?.ratio === 'number') {
      sharePct = matched.ratio <= 1 ? matched.ratio * 100 : matched.ratio
    }
    if (typeof sharePct !== 'number') {
      sharePct = totalCalibrated > 0 ? (count / totalCalibrated) * 100 : 0
    }
    const isAlert = preset.code === 'ILLUSION_OF_COMPETENCE' || preset.code === 'EXTRANEOUS_FRICTION_OVERLOAD'
    return {
      code: preset.code,
      label: matched?.quadrantLabel || matched?.label || preset.label,
      count,
      sharePercentText: `${Number(sharePct).toFixed(1)}%`,
      description: matched?.description || '',
      isAlert,
    }
  })
})

function formatSpearmanChip(val?: number | null): string {
  if (typeof val !== 'number' || !Number.isFinite(val)) return '样本不足'
  return val.toFixed(3)
}

async function runCompare() {
  if (!compareConditionA.value || !compareConditionB.value) return
  if (compareConditionA.value === compareConditionB.value) {
    compareError.value = '请选择两个不同的实验条件进行对比检验。'
    return
  }
  if (typeof learningApi.compareEvaluations !== 'function') return
  compareLoading.value = true
  compareError.value = ''
  try {
    compareReport.value = await learningApi.compareEvaluations(compareConditionA.value, compareConditionB.value)
  } catch (cause) {
    compareReport.value = null
    compareError.value = apiError(cause, '双条件非参数统计检验暂时不可用')
  } finally {
    compareLoading.value = false
  }
}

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
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  packWarning.value = ''
  try {
    const filterKey = condition.value || undefined
    const calibrationPromise = typeof learningApi.evaluationLoadCalibration === 'function'
      ? Promise.resolve()
        .then(() => learningApi.evaluationLoadCalibration(filterKey))
        .then(res => res ?? null)
        .catch(() => null)
      : Promise.resolve(null)
    const [nextRows, nextCalibration] = await Promise.all([
      learningApi.evaluationSummary(filterKey),
      calibrationPromise,
    ])
    if (seq !== loadSeq) return
    appliedCondition.value = condition.value
    rows.value = nextRows
    calibrationReport.value = nextCalibration
    const merged = new Set(knownConditions.value)
    for (const row of rows.value) {
      if (row.conditionKey) merged.add(row.conditionKey)
    }
    knownConditions.value = [...merged]
    const distinctKeys = rows.value.map(r => r.conditionKey).filter(Boolean)
    if (!compareConditionA.value && distinctKeys.length >= 1) {
      compareConditionA.value = distinctKeys[0]
    }
    if (!compareConditionB.value) {
      const second = distinctKeys.find(k => k !== compareConditionA.value)
      if (second) compareConditionB.value = second
    }
    if (distinctKeys.length < 2) {
      compareReport.value = null
      compareError.value = ''
    } else if (
      compareConditionA.value
      && compareConditionB.value
      && compareConditionA.value !== compareConditionB.value
      && typeof learningApi.compareEvaluations === 'function'
    ) {
      await runCompare()
    }
  } catch (cause) {
    if (seq !== loadSeq) return
    error.value = apiError(cause, '评估汇总暂时无法读取')
  } finally {
    if (seq === loadSeq) {
      loading.value = false
    }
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

async function exportResearchPack(format: 'md' | 'json') {
  if (exportingPack.value) return
  exportingPack.value = true
  packWarning.value = ''
  try {
    let observability: AgentObservabilityOverview | null = null
    if (typeof learningApi.fetchAgentObservabilityOverview === 'function') {
      try {
        observability = await learningApi.fetchAgentObservabilityOverview(50)
      } catch {
        observability = null
        packWarning.value = '提示：智能体运行观测数据暂不可用，本次实证包仅包含评估汇总与统计检验结果。'
      }
    }
    const payload = {
      evaluations: rows.value,
      compareReport: compareReport.value,
      observability,
      exportedAt: new Date(),
    }
    const stamp = new Date().toISOString().slice(0, 10)
    if (format === 'json') {
      triggerTextDownload(`research-evidence-pack-${stamp}.json`, buildResearchEvidencePackJson(payload), 'application/json;charset=utf-8')
    } else {
      triggerTextDownload(`research-evidence-pack-${stamp}.md`, buildResearchEvidencePackMarkdown(payload), 'text/markdown;charset=utf-8')
    }
  } finally {
    exportingPack.value = false
  }
}

const paasQuadrantPoints = computed(() => extractPaasQuadrantPoints(rows.value, conditionLabel))
const paasChartOption = computed(() => buildPaasEfficiencyScatterOption(rows.value, conditionLabel, isDark.value))

function renderPaasScatterChart() {
  if (!paasChartOption.value || !paasChartHost.value) {
    paasChartInstance = syncChartInstance(paasChartInstance, null, null)
    return
  }
  paasChartInstance = syncChartInstance(paasChartInstance, paasChartHost.value, paasChartOption.value)
}

function exportPaasScatterPng() {
  exportChartAsPng(paasChartInstance, 'slp-paas-efficiency-quadrant', isDark.value)
}

watch(
  [paasChartOption, paasChartHost],
  () => {
    void nextTick(() => {
      renderPaasScatterChart()
      if (paasChartHost.value && typeof ResizeObserver !== 'undefined') {
        paasResizeObserver?.disconnect()
        paasResizeObserver = new ResizeObserver(() => {
          try {
            paasChartInstance?.resize()
          } catch {
            // 忽略隐藏容器 resize
          }
        })
        paasResizeObserver.observe(paasChartHost.value)
      }
    })
  },
  { flush: 'post' },
)

onMounted(() => void load())
onBeforeUnmount(() => {
  paasResizeObserver?.disconnect()
  paasResizeObserver = null
  safeDisposeChart(paasChartInstance)
  paasChartInstance = null
})
</script>

<template>
  <div class="page-stack evaluation-admin-page">
    <SectionHeading :embedded="embedded" title="去标识化学习评估汇总" description="按条件汇总描述性统计（导出仅含匿名编号与评估记录）">
      <div class="row-actions">
        <button class="button button-outline" :disabled="loading" @click="load"><RefreshCw :size="15" />刷新</button>
        <button type="button" class="button button-outline" :disabled="loading || exportingPack || !rows.length" data-testid="eval-export-pack-md" @click="exportResearchPack('md')"><Download :size="15" />实证包 MD</button>
        <button type="button" class="button button-outline" :disabled="loading || exportingPack || !rows.length" data-testid="eval-export-pack-json" @click="exportResearchPack('json')"><Download :size="15" />实证包 JSON</button>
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
    <div v-if="packWarning" class="inline-notice" role="status" data-testid="eval-pack-warning">{{ packWarning }}</div>
    <section class="workspace-toolbar evaluation-admin-filter" aria-label="评估筛选">
      <label>条件筛选
        <select v-model="condition" @change="load">
          <option value="">全部条件</option>
          <option v-for="item in knownConditions" :key="item" :value="item">{{ conditionLabel(item) }}</option>
        </select>
      </label>
      <span>成绩、心理努力与用时分开呈现。</span>
    </section>
    <ContentSwapStage :swap-key="appliedCondition" variant="rise">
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
              <th scope="row">{{ conditionLabel(row.conditionKey) }}<small>{{ row.conditionKey }}</small></th>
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
    </ContentSwapStage>
    <p class="evaluation-admin-note">单元格依次列出均值与中位数；SD 为标准差，IQR 为四分位距。统计为描述性结果，不作因果结论。</p>

    <section v-if="rows.length" class="eval-iestat-section" data-testid="eval-iestat-section" aria-label="Paas 相对教学效率与双条件非参数统计检验">
      <div class="eval-iestat-block">
        <header class="eval-iestat-head">
          <h2>Paas 相对教学效率 E、关联负荷比与顺序平衡审计</h2>
          <p>基于当前查询范围合并有效样本池计算 Z 绩效、Z 努力与相对教学效率 E = (Z_P − Z_M) / √2，并核查 A→B 与 B→A 任务顺序平衡度。</p>
        </header>
        <div class="eval-efficiency-grid" data-testid="eval-efficiency-grid">
          <article v-for="row in rows" :key="`eff-${row.conditionKey}`" class="eval-efficiency-card">
            <div class="eval-efficiency-top">
              <div>
                <strong>{{ conditionLabel(row.conditionKey) }}</strong>
                <small class="eval-cond-code">{{ row.conditionKey }}</small>
              </div>
              <span class="eval-order-badge" :class="orderBalanceClass(row.orderBalanceStatus)">
                {{ orderBalanceLabel(row.orderBalanceStatus) }}
              </span>
            </div>
            <dl class="eval-efficiency-metrics">
              <div>
                <dt>Paas 效率 E（均值 / 中位数）</dt>
                <dd>{{ formatNum(row.meanInstructionalEfficiency, 2) }} / {{ formatNum(row.medianInstructionalEfficiency, 2) }}</dd>
              </div>
              <div>
                <dt>Z 绩效 / Z 努力</dt>
                <dd>{{ formatNum(row.meanZPerformance, 2) }} / {{ formatNum(row.meanZEffort, 2) }}</dd>
              </div>
              <div>
                <dt>关联负荷占比 R_GCL</dt>
                <dd>{{ formatRatioPct(row.meanGermaneLoadRatio) }}</dd>
              </div>
              <div>
                <dt>任务顺序（A→B / B→A）</dt>
                <dd>{{ row.orderABCount ?? 0 }} / {{ row.orderBACount ?? 0 }}</dd>
              </div>
            </dl>
          </article>
        </div>
        <div class="eval-paas-scatter-block" data-testid="eval-paas-scatter-panel">
          <div class="eval-paas-scatter-head">
            <div>
              <h3>Paas 相对教学效率二维象限图</h3>
              <p>横轴为标准化心理努力 Z_M，纵轴为标准化绩效 Z_P；对角虚线表示 E = 0 等效率基准，左上方为高效率区。</p>
            </div>
            <button
              v-if="paasChartOption"
              type="button"
              class="button button-outline button-small"
              data-testid="eval-paas-scatter-export"
              @click="exportPaasScatterPng"
            >
              <Download :size="14" aria-hidden="true" />
              <span>导出 PNG</span>
            </button>
          </div>
          <div
            v-if="paasChartOption"
            ref="paasChartHost"
            class="eval-paas-scatter-canvas"
            role="img"
            :aria-label="`Paas 相对教学效率二维象限散点图，含 ${paasQuadrantPoints.length} 个实验条件均值点`"
            data-testid="eval-paas-scatter-canvas"
          ></div>
          <div
            v-else
            class="eval-paas-scatter-empty"
            data-testid="eval-paas-scatter-empty"
          >
            有效标准化坐标点不足 2 组（如样本不足或标准差 SD 为 0），暂不绘制象限散点图。
          </div>
        </div>
      </div>

      <div
        v-if="calibrationReport"
        class="eval-iestat-block eval-calibration-block"
        data-testid="eval-load-calibration-panel"
      >
        <header class="eval-iestat-head">
          <div class="eval-calibration-title-row">
            <h2>无侵入行为效率 × 三维主观认知负荷交叉校准</h2>
            <span class="eval-calibration-meta">
              已完成会话 {{ calibrationReport.totalCompletedSessions }} 例 · 三维负荷有效样本 {{ calibrationReport.calibratedThreeDimSessions }} 例
            </span>
          </div>
          <p>结合客观前后测表现、任务耗时与 ICL / ECL / GCL 三维主观量表进行四象限分布校准与 Spearman 秩相关参照。</p>
        </header>

        <div class="eval-calibration-quadrants">
          <article
            v-for="quad in normalizedCalibrationQuadrants"
            :key="quad.code"
            class="eval-calibration-card"
            :class="{ 'eval-calibration-card-alert': quad.isAlert }"
            :data-testid="`eval-calibration-quadrant-${quad.code}`"
          >
            <div class="eval-calibration-card-top">
              <strong>{{ quad.label }}</strong>
              <span class="eval-calibration-share" :class="quad.isAlert ? 'eval-calibration-share-warn' : 'eval-calibration-share-ok'">
                {{ quad.sharePercentText }}
              </span>
            </div>
            <div class="eval-calibration-count">
              <strong>{{ quad.count }}</strong>
              <span>例有效会话</span>
            </div>
            <p v-if="quad.description" class="eval-calibration-desc">{{ quad.description }}</p>
          </article>
        </div>

        <div class="eval-spearman-strip" aria-label="Spearman 秩相关系数">
          <div class="eval-spearman-chip">
            <span>ECL vs 增益</span>
            <strong :class="{ 'eval-muted-text': calibrationReport.spearmanEclVsGain == null }">
              {{ formatSpearmanChip(calibrationReport.spearmanEclVsGain) }}
            </strong>
          </div>
          <div class="eval-spearman-chip">
            <span>GCL vs 增益</span>
            <strong :class="{ 'eval-muted-text': calibrationReport.spearmanGclVsGain == null }">
              {{ formatSpearmanChip(calibrationReport.spearmanGclVsGain) }}
            </strong>
          </div>
          <div class="eval-spearman-chip">
            <span>任务用时 vs 主观努力</span>
            <strong :class="{ 'eval-muted-text': calibrationReport.spearmanElapsedVsEffort == null }">
              {{ formatSpearmanChip(calibrationReport.spearmanElapsedVsEffort) }}
            </strong>
          </div>
        </div>

        <p class="evaluation-admin-note" data-testid="eval-calibration-boundary-note">
          {{ calibrationReport.academicBoundaryNote || '基于任务耗时、前后测表现与三维主观量表（ICL/ECL/GCL）的无侵入式观察性交叉参考，不构成普遍因果结论。' }}
        </p>
      </div>

      <div class="eval-iestat-block" data-testid="eval-compare-panel">
        <header class="eval-iestat-head">
          <h2>双条件非参数统计检验</h2>
          <p>输出 Mann-Whitney U（含并列秩方差修正与连续性修正）、Cliff's δ、Hedges' g 与同参与者配对 Wilcoxon 检验。</p>
        </header>
        <div class="eval-compare-toolbar">
          <label class="eval-compare-field">
            <span>条件 A</span>
            <select v-model="compareConditionA" data-testid="eval-compare-select-a">
              <option value="">选择条件 A</option>
              <option v-for="item in compareOptions" :key="`a-${item}`" :value="item">{{ conditionLabel(item) }}</option>
            </select>
          </label>
          <label class="eval-compare-field">
            <span>条件 B</span>
            <select v-model="compareConditionB" data-testid="eval-compare-select-b">
              <option value="">选择条件 B</option>
              <option v-for="item in compareOptions" :key="`b-${item}`" :value="item">{{ conditionLabel(item) }}</option>
            </select>
          </label>
          <button
            type="button"
            class="button button-outline"
            data-testid="eval-compare-run"
            :disabled="compareLoading || !compareConditionA || !compareConditionB"
            @click="runCompare"
          >
            {{ compareLoading ? '检验中…' : '执行非参数检验' }}
          </button>
        </div>
        <div v-if="compareError" class="inline-notice error-notice" role="alert">{{ compareError }}</div>
        <template v-else-if="compareReport">
          <div class="eval-compare-summary-strip" data-testid="eval-compare-summary">
            <span><strong>{{ conditionLabel(compareReport.conditionA) }}</strong> (n={{ compareReport.sampleCountA }})</span>
            <span>vs</span>
            <span><strong>{{ conditionLabel(compareReport.conditionB) }}</strong> (n={{ compareReport.sampleCountB }})</span>
            <span>配对参与者 {{ compareReport.pairedParticipants }} 人</span>
            <span class="eval-order-badge" :class="orderBalanceClass(compareReport.orderBalance.conditionABalanceStatus)">
              A 顺序 {{ compareReport.orderBalance.conditionAOrderAB }}/{{ compareReport.orderBalance.conditionAOrderBA }} · {{ orderBalanceLabel(compareReport.orderBalance.conditionABalanceStatus) }}
            </span>
            <span class="eval-order-badge" :class="orderBalanceClass(compareReport.orderBalance.conditionBBalanceStatus)">
              B 顺序 {{ compareReport.orderBalance.conditionBOrderAB }}/{{ compareReport.orderBalance.conditionBOrderBA }} · {{ orderBalanceLabel(compareReport.orderBalance.conditionBBalanceStatus) }}
            </span>
          </div>
          <ContentSwapStage :swap-key="compareTableSwapKey" variant="rise">
            <div class="eval-compare-table-wrap" role="region" aria-label="双条件非参数检验结果" tabindex="0">
              <table class="eval-compare-table">
                <thead>
                  <tr>
                    <th scope="col">观测维度</th>
                    <th scope="col">nA / nB</th>
                    <th scope="col">中位数差</th>
                    <th scope="col">Mann-Whitney U / p</th>
                    <th scope="col">Cliff's δ</th>
                    <th scope="col">Hedges' g</th>
                    <th scope="col">配对 Wilcoxon (W / p)</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="m in compareReport.metrics" :key="m.metricKey">
                    <th scope="row">{{ m.metricLabel }}</th>
                    <td>{{ m.nA }} / {{ m.nB }}</td>
                    <td>{{ formatNum(m.medianDiff, 2) }}</td>
                    <td>
                      <span
                        v-if="m.status === 'INSUFFICIENT_SAMPLE'"
                        class="eval-insufficient-badge"
                        data-testid="eval-insufficient-badge"
                      >
                        样本不足 (n &lt; 3)
                      </span>
                      <span v-else>{{ formatNum(m.mannWhitneyU, 2) }} / p={{ formatPValue(m.mannWhitneyPValue) }}</span>
                    </td>
                    <td>
                      <span v-if="m.status === 'INSUFFICIENT_SAMPLE' || m.cliffsDelta == null">—</span>
                      <span v-else>{{ formatNum(m.cliffsDelta, 3) }}<small v-if="cliffsMagnitudeLabel(m.cliffsMagnitude)">{{ cliffsMagnitudeLabel(m.cliffsMagnitude) }}</small></span>
                    </td>
                    <td>{{ m.status === 'INSUFFICIENT_SAMPLE' ? '—' : formatNum(m.hedgesG, 3) }}</td>
                    <td>
                      <span v-if="m.pairedN >= 5 && m.wilcoxonPValue != null">
                        {{ formatNum(m.wilcoxonW, 2) }} / p={{ formatPValue(m.wilcoxonPValue) }}
                      </span>
                      <span v-else class="eval-muted-text">配对样本不足 ({{ m.pairedN }})</span>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </ContentSwapStage>
          <p class="evaluation-admin-note" data-testid="eval-compare-compliance">
            {{ compareReport.complianceNotice || '仅反映当前已采集样本的条件分布与统计检验结果，不构成普遍因果结论。' }}
          </p>
        </template>
      </div>
    </section>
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
  font-size: var(--fs-small);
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
  font-size: var(--fs-caption);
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
  font-size: var(--fs-caption);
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
  font-size: var(--fs-caption);
  line-height: 1.45;
}

@media (max-width: 620px) {
  .evaluation-table caption {
    padding: 12px var(--card-padding);
  }
}

.eval-iestat-section {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.eval-iestat-block {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.eval-iestat-head h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 650;
}

.eval-iestat-head p {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.eval-efficiency-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px;
}

.eval-efficiency-card {
  display: grid;
  gap: 10px;
  min-width: 0;
  padding: 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.eval-efficiency-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.eval-efficiency-top strong {
  display: block;
  color: var(--text);
  font-size: var(--fs-body);
}

.eval-cond-code {
  display: block;
  color: var(--text-subtle);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}

.eval-order-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.eval-order-badge.is-balanced {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.eval-order-badge.is-imbalanced {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.eval-order-badge.is-unassigned {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.eval-efficiency-metrics {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px 10px;
  margin: 0;
}

.eval-efficiency-metrics dt {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.eval-efficiency-metrics dd {
  margin: 2px 0 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 650;
}

.eval-compare-toolbar {
  display: flex;
  align-items: flex-end;
  flex-wrap: wrap;
  gap: 10px;
}

.eval-compare-field {
  display: grid;
  gap: 4px;
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--text-muted);
}

.eval-compare-field select {
  min-height: 36px;
}

.eval-compare-summary-strip {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.eval-compare-summary-strip strong {
  color: var(--text);
}

.eval-compare-table-wrap {
  min-width: 0;
  overflow-x: auto;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.eval-compare-table {
  width: 100%;
  min-width: 660px;
  border-collapse: collapse;
  border-top: 1px solid var(--border-soft);
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.eval-compare-table :is(th, td) {
  padding: 8px 10px;
  border-top: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
}

.eval-compare-table thead th {
  background: var(--surface-soft);
  color: var(--text-muted);
  font-weight: 600;
  white-space: nowrap;
}

.eval-compare-table thead th:first-child,
.eval-compare-table tbody th {
  text-align: left;
}

.eval-compare-table tbody th {
  color: var(--text);
  font-weight: 600;
  background: transparent;
}

.eval-compare-table small {
  margin-left: 4px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.eval-insufficient-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.eval-muted-text {
  color: var(--text-subtle);
}

.eval-paas-scatter-block {
  display: grid;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--border-soft);
}

.eval-paas-scatter-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.eval-paas-scatter-head h3 {
  margin: 0;
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--text);
}

.eval-paas-scatter-head p {
  margin: 4px 0 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.eval-paas-scatter-canvas {
  width: 100%;
  height: 320px;
  min-width: 0;
}

.eval-paas-scatter-empty {
  display: grid;
  place-items: center;
  min-height: 112px;
  padding: 16px;
  border-radius: var(--radius-sm);
  border: 1px dashed var(--border-default);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-small);
  text-align: center;
}

.eval-calibration-block {
  gap: 14px;
}

.eval-calibration-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}

.eval-calibration-meta {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.eval-calibration-quadrants {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.eval-calibration-card {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.eval-calibration-card-alert {
  border-color: color-mix(in srgb, var(--warning) 36%, var(--border-soft));
}

.eval-calibration-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.eval-calibration-card-top strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.eval-calibration-share {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.eval-calibration-share-ok {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.eval-calibration-share-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.eval-calibration-count {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.eval-calibration-count strong {
  color: var(--text);
  font-size: var(--fs-display);
  line-height: 1.3;
}

.eval-calibration-count span,
.eval-calibration-desc {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.eval-spearman-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.eval-spearman-chip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 9px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.eval-spearman-chip strong {
  color: var(--text);
  font-size: var(--fs-small);
}

@media (max-width: 900px) {
  .eval-calibration-quadrants {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .eval-spearman-strip {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .eval-calibration-quadrants {
    grid-template-columns: 1fr;
  }
}
</style>
