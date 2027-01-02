import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import BackToTopCapsule from './BackToTopCapsule.vue'

describe('BackToTopCapsule', () => {
  let currentScrollY = 0

  beforeEach(() => {
    currentScrollY = 0
    vi.stubGlobal('scrollY', 0)
    Object.defineProperty(window, 'scrollY', {
      configurable: true,
      get: () => currentScrollY,
    })
    Object.defineProperty(document.documentElement, 'scrollHeight', {
      configurable: true,
      value: 2200,
    })
    Object.defineProperty(window, 'innerHeight', {
      configurable: true,
      value: 800,
    })
    Object.defineProperty(window, 'innerWidth', {
      configurable: true,
      value: 1280,
    })
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      cb(16)
      return 1
    })
    vi.stubGlobal('cancelAnimationFrame', vi.fn())
  })

  afterEach(() => {
    document.body.innerHTML = ''
    document.documentElement.classList.remove('has-fullscreen')
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('stays hidden near top, appears past threshold, and scrolls smoothly to top on click', async () => {
    const scrollToSpy = vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
    const wrapper = mount(BackToTopCapsule, {
      attachTo: document.body,
      props: { enabled: true, threshold: 260 },
    })

    expect(document.querySelector('[data-testid="back-to-top-capsule"]')).toBeNull()

    currentScrollY = 420
    window.dispatchEvent(new Event('scroll'))
    await nextTick()

    const btn = document.querySelector<HTMLButtonElement>('[data-testid="back-to-top-capsule"]')
    expect(btn).not.toBeNull()
    expect(btn?.getAttribute('aria-label')).toBe('返回页面顶部')
    expect(btn?.style.bottom).toBe('24px')

    btn!.click()
    await nextTick()
    expect(scrollToSpy).toHaveBeenCalledWith({ top: 0, left: 0, behavior: 'smooth' })

    // 滚回顶部后自动隐藏
    currentScrollY = 40
    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(document.querySelector('[data-testid="back-to-top-capsule"]')).toBeNull()

    wrapper.unmount()
  })

  it('hides when disabled or fullscreen and lifts bottom offset to avoid overlapping corner widgets', async () => {
    currentScrollY = 500
    const wrapper = mount(BackToTopCapsule, {
      attachTo: document.body,
      props: {
        enabled: true,
        avoidBottomToast: true,
        avoidFocusMode: 'pill',
      },
    })
    await nextTick()

    const btn = document.querySelector<HTMLButtonElement>('[data-testid="back-to-top-capsule"]')
    expect(btn).not.toBeNull()
    expect(btn?.style.bottom).toBe('164px')

    // 全屏模式自动隐藏
    document.documentElement.classList.add('has-fullscreen')
    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(document.querySelector('[data-testid="back-to-top-capsule"]')).toBeNull()

    // 退出全屏但 disabled 时保持隐藏
    document.documentElement.classList.remove('has-fullscreen')
    await wrapper.setProps({ enabled: false })
    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(document.querySelector('[data-testid="back-to-top-capsule"]')).toBeNull()

    wrapper.unmount()
  })
})
