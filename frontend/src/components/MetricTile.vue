<script setup lang="ts">
defineProps<{ label: string; value: string | number; detail: string; tone?: 'green' | 'orange' | 'blue' }>()
</script>

<template>
  <article class="metric-tile" :class="tone || 'green'">
    <p>{{ label }}</p>
    <strong><slot name="value">{{ value }}</slot></strong>
    <span>{{ detail }}</span>
  </article>
</template>

<style scoped>
.metric-tile {
  min-width: 0;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 620px) {
  .metric-tile {
    padding: var(--card-padding);
  }
}
</style>
