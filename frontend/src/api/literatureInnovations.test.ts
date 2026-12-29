import { beforeEach, describe, expect, it, vi } from 'vitest'

const http = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
}))

vi.mock('./http', () => ({
  api: http,
  apiError: vi.fn(),
  clearSession: vi.fn(),
  extractApiErrorDetail: vi.fn(),
  notifySessionChanged: vi.fn(),
  refreshAccessToken: vi.fn(),
  shouldRefreshAfterUnauthorized: vi.fn(),
}))

import { learningApi } from './client'

describe('five literature innovations API contracts', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('calls A1 teacher QA triple extraction and Space 3 upsert endpoints', async () => {
    http.post.mockResolvedValueOnce({
      data: {
        questionId: 100,
        targetSpaceId: 3,
        sourceMode: 'LLM_ASSISTED',
        graphSnapshotAvailable: true,
        candidates: [],
      },
    })
    const extractRes = await learningApi.extractTeacherQaTriples({
      questionId: 100,
      questionText: '需求规格说明书为什么要区分功能性与非功能性需求？',
      teacherReply: '非功能性需求决定系统架构质量边界。',
      knowledgePointHint: '需求分析',
      subjectName: '软件工程',
    })
    expect(http.post).toHaveBeenCalledWith(
      '/ai/admin/teacher-qa-graph/extract',
      {
        questionId: 100,
        questionText: '需求规格说明书为什么要区分功能性与非功能性需求？',
        teacherReply: '非功能性需求决定系统架构质量边界。',
        knowledgePointHint: '需求分析',
        subjectName: '软件工程',
      },
      { timeout: 90_000 },
    )
    expect(extractRes.targetSpaceId).toBe(3)

    http.post.mockResolvedValueOnce({
      data: {
        questionId: 100,
        spaceId: 3,
        sourceDocument: '教师答疑#100',
        insertedVertices: 2,
        insertedEdges: 1,
        skippedDuplicates: 0,
      },
    })
    const upsertRes = await learningApi.upsertTeacherQaTriples(100, {
      subjectName: '软件工程',
      triples: [
        {
          subject: '非功能性需求',
          predicate: '决定',
          object: '系统架构质量边界',
          evidenceQuote: '非功能性需求决定系统架构质量边界。',
        },
      ],
    })
    expect(http.post).toHaveBeenLastCalledWith('/admin/unresolved-questions/100/graph-upsert', {
      subjectName: '软件工程',
      triples: [
        {
          subject: '非功能性需求',
          predicate: '决定',
          object: '系统架构质量边界',
          evidenceQuote: '非功能性需求决定系统架构质量边界。',
        },
      ],
    })
    expect(upsertRes.sourceDocument).toBe('教师答疑#100')
  })

  it('calls B1 AlgoBo tutee quiz endpoint', async () => {
    http.post.mockResolvedValueOnce({
      data: {
        sessionId: 'tutee-sess-7',
        knowledgePoint: '需求分析',
        totalQuestions: 3,
        correctCount: 2,
        masteryScorePercent: 67,
        allPassed: false,
        summaryText: '学伴答对 2/3 题',
        items: [],
      },
    })
    const quizRes = await learningApi.runFeynmanTuteeQuiz({
      sessionId: 'tutee-sess-7',
      knowledgePoint: '需求分析',
    })
    expect(http.post).toHaveBeenCalledWith(
      '/ai/feynman/tutee/quiz',
      { sessionId: 'tutee-sess-7', knowledgePoint: '需求分析' },
      { timeout: 90_000 },
    )
    expect(quizRes.correctCount).toBe(2)
  })

  it('calls Feature 5 evaluation load calibration endpoint with optional conditionKey', async () => {
    http.get.mockResolvedValue({
      data: {
        totalCompletedSessions: 20,
        calibratedThreeDimSessions: 16,
        academicBoundaryNote: '观察性交叉参考，不构成普遍因果结论。',
        quadrants: [],
      },
    })

    await learningApi.evaluationLoadCalibration()
    expect(http.get).toHaveBeenCalledWith('/admin/evaluations/load-calibration', {
      params: undefined,
    })

    await learningApi.evaluationLoadCalibration('HYBRID_AMS_PMS')
    expect(http.get).toHaveBeenLastCalledWith('/admin/evaluations/load-calibration', {
      params: { conditionKey: 'HYBRID_AMS_PMS' },
    })
  })
})
