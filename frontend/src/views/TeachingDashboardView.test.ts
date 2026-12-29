import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TeachingDashboardView from './TeachingDashboardView.vue'

const http = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('../api/client', () => ({
  api: http,
  learningApi: {},
  apiError: vi.fn(() => '看板加载失败'),
}))

vi.mock('../components/TeachingDashboardCharts.vue', () => ({
  default: {
    template: '<div data-testid="teaching-charts" />',
    props: ['dailyActivity', 'weakPoints'],
  },
}))

beforeEach(() => {
  vi.resetAllMocks()
  http.get.mockImplementation(async (path: string) => {
    if (path === '/admin/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
    if (path === '/admin/teaching-dashboard') return { data: { from: '2026-11-13', to: '2026-11-19', days: 7, courseId: 1, courseName: '软件工程', overview: { activeLearners: 4, totalSections: 8, completedReads: 3, attempts: 20, correct: 15, openWrong: 2, averageMastery: 62.5 }, dailyActivity: [{ date: '2026-11-18', activeLearners: 3, attempts: 4, correct: 3, completedReads: 2 }], weakPoints: [{ pointId: 2, pointName: '数据流图', averageMastery: 35, attempts: 5, learners: 3 }] } }
    throw new Error('unexpected path: ' + path)
  })
})

function makeTeachingRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/teaching-dashboard', component: TeachingDashboardView },
      { path: '/admin/content', component: { template: '<div>Content</div>' } },
    ],
  })
}

describe('TeachingDashboardView', () => {
  it('shows anonymous aggregate metrics and reloads selected range', async () => {
    const router = makeTeachingRouter()
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()
    expect(wrapper.text()).toContain('匿名聚合')
    expect(wrapper.text()).toContain('4 人')
    expect(wrapper.text()).toContain('数据流图')
    expect(wrapper.find('[data-testid="teaching-charts"]').exists()).toBe(true)

    const kpiLabels = wrapper.findAll('.teaching-kpis article span').map(el => el.text())
    expect(kpiLabels).toEqual(['活跃学习者', '练习正确率', '阅读完成', '平均掌握度', '待处理错题'])
    expect(wrapper.findAll('.teaching-kpis article strong')[4].text()).toBe('2 次')

    await wrapper.get('[data-testid="dashboard-course"]').setValue('1')
    await flushPromises()
    expect(http.get).toHaveBeenLastCalledWith('/admin/teaching-dashboard', { params: { days: 7, courseId: 1 } })

    await wrapper.get('[data-testid="dashboard-days"]').setValue('14')
    await flushPromises()
    expect(http.get).toHaveBeenLastCalledWith('/admin/teaching-dashboard', { params: { days: 14, courseId: 1 } })
    wrapper.unmount()
  })

  it('renders feedback state when teaching dashboard has no aggregate data', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/admin/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
      if (path === '/admin/teaching-dashboard') return { data: null }
      throw new Error('unexpected path: ' + path)
    })
    const router = makeTeachingRouter()
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()
    expect(wrapper.text()).toContain('暂无教学聚合数据')
    expect(wrapper.find('.teaching-kpis').exists()).toBe(false)
    wrapper.unmount()
  })

  it('renders anonymous class cognitive diagnosis profile distribution when available', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/admin/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
      if (path === '/admin/teaching-dashboard') {
        return {
          data: {
            from: '2026-11-13',
            to: '2026-11-19',
            days: 7,
            courseId: 1,
            courseName: '软件工程',
            overview: { activeLearners: 4, totalSections: 8, completedReads: 3, attempts: 20, correct: 15, openWrong: 2, averageMastery: 62.5 },
            dailyActivity: [],
            weakPoints: [],
            diagnosisSummary: {
              completedCycles: 6,
              averageGain: 14.5,
              totalResolvedWeakPoints: 9,
              profiles: [
                { profileType: 'FOUNDATION_WEAK', profileLabel: '基础知识薄弱型', learnerCount: 3 },
                { profileType: 'THRESHOLD_CRITICAL', profileLabel: '临界达标巩固型', learnerCount: 1 },
              ],
            },
          },
        }
      }
      throw new Error('unexpected path: ' + path)
    })

    const router = makeTeachingRouter()
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()
    const panel = wrapper.get('[data-testid="teaching-diagnosis-panel"]')
    expect(panel.text()).toContain('6 次')
    expect(panel.text()).toContain('+14.5%')
    expect(panel.text()).toContain('基础知识薄弱型')
    expect(panel.text()).toContain('3 人')
    wrapper.unmount()
  })

  it('links weak points and common mistakes to content governance with prefill context without triggering writes', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/admin/courses') return { data: [{ id: 3, name: '软件工程', term: '2026 秋季' }] }
      if (path === '/admin/teaching-dashboard') {
        return {
          data: {
            from: '2026-11-13',
            to: '2026-11-19',
            days: 7,
            courseId: 3,
            courseName: '软件工程',
            overview: { activeLearners: 4, totalSections: 8, completedReads: 3, attempts: 20, correct: 15, openWrong: 2, averageMastery: 62.5 },
            dailyActivity: [],
            weakPoints: [{ pointId: 12, pointName: '数据流图', averageMastery: 38, attempts: 6, learners: 4 }],
            commonMistakes: [{
              questionId: 41,
              courseId: 3,
              knowledgePointId: 12,
              knowledgePointName: '数据流图',
              questionStem: '加工命名应该遵循什么规范？',
              commonErrorType: '概念混淆',
              topWrongOption: 'B',
              stuckTriple: '数据流图-表示-加工',
              commonRootCause: '容易与数据存储名称混用',
              totalWrongCount: 5,
              wrongLearners: 3,
            }],
          },
        }
      }
      throw new Error('unexpected path: ' + path)
    })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/teaching-dashboard', component: TeachingDashboardView },
        { path: '/admin/content', component: { template: '<div>Content</div>' } },
      ],
    })
    await router.push('/teaching-dashboard')
    await router.isReady()

    const wrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()

    await wrapper.get('[data-testid="weak-intervene-micro-12"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/admin/content')
    expect(router.currentRoute.value.query).toMatchObject({
      tab: 'micro-lessons',
      source: 'teaching-weak',
      knowledgePointId: '12',
      knowledgePointName: '数据流图',
    })

    await router.push('/teaching-dashboard')
    await flushPromises()
    await wrapper.get('[data-testid="intervene-diagnosis-41"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query).toMatchObject({
      tab: 'diagnosis',
      source: 'teaching-mistake',
      courseId: '3',
      knowledgePointId: '12',
      questionId: '41',
      topWrongOption: 'B',
    })
    wrapper.unmount()
  })

  it('exports anonymous weekly teaching report as CSV and Markdown blobs', async () => {
    const createObjectUrl = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:teaching-report')
    const revokeObjectUrl = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/teaching-dashboard', component: TeachingDashboardView },
        { path: '/admin/content', component: { template: '<div />' } },
      ],
    })
    await router.push('/teaching-dashboard')
    await router.isReady()

    const wrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()

    await wrapper.get('[data-testid="teaching-export-csv"]').trigger('click')
    await wrapper.get('[data-testid="teaching-export-md"]').trigger('click')
    expect(createObjectUrl).toHaveBeenCalledTimes(2)
    expect(clickSpy).toHaveBeenCalledTimes(2)
    expect(revokeObjectUrl).toHaveBeenCalledTimes(2)

    createObjectUrl.mockRestore()
    revokeObjectUrl.mockRestore()
    clickSpy.mockRestore()
    wrapper.unmount()
  })

  it('renders anonymous class SRL process distribution card only when analyzedLearners > 0', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/admin/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
      if (path === '/admin/teaching-dashboard') {
        return {
          data: {
            from: '2026-11-13',
            to: '2026-11-19',
            days: 7,
            courseId: 1,
            courseName: '软件工程',
            overview: { activeLearners: 10, totalSections: 8, completedReads: 5, attempts: 40, correct: 30, openWrong: 4, averageMastery: 71 },
            dailyActivity: [],
            weakPoints: [],
            srlSummary: {
              analyzedLearners: 10,
              strategicCount: 5,
              offloadingRiskCount: 2,
              trialErrorCount: 2,
              accumulatingCount: 1,
              meanDeepRegulationRatio: 0.42,
              meanAiOffloadingRatio: 0.21,
            },
          },
        }
      }
      throw new Error('unexpected path: ' + path)
    })

    const router = makeTeachingRouter()
    await router.push('/teaching-dashboard')
    await router.isReady()
    const wrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()

    const srlCard = wrapper.get('[data-testid="teaching-srl-summary"]')
    expect(srlCard.text()).toContain('10')
    expect(srlCard.text()).toContain('策略性自调节协同')
    expect(srlCard.text()).toContain('存在元认知卸载倾向')
    expect(srlCard.text()).toContain('高频试错刷题倾向')
    expect(srlCard.text()).toContain('轨迹积累中')
    expect(srlCard.text()).toContain('42.0%')
    expect(srlCard.text()).toContain('21.0%')
    wrapper.unmount()

    // analyzedLearners === 0 时隐藏该面板
    http.get.mockImplementation(async (path: string) => {
      if (path === '/admin/courses') return { data: [] }
      if (path === '/admin/teaching-dashboard') {
        return {
          data: {
            from: '2026-11-13',
            to: '2026-11-19',
            days: 7,
            courseName: '全部课程',
            overview: { activeLearners: 0, totalSections: 8, completedReads: 0, attempts: 0, correct: 0, openWrong: 0, averageMastery: 0 },
            dailyActivity: [],
            weakPoints: [],
            srlSummary: {
              analyzedLearners: 0,
              strategicCount: 0,
              offloadingRiskCount: 0,
              trialErrorCount: 0,
              accumulatingCount: 0,
              meanDeepRegulationRatio: 0,
              meanAiOffloadingRatio: 0,
            },
          },
        }
      }
      throw new Error('unexpected path: ' + path)
    })
    const emptyWrapper = mount(TeachingDashboardView, { global: { plugins: [router] } })
    await flushPromises()
    expect(emptyWrapper.find('[data-testid="teaching-srl-summary"]').exists()).toBe(false)
    emptyWrapper.unmount()
  })
})
