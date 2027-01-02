import { defineComponent, h, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useHorizontalHoverScroll } from './useHorizontalHoverScroll'

function mountTagBar(labels: string[]) {
  const Host = defineComponent({
    setup() {
      const barRef = ref<HTMLElement | null>(null)
      const hover = useHorizontalHoverScroll(barRef, { itemSelector: '.pill' })
      return { barRef, ...hover }
    },
    render() {
      return h(
        'div',
        {
          ref: 'barRef',
          class: 'tag-bar',
          onMousemove: this.onMouseMove,
          onMouseleave: this.onMouseLeave,
          onScroll: this.syncScrollState,
          onWheel: this.onWheel,
        },
        labels.map((label, idx) => h('button', { key: idx, type: 'button', class: 'pill' }, label)),
      )
    },
  })
  return mount(Host, { attachTo: document.body })
}

describe('useHorizontalHoverScroll', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('auto-scrolls right when hovering near a clipped right-edge pill and supports wheel scrolling', async () => {
    // 开启减弱动态，使 rAF 路径降级为同步到位，便于精确断言目标 scrollLeft
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: true }))

    const wrapper = mountTagBar(['全部', '#标签一', '#标签二', '#标签三', '#标签四', '#标签五'])
    const bar = wrapper.element as HTMLElement

    Object.defineProperty(bar, 'clientWidth', { configurable: true, value: 300 })
    Object.defineProperty(bar, 'scrollWidth', { configurable: true, value: 600 })
    bar.scrollLeft = 0
    vi.spyOn(bar, 'getBoundingClientRect').mockReturnValue({
      left: 0,
      right: 300,
      top: 0,
      bottom: 40,
      width: 300,
      height: 40,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    })

    const pills = Array.from(bar.querySelectorAll<HTMLElement>('.pill'))
    pills.forEach((pill, idx) => {
      Object.defineProperty(pill, 'offsetLeft', { configurable: true, value: idx * 100 })
      Object.defineProperty(pill, 'offsetWidth', { configurable: true, value: 92 })
      vi.spyOn(pill, 'getBoundingClientRect').mockImplementation(() => ({
        left: idx * 100 - bar.scrollLeft,
        right: idx * 100 + 92 - bar.scrollLeft,
        top: 0,
        bottom: 30,
        width: 92,
        height: 30,
        x: idx * 100 - bar.scrollLeft,
        y: 0,
        toJSON: () => ({}),
      }))
    })

    wrapper.vm.syncScrollState()
    await nextTick()
    expect(wrapper.vm.canScrollLeft).toBe(false)
    expect(wrapper.vm.canScrollRight).toBe(true)

    // 悬停到右侧临边第 3 个按钮（left: 200, right: 292 > 300 - 26）触发自动右滚露全并预露下一按钮
    pills[2]!.dispatchEvent(new MouseEvent('mousemove', { clientX: 280, bubbles: true }))
    await nextTick()
    expect(bar.scrollLeft).toBeGreaterThan(0)
    expect(wrapper.vm.canScrollLeft).toBe(true)

    // 滚轮事件进一步横向推进
    const wheelEvt = new WheelEvent('wheel', { deltaY: 120, cancelable: true })
    const prevScroll = bar.scrollLeft
    bar.dispatchEvent(wheelEvt)
    expect(bar.scrollLeft).toBeGreaterThan(prevScroll)

    // 悬停到左侧边缘触发自动回滚
    pills[1]!.dispatchEvent(new MouseEvent('mousemove', { clientX: 12, bubbles: true }))
    await nextTick()
    expect(bar.scrollLeft).toBeLessThan(prevScroll + 120)

    wrapper.unmount()
  })
})
