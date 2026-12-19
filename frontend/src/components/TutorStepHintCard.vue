<script setup lang="ts">
import { computed, ref } from 'vue'
import { BookOpen, CheckCircle2, ChevronDown, Lightbulb } from '@lucide/vue'
import MarkdownContent from './MarkdownContent.vue'
import type { TutorHintResult } from '../api/types'
import { parseLevel1Hint, parseLevel3Hint } from '../domain/stepwiseHint'

const props = withDefaults(defineProps<{
  hint: TutorHintResult
  fallbackContent?: string
  requireSelfCheckGate?: boolean
}>(), {
  fallbackContent: '',
  requireSelfCheckGate: false,
})

const emit = defineEmits<{
  'self-check-unlocked': [payload: { choice: string; note: string }]
}>()

const rawText = computed(() => (props.hint.content || props.fallbackContent || '').trim())
const level1Parsed = computed(() => parseLevel1Hint(rawText.value))
const level3Parsed = computed(() => parseLevel3Hint(rawText.value))

// 第 3 级“要点解析”默认收起，用户可按需点击展开细读
const analysisOpen = ref(false)
const gateUnlocked = ref(false)
const selectedChoice = ref('我已明确考点，核对推导细节')
const selfExplainNote = ref('')
const SELF_CHECK_CHOICES = [
  '我已明确考点，核对推导细节',
  '我卡在概念辨析，需看完整解析',
]
const showGate = computed(() => props.hint.level >= 3 && props.requireSelfCheckGate && !gateUnlocked.value)

function unlockGate() {
  gateUnlocked.value = true
  emit('self-check-unlocked', {
    choice: selectedChoice.value,
    note: selfExplainNote.value.trim(),
  })
}

function toggleAnalysis() {
  analysisOpen.value = !analysisOpen.value
}

function onAnalysisToggle(event: Event) {
  const el = event.target as HTMLDetailsElement | null
  if (el) {
    analysisOpen.value = el.open
  }
}
</script>

<template>
  <div v-if="hint.level === 1" class="hint-l1-card" data-testid="hint-level-1-card">
    <div class="hint-l1-head">
      <span class="hint-l1-pill">
        <Lightbulb :size="13" aria-hidden="true" />
        <span>思考方向指引</span>
      </span>
    </div>
    <div class="hint-l1-markdown">
      <MarkdownContent :content="level1Parsed.markdown" />
    </div>
  </div>

  <div v-else-if="hint.level >= 3" class="hint-l3-stack" data-testid="hint-level-3-stack">
    <section
      v-if="showGate"
      class="hint-l3-gate-box"
      data-testid="hint-l3-self-explain-gate"
      aria-label="最小帮助确认"
    >
      <p class="hint-l3-gate-title">查看完整结论前，请先确认你的当前思路（最小帮助确认）</p>
      <div class="hint-l3-gate-choices">
        <button
          v-for="choice in SELF_CHECK_CHOICES"
          :key="choice"
          type="button"
          class="hint-l3-gate-chip"
          :class="{ 'is-selected': selectedChoice === choice }"
          :data-testid="`hint-l3-choice-${choice.includes('明确') ? 'ready' : 'stuck'}`"
          @click="selectedChoice = choice"
        >
          {{ choice }}
        </button>
      </div>
      <div class="hint-l3-gate-actions">
        <input
          v-model="selfExplainNote"
          type="text"
          class="hint-l3-gate-input"
          data-testid="hint-l3-gate-input"
          maxlength="200"
          placeholder="可选：用一句话写下你目前的判断或困惑…"
          aria-label="一句话自检思路"
        />
        <button
          type="button"
          class="button button-outline button-small"
          data-testid="hint-l3-gate-unlock"
          @click="unlockGate"
        >
          解锁完整核心结论
        </button>
      </div>
    </section>
    <template v-else>
    <section class="hint-l3-conclusion-box" data-testid="hint-l3-conclusion" aria-label="核心结论">
      <header class="hint-l3-card-head">
        <span class="hint-l3-conclusion-pill">
          <CheckCircle2 :size="13" aria-hidden="true" />
          <span>核心结论</span>
        </span>
      </header>
      <div class="hint-l3-conclusion-body">
        <MarkdownContent :content="level3Parsed.conclusion" />
      </div>
    </section>

    <details
      v-if="level3Parsed.analysis"
      class="hint-l3-analysis-box"
      :open="analysisOpen"
      data-testid="hint-l3-analysis"
      @toggle="onAnalysisToggle"
    >
      <summary
        class="hint-l3-analysis-summary"
        data-testid="hint-l3-analysis-toggle"
        @click.prevent="toggleAnalysis"
      >
        <span class="hint-l3-analysis-title">
          <span class="hint-l3-analysis-pill">
            <BookOpen :size="13" aria-hidden="true" />
            <span>要点解析</span>
          </span>
          <span v-if="level3Parsed.analysisPointCount > 0" class="hint-l3-analysis-count">
            共 {{ level3Parsed.analysisPointCount }} 条解析
          </span>
        </span>
        <span class="hint-l3-analysis-action">
          <span>{{ analysisOpen ? '收起解析' : '点击展开' }}</span>
          <ChevronDown
            :size="14"
            class="hint-l3-chevron"
            :class="{ 'is-open': analysisOpen }"
            aria-hidden="true"
          />
        </span>
      </summary>
      <div class="hint-l3-analysis-body" data-testid="hint-l3-analysis-body">
        <MarkdownContent :content="level3Parsed.analysis" />
      </div>
    </details>
    </template>
  </div>

  <div v-else class="hint-fallback-prose">
    <MarkdownContent :content="rawText" />
  </div>
</template>

<style scoped>
.hint-fallback-prose :deep(.markdown-content) {
  color: var(--text);
  font-size: 14px;
  line-height: 1.75;
}
/* 第 1 级思考方向：温润引导卡片 + 优化后的 Markdown 层次排版 */
.hint-l1-card {
  display: grid;
  gap: 8px;
  padding: 13px 15px;
  background: linear-gradient(
    180deg,
    color-mix(in srgb, var(--accent-soft) 55%, var(--surface)) 0%,
    var(--surface) 100%
  );
  border: 1px solid color-mix(in srgb, var(--border-focus) 26%, var(--border-default));
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
}

.hint-l1-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.hint-l1-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 9px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--border-focus) 28%, var(--border-default));
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 700;
}

.hint-l1-markdown :deep(.markdown-content) {
  font-size: 14px;
  line-height: 1.75;
  color: var(--text);
}

.hint-l1-markdown :deep(.markdown-content p) {
  margin: 0;
}

.hint-l1-markdown :deep(.markdown-content p + p) {
  margin-top: 8px;
}

.hint-l1-markdown :deep(.markdown-content h3),
.hint-l1-markdown :deep(.markdown-content h4) {
  margin: 10px 0 4px;
  font-size: 14px;
  font-weight: 700;
  color: var(--accent-strong);
}

.hint-l1-markdown :deep(.markdown-content strong) {
  color: var(--text);
  font-weight: 700;
  background: color-mix(in srgb, var(--accent-soft) 68%, transparent);
  padding: 1px 5px;
  border-radius: var(--radius-xs);
}

.hint-l1-markdown :deep(.markdown-content code) {
  display: inline-block;
  margin: 1px 2px;
  padding: 1px 8px;
  color: var(--accent-strong);
  background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--border-focus) 32%, var(--border-default));
  border-radius: var(--radius-pill);
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
}

.hint-l1-markdown :deep(.markdown-content blockquote) {
  margin: 10px 0 0;
  padding: 9px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border-left: 3px solid var(--border-focus);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
  font-size: 13px;
  line-height: 1.6;
}

.hint-l1-markdown :deep(.markdown-content ul),
.hint-l1-markdown :deep(.markdown-content ol) {
  margin: 6px 0;
  padding-left: 18px;
  display: grid;
  gap: 4px;
}

/* 第 3 级分步提示：核心结论（主题强调框）vs 要点解析（信息色调可折叠框） */
.hint-l3-stack {
  display: grid;
  gap: 10px;
}

.hint-l3-conclusion-box {
  display: grid;
  gap: 10px;
  padding: 14px 16px;
  background: linear-gradient(
    180deg,
    color-mix(in srgb, var(--accent-soft) 78%, var(--surface)) 0%,
    var(--surface) 100%
  );
  border: 1px solid color-mix(in srgb, var(--border-focus) 38%, var(--border-default));
  border-left: 4px solid var(--accent);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
}

.hint-l3-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.hint-l3-conclusion-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  color: var(--on-accent);
  background: var(--accent);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 700;
}

.hint-l3-conclusion-body :deep(.markdown-content) {
  font-size: 14px;
  line-height: 1.75;
  color: var(--text);
}

.hint-l3-conclusion-body :deep(.markdown-content p:last-child) {
  margin-bottom: 0;
}

.hint-l3-analysis-box {
  background: color-mix(in srgb, var(--info-soft) 45%, var(--surface-soft));
  border: 1px solid color-mix(in srgb, var(--info) 24%, var(--border-default));
  border-left: 4px solid var(--info);
  border-radius: var(--radius-md);
  overflow: hidden;
  transition: background-color var(--motion), border-color var(--motion);
}

.hint-l3-analysis-box[open] {
  background: var(--surface);
  border-color: color-mix(in srgb, var(--info) 40%, var(--border-default));
}

.hint-l3-analysis-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 11px 14px;
  cursor: pointer;
  list-style: none;
  user-select: none;
}

.hint-l3-analysis-summary::-webkit-details-marker {
  display: none;
}

.hint-l3-analysis-summary:hover {
  background: color-mix(in srgb, var(--info-soft) 72%, var(--surface-soft));
}

.hint-l3-analysis-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.hint-l3-analysis-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 9px;
  color: var(--info);
  background: var(--info-soft);
  border: 1px solid color-mix(in srgb, var(--info) 28%, var(--border-default));
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 700;
}

.hint-l3-analysis-count {
  color: var(--text-subtle);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.hint-l3-analysis-action {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--info);
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}

.hint-l3-chevron {
  transition: transform var(--motion);
}

.hint-l3-chevron.is-open {
  transform: rotate(180deg);
}

.hint-l3-analysis-body {
  padding: 12px 15px 14px;
  border-top: 1px solid var(--border-soft);
  background: var(--surface);
}

.hint-l3-analysis-body :deep(.markdown-content) {
  font-size: 13px;
  line-height: 1.75;
  color: var(--text-muted);
}

.hint-l3-analysis-body :deep(.markdown-content ul),
.hint-l3-analysis-body :deep(.markdown-content ol) {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 6px;
}

.hint-l3-analysis-body :deep(.markdown-content strong) {
  color: var(--text);
}

.hint-l3-gate-box {
  display: grid;
  gap: 10px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border: 1px solid color-mix(in srgb, var(--border-focus) 34%, var(--border-default));
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-md);
}

.hint-l3-gate-title {
  margin: 0;
  font-size: 13px;
  font-weight: 650;
  color: var(--text);
}

.hint-l3-gate-choices {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.hint-l3-gate-chip {
  min-height: 30px;
  padding: 4px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
}

.hint-l3-gate-chip.is-selected {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--accent);
  font-weight: 600;
}

.hint-l3-gate-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

.hint-l3-gate-input {
  flex: 1 1 200px;
  min-width: 0;
  min-height: 32px;
  padding: 5px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: 12px;
}
</style>
