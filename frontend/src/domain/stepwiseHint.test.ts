import { describe, expect, it } from 'vitest'
import { parseLevel1Hint, parseLevel3Hint } from './stepwiseHint'

describe('stepwiseHint parser', () => {
  it('structures level 1 guidance into readable markdown with entity badges and callout tip', () => {
    const raw =
      '思考方向：先定位问题涉及的知识点，再观察“谁”和“谁之间有什么关系”。本题可以先从这些实体入手：软件需求规格说明书、功能需求。不要急着直接背结论，先判断题目要求的是定义、关系还是处理规则。'
    const parsed = parseLevel1Hint(raw)

    expect(parsed.entities).toEqual(['软件需求规格说明书', '功能需求'])
    expect(parsed.markdown).toContain('**思考方向**：先定位问题涉及的知识点')
    expect(parsed.markdown).toContain('`软件需求规格说明书` `功能需求`')
    expect(parsed.markdown).toContain('> **思路建议**：不要急着直接背结论')
  })

  it('preserves preformatted markdown content in level 1 without breaking structure', () => {
    const raw = '### 思考路径\n- 先辨析输入输出\n- 再确定转换加工'
    const parsed = parseLevel1Hint(raw)
    expect(parsed.markdown).toBe(raw)
  })

  it('splits explicit ### 核心结论 and ### 要点解析 sections for level 3', () => {
    const raw = [
      '### 核心结论',
      '数据流图中的加工统一采用**动宾短语**命名。',
      '',
      '### 要点解析',
      '- 动词体现具体业务处理动作。',
      '- 宾语体现被处理的数据对象。',
      '- 避免使用空泛词如“处理数据”。',
    ].join('\n')

    const parsed = parseLevel3Hint(raw)
    expect(parsed.conclusion).toBe('数据流图中的加工统一采用**动宾短语**命名。')
    expect(parsed.analysis).toContain('- 动词体现具体业务处理动作。')
    expect(parsed.analysisPointCount).toBe(3)
  })

  it('keeps single-block level 3 summary in conclusion with empty analysis', () => {
    const parsed = parseLevel3Hint('完整解释：数据流图中的加工统一采用动宾短语命名。')
    expect(parsed.conclusion).toBe('完整解释：数据流图中的加工统一采用动宾短语命名。')
    expect(parsed.analysis).toBe('')
    expect(parsed.analysisPointCount).toBe(0)
  })
})
