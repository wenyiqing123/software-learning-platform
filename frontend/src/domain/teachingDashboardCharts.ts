import { buildAriaConfig, buildChartAnimationConfig, buildSaveAsImageToolbox } from './chartExport'
import { getVizPalette } from './vizPalette'

export interface TeachingActivityPoint {
  date: string
  activeLearners: number
  attempts: number
  correct: number
  completedReads: number
}

export interface TeachingWeakPoint {
  pointId: number
  pointName: string
  averageMastery: number
  attempts: number
  learners: number
}

const dateLabel = (value: string) => value.length >= 10 ? value.slice(5, 10) : value

export function buildActivityChartOption(points: TeachingActivityPoint[], isDark = false) {
  const sorted = [...points].sort((left, right) => left.date.localeCompare(right.date))
  const palette = getVizPalette(isDark)
  return {
    ...buildChartAnimationConfig({ staggerStepMs: 35, maxStaggerMs: 240 }),
    aria: buildAriaConfig('每日答题次数、答对次数与阅读完成量趋势对比图', true),
    toolbox: buildSaveAsImageToolbox('slp-teaching-activity', isDark),
    grid: { top: 34, right: 18, bottom: 28, left: 42, containLabel: true },
    tooltip: {
      trigger: 'axis',
      backgroundColor: palette.chartSurface,
      borderColor: palette.line,
      textStyle: { color: palette.text, fontSize: 12 },
    },
    legend: { top: 0, left: 0, itemWidth: 12, itemHeight: 8, textStyle: { color: palette.muted, fontSize: 12 } },
    xAxis: { type: 'category', boundaryGap: false, data: sorted.map(point => dateLabel(point.date)), axisLine: { lineStyle: { color: palette.line } }, axisLabel: { color: palette.muted, fontSize: 12 } },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: palette.line, type: 'dashed' } }, axisLabel: { color: palette.muted, fontSize: 12 } },
    series: [
      { name: '答题次数', type: 'line', smooth: true, symbol: 'circle', symbolSize: 6, data: sorted.map(point => point.attempts), lineStyle: { width: 2, color: palette.accent }, itemStyle: { color: palette.accent }, areaStyle: { color: palette.areaSoft } },
      { name: '答对次数', type: 'line', smooth: true, symbol: 'circle', symbolSize: 5, data: sorted.map(point => point.correct), lineStyle: { width: 2, color: palette.info }, itemStyle: { color: palette.info } },
      { name: '完成阅读', type: 'bar', barMaxWidth: 12, data: sorted.map(point => point.completedReads), itemStyle: { color: palette.accentMuted, borderRadius: [4, 4, 0, 0] } },
    ],
  }
}

export function buildWeakPointChartOption(points: TeachingWeakPoint[], isDark = false) {
  const sorted = [...points].sort((left, right) => left.averageMastery - right.averageMastery).slice(0, 8)
  const palette = getVizPalette(isDark)
  return {
    ...buildChartAnimationConfig({ staggerStepMs: 50, maxStaggerMs: 320 }),
    aria: buildAriaConfig('薄弱知识点平均掌握度排行横向柱状图', true),
    toolbox: buildSaveAsImageToolbox('slp-teaching-weakpoints', isDark),
    grid: { top: 28, right: 28, bottom: 16, left: 8, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: palette.chartSurface,
      borderColor: palette.line,
      textStyle: { color: palette.text, fontSize: 12 },
      valueFormatter: (value: number) => `${value}%`,
    },
    xAxis: { type: 'value', max: 100, splitLine: { lineStyle: { color: palette.line, type: 'dashed' } }, axisLabel: { color: palette.muted, fontSize: 12, formatter: '{value}%' } },
    yAxis: { type: 'category', data: sorted.map(point => point.pointName), axisTick: { show: false }, axisLine: { show: false }, axisLabel: { color: palette.text, fontSize: 12 } },
    series: [{ name: '平均掌握度', type: 'bar', barMaxWidth: 16, data: sorted.map(point => point.averageMastery), label: { show: true, position: 'right', color: palette.text, fontSize: 12, formatter: '{c}%' }, itemStyle: { color: palette.terracotta, borderRadius: [0, 5, 5, 0] } }],
  }
}
