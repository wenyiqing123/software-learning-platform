import { afterEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import VisualizationViewport from './VisualizationViewport.vue'

describe('VisualizationViewport', () => {
  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('provides a stable viewport with 2D/3D controls and retry state', async () => {
    const wrapper = mount(VisualizationViewport, {
      props: { title: '个人掌握图谱', mode: '2d', error: '图谱暂不可用' },
      slots: { default: '<div data-testid="canvas">canvas</div>' },
    })

    expect(wrapper.text()).toContain('个人掌握图谱')
    expect(wrapper.find('[data-testid="canvas"]').exists()).toBe(true)
    expect(wrapper.get('[aria-label="3D 图谱"]').attributes('disabled')).toBeUndefined()
    expect(wrapper.text()).toContain('图谱暂不可用')

    await wrapper.get('button[aria-label="重试图谱"]').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
    await wrapper.get('button[aria-label="3D 图谱"]').trigger('click')
    expect(wrapper.emitted('mode-change')?.[0]).toEqual(['3d'])
  })

  it('toggles fullscreen mode with overlay slot and supports Escape exit fallback', async () => {
    const wrapper = mount(VisualizationViewport, {
      props: { title: '个人掌握关系', mode: '2d' },
      slots: {
        default: '<div data-testid="canvas">canvas</div>',
        footer: '<div class="legend">掌握程度</div>',
        overlay: '<div data-testid="fs-overlay">节点学习卡片</div>',
      },
    })

    expect(wrapper.classes()).not.toContain('is-fullscreen')
    expect(wrapper.find('[data-testid="fs-overlay"]').exists()).toBe(false)

    await wrapper.get('button[aria-label="全屏图谱"]').trigger('click')
    expect(wrapper.classes()).toContain('is-fullscreen')
    expect(wrapper.emitted('fullscreen-change')?.[0]).toEqual([true])
    expect(wrapper.find('[data-testid="fs-overlay"]').exists()).toBe(true)
    expect(wrapper.find('button[aria-label="退出全屏"]').exists()).toBe(true)

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await wrapper.vm.$nextTick()
    expect(wrapper.classes()).not.toContain('is-fullscreen')
    expect(wrapper.emitted('fullscreen-change')?.[1]).toEqual([false])
    wrapper.unmount()
  })

  it('shows isomorphic graph shimmer skeleton after delay threshold and reveals canvas from blur(14px) to clear', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      return setTimeout(() => cb(performance.now()), 16) as unknown as number
    })
    vi.stubGlobal('cancelAnimationFrame', (id: number) => {
      clearTimeout(id)
    })

    const wrapper = mount(VisualizationViewport, {
      props: {
        title: '课程知识关系',
        mode: '2d',
        loading: true,
        revealKey: 0,
      },
      slots: {
        default: '<div data-testid="canvas">canvas</div>',
      },
    })

    // < 140ms 不闪现骨架
    expect(wrapper.find('[data-testid="visualization-skeleton-overlay"]').exists()).toBe(false)

    // 超过延迟阈值显现 graph-canvas 扫光骨架
    vi.advanceTimersByTime(160)
    await nextTick()
    expect(wrapper.find('[data-testid="visualization-skeleton-overlay"]').exists()).toBe(true)
    expect(wrapper.find('.skeleton-graph-stage').exists()).toBe(true)

    // 数据加载完成并满足最短停留后骨架退出，画布从 blur(14px) 转清晰
    await wrapper.setProps({ loading: false, revealKey: 1 })
    vi.advanceTimersByTime(220)
    await nextTick()
    expect(wrapper.find('.visualization-skeleton-overlay.is-exiting').exists()).toBe(true)

    const revealEl = wrapper.get('.visualization-canvas-reveal').element as HTMLElement
    vi.advanceTimersByTime(40)
    await nextTick()
    expect(revealEl.getAttribute('data-blur-phase')).toBe('revealing')

    vi.advanceTimersByTime(760)
    await nextTick()
    expect(wrapper.find('[data-testid="visualization-skeleton-overlay"]').exists()).toBe(false)
    expect(revealEl.getAttribute('data-blur-phase')).toBe('settled')
    expect(revealEl.style.filter).toBe('')
    wrapper.unmount()
  })

  it('renders searchable input and emits search on input and Enter', async () => {
    const wrapper = mount(VisualizationViewport, {
      props: {
        title: '课程知识关系',
        searchable: true,
        searchValue: '需求分析',
      },
      slots: { default: '<div data-testid="canvas">canvas</div>' },
    })

    const input = wrapper.get('.visualization-search input')
    expect((input.element as HTMLInputElement).value).toBe('需求分析')
    await input.setValue('用例图')
    await input.trigger('keydown.enter')
    expect(wrapper.emitted('search')?.[0]).toEqual(['用例图'])
    expect(wrapper.emitted('search')?.[1]).toEqual(['用例图'])
    wrapper.unmount()
  })
})
