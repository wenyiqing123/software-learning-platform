<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowRight, CircleAlert, CircleCheck, CircleX, Database, Network, Plus, RotateCcw } from '@lucide/vue'
import type { GraphResponse } from '../api/client'
import { buildDeterministicKgTripleQuiz } from '../domain/kgTripleQuiz'
import BlurReveal from './BlurReveal.vue'
import ContentSkeleton from './ContentSkeleton.vue'
import SkeletonCrossfade from './SkeletonCrossfade.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

const props = defineProps<{
  graphData: GraphResponse
  selectedEntity: string
  graphError: string
  expanding?: boolean
  loading?: boolean
}>()

const emit = defineEmits<{
  'expand-hop': []
  'focus-entity': [entity: string]
  retry: []
}>()

const quizResult = computed(() => buildDeterministicKgTripleQuiz(props.graphData, 5))
const currentIdx = ref(0)
const quizRevealSeq = ref(0)
const selectedKeyByQuestion = ref<Record<string, string>>({})
const checkedByQuestion = ref<Record<string, boolean>>({})

watch(
  () => quizResult.value.questions.map((q) => q.id + q.correctValue).join('|'),
  () => {
    currentIdx.value = 0
    selectedKeyByQuestion.value = {}
    checkedByQuestion.value = {}
    quizRevealSeq.value++
  },
)

watch(
  () => props.loading,
  (isLoading, wasLoading) => {
    if (wasLoading && !isLoading && quizResult.value.ready) {
      quizRevealSeq.value++
    }
  },
)

const currentQuestion = computed(() => quizResult.value.questions[currentIdx.value] ?? null)
const selectedKey = computed(() => (currentQuestion.value ? selectedKeyByQuestion.value[currentQuestion.value.id] ?? '' : ''))
const isChecked = computed(() => (currentQuestion.value ? Boolean(checkedByQuestion.value[currentQuestion.value.id]) : false))

const selectedOption = computed(() =>
  currentQuestion.value?.options.find((opt) => opt.key === selectedKey.value) ?? null,
)
const isCurrentCorrect = computed(() =>
  Boolean(isChecked.value && currentQuestion.value && selectedOption.value?.value === currentQuestion.value.correctValue),
)

const checkedCount = computed(() =>
  quizResult.value.questions.filter((q) => Boolean(checkedByQuestion.value[q.id])).length,
)
const correctCount = computed(() =>
  quizResult.value.questions.filter((q) => {
    if (!checkedByQuestion.value[q.id]) return false
    const key = selectedKeyByQuestion.value[q.id]
    const opt = q.options.find((o) => o.key === key)
    return opt?.value === q.correctValue
  }).length,
)

function chooseOption(key: string) {
  if (!currentQuestion.value || isChecked.value) return
  selectedKeyByQuestion.value = {
    ...selectedKeyByQuestion.value,
    [currentQuestion.value.id]: key,
  }
}

function submitCheck() {
  if (!currentQuestion.value || !selectedKey.value) return
  checkedByQuestion.value = {
    ...checkedByQuestion.value,
    [currentQuestion.value.id]: true,
  }
}

function resetQuiz() {
  currentIdx.value = 0
  selectedKeyByQuestion.value = {}
  checkedByQuestion.value = {}
}
</script>

<template>
  <section class="content-section kg-quiz-panel" data-testid="kg-triple-quiz-panel" aria-label="图谱概念关系辨析快测">
    <header class="kg-quiz-head">
      <h2>概念关系辨析快测（中心实体：{{ selectedEntity }}）</h2>
      <div class="kg-quiz-meta">
        <span class="kg-quiz-chip"><Database :size="13" aria-hidden="true" />可用三元组 {{ quizResult.tripleCount }} 条</span>
        <button
          type="button"
          class="button button-outline button-small"
          :disabled="expanding || loading || !selectedEntity"
          data-testid="kg-quiz-expand-btn"
          @click="emit('expand-hop')"
        >
          <Plus :size="14" aria-hidden="true" />
          <span>{{ expanding ? '扩展中…' : '扩展邻域 +1 跳' }}</span>
        </button>
      </div>
    </header>

    <SkeletonCrossfade
      :loading="Boolean(loading)"
      :has-content="!loading"
      :delay-ms="140"
      :min-display-ms="220"
      min-height="260px"
      label="正在从知识图谱检索三元组"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="graph-quiz" :delay-ms="0" :exiting="exiting" label="正在从知识图谱检索三元组" />
      </template>

      <div v-if="graphError || !quizResult.ready" class="kg-quiz-unavailable" data-testid="kg-quiz-unavailable" role="status">
        <CircleAlert :size="18" aria-hidden="true" />
        <div>
          <strong>当前暂不可开启关系辨析快测</strong>
          <p>{{ graphError || quizResult.reason }}</p>
          <div class="kg-quiz-unavailable-actions">
            <button v-if="graphError" type="button" class="text-button" @click="emit('retry')">重新检查图谱服务</button>
            <button type="button" class="text-button" @click="emit('focus-entity', selectedEntity)">
              <Network :size="14" aria-hidden="true" />
              <span>返回图谱浏览</span>
            </button>
          </div>
        </div>
      </div>

      <BlurReveal
        v-else-if="currentQuestion"
        :active="!loading && Boolean(currentQuestion)"
        :reveal-key="quizRevealSeq"
        :blur-px="14"
        :duration-ms="700"
      >
        <div class="kg-quiz-body">
          <div class="kg-quiz-progress-bar">
            <div
              v-squash-track="{ itemSelector: '.kg-quiz-pill', activeClass: 'active', variant: 'nav-sub', durationMs: 320 }"
              v-floating-dock="{
                itemSelector: '.kg-quiz-pill',
                variant: 'pill',
                axis: 'x',
                multiRow: true,
                expandContainer: false,
                neighborMode: 'adjacent',
                itemOrigin: 'center center',
                singleRowScroll: false,
                maxScale: 1.18,
                maxLiftPx: 3.5,
                radiusPx: 24.5,
                maxMarginBonusPx: 1.1,
                maxTotalExpandPx: 8,
              }"
              class="kg-quiz-pills"
              role="group"
              aria-label="关系辨析题号导航"
            >
              <button
                v-for="(item, idx) in quizResult.questions"
                :key="item.id"
                type="button"
                class="kg-quiz-pill"
                :class="{
                  active: idx === currentIdx,
                  'is-active': idx === currentIdx,
                  draft: !checkedByQuestion[item.id] && Boolean(selectedKeyByQuestion[item.id]),
                  correct: Boolean(checkedByQuestion[item.id] && item.options.find(o => o.key === selectedKeyByQuestion[item.id])?.value === item.correctValue),
                  wrong: Boolean(checkedByQuestion[item.id] && item.options.find(o => o.key === selectedKeyByQuestion[item.id])?.value !== item.correctValue),
                }"
                :aria-current="idx === currentIdx ? 'step' : undefined"
                :aria-label="`第 ${idx + 1} 题`"
                :data-testid="`kg-quiz-step-${idx + 1}`"
                @click="currentIdx = idx"
              >
                <span class="dock-label">{{ String(idx + 1).padStart(2, '0') }}</span>
              </button>
            </div>
            <span class="kg-quiz-score" data-testid="kg-quiz-score">
              已核对 {{ checkedCount }}/{{ quizResult.questions.length }} · 正确 {{ correctCount }} 题
            </span>
          </div>

          <ContentSwapStage :swap-key="currentIdx" variant="slide">
          <article class="kg-quiz-card" data-testid="kg-quiz-card">
            <span class="kg-quiz-kind-badge">
              {{ currentQuestion.kind === 'object' ? '补全目标实体（Subject — Predicate — ?）' : '辨析知识关系（Subject — ? — Object）' }}
            </span>
            <div class="kg-triple-prompt" data-testid="kg-triple-prompt">
              <span class="kg-triple-node">{{ currentQuestion.promptParts.left }}</span>
              <span class="kg-triple-arrow" :class="{ missing: currentQuestion.kind === 'predicate' }">
                — {{ currentQuestion.promptParts.middle }} —
              </span>
              <span class="kg-triple-node" :class="{ missing: currentQuestion.kind === 'object' }">
                {{ currentQuestion.promptParts.right }}
              </span>
            </div>

            <div class="kg-option-grid">
              <button
                v-for="opt in currentQuestion.options"
                :key="opt.key"
                type="button"
                class="kg-option-btn"
                :class="{
                  selected: selectedKey === opt.key,
                  correct: isChecked && opt.value === currentQuestion.correctValue,
                  wrong: isChecked && selectedKey === opt.key && opt.value !== currentQuestion.correctValue,
                }"
                :disabled="isChecked"
                :data-testid="`kg-quiz-option-${opt.key}`"
                @click="chooseOption(opt.key)"
              >
                <span class="kg-opt-key">{{ opt.key }}</span>
                <span>{{ opt.value }}</span>
              </button>
            </div>

            <div class="kg-quiz-actions">
              <button
                v-if="!isChecked"
                type="button"
                class="button button-dark button-small"
                :disabled="!selectedKey"
                data-testid="kg-quiz-submit"
                @click="submitCheck"
              >
                <span>核对真实图谱证据</span>
              </button>
              <template v-else>
                <button
                  v-if="currentIdx + 1 < quizResult.questions.length"
                  type="button"
                  class="button button-dark button-small"
                  data-testid="kg-quiz-next"
                  @click="currentIdx += 1"
                >
                  <span>下一组三元组</span>
                  <ArrowRight :size="14" aria-hidden="true" />
                </button>
                <button
                  type="button"
                  class="button button-outline button-small"
                  @click="resetQuiz"
                >
                  <RotateCcw :size="14" aria-hidden="true" />
                  <span>重新作答</span>
                </button>
              </template>
              <button
                type="button"
                class="text-button"
                data-testid="kg-quiz-focus-node"
                @click="emit('focus-entity', currentQuestion.sourceTriple.subject)"
              >
                <Network :size="14" aria-hidden="true" />
                <span>在图谱中查看「{{ currentQuestion.sourceTriple.subject }}」</span>
              </button>
            </div>

            <div
              v-if="isChecked"
              class="kg-quiz-feedback"
              :class="isCurrentCorrect ? 'is-correct' : 'is-wrong'"
              data-testid="kg-quiz-feedback"
            >
              <component :is="isCurrentCorrect ? CircleCheck : CircleX" :size="18" aria-hidden="true" />
              <div>
                <strong>{{ isCurrentCorrect ? '辨析准确，符合图谱真值记录' : `再对照一次：真实值为「${currentQuestion.correctValue}」` }}</strong>
                <p>
                  溯源三元组：{{ currentQuestion.sourceTriple.subject }} — {{ currentQuestion.sourceTriple.predicate }} — {{ currentQuestion.sourceTriple.object }}
                  <span v-if="typeof currentQuestion.sourceTriple.score === 'number'">（证据置信分 {{ currentQuestion.sourceTriple.score.toFixed(2) }}）</span>
                </p>
              </div>
            </div>
          </article>
          </ContentSwapStage>

          <p class="kg-quiz-disclaimer">
            题目与干扰项全部确定性抽取自当前在线图谱子图的真实三元组，仅作知识关联自测，不写入成绩。
          </p>
        </div>
      </BlurReveal>
    </SkeletonCrossfade>
  </section>
</template>

<style scoped>
.kg-quiz-panel {
  display: grid;
  gap: 16px;
  min-width: 0;
  font-variant-numeric: tabular-nums;
}

.kg-quiz-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px 16px;
}

.kg-quiz-head > div:first-child {
  min-width: 0;
}

.kg-quiz-head h2,
.kg-quiz-head .eyebrow {
  margin: 0;
}

.kg-quiz-head h2 {
  margin-top: 3px;
  font-size: var(--fs-title);
  overflow-wrap: anywhere;
}

.kg-quiz-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.kg-quiz-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.kg-quiz-state,
.kg-quiz-unavailable {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  color: var(--text-muted);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.kg-quiz-unavailable strong {
  color: var(--text);
}

.kg-quiz-unavailable p {
  margin: 4px 0 8px;
  line-height: 1.55;
}

.kg-quiz-unavailable-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

.kg-quiz-body {
  display: grid;
  gap: 12px;
}

.kg-quiz-progress-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.kg-quiz-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}

.kg-quiz-pill {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 36px;
  height: 32px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition:
    scale 120ms cubic-bezier(0.2, 0, 0, 1),
    background-color 150ms cubic-bezier(0.2, 0, 0, 1),
    border-color 150ms cubic-bezier(0.2, 0, 0, 1),
    color 150ms cubic-bezier(0.2, 0, 0, 1),
    box-shadow 180ms var(--ease-out-expo);
}

@media (prefers-reduced-motion: no-preference) {
  .kg-quiz-pill:not(:disabled):active {
    scale: 0.96;
  }
}

.kg-quiz-pills.dock-track.squash-track[data-floating-dock="ready"] > :deep(.squash-thumb) {
  background: var(--dock-selected-bg);
  border: 1.5px solid var(--accent);
  box-shadow: var(--focus-ring);
  border-radius: var(--radius-sm);
}

.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill:hover:not([data-dock-selected="true"]),
.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill:focus-visible:not([data-dock-selected="true"]) {
  color: var(--dock-selected-text);
  background: color-mix(in srgb, var(--accent-soft) 52%, var(--surface));
  border-color: color-mix(in srgb, var(--dock-selected-border) 68%, var(--border-default));
  box-shadow: var(--shadow-sm);
}

.kg-quiz-pill.draft,
.kg-quiz-pills.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .kg-quiz-pill.draft[data-dock-selected="true"] {
  background: var(--info-soft);
  color: var(--info);
  border-color: var(--info);
}

.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill.draft:hover:not([data-dock-selected="true"]),
.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill.draft:focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--info);
  background: color-mix(in srgb, var(--info-soft) 80%, var(--info) 20%);
  color: var(--info-strong);
  box-shadow: var(--shadow-sm);
}

.kg-quiz-pill.correct,
.kg-quiz-pills.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .kg-quiz-pill.correct[data-dock-selected="true"] {
  background: var(--accent-soft);
  border-color: var(--border-focus);
  color: var(--accent-strong);
}

.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill.correct:hover:not([data-dock-selected="true"]),
.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill.correct:focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--accent);
  background: color-mix(in srgb, var(--accent-soft) 78%, var(--accent) 22%);
  color: var(--accent-strong);
  box-shadow: var(--shadow-sm);
}

.kg-quiz-pill.wrong,
.kg-quiz-pills.dock-track[data-floating-dock="ready"].squash-track[data-squash-positioned="true"] .kg-quiz-pill.wrong[data-dock-selected="true"] {
  background: var(--danger-soft);
  border-color: var(--danger-border);
  color: var(--danger);
}

.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill.wrong:hover:not([data-dock-selected="true"]),
.kg-quiz-pills.dock-track[data-floating-dock="ready"] .kg-quiz-pill.wrong:focus-visible:not([data-dock-selected="true"]) {
  border-color: var(--danger);
  background: color-mix(in srgb, var(--danger-soft) 80%, var(--danger) 20%);
  color: var(--danger-strong);
  box-shadow: var(--shadow-sm);
}

.kg-quiz-pill.active {
  border-color: var(--accent);
  box-shadow: var(--focus-ring);
  color: var(--text);
}

.kg-quiz-score {
  font-size: var(--fs-small);
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}

.kg-quiz-card {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.kg-quiz-kind-badge {
  width: max-content;
  max-width: 100%;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.kg-triple-prompt {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 12px 16px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-reading);
  overflow-wrap: anywhere;
}

.kg-triple-node {
  font-weight: 700;
  color: var(--text);
}

.kg-triple-arrow {
  color: var(--accent-strong);
  font-size: var(--fs-body);
  font-weight: 600;
}

.kg-triple-node.missing,
.kg-triple-arrow.missing {
  padding: 2px 8px;
  border: 1px dashed var(--warning);
  border-radius: var(--radius-xs);
  background: var(--warning-soft);
  color: var(--warning);
}

.kg-option-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.kg-option-btn {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-body);
  text-align: left;
  overflow-wrap: anywhere;
  cursor: pointer;
}

.kg-option-btn.selected {
  border-color: var(--accent);
  background: var(--accent-soft);
}

.kg-option-btn.correct {
  border-color: var(--border-focus);
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.kg-option-btn.wrong {
  border-color: var(--danger-border);
  background: var(--danger-soft);
  color: var(--danger);
}

.kg-opt-key {
  display: inline-grid;
  place-items: center;
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  border-radius: var(--radius-xs);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 700;
}

.kg-quiz-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.kg-quiz-feedback {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
  padding: 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.kg-quiz-feedback.is-correct {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.kg-quiz-feedback.is-wrong {
  background: var(--danger-soft);
  color: var(--danger);
}

.kg-quiz-feedback p {
  margin: 4px 0 0;
  color: var(--text);
}

.kg-quiz-disclaimer {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-subtle);
}

@media (max-width: 620px) {
  .kg-option-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 620px) {
  .kg-quiz-card {
    padding: var(--card-padding);
  }
}

@media (prefers-reduced-motion: reduce) {
  .kg-quiz-pill {
    transition: none;
  }
}
</style>
