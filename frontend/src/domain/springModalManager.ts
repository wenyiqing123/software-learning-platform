/**
 * 全局居中弹窗栈管理器
 *
 * 负责：
 * 1. 多弹窗/嵌套弹窗层级追踪与遮罩防过黑通知；
 * 2. 引用计数式 body 滚动锁定（与滚动条补偿，避免开关抖动）；
 * 3. 单一捕获阶段 Escape 栈顶拦截与 Tab Focus Trap。
 */

export interface ManagedModalEntry {
  id: number
  lockScroll: boolean
  getContainer: () => HTMLElement | null
  onEscape: () => boolean
  onDepthChange?: (depth: number) => void
}

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
  '[contenteditable="true"]',
].join(', ')

const activeStack: ManagedModalEntry[] = []

let modalIdSequence = 0
let keyListenerAttached = false
let scrollLocked = false
let savedBodyOverflow: string | null = null
let savedBodyPaddingRight: string | null = null

export function allocateModalId(): number {
  modalIdSequence += 1
  return modalIdSequence
}

function notifyDepths() {
  for (let i = 0; i < activeStack.length; i++) {
    activeStack[i]!.onDepthChange?.(i)
  }
}

function getFocusableElements(container: HTMLElement): HTMLElement[] {
  const candidates = Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR))
  return candidates.filter((el) => {
    if (el.hasAttribute('disabled') || el.getAttribute('aria-hidden') === 'true') return false
    if (el.tabIndex < 0) return false
    if (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
      const style = window.getComputedStyle(el)
      if (style.display === 'none' || style.visibility === 'hidden') return false
    }
    return true
  })
}

function handleTabTrap(event: KeyboardEvent, container: HTMLElement) {
  const focusables = getFocusableElements(container)
  if (!focusables.length) {
    event.preventDefault()
    if (container.tabIndex < 0) container.tabIndex = -1
    container.focus()
    return
  }

  const first = focusables[0]!
  const last = focusables[focusables.length - 1]!
  const active = typeof document !== 'undefined' ? (document.activeElement as HTMLElement | null) : null
  const inside = Boolean(active && container.contains(active))

  if (event.shiftKey) {
    if (!inside || active === first || active === container) {
      event.preventDefault()
      last.focus()
    }
    return
  }

  if (!inside || active === last) {
    event.preventDefault()
    first.focus()
  }
}

function onGlobalCaptureKeydown(event: KeyboardEvent) {
  if (!activeStack.length) return
  const top = activeStack[activeStack.length - 1]!

  if (event.key === 'Escape') {
    const handled = top.onEscape()
    if (handled) {
      event.preventDefault()
      event.stopPropagation()
      event.stopImmediatePropagation()
    }
    return
  }

  if (event.key === 'Tab') {
    const container = top.getContainer()
    if (container) {
      handleTabTrap(event, container)
    }
  }
}

function syncKeyListener() {
  if (typeof window === 'undefined') return
  if (activeStack.length > 0 && !keyListenerAttached) {
    window.addEventListener('keydown', onGlobalCaptureKeydown, true)
    keyListenerAttached = true
  } else if (activeStack.length === 0 && keyListenerAttached) {
    window.removeEventListener('keydown', onGlobalCaptureKeydown, true)
    keyListenerAttached = false
  }
}

function syncScrollLock() {
  if (typeof document === 'undefined' || typeof window === 'undefined') return
  const needLock = activeStack.some((entry) => entry.lockScroll)

  if (needLock && !scrollLocked) {
    savedBodyOverflow = document.body.style.overflow
    savedBodyPaddingRight = document.body.style.paddingRight

    const scrollbarWidth = window.innerWidth - document.documentElement.clientWidth
    const rootGutter = window.getComputedStyle(document.documentElement).scrollbarGutter || ''
    if (scrollbarWidth > 0 && !rootGutter.includes('stable')) {
      const currentPad = Number.parseFloat(window.getComputedStyle(document.body).paddingRight) || 0
      document.body.style.paddingRight = `${currentPad + scrollbarWidth}px`
    }

    document.body.style.overflow = 'hidden'
    scrollLocked = true
    return
  }

  if (!needLock && scrollLocked) {
    document.body.style.overflow = savedBodyOverflow ?? ''
    document.body.style.paddingRight = savedBodyPaddingRight ?? ''
    savedBodyOverflow = null
    savedBodyPaddingRight = null
    scrollLocked = false
  }
}

export function registerModal(entry: ManagedModalEntry): number {
  const existingIdx = activeStack.findIndex((item) => item.id === entry.id)
  if (existingIdx !== -1) {
    activeStack.splice(existingIdx, 1)
  }
  activeStack.push(entry)
  syncScrollLock()
  syncKeyListener()
  notifyDepths()
  return activeStack.length - 1
}

export function unregisterModal(id: number): void {
  const idx = activeStack.findIndex((item) => item.id === id)
  if (idx === -1) return
  activeStack.splice(idx, 1)
  syncScrollLock()
  syncKeyListener()
  notifyDepths()
}

export function getModalDepth(id: number): number {
  return activeStack.findIndex((item) => item.id === id)
}

export function isTopModal(id: number): boolean {
  if (!activeStack.length) return false
  return activeStack[activeStack.length - 1]!.id === id
}

export function getActiveModalCount(): number {
  return activeStack.length
}

export function getModalCardFocusableElements(container: HTMLElement | null): HTMLElement[] {
  if (!container) return []
  return getFocusableElements(container)
}

export function resetModalManagerForTests(): void {
  activeStack.splice(0, activeStack.length)
  syncScrollLock()
  syncKeyListener()
}
