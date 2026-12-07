import { defineComponent, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import FlipCard3D from './FlipCard3D.vue'

describe('FlipCard3D', () => {
  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('flips front and back on stage click with proper ARIA and inert states', async () => {
    const wrapper = mount(FlipCard3D, {
      props: {
        surfaceTestId: 'card-stage',
        frontTestId: 'card-front',
        backTestId: 'card-back',
      },
      slots: {
        front: '<div class="front-content">概念标题</div>',
        back: '<div class="back-content">概念解析</div>',
      },
    })

    const stage = wrapper.get('[data-testid="card-stage"]')
    const inner = wrapper.get('.flip-card-inner')
    const front = wrapper.get('[data-testid="card-front"]')
    const back = wrapper.get('[data-testid="card-back"]')

    expect(stage.attributes('aria-pressed')).toBe('false')
    expect(front.attributes('aria-hidden')).toBe('false')
    expect(front.attributes('inert')).toBeUndefined()
    expect(back.attributes('aria-hidden')).toBe('true')
    expect(back.attributes('inert')).toBeDefined()
    expect(back.classes()).toContain('is-hidden-face')

    await stage.trigger('click')
    expect(stage.attributes('aria-pressed')).toBe('true')
    expect(inner.classes()).toContain('is-flipped')
    expect(inner.classes()).toContain('is-animating')
    expect(front.attributes('aria-hidden')).toBe('true')
    expect(front.attributes('inert')).toBeDefined()
    expect(front.classes()).toContain('is-hidden-face')
    expect(back.attributes('aria-hidden')).toBe('false')
    expect(back.attributes('inert')).toBeUndefined()
    expect(wrapper.emitted('flip')).toEqual([[true]])

    // 动画结束后清理 will-change 标记类
    await inner.trigger('transitionend', { propertyName: 'transform' })
    expect(inner.classes()).not.toContain('is-animating')

    // 再次点击翻回正面
    await stage.trigger('click')
    expect(stage.attributes('aria-pressed')).toBe('false')
    expect(back.attributes('aria-hidden')).toBe('true')
    expect(wrapper.emitted('flip')).toEqual([[true], [false]])

    wrapper.unmount()
  })

  it('ignores clicks inside interactive elements and [data-no-flip] while allowing slot toggle()', async () => {
    const onButtonClick = vi.fn()
    const wrapper = mount(FlipCard3D, {
      props: {
        surfaceTestId: 'card-stage',
      },
      slots: {
        front: `
          <div>
            <button type="button" class="inner-btn">内部按钮</button>
            <a href="#ref" class="inner-link">参考链接</a>
            <div data-no-flip class="no-flip-zone">禁止触发翻面区</div>
          </div>
        `,
        back: `
          <template #default="{ toggle }">
            <input type="text" class="back-input" />
            <button type="button" class="manual-toggle-btn" @click="toggle">手动翻回</button>
          </template>
        `,
      },
    })

    const stage = wrapper.get('[data-testid="card-stage"]')
    wrapper.get('.inner-btn').element.addEventListener('click', onButtonClick)

    await wrapper.get('.inner-btn').trigger('click')
    await wrapper.get('.inner-link').trigger('click')
    await wrapper.get('.no-flip-zone').trigger('click')
    expect(onButtonClick).toHaveBeenCalledTimes(1)
    expect(stage.attributes('aria-pressed')).toBe('false')

    // 点击卡片空白区正常翻面
    await stage.trigger('click')
    expect(stage.attributes('aria-pressed')).toBe('true')

    // 点击背面输入框不触发翻回
    await wrapper.get('.back-input').trigger('click')
    expect(stage.attributes('aria-pressed')).toBe('true')

    // 通过插槽暴露的 toggle 方法正常翻回正面
    await wrapper.get('.manual-toggle-btn').trigger('click')
    expect(stage.attributes('aria-pressed')).toBe('false')

    wrapper.unmount()
  })

  it('does not flip when disabled is true', async () => {
    const wrapper = mount(FlipCard3D, {
      props: {
        disabled: true,
        surfaceTestId: 'card-stage',
      },
      slots: {
        front: '<div>正面</div>',
        back: '<div>背面</div>',
      },
    })

    const stage = wrapper.get('[data-testid="card-stage"]')
    expect(stage.attributes('tabindex')).toBe('-1')
    expect(stage.attributes('aria-disabled')).toBe('true')

    await stage.trigger('click')
    await stage.trigger('keydown', { key: 'Enter' })
    await stage.trigger('keydown', { key: ' ', code: 'Space' })
    expect(stage.attributes('aria-pressed')).toBe('false')

    wrapper.unmount()
  })

  it('resets immediately without transition on instantResetKey change (controlled v-model:flipped)', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      return setTimeout(() => cb(performance.now()), 16) as unknown as number
    })
    vi.stubGlobal('cancelAnimationFrame', (id: number) => {
      clearTimeout(id)
    })

    const Host = defineComponent({
      components: { FlipCard3D },
      setup() {
        const flipped = ref(false)
        const cardKey = ref('card-1')
        return { flipped, cardKey }
      },
      template: `
        <FlipCard3D
          v-model:flipped="flipped"
          :instant-reset-key="cardKey"
          surface-test-id="card-stage"
          front-test-id="card-front"
          back-test-id="card-back"
        >
          <template #front><div>正面 {{ cardKey }}</div></template>
          <template #back><div>背面 {{ cardKey }}</div></template>
        </FlipCard3D>
      `,
    })

    const wrapper = mount(Host)
    const stage = wrapper.get('[data-testid="card-stage"]')
    const inner = wrapper.get('.flip-card-inner')

    await stage.trigger('click')
    expect(wrapper.vm.flipped).toBe(true)
    expect(stage.attributes('aria-pressed')).toBe('true')

    // 切换卡片 key 瞬间启用 is-instant 且同步回到正面
    wrapper.vm.cardKey = 'card-2'
    await nextTick()

    expect(wrapper.vm.flipped).toBe(false)
    expect(stage.attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('[data-testid="card-back"]').attributes('aria-hidden')).toBe('true')
    expect(inner.classes()).toContain('is-instant')
    expect(inner.classes()).not.toContain('is-animating')

    // 双帧 rAF 后清除 is-instant，恢复后续翻面动画
    vi.advanceTimersByTime(48)
    await nextTick()
    expect(inner.classes()).not.toContain('is-instant')

    await stage.trigger('click')
    expect(wrapper.vm.flipped).toBe(true)
    expect(inner.classes()).toContain('is-animating')

    wrapper.unmount()
  })

  it('supports Enter and Space keyboard flipping without bubbling to outer listeners', async () => {
    const outerKeySpy = vi.fn()
    const wrapper = mount({
      components: { FlipCard3D },
      setup() {
        return { outerKeySpy }
      },
      template: `
        <div @keydown="outerKeySpy">
          <FlipCard3D surface-test-id="card-stage">
            <template #front><button type="button" class="front-btn">按钮</button></template>
            <template #back><div>背面</div></template>
          </FlipCard3D>
        </div>
      `,
    })

    const stage = wrapper.get('[data-testid="card-stage"]')

    await stage.trigger('keydown', { key: 'Enter' })
    expect(stage.attributes('aria-pressed')).toBe('true')
    expect(outerKeySpy).not.toHaveBeenCalled()

    await stage.trigger('keydown', { key: ' ', code: 'Space' })
    expect(stage.attributes('aria-pressed')).toBe('false')
    expect(outerKeySpy).not.toHaveBeenCalled()

    // 焦点位于内部按钮上按 Enter/Space 不应由卡片容器误翻
    await wrapper.get('.front-btn').trigger('keydown', { key: 'Enter' })
    expect(stage.attributes('aria-pressed')).toBe('false')

    wrapper.unmount()
  })

  it('skips 3D animating class when prefers-reduced-motion is reduce', async () => {
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: query.includes('prefers-reduced-motion'),
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))

    const wrapper = mount(FlipCard3D, {
      props: {
        surfaceTestId: 'card-stage',
        backTestId: 'card-back',
      },
      slots: {
        front: '<div>正面</div>',
        back: '<div>背面</div>',
      },
    })

    const stage = wrapper.get('[data-testid="card-stage"]')
    const inner = wrapper.get('.flip-card-inner')

    await stage.trigger('click')
    expect(stage.attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-testid="card-back"]').attributes('aria-hidden')).toBe('false')
    expect(inner.classes()).not.toContain('is-animating')

    wrapper.unmount()
  })
})
