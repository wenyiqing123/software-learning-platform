import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { describe, expect, it, vi, beforeEach } from 'vitest'
import MermaidModelingDiagnosticPanel from '../components/MermaidModelingDiagnosticPanel.vue'
import CodeReviewClinicPanel from '../components/CodeReviewClinicPanel.vue'
import FadedWorkedExampleModal from '../components/FadedWorkedExampleModal.vue'
import TeachingMisconceptionOverlayPanel from '../components/TeachingMisconceptionOverlayPanel.vue'
import TutorCounterfactualChip from '../components/TutorCounterfactualChip.vue'

const apiMock = vi.hoisted(() => ({
  listCodeClinicCases: vi.fn(),
  evaluateCodeClinic: vi.fn(),
  generateFadedExample: vi.fn(),
  verifyFadedExample: vi.fn(),
  generateCounterfactualChallenge: vi.fn(),
  verifyCounterfactualChallenge: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: apiMock,
  apiError: (_cause: unknown, fallback: string) => fallback,
}))

beforeEach(() => {
  vi.resetAllMocks()
})

describe('Stage 11 SE pedagogy and optimization components', () => {
  it('renders MermaidModelingDiagnosticPanel issues and Socratic prompt', () => {
    const wrapper = mount(MermaidModelingDiagnosticPanel, {
      props: {
        result: {
          topic: '需求分析',
          graphAvailable: true,
          evidenceCount: 3,
          evidenceTriples: ['需求分析 — 先修 — 软件设计'],
          diagnostic: {
            diagramType: 'FLOWCHART',
            syntaxValid: true,
            nodeCount: 2,
            edgeCount: 1,
            score: 75,
            conceptCoverage: 0.67,
            coveredConcepts: ['需求分析', '软件设计'],
            missingConceptHints: ['可思考「软…试」相关职责在当前模型中的位置'],
            issues: [{
              code: 'RELATION_DIRECTION_REVERSED',
              severity: 'ERROR',
              summary: '箭头方向与课程图谱存在冲突：软件设计 → 需求分析',
              hint: '请复核两者先后关系方向是否画反。',
              relatedNodes: ['软件设计', '需求分析'],
            }],
            socraticPrompts: ['对照关系「先修」的语义，应当是谁指向谁？'],
          },
        },
      },
    })
    expect(wrapper.get('[data-testid="mmd-diagnostic-score"]').text()).toBe('75 分')
    expect(wrapper.text()).toContain('箭头方向与课程图谱存在冲突')
    expect(wrapper.text()).toContain('先修')
  })

  it('loads CodeReviewClinicPanel cases, toggles lines, and renders counterfactual diff on submit', async () => {
    apiMock.listCodeClinicCases.mockResolvedValue([{
      caseId: 'sql-concat-injection',
      title: '动态字符串拼接 SQL 查询',
      language: 'java',
      difficulty: '进阶',
      scenario: '请定位高危行并给出修复思路。',
      lines: [
        { lineNo: 1, text: 'public User findByName(String username) {' },
        { lineNo: 2, text: '    String sql = "SELECT * FROM users WHERE name = \'" + username;' },
      ],
      principleOptions: ['安全编码 / 防 SQL 注入', '开闭原则 (OCP)'],
    }])
    apiMock.evaluateCodeClinic.mockResolvedValue({
      evaluation: {
        caseId: 'sql-concat-injection',
        score: 95,
        principleMatched: true,
        expectedPrinciple: '安全编码 / 防 SQL 注入',
        matchedLines: [2],
        missedLines: [],
        lineF1: 1,
        matchedKeywords: ['PreparedStatement'],
        missedKeywords: [],
        diagnosisSummary: '走查准确度良好。',
        beforeSnippet: '拼接 SQL',
        afterSnippet: '使用 PreparedStatement 占位符',
        counterfactualExplanation: '反事实对比：参数化预编译始终将输入视为纯字面量。',
        relatedConcepts: ['SQL注入'],
      },
      graphAvailable: true,
      evidenceTriples: ['SQL注入 — 防护方式 — 参数化查询'],
    })

    const wrapper = mount(CodeReviewClinicPanel)
    await flushPromises()
    await wrapper.get('[data-testid="clinic-line-2"]').trigger('click')
    await wrapper.get('[data-testid="clinic-principle-select"]').setValue('安全编码 / 防 SQL 注入')
    await wrapper.get('[data-testid="clinic-refactor-input"]').setValue('使用 PreparedStatement 参数化')
    await wrapper.get('[data-testid="clinic-submit-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="clinic-result-panel"]').text()).toContain('95 分')
    expect(wrapper.text()).toContain('使用 PreparedStatement 占位符')
    expect(wrapper.text()).toContain('参数化查询')
  })

  it('walks through FadedWorkedExampleModal stages and verifies answer', async () => {
    apiMock.generateFadedExample.mockResolvedValue({
      sessionId: 'fade_demo',
      topic: '需求分析',
      graphAvailable: true,
      stage1Chain: [
        { stepOrder: 1, subject: '需求分析', predicate: '输出', object: '需求规格说明书', explanation: '步骤 1' },
      ],
      stage2Prompt: '请补全中间步骤概念',
      stage2Options: [
        { key: 'A', text: '需求规格说明书' },
        { key: 'B', text: '回归测试' },
      ],
      stage3Prompt: '独立迁移题',
      stage3Options: [
        { key: 'A', text: '正确关系' },
        { key: 'B', text: '错误关系' },
      ],
      academicNote: '本练习基于 Sweller 样例与渐隐效应设计分步支架，不构成认知负荷变化的普遍因果结论。',
    })
    apiMock.verifyFadedExample.mockResolvedValue({
      sessionId: 'fade_demo',
      stage: 2,
      correct: true,
      feedback: '补全正确！',
      expectedHint: '',
    })

    const wrapper = mount(FadedWorkedExampleModal, {
      props: { open: true, topic: '需求分析' },
      global: { stubs: { SpringModal: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('需求规格说明书')
    await wrapper.get('[data-testid="fade-tab-stage-2"]').trigger('click')
    await wrapper.get('[data-testid="fade-s2-opt-A"]').trigger('click')
    await wrapper.get('[data-testid="fade-s2-verify-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="fade-s2-feedback"]').text()).toContain('补全正确！')
  })

  it('renders TeachingMisconceptionOverlayPanel and navigates to variant factory with prefill query', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: { template: '<div />' } },
        { path: '/admin/content', component: { template: '<div />' } },
      ],
    })
    await router.push('/')
    await router.isReady()

    const wrapper = mount(TeachingMisconceptionOverlayPanel, {
      props: {
        overlay: {
          courseId: 2,
          courseName: '软件测试',
          days: 7,
          nodes: [{
            knowledgePointId: 12,
            knowledgePointName: '边界值分析',
            averageMastery: 28.5,
            wrongCount: 9,
            wrongLearners: 5,
            commonErrorType: '概念混淆',
            stuckTriple: '边界值分析 → 补充 → 等价类划分',
            heatScore: 83,
            recommendedActions: ['预填定向微课', '生成变式草稿题'],
          }],
          edges: [],
          briefNotice: '仅展示匿名班级聚合热度。',
        },
      },
      global: { plugins: [router] },
    })

    expect(wrapper.text()).toContain('边界值分析')
    expect(wrapper.text()).toContain('风险热度 83')
    await wrapper.get('[data-testid="overlay-variant-btn"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toContain('variantTopic=')
  })

  it('expands TutorCounterfactualChip and verifies reasoning', async () => {
    apiMock.generateCounterfactualChallenge.mockResolvedValue({
      challengeId: 'cf_demo',
      anchorSubject: '集成测试',
      anchorPredicate: '依赖',
      anchorObject: '单元测试',
      scenarioPrompt: '若取消单元测试依赖，会产生什么失效风险？',
      guidingHint: '围绕失效影响与补救措施作答。',
    })
    apiMock.verifyCounterfactualChallenge.mockResolvedValue({
      challengeId: 'cf_demo',
      passed: true,
      score: 100,
      feedback: '推理扎实！',
      expectedMechanism: '需补充隔离兜底。',
    })

    const wrapper = mount(TutorCounterfactualChip, {
      props: {
        triples: [
          { subject: '集成测试', predicate: '依赖', object: '单元测试' },
          { subject: '软件测试', predicate: '包含', object: '集成测试' },
        ],
      },
    })
    await wrapper.get('[data-testid="cf-trigger-btn"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="cf-reasoning-input"]').setValue('取消单元测试会导致失效风险并需隔离测试兜底')
    await wrapper.get('[data-testid="cf-submit-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="cf-verdict"]').text()).toContain('100 分')
  })
})
