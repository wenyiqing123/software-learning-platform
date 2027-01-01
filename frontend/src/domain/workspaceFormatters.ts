export interface WorkspaceCsvGrid {
  headers: string[]
  rows: string[][]
  totalDataRows: number
  truncated: boolean
}

export type LocalSplitDiffRow =
  | { id: string; kind: 'hunk'; text: string }
  | {
      id: string
      kind: 'pair'
      leftNo: number | null
      leftText: string
      leftKind: 'del' | 'ctx' | 'empty'
      rightNo: number | null
      rightText: string
      rightKind: 'add' | 'ctx' | 'empty'
    }

export interface UnifiedDiffLine {
  kind: 'hunk' | 'meta' | 'add' | 'del' | 'ctx'
  text: string
}

export function formatWorkspaceFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  return `${(bytes / 1024).toFixed(1)} KB`
}

export function parseWorkspaceCsvGrid(content: string, maxLines = 60): WorkspaceCsvGrid {
  const lines = content.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
  if (!lines.length) {
    return { headers: [], rows: [], totalDataRows: 0, truncated: false }
  }
  const parseRow = (line: string) => {
    const out: string[] = []
    let cur = ''
    let inQuotes = false
    for (let i = 0; i < line.length; i++) {
      const ch = line[i]
      if (ch === '"') {
        if (inQuotes && line[i + 1] === '"') {
          cur += '"'
          i++
        } else {
          inQuotes = !inQuotes
        }
      } else if (ch === ',' && !inQuotes) {
        out.push(cur.trim())
        cur = ''
      } else {
        cur += ch
      }
    }
    out.push(cur.trim())
    return out
  }
  const parsed = lines.slice(0, maxLines).map(parseRow)
  const totalDataRows = Math.max(0, lines.length - 1)
  return {
    headers: parsed[0] || [],
    rows: parsed.slice(1),
    totalDataRows,
    truncated: lines.length > maxLines,
  }
}

export function buildLocalSplitDiffRows(lines: UnifiedDiffLine[]): LocalSplitDiffRow[] {
  if (!lines.length) return []
  const rows: LocalSplitDiffRow[] = []
  let oldNo = 1
  let newNo = 1
  let delBuf: string[] = []
  let addBuf: string[] = []
  let pairIdx = 0

  const flushBuffers = () => {
    const count = Math.max(delBuf.length, addBuf.length)
    for (let i = 0; i < count; i++) {
      const hasLeft = i < delBuf.length
      const hasRight = i < addBuf.length
      rows.push({
        id: `p-${pairIdx++}`,
        kind: 'pair',
        leftNo: hasLeft ? oldNo++ : null,
        leftText: hasLeft ? delBuf[i] : '',
        leftKind: hasLeft ? 'del' : 'empty',
        rightNo: hasRight ? newNo++ : null,
        rightText: hasRight ? addBuf[i] : '',
        rightKind: hasRight ? 'add' : 'empty',
      })
    }
    delBuf = []
    addBuf = []
  }

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]
    if (line.kind === 'meta') continue
    if (line.kind === 'hunk') {
      flushBuffers()
      const m = /@@\s*-(\d+)(?:,\d+)?\s+\+(\d+)(?:,\d+)?\s*@@/.exec(line.text)
      if (m) {
        oldNo = Math.max(1, Number(m[1]))
        newNo = Math.max(1, Number(m[2]))
      }
      rows.push({ id: `h-${i}`, kind: 'hunk', text: line.text })
    } else if (line.kind === 'del') {
      delBuf.push(line.text.startsWith('-') ? line.text.slice(1) : line.text)
    } else if (line.kind === 'add') {
      addBuf.push(line.text.startsWith('+') ? line.text.slice(1) : line.text)
    } else {
      flushBuffers()
      const text = line.text.startsWith(' ') ? line.text.slice(1) : line.text
      rows.push({
        id: `p-${pairIdx++}`,
        kind: 'pair',
        leftNo: oldNo++,
        leftText: text,
        leftKind: 'ctx',
        rightNo: newNo++,
        rightText: text,
        rightKind: 'ctx',
      })
    }
  }
  flushBuffers()
  return rows
}
