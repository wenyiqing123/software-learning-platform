<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ArrowUpRight, Bookmark, BookmarkX, BookOpen, Check, CheckSquare, ChevronLeft, ChevronRight, Copy, Download, Eye, FileText, Layers, List, Network, Pencil, Printer, RotateCcw, Save, Search, Trash2, X } from '@lucide/vue'
import { RouterLink, useRoute } from 'vue-router'
import { apiError, type LearningBookmarkItem, type LearningNote, type NoteCoverageAuditResult } from '../api/client'
import { studentTaskApi } from '../api/domainServices'
import * as notesApi from '../api/notes'
import { buildNotesMarkdown, triggerMarkdownDownload } from '../domain/studyExport'
import { parseNoteTags } from '../domain/noteTags'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import CycleExpandCards from '../components/CycleExpandCards.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import SectionHeading from '../components/SectionHeading.vue'
import SpringModal from '../components/SpringModal.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import { useDeckViewMode } from '../composables/useDeckViewMode'
import { useHorizontalHoverScroll } from '../composables/useHorizontalHoverScroll'
import { useUnsavedChanges } from '../composables/useUnsavedChanges'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

const route = useRoute()
const notes = ref<LearningNote[]>([])
const bookmarks = ref<LearningBookmarkItem[]>([])
const loading = ref(true)
const hasLoadedOnce = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const keyword = ref('')
const activeTag = ref('')
const activeTab = ref<'notes' | 'bookmarks'>(route.query.tab === 'bookmarks' ? 'bookmarks' : 'notes')
const { viewMode } = useDeckViewMode('slp-view-mode-notes-hub', 'list')
const restoreDeckAfterEdit = ref(false)
const editingNoteId = ref<number | null>(null)
const confirmDeleteNote = ref<LearningNote | null>(null)
const viewingNote = ref<LearningNote | null>(null)
const copiedNoteId = ref<number | null>(null)
const auditByNoteId = ref<Record<number, NoteCoverageAuditResult>>({})
const auditBusyId = ref<number | null>(null)
const flashcardQueuedIds = ref<Record<number, boolean>>({})

async function runCoverageAudit(note: LearningNote) {
  if (auditBusyId.value !== null) return
  auditBusyId.value = note.id
  error.value = ''
  try {
    const res = await notesApi.auditNoteCoverage(note.id)
    auditByNoteId.value = { ...auditByNoteId.value, [note.id]: res }
  } catch (cause) {
    error.value = apiError(cause, '笔记图谱覆盖度体检暂不可用，请稍后重试。')
  } finally {
    auditBusyId.value = null
  }
}

async function queueNoteFlashcard(knowledgePointId?: number | null) {
  if (!knowledgePointId || flashcardQueuedIds.value[knowledgePointId]) return
  try {
    await studentTaskApi.queueFlashcardPoint(knowledgePointId)
    flashcardQueuedIds.value = { ...flashcardQueuedIds.value, [knowledgePointId]: true }
    notice.value = '已将该知识点加入记忆闪卡队列。'
  } catch (cause) {
    error.value = apiError(cause, '加入闪卡队列失败，请稍后重试。')
  }
}

function buildTutorGapQuery(audit: NoteCoverageAuditResult) {
  const missingLabels = audit.missingPoints.slice(0, 3).map(p => p.label).join('；')
  const prompt = missingLabels
    ? `我在复习「${audit.conceptName}」笔记时漏记了：${missingLabels}，请帮我补齐这些关联并举例说明。`
    : `请帮我深度拓展「${audit.conceptName}」的核心联系。`
  return { path: '/tutor', query: { prompt } }
}
const isPrinting = ref(false)
const NOTES_PAGE_SIZE = 9
const NOTE_PREVIEW_CHAR_LIMIT = 160
const NOTE_PREVIEW_LINE_LIMIT = 6
const notesPage = ref(1)
const bookmarksPage = ref(1)
const editDraft = reactive({ title: '', content: '', tags: '' })
let editBaseline: { title: string; content: string; tags: string } | null = null
let notesLoadSeq = 0
let lastAppliedNoteQuery = ''
let copyResetTimer: ReturnType<typeof setTimeout> | null = null

type StageTransitionMode = 'swap' | 'filter'
const stageTransitionPhase = ref<'idle' | 'a' | 'b'>('idle')
const stageTransitionMode = ref<StageTransitionMode>('swap')
const stageTransitionDir = ref<1 | -1>(1)
let stageTransitionToggle: 'a' | 'b' = 'b'
let stageTransitionTimer: ReturnType<typeof setTimeout> | null = null
let lastKeywordNotesSig = ''
let lastKeywordBookmarksSig = ''

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function clearStageTransition() {
  if (stageTransitionTimer) {
    clearTimeout(stageTransitionTimer)
    stageTransitionTimer = null
  }
  stageTransitionPhase.value = 'idle'
}

function triggerStageTransition(mode: StageTransitionMode, dir: 1 | -1 = 1) {
  if (!hasLoadedOnce.value || isPrinting.value || prefersReducedMotion()) {
    clearStageTransition()
    return
  }
  stageTransitionToggle = stageTransitionToggle === 'a' ? 'b' : 'a'
  stageTransitionMode.value = mode
  stageTransitionDir.value = dir
  stageTransitionPhase.value = stageTransitionToggle
  if (stageTransitionTimer) clearTimeout(stageTransitionTimer)
  const settleMs = mode === 'swap' ? 500 : 220
  stageTransitionTimer = setTimeout(() => {
    stageTransitionPhase.value = 'idle'
    stageTransitionTimer = null
  }, settleMs)
}

const stageTransitionClasses = computed(() => {
  if (stageTransitionPhase.value === 'idle') return {}
  if (stageTransitionMode.value === 'filter') {
    return {
      'is-notes-filter-a': stageTransitionPhase.value === 'a',
      'is-notes-filter-b': stageTransitionPhase.value === 'b',
    }
  }
  return {
    'is-notes-swap-a': stageTransitionPhase.value === 'a',
    'is-notes-swap-b': stageTransitionPhase.value === 'b',
  }
})

const stageTransitionStyle = computed<Record<string, string> | undefined>(() => (
  stageTransitionPhase.value === 'idle'
    ? undefined
    : { '--notes-swap-dir': String(stageTransitionDir.value) }
))

function cardStaggerStyle(index: number): Record<string, string> | undefined {
  if (stageTransitionPhase.value === 'idle' || stageTransitionMode.value !== 'swap') return undefined
  return { '--note-stagger': `${Math.min(index * 32, 160)}ms` }
}

const isEditDirty = computed(() =>
  editingNoteId.value !== null
  && editBaseline !== null
  && (editDraft.title !== editBaseline.title || editDraft.content !== editBaseline.content || editDraft.tags !== editBaseline.tags),
)
useUnsavedChanges(isEditDirty, { message: '当前正在编辑的笔记尚未保存，确定要离开吗？' })

const tagBarRef = ref<HTMLElement | null>(null)
const {
  canScrollLeft: tagCanScrollLeft,
  canScrollRight: tagCanScrollRight,
  syncScrollState: syncTagBarScrollState,
  onMouseMove: onTagBarMouseMove,
  onMouseLeave: onTagBarMouseLeave,
  onWheel: onTagBarWheel,
} = useHorizontalHoverScroll(tagBarRef, { itemSelector: '.notes-tag-pill' })

const allTags = computed(() => {
  const counts = new Map<string, number>()
  for (const item of notes.value) {
    for (const tag of item.tags || []) {
      const normalized = tag.trim()
      if (!normalized) continue
      counts.set(normalized, (counts.get(normalized) || 0) + 1)
    }
  }
  return Array.from(counts.entries())
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
    .map(([tag, count]) => ({ tag, count }))
})

const filteredNotes = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  const selectedTag = activeTag.value
  return notes.value.filter((item) => {
    if (selectedTag && !(item.tags || []).includes(selectedTag)) return false
    if (!q) return true
    return (
      (item.title || '').toLowerCase().includes(q)
      || item.content.toLowerCase().includes(q)
      || (item.tags || []).some((tag) => tag.toLowerCase().includes(q))
    )
  })
})

const filteredBookmarks = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  if (!q) return bookmarks.value
  return bookmarks.value.filter((item) =>
    item.title.toLowerCase().includes(q)
    || (item.courseName || '').toLowerCase().includes(q)
    || (item.knowledgePointName || '').toLowerCase().includes(q),
  )
})

const totalNotePages = computed(() => Math.max(1, Math.ceil(filteredNotes.value.length / NOTES_PAGE_SIZE)))
const totalBookmarkPages = computed(() => Math.max(1, Math.ceil(filteredBookmarks.value.length / NOTES_PAGE_SIZE)))

const pagedNotes = computed(() => {
  const safePage = Math.min(Math.max(1, notesPage.value), totalNotePages.value)
  const start = (safePage - 1) * NOTES_PAGE_SIZE
  return filteredNotes.value.slice(start, start + NOTES_PAGE_SIZE)
})

const pagedBookmarks = computed(() => {
  const safePage = Math.min(Math.max(1, bookmarksPage.value), totalBookmarkPages.value)
  const start = (safePage - 1) * NOTES_PAGE_SIZE
  return filteredBookmarks.value.slice(start, start + NOTES_PAGE_SIZE)
})

const filteredNotesSignature = computed(() => filteredNotes.value.map((item) => item.id).join(','))
const filteredBookmarksSignature = computed(() => filteredBookmarks.value.map((item) => `${item.targetType}:${item.targetId}`).join(','))
const notesDeckResetKey = computed(() => `${activeTag.value}::${keyword.value.trim()}`)
const bookmarksDeckResetKey = computed(() => keyword.value.trim())

watch(activeTag, (nextTag, prevTag) => {
  notesPage.value = 1
  bookmarksPage.value = 1
  lastKeywordNotesSig = filteredNotesSignature.value
  const tagOrder = ['', ...allTags.value.map((item) => item.tag)]
  const prevIdx = tagOrder.indexOf(prevTag)
  const nextIdx = tagOrder.indexOf(nextTag)
  const dir: 1 | -1 = prevIdx === -1 || nextIdx === -1 ? 1 : (nextIdx >= prevIdx ? 1 : -1)
  triggerStageTransition('swap', dir)
  void nextTick(() => {
    const activePill = tagBarRef.value?.querySelector<HTMLElement>('.notes-tag-pill.active')
    activePill?.scrollIntoView?.({ inline: 'nearest', block: 'nearest' })
    syncTagBarScrollState()
  })
})

watch(keyword, () => {
  notesPage.value = 1
  bookmarksPage.value = 1
  const nextSig = activeTab.value === 'notes' ? filteredNotesSignature.value : filteredBookmarksSignature.value
  const prevSig = activeTab.value === 'notes' ? lastKeywordNotesSig : lastKeywordBookmarksSig
  lastKeywordNotesSig = filteredNotesSignature.value
  lastKeywordBookmarksSig = filteredBookmarksSignature.value
  if (nextSig !== prevSig) {
    triggerStageTransition('filter', 1)
  }
})

watch(activeTab, (nextTab) => {
  lastKeywordNotesSig = filteredNotesSignature.value
  lastKeywordBookmarksSig = filteredBookmarksSignature.value
  triggerStageTransition('swap', nextTab === 'bookmarks' ? 1 : -1)
})

watch(viewMode, (nextMode) => {
  triggerStageTransition('swap', nextMode === 'list' ? 1 : -1)
})

function goNotesPage(delta: -1 | 1) {
  const next = Math.min(totalNotePages.value, Math.max(1, notesPage.value + delta))
  if (next === notesPage.value) return
  notesPage.value = next
  triggerStageTransition('swap', delta)
}

function goBookmarksPage(delta: -1 | 1) {
  const next = Math.min(totalBookmarkPages.value, Math.max(1, bookmarksPage.value + delta))
  if (next === bookmarksPage.value) return
  bookmarksPage.value = next
  triggerStageTransition('swap', delta)
}

watch(
  [allTags, activeTab],
  () => {
    void nextTick(syncTagBarScrollState)
  },
  { flush: 'post' },
)

watch(totalNotePages, (maxPage) => {
  if (notesPage.value > maxPage) notesPage.value = maxPage
})

watch(totalBookmarkPages, (maxPage) => {
  if (bookmarksPage.value > maxPage) bookmarksPage.value = maxPage
})

function applyRouteDeepLink() {
  if (route.query.tab === 'bookmarks') {
    activeTab.value = 'bookmarks'
    lastAppliedNoteQuery = ''
    return
  }
  const rawNoteId = typeof route.query.noteId === 'string' ? route.query.noteId.trim() : ''
  if (!rawNoteId) {
    lastAppliedNoteQuery = ''
    return
  }
  if (rawNoteId === lastAppliedNoteQuery) return
  const targetId = Number(rawNoteId)
  if (!Number.isInteger(targetId) || targetId <= 0) {
    lastAppliedNoteQuery = rawNoteId
    return
  }
  const found = notes.value.find((item) => item.id === targetId)
  if (found) {
    activeTab.value = 'notes'
    viewingNote.value = found
    lastAppliedNoteQuery = rawNoteId
  }
}

watch(() => [route.query.tab, route.query.noteId], () => {
  applyRouteDeepLink()
})

function isLongNote(content?: string): boolean {
  if (!content) return false
  if (content.length > NOTE_PREVIEW_CHAR_LIMIT) return true
  return content.split(/\r?\n/).length > NOTE_PREVIEW_LINE_LIMIT
}

function openNoteReader(note: LearningNote) {
  viewingNote.value = note
}

function editFromReader(note: LearningNote) {
  viewingNote.value = null
  startEdit(note)
}

function formatTimestamp(value?: string) {
  if (!value) return ''
  return value.replace('T', ' ').slice(0, 16)
}

function startEdit(note: LearningNote) {
  if (viewMode.value === 'deck') {
    restoreDeckAfterEdit.value = true
    viewMode.value = 'list'
  }
  editingNoteId.value = note.id
  editDraft.title = note.title || ''
  editDraft.content = note.content
  editDraft.tags = (note.tags || []).join(', ')
  editBaseline = { title: editDraft.title, content: editDraft.content, tags: editDraft.tags }
  notice.value = ''
  error.value = ''
}

function cancelEdit() {
  editingNoteId.value = null
  editDraft.title = ''
  editDraft.content = ''
  editDraft.tags = ''
  editBaseline = null
  if (restoreDeckAfterEdit.value) {
    restoreDeckAfterEdit.value = false
    viewMode.value = 'deck'
  }
}

async function loadAll() {
  const seq = ++notesLoadSeq
  loading.value = true
  error.value = ''
  try {
    const [noteRows, bookmarkRows] = await Promise.all([
      notesApi.notes(),
      notesApi.bookmarksList(),
    ])
    if (seq !== notesLoadSeq) return
    notes.value = Array.isArray(noteRows) ? noteRows : []
    bookmarks.value = Array.isArray(bookmarkRows) ? bookmarkRows : []
    if (activeTag.value && !allTags.value.some((item) => item.tag === activeTag.value)) {
      activeTag.value = ''
    }
    lastKeywordNotesSig = filteredNotesSignature.value
    lastKeywordBookmarksSig = filteredBookmarksSignature.value
    hasLoadedOnce.value = true
    applyRouteDeepLink()
  } catch (cause) {
    if (seq === notesLoadSeq) error.value = apiError(cause, '暂时无法读取个人笔记与收藏，请稍后重试。')
  } finally {
    if (seq === notesLoadSeq) loading.value = false
  }
}

async function saveEdit(note: LearningNote) {
  if (busy.value || !editDraft.content.trim()) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await notesApi.updateNote(note.id, {
      sectionId: note.sectionId,
      knowledgePointId: note.knowledgePointId,
      title: editDraft.title.trim(),
      content: editDraft.content.trim(),
      tags: parseNoteTags(editDraft.tags),
    })
    cancelEdit()
    await loadAll()
    notice.value = '笔记修改已保存'
  } catch (cause) {
    error.value = apiError(cause, '保存笔记失败，请稍后重试。')
  } finally {
    busy.value = false
  }
}

async function confirmDelete() {
  const target = confirmDeleteNote.value
  if (!target || busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await notesApi.deleteNote(target.id)
    if (editingNoteId.value === target.id) cancelEdit()
    if (viewingNote.value?.id === target.id) viewingNote.value = null
    confirmDeleteNote.value = null
    await loadAll()
    notice.value = '笔记已删除'
  } catch (cause) {
    error.value = apiError(cause, '删除笔记失败，请稍后重试。')
  } finally {
    busy.value = false
  }
}

async function unbookmark(item: LearningBookmarkItem) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await notesApi.setBookmark(
      item.targetType === 'SECTION'
        ? { sectionId: item.targetId, bookmarked: false }
        : { knowledgePointId: item.targetId, bookmarked: false },
    )
    await loadAll()
    notice.value = `已取消收藏「${item.title}」`
  } catch (cause) {
    error.value = apiError(cause, '取消收藏失败，请稍后重试。')
  } finally {
    busy.value = false
  }
}

function onBeforePrint() {
  isPrinting.value = true
  clearStageTransition()
}

function onAfterPrint() {
  isPrinting.value = false
}

onMounted(() => {
  void loadAll()
  if (typeof window !== 'undefined') {
    window.addEventListener('beforeprint', onBeforePrint)
    window.addEventListener('afterprint', onAfterPrint)
  }
})

onBeforeUnmount(() => {
  clearStageTransition()
  if (copyResetTimer) {
    clearTimeout(copyResetTimer)
    copyResetTimer = null
  }
  if (typeof window !== 'undefined') {
    window.removeEventListener('beforeprint', onBeforePrint)
    window.removeEventListener('afterprint', onAfterPrint)
  }
})

async function copyNoteMarkdown(note: LearningNote) {
  const heading = (note.title || '').trim()
  const payload = heading ? `# ${heading}\n\n${note.content}` : note.content
  try {
    if (!window.navigator.clipboard?.writeText) {
      throw new Error('clipboard unavailable')
    }
    await window.navigator.clipboard.writeText(payload)
    copiedNoteId.value = note.id
    notice.value = '已复制笔记内容'
    error.value = ''
    if (copyResetTimer) clearTimeout(copyResetTimer)
    copyResetTimer = setTimeout(() => {
      if (copiedNoteId.value === note.id) copiedNoteId.value = null
      copyResetTimer = null
    }, 1800)
  } catch {
    error.value = '当前浏览器不支持自动复制，请手动选中复制。'
  }
}

function exportHandout() {
  const scopeParts: string[] = []
  if (activeTag.value) scopeParts.push(`标签 #${activeTag.value}`)
  if (keyword.value.trim()) scopeParts.push(`关键词 “${keyword.value.trim()}”`)
  const scopeLabel = scopeParts.length ? scopeParts.join(' · ') : '全部笔记与收藏'
  const markdown = buildNotesMarkdown(filteredNotes.value, filteredBookmarks.value, scopeLabel)
  const stamp = new Date().toISOString().slice(0, 10)
  triggerMarkdownDownload(`study-notes-${stamp}.md`, markdown)
  notice.value = `已导出 Markdown 讲义（${filteredNotes.value.length} 条笔记，${filteredBookmarks.value.length} 项收藏）`
}

async function printHandout() {
  if (typeof window === 'undefined' || typeof window.print !== 'function') return
  isPrinting.value = true
  clearStageTransition()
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
  <div class="page-stack notes-hub-page">
    <SectionHeading
      v-reveal
      title="笔记与收藏"
      description="检索小节笔记、标签与收藏知识点"
    >
      <div class="notes-hub-heading-actions no-print">
        <button
          type="button"
          class="button button-outline"
          :disabled="loading || (!filteredNotes.length && !filteredBookmarks.length)"
          data-testid="notes-export-md"
          @click="exportHandout"
        >
          <Download :size="15" />导出讲义
        </button>
        <button
          type="button"
          class="button button-outline"
          :disabled="loading || (!filteredNotes.length && !filteredBookmarks.length)"
          data-testid="notes-print"
          @click="printHandout"
        >
          <Printer :size="15" />打印讲义
        </button>
        <button class="button button-outline" :disabled="loading" @click="loadAll">
          <RotateCcw :size="15" />刷新
        </button>
      </div>
    </SectionHeading>

    <div v-if="error" class="inline-notice error-notice" role="alert">
      {{ error }}
      <button class="text-button" :disabled="loading" @click="loadAll">重试</button>
    </div>
    <div v-if="notice" class="inline-notice success" role="status">{{ notice }}</div>

    <div class="notes-hub-toolbar workspace-toolbar">
      <div v-squash-track="{ itemSelector: '.notes-hub-tab', variant: 'accent-soft' }" class="notes-hub-tabs" role="tablist" aria-label="笔记与收藏分类">
        <button
          type="button"
          role="tab"
          class="notes-hub-tab"
          :class="{ active: activeTab === 'notes' }"
          :aria-selected="activeTab === 'notes'"
          data-testid="notes-hub-tab-notes"
          @click="activeTab = 'notes'"
        >
          <FileText :size="15" />
          <span>学习笔记（{{ notes.length }}）</span>
        </button>
        <button
          type="button"
          role="tab"
          class="notes-hub-tab"
          :class="{ active: activeTab === 'bookmarks' }"
          :aria-selected="activeTab === 'bookmarks'"
          data-testid="notes-hub-tab-bookmarks"
          @click="activeTab = 'bookmarks'"
        >
          <Bookmark :size="15" />
          <span>收藏内容（{{ bookmarks.length }}）</span>
        </button>
      </div>

      <div v-squash-track="{ variant: 'surface' }" class="deck-view-switch no-print" role="group" aria-label="笔记与收藏展示视图">
        <button
          type="button"
          class="deck-view-btn"
          :class="{ active: viewMode === 'deck' }"
          :aria-pressed="viewMode === 'deck'"
          data-testid="notes-mode-deck"
          @click="restoreDeckAfterEdit = false; viewMode = 'deck'"
        >
          <Layers :size="13" />滚轮聚焦
        </button>
        <button
          type="button"
          class="deck-view-btn"
          :class="{ active: viewMode === 'list' }"
          :aria-pressed="viewMode === 'list'"
          data-testid="notes-mode-list"
          @click="restoreDeckAfterEdit = false; viewMode = 'list'"
        >
          <List :size="13" />全部列表
        </button>
      </div>

      <div class="notes-hub-search" role="search">
        <Search :size="15" aria-hidden="true" />
        <input
          v-model="keyword"
          aria-label="搜索笔记或收藏"
          placeholder="搜索标题、正文、课程或 #标签…"
        />
        <button
          v-if="keyword"
          type="button"
          class="icon-button"
          aria-label="清空搜索"
          @click="keyword = ''"
        >
          <X :size="14" />
        </button>
      </div>
    </div>

    <SkeletonCrossfade
      :loading="!hasLoadedOnce && loading"
      :has-content="hasLoadedOnce"
      :delay-ms="150"
      :min-display-ms="220"
      min-height="260px"
      label="正在整理个人笔记与收藏"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="notes" :rows="4" :delay-ms="0" :exiting="exiting" label="正在整理个人笔记与收藏" />
      </template>
      <div
        v-if="allTags.length"
        class="notes-tag-collapse no-print"
        :class="{ 'is-collapsed': activeTab !== 'notes' }"
        :aria-hidden="activeTab !== 'notes' ? 'true' : undefined"
        :inert="activeTab !== 'notes' ? true : undefined"
        data-testid="notes-tag-collapse"
      >
        <div class="notes-tag-collapse-inner">
          <div
            class="notes-tag-shell"
            :class="{ 'has-scroll-left': tagCanScrollLeft, 'has-scroll-right': tagCanScrollRight }"
          >
            <span
              v-if="tagCanScrollLeft"
              class="notes-tag-cue is-left"
              aria-hidden="true"
              data-testid="notes-tag-cue-left"
            >
              <ChevronLeft :size="14" />
            </span>
            <div
              ref="tagBarRef"
              v-squash-track="{ itemSelector: '.notes-tag-pill', variant: 'surface' }"
              v-floating-dock="{ itemSelector: '.notes-tag-pill', variant: 'pill' }"
              class="notes-tag-bar"
              aria-label="按标签筛选"
              data-testid="notes-tag-bar"
              @mousemove="onTagBarMouseMove"
              @mouseleave="onTagBarMouseLeave"
              @scroll="syncTagBarScrollState"
              @wheel="onTagBarWheel"
            >
              <button
                type="button"
                class="notes-tag-pill"
                :class="{ active: activeTag === '' }"
                @focusin="($event.currentTarget as HTMLElement)?.scrollIntoView?.({ inline: 'nearest', block: 'nearest' })"
                @click="activeTag = ''"
              >
                <span class="dock-label">全部（{{ notes.length }}）</span>
              </button>
              <button
                v-for="item in allTags"
                :key="item.tag"
                type="button"
                class="notes-tag-pill"
                :class="{ active: activeTag === item.tag }"
                @focusin="($event.currentTarget as HTMLElement)?.scrollIntoView?.({ inline: 'nearest', block: 'nearest' })"
                @click="activeTag = activeTag === item.tag ? '' : item.tag"
              >
                <span class="dock-label">#{{ item.tag }}（{{ item.count }}）</span>
              </button>
            </div>
            <span
              v-if="tagCanScrollRight"
              class="notes-tag-cue is-right"
              aria-hidden="true"
              data-testid="notes-tag-cue-right"
            >
              <ChevronRight :size="14" />
            </span>
          </div>
        </div>
      </div>

      <div
        class="notes-stage-clip"
        :class="stageTransitionClasses"
        :style="stageTransitionStyle"
        :data-notes-transition="stageTransitionPhase"
        :data-notes-transition-mode="stageTransitionMode"
        data-testid="notes-stage-surface"
      >
      <template v-if="activeTab === 'notes'">
      <div v-if="!filteredNotes.length" class="feedback-state feedback-empty notes-stage-enter">
        <FileText :size="24" class="feedback-icon" />
        <strong>{{ notes.length ? '没有匹配的笔记' : '还没有保存任何学习笔记' }}</strong>
        <span>
          {{ notes.length
            ? '试试更换搜索关键词或清除当前标签筛选。'
            : '在「课程阅读」页右侧打开「我的学习记录」，记下关键概念、疑问或易错点。' }}
        </span>
        <RouterLink v-if="!notes.length" class="button button-dark" to="/courses">去课程阅读记笔记</RouterLink>
      </div>

      <CycleExpandCards
        v-else-if="viewMode === 'deck' && !isPrinting"
        class="notes-stage-enter"
        :items="filteredNotes"
        :item-key="(note) => note.id"
        :reset-key="notesDeckResetKey"
        :expanded-height="268"
        :enable-wheel="true"
        aria-label="学习笔记滚轮聚焦卡片组"
      >
        <template #header="{ item }">
          <div class="notes-deck-head">
            <strong class="notes-deck-title">{{ item.title || '未命名笔记' }}</strong>
            <small v-if="item.updatedAt || item.createdAt" class="notes-deck-date">
              更新于 {{ formatTimestamp(item.updatedAt || item.createdAt) }}
            </small>
          </div>
        </template>
        <template #body="{ item }">
          <div class="notes-deck-body">
            <p class="notes-deck-content">{{ item.content }}</p>
            <div v-if="item.tags?.length" class="notes-hub-tags">
              <button
                v-for="tag in item.tags"
                :key="tag"
                type="button"
                class="notes-tag-chip"
                @click.stop="activeTag = tag"
              >
                #{{ tag }}
              </button>
            </div>
            <div v-if="auditByNoteId[item.id]" class="note-coverage-box no-print" data-testid="note-coverage-result-deck">
              <div class="note-coverage-head">
                <strong>图谱覆盖度 {{ auditByNoteId[item.id].graphAvailable ? `${auditByNoteId[item.id].coveragePercent}%` : '暂不可用' }}</strong>
                <span>{{ auditByNoteId[item.id].summary }}</span>
              </div>
              <div v-if="auditByNoteId[item.id].graphAvailable" class="note-coverage-actions">
                <button
                  v-if="auditByNoteId[item.id].knowledgePointId ?? item.knowledgePointId"
                  type="button"
                  class="text-button"
                  :disabled="Boolean(flashcardQueuedIds[(auditByNoteId[item.id].knowledgePointId ?? item.knowledgePointId)!])"
                  @click.stop="queueNoteFlashcard(auditByNoteId[item.id].knowledgePointId ?? item.knowledgePointId)"
                >
                  {{ flashcardQueuedIds[(auditByNoteId[item.id].knowledgePointId ?? item.knowledgePointId)!] ? '已加入闪卡' : '一键加入闪卡补漏' }}
                </button>
                <RouterLink class="text-button" :to="buildTutorGapQuery(auditByNoteId[item.id])" @click.stop>
                  向助教补漏<ArrowUpRight :size="13" />
                </RouterLink>
              </div>
            </div>
            <div class="notes-deck-footer">
              <div class="notes-hub-links">
                <button
                  type="button"
                  class="text-button no-print"
                  :disabled="auditBusyId === item.id"
                  data-testid="note-coverage-audit-btn-deck"
                  @click.stop="runCoverageAudit(item)"
                >
                  <Network :size="14" />{{ auditBusyId === item.id ? '体检中…' : '图谱覆盖体检' }}
                </button>
                <RouterLink
                  v-if="item.sectionId"
                  class="text-button"
                  :to="{ path: '/courses', query: { sectionId: String(item.sectionId) } }"
                  @click.stop
                >
                  <BookOpen :size="14" />回到对应小节<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="item.knowledgePointId"
                  class="text-button"
                  :to="{ path: '/practice', query: { knowledgePointId: String(item.knowledgePointId) } }"
                  @click.stop
                >
                  <CheckSquare :size="14" />专项练习<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="item.knowledgePointId"
                  class="text-button"
                  to="/flashcards"
                  data-testid="note-go-flashcards"
                  @click.stop
                >
                  <Layers :size="14" />去闪卡<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="item.knowledgePointId"
                  class="text-button"
                  :to="{ path: '/knowledge', query: { weakEdges: '1' } }"
                  data-testid="note-go-weak-edges"
                  @click.stop
                >
                  <Network :size="14" />图谱诊断<ArrowUpRight :size="13" />
                </RouterLink>
              </div>
              <div class="notes-hub-card-tools">
                <button
                  v-if="isLongNote(item.content)"
                  type="button"
                  class="icon-button"
                  :aria-label="'查看全文 ' + (item.title || item.id)"
                  @click.stop="openNoteReader(item)"
                >
                  <Eye :size="15" />
                </button>
                <button
                  type="button"
                  class="icon-button"
                  :aria-label="'编辑笔记 ' + (item.title || item.id)"
                  @click.stop="startEdit(item)"
                >
                  <Pencil :size="15" />
                </button>
                <button
                  type="button"
                  class="icon-button"
                  :aria-label="'删除笔记 ' + (item.title || item.id)"
                  @click.stop="confirmDeleteNote = item"
                >
                  <Trash2 :size="15" />
                </button>
              </div>
            </div>
          </div>
        </template>
      </CycleExpandCards>

      <template v-else>
        <div class="notes-hub-grid" :class="{ 'is-refreshing': loading && hasLoadedOnce }">
          <article
            v-for="(note, noteIdx) in (isPrinting ? filteredNotes : pagedNotes)"
            :key="note.id"
            class="notes-hub-card"
            :style="cardStaggerStyle(noteIdx)"
            data-testid="notes-hub-card"
          >
            <template v-if="editingNoteId === note.id">
              <form class="notes-hub-edit-form" @submit.prevent="saveEdit(note)">
                <input v-model="editDraft.title" aria-label="编辑笔记标题" maxlength="160" placeholder="标题（可选）" />
                <textarea v-model="editDraft.content" aria-label="编辑笔记正文" rows="5" maxlength="10000" />
                <input v-model="editDraft.tags" aria-label="编辑笔记标签" placeholder="标签，用逗号分隔" />
                <div class="notes-hub-edit-actions">
                  <button type="button" class="button button-outline button-small" :disabled="busy" @click="cancelEdit">
                    取消
                  </button>
                  <button
                    type="submit"
                    class="button button-dark button-small"
                    :disabled="busy || !editDraft.content.trim()"
                  >
                    <Save :size="14" />保存修改
                  </button>
                </div>
              </form>
            </template>
            <template v-else>
              <header class="notes-hub-card-head">
                <div>
                  <h2>{{ note.title || '未命名笔记' }}</h2>
                  <small v-if="note.updatedAt || note.createdAt">
                    更新于 {{ formatTimestamp(note.updatedAt || note.createdAt) }}
                  </small>
                </div>
                <div class="notes-hub-card-tools">
                  <button
                    type="button"
                    class="icon-button"
                    :aria-label="'编辑笔记 ' + (note.title || note.id)"
                    @click="startEdit(note)"
                  >
                    <Pencil :size="15" />
                  </button>
                  <button
                    type="button"
                    class="icon-button"
                    :aria-label="'删除笔记 ' + (note.title || note.id)"
                    @click="confirmDeleteNote = note"
                  >
                    <Trash2 :size="15" />
                  </button>
                </div>
              </header>
              <p class="notes-hub-body">{{ note.content }}</p>
              <button
                v-if="isLongNote(note.content)"
                type="button"
                class="text-button notes-read-more-btn no-print"
                data-testid="note-read-more"
                @click="openNoteReader(note)"
              >
                <Eye :size="13" />查看全文（{{ note.content.length }} 字）
              </button>
              <div v-if="note.tags?.length" class="notes-hub-tags">
                <button
                  v-for="tag in note.tags"
                  :key="tag"
                  type="button"
                  class="notes-tag-chip"
                  @click="activeTag = tag"
                >
                  #{{ tag }}
                </button>
              </div>
              <div v-if="auditByNoteId[note.id]" class="note-coverage-box no-print" data-testid="note-coverage-result">
                <div class="note-coverage-head">
                  <strong>图谱覆盖度 {{ auditByNoteId[note.id].graphAvailable ? `${auditByNoteId[note.id].coveragePercent}%` : '暂不可用' }}</strong>
                  <span>{{ auditByNoteId[note.id].summary }}</span>
                </div>
                <ul v-if="auditByNoteId[note.id].missingPoints?.length" class="note-coverage-missing">
                  <li v-for="(pt, idx) in auditByNoteId[note.id].missingPoints.slice(0, 5)" :key="`miss-${note.id}-${idx}`">
                    漏记：{{ pt.label }}
                  </li>
                </ul>
                <div v-if="auditByNoteId[note.id].graphAvailable" class="note-coverage-actions">
                  <button
                    v-if="auditByNoteId[note.id].knowledgePointId ?? note.knowledgePointId"
                    type="button"
                    class="text-button"
                    :disabled="Boolean(flashcardQueuedIds[(auditByNoteId[note.id].knowledgePointId ?? note.knowledgePointId)!])"
                    @click="queueNoteFlashcard(auditByNoteId[note.id].knowledgePointId ?? note.knowledgePointId)"
                  >
                    {{ flashcardQueuedIds[(auditByNoteId[note.id].knowledgePointId ?? note.knowledgePointId)!] ? '已加入闪卡' : '一键加入闪卡补漏' }}
                  </button>
                  <RouterLink class="text-button" :to="buildTutorGapQuery(auditByNoteId[note.id])">
                    向助教补漏<ArrowUpRight :size="13" />
                  </RouterLink>
                </div>
              </div>
              <footer class="notes-hub-links">
                <button
                  type="button"
                  class="text-button no-print"
                  :disabled="auditBusyId === note.id"
                  data-testid="note-coverage-audit-btn"
                  @click="runCoverageAudit(note)"
                >
                  <Network :size="14" />{{ auditBusyId === note.id ? '体检中…' : '图谱覆盖体检' }}
                </button>
                <RouterLink
                  v-if="note.sectionId"
                  class="text-button"
                  :to="{ path: '/courses', query: { sectionId: String(note.sectionId) } }"
                >
                  <BookOpen :size="14" />回到对应小节<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="note.knowledgePointId"
                  class="text-button"
                  :to="{ path: '/practice', query: { knowledgePointId: String(note.knowledgePointId) } }"
                >
                  <CheckSquare :size="14" />专项练习<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="note.knowledgePointId"
                  class="text-button"
                  to="/flashcards"
                  data-testid="note-go-flashcards"
                >
                  <Layers :size="14" />去闪卡<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="note.knowledgePointId"
                  class="text-button"
                  :to="{ path: '/knowledge', query: { weakEdges: '1' } }"
                  data-testid="note-go-weak-edges"
                >
                  <Network :size="14" />图谱诊断<ArrowUpRight :size="13" />
                </RouterLink>
              </footer>
            </template>
          </article>
        </div>

        <nav
          v-if="totalNotePages > 1"
          class="notes-hub-pagination no-print"
          data-testid="notes-hub-pagination"
          aria-label="学习笔记分页"
        >
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="notesPage <= 1"
            data-testid="notes-page-prev"
            @click="goNotesPage(-1)"
          >
            <ChevronLeft :size="14" />上一页
          </button>
          <span class="notes-pagination-status">
            第 {{ notesPage }} / {{ totalNotePages }} 页 · 共 {{ filteredNotes.length }} 条笔记
          </span>
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="notesPage >= totalNotePages"
            data-testid="notes-page-next"
            @click="goNotesPage(1)"
          >
            下一页<ChevronRight :size="14" />
          </button>
        </nav>
      </template>
    </template>

    <template v-else>
      <div v-if="!filteredBookmarks.length" class="feedback-state feedback-empty notes-stage-enter">
        <Bookmark :size="24" class="feedback-icon" />
        <strong>{{ bookmarks.length ? '没有匹配的收藏内容' : '还没有收藏小节或知识点' }}</strong>
        <span>
          {{ bookmarks.length
            ? '试试更换搜索关键词。'
            : '在课程阅读页或图谱页点击收藏按钮，重点内容会集中显示在这里。' }}
        </span>
        <RouterLink v-if="!bookmarks.length" class="button button-dark" to="/courses">浏览课程内容</RouterLink>
      </div>

      <CycleExpandCards
        v-else-if="viewMode === 'deck' && !isPrinting"
        class="notes-stage-enter"
        :items="filteredBookmarks"
        :item-key="(item) => item.targetType + '-' + item.targetId"
        :reset-key="bookmarksDeckResetKey"
        :expanded-height="216"
        :enable-wheel="true"
        aria-label="收藏内容滚轮聚焦卡片组"
      >
        <template #header="{ item }">
          <div class="bookmark-deck-head">
            <span class="bookmark-kind-badge">
              {{ item.targetType === 'SECTION' ? '课程小节' : '知识点' }}
            </span>
            <strong class="bookmark-deck-title">{{ item.title }}</strong>
            <small v-if="item.courseName" class="bookmark-deck-sub">{{ item.courseName }}</small>
          </div>
        </template>
        <template #body="{ item }">
          <div class="bookmark-deck-body">
            <p class="bookmark-deck-meta">
              {{ item.courseName || '课程收藏内容' }}{{ item.knowledgePointName ? ' · 关联知识点：' + item.knowledgePointName : '' }}
            </p>
            <div class="bookmark-deck-footer">
              <div class="notes-hub-links">
                <RouterLink
                  v-if="item.targetType === 'SECTION'"
                  class="text-button"
                  :to="{ path: '/courses', query: { ...(item.courseId ? { courseId: String(item.courseId) } : {}), sectionId: String(item.targetId) } }"
                  @click.stop
                >
                  <BookOpen :size="14" />打开课程阅读<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="item.knowledgePointId"
                  class="text-button"
                  :to="{ path: '/practice', query: { knowledgePointId: String(item.knowledgePointId) } }"
                  @click.stop
                >
                  <CheckSquare :size="14" />对应练习<ArrowUpRight :size="13" />
                </RouterLink>
                <RouterLink
                  v-if="item.graphEntity"
                  class="text-button"
                  :to="{ path: '/knowledge', query: { entity: item.graphEntity } }"
                  @click.stop
                >
                  <Network :size="14" />查看图谱<ArrowUpRight :size="13" />
                </RouterLink>
              </div>
              <button
                type="button"
                class="icon-button"
                :aria-label="'取消收藏 ' + item.title"
                :disabled="busy"
                @click.stop="unbookmark(item)"
              >
                <BookmarkX :size="16" />
              </button>
            </div>
          </div>
        </template>
      </CycleExpandCards>

      <template v-else>
        <div class="bookmarks-hub-grid">
          <article
            v-for="(item, bookmarkIdx) in (isPrinting ? filteredBookmarks : pagedBookmarks)"
            :key="item.targetType + '-' + item.targetId"
            class="notes-hub-card bookmark-hub-card"
            :style="cardStaggerStyle(bookmarkIdx)"
            data-testid="bookmark-hub-card"
          >
            <header class="notes-hub-card-head">
              <div>
                <span class="bookmark-kind-badge">
                  {{ item.targetType === 'SECTION' ? '课程小节' : '知识点' }}
                </span>
                <h2>{{ item.title }}</h2>
                <small v-if="item.courseName">
                  {{ item.courseName }}{{ item.knowledgePointName && item.targetType === 'SECTION' ? ' · ' + item.knowledgePointName : '' }}
                </small>
              </div>
              <button
                type="button"
                class="icon-button"
                :aria-label="'取消收藏 ' + item.title"
                :disabled="busy"
                @click="unbookmark(item)"
              >
                <BookmarkX :size="16" />
              </button>
            </header>
            <footer class="notes-hub-links">
              <RouterLink
                v-if="item.targetType === 'SECTION'"
                class="text-button"
                :to="{ path: '/courses', query: { ...(item.courseId ? { courseId: String(item.courseId) } : {}), sectionId: String(item.targetId) } }"
              >
                <BookOpen :size="14" />打开课程阅读<ArrowUpRight :size="13" />
              </RouterLink>
              <RouterLink
                v-if="item.knowledgePointId"
                class="text-button"
                :to="{ path: '/practice', query: { knowledgePointId: String(item.knowledgePointId) } }"
              >
                <CheckSquare :size="14" />对应练习<ArrowUpRight :size="13" />
              </RouterLink>
              <RouterLink
                v-if="item.graphEntity"
                class="text-button"
                :to="{ path: '/knowledge', query: { entity: item.graphEntity } }"
              >
                <Network :size="14" />查看图谱<ArrowUpRight :size="13" />
              </RouterLink>
            </footer>
          </article>
        </div>

        <nav
          v-if="totalBookmarkPages > 1"
          class="notes-hub-pagination no-print"
          data-testid="bookmarks-hub-pagination"
          aria-label="收藏内容分页"
        >
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="bookmarksPage <= 1"
            @click="goBookmarksPage(-1)"
          >
            <ChevronLeft :size="14" />上一页
          </button>
          <span class="notes-pagination-status">
            第 {{ bookmarksPage }} / {{ totalBookmarkPages }} 页 · 共 {{ filteredBookmarks.length }} 项收藏
          </span>
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="bookmarksPage >= totalBookmarkPages"
            @click="goBookmarksPage(1)"
          >
            下一页<ChevronRight :size="14" />
          </button>
        </nav>
      </template>
      </template>
      </div>
    </SkeletonCrossfade>

    <SpringModal
      :open="Boolean(viewingNote)"
      backdrop-test-id="note-reader-modal"
      @close="viewingNote = null"
    >
      <div
        v-if="viewingNote"
        class="note-reader-dialog"
        role="dialog"
        aria-modal="true"
        :aria-label="viewingNote.title || '学习笔记详情'"
      >
        <header class="note-reader-head">
          <div class="note-reader-title-wrap">
            <h2>{{ viewingNote.title || '未命名笔记' }}</h2>
            <small v-if="viewingNote.updatedAt || viewingNote.createdAt">
              更新于 {{ formatTimestamp(viewingNote.updatedAt || viewingNote.createdAt) }}
            </small>
          </div>
          <div class="note-reader-actions">
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="note-reader-copy"
              @click="copyNoteMarkdown(viewingNote)"
            >
              <Check v-if="copiedNoteId === viewingNote.id" :size="14" />
              <Copy v-else :size="14" />
              {{ copiedNoteId === viewingNote.id ? '已复制' : '复制' }}
            </button>
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="note-reader-edit"
              @click="editFromReader(viewingNote)"
            >
              <Pencil :size="14" />编辑
            </button>
            <button
              type="button"
              class="icon-button"
              aria-label="关闭笔记全文"
              data-testid="note-reader-close"
              @click="viewingNote = null"
            >
              <X :size="16" />
            </button>
          </div>
        </header>
        <div class="note-reader-body" data-testid="note-reader-body">
          <MarkdownContent :content="viewingNote.content" />
        </div>
        <footer v-if="viewingNote.tags?.length || viewingNote.sectionId || viewingNote.knowledgePointId" class="note-reader-foot">
          <div v-if="viewingNote.tags?.length" class="notes-hub-tags">
            <button
              v-for="tag in viewingNote.tags"
              :key="tag"
              type="button"
              class="notes-tag-chip"
              @click="activeTag = tag; viewingNote = null"
            >
              #{{ tag }}
            </button>
          </div>
          <div class="notes-hub-links">
            <RouterLink
              v-if="viewingNote.sectionId"
              class="text-button"
              :to="{ path: '/courses', query: { sectionId: String(viewingNote.sectionId) } }"
              @click="viewingNote = null"
            >
              <BookOpen :size="14" />回到对应小节<ArrowUpRight :size="13" />
            </RouterLink>
            <RouterLink
              v-if="viewingNote.knowledgePointId"
              class="text-button"
              :to="{ path: '/practice', query: { knowledgePointId: String(viewingNote.knowledgePointId) } }"
              @click="viewingNote = null"
            >
              <CheckSquare :size="14" />专项练习<ArrowUpRight :size="13" />
            </RouterLink>
            <RouterLink
              v-if="viewingNote.knowledgePointId"
              class="text-button"
              to="/flashcards"
              @click="viewingNote = null"
            >
              <Layers :size="14" />去闪卡<ArrowUpRight :size="13" />
            </RouterLink>
            <RouterLink
              v-if="viewingNote.knowledgePointId"
              class="text-button"
              :to="{ path: '/knowledge', query: { weakEdges: '1' } }"
              @click="viewingNote = null"
            >
              <Network :size="14" />图谱诊断<ArrowUpRight :size="13" />
            </RouterLink>
          </div>
        </footer>
      </div>
    </SpringModal>

    <ConfirmDialog
      :open="Boolean(confirmDeleteNote)"
      title="删除笔记"
      :message="`删除「${confirmDeleteNote?.title || '未命名笔记'}」？删除后无法恢复。`"
      confirm-label="确认删除"
      tone="danger"
      :busy="busy"
      @cancel="confirmDeleteNote = null"
      @confirm="confirmDelete"
    />
  </div>
</template>

<style scoped>
.notes-hub-page {
  min-width: 0;
}

.notes-hub-heading-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.notes-hub-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.notes-hub-tabs {
  display: inline-flex;
  gap: 6px;
  padding: 4px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.notes-hub-tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 5px 12px;
  color: var(--text-muted);
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}

.notes-hub-tab.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.notes-hub-search {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 8px;
  flex: 1 1 260px;
  max-width: 380px;
  min-width: 0;
  min-height: 40px;
  padding: 0 12px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  transition: border-color var(--motion), box-shadow var(--motion);
}

.notes-hub-search:hover {
  border-color: var(--border-strong);
}

.notes-hub-search:focus-within {
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
  outline: 2px solid transparent;
  outline-offset: 0;
}

.notes-hub-search > svg {
  flex: none;
  pointer-events: none;
}

.notes-hub-search input {
  flex: 1 1 auto;
  width: auto;
  min-width: 0;
  min-height: 38px;
  padding: 0;
  border: 0;
  border-radius: 0;
  outline: 0;
  background: transparent;
  box-shadow: none;
  color: var(--text);
  font-size: var(--fs-small);
}

.notes-hub-search input:is(:hover, :focus, :focus-visible, :-moz-ui-invalid) {
  border: 0;
  outline: 0;
  box-shadow: none;
  background: transparent;
}

.notes-hub-search input:is(:autofill, :-webkit-autofill, :-webkit-autofill:hover, :-webkit-autofill:focus) {
  -webkit-text-fill-color: var(--text);
  -webkit-box-shadow: 0 0 0 1000px var(--surface) inset;
  box-shadow: 0 0 0 1000px var(--surface) inset;
  caret-color: var(--text);
}

.notes-tag-collapse {
  display: grid;
  grid-template-rows: 1fr;
  opacity: 1;
  min-width: 0;
  margin: -12px -6px 8px;
}

.notes-tag-collapse.is-collapsed {
  grid-template-rows: 0fr;
  opacity: 0;
  margin-top: 0;
  margin-bottom: 0;
  visibility: hidden;
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .notes-tag-collapse {
    transition:
      grid-template-rows 240ms var(--ease-out-expo),
      opacity 180ms var(--ease-out-expo),
      margin-top 240ms var(--ease-out-expo),
      margin-bottom 240ms var(--ease-out-expo),
      visibility 0ms linear 0ms;
  }

  .notes-tag-collapse.is-collapsed {
    transition:
      grid-template-rows 220ms var(--ease-out-expo),
      opacity 150ms var(--ease-out-expo),
      margin-top 220ms var(--ease-out-expo),
      margin-bottom 220ms var(--ease-out-expo),
      visibility 0ms linear 220ms;
  }
}

.notes-tag-collapse-inner {
  min-height: 0;
  min-width: 0;
  overflow: hidden;
}

.notes-tag-shell {
  position: relative;
  min-width: 0;
}

.notes-tag-bar,
.notes-tag-bar.dock-track[data-dock-variant="pill"][data-dock-layout="row"] {
  display: flex;
  flex-wrap: nowrap;
  gap: 8px;
  width: 100%;
  max-width: 100%;
  padding: 12px 14px 8px;
  margin: 0;
  overflow-x: auto;
  scrollbar-width: none;
}

.notes-tag-bar::-webkit-scrollbar {
  display: none;
}

.notes-tag-shell.has-scroll-left:not(.has-scroll-right) .notes-tag-bar {
  mask-image: linear-gradient(to right, transparent, var(--text) 24px);
}

.notes-tag-shell.has-scroll-right:not(.has-scroll-left) .notes-tag-bar {
  mask-image: linear-gradient(to left, transparent, var(--text) 24px);
}

.notes-tag-shell.has-scroll-left.has-scroll-right .notes-tag-bar {
  mask-image: linear-gradient(to right, transparent, var(--text) 24px, var(--text) calc(100% - 24px), transparent);
}

.notes-tag-cue {
  position: absolute;
  top: 50%;
  z-index: 18;
  width: 22px;
  height: 22px;
  transform: translateY(-44%);
  display: grid;
  place-items: center;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--surface) 90%, transparent);
  color: var(--text-subtle);
  box-shadow: var(--shadow-xs);
  pointer-events: none;
}

.notes-tag-cue.is-left {
  left: 4px;
}

.notes-tag-cue.is-right {
  right: 4px;
}

.notes-tag-pill {
  flex-shrink: 0;
  min-height: 30px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  cursor: pointer;
}

.notes-tag-pill.active {
  color: var(--dock-selected-text);
  background: var(--dock-selected-bg);
  border-color: var(--dock-selected-border);
  font-weight: 600;
}

.notes-hub-grid,
.bookmarks-hub-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(300px, 100%), 1fr));
  gap: 16px;
}

.notes-stage-clip {
  padding: 12px 6px;
  margin: -12px -6px;
  overflow: clip;
  min-width: 0;
}

.notes-stage-enter {
  min-width: 0;
}

@media (prefers-reduced-motion: no-preference) {
  .notes-stage-clip.is-notes-swap-a .notes-stage-enter {
    animation: notes-stage-swap-a 320ms var(--ease-out-expo) backwards;
  }

  .notes-stage-clip.is-notes-swap-b .notes-stage-enter {
    animation: notes-stage-swap-b 320ms var(--ease-out-expo) backwards;
  }

  .notes-stage-clip.is-notes-swap-a .notes-hub-card {
    animation: notes-card-swap-a 320ms var(--ease-out-expo) var(--note-stagger, 0ms) backwards;
  }

  .notes-stage-clip.is-notes-swap-b .notes-hub-card {
    animation: notes-card-swap-b 320ms var(--ease-out-expo) var(--note-stagger, 0ms) backwards;
  }

  .notes-stage-clip.is-notes-filter-a .notes-stage-enter,
  .notes-stage-clip.is-notes-filter-a .notes-hub-card {
    animation: notes-stage-filter-a 160ms var(--ease-out-expo) backwards;
  }

  .notes-stage-clip.is-notes-filter-b .notes-stage-enter,
  .notes-stage-clip.is-notes-filter-b .notes-hub-card {
    animation: notes-stage-filter-b 160ms var(--ease-out-expo) backwards;
  }
}

@keyframes notes-stage-swap-a {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--notes-swap-dir, 1) * 8px), 10px, 0) scale(0.99);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes notes-stage-swap-b {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--notes-swap-dir, 1) * 8px), 10px, 0) scale(0.99);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes notes-card-swap-a {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--notes-swap-dir, 1) * 8px), 12px, 0) scale(0.988);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes notes-card-swap-b {
  from {
    opacity: 0;
    transform: translate3d(calc(var(--notes-swap-dir, 1) * 8px), 12px, 0) scale(0.988);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes notes-stage-filter-a {
  from {
    opacity: 0.45;
    transform: translate3d(0, 5px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes notes-stage-filter-b {
  from {
    opacity: 0.45;
    transform: translate3d(0, 5px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

.notes-hub-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}

.bookmark-hub-card {
  border-color: var(--border-default);
}

.notes-hub-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
}

.notes-hub-card-head > div:first-child {
  min-width: 0;
}

.notes-hub-card-head h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  line-height: 1.4;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.notes-hub-card-head small {
  display: block;
  margin-top: 3px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.notes-hub-card-tools {
  display: flex;
  gap: 4px;
  flex-shrink: 0;
}

.notes-hub-body {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-body);
  line-height: 1.7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 6;
  -webkit-box-orient: vertical;
  max-height: calc(14px * 1.7 * 6);
  overflow: hidden;
}

.notes-read-more-btn {
  align-self: flex-start;
  padding: 0;
}

.notes-hub-pagination {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 12px;
  padding-top: 4px;
}

.notes-pagination-status {
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.note-reader-dialog {
  display: flex;
  flex-direction: column;
  width: min(700px, calc(100vw - 32px));
  max-height: min(80dvh, 680px);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.note-reader-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-soft);
}

.note-reader-title-wrap {
  min-width: 0;
}

.note-reader-title-wrap h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title);
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.note-reader-title-wrap small {
  display: block;
  margin-top: 4px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.note-reader-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.note-reader-body {
  flex: 1 1 auto;
  min-height: 0;
  padding: 18px 20px;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.note-reader-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 12px 20px;
  background: var(--surface-soft);
  border-top: 1px solid var(--border-soft);
}

.note-reader-foot .notes-hub-links {
  margin-top: 0;
  padding-top: 0;
  border-top: 0;
}

.notes-hub-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.notes-tag-chip,
.bookmark-kind-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 0;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.notes-tag-chip {
  cursor: pointer;
}

.bookmark-kind-badge {
  margin-bottom: 6px;
  font-weight: 600;
}

.notes-hub-links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.notes-hub-edit-form {
  display: grid;
  gap: 8px;
}

.notes-hub-edit-form :is(input, textarea) {
  width: 100%;
  min-width: 0;
  padding: 8px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
}

.notes-hub-edit-form textarea {
  min-height: 112px;
  max-height: 220px;
  overflow-y: auto;
  resize: vertical;
}

.notes-hub-edit-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.notes-deck-head,
.bookmark-deck-head {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-width: 0;
}

.bookmark-deck-head .bookmark-kind-badge {
  margin-bottom: 0;
  flex: none;
}

.notes-deck-title,
.bookmark-deck-title {
  flex: 1 1 auto;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-reading);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.notes-deck-date,
.bookmark-deck-sub {
  flex: none;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.notes-deck-body,
.bookmark-deck-body {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 10px;
  height: 100%;
  min-width: 0;
  padding-top: 10px;
}

.notes-deck-content,
.bookmark-deck-meta {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-body);
  line-height: 1.65;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.notes-deck-footer,
.bookmark-deck-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.notes-deck-footer .notes-hub-links,
.bookmark-deck-footer .notes-hub-links {
  margin-top: 0;
  padding-top: 0;
  border-top: 0;
}

.note-coverage-box {
  display: grid;
  gap: 6px;
  padding: 9px 11px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
}

.note-coverage-head {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 10px;
  color: var(--text);
}

.note-coverage-head span {
  color: var(--text-muted);
}

.note-coverage-missing {
  margin: 0;
  padding-left: 16px;
  color: var(--warning-strong);
  display: grid;
  gap: 2px;
}

.note-coverage-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

@media (max-width: 620px) {
  .notes-hub-tabs {
    width: 100%;
  }

  .notes-hub-tab {
    flex: 1 1 0;
    justify-content: center;
  }

  .notes-hub-search {
    max-width: none;
    flex-basis: 100%;
  }

  .notes-deck-date,
  .bookmark-deck-sub {
    display: none;
  }
}

@media print {
  .notes-stage-clip {
    overflow: visible;
    padding: 0;
    margin: 0;
  }
  .notes-hub-card {
    box-shadow: none;
    break-inside: avoid;
  }
  .notes-hub-body {
    display: block;
    -webkit-line-clamp: unset;
    max-height: none;
    overflow: visible;
  }
}
</style>
