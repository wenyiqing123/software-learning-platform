import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'

const learning = vi.hoisted(() => ({
  studyPlanToday: vi.fn(),
  updateStudyPlanTask: vi.fn(),
}))

vi.mock('../api/client', () => ({ learningApi: learning }))

import FocusTimerFloatingWidget from './FocusTimerFloatingWidget.vue'
import { resetFocusTimer, useFocusTimer } from '../composables/useFocusTimer'

function makeRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/study-plan', component: { template: '<div>study-plan</div>' } },
      { path: '/courses', component: { template: '<div>courses</div>' } },
      { path: '/practice', component: { template: '<div>practice</div>' } },
      { path: '/tutor', component: { template: '<div>tutor</div>' } },
    ],
  })
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.resetAllMocks()
  localStorage.clear()
  sessionStorage.clear()
  localStorage.setItem('slp-access-token', 'token-1')
  localStorage.setItem('slp-user-id', '1')
  localStorage.setItem('slp-user-role', 'STUDENT')
  resetFocusTimer()
})

afterEach(() => {
  resetFocusTimer()
  vi.useRealTimers()
})

describe('FocusTimerFloatingWidget', () => {
  it('hides when idle or on /study-plan, and renders across other student pages once focus starts', async () => {
    const router = makeRouter()
    await router.push('/study-plan')
    await router.isReady()

    const timer = useFocusTimer()
    timer.syncTasks([
      {
        id: 4,
        type: 'READING',
        title: '阅读需求分析',
        minutes: 15,
        state: 'PENDING',
        path: '/courses?courseId=1&sectionId=101',
      },
    ])

    const wrapper = mount(FocusTimerFloatingWidget, {
      global: { plugins: [router] },
      attachTo: document.body,
    })

    // 未启动时全站不显示
    expect(document.body.querySelector('[data-testid="focus-floating-widget"]')).toBeNull()

    // 在 /study-plan 启动计时：由于挂载了可见的 PomodoroTimer（或 inline host 可见），不重复显示第二个悬浮时钟
    timer.setInlineHostVisible(true)
    timer.startFocusForTask(timer.tasks.value[0])
    await wrapper.vm.$nextTick()
    expect(document.body.querySelector('[data-testid="focus-floating-widget"]')).toBeNull()

    // 滚动离开内嵌番茄钟或切换页面（inline host 不可见）后，悬浮倒计时立即出现并继续走秒
    timer.setInlineHostVisible(false)
    await router.push('/practice')
    await flushPromises()
    vi.advanceTimersByTime(4000)
    await wrapper.vm.$nextTick()

    const widget = document.body.querySelector('[data-testid="focus-floating-widget"]') as HTMLElement | null
    expect(widget).not.toBeNull()
    expect(widget?.textContent).toContain('14:56')
    expect(widget?.textContent).toContain('阅读需求分析')

    // 点击「去完成」跳转到绑定的阅读任务页
    const jumpBtn = document.body.querySelector('[data-testid="focus-floating-jump-task"]') as HTMLButtonElement
    expect(jumpBtn).not.toBeNull()
    jumpBtn.click()
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/courses?courseId=1&sectionId=101')

    wrapper.unmount()
  })

  it('supports mini-pill collapse, auto-expands at 00:00, and closes task verification & 5-minute break loop', async () => {
    const router = makeRouter()
    await router.push('/courses?courseId=1&sectionId=101')
    await router.isReady()

    const timer = useFocusTimer()
    const planTask = {
      id: 4,
      type: 'READING',
      title: '阅读需求分析',
      minutes: 15,
      state: 'PENDING',
      path: '/courses?courseId=1&sectionId=101',
    }
    timer.syncTasks([planTask])
    timer.startFocusForTask(planTask)

    const wrapper = mount(FocusTimerFloatingWidget, {
      global: { plugins: [router] },
      attachTo: document.body,
    })
    await wrapper.vm.$nextTick()

    // 收起为迷你胶囊
    const collapseBtn = document.body.querySelector('[data-testid="focus-floating-collapse"]') as HTMLButtonElement
    collapseBtn.click()
    await wrapper.vm.$nextTick()
    expect(document.body.querySelector('[data-testid="focus-floating-pill"]')).not.toBeNull()

    // 倒计时归零自动展开完成闭环卡片
    vi.advanceTimersByTime(15 * 60 * 1000)
    await wrapper.vm.$nextTick()
    expect(document.body.querySelector('[data-testid="focus-floating-pill"]')).toBeNull()
    expect(document.body.querySelector('[data-testid="focus-floating-complete-task"]')).not.toBeNull()

    // 点击「核验并标记完成」后一键进入「休息 5 分钟」
    learning.updateStudyPlanTask.mockResolvedValueOnce({ ...planTask, state: 'COMPLETED' })
    learning.studyPlanToday.mockResolvedValueOnce({
      id: 1,
      date: '2026-12-24',
      budgetMinutes: 45,
      tasks: [{ ...planTask, state: 'COMPLETED' }],
    })
    ;(document.body.querySelector('[data-testid="focus-floating-complete-task"]') as HTMLButtonElement).click()
    await flushPromises()
    expect(learning.updateStudyPlanTask).toHaveBeenCalledWith(4, 'COMPLETE')

    const breakBtn = document.body.querySelector('[data-testid="focus-floating-start-break"]') as HTMLButtonElement
    expect(breakBtn).not.toBeNull()
    breakBtn.click()
    await wrapper.vm.$nextTick()
    expect(document.body.querySelector('[data-testid="focus-floating-widget"]')?.textContent).toContain('05:00')

    wrapper.unmount()
  })

  it('does not disappear when user starts 25m focus, switches to 15m sprint, and navigates or switches preset in widget', async () => {
    const router = makeRouter()
    await router.push('/study-plan')
    await router.isReady()

    const timer = useFocusTimer()
    const wrapper = mount(FocusTimerFloatingWidget, {
      global: { plugins: [router] },
      attachTo: document.body,
    })

    // 在 /study-plan 开启 25 分钟专注，3 秒后切换为 15 分钟短冲
    timer.toggleRun()
    vi.advanceTimersByTime(3000)
    timer.selectPreset('sprint15')

    // 切到 /courses：悬浮框必须依然存在，且正在从 15:00 持续倒计时
    await router.push('/courses')
    await flushPromises()
    vi.advanceTimersByTime(2000)
    await wrapper.vm.$nextTick()

    const widget = document.body.querySelector('[data-testid="focus-floating-widget"]')
    expect(widget).not.toBeNull()
    expect(widget?.textContent).toContain('14:58')

    // 在悬浮框内直接点击「休息 5m」预设也继续走秒不消失
    const breakPresetBtn = document.body.querySelector(
      '[data-testid="focus-floating-preset-break5"]',
    ) as HTMLButtonElement
    expect(breakPresetBtn).not.toBeNull()
    breakPresetBtn.click()
    vi.advanceTimersByTime(1000)
    await wrapper.vm.$nextTick()
    expect(document.body.querySelector('[data-testid="focus-floating-widget"]')?.textContent).toContain('04:59')

    wrapper.unmount()
  })
})
