import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorAgentTracePanel from './TutorAgentTracePanel.vue'

describe('TutorAgentTracePanel', () => {
  const sampleSteps = [
    {
      id: 'agent-1',
      kind: 'agent',
      agentName: 'TutorCoordinator',
      phase: 'completed',
      status: 'success',
      summary: '智能体协作与查证已完成',
      durationMs: 1250,
    },
    {
      id: 'call-sub-1',
      kind: 'agent',
      agentName: 'TutorCoordinator',
      toolName: 'call_learner_context_analyst',
      phase: 'delegated',
      status: 'success',
      summary: '委派学情诊断智能体分析个人学习状态（完成）',
      durationMs: 320,
    },
    {
      id: 'leaf-1',
      kind: 'tool',
      agentName: 'LearnerContextAnalyst',
      toolName: 'get_student_mastery_map',
      phase: 'completed',
      status: 'success',
      summary: '读取知识点时间衰减掌握度（完成）',
      durationMs: 48,
    },
  ]

  it('renders collapsed by default with friendly Chinese role names, tabular duration, and Socratic badge', async () => {
    const wrapper = mount(TutorAgentTracePanel, {
      props: {
        steps: sampleSteps,
        socraticMode: true,
      },
    })

    const details = wrapper.get('[data-testid="tutor-agent-trace"]')
    expect((details.element as HTMLDetailsElement).open).toBe(false)
    expect(details.text()).toContain('智能体协作轨迹 · 3 步')
    expect(details.text()).toContain('总控助教')
    expect(details.text()).toContain('学情诊断专员')
    expect(details.text()).toContain('1.3s')
    expect(wrapper.get('[data-testid="tutor-trace-socratic-badge"]').text()).toContain('苏格拉底引导')
    expect(details.text()).not.toContain('RANKED')
    expect(details.text()).not.toContain('DIRECT')
    expect(details.text()).not.toContain('TRIPLES')

    await details.find('summary').trigger('click')
    const stepItems = wrapper.findAll('[data-testid="tutor-agent-trace-step"]')
    expect(stepItems).toHaveLength(3)
    expect(stepItems[1].text()).toContain('委派学情诊断智能体分析个人学习状态')
    expect(stepItems[2].text()).toContain('48ms')
  })

  it('shows streaming label and empty state handling cleanly', () => {
    const emptyWrapper = mount(TutorAgentTracePanel, { props: { steps: [] } })
    expect(emptyWrapper.find('[data-testid="tutor-agent-trace"]').exists()).toBe(false)

    const liveWrapper = mount(TutorAgentTracePanel, {
      props: {
        streaming: true,
        steps: [
          {
            id: 'leaf-2',
            kind: 'tool',
            agentName: 'GraphEvidenceCoach',
            toolName: 'retrieve_course_knowledge_graph',
            status: 'empty',
            summary: '检索九学科课程知识图谱（未命中证据）',
          },
        ],
      },
    })
    expect(liveWrapper.text()).toContain('多智能体协作查证中 · 1 步')
    expect(liveWrapper.text()).toContain('图谱核查专员')
    expect(liveWrapper.text()).toContain('未命中')
  })

  it('highlights parallel fanout badge and wall-clock duration cleanly', async () => {
    const wrapper = mount(TutorAgentTracePanel, {
      props: {
        steps: [
          {
            id: 'fanout-1-LearnerContextAnalyst',
            kind: 'agent',
            agentName: 'LearnerContextAnalyst',
            toolName: 'call_learner_context_analyst',
            phase: 'parallel_completed',
            status: 'success',
            summary: '并行学情诊断（完成）',
            durationMs: 180,
            executionMode: 'PARALLEL_FANOUT',
            parallelGroupId: 'fanout-abc',
            wallClockMs: 210,
          },
          {
            id: 'fanout-1-GraphEvidenceCoach',
            kind: 'agent',
            agentName: 'GraphEvidenceCoach',
            toolName: 'call_graph_evidence_coach',
            phase: 'parallel_completed',
            status: 'success',
            summary: '并行图谱核查（完成）',
            durationMs: 205,
            executionMode: 'PARALLEL_FANOUT',
            parallelGroupId: 'fanout-abc',
            wallClockMs: 210,
          },
        ],
      },
    })

    const badge = wrapper.get('[data-testid="tutor-trace-parallel-badge"]')
    expect(badge.text()).toContain('并行查证')
    expect(badge.text()).toContain('210ms')

    await wrapper.get('[data-testid="tutor-agent-trace"] summary').trigger('click')
    expect(wrapper.findAll('[data-testid="tutor-trace-step-parallel"]')).toHaveLength(2)
  })

  it('displays intent route badge, pruned tool count, and supports switching intent rerun without leaking restricted modes', async () => {
    const wrapper = mount(TutorAgentTracePanel, {
      props: {
        steps: sampleSteps,
        canRerunIntent: true,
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
      },
    })

    expect(wrapper.get('[data-testid="tutor-trace-intent-badge"]').text()).toContain('学情诊断与学习规划')
    expect(wrapper.get('[data-testid="tutor-trace-intent-badge"]').text()).toContain("'/' 指令")
    expect(wrapper.get('[data-testid="tutor-trace-pruned-badge"]').text()).toContain('已裁剪 8/10 工具')

    await wrapper.get('[data-testid="tutor-agent-trace"] summary').trigger('click')
    expect(wrapper.get('[data-testid="tutor-trace-intent-bar"]').text()).toContain("显式命中 '/' 指令")

    await wrapper.get('[data-testid="tutor-trace-rerun-toggle"]').trigger('click')
    const grid = wrapper.get('[data-testid="tutor-trace-rerun-grid"]')
    expect(grid.text()).not.toContain('RANKED')
    expect(grid.text()).not.toContain('DIRECT')
    expect(grid.text()).not.toContain('TRIPLES')

    await wrapper.get('[data-testid="tutor-trace-rerun-doc"]').trigger('click')
    expect(wrapper.emitted('rerun-intent')).toEqual([['doc']])
  })

  it('displays stop reason badge, state machine ribbon, offload tool label, and step-level checkpoints with resume', async () => {
    const wrapper = mount(TutorAgentTracePanel, {
      props: {
        runId: 'run_ckpt_01',
        finalLoopState: 'PAUSED_FOR_STEER',
        stopReason: 'USER_STEER_ABORT',
        checkpointCount: 2,
        resumable: true,
        steerNotice: '已接收中途转向指令，暂停前已保存第 2 步快照',
        steps: [
          {
            id: 'off-1',
            kind: 'tool',
            agentName: 'TutorCoordinator',
            toolName: 'read_offloaded_context',
            phase: 'completed',
            status: 'success',
            summary: '',
            durationMs: 18,
          },
        ],
        loopTransitions: [
          { stepIndex: 0, fromState: 'CREATED', toState: 'ROUTING', checkpointSaved: false },
          { stepIndex: 1, fromState: 'ROUTING', toState: 'REASONING', checkpointSaved: false },
          { stepIndex: 1, fromState: 'REASONING', toState: 'ACTING', checkpointSaved: false },
          { stepIndex: 1, fromState: 'ACTING', toState: 'OBSERVING', checkpointSaved: true },
          { stepIndex: 2, fromState: 'OBSERVING', toState: 'PAUSED_FOR_STEER', stopReason: 'USER_STEER_ABORT', checkpointSaved: true },
        ],
        checkpoints: [],
      },
    })

    expect(wrapper.get('[data-testid="tutor-trace-stop-badge"]').text()).toContain('人工干预暂停')
    expect(wrapper.get('[data-testid="tutor-trace-checkpoint-count"]').text()).toContain('快照 2')

    await wrapper.get('[data-testid="tutor-agent-trace"] summary').trigger('click')
    expect(wrapper.emitted('load-checkpoints')).toEqual([['run_ckpt_01']])
    expect(wrapper.get('[data-testid="tutor-trace-steer-notice"]').text()).toContain('已接收中途转向指令')
    const ribbon = wrapper.get('[data-testid="tutor-trace-state-ribbon"]').text()
    expect(ribbon).toContain('意图路由')
    expect(ribbon).toContain('推理决策')
    expect(ribbon).toContain('已暂停待续跑')
    expect(wrapper.text()).toContain('按需回读冷外存工具结果')

    await wrapper.setProps({
      checkpoints: [
        {
          stepIndex: 1,
          loopState: 'OBSERVING',
          summary: '完成图谱三元组检索并卸载外存',
          tokenEstimate: 420,
          durationMs: 190,
          hasAgentStateSnapshot: true,
          timestamp: '2026-12-18T10:00:00Z',
        },
        {
          stepIndex: 2,
          loopState: 'PAUSED_FOR_STEER',
          stopReason: 'USER_STEER_ABORT',
          summary: '学生主动暂停',
          tokenEstimate: 540,
          durationMs: 260,
          hasAgentStateSnapshot: true,
          timestamp: '2026-12-18T10:00:02Z',
        },
      ],
    })

    const ckptItems = wrapper.findAll('[data-testid="tutor-trace-checkpoint-item"]')
    expect(ckptItems).toHaveLength(2)
    await wrapper.get('[data-testid="tutor-trace-resume-step-1"]').trigger('click')
    expect(wrapper.emitted('resume-from-step')).toEqual([[{ runId: 'run_ckpt_01', fromStepIndex: 1 }]])
  })

  it('displays learner-aware scaffold adaptation badge when scaffold mode is provided', () => {
    const wrapper = mount(TutorAgentTracePanel, {
      props: {
        steps: sampleSteps,
        scaffold: {
          stage: 'ADJUSTING',
          stageLabel: '元认知调整',
          automationBiasGuarded: false,
          stallCount: 1,
          completedCycles: 0,
          summary: '检测到高频错因',
          adaptationMode: 'MISCONCEPTION_TARGETED',
          learnerSignalBasis: '近期高频错因：边界值混淆',
        },
      },
    })

    const badge = wrapper.get('[data-testid="tutor-trace-scaffold-adaptation"]')
    expect(badge.text()).toContain('学情策略 · 错因辨析')
    expect(badge.attributes('title')).toContain('边界值混淆')
  })

  it('displays EAPD pedagogical move label, understanding score U, and interaction load L chips cleanly', () => {
    const wrapper = mount(TutorAgentTracePanel, {
      props: {
        steps: sampleSteps,
        scaffold: {
          stage: 'MONITORING',
          stageLabel: '元认知监控',
          automationBiasGuarded: false,
          stallCount: 0,
          completedCycles: 1,
          summary: '单点追问缺失联系',
          pedagogicalMove: 'TARGETED_LINK_PROBE',
          pedagogicalMoveLabel: '单关系靶向追问',
          understandingScore: 0.64,
          interactionLoadScore: 0.25,
          probeTurnCount: 1,
          maxProbeTurns: 2,
        },
      },
    })

    expect(wrapper.get('[data-testid="tutor-trace-pedagogical-move"]').text()).toContain('单关系靶向追问')
    const metricsChip = wrapper.get('[data-testid="tutor-trace-evidence-metrics"]').text()
    expect(metricsChip).toContain('U 64%')
    expect(metricsChip).toContain('L 25%')
    expect(wrapper.text()).not.toContain('系统提示词')
    expect(wrapper.text()).not.toContain('RANKED')
  })
})
