import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import RecommendationsView from '../views/RecommendationsView.vue'
import type { CognitiveDiagnosisPathwayResponse, RediagnosisReport } from '../api/types'

const learning = vi.hoisted(() => ({
  recommendations: vi.fn(),
  cognitiveDiagnosisPathway: vi.fn(),
  startDiagnosisCycle: vi.fn(),
  rediagnoseCycle: vi.fn(),
  addStudyPlanTodayItem: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: learning,
}))

function buildSamplePathway(source: 'LLM_GROUNDED' | 'RULE_FALLBACK' = 'LLM_GROUNDED'): CognitiveDiagnosisPathwayResponse {
  return {
    courseId: 1,
    courseName: '软件工程',
    thresholdPercent: 60,
    profile: {
      profileType: 'FOUNDATION_WEAK',
      profileLabel: '基础知识薄弱型',
      reason: '下游「数据流图DFD」与「用例图」未达标，共享先修「需求分析」偏弱。',
      evidencePoints: ['需求分析', '数据流图DFD'],
    },
    rankedWeakNodes: [],
    pathwaySteps: [
      {
        stepOrder: 1,
        knowledgePointId: 101,
        courseId: 1,
        name: '需求分析',
        graphEntity: '需求分析',
        thetaPercent: 32,
        objectiveScorePercent: 32,
        feynmanScorePercent: 50,
        roleCode: 'PREREQ_FIX',
        roleLabel: '补齐共享先修',
        priorityScore: 0.85,
        priorityBreakdown: {
          rawOutdeg: 2,
          outdegContribution: 0.3,
          gapContribution: 0.34,
          prereqReadyContribution: 0.2,
        },
        prerequisiteNames: [],
        actionType: 'STUDY_MICRO_LESSON',
        actionLabel: '学习证据微课',
        recommendedResource: '已发布证据微课：从真实问题到需求',
        actionRoute: '/micro-lessons?courseId=1&sectionId=201',
        estimatedMinutes: 20,
        reviewUrgency: 'FRESH',
      },
      {
        stepOrder: 2,
        knowledgePointId: 102,
        courseId: 1,
        name: '数据流图DFD',
        graphEntity: '数据流图DFD',
        thetaPercent: 41,
        objectiveScorePercent: 41,
        feynmanScorePercent: null,
        roleCode: 'WEAK_TARGET',
        roleLabel: '核心薄弱攻坚',
        priorityScore: 0.495,
        priorityBreakdown: {
          rawOutdeg: 0,
          outdegContribution: 0,
          gapContribution: 0.295,
          prereqReadyContribution: 0.2,
        },
        prerequisiteNames: ['需求分析'],
        actionType: 'TARGETED_PRACTICE',
        actionLabel: '专项靶向练习',
        recommendedResource: '知识点「数据流图DFD」专项练习题组',
        actionRoute: '/practice?knowledgePointId=102',
        estimatedMinutes: 15,
        reviewUrgency: 'FRESH',
      },
    ],
    cycleDetected: false,
    guidance: {
      overview: '先补齐「需求分析」前置基础，再进入「数据流图DFD」建模巩固。',
      stepAdvice: [
        {
          knowledgePoint: '需求分析',
          focus: '明确业务目标与系统边界约束。',
          resourceTip: '学习已发布证据微课约 20 分钟。',
        },
      ],
      encouragement: '完成推荐步骤后请点击「完成学习并再诊断」查看掌握度增益。',
      source,
      evidenceHighlights: ['需求分析 — 输出 — 软件需求规格说明书'],
    },
    activeCycle: {
      cycleId: 88,
      status: 'ACTIVE',
      thresholdPercent: 60,
      createdAt: '2026-11-30T10:00:00',
      rediagnosedAt: null,
      averageGain: null,
      resolvedWeakCount: 0,
      latestRediagnosis: null,
    },
  }
}

async function mountRecommendations() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/recommendations', component: RecommendationsView },
      { path: '/micro-lessons', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
      { path: '/flashcards', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/study-plan', component: { template: '<div />' } },
    ],
  })
  await router.push('/recommendations')
  await router.isReady()
  const wrapper = mount(RecommendationsView, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.resetAllMocks()
  learning.recommendations.mockResolvedValue([
    { id: 101, knowledgePointId: 101, title: '需求分析', reason: '作为数据流图DFD的前置知识，优先补齐。', kind: '补齐基础', score: 91.5, knowledgePoint: '需求分析' },
  ])
  learning.cognitiveDiagnosisPathway.mockResolvedValue(buildSamplePathway('LLM_GROUNDED'))
})

describe('CognitivePathwayPanel integrated in RecommendationsView', () => {
  it('renders profile diagnosis, formula-3 pathway, guidance source, and routes step CTA cleanly', async () => {
    const { wrapper, router } = await mountRecommendations()

    expect(wrapper.get('[data-testid="diagnosis-profile-label"]').text()).toBe('基础知识薄弱型')
    expect(wrapper.get('[data-testid="pathway-step-101"]').text()).toContain('补齐共享先修')
    expect(wrapper.get('[data-testid="pathway-step-101"]').text()).toContain('费曼复述 50%')
    expect(wrapper.get('[data-testid="pathway-step-102"]').text()).toContain('公式优先级 0.50')
    expect(wrapper.get('[data-testid="guidance-source-badge"]').text()).toBe('AI 循证导学')

    // 确认兼容原有单点推荐 .button-dark 按钮不被抢占
    expect(wrapper.findAll('button.button-dark')).toHaveLength(1)

    await wrapper.get('[data-testid="pathway-go-101"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/micro-lessons')
    expect(router.currentRoute.value.query).toEqual({ courseId: '1', sectionId: '201' })

    wrapper.unmount()
  })

  it('refreshes guidance on demand, shows fallback badge, and runs rediagnosis comparison with resource switching', async () => {
    const { wrapper, router } = await mountRecommendations()

    learning.cognitiveDiagnosisPathway.mockResolvedValueOnce(buildSamplePathway('RULE_FALLBACK'))
    await wrapper.get('[data-testid="pathway-refresh-guidance-btn"]').trigger('click')
    await flushPromises()
    expect(learning.cognitiveDiagnosisPathway).toHaveBeenLastCalledWith(undefined, true)
    expect(wrapper.get('[data-testid="guidance-source-badge"]').text()).toBe('规则引擎离线兜底')

    const report: RediagnosisReport = {
      cycleId: 88,
      rediagnosedAt: '2026-11-30T11:30:00',
      averageGain: 19.0,
      resolvedWeakCount: 1,
      totalTargetCount: 2,
      summary: '共再诊断 2 个核心目标节点：1 个已达到 60% 以上并移出薄弱集，平均掌握度变化 +19.0%。',
      nodeDeltas: [
        {
          knowledgePointId: 101,
          knowledgePointName: '需求分析',
          beforePercent: 32,
          afterPercent: 68,
          deltaPercent: 36,
          outcome: 'RESOLVED',
          outcomeLabel: '已达标（移出薄弱集）',
          adjustedActionLabel: '间隔复习巩固',
          adjustedResource: '已突破 60% 达标线，转入概念闪卡/间隔复习保持记忆',
          adjustedRoute: '/flashcards?courseId=1',
          explanation: '掌握度从 32% 提升至 68%（+36%），已移出当前薄弱集合。',
        },
        {
          knowledgePointId: 102,
          knowledgePointName: '数据流图DFD',
          beforePercent: 41,
          afterPercent: 43,
          deltaPercent: 2,
          outcome: 'NEEDS_REINFORCEMENT',
          outcomeLabel: '二次强化微调',
          adjustedActionLabel: '切换：费曼自检复述',
          adjustedResource: '先用自己的话复述「数据流图DFD」核心关联，排查概念误区',
          adjustedRoute: '/tutor?activity=feynman&entity=%E6%95%B0%E6%8D%AE%E6%B5%81%E5%9B%BEDFD&courseId=1',
          explanation: '本次增幅（+2%）暂不显著且仍低于 60%，系统已切换学习资源类型进行二次强化。',
        },
      ],
    }
    learning.rediagnoseCycle.mockResolvedValueOnce(report)
    learning.cognitiveDiagnosisPathway.mockResolvedValueOnce({
      ...buildSamplePathway('RULE_FALLBACK'),
      activeCycle: {
        ...buildSamplePathway('RULE_FALLBACK').activeCycle,
        latestRediagnosis: report,
      },
    })

    await wrapper.get('[data-testid="pathway-rediagnose-btn"]').trigger('click')
    await flushPromises()

    expect(learning.rediagnoseCycle).toHaveBeenCalledWith(88)
    const reportBox = wrapper.get('[data-testid="rediagnosis-report"]')
    expect(reportBox.text()).toContain('平均变化 +19%')
    expect(reportBox.text()).toContain('已达标（移出薄弱集）')
    expect(reportBox.text()).toContain('二次强化微调')

    await wrapper.get('[data-testid="rediagnosis-action-102"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/tutor')
    expect(router.currentRoute.value.query.activity).toBe('feynman')
    expect(router.currentRoute.value.query.entity).toBe('数据流图DFD')
    expect(router.currentRoute.value.query.courseId).toBe('1')

    wrapper.unmount()
  })

  it('renders chapter mastery comparison bars, pruned prerequisite savings, and adopts pathway step to plan', async () => {
    learning.cognitiveDiagnosisPathway.mockResolvedValueOnce({
      ...buildSamplePathway('LLM_GROUNDED'),
      prunedMasteredCount: 2,
      estimatedSavedMinutes: 30,
      chapterSummaries: [
        { chapterId: 10, chapterName: '需求工程', sortOrder: 1, masteredCount: 2, totalCount: 3, averageMasteryPercent: 72.5 },
        { chapterId: 20, chapterName: '系统设计', sortOrder: 2, masteredCount: 0, totalCount: 2, averageMasteryPercent: 40.0 },
      ],
    })
    learning.addStudyPlanTodayItem.mockResolvedValueOnce({ task: { id: 91 }, alreadyExists: false })

    const { wrapper } = await mountRecommendations()
    expect(wrapper.get('[data-testid="pathway-pruned-savings"]').text())
      .toContain('本次路径已自动跳过 2 个已达标先修节点（预计减少约 30 分钟重复学习步骤）')
    expect(wrapper.get('[data-testid="pathway-chapter-10"]').text()).toContain('需求工程')
    expect(wrapper.get('[data-testid="pathway-chapter-10"]').text()).toContain('72.5% · 2/3 达标')
    expect(wrapper.findAll('button.button-dark')).toHaveLength(1)

    await wrapper.get('[data-testid="pathway-adopt-101"]').trigger('click')
    await flushPromises()
    expect(learning.addStudyPlanTodayItem).toHaveBeenCalledWith(expect.objectContaining({
      type: 'READING',
      knowledgePointId: 101,
    }))
    expect(wrapper.get('[data-testid="pathway-adopt-101"]').text()).toContain('已加入今日计划')
    expect(wrapper.get('[data-testid="pathway-goto-plan-101"]').attributes('href')).toBe('/study-plan')
    wrapper.unmount()
  })
})
