import { afterEach, describe, expect, it } from 'vitest'
import {
  buildBindingKey,
  clearAllDirectoryBindings,
  loadSessionDirectoryBinding,
  removeSessionDirectoryBinding,
  saveSessionDirectoryBinding,
  type PersistedDirectoryBinding,
} from './localWorkspaceHandleStore'

function createFakeIndexedDbFactory(): {
  factory: IDBFactory
  storeMap: Map<string, PersistedDirectoryBinding>
} {
  const storeMap = new Map<string, PersistedDirectoryBinding>()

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
                get(key: string) {
                  return makeReq(() => storeMap.get(key))
                },
                getAll() {
                  return makeReq(() => [...storeMap.values()])
                },
                put(val: PersistedDirectoryBinding) {
                  return makeReq(() => {
                    storeMap.set(val.bindingKey, val)
                    return val.bindingKey
                  })
                },
                delete(key: string) {
                  return makeReq(() => {
                    storeMap.delete(key)
                    return undefined
                  })
                },
                clear() {
                  return makeReq(() => {
                    storeMap.clear()
                    return undefined
                  })
                },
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

describe('localWorkspaceHandleStore', () => {
  const originalIdbDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'indexedDB')

  afterEach(() => {
    if (originalIdbDescriptor) {
      Object.defineProperty(globalThis, 'indexedDB', originalIdbDescriptor)
    } else {
      delete (globalThis as { indexedDB?: unknown }).indexedDB
    }
  })

  it('rejects empty/null keys and falls back gracefully when indexedDB is missing', async () => {
    expect(buildBindingKey('42', '101')).toBe('42:101')
    expect(buildBindingKey('', '101')).toBe('')
    expect(buildBindingKey('42', null)).toBe('')
    expect(buildBindingKey(undefined, '101')).toBe('')

    delete (globalThis as { indexedDB?: unknown }).indexedDB
    expect(await loadSessionDirectoryBinding('42', '101')).toBeNull()
    expect(await saveSessionDirectoryBinding('42', '101', 'dir', { kind: 'directory' })).toBe(false)
    expect(await removeSessionDirectoryBinding('42', '101')).toBe(false)
    expect(await clearAllDirectoryBindings()).toBe(false)
  })

  it('isolates persisted directory bindings by userId:sessionId and wipes on clearAll', async () => {
    const { factory, storeMap } = createFakeIndexedDbFactory()
    Object.defineProperty(globalThis, 'indexedDB', {
      configurable: true,
      writable: true,
      value: factory,
    })

    const handleA1 = { kind: 'directory', name: '软工文件夹' }
    const handleA2 = { kind: 'directory', name: 'MySQL笔记' }
    const handleB1 = { kind: 'directory', name: '学生B目录' }

    expect(await saveSessionDirectoryBinding('42', '1', '软工文件夹', handleA1)).toBe(true)
    expect(await saveSessionDirectoryBinding('42', '2', 'MySQL笔记', handleA2)).toBe(true)
    expect(await saveSessionDirectoryBinding('88', '1', '学生B目录', handleB1)).toBe(true)

    const loadedA1 = await loadSessionDirectoryBinding('42', '1')
    const loadedA2 = await loadSessionDirectoryBinding('42', '2')
    const loadedB1 = await loadSessionDirectoryBinding('88', '1')

    expect(loadedA1?.directoryName).toBe('软工文件夹')
    expect(loadedA1?.handle).toBe(handleA1)
    expect(loadedA2?.directoryName).toBe('MySQL笔记')
    expect(loadedB1?.directoryName).toBe('学生B目录')

    expect(await removeSessionDirectoryBinding('42', '1')).toBe(true)
    expect(await loadSessionDirectoryBinding('42', '1')).toBeNull()
    expect(await loadSessionDirectoryBinding('42', '2')).not.toBeNull()

    expect(await clearAllDirectoryBindings()).toBe(true)
    expect(storeMap.size).toBe(0)
  })
})
