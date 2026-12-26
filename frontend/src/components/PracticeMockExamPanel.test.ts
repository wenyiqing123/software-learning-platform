import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import PracticeMockExamPanel from './PracticeMockExamPanel.vue'

const mockApi = vi.hoisted(() => ({
  courses: vi.fn(),
  questions: vi.fn(),
  submitAnswer: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: mockApi,
}))

async function mountPanel() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/practice', component: PracticeMockExamPanel },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/wrong-book', component: { template: '<div />' } },
    ],
  })
  await router.push('/practice?mode=exam')
  await router.isReady()
  const wrapper = mount(PracticeMockExamPanel, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

describe('PracticeMockExamPanel', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    localStorage.setItem('slp-user-id', '42')
    mockApi.courses.mockResolvedValue([
      { id: 2, code: 'ST', name: '软件测试', term: '2026 秋季' },
    ])
    mockApi.questions.mockResolvedValue([
      {
        id: 101,
        courseId: 2,
        knowledgePointId: 11,
        type: 'SINGLE',
        stem: '等价类划分属于哪类测试方法？',
        options: [
          { key: 'A', text: '黑盒测试' },
          { key: 'B', text: '白盒测试' },
        ],
        knowledgePoint: '黑盒测试',
      },
      {
        id: 102,
        courseId: 2,
        knowledgePointId: 12,
        type: 'TRUE_FALSE',
        stem: '测试用例需要包含预期输出。',
        options: [
          { key: 'TRUE', text: '正确' },
          { key: 'FALSE', text: '错误' },
        ],
        knowledgePoint: '软件测试',
      },
    ])
    mockApi.submitAnswer.mockImplementation(async (qId: number, ans: string[]) => ({
      questionId: qId,
      correct: qId === 101 && ans[0] === 'A',
      correctAnswer: qId === 101 ? ['A'] : ['TRUE'],
      explanation: '服务端判分说明。',
    }))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('hides grading feedback during exam, submits answered questions on hand-in, scores unanswered honestly as 0, and supports session purge', async () => {
    const { wrapper } = await mountPanel()

    await wrapper.get('[data-testid="mock-exam-start"]').trigger('click')
    await flushPromises()

    // 答题期间绝不提前调用判分接口，也不显示答案/解析剧透
    expect(wrapper.get('[data-testid="mock-exam-countdown"]').text()).toBe('10:00')
    await wrapper.get('[data-testid="mock-exam-opt-A"]').trigger('click')
    await flushPromises()
    expect(mockApi.submitAnswer).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('服务端判分说明')

    // 倒计时推进 5 秒
    await vi.advanceTimersByTimeAsync(5000)
    expect(wrapper.get('[data-testid="mock-exam-countdown"]').text()).toBe('09:55')

    // 仅作答第 1 题，跳过第 2 题直接交卷
    await wrapper.get('[data-testid="mock-exam-submit"]').trigger('click')
    await flushPromises()

    expect(mockApi.submitAnswer).toHaveBeenCalledTimes(1)
    expect(mockApi.submitAnswer).toHaveBeenCalledWith(101, ['A'])
    const report = wrapper.get('[data-testid="mock-exam-result"]')
    expect(report.text()).toContain('50 分')
    expect(report.text()).toContain('未作答 1 题')
    expect(report.text()).toContain('测试用例需要包含预期输出')

    // 切号清空考场状态
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="mock-exam-start"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('auto-submits exam when countdown reaches zero', async () => {
    const { wrapper } = await mountPanel()
    await wrapper.get('[data-testid="mock-exam-start"]').trigger('click')
    await flushPromises()

    await vi.advanceTimersByTimeAsync(601 * 1000)
    await flushPromises()

    expect(wrapper.find('[data-testid="mock-exam-result"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="mock-exam-result"]').text()).toContain('已到时间自动交卷')
    wrapper.unmount()
  })

  it('supports preset wrong-book question ids for timed wrong-question drills', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/practice', component: PracticeMockExamPanel },
        { path: '/knowledge', component: { template: '<div />' } },
        { path: '/wrong-book', component: { template: '<div />' } },
      ],
    })
    await router.push('/practice?mode=exam&source=wrong-book&questionIds=102')
    await router.isReady()
    const wrapper = mount(PracticeMockExamPanel, {
      props: { presetQuestionIds: [102], presetTitle: '错题专测' },
      global: { plugins: [router] },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('错题专测（共 1 题）')
    expect(wrapper.find('[data-testid="mock-exam-course"]').exists()).toBe(false)
    await wrapper.get('[data-testid="mock-exam-start"]').trigger('click')
    await flushPromises()

    expect(mockApi.questions).toHaveBeenCalledWith(undefined, undefined)
    expect(wrapper.text()).toContain('测试用例需要包含预期输出')
    expect(wrapper.text()).not.toContain('等价类划分属于哪类测试方法')
    wrapper.unmount()
  })
})
