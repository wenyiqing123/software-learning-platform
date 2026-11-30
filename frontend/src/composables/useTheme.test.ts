import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { THEME_META_COLORS, initTheme, setTheme, toggleTheme, useTheme } from './useTheme'

describe('useTheme', () => {
  beforeEach(() => {
    window.localStorage.clear()
    delete document.documentElement.dataset.theme
    delete document.documentElement.dataset.themeSwitching
    document.documentElement.style.colorScheme = ''
    document.head.querySelectorAll('meta[name="theme-color"]').forEach(el => el.remove())
    const meta = document.createElement('meta')
    meta.name = 'theme-color'
    meta.content = '#f7f8fa'
    document.head.appendChild(meta)
  })

  afterEach(() => {
    vi.restoreAllMocks()
    setTheme('light')
  })

  it('defaults to light theme and persists toggles to localStorage, html data-theme and theme-color meta', () => {
    const rafCallbacks: FrameRequestCallback[] = []
    vi.spyOn(window, 'requestAnimationFrame').mockImplementation((cb) => {
      rafCallbacks.push(cb)
      return rafCallbacks.length
    })

    expect(initTheme()).toBe('light')
    const { theme, isDark } = useTheme()
    expect(theme.value).toBe('light')
    expect(isDark.value).toBe(false)
    expect(document.documentElement.dataset.theme).toBe('light')
    expect(document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')?.content).toBe(THEME_META_COLORS.light)

    const next = toggleTheme()
    expect(next).toBe('dark')
    expect(isDark.value).toBe(true)
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(document.documentElement.dataset.themeSwitching).toBe('true')
    expect(document.documentElement.style.colorScheme).toBe('dark')
    expect(document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')?.content).toBe(THEME_META_COLORS.dark)
    expect(window.localStorage.getItem('slp-theme')).toBe('dark')

    // 两帧后自动移除过渡抑制标记
    while (rafCallbacks.length) {
      const cb = rafCallbacks.shift()
      cb?.(16)
    }
    expect(document.documentElement.dataset.themeSwitching).toBeUndefined()

    expect(toggleTheme()).toBe('light')
    expect(document.documentElement.dataset.theme).toBe('light')
    expect(document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')?.content).toBe(THEME_META_COLORS.light)
    expect(window.localStorage.getItem('slp-theme')).toBe('light')
  })

  it('restores saved dark preference from localStorage', () => {
    window.localStorage.setItem('slp-theme', 'dark')
    expect(initTheme()).toBe('dark')
    const { isDark } = useTheme()
    expect(isDark.value).toBe(true)
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')?.content).toBe(THEME_META_COLORS.dark)
  })
})
