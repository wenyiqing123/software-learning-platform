import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import BlackBoxTestLabPanel from '../components/BlackBoxTestLabPanel.vue'
import SrsAmbiguityClinicPanel from '../components/SrsAmbiguityClinicPanel.vue'
import KgParsonsPuzzlePanel from '../components/KgParsonsPuzzlePanel.vue'
import SeLifecycleStudioPanel from '../components/SeLifecycleStudioPanel.vue'
import AdminAgentObservabilityView from './AdminAgentObservabilityView.vue'

const apiMocks = vi.hoisted(() => ({
  listBlackBoxLabCases: vi.fn(),
  evaluateBlackBoxLab: vi.fn(),
  listSrsClinicCases: vi.fn(),
  evaluateSrsClinic: vi.fn(),
  generateParsonsPuzzle: vi.fn(),
  verifyParsonsPuzzle: vi.fn(),
  fetchAgentObservabilityOverview: vi.fn(),
  fetchLatestGoldenEval: vi.fn(),
  runGoldenEval: vi.fn(),
  fetchLatestSimulacra: vi.fn(),
}))

vi.mock('../api/client', () => ({
  apiError: (_cause: unknown, fallback: string) => fallback,
  learningApi: apiMocks,
}))

describe('Stage 12 SE V-model studio and observability lab card', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    apiMocks.listBlackBoxLabCases.mockResolvedValue([
      {
        caseId: 'exam-grade-tier',
        title: '考试成绩百分制分档',
        difficulty: '基础',
        specification: '0-100 整数成绩分档',
        inputFormatHint: '单个整数，如：85',
        exampleInput: '85',
        validPartitionCount: 4,
        invalidPartitionCount: 3,
        boundaryTargetCount: 7,
        relatedConcepts: ['等价类划分', '边界值分析'],
      },
    ])
    apiMocks.evaluateBlackBoxLab.mockResolvedValue({
      evaluation: {
        caseId: 'exam-grade-tier',
        score: 92,
        passed: true,
        validEpCoverage: 1,
        invalidEpCoverage: 1,
        onPointCoverage: 1,
        offPointCoverage: 1,
        inPointCoverage: 1,
        bvaCoverage: 1,
        submittedCount: 1,
        uniqueInputCount: 1,
        redundantCaseCount: 0,
        items: [{ id: 'ep-g-b', category: 'EP_VALID', label: '良好档 [80,89]', covered: true }],
        missedHints: [],
        summaryFeedback: '覆盖表现良好',
        relatedConcepts: ['等价类划分'],
      },
      graphAvailable: true,
      groundedEvidence: ['等价类划分 — 配合 → 边界值分析'],
      coachingNote: '建议迁移至单元测试断言。',
    })
    apiMocks.listSrsClinicCases.mockResolvedValue([
      {
        caseId: 'login-fast-response',
        title: '登录响应时间未量化',
        difficulty: '基础',
        rawRequirement: '系统应快速完成登录验证。',
        contextNote: '认证模块 SRS 草案',
        tagOptions: [
          { tagKey: 'VAGUE_ADJECTIVE', label: '模糊形容词 / 主观表述' },
          { tagKey: 'UNQUANTIFIED_NFR', label: '非功能指标未量化' },
        ],
      },
    ])
    apiMocks.evaluateSrsClinic.mockResolvedValue({
      evaluation: {
        caseId: 'login-fast-response',
        score: 90,
        passed: true,
        tagF1: 1,
        matchedTags: ['VAGUE_ADJECTIVE', 'UNQUANTIFIED_NFR'],
        missedTags: [],
        wrongTags: [],
        quantifiedMetricsFound: 2,
        hasTestableCondition: true,
        remainingVagueTerms: [],
        feedbackSummary: '诊断与改写达标',
        referenceRewrite: '当 500 并发登录时 P95 <= 1.5s。',
        relatedConcepts: ['需求分析'],
      },
      graphAvailable: false,
      groundedEvidence: [],
      coachingNote: '可作为黑盒测试设计输入。',
    })
    apiMocks.generateParsonsPuzzle.mockResolvedValue({
      sessionId: 'prs_1',
      topic: '软件开发 V 模型',
      difficulty: 'STANDARD',
      source: 'SE_TEMPLATE_FALLBACK',
      graphAvailable: false,
      promptInstruction: '请排除 1 项干扰并排序',
      blocks: [
        { stepId: 's2', text: '概要设计', locked: false },
        { stepId: 's1', text: '需求分析', locked: false },
        { stepId: 'd1', text: '跳过评审直接上线', locked: false },
      ],
      expectedValidCount: 2,
      distractorCount: 1,
      academicNote: '经典软件工程生命周期流程模板',
    })
    apiMocks.verifyParsonsPuzzle.mockResolvedValue({
      sessionId: 'prs_1',
      verification: {
        score: 100,
        passed: true,
        exactMatch: true,
        kendallConsistency: 1,
        distractorExclusionRate: 1,
        inversionCount: 0,
        includedDistractors: [],
        firstMisplacedStepLabel: '',
        feedback: '完全正确！',
      },
      expectedOrderLabels: ['需求分析', '概要设计'],
    })
    apiMocks.fetchLatestGoldenEval.mockResolvedValue({ available: false, report: null })
    apiMocks.fetchLatestSimulacra.mockResolvedValue({ available: false, report: null })
    apiMocks.fetchAgentObservabilityOverview.mockResolvedValue({
      runtime: {
        agentScopeEnabled: true,
        sessionStoreMode: 'redis',
        studioEnabled: false,
        studioStatus: 'DISABLED',
        studioUrlConfigured: false,
        studioProject: 'slp',
        studioDroppedReports: 0,
        lastReportAt: null,
        lastErrorSummary: '',
      },
      summary: {
        totalRuns: 5,
        successRuns: 5,
        failedRuns: 0,
        degradedRuns: 0,
        avgDurationMs: 200,
        p95DurationMs: 400,
        totalEstimatedTokens: 0,
        socraticRuns: 0,
        socraticRatio: 0,
        feynmanRuns: 0,
        feynmanConvergedCount: 0,
        parallelFanoutRuns: 0,
        avgFanoutWallClockMs: 0,
        workspaceFileOperations: 0,
      },
      subAgents: [],
      tools: [],
      hitl: { totalProposals: 0, pendingCount: 0, approvedCount: 0, rejectedCount: 0, expiredCount: 0, failedCount: 0, approvalRate: 0 },
      recentTraces: [],
      complianceNotice: '仅展示去标识化统计',
      generatedAt: '2026-12-30T05:00:00Z',
      pedagogyLabStats: [
        {
          labKey: 'BLACKBOX_TEST_LAB',
          labLabel: '黑盒 EP/BVA 测试台',
          totalRuns: 7,
          passedRuns: 6,
          degradedRuns: 1,
          passRate: 85.7,
          avgScore: 88.2,
          avgDurationMs: 14,
        },
      ],
    })
  })

  it('submits black-box EP/BVA test inputs and displays ON/OFF/IN coverage report', async () => {
    const wrapper = mount(BlackBoxTestLabPanel)
    await flushPromises()
    await wrapper.get('[data-testid="bb-fill-example-btn"]').trigger('click')
    await wrapper.get('[data-testid="bb-submit-btn"]').trigger('click')
    await flushPromises()
    expect(apiMocks.evaluateBlackBoxLab).toHaveBeenCalledOnce()
    expect(wrapper.get('[data-testid="bb-evaluation-report"]').text()).toContain('92 分')
    expect(wrapper.get('[data-testid="bb-evaluation-report"]').text()).toContain('覆盖达标')
  })

  it('diagnoses SRS ambiguity tags and verifies measurable rewrite', async () => {
    const wrapper = mount(SrsAmbiguityClinicPanel)
    await flushPromises()
    await wrapper.get('[data-testid="srs-tag-VAGUE_ADJECTIVE"]').trigger('click')
    await wrapper.get('[data-testid="srs-tag-UNQUANTIFIED_NFR"]').trigger('click')
    await wrapper.get('[data-testid="srs-rewrite-input"]').setValue('当 500 并发登录时 P95 响应时间 <= 1.5s。')
    await wrapper.get('[data-testid="srs-submit-btn"]').trigger('click')
    await flushPromises()
    expect(apiMocks.evaluateSrsClinic).toHaveBeenCalledOnce()
    expect(wrapper.get('[data-testid="srs-evaluation-report"]').text()).toContain('90 分')
  })

  it('generates KG Parsons puzzle, reorders steps, excludes distractor, and verifies', async () => {
    const wrapper = mount(KgParsonsPuzzlePanel)
    await flushPromises()
    await wrapper.get('[data-testid="pr-generate-btn"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="pr-up-s1"]').trigger('click')
    await wrapper.get('[data-testid="pr-exclude-d1"]').trigger('click')
    await wrapper.get('[data-testid="pr-verify-btn"]').trigger('click')
    await flushPromises()
    expect(apiMocks.verifyParsonsPuzzle).toHaveBeenCalledWith({
      sessionId: 'prs_1',
      submittedStepIds: ['s1', 's2'],
    })
    expect(wrapper.get('[data-testid="pr-verification-report"]').text()).toContain('100 分')
  })

  it('switches SeLifecycleStudioPanel tabs and renders observability lab stats card', async () => {
    const studio = mount(SeLifecycleStudioPanel, { props: { initialSubTab: 'blackbox-test' } })
    await flushPromises()
    expect(studio.find('[data-testid="blackbox-test-lab-panel"]').exists()).toBe(true)
    await studio.get('[data-testid="se-subtab-srs"]').trigger('click')
    await flushPromises()
    expect(studio.find('[data-testid="srs-ambiguity-clinic-panel"]').exists()).toBe(true)
    await studio.get('[data-testid="se-subtab-parsons"]').trigger('click')
    await flushPromises()
    expect(studio.find('[data-testid="kg-parsons-puzzle-panel"]').exists()).toBe(true)

    const obs = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()
    const card = obs.get('[data-testid="obs-pedagogy-labs-card"]')
    expect(card.text()).toContain('黑盒 EP/BVA 测试台')
    expect(card.text()).toContain('85.7%')
    expect(obs.get('[data-testid="agent-obs-golden-eval-panel"]').text()).toContain('13 套 96 例')
  })
})
