import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import AnimatedNumber from './AnimatedNumber.vue'

describe('AnimatedNumber & useSyncedCountUp', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: false,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('respects dual gating (ready && inView), counts up from 0 on activation, and smoothly interpolates updates without resetting to 0', async () => {
    const wrapper = mount(AnimatedNumber, {
      props: {
        value: 80,
        ready: false,
        inView: false,
        suffix: '%',
        durationMs: 800,
        updateDurationMs: 520,
        forceAnimate: true,
      },
    })

    // 未就绪时保持占位符
    expect(wrapper.text()).toBe('—')

    // 数据已就绪但尚未进屏，保持 0%
    await wrapper.setProps({ ready: true, inView: false })
    expect(wrapper.text()).toBe('0%')

    // 进入视口后开始按 800ms cubicOut 从 0 平滑递增
    await wrapper.setProps({ inView: true })
    await vi.advanceTimersByTimeAsync(220)
    const mid = Number.parseInt(wrapper.text(), 10)
    expect(mid).toBeGreaterThan(0)
    expect(mid).toBeLessThan(80)

    await vi.advanceTimersByTimeAsync(700)
    expect(wrapper.text()).toBe('80%')

    // 更新目标值到 40 时，从当前值 80 平滑过渡（中途 > 40 且 < 80），绝不闪烁回 0
    await wrapper.setProps({ value: 40 })
    await vi.advanceTimersByTimeAsync(150)
    const updateMid = Number.parseInt(wrapper.text(), 10)
    expect(updateMid).toBeGreaterThan(40)
    expect(updateMid).toBeLessThan(80)

    await vi.advanceTimersByTimeAsync(500)
    expect(wrapper.text()).toBe('40%')

    wrapper.unmount()
  })

  it('formats auto decimals, grouping commas, plus sign, and prefixes/suffixes cleanly', async () => {
    const wrapper = mount(AnimatedNumber, {
      props: {
        value: 14.5,
        decimals: 'auto',
        showPlusSign: true,
        suffix: '%',
        forceAnimate: true,
      },
    })
    await vi.advanceTimersByTimeAsync(900)
    expect(wrapper.text()).toBe('+14.5%')
    wrapper.unmount()

    const grouped = mount(AnimatedNumber, {
      props: {
        value: 12345,
        useGrouping: true,
        prefix: '约 ',
        suffix: ' 次',
        forceAnimate: true,
      },
    })
    await vi.advanceTimersByTimeAsync(900)
    expect(grouped.text()).toBe('约 12,345 次')
    grouped.unmount()
  })

  it('shows final value immediately under prefers-reduced-motion', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: query === '(prefers-reduced-motion: reduce)',
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))

    const wrapper = mount(AnimatedNumber, {
      props: {
        value: 92,
        ready: true,
        inView: true,
        suffix: '%',
        forceAnimate: true,
      },
    })
    expect(wrapper.text()).toBe('92%')
    wrapper.unmount()
  })
})
