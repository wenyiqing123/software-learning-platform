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
  submitUnresolvedQuestion: vi.fn()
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
            props: ['value', 'decimals', 'prefix', 'suffix', 'ready'],
            template: '<span>{{ prefix }}{{ value }}{{ suffix }}</span>'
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
})
