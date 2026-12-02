export const CODE_BLOCK_SPEECH_HINT = '具体代码请看右侧内容。'
export const MERMAID_BLOCK_SPEECH_HINT = '图示请看右侧内容。'

const FENCE_OPEN_RE = /^ {0,3}(`{3,}|~{3,})([^\r\n]*)$/

function stripMarkdownFragment(raw: string): string {
  if (!raw) return ''
  let text = raw.replace(/\r\n?/g, '\n')

  // 移除引用角标，如 [1]、[1, 2]、【1】
  text = text.replace(/\[[0-9,\s]+\]/g, '').replace(/【[0-9,\s]+】/g, '')

  // 图片与链接：保留可读标签，剥离 URL
  text = text.replace(/!\[([^\]]*)\]\([^)]*\)/g, (_, alt: string) => (alt.trim() ? alt.trim() : ''))
  text = text.replace(/\[([^\]]+)\]\((?:[^()\n]+|\([^)]*\))*\)/g, '$1')
  text = text.replace(/https?:\/\/[^\s)<>]+/gi, '')

  // 清理表格分隔行与块级前缀（标题 #、引用 >、分割线、列表符号）
  const lines = text.split('\n')
  const cleanedLines: string[] = []
  for (const line of lines) {
    if (/^\s*\|?(?:\s*:?-{3,}:?\s*\|)+\s*:?-{3,}:?\s*\|?\s*$/.test(line)) {
      continue
    }
    if (/^\s*([-*_])(?:\s*\1){2,}\s*$/.test(line)) {
      continue
    }
    let nextLine = line
      .replace(/^\s{0,3}#{1,6}\s+/, '')
      .replace(/^\s*(?:>\s?)+/, '')
      .replace(/^\s*(?:[-*+]\s+(?:\[[ xX]\]\s+)?|\d+\.\s+)/, '')
    if (nextLine.includes('|')) {
      nextLine = nextLine.replace(/\|+/g, '，').replace(/^，+|，+$/g, '')
    }
    if (nextLine.trim()) {
      cleanedLines.push(nextLine.trim())
    }
  }

  text = cleanedLines.join('\n')

  // 剥离行内反引号、加粗斜体、删除线、HTML 简单标签
  text = text
    .replace(/`([^`]*)`/g, '$1')
    .replace(/~~([^~]+)~~/g, '$1')
    .replace(/(\*\*|__)(.*?)\1/g, '$2')
    .replace(/([*_])(?=\S)(.*?)(?<=\S)\1/g, '$2')
    .replace(/[*_`~]/g, '')
    .replace(/<\/?[a-zA-Z][^>]*>/g, '')

  // 规范化空白与标点周边空格
  text = text
    .replace(/[ \t\f\v]+/g, ' ')
    .replace(/\n+/g, ' ')
    .replace(/\s+([，。！？；：、,.!?;:])/g, '$1')
    .replace(/([，。！？；：、])\s+/g, '$1')
    .trim()

  return text
}

/**
 * 将 Markdown 回复正文清洗为自然适合 TTS 朗读的口语化文本：
 * - 跳过围栏代码块与 Mermaid 图表并替换为极短自然提示；
 * - 剥离标题/粗斜体/反引号/链接 URL/引用角标 [1]。
 */
export function sanitizeTextForSpeech(raw: string): string {
  if (!raw) return ''
  const normalized = raw.replace(/\r\n?/g, '\n')
  const parts: string[] = []
  let textAccum = ''
  let inFence = false
  let fenceChar = ''
  let fenceLen = 0
  let fenceIsMermaid = false

  const lines = normalized.split('\n')
  for (const line of lines) {
    if (!inFence) {
      const openMatch = line.match(FENCE_OPEN_RE)
      if (openMatch) {
        if (textAccum.trim()) {
          const cleaned = stripMarkdownFragment(textAccum)
          if (cleaned) parts.push(cleaned)
          textAccum = ''
        }
        fenceChar = openMatch[1][0]
        fenceLen = openMatch[1].length
        fenceIsMermaid = /^mermaid\b/i.test(openMatch[2].trim())
        inFence = true
        continue
      }
      textAccum += `${line}\n`
    } else {
      const trimmed = line.trim()
      const closeRe = new RegExp(`^${fenceChar}{${fenceLen},}\\s*$`)
      if (closeRe.test(trimmed)) {
        parts.push(fenceIsMermaid ? MERMAID_BLOCK_SPEECH_HINT : CODE_BLOCK_SPEECH_HINT)
        inFence = false
        fenceChar = ''
        fenceLen = 0
        fenceIsMermaid = false
      }
    }
  }

  if (inFence) {
    parts.push(fenceIsMermaid ? MERMAID_BLOCK_SPEECH_HINT : CODE_BLOCK_SPEECH_HINT)
  } else if (textAccum.trim()) {
    const cleaned = stripMarkdownFragment(textAccum)
    if (cleaned) parts.push(cleaned)
  }

  return parts.join(' ').replace(/\s+/g, ' ').trim()
}

export interface SpeechSentenceSplitterOptions {
  minLength?: number
  maxLength?: number
  firstChunkMaxLength?: number
  firstChunkSoftBreak?: boolean
}

export interface SpeechSegment {
  raw: string
  speech: string
}

export interface SpeechSentenceSplitter {
  push: (delta: string) => string[]
  flush: () => string[]
  pushWithRaw: (delta: string) => SpeechSegment[]
  flushWithRaw: () => SpeechSegment[]
  reset: () => void
}

function findSentenceSplitIndex(
  buf: string,
  minLength: number,
  maxLength: number,
  allowSoftBreakEarly = false,
): number {
  const cleanLen = stripMarkdownFragment(buf).length
  if (cleanLen === 0) return -1

  // 扫描真实句末停顿点（避开小数点与文件后缀如 3.14 / App.vue）
  for (let i = 0; i < buf.length; i++) {
    const ch = buf[i]
    const prev = i > 0 ? buf[i - 1] : ''
    const next = i + 1 < buf.length ? buf[i + 1] : ''

    const isZhBreak = ch === '。' || ch === '！' || ch === '？' || ch === '；'
    const isEnBreak =
      (ch === '!' || ch === '?' || ch === ';') &&
      (!next || /[\s"'”）)\]]/.test(next))
    const isPeriodBreak =
      ch === '.' &&
      !/\d/.test(prev) &&
      !/[A-Za-z0-9]/.test(next) &&
      (!next || /[\s"'”）)\]\u4e00-\u9fa5]/.test(next))
    const isNewlineBreak = ch === '\n'
    const isEarlySoftBreak =
      allowSoftBreakEarly &&
      (ch === '，' || ch === '、' || ch === '：' || ch === ',' || ch === ':') &&
      !(/\d/.test(prev) && /\d/.test(next)) &&
      next !== '/'

    if (isZhBreak || isEnBreak || isPeriodBreak || isNewlineBreak || isEarlySoftBreak) {
      const candidate = stripMarkdownFragment(buf.slice(0, i + 1))
      if (!candidate) return i + 1
      if (candidate.length >= minLength || isNewlineBreak) {
        return i + 1
      }
    }
  }

  // 超长无句末标点时，优先退化为逗号/顿号/冒号软切分
  if (cleanLen >= maxLength) {
    let lastSoftBreak = -1
    for (let i = 0; i < buf.length; i++) {
      const ch = buf[i]
      if (ch === '，' || ch === '、' || ch === '：' || ch === ',' || ch === ':') {
        const candidateLen = stripMarkdownFragment(buf.slice(0, i + 1)).length
        if (candidateLen >= minLength && candidateLen <= maxLength) {
          lastSoftBreak = i + 1
        }
      }
    }
    if (lastSoftBreak > 0) return lastSoftBreak

    // 全无标点时在尾部兜底硬切
    return Math.min(buf.length, maxLength)
  }

  return -1
}

/**
 * 按播放进度 [0, 1] 安全截取 Markdown 片段，避免截断引用角标 [1]、链接与行内粗体/反引号造成闪烁。
 */
export function sliceMarkdownSafely(raw: string, progress01: number): string {
  if (!raw) return ''
  const progress = Number.isFinite(progress01) ? Math.max(0, Math.min(1, progress01)) : 1
  if (progress <= 0) return ''
  if (progress >= 1) return raw

  if (/^\s*(?:```|~~~)/.test(raw)) {
    return progress >= 0.35 ? raw : ''
  }

  let cut = Math.max(1, Math.min(raw.length, Math.round(raw.length * progress)))
  // 若落在 [1] / [text](url) 内部，温和回退到未闭合 [ 之前
  let head = raw.slice(0, cut)
  const lastOpenBracket = head.lastIndexOf('[')
  const lastCloseBracket = head.lastIndexOf(']')
  if (lastOpenBracket > lastCloseBracket && lastOpenBracket >= Math.max(0, cut - 24)) {
    cut = Math.max(0, lastOpenBracket)
    head = raw.slice(0, cut)
  } else {
    const linkOpen = head.lastIndexOf('](')
    const linkClose = head.lastIndexOf(')')
    if (linkOpen > linkClose && linkOpen >= Math.max(0, cut - 48)) {
      const titleBracket = head.lastIndexOf('[', linkOpen)
      cut = Math.max(0, titleBracket >= 0 ? titleBracket : linkOpen)
      head = raw.slice(0, cut)
    }
  }

  // 若恰好切掉一半 ** 加粗标记，补全或退回 1 字符
  if (head.endsWith('*') && !head.endsWith('**') && raw[cut] === '*') {
    head = head.slice(0, -1)
  }
  const boldMarkers = head.match(/\*\*/g)?.length ?? 0
  if (boldMarkers % 2 === 1) {
    if (head.endsWith('**')) {
      head = head.slice(0, -2)
    } else {
      head += '**'
    }
  }
  const inlineCodeCount = head.match(/`/g)?.length ?? 0
  if (inlineCodeCount % 2 === 1) {
    if (head.endsWith('`')) {
      head = head.slice(0, -1)
    } else {
      head += '`'
    }
  }

  return head
}

/**
 * 面向 SSE delta 流的多 chunk 增量句切分器：
 * - 跨 chunk 追踪围栏代码块，未闭合前不抢读代码；
 * - 支持首句短语优先切分以提前发起首句 TTS，并保留对应 raw Markdown 片段。
 */
export function createSpeechSentenceSplitter(
  options: SpeechSentenceSplitterOptions = {},
): SpeechSentenceSplitter {
  const minLength = Math.max(2, options.minLength ?? 8)
  const maxLength = Math.max(minLength + 10, options.maxLength ?? 90)
  const firstChunkMaxLength = options.firstChunkMaxLength ? Math.max(minLength + 4, options.firstChunkMaxLength) : maxLength
  const firstChunkSoftBreak = Boolean(options.firstChunkSoftBreak)

  let pendingLine = ''
  let speechBuffer = ''
  let leadingIgnoredRaw = ''
  let fenceRaw = ''
  let inFence = false
  let fenceChar = ''
  let fenceLen = 0
  let fenceIsMermaid = false
  let emittedCount = 0

  function pushSegment(out: SpeechSegment[], rawSlice: string, speechText: string) {
    emittedCount += 1
    const fullRaw = leadingIgnoredRaw ? `${leadingIgnoredRaw}${rawSlice}` : rawSlice
    leadingIgnoredRaw = ''
    out.push({ raw: fullRaw, speech: speechText })
  }

  function drainSpeechBuffer(forceAll: boolean): SpeechSegment[] {
    const out: SpeechSegment[] = []
    if (!forceAll) {
      while (speechBuffer) {
        const isFirst = emittedCount === 0
        const splitIdx = findSentenceSplitIndex(
          speechBuffer,
          minLength,
          isFirst ? firstChunkMaxLength : maxLength,
          isFirst && firstChunkSoftBreak,
        )
        if (splitIdx <= 0) break
        const slice = speechBuffer.slice(0, splitIdx)
        speechBuffer = speechBuffer.slice(splitIdx)
        const cleaned = stripMarkdownFragment(slice)
        if (cleaned) {
          pushSegment(out, slice, cleaned)
        } else if (out.length) {
          out[out.length - 1].raw += slice
        } else {
          leadingIgnoredRaw += slice
        }
      }
      return out
    }
    if (speechBuffer) {
      const cleaned = stripMarkdownFragment(speechBuffer)
      if (cleaned) {
        pushSegment(out, speechBuffer, cleaned)
      } else if (out.length) {
        out[out.length - 1].raw += speechBuffer
      } else {
        leadingIgnoredRaw += speechBuffer
      }
    }
    speechBuffer = ''
    return out
  }

  function consumeCompletedLine(line: string, out: SpeechSegment[]) {
    if (!inFence) {
      const openMatch = line.match(FENCE_OPEN_RE)
      if (openMatch) {
        out.push(...drainSpeechBuffer(true))
        fenceChar = openMatch[1][0]
        fenceLen = openMatch[1].length
        fenceIsMermaid = /^mermaid\b/i.test(openMatch[2].trim())
        fenceRaw = `${line}\n`
        inFence = true
        return
      }
      speechBuffer += `${line}\n`
      out.push(...drainSpeechBuffer(false))
    } else {
      fenceRaw += `${line}\n`
      const trimmed = line.trim()
      const closeRe = new RegExp(`^${fenceChar}{${fenceLen},}\\s*$`)
      if (closeRe.test(trimmed)) {
        pushSegment(out, fenceRaw, fenceIsMermaid ? MERMAID_BLOCK_SPEECH_HINT : CODE_BLOCK_SPEECH_HINT)
        fenceRaw = ''
        inFence = false
        fenceChar = ''
        fenceLen = 0
        fenceIsMermaid = false
      }
    }
  }

  function pushWithRaw(delta: string): SpeechSegment[] {
    if (!delta) return []
    const out: SpeechSegment[] = []
    pendingLine += delta.replace(/\r\n?/g, '\n')

    let nlIdx = pendingLine.indexOf('\n')
    while (nlIdx >= 0) {
      const line = pendingLine.slice(0, nlIdx)
      pendingLine = pendingLine.slice(nlIdx + 1)
      consumeCompletedLine(line, out)
      nlIdx = pendingLine.indexOf('\n')
    }

    // 若当前行尚未换行，且不在围栏中，且非围栏起始符号前缀，可即时按标点或超长边界切分
    if (!inFence && pendingLine) {
      const maybeOpeningFence = /^ {0,3}(?:`{1,}|~{1,})/.test(pendingLine)
      if (!maybeOpeningFence) {
        speechBuffer += pendingLine
        pendingLine = ''
        out.push(...drainSpeechBuffer(false))
      }
    }

    return out
  }

  function flushWithRaw(): SpeechSegment[] {
    const out: SpeechSegment[] = []
    if (pendingLine) {
      const remaining = pendingLine
      pendingLine = ''
      consumeCompletedLine(remaining, out)
    }
    if (inFence) {
      pushSegment(out, fenceRaw, fenceIsMermaid ? MERMAID_BLOCK_SPEECH_HINT : CODE_BLOCK_SPEECH_HINT)
      fenceRaw = ''
      inFence = false
      fenceChar = ''
      fenceLen = 0
      fenceIsMermaid = false
    }
    out.push(...drainSpeechBuffer(true))
    if (leadingIgnoredRaw && out.length) {
      out[out.length - 1].raw += leadingIgnoredRaw
      leadingIgnoredRaw = ''
    }
    return out
  }

  return {
    pushWithRaw,
    flushWithRaw,
    push(delta: string): string[] {
      return pushWithRaw(delta).map(seg => seg.speech)
    },
    flush(): string[] {
      return flushWithRaw().map(seg => seg.speech)
    },
    reset(): void {
      pendingLine = ''
      speechBuffer = ''
      leadingIgnoredRaw = ''
      fenceRaw = ''
      inFence = false
      fenceChar = ''
      fenceLen = 0
      fenceIsMermaid = false
      emittedCount = 0
    },
  }
}
