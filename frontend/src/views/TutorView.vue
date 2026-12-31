<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Database, Download, FolderKanban, GraduationCap, MessageCircleQuestion, MessageSquare, MessageSquareText, Network, PanelLeftOpen, Plus, Settings, Sparkles, Volume2, VolumeX, X } from '@lucide/vue'
import { useRoute, useRouter } from 'vue-router'
import { apiError, learningApi } from '../api/client'
import { clearTutorUserScopedStorage } from '../composables/useTutorSessionLifecycle'
import type { TutorSession, StreamAskAttachmentPayload } from '../api/tutor'
import type { TutorUploadedAttachment, TutorAttachmentCategory } from '../api/files'
import type {
  AgentCheckpointSummary,
  AgentLoopTransitionEvent,
  AgentSteerAction,
  Course,
  EpisodicMemorySnapshot,
  FaithfulnessAuditView,
  FaithfulnessPatchView,
  HitlProposalItem,
  KnowledgePoint,
  LocalFileContextPayload,
  MetacognitiveScaffoldView,
  PedagogicalOverrideMode,
  SaveWorkspaceNotePayload,
  SaveWorkspaceNoteResponse,
  StudentUnresolvedQuestion,
  TutorAgentTraceStep,
  TutorExecutionPlan,
  TutorExecutionPlanStep,
  TutorHintResult,
  TutorIntentRoute,
  UnresolvedTriageResult,
  WorkspaceFileListResponse,
  WorkspaceSseUpdate,
} from '../api/types'
import {
  useLocalDirectoryWorkspace,
  type AttachedLocalFile,
  type WorkspaceLocalSyncStatus,
} from '../composables/useLocalDirectoryWorkspace'
import { useSession } from '../state/session'
import { useTeacherReplyNotifications } from '../composables/useTeacherReplyNotifications'
import { useTutorAvatarPrefs } from '../composables/useTutorAvatarPrefs'
import { useTutorSpeechQueue } from '../composables/useTutorSpeechQueue'
import {
  formatQualifierKindLabel,
  formatTripleProvenanceSource,
  type NormalizedCitationTriple,
} from '../domain/citationAlignment'
import {
  LOCKED_TUTOR_MODE,
  expandedHintLevelsInTurn,
  hasHintLevelInLatestTurn,
  stripLegacyModePrefix,
  type TutorAnswerResult,
  type TutorAttachmentSummary,
  type TutorChatMessage,
  type TutorContextChip,
  type TutorLocalFileSummary,
  type TutorQuickPrompt,
} from '../domain/tutorChat'
import { contextFromQuery, graphHref, type LearningContext } from '../domain/learningContext'
import { downloadBlobDelayed, triggerMarkdownDownload } from '../domain/studyExport'
import { buildTutorConversationMarkdown } from '../domain/tutorExport'
import { createRafTextBuffer } from '../domain/rafTextBuffer'
import LearningContextActions from '../components/LearningContextActions.vue'
import TutorConversationList from '../components/TutorConversationList.vue'
import TutorMessageList from '../components/TutorMessageList.vue'
import TutorComposer from '../components/TutorComposer.vue'
import TutorAvatarStage, { type AvatarSkinEntry, type AvatarState } from '../components/TutorAvatarStage.vue'
import { DEFAULT_AVATAR_SKINS } from '../domain/avatarRig'
import { vSquashTrack } from '../directives/vSquashTrack'
const TutorAvatarSettingsModal = defineAsyncComponent(() => import('../components/TutorAvatarSettingsModal.vue'))
const FeynmanTeachBackPanel = defineAsyncComponent(() => import('../components/FeynmanTeachBackPanel.vue'))
const TutorDebateSandboxPanel = defineAsyncComponent(() => import('../components/TutorDebateSandboxPanel.vue'))
const TutorTeacherQaPanel = defineAsyncComponent(() => import('../components/TutorTeacherQaPanel.vue'))
const TutorWorkspaceDrawer = defineAsyncComponent(() => import('../components/TutorWorkspaceDrawer.vue'))
import TutorEpisodicMemoryPopover from '../components/TutorEpisodicMemoryPopover.vue'
import ConfirmDialog from '../components/ConfirmDialog.vue'

type TutorActivity = 'chat' | 'feynman' | 'teacher' | 'debate'

const route = useRoute()
const router = useRouter()

const queryValue = (value: unknown) => typeof value === 'string' ? value : Array.isArray(value) ? String(value[0] || '') : ''
const initialEntity = queryValue(route.query.entity)
const initialPrompt = queryValue(route.query.prompt).trim()
const initialActivityQuery = queryValue(route.query.activity)
const activeActivity = ref<TutorActivity>(
  initialActivityQuery === 'feynman'
    ? 'feynman'
    : initialActivityQuery === 'teacher'
      ? 'teacher'
      : initialActivityQuery === 'debate'
        ? 'debate'
        : 'chat',
)
const feynmanReferenceExcerpt = computed(() => queryValue(route.query.prompt).trim())

watch(
  () => route.query.activity,
  (next) => {
    const mode = queryValue(next)
    if (mode === 'feynman' || mode === 'chat' || mode === 'teacher' || mode === 'debate') {
      activeActivity.value = mode
    }
  },
)

const resolvedCourseId = computed(() => {
  const raw = queryValue(route.query.courseId)
  return raw && /^[1-9]\d*$/.test(raw) ? Number(raw) : undefined
})

const initialFeynmanTopic = computed(() => {
  const entity = queryValue(route.query.entity).trim()
  return entity || resolvedPointName.value.trim()
})

function hasRouteLearningContext(): boolean {
  return Boolean(
    queryValue(route.query.entity) ||
    queryValue(route.query.knowledgePointId) ||
    queryValue(route.query.courseId) ||
    queryValue(route.query.sectionId) ||
    queryValue(route.query.prompt)
  )
}

function shouldCollapseSidebarByDefault(): boolean {
  const narrowDesktopOrSmaller = typeof window !== 'undefined' && window.innerWidth < 1360
  return narrowDesktopOrSmaller || hasRouteLearningContext()
}

const question = ref(initialPrompt || (initialEntity ? '请解释「' + initialEntity + '」的核心概念及相关知识。' : ''))
const resolvedPointName = ref('')
const contextDismissed = ref(false)
const loading = ref(false)
const streamingAnswer = ref('')
const streamingEvidence = ref<{ triples?: unknown[] } | null>(null)
const streamingStage = ref<'idle' | 'connecting' | 'orchestrating' | 'routing' | 'knowledge' | 'planning' | 'generating' | 'streaming' | 'done'>('idle')
const streamingHintText = ref('')
const streamingHintLevel = ref<number | null>(null)
const streamingHintStage = ref<'idle' | 'retrieving' | 'generating'>('idle')
const streamingHintEvidenceCount = ref(0)
const streamingHintAnalysisOpen = ref(false)
const streamingAgentTrace = ref<TutorAgentTraceStep[]>([])
const streamingIntentRoute = ref<TutorIntentRoute | null>(null)
const streamingExecutionPlan = ref<TutorExecutionPlan | null>(null)
const streamingScaffold = ref<MetacognitiveScaffoldView | null>(null)
const streamingFaithfulnessAudit = ref<FaithfulnessAuditView | null>(null)
const streamingFaithfulnessPatch = ref<FaithfulnessPatchView | null>(null)
const unlockedL3HintKeys = ref<string[]>([])
const expandedL3AnalysisKeys = ref<string[]>([])
const hintStreamBuffer = createRafTextBuffer((chunk) => {
  streamingHintText.value += chunk
})
const answerStreamBuffer = createRafTextBuffer((chunk) => {
  streamingAnswer.value += chunk
})
const streamingHitlProposals = ref<HitlProposalItem[]>([])
const activeRunId = ref('')
const streamingLoopState = ref<string | null>(null)
const streamingLoopStep = ref(0)
const streamingStopReason = ref<string | null>(null)
const streamingLoopTransitions = ref<AgentLoopTransitionEvent[]>([])
const streamingCheckpoints = ref<AgentCheckpointSummary[]>([])
const steerBusy = ref(false)
const steerFeedback = ref('')
const steerError = ref('')
const resumingRunId = ref('')
const resumeErrorByRunId = ref<Record<string, string>>({})
const checkpointsByRunId = ref<Record<string, AgentCheckpointSummary[]>>({})
const checkpointsLoadingByRunId = ref<Record<string, boolean>>({})
const checkpointsErrorByRunId = ref<Record<string, string>>({})
const hitlProposalOverrides = ref<Record<string, HitlProposalItem>>({})
const hitlBusyIds = ref<Record<string, boolean>>({})
const hitlErrorById = ref<Record<string, string>>({})
const intentHint = ref('')
const error = ref('')
const failedQuestion = ref('')
const pendingAttachments = ref<TutorUploadedAttachment[]>([])
const failedAttachments = ref<TutorUploadedAttachment[]>([])
const failedLocalFiles = ref<AttachedLocalFile[]>([])
const uploadingFiles = ref(false)
const uploadError = ref('')

const sessionState = useSession()
const currentUserId = computed(() => {
  const uid = sessionState.user.value?.id
  if (uid != null && String(uid).trim()) return String(uid).trim()
  if (typeof window !== 'undefined') {
    const raw = window.localStorage.getItem('slp-user-id')
    if (raw && raw.trim()) return raw.trim()
  }
  return null
})
const localDirectory = useLocalDirectoryWorkspace()
const attachedLocalFilenames = computed(() =>
  localDirectory.attachedLocalFiles.value.map(item => item.filename),
)

const MAX_UPLOAD_ATTACHMENTS = 5

function revokeAttachmentPreview(item: TutorUploadedAttachment) {
  if (item.previewUrl && typeof URL !== 'undefined' && typeof URL.revokeObjectURL === 'function') {
    URL.revokeObjectURL(item.previewUrl)
  }
}

function clearPendingAttachments(revoke = true) {
  if (revoke) {
    for (const item of pendingAttachments.value) {
      revokeAttachmentPreview(item)
    }
  }
  pendingAttachments.value = []
  uploadError.value = ''
}

function clearFailedAttachments() {
  for (const item of failedAttachments.value) {
    revokeAttachmentPreview(item)
  }
  failedAttachments.value = []
}

function revokeAttachmentList(items: TutorUploadedAttachment[]) {
  for (const item of items) {
    revokeAttachmentPreview(item)
  }
}

function inferAttachmentCategory(file: File): TutorAttachmentCategory {
  const ext = (file.name.split('.').pop() || '').toLowerCase()
  if (ext === 'docx' || ext === 'doc') return 'word'
  if (ext === 'pdf') return 'pdf'
  if (ext === 'pptx' || ext === 'ppt') return 'ppt'
  if (['xlsx', 'xlsm', 'xls', 'csv', 'tsv'].includes(ext)) return 'excel'
  if (file.type.startsWith('image/') || ['png', 'jpg', 'jpeg', 'webp', 'bmp', 'gif'].includes(ext)) return 'image'
  if (['json', 'yaml', 'yml', 'xml', 'sql', 'java', 'py', 'ts', 'tsx', 'js', 'jsx', 'vue', 'html', 'css', 'c', 'cpp', 'h', 'sh', 'ps1'].includes(ext)) {
    return 'code'
  }
  return 'text'
}

async function handleAddFiles(files: File[]) {
  if (!files.length || loading.value || hintLoading.value) return
  uploadError.value = ''

  const activeCount = pendingAttachments.value.filter(item => item.status !== 'error').length
  const localCount = localDirectory.attachedLocalFiles.value.length
  const availableSlots = MAX_UPLOAD_ATTACHMENTS - activeCount - localCount
  if (availableSlots <= 0) {
    uploadError.value = `上传附件与本机引用文件合计最多支持 ${MAX_UPLOAD_ATTACHMENTS} 个，请先移除部分条目。`
    return
  }

  const chosen = files.slice(0, availableSlots)
  if (files.length > availableSlots) {
    uploadError.value = `最多支持 ${MAX_UPLOAD_ATTACHMENTS} 个附件，已忽略超出部分。`
  }

  const placeholders = chosen.map((file, idx) => {
    const ext = (file.name.split('.').pop() || '').toLowerCase()
    const category = inferAttachmentCategory(file)
    const previewUrl =
      category === 'image' && typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function'
        ? URL.createObjectURL(file)
        : undefined
    const placeholder: TutorUploadedAttachment = {
      id: `pending-${Date.now()}-${idx}-${Math.random().toString(36).slice(2, 7)}`,
      name: file.name || '未命名文件',
      extension: ext,
      category,
      mimeType: file.type || 'application/octet-stream',
      sizeBytes: file.size,
      charCount: 0,
      truncated: false,
      summaryHint: '正在解析...',
      extractedText: '',
      status: 'parsing',
      previewUrl,
    }
    return { file, placeholder }
  })

  pendingAttachments.value = [
    ...pendingAttachments.value.filter(item => item.status !== 'error'),
    ...placeholders.map(entry => entry.placeholder),
  ]

  uploadingFiles.value = true
  try {
    await Promise.all(
      placeholders.map(async ({ file, placeholder }) => {
        try {
          const parsedList = await learningApi.parseTutorFiles([file])
          const parsed = parsedList[0]
          if (!parsed) throw new Error('未能解析文件内容')
          pendingAttachments.value = pendingAttachments.value.map(item =>
            item.id === placeholder.id
              ? { ...parsed, status: 'ready', previewUrl: placeholder.previewUrl }
              : item
          )
        } catch (cause) {
          const msg = apiError(cause, '文件解析失败')
          pendingAttachments.value = pendingAttachments.value.map(item =>
            item.id === placeholder.id ? { ...item, status: 'error', error: msg } : item
          )
        }
      })
    )
  } finally {
    uploadingFiles.value = pendingAttachments.value.some(item => item.status === 'parsing')
  }
}

function handleRemoveAttachment(id: string) {
  const target = pendingAttachments.value.find(item => item.id === id)
  if (target) revokeAttachmentPreview(target)
  pendingAttachments.value = pendingAttachments.value.filter(item => item.id !== id)
  if (!pendingAttachments.value.length) uploadError.value = ''
}

const sessions = ref<TutorSession[]>([])
const sessionId = ref<number | null>(null)
const messages = ref<TutorChatMessage[]>([])
const historyError = ref('')
const hintLoading = ref(false)
const failedAsHint = ref(false)
const inspectedCitation = ref<{
  index: number
  entity: string
  triple: NormalizedCitationTriple
  allTriples: NormalizedCitationTriple[]
} | null>(null)
const workspaceDrawerOpen = ref(false)
const workspaceLoading = ref(false)
const workspaceError = ref('')
const workspaceData = ref<WorkspaceFileListResponse | null>(null)
const workspaceHighlightFilename = ref('')
const workspaceDownloading = ref(false)
const workspaceDeletingFilename = ref('')
const workspaceSavingNote = ref(false)
const workspaceSaveNoteResult = ref<SaveWorkspaceNoteResponse | null>(null)
const workspaceSaveNoteError = ref('')
const workspaceCourses = ref<Course[]>([])
const workspacePoints = ref<KnowledgePoint[]>([])
const workspaceSyncStatuses = ref<Record<string, WorkspaceLocalSyncStatus>>({})
let workspaceLoadSeq = 0
let workspaceSyncSeq = 0

const workspaceFileCount = computed(() => workspaceData.value?.fileCount ?? 0)
const activeRightDrawerWidth = computed(() => {
  if (activeActivity.value !== 'chat') return 0
  if (inspectedCitation.value) return 328
  return 0
})
const defaultWorkspacePointId = computed(() => {
  const raw = queryValue(route.query.knowledgePointId)
  return raw && /^[1-9]\d*$/.test(raw) ? Number(raw) : undefined
})

function clearWorkspaceState() {
  workspaceLoadSeq++
  workspaceSyncSeq++
  workspaceDrawerOpen.value = false
  workspaceLoading.value = false
  workspaceError.value = ''
  workspaceData.value = null
  workspaceSyncStatuses.value = {}
  workspaceHighlightFilename.value = ''
  workspaceDownloading.value = false
  workspaceDeletingFilename.value = ''
  workspaceSavingNote.value = false
  workspaceSaveNoteResult.value = null
  workspaceSaveNoteError.value = ''
  workspaceCourses.value = []
  workspacePoints.value = []
}

async function refreshWorkspaceSyncStatuses() {
  const seq = ++workspaceSyncSeq
  const files = workspaceData.value?.files || []
  if (!files.length || !localDirectory.isMounted.value) {
    workspaceSyncStatuses.value = {}
    return
  }
  const next = await localDirectory.computeWorkspaceSyncStatuses(files)
  if (seq !== workspaceSyncSeq) return
  workspaceSyncStatuses.value = next
}

watch(
  [workspaceData, localDirectory.localFiles, localDirectory.isMounted],
  () => {
    void refreshWorkspaceSyncStatuses()
  },
)

let sessionEpoch = 0
let unresolvedLoadSeq = 0

watch(currentUserId, (nextUserId, prevUserId) => {
  if (nextUserId !== prevUserId) {
    resetAllTutorState()
    sessionStepHints.value = loadStepHintSessions(nextUserId)
    void localDirectory.bindSessionScope(nextUserId || null, null)
  }
})

async function loadWorkspaceCatalogs() {
  if (workspaceCourses.value.length && workspacePoints.value.length) return
  try {
    const [coursesRes, pointsRes] = await Promise.allSettled([
      learningApi.courses?.(),
      learningApi.knowledgePoints?.(),
    ])
    if (coursesRes.status === 'fulfilled' && Array.isArray(coursesRes.value)) {
      workspaceCourses.value = coursesRes.value
    }
    if (pointsRes.status === 'fulfilled' && Array.isArray(pointsRes.value)) {
      workspacePoints.value = pointsRes.value
    }
  } catch {
    // 课程与知识点下拉加载失败时保持安全空列表
  }
}

async function loadWorkspaceFiles(targetSessionId = sessionId.value) {
  if (!targetSessionId || !learningApi.listWorkspaceFiles) {
    workspaceData.value = null
    return
  }
  const seq = ++workspaceLoadSeq
  workspaceLoading.value = true
  workspaceError.value = ''
  try {
    const res = await learningApi.listWorkspaceFiles(String(targetSessionId))
    if (seq !== workspaceLoadSeq) return
    workspaceData.value = res
  } catch (e) {
    if (seq !== workspaceLoadSeq) return
    workspaceError.value = apiError(e, '读取学习产物工作区失败')
  } finally {
    if (seq === workspaceLoadSeq) {
      workspaceLoading.value = false
    }
  }
}

function openWorkspaceDrawer() {
  inspectedCitation.value = null
  workspaceDrawerOpen.value = true
  workspaceSaveNoteResult.value = null
  workspaceSaveNoteError.value = ''
  void loadWorkspaceCatalogs()
  void loadWorkspaceFiles(sessionId.value)
  if (localDirectory.isMounted.value && !localDirectory.needsPermissionRestore.value) {
    void localDirectory.refreshLocalFilesSilent()
  }
}

function toggleWorkspaceDrawer() {
  if (workspaceDrawerOpen.value) {
    workspaceDrawerOpen.value = false
    return
  }
  openWorkspaceDrawer()
}

async function handleWorkspaceDownload(filename: string) {
  if (!sessionId.value || !learningApi.downloadWorkspaceFile || workspaceDownloading.value) return
  workspaceDownloading.value = true
  try {
    const blob = await learningApi.downloadWorkspaceFile(String(sessionId.value), filename)
    downloadBlobDelayed(blob, filename)
    showCopyFeedback('ok', `已导出「${filename}」`)
  } catch (e) {
    showCopyFeedback('err', apiError(e, '文件下载失败'))
  } finally {
    workspaceDownloading.value = false
  }
}

async function handleWorkspaceDelete(filename: string) {
  if (!sessionId.value || !filename || !learningApi.deleteWorkspaceFile || workspaceDeletingFilename.value) return
  const delSeq = ++workspaceLoadSeq
  workspaceDeletingFilename.value = filename
  try {
    const updated = await learningApi.deleteWorkspaceFile(String(sessionId.value), filename)
    if (delSeq !== workspaceLoadSeq) return
    workspaceData.value = updated
    if (workspaceHighlightFilename.value === filename) {
      workspaceHighlightFilename.value = ''
    }
    const pending = localDirectory.pendingWrite.value
    if (pending && (pending.sourceFilename === filename || pending.filename === filename)) {
      localDirectory.cancelPendingWrite()
    }
    showCopyFeedback('ok', `已删除「${filename}」`)
  } catch (e) {
    if (delSeq !== workspaceLoadSeq) return
    showCopyFeedback('err', apiError(e, '删除学习产物失败'))
  } finally {
    if (delSeq === workspaceLoadSeq || workspaceDeletingFilename.value === filename) {
      workspaceDeletingFilename.value = ''
    }
  }
}

async function handleWorkspaceSaveNote(payload: { filename: string; request: SaveWorkspaceNotePayload }) {
  if (!sessionId.value || !learningApi.saveWorkspaceFileToNote || workspaceSavingNote.value) return
  const epoch = sessionEpoch
  workspaceSavingNote.value = true
  workspaceSaveNoteResult.value = null
  workspaceSaveNoteError.value = ''
  try {
    const res = await learningApi.saveWorkspaceFileToNote(String(sessionId.value), payload.filename, payload.request)
    if (epoch !== sessionEpoch) return
    workspaceSaveNoteResult.value = res
    showCopyFeedback('ok', '已转存到个人学习笔记')
  } catch (e) {
    if (epoch !== sessionEpoch) return
    workspaceSaveNoteError.value = apiError(e, '转存学习笔记失败，请检查课程与知识点选择')
  } finally {
    if (epoch === sessionEpoch) {
      workspaceSavingNote.value = false
    }
  }
}

function handleAttachLocalFile(filename: string) {
  const activeUploadCount = pendingAttachments.value.filter(item => item.status !== 'error').length
  void localDirectory.attachLocalFileToPrompt(filename, activeUploadCount)
}

function handlePreviewLocalWrite(payload: { filename: string; content: string }) {
  void localDirectory.prepareLocalWritePreview(payload.filename, payload.content)
}

function handleChangeLocalWriteTarget(targetFilename: string) {
  void localDirectory.switchPendingWriteTarget(targetFilename)
}

function openWorkspaceNoteTarget(targetPath: string) {
  const safePath = String(targetPath || '').trim()
  if (!safePath.startsWith('/') || safePath.startsWith('//')) return
  void router.push(safePath)
}

function openCitationInspector(payload: {
  index: number
  triple: NormalizedCitationTriple
  allTriples: NormalizedCitationTriple[]
  entity?: string
}) {
  workspaceDrawerOpen.value = false
  inspectedCitation.value = {
    index: payload.index,
    entity: payload.entity || payload.triple.subject,
    triple: payload.triple,
    allTriples: payload.allTriples,
  }
}

function closeCitationInspector() {
  inspectedCitation.value = null
}

function askAboutInspectedEntity(entity: string) {
  if (!entity.trim()) return
  question.value = `请进一步结合课程内容详细解释「${entity.trim()}」的作用与联系。`
  composerRef.value?.focus()
}

import {
  buildStepHintStorageKey,
  loadStoredStepHintSessions,
  saveStoredStepHintSessions,
} from '../composables/tutor/useTutorStepHintState'
import {
  countUnreadTeacherReplies,
  upsertUnresolvedQuestionItem,
} from '../composables/tutor/useTutorUnresolvedEscalation'

function stepHintStorageKey(uid: string | null = currentUserId.value): string {
  return buildStepHintStorageKey(uid)
}

function loadStepHintSessions(uid: string | null = currentUserId.value): Record<number, boolean> {
  return loadStoredStepHintSessions(uid)
}

function persistStepHintSessions(map: Record<number, boolean>, uid: string | null = currentUserId.value) {
  saveStoredStepHintSessions(map, uid)
}

const draftStepHint = ref(false)
const socraticMode = ref(false)
const pedagogicalStyle = ref<PedagogicalOverrideMode>('AUTO')
const sessionStepHints = ref<Record<number, boolean>>(loadStepHintSessions())
const stepHintEnabled = computed<boolean>({
  get() {
    if (sessionId.value) return Boolean(sessionStepHints.value[sessionId.value])
    return draftStepHint.value
  },
  set(enabled: boolean) {
    if (sessionId.value) {
      const next = { ...sessionStepHints.value, [sessionId.value]: enabled }
      sessionStepHints.value = next
      persistStepHintSessions(next)
      return
    }
    draftStepHint.value = enabled
  },
})

function toggleStepHintEnabled(enabled: boolean) {
  stepHintEnabled.value = enabled
  if (enabled) {
    socraticMode.value = false
  }
}

function toggleSocraticMode(enabled: boolean) {
  socraticMode.value = enabled
  if (enabled) {
    stepHintEnabled.value = false
  }
}

const requireL3SelfCheckGate = computed(() => {
  if (socraticMode.value) return true
  if (streamingScaffold.value && !['NONE', 'FADED'].includes(streamingScaffold.value.stage)) {
    return true
  }
  for (let i = messages.value.length - 1; i >= 0; i--) {
    const msg = messages.value[i]
    if (msg.role === 'ASSISTANT' && msg.metadata?.results?.length) {
      const scaffold = msg.metadata.results[0]?.metacognitiveScaffold
      return Boolean(scaffold?.stage && !['NONE', 'FADED'].includes(scaffold.stage))
    }
  }
  return false
})

function handleUnlockHintGate(payload: { key: string; choice: string; note: string }) {
  if (!payload?.key) return
  if (!unlockedL3HintKeys.value.includes(payload.key)) {
    unlockedL3HintKeys.value = [...unlockedL3HintKeys.value, payload.key]
  }
}

function upsertStreamingTraceStep(step: TutorAgentTraceStep) {
  if (!step?.id) return
  const index = streamingAgentTrace.value.findIndex(item => item.id === step.id)
  if (index >= 0) {
    const next = [...streamingAgentTrace.value]
    next[index] = { ...next[index], ...step }
    streamingAgentTrace.value = next
  } else {
    streamingAgentTrace.value = [...streamingAgentTrace.value, step]
  }
}

function applyPlanStepUpdate(payload: Record<string, unknown>) {
  const current = streamingExecutionPlan.value
  if (!current) return
  const targetId = payload.stepId ? String(payload.stepId) : ''
  const targetOrder = typeof payload.order === 'number' ? payload.order : Number.NaN
  let matched = false
  const nextSteps: TutorExecutionPlanStep[] = current.steps.map((step) => {
    const isHit = (targetId && step.stepId === targetId) || (!Number.isNaN(targetOrder) && step.order === targetOrder)
    if (!isHit) return step
    matched = true
    return {
      ...step,
      ...(payload.status ? { status: String(payload.status) } : {}),
      ...(typeof payload.durationMs === 'number' ? { durationMs: payload.durationMs } : {}),
      ...(payload.summary ? { summary: String(payload.summary) } : {}),
    }
  })
  if (!matched && targetId) {
    nextSteps.push({
      stepId: targetId,
      order: typeof payload.order === 'number' ? payload.order : nextSteps.length + 1,
      title: String(payload.title || '协同步骤'),
      targetGroup: String(payload.targetGroup || 'SYNTHESIZE'),
      status: String(payload.status || 'RUNNING'),
      ...(typeof payload.durationMs === 'number' ? { durationMs: payload.durationMs } : {}),
      ...(payload.summary ? { summary: String(payload.summary) } : {}),
    })
  }
  const anyRunning = nextSteps.some(s => s.status === 'RUNNING')
  const anyFailed = nextSteps.some(s => s.status === 'FAILED')
  const allDone = nextSteps.length > 0 && nextSteps.every(s => ['COMPLETED', 'SKIPPED', 'FAILED'].includes(s.status))
  const nextStatus = anyRunning ? 'RUNNING' : allDone ? (anyFailed ? 'FAILED' : 'COMPLETED') : current.status
  streamingExecutionPlan.value = {
    ...current,
    status: nextStatus,
    steps: nextSteps,
  }
}

function settleStreamingPlanTerminally(plan: TutorExecutionPlan | null): TutorExecutionPlan | null {
  if (!plan) return null
  const settledSteps = plan.steps.map(step =>
    step.status === 'RUNNING' || step.status === 'PENDING'
      ? { ...step, status: 'COMPLETED', summary: step.summary || '步骤已收敛完成' }
      : step,
  )
  const anyFailed = settledSteps.some(step => step.status === 'FAILED')
  return {
    ...plan,
    status: plan.status === 'RUNNING' ? (anyFailed ? 'FAILED' : 'COMPLETED') : plan.status,
    steps: settledSteps,
  }
}

const sidebarCollapsed = ref(shouldCollapseSidebarByDefault())
const mobileDrawerOpen = ref(false)
const composerRef = ref<InstanceType<typeof TutorComposer> | null>(null)
const messageListRef = ref<InstanceType<typeof TutorMessageList> | null>(null)

const speech = useTutorSpeechQueue()
if (['1', 'true'].includes(queryValue(route.query.autoSpeak).toLowerCase())) {
  speech.setAutoSpeak?.(true)
}
const avatarPrefs = useTutorAvatarPrefs()
const settingsOpen = ref(false)
const manifestSkins = ref<AvatarSkinEntry[]>(DEFAULT_AVATAR_SKINS)

const greetingActive = ref(true)
const happyActive = ref(false)
const pendingHappyAfterSpeech = ref(false)
let greetingTimer: ReturnType<typeof setTimeout> | null = null
let happyTimer: ReturnType<typeof setTimeout> | null = null

const avatarState = computed<AvatarState>(() => {
  if (speech.isSpeaking.value) return 'speaking'
  if (loading.value || hintLoading.value) return 'thinking'
  if (happyActive.value) return 'happy'
  if (greetingActive.value) return 'greeting'
  return 'idle'
})

function triggerHappyBriefly() {
  happyActive.value = true
  if (happyTimer) clearTimeout(happyTimer)
  happyTimer = setTimeout(() => {
    happyActive.value = false
  }, 1400)
}

function handleMessageSoundToggle() {
  speech.unlockAudio()
  if (speech.autoSpeak.value || speech.isSyncingText.value) {
    speech.setAutoSpeak(false)
    return
  }
  if (speech.isSpeaking.value) {
    speech.stop()
    return
  }
  speech.setAutoSpeak(true)
}

function handleManifestLoaded(payload: { skins: AvatarSkinEntry[] }) {
  if (payload.skins?.length) {
    manifestSkins.value = payload.skins
  }
}

function previewAvatarVoice() {
  speech.unlockAudio()
  speech.speakMessage('__preview__', `你好，我是${avatarPrefs.nickname.value}，接下来将为你清晰讲解各门课程核心知识。`)
}

watch(
  () => speech.isSpeaking.value,
  (speaking, wasSpeaking) => {
    if (wasSpeaking && !speaking && pendingHappyAfterSpeech.value) {
      pendingHappyAfterSpeech.value = false
      if (!error.value && !loading.value) {
        triggerHappyBriefly()
      }
    }
  },
)

const context = computed<TutorContextChip[]>(() => {
  if (contextDismissed.value) return []
  return ([
    ['课程', route.query.courseId],
    ['小节', route.query.sectionId],
    ['知识点', route.query.knowledgePointId],
    ['实体', route.query.entity],
  ] as Array<[string, unknown]>).flatMap(([label, value]) => {
    const text = queryValue(value)
    return text ? [{ label, value: text }] : []
  })
})

const quickPrompts = computed<TutorQuickPrompt[]>(() => {
  const entityVal = queryValue(route.query.entity)
  const pointVal = resolvedPointName.value || queryValue(route.query.knowledgePointId)
  const target = entityVal || pointVal

  if (!target) {
    return [
      { tag: '苏格拉底引导', title: '拆解核心概念', prompt: '我想复习软件工程中的黑盒测试与白盒测试，请先通过 1~2 个启发式问题帮我厘清两者的边界。' },
      { tag: '先修梳理', title: '查看先修依赖路径', prompt: '请结合课程知识图谱，帮我梳理学习数据流图前必须掌握的先修概念与常见依赖关系。' },
      { tag: '错因剖析', title: '排查易混误区', prompt: '帮我分析需求分析阶段最容易混淆的 3 个概念，并给出判断口诀或对比维度。' },
      { tag: '复习规划', title: '制定今日微计划', prompt: '请结合我的薄弱知识点和今日待复习进度，帮我拟定一份 20 分钟的高效复习计划提案。' },
    ]
  }

  return [
    { tag: '核心概念', title: `解析「${target}」`, prompt: `请解释「${target}」的核心概念、适用场景与关键要点。` },
    { tag: '工程实例', title: `「${target}」应用实例`, prompt: `结合课程与工程实践案例，举一个「${target}」的具体例子。` },
    { tag: '易错辨析', title: `常见易混淆点`, prompt: `在学习「${target}」时，有哪些常见的易混淆概念？` },
    { tag: '自测巩固', title: `随堂自测练习`, prompt: `围绕「${target}」给我出一道自测练习题并附思考线索。` },
  ]
})

const learningContext = computed<LearningContext>(() => {
  const base = contextFromQuery(route.query as Record<string, string | string[]>)
  if (resolvedPointName.value && !base.knowledgePointTitle) {
    base.knowledgePointTitle = resolvedPointName.value
  }
  return base
})

const activeSessionTitle = computed(() => {
  if (!sessionId.value) return ''
  return sessions.value.find(s => s.id === sessionId.value)?.title || ''
})

function exportActiveConversation() {
  if (!messages.value.length) return
  const markdown = buildTutorConversationMarkdown(activeSessionTitle.value || 'AI 学习助教对话', messages.value)
  const stamp = new Date().toISOString().slice(0, 10)
  triggerMarkdownDownload(`tutor-session-${stamp}.md`, markdown)
}

async function resolvePointContext() {
  const entity = queryValue(route.query.entity)
  if (entity) return

  const rawPointId = queryValue(route.query.knowledgePointId)
  if (!rawPointId || !/^[1-9]\d*$/.test(rawPointId)) return
  const pointId = Number(rawPointId)

  const rawCourseId = queryValue(route.query.courseId)
  const courseId = rawCourseId && /^[1-9]\d*$/.test(rawCourseId) ? Number(rawCourseId) : undefined

  try {
    const list = await learningApi.knowledgePoints(courseId)
    if (!Array.isArray(list)) return
    const matched = list.find((item) => item && item.id === pointId)
    if (matched) {
      const name = (matched.name || matched.graphEntity || '').trim()
      if (name) {
        resolvedPointName.value = name
        if (!question.value.trim() && !queryValue(route.query.entity)) {
          question.value = `请解释「${name}」的核心概念及相关知识。`
        }
      }
    }
  } catch {
    // 未知或接口失败时不编造名称，保持既有边界
  }
}

let abortController: AbortController | null = null
let hintAbortController: AbortController | null = null

watch(
  () => [route.query.entity, route.query.knowledgePointId, route.query.courseId, route.query.sectionId],
  () => {
    contextDismissed.value = false
    resolvedPointName.value = ''
    void resolvePointContext()
    if (hasRouteLearningContext()) {
      sidebarCollapsed.value = true
    }
  }
)

watch(
  () => [route.query.activity, route.query.prompt, route.query.autoSpeak] as const,
  ([act, nextPrompt, nextAutoSpeak]) => {
    const mode = queryValue(act)
    const effectiveMode = (mode === 'feynman' || mode === 'chat' || mode === 'teacher') ? mode : activeActivity.value
    const text = queryValue(nextPrompt).trim()
    if (text && effectiveMode === 'chat') {
      question.value = text
    }
    if (['1', 'true'].includes(queryValue(nextAutoSpeak).toLowerCase())) {
      speech.setAutoSpeak?.(true)
    }
  }
)

const teacherNotifications = useTeacherReplyNotifications()
const myUnresolvedQuestions = ref<StudentUnresolvedQuestion[]>([])
const unresolvedLoading = ref(false)

const EMPTY_EPISODIC_MEMORY: EpisodicMemorySnapshot = {
  activeEntries: [],
  totalGraduatedCount: 0,
  updatedAt: '',
}
const episodicMemory = ref<EpisodicMemorySnapshot>({ ...EMPTY_EPISODIC_MEMORY })
const episodicMemoryBusy = ref(false)
const episodicPopoverRef = ref<{ closePanel: () => void } | null>(null)
let episodicLoadSeq = 0

async function loadEpisodicMemory() {
  if (typeof learningApi?.getEpisodicMemory !== 'function') return
  const seq = ++episodicLoadSeq
  const epoch = sessionEpoch
  try {
    const snap = await learningApi.getEpisodicMemory()
    if (seq !== episodicLoadSeq || epoch !== sessionEpoch) return
    if (snap && Array.isArray(snap.activeEntries)) {
      episodicMemory.value = snap
    }
  } catch {
    // 跨会话情景记忆拉取异常静默隔离，不阻塞主问答
  }
}

async function removeEpisodicMemoryEntry(entryId: string) {
  if (!entryId || episodicMemoryBusy.value || typeof learningApi?.deleteEpisodicMemoryEntry !== 'function') return
  const epoch = sessionEpoch
  episodicMemoryBusy.value = true
  try {
    const snap = await learningApi.deleteEpisodicMemoryEntry(entryId)
    if (epoch !== sessionEpoch) return
    if (snap && Array.isArray(snap.activeEntries)) {
      episodicMemory.value = snap
    }
  } catch (e) {
    if (epoch === sessionEpoch) showCopyFeedback('err', apiError(e, '移除易混记忆失败'))
  } finally {
    if (epoch === sessionEpoch) episodicMemoryBusy.value = false
  }
}

async function clearAllEpisodicMemory() {
  if (episodicMemoryBusy.value || typeof learningApi?.clearEpisodicMemory !== 'function') return
  const epoch = sessionEpoch
  episodicMemoryBusy.value = true
  try {
    const snap = await learningApi.clearEpisodicMemory()
    if (epoch !== sessionEpoch) return
    episodicMemory.value = snap && Array.isArray(snap.activeEntries) ? snap : { ...EMPTY_EPISODIC_MEMORY }
  } catch (e) {
    if (epoch === sessionEpoch) showCopyFeedback('err', apiError(e, '清空易混记忆失败'))
  } finally {
    if (epoch === sessionEpoch) episodicMemoryBusy.value = false
  }
}
const unresolvedError = ref('')
const selectedUnresolvedId = ref<number | null>((() => {
  const raw = queryValue(route.query.questionId)
  return raw && /^[1-9]\d*$/.test(raw) ? Number(raw) : null
})())
const localEscalations = ref<Record<string, StudentUnresolvedQuestion>>({})
const localTriageResults = ref<Record<string, UnresolvedTriageResult>>({})
const escalationBusyKeys = ref<Record<string, boolean>>({})
const escalationErrorKeys = ref<Record<string, string>>({})
const escalationPayloads = ref<Record<string, {
  prompt: string
  activeSessionId?: number
  messageId?: number
  knowledgePointHint?: string
}>>({})

const unreadTeacherCount = computed(() => {
  const localUnread = myUnresolvedQuestions.value.filter(q => q.status === 'RESOLVED' && !q.studentRead).length
  return Math.max(teacherNotifications.unreadCount.value, localUnread)
})

const unresolvedByKey = computed<Record<string, StudentUnresolvedQuestion>>(() => {
  const map: Record<string, StudentUnresolvedQuestion> = { ...localEscalations.value }
  messages.value.forEach((msg, index) => {
    if (msg.role !== 'ASSISTANT') return
    const key = msg.id != null ? `id:${msg.id}` : `idx:${index}`
    if (map[key]) return
    const matchedByMsg = msg.id != null
      ? myUnresolvedQuestions.value.find(item => (item.messageId ?? item.tutorMessageId) === msg.id)
      : undefined
    if (matchedByMsg) {
      map[key] = matchedByMsg
      return
    }
    let userPrompt = ''
    for (let i = index - 1; i >= 0; i--) {
      if (messages.value[i].role === 'USER') {
        userPrompt = messages.value[i].content.trim()
        break
      }
    }
    if (sessionId.value && userPrompt) {
      const matchedByQuestion = myUnresolvedQuestions.value.find(
        item => (item.sessionId ?? item.tutorSessionId) === sessionId.value && item.questionText === userPrompt,
      )
      if (matchedByQuestion) map[key] = matchedByQuestion
    }
  })
  return map
})

function mergeUnresolvedQuestion(item: StudentUnresolvedQuestion) {
  myUnresolvedQuestions.value = upsertUnresolvedQuestionItem(myUnresolvedQuestions.value, item)
  const msgId = item.messageId ?? item.tutorMessageId
  if (msgId != null) {
    localEscalations.value = {
      ...localEscalations.value,
      [`id:${msgId}`]: item,
    }
  }
  teacherNotifications.setUnreadCount(countUnreadTeacherReplies(myUnresolvedQuestions.value))
}

async function loadMyUnresolvedQuestions() {
  if (typeof learningApi?.listMyUnresolvedQuestions !== 'function') return
  const seq = ++unresolvedLoadSeq
  const epoch = sessionEpoch
  unresolvedLoading.value = true
  unresolvedError.value = ''
  try {
    const items = await learningApi.listMyUnresolvedQuestions()
    if (seq !== unresolvedLoadSeq || epoch !== sessionEpoch) return
    const list = Array.isArray(items) ? items : []
    myUnresolvedQuestions.value = list
    teacherNotifications.setUnreadCount(countUnreadTeacherReplies(list))
  } catch (cause) {
    if (seq !== unresolvedLoadSeq || epoch !== sessionEpoch) return
    unresolvedError.value = apiError(cause, '教师答疑记录加载失败')
  } finally {
    if (seq === unresolvedLoadSeq && epoch === sessionEpoch) {
      unresolvedLoading.value = false
    }
  }
}

async function triggerEscalation(
  msgKey: string,
  payload: {
    prompt: string
    activeSessionId?: number
    messageId?: number
    knowledgePointHint?: string
  },
  forceDirectSubmit = false,
) {
  const canTriage = !forceDirectSubmit && typeof learningApi?.triageUnresolvedQuestion === 'function'
  const canSubmit = typeof learningApi?.submitUnresolvedQuestion === 'function'
  if (!canTriage && !canSubmit) return

  escalationPayloads.value = { ...escalationPayloads.value, [msgKey]: payload }
  escalationBusyKeys.value = { ...escalationBusyKeys.value, [msgKey]: true }
  escalationErrorKeys.value = { ...escalationErrorKeys.value, [msgKey]: '' }
  try {
    if (canTriage) {
      const result = await learningApi.triageUnresolvedQuestion({
        questionText: payload.prompt,
        sessionId: payload.activeSessionId,
        messageId: payload.messageId,
        knowledgePointHint: payload.knowledgePointHint,
      })
      if (result.outcome === 'ESCALATED' && result.ticket) {
        const nextTriage = { ...localTriageResults.value }
        delete nextTriage[msgKey]
        localTriageResults.value = nextTriage
        localEscalations.value = { ...localEscalations.value, [msgKey]: result.ticket }
        mergeUnresolvedQuestion(result.ticket)
      } else {
        localTriageResults.value = { ...localTriageResults.value, [msgKey]: result }
      }
      return
    }
    const ticket = await learningApi.submitUnresolvedQuestion({
      questionText: payload.prompt,
      sessionId: payload.activeSessionId,
      messageId: payload.messageId,
      knowledgePointHint: payload.knowledgePointHint,
    })
    localEscalations.value = { ...localEscalations.value, [msgKey]: ticket }
    mergeUnresolvedQuestion(ticket)
  } catch (cause) {
    escalationErrorKeys.value = {
      ...escalationErrorKeys.value,
      [msgKey]: apiError(cause, '网络异常，请点击下方按钮重试转交。'),
    }
  } finally {
    escalationBusyKeys.value = { ...escalationBusyKeys.value, [msgKey]: false }
  }
}

async function resolvePromptAndEscalate(messageIndex: number, forceDirectSubmit: boolean) {
  const msg = messages.value[messageIndex]
  if (!msg) return
  const msgKey = msg.id != null ? `id:${msg.id}` : `idx:${messageIndex}`
  const existingPayload = escalationPayloads.value[msgKey]
  if (existingPayload) {
    await triggerEscalation(msgKey, existingPayload, forceDirectSubmit)
    return
  }
  let userPrompt = ''
  for (let i = messageIndex - 1; i >= 0; i--) {
    if (messages.value[i].role === 'USER' && messages.value[i].content.trim()) {
      userPrompt = messages.value[i].content.trim()
      break
    }
  }
  if (!userPrompt) return
  await triggerEscalation(msgKey, {
    prompt: userPrompt,
    activeSessionId: sessionId.value ?? undefined,
    messageId: msg.id,
    knowledgePointHint: focusEntities.value[0] || resolvedPointName.value || undefined,
  }, forceDirectSubmit)
}

async function retryEscalation(messageIndex: number) {
  await resolvePromptAndEscalate(messageIndex, false)
}

async function manualEscalate(messageIndex: number) {
  await resolvePromptAndEscalate(messageIndex, true)
}

async function markQuestionAsRead(itemOrId: StudentUnresolvedQuestion | number) {
  const id = typeof itemOrId === 'number' ? itemOrId : itemOrId.id
  const target = myUnresolvedQuestions.value.find(q => q.id === id)
  if (target && target.studentRead) return
  if (typeof learningApi?.markUnresolvedQuestionRead !== 'function') return
  try {
    const updated = await learningApi.markUnresolvedQuestionRead(id)
    mergeUnresolvedQuestion(updated)
  } catch {
    // 静默容错，下次进入时仍可同步已读状态
  }
}

function openTeacherQaPanel(questionId?: number) {
  if (questionId) selectedUnresolvedId.value = questionId
  activeActivity.value = 'teacher'
  void loadMyUnresolvedQuestions()
}

function askFollowupFromTeacherQa(promptText: string) {
  activeActivity.value = 'chat'
  question.value = promptText
  composerRef.value?.focus()
}

onMounted(async () => {
  window.addEventListener('session:changed', handleSessionChanged)
  greetingTimer = setTimeout(() => {
    greetingActive.value = false
  }, 1800)
  void resolvePointContext()
  void loadMyUnresolvedQuestions()
  void loadEpisodicMemory()
  void localDirectory.bindSessionScope(currentUserId.value, sessionId.value)
  try {
    sessions.value = await learningApi.sessions()
    const initSessionRaw = queryValue(route.query.sessionId)
    if (initSessionRaw && /^[1-9]\d*$/.test(initSessionRaw)) {
      const targetSid = Number(initSessionRaw)
      if (sessions.value.some(s => s.id === targetSid)) {
        selectSessionById(targetSid)
      }
    }
  } catch (e) {
    historyError.value = apiError(e, '会话历史暂不可用')
  }
})

watch(
  () => route.query.sessionId,
  (next) => {
    const raw = queryValue(next)
    if (raw && /^[1-9]\d*$/.test(raw)) {
      const targetSid = Number(raw)
      if (targetSid !== sessionId.value && sessions.value.some(s => s.id === targetSid)) {
        selectSessionById(targetSid)
      }
    }
  },
)

watch(
  () => route.query.questionId,
  (next) => {
    const raw = queryValue(next)
    if (raw && /^[1-9]\d*$/.test(raw)) {
      selectedUnresolvedId.value = Number(raw)
    }
  },
)

watch(
  () => teacherNotifications.lastReplyEvent.value,
  (ev) => {
    if (ev) void loadMyUnresolvedQuestions()
  },
)

watch(
  activeActivity,
  (next) => {
    if (next === 'teacher') {
      void loadMyUnresolvedQuestions()
    } else if (next === 'chat') {
      void loadEpisodicMemory()
    }
    if (next !== 'chat') {
      pendingHappyAfterSpeech.value = false
      speech.stop()
    }
  },
)

function resetStreamingHintState() {
  hintStreamBuffer.reset()
  streamingHintText.value = ''
  streamingHintLevel.value = null
  streamingHintStage.value = 'idle'
  streamingHintEvidenceCount.value = 0
  streamingHintAnalysisOpen.value = false
}

function stopGenerating() {
  abortController?.abort()
  hintAbortController?.abort()
  pendingHappyAfterSpeech.value = false
  speech.stop()
}

function clearStreamingRuntimeFields() {
  activeRunId.value = ''
  streamingLoopState.value = null
  streamingLoopStep.value = 0
  streamingStopReason.value = null
  streamingLoopTransitions.value = []
  streamingCheckpoints.value = []
  streamingScaffold.value = null
  streamingFaithfulnessAudit.value = null
  streamingFaithfulnessPatch.value = null
  steerBusy.value = false
  steerFeedback.value = ''
  steerError.value = ''
}

function clearRuntimeRunState() {
  clearStreamingRuntimeFields()
  resumingRunId.value = ''
  resumeErrorByRunId.value = {}
  checkpointsByRunId.value = {}
  checkpointsLoadingByRunId.value = {}
  checkpointsErrorByRunId.value = {}
}

function clearHitlState() {
  streamingHitlProposals.value = []
  hitlProposalOverrides.value = {}
  hitlBusyIds.value = {}
  hitlErrorById.value = {}
}

function resetAllTutorState() {
  sessionEpoch++
  sessionLoadSeq++
  unresolvedLoadSeq++
  stopGenerating()
  answerStreamBuffer.reset()
  resetStreamingHintState()
  hintLoading.value = false
  clearHitlState()
  clearWorkspaceState()
  clearRuntimeRunState()
  clearPendingAttachments(true)
  clearFailedAttachments()
  localDirectory.resetAll()
  question.value = ''
  intentHint.value = ''
  failedQuestion.value = ''
  failedAsHint.value = false
  failedLocalFiles.value = []
  error.value = ''
  historyError.value = ''
  resolvedPointName.value = ''
  draftStepHint.value = false
  socraticMode.value = false
  confirmDeleteSessionId.value = null
  inspectedCitation.value = null
  myUnresolvedQuestions.value = []
  localEscalations.value = {}
  localTriageResults.value = {}
  escalationPayloads.value = {}
  escalationBusyKeys.value = {}
  escalationErrorKeys.value = {}
  selectedUnresolvedId.value = null
  unresolvedError.value = ''
  unresolvedLoading.value = false
  streamingAgentTrace.value = []
  streamingIntentRoute.value = null
  streamingExecutionPlan.value = null
  unlockedL3HintKeys.value = []
  expandedL3AnalysisKeys.value = []
  messages.value = []
  sessions.value = []
  sessionId.value = null
  episodicLoadSeq++
  episodicMemoryBusy.value = false
  episodicMemory.value = { ...EMPTY_EPISODIC_MEMORY }
  episodicPopoverRef.value?.closePanel()
  teacherNotifications.setUnreadCount(0)
}

function handleSessionChanged() {
  if (typeof window !== 'undefined') {
    clearTutorUserScopedStorage(window.sessionStorage)
  }
  resetAllTutorState()
  sessionStepHints.value = loadStepHintSessions(currentUserId.value)
}

function upsertStreamingHitlProposal(proposal: HitlProposalItem) {
  if (!proposal?.proposalId) return
  const idx = streamingHitlProposals.value.findIndex(item => item.proposalId === proposal.proposalId)
  if (idx >= 0) {
    const next = [...streamingHitlProposals.value]
    next[idx] = proposal
    streamingHitlProposals.value = next
  } else {
    streamingHitlProposals.value = [...streamingHitlProposals.value, proposal]
  }
  hitlProposalOverrides.value = {
    ...hitlProposalOverrides.value,
    [proposal.proposalId]: proposal,
  }
}

function syncHitlProposalToMessages(updated: HitlProposalItem) {
  if (!updated?.proposalId) return
  messages.value = messages.value.map((msg) => {
    const rawResults = msg.metadata?.results
    if (!Array.isArray(rawResults) || !rawResults.length) return msg
    let changed = false
    const nextResults = rawResults.map((res: TutorAnswerResult) => {
      if (!res.hitlProposals?.some((item: HitlProposalItem) => item.proposalId === updated.proposalId)) return res
      changed = true
      return {
        ...res,
        hitlProposals: res.hitlProposals.map((item: HitlProposalItem) => (item.proposalId === updated.proposalId ? updated : item)),
      }
    })
    return changed ? { ...msg, metadata: { ...msg.metadata, results: nextResults } } : msg
  })
}

async function handleApproveHitl(payload: { proposalId: string; overrides?: Record<string, unknown> }) {
  const proposalId = payload?.proposalId
  if (!proposalId || hitlBusyIds.value[proposalId]) return
  const epoch = sessionEpoch
  hitlBusyIds.value = { ...hitlBusyIds.value, [proposalId]: true }
  if (hitlErrorById.value[proposalId]) {
    const { [proposalId]: _cleared, ...restErr } = hitlErrorById.value
    hitlErrorById.value = restErr
  }
  try {
    const decision = await learningApi.approveHitlProposal(
      proposalId,
      payload.overrides ? { overrides: payload.overrides } : undefined,
    )
    if (epoch !== sessionEpoch) return
    if (decision?.proposal) {
      hitlProposalOverrides.value = {
        ...hitlProposalOverrides.value,
        [decision.proposal.proposalId]: decision.proposal,
      }
      syncHitlProposalToMessages(decision.proposal)
    }
  } catch (e) {
    if (epoch !== sessionEpoch) return
    const msg = apiError(e, '确认执行失败，请稍后重试')
    hitlErrorById.value = { ...hitlErrorById.value, [proposalId]: msg }
    const status = (e as { response?: { status?: number } })?.response?.status
    if (status === 410) {
      const existing = hitlProposalOverrides.value[proposalId]
        || streamingHitlProposals.value.find(item => item.proposalId === proposalId)
        || messages.value
          .flatMap(m => (Array.isArray(m.metadata?.results) ? m.metadata.results : []))
          .flatMap((r: TutorAnswerResult) => r.hitlProposals || [])
          .find((item: HitlProposalItem) => item.proposalId === proposalId)
      if (existing) {
        const expired = { ...existing, status: 'EXPIRED' as const }
        hitlProposalOverrides.value = { ...hitlProposalOverrides.value, [proposalId]: expired }
        syncHitlProposalToMessages(expired)
      }
    }
  } finally {
    if (epoch === sessionEpoch) {
      const { [proposalId]: _done, ...restBusy } = hitlBusyIds.value
      hitlBusyIds.value = restBusy
    }
  }
}

async function handleRejectHitl(payload: { proposalId: string; reason?: string }) {
  const proposalId = payload?.proposalId
  if (!proposalId || hitlBusyIds.value[proposalId]) return
  const epoch = sessionEpoch
  hitlBusyIds.value = { ...hitlBusyIds.value, [proposalId]: true }
  if (hitlErrorById.value[proposalId]) {
    const { [proposalId]: _cleared, ...restErr } = hitlErrorById.value
    hitlErrorById.value = restErr
  }
  try {
    const decision = await learningApi.rejectHitlProposal(
      proposalId,
      payload.reason ? { reason: payload.reason } : undefined,
    )
    if (epoch !== sessionEpoch) return
    if (decision?.proposal) {
      hitlProposalOverrides.value = {
        ...hitlProposalOverrides.value,
        [decision.proposal.proposalId]: decision.proposal,
      }
      syncHitlProposalToMessages(decision.proposal)
    }
  } catch (e) {
    if (epoch !== sessionEpoch) return
    const msg = apiError(e, '拒绝建议失败，请稍后重试')
    hitlErrorById.value = { ...hitlErrorById.value, [proposalId]: msg }
  } finally {
    if (epoch === sessionEpoch) {
      const { [proposalId]: _done, ...restBusy } = hitlBusyIds.value
      hitlBusyIds.value = restBusy
    }
  }
}

function openHitlTarget(targetPath: string) {
  const safePath = String(targetPath || '').trim()
  if (!safePath.startsWith('/') || safePath.startsWith('//')) return
  void router.push(safePath)
}

onBeforeUnmount(() => {
  window.removeEventListener('session:changed', handleSessionChanged)
  stopGenerating()
  answerStreamBuffer.reset()
  hintStreamBuffer.reset()
  speech.dispose()
  clearPendingAttachments()
  clearFailedAttachments()
  if (greetingTimer) clearTimeout(greetingTimer)
  if (happyTimer) clearTimeout(happyTimer)
})

let sessionLoadSeq = 0

async function selectSession() {
  const seq = ++sessionLoadSeq
  sessionEpoch++
  error.value = ''
  historyError.value = ''
  failedQuestion.value = ''
  clearFailedAttachments()
  failedLocalFiles.value = []
  clearPendingAttachments()
  localDirectory.clearAttachedLocalFiles()
  localDirectory.clearRecentLocalFiles()
  localDirectory.cancelPendingWrite()
  void localDirectory.bindSessionScope(currentUserId.value, sessionId.value)
  intentHint.value = ''
  failedAsHint.value = false
  answerStreamBuffer.reset()
  hintStreamBuffer.reset()
  streamingAnswer.value = ''
  streamingEvidence.value = null
  streamingAgentTrace.value = []
  streamingIntentRoute.value = null
  streamingExecutionPlan.value = null
  clearHitlState()
  clearRuntimeRunState()
  workspaceLoadSeq++
  workspaceError.value = ''
  workspaceData.value = null
  workspaceHighlightFilename.value = ''
  workspaceSaveNoteResult.value = null
  workspaceSaveNoteError.value = ''
  unlockedL3HintKeys.value = []
  expandedL3AnalysisKeys.value = []
  messages.value = []
  if (!sessionId.value) return
  try {
    const loaded = await learningApi.sessionMessages(Number(sessionId.value)) as TutorChatMessage[]
    if (seq !== sessionLoadSeq) return
    messages.value = loaded
    void loadWorkspaceFiles(Number(sessionId.value))
    try {
      const serverProposals = await learningApi.listHitlProposals?.(String(sessionId.value))
      if (seq !== sessionLoadSeq) return
      if (Array.isArray(serverProposals) && serverProposals.length) {
        const nextOverrides = { ...hitlProposalOverrides.value }
        for (const item of serverProposals) {
          if (item?.proposalId) {
            nextOverrides[item.proposalId] = item
          }
        }
        hitlProposalOverrides.value = nextOverrides
      }
    } catch {
      // 提案列表拉取失败时保留消息快照展示，不阻塞会话切换
    }
  } catch (e) {
    if (seq === sessionLoadSeq) historyError.value = apiError(e)
  }
}

function selectSessionById(id: number) {
  pendingHappyAfterSpeech.value = false
  speech.stop()
  activeActivity.value = 'chat'
  sessionId.value = id
  inspectedCitation.value = null
  mobileDrawerOpen.value = false
  void selectSession()
}

function newSession() {
  sessionLoadSeq++
  sessionEpoch++
  abortController?.abort()
  hintAbortController?.abort()
  resetStreamingHintState()
  pendingHappyAfterSpeech.value = false
  speech.stop()
  sessionId.value = null
  inspectedCitation.value = null
  draftStepHint.value = false
  unlockedL3HintKeys.value = []
  expandedL3AnalysisKeys.value = []
  messages.value = []
  failedQuestion.value = ''
  clearFailedAttachments()
  failedLocalFiles.value = []
  clearPendingAttachments()
  localDirectory.clearAttachedLocalFiles()
  localDirectory.clearRecentLocalFiles()
  localDirectory.cancelPendingWrite()
  void localDirectory.bindSessionScope(currentUserId.value, null)
  intentHint.value = ''
  failedAsHint.value = false
  error.value = ''
  answerStreamBuffer.reset()
  streamingAnswer.value = ''
  streamingEvidence.value = null
  streamingAgentTrace.value = []
  streamingIntentRoute.value = null
  streamingExecutionPlan.value = null
  clearHitlState()
  clearRuntimeRunState()
  clearWorkspaceState()
  historyError.value = ''
  mobileDrawerOpen.value = false
}

const confirmDeleteSessionId = ref<number | null>(null)
const deletingSession = ref(false)
const copyFeedback = ref<{ type: 'ok' | 'err'; text: string } | null>(null)
let copyFeedbackTimer: ReturnType<typeof setTimeout> | null = null

function showCopyFeedback(type: 'ok' | 'err', text: string) {
  copyFeedback.value = { type, text }
  if (copyFeedbackTimer) clearTimeout(copyFeedbackTimer)
  copyFeedbackTimer = setTimeout(() => {
    copyFeedback.value = null
  }, 2200)
}

onBeforeUnmount(() => {
  if (copyFeedbackTimer) clearTimeout(copyFeedbackTimer)
})

async function deleteSession(targetId = sessionId.value) {
  if (!targetId || loading.value || hintLoading.value || deletingSession.value) return
  deletingSession.value = true
  try {
    await learningApi.deleteSession(targetId)
    await learningApi.deleteWorkspaceSession?.(String(targetId)).catch(() => undefined)
    await localDirectory.deleteSessionBinding(currentUserId.value, String(targetId)).catch(() => undefined)
    sessions.value = sessions.value.filter(s => s.id !== targetId)
    if (sessionStepHints.value[targetId] !== undefined) {
      const { [targetId]: _removed, ...rest } = sessionStepHints.value
      sessionStepHints.value = rest
      persistStepHintSessions(rest)
    }
    if (sessionId.value === targetId) newSession()
    confirmDeleteSessionId.value = null
  } catch (e) {
    historyError.value = apiError(e)
  } finally {
    deletingSession.value = false
  }
}

function removeSessionById(id: number) {
  confirmDeleteSessionId.value = id
}

async function renameSession(id: number, title: string) {
  try {
    const updated = await learningApi.renameSession(id, title)
    sessions.value = sessions.value.map(item => item.id === id ? updated : item)
  } catch (e) {
    historyError.value = apiError(e, '会话标题保存失败')
  }
}

async function copyAnswer(value?: string) {
  if (!value) return
  try {
    if (!window.navigator.clipboard?.writeText) throw new Error('clipboard unavailable')
    await window.navigator.clipboard.writeText(value)
    showCopyFeedback('ok', '已复制到剪贴板')
  } catch {
    showCopyFeedback('err', '剪贴板不可用，请手动选中回答文本复制')
  }
}

async function ensureActiveSession(titleSource: string): Promise<number> {
  if (sessionId.value) return sessionId.value
  const pendingStepHint = draftStepHint.value
  const created = await learningApi.createSession(titleSource.slice(0, 100)) as TutorSession
  sessions.value = [created, ...sessions.value]
  sessionId.value = created.id
  const next = { ...sessionStepHints.value, [created.id]: pendingStepHint }
  sessionStepHints.value = next
  persistStepHintSessions(next)
  draftStepHint.value = false
  await localDirectory.promoteDraftBindingToSession(currentUserId.value, created.id)
  return created.id
}

async function appendUserPrompt(
  activeSessionId: number,
  prompt: string,
  clearComposerInput: boolean,
  attachments?: TutorAttachmentSummary[],
  localFiles?: TutorLocalFileSummary[],
) {
  const metadataPayload: Record<string, unknown> = {}
  if (attachments?.length) metadataPayload.attachments = attachments
  if (localFiles?.length) metadataPayload.localFiles = localFiles
  const metadata = Object.keys(metadataPayload).length ? metadataPayload : undefined
  const saved = await learningApi.saveMessage(activeSessionId, {
    role: 'USER',
    content: prompt,
    mode: LOCKED_TUTOR_MODE,
    ...(metadata ? { metadata } : {}),
  }) as TutorChatMessage
  const userMessage: TutorChatMessage = {
    ...saved,
    metadata: saved?.metadata && Object.keys(saved.metadata).length ? saved.metadata : metadata,
  }
  messages.value.push(userMessage)
  if (clearComposerInput) {
    question.value = ''
  }
}

function buildHistoryContext() {
  const lastMsg = messages.value[messages.value.length - 1]
  const historySource = lastMsg?.role === 'USER' ? messages.value.slice(0, -1) : messages.value
  const historyMessages = historySource.slice(-10).map(message => message.content.slice(0, 2000))
  const historyEntities = messages.value
    .filter(message => message.role === 'ASSISTANT')
    .flatMap(message => message.metadata?.results?.flatMap(result => result.entities?.map(entity => entity.canonicalName) || []) || [])
    .slice(-20)
  return { historyMessages, historyEntities }
}

async function saveAndPushHintMessage(activeSessionId: number, data: TutorHintResult, inheritAnalysisOpen = false): Promise<string> {
  const hintContent = `第${data.level}级学习提示：${data.content}`.slice(0, 20000)
  let pushedMsg: TutorChatMessage
  try {
    const saved = await learningApi.saveMessage(activeSessionId, {
      role: 'ASSISTANT',
      content: hintContent,
      mode: `TUTOR_HINT_${data.level}`,
      metadata: { hint: data },
    }) as TutorChatMessage
    historyError.value = ''
    pushedMsg = {
      ...saved,
      metadata: saved?.metadata && Object.keys(saved.metadata).length ? saved.metadata : { hint: data },
    }
  } catch (cause) {
    historyError.value = apiError(cause, '提示已生成，但历史记录保存失败')
    pushedMsg = {
      role: 'ASSISTANT',
      content: hintContent,
      mode: `TUTOR_HINT_${data.level}`,
      metadata: { hint: data },
    }
  }
  const pushedIndex = messages.value.length
  const msgKey = pushedMsg.id != null ? `id:${pushedMsg.id}` : `idx:${pushedIndex}`
  if (inheritAnalysisOpen && data.level >= 3 && !expandedL3AnalysisKeys.value.includes(msgKey)) {
    expandedL3AnalysisKeys.value = [...expandedL3AnalysisKeys.value, msgKey]
  }
  messages.value.push(pushedMsg)
  return `${msgKey}-hint`
}

const focusEntities = computed<string[]>(() => {
  if (contextDismissed.value) return []
  const candidates = [queryValue(route.query.entity), resolvedPointName.value]
    .map(item => item.trim())
    .filter(Boolean)
  return [...new Set(candidates)]
})

async function runHintStream(
  prompt: string,
  level: number,
  historyMessages: string[],
  historyEntities: string[],
  epoch: number,
): Promise<TutorHintResult> {
  hintAbortController?.abort()
  const controller = new AbortController()
  hintAbortController = controller
  resetStreamingHintState()
  streamingHintLevel.value = level
  streamingHintStage.value = 'retrieving'
  const entities = focusEntities.value.length ? focusEntities.value : []
  try {
    const result = await learningApi.streamTutorHint(
      prompt,
      level,
      (name, payload) => {
        if (epoch !== sessionEpoch) return
        if (name === 'status') {
          if (payload?.stage === 'generating') {
            streamingHintStage.value = 'generating'
          } else if (payload?.stage === 'retrieving') {
            streamingHintStage.value = 'retrieving'
          }
        } else if (name === 'evidence' && payload && typeof payload === 'object') {
          streamingHintEvidenceCount.value = Array.isArray(payload.evidence) ? payload.evidence.length : 0
        } else if (name === 'delta' && typeof payload?.content === 'string') {
          streamingHintStage.value = 'generating'
          hintStreamBuffer.push(payload.content)
        } else if (name === 'done') {
          hintStreamBuffer.flush()
        }
      },
      controller.signal,
      historyMessages,
      historyEntities,
      entities,
    )
    hintStreamBuffer.flush()
    return result
  } finally {
    if (hintAbortController === controller) {
      hintAbortController = null
    }
  }
}

async function requestHint(promptOverride?: string, level = 1, sourceIndex?: number) {
  const prompt = (promptOverride ?? question.value).trim()
  if (!prompt || hintLoading.value || loading.value) return
  if (typeof sourceIndex === 'number' && expandedHintLevelsInTurn(messages.value, sourceIndex).has(level)) {
    return
  }
  if (promptOverride && hasHintLevelInLatestTurn(messages.value, level, prompt)) {
    return
  }
  speech.unlockAudio()
  greetingActive.value = false
  happyActive.value = false
  pendingHappyAfterSpeech.value = false
  speech.stop()
  hintLoading.value = true
  error.value = ''
  const epoch = sessionEpoch
  try {
    const { historyMessages, historyEntities } = buildHistoryContext()
    const data = await runHintStream(prompt, level, historyMessages, historyEntities, epoch)
    if (epoch !== sessionEpoch) return
    const inheritAnalysisOpen = streamingHintAnalysisOpen.value
    const activeSessionId = await ensureActiveSession(prompt)
    if (epoch !== sessionEpoch) return
    if (!promptOverride && question.value.trim() === prompt) {
      await appendUserPrompt(activeSessionId, prompt, true)
    }
    const hintMessageKey = await saveAndPushHintMessage(activeSessionId, data, inheritAnalysisOpen)
    if (epoch !== sessionEpoch) return
    resetStreamingHintState()
    hintLoading.value = false
    if (speech.autoSpeak.value) {
      const hintSpeechText =
        data.level === 2 && data.evidence?.length
          ? `已为你定位到 ${data.evidence.length} 条课程图谱证据，可在对话中展开查看。`
          : (data.content || '')
      if (hintSpeechText.trim()) {
        pendingHappyAfterSpeech.value = true
        speech.speakMessage(hintMessageKey, hintSpeechText)
      }
    } else {
      triggerHappyBriefly()
    }
  } catch (cause) {
    if (epoch !== sessionEpoch) return
    if (cause instanceof DOMException && cause.name === 'AbortError') return
    error.value = apiError(cause, '提示暂时不可用，请检查图谱与模型服务')
  } finally {
    if (epoch === sessionEpoch) {
      resetStreamingHintState()
      hintLoading.value = false
    }
  }
}

async function submitStepHint(prompt: string, retrying: boolean, fromExplicitPrompt: boolean) {
  hintLoading.value = true
  error.value = ''
  failedQuestion.value = ''
  failedAsHint.value = false
  messageListRef.value?.scrollToBottom(false)

  const epoch = sessionEpoch
  try {
    const activeSessionId = await ensureActiveSession(prompt)
    if (epoch !== sessionEpoch) return
    if (!retrying) {
      await appendUserPrompt(activeSessionId, prompt, !fromExplicitPrompt)
    }
    const { historyMessages, historyEntities } = buildHistoryContext()
    const data = await runHintStream(prompt, 1, historyMessages, historyEntities, epoch)
    if (epoch !== sessionEpoch) return
    const inheritAnalysisOpen = streamingHintAnalysisOpen.value
    const hintMessageKey = await saveAndPushHintMessage(activeSessionId, data, inheritAnalysisOpen)
    if (epoch !== sessionEpoch) return
    resetStreamingHintState()
    hintLoading.value = false
    if (speech.autoSpeak.value && data.content?.trim()) {
      pendingHappyAfterSpeech.value = true
      speech.speakMessage(hintMessageKey, data.content)
    } else {
      triggerHappyBriefly()
    }
  } catch (cause) {
    if (epoch !== sessionEpoch) return
    if (cause instanceof DOMException && cause.name === 'AbortError') return
    error.value = apiError(cause, '提示暂时不可用，请检查图谱与模型服务')
    failedQuestion.value = prompt
    failedAsHint.value = true
  } finally {
    if (epoch === sessionEpoch) {
      resetStreamingHintState()
      hintLoading.value = false
    }
  }
}

function upsertStreamingCheckpoint(item: AgentCheckpointSummary) {
  if (!item || typeof item.stepIndex !== 'number') return
  const idx = streamingCheckpoints.value.findIndex(entry => entry.stepIndex === item.stepIndex)
  if (idx >= 0) {
    const next = [...streamingCheckpoints.value]
    next[idx] = { ...next[idx], ...item }
    streamingCheckpoints.value = next
  } else {
    streamingCheckpoints.value = [...streamingCheckpoints.value, item]
  }
}

function handleRuntimeStreamEvent(name: string, payload: any, activeSessionId: number) {
  if (name === 'status') {
    const stage = String(payload?.stage || '')
    if (stage === 'orchestrating') {
      streamingStage.value = 'orchestrating'
    } else if (stage === 'routing') {
      streamingStage.value = 'routing'
    } else if (stage === 'retrieving') {
      streamingStage.value = 'knowledge'
    } else if (stage === 'planning') {
      streamingStage.value = 'planning'
    } else if (stage === 'generating' && streamingStage.value !== 'streaming' && streamingStage.value !== 'done') {
      streamingStage.value = 'generating'
    }
    if (payload?.resumingRunId) {
      activeRunId.value = String(payload.resumingRunId)
    }
  }
  if (name === 'intent_routed' && payload && typeof payload === 'object') {
    streamingIntentRoute.value = payload as TutorIntentRoute
    if (['connecting', 'orchestrating'].includes(streamingStage.value)) {
      streamingStage.value = 'routing'
    }
  }
  if (name === 'plan_created' && payload && typeof payload === 'object') {
    streamingExecutionPlan.value = payload as TutorExecutionPlan
    if (!['generating', 'streaming', 'done'].includes(streamingStage.value)) {
      streamingStage.value = 'planning'
    }
  }
  if (name === 'plan_step_updated' && payload && typeof payload === 'object') {
    applyPlanStepUpdate(payload as Record<string, unknown>)
  }
  if (name === 'scaffold_state' && payload && typeof payload === 'object') {
    streamingScaffold.value = {
      stage: String(payload.stage || 'NONE'),
      stageLabel: String(payload.stageLabel || ''),
      automationBiasGuarded: Boolean(payload.automationBiasGuarded),
      stallCount: typeof payload.stallCount === 'number' ? payload.stallCount : 0,
      completedCycles: typeof payload.completedCycles === 'number' ? payload.completedCycles : 0,
      summary: String(payload.summary || ''),
      ...(payload.adaptationMode ? { adaptationMode: String(payload.adaptationMode) } : {}),
      ...(payload.learnerSignalBasis ? { learnerSignalBasis: String(payload.learnerSignalBasis) } : {}),
      ...(payload.pedagogicalMove ? { pedagogicalMove: String(payload.pedagogicalMove) } : {}),
      ...(payload.pedagogicalMoveLabel ? { pedagogicalMoveLabel: String(payload.pedagogicalMoveLabel) } : {}),
      ...(typeof payload.understandingScore === 'number' ? { understandingScore: payload.understandingScore } : {}),
      ...(typeof payload.interactionLoadScore === 'number' ? { interactionLoadScore: payload.interactionLoadScore } : {}),
      ...(typeof payload.probeTurnCount === 'number' ? { probeTurnCount: payload.probeTurnCount } : {}),
      ...(typeof payload.maxProbeTurns === 'number' ? { maxProbeTurns: payload.maxProbeTurns } : {}),
      ...(payload.targetLinkHint ? { targetLinkHint: String(payload.targetLinkHint) } : {}),
      ...(Array.isArray(payload.quickReplyChips) ? { quickReplyChips: payload.quickReplyChips.map(String) } : {}),
      ...(typeof payload.canBailoutToExplain === 'boolean' ? { canBailoutToExplain: payload.canBailoutToExplain } : {}),
      ...(typeof payload.selfBridgedThisTurn === 'boolean' ? { selfBridgedThisTurn: payload.selfBridgedThisTurn } : {}),
    }
  }
  if (name === 'faithfulness_audited' && payload && typeof payload === 'object') {
    // 流式输出阶段仅缓存核验结果，待 done 一次性挂载到消息卡片以避免界面闪烁
    streamingFaithfulnessAudit.value = payload as FaithfulnessAuditView
  }
  if (name === 'faithfulness_patch' && payload && typeof payload === 'object') {
    // 仅缓存自动核校建议卡片，严禁回写或闪烁已输出正文
    streamingFaithfulnessPatch.value = payload as FaithfulnessPatchView
  }
  if (name === 'loop_state' && payload && typeof payload === 'object') {
    const ev = payload as AgentLoopTransitionEvent
    if (ev.runId) {
      activeRunId.value = String(ev.runId)
    }
    if (ev.toState) {
      streamingLoopState.value = String(ev.toState)
    }
    if (typeof ev.stepIndex === 'number' && ev.stepIndex >= 0) {
      streamingLoopStep.value = ev.stepIndex
    }
    if (ev.stopReason) {
      streamingStopReason.value = String(ev.stopReason)
    }
    streamingLoopTransitions.value = [...streamingLoopTransitions.value, ev]
    if (ev.checkpointSaved) {
      upsertStreamingCheckpoint({
        stepIndex: typeof ev.stepIndex === 'number' ? ev.stepIndex : streamingCheckpoints.value.length + 1,
        loopState: String(ev.toState || 'OBSERVING'),
        ...(ev.stopReason ? { stopReason: String(ev.stopReason) } : {}),
        summary: String(ev.summary || '已保存脱敏步级快照'),
        tokenEstimate: typeof ev.tokenEstimate === 'number' ? ev.tokenEstimate : 0,
        durationMs: typeof ev.durationMs === 'number' ? ev.durationMs : 0,
        hasAgentStateSnapshot: true,
        timestamp: String(ev.timestamp || new Date().toISOString()),
      })
    }
  }
  if (name === 'run_steered' && payload && typeof payload === 'object') {
    const msg = String(payload.message || payload.instruction || '已应用运行中调整指令').trim()
    if (msg) steerFeedback.value = msg
  }
  if (name === 'checkpoint_saved' && payload && typeof payload === 'object') {
    upsertStreamingCheckpoint({
      stepIndex: typeof payload.stepIndex === 'number' ? payload.stepIndex : streamingCheckpoints.value.length + 1,
      loopState: String(payload.loopState || streamingLoopState.value || 'OBSERVING'),
      ...(payload.stopReason ? { stopReason: String(payload.stopReason) } : {}),
      summary: String(payload.summary || '已保存脱敏步级快照'),
      tokenEstimate: typeof payload.tokenEstimate === 'number' ? payload.tokenEstimate : 0,
      durationMs: typeof payload.durationMs === 'number' ? payload.durationMs : 0,
      hasAgentStateSnapshot: payload.hasAgentStateSnapshot !== false,
      timestamp: String(payload.timestamp || new Date().toISOString()),
    })
  }
  if (name === 'agent_step' && payload) {
    upsertStreamingTraceStep({
      id: String(payload.stepId || payload.id || `agent-${Date.now()}`),
      kind: String(payload.kind || 'agent'),
      agentName: String(payload.agentName || 'TutorCoordinator'),
      ...(payload.toolName ? { toolName: String(payload.toolName) } : {}),
      ...(payload.phase ? { phase: String(payload.phase) } : {}),
      status: String(payload.status || 'running'),
      summary: String(payload.summary || '正在协同分析问题'),
      ...(typeof payload.durationMs === 'number' ? { durationMs: payload.durationMs } : {}),
      ...(payload.executionMode ? { executionMode: String(payload.executionMode) } : {}),
      ...(payload.parallelGroupId ? { parallelGroupId: String(payload.parallelGroupId) } : {}),
      ...(typeof payload.wallClockMs === 'number' ? { wallClockMs: payload.wallClockMs } : {}),
    })
  }
  if (name === 'tool_call' && payload) {
    upsertStreamingTraceStep({
      id: String(payload.callId || `tool-${Date.now()}`),
      kind: 'tool',
      agentName: String(payload.agentName || 'TutorCoordinator'),
      ...(payload.toolName ? { toolName: String(payload.toolName) } : {}),
      phase: 'calling',
      status: 'running',
      summary: String(payload.inputSummary || `调用工具 ${payload.toolName || ''}`),
    })
  }
  if (name === 'tool_result' && payload) {
    upsertStreamingTraceStep({
      id: String(payload.callId || `tool-${Date.now()}`),
      kind: 'tool',
      agentName: String(payload.agentName || 'TutorCoordinator'),
      ...(payload.toolName ? { toolName: String(payload.toolName) } : {}),
      phase: 'completed',
      status: String(payload.status || 'success').toLowerCase(),
      summary: String(payload.outputSummary || `工具 ${payload.toolName || ''} 执行完成`),
      ...(typeof payload.durationMs === 'number' ? { durationMs: payload.durationMs } : {}),
    })
  }
  if (name === 'knowledge') {
    streamingEvidence.value = payload
    if (['connecting', 'orchestrating', 'routing'].includes(streamingStage.value)) {
      streamingStage.value = 'knowledge'
    }
  }
  if (name === 'delta') {
    const piece = payload.content || ''
    answerStreamBuffer.push(piece)
    streamingStage.value = 'streaming'
    speech.pushStreamDelta(piece)
  }
  if (name === 'hitl_proposal' && payload && typeof payload === 'object' && 'proposalId' in payload) {
    upsertStreamingHitlProposal(payload as HitlProposalItem)
  }
  if (name === 'workspace_file_updated' && payload && typeof payload === 'object') {
    const wsUpdate = payload as WorkspaceSseUpdate
    if (wsUpdate.filename) {
      workspaceHighlightFilename.value = String(wsUpdate.filename)
    }
    void loadWorkspaceFiles(activeSessionId)
  }
  if (name === 'done') {
    answerStreamBuffer.flush()
    streamingStage.value = 'done'
    speech.finishStreamSession()
  }
}

function markRunNonResumableInMessages(targetRunId: string) {
  if (!targetRunId) return
  messages.value = messages.value.map((msg) => {
    const rawResults = msg.metadata?.results
    if (!Array.isArray(rawResults) || !rawResults.some(res => res.runId === targetRunId && res.resumable)) {
      return msg
    }
    return {
      ...msg,
      metadata: {
        ...msg.metadata,
        results: rawResults.map(res => (res.runId === targetRunId ? { ...res, resumable: false } : res)),
      },
    }
  })
}

async function finalizeStreamAnswer(
  data: any,
  activeSessionId: number,
  escalationPrompt: string,
  hasAttachments: boolean,
) {
  streamingStage.value = 'done'
  speech.finishStreamSession()

  const mergedTrace = Array.isArray(data.agentTrace) && data.agentTrace.length
    ? data.agentTrace
    : [...streamingAgentTrace.value]
  const mergedIntentRoute = (data.intentRoute as TutorIntentRoute | undefined) || streamingIntentRoute.value
  const mergedPlan = settleStreamingPlanTerminally(
    (data.executionPlan as TutorExecutionPlan | undefined) || streamingExecutionPlan.value,
  )
  const mergedScaffold = (data.metacognitiveScaffold as MetacognitiveScaffoldView | undefined) || streamingScaffold.value
  const mergedFaithfulness = (data.faithfulnessAudit as FaithfulnessAuditView | undefined) || streamingFaithfulnessAudit.value || undefined
  const mergedFaithfulnessPatch = (data.faithfulnessPatch as FaithfulnessPatchView | undefined) || streamingFaithfulnessPatch.value || undefined
  const doneProposals = Array.isArray(data.hitlProposals) ? (data.hitlProposals as HitlProposalItem[]) : []
  const mergedHitlProposals = doneProposals.length
    ? doneProposals.map((item: HitlProposalItem) => hitlProposalOverrides.value[item.proposalId] || item)
    : [...streamingHitlProposals.value]
  const finalSocratic = typeof data.socraticMode === 'boolean' ? data.socraticMode : socraticMode.value
  const resolvedRunId = (data.runId as string | undefined) || activeRunId.value || undefined
  const resolvedLoopState = (data.finalLoopState as string | undefined) || streamingLoopState.value || undefined
  const resolvedStopReason = (data.stopReason as string | undefined) || streamingStopReason.value || undefined
  const resolvedTransitions = [...streamingLoopTransitions.value]
  const resolvedCkpts = [...streamingCheckpoints.value]
  if (resolvedRunId && resolvedCkpts.length) {
    checkpointsByRunId.value = {
      ...checkpointsByRunId.value,
      [resolvedRunId]: resolvedCkpts,
    }
  }
  const enrichedData: TutorAnswerResult = {
    ...data,
    ...(mergedTrace.length ? { agentTrace: mergedTrace } : {}),
    ...(mergedIntentRoute ? { intentRoute: mergedIntentRoute } : {}),
    ...(mergedPlan ? { executionPlan: mergedPlan } : {}),
    ...(mergedScaffold && mergedScaffold.stage !== 'NONE' ? { metacognitiveScaffold: mergedScaffold } : {}),
    ...(mergedFaithfulness ? { faithfulnessAudit: mergedFaithfulness } : {}),
    ...(mergedFaithfulnessPatch ? { faithfulnessPatch: mergedFaithfulnessPatch } : {}),
    ...(mergedHitlProposals.length ? { hitlProposals: mergedHitlProposals } : {}),
    ...(finalSocratic ? { socraticMode: true } : {}),
    ...(resolvedRunId ? { runId: resolvedRunId } : {}),
    ...(resolvedLoopState ? { finalLoopState: resolvedLoopState } : {}),
    ...(resolvedStopReason ? { stopReason: resolvedStopReason } : {}),
    ...(typeof data.checkpointCount === 'number' ? { checkpointCount: data.checkpointCount } : {}),
    ...(typeof data.resumable === 'boolean' ? { resumable: data.resumable } : {}),
    ...(resolvedTransitions.length ? { loopTransitions: resolvedTransitions } : {}),
    ...(resolvedCkpts.length ? { checkpoints: resolvedCkpts } : {}),
  }
  const generatedResults: TutorAnswerResult[] = [enrichedData]
  const content = generatedResults
    .map(r => r.error ? stripLegacyModePrefix(r.error) : stripLegacyModePrefix(r.answer || r.content || ''))
    .join('\n\n')

  if (content.trim()) {
    let savedMessage: TutorChatMessage
    try {
      const saved = await learningApi.saveMessage(activeSessionId, {
        role: 'ASSISTANT',
        content: content.slice(0, 20000),
        mode: LOCKED_TUTOR_MODE,
        metadata: { results: generatedResults },
      }) as TutorChatMessage
      savedMessage = {
        ...saved,
        metadata: saved?.metadata && Object.keys(saved.metadata).length ? saved.metadata : { results: generatedResults },
      }
    } catch (e) {
      historyError.value = apiError(e, '回答已生成，但历史记录保存失败')
      savedMessage = {
        role: 'ASSISTANT',
        content: content.slice(0, 20000),
        mode: LOCKED_TUTOR_MODE,
        metadata: { results: generatedResults },
      }
    }
    messages.value.push(savedMessage)
    const pushedIndex = messages.value.length - 1
    const savedMsgKey = `${savedMessage.id != null ? `id:${savedMessage.id}` : `idx:${pushedIndex}`}-0`
    speech.transferStreamToMessage(savedMsgKey)
    if (speech.isSpeaking.value) {
      pendingHappyAfterSpeech.value = true
    } else {
      triggerHappyBriefly()
    }
    const zeroTriples = !hasAttachments && !data.error && !data.resumable && Array.isArray(data.triples) && data.triples.length === 0
    if (zeroTriples && escalationPrompt.trim()) {
      const msgKey = savedMessage.id != null ? `id:${savedMessage.id}` : `idx:${pushedIndex}`
      await triggerEscalation(msgKey, {
        prompt: escalationPrompt,
        activeSessionId,
        messageId: savedMessage.id,
        knowledgePointHint: focusEntities.value[0] || resolvedPointName.value || undefined,
      })
    }
  }
}

async function handleSteerRun(payload: { action: AgentSteerAction; instruction?: string }) {
  const runId = activeRunId.value
  if (!runId || steerBusy.value || typeof learningApi.steerAgentRun !== 'function') return
  steerBusy.value = true
  steerError.value = ''
  try {
    const receipt = await learningApi.steerAgentRun(runId, {
      action: payload.action,
      ...(payload.instruction ? { instruction: payload.instruction } : {}),
    })
    steerFeedback.value = receipt?.message || '已记录运行中调整指令'
  } catch (e) {
    steerError.value = apiError(e, '运行中控制指令发送失败')
  } finally {
    steerBusy.value = false
  }
}

async function handleLoadCheckpoints(runId: string) {
  if (!runId || checkpointsLoadingByRunId.value[runId] || typeof learningApi.fetchRunCheckpoints !== 'function') {
    return
  }
  checkpointsLoadingByRunId.value = { ...checkpointsLoadingByRunId.value, [runId]: true }
  const { [runId]: _clearedErr, ...restErr } = checkpointsErrorByRunId.value
  checkpointsErrorByRunId.value = restErr
  try {
    const resp = await learningApi.fetchRunCheckpoints(runId)
    checkpointsByRunId.value = {
      ...checkpointsByRunId.value,
      [runId]: Array.isArray(resp?.checkpoints) ? resp.checkpoints : [],
    }
    if (resp && resp.resumable === false) {
      markRunNonResumableInMessages(runId)
    }
  } catch (e) {
    checkpointsErrorByRunId.value = {
      ...checkpointsErrorByRunId.value,
      [runId]: apiError(e, '步级快照加载失败'),
    }
  } finally {
    const { [runId]: _done, ...restBusy } = checkpointsLoadingByRunId.value
    checkpointsLoadingByRunId.value = restBusy
  }
}

async function handleResumeRun(payload: {
  runId: string
  fromStepIndex?: number
  extraInstruction?: string
  messageIndex?: number
}) {
  const runId = payload?.runId
  if (!runId || loading.value || hintLoading.value || resumingRunId.value) return
  if (typeof learningApi.resumeAgentRunStream !== 'function') return

  let activeSessionId: number
  try {
    activeSessionId = await ensureActiveSession('断点续跑继续分析')
  } catch (e) {
    resumeErrorByRunId.value = { ...resumeErrorByRunId.value, [runId]: apiError(e, '无法初始化会话，请重试') }
    return
  }

  const { [runId]: _clearedErr, ...restResumeErr } = resumeErrorByRunId.value
  resumeErrorByRunId.value = restResumeErr
  resumingRunId.value = runId
  loading.value = true
  error.value = ''
  answerStreamBuffer.reset()
  streamingAnswer.value = ''
  streamingEvidence.value = null
  streamingAgentTrace.value = []
  streamingIntentRoute.value = null
  streamingExecutionPlan.value = null
  streamingHitlProposals.value = []
  clearStreamingRuntimeFields()
  activeRunId.value = runId
  streamingLoopState.value = 'REASONING'
  streamingStage.value = 'orchestrating'
  abortController = new AbortController()
  messageListRef.value?.scrollToBottom(false)
  speech.beginStreamSession('__stream__')

  const sourcePrompt = typeof payload.messageIndex === 'number'
    ? (() => {
        for (let i = payload.messageIndex - 1; i >= 0; i--) {
          if (messages.value[i]?.role === 'USER' && messages.value[i].content.trim()) {
            return messages.value[i].content.trim()
          }
        }
        return ''
      })()
    : ''

  try {
    const data = await learningApi.resumeAgentRunStream(
      runId,
      {
        ...(typeof payload.fromStepIndex === 'number' ? { fromStepIndex: payload.fromStepIndex } : {}),
        ...(payload.extraInstruction?.trim() ? { extraInstruction: payload.extraInstruction.trim() } : {}),
      },
      (name, evPayload) => handleRuntimeStreamEvent(name, evPayload, activeSessionId),
      abortController.signal,
    )
    if (!data.resumable) {
      markRunNonResumableInMessages(runId)
    }
    await finalizeStreamAnswer(data, activeSessionId, sourcePrompt, false)
  } catch (e) {
    pendingHappyAfterSpeech.value = false
    speech.stop()
    if (e instanceof DOMException && e.name === 'AbortError') {
      error.value = '已停止续跑生成。'
    } else {
      const msg = apiError(e, '断点续跑暂不可用，请稍后重试')
      resumeErrorByRunId.value = { ...resumeErrorByRunId.value, [runId]: msg }
      error.value = msg
    }
  } finally {
    loading.value = false
    resumingRunId.value = ''
    streamingStage.value = 'idle'
    answerStreamBuffer.reset()
    streamingAnswer.value = ''
    streamingEvidence.value = null
    streamingAgentTrace.value = []
    streamingIntentRoute.value = null
    streamingExecutionPlan.value = null
    streamingHitlProposals.value = []
    clearStreamingRuntimeFields()
    abortController = null
  }
}

async function submit(
  options: {
    retry?: boolean
    prompt?: string
    forceHint?: boolean
    intentHintOverride?: string
    pedagogicalOverride?: PedagogicalOverrideMode
  } = {},
) {
  const prompt = (options.prompt ?? question.value).trim()
  const retrying = Boolean(options.retry)
  const attachmentsToSend = retrying
    ? [...failedAttachments.value]
    : (!options.prompt ? pendingAttachments.value.filter(item => item.status !== 'parsing' && item.status !== 'error') : [])
  const localFilesToSend = retrying
    ? failedLocalFiles.value
    : (!options.prompt ? [...localDirectory.attachedLocalFiles.value] : [])
  const activeIntentHint = options.intentHintOverride !== undefined
    ? options.intentHintOverride.trim()
    : intentHint.value.trim()
  const activePedagogicalOverride = options.pedagogicalOverride
    || (pedagogicalStyle.value !== 'AUTO' ? pedagogicalStyle.value : undefined)

  if ((!prompt && !attachmentsToSend.length && !localFilesToSend.length) || loading.value || hintLoading.value || uploadingFiles.value) return
  speech.unlockAudio()
  greetingActive.value = false
  happyActive.value = false
  pendingHappyAfterSpeech.value = false
  speech.stop()

  const useStepHint = (attachmentsToSend.length || localFilesToSend.length)
    ? false
    : options.forceHint !== undefined
      ? options.forceHint
      : (retrying ? failedAsHint.value : stepHintEnabled.value)

  if (useStepHint) {
    await submitStepHint(prompt, retrying, Boolean(options.prompt))
    return
  }

  loading.value = true
  error.value = ''
  failedQuestion.value = ''
  failedAttachments.value = []
  failedLocalFiles.value = []
  failedAsHint.value = false
  answerStreamBuffer.reset()
  streamingAnswer.value = ''
  streamingEvidence.value = null
  streamingAgentTrace.value = []
  streamingIntentRoute.value = null
  streamingExecutionPlan.value = null
  streamingHitlProposals.value = []
  clearStreamingRuntimeFields()
  streamingStage.value = 'connecting'
  abortController = new AbortController()
  messageListRef.value?.scrollToBottom(false)
  speech.beginStreamSession('__stream__')

  const attachmentSummaries: TutorAttachmentSummary[] = attachmentsToSend.map(item => ({
    id: item.id,
    name: item.name,
    extension: item.extension,
    category: item.category,
    summaryHint: item.summaryHint,
  }))
  const localFileSummaries: TutorLocalFileSummary[] = localFilesToSend.map(item => ({
    filename: item.filename,
    extension: item.extension,
    sizeBytes: item.sizeBytes,
    truncated: item.truncated,
  }))
  const askAttachments: StreamAskAttachmentPayload[] = attachmentsToSend.map(item => ({
    id: item.id,
    name: item.name,
    category: item.category,
    extension: item.extension,
    mimeType: item.mimeType,
    extractedText: item.extractedText,
    ...(item.imageDataUrl ? { imageDataUrl: item.imageDataUrl } : {}),
  }))
  const askLocalFiles: LocalFileContextPayload[] = localFilesToSend.map(item => ({
    filename: item.filename,
    extension: item.extension,
    content: item.content,
    ...(item.sha256 ? { sha256: item.sha256 } : {}),
  }))
  const displayPrompt = prompt || (
    attachmentsToSend.length
      ? `请解析并总结我上传的文件：${attachmentsToSend.map(item => item.name).join('、').slice(0, 180)}`
      : `请审阅并分析我引用的本机文件：${localFilesToSend.map(item => item.filename).join('、').slice(0, 180)}`
  )

  const epoch = sessionEpoch
  let streamSucceeded = false
  try {
    const activeSessionId = await ensureActiveSession(displayPrompt)
    if (epoch !== sessionEpoch) return
    if (!retrying) {
      await appendUserPrompt(activeSessionId, displayPrompt, !options.prompt, attachmentSummaries, localFileSummaries)
      if (attachmentsToSend.length) {
        // 延迟 revoke 预览 URL，确保发送失败进入 failedAttachments 时仍可预览
        clearPendingAttachments(false)
      }
      if (localFilesToSend.length) {
        localDirectory.clearAttachedLocalFiles()
      }
      if (options.intentHintOverride === undefined && intentHint.value) {
        intentHint.value = ''
      }
    }

    const { historyMessages, historyEntities } = buildHistoryContext()

    const data = await learningApi.streamAsk(
      prompt,
      LOCKED_TUTOR_MODE,
      (name, payload) => {
        if (epoch !== sessionEpoch) return
        handleRuntimeStreamEvent(name, payload, activeSessionId)
      },
      abortController.signal,
      {
        historyMessages,
        historyEntities,
        sessionId: String(activeSessionId),
        ...(socraticMode.value ? { socraticMode: true } : {}),
        ...(activeIntentHint ? { intentHint: activeIntentHint } : {}),
        ...(activePedagogicalOverride ? { pedagogicalOverride: activePedagogicalOverride } : {}),
        ...(focusEntities.value.length ? { entities: focusEntities.value } : {}),
        ...(askAttachments.length ? { attachments: askAttachments } : {}),
        ...(askLocalFiles.length ? { localFiles: askLocalFiles } : {}),
      }
    )
    if (epoch !== sessionEpoch) {
      revokeAttachmentList(attachmentsToSend)
      return
    }
    await finalizeStreamAnswer(data, activeSessionId, prompt, Boolean(attachmentsToSend.length))
    streamSucceeded = true
    revokeAttachmentList(attachmentsToSend)
  } catch (e) {
    if (epoch !== sessionEpoch) {
      revokeAttachmentList(attachmentsToSend)
      return
    }
    pendingHappyAfterSpeech.value = false
    speech.stop()
    if (e instanceof DOMException && e.name === 'AbortError') {
      answerStreamBuffer.flush()
      if (streamingAnswer.value.trim()) {
        messages.value.push({
          role: 'ASSISTANT',
          content: `${streamingAnswer.value}\n\n（生成已停止，内容未完成）`,
          mode: LOCKED_TUTOR_MODE,
          metadata: { incomplete: true },
        })
      }
      error.value = '已停止生成，可修改问题后重试。'
    } else {
      error.value = apiError(e, 'AI 服务或知识图谱服务暂不可用，请检查依赖状态')
    }
    failedQuestion.value = prompt
    failedAttachments.value = attachmentsToSend
    failedLocalFiles.value = localFilesToSend
  } finally {
    if (!streamSucceeded && epoch !== sessionEpoch) {
      revokeAttachmentList(attachmentsToSend)
    }
    if (epoch === sessionEpoch) {
      loading.value = false
      streamingStage.value = 'idle'
      answerStreamBuffer.reset()
      streamingAnswer.value = ''
      streamingEvidence.value = null
      streamingAgentTrace.value = []
      streamingIntentRoute.value = null
      streamingExecutionPlan.value = null
      streamingHitlProposals.value = []
      clearStreamingRuntimeFields()
      abortController = null
      if (streamSucceeded) {
        void loadEpisodicMemory()
      }
    }
  }
}

function retryQuestion(prompt: string) {
  void submit({ retry: true, prompt })
}

function regenerateQuestion(prompt: string) {
  if (!prompt.trim() || loading.value || hintLoading.value) return
  void submit({ retry: true, prompt, forceHint: false })
}

function rerunWithIntent(prompt: string, nextHint: string) {
  if (!prompt.trim() || loading.value || hintLoading.value) return
  void submit({ retry: true, prompt, forceHint: false, intentHintOverride: nextHint })
}

function reviseByEvidence(prompt: string, audit: FaithfulnessAuditView) {
  if (!prompt.trim() || loading.value || hintLoading.value) return
  const warnings = (audit?.warningSummaries || []).filter(Boolean).slice(0, 2)
  const hintDetail = warnings.length ? `（重点核查：${warnings.join('；')}）` : ''
  const revisionPrompt = `${prompt.trim()}\n\n（请严格对照检索到的课程知识图谱三元组重新核查并修订回答${hintDetail}，仅保留有图谱依据的陈述，避免方向反转、否定冲突或遗漏限定条件。）`
  void submit({ retry: true, prompt: revisionPrompt, forceHint: false, intentHintOverride: 'qa' })
}

function handleBailoutExplain(prompt: string) {
  if (!prompt.trim() || loading.value || hintLoading.value) return
  void submit({ retry: true, prompt, forceHint: false, pedagogicalOverride: 'DIRECT_EXPLAIN' })
}

function handleProbeMissingLink(prompt: string) {
  if (!prompt.trim() || loading.value || hintLoading.value) return
  void submit({ retry: true, prompt, forceHint: false, pedagogicalOverride: 'TARGETED_PROBE' })
}

function handlePrefillReply(text: string) {
  question.value = text
  composerRef.value?.focus()
}

function selectQuickPrompt(prompt: string) {
  question.value = prompt
  composerRef.value?.focus()
}

function openGraph(entity?: string) {
  const target: LearningContext = {
    ...learningContext.value,
    ...(entity ? { entity } : {}),
  }
  void router.push(graphHref(target))
}

function toggleSidebarDesktop() {
  sidebarCollapsed.value = !sidebarCollapsed.value
}

function handleExpandSidebarClick() {
  sidebarCollapsed.value = false
  if (typeof window !== 'undefined' && window.innerWidth <= 900) {
    mobileDrawerOpen.value = !mobileDrawerOpen.value
  }
}
</script>

<template>
  <div class="tutor-page">
    <section
      class="tutor-workspace"
      aria-label="AI 学习助教工作台"
    >
      <div
        v-if="mobileDrawerOpen"
        class="tutor-drawer-backdrop"
        aria-hidden="true"
        @click="mobileDrawerOpen = false"
      ></div>

      <div
        class="tutor-sidebar-pane"
        :class="{ 'is-collapsed': sidebarCollapsed, 'is-mobile-open': mobileDrawerOpen }"
      >
        <TutorConversationList
          :sessions="sessions"
          :active-id="sessionId"
          :disabled="loading"
          :error="historyError"
          @select="selectSessionById"
          @create="newSession"
          @rename="renameSession"
          @remove="removeSessionById"
          @collapse="toggleSidebarDesktop(); mobileDrawerOpen = false"
        />
      </div>

      <div class="tutor-main-pane">
        <!-- 无边框透明画布顶行：支持“自由答疑 / 费曼自检”双学习活动切换与上下文捷径 -->
        <header
          class="tutor-canvas-header"
          :class="{ 'is-empty-state': activeActivity === 'chat' && !messages.length && !loading && !hintLoading && !error }"
        >
          <div class="tutor-canvas-left">
            <button
              type="button"
              class="icon-button tutor-expand-btn"
              :class="{ 'is-desktop-visible': sidebarCollapsed }"
              title="展开会话侧栏"
              aria-label="展开会话侧栏"
              data-testid="tutor-expand-sidebar"
              @click="handleExpandSidebarClick"
            >
              <PanelLeftOpen :size="16" />
            </button>
            <button
              v-if="sidebarCollapsed && activeActivity === 'chat'"
              type="button"
              class="tutor-topbar-new-btn"
              title="新建学习对话"
              :disabled="loading"
              @click="newSession"
            >
              <Plus :size="14" />
              <span>新对话</span>
            </button>
            <div v-squash-track="{ itemSelector: '.tutor-activity-tab', variant: 'surface' }" class="tutor-activity-tabs" role="tablist" aria-label="助教学习活动切换">
              <button
                type="button"
                role="tab"
                class="tutor-activity-tab"
                :class="{ active: activeActivity === 'chat' }"
                :aria-selected="activeActivity === 'chat'"
                data-testid="tutor-activity-chat"
                @click="activeActivity = 'chat'"
              >
                <MessageSquare :size="14" aria-hidden="true" />
                <span>自由答疑</span>
              </button>
              <button
                type="button"
                role="tab"
                class="tutor-activity-tab"
                :class="{ active: activeActivity === 'feynman' }"
                :aria-selected="activeActivity === 'feynman'"
                data-testid="tutor-activity-feynman"
                @click="activeActivity = 'feynman'"
              >
                <GraduationCap :size="14" aria-hidden="true" />
                <span>费曼自检</span>
              </button>
              <button
                type="button"
                role="tab"
                class="tutor-activity-tab"
                :class="{ active: activeActivity === 'teacher' }"
                :aria-selected="activeActivity === 'teacher'"
                data-testid="tutor-activity-teacher"
                @click="activeActivity = 'teacher'"
              >
                <MessageCircleQuestion :size="14" aria-hidden="true" />
                <span>教师答疑</span>
                <em
                  v-if="unreadTeacherCount > 0"
                  class="tutor-tab-badge"
                  data-testid="tutor-teacher-unread-badge"
                >{{ unreadTeacherCount > 99 ? '99+' : unreadTeacherCount }}</em>
              </button>
              <button
                type="button"
                role="tab"
                class="tutor-activity-tab"
                :class="{ active: activeActivity === 'debate' }"
                :aria-selected="activeActivity === 'debate'"
                data-testid="tutor-activity-debate"
                @click="activeActivity = 'debate'"
              >
                <MessageSquareText :size="14" aria-hidden="true" />
                <span>工程微研讨</span>
              </button>
            </div>
            <div v-if="activeActivity === 'chat' && (messages.length || loading || hintLoading || error)" class="tutor-topbar-titles">
              <h1 class="tutor-heading-title">
                {{ activeSessionTitle || 'AI 学习助教' }}
              </h1>
              <p class="section-description tutor-heading-subtitle">
                {{ activeSessionTitle ? '课程知识图谱增强问答' : '基于课程知识图谱进行可溯源问答与分步引导' }}
              </p>
            </div>
          </div>

          <div class="tutor-topbar-right">
            <TutorEpisodicMemoryPopover
              v-if="activeActivity === 'chat'"
              ref="episodicPopoverRef"
              :snapshot="episodicMemory"
              :busy="episodicMemoryBusy"
              @open-ledger="loadEpisodicMemory"
              @remove-entry="removeEpisodicMemoryEntry"
              @clear-all="clearAllEpisodicMemory"
              @prefill-practice="handlePrefillReply"
            />
            <button
              v-if="activeActivity === 'chat' && messages.length > 0"
              type="button"
              class="tutor-topbar-workspace-btn"
              data-testid="tutor-export-md"
              title="导出当前会话为 Markdown 复习记录"
              @click="exportActiveConversation"
            >
              <Download :size="14" aria-hidden="true" />
              <span>导出对话</span>
            </button>
            <button
              v-if="activeActivity === 'chat'"
              type="button"
              class="tutor-topbar-workspace-btn"
              :class="{ 'is-active': workspaceDrawerOpen }"
              data-testid="tutor-workspace-toggle"
              title="查看当前会话学习产物工作区"
              @click="toggleWorkspaceDrawer"
            >
              <FolderKanban :size="14" aria-hidden="true" />
              <span>学习产物</span>
              <em
                v-if="workspaceFileCount > 0"
                class="tutor-tab-badge"
                data-testid="tutor-workspace-badge"
              >{{ workspaceFileCount }}</em>
            </button>
            <button
              v-if="activeActivity === 'chat'"
              type="button"
              class="tutor-topbar-voice-btn"
              :class="{ 'is-active': speech.autoSpeak.value }"
              data-testid="tutor-topbar-autospeak"
              :title="speech.autoSpeak.value ? '自动朗读已开启，点击关闭' : '自动朗读已静音，点击开启'"
              @click="speech.unlockAudio(); speech.toggleAutoSpeak()"
            >
              <Volume2 v-if="speech.autoSpeak.value" :size="14" aria-hidden="true" />
              <VolumeX v-else :size="14" aria-hidden="true" />
              <span>{{ speech.autoSpeak.value ? '自动朗读' : '已静音' }}</span>
            </button>
            <button
              v-if="activeActivity === 'chat' && !avatarPrefs.visible.value"
              type="button"
              class="tutor-topbar-avatar-btn"
              data-testid="tutor-avatar-open-btn"
              title="唤出数字人悬浮球"
              @click="avatarPrefs.setVisible(true)"
            >
              <Sparkles :size="14" aria-hidden="true" />
              <span>唤出数字人</span>
            </button>
            <button
              v-if="activeActivity === 'chat'"
              type="button"
              class="tutor-topbar-settings-btn"
              data-testid="tutor-topbar-avatar-settings"
              title="数字人助教设置"
              @click="settingsOpen = true"
            >
              <Settings :size="14" aria-hidden="true" />
              <span>数字人设置</span>
            </button>
            <div class="tutor-topbar-context-wrap">
              <LearningContextActions :context="learningContext" current-view="tutor" compact hide-breadcrumbs />
            </div>
          </div>
        </header>

        <template v-if="activeActivity === 'chat'">
          <TutorMessageList
            ref="messageListRef"
            :messages="messages"
            :streaming-answer="streamingAnswer"
            :streaming-evidence="streamingEvidence"
            :streaming-stage="streamingStage"
            :streaming-hint-text="streamingHintText"
            :streaming-hint-level="streamingHintLevel"
            :streaming-hint-stage="streamingHintStage"
            :streaming-hint-evidence-count="streamingHintEvidenceCount"
            :streaming-agent-trace="streamingAgentTrace"
            :streaming-intent-route="streamingIntentRoute"
            :streaming-execution-plan="streamingExecutionPlan"
            :streaming-socratic-mode="socraticMode"
            :streaming-scaffold="streamingScaffold"
            :require-l3-self-check-gate="requireL3SelfCheckGate"
            :unlocked-l3-hint-keys="unlockedL3HintKeys"
            :expanded-l3-analysis-keys="expandedL3AnalysisKeys"
            :streaming-hitl-proposals="streamingHitlProposals"
            :streaming-run-id="activeRunId"
            :streaming-loop-state="streamingLoopState"
            :streaming-stop-reason="streamingStopReason"
            :streaming-loop-transitions="streamingLoopTransitions"
            :streaming-checkpoints="streamingCheckpoints"
            :streaming-steer-notice="steerFeedback"
            :checkpoints-by-run-id="checkpointsByRunId"
            :checkpoints-loading-by-run-id="checkpointsLoadingByRunId"
            :checkpoints-error-by-run-id="checkpointsErrorByRunId"
            :resuming-run-id="resumingRunId"
            :resume-error-by-run-id="resumeErrorByRunId"
            :hitl-proposal-overrides="hitlProposalOverrides"
            :hitl-busy-ids="hitlBusyIds"
            :hitl-error-by-id="hitlErrorById"
            :loading="loading"
            :error="error"
            :retry-question="failedQuestion"
            :can-retry="Boolean(failedQuestion.trim() || failedAttachments.length || failedLocalFiles.length)"
            :quick-prompts="quickPrompts"
            :hint-loading="hintLoading"
            :unresolved-by-key="unresolvedByKey"
            :triage-by-key="localTriageResults"
            :escalation-busy-keys="escalationBusyKeys"
            :escalation-error-keys="escalationErrorKeys"
            :speaking-message-key="speech.activeMessageKey.value"
            :auto-speak="speech.autoSpeak.value"
            :is-speaking="speech.isSpeaking.value"
            :is-syncing-text="speech.isSyncingText.value"
            :is-waiting-for-first-audio="speech.isWaitingForFirstAudio.value"
            :synced-message-key="speech.syncedMessageKey.value"
            :synced-text="speech.syncedText.value"
            :speech-fallback-notice="speech.speechFallbackNotice.value"
            @retry="retryQuestion"
            @copy="copyAnswer"
            @regenerate="regenerateQuestion"
            @rerun-intent="rerunWithIntent"
            @revise-by-evidence="reviseByEvidence"
            @request-hint="requestHint"
            @open-graph="openGraph"
            @quick-prompt="selectQuickPrompt"
            @inspect-citation="openCitationInspector"
            @open-teacher-qa="openTeacherQaPanel"
            @retry-escalate="retryEscalation"
            @manual-escalate="manualEscalate"
            @mark-escalation-read="markQuestionAsRead"
            @speak-message="({ key, text }) => speech.speakMessage(key, text)"
            @toggle-sound="handleMessageSoundToggle"
            @approve-hitl="handleApproveHitl"
            @reject-hitl="handleRejectHitl"
            @open-hitl-target="openHitlTarget"
            @load-checkpoints="handleLoadCheckpoints"
            @resume-run="handleResumeRun"
            @unlock-hint-gate="handleUnlockHintGate"
            @streaming-hint-analysis-toggle="streamingHintAnalysisOpen = $event"
            @bailout-explain="handleBailoutExplain"
            @prefill-reply="handlePrefillReply"
            @probe-missing-link="handleProbeMissingLink"
          />

          <div class="tutor-composer-dock">
            <TutorComposer
              ref="composerRef"
              :question="question"
              :loading="loading"
              :hint-loading="hintLoading"
              :uploading-files="uploadingFiles"
              :step-hint-enabled="stepHintEnabled"
              :socratic-mode="socraticMode"
              :pedagogical-style="pedagogicalStyle"
              :intent-hint="intentHint"
              :context="context"
              :attachments="pendingAttachments"
              :local-files="localDirectory.attachedLocalFiles.value"
              :upload-error="uploadError"
              :active-run-id="activeRunId"
              :active-loop-state="streamingLoopState"
              :active-loop-step="streamingLoopStep"
              :steer-busy="steerBusy"
              :steer-feedback="steerFeedback"
              :steer-error="steerError"
              @update:question="question = $event"
              @update:step-hint-enabled="toggleStepHintEnabled"
              @update:socratic-mode="toggleSocraticMode"
              @update:pedagogical-style="pedagogicalStyle = $event"
              @update:intent-hint="intentHint = $event"
              @add-files="handleAddFiles"
              @remove-attachment="handleRemoveAttachment"
              @remove-local-file="localDirectory.detachLocalFile"
              @submit="submit()"
              @stop="stopGenerating"
              @steer="handleSteerRun"
              @dismiss-context="contextDismissed = true"
            />
          </div>
        </template>

        <KeepAlive>
          <FeynmanTeachBackPanel
            v-if="activeActivity === 'feynman'"
            :initial-knowledge-point="initialFeynmanTopic"
            :course-id="resolvedCourseId"
            :reference-excerpt="feynmanReferenceExcerpt"
            @open-graph="openGraph"
          />
        </KeepAlive>
        <TutorTeacherQaPanel
          v-if="activeActivity === 'teacher'"
          :items="myUnresolvedQuestions"
          :loading="unresolvedLoading"
          :error="unresolvedError"
          :selected-question-id="selectedUnresolvedId"
          @refresh="loadMyUnresolvedQuestions"
          @mark-read="markQuestionAsRead"
          @ask-followup="askFollowupFromTeacherQa"
        />
        <KeepAlive>
          <TutorDebateSandboxPanel v-if="activeActivity === 'debate'" />
        </KeepAlive>
        <div
          v-if="copyFeedback"
          class="tutor-copy-toast"
          :class="{ 'is-error': copyFeedback.type === 'err' }"
          role="status"
          data-testid="tutor-copy-toast"
        >
          {{ copyFeedback.text }}
        </div>
      </div>

      <aside
        v-if="activeActivity === 'chat' && inspectedCitation"
        class="tutor-citation-drawer"
        data-testid="tutor-citation-drawer"
        aria-label="引文关联知识图谱证据"
      >
        <header class="tutor-citation-drawer-head">
          <div class="tutor-citation-drawer-title">
            <Database :size="15" aria-hidden="true" />
            <strong>引文 [{{ inspectedCitation.index }}] 证据详情</strong>
          </div>
          <button
            type="button"
            class="icon-button"
            aria-label="关闭引文详情抽屉"
            data-testid="tutor-citation-close"
            @click="closeCitationInspector"
          >
            <X :size="15" />
          </button>
        </header>
        <div class="tutor-citation-drawer-body">
          <div class="tutor-citation-focus-card">
            <span class="tutor-citation-focus-badge">当前聚焦概念</span>
            <strong>{{ inspectedCitation.entity }}</strong>
            <div class="tutor-citation-triple-spotlight">
              <span>{{ inspectedCitation.triple.subject }}</span>
              <em>— {{ inspectedCitation.triple.predicate }} —</em>
              <span>{{ inspectedCitation.triple.object }}</span>
            </div>
            <div
              v-if="formatTripleProvenanceSource(inspectedCitation.triple.provenance) || inspectedCitation.triple.provenance?.evidenceQuote || inspectedCitation.triple.provenance?.qualifiers?.length"
              class="tutor-citation-provenance"
              data-testid="tutor-citation-provenance"
            >
              <span v-if="formatTripleProvenanceSource(inspectedCitation.triple.provenance)" class="tutor-citation-provenance-source">
                课件溯源 · {{ formatTripleProvenanceSource(inspectedCitation.triple.provenance) }}
              </span>
              <div v-if="inspectedCitation.triple.provenance?.qualifiers?.length" class="tutor-citation-qualifiers">
                <span
                  v-for="(q, qIdx) in inspectedCitation.triple.provenance.qualifiers"
                  :key="`${q.kind}-${qIdx}`"
                  class="tutor-citation-qualifier-pill"
                >
                  [{{ formatQualifierKindLabel(q.kind) }}] {{ q.text }}
                </span>
              </div>
              <p v-if="inspectedCitation.triple.provenance?.evidenceQuote" class="tutor-citation-provenance-quote">
                “{{ inspectedCitation.triple.provenance.evidenceQuote }}”
              </p>
            </div>
            <div class="tutor-citation-focus-actions">
              <button
                type="button"
                class="button button-outline button-small"
                data-testid="tutor-citation-ask"
                @click="askAboutInspectedEntity(inspectedCitation.entity)"
              >
                <Sparkles :size="13" /><span>围绕此节点追问</span>
              </button>
              <button
                type="button"
                class="button button-outline button-small"
                data-testid="tutor-citation-graph"
                @click="openGraph(inspectedCitation.entity)"
              >
                <Network :size="13" /><span>查看图谱邻域</span>
              </button>
            </div>
          </div>

          <div class="tutor-citation-list-section">
            <small>本次检索全部图谱证据（{{ inspectedCitation.allTriples.length }}）</small>
            <ul class="tutor-citation-list">
              <li
                v-for="t in inspectedCitation.allTriples"
                :key="t.index"
                class="tutor-citation-row"
                :class="{ active: t.index === inspectedCitation.index }"
              >
                <span class="tutor-citation-idx">[{{ t.index }}]</span>
                <div>
                  <strong>{{ t.subject }}</strong>
                  <em> — {{ t.predicate }} — </em>
                  <span>{{ t.object }}</span>
                </div>
              </li>
            </ul>
          </div>
        </div>
      </aside>

      <Transition name="ws-backdrop-fade">
        <div
          v-if="activeActivity === 'chat' && workspaceDrawerOpen"
          class="tutor-workspace-backdrop"
          data-testid="tutor-workspace-backdrop"
          aria-hidden="true"
          @click="workspaceDrawerOpen = false"
        />
      </Transition>

      <Transition name="ws-drawer-slide">
        <TutorWorkspaceDrawer
          v-if="activeActivity === 'chat' && workspaceDrawerOpen"
          :open="workspaceDrawerOpen"
          :workspace="workspaceData"
          :loading="workspaceLoading"
          :error="workspaceError"
          :highlight-filename="workspaceHighlightFilename"
          :courses="workspaceCourses"
          :knowledge-points="workspacePoints"
          :default-course-id="resolvedCourseId"
          :default-knowledge-point-id="defaultWorkspacePointId"
          :downloading="workspaceDownloading"
          :deleting-filename="workspaceDeletingFilename"
          :saving-note="workspaceSavingNote"
          :save-note-result="workspaceSaveNoteResult"
          :save-note-error="workspaceSaveNoteError"
          :local-supported="localDirectory.supported.value"
          :local-mounted="localDirectory.isMounted.value"
          :local-needs-permission-restore="localDirectory.needsPermissionRestore.value"
          :local-directory-name="localDirectory.directoryName.value"
          :local-writable="localDirectory.writable.value"
          :local-scanning="localDirectory.scanning.value"
          :local-files="localDirectory.localFiles.value"
          :attached-local-filenames="attachedLocalFilenames"
          :pending-local-write="localDirectory.pendingWrite.value"
          :workspace-sync-statuses="workspaceSyncStatuses"
          :local-error="localDirectory.localError.value"
          :local-success-message="localDirectory.lastSuccessMessage.value"
          @close="workspaceDrawerOpen = false"
          @refresh="loadWorkspaceFiles(sessionId)"
          @download="handleWorkspaceDownload"
          @delete-file="handleWorkspaceDelete"
          @save-note="handleWorkspaceSaveNote"
          @clear-save-note-status="workspaceSaveNoteResult = null; workspaceSaveNoteError = ''"
          @open-note-target="openWorkspaceNoteTarget"
          @mount-local-dir="localDirectory.mountLocalDirectory()"
          @restore-local-dir-permission="localDirectory.restoreLocalDirectoryPermission()"
          @refresh-local-dir="localDirectory.refreshLocalFiles()"
          @unmount-local-dir="localDirectory.unmountLocalDirectory()"
          @attach-local-file="handleAttachLocalFile"
          @detach-local-file="localDirectory.detachLocalFile"
          @preview-local-write="handlePreviewLocalWrite"
          @change-local-write-target="handleChangeLocalWriteTarget"
          @confirm-local-write="localDirectory.confirmWriteToLocalDirectory()"
          @cancel-local-write="localDirectory.cancelPendingWrite()"
        />
      </Transition>
    </section>

    <TutorAvatarStage
      v-if="activeActivity === 'chat' && avatarPrefs.visible.value"
      :avatar-state="avatarState"
      :lip-sync-weights="speech.lipSyncWeights.value"
      :sentence-ended-tick="speech.sentenceEndedTick.value"
      :auto-speak="speech.autoSpeak.value"
      :is-speaking="speech.isSpeaking.value"
      :is-waiting-for-first-audio="speech.isWaitingForFirstAudio.value"
      :speech-backend="speech.speechBackend.value"
      :nickname="avatarPrefs.nickname.value"
      :skin-id="avatarPrefs.skinId.value"
      :orb-size="avatarPrefs.orbSize.value"
      :look-at-enabled="avatarPrefs.lookAtEnabled.value"
      :position="avatarPrefs.position.value"
      :collapsed="!avatarPrefs.visible.value"
      :left-obstruction-px="sidebarCollapsed ? 76 : 304"
      :right-obstruction-px="activeRightDrawerWidth"
      :bottom-obstruction-px="inspectedCitation ? 168 : (loading && activeRunId ? 156 : 0)"
      @update:position="avatarPrefs.setPosition"
      @manifest-loaded="handleManifestLoaded"
    />

    <TutorAvatarSettingsModal
      :open="settingsOpen"
      :nickname="avatarPrefs.nickname.value"
      :visible="avatarPrefs.visible.value"
      :skin-id="avatarPrefs.skinId.value"
      :skins="manifestSkins"
      :orb-size="avatarPrefs.orbSize.value"
      :look-at-enabled="avatarPrefs.lookAtEnabled.value"
      :auto-speak="speech.autoSpeak.value"
      :rate="speech.rate.value"
      :is-speaking="speech.isSpeaking.value"
      @close="settingsOpen = false"
      @update:nickname="avatarPrefs.setNickname"
      @update:visible="avatarPrefs.setVisible"
      @update:skin-id="avatarPrefs.setSkinId"
      @update:orb-size="avatarPrefs.setOrbSize"
      @update:look-at-enabled="avatarPrefs.setLookAtEnabled"
      @toggle-auto-speak="speech.unlockAudio(); speech.toggleAutoSpeak()"
      @update:rate="speech.setRate"
      @preview-voice="previewAvatarVoice"
      @reset-position="avatarPrefs.resetPosition()"
      @reset-all="avatarPrefs.resetAll()"
    />

    <ConfirmDialog
      :open="confirmDeleteSessionId !== null"
      title="删除历史对话"
      message="删除后该对话的提问与答疑记录将无法恢复，确定继续吗？"
      confirm-label="确认删除"
      tone="danger"
      :busy="deletingSession"
      @cancel="confirmDeleteSessionId = null"
      @confirm="confirmDeleteSessionId !== null && deleteSession(confirmDeleteSessionId)"
    />
  </div>
</template>

<style scoped>
.tutor-page {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  min-width: 0;
  background: var(--surface);
}

.tutor-workspace {
  position: relative;
  display: flex;
  flex: 1;
  min-height: 0;
  min-width: 0;
  background: var(--surface);
  overflow: hidden;
}

.tutor-sidebar-pane {
  width: 228px;
  flex-shrink: 0;
  height: 100%;
  border-right: 1px solid var(--border-soft);
  transition: width var(--motion), opacity var(--motion);
  overflow: hidden;
}

.tutor-sidebar-pane.is-collapsed {
  width: 0;
  border-right: 0;
  opacity: 0;
  visibility: hidden;
  pointer-events: none;
}

.tutor-main-pane {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  min-height: 0;
  background: var(--surface);
}

.tutor-workspace-backdrop {
  position: fixed;
  inset: 0;
  z-index: 990;
  background: var(--surface-overlay);
  backdrop-filter: blur(2px);
}

.ws-backdrop-fade-enter-active {
  transition: opacity 220ms ease-out;
}

.ws-backdrop-fade-leave-active {
  transition: opacity 160ms ease-out;
}

.ws-backdrop-fade-enter-from,
.ws-backdrop-fade-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .ws-backdrop-fade-enter-active,
  .ws-backdrop-fade-leave-active {
    transition: none;
  }
}

.tutor-canvas-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  min-height: 44px;
  padding: 12px 24px 4px;
  flex-shrink: 0;
}

.tutor-canvas-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
  max-width: 100%;
  flex: 1 1 auto;
}

.tutor-topbar-titles {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
  max-width: 100%;
  flex: 1 1 160px;
}

.tutor-heading-title {
  margin: 0;
  color: var(--text);
  font-size: 16px;
  font-weight: 650;
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex-shrink: 1;
  min-width: 0;
  max-width: 20ch;
}

.tutor-heading-subtitle {
  margin: 0;
  color: var(--text-subtle);
  font-size: 12px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}

.tutor-topbar-right {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 6px;
  flex: 0 1 auto;
  min-width: 0;
  max-width: 100%;
  margin-left: auto;
  overflow-x: auto;
  scrollbar-width: none;
}

.tutor-topbar-right::-webkit-scrollbar {
  display: none;
}

.tutor-topbar-context-wrap {
  display: flex;
  align-items: center;
}

.tutor-topbar-context-wrap :deep(.context-actions.compact) {
  margin-top: 0;
}

.tutor-topbar-context-wrap :deep(.context-action) {
  min-height: 28px;
  padding: 4px 10px;
}

.tutor-topbar-voice-btn,
.tutor-topbar-avatar-btn,
.tutor-topbar-settings-btn,
.tutor-topbar-workspace-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 4px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.tutor-topbar-voice-btn.is-active,
.tutor-topbar-workspace-btn.is-active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.tutor-topbar-avatar-btn {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 22%, transparent);
}

.tutor-topbar-settings-btn:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
}

.tutor-expand-btn {
  display: none;
  width: 32px;
  height: 32px;
  min-height: 32px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  flex-shrink: 0;
}

.tutor-expand-btn.is-desktop-visible {
  display: grid;
}

.tutor-topbar-new-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 4px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 18%, transparent);
  border-radius: var(--radius-sm);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  flex-shrink: 0;
}

.tutor-topbar-new-btn:hover:not(:disabled) {
  border-color: var(--border-focus);
}

.tutor-activity-tabs {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  background: var(--surface-tint);
  border-radius: var(--radius-sm);
  flex-shrink: 0;
}

.tutor-activity-tab {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
}

.tutor-activity-tab.active {
  color: var(--accent-strong);
  background: var(--surface);
  box-shadow: var(--shadow-xs);
  font-weight: 600;
}

.tutor-tab-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: 12px;
  line-height: 1;
  font-style: normal;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.tutor-composer-dock {
  position: relative;
  flex-shrink: 0;
  padding: 4px 24px 16px;
  background: var(--surface);
}

.tutor-composer-dock::before {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 100%;
  height: 20px;
  background: linear-gradient(to bottom, transparent, var(--surface));
  pointer-events: none;
  content: "";
}

.tutor-drawer-backdrop {
  display: none;
}

@media (max-width: 1360px) and (min-width: 901px) {
  .tutor-canvas-header {
    flex-wrap: nowrap;
    gap: 6px 8px;
    padding: 8px 16px 4px;
  }

  .tutor-canvas-left {
    flex-wrap: nowrap;
    gap: 6px;
  }

  .tutor-heading-subtitle {
    display: none;
  }

  .tutor-heading-title {
    max-width: 12ch;
    font-size: 14px;
  }

  .tutor-topbar-right {
    flex-wrap: nowrap;
    gap: 6px;
    flex-shrink: 0;
  }

  .tutor-topbar-voice-btn,
  .tutor-topbar-avatar-btn,
  .tutor-topbar-settings-btn,
  .tutor-topbar-workspace-btn {
    padding: 4px 8px;
    gap: 4px;
  }

  .tutor-topbar-context-wrap {
    display: none;
  }
}

@media (max-width: 1120px) {
  .tutor-canvas-header {
    flex-wrap: wrap;
  }

  .tutor-topbar-right {
    flex-wrap: wrap;
  }

  .tutor-heading-subtitle {
    display: none;
  }
}

@media (max-width: 900px) {
  .tutor-expand-btn {
    display: grid;
  }

  .tutor-sidebar-pane {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
    z-index: 20;
    width: min(268px, 85%);
    box-shadow: var(--shadow-md);
    transform: translateX(-100%);
    transition: transform var(--motion);
  }

  .tutor-sidebar-pane.is-collapsed {
    width: min(268px, 85%);
    opacity: 1;
    visibility: visible;
    pointer-events: auto;
    border-right: 1px solid var(--border-soft);
  }

  .tutor-sidebar-pane.is-mobile-open {
    transform: translateX(0);
  }

  .tutor-drawer-backdrop {
    display: block;
    position: absolute;
    inset: 0;
    z-index: 15;
    background: var(--el-overlay-color-light);
  }

  .tutor-canvas-header {
    padding: 8px 16px 4px;
  }

  .tutor-topbar-context-wrap {
    display: none;
  }

  .tutor-composer-dock {
    padding: 4px 16px 12px;
  }
}

.tutor-copy-toast {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 1300;
  pointer-events: none;
  padding: 8px 16px;
  color: var(--accent-strong);
  background: var(--surface);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-sm);
  box-shadow: var(--shadow-md);
  font-size: 13px;
  font-weight: 600;
}

.tutor-copy-toast.is-error {
  color: var(--danger);
  border-color: var(--danger-border);
  background: var(--danger-soft);
}

.tutor-citation-drawer {
  width: 312px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--surface-soft);
  border-left: 1px solid var(--border-default);
}

.tutor-citation-drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-soft);
}

.tutor-citation-drawer-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  color: var(--text);
  font-size: 14px;
  overflow-wrap: anywhere;
}

.tutor-citation-drawer-title svg {
  color: var(--accent);
}

.tutor-citation-drawer-body {
  flex: 1;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.tutor-citation-focus-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.tutor-citation-focus-badge {
  align-self: flex-start;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
}

.tutor-citation-focus-card > strong {
  font-size: 15px;
  color: var(--text);
}

.tutor-citation-triple-spotlight {
  min-width: 0;
  padding: 8px 12px;
  background: var(--surface-tint);
  border-radius: var(--radius-xs);
  font-size: 13px;
  line-height: 1.5;
  color: var(--text);
  overflow-wrap: anywhere;
}

.tutor-citation-triple-spotlight em {
  color: var(--accent-strong);
  font-style: normal;
  font-weight: 600;
}

.tutor-citation-provenance {
  display: grid;
  gap: 5px;
  min-width: 0;
  padding: 8px 10px;
  background: var(--surface-soft);
  border-left: 2px solid var(--accent);
  border-radius: var(--radius-xs);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.tutor-citation-provenance-source {
  color: var(--accent-strong);
  font-weight: 600;
}

.tutor-citation-qualifiers {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.tutor-citation-qualifier-pill {
  padding: 1px 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
}

.tutor-citation-provenance-quote {
  margin: 0;
  color: var(--text-muted);
}

.tutor-citation-focus-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-citation-list-section > small {
  display: block;
  margin-bottom: 8px;
  color: var(--text-subtle);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutor-citation-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tutor-citation-row {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  min-width: 0;
  padding: 8px 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.tutor-citation-row.active {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.tutor-citation-row em {
  color: var(--text-muted);
  font-style: normal;
}

.tutor-citation-idx {
  color: var(--accent-strong);
  font-family: var(--font-mono);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 1360px) and (min-width: 901px) {
  .tutor-canvas-header {
    flex-wrap: nowrap;
    gap: 6px 8px;
    padding: 8px 16px 4px;
  }

  .tutor-canvas-left {
    flex-wrap: nowrap;
    gap: 6px;
  }

  .tutor-heading-subtitle {
    display: none;
  }

  .tutor-heading-title {
    max-width: 12ch;
    font-size: 14px;
  }

  .tutor-topbar-right {
    flex-wrap: nowrap;
    gap: 6px;
    flex-shrink: 0;
  }

  .tutor-topbar-voice-btn,
  .tutor-topbar-avatar-btn,
  .tutor-topbar-settings-btn,
  .tutor-topbar-workspace-btn {
    padding: 4px 8px;
    gap: 4px;
  }

  .tutor-topbar-context-wrap {
    display: none;
  }
}

@media (max-width: 1120px) {
  .tutor-citation-drawer {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    z-index: 25;
    width: min(320px, 88%);
    box-shadow: var(--shadow-md);
  }
}

@media (max-width: 620px) {
  .tutor-canvas-header {
    padding: 8px var(--card-padding) 4px;
    flex-wrap: wrap;
  }

  .tutor-canvas-left {
    flex-wrap: wrap;
  }

  .tutor-activity-tabs {
    max-width: 100%;
    overflow-x: auto;
  }

  .tutor-composer-dock {
    padding: 4px var(--card-padding) 12px;
  }

  .tutor-citation-drawer {
    width: 100%;
  }

  .tutor-citation-drawer-body,
  .tutor-citation-focus-card {
    padding: var(--card-padding);
  }

  .tutor-copy-toast {
    right: 16px;
    left: 16px;
    bottom: 72px;
    text-align: center;
  }
}
</style>
