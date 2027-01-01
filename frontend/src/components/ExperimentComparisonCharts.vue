<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type * as echarts from 'echarts'
import { Download, TrendingUp } from '@lucide/vue'
import { useTheme } from '../composables/useTheme'
import { useInViewOnce } from '../composables/useInViewOnce'
import { useChartResizeObserver } from '../composables/useChartResizeObserver'
import AnimatedNumber from './AnimatedNumber.vue'
import { exportChartAsPng, safeDisposeChart, syncChartInstance } from '../domain/chartExport'
import {
  buildExperimentBarOption,
  computeBaselineDeltas,
  type ExperimentConditionResult,
  type ExperimentMetricScores,
} from '../domain/experimentComparisonCharts'

const props = withDefaults(
  defineProps<{
    results: ExperimentConditionResult[]
    metrics?: Record<string, ExperimentMetricScores>
    modeNames: Record<string, string>
  }>(),
  {
    metrics: () => ({}),
  }
)

const { isDark } = useTheme()
const sectionRef = ref<HTMLElement | null>(null)
const chartHost = ref<HTMLElement | null>(null)
const { inView } = useInViewOnce(sectionRef, { threshold: 0.2 })
let chartInstance: echarts.ECharts | null = null

const deltaSummary = computed(() => computeBaselineDeltas(props.results, props.metrics, props.modeNames))
const hasMetricValues = computed(() =>
  deltaSummary.value.rows.some(
    (r) =>
      r.rougeL !== undefined
      || r.bleu4 !== undefined
      || r.entityRecall !== undefined
      || r.km !== undefined
      || r.eKm !== undefined
      || r.rKm !== undefined
      || r.entityOrderScore !== undefined
      || r.symbolicEntailment !== undefined
      || r.tripleCoverage !== undefined
      || r.strategyFitScore !== undefined
      || r.linkGuidancePrecision !== undefined,
  ),
)

const chartAriaLabel = computed(() => {
  const rows = deltaSummary.value.rows
  const metrics = ['ROUGE-L', 'BLEU', '实体召回率']
  if (rows.some((r) => r.km !== undefined || r.eKm !== undefined || r.rKm !== undefined || r.entityOrderScore !== undefined)) {
    metrics.push('eKM', '实体保序率')
  }
  if (rows.some((r) => r.symbolicEntailment !== undefined || r.tripleCoverage !== undefined)) {
    metrics.push('符号忠实度', '三元组覆盖率')
  }
  if (rows.some((r) => r.strategyFitScore !== undefined || r.linkGuidancePrecision !== undefined)) {
    metrics.push('策略适配度', '联系聚焦度')
  }
  return `各实验条件 ${metrics.join('、')} 分组柱状图`
})

function exportComparisonChart() {
  exportChartAsPng(chartInstance, 'slp-experiment-comparison', isDark.value)
}

const { syncObserved } = useChartResizeObserver([
  () => ({ host: chartHost, chart: () => chartInstance }),
])

function renderChart() {
  if (!hasMetricValues.value || !chartHost.value) {
    chartInstance = syncChartInstance(chartInstance, null, null)
    return
  }
  if (!inView.value) return
  chartInstance = syncChartInstance(
    chartInstance,
    chartHost.value,
    buildExperimentBarOption(deltaSummary.value.rows, isDark.value),
  )
  syncObserved()
}

watch(
  () => [props.results, props.metrics, isDark.value, inView.value],
  () => {
    void nextTick(renderChart)
  },
  { deep: true }
)

onMounted(() => {
  void nextTick(renderChart)
})

onBeforeUnmount(() => {
  safeDisposeChart(chartInstance)
  chartInstance = null
})
</script>

<template>
  <section
    v-if="deltaSummary.rows.length && hasMetricValues"
    ref="sectionRef"
    class="exp-compare-visual"
    data-testid="experiment-comparison-charts"
    aria-label="多条件自动指标对比图"
  >
    <div class="exp-compare-head">
      <div class="exp-compare-title">
        <TrendingUp :size="16" aria-hidden="true" />
        <strong>多条件客观指标对比与基线差值</strong>
      </div>
      <div class="chart-head-actions no-print">
        <small v-if="deltaSummary.baselineLabel">基线参照：{{ deltaSummary.baselineLabel }}</small>
        <button
          type="button"
          class="chart-export-btn"
          data-testid="export-experiment-png"
          aria-label="导出实验指标对比图 PNG"
          @click="exportComparisonChart"
        >
          <Download :size="13" aria-hidden="true" />
          <span>导出 PNG</span>
        </button>
      </div>
    </div>

    <div v-if="deltaSummary.baselineKey && deltaSummary.rows.length > 1" class="exp-delta-strip" data-testid="experiment-delta-strip">
      <article
        v-for="row in deltaSummary.rows.filter((r) => r.key !== deltaSummary.baselineKey)"
        :key="row.key"
        class="exp-delta-pill"
      >
        <span class="exp-delta-name">{{ row.label }}</span>
        <div class="exp-delta-metrics">
          <span v-if="row.rougeDeltaPct !== undefined" :class="{ positive: row.rougeDeltaPct > 0, negative: row.rougeDeltaPct < 0 }">
            ROUGE-L <AnimatedNumber :value="row.rougeDeltaPct" :in-view="inView" decimals="auto" suffix="%" show-plus-sign />
          </span>
          <span v-if="row.entityRecallDeltaPct !== undefined" :class="{ positive: row.entityRecallDeltaPct > 0, negative: row.entityRecallDeltaPct < 0 }">
            实体召回 <AnimatedNumber :value="row.entityRecallDeltaPct" :in-view="inView" decimals="auto" suffix="%" show-plus-sign />
          </span>
          <span v-if="row.eKmDeltaPct !== undefined" :class="{ positive: row.eKmDeltaPct > 0, negative: row.eKmDeltaPct < 0 }">
            eKM <AnimatedNumber :value="row.eKmDeltaPct" :in-view="inView" decimals="auto" suffix="%" show-plus-sign />
          </span>
          <span v-if="row.entityOrderDeltaPct !== undefined" :class="{ positive: row.entityOrderDeltaPct > 0, negative: row.entityOrderDeltaPct < 0 }">
            实体保序 <AnimatedNumber :value="row.entityOrderDeltaPct" :in-view="inView" decimals="auto" suffix="%" show-plus-sign />
          </span>
          <span v-if="row.symbolicEntailment !== undefined">
            符号忠实度 {{ row.symbolicEntailment.toFixed(1) }}%
          </span>
          <span v-if="row.tripleCoverage !== undefined">
            三元组覆盖 {{ row.tripleCoverage.toFixed(1) }}%
          </span>
          <span v-if="row.strategyFitDeltaPct !== undefined" :class="{ positive: row.strategyFitDeltaPct > 0, negative: row.strategyFitDeltaPct < 0 }">
            策略适配度 <AnimatedNumber :value="row.strategyFitDeltaPct" :in-view="inView" decimals="auto" suffix="%" show-plus-sign />
          </span>
          <span v-if="row.estimatedInteractionTurns !== undefined">
            预估 {{ row.estimatedInteractionTurns.toFixed(1) }} 轮
          </span>
        </div>
      </article>
    </div>

    <div ref="chartHost" class="exp-compare-chart" role="img" :aria-label="chartAriaLabel"></div>
  </section>
</template>

<style scoped>
.exp-compare-visual {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  margin-bottom: 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-variant-numeric: tabular-nums;
}

.exp-compare-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.exp-compare-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--text);
  font-size: var(--fs-body);
}

.exp-compare-title svg {
  color: var(--accent);
}

.exp-compare-head small {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.exp-delta-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.exp-delta-pill {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  max-width: 100%;
  padding: 8px 12px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  overflow-wrap: anywhere;
}

.exp-delta-name {
  font-weight: 600;
  color: var(--text);
}

.exp-delta-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}

.exp-delta-metrics .positive {
  color: var(--accent-strong);
  font-weight: 650;
}

.exp-delta-metrics .negative {
  color: var(--danger);
  font-weight: 650;
}

.exp-compare-chart {
  width: 100%;
  min-width: 0;
  height: 228px;
}

@media (max-width: 620px) {
  .exp-compare-visual {
    padding: var(--card-padding);
  }
}
</style>
