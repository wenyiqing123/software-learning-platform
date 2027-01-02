import { nextTick, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'

export interface HorizontalHoverScrollOptions {
  /** 内部参与边缘检测与露全计算的选项选择器 */
  itemSelector: string
  /** 鼠标靠近容器左右边缘时触发滚动的敏感区宽度上限（px），默认 76 */
  maxEdgeZonePx?: number
  /** 距边缘阈值（px），超过该阈值即视为临边/被遮挡，默认 26 */
  edgeBufferPx?: number
}

/**
 * 水平单行胶囊/目录轨道的边缘悬停自动平滑滚动：
 * - 鼠标移近左右边缘或悬停在临边/半截断选项上时，平滑滚动使目标项完整露出并预露下一项大部；
 * - 同步维护左右溢出指示状态（canScrollLeft / canScrollRight）；
 * - 支持竖向鼠标滚轮横向滚动，自动遵守 prefers-reduced-motion 与容器尺寸变化。
 */
export function useHorizontalHoverScroll(
  containerRef: Ref<HTMLElement | null>,
  options: HorizontalHoverScrollOptions,
) {
  const canScrollLeft = ref(false)
  const canScrollRight = ref(false)

  const maxEdgeZonePx = options.maxEdgeZonePx ?? 76
  const edgeBufferPx = options.edgeBufferPx ?? 26

  let scrollRafId: number | null = null
  let scrollDir: 'left' | 'right' | null = null
  let scrollTarget = 0
  let lastPointerX: number | null = null
  let resizeObserver: ResizeObserver | null = null

  function syncScrollState() {
    const el = containerRef.value
    if (!el) {
      canScrollLeft.value = false
      canScrollRight.value = false
      return
    }
    const items = el.querySelectorAll<HTMLElement>(options.itemSelector)
    const first = items[0]
    const last = items[items.length - 1]
    const rect = el.getBoundingClientRect()
    if (first && last && rect.width > 0) {
      canScrollLeft.value = first.getBoundingClientRect().left < rect.left - 1
      canScrollRight.value = last.getBoundingClientRect().right > rect.right + 1
      return
    }
    const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth)
    canScrollLeft.value = el.scrollLeft > 2
    canScrollRight.value = maxScroll > 2 && el.scrollLeft < maxScroll - 2
  }

  function stopAutoScroll() {
    if (scrollRafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
      window.cancelAnimationFrame(scrollRafId)
    }
    scrollRafId = null
    scrollDir = null
  }

  function startSmoothScroll(el: HTMLElement, targetScrollLeft: number, direction: 'left' | 'right') {
    const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth)
    const clampedTarget = Math.min(maxScroll, Math.max(0, Math.round(targetScrollLeft)))
    if (Math.abs(clampedTarget - el.scrollLeft) <= 2) return

    if (scrollRafId !== null && scrollDir === direction) {
      if (direction === 'right' && clampedTarget <= scrollTarget + 4) return
      if (direction === 'left' && clampedTarget >= scrollTarget - 4) return
    }

    stopAutoScroll()

    const reducedMotion = typeof window !== 'undefined'
      && typeof window.matchMedia === 'function'
      && window.matchMedia('(prefers-reduced-motion: reduce)').matches

    if (reducedMotion || typeof window === 'undefined' || typeof window.requestAnimationFrame !== 'function') {
      el.scrollLeft = clampedTarget
      syncScrollState()
      return
    }

    const startScroll = el.scrollLeft
    const distance = clampedTarget - startScroll
    const durationMs = Math.min(300, Math.max(170, Math.round(Math.abs(distance) * 1.4)))
    const startTime = typeof performance !== 'undefined' ? performance.now() : Date.now()
    scrollDir = direction
    scrollTarget = clampedTarget

    const step = (now: number) => {
      const curEl = containerRef.value
      if (!curEl || curEl !== el || !el.isConnected) {
        stopAutoScroll()
        return
      }
      const elapsed = Math.max(0, now - startTime)
      const t = Math.min(1, elapsed / durationMs)
      const eased = 1 - Math.pow(1 - t, 3)
      el.scrollLeft = startScroll + distance * eased
      syncScrollState()
      if (t < 1) {
        scrollRafId = window.requestAnimationFrame(step)
      } else {
        el.scrollLeft = clampedTarget
        stopAutoScroll()
        syncScrollState()
      }
    }

    scrollRafId = window.requestAnimationFrame(step)
  }

  function onMouseMove(event: MouseEvent) {
    const el = containerRef.value
    if (!el) return
    if ('pointerType' in event && (event as PointerEvent).pointerType === 'touch') return

    const clientW = el.clientWidth
    const maxScroll = Math.max(0, el.scrollWidth - clientW)
    if (clientW <= 0 || maxScroll <= 2) {
      lastPointerX = event.clientX
      return
    }

    const rect = el.getBoundingClientRect()
    const curScroll = el.scrollLeft
    const pointerRelX = event.clientX - rect.left
    const prevX = lastPointerX
    lastPointerX = event.clientX
    const dx = prevX !== null ? event.clientX - prevX : 0
    const edgeZone = Math.min(maxEdgeZonePx, Math.max(36, Math.round(clientW * 0.2)))

    const items = Array.from(el.querySelectorAll<HTMLElement>(options.itemSelector))
    if (!items.length) return

    const boxes = items.map((item) => {
      const rawW = item.offsetWidth > 0 ? item.offsetWidth : item.getBoundingClientRect().width
      const rawL = item.offsetWidth > 0 ? item.offsetLeft : (item.getBoundingClientRect().left - rect.left + curScroll)
      return { left: rawL, right: rawL + rawW, width: rawW }
    })

    const hoveredBtn = event.target instanceof Element ? event.target.closest<HTMLElement>(options.itemSelector) : null
    const hoveredIdx = hoveredBtn ? items.indexOf(hoveredBtn) : -1

    // 1. 鼠标移向右侧边缘或悬停到右侧临边/被遮挡按钮：右滚使目标按钮完整露出，并预露下一项大部
    if (curScroll < maxScroll - 2) {
      const hoveredNearRight = hoveredIdx >= 0 && boxes[hoveredIdx]!.right > curScroll + clientW - edgeBufferPx
      const inRightZone = pointerRelX >= clientW - edgeZone && dx >= -2
      if (hoveredNearRight || inRightZone) {
        let focusIdx = hoveredNearRight
          ? hoveredIdx
          : boxes.findIndex(b => b.right > curScroll + clientW - edgeBufferPx)
        if (focusIdx < 0) focusIdx = boxes.length - 1

        let desiredScroll = maxScroll
        if (focusIdx + 1 < boxes.length) {
          const nextBox = boxes[focusIdx + 1]!
          const revealNextPx = Math.min(nextBox.width, Math.max(Math.round(nextBox.width * 0.78), 54))
          const desiredRight = Math.max(boxes[focusIdx]!.right + 18, nextBox.left + revealNextPx)
          const candidate = Math.min(maxScroll, Math.ceil(desiredRight - clientW))
          desiredScroll = (focusIdx + 1 === boxes.length - 1 && maxScroll - candidate <= 28)
            ? maxScroll
            : candidate
        }

        if (desiredScroll > curScroll + 2) {
          startSmoothScroll(el, desiredScroll, 'right')
          return
        }
      }
    }

    // 2. 对称支持鼠标移向左侧边缘时回滚：露出目标按钮并预露上一项大部
    if (curScroll > 2) {
      const hoveredNearLeft = hoveredIdx >= 0 && boxes[hoveredIdx]!.left < curScroll + edgeBufferPx
      const inLeftZone = pointerRelX <= edgeZone && dx <= 2
      if (hoveredNearLeft || inLeftZone) {
        let focusIdx = hoveredNearLeft ? hoveredIdx : -1
        if (focusIdx < 0) {
          for (let i = boxes.length - 1; i >= 0; i--) {
            if (boxes[i]!.left < curScroll + edgeBufferPx) {
              focusIdx = i
              break
            }
          }
        }
        if (focusIdx < 0) focusIdx = 0

        let desiredScroll = 0
        if (focusIdx - 1 >= 0) {
          const prevBox = boxes[focusIdx - 1]!
          const revealPrevPx = Math.min(prevBox.width, Math.max(Math.round(prevBox.width * 0.78), 54))
          const desiredLeft = Math.min(boxes[focusIdx]!.left - 18, prevBox.right - revealPrevPx)
          desiredScroll = (focusIdx - 1 === 0 && desiredLeft <= 48)
            ? 0
            : Math.max(0, Math.floor(desiredLeft))
        }

        if (desiredScroll < curScroll - 2) {
          startSmoothScroll(el, desiredScroll, 'left')
        }
      }
    }
  }

  function onMouseLeave() {
    lastPointerX = null
  }

  function onWheel(event: WheelEvent) {
    const el = containerRef.value
    if (!el || el.scrollWidth <= el.clientWidth + 2) return
    if (Math.abs(event.deltaY) <= Math.abs(event.deltaX)) return
    const maxScroll = el.scrollWidth - el.clientWidth
    const next = Math.min(maxScroll, Math.max(0, el.scrollLeft + event.deltaY))
    if (Math.abs(next - el.scrollLeft) > 0.5) {
      event.preventDefault()
      stopAutoScroll()
      el.scrollLeft = next
      syncScrollState()
    }
  }

  function resetScroll() {
    lastPointerX = null
    stopAutoScroll()
    if (containerRef.value) containerRef.value.scrollLeft = 0
    syncScrollState()
  }

  watch(
    containerRef,
    (el) => {
      resizeObserver?.disconnect()
      resizeObserver = null
      if (el && typeof ResizeObserver === 'function') {
        resizeObserver = new ResizeObserver(() => {
          syncScrollState()
        })
        resizeObserver.observe(el)
      }
      void nextTick(syncScrollState)
    },
    { flush: 'post' },
  )

  onMounted(() => {
    void nextTick(syncScrollState)
  })

  onBeforeUnmount(() => {
    stopAutoScroll()
    resizeObserver?.disconnect()
    resizeObserver = null
  })

  return {
    canScrollLeft,
    canScrollRight,
    syncScrollState,
    stopAutoScroll,
    onMouseMove,
    onMouseLeave,
    onWheel,
    resetScroll,
  }
}
