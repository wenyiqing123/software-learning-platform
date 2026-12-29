import type { StudentUnresolvedQuestion } from '../../api/types'

/**
 * 计算未读教师答复数量，并将最新工单按 ID 幂等合并进当前列表。
 */
export function countUnreadTeacherReplies(items: StudentUnresolvedQuestion[]): number {
  return items.filter(q => q.status === 'RESOLVED' && !q.studentRead).length
}

export function upsertUnresolvedQuestionItem(
  list: StudentUnresolvedQuestion[],
  item: StudentUnresolvedQuestion,
): StudentUnresolvedQuestion[] {
  const existingIdx = list.findIndex(q => q.id === item.id)
  if (existingIdx >= 0) {
    return list.map(q => (q.id === item.id ? item : q))
  }
  return [item, ...list]
}
