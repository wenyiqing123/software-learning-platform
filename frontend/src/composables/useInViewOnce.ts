import { onScopeDispose, readonly, ref, watch, type Ref } from 'vue'
import { findScrollableParent, isElementInViewport, scheduleNextPaint } from './useScrollReveal'

export interface UseInViewOnceOptions {
  /** 触发门槛（默认 0.2，即至少 20% 区域进入视口） */
  threshold?: number
  /** 交叉视口边距，默认 '0px' */
  rootMargin?: string
  /** 是否禁用监听（直接就绪） */
  disabled?: boolean
}

/**
 * 视口进屏一次性触发 Hook。
 *
 * - 优先向上定位项目实际可滚动父容器作为 IntersectionObserver root（而非硬编码 window）。
 * - 目标元素交叉比例达到 threshold（默认 0.2）后触发一次并立即 unobserve + disconnect。
 * - 不支持 IntersectionObserver 的环境（如 JSDOM 默认测试）自动降级为立即就绪，兼容既有静态断言。
 */
export function useInViewOnce(
  targetRef: Ref<HTMLElement | null>,
  options: UseInViewOnceOptions = {},
): { inView: Readonly<Ref<boolean>> } {
  const threshold = Math.min(1, Math.max(0, options.threshold ?? 0.2))
  const rootMargin = options.rootMargin ?? '0px'
  const immediate = Boolean(
    options.disabled
    || typeof window === 'undefined'
    || typeof IntersectionObserver === 'undefined',
  )

  const inView = ref(immediate)
  let observer: IntersectionObserver | null = null
  let cancelPaint: (() => void) | null = null

  function cleanupObserver() {
    if (observer) {
      observer.disconnect()
      observer = null
    }
    if (cancelPaint) {
      cancelPaint()
      cancelPaint = null
    }
  }

  watch(
    targetRef,
    (el) => {
      cleanupObserver()
      if (inView.value || !el) return

      if (typeof IntersectionObserver === 'undefined') {
        inView.value = true
        return
      }

      const root = findScrollableParent(el)
      if (isElementInViewport(el, root, 0)) {
        // 留出首帧绘制窗口，确保首屏元素能从 scale(0) 状态稳定触发 CSS transition 生长动画
        cancelPaint = scheduleNextPaint(() => {
          cancelPaint = null
          inView.value = true
        })
        return
      }

      observer = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) {
            if (entry.isIntersecting || entry.intersectionRatio >= threshold) {
              inView.value = true
              observer?.unobserve(el)
              cleanupObserver()
              break
            }
          }
        },
        {
          root,
          rootMargin,
          threshold,
        },
      )
      observer.observe(el)
    },
    { flush: 'post', immediate: true },
  )

  onScopeDispose(() => {
    cleanupObserver()
  })

  return {
    inView: readonly(inView),
  }
}
