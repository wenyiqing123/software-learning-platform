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

export interface PendingLocalWritePreview {
  filename: string
  directoryName: string
  mode: 'NEW' | 'OVERWRITE'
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

  function resetAll() {
    supported.value = isFileSystemAccessSupported()
    directoryHandle.value = null
    directoryName.value = ''
    writable.value = false
    permissionDenied.value = false
    scanning.value = false
    localFiles.value = []
    attachedLocalFiles.value = []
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

  async function prepareLocalWritePreview(filename: string, aiContent: string): Promise<PendingLocalWritePreview | null> {
    localError.value = ''
    lastSuccessMessage.value = ''
    const handle = directoryHandle.value
    if (!handle) {
      localError.value = '请先绑定本机学习文件夹后再比对写入'
      return null
    }
    const cleanName = String(filename || '').trim()
    if (!isSafeLocalFilename(cleanName)) {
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

    const existing = localFiles.value.find(item => item.name === cleanName)
    let beforeText = ''
    let mode: 'NEW' | 'OVERWRITE' = 'NEW'
    if (existing) {
      mode = 'OVERWRITE'
      try {
        const diskFile = await existing.handle.getFile()
        if (diskFile.size <= MAX_LOCAL_FILE_BYTES) {
          beforeText = await diskFile.text()
        }
      } catch {
        beforeText = ''
      }
    }

    const diff = computeUnifiedDiff(beforeText, nextContent, {
      oldLabel: mode === 'OVERWRITE' ? `本机原版 (${cleanName})` : '新建本机文件（空）',
      newLabel: `AI 工作区建议版 (${cleanName})`,
    })

    const preview: PendingLocalWritePreview = {
      filename: cleanName,
      directoryName: directoryName.value || handle.name || '已授权目录',
      mode,
      beforeText,
      afterText: nextContent,
      diff,
      confirming: false,
      error: '',
    }
    pendingWrite.value = preview
    return preview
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

      const fileHandle = await handle.getFileHandle(draft.filename, { create: true })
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
    pendingWrite,
    localError,
    lastSuccessMessage,
    mountLocalDirectory,
    refreshLocalFiles,
    unmountLocalDirectory,
    attachLocalFileToPrompt,
    detachLocalFile,
    clearAttachedLocalFiles,
    prepareLocalWritePreview,
    cancelPendingWrite,
    confirmWriteToLocalDirectory,
    resetAll,
  }
}
