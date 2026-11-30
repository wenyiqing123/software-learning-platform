import { computed, ref } from 'vue'

export type ThemeMode = 'light' | 'dark'

const THEME_STORAGE_KEY = 'slp-theme'

export const THEME_META_COLORS: Record<ThemeMode, string> = {
  light: '#f7f8fa',
  dark: '#111a18',
}

let themeSwitchFrame: number | null = null

function syncThemeMetaColor(mode: ThemeMode) {
  if (typeof document === 'undefined') return
  const meta = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')
  if (meta) {
    meta.content = THEME_META_COLORS[mode]
  }
}

function readStoredTheme(): ThemeMode {
  if (typeof window === 'undefined') return 'light'
  try {
    const saved = window.localStorage.getItem(THEME_STORAGE_KEY)
    if (saved === 'dark' || saved === 'light') return saved
  } catch {
    // 忽略存储不可用时的异常
  }
  return 'light'
}

const theme = ref<ThemeMode>(readStoredTheme())

export function applyThemeToDocument(mode: ThemeMode, suppressTransition = false) {
  if (typeof document === 'undefined') return
  const root = document.documentElement
  if (suppressTransition) {
    root.dataset.themeSwitching = 'true'
    if (typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function' && themeSwitchFrame !== null) {
      window.cancelAnimationFrame(themeSwitchFrame)
      themeSwitchFrame = null
    }
  }
  root.dataset.theme = mode
  root.style.colorScheme = mode
  syncThemeMetaColor(mode)
  if (suppressTransition) {
    if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
      themeSwitchFrame = window.requestAnimationFrame(() => {
        themeSwitchFrame = window.requestAnimationFrame(() => {
          delete root.dataset.themeSwitching
          themeSwitchFrame = null
        })
      })
    } else {
      delete root.dataset.themeSwitching
    }
  }
}

export function initTheme() {
  const mode = readStoredTheme()
  theme.value = mode
  applyThemeToDocument(mode, false)
  return mode
}

export function setTheme(mode: ThemeMode) {
  const changed = theme.value !== mode
  theme.value = mode
  applyThemeToDocument(mode, changed)
  if (typeof window !== 'undefined') {
    try {
      window.localStorage.setItem(THEME_STORAGE_KEY, mode)
    } catch {
      // 忽略私有模式存储限制
    }
  }
}

export function toggleTheme() {
  const next: ThemeMode = theme.value === 'dark' ? 'light' : 'dark'
  setTheme(next)
  return next
}

export function useTheme() {
  const isDark = computed(() => theme.value === 'dark')
  return {
    theme,
    isDark,
    initTheme,
    setTheme,
    toggleTheme,
  }
}
