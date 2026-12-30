import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MarkdownContent from './MarkdownContent.vue'
import CitationInlinePopover from './CitationInlinePopover.vue'

const mermaidApi = vi.hoisted(() => ({
  initialize: vi.fn(),
  parse: vi.fn(),
  render: vi.fn(),
}))

vi.mock('mermaid', () => ({
  default: mermaidApi,
}))

beforeEach(() => {
  mermaidApi.initialize.mockReset()
  mermaidApi.parse.mockResolvedValue(true)
  mermaidApi.render.mockResolvedValue({
    svg: '<svg xmlns="http://www.w3.org/2000/svg"><rect width="40" height="20" /></svg>',
  })
})

afterEach(() => vi.restoreAllMocks())

describe('MarkdownContent', () => {
  it('copies only the selected fenced code, leaving HTML as inert text', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.spyOn(window, 'navigator', 'get').mockReturnValue({ clipboard: { writeText } } as unknown as Navigator)
    const wrapper = mount(MarkdownContent, { props: { content: '```html\n<img src=x>\n```\n```text\nother code\n```' } })

    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.get('code').text()).toBe('<img src=x>')
    await wrapper.get('button[aria-label="复制代码"]').trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledExactlyOnceWith('<img src=x>')
    expect(wrapper.get('[role="status"]').text()).toBe('已复制')
  })

  it('announces clipboard failure without changing the code', async () => {
    vi.spyOn(window, 'navigator', 'get').mockReturnValue({ clipboard: { writeText: vi.fn().mockRejectedValue(new Error('denied')) } } as unknown as Navigator)
    const wrapper = mount(MarkdownContent, { props: { content: '```ts\nconst value = 2;\n```' } })
    await wrapper.get('button[aria-label="复制代码"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="status"]').text()).toBe('复制失败')
    expect(wrapper.get('code').text()).toBe('const value = 2;')
  })

  it('renders formatted bold text, inline code, blockquotes, ordered lists, and tables via safe Vue nodes', () => {
    const wrapper = mount(MarkdownContent, {
      props: {
        content: [
          '### 核心结论',
          '',
          '采用 **动宾短语** 描述 `加工` 逻辑。',
          '',
          '> 提示：禁止使用纯名词短语。',
          '',
          '| 对象 | 规则 |',
          '| --- | --- |',
          '| 加工 | 动宾短语 |',
        ].join('\n'),
      },
    })

    expect(wrapper.get('h4').text()).toBe('核心结论')
    expect(wrapper.get('strong').text()).toBe('动宾短语')
    expect(wrapper.get('p code').text()).toBe('加工')
    expect(wrapper.get('blockquote.markdown-quote').text()).toContain('禁止使用纯名词短语')
    expect(wrapper.findAll('table.markdown-table th').map(th => th.text())).toEqual(['对象', '规则'])
    expect(wrapper.findAll('table.markdown-table td').map(td => td.text())).toEqual(['加工', '动宾短语'])
  })

  it('keeps unclosed streaming mermaid blocks as code placeholder and renders MermaidDiagram when closed', async () => {
    const wrapper = mount(MarkdownContent, {
      props: {
        content: '正在绘制流程图：\n\n```mermaid\nflowchart LR\n  A[需求] --> B[设计]',
      },
    })

    expect(wrapper.find('[data-testid="mermaid-streaming-placeholder"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="mermaid-diagram-card"]').exists()).toBe(false)
    expect(mermaidApi.render).not.toHaveBeenCalled()

    await wrapper.setProps({
      content: '正在绘制流程图：\n\n```mermaid\nflowchart LR\n  A[需求] --> B[设计]\n```',
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="mermaid-streaming-placeholder"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="mermaid-diagram-card"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="mermaid-svg-stage"]').html()).toContain('<svg')
    wrapper.unmount()
  })

  it('renders deterministic inline citation markers with hover/focus popover, Escape close, and graph navigation link', async () => {
    const wrapper = mount(MarkdownContent, {
      props: {
        content: '需求分析用于编写需求规格说明书。也可以用 `需求分析` 代码块讨论无关内容。',
        citations: [
          { index: 1, subject: '需求分析', predicate: '输出', object: '需求规格说明书' },
          { index: 2, subject: '数据库设计', predicate: '生成', object: 'ER 图' },
        ],
      },
    })

    const btn = wrapper.get('[data-testid="inline-citation-1"]')
    const popover = wrapper.get('[data-testid="citation-popover-1"]')
    expect(btn.text()).toBe('[1]')
    expect(wrapper.find('[data-testid="inline-citation-2"]').exists()).toBe(false)
    expect(wrapper.findAll('.inline-citation-btn')).toHaveLength(1)
    expect(wrapper.get('.citation-hover-preview').text()).toContain('需求分析 — 输出 — 需求规格说明书')
    expect(popover.classes()).not.toContain('is-open')

    await btn.trigger('mouseenter')
    expect(popover.classes()).toContain('is-open')
    expect(btn.attributes('aria-expanded')).toBe('true')

    const graphBtn = wrapper.get('[data-testid="citation-popover-graph-1"]')
    await graphBtn.trigger('click')
    expect(wrapper.emitted('open-graph')).toEqual([['需求分析']])
    expect(popover.classes()).not.toContain('is-open')

    await btn.trigger('focusin')
    expect(popover.classes()).toContain('is-open')
    await btn.trigger('keydown.esc')
    expect(popover.classes()).not.toContain('is-open')

    await btn.trigger('click')
    expect(wrapper.emitted('select-citation')).toEqual([[1]])

    const withoutCitations = mount(MarkdownContent, {
      props: {
        content: '需求分析用于编写需求规格说明书。',
        citations: [],
      },
    })
    expect(withoutCitations.findAll('.inline-citation-btn')).toHaveLength(0)
  })

  it('positions citation popover with fixed viewport clamping and closes on scroll so it never stretches scrollbars', async () => {
    const innerWidthDescriptor = Object.getOwnPropertyDescriptor(window, 'innerWidth')
    const innerHeightDescriptor = Object.getOwnPropertyDescriptor(window, 'innerHeight')
    Object.defineProperty(window, 'innerWidth', { configurable: true, value: 1280 })
    Object.defineProperty(window, 'innerHeight', { configurable: true, value: 760 })

    const wrapper = mount(CitationInlinePopover, {
      props: {
        index: 14,
        preview: 'MySQL — 版本类型 — 两种不同的版本',
        triple: { index: 14, subject: 'MySQL', predicate: '版本类型', object: '两种不同的版本' },
      },
    })

    try {
      const wrapEl = wrapper.get('.citation-ref-wrap').element as HTMLElement
      const popoverEl = wrapper.get('[data-testid="citation-popover-14"]').element as HTMLElement
      vi.spyOn(wrapEl, 'getBoundingClientRect').mockReturnValue({
        top: 720,
        bottom: 740,
        left: 1180,
        right: 1210,
        width: 30,
        height: 20,
        x: 1180,
        y: 720,
        toJSON: () => ({}),
      } as DOMRect)
      vi.spyOn(popoverEl, 'getBoundingClientRect').mockReturnValue({
        top: 0,
        bottom: 180,
        left: 0,
        right: 300,
        width: 300,
        height: 180,
        x: 0,
        y: 0,
        toJSON: () => ({}),
      } as DOMRect)

      await wrapper.get('[data-testid="inline-citation-14"]').trigger('mouseenter')
      const popover = wrapper.get('[data-testid="citation-popover-14"]')
      expect(popover.classes()).toContain('is-open')
      expect(popover.classes()).not.toContain('side-bottom')
      const styleAttr = popover.attributes('style') || ''
      expect(styleAttr).toContain('top: 532px')
      expect(styleAttr).toContain('left: 968px')
      expect(styleAttr).toContain('transform: none')

      window.dispatchEvent(new Event('scroll'))
      await wrapper.vm.$nextTick()
      expect(popover.classes()).not.toContain('is-open')
    } finally {
      wrapper.unmount()
      vi.restoreAllMocks()
      if (innerWidthDescriptor) Object.defineProperty(window, 'innerWidth', innerWidthDescriptor)
      if (innerHeightDescriptor) Object.defineProperty(window, 'innerHeight', innerHeightDescriptor)
    }
  })

  it('invalidates memoized citation alignment when citations prop reference changes', async () => {
    const wrapper = mount(MarkdownContent, {
      props: {
        content: '黑盒测试用于验证功能需求。',
        citations: [{ index: 1, subject: '黑盒测试', predicate: '验证', object: '功能需求' }],
      },
    })
    expect(wrapper.find('[data-testid="inline-citation-1"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="inline-citation-3"]').exists()).toBe(false)

    await wrapper.setProps({
      citations: [{ index: 3, subject: '黑盒测试', predicate: '验证', object: '功能需求' }],
    })
    expect(wrapper.find('[data-testid="inline-citation-1"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="inline-citation-3"]').exists()).toBe(true)
  })

  it('renders streaming cursor inline inside the last paragraph or list item without adding an extra block row', () => {
    const idleWrapper = mount(MarkdownContent, {
      props: { content: '第一段\n\n第二段', streaming: false },
    })
    expect(idleWrapper.find('.streaming-cursor').exists()).toBe(false)

    const pWrapper = mount(MarkdownContent, {
      props: { content: '第一段\n\n第二段内容', streaming: true },
    })
    expect(pWrapper.findAll('.streaming-cursor')).toHaveLength(1)
    expect(pWrapper.findAll('p')[1].find('.streaming-cursor').exists()).toBe(true)
    expect(pWrapper.find('.markdown-content > .streaming-cursor').exists()).toBe(false)

    const listWrapper = mount(MarkdownContent, {
      props: { content: '- 要点一\n- 要点二', streaming: true },
    })
    expect(listWrapper.findAll('.streaming-cursor')).toHaveLength(1)
    expect(listWrapper.findAll('li')[1].find('.streaming-cursor').exists()).toBe(true)
    expect(listWrapper.find('.markdown-content > .streaming-cursor').exists()).toBe(false)
  })
})
