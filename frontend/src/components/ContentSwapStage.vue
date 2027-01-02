<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'

type SwapKeyValue = string | number | boolean | null | undefined

const props = withDefaults(defineProps<{
  /** 主切换键（Tab、视图模式、筛选条件、分页、子步骤等离散切换） */
  swapKey: SwapKeyValue
  /** 可选轻量过滤键（如搜索关键词导致的结果集签名变化） */
  filterKey?: SwapKeyValue
  /** 有序状态列表，用于自动计算横向切换方向 (+1 / -1) */
  order?: ReadonlyArray<string | number | boolean>
  /** 显式指定切换方向，未传时依据 order 或数值大小自动推导 */
  direction?: 1 | -1
  /**
   * 过渡风格：
   * - default：方向微移 + 轻微上浮聚焦缩放（通用内容区）
   * - slide：纯方向微移 + 淡入，不加 scale（适合含图谱画布/ECharts/定高弹窗 Tab）
   * - rise：由下向上渐显（适合翻页、筛选刷新与列表替换）
   */
  variant?: 'default' | 'slide' | 'rise'
  /** 禁用切换动画（例如打印态、首屏冷加载中或流式输出期间） */
  disabled?: boolean
  /** 开启 overflow: clip 防位移动画在滚动容器内挤出临时滚动条 */
  clip?: boolean
  /** 容器语义标签名 */
  tag?: string
}>(), {
  filterKey: undefined,
  order: undefined,
  direction: undefined,
  variant: 'default',
  disabled: false,
  clip: true,
  tag: 'div',
})

type Phase = 'idle' | 'a' | 'b'
type Mode = 'swap' | 'filter'

const phase = ref<Phase>('idle')
const mode = ref<Mode>('swap')
const dir = ref<1 | -1>(1)

let toggle: 'a' | 'b' = 'b'
let settleTimer: ReturnType<typeof setTimeout> | null = null
let swappedInCurrentMicrotask = false

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function clearTransition() {
  if (settleTimer !== null) {
    clearTimeout(settleTimer)
    settleTimer = null
  }
  phase.value = 'idle'
}

function resolveDirection(next: SwapKeyValue, prev: SwapKeyValue): 1 | -1 {
  if (props.direction === 1 || props.direction === -1) return props.direction
  if (props.order && props.order.length > 0 && next !== null && next !== undefined && prev !== null && prev !== undefined) {
    const nextIdx = props.order.indexOf(next)
    const prevIdx = props.order.indexOf(prev)
    if (nextIdx !== -1 && prevIdx !== -1 && nextIdx !== prevIdx) {
      return nextIdx > prevIdx ? 1 : -1
    }
  }
  if (typeof next === 'number' && typeof prev === 'number' && Number.isFinite(next) && Number.isFinite(prev) && next !== prev) {
    return next > prev ? 1 : -1
  }
  return 1
}

function trigger(nextMode: Mode, nextDir: 1 | -1) {
  if (props.disabled || prefersReducedMotion()) {
    clearTransition()
    return
  }
  toggle = toggle === 'a' ? 'b' : 'a'
  mode.value = nextMode
  dir.value = nextDir
  phase.value = toggle
  if (settleTimer !== null) clearTimeout(settleTimer)
  const settleMs = nextMode === 'swap' ? 380 : 210
  settleTimer = setTimeout(() => {
    phase.value = 'idle'
    settleTimer = null
  }, settleMs)
}

watch(
  () => props.swapKey,
  (next, prev) => {
    if (next === prev) return
    swappedInCurrentMicrotask = true
    queueMicrotask(() => {
      swappedInCurrentMicrotask = false
    })
    trigger('swap', resolveDirection(next, prev))
  },
)

watch(
  () => props.filterKey,
  (next, prev) => {
    if (next === prev || swappedInCurrentMicrotask) return
    trigger('filter', 1)
  },
)

watch(
  () => props.disabled,
  (isDisabled) => {
    if (isDisabled) clearTransition()
  },
)

onBeforeUnmount(clearTransition)

const bodyClasses = computed(() => {
  if (phase.value === 'idle') return {}
  if (mode.value === 'filter') {
    return {
      'is-filter-a': phase.value === 'a',
      'is-filter-b': phase.value === 'b',
    }
  }
  if (props.variant === 'slide') {
    return {
      'is-slide-a': phase.value === 'a',
      'is-slide-b': phase.value === 'b',
    }
  }
  if (props.variant === 'rise') {
    return {
      'is-rise-a': phase.value === 'a',
      'is-rise-b': phase.value === 'b',
    }
  }
  return {
    'is-swap-a': phase.value === 'a',
    'is-swap-b': phase.value === 'b',
  }
})

const bodyStyle = computed<Record<string, string> | undefined>(() => (
  phase.value === 'idle' ? undefined : { '--content-swap-dir': String(dir.value) }
))
</script>

<template>
  <component
    :is="tag"
    class="content-swap-stage"
    :class="{ 'is-clipped': clip }"
    :data-swap-phase="phase"
    :data-swap-mode="mode"
    :data-swap-variant="variant"
    :data-swap-dir="dir"
  >
    <div
      class="content-swap-body"
      :class="bodyClasses"
      :style="bodyStyle"
    >
      <slot />
    </div>
  </component>
</template>

<style scoped>
.content-swap-stage {
  min-width: 0;
}

.content-swap-stage.is-clipped {
  padding: 8px 6px;
  margin: -8px -6px;
  overflow: clip;
}

.content-swap-body {
  min-width: 0;
}

@media (prefers-reduced-motion: no-preference) {
  .content-swap-body.is-swap-a {
    animation: content-swap-enter-a 300ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-swap-b {
    animation: content-swap-enter-b 300ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-slide-a {
    animation: content-slide-enter-a 280ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-slide-b {
    animation: content-slide-enter-b 280ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-rise-a {
    animation: content-rise-enter-a 300ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-rise-b {
    animation: content-rise-enter-b 300ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-filter-a {
    animation: content-filter-enter-a 160ms var(--ease-out-expo) backwards;
  }

  .content-swap-body.is-filter-b {
    animation: content-filter-enter-b 160ms var(--ease-out-expo) backwards;
  }
}

@keyframes content-swap-enter-a {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--content-swap-dir, 1) * 10px), 8px, 0) scale(0.992);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes content-swap-enter-b {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--content-swap-dir, 1) * 10px), 8px, 0) scale(0.992);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes content-slide-enter-a {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--content-swap-dir, 1) * 14px), 0, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes content-slide-enter-b {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--content-swap-dir, 1) * 14px), 0, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes content-rise-enter-a {
  from {
    opacity: 0;
    transform: translate3d(0, 12px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes content-rise-enter-b {
  from {
    opacity: 0;
    transform: translate3d(0, 12px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes content-filter-enter-a {
  from {
    opacity: 0.48;
    transform: translate3d(0, 5px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes content-filter-enter-b {
  from {
    opacity: 0.48;
    transform: translate3d(0, 5px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@media print {
  .content-swap-stage.is-clipped {
    padding: 0;
    margin: 0;
    overflow: visible;
  }

  .content-swap-body {
    animation: none;
  }
}
</style>
