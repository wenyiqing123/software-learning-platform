import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const source = (relativePath: string) => readFileSync(resolve(process.cwd(), relativePath), 'utf8')

describe('thesis compliance guards', () => {
  it('keeps ranked fixed system prompt identifiers and constraint text out of browser sources', () => {
    const browserSource = [
      'src/views/TutorView.vue',
      'src/components/TutorAnswerCard.vue',
      'src/components/TutorAgentTracePanel.vue',
      'src/components/TutorHitlProposalCard.vue',
      'src/components/TutorWorkspaceDrawer.vue',
      'src/components/TutorComposer.vue',
      'src/components/TutorMessageList.vue',
      'src/components/FeynmanTeachBackPanel.vue',
      'src/components/ExperimentResultGrid.vue',
      'src/views/ExperimentsView.vue',
      'src/views/AdminAgentObservabilityView.vue',
      'src/views/AdminPptPipelineView.vue',
      'src/domain/agentRuntime.ts',
    ].map(source).join('\n')
    const markers = [
      ['GROUNDED', '_ANSWER_', 'V', '3'].join(''),
      ['EVIDENCE', '_SELECTION_', 'V', '1'].join(''),
    ]
    expect(markers.every(marker => !browserSource.includes(marker))).toBe(true)
    expect(browserSource).not.toContain('每条答案必须明确包含对应三元组')
    expect(browserSource).not.toContain('只输出 JSON，不输出标题、Markdown 或分析')
  })

  it('keeps academic wording within the approved non-conclusive boundary', () => {
    const copy = [
      'src/views/DashboardView.vue',
      'src/views/RecommendationsView.vue',
      'src/components/CognitivePathwayPanel.vue',
      'src/views/StudyPlanView.vue',
      'src/components/TutorStepHintCard.vue',
      'src/views/EvaluationView.vue',
      'src/views/LoginView.vue',
      'src/views/LearningReportView.vue',
      'src/components/StudyPortfolioHandoutPanel.vue',
      'src/components/TutorAgentTracePanel.vue',
      'src/components/TutorHitlProposalCard.vue',
      'src/components/TutorWorkspaceDrawer.vue',
      'src/components/FeynmanTeachBackPanel.vue',
      'src/domain/reviewHandout.ts',
      'src/domain/agentRuntime.ts',
      'src/views/AdminContentCenterView.vue',
      'src/views/AdminExperimentCenterView.vue',
      'src/views/AdminAgentObservabilityView.vue',
      'src/views/AdminPptPipelineView.vue',
      'src/views/AdminUnresolvedQuestionsView.vue',
      'src/views/TeachingDashboardView.vue',
      'src/views/EvaluationAdminView.vue',
      'src/views/MicroLessonAdminView.vue',
      'src/views/ExperimentTaskAdminView.vue',
      'src/components/TeacherQaCopilotBar.vue',
      'src/components/QuestionBankVariantFactoryPanel.vue',
      'src/components/ObservabilitySimulacraPanel.vue',
      'src/components/DialogueTrajectoryPanel.vue',
      'src/components/ConceptMapBuilderPanel.vue',
      'src/components/GoalSkillGapPanel.vue',
      'src/components/CaseRubricPracticePanel.vue',
      'src/components/TutorDebateSandboxPanel.vue',
      'src/components/MermaidModelingDiagnosticPanel.vue',
      'src/components/CodeReviewClinicPanel.vue',
      'src/components/FadedWorkedExampleModal.vue',
      'src/components/TeachingMisconceptionOverlayPanel.vue',
      'src/components/TutorCounterfactualChip.vue',
      'src/components/BlackBoxTestLabPanel.vue',
      'src/components/SrsAmbiguityClinicPanel.vue',
      'src/components/KgParsonsPuzzlePanel.vue',
      'src/components/SeLifecycleStudioPanel.vue',
      'src/components/MasteryRoadmapBoard.vue',
    ].map(source).join('\n')
    for (const phrase of ['机器学习知识追踪', 'AI 预测掌握度', '采集生理信号', '已证明降低认知负荷', '系统已降低认知负荷', 'SM-2', '系统提示词']) {
      expect(copy).not.toContain(phrase)
    }
  })

  it('uses explicit graph dependency states and never seeds a fake graph on failure', () => {
    const graph = source('src/views/GraphView.vue')
    const mastery = source('src/views/MasteryMapView.vue')
    const viewport = source('src/components/VisualizationViewport.vue')
    expect(graph).toContain('available: false')
    expect(graph).toContain('知识服务暂时不可用')
    expect(graph).toContain('nodes: [], edges: [], evidence: [], available: false')
    expect(mastery).toContain('本视图不伪造 NebulaGraph 证据')
    expect(viewport).toContain('等待知识服务连接')
    expect(viewport).toContain('可视化数据暂时不可用')
  })

  it('keeps failed experiment answers out of successful result rendering', () => {
    const grid = source('src/components/ExperimentResultGrid.vue')
    expect(grid).toContain("result.error ? '失败' : '成功'")
    expect(grid).toContain('v-else class="compare-answer"')
    expect(grid).toContain("result.mode !== 'RANKED'")
    expect(grid).toContain('!isRankedMode(result.mode, result.resultKey)')
  })

  it('keeps guide and README free from inaccurate SM-2 claims while retaining decay wording', () => {
    const guide = source('src/views/StudentGuideView.vue')
    const readme = source('../README.md')
    expect(guide).not.toContain('SM-2')
    expect(readme).not.toContain('SM-2')
    expect(guide).toContain('14 天记忆半衰期')
  })

  it('labels KG-FVA faithfulness as symbolic rule proxy and avoids causal claims in IE-STAT views', () => {
    const tutorCard = source('src/components/TutorAnswerCard.vue')
    const obsView = source('src/views/AdminAgentObservabilityView.vue')
    const evalAdmin = source('src/views/EvaluationAdminView.vue')
    const expGrid = source('src/components/ExperimentResultGrid.vue')
    const expView = source('src/views/ExperimentsView.vue')

    expect(tutorCard).toContain('符号证据忠实度（规则代理）')
    expect(obsView).toContain('符号证据忠实度核验（规则代理）')
    expect(expGrid).toContain('符号忠实度（规则代理）')
    expect(evalAdmin).toContain('不构成普遍因果结论')
    for (const content of [tutorCard, obsView, evalAdmin, expGrid, expView]) {
      expect(content).not.toContain('DeBERTa')
      expect(content).not.toContain('SM-2')
      expect(content).not.toContain('已证明降低认知负荷')
      expect(content).not.toContain('机器学习知识追踪')
      expect(content).not.toContain('系统提示词')
    }
  })
})
