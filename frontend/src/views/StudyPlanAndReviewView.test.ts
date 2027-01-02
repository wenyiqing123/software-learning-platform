import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ReviewView from './ReviewView.vue'
import StudyPlanView from './StudyPlanView.vue'
import { resetFocusTimer, useFocusTimer } from '../composables/useFocusTimer'

const learning = vi.hoisted(() => ({
  spacedReviewsDue: vi.fn(), spacedReviewsPaused: vi.fn(), submitSpacedReview: vi.fn(),
  setSpacedReviewState: vi.fn(), studyPlanToday: vi.fn(), studyPlanForecast: vi.fn(), generateStudyPlan: vi.fn(), updateStudyPlanTask: vi.fn(),
}))
vi.mock('../api/client', () => ({ learningApi: learning }))
const card = { wrongQuestionId: 9, questionId: 31, question: '数据流图加工应如何命名？', knowledgePoint: '数据流图', questionType: 'SINGLE', options: [{ key: 'A', text: '动词加宾语' }, { key: 'B', text: '名词短语' }], wrongCount: 2, dueAt: '2026-11-19T08:00:00', previousIntervalMinutes: 10 }
const task = { id: 4, type: 'READING', targetId: 101, title: '阅读需求分析', detail: '软件工程 · 第一章', minutes: 15, reason: '课程小节尚未完成', state: 'PENDING', path: '/courses?courseId=1&sectionId=101' }
async function mountWithRouter(component: typeof ReviewView | typeof StudyPlanView, path: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/review', component: ReviewView }, { path: '/study-plan', component: StudyPlanView },
    { path: '/wrong-book', component: { template: '<div />' } },
    { path: '/courses', component: { template: '<div />' } },
    { path: '/recommendations', component: { template: '<div />' } },
    { path: '/knowledge', component: { template: '<div />' } },
    { path: '/tutor', component: { template: '<div />' } },
    { path: '/practice', component: { template: '<div />' } },
  ] })
  await router.push(path); await router.isReady()
  return mount(component, { global: { plugins: [router] } })
}
beforeEach(() => {
  vi.resetAllMocks()
  resetFocusTimer()
  learning.spacedReviewsDue.mockResolvedValue([structuredClone(card)])
  learning.spacedReviewsPaused.mockResolvedValue([])
  learning.submitSpacedReview.mockResolvedValue({ attemptId: 2, questionId: 31, correct: true, correctAnswer: ['A'], explanation: '加工描述处理逻辑', recallRating: 2, intervalMinutes: 4320, nextDueAt: '2026-11-22T08:00:00', mastered: false, consecutiveSuccessfulReviews: 1 })
  learning.studyPlanToday.mockResolvedValue({ id: 1, date: '2026-11-19', budgetMinutes: 45, tasks: [structuredClone(task)] })
  learning.generateStudyPlan.mockResolvedValue({ id: 1, date: '2026-11-19', budgetMinutes: 60, tasks: [structuredClone(task)] })
  learning.updateStudyPlanTask.mockResolvedValue({ ...task, state: 'SKIPPED' })
})

describe('spaced review page', () => {
  it('requires an answer and recall rating before submitting', async () => {
    const wrapper = await mountWithRouter(ReviewView, '/review'); await flushPromises()
    expect(wrapper.text()).toContain(card.question)
    await wrapper.get('button.button-dark').trigger('click')
    expect(learning.submitSpacedReview).not.toHaveBeenCalled()
    await wrapper.get('button.answer-option').trigger('click')
    await wrapper.get('input[name="recall-rating"][value="2"]').setValue()
    await wrapper.get('button.button-dark').trigger('click'); await flushPromises()
    expect(learning.submitSpacedReview).toHaveBeenCalledWith(9, expect.objectContaining({ answer: ['A'], recallRating: 2, requestKey: expect.any(String) }))
    expect(wrapper.text()).toContain('4320 分钟后')
    wrapper.unmount()
  })

  it('loads the wrong question selected by the daily plan link', async () => {
    const wrapper = await mountWithRouter(ReviewView, '/review?wrongQuestionId=9'); await flushPromises()
    expect(learning.spacedReviewsDue).toHaveBeenCalledWith(9)
    wrapper.unmount()
  })

  it('shows and resumes a paused review item', async () => {
    learning.spacedReviewsDue.mockResolvedValue([])
    learning.spacedReviewsPaused.mockResolvedValue([structuredClone(card)])
    const wrapper = await mountWithRouter(ReviewView, '/review'); await flushPromises()
    expect(wrapper.text()).toContain('暂停题目 1')
    await wrapper.findAll('button').find(button => button.text().includes('暂停题目'))!.trigger('click')
    expect(wrapper.text()).toContain('已暂停 1 题')
    await wrapper.findAll('button').find(button => button.text().includes('恢复并立即安排'))!.trigger('click'); await flushPromises()
    expect(learning.setSpacedReviewState).toHaveBeenCalledWith(9, 'ACTIVE')
    wrapper.unmount()
  })

  it('displays fixed interval previews per rating and ECharts 7-day forecast histogram with PNG export', async () => {
    const wrapper = await mountWithRouter(ReviewView, '/review'); await flushPromises()
    const previews = wrapper.findAll('[data-testid="review-interval-preview"]').map((el) => el.text())
    expect(previews).toEqual(['答对 10 分钟后', '答对 1 天后', '答对 3 天后', '答对 7 天后'])
    const chart = wrapper.get('[data-testid="review-forecast-chart"]')
    expect(chart.text()).toContain('未来 7 天到期复习分布')
    expect(chart.text()).toContain('当前到期 1 题')
    expect(chart.text()).toContain('已暂停 0 题')
    expect(chart.find('[role="img"][aria-label*="未来七天"]').exists()).toBe(true)
    expect(chart.find('[data-testid="export-review-forecast-png"]').exists()).toBe(true)
    expect(wrapper.find('.review-layout.has-aside').exists()).toBe(true)
    const sideSummary = wrapper.get('[data-testid="review-side-summary"]')
    expect(sideSummary.text()).toContain('本轮复习节奏')
    expect(sideSummary.text()).toContain('1 / 1')
    expect(sideSummary.text()).toContain('连续 3 次答对且评分为一般/轻松自动标记掌握')
    wrapper.unmount()
  })

  it('collapses the review side column when both due and paused queues are empty', async () => {
    learning.spacedReviewsDue.mockResolvedValue([])
    learning.spacedReviewsPaused.mockResolvedValue([])
    const wrapper = await mountWithRouter(ReviewView, '/review')
    await flushPromises()
    expect(wrapper.find('.review-layout').exists()).toBe(true)
    expect(wrapper.find('.review-layout.has-aside').exists()).toBe(false)
    expect(wrapper.find('[data-testid="review-side-summary"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="review-forecast-chart"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('retries transient 500 on due list load and degrades safely if paused list fails', async () => {
    learning.spacedReviewsDue
      .mockRejectedValueOnce({ response: { status: 500 } })
      .mockResolvedValueOnce([structuredClone(card)])
    learning.spacedReviewsPaused.mockRejectedValueOnce({ response: { status: 500 } })

    const wrapper = await mountWithRouter(ReviewView, '/review')
    await new Promise(resolve => setTimeout(resolve, 230))
    await flushPromises()

    expect(learning.spacedReviewsDue).toHaveBeenCalledTimes(2)
    expect(learning.spacedReviewsPaused).toHaveBeenCalledTimes(1)
    expect(wrapper.find('.inline-notice').exists()).toBe(false)
    expect(wrapper.text()).toContain(card.question)
    wrapper.unmount()
  })

})

describe('daily plan page', () => {
  it('generates a budgeted plan and can skip a task', async () => {
    const wrapper = await mountWithRouter(StudyPlanView, '/study-plan'); await flushPromises()
    expect(wrapper.text()).toContain('阅读需求分析')
    learning.studyPlanToday.mockResolvedValue({ id: 1, date: '2026-11-19', budgetMinutes: 60, tasks: [{ ...structuredClone(task), state: 'SKIPPED' }] })
    await wrapper.get('select').setValue('60')
    await wrapper.findAll('button').find(button => button.text().includes('生成计划'))!.trigger('click'); await flushPromises()
    expect(learning.generateStudyPlan).toHaveBeenCalledWith(60)
    await wrapper.get('button[title="跳过任务"]').trigger('click'); await flushPromises()
    expect(learning.updateStudyPlanTask).toHaveBeenCalledWith(4, 'SKIP')
    expect(wrapper.text()).toContain('已跳过')
    wrapper.unmount()
  })

  it('shows non-blocking floating toast and task highlight when prerequisite behavior is missing', async () => {
    const wrapper = await mountWithRouter(StudyPlanView, '/study-plan'); await flushPromises()
    learning.updateStudyPlanTask.mockRejectedValueOnce({
      response: {
        status: 409,
        data: { message: '请先完成对应课程阅读、正确作答或复习，再标记计划任务完成' },
      },
    })

    await wrapper.get('.plan-complete-btn').trigger('click')
    await flushPromises()

    // 顶部文档流错误条不推出位移，而是弹出固定定位的非打扰悬浮提醒
    expect(wrapper.find('.inline-notice').exists()).toBe(false)
    const toast = wrapper.get('[data-testid="study-plan-hint-toast"]')
    expect(toast.attributes('role')).toBe('alert')
    expect(toast.text()).toContain('请先完成对应课程阅读、正确作答或复习，再标记计划任务完成')
    expect(toast.text()).toContain('阅读需求分析')
    expect(toast.get('a.plan-hint-link').attributes('href')).toContain('/courses?courseId=1&sectionId=101')
    expect(wrapper.get('.plan-task').classes()).toContain('is-prereq-blocked')

    await wrapper.get('.plan-hint-close').trigger('click')
    expect(wrapper.find('[data-testid="study-plan-hint-toast"]').exists()).toBe(false)
    expect(wrapper.get('.plan-task').classes()).not.toContain('is-prereq-blocked')

    // 每日计划嵌入专注番茄钟（不跳过后端任务完成校验证明）
    const timer = wrapper.get('[data-testid="pomodoro-timer"]')
    expect(timer.text()).toContain('25:00')
    expect(timer.text()).toContain('阅读需求分析')
    wrapper.unmount()
  })

  it('shows adopted recommendation badge and SRL reflection banner when completion ratio reaches 80%', async () => {
    learning.studyPlanToday.mockResolvedValueOnce({
      id: 2,
      date: '2026-12-19',
      budgetMinutes: 30,
      tasks: [
        {
          ...structuredClone(task),
          id: 10,
          reason: '助教建议 · [推荐采纳·必修筑基] 先读前置小节',
          state: 'COMPLETED',
        },
      ],
    })
    const wrapper = await mountWithRouter(StudyPlanView, '/study-plan')
    await flushPromises()

    expect(wrapper.get('[data-testid="plan-adopted-badge"]').text()).toBe('已采纳推荐')
    const banner = wrapper.get('[data-testid="plan-srl-reflection-banner"]')
    expect(banner.text()).toContain('今日计划阶段任务已完成，前往认知诊断重新评估掌握增益')
    expect(banner.get('a').attributes('href')).toBe('/recommendations')
    wrapper.unmount()
  })

  it('starts focus timer with matching duration preset and jumps directly to task path when clicking 专注开始', async () => {
    const wrapper = await mountWithRouter(StudyPlanView, '/study-plan')
    await flushPromises()

    const focusStartBtn = wrapper.get('[data-testid="plan-task-focus-start"]')
    expect(focusStartBtn.text()).toContain('专注开始')
    await focusStartBtn.trigger('click')
    await flushPromises()

    const timer = useFocusTimer()
    expect(timer.running.value).toBe(true)
    expect(timer.selectedTaskId.value).toBe(4)
    expect(timer.selectedPresetKey.value).toBe('sprint15')
    expect(wrapper.vm.$router.currentRoute.value.fullPath).toBe('/courses?courseId=1&sectionId=101')
    wrapper.unmount()
  })

  it('switches to INTERLEAVED schedule mode and renders 7-day forecast bars', async () => {
    learning.studyPlanForecast.mockResolvedValueOnce({
      days: 7,
      totalDueCount: 6,
      peakDate: '2026-12-20',
      peakEstimatedMinutes: 25,
      items: [
        { date: '2026-12-19', reviewDueCount: 1, flashcardDueCount: 1, totalCount: 2, estimatedMinutes: 8, overloaded: false },
        { date: '2026-12-20', reviewDueCount: 2, flashcardDueCount: 2, totalCount: 4, estimatedMinutes: 16, overloaded: false },
      ],
    })
    const wrapper = await mountWithRouter(StudyPlanView, '/study-plan')
    await flushPromises()

    const forecastCard = wrapper.get('[data-testid="study-plan-forecast-card"]')
    expect(forecastCard.classes()).toContain('is-chart-in-view')
    expect(forecastCard.text()).toContain('累计到期 6 项')
    expect(forecastCard.text()).toContain('12-20')
    const bars = forecastCard.findAll('.plan-forecast-fill')
    expect(bars).toHaveLength(2)
    expect((bars[0]!.element as HTMLElement).style.getPropertyValue('--bar-delay')).toBe('0ms')
    expect((bars[1]!.element as HTMLElement).style.getPropertyValue('--bar-delay')).toBe('55ms')

    await wrapper.get('[data-testid="study-plan-mode-select"]').setValue('INTERLEAVED')
    await wrapper.findAll('button').find(button => button.text().includes('生成计划'))!.trigger('click')
    await flushPromises()
    expect(learning.generateStudyPlan).toHaveBeenCalledWith(45, 'INTERLEAVED')
    wrapper.unmount()
  })
})
