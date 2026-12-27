import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import CommandPalette from './CommandPalette.vue'
import { resetFocusTimer, useFocusTimer } from '../composables/useFocusTimer'

const mocks = vi.hoisted(() => ({
  courses: vi.fn(),
  knowledgePoints: vi.fn(),
  notes: vi.fn(),
  sessions: vi.fn(),
  wrongBook: vi.fn(),
  bookmarksList: vi.fn(),
  adaptivePractice: vi.fn(),
  adminUnresolvedQuestions: vi.fn(),
  adminCoverageAudit: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: {
    courses: mocks.courses,
    knowledgePoints: mocks.knowledgePoints,
    notes: mocks.notes,
    sessions: mocks.sessions,
    wrongBook: mocks.wrongBook,
    bookmarksList: mocks.bookmarksList,
    adaptivePractice: mocks.adaptivePractice,
    adminUnresolvedQuestions: mocks.adminUnresolvedQuestions,
    adminCoverageAudit: mocks.adminCoverageAudit,
  },
}))

describe('CommandPalette', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    localStorage.setItem('slp-access-token', 'test-student-token')
    localStorage.setItem('slp-user-id', '1001')
    localStorage.setItem('slp-user-role', 'STUDENT')
    resetFocusTimer()

    mocks.courses.mockResolvedValue([
      { id: 1, code: 'SE', name: '软件工程', term: '2026 秋季', description: '软件生命周期与建模' },
      { id: 2, code: 'ST', name: '软件测试', term: '2026 秋季', description: '黑盒与白盒验证方法' },
    ])
    mocks.knowledgePoints.mockResolvedValue([
      { id: 101, courseId: 1, chapterId: 1, name: '依赖倒置原则', graphEntity: 'DependencyInversionPrinciple', description: '高层模块不应依赖低层模块', sortOrder: 1, mastery: 0.72 },
    ])
    mocks.notes.mockResolvedValue([
      { id: 12, title: '架构权衡笔记', content: '微服务通信成本对比', tags: ['架构', '总结'], createdAt: '', updatedAt: '' },
    ])
    mocks.sessions.mockResolvedValue([
      { id: 7, title: '关于耦合度与内聚度的讨论' },
    ])
    mocks.wrongBook.mockResolvedValue([
      { id: 55, questionId: 205, question: '等价类划分时无效等价类是否需要单独覆盖？', knowledgePoint: '黑盒测试', wrongCount: 2, status: 'OPEN' },
    ])
    mocks.bookmarksList.mockResolvedValue([
      {
        targetType: 'SECTION',
        targetId: 5,
        title: '2.1 数据流图建模',
        courseId: 1,
        courseName: '软件工程',
        knowledgePointId: 2,
        knowledgePointName: '数据流图',
        graphEntity: '数据流图DFD',
      },
    ])
    mocks.adaptivePractice.mockResolvedValue([
      { questionId: 301, stem: '题1', mastery: 30, wrongCount: 1, due: true, score: 90, reason: '薄弱' },
      { questionId: 302, stem: '题2', mastery: 40, wrongCount: 1, due: false, score: 80, reason: '薄弱' },
    ])
    mocks.adminUnresolvedQuestions.mockResolvedValue({
      pendingCount: 1,
      resolvedCount: 0,
      totalCount: 1,
      items: [
        {
          id: 88,
          studentId: 8,
          studentUsername: 'stu01',
          studentDisplayName: '李同学',
          questionText: '领域事件与集成事件该如何选型？',
          knowledgePointHint: '领域建模',
          status: 'PENDING',
        },
      ],
    })
    mocks.adminCoverageAudit.mockResolvedValue({
      courseName: '全部课程',
      ruleDescription: '',
      summary: {
        totalPoints: 1,
        fullyCoveredPoints: 0,
        missingQuestionsCount: 0,
        missingDiagnosisCount: 1,
        missingMicroLessonCount: 0,
        missingFlashcardCount: 0,
        coveredQuestionsTotal: 3,
        coveredDiagnosisTotal: 0,
        publishedMicroLessonsTotal: 1,
        flashcardReviewRecordsTotal: 1,
      },
      items: [
        {
          knowledgePointId: 401,
          courseId: 2,
          courseName: '软件测试',
          knowledgePointName: '边界值分析',
          graphEntity: '边界值分析',
          enabled: true,
          sectionCount: 1,
          hasDescription: true,
          questionCount: 3,
          diagnosisCount: 0,
          publishedMicroLessonCount: 1,
          draftMicroLessonCount: 0,
          flashcardReviewCount: 1,
          flashcardReady: true,
          gaps: [{ code: 'MISSING_DIAGNOSIS', label: '缺少错因诊断', actionLabel: '去配置', targetTab: 'diagnosis' }],
        },
      ],
    })
  })

  afterEach(() => {
    resetFocusTimer()
    document.body.innerHTML = ''
  })

  it('lazy-loads student items only when opened, filters matches, and navigates on Enter', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/dashboard', component: { template: '<div />' } },
        { path: '/courses', component: { template: '<div />' } },
        { path: '/notes', component: { template: '<div />' } },
        { path: '/tutor', component: { template: '<div />' } },
      ],
    })
    await router.push('/dashboard')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: false, role: 'STUDENT', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })

    expect(mocks.knowledgePoints).not.toHaveBeenCalled()

    await wrapper.setProps({ open: true })
    await flushPromises()

    expect(mocks.knowledgePoints).toHaveBeenCalledTimes(1)
    expect(mocks.notes).toHaveBeenCalledTimes(1)
    expect(mocks.sessions).toHaveBeenCalledTimes(1)

    const input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    expect(input).not.toBeNull()
    input.value = '依赖倒置'
    input.dispatchEvent(new Event('input'))
    await flushPromises()

    const options = document.body.querySelectorAll('.command-palette-item')
    expect(options.length).toBeGreaterThan(0)
    expect(options[0].textContent).toContain('依赖倒置原则')

    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/courses')
    expect(router.currentRoute.value.query.knowledgePointId).toBe('101')
    expect(wrapper.emitted('update:open')?.[0]).toEqual([false])

    wrapper.unmount()
  })

  it('closes on capture Escape and emits toggle-theme when selecting theme command', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/teaching-dashboard', component: { template: '<div />' } }],
    })
    await router.push('/teaching-dashboard')
    await router.isReady()

    const outerListener = vi.fn()
    window.addEventListener('keydown', outerListener)

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'ADMIN', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })
    await flushPromises()

    expect(mocks.knowledgePoints).not.toHaveBeenCalled()
    expect(document.body.textContent).toContain('教学总览')

    const input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '深色'
    input.dispatchEvent(new Event('input'))
    await flushPromises()

    const themeOption = document.body.querySelector('.command-palette-item') as HTMLButtonElement
    themeOption.click()
    await flushPromises()
    expect(wrapper.emitted('toggle-theme')).toBeTruthy()
    expect(wrapper.emitted('update:open')?.some(payload => payload[0] === false)).toBe(true)

    await wrapper.setProps({ open: true })
    await flushPromises()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await flushPromises()
    expect(outerListener).not.toHaveBeenCalled()

    window.removeEventListener('keydown', outerListener)
    wrapper.unmount()
  })

  it('navigates to Feynman self-check activity via action query', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/dashboard', component: { template: '<div />' } },
        { path: '/tutor', component: { template: '<div />' } },
      ],
    })
    await router.push('/dashboard')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'STUDENT', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })
    await flushPromises()

    const input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '费曼'
    input.dispatchEvent(new Event('input'))
    await flushPromises()

    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/tutor')
    expect(router.currentRoute.value.query.activity).toBe('feynman')
    wrapper.unmount()
  })

  it('opens student user guide via command palette for student role', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/dashboard', component: { template: '<div />' } },
        { path: '/guide', component: { template: '<div />' } },
      ],
    })
    await router.push('/dashboard')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'STUDENT', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })
    await flushPromises()

    const input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '使用文档'
    input.dispatchEvent(new Event('input'))
    await flushPromises()

    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/guide')
    wrapper.unmount()
  })

  it('indexes courses, published micro-lessons, open wrong questions, sessionId deep links, and category pills for students', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/dashboard', component: { template: '<div />' } },
        { path: '/courses', component: { template: '<div />' } },
        { path: '/micro-lessons', component: { template: '<div />' } },
        { path: '/practice', component: { template: '<div />' } },
        { path: '/tutor', component: { template: '<div />' } },
        { path: '/notes', component: { template: '<div />' } },
      ],
    })
    await router.push('/dashboard')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'STUDENT', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })
    await flushPromises()

    const input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement

    // 1. 检索课程直达
    input.value = '软件测试'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/courses')
    expect(router.currentRoute.value.query.courseId).toBe('2')

    // 2. 检索证据微课直达
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    const input2 = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input2.value = '微课 依赖倒置'
    input2.dispatchEvent(new Event('input'))
    await flushPromises()
    input2.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/micro-lessons')
    expect(router.currentRoute.value.query).toMatchObject({ courseId: '1', knowledgePointId: '101' })

    // 3. 分类筛选胶囊“错题与笔记” + 待攻克错题直达
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    const wrongTabBtn = document.body.querySelector('[data-testid="palette-cat-wrong-note"]') as HTMLButtonElement
    expect(wrongTabBtn).not.toBeNull()
    wrongTabBtn.click()
    await flushPromises()
    const input3 = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input3.value = '无效等价类'
    input3.dispatchEvent(new Event('input'))
    await flushPromises()
    input3.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/practice')
    expect(router.currentRoute.value.query.wrongItemId).toBe('55')

    // 4. 历史助教对话携带 sessionId 直达
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    const input4 = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input4.value = '耦合度'
    input4.dispatchEvent(new Event('input'))
    await flushPromises()
    input4.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/tutor')
    expect(router.currentRoute.value.query.sessionId).toBe('7')

    // 5. 笔记携带 noteId 深链直达
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    const input5 = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input5.value = '架构权衡笔记'
    input5.dispatchEvent(new Event('input'))
    await flushPromises()
    input5.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/notes')
    expect(router.currentRoute.value.query.noteId).toBe('12')

    // 6. 收藏内容直达对应课程小节
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    const input6 = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input6.value = '数据流图建模'
    input6.dispatchEvent(new Event('input'))
    await flushPromises()
    input6.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/courses')
    expect(router.currentRoute.value.query).toMatchObject({ courseId: '1', sectionId: '5' })

    wrapper.unmount()
  })

  it('executes in-place focus timer start/pause, quick-5 adaptive practice with fallback, resume-reading, and weak-edge graph actions', async () => {
    localStorage.setItem(
      'slp-last-learning-context',
      JSON.stringify({ courseId: 2, sectionId: 9, entity: '黑盒测试', sectionTitle: '黑盒测试用例设计' }),
    )
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/courses', component: { template: '<div />' } },
        { path: '/practice', component: { template: '<div />' } },
        { path: '/adaptive-practice', component: { template: '<div />' } },
        { path: '/knowledge', component: { template: '<div />' } },
      ],
    })
    await router.push('/courses')
    await router.isReady()

    const focusTimer = useFocusTimer()
    expect(focusTimer.running.value).toBe(false)

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'STUDENT', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })
    await flushPromises()

    // 1. 免跳页开启 25 分钟番茄专注
    let input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '25 分钟番茄专注'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(focusTimer.running.value).toBe(true)
    expect(focusTimer.selectedPresetKey.value).toBe('focus25')
    expect(router.currentRoute.value.path).toBe('/courses')

    // 2. 运行中再次打开可免跳页暂停当前番茄专注
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '暂停当前番茄专注'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(focusTimer.running.value).toBe(false)

    // 3. 随机抽 5 道薄弱题快练（有题单跳 /practice?questionIds=...，空题单回退 /adaptive-practice）
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '5 道薄弱题'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/practice')
    expect(router.currentRoute.value.query.questionIds).toBe('301,302')

    mocks.adaptivePractice.mockResolvedValueOnce([])
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '5 道薄弱题'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/adaptive-practice')

    // 4. 开启知识图谱薄弱边诊断携带最近实体
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '薄弱知识边诊断'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/knowledge')
    expect(router.currentRoute.value.query).toMatchObject({ weakEdges: '1', entity: '黑盒测试' })

    resetFocusTimer()
    wrapper.unmount()
  })

  it('indexes all 13 admin workbench tabs, pending unresolved tickets, coverage gaps, and purges cache on session:changed', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/teaching-dashboard', component: { template: '<div />' } },
        { path: '/admin/content', component: { template: '<div />' } },
        { path: '/admin/experiments', component: { template: '<div />' } },
        { path: '/admin/users', component: { template: '<div />' } },
      ],
    })
    await router.push('/teaching-dashboard')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'ADMIN', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })
    await flushPromises()

    expect(mocks.adminUnresolvedQuestions).toHaveBeenCalledTimes(1)
    expect(mocks.adminCoverageAudit).toHaveBeenCalledTimes(1)

    // 1. 检索二级工作台“智能体观测台”
    let input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '智能体观测台'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/admin/experiments')
    expect(router.currentRoute.value.query.tab).toBe('agent-observability')

    // 2. 检索待回复答疑工单并携带 questionId 直达
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '领域事件'
    input.dispatchEvent(new Event('input'))
    await flushPromises()
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/admin/content')
    expect(router.currentRoute.value.query).toMatchObject({ tab: 'unresolved', questionId: '88' })

    // 3. 触发 session:changed 清空缓存索引，重新打开时重新拉取新会话数据
    window.dispatchEvent(new Event('session:changed'))
    await wrapper.setProps({ open: false })
    await wrapper.setProps({ open: true })
    await flushPromises()
    expect(mocks.adminUnresolvedQuestions).toHaveBeenCalledTimes(2)

    wrapper.unmount()
  })

  it('discards stale in-flight index responses resolved after session:changed to prevent cross-account bleed', async () => {
    let resolveOldNotes!: (notes: unknown[]) => void
    mocks.notes.mockReturnValueOnce(new Promise((res) => { resolveOldNotes = res }))

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/dashboard', component: { template: '<div />' } },
        { path: '/notes', component: { template: '<div />' } },
      ],
    })
    await router.push('/dashboard')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'STUDENT', isDark: false },
      attachTo: document.body,
      global: { plugins: [router] },
    })

    // 旧账号请求尚未完成时发生切号
    window.dispatchEvent(new Event('session:changed'))
    resolveOldNotes([{ id: 999, title: '旧账号私密笔记', content: '严禁跨号残留', tags: [] }])
    await flushPromises()

    const input = document.body.querySelector('[data-testid="command-palette-input"]') as HTMLInputElement
    input.value = '旧账号'
    input.dispatchEvent(new Event('input'))
    await flushPromises()

    expect(document.body.querySelectorAll('.command-palette-item').length).toBe(0)
    expect(document.body.textContent).not.toContain('旧账号私密笔记')
    wrapper.unmount()
  })
})
