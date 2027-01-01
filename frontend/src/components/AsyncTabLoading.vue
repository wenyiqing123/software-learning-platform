<script setup lang="ts">
import ContentSkeleton from './ContentSkeleton.vue'
</script>

<template>
  <div class="async-tab-loading" data-testid="async-tab-loading">
    <ContentSkeleton variant="list" :rows="3" :delay-ms="0" label="正在加载工作台模块…" />
  </div>
</template>

<style scoped>
.async-tab-loading {
  min-width: 0;
  padding: 4px 0;
}
</style>
