import { describe, expect, it } from 'vitest'
import { buildTutorConversationMarkdown } from './tutorExport'
import type { TutorChatMessage } from './tutorChat'

describe('buildTutorConversationMarkdown', () => {
  it('formats conversation turns with KG triples and symbolic faithfulness rule summary', () => {
    const messages: TutorChatMessage[] = [
      {
        id: 1,
        role: 'user',
        content: '白盒测试和黑盒测试的核心区别是什么？',
      },
      {
        id: 2,
        role: 'assistant',
        content: '白盒测试关注内部代码逻辑结构，黑盒测试关注外部输入输出规约。',
        metadata: {
          results: [
            {
              triples: [
                { subject: '黑盒测试', predicate: '依据', object: '软件需求规格说明书' },
                { subject: '白盒测试', predicate: '关注', object: '程序内部逻辑结构' },
              ],
              faithfulnessAudit: {
                riskLevel: 'VERIFIED',
                symbolicEntailment: 0.9,
                contradictionRate: 0,
                netFidelity: 0.85,
                tripleCoverage: 0.75,
                totalClaims: 4,
                supportedClaims: 3,
                partialClaims: 1,
                unsupportedClaims: 0,
                contradictedClaims: 0,
                warningSummaries: [],
                claimVerdicts: [],
              },
            },
          ],
        },
      },
    ]

    const md = buildTutorConversationMarkdown('黑白盒测试对比', messages, new Date('2026-12-27T02:10:00Z'))
    expect(md).toContain('# 黑白盒测试对比')
    expect(md).toContain('## 1. 学生提问')
    expect(md).toContain('## 2. AI 助教回复')
    expect(md).toContain('黑盒测试 — 依据 — 软件需求规格说明书')
    expect(md).toContain('符号证据忠实度（规则代理）：支持率 90% ｜ 净忠实度 85% ｜ 三元组覆盖 75%')
  })

  it('handles empty conversations gracefully without throwing', () => {
    const md = buildTutorConversationMarkdown('', [], new Date('2026-12-27T02:10:00Z'))
    expect(md).toContain('# AI 学习助教对话')
    expect(md).toContain('当前会话暂无对话内容')
  })
})
