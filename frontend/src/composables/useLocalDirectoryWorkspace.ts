import { computed, markRaw, onScopeDispose, ref, shallowRef } from 'vue'
import type { LocalFileContextPayload } from '../api/types'
import { computeContentSha256, computeUnifiedDiff, containsDisallowedSecretPattern, type LocalDiffResult } from '../domain/localDiff'
import {
  clearAllDirectoryBindings,
  loadSessionDirectoryBinding,
  removeSessionDirectoryBinding,
  saveSessionDirectoryBinding,
} from '../domain/localWorkspaceHandleStore'

export const ALLOWED_LOCAL_EXTENSIONS = ['.md', '.mmd', '.csv', '.txt'] as const
export const MAX_LOCAL_FILE_BYTES = 262_144
export const MAX_LOCAL_PROMPT_CHARS = 14_500
export const MAX_ATTACHED_LOCAL_FILES = 3
export const MAX_COMBINED_CONTEXT_FILES = 5
export const SAFE_LOCAL_FILENAME_RE = /^[\u4e00-\u9fa5A-Za-z0-9][\u4e00-\u9fa5A-Za-z0-9._-]{0,79}\.(md|mmd|csv|txt)$/i

const FOCUS_RESCAN_MIN_INTERVAL_MS = 1500

export type LocalDirectoryStatus =
  | 'UNSUPPORTED'
  | 'READY_UNMOUNTED'
  | 'PERMISSION_PROMPT'
  | 'MOUNTED_RW'
  | 'MOUNTED_RO'
  | 'DIFF_REVIEW_PENDING'
  | 'WRITING_LOCAL'
  | 'PERMISSION_DENIED'

export interface LocalWritableStreamLike {
  write: (data: string | Blob | ArrayBuffer | ArrayBufferView) => Promise<void>
  close: () => Promise<void>
}

export interface LocalFileHandleLike {
  kind: 'file'
  name: string
  getFile: () => Promise<File>
  createWritable?: () => Promise<LocalWritableStreamLike>
}

export interface LocalDirectoryHandleLike {
  kind: 'directory'
  name: string
  entries: () => AsyncIterable<[string, LocalFileHandleLike | { kind: string; name: string }]>
  getFileHandle: (name: string, options?: { create?: boolean }) => Promise<LocalFileHandleLike>
  queryPermission?: (descriptor?: { mode?: 'read' | 'readwrite' }) => Promise<'granted' | 'denied' | 'prompt'>
  requestPermission?: (descriptor?: { mode?: 'read' | 'readwrite' }) => Promise<'granted' | 'denied' | 'prompt'>
}

export interface LocalDirectoryFileEntry {
  name: string
  extension: '.md' | '.mmd' | '.csv' | '.txt' | string
  sizeBytes: number
  lastModified: number
  oversized: boolean
  handle: LocalFileHandleLike
}

export interface AttachedLocalFile extends LocalFileContextPayload {
  sizeBytes: number
  truncated: boolean
}

export type LocalWriteMatchReason = 'EXACT' | 'RECENT_REFERENCED' | 'UNIQUE_EXTENSION' | 'MANUAL' | 'NEW'

export interface PendingLocalWritePreview {
  filename: string
  directoryName: string
  mode: 'NEW' | 'OVERWRITE'
  sourceFilename?: string
  matchedReason?: LocalWriteMatchReason
  unreferencedOverwriteWarning?: boolean
  beforeText: string
  afterText: string
  diff: LocalDiffResult
  confirming: boolean
  error: string
}

export interface WorkspaceLocalSyncStatus {
  status: 'SYNCED' | 'OUTDATED' | 'WORKSPACE_ONLY'
  localFilename?: string
}

export function isFileSystemAccessSupported(): boolean {
  if (typeof window === 'undefined') return false
  const picker = (window as unknown as { showDirectoryPicker?: unknown }).showDirectoryPicker
  return typeof picker === 'function' && window.isSecureContext !== false
}

export function isSafeLocalFilename(filename: string): boolean {
  const clean = String(filename || '').trim()
  if (!clean || clean.length > 88) return false
  if (clean.includes('..') || clean.includes('/') || clean.includes('\\')) return false
  if (/[\u0000-\u001F\u007F]/.test(clean)) return false
  if (clean.startsWith('.') || clean.toLowerCase().startsWith('.env')) return false
  return SAFE_LOCAL_FILENAME_RE.test(clean)
}

function extractExtension(filename: string): string {
  const idx = filename.lastIndexOf('.')
  return idx >= 0 ? filename.slice(idx).toLowerCase() : ''
}

function normalizeScopePart(raw: string | number | null | undefined): string | null {
  if (raw === null || raw === undefined) return null
  const trimmed = String(raw).trim()
  if (!trimmed || trimmed === 'null' || trimmed === 'undefined') return null
  return trimmed
}

function boundContentForPrompt(raw: string): { content: string; truncated: boolean } {
  if (raw.length <= MAX_LOCAL_PROMPT_CHARS) {
    return { content: raw, truncated: false }
  }
  const head = raw.slice(0, 9500).trimEnd()
  const tail = raw.slice(-4800).trimStart()
  const merged = `${head}\n...[本机文件正文过长，前端已按 14,500 字上限截断保留首尾核心]...\n${tail}`
  return {
    content: merged.slice(0, MAX_LOCAL_PROMPT_CHARS),
    truncated: true,
  }
}

export function useLocalDirectoryWorkspace() {
  const supported = ref(isFileSystemAccessSupported())
  const directoryHandle = shallowRef<LocalDirectoryHandleLike | null>(null)
  const directoryName = ref('')
  const writable = ref(false)
  const permissionDenied = ref(false)
  const needsPermissionRestore = ref(false)
  const scanning = ref(false)
  const localFiles = shallowRef<LocalDirectoryFileEntry[]>([])
  const attachedLocalFiles = ref<AttachedLocalFile[]>([])
  const recentLocalFilenames = ref<string[]>([])
  const sessionReferencedFilenames = ref<string[]>([])
  const pendingWrite = ref<PendingLocalWritePreview | null>(null)
  const localError = ref('')
  const lastSuccessMessage = ref('')
  const activeScope = ref<{ userId: string | null; sessionId: string | null }>({ userId: null, sessionId: null })

  let bindSeq = 0
  let syncComputeSeq = 0
  let lastFocusRescanAt = 0

  const status = computed<LocalDirectoryStatus>(() => {
    if (!supported.value) return 'UNSUPPORTED'
    if (needsPermissionRestore.value && directoryHandle.value) return 'PERMISSION_PROMPT'
    if (!directoryHandle.value) return 'READY_UNMOUNTED'
    if (permissionDenied.value) return 'PERMISSION_DENIED'
    if (pendingWrite.value?.confirming) return 'WRITING_LOCAL'
    if (pendingWrite.value) return 'DIFF_REVIEW_PENDING'
    return writable.value ? 'MOUNTED_RW' : 'MOUNTED_RO'
  })

  const isMounted = computed(() => Boolean(directoryHandle.value) && !needsPermissionRestore.value)

  function rememberRecentLocalFile(filename: string) {
    const clean = String(filename || '').trim()
    if (!clean || !isSafeLocalFilename(clean)) return
    recentLocalFilenames.value = [clean, ...recentLocalFilenames.value.filter(name => name !== clean)].slice(0, 8)
  }

  function markSessionReferencedFile(filename: string) {
    const clean = String(filename || '').trim()
    if (!clean || sessionReferencedFilenames.value.includes(clean)) return
    sessionReferencedFilenames.value = [...sessionReferencedFilenames.value, clean]
  }

  function clearRecentLocalFiles() {
    recentLocalFilenames.value = []
    sessionReferencedFilenames.value = []
  }

  function resetMemoryHandleState(preserveScope = true) {
    supported.value = isFileSystemAccessSupported()
    directoryHandle.value = null
    directoryName.value = ''
    writable.value = false
    permissionDenied.value = false
    needsPermissionRestore.value = false
    scanning.value = false
    localFiles.value = []
    attachedLocalFiles.value = []
    recentLocalFilenames.value = []
    sessionReferencedFilenames.value = []
    pendingWrite.value = null
    localError.value = ''
    lastSuccessMessage.value = ''
    if (!preserveScope) {
      activeScope.value = { userId: null, sessionId: null }
    }
  }

  function resetAll() {
    bindSeq++
    syncComputeSeq++
    resetMemoryHandleState(false)
    void clearAllDirectoryBindings()
  }

  async function scanTopLevelFiles(handle: LocalDirectoryHandleLike) {
    scanning.value = true
    try {
      const entries: LocalDirectoryFileEntry[] = []
      let scanned = 0
      for await (const [, entry] of handle.entries()) {
        scanned++
        if (scanned > 60 || entries.length >= 40) break
        if (!entry || entry.kind !== 'file') continue
        const cleanName = String(entry.name || '').trim()
        if (!isSafeLocalFilename(cleanName)) continue
        const fileHandle = entry as LocalFileHandleLike
        const fileObj = await fileHandle.getFile()
        entries.push({
          name: cleanName,
          extension: extractExtension(cleanName),
          sizeBytes: fileObj.size,
          lastModified: fileObj.lastModified || 0,
          oversized: fileObj.size > MAX_LOCAL_FILE_BYTES,
          handle: markRaw(fileHandle),
        })
      }
      entries.sort((a, b) => b.lastModified - a.lastModified || a.name.localeCompare(b.name, 'zh-CN'))
      localFiles.value = entries
    } finally {
      scanning.value = false
    }
  }

  async function refreshLocalFilesSilent(): Promise<boolean> {
    const handle = directoryHandle.value
    if (!handle || needsPermissionRestore.value || pendingWrite.value?.confirming) {
      return false
    }
    try {
      if (typeof handle.queryPermission === 'function') {
        const perm = await handle.queryPermission({ mode: 'read' })
        if (perm !== 'granted') {
          return false
        }
      }
      await scanTopLevelFiles(handle)
      lastFocusRescanAt = Date.now()
      return true
    } catch {
      return false
    }
  }

  async function persistCurrentHandleIfBound() {
    const scope = activeScope.value
    const handle = directoryHandle.value
    if (!handle || !scope.userId || !scope.sessionId) return
    await saveSessionDirectoryBinding(
      scope.userId,
      scope.sessionId,
      directoryName.value || handle.name || '已授权目录',
      handle,
    )
  }

  async function bindSessionScope(
    userId: string | number | null | undefined,
    sessionId: string | number | null | undefined,
  ): Promise<void> {
    const normUser = normalizeScopePart(userId)
    const normSession = normalizeScopePart(sessionId)
    const seq = ++bindSeq
    syncComputeSeq++
    activeScope.value = { userId: normUser, sessionId: normSession }
    resetMemoryHandleState(true)

    if (!supported.value || !normUser || !normSession) {
      return
    }
    const saved = await loadSessionDirectoryBinding<LocalDirectoryHandleLike>(normUser, normSession)
    if (seq !== bindSeq || !saved || !saved.handle) {
      return
    }

    const handle = saved.handle
    let perm: 'granted' | 'denied' | 'prompt' = 'granted'
    if (typeof handle.queryPermission === 'function') {
      try {
        perm = await handle.queryPermission({ mode: 'readwrite' })
      } catch {
        perm = 'prompt'
      }
    }
    if (seq !== bindSeq) return

    directoryHandle.value = markRaw(handle)
    directoryName.value = saved.directoryName || handle.name || '已授权目录'

    if (perm === 'granted') {
      writable.value = true
      permissionDenied.value = false
      needsPermissionRestore.value = false
      try {
        await scanTopLevelFiles(handle)
      } catch (err) {
        if (seq !== bindSeq) return
        const errName = (err as { name?: string })?.name
        if (errName === 'NotFoundError') {
          resetMemoryHandleState(true)
          localError.value = '原绑定的本机文件夹已不存在或被移动，请重新绑定。'
          await removeSessionDirectoryBinding(normUser, normSession)
        } else {
          needsPermissionRestore.value = true
          writable.value = false
        }
      }
      return
    }

    writable.value = false
    permissionDenied.value = false
    needsPermissionRestore.value = true
  }

  async function promoteDraftBindingToSession(
    userId: string | number | null | undefined,
    sessionId: string | number | null | undefined,
  ): Promise<void> {
    const normUser = normalizeScopePart(userId)
    const normSession = normalizeScopePart(sessionId)
    activeScope.value = { userId: normUser, sessionId: normSession }
    if (directoryHandle.value && !needsPermissionRestore.value && normUser && normSession) {
      await saveSessionDirectoryBinding(
        normUser,
        normSession,
        directoryName.value || directoryHandle.value.name || '已授权目录',
        directoryHandle.value,
      )
    }
  }

  async function restoreLocalDirectoryPermission(): Promise<boolean> {
    const handle = directoryHandle.value
    if (!handle) return false
    localError.value = ''
    try {
      let rwGranted = true
      if (typeof handle.requestPermission === 'function') {
        rwGranted = (await handle.requestPermission({ mode: 'readwrite' })) === 'granted'
      } else if (typeof handle.queryPermission === 'function') {
        rwGranted = (await handle.queryPermission({ mode: 'readwrite' })) === 'granted'
      }
      if (rwGranted) {
        writable.value = true
        permissionDenied.value = false
        needsPermissionRestore.value = false
        await scanTopLevelFiles(handle)
        await persistCurrentHandleIfBound()
        return true
      }

      let roGranted = false
      if (typeof handle.requestPermission === 'function') {
        roGranted = (await handle.requestPermission({ mode: 'read' })) === 'granted'
      }
      if (roGranted) {
        writable.value = false
        permissionDenied.value = false
        needsPermissionRestore.value = false
        await scanTopLevelFiles(handle)
        return true
      }

      permissionDenied.value = true
      localError.value = '未能恢复本机目录授权，请在浏览器权限确认弹窗中选择允许后重试。'
      return false
    } catch (err) {
      const errName = (err as { name?: string })?.name
      if (errName === 'NotFoundError') {
        const scope = activeScope.value
        resetMemoryHandleState(true)
        localError.value = '原绑定的本机文件夹已不存在或被移动，请重新绑定。'
        if (scope.userId && scope.sessionId) {
          await removeSessionDirectoryBinding(scope.userId, scope.sessionId)
        }
        return false
      }
      localError.value = (err as { message?: string })?.message || '恢复本机目录授权失败，可重新绑定或使用下载功能。'
      return false
    }
  }

  async function mountLocalDirectory(): Promise<boolean> {
    supported.value = isFileSystemAccessSupported()
    if (!supported.value) {
      localError.value = ''
      return false
    }
    localError.value = ''
    lastSuccessMessage.value = ''
    permissionDenied.value = false
    needsPermissionRestore.value = false

    const picker = (window as unknown as {
      showDirectoryPicker: (opts?: { mode?: 'read' | 'readwrite' }) => Promise<LocalDirectoryHandleLike>
    }).showDirectoryPicker

    try {
      const handle = await picker({ mode: 'readwrite' })
      let canWrite = true
      if (typeof handle.queryPermission === 'function') {
        const perm = await handle.queryPermission({ mode: 'readwrite' })
        if (perm !== 'granted') {
          if (typeof handle.requestPermission === 'function') {
            const req = await handle.requestPermission({ mode: 'readwrite' })
            canWrite = req === 'granted'
          } else {
            canWrite = false
          }
        }
      }
      directoryHandle.value = markRaw(handle)
      directoryName.value = String(handle.name || '已授权目录')
      writable.value = canWrite
      needsPermissionRestore.value = false
      attachedLocalFiles.value = []
      recentLocalFilenames.value = []
      sessionReferencedFilenames.value = []
      pendingWrite.value = null
      await scanTopLevelFiles(handle)
      await persistCurrentHandleIfBound()
      return true
    } catch (err) {
      const errName = (err as { name?: string })?.name
      if (errName === 'AbortError') {
        return false
      }
      localError.value = (err as { message?: string })?.message || '挂载本机学习目录失败，可继续使用工作区下载功能。'
      return false
    }
  }

  async function refreshLocalFiles(): Promise<void> {
    if (!directoryHandle.value) return
    if (needsPermissionRestore.value) {
      await restoreLocalDirectoryPermission()
      return
    }
    localError.value = ''
    try {
      await scanTopLevelFiles(directoryHandle.value)
      lastFocusRescanAt = Date.now()
    } catch (err) {
      localError.value = (err as { message?: string })?.message || '刷新本机目录文件列表失败'
    }
  }

  function unmountLocalDirectory() {
    const scope = activeScope.value
    bindSeq++
    syncComputeSeq++
    resetMemoryHandleState(true)
    if (scope.userId && scope.sessionId) {
      void removeSessionDirectoryBinding(scope.userId, scope.sessionId)
    }
  }

  async function deleteSessionBinding(
    userId: string | number | null | undefined,
    sessionId: string | number | null | undefined,
  ): Promise<void> {
    const normUser = normalizeScopePart(userId)
    const normSession = normalizeScopePart(sessionId)
    if (!normUser || !normSession) return
    await removeSessionDirectoryBinding(normUser, normSession)
    if (activeScope.value.userId === normUser && activeScope.value.sessionId === normSession) {
      resetMemoryHandleState(true)
    }
  }

  async function attachLocalFileToPrompt(
    filename: string,
    currentUploadAttachmentCount = 0,
  ): Promise<AttachedLocalFile | null> {
    localError.value = ''
    const existing = attachedLocalFiles.value.find(item => item.filename === filename)
    if (existing) {
      rememberRecentLocalFile(existing.filename)
      markSessionReferencedFile(existing.filename)
      return existing
    }
    if (attachedLocalFiles.value.length >= MAX_ATTACHED_LOCAL_FILES) {
      localError.value = `单次提问最多引用 ${MAX_ATTACHED_LOCAL_FILES} 个本机学习文件`
      return null
    }
    if (currentUploadAttachmentCount + attachedLocalFiles.value.length >= MAX_COMBINED_CONTEXT_FILES) {
      localError.value = `上传附件与本机引用文件合计不能超过 ${MAX_COMBINED_CONTEXT_FILES} 个`
      return null
    }
    const target = localFiles.value.find(f => f.name === filename)
    if (!target || !isSafeLocalFilename(target.name)) {
      localError.value = '未找到合法的本机文件（仅支持顶层 .md / .mmd / .csv / .txt）'
      return null
    }
    try {
      const fileObj = await target.handle.getFile()
      if (fileObj.size > MAX_LOCAL_FILE_BYTES) {
        localError.value = `文件「${target.name}」超过 256 KB 上限，请拆分后引用`
        return null
      }
      const rawText = await fileObj.text()
      if (!rawText.trim()) {
        localError.value = `文件「${target.name}」正文为空，无法引用`
        return null
      }
      if (rawText.includes('\u0000')) {
        localError.value = `文件「${target.name}」包含二进制控制字符，已被安全策略拦截`
        return null
      }
      const bounded = boundContentForPrompt(rawText)
      const sha256 = await computeContentSha256(bounded.content)
      const attached: AttachedLocalFile = {
        filename: target.name,
        extension: target.extension,
        content: bounded.content,
        sha256,
        sizeBytes: fileObj.size,
        truncated: bounded.truncated,
      }
      attachedLocalFiles.value = [...attachedLocalFiles.value, attached]
      rememberRecentLocalFile(target.name)
      markSessionReferencedFile(target.name)
      return attached
    } catch (err) {
      const errName = (err as { name?: string })?.name
      if (errName === 'NotFoundError') {
        localFiles.value = localFiles.value.filter(f => f.name !== target.name)
        localError.value = `本机文件「${target.name}」已不存在或被移动，已刷新目录列表。`
        return null
      }
      localError.value = (err as { message?: string })?.message || '读取本机文件失败'
      return null
    }
  }

  function detachLocalFile(filename: string) {
    attachedLocalFiles.value = attachedLocalFiles.value.filter(item => item.filename !== filename)
  }

  function clearAttachedLocalFiles() {
    attachedLocalFiles.value = []
  }

  function resolveLocalWriteTarget(
    cleanSourceName: string,
    targetFilename?: string,
  ): {
    targetName: string
    existingEntry?: LocalDirectoryFileEntry
    mode: 'NEW' | 'OVERWRITE'
    matchedReason: LocalWriteMatchReason
  } | null {
    if (targetFilename !== undefined && targetFilename.trim() !== '') {
      const cleanTarget = targetFilename.trim()
      if (!isSafeLocalFilename(cleanTarget)) {
        return null
      }
      const manualExisting = localFiles.value.find(item => item.name === cleanTarget)
      return {
        targetName: manualExisting ? manualExisting.name : cleanTarget,
        existingEntry: manualExisting,
        mode: manualExisting ? 'OVERWRITE' : 'NEW',
        matchedReason: 'MANUAL',
      }
    }

    const exact = localFiles.value.find(item => item.name === cleanSourceName)
    if (exact) {
      return {
        targetName: exact.name,
        existingEntry: exact,
        mode: 'OVERWRITE',
        matchedReason: 'EXACT',
      }
    }

    const sourceExt = extractExtension(cleanSourceName)
    for (const recentName of recentLocalFilenames.value) {
      const recentEntry = localFiles.value.find(
        item => item.name === recentName && !item.oversized && item.extension.toLowerCase() === sourceExt,
      )
      if (recentEntry) {
        return {
          targetName: recentEntry.name,
          existingEntry: recentEntry,
          mode: 'OVERWRITE',
          matchedReason: 'RECENT_REFERENCED',
        }
      }
    }

    const sameExtFiles = localFiles.value.filter(
      item => !item.oversized && item.extension.toLowerCase() === sourceExt,
    )
    if (sameExtFiles.length === 1) {
      return {
        targetName: sameExtFiles[0].name,
        existingEntry: sameExtFiles[0],
        mode: 'OVERWRITE',
        matchedReason: 'UNIQUE_EXTENSION',
      }
    }

    return {
      targetName: cleanSourceName,
      existingEntry: undefined,
      mode: 'NEW',
      matchedReason: 'NEW',
    }
  }

  async function prepareLocalWritePreview(
    filename: string,
    aiContent: string,
    options?: { targetFilename?: string },
  ): Promise<PendingLocalWritePreview | null> {
    localError.value = ''
    lastSuccessMessage.value = ''
    const handle = directoryHandle.value
    if (!handle || needsPermissionRestore.value) {
      localError.value = needsPermissionRestore.value
        ? '请先点击「恢复授权」重新激活本机学习文件夹后再比对写入'
        : '请先绑定本机学习文件夹后再比对写入'
      return null
    }
    const cleanSourceName = String(filename || '').trim()
    if (!isSafeLocalFilename(cleanSourceName)) {
      localError.value = '目标文件名不合规（仅允许 .md / .mmd / .csv / .txt）'
      return null
    }
    const nextContent = String(aiContent || '')
    const byteSize = new TextEncoder().encode(nextContent).byteLength
    if (byteSize > MAX_LOCAL_FILE_BYTES) {
      localError.value = 'AI 产物超出 256 KB 单文件上限，请先下载后手动拆分保存'
      return null
    }
    if (containsDisallowedSecretPattern(nextContent)) {
      localError.value = '文件内容包含受限边界标记，已拦截本机写入'
      return null
    }

    // 预览前先静默刷新一次目录，避免外部删改造成幽灵覆盖
    await refreshLocalFilesSilent()

    let resolved = resolveLocalWriteTarget(cleanSourceName, options?.targetFilename)
    if (!resolved) {
      localError.value = '目标文件名不合规（仅允许 .md / .mmd / .csv / .txt）'
      return null
    }

    let beforeText = ''
    let vanishedOnRead = false
    if (resolved.existingEntry) {
      try {
        const diskFile = await resolved.existingEntry.handle.getFile()
        if (diskFile.size <= MAX_LOCAL_FILE_BYTES) {
          beforeText = await diskFile.text()
        }
      } catch (readErr) {
        const errName = (readErr as { name?: string })?.name
        if (errName === 'NotFoundError') {
          vanishedOnRead = true
        }
        beforeText = ''
      }
    }

    if (vanishedOnRead && resolved.existingEntry) {
      const missingName = resolved.existingEntry.name
      localFiles.value = localFiles.value.filter(item => item.name !== missingName)
      const fallbackTarget = options?.targetFilename && isSafeLocalFilename(options.targetFilename)
        ? options.targetFilename.trim()
        : cleanSourceName
      resolved = {
        targetName: fallbackTarget,
        existingEntry: undefined,
        mode: 'NEW',
        matchedReason: options?.targetFilename ? 'MANUAL' : 'NEW',
      }
    }

    const targetName = resolved.targetName
    const unreferencedOverwriteWarning = Boolean(
      resolved.mode === 'OVERWRITE'
      && beforeText.trim().length > 0
      && !sessionReferencedFilenames.value.includes(targetName),
    )

    const diff = computeUnifiedDiff(beforeText, nextContent, {
      oldLabel: resolved.mode === 'OVERWRITE' ? `本机原版 (${targetName})` : '新建本机文件（空）',
      newLabel: targetName === cleanSourceName
        ? `AI 工作区建议版 (${cleanSourceName})`
        : `AI 工作区建议版 (${cleanSourceName} -> ${targetName})`,
    })

    const preview: PendingLocalWritePreview = {
      filename: targetName,
      directoryName: directoryName.value || handle.name || '已授权目录',
      mode: resolved.mode,
      sourceFilename: cleanSourceName,
      matchedReason: resolved.matchedReason,
      unreferencedOverwriteWarning,
      beforeText,
      afterText: nextContent,
      diff,
      confirming: false,
      error: '',
    }
    pendingWrite.value = preview
    return preview
  }

  async function switchPendingWriteTarget(targetFilename: string): Promise<PendingLocalWritePreview | null> {
    const draft = pendingWrite.value
    if (!draft || draft.confirming) return null
    const sourceName = draft.sourceFilename || draft.filename
    return prepareLocalWritePreview(sourceName, draft.afterText, { targetFilename })
  }

  function cancelPendingWrite() {
    pendingWrite.value = null
  }

  async function confirmWriteToLocalDirectory(): Promise<boolean> {
    const draft = pendingWrite.value
    const handle = directoryHandle.value
    if (!draft || !handle || draft.confirming || needsPermissionRestore.value) return false
    if (!isSafeLocalFilename(draft.filename)) {
      pendingWrite.value = { ...draft, error: '目标文件名不合法，已中止写入' }
      return false
    }
    if (containsDisallowedSecretPattern(draft.afterText)) {
      pendingWrite.value = { ...draft, error: '内容未通过写盘安全校验，已中止写入' }
      return false
    }
    const byteSize = new TextEncoder().encode(draft.afterText).byteLength
    if (byteSize > MAX_LOCAL_FILE_BYTES) {
      pendingWrite.value = { ...draft, error: '内容超出 256 KB 上限，已中止写入' }
      return false
    }

    pendingWrite.value = { ...draft, confirming: true, error: '' }
    try {
      let granted = true
      if (typeof handle.queryPermission === 'function') {
        const cur = await handle.queryPermission({ mode: 'readwrite' })
        if (cur !== 'granted') {
          granted = typeof handle.requestPermission === 'function'
            ? (await handle.requestPermission({ mode: 'readwrite' })) === 'granted'
            : false
        }
      }
      if (!granted) {
        writable.value = false
        permissionDenied.value = true
        pendingWrite.value = {
          ...draft,
          confirming: false,
          error: '本机目录读写权限已被撤销，已保留差异草稿，请改用「下载文件」保存。',
        }
        return false
      }

      let fileHandle: LocalFileHandleLike
      try {
        fileHandle = await handle.getFileHandle(draft.filename, { create: draft.mode === 'NEW' })
      } catch (openErr) {
        const errName = (openErr as { name?: string })?.name
        if (draft.mode === 'OVERWRITE' && errName === 'NotFoundError') {
          localFiles.value = localFiles.value.filter(item => item.name !== draft.filename)
          pendingWrite.value = {
            ...draft,
            confirming: false,
            error: '本机原文件已不存在或被移动，请刷新本机目录后重新选择写入目标。',
          }
          return false
        }
        throw openErr
      }
      if (typeof fileHandle.createWritable !== 'function') {
        pendingWrite.value = {
          ...draft,
          confirming: false,
          error: '当前浏览器不支持直接写入本机文件流，请改用「下载文件」。',
        }
        return false
      }
      const stream = await fileHandle.createWritable()
      await stream.write(draft.afterText)
      await stream.close()

      writable.value = true
      permissionDenied.value = false
      rememberRecentLocalFile(draft.filename)
      lastSuccessMessage.value = `${draft.mode === 'NEW' ? '已新建并写入' : '已覆盖写入'}本机文件「${draft.filename}」`
      pendingWrite.value = null
      await scanTopLevelFiles(handle)
      return true
    } catch (err) {
      pendingWrite.value = {
        ...draft,
        confirming: false,
        error: (err as { message?: string })?.message || '写入本机文件失败，请改用「下载文件」',
      }
      return false
    }
  }

  async function computeWorkspaceSyncStatuses(
    workspaceFiles: Array<{ filename: string; content: string }>,
  ): Promise<Record<string, WorkspaceLocalSyncStatus>> {
    const seq = ++syncComputeSeq
    if (!isMounted.value || !directoryHandle.value || !workspaceFiles.length) {
      return {}
    }
    const result: Record<string, WorkspaceLocalSyncStatus> = {}
    const diskTextCache = new Map<string, string | null>()

    for (const item of workspaceFiles) {
      const cleanName = String(item?.filename || '').trim()
      if (!cleanName || !isSafeLocalFilename(cleanName)) continue
      const resolved = resolveLocalWriteTarget(cleanName)
      if (!resolved || resolved.mode === 'NEW' || !resolved.existingEntry) {
        result[cleanName] = { status: 'WORKSPACE_ONLY' }
        continue
      }
      const targetName = resolved.targetName
      let diskText = diskTextCache.get(targetName)
      if (diskText === undefined) {
        try {
          const diskFile = await resolved.existingEntry.handle.getFile()
          diskText = diskFile.size <= MAX_LOCAL_FILE_BYTES ? await diskFile.text() : null
        } catch {
          diskText = null
        }
        diskTextCache.set(targetName, diskText)
      }
      if (seq !== syncComputeSeq) return {}
      if (diskText === null) {
        result[cleanName] = { status: 'WORKSPACE_ONLY' }
      } else {
        const normalizedDisk = diskText.replace(/\r\n/g, '\n')
        const normalizedWs = String(item.content || '').replace(/\r\n/g, '\n')
        result[cleanName] = {
          status: normalizedDisk === normalizedWs ? 'SYNCED' : 'OUTDATED',
          localFilename: targetName,
        }
      }
    }
    return result
  }

  const onSessionChanged = () => {
    resetAll()
  }
  const onFocusOrVisible = () => {
    if (typeof document !== 'undefined' && document.hidden) return
    if (!isMounted.value || pendingWrite.value?.confirming) return
    const now = Date.now()
    if (now - lastFocusRescanAt < FOCUS_RESCAN_MIN_INTERVAL_MS) return
    lastFocusRescanAt = now
    void refreshLocalFilesSilent()
  }

  if (typeof window !== 'undefined') {
    window.addEventListener('session:changed', onSessionChanged)
    window.addEventListener('focus', onFocusOrVisible)
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', onFocusOrVisible)
    }
    onScopeDispose(() => {
      window.removeEventListener('session:changed', onSessionChanged)
      window.removeEventListener('focus', onFocusOrVisible)
      if (typeof document !== 'undefined') {
        document.removeEventListener('visibilitychange', onFocusOrVisible)
      }
    })
  }

  return {
    supported,
    status,
    isMounted,
    directoryName,
    writable,
    needsPermissionRestore,
    scanning,
    localFiles,
    attachedLocalFiles,
    recentLocalFilenames,
    sessionReferencedFilenames,
    pendingWrite,
    localError,
    lastSuccessMessage,
    bindSessionScope,
    promoteDraftBindingToSession,
    restoreLocalDirectoryPermission,
    mountLocalDirectory,
    refreshLocalFiles,
    refreshLocalFilesSilent,
    unmountLocalDirectory,
    deleteSessionBinding,
    attachLocalFileToPrompt,
    detachLocalFile,
    clearAttachedLocalFiles,
    clearRecentLocalFiles,
    prepareLocalWritePreview,
    switchPendingWriteTarget,
    cancelPendingWrite,
    confirmWriteToLocalDirectory,
    computeWorkspaceSyncStatuses,
    resetAll,
  }
}
