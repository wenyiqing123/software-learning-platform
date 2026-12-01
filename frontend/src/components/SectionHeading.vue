<script setup lang="ts">
defineProps<{ eyebrow?: string; title: string; description?: string; embedded?: boolean }>()
</script>

<template>
  <header class="section-heading" :class="{ 'is-subheading': embedded }">
    <div class="section-heading-copy">
      <p v-if="eyebrow" class="eyebrow">{{ eyebrow }}</p>
      <component :is="embedded ? 'h2' : 'h1'">{{ title }}</component>
      <p v-if="description" class="section-description">{{ description }}</p>
    </div>
    <slot />
  </header>
</template>

<style scoped>
.section-heading {
  min-width: 0;
}

.section-heading :is(h1, h2) {
  overflow-wrap: anywhere;
}

@media (max-width: 620px) {
  .section-heading-copy {
    flex-basis: 100%;
  }
}
</style>
