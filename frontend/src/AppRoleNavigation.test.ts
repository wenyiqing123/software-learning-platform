import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import App from './App.vue'
import { clearRouteLoadError, routeLoadError } from './router'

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
const checkinApi = vi.hoisted(() => ({
  checkinSummary: vi.fn(),
  checkinToday: vi.fn(),
  logout: vi.fn(),
}))
vi.mock('./api/client', () => ({
  apiError: (cause: unknown, fallback = '请求失败') => (cause instanceof Error ? cause.message : fallback),
  learningApi: {
    logout: (...args: unknown[]) => checkinApi.logout(...args),
    checkinSummary: (...args: unknown[]) => checkinApi.checkinSummary(...args),
    checkinToday: (...args: unknown[]) => checkinApi.checkinToday(...args),
  },
}))

const BASE_NAV_ROUTES = [
  '/dashboard',
  '/courses',
  '/notes',
  '/knowledge',
  '/mastery-map',
  '/tutor',
  '/micro-lessons',
  '/practice',
  '/adaptive-practice',
  '/wrong-book',
  '/review',
  '/flashcards',
  '/study-plan',
  '/recommendations',
  '/experiment-tasks',
  '/experiment-run',
  '/evaluation',
  '/learning-report',
  '/guide',
  '/teaching-dashboard',
  '/login',
  '/admin/users',
  '/admin/content',
  '/admin/experiments',
].map((path) => ({ path, component: { template: '<div />' } }))

function createNavRouter(overrides: Array<{ path: string; component: { template: string } }> = []) {
  const overridePaths = new Set(overrides.map((r) => r.path))
  return createRouter({
    history: createMemoryHistory(),
    routes: [...overrides, ...BASE_NAV_ROUTES.filter((r) => !overridePaths.has(r.path))],
  })
}

describe('App role navigation', () => {
  beforeEach(async () => {
    const { resetCheckinState } = await import('./composables/useCheckinState')
    resetCheckinState()
    localStorage.removeItem('slp-access-token')
    localStorage.removeItem('slp-user-role')
    localStorage.removeItem('slp-user-id')
    metricsState.overview.value = null
    metricsState.dueReviewCount.value = 0
    metricsState.dueFlashcardCount.value = 0
    checkinApi.checkinSummary.mockReset()
    checkinApi.checkinToday.mockReset()
    checkinApi.logout.mockReset()
    checkinApi.logout.mockResolvedValue(undefined)
    checkinApi.checkinSummary.mockResolvedValue({
      today: '2026-12-31',
      month: '2026-12',
      checkedInToday: false,
      qualifiedToday: false,
      qualifiedReason: null,
      todayPointsEarned: 0,
      totalPoints: 25,
      totalCheckinDays: 3,
      totalQualifiedDays: 1,
      currentStreak: 2,
      longestStreak: 3,
      streakAtRisk: true,
      dailyTip: '每天坚持 10 分钟复习效果更好。',
      days: [
        { date: '2026-12-29', source: 'MANUAL', studyQualified: false, pointsEarned: 5 },
        { date: '2026-12-30', source: 'AUTO_STUDY', studyQualified: true, qualifiedReason: 'READING', pointsEarned: 15 },
      ],
      weekDays: [
        { date: '2026-12-28', label: '一', checkedIn: false, studyQualified: false, isToday: false },
        { date: '2026-12-29', label: '二', checkedIn: true, studyQualified: false, isToday: false },
        { date: '2026-12-30', label: '三', checkedIn: true, studyQualified: true, isToday: false },
        { date: '2026-12-31', label: '四', checkedIn: false, studyQualified: false, isToday: true },
        { date: '2027-01-01', label: '五', checkedIn: false, studyQualified: false, isToday: false },
        { date: '2027-01-02', label: '六', checkedIn: false, studyQualified: false, isToday: false },
        { date: '2027-01-03', label: '日', checkedIn: false, studyQualified: false, isToday: false },
      ],
      badges: [
        { code: 'FIRST_CHECKIN', name: '初次打卡', description: '完成首次签到', unlocked: true, progressCurrent: 1, progressTarget: 1 },
        { code: 'STREAK_3', name: '三日坚持', description: '连续签到 3 天', unlocked: false, progressCurrent: 2, progressTarget: 3 },
      ],
      nextBadge: { code: 'STREAK_3', name: '三日坚持', progressCurrent: 2, progressTarget: 3 },
    })
    checkinApi.checkinToday.mockResolvedValue({
      alreadyCheckedIn: false,
      pointsAwarded: 5,
      newlyUnlockedBadges: [{ code: 'STREAK_3', name: '三日坚持', description: '连续签到 3 天', unlocked: true, progressCurrent: 3, progressTarget: 3 }],
      summary: {
        today: '2026-12-31',
        month: '2026-12',
        checkedInToday: true,
        qualifiedToday: false,
        qualifiedReason: null,
        todayPointsEarned: 5,
        totalPoints: 30,
        totalCheckinDays: 4,
        totalQualifiedDays: 1,
        currentStreak: 3,
        longestStreak: 3,
        streakAtRisk: false,
        dailyTip: '再完成 1 节阅读即可点亮金星。',
        days: [
          { date: '2026-12-29', source: 'MANUAL', studyQualified: false, pointsEarned: 5 },
          { date: '2026-12-30', source: 'AUTO_STUDY', studyQualified: true, qualifiedReason: 'READING', pointsEarned: 15 },
          { date: '2026-12-31', source: 'MANUAL', studyQualified: false, pointsEarned: 5 },
        ],
        weekDays: [],
        badges: [
          { code: 'FIRST_CHECKIN', name: '初次打卡', description: '完成首次签到', unlocked: true, progressCurrent: 1, progressTarget: 1 },
          { code: 'STREAK_3', name: '三日坚持', description: '连续签到 3 天', unlocked: true, progressCurrent: 3, progressTarget: 3 },
        ],
        nextBadge: null,
      },
    })
    clearRouteLoadError()
  })
  it('renders two-level administrator navigation with active submenus, breadcrumb sync and collapsed flyout', async () => {
    session.user.value = { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN' }
    const router = createNavRouter()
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
    const router = createNavRouter()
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

    const router = createNavRouter()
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
    const router = createNavRouter()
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
    const router = createNavRouter()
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
    const router = createNavRouter()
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
      const router = createNavRouter()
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
    const testCases = [
      { route: '/courses', expectedActiveIndex: 0, expectedLabel: '概览与课程' },
      { route: '/tutor', expectedActiveIndex: 1, expectedLabel: '图谱与助教' },
      { route: '/review', expectedActiveIndex: 2, expectedLabel: '练习与复习' },
      { route: '/recommendations', expectedActiveIndex: 3, expectedLabel: '计划与推荐' },
      { route: '/evaluation', expectedActiveIndex: 4, expectedLabel: '实验与评估' },
    ]
    for (const { route, expectedActiveIndex, expectedLabel } of testCases) {
      const router = createNavRouter()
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
    const router = createNavRouter([{ path: '/teaching-dashboard', component: { template: '<div data-testid="outside-area" />' } }])
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    await wrapper.get('.system-status-button').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(true)
    expect(wrapper.find('.help-quick').exists()).toBe(false)
    expect(wrapper.get('.topbar-actions').text()).not.toContain('已登录')

    // 点击面板内部不会误关闭
    await wrapper.get('.system-status-panel .system-status-heading').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(true)

    // 点击页面其他区域立刻关闭系统依赖状态弹窗
    await wrapper.get('[data-testid="outside-area"]').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(false)

    // 再次打开依赖弹窗，再点击用户菜单，两者应互斥关闭并切为用户菜单
    await wrapper.get('.system-status-button').trigger('click')
    expect(wrapper.find('.system-status-panel').exists()).toBe(true)
    expect(wrapper.find('.help-quick').exists()).toBe(false)
    expect(wrapper.get('.topbar-actions').text()).not.toContain('已登录')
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
    const router = createNavRouter()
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

  it('orders student topbar actions cleanly, hides dependency status and redundant controls, and routes to /guide', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const router = createNavRouter([{ path: '/guide', component: { template: '<div data-testid="guide-route-view" />' } }])
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.findAll('.primary-nav .nav-item')).toHaveLength(5)
    const cmdBtn = wrapper.get('[data-testid="command-palette-trigger"]')
    const checkinBtn = wrapper.get('[data-testid="topbar-checkin-trigger"]')
    const guideBtn = wrapper.get('[data-testid="topbar-student-guide"]')
    const divider = wrapper.get('.topbar-actions-divider')
    const shortcutsBtn = wrapper.get('[data-testid="shortcuts-help-trigger"]')
    expect(guideBtn.text()).toContain('使用文档')
    expect(cmdBtn.element.nextElementSibling).toBe(checkinBtn.element)
    expect(checkinBtn.element.nextElementSibling).toBe(guideBtn.element)
    expect(guideBtn.element.nextElementSibling).toBe(divider.element)
    expect(divider.element.nextElementSibling).toBe(shortcutsBtn.element)

    // 学生端隐藏依赖查看、问号学习帮助及冗余已登录文案
    expect(wrapper.find('.system-status-button').exists()).toBe(false)
    expect(wrapper.find('.system-status-wrap').exists()).toBe(false)
    expect(wrapper.find('.help-quick').exists()).toBe(false)
    expect(wrapper.get('.topbar-actions').text()).not.toContain('已登录')

    await guideBtn.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/guide')
    expect(wrapper.get('.breadcrumb').text()).toContain('使用文档')
    expect(guideBtn.classes()).toContain('active')
    wrapper.unmount()
  })

  it('provides skip-to-main accessibility link and syncs document title across routes', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const router = createNavRouter()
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
    const router = createNavRouter()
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

    const router = createNavRouter()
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

  it('shows immediate shimmer skeleton without duplicate root breadcrumb before initial route resolves, and renders retry card on route load error', async () => {
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: () => new Promise(() => {}) },
        ...BASE_NAV_ROUTES,
      ],
    })
    // 故意不 await router.isReady()，模拟首屏路由尚未提交时 App.vue 先挂载的场景
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      expect(wrapper.get('.breadcrumb').text().replace(/\s+/g, ' ').trim()).toBe('学习空间')
      const fallback = wrapper.get('[data-testid="route-loading-skeleton"]')
      const skeleton = fallback.get('[data-testid="content-skeleton"]')
      expect(skeleton.attributes('role')).toBe('status')
      expect(skeleton.attributes('style') || '').toContain('--skeleton-delay: 0ms')

      routeLoadError.value = '页面资源加载失败，请重试加载。'
      await flushPromises()
      expect(wrapper.get('[data-testid="route-load-error"]').text()).toContain('页面资源加载失败')
      expect(wrapper.get('[data-testid="route-load-error"] button').text()).toContain('重新加载')
    } finally {
      clearRouteLoadError()
      wrapper.unmount()
    }
  })

  it('shows checkin trigger for student, hides for admin and /experiment-run (including trailing slash), opens modal and restores focus', async () => {
    localStorage.setItem('slp-access-token', 'stu-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }

    const router = createNavRouter()
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      const trigger = wrapper.get('[data-testid="topbar-checkin-trigger"]')
      expect(trigger.attributes('aria-label')).toContain('今日未签到')
      expect(trigger.find('.checkin-icon').exists()).toBe(true)
      expect(trigger.find('.checkin-trigger-label').text()).toBe('签到')
      expect(trigger.find('.checkin-dot').exists()).toBe(true)

      await trigger.trigger('click')
      await flushPromises()
      const dialog = document.body.querySelector('[role="dialog"][data-testid="checkin-calendar-dialog"]')
      expect(dialog).not.toBeNull()

      // 点击关闭后恢复焦点至顶栏签到按钮
      const closeBtn = document.body.querySelector('[data-testid="checkin-modal-close"]') as HTMLButtonElement | null
      expect(closeBtn).not.toBeNull()
      closeBtn?.click()
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')).toBeNull()
      expect(document.activeElement).toBe(trigger.element)

      // 学生进入对照实验页及其带尾斜杠变体时彻底隐藏签到入口
      await router.push('/experiment-run')
      await flushPromises()
      expect(wrapper.find('[data-testid="topbar-checkin-trigger"]').exists()).toBe(false)

      await router.push('/experiment-run/')
      await flushPromises()
      expect(wrapper.find('[data-testid="topbar-checkin-trigger"]').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }

    // 管理员角色重新挂载后不展示签到入口
    session.user.value = { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN' }
    localStorage.setItem('slp-user-role', 'ADMIN')
    const adminRouter = createNavRouter()
    await adminRouter.push('/teaching-dashboard')
    await adminRouter.isReady()
    const adminWrapper = mount(App, { attachTo: document.body, global: { plugins: [adminRouter] } })
    await flushPromises()
    try {
      expect(adminWrapper.find('[data-testid="topbar-checkin-trigger"]').exists()).toBe(false)
    } finally {
      adminWrapper.unmount()
    }
  })

  it('updates topbar checkin trigger across unchecked, manual checked, and golden qualified states', async () => {
    localStorage.setItem('slp-access-token', 'stu-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }

    const router = createNavRouter()
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      // 模拟已基础签到态
      checkinApi.checkinSummary.mockResolvedValueOnce({
        today: '2026-12-31',
        month: '2026-12',
        checkedInToday: true,
        qualifiedToday: false,
        qualifiedReason: null,
        todayPointsEarned: 5,
        totalPoints: 30,
        totalCheckinDays: 4,
        totalQualifiedDays: 1,
        currentStreak: 3,
        longestStreak: 3,
        streakAtRisk: false,
        dailyTip: '',
        days: [],
        weekDays: [],
        badges: [],
        nextBadge: null,
      })
      window.dispatchEvent(new Event('session:changed'))
      await flushPromises()

      const checkedTrigger = wrapper.get('[data-testid="topbar-checkin-trigger"]')
      expect(checkedTrigger.find('.checkin-icon').exists()).toBe(true)
      expect(checkedTrigger.find('.checkin-trigger-label').text()).toBe('签到')
      expect(checkedTrigger.find('.checkin-badge.is-checked').text()).toBe('3天')
      expect(checkedTrigger.text()).toContain('3天')
      expect(checkedTrigger.attributes('aria-label')).toContain('今日已签到')
      expect(checkedTrigger.classes()).not.toContain('is-qualified')
      expect(checkedTrigger.find('.checkin-dot').exists()).toBe(false)

      // 模拟金星达成态
      checkinApi.checkinSummary.mockResolvedValueOnce({
        today: '2026-12-31',
        month: '2026-12',
        checkedInToday: true,
        qualifiedToday: true,
        qualifiedReason: 'READING',
        todayPointsEarned: 15,
        totalPoints: 40,
        totalCheckinDays: 4,
        totalQualifiedDays: 2,
        currentStreak: 4,
        longestStreak: 4,
        streakAtRisk: false,
        dailyTip: '',
        days: [],
        weekDays: [],
        badges: [],
        nextBadge: null,
      })
      window.dispatchEvent(new Event('session:changed'))
      await flushPromises()

      const goldenTrigger = wrapper.get('[data-testid="topbar-checkin-trigger"]')
      expect(goldenTrigger.find('.checkin-icon').exists()).toBe(true)
      expect(goldenTrigger.find('.checkin-trigger-label').text()).toBe('签到')
      expect(goldenTrigger.find('.checkin-badge.is-qualified').text()).toContain('4天')
      expect(goldenTrigger.text()).toContain('4天')
      expect(goldenTrigger.classes()).toContain('is-qualified')
      expect(goldenTrigger.attributes('aria-label')).toContain('金星')
    } finally {
      wrapper.unmount()
    }
  })

  it('never fetches checkinSummary when mounted directly on /experiment-run or /experiment-run/', async () => {
    const { resetCheckinState } = await import('./composables/useCheckinState')
    resetCheckinState()
    checkinApi.checkinSummary.mockClear()
    localStorage.setItem('slp-access-token', 'stu-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }

    for (const path of ['/experiment-run', '/experiment-run/']) {
      window.history.pushState({}, '', path)
      const router = createNavRouter()
      await router.push(path)
      await router.isReady()
      const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
      await flushPromises()
      try {
        expect(wrapper.find('[data-testid="topbar-checkin-trigger"]').exists()).toBe(false)
        expect(checkinApi.checkinSummary).toHaveBeenCalledTimes(0)
      } finally {
        wrapper.unmount()
      }
    }
    window.history.pushState({}, '', '/')
  })

  it('restores focus on Escape, isolates modal month browsing from topbar, and clears checkin state on logout', async () => {
    const { useCheckinState } = await import('./composables/useCheckinState')
    localStorage.setItem('slp-access-token', 'stu-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }

    checkinApi.checkinSummary.mockImplementation((month?: string) => {
      if (month === '2026-11') {
        return Promise.resolve({
          today: '2026-12-31',
          month: '2026-11',
          checkedInToday: false,
          qualifiedToday: false,
          qualifiedReason: null,
          todayPointsEarned: 0,
          totalPoints: 10,
          totalCheckinDays: 2,
          totalQualifiedDays: 0,
          currentStreak: 0,
          longestStreak: 1,
          streakAtRisk: false,
          dailyTip: '历史月份提示',
          days: [],
          weekDays: [],
          badges: [],
          nextBadge: null,
        })
      }
      return Promise.resolve({
        today: '2026-12-31',
        month: '2026-12',
        checkedInToday: true,
        qualifiedToday: true,
        qualifiedReason: 'READING',
        todayPointsEarned: 15,
        totalPoints: 45,
        totalCheckinDays: 5,
        totalQualifiedDays: 2,
        currentStreak: 4,
        longestStreak: 4,
        streakAtRisk: false,
        dailyTip: '当月提示',
        days: [],
        weekDays: [],
        badges: [],
        nextBadge: null,
      })
    })

    const router = createNavRouter()
    await router.push('/dashboard')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      const trigger = wrapper.get('[data-testid="topbar-checkin-trigger"]')
      expect(trigger.text()).toContain('4天')
      expect(trigger.classes()).toContain('is-qualified')

      await trigger.trigger('click')
      await flushPromises()
      const prevBtn = document.body.querySelector('[data-testid="checkin-prev-month"]') as HTMLButtonElement
      prevBtn.click()
      await flushPromises()

      // 弹窗翻到 2026-11 后，顶栏胶囊与全局状态仍保持当月 2026-12
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).toContain('2026年11月')
      expect(trigger.text()).toContain('4天')
      expect(trigger.classes()).toContain('is-qualified')
      expect(useCheckinState().summary.value?.month).toBe('2026-12')

      // 按 Escape 关闭弹窗后恢复焦点到顶栏签到触发按钮
      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')).toBeNull()
      expect(document.activeElement).toBe(trigger.element)

      // 再次打开并翻到历史月份 2026-11，按 Ctrl+K 关闭后应清空历史月状态，重开显示当月 2026-12
      await trigger.trigger('click')
      await flushPromises()
      const prevBtnAgain = document.body.querySelector('[data-testid="checkin-prev-month"]') as HTMLButtonElement
      prevBtnAgain.click()
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).toContain('2026年11月')

      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', ctrlKey: true, bubbles: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')).toBeNull()
      expect(document.body.querySelector('[data-testid="command-palette-dialog"]')).not.toBeNull()
      expect(document.activeElement).not.toBe(trigger.element)

      // 关闭命令面板后重新打开签到弹窗，应回到当月 2026-12
      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
      await flushPromises()
      await trigger.trigger('click')
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).toContain('2026年12月')
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).not.toContain('2026年11月')

      // 再次翻到历史月份 2026-11，按 ? 打开快捷键面板后应清空历史月状态且不抢回触发按钮焦点
      const prevBtnForShortcuts = document.body.querySelector('[data-testid="checkin-prev-month"]') as HTMLButtonElement
      prevBtnForShortcuts.click()
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).toContain('2026年11月')

      window.dispatchEvent(new KeyboardEvent('keydown', { key: '?', bubbles: true }))
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')).toBeNull()
      expect(document.body.querySelector('[data-testid="shortcuts-help-dialog"]')).not.toBeNull()
      expect(document.activeElement).not.toBe(trigger.element)

      // 关闭快捷键面板后重新打开签到弹窗，应回到当月 2026-12
      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
      await flushPromises()
      await trigger.trigger('click')
      await flushPromises()
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).toContain('2026年12月')
      expect(document.body.querySelector('[data-testid="checkin-calendar-dialog"]')?.textContent).not.toContain('2026年11月')

      // 退出登录后全局签到状态立即清空
      await wrapper.get('.user-menu').trigger('click')
      await flushPromises()
      const logoutItem = wrapper.findAll('.user-menu-item').find((el) => el.text().includes('退出登录'))
      expect(logoutItem).toBeDefined()
      await logoutItem!.trigger('click')
      await flushPromises()
      expect(useCheckinState().summary.value).toBeNull()
      expect(localStorage.getItem('slp-access-token')).toBeNull()
    } finally {
      wrapper.unmount()
    }
  })

  it('keeps multiple groups expanded and smoothly centers clicked parent group inside primary nav', async () => {
    localStorage.setItem('slp-access-token', 'stu-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    session.user.value = { id: 2, username: 'student', displayName: '学生', role: 'STUDENT' }

    const router = createNavRouter()
    await router.push('/knowledge')
    await router.isReady()
    const wrapper = mount(App, { attachTo: document.body, global: { plugins: [router] } })
    await flushPromises()

    try {
      const navEl = wrapper.get('nav.primary-nav').element as HTMLElement
      const scrollToSpy = vi.fn()
      Object.defineProperty(navEl, 'scrollTo', { value: scrollToSpy, configurable: true })
      Object.defineProperty(navEl, 'scrollHeight', { value: 900, configurable: true })
      Object.defineProperty(navEl, 'clientHeight', { value: 400, configurable: true })
      Object.defineProperty(navEl, 'scrollTop', { value: 0, writable: true, configurable: true })
      navEl.getBoundingClientRect = () => ({
        top: 100, left: 0, right: 220, bottom: 500, width: 220, height: 400, x: 0, y: 100, toJSON: () => ({}),
      })

      const practiceGroupEl = wrapper.get('[data-nav-group-id="practice"]').element as HTMLElement
      practiceGroupEl.getBoundingClientRect = () => ({
        top: 420, left: 0, right: 220, bottom: 620, width: 220, height: 200, x: 0, y: 420, toJSON: () => ({}),
      })

      // 方案 B：点击「练习与复习」不自动折叠「图谱与助教」，并将整组垂直居中 (scrollTop = 0 + 320 - (400-200)/2 = 220)
      const graphNavItem = wrapper.get('[data-nav-group-id="graph-tutor"] > .nav-item')
      const practiceNavItem = wrapper.get('[data-nav-group-id="practice"] > .nav-item')
      await practiceNavItem.trigger('click')
      await flushPromises()

      expect(graphNavItem.attributes('aria-expanded')).toBe('true')
      expect(practiceNavItem.attributes('aria-expanded')).toBe('true')
      expect(scrollToSpy).toHaveBeenCalledWith({ top: 220, behavior: 'smooth' })

      // 整组高于可视区时自动降级为父菜单置顶留 8px 呼吸距 (scrollTop = 0 + 320 - 8 = 312)
      scrollToSpy.mockClear()
      practiceGroupEl.getBoundingClientRect = () => ({
        top: 420, left: 0, right: 220, bottom: 900, width: 220, height: 480, x: 0, y: 420, toJSON: () => ({}),
      })
      const subItem = wrapper.get('[data-nav-group-id="practice"] .nav-subitem')
      await subItem.trigger('click')
      await flushPromises()
      expect(scrollToSpy).toHaveBeenCalledWith({ top: 312, behavior: 'smooth' })

      // 偏好减少动态效果时退化为 auto 瞬间定位
      const origMatchMedia = window.matchMedia
      window.matchMedia = vi.fn().mockImplementation((query: string) => ({
        matches: query.includes('prefers-reduced-motion: reduce'),
        media: query,
        onchange: null,
        addListener: vi.fn(),
        removeListener: vi.fn(),
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
        dispatchEvent: vi.fn(),
      }))
      try {
        scrollToSpy.mockClear()
        navEl.scrollTop = 0
        await subItem.trigger('click')
        await flushPromises()
        expect(scrollToSpy).toHaveBeenCalledWith({ top: 312, behavior: 'auto' })
      } finally {
        window.matchMedia = origMatchMedia
      }
    } finally {
      wrapper.unmount()
    }
  })
})
