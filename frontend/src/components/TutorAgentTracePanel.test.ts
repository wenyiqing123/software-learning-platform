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
})
