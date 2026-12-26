import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import DashboardView from './DashboardView.vue'
import { resetLearningMetrics } from '../composables/useLearningMetrics'

const learning = vi.hoisted(() => ({
  overview: vi.fn(),
  knowledgePoints: vi.fn(),
  courses: vi.fn(),
  questions: vi.fn(),
  submitAnswer: vi.fn(),
  generateStudyPlan: vi.fn(),
  rememberCtx: vi.fn(),
}))
vi.mock('../api/client', () => ({ learningApi: learning }))
vi.mock('../domain/learningContext', () => ({
  readLastLearningContext: () => ({ courseId: 3, sectionId: 8, entity: '需求分析' }),
  courseHref: () => ({ path: '/courses', query: { courseId: '3', sectionId: '8' } }),
  practiceHref: () => ({ path: '/practice', query: { knowledgePointId: '11', entity: '需求分析' } }),
  rememberLearningContext: (...args: unknown[]) => learning.rememberCtx(...args),
}))

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/', component: DashboardView },
    { path: '/courses', component: { template: '<div />' } },
    { path: '/practice', component: { template: '<div />' } },
    { path: '/knowledge', component: { template: '<div />' } },
    { path: '/tutor', component: { template: '<div />' } },
    { path: '/review', component: { template: '<div />' } },
    { path: '/study-plan', component: { template: '<div />' } },
  ] })
  await router.push('/')
  await router.isReady()
  const wrapper = mount(DashboardView, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  localStorage.clear()
  localStorage.setItem('slp-access-token', 'test-token')
  localStorage.setItem('slp-user-id', '1001')
  resetLearningMetrics()
  vi.clearAllMocks()
  learning.overview.mockResolvedValue({ completed: 4, mastery: 42, wrongCount: 2, accuracy: 75, activity: [] })
  learning.knowledgePoints.mockResolvedValue([{ id: 11, courseId: 3, name: '需求分析', graphEntity: '需求分析', mastery: 42, sortOrder: 1 }])
  learning.courses.mockResolvedValue([
    { id: 2, code: 'ST', name: '软件测试', term: '2026 秋季' },
    { id: 3, code: 'SE', name: '软件工程', term: '2026 秋季' },
  ])
  learning.questions.mockResolvedValue([
    {
      id: 201,
      courseId: 2,
      knowledgePointId: 4,
      type: 'SINGLE',
      stem: '软件测试的核心目标是什么？',
      options: [
        { key: 'A', text: '证明零缺陷' },
        { key: 'B', text: '尽早发现缺陷并评估质量风险' },
      ],
      knowledgePoint: '软件测试',
      difficulty: 1,
    },
    {
      id: 202,
      courseId: 2,
      knowledgePointId: 4,
      type: 'TRUE_FALSE',
      stem: '黑盒测试主要依据外部需求规格设计用例。',
      options: [
        { key: 'TRUE', text: '正确' },
        { key: 'FALSE', text: '错误' },
      ],
      knowledgePoint: '黑盒测试',
      difficulty: 1,
    },
  ])
  learning.submitAnswer.mockResolvedValue({
    questionId: 201,
    correct: true,
    correctAnswer: ['B'],
    explanation: '软件测试用于发现缺陷与评估风险。',
  })
  learning.generateStudyPlan.mockResolvedValue({ id: 91, date: '2026-12-27', budgetMinutes: 15, tasks: [] })
})

describe('DashboardView', () => {
  it('renders overview metrics and context-aware next actions', async () => {
    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('学习概览')
    expect(wrapper.text()).not.toContain('今天，从一个知识点开始')
    expect(wrapper.text()).not.toContain('课程学习空间')
    expect(wrapper.text()).toContain('42%')
    expect(wrapper.text()).toContain('有 2 道错题待处理')
    expect(wrapper.find('.dashboard-hero').exists()).toBe(true)
    expect(wrapper.findAll('.metric-tile')).toHaveLength(4)
    expect(wrapper.find('.section-heading .button-outline').text()).toContain('问问 AI 助教')
    expect(wrapper.find('a.learning-next-card.next-primary').attributes('href')).toContain('/courses')
    expect(wrapper.find('a.learning-next-card').attributes('href')).toContain('/courses')
    expect(wrapper.findAll('a.learning-next-card')[2].attributes('href')).toContain('/practice')
    expect(wrapper.get('[data-testid="dashboard-streak-pill"]').text()).toContain('连续学习 0 天')
    wrapper.unmount()
  })

  it('shows honest unavailable states when learning metrics fail', async () => {
    learning.overview.mockRejectedValue(new Error('offline'))
    learning.knowledgePoints.mockRejectedValue(new Error('offline'))
    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('学习统计暂不可用')
    expect(wrapper.text()).toContain('答题记录暂不可用')
    wrapper.unmount()
  })

  it('renders shape-matched skeleton placeholders while initial dashboard requests are pending', async () => {
    let resolveOverview!: (val: unknown) => void
    let resolvePoints!: (val: unknown) => void
    learning.overview.mockReturnValue(new Promise((res) => { resolveOverview = res }))
    learning.knowledgePoints.mockReturnValue(new Promise((res) => { resolvePoints = res }))

    const router = createRouter({ history: createMemoryHistory(), routes: [
      { path: '/', component: DashboardView },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
    ] })
    await router.push('/')
    await router.isReady()
    const wrapper = mount(DashboardView, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.findAll('[data-testid="content-skeleton"]')).toHaveLength(2)

    resolveOverview({ completed: 4, mastery: 42, wrongCount: 2, accuracy: 75, activity: [] })
    resolvePoints([{ id: 11, courseId: 3, name: '需求分析', graphEntity: '需求分析', mastery: 42, sortOrder: 1 }])
    await flushPromises()

    expect(wrapper.findAll('[data-testid="content-skeleton"]')).toHaveLength(0)
    expect(wrapper.findAll('.path-row')).toHaveLength(1)
    wrapper.unmount()
  })

  it('renders dual-value retention alerts with quick review links and explainable rule copy', async () => {
    learning.overview.mockResolvedValue({
      completed: 8,
      mastery: 70,
      peakMastery: 85,
      effectiveMastery: 44,
      daysSinceLastPractice: 14,
      reviewUrgency: 'DUE',
      wrongCount: 1,
      accuracy: 80,
      activity: [],
    })
    learning.knowledgePoints.mockResolvedValue([
      {
        id: 11,
        courseId: 3,
        name: '需求分析',
        graphEntity: '需求分析',
        mastery: 70,
        peakMastery: 85,
        effectiveMastery: 44,
        daysSinceLastPractice: 14,
        reviewUrgency: 'DUE',
        sortOrder: 1,
      },
    ])

    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('当前保持 44% · 历史峰值 85%')
    const alertBox = wrapper.get('[data-testid="dashboard-retention-alerts"]')
    expect(alertBox.text()).toContain('遗忘预警 · 已隔 14 天')
    expect(alertBox.text()).toContain('需求分析')
    expect(alertBox.get('a[href*="/practice"]').text()).toContain('定向复习')
    expect(alertBox.get('a[href="/review"]').text()).toContain('间隔复习')
    expect(wrapper.get('[data-testid="dashboard-retention-rule"]').text()).toContain('半衰期 14 天')
    expect(wrapper.find('[data-testid="dashboard-onboarding-card"]').exists()).toBe(false)
    expect(learning.courses).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('renders cold-start onboarding card for 0-record learners, keeps session open across starter questions, generates 15m plan, and isolates dismissal per user', async () => {
    learning.overview.mockResolvedValueOnce({ completed: 0, mastery: 0, wrongCount: 0, accuracy: 0, activity: [] })
    // 答完第 1 题触发 learning:changed 后服务端 overview 变为 completed: 1，引导卡在当前破冰会话中仍应保持展开
    learning.overview.mockResolvedValue({ completed: 1, mastery: 85, wrongCount: 0, accuracy: 100, activity: [] })

    const { wrapper, router } = await mountPage()
    const card = wrapper.get('[data-testid="dashboard-onboarding-card"]')
    expect(card.text()).toContain('30 秒选课与首测破冰')

    // 选择“软件测试”课程
    await wrapper.get('[data-testid="onboarding-course-2"]').trigger('click')
    await flushPromises()
    expect(learning.rememberCtx).toHaveBeenCalled()
    expect(learning.questions).toHaveBeenCalledWith(undefined, 2)

    // 作答第 1 道破冰真题并提交判分
    await wrapper.get('[data-testid="onboarding-opt-B"]').trigger('click')
    await wrapper.get('[data-testid="onboarding-submit"]').trigger('click')
    await flushPromises()

    expect(learning.submitAnswer).toHaveBeenCalledWith(201, ['B'])
    // 即使 overview.completed 已升为 1，引导卡也不会在半途突然闪退消失
    expect(wrapper.find('[data-testid="dashboard-onboarding-card"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="dashboard-onboarding-card"]').text()).toContain('回答正确')

    // 一键生成 15 分钟今日计划
    await wrapper.get('[data-testid="onboarding-generate-plan"]').trigger('click')
    await flushPromises()
    expect(learning.generateStudyPlan).toHaveBeenCalledWith(15)
    expect(router.currentRoute.value.path).toBe('/study-plan')

    // 测试按账号收起隔离与跨账号切换恢复
    learning.overview.mockResolvedValue({ completed: 0, mastery: 0, wrongCount: 0, accuracy: 0, activity: [] })
    await wrapper.get('[data-testid="onboarding-dismiss"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="dashboard-onboarding-card"]').exists()).toBe(false)

    // 切换到新学生账号 1002（completed === 0），引导卡重新呈现，零跨号串扰
    localStorage.setItem('slp-user-id', '1002')
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="dashboard-onboarding-card"]').exists()).toBe(true)
    wrapper.unmount()
  })
})
