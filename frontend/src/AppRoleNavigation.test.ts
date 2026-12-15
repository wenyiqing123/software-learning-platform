import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import App from './App.vue'

const session = vi.hoisted(() => ({
  user: { value: { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN' } },
  loading: { value: false },
  error: { value: '' },
  refresh: vi.fn(),
}))
const metricsState = vi.hoisted(() => ({
  overview: null as any,
  dueReviewCount: null as any,
  dueFlashcardCount: null as any,
}))
vi.mock('./state/session', () => ({ useSession: () => session, resetSession: vi.fn() }))
vi.mock('./composables/useLearningMetrics', async () => {
  const { ref } = await import('vue')
  metricsState.overview = ref(null)
  metricsState.dueReviewCount = ref(0)
  metricsState.dueFlashcardCount = ref(0)
  return {
    useLearningMetrics: () => ({
      overview: metricsState.overview,
      dueReviewCount: metricsState.dueReviewCount,
      dueFlashcardCount: metricsState.dueFlashcardCount,
      loading: ref(false),
      error: ref(''),
      reload: vi.fn(),
    }),
    resetLearningMetrics: vi.fn(),
  }
})
vi.mock('./composables/useSystemStatus', () => ({
  useSystemStatus: () => ({ status: { value: null }, loading: { value: false }, error: { value: '' }, reload: vi.fn() }),
}))
vi.mock('./api/client', () => ({ learningApi: { logout: vi.fn() } }))

describe('App role navigation', () => {
  beforeEach(() => {
    metricsState.overview.value = null
    metricsState.dueReviewCount.value = 0
    metricsState.dueFlashcardCount.value = 0
  })
  it('renders two-level administrator navigation with active submenus, breadcrumb sync and collapsed flyout', async () => {
    session.user.value = { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN' }
    const routes = [
      { path: '/teaching-dashboard', component: { template: '<div />' } },
      { path: '/admin/users', component: { template: '<div />' } },
      { path: '/admin/content', component: { template: '<div />' } },
      { path: '/admin/experiments', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      expect(wrapper.text()).toContain('管理工作台')
      expect(wrapper.text()).toContain('教学与用户')
      expect(wrapper.text()).toContain('教学总览')
      expect(wrapper.text()).toContain('用户管理')
      expect(wrapper.text()).toContain('内容与题库中心')
      expect(wrapper.text()).toContain('实验与评价中心')
      expect(wrapper.text()).not.toContain('学习闭环')
      expect(wrapper.text()).not.toContain('概览与课程')
      expect(wrapper.find('.student-sections-strip').exists()).toBe(false)

      const navItems = wrapper.findAll('.primary-nav .nav-item')
      expect(navItems).toHaveLength(3)
      expect(navItems[0].classes()).toContain('active')

      const activeSubItems = wrapper.findAll('.primary-nav .nav-subitem')
      expect(activeSubItems.map(item => item.text())).toEqual(['教学总览', '用户管理'])
      expect(activeSubItems[0].classes()).toContain('active')

      await navItems[1].trigger('click')
      await flushPromises()
      expect(router.currentRoute.value.path).toBe('/admin/content')
      const contentGroupWrap = wrapper.findAll('.primary-nav .nav-group-wrap')[1]
      const contentSubItems = contentGroupWrap.findAll('.nav-subitem')
      expect(contentSubItems.map(item => item.text())).toEqual(['课程与知识点', '题库与版本', '错因诊断', '微课管理', '覆盖体检', '学生答疑', 'PPT 智能建课'])

      await router.push({ path: '/admin/content', query: { tab: 'diagnosis' } })
      await flushPromises()
      const updatedSubItems = wrapper.findAll('.primary-nav .nav-group-wrap')[1].findAll('.nav-subitem')
      const diagnosisSub = updatedSubItems.find(item => item.text() === '错因诊断')
      expect(diagnosisSub?.classes()).toContain('active')
      expect(wrapper.get('.breadcrumb').text()).toContain('内容与题库中心')
      expect(wrapper.get('.breadcrumb').text()).toContain('错因诊断')

      await wrapper.get('[data-testid="breadcrumb-page-switcher"]').trigger('click')
      await flushPromises()
      const switcherMenu = wrapper.get('[data-testid="breadcrumb-menu"]')
      expect(switcherMenu.text()).toContain('题库与版本')
      expect(switcherMenu.text()).toContain('微课管理')

      // 再次点击当前已展开的一级菜单可折叠其二级子菜单
      await wrapper.findAll('.primary-nav .nav-item')[1].trigger('click')
      await flushPromises()
      expect(wrapper.findAll('.primary-nav .nav-group-wrap')[1].find('.nav-sublist').exists()).toBe(false)

      // 收起左侧主导航栏后悬停可显示管理端二级悬浮菜单
      await wrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('.app-shell.is-sidebar-collapsed').exists()).toBe(true)

      await wrapper.findAll('.primary-nav .nav-item')[2].trigger('mouseenter')
      await flushPromises()
      const flyout = document.body.querySelector('[data-testid="sidebar-flyout-menu"]')
      expect(flyout).not.toBeNull()
      expect(flyout?.textContent).toContain('实验与评价中心')
      expect(flyout?.textContent).toContain('问答对照实验')
      expect(flyout?.textContent).toContain('任务与分组')
      expect(flyout?.textContent).toContain('评价统计')
      expect(flyout?.textContent).toContain('智能体观测台')
      expect(wrapper.find('[data-testid="topbar-student-guide"]').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('highlights only the matching query submenu item for shared admin center paths', async () => {
    session.user.value = { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN' }
    const routes = [
      { path: '/teaching-dashboard', component: { template: '<div />' } },
      { path: '/admin/content', component: { template: '<div />' } },
      { path: '/admin/experiments', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/admin/content?tab=ppt-pipeline')
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [router] } })
    await flushPromises()

    try {
      const contentGroup = wrapper.findAll('.primary-nav .nav-group-wrap')[1]
      const activeContentItems = contentGroup.findAll('.nav-subitem.active')
      const ariaCurrentContentItems = contentGroup.findAll('.nav-subitem[aria-current="page"]')
      expect(activeContentItems).toHaveLength(1)
      expect(activeContentItems[0].text()).toContain('PPT 智能建课')
      expect(ariaCurrentContentItems).toHaveLength(1)
      expect(ariaCurrentContentItems[0].text()).toContain('PPT 智能建课')

      const firstContentItem = contentGroup.findAll('.nav-subitem')[0]
      expect(firstContentItem.classes()).not.toContain('active')
      expect(firstContentItem.attributes('aria-current')).toBeUndefined()

      await router.push('/admin/experiments?tab=agent-observability')
      await flushPromises()

      const expGroup = wrapper.findAll('.primary-nav .nav-group-wrap')[2]
      const activeExpItems = expGroup.findAll('.nav-subitem.active')
      const ariaCurrentExpItems = expGroup.findAll('.nav-subitem[aria-current="page"]')
      expect(activeExpItems).toHaveLength(1)
      expect(activeExpItems[0].text()).toContain('智能体观测台')
      expect(ariaCurrentExpItems).toHaveLength(1)
      expect(ariaCurrentExpItems[0].text()).toContain('智能体观测台')
      expect(expGroup.findAll('.nav-subitem')[0].classes()).not.toContain('active')
      expect(expGroup.findAll('.nav-subitem')[0].attributes('aria-current')).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('renders admin unresolved QA badge across sidebar, flyout and breadcrumb and resets on student switch', async () => {
    const { learningApi } = await import('./api/client')
    const { resetAdminUnresolvedCount, setAdminUnresolvedCount } = await import('./composables/useAdminUnresolvedCount')
    const apiRecord = learningApi as unknown as Record<string, unknown>
    const prevFn = apiRecord.adminUnresolvedQuestions
    apiRecord.adminUnresolvedQuestions = vi.fn().mockResolvedValue({ pendingCount: 3, items: [] })
    localStorage.setItem('slp-access-token', 'admin-token-nav-badge')
    session.user.value = { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN' }

    const routes = [
      { path: '/teaching-dashboard', component: { template: '<div />' } },
      { path: '/admin/content', component: { template: '<div />' } },
      { path: '/dashboard', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/admin/content?tab=ppt-pipeline')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      expect(wrapper.get('[data-testid="nav-group-count-admin-content"]').text()).toBe('3')
      expect(wrapper.get('[data-testid="nav-sub-count-admin-content-unresolved"]').text()).toBe('3')

      await wrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
      await flushPromises()
      await wrapper.findAll('.primary-nav .nav-item')[1].trigger('mouseenter')
      await flushPromises()
      const flyoutBadge = document.body.querySelector('[data-testid="nav-flyout-count-admin-content-unresolved"]')
      expect(flyoutBadge?.textContent?.trim()).toBe('3')

      setAdminUnresolvedCount(1)
      await flushPromises()
      expect(wrapper.get('[data-testid="nav-group-count-admin-content"]').text()).toBe('1')

      resetAdminUnresolvedCount()
      await flushPromises()
      expect(wrapper.find('[data-testid="nav-group-count-admin-content"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="nav-sub-count-admin-content-unresolved"]').exists()).toBe(false)

      // 重新以学生角色挂载，即使此前曾写入过计数也不应渲染管理端角标
      setAdminUnresolvedCount(2)
      wrapper.unmount()
      session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
      await router.push('/dashboard')
      await router.isReady()
      const studentWrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
      await flushPromises()
      try {
        expect(studentWrapper.find('[data-testid="nav-group-count-admin-content"]').exists()).toBe(false)
        expect(studentWrapper.find('[data-testid="nav-sub-count-admin-content-unresolved"]').exists()).toBe(false)
      } finally {
        studentWrapper.unmount()
      }
    } finally {
      if (prevFn === undefined) delete apiRecord.adminUnresolvedQuestions
      else apiRecord.adminUnresolvedQuestions = prevFn
      resetAdminUnresolvedCount()
      localStorage.removeItem('slp-access-token')
      wrapper.unmount()
    }
  })

  it('renders exactly five primary navigation items for student and does not render admin items', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/study-plan', component: { template: '<div />' } },
      { path: '/experiment-tasks', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [router] } })
    await flushPromises()

    const navItems = wrapper.findAll('.primary-nav .nav-item')
    expect(navItems).toHaveLength(5)
    expect(wrapper.text()).toContain('概览与课程')
    expect(wrapper.text()).toContain('图谱与助教')
    expect(wrapper.text()).toContain('练习与复习')
    expect(wrapper.text()).toContain('计划与推荐')
    expect(wrapper.text()).toContain('实验与评估')
    expect(wrapper.text()).not.toContain('管理工作台')
    expect(wrapper.text()).not.toContain('教学总览')
    expect(wrapper.find('.student-sections-strip').exists()).toBe(false)
    expect(wrapper.findAll('.nav-sublist').length).toBeGreaterThan(0)
    expect(wrapper.findAll('.nav-subitem').length).toBeGreaterThan(0)
    wrapper.unmount()
  })

  it('auto-collapses main sidebar on /tutor, hides help box, supports manual toggle and hover flyout submenus', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/study-plan', component: { template: '<div />' } },
      { path: '/experiment-tasks', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/tutor')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      expect(wrapper.find('.app-shell.is-sidebar-collapsed').exists()).toBe(true)
      expect(wrapper.find('.help-box').exists()).toBe(false)
      expect(wrapper.find('.student-sections-strip').exists()).toBe(false)

      const firstNavItem = wrapper.find('.primary-nav .nav-item')
      await firstNavItem.trigger('mouseenter')
      await flushPromises()

      const flyout = document.body.querySelector('[data-testid="sidebar-flyout-menu"]')
      expect(flyout).not.toBeNull()
      expect(flyout?.querySelectorAll('.nav-flyout-item').length ?? 0).toBeGreaterThan(0)

      await wrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('.app-shell.is-sidebar-collapsed').exists()).toBe(false)

      await wrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('.app-shell.is-sidebar-collapsed').exists()).toBe(true)

      await router.push('/dashboard')
      await flushPromises()
      expect(wrapper.find('.app-shell.is-sidebar-collapsed').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('syncs clickable breadcrumbs with active menu hierarchy and switches pages directly', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/mastery-map', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/micro-lessons', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/tutor?courseId=3')
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [router] } })
    await flushPromises()

    const breadcrumb = wrapper.get('.breadcrumb')
    expect(breadcrumb.text()).toContain('学习空间')
    expect(breadcrumb.text()).toContain('图谱与助教')
    expect(breadcrumb.text()).toContain('AI 学习助教')

    await wrapper.get('[data-testid="breadcrumb-page-switcher"]').trigger('click')
    await flushPromises()
    const menu = wrapper.get('[data-testid="breadcrumb-menu"]')
    expect(menu.text()).toContain('知识图谱')
    expect(menu.text()).toContain('掌握图谱')
    expect(menu.text()).toContain('证据微课')

    const knowledgeLink = menu.findAll('a').find(link => link.text().includes('知识图谱'))
    expect(knowledgeLink).toBeDefined()
    await knowledgeLink!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/knowledge')
    expect(wrapper.get('.breadcrumb').text()).toContain('知识图谱')
    expect(wrapper.find('[data-testid="breadcrumb-menu"]').exists()).toBe(false)

    await router.push('/courses')
    await flushPromises()
    expect(wrapper.get('.breadcrumb').text()).toContain('概览与课程')
    expect(wrapper.get('.breadcrumb').text()).toContain('课程阅读')

    await wrapper.get('.breadcrumb-root').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/dashboard')
    wrapper.unmount()
  })

  it('opens breadcrumb menu via hover intent, keeps open on menu hover, and closes on Escape', async () => {
    vi.useFakeTimers()
    try {
      session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
      const routes = [
        { path: '/dashboard', component: { template: '<div />' } },
        { path: '/courses', component: { template: '<div />' } },
        { path: '/notes', component: { template: '<div />' } },
      ]
      const router = createRouter({ history: createMemoryHistory(), routes })
      await router.push('/courses')
      await router.isReady()
      const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
      await flushPromises()

      try {
        const switcher = wrapper.get('.breadcrumb-switcher')
        await switcher.trigger('mouseenter')
        vi.advanceTimersByTime(100)
        await flushPromises()

        const menu = wrapper.get('[data-testid="breadcrumb-menu"]')
        expect(menu.text()).toContain('学习概览')
        expect(menu.text()).toContain('笔记与收藏')

        // 离开触发器后经过 100ms 移入下拉面板 -> 菜单应保持可见
        await switcher.trigger('mouseleave')
        vi.advanceTimersByTime(100)
        await menu.trigger('mouseenter')
        vi.advanceTimersByTime(220)
        await flushPromises()
        expect(wrapper.find('[data-testid="breadcrumb-menu"]').exists()).toBe(true)

        // 按 Esc 立即收起面包屑下拉
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
        await flushPromises()
        expect(wrapper.find('[data-testid="breadcrumb-menu"]').exists()).toBe(false)
      } finally {
        wrapper.unmount()
      }
    } finally {
      vi.useRealTimers()
    }
  })

  it('highlights the corresponding top-level group for each subroute', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/mastery-map', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/micro-lessons', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/adaptive-practice', component: { template: '<div />' } },
      { path: '/wrong-book', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
      { path: '/study-plan', component: { template: '<div />' } },
      { path: '/recommendations', component: { template: '<div />' } },
      { path: '/experiment-tasks', component: { template: '<div />' } },
      { path: '/evaluation', component: { template: '<div />' } },
      { path: '/learning-report', component: { template: '<div />' } },
    ]
    const testCases = [
      { route: '/courses', expectedActiveIndex: 0, expectedLabel: '概览与课程' },
      { route: '/tutor', expectedActiveIndex: 1, expectedLabel: '图谱与助教' },
      { route: '/review', expectedActiveIndex: 2, expectedLabel: '练习与复习' },
      { route: '/recommendations', expectedActiveIndex: 3, expectedLabel: '计划与推荐' },
      { route: '/evaluation', expectedActiveIndex: 4, expectedLabel: '实验与评估' },
    ]

    for (const { route, expectedActiveIndex, expectedLabel } of testCases) {
      const router = createRouter({ history: createMemoryHistory(), routes })
      await router.push(route)
      await router.isReady()
      const wrapper = mount(App, { global: { plugins: [router] } })
      await flushPromises()

      const navItems = wrapper.findAll('.primary-nav .nav-item')
      expect(navItems).toHaveLength(5)
      expect(navItems[expectedActiveIndex].classes()).toContain('active')
      expect(navItems[expectedActiveIndex].attributes('aria-current')).toBe('page')
      expect(navItems[expectedActiveIndex].text()).toContain(expectedLabel)

      // 验证其他项不是 active
      navItems.forEach((item, idx) => {
        if (idx !== expectedActiveIndex) {
          expect(item.classes()).not.toContain('active')
          expect(item.attributes('aria-current')).toBeUndefined()
        }
      })
      wrapper.unmount()
    }
  })

  it('closes topbar status and user menus when clicking outside or switching between them', async () => {
    session.user.value = { id: 1, username: 'admin', displayName: '课程管理员', role: 'ADMIN' }
    const routes = [{ path: '/teaching-dashboard', component: { template: '<div data-testid="outside-area" />' } }]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    await wrapper.get('.system-status-button').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(true)

    // 点击面板内部不会误关闭
    await wrapper.get('.system-status-panel .system-status-heading').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(true)

    // 点击页面其他区域立刻关闭系统依赖状态弹窗
    await wrapper.get('[data-testid="outside-area"]').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(false)

    // 再次打开依赖弹窗，再点击用户菜单，两者应互斥关闭并切为用户菜单
    await wrapper.get('.system-status-button').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(true)
    await wrapper.get('.user-menu').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(false)
    expect(wrapper.find('.user-menu-dropdown').exists()).toBe(true)

    // 点击用户菜单外页面区域立刻关闭用户菜单弹窗
    await wrapper.get('[data-testid="outside-area"]').trigger('click')
    expect(wrapper.find('.user-menu-dropdown').exists()).toBe(false)

    wrapper.unmount()
  })

  it('toggles theme via topbar button and toggles command palette via Ctrl+K', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      const themeBtn = wrapper.get('[data-testid="theme-toggle-btn"]')
      expect(document.documentElement.dataset.theme).not.toBe('dark')
      await themeBtn.trigger('click')
      expect(document.documentElement.dataset.theme).toBe('dark')
      await themeBtn.trigger('click')
      expect(document.documentElement.dataset.theme).toBe('light')

      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', ctrlKey: true, bubbles: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="command-palette-dialog"]')).not.toBeNull()

      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="command-palette-dialog"]')).toBeNull()

      // 输入框聚焦期间键入 ? 绝不误触发快捷键弹窗
      const textInput = document.createElement('input')
      document.body.appendChild(textInput)
      textInput.focus()
      textInput.dispatchEvent(new KeyboardEvent('keydown', { key: '?', bubbles: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="shortcuts-help-dialog"]')).toBeNull()
      textInput.remove()

      // 非输入区域按 ? 打开快捷键速查弹窗并按 Escape 关闭
      window.dispatchEvent(new KeyboardEvent('keydown', { key: '?', bubbles: true }))
      await flushPromises()
      const shortcutsDialog = document.body.querySelector('[data-testid="shortcuts-help-dialog"]')
      expect(shortcutsDialog).not.toBeNull()
      expect(shortcutsDialog!.querySelectorAll('kbd.kbd-badge').length).toBeGreaterThan(0)

      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="shortcuts-help-dialog"]')).toBeNull()
    } finally {
      wrapper.unmount()
    }
  })

  it('places student user guide trigger immediately before Ctrl+K trigger in topbar for students and routes to /guide', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/guide', component: { template: '<div data-testid="guide-route-view" />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.findAll('.primary-nav .nav-item')).toHaveLength(5)
    const guideBtn = wrapper.get('[data-testid="topbar-student-guide"]')
    const cmdBtn = wrapper.get('[data-testid="command-palette-trigger"]')
    expect(guideBtn.text()).toContain('使用文档')
    expect(guideBtn.element.nextElementSibling).toBe(cmdBtn.element)

    await guideBtn.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/guide')
    expect(wrapper.get('.breadcrumb').text()).toContain('使用文档')
    expect(guideBtn.classes()).toContain('active')
    wrapper.unmount()
  })

  it('provides skip-to-main accessibility link and syncs document title across routes', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [router] } })
    await flushPromises()

    const skipLink = wrapper.find('a.skip-to-main')
    expect(skipLink.exists()).toBe(true)
    expect(skipLink.attributes('href')).toBe('#main-content')
    expect(wrapper.find('#main-content.page-content').exists()).toBe(true)
    expect(document.title).toContain('学习概览')

    await router.push('/courses')
    await flushPromises()
    expect(document.title).toContain('课程阅读')
    wrapper.unmount()
  })

  it('mounts dedicated squash-stretch tracks on primary nav, submenu, flyout and breadcrumb dropdown', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const routes = [
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/notes', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/courses')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      const primaryTrack = wrapper.get('.primary-nav .nav-group-items')
      expect(primaryTrack.attributes('data-squash-track')).toBe('ready')
      expect(primaryTrack.attributes('data-squash-variant')).toBe('nav-primary')
      expect(primaryTrack.find('[data-testid="squash-thumb"]').exists()).toBe(true)

      const subTrack = wrapper.get('.nav-sublist')
      expect(subTrack.attributes('data-squash-track')).toBe('ready')
      expect(subTrack.attributes('data-squash-variant')).toBe('nav-sub')
      expect(subTrack.find('[data-testid="squash-thumb"]').exists()).toBe(true)

      // 打开面包屑下拉菜单：挂载带 hover 跟随配置的滑块轨
      await wrapper.get('[data-testid="breadcrumb-page-switcher"]').trigger('click')
      await flushPromises()
      const breadcrumbMenu = wrapper.get('[data-testid="breadcrumb-menu"]')
      expect(breadcrumbMenu.attributes('data-squash-track')).toBe('ready')
      expect(breadcrumbMenu.attributes('data-squash-variant')).toBe('menu')
      expect(breadcrumbMenu.attributes('data-squash-hover')).toBe('true')
      expect(breadcrumbMenu.find('[data-testid="squash-thumb"]').exists()).toBe(true)

      // 折叠侧栏并悬停一级菜单 -> 悬浮二级菜单同样挂载 hover 跟随滑块
      await wrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
      await flushPromises()
      await wrapper.findAll('.primary-nav .nav-item')[0]!.trigger('mouseenter')
      await flushPromises()
      const flyoutMenu = document.body.querySelector('[data-testid="sidebar-flyout-menu"]') as HTMLElement | null
      expect(flyoutMenu).not.toBeNull()
      expect(flyoutMenu!.dataset.squashTrack).toBe('ready')
      expect(flyoutMenu!.dataset.squashVariant).toBe('menu')
      expect(flyoutMenu!.dataset.squashHover).toBe('true')
      expect(flyoutMenu!.querySelector('[data-testid="squash-thumb"]')).not.toBeNull()
    } finally {
      wrapper.unmount()
    }
  })

  it('shows pending badges on practice submenus, flyout menu, and aggregates total on practice parent group', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    metricsState.overview.value = { mastery: 68, completed: 12, wrongCount: 7, accuracy: 80, activity: [] }
    metricsState.dueReviewCount.value = 3
    metricsState.dueFlashcardCount.value = 0

    const routes = [
      { path: '/practice', component: { template: '<div />' } },
      { path: '/adaptive-practice', component: { template: '<div />' } },
      { path: '/wrong-book', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
      { path: '/flashcards', component: { template: '<div />' } },
    ]
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/wrong-book')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      expect(wrapper.get('[data-testid="nav-group-count-practice"]').text()).toBe('10')
      expect(wrapper.get('[data-testid="nav-sub-count-wrong-book"]').text()).toBe('7')
      expect(wrapper.get('[data-testid="nav-sub-count-review"]').text()).toBe('3')
      expect(wrapper.find('[data-testid="nav-sub-count-flashcards"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="nav-sub-count-practice"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="nav-sub-count-adaptive-practice"]').exists()).toBe(false)

      // 到期闪卡增加 2 张 -> 子菜单显示 2，父级汇总更新为 12
      metricsState.dueFlashcardCount.value = 2
      await flushPromises()
      expect(wrapper.get('[data-testid="nav-sub-count-flashcards"]').text()).toBe('2')
      expect(wrapper.get('[data-testid="nav-group-count-practice"]').text()).toBe('12')

      // 折叠侧栏悬停「练习与复习」-> 悬浮子菜单同样展示角标
      await wrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
      await flushPromises()
      await wrapper.findAll('.primary-nav .nav-item')[2]!.trigger('mouseenter')
      await flushPromises()
      const flyout = document.body.querySelector('[data-testid="sidebar-flyout-menu"]')
      expect(flyout).not.toBeNull()
      expect(flyout!.querySelector('[data-testid="nav-flyout-count-wrong-book"]')?.textContent).toBe('7')
      expect(flyout!.querySelector('[data-testid="nav-flyout-count-review"]')?.textContent).toBe('3')
      expect(flyout!.querySelector('[data-testid="nav-flyout-count-flashcards"]')?.textContent).toBe('2')

      // 超过 99 显示为 99+
      metricsState.overview.value = { mastery: 68, completed: 12, wrongCount: 95, accuracy: 80, activity: [] }
      metricsState.dueReviewCount.value = 8
      metricsState.dueFlashcardCount.value = 0
      await flushPromises()
      expect(wrapper.get('[data-testid="nav-group-count-practice"]').text()).toBe('99+')
    } finally {
      wrapper.unmount()
    }
  })
})
