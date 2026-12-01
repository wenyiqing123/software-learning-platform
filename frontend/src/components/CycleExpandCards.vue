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
const lastDirection = ref<1 | -1>(1)

let rafId: number | null = null
let lastTs = 0
let lastWheelAt = 0
let touchStartY: number | null = null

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

function stopAnimation() {
  if (rafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(rafId)
  }
  rafId = null
  lastTs = 0
  isMoving.value = false
  velocity.value = 0
}

const activeIndex = computed(() => normalizeIndex(targetPos.value, props.items.length))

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
      stopAnimation()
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
  lastDirection.value = delta
  if (len === 2) {
    targetPos.value = activeIndex.value === 0 ? 1 : 0
  } else {
    targetPos.value += delta
  }
  const nextActive = normalizeIndex(targetPos.value, len)
  emit('update:modelValue', nextActive)
  const targetItem = props.items[nextActive]
  if (targetItem !== undefined) emit('change', nextActive, targetItem)
  startAnimationLoop()
}

function goToIndex(nextRaw: number) {
  const len = props.items.length
  if (len <= 1) return
  const next = normalizeIndex(nextRaw, len)
  if (next === activeIndex.value) return
  if (len === 2) {
    lastDirection.value = next > activeIndex.value ? 1 : -1
    targetPos.value = next
  } else {
    const delta = wrapDelta(next, activeIndex.value, len)
    const dir: 1 | -1 = delta >= 0 ? 1 : -1
    lastDirection.value = dir
    targetPos.value += delta
  }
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
  () => props.items.length,
  (len) => {
    stopAnimation()
    const safe = normalizeIndex(props.modelValue ?? 0, len)
    currentPos.value = safe
    targetPos.value = safe
  },
)

function onCardClick(slot: ComputedSlot) {
  if (props.items.length <= 1 || slot.isActive) return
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

function onStageWheel(event: WheelEvent) {
  if (!props.enableWheel || props.items.length <= 1) return
  if (Math.abs(event.deltaY) < 12) return
  const now = Date.now()
  if (now - lastWheelAt < 180) return
  lastWheelAt = now
  event.preventDefault()
  step(event.deltaY > 0 ? 1 : -1)
}

function onTouchStart(event: TouchEvent) {
  if (props.items.length <= 1) return
  touchStartY = event.touches[0]?.clientY ?? null
}

function onTouchEnd(event: TouchEvent) {
  if (touchStartY === null || props.items.length <= 1) return
  const endY = event.changedTouches[0]?.clientY ?? touchStartY
  const dy = endY - touchStartY
  touchStartY = null
  if (Math.abs(dy) >= 28) {
    step(dy < 0 ? 1 : -1)
  }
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
  const scale = absRel <= 1 ? lerp(1, 0.94, absRel) : lerp(0.94, 0.88, absRel - 1)

  const d1 = props.expandedHeight / 2 + props.gap + props.capsuleHeight / 2
  const d2 = d1 + props.gap + props.capsuleHeight * 0.72
  let y = 0
  if (isTwoItemLayout) {
    y = lerp(0, d1, absRel) + twoItemYShift
  } else {
    const sign = signedRel >= 0 ? 1 : -1
    y = sign * (absRel <= 1 ? lerp(0, d1, absRel) : lerp(d1, d2, absRel - 1))
  }

  const opacity = absRel <= 1 ? lerp(1, 0.86, absRel) : lerp(0.86, 0, absRel - 1)
  const zIndex = absRel < 0.5 ? 5 : absRel < 1.5 ? 2 : 1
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
        :style="{ height: `${stageHeight}px`, '--deck-header-h': `${headerHeight}px` }"
        tabindex="0"
        role="region"
        :aria-label="`${ariaLabel}，当前第 ${activeIndex + 1} 项，共 ${items.length} 项`"
        @keydown="onStageKeydown"
        @wheel="onStageWheel"
        @touchstart.passive="onTouchStart"
        @touchend.passive="onTouchEnd"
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
        </div>

        <div class="cycle-deck-indicators" aria-label="卡片进度指示">
          <span class="cycle-deck-counter" aria-live="polite">
            {{ activeIndex + 1 }} / {{ items.length }}
          </span>
          <div class="cycle-deck-dots" role="tablist" aria-label="切换卡片槽位">
            <button
              v-for="(entry, idx) in items"
              :key="String(itemKey?.(entry, idx) ?? idx)"
              type="button"
              role="tab"
              class="cycle-deck-dot"
              :class="{ active: idx === activeIndex }"
              :aria-selected="idx === activeIndex"
              :aria-label="`切换到第 ${idx + 1} 张卡片`"
              @click="goToIndex(idx)"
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
  cursor: pointer;
}

.cycle-card.is-capsule:hover {
  border-color: var(--border-focus);
  background: var(--surface);
}

.cycle-card.is-active {
  border-color: var(--border-focus);
  box-shadow: var(--shadow-sm);
}

.cycle-card.is-hidden-slot {
  pointer-events: none;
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
  gap: 8px;
}

.cycle-deck-indicators {
  display: inline-flex;
  align-items: center;
  gap: 12px;
}

.cycle-deck-counter {
  color: var(--text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.cycle-deck-dots {
  display: inline-flex;
  align-items: center;
  gap: 6px;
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
  transition: width 180ms var(--ease-out-expo), background-color 180ms var(--ease-out-expo);
}

.cycle-deck-dot.active {
  width: 20px;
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
}

@media (prefers-reduced-motion: reduce) {
  .cycle-card {
    transition: opacity 140ms ease;
    will-change: auto;
  }

  .cycle-deck-dot {
    transition: none;
  }
}
</style>
