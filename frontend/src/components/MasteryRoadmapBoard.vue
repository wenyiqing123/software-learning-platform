<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowRight, Check, ChevronLeft, ChevronRight, Clock3, RotateCw } from '@lucide/vue'
import type { MasteryMapEdge, MasteryMapNode } from '../api/client'
import {
  computeRoadmapColumns,
  computeRoadmapStageStats,
  computeRoadmapStageTransition,
  paginateRoadmapStageNodes,
  type RoadmapStage,
} from '../domain/graphAlgorithms'
import {
  effectiveMasteryPercent,
  normalizeReviewUrgency,
  peakMasteryPercent,
  retentionAlertLabel,
} from '../domain/masteryRetention'
import ContentSwapStage from './ContentSwapStage.vue'
import FlipCard3D from './FlipCard3D.vue'
import { vSquashTrack } from '../directives/vSquashTrack'

defineOptions({
  name: 'MasteryRoadmapBoard',
})

const props = withDefaults(defineProps<{
  stages: RoadmapStage[]
  edges: MasteryMapEdge[]
  nodeNameById: Map<number, string>
  selectedNodeId?: number
  isPrinting?: boolean
  resetEpoch?: number
}>(), {
  selectedNodeId: undefined,
  isPrinting: false,
  resetEpoch: 0,
})

const emit = defineEmits<{
  openEvidence: [nodeId: number]
  study: [node: MasteryMapNode]
  practice: [node: MasteryMapNode]
  review: []
}>()

interface PageButtonItem {
  key: string
  page: number | null
  label: string
}

const boardRef = ref<HTMLElement | null>(null)
const rowsPerPage = ref<1 | 2>(2)
const stageColumns = ref<1 | 2 | 3>(3)
const stagePages = ref<Record<number, number>>({})
const stageSwapDirs = ref<Record<number, 1 | -1>>({})
const flippedIds = ref<Record<number, boolean>>({})
const localFlipResetEpoch = ref(0)

let resizeObserver: ResizeObserver | null = null
let observedTarget: Element | null = null

const stagePageSize = computed(() => rowsPerPage.value * stageColumns.value)

function statusLabel(status: MasteryMapNode['status']) {
  return ({
    MASTERED: '已掌握',
    IN_PROGRESS: '学习中',
    BLOCKED: '被先修知识点阻塞',
    UP_NEXT: '下一步学习',
  }[status])
}

function statusClass(status: MasteryMapNode['status']) {
  return 'mastery-' + status.toLowerCase()
}

function isFlipped(nodeId: number) {
  return Boolean(flippedIds.value[nodeId])
}

function setFlipped(nodeId: number, value: boolean) {
  if (value) {
    flippedIds.value = { ...flippedIds.value, [nodeId]: true }
    return
  }
  if (flippedIds.value[nodeId]) {
    const next = { ...flippedIds.value }
    delete next[nodeId]
    flippedIds.value = next
  }
}

function resetAllFlips() {
  flippedIds.value = {}
  localFlipResetEpoch.value += 1
}

function getStagePage(stageIndex: number) {
  return stagePages.value[stageIndex] ?? 1
}

function setStagePage(stageIndex: number, nextPage: number, totalPages: number) {
  const prevPage = getStagePage(stageIndex)
  const clamped = Math.min(Math.max(1, nextPage), Math.max(1, totalPages))
  if (prevPage === clamped) return
  stageSwapDirs.value = { ...stageSwapDirs.value, [stageIndex]: clamped > prevPage ? 1 : -1 }
  stagePages.value = { ...stagePages.value, [stageIndex]: clamped }
  resetAllFlips()
}

function setRowsPerPage(next: 1 | 2) {
  if (rowsPerPage.value === next) return
  const dir: 1 | -1 = next > rowsPerPage.value ? 1 : -1
  const nextDirs: Record<number, 1 | -1> = {}
  for (const stage of props.stages) {
    nextDirs[stage.stageIndex] = dir
  }
  stageSwapDirs.value = nextDirs
  rowsPerPage.value = next
  stagePages.value = {}
  resetAllFlips()
}

function buildPageButtons(current: number, total: number): PageButtonItem[] {
  if (total <= 7) {
    return Array.from({ length: total }, (_, idx) => ({
      key: `p-${idx + 1}`,
      page: idx + 1,
      label: String(idx + 1),
    }))
  }
  const pages = new Set<number>([1, total, current, current - 1, current + 1])
  if (current <= 3) {
    pages.add(2); pages.add(3); pages.add(4)
  } else if (current >= total - 2) {
    pages.add(total - 1); pages.add(total - 2); pages.add(total - 3)
  }
  const sorted = Array.from(pages).filter((p) => p >= 1 && p <= total).sort((a, b) => a - b)
  const items: PageButtonItem[] = []
  for (let i = 0; i < sorted.length; i++) {
    const p = sorted[i]
    const prev = sorted[i - 1]
    if (prev !== undefined && p - prev > 1) {
      items.push({ key: `gap-${prev}-${p}`, page: null, label: '…' })
    }
    items.push({ key: `p-${p}`, page: p, label: String(p) })
  }
  return items
}

const stageEntries = computed(() => {
  return props.stages.map((stage, idx) => {
    const stats = computeRoadmapStageStats(stage)
    const paged = paginateRoadmapStageNodes(
      stage.nodes,
      getStagePage(stage.stageIndex),
      stagePageSize.value,
      props.isPrinting,
    )
    const nextStage = props.stages[idx + 1]
    const transition = nextStage
      ? computeRoadmapStageTransition(stage, nextStage, props.edges)
      : null
    return {
      stage,
      stats,
      paged,
      pageButtons: buildPageButtons(paged.page, paged.totalPages),
      transition,
    }
  })
})

function updateColumnsFromMeasurement(widthPx: number, isCardsBox: boolean) {
  const effectiveWidth = isCardsBox ? widthPx : Math.max(0, widthPx - 258)
  const nextCols = computeRoadmapColumns(effectiveWidth)
  if (nextCols !== stageColumns.value) {
    stageColumns.value = nextCols
  }
}

function disconnectObserver() {
  if (resizeObserver) {
    resizeObserver.disconnect()
  }
  observedTarget = null
}

function bindObserver() {
  if (typeof window === 'undefined' || typeof ResizeObserver === 'undefined') return
  const cardsEl = boardRef.value?.querySelector('.roadmap-stage-main')
    ?? boardRef.value?.querySelector('.roadmap-stage-cards')
    ?? null
  const target = cardsEl ?? boardRef.value
  if (!target) {
    disconnectObserver()
    return
  }
  if (target === observedTarget && resizeObserver) return
  disconnectObserver()
  const isCardsBox = Boolean(cardsEl)
  const initialWidth = target.getBoundingClientRect().width
  if (initialWidth > 0) {
    updateColumnsFromMeasurement(initialWidth, isCardsBox)
  }
  resizeObserver = new ResizeObserver((entries) => {
    const rect = entries[0]?.contentRect
    if (rect && rect.width > 0) {
      updateColumnsFromMeasurement(rect.width, isCardsBox)
    }
  })
  resizeObserver.observe(target)
  observedTarget = target
}

watch(stagePageSize, () => {
  const clamped: Record<number, number> = {}
  for (const stage of props.stages) {
    const maxPage = Math.max(1, Math.ceil(stage.nodes.length / stagePageSize.value))
    const cur = getStagePage(stage.stageIndex)
    clamped[stage.stageIndex] = Math.min(Math.max(1, cur), maxPage)
  }
  stagePages.value = clamped
  resetAllFlips()
})

watch(() => props.resetEpoch, () => {
  stagePages.value = {}
  resetAllFlips()
})

watch(() => props.stages, async () => {
  const validIndices = new Set(props.stages.map((s) => s.stageIndex))
  const nextPages: Record<number, number> = {}
  for (const stage of props.stages) {
    if (!validIndices.has(stage.stageIndex)) continue
    const maxPage = Math.max(1, Math.ceil(stage.nodes.length / stagePageSize.value))
    nextPages[stage.stageIndex] = Math.min(Math.max(1, getStagePage(stage.stageIndex)), maxPage)
  }
  stagePages.value = nextPages
  await nextTick()
  bindObserver()
})

onMounted(async () => {
  await nextTick()
  bindObserver()
})

onBeforeUnmount(() => {
  disconnectObserver()
  resizeObserver = null
})
</script>

<template>
  <section
    ref="boardRef"
    class="roadmap-board"
    data-testid="mastery-roadmap-board"
    aria-label="先修分层能力路线图"
  >
    <header v-if="stages.length" class="roadmap-board-toolbar no-print">
      <div class="roadmap-board-summary">
        <strong>先修能力路线图</strong>
        <span>共 {{ stages.length }} 个阶段 · 当前每页 {{ rowsPerPage }} 行（{{ stagePageSize }} 项/页）</span>
      </div>
      <div
        v-squash-track="{ itemSelector: '.roadmap-row-btn', variant: 'accent-soft' }"
        class="roadmap-row-switch"
        role="radiogroup"
        aria-label="每页显示行数"
      >
        <button
          type="button"
          role="radio"
          class="roadmap-row-btn"
          :class="{ active: rowsPerPage === 1 }"
          :aria-checked="rowsPerPage === 1"
          data-testid="roadmap-rows-1"
          @click="setRowsPerPage(1)"
        >
          1 行/页
        </button>
        <button
          type="button"
          role="radio"
          class="roadmap-row-btn"
          :class="{ active: rowsPerPage === 2 }"
          :aria-checked="rowsPerPage === 2"
          data-testid="roadmap-rows-2"
          @click="setRowsPerPage(2)"
        >
          2 行/页
        </button>
      </div>
    </header>

    <div v-if="!stages.length" class="empty-state">
      <strong>当前筛选条件下暂无路线图节点</strong>
    </div>

    <div v-else class="roadmap-stages-stack">
      <template v-for="entry in stageEntries" :key="entry.stage.stageIndex">
        <article
          class="roadmap-stage"
          :class="`stage-state-${entry.stats.state}`"
          :data-testid="`roadmap-stage-${entry.stage.stageIndex}`"
        >
          <div class="roadmap-stage-rail">
            <div class="roadmap-stage-rail-top">
              <span class="roadmap-stage-badge" :aria-label="entry.stats.state === 'completed' ? `第 ${entry.stage.stageIndex} 阶段已全部掌握` : `第 ${entry.stage.stageIndex} 阶段`">
                <Check v-if="entry.stats.state === 'completed'" :size="13" aria-hidden="true" />
                <template v-else>{{ entry.stage.stageIndex }}</template>
              </span>
              <div class="roadmap-stage-heading">
                <h3>{{ entry.stage.title }}</h3>
                <small>{{ entry.stats.totalCount }} 个知识点</small>
              </div>
            </div>

            <div
              class="roadmap-stage-progress"
              :data-testid="`roadmap-stage-progress-${entry.stage.stageIndex}`"
            >
              <div class="roadmap-stage-progress-head">
                <span>阶段达成</span>
                <strong>{{ entry.stats.masteredPercent }}%</strong>
              </div>
              <div
                class="roadmap-stage-bar"
                role="progressbar"
                :aria-valuenow="entry.stats.masteredPercent"
                aria-valuemin="0"
                aria-valuemax="100"
                :aria-label="`${entry.stage.title}已掌握占比 ${entry.stats.masteredPercent}%，平均保持度 ${entry.stats.avgEffectiveMastery}%`"
              >
                <span
                  class="roadmap-stage-bar-mastered"
                  :style="{ width: entry.stats.masteredPercent + '%' }"
                ></span>
                <span
                  class="roadmap-stage-bar-active"
                  :style="{ width: entry.stats.inProgressPercent + '%' }"
                ></span>
              </div>
              <p class="roadmap-stage-progress-meta">
                已掌握 {{ entry.stats.masteredCount }}/{{ entry.stats.totalCount }}<template v-if="entry.stats.inProgressCount > 0"> · 学习中 {{ entry.stats.inProgressCount }}</template>
              </p>
              <p class="roadmap-stage-progress-meta is-subtle">
                平均保持度 {{ entry.stats.avgEffectiveMastery }}%
              </p>
              <div
                v-if="entry.stats.blockedCount > 0 || entry.stats.alertCount > 0"
                class="roadmap-stage-flags"
              >
                <span v-if="entry.stats.blockedCount > 0" class="roadmap-flag-pill is-blocked">
                  {{ entry.stats.blockedCount }} 项阻塞
                </span>
                <span v-if="entry.stats.alertCount > 0" class="roadmap-flag-pill is-alert">
                  {{ entry.stats.alertCount }} 项待巩固
                </span>
              </div>
            </div>
          </div>

          <div class="roadmap-stage-main">
            <ContentSwapStage
              :swap-key="`${rowsPerPage}-${entry.paged.page}`"
              :direction="stageSwapDirs[entry.stage.stageIndex] ?? 1"
              variant="slide"
              :disabled="isPrinting"
            >
              <div
                class="roadmap-stage-cards"
                :style="{ '--roadmap-cols': String(stageColumns) }"
              >
              <FlipCard3D
                v-for="node in entry.paged.items"
                :key="node.id"
                :flipped="isFlipped(node.id)"
                :instant-reset-key="localFlipResetEpoch"
                class="roadmap-card"
                :class="[statusClass(node.status), { selected: selectedNodeId === node.id }]"
                :aria-label-front="`${node.name}：点击翻面查看先修依赖与学习入口`"
                :aria-label-back="`${node.name} 详情：点击空白处翻回正面`"
                :surface-test-id="`roadmap-flip-card-${node.id}`"
                :front-test-id="`roadmap-flip-front-${node.id}`"
                :back-test-id="`roadmap-flip-back-${node.id}`"
                @update:flipped="setFlipped(node.id, $event)"
              >
                <template #front>
                  <div class="roadmap-card-face-body">
                    <div class="roadmap-card-head">
                      <strong>{{ node.name }}</strong>
                      <span class="roadmap-status-pill">{{ statusLabel(node.status) }}</span>
                    </div>
                    <div class="roadmap-card-progress">
                      <span class="roadmap-card-progress-peak" :style="{ width: peakMasteryPercent(node) + '%' }"></span>
                      <i :style="{ width: effectiveMasteryPercent(node) + '%' }"></i>
                    </div>
                    <p class="roadmap-card-meta">保持度 {{ effectiveMasteryPercent(node) }}% · 峰值 {{ peakMasteryPercent(node) }}%</p>
                    <p v-if="retentionAlertLabel(node)" class="roadmap-alert-row">
                      <span class="retention-alert-badge" :class="'urgency-' + normalizeReviewUrgency(node).toLowerCase()">
                        <Clock3 :size="12" aria-hidden="true" />{{ retentionAlertLabel(node) }}
                      </span>
                    </p>
                    <span class="roadmap-flip-hint">点击翻面查看先修与入口</span>
                  </div>
                </template>
                <template #back="{ toggle }">
                  <div class="roadmap-card-face-body">
                    <div class="roadmap-back-head">
                      <div>
                        <small class="roadmap-entity-label">{{ node.graphEntity || node.name }}</small>
                        <strong>{{ node.name }}</strong>
                      </div>
                      <button
                        type="button"
                        class="text-button roadmap-back-close"
                        :data-testid="`roadmap-flip-back-btn-${node.id}`"
                        @click="toggle"
                      >
                        <RotateCw :size="13" aria-hidden="true" />翻回
                      </button>
                    </div>
                    <p class="roadmap-card-meta">
                      答对 {{ node.correctCount }} / {{ node.attemptCount }} 次
                      <template v-if="typeof node.feynmanScore === 'number'"> · 费曼复述 {{ Math.round(node.feynmanScore) }}%</template>
                      <template v-if="node.dueReviewCount"> · 待复习 {{ node.dueReviewCount }}</template>
                    </p>
                    <p v-if="node.prerequisiteIds.length" class="roadmap-prereq-line">
                      先修: {{ node.prerequisiteIds.map(pid => nodeNameById.get(pid) || `#${pid}`).join('、') }}
                    </p>
                    <div class="roadmap-card-actions">
                      <button type="button" class="text-button" :data-testid="`roadmap-evidence-${node.id}`" @click="emit('openEvidence', node.id)">图谱证据<ArrowRight :size="13" aria-hidden="true" /></button>
                      <button type="button" class="text-button" :data-testid="`roadmap-study-${node.id}`" @click="emit('study', node)">课程阅读<ArrowRight :size="13" aria-hidden="true" /></button>
                      <button type="button" class="text-button" :data-testid="`roadmap-practice-${node.id}`" @click="emit('practice', node)">专项练习<ArrowRight :size="13" aria-hidden="true" /></button>
                      <button v-if="retentionAlertLabel(node) || node.dueReviewCount > 0" type="button" class="text-button roadmap-review-btn" :data-testid="`roadmap-review-${node.id}`" @click="emit('review')">间隔复习<ArrowRight :size="13" aria-hidden="true" /></button>
                    </div>
                  </div>
                </template>
              </FlipCard3D>
              </div>
            </ContentSwapStage>

            <nav
              v-if="!isPrinting && entry.paged.totalPages > 1"
              class="roadmap-stage-pagination no-print"
              :data-testid="`roadmap-stage-pagination-${entry.stage.stageIndex}`"
              :aria-label="`${entry.stage.title}分页`"
            >
              <span class="roadmap-stage-page-status">
                第 {{ entry.paged.page }} / {{ entry.paged.totalPages }} 页 · 显示 {{ entry.paged.startIndex }}–{{ entry.paged.endIndex }} / 共 {{ entry.stats.totalCount }} 个
              </span>
              <div class="roadmap-stage-page-controls">
                <button
                  type="button"
                  class="button button-outline button-small"
                  :disabled="entry.paged.page <= 1"
                  :data-testid="`roadmap-stage-${entry.stage.stageIndex}-prev`"
                  @click="setStagePage(entry.stage.stageIndex, entry.paged.page - 1, entry.paged.totalPages)"
                >
                  <ChevronLeft :size="14" aria-hidden="true" />上一页
                </button>
                <div class="roadmap-stage-page-numbers">
                  <template v-for="item in entry.pageButtons" :key="item.key">
                    <button
                      v-if="item.page !== null"
                      type="button"
                      class="roadmap-page-num"
                      :class="{ active: item.page === entry.paged.page }"
                      :aria-current="item.page === entry.paged.page ? 'page' : undefined"
                      :data-testid="`roadmap-stage-${entry.stage.stageIndex}-page-${item.page}`"
                      @click="setStagePage(entry.stage.stageIndex, item.page, entry.paged.totalPages)"
                    >
                      {{ item.label }}
                    </button>
                    <span v-else class="roadmap-page-ellipsis" aria-hidden="true">{{ item.label }}</span>
                  </template>
                </div>
                <button
                  type="button"
                  class="button button-outline button-small"
                  :disabled="entry.paged.page >= entry.paged.totalPages"
                  :data-testid="`roadmap-stage-${entry.stage.stageIndex}-next`"
                  @click="setStagePage(entry.stage.stageIndex, entry.paged.page + 1, entry.paged.totalPages)"
                >
                  下一页<ChevronRight :size="14" aria-hidden="true" />
                </button>
              </div>
            </nav>
          </div>
        </article>

        <div
          v-if="entry.transition"
          class="roadmap-stage-connector"
          :class="`connector-${entry.transition.status}`"
          :data-testid="`roadmap-connector-${entry.transition.fromStageIndex}-${entry.transition.toStageIndex}`"
        >
          <svg
            class="roadmap-connector-arrow"
            viewBox="0 0 24 38"
            width="24"
            height="38"
            aria-hidden="true"
          >
            <line
              class="roadmap-arrow-track"
              :class="{ 'is-empty': entry.transition.fromMasteredPercent === 0 }"
              x1="12"
              y1="2"
              x2="12"
              y2="27"
            />
            <line
              v-if="entry.transition.fromMasteredPercent > 0"
              class="roadmap-arrow-fill"
              x1="12"
              y1="2"
              x2="12"
              :y2="2 + (25 * entry.transition.fromMasteredPercent) / 100"
            />
            <path class="roadmap-arrow-head" d="M7 24 L12 33 L17 24" />
          </svg>
          <div class="roadmap-connector-pill">
            <span class="roadmap-connector-title">
              第 {{ entry.transition.fromStageIndex }} → {{ entry.transition.toStageIndex }} 阶段
            </span>
            <span class="roadmap-connector-mini-bar" aria-hidden="true">
              <span
                class="roadmap-connector-mini-fill"
                :style="{ width: entry.transition.fromMasteredPercent + '%' }"
              ></span>
            </span>
            <strong class="roadmap-connector-pct">{{ entry.transition.fromMasteredPercent }}%</strong>
            <span class="roadmap-connector-summary">{{ entry.transition.summaryLabel }}</span>
          </div>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.roadmap-board {
  display: grid;
  gap: 12px;
  min-width: 0;
  font-variant-numeric: tabular-nums;
}

.roadmap-board-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 10px 14px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.roadmap-board-summary {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 12px;
  min-width: 0;
}

.roadmap-board-summary strong {
  font-size: var(--fs-body);
  color: var(--text);
}

.roadmap-board-summary span {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.roadmap-row-switch {
  display: inline-flex;
  gap: 4px;
  padding: 3px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.roadmap-row-btn {
  min-height: 28px;
  padding: 4px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: color var(--motion-fast), background-color var(--motion-fast);
}

.roadmap-row-btn.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.roadmap-stages-stack {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.roadmap-stage {
  display: grid;
  grid-template-columns: 210px minmax(0, 1fr);
  gap: 16px;
  min-width: 0;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
}

.roadmap-stage-rail {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 14px;
  min-width: 0;
  padding-right: 16px;
  border-right: 1px solid var(--border-soft);
}

.roadmap-stage-rail-top {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
}

.roadmap-stage-heading {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.roadmap-stage-heading h3 {
  margin: 0;
  font-size: var(--fs-body);
  color: var(--text);
  overflow-wrap: anywhere;
}

.roadmap-stage-heading small {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.roadmap-stage-badge {
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  font-size: var(--fs-caption);
  font-weight: 700;
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text-muted);
}

.stage-state-active .roadmap-stage-badge {
  border-color: var(--dock-selected-border);
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.stage-state-completed .roadmap-stage-badge {
  border-color: var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}

.stage-state-pending .roadmap-stage-badge {
  border-color: var(--border-default);
  background: var(--surface-soft);
  color: var(--text-subtle);
}

.roadmap-stage-progress {
  display: grid;
  gap: 6px;
  margin-top: auto;
  padding: 10px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.roadmap-stage-progress-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.roadmap-stage-progress-head span {
  font-size: var(--fs-caption);
  color: var(--text-muted);
  font-weight: 600;
}

.roadmap-stage-progress-head strong {
  font-size: var(--fs-body);
  color: var(--text);
}

.stage-state-completed .roadmap-stage-progress-head strong {
  color: var(--accent-strong);
}

.roadmap-stage-bar {
  display: flex;
  align-items: stretch;
  height: 8px;
  width: 100%;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.roadmap-stage-bar-mastered {
  display: block;
  height: 100%;
  background: var(--accent);
  transition: width 360ms var(--ease-out-expo);
}

.roadmap-stage-bar-active {
  display: block;
  height: 100%;
  background: var(--warning);
  transition: width 360ms var(--ease-out-expo);
}

.roadmap-stage-progress-meta {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
  line-height: 1.4;
}

.roadmap-stage-progress-meta.is-subtle {
  color: var(--text-subtle);
}

.roadmap-stage-flags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  padding-top: 2px;
}

.roadmap-flag-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 6px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.roadmap-flag-pill.is-blocked {
  color: var(--danger);
  background: var(--danger-soft);
}

.roadmap-flag-pill.is-alert {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.roadmap-stage-main {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}

.roadmap-stage-cards {
  display: grid;
  grid-template-columns: repeat(var(--roadmap-cols, 3), minmax(0, 1fr));
  grid-auto-rows: 1fr;
  align-items: stretch;
  gap: 12px;
  min-width: 0;
}

.roadmap-card {
  height: 100%;
  --flip-padding: 14px;
  --flip-surface: var(--surface-soft);
  --flip-back-surface: var(--surface);
  --flip-border: var(--border-soft);
  --flip-radius: var(--radius-sm);
  --flip-shadow: none;
}

.roadmap-card.selected {
  --flip-border: var(--border-focus);
  --flip-surface: var(--accent-soft);
}

.roadmap-card-face-body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.roadmap-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.roadmap-card-head strong {
  font-size: var(--fs-body);
  color: var(--text);
  overflow-wrap: anywhere;
}

.roadmap-status-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  background: var(--warning-soft);
  color: var(--warning-strong);
  white-space: nowrap;
}

.mastery-mastered .roadmap-status-pill {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.mastery-in_progress .roadmap-status-pill {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.mastery-up_next .roadmap-status-pill {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.mastery-blocked .roadmap-status-pill {
  color: var(--danger);
  background: var(--danger-soft);
}

.roadmap-card-progress {
  position: relative;
  height: 6px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.roadmap-card-progress-peak {
  position: absolute;
  inset: 0 auto 0 0;
  height: 100%;
  background: color-mix(in srgb, var(--accent) 26%, transparent);
  border-radius: inherit;
  transition: width 360ms var(--ease-out-expo);
}

.roadmap-card-progress i {
  position: relative;
  z-index: 1;
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
  transition: width 360ms var(--ease-out-expo);
}

.roadmap-card-meta,
.roadmap-prereq-line {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.roadmap-alert-row {
  margin: 0;
}

.retention-alert-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.retention-alert-badge.urgency-fading {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.retention-alert-badge.urgency-due {
  color: var(--danger);
  background: var(--danger-soft);
}

.retention-alert-badge.urgency-fresh {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.roadmap-flip-hint {
  margin-top: auto;
  font-size: var(--fs-caption);
  color: var(--text-subtle);
  font-weight: 500;
}

.roadmap-back-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.roadmap-back-head > div {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.roadmap-entity-label {
  font-size: var(--fs-caption);
  color: var(--accent-strong);
  font-weight: 600;
  overflow-wrap: anywhere;
}

.roadmap-back-head strong {
  font-size: var(--fs-body);
  color: var(--text);
  overflow-wrap: anywhere;
}

.roadmap-back-close {
  flex-shrink: 0;
  min-height: 28px;
  font-size: var(--fs-caption);
}

.roadmap-card-actions {
  margin-top: auto;
  display: flex;
  flex-wrap: wrap;
  gap: 6px 10px;
  padding-top: 6px;
  border-top: 1px solid var(--border-soft);
}

.roadmap-card-actions .text-button {
  min-height: 32px;
}

.roadmap-review-btn {
  color: var(--warning-strong);
}

.roadmap-stage-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 14px;
  padding-top: 10px;
  border-top: 1px solid var(--border-soft);
}

.roadmap-stage-page-status {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.roadmap-stage-page-controls,
.roadmap-stage-page-numbers {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.roadmap-page-num {
  min-width: 30px;
  min-height: 30px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: border-color var(--motion-fast), color var(--motion-fast), background-color var(--motion-fast);
}

.roadmap-page-num:hover:not(.active) {
  border-color: var(--border-strong);
  color: var(--text);
  background: var(--surface-soft);
}

.roadmap-page-num.active {
  color: var(--dock-selected-text);
  background: var(--dock-selected-bg);
  border-color: var(--dock-selected-border);
}

.roadmap-page-ellipsis {
  padding: 0 4px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.roadmap-stage-connector {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-left: 17px;
  min-height: 40px;
}

.roadmap-connector-arrow {
  flex: none;
  overflow: visible;
}

.roadmap-arrow-track {
  stroke: var(--border-strong);
  stroke-width: 2.5;
  stroke-linecap: round;
  opacity: 0.45;
}

.roadmap-arrow-track.is-empty {
  stroke-dasharray: 3 3;
}

.roadmap-arrow-fill {
  stroke: var(--accent);
  stroke-width: 2.5;
  stroke-linecap: round;
  transition: stroke-dashoffset 360ms var(--ease-out-expo);
}

.roadmap-arrow-head {
  fill: none;
  stroke: var(--border-strong);
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.connector-progress .roadmap-arrow-head {
  stroke: var(--warning-strong);
}

.connector-complete .roadmap-arrow-head {
  stroke: var(--accent);
}

.connector-locked .roadmap-arrow-head {
  stroke: var(--border-strong);
  opacity: 0.65;
}

.roadmap-connector-pill {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
  padding: 5px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.connector-complete .roadmap-connector-pill {
  background: var(--accent-soft);
  border-color: var(--dock-selected-border);
  color: var(--accent-strong);
}

.connector-progress .roadmap-connector-pill {
  border-color: var(--border-default);
}

.roadmap-connector-title {
  font-weight: 600;
  color: var(--text);
}

.connector-complete .roadmap-connector-title {
  color: var(--accent-strong);
}

.roadmap-connector-mini-bar {
  width: 44px;
  height: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
}

.roadmap-connector-mini-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 360ms var(--ease-out-expo);
}

.roadmap-connector-pct {
  font-size: var(--fs-caption);
  color: var(--text);
}

.connector-complete .roadmap-connector-pct {
  color: var(--accent-strong);
}

.roadmap-connector-summary {
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.connector-complete .roadmap-connector-summary {
  color: var(--accent-strong);
}

@media (max-width: 900px) {
  .roadmap-stage {
    grid-template-columns: 1fr;
  }

  .roadmap-stage-cards {
    grid-auto-rows: auto;
  }

  .roadmap-stage-rail {
    padding-right: 0;
    padding-bottom: 12px;
    border-right: 0;
    border-bottom: 1px solid var(--border-soft);
  }

  .roadmap-stage-progress {
    margin-top: 0;
  }

  .roadmap-stage-pagination {
    justify-content: center;
  }

  .roadmap-stage-connector {
    padding-left: 0;
    justify-content: center;
    flex-wrap: wrap;
    text-align: center;
  }

  .roadmap-connector-pill {
    justify-content: center;
  }
}

@media (max-width: 620px) {
  .roadmap-stage {
    padding: var(--card-padding);
  }
}

@media print {
  .roadmap-stage-cards {
    grid-auto-rows: auto;
  }

  .roadmap-stage-pagination,
  .roadmap-board-toolbar {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .roadmap-row-btn,
  .roadmap-stage-bar-mastered,
  .roadmap-stage-bar-active,
  .roadmap-card-progress-peak,
  .roadmap-card-progress i,
  .roadmap-page-num,
  .roadmap-arrow-fill,
  .roadmap-connector-mini-fill {
    transition: none;
  }
}
</style>
