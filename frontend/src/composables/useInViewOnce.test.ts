import { afterEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { useInViewOnce } from './useInViewOnce'

describe('useInViewOnce', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('degrades to immediately visible when IntersectionObserver is unavailable', () => {
    const original = globalThis.IntersectionObserver
    vi.stubGlobal('IntersectionObserver', undefined)

    const Comp = defineComponent({
      setup() {
        const elRef = ref<HTMLElement | null>(null)
        const { inView } = useInViewOnce(elRef, { threshold: 0.2 })
        return { elRef, inView }
      },
      template: '<div ref="elRef">{{ inView }}</div>',
    })

    const wrapper = mount(Comp)
    expect(wrapper.text()).toBe('true')
    wrapper.unmount()

    vi.stubGlobal('IntersectionObserver', original)
  })

  it('finds closest scrollable ancestor as root, triggers once at threshold 0.2, unobserves, and disconnects on unmount', async () => {
    let observedRoot: Element | Document | null | undefined
    let observedThreshold: number | number[] | undefined
    let capturedCallback!: IntersectionObserverCallback
    const observe = vi.fn()
    const unobserve = vi.fn()
    const disconnect = vi.fn()

    class MockIntersectionObserver {
      constructor(cb: IntersectionObserverCallback, init?: IntersectionObserverInit) {
        capturedCallback = cb
        observedRoot = init?.root
        observedThreshold = init?.threshold
      }
      observe = observe
      unobserve = unobserve
      disconnect = disconnect
      takeRecords = () => []
      root = null
      rootMargin = ''
      thresholds = []
    }

    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    const scrollParent = document.createElement('div')
    Object.defineProperty(scrollParent, 'scrollHeight', { value: 1200, configurable: true })
    Object.defineProperty(scrollParent, 'clientHeight', { value: 400, configurable: true })
    const getComputedStyleSpy = vi.spyOn(window, 'getComputedStyle').mockImplementation((node) => {
      if (node === scrollParent) {
        return { overflowY: 'auto' } as CSSStyleDeclaration
      }
      return { overflowY: 'visible' } as CSSStyleDeclaration
    })
    document.body.appendChild(scrollParent)

    const Comp = defineComponent({
      setup() {
        const targetRef = ref<HTMLElement | null>(null)
        const { inView } = useInViewOnce(targetRef, { threshold: 0.2 })
        return { targetRef, inView }
      },
      template: '<section ref="targetRef" class="chart-card">{{ inView }}</section>',
    })

    const wrapper = mount(Comp, { attachTo: scrollParent })
    await wrapper.vm.$nextTick()
    expect(observedRoot).toBe(scrollParent)
    expect(observedThreshold).toBe(0.2)
    expect(observe).toHaveBeenCalledOnce()
    expect(wrapper.text()).toBe('false')

    // 未达到交叉条件时不触发
    capturedCallback([{ isIntersecting: false, intersectionRatio: 0.05 } as IntersectionObserverEntry], {} as IntersectionObserver)
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toBe('false')

    // 进入视口达到阈值后触发一次并自动 unobserve + disconnect
    capturedCallback([{ isIntersecting: true, intersectionRatio: 0.25 } as IntersectionObserverEntry], {} as IntersectionObserver)
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toBe('true')
    expect(unobserve).toHaveBeenCalledOnce()
    expect(disconnect).toHaveBeenCalled()

    wrapper.unmount()
    scrollParent.remove()
    getComputedStyleSpy.mockRestore()
  })
})
