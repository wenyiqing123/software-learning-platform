import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TutorJolCalibrationCard from './TutorJolCalibrationCard.vue'

const learning = vi.hoisted(() => ({
  submitJolCalibration: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: learning,
}))

const sampleTriples = [
  { subject: '等价类划分', predicate: '设计', object: '测试用例', score: 0.95 },
  { subject: '边界值分析', predicate: '补充', object: '等价类划分', score: 0.9 },
  { subject: '判定表法', predicate: '覆盖', object: '多条件组合逻辑', score: 0.88 },
]

describe('TutorJolCalibrationCard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('masks answer on JOL confidence selection, unmasks on wrong choice, submits calibration and shows illusion alert', async () => {
    learning.submitJolCalibration.mockResolvedValueOnce({
      quadrant: 'ILLUSION_OF_COMPETENCE',
      quadrantLabel: '流畅性错觉预警 · 高自信但关系混淆',
      confidence: 0.75,
      signedBias: 0.75,
      absoluteError: 0.75,
      brierScore: 0.5625,
      feedbackMessage: '自评把握达 75%，但脱辅辨析出现偏差，已排入后续重点巩固。',
      gapQueuedForFollowUp: true,
    })

    const wrapper = mount(TutorJolCalibrationCard, {
      props: {
        knowledgePoint: '黑盒测试',
        sessionId: 'sess-jol-ui-1',
        triples: sampleTriples,
        seed: 'msg-101',
      },
    })

    expect(wrapper.find('[data-testid="tutor-jol-calibration-card"]').exists()).toBe(true)
    await wrapper.get('[data-testid="tutor-jol-level-75"]').trigger('click')
    expect(wrapper.emitted('mask-change')?.at(-1)).toEqual([true])

    const optionButtons = wrapper.findAll('[data-testid^="tutor-jol-option-"]')
    expect(optionButtons.length).toBeGreaterThanOrEqual(2)
    // 选出一个与各真实主宾不匹配的干扰项触发假懂预警路径
    const stemText = wrapper.get('[data-testid="tutor-jol-stem"]').text()
    const expectedObject = stemText.includes('等价类划分') && stemText.includes('设计')
      ? '测试用例'
      : stemText.includes('边界值分析')
        ? '等价类划分'
        : '多条件组合逻辑'
    const wrongBtn = optionButtons.find((btn) => !btn.text().includes(expectedObject)) ?? optionButtons[0]
    await wrongBtn.trigger('click')
    await flushPromises()

    expect(wrapper.emitted('mask-change')?.at(-1)).toEqual([false])
    expect(learning.submitJolCalibration).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="tutor-jol-result-badge"]').text()).toContain('流畅性错觉预警')
    expect(wrapper.text()).toContain('已排入下轮重点补链')
    wrapper.unmount()
  })

  it('immediately resets mask-change to false when user cancels mid-check or triples prop updates', async () => {
    const wrapper = mount(TutorJolCalibrationCard, {
      props: {
        knowledgePoint: '黑盒测试',
        triples: sampleTriples,
        seed: 'msg-102',
      },
    })

    await wrapper.get('[data-testid="tutor-jol-level-100"]').trigger('click')
    expect(wrapper.emitted('mask-change')?.at(-1)).toEqual([true])

    await wrapper.get('[data-testid="tutor-jol-cancel-btn"]').trigger('click')
    expect(wrapper.emitted('mask-change')?.at(-1)).toEqual([false])

    // 再次进入遮罩态后模拟重跑回答导致 triples 变更，也必须立即解除遮罩
    await wrapper.get('[data-testid="tutor-jol-level-50"]').trigger('click')
    expect(wrapper.emitted('mask-change')?.at(-1)).toEqual([true])

    await wrapper.setProps({
      triples: [
        { subject: '因果图法', predicate: '导出', object: '判定表' },
        { subject: '场景法', predicate: '测试', object: '业务流路径' },
      ],
    })
    expect(wrapper.emitted('mask-change')?.at(-1)).toEqual([false])
    wrapper.unmount()
  })
})
