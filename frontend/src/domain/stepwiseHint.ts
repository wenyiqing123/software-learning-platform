import { normalizeInlineMathSymbols } from './markdown'

export interface ParsedLevel1Hint {
  entities: string[]
  markdown: string
}

export interface ParseLevel3HintOptions {
  streaming?: boolean
}

export interface ParsedLevel3Hint {
  conclusion: string
  analysis: string
  analysisPointCount: number
  activeSection: 'conclusion' | 'analysis'
  hasAnalysisSection: boolean
  latestAnalysisPreview: string
}

function stripHintHeaderPrefix(raw: string): string {
  return (raw || '').replace(/^\s*第\s*[123]\s*级学习提示[：:]\s*/u, '').trim()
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
const PENDING_STREAM_HEADING_RE = /^\s*(?:#{1,6}\s*(?:(?:核|核心|核心结|结|结论|结论总|要|要点|要点解|详|详细|详细解|知|知识|知识点|知识点解|分|分步|分步解|解|解析|解析说)?)?|\*\*(?:核|核心|核心结|结|结论|结论总|要|要点|要点解|详|详细|详细解|知|知识|知识点|知识点解|分|分步|分步解|解|解析|解析说))$/
const LIST_ITEM_LINE_RE = /^\s*(?:[-*+]|\d+[.、)])\s+(.+)$/

function countAnalysisPoints(markdown: string): number {
  const clean = markdown.trim()
  if (!clean) return 0
  const listMatches = clean.match(/^\s*(?:[-*+]|\d+\.)\s+/gm)
  if (listMatches?.length) return listMatches.length
  const blocks = clean.split(/\n{2,}/).map(b => b.trim()).filter(Boolean)
  return blocks.length
}

function extractLatestAnalysisPreview(markdown: string): string {
  const clean = markdown.trim()
  if (!clean) return ''
  const lines = clean.split('\n').map(line => line.trimEnd()).filter(line => line.trim().length > 0)
  if (!lines.length) return ''

  let candidate = ''
  for (let i = lines.length - 1; i >= 0; i--) {
    const match = LIST_ITEM_LINE_RE.exec(lines[i])
    if (match?.[1]?.trim()) {
      candidate = match[1].trim()
      break
    }
  }
  if (!candidate) {
    candidate = lines[lines.length - 1].trim()
  }

  const normalized = normalizeInlineMathSymbols(
    candidate.replace(/^\s*(?:>\s*|#{1,6}\s+)/, ''),
  )
    .replace(/\*\*|__|`/g, '')
    .replace(/\s+/g, ' ')
    .trim()

  return normalized.length > 72 ? `${normalized.slice(0, 72)}…` : normalized
}

/**
 * 解析第 3 级完整学习提示，将「核心结论」与「要点解析」拆分为独立视觉区间：
 * - 支持显式 ### 核心结论 / ### 要点解析（及常见 Markdown 标题/加粗变体）；
 * - 流式模式下暂缓未吐完的 `#` / `**` 标题前缀，并禁用无标题时的双换行盲拆；
 * - 非流式模式下若未带显式小标题但包含正文结论 + 列表/分段解析，则自动智能拆分。
 */
export function parseLevel3Hint(rawContent: string, options: ParseLevel3HintOptions = {}): ParsedLevel3Hint {
  const streaming = Boolean(options.streaming)
  const normalizedRaw = (rawContent || '').replace(/\r\n?/g, '\n')
  const endsWithNewline = normalizedRaw.endsWith('\n')
  const clean = stripHintHeaderPrefix(normalizedRaw)
  if (!clean) {
    return {
      conclusion: '',
      analysis: '',
      analysisPointCount: 0,
      activeSection: 'conclusion',
      hasAnalysisSection: false,
      latestAnalysisPreview: '',
    }
  }

  const lines = clean.split('\n')
  if (streaming && !endsWithNewline && lines.length > 0 && PENDING_STREAM_HEADING_RE.test(lines[lines.length - 1])) {
    lines.pop()
  }
  if (!lines.length) {
    return {
      conclusion: '',
      analysis: '',
      analysisPointCount: 0,
      activeSection: 'conclusion',
      hasAnalysisSection: false,
      latestAnalysisPreview: '',
    }
  }

  const introLines: string[] = []
  const conclusionLines: string[] = []
  const analysisLines: string[] = []

  let mode: 'intro' | 'conclusion' | 'analysis' = 'intro'
  let sawExplicitSection = false
  let sawAnalysisHeading = false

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
      sawAnalysisHeading = true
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

    // 若非流式态只有要点解析没有核心结论，兜底保底展示完整正文于核心结论，避免核心结论盒空白
    if (!streaming && !concText && analText) {
      return {
        conclusion: analText,
        analysis: '',
        analysisPointCount: 0,
        activeSection: 'conclusion',
        hasAnalysisSection: false,
        latestAnalysisPreview: '',
      }
    }
    const hasAnalysisSection = sawAnalysisHeading || Boolean(analText)
    return {
      conclusion: concText,
      analysis: analText,
      analysisPointCount: countAnalysisPoints(analText),
      activeSection: hasAnalysisSection && mode === 'analysis' ? 'analysis' : 'conclusion',
      hasAnalysisSection,
      latestAnalysisPreview: extractLatestAnalysisPreview(analText),
    }
  }

  // 流式阶段未出现显式标题时禁用双换行盲拆，避免结论写一半突然跳槽
  if (streaming) {
    return {
      conclusion: lines.join('\n').trim(),
      analysis: '',
      analysisPointCount: 0,
      activeSection: 'conclusion',
      hasAnalysisSection: false,
      latestAnalysisPreview: '',
    }
  }

  // 无显式“核心结论/要点解析”标题时：首段若后跟列表或多段说明，将首段归入核心结论、其余归入要点解析
  const blocks = clean.split(/\n{2,}/).map(b => b.trim()).filter(Boolean)
  if (blocks.length >= 2) {
    const restText = blocks.slice(1).join('\n\n').trim()
    const restHasListOrMultiParagraph =
      /^\s*(?:[-*+]|\d+\.)\s+/m.test(restText) || blocks.length >= 2
    if (restHasListOrMultiParagraph) {
      return {
        conclusion: blocks[0],
        analysis: restText,
        analysisPointCount: countAnalysisPoints(restText),
        activeSection: 'analysis',
        hasAnalysisSection: true,
        latestAnalysisPreview: extractLatestAnalysisPreview(restText),
      }
    }
  }

  return {
    conclusion: clean,
    analysis: '',
    analysisPointCount: 0,
    activeSection: 'conclusion',
    hasAnalysisSection: false,
    latestAnalysisPreview: '',
  }
}
