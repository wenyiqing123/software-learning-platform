import { api } from './http'
import type {
  CognitiveDiagnosisPathwayResponse,
  FeynmanDiagnosisRecordPayload,
  FeynmanDiagnosisRecordResponse,
  GoalSkillGapRequest,
  GoalSkillGapResponse,
  RediagnosisReport,
} from './types'

export const cognitiveDiagnosisPathway = (courseId?: number, refreshGuidance = false) =>
  api
    .get<CognitiveDiagnosisPathwayResponse>('/diagnosis/learning-pathway', {
      params: {
        ...(courseId !== undefined ? { courseId } : {}),
        ...(refreshGuidance ? { refreshGuidance: true } : {}),
      },
      timeout: 65_000,
    })
    .then(r => r.data)

export const startDiagnosisCycle = (courseId?: number) =>
  api
    .post<CognitiveDiagnosisPathwayResponse>('/diagnosis/cycles/start', null, {
      params: courseId !== undefined ? { courseId } : undefined,
      timeout: 65_000,
    })
    .then(r => r.data)

export const rediagnoseCycle = (cycleId: number) =>
  api.post<RediagnosisReport>(`/diagnosis/cycles/${cycleId}/rediagnose`).then(r => r.data)

export const recordFeynmanDiagnosis = (payload: FeynmanDiagnosisRecordPayload) =>
  api.post<FeynmanDiagnosisRecordResponse>('/diagnosis/feynman-records', payload).then(r => r.data)

export const planGoalSkillGap = (payload: GoalSkillGapRequest) =>
  api.post<GoalSkillGapResponse>('/diagnosis/goal-pathway', payload).then(r => r.data)
