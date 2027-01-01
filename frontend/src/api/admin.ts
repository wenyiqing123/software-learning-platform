import type { AxiosProgressEvent } from 'axios'
import { SseDecoder } from '../domain/sse'
import { api, extractApiErrorDetail, refreshAccessToken } from './http'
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
  GoldenEvalEnvelope,
  MisconceptionOverlayResponse,
  SimulacraEnvelope,
  PptPipelineCommitOutcome,
  PptPipelineCommitRequest,
  PptPipelineJobSummary,
  PptPipelineJobView,
  QuestionCalibrationItem,
  TeacherQaDraftRequest,
  TeacherQaDraftResponse,
  TeacherQaExtractRequest,
  TeacherQaExtractResponse,
  TeacherQaGraphUpsertRequest,
  TeacherQaGraphUpsertResponse,
  UnresolvedQuestionStatus,
  GenerateVariantDraftsRequest,
  VariantQuestionDraftResponse,
} from './types'

export const adminExperimentTasks = () => api.get<ExperimentTask[]>('/admin/experiment-tasks').then((r) => r.data)
export const createAdminExperimentTask = (payload: { title: string; description: string; experimentType: 'METHODS' | 'QWEN_MATRIX' | 'KG_LITERATURE'; question: string; referenceAnswer: string; expectedEntities: string[]; includeAblations: boolean }) => api.post<ExperimentTask>('/admin/experiment-tasks', payload).then((r) => r.data)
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

export const extractTeacherQaTriples = (payload: TeacherQaExtractRequest) =>
  api.post<TeacherQaExtractResponse>('/ai/admin/teacher-qa-graph/extract', payload, { timeout: 90_000 }).then((r) => r.data)

export const draftTeacherQaReply = (payload: TeacherQaDraftRequest) =>
  api.post<TeacherQaDraftResponse>('/ai/admin/teacher-qa-graph/draft-reply', payload, { timeout: 65_000 }).then((r) => r.data)

export const generateVariantQuestionDrafts = (payload: GenerateVariantDraftsRequest) =>
  api.post<VariantQuestionDraftResponse>('/ai/admin/question-bank/generate-drafts', payload, { timeout: 65_000 }).then((r) => r.data)

export const upsertTeacherQaTriples = (id: number, payload: TeacherQaGraphUpsertRequest) =>
  api.post<TeacherQaGraphUpsertResponse>(`/admin/unresolved-questions/${id}/graph-upsert`, payload).then((r) => r.data)

export const fetchAgentObservabilityOverview = (limit = 30) =>
  api.get<AgentObservabilityOverview>('/ai/admin/agent-observability/overview', {
    params: { limit },
  }).then((r) => r.data)

export const fetchLatestGoldenEval = () =>
  api.get<GoldenEvalEnvelope>('/ai/admin/agent-observability/golden-eval/latest').then((r) => r.data)

export const runGoldenEval = () =>
  api.post<GoldenEvalEnvelope>('/ai/admin/agent-observability/golden-eval/run').then((r) => r.data)

export const fetchLatestSimulacra = () =>
  api.get<SimulacraEnvelope>('/ai/admin/agent-observability/simulacra/latest').then((r) => r.data)

export const runSimulacraSimulation = () =>
  api.post<SimulacraEnvelope>('/ai/admin/agent-observability/simulacra/run').then((r) => r.data)

export async function createPptPipelineJob(formData: FormData): Promise<PptPipelineJobSummary> {
  const sendRequest = () => {
    const token = typeof localStorage !== 'undefined' ? (localStorage.getItem('slp-access-token') || '') : ''
    const headers: Record<string, string> = {}
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
    return fetch('/api/ai/admin/ppt-pipeline/jobs', {
      method: 'POST',
      headers,
      body: formData,
    })
  }

  let response = await sendRequest()
  if (response.status === 401) {
    await refreshAccessToken()
    response = await sendRequest()
  }
  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    throw new Error(extractApiErrorDetail(payload, `PPT 建课任务创建失败 (${response.status})`))
  }
  return payload as PptPipelineJobSummary
}

export const listPptPipelineJobs = () =>
  api.get<PptPipelineJobSummary[]>('/ai/admin/ppt-pipeline/jobs').then((r) => r.data)

export const getPptPipelineJob = (jobId: string) =>
  api.get<PptPipelineJobView>(`/ai/admin/ppt-pipeline/jobs/${encodeURIComponent(jobId)}`).then((r) => r.data)

export const commitPptPipelineJob = (jobId: string, payload: PptPipelineCommitRequest) =>
  api.post<PptPipelineCommitOutcome>(
    `/ai/admin/ppt-pipeline/jobs/${encodeURIComponent(jobId)}/commit`,
    payload,
    { timeout: 90_000 },
  ).then((r) => r.data)

export const cancelPptPipelineJob = (jobId: string) =>
  api.delete<{ jobId: string; cancelled: boolean }>(`/ai/admin/ppt-pipeline/jobs/${encodeURIComponent(jobId)}`).then((r) => r.data)

export const exportPptPipelinePendingTriples = (jobId: string, format: 'json' | 'csv' = 'json') =>
  api.get(`/ai/admin/ppt-pipeline/jobs/${encodeURIComponent(jobId)}/pending-triples/export`, {
    params: { format },
    responseType: 'blob',
  }).then((r) => r.data as Blob)

export async function streamPptPipelineJob(
  jobId: string,
  onEvent: (eventName: string, job: PptPipelineJobView) => void,
  signal?: AbortSignal,
): Promise<PptPipelineJobView | null> {
  const url = `/api/ai/admin/ppt-pipeline/jobs/${encodeURIComponent(jobId)}/stream`
  const request = () => fetch(url, {
    method: 'GET',
    signal,
    headers: {
      Authorization: 'Bearer ' + (typeof localStorage !== 'undefined' ? (localStorage.getItem('slp-access-token') || '') : ''),
      Accept: 'text/event-stream',
    },
  })

  let response = await request()
  if (response.status === 401) {
    await refreshAccessToken()
    response = await request()
  }
  if (!response.ok || !response.body) {
    const errPayload = await response.json().catch(() => ({}))
    throw new Error(extractApiErrorDetail(errPayload, `PPT 任务流连接失败 (${response.status})`))
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let lastJob: PptPipelineJobView | null = null
  const parser = new SseDecoder(({ event, data }) => {
    if (event === 'heartbeat') return
    try {
      const parsed = JSON.parse(data) as PptPipelineJobView
      if (parsed && typeof parsed === 'object' && 'jobId' in parsed) {
        lastJob = parsed
        onEvent(event, parsed)
      }
    } catch {
      // 忽略非 JSON 心跳或注释行
    }
  })

  try {
    while (true) {
      const { value, done } = await reader.read()
      parser.push(decoder.decode(value || new Uint8Array(), { stream: !done }))
      if (done) break
    }
    parser.finish()
  } finally {
    await reader.cancel().catch(() => {})
    reader.releaseLock()
  }
  return lastJob
}

export const getMisconceptionOverlay = (params?: { days?: number; courseId?: number }) =>
  api.get<MisconceptionOverlayResponse>('/admin/teaching-dashboard/misconception-overlay', { params }).then((r) => r.data)

export const fetchQuestionBankCalibration = (courseId?: number) =>
  api.get<QuestionCalibrationItem[]>('/admin/question-bank/calibration', {
    params: courseId ? { courseId } : undefined,
  }).then((r) => r.data)

export const applyQuestionBankCalibration = (questionId: number) =>
  api.post<QuestionCalibrationItem>(`/admin/question-bank/calibration/${questionId}/apply`).then((r) => r.data)

