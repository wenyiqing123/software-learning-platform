import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import BlurRevealImage from './BlurRevealImage.vue'

describe('BlurRevealImage', () => {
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

  it('shows GPU shimmer skeleton while loading, blurs in 14px -> 0px (700ms) on load, and clears filter on settle', async () => {
    const wrapper = mount(BlurRevealImage, {
      props: {
        src: 'https://example.com/diagram.png',
        alt: '软件架构示例图',
        aspectRatio: '16 / 9',
      },
    })

    expect(wrapper.attributes('data-image-status')).toBe('loading')
    expect(wrapper.find('.shimmer-surface').exists()).toBe(true)

    const img = wrapper.get('img')
    expect((img.element as HTMLElement).style.filter).toBe('blur(14px)')

    await img.trigger('load')
    expect(wrapper.attributes('data-image-status')).toBe('loaded')

    // 双 rAF 后开始 700ms 清晰过渡，220ms 后卸载骨架屏
    vi.advanceTimersByTime(40)
    await nextTick()
    expect(wrapper.attributes('data-blur-phase')).toBe('revealing')
    expect((img.element as HTMLElement).style.filter).toBe('blur(0px)')
    expect((img.element as HTMLElement).style.transition).toContain('700ms')

    vi.advanceTimersByTime(220)
    await nextTick()
    expect(wrapper.find('.blur-reveal-image-skeleton').exists()).toBe(false)

    // 700ms 结束后清理 filter 与 will-change，保留 objectFit
    vi.advanceTimersByTime(560)
    await nextTick()
    expect(wrapper.attributes('data-blur-phase')).toBe('settled')
    expect((img.element as HTMLElement).style.filter).toBe('')
    expect((img.element as HTMLElement).style.willChange).toBe('')
    expect((img.element as HTMLElement).style.objectFit).toBe('cover')
    wrapper.unmount()
  })

  it('handles browser-cached images immediately without hanging on skeleton', async () => {
    const completeSpy = vi.spyOn(HTMLImageElement.prototype, 'complete', 'get').mockReturnValue(true)
    const widthSpy = vi.spyOn(HTMLImageElement.prototype, 'naturalWidth', 'get').mockReturnValue(640)

    const wrapper = mount(BlurRevealImage, {
      props: {
        src: 'https://example.com/cached.png',
        alt: '缓存图像',
      },
    })

    await nextTick()
    await nextTick()
    expect(wrapper.attributes('data-image-status')).toBe('loaded')

    vi.advanceTimersByTime(800)
    await nextTick()
    expect(wrapper.attributes('data-blur-phase')).toBe('settled')
    expect(wrapper.find('.blur-reveal-image-skeleton').exists()).toBe(false)

    completeSpy.mockRestore()
    widthSpy.mockRestore()
    wrapper.unmount()
  })

  it('renders honest error fallback when image fails to load', async () => {
    const wrapper = mount(BlurRevealImage, {
      props: {
        src: 'https://example.com/broken.png',
        alt: '加载失败示例',
        fallbackText: '示意图加载失败',
      },
    })

    await wrapper.get('img').trigger('error')
    expect(wrapper.attributes('data-image-status')).toBe('error')
    expect(wrapper.find('.blur-reveal-image-skeleton').exists()).toBe(false)
    expect(wrapper.text()).toContain('示意图加载失败')
    wrapper.unmount()
  })

  it('renders crisp image without blur animation under prefers-reduced-motion', async () => {
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: query.includes('prefers-reduced-motion'),
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))

    const wrapper = mount(BlurRevealImage, {
      props: {
        src: 'https://example.com/reduced.png',
        alt: '减弱动态图像',
      },
    })

    await wrapper.get('img').trigger('load')
    expect(wrapper.attributes('data-blur-phase')).toBe('settled')
    expect((wrapper.get('img').element as HTMLElement).style.filter).toBe('')
    wrapper.unmount()
  })
})
