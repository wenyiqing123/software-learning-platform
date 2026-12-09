import { onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
import { learningApi } from '../api/client'
import type { FlashcardItem } from '../api/flashcards'
import type { ReviewUrgency } from '../api/types'

export interface KnowledgePointMetric {
  id: number
  courseId?: number
  name: string
  graphEntity: string
  mastery?: number | null
  peakMastery?: number | null
  effectiveMastery?: number | null
  daysSinceLastPractice?: number | null
  reviewUrgency?: ReviewUrgency
  sortOrder: number
}
export interface DailyActivity { day: string; attempts: number }
export interface OverviewMetric {
  mastery: number
  completed: number
  wrongCount: number
  accuracy: number
  activity: DailyActivity[]
  peakMastery?: number | null
  effectiveMastery?: number | null
  daysSinceLastPractice?: number | null
  reviewUrgency?: ReviewUrgency
}

export interface LoadMetricsOptions {
  /** 是否强制向服务端重拉（路由背景同步传 false 以在 15s 内复用现有数据，主动/事件刷新默认 true） */
  force?: boolean
}

const STALE_WINDOW_MS = 15_000

const points = ref<KnowledgePointMetric[]>([])
const overview = ref<OverviewMetric | null>(null)
const dueReviewCount = ref(0)
const dueFlashcardCount = ref(0)
const loading = ref(false)
const refreshing = ref(false)
const error = ref('')
let ownerToken: string | null = null
let requestId = 0
let pending: Promise<void> | null = null
let lastLoadedAt = 0

function countScheduledDueFlashcards(cards: FlashcardItem[]): number {
  return cards.filter(card => Boolean(
    card?.due && (card.nextDueAt || card.lastReviewedAt || (card.reviewCount ?? 0) > 0),
  )).length
}

export function weeklyActivity(activity: DailyActivity[], now = new Date()) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts(now)
  const part = (type: string) => Number(parts.find(item => item.type === type)?.value)
  const today = Date.UTC(part('year'), part('month') - 1, part('day'))
  const counts = new Map(activity.map(item => [item.day, item.attempts]))
  return Array.from({ length: 7 }, (_, index) => {
    const date = new Date(today - (6 - index) * 86_400_000)
    const key = date.toISOString().slice(0, 10)
    const attempts = counts.get(key)
    return { key, label: ['日', '一', '二', '三', '四', '五', '六'][date.getUTCDay()],
      count: typeof attempts === 'number' && Number.isFinite(attempts) ? Math.max(0, attempts) : 0 }
  })
}

export function resetLearningMetrics() {
  requestId++
  ownerToken = null
  pending = null
  lastLoadedAt = 0
  overview.value = null
  points.value = []
  dueReviewCount.value = 0
  dueFlashcardCount.value = 0
  loading.value = false
  refreshing.value = false
  error.value = ''
}

function load(role?: Readonly<Ref<string | undefined>>, options: LoadMetricsOptions = {}): Promise<void> {
  if (role?.value === 'ADMIN') { resetLearningMetrics(); return Promise.resolve() }
  const token = localStorage.getItem('slp-access-token')
  if (!token) { resetLearningMetrics(); return Promise.resolve() }
  if (token === ownerToken && pending) return pending

  const force = options.force !== false
  const hasExistingData = token === ownerToken && (overview.value !== null || points.value.length > 0)
  if (!force && hasExistingData && !error.value && Date.now() - lastLoadedAt < STALE_WINDOW_MS) {
    return Promise.resolve()
  }

  if (token !== ownerToken) {
    overview.value = null
    points.value = []
    dueReviewCount.value = 0
    dueFlashcardCount.value = 0
    lastLoadedAt = 0
  }
  ownerToken = token
  const request = ++requestId
  if (hasExistingData) {
    refreshing.value = true
  } else {
    loading.value = true
  }
  error.value = ''
  pending = (async () => {
    const [summary, knowledge, dueReviews, dueCards] = await Promise.allSettled([
      learningApi.overview(),
      learningApi.knowledgePoints(),
      typeof learningApi.spacedReviewsDue === 'function' ? learningApi.spacedReviewsDue() : Promise.resolve([]),
      typeof learningApi.flashcards === 'function' ? learningApi.flashcards({ dueOnly: true }) : Promise.resolve([]),
    ])
    if (request !== requestId) return
    if (localStorage.getItem('slp-access-token') !== token) { pending = null; return load(role, { force: true }) }
    overview.value = summary.status === 'fulfilled' ? summary.value : (hasExistingData ? overview.value : null)
    points.value = knowledge.status === 'fulfilled' && Array.isArray(knowledge.value)
      ? knowledge.value
      : (hasExistingData ? points.value : [])
    if (dueReviews.status === 'fulfilled' && Array.isArray(dueReviews.value)) {
      dueReviewCount.value = dueReviews.value.length
    }
    if (dueCards.status === 'fulfilled' && Array.isArray(dueCards.value)) {
      dueFlashcardCount.value = countScheduledDueFlashcards(dueCards.value)
    }
    const failures = []
    if (summary.status === 'rejected' || !overview.value) failures.push('学习统计暂不可用')
    if (knowledge.status === 'rejected') failures.push('知识点暂不可用')
    error.value = failures.length ? failures.join('，') + '，请检查连接后重试。' : ''
    if (!failures.length) lastLoadedAt = Date.now()
    loading.value = false
    refreshing.value = false
    pending = null
  })()
  return pending
}

export function useLearningMetrics(role?: Readonly<Ref<string | undefined>>) {
  const reload = (options?: LoadMetricsOptions) => load(role, options)
  const onLearningChanged = () => { void load(role, { force: true }) }
  const onSessionChanged = () => {
    if (!localStorage.getItem('slp-access-token') || role?.value === 'ADMIN') {
      resetLearningMetrics()
      return
    }
    void load(role, { force: true })
  }
  const onStorage = (event: StorageEvent) => {
    if (event.key === null || event.key === 'slp-access-token' || event.key === 'slp-user-role' || event.key === 'slp-user-id') {
      onSessionChanged()
    }
  }
  onMounted(() => {
    void load(role, { force: false })
    window.addEventListener('learning:changed', onLearningChanged)
    window.addEventListener('session:changed', onSessionChanged)
    window.addEventListener('storage', onStorage)
  })
  onBeforeUnmount(() => {
    window.removeEventListener('learning:changed', onLearningChanged)
    window.removeEventListener('session:changed', onSessionChanged)
    window.removeEventListener('storage', onStorage)
  })
  if (role) watch(role, () => void load(role, { force: true }))
  return { points, overview, dueReviewCount, dueFlashcardCount, loading, refreshing, error, reload }
}
