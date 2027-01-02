import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import NotesAndBookmarksView from './NotesAndBookmarksView.vue'

const apiMock = vi.hoisted(() => ({
  notes: vi.fn(),
  updateNote: vi.fn(),
  deleteNote: vi.fn(),
  bookmarksList: vi.fn(),
  setBookmark: vi.fn(),
}))

vi.mock('../api/notes', () => apiMock)
vi.mock('../api/client', () => ({
  apiError: (_cause: unknown, fallback: string) => fallback,
}))

async function mountPage(initialPath = '/notes') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/notes', component: NotesAndBookmarksView },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/flashcards', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
    ],
  })
  await router.push(initialPath)
  await router.isReady()
  return { wrapper: mount(NotesAndBookmarksView, { global: { plugins: [router] } }), router }
}

beforeEach(() => {
  vi.resetAllMocks()
  localStorage.clear()
  apiMock.notes.mockResolvedValue([
    {
      id: 11,
      sectionId: 5,
      knowledgePointId: 2,
      title: '数据流图分解原则',
      content: '父图与子图的输入输出数据流必须守恒。',
      tags: ['数据流图', '易错点'],
      updatedAt: '2026-11-26T10:30:00',
    },
    {
      id: 12,
      sectionId: 6,
      title: '需求规格说明书',
      content: '应保持无歧义性与可验证性。',
      tags: ['需求分析'],
      updatedAt: '2026-11-26T09:15:00',
    },
  ])
  apiMock.bookmarksList.mockResolvedValue([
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
  apiMock.updateNote.mockResolvedValue({})
  apiMock.deleteNote.mockResolvedValue(undefined)
  apiMock.setBookmark.mockResolvedValue({ targetType: 'SECTION', targetId: 5, bookmarked: false })
})

describe('NotesAndBookmarksView', () => {
  it('filters notes by keyword and tag, supports inline edit and confirm delete, and manages bookmarks', async () => {
    const { wrapper } = await mountPage()
    await flushPromises()

    expect(wrapper.findAll('[data-testid="notes-hub-card"]')).toHaveLength(2)
    expect(wrapper.find('[data-testid="note-go-flashcards"]').attributes('href')).toBe('/flashcards')
    expect(wrapper.find('[data-testid="note-go-weak-edges"]').attributes('href')).toContain('/knowledge?weakEdges=1')

    // 按标签筛选
    const tagBtn = wrapper.findAll('.notes-tag-pill').find((btn) => btn.text().includes('#易错点'))
    expect(tagBtn).toBeDefined()
    await tagBtn!.trigger('click')
    expect(wrapper.findAll('[data-testid="notes-hub-card"]')).toHaveLength(1)
    expect(wrapper.text()).toContain('数据流图分解原则')

    // 取消标签筛选后再按关键词搜索
    await tagBtn!.trigger('click')
    await wrapper.get('.notes-hub-search input').setValue('可验证性')
    expect(wrapper.findAll('[data-testid="notes-hub-card"]')).toHaveLength(1)
    expect(wrapper.text()).toContain('需求规格说明书')

    // 清空搜索并编辑笔记
    await wrapper.get('.notes-hub-search input').setValue('')
    await wrapper.get('button[aria-label="编辑笔记 需求规格说明书"]').trigger('click')
    await wrapper.get('textarea[aria-label="编辑笔记正文"]').setValue('更新后的 SRS 规范要求')
    await wrapper.get('.notes-hub-edit-form').trigger('submit')
    await flushPromises()
    expect(apiMock.updateNote).toHaveBeenCalledWith(12, expect.objectContaining({
      content: '更新后的 SRS 规范要求',
    }))

    // 删除笔记弹出 ConfirmDialog 并确认删除
    await wrapper.get('button[aria-label="删除笔记 数据流图分解原则"]').trigger('click')
    const confirmBtn = document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement | null
    expect(confirmBtn).not.toBeNull()
    confirmBtn!.click()
    await flushPromises()
    expect(apiMock.deleteNote).toHaveBeenCalledWith(11)

    // 切换到收藏页签并取消收藏
    await wrapper.get('[data-testid="notes-hub-tab-bookmarks"]').trigger('click')
    expect(wrapper.findAll('[data-testid="bookmark-hub-card"]')).toHaveLength(1)
    await wrapper.get('button[aria-label="取消收藏 2.1 数据流图建模"]').trigger('click')
    await flushPromises()
    expect(apiMock.setBookmark).toHaveBeenCalledWith({ sectionId: 5, bookmarked: false })

    // 导出讲义与打印讲义按钮
    vi.useFakeTimers()
    const createObjectURL = vi.fn(() => 'blob:mock-notes')
    const revokeObjectURL = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, writable: true, value: createObjectURL })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, writable: true, value: revokeObjectURL })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const printSpy = vi.spyOn(window, 'print').mockImplementation(() => {})

    await wrapper.get('[data-testid="notes-export-md"]').trigger('click')
    expect(createObjectURL).toHaveBeenCalledTimes(1)
    expect(clickSpy).toHaveBeenCalledTimes(1)
    expect(revokeObjectURL).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1000)
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:mock-notes')
    expect(wrapper.text()).toContain('已导出 Markdown 讲义')

    await wrapper.get('[data-testid="notes-print"]').trigger('click')
    expect(printSpy).toHaveBeenCalledTimes(1)

    vi.useRealTimers()
    vi.restoreAllMocks()
    wrapper.unmount()
  })

  it('supports deck view for notes and bookmarks, and switches smoothly for unclipped inline editing', async () => {
    const { wrapper } = await mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="notes-mode-deck"]').trigger('click')
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    expect(wrapper.get('.cycle-card.is-active').text()).toContain('数据流图分解原则')

    // 聚焦卡组内点击编辑，自动展开为完整表单，取消编辑后恢复聚焦视图
    await wrapper.get('button[aria-label="编辑笔记 数据流图分解原则"]').trigger('click')
    expect(wrapper.find('.notes-hub-edit-form').exists()).toBe(true)
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(false)

    await wrapper.get('textarea[aria-label="编辑笔记正文"]').setValue('更新父子图平衡说明')
    await wrapper.get('.notes-hub-edit-form').trigger('submit')
    await flushPromises()
    expect(apiMock.updateNote).toHaveBeenCalledWith(11, expect.objectContaining({
      content: '更新父子图平衡说明',
    }))
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)

    // 切换至收藏选项卡，延续滚轮聚焦卡片展示
    await wrapper.get('[data-testid="notes-hub-tab-bookmarks"]').trigger('click')
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('2.1 数据流图建模')
    wrapper.unmount()
  })

  it('caps long note cards with a bounded preview, opens the full-text reader modal, and paginates beyond 9 notes', async () => {
    const longMarkdown = ['# MySQL 高频面试题清单', ...Array.from({ length: 18 }, (_, i) => `- 要点 ${i + 1}：存储引擎事务与行级锁机制详解`)].join('\n')
    apiMock.notes.mockResolvedValue(
      Array.from({ length: 11 }, (_, idx) => ({
        id: 100 + idx,
        sectionId: 5,
        title: `学习笔记 ${idx + 1}`,
        content: idx === 0 ? longMarkdown : `简短笔记 ${idx + 1}`,
        tags: ['工作区产物'],
        updatedAt: '2026-12-18T22:31:00',
      })),
    )

    const { wrapper } = await mountPage()
    await flushPromises()

    // 单页严格限制最多 9 张卡片，避免页面无限拉长
    expect(wrapper.findAll('[data-testid="notes-hub-card"]')).toHaveLength(9)
    expect(wrapper.get('[data-testid="notes-hub-pagination"]').text()).toContain('第 1 / 2 页 · 共 11 条笔记')

    // 超长笔记显示「查看全文」入口，点击后在受限高度弹窗内渲染 Markdown 全文
    const readMoreBtns = wrapper.findAll('[data-testid="note-read-more"]')
    expect(readMoreBtns).toHaveLength(1)
    await readMoreBtns[0]!.trigger('click')
    await flushPromises()

    const modalBody = document.body.querySelector('[data-testid="note-reader-body"]')
    expect(modalBody).not.toBeNull()
    expect(modalBody!.textContent).toContain('要点 18：存储引擎事务与行级锁机制详解')

    const closeBtn = document.body.querySelector('[data-testid="note-reader-close"]') as HTMLButtonElement | null
    expect(closeBtn).not.toBeNull()
    closeBtn!.click()
    await flushPromises()

    // 翻到第 2 页只展示剩余 2 条
    await wrapper.get('[data-testid="notes-page-next"]').trigger('click')
    expect(wrapper.findAll('[data-testid="notes-hub-card"]')).toHaveLength(2)
    expect(wrapper.text()).toContain('学习笔记 10')
    expect(wrapper.text()).toContain('学习笔记 11')

    // 在滚轮聚焦态触发 beforeprint 时，自动全量展开全部 11 条无分页卡片，afterprint 恢复聚焦态
    await wrapper.get('[data-testid="notes-mode-deck"]').trigger('click')
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    window.dispatchEvent(new Event('beforeprint'))
    await flushPromises()
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(false)
    expect(wrapper.findAll('[data-testid="notes-hub-card"]')).toHaveLength(11)
    window.dispatchEvent(new Event('afterprint'))
    await flushPromises()
    expect(wrapper.find('[data-testid="cycle-expand-cards"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('deep-links ?noteId to open the reader modal, copies markdown safely, and respects ?tab=bookmarks', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.spyOn(window, 'navigator', 'get').mockReturnValue({ clipboard: { writeText } } as unknown as Navigator)

    const { wrapper } = await mountPage('/notes?noteId=11')
    await flushPromises()

    const modalBody = document.body.querySelector('[data-testid="note-reader-body"]')
    expect(modalBody).not.toBeNull()
    expect(modalBody!.textContent).toContain('父图与子图的输入输出数据流必须守恒。')

    const copyBtn = document.body.querySelector('[data-testid="note-reader-copy"]') as HTMLButtonElement | null
    expect(copyBtn).not.toBeNull()
    copyBtn!.click()
    await flushPromises()
    expect(writeText).toHaveBeenCalledWith('# 数据流图分解原则\n\n父图与子图的输入输出数据流必须守恒。')
    expect(wrapper.text()).toContain('已复制笔记内容')

    wrapper.unmount()

    const { wrapper: bookmarkWrapper } = await mountPage('/notes?tab=bookmarks')
    await flushPromises()
    expect(bookmarkWrapper.findAll('[data-testid="bookmark-hub-card"]')).toHaveLength(1)
    expect(bookmarkWrapper.text()).toContain('2.1 数据流图建模')
    bookmarkWrapper.unmount()
    vi.restoreAllMocks()
  })

  it('plays alternating directional stage transitions on tag/view/keyword switches, settles back to idle, and respects reduced motion', async () => {
    vi.useFakeTimers()
    apiMock.notes.mockResolvedValue([
      {
        id: 21,
        sectionId: 5,
        title: '边界值分析笔记',
        content: '聚焦等价类与边界条件设计。',
        tags: ['工作区产物'],
        updatedAt: '2026-12-01T10:00:00',
      },
      {
        id: 22,
        sectionId: 6,
        title: '黑盒实战案例',
        content: '结合电商下单链路演示决策表。',
        tags: ['工作区产物', '实战案例'],
        updatedAt: '2026-12-02T10:00:00',
      },
      {
        id: 23,
        sectionId: 7,
        title: '白盒路径覆盖',
        content: '语句、分支、条件与路径覆盖对比。',
        tags: ['实战案例'],
        updatedAt: '2026-12-03T10:00:00',
      },
    ])

    const { wrapper } = await mountPage()
    await flushPromises()

    // 首屏加载完毕不叠播筛选切换动画，初始保持 idle
    const stage = () => wrapper.get('[data-testid="notes-stage-surface"]')
    expect(stage().attributes('data-notes-transition')).toBe('idle')

    // 切至滚轮聚焦模式后，点击右侧标签筛选条件触发 swap-a 且方向为正向 (+1)
    await wrapper.get('[data-testid="notes-mode-deck"]').trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('a')
    expect(stage().attributes('data-notes-transition-mode')).toBe('swap')

    // 切回全部列表再切至滚轮聚焦，方向应分别呈现正向 (+1) 与反向 (-1)
    await wrapper.get('[data-testid="notes-mode-list"]').trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('b')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('1')
    await wrapper.get('[data-testid="notes-mode-deck"]').trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('a')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('-1')

    // 切换「学习笔记 ↔ 收藏内容」：舞台方向翻转且标签栏平滑折叠/展开
    expect(wrapper.get('[data-testid="notes-tag-collapse"]').classes()).not.toContain('is-collapsed')
    await wrapper.get('[data-testid="notes-hub-tab-bookmarks"]').trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('b')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('1')
    expect(wrapper.get('[data-testid="notes-tag-collapse"]').classes()).toContain('is-collapsed')
    await wrapper.get('[data-testid="notes-hub-tab-notes"]').trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('a')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('-1')
    expect(wrapper.get('[data-testid="notes-tag-collapse"]').classes()).not.toContain('is-collapsed')

    const workspaceTag = wrapper.findAll('.notes-tag-pill').find((btn) => btn.text().includes('#工作区产物'))
    const caseTag = wrapper.findAll('.notes-tag-pill').find((btn) => btn.text().includes('#实战案例'))
    const allTag = wrapper.findAll('.notes-tag-pill').find((btn) => btn.text().includes('全部'))
    expect(workspaceTag && caseTag && allTag).toBeTruthy()

    await workspaceTag!.trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('b')
    expect(stage().attributes('data-notes-transition-mode')).toBe('swap')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('1')

    // 连点下一个标签应交替为 a，且同长度卡组（2 -> 2）同步聚焦新标签首项
    await caseTag!.trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('a')
    expect(wrapper.get('.cycle-card.is-active').text()).toContain('黑盒实战案例')

    // 往左切回「全部」时，方向应翻转为 -1
    await allTag!.trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('b')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('-1')

    // 动效收敛后自动回到 idle 并清掉内联变量，不残留动画状态
    vi.advanceTimersByTime(520)
    await flushPromises()
    expect(stage().attributes('data-notes-transition')).toBe('idle')
    expect((stage().element as HTMLElement).style.getPropertyValue('--notes-swap-dir')).toBe('')

    // 关键词过滤导致结果集变化时启用轻量 filter 模式
    await wrapper.get('.notes-hub-search input').setValue('路径覆盖')
    expect(stage().attributes('data-notes-transition')).toBe('a')
    expect(stage().attributes('data-notes-transition-mode')).toBe('filter')
    vi.advanceTimersByTime(240)
    await flushPromises()
    expect(stage().attributes('data-notes-transition')).toBe('idle')

    // 结果集未改变的冗余输入不应重播过渡
    await wrapper.get('.notes-hub-search input').setValue('路径覆盖对比')
    expect(stage().attributes('data-notes-transition')).toBe('idle')

    // prefers-reduced-motion: reduce 场景下严禁触发切换动画
    const originalMatchMedia = window.matchMedia
    Object.defineProperty(window, 'matchMedia', {
      configurable: true,
      writable: true,
      value: vi.fn().mockReturnValue({ matches: true }),
    })
    await workspaceTag!.trigger('click')
    expect(stage().attributes('data-notes-transition')).toBe('idle')

    Object.defineProperty(window, 'matchMedia', {
      configurable: true,
      writable: true,
      value: originalMatchMedia,
    })
    vi.useRealTimers()
    wrapper.unmount()
  })
})
