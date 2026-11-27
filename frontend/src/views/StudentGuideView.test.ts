import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import StudentGuideView from './StudentGuideView.vue'

async function mountGuide() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/guide', component: StudentGuideView },
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/notes', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/mastery-map', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/adaptive-practice', component: { template: '<div />' } },
      { path: '/wrong-book', component: { template: '<div />' } },
      { path: '/flashcards', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
      { path: '/study-plan', component: { template: '<div />' } },
      { path: '/micro-lessons', component: { template: '<div />' } },
      { path: '/recommendations', component: { template: '<div />' } },
      { path: '/experiment-tasks', component: { template: '<div />' } },
      { path: '/evaluation', component: { template: '<div />' } },
      { path: '/learning-report', component: { template: '<div />' } },
    ],
  })
  await router.push('/guide')
  await router.isReady()
  return mount(StudentGuideView, { global: { plugins: [router] } })
}

describe('StudentGuideView', () => {
  it('renders single H1, 7 core guide sections, interactive TOC, and compliant terminology', async () => {
    const wrapper = await mountGuide()

    expect(wrapper.findAll('h1')).toHaveLength(1)
    expect(wrapper.get('h1').text()).toContain('使用指南')
    expect(wrapper.findAll('section.guide-section')).toHaveLength(7)

    await wrapper.get('[data-testid="guide-toc-tutor"]').trigger('click')
    expect(wrapper.get('[data-testid="guide-toc-tutor"]').classes()).toContain('active')

    const text = wrapper.text()
    expect(text).toContain('自动为你提交人工答疑工单')
    expect(text).toContain('14 天记忆半衰期')
    expect(text).toContain('Paas 9 级')
    expect(text).not.toContain('机器学习知识追踪')
    expect(text).not.toContain('采集生理信号')
    expect(text).not.toContain('RANKED')
    wrapper.unmount()
  })
})
