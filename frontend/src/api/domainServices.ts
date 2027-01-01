import type { AxiosProgressEvent } from 'axios'
import { api } from './client'
import type {
  AdminExperimentAssignment,
  AdminUserPage,
  ConfiguredQuizDiagnosis,
  Course,
  ExperimentAssignment,
  ExperimentGroup,
  ExperimentTask,
  GraphResponse,
  LearningBookmark,
  LearningNote,
  MicroLessonDraft,
  PrerequisiteQualityReport,
  QuestionBankImportResult,
  QuestionBankPreviewQuestion,
  QuestionBankVersion,
  QuestionCalibrationItem,
} from './types'

/**
 * 强类型领域服务层：统一收拢视图与组件内的裸 HTTP 请求。
 * 注意：刻意从 './client' 导入 api（而非 './http'），
 * 以便生产运行共用同一拦截器实例，且兼容既有 vi.mock('../api/client') 单测。
 */

export const courseDomainApi = {
  listCourses: <T = Course[]>() => api.get<T>('/courses').then((r) => r.data),
  getCourseStudy: <T = unknown>(courseId: number) => api.get<T>(`/courses/${courseId}/study`).then((r) => r.data),
  updateSectionProgress: (courseId: number, sectionId: number, completed: boolean) =>
    api.put(`/courses/${courseId}/study/sections/${sectionId}/progress`, { completed }).then((r) => r.data),
  getSectionMicroLesson: <T = MicroLessonDraft>(courseId: number, sectionId: number) =>
    api.get<T>(`/courses/${courseId}/study/sections/${sectionId}/micro-lesson`).then((r) => r.data),
  getInlineQuizzes: <T = unknown>(params: Record<string, unknown>) =>
    api.get<T>('/quizzes', { params }).then((r) => r.data),
  submitInlineQuiz: <T = { questionId: number; correct: boolean; correctAnswer: string[]; explanation?: string }>(
    questionId: number,
    answer: string[],
  ) =>
    api.post<T>(`/quizzes/${questionId}/submit`, { answer }).then((r) => r.data),
  getEntityGraph: <T = GraphResponse>(entity: string) =>
    api.get<T>('/knowledge/graph', { params: { entity } }).then((r) => r.data),
}

export const sectionNotesApi = {
  listSectionNotes: (sectionId: number) =>
    api.get<LearningNote[]>('/learning/notes', { params: { sectionId } }).then((r) => r.data),
  getSectionBookmark: (sectionId: number) =>
    api.get<LearningBookmark>('/learning/bookmarks', { params: { sectionId } }).then((r) => r.data),
  createSectionNote: (payload: { sectionId: number; title: string; content: string; tags: string[] }) =>
    api.post<LearningNote>('/learning/notes', payload).then((r) => r.data),
  updateSectionNote: (id: number, payload: { sectionId: number; title: string; content: string; tags: string[] }) =>
    api.put<LearningNote>(`/learning/notes/${id}`, payload).then((r) => r.data),
  deleteSectionNote: (id: number) =>
    api.delete(`/learning/notes/${id}`).then((r) => r.data),
  setSectionBookmark: (payload: { sectionId: number; bookmarked: boolean }) =>
    api.put<LearningBookmark>('/learning/bookmarks', payload).then((r) => r.data),
}

export const studentTaskApi = {
  listStudentExperimentTasks: () =>
    api.get<ExperimentAssignment[]>('/experiment-tasks').then((r) => r.data),
  queueFlashcardPoint: (knowledgePointId: number) =>
    api.post(`/flashcards/${knowledgePointId}/queue`).then((r) => r.data),
}

export const adminCourseApi = {
  getCurrentRole: () => api.get<{ role: string }>('/auth/me').then((r) => r.data),
  listCourses: <T = Course[]>() => api.get<T>('/admin/courses').then((r) => r.data),
  createCourse: <T = Course>(payload: Record<string, unknown>) =>
    api.post<T>('/admin/courses', payload).then((r) => r.data),
  updateCourse: <T = Course>(id: number, payload: Record<string, unknown>) =>
    api.put<T>(`/admin/courses/${id}`, payload).then((r) => r.data),
  setCourseEnabled: <T = Course>(id: number, enabled: boolean) =>
    api.put<T>(`/admin/courses/${id}/enabled`, { enabled }).then((r) => r.data),
  listKnowledgePoints: <T = unknown[]>(courseId: number) =>
    api.get<T>('/admin/knowledge-points', { params: { courseId } }).then((r) => r.data),
  createKnowledgePoint: <T = unknown>(payload: Record<string, unknown>) =>
    api.post<T>('/admin/knowledge-points', payload).then((r) => r.data),
  updateKnowledgePoint: <T = unknown>(id: number, payload: Record<string, unknown>) =>
    api.put<T>(`/admin/knowledge-points/${id}`, payload).then((r) => r.data),
  setKnowledgePointEnabled: <T = unknown>(id: number, enabled: boolean) =>
    api.put<T>(`/admin/knowledge-points/${id}/enabled`, { enabled }).then((r) => r.data),
  listQuestions: <T = unknown[]>(courseId: number) =>
    api.get<T>('/admin/questions', { params: { courseId } }).then((r) => r.data),
  createQuestion: <T = unknown>(payload: Record<string, unknown>) =>
    api.post<T>('/admin/questions', payload).then((r) => r.data),
  updateQuestion: <T = unknown>(id: number, payload: Record<string, unknown>) =>
    api.put<T>(`/admin/questions/${id}`, payload).then((r) => r.data),
  setQuestionEnabled: <T = unknown>(id: number, enabled: boolean) =>
    api.put<T>(`/admin/questions/${id}/enabled`, { enabled }).then((r) => r.data),
  getPrerequisiteQuality: (courseId: number) =>
    api.get<PrerequisiteQualityReport>(`/admin/courses/${courseId}/prerequisite-quality`).then((r) => r.data),
}

export const adminDiagnosisApi = {
  listQuestionDiagnostics: (questionId: number) =>
    api.get<ConfiguredQuizDiagnosis[]>(`/admin/questions/${questionId}/diagnostics`).then((r) => r.data),
  saveQuestionDiagnostics: (
    questionId: number,
    entries: Array<{ optionKey: string; knowledgePointId: number | null; rationale: string }>,
  ) =>
    api.put<ConfiguredQuizDiagnosis[]>(`/admin/questions/${questionId}/diagnostics`, { entries }).then((r) => r.data),
}

export const adminMicroLessonApi = {
  listCourseSections: <T = unknown[]>(courseId: number) =>
    api.get<T>(`/admin/micro-lessons/courses/${courseId}/sections`).then((r) => r.data),
  listDrafts: (courseId: number) =>
    api.get<MicroLessonDraft[]>('/admin/micro-lessons', { params: { courseId } }).then((r) => r.data),
  generateDraft: (payload: { courseId: number; sectionId: number }) =>
    api.post('/admin/micro-lessons/generate', payload).then((r) => r.data),
  updateDraft: (id: number, payload: { title: string; generatedText: string }) =>
    api.put(`/admin/micro-lessons/${id}`, payload).then((r) => r.data),
  publishDraft: (id: number) =>
    api.put(`/admin/micro-lessons/${id}/publish`).then((r) => r.data),
}

export const adminQuestionBankApi = {
  listVersions: (courseId: number) =>
    api.get<QuestionBankVersion[]>('/admin/question-bank/versions', { params: { courseId } }).then((r) => r.data),
  createVersion: (payload: { courseId: number; versionName: string; sourceFilename: string }) =>
    api.post<QuestionBankVersion>('/admin/question-bank/versions', payload).then((r) => r.data),
  importVersionQuestions: (
    versionId: number,
    questions: unknown[],
    onUploadProgress?: (event: AxiosProgressEvent) => void,
  ) =>
    api.post<QuestionBankImportResult>(
      `/admin/question-bank/versions/${versionId}/import`,
      { questions },
      onUploadProgress ? { onUploadProgress } : undefined,
    ).then((r) => r.data),
  listVersionQuestions: (versionId: number) =>
    api.get<QuestionBankPreviewQuestion[]>(`/admin/question-bank/versions/${versionId}/questions`).then((r) => r.data),
  publishVersion: (id: number) =>
    api.put(`/admin/question-bank/versions/${id}/publish`).then((r) => r.data),
  listCalibrations: (courseId: number) =>
    api.get<QuestionCalibrationItem[]>('/admin/question-bank/calibration', { params: { courseId } }).then((r) => r.data),
  applyCalibration: (questionId: number) =>
    api.post<QuestionCalibrationItem>(`/admin/question-bank/calibration/${questionId}/apply`).then((r) => r.data),
}

export const adminExperimentTaskApi = {
  listAdminUsers: (params: Record<string, unknown>) =>
    api.get<AdminUserPage>('/admin/users', { params }).then((r) => r.data),
  listTasks: () =>
    api.get<ExperimentTask[]>('/admin/experiment-tasks').then((r) => r.data),
  createTask: (payload: Record<string, unknown>) =>
    api.post('/admin/experiment-tasks', payload).then((r) => r.data),
  setTaskStatus: (id: number, status: 'OPEN' | 'CLOSED') =>
    api.put(`/admin/experiment-tasks/${id}/status`, { status }).then((r) => r.data),
  listGroups: (taskId: number) =>
    api.get<ExperimentGroup[]>(`/admin/experiment-tasks/${taskId}/groups`).then((r) => r.data),
  createGroup: (taskId: number, payload: Record<string, unknown>) =>
    api.post(`/admin/experiment-tasks/${taskId}/groups`, payload).then((r) => r.data),
  listAssignments: (taskId: number) =>
    api.get<AdminExperimentAssignment[]>(`/admin/experiment-tasks/${taskId}/assignments`).then((r) => r.data),
  assignGroup: (taskId: number, payload: { groupId: number; userIds: number[] }) =>
    api.post(`/admin/experiment-tasks/${taskId}/assign`, payload).then((r) => r.data),
  exportTasks: (taskId?: number, onDownloadProgress?: (event: AxiosProgressEvent) => void) =>
    api.get('/admin/experiment-tasks/export', {
      params: taskId ? { taskId } : undefined,
      responseType: 'blob',
      ...(onDownloadProgress ? { onDownloadProgress } : {}),
    }).then((r) => r.data),
}

export const teachingDashboardApi = {
  getDashboard: <T = unknown>(params: { days: number; courseId?: number }) =>
    api.get<T>('/admin/teaching-dashboard', { params }).then((r) => r.data),
}
