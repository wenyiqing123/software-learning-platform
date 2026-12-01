import { onScopeDispose, readonly, ref, type Ref } from 'vue'

export type ObservableProgressMode = 'determinate' | 'segmented' | 'stepped' | 'indeterminate'
export type ObservableProgressStatus = 'idle' | 'active' | 'completing' | 'completed' | 'canceled' | 'error'
export type ProgressSegmentTone = 'success' | 'danger' | 'active' | 'pending'

export interface ProgressSegmentInput {
  key: string
  count: number
  tone: ProgressSegmentTone
  label?: string
}

export interface ProgressSegmentDisplay extends ProgressSegmentInput {
  targetPercent: number
  displayPercent: number
}

export interface ProgressStepMilestone {
  key: string
  label: string
  detail?: string
  state: 'pending' | 'active' | 'done' | 'error'
}

export interface ObservableProgressOptions {
  /** 进度显示模式 */
  mode?: ObservableProgressMode
  /** 防快响应频闪阈值（毫秒），默认 150ms */
  delayMs?: number
  /** 到达 100% 后的停留确认时长（毫秒），默认 420ms */
  completeHoldMs?: number
  /** 完成后是否自动淡出收起，默认 true */
  autoHideOnComplete?: boolean
  /** 指数阻尼系数（每秒收敛率），默认 11 */
  dampingLambda?: number
}

export interface ProgressStartOverrides {
  mode?: ObservableProgressMode
  delayMs?: number
  label?: string
  detail?: string
  totalSteps?: number
}

export interface ProgressCompleteOverrides {
  label?: string
  detail?: string
  autoHide?: boolean
  forceShow?: boolean
}

export interface ObservableProgressController {
  mode: Readonly<Ref<ObservableProgressMode>>
  status: Readonly<Ref<ObservableProgressStatus>>
  visible: Readonly<Ref<boolean>>
  targetProgress: Readonly<Ref<number>>
  displayProgress: Readonly<Ref<number>>
  completedSteps: Readonly<Ref<number>>
  totalSteps: Readonly<Ref<number>>
  loadedBytes: Readonly<Ref<number>>
  totalBytes: Readonly<Ref<number | null>>
  segments: Readonly<Ref<ProgressSegmentDisplay[]>>
  milestones: Readonly<Ref<ProgressStepMilestone[]>>
  label: Readonly<Ref<string>>
  detail: Readonly<Ref<string>>
  start: (overrides?: ProgressStartOverrides) => void
  setPercent: (percent: number, nextLabel?: string, nextDetail?: string) => void
  setSteps: (completed: number, total: number, nextLabel?: string, nextDetail?: string) => void
  advanceStep: (nextLabel?: string, nextDetail?: string) => void
  setSegments: (inputs: ProgressSegmentInput[], total: number, nextLabel?: string, nextDetail?: string) => void
  setBytesProgress: (loaded: number, total?: number | null, nextLabel?: string) => void
  setIndeterminate: (nextLabel?: string, nextDetail?: string) => void
  setMilestones: (list: ProgressStepMilestone[], nextLabel?: string, nextDetail?: string) => void
  setMeta: (nextLabel?: string, nextDetail?: string) => void
  complete: (overrides?: ProgressCompleteOverrides) => void
  cancel: (nextLabel?: string, nextDetail?: string) => void
  fail: (nextLabel?: string, nextDetail?: string) => void
  reset: () => void
}

function clamp(value: number, min: number, max: number): number {
  if (!Number.isFinite(value)) return min
  return Math.min(max, Math.max(min, value))
}

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

/**
 * 将字节数格式化为易读文本（仅用于真实字节传输展示）
 */
export function formatBytes(bytes: number): string {
  const safe = Math.max(0, Number.isFinite(bytes) ? bytes : 0)
  if (safe < 1024) return `${Math.round(safe)} B`
  const kb = safe / 1024
  if (kb < 1024) return `${kb.toFixed(1)} KB`
  const mb = kb / 1024
  return `${mb.toFixed(2)} MB`
}

/**
 * 真实可观测平滑进度控制器。
 *
 * 严格约束：
 * 1. 绝不使用任何定时假递增逻辑；displayProgress 仅在真实 targetProgress / 分段更新后通过 rAF 阻尼追赶。
 * 2. 集成 delayMs（默认 150ms）防快响应频闪与到达 100% 后短停留优雅收起。
 * 3. 组件作用域销毁时完整取消 rAF 与定时器，支持 prefers-reduced-motion 降级。
 */
export function useObservableProgress(options: ObservableProgressOptions = {}): ObservableProgressController {
  const defaultMode: ObservableProgressMode = options.mode ?? 'determinate'
  const defaultDelayMs = Math.max(0, options.delayMs ?? 150)
  const completeHoldMs = Math.max(0, options.completeHoldMs ?? 420)
  const defaultAutoHide = options.autoHideOnComplete ?? true
  const dampingLambda = clamp(options.dampingLambda ?? 11, 2, 30)

  const mode = ref<ObservableProgressMode>(defaultMode)
  const status = ref<ObservableProgressStatus>('idle')
  const visible = ref(false)
  const targetProgress = ref(0)
  const displayProgress = ref(0)
  const completedSteps = ref(0)
  const totalSteps = ref(0)
  const loadedBytes = ref(0)
  const totalBytes = ref<number | null>(null)
  const segments = ref<ProgressSegmentDisplay[]>([])
  const milestones = ref<ProgressStepMilestone[]>([])
  const label = ref('')
  const detail = ref('')

  let rafId: number | null = null
  let lastRafTime: number | null = null
  let delayTimer: ReturnType<typeof setTimeout> | null = null
  let holdTimer: ReturnType<typeof setTimeout> | null = null
  let pendingAutoHide = defaultAutoHide
  let activeRunToken = 0

  function clearDelayTimer() {
    if (delayTimer !== null) {
      clearTimeout(delayTimer)
      delayTimer = null
    }
  }

  function clearHoldTimer() {
    if (holdTimer !== null) {
      clearTimeout(holdTimer)
      holdTimer = null
    }
  }

  function stopRaf() {
    if (rafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
      window.cancelAnimationFrame(rafId)
    }
    rafId = null
    lastRafTime = null
  }

  function isConverged(): boolean {
    if (Math.abs(targetProgress.value - displayProgress.value) >= 0.25) {
      return false
    }
    return segments.value.every((seg) => Math.abs(seg.targetPercent - seg.displayPercent) < 0.25)
  }

  function snapToTargets() {
    displayProgress.value = clamp(targetProgress.value, 0, 100)
    if (segments.value.length) {
      segments.value = segments.value.map((seg) => ({
        ...seg,
        displayPercent: clamp(seg.targetPercent, 0, 100),
      }))
    }
    stopRaf()
  }

  function scheduleHoldIfCompleting() {
    if (status.value !== 'completing') return
    clearHoldTimer()
    const token = activeRunToken
    const finishComplete = () => {
      holdTimer = null
      if (token !== activeRunToken || status.value !== 'completing') return
      status.value = 'completed'
      if (pendingAutoHide) {
        visible.value = false
      }
    }
    if (completeHoldMs <= 0) {
      finishComplete()
      return
    }
    holdTimer = setTimeout(finishComplete, completeHoldMs)
  }

  function ensureSmoothing() {
    if (mode.value === 'indeterminate') {
      stopRaf()
      if (status.value === 'completing') {
        scheduleHoldIfCompleting()
      }
      return
    }

    if (
      prefersReducedMotion()
      || typeof window === 'undefined'
      || typeof window.requestAnimationFrame !== 'function'
    ) {
      snapToTargets()
      if (status.value === 'completing') {
        scheduleHoldIfCompleting()
      }
      return
    }

    if (isConverged()) {
      snapToTargets()
      if (status.value === 'completing') {
        scheduleHoldIfCompleting()
      }
      return
    }

    if (rafId !== null) return

    const stepFrame = (now: number) => {
      rafId = null
      const dtSeconds = lastRafTime === null
        ? 1 / 60
        : clamp((now - lastRafTime) / 1000, 0.001, 0.05)
      lastRafTime = now

      const alpha = 1 - Math.exp(-dampingLambda * dtSeconds)
      const mainDiff = targetProgress.value - displayProgress.value
      if (Math.abs(mainDiff) < 0.25) {
        displayProgress.value = targetProgress.value
      } else {
        displayProgress.value = clamp(displayProgress.value + mainDiff * alpha, 0, 100)
      }

      if (segments.value.length) {
        segments.value = segments.value.map((seg) => {
          const diff = seg.targetPercent - seg.displayPercent
          const nextDisplay = Math.abs(diff) < 0.25
            ? seg.targetPercent
            : clamp(seg.displayPercent + diff * alpha, 0, 100)
          return {
            ...seg,
            displayPercent: nextDisplay,
          }
        })
      }

      if (isConverged()) {
        snapToTargets()
        if (status.value === 'completing') {
          scheduleHoldIfCompleting()
        }
        return
      }

      rafId = window.requestAnimationFrame(stepFrame)
    }

    rafId = window.requestAnimationFrame(stepFrame)
  }

  function ensureStartedIfIdle() {
    if (status.value === 'idle' || status.value === 'completed' || status.value === 'canceled' || status.value === 'error') {
      start()
    }
  }

  function start(overrides: ProgressStartOverrides = {}) {
    activeRunToken++
    clearDelayTimer()
    clearHoldTimer()
    stopRaf()

    mode.value = overrides.mode ?? defaultMode
    status.value = 'active'
    targetProgress.value = 0
    displayProgress.value = 0
    completedSteps.value = 0
    totalSteps.value = Math.max(0, overrides.totalSteps ?? 0)
    loadedBytes.value = 0
    totalBytes.value = null
    segments.value = []
    milestones.value = []
    label.value = overrides.label ?? ''
    detail.value = overrides.detail ?? ''
    pendingAutoHide = defaultAutoHide

    const delayMs = Math.max(0, overrides.delayMs ?? defaultDelayMs)
    if (delayMs <= 0) {
      visible.value = true
      return
    }

    visible.value = false
    const token = activeRunToken
    delayTimer = setTimeout(() => {
      delayTimer = null
      if (token !== activeRunToken) return
      if (status.value === 'active' || status.value === 'completing') {
        visible.value = true
      }
    }, delayMs)
  }

  function setPercent(percent: number, nextLabel?: string, nextDetail?: string) {
    ensureStartedIfIdle()
    clearHoldTimer()
    status.value = 'active'
    if (mode.value === 'indeterminate') {
      mode.value = 'determinate'
    }
    targetProgress.value = clamp(percent, 0, 100)
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
    ensureSmoothing()
  }

  function setSteps(completed: number, total: number, nextLabel?: string, nextDetail?: string) {
    ensureStartedIfIdle()
    clearHoldTimer()
    status.value = 'active'
    mode.value = 'stepped'
    const safeTotal = Math.max(0, Math.round(total))
    const safeCompleted = safeTotal > 0 ? clamp(Math.round(completed), 0, safeTotal) : 0
    totalSteps.value = safeTotal
    completedSteps.value = safeCompleted
    targetProgress.value = safeTotal > 0 ? clamp((safeCompleted / safeTotal) * 100, 0, 100) : 0
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) {
      detail.value = nextDetail
    } else if (safeTotal > 0) {
      detail.value = `${safeCompleted} / ${safeTotal} 步`
    }
    ensureSmoothing()
  }

  function advanceStep(nextLabel?: string, nextDetail?: string) {
    const total = Math.max(1, totalSteps.value)
    setSteps(Math.min(total, completedSteps.value + 1), total, nextLabel, nextDetail)
  }

  function setSegments(inputs: ProgressSegmentInput[], total: number, nextLabel?: string, nextDetail?: string) {
    ensureStartedIfIdle()
    clearHoldTimer()
    status.value = 'active'
    mode.value = 'segmented'

    const safeTotal = Math.max(0, total)
    const previousMap = new Map(segments.value.map((seg) => [seg.key, seg.displayPercent]))

    const mapped: ProgressSegmentDisplay[] = inputs.map((item) => {
      const safeCount = Math.max(0, item.count)
      const targetPercent = safeTotal > 0 ? clamp((safeCount / safeTotal) * 100, 0, 100) : 0
      return {
        ...item,
        count: safeCount,
        targetPercent,
        displayPercent: previousMap.get(item.key) ?? 0,
      }
    })

    segments.value = mapped
    const completedPercent = mapped
      .filter((seg) => seg.tone === 'success' || seg.tone === 'danger')
      .reduce((sum, seg) => sum + seg.targetPercent, 0)
    targetProgress.value = clamp(completedPercent, 0, 100)

    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
    ensureSmoothing()
  }

  function setBytesProgress(loaded: number, total?: number | null, nextLabel?: string) {
    ensureStartedIfIdle()
    clearHoldTimer()
    status.value = 'active'

    const safeLoaded = Math.max(0, Number.isFinite(loaded) ? loaded : 0)
    loadedBytes.value = safeLoaded
    if (nextLabel !== undefined) label.value = nextLabel

    if (typeof total === 'number' && Number.isFinite(total) && total > 0) {
      totalBytes.value = total
      mode.value = 'determinate'
      targetProgress.value = clamp((safeLoaded / total) * 100, 0, 100)
      detail.value = `${formatBytes(safeLoaded)} / ${formatBytes(total)}`
      ensureSmoothing()
    } else {
      totalBytes.value = null
      mode.value = 'indeterminate'
      targetProgress.value = 0
      displayProgress.value = 0
      detail.value = `已接收 ${formatBytes(safeLoaded)}`
      stopRaf()
    }
  }

  function setIndeterminate(nextLabel?: string, nextDetail?: string) {
    ensureStartedIfIdle()
    clearHoldTimer()
    status.value = 'active'
    mode.value = 'indeterminate'
    targetProgress.value = 0
    displayProgress.value = 0
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
    stopRaf()
  }

  function setMilestones(list: ProgressStepMilestone[], nextLabel?: string, nextDetail?: string) {
    ensureStartedIfIdle()
    clearHoldTimer()
    mode.value = 'stepped'
    milestones.value = list.map((item) => ({ ...item }))
    const doneCount = list.filter((item) => item.state === 'done').length
    totalSteps.value = list.length
    completedSteps.value = doneCount
    targetProgress.value = list.length > 0 ? clamp((doneCount / list.length) * 100, 0, 100) : 0
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
    ensureSmoothing()
  }

  function setMeta(nextLabel?: string, nextDetail?: string) {
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
  }

  function complete(overrides: ProgressCompleteOverrides = {}) {
    clearDelayTimer()
    clearHoldTimer()

    if (overrides.label !== undefined) label.value = overrides.label
    if (overrides.detail !== undefined) detail.value = overrides.detail

    pendingAutoHide = overrides.autoHide ?? defaultAutoHide
    const forceShow = Boolean(overrides.forceShow)

    if (!visible.value && !forceShow) {
      stopRaf()
      if (mode.value === 'stepped' && totalSteps.value > 0) {
        completedSteps.value = totalSteps.value
      }
      if (mode.value !== 'indeterminate' && mode.value !== 'segmented') {
        targetProgress.value = 100
        displayProgress.value = 100
      } else if (mode.value === 'segmented' && segments.value.length) {
        snapToTargets()
      }
      status.value = 'completed'
      visible.value = false
      return
    }

    if (forceShow) {
      visible.value = true
    }

    status.value = 'completing'
    if (mode.value === 'stepped' && totalSteps.value > 0) {
      completedSteps.value = totalSteps.value
    }
    if (mode.value === 'determinate' || mode.value === 'stepped') {
      targetProgress.value = 100
    } else if (mode.value === 'segmented' && !segments.value.length) {
      targetProgress.value = 100
    }

    ensureSmoothing()
  }

  function cancel(nextLabel?: string, nextDetail?: string) {
    activeRunToken++
    clearDelayTimer()
    clearHoldTimer()
    stopRaf()
    status.value = 'canceled'
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
  }

  function fail(nextLabel?: string, nextDetail?: string) {
    activeRunToken++
    clearDelayTimer()
    clearHoldTimer()
    stopRaf()
    status.value = 'error'
    visible.value = true
    if (nextLabel !== undefined) label.value = nextLabel
    if (nextDetail !== undefined) detail.value = nextDetail
  }

  function reset() {
    activeRunToken++
    clearDelayTimer()
    clearHoldTimer()
    stopRaf()
    mode.value = defaultMode
    status.value = 'idle'
    visible.value = false
    targetProgress.value = 0
    displayProgress.value = 0
    completedSteps.value = 0
    totalSteps.value = 0
    loadedBytes.value = 0
    totalBytes.value = null
    segments.value = []
    milestones.value = []
    label.value = ''
    detail.value = ''
    pendingAutoHide = defaultAutoHide
  }

  onScopeDispose(() => {
    clearDelayTimer()
    clearHoldTimer()
    stopRaf()
  })

  return {
    mode: readonly(mode),
    status: readonly(status),
    visible: readonly(visible),
    targetProgress: readonly(targetProgress),
    displayProgress: readonly(displayProgress),
    completedSteps: readonly(completedSteps),
    totalSteps: readonly(totalSteps),
    loadedBytes: readonly(loadedBytes),
    totalBytes: readonly(totalBytes),
    segments: readonly(segments) as Readonly<Ref<ProgressSegmentDisplay[]>>,
    milestones: readonly(milestones) as Readonly<Ref<ProgressStepMilestone[]>>,
    label: readonly(label),
    detail: readonly(detail),
    start,
    setPercent,
    setSteps,
    advanceStep,
    setSegments,
    setBytesProgress,
    setIndeterminate,
    setMilestones,
    setMeta,
    complete,
    cancel,
    fail,
    reset,
  }
}
