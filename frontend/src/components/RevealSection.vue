<script setup lang="ts">
import { computed, ref } from 'vue'
import { clampStaggerDelay, useScrollReveal } from '../composables/useScrollReveal'

const props = withDefaults(defineProps<{
  /** 外层语义标签，默认 div */
  tag?: string
  /** 错峰序号（传入后自动按 stepMs 计算且上限 ≤ 280ms） */
  index?: number
  /** 直接指定延迟（毫秒） */
  delay?: number
  /** 动画时长（毫秒） */
  duration?: number
  /** 由下向上位移像素 */
  distance?: number
  /** 是否仅首次进场生效 */
  once?: boolean
  /** 是否禁用动效直接可见 */
  disabled?: boolean
}>(), {
  tag: 'div',
  index: undefined,
  delay: 0,
  duration: 380,
  distance: 14,
  once: true,
  disabled: false,
})

const hostRef = ref<HTMLElement | null>(null)
const resolvedDelay = computed(() => (
  props.index !== undefined
    ? clampStaggerDelay(props.index)
    : Math.min(Math.max(0, props.delay), 280)
))

const { isVisible, isSettled } = useScrollReveal(hostRef, {
  delay: resolvedDelay.value,
  duration: props.duration,
  distance: props.distance,
  once: props.once,
  disabled: props.disabled,
})

const stateClasses = computed(() => ({
  'reveal-pending': !isVisible.value,
  'reveal-animating': !isSettled.value,
  'reveal-visible': isVisible.value,
  'reveal-settled': isSettled.value,
}))

const styleVars = computed(() => ({
  '--reveal-delay': `${resolvedDelay.value}ms`,
  '--reveal-duration': `${props.duration}ms`,
  '--reveal-distance': `${props.distance}px`,
}))
</script>

<template>
  <component :is="tag" ref="hostRef" class="reveal-section" :class="stateClasses" :style="styleVars">
    <slot />
  </component>
</template>

<style scoped>
.reveal-section {
  min-width: 0;
}
</style>
