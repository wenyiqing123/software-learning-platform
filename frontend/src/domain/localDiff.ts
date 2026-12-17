/**
 * 纯前端确定性行级 Unified Diff 计算与写前内容安全校验工具。
 * 大文本保护与行匹配策略与后端 WorkspaceDiffGenerator 对齐。
 */

export type LocalDiffLineKind = 'meta' | 'hunk' | 'add' | 'del' | 'ctx'

export interface LocalDiffLine {
  id: number
  kind: LocalDiffLineKind
  text: string
}

export interface LocalDiffResult {
  changed: boolean
  addedLines: number
  removedLines: number
  diffText: string
  lines: LocalDiffLine[]
  degraded: boolean
}

export interface ComputeUnifiedDiffOptions {
  oldLabel?: string
  newLabel?: string
  contextLines?: number
  maxLcsCells?: number
}

const DEFAULT_MAX_LCS_CELLS = 180_000

const PROMPT_LEAK_MARKERS = [
  ['GROUNDED', '_ANSWER_', 'V', '3'].join(''),
  ['EVIDENCE', '_SELECTION_', 'V', '1'].join(''),
  '每条答案必须明确包含对应三元组',
]

export function containsDisallowedSecretPattern(content: string): boolean {
  const raw = String(content || '')
  if (!raw) return false
  if (raw.includes('\u0000')) return true
  return PROMPT_LEAK_MARKERS.some(marker => raw.includes(marker))
}

function splitLinesNormalized(text: string): string[] {
  if (!text) return []
  return text.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n')
}

interface DiffOp {
  type: 'ctx' | 'add' | 'del'
  text: string
  oldLineNo: number
  newLineNo: number
}

function computeLcsOps(a: string[], b: string[]): DiffOp[] {
  const m = a.length
  const n = b.length
  const dp: Uint32Array[] = Array.from({ length: m + 1 }, () => new Uint32Array(n + 1))

  for (let i = m - 1; i >= 0; i--) {
    const row = dp[i]
    const nextRow = dp[i + 1]
    for (let j = n - 1; j >= 0; j--) {
      if (a[i] === b[j]) {
        row[j] = nextRow[j + 1] + 1
      } else {
        row[j] = nextRow[j] >= row[j + 1] ? nextRow[j] : row[j + 1]
      }
    }
  }

  const ops: DiffOp[] = []
  let i = 0
  let j = 0
  while (i < m && j < n) {
    if (a[i] === b[j]) {
      ops.push({ type: 'ctx', text: a[i], oldLineNo: i + 1, newLineNo: j + 1 })
      i++
      j++
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      ops.push({ type: 'del', text: a[i], oldLineNo: i + 1, newLineNo: j + 1 })
      i++
    } else {
      ops.push({ type: 'add', text: b[j], oldLineNo: i + 1, newLineNo: j + 1 })
      j++
    }
  }
  while (i < m) {
    ops.push({ type: 'del', text: a[i], oldLineNo: i + 1, newLineNo: j + 1 })
    i++
  }
  while (j < n) {
    ops.push({ type: 'add', text: b[j], oldLineNo: i + 1, newLineNo: j + 1 })
    j++
  }
  return ops
}

function computePrefixSuffixDegradedOps(a: string[], b: string[]): DiffOp[] {
  let prefix = 0
  const minLen = Math.min(a.length, b.length)
  while (prefix < minLen && a[prefix] === b[prefix]) {
    prefix++
  }
  let suffix = 0
  while (suffix < minLen - prefix && a[a.length - 1 - suffix] === b[b.length - 1 - suffix]) {
    suffix++
  }
  const ops: DiffOp[] = []
  for (let i = 0; i < prefix; i++) {
    ops.push({ type: 'ctx', text: a[i], oldLineNo: i + 1, newLineNo: i + 1 })
  }
  for (let i = prefix; i < a.length - suffix; i++) {
    ops.push({ type: 'del', text: a[i], oldLineNo: i + 1, newLineNo: prefix + 1 })
  }
  for (let j = prefix; j < b.length - suffix; j++) {
    ops.push({ type: 'add', text: b[j], oldLineNo: a.length - suffix + 1, newLineNo: j + 1 })
  }
  for (let k = 0; k < suffix; k++) {
    const oldIdx = a.length - suffix + k
    const newIdx = b.length - suffix + k
    ops.push({ type: 'ctx', text: a[oldIdx], oldLineNo: oldIdx + 1, newLineNo: newIdx + 1 })
  }
  return ops
}

export function computeUnifiedDiff(
  beforeText: string,
  afterText: string,
  options: ComputeUnifiedDiffOptions = {},
): LocalDiffResult {
  const normalizedBefore = String(beforeText || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')
  const normalizedAfter = String(afterText || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')
  const oldLabel = options.oldLabel || 'local-original'
  const newLabel = options.newLabel || 'ai-suggested'
  const contextLines = Math.max(1, Math.min(6, options.contextLines ?? 2))
  const maxLcsCells = Math.max(10_000, options.maxLcsCells ?? DEFAULT_MAX_LCS_CELLS)

  if (normalizedBefore === normalizedAfter) {
    return {
      changed: false,
      addedLines: 0,
      removedLines: 0,
      diffText: '',
      lines: [],
      degraded: false,
    }
  }

  const oldLines = splitLinesNormalized(normalizedBefore)
  const newLines = splitLinesNormalized(normalizedAfter)
  const degraded = oldLines.length * newLines.length > maxLcsCells
  const ops = degraded ? computePrefixSuffixDegradedOps(oldLines, newLines) : computeLcsOps(oldLines, newLines)

  const addedLines = ops.filter(op => op.type === 'add').length
  const removedLines = ops.filter(op => op.type === 'del').length

  const keepMask = new Array<boolean>(ops.length).fill(false)
  for (let idx = 0; idx < ops.length; idx++) {
    if (ops[idx].type !== 'ctx') {
      const start = Math.max(0, idx - contextLines)
      const end = Math.min(ops.length - 1, idx + contextLines)
      for (let k = start; k <= end; k++) {
        keepMask[k] = true
      }
    }
  }

  const rawLines: { kind: LocalDiffLineKind; text: string }[] = [
    { kind: 'meta', text: `--- ${oldLabel}` },
    { kind: 'meta', text: `+++ ${newLabel}` },
  ]

  let cursor = 0
  while (cursor < ops.length) {
    if (!keepMask[cursor]) {
      cursor++
      continue
    }
    const hunkStart = cursor
    while (cursor < ops.length && keepMask[cursor]) {
      cursor++
    }
    const slice = ops.slice(hunkStart, cursor)
    const oldStart = slice[0].oldLineNo
    const newStart = slice[0].newLineNo
    const oldCount = slice.filter(item => item.type !== 'add').length
    const newCount = slice.filter(item => item.type !== 'del').length
    rawLines.push({
      kind: 'hunk',
      text: `@@ -${oldStart},${oldCount} +${newStart},${newCount} @@${degraded ? ' [大文件简化比对]' : ''}`,
    })
    for (const item of slice) {
      if (item.type === 'add') {
        rawLines.push({ kind: 'add', text: `+ ${item.text}` })
      } else if (item.type === 'del') {
        rawLines.push({ kind: 'del', text: `- ${item.text}` })
      } else {
        rawLines.push({ kind: 'ctx', text: `  ${item.text}` })
      }
    }
  }

  const lines: LocalDiffLine[] = rawLines.map((line, idx) => ({
    id: idx,
    kind: line.kind,
    text: line.text,
  }))

  return {
    changed: addedLines > 0 || removedLines > 0,
    addedLines,
    removedLines,
    diffText: lines.map(line => line.text).join('\n'),
    lines,
    degraded,
  }
}

export async function computeContentSha256(content: string): Promise<string> {
  const input = String(content || '')
  if (typeof globalThis.crypto?.subtle?.digest === 'function') {
    try {
      const encoded = new TextEncoder().encode(input)
      const digest = await globalThis.crypto.subtle.digest('SHA-256', encoded)
      return Array.from(new Uint8Array(digest))
        .map(b => b.toString(16).padStart(2, '0'))
        .join('')
    } catch {
      // 安全降级到确定性轻量哈希
    }
  }
  let h1 = 0x811c9dc5
  let h2 = 0x9e3779b9
  for (let i = 0; i < input.length; i++) {
    const c = input.charCodeAt(i)
    h1 ^= c
    h1 = Math.imul(h1, 0x01000193)
    h2 ^= (c + i)
    h2 = Math.imul(h2, 0x85ebca6b)
  }
  return `${(h1 >>> 0).toString(16).padStart(8, '0')}${(h2 >>> 0).toString(16).padStart(8, '0')}`
}
