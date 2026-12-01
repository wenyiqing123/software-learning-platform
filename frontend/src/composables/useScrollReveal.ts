import { onBeforeUnmount, onMounted, readonly, ref, type Ref } from 'vue'

export interface ScrollRevealOptions {
  /** 入场延迟（毫秒），阶梯场景请使用 clampStaggerDelay 限制总延迟 ≤ 280ms */
  delay?: number
  /** 入场动画时长（毫秒），建议 320~460ms，默认 380ms */
  duration?: number
  /** 由下向上的克制位移距离（像素），默认 14px */
  distance?: number
  /** 是否仅在首次进入视口时播放一次，默认 true */
  once?: boolean
  /** 交叉触发阈值，默认 0.01 */
  threshold?: number
  /** 视口边距，提前 24px 触发底部元素确保 100% 显现 */
  rootMargin?: string
  /** 手动禁用渐显动效（如高频刷新区域），直接立即可见 */
  disabled?: boolean
}

/** 限制阶梯交错（Stagger）总延迟上限，避免长列表末尾迟迟不显现 */
export function clampStaggerDelay(index: number, stepMs = 45, maxDelayMs = 280): number {
  if (!Number.isFinite(index) || index <= 0) return 0
  return Math.min(Math.round(index * stepMs), maxDelayMs)
}

/** 检测用户操作系统是否开启“减少动态效果” */
export function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

/**
 * 向上查找最近的可滚动祖先容器。
 * 若主滚动发生在 document / window（overflow 未限制在内部容器），返回 null 让 IntersectionObserver 监听默认视口。
 */
export function findScrollableParent(el: HTMLElement | null): HTMLElement | null {
  if (typeof window === 'undefined' || !el) return null
  let current: HTMLElement | null = el.parentElement
  while (current && current !== document.body && current !== document.documentElement) {
    try {
      const style = window.getComputedStyle(current)
      const overflowY = style.overflowY
      const isScrollableOverflow = overflowY === 'auto' || overflowY === 'scroll' || overflowY === 'overlay'
      if (isScrollableOverflow && current.scrollHeight > current.clientHeight + 2) {
        return current
      }
    } catch {
      return null
    }
    current = current.parentElement
  }
  return null
}

/** 判断元素当前是否已经与根容器视口相交 */
export function isElementInViewport(el: HTMLElement, root: HTMLElement | null, marginPx = 24): boolean {
  if (typeof el.getBoundingClientRect !== 'function') return true
  const rect = el.getBoundingClientRect()
  if (rect.width === 0 && rect.height === 0) return false
  if (root) {
    const rootRect = root.getBoundingClientRect()
    return rect.top < rootRect.bottom + marginPx && rect.bottom > rootRect.top - marginPx
  }
  const viewportHeight = window.innerHeight || document.documentElement?.clientHeight || 900
  return rect.top < viewportHeight + marginPx && rect.bottom > -marginPx
}

/** Schedule next paint safely across browser and JSDOM environments */
export function scheduleNextPaint(cb: () => void): () => void {
  if (typeof window === 'undefined' || typeof window.requestAnimationFrame !== 'function') {
    cb()
    return () => {}
  }
  let cancelled = false
  let raf2: number | null = null
  const raf1 = window.requestAnimationFrame(() => {
    if (cancelled) return
    raf2 = window.requestAnimationFrame(() => {
      if (!cancelled) cb()
    })
  })
  return () => {
    cancelled = true
    window.cancelAnimationFrame?.(raf1)
    if (raf2 !== null) window.cancelAnimationFrame?.(raf2)
  }
}

/**
 * 轻量滚动渐显 Composable：
 * - 仅操作 transform + opacity，动画完成后自动释放 will-change。
 * - 自动绑定最近的内部滚动容器或文档视口。
 * - 支持 prefers-reduced-motion 与无 IntersectionObserver 环境无缝降级。
 */
export function useScrollReveal(
  targetRef: Ref<HTMLElement | null>,
  options: ScrollRevealOptions = {},
) {
  const duration = options.duration ?? 380
  const delay = Math.min(Math.max(0, options.delay ?? 0), 280)
  const once = options.once !== false
  const rootMargin = options.rootMargin ?? '0px 0px 24px 0px'
  const threshold = options.threshold ?? 0.01

  const immediate = Boolean(
    options.disabled
    || prefersReducedMotion()
    || typeof IntersectionObserver === 'undefined',
  )

  const isVisible = ref(immediate)
  const isSettled = ref(immediate)

  let observer: IntersectionObserver | null = null
  let settleTimer: ReturnType<typeof setTimeout> | null = null
  let cancelPaint: (() => void) | null = null
  let activeTransitionCleanup: (() => void) | null = null

  function clearTimersAndObserver() {
    if (observer) {
      observer.disconnect()
      observer = null
    }
    if (settleTimer !== null) {
      clearTimeout(settleTimer)
      settleTimer = null
    }
    if (cancelPaint) {
      cancelPaint()
      cancelPaint = null
    }
    if (activeTransitionCleanup) {
      activeTransitionCleanup()
      activeTransitionCleanup = null
    }
  }

  function scheduleSettle() {
    if (settleTimer !== null) clearTimeout(settleTimer)
    if (activeTransitionCleanup) {
      activeTransitionCleanup()
      activeTransitionCleanup = null
    }
    const el = targetRef.value
    const onTransitionEnd = (event: Event) => {
      if (event.target === el) finish()
    }
    const finish = () => {
      isSettled.value = true
      if (settleTimer !== null) {
        clearTimeout(settleTimer)
        settleTimer = null
      }
      if (activeTransitionCleanup) {
        activeTransitionCleanup()
        activeTransitionCleanup = null
      }
    }
    if (el) {
      el.addEventListener('transitionend', onTransitionEnd)
      activeTransitionCleanup = () => el.removeEventListener('transitionend', onTransitionEnd)
    }
    settleTimer = setTimeout(finish, duration + delay + 140)
  }

  function revealNow(animate = true) {
    if (isVisible.value) return
    if (!animate) {
      isVisible.value = true
      isSettled.value = true
      return
    }
    cancelPaint = scheduleNextPaint(() => {
      cancelPaint = null
      isVisible.value = true
      scheduleSettle()
    })
  }

  onMounted(() => {
    if (immediate) return
    const el = targetRef.value
    if (!el) {
      isVisible.value = true
      isSettled.value = true
      return
    }

    const root = findScrollableParent(el)
    if (isElementInViewport(el, root, 24)) {
      revealNow(true)
      return
    }

    observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            isVisible.value = true
            scheduleSettle()
            if (once && observer) {
              observer.disconnect()
              observer = null
            }
          } else if (!once) {
            isVisible.value = false
            isSettled.value = false
          }
        }
      },
      { root, rootMargin, threshold },
    )
    observer.observe(el)
  })

  onBeforeUnmount(() => {
    clearTimersAndObserver()
  })

  return {
    isVisible: readonly(isVisible),
    isSettled: readonly(isSettled),
    revealNow,
  }
}
