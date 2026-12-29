import type { AxiosProgressEvent } from 'axios'
import { api } from './http'
import type { EvaluationComparisonReport, EvaluationLoadCalibrationReport, EvaluationSession, EvaluationSummary } from './types'

export const evaluationSessions = () => api.get<EvaluationSession[]>('/evaluations/sessions').then((r) => r.data)
export const startEvaluation = (payload: { conditionKey: string; taskKey: string; taskOrder?: string; assignmentId?: number; consentVersion: string; consentAccepted: boolean }) => api.post<EvaluationSession>('/evaluations/sessions', payload).then((r) => r.data)
export const recordEvaluationMeasurement = (id: number, payload: { phase: 'PRE' | 'POST' | 'DELAYED' | 'EQUIVALENT'; score: number; responses?: string[] }) => api.post('/evaluations/sessions/' + id + '/measurements', payload).then((r) => r.data)
export const completeEvaluation = (id: number, payload: { elapsedSeconds: number; psychologicalEffort: number; feedback: string; iclScore?: number; eclScore?: number; gclScore?: number }) => api.post<EvaluationSession>('/evaluations/sessions/' + id + '/complete', payload).then((r) => r.data)
export const abandonEvaluation = (id: number) => api.delete('/evaluations/sessions/' + id).then((r) => r.data)
export const evaluationSummary = (conditionKey?: string) => api.get<EvaluationSummary[]>('/admin/evaluations/summary', { params: conditionKey ? { conditionKey } : undefined }).then((r) => r.data)
export const compareEvaluations = (conditionA: string, conditionB: string) => api.get<EvaluationComparisonReport>('/admin/evaluations/compare', { params: { conditionA, conditionB } }).then((r) => r.data)
export const evaluationLoadCalibration = (conditionKey?: string) => api.get<EvaluationLoadCalibrationReport>('/admin/evaluations/load-calibration', { params: conditionKey ? { conditionKey } : undefined }).then((r) => r.data)
export const exportEvaluationSummary = (
  conditionKey?: string,
  onDownloadProgress?: (event: AxiosProgressEvent) => void,
) => api.get('/admin/evaluations/export', {
  params: conditionKey ? { conditionKey } : undefined,
  responseType: 'blob',
  ...(onDownloadProgress ? { onDownloadProgress } : {}),
}).then((r) => r.data)
