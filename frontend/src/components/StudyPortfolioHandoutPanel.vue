<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  CheckCircle2,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Download,
  Printer,
  RotateCcw,
  RotateCw,
} from '@lucide/vue'
import type { StudyPortfolio } from '../api/types'
import ContentSwapStage from './ContentSwapStage.vue'
import FlipCard3D from './FlipCard3D.vue'
import MarkdownContent from './MarkdownContent.vue'
import {
  REVIEW_HANDOUT_SECTIONS,
  buildReviewHandoutFilename,
  buildReviewHandoutMarkdown,
  createDefaultHandoutSelection,
  formatHandoutDateTime,
  formatUrgencyLabel,
  formatWrongStatusLabel,
} from '../domain/reviewHandout'

const props = defineProps<{
  portfolio: StudyPortfolio
}>()

const selection = reactive(createDefaultHandoutSelection())

const hasSelectedSection = computed(() => Object.values(selection).some(Boolean))

// 二、遗忘预警（方案 B）：优先级筛选 + 隐藏滚动条 + 渐变羽化遮罩 + 顶部阅读进度
type RetentionFilterKey = 'all' | 'DUE' | 'FADING' | 'STABLE'
const RETENTION_FILTER_ORDER: ReadonlyArray<RetentionFilterKey> = ['all', 'DUE', 'FADING', 'STABLE']
const retentionFilter = ref<RetentionFilterKey>('all')
const retentionScrollRef = ref<HTMLElement | null>(null)
const retentionScrollRatio = ref(0)
const retentionCanScrollUp = ref(false)
const retentionCanScrollDown = ref(false)
const retentionHasOverflow = ref(false)

function normalizeUrgencyKey(urgency?: string): Exclude<RetentionFilterKey, 'all'> {
  if (urgency === 'DUE') return 'DUE'
  if (urgency === 'FADING') return 'FADING'
  return 'STABLE'
}

const retentionCounts = computed(() => {
  const counts = { all: 0, DUE: 0, FADING: 0, STABLE: 0 }
  for (const item of props.portfolio.retentionWarnings) {
    counts.all += 1
    counts[normalizeUrgencyKey(item.reviewUrgency)] += 1
  }
  return counts
})

const retentionFilterOptions = computed<Array<{ key: RetentionFilterKey; label: string; count: number }>>(() => [
  { key: 'all', label: '全部', count: retentionCounts.value.all },
  { key: 'DUE', label: '急需复习', count: retentionCounts.value.DUE },
  { key: 'FADING', label: '即将遗忘', count: retentionCounts.value.FADING },
  { key: 'STABLE', label: '相对稳固', count: retentionCounts.value.STABLE },
])

const filteredRetentionWarnings = computed(() => {
  const list = props.portfolio.retentionWarnings
  if (retentionFilter.value === 'all') return list
  return list.filter((item) => normalizeUrgencyKey(item.reviewUrgency) === retentionFilter.value)
})

function updateRetentionScrollMetrics() {
  const el = retentionScrollRef.value
  if (!el) {
    retentionScrollRatio.value = 0
    retentionCanScrollUp.value = false
    retentionCanScrollDown.value = false
    retentionHasOverflow.value = false
    return
  }
  const maxScroll = Math.max(0, el.scrollHeight - el.clientHeight)
  const hasOverflow = maxScroll > 2
  retentionHasOverflow.value = hasOverflow
  if (!hasOverflow) {
    retentionScrollRatio.value = 1
    retentionCanScrollUp.value = false
    retentionCanScrollDown.value = false
    return
  }
  const top = Math.max(0, Math.min(el.scrollTop, maxScroll))
  retentionScrollRatio.value = top / maxScroll
  retentionCanScrollUp.value = top > 2
  retentionCanScrollDown.value = maxScroll - top > 2
}

function nudgeRetentionScroll() {
  const el = retentionScrollRef.value
  if (!el) return
  if (typeof el.scrollBy === 'function') {
    el.scrollBy({ top: 180, behavior: 'smooth' })
  } else {
    el.scrollTop += 180
  }
  updateRetentionScrollMetrics()
}

// 三、错题本归因总结（方案 C）：5 槽位连续横向轮播弹簧轨道 + 3D 翻转错题自测卡 + 鼠标滚轮切卡
const WRONG_WHEEL_THRESHOLD = 48
const WRONG_WHEEL_COOLDOWN_MS = 260
const WRONG_DOT_WINDOW = 7
const WRONG_DOT_HALF = 3
const WRONG_DOT_STEP_PX = 14

const wrongStageRef = ref<HTMLElement | null>(null)
const wrongStageWidth = ref(860)
const wrongCurrentPos = ref(0)
const wrongTargetPos = ref(0)
const wrongVelocity = ref(0)
const wrongIsMoving = ref(false)
const wrongFlipped = ref(false)
const wrongSlideDir = ref<'prev' | 'next'>('next')
const wrongMarks = ref<Record<number, 'known' | 'review'>>({})

let wrongRafId: number | null = null
let wrongLastTs = 0
let wrongWheelAccum = 0
let wrongWheelLockUntil = 0
let wrongWheelResetTimer: ReturnType<typeof setTimeout> | null = null

function wrongClamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value))
}

function wrongLerp(a: number, b: number, t: number): number {
  return a + (b - a) * wrongClamp(t, 0, 1)
}

function normalizeWrongIndex(raw: number, len: number): number {
  if (len <= 0 || !Number.isFinite(raw)) return 0
  return ((Math.round(raw) % len) + len) % len
}

function wrapWrongDelta(index: number, pos: number, len: number): number {
  const half = len / 2
  let d = (((index - pos) % len) + len) % len
  if (d > half) d -= len
  return d
}

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function updateWrongStageWidth() {
  const el = wrongStageRef.value
  if (el && el.clientWidth > 0) {
    wrongStageWidth.value = el.clientWidth
  }
}

function stopWrongSpringLoop() {
  if (wrongRafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(wrongRafId)
  }
  wrongRafId = null
  wrongLastTs = 0
  wrongIsMoving.value = false
  wrongVelocity.value = 0
}

function startWrongSpringLoop() {
  if (
    prefersReducedMotion()
    || typeof window === 'undefined'
    || typeof window.requestAnimationFrame !== 'function'
  ) {
    wrongCurrentPos.value = wrongTargetPos.value
    stopWrongSpringLoop()
    return
  }
  if (wrongRafId !== null) return

  wrongIsMoving.value = true
  wrongLastTs = typeof performance !== 'undefined' ? performance.now() : Date.now()

  const tick = (now: number) => {
    const dt = wrongClamp((now - wrongLastTs) / 1000, 0.004, 0.032)
    wrongLastTs = now

    const displacement = wrongTargetPos.value - wrongCurrentPos.value
    const stiffness = 210
    const damping = 25
    const accel = stiffness * displacement - damping * wrongVelocity.value
    wrongVelocity.value += accel * dt
    wrongCurrentPos.value += wrongVelocity.value * dt

    if (Math.abs(wrongTargetPos.value - wrongCurrentPos.value) < 0.001 && Math.abs(wrongVelocity.value) < 0.002) {
      wrongCurrentPos.value = wrongTargetPos.value
      stopWrongSpringLoop()
      return
    }

    wrongRafId = window.requestAnimationFrame(tick)
  }

  wrongRafId = window.requestAnimationFrame(tick)
}

const activeWrongIndex = computed(() => normalizeWrongIndex(wrongTargetPos.value, props.portfolio.wrongQuestions.length))

const activeWrong = computed(() => {
  const list = props.portfolio.wrongQuestions
  if (!list.length) return null
  return list[activeWrongIndex.value] ?? null
})

const wrongKnownCount = computed(() => (
  props.portfolio.wrongQuestions.filter((item) => wrongMarks.value[item.wrongId] === 'known').length
))

const wrongHasAnyMark = computed(() => (
  props.portfolio.wrongQuestions.some((item) => Boolean(wrongMarks.value[item.wrongId]))
))

const wrongProgressRatio = computed(() => {
  const total = props.portfolio.wrongQuestions.length
  if (!total) return 0
  return (activeWrongIndex.value + 1) / total
})

const wrongCarouselHeight = computed(() => (wrongStageWidth.value >= 680 ? 284 : 324))

interface WrongRenderedSlot {
  key: string
  item: StudyPortfolio['wrongQuestions'][number]
  realIndex: number
  rel: number
  absRel: number
  slotLabel: -2 | -1 | 0 | 1 | 2
  isActive: boolean
  isSideClickable: boolean
  mainMounted: boolean
  wrapperStyle: Record<string, string | number>
  mainStyle: Record<string, string | number>
  peekStyle: Record<string, string | number>
}

const wrongRenderedSlots = computed<WrongRenderedSlot[]>(() => {
  const list = props.portfolio.wrongQuestions
  const len = list.length
  if (!len) return []

  const stageW = Math.max(280, wrongStageWidth.value)
  const isWide = stageW >= 680
  const gap = 16
  const peekW = isWide ? Math.min(184, Math.max(126, Math.round(stageW * 0.2))) : Math.round(stageW * 0.88)
  const mainW = isWide ? Math.max(280, stageW - (peekW + gap) * 2) : stageW
  const mainH = isWide ? 276 : 316
  const peekH = isWide ? 224 : 260
  const d1 = isWide ? mainW / 2 + gap + peekW / 2 : stageW + 24
  const d2 = isWide ? d1 + peekW + gap : d1 + stageW * 0.92
  const currentActive = activeWrongIndex.value

  const buildSlot = (key: string, realIndex: number, signedRel: number, absRel: number, isTwoLayout = false): WrongRenderedSlot => {
    const item = list[realIndex]!
    const sign = signedRel >= 0 ? 1 : -1
    const width = absRel <= 1 ? wrongLerp(mainW, peekW, absRel) : peekW
    const height = absRel <= 1 ? wrongLerp(mainH, peekH, absRel) : peekH
    const x = isTwoLayout
      ? (realIndex === 0 ? -wrongLerp(0, d1, absRel) : wrongLerp(0, d1, absRel))
      : sign * (absRel <= 1 ? wrongLerp(0, d1, absRel) : wrongLerp(d1, d2, absRel - 1))
    const opacity = absRel <= 1 ? wrongLerp(1, 0.78, absRel) : wrongLerp(0.78, 0, absRel - 1)
    const zIndex = absRel < 0.5 ? 5 : absRel < 1.5 ? 3 : 1
    const slotLabel = Math.max(-2, Math.min(2, Math.round(isTwoLayout ? (realIndex === 0 ? -absRel : absRel) : signedRel))) as -2 | -1 | 0 | 1 | 2
    const isActive = realIndex === currentActive && absRel < 0.5
    const mainOpacity = wrongClamp((0.62 - absRel) / 0.42, 0, 1)
    const peekOpacity = wrongClamp((absRel - 0.18) / 0.42, 0, 1)

    return {
      key,
      item,
      realIndex,
      rel: isTwoLayout ? (realIndex === 0 ? -absRel : absRel) : signedRel,
      absRel,
      slotLabel,
      isActive,
      isSideClickable: !isActive && absRel > 0.5 && absRel < 1.5,
      mainMounted: absRel < 0.72,
      wrapperStyle: {
        width: `${width.toFixed(1)}px`,
        height: `${height.toFixed(1)}px`,
        opacity: Number(opacity.toFixed(3)),
        zIndex,
        transform: `translate3d(-50%, -50%, 0) translate3d(${x.toFixed(1)}px, 0, 0)`,
      },
      mainStyle: {
        opacity: Number(mainOpacity.toFixed(3)),
        pointerEvents: mainOpacity > 0.5 ? 'auto' : 'none',
      },
      peekStyle: {
        opacity: Number(peekOpacity.toFixed(3)),
        pointerEvents: peekOpacity > 0.5 ? 'auto' : 'none',
      },
    }
  }

  if (len === 1) {
    return [buildSlot(`wrong-single-${list[0]!.wrongId}`, 0, 0, 0)]
  }

  if (len === 2) {
    const t = wrongClamp(wrongCurrentPos.value, 0, 1)
    return [
      buildSlot(`wrong-pair-${list[0]!.wrongId}`, 0, -t, t, true),
      buildSlot(`wrong-pair-${list[1]!.wrongId}`, 1, 1 - t, 1 - t, true),
    ]
  }

  if (len === 3 || len === 4) {
    return list.map((item, idx) => {
      const d = wrapWrongDelta(idx, wrongCurrentPos.value, len)
      const rel = len === 4 && Math.abs(d + 2) < 0.01 ? 2 : d
      return buildSlot(`wrong-ring-${item.wrongId}`, idx, rel, Math.min(2, Math.abs(rel)))
    })
  }

  const center = Math.round(wrongCurrentPos.value)
  const slots: WrongRenderedSlot[] = []
  for (let k = center - 2; k <= center + 2; k++) {
    const realIndex = ((k % len) + len) % len
    const rel = k - wrongCurrentPos.value
    slots.push(buildSlot(`wrong-slot-${k}`, realIndex, rel, Math.min(2, Math.abs(rel))))
  }
  return slots
})

interface WrongDotItem {
  key: string
  index: number
  wrongId: number
  edgeLevel: 0 | 1 | 2
}

const isWrongDotsWindowed = computed(() => props.portfolio.wrongQuestions.length > WRONG_DOT_WINDOW)

const wrongDotsWindowStart = computed(() => {
  const len = props.portfolio.wrongQuestions.length
  if (len <= WRONG_DOT_WINDOW) return 0
  return wrongClamp(activeWrongIndex.value - WRONG_DOT_HALF, 0, len - WRONG_DOT_WINDOW)
})

const wrongDotsTrackStyle = computed(() => (
  isWrongDotsWindowed.value
    ? { transform: `translate3d(-${wrongDotsWindowStart.value * WRONG_DOT_STEP_PX}px, 0, 0)` }
    : undefined
))

// 使用真实 wrongId 作为 key，配合定宽 7 点视口滑轨实现绿色激活点平滑伸缩与跟进滑动
const wrongIndicatorDots = computed<WrongDotItem[]>(() => {
  const list = props.portfolio.wrongQuestions
  const len = list.length
  if (!len) return []
  const windowed = len > WRONG_DOT_WINDOW
  const active = activeWrongIndex.value
  return list.map((item, idx) => {
    let edgeLevel: 0 | 1 | 2 = 0
    if (windowed) {
      const dist = Math.abs(idx - active)
      edgeLevel = dist >= 3 ? 2 : dist === 2 ? 1 : 0
    }
    return {
      key: `wdot-${item.wrongId}`,
      index: idx,
      wrongId: item.wrongId,
      edgeLevel,
    }
  })
})

function stepWrong(delta: -1 | 1) {
  const len = props.portfolio.wrongQuestions.length
  if (len <= 1) return
  wrongSlideDir.value = delta > 0 ? 'next' : 'prev'
  wrongFlipped.value = false
  if (len === 2) {
    wrongTargetPos.value = activeWrongIndex.value === 0 ? 1 : 0
  } else {
    wrongTargetPos.value = Math.round(wrongTargetPos.value) + delta
  }
  startWrongSpringLoop()
}

function goToWrong(targetIndex: number) {
  const len = props.portfolio.wrongQuestions.length
  if (len <= 1) return
  const normalized = normalizeWrongIndex(targetIndex, len)
  if (normalized === activeWrongIndex.value) return
  wrongFlipped.value = false
  if (len === 2) {
    wrongSlideDir.value = normalized > activeWrongIndex.value ? 'next' : 'prev'
    wrongTargetPos.value = normalized
  } else {
    const fromIndex = normalizeWrongIndex(wrongTargetPos.value, len)
    const delta = wrapWrongDelta(normalized, fromIndex, len)
    wrongSlideDir.value = delta >= 0 ? 'next' : 'prev'
    wrongTargetPos.value = Math.round(wrongTargetPos.value) + delta
  }
  startWrongSpringLoop()
}

function onWrongSlotClick(slot: WrongRenderedSlot) {
  if (slot.isActive || !slot.isSideClickable) return
  if (props.portfolio.wrongQuestions.length === 2) {
    stepWrong(1)
    return
  }
  stepWrong(slot.rel < 0 ? -1 : 1)
}

function markWrongCard(state: 'known' | 'review') {
  const current = activeWrong.value
  if (!current) return
  wrongMarks.value = { ...wrongMarks.value, [current.wrongId]: state }
  if (state === 'known' && props.portfolio.wrongQuestions.length > 1) {
    stepWrong(1)
  }
}

function resetWrongMarks() {
  wrongMarks.value = {}
  wrongFlipped.value = false
  wrongSlideDir.value = 'next'
  stopWrongSpringLoop()
  wrongCurrentPos.value = 0
  wrongTargetPos.value = 0
}

function clearWrongWheelTimer() {
  if (wrongWheelResetTimer !== null) {
    clearTimeout(wrongWheelResetTimer)
    wrongWheelResetTimer = null
  }
}

function canScrollableChildConsumeWheel(
  target: EventTarget | null,
  boundary: EventTarget | null,
  deltaY: number,
): boolean {
  if (!(target instanceof HTMLElement) || !(boundary instanceof HTMLElement)) return false
  let node: HTMLElement | null = target
  while (node && node !== boundary) {
    const overflowY = typeof window !== 'undefined' ? window.getComputedStyle(node).overflowY : ''
    const isScrollable = overflowY === 'auto' || overflowY === 'scroll'
    if (isScrollable && node.scrollHeight - node.clientHeight > 1) {
      if (deltaY > 0 && node.scrollTop + node.clientHeight < node.scrollHeight - 1) return true
      if (deltaY < 0 && node.scrollTop > 1) return true
    }
    node = node.parentElement
  }
  return false
}

function onWrongShelfWheel(event: WheelEvent) {
  if (props.portfolio.wrongQuestions.length <= 1) return
  if (event.ctrlKey || event.metaKey) return

  const useHorizontal = Math.abs(event.deltaX) > Math.abs(event.deltaY)
  const rawBase = useHorizontal ? event.deltaX : event.deltaY
  const rawDelta = event.deltaMode === 1
    ? rawBase * 32
    : event.deltaMode === 2
      ? rawBase * 180
      : rawBase
  if (Math.abs(rawDelta) < 0.5) return

  if (!useHorizontal && canScrollableChildConsumeWheel(event.target, event.currentTarget, rawDelta)) {
    return
  }

  event.preventDefault()

  const now = Date.now()
  if (now < wrongWheelLockUntil) return

  // 反向滚轮清零旧方向的残余累积值
  if (wrongWheelAccum !== 0 && Math.sign(rawDelta) !== Math.sign(wrongWheelAccum)) {
    wrongWheelAccum = 0
  }
  wrongWheelAccum += rawDelta

  clearWrongWheelTimer()
  wrongWheelResetTimer = setTimeout(() => {
    wrongWheelAccum = 0
    wrongWheelResetTimer = null
  }, 220)

  if (Math.abs(wrongWheelAccum) >= WRONG_WHEEL_THRESHOLD) {
    const dir: -1 | 1 = wrongWheelAccum > 0 ? 1 : -1
    wrongWheelAccum = 0
    wrongWheelLockUntil = now + WRONG_WHEEL_COOLDOWN_MS
    stepWrong(dir)
  }
}

function onWrongShelfKeydown(event: KeyboardEvent) {
  if (props.portfolio.wrongQuestions.length <= 1) return
  const target = event.target as HTMLElement | null
  if (target?.closest('input, textarea, select, [contenteditable="true"]')) return
  if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') {
    event.preventDefault()
    stepWrong(-1)
  } else if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
    event.preventDefault()
    stepWrong(1)
  }
}

// 五、个人学习笔记（方案 D）：左活页索引分页目录 + 右 Markdown 阅读器
const NOTE_TOC_PAGE_SIZE = 3
const activeNoteIndex = ref(0)
const noteTocPage = ref(0)
const noteTocSlideDir = ref<'prev' | 'next'>('next')
const noteBodyRef = ref<HTMLElement | null>(null)
const noteBodyCanUp = ref(false)
const noteBodyCanDown = ref(false)

const activeNote = computed(() => {
  const list = props.portfolio.notes
  if (!list.length) return null
  const safe = Math.min(Math.max(0, activeNoteIndex.value), list.length - 1)
  return list[safe] ?? null
})

const noteTocTotalPages = computed(() => Math.max(1, Math.ceil(props.portfolio.notes.length / NOTE_TOC_PAGE_SIZE)))

const activeNotePage = computed(() => Math.floor(Math.max(0, activeNoteIndex.value) / NOTE_TOC_PAGE_SIZE))

const noteTocRange = computed(() => {
  const total = props.portfolio.notes.length
  if (!total) return '0 / 0'
  const start = noteTocPage.value * NOTE_TOC_PAGE_SIZE + 1
  const end = Math.min(total, start + NOTE_TOC_PAGE_SIZE - 1)
  const pad = (n: number) => String(n).padStart(2, '0')
  return start === end ? `${pad(start)} / ${pad(total)}` : `${pad(start)}–${pad(end)} / ${pad(total)}`
})

const noteTocPageEntries = computed(() => {
  const start = noteTocPage.value * NOTE_TOC_PAGE_SIZE
  return props.portfolio.notes.slice(start, start + NOTE_TOC_PAGE_SIZE).map((note, offset) => ({
    note,
    index: start + offset,
    serial: String(start + offset + 1).padStart(2, '0'),
  }))
})

const hasNotePagesBelow = computed(() => noteTocPage.value < noteTocTotalPages.value - 1)

function updateFadeFlags(el: HTMLElement | null, upRef: { value: boolean }, downRef: { value: boolean }) {
  if (!el) {
    upRef.value = false
    downRef.value = false
    return
  }
  const maxScroll = Math.max(0, el.scrollHeight - el.clientHeight)
  upRef.value = el.scrollTop > 2
  downRef.value = maxScroll - el.scrollTop > 2
}

function updateNoteBodyFade() {
  updateFadeFlags(noteBodyRef.value, noteBodyCanUp, noteBodyCanDown)
}

function goToNoteTocPage(targetPage: number) {
  const maxPage = noteTocTotalPages.value - 1
  const clamped = Math.min(Math.max(0, targetPage), maxPage)
  if (clamped === noteTocPage.value) return
  noteTocSlideDir.value = clamped > noteTocPage.value ? 'next' : 'prev'
  noteTocPage.value = clamped
}

function stepNoteTocPage(delta: -1 | 1) {
  goToNoteTocPage(noteTocPage.value + delta)
}

function selectNote(idx: number) {
  const len = props.portfolio.notes.length
  if (!len) return
  const safe = Math.min(Math.max(0, idx), len - 1)
  activeNoteIndex.value = safe
  const targetPage = Math.floor(safe / NOTE_TOC_PAGE_SIZE)
  if (targetPage !== noteTocPage.value) {
    noteTocSlideDir.value = targetPage > noteTocPage.value ? 'next' : 'prev'
    noteTocPage.value = targetPage
  }
}

function stepNote(delta: number) {
  selectNote(activeNoteIndex.value + delta)
}

watch(retentionFilter, async () => {
  await nextTick()
  if (retentionScrollRef.value) retentionScrollRef.value.scrollTop = 0
  updateRetentionScrollMetrics()
})

watch(() => props.portfolio.retentionWarnings, async () => {
  retentionFilter.value = 'all'
  await nextTick()
  if (retentionScrollRef.value) retentionScrollRef.value.scrollTop = 0
  updateRetentionScrollMetrics()
})

watch(() => props.portfolio.wrongQuestions, async (nextList) => {
  stopWrongSpringLoop()
  wrongCurrentPos.value = 0
  wrongTargetPos.value = 0
  wrongFlipped.value = false
  wrongSlideDir.value = 'next'
  wrongWheelAccum = 0
  const validIds = new Set(nextList.map((item) => item.wrongId))
  const retained: Record<number, 'known' | 'review'> = {}
  for (const [idStr, mark] of Object.entries(wrongMarks.value)) {
    const id = Number(idStr)
    if (validIds.has(id)) retained[id] = mark
  }
  wrongMarks.value = retained
  await nextTick()
  updateWrongStageWidth()
})

watch(() => props.portfolio.notes, async () => {
  activeNoteIndex.value = 0
  noteTocPage.value = 0
  noteTocSlideDir.value = 'next'
  await nextTick()
  if (noteBodyRef.value) noteBodyRef.value.scrollTop = 0
  updateNoteBodyFade()
})

watch(activeNoteIndex, async () => {
  await nextTick()
  if (noteBodyRef.value) noteBodyRef.value.scrollTop = 0
  updateNoteBodyFade()
})

let resizeObserver: ResizeObserver | null = null
onMounted(async () => {
  await nextTick()
  updateRetentionScrollMetrics()
  updateNoteBodyFade()
  updateWrongStageWidth()
  if (typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      updateRetentionScrollMetrics()
      updateNoteBodyFade()
      updateWrongStageWidth()
    })
    for (const el of [retentionScrollRef.value, noteBodyRef.value, wrongStageRef.value]) {
      if (el) resizeObserver.observe(el)
    }
  }
})
onBeforeUnmount(() => {
  stopWrongSpringLoop()
  clearWrongWheelTimer()
  resizeObserver?.disconnect()
  resizeObserver = null
})

function urgencyBadgeClass(urgency?: string): string {
  if (urgency === 'DUE') return 'handout-badge handout-badge-danger'
  if (urgency === 'FADING') return 'handout-badge handout-badge-warn'
  return 'handout-badge handout-badge-ok'
}

function wrongStatusBadgeClass(status?: string): string {
  return status === 'MASTERED'
    ? 'handout-badge handout-badge-ok'
    : 'handout-badge handout-badge-warn'
}

function exportMarkdown() {
  if (!hasSelectedSection.value) return
  const markdown = buildReviewHandoutMarkdown(props.portfolio, { ...selection })
  const blob = new Blob(['\uFEFF', markdown], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = buildReviewHandoutFilename(props.portfolio)
  link.click()
  URL.revokeObjectURL(url)
}

function printHandout() {
  if (!hasSelectedSection.value) return
  window.print()
}
</script>

<template>
  <section class="handout-workspace" data-testid="study-portfolio-handout">
    <div class="handout-controls no-print">
      <div class="handout-checks" role="group" aria-label="选择要纳入讲义的模块">
        <label
          v-for="sec in REVIEW_HANDOUT_SECTIONS"
          :key="sec.key"
          class="handout-check-item"
          :title="sec.description"
        >
          <input
            v-model="selection[sec.key]"
            type="checkbox"
            :data-testid="`handout-toggle-${sec.key}`"
          />
          <span>{{ sec.label }}</span>
        </label>
      </div>
      <div class="handout-control-actions">
        <button
          type="button"
          class="button button-outline"
          data-testid="handout-print-btn"
          :disabled="!hasSelectedSection"
          @click="printHandout"
        >
          <Printer :size="15" />
          打印 / 另存 PDF
        </button>
        <button
          type="button"
          class="button button-dark"
          data-testid="handout-export-md"
          :disabled="!hasSelectedSection"
          @click="exportMarkdown"
        >
          <Download :size="15" />
          导出 Markdown
        </button>
      </div>
    </div>

    <article class="handout-sheet">
      <header class="handout-sheet-header">
        <p class="handout-eyebrow">PERSONAL EXAM REVIEW HANDOUT</p>
        <h2>{{ portfolio.courseName || '全部启用课程' }} · 个人考前复习讲义</h2>
        <div class="handout-meta-row">
          <span>统计周期：{{ portfolio.from }} 至 {{ portfolio.to }}（近 {{ portfolio.days }} 天）</span>
          <span>汇总时间：{{ formatHandoutDateTime(portfolio.generatedAt) }}</span>
        </div>
        <p class="handout-compliance-note">
          本讲义基于本人真实学习过程数据汇编，遗忘风险按确定性 14 天记忆半衰期规则估算，仅作考前复盘参考。
        </p>
      </header>

      <p v-if="!hasSelectedSection" class="handout-empty-tip" data-testid="handout-no-selection">
        请至少勾选上方一个板块以生成讲义预览。
      </p>

      <section
        v-if="selection.overview"
        class="handout-section"
        data-testid="handout-section-overview"
      >
        <h3>一、学习概况与认知诊断摘要</h3>
        <div class="handout-overview-grid">
          <div class="handout-stat-box">
            <span>课程阅读</span>
            <strong>{{ portfolio.reading.completedSections }} / {{ portfolio.reading.totalSections }} 节</strong>
            <small>本期完成 {{ portfolio.reading.completedInPeriod }} 节</small>
          </div>
          <div class="handout-stat-box">
            <span>练习表现</span>
            <strong>{{ portfolio.practice.accuracy }}%</strong>
            <small>{{ portfolio.practice.correct }} / {{ portfolio.practice.attempts }} 次答对</small>
          </div>
          <div class="handout-stat-box">
            <span>间隔复习</span>
            <strong>{{ portfolio.reviews.accuracy }}%</strong>
            <small>{{ portfolio.reviews.correct }} / {{ portfolio.reviews.reviews }} 次答对</small>
          </div>
          <div class="handout-stat-box">
            <span>计划执行</span>
            <strong>{{ portfolio.plans.completedTasks }} / {{ portfolio.plans.totalTasks }}</strong>
            <small>完成 {{ portfolio.plans.completedMinutes }} 分钟</small>
          </div>
        </div>

        <div v-if="portfolio.diagnosis" class="handout-diagnosis-box">
          <div class="handout-diagnosis-head">
            <strong>{{ portfolio.diagnosis.profileLabel }}</strong>
            <span>{{ portfolio.diagnosis.courseName }} · 阈值 {{ Math.round(portfolio.diagnosis.thresholdPercent) }}%</span>
          </div>
          <p>{{ portfolio.diagnosis.overview }}</p>
          <ul v-if="portfolio.diagnosis.evidenceHighlights.length" class="handout-bullet-list">
            <li v-for="(item, idx) in portfolio.diagnosis.evidenceHighlights" :key="idx">{{ item }}</li>
          </ul>
          <p v-if="portfolio.diagnosis.encouragement" class="handout-encouragement">
            复习提示：{{ portfolio.diagnosis.encouragement }}
          </p>
        </div>
        <p v-else class="handout-empty-state">暂无记录（尚未生成认知诊断档案，可先前往个性化导学运行诊断）。</p>
      </section>

      <section
        v-if="selection.retention"
        class="handout-section"
        data-testid="handout-section-retention"
      >
        <div class="handout-section-head">
          <h3>二、遗忘预警与薄弱知识点清单</h3>
          <div v-if="portfolio.retentionWarnings.length" class="handout-section-tools">
            <div class="handout-filter-pills no-print" role="group" aria-label="按复习优先级筛选知识点">
              <button
                v-for="opt in retentionFilterOptions"
                :key="opt.key"
                type="button"
                class="handout-filter-pill"
                :class="{ active: retentionFilter === opt.key }"
                :aria-pressed="retentionFilter === opt.key"
                :data-testid="`handout-retention-filter-${opt.key}`"
                @click="retentionFilter = opt.key"
              >
                {{ opt.label }} ({{ opt.count }})
              </button>
            </div>
            <span class="handout-count-badge">共 {{ portfolio.retentionWarnings.length }} 项</span>
          </div>
        </div>
        <template v-if="portfolio.retentionWarnings.length">
          <div v-show="filteredRetentionWarnings.length" class="handout-fade-shell" data-testid="handout-retention-shell">
            <div class="handout-read-progress no-print" aria-hidden="true">
              <span :style="{ transform: `scaleX(${retentionHasOverflow ? retentionScrollRatio.toFixed(4) : 1})` }"></span>
            </div>
            <div
              ref="retentionScrollRef"
              class="handout-table-wrap handout-hidden-scroll handout-retention-viewport"
              data-testid="handout-retention-scroll"
              role="region"
              tabindex="0"
              aria-label="遗忘预警与薄弱知识点清单"
              @scroll.passive="updateRetentionScrollMetrics"
            >
              <ContentSwapStage
                :swap-key="retentionFilter"
                :order="RETENTION_FILTER_ORDER"
                variant="rise"
                :clip="false"
              >
                <table class="handout-table">
                  <thead>
                    <tr>
                      <th scope="col">知识点</th>
                      <th scope="col">当前保持估值</th>
                      <th scope="col">历史峰值</th>
                      <th scope="col">距上次练习</th>
                      <th scope="col">复习优先级</th>
                      <th scope="col">待复习题数</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="item in filteredRetentionWarnings" :key="item.pointId">
                      <td>{{ item.pointName }}</td>
                      <td>{{ Math.round(item.effectiveMastery) }}%</td>
                      <td>{{ Math.round(item.peakMastery) }}%</td>
                      <td>{{ item.daysSinceLastPractice }} 天</td>
                      <td><span :class="urgencyBadgeClass(item.reviewUrgency)">{{ formatUrgencyLabel(item.reviewUrgency) }}</span></td>
                      <td>{{ item.dueReviewCount }}</td>
                    </tr>
                  </tbody>
                </table>
              </ContentSwapStage>
            </div>
            <div
              class="handout-fade-edge is-top is-after-thead no-print"
              :class="{ 'is-visible': retentionCanScrollUp }"
              aria-hidden="true"
            ></div>
            <div
              class="handout-fade-edge is-bottom no-print"
              :class="{ 'is-visible': retentionCanScrollDown }"
              aria-hidden="true"
            ></div>
            <button
              v-if="retentionCanScrollDown"
              type="button"
              class="handout-scroll-cue no-print"
              data-testid="handout-retention-more-cue"
              @click="nudgeRetentionScroll"
            >
              <ChevronDown :size="13" aria-hidden="true" />
              <span>继续下滑（{{ Math.round(retentionScrollRatio * 100) }}%）</span>
            </button>
          </div>
          <ContentSwapStage
            v-if="!filteredRetentionWarnings.length"
            :swap-key="retentionFilter"
            :order="RETENTION_FILTER_ORDER"
            variant="rise"
            :clip="false"
          >
            <div class="handout-filter-empty">
              <span>当前优先级筛选下暂无匹配知识点</span>
              <button type="button" class="text-button" @click="retentionFilter = 'all'">查看全部</button>
            </div>
          </ContentSwapStage>
        </template>
        <p v-else class="handout-empty-state">暂无记录</p>
      </section>

      <section
        v-if="selection.wrongQuestions"
        class="handout-section"
        data-testid="handout-section-wrongQuestions"
      >
        <div class="handout-section-head">
          <h3>三、错题本归因总结</h3>
          <div v-if="portfolio.wrongQuestions.length" class="handout-section-tools">
            <span v-if="wrongKnownCount > 0" class="handout-badge handout-badge-ok no-print" data-testid="wrong-known-count">
              本轮已记 {{ wrongKnownCount }} / {{ portfolio.wrongQuestions.length }}
            </span>
            <button
              v-if="wrongHasAnyMark"
              type="button"
              class="handout-mini-nav-btn no-print"
              data-testid="wrong-reset-marks"
              @click="resetWrongMarks"
            >
              <RotateCcw :size="12" aria-hidden="true" />
              <span>重置自测</span>
            </button>
            <span class="handout-count-badge">共 {{ portfolio.wrongQuestions.length }} 题</span>
          </div>
        </div>
        <template v-if="portfolio.wrongQuestions.length && activeWrong">
          <div class="handout-screen-only handout-wrong-shelf" data-testid="handout-wrong-deck">
            <div class="handout-wrong-progress" aria-hidden="true">
              <span :style="{ transform: `scaleX(${wrongProgressRatio.toFixed(4)})` }"></span>
            </div>

            <div
              ref="wrongStageRef"
              class="handout-wrong-carousel"
              :style="{ height: `${wrongCarouselHeight}px` }"
              :data-slide-direction="wrongSlideDir"
              tabindex="0"
              role="region"
              :aria-label="`错题本 3D 翻转自测卡，当前第 ${activeWrongIndex + 1} 题，共 ${portfolio.wrongQuestions.length} 题，支持滚轮切卡`"
              @keydown="onWrongShelfKeydown"
              @wheel="onWrongShelfWheel"
            >
              <article
                v-for="slot in wrongRenderedSlots"
                :key="slot.key"
                class="handout-wrong-slot"
                :class="{
                  'is-active': slot.isActive,
                  'is-side': slot.isSideClickable,
                  'is-moving': wrongIsMoving,
                }"
                :style="slot.wrapperStyle"
                :data-slot="slot.slotLabel"
                :data-index="slot.realIndex"
                :data-testid="slot.isSideClickable ? (slot.slotLabel === -1 ? 'wrong-peek-prev' : slot.slotLabel === 1 ? 'wrong-peek-next' : undefined) : undefined"
                :role="slot.isSideClickable ? 'button' : undefined"
                :tabindex="slot.isSideClickable ? 0 : undefined"
                :aria-label="slot.isSideClickable ? `切换到${slot.slotLabel < 0 ? '上一题' : '下一题'}：${slot.item.pointName || '未关联知识点'} ${slot.item.errorType}` : undefined"
                :aria-hidden="!slot.isActive && !slot.isSideClickable ? 'true' : undefined"
                @click="onWrongSlotClick(slot)"
                @keydown.enter.prevent="slot.isSideClickable ? onWrongSlotClick(slot) : undefined"
              >
                <div class="wrong-slot-peek-layer" :style="slot.peekStyle" aria-hidden="true">
                  <span class="handout-wrong-peek-idx">#{{ slot.realIndex + 1 }}</span>
                  <strong>[{{ slot.item.pointName || '未关联知识点' }}] {{ slot.item.errorType }}</strong>
                  <small>{{ formatWrongStatusLabel(slot.item.status) }} · 错 {{ slot.item.wrongCount }} 次</small>
                  <span class="handout-wrong-peek-cta">
                    <template v-if="slot.rel < 0"><ChevronLeft :size="13" aria-hidden="true" />上一题</template>
                    <template v-else>下一题<ChevronRight :size="13" aria-hidden="true" /></template>
                  </span>
                </div>

                <div
                  v-if="slot.mainMounted"
                  class="wrong-slot-main-layer"
                  :style="slot.mainStyle"
                >
                  <FlipCard3D
                    :flipped="slot.isActive ? wrongFlipped : false"
                    :disabled="!slot.isActive"
                    :instant-reset-key="slot.item.wrongId"
                    :surface-test-id="slot.isActive ? 'wrong-flip-card' : undefined"
                    :front-test-id="slot.isActive ? 'wrong-flip-front' : undefined"
                    :back-test-id="slot.isActive ? 'wrong-flip-back' : undefined"
                    :aria-label-front="`错题正面 ${slot.realIndex + 1}/${portfolio.wrongQuestions.length}，点击或回车翻面查看归因与辨析`"
                    :aria-label-back="`错题背面 ${slot.realIndex + 1}/${portfolio.wrongQuestions.length}，点击或回车翻回题干`"
                    @update:flipped="(val) => { if (slot.isActive) wrongFlipped = val }"
                  >
                    <template #front>
                      <div class="handout-wrong-face">
                        <div class="handout-wrong-face-head">
                          <div class="handout-wrong-tags">
                            <span class="handout-badge handout-badge-info">{{ slot.item.pointName || '未关联知识点' }}</span>
                            <span class="handout-triple-chip">{{ slot.item.errorType }}</span>
                          </div>
                          <span :class="wrongStatusBadgeClass(slot.item.status)">
                            {{ formatWrongStatusLabel(slot.item.status) }} · 错 {{ slot.item.wrongCount }} 次
                          </span>
                        </div>

                        <div class="handout-wrong-scroll is-front">
                          <p class="handout-wrong-kicker">第 {{ slot.realIndex + 1 }} 题 · 主动回忆自测</p>
                          <p class="handout-wrong-stem">{{ slot.item.stem }}</p>
                        </div>

                        <div class="handout-wrong-face-foot">
                          <span class="handout-wrong-hint">
                            <RotateCw :size="13" aria-hidden="true" />
                            <span>先回忆根因与辨析，点击卡片 3D 翻面核对</span>
                          </span>
                          <span v-if="wrongMarks[slot.item.wrongId] === 'known'" class="handout-badge handout-badge-ok">已标记住</span>
                          <span v-else-if="wrongMarks[slot.item.wrongId] === 'review'" class="handout-badge handout-badge-warn">待再看</span>
                        </div>
                      </div>
                    </template>

                    <template #back>
                      <div class="handout-wrong-face">
                        <div class="handout-wrong-face-head">
                          <span class="handout-badge handout-badge-info">核心归因与概念辨析</span>
                          <button
                            type="button"
                            class="handout-wrong-flip-btn"
                            :data-testid="slot.isActive ? 'wrong-flip-back-btn' : undefined"
                            @click.stop="slot.isActive && (wrongFlipped = false)"
                          >
                            <RotateCw :size="12" aria-hidden="true" />
                            <span>翻回题干</span>
                          </button>
                        </div>

                        <div class="handout-wrong-scroll handout-hidden-scroll">
                          <div class="handout-wrong-answer-block">
                            <strong>核心根因</strong>
                            <p v-if="slot.item.rootCause">{{ slot.item.rootCause }}</p>
                            <p v-else class="handout-wrong-placeholder">暂未记录核心根因，建议前往错题本补充复盘归因。</p>
                          </div>
                          <div v-if="slot.item.conceptContrast" class="handout-wrong-answer-block is-contrast">
                            <strong>概念辨析</strong>
                            <p>{{ slot.item.conceptContrast }}</p>
                          </div>
                          <div v-if="slot.item.relatedTriples.length" class="handout-triple-list">
                            <span v-for="(triple, tIdx) in slot.item.relatedTriples" :key="tIdx" class="handout-triple-chip">
                              {{ triple }}
                            </span>
                          </div>
                        </div>

                        <div class="handout-wrong-face-foot is-actions" data-no-flip>
                          <button
                            type="button"
                            class="handout-mini-nav-btn"
                            :data-testid="slot.isActive ? 'wrong-mark-review' : undefined"
                            @click.stop="slot.isActive && markWrongCard('review')"
                          >
                            还需要再看
                          </button>
                          <button
                            type="button"
                            class="button button-dark button-small"
                            :data-testid="slot.isActive ? 'wrong-mark-known' : undefined"
                            @click.stop="slot.isActive && markWrongCard('known')"
                          >
                            <CheckCircle2 :size="14" aria-hidden="true" />
                            <span>{{ portfolio.wrongQuestions.length > 1 ? '已记住，下一题' : '已记住' }}</span>
                          </button>
                        </div>
                      </div>
                    </template>
                  </FlipCard3D>
                </div>
              </article>
            </div>

            <footer v-if="portfolio.wrongQuestions.length > 1" class="handout-wrong-footer">
              <button
                type="button"
                class="handout-mini-nav-btn"
                data-testid="wrong-deck-prev"
                @click="stepWrong(-1)"
              >
                <ChevronLeft :size="14" aria-hidden="true" />
                <span>上一题</span>
              </button>

              <div class="handout-wrong-pager-mid">
                <span class="handout-wrong-counter" data-testid="wrong-deck-counter">{{ activeWrongIndex + 1 }} / {{ portfolio.wrongQuestions.length }}</span>
                <div
                  class="handout-wrong-dots-viewport"
                  :class="{ 'is-windowed': isWrongDotsWindowed }"
                >
                  <div
                    class="handout-wrong-dots"
                    :style="wrongDotsTrackStyle"
                    role="tablist"
                    aria-label="快速跳转至指定错题"
                    data-testid="wrong-dots-track"
                  >
                    <button
                      v-for="dot in wrongIndicatorDots"
                      :key="dot.key"
                      type="button"
                      role="tab"
                      class="handout-wrong-dot"
                      :class="{
                        active: dot.index === activeWrongIndex,
                        'is-near-edge': dot.edgeLevel === 1,
                        'is-edge': dot.edgeLevel === 2,
                        'is-known': wrongMarks[dot.wrongId] === 'known',
                        'is-review': wrongMarks[dot.wrongId] === 'review',
                      }"
                      :aria-selected="dot.index === activeWrongIndex"
                      :aria-label="`切换到第 ${dot.index + 1} 题`"
                      :data-testid="`wrong-dot-${dot.index}`"
                      @click="goToWrong(dot.index)"
                    ></button>
                  </div>
                </div>
                <button
                  type="button"
                  class="text-button"
                  data-testid="wrong-toggle-flip-btn"
                  @click="wrongFlipped = !wrongFlipped"
                >
                  <RotateCw :size="13" aria-hidden="true" />
                  <span>{{ wrongFlipped ? '翻回题干' : '翻看归因' }}</span>
                </button>
              </div>

              <button
                type="button"
                class="handout-mini-nav-btn"
                data-testid="wrong-deck-next"
                @click="stepWrong(1)"
              >
                <span>下一题</span>
                <ChevronRight :size="14" aria-hidden="true" />
              </button>
            </footer>

            <p v-if="portfolio.wrongQuestions.length > 1" class="handout-wrong-kbd-tip">
              滚轮 / 点击邻卡 / 方向键切卡 · 点击卡片 3D 翻面
            </p>
          </div>
          <div class="handout-card-stack handout-print-only">
            <div v-for="(wrong, idx) in portfolio.wrongQuestions" :key="wrong.wrongId" class="handout-subcard">
              <div class="handout-subcard-head">
                <strong>{{ idx + 1 }}. [{{ wrong.pointName || '未关联知识点' }}] {{ wrong.errorType }}</strong>
                <span :class="wrongStatusBadgeClass(wrong.status)">
                  {{ formatWrongStatusLabel(wrong.status) }} · 错 {{ wrong.wrongCount }} 次
                </span>
              </div>
              <p class="handout-stem">{{ wrong.stem }}</p>
              <p v-if="wrong.rootCause" class="handout-detail-line">
                <strong>核心根因：</strong>{{ wrong.rootCause }}
              </p>
              <p v-if="wrong.conceptContrast" class="handout-detail-line">
                <strong>概念辨析：</strong>{{ wrong.conceptContrast }}
              </p>
              <div v-if="wrong.relatedTriples.length" class="handout-triple-list">
                <span v-for="(triple, tIdx) in wrong.relatedTriples" :key="tIdx" class="handout-triple-chip">
                  {{ triple }}
                </span>
              </div>
            </div>
          </div>
        </template>
        <p v-else class="handout-empty-state">暂无记录</p>
      </section>

      <section
        v-if="selection.feynman"
        class="handout-section"
        data-testid="handout-section-feynman"
      >
        <h3>四、费曼自检遗漏点摘要</h3>
        <div v-if="portfolio.feynmanRecords.length" class="handout-card-stack">
          <div v-for="rec in portfolio.feynmanRecords" :key="rec.recordId" class="handout-subcard">
            <div class="handout-subcard-head">
              <strong>{{ rec.pointName }}</strong>
              <span class="handout-badge handout-badge-info">
                理解度 {{ Math.round(rec.comprehensionScore) }}% · 覆盖 {{ rec.coveredCount }} / 遗漏 {{ rec.missingCount }} / 偏差 {{ rec.misconceptionCount }}
              </span>
            </div>
            <p class="handout-detail-line">{{ rec.guidanceHint }}</p>
          </div>
        </div>
        <p v-else class="handout-empty-state">暂无记录</p>
      </section>

      <section
        v-if="selection.notes"
        class="handout-section"
        data-testid="handout-section-notes"
      >
        <div class="handout-section-head">
          <h3>五、个人学习笔记与收藏精华</h3>
          <span
            v-if="portfolio.notes.length || portfolio.bookmarks.length"
            class="handout-count-badge"
          >笔记 {{ portfolio.notes.length }} · 收藏 {{ portfolio.bookmarks.length }}</span>
        </div>

        <div class="handout-notes-block">
          <div class="handout-subtitle-row">
            <h4>学习笔记</h4>
            <span v-if="portfolio.notes.length" class="handout-meta-text">{{ portfolio.notes.length }} 条</span>
          </div>
          <template v-if="portfolio.notes.length">
            <div class="handout-notes-reader handout-screen-only" data-testid="handout-notes-reader">
              <div class="handout-note-toc-shell" :class="{ 'has-pages-below': hasNotePagesBelow }">
                <div class="handout-note-toc-viewport">
                  <Transition :name="noteTocSlideDir === 'next' ? 'note-toc-next' : 'note-toc-prev'" mode="out-in">
                    <nav
                      :key="`note-toc-page-${noteTocPage}`"
                      class="handout-note-toc"
                      aria-label="学习笔记目录"
                      :data-toc-page="noteTocPage + 1"
                    >
                      <button
                        v-for="entry in noteTocPageEntries"
                        :key="entry.note.noteId"
                        type="button"
                        class="handout-note-toc-item"
                        :class="{ active: activeNoteIndex === entry.index }"
                        :aria-current="activeNoteIndex === entry.index ? 'true' : undefined"
                        :data-testid="`handout-note-toc-${entry.index}`"
                        @click="selectNote(entry.index)"
                      >
                        <span class="handout-note-serial" aria-hidden="true">{{ entry.serial }}</span>
                        <span class="handout-note-toc-text">
                          <strong class="handout-note-toc-title">{{ entry.note.title || '未命名笔记' }}</strong>
                          <small class="handout-note-toc-meta">{{ entry.note.courseName }}<template v-if="entry.note.targetName"> · {{ entry.note.targetName }}</template></small>
                          <span v-if="entry.note.tags.length" class="handout-note-toc-tag"># {{ entry.note.tags[0] }}</span>
                        </span>
                      </button>
                    </nav>
                  </Transition>
                </div>

                <div
                  v-if="hasNotePagesBelow"
                  class="handout-note-paper-edge"
                  aria-hidden="true"
                ></div>

                <footer
                  v-if="noteTocTotalPages > 1"
                  class="handout-note-toc-pager no-print"
                  data-testid="handout-note-toc-pager"
                >
                  <span class="handout-note-toc-stamp" data-testid="handout-note-toc-range">{{ noteTocRange }}</span>
                  <div class="handout-note-spine-tabs" role="tablist" aria-label="切换笔记活页目录">
                    <button
                      v-for="pageIdx in noteTocTotalPages"
                      :key="pageIdx"
                      type="button"
                      role="tab"
                      class="handout-spine-tab"
                      :class="{
                        active: noteTocPage === pageIdx - 1,
                        'has-active-note': activeNotePage === pageIdx - 1 && noteTocPage !== pageIdx - 1,
                      }"
                      :aria-selected="noteTocPage === pageIdx - 1"
                      :aria-label="`第 ${pageIdx} 叠笔记目录${activeNotePage === pageIdx - 1 ? '（当前阅读所在页）' : ''}`"
                      :data-testid="`handout-note-toc-tab-${pageIdx - 1}`"
                      @click="goToNoteTocPage(pageIdx - 1)"
                    ></button>
                  </div>
                  <div class="handout-note-toc-arrows">
                    <button
                      type="button"
                      class="handout-spine-arrow"
                      :disabled="noteTocPage <= 0"
                      data-testid="handout-note-toc-prev"
                      aria-label="上一叠笔记"
                      @click="stepNoteTocPage(-1)"
                    >
                      <ChevronLeft :size="13" aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      class="handout-spine-arrow"
                      :disabled="noteTocPage >= noteTocTotalPages - 1"
                      data-testid="handout-note-toc-next"
                      aria-label="下一叠笔记"
                      @click="stepNoteTocPage(1)"
                    >
                      <ChevronRight :size="13" aria-hidden="true" />
                    </button>
                  </div>
                </footer>
              </div>

              <div v-if="activeNote" class="handout-note-pane" data-testid="handout-note-reader-pane">
                <header class="handout-note-pane-head">
                  <Transition name="handout-note-fade" mode="out-in">
                    <div :key="activeNote.noteId" class="handout-note-pane-head-inner" data-testid="handout-note-head-content">
                      <div class="handout-note-pane-title">
                        <strong>{{ activeNote.title || '未命名笔记' }}</strong>
                        <span class="handout-meta-text">{{ activeNote.courseName }}<template v-if="activeNote.targetName"> · {{ activeNote.targetName }}</template></span>
                      </div>
                      <div v-if="activeNote.tags.length" class="handout-triple-list">
                        <span v-for="tag in activeNote.tags" :key="tag" class="handout-triple-chip"># {{ tag }}</span>
                      </div>
                    </div>
                  </Transition>
                </header>
                <div class="handout-note-body-shell">
                  <div
                    ref="noteBodyRef"
                    class="handout-note-pane-body handout-hidden-scroll"
                    role="region"
                    tabindex="0"
                    aria-label="当前笔记正文"
                    @scroll.passive="updateNoteBodyFade"
                  >
                    <div class="handout-note-body-clip">
                      <Transition name="handout-note-fade" mode="out-in" @after-enter="updateNoteBodyFade">
                        <div :key="activeNote.noteId" class="handout-note-markdown" data-testid="handout-note-markdown">
                          <MarkdownContent :content="activeNote.content || ''" />
                        </div>
                      </Transition>
                    </div>
                  </div>
                  <div class="handout-fade-edge is-top" :class="{ 'is-visible': noteBodyCanUp }" aria-hidden="true"></div>
                  <div class="handout-fade-edge is-bottom" :class="{ 'is-visible': noteBodyCanDown }" aria-hidden="true"></div>
                </div>
                <footer v-if="portfolio.notes.length > 1" class="handout-note-pane-footer no-print">
                  <span class="handout-meta-text" data-testid="handout-note-counter">{{ activeNoteIndex + 1 }} / {{ portfolio.notes.length }}</span>
                  <div class="handout-note-nav-btns">
                    <button
                      type="button"
                      class="handout-mini-nav-btn"
                      :disabled="activeNoteIndex <= 0"
                      data-testid="handout-note-prev"
                      aria-label="上一条笔记"
                      @click="stepNote(-1)"
                    >
                      <ChevronLeft :size="14" aria-hidden="true" />
                      <span>上一条</span>
                    </button>
                    <button
                      type="button"
                      class="handout-mini-nav-btn"
                      :disabled="activeNoteIndex >= portfolio.notes.length - 1"
                      data-testid="handout-note-next"
                      aria-label="下一条笔记"
                      @click="stepNote(1)"
                    >
                      <span>下一条</span>
                      <ChevronRight :size="14" aria-hidden="true" />
                    </button>
                  </div>
                </footer>
              </div>
            </div>
            <div class="handout-card-stack handout-print-only">
              <div v-for="note in portfolio.notes" :key="note.noteId" class="handout-subcard">
                <div class="handout-subcard-head">
                  <strong>{{ note.title || '未命名笔记' }}</strong>
                  <span class="handout-meta-text">{{ note.courseName }}<template v-if="note.targetName"> · {{ note.targetName }}</template></span>
                </div>
                <div class="handout-note-markdown">
                  <MarkdownContent :content="note.content || ''" />
                </div>
                <div v-if="note.tags.length" class="handout-triple-list">
                  <span v-for="tag in note.tags" :key="tag" class="handout-triple-chip"># {{ tag }}</span>
                </div>
              </div>
            </div>
          </template>
          <p v-else class="handout-empty-state">暂无记录</p>
        </div>

        <div class="handout-notes-block handout-bookmarks-strip">
          <div class="handout-subtitle-row">
            <h4>重点收藏</h4>
            <span v-if="portfolio.bookmarks.length" class="handout-meta-text">{{ portfolio.bookmarks.length }} 项</span>
          </div>
          <ul v-if="portfolio.bookmarks.length" class="handout-bookmark-chips" data-testid="handout-bookmarks-strip">
            <li v-for="bm in portfolio.bookmarks" :key="`${bm.targetType}-${bm.targetId}`">
              <strong>[{{ bm.targetType === 'SECTION' ? '课程小节' : '知识点' }}] {{ bm.title }}</strong>
              <span>{{ bm.courseName }}<template v-if="bm.graphEntity"> · {{ bm.graphEntity }}</template></span>
            </li>
          </ul>
          <p v-else class="handout-empty-state">暂无记录</p>
        </div>
      </section>
    </article>
  </section>
</template>

<style scoped>
.handout-workspace {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.handout-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 14px 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}

.handout-checks {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 16px;
  min-width: 0;
}

.handout-check-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 500;
  cursor: pointer;
}

.handout-check-item input[type='checkbox'] {
  width: 15px;
  height: 15px;
  accent-color: var(--accent);
  cursor: pointer;
}

.handout-control-actions {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 8px;
}

.handout-sheet {
  display: grid;
  gap: 20px;
  min-width: 0;
  padding: 24px 28px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
  overflow-wrap: anywhere;
}

.handout-sheet-header {
  display: grid;
  gap: 6px;
  padding-bottom: 16px;
  border-bottom: 2px solid var(--border-default);
}

.handout-eyebrow {
  margin: 0;
  color: var(--accent);
  font-size: var(--fs-caption);
  font-weight: 700;
  letter-spacing: 0.06em;
}

.handout-sheet-header h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-display);
  line-height: 1.35;
}

.handout-meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.handout-compliance-note {
  margin: 2px 0 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.handout-empty-tip,
.handout-empty-state {
  margin: 0;
  padding: 12px 14px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.handout-section {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding-bottom: 16px;
  border-bottom: 1px dashed var(--border-soft);
}

.handout-section:last-child {
  padding-bottom: 0;
  border-bottom: 0;
}

.handout-section h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  line-height: 1.4;
}

.handout-section-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
}

.handout-count-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.handout-subtitle-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.handout-section h4 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
}

.handout-section-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
}

.handout-filter-pills {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.handout-filter-pill {
  display: inline-flex;
  align-items: center;
  min-height: 26px;
  padding: 2px 9px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.handout-filter-pill:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
}

.handout-filter-pill.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
  font-weight: 600;
}

.handout-filter-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 14px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.handout-hidden-scroll {
  scrollbar-width: none;
  -ms-overflow-style: none;
  overscroll-behavior: contain;
}

.handout-hidden-scroll::-webkit-scrollbar {
  display: none;
}

.handout-hidden-scroll:focus-visible {
  outline: 2px solid var(--border-focus);
  outline-offset: 2px;
}

.handout-fade-shell {
  position: relative;
  --handout-thead-height: 38px;
  min-width: 0;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface);
  overflow: hidden;
}

.handout-read-progress {
  position: relative;
  z-index: 3;
  height: 2px;
  background: var(--surface-tint);
  overflow: hidden;
}

.handout-read-progress span {
  display: block;
  width: 100%;
  height: 100%;
  background: var(--accent);
  transform-origin: left center;
  transition: transform 140ms ease-out;
}

.handout-retention-viewport {
  height: 300px;
  overflow-y: auto;
  overflow-x: auto;
}

.handout-fade-edge {
  position: absolute;
  left: 0;
  right: 0;
  height: 30px;
  pointer-events: none;
  z-index: 2;
  opacity: 0;
  transition: opacity 180ms ease-out;
}

.handout-fade-edge.is-top {
  top: 0;
  background: linear-gradient(to bottom, var(--surface), color-mix(in srgb, var(--surface) 0%, transparent));
}

.handout-fade-edge.is-top.is-after-thead {
  top: var(--handout-thead-height, 38px);
}

.handout-fade-edge.is-bottom {
  bottom: 0;
  background: linear-gradient(to top, var(--surface), color-mix(in srgb, var(--surface) 0%, transparent));
}

.handout-fade-edge.is-visible {
  opacity: 1;
}

.handout-scroll-cue {
  position: absolute;
  left: 50%;
  bottom: 8px;
  z-index: 3;
  transform: translateX(-50%);
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 2px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--surface) 94%, transparent);
  box-shadow: var(--shadow-xs);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), transform var(--motion);
}

.handout-scroll-cue:hover {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.handout-wrong-shelf {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 14px 16px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  background: var(--surface-soft);
  overflow: hidden;
}

.handout-wrong-progress {
  height: 3px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  overflow: hidden;
}

.handout-wrong-progress span {
  display: block;
  width: 100%;
  height: 100%;
  background: var(--accent);
  transform-origin: left center;
  transition: transform 240ms var(--ease-out-expo);
}

.handout-wrong-carousel {
  position: relative;
  width: 100%;
  min-width: 0;
  overflow: hidden;
  contain: layout style;
  outline: none;
}

.handout-wrong-carousel:focus-visible {
  border-radius: var(--radius-md);
  box-shadow: var(--focus-ring-soft);
}

.handout-wrong-slot {
  position: absolute;
  left: 50%;
  top: 50%;
  overflow: hidden;
  border-radius: var(--radius-md);
  transform-origin: center center;
}

.handout-wrong-slot.is-moving {
  will-change: transform, opacity;
}

.handout-wrong-slot.is-side {
  cursor: pointer;
}

.handout-wrong-slot.is-side:focus-visible {
  outline: 2px solid var(--border-focus);
  outline-offset: 2px;
}

.wrong-slot-peek-layer {
  position: absolute;
  inset: 0;
  display: grid;
  align-content: space-between;
  gap: 6px;
  padding: 14px 12px;
  text-align: left;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  color: var(--text-muted);
  transition: border-color var(--motion), box-shadow var(--motion);
}

.handout-wrong-slot.is-side:hover .wrong-slot-peek-layer {
  border-color: var(--border-focus);
  box-shadow: var(--shadow-xs);
}

.handout-wrong-peek-idx {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  font-weight: 700;
  color: var(--accent-strong);
}

.wrong-slot-peek-layer strong {
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.45;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.wrong-slot-peek-layer small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-wrong-peek-cta {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.wrong-slot-main-layer {
  position: absolute;
  inset: 0;
  min-width: 0;
  min-height: 0;
}

.handout-wrong-face {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 10px;
  height: 100%;
  min-height: 0;
  min-width: 0;
}

.handout-wrong-face-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
}

.handout-wrong-tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.handout-wrong-scroll {
  flex: 1;
  display: grid;
  align-content: start;
  gap: 8px;
  min-height: 0;
  overflow-y: auto;
  padding-right: 2px;
}

.handout-wrong-scroll.is-front {
  align-content: center;
}

.handout-wrong-kicker {
  margin: 0;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.handout-wrong-stem {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 600;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.handout-wrong-flip-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 2px 9px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.handout-wrong-flip-btn:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.handout-wrong-answer-block {
  display: grid;
  gap: 3px;
  padding: 8px 11px;
  border-radius: var(--radius-sm);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-left: 3px solid var(--accent);
}

.handout-wrong-answer-block.is-contrast {
  border-left-color: var(--info);
}

.handout-wrong-answer-block strong {
  color: var(--text);
  font-size: var(--fs-caption);
  font-weight: 700;
}

.handout-wrong-answer-block p {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.55;
}

.handout-wrong-placeholder {
  color: var(--text-subtle);
  font-style: italic;
}

.handout-wrong-face-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.handout-wrong-face-foot.is-actions {
  justify-content: flex-end;
}

.handout-wrong-hint {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-wrong-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border-soft);
}

.handout-wrong-pager-mid {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.handout-wrong-counter {
  min-width: 44px;
  text-align: center;
  color: var(--text);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.handout-wrong-dots-viewport {
  display: inline-flex;
  align-items: center;
  padding-inline: 2px;
  overflow: hidden;
}

.handout-wrong-dots-viewport.is-windowed {
  /* 精确容纳 7 个圆点（6×8px + 20px 激活胶囊 + 6×6px 间距 = 104px + 左右 2px 呼吸） */
  width: 108px;
}

.handout-wrong-dots {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  transition: transform 260ms var(--ease-out-expo);
}

.handout-wrong-dot {
  flex: none;
  width: 8px;
  height: 8px;
  min-height: 8px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  opacity: 0.42;
  cursor: pointer;
  transition: width 220ms var(--ease-out-expo), transform 220ms var(--ease-out-expo), opacity var(--motion), background-color var(--motion);
}

.handout-wrong-dot.is-near-edge {
  transform: scale(0.78);
  opacity: 0.34;
}

.handout-wrong-dot.is-edge {
  transform: scale(0.62);
  opacity: 0.24;
}

.handout-wrong-dot.is-known {
  background: var(--success);
  opacity: 0.82;
}

.handout-wrong-dot.is-review {
  background: var(--warning);
  opacity: 0.82;
}

.handout-wrong-dot.active {
  width: 20px;
  height: 8px;
  min-height: 8px;
  transform: scale(1);
  background: var(--accent);
  opacity: 1;
}

.handout-wrong-kbd-tip {
  margin: 0;
  text-align: center;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.handout-screen-only {
  display: block;
}

.handout-overview-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.handout-stat-box {
  display: grid;
  gap: 4px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-variant-numeric: tabular-nums;
}

.handout-stat-box span,
.handout-stat-box small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-stat-box strong {
  color: var(--text);
  font-size: var(--fs-title);
}

.handout-diagnosis-box {
  display: grid;
  gap: 8px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-sm);
}

.handout-diagnosis-box p {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.handout-diagnosis-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 6px 12px;
  font-size: var(--fs-body);
  color: var(--accent-strong);
}

.handout-diagnosis-head span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-bullet-list {
  margin: 0;
  padding-left: 18px;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.handout-encouragement {
  color: var(--accent-strong);
  font-weight: 500;
}

.handout-table-wrap {
  overflow-x: auto;
}

.handout-table {
  width: 100%;
  min-width: 520px;
  border-collapse: separate;
  border-spacing: 0;
  border: 0;
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.handout-table th,
.handout-table td {
  padding: 9px 10px;
  text-align: left;
  border-bottom: 1px solid var(--border-soft);
}

.handout-table th {
  position: sticky;
  top: 0;
  z-index: 1;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
  background: var(--surface-soft);
}

.handout-card-stack {
  display: grid;
  gap: 10px;
  min-width: 0;
}

.handout-subcard {
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.handout-subcard-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  font-size: var(--fs-body);
  color: var(--text);
}

.handout-stem,
.handout-detail-line {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.handout-note-markdown {
  min-width: 0;
}

.handout-note-markdown :deep(.markdown-content) {
  max-width: none;
  width: 100%;
  min-width: 0;
  font-size: var(--fs-small);
  line-height: 1.6;
  color: var(--text);
}

.handout-note-markdown :deep(.markdown-content h3) {
  margin: 10px 0 4px;
  font-size: var(--fs-body);
}

.handout-note-markdown :deep(.markdown-content h4) {
  margin: 8px 0 4px;
  font-size: var(--fs-small);
}

.handout-note-markdown :deep(.markdown-content :is(p, ul, ol)) {
  margin: 0 0 6px;
}

.handout-note-markdown :deep(.markdown-content li) {
  margin-block: 2px;
}

.handout-note-markdown :deep(.markdown-content > *:last-child) {
  margin-bottom: 0;
}

.handout-meta-text {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.handout-badge-danger {
  color: var(--danger);
  background: var(--danger-soft);
}

.handout-badge-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.handout-badge-ok {
  color: var(--success);
  background: var(--success-soft);
}

.handout-badge-info {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.handout-triple-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.handout-triple-chip {
  padding: 2px 8px;
  background: var(--surface-tint);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-notes-reader {
  display: grid;
  grid-template-columns: minmax(210px, 270px) minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  height: 360px;
  min-width: 0;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  background: var(--surface);
  overflow: hidden;
}

.handout-note-toc-shell {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--surface-soft);
  border-right: 1px solid var(--border-soft);
}

.handout-note-toc-viewport {
  flex: 1;
  min-height: 0;
  min-width: 0;
  padding: 10px 10px 8px;
  overflow: hidden;
}

.handout-note-toc {
  display: grid;
  align-content: start;
  gap: 8px;
  min-width: 0;
}

.handout-note-toc-item {
  display: grid;
  grid-template-columns: 28px minmax(0, 1fr);
  align-items: start;
  gap: 9px;
  min-width: 0;
  width: 100%;
  padding: 10px 10px 10px 9px;
  text-align: left;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-left: 3px solid transparent;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion), box-shadow var(--motion), transform 160ms var(--ease-out-expo);
}

.handout-note-toc-item:hover {
  border-color: var(--border-focus);
  box-shadow: var(--shadow-xs);
  transform: translateX(2px);
}

.handout-note-toc-item.active {
  background: var(--surface);
  border-color: var(--border-default);
  border-left-color: var(--accent);
  box-shadow: var(--shadow-xs);
}

.handout-note-serial {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-xs);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  transition: background-color var(--motion), color var(--motion);
}

.handout-note-toc-item.active .handout-note-serial {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.handout-note-toc-text {
  display: grid;
  gap: 3px;
  min-width: 0;
}

.handout-note-toc-title {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.handout-note-toc-item.active .handout-note-toc-title {
  color: var(--accent-strong);
}

.handout-note-toc-meta {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.handout-note-toc-tag {
  justify-self: start;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.35;
}

.handout-note-paper-edge {
  height: 5px;
  margin: 0 14px 2px;
  border-top: 1px solid var(--border-soft);
  border-bottom: 1px solid var(--border-default);
  border-radius: 0 0 var(--radius-xs) var(--radius-xs);
  background: var(--surface);
  opacity: 0.72;
}

.handout-note-toc-shell.has-pages-below .handout-note-toc-viewport {
  padding-bottom: 4px;
}

.handout-note-toc-pager {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-height: 44px;
  padding: 6px 10px;
  border-top: 1px solid var(--border-soft);
  background: var(--surface-soft);
}

.handout-note-toc-stamp {
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.handout-note-spine-tabs {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  min-width: 0;
  height: 28px;
  padding-inline: 2px;
  overflow-x: auto;
  scrollbar-width: none;
}

.handout-note-spine-tabs::-webkit-scrollbar {
  display: none;
}

/* 满足 WCAG 2.2 的 24×28 点击热区，视觉书脊细条交由 ::before 纯 GPU scaleY 抽出（零重排） */
.handout-spine-tab {
  position: relative;
  flex: none;
  display: inline-grid;
  place-items: end center;
  min-width: 24px;
  min-height: 28px;
  padding: 4px 0;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  cursor: pointer;
}

.handout-spine-tab:focus-visible {
  outline: 2px solid var(--border-focus);
  outline-offset: 1px;
}

.handout-spine-tab::before {
  content: '';
  width: 8px;
  height: 20px;
  border-radius: 2px 2px 1px 1px;
  background: var(--border-default);
  transform-origin: bottom center;
  transform: scaleX(0.88) scaleY(0.5);
  transition: transform 200ms var(--ease-out-expo), background-color var(--motion);
}

.handout-spine-tab:hover::before {
  background: var(--border-focus);
  transform: scaleX(0.94) scaleY(0.75);
}

.handout-spine-tab.active::before {
  background: var(--accent);
  transform: scaleX(1.1) scaleY(1);
}

.handout-spine-tab.has-active-note::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 50%;
  width: 4px;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--accent);
  transform: translateX(-50%);
}

.handout-note-toc-arrows {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.handout-spine-arrow {
  display: inline-grid;
  place-items: center;
  width: 24px;
  height: 24px;
  min-height: 24px;
  padding: 0;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.handout-spine-arrow:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.handout-spine-arrow:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.note-toc-next-enter-active,
.note-toc-next-leave-active,
.note-toc-prev-enter-active,
.note-toc-prev-leave-active {
  transition: transform 220ms var(--ease-out-expo), opacity 160ms ease-out;
}

.note-toc-next-enter-from {
  opacity: 0;
  transform: translateX(18px);
}

.note-toc-next-leave-to {
  opacity: 0;
  transform: translateX(-18px);
}

.note-toc-prev-enter-from {
  opacity: 0;
  transform: translateX(-18px);
}

.note-toc-prev-leave-to {
  opacity: 0;
  transform: translateX(18px);
}

.handout-note-pane {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-width: 0;
  min-height: 0;
  background: var(--surface);
  overflow: hidden;
}

.handout-note-pane-head {
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-soft);
  background: var(--surface);
  overflow: hidden;
}

.handout-note-pane-head-inner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  width: 100%;
  min-width: 0;
}

.handout-note-pane-title {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.handout-note-pane-title strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  overflow-wrap: anywhere;
}

.handout-note-body-shell {
  position: relative;
  flex: 1;
  min-height: 0;
  min-width: 0;
}

.handout-note-pane-body {
  height: 100%;
  padding: 14px 16px;
  overflow-y: auto;
  overflow-x: hidden;
  /* 允许未溢出或到达顶底边界时将滚轮自然透传外层页面，避免滚轮死锁 */
  overscroll-behavior-y: auto;
}

.handout-note-body-clip {
  overflow: clip;
  min-width: 0;
}

.handout-note-fade-enter-active {
  transition: opacity 200ms ease-out, transform 240ms var(--ease-out-expo);
}

.handout-note-fade-leave-active {
  transition: opacity 130ms ease-in, transform 150ms ease-in;
}

.handout-note-markdown.handout-note-fade-enter-active {
  transition-delay: 35ms;
}

.handout-note-fade-enter-from {
  opacity: 0;
  transform: translateY(8px);
}

.handout-note-fade-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

.handout-note-pane-footer {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-height: 44px;
  padding: 6px 16px;
  border-top: 1px solid var(--border-soft);
  background: var(--surface-soft);
}

.handout-note-nav-btns {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.handout-mini-nav-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  min-height: 28px;
  padding: 2px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.handout-mini-nav-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.handout-mini-nav-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.handout-notes-block {
  min-width: 0;
}

.handout-bookmarks-strip {
  padding-top: 8px;
}

.handout-bookmark-chips {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.handout-bookmark-chips li {
  display: grid;
  gap: 2px;
  max-width: 100%;
  padding: 8px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
}

.handout-bookmark-chips li strong {
  color: var(--text);
  font-weight: 600;
}

.handout-bookmark-chips li span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

@media (max-width: 900px) {
  .handout-overview-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .handout-notes-reader {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: auto;
    height: auto;
  }

  .handout-note-toc-shell {
    border-right: 0;
    border-bottom: 1px solid var(--border-soft);
  }

  .handout-note-toc-viewport {
    padding-bottom: 8px;
  }

  .handout-note-pane-body {
    max-height: 280px;
  }

  .handout-sheet {
    padding: 16px;
  }
}

@media (max-width: 620px) {
  .handout-wrong-shelf {
    padding: 12px;
  }

  .handout-wrong-footer {
    justify-content: center;
  }

  .handout-overview-grid {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .handout-read-progress span,
  .handout-wrong-progress span,
  .wrong-slot-peek-layer,
  .handout-wrong-flip-btn,
  .handout-wrong-dots,
  .handout-wrong-dot,
  .handout-fade-edge,
  .handout-scroll-cue,
  .handout-filter-pill,
  .handout-note-toc-item,
  .handout-note-serial,
  .handout-spine-tab::before,
  .handout-spine-arrow,
  .handout-mini-nav-btn,
  .handout-note-fade-enter-active,
  .handout-note-fade-leave-active,
  .note-toc-next-enter-active,
  .note-toc-next-leave-active,
  .note-toc-prev-enter-active,
  .note-toc-prev-leave-active {
    transition: none;
  }
  .handout-note-fade-enter-from,
  .handout-note-fade-leave-to,
  .note-toc-next-enter-from,
  .note-toc-next-leave-to,
  .note-toc-prev-enter-from,
  .note-toc-prev-leave-to {
    transform: none;
  }
}

/* 放在 .handout-card-stack 等常规 display 规则之后，避免屏幕端被覆盖导致内容重复显示 */
.handout-print-only {
  display: none;
}

@media print {
  .handout-screen-only {
    display: none;
  }

  .handout-print-only {
    display: grid;
  }

  .handout-fade-shell {
    border: 0;
    overflow: visible;
  }

  .handout-retention-viewport {
    height: auto;
    overflow: visible;
  }

  .handout-table th {
    position: static;
  }
}
</style>
