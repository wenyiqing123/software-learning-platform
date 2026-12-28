import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AdminAgentObservabilityView from './AdminAgentObservabilityView.vue'
import type { AgentObservabilityOverview } from '../api/types'

const learning = vi.hoisted(() => ({
  fetchAgentObservabilityOverview: vi.fn(),
  fetchLatestGoldenEval: vi.fn(),
  runGoldenEval: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: learning,
  apiError: vi.fn((err: any, fallback?: string) => err?.message || fallback || '请求失败'),
}))

function sampleOverview(overrides: Partial<AgentObservabilityOverview> = {}): AgentObservabilityOverview {
  return {
    runtime: {
      agentscopeEnabled: true,
      sessionStoreMode: 'redis',
      studioEnabled: false,
      studioStatus: 'DISABLED',
      studioUrlConfigured: true,
      studioProject: 'software-learning-platform',
      droppedStudioReports: 0,
      lastStudioReportAt: null,
      lastStudioErrorSummary: '',
    },
    summary: {
      totalRuns: 12,
      successRuns: 10,
      failedRuns: 1,
      degradedRuns: 1,
      avgDurationMs: 420,
      p95DurationMs: 910,
      totalEstimatedTokens: 6420,
      socraticRuns: 4,
      socraticRatio: 33.3,
      feynmanRuns: 3,
      feynmanConvergedCount: 2,
    },
    subAgents: [
      { agentName: 'LearnerContextAnalyst', displayLabel: '学情诊断专员', invocations: 8 },
      { agentName: 'GraphEvidenceCoach', displayLabel: '图谱核查专员', invocations: 9 },
    ],
    tools: [
      {
        toolName: 'retrieve_course_knowledge_graph',
        displayLabel: '检索课程知识图谱',
        calls: 9,
        successCalls: 8,
        errorCalls: 1,
        blockedCalls: 0,
        askingCalls: 0,
        successRate: 88.9,
        avgDurationMs: 86,
        p95DurationMs: 195,
      },
      {
        toolName: 'propose_create_learning_note',
        displayLabel: '提议保存学习笔记',
        calls: 3,
        successCalls: 0,
        errorCalls: 0,
        blockedCalls: 0,
        askingCalls: 3,
        successRate: 100,
        avgDurationMs: 14,
        p95DurationMs: 20,
      },
    ],
    hitl: {
      totalProposals: 5,
      pendingCount: 1,
      approvedCount: 3,
      rejectedCount: 1,
      expiredCount: 0,
      failedCount: 0,
      approvalRate: 75,
    },
    recentTraces: [
      {
        traceId: 'trace-obs-9001',
        anonSessionTag: 'STU-9A2F10',
        activityType: 'TUTOR_STREAM',
        engine: 'agentscope-v3',
        socraticMode: true,
        delegatedAgents: ['LearnerContextAnalyst', 'GraphEvidenceCoach'],
        toolCount: 3,
        durationMs: 580,
        estimatedTokens: 740,
        status: 'SUCCESS',
        hitlActionType: 'CREATE_LEARNING_NOTE',
        hitlOutcome: 'APPROVED',
        timestamp: '2026-12-15T06:00:00Z',
      },
    ],
    complianceNotice: '仅展示去标识化运行摘要、工具耗时与审批计数；不含后台约束模板文本、学生对话原文、附件载荷与题库答案。',
    generatedAt: '2026-12-15T06:05:00Z',
    ...overrides,
  }
}

describe('AdminAgentObservabilityView', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    learning.fetchAgentObservabilityOverview.mockResolvedValue(sampleOverview())
    learning.fetchLatestGoldenEval.mockResolvedValue({ available: false, report: null })
    learning.runGoldenEval.mockResolvedValue({
      available: true,
      report: {
        benchmarkVersion: '2026.4-Golden-54',
        evaluatedAt: '2026-12-28T04:00:00Z',
        totalCases: 54,
        passedCases: 54,
        passRate: 1,
        macroF1: 1,
        durationMs: 22,
        suites: [
          {
            suiteKey: 'INTENT_ROUTING',
            suiteLabel: '混合意图识别与动态工具裁剪（6 类）',
            primaryMetricLabel: 'Macro-F1',
            totalCases: 12,
            passedCases: 12,
            accuracy: 1,
            precision: 1,
            recall: 1,
            f1Score: 1,
            durationMs: 4,
          },
        ],
        failures: [],
      },
    })
    Object.assign(navigator, {
      clipboard: {
        writeText: vi.fn().mockResolvedValue(undefined),
      },
    })
  })

  it('renders runtime health, KPIs, tools table, HITL bars, sanitized traces and supports limit change + trace copy', async () => {
    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    expect(learning.fetchAgentObservabilityOverview).toHaveBeenCalledWith(30)
    expect(wrapper.find('h1').exists()).toBe(false)
    expect(wrapper.get('[data-testid="agent-obs-runtime-strip"]').text()).toContain('AgentScope 2.0.5 已启用')
    expect(wrapper.get('[data-testid="agent-obs-studio-status"]').text()).toContain('Studio 未启用')
    expect(wrapper.get('[data-testid="agent-obs-kpi-grid"]').text()).toContain('12')
    expect(wrapper.get('[data-testid="agent-obs-kpi-grid"]').text()).toContain('910 ms')
    expect(wrapper.get('[data-testid="agent-obs-kpi-grid"]').text()).toContain('75%')
    expect(wrapper.get('[data-testid="agent-obs-tools-panel"]').text()).toContain('检索课程知识图谱')
    expect(wrapper.get('[data-testid="agent-obs-hitl-panel"]').text()).toContain('已批准执行')
    expect(wrapper.get('[data-testid="agent-obs-traces-panel"]').text()).toContain('STU-9A2F10')
    expect(wrapper.get('[data-testid="agent-obs-compliance-note"]').text()).not.toContain('系统提示词')

    await wrapper.get('[data-testid="agent-obs-copy-trace"]').trigger('click')
    expect(navigator.clipboard.writeText).toHaveBeenCalledWith('trace-obs-9001')
    expect(wrapper.get('[data-testid="agent-obs-copy-trace"]').text()).toContain('已复制')

    await wrapper.get('[data-testid="agent-obs-limit"]').setValue('50')
    await flushPromises()
    expect(learning.fetchAgentObservabilityOverview).toHaveBeenLastCalledWith(50)

    await wrapper.get('[data-testid="agent-obs-refresh"]').trigger('click')
    await flushPromises()
    expect(learning.fetchAgentObservabilityOverview).toHaveBeenCalledTimes(3)
    wrapper.unmount()
  })

  it('renders empty state when no samples recorded and alert when request fails', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      summary: {
        totalRuns: 0,
        successRuns: 0,
        failedRuns: 0,
        degradedRuns: 0,
        avgDurationMs: 0,
        p95DurationMs: 0,
        totalEstimatedTokens: 0,
        socraticRuns: 0,
        socraticRatio: 0,
        feynmanRuns: 0,
        feynmanConvergedCount: 0,
      },
      subAgents: [],
      tools: [],
      hitl: { totalProposals: 0, pendingCount: 0, approvedCount: 0, rejectedCount: 0, expiredCount: 0, failedCount: 0, approvalRate: 0 },
      recentTraces: [],
    }))

    const emptyWrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()
    expect(emptyWrapper.text()).toContain('暂无智能体运行样本')
    emptyWrapper.unmount()

    learning.fetchAgentObservabilityOverview.mockRejectedValueOnce(new Error('服务暂无权限'))
    const errWrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()
    expect(errWrapper.get('[role="alert"]').text()).toContain('服务暂无权限')
    errWrapper.unmount()
  })

  it('renders hybrid intent routing distribution, tool pruning averages, and plan trace badges cleanly', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      summary: {
        totalRuns: 20,
        successRuns: 18,
        failedRuns: 0,
        degradedRuns: 2,
        avgDurationMs: 610,
        p95DurationMs: 920,
        totalEstimatedTokens: 9600,
        socraticRuns: 4,
        socraticRatio: 20,
        feynmanRuns: 3,
        feynmanConvergedCount: 2,
        routedRuns: 16,
        prunedToolCallsTotal: 96,
        planRuns: 5,
      },
      intents: [
        { intent: 'CONCEPT_QA', displayLabel: '概念辨析与图谱溯源', invocations: 8 },
        { intent: 'DIAGNOSIS_AND_PLAN', displayLabel: '学情诊断与学习规划', invocations: 5 },
        { intent: 'LOCAL_FILE_INSPECT', displayLabel: '本机文档审阅与修订', invocations: 3 },
      ],
      recentTraces: [
        {
          traceId: 'trace-plan-1',
          anonSessionTag: 'STU-77B201',
          activityType: 'TUTOR_STREAM',
          engine: 'agentscope-v3',
          socraticMode: false,
          delegatedAgents: ['LearnerContextAnalyst', 'GraphEvidenceCoach'],
          toolCount: 4,
          durationMs: 740,
          estimatedTokens: 920,
          status: 'SUCCESS',
          routedIntent: 'DIAGNOSIS_AND_PLAN',
          routeSource: 'EXPLICIT',
          prunedToolCount: 8,
          planStatus: 'COMPLETED',
          timestamp: '2026-12-17T08:00:00Z',
        },
      ],
    }))

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    const intentPanel = wrapper.get('[data-testid="agent-obs-intent-panel"]')
    expect(intentPanel.text()).toContain('16 次')
    expect(intentPanel.text()).toContain('96 次')
    expect(intentPanel.text()).toContain('6 个')
    expect(intentPanel.text()).toContain('5 次')
    expect(wrapper.get('[data-testid="agent-obs-intent-CONCEPT_QA"]').text()).toContain('8 次 (50%)')
    expect(wrapper.get('[data-testid="agent-obs-trace-row"]').text()).toContain("'/' 指令")
    expect(wrapper.get('[data-testid="agent-obs-trace-row"]').text()).toContain('已裁剪 8 工具')
    expect(wrapper.get('[data-testid="agent-obs-trace-row"]').text()).toContain('多步规划·已完成')
    wrapper.unmount()
  })

  it('renders four-domain bulkhead load, three-category stop reasons, tool governance retries, offload, and checkpoint/steer stats', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      runtimeResilience: {
        bulkheads: [
          {
            domain: 'INTERACTIVE_QA',
            displayLabel: '交互问答快通道',
            maxConcurrent: 16,
            activeCount: 4,
            waiterCount: 1,
            acceptedCount: 120,
            rejectedCount: 2,
            p95WaitMs: 38,
          },
          {
            domain: 'TOOL_FANOUT',
            displayLabel: '并行子智能体扇出',
            maxConcurrent: 24,
            activeCount: 6,
            waiterCount: 0,
            acceptedCount: 80,
            rejectedCount: 0,
            p95WaitMs: 24,
          },
          {
            domain: 'PPT_PIPELINE',
            displayLabel: 'PPT 建课异步流水线',
            maxConcurrent: 2,
            activeCount: 2,
            waiterCount: 3,
            acceptedCount: 10,
            rejectedCount: 5,
            p95WaitMs: 420,
          },
          {
            domain: 'COMPARE_EXPERIMENT',
            displayLabel: '对照实验隔离槽位',
            maxConcurrent: 2,
            activeCount: 1,
            waiterCount: 0,
            acceptedCount: 6,
            rejectedCount: 1,
            p95WaitMs: 95,
          },
        ],
        stopReasons: {
          FINAL_ANSWER: 14,
          USER_STEER_ABORT: 2,
          LOOP_DETECTED: 1,
          KNOWLEDGE_UNAVAILABLE: 1,
        },
        toolGovernance: {
          preValidationRejects: 3,
          transientErrors: 4,
          validationErrors: 2,
          fatalErrors: 1,
          retryAttempts: 4,
          retrySuccesses: 3,
          loopDetections: 1,
          circuitBreaks: 0,
        },
        contextOffload: {
          offloadCount: 6,
          offloadReadCount: 2,
          totalOffloadedChars: 24800,
        },
        contextCompaction: {
          triggeredCount: 5,
          droppedMessagesTotal: 28,
          charsBeforeTotal: 14200,
          charsAfterTotal: 6800,
          asyncRuns: 4,
          asyncSuccesses: 3,
          asyncFallbacks: 1,
        },
        checkpointAndSteer: {
          checkpointSaves: 19,
          steerAppendCount: 3,
          steerRedirectCount: 1,
          steerAbortCount: 2,
          resumeAttempts: 2,
          resumeSuccesses: 2,
        },
      },
      recentTraces: [
        {
          traceId: 'trace-obs-res-1',
          anonSessionTag: 'STU-10C8AA',
          activityType: 'TUTOR_STREAM',
          engine: 'agentscope-v3',
          socraticMode: false,
          delegatedAgents: ['LearnerContextAnalyst', 'GraphEvidenceCoach'],
          toolCount: 4,
          durationMs: 620,
          estimatedTokens: 810,
          status: 'DEGRADED',
          runId: 'run_obs_91',
          stopReason: 'USER_STEER_ABORT',
          timestamp: '2026-12-18T08:00:00Z',
        },
      ],
    }))

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    // 默认在「总览与路由」分段，不堆叠运行时舱壁面板；切到「运行时舱壁」后呈现
    expect(wrapper.find('[data-testid="agent-obs-resilience-panel"]').exists()).toBe(false)
    await wrapper.get('[data-testid="agent-obs-tab-runtime"]').trigger('click')

    const panel = wrapper.get('[data-testid="agent-obs-resilience-panel"]')
    expect(panel.text()).toContain('总放行 216 · 限流拒绝 8')
    expect(wrapper.get('[data-testid="agent-obs-bulkhead-INTERACTIVE_QA"]').text()).toContain('4/16 活跃')
    expect(wrapper.get('[data-testid="agent-obs-bulkhead-PPT_PIPELINE"]').text()).toContain('限流 5')
    expect(wrapper.get('[data-testid="agent-obs-stop-reasons"]').text()).toContain('正常收敛14')
    expect(wrapper.get('[data-testid="agent-obs-stop-USER_STEER_ABORT"]').text()).toContain('学生中途暂停 · 可续跑')
    expect(wrapper.get('[data-testid="agent-obs-governance-chips"]').text()).toContain('3/4')
    expect(wrapper.get('[data-testid="agent-obs-governance-chips"]').text()).toContain('6 / 2 (24800 字)')
    expect(wrapper.get('[data-testid="agent-obs-governance-chips"]').text()).toContain('3/1/2')
    expect(wrapper.get('[data-testid="agent-obs-governance-chips"]').text()).toContain('2/2')
    expect(wrapper.get('[data-testid="agent-obs-compaction-chip"]').text()).toContain('5 次 / 折 28 条（净省 7400 字）')
    expect(wrapper.get('[data-testid="agent-obs-compaction-async-chip"]').text()).toContain('3/1（总 4）')
    expect(wrapper.get('[data-testid="agent-obs-trace-stop-reason"]').text()).toContain('学生中途暂停 · 可续跑')
    expect(wrapper.get('[data-testid="agent-obs-trace-row"]').text()).toContain('run_obs_91')
    expect(wrapper.find('[data-testid="agent-obs-scaffolding-panel"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('renders adaptive metacognitive scaffolding stats and hides panel on legacy snapshots', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      scaffolding: {
        planningTurns: 6,
        monitoringTurns: 11,
        adjustingTurns: 4,
        fadedTurns: 5,
        automationBiasInterceptions: 3,
        completedPmaLoops: 2,
      },
    }))
    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    await wrapper.get('[data-testid="agent-obs-tab-pedagogy"]').trigger('click')
    const panel = wrapper.get('[data-testid="agent-obs-scaffolding-panel"]')
    expect(panel.text()).toContain('6 轮')
    expect(panel.text()).toContain('11 轮')
    expect(panel.text()).toContain('4 轮')
    expect(panel.text()).toContain('5 轮')
    expect(panel.text()).toContain('防盲从拦截 3 次')
    expect(panel.text()).toContain('完成闭环 2 次')
    expect(wrapper.find('[data-testid="agent-obs-faithfulness-panel"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="agent-obs-transition-heatmap"]').text()).toContain('暂未产生阶段跃迁边样本')
    wrapper.unmount()
  })

  it('renders KG-FVA faithfulness metrics, stall recovery rate, adaptation turns, and P->M->A->F transition heatmap', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      faithfulness: {
        auditedRuns: 20,
        verifiedRuns: 15,
        cautionRuns: 3,
        contradictionAlertRuns: 2,
        avgSymbolicEntailment: 0.875,
        avgContradictionRate: 0.05,
        avgNetFidelity: 0.825,
        avgTripleCoverage: 0.78,
        directionInversionCount: 1,
        negationConflictCount: 1,
        qualifierOmittedCount: 2,
        unsupportedNumberCount: 1,
      },
      scaffolding: {
        planningTurns: 6,
        monitoringTurns: 11,
        adjustingTurns: 4,
        fadedTurns: 5,
        automationBiasInterceptions: 3,
        completedPmaLoops: 2,
        loadReducedTurns: 3,
        misconceptionTargetedTurns: 2,
        expertiseFastFadeTurns: 1,
        stallRecoveryRate: 0.75,
        stageTransitions: {
          'NONE->PLANNING': 4,
          'PLANNING->MONITORING': 5,
          'MONITORING->ADJUSTING': 4,
          'ADJUSTING->MONITORING': 2,
          'ADJUSTING->FADED': 1,
          'MONITORING->FADED': 3,
        },
      },
    }))
    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    await wrapper.get('[data-testid="agent-obs-tab-pedagogy"]').trigger('click')
    const fPanel = wrapper.get('[data-testid="agent-obs-faithfulness-panel"]')
    expect(fPanel.text()).toContain('符号证据忠实度核验（规则代理）')
    expect(fPanel.text()).toContain('已核验 20 次 · 通过 15 / 复核 3 / 冲突告警 2')
    expect(fPanel.text()).toContain('87.5%')
    expect(fPanel.text()).toContain('82.5%')
    expect(fPanel.text()).toContain('方向反转')
    expect(fPanel.text()).toContain('限定词遗漏')

    expect(wrapper.get('[data-testid="agent-obs-stall-recovery"]').text()).toContain('75%')
    expect(wrapper.get('[data-testid="agent-obs-scaffolding-panel"]').text()).toContain('分段降载')
    expect(wrapper.get('[data-testid="agent-obs-scaffolding-panel"]').text()).toContain('熟练快退')

    const heatmap = wrapper.get('[data-testid="agent-obs-transition-heatmap"]')
    expect(heatmap.text()).toContain('首次进入 规划 (P)：4')
    expect(heatmap.findAll('tbody tr')).toHaveLength(4)
    expect(heatmap.findAll('tbody td')).toHaveLength(16)
    expect(heatmap.get('td[title="PLANNING->MONITORING：5 次"]').text()).toBe('5')
    wrapper.unmount()
  })

  it('renders EAPD 5-move pedagogical distribution, self-bridged rate, avg convergence turns, and bailout/skip counters', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      scaffolding: {
        planningTurns: 4,
        monitoringTurns: 12,
        adjustingTurns: 5,
        fadedTurns: 9,
        automationBiasInterceptions: 2,
        completedPmaLoops: 7,
        pedagogicalMoves: {
          DIRECT_EXPLAIN: 10,
          FOUNDATION_EXPLAIN_THEN_CHECK: 4,
          TARGETED_LINK_PROBE: 8,
          CONTRASTIVE_CHOICE_HINT: 3,
          BUDGET_BAILOUT_EXPLAIN: 5,
        },
        selfBridgedLoops: 6,
        budgetBailoutLoops: 3,
        userDirectSkipLoops: 2,
        selfBridgedRate: 0.545,
        avgTurnsToConvergence: 1.8,
      },
    }))
    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    await wrapper.get('[data-testid="agent-obs-tab-pedagogy"]').trigger('click')
    const eapd = wrapper.get('[data-testid="agent-obs-eapd-section"]')
    expect(eapd.text()).toContain('单关系靶向追问')
    expect(eapd.text()).toContain('理解预算熔断直讲')
    expect(eapd.text()).toContain('54.5%')
    expect(eapd.text()).toContain('1.8 轮')
    expect(eapd.text()).toContain('熔断 3 · 跳过 2')
    wrapper.unmount()
  })

  it('segments panels into focused tabs and paginates recentTraces when traces exceed 8 items', async () => {
    const twelveTraces = Array.from({ length: 12 }, (_, idx) => ({
      traceId: `trace-page-${idx + 1}`,
      anonSessionTag: `STU-${String(idx + 1).padStart(4, '0')}`,
      activityType: 'TUTOR_STREAM',
      engine: 'agentscope-v3',
      socraticMode: false,
      delegatedAgents: ['GraphEvidenceCoach'],
      toolCount: 2,
      durationMs: 320,
      estimatedTokens: 480,
      status: 'SUCCESS' as const,
      timestamp: '2026-12-26T08:00:00Z',
    }))
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(
      sampleOverview({
        runtimeResilience: {
          bulkheads: [],
          stopReasons: { FINAL_ANSWER: 12 },
          toolGovernance: {
            preValidationRejects: 0,
            transientErrors: 0,
            validationErrors: 0,
            fatalErrors: 0,
            retryAttempts: 0,
            retrySuccesses: 0,
            loopDetections: 0,
            circuitBreaks: 0,
          },
          contextOffload: { offloadCount: 0, offloadReadCount: 0, totalOffloadedChars: 0 },
          checkpointAndSteer: {
            checkpointSaves: 0,
            steerAppendCount: 0,
            steerRedirectCount: 0,
            steerAbortCount: 0,
            resumeAttempts: 0,
            resumeSuccesses: 0,
          },
        },
        scaffolding: {
          planningTurns: 2,
          monitoringTurns: 3,
          adjustingTurns: 1,
          fadedTurns: 1,
          automationBiasInterceptions: 0,
          completedPmaLoops: 1,
        },
        recentTraces: twelveTraces,
      }),
    )

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    // 默认 routing 分段：仅渲染路由/工具/HITL/追踪，隐藏运行时与教学支架面板
    expect(wrapper.find('[data-testid="agent-obs-intent-panel"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="agent-obs-resilience-panel"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="agent-obs-scaffolding-panel"]').exists()).toBe(false)

    // 最近追踪列表默认每页 8 条
    expect(wrapper.findAll('[data-testid="agent-obs-trace-row"]')).toHaveLength(8)
    expect(wrapper.get('[data-testid="agent-obs-traces-pagination"]').text()).toContain('第 1 / 2 页')
    await wrapper.get('[data-testid="agent-obs-traces-next"]').trigger('click')
    expect(wrapper.findAll('[data-testid="agent-obs-trace-row"]')).toHaveLength(4)
    expect(wrapper.text()).toContain('STU-0012')

    // 切到「全部展开」分段可同时查看所有面板
    await wrapper.get('[data-testid="agent-obs-tab-all"]').trigger('click')
    expect(wrapper.find('[data-testid="agent-obs-intent-panel"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="agent-obs-resilience-panel"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="agent-obs-scaffolding-panel"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('exports a de-identified JSON snapshot with safe object URL cleanup', async () => {
    vi.useFakeTimers()
    const createObjectURL = vi.fn(() => 'blob:obs-snapshot')
    const revokeObjectURL = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, writable: true, value: createObjectURL })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, writable: true, value: revokeObjectURL })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    await wrapper.get('[data-testid="agent-obs-export-json"]').trigger('click')
    expect(createObjectURL).toHaveBeenCalledTimes(1)
    expect(clickSpy).toHaveBeenCalledTimes(1)
    expect(revokeObjectURL).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1000)
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:obs-snapshot')
    expect(wrapper.get('[data-testid="agent-obs-export-notice"]').text()).toContain('已导出脱敏智能体运行观测 JSON 快照')

    clickSpy.mockRestore()
    vi.useRealTimers()
    wrapper.unmount()
  })

  it('caps heatmap intensity at 48%, ignores RUNNING in SYSTEM_ERROR, and reports clipboard failures honestly', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      scaffolding: {
        planningTurns: 4,
        monitoringTurns: 3,
        adjustingTurns: 2,
        fadedTurns: 1,
        automationBiasInterceptions: 1,
        completedPmaLoops: 1,
        stageTransitions: { 'PLANNING->MONITORING': 10, 'MONITORING->FADED': 2 },
      },
      runtimeResilience: {
        bulkheads: [],
        stopReasons: { RUNNING: 2, COMPLETED: 5 },
        toolGovernance: {
          preValidationRejects: 0,
          transientErrors: 0,
          validationErrors: 0,
          fatalErrors: 0,
          retryAttempts: 0,
          retrySuccesses: 0,
          loopDetections: 0,
          circuitBreaks: 0,
        },
        contextOffload: { offloadCount: 0, offloadReadCount: 0, totalOffloadedChars: 0 },
        checkpointAndSteer: {
          checkpointSaves: 0,
          steerAppendCount: 0,
          steerRedirectCount: 0,
          steerAbortCount: 0,
          resumeAttempts: 0,
          resumeSuccesses: 0,
        },
      },
      hitl: { totalProposals: 10, approvedCount: 7, rejectedCount: 3, pendingCount: 0, expiredCount: 0, failedCount: 0, approvalRate: 70 },
    }))
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText: vi.fn().mockRejectedValueOnce(new Error('denied')) },
    })

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    expect(wrapper.get('.obs-hitl-bar').attributes('aria-label')).toContain('已批准执行 7 项（70%）')

    await wrapper.get('[data-testid="agent-obs-tab-all"]').trigger('click')
    const stopCatText = wrapper.get('[data-testid="agent-obs-stop-reasons"]').text()
    expect(stopCatText).not.toContain('系统异常降级 2')

    const heatCell = wrapper.get('td[title^="PLANNING->MONITORING"]')
    expect(heatCell.attributes('style')).toContain('48%')
    expect(heatCell.attributes('style')).not.toContain('72%')

    await wrapper.get('[data-testid="agent-obs-copy-trace"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="agent-obs-copy-error"]').text()).toContain('复制 Trace ID 失败')
    wrapper.unmount()
  })

  it('cross-filters recent traces by intent, stop reason, and heatmap transition cell with clear reset', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      intents: [
        { intent: 'CONCEPT_QA', displayLabel: '概念辨析与图谱溯源', invocations: 2 },
        { intent: 'DIAGNOSIS_AND_PLAN', displayLabel: '学情诊断与学习规划', invocations: 1 },
      ],
      faithfulness: {
        auditedRuns: 4,
        verifiedRuns: 2,
        cautionRuns: 1,
        contradictionAlertRuns: 1,
        avgSymbolicEntailment: 0.75,
        avgContradictionRate: 0.125,
        avgNetFidelity: 0.625,
        avgTripleCoverage: 0.8,
        directionInversionCount: 1,
        negationConflictCount: 0,
        qualifierOmittedCount: 1,
        unsupportedNumberCount: 0,
        cragCorrectCount: 5,
        cragAmbiguousCount: 2,
        cragIncorrectRewrittenCount: 1,
        cragIncorrectFallbackCount: 1,
        patchTriggeredCount: 2,
        patchEmittedCount: 2,
      },
      scaffolding: {
        planningTurns: 2,
        monitoringTurns: 3,
        adjustingTurns: 1,
        fadedTurns: 1,
        automationBiasInterceptions: 0,
        completedPmaLoops: 1,
        stageTransitions: { 'PLANNING->MONITORING': 2, 'MONITORING->FADED': 1 },
      },
      recentTraces: [
        {
          traceId: 'trace-a',
          anonSessionTag: 'STU-A',
          activityType: 'TUTOR_STREAM',
          engine: 'agentscope-v3',
          socraticMode: false,
          delegatedAgents: [],
          toolCount: 1,
          durationMs: 300,
          estimatedTokens: 200,
          status: 'SUCCESS',
          routedIntent: 'CONCEPT_QA',
          stopReason: 'NORMAL_DONE',
          scaffoldTransition: 'PLANNING->MONITORING',
          timestamp: '2026-12-27T08:00:00Z',
        },
        {
          traceId: 'trace-b',
          anonSessionTag: 'STU-B',
          activityType: 'TUTOR_STREAM',
          engine: 'agentscope-v3',
          socraticMode: false,
          delegatedAgents: [],
          toolCount: 2,
          durationMs: 420,
          estimatedTokens: 320,
          status: 'SUCCESS',
          routedIntent: 'DIAGNOSIS_AND_PLAN',
          stopReason: 'BUDGET_EXHAUSTED',
          scaffoldTransition: 'MONITORING->FADED',
          timestamp: '2026-12-27T08:01:00Z',
        },
      ],
    }))

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()
    expect(wrapper.findAll('[data-testid="agent-obs-trace-row"]')).toHaveLength(2)

    await wrapper.get('[data-testid="agent-obs-intent-DIAGNOSIS_AND_PLAN"]').trigger('click')
    expect(wrapper.findAll('[data-testid="agent-obs-trace-row"]')).toHaveLength(1)
    expect(wrapper.get('[data-testid="agent-obs-trace-filter-bar"]').text()).toContain('命中 1 / 2 条')

    await wrapper.get('[data-testid="agent-obs-clear-filter"]').trigger('click')
    expect(wrapper.findAll('[data-testid="agent-obs-trace-row"]')).toHaveLength(2)

    await wrapper.get('[data-testid="agent-obs-tab-pedagogy"]').trigger('click')
    expect(wrapper.get('[data-testid="agent-obs-crag-stats"]').text()).toContain('直通 5')
    expect(wrapper.get('[data-testid="agent-obs-patch-stats"]').text()).toContain('发出 2 / 触发 2')

    await wrapper.get('[data-testid="agent-obs-heat-btn-PLANNING->MONITORING"]').trigger('click')
    expect(wrapper.findAll('[data-testid="agent-obs-trace-row"]')).toHaveLength(1)
    expect(wrapper.text()).toContain('STU-A')
    wrapper.unmount()
  })

  it('renders JOL metacognitive calibration stats chip when calibration checks are present and tolerates missing field', async () => {
    learning.fetchAgentObservabilityOverview.mockResolvedValueOnce(sampleOverview({
      calibration: {
        totalChecks: 8,
        correctCount: 5,
        illusionOfCompetenceCount: 2,
        underconfidentCount: 1,
        meanAbsoluteCalibrationError: 0.2813,
        meanBrierScore: 0.1406,
        overconfidenceRate: 0.25,
      },
      scaffolding: {
        planningTurns: 2,
        monitoringTurns: 3,
        adjustingTurns: 1,
        fadedTurns: 1,
        automationBiasInterceptions: 1,
        completedPmaLoops: 1,
      },
    }))

    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()
    await wrapper.get('[data-testid="agent-obs-tab-pedagogy"]').trigger('click')

    const chip = wrapper.get('[data-testid="agent-obs-calibration-stats"]')
    expect(chip.text()).toContain('8 次')
    expect(chip.text()).toContain('25%')
    wrapper.unmount()
  })

  it('runs 54-case offline golden evaluation benchmark and copies LaTeX booktabs table', async () => {
    const wrapper = mount(AdminAgentObservabilityView, { props: { embedded: true } })
    await flushPromises()

    const panel = wrapper.get('[data-testid="agent-obs-golden-eval-panel"]')
    expect(panel.text()).toContain('尚未执行离线黄金基准回归')

    await wrapper.get('[data-testid="agent-obs-golden-run-btn"]').trigger('click')
    await flushPromises()

    expect(learning.runGoldenEval).toHaveBeenCalledTimes(1)
    expect(panel.text()).toContain('54 / 54')
    expect(panel.text()).toContain('混合意图识别与动态工具裁剪（6 类）')

    await wrapper.get('[data-testid="agent-obs-golden-copy-latex"]').trigger('click')
    await flushPromises()
    expect(navigator.clipboard.writeText).toHaveBeenCalledWith(expect.stringContaining('\\toprule'))
    wrapper.unmount()
  })
})
