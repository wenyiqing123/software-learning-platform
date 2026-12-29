import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import FeynmanTeachBackPanel from './FeynmanTeachBackPanel.vue'

const learning = vi.hoisted(() => ({
  knowledgePoints: vi.fn(),
  evaluateFeynmanExplanation: vi.fn(),
  recordFeynmanDiagnosis: vi.fn(),
  resetFeynmanSession: vi.fn(),
  startFeynmanTuteeChallenge: vi.fn(),
  verifyFeynmanTuteeCritique: vi.fn(),
  runFeynmanTuteeQuiz: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: learning,
  apiError: vi.fn((err: any, fallback?: string) => err?.message || fallback || '请求失败'),
}))

async function mountPanel(props: { initialKnowledgePoint?: string; courseId?: number } = {}) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/flashcards', component: { template: '<div />' } },
      { path: '/recommendations', component: { template: '<div />' } },
    ],
  })
  await router.push('/tutor')
  await router.isReady()
  const wrapper = mount(FeynmanTeachBackPanel, {
    props,
    global: { plugins: [router] },
  })
  await flushPromises()
  return { wrapper, router }
}

  beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  sessionStorage.clear()
  learning.knowledgePoints.mockResolvedValue([
    { id: 11, courseId: 3, chapterId: 1, name: '需求分析', graphEntity: '需求分析', sortOrder: 1, mastery: 75 },
    { id: 12, courseId: 3, chapterId: 1, name: '数据流图 DFD', graphEntity: '数据流图DFD', sortOrder: 2, mastery: 45 },
  ])
  learning.resetFeynmanSession.mockResolvedValue({ sessionId: 'feyn-reset', reset: true })
})

afterEach(() => vi.restoreAllMocks())

describe('FeynmanTeachBackPanel', () => {
  it('prefills initial topic without auto-submitting and enforces 10-char minimum', async () => {
    const { wrapper } = await mountPanel({ initialKnowledgePoint: '需求分析', courseId: 3 })

    expect(learning.evaluateFeynmanExplanation).not.toHaveBeenCalled()
    expect((wrapper.get('[data-testid="feynman-topic-input"]').element as HTMLInputElement).value).toBe('需求分析')
    expect(wrapper.get('[data-testid="feynman-submit-btn"]').attributes('disabled')).toBeDefined()

    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('太短了')
    expect(wrapper.get('[data-testid="feynman-submit-btn"]').attributes('disabled')).toBeDefined()

    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('需求分析用于明确软件目标、业务边界与系统功能约束。')
    expect(wrapper.get('[data-testid="feynman-submit-btn"]').attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('submits explanation, renders grounded diagnostic sections, supports follow-up revision and graph navigation', async () => {
    learning.evaluateFeynmanExplanation.mockResolvedValueOnce({
      knowledgePoint: '需求分析',
      coveredPoints: ['说明了分析用户业务目标的核心目的'],
      missingTriples: [{ subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 }],
      misconceptions: ['注意区分 **需求分析** 与系统概要设计。'],
      followUpQuestion: '需求分析最终通过哪份规范化文档冻结？',
      evidenceTriples: [
        { subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 },
        { subject: '需求分析', predicate: '使用', object: '数据流图DFD', score: 0.85 },
      ],
    })

    const { wrapper, router } = await mountPanel({ initialKnowledgePoint: '需求分析', courseId: 3 })
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue(
      '需求分析主要用来调研业务方的真实诉求并确定系统边界。',
    )
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(learning.evaluateFeynmanExplanation).toHaveBeenCalledWith({
      knowledgePoint: '需求分析',
      studentExplanation: '需求分析主要用来调研业务方的真实诉求并确定系统边界。',
      courseId: 3,
    })

    expect(wrapper.get('[data-testid="feynman-covered"]').text()).toContain('说明了分析用户业务目标的核心目的')
    expect(wrapper.get('[data-testid="feynman-missing"]').text()).toContain('软件需求规格说明书')
    expect(wrapper.get('[data-testid="feynman-misconceptions"] strong').text()).toBe('需求分析')
    expect(wrapper.get('[data-testid="feynman-followup"]').text()).toContain('需求分析最终通过哪份规范化文档冻结？')

    const evidenceDetails = wrapper.get('[data-testid="feynman-evidence-details"]')
    expect((evidenceDetails.element as HTMLDetailsElement).open).toBe(false)
    expect(evidenceDetails.text()).toContain('本次对照的 2 条真实图谱证据')
    expect(wrapper.get('[data-testid="feynman-disclaimer"]').text()).toContain(
      '基于当前课程知识图谱三元组对照生成的辅助自检建议，仅供学习参考，不作为正式成绩评定',
    )

    // 基于追问继续完善讲解不应清空已有内容
    await wrapper.get('[data-testid="feynman-refine-btn"]').trigger('click')
    const draft = (wrapper.get('[data-testid="feynman-explanation-input"]').element as HTMLTextAreaElement).value
    expect(draft).toContain('需求分析主要用来调研业务方的真实诉求并确定系统边界。')
    expect(draft).toContain('需求分析最终通过哪份规范化文档冻结？')

    // 点击遗漏图谱关联跳转到对应图谱实体，同时展示定向练习/回看小节/闪卡闭环链接
    expect(wrapper.find('[data-testid="feynman-remediate-practice"]').attributes('href')).toContain('/practice?knowledgePointId=11')
    expect(wrapper.find('[data-testid="feynman-remediate-course"]').attributes('href')).toContain('/courses?courseId=3&knowledgePointId=11')
    expect(wrapper.find('[data-testid="feynman-remediate-flashcard"]').attributes('href')).toContain('/flashcards?courseId=3')

    await wrapper.get('[data-testid="feynman-missing"] button').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/knowledge')
    expect(router.currentRoute.value.query.entity).toBe('需求分析')
    wrapper.unmount()
  })

  it('preserves student draft and displays honest error alert when evaluation fails', async () => {
    learning.evaluateFeynmanExplanation.mockRejectedValueOnce(new Error('503 KNOWLEDGE_UNAVAILABLE'))
    const { wrapper } = await mountPanel({ initialKnowledgePoint: '数据流图DFD' })

    const draftText = '数据流图用于刻画数据如何在加工与数据存储之间流转。'
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue(draftText)
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('[data-testid="feynman-error"]').text()).toContain('503 KNOWLEDGE_UNAVAILABLE')
    expect((wrapper.get('[data-testid="feynman-explanation-input"]').element as HTMLTextAreaElement).value).toBe(draftText)
    wrapper.unmount()
  })

  it('syncs evaluated Feynman result into personal cognitive diagnosis record and links back to pathway', async () => {
    learning.evaluateFeynmanExplanation.mockResolvedValueOnce({
      knowledgePoint: '需求分析',
      coveredPoints: ['说明了核心边界', '明确了验收条件'],
      missingTriples: [],
      misconceptions: [],
      followUpQuestion: '能否举例说明非功能需求？',
      evidenceTriples: [{ subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.9 }],
    })
    learning.recordFeynmanDiagnosis.mockResolvedValueOnce({
      id: 1,
      knowledgePointId: 11,
      knowledgePointName: '需求分析',
      comprehensionScore: 100,
      createdAt: '2026-11-30T10:00:00',
    })

    const { wrapper } = await mountPanel({ initialKnowledgePoint: '需求分析', courseId: 3 })
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('需求分析需要明确业务边界并编写可验证的验收条件。')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(learning.recordFeynmanDiagnosis).toHaveBeenCalledWith({
      knowledgePointId: 11,
      knowledgePointName: '需求分析',
      courseId: 3,
      coveredCount: 2,
      missingCount: 0,
      misconceptionCount: 0,
    })
    const syncBar = wrapper.get('[data-testid="feynman-diagnosis-synced"]')
    expect(syncBar.text()).toContain('100%')
    expect(syncBar.text()).toContain('需求分析')
    wrapper.unmount()
  })

  it('isolates feynman draft by userId and clears on logout session:changed', async () => {
    localStorage.setItem('slp-access-token', 'token-stu-1')
    localStorage.setItem('slp-user-id', '201')
    sessionStorage.clear()

    const { wrapper } = await mountPanel({ courseId: 3 })
    await wrapper.get('[data-testid="feynman-topic-input"]').setValue('需求工程')
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('用户201的费曼解释草稿内容')
    await flushPromises()

    expect(sessionStorage.getItem('slp:feynman-draft:201')).toContain('用户201的费曼解释草稿内容')

    // 登出后更换为用户 202：不能恢复 201 的草稿
    localStorage.removeItem('slp-access-token')
    localStorage.setItem('slp-user-id', '202')
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect((wrapper.get('[data-testid="feynman-explanation-input"]').element as HTMLTextAreaElement).value).toBe('')

    wrapper.unmount()
    localStorage.clear()
    sessionStorage.clear()
  })

  it('tracks multi-turn convergence, resets session on button or topic switch, and clears sessionId on logout', async () => {
    localStorage.setItem('slp-access-token', 'token-stu-9')
    localStorage.setItem('slp-user-id', '9')
    learning.evaluateFeynmanExplanation
      .mockResolvedValueOnce({
        knowledgePoint: '需求分析',
        coveredPoints: ['说明了需求分析梳理业务边界的核心目标'],
        missingTriples: [{ subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 }],
        misconceptions: [],
        followUpQuestion: '需求分析最终通过哪份规范化文档冻结？',
        evidenceTriples: [
          { subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 },
          { subject: '需求分析', predicate: '使用', object: '数据流图DFD', score: 0.85 },
        ],
        sessionId: 'feyn-multi-88',
        round: 1,
        newlyCoveredPoints: ['说明了需求分析梳理业务边界的核心目标'],
        cumulativeCoveredPoints: ['说明了需求分析梳理业务边界的核心目标'],
        remainingMissingCount: 1,
        sessionCompleted: false,
      })
      .mockResolvedValueOnce({
        knowledgePoint: '需求分析',
        coveredPoints: ['说明了需求分析梳理业务边界的核心目标', '补充了软件需求规格说明书用于正式评审与验收'],
        missingTriples: [],
        misconceptions: [],
        followUpQuestion: '请举例说明非功能需求如何纳入规格说明书评审？',
        evidenceTriples: [
          { subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 },
          { subject: '需求分析', predicate: '使用', object: '数据流图DFD', score: 0.85 },
        ],
        sessionId: 'feyn-multi-88',
        round: 2,
        newlyCoveredPoints: ['补充了软件需求规格说明书用于正式评审与验收'],
        cumulativeCoveredPoints: ['说明了需求分析梳理业务边界的核心目标', '补充了软件需求规格说明书用于正式评审与验收'],
        remainingMissingCount: 0,
        sessionCompleted: true,
      })
      .mockResolvedValueOnce({
        knowledgePoint: '数据流图DFD',
        coveredPoints: ['解释了加工处理与数据流'],
        missingTriples: [{ subject: '数据流图DFD', predicate: '包含', object: '数据存储', score: 0.9 }],
        misconceptions: [],
        followUpQuestion: '静态数据存储用什么图符表示？',
        evidenceTriples: [{ subject: '数据流图DFD', predicate: '包含', object: '数据存储', score: 0.9 }],
        sessionId: 'feyn-new-topic-1',
        round: 1,
        newlyCoveredPoints: ['解释了加工处理与数据流'],
        cumulativeCoveredPoints: ['解释了加工处理与数据流'],
        remainingMissingCount: 1,
        sessionCompleted: false,
      })

    const { wrapper } = await mountPanel({ initialKnowledgePoint: '需求分析', courseId: 3 })
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('需求分析用于界定软件业务目标和系统约束条件。')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('[data-testid="feynman-round-badge"]').text()).toContain('第 1 轮对照')
    expect(wrapper.find('[data-testid="feynman-converged-badge"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="feynman-convergence-summary"]').text()).toContain('剩余遗漏图谱关联 1 项')

    // 基于追问继续完善讲解 -> 第 2 轮自动携带 sessionId
    await wrapper.get('[data-testid="feynman-refine-btn"]').trigger('click')
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue(
      '需求分析用于界定软件业务目标和系统约束条件，并最终产出软件需求规格说明书供各方验收。',
    )
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(learning.evaluateFeynmanExplanation).toHaveBeenNthCalledWith(2, {
      knowledgePoint: '需求分析',
      studentExplanation: '需求分析用于界定软件业务目标和系统约束条件，并最终产出软件需求规格说明书供各方验收。',
      courseId: 3,
      sessionId: 'feyn-multi-88',
    })
    expect(wrapper.get('[data-testid="feynman-round-badge"]').text()).toContain('第 2 轮对照')
    expect(wrapper.get('[data-testid="feynman-converged-badge"]').text()).toContain('已达成收敛')
    expect(wrapper.get('[data-testid="feynman-convergence-summary"]').text()).toContain('本轮新补齐 +1')
    expect(wrapper.findAll('[data-testid="feynman-new-point-badge"]')).toHaveLength(1)
    expect(wrapper.findAll('[data-testid="feynman-round-item"]')).toHaveLength(2)

    // 切换知识点时自动清空旧 sessionId 并从第 1 轮开始，不携带 feyn-multi-88
    await wrapper.get('[data-testid="feynman-topic-input"]').setValue('数据流图DFD')
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('数据流图DFD用来表示加工处理过程与输入输出数据流。')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(learning.evaluateFeynmanExplanation).toHaveBeenNthCalledWith(3, {
      knowledgePoint: '数据流图DFD',
      studentExplanation: '数据流图DFD用来表示加工处理过程与输入输出数据流。',
      courseId: 3,
    })
    expect(wrapper.get('[data-testid="feynman-round-badge"]').text()).toContain('第 1 轮对照')

    // 点击「重新开始本概念自检」调用后端 reset 并清空当前结果
    await wrapper.get('[data-testid="feynman-reset-session-btn"]').trigger('click')
    await flushPromises()
    expect(learning.resetFeynmanSession).toHaveBeenCalledWith('feyn-new-topic-1')
    expect(wrapper.find('[data-testid="feynman-result"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="feynman-rounds-history"]').exists()).toBe(false)

    // 登出清理：再完成一轮后触发 session:changed 应彻底清除会话态
    learning.evaluateFeynmanExplanation.mockResolvedValueOnce({
      knowledgePoint: '数据流图DFD',
      coveredPoints: ['解释了加工'],
      missingTriples: [],
      misconceptions: [],
      followUpQuestion: '如何分层细化？',
      evidenceTriples: [{ subject: '数据流图DFD', predicate: '包含', object: '加工', score: 0.9 }],
      sessionId: 'feyn-temp-logout',
      round: 1,
      newlyCoveredPoints: ['解释了加工'],
      cumulativeCoveredPoints: ['解释了加工'],
      remainingMissingCount: 0,
      sessionCompleted: true,
    })
    await wrapper.get('[data-testid="feynman-explanation-input"]').setValue('数据流图DFD里的加工表示对输入数据流进行的转换处理。')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[data-testid="feynman-result"]').exists()).toBe(true)

    localStorage.removeItem('slp-access-token')
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="feynman-result"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="feynman-rounds-history"]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('supports Teachable Peer tutee critique mode, reveals ground-truth triple after verification and syncs V20 diagnosis', async () => {
    learning.startFeynmanTuteeChallenge.mockResolvedValueOnce({
      available: true,
      sessionId: 'tutee-sess-7',
      round: 1,
      knowledgePoint: '需求分析',
      tuteeNote: '我刚复习完「需求分析」，在笔记本上记了一句：「软件需求规格说明书」输出「需求分析」。',
      tuteeQuestion: '学长，我总觉得这句先后关系记反了，你能帮我看看对不对吗？',
      hintPrompt: '提示：仔细核对「需求分析」与产出文档在「输出」关系上的先后方向。',
    })
    learning.verifyFeynmanTuteeCritique.mockResolvedValueOnce({
      sessionId: 'tutee-sess-7',
      round: 1,
      knowledgePoint: '需求分析',
      errorDetected: true,
      conceptRepaired: true,
      coveredCount: 2,
      missingCount: 0,
      misconceptionCount: 0,
      comprehensionScore: 100,
      flawTypeLabel: '先后或依赖方向颠倒',
      groundTruthTriple: {
        subject: '需求分析',
        predicate: '输出',
        object: '软件需求规格说明书',
        score: 1,
      },
      tuteeReply: '恍然大悟！原来是需求分析阶段输出软件需求规格说明书，谢谢你帮我理顺！',
      diagnosticFeedback: '精准识破方向颠倒并完整修复图谱事实。',
      canTryAnotherFlaw: true,
    })
    learning.recordFeynmanDiagnosis.mockResolvedValueOnce({
      id: 9,
      knowledgePointId: 11,
      knowledgePointName: '需求分析',
      comprehensionScore: 100,
      createdAt: '2026-12-27T10:00:00',
    })

    const { wrapper } = await mountPanel({ initialKnowledgePoint: '需求分析', courseId: 3 })
    expect(wrapper.get('[data-testid="feynman-mode-examiner"]').classes()).toContain('active')

    await wrapper.get('[data-testid="feynman-mode-tutee"]').trigger('click')
    expect(wrapper.get('[data-testid="feynman-mode-tutee"]').classes()).toContain('active')

    await wrapper.get('[data-testid="feynman-tutee-start-btn"]').trigger('click')
    await flushPromises()

    expect(learning.startFeynmanTuteeChallenge).toHaveBeenCalledWith({
      knowledgePoint: '需求分析',
      nextRound: false,
    })
    expect(wrapper.get('[data-testid="feynman-tutee-note"]').text()).toContain('「软件需求规格说明书」输出「需求分析」')

    await wrapper.get('[data-testid="feynman-tutee-critique-input"]').setValue(
      '你把因果方向记反了，并不是说明书输出需求分析，而是需求分析阶段输出软件需求规格说明书。',
    )
    await wrapper.get('[data-testid="feynman-tutee-verify-btn"]').trigger('click')
    await flushPromises()

    expect(learning.verifyFeynmanTuteeCritique).toHaveBeenCalledWith({
      sessionId: 'tutee-sess-7',
      knowledgePoint: '需求分析',
      studentCritique: '你把因果方向记反了，并不是说明书输出需求分析，而是需求分析阶段输出软件需求规格说明书。',
    })
    expect(wrapper.get('[data-testid="feynman-tutee-verify-result"]').text()).toContain('先后或依赖方向颠倒')
    expect(wrapper.get('[data-testid="feynman-tutee-verify-result"]').text()).toContain('需求分析 — 输出 → 软件需求规格说明书')
    expect(learning.recordFeynmanDiagnosis).toHaveBeenCalledWith({
      knowledgePointId: 11,
      knowledgePointName: '需求分析',
      courseId: 3,
      coveredCount: 2,
      missingCount: 0,
      misconceptionCount: 0,
    })
    wrapper.unmount()
  })

  it('renders AlgoBo belief graph, Teaching Helper chips, and tutee quiz with belief status badges and clears quiz on session:changed', async () => {
    localStorage.setItem('slp-access-token', 'token-stu-15')
    localStorage.setItem('slp-user-id', '15')

    learning.startFeynmanTuteeChallenge.mockResolvedValueOnce({
      available: true,
      sessionId: 'tutee-algobo-1',
      round: 1,
      knowledgePoint: '需求分析',
      tuteeNote: '我记的是：「软件需求规格说明书」输出「需求分析」。',
      tuteeQuestion: '学长，这句顺序对吗？',
      hintPrompt: '留意先后产出关系。',
      masteredEdgeCount: 1,
      totalEdgeCount: 3,
      beliefGraph: [
        {
          key: 'e1',
          subject: '需求分析',
          predicate: '使用',
          object: '数据流图DFD',
          status: 'LEARNED',
          currentClaim: '我知道需求分析阶段可以使用数据流图刻画数据流转。',
        },
        {
          key: 'e2',
          subject: '软件需求规格说明书',
          predicate: '输出',
          object: '需求分析',
          status: 'MISCONCEIVED',
          currentClaim: '我以为是规格说明书输出需求分析。',
        },
        {
          key: 'e3',
          subject: '需求分析',
          predicate: '约束',
          object: '？(待你讲解点亮)',
          status: 'UNTESTED',
          currentClaim: '关于「需求分析」的「约束」关联，我还没学明白',
        },
      ],
    })

    learning.verifyFeynmanTuteeCritique.mockResolvedValueOnce({
      sessionId: 'tutee-algobo-1',
      round: 1,
      knowledgePoint: '需求分析',
      errorDetected: true,
      conceptRepaired: false,
      coveredCount: 1,
      missingCount: 1,
      misconceptionCount: 1,
      comprehensionScore: 60,
      flawTypeLabel: '先后方向颠倒',
      groundTruthTriple: {
        subject: '需求分析',
        predicate: '输出',
        object: '软件需求规格说明书',
        score: 1,
      },
      tuteeReply: '我知道错了，但我还是没太听懂为什么这样排序。',
      diagnosticFeedback: '已指出错误，但缺少因果解释。',
      canTryAnotherFlaw: true,
      masteredEdgeCount: 2,
      totalEdgeCount: 3,
      beliefGraph: [
        {
          key: 'e1',
          subject: '需求分析',
          predicate: '使用',
          object: '数据流图DFD',
          status: 'LEARNED',
          currentClaim: '我知道需求分析阶段可以使用数据流图刻画数据流转。',
        },
        {
          key: 'e2',
          subject: '需求分析',
          predicate: '输出',
          object: '软件需求规格说明书',
          status: 'LEARNED',
          currentClaim: '原来需求分析阶段输出软件需求规格说明书。',
        },
        {
          key: 'e3',
          subject: '需求分析',
          predicate: '约束',
          object: '？(待你讲解点亮)',
          status: 'UNTESTED',
          currentClaim: '关于「需求分析」的「约束」关联，我还没学明白',
        },
      ],
      teachingHelper: {
        patternCode: 'COMMANDING',
        patternLabel: '指令灌输倾向',
        tone: 'warning',
        guidance: '建议补充“因为……”阐明阶段产出的因果作用，帮助学伴建立深层理解。',
        suggestedPrompts: ['因为需求分析先冻结业务边界，所以最终沉淀为软件需求规格说明书'],
      },
      followUpThoughtQuestion: '如果跳过需求规格说明书评审直接进入编码，会对后续验收测试造成什么影响？',
    })

    learning.runFeynmanTuteeQuiz.mockResolvedValueOnce({
      sessionId: 'tutee-algobo-1',
      knowledgePoint: '需求分析',
      totalQuestions: 3,
      correctCount: 1,
      masteryScorePercent: 33,
      allPassed: false,
      summaryText: '学伴独立完成了 3 道辨析题，答对 1 题，仍有未消除迷思与盲区待你继续点亮。',
      items: [
        {
          index: 1,
          targetRelationLabel: '需求分析 · 使用工具',
          stem: '关于需求分析阶段常用的建模工具，哪项表述准确？',
          options: [
            { key: 'A', text: '需求分析使用数据流图DFD' },
            { key: 'B', text: '数据流图DFD排斥需求分析' },
          ],
          tuteeSelectedKey: 'A',
          tuteeCorrect: true,
          beliefStatusUsed: 'LEARNED',
          tuteeReasoning: '刚才你教过我需求分析可以使用数据流图刻画数据流转，所以我选 A。',
          remediationTip: null,
        },
        {
          index: 2,
          targetRelationLabel: '需求分析 · 阶段产出',
          stem: '关于需求分析与规格说明书的先后关系，哪项正确？',
          options: [
            { key: 'A', text: '需求分析输出软件需求规格说明书' },
            { key: 'B', text: '软件需求规格说明书输出需求分析' },
          ],
          tuteeSelectedKey: 'B',
          tuteeCorrect: false,
          beliefStatusUsed: 'MISCONCEIVED',
          tuteeReasoning: '我笔记里还是觉得规格说明书在前面，所以选了 B。',
          remediationTip: '学伴在该产出方向上仍受旧迷思影响，请回到笔记纠偏区用因果逻辑讲清楚。',
        },
        {
          index: 3,
          targetRelationLabel: '需求分析 · 边界约束',
          stem: '关于需求分析的约束对象，哪项表述准确？',
          options: [
            { key: 'A', text: '需求分析约束系统架构边界' },
            { key: 'B', text: '需求分析与系统边界无关' },
          ],
          tuteeSelectedKey: 'B',
          tuteeCorrect: false,
          beliefStatusUsed: 'UNTESTED',
          tuteeReasoning: '这部分关联你还没给我讲过，我拿不准选错了。',
          remediationTip: '该关联尚属未讲解盲区，继续向学伴补充相关概念关系即可点亮。',
        },
      ],
    })

    const { wrapper } = await mountPanel({ initialKnowledgePoint: '需求分析', courseId: 3 })
    await wrapper.get('[data-testid="feynman-mode-tutee"]').trigger('click')
    await wrapper.get('[data-testid="feynman-tutee-start-btn"]').trigger('click')
    await flushPromises()

    const beliefPanel = wrapper.get('[data-testid="tutee-belief-graph"]')
    expect(beliefPanel.text()).toContain('已教会点亮 1 / 3 条概念关联')
    expect(beliefPanel.text()).toContain('已点亮')
    expect(beliefPanel.text()).toContain('待纠偏迷思')
    expect(beliefPanel.text()).toContain('待讲解盲区')
    expect(beliefPanel.text()).toContain('关于「需求分析」的「约束」关联，我还没学明白')

    // 提交简短指令式纠偏，触发 Teaching Helper 反馈与点亮更新
    await wrapper.get('[data-testid="feynman-tutee-critique-input"]').setValue('不对，反了！')
    await wrapper.get('[data-testid="feynman-tutee-verify-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="tutee-belief-graph"]').text()).toContain('已教会点亮 2 / 3 条概念关联')
    const helperPanel = wrapper.get('[data-testid="tutee-teaching-helper"]')
    expect(helperPanel.text()).toContain('指令灌输倾向')
    expect(helperPanel.text()).toContain('如果跳过需求规格说明书评审直接进入编码')

    // 点击启发短语芯片一键填入纠偏框
    await helperPanel.get('[data-testid="tutee-helper-prompt-0"]').trigger('click')
    expect((wrapper.get('[data-testid="feynman-tutee-critique-input"]').element as HTMLTextAreaElement).value).toContain(
      '因为需求分析先冻结业务边界',
    )

    // 派学伴参加随堂小测
    await wrapper.get('[data-testid="tutee-start-quiz-btn"]').trigger('click')
    await flushPromises()

    expect(learning.runFeynmanTuteeQuiz).toHaveBeenCalledWith({
      sessionId: 'tutee-algobo-1',
      knowledgePoint: '需求分析',
    })
    const quizPanel = wrapper.get('[data-testid="tutee-quiz-panel"]')
    expect(quizPanel.text()).toContain('依赖已教会知识')
    expect(quizPanel.text()).toContain('受未消除迷思误导')
    expect(quizPanel.text()).toContain('因尚未讲到而卡壳')
    expect(quizPanel.text()).toContain('继续教学伴补齐薄弱关联')

    // 切号/登出同步清空 tuteeQuizResult
    localStorage.removeItem('slp-access-token')
    window.dispatchEvent(new Event('session:changed'))
    await flushPromises()
    expect(wrapper.find('[data-testid="tutee-quiz-panel"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="tutee-belief-graph"]').exists()).toBe(false)

    wrapper.unmount()
  })
})
