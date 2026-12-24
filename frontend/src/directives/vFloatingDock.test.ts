import { defineComponent, nextTick, ref } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { vFloatingDock } from './vFloatingDock'
import { vSquashTrack } from './vSquashTrack'

function mockDockGeometry(
  container: HTMLElement,
  rects: Array<{ left: number; top: number; width: number; height: number }>,
) {
  Object.defineProperty(container, 'offsetWidth', { value: 480, configurable: true })
  Object.defineProperty(container, 'offsetHeight', { value: 48, configurable: true })
  container.getBoundingClientRect = () =>
    ({ left: 0, top: 0, width: 480, height: 48, right: 480, bottom: 48, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect

  vi.spyOn(window, 'getComputedStyle').mockImplementation((target: Element) => {
    if (target === container) {
      return {
        position: 'relative',
        borderLeftWidth: '0px',
        borderTopWidth: '0px',
        borderRadius: '10px',
      } as CSSStyleDeclaration
    }
    return {
      borderLeftWidth: '1px',
      borderTopWidth: '1px',
      borderRadius: '999px',
    } as CSSStyleDeclaration
  })

  const items = Array.from(container.querySelectorAll<HTMLElement>('.dock-item'))
  items.forEach((item, idx) => {
    const r = rects[idx] ?? rects[0]!
    Object.defineProperty(item, 'offsetWidth', { value: r.width, configurable: true })
    Object.defineProperty(item, 'offsetHeight', { value: r.height, configurable: true })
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

function createManualRafDriver() {
  let nextId = 1
  let simTime = 100
  const queue = new Map<number, FrameRequestCallback>()

  vi.spyOn(performance, 'now').mockImplementation(() => simTime)
  vi.spyOn(window, 'requestAnimationFrame').mockImplementation((cb: FrameRequestCallback) => {
    const id = nextId++
    queue.set(id, cb)
    return id
  })
  vi.spyOn(window, 'cancelAnimationFrame').mockImplementation((id: number) => {
    queue.delete(id)
  })

  const stepFrames = (count: number, dtMs = 16.67) => {
    for (let i = 0; i < count; i++) {
      simTime += dtMs
      const pending = Array.from(queue.entries())
      queue.clear()
      for (const [, cb] of pending) {
        cb(simTime)
      }
    }
  }

  return { stepFrames, pendingCount: () => queue.size }
}

function parseTransform(transform: string): { scale: number; liftY: number } {
  const liftMatch = transform.match(/translate3d\([^,]+,\s*([-\d.]+)px/)
  const scaleMatch = transform.match(/scale\(([\d.]+)\)/)
  return {
    liftY: liftMatch ? Number.parseFloat(liftMatch[1]!) : 0,
    scale: scaleMatch ? Number.parseFloat(scaleMatch[1]!) : 1,
  }
}

describe('vFloatingDock directive', () => {
  const origMatchMedia = window.matchMedia

  afterEach(() => {
    vi.restoreAllMocks()
    Object.defineProperty(window, 'matchMedia', { value: origMatchMedia, configurable: true, writable: true })
    document.body.innerHTML = ''
  })

  it('scales hovered items by proximity, pushes neighbors with dynamic margins, counter-scales labels, and settles elastically on exit', async () => {
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const raf = createManualRafDriver()

    const DemoDock = defineComponent({
      directives: { floatingDock: vFloatingDock },
      setup() {
        const selected = ref(0)
        return { selected }
      },
      template: `
        <nav class="demo-pill-bar" v-floating-dock="{ itemSelector: '.pill-btn', variant: 'pill' }">
          <button type="button" class="pill-btn" :class="{ active: selected === 0 }" @click="selected = 0"><span class="dock-label">学习目标</span></button>
          <button type="button" class="pill-btn" :class="{ active: selected === 1 }" @click="selected = 1"><span class="dock-label">需求边界</span></button>
          <button type="button" class="pill-btn" :class="{ active: selected === 2 }" @click="selected = 2"><span class="dock-label">动手检查</span></button>
          <button type="button" class="pill-btn" :class="{ active: selected === 3 }" @click="selected = 3"><span class="dock-label">延伸阅读</span></button>
        </nav>
      `,
    })

    const wrapper = mount(DemoDock, { attachTo: document.body })
    const navEl = wrapper.element as HTMLElement

    try {
      mockDockGeometry(navEl, [
        { left: 10, top: 10, width: 76, height: 28 },
        { left: 94, top: 10, width: 76, height: 28 },
        { left: 178, top: 10, width: 76, height: 28 },
        { left: 262, top: 10, width: 76, height: 28 },
      ])

      const buttons = wrapper.findAll('.pill-btn').map((w) => w.element as HTMLElement)
      const labels = wrapper.findAll('.dock-label').map((w) => w.element as HTMLElement)

      expect(navEl.dataset.floatingDock).toBe('ready')
      expect(navEl.dataset.dockTone).toBe('light-blue')
      expect(buttons[0]!.dataset.dockSelected).toBe('true')

      // 指针悬停到第 2 个胶囊中心 x = 94 + 38 = 132
      navEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 132, bubbles: true }))
      raf.stepFrames(18)

      const pose1 = parseTransform(buttons[1]!.style.transform)
      const pose0 = parseTransform(buttons[0]!.style.transform)
      const pose3 = parseTransform(buttons[3]!.style.transform)

      expect(navEl.dataset.dockActive).toBe('true')
      expect(pose1.scale).toBeGreaterThan(1.12)
      expect(pose1.liftY).toBeLessThan(-3.5)
      expect(pose0.scale).toBeGreaterThan(1.01)
      expect(pose1.scale).toBeGreaterThan(pose0.scale)
      expect(pose0.scale).toBeGreaterThan(pose3.scale)

      // 动态外边距同步推开防遮挡：单侧外边距 >= w * (s - 1) / 2
      const marginL1 = Number.parseFloat(buttons[1]!.style.marginLeft)
      const marginR1 = Number.parseFloat(buttons[1]!.style.marginRight)
      expect(marginL1).toBeCloseTo(marginR1, 1)
      expect(marginL1).toBeGreaterThanOrEqual((76 * (pose1.scale - 1)) / 2)

      // 悬浮标签反向缩放保持恒定字号（s * (1 / s) === 1.0）
      const labelScaleMatch = labels[1]!.style.transform.match(/scale\(([\d.]+)\)/)
      expect(labelScaleMatch).toBeTruthy()
      const labelScale = Number.parseFloat(labelScaleMatch![1]!)
      expect(labelScale * pose1.scale).toBeCloseTo(1, 2)

      // 点击第 3 个胶囊，锁定浅蓝描边选中态
      await wrapper.findAll('.pill-btn')[2]!.trigger('click')
      await nextTick()
      await flushPromises()
      expect(buttons[2]!.dataset.dockSelected).toBe('true')
      expect(buttons[0]!.dataset.dockSelected).toBeUndefined()

      // 指针离场后进入弹性回落，并记录到轻微过冲后完全收敛归位
      navEl.dispatchEvent(new MouseEvent('mouseleave', { bubbles: true }))
      let minScaleOnExit = 2
      for (let f = 0; f < 55; f++) {
        raf.stepFrames(1)
        const p = parseTransform(buttons[1]!.style.transform || 'scale(1)')
        if (buttons[1]!.style.transform) {
          minScaleOnExit = Math.min(minScaleOnExit, p.scale)
        }
      }

      expect(minScaleOnExit).toBeLessThan(1)
      expect(navEl.dataset.dockActive).toBe('false')
      expect(buttons[1]!.style.transform).toBe('')
      expect(buttons[1]!.style.marginLeft).toBe('')
      expect(buttons[1]!.style.marginRight).toBe('')
      expect(labels[1]!.style.transform).toBe('')
      expect(raf.pendingCount()).toBe(0)
    } finally {
      wrapper.unmount()
    }
  })

  it('coordinates with vSquashTrack in lockstep on hovered active pills without breaking WAAPI selection switch', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const animHolder: { current: { onfinish: (() => void) | null } | null } = { current: null }
    const animateSpy = vi.fn(() => {
      const anim = {
        cancel: vi.fn(),
        finished: Promise.resolve(),
        onfinish: null as (() => void) | null,
        oncancel: null as (() => void) | null,
      }
      animHolder.current = anim
      return anim
    })
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const raf = createManualRafDriver()

    const CombinedTrack = defineComponent({
      directives: { squashTrack: vSquashTrack, floatingDock: vFloatingDock },
      setup() {
        const active = ref(0)
        return { active }
      },
      template: `
        <nav
          class="demo-combined"
          v-squash-track="{ itemSelector: '.toc-item', variant: 'accent-soft-bordered' }"
          v-floating-dock="{ itemSelector: '.toc-item', variant: 'pill' }"
        >
          <button type="button" class="toc-item" :class="{ active: active === 0 }" @click="active = 0"><span class="dock-label">学习目标</span></button>
          <button type="button" class="toc-item" :class="{ active: active === 1 }" @click="active = 1"><span class="dock-label">核心原理</span></button>
          <button type="button" class="toc-item" :class="{ active: active === 2 }" @click="active = 2"><span class="dock-label">延伸阅读</span></button>
        </nav>
      `,
    })

    const wrapper = mount(CombinedTrack, { attachTo: document.body })
    const navEl = wrapper.element as HTMLElement

    try {
      mockDockGeometry(navEl, [
        { left: 8, top: 12, width: 76, height: 28 },
        { left: 92, top: 12, width: 76, height: 28 },
        { left: 176, top: 12, width: 76, height: 28 },
      ])

      const thumbEl = navEl.querySelector<HTMLElement>('.squash-thumb')!
      expect(thumbEl).toBeTruthy()
      navEl.dispatchEvent(new CustomEvent('dock:settled'))
      await flushPromises()
      expect(navEl.dataset.squashPositioned).toBe('true')

      // 指针悬停到当前已选中的第 0 个胶囊（center = 46）
      navEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 46, bubbles: true }))
      raf.stepFrames(16)

      const btn0 = wrapper.findAll('.toc-item')[0]!.element as HTMLElement
      // .squash-thumb 应严格同步第 0 个胶囊的 transform，保持零偏移融合
      expect(thumbEl.style.transform).toBe(btn0.style.transform)
      expect(thumbEl.style.transformOrigin).toBe('center bottom')

      // 悬停同时点击切换到第 2 个胶囊：应平滑触发 squash-stretch 滑块过渡
      await wrapper.findAll('.toc-item')[1]!.trigger('click')
      await nextTick()
      await flushPromises()
      expect(animateSpy).toHaveBeenCalled()
      expect(navEl.dataset.squashAnimating).toBe('true')

      // 动画结束后交还 Dock 锁步跟踪，且不残留动画锁标记
      animHolder.current?.onfinish?.()
      expect(navEl.dataset.squashAnimating).toBeUndefined()
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('ignores touch pointers and stays neutral under prefers-reduced-motion', async () => {
    const raf = createManualRafDriver()

    // 1. 触屏指针输入不应触发悬停放大，避免移动端滑屏粘滞
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const TouchDock = defineComponent({
      directives: { floatingDock: vFloatingDock },
      template: `
        <div class="demo-touch" v-floating-dock="{ variant: 'icon' }">
          <button type="button" aria-pressed="true">A</button>
          <button type="button" aria-pressed="false">B</button>
        </div>
      `,
    })

    const touchWrapper = mount(TouchDock, { attachTo: document.body })
    const touchContainer = touchWrapper.element as HTMLElement
    try {
      mockDockGeometry(touchContainer, [
        { left: 4, top: 4, width: 40, height: 40 },
        { left: 52, top: 4, width: 40, height: 40 },
      ])
      const touchBtns = touchWrapper.findAll('button').map((b) => b.element as HTMLElement)
      const PointerCtor = window.PointerEvent ?? window.MouseEvent
      const downEvt = new PointerCtor('pointerdown', { bubbles: true })
      Object.defineProperty(downEvt, 'pointerType', { value: 'touch' })
      touchContainer.dispatchEvent(downEvt)
      touchContainer.dispatchEvent(new MouseEvent('mousemove', { clientX: 24, bubbles: true }))
      raf.stepFrames(5)
      expect(touchBtns[0]!.style.transform).toBe('')
      expect(touchContainer.dataset.dockActive).toBe('false')
    } finally {
      touchWrapper.unmount()
    }

    // 2. prefers-reduced-motion 下保持静态且保留浅蓝选中态标记
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: true } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const ReducedDock = defineComponent({
      directives: { floatingDock: vFloatingDock },
      template: `
        <div class="demo-reduced" v-floating-dock="{ variant: 'icon' }">
          <button type="button" aria-pressed="true">A</button>
          <button type="button" aria-pressed="false">B</button>
        </div>
      `,
    })

    const wrapper = mount(ReducedDock, { attachTo: document.body })
    const container = wrapper.element as HTMLElement
    try {
      mockDockGeometry(container, [
        { left: 4, top: 4, width: 40, height: 40 },
        { left: 52, top: 4, width: 40, height: 40 },
      ])

      const btns = wrapper.findAll('button').map((b) => b.element as HTMLElement)
      expect(btns[0]!.dataset.dockSelected).toBe('true')
      expect(btns[1]!.dataset.dockSelected).toBeUndefined()

      container.dispatchEvent(new MouseEvent('mousemove', { clientX: 24, bubbles: true }))
      raf.stepFrames(5)
      expect(btns[0]!.style.transform).toBe('')
      expect(container.dataset.dockActive).toBe('false')
    } finally {
      wrapper.unmount()
    }
  })

  it('drives vertical Y-axis menu docks, isolates nested submenu tracks, and clears marginTop/marginBottom on leave', async () => {
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const raf = createManualRafDriver()

    const VerticalMenu = defineComponent({
      directives: { floatingDock: vFloatingDock },
      setup() {
        const activePrimary = ref(0)
        const activeSub = ref(0)
        return { activePrimary, activeSub }
      },
      template: `
        <div class="nav-group-items" v-floating-dock="{ itemSelector: '.nav-item', variant: 'menu', axis: 'y' }">
          <div class="nav-group-wrap">
            <button type="button" class="nav-item" :class="{ active: activePrimary === 0 }" @click="activePrimary = 0">
              <span class="dock-label">概览与课程</span>
            </button>
            <div class="nav-sublist" v-floating-dock="{ itemSelector: '.nav-subitem', variant: 'menu', axis: 'y' }">
              <a href="#s1" class="nav-subitem" :class="{ active: activeSub === 0 }" @click.prevent="activeSub = 0"><span class="dock-label">学习概览</span></a>
              <a href="#s2" class="nav-subitem" :class="{ active: activeSub === 1 }" @click.prevent="activeSub = 1"><span class="dock-label">课程阅读</span></a>
            </div>
          </div>
          <div class="nav-group-wrap">
            <button type="button" class="nav-item" :class="{ active: activePrimary === 1 }" @click="activePrimary = 1">
              <span class="dock-label">图谱与助教</span>
            </button>
          </div>
        </div>
      `,
    })

    const wrapper = mount(VerticalMenu, { attachTo: document.body })
    const primaryTrack = wrapper.element as HTMLElement
    const subTrack = wrapper.find('.nav-sublist').element as HTMLElement

    try {
      Object.defineProperty(primaryTrack, 'offsetWidth', { value: 210, configurable: true })
      Object.defineProperty(primaryTrack, 'offsetHeight', { value: 220, configurable: true })
      primaryTrack.getBoundingClientRect = () =>
        ({ left: 0, top: 0, width: 210, height: 220, right: 210, bottom: 220, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect

      Object.defineProperty(subTrack, 'offsetWidth', { value: 180, configurable: true })
      Object.defineProperty(subTrack, 'offsetHeight', { value: 74, configurable: true })
      subTrack.getBoundingClientRect = () =>
        ({ left: 20, top: 44, width: 180, height: 74, right: 200, bottom: 118, x: 20, y: 44, toJSON: () => ({}) }) as DOMRect

      const navItems = wrapper.findAll('.nav-item').map((w) => w.element as HTMLElement)
      const subItems = wrapper.findAll('.nav-subitem').map((w) => w.element as HTMLElement)

      navItems[0]!.getBoundingClientRect = () => ({ left: 0, top: 0, width: 210, height: 38, right: 210, bottom: 38, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect
      navItems[1]!.getBoundingClientRect = () => ({ left: 0, top: 124, width: 210, height: 38, right: 210, bottom: 162, x: 0, y: 124, toJSON: () => ({}) }) as DOMRect
      subItems[0]!.getBoundingClientRect = () => ({ left: 30, top: 48, width: 170, height: 32, right: 200, bottom: 80, x: 30, y: 48, toJSON: () => ({}) }) as DOMRect
      subItems[1]!.getBoundingClientRect = () => ({ left: 30, top: 82, width: 170, height: 32, right: 200, bottom: 114, x: 30, y: 82, toJSON: () => ({}) }) as DOMRect

      expect(primaryTrack.dataset.dockAxis).toBe('y')
      expect(subTrack.dataset.dockAxis).toBe('y')
      expect(navItems[0]!.dataset.dockSelected).toBe('true')
      expect(subItems[0]!.dataset.dockSelected).toBe('true')

      // 悬停到一级菜单第 2 项（centerOffsetY = 143）：纵向放大上移 + 动态 marginTop/marginBottom + 标签反向缩放
      navItems[1]!.dispatchEvent(new MouseEvent('mousemove', { clientX: 80, clientY: 143, bubbles: true }))
      raf.stepFrames(18)

      const pose1 = parseTransform(navItems[1]!.style.transform)
      expect(primaryTrack.dataset.dockActive).toBe('true')
      expect(pose1.scale).toBeGreaterThan(1.03)
      expect(pose1.liftY).toBeLessThan(-1)
      expect(Number.parseFloat(navItems[1]!.style.marginTop)).toBeGreaterThan(3)
      expect(Number.parseFloat(navItems[1]!.style.marginBottom)).toBeGreaterThan(3)
      expect(navItems[1]!.style.marginLeft).toBe('')
      const subLabel = navItems[1]!.querySelector('.dock-label') as HTMLElement
      const labelMat = subLabel.style.transform.match(/scale\(([\d.]+)\)/)
      expect(Number.parseFloat(labelMat![1]!) * pose1.scale).toBeCloseTo(1, 2)

      // 鼠标移入内层子菜单：外层主轨必须立刻退出悬停隔离，由子轨接管缩放推开
      subItems[1]!.dispatchEvent(new MouseEvent('mousemove', { clientX: 90, clientY: 98, bubbles: true }))
      raf.stepFrames(55)

      expect(primaryTrack.dataset.dockActive).toBe('false')
      expect(navItems[1]!.style.marginTop).toBe('')
      expect(subTrack.dataset.dockActive).toBe('true')
      expect(Number.parseFloat(subItems[1]!.style.marginTop)).toBeGreaterThan(2.5)

      // 点击子菜单第 2 项锁定选中态并离场收敛
      await wrapper.findAll('.nav-subitem')[1]!.trigger('click')
      await nextTick()
      await flushPromises()
      expect(subItems[1]!.dataset.dockSelected).toBe('true')
      expect(subItems[0]!.dataset.dockSelected).toBeUndefined()

      subTrack.dispatchEvent(new MouseEvent('mouseleave', { bubbles: true }))
      raf.stepFrames(55)
      expect(subTrack.dataset.dockActive).toBe('false')
      expect(subItems[1]!.style.transform).toBe('')
      expect(subItems[1]!.style.marginTop).toBe('')
    } finally {
      wrapper.unmount()
    }
  })

  it('preserves hovered pose and uninterrupted vSquashTrack flight across inline directive updated() hooks', async () => {
    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const cancelSpy = vi.fn()
    const animHolder: { current: { onfinish: (() => void) | null } | null } = { current: null }
    const animateSpy = vi.fn(() => {
      const anim = {
        cancel: cancelSpy,
        finished: Promise.resolve(),
        onfinish: null as (() => void) | null,
        oncancel: null as (() => void) | null,
      }
      animHolder.current = anim
      return anim
    })
    const origAnimate = HTMLElement.prototype.animate
    HTMLElement.prototype.animate = animateSpy as unknown as typeof HTMLElement.prototype.animate

    const raf = createManualRafDriver()

    const CombinedSubMenu = defineComponent({
      directives: { squashTrack: vSquashTrack, floatingDock: vFloatingDock },
      setup() {
        const active = ref(0)
        return { active }
      },
      template: `
        <nav
          class="demo-sublist"
          v-squash-track="{ itemSelector: '.sub-btn', variant: 'nav-sub' }"
          v-floating-dock="{ itemSelector: '.sub-btn', variant: 'menu', axis: 'y' }"
        >
          <button type="button" class="sub-btn" :class="{ active: active === 0 }" @click="active = 0"><span class="dock-label">学习概览</span></button>
          <button type="button" class="sub-btn" :class="{ active: active === 1 }" @click="active = 1"><span class="dock-label">课程阅读</span></button>
          <button type="button" class="sub-btn" :class="{ active: active === 2 }" @click="active = 2"><span class="dock-label">笔记与收藏</span></button>
        </nav>
      `,
    })

    const wrapper = mount(CombinedSubMenu, { attachTo: document.body })
    const navEl = wrapper.element as HTMLElement

    try {
      mockDockGeometry(navEl, [
        { left: 10, top: 4, width: 177, height: 32 },
        { left: 10, top: 38, width: 177, height: 32 },
        { left: 10, top: 72, width: 177, height: 32 },
      ])
      const btns = wrapper.findAll('.sub-btn').map((w) => w.element as HTMLElement)
      navEl.dispatchEvent(new CustomEvent('dock:settled'))
      await flushPromises()

      // 悬停到第 2 项（centerOffsetY = 54）并触发父组件内联绑定重渲染（模拟点击切换）
      navEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 80, clientY: 54, bubbles: true }))
      raf.stepFrames(16)
      const hoverMarginBeforeClick = btns[1]!.style.marginTop
      expect(Number.parseFloat(hoverMarginBeforeClick)).toBeGreaterThan(0.5)

      await wrapper.findAll('.sub-btn')[1]!.trigger('click')
      await nextTick()
      await flushPromises()

      // updated() 不得瞬间清空正在悬停中的外边距，也不得中止正在播放的 WAAPI 滑动动画
      expect(btns[1]!.style.marginTop).toBe(hoverMarginBeforeClick)
      expect(animateSpy).toHaveBeenCalledTimes(1)
      expect(cancelSpy).not.toHaveBeenCalled()
      expect(navEl.dataset.squashAnimating).toBe('true')

      animHolder.current?.onfinish?.()
      expect(navEl.dataset.squashAnimating).toBeUndefined()
      expect(btns[1]!.dataset.dockSelected).toBe('true')
    } finally {
      HTMLElement.prototype.animate = origAnimate
      wrapper.unmount()
    }
  })

  it('prevents rightmost pill hover expansion from overflowing tight horizontal dock bounds', async () => {
    const raf = createManualRafDriver()

    const TightRowDock = defineComponent({
      directives: { floatingDock: vFloatingDock },
      template: `
        <nav class="tight-toc" v-floating-dock="{ itemSelector: '.toc-item', variant: 'pill' }">
          <button type="button" class="toc-item"><span class="dock-label">学习目标</span></button>
          <button type="button" class="toc-item"><span class="dock-label">为什么穷尽测试不可行且需要风险驱动</span></button>
          <button type="button" class="toc-item"><span class="dock-label">杀虫剂悖论与独立测试思维</span></button>
          <button type="button" class="toc-item"><span class="dock-label">实战反思</span></button>
          <button type="button" class="toc-item"><span class="dock-label">延伸阅读</span></button>
        </nav>
      `,
    })

    const wrapper = mount(TightRowDock, { attachTo: document.body })
    const navEl = wrapper.element as HTMLElement

    try {
      // 模拟紧致容器：总宽 677，5 个胶囊右缘停在 666（仅剩 11px 缓冲）
      Object.defineProperty(navEl, 'clientWidth', { value: 677, configurable: true })
      mockDockGeometry(navEl, [
        { left: 20, top: 12, width: 74, height: 34 },
        { left: 100, top: 12, width: 230, height: 34 },
        { left: 336, top: 12, width: 170, height: 34 },
        { left: 512, top: 12, width: 74, height: 34 },
        { left: 592, top: 12, width: 74, height: 34 },
      ])
      navEl.getBoundingClientRect = () =>
        ({ left: 0, top: 0, width: 677, height: 54, right: 677, bottom: 54, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect

      const items = wrapper.findAll('.toc-item').map((w) => w.element as HTMLElement)
      const lastEl = items[items.length - 1]!

      // 悬停到最右侧「延伸阅读」（center = 629）
      navEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 629, clientY: 28, bubbles: true }))
      raf.stepFrames(24)

      const scaleMatch = /scale\(([0-9.]+)\)/.exec(lastEl.style.transform)
      expect(scaleMatch).toBeTruthy()
      const appliedScale = Number.parseFloat(scaleMatch![1]!)
      expect(appliedScale).toBeGreaterThan(1.1)

      let pushBeforeLastRight = 0
      for (let i = 0; i < items.length - 1; i++) {
        pushBeforeLastRight += Number.parseFloat(items[i]!.style.marginLeft || '0')
        pushBeforeLastRight += Number.parseFloat(items[i]!.style.marginRight || '0')
      }
      pushBeforeLastRight += Number.parseFloat(lastEl.style.marginLeft || '0')

      const shiftMatch = /translate3d\((-?[0-9.]+)px/.exec(lastEl.style.transform)
      const shiftX = shiftMatch ? Number.parseFloat(shiftMatch[1]!) : 0
      const overhang = (appliedScale - 1) * 74 * 0.5
      const visualRight = 666 + pushBeforeLastRight + shiftX + overhang
      expect(visualRight).toBeLessThanOrEqual(675.1)
    } finally {
      wrapper.unmount()
    }
  })

  it('keeps overflowing rightmost edge pill free of scrollLeft auto-scroll flicker and clips margins when edge items extend past viewport', async () => {
    const raf = createManualRafDriver()

    const ScrollableRowDock = defineComponent({
      directives: { floatingDock: vFloatingDock },
      template: `
        <nav class="scroll-toc" v-floating-dock="{ itemSelector: '.toc-item', variant: 'pill' }">
          <button type="button" class="toc-item"><span class="dock-label">学习目标</span></button>
          <button type="button" class="toc-item"><span class="dock-label">实战反思</span></button>
          <button type="button" class="toc-item"><span class="dock-label">延伸阅读</span></button>
        </nav>
      `,
    })

    const wrapper = mount(ScrollableRowDock, { attachTo: document.body })
    const navEl = wrapper.element as HTMLElement

    try {
      let currentScrollLeft = 0
      Object.defineProperty(navEl, 'clientWidth', { value: 500, configurable: true })
      Object.defineProperty(navEl, 'scrollLeft', {
        get: () => currentScrollLeft,
        set: (v: number) => { currentScrollLeft = v },
        configurable: true,
      })

      mockDockGeometry(navEl, [
        { left: 16, top: 12, width: 74, height: 34 },
        { left: 400, top: 12, width: 74, height: 34 },
        { left: 480, top: 12, width: 74, height: 34 },
      ])
      navEl.getBoundingClientRect = () =>
        ({ left: 0, top: 0, width: 500, height: 54, right: 500, bottom: 54, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect

      const items = wrapper.findAll('.toc-item').map((w) => w.element as HTMLElement)
      // 悬停右侧被部分遮挡的边缘按钮「延伸阅读」（left=480..554 vs clientWidth=500）
      navEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 490, clientY: 28, bubbles: true }))
      raf.stepFrames(24)

      // 绝不改写 scrollLeft，也不增加横向布局外边距推走指针下的按钮
      expect(currentScrollLeft).toBe(0)
      expect(items[1]!.style.marginLeft).toBe('')
      expect(items[2]!.style.marginLeft).toBe('')
      expect(items[2]!.style.transform).toContain('scale(')
    } finally {
      wrapper.unmount()
    }
  })

  it('keeps container layout margins untouched while preserving hover scale, lift, neighbor push via translate3d, and counter-scaled labels when expandContainer is false', async () => {
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const raf = createManualRafDriver()

    const FixedWidthFilter = defineComponent({
      directives: { floatingDock: vFloatingDock },
      template: `
        <div class="fixed-pills" v-floating-dock="{ itemSelector: '.pill-btn', variant: 'pill', singleRowScroll: false, expandContainer: false, maxScale: 1.12, maxLiftPx: 3.5, maxMarginBonusPx: 3, maxTotalExpandPx: 14 }">
          <button type="button" class="pill-btn active"><span class="dock-label">待复习</span></button>
          <button type="button" class="pill-btn"><span class="dock-label">已掌握</span></button>
          <button type="button" class="pill-btn"><span class="dock-label">全部</span></button>
        </div>
      `,
    })

    const wrapper = mount(FixedWidthFilter, { attachTo: document.body })
    const containerEl = wrapper.element as HTMLElement

    try {
      mockDockGeometry(containerEl, [
        { left: 10, top: 4, width: 60, height: 28 },
        { left: 76, top: 4, width: 60, height: 28 },
        { left: 142, top: 4, width: 48, height: 28 },
      ])

      const btns = wrapper.findAll('.pill-btn').map((w) => w.element as HTMLElement)
      const labels = wrapper.findAll('.dock-label').map((w) => w.element as HTMLElement)

      // 悬停中间「已掌握」(center = 106)
      containerEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 106, clientY: 18, bubbles: true }))
      raf.stepFrames(18)

      const pose0 = parseTransform(btns[0]!.style.transform)
      const pose1 = parseTransform(btns[1]!.style.transform)
      const shift0 = Number.parseFloat(/translate3d\(([-\d.]+)px/.exec(btns[0]!.style.transform)?.[1] ?? '0')
      const shift2 = Number.parseFloat(/translate3d\(([-\d.]+)px/.exec(btns[2]!.style.transform)?.[1] ?? '0')

      // 绝不写入 marginLeft/marginRight 撑宽容器推动外侧工具栏
      for (const btn of btns) {
        expect(btn.style.marginLeft).toBe('')
        expect(btn.style.marginRight).toBe('')
      }

      // 原交互动效完整保留：放大、上浮、相邻合成层避让、文字反向缩放
      expect(pose1.scale).toBeGreaterThan(1.1)
      expect(pose1.liftY).toBeLessThan(-3)
      expect(pose0.scale).toBeGreaterThan(1.02)
      expect(shift0).toBeLessThan(0)
      expect(shift2).toBeGreaterThan(0)

      const labelScale = Number.parseFloat(/scale\(([\d.]+)\)/.exec(labels[1]!.style.transform)?.[1] ?? '1')
      expect(labelScale * pose1.scale).toBeCloseTo(1, 2)

      // 离场回弹收敛后清理全部内联样式
      containerEl.dispatchEvent(new MouseEvent('mouseleave', { bubbles: true }))
      for (let f = 0; f < 55; f++) {
        raf.stepFrames(1)
      }
      expect(containerEl.dataset.dockActive).toBe('false')
      expect(btns[1]!.style.transform).toBe('')
      expect(labels[1]!.style.transform).toBe('')
      expect(raf.pendingCount()).toBe(0)
    } finally {
      wrapper.unmount()
    }
  })

  it('supports multiRow + neighborMode="adjacent" with spring lift, counter-scaled labels, immediate-only parting, and zero cross-row spill', async () => {
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const raf = createManualRafDriver()

    const MultiRowSheet = defineComponent({
      directives: { floatingDock: vFloatingDock },
      template: `
        <div
          class="sheet-grid"
          v-floating-dock="{
            itemSelector: '.slot-btn',
            variant: 'pill',
            axis: 'x',
            multiRow: true,
            expandContainer: false,
            neighborMode: 'adjacent',
            itemOrigin: 'center center',
            singleRowScroll: false,
            maxScale: 1.18,
            maxLiftPx: 3.5,
            radiusPx: 24.5,
            maxMarginBonusPx: 1.1,
            maxTotalExpandPx: 8,
          }"
        >
          <button v-for="n in 8" :key="n" type="button" class="slot-btn"><span class="dock-label">0{{ n }}</span></button>
        </div>
      `,
    })

    const wrapper = mount(MultiRowSheet, { attachTo: document.body })
    const containerEl = wrapper.element as HTMLElement

    try {
      // 第一行 01..05 (top=0)，第二行 06..08 (top=39)，36x32, gap=7
      mockDockGeometry(containerEl, [
        { left: 0, top: 0, width: 36, height: 32 },
        { left: 43, top: 0, width: 36, height: 32 },
        { left: 86, top: 0, width: 36, height: 32 },
        { left: 129, top: 0, width: 36, height: 32 },
        { left: 172, top: 0, width: 36, height: 32 },
        { left: 0, top: 39, width: 36, height: 32 },
        { left: 43, top: 39, width: 36, height: 32 },
        { left: 86, top: 39, width: 36, height: 32 },
      ])

      const btns = wrapper.findAll('.slot-btn').map((w) => w.element as HTMLElement)
      const labels = wrapper.findAll('.dock-label').map((w) => w.element as HTMLElement)

      // 1) 悬停第一行中间项 03 (center = 104, 16)
      containerEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 104, clientY: 16, bubbles: true }))
      raf.stepFrames(18)

      const shiftOf = (el: HTMLElement) => Number.parseFloat(/translate3d\(([-\d.]+)px/.exec(el.style.transform)?.[1] ?? '0')
      const pose2 = parseTransform(btns[2]!.style.transform)
      expect(pose2.scale).toBeGreaterThan(1.15)
      expect(pose2.liftY).toBeLessThan(-3)
      // 仅 02 左移、04 右移；01 与 05（不相邻同行）以及第二行正下方 08 纹丝不动
      expect(shiftOf(btns[1]!)).toBeLessThan(-3)
      expect(shiftOf(btns[3]!)).toBeGreaterThan(3)
      expect(shiftOf(btns[0]!)).toBe(0)
      expect(shiftOf(btns[4]!)).toBe(0)
      expect(shiftOf(btns[7]!)).toBe(0)
      expect(parseTransform(btns[7]!.style.transform).scale).toBeCloseTo(1, 3)

      const labelScale2 = Number.parseFloat(/scale\(([\d.]+)\)/.exec(labels[2]!.style.transform)?.[1] ?? '1')
      expect(labelScale2 * pose2.scale).toBeCloseTo(1, 2)

      // 2) 悬停第一行末项 05 (center = 190, 16)：绝不误推第二行首项 06
      containerEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 190, clientY: 16, bubbles: true }))
      raf.stepFrames(22)
      expect(shiftOf(btns[3]!)).toBeLessThan(-3)
      expect(shiftOf(btns[5]!)).toBe(0)

      // 3) 离场弹性收敛清空全部内联样式
      containerEl.dispatchEvent(new MouseEvent('mouseleave', { bubbles: true }))
      for (let f = 0; f < 55; f++) raf.stepFrames(1)
      expect(containerEl.dataset.dockActive).toBe('false')
      expect(btns[4]!.style.transform).toBe('')
      expect(raf.pendingCount()).toBe(0)
    } finally {
      wrapper.unmount()
    }
  })
})
