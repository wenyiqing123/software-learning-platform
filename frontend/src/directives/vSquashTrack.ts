import type { Directive, DirectiveBinding } from 'vue'
import {
  animateSquashThumb,
  applyThumbRect,
  measureRelativeRect,
  rectsNearlyEqual,
  type SquashAnimationHandle,
  type SquashRect,
} from '../domain/squashStretchMotion'

export type SquashVariant =
  | 'surface'
  | 'accent-soft'
  | 'accent-soft-bordered'
  | 'nav-primary'
  | 'nav-sub'
  | 'menu'

export interface SquashTrackOptions {
  /** 可交互子项选择器，默认为分段按钮/标签/菜单项 */
  itemSelector?: string
  /** 激活类名，默认为 'active' */
  activeClass?: string
  /** 滑块外观变体 */
  variant?: SquashVariant
  /** 是否在鼠标悬停/键盘焦点切换浏览项时同步滑动跟随（适用于下拉菜单/悬浮菜单） */
  trackHover?: boolean
  /** 动画时长（ms），默认 420ms */
  durationMs?: number
  /** 是否禁用 */
  disabled?: boolean
}

export type SquashTrackBindingValue = SquashTrackOptions | SquashVariant | boolean | undefined

const DEFAULT_SELECTOR = 'button, a, [role="tab"], [role="menuitem"], [role="radio"]'

interface NormalizedOptions {
  itemSelector: string
  activeClass: string
  variant: SquashVariant
  trackHover: boolean
  durationMs?: number
  disabled: boolean
}

interface SquashTrackRuntime {
  opts: NormalizedOptions
  thumb: HTMLSpanElement
  mutationObserver: MutationObserver | null
  resizeObserver: ResizeObserver | null
  activeHandle: SquashAnimationHandle | null
  currentEl: HTMLElement | null
  lastRect: SquashRect | null
  hoverEl: HTMLElement | null
  focusEl: HTMLElement | null
  lastPointerType: string
  lastTouchAt: number
  hasSyncedOnce: boolean
  pendingSync: boolean
  pendingAllowAnimate: boolean
  onPointerDown: (e: PointerEvent) => void
  onMouseOver: (e: MouseEvent) => void
  onMouseLeave: () => void
  onFocusIn: (e: FocusEvent) => void
  onFocusOut: (e: FocusEvent) => void
  onScroll: () => void
  onWindowResize: () => void
  onMotionEnd: (e: Event) => void
  onDockSettled: () => void
}

const runtimeMap = new WeakMap<HTMLElement, SquashTrackRuntime>()

function normalizeOptions(value: SquashTrackBindingValue): NormalizedOptions {
  if (value === false) {
    return {
      itemSelector: DEFAULT_SELECTOR,
      activeClass: 'active',
      variant: 'surface',
      trackHover: false,
      disabled: true,
    }
  }
  if (typeof value === 'string') {
    return {
      itemSelector: DEFAULT_SELECTOR,
      activeClass: 'active',
      variant: value,
      trackHover: value === 'menu',
      disabled: false,
    }
  }
  if (value && typeof value === 'object') {
    const variant = value.variant ?? 'surface'
    return {
      itemSelector: value.itemSelector ?? DEFAULT_SELECTOR,
      activeClass: value.activeClass ?? 'active',
      variant,
      trackHover: value.trackHover ?? variant === 'menu',
      durationMs: value.durationMs,
      disabled: Boolean(value.disabled),
    }
  }
  return {
    itemSelector: DEFAULT_SELECTOR,
    activeClass: 'active',
    variant: 'surface',
    trackHover: false,
    disabled: false,
  }
}

function isDisabledItem(el: HTMLElement): boolean {
  if ('disabled' in el && Boolean((el as HTMLButtonElement).disabled)) return true
  return el.getAttribute('aria-disabled') === 'true'
}

function resolveEventItem(
  eventTarget: EventTarget | null,
  trackEl: HTMLElement,
  itemSelector: string,
): HTMLElement | null {
  if (!eventTarget || typeof (eventTarget as Element).closest !== 'function') return null
  const matched = (eventTarget as Element).closest(itemSelector) as HTMLElement | null
  if (!matched || matched === trackEl || !trackEl.contains(matched)) return null
  if (matched.classList.contains('squash-thumb')) return null
  // 防止内部嵌套的另一条 .squash-track（如展开子菜单）事件冒泡劫持外层滑块
  if (matched.closest('.squash-track') !== trackEl) return null
  return matched
}

function findActiveItem(trackEl: HTMLElement, opts: NormalizedOptions): HTMLElement | null {
  const candidates = Array.from(trackEl.querySelectorAll<HTMLElement>(opts.itemSelector))
    .filter(item => !item.classList.contains('squash-thumb') && item.closest('.squash-track') === trackEl)

  // 优先匹配显式激活类名/控件属性（避免共享 path 的 RouterLink 在同级多节点上同时挂 aria-current="page" 劫持首项）
  for (const item of candidates) {
    if (
      item.classList.contains(opts.activeClass)
      || item.classList.contains('is-active')
      || item.getAttribute('aria-selected') === 'true'
      || item.getAttribute('aria-pressed') === 'true'
      || item.getAttribute('aria-checked') === 'true'
    ) {
      return item
    }
  }
  for (const item of candidates) {
    const ariaCurrent = item.getAttribute('aria-current')
    if (ariaCurrent === 'page' || ariaCurrent === 'step' || ariaCurrent === 'true') {
      return item
    }
  }
  return null
}

function resolveTargetItem(trackEl: HTMLElement, runtime: SquashTrackRuntime): HTMLElement | null {
  const { opts } = runtime
  if (opts.trackHover) {
    if (runtime.hoverEl && runtime.hoverEl.isConnected && trackEl.contains(runtime.hoverEl) && !isDisabledItem(runtime.hoverEl)) {
      return runtime.hoverEl
    }
    if (runtime.focusEl && runtime.focusEl.isConnected && trackEl.contains(runtime.focusEl) && !isDisabledItem(runtime.focusEl)) {
      return runtime.focusEl
    }
  }
  return findActiveItem(trackEl, opts)
}

function syncTargetBorderRadius(thumb: HTMLSpanElement, targetEl: HTMLElement) {
  if (typeof window === 'undefined' || typeof window.getComputedStyle !== 'function') return
  const radius = window.getComputedStyle(targetEl).borderRadius
  if (radius && radius !== '0px') {
    thumb.style.borderRadius = radius
  } else {
    thumb.style.borderRadius = ''
  }
}

function hideThumb(trackEl: HTMLElement, runtime: SquashTrackRuntime) {
  runtime.activeHandle?.cancel()
  runtime.activeHandle = null
  delete trackEl.dataset.squashAnimating
  runtime.thumb.style.opacity = '0'
  runtime.thumb.style.transform = ''
  runtime.thumb.style.willChange = ''
  runtime.currentEl = null
  runtime.lastRect = null
  trackEl.dataset.squashPositioned = 'false'
}

function ensureThumbConnected(trackEl: HTMLElement, thumb: HTMLSpanElement) {
  if (!thumb.isConnected || thumb.parentElement !== trackEl) {
    trackEl.appendChild(thumb)
  }
}

function startThumbAnimation(
  trackEl: HTMLElement,
  runtime: SquashTrackRuntime,
  fromRect: SquashRect,
  toRect: SquashRect,
) {
  runtime.thumb.style.transformOrigin = 'center center'
  trackEl.dataset.squashAnimating = 'true'
  runtime.activeHandle = animateSquashThumb(runtime.thumb, fromRect, toRect, {
    durationMs: runtime.opts.durationMs,
    onFinish: () => {
      runtime.activeHandle = null
      delete trackEl.dataset.squashAnimating
      if (trackEl.classList.contains('dock-track')) {
        if (trackEl.dataset.dockActive === 'true') {
          trackEl.dispatchEvent(new CustomEvent('squash:settled'))
        } else {
          runtime.thumb.style.transformOrigin = 'center center'
          runtime.thumb.style.transform = ''
          runtime.lastRect = null
          if (trackEl.isConnected) {
            syncThumb(trackEl, false)
          }
        }
      }
    },
  })
}

function syncThumb(trackEl: HTMLElement, allowAnimate: boolean) {
  const runtime = runtimeMap.get(trackEl)
  if (!runtime) return

  if (runtime.opts.disabled) {
    hideThumb(trackEl, runtime)
    return
  }

  ensureThumbConnected(trackEl, runtime.thumb)
  const targetEl = resolveTargetItem(trackEl, runtime)

  if (!targetEl) {
    hideThumb(trackEl, runtime)
    runtime.hasSyncedOnce = true
    return
  }

  const toRect = measureRelativeRect(trackEl, targetEl)
  if (toRect.width <= 0.5 || toRect.height <= 0.5) {
    if (runtime.currentEl !== null || runtime.lastRect !== null) {
      hideThumb(trackEl, runtime)
    }
    return
  }

  syncTargetBorderRadius(runtime.thumb, targetEl)
  trackEl.dataset.squashPositioned = 'true'
  runtime.thumb.style.opacity = '1'

  const previousEl = runtime.currentEl
  const previousRect = runtime.lastRect
  const isFirstMeasured = !runtime.hasSyncedOnce || !previousEl || !previousRect

  runtime.hasSyncedOnce = true
  runtime.currentEl = targetEl

  if (isFirstMeasured) {
    runtime.activeHandle?.cancel()
    delete trackEl.dataset.squashAnimating
    runtime.activeHandle = null
    applyThumbRect(runtime.thumb, toRect)
    runtime.thumb.style.transform = ''
    runtime.thumb.style.willChange = ''
    runtime.lastRect = toRect
    return
  }

  const dockActive = trackEl.dataset.dockActive === 'true'
  // 悬浮 Dock 逐帧托管同一激活项（或正在滑向同一激活项的途中间歇微调）时让当前动画完成并在 squash:settled 对齐
  if (dockActive && previousEl === targetEl) {
    return
  }

  if (previousEl === targetEl) {
    if (!rectsNearlyEqual(previousRect, toRect)) {
      if (runtime.activeHandle) {
        // 正在飞向同一目标途中因父容器折叠或滚动条出现导致目标微移，从实时位置接力重飞而非打断取消
        const liveFromRect = runtime.activeHandle.animation
          ? measureRelativeRect(trackEl, runtime.thumb, true)
          : previousRect
        const validFrom = liveFromRect.width > 0.5 && liveFromRect.height > 0.5 ? liveFromRect : previousRect
        runtime.activeHandle.cancel()
        runtime.lastRect = toRect
        if (rectsNearlyEqual(validFrom, toRect)) {
          delete trackEl.dataset.squashAnimating
          applyThumbRect(runtime.thumb, toRect)
          runtime.activeHandle = null
        } else {
          startThumbAnimation(trackEl, runtime, validFrom, toRect)
        }
      } else {
        applyThumbRect(runtime.thumb, toRect)
        runtime.thumb.style.transform = ''
        runtime.thumb.style.willChange = ''
        runtime.lastRect = toRect
      }
    }
    return
  }

  // 明确禁止动画（如仅几何重排且并非目标切换途中）时静默对齐终态尺寸
  if (!allowAnimate) {
    runtime.activeHandle?.cancel()
    delete trackEl.dataset.squashAnimating
    runtime.activeHandle = null
    applyThumbRect(runtime.thumb, toRect)
    runtime.thumb.style.transform = ''
    runtime.thumb.style.willChange = ''
    runtime.lastRect = toRect
    return
  }

  // 若上一段形变仍在途中被打断，实时捕获当前帧未缩放坐标无缝起跳；若处于悬浮 Dock，则从当前视觉滑块起跳
  const liveFromRect = runtime.activeHandle?.animation
    ? measureRelativeRect(trackEl, runtime.thumb, true)
    : dockActive
      ? measureRelativeRect(trackEl, runtime.thumb, false)
      : previousRect

  const validFrom = liveFromRect.width > 0.5 && liveFromRect.height > 0.5
    ? liveFromRect
    : previousRect

  runtime.activeHandle?.cancel()
  runtime.lastRect = toRect

  if (rectsNearlyEqual(validFrom, toRect)) {
    delete trackEl.dataset.squashAnimating
    applyThumbRect(runtime.thumb, toRect)
    runtime.activeHandle = null
    if (dockActive) {
      trackEl.dispatchEvent(new CustomEvent('squash:settled'))
    }
    return
  }

  startThumbAnimation(trackEl, runtime, validFrom, toRect)
}

function scheduleSync(trackEl: HTMLElement, allowAnimate: boolean) {
  const runtime = runtimeMap.get(trackEl)
  if (!runtime) return
  runtime.pendingAllowAnimate = runtime.pendingAllowAnimate || allowAnimate
  if (runtime.pendingSync) return
  runtime.pendingSync = true
  queueMicrotask(() => {
    const animate = runtime.pendingAllowAnimate
    runtime.pendingSync = false
    runtime.pendingAllowAnimate = false
    if (!trackEl.isConnected) return
    syncThumb(trackEl, animate)
  })
}

function setupRuntime(trackEl: HTMLElement, opts: NormalizedOptions) {
  trackEl.classList.add('squash-track')
  trackEl.dataset.squashTrack = 'ready'
  trackEl.dataset.squashVariant = opts.variant
  trackEl.dataset.squashHover = opts.trackHover ? 'true' : 'false'

  if (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
    if (window.getComputedStyle(trackEl).position === 'static') {
      trackEl.style.position = 'relative'
    }
  }

  const thumb = document.createElement('span')
  thumb.className = 'squash-thumb'
  thumb.setAttribute('aria-hidden', 'true')
  thumb.setAttribute('data-testid', 'squash-thumb')
  thumb.style.opacity = '0'
  trackEl.appendChild(thumb)

  const runtime: SquashTrackRuntime = {
    opts,
    thumb,
    mutationObserver: null,
    resizeObserver: null,
    activeHandle: null,
    currentEl: null,
    lastRect: null,
    hoverEl: null,
    focusEl: null,
    lastPointerType: 'mouse',
    lastTouchAt: 0,
    hasSyncedOnce: false,
    pendingSync: false,
    pendingAllowAnimate: false,
    onPointerDown: (e: PointerEvent) => {
      runtime.lastPointerType = e.pointerType || 'mouse'
      if (runtime.lastPointerType === 'touch') {
        runtime.lastTouchAt = Date.now()
      }
    },
    onMouseOver: (e: MouseEvent) => {
      if (!runtime.opts.trackHover) return
      if (runtime.lastPointerType === 'touch' && Date.now() - runtime.lastTouchAt < 650) return
      const item = resolveEventItem(e.target, trackEl, runtime.opts.itemSelector)
      if (!item || isDisabledItem(item)) return
      if (runtime.hoverEl !== item) {
        runtime.hoverEl = item
        syncThumb(trackEl, true)
      }
    },
    onMouseLeave: () => {
      if (!runtime.opts.trackHover || !runtime.hoverEl) return
      runtime.hoverEl = null
      syncThumb(trackEl, true)
    },
    onFocusIn: (e: FocusEvent) => {
      if (!runtime.opts.trackHover) return
      const item = resolveEventItem(e.target, trackEl, runtime.opts.itemSelector)
      if (!item || isDisabledItem(item)) return
      if (runtime.focusEl !== item) {
        runtime.focusEl = item
        syncThumb(trackEl, true)
      }
    },
    onFocusOut: (e: FocusEvent) => {
      if (!runtime.opts.trackHover) return
      const related = e.relatedTarget as Node | null
      if (!related || !trackEl.contains(related)) {
        if (runtime.focusEl !== null) {
          runtime.focusEl = null
          syncThumb(trackEl, true)
        }
      }
    },
    onScroll: () => {
      // 存在独立滑块滚动同步需求时由 scrollLeft/scrollTop 自动维持，无需重置位置
    },
    onWindowResize: () => {
      if (trackEl.dataset.dockActive === 'true') return
      scheduleSync(trackEl, false)
    },
    onMotionEnd: (e: Event) => {
      if (e.target === thumb || trackEl.dataset.dockActive === 'true') return
      if (trackEl.dataset.squashAnimating === 'true') return
      scheduleSync(trackEl, false)
    },
    onDockSettled: () => {
      if (trackEl.dataset.squashAnimating === 'true') return
      runtime.thumb.style.transformOrigin = 'center center'
      runtime.thumb.style.transform = ''
      runtime.thumb.style.willChange = ''
      runtime.lastRect = null
      syncThumb(trackEl, false)
    },
  }

  runtimeMap.set(trackEl, runtime)

  trackEl.addEventListener('pointerdown', runtime.onPointerDown, { passive: true })
  trackEl.addEventListener('mouseover', runtime.onMouseOver, { passive: true })
  trackEl.addEventListener('mouseleave', runtime.onMouseLeave, { passive: true })
  trackEl.addEventListener('focusin', runtime.onFocusIn, { passive: true })
  trackEl.addEventListener('focusout', runtime.onFocusOut, { passive: true })
  trackEl.addEventListener('animationend', runtime.onMotionEnd, true)
  trackEl.addEventListener('transitionend', runtime.onMotionEnd, true)
  trackEl.addEventListener('dock:settled', runtime.onDockSettled)

  if (typeof window !== 'undefined') {
    window.addEventListener('resize', runtime.onWindowResize, { passive: true })
  }

  if (typeof document !== 'undefined' && document.fonts?.ready) {
    void document.fonts.ready.then(() => {
      if (!trackEl.isConnected || runtimeMap.get(trackEl) !== runtime) return
      if (trackEl.dataset.dockActive === 'true' || trackEl.dataset.squashAnimating === 'true') return
      scheduleSync(trackEl, false)
    })
  }

  if (typeof MutationObserver !== 'undefined') {
    runtime.mutationObserver = new MutationObserver((records) => {
      const hasExternalMutation = records.some((r) => r.target !== thumb && r.target.parentNode !== thumb)
      if (!hasExternalMutation) return
      scheduleSync(trackEl, true)
    })
    runtime.mutationObserver.observe(trackEl, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['class', 'aria-selected', 'aria-pressed', 'aria-current', 'aria-checked'],
    })
  }

  if (typeof ResizeObserver !== 'undefined') {
    runtime.resizeObserver = new ResizeObserver(() => {
      if (trackEl.dataset.dockActive === 'true') return
      scheduleSync(trackEl, false)
    })
    runtime.resizeObserver.observe(trackEl)
  }

  syncThumb(trackEl, false)
}

function cleanupRuntime(trackEl: HTMLElement) {
  const runtime = runtimeMap.get(trackEl)
  if (!runtime) return

  runtime.activeHandle?.cancel()
  runtime.mutationObserver?.disconnect()
  runtime.resizeObserver?.disconnect()

  trackEl.removeEventListener('pointerdown', runtime.onPointerDown)
  trackEl.removeEventListener('mouseover', runtime.onMouseOver)
  trackEl.removeEventListener('mouseleave', runtime.onMouseLeave)
  trackEl.removeEventListener('focusin', runtime.onFocusIn)
  trackEl.removeEventListener('focusout', runtime.onFocusOut)
  trackEl.removeEventListener('animationend', runtime.onMotionEnd, true)
  trackEl.removeEventListener('transitionend', runtime.onMotionEnd, true)
  trackEl.removeEventListener('dock:settled', runtime.onDockSettled)

  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', runtime.onWindowResize)
  }

  runtime.thumb.remove()
  delete trackEl.dataset.squashTrack
  delete trackEl.dataset.squashVariant
  delete trackEl.dataset.squashHover
  delete trackEl.dataset.squashPositioned
  delete trackEl.dataset.squashAnimating
  runtimeMap.delete(trackEl)
}

/**
 * 通用分段与菜单 Squash & Stretch 滑动指示指令：
 * 自动追踪激活项（及可选悬停/键盘焦点项）并在独立滑块层执行双弹簧形变过渡。
 */
export const vSquashTrack: Directive<HTMLElement, SquashTrackBindingValue> = {
  mounted(el: HTMLElement, binding: DirectiveBinding<SquashTrackBindingValue>) {
    setupRuntime(el, normalizeOptions(binding.value))
  },

  updated(el: HTMLElement, binding: DirectiveBinding<SquashTrackBindingValue>) {
    const runtime = runtimeMap.get(el)
    if (!runtime) return
    runtime.opts = normalizeOptions(binding.value)
    el.dataset.squashVariant = runtime.opts.variant
    el.dataset.squashHover = runtime.opts.trackHover ? 'true' : 'false'
    syncThumb(el, true)
  },

  beforeUnmount(el: HTMLElement) {
    cleanupRuntime(el)
  },
}
