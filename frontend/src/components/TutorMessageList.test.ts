import { describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import TutorMessageList from './TutorMessageList.vue'

describe('TutorMessageList', () => {
  it('renders 2x2 welcome cards when message list is empty and emits quick-prompt', async () => {
    const wrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        error: '',
      },
    })

    expect(wrapper.find('h1.tutor-welcome-title').text()).toBe('AI 学习助教')
    const cards = wrapper.findAll('[data-testid="tutor-quick-prompt"]')
    expect(cards).toHaveLength(4)

    await cards[0].trigger('click')
    expect(wrapper.emitted('quick-prompt')?.[0]?.[0]).toContain('黑盒测试')

    await cards[2].trigger('click')
    expect(wrapper.emitted('quick-prompt')?.[1]?.[0]).toContain('Mermaid')
  })

  it('renders user messages, assistant markdown, collapsible evidence, and hides system prompt and mode labels', () => {
    const wrapper = mount(TutorMessageList, {
      props: {
        messages: [
          { id: 1, role: 'USER', content: '加工如何命名？', mode: 'RANKED' },
          {
            id: 2,
            role: 'ASSISTANT',
            content: '[TRIPLES] 加工命名使用动宾短语。',
            mode: 'TRIPLES',
            metadata: {
              results: [
                {
                  mode: 'RANKED',
                  answer: '加工命名使用动宾短语。',
                  prompt: 'hidden-system-prompt',
                  triples: [{ subject: '加工', predicate: '命名', object: '动宾短语' }],
                },
              ],
            },
          },
        ],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        error: '',
      },
    })

    expect(wrapper.text()).toContain('加工如何命名？')
    expect(wrapper.text()).toContain('加工命名使用动宾短语。')
    expect(wrapper.text()).toContain('已参考 1 条课程图谱证据')
    expect(wrapper.text()).not.toContain('hidden-system-prompt')
    expect(wrapper.text()).not.toContain('RANKED')
    expect(wrapper.text()).not.toContain('TRIPLES')

    const evidenceDetails = wrapper.get('details.evidence-block')
    expect((evidenceDetails.element as HTMLDetailsElement).open).toBe(false)
  })

  it('emits a retry request locked to RANKED mode for failed question', async () => {
    const wrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        error: 'AI 服务暂不可用',
        retryQuestion: '解释数据流图',
        retryMode: 'TRIPLES',
      },
    })

    await wrapper.get('[data-testid="tutor-retry"]').trigger('click')

    expect(wrapper.emitted('retry')).toEqual([['解释数据流图', 'RANKED']])
  })

  it('hides next-level hint triggers once already expanded in the same turn and keeps subsequent turns independent', () => {
    const wrapper = mount(TutorMessageList, {
      props: {
        messages: [
          { id: 1, role: 'USER', content: '加工如何命名？', mode: 'RANKED' },
          {
            id: 2,
            role: 'ASSISTANT',
            content: '第1级提示',
            mode: 'TUTOR_HINT_1',
            metadata: {
              hint: { question: '加工如何命名？', level: 1, content: '提示1', hasEvidence: false, evidence: [], nextLevelAvailable: true, source: 'MODEL' },
            },
          },
          {
            id: 3,
            role: 'ASSISTANT',
            content: '第2级提示',
            mode: 'TUTOR_HINT_2',
            metadata: {
              hint: { question: '加工如何命名？', level: 2, content: '提示2', hasEvidence: false, evidence: [], nextLevelAvailable: true, source: 'MODEL' },
            },
          },
          {
            id: 4,
            role: 'ASSISTANT',
            content: '第3级提示',
            mode: 'TUTOR_HINT_3',
            metadata: {
              hint: { question: '加工如何命名？', level: 3, content: '提示3', hasEvidence: false, evidence: [], nextLevelAvailable: false, source: 'MODEL' },
            },
          },
          { id: 5, role: 'USER', content: '用例图包含哪些要素？', mode: 'RANKED' },
          {
            id: 6,
            role: 'ASSISTANT',
            content: '新一轮第1级提示',
            mode: 'TUTOR_HINT_1',
            metadata: {
              hint: { question: '用例图包含哪些要素？', level: 1, content: '新一轮提示1', hasEvidence: false, evidence: [], nextLevelAvailable: true, source: 'MODEL' },
            },
          },
        ],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        error: '',
      },
    })

    const expandButtons = wrapper.findAll('.tutor-hint-next-row button')
    expect(expandButtons).toHaveLength(1)
    expect(expandButtons[0].text()).toContain('展开第 2 级提示')
    expect(wrapper.text()).not.toContain('展开第 3 级提示')
  })

  it('presents evidence progressively across hint levels without duplicating blocks on level 1, 2, and 3', async () => {
    const sampleEvidence = [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }]
    const wrapper = mount(TutorMessageList, {
      props: {
        messages: [
          { id: 1, role: 'USER', content: '加工如何命名？', mode: 'RANKED' },
          {
            id: 2,
            role: 'ASSISTANT',
            content: '第1级提示',
            mode: 'TUTOR_HINT_1',
            metadata: {
              hint: { question: '加工如何命名？', level: 1, content: '先看加工实体方向', hasEvidence: true, evidence: sampleEvidence, nextLevelAvailable: true, source: 'GRAPH_DIRECTION' },
            },
          },
          {
            id: 3,
            role: 'ASSISTANT',
            content: '相关课程证据：\n- 加工 — 命名 — 动宾短语',
            mode: 'TUTOR_HINT_2',
            metadata: {
              hint: { question: '加工如何命名？', level: 2, content: '相关课程证据：\n- 加工 — 命名 — 动宾短语', hasEvidence: true, evidence: sampleEvidence, nextLevelAvailable: true, source: 'GRAPH_EVIDENCE' },
            },
          },
          {
            id: 4,
            role: 'ASSISTANT',
            content: '完整回答正文',
            mode: 'TUTOR_HINT_3',
            metadata: {
              hint: { question: '加工如何命名？', level: 3, content: '加工统一采用动宾短语。', hasEvidence: true, evidence: sampleEvidence, nextLevelAvailable: false, source: 'GRAPH_GROUNDED_MODEL' },
            },
          },
        ],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        error: '',
      },
    })

    // 同轮已有第2级时：第1级不渲染折叠证据，第2级直出三列表格（非重复文本列表），第3级不重复渲染折叠证据
    expect(wrapper.findAll('.evidence-block')).toHaveLength(0)
    expect(wrapper.findAll('.hint-evidence-direct')).toHaveLength(1)
    expect(wrapper.findAll('table.hint-evidence-table th').map(th => th.text())).toEqual(['核心实体', '图谱关系', '关联结论 / 对象'])
    expect(wrapper.findAll('table.hint-evidence-table tbody tr')).toHaveLength(1)
    expect(wrapper.text()).not.toContain('相关课程证据：')
    expect(wrapper.text()).toContain('已定位 1 条课程图谱证据')
    expect(wrapper.text()).toContain('动宾短语')

    await wrapper.get('.hint-entity-link').trigger('click')
    expect(wrapper.emitted('open-graph')?.[0]).toEqual(['加工'])
    await wrapper.get('.hint-graph-jump').trigger('click')
    expect(wrapper.emitted('open-graph')?.[1]).toEqual(['加工'])

    // 若独立存在第3级且本轮未曾展示第2级，保留默认折叠的来源胶囊
    const standaloneLevel3 = mount(TutorMessageList, {
      props: {
        messages: [
          { id: 10, role: 'USER', content: '什么是需求分析？', mode: 'RANKED' },
          {
            id: 11,
            role: 'ASSISTANT',
            content: '第3级独立历史',
            mode: 'TUTOR_HINT_3',
            metadata: {
              hint: { question: '什么是需求分析？', level: 3, content: '完整解释', hasEvidence: true, evidence: sampleEvidence, nextLevelAvailable: false, source: 'GRAPH_GROUNDED_MODEL' },
            },
          },
        ],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        error: '',
      },
    })
    expect(standaloneLevel3.findAll('.evidence-block')).toHaveLength(1)
    expect((standaloneLevel3.get('.evidence-block').element as HTMLDetailsElement).open).toBe(false)
  })

  it('displays live SSE delta text immediately without waiting for first TTS audio by default', () => {
    const wrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '黑盒测试关注软件的外部行为规约。',
        streamingEvidence: { triples: [{ subject: '黑盒测试', predicate: '关注', object: '外部行为' }] },
        streamingStage: 'streaming',
        loading: true,
        error: '',
        autoSpeak: true,
        isSpeaking: true,
        isSyncingText: true,
        isWaitingForFirstAudio: true,
        syncedMessageKey: '__stream__',
        syncedText: '',
      },
    })

    // 即使首段语音尚未就绪、syncedText 仍为空，流式正文也必须立即呈现
    expect(wrapper.find('.tutor-streaming-prose').text()).toContain('黑盒测试关注软件的外部行为规约。')
    expect(wrapper.find('.tutor-streaming-pill').text()).toContain('文字实时输出')
  })

  it('renders streaming L3 hint inside dual cards with collapsed analysis unless self-check gate is enabled', async () => {
    const openWrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        hintLoading: true,
        streamingHintText: '### 核心结论\n加工统一采用动宾短语\n\n### 要点解析\n- 动词表示处理动作。\n- 宾语表示数据对象。',
        streamingHintLevel: 3,
        streamingHintStage: 'generating',
        streamingHintEvidenceCount: 2,
        requireL3SelfCheckGate: false,
        error: '',
      },
    })
    const streamContainer = openWrapper.get('[data-testid="tutor-hint-stream-prose"]')
    expect(streamContainer.get('[data-testid="hint-l3-conclusion"]').text()).toContain('加工统一采用动宾短语')
    const analysis = streamContainer.get('[data-testid="hint-l3-analysis"]')
    expect((analysis.element as HTMLDetailsElement).open).toBe(false)
    expect(streamContainer.get('[data-testid="hint-l3-analysis-live"]').text()).toContain('正在生成第 2 条解析…')
    expect(streamContainer.get('[data-testid="hint-l3-analysis-preview"]').text()).toContain('宾语表示数据对象')
    expect(openWrapper.get('[data-testid="tutor-hint-stream-footer"]').text()).toContain('生成完成后可复制')
    expect(openWrapper.find('.tutor-streaming-pill').text()).toContain('第 3 级')

    await streamContainer.get('[data-testid="hint-l3-analysis-toggle"]').trigger('click')
    expect(openWrapper.emitted('streaming-hint-analysis-toggle')).toEqual([[true]])

    const gatedWrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '',
        streamingEvidence: null,
        loading: false,
        hintLoading: true,
        streamingHintText: '### 核心结论\n不应提前剧透的结论',
        streamingHintLevel: 3,
        streamingHintStage: 'generating',
        streamingHintEvidenceCount: 2,
        requireL3SelfCheckGate: true,
        error: '',
      },
    })
    expect(gatedWrapper.find('[data-testid="tutor-hint-stream-prose"]').exists()).toBe(false)
    expect(gatedWrapper.text()).not.toContain('不应提前剧透的结论')
    expect(gatedWrapper.find('.tutor-streaming-pill').text()).toContain('最小帮助确认')
  })

  it('surfaces fine-grained routing and planning stages before first token arrives', () => {
    const routingWrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '',
        streamingEvidence: null,
        streamingStage: 'routing',
        loading: true,
        error: '',
      },
    })
    expect(routingWrapper.find('.tutor-streaming-pill').text()).toContain('意图路由')

    const planningWrapper = mount(TutorMessageList, {
      props: {
        messages: [],
        streamingAnswer: '',
        streamingEvidence: null,
        streamingStage: 'planning',
        loading: true,
        error: '',
      },
    })
    expect(planningWrapper.find('.tutor-streaming-pill').text()).toContain('学习规划')
  })

  it('batches auto-scroll via rAF and respects user upward wheel intent', async () => {
    const rafCallbacks: FrameRequestCallback[] = []
    const rafSpy = vi.spyOn(window, 'requestAnimationFrame').mockImplementation((cb) => {
      rafCallbacks.push(cb)
      return rafCallbacks.length
    })
    const cancelSpy = vi.spyOn(window, 'cancelAnimationFrame').mockImplementation(() => undefined)

    try {
      const wrapper = mount(TutorMessageList, {
        props: {
          messages: [],
          streamingAnswer: '',
          streamingEvidence: null,
          loading: false,
          hintLoading: true,
          streamingHintLevel: 3,
          streamingHintStage: 'generating',
          streamingHintText: '第一句',
          error: '',
        },
      })

      const scrollEl = wrapper.get('.tutor-message-scroll').element as HTMLElement
      let scrollTopVal = 0
      let scrollHeightVal = 600
      Object.defineProperty(scrollEl, 'clientHeight', { configurable: true, get: () => 400 })
      Object.defineProperty(scrollEl, 'scrollHeight', { configurable: true, get: () => scrollHeightVal })
      Object.defineProperty(scrollEl, 'scrollTop', {
        configurable: true,
        get: () => scrollTopVal,
        set: (val: number) => { scrollTopVal = val },
      })

      // 连续两次流式增量只挂起 1 个 rAF 帧
      await wrapper.setProps({ streamingHintText: '第一句，第二句' })
      await nextTick()
      scrollHeightVal = 720
      await wrapper.setProps({ streamingHintText: '第一句，第二句，第三句' })
      await nextTick()
      expect(rafSpy).toHaveBeenCalledTimes(1)

      rafCallbacks.shift()?.(16)
      await Promise.resolve()
      expect(scrollTopVal).toBe(720)

      // 用户主动向上滚轮并停在中部后，后续增量不得强行拉回底部
      await wrapper.get('.tutor-message-scroll').trigger('wheel', { deltaY: -120 })
      scrollTopVal = 100
      await wrapper.get('.tutor-message-scroll').trigger('scroll')
      scrollHeightVal = 900
      await wrapper.setProps({ streamingHintText: '第一句，第二句，第三句，第四句' })
      await nextTick()
      expect(rafCallbacks).toHaveLength(0)
      expect(scrollTopVal).toBe(100)

      wrapper.unmount()
    } finally {
      rafSpy.mockRestore()
      cancelSpy.mockRestore()
    }
  })
})
