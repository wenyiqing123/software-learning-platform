import { afterEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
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
  return mount(StudentGuideView, { attachTo: document.body, global: { plugins: [router] } })
}

function setDocumentScrollMetrics(opts: { innerHeight: number; scrollHeight: number; scrollY: number }) {
  Object.defineProperty(window, 'innerHeight', { value: opts.innerHeight, configurable: true })
  Object.defineProperty(window, 'scrollY', { value: opts.scrollY, configurable: true })
  Object.defineProperty(document.documentElement, 'scrollHeight', { value: opts.scrollHeight, configurable: true })
  Object.defineProperty(document.documentElement, 'clientHeight', { value: opts.innerHeight, configurable: true })
}

function mockSectionTops(tops: Record<string, number>) {
  for (const [id, top] of Object.entries(tops)) {
    const el = document.getElementById(`guide-section-${id}`)
    if (!el) continue
    el.getBoundingClientRect = () => ({
      top,
      bottom: top + 300,
      left: 0,
      right: 600,
      width: 600,
      height: 300,
      x: 0,
      y: top,
      toJSON: () => ({}),
    })
  }
}

describe('StudentGuideView', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    setDocumentScrollMetrics({ innerHeight: 768, scrollHeight: 768, scrollY: 0 })
  })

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

  it('updates active TOC item and aria-current while scrolling down, at bottom, and back up', async () => {
    vi.spyOn(window, 'requestAnimationFrame').mockImplementation((cb: FrameRequestCallback) => {
      cb(0)
      return 1
    })

    const wrapper = await mountGuide()
    setDocumentScrollMetrics({ innerHeight: 900, scrollHeight: 2800, scrollY: 0 })
    mockSectionTops({
      overview: 240,
      courses: 620,
      knowledge: 980,
      tutor: 1360,
      practice: 1780,
      experiments: 2120,
      shortcuts: 2460,
    })

    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(wrapper.get('[data-testid="guide-toc-overview"]').classes()).toContain('active')
    expect(wrapper.get('[data-testid="guide-toc-overview"]').attributes('aria-current')).toBe('location')

    // 滚动到第 4 节进入顶部阈值区
    setDocumentScrollMetrics({ innerHeight: 900, scrollHeight: 2800, scrollY: 900 })
    mockSectionTops({
      overview: -660,
      courses: -280,
      knowledge: 60,
      tutor: 130,
      practice: 520,
      experiments: 860,
      shortcuts: 1200,
    })
    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(wrapper.get('[data-testid="guide-toc-tutor"]').classes()).toContain('active')
    expect(wrapper.get('[data-testid="guide-toc-tutor"]').attributes('aria-current')).toBe('location')
    expect(wrapper.get('[data-testid="guide-toc-overview"]').attributes('aria-current')).toBeUndefined()
    expect(wrapper.get('.guide-mobile-select-label').text()).toContain('4. AI 助教与教师实时答疑')

    // 滚动至页面底部时即使第 7 节顶部尚未越过 160px 也激活末尾章节
    setDocumentScrollMetrics({ innerHeight: 900, scrollHeight: 2800, scrollY: 1900 })
    mockSectionTops({
      overview: -1660,
      courses: -1280,
      knowledge: -940,
      tutor: -560,
      practice: -140,
      experiments: 110,
      shortcuts: 440,
    })
    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(wrapper.get('[data-testid="guide-toc-shortcuts"]').classes()).toContain('active')

    // 点击第 6 节并触发 scrollend 时，维持目标激活而不被触底逻辑抢回第 7 节；用户 wheel 后恢复滚动跟随
    await wrapper.get('[data-testid="guide-toc-experiments"]').trigger('click')
    await nextTick()
    expect(wrapper.get('[data-testid="guide-toc-experiments"]').classes()).toContain('active')
    window.dispatchEvent(new Event('scrollend'))
    await nextTick()
    expect(wrapper.get('[data-testid="guide-toc-experiments"]').classes()).toContain('active')

    window.dispatchEvent(new Event('wheel'))
    setDocumentScrollMetrics({ innerHeight: 900, scrollHeight: 2800, scrollY: 320 })
    mockSectionTops({
      overview: -80,
      courses: 145,
      knowledge: 520,
      tutor: 900,
      practice: 1300,
      experiments: 1640,
      shortcuts: 1980,
    })
    window.dispatchEvent(new Event('scroll'))
    await nextTick()
    expect(wrapper.get('[data-testid="guide-toc-courses"]').classes()).toContain('active')

    wrapper.unmount()
  })

  it('flips section 1 step guide cards front/back while keeping back RouterLinks clickable without misfire', async () => {
    const wrapper = await mountGuide()
    const card1 = wrapper.get('[data-testid="guide-step-card-01"]')
    const card1Back = wrapper.get('[data-testid="guide-step-back-01"]')

    expect(card1.attributes('aria-pressed')).toBe('false')
    expect(card1Back.attributes('aria-hidden')).toBe('true')

    await card1.trigger('click')
    expect(card1.attributes('aria-pressed')).toBe('true')
    expect(card1Back.attributes('aria-hidden')).toBe('false')

    // 点击背面入口链接不触发翻回正面
    const dashboardLink = card1Back.get('a[href="/dashboard"]')
    await dashboardLink.trigger('click')
    expect(card1.attributes('aria-pressed')).toBe('true')

    // 点击「翻回」按钮恢复正面
    await wrapper.get('[data-testid="guide-step-back-btn-01"]').trigger('click')
    expect(card1.attributes('aria-pressed')).toBe('false')

    wrapper.unmount()
  })
})
