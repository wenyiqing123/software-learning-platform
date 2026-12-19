import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TutorAnswerCard from './TutorAnswerCard.vue'

const api = vi.hoisted(() => ({
  evaluateFeynmanExplanation: vi.fn(),
  recordFeynmanDiagnosis: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: api,
}))

describe('TutorAnswerCard AMS scaffold badge and PMS micro-reflection', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.evaluateFeynmanExplanation.mockResolvedValue({
      coveredPoints: ['黑盒测试'],
      missingTriples: [{ subject: '白盒测试', predicate: '依赖', object: '内部路径' }],
      misconceptions: [],
      followUpQuestion: '你能举一个分支覆盖的例子吗？',
      scoreSummary: '已覆盖关键概念，建议补充内部路径细节。',
    })
    api.recordFeynmanDiagnosis.mockResolvedValue(undefined)
  })

  it('renders AMS stage badge, automation-bias guard pill, and submits PMS micro-Feynman reflection', async () => {
    const dispatchSpy = vi.spyOn(window, 'dispatchEvent')
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '黑盒测试验证外部输入输出[1]，白盒测试关注代码分支结构[2]。',
          entities: [{ canonicalName: '黑盒测试' }],
          triples: [
            { subject: '黑盒测试', predicate: '验证', object: '外部行为', score: 0.9 },
            { subject: '白盒测试', predicate: '检查', object: '内部逻辑', score: 0.88 },
            { subject: '黑盒测试', predicate: '方法', object: '等价类划分', score: 0.85 },
          ],
          metacognitiveScaffold: {
            stage: 'ADJUSTING',
            stageLabel: '元认知调整',
            automationBiasGuarded: true,
            stallCount: 2,
            completedCycles: 1,
            summary: '连续停滞 2 轮，先引导梳理核心区别再展开完整解析。',
          },
        },
      },
    })

    expect(wrapper.get('[data-testid="tutor-scaffold-badge"]').text()).toContain('元认知调整')
    expect(wrapper.get('.tutor-scaffold-guard-pill').text()).toContain('防直接给答案引导')
    expect(wrapper.find('[data-testid="pms-micro-reflection-card"]').exists()).toBe(true)

    await wrapper.get('[data-testid="pms-reflection-input"]').setValue('黑盒看输入输出规约，白盒看代码分支。')
    await wrapper.get('[data-testid="pms-reflection-submit"]').trigger('click')
    await flushPromises()

    expect(api.evaluateFeynmanExplanation).toHaveBeenCalledWith({
      knowledgePoint: '黑盒测试',
      studentExplanation: '黑盒看输入输出规约，白盒看代码分支。',
    })
    expect(api.recordFeynmanDiagnosis).toHaveBeenCalledWith({
      knowledgePointName: '黑盒测试',
      coveredCount: 1,
      missingCount: 1,
      misconceptionCount: 0,
    })
    expect(dispatchSpy).toHaveBeenCalled()
    expect(wrapper.find('[data-testid="pms-reflection-result"]').exists()).toBe(true)
    dispatchSpy.mockRestore()
    wrapper.unmount()
  })
})
