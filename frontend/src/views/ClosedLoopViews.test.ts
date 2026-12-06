import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import LearningReportView from './LearningReportView.vue'
import WrongBookView from './WrongBookView.vue'
import MicroLessonView from './MicroLessonView.vue'
import { api, learningApi } from '../api/client'

vi.mock('../api/client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api/client')>()
  return {
    ...actual,
    api: {
      get: vi.fn(),
      put: vi.fn()
    },
    learningApi: {
      ...actual.learningApi,
      learningReport: vi.fn(),
      wrongBook: vi.fn()
    }
  }
})

describe('Cross-module closed-loop views', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('LearningReportView renders wrongRemediation panel and jumps to /wrong-book', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: { template: '<div />' } },
        { path: '/wrong-book', component: { template: '<div />' } }
      ]
    })
    const pushSpy = vi.spyOn(router, 'push')
    vi.mocked(api.get).mockResolvedValue({ data: [] })
    vi.mocked(learningApi.learningReport).mockResolvedValue({
      from: '2026-12-01',
      to: '2026-12-07',
      days: 7,
      courseName: '全部启用课程',
      reading: { totalSections: 8, completedSections: 6, completedInPeriod: 2 },
      practice: { attempts: 10, correct: 8, accuracy: 80 },
      reviews: { reviews: 5, correct: 4, accuracy: 80 },
      plans: { totalTasks: 4, completedTasks: 3, plannedMinutes: 40, completedMinutes: 30 },
      dailyActivity: [],
      chapters: [],
      knowledge: [],
      wrongRemediation: {
        unmasteredCount: 2,
        masteredTotal: 5,
        verifiedCount: 4,
        periodRemediatedCount: 3,
        remediationRate: 71.43,
        errorTypeDistribution: [{ errorType: '概念混淆', count: 3 }]
      }
    })

    const wrapper = mount(LearningReportView, {
      global: {
        plugins: [router],
        stubs: {
          SectionHeading: { template: '<div><slot /></div>' },
          AsyncContentBoundary: { template: '<div><slot /></div>' },
          RevealSection: { template: '<section><slot /></section>' },
          StaggerGroup: { template: '<div><slot /></div>' },
          LearningAnalyticsCharts: { template: '<div />' },
          RealProgressBar: { template: '<div />' },
          AnimatedNumber: { props: ['value'], template: '<span>{{ value }}</span>' }
        }
      }
    })

    await flushPromises()
    const panel = wrapper.find('[data-testid="report-wrong-remediation"]')
    expect(panel.exists()).toBe(true)
    expect(panel.text()).toContain('概念混淆')
    expect(panel.text()).toContain('71.43')

    await wrapper.find('[data-testid="report-go-wrong-book"]').trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({ path: '/wrong-book' })
  })

  it('WrongBookView pre-filters by ?knowledgePoint= query param', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/wrong-book', component: WrongBookView }]
    })
    await router.push('/wrong-book?knowledgePoint=UML%20用例图')
    await router.isReady()

    vi.mocked(learningApi.wrongBook).mockResolvedValue([
      { id: 1, questionId: 101, question: 'UML 用例图测试题', knowledgePoint: 'UML 用例图', wrongCount: 2, status: 'UNMASTERED' },
      { id: 2, questionId: 102, question: '数据流图测试题', knowledgePoint: '数据流图 DFD', wrongCount: 1, status: 'UNMASTERED' }
    ])

    const wrapper = mount(WrongBookView, {
      global: {
        plugins: [router],
        stubs: {
          SectionHeading: { template: '<div><slot /></div>' },
          SkeletonCrossfade: { template: '<div><slot /></div>' },
          RevealSection: { template: '<section><slot /></section>' },
          LearningContextActions: { template: '<div />' },
          AnimatedNumber: { props: ['value'], template: '<span>{{ value }}</span>' },
          WrongQuestionWorkbenchModal: { template: '<div />' }
        }
      }
    })

    await flushPromises()
    expect(wrapper.text()).toContain('UML 用例图测试题')
    expect(wrapper.text()).not.toContain('数据流图测试题')
  })

  it('MicroLessonView supports completion check-in and triple graph jump', async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/micro-lessons', component: MicroLessonView },
        { path: '/knowledge', component: { template: '<div />' } },
        { path: '/courses', component: { template: '<div />' } }
      ]
    })
    await router.push('/micro-lessons?courseId=1&sectionId=10')
    await router.isReady()
    const pushSpy = vi.spyOn(router, 'push')

    vi.mocked(api.get).mockImplementation(async (url: string) => {
      if (url === '/courses') return { data: [{ id: 1, code: 'SE', name: '软件工程', term: '2026春' }] }
      if (url === '/courses/1/study') {
        return { data: { chapters: [{ sections: [{ id: 10, title: 'UML 用例图小节', completed: false, knowledgePointId: 5, graphEntity: 'UML用例图' }] }] } }
      }
      return {
        data: {
          id: 99,
          title: 'UML 用例图微课',
          status: 'PUBLISHED',
          objectives: ['掌握用例边界'],
          prerequisites: [],
          generatedText: '微课正文',
          triples: [{ subject: 'UML用例图', predicate: '描述', object: '功能需求', score: 0.9 }],
          commonErrors: [],
          selfTests: [],
          evidence: { knowledgePointId: 5, graphEntity: 'UML用例图', tripleCount: 1 }
        }
      }
    })
    vi.mocked(api.put).mockResolvedValue({ data: { sectionId: 10, completed: true } })

    const wrapper = mount(MicroLessonView, {
      global: {
        plugins: [router],
        stubs: {
          SectionHeading: { template: '<div />' },
          RealProgressBar: { template: '<div />' },
          AsyncContentBoundary: { template: '<div><slot /></div>' },
          MarkdownContent: { template: '<div />' },
          LearningContextActions: { template: '<div />' }
        }
      }
    })

    await flushPromises()
    await wrapper.find('.triple-link-btn').trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({ path: '/knowledge', query: { entity: 'UML用例图' } })

    await wrapper.find('[data-testid="micro-lesson-complete-btn"]').trigger('click')
    await flushPromises()
    expect(api.put).toHaveBeenCalledWith('/courses/1/study/sections/10/progress', { completed: true })
    expect(wrapper.find('[data-testid="micro-lesson-complete-notice"]').text()).toContain('已自动同步今日学习计划')
  })
})
