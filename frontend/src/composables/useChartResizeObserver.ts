import { onBeforeUnmount, onMounted, type Ref } from 'vue'

export interface ResizableChartLike {
  resize: () => void
}

/**
 * 同时监听宿主容器尺寸变化（含侧栏 240px <-> 72px 折叠）与窗口缩放，自动触发图表重排。
 */
export function useChartResizeObserver(
  targets: Array<() => { host: Ref<HTMLElement | null>; chart: () => ResizableChartLike | null }>,
) {
  let observer: ResizeObserver | null = null
  const observed = new Set<HTMLElement>()

  function resizeAll() {
    for (const entry of targets) {
      try {
        entry().chart()?.resize()
      } catch {
        // 忽略隐藏容器 resize 异常
      }
    }
  }

  function syncObserved() {
    if (typeof ResizeObserver !== 'function') return
    if (!observer) {
      observer = new ResizeObserver((entries) => {
        for (const item of entries) {
          for (const getTarget of targets) {
            const target = getTarget()
            if (target.host.value === item.target) {
              try {
                target.chart()?.resize()
              } catch {
                // 忽略隐藏容器 resize 异常
              }
            }
          }
        }
      })
    }
    const current = new Set<HTMLElement>()
    for (const getTarget of targets) {
      const el = getTarget().host.value
      if (el) {
        current.add(el)
        if (!observed.has(el)) {
          observer.observe(el)
          observed.add(el)
        }
      }
    }
    for (const el of [...observed]) {
      if (!current.has(el)) {
        observer.unobserve(el)
        observed.delete(el)
      }
    }
  }

  onMounted(() => {
    syncObserved()
    window.addEventListener('resize', resizeAll)
  })

  onBeforeUnmount(() => {
    window.removeEventListener('resize', resizeAll)
    observer?.disconnect()
    observer = null
    observed.clear()
  })

  return { resizeAll, syncObserved }
}
