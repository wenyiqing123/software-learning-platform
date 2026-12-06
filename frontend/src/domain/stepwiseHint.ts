export interface ParsedLevel1Hint {
  entities: string[]
  markdown: string
}

export interface ParsedLevel3Hint {
  conclusion: string
  analysis: string
  analysisPointCount: number
}

function stripHintHeaderPrefix(raw: string): string {
  return (raw || '').replace(/^\s*第\s*[123]\s*级学习提示[：:]\s*/u, '').trim()
}

function splitMarkdownSections(content: string, headingRegex: RegExp): string | null {
  const match = headingRegex.exec(content)
  return match ? match[0] : null
}

/**
 * 将第 1 级分步提示内容整理为层次分明、便于阅读的 Markdown 文本，
 * 提取句内“实体入手”标签并以高可读性的引导排版展示（绝不剧透答案三元组）。
 */
export function parseLevel1Hint(rawContent: string): ParsedLevel1Hint {
  const clean = stripHintHeaderPrefix(rawContent)
  if (!clean) {
    return { entities: [], markdown: '' }
  }

  // 提取文中提及的实体清单（只解析文本中已出现的提示概念，避免泄露后端三元组 object）
  const entityMatch = /(?:本题可以先从这些实体入手|可以先从这些实体入手|优先关注以下实体|核心实体)[：:]\s*([^。\n]+)[。\n]?/.exec(clean)
  const entities = entityMatch
    ? [...new Set(entityMatch[1].split(/[、，,]/).map(s => s.trim()).filter(Boolean))]
    : []

  // 若本身已含标题、列表或引用等多结构 Markdown，保留原有丰富排版，仅对实体短语做内联标注
  const hasRichMarkdown = /(^|\n)\s*(?:#{1,6}\s+|[-*+]\s+|\d+\.\s+|>\s+)/.test(clean)
  if (hasRichMarkdown) {
    return { entities, markdown: clean }
  }

  const parts: string[] = []
  let remainder = clean

  if (entityMatch && entityMatch.index !== undefined) {
    const before = clean.slice(0, entityMatch.index).trim()
    const after = clean.slice(entityMatch.index + entityMatch[0].length).trim()
    remainder = before
    if (remainder) {
      const normalizedBefore = remainder.replace(/^思考方向[：:]\s*/, '**思考方向**：')
      parts.push(normalizedBefore)
    }
    if (entities.length) {
      parts.push(`**优先入手概念**：${entities.map(item => `\`${item}\``).join(' ')}`)
    }
    if (after) {
      parts.push(`> **思路建议**：${after}`)
    }
    return {
      entities,
      markdown: parts.join('\n\n'),
    }
  }

  // 无显式“实体入手”段时，将引导语与后续实践建议分层呈现
  const sentenceMatch = /^(思考方向[：:]\s*[^。！？\n]+[。！？]?)(.*)$/s.exec(clean)
  if (sentenceMatch) {
    const lead = sentenceMatch[1].trim().replace(/^思考方向[：:]\s*/, '**思考方向**：')
    const tail = sentenceMatch[2].trim()
    parts.push(lead)
    if (tail) {
      parts.push(`> **思路建议**：${tail}`)
    }
    return { entities: [], markdown: parts.join('\n\n') }
  }

  return {
    entities: [],
    markdown: clean.replace(/^思考方向[：:]\s*/, '**思考方向**：'),
  }
}

const CONCLUSION_HEADING_RE = /^\s*(?:#{1,6}\s*|\*\*)?(?:核心结论|结论总结)(?:\*\*)?[：:]?\s*(.*)$/
const ANALYSIS_HEADING_RE = /^\s*(?:#{1,6}\s*|\*\*)?(?:要点解析|详细解析|知识点解析|分步解析|解析说明)(?:\*\*)?[：:]?\s*(.*)$/

function countAnalysisPoints(markdown: string): number {
  const clean = markdown.trim()
  if (!clean) return 0
  const listMatches = clean.match(/^\s*(?:[-*+]|\d+\.)\s+/gm)
  if (listMatches?.length) return listMatches.length
  const blocks = clean.split(/\n{2,}/).map(b => b.trim()).filter(Boolean)
  return blocks.length
}

/**
 * 解析第 3 级完整学习提示，将「核心结论」与「要点解析」拆分为独立视觉区间：
 * - 支持显式 ### 核心结论 / ### 要点解析（及常见 Markdown 标题/加粗变体）；
 * - 若模型输出未带显式小标题但包含正文结论 + 列表/分段解析，则自动智能拆分。
 */
export function parseLevel3Hint(rawContent: string): ParsedLevel3Hint {
  const clean = stripHintHeaderPrefix(rawContent)
  if (!clean) {
    return { conclusion: '', analysis: '', analysisPointCount: 0 }
  }

  const lines = clean.replace(/\r\n?/g, '\n').split('\n')
  const introLines: string[] = []
  const conclusionLines: string[] = []
  const analysisLines: string[] = []

  let mode: 'intro' | 'conclusion' | 'analysis' = 'intro'
  let sawExplicitSection = false

  for (const line of lines) {
    const concMatch = CONCLUSION_HEADING_RE.exec(line)
    if (concMatch) {
      sawExplicitSection = true
      mode = 'conclusion'
      if (concMatch[1]?.trim()) conclusionLines.push(concMatch[1].trim())
      continue
    }

    const analMatch = ANALYSIS_HEADING_RE.exec(line)
    if (analMatch) {
      sawExplicitSection = true
      mode = 'analysis'
      if (analMatch[1]?.trim()) analysisLines.push(analMatch[1].trim())
      continue
    }

    if (mode === 'conclusion') {
      conclusionLines.push(line)
    } else if (mode === 'analysis') {
      analysisLines.push(line)
    } else {
      introLines.push(line)
    }
  }

  if (sawExplicitSection) {
    const concText = (conclusionLines.length ? conclusionLines : introLines).join('\n').trim()
    const analText = (conclusionLines.length && introLines.length && !analysisLines.length
      ? introLines
      : analysisLines
    ).join('\n').trim()

    // 若只有要点解析没有核心结论，兜底保底展示完整正文于核心结论，避免核心结论盒空白
    if (!concText && analText) {
      return {
        conclusion: analText,
        analysis: '',
        analysisPointCount: 0,
      }
    }
    return {
      conclusion: concText,
      analysis: analText,
      analysisPointCount: countAnalysisPoints(analText),
    }
  }

  // 无显式“核心结论/要点解析”标题时：首段若后跟列表或多段说明，将首段归入核心结论、其余归入要点解析
  const blocks = clean.split(/\n{2,}/).map(b => b.trim()).filter(Boolean)
  if (blocks.length >= 2) {
    const restText = blocks.slice(1).join('\n\n').trim()
    const restHasListOrMultiParagraph =
      /^\s*(?:[-*+]|\d+\.)\s+/m.test(restText) || blocks.length >= 2
    if (restHasListOrMultiParagraph) {
      const firstBlock = splitMarkdownSections(blocks[0], /^complete/) ?? blocks[0]
      return {
        conclusion: firstBlock,
        analysis: restText,
        analysisPointCount: countAnalysisPoints(restText),
      }
    }
  }

  return {
    conclusion: clean,
    analysis: '',
    analysisPointCount: 0,
  }
}
