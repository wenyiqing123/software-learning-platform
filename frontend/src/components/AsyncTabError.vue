<script setup lang="ts">
import { CircleAlert, RotateCcw } from '@lucide/vue'

function reloadCurrentPage() {
  if (typeof window !== 'undefined') {
    window.location.reload()
  }
}
</script>

<template>
  <section class="async-tab-error" role="alert" data-testid="async-tab-error">
    <CircleAlert :size="20" aria-hidden="true" />
    <strong>模块加载失败</strong>
    <p>当前工作台子模块资源暂时无法加载，请检查网络后重试。</p>
    <button type="button" class="button button-outline button-small" @click="reloadCurrentPage">
      <RotateCcw :size="14" aria-hidden="true" />
      <span>重新加载</span>
    </button>
  </section>
</template>

<style scoped>
.async-tab-error {
  display: grid;
  justify-items: center;
  gap: 10px;
  padding: 36px 24px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  text-align: center;
}

.async-tab-error strong {
  color: var(--text);
  font-size: var(--fs-title-sm);
}

.async-tab-error p {
  margin: 0;
  font-size: var(--fs-small);
}
</style>
