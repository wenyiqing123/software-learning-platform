<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, type CSSProperties } from 'vue'

type RevealPhase = 'blurred' | 'revealing' | 'settled'

const props = withDefaults(defineProps<{
  /** 内容是否就绪并触发清晰入场 */
  active?: boolean
  /** 外部渲染序号：当 active 为 true 且该值变化时重新执行模糊转清晰 */
  revealKey?: string | number
  /** 初始模糊半径（px） */
  blurPx?: number
  /** 清晰转场时长（ms） */
  durationMs?: number
  /** 错峰延迟（ms） */
  delayMs?: number
  /** 初始透明度（配合模糊克制显影） */
  initialOpacity?: number
  /** 渲染标签 */
  tag?: string
  /** 边缘溢散裁剪模式 */
  clipMode?: 'always' | 'animating' | 'none'
}>(), {
  active: true,
  revealKey: 0,
  blurPx: 14,
  durationMs: 700,
  delayMs: 0,
  initialOpacity: 0.18,
  tag: 'div',
  clipMode: 'animating',
})

const emit = defineEmits<{
  settled: []
}>()

const rootRef = ref<HTMLElement | null>(null)
let raf1: number | null = null
let raf2: number | null = null
let fallbackTimer: ReturnType<typeof setTimeout> | null = null
let settleTimer: ReturnType<typeof setTimeout> | null = null

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function resolveInitialPhase(): RevealPhase {
  if (prefersReducedMotion() || props.durationMs <= 0) return 'settled'
  return 'blurred'
}

const phase = ref<RevealPhase>(resolveInitialPhase())

function clearTimers(): void {
  if (raf1 !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(raf1)
  }
  if (raf2 !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(raf2)
  }
  raf1 = null
  raf2 = null
  if (fallbackTimer !== null) {
    clearTimeout(fallbackTimer)
    fallbackTimer = null
  }
  if (settleTimer !== null) {
    clearTimeout(settleTimer)
    settleTimer = null
  }
}

function settle(): void {
  clearTimers()
  if (phase.value !== 'settled') {
    phase.value = 'settled'
    emit('settled')
  }
}

function triggerReveal(): void {
  clearTimers()

  if (!props.active) {
    phase.value = prefersReducedMotion() || props.durationMs <= 0 ? 'settled' : 'blurred'
    return
  }

  if (prefersReducedMotion() || props.durationMs <= 0 || props.blurPx <= 0) {
    phase.value = 'settled'
    emit('settled')
    return
  }

  phase.value = 'blurred'

  const enterRevealing = () => {
    phase.value = 'revealing'
    settleTimer = setTimeout(settle, Math.max(0, props.durationMs) + Math.max(0, props.delayMs) + 48)
  }

  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    raf1 = window.requestAnimationFrame(() => {
      raf1 = null
      raf2 = window.requestAnimationFrame(() => {
        raf2 = null
        enterRevealing()
      })
    })
  } else {
    fallbackTimer = setTimeout(() => {
      fallbackTimer = null
      enterRevealing()
    }, 16)
  }
}

function onTransitionEnd(event: TransitionEvent): void {
  if (phase.value !== 'revealing') return
  if (event.target !== rootRef.value) return
  if (event.propertyName === 'filter') {
    settle()
  }
}

const revealStyle = computed<CSSProperties>(() => {
  if (phase.value === 'settled') {
    return {}
  }

  if (phase.value === 'blurred') {
    return {
      filter: `blur(${Math.max(0, props.blurPx)}px)`,
      opacity: String(props.initialOpacity),
      willChange: 'filter, opacity',
      transition: 'none',
    }
  }

  const duration = Math.max(0, props.durationMs)
  const delay = Math.max(0, props.delayMs)
  const opacityDuration = Math.max(120, Math.round(duration * 0.6))

  return {
    filter: 'blur(0px)',
    opacity: '1',
    willChange: 'filter, opacity',
    transition: `filter ${duration}ms cubic-bezier(0.22, 1, 0.36, 1) ${delay}ms, opacity ${opacityDuration}ms cubic-bezier(0.22, 1, 0.36, 1) ${delay}ms`,
  }
})

watch(
  [() => props.active, () => props.revealKey],
  () => {
    triggerReveal()
  },
  { flush: 'sync' },
)

onMounted(() => {
  if (props.active) {
    triggerReveal()
  }
})

onBeforeUnmount(clearTimers)
</script>

<template>
  <component
    :is="tag"
    ref="rootRef"
    class="blur-reveal"
    :class="{
      'is-clip-always': clipMode === 'always',
      'is-clip-animating': clipMode === 'animating' && phase !== 'settled',
    }"
    :data-blur-phase="phase"
    :style="revealStyle"
    @transitionend="onTransitionEnd"
  >
    <slot />
  </component>
</template>

<style scoped>
.blur-reveal {
  min-width: 0;
}

.blur-reveal.is-clip-always,
.blur-reveal.is-clip-animating {
  overflow: hidden;
}

@media (prefers-reduced-motion: reduce) {
  .blur-reveal {
    filter: none;
    opacity: 1;
    transition: none;
    will-change: auto;
  }
}
</style>
