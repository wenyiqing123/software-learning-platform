import type { Directive, DirectiveBinding } from 'vue'
import {
  clampStaggerDelay,
  findScrollableParent,
  isElementInViewport,
  prefersReducedMotion,
  scheduleNextPaint,
  type ScrollRevealOptions,
} from '../composables/useScrollReveal'

export type RevealBindingValue = ScrollRevealOptions | number | boolean | undefined

interface RevealRuntime {
  observer: IntersectionObserver | null
  settleTimer: ReturnType<typeof setTimeout> | null
  cancelPaint: (() => void) | null
  onTransitionEnd: ((event: Event) => void) | null
}

const runtimeMap = new WeakMap<HTMLElement, RevealRuntime>()

function normalizeOptions(value: RevealBindingValue): ScrollRevealOptions & { disabled: boolean } {
  if (value === false) {
    return { disabled: true }
  }
  if (typeof value === 'number') {
    return { delay: clampStaggerDelay(value), disabled: false }
  }
  if (value && typeof value === 'object') {
    return { ...value, disabled: Boolean(value.disabled) }
  }
  return { disabled: false }
}

function cleanupReveal(el: HTMLElement) {
  const runtime = runtimeMap.get(el)
  if (!runtime) return
  runtime.observer?.disconnect()
  if (runtime.settleTimer !== null) clearTimeout(runtime.settleTimer)
  runtime.cancelPaint?.()
  if (runtime.onTransitionEnd) el.removeEventListener('transitionend', runtime.onTransitionEnd)
  runtimeMap.delete(el)
}

function applyCssVars(el: HTMLElement, opts: ScrollRevealOptions) {
  const duration = opts.duration ?? 380
  const delay = Math.min(Math.max(0, opts.delay ?? 0), 280)
  const distance = opts.distance ?? 14
  el.style.setProperty('--reveal-duration', `${duration}ms`)
  el.style.setProperty('--reveal-delay', `${delay}ms`)
  el.style.setProperty('--reveal-distance', `${distance}px`)
  return { duration, delay }
}

function markVisible(el: HTMLElement, duration: number, delay: number) {
  el.classList.remove('reveal-pending')
  el.classList.add('reveal-visible')
  const runtime = runtimeMap.get(el)
  if (!runtime) return

  const settle = () => {
    el.classList.remove('reveal-animating')
    el.classList.add('reveal-settled')
    if (runtime.settleTimer !== null) {
      clearTimeout(runtime.settleTimer)
      runtime.settleTimer = null
    }
    if (runtime.onTransitionEnd) {
      el.removeEventListener('transitionend', runtime.onTransitionEnd)
      runtime.onTransitionEnd = null
    }
  }
  runtime.onTransitionEnd = (event: Event) => {
    if (event.target === el) settle()
  }
  el.addEventListener('transitionend', runtime.onTransitionEnd)
  runtime.settleTimer = setTimeout(settle, duration + delay + 140)
}

/**
 * 全局滚动渐显指令 v-reveal：
 * 支持 `v-reveal`、`v-reveal="index"`（自动按 45ms 步长且 ≤280ms 交错）及 `v-reveal="{ delay, duration, distance, once, disabled }"`。
 */
export const vReveal: Directive<HTMLElement, RevealBindingValue> = {
  beforeMount(el: HTMLElement, binding: DirectiveBinding<RevealBindingValue>) {
    const opts = normalizeOptions(binding.value)
    if (opts.disabled || prefersReducedMotion() || typeof IntersectionObserver === 'undefined') {
      el.classList.add('reveal-visible', 'reveal-settled')
      return
    }
    applyCssVars(el, opts)
    el.classList.add('reveal-pending', 'reveal-animating')
  },

  mounted(el: HTMLElement, binding: DirectiveBinding<RevealBindingValue>) {
    const opts = normalizeOptions(binding.value)
    if (opts.disabled || prefersReducedMotion() || typeof IntersectionObserver === 'undefined') {
      el.classList.remove('reveal-pending', 'reveal-animating')
      el.classList.add('reveal-visible', 'reveal-settled')
      return
    }

    const { duration, delay } = applyCssVars(el, opts)
    const once = opts.once !== false
    const runtime: RevealRuntime = {
      observer: null,
      settleTimer: null,
      cancelPaint: null,
      onTransitionEnd: null,
    }
    runtimeMap.set(el, runtime)

    const root = findScrollableParent(el)
    if (isElementInViewport(el, root, 24)) {
      runtime.cancelPaint = scheduleNextPaint(() => {
        runtime.cancelPaint = null
        markVisible(el, duration, delay)
      })
      return
    }

    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            markVisible(el, duration, delay)
            if (once) {
              observer.disconnect()
              runtime.observer = null
            }
          } else if (!once) {
            el.classList.remove('reveal-visible', 'reveal-settled')
            el.classList.add('reveal-pending', 'reveal-animating')
          }
        }
      },
      {
        root,
        rootMargin: opts.rootMargin ?? '0px 0px 24px 0px',
        threshold: opts.threshold ?? 0.01,
      },
    )
    runtime.observer = observer
    observer.observe(el)
  },

  beforeUnmount(el: HTMLElement) {
    cleanupReveal(el)
  },
}
