import { describe, expect, it } from 'vitest'
import {
  buildPrerequisiteRoadmapStages,
  buildSevenDayReviewForecast,
  computeNodeDegrees,
  computeRoadmapColumns,
  computeRoadmapStageStats,
  computeRoadmapStageTransition,
  findEntityBridgePath,
  getSpacedRatingPreviews,
  mergeGraphResponses,
  paginateRoadmapStageNodes,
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

  it('computes stage progress stats with clamped three-state percentages and alert counts', () => {
    const emptyStats = computeRoadmapStageStats({ stageIndex: 1, title: '第 1 阶段 · 基础起点', nodes: [] })
    expect(emptyStats).toMatchObject({
      totalCount: 0,
      masteredCount: 0,
      inProgressCount: 0,
      blockedCount: 0,
      upNextCount: 0,
      alertCount: 0,
      masteredPercent: 0,
      inProgressPercent: 0,
      avgEffectiveMastery: 0,
      avgPeakMastery: 0,
      state: 'pending',
    })

    // 1 mastered (33%), 2 in progress (67% -> total 100%)
    const activeStats = computeRoadmapStageStats({
      stageIndex: 1,
      title: '第 1 阶段 · 基础起点',
      nodes: [
        { id: 1, courseId: 1, chapterId: 1, name: 'MySQL', graphEntity: 'MySQL', mastery: 100, peakMastery: 100, effectiveMastery: 58, daysSinceLastPractice: 11, reviewUrgency: 'FADING', attemptCount: 4, correctCount: 4, dueReviewCount: 0, status: 'MASTERED', prerequisiteIds: [] },
        { id: 2, courseId: 1, chapterId: 1, name: '软件测试', graphEntity: '软件测试', mastery: 50, peakMastery: 50, effectiveMastery: 25, attemptCount: 2, correctCount: 1, dueReviewCount: 1, status: 'IN_PROGRESS', prerequisiteIds: [] },
        { id: 3, courseId: 1, chapterId: 1, name: 'HTTP协议', graphEntity: 'HTTP协议', mastery: 10, attemptCount: 1, correctCount: 0, dueReviewCount: 0, status: 'IN_PROGRESS', prerequisiteIds: [] },
      ],
    })
    expect(activeStats.masteredCount).toBe(1)
    expect(activeStats.inProgressCount).toBe(2)
    expect(activeStats.alertCount).toBe(2)
    expect(activeStats.masteredPercent).toBe(33)
    expect(activeStats.inProgressPercent).toBe(67)
    expect(activeStats.masteredPercent + activeStats.inProgressPercent).toBeLessThanOrEqual(100)
    expect(activeStats.avgEffectiveMastery).toBe(Math.round((58 + 25 + 10) / 3))
    expect(activeStats.avgPeakMastery).toBe(Math.round((100 + 50 + 10) / 3))
    expect(activeStats.state).toBe('active')

    // Rounding clamp guard: 2 mastered (67%) + 1 inProgress (33%) -> 100%; 1 mastered (20%) + 4 inProgress (80%)
    const clampedStats = computeRoadmapStageStats({
      stageIndex: 2,
      title: '第 2 阶段 · 进阶路径',
      nodes: [
        { id: 10, courseId: 1, chapterId: 1, name: 'A', graphEntity: 'A', mastery: 90, attemptCount: 2, correctCount: 2, dueReviewCount: 0, status: 'MASTERED', prerequisiteIds: [] },
        { id: 11, courseId: 1, chapterId: 1, name: 'B', graphEntity: 'B', mastery: 90, attemptCount: 2, correctCount: 2, dueReviewCount: 0, status: 'MASTERED', prerequisiteIds: [] },
      ],
    })
    expect(clampedStats.state).toBe('completed')
    expect(clampedStats.masteredPercent).toBe(100)
    expect(clampedStats.inProgressPercent).toBe(0)

    const pendingStats = computeRoadmapStageStats({
      stageIndex: 3,
      title: '第 3 阶段 · 进阶路径',
      nodes: [
        { id: 20, courseId: 1, chapterId: 1, name: 'C', graphEntity: 'C', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'BLOCKED', prerequisiteIds: [10] },
      ],
    })
    expect(pendingStats.state).toBe('pending')
    expect(pendingStats.blockedCount).toBe(1)
  })

  it('computes cross-stage transitions with deduplicated prerequisite edges and fallbacks', () => {
    const stage1 = {
      stageIndex: 1,
      title: '第 1 阶段 · 基础起点',
      nodes: [
        { id: 1, courseId: 1, chapterId: 1, name: 'A', graphEntity: 'A', mastery: 100, attemptCount: 3, correctCount: 3, dueReviewCount: 0, status: 'MASTERED' as const, prerequisiteIds: [] },
        { id: 2, courseId: 1, chapterId: 1, name: 'B', graphEntity: 'B', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'UP_NEXT' as const, prerequisiteIds: [] },
      ],
    }
    const stage2 = {
      stageIndex: 2,
      title: '第 2 阶段 · 进阶路径',
      nodes: [
        { id: 3, courseId: 1, chapterId: 1, name: 'C', graphEntity: 'C', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'UP_NEXT' as const, prerequisiteIds: [1] },
        { id: 4, courseId: 1, chapterId: 1, name: 'D', graphEntity: 'D', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'BLOCKED' as const, prerequisiteIds: [2] },
      ],
    }
    // 1->3 appears in both prerequisiteIds and allEdges, should deduplicate to 2 unique cross-stage edges
    const transition = computeRoadmapStageTransition(stage1, stage2, [
      { source: 1, target: 3, relation: '先修' },
      { source: 2, target: 4, relation: '先修' },
      { source: 3, target: 4, relation: '同阶边忽略' },
    ])
    expect(transition.crossEdgeCount).toBe(2)
    expect(transition.unlockedNextCount).toBe(1)
    expect(transition.nextTotalCount).toBe(2)
    expect(transition.unlockedPercent).toBe(50)
    expect(transition.fromMasteredPercent).toBe(50)
    expect(transition.status).toBe('progress')
    expect(transition.summaryLabel).toBe('跨阶先修 2 条 · 下阶已解锁 1/2')

    const unlockedAll = computeRoadmapStageTransition(
      { ...stage1, nodes: [stage1.nodes[0]] },
      { ...stage2, nodes: [stage2.nodes[0]] },
      [{ source: 1, target: 3, relation: '先修' }],
    )
    expect(unlockedAll.status).toBe('complete')
    expect(unlockedAll.summaryLabel).toBe('跨阶先修 1 条 · 下一阶已全部解锁')

    const noEdges = computeRoadmapStageTransition(
      { ...stage1, nodes: [stage1.nodes[1]] },
      { ...stage2, nodes: [{ ...stage2.nodes[1], prerequisiteIds: [] }] },
      [],
    )
    expect(noEdges.crossEdgeCount).toBe(0)
    expect(noEdges.status).toBe('locked')
    expect(noEdges.summaryLabel).toBe('第 1 阶段达成 0% · 推进至第 2 阶段')
  })

  it('computes responsive roadmap columns and paginates stage nodes with print bypass', () => {
    expect(computeRoadmapColumns(0)).toBe(3)
    expect(computeRoadmapColumns(Number.NaN)).toBe(3)
    expect(computeRoadmapColumns(900)).toBe(3)
    expect(computeRoadmapColumns(684)).toBe(3)
    expect(computeRoadmapColumns(683)).toBe(2)
    expect(computeRoadmapColumns(452)).toBe(2)
    expect(computeRoadmapColumns(451)).toBe(1)
    expect(computeRoadmapColumns(320)).toBe(1)

    const items = [1, 2, 3, 4, 5, 6, 7, 8, 9]
    const p1 = paginateRoadmapStageNodes(items, 1, 6)
    expect(p1).toEqual({ items: [1, 2, 3, 4, 5, 6], page: 1, totalPages: 2, startIndex: 1, endIndex: 6, pageSize: 6 })

    const p2Clamped = paginateRoadmapStageNodes(items, 99, 6)
    expect(p2Clamped).toEqual({ items: [7, 8, 9], page: 2, totalPages: 2, startIndex: 7, endIndex: 9, pageSize: 6 })

    const pPrint = paginateRoadmapStageNodes(items, 2, 3, true)
    expect(pPrint).toEqual({ items, page: 1, totalPages: 1, startIndex: 1, endIndex: 9, pageSize: 9 })

    const pEmpty = paginateRoadmapStageNodes([], 1, 6)
    expect(pEmpty).toEqual({ items: [], page: 1, totalPages: 1, startIndex: 0, endIndex: 0, pageSize: 6 })
  })
})
