import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import WrongQuestionWorkbenchModal from './WrongQuestionWorkbenchModal.vue'
import * as practiceApi from '../api/practice'
import * as tutorApi from '../api/tutor'

vi.mock('../api/practice', () => ({
  getWrongQuestionRemediationContext: vi.fn(),
  getSimilarQuestions: vi.fn(),
  analyzeWrongQuestion: vi.fn(),
  submitWrongQuestionVerifyAttempt: vi.fn(),
  createWrongQuestionFlashcard: vi.fn(),
  createWrongQuestionNote: vi.fn()
}))

vi.mock('../api/tutor', () => ({
  submitUnresolvedQuestion: vi.fn(),
  recordMemoryInteraction: vi.fn().mockResolvedValue({
    graduated: false,
    activeCount: 1,
    totalGraduatedCount: 0,
    snapshot: { activeEntries: [], totalGraduatedCount: 0, updatedAt: '' }
  })
}))

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { template: '<div />' } },
    { path: '/knowledge', component: { template: '<div />' } },
    { path: '/tutor', component: { template: '<div />' } },
    { path: '/flashcards', component: { template: '<div />' } },
    { path: '/notes', component: { template: '<div />' } }
  ]
})

describe('WrongQuestionWorkbenchModal', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(practiceApi.getWrongQuestionRemediationContext).mockResolvedValue({
      questionId: 101,
      knowledgePointId: 5,
      knowledgePointName: 'UML 用例图',
      wrongCount: 2,
      remediationStatus: 'ANALYZED',
      verifiedCount: 1,
      targetVerifyCount: 2,
      analysis: {
        questionId: 101,
        lastWrongOption: 'A',
        errorType: '概念混淆',
        rootCause: '误将类图职责当成用例图职责',
        conceptContrast: '用例图描述参与者与功能目标',
        relatedTriples: [
          { subject: 'UML用例图', predicate: '描述', object: '系统功能需求', interpretation: '核对功能边界' }
        ],
        remediationSteps: ['先看三元组', '再做变式题'],
        source: 'RULE_FALLBACK',
        cached: true
      },
      logs: []
    })
    vi.mocked(practiceApi.getSimilarQuestions).mockResolvedValue([
      {
        id: 202,
        type: 'SINGLE',
        stem: '以下哪项属于 UML 用例图的核心元素？',
        options: [
          { key: 'A', text: '参与者与用例' },
          { key: 'B', text: '数据表主键' }
        ],
        knowledgePoint: 'UML 用例图',
        matchType: 'SAME_KP',
        matchReason: '同知识点同源变式巩固'
      }
    ])
    vi.mocked(practiceApi.submitWrongQuestionVerifyAttempt).mockResolvedValue({
      attemptId: 901,
      sourceQuestionId: 101,
      attemptQuestionId: 202,
      correct: true,
      correctAnswer: ['A'],
      explanation: '参与者与用例是用例图核心元素',
      verificationMode: 'SIMILAR_VARIANT',
      verifiedCount: 2,
      targetVerifyCount: 2,
      autoMastered: true,
      remediationStatus: 'VERIFIED',
      masteryDelta: 12.5,
      nextAction: '已完成验证式消错！'
    })
    vi.mocked(practiceApi.createWrongQuestionFlashcard).mockResolvedValue({
      knowledgePointId: 5,
      knowledgePointName: 'UML 用例图',
      alreadyExists: true,
      message: '该知识点的防错闪卡已在间隔复习队列中'
    })
    vi.mocked(tutorApi.submitUnresolvedQuestion).mockResolvedValue({
      id: 77,
      questionText: '[错题工作台#101]',
      status: 'PENDING',
      studentRead: false,
      createdAt: '2026-12-07T00:00:00',
      updatedAt: '2026-12-07T00:00:00',
      duplicate: false
    })
  })

  function mountModal() {
    return mount(WrongQuestionWorkbenchModal, {
      props: {
        open: true,
        questionId: 101,
        questionStem: '关于用例图的说法正确的是？',
        knowledgePoint: 'UML 用例图',
        wrongCount: 2
      },
      global: {
        plugins: [router],
        stubs: {
          SpringModal: {
            props: ['open', 'title'],
            template: '<div v-if="open" class="spring-modal-stub"><slot /></div>'
          },
          SkeletonCrossfade: {
            props: ['loading'],
            template: '<div><slot v-if="!loading" /><slot v-else name="skeleton" /></div>'
          },
          RealProgressBar: {
            props: ['value', 'currentStep', 'totalSteps', 'status'],
            template: '<div data-testid="progress-stub" :data-value="value">{{ currentStep }}/{{ totalSteps }} ({{ value }}%)</div>'
          },
          AnimatedNumber: {
            props: ['value', 'decimals', 'prefix', 'suffix', 'showPlusSign', 'ready'],
            template: '<span>{{ prefix || (showPlusSign && value > 0 ? "+" : "") }}{{ value }}{{ suffix }}</span>'
          }
        }
      }
    })
  }

  it('渲染规则降级剖析、原地作答触发 VERIFIED 并回流父组件', async () => {
    const wrapper = mountModal()
    await flushPromises()

    expect(wrapper.text()).toContain('规则降级归因')
    expect(wrapper.text()).toContain('误将类图职责当成用例图职责')
    expect(wrapper.text()).toContain('费曼复述过关')
    expect(wrapper.find('[role="dialog"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="progress-stub"]').attributes('data-value')).toBe('50')

    const radio = wrapper.find('input[type="radio"]')
    await radio.setValue(true)
    const submitBtn = wrapper.findAll('button').find((b) => b.text().includes('提交验证'))
    expect(submitBtn).toBeDefined()
    await submitBtn!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('验证已消错！')
    expect(wrapper.find('[data-testid="progress-stub"]').attributes('data-value')).toBe('100')
    expect(wrapper.emitted('updated')?.[0]?.[0]).toMatchObject({
      questionId: 101,
      remediationStatus: 'VERIFIED',
      mastered: true
    })

    const flashcardBtn = wrapper.findAll('button').find((b) => b.text().includes('一键生成防错闪卡'))
    await flashcardBtn!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已在间隔复习队列中')
  })

  it('支持三元组跳 ?entity=、费曼跳 /tutor?activity=feynman、数字人精讲和转交教师答疑', async () => {
    const pushSpy = vi.spyOn(router, 'push')
    const wrapper = mountModal()
    await flushPromises()

    await wrapper.find('.wq-triple-chip').trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({ path: '/knowledge', query: { entity: 'UML用例图' } })

    const feynmanBtn = wrapper.findAll('button').find((b) => b.text().includes('费曼复述过关'))
    await feynmanBtn!.trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({
      path: '/tutor',
      query: { activity: 'feynman', entity: 'UML 用例图', knowledgePointId: '5' }
    })

    await wrapper.find('[data-testid="wq-speak-tutor"]').trigger('click')
    expect(pushSpy).toHaveBeenCalledWith(expect.objectContaining({
      path: '/tutor',
      query: expect.objectContaining({
        activity: 'chat',
        autoSpeak: '1',
        entity: 'UML 用例图',
        knowledgePointId: '5'
      })
    }))

    await wrapper.find('[data-testid="wq-escalate-teacher"]').trigger('click')
    await flushPromises()
    expect(tutorApi.submitUnresolvedQuestion).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-testid="wq-teacher-notice"]').text()).toContain('已提交给任课教师')

    // 重复点击仅前端防重提示，不再重复请求后端
    await wrapper.find('[data-testid="wq-escalate-teacher"]').trigger('click')
    expect(tutorApi.submitUnresolvedQuestion).toHaveBeenCalledTimes(1)
  })

  it('在 AI 剖析请求等待期渲染骨架屏并在完成后展示三元组卡片', async () => {
    let resolveAnalyze!: (value: any) => void
    vi.mocked(practiceApi.analyzeWrongQuestion).mockImplementation(
      () => new Promise((resolve) => { resolveAnalyze = resolve })
    )
    const wrapper = mountModal()
    await flushPromises()

    await wrapper.find('[data-testid="wq-analyze-btn"]').trigger('click')
    expect(wrapper.find('[data-testid="wq-analyze-skeleton"]').exists()).toBe(true)

    resolveAnalyze({
      questionId: 101,
      lastWrongOption: 'B',
      errorType: '边界混淆',
      rootCause: '未区分加工与数据存储',
      conceptContrast: '加工强调动词操作，数据存储强调名词持久化',
      relatedTriples: [{ subject: '数据流图', predicate: '包含', object: '加工', interpretation: '核心规则' }],
      remediationSteps: ['回顾加工命名法则'],
      source: 'LLM',
      cached: false
    })
    await flushPromises()
    expect(wrapper.find('[data-testid="wq-analyze-skeleton"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="wq-analysis-body"]').text()).toContain('边界混淆')
  })

  it('catches verify/flashcard/note errors cleanly, formats negative masteryDelta without +-, and ignores stale cross-question responses', async () => {
    const wrapper = mountModal()
    await flushPromises()

    // 1. 负数掌握度变更绝不能渲染 +-4.5%
    vi.mocked(practiceApi.submitWrongQuestionVerifyAttempt).mockResolvedValueOnce({
      attemptId: 902,
      sourceQuestionId: 101,
      attemptQuestionId: 202,
      correct: false,
      correctAnswer: ['A'],
      explanation: '请复习用例图边界',
      verificationMode: 'SIMILAR_VARIANT',
      verifiedCount: 1,
      targetVerifyCount: 2,
      autoMastered: false,
      remediationStatus: 'VERIFYING',
      masteryDelta: -4.5,
      nextAction: '建议重学用例图'
    })
    await wrapper.find('input[type="radio"]').setValue(true)
    const submitBtn = wrapper.findAll('button').find((b) => b.text().includes('提交验证'))!
    await submitBtn.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('-4.5%')
    expect(wrapper.text()).not.toContain('+-4.5%')

    // 2. submitSimilar / seedFlashcard / seedNote 失败时均能捕获并提示用户
    vi.mocked(practiceApi.submitWrongQuestionVerifyAttempt).mockRejectedValueOnce(new Error('验证提交服务异常'))
    await submitBtn.trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="wq-verify-error"]').text()).toContain('验证提交服务异常')

    vi.mocked(practiceApi.createWrongQuestionFlashcard).mockRejectedValueOnce(new Error('闪卡写入失败'))
    await wrapper.get('[data-testid="wq-seed-flashcard"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="wq-seed-error"]').text()).toContain('闪卡写入失败')

    vi.mocked(practiceApi.createWrongQuestionNote).mockRejectedValueOnce(new Error('笔记服务忙'))
    await wrapper.get('[data-testid="wq-seed-note"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="wq-seed-error"]').text()).toContain('笔记服务忙')

    // 3. 快速切题后，旧题慢请求返回绝不能覆盖新题内容
    let resolveStaleCtx!: (val: any) => void
    vi.mocked(practiceApi.getWrongQuestionRemediationContext).mockImplementationOnce(
      () => new Promise((resolve) => { resolveStaleCtx = resolve })
    )
    vi.mocked(practiceApi.getSimilarQuestions).mockResolvedValueOnce([])
    await wrapper.setProps({ questionId: 205 })

    vi.mocked(practiceApi.getWrongQuestionRemediationContext).mockResolvedValueOnce({
      questionId: 306,
      knowledgePointId: 9,
      knowledgePointName: '面向对象设计',
      wrongCount: 1,
      remediationStatus: 'PENDING',
      verifiedCount: 0,
      targetVerifyCount: 2,
      analysis: null,
      logs: []
    })
    vi.mocked(practiceApi.getSimilarQuestions).mockResolvedValueOnce([])
    await wrapper.setProps({ questionId: 306 })
    await flushPromises()
    expect(wrapper.text()).toContain('面向对象设计')

    // 旧题目 205 的延迟响应回传 -> 必须丢弃，绝不覆盖题目 306
    resolveStaleCtx({
      questionId: 205,
      knowledgePointId: 7,
      knowledgePointName: '过时的旧题知识点',
      wrongCount: 3,
      remediationStatus: 'VERIFIED',
      verifiedCount: 2,
      targetVerifyCount: 2,
      analysis: null,
      logs: []
    })
    await flushPromises()
    expect(wrapper.text()).toContain('面向对象设计')
    expect(wrapper.text()).not.toContain('过时的旧题知识点')
    wrapper.unmount()
  })

  it('renders KG-FVA guard badge and letter-free triple relation micro-check syncing with episodic memory', async () => {
    vi.mocked(practiceApi.getWrongQuestionRemediationContext).mockResolvedValueOnce({
      questionId: 101,
      knowledgePointId: 5,
      knowledgePointName: '软件测试',
      wrongCount: 2,
      remediationStatus: 'ANALYZED',
      verifiedCount: 0,
      targetVerifyCount: 2,
      analysis: {
        questionId: 101,
        lastWrongOption: 'B',
        errorType: '概念混淆',
        rootCause: '混淆了黑盒测试与白盒测试的依据对象',
        conceptContrast: '黑盒测试依据需求规格说明书，白盒测试检查内部逻辑路径',
        relatedTriples: [
          { subject: '黑盒测试', predicate: '依据', object: '需求规格说明书', interpretation: '验证外部功能' },
          { subject: '白盒测试', predicate: '检查', object: '内部逻辑路径', interpretation: '验证代码分支' }
        ],
        remediationSteps: ['对照图谱三元组核验'],
        source: 'RULE_FAITHFULNESS_GUARD',
        cached: false
      },
      logs: []
    })

    const wrapper = mountModal()
    await flushPromises()

    expect(wrapper.get('[data-testid="wq-faithfulness-badge"]').text()).toContain('KG-FVA 已拦截矛盾')
    const microBox = wrapper.get('[data-testid="wq-triple-micro-check"]')
    const options = microBox.findAll('[data-testid^="wq-micro-option-"]')
    expect(options.length).toBeGreaterThanOrEqual(2)
    // Options must NOT display A. / B. / C. / D. letter prefixes to prevent letter-memorization false mastery
    for (const opt of options) {
      expect(opt.text()).not.toMatch(/^[A-D][.、]/)
    }

    await options[0].trigger('click')
    await flushPromises()
    expect(tutorApi.recordMemoryInteraction).toHaveBeenCalledWith(expect.objectContaining({
      knowledgePoint: '软件测试',
      source: 'WRONG_QUESTION_MICRO_CHECK'
    }))
    wrapper.unmount()
  })
})
