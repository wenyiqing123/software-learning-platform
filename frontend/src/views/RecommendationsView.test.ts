import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import RecommendationsView from './RecommendationsView.vue'

const learning = vi.hoisted(() => ({ recommendations: vi.fn(), addStudyPlanTodayItem: vi.fn() }))
vi.mock('../api/client', () => ({ learningApi: learning }))

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/recommendations', component: RecommendationsView },
    { path: '/practice', component: { template: '<div />' } },
    { path: '/knowledge', component: { template: '<div />' } },
    { path: '/review', component: { template: '<div />' } },
  ] })
  await router.push('/recommendations')
  await router.isReady()
  const wrapper = mount(RecommendationsView, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.resetAllMocks()
  localStorage.clear()
  learning.recommendations.mockResolvedValue([
    { id: 7, knowledgePointId: 17, title: '先复习数据流图', reason: '当前掌握度较低，且存在待处理错题；建议先完成本节练习。', kind: '薄弱点巩固', score: 0.91, knowledgePoint: '数据流图' },
  ])
})

describe('RecommendationsView', () => {
  it('shows explainable recommendation reasons and preserves context links', async () => {
    const { wrapper, router } = await mountPage()
    expect(wrapper.text()).toContain('基于掌握度、错题与先修关系的可解释规则推荐')
    expect(wrapper.text()).toContain('当前掌握度较低，且存在待处理错题；建议先完成本节练习。')
    expect(wrapper.text()).not.toContain('机器学习知识追踪')
    expect(wrapper.text()).not.toContain('AI 预测掌握度')
    await wrapper.find('button.button-dark').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/practice')
    expect(router.currentRoute.value.query).toEqual({ knowledgePointId: '17' })
    wrapper.unmount()
  })

  it('renders a useful empty state without inventing recommendations', async () => {
    learning.recommendations.mockResolvedValue([])
    const { wrapper, router } = await mountPage()
    expect(wrapper.text()).toContain('当前暂无学习建议')
    await wrapper.findAll('button').at(-1)!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/practice')
    wrapper.unmount()
  })

  it('displays forgetting risk alert badge and review shortcut for decaying topics', async () => {
    learning.recommendations.mockResolvedValueOnce([
      {
        id: 11,
        knowledgePointId: 11,
        title: '需求分析',
        reason: '距上次练习已 14 天，当前记忆保持估值回落至 40%（历史峰值 80%），建议优先复习。',
        kind: '遗忘预警',
        score: 79.2,
        knowledgePoint: '需求分析',
        peakMastery: 80,
        effectiveMastery: 40,
        daysSinceLastPractice: 14,
        reviewUrgency: 'DUE',
      },
    ])
    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('遗忘预警 · 已隔 14 天')
    expect(wrapper.text()).toContain('保持 40% / 峰值 80%')
    expect(wrapper.get('a[href="/review"]').text()).toContain('间隔复习')
    wrapper.unmount()
  })

  it('switches between wheel deck and list view and remembers preference', async () => {
    const { wrapper } = await mountPage()
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)

    await wrapper.get('[data-testid="rec-mode-list"]').trigger('click')
    expect(wrapper.find('.recommendation-list').exists()).toBe(true)
    wrapper.unmount()

    const { wrapper: remounted } = await mountPage()
    expect(remounted.find('.recommendation-list').exists()).toBe(true)
    remounted.unmount()
  })

  it('renders red/yellow/green guided autonomy badges, anti-blind-practice route, and adopts item into study plan', async () => {
    learning.recommendations.mockResolvedValueOnce([
      {
        id: 21,
        knowledgePointId: 21,
        title: '需求边界精读',
        reason: '零作答且小节未读，建议先读课程小节。',
        kind: '入门',
        score: 88,
        knowledgePoint: '需求分析',
        autonomyLevel: 'RED',
        autonomyLabel: '必修筑基',
        srlQuadrant: 'FOUNDATION_NEEDED',
        primaryActionType: 'READING',
        primaryActionLabel: '先精读课程小节',
        primaryRoute: '/courses?courseId=1&sectionId=101',
        courseId: 1,
        sectionId: 101,
      },
    ])
    learning.addStudyPlanTodayItem.mockResolvedValueOnce({ task: { id: 90 }, alreadyExists: false })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/recommendations', component: RecommendationsView },
        { path: '/courses', component: { template: '<div />' } },
        { path: '/study-plan', component: { template: '<div />' } },
        { path: '/practice', component: { template: '<div />' } },
        { path: '/knowledge', component: { template: '<div />' } },
        { path: '/review', component: { template: '<div />' } },
      ],
    })
    await router.push('/recommendations')
    await router.isReady()
    const wrapper = mount(RecommendationsView, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.text()).toContain('必修筑基')
    expect(wrapper.find('button.button-dark').text()).toContain('先精读课程小节')

    await wrapper.get('[data-testid="rec-adopt-plan-21"]').trigger('click')
    await flushPromises()
    expect(learning.addStudyPlanTodayItem).toHaveBeenCalledWith(expect.objectContaining({
      type: 'READING',
      targetId: 101,
      knowledgePointId: 21,
    }))
    expect(wrapper.get('[data-testid="rec-adopt-plan-21"]').text()).toContain('已加入今日计划')
    expect(wrapper.get('[data-testid="rec-goto-plan-21"]').attributes('href')).toBe('/study-plan')

    await wrapper.find('button.button-dark').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/courses')
    expect(router.currentRoute.value.query).toEqual({ courseId: '1', sectionId: '101' })
    wrapper.unmount()
  })
})
