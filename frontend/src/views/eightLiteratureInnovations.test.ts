import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TeacherQaCopilotBar from '../components/TeacherQaCopilotBar.vue'
import QuestionBankVariantFactoryPanel from '../components/QuestionBankVariantFactoryPanel.vue'
import ObservabilitySimulacraPanel from '../components/ObservabilitySimulacraPanel.vue'
import DialogueTrajectoryPanel from '../components/DialogueTrajectoryPanel.vue'
import ConceptMapBuilderPanel from '../components/ConceptMapBuilderPanel.vue'
import GoalSkillGapPanel from '../components/GoalSkillGapPanel.vue'
import CaseRubricPracticePanel from '../components/CaseRubricPracticePanel.vue'
import TutorDebateSandboxPanel from '../components/TutorDebateSandboxPanel.vue'
import { learningApi } from '../api/client'

vi.mock('../api/client', async () => {
  const actual = await vi.importActual<typeof import('../api/client')>('../api/client')
  return {
    ...actual,
    learningApi: {
      ...actual.learningApi,
      draftTeacherQaReply: vi.fn(),
      knowledgePoints: vi.fn(),
      generateVariantQuestionDrafts: vi.fn(),
      fetchLatestSimulacra: vi.fn(),
      runSimulacraSimulation: vi.fn(),
      getDialogueTrajectory: vi.fn(),
      clearDialogueTrajectory: vi.fn(),
      getConceptMapChallenge: vi.fn(),
      evaluateConceptMap: vi.fn(),
      recordFeynmanDiagnosis: vi.fn(),
      planGoalSkillGap: vi.fn(),
      addStudyPlanTodayItem: vi.fn(),
      generateCaseRubricPrompt: vi.fn(),
      evaluateCaseRubricAnswer: vi.fn(),
      listDebateTopics: vi.fn(),
      startArchitectureDebate: vi.fn(),
      submitDebateVerdict: vi.fn(),
    },
  }
})

const mockedApi = learningApi as unknown as Record<string, ReturnType<typeof vi.fn>>

function createTestRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
    ],
  })
}

describe('eight literature innovations UI components', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockedApi.knowledgePoints.mockResolvedValue([
      { id: 10, courseId: 1, chapterId: 1, name: '黑盒测试', graphEntity: '黑盒测试', sortOrder: 1, mastery: 40 },
    ])
    mockedApi.fetchLatestSimulacra.mockResolvedValue({ available: false, report: null })
    mockedApi.getDialogueTrajectory.mockResolvedValue({
      entries: [],
      totalConceptsTracked: 0,
      methodologyNote: '基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。',
      updatedAt: '',
    })
    mockedApi.listDebateTopics.mockResolvedValue([
      { topicId: 'waterfall-vs-agile', title: '瀑布模型 vs 敏捷迭代', proConcept: '瀑布模型', conConcept: '敏捷迭代', tradeOffPrompt: '如何权衡？' },
    ])
  })

  it('drafts and emits teacher QA copilot reply with rule fallback badge', async () => {
    mockedApi.draftTeacherQaReply.mockResolvedValue({
      strategy: 'SOCRATIC_PROBE',
      strategyLabel: '苏格拉底启发追问型',
      draftReply: '建议先回顾需求分析与概要设计的依赖关系。',
      pedagogicalMoves: ['锚定线索', '启发追问'],
      groundedTriples: ['需求分析 — 前置于 → 概要设计'],
      source: 'RULE_FALLBACK',
      fallbackReason: 'FAITHFULNESS_CONTRADICTION_GUARD',
    })

    const wrapper = mount(TeacherQaCopilotBar, {
      props: { questionId: 5, questionText: '需求和设计谁先？', knowledgePointHint: '需求分析' },
    })
    await wrapper.get('[data-testid="copilot-strategy-SOCRATIC_PROBE"]').trigger('click')
    await wrapper.get('[data-testid="copilot-generate-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('图谱规则兜底草稿')
    expect(wrapper.text()).toContain('已触发图谱忠实度守卫')
    await wrapper.get('[data-testid="copilot-apply-btn"]').trigger('click')
    expect(wrapper.emitted('apply-draft')?.[0]).toEqual(['建议先回顾需求分析与概要设计的依赖关系。'])
  })

  it('synthesizes variant question drafts and emits V12 import JSON', async () => {
    mockedApi.generateVariantQuestionDrafts.mockResolvedValue({
      courseId: 1,
      knowledgePointId: 10,
      knowledgePointName: '黑盒测试',
      bloomLevel: 'APPLY',
      source: 'RULE_FALLBACK',
      graphTripleCount: 3,
      drafts: [{
        draftId: 'vd-1',
        courseId: 1,
        knowledgePointId: 10,
        type: 'SINGLE',
        stem: '关于黑盒测试的正确描述是？',
        options: [{ key: 'A', text: '包含等价类划分' }, { key: 'B', text: '误区 B' }, { key: 'C', text: '误区 C' }, { key: 'D', text: '误区 D' }],
        answer: ['A'],
        explanation: '依据图谱。',
        difficulty: 3,
        bloomLevel: 'APPLY',
        sourceTriple: '黑盒测试 — 包含 → 等价类划分',
        difficultySignals: { bloomLevel: 'APPLY', bloomLabel: '应用', bloomWeight: 3, subgraphTripleCount: 3, entityDegree: 2, distractorPlausibility: 0.8, estimatedDifficulty: 3 },
        distractorRationales: [{ optionKey: 'B', flawType: 'DIRECTION_REVERSAL', flawLabel: '方向颠倒', rationale: '混淆先后' }],
      }],
      importJsonPreview: [{ courseId: 1, knowledgePointId: 10, type: 'SINGLE', answer: ['A'] }],
      notice: '已生成 1 道草稿',
    })

    const wrapper = mount(QuestionBankVariantFactoryPanel, { props: { courseId: 1 } })
    await flushPromises()
    await wrapper.get('[data-testid="vf-generate-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('关于黑盒测试的正确描述是？')
    await wrapper.get('[data-testid="vf-fill-import-btn"]').trigger('click')
    expect(wrapper.emitted('fill-import-json')?.[0]?.[0]).toContain('"type": "SINGLE"')
  })

  it('runs classroom simulacra stress-test and renders booktabs LaTeX boundary note', async () => {
    mockedApi.runSimulacraSimulation.mockResolvedValue({
      available: true,
      report: {
        version: '2026.5-Simulacra-4x3',
        simulatedAt: '2026-12-29T12:00:00Z',
        personaCount: 4,
        turnsPerPersona: 4,
        totalSimulatedTurns: 48,
        armSummaries: [
          { armKey: 'STRATEGY_EVIDENCE_ADAPTIVE', armLabel: '证据自适应策略 (EAPD)', avgFinalUnderstanding: 0.88, avgDeltaUnderstanding: 0.60, avgInteractionLoad: 0.35, misconceptionRepairRate: 1.0, overloadRate: 0.0, avgConvergedTurn: 2.5 },
        ],
        matrix: [],
        latexTable: '\\begin{table}\\toprule\\bottomrule\\end{table}',
        boundaryNote: '确定性模拟学生状态机仿真结果，用于教学策略消融对照，不替代真人受试者随机对照实验结论。',
      },
    })

    const wrapper = mount(ObservabilitySimulacraPanel)
    await flushPromises()
    await wrapper.get('[data-testid="obs-simulacra-run-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('证据自适应策略 (EAPD)')
    expect(wrapper.text()).toContain('不替代真人受试者随机对照实验结论')
  })

  it('displays dialogue trajectory compliance note and supports clearing', async () => {
    mockedApi.getDialogueTrajectory.mockResolvedValue({
      entries: [{ conceptName: '等价类划分', turnsObserved: 3, latestUnderstandingScore: 0.82, emaUnderstandingScore: 0.74, trend: 'IMPROVING', lastAction: 'DIRECT_EXPLAIN', updatedAt: '2026-12-29T12:00:00Z' }],
      totalConceptsTracked: 1,
      methodologyNote: '基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。',
      updatedAt: '2026-12-29T12:00:00Z',
    })
    mockedApi.clearDialogueTrajectory.mockResolvedValue({
      entries: [],
      totalConceptsTracked: 0,
      methodologyNote: '基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。',
      updatedAt: '',
    })

    const wrapper = mount(DialogueTrajectoryPanel)
    await flushPromises()
    expect(wrapper.text()).toContain('等价类划分')
    expect(wrapper.text()).toContain('稳步上升')
    await wrapper.get('[data-testid="dialogue-trajectory-clear-btn"]').trigger('click')
    await flushPromises()
    expect(mockedApi.clearDialogueTrajectory).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('暂无自由问答轨迹记录')
  })

  it('builds concept map edges and evaluates alignment score', async () => {
    mockedApi.getConceptMapChallenge.mockResolvedValue({
      challengeId: 'cm-1',
      topic: '需求分析',
      anchorConcept: '需求分析',
      conceptNodes: ['需求分析', '概要设计', '详细设计'],
      suggestedRelations: ['前置于', '包含'],
      referenceEdgeCount: 2,
      available: true,
      notice: '请自行连线',
    })
    mockedApi.evaluateConceptMap.mockResolvedValue({
      challengeId: 'cm-1',
      topic: '需求分析',
      evaluation: {
        topologyType: 'CHAIN',
        topologyLabel: '线性链状型',
        topologyDescription: '单线连接',
        connectivityRatio: 0.67,
        avgDegree: 1.0,
        crossLinkCount: 0,
        alignmentScore: 76,
        matchedCount: 1,
        reversedCount: 0,
        relationMismatchCount: 0,
        extraneousCount: 0,
        missingCount: 1,
        edgeVerdicts: [{ source: '需求分析', relation: '前置于', target: '概要设计', status: 'MATCHED', suggestion: '一致' }],
        missingKeyEdges: [{ subject: '概要设计', predicate: '前置于', object: '详细设计' }],
        summaryFeedback: '命中一致关系 1 条',
      },
      feynmanCompatibleCovered: 1,
      feynmanCompatibleMissing: 1,
      feynmanCompatibleMisconceptions: 0,
    })

    const wrapper = mount(ConceptMapBuilderPanel, { props: { courseId: 1, defaultTopic: '需求分析' } })
    await wrapper.get('[data-testid="cm-start-btn"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="cm-add-edge-btn"]').trigger('click')
    await wrapper.get('[data-testid="cm-evaluate-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('对齐分 76')
    expect(wrapper.text()).toContain('线性链状型')
  })

  it('plans goal-oriented skill gap pathway and shows skipped mastered count', async () => {
    mockedApi.planGoalSkillGap.mockResolvedValue({
      goalText: '掌握黑盒测试',
      budgetMinutes: 90,
      mappingMode: 'KEYWORD_MATCH',
      matchedTargetNames: ['黑盒测试'],
      totalClosureCount: 3,
      masteredSkipCount: 1,
      gapSkillCount: 2,
      plannedMinutes: 35,
      savedMinutes: 15,
      goalReadinessPercent: 33.3,
      sprintSteps: [{
        stepOrder: 1,
        knowledgePointId: 10,
        courseId: 1,
        name: '黑盒测试',
        roleCode: 'GOAL_SKILL',
        roleLabel: '目标技能',
        thetaPercent: 32,
        estimatedMinutes: 20,
        planType: 'READING',
        actionLabel: '课程章节精读',
        actionRoute: '/practice',
        reason: '直接服务于目标主题',
        withinBudget: true,
      }],
      overflowSteps: [],
      summaryNote: '跳过 1 个已掌握先修',
    })

    const router = createTestRouter()
    const wrapper = mount(GoalSkillGapPanel, {
      props: { courseId: 1 },
      global: { plugins: [router] },
    })
    await wrapper.get('[data-testid="gg-goal-input"]').setValue('掌握黑盒测试')
    await wrapper.get('[data-testid="gg-generate-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('跳过已掌握先修 1 个')
    expect(wrapper.text()).toContain('目标就绪度 33.3%')
  })

  it('generates and evaluates KG-Rubric subjective case assessment', async () => {
    mockedApi.generateCaseRubricPrompt.mockResolvedValue({
      promptId: 'cr-1',
      topic: '黑盒测试',
      scenarioText: '【软件工程开放案例】测试方案评审。',
      maxTotalScore: 55,
      rubricDimensions: [{ criterionId: 'r-1', dimensionLabel: '核心概念界定', maxPoints: 30 }],
      available: true,
      notice: '按图谱 Rubric 核验',
    })
    mockedApi.evaluateCaseRubricAnswer.mockResolvedValue({
      promptId: 'cr-1',
      topic: '黑盒测试',
      report: {
        totalScore: 30,
        maxTotalScore: 55,
        fullCount: 1,
        partialCount: 0,
        missingCount: 1,
        contradictedCount: 0,
        criterionResults: [{ criterionId: 'r-1', dimension: 'CONCEPT_CORE', dimensionLabel: '核心概念界定', title: '说明黑盒测试包含等价类划分', maxPoints: 30, earnedPoints: 30, status: 'FULL', matchedEvidence: '黑盒测试包含等价类划分', gapHint: '完整命中' }],
        brokenLinks: [],
        summaryFeedback: '共 2 项采分点',
      },
      coachingNote: '建议补充边界值分析。',
      coachingSource: 'RULE_FALLBACK',
    })

    const wrapper = mount(CaseRubricPracticePanel)
    await wrapper.get('[data-testid="cr-generate-btn"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="cr-answer-input"]').setValue('黑盒测试包含等价类划分，用于功能验证。')
    await wrapper.get('[data-testid="cr-submit-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('得分 30 / 55')
    expect(wrapper.text()).toContain('建议补充边界值分析')
  })

  it('starts dual-perspective engineering debate and evaluates trade-off verdict', async () => {
    mockedApi.startArchitectureDebate.mockResolvedValue({
      debateId: 'db-1',
      title: '瀑布模型 vs 敏捷迭代',
      advocate: { roleName: '方案倡导者', stanceConcept: '瀑布模型', argumentText: '强调阶段文档基线。', evidenceTriples: ['需求分析 — 前置于 → 概要设计'] },
      reviewer: { roleName: '架构审查官', stanceConcept: '敏捷迭代', argumentText: '强调小步快速响应变化。', evidenceTriples: [] },
      guidingQuestion: '请权衡两者适用场景。',
      source: 'RULE_FALLBACK',
    })
    mockedApi.submitDebateVerdict.mockResolvedValue({
      debateId: 'db-1',
      tradeOffScore: 85,
      mentionsPro: true,
      mentionsCon: true,
      citedEvidenceCount: 1,
      uncoveredConstraints: [],
      feedback: '体现了较好的工程权衡意识。',
      source: 'RULE_FALLBACK',
    })

    const wrapper = mount(TutorDebateSandboxPanel)
    await flushPromises()
    await wrapper.get('[data-testid="debate-topic-waterfall-vs-agile"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('方案倡导者')
    expect(wrapper.text()).toContain('架构审查官')

    await wrapper.get('[data-testid="debate-verdict-input"]').setValue('需求稳定阶段用瀑布模型，变化快时结合敏捷迭代进行权衡。')
    await wrapper.get('[data-testid="debate-verdict-submit"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('权衡思维分 85')
  })
})
