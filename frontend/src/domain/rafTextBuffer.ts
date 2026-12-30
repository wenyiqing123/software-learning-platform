export interface RafTextBufferOptions {
  minIntervalMs?: number
  now?: () => number
  scheduleFrame?: (cb: () => void) => number
  cancelFrame?: (id: number) => void
}

export interface RafTextBuffer {
  push: (chunk: string) => void
  flush: () => void
  reset: () => void
}

function defaultNow(): number {
  return typeof performance !== 'undefined' && typeof performance.now === 'function'
    ? performance.now()
    : Date.now()
}

function defaultScheduleFrame(cb: () => void): number {
  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    return window.requestAnimationFrame(cb)
  }
  return Number(setTimeout(cb, 16))
}

function defaultCancelFrame(id: number): void {
  if (typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(id)
    return
  }
  clearTimeout(id)
}

/**
 * 流式 SSE 文本按帧合批缓冲器：
 * - 首字或距上次刷新超过 minIntervalMs 时立即同步提交，保证 0 首字延迟；
 * - 高频连续 chunk 合批到下一动画帧一次刷新，降低 Markdown 重解析与 DOM 重排抖动。
 */
export function createRafTextBuffer(
  onFlush: (chunk: string) => void,
  options: RafTextBufferOptions = {},
): RafTextBuffer {
  const minIntervalMs = options.minIntervalMs ?? 24
  const now = options.now ?? defaultNow
  const scheduleFrame = options.scheduleFrame ?? defaultScheduleFrame
  const cancelFrame = options.cancelFrame ?? defaultCancelFrame

  let pending = ''
  let rafId: number | null = null
  let lastFlushAt = -Infinity

  function clearScheduledFrame() {
    if (rafId !== null) {
      cancelFrame(rafId)
      rafId = null
    }
  }

  function flush() {
    clearScheduledFrame()
    if (!pending) return
    const batch = pending
    pending = ''
    lastFlushAt = now()
    onFlush(batch)
  }

  function push(chunk: string) {
    if (!chunk) return
    pending += chunk
    if (rafId !== null) return
    if (now() - lastFlushAt >= minIntervalMs) {
      flush()
      return
    }
    rafId = scheduleFrame(() => {
      rafId = null
      flush()
    })
  }

  function reset() {
    clearScheduledFrame()
    pending = ''
    lastFlushAt = -Infinity
  }

  return { push, flush, reset }
}
