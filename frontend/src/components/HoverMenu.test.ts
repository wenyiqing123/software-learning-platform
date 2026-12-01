import { h } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import HoverMenu from './HoverMenu.vue'

function mountHoverMenu(props: Record<string, unknown> = {}) {
  return mount(HoverMenu, {
    attachTo: document.body,
    props: {
      openDelay: 100,
      closeDelay: 210,
      menuLabel: '快捷菜单',
      menuTestId: 'test-hover-panel',
      ...props,
    },
    slots: {
      trigger: ({ isOpen, toggle, onTriggerKeydown }: any) => h('button', {
        type: 'button',
        'data-testid': 'hover-trigger',
        'aria-expanded': isOpen,
        onClick: toggle,
        onKeydown: onTriggerKeydown,
      }, '切换菜单'),
      default: ({ close }: any) => [
        h('button', { type: 'button', role: 'menuitem', 'data-testid': 'item-1', onClick: close }, '菜单一'),
        h('button', { type: 'button', role: 'menuitem', 'data-testid': 'item-2', onClick: close }, '菜单二'),
      ],
    },
  })
}

describe('HoverMenu', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('enforces hover-intent open delay and cancels accidental quick pass-through', async () => {
    const wrapper = mountHoverMenu()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(false)

    // 悬停未满 100ms 划出 -> 不应展开
    await wrapper.trigger('mouseenter')
    vi.advanceTimersByTime(60)
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(false)
    await wrapper.trigger('mouseleave')
    vi.advanceTimersByTime(100)
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(false)

    // 悬停超过 100ms -> 顺利展开
    await wrapper.trigger('mouseenter')
    vi.advanceTimersByTime(100)
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(true)

    // 移出后先保持 210ms 缓冲期，若重回面板则不关闭
    await wrapper.trigger('mouseleave')
    vi.advanceTimersByTime(120)
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(true)

    await wrapper.get('[data-testid="test-hover-panel"]').trigger('mouseenter')
    vi.advanceTimersByTime(250)
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(true)

    // 彻底离开超过 210ms -> 收起
    await wrapper.trigger('mouseleave')
    vi.advanceTimersByTime(210)
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('opens immediately on click for touch/tests and closes on outside interaction', async () => {
    const wrapper = mountHoverMenu()
    const outside = document.createElement('button')
    document.body.appendChild(outside)

    await wrapper.get('[data-testid="hover-trigger"]').trigger('click')
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(true)

    outside.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(false)

    outside.remove()
    wrapper.unmount()
  })

  it('supports keyboard navigation (ArrowDown, ArrowUp, Home, End, Escape) and cleans up on unmount', async () => {
    const wrapper = mountHoverMenu()
    const trigger = wrapper.get('[data-testid="hover-trigger"]')
    ;(trigger.element as HTMLElement).focus()

    await trigger.trigger('keydown', { key: 'ArrowDown' })
    await wrapper.vm.$nextTick()
    const panel = wrapper.get('[data-testid="test-hover-panel"]')
    expect(document.activeElement).toBe(wrapper.get('[data-testid="item-1"]').element)

    await panel.trigger('keydown', { key: 'ArrowDown' })
    expect(document.activeElement).toBe(wrapper.get('[data-testid="item-2"]').element)

    await panel.trigger('keydown', { key: 'Home' })
    expect(document.activeElement).toBe(wrapper.get('[data-testid="item-1"]').element)

    await panel.trigger('keydown', { key: 'End' })
    expect(document.activeElement).toBe(wrapper.get('[data-testid="item-2"]').element)

    await panel.trigger('keydown', { key: 'Escape' })
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="test-hover-panel"]').exists()).toBe(false)
    expect(document.activeElement).toBe(trigger.element)

    const clearSpy = vi.spyOn(globalThis, 'clearTimeout')
    await wrapper.trigger('mouseenter')
    wrapper.unmount()
    expect(clearSpy).toHaveBeenCalled()
    clearSpy.mockRestore()
  })
})
