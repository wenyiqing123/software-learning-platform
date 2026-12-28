import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import MicroLessonEvidenceTopology from './MicroLessonEvidenceTopology.vue'

const sampleTriples = [
  { subject: '数据流图DFD', predicate: '包含', object: '加工', score: 0.95 },
  { subject: '加工', predicate: '命名采用', object: '动宾短语', score: 0.92 },
  { subject: '数据流图DFD', predicate: '区分于', object: '程序流程图', score: 0.88 },
]

describe('MicroLessonEvidenceTopology', () => {
  it('renders local SVG directed topology with center entity, highlights active triple, and emits select/open events', async () => {
    const wrapper = mount(MicroLessonEvidenceTopology, {
      props: {
        graphEntity: '数据流图DFD',
        triples: sampleTriples,
        activeIndex: 0,
      },
    })

    const root = wrapper.get('[data-testid="micro-lesson-topology"]')
    expect(root.find('svg').exists()).toBe(true)
    expect(root.text()).toContain('数据流图DFD')
    expect(root.text()).toContain('动宾短语')

    const secondChip = wrapper.get('[data-testid="micro-topology-edge-1"]')
    await secondChip.trigger('click')
    expect(wrapper.emitted('select-triple')?.[0]).toEqual([1])

    await wrapper.get('[data-testid="micro-topology-open-graph"]').trigger('click')
    expect(wrapper.emitted('open-graph')?.[0]).toEqual(['数据流图DFD'])
    wrapper.unmount()
  })
})
