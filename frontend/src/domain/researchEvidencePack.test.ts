import { describe, expect, it } from 'vitest'
import {
  buildResearchEvidencePackJson,
  buildResearchEvidencePackMarkdown,
} from './researchEvidencePack'
import type { EvaluationSummary } from '../api/types'

describe('researchEvidencePack builders', () => {
  it('builds anonymous Markdown and JSON evidence snapshots without PII and marks missing observability honestly', () => {
    const evaluations = [
      {
        conditionKey: 'HYBRID_AMS_PMS',
        sampleCount: 16,
        meanPreScore: 58.2,
        meanPostScore: 79.4,
        meanGain: 21.2,
        meanInstructionalEfficiency: 0.42,
        meanGermaneLoadRatio: 0.41,
        orderABCount: 8,
        orderBACount: 8,
        feedbackCount: 12,
      },
    ] as EvaluationSummary[]

    const jsonText = buildResearchEvidencePackJson({
      evaluations,
      compareReport: null,
      observability: null,
      exportedAt: new Date('2026-12-27T02:20:00Z'),
    })
    const parsed = JSON.parse(jsonText)
    expect(parsed.schemaVersion).toBe('slp-evidence-pack-v1')
    expect(parsed.evaluations.conditionCount).toBe(1)
    expect(parsed.agentObservability.available).toBe(false)
    expect(jsonText).not.toContain('studentUsername')
    expect(jsonText).not.toContain('displayName')

    const md = buildResearchEvidencePackMarkdown({
      evaluations,
      compareReport: null,
      observability: null,
      exportedAt: new Date('2026-12-27T02:20:00Z'),
    })
    expect(md).toContain('# 知序学习平台 · 论文实证数据包（匿名聚合快照）')
    expect(md).toContain('HYBRID_AMS_PMS')
    expect(md).toContain('0.42')
    expect(md).toContain('41.0%')
    expect(md).toContain('8 / 8')
    expect(md).toContain('导出时智能体观测台数据暂不可用')
  })
})
