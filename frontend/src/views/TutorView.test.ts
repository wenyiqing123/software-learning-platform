import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TutorView from './TutorView.vue'

const learning = vi.hoisted(() => ({
  sessions: vi.fn(),
  courses: vi.fn(),
  createSession: vi.fn(),
  renameSession: vi.fn(),
  saveMessage: vi.fn(),
  streamAsk: vi.fn(),
  sessionMessages: vi.fn(),
  tutorHint: vi.fn(),
  streamTutorHint: vi.fn(),
  evaluateFeynmanExplanation: vi.fn(),
  resetFeynmanSession: vi.fn(),
  deleteSession: vi.fn(),
  knowledgePoints: vi.fn(),
  submitUnresolvedQuestion: vi.fn(),
  triageUnresolvedQuestion: vi.fn(),
  listMyUnresolvedQuestions: vi.fn(),
  unresolvedUnreadCount: vi.fn(),
  markUnresolvedQuestionRead: vi.fn(),
  parseTutorFiles: vi.fn(),
  listHitlProposals: vi.fn(),
  approveHitlProposal: vi.fn(),
  rejectHitlProposal: vi.fn(),
  listWorkspaceFiles: vi.fn(),
  downloadWorkspaceFile: vi.fn(),
  saveWorkspaceFileToNote: vi.fn(),
  steerAgentRun: vi.fn(),
  fetchRunCheckpoints: vi.fn(),
  resumeAgentRunStream: vi.fn(),
  getEpisodicMemory: vi.fn(),
  deleteEpisodicMemoryEntry: vi.fn(),
  clearEpisodicMemory: vi.fn(),
}))
vi.mock('../api/client', () => ({
  learningApi: learning,
  apiError: vi.fn((err: any, fallback?: string) => err?.message || fallback || '请求失败'),
}))

async function mountPage(path = '/tutor') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tutor', component: TutorView },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/notes', component: { template: '<div />' } },
      { path: '/flashcards', component: { template: '<div />' } },
      { path: '/study-plan', component: { template: '<div />' } },
      { path: '/review', component: { template: '<div />' } },
    ],
  })
  await router.push(path)
  await router.isReady()
  return mount(TutorView, { global: { plugins: [router] } })
}

describe('TutorView', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.removeItem('slp-tutor-step-hint-sessions')
    localStorage.removeItem('slp-tutor-speech-prefs')
    localStorage.removeItem('slp-tutor-avatar-skin')
    localStorage.removeItem('slp-tutor-avatar-prefs')
    Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: 1440 })
    learning.sessions.mockResolvedValue([])
    learning.courses.mockResolvedValue([{ id: 3, code: 'SE', name: '软件工程', term: '2026 秋', description: '' }])
    learning.createSession.mockResolvedValue({ id: 1, title: '学习会话' })
    learning.renameSession.mockResolvedValue({ id: 1, title: '重命名会话' })
    learning.sessionMessages.mockResolvedValue([])
    learning.listHitlProposals.mockResolvedValue([])
    learning.approveHitlProposal.mockResolvedValue({ executed: true, message: 'ok', proposal: null })
    learning.rejectHitlProposal.mockResolvedValue({ executed: false, message: 'rejected', proposal: null })
    learning.listWorkspaceFiles.mockResolvedValue({
      sessionId: '1',
      totalBytes: 0,
      fileCount: 0,
      maxFiles: 10,
      maxSessionBytes: 1048576,
      files: [],
    })
    learning.downloadWorkspaceFile.mockResolvedValue(new Blob(['# 讲义'], { type: 'text/plain' }))
    learning.saveWorkspaceFileToNote.mockResolvedValue({
      noteId: 901,
      title: '需求分析讲义',
      targetPath: '/notes?knowledgePointId=11',
      summary: '已保存个人笔记',
    })
    learning.knowledgePoints.mockResolvedValue([])
    learning.listMyUnresolvedQuestions.mockResolvedValue([])
    learning.unresolvedUnreadCount.mockResolvedValue({ unreadCount: 0 })
    learning.getEpisodicMemory.mockResolvedValue({ activeEntries: [], totalGraduatedCount: 0, updatedAt: '' })
    learning.deleteEpisodicMemoryEntry.mockResolvedValue({ activeEntries: [], totalGraduatedCount: 0, updatedAt: '' })
    learning.clearEpisodicMemory.mockResolvedValue({ activeEntries: [], totalGraduatedCount: 0, updatedAt: '' })
    learning.submitUnresolvedQuestion.mockResolvedValue({
      id: 77,
      studentId: 8,
      tutorSessionId: 1,
      tutorMessageId: 1001,
      questionText: '领域事件与集成事件的区别？',
      aiFallbackAnswer: null,
      status: 'PENDING',
      studentRead: false,
      createdAt: '2026-11-28T01:00:00Z',
      updatedAt: '2026-11-28T01:00:00Z',
    })
    learning.triageUnresolvedQuestion.mockResolvedValue({
      outcome: 'ESCALATED',
      notice: '当前内容暂未查询到相关资料，已自动转交任课教师解答。',
      ticket: {
        id: 77,
        studentId: 8,
        tutorSessionId: 1,
        tutorMessageId: 1001,
        questionText: '领域事件与集成事件的区别？',
        aiFallbackAnswer: null,
        status: 'PENDING',
        studentRead: false,
        createdAt: '2026-11-28T01:00:00Z',
        updatedAt: '2026-11-28T01:00:00Z',
      },
      matchedAnswer: null,
    })
    learning.markUnresolvedQuestionRead.mockImplementation(async (id: number) => ({
      id,
      studentId: 8,
      questionText: '领域事件与集成事件的区别？',
      status: 'RESOLVED',
      teacherReply: '教师答疑详情。',
      repliedByName: '张老师',
      studentRead: true,
      createdAt: '2026-11-28T01:00:00Z',
      updatedAt: '2026-11-28T01:05:00Z',
    }))
    learning.saveMessage.mockImplementation(async (_id: number, payload: any) => ({ id: Date.now(), ...payload }))
    learning.streamAsk.mockImplementation(async (_question: string, _mode: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('knowledge', { triples: [{ subject: '加工', predicate: '命名', object: '动宾短语' }] })
      onEvent('delta', { content: '加工命名使用动宾短语。' })
      return {
        mode: 'RANKED',
        answer: '加工命名使用动宾短语。',
        triples: [{ subject: '加工', predicate: '命名', object: '动宾短语' }],
        prompt: ['server', 'only', 'constraint'].join('-'),
      }
    })
  })

  it('removes mode selector and compare mode while locking backend requests to RANKED without leaking system prompt', async () => {
    const wrapper = await mountPage()
    await flushPromises()

    // 页面不存在三档位选择、对比模式及策略说明区
    expect(wrapper.find('.tutor-mode-selector').exists()).toBe(false)
    expect(wrapper.find('.compare-toggle').exists()).toBe(false)
    expect(wrapper.find('.tutor-aside').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('大模型直答')
    expect(wrapper.text()).not.toContain('三元组增强')
    expect(wrapper.text()).not.toContain('对比三种方式')
    expect(wrapper.text()).not.toContain('RANKED')

    await wrapper.get('#question-input').setValue('加工如何命名？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).toHaveBeenCalledTimes(1)
    expect(learning.streamAsk.mock.calls[0][0]).toBe('加工如何命名？')
    expect(learning.streamAsk.mock.calls[0][1]).toBe('RANKED')
    expect(learning.saveMessage).toHaveBeenCalledWith(1, expect.objectContaining({ mode: 'RANKED' }))

    expect(wrapper.text()).toContain('加工命名使用动宾短语。')
    expect(wrapper.text()).toContain('已参考 1 条课程图谱证据')
    expect(wrapper.text()).not.toContain('server-only-constraint')
    wrapper.unmount()
  })

  it('keeps route learning context visible without sending automatically', async () => {
    const wrapper = await mountPage('/tutor?entity=数据流图&courseId=3&sectionId=5&knowledgePointId=8')
    await flushPromises()

    expect(wrapper.text()).toContain('数据流图')
    expect(wrapper.text()).toContain('课程3')
    expect(wrapper.text()).toContain('小节5')
    expect(wrapper.text()).toContain('知识点8')
    expect(learning.streamAsk).not.toHaveBeenCalled()
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toContain('数据流图')
    wrapper.unmount()
  })

  it('supports 2x2 quick prompt fill without sending automatically', async () => {
    const wrapper = await mountPage('/tutor?entity=用例图')
    await flushPromises()
    const promptButtons = wrapper.findAll('[data-testid="tutor-quick-prompt"]')
    expect(promptButtons).toHaveLength(4)
    await promptButtons[0].trigger('click')
    expect(learning.streamAsk).not.toHaveBeenCalled()
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toContain('用例图')
    wrapper.unmount()
  })

  it('prevents IME composing Enter submit and supports stop generation + honest failure retry', async () => {
    let capturedSignal: AbortSignal | undefined
    let rejectStream!: (reason?: unknown) => void
    learning.streamAsk.mockImplementationOnce((_q: string, _m: string, onEvent: (n: string, p: any) => void, signal?: AbortSignal) => {
      capturedSignal = signal
      onEvent('delta', { content: '先看输入输出' })
      return new Promise((_resolve, reject) => {
        rejectStream = reject
        signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')))
      })
    })

    const wrapper = await mountPage()
    await flushPromises()

    const textarea = wrapper.get('#question-input')
    await textarea.setValue('需求如何核验？')
    // 中文输入法组合态按 Enter 不应发送
    await textarea.trigger('keydown.enter', { isComposing: true })
    expect(learning.streamAsk).not.toHaveBeenCalled()

    // 点击发送开始流式生成
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-stop"]').exists()).toBe(true)

    // 停止生成
    await wrapper.get('[data-testid="tutor-stop"]').trigger('click')
    await flushPromises()
    expect(capturedSignal?.aborted).toBe(true)
    expect(wrapper.text()).toContain('已停止生成')
    expect(wrapper.text()).toContain('先看输入输出')

    // 模拟 503 服务离线异常与诚实错误重试
    learning.streamAsk.mockRejectedValueOnce(new Error('知识检索服务不可用（503 KNOWLEDGE_UNAVAILABLE）'))
    await wrapper.get('#question-input').setValue('什么是数据存储？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('503 KNOWLEDGE_UNAVAILABLE')
    expect(wrapper.find('[data-testid="tutor-retry"]').exists()).toBe(true)

    // 重试成功
    await wrapper.get('[data-testid="tutor-retry"]').trigger('click')
    await flushPromises()
    expect(learning.streamAsk).toHaveBeenLastCalledWith('什么是数据存储？', 'RANKED', expect.any(Function), expect.any(AbortSignal), expect.any(Object))
    expect(wrapper.text()).toContain('加工命名使用动宾短语。')
    void rejectStream
    wrapper.unmount()
  })

  it('supports sidebar collapse, session switching, legacy mode messages, and integrated step-by-step hints', async () => {
    learning.sessions.mockResolvedValueOnce([{ id: 10, title: '初次会话' }])
    learning.sessionMessages.mockResolvedValueOnce([
      { id: 1, role: 'USER', content: '什么是用例图？', mode: 'TRIPLES' },
      {
        id: 2,
        role: 'ASSISTANT',
        content: '[TRIPLES] 用例图描述参与者与系统功能。',
        mode: 'TRIPLES',
        metadata: {
          results: [
            { mode: 'TRIPLES', answer: '用例图描述参与者与系统功能。', triples: [{ subject: '用例图', predicate: '描述', object: '系统功能' }] },
          ],
        },
      },
    ])
    learning.streamTutorHint
      .mockResolvedValueOnce({
        question: '如何划分用例？',
        level: 1,
        content: '思考参与者与系统的交互目标。',
        hasEvidence: false,
        evidence: [],
        nextLevelAvailable: true,
        source: 'MODEL',
      })
      .mockResolvedValueOnce({
        question: '用例之间包含什么关系？',
        level: 1,
        content: '区分包含、扩展与泛化三种关系。',
        hasEvidence: false,
        evidence: [],
        nextLevelAvailable: true,
        source: 'MODEL',
      })

    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('初次会话')

    // 1440px 无上下文时默认展开，支持收起与展开
    expect(wrapper.find('.tutor-sidebar-pane.is-collapsed').exists()).toBe(false)
    await wrapper.get('[data-testid="tutor-collapse-sidebar"]').trigger('click')
    expect(wrapper.find('.tutor-sidebar-pane.is-collapsed').exists()).toBe(true)
    await wrapper.get('[data-testid="tutor-expand-sidebar"]').trigger('click')
    expect(wrapper.find('.tutor-sidebar-pane.is-collapsed').exists()).toBe(false)

    // 加载历史旧模式消息平滑展示正文与证据、隐藏旧模式名
    await wrapper.get('.tutor-session-select').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('用例图描述参与者与系统功能。')
    expect(wrapper.text()).toContain('已参考 1 条课程图谱证据')
    expect(wrapper.text()).not.toContain('TRIPLES')

    // 开启当前对话的分步提示开关，连续提问均生效，新建对话或切换后独立隔离
    const hintToggle = wrapper.get('[data-testid="tutor-hint-toggle"]')
    expect(hintToggle.attributes('aria-checked')).toBe('false')
    await hintToggle.trigger('click')
    expect(hintToggle.attributes('aria-checked')).toBe('true')

    await wrapper.get('#question-input').setValue('如何划分用例？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamTutorHint).toHaveBeenCalledWith(
      '如何划分用例？',
      1,
      expect.any(Function),
      expect.any(AbortSignal),
      expect.any(Array),
      expect.any(Array),
      [],
    )
    expect(learning.streamAsk).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('思考参与者与系统的交互目标。')
    expect(wrapper.text()).toContain('分步学习提示 · 第 1 级')
    expect(hintToggle.attributes('aria-checked')).toBe('true')

    // 同一对话下再次提问，开关仍持续生效
    await wrapper.get('#question-input').setValue('用例之间包含什么关系？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamTutorHint).toHaveBeenCalledTimes(2)
    expect(learning.streamTutorHint).toHaveBeenLastCalledWith(
      '用例之间包含什么关系？',
      1,
      expect.any(Function),
      expect.any(AbortSignal),
      expect.any(Array),
      expect.any(Array),
      [],
    )
    expect(learning.streamAsk).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('区分包含、扩展与泛化三种关系。')

    // 新建对话默认关闭开关，提问走普通图谱增强直答流
    await wrapper.get('[data-testid="tutor-new-session"]').trigger('click')
    await flushPromises()
    expect(hintToggle.attributes('aria-checked')).toBe('false')
    await wrapper.get('#question-input').setValue('需求分析包含哪些阶段？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(learning.streamAsk).toHaveBeenCalledTimes(1)

    // 切回原会话 10 自动恢复该对话的开启状态，关闭后再问回归直答流
    const targetSessionBtn = wrapper.findAll('.tutor-session-select').find(btn => btn.text().includes('初次会话'))
    expect(targetSessionBtn).toBeDefined()
    await targetSessionBtn!.trigger('click')
    await flushPromises()
    expect(hintToggle.attributes('aria-checked')).toBe('true')

    await hintToggle.trigger('click')
    expect(hintToggle.attributes('aria-checked')).toBe('false')
    await wrapper.get('#question-input').setValue('关闭后直接解答')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(learning.streamAsk).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('ignores duplicate request-hint emits when level 2 and 3 hints are already present in the current turn', async () => {
    learning.sessions.mockResolvedValueOnce([{ id: 20, title: '提示防重会话' }])
    learning.sessionMessages.mockResolvedValueOnce([
      { id: 1, role: 'USER', content: '数据流图怎么画？', mode: 'RANKED' },
      {
        id: 2,
        role: 'ASSISTANT',
        content: '第1级提示',
        mode: 'TUTOR_HINT_1',
        metadata: { hint: { question: '数据流图怎么画？', level: 1, content: '提示1', hasEvidence: false, evidence: [], nextLevelAvailable: true, source: 'MODEL' } },
      },
      {
        id: 3,
        role: 'ASSISTANT',
        content: '第2级提示',
        mode: 'TUTOR_HINT_2',
        metadata: { hint: { question: '数据流图怎么画？', level: 2, content: '提示2', hasEvidence: false, evidence: [], nextLevelAvailable: true, source: 'MODEL' } },
      },
      {
        id: 4,
        role: 'ASSISTANT',
        content: '第3级提示',
        mode: 'TUTOR_HINT_3',
        metadata: { hint: { question: '数据流图怎么画？', level: 3, content: '提示3', hasEvidence: false, evidence: [], nextLevelAvailable: false, source: 'MODEL' } },
      },
    ])

    const wrapper = await mountPage()
    await flushPromises()
    await wrapper.get('.tutor-session-select').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.tutor-hint-next-row button')).toHaveLength(0)

    const listComp = wrapper.findComponent({ name: 'TutorMessageList' })
    listComp.vm.$emit('request-hint', '数据流图怎么画？', 2, 1)
    listComp.vm.$emit('request-hint', '数据流图怎么画？', 3, 2)
    await flushPromises()

    expect(learning.streamTutorHint).not.toHaveBeenCalled()
    expect(wrapper.findAll('.tutor-message-row.is-assistant')).toHaveLength(3)
    wrapper.unmount()
  })

  it('forwards route context entities on streamAsk and streamTutorHint until dismissed', async () => {
    learning.streamTutorHint.mockResolvedValue({
      question: '加工如何命名？',
      level: 1,
      content: '思考加工命名',
      hasEvidence: false,
      evidence: [],
      nextLevelAvailable: true,
      source: 'MODEL',
    })

    const wrapper = await mountPage('/tutor?entity=加工&courseId=3')
    await flushPromises()

    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(learning.streamAsk).toHaveBeenLastCalledWith(
      expect.any(String),
      'RANKED',
      expect.any(Function),
      expect.any(AbortSignal),
      expect.objectContaining({ entities: ['加工'] })
    )

    await wrapper.get('[data-testid="tutor-hint-toggle"]').trigger('click')
    await wrapper.get('#question-input').setValue('加工如何命名？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(learning.streamTutorHint).toHaveBeenLastCalledWith(
      '加工如何命名？',
      1,
      expect.any(Function),
      expect.any(AbortSignal),
      expect.any(Array),
      expect.any(Array),
      ['加工'],
    )

    await wrapper.get('.tutor-context-close').trigger('click')
    await wrapper.get('#question-input').setValue('关闭标签后再问')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(learning.streamTutorHint).toHaveBeenLastCalledWith(
      '关闭标签后再问',
      1,
      expect.any(Function),
      expect.any(AbortSignal),
      expect.any(Array),
      expect.any(Array),
      [],
    )
    wrapper.unmount()
  })

  it('prefills question and quick prompts for point-only context on exact match without auto-submitting', async () => {
    learning.knowledgePoints.mockResolvedValueOnce([
      { id: 42, courseId: 1, chapterId: 2, name: '软件架构风格', graphEntity: '架构风格', sortOrder: 1, mastery: 80 },
    ])

    const wrapper = await mountPage('/tutor?courseId=1&knowledgePointId=42')
    await flushPromises()

    expect(learning.knowledgePoints).toHaveBeenCalledWith(1)
    expect(learning.streamAsk).not.toHaveBeenCalled()

    const input = wrapper.get('#question-input').element as HTMLTextAreaElement
    expect(input.value).toContain('软件架构风格')

    // 可编辑验证
    await wrapper.get('#question-input').setValue('软件架构风格有哪些具体类型？')
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toBe('软件架构风格有哪些具体类型？')

    // quick prompts 包含解析后的知识点名称
    expect(wrapper.text()).toContain('软件架构风格')
    wrapper.unmount()
  })

  it('handles unknown point id gracefully without making up names or auto-submitting', async () => {
    learning.knowledgePoints.mockResolvedValueOnce([
      { id: 42, courseId: 1, chapterId: 2, name: '软件架构风格', graphEntity: '架构风格', sortOrder: 1, mastery: 80 },
    ])

    const wrapper = await mountPage('/tutor?courseId=1&knowledgePointId=999')
    await flushPromises()

    expect(learning.streamAsk).not.toHaveBeenCalled()
    const input = wrapper.get('#question-input').element as HTMLTextAreaElement
    expect(input.value).toBe('')
    wrapper.unmount()
  })

  it('handles knowledgePoints API failure gracefully without crashing or making up names', async () => {
    learning.knowledgePoints.mockRejectedValueOnce(new Error('Network error'))

    const wrapper = await mountPage('/tutor?courseId=1&knowledgePointId=42')
    await flushPromises()

    expect(learning.streamAsk).not.toHaveBeenCalled()
    const input = wrapper.get('#question-input').element as HTMLTextAreaElement
    expect(input.value).toBe('')
    wrapper.unmount()
  })

  it('prioritizes route.entity over knowledgePointId and does not overwrite existing question', async () => {
    learning.knowledgePoints.mockResolvedValueOnce([
      { id: 42, courseId: 1, chapterId: 2, name: '软件架构风格', graphEntity: '架构风格', sortOrder: 1, mastery: 80 },
    ])

    const wrapper = await mountPage('/tutor?entity=白盒测试&courseId=1&knowledgePointId=42')
    await flushPromises()

    expect(learning.streamAsk).not.toHaveBeenCalled()
    const input = wrapper.get('#question-input').element as HTMLTextAreaElement
    expect(input.value).toContain('白盒测试')
    expect(input.value).not.toContain('软件架构风格')
    wrapper.unmount()
  })

  it('auto-collapses session sidebar by default on narrower screens or context-driven entry', async () => {
    // 1280px 便携视口下默认折叠以保留宽敞对话空间
    window.innerWidth = 1280
    const narrowWrapper = await mountPage('/tutor')
    await flushPromises()
    expect(narrowWrapper.find('.tutor-sidebar-pane.is-collapsed').exists()).toBe(true)
    await narrowWrapper.get('[data-testid="tutor-expand-sidebar"]').trigger('click')
    expect(narrowWrapper.find('.tutor-sidebar-pane.is-collapsed').exists()).toBe(false)
    narrowWrapper.unmount()

    // 1440px 大屏但带课程/实体上下文跳转时默认折叠聚焦问答
    window.innerWidth = 1440
    const contextWrapper = await mountPage('/tutor?entity=需求分析')
    await flushPromises()
    expect(contextWrapper.find('.tutor-sidebar-pane.is-collapsed').exists()).toBe(true)
    contextWrapper.unmount()
  })

  it('switches between free chat and feynman teach-back panel and prefills entity from query without auto-submitting', async () => {
    const wrapper = await mountPage('/tutor?activity=feynman&courseId=3&entity=数据流图')
    await flushPromises()
    await vi.waitFor(() => {
      expect(wrapper.find('[data-testid="feynman-panel"]').exists()).toBe(true)
    })
    expect(learning.evaluateFeynmanExplanation).not.toHaveBeenCalled()
    expect((wrapper.get('[data-testid="feynman-topic-input"]').element as HTMLInputElement).value).toBe('数据流图')
    expect(wrapper.find('.tutor-mode-selector').exists()).toBe(false)

    // 切换回自由答疑视图并再切回费曼自检保持草稿状态
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('数据流图用于表达系统内部的数据流动与加工转换。')
    await wrapper.get('[data-testid="tutor-activity-chat"]').trigger('click')
    expect(wrapper.find('#question-input').exists()).toBe(true)

    await wrapper.get('[data-testid="tutor-activity-feynman"]').trigger('click')
    expect((wrapper.get('[data-testid="feynman-explanation-input"]').element as HTMLTextAreaElement).value)
      .toBe('数据流图用于表达系统内部的数据流动与加工转换。')
    wrapper.unmount()
  })

  it('switches back to chat when selecting a history session and confirms before deleting', async () => {
    learning.sessions.mockResolvedValueOnce([{ id: 30, title: '需求分析回顾' }])
    learning.sessionMessages.mockResolvedValueOnce([{ id: 1, role: 'USER', content: '什么是需求规格说明书？', mode: 'RANKED' }])
    learning.deleteSession.mockResolvedValueOnce(undefined)

    const wrapper = await mountPage('/tutor?activity=feynman&entity=数据流图')
    await flushPromises()
    await vi.waitFor(() => {
      expect(wrapper.find('[data-testid="feynman-panel"]').exists()).toBe(true)
    })

    await wrapper.get('.tutor-session-select').trigger('click')
    await flushPromises()
    expect(wrapper.find('#question-input').exists()).toBe(true)
    expect(wrapper.find('[data-testid="feynman-panel"]').exists()).toBe(false)

    await wrapper.get('[data-testid="tutor-delete-30"]').trigger('click')
    expect(learning.deleteSession).not.toHaveBeenCalled()
    const confirmBtn = document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement | null
    expect(confirmBtn).not.toBeNull()
    confirmBtn!.click()
    await flushPromises()
    expect(learning.deleteSession).toHaveBeenCalledWith(30)
    wrapper.unmount()
  })

  it('prefills question from route.query.prompt without auto-submitting and opens citation inspector drawer on [k] click', async () => {
    const promptText = '请结合教材第2章讲解加工与外部实体的区别'
    const wrapper = await mountPage(`/tutor?prompt=${encodeURIComponent(promptText)}`)
    await flushPromises()

    expect(learning.streamAsk).not.toHaveBeenCalled()
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toBe(promptText)
    expect(wrapper.find('[data-testid="tutor-citation-drawer"]').exists()).toBe(false)

    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    const citeBtn = wrapper.get('[data-testid="inline-citation-1"]')
    await citeBtn.trigger('click')
    await flushPromises()

    const drawer = wrapper.get('[data-testid="tutor-citation-drawer"]')
    expect(drawer.text()).toContain('引文 [1] 证据详情')
    expect(drawer.text()).toContain('加工')
    expect(drawer.text()).toContain('动宾短语')

    await wrapper.get('[data-testid="tutor-citation-ask"]').trigger('click')
    expect(learning.streamAsk).toHaveBeenCalledTimes(1)
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toContain('加工')

    await wrapper.get('[data-testid="tutor-citation-close"]').trigger('click')
    expect(wrapper.find('[data-testid="tutor-citation-drawer"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('automatically escalates online zero-triple answers via triage without aiFallbackAnswer or RANKED leaks', async () => {
    learning.streamAsk.mockImplementation(async (_question: string, _mode: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('knowledge', { triples: [], hasEvidence: false, knowledgeMatched: false })
      onEvent('delta', { content: '当前内容在课程知识图谱中暂未查询到相关资料，为避免提供未经课程依据验证的信息，系统暂不直接生成解答。' })
      return {
        mode: 'RANKED',
        answer: '当前内容在课程知识图谱中暂未查询到相关资料，为避免提供未经课程依据验证的信息，系统暂不直接生成解答。',
        triples: [],
        hasEvidence: false,
        knowledgeMatched: false,
        prompt: '[GROUNDED_ANSWER_V3] hidden constraint',
      }
    })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('领域事件与集成事件的区别？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.triageUnresolvedQuestion).toHaveBeenCalledTimes(1)
    const sentPayload = learning.triageUnresolvedQuestion.mock.calls[0][0]
    expect(sentPayload).toEqual(expect.objectContaining({
      questionText: '领域事件与集成事件的区别？',
      sessionId: 1,
    }))
    expect(sentPayload).not.toHaveProperty('aiFallbackAnswer')
    expect(wrapper.get('[data-testid="tutor-escalation-queued"]').text()).toContain('已自动转交任课教师解答')
    expect(wrapper.text()).not.toContain('GROUNDED_ANSWER_V3')
    expect(wrapper.text()).not.toContain('RANKED')
    wrapper.unmount()
  })

  it('reuses resolved teacher knowledge base answers on zero triples and supports manual escalation', async () => {
    learning.streamAsk.mockResolvedValue({
      mode: 'RANKED',
      answer: '当前内容在课程知识图谱中暂未查询到相关资料，为避免提供未经课程依据验证的信息，系统暂不直接生成解答。',
      triples: [],
      hasEvidence: false,
      knowledgeMatched: false,
    })
    learning.triageUnresolvedQuestion.mockResolvedValueOnce({
      outcome: 'MATCHED_RESOLVED',
      notice: '已在教师答疑知识库中匹配到任课教师的既往解答。',
      ticket: null,
      matchedAnswer: {
        referenceQuestionId: 66,
        matchedQuestionText: '领域事件和集成事件有何区别？',
        teacherReply: '领域事件用于上下文内部解耦，集成事件用于跨上下文集成。',
        teacherName: '张老师',
        knowledgePointHint: '领域建模',
        similarityScore: 0.85,
      },
    })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('领域事件与集成事件该如何选型？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    const matchedBox = wrapper.get('[data-testid="tutor-escalation-matched"]')
    expect(matchedBox.text()).toContain('来自教师答疑知识库')
    expect(matchedBox.text()).toContain('领域事件用于上下文内部解耦')
    expect(learning.submitUnresolvedQuestion).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="tutor-manual-escalate"]').trigger('click')
    await flushPromises()
    expect(learning.submitUnresolvedQuestion).toHaveBeenCalledTimes(1)
    expect(learning.submitUnresolvedQuestion.mock.calls[0][0]).not.toHaveProperty('aiFallbackAnswer')
    expect(wrapper.find('[data-testid="tutor-escalation-queued"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('skips teacher ticket submission for chitchat inputs while preserving manual fallback option', async () => {
    learning.streamAsk.mockResolvedValue({
      mode: 'RANKED',
      answer: '当前内容在课程知识图谱中暂未查询到相关资料，为避免提供未经课程依据验证的信息，系统暂不直接生成解答。',
      triples: [],
      hasEvidence: false,
      knowledgeMatched: false,
    })
    learning.triageUnresolvedQuestion.mockResolvedValueOnce({
      outcome: 'SKIPPED_CHITCHAT',
      notice: '检测到当前输入暂未包含具体的课程问题，未自动提交至教师队列；请补充软件工程概念或章节关键词后再试。',
      ticket: null,
      matchedAnswer: null,
    })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('你好呀')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="tutor-escalation-skipped"]').text()).toContain('未自动提交至教师队列')
    expect(learning.submitUnresolvedQuestion).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('does not escalate when knowledge service is unavailable and stream errors out', async () => {
    learning.streamAsk.mockRejectedValue(new Error('知识图谱检索服务暂不可用 (503 KNOWLEDGE_UNAVAILABLE)'))

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('需求规格说明书的内容？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.triageUnresolvedQuestion).not.toHaveBeenCalled()
    expect(learning.submitUnresolvedQuestion).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('503 KNOWLEDGE_UNAVAILABLE')
    wrapper.unmount()
  })

  it('switches to teacher QA tab, renders resolved teacher reply without conservative AI fallback block, and marks unread item as read', async () => {
    learning.listMyUnresolvedQuestions.mockResolvedValue([
      {
        id: 88,
        studentId: 8,
        questionText: '领域事件和集成事件有何区别？',
        aiFallbackAnswer: '图谱暂未命中。',
        knowledgePointHint: '领域建模',
        status: 'RESOLVED',
        teacherReply: '### 教师解答\n\n领域事件用于限界上下文内解耦，集成事件用于跨上下文发布。',
        repliedByName: '张老师',
        repliedAt: '2026-11-28T01:05:00Z',
        studentRead: false,
        createdAt: '2026-11-28T01:00:00Z',
        updatedAt: '2026-11-28T01:05:00Z',
      },
    ])
    learning.markUnresolvedQuestionRead.mockResolvedValue({
      id: 88,
      studentId: 8,
      questionText: '领域事件和集成事件有何区别？',
      aiFallbackAnswer: '图谱暂未命中。',
      knowledgePointHint: '领域建模',
      status: 'RESOLVED',
      teacherReply: '### 教师解答\n\n领域事件用于限界上下文内解耦，集成事件用于跨上下文发布。',
      repliedByName: '张老师',
      repliedAt: '2026-11-28T01:05:00Z',
      studentRead: true,
      createdAt: '2026-11-28T01:00:00Z',
      updatedAt: '2026-11-28T01:05:00Z',
    })

    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="tutor-teacher-unread-badge"]').text()).toBe('1')
    await wrapper.get('[data-testid="tutor-activity-teacher"]').trigger('click')
    await flushPromises()
    await vi.waitFor(() => {
      expect(wrapper.find('[data-testid="tutor-teacher-qa-panel"]').exists()).toBe(true)
    })

    expect(wrapper.get('[data-testid="tutor-teacher-qa-panel"]').text()).toContain('领域事件用于限界上下文内解耦')
    expect(wrapper.get('[data-testid="tutor-teacher-qa-panel"]').text()).not.toContain('AI 助教当时的保守说明')
    expect(wrapper.get('[data-testid="tutor-teacher-qa-panel"]').text()).not.toContain('图谱暂未命中')
    expect(learning.markUnresolvedQuestionRead).toHaveBeenCalledWith(88)
    wrapper.unmount()
  })

  it('renders frameless 2D character without bottom dock, supports topbar settings modal, and toggles sound beside active reading message', async () => {
    const wrapper = await mountPage()
    await flushPromises()

    // 不再存在固定数字人侧栏区域与角色底部按钮栏
    expect(wrapper.find('.tutor-avatar-pane').exists()).toBe(false)
    expect(document.body.querySelector('[data-testid="tutor-avatar-stage"]')).not.toBeNull()
    expect(document.body.querySelector('.avatar-orb-dock')).toBeNull()

    const topVoiceBtn = wrapper.get('[data-testid="tutor-topbar-autospeak"]')
    expect(topVoiceBtn.text()).toContain('自动朗读')

    // 点击顶部「更多 -> 数字人设置」打开设置弹窗（无 3D 选项，可修改昵称与显示开关）
    await wrapper.get('[data-testid="tutor-topbar-more-btn"]').trigger('click')
    await flushPromises()
    const settingsBtn = wrapper.find('[data-testid="tutor-topbar-avatar-settings"]')
    expect(settingsBtn.exists()).toBe(true)
    await settingsBtn.trigger('click')
    await flushPromises()
    const settingsModal = document.body.querySelector('[data-testid="avatar-settings-modal"]')
    expect(settingsModal).not.toBeNull()
    expect(document.body.querySelector('[data-testid="avatar-setting-import-vrm"]')).toBeNull()

    const nicknameInput = document.body.querySelector('[data-testid="avatar-setting-nickname"]') as HTMLInputElement
    nicknameInput.value = '软件工程小助手'
    nicknameInput.dispatchEvent(new Event('input'))
    await flushPromises()
    expect(localStorage.getItem('slp-tutor-avatar-prefs')).toContain('软件工程小助手')

    // 通过设置开关隐藏数字人后再通过顶栏按钮唤出
    ;(document.body.querySelector('[data-testid="avatar-setting-visible"]') as HTMLButtonElement).click()
    await flushPromises()
    expect(document.body.querySelector('[data-testid="tutor-avatar-stage"]')).toBeNull()

    ;(document.body.querySelector('[data-testid="avatar-setting-done"]') as HTMLButtonElement).click()
    await flushPromises()

    await wrapper.get('[data-testid="tutor-avatar-open-btn"]').trigger('click')
    await flushPromises()
    expect(document.body.querySelector('[data-testid="tutor-avatar-stage"]')).not.toBeNull()

    // 发送消息期间，流式状态行旁显示声音开关按钮，点击可切换静音/开启声音
    let resolveAsk!: (value: any) => void
    learning.streamAsk.mockImplementationOnce(
      () => new Promise((resolve) => {
        resolveAsk = resolve
      }),
    )
    const composer = wrapper.find('textarea')
    await composer.setValue('什么是数据流图？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    const readingSoundBtn = wrapper.get('[data-testid="tutor-reading-sound-toggle"]')
    expect(readingSoundBtn.text()).toContain('关闭声音')
    await readingSoundBtn.trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="tutor-reading-sound-toggle"]').text()).toContain('开启声音')

    resolveAsk({ mode: 'RANKED', answer: '数据流图描述系统数据流动。', triples: [] })
    await flushPromises()
    wrapper.unmount()
  })

  it('supports uploading multi-type files, sending together with prompt, displaying user attachment chips, and skipping escalation', async () => {
    learning.parseTutorFiles.mockResolvedValueOnce([
      {
        id: 'att-word-99',
        name: '实验报告模板——计算机组成原理.docx',
        extension: 'docx',
        category: 'word',
        mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        sizeBytes: 20480,
        charCount: 420,
        truncated: false,
        summaryHint: 'Word 文档 · 420 字',
        extractedText: '实验目的：掌握运算器ALU与总线数据通路设计。',
        imageDataUrl: null,
      },
    ])
    learning.streamAsk.mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('delta', { content: '该实验报告模板核心围绕 ALU 运算器与总线数据通路展开。' })
      return {
        mode: 'RANKED',
        answer: '该实验报告模板核心围绕 ALU 运算器与总线数据通路展开。',
        triples: [],
      }
    })

    const wrapper = await mountPage()
    await flushPromises()

    const fileInput = wrapper.get('[data-testid="tutor-file-input"]').element as HTMLInputElement
    const sampleFile = new File(['dummy docx'], '实验报告模板——计算机组成原理.docx', {
      type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    })
    Object.defineProperty(fileInput, 'files', { value: [sampleFile], configurable: true })
    await wrapper.get('[data-testid="tutor-file-input"]').trigger('change')
    await flushPromises()

    expect(learning.parseTutorFiles).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="tutor-attachment-strip"]').text()).toContain('实验报告模板——计算机组成原理.docx')

    await wrapper.get('#question-input').setValue('请总结实验要求与重点')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).toHaveBeenCalledWith(
      '请总结实验要求与重点',
      'RANKED',
      expect.any(Function),
      expect.any(AbortSignal),
      expect.objectContaining({
        attachments: [
          expect.objectContaining({
            id: 'att-word-99',
            name: '实验报告模板——计算机组成原理.docx',
            extractedText: '实验目的：掌握运算器ALU与总线数据通路设计。',
          }),
        ],
      }),
    )
    expect(wrapper.get('[data-testid="tutor-user-attachments"]').text()).toContain('实验报告模板——计算机组成原理.docx')
    expect(wrapper.text()).toContain('该实验报告模板核心围绕 ALU 运算器与总线数据通路展开。')
    expect(learning.triageUnresolvedQuestion).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="tutor-attachment-strip"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('toggles Socratic mode mutually exclusively with step-hint and persists SSE agent trace', async () => {
    const traceSteps = [
      {
        id: 'agent-coord-1',
        kind: 'agent',
        agentName: 'TutorCoordinator',
        phase: 'completed',
        status: 'success',
        summary: '智能体协作与查证已完成',
        durationMs: 360,
      },
      {
        id: 'tool-leaf-1',
        kind: 'tool',
        agentName: 'LearnerContextAnalyst',
        toolName: 'get_student_mastery_map',
        phase: 'completed',
        status: 'success',
        summary: '读取知识点时间衰减掌握度（完成）',
        durationMs: 42,
      },
    ]
    learning.streamAsk.mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('status', { stage: 'orchestrating' })
      onEvent('agent_step', { stepId: 'agent-coord-1', kind: 'agent', agentName: 'TutorCoordinator', phase: 'reasoning', status: 'running', summary: '正在统筹分析' })
      onEvent('tool_call', { callId: 'tool-leaf-1', agentName: 'LearnerContextAnalyst', toolName: 'get_student_mastery_map', inputSummary: '读取知识点时间衰减掌握度' })
      onEvent('tool_result', { callId: 'tool-leaf-1', agentName: 'LearnerContextAnalyst', toolName: 'get_student_mastery_map', status: 'SUCCESS', outputSummary: '读取知识点时间衰减掌握度（完成）', durationMs: 42 })
      onEvent('agent_step', { stepId: 'agent-coord-1', kind: 'agent', agentName: 'TutorCoordinator', phase: 'completed', status: 'success', summary: '智能体协作与查证已完成', durationMs: 360 })
      onEvent('knowledge', { triples: [{ subject: '软件测试', predicate: '包含', object: '等价类划分' }], hasEvidence: true, knowledgeMatched: true })
      onEvent('delta', { content: '建议先思考等价类划分的边界条件[1]？' })
      return {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        socraticMode: true,
        answer: '建议先思考等价类划分的边界条件[1]？',
        triples: [{ subject: '软件测试', predicate: '包含', object: '等价类划分' }],
        agentTrace: traceSteps,
      }
    })

    const wrapper = await mountPage()
    await flushPromises()

    const hintBtn = wrapper.get('[data-testid="tutor-hint-toggle"]')
    const socraticBtn = wrapper.get('[data-testid="tutor-socratic-switch"]')
    await hintBtn.trigger('click')
    expect(hintBtn.attributes('aria-checked')).toBe('true')
    await socraticBtn.trigger('click')
    expect(socraticBtn.attributes('aria-checked')).toBe('true')
    expect(hintBtn.attributes('aria-checked')).toBe('false')

    await wrapper.get('#question-input').setValue('软件测试怎么划分子集？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).toHaveBeenCalledWith(
      '软件测试怎么划分子集？',
      'RANKED',
      expect.any(Function),
      expect.any(AbortSignal),
      expect.objectContaining({
        sessionId: '1',
        socraticMode: true,
      }),
    )
    expect(learning.saveMessage).toHaveBeenLastCalledWith(
      1,
      expect.objectContaining({
        role: 'ASSISTANT',
        metadata: expect.objectContaining({
          results: [
            expect.objectContaining({
              socraticMode: true,
              agentTrace: traceSteps,
            }),
          ],
        }),
      }),
    )
    const traceEl = wrapper.get('[data-testid="tutor-agent-trace"]')
    expect((traceEl.element as HTMLDetailsElement).open).toBe(false)
    expect(traceEl.text()).toContain('智能体协作轨迹 · 2 步')
    expect(traceEl.text()).toContain('苏格拉底引导')
    wrapper.unmount()
  })

  it('renders HITL proposal cards from SSE, handles approve/reject decisions, and clears HITL state on session:changed', async () => {
    const noteProposal = {
      proposalId: 'prop-sse-1',
      sessionId: '1',
      actionType: 'CREATE_LEARNING_NOTE' as const,
      actionLabel: '保存学习笔记',
      toolName: 'propose_create_learning_note',
      status: 'PENDING' as const,
      title: '沉淀「内聚度」概念辨析笔记',
      summary: '整理功能内聚与逻辑内聚的区分依据',
      payload: {
        knowledgePointName: '内聚度',
        title: '模块内聚度辨析',
        content: '功能内聚是模块内部联系最紧密的形态。',
      },
      editableFields: ['title', 'content'],
      targetPath: '/notes',
      remainingSeconds: 840,
      createdAt: '2026-12-15T00:00:00Z',
      expiresAt: '2026-12-15T00:15:00Z',
    }
    const planProposal = {
      proposalId: 'prop-done-2',
      sessionId: '1',
      actionType: 'ADD_STUDY_PLAN_ITEM' as const,
      actionLabel: '追加学习计划',
      toolName: 'propose_add_study_plan_item',
      status: 'PENDING' as const,
      title: '追加「内聚度」巩固计划',
      summary: '建议安排 15 分钟专项练习',
      payload: {
        knowledgePointName: '内聚度',
        taskType: 'PRACTICE',
        minutes: 15,
        reason: '巩固模块独立性判断',
      },
      editableFields: ['minutes', 'reason'],
      targetPath: '/study-plan',
      remainingSeconds: 840,
      createdAt: '2026-12-15T00:00:00Z',
      expiresAt: '2026-12-15T00:15:00Z',
    }
    learning.streamAsk.mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('knowledge', { triples: [{ subject: '内聚度', predicate: '理想形态', object: '功能内聚' }], hasEvidence: true, knowledgeMatched: true })
      onEvent('hitl_proposal', noteProposal)
      onEvent('delta', { content: '模块设计应追求高内聚、低耦合[1]。' })
      return {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '模块设计应追求高内聚、低耦合[1]。',
        triples: [{ subject: '内聚度', predicate: '理想形态', object: '功能内聚' }],
        hitlProposals: [noteProposal, planProposal],
      }
    })
    learning.approveHitlProposal.mockResolvedValueOnce({
      executed: true,
      message: '已保存学习笔记',
      proposal: {
        ...noteProposal,
        status: 'APPROVED',
        resultSummary: '已保存到学习笔记（ID #301）',
      },
    })
    learning.rejectHitlProposal.mockResolvedValueOnce({
      executed: false,
      message: '已记录暂不执行',
      proposal: {
        ...planProposal,
        status: 'REJECTED',
      },
    })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('内聚度有哪些划分原则？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    const noteCard = wrapper.get('[data-testid="hitl-proposal-card-prop-sse-1"]')
    const planCard = wrapper.get('[data-testid="hitl-proposal-card-prop-done-2"]')
    expect(noteCard.text()).toContain('待你确认')
    expect(planCard.text()).toContain('待你确认')

    await noteCard.get('[data-testid="hitl-edit-toggle"]').trigger('click')
    await noteCard.get('[data-testid="hitl-edit-title"]').setValue('模块内聚度修订版')
    await noteCard.get('[data-testid="hitl-approve-btn"]').trigger('click')
    await flushPromises()

    expect(learning.approveHitlProposal).toHaveBeenCalledWith('prop-sse-1', {
      overrides: {
        title: '模块内聚度修订版',
        content: '功能内聚是模块内部联系最紧密的形态。',
      },
    })
    expect(noteCard.get('[data-testid="hitl-proposal-status"]').text()).toBe('已确认执行')
    expect(noteCard.get('[data-testid="hitl-approved-outcome"]').text()).toContain('已保存到学习笔记（ID #301）')

    await planCard.get('[data-testid="hitl-reject-btn"]').trigger('click')
    await flushPromises()
    expect(learning.rejectHitlProposal).toHaveBeenCalledWith('prop-done-2', undefined)
    expect(planCard.get('[data-testid="hitl-proposal-status"]').text()).toBe('已拒绝')

    await noteCard.get('[data-testid="hitl-open-target"]').trigger('click')
    await flushPromises()

    // session:changed 应彻底清除当前对话消息与 HITL 提案状态，防止跨账号残留
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-hitl-stack"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="hitl-error-message"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('updates workspace drawer from SSE events, keeps single right drawer exclusive, saves notes, and clears on session:changed', async () => {
    const wsSnapshot = {
      sessionId: '1',
      totalBytes: 256,
      fileCount: 1,
      maxFiles: 10,
      maxSessionBytes: 1048576,
      files: [
        {
          filename: '需求分析讲义.md',
          extension: '.md',
          sizeBytes: 256,
          revision: 2,
          summary: '补充边界条件验证要点',
          content: '### 需求分析\n- 明确系统边界与验收准则 [1]',
          lastDiffPreview: '--- previous\n+++ current\n@@ -2,1 +2,2 @@\n+ - 明确系统边界与验收准则',
          addedLines: 1,
          removedLines: 0,
          revisions: [
            {
              revision: 2,
              action: 'PATCHED',
              summary: '补充边界条件验证要点',
              diffPreview: '+ - 明确系统边界与验收准则',
              addedLines: 1,
              removedLines: 0,
              updatedAt: '2026-12-15T09:00:00Z',
            },
          ],
          updatedAt: '2026-12-15T09:00:00Z',
        },
      ],
    }
    learning.knowledgePoints.mockResolvedValue([
      { id: 11, courseId: 3, chapterId: 1, name: '需求分析', graphEntity: '需求分析', mastery: 52, sortOrder: 1 },
    ])
    learning.listWorkspaceFiles.mockResolvedValue(wsSnapshot)
    learning.saveMessage.mockResolvedValue({ id: 201, role: 'ASSISTANT', content: 'done', mode: 'RANKED' })
    const fanoutSteps = [
      {
        id: 'fanout-x-LearnerContextAnalyst',
        kind: 'agent',
        agentName: 'LearnerContextAnalyst',
        toolName: 'call_learner_context_analyst',
        phase: 'parallel_completed',
        status: 'success',
        summary: '并行学情诊断（完成）',
        durationMs: 110,
        executionMode: 'PARALLEL_FANOUT',
        parallelGroupId: 'fanout-x',
        wallClockMs: 145,
      },
      {
        id: 'fanout-x-GraphEvidenceCoach',
        kind: 'agent',
        agentName: 'GraphEvidenceCoach',
        toolName: 'call_graph_evidence_coach',
        phase: 'parallel_completed',
        status: 'success',
        summary: '并行图谱核查（完成）',
        durationMs: 145,
        executionMode: 'PARALLEL_FANOUT',
        parallelGroupId: 'fanout-x',
        wallClockMs: 145,
      },
    ]
    learning.streamAsk.mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('agent_step', fanoutSteps[0])
      onEvent('agent_step', fanoutSteps[1])
      onEvent('workspace_file_updated', {
        sessionId: '1',
        filename: '需求分析讲义.md',
        action: 'PATCHED',
        revision: 2,
        sizeBytes: 256,
        summary: '补充边界条件验证要点',
        diffPreview: '+ - 明确系统边界与验收准则',
        addedLines: 1,
        removedLines: 0,
        updatedAt: '2026-12-15T09:00:00Z',
      })
      onEvent('delta', { content: '已为你并行诊断学情并更新《需求分析讲义.md》。' })
      return {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '已为你并行诊断学情并更新《需求分析讲义.md》。',
        triples: [{ subject: '需求分析', predicate: '产出', object: '需求规格说明书' }],
        agentTrace: fanoutSteps,
      }
    })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('结合我的薄弱点分析需求分析知识图谱并生成复习讲义')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="tutor-trace-parallel-badge"]').text()).toContain('并行查证')
    expect(wrapper.get('[data-testid="tutor-workspace-badge"]').text()).toBe('1')

    await wrapper.get('[data-testid="tutor-workspace-toggle"]').trigger('click')
    await flushPromises()
    await vi.waitFor(() => {
      expect(wrapper.find('[data-testid="tutor-workspace-drawer"]').exists()).toBe(true)
    })
    expect(wrapper.get('[data-testid="tutor-workspace-drawer"]').isVisible()).toBe(true)
    expect(wrapper.get('[data-testid="tutor-workspace-backdrop"]').isVisible()).toBe(true)
    expect(wrapper.get('.tutor-workspace').classes()).not.toContain('is-workspace-open')
    expect((wrapper.get('.tutor-workspace').element as HTMLElement).style.getPropertyValue('--ws-reserve-px')).toBe('')
    expect(wrapper.find('[data-testid="tutor-citation-drawer"]').exists()).toBe(false)

    await wrapper.get('[data-testid="tutor-workspace-save-note-toggle"]').trigger('click')
    await wrapper.get('[data-testid="tutor-workspace-save-note-submit"]').trigger('click')
    await flushPromises()
    expect(learning.saveWorkspaceFileToNote).toHaveBeenCalledWith(
      '1',
      '需求分析讲义.md',
      expect.objectContaining({ courseId: 3, knowledgePointId: 11 }),
    )
    expect(wrapper.get('[data-testid="tutor-workspace-note-success"]').text()).toContain('已保存个人笔记')

    // 点击遮罩层关闭推拉抽屉，再次打开后登出同样清空
    await wrapper.get('[data-testid="tutor-workspace-backdrop"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-workspace-drawer"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="tutor-workspace-backdrop"]').exists()).toBe(false)

    await wrapper.get('[data-testid="tutor-workspace-toggle"]').trigger('click')
    await flushPromises()
    await vi.waitFor(() => {
      expect(wrapper.find('[data-testid="tutor-workspace-drawer"]').exists()).toBe(true)
    })
    expect(wrapper.get('[data-testid="tutor-workspace-drawer"]').isVisible()).toBe(true)

    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-workspace-drawer"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="tutor-workspace-backdrop"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="tutor-workspace-badge"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('handles slash /plan intent routing, live Plan-and-Execute progress, local directory attach, HITL diff write, and session cleanup', async () => {
    const writtenChunks: string[] = []
    const localFileHandle = {
      kind: 'file' as const,
      name: '需求笔记.md',
      async getFile() {
        return {
          name: '需求笔记.md',
          size: 36,
          lastModified: 1700000000000,
          async text() {
            return '# 需求分析原版\n- 待完善条目'
          },
        } as unknown as File
      },
      async createWritable() {
        return {
          async write(data: string | Blob | ArrayBuffer | ArrayBufferView) {
            writtenChunks.push(typeof data === 'string' ? data : '')
          },
          async close() {},
        }
      },
    }
    const targetWriteHandle = {
      kind: 'file' as const,
      name: '复习计划.md',
      async getFile() {
        return { name: '复习计划.md', size: 0, lastModified: 0, async text() { return '' } } as unknown as File
      },
      async createWritable() {
        return {
          async write(data: string | Blob | ArrayBuffer | ArrayBufferView) {
            writtenChunks.push(typeof data === 'string' ? data : '')
          },
          async close() {},
        }
      },
    }
    const fakeDirHandle = {
      kind: 'directory' as const,
      name: '软工复习目录',
      async *entries() {
        yield ['需求笔记.md', localFileHandle] as [string, typeof localFileHandle]
      },
      async getFileHandle(name: string) {
        return name === '需求笔记.md' ? localFileHandle : targetWriteHandle
      },
      async queryPermission() {
        return 'granted' as const
      },
    }
    ;(window as unknown as { showDirectoryPicker?: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDirHandle)

    learning.listWorkspaceFiles.mockResolvedValue({
      sessionId: '1',
      totalBytes: 64,
      fileCount: 1,
      maxFiles: 10,
      maxSessionBytes: 1048576,
      files: [
        {
          filename: '复习计划.md',
          extension: '.md',
          content: '# 三日复习计划\n- 第一天：需求分析',
          sizeBytes: 64,
          revision: 1,
          summary: '生成三日复习计划',
          addedLines: 2,
          removedLines: 0,
          revisions: [{ revision: 1, action: 'CREATED', summary: '初始创建', diff: '+ # 三日复习计划', addedLines: 2, removedLines: 0, updatedAt: '2026-12-17T08:00:00Z' }],
          updatedAt: '2026-12-17T08:00:00Z',
        },
      ],
    })
    learning.saveMessage.mockResolvedValue({ id: 301, role: 'ASSISTANT', content: 'done', mode: 'RANKED' })
    learning.streamAsk.mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
      onEvent('intent_routed', {
        intent: 'DIAGNOSIS_AND_PLAN',
        label: '学情诊断与学习规划',
        source: 'EXPLICIT',
        confidence: 0.99,
        reason: "显式命中 '/' 指令",
        activeToolGroups: ['LEARNER_CONTEXT', 'GRAPH_EVIDENCE'],
        prunedToolCount: 8,
        totalToolCount: 10,
        parallelFanout: true,
        requiresPlan: true,
      })
      onEvent('plan_created', {
        planId: 'plan-live-1',
        goal: '结合本机笔记制定需求分析复习计划',
        strategy: 'PLAN_AND_EXECUTE',
        plannerSource: 'TEMPLATE',
        status: 'RUNNING',
        steps: [
          { stepId: 'p1', order: 1, title: '并行诊断与图谱检索', targetGroup: 'FANOUT_DUAL', status: 'RUNNING' },
          { stepId: 'p2', order: 2, title: '整理学习计划回答', targetGroup: 'SYNTHESIZE', status: 'PENDING' },
        ],
      })
      onEvent('plan_step_updated', {
        planId: 'plan-live-1',
        stepId: 'p1',
        order: 1,
        status: 'COMPLETED',
        durationMs: 160,
        summary: '识别薄弱点：数据流图',
      })
      onEvent('workspace_file_updated', {
        sessionId: '1',
        filename: '复习计划.md',
        action: 'CREATED',
        revision: 1,
        sizeBytes: 64,
        summary: '生成三日复习计划',
        addedLines: 2,
        removedLines: 0,
        updatedAt: '2026-12-17T08:00:00Z',
      })
      onEvent('delta', { content: '已为你制定需求分析复习计划。' })
      return {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '已为你制定需求分析复习计划。',
        triples: [{ subject: '需求分析', predicate: '包含', object: '数据流图' }],
        intentRoute: {
          intent: 'DIAGNOSIS_AND_PLAN',
          label: '学情诊断与学习规划',
          source: 'EXPLICIT',
          confidence: 0.99,
          reason: "显式命中 '/' 指令",
          activeToolGroups: ['LEARNER_CONTEXT', 'GRAPH_EVIDENCE'],
          prunedToolCount: 8,
          totalToolCount: 10,
          parallelFanout: true,
          requiresPlan: true,
        },
        executionPlan: {
          planId: 'plan-live-1',
          goal: '结合本机笔记制定需求分析复习计划',
          strategy: 'PLAN_AND_EXECUTE',
          plannerSource: 'TEMPLATE',
          status: 'COMPLETED',
          totalDurationMs: 420,
          steps: [
            { stepId: 'p1', order: 1, title: '并行诊断与图谱检索', targetGroup: 'FANOUT_DUAL', status: 'COMPLETED', durationMs: 160 },
            { stepId: 'p2', order: 2, title: '整理学习计划回答', targetGroup: 'SYNTHESIZE', status: 'COMPLETED', durationMs: 220 },
          ],
        },
      }
    })

    const wrapper = await mountPage()
    await flushPromises()

    // 打开产物工作区挂载本机目录并引用文件到提问
    await wrapper.get('[data-testid="tutor-workspace-toggle"]').trigger('click')
    await flushPromises()
    await vi.waitFor(() => {
      expect(wrapper.find('[data-testid="tutor-local-dir-mount"]').exists()).toBe(true)
    })
    await wrapper.get('[data-testid="tutor-local-dir-mount"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="tutor-local-dir-name"]').text()).toBe('软工复习目录')

    await wrapper.get('[data-testid="tutor-local-chip-需求笔记.md"]').trigger('click')
    await vi.waitFor(() => {
      expect(wrapper.get('[data-testid="tutor-local-file-pill"]').text()).toContain('需求笔记.md')
    })

    // 输入 /plan 选择指令后发送提问
    await wrapper.get('#question-input').setValue('/plan')
    await wrapper.get('[data-testid="tutor-slash-option-plan"]').trigger('mousedown')
    await wrapper.get('#question-input').setValue('结合这份笔记给我出复习计划')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).toHaveBeenCalledWith(
      '结合这份笔记给我出复习计划',
      'RANKED',
      expect.any(Function),
      expect.any(AbortSignal),
      expect.objectContaining({
        intentHint: 'plan',
        localFiles: [expect.objectContaining({ filename: '需求笔记.md' })],
      }),
    )
    expect(wrapper.get('[data-testid="tutor-trace-intent-badge"]').text()).toContain('学情诊断与学习规划')
    expect(wrapper.get('[data-testid="tutor-execution-plan-count"]').text()).toBe('2/2 步')
    expect(wrapper.get('[data-testid="tutor-execution-plan-status"]').text()).toBe('规划已完成')

    // 预览本地 Diff 并人工确认写入本机硬盘
    await wrapper.get('[data-testid="tutor-workspace-preview-local-write"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="tutor-local-diff-card"]').text()).toContain('复习计划.md')
    expect(writtenChunks).toHaveLength(0)

    await wrapper.get('[data-testid="tutor-local-write-confirm"]').trigger('click')
    await flushPromises()
    expect(writtenChunks).toEqual(['# 三日复习计划\n- 第一天：需求分析'])

    // 切号事件清空本机目录状态
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    delete (window as unknown as { showDirectoryPicker?: unknown }).showDirectoryPicker
    wrapper.unmount()
  })

  it('supports mid-run steering, step checkpoint resume, 429 Retry-After error notice, and cross-session cleanup', async () => {
    let capturedAskSignal: AbortSignal | undefined
    let finishAskStream!: (res: any) => void
    learning.streamAsk.mockImplementationOnce((_q: string, _m: string, onEvent: (name: string, payload: any) => void, signal?: AbortSignal) => {
      capturedAskSignal = signal
      onEvent('loop_state', {
        runId: 'run_live_99',
        stepIndex: 1,
        fromState: 'CREATED',
        toState: 'REASONING',
        summary: '开始第 1 步推理',
        checkpointSaved: false,
      })
      onEvent('loop_state', {
        runId: 'run_live_99',
        stepIndex: 1,
        fromState: 'REASONING',
        toState: 'OBSERVING',
        summary: '完成图谱证据检索',
        checkpointSaved: true,
        durationMs: 120,
      })
      onEvent('delta', { content: '阶段一：已查证基础概念。' })
      return new Promise((resolve, reject) => {
        finishAskStream = resolve
        signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')))
      })
    })
    learning.steerAgentRun.mockResolvedValue({
      runId: 'run_live_99',
      steerSeq: 1,
      action: 'APPEND',
      accepted: true,
      appliedImmediately: false,
      message: '已收到补充要求（序号 #1）',
      timestamp: '2026-12-18T10:00:00Z',
    })
    learning.fetchRunCheckpoints.mockResolvedValue({
      runId: 'run_live_99',
      sessionId: '1',
      currentState: 'PAUSED_FOR_STEER',
      stopReason: 'USER_STEER_ABORT',
      resumable: true,
      checkpoints: [
        {
          stepIndex: 1,
          loopState: 'OBSERVING',
          summary: '完成图谱证据检索',
          tokenEstimate: 300,
          durationMs: 120,
          hasAgentStateSnapshot: true,
          timestamp: '2026-12-18T10:00:00Z',
        },
        {
          stepIndex: 2,
          loopState: 'PAUSED_FOR_STEER',
          stopReason: 'USER_STEER_ABORT',
          summary: '学生中途主动暂停',
          tokenEstimate: 340,
          durationMs: 160,
          hasAgentStateSnapshot: true,
          timestamp: '2026-12-18T10:00:02Z',
        },
      ],
    })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('详细对比白盒测试与黑盒测试')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    // 流式期间暴露 Steering 控制条并支持 APPEND 指令
    const steerBar = wrapper.get('[data-testid="tutor-steer-bar"]')
    expect(steerBar.text()).toContain('结果观测')
    await wrapper.get('[data-testid="tutor-steer-input"]').setValue('改用 Markdown 对比表')
    await wrapper.get('[data-testid="tutor-steer-append"]').trigger('click')
    await flushPromises()
    expect(learning.steerAgentRun).toHaveBeenCalledWith('run_live_99', {
      action: 'APPEND',
      instruction: '改用 Markdown 对比表',
    })
    expect(wrapper.get('[data-testid="tutor-steer-feedback"]').text()).toContain('已收到补充要求')

    // 触发 ABORT 暂停后响应为可断点续跑的 PAUSED_FOR_STEER 终态
    await wrapper.get('[data-testid="tutor-steer-abort"]').trigger('click')
    await flushPromises()
    expect(learning.steerAgentRun).toHaveBeenLastCalledWith('run_live_99', { action: 'ABORT' })

    finishAskStream({
      mode: 'RANKED',
      engine: 'agentscope-v3',
      answer: '已响应暂停，保留阶段一结论。',
      triples: [],
      runId: 'run_live_99',
      finalLoopState: 'PAUSED_FOR_STEER',
      stopReason: 'USER_STEER_ABORT',
      checkpointCount: 2,
      resumable: true,
    })
    await flushPromises()

    // 暂停保留快照态不会误触发 V19 教师答疑工单，并显示续跑条与停止徽章
    expect(learning.triageUnresolvedQuestion).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="tutor-trace-stop-badge"]').text()).toContain('人工干预暂停')
    const resumeBar = wrapper.get('[data-testid="tutor-resume-bar"]')
    expect(resumeBar.text()).toContain('从第 2 步继续执行')

    // 展开轨迹按需加载完整步级快照
    await wrapper.get('[data-testid="tutor-agent-trace"] summary').trigger('click')
    await flushPromises()
    expect(learning.fetchRunCheckpoints).toHaveBeenCalledWith('run_live_99')
    expect(wrapper.findAll('[data-testid="tutor-trace-checkpoint-item"]')).toHaveLength(2)

    // 先验证 429 Retry-After 错误诚实反馈，再验证成功断点续跑收敛
    learning.resumeAgentRunStream.mockRejectedValueOnce(new Error('交互问答队列繁忙（建议 3 秒后重试）'))
    await wrapper.get('[data-testid="tutor-resume-input"]').setValue('补充复杂度表格')
    await wrapper.get('[data-testid="tutor-resume-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="tutor-resume-error"]').text()).toContain('建议 3 秒后重试')

    learning.resumeAgentRunStream.mockImplementationOnce(async (_id: string, _req: any, onEvent: (name: string, payload: any) => void) => {
      onEvent('loop_state', {
        runId: 'run_live_99',
        stepIndex: 3,
        fromState: 'PAUSED_FOR_STEER',
        toState: 'CONVERGED',
        stopReason: 'FINAL_ANSWER',
        checkpointSaved: false,
      })
      onEvent('delta', { content: '黑盒侧重外部接口，白盒侧重内部路径覆盖。' })
      return {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '黑盒侧重外部接口，白盒侧重内部路径覆盖。',
        triples: [{ subject: '黑盒测试', predicate: '关注', object: '外部功能' }],
        runId: 'run_live_99',
        finalLoopState: 'CONVERGED',
        stopReason: 'FINAL_ANSWER',
        checkpointCount: 2,
        resumable: false,
      }
    })
    await wrapper.get('[data-testid="tutor-resume-btn"]').trigger('click')
    await flushPromises()

    expect(learning.resumeAgentRunStream).toHaveBeenLastCalledWith(
      'run_live_99',
      { fromStepIndex: 2, extraInstruction: '补充复杂度表格' },
      expect.any(Function),
      expect.any(AbortSignal),
    )
    expect(wrapper.text()).toContain('黑盒侧重外部接口，白盒侧重内部路径覆盖。')
    expect(wrapper.find('[data-testid="tutor-resume-bar"]').exists()).toBe(false)

    // session:changed 时立即中断活跃流式连接并清零运行态
    learning.streamAsk.mockImplementationOnce((_q: string, _m: string, onEvent: (n: string, p: any) => void, signal?: AbortSignal) => {
      capturedAskSignal = signal
      onEvent('loop_state', { runId: 'run_abort_on_logout', stepIndex: 1, toState: 'REASONING' })
      return new Promise((_res, rej) => {
        signal?.addEventListener('abort', () => rej(new DOMException('Aborted', 'AbortError')))
      })
    })
    await wrapper.get('#question-input').setValue('新会话测试问题')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-steer-bar"]').exists()).toBe(true)

    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(capturedAskSignal?.aborted).toBe(true)
    expect(wrapper.find('[data-testid="tutor-steer-bar"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('parses faithfulness_audited SSE and scaffold adaptation fields without flicker and reruns on revise-by-evidence', async () => {
    const auditPayload = {
      riskLevel: 'CONTRADICTION_ALERT',
      symbolicEntailment: 0.5,
      contradictionRate: 0.5,
      netFidelity: 0.0,
      tripleCoverage: 1.0,
      qualifierPreservation: 0.5,
      totalClaims: 2,
      supportedClaims: 1,
      partialClaims: 0,
      unsupportedClaims: 0,
      contradictedClaims: 1,
      warningSummaries: ['存在方向反转'],
      claimVerdicts: [
        {
          claimIndex: 0,
          claimText: '快速排序先修于冒泡排序。',
          status: 'CONTRADICTED',
          citedIndices: [1],
          matchedTripleIndex: 1,
          issueFlags: ['DIRECTION_INVERSION'],
          reason: '方向与图谱相反',
        },
      ],
    }
    learning.streamAsk
      .mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
        onEvent('scaffold_state', {
          stage: 'ADJUSTING',
          stageLabel: '元认知调整',
          automationBiasGuarded: false,
          stallCount: 1,
          completedCycles: 0,
          summary: '分段降载引导',
          adaptationMode: 'LOAD_REDUCED_CHUNKED',
          learnerSignalBasis: '基于个人规则掌握度(42%)与近期较高主观负荷自评',
        })
        onEvent('delta', { content: '快速排序先修于冒泡排序。' })
        onEvent('faithfulness_audited', auditPayload)
        return {
          mode: 'RANKED',
          engine: 'agentscope-v3',
          answer: '快速排序先修于冒泡排序。',
          triples: [{ subject: '冒泡排序', predicate: '先修于', object: '快速排序' }],
        }
      })
      .mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
        onEvent('delta', { content: '已核查：冒泡排序先修于快速排序。' })
        return {
          mode: 'RANKED',
          engine: 'agentscope-v3',
          answer: '已核查：冒泡排序先修于快速排序。',
          triples: [{ subject: '冒泡排序', predicate: '先修于', object: '快速排序' }],
        }
      })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('冒泡排序和快速排序谁先学？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="tutor-scaffold-adaptation-pill"]').text()).toBe('分段降载')
    expect(wrapper.get('[data-testid="tutor-scaffold-signal-basis"]').text()).toContain('42%')
    const fCard = wrapper.get('[data-testid="tutor-faithfulness-card"]')
    expect(fCard.text()).toContain('存在证据冲突')

    await fCard.find('summary').trigger('click')
    await wrapper.get('[data-testid="tutor-faithfulness-revise-btn"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).toHaveBeenCalledTimes(2)
    expect(learning.streamAsk.mock.calls[1][0]).toContain('请严格对照检索到的课程知识图谱三元组重新核查并修订回答')
    expect(learning.streamAsk.mock.calls[1][4]).toMatchObject({ intentHint: 'qa' })
    expect(wrapper.text()).toContain('已核查：冒泡排序先修于快速排序。')
    wrapper.unmount()
  })

  it('dispatches pedagogicalOverride DIRECT_EXPLAIN on bailout click, prefills composer on quick chip, and clears EAPD state on session:changed', async () => {
    learning.streamAsk
      .mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
        onEvent('scaffold_state', {
          stage: 'MONITORING',
          stageLabel: '元认知监控',
          automationBiasGuarded: false,
          stallCount: 0,
          completedCycles: 0,
          summary: '单点追问第 1/2 轮',
          pedagogicalMove: 'TARGETED_LINK_PROBE',
          pedagogicalMoveLabel: '单关系靶向追问',
          understandingScore: 0.55,
          interactionLoadScore: 0.2,
          probeTurnCount: 1,
          maxProbeTurns: 2,
          targetLinkHint: '「两阶段锁」与关联概念之间的联系',
          quickReplyChips: ['我认为解锁后不能再加锁'],
          canBailoutToExplain: true,
        })
        onEvent('delta', { content: '你认为两阶段锁对解锁与再加锁的顺序有什么规定？' })
        return {
          mode: 'RANKED',
          engine: 'agentscope-v3',
          answer: '你认为两阶段锁对解锁与再加锁的顺序有什么规定？',
          triples: [{ subject: '两阶段锁', predicate: '保证', object: '冲突可串行化' }],
        }
      })
      .mockImplementationOnce(async (_q: string, _m: string, onEvent: (name: string, payload: any) => void) => {
        onEvent('delta', { content: '完整解释：两阶段锁分为扩展加锁阶段与收缩解锁阶段。' })
        return {
          mode: 'RANKED',
          engine: 'agentscope-v3',
          answer: '完整解释：两阶段锁分为扩展加锁阶段与收缩解锁阶段。',
          triples: [{ subject: '两阶段锁', predicate: '保证', object: '冲突可串行化' }],
        }
      })

    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('#question-input').setValue('我知道两阶段锁，怎么保证可串行化？')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="tutor-mixed-initiative-bar"]').exists()).toBe(true)
    await wrapper.get('[data-testid="tutor-quick-reply-chip"]').trigger('click')
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toBe('我认为解锁后不能再加锁')

    await wrapper.get('[data-testid="tutor-bailout-explain-btn"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).toHaveBeenCalledTimes(2)
    expect(learning.streamAsk.mock.calls[1][4]).toMatchObject({ pedagogicalOverride: 'DIRECT_EXPLAIN' })
    expect(wrapper.text()).toContain('完整解释：两阶段锁分为扩展加锁阶段与收缩解锁阶段。')

    await wrapper.get('#question-input').setValue('切换账号前残留输入')
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect((wrapper.get('#question-input').element as HTMLTextAreaElement).value).toBe('')
    wrapper.unmount()
  })

  it('namespaces step-hint sessions per user and clears socratic mode on session:changed', async () => {
    window.localStorage.setItem('slp-user-id', '101')
    window.localStorage.removeItem('slp-tutor-step-hint-sessions:101')
    learning.sessions.mockResolvedValueOnce([{ id: 1, title: '隔离会话' }])
    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.get('.tutor-session-select').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="tutor-hint-toggle"]').trigger('click')
    expect(window.localStorage.getItem('slp-tutor-step-hint-sessions:101')).toContain('"1":true')
    expect(window.localStorage.getItem('slp-tutor-step-hint-sessions')).toBeNull()

    await wrapper.get('[data-testid="tutor-socratic-switch"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-socratic-switch"]').attributes('aria-checked')).toBe('true')

    window.localStorage.setItem('slp-user-id', '202')
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.get('[data-testid="tutor-socratic-switch"]').attributes('aria-checked')).toBe('false')
    window.localStorage.removeItem('slp-user-id')
    window.localStorage.removeItem('slp-tutor-step-hint-sessions:101')
    wrapper.unmount()
  })

  it('loads cross-session episodic misconception memory, supports transparent clear, and resets on session:changed', async () => {
    learning.getEpisodicMemory.mockResolvedValue({
      activeEntries: [
        {
          entryId: 'mem_demo_1',
          subject: '黑盒测试',
          predicate: '依据',
          object: '需求规格说明书',
          tripleKey: '黑盒测试|依据|需求规格说明书',
          knowledgePoint: '软件测试',
          source: 'JOL_ILLUSION',
          sourceLabel: 'JOL 流畅性错觉',
          occurrenceCount: 1,
          verifiedCount: 1,
          targetVerifyCount: 2,
          updatedAt: '2026-12-28T04:00:00Z',
        },
      ],
      totalGraduatedCount: 2,
      updatedAt: '2026-12-28T04:00:00Z',
    })

    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="tutor-memory-badge"]').text()).toBe('1')
    await wrapper.get('[data-testid="tutor-memory-trigger"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-memory-panel"]').text()).toContain('黑盒测试 → 依据 → 需求规格说明书')

    await wrapper.get('[data-testid="tutor-memory-clear-all"]').trigger('click')
    await flushPromises()
    expect(learning.clearEpisodicMemory).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-testid="tutor-memory-badge"]').exists()).toBe(false)

    // Re-populate and verify session:changed clears memory immediately
    learning.getEpisodicMemory.mockResolvedValueOnce({ activeEntries: [], totalGraduatedCount: 0, updatedAt: '' })
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-memory-panel"]').exists()).toBe(false)
    wrapper.unmount()
  })
})
