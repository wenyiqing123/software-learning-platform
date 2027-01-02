<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  AlertTriangle,
  CheckCircle2,
  Download,
  FileSpreadsheet,
  FileText,
  GitBranch,
  Layers,
  Plus,
  RefreshCw,
  Trash2,
  UploadCloud,
} from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import { adminCourseApi } from '../api/domainServices'
import type {
  Course,
  PptExtractedTripleDraft,
  PptPipelineCommitOutcome,
  PptPipelineJobSummary,
  PptPipelineJobView,
  PptPipelineReviewDraft,
} from '../api/types'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import FeedbackState from '../components/FeedbackState.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import SectionHeading from '../components/SectionHeading.vue'
import type { ObservableProgressStatus, ProgressStepMilestone } from '../composables/useObservableProgress'
import { useFormBaseline, useUnsavedChanges } from '../composables/useUnsavedChanges'
import { formatBytes } from '../composables/useObservableProgress'

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const router = useRouter()

const MAX_PPTX_BYTES = 15 * 1024 * 1024

// 上传与配置表单状态
const fileInputRef = ref<HTMLInputElement | null>(null)
const selectedFile = ref<File | null>(null)
const dragActive = ref(false)
const uploadMode = ref<'CREATE_NEW' | 'ATTACH_EXISTING'>('CREATE_NEW')
const existingCourseId = ref<number | undefined>(undefined)
const subjectName = ref('')
const courseTitle = ref('')
const courseCode = ref('')
const term = ref('2026 秋季')
const uploading = ref(false)

// 已有 Space 3 课程清单（供追加入库模式选择）
const adminCourses = ref<Course[]>([])
const space3Courses = computed(() =>
  adminCourses.value.filter(c => Number((c as Course & { graphSpaceId?: number }).graphSpaceId) === 3),
)

// 流水线任务队列与当前视图状态
const jobs = ref<PptPipelineJobSummary[]>([])
const selectedJob = ref<PptPipelineJobView | null>(null)
const editableDraft = ref<PptPipelineReviewDraft | null>(null)
const loadingJobs = ref(true)
const committing = ref(false)
const cancelling = ref(false)
const exportingFormat = ref<'json' | 'csv' | ''>('')
const error = ref('')
const notice = ref('')

// SSE / 轮询与生命周期资源清理
let sseAbortController: AbortController | null = null
let pollTimer: ReturnType<typeof setTimeout> | null = null
let activeWatchJobId = ''
let jobSelectSeq = 0

// 确认对话框状态
interface ConfirmState {
  title: string
  message: string
  confirmLabel: string
  cancelLabel: string
  tone: 'warning' | 'danger' | 'default'
}
const confirmState = ref<ConfirmState | null>(null)
let confirmResolver: ((ok: boolean) => void) | null = null

function requestConfirm(options: ConfirmState): Promise<boolean> {
  if (confirmResolver !== null) return Promise.resolve(false)
  confirmState.value = options
  return new Promise<boolean>((resolve) => {
    confirmResolver = resolve
  })
}

function resolveConfirm(confirmed: boolean) {
  const fn = confirmResolver
  confirmResolver = null
  confirmState.value = null
  fn?.(confirmed)
}

// 未保存审校草案防护
const { isDirty: isBaselineDirty, resetBaseline } = useFormBaseline(() => ({
  draft: editableDraft.value,
}))
const isReviewDirty = computed(() =>
  selectedJob.value?.status === 'PENDING_REVIEW'
  && editableDraft.value !== null
  && isBaselineDirty(),
)
const { confirmIfDirty } = useUnsavedChanges(isReviewDirty, {
  message: '当前 PPT 建课审校草案存在未提交修改，离开后将丢失本次审校编辑，确定离开吗？',
  confirmLeave: () => requestConfirm({
    title: '放弃未提交的审校更改？',
    message: '当前课程大纲、三元组或题目草案有未保存更改，确认离开或切换任务吗？',
    confirmLabel: '确认离开',
    cancelLabel: '继续审校',
    tone: 'warning',
  }),
})

function cloneDraftForReview(draft: PptPipelineReviewDraft): PptPipelineReviewDraft {
  const cloned = JSON.parse(JSON.stringify(draft)) as PptPipelineReviewDraft
  cloned.questionDrafts = (cloned.questionDrafts ?? []).map(q => ({
    ...q,
    included: q.included !== false,
  }))
  cloned.triples = (cloned.triples ?? []).map(t => ({
    ...t,
    slideNumbers: Array.isArray(t.slideNumbers) ? [...t.slideNumbers] : [],
    guardFlags: Array.isArray(t.guardFlags) ? [...t.guardFlags] : [],
  }))
  return cloned
}

function ruleFlagLabel(flag: string): string {
  switch (flag) {
    case 'POSSIBLE_IRREFLEXIVE_SELF_LOOP': return '反自环告警'
    case 'POSSIBLE_CLAUSAL_SUBJECT': return '长从句主语'
    case 'ASYMMETRIC_RELATION_CONFLICT': return '前置于逆边冲突'
    case 'OPPOSITE_RELATION_CONFLICT': return '极性互斥冲突'
    case 'CROSS_GRAPH_PREREQ_CYCLE': return '跨图谱先修环路'
    case 'CROSS_GRAPH_ASYMMETRIC_CONFLICT': return '跨图谱逆边冲突'
    case 'CROSS_GRAPH_OPPOSITE_CONFLICT': return '跨图谱极性冲突'
    case 'ENTITY_CANONICAL_SUGGESTION': return '存量实体归并建议'
    default: return flag
  }
}

function applyCanonicalEntitySuggestion(triple: PptExtractedTripleDraft, side: 'subject' | 'object') {
  if (side === 'subject' && triple.canonicalSubjectSuggestion) {
    triple.subject = triple.canonicalSubjectSuggestion
    triple.canonicalSubjectSuggestion = null
  } else if (side === 'object' && triple.canonicalObjectSuggestion) {
    triple.object = triple.canonicalObjectSuggestion
    triple.canonicalObjectSuggestion = null
  }
  if (!triple.canonicalSubjectSuggestion && !triple.canonicalObjectSuggestion && Array.isArray(triple.guardFlags)) {
    triple.guardFlags = triple.guardFlags.filter(f => f !== 'ENTITY_CANONICAL_SUGGESTION')
  }
}

function syncEditableDraft(job: PptPipelineJobView | null) {
  if (!job || job.status !== 'PENDING_REVIEW' || !job.draft) {
    editableDraft.value = null
    resetBaseline({ draft: null })
    return
  }
  const cloned = cloneDraftForReview(job.draft)
  editableDraft.value = cloned
  resetBaseline({ draft: cloned })
}

function isNonTerminalStatus(status?: string): boolean {
  return ['QUEUED', 'PARSING', 'EXTRACTING', 'DRAFTING', 'COMMITTING'].includes(String(status || ''))
}

function statusLabel(status?: string): string {
  switch (status) {
    case 'QUEUED': return '已入队'
    case 'PARSING': return '解析课件'
    case 'EXTRACTING': return 'iter2 抽取'
    case 'DRAFTING': return '课程编排'
    case 'PENDING_REVIEW': return '待审校确认'
    case 'COMMITTING': return '受控入库中'
    case 'COMPLETED': return '建课完成'
    case 'DEGRADED_EXPORT_PENDING': return '课程已建（图谱待补录）'
    case 'FAILED': return '执行失败'
    case 'CANCELLED': return '已取消'
    case 'EXPIRED': return '草案已过期'
    default: return status || '未知状态'
  }
}

function statusToneClass(status?: string): string {
  switch (status) {
    case 'COMPLETED': return 'is-ok'
    case 'PENDING_REVIEW': return 'is-info'
    case 'DEGRADED_EXPORT_PENDING':
    case 'EXPIRED': return 'is-warn'
    case 'FAILED':
    case 'CANCELLED': return 'is-err'
    default: return 'is-muted'
  }
}

const progressBarStatus = computed<ObservableProgressStatus>(() => {
  const s = selectedJob.value?.status
  if (s === 'COMPLETED' || s === 'PENDING_REVIEW' || s === 'DEGRADED_EXPORT_PENDING') return 'completed'
  if (s === 'FAILED') return 'error'
  if (s === 'CANCELLED' || s === 'EXPIRED') return 'canceled'
  return 'active'
})

const stageMilestones = computed<ProgressStepMilestone[]>(() => {
  const s = selectedJob.value?.status
  const stageIdx = (() => {
    switch (s) {
      case 'QUEUED':
      case 'PARSING':
        return 0
      case 'EXTRACTING':
      case 'DRAFTING':
        return 1
      case 'PENDING_REVIEW':
        return 2
      case 'COMMITTING':
        return 3
      case 'COMPLETED':
      case 'DEGRADED_EXPORT_PENDING':
        return 4
      default:
        return -1
    }
  })()

  const failed = s === 'FAILED'
  const stateFor = (idx: number): ProgressStepMilestone['state'] => {
    if (failed) return idx === 0 ? 'error' : 'pending'
    if (stageIdx >= 4) return 'done'
    if (idx < stageIdx) return 'done'
    if (idx === stageIdx) return idx === 2 ? 'done' : 'active'
    return 'pending'
  }

  return [
    { key: 'parse', label: '1. 解析 PPTX', state: stateFor(0) },
    { key: 'extract', label: '2. iter2 抽取与课程编排', state: stateFor(1) },
    { key: 'review', label: '3. 管理员审校确认', state: stateFor(2) },
    { key: 'commit', label: '4. 建课与 Space 3 写入', state: stateFor(3) },
  ]
})

const selectedTriplesCount = computed(() =>
  (editableDraft.value?.triples ?? []).filter(t => t.selected).length,
)

const totalTriplesCount = computed(() => editableDraft.value?.triples?.length ?? 0)

const totalKnowledgePointsCount = computed(() =>
  (editableDraft.value?.chapters ?? []).reduce((acc, ch) => acc + (ch.knowledgePoints?.length ?? 0), 0),
)

const includedQuestionsCount = computed(() =>
  (editableDraft.value?.questionDrafts ?? []).filter(q => q.included !== false).length,
)

const exportablePendingTriples = computed(() => {
  const job = selectedJob.value
  if (!job) return []
  if (job.pendingExportTriples?.length) return job.pendingExportTriples
  if (job.commitOutcome?.pendingExportTriples?.length) return job.commitOutcome.pendingExportTriples
  return []
})

const hasJobResultOrReview = computed(() => Boolean(
  (selectedJob.value
    && (selectedJob.value.status === 'COMPLETED' || selectedJob.value.status === 'DEGRADED_EXPORT_PENDING')
    && selectedJob.value.commitOutcome)
  || (selectedJob.value?.status === 'PENDING_REVIEW' && editableDraft.value),
))

function validatePptxFile(file: File | null): string {
  if (!file) return '请先选择 .pptx 课件文件。'
  if (!file.name.toLowerCase().endsWith('.pptx')) {
    return '仅支持 .pptx 格式的 PowerPoint 课件文件（暂不支持旧版 .ppt 或其他文档）。'
  }
  if (file.size <= 0) {
    return '选中的 .pptx 文件内容为空，请更换有效课件。'
  }
  if (file.size > MAX_PPTX_BYTES) {
    return `课件大小（${formatBytes(file.size)}）超过 15 MB 上限，请精简图片或拆分章节后上传。`
  }
  return ''
}

function assignPickedFile(file: File | null) {
  error.value = ''
  notice.value = ''
  if (!file) {
    selectedFile.value = null
    return
  }
  const err = validatePptxFile(file)
  if (err) {
    selectedFile.value = null
    error.value = err
    return
  }
  selectedFile.value = file
  if (!courseTitle.value.trim()) {
    courseTitle.value = file.name.replace(/\.pptx$/i, '')
  }
}

function onFilePicked(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0] || null
  assignPickedFile(file)
  input.value = ''
}

function onDropFile(event: DragEvent) {
  dragActive.value = false
  const file = event.dataTransfer?.files?.[0] || null
  assignPickedFile(file)
}

function triggerFilePick() {
  fileInputRef.value?.click()
}

function stopWatching() {
  activeWatchJobId = ''
  if (sseAbortController) {
    sseAbortController.abort()
    sseAbortController = null
  }
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function upsertJobSummary(summary: PptPipelineJobSummary) {
  const idx = jobs.value.findIndex(j => j.jobId === summary.jobId)
  if (idx >= 0) {
    jobs.value[idx] = { ...jobs.value[idx], ...summary }
  } else {
    jobs.value.unshift(summary)
  }
}

function applyJobUpdate(view: PptPipelineJobView) {
  const prevStatus = selectedJob.value?.status
  const sameJob = selectedJob.value?.jobId === view.jobId
  selectedJob.value = view
  upsertJobSummary(view)
  if (!sameJob || prevStatus !== view.status) {
    syncEditableDraft(view)
  }
}

async function watchJobProgress(jobId: string) {
  stopWatching()
  activeWatchJobId = jobId
  const controller = new AbortController()
  sseAbortController = controller

  try {
    await learningApi.streamPptPipelineJob(
      jobId,
      (_event, job) => {
        if (activeWatchJobId !== jobId) return
        applyJobUpdate(job)
        if (!isNonTerminalStatus(job.status)) {
          stopWatching()
        }
      },
      controller.signal,
    )
    if (activeWatchJobId === jobId && selectedJob.value && isNonTerminalStatus(selectedJob.value.status)) {
      schedulePollFallback(jobId)
    }
  } catch (err) {
    if (controller.signal.aborted || activeWatchJobId !== jobId) return
    // SSE 断流或代理中断时优雅降级为短轮询
    if (selectedJob.value && isNonTerminalStatus(selectedJob.value.status)) {
      schedulePollFallback(jobId)
    } else if (err instanceof Error && err.message) {
      error.value = err.message
    }
  }
}

function schedulePollFallback(jobId: string) {
  if (activeWatchJobId !== jobId || pollTimer) return
  pollTimer = setTimeout(async () => {
    pollTimer = null
    if (activeWatchJobId !== jobId) return
    try {
      const fresh = await learningApi.getPptPipelineJob(jobId)
      if (activeWatchJobId !== jobId) return
      applyJobUpdate(fresh)
      if (isNonTerminalStatus(fresh.status)) {
        schedulePollFallback(jobId)
      } else {
        stopWatching()
      }
    } catch {
      // 单次轮询失败再重试一次，避免偶发网络波动
      if (activeWatchJobId === jobId && selectedJob.value && isNonTerminalStatus(selectedJob.value.status)) {
        schedulePollFallback(jobId)
      }
    }
  }, 1500)
}

async function loadInitialData() {
  loadingJobs.value = true
  error.value = ''
  try {
    const [courseList, jobList] = await Promise.all([
      adminCourseApi.listCourses<Course[]>().catch(() => [] as Course[]),
      learningApi.listPptPipelineJobs(),
    ])
    adminCourses.value = Array.isArray(courseList) ? courseList : []
    if (!existingCourseId.value && space3Courses.value.length > 0) {
      existingCourseId.value = space3Courses.value[0].id
    }
    jobs.value = Array.isArray(jobList) ? jobList : []
    if (jobs.value.length > 0) {
      await selectJob(jobs.value[0].jobId, true)
    }
  } catch (cause) {
    error.value = apiError(cause, 'PPT 智能建课任务列表暂时无法加载。')
  } finally {
    loadingJobs.value = false
  }
}

async function refreshCurrent() {
  error.value = ''
  try {
    const list = await learningApi.listPptPipelineJobs()
    jobs.value = Array.isArray(list) ? list : []
    if (selectedJob.value) {
      const fresh = await learningApi.getPptPipelineJob(selectedJob.value.jobId)
      applyJobUpdate(fresh)
      if (isNonTerminalStatus(fresh.status) && activeWatchJobId !== fresh.jobId) {
        void watchJobProgress(fresh.jobId)
      }
    }
  } catch (cause) {
    error.value = apiError(cause, '刷新任务状态失败，请稍后重试。')
  }
}

async function selectJob(jobId: string, skipDirtyCheck = false) {
  if (!jobId) return
  if (selectedJob.value?.jobId === jobId && !skipDirtyCheck) return
  if (!skipDirtyCheck && !(await confirmIfDirty())) return

  const seq = ++jobSelectSeq
  error.value = ''
  notice.value = ''
  stopWatching()
  try {
    const detail = await learningApi.getPptPipelineJob(jobId)
    if (seq !== jobSelectSeq) return
    applyJobUpdate(detail)
    if (isNonTerminalStatus(detail.status)) {
      void watchJobProgress(detail.jobId)
    }
  } catch (cause) {
    if (seq === jobSelectSeq) {
      error.value = apiError(cause, '无法加载该建课任务详情。')
    }
  }
}

async function startPipelineUpload() {
  if (uploading.value) return
  const validationErr = validatePptxFile(selectedFile.value)
  if (validationErr) {
    error.value = validationErr
    return
  }
  if (uploadMode.value === 'ATTACH_EXISTING' && !existingCourseId.value) {
    error.value = '追加入库模式请先选择目标 Space 3 课程，或切换为“新建课程”。'
    return
  }
  if (!(await confirmIfDirty())) return

  uploading.value = true
  error.value = ''
  notice.value = ''
  try {
    const formData = new FormData()
    formData.append('file', selectedFile.value as File, (selectedFile.value as File).name)
    formData.append('targetSpaceId', '3')
    formData.append('mode', uploadMode.value)
    if (uploadMode.value === 'ATTACH_EXISTING' && existingCourseId.value) {
      formData.append('existingCourseId', String(existingCourseId.value))
    }
    if (subjectName.value.trim()) formData.append('subjectName', subjectName.value.trim())
    if (courseTitle.value.trim()) formData.append('courseTitle', courseTitle.value.trim())
    if (courseCode.value.trim()) formData.append('courseCode', courseCode.value.trim())
    if (term.value.trim()) formData.append('term', term.value.trim())

    const summary = await learningApi.createPptPipelineJob(formData)
    upsertJobSummary(summary)
    selectedJob.value = {
      ...summary,
      traceId: '',
      draft: null,
      pendingExportTriples: [],
    }
    syncEditableDraft(selectedJob.value)
    notice.value = `任务 ${summary.jobId} 已创建，正在后台解析与抽取知识三元组。`
    selectedFile.value = null
    void watchJobProgress(summary.jobId)
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : apiError(cause, '上传创建建课任务失败。')
  } finally {
    uploading.value = false
  }
}

function toggleSelectAllTriples(mode: 'new' | 'all' | 'none') {
  if (!editableDraft.value) return
  for (const item of editableDraft.value.triples) {
    if (mode === 'all') item.selected = true
    else if (mode === 'none') item.selected = false
    else {
      const blockingFlags = (item.guardFlags ?? []).filter(f => f !== 'ENTITY_CANONICAL_SUGGESTION')
      item.selected = item.graphStatus !== 'EXISTS_IN_GRAPH'
        && item.candidateStage !== 'PASS1_RECOVERY'
        && blockingFlags.length === 0
    }
  }
}

function addManualTripleRow() {
  if (!editableDraft.value) return
  editableDraft.value.triples.unshift({
    id: `manual-${Date.now()}`,
    subject: '',
    predicate: '关联',
    object: '',
    confidence: 0.9,
    graphStatus: 'NEW',
    selected: true,
    sourceDocument: editableDraft.value.courseDraft.sourceFilename,
    section: '',
    slideNumbers: [],
    evidenceQuote: '管理员手动补充',
    subjectName: subjectName.value.trim() || editableDraft.value.courseDraft.courseTitle,
    evidenceStatus: 'MANUAL',
    guardFlags: [],
    candidateStage: 'MANUAL',
  })
}

function removeTripleRow(index: number) {
  editableDraft.value?.triples.splice(index, 1)
}

function removeChapter(chIndex: number) {
  if (!editableDraft.value || editableDraft.value.chapters.length <= 1) return
  const removedKeys = new Set(
    editableDraft.value.chapters[chIndex].knowledgePoints.map(kp => kp.tempKey),
  )
  editableDraft.value.chapters.splice(chIndex, 1)
  pruneOrphanQuestions(removedKeys)
}

function removeKnowledgePoint(chIndex: number, kpIndex: number) {
  if (!editableDraft.value || totalKnowledgePointsCount.value <= 1) return
  const chapter = editableDraft.value.chapters[chIndex]
  if (!chapter || chapter.knowledgePoints.length <= 1) return
  const removed = chapter.knowledgePoints[kpIndex]
  chapter.knowledgePoints.splice(kpIndex, 1)
  if (removed?.tempKey) {
    pruneOrphanQuestions(new Set([removed.tempKey]))
  }
}

function pruneOrphanQuestions(removedKeys: Set<string>) {
  if (!editableDraft.value || !removedKeys.size) return
  const validKeys = new Set<string>()
  let firstValid = ''
  for (const ch of editableDraft.value.chapters) {
    for (const kp of ch.knowledgePoints) {
      validKeys.add(kp.tempKey)
      if (!firstValid) firstValid = kp.tempKey
    }
  }
  for (const ch of editableDraft.value.chapters) {
    for (const kp of ch.knowledgePoints) {
      kp.prerequisitesTempKeys = kp.prerequisitesTempKeys.filter(k => validKeys.has(k) && k !== kp.tempKey)
    }
  }
  editableDraft.value.questionDrafts = editableDraft.value.questionDrafts.filter((q) => {
    if (!removedKeys.has(q.knowledgePointTempKey)) return true
    if (firstValid) {
      q.knowledgePointTempKey = firstValid
      return true
    }
    return false
  })
}

function removeQuestionDraft(index: number) {
  editableDraft.value?.questionDrafts.splice(index, 1)
}

async function submitCommit() {
  if (committing.value || !selectedJob.value || !editableDraft.value) return
  const draft = editableDraft.value
  if (!draft.courseDraft.courseTitle.trim()) {
    error.value = '请填写有效的课程名称后再提交入库。'
    return
  }
  if (!draft.chapters.length || totalKnowledgePointsCount.value === 0) {
    error.value = '课程草案至少需保留 1 个章节与 1 个知识点。'
    return
  }

  const invalidTriple = draft.triples.find(
    t => t.selected && (!t.subject.trim() || !t.predicate.trim() || !t.object.trim()),
  )
  if (invalidTriple) {
    error.value = '已勾选的三元组存在空主实体、空关系或空客实体，请补全或取消勾选。'
    return
  }

  committing.value = true
  error.value = ''
  notice.value = ''
  try {
    const approvedTriples: PptExtractedTripleDraft[] = draft.triples
      .filter(t => t.selected)
      .map(t => ({
        ...t,
        subject: t.subject.trim(),
        predicate: t.predicate.trim(),
        object: t.object.trim(),
      }))

    const cleanQuestions = draft.questionDrafts
      .filter(q => q.included !== false && q.stem.trim())
      .map(({ included: _ignored, ...rest }) => rest)

    const outcome: PptPipelineCommitOutcome = await learningApi.commitPptPipelineJob(
      selectedJob.value.jobId,
      {
        courseDraft: {
          ...draft.courseDraft,
          targetSpaceId: 3,
          courseTitle: draft.courseDraft.courseTitle.trim(),
          courseCode: draft.courseDraft.courseCode.trim(),
          term: draft.courseDraft.term.trim(),
          description: draft.courseDraft.description.trim(),
          versionName: draft.courseDraft.versionName.trim(),
        },
        chapters: draft.chapters,
        questionDrafts: cleanQuestions,
        approvedTriples,
      },
    )

    const refreshed = await learningApi.getPptPipelineJob(selectedJob.value.jobId).catch(() => null)
    if (refreshed) {
      applyJobUpdate(refreshed)
    } else {
      const nextStatus = outcome.graphSyncStatus === 'DEGRADED_EXPORT_PENDING'
        ? 'DEGRADED_EXPORT_PENDING'
        : 'COMPLETED'
      applyJobUpdate({
        ...selectedJob.value,
        status: nextStatus,
        progressPercent: 100,
        currentStage: nextStatus,
        stageMessage: outcome.graphSyncMessage,
        commitOutcome: outcome,
        pendingExportTriples: outcome.pendingExportTriples ?? [],
      })
    }
    notice.value = outcome.graphSyncStatus === 'DEGRADED_EXPORT_PENDING'
      ? '课程结构已创建成功，图谱暂不可用，已为您保留待补录三元组导出包。'
      : `建课成功：已写入课程「${outcome.courseTitle}」与 Space 3 知识图谱。`
  } catch (cause) {
    error.value = apiError(cause, '建课入库提交未完成，已保留当前审校草案，请检查后重试。')
  } finally {
    committing.value = false
  }
}

async function cancelSelectedJob() {
  if (cancelling.value || !selectedJob.value) return
  const ok = await requestConfirm({
    title: '取消该建课任务？',
    message: `确定取消任务「${selectedJob.value.sourceFilename}」吗？未提交的审校草案将无法再入库。`,
    confirmLabel: '确认取消',
    cancelLabel: '保留任务',
    tone: 'danger',
  })
  if (!ok) return

  cancelling.value = true
  error.value = ''
  try {
    await learningApi.cancelPptPipelineJob(selectedJob.value.jobId)
    stopWatching()
    const fresh = await learningApi.getPptPipelineJob(selectedJob.value.jobId)
    applyJobUpdate(fresh)
    notice.value = '已取消该 PPT 建课任务。'
  } catch (cause) {
    error.value = apiError(cause, '取消建课任务失败。')
  } finally {
    cancelling.value = false
  }
}

async function exportPending(format: 'json' | 'csv') {
  if (exportingFormat.value || !selectedJob.value) return
  exportingFormat.value = format
  error.value = ''
  try {
    const blob = await learningApi.exportPptPipelinePendingTriples(selectedJob.value.jobId, format)
    const filename = `pending-triples-${selectedJob.value.jobId}.${format}`
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = filename
    document.body.appendChild(anchor)
    anchor.click()
    document.body.removeChild(anchor)
    URL.revokeObjectURL(url)
    notice.value = `已导出待补录三元组文件 ${filename}。`
  } catch (cause) {
    error.value = apiError(cause, '导出待补录三元组失败。')
  } finally {
    exportingFormat.value = ''
  }
}

function goToContentTab(tab: 'course' | 'question-bank') {
  const courseId = selectedJob.value?.commitOutcome?.courseId
  void router.push({
    path: '/admin/content',
    query: courseId ? { tab, courseId: String(courseId) } : { tab },
  })
}

function handleSessionChanged() {
  stopWatching()
  jobs.value = []
  selectedJob.value = null
  syncEditableDraft(null)
}

watch(() => selectedJob.value?.jobId, () => {
  error.value = ''
})

onMounted(() => {
  if (typeof window !== 'undefined') {
    window.addEventListener('session:changed', handleSessionChanged)
  }
  void loadInitialData()
})

onBeforeUnmount(() => {
  stopWatching()
  if (typeof window !== 'undefined') {
    window.removeEventListener('session:changed', handleSessionChanged)
  }
})
</script>

<template>
  <div class="page-stack ppt-pipeline-page" data-testid="ppt-pipeline-page">
    <SectionHeading
      :embedded="embedded"
      title="PPT 智能建课流水线"
      description="解析 .pptx 抽取三元组与题库，审校后受控写入 Space 3"
    >
      <div class="ppt-actions">
        <span class="ppt-space-pill" data-testid="ppt-target-space-badge">
          <GitBranch :size="14" aria-hidden="true" />
          <span>受控写入目标：Space 3（多学科图谱）</span>
        </span>
        <button
          type="button"
          class="button button-outline button-small"
          data-testid="ppt-refresh-btn"
          :disabled="loadingJobs"
          @click="refreshCurrent"
        >
          <RefreshCw :size="14" aria-hidden="true" />
          <span>刷新</span>
        </button>
      </div>
    </SectionHeading>

    <div v-if="error" class="inline-notice error-notice" role="alert" data-testid="ppt-error-notice">
      <AlertTriangle :size="15" aria-hidden="true" />
      <span>{{ error }}</span>
    </div>
    <div v-if="notice" class="inline-notice success" role="status" data-testid="ppt-success-notice">
      <CheckCircle2 :size="15" aria-hidden="true" />
      <span>{{ notice }}</span>
    </div>

    <div class="ppt-top-grid">
      <!-- 1. 上传与配置卡片 -->
      <section class="content-section ppt-upload-card" aria-label="上传 PPTX 课件启动建课">
        <div class="ppt-card-head">
          <div>
            <h2>1. 上传课件并启动抽取编排</h2>
            <p class="ppt-subtext">支持标准 .pptx（单文件不超过 15 MB），初始客观题强制落为 DRAFT 草稿态。</p>
          </div>
          <span class="ppt-badge is-info">人工审校闸门</span>
        </div>

        <input
          ref="fileInputRef"
          type="file"
          accept=".pptx"
          class="ppt-file-input-hidden"
          data-testid="ppt-file-input"
          @change="onFilePicked"
        >

        <div
          class="ppt-dropzone"
          :class="{ 'is-dragover': dragActive, 'has-file': Boolean(selectedFile) }"
          data-testid="ppt-dropzone"
          @dragover.prevent="dragActive = true"
          @dragleave.prevent="dragActive = false"
          @drop.prevent="onDropFile"
        >
          <UploadCloud :size="24" class="ppt-drop-icon" aria-hidden="true" />
          <div class="ppt-drop-copy">
            <strong v-if="selectedFile" data-testid="ppt-selected-filename">
              {{ selectedFile.name }}（{{ formatBytes(selectedFile.size) }}）
            </strong>
            <strong v-else>将 .pptx 课件拖放到此处，或点击选择文件</strong>
            <span>单份上限 15 MB · 后端校验魔数与页数预算，绝不直写未审三元组</span>
          </div>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="ppt-pick-file-btn"
            @click="triggerFilePick"
          >
            <span>选择 .pptx 文件</span>
          </button>
        </div>

        <div class="ppt-form-grid">
          <label class="ppt-field">
            <span>入库模式</span>
            <select v-model="uploadMode" class="ppt-input" data-testid="ppt-mode-select">
              <option value="CREATE_NEW">新建 Space 3 课程</option>
              <option value="ATTACH_EXISTING">追加章节到已有 Space 3 课程</option>
            </select>
          </label>

          <label v-if="uploadMode === 'ATTACH_EXISTING'" class="ppt-field">
            <span>目标 Space 3 课程</span>
            <select v-model.number="existingCourseId" class="ppt-input" data-testid="ppt-existing-course-select">
              <option v-if="!space3Courses.length" :value="undefined">暂无绑定 Space 3 的已有课程</option>
              <option v-for="c in space3Courses" :key="c.id" :value="c.id">
                {{ c.name }}（{{ c.code }}）
              </option>
            </select>
          </label>

          <label class="ppt-field">
            <span>学科领域提示（可选）</span>
            <input
              v-model="subjectName"
              type="text"
              class="ppt-input"
              placeholder="如：软件工程 / 数据结构"
              maxlength="80"
              data-testid="ppt-subject-input"
            >
          </label>

          <label class="ppt-field">
            <span>课程名称（可选，默认由大模型规划）</span>
            <input
              v-model="courseTitle"
              type="text"
              class="ppt-input"
              placeholder="如：软件体系结构与设计模式"
              maxlength="120"
              data-testid="ppt-title-input"
            >
          </label>

          <label class="ppt-field">
            <span>课程代码（可选）</span>
            <input
              v-model="courseCode"
              type="text"
              class="ppt-input"
              placeholder="留空自动生成唯一代码"
              maxlength="40"
              data-testid="ppt-code-input"
            >
          </label>

          <label class="ppt-field">
            <span>开课学期</span>
            <input
              v-model="term"
              type="text"
              class="ppt-input"
              placeholder="2026 秋季"
              maxlength="40"
              data-testid="ppt-term-input"
            >
          </label>
        </div>

        <div class="ppt-actions">
          <button
            type="button"
            class="button button-dark"
            data-testid="ppt-upload-submit"
            :disabled="uploading || !selectedFile"
            @click="startPipelineUpload"
          >
            <UploadCloud :size="15" aria-hidden="true" />
            <span>{{ uploading ? '正在上传并入队…' : '上传并启动建课流水线' }}</span>
          </button>
        </div>
      </section>

      <!-- 2. 流水线实时进度与历史队列 -->
      <section class="content-section ppt-queue-card" aria-label="建课任务进度与队列">
        <div class="ppt-card-head">
          <div>
            <h2>2. 流水线进度与历史任务</h2>
            <p class="ppt-subtext">通过 SSE 实时推送提取进度，进入待审校态后可人工校对全部草案。</p>
          </div>
          <span v-if="selectedJob" class="ppt-badge" :class="statusToneClass(selectedJob.status)" data-testid="ppt-job-status-badge">
            {{ statusLabel(selectedJob.status) }}
          </span>
        </div>

        <FeedbackState
          v-if="loadingJobs && !jobs.length"
          loading
          :delay-ms="150"
          skeleton="list"
          :skeleton-rows="3"
          min-height="160px"
          loading-title="正在读取建课任务"
        />

        <FeedbackState
          v-else-if="!jobs.length && !selectedJob"
          empty
          empty-title="暂无 PPT 建课任务"
          empty-text="上传左侧 .pptx 课件后，系统将自动解析页内文字并调度 iter2 三元组抽取与课程编排。"
        />

        <template v-else>
          <ContentSwapStage
            v-show="Boolean(selectedJob)"
            :swap-key="selectedJob?.jobId ?? ''"
            variant="rise"
          >
            <div v-if="selectedJob" class="ppt-active-progress" data-testid="ppt-active-progress">
              <div class="ppt-progress-meta">
                <strong data-testid="ppt-active-filename">{{ selectedJob.sourceFilename }}</strong>
                <span v-if="selectedJob.traceId" class="ppt-mono">traceId: {{ selectedJob.traceId }}</span>
              </div>

              <RealProgressBar
                :visible="true"
                mode="determinate"
                :status="progressBarStatus"
                :value="selectedJob.progressPercent"
                :label="statusLabel(selectedJob.status)"
                :detail="selectedJob.stageMessage"
              />

              <RealProgressBar
                :visible="true"
                mode="stepped"
                :milestones="stageMilestones"
                size="compact"
              />

              <div class="ppt-actions">
                <button
                  v-if="selectedJob.status !== 'COMPLETED' && selectedJob.status !== 'DEGRADED_EXPORT_PENDING' && selectedJob.status !== 'CANCELLED'"
                  type="button"
                  class="button button-outline button-small"
                  data-testid="ppt-cancel-btn"
                  :disabled="cancelling"
                  @click="cancelSelectedJob"
                >
                  <Trash2 :size="14" aria-hidden="true" />
                  <span>{{ cancelling ? '取消中…' : '取消任务' }}</span>
                </button>
              </div>
            </div>
          </ContentSwapStage>

          <div v-if="jobs.length" class="ppt-job-list" aria-label="近期建课任务">
            <button
              v-for="item in jobs"
              :key="item.jobId"
              type="button"
              class="ppt-job-row"
              :class="{ active: selectedJob?.jobId === item.jobId }"
              :data-testid="`ppt-job-item-${item.jobId}`"
              @click="selectJob(item.jobId)"
            >
              <span class="ppt-job-name">{{ item.sourceFilename }}</span>
              <span class="ppt-badge" :class="statusToneClass(item.status)">{{ statusLabel(item.status) }}</span>
            </button>
          </div>
        </template>
      </section>
    </div>

    <ContentSwapStage
      v-show="hasJobResultOrReview"
      :swap-key="selectedJob?.jobId ?? ''"
      variant="rise"
    >
      <!-- 3. 提交结果与诚实降级导出卡片 -->
      <section
        v-if="selectedJob && (selectedJob.status === 'COMPLETED' || selectedJob.status === 'DEGRADED_EXPORT_PENDING') && selectedJob.commitOutcome"
        class="content-section ppt-outcome-card"
        data-testid="ppt-outcome-card"
      >
      <div class="ppt-card-head">
        <div>
          <h2>{{ selectedJob.status === 'DEGRADED_EXPORT_PENDING' ? '课程已入库（图谱写入已降级待补录）' : '受控建课与图谱写入完成' }}</h2>
          <p class="ppt-subtext">{{ selectedJob.commitOutcome.graphSyncMessage }}</p>
        </div>
        <span class="ppt-badge" :class="selectedJob.status === 'DEGRADED_EXPORT_PENDING' ? 'is-warn' : 'is-ok'">
          {{ selectedJob.commitOutcome.graphSyncStatus }}
        </span>
      </div>

      <div class="ppt-stats-grid">
        <div class="ppt-stat-cell">
          <span>新建/关联课程</span>
          <strong>#{{ selectedJob.commitOutcome.courseId }} {{ selectedJob.commitOutcome.courseTitle }}</strong>
        </div>
        <div class="ppt-stat-cell">
          <span>章节 / 知识点 / 精读节</span>
          <strong>{{ selectedJob.commitOutcome.chaptersCreated }} / {{ selectedJob.commitOutcome.knowledgePointsCreated }} / {{ selectedJob.commitOutcome.sectionsCreated }}</strong>
        </div>
        <div class="ppt-stat-cell">
          <span>题库草案（{{ selectedJob.commitOutcome.questionVersionStatus }}）</span>
          <strong>{{ selectedJob.commitOutcome.questionsCreated }} 题</strong>
        </div>
        <div class="ppt-stat-cell">
          <span>Space 3 图谱（顶点 / 边 / 跳过）</span>
          <strong>{{ selectedJob.commitOutcome.insertedVertices }} / {{ selectedJob.commitOutcome.insertedEdges }} / {{ selectedJob.commitOutcome.skippedDuplicates }}</strong>
        </div>
      </div>

      <div class="ppt-actions">
        <button
          type="button"
          class="button button-outline"
          data-testid="ppt-goto-course-btn"
          @click="goToContentTab('course')"
        >
          <span>前往课程维护</span>
        </button>
        <button
          type="button"
          class="button button-outline"
          data-testid="ppt-goto-qbank-btn"
          @click="goToContentTab('question-bank')"
        >
          <span>前往题库版本审核</span>
        </button>
        <template v-if="selectedJob.status === 'DEGRADED_EXPORT_PENDING' || exportablePendingTriples.length">
          <button
            type="button"
            class="button button-dark"
            data-testid="ppt-export-json"
            :disabled="exportingFormat !== ''"
            @click="exportPending('json')"
          >
            <Download :size="14" aria-hidden="true" />
            <span>{{ exportingFormat === 'json' ? '导出中…' : '导出待补录 JSON' }}</span>
          </button>
          <button
            type="button"
            class="button button-outline"
            data-testid="ppt-export-csv"
            :disabled="exportingFormat !== ''"
            @click="exportPending('csv')"
          >
            <FileSpreadsheet :size="14" aria-hidden="true" />
            <span>{{ exportingFormat === 'csv' ? '导出中…' : '导出待补录 CSV' }}</span>
          </button>
        </template>
      </div>
    </section>

    <!-- 4. HITL 可视化审校工作台（PENDING_REVIEW） -->
    <section
      v-if="selectedJob?.status === 'PENDING_REVIEW' && editableDraft"
      class="content-section ppt-review-workbench"
      aria-label="HITL 可视化审校台"
      data-testid="ppt-review-workbench"
    >
      <div class="ppt-card-head">
        <div>
          <h2>3. 管理员 HITL 可视化审校确认</h2>
          <p class="ppt-subtext">
            所有实体、关系与题目均停留在待审核隔离态；确认点击入库前，不会修改 MySQL 业务库或 Space 3 图空间。
          </p>
        </div>
        <span v-if="isReviewDirty" class="ppt-badge is-warn" data-testid="ppt-dirty-indicator">有未提交修改</span>
      </div>

      <div v-if="editableDraft.stats" class="ppt-stats-grid">
        <div class="ppt-stat-cell">
          <span>课件页数 / 分片</span>
          <strong>{{ editableDraft.stats.parsedSlides }} / {{ editableDraft.stats.totalSlides }} 页（{{ editableDraft.stats.chunkCount }} 片）</strong>
        </div>
        <div class="ppt-stat-cell">
          <span>BEKO 溯源 / rules_only / 回收</span>
          <strong>
            原句 {{ editableDraft.stats.verbatimMatchedCount ?? 0 }} · 告警 {{ editableDraft.stats.guardFlaggedCount ?? 0 }} · 回收 {{ editableDraft.stats.recoveryCandidateCount ?? 0 }}
          </strong>
        </div>
        <div class="ppt-stat-cell">
          <span>待写入三元组（已勾选）</span>
          <strong data-testid="ppt-triple-selected-count">{{ selectedTriplesCount }} / {{ totalTriplesCount }} 条</strong>
        </div>
        <div class="ppt-stat-cell">
          <span>章节 / 知识点 / 草案题</span>
          <strong>{{ editableDraft.chapters.length }} / {{ totalKnowledgePointsCount }} / {{ includedQuestionsCount }}</strong>
        </div>
      </div>

      <!-- ① 课程与章节/知识点大纲编辑器 -->
      <div class="ppt-review-block" data-testid="ppt-course-draft-editor">
        <div class="ppt-block-head">
          <h3><Layers :size="16" aria-hidden="true" /> <span>① 课程元信息与章节/知识点大纲</span></h3>
        </div>
        <div class="ppt-form-grid">
          <label class="ppt-field">
            <span>课程名称</span>
            <input v-model="editableDraft.courseDraft.courseTitle" type="text" class="ppt-input" data-testid="ppt-draft-course-title">
          </label>
          <label class="ppt-field">
            <span>课程代码</span>
            <input v-model="editableDraft.courseDraft.courseCode" type="text" class="ppt-input">
          </label>
          <label class="ppt-field">
            <span>开课学期</span>
            <input v-model="editableDraft.courseDraft.term" type="text" class="ppt-input">
          </label>
          <label class="ppt-field">
            <span>题库草案版本名</span>
            <input v-model="editableDraft.courseDraft.versionName" type="text" class="ppt-input">
          </label>
        </div>
        <label class="ppt-field">
          <span>课程简介</span>
          <textarea v-model="editableDraft.courseDraft.description" class="ppt-input ppt-textarea" rows="2" />
        </label>

        <div class="ppt-chapters-list">
          <div v-for="(ch, chIdx) in editableDraft.chapters" :key="chIdx" class="ppt-chapter-box">
            <div class="ppt-chapter-head">
              <input v-model="ch.chapterTitle" type="text" class="ppt-input" aria-label="章节名称">
              <button
                type="button"
                class="button button-outline button-small"
                :disabled="editableDraft.chapters.length <= 1"
                @click="removeChapter(chIdx)"
              >
                <span>移除章节</span>
              </button>
            </div>
            <div class="ppt-kp-list">
              <div v-for="(kp, kpIdx) in ch.knowledgePoints" :key="kp.tempKey" class="ppt-kp-row">
                <div class="ppt-kp-fields">
                  <input v-model="kp.title" type="text" class="ppt-input" placeholder="知识点标题">
                  <input v-model="kp.graphEntity" type="text" class="ppt-input" placeholder="Space 3 映射实体">
                </div>
                <button
                  type="button"
                  class="button button-outline button-small"
                  :disabled="ch.knowledgePoints.length <= 1 || totalKnowledgePointsCount <= 1"
                  @click="removeKnowledgePoint(chIdx, kpIdx)"
                >
                  <Trash2 :size="13" aria-hidden="true" />
                  <span>移除</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- ② iter2 三元组审校表 -->
      <div class="ppt-review-block" data-testid="ppt-triples-editor">
        <div class="ppt-block-head">
          <h3><GitBranch :size="16" aria-hidden="true" /> <span>② iter2 抽取三元组审校（Space 3 对齐）</span></h3>
          <div class="ppt-actions">
            <button type="button" class="button button-outline button-small" @click="toggleSelectAllTriples('new')">
              <span>仅选新增</span>
            </button>
            <button type="button" class="button button-outline button-small" @click="toggleSelectAllTriples('all')">
              <span>全选</span>
            </button>
            <button type="button" class="button button-outline button-small" @click="toggleSelectAllTriples('none')">
              <span>全不选</span>
            </button>
            <button type="button" class="button button-outline button-small" data-testid="ppt-add-triple-btn" @click="addManualTripleRow">
              <Plus :size="13" aria-hidden="true" />
              <span>新增一行</span>
            </button>
          </div>
        </div>

        <div class="ppt-table-wrap">
          <table class="ppt-table" data-testid="ppt-triples-table">
            <thead>
              <tr>
                <th>纳入</th>
                <th>Head 实体</th>
                <th>关系谓词</th>
                <th>Tail 实体</th>
                <th>依据页码 / 置信度</th>
                <th>图谱状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(triple, tIdx) in editableDraft.triples" :key="triple.id || tIdx">
                <td>
                  <input
                    v-model="triple.selected"
                    type="checkbox"
                    :aria-label="`勾选三元组 ${triple.subject} ${triple.predicate} ${triple.object}`"
                    :data-testid="`ppt-triple-check-${tIdx}`"
                  >
                </td>
                <td>
                  <input
                    v-model="triple.subject"
                    type="text"
                    class="ppt-input"
                    :data-testid="`ppt-triple-subject-${tIdx}`"
                  >
                </td>
                <td>
                  <input v-model="triple.predicate" type="text" class="ppt-input">
                </td>
                <td>
                  <input v-model="triple.object" type="text" class="ppt-input">
                </td>
                <td>
                  <div class="ppt-badge-stack">
                    <span class="ppt-mono">
                      {{ triple.slideNumbers?.length ? `P.${triple.slideNumbers.join(',')}` : '未标页' }} · {{ Math.round((triple.confidence || 0.85) * 100) }}%
                    </span>
                    <span
                      v-if="triple.evidenceStatus === 'VERBATIM_MATCHED'"
                      class="ppt-badge is-ok"
                      data-testid="ppt-triple-verbatim-badge"
                    >
                      原句核实
                    </span>
                    <p v-if="triple.evidenceQuote" class="ppt-quote-hint" :title="triple.evidenceQuote">
                      {{ triple.evidenceQuote }}
                    </p>
                  </div>
                </td>
                <td>
                  <div class="ppt-badge-stack">
                    <span class="ppt-badge" :class="triple.graphStatus === 'EXISTS_IN_GRAPH' ? 'is-muted' : 'is-ok'">
                      {{ triple.graphStatus === 'EXISTS_IN_GRAPH' ? '图谱已存在' : '新增待写入' }}
                    </span>
                    <span
                      v-if="triple.candidateStage === 'PASS1_RECOVERY'"
                      class="ppt-badge is-info"
                      data-testid="ppt-triple-recovery-badge"
                    >
                      Pass 1 回收
                    </span>
                    <span
                      v-for="flag in (triple.guardFlags ?? [])"
                      :key="flag"
                      class="ppt-badge"
                      :class="flag === 'ENTITY_CANONICAL_SUGGESTION' ? 'is-info' : 'is-warn'"
                      data-testid="ppt-triple-guard-badge"
                    >
                      {{ ruleFlagLabel(flag) }}
                    </span>
                    <p
                      v-if="triple.conflictDetail"
                      class="ppt-conflict-detail"
                      data-testid="ppt-triple-conflict-detail"
                    >
                      {{ triple.conflictDetail }}
                    </p>
                    <button
                      v-if="triple.canonicalSubjectSuggestion"
                      type="button"
                      class="ppt-canonical-chip"
                      data-testid="ppt-canonical-apply-btn"
                      @click="applyCanonicalEntitySuggestion(triple, 'subject')"
                    >
                      归并主语 → {{ triple.canonicalSubjectSuggestion }}
                    </button>
                    <button
                      v-if="triple.canonicalObjectSuggestion"
                      type="button"
                      class="ppt-canonical-chip"
                      data-testid="ppt-canonical-apply-btn"
                      @click="applyCanonicalEntitySuggestion(triple, 'object')"
                    >
                      归并宾语 → {{ triple.canonicalObjectSuggestion }}
                    </button>
                  </div>
                </td>
                <td>
                  <button
                    type="button"
                    class="button button-outline button-small"
                    :data-testid="`ppt-triple-remove-${tIdx}`"
                    @click="removeTripleRow(tIdx)"
                  >
                    <Trash2 :size="13" aria-hidden="true" />
                    <span>删除</span>
                  </button>
                </td>
              </tr>
              <tr v-if="!editableDraft.triples.length">
                <td colspan="7" class="ppt-empty-cell">当前暂无待写入三元组（仅创建课程与题库结构，或点击“新增一行”补充）。</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <!-- ③ 题库草案审校区（强制 DRAFT 未发布） -->
      <div class="ppt-review-block" data-testid="ppt-questions-editor">
        <div class="ppt-block-head">
          <h3><FileText :size="16" aria-hidden="true" /> <span>③ 初始自测题库草案（强制落为 DRAFT 未发布态）</span></h3>
          <span class="ppt-badge is-warn">enabled = false · 审核发布后对学生可见</span>
        </div>

        <div v-if="!editableDraft.questionDrafts.length" class="ppt-empty-cell">
          本批课件未生成客观题草案，可在建课后前往“题库与版本”导入或手动出题。
        </div>

        <div v-else class="ppt-question-list">
          <article v-for="(q, qIdx) in editableDraft.questionDrafts" :key="qIdx" class="ppt-question-item">
            <div class="ppt-question-head">
              <label class="ppt-check-inline">
                <input v-model="q.included" type="checkbox">
                <span>纳入本次 DRAFT 题库</span>
              </label>
              <span class="ppt-badge is-info">{{ q.questionType }}</span>
              <span class="ppt-badge is-muted">答案：{{ (q.answer || []).join(', ') }}</span>
              <button
                type="button"
                class="button button-outline button-small"
                @click="removeQuestionDraft(qIdx)"
              >
                <Trash2 :size="13" aria-hidden="true" />
                <span>剔除</span>
              </button>
            </div>
            <input v-model="q.stem" type="text" class="ppt-input" aria-label="题干内容">
            <p class="ppt-question-options">
              <span v-for="opt in q.options" :key="opt.key">{{ opt.key }}. {{ opt.text }}</span>
            </p>
            <input v-model="q.explanation" type="text" class="ppt-input" aria-label="题目解析">
          </article>
        </div>
      </div>

      <footer class="ppt-commit-bar">
        <p class="ppt-subtext">
          确认入库将原子落库课程、章节、精读小节与 DRAFT 题库，并写入已勾选的 {{ selectedTriplesCount }} 条三元组至 Space 3。
        </p>
        <button
          type="button"
          class="button button-dark"
          data-testid="ppt-commit-submit"
          :disabled="committing"
          @click="submitCommit"
        >
          <CheckCircle2 :size="15" aria-hidden="true" />
          <span>{{ committing ? '正在写入课程与 Space 3…' : '确认入库并创建课程' }}</span>
        </button>
      </footer>
    </section>
    </ContentSwapStage>

    <ConfirmDialog
      :open="Boolean(confirmState)"
      :title="confirmState?.title || ''"
      :message="confirmState?.message || ''"
      :confirm-label="confirmState?.confirmLabel"
      :cancel-label="confirmState?.cancelLabel"
      :tone="confirmState?.tone || 'warning'"
      @confirm="resolveConfirm(true)"
      @cancel="resolveConfirm(false)"
    />
  </div>
</template>

<style scoped>
.ppt-pipeline-page {
  min-width: 0;
}

.ppt-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.ppt-space-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.ppt-top-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 0.85fr);
  gap: 16px;
  align-items: start;
}

.ppt-upload-card,
.ppt-queue-card,
.ppt-outcome-card,
.ppt-review-workbench {
  display: grid;
  gap: 14px;
}

.ppt-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}

.ppt-card-head h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 650;
}

.ppt-subtext {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.55;
}

.ppt-file-input-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  opacity: 0;
  pointer-events: none;
}

.ppt-dropzone {
  display: grid;
  justify-items: center;
  gap: 8px;
  padding: 18px 16px;
  text-align: center;
  background: var(--surface-soft);
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-sm);
  transition: border-color var(--motion), background-color var(--motion);
}

.ppt-dropzone.is-dragover,
.ppt-dropzone.has-file {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.ppt-drop-icon {
  color: var(--accent-strong);
}

.ppt-drop-copy {
  display: grid;
  gap: 4px;
}

.ppt-drop-copy strong {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  overflow-wrap: anywhere;
}

.ppt-drop-copy span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.ppt-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 12px;
}

.ppt-field {
  display: grid;
  gap: 5px;
  min-width: 0;
}

.ppt-field > span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.ppt-input {
  width: 100%;
  min-width: 0;
  min-height: 36px;
  padding: 6px 10px;
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
}

.ppt-input:focus {
  outline: none;
  border-color: var(--border-focus);
}

.ppt-textarea {
  min-height: 60px;
  resize: vertical;
}

.ppt-active-progress {
  display: grid;
  gap: 12px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.ppt-progress-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.ppt-progress-meta strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.ppt-mono {
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}

.ppt-job-list {
  display: grid;
  gap: 6px;
  max-height: 220px;
  overflow-y: auto;
}

.ppt-job-row {
  width: 100%;
  min-height: 38px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 10px;
  text-align: left;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  cursor: pointer;
}

.ppt-job-row:hover,
.ppt-job-row.active {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.ppt-job-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.ppt-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.ppt-badge.is-ok {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.ppt-badge.is-info {
  color: var(--info-strong);
  background: var(--info-soft);
}

.ppt-badge.is-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.ppt-badge.is-err {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.ppt-badge.is-muted {
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.ppt-stats-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.ppt-stat-cell {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.ppt-stat-cell span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.ppt-stat-cell strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}

.ppt-review-block {
  display: grid;
  gap: 12px;
  padding: 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.ppt-block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.ppt-block-head h3 {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
}

.ppt-chapters-list,
.ppt-kp-list,
.ppt-question-list {
  display: grid;
  gap: 10px;
}

.ppt-chapter-box,
.ppt-question-item {
  display: grid;
  gap: 8px;
  padding: 12px;
  background: var(--surface-tint);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
}

.ppt-chapter-head,
.ppt-kp-row,
.ppt-question-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.ppt-chapter-head .ppt-input {
  flex: 1 1 260px;
}

.ppt-kp-fields {
  flex: 1 1 320px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.ppt-table-wrap {
  width: 100%;
  overflow-x: auto;
}

.ppt-badge-stack {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
}

.ppt-quote-hint {
  margin: 0;
  max-width: 240px;
  font-size: var(--fs-caption);
  line-height: 1.4;
  color: var(--text-muted);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.ppt-conflict-detail {
  margin: 0;
  max-width: 260px;
  padding: 4px 8px;
  color: var(--warning);
  background: color-mix(in srgb, var(--warning) 12%, var(--surface));
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  line-height: 1.4;
}

.ppt-canonical-chip {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 2px 8px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 28%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
}

.ppt-canonical-chip:hover {
  border-color: var(--accent);
}

.ppt-table {
  width: 100%;
  border-collapse: collapse;
  border-top: 1px solid var(--border-default);
  border-bottom: 1px solid var(--border-default);
  font-size: var(--fs-small);
}

.ppt-table th,
.ppt-table td {
  padding: 10px 8px;
  text-align: left;
  border-bottom: 1px solid var(--border-soft);
  vertical-align: middle;
}

.ppt-table th {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.ppt-empty-cell {
  color: var(--text-muted);
  font-size: var(--fs-small);
  text-align: center;
  padding: 16px 8px;
}

.ppt-check-inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.ppt-question-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.ppt-commit-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

@media (max-width: 1180px) {
  .ppt-top-grid {
    grid-template-columns: 1fr;
  }

  .ppt-stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 620px) {
  .ppt-form-grid,
  .ppt-kp-fields,
  .ppt-stats-grid {
    grid-template-columns: 1fr;
  }
}
</style>
