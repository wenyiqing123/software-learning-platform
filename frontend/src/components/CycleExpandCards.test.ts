import { h, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import CycleExpandCards from './CycleExpandCards.vue'

interface DemoCard {
  id: number
  title: string
  body: string
}

function makeCards(count: number): DemoCard[] {
  return Array.from({ length: count }, (_, idx) => ({
    id: idx + 1,
    title: `知识点 ${idx + 1}`,
    body: `详细介绍 ${idx + 1}`,
  }))
}

function mountDeck(items: DemoCard[], props: Record<string, unknown> = {}) {
  return mount(CycleExpandCards as any, {
    attachTo: document.body,
    props: {
      items,
      ariaLabel: '测试卡片组',
      ...props,
    },
    slots: {
      header: ({ item }: { item: DemoCard }) => h('span', { class: 'test-card-title' }, item.title),
      body: ({ item }: { item: DemoCard }) => h('div', { class: 'test-card-body' }, item.body),
    },
  })
}

describe('CycleExpandCards', () => {
  let rafQueue: FrameRequestCallback[] = []
  let nowMs = 0

  function setupManualRaf() {
    const cancelSpy = vi.fn()
    rafQueue = []
    nowMs = 0
    vi.stubGlobal('performance', { ...performance, now: () => nowMs })
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      rafQueue.push(cb)
      return rafQueue.length
    })
    vi.stubGlobal('cancelAnimationFrame', cancelSpy)
    return cancelSpy
  }

  beforeEach(() => {
    setupManualRaf()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  function flushSpringFrames(maxSteps = 120) {
    for (let i = 0; i < maxSteps && rafQueue.length > 0; i++) {
      nowMs += 16
      const batch = rafQueue.splice(0, rafQueue.length)
      for (const cb of batch) cb(nowMs)
    }
  }

  it('handles edge item counts (0, 1, 2, 3, 4) gracefully without out-of-bounds or broken cards', async () => {
    const empty = mountDeck([])
    expect(empty.text()).toContain('暂无可展示卡片')
    expect(empty.findAll('.cycle-card')).toHaveLength(0)
    empty.unmount()

    const one = mountDeck(makeCards(1))
    expect(one.findAll('.cycle-card')).toHaveLength(1)
    expect(one.get('.cycle-card').attributes('data-slot')).toBe('0')
    expect(one.find('[data-testid="cycle-deck-next"]').exists()).toBe(false)
    one.unmount()

    for (const count of [2, 3, 4]) {
      const w = mountDeck(makeCards(count))
      expect(w.findAll('.cycle-card')).toHaveLength(count)
      expect(w.findAll('.cycle-card.is-active')).toHaveLength(1)
      expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('0')
      await w.get('[data-testid="cycle-deck-next"]').trigger('click')
      flushSpringFrames()
      await nextTick()
      expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('1')
      w.unmount()
    }
  })

  it('renders 5-slot cyclic window for 5+ cards, wraps around tail-to-head, and clears filter blur when settled', async () => {
    const w = mountDeck(makeCards(6))
    const cards = w.findAll('.cycle-card')
    expect(cards).toHaveLength(5)
    expect(cards.map((c) => c.attributes('data-slot'))).toEqual(['-2', '-1', '0', '1', '2'])
    expect(w.get('.cycle-card.is-active').text()).toContain('知识点 1')

    // 向后循环切换跨越 0 -> 5（首尾衔接）
    await w.get('[data-testid="cycle-deck-prev"]').trigger('click')
    expect(rafQueue.length).toBeGreaterThan(0)

    // 推进一帧观察速度耦合模糊是否开启，随后完全收敛验证滤镜清除
    nowMs += 16
    const firstBatch = rafQueue.splice(0, rafQueue.length)
    for (const cb of firstBatch) cb(nowMs)
    await nextTick()

    flushSpringFrames()
    await nextTick()

    const settledActive = w.get('.cycle-card.is-active')
    expect(settledActive.attributes('data-index')).toBe('5')
    expect(settledActive.text()).toContain('知识点 6')
    expect((settledActive.element as HTMLElement).style.filter).toBe('')
    w.unmount()
  })

  it('supports rapid consecutive retargeting, keyboard ArrowDown/ArrowUp, and cancels rAF on unmount', async () => {
    const cancelSpy = vi.fn()
    vi.stubGlobal('cancelAnimationFrame', cancelSpy)
    const w = mountDeck(makeCards(6))

    // 连续快点 3 次向下切卡
    const nextBtn = w.get('[data-testid="cycle-deck-next"]')
    await nextBtn.trigger('click')
    await nextBtn.trigger('click')
    await nextBtn.trigger('click')
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('3')

    // 键盘方向键后退一步
    await w.get('.cycle-deck-stage').trigger('keydown', { key: 'ArrowUp' })
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('2')

    // 未结束动画直接卸载必须清理 cancelAnimationFrame
    await nextBtn.trigger('click')
    w.unmount()
    expect(cancelSpy).toHaveBeenCalled()
  })

  it('renders sliding window indicator dots, progress bar, and seamless wrap for long lists (> 12 items)', async () => {
    const w = mountDeck(makeCards(18), { enableWheel: true })

    // 无论列表长度如何，DOM 始终只渲染 5 个虚拟槽位卡片
    expect(w.findAll('.cycle-card')).toHaveLength(5)
    expect(w.get('[data-testid="cycle-deck-counter"]').text()).toBe('1 / 18')
    expect(w.find('[data-testid="cycle-deck-progress"]').exists()).toBe(true)
    // 长列表开启滑动窗口圆点（最多 7 个，绝不平铺 18 个）
    expect(w.findAll('.cycle-deck-dots .cycle-deck-dot')).toHaveLength(7)

    // 从第 1 张向上无缝跨越到第 18 张（0 -> 17）
    await w.get('[data-testid="cycle-deck-prev"]').trigger('click')
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('17')
    expect(w.get('[data-testid="cycle-deck-counter"]').text()).toBe('18 / 18')

    // 再向下无缝绕回第 1 张（17 -> 0）
    await w.get('[data-testid="cycle-deck-next"]').trigger('click')
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('0')
    expect(w.get('[data-testid="cycle-deck-counter"]').text()).toBe('1 / 18')
    w.unmount()
  })

  it('supports scrubbed wheel progression, inertia snap after settling, and isolates page scroll', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(10_000)
    setupManualRaf()

    const w = mountDeck(makeCards(10), { enableWheel: true })
    const stageEl = w.get('.cycle-deck-stage').element

    // 1. 纵向细腻滚轮先推进半格（48px），应处于跟手过渡态而非直接跳停
    const wheelHalf = new WheelEvent('wheel', { deltaY: 48, cancelable: true })
    const halfPreventSpy = vi.spyOn(wheelHalf, 'preventDefault')
    stageEl.dispatchEvent(wheelHalf)
    await nextTick()
    expect(halfPreventSpy).toHaveBeenCalledTimes(1)
    expect(w.get('.cycle-deck-stage').classes()).toContain('is-scrubbing')

    // 2. 继续向下滚动并停止滚轮，等待 110ms 停滚广告触发阻尼弹簧吸附
    vi.setSystemTime(10_020)
    const wheelMore = new WheelEvent('wheel', { deltaY: 60, cancelable: true })
    stageEl.dispatchEvent(wheelMore)
    await nextTick()

    vi.advanceTimersByTime(120)
    flushSpringFrames()
    await nextTick()

    const activeCard = w.get('.cycle-card.is-active')
    expect(activeCard.attributes('data-index')).toBe('1')
    expect(w.get('.cycle-deck-stage').classes()).not.toContain('is-scrubbing')
    expect((activeCard.element as HTMLElement).style.filter).toBe('')

    // 3. 横向滚轮或按住 Ctrl 缩放不拦截页面原生手势
    const horizontalWheel = new WheelEvent('wheel', { deltaX: 120, deltaY: 12, cancelable: true })
    const horizPreventSpy = vi.spyOn(horizontalWheel, 'preventDefault')
    stageEl.dispatchEvent(horizontalWheel)
    expect(horizPreventSpy).not.toHaveBeenCalled()

    const zoomWheel = new WheelEvent('wheel', { deltaY: 120, ctrlKey: true, cancelable: true })
    const zoomPreventSpy = vi.spyOn(zoomWheel, 'preventDefault')
    stageEl.dispatchEvent(zoomWheel)
    expect(zoomPreventSpy).not.toHaveBeenCalled()
    w.unmount()

    // 4. enableWheel 关闭时不拦截页面纵向滚动
    const wLocked = mountDeck(makeCards(6), { enableWheel: false })
    const disabledWheel = new WheelEvent('wheel', { deltaY: 120, cancelable: true })
    const disabledPreventSpy = vi.spyOn(disabledWheel, 'preventDefault')
    wLocked.get('.cycle-deck-stage').element.dispatchEvent(disabledWheel)
    expect(disabledPreventSpy).not.toHaveBeenCalled()
    expect(wLocked.get('.cycle-card.is-active').attributes('data-index')).toBe('0')
    wLocked.unmount()
  })

  it('keeps continuous spring transition frames for discrete mouse wheel ticks (deltaY 100/120 & deltaMode=1)', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(15_000)
    setupManualRaf()

    const w = mountDeck(makeCards(6), { enableWheel: true, expandedHeight: 208, capsuleHeight: 56 })
    const stageEl = w.get('.cycle-deck-stage').element

    // 1. 触发单格离散鼠标滚轮（120px）：严禁零帧瞬跳到第 2 张，必须保持原位并开启 rAF 动画
    stageEl.dispatchEvent(new WheelEvent('wheel', { deltaY: 120, cancelable: true }))
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('0')
    expect(parseFloat((w.get('.cycle-card[data-index="0"]').element as HTMLElement).style.height)).toBe(208)
    expect(rafQueue.length).toBeGreaterThan(0)

    // 2. 推进 3 帧（~48ms），第 2 张卡片应处于平滑展开过渡中间尺寸（56px < h < 208px）
    for (let i = 0; i < 3; i++) {
      nowMs += 16
      const batch = rafQueue.splice(0, rafQueue.length)
      for (const cb of batch) cb(nowMs)
    }
    await nextTick()
    const midHeight = parseFloat((w.get('.cycle-card[data-index="1"]').element as HTMLElement).style.height)
    expect(midHeight).toBeGreaterThan(56)
    expect(midHeight).toBeLessThan(208)

    // 3. 停滚 120ms 并收敛：稳稳落位第 2 张且清除动态模糊
    vi.advanceTimersByTime(120)
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('1')
    expect((w.get('.cycle-card.is-active').element as HTMLElement).style.filter).toBe('')

    // 4. 连续快速两格 Windows 鼠标滚轮（100px + 100px），连贯推进两张（1 -> 3）
    stageEl.dispatchEvent(new WheelEvent('wheel', { deltaY: 100, cancelable: true }))
    await nextTick()
    vi.advanceTimersByTime(32)
    stageEl.dispatchEvent(new WheelEvent('wheel', { deltaY: 100, cancelable: true }))
    await nextTick()
    vi.advanceTimersByTime(120)
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('3')

    // 5. Firefox 行模式滚轮（deltaMode=1, deltaY=-3）顺滑回退一格（3 -> 2）
    stageEl.dispatchEvent(new WheelEvent('wheel', { deltaY: -3, deltaMode: 1, cancelable: true }))
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('3')
    vi.advanceTimersByTime(120)
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('2')
    w.unmount()
  })

  it('debounces rapid clicks on inactive capsules and cleans up pending snap timer on unmount', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(20_000)
    setupManualRaf()

    const onChange = vi.fn()
    const w = mountDeck(makeCards(6), { enableWheel: true, onChange })
    const capsule = w.get('.cycle-card[data-slot="1"]')
    // 在 140ms 防抖窗口内连点两次同一非激活胶囊，仅切换 1 次
    await capsule.trigger('click')
    await capsule.trigger('click')
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('1')
    expect(onChange).toHaveBeenCalledTimes(1)

    // 挂起停滚定时器后立即卸载，清理 rAF 与 timer 且无异常、不再触发延迟 emit
    const clearTimerSpy = vi.spyOn(globalThis, 'clearTimeout')
    w.get('.cycle-deck-stage').element.dispatchEvent(new WheelEvent('wheel', { deltaY: 80, cancelable: true }))
    w.unmount()
    expect(clearTimerSpy).toHaveBeenCalled()
    expect(() => vi.advanceTimersByTime(500)).not.toThrow()
    expect(onChange).toHaveBeenCalledTimes(1)
  })

  it('safely clamps active index when filtered or deleted items shrink', async () => {
    const w = mountDeck(makeCards(5))
    // 跳转到最后一张（index 4）
    await w.get('.cycle-deck-dots button:nth-child(5)').trigger('click')
    flushSpringFrames()
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('4')

    // 列表删除最后一项（5 -> 4）时，安全收敛到 index 3，不跳回首项也不越界
    await w.setProps({ items: makeCards(4) })
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('3')
    expect(w.emitted('update:modelValue')?.at(-1)).toEqual([3])

    // 筛选大幅缩减（4 -> 2）时安全收敛到 index 1
    await w.setProps({ items: makeCards(2) })
    await nextTick()
    expect(w.get('.cycle-card.is-active').attributes('data-index')).toBe('1')
    expect(w.emitted('update:modelValue')?.at(-1)).toEqual([1])
    w.unmount()
  })
})
