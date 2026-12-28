import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import MicroLessonView from './MicroLessonView.vue'

const http = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }))
const mockSubmitJol = vi.hoisted(() => vi.fn())
vi.mock('../api/client', () => ({
  api: http,
  apiError: vi.fn(() => '微课暂时无法加载'),
  learningApi: {
    submitJolCalibration: mockSubmitJol,
  },
}))

beforeEach(() => {
  vi.resetAllMocks()
  http.get.mockImplementation(async (path: string) => {
    if (path === '/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
    if (path === '/courses/1/study') return { data: { chapters: [{ id: 2, name: '需求分析', sections: [{ id: 21, title: '理解数据流图' }] }] } }
    if (path === '/courses/1/study/sections/21/micro-lesson') return { data: { id: 11, title: '理解数据流图', status: 'PUBLISHED', generatedText: '加工表示数据变换。', objectives: ['识别加工'], triples: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }], commonErrors: [], selfTests: [], prerequisites: [], evidence: { graphEntity: '数据流图DFD', tripleCount: 1 } } }
    throw new Error('unexpected path: ' + path)
  })
})

async function mountMicroLesson() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/micro-lessons', component: MicroLessonView },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
      { path: '/practice', component: { template: '<div />' } },
      { path: '/courses', component: { template: '<div />' } },
    ],
  })
  await router.push('/micro-lessons')
  await router.isReady()
  return mount(MicroLessonView, { global: { plugins: [router] } })
}

describe('MicroLessonView', () => {
  it('shows only the published evidence and learning structure', async () => {
    const wrapper = await mountMicroLesson()
    await flushPromises()
    expect(wrapper.text()).toContain('加工表示数据变换')
    expect(wrapper.text()).toContain('加工 — 命名 — 动宾短语')
    expect(wrapper.text()).toContain('来源图谱实体：数据流图DFD')
    wrapper.unmount()
  })

  it('renders a calm empty state instead of an error alert when the section has no published micro-lesson (404)', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') return { data: [{ id: 2, name: '软件测试', term: '2026 秋季' }] }
      if (path === '/courses/2/study') return { data: { chapters: [{ id: 10, name: '基础', sections: [{ id: 101, title: '理解软件测试的定义与边界' }] }] } }
      if (path === '/courses/2/study/sections/101/micro-lesson') {
        throw { isAxiosError: true, response: { status: 404, data: { message: '本小节暂未发布微课' } } }
      }
      throw new Error('unexpected path: ' + path)
    })

    const wrapper = await mountMicroLesson()
    await flushPromises()
    expect(wrapper.find('.feedback-error').exists()).toBe(false)
    expect(wrapper.find('.feedback-empty').exists()).toBe(true)
    expect(wrapper.text()).toContain('本小节暂未发布证据微课')
    expect(wrapper.text()).toContain('查看本小节课程原文')
    expect(wrapper.text()).not.toContain('暂时无法完成请求')
    wrapper.unmount()
  })

  it('keeps honest error state for non-404 failures such as 500', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') return { data: [{ id: 2, name: '软件测试', term: '2026 秋季' }] }
      if (path === '/courses/2/study') return { data: { chapters: [{ id: 10, name: '基础', sections: [{ id: 101, title: '理解软件测试的定义与边界' }] }] } }
      if (path === '/courses/2/study/sections/101/micro-lesson') {
        throw { isAxiosError: true, response: { status: 500, data: { message: '服务内部异常' } } }
      }
      throw new Error('unexpected path: ' + path)
    })

    const wrapper = await mountMicroLesson()
    await flushPromises()
    expect(wrapper.find('.feedback-error').exists()).toBe(true)
    expect(wrapper.text()).toContain('暂时无法完成请求')
    wrapper.unmount()
  })

  it('clears previous section lesson when switching to an unpublished (404) or failing (500) section so old content never bleeds', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
      if (path === '/courses/1/study') {
        return {
          data: {
            chapters: [
              {
                id: 2,
                name: '需求分析',
                sections: [
                  { id: 21, title: '理解数据流图' },
                  { id: 22, title: '未发布微课小节' },
                ],
              },
            ],
          },
        }
      }
      if (path === '/courses/1/study/sections/21/micro-lesson') {
        return { data: { id: 11, title: '理解数据流图', status: 'PUBLISHED', generatedText: '加工表示数据变换。', objectives: [], triples: [], commonErrors: [], selfTests: [], prerequisites: [], evidence: { graphEntity: '数据流图DFD', tripleCount: 0 } } }
      }
      if (path === '/courses/1/study/sections/22/micro-lesson') {
        throw { isAxiosError: true, response: { status: 404, data: { message: '本小节暂未发布微课' } } }
      }
      throw new Error('unexpected path: ' + path)
    })

    const wrapper = await mountMicroLesson()
    await flushPromises()
    expect(wrapper.text()).toContain('加工表示数据变换')

    await wrapper.get('select[aria-label="微课小节"]').setValue('22')
    await flushPromises()
    expect(wrapper.text()).not.toContain('加工表示数据变换')
    expect(wrapper.find('.feedback-empty').exists()).toBe(true)
    expect(wrapper.find('.feedback-error').exists()).toBe(false)
    wrapper.unmount()
  })

  it('resolves target section from ?courseId & ?knowledgePointId query deep link when sectionId is omitted', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') {
        return {
          data: [
            { id: 1, name: '软件工程', term: '2026 秋季' },
            { id: 2, name: '软件测试', term: '2026 秋季' },
          ],
        }
      }
      if (path === '/courses/2/study') {
        return {
          data: {
            chapters: [
              {
                id: 10,
                name: '测试方法',
                sections: [
                  { id: 201, title: '软件测试基础', knowledgePointId: 41 },
                  { id: 202, title: '黑盒测试用例设计', knowledgePointId: 42 },
                ],
              },
            ],
          },
        }
      }
      if (path === '/courses/2/study/sections/202/micro-lesson') {
        return {
          data: {
            id: 88,
            title: '黑盒测试用例设计',
            status: 'PUBLISHED',
            generatedText: '等价类划分与边界值分析是核心黑盒技术。',
            objectives: [],
            triples: [],
            commonErrors: [],
            selfTests: [],
            prerequisites: [],
            evidence: { graphEntity: '黑盒测试', tripleCount: 2 },
          },
        }
      }
      throw new Error('unexpected path: ' + path)
    })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/micro-lessons', component: MicroLessonView },
        { path: '/knowledge', component: { template: '<div />' } },
        { path: '/tutor', component: { template: '<div />' } },
        { path: '/practice', component: { template: '<div />' } },
        { path: '/courses', component: { template: '<div />' } },
      ],
    })
    await router.push('/micro-lessons?courseId=2&knowledgePointId=42')
    await router.isReady()

    const wrapper = mount(MicroLessonView, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.text()).toContain('等价类划分与边界值分析是核心黑盒技术')
    wrapper.unmount()
  })

  it('links local SVG evidence topology with lesson excerpt and resets JOL blur mask when switching sections', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/courses') return { data: [{ id: 1, name: '软件测试', term: '2026 秋季' }] }
      if (path === '/courses/1/study') {
        return {
          data: {
            chapters: [
              {
                id: 2,
                name: '测试技术',
                sections: [
                  { id: 21, title: '黑盒与白盒对比' },
                  { id: 22, title: '单元测试基础' },
                ],
              },
            ],
          },
        }
      }
      if (path === '/courses/1/study/sections/21/micro-lesson') {
        return {
          data: {
            id: 11,
            title: '黑盒与白盒对比',
            status: 'PUBLISHED',
            generatedText: '黑盒测试主要依据需求规格说明书检验外部功能。白盒测试重点检查程序内部逻辑路径覆盖。',
            objectives: ['区分两类测试方法'],
            triples: [
              { subject: '黑盒测试', predicate: '依据', object: '需求规格说明书', score: 0.96 },
              { subject: '白盒测试', predicate: '检查', object: '内部逻辑路径', score: 0.94 },
            ],
            commonErrors: [],
            selfTests: [],
            prerequisites: [],
            evidence: { graphEntity: '软件测试', tripleCount: 2 },
          },
        }
      }
      if (path === '/courses/1/study/sections/22/micro-lesson') {
        return {
          data: {
            id: 12,
            title: '单元测试基础',
            status: 'PUBLISHED',
            generatedText: '单元测试聚焦最小可测单元。',
            objectives: [],
            triples: [{ subject: '单元测试', predicate: '验证', object: '函数模块', score: 0.9 }],
            commonErrors: [],
            selfTests: [],
            prerequisites: [],
            evidence: { graphEntity: '单元测试', tripleCount: 1 },
          },
        }
      }
      throw new Error('unexpected path: ' + path)
    })

    const wrapper = await mountMicroLesson()
    await flushPromises()

    expect(wrapper.find('[data-testid="micro-lesson-topology"]').exists()).toBe(true)
    await wrapper.get('[data-testid="micro-topology-edge-1"]').trigger('click')
    expect(wrapper.get('[data-testid="micro-lesson-linked-excerpt"]').text()).toContain('白盒测试重点检查程序内部逻辑路径覆盖')

    // Trigger JOL confidence -> masks lesson body
    expect(wrapper.get('[data-testid="micro-lesson-maskable"]').classes()).not.toContain('is-jol-masked')
    await wrapper.get('[data-testid="tutor-jol-level-75"]').trigger('click')
    expect(wrapper.get('[data-testid="micro-lesson-maskable"]').classes()).toContain('is-jol-masked')

    // Switching section while masked must immediately clear mask
    await wrapper.get('select[aria-label="微课小节"]').setValue('22')
    await flushPromises()
    expect(wrapper.get('[data-testid="micro-lesson-maskable"]').classes()).not.toContain('is-jol-masked')
    wrapper.unmount()
  })
})
