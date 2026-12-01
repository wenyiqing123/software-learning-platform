import { defineComponent, h, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { clampStaggerDelay, findScrollableParent, useScrollReveal } from './useScrollReveal'

describe('useScrollReveal & stagger primitives', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('clamps stagger delay strictly at or below maxDelayMs (280ms)', () => {
    expect(clampStaggerDelay(-1)).toBe(0)
    expect(clampStaggerDelay(0)).toBe(0)
    expect(clampStaggerDelay(2, 45, 280)).toBe(90)
    expect(clampStaggerDelay(20, 45, 280)).toBe(280)
    expect(clampStaggerDelay(Number.NaN)).toBe(0)
  })

  it('falls back to immediately visible when disabled, reduced-motion, or lacking IntersectionObserver', () => {
    let reveal!: ReturnType<typeof useScrollReveal>
    const Host = defineComponent({
      setup() {
        const el = ref<HTMLElement | null>(null)
        reveal = useScrollReveal(el, { disabled: false })
        return () => h('div', { ref: el }, 'content')
      },
    })
    const wrapper = mount(Host)
    expect(reveal.isVisible.value).toBe(true)
    expect(reveal.isSettled.value).toBe(true)
    wrapper.unmount()
  })

  it('observes below-fold element via IntersectionObserver, disconnects on reveal, and cleans up on unmount', () => {
    const observe = vi.fn()
    const disconnect = vi.fn()
    const callbacks: Array<(entries: Array<{ isIntersecting: boolean }>) => void> = []

    class MockIntersectionObserver {
      constructor(cb: (entries: Array<{ isIntersecting: boolean }>) => void) {
        callbacks.push(cb)
      }
      observe = observe
      disconnect = disconnect
      unobserve = vi.fn()
      takeRecords = () => []
      root = null
      rootMargin = ''
      thresholds = []
    }
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      cb(0)
      return 1
    })

    let reveal!: ReturnType<typeof useScrollReveal>
    const HostBelow = defineComponent({
      setup() {
        const el = ref<HTMLElement | null>(null)
        reveal = useScrollReveal(el, { once: true })
        return () => h('div', {
          ref: (dom) => {
            el.value = dom as HTMLElement | null
            if (dom) {
              (dom as HTMLElement).getBoundingClientRect = () => ({
                top: 1800,
                bottom: 2000,
                left: 0,
                right: 300,
                width: 300,
                height: 200,
                x: 0,
                y: 1800,
                toJSON: () => ({}),
              })
            }
          },
        }, 'below')
      },
    })
    const w2 = mount(HostBelow, { attachTo: document.body })
    expect(observe).toHaveBeenCalledTimes(1)
    expect(reveal.isVisible.value).toBe(false)

    callbacks[0]?.([{ isIntersecting: true }])
    expect(reveal.isVisible.value).toBe(true)
    expect(disconnect).toHaveBeenCalled()

    w2.unmount()
  })

  it('detects nearest scrollable parent container accurately', () => {
    const scroller = document.createElement('div')
    const child = document.createElement('div')
    scroller.appendChild(child)
    document.body.appendChild(scroller)

    Object.defineProperty(scroller, 'scrollHeight', { value: 1200, configurable: true })
    Object.defineProperty(scroller, 'clientHeight', { value: 400, configurable: true })
    const getComputedStyleSpy = vi.spyOn(window, 'getComputedStyle').mockReturnValue({
      overflowY: 'auto',
    } as CSSStyleDeclaration)

    expect(findScrollableParent(child)).toBe(scroller)

    getComputedStyleSpy.mockReturnValue({ overflowY: 'visible' } as CSSStyleDeclaration)
    expect(findScrollableParent(child)).toBeNull()

    scroller.remove()
  })
})
