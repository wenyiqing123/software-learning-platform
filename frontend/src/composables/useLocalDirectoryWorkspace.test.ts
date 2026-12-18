import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope, type EffectScope } from 'vue'
import {
  isFileSystemAccessSupported,
  isSafeLocalFilename,
  MAX_ATTACHED_LOCAL_FILES,
  MAX_LOCAL_FILE_BYTES,
  MAX_LOCAL_PROMPT_CHARS,
  useLocalDirectoryWorkspace,
  type LocalDirectoryHandleLike,
  type LocalFileHandleLike,
} from './useLocalDirectoryWorkspace'

function createFakeFileHandle(
  name: string,
  content: string | { size: number; text: string },
  opts?: { writable?: boolean; lastModified?: number },
): LocalFileHandleLike & { writtenChunks: string[]; closed: boolean } {
  const writtenChunks: string[] = []
  let currentContent = typeof content === 'string' ? content : content.text
  const forcedSize = typeof content === 'object' ? content.size : undefined
  const lastModified = opts?.lastModified ?? Date.now()
  const handle: LocalFileHandleLike & { writtenChunks: string[]; closed: boolean } = {
    kind: 'file',
    name,
    writtenChunks,
    closed: false,
    async getFile() {
      const textValue = currentContent
      const byteSize = forcedSize ?? new TextEncoder().encode(textValue).byteLength
      return {
        name,
        size: byteSize,
        lastModified,
        async text() {
          return textValue
        },
      } as unknown as File
    },
    ...(opts?.writable === false
      ? {}
      : {
          async createWritable() {
            return {
              async write(data: string | Blob | ArrayBuffer | ArrayBufferView) {
                const text = typeof data === 'string' ? data : ''
                writtenChunks.push(text)
                currentContent = text
              },
              async close() {
                handle.closed = true
              },
            }
          },
        }),
  }
  return handle
}

function createFakeDirectoryHandle(
  name: string,
  initialEntries: Array<{ kind: string; name: string; handle?: LocalFileHandleLike }>,
  opts?: {
    queryPerm?: 'granted' | 'denied' | 'prompt'
    requestPerm?: 'granted' | 'denied' | 'prompt'
    onGetFileHandle?: (name: string) => void
  },
): LocalDirectoryHandleLike & { fileMap: Map<string, LocalFileHandleLike & { writtenChunks?: string[]; closed?: boolean }> } {
  const fileMap = new Map<string, LocalFileHandleLike & { writtenChunks?: string[]; closed?: boolean }>()
  for (const item of initialEntries) {
    if (item.kind === 'file' && item.handle) {
      fileMap.set(item.name, item.handle)
    }
  }
  let currentQueryPerm = opts?.queryPerm ?? 'granted'
  const currentReqPerm = opts?.requestPerm ?? 'granted'

  return {
    kind: 'directory',
    name,
    fileMap,
    async *entries() {
      for (const item of initialEntries) {
        if (item.kind === 'file' && item.handle) {
          yield [item.name, item.handle] as [string, LocalFileHandleLike]
        } else {
          yield [item.name, { kind: item.kind, name: item.name }] as [string, { kind: string; name: string }]
        }
      }
      for (const [fName, handle] of fileMap.entries()) {
        if (!initialEntries.some(e => e.name === fName)) {
          yield [fName, handle] as [string, LocalFileHandleLike]
        }
      }
    },
    async getFileHandle(fileName: string, options?: { create?: boolean }) {
      opts?.onGetFileHandle?.(fileName)
      const existing = fileMap.get(fileName)
      if (existing) return existing
      if (options?.create) {
        const created = createFakeFileHandle(fileName, '')
        fileMap.set(fileName, created)
        return created
      }
      throw new DOMException('NotFoundError', 'NotFoundError')
    },
    async queryPermission() {
      return currentQueryPerm
    },
    async requestPermission() {
      currentQueryPerm = currentReqPerm
      return currentReqPerm
    },
  }
}

describe('useLocalDirectoryWorkspace', () => {
  let scope: EffectScope | null = null
  const origDescriptor = Object.getOwnPropertyDescriptor(window, 'showDirectoryPicker')

  beforeEach(() => {
    delete (window as unknown as { showDirectoryPicker?: unknown }).showDirectoryPicker
  })

  afterEach(() => {
    scope?.stop()
    scope = null
    if (origDescriptor) {
      Object.defineProperty(window, 'showDirectoryPicker', origDescriptor)
    } else {
      delete (window as unknown as { showDirectoryPicker?: unknown }).showDirectoryPicker
    }
    vi.restoreAllMocks()
  })

  function initWorkspace() {
    let api!: ReturnType<typeof useLocalDirectoryWorkspace>
    scope = effectScope()
    scope.run(() => {
      api = useLocalDirectoryWorkspace()
    })
    return api
  }

  it('validates safe filenames and rejects traversal, dotfiles, and disallowed extensions', () => {
    expect(isSafeLocalFilename('软件工程笔记.md')).toBe(true)
    expect(isSafeLocalFilename('类图-v1.mmd')).toBe(true)
    expect(isSafeLocalFilename('错题清单.csv')).toBe(true)
    expect(isSafeLocalFilename('readme.txt')).toBe(true)
    expect(isSafeLocalFilename('../secret.md')).toBe(false)
    expect(isSafeLocalFilename('sub/file.md')).toBe(false)
    expect(isSafeLocalFilename('sub\\file.md')).toBe(false)
    expect(isSafeLocalFilename('.env')).toBe(false)
    expect(isSafeLocalFilename('.env.local')).toBe(false)
    expect(isSafeLocalFilename('script.exe')).toBe(false)
    expect(isSafeLocalFilename('payload\u0000.md')).toBe(false)
  })

  it('degrades silently to UNSUPPORTED when showDirectoryPicker is unavailable', async () => {
    expect(isFileSystemAccessSupported()).toBe(false)
    const ws = initWorkspace()
    expect(ws.status.value).toBe('UNSUPPORTED')
    const ok = await ws.mountLocalDirectory()
    expect(ok).toBe(false)
    expect(ws.localError.value).toBe('')
  })

  it('mounts directory, filters non-whitelist/subdirectories, and respects read-only downgrade', async () => {
    const validMd = createFakeFileHandle('notes.md', '# 第一章\n需求分析基础')
    const validCsv = createFakeFileHandle('review.csv', '题号,知识点\n1,需求分析')
    const badExe = createFakeFileHandle('hack.sh', 'echo 1')
    const dotEnv = createFakeFileHandle('.env.local', 'SECRET=1')
    const hugeTxt = createFakeFileHandle('huge.txt', { size: MAX_LOCAL_FILE_BYTES + 10, text: 'oversized' })

    const fakeDir = createFakeDirectoryHandle(
      '软工复习文件夹',
      [
        { kind: 'file', name: 'notes.md', handle: validMd },
        { kind: 'file', name: 'review.csv', handle: validCsv },
        { kind: 'file', name: 'hack.sh', handle: badExe },
        { kind: 'file', name: '.env.local', handle: dotEnv },
        { kind: 'file', name: 'huge.txt', handle: hugeTxt },
        { kind: 'directory', name: '.git' },
      ],
      { queryPerm: 'prompt', requestPerm: 'denied' },
    )
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    expect(ws.supported.value).toBe(true)
    expect(ws.status.value).toBe('READY_UNMOUNTED')

    const mounted = await ws.mountLocalDirectory()
    expect(mounted).toBe(true)
    expect(ws.status.value).toBe('MOUNTED_RO')
    expect(ws.directoryName.value).toBe('软工复习文件夹')
    expect(ws.localFiles.value.map(f => f.name).sort()).toEqual(['huge.txt', 'notes.md', 'review.csv'])
    expect(ws.localFiles.value.find(f => f.name === 'huge.txt')?.oversized).toBe(true)

    const errRes = await ws.attachLocalFileToPrompt('huge.txt')
    expect(errRes).toBeNull()
    expect(ws.localError.value).toContain('256 KB')
  })

  it('truncates long attached local files to 14,500 chars and enforces attachment limits', async () => {
    const f1 = createFakeFileHandle('a.md', 'A'.repeat(MAX_LOCAL_PROMPT_CHARS + 500))
    const f2 = createFakeFileHandle('b.md', 'content B')
    const f3 = createFakeFileHandle('c.mmd', 'graph TD; A-->B;')
    const f4 = createFakeFileHandle('d.txt', 'content D')
    const fakeDir = createFakeDirectoryHandle('Notes', [
      { kind: 'file', name: 'a.md', handle: f1 },
      { kind: 'file', name: 'b.md', handle: f2 },
      { kind: 'file', name: 'c.mmd', handle: f3 },
      { kind: 'file', name: 'd.txt', handle: f4 },
    ])
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    await ws.mountLocalDirectory()

    const attachedA = await ws.attachLocalFileToPrompt('a.md')
    expect(attachedA).not.toBeNull()
    expect(attachedA!.truncated).toBe(true)
    expect(attachedA!.content.length).toBeLessThanOrEqual(MAX_LOCAL_PROMPT_CHARS)
    expect(attachedA!.sha256).toBeTruthy()

    await ws.attachLocalFileToPrompt('b.md')
    await ws.attachLocalFileToPrompt('c.mmd')
    expect(ws.attachedLocalFiles.value.length).toBe(MAX_ATTACHED_LOCAL_FILES)

    const fourth = await ws.attachLocalFileToPrompt('d.txt')
    expect(fourth).toBeNull()
    expect(ws.localError.value).toContain(`最多引用 ${MAX_ATTACHED_LOCAL_FILES}`)

    // 也验证上传附件 + 本机附件总和 <= 5 限制
    ws.clearAttachedLocalFiles()
    await ws.attachLocalFileToPrompt('b.md', 4)
    const blockedByCombined = await ws.attachLocalFileToPrompt('c.mmd', 4)
    expect(blockedByCombined).toBeNull()
    expect(ws.localError.value).toContain('不能超过 5 个')
  })

  it('requires explicit HITL diff review before writing to local directory and prevents writes before confirm', async () => {
    const existingHandle = createFakeFileHandle('notes.md', '# 原笔记\n旧内容')
    const getFileHandleSpy = vi.fn()
    const fakeDir = createFakeDirectoryHandle(
      'MyNotes',
      [{ kind: 'file', name: 'notes.md', handle: existingHandle }],
      { onGetFileHandle: getFileHandleSpy },
    )
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    await ws.mountLocalDirectory()

    // 第一步：预览 Diff —— 绝对不能触发磁盘写操作
    const preview = await ws.prepareLocalWritePreview('notes.md', '# 原笔记\n补充的黑盒测试要点')
    expect(preview).not.toBeNull()
    expect(preview!.mode).toBe('OVERWRITE')
    expect(preview!.diff.changed).toBe(true)
    expect(ws.status.value).toBe('DIFF_REVIEW_PENDING')
    expect(existingHandle.writtenChunks).toEqual([])
    expect(getFileHandleSpy).not.toHaveBeenCalled()

    // 第二步：人工确认后才落盘
    const ok = await ws.confirmWriteToLocalDirectory()
    expect(ok).toBe(true)
    expect(getFileHandleSpy).toHaveBeenCalledWith('notes.md')
    expect(existingHandle.writtenChunks).toEqual(['# 原笔记\n补充的黑盒测试要点'])
    expect(existingHandle.closed).toBe(true)
    expect(ws.pendingWrite.value).toBeNull()
    expect(ws.lastSuccessMessage.value).toContain('notes.md')

    // 第三步：新建文件预览与写盘
    const newPreview = await ws.prepareLocalWritePreview('diagram.mmd', 'flowchart TD\nA-->B')
    expect(newPreview!.mode).toBe('NEW')
    const okNew = await ws.confirmWriteToLocalDirectory()
    expect(okNew).toBe(true)
    const createdHandle = fakeDir.fileMap.get('diagram.mmd')
    expect(createdHandle?.writtenChunks).toEqual(['flowchart TD\nA-->B'])
  })

  it('blocks secret markers in HITL preview and clears all handles on session:changed', async () => {
    const existingHandle = createFakeFileHandle('notes.md', '# 原内容')
    const fakeDir = createFakeDirectoryHandle('MyNotes', [
      { kind: 'file', name: 'notes.md', handle: existingHandle },
    ])
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    await ws.mountLocalDirectory()
    await ws.attachLocalFileToPrompt('notes.md')

    const restrictedMarker = ['GROUNDED', '_ANSWER_', 'V', '3'].join('')
    const blockedPreview = await ws.prepareLocalWritePreview('notes.md', `恶意尝试写入 ${restrictedMarker}`)
    expect(blockedPreview).toBeNull()
    expect(ws.localError.value).toContain('已拦截本机写入')

    // 切号/登出事件必须立刻销毁内存句柄与附件上下文
    window.dispatchEvent(new CustomEvent('session:changed'))
    expect(ws.isMounted.value).toBe(false)
    expect(ws.directoryName.value).toBe('')
    expect(ws.localFiles.value).toEqual([])
    expect(ws.attachedLocalFiles.value).toEqual([])
    expect(ws.pendingWrite.value).toBeNull()
  })

  it('ignores AbortError silently when user cancels directory picker', async () => {
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi
      .fn()
      .mockRejectedValue(new DOMException('The user aborted a request.', 'AbortError'))

    const ws = initWorkspace()
    const ok = await ws.mountLocalDirectory()
    expect(ok).toBe(false)
    expect(ws.isMounted.value).toBe(false)
    expect(ws.localError.value).toBe('')
  })

  it('auto-matches unique same-extension local file for overwrite instead of creating a duplicate file', async () => {
    const existingTxt = createFakeFileHandle('test.txt', '123')
    const existingMd = createFakeFileHandle('讲义.md', '# 原始讲义')
    const fakeDir = createFakeDirectoryHandle('学习目录', [
      { kind: 'file', name: 'test.txt', handle: existingTxt },
      { kind: 'file', name: '讲义.md', handle: existingMd },
    ])
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    await ws.mountLocalDirectory()

    // 未点引用到提问，服务端按主题生成 mysql的存储引擎学习笔记.txt -> 自动命中目录内唯一 .txt 文件 test.txt
    const preview = await ws.prepareLocalWritePreview('mysql的存储引擎学习笔记.txt', 'InnoDB 与 MyISAM 存储引擎对比')
    expect(preview).not.toBeNull()
    expect(preview!.filename).toBe('test.txt')
    expect(preview!.sourceFilename).toBe('mysql的存储引擎学习笔记.txt')
    expect(preview!.mode).toBe('OVERWRITE')
    expect(preview!.matchedReason).toBe('UNIQUE_EXTENSION')
    expect(preview!.beforeText).toBe('123')

    const ok = await ws.confirmWriteToLocalDirectory()
    expect(ok).toBe(true)
    expect(existingTxt.writtenChunks).toEqual(['InnoDB 与 MyISAM 存储引擎对比'])
    expect(fakeDir.fileMap.has('mysql的存储引擎学习笔记.txt')).toBe(false)
    expect([...fakeDir.fileMap.keys()].sort()).toEqual(['test.txt', '讲义.md'])

    // 不同后缀（如 .mmd）不会误覆盖已有 .txt 或 .md，仍保持新建
    const mmdPreview = await ws.prepareLocalWritePreview('系统架构图.mmd', 'flowchart TD\nA-->B')
    expect(mmdPreview!.filename).toBe('系统架构图.mmd')
    expect(mmdPreview!.mode).toBe('NEW')
    expect(mmdPreview!.matchedReason).toBe('NEW')
  })

  it('supports manual target switching, recent-referenced matching across turns, and clears recent history per session', async () => {
    const testTxt = createFakeFileHandle('test.txt', 'old test content')
    const otherTxt = createFakeFileHandle('other.txt', 'other content')
    const fakeDir = createFakeDirectoryHandle('Notes', [
      { kind: 'file', name: 'test.txt', handle: testTxt },
      { kind: 'file', name: 'other.txt', handle: otherTxt },
    ])
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    await ws.mountLocalDirectory()

    // 目录内有多个 .txt 且尚未引用过时默认 NEW，支持手动切换目标到 test.txt（仅重算 Diff 不写盘）
    const initial = await ws.prepareLocalWritePreview('mysql的存储引擎学习笔记.txt', 'new engine notes')
    expect(initial!.mode).toBe('NEW')
    expect(initial!.filename).toBe('mysql的存储引擎学习笔记.txt')

    const switched = await ws.switchPendingWriteTarget('test.txt')
    expect(switched!.mode).toBe('OVERWRITE')
    expect(switched!.filename).toBe('test.txt')
    expect(switched!.matchedReason).toBe('MANUAL')
    expect(switched!.beforeText).toBe('old test content')
    expect(testTxt.writtenChunks).toEqual([])

    const confirmed = await ws.confirmWriteToLocalDirectory()
    expect(confirmed).toBe(true)
    expect(testTxt.writtenChunks).toEqual(['new engine notes'])
    expect(fakeDir.fileMap.has('mysql的存储引擎学习笔记.txt')).toBe(false)

    // 引用过 other.txt 后即使清空当前提问附件栏，同会话后续同步仍优先匹配最近引用的 other.txt
    await ws.attachLocalFileToPrompt('other.txt')
    ws.clearAttachedLocalFiles()
    const recentMatched = await ws.prepareLocalWritePreview('复习笔记.txt', 'updated other')
    expect(recentMatched!.filename).toBe('other.txt')
    expect(recentMatched!.mode).toBe('OVERWRITE')
    expect(recentMatched!.matchedReason).toBe('RECENT_REFERENCED')

    // 切换会话清空最近记忆后不再自动绑定到 other.txt
    ws.cancelPendingWrite()
    ws.clearRecentLocalFiles()
    const afterReset = await ws.prepareLocalWritePreview('复习笔记.txt', 'updated other')
    expect(afterReset!.mode).toBe('NEW')
    expect(afterReset!.filename).toBe('复习笔记.txt')
  })

  it('refuses silently creating a new file in OVERWRITE mode if original file was deleted externally', async () => {
    const vanished = createFakeFileHandle('test.txt', 'old')
    const fakeDir = createFakeDirectoryHandle('Notes', [
      { kind: 'file', name: 'test.txt', handle: vanished },
    ])
    ;(window as unknown as { showDirectoryPicker: unknown }).showDirectoryPicker = vi.fn().mockResolvedValue(fakeDir)

    const ws = initWorkspace()
    await ws.mountLocalDirectory()

    const preview = await ws.prepareLocalWritePreview('mysql的存储引擎学习笔记.txt', 'updated')
    expect(preview!.mode).toBe('OVERWRITE')
    expect(preview!.filename).toBe('test.txt')

    // 模拟硬盘原文件在审核期间被外部删除
    fakeDir.fileMap.delete('test.txt')

    const ok = await ws.confirmWriteToLocalDirectory()
    expect(ok).toBe(false)
    expect(fakeDir.fileMap.has('test.txt')).toBe(false)
    expect(ws.pendingWrite.value?.error).toContain('不存在或被移动')
  })
})

function installFakeIndexedDb() {
  const storeMap = new Map<string, unknown>()
  const makeReq = <T>(exec: () => T) => {
    const req: {
      result?: T
      error?: unknown
      onsuccess: ((ev: Event) => void) | null
      onerror: ((ev: Event) => void) | null
      onupgradeneeded: ((ev: Event) => void) | null
      onblocked: ((ev: Event) => void) | null
    } = {
      onsuccess: null,
      onerror: null,
      onupgradeneeded: null,
      onblocked: null,
    }
    queueMicrotask(() => {
      try {
        req.result = exec()
        req.onsuccess?.(new Event('success'))
      } catch (err) {
        req.error = err
        req.onerror?.(new Event('error'))
      }
    })
    return req
  }

  const factory = {
    open() {
      const openReq: {
        result?: IDBDatabase
        onsuccess: ((ev: Event) => void) | null
        onerror: ((ev: Event) => void) | null
        onupgradeneeded: ((ev: Event) => void) | null
        onblocked: ((ev: Event) => void) | null
      } = {
        onsuccess: null,
        onerror: null,
        onupgradeneeded: null,
        onblocked: null,
      }
      const db = {
        objectStoreNames: { contains: () => true },
        createObjectStore: () => ({}),
        close: () => {},
        transaction() {
          const tx = {
            oncomplete: null as ((ev: Event) => void) | null,
            onerror: null as ((ev: Event) => void) | null,
            onabort: null as ((ev: Event) => void) | null,
            objectStore() {
              return {
                get: (key: string) => makeReq(() => storeMap.get(key)),
                getAll: () => makeReq(() => [...storeMap.values()]),
                put: (val: { bindingKey: string }) =>
                  makeReq(() => {
                    storeMap.set(val.bindingKey, val)
                    return val.bindingKey
                  }),
                delete: (key: string) =>
                  makeReq(() => {
                    storeMap.delete(key)
                    return undefined
                  }),
                clear: () =>
                  makeReq(() => {
                    storeMap.clear()
                    return undefined
                  }),
              }
            },
          }
          queueMicrotask(() => {
            tx.oncomplete?.(new Event('complete'))
          })
          return tx
        },
      } as unknown as IDBDatabase
      queueMicrotask(() => {
        openReq.result = db
        openReq.onupgradeneeded?.(new Event('upgradeneeded'))
        openReq.onsuccess?.(new Event('success'))
      })
      return openReq as unknown as IDBOpenDBRequest
    },
  } as unknown as IDBFactory

  return { factory, storeMap }
}

function createPersistFakeDirectory(
  name: string,
  initialFiles: Record<string, string>,
  opts?: {
    queryPerm?: 'granted' | 'prompt' | 'denied'
    requestPerm?: 'granted' | 'prompt' | 'denied'
  },
) {
  let currentPerm: 'granted' | 'prompt' | 'denied' = opts?.queryPerm ?? 'granted'
  const fileMap = new Map<string, LocalFileHandleLike>()
  for (const [fname, content] of Object.entries(initialFiles)) {
    fileMap.set(fname, createFakeFileHandle(fname, content))
  }

  const handle: LocalDirectoryHandleLike & {
    fileMap: Map<string, LocalFileHandleLike>
    setPermissionState: (perm: 'granted' | 'prompt' | 'denied') => void
  } = {
    kind: 'directory',
    name,
    fileMap,
    setPermissionState(perm) {
      currentPerm = perm
    },
    async *entries() {
      for (const [fname, fhandle] of fileMap.entries()) {
        yield [fname, fhandle] as [string, LocalFileHandleLike]
      }
    },
    async getFileHandle(fileName: string, options?: { create?: boolean }) {
      const existing = fileMap.get(fileName)
      if (existing) return existing
      if (options?.create) {
        const created = createFakeFileHandle(fileName, '')
        fileMap.set(fileName, created)
        return created
      }
      throw new DOMException('NotFoundError', 'NotFoundError')
    },
    queryPermission: vi.fn(async () => currentPerm),
    requestPermission: vi.fn(async () => {
      const next = opts?.requestPerm ?? 'granted'
      if (next === 'granted') currentPerm = 'granted'
      return next
    }),
  }
  return handle
}

describe('useLocalDirectoryWorkspace persistence & sync conflicts', () => {
  const scopes: EffectScope[] = []
  const origPickerDesc = Object.getOwnPropertyDescriptor(window, 'showDirectoryPicker')
  const origSecureDesc = Object.getOwnPropertyDescriptor(window, 'isSecureContext')
  const origIdbDesc = Object.getOwnPropertyDescriptor(globalThis, 'indexedDB')
  let fakeIdb: ReturnType<typeof installFakeIndexedDb>

  function mountScopedWorkspace() {
    let ws!: ReturnType<typeof useLocalDirectoryWorkspace>
    const scope = effectScope()
    scope.run(() => {
      ws = useLocalDirectoryWorkspace()
    })
    scopes.push(scope)
    return ws
  }

  beforeEach(() => {
    fakeIdb = installFakeIndexedDb()
    Object.defineProperty(globalThis, 'indexedDB', {
      configurable: true,
      writable: true,
      value: fakeIdb.factory,
    })
    Object.defineProperty(window, 'isSecureContext', {
      configurable: true,
      writable: true,
      value: true,
    })
  })

  afterEach(() => {
    while (scopes.length) {
      scopes.pop()?.stop()
    }
    if (origPickerDesc) Object.defineProperty(window, 'showDirectoryPicker', origPickerDesc)
    else delete (window as { showDirectoryPicker?: unknown }).showDirectoryPicker
    if (origSecureDesc) Object.defineProperty(window, 'isSecureContext', origSecureDesc)
    else Object.defineProperty(window, 'isSecureContext', { configurable: true, writable: true, value: true })
    if (origIdbDesc) Object.defineProperty(globalThis, 'indexedDB', origIdbDesc)
    else delete (globalThis as { indexedDB?: unknown }).indexedDB
  })

  it('persists handle per session in IndexedDB and restores PERMISSION_PROMPT via restoreLocalDirectoryPermission', async () => {
    const dir = createPersistFakeDirectory('软工笔记', { 'review.md': '# 旧笔记\n内容' })
    Object.defineProperty(window, 'showDirectoryPicker', {
      configurable: true,
      writable: true,
      value: vi.fn(async () => dir),
    })

    const ws1 = mountScopedWorkspace()
    await ws1.bindSessionScope('u1', 's1')
    expect(await ws1.mountLocalDirectory()).toBe(true)
    expect(fakeIdb.storeMap.size).toBe(1)

    // 模拟浏览器刷新页面后句柄权限回到 prompt
    dir.setPermissionState('prompt')
    const ws2 = mountScopedWorkspace()
    await ws2.bindSessionScope('u1', 's1')

    expect(ws2.status.value).toBe('PERMISSION_PROMPT')
    expect(ws2.needsPermissionRestore.value).toBe(true)
    expect(ws2.isMounted.value).toBe(false)
    expect(ws2.directoryName.value).toBe('软工笔记')

    const restored = await ws2.restoreLocalDirectoryPermission()
    expect(restored).toBe(true)
    expect(ws2.needsPermissionRestore.value).toBe(false)
    expect(ws2.isMounted.value).toBe(true)
    expect(ws2.localFiles.value.map(f => f.name)).toEqual(['review.md'])
  })

  it('isolates directory bindings across sessions, promotes draft bindings, and clears IndexedDB on session:changed', async () => {
    const dirS1 = createPersistFakeDirectory('会话一目录', { 'a.md': '# A' })
    const dirDraft = createPersistFakeDirectory('草稿目录', { 'draft.md': '# Draft' })
    const picker = vi.fn().mockResolvedValueOnce(dirS1).mockResolvedValueOnce(dirDraft)
    Object.defineProperty(window, 'showDirectoryPicker', {
      configurable: true,
      writable: true,
      value: picker,
    })

    const ws = mountScopedWorkspace()
    await ws.bindSessionScope('u1', 's1')
    await ws.mountLocalDirectory()
    expect(ws.directoryName.value).toBe('会话一目录')

    // 切换到无绑定的 s2：自动解除内存挂载并清空文件列表
    await ws.bindSessionScope('u1', 's2')
    expect(ws.isMounted.value).toBe(false)
    expect(ws.directoryName.value).toBe('')
    expect(ws.localFiles.value).toHaveLength(0)

    // 切回 s1：恢复绑定
    await ws.bindSessionScope('u1', 's1')
    expect(ws.isMounted.value).toBe(true)
    expect(ws.directoryName.value).toBe('会话一目录')

    // 新对话草稿挂载后发送首条消息晋升到新会话 s3
    await ws.bindSessionScope('u1', null)
    await ws.mountLocalDirectory()
    await ws.promoteDraftBindingToSession('u1', 's3')

    const wsAfterReload = mountScopedWorkspace()
    await wsAfterReload.bindSessionScope('u1', 's3')
    expect(wsAfterReload.isMounted.value).toBe(true)
    expect(wsAfterReload.directoryName.value).toBe('草稿目录')

    // session:changed（登出/切号）必须同时清空 IndexedDB 所有绑定
    window.dispatchEvent(new Event('session:changed'))
    await new Promise(resolve => setTimeout(resolve, 15))
    expect(wsAfterReload.isMounted.value).toBe(false)
    expect(fakeIdb.storeMap.size).toBe(0)
  })

  it('downgrades OVERWRITE to NEW on external NotFoundError, flags unreferenced overwrites, and computes 3-state sync statuses', async () => {
    let vanishCalls = 0
    const dir = createPersistFakeDirectory('同步目录', {
      'guide.md': '# 本机原版指南',
      'same.md': '# 完全一致\r\n第二行',
      'changed.md': '# 本机旧版',
    })
    const vanishingHandle: LocalFileHandleLike = {
      kind: 'file',
      name: 'vanished.md',
      async getFile() {
        vanishCalls++
        // 第1次（mount 扫描）和第2次（prepareLocalWritePreview 内静默刷新）存在，第3次真正读取对比时外部已删除
        if (vanishCalls >= 3) {
          throw new DOMException('gone', 'NotFoundError')
        }
        return new File(['# 临时内容'], 'vanished.md', { type: 'text/markdown', lastModified: 1 })
      },
    }
    dir.fileMap.set('vanished.md', vanishingHandle)

    Object.defineProperty(window, 'showDirectoryPicker', {
      configurable: true,
      writable: true,
      value: vi.fn(async () => dir),
    })

    const ws = mountScopedWorkspace()
    await ws.bindSessionScope('u1', 's9')
    await ws.mountLocalDirectory()

    // 1. 外部删除导致 NotFoundError 时自动降级 OVERWRITE -> NEW，避免幽灵覆盖
    const vanishedPreview = await ws.prepareLocalWritePreview('vanished.md', '# AI 新建内容')
    expect(vanishedPreview?.mode).toBe('NEW')
    expect(vanishedPreview?.matchedReason).toBe('NEW')
    expect(ws.localFiles.value.some(f => f.name === 'vanished.md')).toBe(false)

    // 2. 本轮未通过 attachLocalFileToPrompt 引用的同名非空文件覆写，必须警告 unreferencedOverwriteWarning=true
    const warnPreview = await ws.prepareLocalWritePreview('guide.md', '# AI 未读全文直接改写')
    expect(warnPreview?.mode).toBe('OVERWRITE')
    expect(warnPreview?.unreferencedOverwriteWarning).toBe(true)

    // 引用该文件后再预检，告警消除
    await ws.attachLocalFileToPrompt('guide.md', 0)
    const safePreview = await ws.prepareLocalWritePreview('guide.md', '# AI 结合全文精修版')
    expect(safePreview?.mode).toBe('OVERWRITE')
    expect(safePreview?.unreferencedOverwriteWarning).toBe(false)

    // 3. computeWorkspaceSyncStatuses 三态计算（含 CRLF/LF 归一化；无 .csv 本地匹配时归类 WORKSPACE_ONLY）
    const statuses = await ws.computeWorkspaceSyncStatuses([
      { filename: 'same.md', content: '# 完全一致\n第二行' },
      { filename: 'changed.md', content: '# AI 更新后版本' },
      { filename: 'only_ws.csv', content: '模块,重点\n白盒测试,路径覆盖' },
    ])
    expect(statuses['same.md']).toEqual({ status: 'SYNCED', localFilename: 'same.md' })
    expect(statuses['changed.md']).toEqual({ status: 'OUTDATED', localFilename: 'changed.md' })
    expect(statuses['only_ws.csv']).toEqual({ status: 'WORKSPACE_ONLY' })
  })
})
