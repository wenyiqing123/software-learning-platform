<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { clampStaggerDelay, useScrollReveal } from '../composables/useScrollReveal'

const props = withDefaults(defineProps<{
  tag?: string
  /** 单步间隔（毫秒），推荐 35~55ms */
  stepMs?: number
  /** 总错峰延迟上限（毫秒），默认 260ms，严禁超过 280ms 造成等待感 */
  maxDelayMs?: number
  duration?: number
  distance?: number
  disabled?: boolean
}>(), {
  tag: 'div',
  stepMs: 45,
  maxDelayMs: 260,
  duration: 360,
  distance: 14,
  disabled: false,
})

const groupRef = ref<HTMLElement | null>(null)
const cappedMaxDelay = Math.min(Math.max(0, props.maxDelayMs), 280)

const { isVisible, isSettled } = useScrollReveal(groupRef, {
  delay: cappedMaxDelay,
  duration: props.duration,
  distance: props.distance,
  once: true,
  disabled: props.disabled,
})

let mutationObserver: MutationObserver | null = null

function syncChildDelays() {
  const el = groupRef.value
  if (!el) return
  const children = Array.from(el.children) as HTMLElement[]
  children.forEach((child, idx) => {
    const delay = clampStaggerDelay(idx, props.stepMs, cappedMaxDelay)
    child.style.setProperty('--stagger-delay', `${delay}ms`)
  })
}

onMounted(() => {
  syncChildDelays()
  if (typeof MutationObserver !== 'undefined' && groupRef.value) {
    mutationObserver = new MutationObserver(() => syncChildDelays())
    mutationObserver.observe(groupRef.value, { childList: true })
  }
})

onBeforeUnmount(() => {
  mutationObserver?.disconnect()
  mutationObserver = null
})

const stateClasses = computed(() => ({
  'stagger-pending': !isVisible.value,
  'stagger-animating': !isSettled.value,
  'stagger-visible': isVisible.value,
  'stagger-settled': isSettled.value,
}))

const styleVars = computed(() => ({
  '--reveal-duration': `${props.duration}ms`,
  '--reveal-distance': `${props.distance}px`,
}))
</script>

<template>
  <component :is="tag" ref="groupRef" class="stagger-group" :class="stateClasses" :style="styleVars">
    <slot />
  </component>
</template>
