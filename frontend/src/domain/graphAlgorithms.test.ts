import { describe, expect, it } from 'vitest'
import {
  buildPrerequisiteRoadmapStages,
  buildSevenDayReviewForecast,
  computeNodeDegrees,
  findEntityBridgePath,
  getSpacedRatingPreviews,
  mergeGraphResponses,
  selectSpecificNeighborsForExpansion,
} from './graphAlgorithms'

describe('graphAlgorithms', () => {
  it('merges 1-hop/2-hop graph expansions cumulatively and computes node degrees', () => {
    const merged = mergeGraphResponses(
      {
        available: true,
        nodes: [{ id: '需求分析', label: '需求分析' }, { id: '数据流图DFD', label: '数据流图DFD' }],
        edges: [{ source: '需求分析', target: '数据流图DFD', label: '建模工具' }],
        evidence: [{ subject: '需求分析', predicate: '建模工具', object: '数据流图DFD' }],
      },
      {
        available: true,
        nodes: [{ id: '数据流图DFD', label: '数据流图DFD' }, { id: '数据字典', label: '数据字典' }],
        edges: [
          { source: '需求分析', target: '数据流图DFD', label: '建模工具' },
          { source: '数据流图DFD', target: '数据字典', label: '配套定义' },
        ],
        evidence: [{ subject: '数据流图DFD', predicate: '配套定义', object: '数据字典' }],
      },
    )

    expect(merged.nodes).toHaveLength(3)
    expect(merged.edges).toHaveLength(2)
    expect(merged.evidence).toHaveLength(2)

    const degrees = computeNodeDegrees(merged.nodes, merged.edges)
    expect(degrees.get('数据流图DFD')).toBe(2)
    expect(degrees.get('需求分析')).toBe(1)

    const bridge = findEntityBridgePath(merged.edges, '需求分析', '数据字典')
    expect(bridge.found).toBe(true)
    expect(bridge.nodeIds).toEqual(['需求分析', '数据流图DFD', '数据字典'])
    expect(bridge.steps).toHaveLength(2)
  })

  it('builds topological roadmap stages without looping on cycles', () => {
    const stages = buildPrerequisiteRoadmapStages(
      [
        { id: 1, courseId: 1, chapterId: 1, name: '需求获取', graphEntity: '需求获取', mastery: 90, attemptCount: 4, correctCount: 4, dueReviewCount: 0, status: 'MASTERED', prerequisiteIds: [] },
        { id: 2, courseId: 1, chapterId: 1, name: '需求规格', graphEntity: 'SRS', mastery: 50, attemptCount: 2, correctCount: 1, dueReviewCount: 1, status: 'IN_PROGRESS', prerequisiteIds: [1] },
        { id: 3, courseId: 1, chapterId: 2, name: '架构设计', graphEntity: '架构设计', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'BLOCKED', prerequisiteIds: [2] },
      ],
      [],
    )

    expect(stages).toHaveLength(3)
    expect(stages[0].nodes.map((n) => n.name)).toEqual(['需求获取'])
    expect(stages[1].nodes.map((n) => n.name)).toEqual(['需求规格'])
    expect(stages[2].nodes.map((n) => n.name)).toEqual(['架构设计'])
  })

  it('exposes transparent spaced review intervals and 7-day forecast buckets', () => {
    const previews = getSpacedRatingPreviews()
    expect(previews.map((p) => p.correctText)).toEqual(['10 分钟后', '1 天后', '3 天后', '7 天后'])
    expect(previews.every((p) => p.wrongText === '10 分钟后')).toBe(true)

    const forecast = buildSevenDayReviewForecast(
      [
        { wrongQuestionId: 1, questionId: 10, question: 'Q1', questionType: 'SINGLE', options: [], wrongCount: 1, dueAt: '2026-11-25T08:00:00', previousIntervalMinutes: 10 },
        { wrongQuestionId: 2, questionId: 11, question: 'Q2', questionType: 'SINGLE', options: [], wrongCount: 1, dueAt: '2026-11-28T09:00:00', previousIntervalMinutes: 1440 },
      ],
      [{ wrongQuestionId: 3, questionId: 12, question: 'Q3', questionType: 'SINGLE', options: [], wrongCount: 1, dueAt: '2026-11-26T08:00:00', previousIntervalMinutes: 10 }],
      new Date(2026, 10, 26, 12, 0, 0),
    )

    expect(forecast.pausedCount).toBe(1)
    expect(forecast.buckets).toHaveLength(7)
    expect(forecast.buckets[0].dueCount).toBe(1)
    expect(forecast.buckets[2].dueCount).toBe(1)
  })

  it('selects higher-specificity bridge path over high-degree generic hubs via EF-IDF and keeps provenance on merge', () => {
    const edges = [
      // 泛化大枢纽“通用章节”度数很高（连接 6 个周边节点）
      { source: '问题定义', target: '通用章节', label: '属于', score: 0.85 },
      { source: '通用章节', target: '可行性研究', label: '包含', score: 0.85 },
      { source: '通用章节', target: '概念A', label: '包含', score: 0.7 },
      { source: '通用章节', target: '概念B', label: '包含', score: 0.7 },
      { source: '通用章节', target: '概念C', label: '包含', score: 0.7 },
      { source: '通用章节', target: '概念D', label: '包含', score: 0.7 },
      // 专有桥梁“可行性分析”仅连接起止两端，信息密度更高
      { source: '问题定义', target: '可行性分析', label: '前置于', score: 0.85 },
      { source: '可行性分析', target: '可行性研究', label: '对应', score: 0.85 },
    ]

    const bridge = findEntityBridgePath(edges, '问题定义', '可行性研究')
    expect(bridge.found).toBe(true)
    expect(bridge.candidatePathCount).toBe(2)
    expect(bridge.nodeIds).toEqual(['问题定义', '可行性分析', '可行性研究'])
    expect(bridge.efIdfScore).toBeGreaterThan(0)

    const neighbors = selectSpecificNeighborsForExpansion(
      '问题定义',
      [
        { id: '问题定义', label: '问题定义' },
        { id: '通用章节', label: '通用章节' },
        { id: '可行性分析', label: '可行性分析' },
      ],
      edges,
      1,
    )
    expect(neighbors.map(n => n.id)).toEqual(['可行性分析'])

    const merged = mergeGraphResponses(
      {
        available: true,
        nodes: [{ id: '问题定义', label: '问题定义' }],
        edges: [],
        evidence: [{ subject: '问题定义', predicate: '输出', object: '问题定义报告' }],
      },
      {
        available: true,
        nodes: [{ id: '问题定义报告', label: '问题定义报告' }],
        edges: [],
        evidence: [
          {
            subject: '问题定义',
            predicate: '输出',
            object: '问题定义报告',
            provenance: { section: '可行性研究任务', slideNumbers: [6] },
          },
        ],
      },
    )
    expect(merged.evidence).toHaveLength(1)
    expect((merged.evidence[0] as { provenance?: { slideNumbers?: number[] } }).provenance?.slideNumbers).toEqual([6])
  })

  it('penalizes space-3 BEKO generic hub entities in intermediate bridge paths and expansion picks', () => {
    const edges = [
      { source: '等价类划分', target: '软件测试', label: '属于', score: 0.9 },
      { source: '软件测试', target: '边界值分析', label: '包含', score: 0.9 },
      { source: '等价类划分', target: '输入域分割', label: '核心思路', score: 0.9 },
      { source: '输入域分割', target: '边界值分析', label: '配套方法', score: 0.9 },
    ]
    const bridge = findEntityBridgePath(edges, '等价类划分', '边界值分析')
    expect(bridge.found).toBe(true)
    expect(bridge.nodeIds).toEqual(['等价类划分', '输入域分割', '边界值分析'])

    const picked = selectSpecificNeighborsForExpansion(
      '等价类划分',
      [
        { id: '等价类划分', label: '等价类划分' },
        { id: '软件测试', label: '软件测试' },
        { id: '输入域分割', label: '输入域分割' },
      ],
      edges,
      1,
    )
    expect(picked.map(n => n.id)).toEqual(['输入域分割'])
  })
})
