import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import SpringModal from './SpringModal.vue'
import { getActiveModalCount, resetModalManagerForTests } from '../domain/springModalManager'

interface RecordedAnimation {
  el: Element
  keyframes: Keyframe[]
  options: KeyframeAnimationOptions
  cancel: ReturnType<typeof vi.fn>
  resolve: () => void
  settled: boolean
}

function installBrowserWaapiMock() {
  const originalUa = navigator.userAgent
  Object.defineProperty(window.navigator, 'userAgent', {
    configurable: true,
    value: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/130.0.0.0 Safari/537.36',
  })

  const records: RecordedAnimation[] = []
  const originalAnimate = HTMLElement.prototype.animate

  HTMLElement.prototype.animate = function mockAnimate(
    keyframes: Keyframe[] | PropertyIndexedKeyframes | null,
    options?: number | KeyframeAnimationOptions,
  ) {
    let resolveFn!: () => void
    const finished = new Promise<Animation>((resolve) => {
      resolveFn = () => resolve(anim as unknown as Animation)
    })
    const cancelSpy = vi.fn(() => {
      record.settled = true
      resolveFn()
    })
    const record: RecordedAnimation = {
      el: this,
      keyframes: Array.isArray(keyframes) ? keyframes : [],
      options: typeof options === 'number' ? { duration: options } : (options ?? {}),
      cancel: cancelSpy,
      resolve: () => {
        if (!record.settled) {
          record.settled = true
          resolveFn()
        }
      },
      settled: false,
    }
    records.push(record)

    const anim = {
      finished,
      cancel: cancelSpy,
      playState: 'running',
    }
    return anim as unknown as Animation
  }

  return {
    records,
    finishPending: async () => {
      for (const r of records) {
        if (!r.settled) r.resolve()
      }
      await flushPromises()
    },
    restore: () => {
      HTMLElement.prototype.animate = originalAnimate
      Object.defineProperty(window.navigator, 'userAgent', {
        configurable: true,
        value: originalUa,
      })
    },
  }
}

describe('SpringModal', () => {
  let mockMatchMediaMatches = false
  const originalMatchMedia = window.matchMedia

  beforeEach(() => {
    resetModalManagerForTests()
    document.body.innerHTML = ''
    document.body.style.overflow = ''
    mockMatchMediaMatches = false
    window.matchMedia = vi.fn().mockImplementation((query: string) => ({
      matches: query.includes('prefers-reduced-motion') ? mockMatchMediaMatches : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })) as unknown as typeof window.matchMedia
  })

  afterEach(() => {
    resetModalManagerForTests()
    window.matchMedia = originalMatchMedia
    vi.restoreAllMocks()
    document.body.innerHTML = ''
    document.body.style.overflow = ''
  })

  it('plays 0.45 scrim fade-in, 260/20 spring scale with overshoot, and 0.95 non-spring exit before unmounting', async () => {
    const waapi = installBrowserWaapiMock()
    const wrapper = mount(SpringModal, {
      attachTo: document.body,
      props: { open: false, backdropTestId: 'spring-backdrop' },
      slots: {
        default: '<div role="dialog" aria-modal="true" class="test-card"><button type="button">OK</button></div>',
      },
    })

    await wrapper.setProps({ open: true })
    await flushPromises()

    const backdrop = document.body.querySelector('[data-testid="spring-backdrop"]') as HTMLElement
    const scrim = backdrop.querySelector('.spring-modal-scrim') as HTMLElement
    const card = backdrop.querySelector('.test-card') as HTMLElement

    expect(backdrop).not.toBeNull()
    expect(document.body.style.overflow).toBe('hidden')

    // 校验遮罩淡入 0 -> 0.45 与卡片 0.8 -> 1 弹簧过冲及 160ms 快速淡入
    const enterScrimAnim = waapi.records.find((r) => r.el === scrim)
    const enterCardOpacity = waapi.records.find((r) => r.el === card && r.keyframes.some((k) => 'opacity' in k))
    const enterCardScale = waapi.records.find((r) => r.el === card && r.keyframes.some((k) => 'transform' in k))

    expect(enterScrimAnim?.keyframes).toEqual([{ opacity: 0 }, { opacity: 0.45 }])
    expect(enterCardOpacity?.options.duration).toBe(160)
    expect(enterCardScale?.keyframes[0]?.transform).toBe('scale(0.80000)')
    expect(enterCardScale?.keyframes[enterCardScale.keyframes.length - 1]?.transform).toBe('scale(1.00000)')
    const hasOvershoot = enterCardScale!.keyframes.some((k) => {
      const m = String(k.transform).match(/scale\(([^)]+)\)/)
      return m ? Number.parseFloat(m[1]!) > 1.005 : false
    })
    expect(hasOvershoot).toBe(true)

    await waapi.finishPending()
    expect(card.style.willChange).toBe('')
    expect(card.style.transform).toBe('')

    // 关闭弹窗：动画结束前 DOM 保留且立刻挂 is-leaving，仅 0.95 轻缩淡出
    waapi.records.length = 0
    await wrapper.setProps({ open: false })
    await flushPromises()

    expect(document.body.querySelector('[data-testid="spring-backdrop"]')).not.toBeNull()
    expect(backdrop.classList.contains('is-leaving')).toBe(true)
    expect(wrapper.emitted('after-leave')).toBeFalsy()

    const leaveCardAnim = waapi.records.find((r) => r.el === card)
    const leaveScrimAnim = waapi.records.find((r) => r.el === scrim)
    expect(leaveScrimAnim?.keyframes[leaveScrimAnim.keyframes.length - 1]?.opacity).toBe(0)
    expect(leaveCardAnim?.keyframes[leaveCardAnim.keyframes.length - 1]).toEqual({
      opacity: 0,
      transform: 'scale(0.95)',
    })

    // 完成关闭动画后才移除 DOM 并触发 after-leave
    await waapi.finishPending()
    expect(document.body.querySelector('[data-testid="spring-backdrop"]')).toBeNull()
    expect(wrapper.emitted('after-leave')).toHaveLength(1)
    expect(document.body.style.overflow).toBe('')

    wrapper.unmount()
    waapi.restore()
  })

  it('cancels previous animations cleanly and leaves zero stale backdrop across 5 rapid open/close toggles', async () => {
    const waapi = installBrowserWaapiMock()
    const wrapper = mount(SpringModal, {
      attachTo: document.body,
      props: { open: false, backdropTestId: 'rapid-backdrop' },
      slots: {
        default: '<div role="dialog" aria-modal="true"><button type="button">Action</button></div>',
      },
    })

    for (let i = 0; i < 5; i++) {
      await wrapper.setProps({ open: true })
      await flushPromises()
      await wrapper.setProps({ open: false })
      await flushPromises()
    }

    const cancelledCount = waapi.records.filter((r) => r.cancel.mock.calls.length > 0).length
    expect(cancelledCount).toBeGreaterThan(0)

    await waapi.finishPending()
    expect(document.body.querySelector('[data-testid="rapid-backdrop"]')).toBeNull()
    expect(getActiveModalCount()).toBe(0)
    expect(document.body.style.overflow).toBe('')

    wrapper.unmount()
    waapi.restore()
  })

  it('manages nested modal backdrop opacity (0.45 base, 0.14 nested), Escape top-only closing, and reference-counted scroll lock', async () => {
    const waapi = installBrowserWaapiMock()
    const Host = defineComponent({
      components: { SpringModal },
      setup() {
        const firstOpen = ref(false)
        const secondOpen = ref(false)
        return { firstOpen, secondOpen }
      },
      template: `
        <div>
          <SpringModal :open="firstOpen" backdrop-test-id="modal-1" @close="firstOpen = false">
            <div role="dialog" aria-modal="true"><button type="button" data-testid="m1-btn">M1</button></div>
          </SpringModal>
          <SpringModal :open="secondOpen" backdrop-test-id="modal-2" @close="secondOpen = false">
            <div role="dialog" aria-modal="true"><button type="button" data-testid="m2-btn">M2</button></div>
          </SpringModal>
        </div>
      `,
    })

    const wrapper = mount(Host, { attachTo: document.body })
    wrapper.vm.firstOpen = true
    await flushPromises()
    await waapi.finishPending()

    const firstBackdrop = document.body.querySelector('[data-testid="modal-1"]') as HTMLElement
    expect(firstBackdrop.classList.contains('is-nested')).toBe(false)

    waapi.records.length = 0
    wrapper.vm.secondOpen = true
    await flushPromises()

    const secondBackdrop = document.body.querySelector('[data-testid="modal-2"]') as HTMLElement
    const secondScrim = secondBackdrop.querySelector('.spring-modal-scrim') as HTMLElement
    expect(secondBackdrop.classList.contains('is-nested')).toBe(true)
    const nestedScrimEnter = waapi.records.find((r) => r.el === secondScrim)
    expect(nestedScrimEnter?.keyframes).toEqual([{ opacity: 0 }, { opacity: 0.14 }])

    await waapi.finishPending()

    // Esc 仅关闭顶层第二层弹窗，且 body.overflow 保持锁定直到第一层也关闭
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await flushPromises()
    await waapi.finishPending()
    expect(wrapper.vm.secondOpen).toBe(false)
    expect(wrapper.vm.firstOpen).toBe(true)
    expect(document.body.style.overflow).toBe('hidden')

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await flushPromises()
    await waapi.finishPending()
    expect(wrapper.vm.firstOpen).toBe(false)
    expect(document.body.style.overflow).toBe('')

    wrapper.unmount()
    waapi.restore()
  })

  it('degrades to opacity-only transitions without scale overshoot under prefers-reduced-motion: reduce', async () => {
    mockMatchMediaMatches = true
    const waapi = installBrowserWaapiMock()
    const wrapper = mount(SpringModal, {
      attachTo: document.body,
      props: { open: false, backdropTestId: 'reduced-backdrop' },
      slots: {
        default: '<div role="dialog" aria-modal="true" class="reduced-card"><button type="button">OK</button></div>',
      },
    })

    await wrapper.setProps({ open: true })
    await flushPromises()

    const card = document.body.querySelector('.reduced-card') as HTMLElement
    const scrim = document.body.querySelector('.spring-modal-scrim') as HTMLElement
    const cardAnims = waapi.records.filter((r) => r.el === card)
    const scrimAnim = waapi.records.find((r) => r.el === scrim)

    expect(scrimAnim?.keyframes).toEqual([{ opacity: 0 }, { opacity: 0.45 }])
    expect(cardAnims).toHaveLength(1)
    expect(cardAnims[0]?.keyframes).toEqual([{ opacity: 0 }, { opacity: 1 }])

    await waapi.finishPending()
    waapi.records.length = 0
    await wrapper.setProps({ open: false })
    await flushPromises()

    const leaveCardAnim = waapi.records.find((r) => r.el === card)
    expect(leaveCardAnim?.keyframes).toEqual([{ opacity: 1 }, { opacity: 0 }])

    await waapi.finishPending()
    wrapper.unmount()
    waapi.restore()
  })

  it('unmounts synchronously in jsdom default environment without blocking unit test assertions', async () => {
    const wrapper = mount(SpringModal, {
      attachTo: document.body,
      props: { open: true, backdropTestId: 'jsdom-backdrop' },
      slots: {
        default: '<div role="dialog" aria-modal="true"><button type="button">Close</button></div>',
      },
    })
    await flushPromises()
    expect(document.body.querySelector('[data-testid="jsdom-backdrop"]')).not.toBeNull()

    await wrapper.setProps({ open: false })
    await flushPromises()
    expect(document.body.querySelector('[data-testid="jsdom-backdrop"]')).toBeNull()
    expect(document.body.style.overflow).toBe('')
    wrapper.unmount()
  })
})
