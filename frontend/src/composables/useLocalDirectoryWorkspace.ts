import { computed, markRaw, onScopeDispose, ref, shallowRef } from 'vue'
import type { LocalFileContextPayload } from '../api/types'
import { computeContentSha256, computeUnifiedDiff, containsDisallowedSecretPattern, type LocalDiffResult } from '../domain/localDiff'

export const ALLOWED_LOCAL_EXTENSIONS = ['.md', '.mmd', '.csv', '.txt'] as const
export const MAX_LOCAL_FILE_BYTES = 262_144
export const MAX_LOCAL_PROMPT_CHARS = 14_500
export const MAX_ATTACHED_LOCAL_FILES = 3
export const MAX_COMBINED_CONTEXT_FILES = 5
export const SAFE_LOCAL_FILENAME_RE = /^[\u4e00-\u9fa5A-Za-z0-9][\u4e00-\u9fa5A-Za-z0-9._-]{0,79}\.(md|mmd|csv|txt)$/i

export type LocalDirectoryStatus =
  | 'UNSUPPORTED'
  | 'READY_UNMOUNTED'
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
  beforeText: string
  afterText: string
  diff: LocalDiffResult
  confirming: boolean
  error: string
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
  const scanning = ref(false)
  const localFiles = shallowRef<LocalDirectoryFileEntry[]>([])
  const attachedLocalFiles = ref<AttachedLocalFile[]>([])
  const recentLocalFilenames = ref<string[]>([])
  const pendingWrite = ref<PendingLocalWritePreview | null>(null)
  const localError = ref('')
  const lastSuccessMessage = ref('')

  const status = computed<LocalDirectoryStatus>(() => {
    if (!supported.value) return 'UNSUPPORTED'
    if (!directoryHandle.value) return 'READY_UNMOUNTED'
    if (permissionDenied.value) return 'PERMISSION_DENIED'
    if (pendingWrite.value?.confirming) return 'WRITING_LOCAL'
    if (pendingWrite.value) return 'DIFF_REVIEW_PENDING'
    return writable.value ? 'MOUNTED_RW' : 'MOUNTED_RO'
  })

  const isMounted = computed(() => Boolean(directoryHandle.value))

  function rememberRecentLocalFile(filename: string) {
    const clean = String(filename || '').trim()
    if (!clean || !isSafeLocalFilename(clean)) return
    recentLocalFilenames.value = [clean, ...recentLocalFilenames.value.filter(name => name !== clean)].slice(0, 8)
  }

  function clearRecentLocalFiles() {
    recentLocalFilenames.value = []
  }

  function resetAll() {
    supported.value = isFileSystemAccessSupported()
    directoryHandle.value = null
    directoryName.value = ''
    writable.value = false
    permissionDenied.value = false
    scanning.value = false
    localFiles.value = []
    attachedLocalFiles.value = []
    recentLocalFilenames.value = []
    pendingWrite.value = null
    localError.value = ''
    lastSuccessMessage.value = ''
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

  async function mountLocalDirectory(): Promise<boolean> {
    supported.value = isFileSystemAccessSupported()
    if (!supported.value) {
      localError.value = ''
      return false
    }
    localError.value = ''
    lastSuccessMessage.value = ''
    permissionDenied.value = false

    const picker = (window as unknown as {
      showDirectoryPicker: (opts?: { mode?: 'read' | 'readwrite' }) => Promise<LocalDirectoryHandleLike>
    }).showDirectoryPicker

    try {
      let handle = await picker({ mode: 'readwrite' })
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
      attachedLocalFiles.value = []
      recentLocalFilenames.value = []
      pendingWrite.value = null
      await scanTopLevelFiles(handle)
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
    localError.value = ''
    try {
      await scanTopLevelFiles(directoryHandle.value)
    } catch (err) {
      localError.value = (err as { message?: string })?.message || '刷新本机目录文件列表失败'
    }
  }

  function unmountLocalDirectory() {
    resetAll()
  }

  async function attachLocalFileToPrompt(
    filename: string,
    currentUploadAttachmentCount = 0,
  ): Promise<AttachedLocalFile | null> {
    localError.value = ''
    const existing = attachedLocalFiles.value.find(item => item.filename === filename)
    if (existing) {
      rememberRecentLocalFile(existing.filename)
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
      return attached
    } catch (err) {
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
    if (!handle) {
      localError.value = '请先绑定本机学习文件夹后再比对写入'
      return null
    }
    const cleanSourceName = String(filename || '').trim()
    if (!isSafeLocalFilename(cleanSourceName)) {
      localError.value = '目标文件名不合规（仅允许 .md / .mmd / .csv / .txt）'
      return null
    }
    const resolved = resolveLocalWriteTarget(cleanSourceName, options?.targetFilename)
    if (!resolved) {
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

    const targetName = resolved.targetName
    let beforeText = ''
    if (resolved.existingEntry) {
      try {
        const diskFile = await resolved.existingEntry.handle.getFile()
        if (diskFile.size <= MAX_LOCAL_FILE_BYTES) {
          beforeText = await diskFile.text()
        }
      } catch {
        beforeText = ''
      }
    }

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
    if (!draft || !handle || draft.confirming) return false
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

  const onSessionChanged = () => {
    resetAll()
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('session:changed', onSessionChanged)
    onScopeDispose(() => {
      window.removeEventListener('session:changed', onSessionChanged)
    })
  }

  return {
    supported,
    status,
    isMounted,
    directoryName,
    writable,
    scanning,
    localFiles,
    attachedLocalFiles,
    recentLocalFilenames,
    pendingWrite,
    localError,
    lastSuccessMessage,
    mountLocalDirectory,
    refreshLocalFiles,
    unmountLocalDirectory,
    attachLocalFileToPrompt,
    detachLocalFile,
    clearAttachedLocalFiles,
    clearRecentLocalFiles,
    prepareLocalWritePreview,
    switchPendingWriteTarget,
    cancelPendingWrite,
    confirmWriteToLocalDirectory,
    resetAll,
  }
}
