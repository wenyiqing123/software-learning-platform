<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ArrowRight, ChevronLeft, ChevronRight, Clock3, Layers, List, RotateCcw, Target, TriangleAlert } from '@lucide/vue'
import { useRouter } from 'vue-router'
import { apiError, learningApi, type AdaptivePracticeItem } from '../api/client'
import { courseDomainApi } from '../api/domainServices'
import SectionHeading from '../components/SectionHeading.vue'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import CycleExpandCards from '../components/CycleExpandCards.vue'
import { useDeckViewMode } from '../composables/useDeckViewMode'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'

interface CourseOption { id: number; name: string }

const router = useRouter()
const { viewMode } = useDeckViewMode('slp-view-mode-adaptive', 'deck')
const items = ref<AdaptivePracticeItem[]>([])
const courses = ref<CourseOption[]>([])
const limit = ref(10)
const courseId = ref<number | undefined>()
const loading = ref(true)
const courseLoading = ref(true)
const error = ref('')
const courseError = ref('')
const requestVersion = ref(0)
const batchVersion = ref(0)
const hasLoadedCandidates = ref(false)
const swapVariant = ref<'default' | 'rise'>('default')
const swapDirection = ref<1 | -1>(1)
const page = ref(1)
const pageSize = ref(5)
const MIN_PAGE_SIZE = 5

watch(
  viewMode,
  (next, prev) => {
    if (next === prev) return
    swapVariant.value = 'default'
    swapDirection.value = next === 'list' ? 1 : -1
  },
  { flush: 'sync' },
)

const hasItems = computed(() => items.value.length > 0)
const selectedCourseName = computed(() => courses.value.find(course => course.id === courseId.value)?.name)
const totalPages = computed(() => Math.max(1, Math.ceil(items.value.length / pageSize.value)))
const pagedItems = computed(() => {
  const safePage = Math.min(Math.max(1, page.value), totalPages.value)
  const start = (safePage - 1) * pageSize.value
  return items.value.slice(start, start + pageSize.value)
})
const pageOffset = computed(() => {
  const safePage = Math.min(Math.max(1, page.value), totalPages.value)
  return (safePage - 1) * pageSize.value
})
const listSwapKey = computed(() => (
  viewMode.value === 'deck'
    ? `deck-${batchVersion.value}`
    : `list-${batchVersion.value}-${page.value}-${pageSize.value}`
))

watch(pageSize, () => {
  page.value = 1
  swapVariant.value = 'rise'
  swapDirection.value = 1
}, { flush: 'sync' })

watch(totalPages, (maxPage) => {
  if (page.value > maxPage) page.value = maxPage
})

function goToPage(nextRaw: number) {
  const next = Math.min(totalPages.value, Math.max(1, nextRaw))
  if (next === page.value) return
  swapVariant.value = 'default'
  swapDirection.value = next > page.value ? 1 : -1
  page.value = next
}

async function loadCourses() {
  courseLoading.value = true
  courseError.value = ''
  try {
    courses.value = await courseDomainApi.listCourses<CourseOption[]>()
  } catch (cause) {
    courseError.value = apiError(cause, '课程列表暂时无法加载，仍可查看全部专项练习。')
  } finally {
    courseLoading.value = false
  }
}

async function loadCandidates() {
  const version = ++requestVersion.value
  loading.value = true
  error.value = ''
  const params: { limit: number; courseId?: number } = { limit: limit.value }
  if (courseId.value !== undefined) params.courseId = courseId.value
  try {
    const result = await learningApi.adaptivePractice(params)
    if (version === requestVersion.value) {
      items.value = Array.isArray(result) ? result : []
      page.value = 1
      if (hasLoadedCandidates.value) {
        swapVariant.value = 'rise'
        swapDirection.value = 1
        batchVersion.value++
      }
      hasLoadedCandidates.value = true
    }
  } catch (cause) {
    if (version === requestVersion.value) error.value = apiError(cause, '专项练习暂时无法生成，请稍后重试。')
  } finally {
    if (version === requestVersion.value) loading.value = false
  }
}

function start(item: AdaptivePracticeItem) {
  void router.push({ path: '/practice', query: { questionId: String(item.questionId) } })
}

function mastery(item: AdaptivePracticeItem) {
  return Math.max(0, Math.min(100, Math.round(item.mastery ?? 0)))
}

function difficulty(value?: number) {
  return value === undefined ? '未标注' : `难度 ${value}/5`
}

function reasonLabel(item: AdaptivePracticeItem) {
  if (item.selectionTag) return item.selectionTag
  if (item.due) return '到期复习'
  if (item.wrongCount > 0) return '错题巩固'
  if (mastery(item) < 60) return '薄弱知识点'
  return '先修关系补强'
}

function predictedRateText(item: AdaptivePracticeItem) {
  if (typeof item.predictedCorrectRate !== 'number' || !Number.isFinite(item.predictedCorrectRate)) return ''
  return `预计答对率 ${Math.round(item.predictedCorrectRate * 100)}%`
}

onMounted(() => {
  void Promise.all([loadCourses(), loadCandidates()])
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal title="自适应专项练习" description="优先抽取到期错题、薄弱点与先修关联题目">
      <div class="adaptive-heading-actions">
        <button
          v-if="items.length"
          type="button"
          class="button button-dark"
          data-testid="start-adaptive-batch"
          @click="router.push({ path: '/practice', query: { questionIds: items.map(item => item.questionId).join(',') } })"
        >
          <ArrowRight :size="15" />开始连续练习（{{ items.length }} 题）
        </button>
        <button class="button button-outline" aria-label="刷新专项练习" :disabled="loading" @click="loadCandidates"><RotateCcw :size="15" />刷新</button>
      </div>
    </SectionHeading>

    <section class="adaptive-controls workspace-toolbar" aria-label="专项练习筛选">
      <label><Target :size="15" />练习数量<select v-model.number="limit" data-testid="adaptive-limit"><option :value="5">5 题</option><option :value="10">10 题</option><option :value="15">15 题</option><option :value="20">20 题</option><option :value="30">30 题</option></select></label>
      <label><TriangleAlert :size="15" />课程<select v-model.number="courseId" data-testid="adaptive-course" :disabled="courseLoading"><option :value="undefined">全部课程</option><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }}</option></select></label>
      <button class="button button-dark" :disabled="loading" @click="loadCandidates"><Target :size="15" />生成专项题单</button>
      <span class="adaptive-filter-note">{{ selectedCourseName || '全部课程' }} · 最多 {{ limit }} 题</span>
      <div v-squash-track="{ variant: 'surface' }" class="deck-view-switch" role="group" aria-label="专项题单展示视图">
        <button
          type="button"
          class="deck-view-btn"
          :class="{ active: viewMode === 'deck' }"
          :aria-pressed="viewMode === 'deck'"
          data-testid="adaptive-mode-deck"
          @click="viewMode = 'deck'"
        >
          <Layers :size="13" />滚轮聚焦
        </button>
        <button
          type="button"
          class="deck-view-btn"
          :class="{ active: viewMode === 'list' }"
          :aria-pressed="viewMode === 'list'"
          data-testid="adaptive-mode-list"
          @click="viewMode = 'list'"
        >
          <List :size="13" />全部列表
        </button>
      </div>
    </section>
    <p v-if="courseError" class="field-note">{{ courseError }}</p>

    <AsyncContentBoundary
      :loading="loading"
      :has-data="hasItems"
      :error="error"
      :empty="!loading && !error && !hasItems"
      skeleton="list"
      :skeleton-rows="5"
      min-height="280px"
      loading-title="正在分析学习记录"
      loading-text="只读取当前账户可见的题库、错题和掌握度。"
      error-title="专项练习暂时不可用"
      empty-title="当前暂无可生成的专项题单"
      empty-text="完成更多课程练习或切换筛选条件后再试。"
      @retry="loadCandidates"
    >
      <ContentSwapStage
        :swap-key="listSwapKey"
        :direction="swapDirection"
        :variant="swapVariant"
      >
        <CycleExpandCards
          v-if="hasItems && viewMode === 'deck'"
          :items="items"
          :item-key="(item) => item.questionId"
          :reset-key="`${courseId ?? ''}-${limit}-${batchVersion}`"
          :expanded-height="252"
          :enable-wheel="true"
          aria-label="自适应专项题单滚轮聚焦卡片组"
        >
          <template #header="{ item, index }">
            <div class="adaptive-deck-head">
              <span class="adaptive-deck-index">{{ String(index + 1).padStart(2, '0') }}</span>
              <span class="adaptive-deck-kp">{{ item.knowledgePointName || '课程知识点' }}</span>
              <strong class="adaptive-deck-summary">{{ item.stem }}</strong>
              <div class="adaptive-deck-head-meta">
                <span v-if="item.due" class="due-label"><Clock3 :size="12" />已到期</span>
                <span class="adaptive-score">排序分 {{ item.score }}</span>
              </div>
            </div>
          </template>
          <template #body="{ item }">
            <div class="adaptive-deck-body">
              <h2 class="adaptive-deck-stem">{{ item.stem }}</h2>
              <div class="adaptive-meta">
                <span>{{ reasonLabel(item) }}</span>
                <span>掌握度 {{ mastery(item) }}%</span>
                <span>答错 {{ item.wrongCount }} 次</span>
                <span>{{ difficulty(item.difficulty) }}</span>
                <span v-if="predictedRateText(item)">{{ predictedRateText(item) }}</span>
                <span v-if="item.due" class="due-label"><Clock3 :size="12" />已到期</span>
              </div>
              <p class="adaptive-deck-reason">{{ item.reason }}</p>
              <div class="adaptive-deck-actions">
                <button
                  type="button"
                  class="button button-dark button-small"
                  :data-testid="'adaptive-start-' + item.questionId"
                  @click.stop="start(item)"
                >
                  开始练习<ArrowRight :size="14" />
                </button>
              </div>
            </div>
          </template>
        </CycleExpandCards>

        <section v-else-if="hasItems" class="adaptive-list" data-testid="adaptive-list">
          <article v-for="(item, index) in pagedItems" :key="item.questionId" class="adaptive-item" data-testid="adaptive-list-item">
            <div class="adaptive-index">{{ String(pageOffset + index + 1).padStart(2, '0') }}</div>
            <div class="adaptive-copy">
              <div class="adaptive-top"><span class="eyebrow">{{ item.knowledgePointName || '课程知识点' }}</span><span class="adaptive-score">排序分 {{ item.score }}</span></div>
              <h2>{{ item.stem }}</h2>
              <div class="adaptive-meta"><span>{{ reasonLabel(item) }}</span><span>掌握度 {{ mastery(item) }}%</span><span>答错 {{ item.wrongCount }} 次</span><span>{{ difficulty(item.difficulty) }}</span><span v-if="predictedRateText(item)">{{ predictedRateText(item) }}</span><span v-if="item.due" class="due-label"><Clock3 :size="12" />已到期</span></div>
            <p>{{ item.reason }}</p>
            </div>
            <button class="button button-dark button-small" :data-testid="'adaptive-start-' + item.questionId" @click="start(item)">开始练习<ArrowRight :size="14" /></button>
          </article>
        </section>
      </ContentSwapStage>

      <nav
        v-if="hasItems && viewMode === 'list' && items.length > MIN_PAGE_SIZE"
        class="adaptive-pagination"
        data-testid="adaptive-pagination"
        aria-label="自适应专项题单分页"
      >
        <div v-if="totalPages > 1" class="adaptive-page-btns">
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="page <= 1"
            data-testid="adaptive-page-prev"
            @click="goToPage(page - 1)"
          >
            <ChevronLeft :size="14" />上一页
          </button>
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="page >= totalPages"
            data-testid="adaptive-page-next"
            @click="goToPage(page + 1)"
          >
            下一页<ChevronRight :size="14" />
          </button>
        </div>
        <div class="adaptive-page-meta">
          <span data-testid="adaptive-page-status">第 {{ page }} / {{ totalPages }} 页 · 共 {{ items.length }} 题</span>
          <select v-model.number="pageSize" aria-label="每页显示题数" data-testid="adaptive-page-size">
            <option :value="5">5 题/页</option>
            <option :value="10">10 题/页</option>
            <option :value="20">20 题/页</option>
          </select>
        </div>
      </nav>
    </AsyncContentBoundary>
  </div>
</template>

<style scoped>
.adaptive-heading-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-variant-numeric: tabular-nums;
}
.adaptive-copy p {
  overflow-wrap: anywhere;
}
.adaptive-controls select {
  max-width: 100%;
  min-width: 0;
}
.adaptive-deck-head {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-width: 0;
}
.adaptive-deck-index {
  flex: none;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.adaptive-deck-kp {
  flex: none;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}
.adaptive-deck-summary {
  flex: 1 1 auto;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.adaptive-deck-head-meta {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex: none;
}
.adaptive-deck-body {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 10px;
  height: 100%;
  min-width: 0;
  padding-top: 10px;
}
.adaptive-deck-stem {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-reading);
  font-weight: 600;
  line-height: 1.5;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.adaptive-deck-reason {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.55;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.adaptive-deck-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
}
.adaptive-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--border-soft);
  font-variant-numeric: tabular-nums;
}
.adaptive-page-btns,
.adaptive-page-meta {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.adaptive-page-meta {
  margin-left: auto;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.adaptive-page-meta select {
  min-height: 32px;
  padding: 0 28px 0 10px;
  font-size: var(--fs-small);
}
@media (max-width: 620px) {
  .adaptive-controls,
  .adaptive-item {
    padding: var(--card-padding);
  }
  .adaptive-deck-head-meta {
    display: none;
  }
  .adaptive-page-meta {
    margin-left: 0;
  }
}
</style>
