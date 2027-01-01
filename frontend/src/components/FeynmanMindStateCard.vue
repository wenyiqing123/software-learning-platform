<script setup lang="ts">
import { Network } from '@lucide/vue'
import type { TuteeBeliefEdge } from '../api/types'

defineProps<{
  edges: TuteeBeliefEdge[]
  masteredCount: number
  totalCount: number
  progressPct: number
}>()

function beliefEdgeItemClass(status: string) {
  if (status === 'LEARNED') return 'tutee-belief-item-learned'
  if (status === 'MISCONCEIVED') return 'tutee-belief-item-misconceived'
  return 'tutee-belief-item-untested'
}

function beliefEdgeBadgeClass(status: string) {
  if (status === 'LEARNED') return 'tutee-belief-badge-learned'
  if (status === 'MISCONCEIVED') return 'tutee-belief-badge-misconceived'
  return 'tutee-belief-badge-untested'
}

function beliefEdgeBadgeLabel(status: string) {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return '已点亮'
    case 'MISCONCEIVED':
      return '待纠偏迷思'
    default:
      return '待讲解盲区'
  }
}
</script>

<template>
  <article
    v-if="edges.length"
    class="tutee-belief-card"
    data-testid="tutee-belief-graph"
  >
    <div class="tutee-belief-head">
      <strong class="tutee-belief-title">
        <Network :size="15" aria-hidden="true" />
        <span>学伴心智信念子图</span>
      </strong>
      <span class="tutee-belief-progress-meta">
        已教会点亮 {{ masteredCount }} / {{ totalCount }} 条概念关联
      </span>
    </div>
    <div class="tutee-belief-bar" aria-hidden="true">
      <i class="tutee-belief-bar-fill" :style="{ width: `${progressPct}%` }"></i>
    </div>
    <div class="tutee-belief-list">
      <div
        v-for="edge in edges"
        :key="edge.key"
        class="tutee-belief-item"
        :class="beliefEdgeItemClass(edge.status)"
      >
        <div class="tutee-belief-item-top">
          <span class="tutee-belief-triple">
            <strong>{{ edge.subject }}</strong> — {{ edge.predicate }} → <strong>{{ edge.object }}</strong>
          </span>
          <span class="tutee-belief-badge" :class="beliefEdgeBadgeClass(edge.status)">
            {{ beliefEdgeBadgeLabel(edge.status) }}
          </span>
        </div>
        <p class="tutee-belief-claim">「{{ edge.currentClaim }}」</p>
      </div>
    </div>
  </article>
</template>

<style scoped>
.tutee-belief-card {
  display: grid;
  gap: 12px;
  padding: var(--card-padding);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.tutee-belief-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.tutee-belief-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-body);
}

.tutee-belief-progress-meta {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutee-belief-bar {
  height: 6px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.tutee-belief-bar-fill {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
  transition: width 320ms var(--ease-out-expo);
}

.tutee-belief-list {
  display: grid;
  gap: 10px;
}

.tutee-belief-item {
  display: grid;
  gap: 6px;
  padding: 10px 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutee-belief-item-learned {
  border-color: color-mix(in srgb, var(--accent) 36%, var(--border-soft));
}

.tutee-belief-item-misconceived {
  border-color: color-mix(in srgb, var(--warning) 42%, var(--border-soft));
}

.tutee-belief-item-untested {
  border-style: dashed;
}

.tutee-belief-item-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.tutee-belief-triple {
  color: var(--text);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.tutee-belief-badge {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutee-belief-badge-learned {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutee-belief-badge-misconceived {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.tutee-belief-badge-untested {
  color: var(--text-muted);
  background: var(--surface-tint);
}

.tutee-belief-claim {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.55;
}
</style>
