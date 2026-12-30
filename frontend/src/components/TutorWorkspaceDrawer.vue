<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  ArrowLeft,
  BookmarkPlus,
  CheckCircle2,
  CircleAlert,
  Columns2,
  Download,
  FileCode2,
  FileSpreadsheet,
  FileText,
  FolderKanban,
  FolderOpen,
  GitCompareArrows,
  Paperclip,
  PanelLeftClose,
  PanelLeftOpen,
  RefreshCw,
  Rows2,
  Trash2,
  X,
} from '@lucide/vue'
import MarkdownContent from './MarkdownContent.vue'
import MermaidDiagram from './MermaidDiagram.vue'
import MermaidModelingDiagnosticPanel from './MermaidModelingDiagnosticPanel.vue'
import { apiError, learningApi } from '../api/client'
import type { MmdDiagnoseResponse } from '../api/types'
import type {
  LocalDirectoryFileEntry,
  PendingLocalWritePreview,
  WorkspaceLocalSyncStatus,
} from '../composables/useLocalDirectoryWorkspace'
import type {
  Course,
  KnowledgePoint,
  SaveWorkspaceNotePayload,
  SaveWorkspaceNoteResponse,
  WorkspaceFileItem,
  WorkspaceFileListResponse,
} from '../api/types'

const DEFAULT_DRAWER_WIDTH = 740
const MIN_DRAWER_WIDTH = 360
const DRAWER_CLOSE_THRESHOLD = 260
const DEFAULT_LIST_WIDTH = 228
const MIN_LIST_WIDTH = 160
const MAX_LIST_WIDTH = 360
const LIST_COLLAPSE_THRESHOLD = 96
const MIN_CONTENT_WIDTH = 260

const props = withDefaults(defineProps<{
  open: boolean
  workspace: WorkspaceFileListResponse | null
  loading?: boolean
  error?: string
  highlightFilename?: string
  courses?: Course[]
  knowledgePoints?: KnowledgePoint[]
  defaultCourseId?: number
  defaultKnowledgePointId?: number
  downloading?: boolean
  deletingFilename?: string
  savingNote?: boolean
  saveNoteResult?: SaveWorkspaceNoteResponse | null
  saveNoteError?: string
  localSupported?: boolean
  localMounted?: boolean
  localNeedsPermissionRestore?: boolean
  localDirectoryName?: string
  localWritable?: boolean
  localScanning?: boolean
  localFiles?: LocalDirectoryFileEntry[]
  attachedLocalFilenames?: string[]
  pendingLocalWrite?: PendingLocalWritePreview | null
  workspaceSyncStatuses?: Record<string, WorkspaceLocalSyncStatus>
  localError?: string
  localSuccessMessage?: string
}>(), {
  loading: false,
  error: '',
  highlightFilename: '',
  courses: () => [],
  knowledgePoints: () => [],
  defaultCourseId: undefined,
  defaultKnowledgePointId: undefined,
  downloading: false,
  deletingFilename: '',
  savingNote: false,
  saveNoteResult: null,
  saveNoteError: '',
  localSupported: false,
  localMounted: false,
  localNeedsPermissionRestore: false,
  localDirectoryName: '',
  localWritable: true,
  localScanning: false,
  localFiles: () => [],
  attachedLocalFilenames: () => [],
  pendingLocalWrite: null,
  workspaceSyncStatuses: () => ({}),
  localError: '',
  localSuccessMessage: '',
})

const emit = defineEmits<{
  close: []
  refresh: []
  download: [filename: string]
  'delete-file': [filename: string]
  'save-note': [payload: { filename: string; request: SaveWorkspaceNotePayload }]
  'clear-save-note-status': []
  'open-note-target': [targetPath: string]
  'width-change': [widthPx: number]
  'mount-local-dir': []
  'restore-local-dir-permission': []
  'refresh-local-dir': []
  'unmount-local-dir': []
  'attach-local-file': [filename: string]
  'detach-local-file': [filename: string]
  'preview-local-write': [payload: { filename: string; content: string }]
  'change-local-write-target': [targetFilename: string]
  'confirm-local-write': []
  'cancel-local-write': []
}>()

const drawerRef = ref<HTMLElement | null>(null)
const selectedFilename = ref('')
const viewTab = ref<'preview' | 'diff'>('preview')
const localDiffLayout = ref<'unified' | 'split'>('unified')
const selectedRevisionNum = ref<number | null>(null)
const confirmDeleteFilename = ref('')

const saveFormOpen = ref(false)
const chosenCourseId = ref<number | undefined>(props.defaultCourseId)
const chosenPointId = ref<number | undefined>(props.defaultKnowledgePointId)
const noteTitleInput = ref('')
const noteTagsInput = ref('工作区产物')

const drawerWidth = ref(DEFAULT_DRAWER_WIDTH)
const hasManualDrawerWidth = ref(false)
const listWidth = ref(DEFAULT_LIST_WIDTH)
const lastExpandedListWidth = ref(DEFAULT_LIST_WIDTH)
const listCollapsed = ref(false)
const resizingMode = ref<'none' | 'drawer' | 'split'>('none')
const pendingDrawerClose = ref(false)
const pendingListCollapse = ref(false)

let activeDragCleanup: (() => void) | null = null

const files = computed(() => props.workspace?.files || [])

const activeFile = computed<WorkspaceFileItem | null>(() => {
  if (!files.value.length) return null
  return files.value.find(f => f.filename === selectedFilename.value) || files.value[0]
})

const activeRevision = computed(() => {
  const file = activeFile.value
  if (!file || !file.revisions?.length) return null
  if (selectedRevisionNum.value != null) {
    const matched = file.revisions.find(r => r.revision === selectedRevisionNum.value)
    if (matched) return matched
  }
  return file.revisions[file.revisions.length - 1]
})

const activeDiffLines = computed(() => {
  const raw = activeRevision.value?.diffPreview || activeFile.value?.lastDiffPreview || ''
  if (!raw.trim()) return []
  return raw.split(/\r?\n/).map((line, index) => {
    let kind: 'meta' | 'hunk' | 'add' | 'del' | 'ctx' = 'ctx'
    if (line.startsWith('--- ') || line.startsWith('+++ ')) kind = 'meta'
    else if (line.startsWith('@@')) kind = 'hunk'
    else if (line.startsWith('+')) kind = 'add'
    else if (line.startsWith('-')) kind = 'del'
    return { id: index, kind, text: line }
  })
})

const csvGrid = computed(() => {
  const file = activeFile.value
  if (!file || file.extension !== '.csv') {
    return { headers: [] as string[], rows: [] as string[][], totalDataRows: 0, truncated: false }
  }
  const lines = file.content.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
  if (!lines.length) {
    return { headers: [] as string[], rows: [] as string[][], totalDataRows: 0, truncated: false }
  }
  const parseRow = (line: string) => {
    const out: string[] = []
    let cur = ''
    let inQuotes = false
    for (let i = 0; i < line.length; i++) {
      const ch = line[i]
      if (ch === '"') {
        if (inQuotes && line[i + 1] === '"') {
          cur += '"'
          i++
        } else {
          inQuotes = !inQuotes
        }
      } else if (ch === ',' && !inQuotes) {
        out.push(cur.trim())
        cur = ''
      } else {
        cur += ch
      }
    }
    out.push(cur.trim())
    return out
  }
  const parsed = lines.slice(0, 60).map(parseRow)
  const totalDataRows = Math.max(0, lines.length - 1)
  return {
    headers: parsed[0] || [],
    rows: parsed.slice(1),
    totalDataRows,
    truncated: lines.length > 60,
  }
})

const filteredPoints = computed(() => {
  if (!props.knowledgePoints?.length) return []
  if (!chosenCourseId.value) return props.knowledgePoints
  return props.knowledgePoints.filter(p => p.courseId === chosenCourseId.value)
})

const quotaSummary = computed(() => {
  if (!props.workspace) return ''
  const kb = (props.workspace.totalBytes / 1024).toFixed(1)
  return `${props.workspace.fileCount}/${props.workspace.maxFiles} 文件 · ${kb} KB`
})

const localWriteSourceFilename = computed(() => {
  if (!props.pendingLocalWrite) return ''
  return props.pendingLocalWrite.sourceFilename || props.pendingLocalWrite.filename
})

const localWriteTargetOptions = computed(() => {
  const list = (props.localFiles || []).filter(item => !item.oversized)
  const sourceName = localWriteSourceFilename.value
  const dotIdx = sourceName.lastIndexOf('.')
  const sourceExt = dotIdx >= 0 ? sourceName.slice(dotIdx).toLowerCase() : ''
  const matching = list.filter(item => item.extension.toLowerCase() === sourceExt)
  const others = list.filter(item => item.extension.toLowerCase() !== sourceExt)
  return [...matching, ...others]
})

const canCreateNewLocalTarget = computed(() => {
  const sourceName = localWriteSourceFilename.value
  if (!sourceName) return false
  return !localWriteTargetOptions.value.some(item => item.name === sourceName)
})

const activeFileSyncStatus = computed(() => {
  const file = activeFile.value
  if (!file) return null
  return props.workspaceSyncStatuses?.[file.filename] || null
})

const activeFileSyncLabel = computed(() => {
  const file = activeFile.value
  const sync = activeFileSyncStatus.value
  if (!file || !sync) return ''
  const mappedOther = Boolean(sync.localFilename && sync.localFilename !== file.filename)
  if (sync.status === 'SYNCED') {
    return mappedOther ? `内容同 ${sync.localFilename}` : '已同步本机'
  }
  if (sync.status === 'OUTDATED') {
    return mappedOther ? `待同步至 ${sync.localFilename}` : '待同步本机'
  }
  return '仅在工作区'
})

type LocalSplitDiffRow =
  | { id: string; kind: 'hunk'; text: string }
  | {
      id: string
      kind: 'pair'
      leftNo: number | null
      leftText: string
      leftKind: 'del' | 'ctx' | 'empty'
      rightNo: number | null
      rightText: string
      rightKind: 'add' | 'ctx' | 'empty'
    }

const localSplitRows = computed<LocalSplitDiffRow[]>(() => {
  const lines = props.pendingLocalWrite?.diff.lines || []
  if (!lines.length) return []
  const rows: LocalSplitDiffRow[] = []
  let oldNo = 1
  let newNo = 1
  let delBuf: string[] = []
  let addBuf: string[] = []
  let pairIdx = 0

  const flushBuffers = () => {
    const count = Math.max(delBuf.length, addBuf.length)
    for (let i = 0; i < count; i++) {
      const hasLeft = i < delBuf.length
      const hasRight = i < addBuf.length
      rows.push({
        id: `p-${pairIdx++}`,
        kind: 'pair',
        leftNo: hasLeft ? oldNo++ : null,
        leftText: hasLeft ? delBuf[i] : '',
        leftKind: hasLeft ? 'del' : 'empty',
        rightNo: hasRight ? newNo++ : null,
        rightText: hasRight ? addBuf[i] : '',
        rightKind: hasRight ? 'add' : 'empty',
      })
    }
    delBuf = []
    addBuf = []
  }

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]
    if (line.kind === 'meta') {
      continue
    }
    if (line.kind === 'hunk') {
      flushBuffers()
      const m = /@@\s*-(\d+)(?:,\d+)?\s+\+(\d+)(?:,\d+)?\s*@@/.exec(line.text)
      if (m) {
        oldNo = Math.max(1, Number(m[1]))
        newNo = Math.max(1, Number(m[2]))
      }
      rows.push({ id: `h-${i}`, kind: 'hunk', text: line.text })
    } else if (line.kind === 'del') {
      delBuf.push(line.text.startsWith('-') ? line.text.slice(1) : line.text)
    } else if (line.kind === 'add') {
      addBuf.push(line.text.startsWith('+') ? line.text.slice(1) : line.text)
    } else {
      flushBuffers()
      const text = line.text.startsWith(' ') ? line.text.slice(1) : line.text
      rows.push({
        id: `p-${pairIdx++}`,
        kind: 'pair',
        leftNo: oldNo++,
        leftText: text,
        leftKind: 'ctx',
        rightNo: newNo++,
        rightText: text,
        rightKind: 'ctx',
      })
    }
  }
  flushBuffers()
  return rows
})

const maxDrawerWidth = computed(() => {
  const hostW = resolveHostWidth()
  const reserveLeft = hostW >= 1120 ? 180 : hostW >= 980 ? 140 : 40
  return Math.max(MIN_DRAWER_WIDTH, hostW - reserveLeft)
})

const effectiveListWidth = computed(() => (listCollapsed.value ? 0 : listWidth.value))

const maxListWidth = computed(() => {
  const rawMax = drawerWidth.value - MIN_CONTENT_WIDTH
  return Math.max(MIN_LIST_WIDTH, Math.min(MAX_LIST_WIDTH, rawMax))
})

const drawerInlineStyle = computed<Record<string, string>>(() => ({
  '--ws-drawer-width': `${drawerWidth.value}px`,
  '--ws-list-width': `${effectiveListWidth.value}px`,
}))

function clampNumber(val: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, val))
}

function resolveHostWidth(): number {
  if (typeof window !== 'undefined' && window.innerWidth > 0) return window.innerWidth
  return 1280
}

function computeDefaultDrawerWidth(hostW: number): number {
  const reserveLeft = hostW >= 1120 ? 180 : hostW >= 980 ? 140 : 40
  const maxW = Math.max(MIN_DRAWER_WIDTH, hostW - reserveLeft)
  const target = Math.round(Math.min(820, Math.max(520, hostW * 0.58)))
  return clampNumber(target, MIN_DRAWER_WIDTH, maxW)
}

function syncBoundsOnResize() {
  if (!props.open) return
  const hostW = resolveHostWidth()
  const reserveLeft = hostW >= 1120 ? 180 : hostW >= 980 ? 140 : 40
  const maxW = Math.max(MIN_DRAWER_WIDTH, hostW - reserveLeft)
  if (!hasManualDrawerWidth.value) {
    drawerWidth.value = computeDefaultDrawerWidth(hostW)
  } else {
    drawerWidth.value = clampNumber(drawerWidth.value, MIN_DRAWER_WIDTH, maxW)
  }
  if (!listCollapsed.value) {
    const allowedListMax = Math.max(MIN_LIST_WIDTH, Math.min(MAX_LIST_WIDTH, drawerWidth.value - MIN_CONTENT_WIDTH))
    listWidth.value = clampNumber(listWidth.value, MIN_LIST_WIDTH, allowedListMax)
  }
  emit('width-change', drawerWidth.value)
}

function stopActiveDrag() {
  if (activeDragCleanup) {
    activeDragCleanup()
    activeDragCleanup = null
  }
  resizingMode.value = 'none'
  pendingDrawerClose.value = false
  pendingListCollapse.value = false
}

function clearNativeSelection() {
  if (typeof window !== 'undefined') {
    window.getSelection?.()?.removeAllRanges?.()
  }
}

function setExpandedListWidth(next: number) {
  listWidth.value = next
  if (next >= MIN_LIST_WIDTH) {
    lastExpandedListWidth.value = next
  }
}

function startEdgeDrag(event: PointerEvent) {
  if (event.button !== 0 && event.pointerType !== 'touch') return
  event.preventDefault()
  stopActiveDrag()

  const startX = event.clientX
  const startWidth = drawerWidth.value
  const hostW = resolveHostWidth()
  const reserveLeft = hostW >= 1120 ? 180 : hostW >= 980 ? 140 : 40
  const maxW = Math.max(MIN_DRAWER_WIDTH, hostW - reserveLeft)
  resizingMode.value = 'drawer'
  pendingDrawerClose.value = false

  const onMove = (moveEvent: PointerEvent) => {
    const deltaX = moveEvent.clientX - startX
    const rawNext = Math.round(startWidth - deltaX)
    hasManualDrawerWidth.value = true
    if (rawNext < DRAWER_CLOSE_THRESHOLD) {
      pendingDrawerClose.value = true
      drawerWidth.value = MIN_DRAWER_WIDTH
    } else {
      pendingDrawerClose.value = false
      drawerWidth.value = clampNumber(rawNext, MIN_DRAWER_WIDTH, maxW)
    }
    if (!listCollapsed.value) {
      const allowedListMax = Math.max(MIN_LIST_WIDTH, Math.min(MAX_LIST_WIDTH, drawerWidth.value - MIN_CONTENT_WIDTH))
      if (listWidth.value > allowedListMax) {
        listWidth.value = allowedListMax
      }
    }
    emit('width-change', drawerWidth.value)
  }

  const onEnd = () => {
    const shouldClose = pendingDrawerClose.value
    stopActiveDrag()
    if (shouldClose) {
      emit('close')
    }
  }

  window.addEventListener('pointermove', onMove)
  window.addEventListener('pointerup', onEnd)
  window.addEventListener('pointercancel', onEnd)
  activeDragCleanup = () => {
    window.removeEventListener('pointermove', onMove)
    window.removeEventListener('pointerup', onEnd)
    window.removeEventListener('pointercancel', onEnd)
  }
}

function startSplitDrag(event: PointerEvent) {
  if (event.button !== 0 && event.pointerType !== 'touch') return
  event.preventDefault()
  stopActiveDrag()

  const startX = event.clientX
  const startWidth = listCollapsed.value ? 0 : listWidth.value
  const currentDrawerW = drawerRef.value?.clientWidth || drawerWidth.value
  const maxAllowed = Math.max(MIN_LIST_WIDTH, Math.min(MAX_LIST_WIDTH, currentDrawerW - MIN_CONTENT_WIDTH))
  resizingMode.value = 'split'
  pendingListCollapse.value = false

  const onMove = (moveEvent: PointerEvent) => {
    const deltaX = moveEvent.clientX - startX
    const rawNext = Math.round(startWidth + deltaX)
    if (rawNext < LIST_COLLAPSE_THRESHOLD) {
      pendingListCollapse.value = true
      listCollapsed.value = false
      listWidth.value = clampNumber(rawNext, 48, maxAllowed)
    } else {
      pendingListCollapse.value = false
      listCollapsed.value = false
      setExpandedListWidth(clampNumber(rawNext, 48, maxAllowed))
    }
  }

  const onEnd = () => {
    const shouldCollapse = pendingListCollapse.value || listWidth.value < LIST_COLLAPSE_THRESHOLD
    stopActiveDrag()
    if (shouldCollapse) {
      listCollapsed.value = true
      listWidth.value = clampNumber(lastExpandedListWidth.value, MIN_LIST_WIDTH, maxListWidth.value)
    } else if (listWidth.value < MIN_LIST_WIDTH) {
      setExpandedListWidth(MIN_LIST_WIDTH)
    }
  }

  window.addEventListener('pointermove', onMove)
  window.addEventListener('pointerup', onEnd)
  window.addEventListener('pointercancel', onEnd)
  activeDragCleanup = () => {
    window.removeEventListener('pointermove', onMove)
    window.removeEventListener('pointerup', onEnd)
    window.removeEventListener('pointercancel', onEnd)
  }
}

function resetDrawerWidth() {
  clearNativeSelection()
  hasManualDrawerWidth.value = false
  drawerWidth.value = computeDefaultDrawerWidth(resolveHostWidth())
  emit('width-change', drawerWidth.value)
}

function resetListWidth() {
  clearNativeSelection()
  listCollapsed.value = false
  setExpandedListWidth(clampNumber(DEFAULT_LIST_WIDTH, MIN_LIST_WIDTH, maxListWidth.value))
}

function toggleListPane() {
  if (listCollapsed.value) {
    listCollapsed.value = false
    setExpandedListWidth(clampNumber(lastExpandedListWidth.value || DEFAULT_LIST_WIDTH, MIN_LIST_WIDTH, maxListWidth.value))
  } else {
    lastExpandedListWidth.value = clampNumber(listWidth.value || DEFAULT_LIST_WIDTH, MIN_LIST_WIDTH, maxListWidth.value)
    listCollapsed.value = true
  }
}

function handleEdgeKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowLeft') {
    event.preventDefault()
    hasManualDrawerWidth.value = true
    drawerWidth.value = clampNumber(drawerWidth.value + 24, MIN_DRAWER_WIDTH, maxDrawerWidth.value)
    emit('width-change', drawerWidth.value)
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    hasManualDrawerWidth.value = true
    drawerWidth.value = clampNumber(drawerWidth.value - 24, MIN_DRAWER_WIDTH, maxDrawerWidth.value)
    emit('width-change', drawerWidth.value)
  } else if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    resetDrawerWidth()
  }
}

function handleSplitKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowLeft') {
    event.preventDefault()
    if (listCollapsed.value) return
    const next = listWidth.value - 16
    if (next < LIST_COLLAPSE_THRESHOLD) {
      lastExpandedListWidth.value = clampNumber(listWidth.value || DEFAULT_LIST_WIDTH, MIN_LIST_WIDTH, maxListWidth.value)
      listCollapsed.value = true
    } else {
      setExpandedListWidth(clampNumber(next, MIN_LIST_WIDTH, maxListWidth.value))
    }
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    if (listCollapsed.value) {
      listCollapsed.value = false
      setExpandedListWidth(MIN_LIST_WIDTH)
    } else {
      setExpandedListWidth(clampNumber(listWidth.value + 16, MIN_LIST_WIDTH, maxListWidth.value))
    }
  } else if (event.key === 'Home') {
    event.preventDefault()
    lastExpandedListWidth.value = clampNumber(listWidth.value || DEFAULT_LIST_WIDTH, MIN_LIST_WIDTH, maxListWidth.value)
    listCollapsed.value = true
  } else if (event.key === 'End') {
    event.preventDefault()
    listCollapsed.value = false
    setExpandedListWidth(maxListWidth.value)
  } else if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    toggleListPane()
  }
}

let previousActiveElement: HTMLElement | null = null

function getDrawerFocusableElements(): HTMLElement[] {
  const root = drawerRef.value
  if (!root) return []
  const selector = [
    'button:not([disabled])',
    '[href]',
    'input:not([disabled])',
    'select:not([disabled])',
    'textarea:not([disabled])',
    '[tabindex]:not([tabindex="-1"])',
  ].join(', ')
  return Array.from(root.querySelectorAll<HTMLElement>(selector)).filter((el) => {
    if (el.getAttribute('aria-hidden') === 'true') return false
    return el.tabIndex >= 0
  })
}

watch(
  () => props.open,
  async (isOpen) => {
    if (!isOpen) {
      confirmDeleteFilename.value = ''
      stopActiveDrag()
      emit('width-change', 0)
      if (previousActiveElement && typeof previousActiveElement.focus === 'function' && previousActiveElement.isConnected) {
        previousActiveElement.focus()
      }
      previousActiveElement = null
      return
    }
    if (typeof document !== 'undefined' && document.activeElement instanceof HTMLElement) {
      previousActiveElement = document.activeElement
    }
    if (!hasManualDrawerWidth.value) {
      drawerWidth.value = computeDefaultDrawerWidth(resolveHostWidth())
    }
    await nextTick()
    if (!hasManualDrawerWidth.value) {
      drawerWidth.value = computeDefaultDrawerWidth(resolveHostWidth())
    }
    syncBoundsOnResize()
    const focusables = getDrawerFocusableElements()
    const closeBtn = drawerRef.value?.querySelector<HTMLElement>('[data-testid="tutor-workspace-close"]')
    if (closeBtn && typeof closeBtn.focus === 'function') {
      closeBtn.focus()
    } else if (focusables.length) {
      focusables[0].focus()
    } else if (drawerRef.value && typeof drawerRef.value.focus === 'function') {
      drawerRef.value.focus()
    }
  },
  { immediate: true },
)

watch(
  () => props.highlightFilename,
  (next) => {
    if (next) {
      selectedFilename.value = next
      selectedRevisionNum.value = null
      viewTab.value = 'preview'
    }
  },
)

watch(
  files,
  (list) => {
    if (!list.length) {
      selectedFilename.value = ''
      confirmDeleteFilename.value = ''
      saveFormOpen.value = false
      return
    }
    if (confirmDeleteFilename.value && !list.some(f => f.filename === confirmDeleteFilename.value)) {
      confirmDeleteFilename.value = ''
    }
    if (!list.some(f => f.filename === selectedFilename.value)) {
      selectedFilename.value = list[0].filename
      selectedRevisionNum.value = null
    }
  },
  { immediate: true },
)

watch(selectedFilename, (next, prev) => {
  if (confirmDeleteFilename.value && confirmDeleteFilename.value !== next) {
    confirmDeleteFilename.value = ''
  }
  if (prev && next !== prev) {
    emit('clear-save-note-status')
  }
})

watch(
  activeFile,
  (file) => {
    if (file) {
      selectedRevisionNum.value = null
      noteTitleInput.value = file.filename.replace(/\.(md|mmd|csv|txt)$/i, '')
    }
  },
  { immediate: true },
)

watch(
  () => [props.defaultCourseId, props.courses, props.defaultKnowledgePointId, props.knowledgePoints] as const,
  ([defCourse, courseList, defPoint, pointList]) => {
    if (!chosenCourseId.value) {
      chosenCourseId.value = defCourse || courseList?.[0]?.id
    }
    if (!chosenPointId.value) {
      const candidatePoints = chosenCourseId.value
        ? (pointList || []).filter(p => p.courseId === chosenCourseId.value)
        : (pointList || [])
      chosenPointId.value = defPoint || candidatePoints[0]?.id
    }
  },
  { immediate: true },
)

watch(chosenCourseId, (nextCourseId) => {
  if (!nextCourseId) return
  const matching = (props.knowledgePoints || []).filter(p => p.courseId === nextCourseId)
  if (!matching.some(p => p.id === chosenPointId.value)) {
    chosenPointId.value = matching[0]?.id
  }
})

const mmdDiagBusy = ref(false)
const mmdDiagError = ref('')
const mmdDiagResult = ref<MmdDiagnoseResponse | null>(null)
let mmdDiagSeq = 0

const QUICK_MMD_TEMPLATES = [
  {
    key: 'class',
    label: '试诊：订单系统类图',
    filename: 'template-order-class.mmd',
    code: 'classDiagram\n  class Order {\n    +create()\n  }\n  class Payment {\n    +pay()\n  }\n  Order --> Payment : 关联\n  OnlineOrder --|> Order : 继承',
  },
  {
    key: 'seq',
    label: '试诊：登录校验时序图',
    filename: 'template-login-seq.mmd',
    code: 'sequenceDiagram\n  actor User\n  participant Gateway\n  participant AuthService\n  User->>Gateway: 提交凭据\n  Gateway->>AuthService: 校验签名\n  AuthService-->>Gateway: 返回令牌',
  },
]

async function runMmdDiagnose(customTemplate?: { filename: string; code: string }) {
  const filename = customTemplate?.filename ?? activeFile.value?.filename ?? ''
  const mermaidCode = customTemplate?.code ?? activeFile.value?.content ?? ''
  if (!customTemplate && (!activeFile.value || activeFile.value.extension !== '.mmd')) return
  if (mmdDiagBusy.value || typeof learningApi.diagnoseWorkspaceMermaid !== 'function') return
  const seq = ++mmdDiagSeq
  const startedFilename = filename
  mmdDiagBusy.value = true
  mmdDiagError.value = ''
  try {
    const res = await learningApi.diagnoseWorkspaceMermaid({
      mermaidCode,
      filename,
    })
    if (seq !== mmdDiagSeq) return
    if (!customTemplate && activeFile.value?.filename !== startedFilename) return
    mmdDiagResult.value = res
  } catch (cause) {
    if (seq !== mmdDiagSeq) return
    mmdDiagError.value = apiError(cause, '建模语义诊断暂不可用，请稍后重试。')
  } finally {
    if (seq === mmdDiagSeq) mmdDiagBusy.value = false
  }
}

watch(activeFile, () => {
  mmdDiagSeq++
  mmdDiagBusy.value = false
  mmdDiagResult.value = null
  mmdDiagError.value = ''
})

function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 1024) return `${Math.max(0, Math.round(bytes))} B`
  return `${(bytes / 1024).toFixed(1)} KB`
}

function requestDeleteFile(filename: string) {
  if (!filename || props.deletingFilename) return
  selectedFilename.value = filename
  saveFormOpen.value = false
  confirmDeleteFilename.value = filename
}

function cancelDeleteConfirm() {
  if (props.deletingFilename) return
  confirmDeleteFilename.value = ''
}

function confirmDeleteActiveFile() {
  const target = confirmDeleteFilename.value || activeFile.value?.filename || ''
  if (!target || props.deletingFilename) return
  emit('delete-file', target)
}

function submitSaveToNote() {
  const file = activeFile.value
  if (!file || !chosenCourseId.value || !chosenPointId.value || props.savingNote) return
  const tags = noteTagsInput.value
    .split(/[,，\s]+/)
    .map(t => t.trim())
    .filter(Boolean)
    .slice(0, 6)
  emit('save-note', {
    filename: file.filename,
    request: {
      courseId: chosenCourseId.value,
      knowledgePointId: chosenPointId.value,
      title: noteTitleInput.value.trim() || file.filename.replace(/\.(md|mmd|csv|txt)$/i, ''),
      tags: tags.length ? tags : ['工作区产物'],
    },
  })
}

function handleGlobalKeydown(event: KeyboardEvent) {
  if (!props.open || event.defaultPrevented) return
  if (event.key === 'Tab') {
    const focusables = getDrawerFocusableElements()
    if (!focusables.length) {
      event.preventDefault()
      drawerRef.value?.focus()
      return
    }
    const first = focusables[0]
    const last = focusables[focusables.length - 1]
    const active = document.activeElement as HTMLElement | null
    if (event.shiftKey) {
      if (!active || active === first || !drawerRef.value?.contains(active)) {
        event.preventDefault()
        last.focus()
      }
    } else if (!active || active === last || !drawerRef.value?.contains(active)) {
      event.preventDefault()
      first.focus()
    }
    return
  }
  if (event.key !== 'Escape') return
  if (confirmDeleteFilename.value) {
    event.preventDefault()
    confirmDeleteFilename.value = ''
    return
  }
  if (props.pendingLocalWrite?.confirming) {
    return
  }
  if (props.pendingLocalWrite) {
    event.preventDefault()
    emit('cancel-local-write')
    return
  }
  event.preventDefault()
  emit('close')
}

function handleFileListKeydown(event: KeyboardEvent, index: number) {
  if (!files.value.length) return
  let nextIdx = -1
  if (event.key === 'ArrowDown') nextIdx = (index + 1) % files.value.length
  else if (event.key === 'ArrowUp') nextIdx = (index - 1 + files.value.length) % files.value.length
  else if (event.key === 'Home') nextIdx = 0
  else if (event.key === 'End') nextIdx = files.value.length - 1
  if (nextIdx < 0) return
  event.preventDefault()
  const target = files.value[nextIdx]
  if (!target) return
  selectedFilename.value = target.filename
  saveFormOpen.value = false
  void nextTick(() => {
    const el = drawerRef.value?.querySelector<HTMLElement>(`[data-testid="tutor-workspace-file-${CSS.escape(target.filename)}"]`)
    el?.focus()
  })
}

onMounted(() => {
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', syncBoundsOnResize, { passive: true })
    window.addEventListener('keydown', handleGlobalKeydown)
  }
})

onBeforeUnmount(() => {
  stopActiveDrag()
  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', syncBoundsOnResize)
    window.removeEventListener('keydown', handleGlobalKeydown)
  }
})
</script>

<template>
  <aside
    v-if="open"
    ref="drawerRef"
    tabindex="-1"
    class="tutor-workspace-drawer"
    :class="{
      'is-resizing': resizingMode !== 'none',
      'is-closing-hint': pendingDrawerClose,
    }"
    :style="drawerInlineStyle"
    role="dialog"
    aria-modal="true"
    data-testid="tutor-workspace-drawer"
    aria-label="学习产物工作区"
  >
    <div
      class="ws-drawer-edge-resizer"
      :class="{ 'is-active': resizingMode === 'drawer' }"
      role="separator"
      aria-orientation="vertical"
      aria-label="左右推拉调整工作区抽屉宽度"
      :aria-valuenow="drawerWidth"
      :aria-valuemin="MIN_DRAWER_WIDTH"
      :aria-valuemax="maxDrawerWidth"
      tabindex="0"
      data-testid="tutor-workspace-edge-resizer"
      @pointerdown="startEdgeDrag"
      @dblclick="resetDrawerWidth"
      @keydown="handleEdgeKeydown"
    >
      <span class="ws-edge-grip" aria-hidden="true" />
    </div>

    <header class="ws-drawer-head">
      <div class="ws-drawer-title">
        <button
          v-if="files.length && !pendingLocalWrite"
          type="button"
          class="icon-button ws-list-toggle-btn"
          :title="listCollapsed ? '展开产物列表' : '收起产物列表'"
          :aria-label="listCollapsed ? '展开产物列表' : '收起产物列表'"
          :aria-expanded="!listCollapsed"
          data-testid="tutor-workspace-list-toggle"
          @click="toggleListPane"
        >
          <PanelLeftOpen v-if="listCollapsed" :size="15" />
          <PanelLeftClose v-else :size="15" />
        </button>
        <FolderKanban :size="15" aria-hidden="true" />
        <strong>学习产物工作区</strong>
        <span v-if="quotaSummary" class="ws-quota-pill">{{ quotaSummary }}</span>
        <span v-if="pendingDrawerClose" class="ws-close-hint-pill">松手收起抽屉</span>
      </div>
      <div class="ws-drawer-head-actions">
        <button
          type="button"
          class="icon-button"
          title="刷新工作区列表"
          aria-label="刷新工作区列表"
          :disabled="loading"
          data-testid="tutor-workspace-refresh"
          @click="emit('refresh')"
        >
          <RefreshCw :size="14" />
        </button>
        <button
          type="button"
          class="icon-button"
          title="关闭工作区抽屉"
          aria-label="关闭工作区抽屉"
          data-testid="tutor-workspace-close"
          @click="emit('close')"
        >
          <X :size="15" />
        </button>
      </div>
    </header>

    <div class="ws-drawer-body">
      <section
        v-if="pendingLocalWrite"
        class="ws-local-review-view"
        data-testid="tutor-local-diff-card"
        aria-label="写入本机差异审核"
      >
        <div class="ws-review-topbar">
          <div class="ws-review-head-row">
            <div class="ws-local-diff-title">
              <button
                type="button"
                class="ws-review-back-btn"
                :disabled="pendingLocalWrite.confirming"
                data-testid="tutor-local-review-back"
                @click="emit('cancel-local-write')"
              >
                <ArrowLeft :size="13" aria-hidden="true" />
                <span>返回</span>
              </button>
              <span class="ws-local-mode-badge" :class="pendingLocalWrite.mode === 'NEW' ? 'is-new' : 'is-overwrite'">
                {{ pendingLocalWrite.mode === 'NEW' ? '新建写入' : '覆盖更新' }}
              </span>
              <strong class="ws-review-path" :title="`${pendingLocalWrite.directoryName} / ${pendingLocalWrite.filename}`">
                {{ pendingLocalWrite.directoryName }} / {{ pendingLocalWrite.filename }}
              </strong>
              <span class="ws-diff-stats">
                +{{ pendingLocalWrite.diff.addedLines }} / -{{ pendingLocalWrite.diff.removedLines }}
              </span>
            </div>

            <div class="ws-review-head-right">
              <div class="ws-mode-switch" role="tablist" aria-label="差异展示方式">
                <button
                  type="button"
                  role="tab"
                  class="ws-mode-btn"
                  :class="{ active: localDiffLayout === 'unified' }"
                  :aria-selected="localDiffLayout === 'unified'"
                  data-testid="tutor-local-diff-layout-unified"
                  @click="localDiffLayout = 'unified'"
                >
                  <Rows2 :size="12" aria-hidden="true" />
                  <span>单栏</span>
                </button>
                <button
                  type="button"
                  role="tab"
                  class="ws-mode-btn"
                  :class="{ active: localDiffLayout === 'split' }"
                  :aria-selected="localDiffLayout === 'split'"
                  data-testid="tutor-local-diff-layout-split"
                  @click="localDiffLayout = 'split'"
                >
                  <Columns2 :size="12" aria-hidden="true" />
                  <span>左右对照</span>
                </button>
              </div>
              <span class="ws-local-hitl-tag">人工审核确认</span>
            </div>
          </div>

          <div
            v-if="localWriteTargetOptions.length"
            class="ws-local-target-row"
          >
            <label class="ws-local-target-label" for="ws-local-write-target-select">
              写入目标
            </label>
            <select
              id="ws-local-write-target-select"
              class="ws-local-target-select"
              data-testid="tutor-local-write-target"
              :value="pendingLocalWrite.filename"
              :disabled="pendingLocalWrite.confirming"
              @change="emit('change-local-write-target', ($event.target as HTMLSelectElement).value)"
            >
              <optgroup label="覆盖本机已有文件">
                <option
                  v-for="lf in localWriteTargetOptions"
                  :key="lf.name"
                  :value="lf.name"
                >
                  {{ lf.name }}（覆盖本机原文件）
                </option>
              </optgroup>
              <optgroup v-if="canCreateNewLocalTarget" label="新建本机文件">
                <option :value="localWriteSourceFilename">
                  新建：{{ localWriteSourceFilename }}
                </option>
              </optgroup>
            </select>
          </div>

          <p
            v-if="pendingLocalWrite.sourceFilename && pendingLocalWrite.sourceFilename !== pendingLocalWrite.filename"
            class="ws-local-match-hint"
            data-testid="tutor-local-match-hint"
          >
            来源产物「{{ pendingLocalWrite.sourceFilename }}」将覆盖本机原文件「{{ pendingLocalWrite.filename }}」，可随时在上方切换
          </p>

          <p
            v-if="pendingLocalWrite.unreferencedOverwriteWarning"
            class="ws-local-overwrite-warn"
            data-testid="tutor-local-overwrite-warning"
          >
            本轮 AI 未读取该本机原文件全文，确认写入将整篇替换原文件内容，请仔细核对下方 Diff
          </p>
        </div>

        <div class="ws-review-canvas">
          <template v-if="pendingLocalWrite.diff.changed && pendingLocalWrite.diff.lines.length">
            <div v-if="localDiffLayout === 'unified'" class="ws-diff-lines ws-review-unified">
              <div
                v-for="line in pendingLocalWrite.diff.lines"
                :key="line.id"
                class="ws-diff-line"
                :class="`is-${line.kind}`"
              >
                {{ line.text }}
              </div>
            </div>

            <div v-else class="ws-split-diff" data-testid="tutor-local-split-diff">
              <div class="ws-split-diff-head">
                <span>{{ pendingLocalWrite.mode === 'OVERWRITE' ? `本机原版 (${pendingLocalWrite.filename})` : '新建本机文件（空）' }}</span>
                <span>AI 工作区建议版 ({{ pendingLocalWrite.sourceFilename || pendingLocalWrite.filename }})</span>
              </div>
              <div
                v-for="row in localSplitRows"
                :key="row.id"
                class="ws-split-diff-row"
                :class="{ 'is-hunk-row': row.kind === 'hunk' }"
              >
                <div v-if="row.kind === 'hunk'" class="ws-split-diff-hunk">{{ row.text }}</div>
                <template v-else>
                  <div class="ws-split-diff-cell" :class="`is-${row.leftKind}`">
                    <span class="ws-diff-ln">{{ row.leftNo ?? '' }}</span>
                    <span class="ws-diff-code">{{ row.leftText }}</span>
                  </div>
                  <div class="ws-split-diff-cell is-right" :class="`is-${row.rightKind}`">
                    <span class="ws-diff-ln">{{ row.rightNo ?? '' }}</span>
                    <span class="ws-diff-code">{{ row.rightText }}</span>
                  </div>
                </template>
              </div>
            </div>
          </template>
          <p v-else class="ws-review-empty">内容与本机版本一致，确认后将保持并刷新时间戳。</p>
        </div>

        <p v-if="pendingLocalWrite.error" class="ws-inline-error ws-review-error" role="alert" data-testid="tutor-local-write-error">
          {{ pendingLocalWrite.error }}
        </p>

        <footer class="ws-review-footer">
          <p class="ws-local-diff-subtitle">
            对比方向：本机原版 -&gt; AI 工作区建议版（未经确认绝不自动改写硬盘文件）
          </p>
          <div class="ws-local-diff-actions">
            <button
              type="button"
              class="button button-outline button-small"
              :disabled="pendingLocalWrite.confirming"
              data-testid="tutor-local-write-cancel"
              @click="emit('cancel-local-write')"
            >
              取消
            </button>
            <button
              type="button"
              class="button button-dark button-small"
              :disabled="pendingLocalWrite.confirming"
              data-testid="tutor-local-write-confirm"
              @click="emit('confirm-local-write')"
            >
              {{ pendingLocalWrite.confirming ? '正在写入本机...' : '确认写入本机' }}
            </button>
          </div>
        </footer>
      </section>

      <template v-else>
      <section class="ws-local-dir-band" data-testid="tutor-local-dir-band" aria-label="本机学习目录挂载">
        <div class="ws-local-dir-row">
          <div class="ws-local-dir-meta">
            <FolderOpen :size="14" class="ws-local-dir-icon" aria-hidden="true" />
            <strong>本会话本机目录</strong>
            <span
              v-if="localMounted || (localNeedsPermissionRestore && localDirectoryName)"
              class="ws-local-dir-name"
              data-testid="tutor-local-dir-name"
            >
              {{ localDirectoryName || '已授权目录' }}
            </span>
            <span v-if="localMounted" class="ws-local-bound-pill">已持久绑定</span>
            <span v-if="localMounted && !localWritable" class="ws-local-ro-pill">仅只读</span>
            <span v-else-if="localNeedsPermissionRestore" class="ws-local-muted-note">
              刷新后需重新确认权限
            </span>
            <span v-else-if="!localSupported" class="ws-local-muted-note">
              当前浏览器暂不支持目录直连，可使用下载/转存笔记
            </span>
            <span v-else-if="!localMounted" class="ws-local-muted-note">
              先「引用到提问」再改写，审核后写回本机
            </span>

            <div
              v-if="localMounted && localFiles.length"
              class="ws-local-file-chips"
              data-testid="tutor-local-file-list"
            >
              <span
                v-for="lf in localFiles"
                :key="lf.name"
                class="ws-local-file-item"
              >
                <span class="ws-local-file-name" :title="lf.name">{{ lf.name }}</span>
                <button
                  v-if="attachedLocalFilenames.includes(lf.name)"
                  type="button"
                  class="ws-local-chip-btn is-attached"
                  :data-testid="`tutor-local-chip-${lf.name}`"
                  @click="emit('detach-local-file', lf.name)"
                >
                  <span>已引用</span>
                  <X :size="11" aria-hidden="true" />
                </button>
                <button
                  v-else-if="!lf.oversized"
                  type="button"
                  class="ws-local-chip-btn"
                  :data-testid="`tutor-local-chip-${lf.name}`"
                  @click="emit('attach-local-file', lf.name)"
                >
                  <Paperclip :size="11" aria-hidden="true" />
                  <span>引用到提问</span>
                </button>
                <span v-else class="ws-local-oversized-tag">超 256 KB</span>
              </span>
            </div>
          </div>

          <div class="ws-local-dir-actions">
            <button
              v-if="localSupported && !localMounted && !localNeedsPermissionRestore"
              type="button"
              class="button button-outline button-small"
              data-testid="tutor-local-dir-mount"
              @click="emit('mount-local-dir')"
            >
              绑定本机文件夹
            </button>
            <template v-else-if="localNeedsPermissionRestore">
              <button
                type="button"
                class="button button-outline button-small"
                data-testid="tutor-local-dir-restore"
                @click="emit('restore-local-dir-permission')"
              >
                恢复授权
              </button>
              <button
                type="button"
                class="ws-local-mini-btn"
                data-testid="tutor-local-dir-unmount"
                @click="emit('unmount-local-dir')"
              >
                解绑
              </button>
            </template>
            <template v-else-if="localMounted">
              <button
                type="button"
                class="ws-local-mini-btn"
                :disabled="localScanning"
                data-testid="tutor-local-dir-refresh"
                @click="emit('refresh-local-dir')"
              >
                <RefreshCw :size="12" aria-hidden="true" />
                <span>{{ localScanning ? '扫描中' : '刷新' }}</span>
              </button>
              <button
                type="button"
                class="ws-local-mini-btn"
                data-testid="tutor-local-dir-unmount"
                @click="emit('unmount-local-dir')"
              >
                解绑
              </button>
            </template>
          </div>
        </div>
        <p v-if="localMounted && !localFiles.length && !localScanning" class="ws-local-empty-note">
          当前目录顶层暂无 .md / .mmd / .csv / .txt 文件，AI 生成产物后可一键比对写入此目录。
        </p>

        <p v-if="localError" class="ws-local-feedback is-error" role="alert" data-testid="tutor-local-error">
          <CircleAlert :size="13" aria-hidden="true" />
          <span>{{ localError }}</span>
        </p>
        <p v-else-if="localSuccessMessage" class="ws-local-feedback is-success" data-testid="tutor-local-success">
          <CheckCircle2 :size="13" aria-hidden="true" />
          <span>{{ localSuccessMessage }}</span>
        </p>
      </section>

      <p v-if="error" class="ws-inline-error" role="alert" data-testid="tutor-workspace-error">
        {{ error }}
      </p>

      <div v-if="loading && !files.length" class="ws-empty-state">
        <strong>正在读取会话学习产物…</strong>
      </div>

      <div v-else-if="!files.length" class="ws-empty-state" data-testid="tutor-workspace-empty">
        <FileText :size="20" aria-hidden="true" />
        <strong>当前会话尚无工作区产物</strong>
        <p>可让助教为您「整理 Markdown 复习讲义」「绘制 Mermaid 架构图」或「生成错题复习清单 CSV」，产出后可在此预览渲染、对比修订 Diff 与转存笔记。</p>
        <div class="ws-empty-quick-diag">
          <button
            v-for="tpl in QUICK_MMD_TEMPLATES"
            :key="tpl.key"
            type="button"
            class="button button-outline button-small"
            :disabled="mmdDiagBusy"
            :data-testid="`ws-empty-diag-${tpl.key}`"
            @click="runMmdDiagnose(tpl)"
          >
            {{ tpl.label }}
          </button>
        </div>
        <p v-if="mmdDiagError" class="ws-empty-diag-error" role="alert">{{ mmdDiagError }}</p>
        <MermaidModelingDiagnosticPanel v-if="mmdDiagResult" :result="mmdDiagResult" />
      </div>

      <div v-else-if="activeFile" class="ws-ide-split" data-testid="tutor-workspace-split">
        <aside
          class="ws-list-pane"
          :class="{ 'is-collapsed': listCollapsed }"
          data-testid="tutor-workspace-list-pane"
          aria-label="学习产物文件目录"
        >
          <div class="ws-list-inner">
            <div class="ws-list-subheader">
              <span>产物目录</span>
              <em class="ws-list-count">{{ files.length }}</em>
            </div>
            <div
              class="ws-file-list"
              role="list"
              aria-label="会话工作区文件列表"
            >
              <div
                v-for="(file, fileIdx) in files"
                :key="file.filename"
                role="listitem"
                class="ws-file-row-wrap"
                :class="{ active: file.filename === activeFile.filename }"
              >
                <button
                  type="button"
                  class="ws-file-row"
                  :class="{ active: file.filename === activeFile.filename }"
                  :aria-current="file.filename === activeFile.filename ? 'true' : undefined"
                  :title="file.filename"
                  :data-testid="`tutor-workspace-file-${file.filename}`"
                  @click="selectedFilename = file.filename; saveFormOpen = false"
                  @keydown="handleFileListKeydown($event, fileIdx)"
                >
                  <span class="ws-file-icon" :class="{ 'is-code': file.extension === '.mmd', 'is-csv': file.extension === '.csv' }">
                    <FileCode2 v-if="file.extension === '.mmd'" :size="14" aria-hidden="true" />
                    <FileSpreadsheet v-else-if="file.extension === '.csv'" :size="14" aria-hidden="true" />
                    <FileText v-else :size="14" aria-hidden="true" />
                  </span>
                  <span class="ws-file-row-body">
                    <span class="ws-file-row-top">
                      <span class="ws-file-row-name">{{ file.filename }}</span>
                      <em class="ws-rev-badge">v{{ file.revision }}</em>
                    </span>
                    <span class="ws-file-row-meta">
                      <span>{{ formatFileSize(file.sizeBytes) }}</span>
                      <span v-if="file.addedLines || file.removedLines" class="ws-diff-stats">
                        +{{ file.addedLines }}/-{{ file.removedLines }}
                      </span>
                    </span>
                    <span v-if="file.summary" class="ws-file-row-summary">{{ file.summary }}</span>
                  </span>
                </button>
                <button
                  type="button"
                  class="ws-row-delete-btn"
                  :disabled="Boolean(deletingFilename)"
                  :title="`删除 ${file.filename}`"
                  :aria-label="`删除 ${file.filename}`"
                  :data-testid="`tutor-workspace-delete-row-${file.filename}`"
                  @click.stop="requestDeleteFile(file.filename)"
                >
                  <Trash2 :size="13" aria-hidden="true" />
                </button>
              </div>
            </div>
          </div>
        </aside>

        <div
          class="ws-pane-resizer"
          :class="{
            'is-active': resizingMode === 'split',
            'is-collapse-ready': pendingListCollapse,
            'is-collapsed': listCollapsed,
          }"
          role="separator"
          aria-orientation="vertical"
          aria-label="左右推拉调整文件列表与内容预览比例"
          :aria-valuenow="effectiveListWidth"
          :aria-valuemin="0"
          :aria-valuemax="maxListWidth"
          tabindex="0"
          data-testid="tutor-workspace-pane-resizer"
          @pointerdown="startSplitDrag"
          @dblclick="resetListWidth"
          @keydown="handleSplitKeydown"
        >
          <span class="ws-resizer-bar" aria-hidden="true" />
        </div>

        <section
          class="ws-content-pane"
          data-testid="tutor-workspace-content-pane"
          aria-label="学习产物内容预览"
        >
          <div class="ws-editor-toolbar">
            <div class="ws-editor-head">
              <div class="ws-editor-file-info">
                <span class="ws-file-ext-chip">{{ activeFile.extension }}</span>
                <strong class="ws-editor-filename" :title="activeFile.filename">{{ activeFile.filename }}</strong>
                <span class="ws-file-size">v{{ activeFile.revision }} · {{ formatFileSize(activeFile.sizeBytes) }}</span>
                <span v-if="activeFile.addedLines || activeFile.removedLines" class="ws-diff-stats">
                  +{{ activeFile.addedLines }} / -{{ activeFile.removedLines }}
                </span>
                <span
                  v-if="localMounted && activeFileSyncStatus"
                  class="ws-sync-badge"
                  :class="{
                    'is-synced': activeFileSyncStatus.status === 'SYNCED',
                    'is-outdated': activeFileSyncStatus.status === 'OUTDATED',
                    'is-local-only': activeFileSyncStatus.status === 'WORKSPACE_ONLY',
                  }"
                  data-testid="tutor-workspace-sync-badge"
                >
                  {{ activeFileSyncLabel }}
                </span>
              </div>

              <div class="ws-editor-controls">
                <div class="ws-mode-switch" role="tablist" aria-label="文件视图切换">
                  <button
                    type="button"
                    role="tab"
                    class="ws-mode-btn"
                    :class="{ active: viewTab === 'preview' }"
                    :aria-selected="viewTab === 'preview'"
                    data-testid="tutor-workspace-tab-preview"
                    @click="viewTab = 'preview'"
                  >
                    内容预览
                  </button>
                  <button
                    type="button"
                    role="tab"
                    class="ws-mode-btn"
                    :class="{ active: viewTab === 'diff' }"
                    :aria-selected="viewTab === 'diff'"
                    data-testid="tutor-workspace-tab-diff"
                    @click="viewTab = 'diff'"
                  >
                    <GitCompareArrows :size="13" aria-hidden="true" />
                    <span>修订对比 ({{ activeFile.revisions.length }})</span>
                  </button>
                </div>

                <div class="ws-actions-bar">
                  <button
                    v-if="activeFile.extension === '.mmd'"
                    type="button"
                    class="button button-outline button-small"
                    :disabled="mmdDiagBusy"
                    data-testid="ws-mmd-diagnose-btn"
                    @click="runMmdDiagnose()"
                  >
                    <span>{{ mmdDiagBusy ? '诊断中...' : '图谱建模诊断' }}</span>
                  </button>
                  <button
                    type="button"
                    class="button button-outline button-small"
                    :disabled="downloading"
                    data-testid="tutor-workspace-download"
                    @click="emit('download', activeFile.filename)"
                  >
                    <Download :size="13" aria-hidden="true" />
                    <span>{{ downloading ? '下载中...' : '下载文件' }}</span>
                  </button>
                  <button
                    v-if="localSupported && localMounted && localWritable"
                    type="button"
                    class="button button-outline button-small"
                    data-testid="tutor-workspace-preview-local-write"
                    @click="emit('preview-local-write', { filename: activeFile.filename, content: activeFile.content })"
                  >
                    <GitCompareArrows :size="13" aria-hidden="true" />
                    <span>对比并写入本机</span>
                  </button>
                  <button
                    type="button"
                    class="button button-dark button-small"
                    data-testid="tutor-workspace-save-note-toggle"
                    @click="saveFormOpen = !saveFormOpen"
                  >
                    <BookmarkPlus :size="13" aria-hidden="true" />
                    <span>{{ saveFormOpen ? '收起转存' : '一键转存到笔记' }}</span>
                  </button>
                  <button
                    type="button"
                    class="button button-outline button-small ws-delete-btn"
                    :disabled="Boolean(deletingFilename)"
                    data-testid="tutor-workspace-delete"
                    @click="requestDeleteFile(activeFile.filename)"
                  >
                    <Trash2 :size="13" aria-hidden="true" />
                    <span>{{ deletingFilename === activeFile.filename ? '删除中...' : '删除' }}</span>
                  </button>
                </div>
              </div>
            </div>
            <p v-if="activeFile.summary" class="ws-file-summary">{{ activeFile.summary }}</p>
          </div>

          <div
            v-if="confirmDeleteFilename === activeFile.filename"
            class="ws-delete-confirm-bar"
            role="alertdialog"
            aria-label="确认删除学习产物"
            data-testid="tutor-workspace-delete-confirm-bar"
          >
            <p class="ws-delete-confirm-text">
              确认删除学习产物「{{ activeFile.filename }}」？（仅移除会话沙箱副本，不影响本机文件与已转存笔记<template v-if="localMounted && activeFileSyncStatus && activeFileSyncStatus.status !== 'SYNCED'">；注意该产物最新内容尚未写入本机目录</template>）
            </p>
            <div class="ws-delete-confirm-actions">
              <button
                type="button"
                class="button button-outline button-small"
                :disabled="Boolean(deletingFilename)"
                data-testid="tutor-workspace-delete-cancel"
                @click="cancelDeleteConfirm"
              >
                取消
              </button>
              <button
                type="button"
                class="button button-small ws-btn-danger"
                :disabled="Boolean(deletingFilename)"
                data-testid="tutor-workspace-delete-confirm"
                @click="confirmDeleteActiveFile"
              >
                {{ deletingFilename === activeFile.filename ? '删除中...' : '确认删除' }}
              </button>
            </div>
          </div>

          <div v-if="saveFormOpen" class="ws-save-note-card" data-testid="tutor-workspace-save-note-form">
            <div class="ws-save-grid">
              <label class="ws-field">
                <span>所属课程（必选）</span>
                <select v-model="chosenCourseId" data-testid="tutor-workspace-note-course">
                  <option v-if="!courses.length" :value="undefined">暂无可选课程</option>
                  <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.name }}</option>
                </select>
              </label>
              <label class="ws-field">
                <span>关联知识点（必选）</span>
                <select v-model="chosenPointId" data-testid="tutor-workspace-note-point">
                  <option v-if="!filteredPoints.length" :value="undefined">当前课程暂无知识点</option>
                  <option v-for="kp in filteredPoints" :key="kp.id" :value="kp.id">{{ kp.name }}</option>
                </select>
              </label>
              <label class="ws-field">
                <span>笔记标题</span>
                <input v-model="noteTitleInput" type="text" maxlength="160" data-testid="tutor-workspace-note-title">
              </label>
              <label class="ws-field">
                <span>标签（逗号分隔）</span>
                <input v-model="noteTagsInput" type="text" maxlength="120" placeholder="工作区产物, 复习总结">
              </label>
            </div>
            <p v-if="saveNoteError" class="ws-inline-error" role="alert" data-testid="tutor-workspace-note-error">
              {{ saveNoteError }}
            </p>
            <div v-if="saveNoteResult" class="ws-save-success" data-testid="tutor-workspace-note-success">
              <CheckCircle2 :size="14" aria-hidden="true" />
              <span>{{ saveNoteResult.summary }}</span>
              <button
                v-if="saveNoteResult.targetPath"
                type="button"
                class="ws-link-btn"
                @click="emit('open-note-target', saveNoteResult.targetPath)"
              >
                前往笔记查看
              </button>
            </div>
            <div class="ws-save-footer">
              <button
                type="button"
                class="button button-dark button-small"
                :disabled="savingNote || !chosenCourseId || !chosenPointId"
                data-testid="tutor-workspace-save-note-submit"
                @click="submitSaveToNote"
              >
                {{ savingNote ? '正在转存...' : '确认转存为个人笔记' }}
              </button>
            </div>
          </div>

          <div class="ws-editor-scroll">
            <div
              v-if="viewTab === 'preview'"
              class="ws-preview-surface"
              data-testid="tutor-workspace-preview"
            >
              <div class="ws-preview-doc">
                <MarkdownContent v-if="activeFile.extension === '.md'" :content="activeFile.content" />
                <template v-else-if="activeFile.extension === '.mmd'">
                  <p v-if="mmdDiagError" class="ws-inline-error" role="alert">{{ mmdDiagError }}</p>
                  <MermaidModelingDiagnosticPanel
                    v-if="mmdDiagResult"
                    :result="mmdDiagResult"
                    @close="mmdDiagResult = null"
                  />
                  <MermaidDiagram :code="activeFile.content" />
                </template>
                <div v-else-if="activeFile.extension === '.csv'" class="ws-csv-wrap">
                  <table class="ws-csv-table">
                    <thead>
                      <tr>
                        <th v-for="(header, idx) in csvGrid.headers" :key="idx" scope="col">{{ header }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      <tr v-for="(row, rIdx) in csvGrid.rows" :key="rIdx">
                        <td v-for="(cell, cIdx) in row" :key="cIdx">{{ cell }}</td>
                      </tr>
                    </tbody>
                  </table>
                  <p v-if="csvGrid.truncated" class="ws-csv-truncated-note" data-testid="tutor-workspace-csv-truncated">
                    仅预览前 60 / 共 {{ csvGrid.totalDataRows + 1 }} 行，完整内容请下载文件查看。
                  </p>
                </div>
                <pre v-else class="ws-text-preview"><code>{{ activeFile.content }}</code></pre>
              </div>
            </div>

            <div v-else class="ws-diff-surface" data-testid="tutor-workspace-diff">
              <div v-if="activeFile.revisions.length > 1" class="ws-revision-pills">
                <button
                  v-for="rev in activeFile.revisions"
                  :key="rev.revision"
                  type="button"
                  class="ws-rev-pill"
                  :class="{ active: activeRevision?.revision === rev.revision }"
                  @click="selectedRevisionNum = rev.revision"
                >
                  v{{ rev.revision }} · {{ rev.action === 'PATCHED' ? '局部修订' : rev.action === 'UPDATED' ? '全量更新' : '初始创建' }}
                </button>
              </div>
              <p v-if="activeRevision?.summary" class="ws-rev-note">
                v{{ activeRevision.revision }} 说明：{{ activeRevision.summary }}
              </p>
              <div v-if="activeDiffLines.length" class="ws-diff-lines">
                <div
                  v-for="line in activeDiffLines"
                  :key="line.id"
                  class="ws-diff-line"
                  :class="`is-${line.kind}`"
                >
                  {{ line.text }}
                </div>
              </div>
              <p v-else class="ws-diff-empty">当前版本暂无行级变化记录。</p>
            </div>
          </div>
        </section>
      </div>
      </template>
    </div>
  </aside>
</template>

<style scoped>
.tutor-workspace-drawer {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  z-index: 1000;
  width: var(--ws-drawer-width, 740px);
  max-width: 100vw;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--surface);
  border-left: 1px solid var(--border-default);
  box-shadow: -16px 0 40px rgb(23 43 39 / .16), var(--shadow-md);
  transition: width 160ms cubic-bezier(0.2, 0, 0, 1);
}

.tutor-workspace-drawer.is-resizing {
  user-select: none;
  transition: none;
}

.tutor-workspace-drawer.is-closing-hint {
  border-left-color: var(--danger-border);
}

.ws-drawer-edge-resizer {
  position: absolute;
  top: 0;
  left: -6px;
  bottom: 0;
  width: 12px;
  z-index: 5;
  display: grid;
  place-items: center;
  cursor: ew-resize;
  touch-action: none;
  user-select: none;
}

.ws-edge-grip {
  width: 4px;
  height: 44px;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  opacity: 0.45;
  transition: opacity var(--motion-fast), background-color var(--motion-fast), height var(--motion-fast);
}

.ws-drawer-edge-resizer:hover .ws-edge-grip,
.ws-drawer-edge-resizer:focus-visible .ws-edge-grip,
.ws-drawer-edge-resizer.is-active .ws-edge-grip {
  opacity: 1;
  height: 64px;
  background: var(--accent);
}

.ws-drawer-edge-resizer:focus-visible {
  outline: none;
}

.ws-drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  flex-shrink: 0;
  background: var(--surface);
  border-bottom: 1px solid var(--border-soft);
}

.ws-drawer-title {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
  color: var(--text);
  font-size: 14px;
}

.ws-drawer-title strong {
  white-space: nowrap;
}

.ws-drawer-title > svg {
  color: var(--accent);
  flex-shrink: 0;
}

.ws-list-toggle-btn {
  width: 28px;
  height: 28px;
  min-height: 28px;
}

.ws-quota-pill,
.ws-close-hint-pill {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.ws-quota-pill {
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
}

.ws-close-hint-pill {
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
  color: var(--danger);
}

.ws-drawer-head-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.ws-drawer-body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.ws-local-dir-band {
  flex-shrink: 0;
  display: grid;
  gap: 5px;
  padding: 7px 14px;
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-soft);
}

.ws-local-dir-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 10px;
}

.ws-local-dir-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12px;
  color: var(--text);
  min-width: 0;
}

.ws-local-dir-icon {
  color: var(--accent);
  flex-shrink: 0;
}

.ws-local-dir-name {
  padding: 1px 8px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.ws-local-ro-pill {
  padding: 1px 7px;
  color: var(--warning-strong);
  background: var(--warning-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.ws-local-bound-pill {
  padding: 1px 7px;
  color: var(--info-strong);
  background: var(--info-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 550;
}

.ws-local-muted-note,
.ws-local-empty-note {
  margin: 0;
  color: var(--text-muted);
  font-size: 12px;
}

.ws-local-dir-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.ws-local-mini-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: 12px;
  cursor: pointer;
}

.ws-local-mini-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  border-color: var(--border-focus);
}

.ws-local-file-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  max-height: 76px;
  overflow-y: auto;
}

.ws-local-file-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 4px 2px 8px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
}

.ws-local-file-name {
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text);
}

.ws-local-chip-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 0;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
}

.ws-local-chip-btn.is-attached {
  color: var(--info-strong);
  background: var(--info-soft);
}

.ws-local-oversized-tag {
  padding: 1px 7px;
  color: var(--text-muted);
  font-size: 12px;
}

.ws-local-feedback {
  margin: 0;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
}

.ws-local-feedback.is-error {
  color: var(--danger);
}

.ws-local-feedback.is-success {
  color: var(--accent-strong);
}

.ws-local-review-view {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--surface);
}

.ws-review-topbar {
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 16px;
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-default);
}

.ws-review-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.ws-review-head-right {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  flex-shrink: 0;
}

.ws-review-back-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: 12px;
  cursor: pointer;
}

.ws-review-back-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  border-color: var(--border-focus);
}

.ws-review-path {
  max-width: 340px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ws-local-diff-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
  font-size: 13px;
  color: var(--text);
}

.ws-local-mode-badge {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.ws-local-mode-badge.is-new {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.ws-local-mode-badge.is-overwrite {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.ws-local-hitl-tag {
  padding: 1px 8px;
  color: var(--info-strong);
  background: var(--info-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.ws-local-diff-subtitle {
  margin: 0;
  color: var(--text-muted);
  font-size: 12px;
}

.ws-local-target-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.ws-local-target-label {
  flex-shrink: 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--text);
}

.ws-local-target-select {
  flex: 1;
  min-width: 0;
  height: 30px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  font-size: 12px;
}

.ws-local-target-select:focus-visible {
  outline: none;
  border-color: var(--border-focus);
}

.ws-local-match-hint {
  margin: 0;
  padding: 5px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  color: var(--accent-strong);
  font-size: 12px;
  line-height: 1.45;
}

.ws-local-overwrite-warn {
  margin: 0;
  padding: 6px 8px;
  border-radius: var(--radius-xs);
  background: var(--warning-soft);
  border: 1px solid color-mix(in srgb, var(--warning) 32%, var(--border-default));
  color: var(--warning-strong);
  font-size: 12px;
  line-height: 1.45;
}

.ws-sync-badge {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.ws-sync-badge.is-synced {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.ws-sync-badge.is-outdated {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.ws-sync-badge.is-local-only {
  color: var(--info-strong);
  background: var(--info-soft);
}

.ws-review-canvas {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 14px 16px;
  background: var(--surface);
}

.ws-review-unified {
  min-height: 100%;
  align-content: start;
}

.ws-review-empty {
  margin: 0;
  padding: 36px 16px;
  text-align: center;
  color: var(--text-muted);
  font-size: 13px;
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
}

.ws-split-diff {
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow: hidden;
  background: var(--surface-soft);
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.6;
}

.ws-split-diff-head {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  border-bottom: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text-muted);
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 600;
}

.ws-split-diff-head span {
  padding: 7px 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ws-split-diff-head span + span {
  border-left: 1px solid var(--border-default);
}

.ws-split-diff-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.ws-split-diff-row.is-hunk-row {
  display: block;
}

.ws-split-diff-hunk {
  padding: 3px 12px;
  color: var(--info-strong);
  background: var(--info-soft);
  border-top: 1px solid var(--border-soft);
  border-bottom: 1px solid var(--border-soft);
}

.ws-split-diff-cell {
  display: grid;
  grid-template-columns: 36px minmax(0, 1fr);
  min-width: 0;
  background: var(--surface);
}

.ws-split-diff-cell.is-right {
  border-left: 1px solid var(--border-soft);
}

.ws-split-diff-cell.is-del {
  color: var(--danger);
  background: var(--danger-soft);
}

.ws-split-diff-cell.is-add {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.ws-split-diff-cell.is-empty {
  background: var(--surface-soft);
}

.ws-diff-ln {
  padding: 2px 6px;
  text-align: right;
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
  user-select: none;
  border-right: 1px solid var(--border-soft);
}

.ws-diff-code {
  padding: 2px 10px;
  white-space: pre-wrap;
  word-break: break-word;
}

.ws-review-error {
  flex-shrink: 0;
  margin: 0 16px 8px;
}

.ws-review-footer {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: 12px 16px;
  border-top: 1px solid var(--border-default);
  background: var(--surface-soft);
}

.ws-local-diff-actions {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

.ws-inline-error {
  margin: 10px 14px 0;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
  color: var(--danger);
  font-size: 12px;
  line-height: 1.5;
}

.ws-empty-state {
  margin: 20px;
  display: grid;
  justify-items: center;
  text-align: center;
  gap: 8px;
  padding: 28px 18px;
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--text-muted);
}

.ws-empty-state strong {
  color: var(--text);
  font-size: 14px;
}

.ws-empty-state p {
  margin: 0;
  max-width: 46ch;
  font-size: 12px;
  line-height: 1.65;
}
.ws-empty-quick-diag {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  margin-top: 4px;
}
.ws-empty-diag-error {
  margin: 0;
  color: var(--danger);
  font-size: 12px;
}

.ws-ide-split {
  position: relative;
  flex: 1;
  min-height: 0;
  min-width: 0;
  display: flex;
  flex-direction: row;
  overflow: hidden;
  isolation: isolate;
}

.ws-list-pane {
  position: relative;
  z-index: 1;
  flex-shrink: 0;
  width: var(--ws-list-width, 228px);
  min-height: 0;
  overflow: hidden;
  background: var(--surface-soft);
  transition: width 160ms cubic-bezier(0.2, 0, 0, 1);
}

.tutor-workspace-drawer.is-resizing .ws-list-pane {
  transition: none;
}

.ws-list-pane.is-collapsed {
  width: 0;
}

.ws-list-inner {
  width: 100%;
  min-width: 160px;
  height: 100%;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.ws-list-subheader {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 9px 12px 7px;
  color: var(--text-subtle);
  font-size: 12px;
  font-weight: 600;
  border-bottom: 1px solid var(--border-soft);
  flex-shrink: 0;
}

.ws-list-count {
  font-style: normal;
  font-variant-numeric: tabular-nums;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: 12px;
}

.ws-file-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.ws-file-row-wrap {
  position: relative;
  display: flex;
  align-items: stretch;
  gap: 2px;
  min-width: 0;
  border-radius: var(--radius-sm);
}

.ws-file-row-wrap.active {
  background: var(--accent-soft);
}

.ws-file-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  flex: 1;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-muted);
  text-align: left;
  cursor: pointer;
  transition: color var(--motion-fast), background-color var(--motion-fast), border-color var(--motion-fast);
}

.ws-row-delete-btn {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  align-self: center;
  width: 26px;
  height: 26px;
  margin-right: 4px;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-subtle);
  opacity: 0.68;
  cursor: pointer;
  transition: opacity var(--motion-fast), color var(--motion-fast), background-color var(--motion-fast), border-color var(--motion-fast);
}

.ws-file-row-wrap:hover .ws-row-delete-btn,
.ws-file-row-wrap:focus-within .ws-row-delete-btn {
  opacity: 1;
}

.ws-row-delete-btn:hover:not(:disabled),
.ws-row-delete-btn:focus-visible:not(:disabled) {
  opacity: 1;
  color: var(--danger);
  background: var(--danger-soft);
  border-color: var(--danger-border);
  outline: none;
}

.ws-row-delete-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.ws-file-row:hover {
  background: var(--surface);
  border-color: var(--border-soft);
  color: var(--text);
}

.ws-file-row.active {
  background: var(--accent-soft);
  border-color: var(--border-focus);
  box-shadow: inset 3px 0 0 var(--accent);
  color: var(--accent-strong);
}

.ws-file-icon {
  margin-top: 2px;
  flex-shrink: 0;
  color: var(--accent);
}

.ws-file-icon.is-code {
  color: var(--info);
}

.ws-file-icon.is-csv {
  color: var(--warning);
}

.ws-file-row-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.ws-file-row-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
}

.ws-file-row-name {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.ws-file-row.active .ws-file-row-name {
  color: var(--accent-strong);
}

.ws-rev-badge {
  flex-shrink: 0;
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--text-subtle);
}

.ws-file-row-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-subtle);
  font-variant-numeric: tabular-nums;
}

.ws-file-row-summary {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--text-muted);
}

.ws-pane-resizer {
  position: relative;
  z-index: 3;
  width: 10px;
  margin: 0 -5px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  cursor: col-resize;
  touch-action: none;
  user-select: none;
}

.ws-resizer-bar {
  width: 3px;
  height: 36px;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  opacity: 0.4;
  transition: opacity var(--motion-fast), background-color var(--motion-fast), height var(--motion-fast);
}

.ws-pane-resizer:hover .ws-resizer-bar,
.ws-pane-resizer:focus-visible .ws-resizer-bar,
.ws-pane-resizer.is-active .ws-resizer-bar {
  opacity: 1;
  height: 56px;
  background: var(--accent);
}

.ws-pane-resizer.is-collapse-ready .ws-resizer-bar {
  background: var(--danger);
}

.ws-pane-resizer.is-collapsed {
  margin-left: 0;
}

.ws-pane-resizer:focus-visible {
  outline: none;
}

.ws-content-pane {
  position: relative;
  z-index: 2;
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border-left: 1px solid var(--border-default);
  box-shadow: -8px 0 22px rgb(23 43 39 / .07);
  container-type: inline-size;
  container-name: ws-content;
}

.ws-editor-toolbar {
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 16px;
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-soft);
}

.ws-editor-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  min-width: 0;
}

.ws-editor-file-info {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
  flex: 1 1 200px;
}

.ws-editor-filename {
  color: var(--text);
  font-size: 14px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}

.ws-editor-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.ws-file-ext-chip {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text);
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 600;
}

.ws-file-size,
.ws-diff-stats {
  color: var(--text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.ws-file-summary {
  margin: 0;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.ws-mode-switch {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  background: var(--surface-tint);
  border-radius: var(--radius-xs);
}

.ws-mode-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 2px 10px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;
}

.ws-mode-btn.active {
  background: var(--surface);
  color: var(--accent-strong);
  font-weight: 600;
  box-shadow: var(--shadow-xs);
}

.ws-actions-bar {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ws-delete-btn {
  color: var(--danger);
  border-color: var(--danger-border);
}

.ws-delete-btn:hover:not(:disabled) {
  color: var(--danger-strong);
  background: var(--danger-soft);
  border-color: var(--danger);
}

.ws-delete-confirm-bar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: 9px 16px;
  background: var(--danger-soft);
  border-bottom: 1px solid var(--danger-border);
}

.ws-delete-confirm-text {
  margin: 0;
  flex: 1 1 220px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--danger-strong);
}

.ws-delete-confirm-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.ws-btn-danger {
  color: var(--surface);
  background: var(--danger);
  border-color: var(--danger);
}

.ws-btn-danger:hover:not(:disabled) {
  opacity: 0.9;
}

.ws-save-note-card {
  flex-shrink: 0;
  max-height: 46%;
  overflow-y: auto;
  overscroll-behavior: contain;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-default);
  background: var(--surface-soft);
}

.ws-save-grid {
  display: grid;
  grid-template-columns: 1fr;
  gap: 8px 12px;
}

.ws-save-footer {
  display: flex;
  justify-content: flex-end;
}

.ws-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.ws-field span {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-muted);
}

.ws-field select,
.ws-field input {
  min-height: 32px;
  padding: 4px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: 13px;
}

.ws-save-success {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 7px 10px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: 12px;
}

.ws-link-btn {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 700;
  text-decoration: underline;
  cursor: pointer;
}

.ws-editor-scroll {
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 16px;
  background: var(--surface);
}

.ws-preview-surface,
.ws-diff-surface {
  min-width: 0;
  width: 100%;
}

.ws-preview-doc {
  width: 100%;
  min-width: 0;
  margin: 0 auto;
  font-size: 14px;
  line-height: 1.7;
  color: var(--text);
  overflow-wrap: anywhere;
}

.ws-preview-doc :deep(h1),
.ws-preview-doc :deep(h2) {
  margin: 0.9em 0 0.45em;
  font-size: 18px;
  line-height: 1.35;
}

.ws-preview-doc :deep(h3),
.ws-preview-doc :deep(h4) {
  margin: 0.85em 0 0.4em;
  font-size: 15px;
  line-height: 1.45;
}

.ws-preview-doc :deep(p),
.ws-preview-doc :deep(ul),
.ws-preview-doc :deep(ol) {
  margin: 0.5em 0;
}

.ws-preview-doc :deep(ul),
.ws-preview-doc :deep(ol) {
  padding-left: 20px;
}

.ws-csv-wrap {
  overflow-x: auto;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.ws-csv-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}

.ws-csv-table th,
.ws-csv-table td {
  padding: 7px 10px;
  border: 1px solid var(--border-soft);
  text-align: left;
  color: var(--text);
}

.ws-csv-table th {
  background: var(--surface-soft);
  font-weight: 600;
}

.ws-text-preview {
  margin: 0;
  padding: 14px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  white-space: pre-wrap;
  word-break: break-word;
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.65;
  color: var(--text);
}

.ws-revision-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 8px;
}

.ws-rev-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
}

.ws-rev-pill.active {
  border-color: var(--border-focus);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.ws-rev-note,
.ws-diff-empty {
  margin: 0 0 8px;
  color: var(--text-muted);
  font-size: 12px;
}

.ws-diff-lines {
  display: grid;
  gap: 2px;
  padding: 10px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.55;
}

.ws-diff-line {
  padding: 1px 6px;
  border-radius: var(--radius-xs);
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--text);
}

.ws-diff-line.is-meta,
.ws-diff-line.is-hunk {
  color: var(--info-strong);
  background: var(--info-soft);
}

.ws-diff-line.is-add {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.ws-diff-line.is-del {
  color: var(--danger);
  background: var(--danger-soft);
}

/* 右侧内容栏容器查询：随中间分界线或抽屉外缘推拉宽度实时自适应重排 */
@container ws-content (max-width: 399px) {
  .ws-editor-toolbar {
    padding: 8px 12px;
  }

  .ws-editor-scroll {
    padding: 12px;
  }

  .ws-preview-doc {
    font-size: 13px;
    line-height: 1.65;
  }

  .ws-preview-doc :deep(h1),
  .ws-preview-doc :deep(h2) {
    font-size: 16px;
  }

  .ws-preview-doc :deep(h3),
  .ws-preview-doc :deep(h4) {
    font-size: 14px;
  }
}

@container ws-content (min-width: 480px) {
  .ws-save-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .ws-editor-scroll {
    padding: 20px 26px;
  }

  .ws-preview-doc {
    font-size: 14px;
    line-height: 1.75;
  }

  .ws-csv-table {
    font-size: 13px;
  }
}

@container ws-content (min-width: 600px) {
  .ws-editor-toolbar {
    padding: 12px 24px;
  }

  .ws-editor-scroll {
    padding: 26px 36px;
  }

  .ws-preview-doc {
    max-width: 72ch;
    font-size: 15px;
    line-height: 1.8;
  }

  .ws-preview-doc :deep(h1),
  .ws-preview-doc :deep(h2) {
    font-size: 20px;
  }

  .ws-preview-doc :deep(h3),
  .ws-preview-doc :deep(h4) {
    font-size: 16px;
  }
}

:global(html[data-theme="dark"]) .ws-content-pane {
  box-shadow: -8px 0 24px rgb(0 0 0 / .28);
}

:global(html[data-theme="dark"]) .tutor-workspace-drawer {
  box-shadow: -18px 0 44px rgb(0 0 0 / .42), var(--shadow-md);
}

/* 抽屉整体右侧推拉进入/退出动效 */
:global(.ws-drawer-slide-enter-active) {
  transition: transform 320ms cubic-bezier(0.2, 0, 0, 1), opacity 220ms ease-out;
}

:global(.ws-drawer-slide-leave-active) {
  transition: transform 180ms ease-out, opacity 150ms ease-out;
}

:global(.ws-drawer-slide-enter-from),
:global(.ws-drawer-slide-leave-to) {
  transform: translate3d(100%, 0, 0);
  opacity: 0.92;
}

@media (max-width: 760px) {
  .tutor-workspace-drawer {
    width: 100%;
  }

  .ws-drawer-edge-resizer,
  .ws-pane-resizer,
  .ws-list-toggle-btn {
    display: none;
  }

  .ws-ide-split {
    flex-direction: column;
  }

  .ws-list-pane,
  .ws-list-pane.is-collapsed {
    width: 100%;
    max-height: 148px;
    border-bottom: 1px solid var(--border-default);
  }

  .ws-list-inner {
    min-width: 0;
  }

  .ws-file-list {
    flex-direction: row;
    overflow-x: auto;
    overflow-y: hidden;
    padding: 6px 10px;
  }

  .ws-file-row {
    width: auto;
    min-width: 176px;
    max-width: 240px;
    flex-shrink: 0;
  }

  .ws-content-pane {
    border-left: 0;
    box-shadow: none;
  }

  .ws-split-diff-head,
  .ws-split-diff-row {
    grid-template-columns: 1fr;
  }

  .ws-split-diff-head span + span,
  .ws-split-diff-cell.is-right {
    border-left: 0;
    border-top: 1px solid var(--border-soft);
  }
}

@media (prefers-reduced-motion: reduce) {
  .tutor-workspace-drawer,
  .ws-list-pane,
  .ws-edge-grip,
  .ws-resizer-bar {
    transition: none;
  }

  :global(.ws-drawer-slide-enter-active),
  :global(.ws-drawer-slide-leave-active) {
    transition: none;
  }
}

.ws-csv-truncated-note {
  margin: 8px 0 0;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
</style>
