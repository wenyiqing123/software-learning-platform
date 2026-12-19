import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorStepHintCard from './TutorStepHintCard.vue'

const level3Hint = {
  level: 3,
  question: '黑盒测试和白盒测试的区别是什么？',
  content: '核心结论：黑盒测试关注外部行为规约，白盒测试关注内部代码结构与路径。\n\n要点解析：\n- 黑盒测试常用等价类划分。\n- 白盒测试常用语句和分支覆盖。',
  hasEvidence: false,
  evidence: [],
  nextLevelAvailable: false,
  source: 'RULE',
}

describe('TutorStepHintCard L3 self-check gate', () => {
  it('shows the conclusion immediately when requireSelfCheckGate is false', () => {
    const wrapper = mount(TutorStepHintCard, {
      props: { hint: level3Hint, requireSelfCheckGate: false },
    })
    expect(wrapper.find('[data-testid="hint-l3-self-explain-gate"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="hint-l3-conclusion"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('gates L3 conclusion behind self-explanation confirmation and unlocks on click', async () => {
    const wrapper = mount(TutorStepHintCard, {
      props: { hint: level3Hint, requireSelfCheckGate: true },
    })
    expect(wrapper.find('[data-testid="hint-l3-self-explain-gate"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="hint-l3-conclusion"]').exists()).toBe(false)

    await wrapper.get('[data-testid="hint-l3-choice-stuck"]').trigger('click')
    await wrapper.get('[data-testid="hint-l3-gate-input"]').setValue('不确定边界值分析算哪一种')
    await wrapper.get('[data-testid="hint-l3-gate-unlock"]').trigger('click')

    expect(wrapper.find('[data-testid="hint-l3-self-explain-gate"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="hint-l3-conclusion"]').exists()).toBe(true)
    expect(wrapper.emitted('self-check-unlocked')).toEqual([
      [{ choice: '我卡在概念辨析，需看完整解析', note: '不确定边界值分析算哪一种' }],
    ])
    wrapper.unmount()
  })
})
