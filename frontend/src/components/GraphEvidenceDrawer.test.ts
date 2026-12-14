import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import GraphEvidenceDrawer from './GraphEvidenceDrawer.vue'

describe('GraphEvidenceDrawer', () => {
  it('renders empty text when no triples are available', () => {
    const wrapper = mount(GraphEvidenceDrawer, {
      props: {
        modelValue: true,
        node: '软件工程',
        triples: [],
        emptyText: '当前没有关联证据三元组。',
      },
    })

    expect(wrapper.text()).toContain('当前没有关联证据三元组。')
    expect(wrapper.text()).toContain('当前节点：软件工程')
    expect(wrapper.find('.text-button').exists()).toBe(false)
  })

  it('renders real triples and emits ask event with current node', async () => {
    const wrapper = mount(GraphEvidenceDrawer, {
      props: {
        modelValue: true,
        node: '需求分析',
        triples: [
          { subject: '需求分析', predicate: '包含', object: '用例建模', score: 0.875 },
          { subject: '需求分析', predicate: '前置于', object: '软件设计' },
        ],
      },
    })

    expect(wrapper.text()).toContain('需求分析')
    expect(wrapper.text()).toContain('用例建模')
    expect(wrapper.text()).toContain('包含')
    expect(wrapper.text()).toContain('证据分 0.875')
    expect(wrapper.text()).toContain('软件设计')

    const askButton = wrapper.get('.text-button')
    await askButton.trigger('click')

    expect(wrapper.emitted('ask')?.[0]).toEqual(['需求分析'])
  })

  it('supports disclosure toggling via keyboard/click trigger', async () => {
    const wrapper = mount(GraphEvidenceDrawer, {
      props: {
        modelValue: false,
        node: '架构设计',
        triples: [{ subject: '架构设计', predicate: '依赖', object: '需求分析' }],
      },
    })

    expect(wrapper.find('.evidence-drawer-body').exists()).toBe(false)

    const openButton = wrapper.get('button[aria-label="查看详情"]')
    expect(openButton.attributes('aria-expanded')).toBe('false')
    await openButton.trigger('click')

    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual([true])

    await wrapper.setProps({ modelValue: true })
    expect(wrapper.find('.evidence-drawer-body').exists()).toBe(true)

    const closeButton = wrapper.get('button[aria-label="关闭证据详情"]')
    await closeButton.trigger('click')
    expect(wrapper.emitted('update:modelValue')?.[1]).toEqual([false])
  })

  it('renders optional EKG courseware provenance, qualifiers, and verbatim quote when present', () => {
    const wrapper = mount(GraphEvidenceDrawer, {
      props: {
        modelValue: true,
        node: '问题定义',
        triples: [
          {
            subject: '问题定义',
            predicate: '输出',
            object: '问题定义报告',
            score: 0.94,
            provenance: {
              sourceDocument: 'CH3项目可行性研究.pptx',
              section: '可行性研究任务',
              slideNumbers: [6],
              evidenceQuote: '最后输出（完成结果）是“问题定义报告”',
              qualifiers: [{ kind: 'scope', text: '拟研发的新软件' }],
            },
          },
          { subject: '问题定义', predicate: '前置于', object: '立项' },
        ],
      },
    })

    const boxes = wrapper.findAll('[data-testid="evidence-provenance-box"]')
    expect(boxes).toHaveLength(1)
    expect(boxes[0].text()).toContain('课件溯源 · 可行性研究任务 · 第 6 页')
    expect(boxes[0].text()).toContain('[范围] 拟研发的新软件')
    expect(boxes[0].text()).toContain('问题定义报告')
  })

  it('renders Chinese subjectName badge when space-3 provenance includes subjectName and omits it when absent', () => {
    const wrapper = mount(GraphEvidenceDrawer, {
      props: {
        modelValue: true,
        node: '黑盒测试',
        triples: [
          {
            subject: '黑盒测试',
            predicate: '作用',
            object: '检测外部功能',
            provenance: {
              subjectId: '01_software_testing',
              subjectName: '软件测试',
              sourceDocument: '01_软件测试_软件测试基础概述.pptx',
              section: '测试体验',
              slideNumbers: [40, 41],
            },
          },
          {
            subject: '问题定义',
            predicate: '输出',
            object: '问题定义报告',
            provenance: { section: '可行性研究任务', slideNumbers: [6] },
          },
        ],
      },
    })

    const badges = wrapper.findAll('[data-testid="evidence-subject-badge"]')
    expect(badges).toHaveLength(1)
    expect(badges[0].text()).toBe('软件测试')
  })
})
