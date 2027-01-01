<script setup lang="ts">
import { computed } from 'vue'
import { ArrowUpRight, Network } from '@lucide/vue'
import type { MicroLessonTriple } from '../api/types'

const props = withDefaults(defineProps<{
  graphEntity?: string
  triples: ReadonlyArray<MicroLessonTriple>
  activeIndex?: number | null
}>(), {
  graphEntity: '',
  activeIndex: 0,
})

const emit = defineEmits<{
  'select-triple': [index: number]
  'open-graph': [entity: string]
}>()

const visibleTriples = computed(() => (props.triples ?? []).slice(0, 6))

const centerEntity = computed(() => {
  const explicit = (props.graphEntity || '').trim()
  if (explicit) return explicit
  return visibleTriples.value[0]?.subject || '核心概念'
})

interface NodeCoord {
  id: string
  label: string
  x: number
  y: number
  isCenter: boolean
}

interface EdgeDiagram {
  index: number
  triple: MicroLessonTriple
  x1: number
  y1: number
  x2: number
  y2: number
  mx: number
  my: number
  active: boolean
}

function shortLabel(raw: string, limit = 11): string {
  const clean = (raw || '').trim()
  return clean.length > limit ? `${clean.slice(0, limit - 1)}…` : clean
}

const layout = computed(() => {
  const cx = 340
  const cy = 116
  const hub = centerEntity.value
  const peerNames: string[] = []
  const seen = new Set<string>([hub])

  for (const t of visibleTriples.value) {
    for (const candidate of [t.subject, t.object]) {
      const name = (candidate || '').trim()
      if (name && !seen.has(name)) {
        seen.add(name)
        peerNames.push(name)
      }
    }
  }

  const coords = new Map<string, NodeCoord>()
  coords.set(hub, { id: hub, label: shortLabel(hub, 12), x: cx, y: cy, isCenter: true })

  const total = Math.max(1, peerNames.length)
  const rx = 228
  const ry = 76
  peerNames.forEach((name, idx) => {
    const angle = -Math.PI / 2 + (idx * 2 * Math.PI) / total
    const x = Math.round(cx + rx * Math.cos(angle))
    const y = Math.round(cy + ry * Math.sin(angle))
    coords.set(name, { id: name, label: shortLabel(name, 11), x, y, isCenter: false })
  })

  const edges: EdgeDiagram[] = visibleTriples.value.map((triple, index) => {
    const src = coords.get(triple.subject) ?? { id: triple.subject, label: shortLabel(triple.subject), x: cx - 120, y: cy, isCenter: false }
    const dst = coords.get(triple.object) ?? { id: triple.object, label: shortLabel(triple.object), x: cx + 120, y: cy, isCenter: false }
    const dx = dst.x - src.x
    const dy = dst.y - src.y
    const dist = Math.max(1, Math.hypot(dx, dy))
    const padStart = 42
    const padEnd = 46
    const x1 = dist > padStart + padEnd ? Math.round(src.x + (dx / dist) * padStart) : src.x
    const y1 = dist > padStart + padEnd ? Math.round(src.y + (dy / dist) * padStart) : src.y
    const x2 = dist > padStart + padEnd ? Math.round(dst.x - (dx / dist) * padEnd) : dst.x
    const y2 = dist > padStart + padEnd ? Math.round(dst.y - (dy / dist) * padEnd) : dst.y
    return {
      index,
      triple,
      x1,
      y1,
      x2,
      y2,
      mx: Math.round((x1 + x2) / 2),
      my: Math.round((y1 + y2) / 2),
      active: props.activeIndex === index,
    }
  })

  return {
    nodes: Array.from(coords.values()),
    edges,
  }
})
</script>

<template>
  <div
    v-if="visibleTriples.length"
    class="ml-topology"
    data-testid="micro-lesson-topology"
  >
    <div class="ml-topology-bar">
      <span class="ml-topology-title">
        <Network :size="14" aria-hidden="true" />
        <span>本节局部证据关系拓扑（点击关系联动正文定位）</span>
      </span>
      <button
        type="button"
        class="ml-topology-open-btn"
        data-testid="micro-topology-open-graph"
        @click="emit('open-graph', centerEntity)"
      >
        <span>在完整知识图谱中打开</span>
        <ArrowUpRight :size="13" aria-hidden="true" />
      </button>
    </div>

    <div class="ml-topology-stage">
      <svg
        class="ml-topology-svg"
        viewBox="0 0 680 232"
        role="img"
        :aria-label="`微课局部知识图谱拓扑：中心概念 ${centerEntity}，共 ${visibleTriples.length} 条关系`"
      >
        <defs>
          <marker
            id="ml-topo-arrow"
            viewBox="0 0 10 10"
            refX="8"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto-start-reverse"
          >
            <path d="M 0 1 L 10 5 L 0 9 z" class="ml-svg-arrow" />
          </marker>
          <marker
            id="ml-topo-arrow-active"
            viewBox="0 0 10 10"
            refX="8"
            refY="5"
            markerWidth="7"
            markerHeight="7"
            orient="auto-start-reverse"
          >
            <path d="M 0 1 L 10 5 L 0 9 z" class="ml-svg-arrow-active" />
          </marker>
        </defs>

        <g
          v-for="edge in layout.edges"
          :key="`edge-${edge.index}`"
          class="ml-svg-edge-group"
          :class="{ 'is-active': edge.active }"
          @click="emit('select-triple', edge.index)"
        >
          <line
            :x1="edge.x1"
            :y1="edge.y1"
            :x2="edge.x2"
            :y2="edge.y2"
            class="ml-svg-line"
            :marker-end="edge.active ? 'url(#ml-topo-arrow-active)' : 'url(#ml-topo-arrow)'"
          />
          <rect
            :x="edge.mx - 34"
            :y="edge.my - 11"
            width="68"
            height="22"
            rx="11"
            class="ml-svg-pred-bg"
          />
          <text
            :x="edge.mx"
            :y="edge.my + 4"
            text-anchor="middle"
            class="ml-svg-pred-text"
          >{{ shortLabel(edge.triple.predicate, 6) }}</text>
        </g>

        <g
          v-for="node in layout.nodes"
          :key="node.id"
          class="ml-svg-node-group"
          :class="{ 'is-center': node.isCenter }"
        >
          <rect
            :x="node.x - 58"
            :y="node.y - 17"
            width="116"
            height="34"
            rx="17"
            class="ml-svg-node-rect"
          />
          <text
            :x="node.x"
            :y="node.y + 4"
            text-anchor="middle"
            class="ml-svg-node-text"
          >{{ node.label }}</text>
        </g>
      </svg>
    </div>

    <div class="ml-topology-chips" role="list" aria-label="本节图谱三元组联动选择">
      <button
        v-for="(item, idx) in visibleTriples"
        :key="`${item.subject}-${item.predicate}-${item.object}-${idx}`"
        type="button"
        role="listitem"
        class="ml-topology-chip"
        :class="{ 'is-active': activeIndex === idx }"
        :aria-pressed="activeIndex === idx"
        :data-testid="`micro-topology-edge-${idx}`"
        @click="emit('select-triple', idx)"
      >
        <span>{{ item.subject }} → {{ item.predicate }} → {{ item.object }}</span>
      </button>
    </div>
  </div>
</template>

<style scoped>
.ml-topology {
  display: grid;
  gap: 10px;
  padding: 12px 14px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.ml-topology-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.ml-topology-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.ml-topology-open-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid transparent;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}

.ml-topology-open-btn:hover {
  border-color: var(--border-focus);
}

.ml-topology-stage {
  width: 100%;
  overflow-x: auto;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.ml-topology-svg {
  display: block;
  width: 100%;
  min-width: 520px;
  height: auto;
  max-height: 220px;
}

.ml-svg-arrow {
  fill: var(--text-subtle);
}

.ml-svg-arrow-active {
  fill: var(--accent);
}

.ml-svg-edge-group {
  cursor: pointer;
}

.ml-svg-line {
  stroke: var(--border-default);
  stroke-width: 1.75;
}

.ml-svg-edge-group.is-active .ml-svg-line {
  stroke: var(--accent);
  stroke-width: 2.5;
}

.ml-svg-pred-bg {
  fill: var(--surface);
  stroke: var(--border-soft);
  stroke-width: 1;
}

.ml-svg-edge-group.is-active .ml-svg-pred-bg {
  fill: var(--accent-soft);
  stroke: var(--accent);
}

.ml-svg-pred-text {
  fill: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.ml-svg-edge-group.is-active .ml-svg-pred-text {
  fill: var(--accent-strong);
}

.ml-svg-node-rect {
  fill: var(--surface);
  stroke: var(--border-default);
  stroke-width: 1.25;
}

.ml-svg-node-group.is-center .ml-svg-node-rect {
  fill: var(--accent-soft);
  stroke: var(--accent);
  stroke-width: 1.75;
}

.ml-svg-node-text {
  fill: var(--text);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.ml-svg-node-group.is-center .ml-svg-node-text {
  fill: var(--accent-strong);
}

.ml-topology-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ml-topology-chip {
  display: inline-flex;
  align-items: center;
  padding: 4px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  text-align: left;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.ml-topology-chip:hover,
.ml-topology-chip.is-active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
  font-weight: 600;
}
</style>
