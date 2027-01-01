<script setup lang="ts">
import { computed, ref } from 'vue'
import { Keyboard, X } from '@lucide/vue'
import { getShortcutGroups } from '../domain/shortcuts'
import KbdBadge from './KbdBadge.vue'
import SpringModal from './SpringModal.vue'

const props = withDefaults(
  defineProps<{
    open: boolean
    role?: string
  }>(),
  {
    role: 'STUDENT',
  },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
}>()

const closeBtnRef = ref<HTMLButtonElement | null>(null)
const groups = computed(() => getShortcutGroups(props.role))

function closeModal() {
  emit('update:open', false)
}
</script>

<template>
  <SpringModal
    :open="open"
    :z-index="2050"
    backdrop-test-id="shortcuts-help-backdrop"
    :initial-focus="() => closeBtnRef"
    @close="closeModal"
  >
    <section
      class="shortcuts-card"
      role="dialog"
      aria-modal="true"
      aria-label="全局快捷键速查"
      data-testid="shortcuts-help-dialog"
    >
        <header class="shortcuts-head">
          <div class="shortcuts-title">
            <span class="shortcuts-icon" aria-hidden="true">
              <Keyboard :size="17" />
            </span>
            <div>
              <h2>快捷键速查</h2>
              <p>在非输入焦点下按 <KbdBadge :keys="['?']" /> 随时唤起或关闭</p>
            </div>
          </div>
          <button
            ref="closeBtnRef"
            type="button"
            class="shortcuts-close"
            aria-label="关闭快捷键速查弹窗"
            data-testid="shortcuts-help-close"
            @click="closeModal"
          >
            <X :size="16" />
          </button>
        </header>

        <div class="shortcuts-body">
          <section v-for="group in groups" :key="group.id" class="shortcuts-group">
            <h3>{{ group.title }}</h3>
            <ul class="shortcuts-list">
              <li v-for="(item, idx) in group.items" :key="`${group.id}-${idx}`" class="shortcuts-row">
                <span class="shortcuts-desc">{{ item.label }}</span>
                <KbdBadge :keys="item.keys" :separator="item.separator" />
              </li>
            </ul>
          </section>
        </div>
      </section>
  </SpringModal>
</template>

<style scoped>
.shortcuts-card {
  width: min(620px, 100%);
  min-width: 0;
  max-height: min(82dvh, 660px);
  display: flex;
  flex-direction: column;
  background: var(--surface);
  color: var(--text);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.shortcuts-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px;
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-soft);
}

.shortcuts-title {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.shortcuts-title h2 {
  margin: 0;
  font-size: var(--fs-title-sm);
  line-height: 1.35;
  overflow-wrap: anywhere;
}

.shortcuts-title p {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin: 3px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.shortcuts-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: var(--radius-sm);
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.shortcuts-close {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  flex: none;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.shortcuts-close:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
}

.shortcuts-body {
  display: grid;
  gap: 12px;
  padding: 16px 20px 20px;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.shortcuts-group {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.shortcuts-group h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 650;
}

.shortcuts-list {
  display: grid;
  gap: 8px;
  padding: 0;
  margin: 0;
  list-style: none;
}

.shortcuts-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.shortcuts-row:first-child {
  padding-top: 0;
  border-top: 0;
}

.shortcuts-desc {
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

@media (max-width: 620px) {
  .shortcuts-head,
  .shortcuts-body {
    padding: var(--card-padding);
  }
}
</style>
