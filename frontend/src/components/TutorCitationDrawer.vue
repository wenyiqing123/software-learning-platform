<script setup lang="ts">
import { Database, Network, Sparkles, X } from '@lucide/vue'
import {
  formatQualifierKindLabel,
  formatTripleProvenanceSource,
  type NormalizedCitationTriple,
} from '../domain/citationAlignment'

export interface InspectedCitationState {
  index: number
  triple: NormalizedCitationTriple
  allTriples: NormalizedCitationTriple[]
  entity: string
}

defineProps<{
  citation: InspectedCitationState
}>()

const emit = defineEmits<{
  close: []
  ask: [entity: string]
  'open-graph': [entity: string]
}>()
</script>

<template>
  <aside
    class="tutor-citation-drawer"
    data-testid="tutor-citation-drawer"
    aria-label="引文关联知识图谱证据"
  >
    <header class="tutor-citation-drawer-head">
      <div class="tutor-citation-drawer-title">
        <Database :size="15" aria-hidden="true" />
        <strong>引文 [{{ citation.index }}] 证据详情</strong>
      </div>
      <button
        type="button"
        class="icon-button"
        aria-label="关闭引文详情抽屉"
        data-testid="tutor-citation-close"
        @click="emit('close')"
      >
        <X :size="15" />
      </button>
    </header>
    <div class="tutor-citation-drawer-body">
      <div class="tutor-citation-focus-card">
        <span class="tutor-citation-focus-badge">当前聚焦概念</span>
        <strong>{{ citation.entity }}</strong>
        <div class="tutor-citation-triple-spotlight">
          <span>{{ citation.triple.subject }}</span>
          <em>— {{ citation.triple.predicate }} —</em>
          <span>{{ citation.triple.object }}</span>
        </div>
        <div
          v-if="formatTripleProvenanceSource(citation.triple.provenance) || citation.triple.provenance?.evidenceQuote || citation.triple.provenance?.qualifiers?.length"
          class="tutor-citation-provenance"
          data-testid="tutor-citation-provenance"
        >
          <span v-if="formatTripleProvenanceSource(citation.triple.provenance)" class="tutor-citation-provenance-source">
            课件溯源 · {{ formatTripleProvenanceSource(citation.triple.provenance) }}
          </span>
          <div v-if="citation.triple.provenance?.qualifiers?.length" class="tutor-citation-qualifiers">
            <span
              v-for="(q, qIdx) in citation.triple.provenance.qualifiers"
              :key="`${q.kind}-${qIdx}`"
              class="tutor-citation-qualifier-pill"
            >
              [{{ formatQualifierKindLabel(q.kind) }}] {{ q.text }}
            </span>
          </div>
          <p v-if="citation.triple.provenance?.evidenceQuote" class="tutor-citation-provenance-quote">
            “{{ citation.triple.provenance.evidenceQuote }}”
          </p>
        </div>
        <div class="tutor-citation-focus-actions">
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="tutor-citation-ask"
            @click="emit('ask', citation.entity)"
          >
            <Sparkles :size="13" /><span>围绕此节点追问</span>
          </button>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="tutor-citation-graph"
            @click="emit('open-graph', citation.entity)"
          >
            <Network :size="13" /><span>查看图谱邻域</span>
          </button>
        </div>
      </div>

      <div class="tutor-citation-list-section">
        <small>本次检索全部图谱证据（{{ citation.allTriples.length }}）</small>
        <ul class="tutor-citation-list">
          <li
            v-for="t in citation.allTriples"
            :key="t.index"
            class="tutor-citation-row"
            :class="{ active: t.index === citation.index }"
          >
            <span class="tutor-citation-idx">[{{ t.index }}]</span>
            <div>
              <strong>{{ t.subject }}</strong>
              <em> — {{ t.predicate }} — </em>
              <span>{{ t.object }}</span>
            </div>
          </li>
        </ul>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.tutor-citation-drawer {
  width: 312px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--surface-soft);
  border-left: 1px solid var(--border-default);
}

.tutor-citation-drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-soft);
}

.tutor-citation-drawer-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
  overflow-wrap: anywhere;
}

.tutor-citation-drawer-title svg {
  color: var(--accent);
}

.tutor-citation-drawer-body {
  flex: 1;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.tutor-citation-focus-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.tutor-citation-focus-badge {
  align-self: flex-start;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-citation-focus-card > strong {
  font-size: var(--fs-reading);
  color: var(--text);
}

.tutor-citation-triple-spotlight {
  min-width: 0;
  padding: 8px 12px;
  background: var(--surface-tint);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
  line-height: 1.5;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-citation-triple-spotlight em {
  color: var(--accent-strong);
  font-style: normal;
  font-weight: 600;
}

.tutor-citation-provenance {
  display: grid;
  gap: 5px;
  min-width: 0;
  padding: 8px 10px;
  background: var(--surface-soft);
  border-left: 2px solid var(--accent);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.tutor-citation-provenance-source {
  color: var(--accent-strong);
  font-weight: 600;
}

.tutor-citation-qualifiers {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.tutor-citation-qualifier-pill {
  padding: 1px 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.tutor-citation-provenance-quote {
  margin: 0;
  color: var(--text-muted);
}

.tutor-citation-focus-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-citation-list-section > small {
  display: block;
  margin-bottom: 8px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutor-citation-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tutor-citation-row {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  min-width: 0;
  padding: 8px 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.tutor-citation-row.active {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.tutor-citation-row em {
  color: var(--text-muted);
  font-style: normal;
}

.tutor-citation-idx {
  color: var(--accent-strong);
  font-family: var(--font-mono);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 1180px) {
  .tutor-citation-drawer {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    z-index: 25;
    width: min(320px, 88%);
    box-shadow: var(--shadow-md);
  }
}

@media (max-width: 620px) {
  .tutor-citation-drawer {
    width: 100%;
  }

  .tutor-citation-drawer-body,
  .tutor-citation-focus-card {
    padding: var(--card-padding);
  }
}
</style>
