import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorComposer from './TutorComposer.vue'

describe('TutorComposer', () => {
  const baseProps = {
    question: '',
    loading: false,
    hintLoading: false,
    context: [{ label: '知识点', value: '数据流图' }],
  }

  it('renders no mode selector or compare toggle and supports input and submit', async () => {
    const wrapper = mount(TutorComposer, { props: baseProps })

    expect(wrapper.find('.tutor-mode-selector').exists()).toBe(false)
    expect(wrapper.find('.compare-toggle').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('对比三种方式')
    expect(wrapper.text()).not.toContain('大模型直答')

    await wrapper.get('#question-input').setValue('请举一个例子')
    await wrapper.setProps({ question: '请举一个例子' })
    await wrapper.get('[data-testid="tutor-send"]').trigger('click')

    expect(wrapper.emitted('update:question')?.at(-1)).toEqual(['请举一个例子'])
    expect(wrapper.emitted('submit')).toHaveLength(1)
  })

  it('prevents accidental submit during IME composition and allows Enter after composition ends', async () => {
    const wrapper = mount(TutorComposer, { props: { ...baseProps, question: '需求分析' } })
    const textarea = wrapper.get('#question-input')

    // isComposing 属性为 true 时不触发发送
    await textarea.trigger('keydown.enter', { isComposing: true })
    expect(wrapper.emitted('submit')).toBeUndefined()

    // compositionstart 到 compositionend 之间不触发发送
    await textarea.trigger('compositionstart')
    await textarea.trigger('keydown.enter')
    expect(wrapper.emitted('submit')).toBeUndefined()

    await textarea.trigger('compositionend')
    await textarea.trigger('keydown.enter')
    expect(wrapper.emitted('submit')).toHaveLength(1)

    // Shift + Enter 换行不发送
    await textarea.trigger('keydown.enter', { shiftKey: true })
    expect(wrapper.emitted('submit')).toHaveLength(1)
  })

  it('shows stop button instead of send while loading', () => {
    const wrapper = mount(TutorComposer, { props: { ...baseProps, question: '正在提问', loading: true } })

    expect(wrapper.find('[data-testid="tutor-send"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="tutor-stop"]').exists()).toBe(true)
  })

  it('renders step-hint switch control cleanly and emits toggle + dismiss-context actions', async () => {
    const wrapper = mount(TutorComposer, { props: { ...baseProps, question: '', stepHintEnabled: false } })

    const hintSwitch = wrapper.get('[data-testid="tutor-hint-toggle"]')
    expect(hintSwitch.attributes('role')).toBe('switch')
    expect(hintSwitch.attributes('aria-checked')).toBe('false')
    expect(hintSwitch.attributes('disabled')).toBeUndefined()

    await hintSwitch.trigger('click')
    expect(wrapper.emitted('update:stepHintEnabled')).toEqual([[true]])

    await wrapper.setProps({ stepHintEnabled: true })
    expect(hintSwitch.attributes('aria-checked')).toBe('true')
    expect(hintSwitch.classes()).toContain('is-active')

    await hintSwitch.trigger('click')
    expect(wrapper.emitted('update:stepHintEnabled')).toEqual([[true], [false]])

    await wrapper.get('.tutor-context-close').trigger('click')
    expect(wrapper.emitted('dismiss-context')).toHaveLength(1)
  })

  it('renders uploaded attachments above textarea, allows files-only submit, and emits add/remove events', async () => {
    const attachments = [
      {
        id: 'att-word-1',
        name: '实验报告模板——计算机组成原理.docx',
        extension: 'docx',
        category: 'word' as const,
        mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        sizeBytes: 12040,
        charCount: 380,
        truncated: false,
        summaryHint: 'Word 文档 · 380 字',
        extractedText: '实验目的与要求',
        status: 'ready' as const,
      },
    ]
    const wrapper = mount(TutorComposer, { props: { ...baseProps, question: '', attachments } })

    const strip = wrapper.get('[data-testid="tutor-attachment-strip"]')
    expect(strip.text()).toContain('实验报告模板——计算机组成原理.docx')
    expect(strip.text()).toContain('W')

    // 附件卡片位于 textarea 上方
    const stripEl = strip.element
    const textareaEl = wrapper.get('#question-input').element
    expect(stripEl.compareDocumentPosition(textareaEl) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()

    // 不输入文字也可直接发送附件解析请求
    const sendBtn = wrapper.get('[data-testid="tutor-send"]')
    expect(sendBtn.attributes('disabled')).toBeUndefined()
    await sendBtn.trigger('click')
    expect(wrapper.emitted('submit')).toHaveLength(1)

    await wrapper.get('[data-testid="tutor-attachment-remove"]').trigger('click')
    expect(wrapper.emitted('remove-attachment')).toEqual([['att-word-1']])
  })

  it('renders Socratic guidance switch cleanly and emits update:socraticMode', async () => {
    const wrapper = mount(TutorComposer, { props: { ...baseProps, socraticMode: false } })
    const socraticSwitch = wrapper.get('[data-testid="tutor-socratic-switch"]')
    expect(socraticSwitch.attributes('role')).toBe('switch')
    expect(socraticSwitch.attributes('aria-checked')).toBe('false')
    expect(socraticSwitch.text()).toContain('苏格拉底引导')

    await socraticSwitch.trigger('click')
    expect(wrapper.emitted('update:socraticMode')).toEqual([[true]])

    await wrapper.setProps({ socraticMode: true })
    expect(socraticSwitch.attributes('aria-checked')).toBe('true')
    expect(socraticSwitch.classes()).toContain('is-active')
  })

  it('opens slash skill listbox on / input, supports ArrowDown/Enter selection, intent chip clear, and local file pills', async () => {
    const wrapper = mount(TutorComposer, { props: { ...baseProps, question: '' } })
    const textarea = wrapper.get('#question-input')

    await textarea.setValue('/')
    await wrapper.setProps({ question: '/' })
    const menu = wrapper.get('[data-testid="tutor-slash-menu"]')
    expect(menu.attributes('role')).toBe('listbox')
    expect(menu.text()).toContain('/doc')
    expect(menu.text()).toContain('/diff')
    expect(menu.text()).toContain('/diag')
    expect(menu.text()).toContain('/plan')
    expect(menu.text()).toContain('/action')
    expect(menu.text()).toContain('/socratic')

    // 向下选中 /plan（初始 index=0 为 /doc，按 3 次到 /plan）并按 Enter 应用
    await textarea.trigger('keydown', { key: 'ArrowDown' })
    await textarea.trigger('keydown', { key: 'ArrowDown' })
    await textarea.trigger('keydown', { key: 'ArrowDown' })
    await textarea.trigger('keydown.enter')

    expect(wrapper.emitted('update:intentHint')?.at(-1)).toEqual(['plan'])
    expect(wrapper.emitted('update:question')?.at(-1)).toEqual([''])
    expect(wrapper.emitted('submit')).toBeUndefined()

    await wrapper.setProps({
      question: '',
      intentHint: 'plan',
      localFiles: [
        { filename: 'notes.md', extension: '.md', content: '# 笔记', sha256: 'abc', sizeBytes: 12, truncated: true },
      ],
    })
    expect(wrapper.get('[data-testid="tutor-intent-hint-chip"]').text()).toContain('/plan')
    const localPill = wrapper.get('[data-testid="tutor-local-file-pill"]')
    expect(localPill.text()).toContain('notes.md')
    expect(localPill.text()).toContain('节选')

    // 引用本机文件时即使输入框为空也可直接发送
    expect(wrapper.get('[data-testid="tutor-send"]').attributes('disabled')).toBeUndefined()

    await wrapper.get('[data-testid="tutor-intent-hint-clear"]').trigger('click')
    expect(wrapper.emitted('update:intentHint')?.at(-1)).toEqual([''])

    await wrapper.get('[data-testid="tutor-local-file-remove"]').trigger('click')
    expect(wrapper.emitted('remove-local-file')?.[0]).toEqual(['notes.md'])
  })

  it('renders mid-run steering controls when loading with activeRunId and emits APPEND/REDIRECT/ABORT', async () => {
    const wrapper = mount(TutorComposer, {
      props: {
        ...baseProps,
        loading: true,
        activeRunId: 'run_live_001',
        activeLoopState: 'REASONING',
        activeLoopStep: 2,
      },
    })

    const bar = wrapper.get('[data-testid="tutor-steer-bar"]')
    expect(bar.text()).toContain('推理决策')
    expect(bar.text()).toContain('第 2 步')
    expect(wrapper.find('[data-testid="tutor-stop"]').exists()).toBe(true)

    // 空白输入时补充约束/改道重规划禁用，暂停并存快照始终可用
    expect(wrapper.get('[data-testid="tutor-steer-append"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="tutor-steer-redirect"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="tutor-steer-abort"]').attributes('disabled')).toBeUndefined()

    const steerInput = wrapper.get('[data-testid="tutor-steer-input"]')
    await steerInput.setValue('请用对比表格展示')
    await wrapper.get('[data-testid="tutor-steer-append"]').trigger('click')
    expect(wrapper.emitted('steer')?.[0]).toEqual([{ action: 'APPEND', instruction: '请用对比表格展示' }])
    expect((steerInput.element as HTMLInputElement).value).toBe('')

    await steerInput.setValue('先分析错题分布')
    await wrapper.get('[data-testid="tutor-steer-redirect"]').trigger('click')
    expect(wrapper.emitted('steer')?.[1]).toEqual([{ action: 'REDIRECT', instruction: '先分析错题分布' }])

    await wrapper.get('[data-testid="tutor-steer-abort"]').trigger('click')
    expect(wrapper.emitted('steer')?.[2]).toEqual([{ action: 'ABORT' }])

    await wrapper.setProps({ steerFeedback: '已收到补充要求（序号 #1）' })
    expect(wrapper.get('[data-testid="tutor-steer-feedback"]').text()).toContain('已收到补充要求')
  })
})
