import type { TutorChatMessage } from './tutorChat'

/**
 * 将当前 AI 助教会话整理为可归档的 UTF-8 Markdown 复习记录：
 * - 保留学生提问、助教回复、关联知识图谱三元组依据与符号证据忠实度（规则代理）摘要；
 * - 严禁写入任何后台系统提示词或原始凭据。
 */
export function buildTutorConversationMarkdown(
  title: string,
  messages: TutorChatMessage[],
  exportedAt: Date = new Date(),
): string {
  const safeTitle = (title || '').trim() || 'AI 学习助教对话'
  const stamp = exportedAt.toISOString().slice(0, 16).replace('T', ' ')
  const lines: string[] = [
    `# ${safeTitle}`,
    '',
    `- 导出时间：${stamp}`,
    `- 消息条数：${messages.length} 条`,
    '- 说明：图谱依据与符号证据忠实度（规则代理）仅用于复习溯源，重要结论请对照课程讲义核对。',
    '',
  ]

  if (!messages.length) {
    lines.push('_当前会话暂无对话内容。_', '')
    return lines.join('\n')
  }

  messages.forEach((msg, index) => {
    const isUser = msg.role === 'user'
    const roleLabel = isUser ? '学生提问' : 'AI 助教回复'
    lines.push(`## ${index + 1}. ${roleLabel}`, '')
    lines.push((msg.content || '').trim() || '_（空内容）_', '')

    const primaryResult = !isUser ? msg.metadata?.results?.[0] : undefined
    const triples = primaryResult?.triples
    if (Array.isArray(triples) && triples.length > 0) {
      lines.push('**关联知识图谱证据：**', '')
      for (const t of triples.slice(0, 8)) {
        if (t?.subject && t?.predicate && t?.object) {
          lines.push(`- ${t.subject} — ${t.predicate} — ${t.object}`)
        }
      }
      lines.push('')
    }

    const audit = primaryResult?.faithfulnessAudit
    if (audit && typeof audit === 'object') {
      const pct = (v?: number | null) =>
        typeof v === 'number' && Number.isFinite(v) ? `${Math.round(v * 100)}%` : '—'
      lines.push(
        `> 符号证据忠实度（规则代理）：支持率 ${pct(audit.symbolicEntailment)} ｜ 净忠实度 ${pct(audit.netFidelity)} ｜ 三元组覆盖 ${pct(audit.tripleCoverage)}`,
        '',
      )
    }
  })

  return lines.join('\n')
}
