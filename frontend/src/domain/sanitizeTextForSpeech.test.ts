import { describe, expect, it } from 'vitest'
import {
  CODE_BLOCK_SPEECH_HINT,
  MERMAID_BLOCK_SPEECH_HINT,
  createSpeechSentenceSplitter,
  sanitizeTextForSpeech,
  sliceMarkdownSafely,
} from './sanitizeTextForSpeech'

describe('sanitizeTextForSpeech', () => {
  it('replaces fenced code blocks and mermaid blocks with concise spoken hints', () => {
    const markdown = [
      '## 核心概念',
      '加工名应使用**动宾短语**[1]，如 `calcTotalPrice()`。',
      '',
      '```mermaid',
      'graph TD',
      '  A[订单] --> B[计算]',
      '```',
      '',
      '可以参考 [课程文档](https://example.com/guide) 与如下示例：',
      '',
      '```ts',
      'export const x = 1',
      '```',
      '',
      '详细参见 https://example.com/raw-link 【2】。',
    ].join('\n')

    const clean = sanitizeTextForSpeech(markdown)
    expect(clean).toContain('核心概念')
    expect(clean).toContain('加工名应使用动宾短语，如 calcTotalPrice()。')
    expect(clean).toContain(MERMAID_BLOCK_SPEECH_HINT)
    expect(clean).toContain(CODE_BLOCK_SPEECH_HINT)
    expect(clean).not.toContain('graph TD')
    expect(clean).not.toContain('export const x = 1')
    expect(clean).not.toContain('https://')
    expect(clean).not.toContain('[1]')
    expect(clean).not.toContain('【2】')
    expect(clean).not.toContain('**')
    expect(clean).not.toContain('`')
  })

  it('splits streaming SSE deltas across chunks without speaking unfinished code fences or decimals', () => {
    const splitter = createSpeechSentenceSplitter({ minLength: 8, maxLength: 60 })

    expect(splitter.push('版本3.14的')).toEqual([])
    expect(splitter.push('数据流图非常重要。')).toEqual(['版本3.14的数据流图非常重要。'])

    // 未闭合的围栏代码块不应提前输出内部代码文本
    expect(splitter.push('\n```python\ndef foo():\n  return 1\n')).toEqual([])
    expect(splitter.push('```\n随后继续')).toEqual([CODE_BLOCK_SPEECH_HINT])

    expect(splitter.push('补充第一句话；第二句话紧接着出现。')).toEqual([
      '随后继续补充第一句话；',
      '第二句话紧接着出现。',
    ])
    expect(splitter.flush()).toEqual([])
  })

  it('splits overly long clauses without terminal punctuation cleanly at commas or maxLength', () => {
    const splitter = createSpeechSentenceSplitter({ minLength: 8, maxLength: 28 })
    const longText = '在软件需求分析阶段我们需要充分调研干系人需求，结合数据流图识别系统边界和外部实体'
    const first = splitter.push(longText)
    const tail = splitter.flush()
    const combined = [...first, ...tail]

    expect(combined.length).toBeGreaterThanOrEqual(2)
    expect(combined.join('')).toContain('在软件需求分析阶段我们需要充分调研干系人需求')
    expect(combined.join('')).toContain('结合数据流图识别系统边界和外部实体')
  })

  it('prioritizes short first clause and slices markdown safely without dangling delimiters', () => {
    const splitter = createSpeechSentenceSplitter({
      minLength: 6,
      maxLength: 72,
      firstChunkMaxLength: 24,
      firstChunkSoftBreak: true,
    })

    const segs = splitter.pushWithRaw('先来看**软件需求**[1]，包括功能需求与非功能需求。')
    expect(segs.length).toBe(2)
    expect(segs[0].speech).toContain('先来看软件需求')
    expect(segs[0].raw).toBe('先来看**软件需求**[1]，')
    expect(segs[1].raw).toBe('包括功能需求与非功能需求。')

    const partial = sliceMarkdownSafely('先来看**核心概念**[1]说明', 0.45)
    expect(partial).not.toMatch(/\[[0-9]*$/)
    expect((partial.match(/\*\*/g)?.length ?? 0) % 2).toBe(0)
    expect(sliceMarkdownSafely('```mermaid\ngraph TD\n```', 0.2)).toBe('')
    expect(sliceMarkdownSafely('```mermaid\ngraph TD\n```', 0.5)).toContain('graph TD')
  })
})
