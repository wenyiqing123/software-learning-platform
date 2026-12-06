import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TeachingDashboardView from './TeachingDashboardView.vue'
import { api } from '../api/client'

vi.mock('../api/client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api/client')>()
  return {
    ...actual,
    api: {
      get: vi.fn()
    }
  }
})

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { template: '<div />' } },
    { path: '/admin/content', component: { template: '<div />' } }
  ]
})

describe('TeachingDashboardView commonMistakes intervention', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders commonMistakes card and navigates with prefill query on click', async () => {
    vi.mocked(api.get).mockImplementation(async (url: string) => {
      if (url === '/admin/courses') {
        return { data: [{ id: 1, code: 'SE101', name: '软件工程', term: '2026春' }] }
      }
      return {
        data: {
          from: '2026-12-01',
          to: '2026-12-07',
          days: 7,
          courseId: 1,
          courseName: '软件工程',
          overview: { activeLearners: 12, totalSections: 8, completedReads: 20, attempts: 45, correct: 30, openWrong: 6, averageMastery: 72 },
          dailyActivity: [],
          weakPoints: [],
          commonMistakes: [
            {
              questionId: 88,
              questionStem: '用例图与类图的核心区别是什么？',
              courseId: 1,
              knowledgePointId: 5,
              knowledgePointName: 'UML 用例图',
              wrongLearners: 6,
              totalWrongCount: 11,
              topWrongOption: 'A',
              commonErrorType: '概念混淆',
              commonRootCause: '容易混淆静态结构建模与功能需求建模',
              stuckTriple: 'UML用例图 → 描述 → 参与者与系统功能边界'
            }
          ]
        }
      }
    })

    const pushSpy = vi.spyOn(router, 'push')
    const wrapper = mount(TeachingDashboardView, {
      global: {
        plugins: [router],
        stubs: {
          SectionHeading: { template: '<div />' },
          TeachingDashboardCharts: { template: '<div />' },
          AnimatedNumber: { props: ['value'], template: '<span>{{ value }}</span>' },
          AsyncContentBoundary: { template: '<div><slot /></div>' },
          RevealSection: { template: '<section><slot /></section>' },
          StaggerGroup: { template: '<div><slot /></div>' }
        }
      }
    })

    await flushPromises()
    expect(wrapper.text()).toContain('班级共性错因与卡壳三元组')
    expect(wrapper.text()).toContain('UML 用例图')
    expect(wrapper.text()).toContain('高频误选：A')
    expect(wrapper.text()).toContain('UML用例图 → 描述 → 参与者与系统功能边界')

    const microBtn = wrapper.find('[data-testid="intervene-micro-88"]')
    await microBtn.trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({
      path: '/admin/content',
      query: {
        tab: 'micro-lessons',
        courseId: '1',
        knowledgePointId: '5',
        mistakeHint: '概念混淆 · 高频误选 A · 卡壳三元组 UML用例图 → 描述 → 参与者与系统功能边界'
      }
    })
  })
})
