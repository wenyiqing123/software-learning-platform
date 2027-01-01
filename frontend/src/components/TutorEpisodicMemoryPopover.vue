<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Brain, CheckCircle2, Sparkles, Trash2, X } from '@lucide/vue'
import type { EpisodicMemorySnapshot, EpisodicMisconceptionEntry } from '../api/types'

const props = withDefaults(defineProps<{
  snapshot: EpisodicMemorySnapshot
  busy?: boolean
}>(), {
  busy: false,
})

const emit = defineEmits<{
  'open-ledger': []
  'remove-entry': [entryId: string]
  'clear-all': []
  'prefill-practice': [prompt: string]
}>()

const open = ref(false)
const rootRef = ref<HTMLElement | null>(null)

const activeCount = computed(() => props.snapshot?.activeEntries?.length ?? 0)
const graduatedCount = computed(() => props.snapshot?.totalGraduatedCount ?? 0)
const resolvedHistory = computed(() => props.snapshot?.resolvedHistory ?? [])

function togglePanel() {
  open.value = !open.value
  if (open.value) {
    emit('open-ledger')
  }
}

function closePanel() {
  open.value = false
}

function handlePrefill(entry: EpisodicMisconceptionEntry) {
  const prompt = `我想重新辨析「${entry.subject}」与「${entry.object}」之间的「${entry.predicate}」关系，请帮我核对准确方向与适用条件。`
  emit('prefill-practice', prompt)
  open.value = false
}

function handleDocumentPointerDown(event: MouseEvent) {
  if (!open.value) return
  const el = rootRef.value
  if (el && event.target instanceof Node && !el.contains(event.target)) {
    open.value = false
  }
}

function handleKeydown(event: KeyboardEvent) {
  if (open.value && event.key === 'Escape') {
    event.stopPropagation()
    open.value = false
  }
}

defineExpose({
  closePanel,
})

onMounted(() => {
  document.addEventListener('mousedown', handleDocumentPointerDown)
  document.addEventListener('keydown', handleKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', handleDocumentPointerDown)
  document.removeEventListener('keydown', handleKeydown)
})
</script>

<template>
  <div ref="rootRef" class="tutor-memory-wrap">
    <button
      type="button"
      class="tutor-memory-trigger"
      :class="{ 'is-active': open || activeCount > 0 }"
      :aria-expanded="open"
      aria-haspopup="dialog"
      title="查看与管理跨会话易混概念记忆（透明可控）"
      data-testid="tutor-memory-trigger"
      @click="togglePanel"
    >
      <Brain :size="14" aria-hidden="true" />
      <span class="tutor-memory-btn-label">易混记忆</span>
      <em
        v-if="activeCount > 0"
        class="tutor-memory-count"
        data-testid="tutor-memory-badge"
      >{{ activeCount }}</em>
    </button>

    <section
      v-if="open"
      class="tutor-memory-panel"
      role="dialog"
      aria-label="跨会话易混概念透明记忆账本"
      data-testid="tutor-memory-panel"
    >
      <header class="tutor-memory-head">
        <div>
          <strong class="tutor-memory-title">跨会话易混概念记忆</strong>
          <p class="tutor-memory-sub">仅保存结构化三元组关系（满 2 次自主验证自动毕业，支持随时遗忘）</p>
        </div>
        <button
          type="button"
          class="tutor-memory-close"
          aria-label="关闭易混记忆面板"
          @click="closePanel"
        >
          <X :size="14" aria-hidden="true" />
        </button>
      </header>

      <div class="tutor-memory-stats">
        <span class="tutor-memory-stat-pill">
          待巩固 <strong>{{ activeCount }} / 6</strong> 项
        </span>
        <span class="tutor-memory-stat-pill is-graduated">
          <CheckCircle2 :size="13" aria-hidden="true" />
          <span>累计自动毕业 {{ graduatedCount }} 项</span>
        </span>
      </div>

      <ul v-if="activeCount > 0" class="tutor-memory-list">
        <li
          v-for="item in snapshot.activeEntries"
          :key="item.entryId"
          class="tutor-memory-item"
          :data-testid="`tutor-memory-item-${item.entryId}`"
        >
          <div class="tutor-memory-item-top">
            <span class="tutor-memory-source">{{ item.sourceLabel }}</span>
            <span v-if="item.evolutionStatus === 'RELAPSED'" class="tutor-memory-relapse">复发 {{ item.relapseCount || 1 }} 次</span>
            <span v-if="(item.linkedEntryIds?.length ?? 0) > 0" class="tutor-memory-link-tag">关联 {{ item.linkedEntryIds?.length }} 项</span>
            <span class="tutor-memory-progress">
              {{ item.verifiedCount }} / {{ item.targetVerifyCount }} 次验证
            </span>
          </div>
          <p class="tutor-memory-triple">
            {{ item.subject }} → {{ item.predicate }} → {{ item.object }}
          </p>
          <div class="tutor-memory-item-actions">
            <button
              type="button"
              class="tutor-memory-link-btn"
              :disabled="busy"
              :data-testid="`tutor-memory-ask-${item.entryId}`"
              @click="handlePrefill(item)"
            >
              <Sparkles :size="12" aria-hidden="true" />
              <span>针对性辨析</span>
            </button>
            <button
              type="button"
              class="tutor-memory-del-btn"
              :disabled="busy"
              :aria-label="`移除易混记忆 ${item.subject}`"
              :data-testid="`tutor-memory-remove-${item.entryId}`"
              @click="emit('remove-entry', item.entryId)"
            >
              <Trash2 :size="12" aria-hidden="true" />
              <span>移除</span>
            </button>
          </div>
        </li>
      </ul>
      <p v-else class="tutor-memory-empty">
        当前暂无待攻克的跨会话易混关系；在脱辅微测或学伴挑错中暴露的概念混淆会自动记录于此。
      </p>

      <details v-if="resolvedHistory.length > 0" class="tutor-memory-history" data-testid="tutor-memory-history">
        <summary>已攻克归档（{{ resolvedHistory.length }}）</summary>
        <ul>
          <li v-for="hist in resolvedHistory" :key="`hist-${hist.entryId}-${hist.invalidatedAt || hist.updatedAt}`">
            <span>{{ hist.subject }} → {{ hist.predicate }} → {{ hist.object }}</span>
          </li>
        </ul>
      </details>

      <footer v-if="activeCount > 0 || graduatedCount > 0" class="tutor-memory-foot">
        <button
          type="button"
          class="tutor-memory-clear-btn"
          :disabled="busy"
          data-testid="tutor-memory-clear-all"
          @click="emit('clear-all')"
        >
          <Trash2 :size="13" aria-hidden="true" />
          <span>一键全部遗忘</span>
        </button>
      </footer>
    </section>
  </div>
</template>

<style scoped>
.tutor-memory-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
}
.tutor-memory-relapse {
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--danger);
  background: var(--danger-soft);
}
.tutor-memory-link-tag {
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  color: var(--accent-strong);
  background: var(--accent-soft);
}
.tutor-memory-history {
  border-top: 1px solid var(--border-soft);
  padding-top: 8px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.tutor-memory-history summary {
  cursor: pointer;
  font-weight: 600;
}
.tutor-memory-history ul {
  margin: 6px 0 0;
  padding-left: 16px;
  display: grid;
  gap: 4px;
}

.tutor-memory-trigger {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 4px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.tutor-memory-trigger:hover,
.tutor-memory-trigger.is-active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.tutor-memory-btn-label {
  line-height: 1.2;
}

.tutor-memory-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: var(--fs-caption);
  font-style: normal;
  font-weight: 700;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.tutor-memory-panel {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: var(--z-popover);
  display: grid;
  gap: 10px;
  width: min(360px, calc(100vw - 32px));
  padding: 14px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-md);
}

.tutor-memory-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.tutor-memory-title {
  display: block;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
}

.tutor-memory-sub {
  margin: 2px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.tutor-memory-close {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  cursor: pointer;
}

.tutor-memory-close:hover {
  color: var(--text);
  background: var(--surface-soft);
}

.tutor-memory-stats {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-memory-stat-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.tutor-memory-stat-pill.is-graduated {
  color: var(--success-strong);
  background: var(--success-soft);
}

.tutor-memory-list {
  display: grid;
  gap: 8px;
  max-height: 250px;
  margin: 0;
  padding: 0;
  list-style: none;
  overflow-y: auto;
}

.tutor-memory-item {
  display: grid;
  gap: 6px;
  padding: 10px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutor-memory-item-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-caption);
}

.tutor-memory-source {
  color: var(--accent-strong);
  font-weight: 600;
}

.tutor-memory-progress {
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}

.tutor-memory-triple {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.tutor-memory-item-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

.tutor-memory-link-btn,
.tutor-memory-del-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  cursor: pointer;
}

.tutor-memory-link-btn {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid transparent;
}

.tutor-memory-del-btn {
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
}

.tutor-memory-del-btn:hover:not(:disabled),
.tutor-memory-clear-btn:hover:not(:disabled) {
  color: var(--danger-strong);
  border-color: var(--danger-strong);
}

.tutor-memory-empty {
  margin: 0;
  padding: 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.tutor-memory-foot {
  display: flex;
  justify-content: flex-end;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.tutor-memory-clear-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

@media (max-width: 1360px) and (min-width: 901px) {
  .tutor-memory-trigger {
    padding: 4px 8px;
    gap: 4px;
  }
}
</style>
