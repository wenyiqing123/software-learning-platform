<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Bookmark, BookmarkPlus, ChevronLeft, ChevronRight, GraduationCap, MessageSquarePlus, Network, Pencil } from '@lucide/vue'
import { courseDomainApi } from '../api/domainServices'
import SectionHeading from '../components/SectionHeading.vue'
import FeedbackState from '../components/FeedbackState.vue'
import LearningNotesPanel from '../components/LearningNotesPanel.vue'
import LearningContextActions from '../components/LearningContextActions.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import CourseSelectionGraphPopover from '../components/CourseSelectionGraphPopover.vue'
import CourseInlineQuizCard from '../components/CourseInlineQuizCard.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'
import { rememberLearningContext } from '../domain/learningContext'

interface Course { id: number; name: string; term: string; description: string }
interface Resource { title: string; url: string; description: string }
interface StudySection { id: number; knowledgePointId: number; knowledgePointName: string; graphEntity: string; title: string; objectives: string[]; content: { heading: string; paragraphs: string[] }[]; resources: Resource[]; completed: boolean }
interface Chapter { id: number; name: string; description: string; sections: StudySection[] }
interface Study { courseId: number; name: string; code: string; term: string; description: string; totalSections: number; completedSections: number; chapters: Chapter[] }
const route = useRoute()
const router = useRouter()
const courses = ref<Course[]>([])
const courseId = ref<number | null>(null)
const study = ref<Study | null>(null)
const activeId = ref<number | null>(null)
const loading = ref(true)
const isCourseRefreshing = computed(() => loading.value && Boolean(study.value))
const saving = ref(false)
const error = ref('')
const progressError = ref('')
const autoReadNotice = ref('')
const readingProgressPct = ref(0)
const activeAnchorId = ref('anchor-objectives')
const readingArticleRef = ref<HTMLElement | null>(null)
const sectionTocRef = ref<HTMLElement | null>(null)
const tocCanScrollLeft = ref(false)
const tocCanScrollRight = ref(false)
const notesPanelRef = ref<{
  prefillExcerpt: (payload: { text: string; title?: string }) => Promise<void> | void
  toggleBookmark: () => Promise<boolean>
  openComposer: () => Promise<void>
} | null>(null)
const sectionBookmarked = ref(false)
const sectionNotesCount = ref(0)
const bookmarkSaving = ref(false)
const bookmarkNotice = ref('')
const selectionToolbar = ref({ visible: false, text: '', top: 0, left: 0 })
const selectionGraphPopover = ref({ open: false, entity: '' })
const sections = computed(() => study.value?.chapters.flatMap(ch => ch.sections) ?? [])
const active = computed(() => sections.value.find(s => s.id === activeId.value) ?? sections.value[0])
const sectionAnchors = computed(() => {
  const sec = active.value
  if (!sec) return [] as Array<{ id: string; label: string }>
  const list: Array<{ id: string; label: string }> = [{ id: 'anchor-objectives', label: '学习目标' }]
  sec.content.forEach((block, idx) => {
    if (block.heading) list.push({ id: `anchor-block-${idx}`, label: block.heading })
  })
  if (sec.resources.length) list.push({ id: 'anchor-resources', label: '延伸阅读' })
  return list
})
const position = computed(() => sections.value.findIndex(s => s.id === active.value?.id))
const progress = computed(() => study.value?.totalSections ? Math.round(study.value.completedSections / study.value.totalSections * 100) : 0)
let requestVersion = 0
let requireDownwardScroll = false
let lastScrollTop = 0
let scrollRafId: number | null = null
let anchorJumpLockUntil = 0
let lockedAnchorId: string | null = null
let articleResizeObserver: ResizeObserver | null = null
let shouldResetSectionScroll = false
const suppressedAutoReadIds = new Set<number>()
function failure(cause: unknown) { const e = cause as { response?: { status?: number; data?: { message?: string; detail?: string } } }; return e.response?.data?.message || e.response?.data?.detail || (e.response?.status === 404 ? '课程不存在或已停用，请选择其他课程。' : '课程内容暂时无法加载，请重试。') }
function safeUrl(value: string) { try { const url = new URL(value); return url.protocol === 'https:' || url.protocol === 'http:' ? url.href : undefined } catch { return undefined } }
async function loadCourse(id: number) {
  const version = ++requestVersion
  loading.value = true; error.value = ''; progressError.value = ''
  try {
    const data = await courseDomainApi.getCourseStudy<Study>(id)
    if (version !== requestVersion) return
    study.value = data
    const availableSections = data.chapters.flatMap(ch => ch.sections)
    const requested = Number(route.query.sectionId)
    const requestedPoint = Number(route.query.knowledgePointId)
    activeId.value = availableSections.find(s => s.id === requested)?.id
      ?? availableSections.find(s => s.knowledgePointId === requestedPoint)?.id
      ?? availableSections.find(s => !s.completed)?.id
      ?? data.chapters[0]?.sections[0]?.id
      ?? null
  } catch (cause) { if (version === requestVersion) error.value = failure(cause) }
  finally { if (version === requestVersion) loading.value = false }
}
async function loadCourses() {
  loading.value = true; error.value = ''
  try {
    courses.value = await courseDomainApi.listCourses<Course[]>()
    const requested = Number(route.query.courseId)
    courseId.value = courses.value.find(c => c.id === requested)?.id ?? courses.value[0]?.id ?? null
    if (courseId.value) await loadCourse(courseId.value)
    else loading.value = false
  } catch (cause) { error.value = failure(cause); loading.value = false }
}
function chooseSection(section: StudySection) {
  shouldResetSectionScroll = activeId.value !== null && activeId.value !== section.id
  activeId.value = section.id; progressError.value = ''; autoReadNotice.value = ''
  rememberLearningContext({ courseId: courseId.value ?? undefined, sectionId: section.id, knowledgePointId: section.knowledgePointId, entity: section.graphEntity })
  void router.replace({ path: '/courses', query: { courseId: courseId.value, sectionId: section.id }, hash: '#section-' + section.id })
}
function chooseCourse() {
  if (courseId.value) {
    suppressedAutoReadIds.clear(); autoReadNotice.value = ''; requireDownwardScroll = false
    void router.replace({ path: '/courses', query: { courseId: courseId.value } })
    void loadCourse(courseId.value)
  }
}
async function persistCompleted(section: StudySection, completed: boolean, source: 'scroll' | 'manual') {
  const current = study.value
  if (!current || saving.value) return
  saving.value = true; progressError.value = ''
  if (source === 'manual') autoReadNotice.value = ''
  try {
    await courseDomainApi.updateSectionProgress(current.courseId, section.id, completed)
    section.completed = completed
    current.completedSections = current.chapters.flatMap(ch => ch.sections).filter(s => s.completed).length
    if (completed) {
      suppressedAutoReadIds.delete(section.id)
      autoReadNotice.value = source === 'scroll' ? '已滚动至页面底部，本节已自动标记为已读。' : ''
      window.dispatchEvent(new Event('learning:changed'))
    } else {
      suppressedAutoReadIds.add(section.id)
      autoReadNotice.value = ''
    }
    updateReadingScrollIndicators(getWindowScrollMetrics())
  } catch (cause) {
    if (source === 'scroll') suppressedAutoReadIds.add(section.id)
    progressError.value = failure(cause)
  } finally { saving.value = false }
}
async function markRead() {
  const section = active.value
  if (!section) return
  await persistCompleted(section, !section.completed, 'manual')
}
function getWindowScrollMetrics() {
  const doc = document.documentElement
  if (!doc) return null
  const viewportHeight = window.innerHeight || doc.clientHeight || 0
  const scrollHeight = doc.scrollHeight || 0
  const scrollTop = window.scrollY ?? window.pageYOffset ?? doc.scrollTop ?? 0
  return { viewportHeight, scrollHeight, scrollTop, maxScroll: Math.max(0, scrollHeight - viewportHeight) }
}
function computeSectionScrollPct(
  metrics: { viewportHeight: number; scrollHeight: number; scrollTop: number; maxScroll: number } | null,
) {
  if (!metrics || metrics.maxScroll <= 2) {
    return active.value?.completed ? 100 : 0
  }
  const articleEl = readingArticleRef.value
  const rect = articleEl && typeof articleEl.getBoundingClientRect === 'function'
    ? articleEl.getBoundingClientRect()
    : null
  if (rect && rect.height > 0) {
    const articleTop = metrics.scrollTop + rect.top
    // 切换小节时路由 hash 会对齐到距视口顶部 84px，将此处作为本节 0% 起点（留 4px 容差）
    const startScroll = Math.max(0, articleTop - 80)
    const span = metrics.maxScroll - startScroll
    if (span > 24) {
      return Math.min(100, Math.max(0, Math.round(((metrics.scrollTop - startScroll) / span) * 100)))
    }
  }
  return Math.min(100, Math.max(0, Math.round((metrics.scrollTop / metrics.maxScroll) * 100)))
}
function updateReadingScrollIndicators(metrics: { viewportHeight: number; scrollHeight: number; scrollTop: number; maxScroll: number } | null) {
  readingProgressPct.value = computeSectionScrollPct(metrics)
  const anchors = sectionAnchors.value
  if (!anchors.length) return
  if (lockedAnchorId && anchors.some((anchor) => anchor.id === lockedAnchorId)) {
    if (Date.now() < anchorJumpLockUntil) {
      activeAnchorId.value = lockedAnchorId
      return
    }
    const lockedEl = typeof document !== 'undefined' ? document.getElementById(lockedAnchorId) : null
    const atBottom = Boolean(metrics && metrics.scrollTop + metrics.viewportHeight >= metrics.scrollHeight - 24)
    if (atBottom && lockedEl && lockedEl.getBoundingClientRect().top > 160) {
      activeAnchorId.value = lockedAnchorId
      return
    }
    lockedAnchorId = null
  }
  let current = anchors[0].id
  for (const anchor of anchors) {
    const el = typeof document !== 'undefined' ? document.getElementById(anchor.id) : null
    if (!el || typeof el.getBoundingClientRect !== 'function') continue
    if (el.getBoundingClientRect().top <= 160) {
      current = anchor.id
    }
  }
  activeAnchorId.value = current
}
let tocScrollRafId: number | null = null
let tocScrollDir: 'left' | 'right' | null = null
let tocScrollTarget = 0
let lastTocPointerX: number | null = null

function syncTocScrollState() {
  const el = sectionTocRef.value
  if (!el) {
    tocCanScrollLeft.value = false
    tocCanScrollRight.value = false
    return
  }
  const items = el.querySelectorAll<HTMLElement>('.section-toc-item')
  const first = items[0]
  const last = items[items.length - 1]
  const rect = el.getBoundingClientRect()
  if (first && last && rect.width > 0) {
    tocCanScrollLeft.value = first.getBoundingClientRect().left < rect.left - 1
    tocCanScrollRight.value = last.getBoundingClientRect().right > rect.right + 1
    return
  }
  const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth)
  tocCanScrollLeft.value = el.scrollLeft > 2
  tocCanScrollRight.value = maxScroll > 2 && el.scrollLeft < maxScroll - 2
}

function stopTocAutoScroll() {
  if (tocScrollRafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(tocScrollRafId)
  }
  tocScrollRafId = null
  tocScrollDir = null
}

function startSmoothTocScroll(el: HTMLElement, targetScrollLeft: number, direction: 'left' | 'right') {
  const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth)
  const clampedTarget = Math.min(maxScroll, Math.max(0, Math.round(targetScrollLeft)))
  if (Math.abs(clampedTarget - el.scrollLeft) <= 2) return

  if (tocScrollRafId !== null && tocScrollDir === direction) {
    if (direction === 'right' && clampedTarget <= tocScrollTarget + 4) return
    if (direction === 'left' && clampedTarget >= tocScrollTarget - 4) return
  }

  stopTocAutoScroll()

  const reducedMotion = typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches

  if (reducedMotion || typeof window === 'undefined' || typeof window.requestAnimationFrame !== 'function') {
    el.scrollLeft = clampedTarget
    syncTocScrollState()
    return
  }

  const startScroll = el.scrollLeft
  const distance = clampedTarget - startScroll
  const durationMs = Math.min(300, Math.max(170, Math.round(Math.abs(distance) * 1.4)))
  const startTime = typeof performance !== 'undefined' ? performance.now() : Date.now()
  tocScrollDir = direction
  tocScrollTarget = clampedTarget

  const step = (now: number) => {
    const curEl = sectionTocRef.value
    if (!curEl || curEl !== el || !el.isConnected) {
      stopTocAutoScroll()
      return
    }
    const elapsed = Math.max(0, now - startTime)
    const t = Math.min(1, elapsed / durationMs)
    const eased = 1 - Math.pow(1 - t, 3)
    el.scrollLeft = startScroll + distance * eased
    syncTocScrollState()
    if (t < 1) {
      tocScrollRafId = window.requestAnimationFrame(step)
    } else {
      el.scrollLeft = clampedTarget
      stopTocAutoScroll()
      syncTocScrollState()
    }
  }

  tocScrollRafId = window.requestAnimationFrame(step)
}

function onTocMouseMove(event: MouseEvent) {
  const el = sectionTocRef.value
  if (!el) return
  if ('pointerType' in event && (event as PointerEvent).pointerType === 'touch') return

  const clientW = el.clientWidth
  const maxScroll = Math.max(0, el.scrollWidth - clientW)
  if (clientW <= 0 || maxScroll <= 2) {
    lastTocPointerX = event.clientX
    return
  }

  const rect = el.getBoundingClientRect()
  const curScroll = el.scrollLeft
  const pointerRelX = event.clientX - rect.left
  const prevX = lastTocPointerX
  lastTocPointerX = event.clientX
  const dx = prevX !== null ? event.clientX - prevX : 0
  const edgeZone = Math.min(76, Math.max(36, Math.round(clientW * 0.2)))

  const items = Array.from(el.querySelectorAll<HTMLElement>('.section-toc-item'))
  if (!items.length) return

  const boxes = items.map((item) => {
    const rawW = item.offsetWidth > 0 ? item.offsetWidth : item.getBoundingClientRect().width
    const rawL = item.offsetWidth > 0 ? item.offsetLeft : (item.getBoundingClientRect().left - rect.left + curScroll)
    return { left: rawL, right: rawL + rawW, width: rawW }
  })

  const hoveredBtn = event.target instanceof Element ? event.target.closest<HTMLElement>('.section-toc-item') : null
  const hoveredIdx = hoveredBtn ? items.indexOf(hoveredBtn) : -1

  // 1. 鼠标移向右侧边缘或悬停到右侧临边/被遮挡按钮：自动右滚使目标按钮完整露出，并将下一按钮露出一大部分
  if (curScroll < maxScroll - 2) {
    const hoveredNearRight = hoveredIdx >= 0 && boxes[hoveredIdx]!.right > curScroll + clientW - 26
    const inRightZone = pointerRelX >= clientW - edgeZone && dx >= -2
    if (hoveredNearRight || inRightZone) {
      let focusIdx = hoveredNearRight
        ? hoveredIdx
        : boxes.findIndex(b => b.right > curScroll + clientW - 26)
      if (focusIdx < 0) focusIdx = boxes.length - 1

      let desiredScroll = maxScroll
      if (focusIdx + 1 < boxes.length) {
        const nextBox = boxes[focusIdx + 1]!
        const revealNextPx = Math.min(nextBox.width, Math.max(Math.round(nextBox.width * 0.78), 54))
        const desiredRight = Math.max(boxes[focusIdx]!.right + 18, nextBox.left + revealNextPx)
        const candidate = Math.min(maxScroll, Math.ceil(desiredRight - clientW))
        desiredScroll = (focusIdx + 1 === boxes.length - 1 && maxScroll - candidate <= 28)
          ? maxScroll
          : candidate
      }

      if (desiredScroll > curScroll + 2) {
        startSmoothTocScroll(el, desiredScroll, 'right')
        return
      }
    }
  }

  // 2. 对称支持鼠标移向左侧边缘时回滚：露出目标按钮并预露上一个按钮一大部分
  if (curScroll > 2) {
    const hoveredNearLeft = hoveredIdx >= 0 && boxes[hoveredIdx]!.left < curScroll + 26
    const inLeftZone = pointerRelX <= edgeZone && dx <= 2
    if (hoveredNearLeft || inLeftZone) {
      let focusIdx = hoveredNearLeft ? hoveredIdx : -1
      if (focusIdx < 0) {
        for (let i = boxes.length - 1; i >= 0; i--) {
          if (boxes[i]!.left < curScroll + 26) {
            focusIdx = i
            break
          }
        }
      }
      if (focusIdx < 0) focusIdx = 0

      let desiredScroll = 0
      if (focusIdx - 1 >= 0) {
        const prevBox = boxes[focusIdx - 1]!
        const revealPrevPx = Math.min(prevBox.width, Math.max(Math.round(prevBox.width * 0.78), 54))
        const desiredLeft = Math.min(boxes[focusIdx]!.left - 18, prevBox.right - revealPrevPx)
        desiredScroll = (focusIdx - 1 === 0 && desiredLeft <= 48)
          ? 0
          : Math.max(0, Math.floor(desiredLeft))
      }

      if (desiredScroll < curScroll - 2) {
        startSmoothTocScroll(el, desiredScroll, 'left')
      }
    }
  }
}

function onTocMouseLeave() {
  lastTocPointerX = null
}

function onTocWheel(event: WheelEvent) {
  const el = sectionTocRef.value
  if (!el || el.scrollWidth <= el.clientWidth + 2) return
  if (Math.abs(event.deltaY) <= Math.abs(event.deltaX)) return
  const maxScroll = el.scrollWidth - el.clientWidth
  const next = Math.min(maxScroll, Math.max(0, el.scrollLeft + event.deltaY))
  if (Math.abs(next - el.scrollLeft) > 0.5) {
    event.preventDefault()
    stopTocAutoScroll()
    el.scrollLeft = next
    syncTocScrollState()
  }
}

function jumpToAnchor(id: string, event?: MouseEvent) {
  lockedAnchorId = id
  anchorJumpLockUntil = Date.now() + 800
  activeAnchorId.value = id
  const target = event?.currentTarget instanceof HTMLElement ? event.currentTarget : null
  target?.scrollIntoView?.({ behavior: 'smooth', inline: 'nearest', block: 'nearest' })
  const el = typeof document !== 'undefined' ? document.getElementById(id) : null
  el?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
}
function onPanelBookmarkChange(bookmarked: boolean) {
  sectionBookmarked.value = bookmarked
}
function onPanelNotesCountChange(count: number) {
  sectionNotesCount.value = count
}
function openSectionNotes() {
  void notesPanelRef.value?.openComposer()
}
async function toggleSectionBookmark() {
  if (!notesPanelRef.value || bookmarkSaving.value) return
  bookmarkSaving.value = true
  bookmarkNotice.value = ''
  try {
    const ok = await notesPanelRef.value.toggleBookmark()
    if (ok) {
      bookmarkNotice.value = sectionBookmarked.value
        ? '已收藏本节，可在“笔记与收藏”中随时回顾。'
        : '已取消本节收藏。'
    }
  } finally {
    bookmarkSaving.value = false
  }
}
function hideSelectionToolbar() {
  selectionToolbar.value.visible = false
}
function inspectTextSelection() {
  if (typeof window === 'undefined' || typeof window.getSelection !== 'function') return
  const sel = window.getSelection()
  if (!sel || sel.isCollapsed || !readingArticleRef.value) {
    hideSelectionToolbar()
    return
  }
  const text = sel.toString().trim()
  if (text.length < 2) {
    hideSelectionToolbar()
    return
  }
  const anchorInside = sel.anchorNode ? readingArticleRef.value.contains(sel.anchorNode) : false
  const focusInside = sel.focusNode ? readingArticleRef.value.contains(sel.focusNode) : false
  if (!anchorInside && !focusInside) {
    hideSelectionToolbar()
    return
  }
  if (!sel.rangeCount) return
  const rect = sel.getRangeAt(0).getBoundingClientRect()
  const vw = window.innerWidth || 1024
  selectionToolbar.value = {
    visible: true,
    text,
    top: Math.max(12, Math.round(rect.top - 48)),
    left: Math.min(Math.max(12, Math.round(rect.left + rect.width / 2 - 190)), Math.max(12, vw - 396)),
  }
}
function lookupSelectedInGraph() {
  const snippet = selectionToolbar.value.text.trim()
  if (!snippet) return
  clearNativeSelection()
  selectionGraphPopover.value = { open: true, entity: snippet }
}
function openFullGraphFromPopover(term: string) {
  selectionGraphPopover.value.open = false
  void router.push({
    path: '/knowledge',
    query: {
      entity: term,
      ...(courseId.value ? { courseId: String(courseId.value) } : {}),
    },
  })
}
function askTutorFromPopover(term: string) {
  const sec = active.value
  selectionGraphPopover.value.open = false
  void router.push({
    path: '/tutor',
    query: {
      ...(courseId.value ? { courseId: String(courseId.value) } : {}),
      ...(sec ? { sectionId: String(sec.id), knowledgePointId: String(sec.knowledgePointId) } : {}),
      entity: term,
      prompt: `请结合课程知识图谱讲解概念“${term}”及其在本节中的关联要点。`,
    },
  })
}
function clearNativeSelection() {
  hideSelectionToolbar()
  try {
    window.getSelection()?.removeAllRanges()
  } catch {
    // 忽略测试或受限环境选区清理失败
  }
}
function excerptToNote() {
  const snippet = selectionToolbar.value.text
  if (!snippet) return
  void notesPanelRef.value?.prefillExcerpt({ text: snippet, title: active.value?.title })
  clearNativeSelection()
}
function askSelectedInTutor() {
  const snippet = selectionToolbar.value.text
  const sec = active.value
  if (!snippet || !sec) return
  clearNativeSelection()
  void router.push({
    path: '/tutor',
    query: {
      ...(courseId.value ? { courseId: String(courseId.value) } : {}),
      sectionId: String(sec.id),
      knowledgePointId: String(sec.knowledgePointId),
      ...(sec.graphEntity ? { entity: sec.graphEntity } : {}),
      prompt: `请结合课程小节《${sec.title}》讲解以下内容：\n“${snippet}”`,
    },
  })
}
function feynmanSelected() {
  const snippet = selectionToolbar.value.text
  const sec = active.value
  if (!snippet || !sec) return
  clearNativeSelection()
  void router.push({
    path: '/tutor',
    query: {
      activity: 'feynman',
      ...(courseId.value ? { courseId: String(courseId.value) } : {}),
      sectionId: String(sec.id),
      knowledgePointId: String(sec.knowledgePointId),
      entity: sec.graphEntity || sec.knowledgePointName,
      prompt: snippet,
    },
  })
}
function evaluateWindowScrollRead() {
  const metrics = getWindowScrollMetrics()
  updateReadingScrollIndicators(metrics)
  const section = active.value
  if (!metrics || metrics.maxScroll <= 2 || loading.value || error.value || !section || saving.value) {
    if (metrics) lastScrollTop = metrics.scrollTop
    return
  }
  const isScrollingDown = metrics.scrollTop > lastScrollTop
  lastScrollTop = metrics.scrollTop
  if (requireDownwardScroll) {
    if (!isScrollingDown) return
    requireDownwardScroll = false
  }
  const atBottom = metrics.scrollTop + metrics.viewportHeight >= metrics.scrollHeight - 24
  if (!atBottom) {
    if (suppressedAutoReadIds.has(section.id) && metrics.scrollTop + metrics.viewportHeight < metrics.scrollHeight - 120) {
      suppressedAutoReadIds.delete(section.id)
    }
    return
  }
  if (!section.completed && !suppressedAutoReadIds.has(section.id)) {
    void persistCompleted(section, true, 'scroll')
  }
}
function onWindowWheel(event: WheelEvent) {
  lockedAnchorId = null
  anchorJumpLockUntil = 0
  if (event.deltaY <= 0) return
  const metrics = getWindowScrollMetrics()
  const section = active.value
  if (!metrics || metrics.maxScroll > 2 || metrics.scrollHeight <= 0 || loading.value || error.value || !section || saving.value) return
  if (!section.completed && !suppressedAutoReadIds.has(section.id)) {
    void persistCompleted(section, true, 'scroll')
  }
}
function onWindowScroll() {
  if (typeof window.requestAnimationFrame === 'function') {
    if (scrollRafId !== null) return
    let rafCompleted = false
    const handle = window.requestAnimationFrame(() => {
      rafCompleted = true
      scrollRafId = null
      evaluateWindowScrollRead()
    })
    if (!rafCompleted) scrollRafId = handle
    return
  }
  evaluateWindowScrollRead()
}
const outlineOpen = ref(typeof window === 'undefined' ? true : window.innerWidth > 760)
watch(activeId, (next, prev) => {
  autoReadNotice.value = ''
  bookmarkNotice.value = ''
  sectionBookmarked.value = false
  sectionNotesCount.value = 0
  hideSelectionToolbar()
  selectionGraphPopover.value.open = false
  lockedAnchorId = null
  anchorJumpLockUntil = 0
  activeAnchorId.value = 'anchor-objectives'
  lastTocPointerX = null
  stopTocAutoScroll()
  if (sectionTocRef.value) sectionTocRef.value.scrollLeft = 0
  const metrics = getWindowScrollMetrics()
  lastScrollTop = metrics?.scrollTop ?? 0
  // 不得仅凭 section.completed 强制写死 100%，切换小节后结合实际滚动位置重算真实阅读百分比
  readingProgressPct.value = prev !== null && next !== prev && (metrics?.maxScroll ?? 0) > 2
    ? 0
    : computeSectionScrollPct(metrics)
  requireDownwardScroll = prev !== null && next !== prev && (metrics?.scrollTop ?? 0) > 0
  if (typeof window !== 'undefined' && window.innerWidth <= 760) outlineOpen.value = false
})
watch(
  [activeId, () => study.value?.courseId, () => loading.value],
  () => {
    void nextTick(() => {
      if (shouldResetSectionScroll) {
        shouldResetSectionScroll = false
        const articleEl = readingArticleRef.value
        const rect = articleEl && typeof articleEl.getBoundingClientRect === 'function'
          ? articleEl.getBoundingClientRect()
          : null
        const metrics = getWindowScrollMetrics()
        if (
          rect
          && rect.height > 0
          && rect.top < 80
          && metrics
          && typeof window !== 'undefined'
          && !/jsdom/i.test(navigator.userAgent || '')
        ) {
          const targetY = Math.max(0, Math.round(metrics.scrollTop + rect.top - 84))
          try {
            window.scrollTo?.({ top: targetY, left: 0, behavior: 'instant' })
          } catch {
            window.scrollTo?.(0, targetY)
          }
          lastScrollTop = targetY
        }
      }
      updateReadingScrollIndicators(getWindowScrollMetrics())
    })
  },
  { flush: 'post' },
)
watch(
  readingArticleRef,
  (el) => {
    articleResizeObserver?.disconnect()
    articleResizeObserver = null
    if (el && typeof ResizeObserver === 'function') {
      articleResizeObserver = new ResizeObserver(() => {
        updateReadingScrollIndicators(getWindowScrollMetrics())
        syncTocScrollState()
      })
      articleResizeObserver.observe(el)
    }
    void nextTick(syncTocScrollState)
  },
  { flush: 'post' },
)
watch(
  sectionAnchors,
  () => {
    void nextTick(syncTocScrollState)
  },
  { flush: 'post' },
)
watch(() => route.query.courseId, value => { const next = Number(value); if (next > 0 && next !== courseId.value) { courseId.value = next; void loadCourse(next) } })
watch(() => route.query.sectionId, value => { const next = Number(value); if (sections.value.some(s => s.id === next)) activeId.value = next })
watch(() => route.query.knowledgePointId, value => {
  const nextKp = Number(value)
  if (nextKp > 0) {
    const match = sections.value.find(s => s.knowledgePointId === nextKp)
    if (match) activeId.value = match.id
  }
})
onMounted(() => {
  window.addEventListener('scroll', onWindowScroll, { passive: true })
  window.addEventListener('wheel', onWindowWheel, { passive: true })
  document.addEventListener('selectionchange', inspectTextSelection)
  void loadCourses()
})
onBeforeUnmount(() => {
  window.removeEventListener('scroll', onWindowScroll)
  window.removeEventListener('wheel', onWindowWheel)
  document.removeEventListener('selectionchange', inspectTextSelection)
  articleResizeObserver?.disconnect()
  articleResizeObserver = null
  stopTocAutoScroll()
  if (scrollRafId !== null && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(scrollRafId)
    scrollRafId = null
  }
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal title="课程学习" description="按章节阅读课件并衔接图谱与练习">
      <label class="course-picker">当前课程 <select v-model="courseId" aria-label="当前课程" :disabled="loading || saving" @change="chooseCourse"><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label>
    </SectionHeading>
    <div v-if="error" class="study-notice" role="alert">{{ error }} <button class="text-button" @click="loadCourses">重新加载</button></div>
    <SkeletonCrossfade
      :loading="loading && !study"
      :has-content="Boolean(study) || (!courses.length && !error && !loading)"
      :delay-ms="150"
      :min-display-ms="220"
      min-height="420px"
      label="正在加载课程与阅读进度…"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="reading" :delay-ms="0" :exiting="exiting" label="正在加载课程与阅读进度…" />
      </template>
      <div v-if="!courses.length && !error && !loading" class="study-empty">暂无可学习的课程。课程启用后会显示在这里。</div>
      <template v-else-if="study">
      <div v-if="isCourseRefreshing" class="async-boundary-bar" aria-hidden="true"></div>
      <section class="study-summary" :class="{ 'is-refreshing': isCourseRefreshing }" aria-label="课程阅读进度">
        <div><p class="eyebrow">{{ study.code }} · {{ study.term }}</p><h2>{{ study.name }}</h2><p>{{ study.description }}</p></div>
        <div class="study-progress" v-if="study.totalSections">
          <span>阅读进度 <strong>{{ study.completedSections }} / {{ study.totalSections }} 小节</strong></span>
          <progress :value="study.completedSections" :max="study.totalSections" aria-label="阅读完成进度"></progress>
          <span>{{ progress }}% 已完成</span>
        </div>
      </section>
      <FeedbackState v-if="!sections.length" empty empty-title="本课程的阅读内容正在准备中。" empty-text="可先查看课程知识关系。" empty-action-label="浏览知识图谱" @action="router.push({ path: '/knowledge', query: { courseId } })" />
      <div v-else class="study-layout" :class="{ 'is-refreshing': isCourseRefreshing }">
        <div class="study-rail">
          <details id="course-outline" class="study-outline" :open="outlineOpen" @toggle="outlineOpen = ($event.target as HTMLDetailsElement).open" aria-label="章节目录"><summary class="outline-heading"><h2>章节目录</h2><span>{{ sections.length }} 节</span></summary><div v-squash-track="{ itemSelector: '.outline-item', variant: 'nav-primary' }" v-floating-dock="{ itemSelector: '.outline-item', variant: 'menu', axis: 'y', maxScale: 1.045, maxLiftPx: 2, radiusPx: 118, maxMarginBonusPx: 3.5, maxTotalExpandPx: 12, maxCrossExpandPx: 10, singleRowScroll: false }" class="outline-track"><section v-for="(chapter, index) in study.chapters" :key="chapter.id"><h3>{{ String(index + 1).padStart(2, '0') }} {{ chapter.name }}</h3><p>{{ chapter.description }}</p><button v-for="section in chapter.sections" :key="section.id" class="outline-item" :class="{ active: active?.id === section.id }" :aria-current="active?.id === section.id ? 'page' : undefined" :aria-controls="'section-' + section.id" @click="chooseSection(section)"><span class="outline-status" aria-hidden="true">{{ section.completed ? '✓' : '○' }}</span><span class="dock-label">{{ section.title }}<small>{{ section.completed ? '已完成阅读' : section.knowledgePointName }}</small></span></button></section></div></details>
          <LearningNotesPanel v-if="active" ref="notesPanelRef" :section-id="active.id" :knowledge-point-id="active.knowledgePointId" :knowledge-point-name="active.knowledgePointName" :section-title="active.title" start-collapsed @bookmark-change="onPanelBookmarkChange" @notes-count-change="onPanelNotesCountChange" />
        </div>
        <article v-if="active" ref="readingArticleRef" :id="'section-' + active.id" class="study-reading reading-flow" :aria-labelledby="'section-title-' + active.id" @mouseup="inspectTextSelection">
          <div class="reading-progress-bar no-print" role="progressbar" aria-label="当前小节阅读滚动进度" :aria-valuenow="readingProgressPct" aria-valuemin="0" aria-valuemax="100" data-testid="reading-progress-bar">
            <span class="reading-progress-track"><i class="reading-progress-fill" :style="{ width: readingProgressPct + '%' }"></i></span>
            <small class="reading-progress-text">本节阅读 {{ readingProgressPct }}%</small>
          </div>
          <div class="reading-section-header">
            <div>
              <p class="eyebrow">小节 {{ position + 1 }} / {{ sections.length }} · {{ active.knowledgePointName }}</p>
              <h2 :id="'section-title-' + active.id">{{ active.title }}</h2>
            </div>
          </div>
          <div
            v-if="sectionAnchors.length > 1"
            class="section-toc-shell no-print"
            :class="{ 'has-scroll-left': tocCanScrollLeft, 'has-scroll-right': tocCanScrollRight }"
          >
            <span
              v-if="tocCanScrollLeft"
              class="section-toc-cue is-left"
              aria-hidden="true"
              data-testid="section-toc-cue-left"
            >
              <ChevronLeft :size="14" />
            </span>
            <nav
              ref="sectionTocRef"
              v-squash-track="{ itemSelector: '.section-toc-item', variant: 'accent-soft-bordered' }"
              v-floating-dock="{ itemSelector: '.section-toc-item', variant: 'pill' }"
              class="section-toc"
              aria-label="本节段落目录"
              data-testid="section-toc"
              @mousemove="onTocMouseMove"
              @mouseleave="onTocMouseLeave"
              @scroll="syncTocScrollState"
              @wheel="onTocWheel"
            >
              <button
                v-for="anchor in sectionAnchors"
                :key="anchor.id"
                type="button"
                class="section-toc-item"
                :class="{ active: activeAnchorId === anchor.id }"
                @focusin="($event.currentTarget as HTMLElement)?.scrollIntoView?.({ inline: 'nearest', block: 'nearest' })"
                @click="jumpToAnchor(anchor.id, $event)"
              >
                <span class="dock-label">{{ anchor.label }}</span>
              </button>
            </nav>
            <span
              v-if="tocCanScrollRight"
              class="section-toc-cue is-right"
              aria-hidden="true"
              data-testid="section-toc-cue-right"
            >
              <ChevronRight :size="14" />
            </span>
          </div>
          <section id="anchor-objectives" class="study-objectives"><h3>本节学习目标</h3><ul><li v-for="objective in active.objectives" :key="objective">{{ objective }}</li></ul></section>
          <section v-for="(block, blockIdx) in active.content" :id="'anchor-block-' + blockIdx" :key="block.heading" class="reading-block"><h3>{{ block.heading }}</h3><MarkdownContent v-for="paragraph in block.paragraphs" :key="paragraph" :content="paragraph" /></section>
           <section v-if="active.resources.length" id="anchor-resources" class="study-resources"><h3>延伸阅读</h3><div v-for="resource in active.resources" :key="resource.url"><a v-if="safeUrl(resource.url)" :href="safeUrl(resource.url)" target="_blank" rel="noopener noreferrer">{{ resource.title }} ↗</a><strong v-else>{{ resource.title }}</strong><p>{{ resource.description }}</p></div></section>
           <CourseInlineQuizCard
             :knowledge-point-id="active.knowledgePointId"
             :knowledge-point-name="active.knowledgePointName"
             :has-next-section="position < sections.length - 1"
             @next-section="sections[position + 1] && chooseSection(sections[position + 1]!)"
           />
           <footer class="study-footer"><div><p>滚动至页面底部自动标记本节已读；阅读记录与练习掌握度分别统计。</p><span v-if="autoReadNotice" class="auto-read-status" role="status">{{ autoReadNotice }}</span></div><div class="section-paging"><button class="text-button" :disabled="position <= 0" @click="sections[position - 1] && chooseSection(sections[position - 1]!)">上一节</button><button class="text-button" :disabled="position >= sections.length - 1" @click="sections[position + 1] && chooseSection(sections[position + 1]!)">下一节 →</button></div></footer>
        </article>
        <aside
          v-if="active"
          class="study-floating-actions no-print"
          aria-label="本节快捷学习操作"
          data-testid="course-floating-actions"
        >
          <div class="study-floating-group">
            <p class="eyebrow study-floating-title">学习操作</p>
            <div class="study-floating-buttons">
              <button
                type="button"
                class="button button-outline study-floating-action-btn study-floating-read-btn"
                :disabled="saving"
                data-testid="course-section-mark-read"
                @click="markRead"
              >
                {{ saving ? '正在保存…' : active.completed ? '✓ 已读 · 撤销标记' : '标记本节已读' }}
              </button>
              <button
                type="button"
                class="section-bookmark-btn study-floating-action-btn"
                :class="{ active: sectionBookmarked }"
                :disabled="bookmarkSaving"
                :aria-pressed="sectionBookmarked"
                :aria-label="sectionBookmarked ? '取消收藏当前小节' : '收藏当前小节'"
                data-testid="course-section-bookmark"
                @click="toggleSectionBookmark"
              >
                <Bookmark :size="15" :fill="sectionBookmarked ? 'currentColor' : 'none'" aria-hidden="true" />
                <span>{{ sectionBookmarked ? '已收藏本节' : '收藏本节' }}</span>
              </button>
              <button
                type="button"
                class="section-bookmark-btn study-floating-action-btn"
                aria-label="展开当前小节笔记并写笔记"
                data-testid="course-section-note"
                @click="openSectionNotes"
              >
                <Pencil :size="15" aria-hidden="true" />
                <span>{{ sectionNotesCount ? `记笔记 (${sectionNotesCount})` : '记笔记' }}</span>
              </button>
              <button
                type="button"
                class="section-bookmark-btn study-floating-action-btn"
                data-testid="course-section-micro-lesson"
                @click="router.push({ path: '/micro-lessons', query: { ...(courseId ? { courseId: String(courseId) } : {}), sectionId: String(active.id) } })"
              >
                <GraduationCap :size="15" aria-hidden="true" />
                <span>查看证据微课</span>
              </button>
            </div>
            <p v-if="bookmarkNotice" class="bookmark-feedback-status" role="status" data-testid="course-bookmark-notice">{{ bookmarkNotice }}</p>
            <p v-if="progressError" class="study-floating-error" role="alert">{{ progressError }}</p>
          </div>
          <LearningContextActions
            class="study-floating-context"
            :context="{ courseId: courseId ?? undefined, sectionId: active.id, knowledgePointId: active.knowledgePointId, entity: active.graphEntity }"
          />
        </aside>
      </div>
      </template>
    </SkeletonCrossfade>
    <Teleport to="body">
      <div
        v-if="selectionToolbar.visible"
        class="floating-selection-toolbar no-print"
        data-testid="course-selection-toolbar"
        role="toolbar"
        aria-label="选中文本快捷学习操作"
        :style="{ top: selectionToolbar.top + 'px', left: selectionToolbar.left + 'px' }"
        @mousedown.prevent
      >
        <button type="button" class="selection-tool-btn" data-testid="selection-to-graph" @click="lookupSelectedInGraph"><Network :size="14" /><span>查图谱证据</span></button>
        <button type="button" class="selection-tool-btn" data-testid="selection-to-note" @click="excerptToNote"><BookmarkPlus :size="14" /><span>摘录到笔记</span></button>
        <button type="button" class="selection-tool-btn" data-testid="selection-to-tutor" @click="askSelectedInTutor"><MessageSquarePlus :size="14" /><span>问 AI 助教</span></button>
        <button type="button" class="selection-tool-btn" data-testid="selection-to-feynman" @click="feynmanSelected"><GraduationCap :size="14" /><span>费曼试讲</span></button>
      </div>
    </Teleport>
    <CourseSelectionGraphPopover
      :open="selectionGraphPopover.open"
      :entity="selectionGraphPopover.entity"
      @close="selectionGraphPopover.open = false"
      @open-graph="openFullGraphFromPopover"
      @ask-tutor="askTutorFromPopover"
    />
  </div>
</template>

<style scoped>
.reading-progress-bar{position:sticky;top:calc(var(--topbar-height) + 4px);z-index:6;display:flex;align-items:center;gap:12px;padding:6px 12px;margin:-8px 0 16px;background:color-mix(in srgb,var(--surface) 92%,transparent);border:1px solid var(--border-soft);border-radius:var(--radius-sm);backdrop-filter:blur(6px)}
.reading-progress-track{flex:1;height:5px;overflow:hidden;border-radius:var(--radius-pill);background:var(--surface-tint)}
.reading-progress-fill{display:block;height:100%;background:var(--accent);border-radius:inherit;transition:width 140ms ease}
.reading-progress-text{color:var(--text-subtle);font-size:var(--fs-caption);font-variant-numeric:tabular-nums;white-space:nowrap}
.section-toc-shell{position:relative;width:calc(100% + 32px);max-width:none;margin:-12px -16px 12px}
.section-toc,.section-toc.dock-track[data-dock-variant="pill"][data-dock-layout="row"]{display:flex;flex-wrap:nowrap;gap:5px;width:100%;max-width:100%;padding:12px 16px 8px;margin:0;overflow-x:auto;scrollbar-width:none}
.section-toc-shell.has-scroll-left:not(.has-scroll-right) .section-toc{mask-image:linear-gradient(to right,transparent,var(--text) 24px)}
.section-toc-shell.has-scroll-right:not(.has-scroll-left) .section-toc{mask-image:linear-gradient(to left,transparent,var(--text) 24px)}
.section-toc-shell.has-scroll-left.has-scroll-right .section-toc{mask-image:linear-gradient(to right,transparent,var(--text) 24px,var(--text) calc(100% - 24px),transparent)}
.section-toc-cue{position:absolute;top:50%;z-index:18;width:22px;height:22px;transform:translateY(-44%);display:grid;place-items:center;border:1px solid var(--border-soft);border-radius:var(--radius-pill);background:color-mix(in srgb,var(--surface) 90%,transparent);color:var(--text-subtle);box-shadow:var(--shadow-xs);pointer-events:none}
.section-toc-cue.is-left{left:4px}
.section-toc-cue.is-right{right:4px}
.section-toc-item{padding:4px 11px;border:1px solid var(--border-soft);border-radius:var(--radius-pill);background:var(--surface-soft);color:var(--text-muted);font-size:var(--fs-caption);cursor:pointer;transition:color var(--motion),border-color var(--motion),background var(--motion)}
.section-toc-item:hover,.section-toc-item.active{color:var(--dock-selected-text);background:var(--dock-selected-bg);border-color:var(--dock-selected-border);font-weight:600}
.floating-selection-toolbar{position:fixed;z-index:var(--z-floating);display:inline-flex;align-items:center;flex-wrap:wrap;gap:4px;max-width:calc(100vw - 24px);padding:4px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-sm);box-shadow:var(--shadow-md)}
.selection-tool-btn{display:inline-flex;align-items:center;gap:6px;padding:6px 12px;border:0;border-radius:var(--radius-xs);background:transparent;color:var(--text);font-size:var(--fs-caption);font-weight:600;cursor:pointer;white-space:nowrap}
.selection-tool-btn:hover{color:var(--accent-strong);background:var(--accent-soft)}
.reading-section-header{display:flex;align-items:flex-start;justify-content:space-between;flex-wrap:wrap;gap:12px 16px;margin-bottom:16px}
.reading-section-header>div:first-child{min-width:0;flex:1 1 240px}
.reading-section-header .eyebrow{font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.reading-section-header h2{margin:0;font-size:var(--fs-display-lg);line-height:1.35;overflow-wrap:anywhere}
.section-bookmark-btn{display:inline-flex;align-items:center;gap:6px;min-height:34px;padding:6px 12px;border:1px solid var(--border-default);border-radius:var(--radius-sm);background:var(--surface-soft);color:var(--text-muted);font-size:var(--fs-small);font-weight:600;font-variant-numeric:tabular-nums;cursor:pointer;white-space:nowrap;transition:color var(--motion),border-color var(--motion),background var(--motion)}
.section-bookmark-btn:hover:not(:disabled),.section-bookmark-btn.active{color:var(--accent-strong);border-color:var(--border-focus);background:var(--accent-soft)}
.section-bookmark-btn:disabled{opacity:.6;cursor:not-allowed}
.bookmark-feedback-status{margin:2px 0 0;color:var(--accent-strong);font-size:var(--fs-caption);font-weight:600;line-height:1.45}
.study-floating-error{margin:2px 0 0;color:var(--danger);font-size:var(--fs-caption);line-height:1.45}
.study-floating-actions{display:grid;gap:12px;min-width:0;padding:14px;background:color-mix(in srgb,var(--surface) 94%,transparent);border:1px solid var(--border-default);border-radius:var(--card-radius);box-shadow:var(--shadow-sm);backdrop-filter:blur(8px);transition:border-color var(--motion),box-shadow var(--motion)}
.study-floating-group{display:grid;gap:8px;min-width:0}
.study-floating-title{margin:0}
.study-floating-buttons{display:grid;gap:8px;min-width:0}
.study-floating-action-btn{width:100%;justify-content:flex-start}
.study-floating-read-btn{justify-content:center}
.study-floating-context{margin-top:0;padding:12px;border-radius:var(--radius-sm)}
.study-floating-context :deep(.context-breadcrumbs){gap:6px}
.study-floating-context :deep(.context-links){flex-direction:column;align-items:stretch;gap:6px}
.study-floating-context :deep(.context-action){width:100%;justify-content:flex-start}
.course-picker{display:grid;gap:6px;color:var(--text-muted);font-size:var(--fs-caption);min-width:0}
.study-summary{display:flex;align-items:center;justify-content:space-between;gap:24px;padding:16px 24px;border-radius:var(--radius-md);background:var(--surface-tint);font-variant-numeric:tabular-nums}
.study-summary>div:first-child{min-width:0}
.study-summary h2,.outline-heading h2{margin:0;font-size:var(--fs-title-sm);overflow-wrap:anywhere}
.study-summary p:not(.eyebrow){margin:4px 0 0;color:var(--text-muted);font-size:var(--fs-small);overflow-wrap:anywhere}
.study-progress{display:grid;gap:6px;min-width:min(100%,180px);color:var(--text-muted);font-size:var(--fs-caption);font-variant-numeric:tabular-nums}
.study-progress strong{color:var(--text);margin-left:8px}
.study-progress progress{width:100%;height:6px;appearance:none;border:0;border-radius:var(--radius-pill);background:var(--border-default)}
.study-progress progress::-webkit-progress-bar{background:var(--border-default);border-radius:inherit}
.study-progress progress::-webkit-progress-value{background:var(--accent);border-radius:inherit}
.study-progress progress::-moz-progress-bar{background:var(--accent);border-radius:inherit}
.study-layout{display:grid;grid-template-columns:minmax(214px,254px) minmax(0,1fr);align-items:start;gap:20px}
.study-rail{display:grid;gap:16px;min-width:0}
.study-outline,.study-reading{min-width:0;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--card-radius);box-shadow:var(--shadow-xs)}
.study-outline{padding:var(--card-padding)}
.study-outline summary{display:flex;list-style:none;cursor:pointer}
.study-outline summary::-webkit-details-marker{display:none}
.outline-heading{width:100%;display:flex;align-items:baseline;justify-content:space-between;gap:8px;padding-bottom:12px;border-bottom:1px solid var(--border-soft)}
.outline-heading span,.study-outline section>p{color:var(--text-muted);font-size:var(--fs-caption)}
.outline-heading span{font-variant-numeric:tabular-nums}
.study-outline h3{margin:16px 0 4px;font-size:var(--fs-small);font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.study-outline section>p{margin:0 0 8px}
.outline-track{padding:6px 8px;margin:-6px -8px}
.outline-item{display:flex;align-items:flex-start;gap:8px;width:100%;padding:7px;text-align:left;border:1px solid transparent;background:transparent;border-radius:var(--radius-sm);font-size:var(--fs-small);cursor:pointer;transition:color var(--motion),border-color var(--motion),background-color var(--motion)}
.outline-item>span:last-child{min-width:0;overflow-wrap:anywhere}
.outline-item.active{color:var(--dock-selected-text);background:var(--dock-selected-bg);border-color:var(--dock-selected-border);box-shadow:var(--dock-selected-ring)}
.outline-item.active .outline-status{color:var(--dock-selected-text)}
.outline-item small,.outline-status{font-size:var(--fs-caption);color:var(--text-muted)}
.outline-item small{display:block;margin-top:2px}
.outline-status{flex:0 0 16px;color:var(--accent);text-align:center}
.study-reading{padding:24px clamp(20px,2vw,28px);font-size:var(--fs-reading);line-height:1.7}
.study-reading.reading-flow{max-width:var(--reading-width)}
.study-reading>h2{margin:0 0 20px;font-size:var(--fs-display-lg);line-height:1.35;overflow-wrap:anywhere}
.study-reading h3{margin:0 0 8px;font-size:var(--fs-title-sm);line-height:1.55;overflow-wrap:anywhere}
.study-objectives,.reading-block,.study-resources{max-width:var(--reading-width);min-width:0;font-size:var(--fs-reading);line-height:1.7;overflow-wrap:anywhere}
.study-objectives{padding:16px;background:var(--surface-soft);border-left:2px solid var(--border-focus);border-radius:0 var(--radius-sm) var(--radius-sm) 0}
.study-objectives ul{margin:0;padding-left:20px}
.reading-block,.study-resources{margin-top:24px}
.reading-block p,.study-resources p{margin:0 0 12px;overflow-wrap:anywhere}
.study-resources{padding-top:16px;border-top:1px solid var(--border-soft)}
.study-resources a{color:var(--accent-strong);font-weight:600;overflow-wrap:anywhere}
.study-resources p{color:var(--text-muted);font-size:var(--fs-small)}
.study-footer,.section-paging{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:16px}
.study-footer{margin-top:20px;padding-top:16px;border-top:1px solid var(--border-soft)}
.study-footer p{margin:0;color:var(--text-muted);font-size:var(--fs-caption)}
.auto-read-status{display:block;margin-top:6px;color:var(--accent-strong);font-size:var(--fs-caption);font-weight:600}
.study-notice,.study-empty{padding:var(--card-padding);border-radius:var(--card-radius)}
.study-notice{color:var(--danger);background:var(--danger-soft)}
.study-empty{color:var(--text-muted);text-align:center;background:var(--surface);border:1px solid var(--border-default);box-shadow:var(--shadow-xs)}
@media(min-width:901px){
  .study-rail{position:sticky;top:calc(var(--topbar-height) + 16px);max-height:calc(100dvh - var(--topbar-height) - 32px);overflow-y:auto;overscroll-behavior:contain;padding-right:2px}
  .study-outline{max-height:none;overflow:visible}
  .study-outline summary{cursor:default;pointer-events:none}
}
@media(min-width:901px) and (max-width:1119px){
  .study-rail{grid-row:1 / span 2}
  .study-floating-actions{grid-column:2}
  .study-floating-buttons{display:flex;flex-wrap:wrap}
  .study-floating-action-btn{width:auto}
  .study-floating-context :deep(.context-links){flex-direction:row;flex-wrap:wrap}
  .study-floating-context :deep(.context-action){width:auto}
}
@media(min-width:1181px){
  .study-layout{grid-template-columns:190px minmax(0,1fr) 188px;gap:14px}
  .study-reading{padding:24px 22px}
  .study-floating-actions{position:sticky;top:calc(var(--topbar-height) + 16px);max-height:calc(100dvh - var(--topbar-height) - 32px);overflow-y:auto;overscroll-behavior:contain}
}
@media(min-width:1360px){
  .study-layout{grid-template-columns:192px minmax(0,1fr) 188px;gap:14px}
  .study-reading.reading-flow{width:100%;max-width:var(--reading-width)}
}
@media(min-width:1500px){
  .study-layout{grid-template-columns:minmax(212px,226px) minmax(0,1fr) minmax(204px,216px);gap:18px}
  .study-reading{padding:24px 32px}
}
@media(max-width:900px){
  .study-layout{grid-template-columns:1fr}
  .study-floating-buttons{display:flex;flex-wrap:wrap}
  .study-floating-action-btn{width:auto}
  .study-floating-context :deep(.context-links){flex-direction:row;flex-wrap:wrap}
  .study-floating-context :deep(.context-action){width:auto}
  .study-summary{align-items:flex-start;flex-direction:column}
  .study-outline{max-height:none}
  .study-reading{padding:20px 16px}
  .section-toc-shell{width:calc(100% + 32px);margin:-12px -16px 12px}
  .section-toc,.section-toc.dock-track[data-dock-variant="pill"][data-dock-layout="row"]{width:100%;padding:12px 16px 8px;margin:0}
}
@media(max-width:620px){
  .study-summary,.study-reading{padding:var(--card-padding)}
  .section-toc-shell{width:calc(100% + 40px);margin:-12px -20px 12px}
  .section-toc,.section-toc.dock-track[data-dock-variant="pill"][data-dock-layout="row"]{width:100%;padding:12px 20px 8px;margin:0}
  .study-summary{gap:16px}
  .reading-section-header h2,.study-reading>h2{font-size:var(--fs-display)}
}
@media(prefers-reduced-motion:reduce){
  .study-floating-actions,.section-bookmark-btn,.reading-progress-fill{transition:none}
}
</style>
