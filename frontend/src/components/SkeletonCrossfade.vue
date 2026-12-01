<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useDelayedLoading } from '../composables/useDelayedLoading'

const props = withDefaults(defineProps<{
  /** 当前请求是否处于加载态 */
  loading: boolean
  /** 真实内容是否就绪并可安全渲染 */
  hasContent?: boolean
  /** 延迟显现骨架屏阈值（毫秒），设为 0 时同步挂载以适配即时加载视图 */
  delayMs?: number
  /** 骨架显现后的最短停留时间（毫秒） */
  minDisplayMs?: number
  /** 交叉淡入淡出时长（毫秒） */
  crossfadeMs?: number
  /** 冷加载 < delayMs 窗口期间的最小占位高度 */
  minHeight?: string
  /** 加载无障碍提示文案 */
  label?: string
}>(), {
  hasContent: true,
  delayMs: 150,
  minDisplayMs: 220,
  crossfadeMs: 240,
  minHeight: '',
  label: '正在加载内容…',
})

const effectiveMinDisplay = computed(() => (props.delayMs > 0 ? props.minDisplayMs : 0))
const { showLoading } = useDelayedLoading(() => Boolean(props.loading), {
  delayMs: props.delayMs,
  minDisplayMs: effectiveMinDisplay.value,
})

const shouldRenderSkeleton = computed(() => (
  props.delayMs <= 0 ? Boolean(props.loading) : showLoading.value
))

const skeletonMounted = ref(shouldRenderSkeleton.value)
const skeletonExiting = ref(false)
const contentEntering = ref(false)

let exitTimer: ReturnType<typeof setTimeout> | null = null
let rafId: number | null = null

function clearTransitionTimers() {
  if (exitTimer !== null) {
    clearTimeout(exitTimer)
    exitTimer = null
  }
  if (rafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
}

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

watch(
  [shouldRenderSkeleton, () => Boolean(props.hasContent), () => Boolean(props.loading)],
  ([showSkel, ready, rawLoading]) => {
    clearTransitionTimers()
    if (showSkel) {
      skeletonMounted.value = true
      skeletonExiting.value = false
      contentEntering.value = false
      return
    }

    if (!rawLoading && skeletonMounted.value && ready) {
      if (prefersReducedMotion() || props.crossfadeMs <= 0) {
        skeletonMounted.value = false
        skeletonExiting.value = false
        contentEntering.value = false
        return
      }

      skeletonExiting.value = true
      contentEntering.value = true
      const finishFade = () => {
        contentEntering.value = false
        rafId = null
      }
      if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
        rafId = window.requestAnimationFrame(finishFade)
      } else {
        contentEntering.value = false
      }
      exitTimer = setTimeout(() => {
        exitTimer = null
        skeletonMounted.value = false
        skeletonExiting.value = false
      }, props.crossfadeMs + 24)
      return
    }

    if (!rawLoading && skeletonMounted.value && !ready) {
      skeletonMounted.value = false
      skeletonExiting.value = false
      contentEntering.value = false
      return
    }

    if (!rawLoading && !skeletonMounted.value) {
      skeletonExiting.value = false
      contentEntering.value = false
    }
  },
  { flush: 'sync' },
)

onBeforeUnmount(clearTransitionTimers)

const containerStyle = computed(() => {
  const style: Record<string, string> = {
    '--crossfade-ms': `${Math.max(0, props.crossfadeMs)}ms`,
  }
  if (props.minHeight && !props.hasContent) {
    style.minHeight = props.minHeight
  }
  return style
})
</script>

<template>
  <div class="skeleton-crossfade" :style="containerStyle">
    <div
      v-if="hasContent"
      class="skeleton-crossfade-layer skeleton-crossfade-content"
      :class="{ 'is-entering': contentEntering }"
    >
      <slot />
    </div>

    <div
      v-else-if="loading && !skeletonMounted"
      class="skeleton-crossfade-layer feedback-state-placeholder"
      :style="minHeight ? { minHeight } : undefined"
      role="status"
      aria-busy="true"
      :aria-label="label"
    ></div>

    <div
      v-if="skeletonMounted"
      class="skeleton-crossfade-layer skeleton-crossfade-skeleton"
      :class="{ 'is-exiting': skeletonExiting }"
    >
      <slot name="skeleton" :exiting="skeletonExiting" />
    </div>
  </div>
</template>
