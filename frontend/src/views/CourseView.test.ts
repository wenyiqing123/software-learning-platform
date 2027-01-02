import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import CourseView from './CourseView.vue'

const http = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn(), post: vi.fn(), delete: vi.fn() }))
vi.mock('../api/client', () => ({
  api: http,
  apiError: vi.fn(() => '接口错误'),
}))

const mockStudyData = {
  courseId: 1,
  name: '软件工程导论',
  code: 'SE101',
  term: '2026秋',
  description: '软件工程核心基础',
  totalSections: 2,
  completedSections: 1,
  chapters: [
    {
      id: 10,
      name: '需求工程',
      description: '需求获取与分析',
      sections: [
        {
          id: 101,
          knowledgePointId: 11,
          knowledgePointName: '需求分析',
          graphEntity: '需求分析',
          title: '用例建模基础',
          objectives: ['理解用例图'],
          content: [{ heading: '引言', paragraphs: ['用例图用于表达系统功能需求。'] }],
          resources: [],
          completed: true,
        },
        {
          id: 102,
          knowledgePointId: 12,
          knowledgePointName: '需求规格',
          graphEntity: '需求规格说明',
          title: 'SRS 规范',
          objectives: ['编写 SRS 文档'],
          content: [{ heading: '规范要点', paragraphs: ['需求规格说明书必须具备无歧义性。'] }],
          resources: [],
          completed: false,
        },
      ],
    },
  ],
}

beforeEach(() => {
  vi.resetAllMocks()
  http.get.mockImplementation(async (path: string) => {
    if (path === '/courses') return { data: [{ id: 1, name: '软件工程导论', term: '2026秋', description: '软件工程核心基础' }] }
    if (path === '/courses/1/study') return { data: structuredClone(mockStudyData) }
    if (path === '/learning/notes') return { data: [] }
    if (path === '/learning/bookmarks') return { data: { bookmarked: false } }
    throw new Error('unexpected path: ' + path)
  })
})

async function mountCourseView(query = { courseId: '1', sectionId: '101' }) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/courses', component: CourseView },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
    ],
  })
  await router.push({ path: '/courses', query })
  await router.isReady()
  const wrapper = mount(CourseView, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

describe('CourseView', () => {
  it('renders outline and reading flow with correct 72ch width class and collapsed notes', async () => {
    const { wrapper, router } = await mountCourseView()

    expect(wrapper.text()).toContain('软件工程导论')
    expect(wrapper.text()).toContain('用例建模基础')

    const readingArticle = wrapper.find('article.study-reading')
    expect(readingArticle.exists()).toBe(true)
    expect(readingArticle.classes()).toContain('reading-flow')

    const notesPanel = wrapper.find('.learning-notes-panel')
    expect(notesPanel.exists()).toBe(true)
    // 笔记面板初始折叠
    expect(notesPanel.find('.notes-editor').exists()).toBe(false)

    // 点击切换到第二个小节 102
    const outlineButtons = wrapper.findAll('.outline-item')
    expect(outlineButtons).toHaveLength(2)
    await outlineButtons[1].trigger('click')
    await flushPromises()

    expect(String(router.currentRoute.value.query.sectionId)).toBe('102')
    expect(router.currentRoute.value.hash).toBe('#section-102')

    wrapper.unmount()
  })

  it('automatically marks an unread section read when scrolling to the bottom of window', async () => {
    http.put.mockResolvedValue({ data: {} })
    const { wrapper } = await mountCourseView({ courseId: '1', sectionId: '102' })

    const setScrollState = (scrollY: number, scrollHeight = 1800, innerHeight = 900) => {
      Object.defineProperty(window, 'innerHeight', { value: innerHeight, configurable: true })
      Object.defineProperty(window, 'scrollY', { value: scrollY, configurable: true })
      Object.defineProperty(document.documentElement, 'clientHeight', { value: innerHeight, configurable: true })
      Object.defineProperty(document.documentElement, 'scrollHeight', { value: scrollHeight, configurable: true })
    }
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      cb(0)
      return 1
    })

    try {
      setScrollState(300)
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(http.put).not.toHaveBeenCalled()

      setScrollState(900)
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(http.put).toHaveBeenCalledTimes(1)
      expect(http.put).toHaveBeenCalledWith('/courses/1/study/sections/102/progress', { completed: true })
      expect(wrapper.find('.auto-read-status').text()).toContain('已滚动至页面底部')
      expect(wrapper.text()).toContain('2 / 2')

      // 停留在底部再次触发 scroll 不会重复提交
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(http.put).toHaveBeenCalledTimes(1)
    } finally {
      vi.unstubAllGlobals()
      wrapper.unmount()
    }
  })

  it('prevents immediate re-mark after manual undo near bottom until scrolling back up', async () => {
    http.put.mockResolvedValue({ data: {} })
    const { wrapper } = await mountCourseView({ courseId: '1', sectionId: '102' })

    const setScrollState = (scrollY: number, scrollHeight = 1800, innerHeight = 900) => {
      Object.defineProperty(window, 'innerHeight', { value: innerHeight, configurable: true })
      Object.defineProperty(window, 'scrollY', { value: scrollY, configurable: true })
      Object.defineProperty(document.documentElement, 'clientHeight', { value: innerHeight, configurable: true })
      Object.defineProperty(document.documentElement, 'scrollHeight', { value: scrollHeight, configurable: true })
    }
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      cb(0)
      return 1
    })

    try {
      setScrollState(900)
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(http.put).toHaveBeenCalledTimes(1)

      // 用户在右侧悬浮操作栏手动撤销已读
      await wrapper.find('[data-testid="course-section-mark-read"]').trigger('click')
      await flushPromises()
      expect(http.put).toHaveBeenNthCalledWith(2, '/courses/1/study/sections/102/progress', { completed: false })

      // 停留在底部轻微抖动不自动重新标为已读
      setScrollState(895)
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(http.put).toHaveBeenCalledTimes(2)

      // 向上滚离底部后再重新滚回底部，允许再次自动标为已读
      setScrollState(200)
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      setScrollState(900)
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(http.put).toHaveBeenNthCalledWith(3, '/courses/1/study/sections/102/progress', { completed: true })
    } finally {
      vi.unstubAllGlobals()
      wrapper.unmount()
    }
  })

  it('shows sticky scroll progress, section TOC navigation, and selection floating toolbar actions', async () => {
    const { wrapper, router } = await mountCourseView({ courseId: '1', sectionId: '101' })

    const bar = wrapper.get('[data-testid="reading-progress-bar"]')
    expect(bar.text()).toContain('本节阅读')

    const toc = wrapper.get('[data-testid="section-toc"]')
    expect(toc.text()).toContain('学习目标')
    expect(toc.text()).toContain('引言')
    await toc.findAll('.section-toc-item')[1].trigger('click')
    expect(toc.findAll('.section-toc-item')[1].classes()).toContain('active')

    // 模拟在阅读区划词选中
    const article = wrapper.get('article.study-reading').element
    const textNode = article.querySelector('.reading-block')!.firstChild || article
    const range = {
      getBoundingClientRect: () => ({ top: 200, left: 120, width: 100, height: 20 }),
    }
    vi.spyOn(window, 'getSelection').mockReturnValue({
      isCollapsed: false,
      toString: () => '表达系统功能需求',
      anchorNode: textNode,
      focusNode: textNode,
      rangeCount: 1,
      getRangeAt: () => range as any,
      removeAllRanges: vi.fn(),
    } as unknown as Selection)

    document.dispatchEvent(new Event('selectionchange'))
    await flushPromises()

    const toolbar = document.body.querySelector('[data-testid="course-selection-toolbar"]')
    expect(toolbar).not.toBeNull()

    // 摘录到笔记草稿（直接弹出记笔记弹窗并带入引用文本）
    ;(document.body.querySelector('[data-testid="selection-to-note"]') as HTMLButtonElement).click()
    await flushPromises()
    const noteDialog = document.body.querySelector('[data-testid="note-composer-dialog"]')
    expect(noteDialog).not.toBeNull()
    const noteTextarea = noteDialog!.querySelector('[aria-label="笔记内容"]') as HTMLTextAreaElement
    expect(noteTextarea.value).toContain('> 表达系统功能需求')
    ;(document.body.querySelector('[data-testid="note-composer-close"]') as HTMLButtonElement).click()
    await flushPromises()
    expect(document.body.querySelector('[data-testid="note-composer-dialog"]')).toBeNull()

    // 再次选中并跳转到 AI 助教（携带 prompt 查询参数，不自动提交）
    document.dispatchEvent(new Event('selectionchange'))
    await flushPromises()
    ;(document.body.querySelector('[data-testid="selection-to-tutor"]') as HTMLButtonElement).click()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/tutor')
    expect(String(router.currentRoute.value.query.prompt)).toContain('表达系统功能需求')

    vi.restoreAllMocks()
    wrapper.unmount()
  })

  it('章节目录横向溢出时悬停右侧自动右滚露出目标按钮及下一按钮大部，移回左侧回滚归零', async () => {
    const richStudyData = structuredClone(mockStudyData)
    richStudyData.chapters[0]!.sections[0]!.content = [
      { heading: '核心概念', paragraphs: ['定义与边界说明。'] },
      { heading: '常见误区', paragraphs: ['常见理解偏差分析。'] },
      { heading: '工程实践', paragraphs: ['落地规范与检查清单。'] },
    ]
    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') return { data: [{ id: 1, name: '软件工程导论', term: '2026秋', description: '软件工程核心基础' }] }
      if (path === '/courses/1/study') return { data: structuredClone(richStudyData) }
      if (path === '/learning/notes') return { data: [] }
      if (path === '/learning/bookmarks') return { data: { bookmarked: false } }
      throw new Error('unexpected path: ' + path)
    })

    const originalMatchMedia = window.matchMedia
    const { wrapper, router } = await mountCourseView({ courseId: '1', sectionId: '101' })
    try {
      const toc = wrapper.get('[data-testid="section-toc"]')
      const tocEl = toc.element as HTMLElement
      const tocItems = toc.findAll('.section-toc-item').map(w => w.element as HTMLElement)
      expect(tocItems).toHaveLength(4)

      let tocScrollLeft = 0
      Object.defineProperty(tocEl, 'clientWidth', { value: 300, configurable: true })
      Object.defineProperty(tocEl, 'scrollWidth', { value: 520, configurable: true })
      Object.defineProperty(tocEl, 'scrollLeft', {
        get: () => tocScrollLeft,
        set: (v: number) => { tocScrollLeft = v },
        configurable: true,
      })
      tocEl.getBoundingClientRect = () =>
        ({ left: 0, top: 0, width: 300, height: 50, right: 300, bottom: 50, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect

      const rects = [
        { left: 16, width: 72 },
        { left: 96, width: 180 },
        { left: 284, width: 100 },
        { left: 392, width: 112 },
      ]
      tocItems.forEach((btn, idx) => {
        const box = rects[idx]!
        Object.defineProperty(btn, 'offsetLeft', { value: box.left, configurable: true })
        Object.defineProperty(btn, 'offsetWidth', { value: box.width, configurable: true })
        btn.getBoundingClientRect = () => ({
          left: box.left - tocScrollLeft,
          top: 12,
          width: box.width,
          height: 28,
          right: box.left + box.width - tocScrollLeft,
          bottom: 40,
          x: box.left - tocScrollLeft,
          y: 12,
          toJSON: () => ({}),
        }) as DOMRect
      })
      Object.defineProperty(window, 'matchMedia', {
        value: vi.fn().mockReturnValue({ matches: true } as MediaQueryList),
        configurable: true,
        writable: true,
      })

      tocEl.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(wrapper.find('[data-testid="section-toc-cue-left"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="section-toc-cue-right"]').exists()).toBe(true)

      // 悬停右侧临边按钮 item[1]（right=276 > 274）：自动右滚露出 item[1] 完整内容及 item[2] 大部分
      tocItems[1]!.dispatchEvent(new MouseEvent('mousemove', { clientX: 255, bubbles: true }))
      await flushPromises()
      expect(tocScrollLeft).toBeGreaterThanOrEqual(60)
      expect(tocItems[1]!.getBoundingClientRect().right).toBeLessThanOrEqual(300)
      const revealedNextPx = 300 - tocItems[2]!.getBoundingClientRect().left
      expect(revealedNextPx).toBeGreaterThanOrEqual(tocItems[2]!.offsetWidth * 0.75)
      expect(wrapper.find('[data-testid="section-toc-cue-left"]').exists()).toBe(true)

      // 继续向右悬停 item[2]：链式推进到露出末尾 item[3]
      tocItems[2]!.dispatchEvent(new MouseEvent('mousemove', { clientX: 280, bubbles: true }))
      await flushPromises()
      expect(tocScrollLeft).toBeGreaterThan(150)

      // 移回左边缘：desiredLeft<=48 贴合归零，重新完整露出首项
      tocEl.dispatchEvent(new MouseEvent('mousemove', { clientX: 24, bubbles: true }))
      await flushPromises()
      expect(tocScrollLeft).toBe(0)

      // 切换小节时清理水平滚动偏移
      tocScrollLeft = 88
      await router.push({ path: '/courses', query: { courseId: '1', sectionId: '102' } })
      await flushPromises()
      expect(tocScrollLeft).toBe(0)
    } finally {
      Object.defineProperty(window, 'matchMedia', {
        value: originalMatchMedia,
        configurable: true,
        writable: true,
      })
      vi.restoreAllMocks()
      wrapper.unmount()
    }
  })

  it('exposes prominent top and footer section bookmark buttons synced with learning notes panel', async () => {
    http.put.mockImplementation(async (path: string, body: { bookmarked?: boolean }) => {
      if (path === '/learning/bookmarks') return { data: { targetType: 'SECTION', targetId: 101, bookmarked: Boolean(body.bookmarked) } }
      return { data: {} }
    })

    const { wrapper } = await mountCourseView({ courseId: '1', sectionId: '101' })
    const floatingDock = wrapper.get('[data-testid="course-floating-actions"]')
    expect(wrapper.find('.reading-header-actions').exists()).toBe(false)
    expect(wrapper.find('.study-footer-actions').exists()).toBe(false)
    expect(floatingDock.find('[data-testid="course-section-mark-read"]').exists()).toBe(true)
    expect(floatingDock.find('[data-testid="course-section-micro-lesson"]').exists()).toBe(true)
    expect(floatingDock.text()).toContain('查看图谱关系')
    expect(floatingDock.text()).toContain('向助教提问')
    expect(floatingDock.text()).toContain('费曼自检')
    expect(floatingDock.text()).toContain('练习本节题目')

    const bookmarkBtn = floatingDock.get('[data-testid="course-section-bookmark"]')
    expect(bookmarkBtn.text()).toContain('收藏本节')

    await bookmarkBtn.trigger('click')
    await flushPromises()

    expect(http.put).toHaveBeenCalledWith('/learning/bookmarks', { sectionId: 101, bookmarked: true })
    expect(bookmarkBtn.text()).toContain('已收藏本节')
    expect(wrapper.get('[data-testid="course-bookmark-notice"]').text()).toContain('已收藏本节')
    expect(wrapper.get('.notes-bookmark').classes()).toContain('active')

    await bookmarkBtn.trigger('click')
    await flushPromises()

    expect(http.put).toHaveBeenLastCalledWith('/learning/bookmarks', { sectionId: 101, bookmarked: false })
    expect(bookmarkBtn.text()).toContain('收藏本节')
    expect(wrapper.get('.notes-bookmark').classes()).not.toContain('active')
    wrapper.unmount()
  })

  it('exposes floating note button that reflects count and opens the teleported note dialog', async () => {
    const emptyMount = await mountCourseView({ courseId: '1', sectionId: '101' })
    expect(document.body.querySelector('[data-testid="note-composer-dialog"]')).toBeNull()
    const emptyNoteBtn = emptyMount.wrapper.get('[data-testid="course-floating-actions"] [data-testid="course-section-note"]')
    expect(emptyNoteBtn.text()).toContain('记笔记')

    await emptyNoteBtn.trigger('click')
    await flushPromises()
    const emptyDialog = document.body.querySelector('[data-testid="note-composer-dialog"]')
    expect(emptyDialog).not.toBeNull()
    expect(emptyDialog!.textContent).toContain('用例建模基础')
    expect(emptyDialog!.querySelector('[aria-label="笔记内容"]')).not.toBeNull()
    ;(document.body.querySelector('[data-testid="note-composer-close"]') as HTMLButtonElement).click()
    await flushPromises()
    emptyMount.wrapper.unmount()

    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') return { data: [{ id: 1, name: '软件工程导论', term: '2026秋', description: '软件工程核心基础' }] }
      if (path === '/courses/1/study') return { data: structuredClone(mockStudyData) }
      if (path === '/learning/notes') {
        return {
          data: [{ id: 7, sectionId: 101, knowledgePointId: 11, title: '边界提醒', content: '先画系统边界', updatedAt: '2026-11-26 19:00' }],
        }
      }
      if (path === '/learning/bookmarks') return { data: { bookmarked: false } }
      throw new Error('unexpected path: ' + path)
    })

    const { wrapper } = await mountCourseView({ courseId: '1', sectionId: '101' })
    expect(document.body.querySelector('[data-testid="note-composer-dialog"]')).toBeNull()
    const noteBtn = wrapper.get('[data-testid="course-floating-actions"] [data-testid="course-section-note"]')
    expect(noteBtn.text()).toContain('记笔记 (1)')

    await noteBtn.trigger('click')
    await flushPromises()
    const topDialog = document.body.querySelector('[data-testid="note-composer-dialog"]')
    expect(topDialog).not.toBeNull()
    expect(topDialog!.textContent).toContain('先画系统边界')
    expect(topDialog!.querySelector('[aria-label="笔记内容"]')).not.toBeNull()
    expect(topDialog!.querySelector('[data-testid="note-preset-tag-需求分析"]')).not.toBeNull()
    ;(topDialog!.querySelector('[data-testid="note-preset-tag-易错点"]') as HTMLButtonElement).click()
    await flushPromises()
    expect((topDialog!.querySelector('[aria-label="笔记标签"]') as HTMLInputElement).value).toBe('易错点')
    wrapper.unmount()
  })

  it('recomputes accurate scroll reading percentage when clicking completed or unread outline items', async () => {
    Object.defineProperty(window, 'innerHeight', { value: 900, configurable: true })
    Object.defineProperty(window, 'scrollY', { value: 170, configurable: true })
    Object.defineProperty(document.documentElement, 'clientHeight', { value: 900, configurable: true })
    Object.defineProperty(document.documentElement, 'scrollHeight', { value: 1800, configurable: true })
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      cb(0)
      return 1
    })

    const { wrapper } = await mountCourseView({ courseId: '1', sectionId: '102' })
    try {
      const articleEl = wrapper.get('article.study-reading').element as HTMLElement
      vi.spyOn(articleEl, 'getBoundingClientRect').mockReturnValue({
        top: 84,
        left: 0,
        right: 720,
        bottom: 1484,
        width: 720,
        height: 1400,
        x: 0,
        y: 84,
        toJSON: () => ({}),
      })

      const outlineButtons = wrapper.findAll('.outline-item')
      await outlineButtons[0].trigger('click')
      await flushPromises()

      const bar = wrapper.get('[data-testid="reading-progress-bar"]')
      expect(bar.text()).toContain('本节阅读 0%')
      expect(bar.attributes('aria-valuenow')).toBe('0')

      // 继续向下滚动到小节中段（start=174, span=726, scrollY=537 -> 50%）
      Object.defineProperty(window, 'scrollY', { value: 537, configurable: true })
      vi.spyOn(articleEl, 'getBoundingClientRect').mockReturnValue({
        top: -283,
        left: 0,
        right: 720,
        bottom: 1117,
        width: 720,
        height: 1400,
        x: 0,
        y: -283,
        toJSON: () => ({}),
      })
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(bar.text()).toContain('本节阅读 50%')

      // 点击切到未读小节 102 并重置滚动回顶部，应实时回落为 0%
      Object.defineProperty(window, 'scrollY', { value: 170, configurable: true })
      await outlineButtons[1].trigger('click')
      await flushPromises()
      vi.spyOn(wrapper.get('article.study-reading').element, 'getBoundingClientRect').mockReturnValue({
        top: 84,
        left: 0,
        right: 720,
        bottom: 1484,
        width: 720,
        height: 1400,
        x: 0,
        y: 84,
        toJSON: () => ({}),
      })
      window.dispatchEvent(new Event('scroll'))
      await flushPromises()
      expect(wrapper.get('[data-testid="reading-progress-bar"]').text()).toContain('本节阅读 0%')
    } finally {
      vi.unstubAllGlobals()
      vi.restoreAllMocks()
      wrapper.unmount()
    }
  })

  it('supports in-page selection graph lookup without route jump and lazy end-of-section 3-question micro quiz with cross-section reset', async () => {
    http.get.mockImplementation(async (path: string, cfg?: { params?: Record<string, unknown> }) => {
      if (path === '/courses') return { data: [{ id: 1, name: '软件工程导论', term: '2026秋', description: '软件工程核心基础' }] }
      if (path === '/courses/1/study') return { data: structuredClone(mockStudyData) }
      if (path === '/learning/notes') return { data: [] }
      if (path === '/learning/bookmarks') return { data: { bookmarked: false } }
      if (path === '/knowledge/graph') {
        expect(cfg?.params?.entity).toBe('用例图')
        return {
          data: {
            available: true,
            nodes: [{ id: '用例图', label: '用例图' }, { id: '参与者', label: '参与者' }],
            edges: [{ source: '用例图', target: '参与者', label: '关联' }],
            evidence: [{ subject: '用例图', predicate: '刻画', object: '参与者与系统功能目标', score: 0.91 }],
          },
        }
      }
      if (path === '/quizzes') {
        expect(cfg?.params?.knowledgePointId).toBe(11)
        return {
          data: [
            { id: 501, type: 'SINGLE', stem: '用例图主要表达什么？', options: [{ key: 'A', text: '系统功能需求' }, { key: 'B', text: '内存布局' }] },
            { id: 502, type: 'TRUE_FALSE', stem: '用例图包含参与者。', options: [{ key: 'TRUE', text: '正确' }, { key: 'FALSE', text: '错误' }] },
          ],
        }
      }
      throw new Error('unexpected path: ' + path)
    })
    http.post.mockImplementation(async (path: string, body: { answer?: string[] }) => {
      if (path === '/quizzes/501/submit') {
        expect(body.answer).toEqual(['A'])
        return { data: { questionId: 501, correct: true, correctAnswer: ['A'], explanation: '用例图从外部视角刻画系统功能需求。' } }
      }
      throw new Error('unexpected post: ' + path)
    })

    const { wrapper, router } = await mountCourseView({ courseId: '1', sectionId: '101' })
    const articleEl = wrapper.get('article.study-reading').element

    // 1. 模拟在正文中划词“用例图”并点击“查图谱证据”
    vi.spyOn(window, 'getSelection').mockReturnValue({
      isCollapsed: false,
      anchorNode: articleEl.firstChild,
      focusNode: articleEl.firstChild,
      rangeCount: 1,
      toString: () => '用例图',
      removeAllRanges: vi.fn(),
      getRangeAt: () => ({
        getBoundingClientRect: () => ({ top: 200, left: 260, width: 80, height: 22 }),
      }),
    } as unknown as Selection)

    await wrapper.get('article.study-reading').trigger('mouseup')
    await flushPromises()

    const graphLookupBtn = document.body.querySelector('[data-testid="selection-to-graph"]') as HTMLButtonElement | null
    expect(graphLookupBtn).not.toBeNull()
    graphLookupBtn!.click()
    await flushPromises()

    // 停留在当前阅读页未跳走，页内弹出真实图谱证据浮层
    expect(router.currentRoute.value.path).toBe('/courses')
    const popover = document.body.querySelector('[data-testid="course-selection-graph-popover"]')
    expect(popover).not.toBeNull()
    expect(popover!.textContent).toContain('用例图')
    expect(popover!.textContent).toContain('参与者与系统功能目标')

    // 2. 节末微自测：初始未请求 /quizzes，点击展开后懒加载并可原位判分
    expect(http.get.mock.calls.some(([p]) => p === '/quizzes')).toBe(false)
    await wrapper.get('[data-testid="course-inline-quiz-toggle"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="course-inline-quiz"]').text()).toContain('用例图主要表达什么？')
    await wrapper.get('[data-testid="inline-quiz-opt-A"]').trigger('click')
    await wrapper.get('[data-testid="inline-quiz-submit"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="course-inline-quiz"]').text()).toContain('用例图从外部视角刻画系统功能需求。')

    // 切换到下一小节 102 时自动收起并清零旧小节自测结果，杜绝串台
    await wrapper.findAll('.outline-item')[1].trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="course-inline-quiz"]').text()).not.toContain('用例图主要表达什么？')

    vi.restoreAllMocks()
    wrapper.unmount()
  })

  it('dispatches learning:changed when marking a section completed and skips it when undoing', async () => {
    http.put.mockResolvedValue({ data: {} })
    const { wrapper } = await mountCourseView({ courseId: '1', sectionId: '102' })
    const learningChanged = vi.fn()
    window.addEventListener('learning:changed', learningChanged)

    try {
      await wrapper.get('[data-testid="course-section-mark-read"]').trigger('click')
      await flushPromises()
      expect(http.put).toHaveBeenNthCalledWith(1, '/courses/1/study/sections/102/progress', { completed: true })
      expect(learningChanged).toHaveBeenCalledTimes(1)

      await wrapper.get('[data-testid="course-section-mark-read"]').trigger('click')
      await flushPromises()
      expect(http.put).toHaveBeenNthCalledWith(2, '/courses/1/study/sections/102/progress', { completed: false })
      expect(learningChanged).toHaveBeenCalledTimes(1)
    } finally {
      window.removeEventListener('learning:changed', learningChanged)
      wrapper.unmount()
    }
  })

  it('switches courses through the styled custom dropdown menu and updates route query cleanly', async () => {
    const secondCourseStudy = {
      courseId: 2,
      name: 'MySQL与数据库',
      code: 'DB201',
      term: '2026 秋季',
      description: '索引、事务与执行计划分析',
      totalSections: 1,
      completedSections: 0,
      chapters: [
        {
          id: 20,
          name: '存储与索引',
          description: 'B+ 树与聚簇索引',
          sections: [
            {
              id: 201,
              knowledgePointId: 21,
              knowledgePointName: 'MySQL索引',
              graphEntity: 'MySQL索引',
              title: 'InnoDB B+ 树结构',
              objectives: ['理解聚簇索引与回表'],
              content: [{ heading: '核心原理', paragraphs: ['InnoDB 按主键组织 B+ 树。'] }],
              resources: [],
              completed: false,
            },
          ],
        },
      ],
    }

    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') {
        return {
          data: [
            { id: 1, name: '软件工程导论', term: '2026秋', description: '软件工程核心基础' },
            { id: 2, name: 'MySQL与数据库', term: '2026 秋季', description: '索引、事务与执行计划分析' },
          ],
        }
      }
      if (path === '/courses/1/study') return { data: structuredClone(mockStudyData) }
      if (path === '/courses/2/study') return { data: structuredClone(secondCourseStudy) }
      if (path === '/learning/notes') return { data: [] }
      if (path === '/learning/bookmarks') return { data: { bookmarked: false } }
      throw new Error('unexpected path: ' + path)
    })

    const { wrapper, router } = await mountCourseView({ courseId: '1', sectionId: '101' })
    try {
      const trigger = wrapper.get('[data-testid="course-picker-trigger"]')
      expect(trigger.attributes('aria-expanded')).toBe('false')
      expect(trigger.text()).toContain('软件工程导论')
      expect(wrapper.find('[data-testid="course-picker-menu"]').exists()).toBe(false)

      await trigger.trigger('click')
      await flushPromises()

      expect(trigger.attributes('aria-expanded')).toBe('true')
      const menu = wrapper.get('[data-testid="course-picker-menu"]')
      expect(menu.attributes('role')).toBe('listbox')
      expect(wrapper.get('[data-testid="course-picker-option-1"]').attributes('aria-selected')).toBe('true')
      expect(wrapper.get('[data-testid="course-picker-option-2"]').attributes('aria-selected')).toBe('false')

      await wrapper.get('[data-testid="course-picker-option-2"]').trigger('click')
      await flushPromises()

      expect(wrapper.find('[data-testid="course-picker-menu"]').exists()).toBe(false)
      expect(String(router.currentRoute.value.query.courseId)).toBe('2')
      expect(trigger.text()).toContain('MySQL与数据库')
      expect(wrapper.text()).toContain('InnoDB B+ 树结构')
      // 切换已有课程时保持触发器可用不闪灰，且不插入会顶推文档流的 async-boundary-bar
      expect((trigger.element as HTMLButtonElement).disabled).toBe(false)
      expect(wrapper.find('.async-boundary-bar').exists()).toBe(false)
      // 切换课程后触发由下向上的渐显动画，且动画收敛后恢复静止态
      const stack = wrapper.get('.course-study-stack')
      expect(stack.attributes('data-course-reveal')).toBe('a')
      expect(stack.classes()).toContain('is-course-rise-a')
    } finally {
      wrapper.unmount()
    }
  })
})

afterEach(() => {
  Object.defineProperty(window, 'innerHeight', { value: 768, configurable: true })
  Object.defineProperty(window, 'scrollY', { value: 0, configurable: true })
  Object.defineProperty(document.documentElement, 'clientHeight', { value: 768, configurable: true })
  Object.defineProperty(document.documentElement, 'scrollHeight', { value: 0, configurable: true })
})
