<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type * as echarts from 'echarts'
import { ArrowRight, BookOpen, Check, CircleAlert, CircleCheck, CircleX, Clock3, Download, Pause, RotateCcw } from '@lucide/vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { learningApi, type SpacedReviewCard, type SpacedReviewResult } from '../api/client'
import { buildSevenDayReviewForecast, getSpacedRatingPreviews } from '../domain/graphAlgorithms'
import { exportChartAsPng, safeDisposeChart, syncChartInstance } from '../domain/chartExport'
import { buildReviewForecastChartOption } from '../domain/learningAnalyticsCharts'
import SectionHeading from '../components/SectionHeading.vue'
import LearningContextActions from '../components/LearningContextActions.vue'
import WrongQuestionWorkbenchModal from '../components/WrongQuestionWorkbenchModal.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import { vReveal } from '../directives/vReveal'
import { useInViewOnce } from '../composables/useInViewOnce'
import { useTheme } from '../composables/useTheme'

const router = useRouter()
const route = useRoute()
const dueCards = ref<SpacedReviewCard[]>([])
const pausedCards = ref<SpacedReviewCard[]>([])
const workbenchOpen = ref(false)
const showingPaused = ref(false)
const index = ref(0)
const selected = ref<string[]>([])
const rating = ref<number | null>(null)
const result = ref<SpacedReviewResult | null>(null)
const loading = ref(true)
const hasLoadedOnce = ref(false)
const submitting = ref(false)
const error = ref('')
let loadSeq = 0
const cards = computed(() => showingPaused.value ? pausedCards.value : dueCards.value)
const current = computed(() => cards.value[index.value])
const reviewStageDir = ref<1 | -1>(1)
const reviewStageKey = computed(() => `${showingPaused.value ? 'paused' : 'due'}:${current.value?.wrongQuestionId ?? 'empty'}`)
const answers = computed(() => result.value?.correctAnswer ?? [])
const ratingPreviews = getSpacedRatingPreviews()
const showReviewAside = computed(() => !loading.value && Boolean(dueCards.value.length || pausedCards.value.length))
const reviewProgressPercent = computed(() => cards.value.length ? Math.round(((index.value + 1) / cards.value.length) * 100) : 0)
const forecast = computed(() => buildSevenDayReviewForecast(dueCards.value, pausedCards.value))
const { isDark } = useTheme()
const forecastCardRef = ref<HTMLElement | null>(null)
const forecastHost = ref<HTMLElement | null>(null)
const { inView: forecastInView } = useInViewOnce(forecastCardRef, { threshold: 0.2 })
let forecastChart: echarts.ECharts | null = null

function renderForecastChart() {
  const visible = !loading.value && Boolean(dueCards.value.length || pausedCards.value.length)
  if (!visible || !forecastHost.value) {
    forecastChart = syncChartInstance(forecastChart, null, null)
    return
  }
  if (!forecastInView.value) return
  forecastChart = syncChartInstance(
    forecastChart,
    forecastHost.value,
    buildReviewForecastChartOption(forecast.value.buckets, isDark.value),
  )
}

function exportForecastChart() {
  exportChartAsPng(forecastChart, 'slp-review-forecast', isDark.value)
}

function resizeForecastChart() {
  try {
    forecastChart?.resize()
  } catch {
    // 忽略隐藏容器 resize
  }
}

watch(
  [forecast, isDark, forecastInView, loading],
  () => {
    void nextTick(renderForecastChart)
  },
  { deep: true },
)

function clearAnswer() {
  selected.value = []
  rating.value = null
  result.value = null
}

function extractStatus(cause: unknown): number | undefined {
  return (cause as { response?: { status?: number } } | null)?.response?.status
}

function extractErrorMessage(cause: unknown, fallback: string): string {
  const res = (cause as { response?: { data?: { message?: string; detail?: string } } } | null)?.response
  return res?.data?.message || res?.data?.detail || fallback
}

async function fetchDueCardsWithRetry(targetId?: number): Promise<SpacedReviewCard[]> {
  try {
    return await learningApi.spacedReviewsDue(targetId)
  } catch (cause) {
    const status = extractStatus(cause)
    if (status === 401 || status === 403 || status === 404) throw cause
    await new Promise(resolve => globalThis.setTimeout(resolve, 200))
    return await learningApi.spacedReviewsDue(targetId)
  }
}

async function load() {
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    const targetId = typeof route.query.wrongQuestionId === 'string' ? Number(route.query.wrongQuestionId) : undefined
    const due = await fetchDueCardsWithRetry(targetId)
    if (seq !== loadSeq) return
    let paused: SpacedReviewCard[] = []
    try {
      paused = await learningApi.spacedReviewsPaused()
    } catch {
      paused = []
    }
    if (seq !== loadSeq) return
    dueCards.value = due
    pausedCards.value = paused
    reviewStageDir.value = showingPaused.value ? -1 : 1
    showingPaused.value = false
    index.value = 0
    workbenchOpen.value = false
    clearAnswer()
    hasLoadedOnce.value = true
  } catch (cause) {
    if (seq === loadSeq) error.value = extractErrorMessage(cause, '暂时无法读取复习题，请检查服务连接后重试。')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function showPaused() { if (submitting.value) return; reviewStageDir.value = 1; showingPaused.value=true; index.value=0; workbenchOpen.value=false; clearAnswer() }
function showDue() { if (submitting.value) return; reviewStageDir.value = -1; showingPaused.value=false; index.value=0; workbenchOpen.value=false; clearAnswer() }

function toggle(key: string) {
  if (!current.value || result.value || showingPaused.value || submitting.value) return
  selected.value = current.value.questionType === 'MULTIPLE'
    ? selected.value.includes(key) ? selected.value.filter(value => value !== key) : [...selected.value, key]
    : [key]
}

async function submit() {
  if (!current.value || !selected.value.length || rating.value === null || submitting.value) return
  const seq = loadSeq
  const targetWrongId = current.value.wrongQuestionId
  submitting.value = true
  error.value = ''
  try {
    const response = await learningApi.submitSpacedReview(targetWrongId, {
      answer: [...selected.value], recallRating: rating.value, requestKey: crypto.randomUUID(),
    })
    if (seq !== loadSeq || current.value?.wrongQuestionId !== targetWrongId) return
    result.value = response
    window.dispatchEvent(new Event('learning:changed'))
  } catch (cause) {
    if (seq === loadSeq) error.value = extractErrorMessage(cause, '提交失败，复习任务未更新。请重试。')
  } finally {
    submitting.value = false
  }
}

async function setState(state: 'ACTIVE' | 'PAUSED' | 'MASTERED') {
  if (!current.value || submitting.value) return
  const seq = loadSeq
  const targetWrongId = current.value.wrongQuestionId
  submitting.value = true
  error.value = ''
  try {
    await learningApi.setSpacedReviewState(targetWrongId, state)
    if (seq !== loadSeq) return
    await load()
    window.dispatchEvent(new Event('learning:changed'))
  } catch {
    if (seq === loadSeq) error.value = '复习状态更新失败，请检查服务连接后重试。'
  } finally {
    submitting.value = false
  }
}

function next() {
  if (submitting.value) return
  workbenchOpen.value = false
  if (index.value + 1 < cards.value.length) {
    reviewStageDir.value = 1
    index.value++
    clearAnswer()
  } else {
    void load()
  }
}

function onReviewKey(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  if (event.isComposing || event.keyCode === 229 || event.altKey || event.ctrlKey || event.metaKey || target?.closest('input, textarea, select, [contenteditable="true"]')) return
  if (event.key === 'Enter' && result.value && !loading.value && !showingPaused.value) {
    event.preventDefault()
    next()
    return
  }
  if (!/^[1-9]$/.test(event.key) || !current.value || result.value || submitting.value || showingPaused.value) return
  const option = current.value.options[Number(event.key) - 1]
  if (option) {
    event.preventDefault()
    toggle(option.key)
  }
}

onMounted(() => {
  void load()
  window.addEventListener('keydown', onReviewKey)
  window.addEventListener('resize', resizeForecastChart)
})
watch(() => route.query.wrongQuestionId, (next, prev) => {
  if (next !== prev) void load()
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onReviewKey)
  window.removeEventListener('resize', resizeForecastChart)
  safeDisposeChart(forecastChart)
  forecastChart = null
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal title="到期复习" description="结合答题表现与回忆评分安排下次复习">
      <button v-if="pausedCards.length" class="button button-outline" :disabled="loading" @click="showPaused"><Pause :size="15" />暂停题目 {{ pausedCards.length }}</button>
      <button class="button button-outline" :disabled="loading" @click="load"><RotateCcw :size="15" />刷新队列</button>
    </SectionHeading>
    <div v-if="error" class="inline-notice" role="alert"><CircleAlert :size="16" /><span>{{ error }}</span><button class="text-button" @click="load">重试</button></div>
    <div class="review-layout" :class="{ 'has-aside': showReviewAside }">
      <div class="review-main-col">
        <SkeletonCrossfade
          :loading="!hasLoadedOnce && loading"
          :has-content="hasLoadedOnce || !loading"
          :delay-ms="150"
          :min-display-ms="220"
          min-height="240px"
          label="正在读取复习题"
        >
          <template #skeleton="{ exiting }">
            <ContentSkeleton variant="flashcard" :rows="1" :delay-ms="0" :exiting="exiting" label="正在读取复习题" />
          </template>
          <ContentSwapStage
            :swap-key="reviewStageKey"
            :direction="reviewStageDir"
            :disabled="!hasLoadedOnce"
          >
          <section v-if="current" class="review-workspace" :class="{ 'is-refreshing': loading && hasLoadedOnce }">
          <div class="review-progress"><span><Clock3 :size="15" />{{ showingPaused ? '已暂停' : '到期' }} {{ cards.length }} 题</span><span>{{ index + 1 }} / {{ cards.length }}</span></div>
          <div class="review-context"><span class="eyebrow">{{ current.knowledgePoint || '课程知识点' }}</span><span>此前答错 {{ current.wrongCount }} 次</span><span>上次间隔 {{ current.previousIntervalMinutes || 0 }} 分钟</span></div>
          <h2 class="review-question">{{ current.question }}</h2>
          <LearningContextActions compact :context="{ entity: current.knowledgePoint }" />
          <div class="review-options">
            <button v-for="option in current.options" :key="option.key" class="answer-option" :class="{ selected: selected.includes(option.key), correct: result && answers.includes(option.key), incorrect: result && selected.includes(option.key) && !answers.includes(option.key) }" :disabled="!!result || submitting || showingPaused" :aria-pressed="selected.includes(option.key)" @click="toggle(option.key)">
              <span class="option-marker">{{ option.key }}</span><span>{{ option.text }}</span><Check v-if="result && answers.includes(option.key)" :size="17" /><CircleX v-else-if="result && selected.includes(option.key) && !answers.includes(option.key)" :size="17" />
            </button>
          </div>
          <div v-if="showingPaused" class="review-actions"><button class="button button-outline" @click="showDue">返回到期队列</button><button class="button button-dark" :disabled="submitting" @click="setState('ACTIVE')">恢复并立即安排<RotateCcw :size="15" /></button></div>
          <ContentSwapStage
            v-else
            :key="current.wrongQuestionId"
            :swap-key="Boolean(result)"
            variant="rise"
          >
            <template v-if="!result">
              <fieldset class="recall-rating">
                <legend>不看提示，刚才回忆答案的难度</legend>
                <label v-for="item in ratingPreviews" :key="item.rating" class="rating-choice">
                  <input v-model="rating" type="radio" name="recall-rating" :value="item.rating" />
                  <span>{{ item.label }}</span>
                  <small class="rating-interval-preview" data-testid="review-interval-preview">答对 {{ item.correctText }}</small>
                </label>
                <small>答题错误时，下次间隔固定缩短到 10 分钟；评分仅用于按既定固定间隔（10分钟/1天/3天/7天）安排下次复习。</small>
              </fieldset>
              <div class="review-actions"><button class="button button-outline" :disabled="submitting" @click="setState('PAUSED')"><Pause :size="15" />暂停此题</button><button class="button button-dark" :disabled="!selected.length || rating === null || submitting" @click="submit">{{ submitting ? '提交中…' : '提交复习' }}<ArrowRight :size="15" /></button></div>
            </template>
            <div v-else class="review-result" :class="result.correct ? 'result-correct' : 'result-wrong'">
              <strong>{{ result.correct ? '回答正确' : '本次回答有误' }}</strong><p>{{ result.explanation || '服务端暂未提供解析。' }}</p>
              <p>下一次复习：{{ result.intervalMinutes }} 分钟后 · {{ new Date(result.nextDueAt).toLocaleString('zh-CN') }}</p>
              <p>连续达到“正确且一般/轻松”：{{ result.consecutiveSuccessfulReviews }} / 3{{ result.mastered ? '，已达到复习掌握条件' : '' }}</p>
              <div class="review-actions">
                <button v-if="!result.correct" type="button" class="button button-dark button-small" data-testid="review-open-workbench" @click="workbenchOpen = true">立即 AI 归因并做同类变式题</button>
                <button class="button button-dark" @click="next">{{ index + 1 < cards.length ? '下一道题' : '完成' }}<ArrowRight :size="15" /></button>
              </div>
            </div>
          </ContentSwapStage>
          <div v-if="!showingPaused" class="review-footer">
            <RouterLink
              v-if="current.sectionId"
              class="text-button"
              :to="{ path: '/courses', query: { sectionId: String(current.sectionId) } }"
              data-testid="review-reread-section"
            >
              <BookOpen :size="14" />重读对应小节
            </RouterLink>
            <button class="text-button" @click="router.push('/wrong-book')"><BookOpen :size="14" />错题整理</button>
            <button class="text-button" :disabled="submitting" @click="setState('MASTERED')">手动标记已掌握</button>
          </div>
        </section>
        <section v-else class="empty-state"><CircleCheck :size="25" /><strong>{{ showingPaused ? '没有暂停的错题' : dueCards.length ? '本次到期复习已完成' : '目前没有到期复习' }}</strong><span>{{ dueCards.length ? '稍后刷新查看新到期任务。' : '错题答错后会进入复习队列。' }}</span><button v-if="showingPaused" class="button button-outline" @click="showDue">返回到期队列</button><button v-else class="button button-outline" @click="router.push('/study-plan')">查看每日计划<ArrowRight :size="15" /></button></section>
          </ContentSwapStage>
        </SkeletonCrossfade>
      </div>
      <aside v-if="showReviewAside" class="review-aside">
        <section class="review-side-card" data-testid="review-side-summary" aria-label="本轮复习节奏">
          <div class="review-side-head">
            <h3>本轮复习节奏</h3>
            <span class="review-side-badge">{{ showingPaused ? '已暂停队列' : '到期队列' }}</span>
          </div>
          <div v-if="current" class="review-side-progress">
            <div class="review-side-progress-meta">
              <span>当前进度</span>
              <strong>{{ cards.length ? `${index + 1} / ${cards.length}` : '0 / 0' }}</strong>
            </div>
            <div class="review-side-progress-track" aria-hidden="true">
              <div class="review-side-progress-fill" :style="{ width: `${reviewProgressPercent}%` }"></div>
            </div>
          </div>
          <div class="review-side-stats">
            <div class="review-side-stat">
              <span>待复习</span>
              <strong>{{ dueCards.length }} 题</strong>
            </div>
            <div class="review-side-stat">
              <span>已暂停</span>
              <strong>{{ pausedCards.length }} 题</strong>
            </div>
          </div>
          <div class="review-side-tips">
            <p>连续 3 次答对且评分为一般/轻松自动标记掌握。</p>
            <p>
              <kbd class="review-side-kbd">1</kbd>–<kbd class="review-side-kbd">4</kbd> 选答案 ·
              <kbd class="review-side-kbd">Enter</kbd> 下一题
            </p>
          </div>
        </section>
        <section
          ref="forecastCardRef"
          class="review-forecast-card"
          data-testid="review-forecast-chart"
          aria-label="未来七天到期复习分布"
        >
          <div class="review-forecast-head">
            <h3>未来 7 天到期复习分布</h3>
            <div class="chart-head-actions no-print">
              <span class="review-forecast-meta">
                当前到期 <AnimatedNumber :value="dueCards.length" :ready="!loading" :in-view="forecastInView" /> 题 · 已暂停 <AnimatedNumber :value="forecast.pausedCount" :ready="!loading" :in-view="forecastInView" /> 题
              </span>
              <button
                type="button"
                class="chart-export-btn"
                data-testid="export-review-forecast-png"
                aria-label="导出未来 7 天到期复习分布 PNG"
                @click="exportForecastChart"
              >
                <Download :size="13" aria-hidden="true" />
                <span>导出 PNG</span>
              </button>
            </div>
          </div>
          <div
            ref="forecastHost"
            class="review-forecast-canvas"
            role="img"
            aria-label="按到期日期统计的未来七天待复习题目数量"
          ></div>
        </section>
      </aside>
    </div>
    <WrongQuestionWorkbenchModal
      :open="workbenchOpen"
      :question-id="current?.questionId ?? null"
      :question-stem="current?.question"
      :knowledge-point="current?.knowledgePoint"
      :wrong-count="current?.wrongCount"
      @close="workbenchOpen = false"
    />
  </div>
</template>

<style scoped>
.rating-choice {
  flex-wrap: wrap;
  min-height: 44px;
  padding: 8px;
}
.rating-interval-preview {
  display: block;
  margin-top: 2px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}
.review-result {
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.review-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 16px;
  align-items: start;
  min-width: 0;
}
.review-layout.has-aside {
  grid-template-columns: minmax(0, 1.45fr) minmax(320px, 420px);
}
.review-main-col {
  min-width: 0;
}
.review-workspace .review-question {
  max-width: none;
}
.review-aside {
  display: grid;
  gap: 16px;
  min-width: 0;
  position: sticky;
  top: calc(var(--topbar-height) + 16px);
}
.review-side-card,
.review-forecast-card {
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
}
.review-side-card {
  display: grid;
  gap: 14px;
}
.review-side-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.review-side-head h3 {
  margin: 0;
  font-size: var(--fs-title-sm);
  color: var(--text);
}
.review-side-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}
.review-side-progress {
  display: grid;
  gap: 6px;
}
.review-side-progress-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.review-side-progress-meta strong {
  color: var(--text);
  font-size: var(--fs-small);
}
.review-side-progress-track {
  height: 6px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
}
.review-side-progress-fill {
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width var(--motion);
}
.review-side-stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.review-side-stat {
  display: grid;
  gap: 4px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  font-variant-numeric: tabular-nums;
}
.review-side-stat span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.review-side-stat strong {
  color: var(--text);
  font-size: var(--fs-title);
  font-weight: 700;
  line-height: 1.2;
}
.review-side-tips {
  display: grid;
  gap: 6px;
  padding-top: 12px;
  border-top: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.55;
}
.review-side-tips p {
  margin: 0;
}
.review-side-kbd {
  display: inline-grid;
  place-items: center;
  min-width: 18px;
  padding: 1px 4px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-tint);
  color: var(--text);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  line-height: 1.25;
}
.review-forecast-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-bottom: 12px;
}
.review-forecast-head h3,
.review-forecast-head p {
  margin: 0;
}
.review-forecast-head h3 {
  font-size: var(--fs-title-sm);
  color: var(--text);
}
.review-forecast-meta {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.review-forecast-canvas {
  width: 100%;
  min-width: 0;
  height: 196px;
}
@media (max-width: 1180px) {
  .review-layout.has-aside {
    grid-template-columns: minmax(0, 1fr);
  }
  .review-aside {
    position: static;
  }
}
@media (max-width: 620px) {
  .review-workspace,
  .review-side-card,
  .review-forecast-card {
    padding: var(--card-padding);
  }
}
</style>
