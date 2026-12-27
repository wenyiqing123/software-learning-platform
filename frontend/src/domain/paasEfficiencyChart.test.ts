import { describe, expect, it } from 'vitest'
import type { EvaluationSummary } from '../api/types'
import { buildPaasEfficiencyScatterOption, extractPaasQuadrantPoints } from './paasEfficiencyChart'

function summaryRow(partial: Partial<EvaluationSummary> & Pick<EvaluationSummary, 'conditionKey' | 'sampleCount'>): EvaluationSummary {
  return {
    feedbackCount: partial.sampleCount,
    ...partial,
  }
}

describe('paasEfficiencyChart', () => {
  it('filters out null/non-finite points and returns null when fewer than 2 valid conditions exist', () => {
    const onlyOne = [
      summaryRow({ conditionKey: 'A', sampleCount: 5, meanZEffort: 0.2, meanZPerformance: 0.6 }),
      summaryRow({ conditionKey: 'B', sampleCount: 5, meanZEffort: null, meanZPerformance: null }),
    ]
    expect(extractPaasQuadrantPoints(onlyOne)).toHaveLength(1)
    expect(buildPaasEfficiencyScatterOption(onlyOne)).toBeNull()

    const sdZero = [
      summaryRow({ conditionKey: 'A', sampleCount: 3, meanZEffort: Number.NaN, meanZPerformance: 0 }),
      summaryRow({ conditionKey: 'B', sampleCount: 3, meanZEffort: undefined, meanZPerformance: undefined }),
    ]
    expect(buildPaasEfficiencyScatterOption(sdZero)).toBeNull()
  })

  it('builds a valid Paas quadrant scatter option with E=0 diagonal markLine and dual themes', () => {
    const rows = [
      summaryRow({
        conditionKey: 'AMS_ADAPTIVE',
        sampleCount: 12,
        meanZEffort: -0.45,
        meanZPerformance: 0.55,
        meanInstructionalEfficiency: 0.707,
      }),
      summaryRow({
        conditionKey: 'METHODS',
        sampleCount: 10,
        meanZEffort: 0.4,
        meanZPerformance: -0.35,
        meanInstructionalEfficiency: -0.53,
      }),
    ]
    const lightOpt = buildPaasEfficiencyScatterOption(rows, (k) => (k === 'AMS_ADAPTIVE' ? '自适应支架' : '方法对照'), false)
    const darkOpt = buildPaasEfficiencyScatterOption(rows, (k) => (k === 'AMS_ADAPTIVE' ? '自适应支架' : '方法对照'), true)

    expect(lightOpt).not.toBeNull()
    expect(darkOpt).not.toBeNull()
    const series = (lightOpt as { series: Array<{ type: string; data: unknown[]; markLine: { data: unknown[] }; markArea: { data: unknown[] } }> }).series
    expect(series[0].type).toBe('scatter')
    expect(series[0].data).toHaveLength(2)
    expect(series[0].markLine.data).toHaveLength(1)
    expect(series[0].markArea.data).toHaveLength(1)
    expect((lightOpt as { toolbox: { feature: { saveAsImage: { name: string } } } }).toolbox.feature.saveAsImage.name).toBe('slp-paas-efficiency-quadrant')
  })
})
