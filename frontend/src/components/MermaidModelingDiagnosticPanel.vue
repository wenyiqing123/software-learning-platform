<script setup lang="ts">
import { AlertCircle, CheckCircle2, Compass, Info, Sparkles, X } from '@lucide/vue'
import type { MmdDiagnoseResponse } from '../api/types'

defineProps<{
  result: MmdDiagnoseResponse
}>()

const emit = defineEmits<{
  close: []
}>()

function severityLabel(severity: string): string {
  if (severity === 'ERROR') return '需修正'
  if (severity === 'WARN') return '建议检查'
  return '提示'
}
</script>

<template>
  <section class="mmd-diag-panel" data-testid="mmd-diagnostic-panel" aria-label="Mermaid 建模语义诊断结果">
    <header class="mmd-diag-head">
      <div class="mmd-diag-title">
        <Compass :size="15" aria-hidden="true" />
        <strong>建模语义诊断</strong>
        <span class="mmd-diag-badge" :class="result.diagnostic.syntaxValid ? 'ok' : 'warn'">
          {{ result.diagnostic.diagramType }} · {{ result.diagnostic.syntaxValid ? '语法有效' : '待完善' }}
        </span>
        <span class="mmd-diag-score" data-testid="mmd-diagnostic-score">{{ result.diagnostic.score }} 分</span>
      </div>
      <button type="button" class="mmd-diag-close" aria-label="收起诊断面板" @click="emit('close')">
        <X :size="14" aria-hidden="true" />
      </button>
    </header>

    <div class="mmd-diag-metrics">
      <span>节点：<strong>{{ result.diagnostic.nodeCount }}</strong></span>
      <span>关系边：<strong>{{ result.diagnostic.edgeCount }}</strong></span>
      <span>概念覆盖：<strong>{{ Math.round(result.diagnostic.conceptCoverage * 100) }}%</strong></span>
      <span>图谱证据：<strong>{{ result.graphAvailable ? `${result.evidenceCount} 条` : '离线纯结构模式' }}</strong></span>
    </div>

    <div v-if="result.diagnostic.issues.length" class="mmd-diag-issues">
      <article
        v-for="(issue, idx) in result.diagnostic.issues"
        :key="`${issue.code}-${idx}`"
        class="mmd-diag-issue"
        :class="`is-${issue.severity.toLowerCase()}`"
      >
        <div class="mmd-diag-issue-head">
          <AlertCircle v-if="issue.severity === 'ERROR'" :size="13" aria-hidden="true" />
          <Info v-else :size="13" aria-hidden="true" />
          <strong>{{ issue.summary }}</strong>
          <span class="mmd-diag-sev">{{ severityLabel(issue.severity) }}</span>
        </div>
        <p>{{ issue.hint }}</p>
      </article>
    </div>
    <div v-else class="mmd-diag-ok">
      <CheckCircle2 :size="14" aria-hidden="true" />
      <span>当前建模结构清晰，未发现语法断裂、方向倒置或分层反向依赖。</span>
    </div>

    <div v-if="result.diagnostic.missingConceptHints.length" class="mmd-diag-hints">
      <span class="mmd-diag-sub">可补充思考的方向（不直接泄露标准图）：</span>
      <ul>
        <li v-for="(hint, idx) in result.diagnostic.missingConceptHints" :key="idx">{{ hint }}</li>
      </ul>
    </div>

    <div v-if="result.diagnostic.socraticPrompts.length" class="mmd-diag-prompts">
      <Sparkles :size="13" aria-hidden="true" />
      <span>{{ result.diagnostic.socraticPrompts[0] }}</span>
    </div>
  </section>
</template>

<style scoped>
.mmd-diag-panel {
  display: grid;
  gap: 10px;
  padding: 12px 14px;
  margin-bottom: 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
}
.mmd-diag-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mmd-diag-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-small);
}
.mmd-diag-badge,
.mmd-diag-score,
.mmd-diag-sev {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.mmd-diag-badge.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.mmd-diag-badge.warn {
  background: color-mix(in srgb, var(--warning) 16%, transparent);
  color: var(--warning);
}
.mmd-diag-score {
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text);
}
.mmd-diag-close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  cursor: pointer;
}
.mmd-diag-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.mmd-diag-metrics strong {
  color: var(--text);
}
.mmd-diag-issues {
  display: grid;
  gap: 6px;
}
.mmd-diag-issue {
  display: grid;
  gap: 4px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
}
.mmd-diag-issue.is-error {
  border-left: 3px solid var(--danger);
}
.mmd-diag-issue.is-warn {
  border-left: 3px solid var(--warning);
}
.mmd-diag-issue.is-info {
  border-left: 3px solid var(--accent);
}
.mmd-diag-issue-head {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
}
.mmd-diag-sev {
  margin-left: auto;
  background: var(--surface-soft);
  color: var(--text-muted);
}
.mmd-diag-issue p {
  margin: 0;
  color: var(--text-muted);
  line-height: 1.5;
}
.mmd-diag-ok {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
}
.mmd-diag-hints {
  display: grid;
  gap: 4px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.mmd-diag-hints ul {
  margin: 0;
  padding-left: 18px;
}
.mmd-diag-sub {
  font-weight: 600;
  color: var(--text);
}
.mmd-diag-prompts {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-focus);
  color: var(--text);
  font-size: var(--fs-caption);
  line-height: 1.5;
}
</style>
