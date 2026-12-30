import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import CommandPalette from './CommandPalette.vue'

const apiMock = vi.hoisted(() => ({
  fullTextSearch: vi.fn(),
  courses: vi.fn().mockResolvedValue([]),
  knowledgePoints: vi.fn().mockResolvedValue([]),
  notes: vi.fn().mockResolvedValue([]),
  bookmarksList: vi.fn().mockResolvedValue([]),
  sessions: vi.fn().mockResolvedValue([]),
  wrongBook: vi.fn().mockResolvedValue([]),
}))

vi.mock('../api/client', () => ({
  learningApi: apiMock,
  apiError: (_err: unknown, fallback: string) => fallback,
}))

describe('CommandPalette full-text search integration', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('debounces full-text search, renders safe mark highlights without v-html, and navigates on click', async () => {
    apiMock.fullTextSearch.mockResolvedValue({
      query: '等价类',
      engine: 'ELASTICSEARCH',
      total: 1,
      tookMs: 5,
      hits: [
        {
          docId: 'NOTE:42',
          docType: 'NOTE',
          docTypeLabel: '学习笔记',
          sourceId: 42,
          title: '黑盒等价类总结',
          snippet: '含 <script>alert(1)</script> 和 等价类 说明',
          segments: [
            { text: '含 <script>alert(1)</script> 和 ', matched: false },
            { text: '等价类', matched: true },
            { text: ' 说明', matched: false },
          ],
          score: 3.5,
        },
      ],
    })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: { template: '<div />' } },
        { path: '/notes', component: { template: '<div />' } },
      ],
    })
    await router.push('/')
    await router.isReady()

    const wrapper = mount(CommandPalette, {
      props: { open: true, role: 'STUDENT', isDark: false },
      global: {
        plugins: [router],
        stubs: {
          SpringModal: { template: '<div><slot /></div>' },
          RealProgressBar: true,
        },
      },
    })

    const input = wrapper.get('[data-testid="command-palette-input"]')
    await input.setValue('等价类')
    expect(apiMock.fullTextSearch).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(280)
    await flushPromises()

    expect(apiMock.fullTextSearch).toHaveBeenCalledWith('等价类', undefined, 8)
    expect(wrapper.get('[data-testid="palette-search-engine"]').text()).toBe('Elasticsearch')

    const mark = wrapper.get('mark.palette-hl')
    expect(mark.text()).toBe('等价类')
    expect(wrapper.html()).toContain('&lt;script&gt;alert(1)&lt;/script&gt;')
    expect(wrapper.find('script').exists()).toBe(false)

    await wrapper.get('[data-testid="palette-item-fulltext:NOTE:42"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/notes?noteId=42')

    wrapper.unmount()
  })
})
