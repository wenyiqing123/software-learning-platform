import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TutorView from './TutorView.vue'

const learning = vi.hoisted(() => ({
  sessions: vi.fn(),
  tutorHint: vi.fn(),
  streamTutorHint: vi.fn(),
  saveMessage: vi.fn(),
  createSession: vi.fn(),
  sessionMessages: vi.fn(),
  deleteSession: vi.fn(),
  streamAsk: vi.fn(),
  compare: vi.fn(),
}))
vi.mock('../api/client', () => ({ learningApi: learning, apiError: (_e: unknown, fallback: string) => fallback }))

async function mountTutor() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tutor', component: TutorView },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
    ],
  })
  await router.push('/tutor')
  await router.isReady()
  return mount(TutorView, { global: { plugins: [router] } })
}

beforeEach(() => {
  vi.resetAllMocks()
  localStorage.removeItem('slp-tutor-step-hint-sessions')
  learning.sessions.mockResolvedValue([])
  learning.createSession.mockResolvedValue({ id: 1, title: '提示会话' })
  learning.streamTutorHint.mockImplementation(async (_q, _lvl, onEvent) => {
    const result = {
      question: '加工如何命名',
      level: 1,
      content: '思考方向：先定位处理对象和关系。',
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: true,
      source: 'GRAPH_DIRECTION',
    }
    onEvent?.('status', { stage: 'retrieving', level: 1 })
    onEvent?.('evidence', { level: 1, hasEvidence: true, evidence: result.evidence })
    onEvent?.('delta', { content: result.content })
    onEvent?.('done', result)
    return result
  })
  learning.saveMessage.mockImplementation(async (_id: number, payload: any) => ({ id: Date.now(), ...payload }))
})

describe('tutor layered hints', () => {
  it('enables session step-hint toggle and routes submitted questions through hint flow without exposing a prompt', async () => {
    const wrapper = await mountTutor()
    await flushPromises()

    const hintToggle = wrapper.get('[data-testid="tutor-hint-toggle"]')
    await hintToggle.trigger('click')
    expect(hintToggle.attributes('aria-checked')).toBe('true')
    expect(learning.streamTutorHint).not.toHaveBeenCalled()

    await wrapper.get('#question-input').setValue('加工如何命名')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    expect(learning.streamAsk).not.toHaveBeenCalled()
    expect(learning.streamTutorHint).toHaveBeenCalledWith(
      '加工如何命名',
      1,
      expect.any(Function),
      expect.any(AbortSignal),
      [],
      [],
      [],
    )
    expect(wrapper.text()).toContain('分步学习提示 · 第 1 级')
    expect(wrapper.text()).toContain('思考方向')
    // 第 1 级只给思考方向，不提前挂出完整三元组折叠证据避免剧透
    expect(wrapper.find('.evidence-block').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('动宾短语')
    expect(wrapper.text()).toContain('展开第 2 级提示')
    expect(wrapper.text()).not.toContain('查看本次提示词')
    wrapper.unmount()
  })

  it('prevents duplicate level 2 and level 3 hints from being appended once already expanded', async () => {
    let finishL3!: (value: any) => void
    let l3OnEvent!: (name: string, payload: any) => void
    const level1 = {
      question: '加工如何命名',
      level: 1,
      content: '思考方向：先定位处理对象和关系。',
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: true,
      source: 'GRAPH_DIRECTION',
    }
    const level2 = {
      question: '加工如何命名',
      level: 2,
      content: '相关课程证据：加工 — 命名 — 动宾短语',
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: true,
      source: 'GRAPH_EVIDENCE',
    }
    const level3 = {
      question: '加工如何命名',
      level: 3,
      content: [
        '### 核心结论',
        '数据流图中的加工统一采用**动宾短语**命名。',
        '',
        '### 要点解析',
        '- 动词明确表示处理或变换动作。',
        '- 宾语准确指出被处理的数据对象。',
      ].join('\n'),
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: false,
      source: 'GRAPH_GROUNDED_MODEL',
    }
    learning.streamTutorHint
      .mockImplementationOnce(async (_q, _lvl, onEvent) => {
        onEvent?.('done', level1)
        return level1
      })
      .mockImplementationOnce(async (_q, _lvl, onEvent) => {
        onEvent?.('done', level2)
        return level2
      })
      .mockImplementationOnce((_q, _lvl, onEvent) => {
        l3OnEvent = onEvent
        return new Promise((resolve) => {
          finishL3 = resolve
        })
      })

    const wrapper = await mountTutor()
    await flushPromises()

    await wrapper.get('[data-testid="tutor-hint-toggle"]').trigger('click')
    await wrapper.get('#question-input').setValue('加工如何命名')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    // 第 1 级渲染结构化 Markdown 引导卡片
    expect(wrapper.find('[data-testid="hint-level-1-card"]').exists()).toBe(true)

    // 仅存在 1 个“展开第 2 级提示”按钮
    let expandBtns = wrapper.findAll('.tutor-hint-next-row button')
    expect(expandBtns).toHaveLength(1)
    expect(expandBtns[0].text()).toContain('展开第 2 级提示')

    // 点击展开第 2 级后，前序第 2 级触发按钮自动消失，直接渲染结构化三元组证据而不叠放重复折叠面板
    await expandBtns[0].trigger('click')
    await flushPromises()
    expandBtns = wrapper.findAll('.tutor-hint-next-row button')
    expect(expandBtns).toHaveLength(1)
    expect(expandBtns[0].text()).toContain('展开第 3 级提示')
    expect(wrapper.text()).not.toContain('展开第 2 级提示')
    expect(wrapper.text()).toContain('动宾短语')
    expect(wrapper.find('.evidence-block').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('查看本提示依据的')

    // 点击展开第 3 级后，在 done 到来之前就能看到增量流式文字实时上屏
    await expandBtns[0].trigger('click')
    await flushPromises()
    l3OnEvent('status', { stage: 'generating', level: 3 })
    l3OnEvent('evidence', { level: 3, hasEvidence: true, evidence: level3.evidence })
    l3OnEvent('delta', { content: '### 核心结论\n数据流图中的加工' })
    await flushPromises()
    expect(wrapper.get('[data-testid="tutor-hint-stream-prose"]').text()).toContain('数据流图中的加工')

    l3OnEvent('done', level3)
    finishL3(level3)
    await flushPromises()
    expect(wrapper.findAll('.tutor-hint-next-row button')).toHaveLength(0)
    expect(wrapper.text()).not.toContain('展开第 2 级提示')
    expect(wrapper.text()).not.toContain('展开第 3 级提示')
    expect(wrapper.find('.evidence-block').exists()).toBe(false)
    expect(wrapper.text()).toContain('前往图谱')

    const conclusionBox = wrapper.get('[data-testid="hint-level-3-stack"] [data-testid="hint-l3-conclusion"]')
    expect(conclusionBox.text()).toContain('核心结论')
    expect(conclusionBox.text()).toContain('数据流图中的加工统一采用动宾短语命名。')

    const analysisDetails = wrapper.get('[data-testid="hint-level-3-stack"] [data-testid="hint-l3-analysis"]')
    expect((analysisDetails.element as HTMLDetailsElement).open).toBe(false)
    await wrapper.get('[data-testid="hint-l3-analysis-toggle"]').trigger('click')
    await flushPromises()
    expect((analysisDetails.element as HTMLDetailsElement).open).toBe(true)
    expect(wrapper.get('[data-testid="hint-l3-analysis-body"]').text()).toContain('动词明确表示处理或变换动作')

    expect(learning.streamTutorHint).toHaveBeenCalledTimes(3)
    wrapper.unmount()
  })

  it('keeps streaming L3 dual cards visible while saving and inherits live analysis open state', async () => {
    let finishL3!: (value: any) => void
    let l3OnEvent!: (name: string, payload: any) => void
    let resolveSaveL3!: (value: any) => void

    const level1 = {
      question: '加工如何命名',
      level: 1,
      content: '思考方向：先定位处理对象和关系。',
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: true,
      source: 'GRAPH_DIRECTION',
    }
    const level2 = {
      question: '加工如何命名',
      level: 2,
      content: '相关课程证据：加工 — 命名 — 动宾短语',
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: true,
      source: 'GRAPH_EVIDENCE',
    }
    const level3 = {
      question: '加工如何命名',
      level: 3,
      content: [
        '### 核心结论',
        '数据流图中的加工统一采用**动宾短语**命名。',
        '',
        '### 要点解析',
        '- 动词明确表示处理或变换动作。',
        '- 宾语准确指出被处理的数据对象。',
      ].join('\n'),
      hasEvidence: true,
      evidence: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
      nextLevelAvailable: false,
      source: 'GRAPH_GROUNDED_MODEL',
    }

    learning.streamTutorHint
      .mockImplementationOnce(async (_q, _lvl, onEvent) => {
        onEvent?.('done', level1)
        return level1
      })
      .mockImplementationOnce(async (_q, _lvl, onEvent) => {
        onEvent?.('done', level2)
        return level2
      })
      .mockImplementationOnce((_q, _lvl, onEvent) => {
        l3OnEvent = onEvent
        return new Promise((resolve) => {
          finishL3 = resolve
        })
      })

    learning.saveMessage.mockImplementation(async (_id: number, payload: any) => {
      if (payload?.mode === 'TUTOR_HINT_3') {
        return new Promise((resolve) => {
          resolveSaveL3 = resolve
        })
      }
      return { id: Date.now() + Math.floor(Math.random() * 1000), ...payload }
    })

    const wrapper = await mountTutor()
    await flushPromises()

    await wrapper.get('[data-testid="tutor-hint-toggle"]').trigger('click')
    await wrapper.get('#question-input').setValue('加工如何命名')
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')
    await flushPromises()

    await wrapper.get('.tutor-hint-next-row button').trigger('click')
    await flushPromises()

    await wrapper.get('.tutor-hint-next-row button').trigger('click')
    await flushPromises()

    l3OnEvent('status', { stage: 'generating', level: 3 })
    l3OnEvent('evidence', { level: 3, hasEvidence: true, evidence: level3.evidence })
    l3OnEvent('delta', {
      content: '### 核心结论\n数据流图中的加工统一采用**动宾短语**命名。\n\n### 要点解析\n- 动词明确表示处理或变换动作。',
    })
    await flushPromises()

    const streamCard = wrapper.get('[data-testid="tutor-hint-stream-prose"]')
    expect(streamCard.get('[data-testid="hint-l3-conclusion"]').text()).toContain('动宾短语')
    const streamDetails = streamCard.get('[data-testid="hint-l3-analysis"]')
    expect((streamDetails.element as HTMLDetailsElement).open).toBe(false)
    expect(streamCard.get('[data-testid="hint-l3-analysis-live"]').text()).toContain('正在生成第 1 条解析…')

    // 用户在流式阶段主动点开「要点解析」
    await streamCard.get('[data-testid="hint-l3-analysis-toggle"]').trigger('click')
    await flushPromises()
    expect((streamDetails.element as HTMLDetailsElement).open).toBe(true)

    // 流式结束但 saveMessage 尚未返回期间：双卡片必须保持可见，不得出现空白闪烁
    l3OnEvent('done', level3)
    finishL3(level3)
    await flushPromises()
    expect(wrapper.find('[data-testid="tutor-hint-stream-prose"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="tutor-hint-stream-prose"] [data-testid="hint-l3-conclusion"]').text()).toContain('动宾短语')

    // 落库完成后：流式容器移除，正式卡片挂载并无缝继承 open === true
    resolveSaveL3({
      id: 9003,
      role: 'ASSISTANT',
      content: `第3级学习提示：${level3.content}`,
      mode: 'TUTOR_HINT_3',
      metadata: { hint: level3 },
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="tutor-hint-stream-prose"]').exists()).toBe(false)
    const finalDetails = wrapper.get('[data-testid="hint-level-3-stack"] [data-testid="hint-l3-analysis"]')
    expect((finalDetails.element as HTMLDetailsElement).open).toBe(true)
    expect(wrapper.get('[data-testid="hint-l3-analysis-body"]').text()).toContain('动词明确表示处理或变换动作')
    wrapper.unmount()
  })
})
