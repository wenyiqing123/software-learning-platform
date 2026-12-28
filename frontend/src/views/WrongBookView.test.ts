import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import WrongBookView from './WrongBookView.vue'
import * as studyExport from '../domain/studyExport'

const learning = vi.hoisted(() => ({ wrongBook: vi.fn(), markWrongMastered: vi.fn() }))
vi.mock('../api/client', () => ({ learningApi: learning }))
vi.mock('../components/LearningContextActions.vue', () => ({ default: { template: '<span />' } }))

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/wrong-book', component: WrongBookView },
    { path: '/practice', component: { template: '<div />' } },
    { path: '/tutor', component: { template: '<div />' } },
  ] })
  await router.push('/wrong-book')
  await router.isReady()
  const wrapper = mount(WrongBookView, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.resetAllMocks()
  localStorage.clear()
  learning.wrongBook.mockResolvedValue([
    { id: 21, questionId: 101, question: '数据流图加工如何命名？', knowledgePoint: '数据流图', wrongCount: 2, status: 'UNMASTERED' },
    { id: 22, questionId: 102, question: '需求分析的交付文档是什么？', knowledgePoint: '需求分析', wrongCount: 1, status: 'UNMASTERED' },
  ])
  learning.markWrongMastered.mockResolvedValue(undefined)
})

describe('WrongBookView', () => {
  it('renders personal wrong questions, filters them and opens targeted practice', async () => {
    const { wrapper, router } = await mountPage()
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(2)
    await wrapper.get('input[placeholder="搜索题目或知识点"]').setValue('需求分析')
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(1)
    await wrapper.find('article.wrong-row button.button-outline').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/practice')
    expect(router.currentRoute.value.query).toEqual({ questionId: '102', wrongItemId: '22' })
    wrapper.unmount()
  })

  it('launches timed wrong-book mock exam with filtered pending question ids', async () => {
    const { wrapper, router } = await mountPage()
    await wrapper.get('[data-testid="wrong-timed-exam"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/practice')
    expect(router.currentRoute.value.query).toEqual({
      mode: 'exam',
      source: 'wrong-book',
      questionIds: '101,102',
    })
    wrapper.unmount()
  })

  it('removes a question only after the mastered request succeeds', async () => {
    const { wrapper } = await mountPage()
    await wrapper.find('button[title="标记为已掌握"]').trigger('click')
    await flushPromises()
    expect(learning.markWrongMastered).toHaveBeenCalledWith(21)
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(1)
    wrapper.unmount()
  })

  it('exports markdown handout and prints wrong-book list', async () => {
    vi.useFakeTimers()
    const createObjectURL = vi.fn(() => 'blob:mock-wrong')
    const revokeObjectURL = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, writable: true, value: createObjectURL })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, writable: true, value: revokeObjectURL })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const printSpy = vi.spyOn(window, 'print').mockImplementation(() => {})

    const { wrapper } = await mountPage()
    await wrapper.get('[data-testid="wrong-export-md"]').trigger('click')
    expect(createObjectURL).toHaveBeenCalledTimes(1)
    expect(clickSpy).toHaveBeenCalledTimes(1)
    expect(revokeObjectURL).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1000)
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:mock-wrong')

    await wrapper.get('[data-testid="wrong-print"]').trigger('click')
    expect(printSpy).toHaveBeenCalledTimes(1)

    vi.useRealTimers()
    vi.restoreAllMocks()
    wrapper.unmount()
  })

  it('aggregates deterministic knowledge-point distribution pills and filters rows on click', async () => {
    learning.wrongBook.mockResolvedValue([
      { id: 21, questionId: 101, question: '数据流图加工如何命名？', knowledgePoint: '数据流图', wrongCount: 3, status: 'UNMASTERED' },
      { id: 22, questionId: 102, question: '需求分析的交付文档是什么？', knowledgePoint: '需求分析', wrongCount: 1, status: 'UNMASTERED' },
      { id: 23, questionId: 103, question: '外部实体符号代表什么？', knowledgePoint: '数据流图', wrongCount: 2, status: 'UNMASTERED' },
    ])

    const { wrapper } = await mountPage()
    const dist = wrapper.get('[data-testid="wrong-kp-distribution"]')
    expect(dist.text()).toContain('3 题分布于 2 个知识点')

    const dfdPill = wrapper.get('[data-testid="wrong-kp-pill-数据流图"]')
    expect(dfdPill.text()).toContain('2 题 · 67%')
    expect(dfdPill.text()).toContain('错 5 次')

    await dfdPill.trigger('click')
    expect(dfdPill.classes()).toContain('active')
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(2)

    await dfdPill.trigger('click')
    expect(dfdPill.classes()).not.toContain('active')
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(3)
    wrapper.unmount()
  })

  it('navigates to /tutor with question stem prefill without triggering LLM request or leaking answers', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    const { wrapper, router } = await mountPage()

    await wrapper.get('[data-testid="wrong-ask-tutor-21"]').trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/tutor')
    expect(router.currentRoute.value.query.entity).toBe('数据流图')
    const prompt = String(router.currentRoute.value.query.prompt || '')
    expect(prompt).toContain('数据流图加工如何命名？')
    expect(prompt).toContain('梳理关键概念边界与解题思路')
    expect(prompt).not.toContain('标准答案')
    expect(fetchSpy).not.toHaveBeenCalled()

    vi.restoreAllMocks()
    wrapper.unmount()
  })

  it('switches between full list and wheel deck view and persists choice', async () => {
    const { wrapper } = await mountPage()
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(2)
    expect(wrapper.get('[data-testid="wrong-mode-list"]').attributes('aria-pressed')).toBe('true')

    await wrapper.get('[data-testid="wrong-mode-deck"]').trigger('click')
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="wrong-ask-tutor-21"]').exists()).toBe(true)
    wrapper.unmount()

    // 重新挂载应记忆上次“滚轮聚焦”选择
    const { wrapper: remounted } = await mountPage()
    expect(remounted.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    expect(remounted.get('[data-testid="wrong-mode-deck"]').attributes('aria-pressed')).toBe('true')

    await remounted.get('[data-testid="wrong-mode-list"]').trigger('click')
    expect(remounted.findAll('article.wrong-row')).toHaveLength(2)
    remounted.unmount()
  })

  it('paginates list view at 8 items per page while exporting all filtered wrong questions in Markdown', async () => {
    const elevenRows = Array.from({ length: 11 }, (_, idx) => ({
      id: 100 + idx + 1,
      questionId: 500 + idx + 1,
      question: `错题题干-${String(idx + 1).padStart(2, '0')}`,
      knowledgePoint: idx < 9 ? '黑盒测试' : '白盒测试',
      wrongCount: 1,
      status: 'UNMASTERED',
    }))
    learning.wrongBook.mockResolvedValueOnce(elevenRows)

    const buildSpy = vi.spyOn(studyExport, 'buildWrongBookMarkdown')
    const downloadSpy = vi.spyOn(studyExport, 'triggerMarkdownDownload').mockImplementation(() => {})

    const { wrapper } = await mountPage()
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(8)
    expect(wrapper.get('[data-testid="wrong-pagination"]').text()).toContain('第 1 / 2 页')

    // 导出讲义必须消费全量 11 条过滤集，而非当前页 8 条切片
    await wrapper.get('[data-testid="wrong-export-md"]').trigger('click')
    expect(buildSpy).toHaveBeenCalledTimes(1)
    expect(buildSpy.mock.calls[0][0]).toHaveLength(11)
    expect(downloadSpy).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="wrong-page-next"]').trigger('click')
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(3)
    expect(wrapper.text()).toContain('错题题干-11')

    // 筛选仅剩 2 条时自动归第 1 页并隐藏分页栏
    await wrapper.get('[data-testid="wrong-kp-pill-白盒测试"]').trigger('click')
    expect(wrapper.findAll('article.wrong-row')).toHaveLength(2)
    expect(wrapper.find('[data-testid="wrong-pagination"]').exists()).toBe(false)

    buildSpy.mockRestore()
    downloadSpy.mockRestore()
    wrapper.unmount()
  })

  it('renders load error and retry button when initial wrong-book fetch fails', async () => {
    learning.wrongBook.mockRejectedValueOnce(new Error('network down'))
    const { wrapper } = await mountPage()

    expect(wrapper.text()).toContain('暂时无法读取错题')
    expect(wrapper.text()).toContain('重试加载')
    wrapper.unmount()
  })
})
