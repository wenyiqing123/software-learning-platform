import { buildCitationAlignment, type RawCitationTriple } from './citationAlignment'
import { buildAriaConfig, buildChartAnimationConfig, buildSaveAsImageToolbox } from './chartExport'
import { getVizPalette } from './vizPalette'

export interface ExperimentMetricScores {
  rougeL?: number
  bleu4?: number
  bleuOrder?: number
  entityRecall?: number
  km?: number
  eKm?: number
  rKm?: number
  entityOrderScore?: number
  symbolicEntailment?: number | null
  contradictionRate?: number | null
  netFidelity?: number | null
  tripleCoverage?: number | null
  qualifierPreservation?: number | null
  faithfulnessRiskLevel?: string | null
  detectedPedagogicalMove?: string | null
  strategyFitScore?: number | null
  linkGuidancePrecision?: number | null
  estimatedInteractionTurns?: number | null
}

export interface ExperimentConditionResult {
  mode?: string
  resultKey?: string
  answer?: string
  error?: string
  latencyMs?: number
  triples?: RawCitationTriple[]
  grounding?: {
    selectedIds?: string[]
    candidates?: unknown[]
    modelCallCount?: number
    selectionMs?: number
    answerMs?: number
  }
}

export interface BaselineDeltaRow {
  key: string
  label: string
  rougeL?: number
  bleu4?: number
  entityRecall?: number
  km?: number
  eKm?: number
  rKm?: number
  entityOrderScore?: number
  symbolicEntailment?: number
  contradictionRate?: number
  netFidelity?: number
  tripleCoverage?: number
  strategyFitScore?: number
  linkGuidancePrecision?: number
  estimatedInteractionTurns?: number
  rougeDeltaPct?: number
  bleuDeltaPct?: number
  entityRecallDeltaPct?: number
  eKmDeltaPct?: number
  entityOrderDeltaPct?: number
  strategyFitDeltaPct?: number
  latencyMs?: number
}

export interface TimingBreakdown {
  hasBreakdown: boolean
  selectionMs: number
  answerMs: number
  totalMs: number
  selectionPct: number
  answerPct: number
}

function keyOf(r: ExperimentConditionResult): string {
  return r.resultKey || r.mode || ''
}

function toPct(val?: number | null): number | undefined {
  if (typeof val !== 'number' || !Number.isFinite(val)) return undefined
  return Number((val * 100).toFixed(1))
}

function diffPct(cur?: number | null, base?: number | null): number | undefined {
  if (typeof cur !== 'number' || typeof base !== 'number' || !Number.isFinite(cur) || !Number.isFinite(base)) {
    return undefined
  }
  return Number(((cur - base) * 100).toFixed(1))
}

export function computeBaselineDeltas(
  results: ReadonlyArray<ExperimentConditionResult>,
  metricsByMode: Record<string, ExperimentMetricScores> = {},
  modeNames: Record<string, string> = {},
): { baselineKey: string | null; baselineLabel: string; rows: BaselineDeltaRow[] } {
  const validResults = results.filter((r) => !r.error && Boolean(keyOf(r)))
  if (!validResults.length) {
    return { baselineKey: null, baselineLabel: '', rows: [] }
  }

  const direct =
    validResults.find((r) => keyOf(r).toUpperCase() === 'DIRECT') ||
    validResults.find((r) => keyOf(r).toUpperCase() === 'STRATEGY_ALWAYS_DIRECT') ||
    validResults.find((r) => keyOf(r).toUpperCase().endsWith('_DIRECT')) ||
    null

  const baselineKey = direct ? keyOf(direct) : null
  const baselineLabel = baselineKey ? modeNames[baselineKey] || baselineKey : ''
  const baselineMetrics = baselineKey ? metricsByMode[baselineKey] : undefined

  const rows: BaselineDeltaRow[] = validResults.map((r) => {
    const key = keyOf(r)
    const m = metricsByMode[key] || {}
    return {
      key,
      label: modeNames[key] || key,
      rougeL: toPct(m.rougeL),
      bleu4: toPct(m.bleu4),
      entityRecall: toPct(m.entityRecall),
      km: toPct(m.km),
      eKm: toPct(m.eKm),
      rKm: toPct(m.rKm),
      entityOrderScore: toPct(m.entityOrderScore),
      symbolicEntailment: toPct(m.symbolicEntailment),
      contradictionRate: toPct(m.contradictionRate),
      netFidelity: toPct(m.netFidelity),
      tripleCoverage: toPct(m.tripleCoverage),
      strategyFitScore: toPct(m.strategyFitScore),
      linkGuidancePrecision: toPct(m.linkGuidancePrecision),
      estimatedInteractionTurns:
        typeof m.estimatedInteractionTurns === 'number' && Number.isFinite(m.estimatedInteractionTurns)
          ? Number(m.estimatedInteractionTurns.toFixed(1))
          : undefined,
      rougeDeltaPct: baselineKey && key !== baselineKey ? diffPct(m.rougeL, baselineMetrics?.rougeL) : undefined,
      bleuDeltaPct: baselineKey && key !== baselineKey ? diffPct(m.bleu4, baselineMetrics?.bleu4) : undefined,
      entityRecallDeltaPct:
        baselineKey && key !== baselineKey ? diffPct(m.entityRecall, baselineMetrics?.entityRecall) : undefined,
      eKmDeltaPct: baselineKey && key !== baselineKey ? diffPct(m.eKm, baselineMetrics?.eKm) : undefined,
      entityOrderDeltaPct:
        baselineKey && key !== baselineKey ? diffPct(m.entityOrderScore, baselineMetrics?.entityOrderScore) : undefined,
      strategyFitDeltaPct:
        baselineKey && key !== baselineKey ? diffPct(m.strategyFitScore, baselineMetrics?.strategyFitScore) : undefined,
      latencyMs: typeof r.latencyMs === 'number' ? r.latencyMs : undefined,
    }
  })

  return { baselineKey, baselineLabel, rows }
}

export function computeTimingBreakdown(result: ExperimentConditionResult): TimingBreakdown {
  const sel = result.grounding?.selectionMs
  const ans = result.grounding?.answerMs
  if (typeof sel !== 'number' || typeof ans !== 'number' || (sel <= 0 && ans <= 0)) {
    return { hasBreakdown: false, selectionMs: 0, answerMs: 0, totalMs: 0, selectionPct: 0, answerPct: 0 }
  }
  const safeSel = Math.max(0, Math.round(sel))
  const safeAns = Math.max(0, Math.round(ans))
  const total = Math.max(1, safeSel + safeAns)
  const selectionPct = Math.round((safeSel / total) * 100)
  return {
    hasBreakdown: true,
    selectionMs: safeSel,
    answerMs: safeAns,
    totalMs: safeSel + safeAns,
    selectionPct,
    answerPct: Math.max(0, 100 - selectionPct),
  }
}

export function computeExperimentCitationCoverage(result: ExperimentConditionResult): string {
  if (result.error || !result.answer || !result.triples?.length) return ''
  const report = buildCitationAlignment(result.answer, result.triples)
  if (!report.totalTripleCount) return ''
  return `引用覆盖 ${report.coveredTripleCount}/${report.totalTripleCount} 条检索证据`
}

export function buildExperimentBarOption(rows: ReadonlyArray<BaselineDeltaRow>, isDark = false) {
  const palette = getVizPalette(isDark)
  const hasLiteratureMetrics = rows.some(
    (r) => r.km !== undefined || r.eKm !== undefined || r.rKm !== undefined || r.entityOrderScore !== undefined,
  )
  const hasFaithfulnessMetrics = rows.some(
    (r) => r.symbolicEntailment !== undefined || r.tripleCoverage !== undefined,
  )
  const hasPedagogicalMetrics = rows.some(
    (r) => r.strategyFitScore !== undefined || r.linkGuidancePrecision !== undefined,
  )
  const legendData = [
    'ROUGE-L (%)',
    'BLEU ≤ 4 (%)',
    '实体召回率 (%)',
    ...(hasLiteratureMetrics ? ['eKM (%)', '实体保序 (%)'] : []),
    ...(hasFaithfulnessMetrics ? ['符号忠实度 (%)', '三元组覆盖 (%)'] : []),
    ...(hasPedagogicalMetrics ? ['策略适配度 (%)', '联系聚焦度 (%)'] : []),
  ]
  const series: Array<{
    name: string
    type: string
    barMaxWidth: number
    itemStyle: { color: string; borderRadius: number[] }
    data: Array<number | null>
  }> = [
    {
      name: 'ROUGE-L (%)',
      type: 'bar',
      barMaxWidth: 22,
      itemStyle: { color: palette.series[0], borderRadius: [4, 4, 0, 0] },
      data: rows.map((r) => r.rougeL ?? 0),
    },
    {
      name: 'BLEU ≤ 4 (%)',
      type: 'bar',
      barMaxWidth: 22,
      itemStyle: { color: palette.series[1], borderRadius: [4, 4, 0, 0] },
      data: rows.map((r) => r.bleu4 ?? 0),
    },
    {
      name: '实体召回率 (%)',
      type: 'bar',
      barMaxWidth: 22,
      itemStyle: { color: palette.series[2], borderRadius: [4, 4, 0, 0] },
      data: rows.map((r) => r.entityRecall ?? 0),
    },
  ]
  if (hasLiteratureMetrics) {
    series.push(
      {
        name: 'eKM (%)',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: palette.series[3] || palette.series[0], borderRadius: [4, 4, 0, 0] },
        data: rows.map((r) => r.eKm ?? 0),
      },
      {
        name: '实体保序 (%)',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: palette.series[4] || palette.series[1], borderRadius: [4, 4, 0, 0] },
        data: rows.map((r) => r.entityOrderScore ?? 0),
      },
    )
  }
  if (hasFaithfulnessMetrics) {
    series.push(
      {
        name: '符号忠实度 (%)',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: palette.accent, borderRadius: [4, 4, 0, 0] },
        // DIRECT 等无三元组条件诚实传 null 留空柱，绝不渲染为 0%
        data: rows.map((r) => r.symbolicEntailment ?? null),
      },
      {
        name: '三元组覆盖 (%)',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: palette.info, borderRadius: [4, 4, 0, 0] },
        data: rows.map((r) => r.tripleCoverage ?? null),
      },
    )
  }
  if (hasPedagogicalMetrics) {
    series.push(
      {
        name: '策略适配度 (%)',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: palette.accent, borderRadius: [4, 4, 0, 0] },
        data: rows.map((r) => r.strategyFitScore ?? null),
      },
      {
        name: '联系聚焦度 (%)',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: palette.warning, borderRadius: [4, 4, 0, 0] },
        data: rows.map((r) => r.linkGuidancePrecision ?? null),
      },
    )
  }

  return {
    ...buildChartAnimationConfig({ staggerStepMs: 45, maxStaggerMs: 270 }),
    aria: buildAriaConfig(
      hasLiteratureMetrics
        ? '多条件自动指标 ROUGE-L、BLEU、实体召回率、eKM 与实体保序率对比分组柱状图'
        : '多条件自动指标 ROUGE-L、BLEU 与实体召回率对比分组柱状图',
      true,
    ),
    toolbox: buildSaveAsImageToolbox('slp-experiment-comparison', isDark),
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: palette.chartSurface,
      borderColor: palette.line,
      textStyle: { color: palette.text, fontSize: 12 },
    },
    legend: {
      top: 0,
      left: 0,
      textStyle: { color: palette.muted, fontSize: 11.5 },
      data: legendData,
    },
    grid: {
      top: legendData.length >= 7 ? 64 : legendData.length >= 5 ? 50 : 38,
      right: 16,
      bottom: 28,
      left: 40,
    },
    xAxis: {
      type: 'category',
      data: rows.map((r) => r.label),
      axisLine: { lineStyle: { color: palette.line } },
      axisLabel: { color: palette.muted, fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      max: 100,
      splitLine: { lineStyle: { color: palette.line, type: 'dashed' } },
      axisLabel: { color: palette.muted, fontSize: 11, formatter: '{value}%' },
    },
    series,
  }
}
