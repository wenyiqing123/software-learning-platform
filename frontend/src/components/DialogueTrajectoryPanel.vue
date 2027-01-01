<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { AlertCircle, RotateCcw, TrendingUp, Trash2 } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { DialogueTrajectorySnapshot } from '../api/types'

const loading = ref(false)
const error = ref('')
const snapshot = ref<DialogueTrajectorySnapshot | null>(null)
const clearing = ref(false)
let loadSeq = 0

function trendLabel(trend: string): string {
  if (trend === 'IMPROVING') return '稳步上升'
  if (trend === 'NEEDS_REINFORCEMENT') return '待强化'
  return '基本平稳'
}

async function load() {
  if (typeof learningApi.getDialogueTrajectory !== 'function') return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    const res = await learningApi.getDialogueTrajectory()
    if (seq !== loadSeq) return
    snapshot.value = res
  } catch (cause) {
    if (seq !== loadSeq) return
    snapshot.value = null
    error.value = apiError(cause, '读取对话理解证据轨迹失败，请重试。')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

async function clearTrajectory() {
  if (clearing.value || typeof learningApi.clearDialogueTrajectory !== 'function') return
  clearing.value = true
  error.value = ''
  try {
    snapshot.value = await learningApi.clearDialogueTrajectory()
  } catch (cause) {
    error.value = apiError(cause, '清空轨迹失败，请稍后重试。')
  } finally {
    clearing.value = false
  }
}

function onSessionChanged() {
  snapshot.value = null
  void load()
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
  void load()
})

onBeforeUnmount(() => {
  loadSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="dialogue-trajectory-panel" data-testid="dialogue-trajectory-panel">
    <div class="dt-head">
      <div class="dt-title">
        <TrendingUp :size="15" aria-hidden="true" />
        <strong>自由问答概念理解证据轨迹</strong>
        <span class="dt-badge">Dialogue-KT 反思视图</span>
      </div>
      <button
        v-if="snapshot?.entries?.length"
        type="button"
        class="dt-clear-btn"
        :disabled="clearing"
        data-testid="dialogue-trajectory-clear-btn"
        @click="clearTrajectory"
      >
        <Trash2 :size="13" aria-hidden="true" />
        <span>{{ clearing ? '清除中…' : '清空轨迹' }}</span>
      </button>
    </div>

    <div v-if="error" class="dt-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
      <button type="button" class="dt-clear-btn" @click="load">
        <RotateCcw :size="12" aria-hidden="true" />
        <span>重试</span>
      </button>
    </div>
    <p v-if="loading" class="dt-empty">正在读取对话理解证据轨迹…</p>
    <p v-else-if="!snapshot?.entries?.length" class="dt-empty">
      暂无自由问答轨迹记录。前往「AI 学习助教」进行概念讨论后，系统将按概念聚合你的理解证据变化趋势（不保留对话原文）。
    </p>
    <ul v-else class="dt-list">
      <li v-for="item in snapshot.entries" :key="item.conceptName" class="dt-item">
        <div class="dt-item-main">
          <strong>{{ item.conceptName }}</strong>
          <small>已观察 {{ item.turnsObserved }} 轮 · 滑动均值 {{ Math.round(item.emaUnderstandingScore * 100) }}%</small>
        </div>
        <div class="dt-bar-wrap" aria-hidden="true">
          <div class="dt-bar-fill" :style="{ width: Math.round(item.emaUnderstandingScore * 100) + '%' }"></div>
        </div>
        <span class="dt-trend" :class="item.trend.toLowerCase()">{{ trendLabel(item.trend) }}</span>
      </li>
    </ul>

    <small class="dt-note">
      {{ snapshot?.methodologyNote || '基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。' }}
    </small>
  </section>
</template>

<style scoped>
.dialogue-trajectory-panel {
  display: grid;
  gap: 10px;
  padding: 16px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  font-variant-numeric: tabular-nums;
}

.dt-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.dt-title {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-body);
}

.dt-badge {
  padding: 2px 6px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.dt-clear-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
}

.dt-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.dt-empty {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.dt-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.dt-item {
  display: grid;
  grid-template-columns: minmax(140px, 1fr) minmax(80px, 160px) auto;
  align-items: center;
  gap: 12px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
}

.dt-item-main {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.dt-item-main strong {
  color: var(--text);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.dt-item-main small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.dt-bar-wrap {
  height: 8px;
  border-radius: 999px;
  background: var(--border-soft);
  overflow: hidden;
}

.dt-bar-fill {
  height: 100%;
  background: var(--accent);
  border-radius: 999px;
}

.dt-trend {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.dt-trend.improving {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.dt-trend.needs_reinforcement {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.dt-trend.stable {
  background: var(--info-soft);
  color: var(--info);
}

.dt-note {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

@media (max-width: 620px) {
  .dt-item {
    grid-template-columns: 1fr auto;
  }
  .dt-bar-wrap {
    display: none;
  }
}
</style>
