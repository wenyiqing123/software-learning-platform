import { describe, expect, it } from 'vitest'
import { buildGoldenEvalLatexTable, buildGoldenEvalMarkdown } from './goldenEvalExport'
import type { GoldenEvalReport } from '../api/types'

function sampleReport(): GoldenEvalReport {
  return {
    benchmarkVersion: '2026.4-Golden-54',
    evaluatedAt: '2026-12-28T04:00:00Z',
    totalCases: 54,
    passedCases: 54,
    passRate: 1,
    macroF1: 1,
    durationMs: 28,
    suites: [
      {
        suiteKey: 'INTENT_ROUTING',
        suiteLabel: '混合意图识别与动态工具裁剪（6 类）',
        primaryMetricLabel: 'Macro-F1',
        totalCases: 12,
        passedCases: 12,
        accuracy: 1,
        precision: 1,
        recall: 1,
        f1Score: 1,
        durationMs: 6,
      },
      {
        suiteKey: 'KG_FVA_COUNTERFACTUAL',
        suiteLabel: 'KG_FVA 忠实度 & 反事实 100% 检出',
        primaryMetricLabel: 'Detection-F1',
        totalCases: 12,
        passedCases: 11,
        accuracy: 0.9167,
        precision: 1,
        recall: 0.875,
        f1Score: 0.9333,
        durationMs: 5,
      },
    ],
    failures: [
      {
        caseId: 'FV-11',
        suiteKey: 'KG_FVA_COUNTERFACTUAL',
        description: '限定词遗漏微扰',
        expected: 'alert=true',
        actual: 'alert=false',
      },
    ],
  }
}

describe('goldenEvalExport', () => {
  it('builds LaTeX booktabs tabular with escaped special characters and summary row', () => {
    const latex = buildGoldenEvalLatexTable(sampleReport())
    expect(latex).toContain('\\begin{table}')
    expect(latex).toContain('\\toprule')
    expect(latex).toContain('\\midrule')
    expect(latex).toContain('\\bottomrule')
    expect(latex).toContain('KG\\_FVA 忠实度 \\& 反事实 100\\% 检出')
    expect(latex).toContain('91.7\\%')
    expect(latex).toContain('0.9333')
    expect(latex).toContain('54 / 54')
  })

  it('builds Markdown empirical benchmark report including suite rows and failure appendix', () => {
    const md = buildGoldenEvalMarkdown(sampleReport())
    expect(md).toContain('# 智能体确定性内核离线黄金集回归报告')
    expect(md).toContain('2026.4-Golden-54')
    expect(md).toContain('| 混合意图识别与动态工具裁剪（6 类） | 12 / 12 | 100.0% |')
    expect(md).toContain('FV-11')
  })
})
