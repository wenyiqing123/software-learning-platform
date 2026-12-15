import type { AxiosProgressEvent } from 'axios'
import { api } from './http'
import type {
  AdminExperimentAssignment,
  AdminUnresolvedQuestionItem,
  AdminUnresolvedQuestionSummary,
  AdminUserPage,
  AdminUserProfile,
  AdminUserSummary,
  AgentObservabilityOverview,
  CoverageAuditReport,
  ExperimentGroup,
  ExperimentTask,
  UnresolvedQuestionStatus,
} from './types'

export const adminExperimentTasks = () => api.get<ExperimentTask[]>('/admin/experiment-tasks').then((r) => r.data)
export const createAdminExperimentTask = (payload: { title: string; description: string; experimentType: 'METHODS' | 'QWEN_MATRIX'; question: string; referenceAnswer: string; expectedEntities: string[]; includeAblations: boolean }) => api.post<ExperimentTask>('/admin/experiment-tasks', payload).then((r) => r.data)
export const setAdminExperimentTaskStatus = (id: number, status: 'DRAFT' | 'OPEN' | 'CLOSED') => api.put<ExperimentTask>('/admin/experiment-tasks/' + id + '/status', { status }).then((r) => r.data)
export const listExperimentGroups = (taskId: number) => api.get<ExperimentGroup[]>('/admin/experiment-tasks/' + taskId + '/groups').then((r) => r.data)
export const listExperimentAssignments = (taskId: number) => api.get<AdminExperimentAssignment[]>('/admin/experiment-tasks/' + taskId + '/assignments').then((r) => r.data)
export const exportExperimentTasksCsv = (
  taskId?: number,
  onDownloadProgress?: (event: AxiosProgressEvent) => void,
) => api.get('/admin/experiment-tasks/export', {
  params: taskId ? { taskId } : undefined,
  responseType: 'blob',
  ...(onDownloadProgress ? { onDownloadProgress } : {}),
}).then((r) => r.data as Blob)
export const createExperimentGroup = (taskId: number, payload: { name: string; conditionKey: string; sortOrder?: number; taskOrder: 'A→B' | 'B→A' }) => api.post<ExperimentGroup>('/admin/experiment-tasks/' + taskId + '/groups', payload).then((r) => r.data)
export const assignExperimentGroup = (taskId: number, payload: { groupId: number; userIds: number[] }) => api.post<void>('/admin/experiment-tasks/' + taskId + '/assign', payload).then((r) => r.data)

export const listAdminUsers = (params?: { keyword?: string; role?: 'ALL' | 'STUDENT' | 'ADMIN'; enabled?: boolean; page?: number; size?: number }) =>
  api.get<AdminUserPage>('/admin/users', { params }).then((r) => r.data)

export const createAdminUser = (payload: { username: string; password: string; displayName: string; role: 'STUDENT' | 'ADMIN'; enabled?: boolean }) =>
  api.post<AdminUserSummary>('/admin/users', payload).then((r) => r.data)

export const updateAdminUser = (id: number, payload: { displayName: string; role: 'STUDENT' | 'ADMIN' }) =>
  api.put<AdminUserSummary>(`/admin/users/${id}`, payload).then((r) => r.data)

export const setAdminUserEnabled = (id: number, enabled: boolean) =>
  api.put<AdminUserSummary>(`/admin/users/${id}/enabled`, { enabled }).then((r) => r.data)

export const resetAdminUserPassword = (id: number, newPassword: string) =>
  api.put<void>(`/admin/users/${id}/password`, { newPassword }).then((r) => r.data)

export const revokeAdminUserTokens = (id: number) =>
  api.post<{ revokedCount: number }>(`/admin/users/${id}/revoke-tokens`).then((r) => r.data)

export const getAdminUserProfile = (id: number) =>
  api.get<AdminUserProfile>(`/admin/users/${id}/profile`).then((r) => r.data)

export const adminCoverageAudit = (courseId?: number) =>
  api.get<CoverageAuditReport>('/admin/content/coverage-audit', { params: courseId ? { courseId } : undefined }).then((r) => r.data)

function normalizeAdminUnresolved(item: AdminUnresolvedQuestionItem): AdminUnresolvedQuestionItem {
  const sess = item.sessionId ?? item.tutorSessionId ?? null
  const msg = item.messageId ?? item.tutorMessageId ?? null
  const teacher = item.teacherName ?? item.repliedByName ?? null
  return {
    ...item,
    sessionId: sess,
    tutorSessionId: sess,
    messageId: msg,
    tutorMessageId: msg,
    teacherName: teacher,
    repliedByName: teacher
  }
}

export const adminUnresolvedQuestions = (params?: { status?: 'ALL' | UnresolvedQuestionStatus; keyword?: string }) =>
  api.get<AdminUnresolvedQuestionSummary>('/admin/unresolved-questions', {
    params: {
      ...(params?.status && params.status !== 'ALL' ? { status: params.status } : {}),
      ...(params?.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
    },
  }).then((r) => ({ ...r.data, items: (r.data.items ?? []).map(normalizeAdminUnresolved) }))

export const replyAdminUnresolvedQuestion = (id: number, replyContent: string) =>
  api.post<AdminUnresolvedQuestionItem>(`/admin/unresolved-questions/${id}/reply`, { replyContent }).then((r) => normalizeAdminUnresolved(r.data))

export const fetchAgentObservabilityOverview = (limit = 30) =>
  api.get<AgentObservabilityOverview>('/ai/admin/agent-observability/overview', {
    params: { limit },
  }).then((r) => r.data)

