<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowRight, BookOpenCheck, Check, ChevronLeft, ChevronRight, CircleAlert, Download, Layers, List, MessageSquarePlus, Printer, RotateCcw, Search, Sparkles } from '@lucide/vue'
import { learningApi } from '../api/client'
import { buildWrongBookMarkdown, triggerMarkdownDownload } from '../domain/studyExport'
import SectionHeading from '../components/SectionHeading.vue'
import LearningContextActions from '../components/LearningContextActions.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import RevealSection from '../components/RevealSection.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import CycleExpandCards from '../components/CycleExpandCards.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import WrongQuestionWorkbenchModal from '../components/WrongQuestionWorkbenchModal.vue'
import FadedWorkedExampleModal from '../components/FadedWorkedExampleModal.vue'
import type { RemediationStatus } from '../api/types'
import { useInViewOnce } from '../composables/useInViewOnce'
import { useDeckViewMode } from '../composables/useDeckViewMode'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

interface WrongQuestion {
  id: number
  questionId: number
  question: string
  knowledgePoint?: string
  wrongCount: number
  status?: string
  knowledgePointId?: number | null
  hasAnalysis?: boolean
  remediationStatus?: RemediationStatus
  verifiedCount?: number
  targetVerifyCount?: number
}
interface WrongKpStat { name: string; count: number; wrongSum: number; pct: number }

const route = useRoute()
const router = useRouter()
const { viewMode } = useDeckViewMode('slp-view-mode-wrong-book', 'list')
const rows = ref<WrongQuestion[]>([])
const workbenchTarget = ref<WrongQuestion | null>(null)

function openWorkbench(item: WrongQuestion) {
  workbenchTarget.value = item
}

function remediationBadgeText(item: WrongQuestion) {
  const s = item.remediationStatus
  if (s === 'VERIFIED') return '验证已掌握'
  if (s === 'MANUAL_MASTERED' || item.status === 'MASTERED') return '已掌握'
  if (s === 'VERIFYING') return `巩固验证中 ${item.verifiedCount ?? 0}/${item.targetVerifyCount ?? 2}`
  if (s === 'ANALYZED' || item.hasAnalysis) return '已剖析'
  return '待攻克'
}

function remediationBadgeClass(item: WrongQuestion) {
  const s = item.remediationStatus
  if (s === 'VERIFIED' || s === 'MANUAL_MASTERED' || item.status === 'MASTERED') return 'remediation-chip--success'
  if (s === 'VERIFYING' || s === 'ANALYZED' || item.hasAnalysis) return 'remediation-chip--accent'
  return 'remediation-chip--warn'
}

function handleWorkbenchUpdated(payload: {
  questionId: number
  hasAnalysis: boolean
  remediationStatus: RemediationStatus
  verifiedCount: number
  targetVerifyCount: number
  mastered: boolean
}) {
  rows.value = rows.value.map((row) =>
    row.questionId === payload.questionId
      ? {
          ...row,
          hasAnalysis: payload.hasAnalysis,
          remediationStatus: payload.remediationStatus,
          verifiedCount: payload.verifiedCount,
          targetVerifyCount: payload.targetVerifyCount,
          status: payload.mastered ? 'MASTERED' : row.status
        }
      : row
  )
}
const filterStatus = ref<'UNMASTERED' | 'MASTERED' | 'ALL'>('UNMASTERED')
const queryKnowledgePoint = typeof route?.query?.knowledgePoint === 'string' ? route.query.knowledgePoint.trim() : ''
const selectedKnowledgePoint = ref(queryKnowledgePoint)
watch(
  () => route?.query?.knowledgePoint,
  (next) => {
    const kp = typeof next === 'string' ? next.trim() : ''
    if (kp) selectedKnowledgePoint.value = kp
  }
)
const includesMasteredLoaded = ref(false)
const loading = ref(true)
const loaded = ref(false)
const loadError = ref('')
const actionError = ref('')
const search = ref('')
const wrongPage = ref(1)
const wrongPageSize = ref<8 | 16 | 32>(8)
const busyId = ref<number | null>(null)
const retryId = ref<number | null>(null)
const wrongDistRef = ref<HTMLElement | null>(null)
const { inView: wrongDistInView } = useInViewOnce(wrongDistRef, { threshold: 0.2 })
let requestId = 0
let active = true
const pending = computed(() => rows.value.filter(item => item.status !== 'MASTERED'))
const masteredRows = computed(() => rows.value.filter(item => item.status === 'MASTERED'))
const statusRows = computed(() => (
  filterStatus.value === 'ALL'
    ? rows.value
    : filterStatus.value === 'MASTERED'
      ? masteredRows.value
      : pending.value
))

function kpLabelOf(item: WrongQuestion): string {
  return (item.knowledgePoint || '').trim() || '未关联知识点'
}

const wrongKpStats = computed<WrongKpStat[]>(() => {
  const source = statusRows.value
  const total = source.length
  if (!total) return []
  const grouped = new Map<string, { count: number; wrongSum: number }>()
  for (const item of source) {
    const key = kpLabelOf(item)
    const entry = grouped.get(key) || { count: 0, wrongSum: 0 }
    entry.count += 1
    entry.wrongSum += Math.max(1, Number(item.wrongCount || 1))
    grouped.set(key, entry)
  }
  return Array.from(grouped.entries())
    .sort((a, b) => b[1].count - a[1].count || b[1].wrongSum - a[1].wrongSum || a[0].localeCompare(b[0], 'zh-CN'))
    .map(([name, info]) => ({
      name,
      count: info.count,
      wrongSum: info.wrongSum,
      pct: Math.round((info.count / total) * 100),
    }))
})

const items = computed(() => {
  const query = search.value.trim().toLocaleLowerCase()
  const activeKp = selectedKnowledgePoint.value
  return statusRows.value.filter((item) => {
    const kpMatch = !activeKp || kpLabelOf(item) === activeKp
    if (!kpMatch) return false
    if (!query) return true
    return (item.question || '').toLocaleLowerCase().includes(query) || (item.knowledgePoint || '').toLocaleLowerCase().includes(query)
  })
})

const totalWrongPages = computed(() => Math.max(1, Math.ceil(items.value.length / wrongPageSize.value)))
const pagedWrongItems = computed(() => {
  const safePage = Math.min(Math.max(1, wrongPage.value), totalWrongPages.value)
  const start = (safePage - 1) * wrongPageSize.value
  return items.value.slice(start, start + wrongPageSize.value)
})
const displayedListItems = computed(() => (isPrinting.value ? items.value : pagedWrongItems.value))

const VIEW_MODE_ORDER: ReadonlyArray<'deck' | 'list'> = ['deck', 'list']
const FILTER_STATUS_ORDER: ReadonlyArray<'UNMASTERED' | 'MASTERED' | 'ALL'> = ['UNMASTERED', 'MASTERED', 'ALL']
const wrongListSwapDir = ref<1 | -1>(1)
const wrongListSwapKey = computed(() =>
  `${viewMode.value}::${filterStatus.value}::${selectedKnowledgePoint.value}::${wrongPage.value}::${wrongPageSize.value}`,
)
const wrongSearchFilterKey = computed(() => search.value.trim().toLocaleLowerCase())

watch(
  [viewMode, filterStatus, selectedKnowledgePoint, wrongPage, wrongPageSize],
  ([nextMode, nextStatus, nextKp, nextPage], [prevMode, prevStatus, prevKp, prevPage]) => {
    if (nextMode !== prevMode) {
      wrongListSwapDir.value = VIEW_MODE_ORDER.indexOf(nextMode) >= VIEW_MODE_ORDER.indexOf(prevMode) ? 1 : -1
      return
    }
    if (nextStatus !== prevStatus) {
      wrongListSwapDir.value = FILTER_STATUS_ORDER.indexOf(nextStatus) >= FILTER_STATUS_ORDER.indexOf(prevStatus) ? 1 : -1
      return
    }
    if (nextKp !== prevKp) {
      wrongListSwapDir.value = 1
      return
    }
    if (nextPage !== prevPage) {
      wrongListSwapDir.value = nextPage > prevPage ? 1 : -1
      return
    }
    wrongListSwapDir.value = 1
  },
  { flush: 'sync' },
)

watch([filterStatus, selectedKnowledgePoint, search, wrongPageSize], () => {
  wrongPage.value = 1
})
watch(totalWrongPages, (maxPage) => {
  if (wrongPage.value > maxPage) wrongPage.value = maxPage
})
async function load(forceIncludeMastered = filterStatus.value !== 'UNMASTERED') {
  const request = ++requestId
  loading.value = true
  loadError.value = ''
  try {
    const withMastered = Boolean(forceIncludeMastered || includesMasteredLoaded.value)
    const result: WrongQuestion[] = withMastered ? await learningApi.wrongBook(true) : await learningApi.wrongBook()
    if (request !== requestId || !active) return
    if (!Array.isArray(result)) throw new Error('Invalid wrong-book response')
    rows.value = result
    includesMasteredLoaded.value = withMastered
    loaded.value = true
  } catch {
    if (request !== requestId || !active) return
    rows.value = []
    loaded.value = false
    loadError.value = '错题服务暂不可用，无法确认当前待复习数量，请检查连接后重试。'
  } finally {
    if (request === requestId && active) loading.value = false
  }
}
function setFilter(next: 'UNMASTERED' | 'MASTERED' | 'ALL') {
  filterStatus.value = next
  selectedKnowledgePoint.value = ''
  if (next !== 'UNMASTERED' && !includesMasteredLoaded.value) {
    void load(true)
  }
}
function toggleKnowledgePointFilter(name: string) {
  selectedKnowledgePoint.value = selectedKnowledgePoint.value === name ? '' : name
}
function clearWrongFilters() {
  search.value = ''
  selectedKnowledgePoint.value = ''
}
function buildWrongStemTutorPrompt(item: WrongQuestion): string {
  const stem = (item.question || '').trim()
  const kp = (item.knowledgePoint || '').trim()
  const scope = kp ? `围绕知识点「${kp}」` : '针对这道错题'
  return `我在复习以下错题时答错了（累计 ${Math.max(1, Number(item.wrongCount || 1))} 次），请${scope}帮我梳理关键概念边界与解题思路，先引导我排查易混点：\n题干：「${stem}」`
}
function askTutorWithStem(item: WrongQuestion) {
  const kp = (item.knowledgePoint || '').trim()
  void router.push({
    path: '/tutor',
    query: {
      ...(kp ? { entity: kp } : {}),
      prompt: buildWrongStemTutorPrompt(item),
    },
  })
}
function review(item?: WrongQuestion) {
  if (!item || !Number.isSafeInteger(item.questionId) || item.questionId <= 0) {
    actionError.value = '原题暂不可用，请刷新错题列表或联系课程管理员。'
    return
  }
  void router.push({ path: '/practice', query: { questionId: String(item.questionId), wrongItemId: String(item.id) } })
}
function startBatchReview() {
  if (!pending.value.length) return
  const ids = pending.value.slice(0, 20).map(item => item.questionId).filter(id => Number.isSafeInteger(id) && id > 0)
  if (!ids.length) return
  void router.push({ path: '/practice', query: { questionIds: ids.join(',') } })
}
function startWrongTimedExam() {
  const pool = items.value.filter(item => item.status !== 'MASTERED')
  const source = pool.length ? pool : pending.value
  const ids = source.slice(0, 20).map(item => item.questionId).filter(id => Number.isSafeInteger(id) && id > 0)
  if (!ids.length) return
  void router.push({
    path: '/practice',
    query: { mode: 'exam', source: 'wrong-book', questionIds: ids.join(',') },
  })
}
async function markMastered(id: number) {
  if (busyId.value !== null) return
  busyId.value = id
  actionError.value = ''
  retryId.value = null
  try {
    await learningApi.markWrongMastered(id)
    if (active) {
      rows.value = includesMasteredLoaded.value
        ? rows.value.map(item => (item.id === id ? { ...item, status: 'MASTERED' } : item))
        : rows.value.filter(item => item.id !== id)
    }
    window.dispatchEvent(new Event('learning:changed'))
  } catch {
    if (active) {
      actionError.value = '暂时无法更新错题状态，请检查服务连接。题目仍保留在待复习列表中。'
      retryId.value = id
    }
  } finally {
    if (active) busyId.value = null
  }
}
async function reopenWrong(id: number) {
  if (busyId.value !== null) return
  busyId.value = id
  actionError.value = ''
  retryId.value = null
  try {
    await learningApi.setSpacedReviewState(id, 'ACTIVE')
    if (active) {
      rows.value = rows.value.map(item => (item.id === id ? { ...item, status: 'UNMASTERED' } : item))
    }
    window.dispatchEvent(new Event('learning:changed'))
  } catch {
    if (active) {
      actionError.value = '暂时无法重新加入待复习队列，请稍后重试。'
    }
  } finally {
    if (active) busyId.value = null
  }
}
const isPrinting = ref(false)
const fadedOpen = ref(false)
const fadedTopic = ref('')
function openFadedForPending() {
  const first = pending.value[0]
  fadedTopic.value = first?.knowledgePoint || first?.question?.slice(0, 20) || '软件测试'
  fadedOpen.value = true
}
function onBeforePrint() { isPrinting.value = true }
function onAfterPrint() { isPrinting.value = false }
onMounted(() => {
  void load(false)
  if (typeof window !== 'undefined') {
    window.addEventListener('beforeprint', onBeforePrint)
    window.addEventListener('afterprint', onAfterPrint)
  }
})
onBeforeUnmount(() => {
  active = false
  requestId++
  if (typeof window !== 'undefined') {
    window.removeEventListener('beforeprint', onBeforePrint)
    window.removeEventListener('afterprint', onAfterPrint)
  }
})

function exportMarkdown() {
  if (!items.value.length) return
  const label = filterStatus.value === 'MASTERED' ? '已掌握错题' : filterStatus.value === 'ALL' ? '全部错题记录' : '待复习题目'
  const markdown = buildWrongBookMarkdown(items.value, label)
  const stamp = new Date().toISOString().slice(0, 10)
  triggerMarkdownDownload(`wrong-book-${stamp}.md`, markdown)
}

async function printHandout() {
  if (typeof window === 'undefined' || typeof window.print !== 'function') return
  isPrinting.value = true
  if (typeof navigator !== 'undefined' && /jsdom/i.test(navigator.userAgent || '')) {
    window.print()
    isPrinting.value = false
    return
  }
  await nextTick()
  window.print()
  isPrinting.value = false
}
</script>

<template>
  <div class="page-stack">
    <FadedWorkedExampleModal :open="fadedOpen" :topic="fadedTopic" @close="fadedOpen = false" />
    <SectionHeading v-reveal title="错题复习" description="按知识点归集待巩固错题">
      <div class="wrong-heading-actions no-print">
        <button type="button" class="button button-outline" :disabled="loading || !loaded || !items.length" data-testid="wrong-export-md" @click="exportMarkdown"><Download :size="15" />导出讲义</button>
        <button type="button" class="button button-outline" :disabled="loading || !loaded || !items.length" data-testid="wrong-print" @click="printHandout"><Printer :size="15" />打印清单</button>
        <button type="button" class="button button-outline" :disabled="loading || !loaded || !pending.length" data-testid="open-faded-example-btn" @click="openFadedForPending">渐隐样例减负练</button>
        <button type="button" class="button button-outline" :disabled="loading || !loaded || !pending.length" data-testid="wrong-timed-exam" @click="startWrongTimedExam">限时错题专测</button>
        <button class="button button-outline" :disabled="loading || !loaded || pending.length < 2" data-testid="wrong-batch-review" @click="startBatchReview">连续复习（{{ pending.length }} 题）</button>
        <button class="button button-dark" :disabled="loading || !loaded || !pending.length" @click="review(pending[0])"><RotateCcw :size="16" />开始复习</button>
      </div>
    </SectionHeading>
    <div v-if="loadError" class="inline-notice" role="alert"><CircleAlert :size="16" /><span>{{ loadError }}</span><button class="text-button" :disabled="loading" @click="load()">重试加载</button></div>
    <div v-if="actionError" class="inline-notice" role="alert"><CircleAlert :size="16" /><span>{{ actionError }}</span><button v-if="retryId !== null" class="text-button" :disabled="busyId !== null" @click="markMastered(retryId)">重试更新</button></div>
    <RevealSection tag="section" class="wrong-summary" :delay="40"><div><p class="eyebrow">待处理错题</p><strong><AnimatedNumber :value="loaded ? pending.length : null" :ready="loaded" /></strong><span>{{ loaded ? '道题目待复习（不受搜索筛选影响）' : loading ? '正在读取个人错题记录' : '数量暂不可用' }}</span></div><div class="wrong-summary-note"><span class="summary-icon"><Sparkles :size="17" /></span><span>重做或确认理解后可标记已掌握，也可随时重新开启复习。</span></div></RevealSection>
    <section v-if="loaded && wrongKpStats.length" class="wrong-kp-distribution" data-testid="wrong-kp-distribution" aria-label="知识点错题分布统计">
      <div ref="wrongDistRef" class="wrong-kp-dist-inner" :class="{ 'is-chart-in-view': wrongDistInView }">
        <div class="wrong-kp-dist-head">
          <div>
            <p class="eyebrow">知识点错题分布（确定性计数统计）</p>
            <span class="wrong-kp-summary-note">当前共 <AnimatedNumber :value="statusRows.length" :ready="loaded" :in-view="wrongDistInView" /> 题分布于 <AnimatedNumber :value="wrongKpStats.length" :ready="loaded" :in-view="wrongDistInView" /> 个知识点，点击标签可筛选对应错题。</span>
          </div>
          <button v-if="selectedKnowledgePoint" type="button" class="text-button wrong-kp-clear-btn" data-testid="wrong-kp-clear" @click="selectedKnowledgePoint = ''">显示全部</button>
        </div>
        <div class="wrong-kp-pills" role="group" aria-label="按知识点筛选错题">
          <button
            v-for="(kp, kpIdx) in wrongKpStats"
            :key="kp.name"
            type="button"
            class="wrong-kp-pill"
            :class="{ active: selectedKnowledgePoint === kp.name }"
            :aria-pressed="selectedKnowledgePoint === kp.name"
            :data-testid="`wrong-kp-pill-${kp.name}`"
            @click="toggleKnowledgePointFilter(kp.name)"
          >
            <span class="wrong-kp-pill-top">
              <span class="wrong-kp-name">{{ kp.name }}</span>
              <span class="wrong-kp-count"><AnimatedNumber :value="kp.count" :ready="loaded" :in-view="wrongDistInView" suffix=" 题" /> · <AnimatedNumber :value="kp.pct" :ready="loaded" :in-view="wrongDistInView" suffix="%" />（错 <AnimatedNumber :value="kp.wrongSum" :ready="loaded" :in-view="wrongDistInView" /> 次）</span>
            </span>
            <span class="wrong-kp-track" aria-hidden="true">
              <span class="wrong-kp-fill" :style="{ width: `${Math.max(kp.pct, 6)}%`, '--bar-delay': `${Math.min(kpIdx * 45, 270)}ms` }" />
            </span>
          </button>
        </div>
      </div>
    </section>
    <section class="content-section wrong-list-section"><div class="section-title-row"><h2>{{ filterStatus === 'MASTERED' ? '已掌握错题' : filterStatus === 'ALL' ? '全部错题记录' : '待复习题目' }}</h2><div class="wrong-tools"><div v-squash-track="{ variant: 'surface' }" class="deck-view-switch no-print" role="group" aria-label="错题展示视图"><button type="button" class="deck-view-btn" :class="{ active: viewMode === 'deck' }" :aria-pressed="viewMode === 'deck'" data-testid="wrong-mode-deck" @click="viewMode = 'deck'"><Layers :size="13" />滚轮聚焦</button><button type="button" class="deck-view-btn" :class="{ active: viewMode === 'list' }" :aria-pressed="viewMode === 'list'" data-testid="wrong-mode-list" @click="viewMode = 'list'"><List :size="13" />全部列表</button></div><div v-squash-track="{ itemSelector: '.wrong-filter-pill', variant: 'surface' }" v-floating-dock="{ itemSelector: '.wrong-filter-pill', variant: 'pill', singleRowScroll: false, expandContainer: false, maxScale: 1.12, maxLiftPx: 3.5, maxMarginBonusPx: 3, maxTotalExpandPx: 14 }" class="wrong-filter-pills" role="tablist" aria-label="错题状态筛选"><button type="button" role="tab" class="wrong-filter-pill" :class="{ active: filterStatus === 'UNMASTERED' }" :aria-selected="filterStatus === 'UNMASTERED'" @click="setFilter('UNMASTERED')"><span class="dock-label">待复习</span></button><button type="button" role="tab" class="wrong-filter-pill" :class="{ active: filterStatus === 'MASTERED' }" :aria-selected="filterStatus === 'MASTERED'" @click="setFilter('MASTERED')"><span class="dock-label">已掌握</span></button><button type="button" role="tab" class="wrong-filter-pill" :class="{ active: filterStatus === 'ALL' }" :aria-selected="filterStatus === 'ALL'" @click="setFilter('ALL')"><span class="dock-label">全部</span></button></div><label class="search-field"><Search :size="16" /><input v-model="search" placeholder="搜索题目或知识点" /></label></div></div>
      <SkeletonCrossfade
        :loading="loading && !loaded"
        :has-content="loaded || Boolean(loadError)"
        :delay-ms="150"
        :min-display-ms="220"
        min-height="200px"
        label="正在加载错题"
      >
        <template #skeleton="{ exiting }">
          <ContentSkeleton variant="list" :rows="3" :delay-ms="0" :exiting="exiting" label="正在加载错题" />
        </template>
        <ContentSwapStage
          :swap-key="wrongListSwapKey"
          :filter-key="wrongSearchFilterKey"
          :direction="wrongListSwapDir"
          :disabled="isPrinting"
        >
        <div v-if="loadError" class="empty-state"><CircleAlert :size="24" /><strong>暂时无法读取错题</strong><span>连接恢复后再查看真实待复习记录。</span><button class="text-button" @click="load()">重试加载 <RotateCcw :size="14" /></button></div>
        <template v-else-if="items.length">
          <CycleExpandCards
            v-if="viewMode === 'deck' && !isPrinting"
            :items="items"
            :item-key="(item) => item.id"
            :reset-key="`${filterStatus}::${selectedKnowledgePoint}::${search.trim()}`"
            :expanded-height="264"
            :enable-wheel="true"
            aria-label="错题滚轮聚焦卡片组"
          >
            <template #header="{ item, index }">
              <div class="wrong-deck-head">
                <span class="wrong-deck-index">{{ String(index + 1).padStart(2, '0') }}</span>
                <span v-if="item.knowledgePoint" class="topic-chip">{{ item.knowledgePoint }}</span>
                <strong class="wrong-deck-title">{{ item.question }}</strong>
                <div class="wrong-deck-head-meta">
                  <span class="remediation-chip" :class="remediationBadgeClass(item)">{{ remediationBadgeText(item) }}</span>
                  <span class="wrong-meta"><RotateCcw :size="12" />答错 {{ item.wrongCount }} 次</span>
                </div>
              </div>
            </template>
            <template #body="{ item }">
              <div class="wrong-deck-body">
                <p class="wrong-deck-question">{{ item.question }}</p>
                <div class="wrong-deck-context" @click.stop>
                  <LearningContextActions compact :context="{ entity: item.knowledgePoint }" />
                </div>
                <div class="wrong-deck-actions">
                  <button type="button" class="button button-dark button-small" :data-testid="`wrong-workbench-${item.questionId}`" @click.stop="openWorkbench(item)"><Sparkles :size="14" />闭环攻克</button>
                  <button type="button" class="wrong-ask-tutor-btn" :data-testid="`wrong-ask-tutor-${item.id}`" @click.stop="askTutorWithStem(item)"><MessageSquarePlus :size="14" />带题干问助教</button>
                  <button v-if="item.status !== 'MASTERED'" type="button" class="button button-outline button-small" :disabled="busyId !== null" @click.stop="review(item)">重新练习 <ArrowRight :size="14" /></button>
                  <button v-else type="button" class="button button-outline button-small" :disabled="busyId !== null" data-testid="wrong-reopen" @click.stop="reopenWrong(item.id)">重新加入待复习</button>
                  <button v-if="item.status !== 'MASTERED'" type="button" class="button button-dark button-small" :disabled="busyId !== null" :aria-label="'标记为已掌握：' + item.question" @click.stop="markMastered(item.id)"><Check :size="14" />{{ busyId === item.id ? '正在保存' : '标记已掌握' }}</button>
                </div>
              </div>
            </template>
          </CycleExpandCards>
          <div v-else class="wrong-list" :class="{ 'is-refreshing': loading && loaded }"><article v-for="item in displayedListItems" :key="item.id" class="wrong-row"><span class="wrong-mark"><CircleAlert :size="18" /></span><div class="wrong-content"><strong>{{ item.question }}</strong><div><span v-if="item.knowledgePoint" class="topic-chip">{{ item.knowledgePoint }}</span><span class="remediation-chip" :class="remediationBadgeClass(item)">{{ remediationBadgeText(item) }}</span><span class="wrong-meta"><RotateCcw :size="13" />答错 {{ item.wrongCount }} 次</span></div><LearningContextActions compact :context="{ entity: item.knowledgePoint }" /></div><div class="wrong-row-actions"><button type="button" class="button button-dark button-small" :data-testid="`wrong-workbench-${item.questionId}`" @click="openWorkbench(item)"><Sparkles :size="14" />闭环攻克</button><button type="button" class="wrong-ask-tutor-btn" :data-testid="`wrong-ask-tutor-${item.id}`" @click="askTutorWithStem(item)"><MessageSquarePlus :size="14" />带题干问助教</button><button v-if="item.status !== 'MASTERED'" class="button button-outline button-small" :disabled="busyId !== null" @click="review(item)">重新练习 <ArrowRight :size="14" /></button><button v-else class="button button-outline button-small" :disabled="busyId !== null" data-testid="wrong-reopen" @click="reopenWrong(item.id)">重新加入待复习</button></div><button v-if="item.status !== 'MASTERED'" class="icon-button mastered-button" :disabled="busyId !== null" :aria-label="'标记为已掌握：' + item.question" :title="busyId === item.id ? '正在保存' : '标记为已掌握'" @click="markMastered(item.id)"><Check :size="17" /></button></article></div>
        </template>
        <div v-else class="empty-state"><span class="empty-check"><BookOpenCheck :size="24" /></span><strong>{{ search || selectedKnowledgePoint ? '没有匹配的错题' : filterStatus === 'MASTERED' ? '暂无已掌握的历史错题' : '当前没有待复习错题' }}</strong><span>{{ search || selectedKnowledgePoint ? '调整搜索词或清除知识点筛选。' : filterStatus === 'MASTERED' ? '已确认掌握的错题会保留在此。' : '答错的题目会自动整理到这里。' }}</span><button v-if="search || selectedKnowledgePoint" type="button" class="text-button" @click="clearWrongFilters">重置筛选条件</button><button v-else class="text-button" @click="router.push('/practice')">去做练习 <ArrowRight :size="14" /></button></div>
        </ContentSwapStage>
        <nav v-if="!loadError && items.length && (viewMode !== 'deck' || isPrinting) && totalWrongPages > 1" class="wrong-pagination no-print" data-testid="wrong-pagination" aria-label="错题列表分页">
          <div class="wrong-page-btns">
            <button type="button" class="button button-outline button-small" :disabled="wrongPage <= 1" data-testid="wrong-page-prev" @click="wrongPage = Math.max(1, wrongPage - 1)"><ChevronLeft :size="14" />上一页</button>
            <button type="button" class="button button-outline button-small" :disabled="wrongPage >= totalWrongPages" data-testid="wrong-page-next" @click="wrongPage = Math.min(totalWrongPages, wrongPage + 1)">下一页<ChevronRight :size="14" /></button>
          </div>
          <div class="wrong-page-meta">
            <span>第 {{ wrongPage }} / {{ totalWrongPages }} 页 · 共 {{ items.length }} 道错题</span>
            <select v-model.number="wrongPageSize" aria-label="每页显示错题数" data-testid="wrong-page-size">
              <option :value="8">8 条/页</option>
              <option :value="16">16 条/页</option>
              <option :value="32">32 条/页</option>
            </select>
          </div>
        </nav>
      </SkeletonCrossfade>
    </section>
    <WrongQuestionWorkbenchModal
      :open="Boolean(workbenchTarget)"
      :question-id="workbenchTarget?.questionId ?? null"
      :question-stem="workbenchTarget?.question"
      :knowledge-point="workbenchTarget?.knowledgePoint"
      :wrong-count="workbenchTarget?.wrongCount"
      @close="workbenchTarget = null"
      @updated="handleWorkbenchUpdated"
    />
  </div>
</template>

<style scoped>
.inline-notice { flex-wrap: wrap; }
.wrong-heading-actions,
.wrong-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; min-width: 0; }
.wrong-heading-actions { font-variant-numeric: tabular-nums; }
.wrong-kp-distribution { display: grid; gap: 12px; min-width: 0; padding: 16px; background: var(--surface-soft); border: 1px solid var(--border-default); border-radius: var(--radius-md); }
.wrong-kp-dist-inner { display: grid; gap: 12px; min-width: 0; }
.wrong-kp-dist-head { display: flex; align-items: flex-start; justify-content: space-between; flex-wrap: wrap; gap: 8px 16px; }
.wrong-kp-dist-head > div { min-width: 0; }
.wrong-kp-dist-head .eyebrow { margin: 0 0 2px; }
.wrong-kp-summary-note { color: var(--text-muted); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.wrong-kp-clear-btn { font-size: var(--fs-caption); }
.wrong-kp-pills { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(210px, 100%), 1fr)); gap: 8px; }
.wrong-kp-pill { display: flex; flex-direction: column; gap: 8px; min-width: 0; padding: 10px 12px; color: var(--text); background: var(--surface); border: 1px solid var(--border-default); border-radius: var(--radius-sm); text-align: left; cursor: pointer; transition: border-color var(--motion), background-color var(--motion), box-shadow var(--motion); }
.wrong-kp-pill:hover { border-color: var(--border-focus); }
.wrong-kp-pill:focus-visible { border-color: var(--border-focus); box-shadow: var(--focus-ring); outline: none; }
.wrong-kp-pill.active { background: var(--accent-soft); border-color: var(--accent); box-shadow: var(--shadow-xs); }
.wrong-kp-pill-top { display: grid; gap: 4px; min-width: 0; }
.wrong-kp-name { font-size: var(--fs-small); font-weight: 600; line-height: 1.4; color: var(--text); overflow-wrap: anywhere; }
.wrong-kp-pill.active .wrong-kp-name { color: var(--accent-strong); }
.wrong-kp-count { color: var(--text-muted); font-size: var(--fs-caption); line-height: 1.4; font-variant-numeric: tabular-nums; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wrong-kp-track { display: block; width: 100%; height: 4px; margin-top: auto; background: var(--surface-tint); border-radius: var(--radius-pill); overflow: hidden; }
.wrong-kp-fill { display: block; height: 100%; background: var(--accent); border-radius: var(--radius-pill); transform: scaleX(0); transform-origin: left center; transition: transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms), width 520ms var(--ease-out-expo); }
.is-chart-in-view .wrong-kp-fill { transform: scaleX(1); }
.wrong-filter-pills { display: inline-flex; flex-wrap: nowrap; gap: 6px; padding: 3px 10px; background: var(--surface-soft); border: 1px solid var(--border-default); border-radius: var(--radius-sm); }
.wrong-filter-pill { min-height: 28px; padding: 4px 12px; color: var(--text-muted); background: transparent; border: 1px solid transparent; border-radius: var(--radius-xs); font-size: var(--fs-caption); font-weight: 600; cursor: pointer; }
.wrong-filter-pill.active { color: var(--dock-selected-text); background: var(--dock-selected-bg); border-color: var(--dock-selected-border); box-shadow: var(--dock-selected-ring); }
.wrong-row-actions { display: inline-flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 8px; }
.wrong-ask-tutor-btn { display: inline-flex; align-items: center; gap: 5px; min-height: 32px; padding: 0 12px; color: var(--accent-strong); background: var(--accent-soft); border: 1px solid color-mix(in srgb, var(--accent) 26%, transparent); border-radius: var(--radius-sm); font-size: var(--fs-small); font-weight: 600; white-space: nowrap; cursor: pointer; transition: background-color var(--motion), border-color var(--motion), box-shadow var(--motion); }
.wrong-ask-tutor-btn:hover { background: color-mix(in srgb, var(--accent) 18%, var(--surface)); border-color: var(--border-focus); }
.wrong-ask-tutor-btn:focus-visible { background: color-mix(in srgb, var(--accent) 18%, var(--surface)); border-color: var(--border-focus); box-shadow: var(--focus-ring); outline: none; }
.mastered-chip { display: inline-flex; align-items: center; padding: 2px 8px; color: var(--success); background: var(--success-soft); border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: 600; }
.remediation-chip { display: inline-flex; align-items: center; padding: 2px 8px; border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: 600; }
.remediation-chip--success { color: var(--success); background: var(--success-soft); }
.remediation-chip--accent { color: var(--accent); background: color-mix(in srgb, var(--accent) 14%, transparent); }
.remediation-chip--warn { color: var(--danger); background: color-mix(in srgb, var(--danger) 12%, transparent); }
.wrong-deck-head { display: flex; align-items: center; gap: 10px; width: 100%; min-width: 0; }
.wrong-deck-index { flex: none; color: var(--text-subtle); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; }
.wrong-deck-title { flex: 1 1 auto; min-width: 0; color: var(--text); font-size: var(--fs-body); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.wrong-deck-head-meta { display: inline-flex; align-items: center; gap: 8px; flex: none; }
.wrong-deck-body { display: flex; flex-direction: column; justify-content: space-between; gap: 10px; height: 100%; min-width: 0; padding-top: 10px; }
.wrong-deck-question { margin: 0; color: var(--text); font-size: var(--fs-body); font-weight: 600; line-height: 1.55; overflow-wrap: anywhere; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
.wrong-deck-context { min-width: 0; }
.wrong-deck-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: auto; }
.wrong-pagination { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px 16px; margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--border-soft); font-variant-numeric: tabular-nums; }
.wrong-page-btns, .wrong-page-meta { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.wrong-page-meta { color: var(--text-muted); font-size: var(--fs-small); }
.wrong-page-meta select { min-height: 32px; padding: 0 26px 0 10px; font-size: var(--fs-small); }
@media (max-width: 900px) {
  .wrong-row > .wrong-row-actions { grid-column: 2; justify-self: start; justify-content: flex-start; }
}
@media (max-width: 620px) {
  .wrong-kp-distribution { padding: var(--card-padding); }
  .wrong-kp-pills { grid-template-columns: 1fr; }
  .wrong-tools { width: 100%; }
  .wrong-tools .search-field { width: 100%; }
  .wrong-deck-head-meta { display: none; }
}
@media (prefers-reduced-motion: reduce) {
  .wrong-kp-fill { transform: none; transition: none; }
}
</style>
