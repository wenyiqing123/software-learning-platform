<script setup lang="ts">
import { computed } from 'vue'

export type ShimmerShape = 'line' | 'title' | 'pill' | 'circle' | 'rect' | 'card' | 'chart'

const props = withDefaults(defineProps<{
  shape?: ShimmerShape
  width?: string
  height?: string
  radius?: string
}>(), {
  shape: 'line',
  width: '',
  height: '',
  radius: '',
})

const customStyle = computed(() => {
  const style: Record<string, string> = {}
  if (props.width) style.width = props.width
  if (props.height) style.height = props.height
  if (props.radius) style.borderRadius = props.radius
  return style
})
</script>

<template>
  <span
    class="shimmer-skeleton shimmer-surface"
    :class="`is-${shape}`"
    :style="customStyle"
    aria-hidden="true"
  ></span>
</template>

<style scoped>
.shimmer-skeleton {
  display: block;
  min-width: 0;
  border-radius: var(--radius-xs);
}

.shimmer-skeleton.is-line {
  width: 100%;
  height: 13px;
}

.shimmer-skeleton.is-title {
  width: 64%;
  height: 18px;
}

.shimmer-skeleton.is-pill {
  width: 84px;
  height: 24px;
  border-radius: var(--radius-pill);
}

.shimmer-skeleton.is-circle {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  flex: none;
}

.shimmer-skeleton.is-rect {
  width: 100%;
  height: 40px;
}

.shimmer-skeleton.is-card {
  width: 100%;
  height: 112px;
  border-radius: var(--radius-md);
}

.shimmer-skeleton.is-chart {
  width: 100%;
  height: 252px;
  border-radius: var(--radius-md);
}
</style>
