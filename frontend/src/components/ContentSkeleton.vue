<script setup lang="ts">
import { computed } from 'vue'

export type SkeletonVariant =
  | 'cards'
  | 'reading'
  | 'list'
  | 'flashcard'
  | 'deck'
  | 'dashboard-chart'
  | 'report'
  | 'teaching-dashboard'
  | 'lesson'
  | 'notes'
  | 'drawer'
  | 'graph-canvas'
  | 'graph-sidebar'
  | 'graph-mastery'
  | 'graph-compare'
  | 'graph-path'
  | 'graph-quiz'
  | 'concept-map-builder'

const props = withDefaults(
  defineProps<{
    variant?: SkeletonVariant
    rows?: number
    label?: string
    /** 视觉淡入延迟（毫秒）：保留占位防止 CLS，但在阈值内返回的快请求不会闪现骨架条 */
    delayMs?: number
    /** 交叉淡出过程中标记为退出态，不再抢占无障碍状态或测试选择器 */
    exiting?: boolean
  }>(),
  {
    variant: 'cards',
    rows: 3,
    label: '正在加载内容…',
    delayMs: 140,
    exiting: false,
  },
)

const rowIndices = computed(() => Array.from({ length: Math.max(1, Math.min(8, props.rows)) }, (_, idx) => idx))
const chartBarHeights = [46, 72, 34, 88, 60, 52, 76]
const skeletonStyle = computed(() => ({
  '--skeleton-delay': `${Math.max(0, props.delayMs)}ms`,
}))
</script>

<template>
  <section
    class="content-skeleton"
    :class="`is-${variant}`"
    :style="skeletonStyle"
    :role="exiting ? undefined : 'status'"
    :aria-busy="exiting ? undefined : 'true'"
    :aria-live="exiting ? undefined : 'polite'"
    :aria-label="exiting ? undefined : label"
    :aria-hidden="exiting ? 'true' : undefined"
    :data-testid="exiting ? 'content-skeleton-exiting' : 'content-skeleton'"
  >
    <span class="skeleton-sr">{{ label }}</span>

    <div v-if="variant === 'reading'" class="skeleton-reading-layout">
      <div class="skeleton-panel skeleton-outline-col">
        <span class="skeleton-block sk-title"></span>
        <span v-for="idx in 5" :key="idx" class="skeleton-block sk-outline-item"></span>
      </div>
      <div class="skeleton-panel skeleton-article-col">
        <span class="skeleton-block sk-eyebrow"></span>
        <span class="skeleton-block sk-heading"></span>
        <div class="skeleton-callout">
          <span class="skeleton-block sk-line"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
        <div class="skeleton-paragraphs">
          <span class="skeleton-block sk-line"></span>
          <span class="skeleton-block sk-line"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'flashcard'" class="skeleton-flashcard">
      <span class="skeleton-block sk-eyebrow"></span>
      <span class="skeleton-block sk-heading"></span>
      <span class="skeleton-block sk-pill"></span>
      <span class="skeleton-block sk-line sk-medium"></span>
      <span class="skeleton-block sk-pill sk-cta"></span>
    </div>

    <div v-else-if="variant === 'deck'" class="skeleton-deck-stage">
      <div class="skeleton-deck-capsule">
        <span class="skeleton-block sk-pill"></span>
        <span class="skeleton-block sk-title"></span>
        <span class="skeleton-block sk-pill sk-pill-sm"></span>
      </div>
      <div class="skeleton-deck-active">
        <div class="skeleton-deck-head">
          <span class="skeleton-block sk-icon"></span>
          <div class="skeleton-copy">
            <span class="skeleton-block sk-eyebrow"></span>
            <span class="skeleton-block sk-title"></span>
          </div>
          <span class="skeleton-block sk-pill"></span>
        </div>
        <span class="skeleton-block sk-line"></span>
        <span class="skeleton-block sk-line sk-medium"></span>
        <div class="skeleton-deck-actions">
          <span class="skeleton-block sk-btn"></span>
          <span class="skeleton-block sk-btn"></span>
          <span class="skeleton-block sk-btn sk-btn-sm"></span>
        </div>
      </div>
      <div class="skeleton-deck-capsule">
        <span class="skeleton-block sk-pill"></span>
        <span class="skeleton-block sk-title"></span>
        <span class="skeleton-block sk-pill sk-pill-sm"></span>
      </div>
    </div>

    <div v-else-if="variant === 'dashboard-chart'" class="skeleton-dashboard-chart">
      <div class="skeleton-bars-row">
        <div v-for="(h, idx) in chartBarHeights" :key="idx" class="skeleton-bar-col">
          <span class="skeleton-block sk-bar-value"></span>
          <div class="skeleton-bar-track">
            <span class="skeleton-block sk-bar-fill" :style="{ height: `${h}%` }"></span>
          </div>
          <span class="skeleton-block sk-bar-day"></span>
        </div>
      </div>
      <div class="skeleton-chart-footer">
        <span class="skeleton-block sk-line sk-short"></span>
        <span class="skeleton-block sk-eyebrow"></span>
      </div>
    </div>

    <div v-else-if="variant === 'report'" class="skeleton-report">
      <div class="skeleton-kpi-strip skeleton-kpi-4">
        <div v-for="idx in 4" :key="idx" class="skeleton-kpi-cell">
          <span class="skeleton-block sk-eyebrow"></span>
          <span class="skeleton-block sk-heading"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
      <div class="skeleton-panel skeleton-chart-box">
        <span class="skeleton-block sk-title"></span>
        <span class="skeleton-block sk-chart-canvas"></span>
      </div>
      <div class="skeleton-two-cols">
        <div class="skeleton-panel">
          <span class="skeleton-block sk-title"></span>
          <span v-for="idx in 4" :key="idx" class="skeleton-block sk-outline-item"></span>
        </div>
        <div class="skeleton-panel">
          <span class="skeleton-block sk-title"></span>
          <span v-for="idx in 4" :key="idx" class="skeleton-block sk-outline-item"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'teaching-dashboard'" class="skeleton-report">
      <div class="skeleton-kpi-strip skeleton-kpi-5">
        <div v-for="idx in 5" :key="idx" class="skeleton-kpi-cell">
          <span class="skeleton-block sk-eyebrow"></span>
          <span class="skeleton-block sk-heading"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
      </div>
      <div class="skeleton-two-cols">
        <div class="skeleton-panel skeleton-chart-box">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-chart-canvas"></span>
        </div>
        <div class="skeleton-panel skeleton-chart-box">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-chart-canvas"></span>
        </div>
      </div>
      <div class="skeleton-two-cols">
        <div class="skeleton-panel">
          <span class="skeleton-block sk-title"></span>
          <span v-for="idx in 3" :key="idx" class="skeleton-block sk-outline-item"></span>
        </div>
        <div class="skeleton-panel">
          <span class="skeleton-block sk-title"></span>
          <span v-for="idx in 3" :key="idx" class="skeleton-block sk-outline-item"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'lesson'" class="skeleton-panel skeleton-lesson">
      <span class="skeleton-block sk-eyebrow"></span>
      <span class="skeleton-block sk-heading"></span>
      <div class="skeleton-two-cols skeleton-lesson-split">
        <div class="skeleton-paragraphs">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
        <div class="skeleton-paragraphs">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line sk-short"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
      <div class="skeleton-paragraphs">
        <span class="skeleton-block sk-line"></span>
        <span class="skeleton-block sk-line"></span>
        <span class="skeleton-block sk-line sk-medium"></span>
      </div>
      <div class="skeleton-callout">
        <span class="skeleton-block sk-title"></span>
        <span class="skeleton-block sk-line"></span>
        <span class="skeleton-block sk-line sk-short"></span>
      </div>
    </div>

    <div v-else-if="variant === 'notes'" class="skeleton-notes">
      <div class="skeleton-pills-row">
        <span v-for="idx in 5" :key="idx" class="skeleton-block sk-pill"></span>
      </div>
      <div class="skeleton-notes-grid">
        <div v-for="idx in rowIndices" :key="idx" class="skeleton-panel skeleton-note-card">
          <div class="skeleton-deck-head">
            <span class="skeleton-block sk-pill"></span>
            <span class="skeleton-block sk-eyebrow"></span>
          </div>
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'drawer'" class="skeleton-drawer">
      <div class="skeleton-kpi-strip skeleton-kpi-4">
        <div v-for="idx in 4" :key="idx" class="skeleton-kpi-cell">
          <span class="skeleton-block sk-eyebrow"></span>
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
      </div>
      <div class="skeleton-panel">
        <span class="skeleton-block sk-title"></span>
        <span v-for="idx in 3" :key="idx" class="skeleton-block sk-outline-item"></span>
      </div>
    </div>

    <div v-else-if="variant === 'graph-canvas'" class="skeleton-graph-canvas">
      <div class="skeleton-graph-summary">
        <span class="skeleton-block sk-pill"></span>
        <span class="skeleton-block sk-pill"></span>
        <span class="skeleton-block sk-pill sk-pill-sm"></span>
      </div>
      <div class="skeleton-graph-stage">
        <span class="skeleton-block sk-graph-link sk-link-nw"></span>
        <span class="skeleton-block sk-graph-link sk-link-ne"></span>
        <span class="skeleton-block sk-graph-link sk-link-sw"></span>
        <span class="skeleton-block sk-graph-link sk-link-se"></span>
        <span class="skeleton-block sk-node-sat sk-sat-1"></span>
        <span class="skeleton-block sk-node-sat sk-sat-2"></span>
        <span class="skeleton-block sk-node-sat sk-sat-3"></span>
        <span class="skeleton-block sk-node-sat sk-sat-4"></span>
        <span class="skeleton-block sk-node-sat sk-sat-5"></span>
        <div class="skeleton-graph-hub-wrap">
          <span class="skeleton-block sk-node-hub"></span>
          <span class="skeleton-block sk-eyebrow"></span>
        </div>
      </div>
      <div class="skeleton-graph-footer-bar">
        <span class="skeleton-block sk-pill sk-pill-sm"></span>
        <span class="skeleton-block sk-pill sk-pill-sm"></span>
        <span class="skeleton-block sk-line sk-short"></span>
      </div>
    </div>

    <div v-else-if="variant === 'graph-sidebar'" class="skeleton-graph-sidebar">
      <div class="skeleton-graph-head">
        <span class="skeleton-block sk-eyebrow"></span>
        <span class="skeleton-block sk-heading"></span>
        <span class="skeleton-block sk-pill sk-pill-sm"></span>
      </div>
      <div class="skeleton-graph-stats">
        <div class="skeleton-graph-stat-cell">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
        <div class="skeleton-graph-stat-cell">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
      </div>
      <div class="skeleton-graph-relations">
        <span class="skeleton-block sk-eyebrow"></span>
        <div v-for="idx in 4" :key="idx" class="skeleton-graph-rel-row">
          <span class="skeleton-block sk-pill sk-pill-sm"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
          <span class="skeleton-block sk-dot"></span>
        </div>
      </div>
      <div class="skeleton-callout">
        <span class="skeleton-block sk-title"></span>
        <span class="skeleton-block sk-line"></span>
        <span class="skeleton-block sk-line sk-medium"></span>
      </div>
    </div>

    <div v-else-if="variant === 'graph-mastery'" class="skeleton-graph-mastery">
      <div class="skeleton-panel skeleton-graph-canvas">
        <div class="skeleton-graph-summary">
          <span class="skeleton-block sk-pill"></span>
          <span class="skeleton-block sk-pill"></span>
        </div>
        <div class="skeleton-graph-stage">
          <span class="skeleton-block sk-graph-link sk-link-nw"></span>
          <span class="skeleton-block sk-graph-link sk-link-ne"></span>
          <span class="skeleton-block sk-node-sat sk-sat-1"></span>
          <span class="skeleton-block sk-node-sat sk-sat-2"></span>
          <span class="skeleton-block sk-node-sat sk-sat-3"></span>
          <div class="skeleton-graph-hub-wrap">
            <span class="skeleton-block sk-node-hub"></span>
            <span class="skeleton-block sk-eyebrow"></span>
          </div>
        </div>
      </div>
      <div class="skeleton-pills-row">
        <span v-for="idx in 5" :key="idx" class="skeleton-block sk-pill"></span>
      </div>
      <div class="skeleton-list">
        <div v-for="idx in 3" :key="idx" class="skeleton-panel skeleton-mastery-row">
          <div class="skeleton-deck-head">
            <span class="skeleton-block sk-title"></span>
            <span class="skeleton-block sk-pill sk-pill-sm"></span>
          </div>
          <span class="skeleton-block sk-line"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'graph-compare'" class="skeleton-compare-grid">
      <div v-for="col in 3" :key="col" class="skeleton-panel skeleton-compare-col">
        <div class="skeleton-deck-head">
          <div class="skeleton-copy">
            <span class="skeleton-block sk-eyebrow"></span>
            <span class="skeleton-block sk-title"></span>
          </div>
          <span class="skeleton-block sk-pill sk-pill-sm"></span>
        </div>
        <div v-for="row in 3" :key="row" class="skeleton-compare-row">
          <span class="skeleton-block sk-pill sk-pill-sm"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'graph-path'" class="skeleton-panel skeleton-graph-path">
      <div v-for="idx in 4" :key="idx" class="skeleton-path-step">
        <span class="skeleton-block sk-path-num"></span>
        <div class="skeleton-copy">
          <div class="skeleton-deck-head">
            <span class="skeleton-block sk-title"></span>
            <span class="skeleton-block sk-pill sk-pill-sm"></span>
          </div>
          <span class="skeleton-block sk-line sk-medium"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
      </div>
    </div>

    <div v-else-if="variant === 'graph-quiz'" class="skeleton-graph-quiz">
      <div class="skeleton-pills-row">
        <span v-for="idx in 5" :key="idx" class="skeleton-block sk-pill sk-pill-sm"></span>
      </div>
      <div class="skeleton-panel skeleton-quiz-card">
        <span class="skeleton-block sk-pill"></span>
        <span class="skeleton-block sk-heading"></span>
        <div class="skeleton-quiz-options">
          <span v-for="idx in 4" :key="idx" class="skeleton-block sk-outline-item"></span>
        </div>
        <span class="skeleton-block sk-btn"></span>
      </div>
    </div>

    <div v-else-if="variant === 'concept-map-builder'" class="skeleton-cm-layout">
      <div class="skeleton-cm-canvas">
        <div class="skeleton-cm-stage">
          <span class="skeleton-block sk-cm-node sk-cm-node-1"></span>
          <span class="skeleton-block sk-cm-node sk-cm-node-2"></span>
          <span class="skeleton-block sk-cm-node sk-cm-node-3"></span>
          <span class="skeleton-block sk-cm-node sk-cm-node-4"></span>
          <span class="skeleton-block sk-cm-node sk-cm-node-5"></span>
          <span class="skeleton-block sk-cm-node sk-cm-node-6"></span>
        </div>
        <span class="skeleton-block sk-line sk-cm-tip"></span>
      </div>
      <div class="skeleton-cm-side">
        <span class="skeleton-block sk-line sk-medium"></span>
        <div class="skeleton-cm-form">
          <span class="skeleton-block sk-cm-select"></span>
          <span class="skeleton-block sk-cm-select"></span>
          <span class="skeleton-block sk-cm-select"></span>
          <span class="skeleton-block sk-cm-action"></span>
        </div>
        <span class="skeleton-block sk-line sk-short"></span>
        <span class="skeleton-block sk-cm-primary"></span>
      </div>
    </div>

    <div v-else-if="variant === 'cards'" class="skeleton-cards-grid">
      <div v-for="idx in rowIndices" :key="idx" class="skeleton-card-item">
        <span class="skeleton-block sk-icon"></span>
        <div class="skeleton-copy">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line sk-medium"></span>
        </div>
      </div>
    </div>

    <div v-else class="skeleton-list">
      <div v-for="idx in rowIndices" :key="idx" class="skeleton-list-row">
        <span class="skeleton-block sk-dot"></span>
        <div class="skeleton-copy">
          <span class="skeleton-block sk-title"></span>
          <span class="skeleton-block sk-line sk-short"></span>
        </div>
        <span class="skeleton-block sk-pill"></span>
      </div>
    </div>
  </section>
</template>

<style scoped>
.content-skeleton {
  min-width: 0;
  animation: skeleton-soft-enter 180ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1)) var(--skeleton-delay, 140ms) backwards;
}

@keyframes skeleton-soft-enter {
  from { opacity: 0; }
  to { opacity: 1; }
}

.skeleton-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

/* GPU 合成渐变扫光：通过伪元素 ::after + transform 位移避免 background-position 重绘 */
.skeleton-block {
  position: relative;
  display: block;
  overflow: hidden;
  border-radius: var(--radius-xs);
  background: var(--shimmer-base, var(--surface-tint));
}

.skeleton-block::after {
  content: '';
  position: absolute;
  inset: 0;
  transform: translateX(-100%);
  background: linear-gradient(
    90deg,
    transparent 0%,
    var(--shimmer-highlight, color-mix(in srgb, var(--surface) 76%, transparent)) 48%,
    transparent 100%
  );
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .skeleton-block::after {
    animation: skeleton-sweep 1.45s linear infinite;
    will-change: transform;
  }
}

@keyframes skeleton-sweep {
  0% { transform: translateX(-100%); }
  100% { transform: translateX(100%); }
}

.skeleton-reading-layout {
  display: grid;
  grid-template-columns: minmax(214px, 254px) minmax(0, 1fr);
  align-items: start;
  gap: 20px;
}

.skeleton-panel {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.skeleton-outline-col { padding: 16px; }
.skeleton-article-col { max-width: var(--reading-width); padding: 24px clamp(20px, 3vw, 40px); }

.skeleton-callout {
  display: grid;
  gap: 8px;
  padding: 12px 16px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
}

.skeleton-paragraphs {
  display: grid;
  gap: 12px;
  margin-top: 6px;
}

.skeleton-flashcard {
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 12px;
  min-width: 0;
  min-height: 290px;
  padding: 28px 24px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

/* 五槽位循环卡片组同构骨架 */
.skeleton-deck-stage {
  display: grid;
  gap: 12px;
  min-width: 0;
  min-height: 356px;
  padding: 8px 0;
}

.skeleton-deck-capsule {
  display: flex;
  align-items: center;
  gap: 12px;
  height: 56px;
  padding: 0 18px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
}

.skeleton-deck-capsule .sk-title {
  flex: 1;
}

.skeleton-deck-active {
  display: grid;
  align-content: space-between;
  gap: 14px;
  min-height: 216px;
  padding: 20px 22px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.skeleton-deck-head {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.skeleton-deck-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

/* 仪表盘七日柱状图同构骨架 */
.skeleton-dashboard-chart {
  display: grid;
  gap: 11px;
  margin-top: 11px;
}

.skeleton-bars-row {
  height: 142px;
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 12px;
  padding: 0 4px;
}

.skeleton-bar-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  gap: 5px;
}

.skeleton-bar-track {
  width: min(22px, 80%);
  height: 84px;
  display: flex;
  align-items: flex-end;
  background: var(--surface-tint);
  border-radius: var(--radius-xs);
  overflow: hidden;
}

.sk-bar-fill { width: 100%; border-radius: var(--radius-xs); }
.sk-bar-value { width: 28px; height: 12px; }
.sk-bar-day { width: 22px; height: 12px; }

.skeleton-chart-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 12px;
  border-top: 1px solid var(--border-soft);
}

/* 学习报告 & 教学看板同构骨架 */
.skeleton-report { display: grid; gap: 16px; min-width: 0; }
.skeleton-kpi-strip {
  display: grid;
  min-width: 0;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  overflow: hidden;
}
.skeleton-kpi-4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.skeleton-kpi-5 { grid-template-columns: repeat(5, minmax(0, 1fr)); }
.skeleton-kpi-cell {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 16px;
  border-inline-end: 1px solid var(--border-soft);
}
.skeleton-kpi-cell:last-child { border-inline-end: 0; }

.skeleton-two-cols {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  min-width: 0;
}

.skeleton-chart-box { min-height: 252px; }
.sk-chart-canvas { width: 100%; height: 210px; border-radius: var(--radius-sm); }

/* 微课、笔记与用户画像抽屉同构骨架 */
.skeleton-lesson { gap: 18px; padding: 24px clamp(20px, 3vw, 40px); }
.skeleton-lesson-split { padding-block: 14px; border-block: 1px solid var(--border-soft); }

.skeleton-notes,
.skeleton-drawer { display: grid; gap: 16px; min-width: 0; }
.skeleton-pills-row { display: flex; flex-wrap: wrap; gap: 8px; }
.skeleton-notes-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
.skeleton-note-card { min-height: 152px; }

.skeleton-cards-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 12px;
}

.skeleton-card-item {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.skeleton-list { display: grid; gap: 8px; }

.skeleton-list-row {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.skeleton-copy {
  display: grid;
  gap: 7px;
  min-width: 0;
  flex: 1;
}

.sk-eyebrow { width: 96px; height: 12px; }
.sk-heading { width: min(300px, 78%); height: 28px; }
.sk-title { width: 68%; height: 16px; }
.sk-outline-item { width: 100%; height: 34px; }
.sk-line { width: 100%; height: 13px; }
.sk-medium { width: 78%; }
.sk-short { width: 54%; }
.sk-icon { width: 34px; height: 34px; border-radius: var(--radius-sm); flex: none; }
.sk-dot { width: 16px; height: 16px; border-radius: 50%; }
.sk-pill { width: 84px; height: 24px; border-radius: var(--radius-pill); flex: none; }
.sk-pill-sm { width: 58px; }
.sk-btn { width: 96px; height: 32px; border-radius: var(--radius-sm); }
.sk-btn-sm { width: 78px; }
.sk-cta { width: 168px; height: 34px; margin-top: 6px; }

/* 三元组图谱 / 掌握图谱 / 概念对比 / 先修路径 / 关系辨析同构骨架 */
.skeleton-graph-canvas {
  display: grid;
  grid-template-rows: auto minmax(0, 1fr) auto;
  gap: 12px;
  min-width: 0;
  min-height: 360px;
  padding: 16px;
}

.skeleton-graph-summary,
.skeleton-graph-footer-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.skeleton-graph-stage {
  position: relative;
  min-height: 248px;
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-md);
  background: var(--surface);
  overflow: hidden;
}

.skeleton-graph-hub-wrap {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  display: grid;
  justify-items: center;
  gap: 8px;
}

.sk-node-hub {
  width: 60px;
  height: 60px;
  border-radius: 50%;
}

.sk-node-sat {
  position: absolute;
  width: 38px;
  height: 38px;
  border-radius: 50%;
}

.sk-sat-1 { top: 22%; left: 20%; }
.sk-sat-2 { top: 20%; right: 20%; }
.sk-sat-3 { bottom: 20%; left: 22%; }
.sk-sat-4 { bottom: 22%; right: 18%; }
.sk-sat-5 { top: 46%; left: 10%; width: 32px; height: 32px; }

.sk-graph-link {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 118px;
  height: 2px;
  border-radius: var(--radius-pill);
  transform-origin: left center;
}

.sk-link-nw { transform: rotate(-146deg); }
.sk-link-ne { transform: rotate(-32deg); }
.sk-link-sw { transform: rotate(146deg); }
.sk-link-se { transform: rotate(34deg); }

.skeleton-graph-sidebar {
  display: grid;
  gap: 14px;
  min-width: 0;
}

.skeleton-graph-head {
  display: grid;
  gap: 8px;
}

.skeleton-graph-stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  padding: 12px 0;
  border-block: 1px solid var(--border-soft);
}

.skeleton-graph-stat-cell {
  display: grid;
  gap: 6px;
}

.skeleton-graph-relations {
  display: grid;
  gap: 8px;
}

.skeleton-graph-rel-row {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
  border-bottom: 1px solid var(--border-soft);
}

.skeleton-graph-mastery {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.skeleton-mastery-row {
  gap: 10px;
}

.skeleton-compare-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  min-width: 0;
}

.skeleton-compare-col {
  align-content: start;
}

.skeleton-compare-row {
  display: grid;
  gap: 6px;
  padding: 10px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.skeleton-graph-path {
  gap: 14px;
}

.skeleton-path-step {
  display: grid;
  grid-template-columns: 28px minmax(0, 1fr);
  align-items: start;
  gap: 12px;
  padding: 8px 4px;
}

.sk-path-num {
  width: 28px;
  height: 28px;
  border-radius: 50%;
}

.skeleton-graph-quiz {
  display: grid;
  gap: 14px;
  min-width: 0;
}

.skeleton-quiz-card {
  gap: 14px;
}

.skeleton-quiz-options {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.skeleton-cm-layout {
  display: grid;
  grid-template-columns: minmax(300px, 1.3fr) minmax(260px, 1fr);
  gap: 16px;
  min-width: 0;
}

.skeleton-cm-canvas {
  display: grid;
  gap: 10px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.skeleton-cm-stage {
  position: relative;
  min-height: 276px;
  overflow: hidden;
  border-radius: var(--radius-xs);
}

.sk-cm-node {
  position: absolute;
  width: min(116px, 34%);
  height: 34px;
  border-radius: var(--radius-sm);
}

.sk-cm-node-1 { top: 10%; left: 50%; transform: translateX(-50%); }
.sk-cm-node-2 { top: 30%; right: 8%; }
.sk-cm-node-3 { bottom: 30%; right: 8%; }
.sk-cm-node-4 { bottom: 10%; left: 50%; transform: translateX(-50%); }
.sk-cm-node-5 { bottom: 30%; left: 8%; }
.sk-cm-node-6 { top: 30%; left: 8%; }

.sk-cm-tip {
  width: 68%;
  height: 12px;
}

.skeleton-cm-side {
  display: grid;
  align-content: start;
  gap: 10px;
  min-width: 0;
}

.skeleton-cm-form {
  display: grid;
  gap: 8px;
}

.sk-cm-select,
.sk-cm-action {
  width: 100%;
  height: 34px;
  border-radius: var(--radius-sm);
}

.sk-cm-primary {
  width: 100%;
  height: 36px;
  border-radius: var(--radius-sm);
}

@media (max-width: 900px) {
  .skeleton-compare-grid,
  .skeleton-cm-layout {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 900px) {
  .skeleton-kpi-4,
  .skeleton-kpi-5 {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .skeleton-reading-layout,
  .skeleton-two-cols,
  .skeleton-notes-grid,
  .skeleton-quiz-options {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 900px) {
  .skeleton-graph-canvas {
    min-height: 300px;
  }
  .skeleton-graph-stage {
    min-height: 200px;
  }
}

@media (max-width: 620px) {
  .skeleton-panel,
  .skeleton-article-col,
  .skeleton-flashcard {
    padding: var(--card-padding);
  }
}

@media (prefers-reduced-motion: reduce) {
  .content-skeleton {
    animation: none;
  }
  .skeleton-block::after {
    animation: none;
    opacity: 0;
    will-change: auto;
  }
}
</style>
