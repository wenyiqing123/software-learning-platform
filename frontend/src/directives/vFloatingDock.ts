import type { Directive, DirectiveBinding } from 'vue'
import {
  computeDockTargetMetrics,
  createIdleDockItemState,
  getFloatingDockPreset,
  isDockItemSettled,
  stepDockSpring,
  type DockItemBaseMetric,
  type DockItemSpringState,
  type FloatingDockAxis,
  type FloatingDockMotionConfig,
  type FloatingDockVariant,
} from '../domain/floatingDockMotion'
import { prefersReducedMotion } from '../domain/springModalMotion'
import { measureRelativeRect } from '../domain/squashStretchMotion'

export type DockSelectionMode = 'auto' | 'reactive' | 'exclusive'

export interface FloatingDockOptions {
  /** 可参与 Dock 缩放的子项选择器 */
  itemSelector?: string
  /** 需要反向缩放保持恒定视觉字号的内部标签选择器，传 false 则整体等比缩放（适用于纯图标 Dock） */
  labelSelector?: string | false
  /** 物理动效预设：'pill'（横向胶囊）、'icon'（图标栏）或 'menu'（纵向左侧菜单） */
  variant?: FloatingDockVariant
  /** 排列方向：'x' 横向、'y' 纵向、'auto' 按实时排版自动判定（适配响应式折叠/底栏切换） */
  axis?: FloatingDockAxis | 'auto'
  /** 最大缩放倍率 */
  maxScale?: number
  /** 最大上移像素 */
  maxLiftPx?: number
  /** 指针邻近影响半径（px） */
  radiusPx?: number
  /** 满倍率时主轴两侧额外推开像素（px） */
  maxMarginBonusPx?: number
  /** 主轴单项最大总膨胀预算（px） */
  maxTotalExpandPx?: number
  /** 正交轴单项最大总膨胀预算（px，用于全宽左侧菜单限幅防裁切） */
  maxCrossExpandPx?: number
  /** 选中锁定策略 */
  selectionMode?: DockSelectionMode
  /** 是否在横向栏启用单行防换行滚动容器特性，默认仅在 pill + x 下开启 */
  singleRowScroll?: boolean
  /** 选中样式色调标记，默认 'light-blue' */
  selectedTone?: 'light-blue'
  /** 是否允许通过子项动态外边距撑开容器（默认 true；紧邻兄弟控件的 inline-flex 工具栏建议设为 false，改用纯合成层 translate3d 避让以消除外框位移） */
  expandContainer?: boolean
  /** 是否启用多行换行网格二维指针邻近感应（默认 false；开启后仅激活指针所在行，跨行子项零误触） */
  multiRow?: boolean
  /** 零回流模式下的邻项避让范围：'row'（默认，整行累积平移）或 'adjacent'（仅同行左右直接相邻项局部弹性避让，其余按钮间距与位置严格不变） */
  neighborMode?: 'row' | 'adjacent'
  /** 子项缩放变换原点覆盖（多行卡片居中外扩可传 'center center'） */
  itemOrigin?: 'center bottom' | 'center center'
  /** 是否禁用 */
  disabled?: boolean
}

export type FloatingDockBindingValue = FloatingDockOptions | FloatingDockVariant | boolean | undefined

const DEFAULT_ITEM_SELECTOR = 'button, a, [role="tab"], [role="button"], [role="menuitem"], [role="radio"], .el-button'
const DEFAULT_LABEL_SELECTOR = '.dock-label'
const TOUCH_SUPPRESS_MS = 650

interface NormalizedDockOptions {
  itemSelector: string
  labelSelector: string | false
  variant: FloatingDockVariant
  axisMode: FloatingDockAxis | 'auto'
  motion: FloatingDockMotionConfig
  selectionMode: DockSelectionMode
  singleRowScroll: boolean
  selectedTone: 'light-blue'
  expandContainer: boolean
  multiRow: boolean
  neighborMode: 'row' | 'adjacent'
  itemOrigin?: 'center bottom' | 'center center'
  disabled: boolean
}

interface DockItemPose {
  scale: number
  liftPx: number
  origin: 'center bottom' | 'center center'
}

interface DockFrameEntry {
  el: HTMLElement
  metric: DockItemBaseMetric
  effectiveMaxScale: number
  renderScale: number
  renderLift: number
  marginLeft: number
  marginRight: number
  shiftX: number
}

interface FloatingDockRuntime {
  opts: NormalizedDockOptions
  resolvedAxis: FloatingDockAxis
  items: HTMLElement[]
  baseMetrics: Map<HTMLElement, DockItemBaseMetric>
  states: Map<HTMLElement, DockItemSpringState>
  poses: WeakMap<HTMLElement, DockItemPose>
  scrollParent: HTMLElement | null
  clickedEl: HTMLElement | null
  pointerActive: boolean
  pointerContentCoord: number | null
  pointerCrossCoord: number | null
  lastClientX: number | null
  lastClientY: number | null
  lastPointerType: string
  lastTouchAt: number
  lastPointerMoveAt: number
  rafId: number | null
  lastFrameAt: number
  dockActive: boolean
  mutationObserver: MutationObserver | null
  resizeObserver: ResizeObserver | null
  onPointerDown: (e: PointerEvent) => void
  onPointerMove: (e: PointerEvent) => void
  onMouseMove: (e: MouseEvent) => void
  onPointerLeave: () => void
  onMouseLeave: () => void
  onScroll: () => void
  onClick: (e: MouseEvent) => void
  onBlurWindow: () => void
  onWindowResize: () => void
  onSquashSettled: () => void
}

const runtimeMap = new WeakMap<HTMLElement, FloatingDockRuntime>()

function normalizeOptions(value: FloatingDockBindingValue): NormalizedDockOptions {
  if (value === false) {
    return {
      itemSelector: DEFAULT_ITEM_SELECTOR,
      labelSelector: DEFAULT_LABEL_SELECTOR,
      variant: 'pill',
      axisMode: 'x',
      motion: getFloatingDockPreset('pill'),
      selectionMode: 'auto',
      singleRowScroll: true,
      selectedTone: 'light-blue',
      expandContainer: true,
      multiRow: false,
      neighborMode: 'row',
      disabled: true,
    }
  }

  if (typeof value === 'string') {
    const preset = getFloatingDockPreset(value)
    return {
      itemSelector: DEFAULT_ITEM_SELECTOR,
      labelSelector: value === 'icon' ? false : DEFAULT_LABEL_SELECTOR,
      variant: value,
      axisMode: value === 'menu' ? 'y' : 'x',
      motion: preset,
      selectionMode: value === 'icon' ? 'reactive' : 'auto',
      singleRowScroll: value === 'pill',
      selectedTone: 'light-blue',
      expandContainer: true,
      multiRow: false,
      neighborMode: 'row',
      disabled: false,
    }
  }

  const opts = value && typeof value === 'object' ? value : {}
  const variant: FloatingDockVariant = opts.variant ?? 'pill'
  const baseMotion = getFloatingDockPreset(variant)
  const defaultAxis: FloatingDockAxis | 'auto' = variant === 'menu' ? 'y' : 'x'
  const axisMode = opts.axis ?? defaultAxis
  const multiRow = Boolean(opts.multiRow)

  return {
    itemSelector: opts.itemSelector ?? DEFAULT_ITEM_SELECTOR,
    labelSelector: opts.labelSelector !== undefined
      ? opts.labelSelector
      : (variant === 'icon' ? false : DEFAULT_LABEL_SELECTOR),
    variant,
    axisMode,
    motion: {
      ...baseMotion,
      ...(opts.maxScale !== undefined ? { maxScale: Math.max(1, opts.maxScale) } : {}),
      ...(opts.maxLiftPx !== undefined ? { maxLiftPx: Math.max(0, opts.maxLiftPx) } : {}),
      ...(opts.radiusPx !== undefined ? { radiusPx: Math.max(16, opts.radiusPx) } : {}),
      ...(opts.maxMarginBonusPx !== undefined ? { maxMarginBonusPx: Math.max(0, opts.maxMarginBonusPx) } : {}),
      ...(opts.maxTotalExpandPx !== undefined ? { maxTotalExpandPx: Math.max(0, opts.maxTotalExpandPx) } : {}),
      ...(opts.maxCrossExpandPx !== undefined ? { maxCrossExpandPx: Math.max(0, opts.maxCrossExpandPx) } : {}),
    },
    selectionMode: opts.selectionMode ?? (variant === 'icon' ? 'reactive' : 'auto'),
    singleRowScroll: opts.singleRowScroll ?? (!multiRow && variant === 'pill' && axisMode !== 'y'),
    selectedTone: opts.selectedTone ?? 'light-blue',
    expandContainer: opts.expandContainer ?? !multiRow,
    multiRow,
    neighborMode: opts.neighborMode ?? 'row',
    itemOrigin: opts.itemOrigin,
    disabled: Boolean(opts.disabled),
  }
}

function areDockOptionsEqual(a: NormalizedDockOptions, b: NormalizedDockOptions): boolean {
  return (
    a.itemSelector === b.itemSelector
    && a.labelSelector === b.labelSelector
    && a.variant === b.variant
    && a.axisMode === b.axisMode
    && a.selectionMode === b.selectionMode
    && a.singleRowScroll === b.singleRowScroll
    && a.selectedTone === b.selectedTone
    && a.expandContainer === b.expandContainer
    && a.multiRow === b.multiRow
    && a.neighborMode === b.neighborMode
    && a.itemOrigin === b.itemOrigin
    && a.disabled === b.disabled
    && a.motion.maxScale === b.motion.maxScale
    && a.motion.maxLiftPx === b.motion.maxLiftPx
    && a.motion.radiusPx === b.motion.radiusPx
    && a.motion.maxMarginBonusPx === b.motion.maxMarginBonusPx
    && a.motion.maxTotalExpandPx === b.motion.maxTotalExpandPx
    && a.motion.maxCrossExpandPx === b.motion.maxCrossExpandPx
  )
}

function areItemsEqual(a: HTMLElement[], b: HTMLElement[]): boolean {
  if (a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) {
    if (a[i] !== b[i]) return false
  }
  return true
}

function isDisabledItem(el: HTMLElement): boolean {
  return (
    el.hasAttribute('disabled')
    || el.getAttribute('aria-disabled') === 'true'
    || el.classList.contains('is-disabled')
  )
}

function isReactiveSelected(el: HTMLElement): boolean {
  return (
    el.classList.contains('active')
    || el.classList.contains('is-active')
    || el.getAttribute('aria-selected') === 'true'
    || el.getAttribute('aria-pressed') === 'true'
    || el.getAttribute('aria-checked') === 'true'
    || el.getAttribute('aria-current') === 'page'
    || el.getAttribute('aria-current') === 'step'
    || el.getAttribute('aria-current') === 'true'
  )
}

function resolveItems(trackEl: HTMLElement, selector: string): HTMLElement[] {
  const result: HTMLElement[] = []
  const candidates = Array.from(trackEl.querySelectorAll<HTMLElement>(selector))
  for (const el of candidates) {
    if (el.classList.contains('squash-thumb')) continue
    if (el.closest('.dock-track') !== trackEl) continue
    el.classList.add('dock-item')
    result.push(el)
  }
  return result
}

function resolveEventItem(target: EventTarget | null, trackEl: HTMLElement, selector: string): HTMLElement | null {
  if (!(target instanceof Element)) return null
  const matched = target.closest(selector)
  if (!(matched instanceof HTMLElement) || !trackEl.contains(matched)) return null
  if (matched.classList.contains('squash-thumb')) return null
  if (matched.closest('.dock-track') !== trackEl) return null
  return matched
}

function resolveLabelElements(itemEl: HTMLElement, labelSelector: string | false): HTMLElement[] {
  if (labelSelector === false || !labelSelector) return []
  return Array.from(itemEl.querySelectorAll<HTMLElement>(labelSelector))
}

function resolveAxis(trackEl: HTMLElement, axisMode: FloatingDockAxis | 'auto', items: HTMLElement[]): FloatingDockAxis {
  if (axisMode === 'x' || axisMode === 'y') return axisMode
  if (items.length >= 2) {
    const first = items[0]!.getBoundingClientRect()
    const second = items[1]!.getBoundingClientRect()
    const dx = Math.abs(second.left - first.left)
    const dy = Math.abs(second.top - first.top)
    if (dx > 1 || dy > 1) {
      return dx > dy ? 'x' : 'y'
    }
  }
  if (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
    const cs = window.getComputedStyle(trackEl)
    if (cs.display.includes('flex') && cs.flexDirection.startsWith('row')) return 'x'
    if (cs.display.includes('flex') && cs.flexDirection.startsWith('column')) return 'y'
  }
  return 'y'
}

function findVerticalScrollAncestor(el: HTMLElement): HTMLElement | null {
  let cur: HTMLElement | null = el.parentElement
  while (cur) {
    if (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
      const ov = window.getComputedStyle(cur).overflowY
      if (ov === 'auto' || ov === 'scroll') return cur
    }
    cur = cur.parentElement
  }
  return null
}

function resolveSquashTrackedItem(items: HTMLElement[]): HTMLElement | null {
  for (const el of items) {
    if (isReactiveSelected(el)) return el
  }
  for (const el of items) {
    if (el.dataset.dockSelected === 'true') return el
  }
  return null
}

function syncSelectionState(trackEl: HTMLElement, runtime: FloatingDockRuntime) {
  const items = runtime.items
  const reactiveItems = items.filter((el) => isReactiveSelected(el))

  if (runtime.opts.selectionMode === 'reactive') {
    for (const el of items) {
      if (isReactiveSelected(el)) el.dataset.dockSelected = 'true'
      else delete el.dataset.dockSelected
    }
    return
  }

  if (reactiveItems.length > 0) {
    runtime.clickedEl = null
    for (const el of items) {
      if (isReactiveSelected(el)) el.dataset.dockSelected = 'true'
      else delete el.dataset.dockSelected
    }
    return
  }

  for (const el of items) {
    if (runtime.clickedEl && el === runtime.clickedEl && trackEl.contains(el)) {
      el.dataset.dockSelected = 'true'
    } else {
      delete el.dataset.dockSelected
    }
  }
}

function snapshotBaseMetrics(trackEl: HTMLElement, runtime: FloatingDockRuntime, resetInlineFirst = false) {
  if (resetInlineFirst) {
    for (const el of runtime.items) {
      el.style.marginLeft = ''
      el.style.marginRight = ''
      el.style.marginTop = ''
      el.style.marginBottom = ''
      el.style.transform = ''
    }
  }

  runtime.resolvedAxis = resolveAxis(trackEl, runtime.opts.axisMode, runtime.items)
  trackEl.dataset.dockAxis = runtime.resolvedAxis

  const trackRect = trackEl.getBoundingClientRect()
  const scrollLeft = trackEl.scrollLeft || 0
  const scrollTop = trackEl.scrollTop || 0
  const nextMetrics = new Map<HTMLElement, DockItemBaseMetric>()

  for (const el of runtime.items) {
    const r = el.getBoundingClientRect()
    const baseWidth = r.width > 0 ? r.width : (el.offsetWidth || 0)
    const baseHeight = r.height > 0 ? r.height : (el.offsetHeight || 0)
    const centerOffsetX = (r.left - trackRect.left) + scrollLeft + baseWidth * 0.5
    const centerOffsetY = (r.top - trackRect.top) + scrollTop + baseHeight * 0.5
    nextMetrics.set(el, {
      centerOffsetX,
      centerOffsetY,
      baseWidth,
      baseHeight,
    })
  }

  runtime.baseMetrics = nextMetrics
}

function clearItemInlineStyles(el: HTMLElement, labelSelector: string | false) {
  el.style.transform = ''
  el.style.transformOrigin = ''
  el.style.marginLeft = ''
  el.style.marginRight = ''
  el.style.marginTop = ''
  el.style.marginBottom = ''
  el.style.zIndex = ''
  el.style.willChange = ''
  for (const label of resolveLabelElements(el, labelSelector)) {
    label.style.transform = ''
    label.style.transformOrigin = ''
  }
  for (const existing of Array.from(el.querySelectorAll<HTMLElement>('.dock-label'))) {
    existing.style.transform = ''
    existing.style.transformOrigin = ''
  }
}

function syncCoordinatedSquashThumb(trackEl: HTMLElement, runtime: FloatingDockRuntime) {
  if (!trackEl.classList.contains('squash-track')) return
  if (trackEl.dataset.squashAnimating === 'true') return
  if (trackEl.dataset.squashPositioned !== 'true') return

  const thumb = trackEl.querySelector<HTMLElement>(':scope > .squash-thumb')
  if (!thumb) return

  const activeEl = resolveSquashTrackedItem(runtime.items)
  if (!activeEl) return

  const defaultOrigin = runtime.opts.itemOrigin ?? (runtime.resolvedAxis === 'y' ? 'center center' : 'center bottom')
  const pose = runtime.poses.get(activeEl) ?? { scale: 1, liftPx: 0, origin: defaultOrigin }
  const visual = measureRelativeRect(trackEl, activeEl, false)
  if (visual.width <= 0.5 || visual.height <= 0.5) return

  const safeScale = pose.scale > 0.05 ? pose.scale : 1
  const rawW = visual.width / safeScale
  const rawH = visual.height / safeScale
  const originFactorY = pose.origin === 'center center' ? 0.5 : 1
  const rawLeft = visual.left + (visual.width - rawW) * 0.5
  const rawTop = visual.top + pose.liftPx + (visual.height - rawH) * originFactorY

  thumb.style.left = `${rawLeft.toFixed(2).replace(/\.00$/, '')}px`
  thumb.style.top = `${rawTop.toFixed(2).replace(/\.00$/, '')}px`
  thumb.style.width = `${Math.max(0, rawW).toFixed(2).replace(/\.00$/, '')}px`
  thumb.style.height = `${Math.max(0, rawH).toFixed(2).replace(/\.00$/, '')}px`

  if (Math.abs(safeScale - 1) < 0.0008 && Math.abs(pose.liftPx) < 0.04) {
    thumb.style.transform = ''
    thumb.style.transformOrigin = ''
  } else {
    thumb.style.transformOrigin = pose.origin
    thumb.style.transform = `translate3d(0, ${(-pose.liftPx).toFixed(2)}px, 0) scale(${safeScale.toFixed(4)})`
  }
}

function resetCoordinatedThumbTransform(trackEl: HTMLElement) {
  if (trackEl.dataset.squashAnimating === 'true') return
  const thumb = trackEl.querySelector<HTMLElement>(':scope > .squash-thumb')
  if (thumb) {
    thumb.style.transform = ''
    thumb.style.transformOrigin = ''
    thumb.style.willChange = ''
  }
}

function setDockActiveFlag(trackEl: HTMLElement, runtime: FloatingDockRuntime, active: boolean) {
  if (runtime.dockActive === active) return
  runtime.dockActive = active
  trackEl.dataset.dockActive = active ? 'true' : 'false'
  if (!active) {
    resetCoordinatedThumbTransform(trackEl)
    trackEl.dispatchEvent(new CustomEvent('dock:settled'))
  }
}

function applyAllRestState(trackEl: HTMLElement, runtime: FloatingDockRuntime) {
  if (runtime.rafId !== null) {
    cancelAnimationFrame(runtime.rafId)
    runtime.rafId = null
  }
  runtime.pointerActive = false
  runtime.pointerContentCoord = null
  runtime.pointerCrossCoord = null
  const defaultOrigin = runtime.opts.itemOrigin ?? (runtime.resolvedAxis === 'y' ? 'center center' : 'center bottom')
  for (const el of runtime.items) {
    clearItemInlineStyles(el, runtime.opts.labelSelector)
    runtime.poses.set(el, { scale: 1, liftPx: 0, origin: defaultOrigin })
    const metric = runtime.baseMetrics.get(el)
    const maxScale = metric
      ? computeDockTargetMetrics(metric, null, runtime.opts.motion, false, runtime.resolvedAxis).effectiveMaxScale
      : runtime.opts.motion.maxScale
    runtime.states.set(el, createIdleDockItemState(maxScale))
  }
  setDockActiveFlag(trackEl, runtime, false)
}

function computePointerContentCoord(trackEl: HTMLElement, axis: FloatingDockAxis, clientX: number, clientY: number): number {
  const rect = trackEl.getBoundingClientRect()
  if (axis === 'y') {
    return clientY - rect.top + (trackEl.scrollTop || 0)
  }
  return clientX - rect.left + (trackEl.scrollLeft || 0)
}

function computePointerCrossCoord(trackEl: HTMLElement, axis: FloatingDockAxis, clientX: number, clientY: number): number {
  const rect = trackEl.getBoundingClientRect()
  if (axis === 'y') {
    return clientX - rect.left + (trackEl.scrollLeft || 0)
  }
  return clientY - rect.top + (trackEl.scrollTop || 0)
}

function computeCosineFalloff(distancePx: number, radiusPx: number): number {
  if (!Number.isFinite(distancePx) || !Number.isFinite(radiusPx) || radiusPx <= 0) return 0
  const absDist = Math.abs(distancePx)
  if (absDist >= radiusPx) return 0
  return 0.5 * (1 + Math.cos((Math.PI * absDist) / radiusPx))
}

function computeMultiRowItemInfluence(
  metric: DockItemBaseMetric,
  pointerPrimary: number,
  pointerCross: number,
  radiusPx: number,
  axis: FloatingDockAxis,
  adjacentIsolation: boolean,
): number {
  const basePrimary = axis === 'y' ? metric.baseHeight : metric.baseWidth
  const baseCross = axis === 'y' ? metric.baseWidth : metric.baseHeight
  const centerPrimary = axis === 'y' ? (metric.centerOffsetY ?? metric.centerOffsetX) : metric.centerOffsetX
  const centerCross = axis === 'y' ? metric.centerOffsetX : (metric.centerOffsetY ?? 0)

  const dCross = Math.abs(pointerCross - centerCross)
  const crossHalf = baseCross * 0.5
  const crossFalloff = Math.min(6.5, Math.max(3, baseCross * 0.2))
  if (dCross >= crossHalf + crossFalloff) return 0
  const crossWeight = dCross <= crossHalf
    ? 1
    : computeCosineFalloff(dCross - crossHalf, crossFalloff)

  const dPrimary = Math.abs(pointerPrimary - centerPrimary)
  if (dPrimary >= radiusPx) return 0
  if (!adjacentIsolation) {
    return computeCosineFalloff(dPrimary, radiusPx) * crossWeight
  }
  const plateauHalf = Math.min(basePrimary * 0.36, radiusPx * 0.54)
  const primaryWeight = dPrimary <= plateauHalf
    ? 1
    : computeCosineFalloff(dPrimary - plateauHalf, Math.max(1, radiusPx - plateauHalf))
  return primaryWeight * crossWeight
}

function areMetricsSameRow(a: DockItemBaseMetric, b: DockItemBaseMetric): boolean {
  const ay = a.centerOffsetY ?? 0
  const by = b.centerOffsetY ?? 0
  const tol = Math.max(4, Math.min(a.baseHeight, b.baseHeight) * 0.45)
  return Math.abs(ay - by) <= tol
}

function tickDockFrame(trackEl: HTMLElement, nowMs: number) {
  const runtime = runtimeMap.get(trackEl)
  if (!runtime || !trackEl.isConnected) return

  runtime.rafId = null
  if (runtime.opts.disabled || prefersReducedMotion()) {
    applyAllRestState(trackEl, runtime)
    return
  }

  const dtSec = runtime.lastFrameAt > 0
    ? Math.min(0.05, Math.max(0.001, (nowMs - runtime.lastFrameAt) / 1000))
    : 1 / 60
  runtime.lastFrameAt = nowMs

  const motion = runtime.opts.motion
  const axis = runtime.resolvedAxis
  const itemOrigin: 'center bottom' | 'center center' = runtime.opts.itemOrigin ?? (axis === 'y' ? 'center center' : 'center bottom')
  const labelOrigin = axis === 'y' ? 'left center' : 'center center'
  const isHovering = runtime.pointerActive && runtime.pointerContentCoord !== null
  const stiffness = isHovering ? motion.hoverStiffness : motion.exitStiffness
  const damping = isHovering ? motion.hoverDamping : motion.exitDamping

  let allSettled = !isHovering
  const frameEntries: DockFrameEntry[] = []

  for (let idx = 0; idx < runtime.items.length; idx++) {
    const el = runtime.items[idx]!
    const metric = runtime.baseMetrics.get(el)
    if (!metric) continue

    let target = computeDockTargetMetrics(
      metric,
      isHovering && !runtime.opts.multiRow ? runtime.pointerContentCoord : null,
      motion,
      false,
      axis,
    )
    if (isHovering && runtime.opts.multiRow && runtime.pointerContentCoord !== null && runtime.pointerCrossCoord !== null) {
      const influence = computeMultiRowItemInfluence(
        metric,
        runtime.pointerContentCoord,
        runtime.pointerCrossCoord,
        motion.radiusPx,
        axis,
        runtime.opts.neighborMode === 'adjacent',
      )
      const scale = 1 + (target.effectiveMaxScale - 1) * influence
      const liftPx = Math.max(0, motion.maxLiftPx) * influence
      target = {
        ...target,
        influence,
        scale,
        liftPx,
        labelScale: scale > 0.1 ? 1 / scale : 1,
      }
    }

    let state = runtime.states.get(el)
    if (!state) {
      state = createIdleDockItemState(target.effectiveMaxScale)
      runtime.states.set(el, state)
    }
    state.effectiveMaxScale = target.effectiveMaxScale

    state.scale = stepDockSpring(state.scale, target.scale, dtSec, stiffness, damping)
    state.liftPx = stepDockSpring(state.liftPx, target.liftPx, dtSec, stiffness, damping)

    const primarySize = axis === 'y' ? metric.baseHeight : metric.baseWidth
    const scaleDelta = state.scale.value - 1
    const denom = Math.max(0.001, state.effectiveMaxScale - 1)
    const progress = scaleDelta > 0 ? Math.min(1.25, scaleDelta / denom) : 0
    const rawMargin = scaleDelta > 0
      ? (primarySize * scaleDelta) * 0.5 + motion.maxMarginBonusPx * progress
      : 0
    state.marginPx = Math.max(0, rawMargin)

    if (!isDockItemSettled(state)) {
      allSettled = false
    }

    const renderScale = Math.max(0.5, state.scale.value)
    const renderLift = state.liftPx.value
    const renderMargin = state.marginPx

    frameEntries.push({
      el,
      metric,
      effectiveMaxScale: target.effectiveMaxScale,
      renderScale,
      renderLift,
      marginLeft: renderMargin,
      marginRight: renderMargin,
      shiftX: 0,
    })
  }

  const clientWidth = axis === 'x' ? (trackEl.clientWidth || 0) : 0
  const rightSafety = 2

  if (!runtime.opts.expandContainer) {
    // 零布局回流模式：保持容器宽度与外侧兄弟控件纹丝不动，仅通过合成层 translate3d 提供平滑避让与呼吸间距
    if (axis === 'x' && frameEntries.length > 0 && runtime.opts.neighborMode === 'adjacent') {
      const len = frameEntries.length
      const rawOutPush = new Array<number>(len).fill(0)
      for (let idx = 0; idx < len; idx++) {
        const cur = frameEntries[idx]!
        const scaleDelta = Math.max(0, cur.renderScale - 1)
        if (scaleDelta <= 0.0008) continue
        const maxDelta = Math.max(0.002, cur.effectiveMaxScale - 1)
        const overhang = scaleDelta * cur.metric.baseWidth * 0.5
        const progress = Math.min(1.25, scaleDelta / maxDelta)
        rawOutPush[idx] = overhang + motion.maxMarginBonusPx * progress
      }
      for (let idx = 0; idx < len; idx++) {
        const entry = frameEntries[idx]!
        entry.marginLeft = 0
        entry.marginRight = 0
        let fromLeft = 0
        let fromRight = 0
        if (idx > 0 && rawOutPush[idx - 1]! > 0 && areMetricsSameRow(frameEntries[idx - 1]!.metric, entry.metric)) {
          const prev = frameEntries[idx - 1]!
          const prevRight = prev.metric.centerOffsetX + prev.metric.baseWidth * 0.5
          const curLeft = entry.metric.centerOffsetX - entry.metric.baseWidth * 0.5
          const gap = Math.max(0, curLeft - prevRight)
          fromLeft = gap > 0 ? Math.min(rawOutPush[idx - 1]!, gap * 0.62) : rawOutPush[idx - 1]!
        }
        if (idx + 1 < len && rawOutPush[idx + 1]! > 0 && areMetricsSameRow(entry.metric, frameEntries[idx + 1]!.metric)) {
          const next = frameEntries[idx + 1]!
          const curRight = entry.metric.centerOffsetX + entry.metric.baseWidth * 0.5
          const nextLeft = next.metric.centerOffsetX - next.metric.baseWidth * 0.5
          const gap = Math.max(0, nextLeft - curRight)
          fromRight = gap > 0 ? Math.min(rawOutPush[idx + 1]!, gap * 0.62) : rawOutPush[idx + 1]!
        }
        entry.shiftX = fromLeft - fromRight
      }
    } else if (axis === 'x' && frameEntries.length > 0) {
      const offsets = new Array<number>(frameEntries.length).fill(0)
      for (let idx = 0; idx < frameEntries.length - 1; idx++) {
        const cur = frameEntries[idx]!
        const next = frameEntries[idx + 1]!
        const curRestRight = cur.metric.centerOffsetX + cur.metric.baseWidth * 0.5
        const nextRestLeft = next.metric.centerOffsetX - next.metric.baseWidth * 0.5
        const baseGap = Math.max(0, nextRestLeft - curRestRight)
        const curOverhang = Math.max(0, (cur.renderScale - 1) * cur.metric.baseWidth * 0.5)
        const nextOverhang = Math.max(0, (next.renderScale - 1) * next.metric.baseWidth * 0.5)
        const maxDelta = Math.max(0.002, motion.maxScale - 1)
        const breathWeight = Math.min(1, Math.max(0, ((cur.renderScale - 1) + (next.renderScale - 1)) / maxDelta))
        const desiredBreath = Math.min(1.5, motion.maxMarginBonusPx * 0.5) * breathWeight
        const push = Math.max(0, (curOverhang + nextOverhang + desiredBreath) - baseGap)
        offsets[idx + 1] = offsets[idx]! + push
      }
      const totalPush = offsets[offsets.length - 1] ?? 0
      const centerBias = totalPush * 0.5
      for (let idx = 0; idx < frameEntries.length; idx++) {
        const entry = frameEntries[idx]!
        entry.marginLeft = 0
        entry.marginRight = 0
        entry.shiftX = offsets[idx]! - centerBias
      }
    } else {
      for (const entry of frameEntries) {
        entry.marginLeft = 0
        entry.marginRight = 0
      }
    }
  } else if (axis === 'x' && clientWidth > 0 && frameEntries.length > 0) {
    const curScrollLeft = trackEl.scrollLeft || 0
    const visibleRight = curScrollLeft + clientWidth - rightSafety
    const lastEntry = frameEntries[frameEntries.length - 1]!
    const lastRestRight = lastEntry.metric.centerOffsetX + lastEntry.metric.baseWidth * 0.5
    const lastScaleOverhang = Math.max(0, (lastEntry.renderScale - 1) * lastEntry.metric.baseWidth * 0.5)

    // 悬停期间不改写 scrollLeft；末项未超出可视右界时在余量内分配外边距，右侧仍有未滚入的溢出项时仅做原地缩放抬升，杜绝边缘按钮反复失焦闪烁
    if (lastRestRight <= visibleRight) {
      let pushBeforeLastRight = 0
      for (let idx = 0; idx < frameEntries.length - 1; idx++) {
        pushBeforeLastRight += frameEntries[idx]!.marginLeft + frameEntries[idx]!.marginRight
      }
      pushBeforeLastRight += lastEntry.marginLeft

      const availableRightRoom = Math.max(0, visibleRight - lastRestRight)
      if (lastEntry.marginRight > 0 && pushBeforeLastRight + lastEntry.marginRight > availableRightRoom) {
        lastEntry.marginRight = Math.min(lastEntry.marginRight, Math.max(0, availableRightRoom - pushBeforeLastRight))
      }

      const totalMarginImpact = pushBeforeLastRight + lastEntry.marginRight
      const requiredVisualRightRoom = pushBeforeLastRight + lastScaleOverhang
      if (Math.max(totalMarginImpact, requiredVisualRightRoom) > availableRightRoom) {
        const marginRoom = Math.max(0, availableRightRoom - lastScaleOverhang)
        const marginFactor = totalMarginImpact > 0.001
          ? Math.min(1, marginRoom / Math.max(totalMarginImpact, pushBeforeLastRight))
          : 1
        for (const entry of frameEntries) {
          entry.marginLeft *= marginFactor
          entry.marginRight *= marginFactor
        }
      }

      let accumMargin = 0
      for (const entry of frameEntries) {
        const overhang = Math.max(0, (entry.renderScale - 1) * entry.metric.baseWidth * 0.5)
        const visRight = entry.metric.centerOffsetX + entry.metric.baseWidth * 0.5 + accumMargin + entry.marginLeft + overhang
        if (visRight > visibleRight) {
          entry.shiftX = visibleRight - visRight
        }
        accumMargin += entry.marginLeft + entry.marginRight
      }
    } else {
      for (const entry of frameEntries) {
        entry.marginLeft = 0
        entry.marginRight = 0
      }
    }
  }

  for (const entry of frameEntries) {
    const { el, renderScale, renderLift, marginLeft, marginRight, shiftX } = entry

    runtime.poses.set(el, { scale: renderScale, liftPx: renderLift, origin: itemOrigin })

    el.style.transformOrigin = itemOrigin
    el.style.willChange = ''
    const shiftStr = Math.abs(shiftX) < 0.01 ? '0' : `${shiftX.toFixed(2)}px`
    el.style.transform = `translate3d(${shiftStr}, ${(-renderLift).toFixed(2)}px, 0) scale(${renderScale.toFixed(4)})`

    if (axis === 'y') {
      const marginStr = marginLeft > 0.02 ? `${marginLeft.toFixed(2)}px` : ''
      el.style.marginTop = marginStr
      el.style.marginBottom = marginStr
      el.style.marginLeft = ''
      el.style.marginRight = ''
    } else {
      el.style.marginLeft = marginLeft > 0.02 ? `${marginLeft.toFixed(2)}px` : ''
      el.style.marginRight = marginRight > 0.02 ? `${marginRight.toFixed(2)}px` : ''
      el.style.marginTop = ''
      el.style.marginBottom = ''
    }

    const zBoost = renderScale > 1.005 || Math.abs(renderLift) > 0.2
      ? String(Math.round(10 + Math.max(0, renderScale - 1) * 100))
      : ''
    el.style.zIndex = zBoost

    const inverseScale = 1 / renderScale
    for (const label of resolveLabelElements(el, runtime.opts.labelSelector)) {
      label.style.transformOrigin = labelOrigin
      label.style.transform = Math.abs(inverseScale - 1) < 0.0005 ? '' : `scale(${inverseScale.toFixed(4)})`
    }
  }

  if (isHovering || !allSettled) {
    setDockActiveFlag(trackEl, runtime, true)
    syncCoordinatedSquashThumb(trackEl, runtime)
    runtime.rafId = requestAnimationFrame((ts) => tickDockFrame(trackEl, ts))
  } else {
    for (const el of runtime.items) {
      clearItemInlineStyles(el, runtime.opts.labelSelector)
      runtime.poses.set(el, { scale: 1, liftPx: 0, origin: itemOrigin })
    }
    setDockActiveFlag(trackEl, runtime, false)
  }
}

function scheduleDockLoop(trackEl: HTMLElement, runtime: FloatingDockRuntime) {
  if (runtime.rafId !== null) return
  runtime.lastFrameAt = typeof performance !== 'undefined' ? performance.now() : Date.now()
  runtime.rafId = requestAnimationFrame((ts) => tickDockFrame(trackEl, ts))
}

function applyContainerAttributes(trackEl: HTMLElement, opts: NormalizedDockOptions, axis: FloatingDockAxis) {
  trackEl.classList.add('dock-track')
  trackEl.dataset.floatingDock = opts.disabled ? 'disabled' : 'ready'
  trackEl.dataset.dockVariant = opts.variant
  trackEl.dataset.dockTone = opts.selectedTone
  trackEl.dataset.dockAxis = axis
  if (opts.singleRowScroll && axis === 'x') {
    trackEl.dataset.dockLayout = 'row'
  } else {
    delete trackEl.dataset.dockLayout
  }
}

function setupRuntime(trackEl: HTMLElement, opts: NormalizedDockOptions) {
  const initialAxis: FloatingDockAxis = opts.axisMode === 'auto' ? (opts.variant === 'menu' ? 'y' : 'x') : opts.axisMode
  applyContainerAttributes(trackEl, opts, initialAxis)
  trackEl.dataset.dockActive = 'false'

  const runtime: FloatingDockRuntime = {
    opts,
    resolvedAxis: initialAxis,
    items: [],
    baseMetrics: new Map(),
    states: new Map(),
    poses: new WeakMap(),
    scrollParent: findVerticalScrollAncestor(trackEl),
    clickedEl: null,
    pointerActive: false,
    pointerContentCoord: null,
    pointerCrossCoord: null,
    lastClientX: null,
    lastClientY: null,
    lastPointerType: 'mouse',
    lastTouchAt: 0,
    lastPointerMoveAt: 0,
    rafId: null,
    lastFrameAt: 0,
    dockActive: false,
    mutationObserver: null,
    resizeObserver: null,
    onPointerDown: (e: PointerEvent) => {
      runtime.lastPointerType = e.pointerType || 'mouse'
      if (runtime.lastPointerType === 'touch') {
        runtime.lastTouchAt = Date.now()
        applyAllRestState(trackEl, runtime)
      }
    },
    onPointerMove: (e: PointerEvent) => {
      if (runtime.opts.disabled || prefersReducedMotion()) return
      if (e.pointerType === 'touch') {
        runtime.lastTouchAt = Date.now()
        return
      }
      if (runtime.lastPointerType === 'touch' && Date.now() - runtime.lastTouchAt < TOUCH_SUPPRESS_MS) return
      runtime.lastPointerMoveAt = Date.now()
      const nestedDock = e.target instanceof Element ? e.target.closest('.dock-track') : null
      if (nestedDock && nestedDock !== trackEl) {
        handlePointerLeave(trackEl, runtime)
        return
      }
      handlePointerCoordinate(trackEl, runtime, e.clientX, e.clientY)
    },
    onMouseMove: (e: MouseEvent) => {
      if (runtime.opts.disabled || prefersReducedMotion()) return
      if (runtime.lastPointerType === 'touch' && Date.now() - runtime.lastTouchAt < TOUCH_SUPPRESS_MS) return
      if (Date.now() - runtime.lastPointerMoveAt < 25) return
      const nestedDock = e.target instanceof Element ? e.target.closest('.dock-track') : null
      if (nestedDock && nestedDock !== trackEl) {
        handlePointerLeave(trackEl, runtime)
        return
      }
      handlePointerCoordinate(trackEl, runtime, e.clientX, e.clientY)
    },
    onPointerLeave: () => {
      handlePointerLeave(trackEl, runtime)
    },
    onMouseLeave: () => {
      handlePointerLeave(trackEl, runtime)
    },
    onScroll: () => {
      if (!runtime.pointerActive || runtime.lastClientX === null || runtime.lastClientY === null) return
      runtime.pointerContentCoord = computePointerContentCoord(trackEl, runtime.resolvedAxis, runtime.lastClientX, runtime.lastClientY)
      runtime.pointerCrossCoord = computePointerCrossCoord(trackEl, runtime.resolvedAxis, runtime.lastClientX, runtime.lastClientY)
    },
    onClick: (e: MouseEvent) => {
      if (runtime.opts.disabled) return
      const item = resolveEventItem(e.target, trackEl, runtime.opts.itemSelector)
      if (!item || isDisabledItem(item)) return
      if (runtime.opts.selectionMode === 'exclusive') {
        runtime.clickedEl = item
        for (const el of runtime.items) {
          if (el === item) el.dataset.dockSelected = 'true'
          else delete el.dataset.dockSelected
        }
        return
      }
      if (runtime.opts.selectionMode === 'auto') {
        runtime.clickedEl = item
        syncSelectionState(trackEl, runtime)
      }
    },
    onBlurWindow: () => {
      handlePointerLeave(trackEl, runtime)
    },
    onWindowResize: () => {
      if (!runtime.dockActive) {
        snapshotBaseMetrics(trackEl, runtime, false)
        applyContainerAttributes(trackEl, runtime.opts, runtime.resolvedAxis)
      } else {
        snapshotBaseMetrics(trackEl, runtime, true)
        applyContainerAttributes(trackEl, runtime.opts, runtime.resolvedAxis)
        scheduleDockLoop(trackEl, runtime)
      }
    },
    onSquashSettled: () => {
      if (runtime.dockActive) {
        syncCoordinatedSquashThumb(trackEl, runtime)
      }
    },
  }

  runtimeMap.set(trackEl, runtime)

  runtime.items = resolveItems(trackEl, opts.itemSelector)
  snapshotBaseMetrics(trackEl, runtime, false)
  applyContainerAttributes(trackEl, runtime.opts, runtime.resolvedAxis)
  syncSelectionState(trackEl, runtime)

  trackEl.addEventListener('pointerdown', runtime.onPointerDown, { passive: true })
  trackEl.addEventListener('pointermove', runtime.onPointerMove, { passive: true })
  trackEl.addEventListener('mousemove', runtime.onMouseMove, { passive: true })
  trackEl.addEventListener('pointerleave', runtime.onPointerLeave, { passive: true })
  trackEl.addEventListener('mouseleave', runtime.onMouseLeave, { passive: true })
  trackEl.addEventListener('scroll', runtime.onScroll, { passive: true })
  runtime.scrollParent?.addEventListener('scroll', runtime.onScroll, { passive: true })
  trackEl.addEventListener('click', runtime.onClick)
  trackEl.addEventListener('squash:settled', runtime.onSquashSettled)

  if (typeof window !== 'undefined') {
    window.addEventListener('blur', runtime.onBlurWindow, { passive: true })
    window.addEventListener('resize', runtime.onWindowResize, { passive: true })
  }

  if (typeof MutationObserver !== 'undefined') {
    runtime.mutationObserver = new MutationObserver((records) => {
      let structureChanged = false
      let selectionAttrChanged = false
      for (const r of records) {
        if (r.target instanceof HTMLElement && r.target.classList.contains('squash-thumb')) continue
        if (r.type === 'childList') {
          const onlyThumb = Array.from(r.addedNodes).every((n) => n instanceof HTMLElement && n.classList.contains('squash-thumb'))
            && Array.from(r.removedNodes).every((n) => n instanceof HTMLElement && n.classList.contains('squash-thumb'))
          if (!onlyThumb) structureChanged = true
        } else if (r.type === 'attributes') {
          if (r.target instanceof Element && r.target.closest('.dock-track') !== trackEl) continue
          selectionAttrChanged = true
        }
      }

      if (structureChanged) {
        runtime.items = resolveItems(trackEl, runtime.opts.itemSelector)
        snapshotBaseMetrics(trackEl, runtime, runtime.dockActive)
        applyContainerAttributes(trackEl, runtime.opts, runtime.resolvedAxis)
        syncSelectionState(trackEl, runtime)
        if (runtime.dockActive) scheduleDockLoop(trackEl, runtime)
      } else if (selectionAttrChanged) {
        syncSelectionState(trackEl, runtime)
        if (runtime.dockActive) syncCoordinatedSquashThumb(trackEl, runtime)
      }
    })
    runtime.mutationObserver.observe(trackEl, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['class', 'aria-selected', 'aria-pressed', 'aria-checked', 'aria-current'],
    })
  }

  if (typeof ResizeObserver !== 'undefined') {
    runtime.resizeObserver = new ResizeObserver(() => {
      if (!runtime.dockActive) {
        snapshotBaseMetrics(trackEl, runtime, false)
        applyContainerAttributes(trackEl, runtime.opts, runtime.resolvedAxis)
      }
    })
    runtime.resizeObserver.observe(trackEl)
  }
}

function handlePointerCoordinate(
  trackEl: HTMLElement,
  runtime: FloatingDockRuntime,
  clientX: number,
  clientY: number,
) {
  if (!runtime.dockActive || runtime.baseMetrics.size === 0) {
    snapshotBaseMetrics(trackEl, runtime, false)
    applyContainerAttributes(trackEl, runtime.opts, runtime.resolvedAxis)
  }

  runtime.lastClientX = clientX
  runtime.lastClientY = clientY
  runtime.pointerContentCoord = computePointerContentCoord(trackEl, runtime.resolvedAxis, clientX, clientY)
  runtime.pointerCrossCoord = computePointerCrossCoord(trackEl, runtime.resolvedAxis, clientX, clientY)
  runtime.pointerActive = true
  scheduleDockLoop(trackEl, runtime)
}

function handlePointerLeave(trackEl: HTMLElement, runtime: FloatingDockRuntime) {
  if (!runtime.pointerActive && !runtime.dockActive) return
  runtime.pointerActive = false
  runtime.pointerContentCoord = null
  runtime.pointerCrossCoord = null
  runtime.lastClientX = null
  runtime.lastClientY = null
  if (prefersReducedMotion() || runtime.opts.disabled) {
    applyAllRestState(trackEl, runtime)
    return
  }
  scheduleDockLoop(trackEl, runtime)
}

function cleanupRuntime(trackEl: HTMLElement) {
  const runtime = runtimeMap.get(trackEl)
  if (!runtime) return

  applyAllRestState(trackEl, runtime)
  runtime.mutationObserver?.disconnect()
  runtime.resizeObserver?.disconnect()

  trackEl.removeEventListener('pointerdown', runtime.onPointerDown)
  trackEl.removeEventListener('pointermove', runtime.onPointerMove)
  trackEl.removeEventListener('mousemove', runtime.onMouseMove)
  trackEl.removeEventListener('pointerleave', runtime.onPointerLeave)
  trackEl.removeEventListener('mouseleave', runtime.onMouseLeave)
  trackEl.removeEventListener('scroll', runtime.onScroll)
  runtime.scrollParent?.removeEventListener('scroll', runtime.onScroll)
  trackEl.removeEventListener('click', runtime.onClick)
  trackEl.removeEventListener('squash:settled', runtime.onSquashSettled)

  if (typeof window !== 'undefined') {
    window.removeEventListener('blur', runtime.onBlurWindow)
    window.removeEventListener('resize', runtime.onWindowResize)
  }

  for (const el of runtime.items) {
    el.classList.remove('dock-item')
    delete el.dataset.dockSelected
    clearItemInlineStyles(el, runtime.opts.labelSelector)
  }

  trackEl.classList.remove('dock-track')
  delete trackEl.dataset.floatingDock
  delete trackEl.dataset.dockVariant
  delete trackEl.dataset.dockTone
  delete trackEl.dataset.dockAxis
  delete trackEl.dataset.dockActive
  delete trackEl.dataset.dockLayout
  runtimeMap.delete(trackEl)
}

/**
 * 水平/垂直多选项栏 Floating Dock 指令：
 * - 指针掠过按沿主轴距离计算缩放与上移，动态推开相邻外边距（横向 marginLeft/Right、纵向 marginTop/Bottom）防遮挡；
 * - 内部 `.dock-label` 反向缩放保持视觉字号恒定；
 * - 自动隔离嵌套 `.dock-track`（主菜单与展开子菜单互不抢占）；
 * - 离场欠阻尼弹性回落并清理全部内联变换，点击锁定浅蓝描边选中态并与 `v-squash-track` 无冲突协同。
 */
export const vFloatingDock: Directive<HTMLElement, FloatingDockBindingValue> = {
  mounted(el: HTMLElement, binding: DirectiveBinding<FloatingDockBindingValue>) {
    setupRuntime(el, normalizeOptions(binding.value))
  },

  updated(el: HTMLElement, binding: DirectiveBinding<FloatingDockBindingValue>) {
    const runtime = runtimeMap.get(el)
    if (!runtime) return
    const prevOpts = runtime.opts
    const nextOpts = normalizeOptions(binding.value)
    const nextItems = resolveItems(el, nextOpts.itemSelector)
    const optsChanged = !areDockOptionsEqual(prevOpts, nextOpts)
    const itemsChanged = !areItemsEqual(runtime.items, nextItems)

    runtime.opts = nextOpts
    runtime.items = nextItems

    if (nextOpts.disabled) {
      if (!prevOpts.disabled || runtime.dockActive || runtime.pointerActive) {
        applyAllRestState(el, runtime)
      }
      applyContainerAttributes(el, nextOpts, runtime.resolvedAxis)
      syncSelectionState(el, runtime)
      return
    }

    // 仅由父组件状态（如当前激活项/阅读进度/筛选值）重渲染触发且 Dock 参数与子项集合未变时，仅同步选中态，避免打断悬停、回弹或 Squash 滑动
    if (!optsChanged && !itemsChanged) {
      syncSelectionState(el, runtime)
      return
    }

    if (runtime.pointerActive || runtime.dockActive) {
      snapshotBaseMetrics(el, runtime, true)
      scheduleDockLoop(el, runtime)
    } else {
      snapshotBaseMetrics(el, runtime, false)
    }
    applyContainerAttributes(el, nextOpts, runtime.resolvedAxis)
    syncSelectionState(el, runtime)
  },

  beforeUnmount(el: HTMLElement) {
    cleanupRuntime(el)
  },
}
