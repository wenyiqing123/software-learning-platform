import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ContentSwapStage from './ContentSwapStage.vue'

describe('ContentSwapStage', () => {
  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('stays idle on initial mount, alternates phase on swapKey changes with order-derived direction, and settles cleanly', async () => {
    vi.useFakeTimers()
    const wrapper = mount(ContentSwapStage, {
      props: {
        swapKey: 'notes',
        order: ['notes', 'bookmarks', 'archive'],
      },
      slots: {
        default: '<div class="demo-panel">Panel</div>',
      },
    })

    // 首屏挂载不主动播过渡，保持静止态
    expect(wrapper.attributes('data-swap-phase')).toBe('idle')
    expect(wrapper.get('.content-swap-body').classes()).toEqual(['content-swap-body'])

    // 正向切换：notes -> bookmarks (+1)
    await wrapper.setProps({ swapKey: 'bookmarks' })
    expect(wrapper.attributes('data-swap-phase')).toBe('a')
    expect(wrapper.attributes('data-swap-mode')).toBe('swap')
    expect(wrapper.attributes('data-swap-dir')).toBe('1')
    expect(wrapper.get('.content-swap-body').classes()).toContain('is-swap-a')
    expect((wrapper.get('.content-swap-body').element as HTMLElement).style.getPropertyValue('--content-swap-dir')).toBe('1')

    // 反向切换：bookmarks -> notes (-1)，双相交替为 b
    await wrapper.setProps({ swapKey: 'notes' })
    expect(wrapper.attributes('data-swap-phase')).toBe('b')
    expect(wrapper.attributes('data-swap-dir')).toBe('-1')
    expect(wrapper.get('.content-swap-body').classes()).toContain('is-swap-b')

    // 动画收敛后清回 idle 且无残留样式
    vi.advanceTimersByTime(400)
    await nextTick()
    expect(wrapper.attributes('data-swap-phase')).toBe('idle')
    expect((wrapper.get('.content-swap-body').element as HTMLElement).style.getPropertyValue('--content-swap-dir')).toBe('')
    wrapper.unmount()
  })

  it('supports slide/rise variants, lightweight filterKey mode, disabled suppression, and reduced motion fallback', async () => {
    vi.useFakeTimers()
    const wrapper = mount(ContentSwapStage, {
      props: {
        swapKey: 1,
        filterKey: 'a,b',
        variant: 'slide',
      },
      slots: {
        default: '<p>content</p>',
      },
    })

    // 仅 filterKey 变更走轻量 filter 模式
    await wrapper.setProps({ filterKey: 'a' })
    expect(wrapper.attributes('data-swap-phase')).toBe('a')
    expect(wrapper.attributes('data-swap-mode')).toBe('filter')
    expect(wrapper.get('.content-swap-body').classes()).toContain('is-filter-a')

    vi.advanceTimersByTime(220)
    await nextTick()
    expect(wrapper.attributes('data-swap-phase')).toBe('idle')

    // 数值 swapKey 增大使用 slide 变体且自动正向 (+1)
    await wrapper.setProps({ swapKey: 2 })
    expect(wrapper.attributes('data-swap-phase')).toBe('b')
    expect(wrapper.attributes('data-swap-dir')).toBe('1')
    expect(wrapper.get('.content-swap-body').classes()).toContain('is-slide-b')

    // disabled 开启立即清回 idle
    await wrapper.setProps({ disabled: true })
    expect(wrapper.attributes('data-swap-phase')).toBe('idle')
    await wrapper.setProps({ swapKey: 3 })
    expect(wrapper.attributes('data-swap-phase')).toBe('idle')

    // prefers-reduced-motion: reduce 场景下严禁触发过渡
    await wrapper.setProps({ disabled: false })
    const originalMatchMedia = window.matchMedia
    Object.defineProperty(window, 'matchMedia', {
      configurable: true,
      writable: true,
      value: vi.fn().mockReturnValue({ matches: true }),
    })
    await wrapper.setProps({ swapKey: 4 })
    expect(wrapper.attributes('data-swap-phase')).toBe('idle')

    Object.defineProperty(window, 'matchMedia', {
      configurable: true,
      writable: true,
      value: originalMatchMedia,
    })
    wrapper.unmount()
  })
})
