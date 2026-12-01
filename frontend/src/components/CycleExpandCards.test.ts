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

  beforeEach(() => {
    rafQueue = []
    nowMs = 0
    vi.stubGlobal('performance', { ...performance, now: () => nowMs })
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      rafQueue.push(cb)
      return rafQueue.length
    })
    vi.stubGlobal('cancelAnimationFrame', vi.fn())
  })

  afterEach(() => {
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
})
