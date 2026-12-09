import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TeachingDashboardView from './TeachingDashboardView.vue'
import AdminView from './AdminView.vue'
import MicroLessonAdminView from './MicroLessonAdminView.vue'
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
    { path: '/admin/content', component: { template: '<div />' } },
    { path: '/courses', component: { template: '<div />' } }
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
        source: 'teaching-mistake',
        courseId: '1',
        knowledgePointId: '5',
        knowledgePointName: 'UML 用例图',
        questionId: '88',
        topWrongOption: 'A',
        topic: '用例图与类图的核心区别是什么？',
        mistakeHint: '概念混淆 · 高频误选 A · 卡壳三元组 UML用例图 → 描述 → 参与者与系统功能边界',
        referenceSummary: '容易混淆静态结构建模与功能需求建模',
      }
    })
  })

  it('AdminView prefills courseId, knowledgePointId and mistakeHint from route query', async () => {
    const adminRouter = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/admin/content', component: AdminView }]
    })
    await adminRouter.push('/admin/content?tab=course&courseId=2&knowledgePointId=22&mistakeHint=%E6%A6%82%E5%BF%B5%E6%B7%B7%E6%B7%86')
    await adminRouter.isReady()

    vi.mocked(api.get).mockImplementation(async (url: string) => {
      if (url === '/auth/me') return { data: { role: 'ADMIN' } }
      if (url === '/admin/courses') {
        return {
          data: [
            { id: 1, code: 'C1', name: '数据结构', term: '2026春', description: '基础课', graphSpaceId: 1, enabled: true },
            { id: 2, code: 'SE', name: '软件工程', term: '2026春', description: '核心课', graphSpaceId: 1, enabled: true }
          ]
        }
      }
      if (url === '/admin/knowledge-points') {
        return {
          data: [
            { id: 21, courseId: 2, name: '需求分析', graphEntity: '需求分析', enabled: true },
            { id: 22, courseId: 2, name: 'UML 用例图', graphEntity: 'UML用例图', enabled: true }
          ]
        }
      }
      if (url === '/admin/questions') return { data: [] }
      if (url.includes('prerequisite-quality')) {
        return { data: { courseId: 2, pointCount: 2, validEdgeCount: 0, errorCount: 0, warningCount: 0, valid: true, issues: [] } }
      }
      throw new Error('unexpected url: ' + url)
    })

    const wrapper = mount(AdminView, { global: { plugins: [adminRouter] } })
    await flushPromises()

    expect(wrapper.find('[data-testid="admin-question-prefill-hint"]').text()).toContain('概念混淆')
    const courseSelect = wrapper.get('select[aria-label="题库课程"]').element as HTMLSelectElement
    expect(courseSelect.value).toBe('2')
    const kpSelect = wrapper.get('select[aria-label="题目知识点"]').element as HTMLSelectElement
    expect(kpSelect.value).toBe('22')
    const expInput = wrapper.get('textarea[aria-label="答案解析"]').element as HTMLTextAreaElement
    expect(expInput.value).toContain('【教研干预参考】概念混淆')
    wrapper.unmount()
  })

  it('MicroLessonAdminView prefills courseId, section by knowledgePointId and shows mistakeHint', async () => {
    const microRouter = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/admin/content', component: MicroLessonAdminView }]
    })
    await microRouter.push('/admin/content?tab=micro-lessons&courseId=2&knowledgePointId=22&mistakeHint=%E9%AB%98%E9%A2%91%E8%AF%AF%E9%80%89%20B')
    await microRouter.isReady()

    vi.mocked(api.get).mockImplementation(async (url: string) => {
      if (url === '/admin/courses') {
        return {
          data: [
            { id: 1, code: 'C1', name: '数据结构', term: '2026春' },
            { id: 2, code: 'SE', name: '软件工程', term: '2026春' }
          ]
        }
      }
      if (url === '/admin/micro-lessons/courses/2/sections') {
        return {
          data: [
            { id: 31, chapterName: '第一章', title: '需求分析基础', knowledgePointId: 21, knowledgePointName: '需求分析' },
            { id: 32, chapterName: '第二章', title: '用例建模', knowledgePointId: 22, knowledgePointName: 'UML 用例图' }
          ]
        }
      }
      if (url === '/admin/micro-lessons') return { data: [] }
      return { data: [] }
    })

    const wrapper = mount(MicroLessonAdminView, { global: { plugins: [microRouter] } })
    await flushPromises()

    expect(wrapper.find('[data-testid="micro-lesson-mistake-hint"]').text()).toContain('高频误选 B')
    const courseSelect = wrapper.get('select[aria-label="微课课程"]').element as HTMLSelectElement
    expect(courseSelect.value).toBe('2')
    const sectionSelect = wrapper.get('select[aria-label="微课小节"]').element as HTMLSelectElement
    expect(sectionSelect.value).toBe('32')
    wrapper.unmount()
  })
})
