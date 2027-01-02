<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Download, Flame, Sparkles } from '@lucide/vue'
import type { MisconceptionOverlayNode, MisconceptionOverlayResponse } from '../api/types'
import { triggerMarkdownDownload } from '../domain/studyExport'
import { buildTeachingFeedbackRoute } from '../domain/teachingFeedback'
import ContentSwapStage from './ContentSwapStage.vue'

const props = defineProps<{
  overlay: MisconceptionOverlayResponse
}>()

const router = useRouter()
const selectedId = ref<number | null>(null)
const markerId = `overlay-arrow-${Math.random().toString(36).slice(2, 8)}`

const topNodes = computed(() => props.overlay.nodes.slice(0, 8))
const nodeIds = computed(() => topNodes.value.map((n) => n.knowledgePointId))
const selectedNode = computed<MisconceptionOverlayNode | null>(() => {
  if (!topNodes.value.length) return null
  return topNodes.value.find((n) => n.knowledgePointId === selectedId.value) ?? topNodes.value[0]
})
const activeNodeId = computed(() => selectedNode.value?.knowledgePointId ?? selectedId.value)

function nodePosition(idx: number, total: number) {
  const cols = Math.min(4, Math.max(1, total))
  const row = Math.floor(idx / cols)
  const col = idx % cols
  return {
    x: 86 + col * 142,
    y: 48 + row * 78,
  }
}

function heatClass(heat: number): string {
  if (heat >= 70) return 'is-hot'
  if (heat >= 45) return 'is-warm'
  return 'is-calm'
}

function jumpMicroLesson(node: MisconceptionOverlayNode) {
  const routeTarget = buildTeachingFeedbackRoute('micro-lessons', {
    source: 'teaching-weak',
    ...(props.overlay.courseId ? { courseId: props.overlay.courseId } : {}),
    knowledgePointId: node.knowledgePointId,
    knowledgePointName: node.knowledgePointName,
    mistakeHint: node.commonErrorType,
  })
  void router.push(routeTarget)
}

function jumpVariantFactory(node: MisconceptionOverlayNode) {
  const routeTarget = buildTeachingFeedbackRoute('question-bank', {
    source: 'teaching-weak',
    ...(props.overlay.courseId ? { courseId: props.overlay.courseId } : {}),
    knowledgePointId: node.knowledgePointId,
    knowledgePointName: node.knowledgePointName,
    mistakeHint: node.commonErrorType,
  })
  void router.push({
    path: routeTarget.path,
    query: {
      ...routeTarget.query,
      variantTopic: node.knowledgePointName,
    },
  })
}

function onNodeKeydown(event: KeyboardEvent, knowledgePointId: number) {
  if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    selectedId.value = knowledgePointId
  }
}

function exportBrief() {
  const lines = [
    `# 班级共性迷思干预简报（${props.overlay.courseName} · 近 ${props.overlay.days} 天）`,
    '',
    props.overlay.briefNotice,
    '',
    '| 知识点 | 热度 | 平均掌握度 | 错答人次 | 主要类型 |',
    '| --- | ---: | ---: | ---: | --- |',
    ...topNodes.value.map(
      (n) => `| ${n.knowledgePointName} | ${n.heatScore} | ${n.averageMastery.toFixed(1)}% | ${n.wrongCount} | ${n.commonErrorType} |`,
    ),
  ]
  triggerMarkdownDownload(lines.join('\n'), `misconception-brief-${new Date().toISOString().slice(0, 10)}.md`)
}
</script>

<template>
  <section
    v-if="topNodes.length"
    class="overlay-panel"
    data-testid="teaching-misconception-overlay"
    aria-label="班级共性迷思图谱热力叠加"
  >
    <header class="overlay-head">
      <div class="overlay-title-row">
        <Flame :size="16" aria-hidden="true" />
        <h2>班级共性迷思图谱热力叠加</h2>
        <span class="overlay-badge">匿名聚合 · 一键干预</span>
      </div>
      <button type="button" class="overlay-export-btn" data-testid="overlay-export-brief-btn" @click="exportBrief">
        <Download :size="13" aria-hidden="true" />
        <span>导出干预简报</span>
      </button>
    </header>

    <div class="overlay-grid">
      <svg class="overlay-svg" viewBox="0 0 600 180" role="img" aria-label="班级薄弱知识点热力拓扑">
        <defs>
          <marker
            :id="markerId"
            viewBox="0 0 10 10"
            refX="8"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto-start-reverse"
          >
            <path d="M 0 1 L 10 5 L 0 9 z" class="overlay-arrow-fill" />
          </marker>
        </defs>
        <g v-for="(edge, idx) in overlay.edges" :key="`e-${idx}`">
          <line
            v-if="topNodes.findIndex(n => n.knowledgePointId === edge.sourcePointId) >= 0 && topNodes.findIndex(n => n.knowledgePointId === edge.targetPointId) >= 0"
            :x1="nodePosition(topNodes.findIndex(n => n.knowledgePointId === edge.sourcePointId), topNodes.length).x"
            :y1="nodePosition(topNodes.findIndex(n => n.knowledgePointId === edge.sourcePointId), topNodes.length).y"
            :x2="nodePosition(topNodes.findIndex(n => n.knowledgePointId === edge.targetPointId), topNodes.length).x"
            :y2="nodePosition(topNodes.findIndex(n => n.knowledgePointId === edge.targetPointId), topNodes.length).y"
            :marker-end="`url(#${markerId})`"
            class="overlay-edge"
          />
        </g>
        <g
          v-for="(node, idx) in topNodes"
          :key="node.knowledgePointId"
          class="overlay-node"
          :class="[heatClass(node.heatScore), { 'is-selected': selectedNode?.knowledgePointId === node.knowledgePointId }]"
          :transform="`translate(${nodePosition(idx, topNodes.length).x}, ${nodePosition(idx, topNodes.length).y})`"
          tabindex="0"
          role="button"
          :aria-pressed="selectedNode?.knowledgePointId === node.knowledgePointId"
          :aria-label="`${node.knowledgePointName}，风险热度 ${node.heatScore}`"
          @click="selectedId = node.knowledgePointId"
          @keydown="onNodeKeydown($event, node.knowledgePointId)"
        >
          <title>{{ node.knowledgePointName }}（热度 {{ node.heatScore }}，错答 {{ node.wrongCount }} 人次）</title>
          <rect x="-58" y="-22" width="116" height="44" rx="10" />
          <text text-anchor="middle" y="-2" class="overlay-node-name">{{ node.knowledgePointName.slice(0, 7) }}</text>
          <text text-anchor="middle" y="14" class="overlay-node-score">热度 {{ node.heatScore }}</text>
        </g>
      </svg>

      <ContentSwapStage
        v-if="selectedNode"
        class="overlay-detail-stage"
        :swap-key="activeNodeId"
        :order="nodeIds"
        variant="slide"
      >
        <article class="overlay-detail" data-testid="overlay-selected-detail">
        <div class="overlay-detail-head">
          <strong>{{ selectedNode.knowledgePointName }}</strong>
          <span class="overlay-heat-pill" :class="heatClass(selectedNode.heatScore)">风险热度 {{ selectedNode.heatScore }}</span>
        </div>
        <p class="overlay-meta">
          平均掌握度 {{ selectedNode.averageMastery.toFixed(1) }}% · 错答 {{ selectedNode.wrongCount }} 人次 · {{ selectedNode.commonErrorType }}
        </p>
        <p v-if="selectedNode.stuckTriple" class="overlay-triple">高频卡壳：{{ selectedNode.stuckTriple }}</p>
        <div class="overlay-actions">
          <button type="button" class="overlay-btn-primary" data-testid="overlay-micro-btn" @click="jumpMicroLesson(selectedNode)">
            <Sparkles :size="13" aria-hidden="true" />
            <span>预填纠偏微课</span>
          </button>
          <button type="button" class="overlay-btn-outline" data-testid="overlay-variant-btn" @click="jumpVariantFactory(selectedNode)">
            <span>直达变式题工厂</span>
          </button>
        </div>
        </article>
      </ContentSwapStage>
    </div>

    <p v-if="!overlay.edges.length" class="overlay-edge-hint">当前高频薄弱知识点间暂无直接先修传导边（仅展示真实先修拓扑关系）。</p>
    <p class="overlay-notice">{{ overlay.briefNotice }}</p>
  </section>
</template>

<style scoped>
.overlay-panel {
  display: grid;
  gap: 12px;
  padding: var(--card-padding);
  border-radius: var(--radius-md);
  border: 1px solid var(--border-default);
  background: var(--surface);
}
.overlay-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.overlay-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text);
}
.overlay-title-row h2 {
  margin: 0;
  font-size: var(--fs-title-sm);
}
.overlay-badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.overlay-export-btn,
.overlay-btn-outline,
.overlay-btn-primary {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.overlay-export-btn,
.overlay-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text);
}
.overlay-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}
.overlay-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(240px, 1fr);
  gap: 12px;
  align-items: stretch;
}
.overlay-svg {
  width: 100%;
  height: auto;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.overlay-edge {
  stroke: var(--border-strong);
  stroke-width: 1.5;
  stroke-dasharray: 4 3;
}
.overlay-arrow-fill {
  fill: var(--border-strong);
}
.overlay-node {
  cursor: pointer;
}
.overlay-node:focus-visible {
  outline: none;
}
.overlay-node:focus-visible rect {
  stroke: var(--accent-strong);
  stroke-width: 2.5;
}
.overlay-edge-hint {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-subtle);
}
.overlay-node rect {
  fill: var(--surface);
  stroke: var(--border-default);
  stroke-width: 1.5;
}
.overlay-node.is-hot rect {
  fill: color-mix(in srgb, var(--danger) 14%, var(--surface));
  stroke: var(--danger);
}
.overlay-node.is-warm rect {
  fill: color-mix(in srgb, var(--warning) 16%, var(--surface));
  stroke: var(--warning);
}
.overlay-node.is-calm rect {
  fill: var(--accent-soft);
  stroke: var(--accent);
}
.overlay-node.is-selected rect {
  stroke-width: 2.5;
}
.overlay-node-name {
  font-size: var(--fs-caption);
  font-weight: 600;
  fill: var(--text);
}
.overlay-node-score {
  font-size: var(--fs-caption);
  fill: var(--text-muted);
}
.overlay-detail-stage {
  display: flex;
  min-width: 0;
}
.overlay-detail-stage :deep(.content-swap-body) {
  display: flex;
  flex: 1;
  min-width: 0;
}
.overlay-detail {
  flex: 1;
  display: grid;
  align-content: start;
  gap: 8px;
  padding: 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.overlay-detail-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-body);
}
.overlay-heat-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.overlay-heat-pill.is-hot {
  background: color-mix(in srgb, var(--danger) 14%, transparent);
  color: var(--danger);
}
.overlay-heat-pill.is-warm {
  background: color-mix(in srgb, var(--warning) 16%, transparent);
  color: var(--warning);
}
.overlay-heat-pill.is-calm {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.overlay-meta,
.overlay-triple,
.overlay-notice {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.overlay-triple {
  color: var(--accent-strong);
}
.overlay-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 4px;
}
@media (max-width: 900px) {
  .overlay-grid {
    grid-template-columns: 1fr;
  }
}
</style>
