import { defineComponent, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useChartResizeObserver } from './useChartResizeObserver'

describe('useChartResizeObserver', () => {
  const originalRO = globalThis.ResizeObserver

  afterEach(() => {
    globalThis.ResizeObserver = originalRO
    vi.restoreAllMocks()
  })

  it('resizes charts on container ResizeObserver changes and window resize, disconnecting on unmount', () => {
    const callbacks: ResizeObserverCallback[] = []
    const observe = vi.fn()
    const unobserve = vi.fn()
    const disconnect = vi.fn()
    globalThis.ResizeObserver = class {
      constructor(cb: ResizeObserverCallback) {
        callbacks.push(cb)
      }
      observe = observe
      unobserve = unobserve
      disconnect = disconnect
    } as unknown as typeof ResizeObserver

    const resizeSpy = vi.fn()
    const Comp = defineComponent({
      setup() {
        const host = ref<HTMLElement | null>(null)
        const chart = { resize: resizeSpy }
        const { syncObserved } = useChartResizeObserver([() => ({ host, chart: () => chart })])
        return { host, syncObserved }
      },
      template: '<div ref="host" class="chart-host" />',
    })

    const wrapper = mount(Comp)
    const el = wrapper.get('.chart-host').element as HTMLElement
    expect(observe).toHaveBeenCalledWith(el)

    callbacks[0]?.([{ target: el } as unknown as ResizeObserverEntry], {} as ResizeObserver)
    expect(resizeSpy).toHaveBeenCalledTimes(1)

    window.dispatchEvent(new Event('resize'))
    expect(resizeSpy).toHaveBeenCalledTimes(2)

    wrapper.unmount()
    expect(disconnect).toHaveBeenCalledTimes(1)
  })
})
