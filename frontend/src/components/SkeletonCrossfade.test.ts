import { h, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import SkeletonCrossfade from './SkeletonCrossfade.vue'
import ShimmerSkeleton from './ShimmerSkeleton.vue'

describe('ShimmerSkeleton & SkeletonCrossfade', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      cb(0)
      return 1
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('renders GPU shimmer-surface with shape variants cleanly', () => {
    const w = mount(ShimmerSkeleton, {
      props: { shape: 'chart', height: '240px' },
    })
    const el = w.get('.shimmer-skeleton')
    expect(el.classes()).toContain('shimmer-surface')
    expect(el.classes()).toContain('is-chart')
    expect(el.attributes('aria-hidden')).toBe('true')
    w.unmount()
  })

  it('suppresses skeleton on fast (<150ms) responses and crossfades cleanly on slow responses', async () => {
    // 1. 快响应（80ms）：不渲染骨架，保留占位，数据返回直接展示内容
    const fast = mount(SkeletonCrossfade, {
      props: { loading: true, hasContent: false, delayMs: 150, minDisplayMs: 220, minHeight: '200px' },
      slots: {
        skeleton: ({ exiting }: { exiting: boolean }) => h('div', { 'data-testid': 'sk', 'data-exiting': String(exiting) }, 'sk'),
        default: () => h('div', { 'data-testid': 'real' }, '内容就绪'),
      },
    })
    expect(fast.find('[data-testid="sk"]').exists()).toBe(false)
    expect(fast.find('.feedback-state-placeholder').exists()).toBe(true)

    vi.advanceTimersByTime(80)
    await fast.setProps({ loading: false, hasContent: true })
    await nextTick()
    expect(fast.find('[data-testid="sk"]').exists()).toBe(false)
    expect(fast.find('[data-testid="real"]').exists()).toBe(true)
    expect(fast.get('.skeleton-crossfade-content').classes()).toContain('is-fast-rise')
    expect(fast.get('.skeleton-crossfade-content').attributes('data-load-reveal')).toBe('fast-rise')

    vi.advanceTimersByTime(380)
    await nextTick()
    expect(fast.get('.skeleton-crossfade-content').classes()).not.toContain('is-fast-rise')
    expect(fast.get('.skeleton-crossfade-content').attributes('data-load-reveal')).toBe('settled')
    fast.unmount()

    // 2. 慢响应（200ms 后显示骨架）：触发最短停留与交叉淡出，结束后移除骨架 DOM
    const slow = mount(SkeletonCrossfade, {
      props: { loading: true, hasContent: false, delayMs: 150, minDisplayMs: 220, crossfadeMs: 240 },
      slots: {
        skeleton: ({ exiting }: { exiting: boolean }) => h('div', { 'data-testid': 'sk', 'data-exiting': String(exiting) }, 'sk'),
        default: () => h('div', { 'data-testid': 'real' }, '慢网内容'),
      },
    })
    vi.advanceTimersByTime(160)
    await nextTick()
    expect(slow.find('[data-testid="sk"]').exists()).toBe(true)
    expect(slow.find('[data-testid="sk"]').attributes('data-exiting')).toBe('false')

    // 加载结束时尚未满足 220ms 最短展示窗口，等待补齐后再启动交叉淡出
    await slow.setProps({ loading: false, hasContent: true })
    await nextTick()
    expect(slow.find('[data-testid="sk"]').exists()).toBe(true)

    vi.advanceTimersByTime(220)
    await nextTick()
    expect(slow.find('.skeleton-crossfade-skeleton.is-exiting').exists()).toBe(true)
    expect(slow.find('[data-testid="sk"]').attributes('data-exiting')).toBe('true')
    expect(slow.find('[data-testid="real"]').exists()).toBe(true)
    expect(slow.get('.skeleton-crossfade-content').classes()).not.toContain('is-fast-rise')
    expect(slow.get('.skeleton-crossfade-content').attributes('data-load-reveal')).toBe('skeleton-crossfade')

    // crossfadeMs + 24ms 后骨架彻底从 DOM 移除
    vi.advanceTimersByTime(270)
    await nextTick()
    expect(slow.find('[data-testid="sk"]').exists()).toBe(false)
    expect(slow.find('.skeleton-crossfade-content.is-entering').exists()).toBe(false)
    slow.unmount()
  })
})
