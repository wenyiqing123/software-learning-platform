import { beforeEach, describe, expect, it, vi } from 'vitest'

const http = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('./client', () => ({ api: http }))

import {
  adminCourseApi,
  adminDiagnosisApi,
  adminExperimentTaskApi,
  adminMicroLessonApi,
  adminQuestionBankApi,
  courseDomainApi,
  sectionNotesApi,
  studentTaskApi,
  teachingDashboardApi,
} from './domainServices'

describe('domainServices', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    http.get.mockResolvedValue({ data: { ok: true } })
    http.post.mockResolvedValue({ data: { created: true } })
    http.put.mockResolvedValue({ data: { updated: true } })
    http.delete.mockResolvedValue({ data: undefined })
  })

  it('delegates course, notes, and student task calls through shared api client and unwraps data', async () => {
    await expect(courseDomainApi.listCourses()).resolves.toEqual({ ok: true })
    expect(http.get).toHaveBeenCalledWith('/courses')

    await expect(courseDomainApi.updateSectionProgress(3, 11, true)).resolves.toEqual({ updated: true })
    expect(http.put).toHaveBeenCalledWith('/courses/3/study/sections/11/progress', { completed: true })

    await expect(sectionNotesApi.listSectionNotes(11)).resolves.toEqual({ ok: true })
    expect(http.get).toHaveBeenCalledWith('/learning/notes', { params: { sectionId: 11 } })

    await expect(studentTaskApi.queueFlashcardPoint(9)).resolves.toEqual({ created: true })
    expect(http.post).toHaveBeenCalledWith('/flashcards/9/queue')
  })

  it('delegates admin domain services cleanly without bypassing client interceptors', async () => {
    await adminCourseApi.getPrerequisiteQuality(2)
    expect(http.get).toHaveBeenCalledWith('/admin/courses/2/prerequisite-quality')

    await adminDiagnosisApi.saveQuestionDiagnostics(7, [{ optionKey: 'B', knowledgePointId: 4, rationale: '混淆' }])
    expect(http.put).toHaveBeenCalledWith('/admin/questions/7/diagnostics', {
      entries: [{ optionKey: 'B', knowledgePointId: 4, rationale: '混淆' }],
    })

    await adminMicroLessonApi.publishDraft(5)
    expect(http.put).toHaveBeenCalledWith('/admin/micro-lessons/5/publish')

    await adminQuestionBankApi.listCalibrations(1)
    expect(http.get).toHaveBeenCalledWith('/admin/question-bank/calibration', { params: { courseId: 1 } })

    await adminExperimentTaskApi.setTaskStatus(8, 'OPEN')
    expect(http.put).toHaveBeenCalledWith('/admin/experiment-tasks/8/status', { status: 'OPEN' })

    await teachingDashboardApi.getDashboard({ days: 7, courseId: 1 })
    expect(http.get).toHaveBeenCalledWith('/admin/teaching-dashboard', { params: { days: 7, courseId: 1 } })
  })
})
