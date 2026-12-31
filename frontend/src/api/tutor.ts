import { api, refreshAccessToken } from './http'
import { SseDecoder } from '../domain/sse'
import type {
  ApproveHitlPayload,
  CasePromptResponse,
  ClinicCasePublicView,
  ClinicEvaluateResponse,
  ConceptMapChallengeResponse,
  ConceptMapEvaluationResponse,
  ConceptMapStudentEdge,
  CounterfactualChallengeResponse,
  CounterfactualVerifyResponse,
  DebateTopicOption,
  DebateVerdictResponse,
  DialogueTrajectorySnapshot,
  EvaluateCaseResponse,
  FadedExampleGenerateResponse,
  FadedExampleVerifyResponse,
  MmdDiagnoseResponse,
  StartDebateResponse,
  EpisodicMemorySnapshot,
  FeynmanEvaluateRequest,
  FeynmanEvaluateResponse,
  FeynmanSessionResetResponse,
  FeynmanTuteeChallengeRequest,
  FeynmanTuteeChallengeResponse,
  FeynmanTuteeQuizRequest,
  FeynmanTuteeQuizResponse,
  FeynmanTuteeVerifyRequest,
  FeynmanTuteeVerifyResponse,
  HitlDecisionResponse,
  HitlProposalItem,
  JolCalibrationRequest,
  JolCalibrationResponse,
  LocalFileContextPayload,
  MemoryInteractionPayload,
  MemoryInteractionResponse,
  PedagogicalOverrideMode,
  RejectHitlPayload,
  ResumeRunRequest,
  RunCheckpointsResponse,
  SaveWorkspaceNotePayload,
  SaveWorkspaceNoteResponse,
  SteerRunReceipt,
  SteerRunRequest,
  StudentUnresolvedQuestion,
  SubmitUnresolvedQuestionRequest,
  TeacherQaFlashcardSeedResult,
  TeacherQaNoteSeedResult,
  TutorHintResult,
  UnresolvedQuestionStatus,
  UnresolvedTriageResult,
  WorkspaceFileListResponse,
} from './types'

export interface TutorSession { id: number; title: string; createdAt?: string; updatedAt?: string }

const AI_REQUEST_TIMEOUT_MS = 90_000

export const ask = (question: string, mode: string) =>
  api.post('/ai/ask', { question, mode }, { timeout: AI_REQUEST_TIMEOUT_MS }).then((r) => r.data)
export const evaluateFeynmanExplanation = (payload: FeynmanEvaluateRequest) =>
  api.post<FeynmanEvaluateResponse>('/ai/feynman/evaluate', payload, { timeout: AI_REQUEST_TIMEOUT_MS }).then((r) => r.data)
export const resetFeynmanSession = (sessionId: string) =>
  api.delete<FeynmanSessionResetResponse>(`/ai/feynman/sessions/${encodeURIComponent(sessionId)}`).then((r) => r.data)
export const startFeynmanTuteeChallenge = (payload: FeynmanTuteeChallengeRequest) =>
  api.post<FeynmanTuteeChallengeResponse>('/ai/feynman/tutee/challenge', payload, { timeout: AI_REQUEST_TIMEOUT_MS }).then((r) => r.data)
export const verifyFeynmanTuteeCritique = (payload: FeynmanTuteeVerifyRequest) =>
  api.post<FeynmanTuteeVerifyResponse>('/ai/feynman/tutee/verify', payload, { timeout: AI_REQUEST_TIMEOUT_MS }).then((r) => r.data)
export const runFeynmanTuteeQuiz = (payload: FeynmanTuteeQuizRequest) =>
  api.post<FeynmanTuteeQuizResponse>('/ai/feynman/tutee/quiz', payload, { timeout: AI_REQUEST_TIMEOUT_MS }).then((r) => r.data)
export const submitJolCalibration = (payload: JolCalibrationRequest) =>
  api.post<JolCalibrationResponse>('/ai/tutor/jol-calibration', payload).then((r) => r.data)
export const tutorHint = (
  question: string,
  level: number,
  historyMessages: string[] = [],
  historyEntities: string[] = [],
  entities: string[] = []
) => api.post<TutorHintResult>('/ai/tutor/hint', {
  question,
  level,
  historyMessages,
  historyEntities,
  ...(entities.length ? { entities } : {}),
}, { timeout: AI_REQUEST_TIMEOUT_MS }).then((r) => r.data)

export async function streamTutorHint(
  question: string,
  level: number,
  onEvent: (name: string, payload: any) => void,
  signal?: AbortSignal,
  historyMessages: string[] = [],
  historyEntities: string[] = [],
  entities: string[] = [],
): Promise<TutorHintResult> {
  const request = () => fetch('/api/ai/tutor/hint/stream', {
    method: 'POST',
    signal,
    headers: {
      'Content-Type': 'application/json',
      Authorization: 'Bearer ' + (localStorage.getItem('slp-access-token') || ''),
      Accept: 'text/event-stream',
    },
    body: JSON.stringify({
      question,
      level,
      historyMessages,
      historyEntities,
      ...(entities.length ? { entities } : {}),
    }),
  })
  let response = await request()
  if (response.status === 401) {
    await refreshAccessToken()
    response = await request()
  }
  if (!response.ok || !response.body) {
    throw await buildStreamHttpError(response, '提示暂时不可用，请检查图谱与模型服务')
  }
  return consumeSseResponse(response, onEvent, '分步提示生成失败')
}
export const sessions = () => api.get<TutorSession[]>('/tutor/sessions').then(r => r.data)
export const createSession = (title: string) => api.post<TutorSession>('/tutor/sessions', { title }).then(r => r.data)
export const renameSession = (id: number, title: string) => api.patch<TutorSession>('/tutor/sessions/' + id, { title }).then(r => r.data)
export const sessionMessages = (id: number) => api.get('/tutor/sessions/' + id + '/messages').then(r => r.data)
export const saveMessage = (id: number, payload: { role: string; content: string; mode: string; metadata?: unknown }) => api.post('/tutor/sessions/' + id + '/messages', payload).then(r => r.data)
export const deleteSession = (id: number) => api.delete('/tutor/sessions/' + id).then(r => r.data)

export interface StreamAskAttachmentPayload {
  id: string
  name: string
  category: string
  extension: string
  mimeType: string
  extractedText: string
  imageDataUrl?: string | null
}

export interface StreamHttpError extends Error {
  status?: number
  code?: string
  retryAfterSeconds?: number
}

async function buildStreamHttpError(response: Response, fallback: string): Promise<StreamHttpError> {
  const payload = await response.json().catch(() => ({}))
  const rawMessage = String(payload?.message || payload?.detail || '').trim()
  const code = payload?.code ? String(payload.code) : undefined
  const rawRetryAfter = response.headers?.get?.('Retry-After')
  const parsedRetry = rawRetryAfter && /^\d+$/.test(rawRetryAfter.trim()) ? Number(rawRetryAfter.trim()) : undefined

  let message = rawMessage || fallback
  if (response.status === 429) {
    const base = rawMessage || '当前提问或并发运行请求较多，服务正在限流保护'
    message = parsedRetry && !base.includes('秒')
      ? `${base}（建议 ${parsedRetry} 秒后重试）`
      : base
  } else if (response.status === 409 && !rawMessage) {
    message = '当前运行状态已发生变化或正在另一窗口续跑，请刷新快照后再试。'
  } else if (response.status === 403 && !rawMessage) {
    message = '无权访问该运行任务或会话快照。'
  }

  const err = new Error(message) as StreamHttpError
  err.status = response.status
  if (code) err.code = code
  if (parsedRetry) err.retryAfterSeconds = parsedRetry
  return err
}

async function consumeSseResponse(
  response: Response,
  onEvent: (name: string, payload: any) => void,
  streamErrorFallback: string,
) {
  if (!response.body) {
    throw await buildStreamHttpError(response, streamErrorFallback)
  }
  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let completed: any = null
  const parser = new SseDecoder(({ event, data }) => {
    let payload: any
    try { payload = JSON.parse(data) } catch { payload = { content: data } }
    if (event === 'error') throw new Error(payload.message || payload.error || streamErrorFallback)
    if (event === 'done') completed = payload
    onEvent(event, payload)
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
  if (!completed) throw new Error('AI 流式响应未正常结束，请重试')
  return completed
}

export async function streamAsk(
  question: string,
  mode: string,
  onEvent: (name: string, payload: any) => void,
  signal?: AbortSignal,
  history?: {
    historyMessages: string[]
    historyEntities: string[]
    entities?: string[]
    attachments?: StreamAskAttachmentPayload[]
    sessionId?: string
    socraticMode?: boolean
    intentHint?: string
    localFiles?: LocalFileContextPayload[]
    pedagogicalOverride?: PedagogicalOverrideMode
  }
) {
  const request = () => fetch('/api/ai/ask/stream', {
    method: 'POST', signal,
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + (localStorage.getItem('slp-access-token') || ''), Accept: 'text/event-stream' },
    body: JSON.stringify({ question, mode, ...history }),
  })
  let response = await request()
  if (response.status === 401) { await refreshAccessToken(); response = await request() }
  if (!response.ok || !response.body) {
    throw await buildStreamHttpError(response, 'AI 服务暂不可用')
  }
  return consumeSseResponse(response, onEvent, 'AI 请求失败')
}

export const steerAgentRun = (runId: string, payload: SteerRunRequest) =>
  api.post<SteerRunReceipt>(`/ai/runs/${encodeURIComponent(runId)}/steer`, payload).then((r) => r.data)

export const fetchRunCheckpoints = (runId: string) =>
  api.get<RunCheckpointsResponse>(`/ai/runs/${encodeURIComponent(runId)}/checkpoints`).then((r) => r.data)

export async function resumeAgentRunStream(
  runId: string,
  payload: ResumeRunRequest | undefined,
  onEvent: (name: string, payload: any) => void,
  signal?: AbortSignal,
) {
  const request = () => fetch(`/api/ai/runs/${encodeURIComponent(runId)}/resume`, {
    method: 'POST',
    signal,
    headers: {
      'Content-Type': 'application/json',
      Authorization: 'Bearer ' + (localStorage.getItem('slp-access-token') || ''),
      Accept: 'text/event-stream',
    },
    body: JSON.stringify(payload ?? {}),
  })
  let response = await request()
  if (response.status === 401) { await refreshAccessToken(); response = await request() }
  if (!response.ok || !response.body) {
    throw await buildStreamHttpError(response, '断点续跑暂不可用')
  }
  return consumeSseResponse(response, onEvent, '断点续跑请求失败')
}

function normalizeStudentUnresolved(item: StudentUnresolvedQuestion): StudentUnresolvedQuestion {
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

export const submitUnresolvedQuestion = (payload: SubmitUnresolvedQuestionRequest) =>
  api.post<StudentUnresolvedQuestion>('/tutor/unresolved-questions', payload).then((r) => normalizeStudentUnresolved(r.data))

export const triageUnresolvedQuestion = (payload: SubmitUnresolvedQuestionRequest) =>
  api.post<UnresolvedTriageResult>('/tutor/unresolved-questions/triage', payload).then((r) => ({
    ...r.data,
    ticket: r.data.ticket ? normalizeStudentUnresolved(r.data.ticket) : r.data.ticket
  }))

export const listMyUnresolvedQuestions = (params?: { status?: 'ALL' | UnresolvedQuestionStatus; keyword?: string }) =>
  api.get<StudentUnresolvedQuestion[]>('/tutor/unresolved-questions/mine', {
    params: {
      ...(params?.status && params.status !== 'ALL' ? { status: params.status } : {}),
      ...(params?.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
    },
  }).then((r) => (r.data ?? []).map(normalizeStudentUnresolved))

export const unresolvedUnreadCount = () =>
  api.get<{ unreadCount: number }>('/tutor/unresolved-questions/unread-count').then((r) => r.data)

export const markUnresolvedQuestionRead = (id: number) =>
  api.patch<StudentUnresolvedQuestion>(`/tutor/unresolved-questions/${id}/read`).then((r) => normalizeStudentUnresolved(r.data))

export const createTeacherQaNote = (id: number) =>
  api.post<TeacherQaNoteSeedResult>(`/tutor/unresolved-questions/${id}/to-note`).then((r) => r.data)

export const createTeacherQaFlashcard = (id: number) =>
  api.post<TeacherQaFlashcardSeedResult>(`/tutor/unresolved-questions/${id}/to-flashcard`).then((r) => r.data)

export const listHitlProposals = (sessionId?: string) =>
  api.get<HitlProposalItem[]>('/ai/hitl/proposals', {
    params: sessionId ? { sessionId } : undefined,
  }).then((r) => r.data ?? [])

export const approveHitlProposal = (proposalId: string, payload?: ApproveHitlPayload) =>
  api.post<HitlDecisionResponse>(
    `/ai/hitl/proposals/${encodeURIComponent(proposalId)}/approve`,
    payload ?? {},
  ).then((r) => r.data)

export const rejectHitlProposal = (proposalId: string, payload?: RejectHitlPayload) =>
  api.post<HitlDecisionResponse>(
    `/ai/hitl/proposals/${encodeURIComponent(proposalId)}/reject`,
    payload ?? {},
  ).then((r) => r.data)

export const listWorkspaceFiles = (sessionId: string | number) =>
  api.get<WorkspaceFileListResponse>(
    `/ai/workspace/${encodeURIComponent(String(sessionId))}/files`,
  ).then((r) => r.data)

export const downloadWorkspaceFile = (sessionId: string | number, filename: string) =>
  api.get(
    `/ai/workspace/${encodeURIComponent(String(sessionId))}/files/${encodeURIComponent(filename)}/download`,
    { responseType: 'blob' },
  ).then((r) => r.data as Blob)

export const saveWorkspaceFileToNote = (
  sessionId: string | number,
  filename: string,
  payload: SaveWorkspaceNotePayload,
) => api.post<SaveWorkspaceNoteResponse>(
  `/ai/workspace/${encodeURIComponent(String(sessionId))}/files/${encodeURIComponent(filename)}/save-note`,
  payload,
).then((r) => r.data)

export const deleteWorkspaceFile = (sessionId: string | number, filename: string) =>
  api.delete<WorkspaceFileListResponse>(
    `/ai/workspace/${encodeURIComponent(String(sessionId))}/files/${encodeURIComponent(filename)}`,
  ).then((r) => r.data)

export const deleteWorkspaceSession = (sessionId: string | number) =>
  api.delete<WorkspaceFileListResponse>(
    `/ai/workspace/${encodeURIComponent(String(sessionId))}`,
  ).then((r) => r.data)

export const getEpisodicMemory = () =>
  api.get<EpisodicMemorySnapshot>('/ai/memory').then((r) => r.data)

export const recordMemoryInteraction = (payload: MemoryInteractionPayload) =>
  api.post<MemoryInteractionResponse>('/ai/memory/interaction', payload).then((r) => r.data)

export const deleteEpisodicMemoryEntry = (entryId: string) =>
  api.delete<EpisodicMemorySnapshot>(`/ai/memory/${encodeURIComponent(entryId)}`).then((r) => r.data)

export const clearEpisodicMemory = () =>
  api.delete<EpisodicMemorySnapshot>('/ai/memory').then((r) => r.data)

export const getDialogueTrajectory = () =>
  api.get<DialogueTrajectorySnapshot>('/ai/memory/dialogue-trajectory').then((r) => r.data)

export const clearDialogueTrajectory = () =>
  api.delete<DialogueTrajectorySnapshot>('/ai/memory/dialogue-trajectory').then((r) => r.data)

export const getConceptMapChallenge = (topic: string, maxNodes = 6) =>
  api.get<ConceptMapChallengeResponse>('/ai/concept-map/challenge', { params: { topic, maxNodes } }).then((r) => r.data)

export const evaluateConceptMap = (payload: { challengeId: string; edges: ConceptMapStudentEdge[] }) =>
  api.post<ConceptMapEvaluationResponse>('/ai/concept-map/evaluate', payload).then((r) => r.data)

export const generateCaseRubricPrompt = (topic: string) =>
  api.post<CasePromptResponse>('/ai/case-rubric/generate', { topic }, { timeout: 65_000 }).then((r) => r.data)

export const evaluateCaseRubricAnswer = (payload: { promptId: string; answerText: string }) =>
  api.post<EvaluateCaseResponse>('/ai/case-rubric/evaluate', payload, { timeout: 65_000 }).then((r) => r.data)

export const listDebateTopics = () =>
  api.get<DebateTopicOption[]>('/ai/debate/topics').then((r) => r.data)

export const startArchitectureDebate = (payload: { proConcept: string; conConcept: string; title?: string }) =>
  api.post<StartDebateResponse>('/ai/debate/start', payload, { timeout: 65_000 }).then((r) => r.data)

export const submitDebateVerdict = (payload: { debateId: string; verdictText: string }) =>
  api.post<DebateVerdictResponse>('/ai/debate/verdict', payload, { timeout: 65_000 }).then((r) => r.data)

export const diagnoseWorkspaceMermaid = (payload: { mermaidCode: string; topic?: string; filename?: string }) =>
  api.post<MmdDiagnoseResponse>('/ai/workspace/mmd-diagnose', payload).then((r) => r.data)

export const listCodeClinicCases = () =>
  api.get<ClinicCasePublicView[]>('/ai/code-clinic/cases').then((r) => r.data)

export const evaluateCodeClinic = (payload: {
  caseId: string
  identifiedLines: number[]
  selectedPrinciple: string
  refactorIdea: string
}) => api.post<ClinicEvaluateResponse>('/ai/code-clinic/evaluate', payload).then((r) => r.data)

export const generateFadedExample = (payload: { topic: string }) =>
  api.post<FadedExampleGenerateResponse>('/ai/faded-example/generate', payload).then((r) => r.data)

export const verifyFadedExample = (payload: { sessionId: string; stage: 2 | 3; selectedKey: string }) =>
  api.post<FadedExampleVerifyResponse>('/ai/faded-example/verify', payload).then((r) => r.data)

export const generateCounterfactualChallenge = (payload: { triples: Array<{ subject: string; predicate: string; object: string }> }) =>
  api.post<CounterfactualChallengeResponse>('/ai/tutor/counterfactual/generate', payload).then((r) => r.data)

export const verifyCounterfactualChallenge = (payload: { challengeId: string; studentReasoning: string }) =>
  api.post<CounterfactualVerifyResponse>('/ai/tutor/counterfactual/verify', payload).then((r) => r.data)

export interface DebugLabCaseSummary {
  caseId: string
  title: string
  category: string
  symptom: string
  sampleInput: string
  codeLines: string[]
  fixOptions: Array<{ optionId: string; label: string }>
}

export interface DebugLabInspectResponse {
  caseId: string
  observations: Array<{ line: number; variables: string; hint: string; keyWindow: boolean }>
  hitFaultWindow: boolean
  guidance: string
}

export interface DebugLabVerifyResponse {
  caseId: string
  passed: boolean
  score: number
  lineExact: boolean
  fixCorrect: boolean
  faultLine: number
  feedback: string
  kgSubject: string
  kgPredicate: string
  kgObject: string
}

export const listDebugLabCases = () =>
  api.get<DebugLabCaseSummary[]>('/ai/debug-lab/cases').then((r) => r.data)

export const inspectDebugLabBreakpoints = (payload: { caseId: string; lines: number[] }) =>
  api.post<DebugLabInspectResponse>('/ai/debug-lab/inspect', payload).then((r) => r.data)

export const verifyDebugLab = (payload: {
  caseId: string
  suspectedLine: number
  fixOptionId: string
  inspectedLines: number[]
}) => api.post<DebugLabVerifyResponse>('/ai/debug-lab/verify', payload).then((r) => r.data)

