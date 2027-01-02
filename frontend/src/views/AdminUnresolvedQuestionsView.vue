<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { CheckCircle2, CircleAlert, Clock3, MessageCircleQuestion, Network, RotateCcw, Search, Send, Sparkles } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type {
  AdminUnresolvedQuestionItem,
  AdminUnresolvedQuestionSummary,
  TeacherQaExtractResponse,
  TeacherQaGraphUpsertResponse,
  UnresolvedQuestionStatus,
} from '../api/types'
import { buildTeachingFeedbackRoute, type TeachingFeedbackTargetTab } from '../domain/teachingFeedback'
import { useUnsavedChanges } from '../composables/useUnsavedChanges'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import SectionHeading from '../components/SectionHeading.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import TeacherQaCopilotBar from '../components/TeacherQaCopilotBar.vue'
import { vReveal } from '../directives/vReveal'

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const emit = defineEmits<{
  'pending-change': [count: number]
}>()
const router = useRouter()
const route = useRoute()

const statusFilter = ref<'ALL' | UnresolvedQuestionStatus>('ALL')
const STATUS_FILTER_ORDER: ReadonlyArray<'ALL' | UnresolvedQuestionStatus> = ['ALL', 'PENDING', 'RESOLVED']
const keyword = ref('')
const keywordInput = ref('')
const loading = ref(true)
const error = ref('')
const feedback = ref<{ type: 'ok' | 'err'; text: string } | null>(null)
const summary = ref<AdminUnresolvedQuestionSummary>({
  pendingCount: 0,
  resolvedCount: 0,
  totalCount: 0,
  items: [],
})

const initialRouteQuestionId = Number(route?.query?.questionId)
const selectedId = ref<number | null>(
  Number.isInteger(initialRouteQuestionId) && initialRouteQuestionId > 0 ? initialRouteQuestionId : null,
)
watch(
  () => route?.query?.questionId,
  (next) => {
    const targetId = Number(next)
    if (!Number.isInteger(targetId) || targetId <= 0 || targetId === selectedId.value || submitting.value || isDirty.value) {
      return
    }
    const found = summary.value.items.find(item => item.id === targetId)
    selectedId.value = targetId
    if (found) {
      feedback.value = null
      resetKgFeedbackPanel()
      syncDraftToSelection(found)
    }
  },
)
const draftReply = ref('')
const submitting = ref(false)
const replyLength = computed(() => draftReply.value.trim().length)

let requestSeq = 0
let kgRequestSeq = 0
let active = true
let searchDebounceTimer: ReturnType<typeof setTimeout> | null = null

interface EditableKgTripleDraft {
  key: string
  selected: boolean
  subject: string
  predicate: string
  object: string
  originalSubject: string
  originalPredicate: string
  originalObject: string
  confidence: number
  evidenceQuote: string
  alreadyInGraph: boolean
  initialBlockingConflict: boolean
  conflictDetail: string
  canonicalSubjectSuggestion: string
  canonicalObjectSuggestion: string
}

const kgExtracting = ref(false)
const kgUpserting = ref(false)
const kgExtractResult = ref<TeacherQaExtractResponse | null>(null)
const kgTripleDrafts = ref<EditableKgTripleDraft[]>([])
const kgSubjectNameInput = ref('')
const kgError = ref('')
const kgUpsertReceipt = ref<TeacherQaGraphUpsertResponse | null>(null)

function resetKgFeedbackPanel() {
  kgRequestSeq++
  kgExtracting.value = false
  kgUpserting.value = false
  kgExtractResult.value = null
  kgTripleDrafts.value = []
  kgSubjectNameInput.value = ''
  kgError.value = ''
  kgUpsertReceipt.value = null
}

function isRowSelfLoop(row: EditableKgTripleDraft): boolean {
  const s = row.subject.trim()
  const o = row.object.trim()
  return Boolean(s && o && s.toLowerCase() === o.toLowerCase())
}

function isRowBlockingConflict(row: EditableKgTripleDraft): boolean {
  if (isRowSelfLoop(row)) return true
  if (!row.initialBlockingConflict) return false
  return (
    row.subject.trim() === row.originalSubject
    && row.predicate.trim() === row.originalPredicate
    && row.object.trim() === row.originalObject
  )
}

function rowConflictMessage(row: EditableKgTripleDraft): string {
  if (isRowSelfLoop(row)) {
    return '主语与宾语不能相同（禁止自环三元组）'
  }
  if (isRowBlockingConflict(row)) {
    return row.conflictDetail || '存在跨图拓扑阻断冲突，请调整实体或关系后再勾选'
  }
  return ''
}

function handleKgFieldEdit(row: EditableKgTripleDraft) {
  if (isRowBlockingConflict(row)) {
    row.selected = false
  }
}

function adoptCanonicalSubject(row: EditableKgTripleDraft) {
  if (!row.canonicalSubjectSuggestion) return
  row.subject = row.canonicalSubjectSuggestion
  handleKgFieldEdit(row)
}

function adoptCanonicalObject(row: EditableKgTripleDraft) {
  if (!row.canonicalObjectSuggestion) return
  row.object = row.canonicalObjectSuggestion
  handleKgFieldEdit(row)
}

const validSelectedKgTriples = computed(() =>
  kgTripleDrafts.value.filter(
    row =>
      row.selected
      && Boolean(row.subject.trim())
      && Boolean(row.predicate.trim())
      && Boolean(row.object.trim())
      && !isRowBlockingConflict(row),
  ),
)

const showKgFeedbackPanel = computed(() =>
  Boolean(kgExtracting.value || kgExtractResult.value || kgError.value || kgUpsertReceipt.value),
)

async function handleExtractKgTriples() {
  const current = selectedItem.value
  if (!current || submitting.value || kgExtracting.value || kgUpserting.value) return
  const publishedReply = (current.teacherReply || '').trim()
  if (current.status !== 'RESOLVED' || !publishedReply) {
    feedback.value = {
      type: 'err',
      text: '请先提交并发布教师解答，再抽取三元组反哺知识图谱。',
    }
    return
  }
  if (typeof learningApi.extractTeacherQaTriples !== 'function') return

  const seq = ++kgRequestSeq
  kgExtracting.value = true
  kgError.value = ''
  kgUpsertReceipt.value = null
  try {
    const res = await learningApi.extractTeacherQaTriples({
      questionId: current.id,
      questionText: current.questionText,
      teacherReply: publishedReply,
      ...(current.knowledgePointHint ? { knowledgePointHint: current.knowledgePointHint } : {}),
      ...(kgSubjectNameInput.value.trim() ? { subjectName: kgSubjectNameInput.value.trim() } : {}),
    })
    if (!active || seq !== kgRequestSeq) return
    kgExtractResult.value = res
    kgTripleDrafts.value = (res.candidates ?? []).map((item, idx) => {
      const blocking = Boolean(item.hasBlockingConflict)
      const existing = Boolean(item.alreadyInGraph)
      return {
        key: item.key || `cand-${idx}`,
        selected: !blocking && !existing && (item.recommended ?? true),
        subject: item.subject || '',
        predicate: item.predicate || '',
        object: item.object || '',
        originalSubject: (item.subject || '').trim(),
        originalPredicate: (item.predicate || '').trim(),
        originalObject: (item.object || '').trim(),
        confidence: Number(item.confidence ?? 0),
        evidenceQuote: item.evidenceQuote || '',
        alreadyInGraph: existing,
        initialBlockingConflict: blocking,
        conflictDetail: item.conflictDetail || '',
        canonicalSubjectSuggestion: item.canonicalSubjectSuggestion || '',
        canonicalObjectSuggestion: item.canonicalObjectSuggestion || '',
      }
    })
  } catch (cause) {
    if (!active || seq !== kgRequestSeq) return
    kgError.value = apiError(cause, '候选三元组抽取服务暂不可用，请稍后重试。')
  } finally {
    if (active && seq === kgRequestSeq) {
      kgExtracting.value = false
    }
  }
}

async function handleUpsertKgTriples() {
  const current = selectedItem.value
  const triplesToSave = validSelectedKgTriples.value
  if (!current || !triplesToSave.length || kgUpserting.value || kgExtracting.value) return
  if (typeof learningApi.upsertTeacherQaTriples !== 'function') return

  const seq = ++kgRequestSeq
  kgUpserting.value = true
  kgError.value = ''
  try {
    const subjectTag = kgSubjectNameInput.value.trim()
    const receipt = await learningApi.upsertTeacherQaTriples(current.id, {
      ...(subjectTag ? { subjectName: subjectTag } : {}),
      triples: triplesToSave.map(item => ({
        subject: item.subject.trim(),
        predicate: item.predicate.trim(),
        object: item.object.trim(),
        ...(item.evidenceQuote.trim() ? { evidenceQuote: item.evidenceQuote.trim() } : {}),
      })),
    })
    if (!active || seq !== kgRequestSeq) return
    kgUpsertReceipt.value = receipt
  } catch (cause) {
    if (!active || seq !== kgRequestSeq) return
    kgError.value = apiError(cause, '写入 Space 3 知识图谱失败，请检查图谱服务状态后重试。')
  } finally {
    if (active && seq === kgRequestSeq) {
      kgUpserting.value = false
    }
  }
}

const selectedItem = computed<AdminUnresolvedQuestionItem | null>(() => {
  if (!summary.value.items.length) return null
  return summary.value.items.find(item => item.id === selectedId.value) || summary.value.items[0] || null
})

interface ConfirmDialogState {
  title: string
  message: string
  confirmLabel: string
  cancelLabel: string
  tone: 'warning' | 'danger' | 'default'
}

const confirmDialogState = ref<ConfirmDialogState | null>(null)
let pendingConfirmResolve: ((confirmed: boolean) => void) | null = null

function requestConfirm(options: ConfirmDialogState): Promise<boolean> {
  if (pendingConfirmResolve !== null) {
    return Promise.resolve(false)
  }
  confirmDialogState.value = options
  return new Promise<boolean>((resolve) => {
    pendingConfirmResolve = resolve
  })
}

function resolveConfirmDialog(confirmed: boolean) {
  const resolver = pendingConfirmResolve
  pendingConfirmResolve = null
  confirmDialogState.value = null
  resolver?.(confirmed)
}

const isDirty = computed(() => {
  if (!selectedItem.value) return false
  return draftReply.value.trim() !== (selectedItem.value.teacherReply || '').trim()
})

useUnsavedChanges(isDirty, {
  message: '当前教师解答尚未保存推送，离开后已输入内容将会丢失，确定离开吗？',
  confirmLeave: () => requestConfirm({
    title: '离开当前页面',
    message: '当前教师解答尚未保存推送，离开后已输入内容将会丢失，确定离开吗？',
    confirmLabel: '确认离开',
    cancelLabel: '继续编辑',
    tone: 'warning',
  }),
})

function formatDateTime(value?: string | null): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}

function syncDraftToSelection(item: AdminUnresolvedQuestionItem | null) {
  draftReply.value = item?.teacherReply || ''
}

async function selectItem(item: AdminUnresolvedQuestionItem) {
  if (submitting.value || item.id === selectedId.value) return
  if (isDirty.value) {
    const confirmed = await requestConfirm({
      title: '切换答疑问题',
      message: '当前回复尚未提交，切换问题将丢失已输入内容，确定切换吗？',
      confirmLabel: '确认切换',
      cancelLabel: '继续编辑',
      tone: 'warning',
    })
    if (!confirmed) return
  }
  selectedId.value = item.id
  feedback.value = null
  resetKgFeedbackPanel()
  syncDraftToSelection(item)
}

async function handleStatusFilterChange(nextStatus: 'ALL' | UnresolvedQuestionStatus) {
  if (submitting.value || statusFilter.value === nextStatus) return
  if (isDirty.value) {
    const confirmed = await requestConfirm({
      title: '切换筛选状态',
      message: '当前回复尚未提交，切换筛选条件将重置列表并丢失未保存内容，确定切换吗？',
      confirmLabel: '确认切换',
      cancelLabel: '继续编辑',
      tone: 'warning',
    })
    if (!confirmed) return
  }
  if (searchDebounceTimer) {
    clearTimeout(searchDebounceTimer)
    searchDebounceTimer = null
  }
  statusFilter.value = nextStatus
  selectedId.value = null
  draftReply.value = ''
  feedback.value = null
  resetKgFeedbackPanel()
  await loadQuestions()
}

async function handleRefresh() {
  if (loading.value || submitting.value) return
  if (isDirty.value) {
    const confirmed = await requestConfirm({
      title: '刷新答疑队列',
      message: '当前回复尚未提交，刷新队列后若问题位置变更可能清空未保存内容，确定刷新吗？',
      confirmLabel: '确认刷新',
      cancelLabel: '继续编辑',
      tone: 'warning',
    })
    if (!confirmed) return
    draftReply.value = ''
  }
  await loadQuestions()
}

async function applyKeywordSearch() {
  const nextKeyword = keywordInput.value
  if (nextKeyword === keyword.value) return
  if (submitting.value) {
    keywordInput.value = keyword.value
    return
  }
  if (isDirty.value) {
    const confirmed = await requestConfirm({
      title: '检索答疑队列',
      message: '当前回复尚未提交，检索将重置队列并清空未保存内容，确定继续检索吗？',
      confirmLabel: '继续检索',
      cancelLabel: '继续编辑',
      tone: 'warning',
    })
    if (!confirmed) {
      keywordInput.value = keyword.value
      return
    }
    draftReply.value = ''
  }
  keyword.value = nextKeyword
  selectedId.value = null
  feedback.value = null
  resetKgFeedbackPanel()
  await loadQuestions()
}

async function loadQuestions() {
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  try {
    const data = await learningApi.adminUnresolvedQuestions({
      status: statusFilter.value,
      keyword: keyword.value,
    })
    if (!active || seq !== requestSeq) return
    const prevSelectedId = selectedId.value
    const prevDirty = isDirty.value
    summary.value = {
      pendingCount: Number(data?.pendingCount ?? 0),
      resolvedCount: Number(data?.resolvedCount ?? 0),
      totalCount: Number(data?.totalCount ?? 0),
      items: Array.isArray(data?.items) ? data.items : [],
    }
    emit('pending-change', summary.value.pendingCount)
    const matchedPrev = prevSelectedId !== null
      ? summary.value.items.find(item => item.id === prevSelectedId) || null
      : null
    if (matchedPrev) {
      selectedId.value = matchedPrev.id
      if (!prevDirty) {
        syncDraftToSelection(matchedPrev)
      }
    } else {
      const nextSelected = summary.value.items[0] || null
      selectedId.value = nextSelected?.id ?? null
      resetKgFeedbackPanel()
      syncDraftToSelection(nextSelected)
      if (prevSelectedId !== null && prevDirty) {
        feedback.value = {
          type: 'err',
          text: '原待答疑问题已离开当前列表，已重置回复草稿以防止错发给其他学生。',
        }
      }
    }
  } catch (cause) {
    if (!active || seq !== requestSeq) return
    error.value = apiError(cause, '学生答疑列表加载失败，请确认管理员权限后重试。')
  } finally {
    if (active && seq === requestSeq) {
      loading.value = false
    }
  }
}

async function submitReply() {
  const current = selectedItem.value
  const replyText = draftReply.value.trim()
  if (!current || submitting.value) return
  if (replyText.length < 2 || replyText.length > 4000) {
    feedback.value = {
      type: 'err',
      text: '教师解答长度需在 2 至 4000 个字符之间。',
    }
    return
  }
  const targetQuestionId = current.id
  submitting.value = true
  feedback.value = null
  try {
    const updated = await learningApi.replyAdminUnresolvedQuestion(targetQuestionId, replyText)
    const wasPending = current.status === 'PENDING'
    const nextItems = summary.value.items.map(item => (item.id === updated.id ? updated : item))
    summary.value = {
      ...summary.value,
      pendingCount: wasPending ? Math.max(0, summary.value.pendingCount - 1) : summary.value.pendingCount,
      resolvedCount: wasPending ? summary.value.resolvedCount + 1 : summary.value.resolvedCount,
      items: statusFilter.value === 'PENDING'
        ? nextItems.filter(item => item.status === 'PENDING')
        : nextItems,
    }
    emit('pending-change', summary.value.pendingCount)
    const afterSelection = summary.value.items.find(item => item.id === updated.id) || summary.value.items[0] || null
    selectedId.value = afterSelection?.id ?? null
    resetKgFeedbackPanel()
    syncDraftToSelection(afterSelection)
    feedback.value = {
      type: 'ok',
      text: `已提交解答给「${updated.studentDisplayName}」，在线学生将立即收到实时推送提醒。`,
    }
  } catch (cause) {
    feedback.value = {
      type: 'err',
      text: apiError(cause, '提交教师解答失败，请稍后重试。'),
    }
  } finally {
    submitting.value = false
  }
}

watch(keywordInput, () => {
  if (searchDebounceTimer) clearTimeout(searchDebounceTimer)
  searchDebounceTimer = setTimeout(() => {
    void applyKeywordSearch()
  }, 240)
})

onMounted(() => {
  void loadQuestions()
})

async function jumpToTeachingFeedback(tab: TeachingFeedbackTargetTab) {
  const current = selectedItem.value
  if (!current || submitting.value) return
  if (isDirty.value) {
    const confirmed = await requestConfirm({
      title: '前往教研反哺工作台',
      message: '当前教师解答草稿尚未提交，跳转后未提交输入将会丢失，确认继续吗？',
      confirmLabel: '确认跳转',
      cancelLabel: '继续编辑',
      tone: 'warning',
    })
    if (!confirmed) return
  }
  const replySummary = (draftReply.value || current.teacherReply || current.aiFallbackAnswer || '').trim()
  const hint = [
    current.knowledgePointHint ? `未覆盖实体：${current.knowledgePointHint}` : 'AI 知识图谱未覆盖提问',
    current.questionText,
  ].filter(Boolean).join(' · ')
  const target = buildTeachingFeedbackRoute(tab, {
    source: 'unresolved',
    knowledgePointName: current.knowledgePointHint || undefined,
    topic: current.questionText,
    mistakeHint: hint,
    referenceSummary: replySummary || undefined,
  })
  // 确认放弃未提交回复后再清空脏状态，防止 router.beforeEach 再次弹出离开确认框
  if (isDirty.value) {
    syncDraftToSelection(current)
  }
  void router?.push(target)
}

onBeforeUnmount(() => {
  active = false
  if (searchDebounceTimer) clearTimeout(searchDebounceTimer)
  resolveConfirmDialog(false)
})
</script>

<template>
  <section class="page-stack unresolved-admin-page" data-testid="unresolved-admin-page">
    <SectionHeading
      v-if="!embedded"
      v-reveal
      title="学生未解决问题答疑台"
      description="受理图谱未覆盖的转交提问并实时推送教师解答"
    />

    <StaggerGroup tag="div" class="unresolved-kpi-grid" :step-ms="45" :max-delay-ms="135" aria-label="学生答疑队列概览">
      <article class="metric-tile">
        <p>待教师解答</p>
        <strong data-testid="unresolved-pending-count">{{ summary.pendingCount }}</strong>
        <span>需优先人工答疑的问题</span>
      </article>
      <article class="metric-tile">
        <p>已解答推送</p>
        <strong data-testid="unresolved-resolved-count">{{ summary.resolvedCount }}</strong>
        <span>已完成解答并推送学生</span>
      </article>
      <article class="metric-tile">
        <p>累计转交问题</p>
        <strong data-testid="unresolved-total-count">{{ summary.totalCount }}</strong>
        <span>全量未覆盖提问留痕</span>
      </article>
    </StaggerGroup>

    <div class="workspace-toolbar unresolved-toolbar">
      <div class="unresolved-filter-group" role="group" aria-label="状态筛选">
        <button
          type="button"
          class="button button-small"
          :class="statusFilter === 'ALL' ? 'button-dark' : 'button-outline'"
          :disabled="submitting"
          data-testid="admin-unresolved-filter-all"
          @click="handleStatusFilterChange('ALL')"
        >
          全部 ({{ summary.totalCount }})
        </button>
        <button
          type="button"
          class="button button-small"
          :class="statusFilter === 'PENDING' ? 'button-dark' : 'button-outline'"
          :disabled="submitting"
          data-testid="admin-unresolved-filter-pending"
          @click="handleStatusFilterChange('PENDING')"
        >
          待处理 ({{ summary.pendingCount }})
        </button>
        <button
          type="button"
          class="button button-small"
          :class="statusFilter === 'RESOLVED' ? 'button-dark' : 'button-outline'"
          :disabled="submitting"
          data-testid="admin-unresolved-filter-resolved"
          @click="handleStatusFilterChange('RESOLVED')"
        >
          已解答 ({{ summary.resolvedCount }})
        </button>
      </div>

      <label class="unresolved-search-box" aria-label="检索学生提问">
        <Search :size="14" aria-hidden="true" />
        <input
          v-model="keywordInput"
          type="search"
          :disabled="submitting"
          placeholder="搜索问题、学生姓名或知识点..."
          data-testid="admin-unresolved-search"
        >
      </label>

      <button
        type="button"
        class="button button-outline button-small"
        :disabled="loading || submitting"
        data-testid="admin-unresolved-refresh"
        @click="handleRefresh"
      >
        <RotateCcw :size="14" aria-hidden="true" />
        <span>刷新队列</span>
      </button>
    </div>

    <p v-if="error" class="admin-message error" role="alert">
      {{ error }}
    </p>

    <ContentSwapStage
      :swap-key="statusFilter"
      :filter-key="keyword.trim()"
      :order="STATUS_FILTER_ORDER"
      variant="slide"
    >
      <ContentSkeleton v-if="loading && !summary.items.length" :rows="4" />

      <div v-else-if="!summary.items.length" class="admin-empty" data-testid="admin-unresolved-empty">
        <MessageCircleQuestion :size="24" aria-hidden="true" />
        <strong>暂无符合条件的学生未解决问题</strong>
        <small>当学生在 AI 助教提问遇到知识图谱未覆盖概念时，系统会自动将问题推送至此工作台。</small>
      </div>

      <div v-else class="unresolved-workbench" :class="{ 'is-refreshing': loading && summary.items.length > 0 }">
        <aside class="unresolved-queue-pane" aria-label="待办问题队列">
          <button
            v-for="item in summary.items"
            :key="item.id"
            type="button"
            class="unresolved-queue-item"
            :class="{ active: selectedItem?.id === item.id }"
            :disabled="submitting"
            :data-testid="`admin-unresolved-item-${item.id}`"
            @click="selectItem(item)"
          >
            <div class="unresolved-queue-head">
              <span class="status-tag" :class="item.status === 'RESOLVED' ? 'completed' : 'draft'">
                <CheckCircle2 v-if="item.status === 'RESOLVED'" :size="12" aria-hidden="true" />
                <Clock3 v-else :size="12" aria-hidden="true" />
                <span>{{ item.status === 'RESOLVED' ? '已解答' : '待处理' }}</span>
              </span>
              <span class="unresolved-queue-time">{{ formatDateTime(item.createdAt) }}</span>
            </div>
            <strong class="unresolved-queue-title">{{ item.questionText }}</strong>
            <div class="unresolved-queue-meta">
              <span>{{ item.studentDisplayName }} (@{{ item.studentUsername }})</span>
              <span v-if="item.knowledgePointHint" class="unresolved-topic-pill">{{ item.knowledgePointHint }}</span>
            </div>
          </button>
        </aside>

        <ContentSwapStage
          :swap-key="selectedId"
          variant="rise"
          class="unresolved-detail-stage"
        >
          <article v-if="selectedItem" class="unresolved-detail-pane" data-testid="admin-unresolved-detail">
        <header class="unresolved-detail-header">
          <div class="unresolved-detail-title-group">
            <span class="status-tag" :class="selectedItem.status === 'RESOLVED' ? 'completed' : 'draft'">
              {{ selectedItem.status === 'RESOLVED' ? '已解答' : '待解答' }}
            </span>
            <span v-if="selectedItem.status === 'RESOLVED'" class="unresolved-read-chip">
              {{ selectedItem.studentRead ? '学生已阅读' : '待学生查收' }}
            </span>
            <span v-if="selectedItem.knowledgePointHint" class="unresolved-topic-pill">
              关联知识点：{{ selectedItem.knowledgePointHint }}
            </span>
          </div>
          <small class="unresolved-detail-meta">
            提问人：{{ selectedItem.studentDisplayName }}（@{{ selectedItem.studentUsername }}） · 提交时间：{{ formatDateTime(selectedItem.createdAt) }}
          </small>
        </header>

        <div class="unresolved-question-box">
          <span class="unresolved-block-label">学生原始提问</span>
          <h2>{{ selectedItem.questionText }}</h2>
        </div>

        <form class="unresolved-reply-form form-section" @submit.prevent="submitReply">
          <TeacherQaCopilotBar
            :key="selectedItem.id"
            :question-id="selectedItem.id"
            :question-text="selectedItem.questionText"
            :knowledge-point-hint="selectedItem.knowledgePointHint"
            :disabled="submitting"
            @apply-draft="(text) => { draftReply = text }"
          />
          <label class="unresolved-reply-label form-label" for="admin-teacher-reply-input">
            <span>教师权威解答（支持 Markdown 排版）<span class="form-required" aria-hidden="true">*</span></span>
            <small v-if="selectedItem.repliedAt">
              最近解答：{{ selectedItem.teacherName || selectedItem.repliedByName || '教师' }} · {{ formatDateTime(selectedItem.repliedAt) }}
            </small>
          </label>
          <textarea
            id="admin-teacher-reply-input"
            v-model="draftReply"
            rows="6"
            maxlength="4000"
            :disabled="submitting"
            placeholder="请输入清晰、可操作的解答内容，例如概念辨析、课程章节点拨与示例说明..."
            data-testid="admin-teacher-reply-input"
          />
          <p class="form-helper">
            需填写 2 至 4000 字（当前 {{ replyLength }} / 4000 字），提交后将立即推送至对应学生端通知。
          </p>
          <div class="unresolved-reply-actions">
            <button
              type="submit"
              class="button button-dark"
              :disabled="submitting || replyLength < 2 || replyLength > 4000"
              data-testid="admin-teacher-reply-submit"
            >
              <span v-if="submitting" class="button-spinner" aria-hidden="true"></span>
              <Send v-else :size="14" aria-hidden="true" />
              <span>{{ submitting ? '正在发送...' : (selectedItem.status === 'RESOLVED' ? '更新解答并再次推送' : '提交解答并实时推送给学生') }}</span>
            </button>
          </div>
        </form>

        <p
          v-if="feedback"
          class="admin-message"
          :class="feedback.type === 'err' ? 'error' : 'success'"
          role="status"
          data-testid="admin-unresolved-feedback"
        >
          {{ feedback.text }}
        </p>

        <div v-if="selectedItem.teacherReply" class="unresolved-preview-box">
          <span class="unresolved-block-label">已发布给学生的解答预览</span>
          <MarkdownContent :content="selectedItem.teacherReply" />
        </div>

        <section class="unresolved-feedback-bar" data-testid="unresolved-feedback-actions" aria-label="教研反哺工作流">
          <div class="unresolved-feedback-copy">
            <strong>教研沉淀与反哺</strong>
            <small>将该高价值疑问一键带入内容工作台进行手工审核编修（仅预填上下文，不自动落库或触发生成）。</small>
          </div>
          <div class="unresolved-feedback-buttons">
            <button
              type="button"
              class="button button-dark button-small"
              :disabled="submitting || kgExtracting || kgUpserting"
              data-testid="unresolved-extract-triples-btn"
              @click="handleExtractKgTriples"
            >
              <span v-if="kgExtracting" class="button-spinner" aria-hidden="true"></span>
              <Network v-else :size="14" aria-hidden="true" />
              <span>{{ kgExtracting ? '正在抽取三元组…' : '抽取三元组反哺图谱' }}</span>
            </button>
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="unresolved-feedback-micro"
              @click="jumpToTeachingFeedback('micro-lessons')"
            >
              草拟针对性微课
            </button>
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="unresolved-feedback-quiz"
              @click="jumpToTeachingFeedback('course')"
            >
              补录巩固题目
            </button>
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="unresolved-feedback-diagnosis"
              @click="jumpToTeachingFeedback('diagnosis')"
            >
              配置错因诊断
            </button>
          </div>
        </section>

        <section
          v-if="showKgFeedbackPanel"
          class="unresolved-kg-panel"
          data-testid="unresolved-kg-feedback-panel"
          aria-label="Space 3 教师答疑知识图谱反哺审校面板"
        >
          <header class="unresolved-kg-head">
            <div class="unresolved-kg-title-row">
              <strong>Space 3 教师答疑图谱审校</strong>
              <span
                v-if="kgExtractResult"
                class="unresolved-kg-badge"
                :class="kgExtractResult.sourceMode === 'LLM_ASSISTED' ? 'unresolved-kg-badge-llm' : 'unresolved-kg-badge-rule'"
              >
                <Sparkles :size="12" aria-hidden="true" />
                <span>{{ kgExtractResult.sourceMode === 'LLM_ASSISTED' ? '智能抽取' : '规则兜底' }}</span>
              </span>
              <span
                v-if="kgExtractResult && !kgExtractResult.graphSnapshotAvailable"
                class="unresolved-kg-badge unresolved-kg-badge-warn"
              >
                存量图谱快照离线（局部拓扑审校）
              </span>
            </div>
            <label class="unresolved-kg-subject-bar">
              <span>所属课程标签（可选）</span>
              <input
                v-model="kgSubjectNameInput"
                type="text"
                maxlength="120"
                :disabled="kgExtracting || kgUpserting"
                placeholder="留空自动关联所属课程"
                data-testid="unresolved-kg-subject-input"
              >
            </label>
          </header>

          <p v-if="kgError" class="admin-message error" role="alert">
            <CircleAlert :size="15" aria-hidden="true" />
            <span>{{ kgError }}</span>
          </p>

          <div
            v-if="kgUpsertReceipt"
            class="unresolved-kg-receipt"
            role="status"
            data-testid="unresolved-kg-upsert-receipt"
          >
            <div class="unresolved-kg-title-row">
              <CheckCircle2 :size="15" aria-hidden="true" />
              <strong>已受控写入 Space {{ kgUpsertReceipt.spaceId }} 演进知识图谱</strong>
            </div>
            <div class="unresolved-kg-receipt-metrics">
              <span>新增关系边：<strong>{{ kgUpsertReceipt.insertedEdges }}</strong></span>
              <span>新增实体节点：<strong>{{ kgUpsertReceipt.insertedVertices }}</strong></span>
              <span>幂等跳过重复边：<strong>{{ kgUpsertReceipt.skippedDuplicates }}</strong></span>
              <span>溯源文档：<strong>{{ kgUpsertReceipt.sourceDocument }}</strong></span>
            </div>
            <ul v-if="kgUpsertReceipt.failedItems?.length" class="unresolved-kg-failed-list">
              <li v-for="(fItem, fIdx) in kgUpsertReceipt.failedItems" :key="fIdx">
                {{ fItem.subject }} — {{ fItem.predicate }} → {{ fItem.object }}：{{ fItem.reason }}
              </li>
            </ul>
          </div>

          <div v-if="kgExtractResult && !kgTripleDrafts.length" class="unresolved-kg-empty">
            未从当前解答中提取到满足规范的短实体三元组，请补充更明确的概念关系表述后重新抽取。
          </div>

          <div v-else-if="kgTripleDrafts.length" class="unresolved-kg-list">
            <article
              v-for="(row, idx) in kgTripleDrafts"
              :key="row.key"
              class="unresolved-kg-item"
              :class="{
                'unresolved-kg-item-conflict': isRowBlockingConflict(row),
                'unresolved-kg-item-existing': row.alreadyInGraph && !isRowBlockingConflict(row),
              }"
              :data-testid="`unresolved-kg-row-${idx}`"
            >
              <div class="unresolved-kg-item-top">
                <label class="unresolved-kg-check-label">
                  <input
                    v-model="row.selected"
                    type="checkbox"
                    :disabled="kgUpserting || isRowBlockingConflict(row)"
                    :data-testid="`kg-triple-check-${idx}`"
                  >
                  <span>纳入反哺入库（置信度 {{ Math.round(row.confidence * 100) }}%）</span>
                </label>
                <div class="unresolved-kg-status-pills">
                  <span v-if="row.alreadyInGraph" class="unresolved-kg-pill unresolved-kg-pill-existing">
                    图谱已存在
                  </span>
                  <span v-if="isRowBlockingConflict(row)" class="unresolved-kg-pill unresolved-kg-pill-conflict">
                    拓扑阻断冲突
                  </span>
                  <span v-else-if="!row.alreadyInGraph" class="unresolved-kg-pill unresolved-kg-pill-ok">
                    拓扑校验通过
                  </span>
                </div>
              </div>

              <div class="unresolved-kg-fields">
                <label class="unresolved-kg-field">
                  <span>主语实体</span>
                  <input
                    v-model="row.subject"
                    type="text"
                    maxlength="200"
                    :disabled="kgUpserting"
                    :data-testid="`kg-triple-subject-${idx}`"
                    @input="handleKgFieldEdit(row)"
                  >
                </label>
                <label class="unresolved-kg-field">
                  <span>关系谓词</span>
                  <input
                    v-model="row.predicate"
                    type="text"
                    maxlength="120"
                    :disabled="kgUpserting"
                    :data-testid="`kg-triple-predicate-${idx}`"
                    @input="handleKgFieldEdit(row)"
                  >
                </label>
                <label class="unresolved-kg-field">
                  <span>宾语实体</span>
                  <input
                    v-model="row.object"
                    type="text"
                    maxlength="200"
                    :disabled="kgUpserting"
                    :data-testid="`kg-triple-object-${idx}`"
                    @input="handleKgFieldEdit(row)"
                  >
                </label>
              </div>

              <div
                v-if="(row.canonicalSubjectSuggestion && row.canonicalSubjectSuggestion !== row.subject.trim()) || (row.canonicalObjectSuggestion && row.canonicalObjectSuggestion !== row.object.trim())"
                class="unresolved-kg-canonical-row"
              >
                <button
                  v-if="row.canonicalSubjectSuggestion && row.canonicalSubjectSuggestion !== row.subject.trim()"
                  type="button"
                  class="unresolved-kg-canonical-btn"
                  :disabled="kgUpserting"
                  :data-testid="`kg-adopt-subject-${idx}`"
                  @click="adoptCanonicalSubject(row)"
                >
                  一键采纳规范实体（主语 → {{ row.canonicalSubjectSuggestion }}）
                </button>
                <button
                  v-if="row.canonicalObjectSuggestion && row.canonicalObjectSuggestion !== row.object.trim()"
                  type="button"
                  class="unresolved-kg-canonical-btn"
                  :disabled="kgUpserting"
                  :data-testid="`kg-adopt-object-${idx}`"
                  @click="adoptCanonicalObject(row)"
                >
                  一键采纳规范实体（宾语 → {{ row.canonicalObjectSuggestion }}）
                </button>
              </div>

              <p v-if="row.evidenceQuote" class="unresolved-kg-quote">
                依据摘录：「{{ row.evidenceQuote }}」
              </p>

              <p v-if="rowConflictMessage(row)" class="unresolved-kg-conflict-alert" role="alert">
                <CircleAlert :size="14" aria-hidden="true" />
                <span>{{ rowConflictMessage(row) }}</span>
              </p>
            </article>
          </div>

          <footer v-if="kgTripleDrafts.length" class="unresolved-kg-footer">
            <small>
              已勾选 {{ validSelectedKgTriples.length }} / {{ kgTripleDrafts.length }} 条可入库三元组（溯源标记为 教师答疑#{{ selectedItem.id }}，严格物理隔离 Space 1/2）
            </small>
            <button
              type="button"
              class="button button-dark button-small"
              :disabled="kgUpserting || kgExtracting || validSelectedKgTriples.length === 0"
              data-testid="unresolved-upsert-triples-btn"
              @click="handleUpsertKgTriples"
            >
              <span v-if="kgUpserting" class="button-spinner" aria-hidden="true"></span>
              <CheckCircle2 v-else :size="14" aria-hidden="true" />
              <span>{{ kgUpserting ? '正在写入 Space 3…' : '确认写入 Space 3 图谱' }}</span>
            </button>
          </footer>
        </section>
          </article>
        </ContentSwapStage>
      </div>
    </ContentSwapStage>
    <ConfirmDialog
      :open="Boolean(confirmDialogState)"
      :title="confirmDialogState?.title || ''"
      :message="confirmDialogState?.message || ''"
      :confirm-label="confirmDialogState?.confirmLabel || '确认'"
      :cancel-label="confirmDialogState?.cancelLabel || '取消'"
      :tone="confirmDialogState?.tone || 'warning'"
      @confirm="resolveConfirmDialog(true)"
      @cancel="resolveConfirmDialog(false)"
    />
  </section>
</template>

<style scoped>
.unresolved-admin-page {
  min-width: 0;
}

.unresolved-kpi-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.unresolved-kpi-grid .metric-tile {
  min-width: 0;
  padding: var(--card-padding);
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}

.unresolved-toolbar {
  justify-content: space-between;
}

.unresolved-filter-group {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
  font-variant-numeric: tabular-nums;
}

.unresolved-search-box {
  display: inline-flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 8px;
  min-width: 0;
  flex: 1 1 240px;
  max-width: 360px;
  min-height: var(--control-height-small);
  padding: 0 12px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  color: var(--text-subtle);
  transition: border-color var(--motion), box-shadow var(--motion);
}

.unresolved-search-box:hover {
  border-color: var(--border-strong);
}

.unresolved-search-box:focus-within {
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
  outline: 2px solid transparent;
  outline-offset: 0;
}

.unresolved-search-box > svg {
  flex: none;
  pointer-events: none;
}

.unresolved-search-box input {
  flex: 1 1 auto;
  width: auto;
  min-width: 0;
  min-height: calc(var(--control-height-small) - 2px);
  padding: 0;
  border: 0;
  border-radius: 0;
  outline: 0;
  background: transparent;
  box-shadow: none;
  font-size: var(--fs-small);
  color: var(--text);
}

.unresolved-search-box input:is(:hover, :focus, :focus-visible, :-moz-ui-invalid) {
  border: 0;
  outline: 0;
  box-shadow: none;
  background: transparent;
}

.unresolved-search-box input:is(:autofill, :-webkit-autofill, :-webkit-autofill:hover, :-webkit-autofill:focus) {
  -webkit-text-fill-color: var(--text);
  -webkit-box-shadow: 0 0 0 1000px var(--surface) inset;
  box-shadow: 0 0 0 1000px var(--surface) inset;
  caret-color: var(--text);
}

.unresolved-workbench {
  display: grid;
  grid-template-columns: minmax(260px, 340px) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.unresolved-queue-pane {
  display: grid;
  gap: 8px;
  max-height: 640px;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-right: 2px;
}

.unresolved-queue-item {
  display: grid;
  gap: 6px;
  width: 100%;
  min-width: 0;
  padding: 12px 16px;
  text-align: left;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  cursor: pointer;
  overflow-wrap: anywhere;
  transition: border-color var(--motion), background-color var(--motion);
}

.unresolved-queue-item:hover {
  background: var(--surface-soft);
  border-color: var(--border-focus);
}

.unresolved-queue-item.active {
  background: var(--accent-soft);
  border-color: var(--accent);
}

.unresolved-queue-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.unresolved-queue-head .status-tag {
  gap: 4px;
}

.unresolved-queue-time {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.unresolved-queue-title {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.unresolved-queue-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.unresolved-topic-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  background: var(--surface-tint);
  color: var(--text-muted);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.unresolved-detail-stage {
  min-width: 0;
}

.unresolved-detail-pane {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: 20px 24px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
  overflow-wrap: anywhere;
}

.unresolved-detail-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-soft);
}

.unresolved-detail-title-group {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.unresolved-read-chip {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.unresolved-detail-meta {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.unresolved-block-label {
  display: block;
  margin-bottom: 6px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 650;
}

.unresolved-question-box h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.unresolved-reply-form {
  display: grid;
  gap: 8px;
}

.unresolved-reply-label {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.unresolved-reply-label small {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 400;
  font-variant-numeric: tabular-nums;
}

.unresolved-reply-form textarea {
  width: 100%;
  min-height: 132px;
  padding: 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font: inherit;
  font-size: var(--fs-body);
  line-height: 1.6;
}

.unresolved-reply-form textarea:focus {
  outline: none;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
}

.unresolved-reply-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

.unresolved-preview-box {
  min-width: 0;
  padding: 16px;
  background: var(--accent-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.unresolved-feedback-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-sm);
}

.unresolved-feedback-copy {
  display: grid;
  gap: 3px;
  min-width: 0;
  flex: 1 1 260px;
}

.unresolved-feedback-copy strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.unresolved-feedback-copy small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.unresolved-feedback-buttons {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.unresolved-kg-panel {
  display: grid;
  gap: 14px;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.unresolved-kg-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
}

.unresolved-kg-title-row {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-body);
}

.unresolved-kg-badge,
.unresolved-kg-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.unresolved-kg-badge-llm,
.unresolved-kg-pill-ok {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.unresolved-kg-badge-rule,
.unresolved-kg-pill-existing {
  color: var(--info-strong);
  background: var(--info-soft);
}

.unresolved-kg-badge-warn,
.unresolved-kg-pill-conflict {
  color: var(--danger);
  background: var(--danger-soft);
}

.unresolved-kg-subject-bar {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.unresolved-kg-subject-bar input {
  width: 180px;
  min-height: var(--control-height-small);
  padding: 4px 10px;
  font-size: var(--fs-caption);
}

.unresolved-kg-list {
  display: grid;
  gap: 10px;
}

.unresolved-kg-item {
  display: grid;
  gap: 10px;
  min-width: 0;
  padding: 12px 14px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.unresolved-kg-item-conflict {
  border-color: var(--danger-border);
  background: color-mix(in srgb, var(--danger-soft) 55%, var(--surface));
}

.unresolved-kg-item-existing {
  border-color: var(--border-soft);
}

.unresolved-kg-item-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.unresolved-kg-check-label {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
}

.unresolved-kg-status-pills {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
}

.unresolved-kg-fields {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.unresolved-kg-field {
  display: grid;
  gap: 4px;
  min-width: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.unresolved-kg-field input {
  width: 100%;
  min-height: var(--control-height-small);
  padding: 5px 10px;
  font-size: var(--fs-small);
}

.unresolved-kg-canonical-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.unresolved-kg-canonical-btn {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  padding: 3px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), color var(--motion);
}

.unresolved-kg-canonical-btn:hover:not(:disabled) {
  background: color-mix(in srgb, var(--accent) 18%, var(--surface));
}

.unresolved-kg-quote {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.unresolved-kg-conflict-alert {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  padding: 6px 10px;
  color: var(--danger);
  background: var(--danger-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.unresolved-kg-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.unresolved-kg-footer small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.unresolved-kg-receipt {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 26%, transparent);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.unresolved-kg-receipt-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
  font-size: var(--fs-caption);
}

.unresolved-kg-failed-list {
  margin: 0;
  padding-left: 18px;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.unresolved-kg-empty {
  padding: 14px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  text-align: center;
}

@media (max-width: 900px) {
  .unresolved-kg-fields {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 900px) {
  .unresolved-kpi-grid {
    grid-template-columns: 1fr;
  }

  .unresolved-workbench {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .unresolved-detail-pane,
  .unresolved-preview-box {
    padding: var(--card-padding);
  }

  .unresolved-search-box {
    max-width: 100%;
    flex-basis: 100%;
  }
}
</style>
