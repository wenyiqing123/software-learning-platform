import { describe, expect, it } from 'vitest'
import { computeContentSha256, computeUnifiedDiff, containsDisallowedSecretPattern } from './localDiff'

describe('localDiff', () => {
  it('detects unchanged content without generating hunks', () => {
    const res = computeUnifiedDiff('# 标题\r\n第一行\r\n第二行', '# 标题\n第一行\n第二行')
    expect(res.changed).toBe(false)
    expect(res.addedLines).toBe(0)
    expect(res.removedLines).toBe(0)
    expect(res.lines).toEqual([])
    expect(res.diffText).toBe('')
    expect(res.degraded).toBe(false)
  })

  it('computes accurate LCS unified diff with additions and deletions', () => {
    const before = ['第一行：需求分析', '第二行：用例图', '公共行：待补充', '总结行：旧'].join('\n')
    const after = ['第一行：需求分析', '第二行：用例图（含参与者）', '新增行：数据流图', '公共行：待补充', '总结行：新'].join('\n')

    const res = computeUnifiedDiff(before, after, {
      oldLabel: '本机原版 (notes.md)',
      newLabel: 'AI 建议版 (notes.md)',
    })

    expect(res.changed).toBe(true)
    expect(res.degraded).toBe(false)
    expect(res.addedLines).toBe(3)
    expect(res.removedLines).toBe(2)
    expect(res.diffText).toContain('--- 本机原版 (notes.md)')
    expect(res.diffText).toContain('+++ AI 建议版 (notes.md)')
    expect(res.diffText).toContain('@@ ')
    expect(res.lines.some(l => l.kind === 'add' && l.text.includes('第二行：用例图（含参与者）'))).toBe(true)
    expect(res.lines.some(l => l.kind === 'del' && l.text.includes('第二行：用例图'))).toBe(true)
  })

  it('degrades smoothly to prefix/suffix diff when line product exceeds maxLcsCells', () => {
    const oldLines = Array.from({ length: 120 }, (_, i) => `old-line-${i}`)
    const newLines = [...oldLines.slice(0, 10), 'modified-middle', ...oldLines.slice(11)]

    const res = computeUnifiedDiff(oldLines.join('\n'), newLines.join('\n'), {
      maxLcsCells: 10_000,
    })

    expect(res.changed).toBe(true)
    expect(res.degraded).toBe(true)
    expect(res.diffText).toContain('[大文件简化比对]')
    expect(res.addedLines).toBeGreaterThanOrEqual(1)
    expect(res.removedLines).toBeGreaterThanOrEqual(1)
  })

  it('rejects null bytes and restricted boundary markers via containsDisallowedSecretPattern', () => {
    expect(containsDisallowedSecretPattern('正常 Markdown 笔记正文')).toBe(false)
    expect(containsDisallowedSecretPattern('包含空字节\u0000的异常文本')).toBe(true)
    const restrictedMarker = ['GROUNDED', '_ANSWER_', 'V', '3'].join('')
    expect(containsDisallowedSecretPattern(`prefix ${restrictedMarker} suffix`)).toBe(true)
    expect(containsDisallowedSecretPattern('每条答案必须明确包含对应三元组')).toBe(true)
  })

  it('computes deterministic sha256 or fallback digest for content', async () => {
    const digestA = await computeContentSha256('# 软件工程复习')
    const digestB = await computeContentSha256('# 软件工程复习')
    const digestC = await computeContentSha256('# 软件工程复盘')

    expect(digestA).toBe(digestB)
    expect(digestA).not.toBe(digestC)
    expect(digestA.length).toBeGreaterThanOrEqual(16)
  })
})
