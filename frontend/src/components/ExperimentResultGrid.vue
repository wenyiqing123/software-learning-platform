<script setup lang="ts">
import { computed, ref } from 'vue'
import { computeExperimentCitationCoverage, computeTimingBreakdown } from '../domain/experimentComparisonCharts'
import AnimatedNumber from './AnimatedNumber.vue'
import { useInViewOnce } from '../composables/useInViewOnce'

interface ExperimentResult {
  mode?: string
  resultKey?: string
  answer?: string
  error?: string
  latencyMs?: number
  triples?: { subject: string; predicate: string; object: string; score?: number }[]
  prompt?: string
  grounding?: { selectedIds: string[]; candidates: unknown[]; modelCallCount: number; selectionMs?: number; answerMs?: number }
  provenance?: Record<string, unknown>
}

interface Scores {
  rougeL?: number
  bleu4?: number
  bleuOrder?: number
  entityRecall?: number
  km?: number
  eKm?: number
  rKm?: number
  entityOrderScore?: number
  symbolicEntailment?: number | null
  contradictionRate?: number | null
  netFidelity?: number | null
  tripleCoverage?: number | null
  qualifierPreservation?: number | null
  faithfulnessRiskLevel?: string | null
  detectedPedagogicalMove?: string | null
  strategyFitScore?: number | null
  linkGuidancePrecision?: number | null
  estimatedInteractionTurns?: number | null
}

const props = defineProps<{
  results: ExperimentResult[]
  ratings: Record<string, number>
  metrics?: Record<string, Scores>
  modeNames: Record<string, string>
  score: (value?: number) => string
  hideRating?: boolean
}>()

const emit = defineEmits<{
  rate: [key: string, value: number]
}>()

const gridRef = ref<HTMLElement | null>(null)
const { inView } = useInViewOnce(gridRef, { threshold: 0.2 })

const hasAnyFaithfulness = computed(() => {
  const map = props.metrics || {}
  return Object.values(map).some(
    (m) =>
      m
      && (m.symbolicEntailment != null
        || m.contradictionRate != null
        || m.netFidelity != null
        || m.tripleCoverage != null
        || m.faithfulnessRiskLevel != null),
  )
})

const hasAnyPedagogical = computed(() => {
  const map = props.metrics || {}
  return Object.values(map).some(
    (m) =>
      m
      && (m.detectedPedagogicalMove != null
        || m.strategyFitScore != null
        || m.linkGuidancePrecision != null
        || m.estimatedInteractionTurns != null),
  )
})

function formatPedagogicalMoveLabel(move?: string | null): string {
  switch ((move || '').toUpperCase()) {
    case 'DIRECT_EXPLAIN':
      return '直接结构化解释'
    case 'FOUNDATION_EXPLAIN_THEN_CHECK':
      return '先讲基础再单点核验'
    case 'TARGETED_LINK_PROBE':
      return '单关系靶向追问'
    case 'CONTRASTIVE_CHOICE_HINT':
      return '误区反例二选一辨析'
    case 'BUDGET_BAILOUT_EXPLAIN':
      return '理解预算熔断直讲'
    default:
      return move || '—'
  }
}

function formatTurnEstimate(turns?: number | null): string {
  if (typeof turns !== 'number' || !Number.isFinite(turns)) return '—'
  return `${turns.toFixed(1)} 轮`
}

function formatFaithfulnessPct(value?: number | null): string {
  // DIRECT 等无三元组模式诚实返回 —，绝不渲染为 0%
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  return `${(value * 100).toFixed(1)}%`
}

function faithfulnessRiskLabel(level?: string | null): string {
  switch ((level || '').toUpperCase()) {
    case 'VERIFIED':
      return '核验通过'
    case 'CONTRADICTION_ALERT':
      return '冲突预警'
    case 'CAUTION':
      return '待复核'
    default:
      return ''
  }
}

function faithfulnessRiskClass(level?: string | null): string {
  switch ((level || '').toUpperCase()) {
    case 'VERIFIED':
      return 'is-verified'
    case 'CONTRADICTION_ALERT':
      return 'is-alert'
    default:
      return 'is-caution'
  }
}

function isRankedMode(mode?: string, resultKey?: string): boolean {
  const m = (mode || '').trim().toUpperCase()
  const r = (resultKey || '').trim().toUpperCase()
  return m === 'RANKED' || m.endsWith('_RANKED') || r === 'RANKED' || r.endsWith('_RANKED')
}
</script>

<template>
  <div ref="gridRef" class="experiment-result-grid" :class="{ 'is-chart-in-view': inView }" role="region" aria-label="实验条件结果对比网格">
    <article
      v-for="(result, rIdx) in results"
      :key="result.resultKey || result.mode"
      class="compare-result-card"
      :class="{ 'result-failed': result.error }"
    >
      <header class="compare-result-title">
        <strong>{{ modeNames[result.resultKey || result.mode || ''] || result.resultKey || result.mode }}</strong>
        <div>
          <span class="status-tag" :class="result.error ? 'failed' : 'completed'">
            {{ result.error ? '失败' : '成功' }}
          </span>
          <small><AnimatedNumber :value="result.latencyMs ?? 0" :in-view="inView" suffix=" ms" /></small>
        </div>
      </header>

      <p v-if="result.error" class="compare-error">
        {{ result.error }}
        <span class="error-hint">条件未完成，不产生评估指标</span>
      </p>
      <p v-else class="compare-answer">{{ result.answer }}</p>

      <dl v-if="!result.error" class="experiment-scores">
        <div><dt>ROUGE-L</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.rougeL) }}</dd></div>
        <div><dt>BLEU ≤ 4</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.bleu4) }}</dd></div>
        <div><dt>有效阶数</dt><dd>{{ metrics?.[result.resultKey || result.mode || '']?.bleuOrder ?? '—' }}</dd></div>
        <div><dt>实体召回率</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.entityRecall) }}</dd></div>
        <div v-if="metrics?.[result.resultKey || result.mode || '']?.km != null"><dt>KM</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.km) }}</dd></div>
        <div v-if="metrics?.[result.resultKey || result.mode || '']?.eKm != null"><dt>eKM</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.eKm) }}</dd></div>
        <div v-if="metrics?.[result.resultKey || result.mode || '']?.rKm != null"><dt>rKM</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.rKm) }}</dd></div>
        <div v-if="metrics?.[result.resultKey || result.mode || '']?.entityOrderScore != null"><dt>实体保序</dt><dd>{{ score(metrics?.[result.resultKey || result.mode || '']?.entityOrderScore) }}</dd></div>
        <template v-if="hasAnyFaithfulness">
          <div data-testid="exp-metric-entailment">
            <dt>符号忠实度（规则代理）</dt>
            <dd>{{ formatFaithfulnessPct(metrics?.[result.resultKey || result.mode || '']?.symbolicEntailment) }}</dd>
          </div>
          <div data-testid="exp-metric-contradiction">
            <dt>矛盾率</dt>
            <dd>{{ formatFaithfulnessPct(metrics?.[result.resultKey || result.mode || '']?.contradictionRate) }}</dd>
          </div>
          <div data-testid="exp-metric-net-fidelity">
            <dt>净忠实度</dt>
            <dd>{{ formatFaithfulnessPct(metrics?.[result.resultKey || result.mode || '']?.netFidelity) }}</dd>
          </div>
          <div data-testid="exp-metric-triple-coverage">
            <dt>三元组覆盖</dt>
            <dd>
              {{ formatFaithfulnessPct(metrics?.[result.resultKey || result.mode || '']?.tripleCoverage) }}
              <span
                v-if="faithfulnessRiskLabel(metrics?.[result.resultKey || result.mode || '']?.faithfulnessRiskLevel)"
                class="exp-faithfulness-pill"
                :class="faithfulnessRiskClass(metrics?.[result.resultKey || result.mode || '']?.faithfulnessRiskLevel)"
              >
                {{ faithfulnessRiskLabel(metrics?.[result.resultKey || result.mode || '']?.faithfulnessRiskLevel) }}
              </span>
            </dd>
          </div>
        </template>
        <template v-if="hasAnyPedagogical">
          <div data-testid="exp-metric-pedagogical-move">
            <dt>响应教学动作</dt>
            <dd>{{ formatPedagogicalMoveLabel(metrics?.[result.resultKey || result.mode || '']?.detectedPedagogicalMove) }}</dd>
          </div>
          <div data-testid="exp-metric-strategy-fit">
            <dt>策略适配度</dt>
            <dd>{{ formatFaithfulnessPct(metrics?.[result.resultKey || result.mode || '']?.strategyFitScore) }}</dd>
          </div>
          <div data-testid="exp-metric-link-precision">
            <dt>联系聚焦度</dt>
            <dd>{{ formatFaithfulnessPct(metrics?.[result.resultKey || result.mode || '']?.linkGuidancePrecision) }}</dd>
          </div>
          <div data-testid="exp-metric-estimated-turns">
            <dt>预估交互轮次</dt>
            <dd>{{ formatTurnEstimate(metrics?.[result.resultKey || result.mode || '']?.estimatedInteractionTurns) }}</dd>
          </div>
        </template>
      </dl>

      <div class="compare-result-details">
        <div v-if="!result.error && (computeExperimentCitationCoverage(result) || computeTimingBreakdown(result).hasBreakdown)" class="compare-insights">
          <span v-if="computeExperimentCitationCoverage(result)" class="experiment-citation-pill" data-testid="experiment-citation-coverage">
            {{ computeExperimentCitationCoverage(result) }}
          </span>
          <div v-if="computeTimingBreakdown(result).hasBreakdown" class="timing-breakdown" data-testid="experiment-timing-breakdown">
            <div class="timing-bar" aria-hidden="true">
              <i class="timing-seg-select" :style="{ width: computeTimingBreakdown(result).selectionPct + '%', '--bar-delay': `${Math.min(rIdx * 45, 225)}ms` }"></i>
              <i class="timing-seg-answer" :style="{ width: computeTimingBreakdown(result).answerPct + '%', '--bar-delay': `${Math.min(rIdx * 45 + 60, 270)}ms` }"></i>
            </div>
            <small>
              检索筛选 <AnimatedNumber :value="computeTimingBreakdown(result).selectionMs" :in-view="inView" suffix="ms" /> · 生成 <AnimatedNumber :value="computeTimingBreakdown(result).answerMs" :in-view="inView" suffix="ms" />
            </small>
          </div>
        </div>
        <label v-if="!result.error && !hideRating" class="rating-select">
          人工评分
          <select
            :value="ratings[result.resultKey || result.mode || ''] || ''"
            @change="emit('rate', result.resultKey || result.mode || '', Number(($event.target as HTMLSelectElement).value))"
          >
            <option value="">选择 1–5 分</option>
            <option v-for="n in 5" :key="n" :value="n">{{ n }} 分</option>
          </select>
        </label>
        <details v-if="result.triples?.length">
          <summary>{{ result.triples.length }} 条知识证据 · 查看返回顺序</summary>
          <ol>
            <li v-for="triple in result.triples" :key="triple.subject + triple.predicate + triple.object">
              {{ triple.subject }} — {{ triple.predicate }} — {{ triple.object }}
              <small v-if="triple.score !== undefined">（{{ Number(triple.score).toFixed(3) }}）</small>
            </li>
          </ol>
        </details>
        <details v-if="result.prompt && result.mode !== 'RANKED' && !isRankedMode(result.mode, result.resultKey)">
          <summary>查看提示词（RANKED 不展示后台约束提示）</summary>
          <pre>{{ result.prompt }}</pre>
        </details>
        <details v-if="result.grounding">
          <summary>查看证据筛选与校验记录</summary>
          <p>已选择 {{ result.grounding.selectedIds.length }} / {{ result.grounding.candidates.length }} 条证据；{{ result.grounding.modelCallCount }} 次模型调用</p>
          <pre>{{ JSON.stringify(result.grounding, null, 2) }}</pre>
        </details>
        <details v-if="result.provenance">
          <summary>查看运行配置与证据来源</summary>
          <pre>{{ JSON.stringify({ model: result.provenance.model, temperature: result.provenance.temperature, maxTokens: result.provenance.maxTokens, topK: result.provenance.topK, systemPromptVersion: result.provenance.systemPromptVersion }, null, 2) }}</pre>
        </details>
      </div>
    </article>
  </div>
</template>

<style scoped>
.experiment-result-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 14px;
  font-variant-numeric: tabular-nums;
}

.compare-result-card {
  display: grid;
  grid-row: span 4;
  grid-template-rows: subgrid;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  box-shadow: var(--shadow-xs);
}

.result-failed {
  background: var(--danger-soft);
  border-color: var(--danger-border);
}

.compare-result-title {
  display: grid;
  align-content: start;
  gap: 6px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-default);
}

.compare-result-title strong {
  font-size: var(--fs-reading);
  overflow-wrap: anywhere;
  color: var(--text);
}

.compare-result-title > div,
.rating-select {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.compare-result-title small,
.rating-select,
.experiment-scores dt,
.compare-result-details {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.compare-answer,
.compare-error {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.compare-answer {
  color: var(--text);
}

.compare-insights {
  display: grid;
  gap: 6px;
}

.experiment-citation-pill {
  width: fit-content;
  max-width: 100%;
  padding: 3px 12px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  overflow-wrap: anywhere;
}

.timing-breakdown {
  display: grid;
  gap: 3px;
}

.timing-bar {
  display: flex;
  height: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
}

.timing-seg-select {
  display: block;
  height: 100%;
  background: var(--info);
  transform: scaleX(0);
  transform-origin: left center;
  transition: transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms), width 520ms var(--ease-out-expo);
}

.timing-seg-answer {
  display: block;
  height: 100%;
  background: var(--accent);
  transform: scaleX(0);
  transform-origin: left center;
  transition: transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms), width 520ms var(--ease-out-expo);
}

.is-chart-in-view .timing-seg-select,
.is-chart-in-view .timing-seg-answer {
  transform: scaleX(1);
}

.timing-breakdown small {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.compare-error {
  color: var(--danger);
}

.error-hint {
  display: block;
  margin-top: 6px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.experiment-scores {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-content: start;
  gap: 8px 12px;
  margin: 0;
  padding-top: 8px;
  border-top: 1px solid var(--border-default);
}

.experiment-scores dd {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 650;
}

.exp-faithfulness-pill {
  display: inline-block;
  margin-left: 4px;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.exp-faithfulness-pill.is-verified {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.exp-faithfulness-pill.is-caution {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.exp-faithfulness-pill.is-alert {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.compare-result-details {
  grid-row: span 1;
  min-width: 0;
}

.result-failed .compare-error {
  grid-row: span 2;
}

.rating-select {
  padding: 6px 0;
}

.rating-select select {
  min-height: var(--control-height-small);
}

.compare-result-details details {
  padding-block: 6px;
  border-top: 1px solid var(--border-soft);
}

.compare-result-details summary {
  color: var(--accent-strong);
  cursor: pointer;
  font-size: var(--fs-caption);
}

.compare-result-details ol {
  padding-left: 20px;
  margin: 6px 0;
  font-size: var(--fs-caption);
  overflow-wrap: anywhere;
}

.compare-result-details pre {
  max-height: 240px;
  margin: 8px 0 0;
  padding: 12px;
  background: var(--surface-tint);
  border-radius: var(--radius-sm);
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: var(--fs-caption);
}

@media (max-width: 900px) {
  .experiment-result-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 620px) {
  .experiment-result-grid {
    grid-template-columns: 1fr;
  }
  .compare-result-card {
    padding: var(--card-padding);
  }
}

@media (prefers-reduced-motion: reduce) {
  .timing-seg-select,
  .timing-seg-answer {
    transform: none;
    transition: none;
  }
}
</style>
