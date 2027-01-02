import { defineComponent, nextTick, ref } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { vSquashTrack } from './vSquashTrack'

function mockSegmentGeometry(container: HTMLElement, rects: Array<{ left: number; top: number; width: number; height: number }>, borderLeft = 1, borderTop = 1) {
  Object.defineProperty(container, 'offsetWidth', { value: 320, configurable: true })
  Object.defineProperty(container, 'offsetHeight', { value: 44, configurable: true })
  container.getBoundingClientRect = () =>
    ({ left: 0, top: 0, width: 320, height: 44, right: 320, bottom: 44, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect

  vi.spyOn(window, 'getComputedStyle').mockImplementation((target: Element) => {
    if (target === container) {
      return {
        position: 'relative',
        borderLeftWidth: `${borderLeft}px`,
        borderTopWidth: `${borderTop}px`,
        borderRadius: '8px',
      } as CSSStyleDeclaration
    }
    return {
      borderLeftWidth: '0px',
      borderTopWidth: '0px',
      borderRadius: '6px',
    } as CSSStyleDeclaration
  })

  const items = Array.from(container.querySelectorAll<HTMLElement>('[role="tab"], [role="menuitem"]'))
  items.forEach((item, idx) => {
    const r = rects[idx] ?? rects[0]!
    item.getBoundingClientRect = () =>
      ({
        left: r.left,
        top: r.top,
        width: r.width,
        height: r.height,
        right: r.left + r.width,
        bottom: r.top + r.height,
        x: r.left,
        y: r.top,
        toJSON: () => ({}),
      }) as DOMRect
  })
}

describe('vSquashTrack directive', () => {
  const origMatchMedia = window.matchMedia
  afterEach(() => {
    vi.restoreAllMocks()
    Object.defineProperty(window, 'matchMedia', { value: origMatchMedia, configurable: true, writable: true })
    document.body.innerHTML = ''
  })

  it('mounts dedicated indicator layer cleanly without mutating text nodes and runs WAAPI squash keyframes on tab switch', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const animateSpy = vi.fn(() => ({
      cancel: vi.fn(),
      finished: Promise.resolve(),
      onfinish: null,
      oncancel: null,
    }))
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const DemoTabs = defineComponent({
      directives: { squashTrack: vSquashTrack },
      setup() {
        const active = ref<'a' | 'b' | 'c'>('a')
        return { active }
      },
      template: `
        <div ref="track" class="demo-track" role="tablist" v-squash-track="{ variant: 'surface' }">
          <button role="tab" :class="{ active: active === 'a' }" @click="active = 'a'"><span>概览</span></button>
          <button role="tab" :class="{ active: active === 'b' }" @click="active = 'b'"><span>图谱浏览</span></button>
          <button role="tab" :class="{ active: active === 'c' }" @click="active = 'c'"><span>关系辨析</span></button>
        </div>
      `,
    })

    const wrapper = mount(DemoTabs, { attachTo: document.body })
    const trackEl = wrapper.element as HTMLElement

    try {
      mockSegmentGeometry(trackEl, [
        { left: 4, top: 4, width: 64, height: 32 },
        { left: 72, top: 4, width: 88, height: 32 },
        { left: 164, top: 4, width: 92, height: 32 },
      ])

      // 首次同步占位：挂载于首项且不播放入场拉伸动画
      ;(wrapper.vm as unknown as { active: 'a' | 'b' | 'c' }).active = 'a'
      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      await nextTick()

      const thumb = trackEl.querySelector('[data-testid="squash-thumb"]') as HTMLElement | null
      expect(thumb).not.toBeNull()
      expect(thumb!.getAttribute('aria-hidden')).toBe('true')
      expect(trackEl.dataset.squashPositioned).toBe('true')
      expect(trackEl.dataset.squashVariant).toBe('surface')
      // 文字节点独立于滑块，零 transform
      expect(wrapper.findAll('button span')[0]!.element.getAttribute('style')).toBeNull()
      expect(animateSpy).not.toHaveBeenCalled()

      // 从第 1 项切换到第 3 项，触发横向拉伸形变动画
      await wrapper.findAll('button')[2]!.trigger('click')
      await flushPromises()
      await nextTick()

      expect(animateSpy).toHaveBeenCalledTimes(1)
      const [keyframes] = animateSpy.mock.calls[0] as unknown as [Keyframe[]]
      const widths = keyframes.map((k) => Number.parseFloat(String(k.width)))
      expect(widths[0]).toBeCloseTo(64, 1)
      expect(Math.max(...widths)).toBeGreaterThan(92)
      expect(widths[widths.length - 1]).toBeCloseTo(92, 1)
      expect(thumb!.style.width).toBe('92px')
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('tracks hovered & keyboard-focused menu items on trackHover menus and springs back to .active on leave', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const animateSpy = vi.fn(() => ({
      cancel: vi.fn(),
      finished: Promise.resolve(),
      onfinish: null,
      oncancel: null,
    }))
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const DemoMenu = defineComponent({
      directives: { squashTrack: vSquashTrack },
      template: `
        <div class="demo-menu" role="menu" v-squash-track="{ itemSelector: '.menu-item', trackHover: true, variant: 'menu' }">
          <a class="menu-item active" role="menuitem" href="#a">知识图谱</a>
          <a class="menu-item" role="menuitem" href="#b">掌握图谱</a>
          <a class="menu-item" role="menuitem" href="#c">AI 助教</a>
        </div>
      `,
    })

    const wrapper = mount(DemoMenu, { attachTo: document.body })
    const trackEl = wrapper.element as HTMLElement

    try {
      mockSegmentGeometry(trackEl, [
        { left: 5, top: 5, width: 162, height: 32 },
        { left: 5, top: 39, width: 162, height: 32 },
        { left: 5, top: 73, width: 162, height: 32 },
      ], 1, 1)

      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      await nextTick()

      const thumb = trackEl.querySelector('[data-testid="squash-thumb"]') as HTMLElement
      expect(thumb.style.top).toBe('4px') // 5 - borderTop(1) = 4

      // 悬停到第 3 项，滑块纵向拉伸滑向 top = 72px
      await wrapper.findAll('.menu-item')[2]!.trigger('mouseover')
      await flushPromises()
      expect(animateSpy).toHaveBeenCalledTimes(1)
      expect(thumb.style.top).toBe('72px')

      // 鼠标移出菜单，滑块弹性返回 .active（第 1 项 top = 4px）
      await wrapper.trigger('mouseleave')
      await flushPromises()
      expect(animateSpy).toHaveBeenCalledTimes(2)
      expect(thumb.style.top).toBe('4px')

      // 键盘焦点（如 ArrowDown 后 item.focus()）进入第 2 项并跟随移动，失焦回到 .active
      await wrapper.findAll('.menu-item')[1]!.trigger('focusin')
      await flushPromises()
      expect(animateSpy).toHaveBeenCalledTimes(3)
      expect(thumb.style.top).toBe('38px')

      await wrapper.trigger('focusout', { relatedTarget: document.body })
      await flushPromises()
      expect(animateSpy).toHaveBeenCalledTimes(4)
      expect(thumb.style.top).toBe('4px')
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('cancels in-flight WAAPI animation cleanly and captures live thumb rect on rapid mid-flight tab interruption', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const cancelSpy = vi.fn()
    const animateSpy = vi.fn(() => ({
      cancel: cancelSpy,
      finished: new Promise(() => {}),
      onfinish: null,
      oncancel: null,
    }))
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const DemoTabs = defineComponent({
      directives: { squashTrack: vSquashTrack },
      setup() {
        const active = ref<'a' | 'b' | 'c'>('a')
        return { active }
      },
      template: `
        <div class="demo-track" role="tablist" v-squash-track="{ variant: 'surface' }">
          <button role="tab" :class="{ active: active === 'a' }" @click="active = 'a'"><span>概览</span></button>
          <button role="tab" :class="{ active: active === 'b' }" @click="active = 'b'"><span>练习</span></button>
          <button role="tab" :class="{ active: active === 'c' }" @click="active = 'c'"><span>图谱</span></button>
        </div>
      `,
    })

    const wrapper = mount(DemoTabs, { attachTo: document.body })
    const trackEl = wrapper.element as HTMLElement

    try {
      mockSegmentGeometry(trackEl, [
        { left: 4, top: 4, width: 60, height: 30 },
        { left: 68, top: 4, width: 64, height: 30 },
        { left: 136, top: 4, width: 68, height: 30 },
      ])

      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      await nextTick()

      const thumb = trackEl.querySelector('[data-testid="squash-thumb"]') as HTMLElement
      // 1) 从第 1 项跳向第 3 项
      await wrapper.findAll('button')[2]!.trigger('click')
      await flushPromises()
      expect(animateSpy).toHaveBeenCalledTimes(1)

      // 模拟动画运行中滑块处于半途（left: 96, width: 82）时迅速中断改点第 2 项
      thumb.getBoundingClientRect = () =>
        ({ left: 96, top: 4, width: 82, height: 30, right: 178, bottom: 34, x: 96, y: 4, toJSON: () => ({}) }) as DOMRect

      await wrapper.findAll('button')[1]!.trigger('click')
      await flushPromises()

      expect(cancelSpy).toHaveBeenCalledTimes(1)
      expect(animateSpy).toHaveBeenCalledTimes(2)
      const [secondKeyframes] = animateSpy.mock.calls[1] as unknown as [Keyframe[]]
      // 从实时中途位置（96 - borderLeft(1) = 95, width = 82）起跳，直达第 2 项（68 - 1 = 67）
      expect(Number.parseFloat(String(secondKeyframes[0]!.left))).toBeCloseTo(95, 1)
      expect(Number.parseFloat(String(secondKeyframes[0]!.width))).toBeCloseTo(82, 1)
      expect(Number.parseFloat(String(secondKeyframes[secondKeyframes.length - 1]!.left))).toBeCloseTo(67, 1)
      expect(Number.parseFloat(String(secondKeyframes[secondKeyframes.length - 1]!.width))).toBeCloseTo(64, 1)
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('does not cancel active WAAPI slide on follow-up sync when target rect drifts under dockActive or minor layout shift', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const cancelSpy = vi.fn()
    const animateSpy = vi.fn(() => ({
      cancel: cancelSpy,
      finished: new Promise(() => {}),
      onfinish: null,
      oncancel: null,
    }))
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const DemoDockTrack = defineComponent({
      directives: { squashTrack: vSquashTrack },
      setup() {
        const active = ref<'a' | 'b'>('a')
        return { active }
      },
      template: `
        <div class="demo-track" role="tablist" v-squash-track="{ variant: 'nav-sub' }">
          <button role="tab" :class="{ active: active === 'a' }">学习概览</button>
          <button role="tab" :class="{ active: active === 'b' }">课程阅读</button>
        </div>
      `,
    })

    const wrapper = mount(DemoDockTrack, { attachTo: document.body })
    const trackEl = wrapper.element as HTMLElement

    try {
      const rects = [
        { left: 4, top: 4, width: 177, height: 32 },
        { left: 4, top: 42, width: 177, height: 32 },
      ]
      mockSegmentGeometry(trackEl, rects)
      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      await nextTick()

      // 模拟 Dock 悬停激活状态下切换目标：第 2 项触发滑行
      trackEl.dataset.dockActive = 'true'
      const buttons = trackEl.querySelectorAll<HTMLElement>('[role="tab"]')
      rects[1] = { left: 1, top: 40, width: 185, height: 33.4 }
      buttons[1]!.getBoundingClientRect = () =>
        ({ left: 1, top: 40, width: 185, height: 33.4, right: 186, bottom: 73.4, x: 1, y: 40, toJSON: () => ({}) }) as DOMRect

      ;(wrapper.vm as unknown as { active: 'a' | 'b' }).active = 'b'
      await nextTick()

      expect(animateSpy).toHaveBeenCalledTimes(1)
      expect(trackEl.dataset.squashAnimating).toBe('true')

      // 模拟紧接着发生的 Dock 尺寸回跳/微调并伴随 MutationObserver/resize 再触发 syncThumb
      buttons[1]!.getBoundingClientRect = () =>
        ({ left: 4, top: 42, width: 177, height: 32, right: 181, bottom: 74, x: 4, y: 42, toJSON: () => ({}) }) as DOMRect
      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      await nextTick()

      // 正在进行中的滑行动画不得被取消，且不应瞬间把动画锁移除
      expect(cancelSpy).not.toHaveBeenCalled()
      expect(trackEl.dataset.squashAnimating).toBe('true')
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('prioritizes explicit .active over sibling aria-current="page" on shared-path query links', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const animateSpy = vi.fn(() => ({
      cancel: vi.fn(),
      finished: Promise.resolve(),
      onfinish: null,
      oncancel: null,
    }))
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const SharedRouteSubmenu = defineComponent({
      directives: { squashTrack: vSquashTrack },
      setup() {
        const currentTab = ref<'course' | 'diagnosis' | 'ppt-pipeline'>('ppt-pipeline')
        return { currentTab }
      },
      template: `
        <div class="nav-sublist" v-squash-track="{ itemSelector: '.nav-subitem', variant: 'nav-sub' }">
          <a href="/admin/content?tab=course" role="menuitem" aria-current="page" class="nav-subitem" :class="{ active: currentTab === 'course' }"><span>课程与知识点</span></a>
          <a href="/admin/content?tab=diagnosis" role="menuitem" aria-current="page" class="nav-subitem" :class="{ active: currentTab === 'diagnosis' }"><span>错因诊断</span></a>
          <a href="/admin/content?tab=ppt-pipeline" role="menuitem" aria-current="page" class="nav-subitem" :class="{ active: currentTab === 'ppt-pipeline' }"><span>PPT 智能建课</span></a>
        </div>
      `,
    })

    const wrapper = mount(SharedRouteSubmenu, { attachTo: document.body })
    const trackEl = wrapper.element as HTMLElement

    try {
      mockSegmentGeometry(trackEl, [
        { left: 4, top: 4, width: 177, height: 32 },
        { left: 4, top: 40, width: 177, height: 32 },
        { left: 4, top: 76, width: 177, height: 32 },
      ], 0, 0)

      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      await nextTick()

      const thumb = trackEl.querySelector('[data-testid="squash-thumb"]') as HTMLElement
      expect(thumb.style.top).toBe('76px')

      ;(wrapper.vm as unknown as { currentTab: 'course' | 'diagnosis' | 'ppt-pipeline' }).currentTab = 'diagnosis'
      await flushPromises()
      await nextTick()
      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      expect(thumb.style.top).toBe('40px')
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('re-aligns thumb silently after a descendant entrance animation finishes (animationend)', async () => {
    const DemoNav = defineComponent({
      directives: { squashTrack: vSquashTrack },
      template: `
        <div class="nav-group-items" v-squash-track="{ itemSelector: '.nav-item', variant: 'nav-primary' }">
          <div class="nav-wrap"><button role="menuitem" class="nav-item">概览</button></div>
          <div class="nav-wrap"><button role="menuitem" class="nav-item active">计划与推荐</button></div>
        </div>
      `,
    })

    const wrapper = mount(DemoNav, { attachTo: document.body })
    const trackEl = wrapper.element as HTMLElement
    try {
      // 模拟首帧入场动画期间 translateY(+8px) 造成的偏下坐标
      mockSegmentGeometry(trackEl, [
        { left: 0, top: 8, width: 180, height: 38 },
        { left: 0, top: 50, width: 180, height: 38 },
      ], 0, 0)
      window.dispatchEvent(new Event('resize'))
      await flushPromises()
      const thumb = trackEl.querySelector('[data-testid="squash-thumb"]') as HTMLElement
      expect(thumb.style.top).toBe('50px')

      // 入场动画结束后按钮回到真实位置 (top: 42)，派发 animationend 应自动无动画精准归位
      mockSegmentGeometry(trackEl, [
        { left: 0, top: 0, width: 180, height: 38 },
        { left: 0, top: 42, width: 180, height: 38 },
      ], 0, 0)
      wrapper.findAll('.nav-wrap')[1]!.element.dispatchEvent(new Event('animationend', { bubbles: false }))
      await flushPromises()
      expect(thumb.style.top).toBe('42px')
    } finally {
      wrapper.unmount()
    }
  })
})
