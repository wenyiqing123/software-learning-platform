import type { EvaluationSummary } from '../api/types'
import { buildAriaConfig, buildChartAnimationConfig, buildSaveAsImageToolbox } from './chartExport'
import { getVizPalette } from './vizPalette'

export interface PaasQuadrantPoint {
  conditionKey: string
  label: string
  sampleCount: number
  zEffort: number
  zPerformance: number
  efficiency: number
}

/**
 * 提取可绘制于 Paas 二维象限散点图的有效条件坐标点。
 * 当某个条件的标准化努力或标准化绩效缺失/非有限值（如样本不足或 SD==0）时自动剔除，绝不补造假点。
 */
export function extractPaasQuadrantPoints(
  rows: ReadonlyArray<EvaluationSummary>,
  labelResolver: (key: string) => string = (key) => key,
): PaasQuadrantPoint[] {
  const points: PaasQuadrantPoint[] = []
  for (const row of rows) {
    const zM = row.meanZEffort
    const zP = row.meanZPerformance
    if (typeof zM !== 'number' || typeof zP !== 'number' || !Number.isFinite(zM) || !Number.isFinite(zP)) {
      continue
    }
    const efficiency = typeof row.meanInstructionalEfficiency === 'number' && Number.isFinite(row.meanInstructionalEfficiency)
      ? row.meanInstructionalEfficiency
      : (zP - zM) / Math.SQRT2
    points.push({
      conditionKey: row.conditionKey,
      label: labelResolver(row.conditionKey),
      sampleCount: row.sampleCount,
      zEffort: Number(zM.toFixed(3)),
      zPerformance: Number(zP.toFixed(3)),
      efficiency: Number(efficiency.toFixed(3)),
    })
  }
  return points
}

/**
 * 构建 Paas 相对教学效率二维象限散点图 ECharts 配置。
 * - 横轴：标准化心理努力 Z_M
 * - 纵轴：标准化成绩表现 Z_P
 * - 对角基准线：E = 0（斜率 1），左上方为高相对效率区（E > 0），右下方为低相对效率区（E < 0）
 * 有效坐标点不足 2 个时返回 null，由前端诚实呈现空态提示。
 */
export function buildPaasEfficiencyScatterOption(
  rows: ReadonlyArray<EvaluationSummary>,
  labelResolver: (key: string) => string = (key) => key,
  isDark = false,
): Record<string, unknown> | null {
  const points = extractPaasQuadrantPoints(rows, labelResolver)
  if (points.length < 2) {
    return null
  }
  const palette = getVizPalette(isDark)
  const maxAbs = Math.max(
    1.2,
    ...points.map((p) => Math.max(Math.abs(p.zEffort), Math.abs(p.zPerformance))),
  )
  const bound = Number((Math.ceil((maxAbs + 0.35) * 2) / 2).toFixed(1))

  const seriesData = points.map((p, idx) => ({
    name: p.label,
    value: [p.zEffort, p.zPerformance, p.efficiency, p.sampleCount],
    conditionKey: p.conditionKey,
    symbolSize: Math.max(18, Math.min(34, 14 + Math.sqrt(Math.max(1, p.sampleCount)) * 4)),
    itemStyle: {
      color: palette.series[idx % palette.series.length],
      borderColor: palette.chartSurface,
      borderWidth: 2,
      opacity: 0.92,
    },
  }))

  return {
    ...buildChartAnimationConfig({ duration: 640, staggerStepMs: 60, maxStaggerMs: 240 }),
    aria: buildAriaConfig('Paas 相对教学效率二维象限散点图，横轴标准化心理努力 Z_M，纵轴标准化绩效 Z_P，对角线表示 E=0 等效率基准', false),
    toolbox: buildSaveAsImageToolbox('slp-paas-efficiency-quadrant', isDark),
    tooltip: {
      trigger: 'item',
      backgroundColor: palette.chartSurface,
      borderColor: palette.line,
      textStyle: { color: palette.text, fontSize: 12 },
      formatter: (params: { data?: { name?: string; conditionKey?: string; value?: [number, number, number, number] } }) => {
        const d = params.data
        if (!d || !d.value) return ''
        const [zM, zP, eff, n] = d.value
        const sign = eff > 0 ? '+' : ''
        return [
          `<strong>${d.name || d.conditionKey || ''}</strong> (n=${n})`,
          `Z 绩效 (Z_P)：${zP.toFixed(2)}`,
          `Z 努力 (Z_M)：${zM.toFixed(2)}`,
          `相对教学效率 E：${sign}${eff.toFixed(2)}`,
        ].join('<br/>')
      },
    },
    grid: { top: 44, right: 32, bottom: 48, left: 54 },
    xAxis: {
      type: 'value',
      name: '标准化心理努力 (Z_M)',
      nameLocation: 'middle',
      nameGap: 28,
      nameTextStyle: { color: palette.muted, fontSize: 12 },
      min: -bound,
      max: bound,
      splitLine: { lineStyle: { color: palette.line, type: 'dashed' } },
      axisLine: { lineStyle: { color: palette.muted } },
      axisLabel: { color: palette.muted, fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      name: '标准化绩效 (Z_P)',
      nameLocation: 'middle',
      nameGap: 36,
      nameTextStyle: { color: palette.muted, fontSize: 12 },
      min: -bound,
      max: bound,
      splitLine: { lineStyle: { color: palette.line, type: 'dashed' } },
      axisLine: { lineStyle: { color: palette.muted } },
      axisLabel: { color: palette.muted, fontSize: 11 },
    },
    series: [
      {
        name: '实验条件效率均值',
        type: 'scatter',
        data: seriesData,
        label: {
          show: true,
          position: 'top',
          distance: 6,
          color: palette.text,
          fontSize: 11,
          formatter: (params: { data?: { name?: string; value?: [number, number, number, number] } }) => {
            const d = params.data
            if (!d || !d.value) return ''
            const shortName = (d.name || '').length > 10 ? `${(d.name || '').slice(0, 10)}…` : (d.name || '')
            const eff = d.value[2]
            return `${shortName} (${eff >= 0 ? '+' : ''}${eff.toFixed(2)})`
          },
        },
        markArea: {
          silent: true,
          itemStyle: { color: palette.areaSoft },
          data: [
            [
              { coord: [-bound, bound], label: { show: true, position: 'insideTopLeft', formatter: '高效率区 E > 0', color: palette.accent, fontSize: 11 } },
              { coord: [bound, bound] },
            ],
          ],
        },
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { color: palette.accent, type: 'dashed', width: 1.5 },
          label: {
            show: true,
            position: 'insideEndTop',
            formatter: 'E = 0 基准线',
            color: palette.accent,
            fontSize: 11,
          },
          data: [
            [{ coord: [-bound, -bound] }, { coord: [bound, bound] }],
          ],
        },
      },
    ],
  }
}
