import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import GlobalSelectOverlay from './GlobalSelectOverlay.vue'

function createMockRect(rect: Partial<DOMRect>): DOMRect {
  return {
    left: rect.left ?? 100,
    top: rect.top ?? 120,
    right: rect.right ?? 320,
    bottom: rect.bottom ?? 156,
    width: rect.width ?? 220,
    height: rect.height ?? 36,
    x: rect.left ?? 100,
    y: rect.top ?? 120,
    toJSON: () => ({}),
  } as DOMRect
}

async function mountWithHost(html: string) {
  const host = document.createElement('div')
  host.className = 'app-shell'
  host.innerHTML = html
  document.body.appendChild(host)

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/other', component: { template: '<div />' } },
    ],
  })
  await router.push('/')
  await router.isReady()

  const wrapper = mount(GlobalSelectOverlay, {
    global: { plugins: [router] },
  })
  await flushPromises()
  return { host, wrapper, router }
}

afterEach(() => {
  document.body.innerHTML = ''
  vi.restoreAllMocks()
})

describe('GlobalSelectOverlay', () => {
  it('intercepts native select mousedown, parses title & meta badges, and commits selection via input/change events', async () => {
    const { host, wrapper } = await mountWithHost(`
      <label>
        所属课程
        <select aria-label="题库课程">
          <option value="1">软件测试 · 2026 秋季</option>
          <option value="2">MySQL与数据库 · 2026 秋季</option>
          <option value="3" disabled>停用课程 · 2025 春季</option>
        </select>
      </label>
    `)

    const select = host.querySelector('select') as HTMLSelectElement
    select.getBoundingClientRect = () => createMockRect({ left: 80, top: 100, right: 300, bottom: 136, width: 220, height: 36 })

    const inputSpy = vi.fn()
    const changeSpy = vi.fn()
    select.addEventListener('input', inputSpy)
    select.addEventListener('change', changeSpy)

    const downEvent = new MouseEvent('mousedown', { bubbles: true, cancelable: true, button: 0 })
    select.dispatchEvent(downEvent)
    await flushPromises()

    expect(downEvent.defaultPrevented).toBe(true)
    expect(select.dataset.selectOpen).toBe('true')
    expect(select.getAttribute('aria-expanded')).toBe('true')

    const menu = document.body.querySelector('[data-testid="global-select-menu"]') as HTMLElement
    expect(menu).not.toBeNull()
    expect(menu.getAttribute('role')).toBe('listbox')
    expect(Number(menu.style.zIndex)).toBeGreaterThanOrEqual(2200)
    expect(menu.style.position).toBe('fixed')
    expect(menu.textContent).toContain('题库课程')
    expect(menu.textContent).toContain('共 2 项')

    const opt0 = document.body.querySelector('[data-testid="global-select-option-0"]') as HTMLButtonElement
    const opt1 = document.body.querySelector('[data-testid="global-select-option-1"]') as HTMLButtonElement
    const opt2 = document.body.querySelector('[data-testid="global-select-option-2"]') as HTMLButtonElement

    expect(opt0.querySelector('.global-select-option-name')?.textContent).toBe('软件测试')
    expect(opt0.querySelector('.global-select-option-meta')?.textContent).toBe('2026 秋季')
    expect(opt0.getAttribute('aria-selected')).toBe('true')
    expect(opt2.disabled).toBe(true)

    opt1.click()
    await flushPromises()

    expect(select.value).toBe('2')
    expect(inputSpy).toHaveBeenCalledTimes(1)
    expect(changeSpy).toHaveBeenCalledTimes(1)
    expect(select.dataset.selectOpen).toBeUndefined()
    expect(document.body.querySelector('[data-testid="global-select-menu"]')).toBeNull()

    wrapper.unmount()
  })

  it('supports optgroups, upward flip near bottom viewport edge, Escape close, and skips multiple/disabled selects', async () => {
    Object.defineProperty(window, 'innerHeight', { value: 600, configurable: true })
    const { host, wrapper } = await mountWithHost(`
      <select id="grouped" aria-label="写入目标">
        <optgroup label="覆盖本机已有文件">
          <option value="a.md">a.md</option>
        </optgroup>
        <optgroup label="新建本机文件">
          <option value="new.md">new.md</option>
        </optgroup>
      </select>
      <select id="multi" multiple>
        <option value="1">One</option>
      </select>
      <select id="disabled-sel" disabled>
        <option value="1">One</option>
      </select>
    `)

    const grouped = host.querySelector('#grouped') as HTMLSelectElement
    grouped.getBoundingClientRect = () => createMockRect({ left: 120, top: 530, right: 340, bottom: 566, width: 220, height: 36 })

    // 底部空间不足时应自动向上翻转弹出
    grouped.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, button: 0 }))
    await flushPromises()

    const menu = document.body.querySelector('[data-testid="global-select-menu"]') as HTMLElement
    expect(menu).not.toBeNull()
    expect(menu.classList.contains('is-flipped')).toBe(true)
    expect(menu.textContent).toContain('覆盖本机已有文件')
    expect(menu.textContent).toContain('新建本机文件')

    // Escape 关闭下拉菜单并清理展开标志
    const esc = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
    window.dispatchEvent(esc)
    await flushPromises()
    expect(esc.defaultPrevented).toBe(true)
    expect(document.body.querySelector('[data-testid="global-select-menu"]')).toBeNull()
    expect(grouped.dataset.selectOpen).toBeUndefined()

    // multiple 与 disabled 原生 select 不应被拦截
    const multi = host.querySelector('#multi') as HTMLSelectElement
    const multiEvt = new MouseEvent('mousedown', { bubbles: true, cancelable: true, button: 0 })
    multi.dispatchEvent(multiEvt)
    await flushPromises()
    expect(multiEvt.defaultPrevented).toBe(false)
    expect(document.body.querySelector('[data-testid="global-select-menu"]')).toBeNull()

    const disabledSel = host.querySelector('#disabled-sel') as HTMLSelectElement
    const disabledEvt = new MouseEvent('mousedown', { bubbles: true, cancelable: true, button: 0 })
    disabledSel.dispatchEvent(disabledEvt)
    await flushPromises()
    expect(disabledEvt.defaultPrevented).toBe(false)

    wrapper.unmount()
  })
})
