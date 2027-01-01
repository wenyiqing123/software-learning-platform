<script setup lang="ts">
import type { Component } from 'vue'
import {
  Award,
  CalendarCheck2,
  Check,
  Flame,
  Lock,
  Sparkles,
  Star,
  Trophy,
} from '@lucide/vue'
import type { CheckinBadgeItem } from '../api/types'

withDefaults(defineProps<{
  badges: CheckinBadgeItem[]
  compact?: boolean
}>(), {
  compact: false,
})

const BADGE_ICONS: Record<string, Component> = {
  FIRST_CHECKIN: CalendarCheck2,
  STREAK_3: Flame,
  STREAK_7: Award,
  STREAK_21: Trophy,
  GOLDEN_5: Star,
  POINTS_100: Sparkles,
}

function getBadgeIcon(code: string): Component {
  return BADGE_ICONS[code] ?? Award
}

function getProgressPercent(badge: CheckinBadgeItem): number {
  const target = Number(badge.progressTarget)
  if (!Number.isFinite(target) || target <= 0) {
    return badge.unlocked ? 100 : 0
  }
  const current = Math.max(0, Number(badge.progressCurrent) || 0)
  return Math.min(100, Math.round((current / target) * 100))
}

function formatProgressText(badge: CheckinBadgeItem): string {
  const target = Math.max(0, Number(badge.progressTarget) || 0)
  const current = Math.max(0, Number(badge.progressCurrent) || 0)
  return `${current} / ${target}`
}
</script>

<template>
  <ul
    v-if="badges.length"
    class="checkin-badge-grid"
    :class="{ 'is-compact': compact }"
    aria-label="学习里程碑徽章墙"
    data-testid="checkin-badge-grid"
  >
    <li
      v-for="badge in badges"
      :key="badge.code"
      class="checkin-badge-card"
      :class="{ 'is-unlocked': badge.unlocked, 'is-locked': !badge.unlocked }"
      :data-badge-code="badge.code"
      :aria-label="`${badge.name}，${badge.unlocked ? '已解锁' : `进度 ${formatProgressText(badge)}`}`"
    >
      <div class="checkin-badge-head">
        <span class="checkin-badge-icon" aria-hidden="true">
          <component :is="badge.unlocked ? getBadgeIcon(badge.code) : Lock" :size="compact ? 16 : 18" />
        </span>
        <span class="checkin-badge-status">
          <Check v-if="badge.unlocked" :size="12" aria-hidden="true" />
          <span>{{ badge.unlocked ? '已解锁' : '未解锁' }}</span>
        </span>
      </div>

      <div class="checkin-badge-copy">
        <strong class="checkin-badge-name">{{ badge.name }}</strong>
        <p class="checkin-badge-desc">{{ badge.description }}</p>
      </div>

      <div class="checkin-badge-progress-wrap">
        <div
          class="checkin-badge-track"
          role="progressbar"
          :aria-label="`${badge.name}解锁进度`"
          aria-valuemin="0"
          aria-valuemax="100"
          :aria-valuenow="getProgressPercent(badge)"
        >
          <span
            class="checkin-badge-fill"
            :style="{ width: `${getProgressPercent(badge)}%` }"
          ></span>
        </div>
        <span class="checkin-badge-ratio">{{ formatProgressText(badge) }}</span>
      </div>
    </li>
  </ul>
</template>

<style scoped>
.checkin-badge-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  padding: 0;
  margin: 0;
  list-style: none;
  min-width: 0;
}

.checkin-badge-grid.is-compact {
  gap: 10px;
}

.checkin-badge-card {
  display: grid;
  grid-template-rows: auto 1fr auto;
  gap: 10px;
  min-width: 0;
  padding: 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
  transition: border-color var(--motion), background-color var(--motion), box-shadow var(--motion);
}

.checkin-badge-grid.is-compact .checkin-badge-card {
  gap: 6px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
}

.checkin-badge-card.is-unlocked {
  background: var(--surface);
  border-color: color-mix(in srgb, var(--accent) 34%, var(--border-default));
  box-shadow: var(--shadow-xs);
}

.checkin-badge-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.checkin-badge-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: var(--radius-sm);
  color: var(--text-subtle);
  background: var(--surface-tint);
  border: 1px solid var(--border-soft);
}

.checkin-badge-grid.is-compact .checkin-badge-icon {
  width: 30px;
  height: 30px;
}

.checkin-badge-card.is-unlocked .checkin-badge-icon {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 26%, transparent);
}

.checkin-badge-status {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
  color: var(--text-subtle);
  background: var(--surface-tint);
}

.checkin-badge-card.is-unlocked .checkin-badge-status {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.checkin-badge-copy {
  display: grid;
  align-content: start;
  gap: 4px;
  min-width: 0;
}

.checkin-badge-name {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  line-height: 1.35;
  overflow-wrap: anywhere;
}

.checkin-badge-grid.is-compact .checkin-badge-name {
  font-size: var(--fs-small);
}

.checkin-badge-card.is-locked .checkin-badge-name {
  color: var(--text-muted);
}

.checkin-badge-desc {
  margin: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.checkin-badge-progress-wrap {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.checkin-badge-track {
  height: 6px;
  min-width: 0;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.checkin-badge-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--border-strong);
  transition: width 320ms var(--ease-out-expo);
}

.checkin-badge-card.is-unlocked .checkin-badge-fill {
  background: var(--accent);
}

.checkin-badge-ratio {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

@media (max-width: 620px) {
  .checkin-badge-grid,
  .checkin-badge-grid.is-compact {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px;
  }

  .checkin-badge-card,
  .checkin-badge-grid.is-compact .checkin-badge-card {
    padding: 10px;
    gap: 8px;
  }

  .checkin-badge-status {
    padding: 2px 6px;
  }
}
</style>
