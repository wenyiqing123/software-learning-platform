<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { Check, Copy, GitBranch } from '@lucide/vue'
import { alignSentenceCitations, splitMarkdownLineIntoSentences, type NormalizedCitationTriple } from '../domain/citationAlignment'
import { parseInlineMarkdown, parseSimpleMarkdown, type InlineSpan } from '../domain/markdown'
import CitationInlinePopover from './CitationInlinePopover.vue'
const MermaidDiagram = defineAsyncComponent(() => import('./MermaidDiagram.vue'))

const props = withDefaults(defineProps<{
  content?: string
  citations?: NormalizedCitationTriple[]
  streaming?: boolean
}>(), {
  content: '',
  citations: () => [],
  streaming: false,
})

const emit = defineEmits<{
  'select-citation': [index: number]
  'open-graph': [entity: string]
}>()

const blocks = computed(() => parseSimpleMarkdown(props.content))
const copyResult = ref<{ index: number; text: string; status: '已复制' | '复制失败' }>()

const citationMap = computed(() => {
  const map = new Map<number, NormalizedCitationTriple>()
  for (const triple of props.citations || []) {
    map.set(triple.index, triple)
  }
  return map
})

interface AlignedSentence {
  spans: InlineSpan[]
  citationIndices: number[]
}

const alignedLineCache = new Map<string, AlignedSentence[]>()
const ALIGNED_CACHE_LIMIT = 256

watch(
  () => props.citations,
  () => {
    alignedLineCache.clear()
  },
  { deep: false },
)

function buildAlignedSentences(line: string): AlignedSentence[] {
  const list = props.citations || []
  if (!list.length) {
    return [{ spans: parseInlineMarkdown(line), citationIndices: [] }]
  }
  const cached = alignedLineCache.get(line)
  if (cached) return cached
  const computed = splitMarkdownLineIntoSentences(line).map((sentence) => ({
    spans: parseInlineMarkdown(sentence),
    citationIndices: alignSentenceCitations(sentence, list),
  }))
  if (alignedLineCache.size >= ALIGNED_CACHE_LIMIT) {
    const oldest = alignedLineCache.keys().next().value
    if (oldest !== undefined) alignedLineCache.delete(oldest)
  }
  alignedLineCache.set(line, computed)
  return computed
}

function triplePreview(index: number): string {
  const triple = citationMap.value.get(index)
  if (!triple) return ''
  return `${triple.subject} — ${triple.predicate} — ${triple.object}`
}

async function copyCode(index: number, text: string) {
  try {
    await navigator.clipboard.writeText(text)
    copyResult.value = { index, text, status: '已复制' }
  } catch {
    copyResult.value = { index, text, status: '复制失败' }
  }
}
</script>

<template>
  <div class="markdown-content">
    <template v-for="(block, index) in blocks" :key="index">
      <h3 v-if="block.kind === 'heading' && block.level === 3">
        <template v-for="(span, sIdx) in parseInlineMarkdown(block.text)" :key="sIdx">
          <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
          <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
          <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
          <template v-else>{{ span.text }}</template>
        </template>
        <span v-if="streaming && index === blocks.length - 1" class="streaming-cursor" aria-hidden="true"></span>
      </h3>

      <h4 v-else-if="block.kind === 'heading' && block.level === 4">
        <template v-for="(span, sIdx) in parseInlineMarkdown(block.text)" :key="sIdx">
          <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
          <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
          <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
          <template v-else>{{ span.text }}</template>
        </template>
        <span v-if="streaming && index === blocks.length - 1" class="streaming-cursor" aria-hidden="true"></span>
      </h4>

      <p v-else-if="block.kind === 'paragraph'">
        <template v-for="(line, lineIndex) in block.lines" :key="lineIndex">
          <br v-if="lineIndex">
          <template v-for="(sent, sentIdx) in buildAlignedSentences(line)" :key="`${lineIndex}-${sentIdx}`">
            <template v-for="(span, sIdx) in sent.spans" :key="sIdx">
              <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
              <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
              <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
              <template v-else>{{ span.text }}</template>
            </template>
            <CitationInlinePopover
              v-for="cIdx in sent.citationIndices"
              :key="`c-${cIdx}`"
              :index="cIdx"
              :triple="citationMap.get(cIdx)"
              :preview="triplePreview(cIdx)"
              @select-citation="emit('select-citation', $event)"
              @open-graph="emit('open-graph', $event)"
            />
          </template>
          <span v-if="streaming && index === blocks.length - 1 && lineIndex === block.lines.length - 1" class="streaming-cursor" aria-hidden="true"></span>
        </template>
      </p>

      <ol v-else-if="block.kind === 'list' && block.ordered">
        <li v-for="(line, lineIndex) in block.lines" :key="lineIndex">
          <template v-for="(sent, sentIdx) in buildAlignedSentences(line)" :key="`${lineIndex}-${sentIdx}`">
            <template v-for="(span, sIdx) in sent.spans" :key="sIdx">
              <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
              <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
              <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
              <template v-else>{{ span.text }}</template>
            </template>
            <CitationInlinePopover
              v-for="cIdx in sent.citationIndices"
              :key="`c-${cIdx}`"
              :index="cIdx"
              :triple="citationMap.get(cIdx)"
              :preview="triplePreview(cIdx)"
              @select-citation="emit('select-citation', $event)"
              @open-graph="emit('open-graph', $event)"
            />
          </template>
          <span v-if="streaming && index === blocks.length - 1 && lineIndex === block.lines.length - 1" class="streaming-cursor" aria-hidden="true"></span>
        </li>
      </ol>

      <ul v-else-if="block.kind === 'list'">
        <li v-for="(line, lineIndex) in block.lines" :key="lineIndex">
          <template v-for="(sent, sentIdx) in buildAlignedSentences(line)" :key="`${lineIndex}-${sentIdx}`">
            <template v-for="(span, sIdx) in sent.spans" :key="sIdx">
              <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
              <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
              <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
              <template v-else>{{ span.text }}</template>
            </template>
            <CitationInlinePopover
              v-for="cIdx in sent.citationIndices"
              :key="`c-${cIdx}`"
              :index="cIdx"
              :triple="citationMap.get(cIdx)"
              :preview="triplePreview(cIdx)"
              @select-citation="emit('select-citation', $event)"
              @open-graph="emit('open-graph', $event)"
            />
          </template>
          <span v-if="streaming && index === blocks.length - 1 && lineIndex === block.lines.length - 1" class="streaming-cursor" aria-hidden="true"></span>
        </li>
      </ul>

      <blockquote v-else-if="block.kind === 'blockquote'" class="markdown-quote">
        <p>
          <template v-for="(line, lineIndex) in block.lines" :key="lineIndex">
            <br v-if="lineIndex">
            <template v-for="(sent, sentIdx) in buildAlignedSentences(line)" :key="`${lineIndex}-${sentIdx}`">
              <template v-for="(span, sIdx) in sent.spans" :key="sIdx">
                <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
                <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
                <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
                <template v-else>{{ span.text }}</template>
              </template>
              <CitationInlinePopover
                v-for="cIdx in sent.citationIndices"
                :key="`c-${cIdx}`"
                :index="cIdx"
                :triple="citationMap.get(cIdx)"
                :preview="triplePreview(cIdx)"
                @select-citation="emit('select-citation', $event)"
                @open-graph="emit('open-graph', $event)"
              />
            </template>
            <span v-if="streaming && index === blocks.length - 1 && lineIndex === block.lines.length - 1" class="streaming-cursor" aria-hidden="true"></span>
          </template>
        </p>
      </blockquote>

      <div v-else-if="block.kind === 'table'" class="markdown-table-wrap">
        <table class="markdown-table">
          <thead>
            <tr>
              <th v-for="(header, hIdx) in block.headers" :key="hIdx" scope="col">
                <template v-for="(span, sIdx) in parseInlineMarkdown(header)" :key="sIdx">
                  <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
                  <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
                  <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
                  <template v-else>{{ span.text }}</template>
                </template>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, rIdx) in block.rows" :key="rIdx">
              <td v-for="(cell, cIdx) in row" :key="cIdx">
                <template v-for="(span, sIdx) in parseInlineMarkdown(cell)" :key="sIdx">
                  <strong v-if="span.kind === 'strong'">{{ span.text }}</strong>
                  <em v-else-if="span.kind === 'em'">{{ span.text }}</em>
                  <code v-else-if="span.kind === 'code'">{{ span.text }}</code>
                  <template v-else>{{ span.text }}</template>
                </template>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <hr v-else-if="block.kind === 'hr'" class="markdown-hr">

      <MermaidDiagram
        v-else-if="block.kind === 'code' && block.language.toLowerCase() === 'mermaid' && block.closed !== false"
        :code="block.text"
      />

      <div v-else-if="block.kind === 'code' && block.language.toLowerCase() === 'mermaid'" class="mermaid-streaming-box" data-testid="mermaid-streaming-placeholder">
        <div class="mermaid-streaming-bar">
          <GitBranch :size="14" aria-hidden="true" />
          <span>mermaid · 图表生成中，待代码块闭合后自动渲染…</span>
        </div>
        <pre><code class="language-mermaid">{{ block.text }}</code></pre>
      </div>

      <div v-else-if="block.kind === 'code'" class="markdown-code">
        <div class="markdown-code-bar">
          <span>{{ block.language }}</span>
          <span v-if="copyResult?.index === index && copyResult.text === block.text" role="status">{{ copyResult.status }}</span>
          <button type="button" class="icon-button" aria-label="复制代码" title="复制代码" @click="copyCode(index, block.text)">
            <Check v-if="copyResult?.index === index && copyResult.text === block.text && copyResult.status === '已复制'" :size="15" />
            <Copy v-else :size="15" />
          </button>
        </div>
        <pre><code :class="'language-' + block.language">{{ block.text }}</code></pre>
      </div>
    </template>
  </div>
</template>

<style scoped>
.markdown-code,.mermaid-streaming-box{margin:16px 0;min-width:0;border:1px solid var(--border-default);border-radius:var(--radius-sm);background:var(--surface-soft)}
.markdown-code-bar,.mermaid-streaming-bar{display:flex;align-items:center;gap:8px;padding:4px 8px 4px 12px;border-bottom:1px solid var(--border-soft);color:var(--text-muted);font-size:var(--fs-caption)}
.markdown-code-bar>span:first-child{flex:1;min-width:0;overflow-wrap:anywhere;font-family:var(--font-mono)}
.mermaid-streaming-bar{min-height:32px}
.mermaid-streaming-box pre{margin:0;padding:12px 16px;overflow-x:auto}
.mermaid-streaming-box .language-mermaid{font-family:var(--font-mono)}
.streaming-cursor{display:inline-block;width:7px;height:15px;margin-left:3px;vertical-align:text-bottom;background:var(--accent);border-radius:2px;animation:md-cursor-blink 0.9s steps(2,start) infinite}
@keyframes md-cursor-blink{0%,100%{opacity:1}50%{opacity:0.15}}
@media (prefers-reduced-motion:reduce){.streaming-cursor{animation:none}}
</style>
