<script setup lang="ts">
import { ArrowUpRight } from '@lucide/vue'
import type { RouteLocationRaw } from 'vue-router'

withDefaults(defineProps<{
  label: string
  value: string | number
  detail: string
  tone?: 'green' | 'orange' | 'blue'
  badge?: string
  badgeTone?: 'neutral' | 'accent' | 'warning' | 'danger' | 'info'
  to?: RouteLocationRaw
  actionLabel?: string
}>(), {
  tone: 'green',
  badge: '',
  badgeTone: 'neutral',
  to: undefined,
  actionLabel: '',
})
</script>

<template>
  <article class="metric-tile" :class="tone">
    <div class="metric-tile-head">
      <p class="metric-tile-label">{{ label }}</p>
      <span v-if="$slots.icon" class="metric-tile-icon" aria-hidden="true">
        <slot name="icon" />
      </span>
    </div>

    <div class="metric-tile-value-row">
      <strong class="metric-tile-value"><slot name="value">{{ value }}</slot></strong>
      <span v-if="badge" class="metric-tile-badge" :class="`is-${badgeTone}`">{{ badge }}</span>
    </div>

    <div v-if="$slots.visual" class="metric-tile-visual">
      <slot name="visual" />
    </div>

    <div class="metric-tile-foot">
      <span class="metric-tile-detail"><slot name="detail">{{ detail }}</slot></span>
      <RouterLink
        v-if="to && actionLabel"
        class="metric-tile-action"
        :to="to"
      >
        <span>{{ actionLabel }}</span>
        <ArrowUpRight :size="13" aria-hidden="true" />
      </RouterLink>
    </div>
  </article>
</template>

<style scoped>
.metric-tile {
  display: grid;
  grid-template-rows: auto auto 1fr auto;
  align-items: start;
  gap: 10px;
  min-width: 0;
  min-height: 146px;
  padding: 14px 16px 12px;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}

.metric-tile .metric-tile-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  min-width: 0;
}

.metric-tile .metric-tile-label {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-weight: 600;
  line-height: 1.3;
  white-space: nowrap;
}

.metric-tile .metric-tile-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 30px;
  height: 30px;
  margin: 0;
  border-radius: var(--radius-sm);
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.metric-tile.orange .metric-tile-icon {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.metric-tile.blue .metric-tile-icon {
  color: var(--info);
  background: var(--info-soft);
}

.metric-tile .metric-tile-value-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 8px;
  width: 100%;
  min-width: 0;
}

.metric-tile .metric-tile-value {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-display-lg);
  font-weight: 700;
  line-height: 1.15;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
}

.metric-tile .metric-tile-badge {
  display: inline-flex;
  align-items: center;
  margin: 0;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  line-height: 1.35;
  white-space: nowrap;
  color: var(--text-muted);
  background: var(--surface-tint);
}

.metric-tile .metric-tile-badge.is-accent {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.metric-tile .metric-tile-badge.is-warning {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.metric-tile .metric-tile-badge.is-danger {
  color: var(--danger);
  background: var(--danger-soft);
}

.metric-tile .metric-tile-badge.is-info {
  color: var(--info);
  background: var(--info-soft);
}

.metric-tile .metric-tile-visual {
  display: grid;
  align-content: end;
  width: 100%;
  min-width: 0;
  min-height: 30px;
}

.metric-tile .metric-tile-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.metric-tile .metric-tile-detail {
  margin: 0;
  min-width: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.metric-tile .metric-tile-action {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  flex: none;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  line-height: 1.35;
  text-decoration: none;
  white-space: nowrap;
  transition: color var(--motion), opacity var(--motion);
}

.metric-tile .metric-tile-action:hover {
  color: var(--accent);
  text-decoration: underline;
}

.metric-tile.orange .metric-tile-action {
  color: var(--warning-strong);
}

.metric-tile.blue .metric-tile-action {
  color: var(--info);
}

@media (max-width: 620px) {
  .metric-tile {
    min-height: 132px;
    padding: 12px 14px;
    gap: 8px;
  }

  .metric-tile .metric-tile-detail {
    white-space: normal;
  }
}
</style>
