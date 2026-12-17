import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorExecutionPlanCard from './TutorExecutionPlanCard.vue'

describe('TutorExecutionPlanCard', () => {
  const runningPlan = {
    planId: 'plan-1',
    goal: '完成软件工程复习规划与讲义生成',
    strategy: 'PLAN_AND_EXECUTE',
    plannerSource: 'TEMPLATE',
    status: 'RUNNING',
    steps: [
      {
        stepId: 's1',
        order: 1,
        title: '并行诊断薄弱点与检索图谱',
        targetGroup: 'FANOUT_DUAL',
        status: 'COMPLETED',
        durationMs: 240,
        summary: '已识别需求分析与黑盒测试 2 项薄弱点',
      },
      {
        stepId: 's2',
        order: 2,
        title: '撰写巩固复习讲义',
        targetGroup: 'WORKSPACE_FILE',
        status: 'RUNNING',
      },
      {
        stepId: 's3',
        order: 3,
        title: '生成综合学习建议',
        targetGroup: 'SYNTHESIZE',
        status: 'PENDING',
      },
    ],
  }

  it('expands automatically during streaming and renders progress count and step states', () => {
    const wrapper = mount(TutorExecutionPlanCard, {
      props: {
        plan: runningPlan,
        streaming: true,
      },
    })

    const details = wrapper.get('[data-testid="tutor-execution-plan"]')
    expect((details.element as HTMLDetailsElement).open).toBe(true)
    expect(wrapper.get('[data-testid="tutor-execution-plan-count"]').text()).toBe('1/3 步')
    expect(wrapper.get('[data-testid="tutor-execution-plan-status"]').text()).toBe('多步执行中')
    expect(wrapper.get('[data-testid="tutor-plan-step-s1"]').text()).toContain('并行查证')
    expect(wrapper.get('[data-testid="tutor-plan-step-s1"]').text()).toContain('已完成')
    expect(wrapper.get('[data-testid="tutor-plan-step-s2"]').text()).toContain('执行中')
    expect(wrapper.get('[data-testid="tutor-plan-step-s3"]').text()).toContain('待执行')
  })

  it('collapses settled plans loaded from history cleanly', () => {
    const wrapper = mount(TutorExecutionPlanCard, {
      props: {
        streaming: false,
        plan: {
          ...runningPlan,
          status: 'COMPLETED',
          totalDurationMs: 1200,
          steps: runningPlan.steps.map(s => ({ ...s, status: 'COMPLETED' })),
        },
      },
    })

    const details = wrapper.get('[data-testid="tutor-execution-plan"]')
    expect((details.element as HTMLDetailsElement).open).toBe(false)
    expect(wrapper.get('[data-testid="tutor-execution-plan-count"]').text()).toBe('3/3 步')
    expect(wrapper.get('[data-testid="tutor-execution-plan-status"]').text()).toBe('规划已完成')
    expect(details.text()).toContain('1.2s')
  })
})
