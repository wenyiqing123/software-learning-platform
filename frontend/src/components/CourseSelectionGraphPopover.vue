<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowUpRight, Database, Network, Sparkles, X } from '@lucide/vue'
import { apiError, type GraphResponse, type TripleProvenance } from '../api/client'
import { courseDomainApi } from '../api/domainServices'
import { formatTripleProvenanceSource, formatTripleProvenanceSubject } from '../domain/citationAlignment'

interface PopoverTriple {
  subject: string
  predicate: string
  object: string
  score?: number
  provenance?: TripleProvenance | null
}

const props = defineProps<{
  open: boolean
  entity: string
}>()

const emit = defineEmits<{
  close: []
  'open-graph': [entity: string]
  'ask-tutor': [entity: string]
}>()

const loading = ref(false)
const error = ref('')
const available = ref(false)
const triples = ref<PopoverTriple[]>([])
let reqSeq = 0

const normalizedTerm = computed(() => props.entity.trim().slice(0, 80))

async function lookupGraphTerm() {
  const term = normalizedTerm.value
  const seq = ++reqSeq
  if (!props.open || !term) {
    loading.value = false
    error.value = ''
    triples.value = []
    available.value = false
    return
  }
  loading.value = true
  error.value = ''
  triples.value = []
  available.value = false
  try {
    const data = await courseDomainApi.getEntityGraph<GraphResponse>(term)
    if (seq !== reqSeq) return
    available.value = Boolean(data?.available)
    const rawEvidence = Array.isArray(data?.evidence) ? data.evidence : []
    const parsed: PopoverTriple[] = []
    for (const item of rawEvidence) {
      if (item && typeof item === 'object') {
        const cand = item as Partial<PopoverTriple>
        if (typeof cand.subject === 'string' && typeof cand.predicate === 'string' && typeof cand.object === 'string') {
          parsed.push({
            subject: cand.subject,
            predicate: cand.predicate,
            object: cand.object,
            score: cand.score,
            provenance: cand.provenance ?? null,
          })
        }
      }
      if (parsed.length >= 5) break
    }
    if (!parsed.length && Array.isArray(data?.edges)) {
      for (const edge of data.edges.slice(0, 5)) {
        parsed.push({
          subject: edge.source,
          predicate: edge.label,
          object: edge.target,
          score: edge.score,
        })
      }
    }
    triples.value = parsed
  } catch (cause) {
    if (seq !== reqSeq) return
    error.value = apiError(cause, '知识图谱服务暂不可用，请确认 Python Bridge 与图数据库已启动。')
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function onKeydown(event: KeyboardEvent) {
  if (props.open && event.key === 'Escape') {
    emit('close')
  }
}

watch(() => [props.open, normalizedTerm.value] as const, () => {
  void lookupGraphTerm()
}, { immediate: true })

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => {
  reqSeq++
  window.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="selection-graph-fade">
      <aside
        v-if="open && normalizedTerm"
        class="selection-graph-popover no-print"
        data-testid="course-selection-graph-popover"
        role="dialog"
        :aria-label="`「${normalizedTerm}」图谱证据速查`"
      >
        <header class="selection-graph-head">
          <div class="selection-graph-title">
            <Database :size="15" aria-hidden="true" />
            <strong>图谱证据速查：{{ normalizedTerm }}</strong>
          </div>
          <button type="button" class="icon-button" aria-label="关闭图谱证据速查" @click="emit('close')">
            <X :size="15" />
          </button>
        </header>

        <div class="selection-graph-body">
          <p v-if="loading" class="selection-graph-state" role="status">正在检索图空间三元组证据…</p>
          <div v-else-if="error" class="selection-graph-error" role="alert">
            <span>{{ error }}</span>
            <button type="button" class="text-button" @click="lookupGraphTerm">重试</button>
          </div>
          <ul v-else-if="triples.length" class="selection-graph-list">
            <li v-for="(item, idx) in triples" :key="`${item.subject}-${item.predicate}-${item.object}-${idx}`" class="selection-graph-item">
              <div class="selection-triple-line">
                <strong>{{ item.subject }}</strong>
                <span class="selection-triple-rel">{{ item.predicate }}</span>
                <strong>{{ item.object }}</strong>
              </div>
              <div
                v-if="item.provenance && (formatTripleProvenanceSubject(item.provenance) || formatTripleProvenanceSource(item.provenance))"
                class="selection-triple-meta"
              >
                <span v-if="formatTripleProvenanceSubject(item.provenance)" class="selection-subject-tag">
                  {{ formatTripleProvenanceSubject(item.provenance) }}
                </span>
                <span v-if="formatTripleProvenanceSource(item.provenance)">
                  {{ formatTripleProvenanceSource(item.provenance) }}
                </span>
              </div>
              <p v-if="item.provenance?.evidenceQuote" class="selection-triple-quote">
                “{{ item.provenance.evidenceQuote }}”
              </p>
            </li>
          </ul>
          <p v-else class="selection-graph-state">
            {{ available ? `当前图空间未检索到“${normalizedTerm}”的直接三元组，可尝试框选更精炼的核心概念词。` : '图谱暂无可展示的直接证据。' }}
          </p>
        </div>

        <footer class="selection-graph-foot">
          <button type="button" class="button button-dark button-small" data-testid="selection-graph-open-full" @click="emit('open-graph', normalizedTerm)">
            <Network :size="13" aria-hidden="true" />
            <span>打开完整图谱</span>
            <ArrowUpRight :size="13" aria-hidden="true" />
          </button>
          <button type="button" class="button button-outline button-small" @click="emit('ask-tutor', normalizedTerm)">
            <Sparkles :size="13" aria-hidden="true" />
            <span>结合此词问助教</span>
          </button>
        </footer>
      </aside>
    </Transition>
  </Teleport>
</template>

<style scoped>
.selection-graph-popover {
  position: fixed;
  right: 20px;
  bottom: 20px;
  z-index: var(--z-floating-popover);
  display: grid;
  gap: 10px;
  width: min(388px, calc(100vw - 24px));
  max-height: min(68dvh, 480px);
  padding: 14px 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-md);
}
.selection-graph-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--border-soft);
}
.selection-graph-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
}
.selection-graph-title strong {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.selection-graph-body {
  overflow-y: auto;
  overscroll-behavior: contain;
  min-height: 48px;
  max-height: 310px;
}
.selection-graph-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}
.selection-graph-item {
  display: grid;
  gap: 4px;
  padding: 8px 10px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}
.selection-triple-line {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  color: var(--text);
}
.selection-triple-rel {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.selection-triple-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.selection-subject-tag {
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--accent-strong);
  font-weight: 600;
}
.selection-triple-quote {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}
.selection-graph-state {
  margin: 0;
  padding: 8px 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.55;
}
.selection-graph-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: var(--fs-caption);
}
.selection-graph-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}
.selection-graph-fade-enter-active {
  transition: opacity 180ms var(--ease-out-expo), transform 180ms var(--ease-out-expo);
}
.selection-graph-fade-leave-active {
  transition: opacity 140ms ease, transform 140ms ease;
}
.selection-graph-fade-enter-from,
.selection-graph-fade-leave-to {
  opacity: 0;
  transform: translateY(8px);
}
@media (max-width: 620px) {
  .selection-graph-popover {
    right: 12px;
    left: 12px;
    bottom: 12px;
    width: auto;
  }
}
@media (prefers-reduced-motion: reduce) {
  .selection-graph-fade-enter-active,
  .selection-graph-fade-leave-active {
    transition: none;
  }
}
</style>
