import { triggerMarkdownDownload } from './studyExport'
import { type TutorChatMessage } from './tutorChat'
import { buildTutorConversationMarkdown } from './tutorExport'

/**
 * 构建并触发当前 AI 学习助教会话的 Markdown 文件下载。
 */
export function exportTutorConversationMarkdown(
  title: string,
  messages: TutorChatMessage[],
  dateStamp: string = new Date().toISOString().slice(0, 10),
): boolean {
  if (!messages.length) return false
  const markdown = buildTutorConversationMarkdown(title || 'AI 学习助教对话', messages)
  triggerMarkdownDownload(`tutor-session-${dateStamp}.md`, markdown)
  return true
}
