import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import PomodoroTimer from './PomodoroTimer.vue'
import { resetFocusTimer } from '../composables/useFocusTimer'

beforeEach(() => {
  localStorage.clear()
  sessionStorage.clear()
  resetFocusTimer()
})

afterEach(() => {
  resetFocusTimer()
  vi.useRealTimers()
})

describe('PomodoroTimer', () => {
  it('counts down, supports preset switching/reset, and alerts on completion without mutating tasks', async () => {
    vi.useFakeTimers()
    const wrapper = mount(PomodoroTimer, {
      props: {
        tasks: [{ id: 1, title: '阅读需求分析', state: 'PENDING', minutes: 15 }],
      },
    })

    expect(wrapper.get('[data-testid="pomodoro-clock"]').text()).toBe('25:00')
    await wrapper.get('[data-testid="pomodoro-preset-sprint15"]').trigger('click')
    expect(wrapper.get('[data-testid="pomodoro-clock"]').text()).toBe('15:00')

    await wrapper.get('[data-testid="pomodoro-toggle"]').trigger('click')
    vi.advanceTimersByTime(3000)
    await wrapper.vm.$nextTick()
    expect(wrapper.get('[data-testid="pomodoro-clock"]').text()).toBe('14:57')

    vi.advanceTimersByTime(14 * 60 * 1000 + 57 * 1000)
    await wrapper.vm.$nextTick()
    expect(wrapper.get('[data-testid="pomodoro-clock"]').text()).toBe('00:00')
    expect(wrapper.get('[data-testid="pomodoro-finish-alert"]').text()).toContain('完成真实学习操作后，再手动标记任务完成')

    await wrapper.get('[data-testid="pomodoro-reset"]').trigger('click')
    expect(wrapper.get('[data-testid="pomodoro-clock"]').text()).toBe('15:00')
    wrapper.unmount()
  })

  it('persists countdown when PomodoroTimer unmounts on route leave and keeps task selector usable when all tasks are COMPLETED', async () => {
    vi.useFakeTimers()
    const firstMount = mount(PomodoroTimer, {
      props: {
        tasks: [{ id: 1, title: '规范记录并闭环追踪软件缺陷', state: 'COMPLETED', minutes: 15 }],
      },
    })

    // 全部任务已完成时，仍提供关联任务选择器（含自由专注与已完成任务复盘项）
    const picker = firstMount.find('[data-testid="pomodoro-task-select"]')
    expect(picker.exists()).toBe(true)
    expect(picker.text()).toContain('自由专注')
    expect(picker.text()).toContain('规范记录并闭环追踪软件缺陷')

    await firstMount.get('[data-testid="pomodoro-toggle"]').trigger('click')
    vi.advanceTimersByTime(5000)
    await firstMount.vm.$nextTick()
    expect(firstMount.get('[data-testid="pomodoro-clock"]').text()).toBe('24:55')

    // 卸载组件模拟离开 /study-plan，后台继续走 10 秒后重新进入挂载，倒计时不丢失
    firstMount.unmount()
    vi.advanceTimersByTime(10000)

    const secondMount = mount(PomodoroTimer, {
      props: {
        tasks: [{ id: 1, title: '规范记录并闭环追踪软件缺陷', state: 'COMPLETED', minutes: 15 }],
      },
    })
    expect(secondMount.get('[data-testid="pomodoro-clock"]').text()).toBe('24:45')
    secondMount.unmount()
  })
})
