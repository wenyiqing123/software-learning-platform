import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import BlurReveal from './BlurReveal.vue'

describe('BlurReveal', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      return setTimeout(() => cb(performance.now()), 16) as unknown as number
    })
    vi.stubGlobal('cancelAnimationFrame', (id: number) => {
      clearTimeout(id)
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('transitions from blur(14px) to clear over 700ms and strips filter and will-change after settle', async () => {
    const wrapper = mount(BlurReveal, {
      props: { active: true, revealKey: 1 },
      slots: { default: '<div class="inner">图谱画布</div>' },
    })

    const el = wrapper.get('.blur-reveal').element as HTMLElement
    expect(el.getAttribute('data-blur-phase')).toBe('blurred')
    expect(el.style.filter).toBe('blur(14px)')
    expect(el.style.willChange).toBe('filter, opacity')

    // 双 rAF 后进入 revealing 阶段
    vi.advanceTimersByTime(40)
    await nextTick()
    expect(el.getAttribute('data-blur-phase')).toBe('revealing')
    expect(el.style.filter).toBe('blur(0px)')
    expect(el.style.transition).toContain('700ms')
    expect(el.style.transition).not.toContain('all')

    // 700ms 动画结束后彻底清除 filter 与 will-change
    vi.advanceTimersByTime(760)
    await nextTick()
    expect(el.getAttribute('data-blur-phase')).toBe('settled')
    expect(el.style.filter).toBe('')
    expect(el.style.willChange).toBe('')
    expect(el.style.transition).toBe('')
    expect(wrapper.emitted('settled')).toHaveLength(1)

    // revealKey 变更时重新触发 14px -> 0px 转清晰流程
    await wrapper.setProps({ revealKey: 2 })
    expect(el.getAttribute('data-blur-phase')).toBe('blurred')
    expect(el.style.filter).toBe('blur(14px)')

    vi.advanceTimersByTime(40)
    await nextTick()
    expect(el.getAttribute('data-blur-phase')).toBe('revealing')

    vi.advanceTimersByTime(760)
    await nextTick()
    expect(el.getAttribute('data-blur-phase')).toBe('settled')
    expect(el.style.filter).toBe('')
    expect(wrapper.emitted('settled')).toHaveLength(2)

    wrapper.unmount()
  })

  it('skips blur animation immediately when prefers-reduced-motion is reduced', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: query.includes('prefers-reduced-motion'),
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))

    const wrapper = mount(BlurReveal, {
      props: { active: true, revealKey: 1 },
      slots: { default: '<div>内容</div>' },
    })

    const el = wrapper.get('.blur-reveal').element as HTMLElement
    expect(el.getAttribute('data-blur-phase')).toBe('settled')
    expect(el.style.filter).toBe('')
    expect(el.style.willChange).toBe('')
    wrapper.unmount()
  })
})
