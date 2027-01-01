import { api } from './http'
import type {
  AdaptivePracticeItem,
  BlackBoxCasePublicView,
  BlackBoxEvaluateResponse,
  FlashcardSeedResult,
  NoteSeedResult,
  ParsonsDifficulty,
  ParsonsGenerateResponse,
  ParsonsVerifyResponse,
  QuizDiagnosis,
  SimilarQuestionItem,
  SpacedReviewCard,
  SpacedReviewResult,
  SrsCasePublicView,
  SrsEvaluateResponse,
  StudyPlan,
  StudyPlanForecast,
  StudyPlanTask,
  WrongQuestionAnalysis,
  WrongQuestionRemediationContext,
  WrongQuestionVerifyResult,
  WrongQuestionView
} from './types'

export const questions = (knowledgePointId?: number, courseId?: number) =>
  api.get('/quizzes', {
    params: {
      ...(knowledgePointId !== undefined ? { knowledgePointId } : {}),
      ...(courseId !== undefined ? { courseId } : {}),
    },
  }).then((r) => r.data)
export const submitAnswer = (questionId: number, answer: string[]) => api.post('/quizzes/' + questionId + '/submit', { answer }).then((r) => r.data)
export const wrongBook = (includeMastered?: boolean) =>
  api.get<WrongQuestionView[]>('/wrong-book', includeMastered ? { params: { includeMastered: true } } : undefined).then((r) => r.data)
export const reviewWrong = (id: number, answer: string[]) => api.post('/wrong-book/' + id + '/review', { answer }).then((r) => r.data)
export const markWrongMastered = (id: number) => api.post('/wrong-book/' + id + '/mastered').then((r) => r.data)
export const spacedReviewsDue = (wrongQuestionId?: number) => api.get<SpacedReviewCard[]>('/spaced-reviews/due', { params: wrongQuestionId ? { wrongQuestionId } : undefined }).then((r) => r.data)
export const spacedReviewsPaused = () => api.get<SpacedReviewCard[]>('/spaced-reviews/paused').then((r) => r.data)
export const submitSpacedReview = (id: number, payload: { answer: string[]; recallRating: number; requestKey: string }) => api.post<SpacedReviewResult>('/spaced-reviews/' + id + '/review', payload).then((r) => r.data)
export const setSpacedReviewState = (id: number, state: 'ACTIVE' | 'PAUSED' | 'MASTERED') => api.put('/spaced-reviews/' + id + '/state', { state }).then((r) => r.data)
export const studyPlanToday = () => api.get<StudyPlan>('/study-plans/today').then((r) => r.data)
export const studyPlanForecast = (days = 7) => api.get<StudyPlanForecast>('/study-plans/forecast', { params: { days } }).then((r) => r.data)
export const generateStudyPlan = (budgetMinutes: number, scheduleMode: 'BLOCKED' | 'INTERLEAVED' = 'BLOCKED') =>
  api.post<StudyPlan>('/study-plans', { budgetMinutes, scheduleMode }).then((r) => r.data)
export const addStudyPlanTodayItem = (payload: { type: 'REVIEW' | 'READING' | 'PRACTICE'; targetId?: number; knowledgePointId?: number; minutes?: number; reason?: string }) => api.post<{ task: StudyPlanTask; alreadyExists: boolean }>('/study-plans/today/items', payload).then((r) => r.data)
export const updateStudyPlanTask = (taskId: number, action: 'COMPLETE' | 'SKIP') => api.put<StudyPlanTask>('/study-plans/tasks/' + taskId, { action }).then((r) => r.data)
export const adaptivePractice = (params: { limit?: number; courseId?: number } = {}) => api.get<AdaptivePracticeItem[]>('/adaptive-practice', { params }).then((r) => r.data)
export const diagnoseAnswer = (questionId: number, selected: string[]) => api.post<QuizDiagnosis[]>('/quizzes/' + questionId + '/diagnosis', { selected }).then((r) => r.data)
export const analyzeWrongQuestion = (questionId: number, forceRefresh = false) =>
  api.post<WrongQuestionAnalysis>(`/quiz/wrong-questions/${questionId}/analyze`, null, {
    params: forceRefresh ? { forceRefresh: true } : undefined,
    timeout: 65_000,
  }).then((r) => r.data)
export const getWrongQuestionRemediationContext = (questionId: number) =>
  api.get<WrongQuestionRemediationContext>(`/quiz/wrong-questions/${questionId}/remediation-context`).then((r) => r.data)
export const getSimilarQuestions = (questionId: number, limit = 4) =>
  api.get<SimilarQuestionItem[]>(`/quiz/wrong-questions/${questionId}/similar-questions`, { params: { limit } }).then((r) => r.data)
export const submitWrongQuestionVerifyAttempt = (sourceQuestionId: number, payload: { attemptQuestionId: number; answer: string[] }) =>
  api.post<WrongQuestionVerifyResult>(`/quiz/wrong-questions/${sourceQuestionId}/verify-attempt`, payload).then((r) => r.data)
export const createWrongQuestionFlashcard = (questionId: number) =>
  api.post<FlashcardSeedResult>(`/quiz/wrong-questions/${questionId}/to-flashcard`).then((r) => r.data)
export const createWrongQuestionNote = (questionId: number) =>
  api.post<NoteSeedResult>(`/quiz/wrong-questions/${questionId}/to-note`).then((r) => r.data)

export const listBlackBoxLabCases = () =>
  api.get<BlackBoxCasePublicView[]>('/ai/blackbox-lab/cases').then((r) => r.data)

export const evaluateBlackBoxLab = (payload: {
  caseId: string
  testCases: Array<{ inputText: string; expectedBehavior?: string }>
}) => api.post<BlackBoxEvaluateResponse>('/ai/blackbox-lab/evaluate', payload).then((r) => r.data)

export const listSrsClinicCases = () =>
  api.get<SrsCasePublicView[]>('/ai/srs-clinic/cases').then((r) => r.data)

export const evaluateSrsClinic = (payload: {
  caseId: string
  selectedTags: string[]
  rewriteText: string
}) => api.post<SrsEvaluateResponse>('/ai/srs-clinic/evaluate', payload).then((r) => r.data)

export const generateParsonsPuzzle = (payload: { topic: string; difficulty?: ParsonsDifficulty }) =>
  api.post<ParsonsGenerateResponse>('/ai/parsons/generate', payload).then((r) => r.data)

export const verifyParsonsPuzzle = (payload: { sessionId: string; submittedStepIds: string[] }) =>
  api.post<ParsonsVerifyResponse>('/ai/parsons/verify', payload).then((r) => r.data)
