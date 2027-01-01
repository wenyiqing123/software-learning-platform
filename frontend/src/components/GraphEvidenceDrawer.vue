<script setup lang="ts">
import { ChevronDown, Database, Sparkles, X } from '@lucide/vue'
import type { TripleProvenance } from '../api/types'
import { formatQualifierKindLabel, formatTripleProvenanceSource, formatTripleProvenanceSubject } from '../domain/citationAlignment'

export interface EvidenceTriple {
  subject: string
  predicate: string
  object: string
  score?: number
  provenance?: TripleProvenance | null
}
const props = withDefaults(defineProps<{ node?: string; triples?: EvidenceTriple[]; title?: string; emptyText?: string }>(), { node: '', triples: () => [], title: '证据三元组', emptyText: '当前真实图谱响应没有可展示的证据三元组。' })
const open = defineModel<boolean>({ default: false })
const emit = defineEmits<{ ask: [entity: string] }>()

function hasProvenance(triple: EvidenceTriple): boolean {
  const p = triple.provenance
  if (!p) return false
  return Boolean(formatTripleProvenanceSubject(p) || formatTripleProvenanceSource(p) || p.evidenceQuote?.trim() || p.qualifiers?.length)
}
</script>

<template>
  <aside class="evidence-drawer" :class="{ open }" aria-label="图谱证据详情">
    <header class="evidence-drawer-heading"><h3><Database :size="16" />{{ title }}</h3><button v-if="open" class="icon-button" aria-label="关闭证据详情" title="关闭" @click="open = false"><X :size="16" /></button><button v-else class="icon-button" type="button" aria-label="查看详情" title="查看证据详情" :aria-expanded="open" @click="open = true"><ChevronDown :size="17" /></button></header>
    <Transition name="evidence-drawer-reveal">
      <div v-if="open" class="evidence-drawer-body">
        <p v-if="node" class="evidence-focus">当前节点：<strong>{{ node }}</strong></p>
        <div v-if="props.triples.length" class="evidence-triples">
          <article
            v-for="(triple, idx) in props.triples"
            :key="triple.subject + triple.predicate + triple.object"
            class="evidence-triple-card"
            :style="{ '--triple-stagger': `${Math.min(idx * 35, 175)}ms` }"
          >
            <strong>{{ triple.subject }}</strong><span>{{ triple.predicate }}</span><strong>{{ triple.object }}</strong>
            <small v-if="triple.score !== undefined">证据分 {{ Number(triple.score).toFixed(3) }}</small>
            <div v-if="hasProvenance(triple)" class="evidence-provenance-box" data-testid="evidence-provenance-box">
              <div class="evidence-provenance-head">
                <span v-if="formatTripleProvenanceSubject(triple.provenance)" class="evidence-subject-badge" data-testid="evidence-subject-badge">
                  {{ formatTripleProvenanceSubject(triple.provenance) }}
                </span>
                <div v-if="formatTripleProvenanceSource(triple.provenance)" class="evidence-provenance-source">
                  课件溯源 · {{ formatTripleProvenanceSource(triple.provenance) }}
                </div>
              </div>
              <div v-if="triple.provenance?.qualifiers?.length" class="evidence-qualifier-list">
                <span
                  v-for="(q, qIdx) in triple.provenance.qualifiers"
                  :key="`${q.kind}-${qIdx}`"
                  class="evidence-qualifier-pill"
                >
                  [{{ formatQualifierKindLabel(q.kind) }}] {{ q.text }}
                </span>
              </div>
              <p v-if="triple.provenance?.evidenceQuote" class="evidence-provenance-quote">
                “{{ triple.provenance.evidenceQuote }}”
              </p>
            </div>
          </article>
        </div>
        <p v-else class="evidence-empty">{{ props.emptyText }}</p>
        <button v-if="node && props.triples.length" class="text-button" type="button" @click="emit('ask', node)"><Sparkles :size="14" />围绕此节点提问</button>
      </div>
    </Transition>
  </aside>
</template>

<style scoped>
.evidence-drawer {
  padding: 12px 16px;
}

.evidence-focus,
.evidence-empty {
  min-width: 0;
  overflow-wrap: anywhere;
}

.evidence-drawer-reveal-enter-active {
  transition: opacity 220ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1)), transform 220ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1));
}

.evidence-drawer-reveal-leave-active {
  transition: opacity 160ms cubic-bezier(0.4, 0, 1, 1), transform 160ms cubic-bezier(0.4, 0, 1, 1);
}

.evidence-drawer-reveal-enter-from,
.evidence-drawer-reveal-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}

.evidence-triple-card {
  animation: triple-row-enter 260ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1)) var(--triple-stagger, 0ms) backwards;
}

.evidence-provenance-box {
  grid-column: 1 / -1;
  display: grid;
  gap: 4px;
  min-width: 0;
  margin-top: 6px;
  padding: 6px 8px;
  background: var(--surface-soft);
  border-left: 2px solid var(--accent);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.evidence-provenance-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.evidence-subject-badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.evidence-provenance-source {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.evidence-qualifier-list {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.evidence-qualifier-pill {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.evidence-provenance-quote {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

@keyframes triple-row-enter {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .evidence-drawer-reveal-enter-active,
  .evidence-drawer-reveal-leave-active {
    transition: none;
  }
  .evidence-triple-card {
    animation: none;
  }
}

@media (max-width: 620px) {
  .evidence-drawer {
    padding: var(--card-padding);
  }
}
</style>
