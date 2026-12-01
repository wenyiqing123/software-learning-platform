<script setup lang="ts">
import { ChevronDown, Database, Sparkles, X } from '@lucide/vue'

export interface EvidenceTriple { subject: string; predicate: string; object: string; score?: number }
const props = withDefaults(defineProps<{ node?: string; triples?: EvidenceTriple[]; title?: string; emptyText?: string }>(), { node: '', triples: () => [], title: '证据三元组', emptyText: '当前真实图谱响应没有可展示的证据三元组。' })
const open = defineModel<boolean>({ default: false })
const emit = defineEmits<{ ask: [entity: string] }>()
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
