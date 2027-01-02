import { describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import HandoutFlipDemoView from './HandoutFlipDemoView.vue'

async function mountDemo() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/demo/handout-flip', component: HandoutFlipDemoView },
      { path: '/learning-report', component: { template: '<div />' } },
    ],
  })
  await router.push('/demo/handout-flip')
  await router.isReady()
  return mount(HandoutFlipDemoView, { global: { plugins: [router] } })
}

describe('HandoutFlipDemoView', () => {
  it('flips wrong-book cards, advances on known mark, resets flip state on card switch, and supports Markdown note deck', async () => {
    const wrapper = await mountDemo()
    await flushPromises()

    expect(wrapper.get('[data-testid="demo-counter"]').text()).toBe('1 / 5')
    expect(wrapper.get('[data-testid="demo-flip-card"]').attributes('aria-pressed')).toBe('false')

    await wrapper.get('[data-testid="demo-flip-card"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="demo-flip-card"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-testid="demo-flip-back"]').text()).toContain('核心根因')

    // 标记已记住后自动切换至第 2 张并重置回正面防答案泄露
    await wrapper.get('[data-testid="demo-mark-known"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="demo-known-count"]').text()).toContain('1 / 5')
    expect(wrapper.get('[data-testid="demo-counter"]').text()).toBe('2 / 5')
    expect(wrapper.get('[data-testid="demo-flip-card"]').attributes('aria-pressed')).toBe('false')

    // 点击圆点直跳第 4 张
    await wrapper.get('[data-testid="demo-dot-3"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="demo-counter"]').text()).toBe('4 / 5')

    // 切换至 Markdown 笔记卡堆，翻面后确认 Markdown 正确渲染
    await wrapper.get('[data-testid="demo-mode-notes"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="demo-counter"]').text()).toBe('1 / 4')
    await wrapper.get('[data-testid="demo-toggle-flip-btn"]').trigger('click')
    await flushPromises()
    const back = wrapper.get('[data-testid="demo-flip-back"]')
    const mdWrap = back.get('.demo-md-wrap')
    expect(mdWrap.find('strong').text()).toBe('题干摘要')
    expect(mdWrap.find('code').text()).toBe('Shift-Left')
    expect(mdWrap.text()).not.toContain('**')

    wrapper.unmount()
  })
})
