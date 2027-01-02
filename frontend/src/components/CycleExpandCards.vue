<script setup lang="ts" generic="T = unknown">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ChevronDown, ChevronUp } from '@lucide/vue'

const props = withDefaults(defineProps<{
  /** 卡片数据集合 */
  items: ReadonlyArray<T>
  /** 自定义唯一 key 提取器 */
  itemKey?: (item: T, index: number) => string | number
  /** 当前处于 slot 0 的激活真实索引（支持 v-model） */
  modelValue?: number
  /** 无障碍区域标签 */
  ariaLabel?: string
  /** slot 0 展开高度（px） */
  expandedHeight?: number
  /** slot ±1 紧凑胶囊高度（px） */
  capsuleHeight?: number
  /** 固定标题栏高度（px），确保展开/收起标题永不跳行 */
  headerHeight?: number
  /** 槽位垂直间距（px） */
  gap?: number
  /** 速度耦合运动模糊峰值（px），静止态自动归零移除 filter */
  maxBlurPx?: number
  /** 是否开启舞台内滚轮切卡（默认关闭，避免抢占页面正常纵向滚动） */
  enableWheel?: boolean
  /** 筛选或数据源上下文键；变化时立即停掉旧弹簧并复位到首张卡片 */
  resetKey?: string | number
}>(), {
  itemKey: undefined,
  modelValue: 0,
  ariaLabel: '聚焦卡片组',
  expandedHeight: 220,
  capsuleHeight: 56,
  headerHeight: 56,
  gap: 12,
  maxBlurPx: 2.4,
  enableWheel: false,
  resetKey: undefined,
})

const emit = defineEmits<{
  'update:modelValue': [index: number]
  change: [index: number, item: T]
}>()

interface ComputedSlot {
  key: string
  item: T
  realIndex: number
  rel: number
  distanceFromCenter: number
  slotLabel: -2 | -1 | 0 | 1 | 2
  isActive: boolean
  wrapperStyle: Record<string, string | number>
  bodyStyle: Record<string, string | number>
  bodyHidden: boolean
}

const currentPos = ref(normalizeIndex(props.modelValue, props.items.length))
const targetPos = ref(currentPos.value)
const velocity = ref(0)
const isMoving = ref(false)
const isScrubbing = ref(false)
const lastDirection = ref<1 | -1>(1)
let scrubSource: 'wheel' | 'drag' | null = null

let rafId: number | null = null
let lastTs = 0
let wheelThrottleAt = -1000
let wheelSnapTimer: ReturnType<typeof setTimeout> | null = null
let lastEmittedIndex = normalizeIndex(props.modelValue, props.items.length)
let lastCardClickAt = -1000
let suppressClickUntil = -1000
let dragStartY: number | null = null
let dragLastY = 0
let dragLastTs = 0
let dragMoved = false
let dragVelocity = 0
let pointerDragging = false
let dragPointerId: number | null = null

const MAX_FULL_DOTS = 8
const WINDOW_HALF = 3
const WHEEL_PX_PER_SLOT = 108

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value))
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * clamp(t, 0, 1)
}

function normalizeIndex(raw: number, len: number): number {
  if (len <= 0 || !Number.isFinite(raw)) return 0
  return ((Math.round(raw) % len) + len) % len
}

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function clearWheelSnapTimer() {
  if (wheelSnapTimer !== null) {
    clearTimeout(wheelSnapTimer)
    wheelSnapTimer = null
  }
}

function stopSpringLoop() {
  if (rafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(rafId)
  }
  rafId = null
  lastTs = 0
}

function stopAnimation() {
  clearWheelSnapTimer()
  stopSpringLoop()
  scrubSource = null
  isScrubbing.value = false
  isMoving.value = false
  velocity.value = 0
}

const activeIndex = computed(() =>
  isScrubbing.value
    ? normalizeIndex(Math.round(currentPos.value), props.items.length)
    : normalizeIndex(targetPos.value, props.items.length),
)

const isLongList = computed(() => props.items.length > MAX_FULL_DOTS)

const progressRatio = computed(() => {
  const len = props.items.length
  if (len <= 0) return 0
  return (activeIndex.value + 1) / len
})

interface IndicatorDot {
  key: string
  index: number
  label: string
  edgeLevel: 0 | 1 | 2
}

const visibleIndicatorDots = computed<IndicatorDot[]>(() => {
  const items = props.items
  const len = items.length
  if (len <= 0) return []
  if (!isLongList.value) {
    return items.map((entry, idx) => ({
      key: String(props.itemKey?.(entry, idx) ?? idx),
      index: idx,
      label: `切换到第 ${idx + 1} 张卡片`,
      edgeLevel: 0,
    }))
  }
  const current = activeIndex.value
  const dots: IndicatorDot[] = []
  for (let offset = -WINDOW_HALF; offset <= WINDOW_HALF; offset++) {
    const idx = normalizeIndex(current + offset, len)
    const absOff = Math.abs(offset)
    const edgeLevel: 0 | 1 | 2 = absOff >= 3 ? 2 : absOff === 2 ? 1 : 0
    dots.push({
      key: `win-${offset}`,
      index: idx,
      label: `切换到第 ${idx + 1} 张卡片`,
      edgeLevel,
    })
  }
  return dots
})

function emitIndexIfChanged(nextIndex: number) {
  const len = props.items.length
  if (len <= 0) return
  const normalized = normalizeIndex(nextIndex, len)
  if (normalized === lastEmittedIndex) return
  lastEmittedIndex = normalized
  emit('update:modelValue', normalized)
  const targetItem = props.items[normalized]
  if (targetItem !== undefined) emit('change', normalized, targetItem)
}

const stageHeight = computed(() => {
  const count = props.items.length
  if (count <= 1) return props.expandedHeight + 8
  if (count === 2) return props.expandedHeight + props.capsuleHeight + props.gap + 12
  return props.expandedHeight + (props.capsuleHeight + props.gap) * 2 + 12
})

function startAnimationLoop() {
  if (prefersReducedMotion() || typeof window === 'undefined' || typeof window.requestAnimationFrame !== 'function') {
    currentPos.value = targetPos.value
    stopAnimation()
    return
  }
  if (rafId !== null) return

  isMoving.value = true
  lastTs = typeof performance !== 'undefined' ? performance.now() : Date.now()

  const tick = (now: number) => {
    const dt = clamp((now - lastTs) / 1000, 0.004, 0.032)
    lastTs = now

    // 阻尼弹簧模型，支持快速连续点击无缝重定目标（Retargeting）
    const displacement = targetPos.value - currentPos.value
    const stiffness = 220
    const damping = 26
    const accel = stiffness * displacement - damping * velocity.value
    velocity.value += accel * dt
    currentPos.value += velocity.value * dt

    if (Math.abs(targetPos.value - currentPos.value) < 0.001 && Math.abs(velocity.value) < 0.002) {
      currentPos.value = targetPos.value
      // 滚轮微调尚未到达 110ms 归位窗口时保留 snap timer，仅停掉空闲 rAF
      if (isScrubbing.value && scrubSource === 'wheel') {
        stopSpringLoop()
      } else {
        stopAnimation()
      }
      return
    }

    rafId = window.requestAnimationFrame(tick)
  }

  rafId = window.requestAnimationFrame(tick)
}

function wrapDelta(index: number, pos: number, len: number): number {
  const half = len / 2
  let d = (((index - pos) % len) + len) % len
  if (d > half) d -= len
  return d
}

function step(delta: -1 | 1) {
  const len = props.items.length
  if (len <= 1) return
  const fromDrag = isScrubbing.value && scrubSource === 'drag'
  clearWheelSnapTimer()
  scrubSource = null
  isScrubbing.value = false
  lastDirection.value = delta
  if (len === 2) {
    targetPos.value = activeIndex.value === 0 ? 1 : 0
  } else {
    const base = fromDrag ? Math.round(currentPos.value) : Math.round(targetPos.value)
    targetPos.value = base + delta
  }
  const nextActive = normalizeIndex(targetPos.value, len)
  lastEmittedIndex = nextActive
  emit('update:modelValue', nextActive)
  const targetItem = props.items[nextActive]
  if (targetItem !== undefined) emit('change', nextActive, targetItem)
  startAnimationLoop()
}

function goToIndex(nextRaw: number) {
  const len = props.items.length
  if (len <= 1) return
  const next = normalizeIndex(nextRaw, len)
  if (!isScrubbing.value && next === activeIndex.value) return
  const fromDrag = isScrubbing.value && scrubSource === 'drag'
  clearWheelSnapTimer()
  scrubSource = null
  isScrubbing.value = false
  if (len === 2) {
    lastDirection.value = next > activeIndex.value ? 1 : -1
    targetPos.value = next
  } else {
    const fromIndex = fromDrag
      ? normalizeIndex(Math.round(currentPos.value), len)
      : normalizeIndex(targetPos.value, len)
    const delta = wrapDelta(next, fromIndex, len)
    lastDirection.value = delta >= 0 ? 1 : -1
    const base = fromDrag ? Math.round(currentPos.value) : Math.round(targetPos.value)
    targetPos.value = base + delta
  }
  lastEmittedIndex = next
  emit('update:modelValue', next)
  const targetItem = props.items[next]
  if (targetItem !== undefined) emit('change', next, targetItem)
  startAnimationLoop()
}

watch(
  () => props.modelValue,
  (next) => {
    const len = props.items.length
    if (len <= 0) return
    const normalized = normalizeIndex(next ?? 0, len)
    if (normalized !== activeIndex.value) {
      goToIndex(normalized)
    }
  },
)

watch(
  () => props.resetKey,
  (next, prev) => {
    if (next === undefined || next === prev) return
    const prevActive = activeIndex.value
    stopAnimation()
    currentPos.value = 0
    targetPos.value = 0
    lastEmittedIndex = 0
    if (prevActive !== 0 || props.modelValue !== 0) {
      emit('update:modelValue', 0)
    }
  },
)

watch(
  () => props.items.length,
  (len, oldLen) => {
    stopAnimation()
    if (len <= 0) {
      currentPos.value = 0
      targetPos.value = 0
      lastEmittedIndex = 0
      return
    }
    let safe = 0
    if ((oldLen ?? 0) <= 0) {
      safe = normalizeIndex(props.modelValue ?? 0, len)
    } else {
      const prevActive = normalizeIndex(targetPos.value, oldLen!)
      safe = clamp(prevActive, 0, len - 1)
    }
    currentPos.value = safe
    targetPos.value = safe
    lastEmittedIndex = safe
    if (props.modelValue !== safe) {
      emit('update:modelValue', safe)
    }
  },
)

function isInteractiveTarget(target: EventTarget | null): boolean {
  return target instanceof Element && Boolean(target.closest('button, a, input, textarea, select, label, [role="button"]'))
}

function snapToNearestSlot(releaseVel = 0) {
  clearWheelSnapTimer()
  const wasWheelScrub = scrubSource === 'wheel'
  scrubSource = null
  isScrubbing.value = false
  const len = props.items.length
  if (len <= 1) {
    stopAnimation()
    return
  }
  if (wasWheelScrub) {
    // 滚轮切换全程由 rAF 弹簧驱动，吸附时保留实时弹簧速度，避免瞬跳丢帧
    const inertia = clamp(velocity.value * 0.02, -0.18, 0.18)
    if (len === 2) {
      targetPos.value = targetPos.value + inertia >= 0.5 ? 1 : 0
    } else {
      targetPos.value = Math.round(targetPos.value + inertia)
    }
  } else {
    if (len === 2) {
      const projected = currentPos.value + clamp(releaseVel * 0.05, -0.35, 0.35)
      targetPos.value = projected >= 0.5 ? 1 : 0
    } else {
      const momentum = clamp(releaseVel * 0.06, -0.42, 0.42)
      targetPos.value = Math.round(currentPos.value + momentum)
    }
    velocity.value = clamp(releaseVel * 0.32, -6, 6)
  }
  emitIndexIfChanged(normalizeIndex(targetPos.value, len))
  startAnimationLoop()
}

function applyDragDelta(currentY: number) {
  const stepPx = Math.max(84, (props.expandedHeight + props.capsuleHeight) * 0.42)
  const dy = currentY - dragLastY
  dragLastY = currentY
  const now = typeof performance !== 'undefined' ? performance.now() : Date.now()
  const dtSec = dragLastTs > 0 ? clamp((now - dragLastTs) / 1000, 0.008, 0.1) : 0.016
  dragLastTs = now
  const slotDelta = clamp(-dy / stepPx, -1.25, 1.25)
  if (Math.abs(slotDelta) < 0.0001) return

  clearWheelSnapTimer()
  stopSpringLoop()
  scrubSource = 'drag'
  isScrubbing.value = true
  isMoving.value = true
  lastDirection.value = slotDelta >= 0 ? 1 : -1

  if (props.items.length === 2) {
    currentPos.value = clamp(currentPos.value + slotDelta, 0, 1)
    targetPos.value = currentPos.value
  } else {
    currentPos.value += slotDelta
    targetPos.value = currentPos.value
  }

  dragVelocity = clamp(slotDelta / dtSec, -12, 12)
  velocity.value = dragVelocity
}

function onCardClick(slot: ComputedSlot) {
  if (props.items.length <= 1 || slot.isActive) return
  if (Date.now() < suppressClickUntil) return
  const now = Date.now()
  if (now - lastCardClickAt < 140) return
  lastCardClickAt = now
  if (props.items.length === 2) {
    step(1)
    return
  }
  step(slot.rel < 0 ? -1 : 1)
}

function onStageKeydown(event: KeyboardEvent) {
  if (props.items.length <= 1) return
  if (event.key === 'ArrowUp' || event.key === 'ArrowLeft') {
    event.preventDefault()
    step(-1)
  } else if (event.key === 'ArrowDown' || event.key === 'ArrowRight') {
    event.preventDefault()
    step(1)
  }
}

function canScrollableChildConsumeWheel(
  target: EventTarget | null,
  boundary: EventTarget | null,
  deltaY: number,
): boolean {
  if (!(target instanceof HTMLElement) || !(boundary instanceof HTMLElement)) return false
  let node: HTMLElement | null = target
  while (node && node !== boundary) {
    const overflowY = typeof window !== 'undefined' ? window.getComputedStyle(node).overflowY : ''
    const isScrollable = overflowY === 'auto' || overflowY === 'scroll'
    if (isScrollable && node.scrollHeight - node.clientHeight > 1) {
      if (deltaY > 0 && node.scrollTop + node.clientHeight < node.scrollHeight - 1) return true
      if (deltaY < 0 && node.scrollTop > 1) return true
    }
    node = node.parentElement
  }
  return false
}

function onStageWheel(event: WheelEvent) {
  if (!props.enableWheel || props.items.length <= 1) return
  if (event.ctrlKey || event.metaKey) return
  if (Math.abs(event.deltaX) > Math.abs(event.deltaY)) return

  const rawPx = event.deltaMode === 1
    ? event.deltaY * 32
    : event.deltaMode === 2
      ? event.deltaY * 180
      : event.deltaY
  if (Math.abs(rawPx) < 0.5) return
  if (canScrollableChildConsumeWheel(event.target, event.currentTarget, rawPx)) return

  event.preventDefault()

  if (prefersReducedMotion()) {
    const now = Date.now()
    if (now - wheelThrottleAt < 140) return
    wheelThrottleAt = now
    step(rawPx > 0 ? 1 : -1)
    return
  }

  const slotDelta = clamp(rawPx / WHEEL_PX_PER_SLOT, -1.25, 1.25)
  scrubSource = 'wheel'
  isScrubbing.value = true
  isMoving.value = true
  lastDirection.value = slotDelta >= 0 ? 1 : -1

  if (props.items.length === 2) {
    targetPos.value = clamp(targetPos.value + slotDelta, 0, 1)
  } else {
    // 推进目标槽位而非瞬移 currentPos，使离散鼠标滚轮（100~120px/格）同样走连续弹簧过渡
    targetPos.value = clamp(targetPos.value + slotDelta, currentPos.value - 2.5, currentPos.value + 2.5)
  }

  startAnimationLoop()
  clearWheelSnapTimer()
  wheelSnapTimer = setTimeout(() => snapToNearestSlot(), 110)
}

function onTouchStart(event: TouchEvent) {
  if (props.items.length <= 1) return
  const y = event.touches[0]?.clientY
  if (y === undefined) return
  dragStartY = y
  dragLastY = y
  dragLastTs = typeof performance !== 'undefined' ? performance.now() : Date.now()
  dragMoved = false
  dragVelocity = 0
}

function onTouchMove(event: TouchEvent) {
  if (dragStartY === null || props.items.length <= 1) return
  const currentY = event.touches[0]?.clientY
  if (currentY === undefined) return
  if (!dragMoved && Math.abs(currentY - dragStartY) < 6) return
  if (prefersReducedMotion()) {
    dragMoved = true
    dragLastY = currentY
    return
  }
  if (event.cancelable) event.preventDefault()
  dragMoved = true
  applyDragDelta(currentY)
}

function onTouchEnd(event: TouchEvent) {
  if (dragStartY === null || props.items.length <= 1) {
    dragStartY = null
    return
  }
  const endY = event.changedTouches[0]?.clientY ?? dragLastY
  const totalDy = endY - dragStartY
  const wasScrubbing = dragMoved && !prefersReducedMotion() && isScrubbing.value
  dragStartY = null
  dragMoved = false
  if (wasScrubbing) {
    suppressClickUntil = Date.now() + 220
    snapToNearestSlot(dragVelocity)
  } else if (Math.abs(totalDy) >= 28) {
    suppressClickUntil = Date.now() + 220
    step(totalDy < 0 ? 1 : -1)
  }
  dragVelocity = 0
}

function onTouchCancel() {
  const wasScrubbing = isScrubbing.value
  const vel = dragVelocity
  dragStartY = null
  dragMoved = false
  dragVelocity = 0
  if (wasScrubbing) {
    snapToNearestSlot(vel)
  }
}

function onPointerDown(event: PointerEvent) {
  if (props.items.length <= 1) return
  if (event.pointerType !== 'mouse' || event.button !== 0) return
  if (isInteractiveTarget(event.target)) return
  pointerDragging = true
  dragPointerId = event.pointerId
  dragStartY = event.clientY
  dragLastY = event.clientY
  dragLastTs = typeof performance !== 'undefined' ? performance.now() : Date.now()
  dragMoved = false
  dragVelocity = 0
}

function onPointerMove(event: PointerEvent) {
  if (!pointerDragging || event.pointerId !== dragPointerId || dragStartY === null) return
  if (!dragMoved && Math.abs(event.clientY - dragStartY) < 6) return
  if (!dragMoved) {
    dragMoved = true
    if (event.currentTarget instanceof Element && typeof event.currentTarget.setPointerCapture === 'function') {
      try {
        event.currentTarget.setPointerCapture(event.pointerId)
      } catch {
        // JSDOM 等环境无完整 Pointer Capture 支持时忽略
      }
    }
  }
  if (!prefersReducedMotion()) {
    applyDragDelta(event.clientY)
  }
}

function finishPointerDrag(event: PointerEvent, canceled = false) {
  if (!pointerDragging || (dragPointerId !== null && event.pointerId !== dragPointerId)) return
  if (event.currentTarget instanceof Element && typeof event.currentTarget.releasePointerCapture === 'function') {
    try {
      if (typeof event.currentTarget.hasPointerCapture === 'function' && event.currentTarget.hasPointerCapture(event.pointerId)) {
        event.currentTarget.releasePointerCapture(event.pointerId)
      }
    } catch {
      // 忽略释放捕获异常
    }
  }
  const totalDy = dragStartY !== null ? event.clientY - dragStartY : 0
  const wasScrubbing = dragMoved && !prefersReducedMotion() && isScrubbing.value
  const wasMoved = dragMoved
  pointerDragging = false
  dragPointerId = null
  dragStartY = null
  dragMoved = false
  const vel = dragVelocity
  dragVelocity = 0
  if (wasScrubbing) {
    suppressClickUntil = Date.now() + 220
    snapToNearestSlot(vel)
  } else if (!canceled && wasMoved && Math.abs(totalDy) >= 28) {
    suppressClickUntil = Date.now() + 220
    step(totalDy < 0 ? 1 : -1)
  }
}

function onPointerUp(event: PointerEvent) {
  finishPointerDrag(event, false)
}

function onPointerCancel(event: PointerEvent) {
  finishPointerDrag(event, true)
}

const currentBlurPx = computed(() => {
  if (!isMoving.value || prefersReducedMotion()) return 0
  const absVel = Math.abs(velocity.value)
  if (absVel <= 0.08) return 0
  return Math.min(props.maxBlurPx, (absVel - 0.08) * 0.42)
})

function resolveSlotGeometry(
  absRel: number,
  signedRel: number,
  isTwoItemLayout: boolean,
  twoItemYShift: number,
) {
  const height = absRel <= 1
    ? lerp(props.expandedHeight, props.capsuleHeight, absRel)
    : lerp(props.capsuleHeight, Math.max(40, props.capsuleHeight - 4), absRel - 1)

  const borderRadius = absRel <= 1 ? lerp(14, 28, absRel) : 28
  const scale = absRel <= 1 ? lerp(1, 0.935, absRel) : lerp(0.935, 0.86, absRel - 1)

  const d1 = props.expandedHeight / 2 + props.gap + props.capsuleHeight / 2
  const d2 = d1 + props.gap + props.capsuleHeight * 0.72
  let y = 0
  if (isTwoItemLayout) {
    y = lerp(0, d1, absRel) + twoItemYShift
  } else {
    const sign = signedRel >= 0 ? 1 : -1
    y = sign * (absRel <= 1 ? lerp(0, d1, absRel) : lerp(d1, d2, absRel - 1))
  }

  const opacity = absRel <= 1 ? lerp(1, 0.84, absRel) : lerp(0.84, 0, absRel - 1)
  const zIndex = absRel < 0.5 ? 6 : absRel < 1.5 ? 3 : 1
  return { height, borderRadius, scale, y, opacity, zIndex }
}

const renderedSlots = computed<ComputedSlot[]>(() => {
  const items = props.items
  const len = items.length
  if (len === 0) return []

  const reduced = prefersReducedMotion()
  const blurPx = currentBlurPx.value
  const diffToTarget = targetPos.value - currentPos.value

  const buildSlot = (
    key: string,
    realIndex: number,
    signedRel: number,
    absRel: number,
    isTwoItemLayout = false,
    twoItemYShift = 0,
  ): ComputedSlot => {
    const item = items[realIndex]!
    const geo = resolveSlotGeometry(absRel, signedRel, isTwoItemLayout, twoItemYShift)
    const clampedSlot = Math.max(-2, Math.min(2, Math.round(signedRel))) as -2 | -1 | 0 | 1 | 2
    const isActive = realIndex === activeIndex.value && absRel < 0.5

    // 错峰正文显隐：离开 slot 0 时在前 30% 行程快速淡出，进入 slot 0 时待容器展开过半再渐入
    const isLeavingCenter = Math.abs(diffToTarget) > 0.005
      ? (isTwoItemLayout
        ? realIndex !== activeIndex.value
        : signedRel * diffToTarget < 0)
      : false

    let bodyOpacity = 1
    if (reduced) {
      bodyOpacity = realIndex === activeIndex.value && absRel < 0.5 ? 1 : 0
    } else if (isLeavingCenter) {
      bodyOpacity = clamp(1 - absRel / 0.30, 0, 1)
    } else {
      bodyOpacity = clamp((0.46 - absRel) / 0.36, 0, 1)
    }

    const bodyHidden = bodyOpacity <= 0.01
    const bodyOffset = reduced ? 0 : (1 - bodyOpacity) * 6

    const wrapperStyle: Record<string, string | number> = {
      height: `${geo.height.toFixed(1)}px`,
      borderRadius: `${geo.borderRadius.toFixed(1)}px`,
      opacity: Number(geo.opacity.toFixed(3)),
      zIndex: geo.zIndex,
      transform: `translate3d(0, -50%, 0) translate3d(0, ${geo.y.toFixed(1)}px, 0) scale(${geo.scale.toFixed(4)})`,
    }
    if (blurPx > 0.02 && geo.opacity > 0.05 && absRel < 1.65) {
      wrapperStyle.filter = `blur(${blurPx.toFixed(2)}px)`
    }

    const bodyStyle: Record<string, string | number> = {
      opacity: Number(bodyOpacity.toFixed(3)),
      transform: `translate3d(0, ${bodyOffset.toFixed(1)}px, 0)`,
      visibility: bodyHidden ? 'hidden' : 'visible',
      pointerEvents: bodyHidden ? 'none' : 'auto',
    }

    return {
      key,
      item,
      realIndex,
      rel: signedRel,
      distanceFromCenter: absRel,
      slotLabel: clampedSlot,
      isActive,
      wrapperStyle,
      bodyStyle,
      bodyHidden,
    }
  }

  if (len === 1) {
    return [buildSlot(`single-${String(props.itemKey?.(items[0]!, 0) ?? 0)}`, 0, 0, 0)]
  }

  if (len === 2) {
    const t = clamp(currentPos.value, 0, 1)
    const twoShift = -((props.capsuleHeight + props.gap) / 2)
    return [
      buildSlot('two-0', 0, t, t, true, twoShift),
      buildSlot('two-1', 1, 1 - t, 1 - t, true, twoShift),
    ]
  }

  if (len === 3 || len === 4) {
    return items.map((_, idx) => {
      const d = wrapDelta(idx, currentPos.value, len)
      const rel = len === 4 && Math.abs(d + 2) < 0.01 ? 2 : d
      const key = String(props.itemKey?.(items[idx]!, idx) ?? idx)
      return buildSlot(`ring-${key}`, idx, rel, Math.min(2, Math.abs(rel)))
    })
  }

  const center = Math.round(currentPos.value)
  const slots: ComputedSlot[] = []
  for (let k = center - 2; k <= center + 2; k++) {
    const realIndex = ((k % len) + len) % len
    const rel = k - currentPos.value
    slots.push(buildSlot(`slot-${k}`, realIndex, rel, Math.min(2, Math.abs(rel))))
  }
  return slots
})

onBeforeUnmount(stopAnimation)
</script>

<template>
  <section class="cycle-deck" :aria-label="ariaLabel" data-testid="cycle-expand-cards">
    <div v-if="!items.length" class="cycle-deck-empty">
      <slot name="empty">
        <div class="empty-state"><strong>暂无可展示卡片</strong></div>
      </slot>
    </div>

    <template v-else>
      <div
        class="cycle-deck-stage"
        :class="{ 'is-wheel-enabled': enableWheel && items.length > 1, 'is-scrubbing': isScrubbing }"
        :style="{ height: `${stageHeight}px`, '--deck-header-h': `${headerHeight}px` }"
        tabindex="0"
        role="region"
        :aria-label="`${ariaLabel}，当前第 ${activeIndex + 1} 项，共 ${items.length} 项`"
        @keydown="onStageKeydown"
        @wheel="onStageWheel"
        @touchstart.passive="onTouchStart"
        @touchmove="onTouchMove"
        @touchend.passive="onTouchEnd"
        @touchcancel.passive="onTouchCancel"
        @pointerdown="onPointerDown"
        @pointermove="onPointerMove"
        @pointerup="onPointerUp"
        @pointercancel="onPointerCancel"
      >
        <article
          v-for="slot in renderedSlots"
          :key="slot.key"
          class="cycle-card"
          :class="{
            'is-active': slot.isActive,
            'is-capsule': !slot.isActive && slot.distanceFromCenter < 1.5,
            'is-hidden-slot': slot.distanceFromCenter >= 1.5,
            'is-moving': isMoving,
          }"
          :data-slot="slot.slotLabel"
          :data-index="slot.realIndex"
          :style="slot.wrapperStyle"
          @click="onCardClick(slot)"
        >
          <header
            class="cycle-card-header"
            :aria-expanded="items.length > 1 ? slot.isActive : undefined"
          >
            <slot
              name="header"
              :item="slot.item"
              :index="slot.realIndex"
              :is-active="slot.isActive"
              :slot="slot.slotLabel"
            />
          </header>

          <div
            class="cycle-card-body"
            :style="slot.bodyStyle"
            :aria-hidden="slot.bodyHidden ? 'true' : undefined"
          >
            <slot
              name="body"
              :item="slot.item"
              :index="slot.realIndex"
              :is-active="slot.isActive"
            />
          </div>
        </article>
      </div>

      <div v-if="items.length > 1" class="cycle-deck-controls">
        <div class="cycle-deck-nav-buttons">
          <button
            type="button"
            class="button button-outline button-small"
            aria-label="上一张卡片"
            data-testid="cycle-deck-prev"
            @click="step(-1)"
          >
            <ChevronUp :size="15" aria-hidden="true" />
            <span>上一条</span>
          </button>
          <button
            type="button"
            class="button button-outline button-small"
            aria-label="下一张卡片"
            data-testid="cycle-deck-next"
            @click="step(1)"
          >
            <span>下一条</span>
            <ChevronDown :size="15" aria-hidden="true" />
          </button>
          <span v-if="enableWheel" class="cycle-deck-hint">滚轮 / 拖拽 / 方向键循环切换</span>
        </div>

        <div class="cycle-deck-indicators" aria-label="卡片进度指示">
          <span class="cycle-deck-counter" data-testid="cycle-deck-counter" aria-live="polite">
            {{ activeIndex + 1 }} / {{ items.length }}
          </span>
          <div
            v-if="isLongList"
            class="cycle-deck-progress"
            data-testid="cycle-deck-progress"
            aria-hidden="true"
          >
            <span
              class="cycle-deck-progress-fill"
              :style="{ transform: `scaleX(${progressRatio.toFixed(4)})` }"
            ></span>
          </div>
          <div
            class="cycle-deck-dots"
            :class="{ 'is-long-list': isLongList }"
            role="tablist"
            aria-label="切换卡片槽位"
            data-testid="cycle-deck-dots"
          >
            <button
              v-for="dot in visibleIndicatorDots"
              :key="dot.key"
              type="button"
              role="tab"
              class="cycle-deck-dot"
              :class="{
                active: dot.index === activeIndex,
                'is-near-edge': dot.edgeLevel === 1,
                'is-edge': dot.edgeLevel === 2,
              }"
              :aria-selected="dot.index === activeIndex"
              :aria-label="dot.label"
              @click="goToIndex(dot.index)"
            ></button>
          </div>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.cycle-deck {
  display: grid;
  gap: 10px;
  min-width: 0;
}

.cycle-deck-empty {
  min-width: 0;
}

.cycle-deck-stage {
  position: relative;
  width: 100%;
  min-width: 0;
  overflow: hidden;
  outline: none;
  touch-action: pan-x pinch-zoom;
}

@media (prefers-reduced-motion: no-preference) {
  .cycle-deck-stage {
    transition: height 280ms var(--ease-out-expo);
  }
}

.cycle-deck-stage.is-wheel-enabled {
  cursor: grab;
}

.cycle-deck-stage.is-scrubbing {
  cursor: grabbing;
  user-select: none;
}

.cycle-deck-stage:focus-visible {
  border-radius: var(--radius-md);
  box-shadow: var(--focus-ring-soft);
}

.cycle-card {
  position: absolute;
  top: 50%;
  left: 0;
  right: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--surface);
  border: 1px solid var(--border-default);
  box-shadow: var(--shadow-xs);
  transform-origin: center center;
}

.cycle-card.is-moving {
  will-change: transform, opacity;
}

.cycle-card.is-capsule {
  background: var(--surface-soft);
  border-color: var(--border-soft);
  box-shadow: var(--shadow-xs);
  cursor: pointer;
}

.cycle-card.is-capsule:hover {
  border-color: var(--border-focus);
  background: var(--surface);
}

.cycle-card.is-active {
  border-color: var(--border-focus);
  box-shadow: var(--shadow-md);
}

.cycle-card.is-hidden-slot {
  pointer-events: none;
  box-shadow: none;
}

.cycle-card-header {
  flex: none;
  height: var(--deck-header-h, 56px);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 18px;
  min-width: 0;
}

.cycle-card-body {
  flex: 1 1 auto;
  min-height: 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 12px;
  padding: 2px 18px 18px;
  border-top: 1px solid var(--border-soft);
}

.cycle-deck-controls {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
}

.cycle-deck-nav-buttons {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.cycle-deck-hint {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  white-space: nowrap;
}

.cycle-deck-indicators {
  display: inline-flex;
  align-items: center;
  gap: 12px;
}

.cycle-deck-counter {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.cycle-deck-progress {
  width: 64px;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  overflow: hidden;
}

.cycle-deck-progress-fill {
  display: block;
  width: 100%;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--accent);
  transform-origin: left center;
  transition: transform 200ms var(--ease-out-expo);
}

.cycle-deck-dots {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.cycle-deck-dots.is-long-list {
  gap: 5px;
}

.cycle-deck-dot {
  width: 8px;
  height: 8px;
  min-height: 8px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-pill);
  background: var(--border-default);
  cursor: pointer;
  transition: width 180ms var(--ease-out-expo), height 180ms var(--ease-out-expo), opacity 180ms var(--ease-out-expo), background-color 180ms var(--ease-out-expo);
}

.cycle-deck-dot.is-near-edge {
  width: 6px;
  height: 6px;
  min-height: 6px;
  opacity: 0.78;
}

.cycle-deck-dot.is-edge {
  width: 5px;
  height: 5px;
  min-height: 5px;
  opacity: 0.52;
}

.cycle-deck-dot.active {
  width: 20px;
  height: 8px;
  min-height: 8px;
  opacity: 1;
  background: var(--accent);
}

.cycle-deck-dot:focus-visible {
  outline: 2px solid var(--border-focus);
  outline-offset: 2px;
}

@media (max-width: 620px) {
  .cycle-card-header {
    padding: 0 14px;
  }

  .cycle-card-body {
    padding: 2px 14px 14px;
  }

  .cycle-deck-hint {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .cycle-card {
    transition: opacity 140ms ease;
    will-change: auto;
  }

  .cycle-deck-dot,
  .cycle-deck-progress-fill {
    transition: none;
  }
}
</style>
