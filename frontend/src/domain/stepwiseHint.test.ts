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
    expect(parsed.activeSection).toBe('conclusion')
    expect(parsed.hasAnalysisSection).toBe(false)
    expect(parsed.latestAnalysisPreview).toBe('')
  })

  it('disables double-newline auto-splitting when streaming without explicit headings', () => {
    const raw = '先理解黑盒测试关注外部行为。\n\n- 黑盒测试常用等价类划分。\n- 白盒测试常用分支覆盖。'
    const parsed = parseLevel3Hint(raw, { streaming: true })
    expect(parsed.conclusion).toBe(raw)
    expect(parsed.analysis).toBe('')
    expect(parsed.hasAnalysisSection).toBe(false)
    expect(parsed.activeSection).toBe('conclusion')
  })

  it('buffers incomplete trailing markdown heading prefixes during streaming', () => {
    const pendingHeading = parseLevel3Hint('### 核心结论\n加工统一采用动宾短语。\n\n### 要点', { streaming: true })
    expect(pendingHeading.conclusion).toBe('加工统一采用动宾短语。')
    expect(pendingHeading.analysis).toBe('')
    expect(pendingHeading.hasAnalysisSection).toBe(false)
    expect(pendingHeading.activeSection).toBe('conclusion')

    const onlyPrefix = parseLevel3Hint('### ', { streaming: true })
    expect(onlyPrefix.conclusion).toBe('')
    expect(onlyPrefix.activeSection).toBe('conclusion')
  })

  it('switches immediately to analysis section when ### 要点解析 arrives during streaming', () => {
    const headerOnly = parseLevel3Hint('### 核心结论\n核心一句话\n\n### 要点解析', { streaming: true })
    expect(headerOnly.conclusion).toBe('核心一句话')
    expect(headerOnly.hasAnalysisSection).toBe(true)
    expect(headerOnly.activeSection).toBe('analysis')
    expect(headerOnly.analysisPointCount).toBe(0)
    expect(headerOnly.latestAnalysisPreview).toBe('')
  })

  it('extracts normalized plain-text latestAnalysisPreview and truncates long entries', () => {
    const raw = [
      '### 核心结论',
      '构建完整闭环。',
      '',
      '### 要点解析',
      '- 第一条：输入分析。',
      '- 第二条：**用户提问** $\\to$ `向量嵌入` $\\to$ 检索重排，确保链路清晰且可解释的完整步骤说明持续延展到很长的演示文本内容，补充更多关于知识图谱语义匹配与证据核查的详细说明以真正超过七十二个字符从而验证截断效果',
    ].join('\n')

    const parsed = parseLevel3Hint(raw, { streaming: true })
    expect(parsed.activeSection).toBe('analysis')
    expect(parsed.hasAnalysisSection).toBe(true)
    expect(parsed.analysisPointCount).toBe(2)
    expect(parsed.latestAnalysisPreview).toContain('用户提问 → 向量嵌入 → 检索重排')
    expect(parsed.latestAnalysisPreview).not.toContain('**')
    expect(parsed.latestAnalysisPreview).not.toContain('`')
    expect(parsed.latestAnalysisPreview).not.toContain('$\\to$')
    expect(parsed.latestAnalysisPreview.endsWith('…')).toBe(true)
    expect(parsed.latestAnalysisPreview.length).toBeLessThanOrEqual(73)
  })
})
