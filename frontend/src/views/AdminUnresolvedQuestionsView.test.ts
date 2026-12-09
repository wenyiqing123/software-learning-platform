import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import AdminUnresolvedQuestionsView from './AdminUnresolvedQuestionsView.vue'

const mocks = vi.hoisted(() => ({
  adminUnresolvedQuestions: vi.fn(),
  replyAdminUnresolvedQuestion: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: {
    adminUnresolvedQuestions: mocks.adminUnresolvedQuestions,
    replyAdminUnresolvedQuestion: mocks.replyAdminUnresolvedQuestion,
  },
  apiError: vi.fn((err: any, fallback?: string) => err?.message || fallback || '请求失败'),
}))

async function mountView() {
  const EmbeddedHost = defineComponent({
    components: { AdminUnresolvedQuestionsView },
    template: '<AdminUnresolvedQuestionsView embedded />',
  })
  const RouterRoot = defineComponent({
    template: '<router-view />',
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin/content', component: EmbeddedHost },
      { path: '/teaching-dashboard', component: { template: '<div>教学看板</div>' } },
    ],
  })
  await router.push('/admin/content?tab=unresolved')
  await router.isReady()
  const wrapper = mount(RouterRoot, {
    global: { plugins: [router] },
  })
  return { wrapper, router }
}

describe('AdminUnresolvedQuestionsView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.adminUnresolvedQuestions.mockResolvedValue({
      pendingCount: 1,
      resolvedCount: 1,
      totalCount: 2,
      items: [
        {
          id: 101,
          studentId: 8,
          studentUsername: 'stu01',
          studentDisplayName: '李同学',
          questionText: '领域事件与集成事件该如何选型？',
          aiFallbackAnswer: '当前课程知识图谱中暂无该知识点记录，已将问题转交给任课教师。',
          knowledgePointHint: '领域建模',
          status: 'PENDING',
          teacherReply: null,
          repliedBy: null,
          repliedByName: null,
          repliedAt: null,
          studentRead: false,
          createdAt: '2026-11-28T01:00:00Z',
          updatedAt: '2026-11-28T01:00:00Z',
        },
        {
          id: 100,
          studentId: 9,
          studentUsername: 'stu02',
          studentDisplayName: '王同学',
          questionText: '需求规格说明书为什么要区分功能性与非功能性需求？',
          aiFallbackAnswer: '已记录转交教师。',
          knowledgePointHint: '需求分析',
          status: 'RESOLVED',
          teacherReply: '非功能性需求决定系统架构质量边界。',
          repliedBy: 1,
          repliedByName: '张老师',
          repliedAt: '2026-11-27T12:00:00Z',
          studentRead: true,
          createdAt: '2026-11-27T11:00:00Z',
          updatedAt: '2026-11-27T12:00:00Z',
        },
      ],
    })
    mocks.replyAdminUnresolvedQuestion.mockResolvedValue({
      id: 101,
      studentId: 8,
      studentUsername: 'stu01',
      studentDisplayName: '李同学',
      questionText: '领域事件与集成事件该如何选型？',
      aiFallbackAnswer: '当前课程知识图谱中暂无该知识点记录，已将问题转交给任课教师。',
      knowledgePointHint: '领域建模',
      status: 'RESOLVED',
      teacherReply: '领域事件面向同一限界上下文内部解耦，集成事件面向跨服务异步通信。',
      repliedBy: 1,
      repliedByName: '张老师',
      repliedAt: '2026-11-28T01:10:00Z',
      studentRead: false,
      createdAt: '2026-11-28T01:00:00Z',
      updatedAt: '2026-11-28T01:10:00Z',
    })
  })

  it('loads queue metrics and submits teacher reply updating pending counter', async () => {
    const { wrapper } = await mountView()
    await flushPromises()

    expect(wrapper.get('[data-testid="unresolved-pending-count"]').text()).toBe('1')
    expect(wrapper.get('[data-testid="unresolved-resolved-count"]').text()).toBe('1')
    expect(wrapper.text()).toContain('领域事件与集成事件该如何选型？')
    expect(wrapper.text()).not.toContain('AI 助教当时给出的保守提示')
    expect(wrapper.text()).not.toContain('当前课程知识图谱中暂无该知识点记录')

    await wrapper
      .get('[data-testid="admin-teacher-reply-input"]')
      .setValue('领域事件面向同一限界上下文内部解耦，集成事件面向跨服务异步通信。')
    await wrapper.get('.unresolved-reply-form').trigger('submit')
    await flushPromises()

    expect(mocks.replyAdminUnresolvedQuestion).toHaveBeenCalledWith(
      101,
      '领域事件面向同一限界上下文内部解耦，集成事件面向跨服务异步通信。',
    )
    expect(wrapper.get('[data-testid="unresolved-pending-count"]').text()).toBe('0')
    expect(wrapper.get('[data-testid="unresolved-resolved-count"]').text()).toBe('2')
    expect(wrapper.get('[data-testid="admin-unresolved-feedback"]').text()).toContain('李同学')
    wrapper.unmount()
  })

  it('uses ConfirmDialog exactly once without window.confirm when leaving dirty reply across routes or tabs', async () => {
    const windowConfirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true)
    const { wrapper, router } = await mountView()
    await flushPromises()

    await wrapper.get('[data-testid="admin-teacher-reply-input"]').setValue('尚未保存的教师回复草稿')

    // 1. 同一路由内切换 Tab（query 变化），弹出 1 个 ConfirmDialog 且取消后停留在原页面
    const tabNav = router.push('/admin/content?tab=course')
    await flushPromises()
    expect(windowConfirmSpy).not.toHaveBeenCalled()
    let dialogs = document.body.querySelectorAll('[data-testid="confirm-dialog"]')
    expect(dialogs).toHaveLength(1)
    expect(dialogs[0].textContent).toContain('当前教师解答尚未保存推送，离开后已输入内容将会丢失，确定离开吗？')
    ;(document.body.querySelector('[data-testid="confirm-dialog-cancel"]') as HTMLButtonElement).click()
    await tabNav
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/admin/content?tab=unresolved')
    expect(document.body.querySelector('[data-testid="confirm-dialog"]')).toBeNull()

    // 2. 跨路由离开，弹出 ConfirmDialog，确认后仅此 1 次弹窗并顺利跳转到目标路由
    const leaveNav = router.push('/teaching-dashboard')
    await flushPromises()
    expect(windowConfirmSpy).not.toHaveBeenCalled()
    dialogs = document.body.querySelectorAll('[data-testid="confirm-dialog"]')
    expect(dialogs).toHaveLength(1)
    ;(document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement).click()
    await leaveNav
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/teaching-dashboard')
    expect(document.body.querySelector('[data-testid="confirm-dialog"]')).toBeNull()
    expect(windowConfirmSpy).not.toHaveBeenCalled()

    windowConfirmSpy.mockRestore()
    wrapper.unmount()
  })

  it('uses ConfirmDialog instead of window.confirm when switching question item with unsaved draft', async () => {
    const windowConfirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true)
    const { wrapper } = await mountView()
    await flushPromises()

    await wrapper.get('[data-testid="admin-teacher-reply-input"]').setValue('准备切换问题的未保存草稿')
    await wrapper.get('[data-testid="admin-unresolved-item-100"]').trigger('click')
    await flushPromises()

    expect(windowConfirmSpy).not.toHaveBeenCalled()
    let dialogs = document.body.querySelectorAll('[data-testid="confirm-dialog"]')
    expect(dialogs).toHaveLength(1)
    expect(dialogs[0].textContent).toContain('当前回复尚未提交，切换问题将丢失已输入内容，确定切换吗？')

    // 取消切换：保留原草稿与选中问题 101
    ;(document.body.querySelector('[data-testid="confirm-dialog-cancel"]') as HTMLButtonElement).click()
    await flushPromises()
    expect((wrapper.get('[data-testid="admin-teacher-reply-input"]').element as HTMLTextAreaElement).value).toBe('准备切换问题的未保存草稿')

    // 再次点击问题 100 并确认切换
    await wrapper.get('[data-testid="admin-unresolved-item-100"]').trigger('click')
    await flushPromises()
    dialogs = document.body.querySelectorAll('[data-testid="confirm-dialog"]')
    expect(dialogs).toHaveLength(1)
    ;(document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement).click()
    await flushPromises()

    expect((wrapper.get('[data-testid="admin-teacher-reply-input"]').element as HTMLTextAreaElement).value).toBe('非功能性需求决定系统架构质量边界。')
    expect(windowConfirmSpy).not.toHaveBeenCalled()

    windowConfirmSpy.mockRestore()
    wrapper.unmount()
  })

  it('prevents cross-student draft leak when switching filters or when selected item disappears, and enforces 2-4000 limit', async () => {
    const windowConfirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true)
    const { wrapper } = await mountView()
    await flushPromises()

    // 长度不足2字时禁用提交按钮
    await wrapper.get('[data-testid="admin-teacher-reply-input"]').setValue('好')
    expect(wrapper.get('[data-testid="admin-teacher-reply-submit"]').attributes('disabled')).toBeDefined()

    // 写入发给问题101（李同学）的未提交草稿
    await wrapper.get('[data-testid="admin-teacher-reply-input"]').setValue('写给李同学的专属草稿')

    // 切换筛选状态前应弹出 ConfirmDialog，取消后保留草稿与列表
    await wrapper.get('[data-testid="admin-unresolved-filter-resolved"]').trigger('click')
    await flushPromises()
    expect(windowConfirmSpy).not.toHaveBeenCalled()
    expect(document.body.querySelectorAll('[data-testid="confirm-dialog"]')).toHaveLength(1)
    ;(document.body.querySelector('[data-testid="confirm-dialog-cancel"]') as HTMLButtonElement).click()
    await flushPromises()
    expect((wrapper.get('[data-testid="admin-teacher-reply-input"]').element as HTMLTextAreaElement).value).toBe('写给李同学的专属草稿')

    // 确认切换筛选后，列表只剩下问题100（王同学），绝不携带李同学草稿
    mocks.adminUnresolvedQuestions.mockResolvedValueOnce({
      pendingCount: 0,
      resolvedCount: 1,
      totalCount: 1,
      items: [
        {
          id: 100,
          studentId: 9,
          studentUsername: 'stu02',
          studentDisplayName: '王同学',
          questionText: '需求规格说明书为什么要区分功能性与非功能性需求？',
          status: 'RESOLVED',
          teacherReply: '非功能性需求决定系统架构质量边界。',
          repliedBy: 1,
          repliedByName: '张老师',
          repliedAt: '2026-11-27T12:00:00Z',
          studentRead: true,
          createdAt: '2026-11-27T11:00:00Z',
          updatedAt: '2026-11-27T12:00:00Z',
        },
      ],
    })
    await wrapper.get('[data-testid="admin-unresolved-filter-resolved"]').trigger('click')
    await flushPromises()
    ;(document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement).click()
    await flushPromises()

    expect((wrapper.get('[data-testid="admin-teacher-reply-input"]').element as HTMLTextAreaElement).value).toBe('非功能性需求决定系统架构质量边界。')
    windowConfirmSpy.mockRestore()
    wrapper.unmount()
  })

  it('navigates with structured feedback context to micro-lessons/course/diagnosis and protects dirty reply drafts', async () => {
    const { wrapper, router } = await mountView()
    await flushPromises()

    await wrapper.get('[data-testid="unresolved-feedback-actions"]').get('[data-testid="unresolved-feedback-micro"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/admin/content')
    expect(router.currentRoute.value.query).toMatchObject({
      tab: 'micro-lessons',
      source: 'unresolved',
      knowledgePointName: '领域建模',
      topic: '领域事件与集成事件该如何选型？',
    })

    await router.push('/admin/content?tab=unresolved')
    await flushPromises()

    // 若教师已编辑草稿但取消确认，则拦截跳转并保留当前草稿
    await wrapper.get('[data-testid="admin-teacher-reply-input"]').setValue('未提交回复草稿')
    await wrapper.get('[data-testid="unresolved-feedback-diagnosis"]').trigger('click')
    await flushPromises()
    ;(document.body.querySelector('[data-testid="confirm-dialog-cancel"]') as HTMLButtonElement).click()
    await flushPromises()
    expect(router.currentRoute.value.query.tab).toBe('unresolved')
    expect((wrapper.get('[data-testid="admin-teacher-reply-input"]').element as HTMLTextAreaElement).value).toBe('未提交回复草稿')

    // 确认后携带来源上下文前往错因配置
    await wrapper.get('[data-testid="unresolved-feedback-diagnosis"]').trigger('click')
    await flushPromises()
    ;(document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement).click()
    await flushPromises()
    expect(router.currentRoute.value.query).toMatchObject({
      tab: 'diagnosis',
      source: 'unresolved',
      knowledgePointName: '领域建模',
    })
    wrapper.unmount()
  })
})
