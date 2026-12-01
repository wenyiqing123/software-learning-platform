import { defineComponent, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useDelayedLoading } from './useDelayedLoading'

function mountDelayHost(initial = false, options?: { delayMs?: number; minDisplayMs?: number }) {
  const source = ref(initial)
  let state!: ReturnType<typeof useDelayedLoading>
  const Comp = defineComponent({
    setup() {
      state = useDelayedLoading(source, options)
      return () => null
    },
  })
  const wrapper = mount(Comp)
  return { source, state, wrapper }
}

describe('useDelayedLoading', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('never flashes loading UI when request finishes before delayMs', () => {
    const { source, state, wrapper } = mountDelayHost(true, { delayMs: 150, minDisplayMs: 220 })
    expect(state.showLoading.value).toBe(false)
    expect(state.isPending.value).toBe(true)

    vi.advanceTimersByTime(100)
    expect(state.showLoading.value).toBe(false)

    source.value = false
    vi.advanceTimersByTime(300)
    expect(state.showLoading.value).toBe(false)
    expect(state.hasSettledOnce.value).toBe(true)
    wrapper.unmount()
  })

  it('shows loading after delayMs and holds it open for at least minDisplayMs', () => {
    const { source, state, wrapper } = mountDelayHost(true, { delayMs: 150, minDisplayMs: 220 })

    vi.advanceTimersByTime(150)
    expect(state.showLoading.value).toBe(true)

    // 即使请求在第 170ms 返回，仍需保持到 150 + 220 = 370ms 避免频闪
    vi.advanceTimersByTime(20)
    source.value = false
    expect(state.showLoading.value).toBe(true)
    expect(state.isSettling.value).toBe(true)

    vi.advanceTimersByTime(199)
    expect(state.showLoading.value).toBe(true)

    vi.advanceTimersByTime(1)
    expect(state.showLoading.value).toBe(false)
    expect(state.isSettling.value).toBe(false)
    wrapper.unmount()
  })

  it('handles rapid true-false-true toggles without leaking stale timers', () => {
    const { source, state, wrapper } = mountDelayHost(false, { delayMs: 150, minDisplayMs: 220 })

    source.value = true
    vi.advanceTimersByTime(100)
    source.value = false
    vi.advanceTimersByTime(40)
    source.value = true

    // 新一轮刚开始 110ms（累计到第一个 150ms 后也不应误触发旧定时器）
    vi.advanceTimersByTime(60)
    expect(state.showLoading.value).toBe(false)

    vi.advanceTimersByTime(90)
    expect(state.showLoading.value).toBe(true)

    wrapper.unmount()
  })

  it('supports delayMs: 0 synchronously and cleans up timers on unmount', () => {
    const clearSpy = vi.spyOn(globalThis, 'clearTimeout')
    const { state, wrapper } = mountDelayHost(true, { delayMs: 0, minDisplayMs: 200 })
    expect(state.showLoading.value).toBe(true)
    wrapper.unmount()

    const delayed = mountDelayHost(true, { delayMs: 150, minDisplayMs: 220 })
    delayed.wrapper.unmount()
    expect(clearSpy).toHaveBeenCalled()
    clearSpy.mockRestore()
  })
})
