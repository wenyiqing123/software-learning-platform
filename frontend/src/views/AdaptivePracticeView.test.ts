import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import AdaptivePracticeView from './AdaptivePracticeView.vue'

const learning = vi.hoisted(() => ({ adaptivePractice: vi.fn() }))
const http = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('../api/client', () => ({ learningApi: learning, api: http }))

const candidates = [
  {
    questionId: 31,
    stem: '\u6570\u636e\u6d41\u56fe\u4e2d\uff0c\u52a0\u5de5\u7684\u547d\u540d\u5e94\u91c7\u7528\u4ec0\u4e48\u5f62\u5f0f\uff1f',
    knowledgePointId: 4,
    knowledgePointName: '\u6570\u636e\u6d41\u56fe',
    difficulty: 2,
    mastery: 24,
    wrongCount: 2,
    due: true,
    score: 61,
    reason: '\u8be5\u9898\u5173\u8054\u9519\u9898\u5df2\u5230\u590d\u4e60\u65f6\u95f4\uff1b\u5148\u4fee\u77e5\u8bc6\u70b9\u5c1a\u672a\u5b8c\u5168\u638c\u63e1',
  },
]

async function mountPage() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/adaptive-practice', component: AdaptivePracticeView },
      { path: '/practice', component: { template: '<div />' } },
    ],
  })
  await router.push('/adaptive-practice')
  await router.isReady()
  return { wrapper: mount(AdaptivePracticeView, { global: { plugins: [router] } }), router }
}

beforeEach(() => {
  vi.resetAllMocks()
  localStorage.clear()
  http.get.mockResolvedValue({ data: [{ id: 3, name: '\u8f6f\u4ef6\u5de5\u7a0b\u8bfe\u7a0b' }] })
  learning.adaptivePractice.mockResolvedValue(candidates)
})

describe('adaptive practice page', () => {
  it('shows rule-based reasons and links each candidate to the real question', async () => {
    const { wrapper, router } = await mountPage()
    await flushPromises()

    expect(learning.adaptivePractice).toHaveBeenCalledWith({ limit: 10 })
    expect(wrapper.text()).toContain('\u6570\u636e\u6d41\u56fe\u4e2d\uff0c\u52a0\u5de5\u7684\u547d\u540d\u5e94\u91c7\u7528\u4ec0\u4e48\u5f62\u5f0f\uff1f')
    expect(wrapper.text()).toContain('\u8be5\u9898\u5173\u8054\u9519\u9898\u5df2\u5230\u590d\u4e60\u65f6\u95f4')
    expect(wrapper.text()).toContain('\u638c\u63e1\u5ea6 24%')

    await wrapper.get('[data-testid="adaptive-start-31"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/practice?questionId=31')
    wrapper.unmount()
  })

  it('reloads with the selected limit and course filter', async () => {
    const { wrapper } = await mountPage()
    await flushPromises()
    await wrapper.get('[data-testid="adaptive-limit"]').setValue('20')
    await wrapper.get('[data-testid="adaptive-course"]').setValue('3')
    await wrapper.get('button[aria-label="\u5237\u65b0\u4e13\u9879\u7ec3\u4e60"]').trigger('click')
    await flushPromises()
    expect(learning.adaptivePractice).toHaveBeenLastCalledWith({ limit: 20, courseId: 3 })
    wrapper.unmount()
  })

  it('defaults to wheel deck view, keeps batch start action, and persists switch to full list', async () => {
    const { wrapper } = await mountPage()
    await flushPromises()

    expect(wrapper.find('[data-testid="start-adaptive-batch"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="adaptive-mode-deck"]').attributes('aria-pressed')).toBe('true')

    await wrapper.get('[data-testid="adaptive-mode-list"]').trigger('click')
    expect(wrapper.find('.adaptive-list').exists()).toBe(true)
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(false)
    wrapper.unmount()

    const { wrapper: remounted } = await mountPage()
    await flushPromises()
    expect(remounted.find('.adaptive-list').exists()).toBe(true)
    expect(remounted.get('[data-testid="adaptive-mode-list"]').attributes('aria-pressed')).toBe('true')
    remounted.unmount()
  })

  it('paginates full list view with continuous ranking indices, keeps page-size selector visible when totalPages becomes 1, and preserves full batch start', async () => {
    const tenItems = Array.from({ length: 10 }, (_, idx) => ({
      questionId: 100 + idx,
      stem: `自适应题目 ${idx + 1}`,
      knowledgePointId: 4,
      knowledgePointName: '动态规划',
      difficulty: 2,
      mastery: 20,
      wrongCount: 1,
      due: true,
      score: 90 - idx,
      reason: `排序原因 ${idx + 1}`,
    }))
    learning.adaptivePractice.mockResolvedValue(tenItems)

    const { wrapper, router } = await mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="adaptive-mode-list"]').trigger('click')
    expect(wrapper.findAll('[data-testid="adaptive-list-item"]')).toHaveLength(5)
    expect(wrapper.get('[data-testid="adaptive-page-status"]').text()).toBe('第 1 / 2 页 · 共 10 题')
    expect(wrapper.findAll('.adaptive-index').map(n => n.text())).toEqual(['01', '02', '03', '04', '05'])

    // 翻至第 2 页：序号延续 06..10，舞台方向为正向 (+1)
    await wrapper.get('[data-testid="adaptive-page-next"]').trigger('click')
    expect(wrapper.findAll('[data-testid="adaptive-list-item"]')).toHaveLength(5)
    expect(wrapper.get('[data-testid="adaptive-page-status"]').text()).toBe('第 2 / 2 页 · 共 10 题')
    expect(wrapper.findAll('.adaptive-index').map(n => n.text())).toEqual(['06', '07', '08', '09', '10'])
    expect(wrapper.get('.content-swap-stage').attributes('data-swap-dir')).toBe('1')

    // 切回第 1 页方向为反向 (-1)
    await wrapper.get('[data-testid="adaptive-page-prev"]').trigger('click')
    expect(wrapper.findAll('.adaptive-index').map(n => n.text())).toEqual(['01', '02', '03', '04', '05'])
    expect(wrapper.get('.content-swap-stage').attributes('data-swap-dir')).toBe('-1')

    // 切换为 10 题/页：总页数变为 1，但每页条数下拉仍保留可见便于切回 5 题/页
    await wrapper.get('[data-testid="adaptive-page-size"]').setValue('10')
    expect(wrapper.findAll('[data-testid="adaptive-list-item"]')).toHaveLength(10)
    expect(wrapper.get('[data-testid="adaptive-page-status"]').text()).toBe('第 1 / 1 页 · 共 10 题')
    expect(wrapper.find('[data-testid="adaptive-page-prev"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="adaptive-page-size"]').exists()).toBe(true)

    // 切回 5 题/页并翻到第 2 页后刷新重新生成题单，应自动复位回第 1 页
    await wrapper.get('[data-testid="adaptive-page-size"]').setValue('5')
    await wrapper.get('[data-testid="adaptive-page-next"]').trigger('click')
    expect(wrapper.get('[data-testid="adaptive-page-status"]').text()).toContain('第 2 / 2 页')
    await wrapper.get('button[aria-label="刷新专项练习"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="adaptive-page-status"]').text()).toContain('第 1 / 2 页')

    // 顶部连续练习按钮仍携带全部 10 道题
    await wrapper.get('[data-testid="start-adaptive-batch"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query.questionIds).toBe(tenItems.map(i => i.questionId).join(','))
    wrapper.unmount()
  })
})
