import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import MicroLessonAdminView from './MicroLessonAdminView.vue'

const http = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }))
vi.mock('../api/client', () => ({ api: http, apiError: vi.fn(() => '微课请求失败') }))
let generated = false

beforeEach(() => {
  vi.resetAllMocks(); vi.spyOn(window, 'confirm').mockReturnValue(true); generated = false
  http.get.mockImplementation(async (path: string) => {
    if (path === '/admin/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
    if (path === '/admin/micro-lessons/courses/1/sections') return { data: [{ id: 21, chapterName: '需求分析', title: '理解数据流图', knowledgePointName: '数据流图 DFD' }] }
    if (path === '/admin/micro-lessons') return { data: generated ? [{ id: 11, courseId: 1, sectionId: 21, title: '理解数据流图', status: 'DRAFT', generatedText: '只根据证据生成的摘要。', evidence: { tripleCount: 1 } }] : [] }
    throw new Error('unexpected path: ' + path)
  })
  http.post.mockImplementation(async () => { generated = true; return { data: { id: 11, courseId: 1, sectionId: 21, title: '理解数据流图', status: 'DRAFT', generatedText: '只根据证据生成的摘要。', evidence: { tripleCount: 1 } } } })
  http.put.mockImplementation(async (path: string, body?: any) => {
    if (path === '/admin/micro-lessons/11') {
      return { data: { id: 11, courseId: 1, sectionId: 21, title: body?.title || '理解数据流图', status: 'DRAFT', generatedText: body?.generatedText || '新正文', evidence: { tripleCount: 1 } } }
    }
    return { data: { id: 11, status: 'PUBLISHED', generatedText: '只根据证据生成的摘要。', evidence: { tripleCount: 1 } } }
  })
})

afterEach(() => vi.restoreAllMocks())

async function mountAdmin(path = '/admin/content?tab=micro-lessons', props?: { embedded?: boolean }) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/admin/content', component: MicroLessonAdminView }],
  })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(MicroLessonAdminView, {
    ...(props ? { props } : {}),
    global: { plugins: [router] },
  })
  await flushPromises()
  return { wrapper, router }
}

describe('MicroLessonAdminView', () => {
  it('renders H1 by default and H2 when embedded', async () => {
    const { wrapper: standalone } = await mountAdmin()
    expect(standalone.find('h1').text()).toBe('证据微课草稿')
    expect(standalone.find('h2').text()).not.toBe('证据微课草稿')
    standalone.unmount()

    const { wrapper: embedded } = await mountAdmin('/admin/content?tab=micro-lessons', { embedded: true })
    expect(embedded.find('h2').text()).toBe('证据微课草稿')
    embedded.unmount()
  })

  it('generates an evidence-bound draft and publishes it explicitly', async () => {
    const { wrapper } = await mountAdmin()
    await wrapper.get('button[aria-label="生成证据微课草稿"]').trigger('click')
    await flushPromises()
    expect(http.post).toHaveBeenCalledWith('/admin/micro-lessons/generate', { courseId: 1, sectionId: 21 })
    expect(wrapper.text()).toContain('只根据证据生成的摘要')

    await wrapper.get('button[aria-label="编辑微课 11"]').trigger('click')
    await wrapper.get('input[aria-label="编辑微课标题 11"]').setValue('数据流图精选微课')
    await wrapper.get('textarea[aria-label="编辑微课正文 11"]').setValue('修订后的 Markdown 正文')
    await wrapper.get('form.draft-editor').trigger('submit')
    await flushPromises()
    expect(http.put).toHaveBeenCalledWith('/admin/micro-lessons/11', { title: '数据流图精选微课', generatedText: '修订后的 Markdown 正文' })

    await wrapper.get('button[aria-label="发布微课 11"]').trigger('click')
    await flushPromises()
    ;(document.body.querySelector('[data-testid="confirm-dialog-confirm"]') as HTMLButtonElement | null)?.click()
    await flushPromises()
    expect(http.put).toHaveBeenCalledWith('/admin/micro-lessons/11/publish')
    expect(wrapper.text()).toContain('已发布')
    wrapper.unmount()
  })

  it('matches section by knowledgePointName from feedback query and appends draft snippet without auto-generating or saving', async () => {
    http.get.mockImplementation(async (path: string) => {
      if (path === '/admin/courses') return { data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] }
      if (path === '/admin/micro-lessons/courses/1/sections') {
        return {
          data: [
            { id: 20, chapterName: '需求分析', title: '需求获取', knowledgePointId: 11, knowledgePointName: '需求分析' },
            { id: 21, chapterName: '结构化分析', title: '理解数据流图', knowledgePointId: 12, knowledgePointName: '数据流图 DFD' },
          ],
        }
      }
      if (path === '/admin/micro-lessons') {
        return { data: [{ id: 11, courseId: 1, sectionId: 21, title: '理解数据流图', status: 'DRAFT', generatedText: '已有正文', evidence: { tripleCount: 1 } }] }
      }
      throw new Error('unexpected path: ' + path)
    })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/admin/content', component: MicroLessonAdminView }],
    })
    await router.push('/admin/content?tab=micro-lessons&source=unresolved&courseId=1&knowledgePointName=数据流图&mistakeHint=加工命名模糊&referenceSummary=使用动宾短语')
    await router.isReady()

    const wrapper = mount(MicroLessonAdminView, { global: { plugins: [router] } })
    await flushPromises()

    expect((wrapper.get('select[aria-label="微课小节"]').element as HTMLSelectElement).value).toBe('21')
    expect(wrapper.get('[data-testid="micro-lesson-mistake-hint"]').text()).toContain('来自学生未解疑问')
    expect(wrapper.get('[data-testid="micro-lesson-mistake-hint"]').text()).toContain('加工命名模糊')
    expect(http.post).not.toHaveBeenCalled()
    expect(http.put).not.toHaveBeenCalled()

    await wrapper.get('button[aria-label="编辑微课 11"]').trigger('click')
    await wrapper.get('[data-testid="micro-lesson-append-feedback"]').trigger('click')
    const draftTextarea = wrapper.get('textarea[aria-label="编辑微课正文 11"]').element as HTMLTextAreaElement
    expect(draftTextarea.value).toContain('已有正文')
    expect(draftTextarea.value).toContain('教研盲区定向点拨：数据流图')
    expect(draftTextarea.value).toContain('使用动宾短语')
    expect(http.post).not.toHaveBeenCalled()
    expect(http.put).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
