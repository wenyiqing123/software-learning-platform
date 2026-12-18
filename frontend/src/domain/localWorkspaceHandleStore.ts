const DB_NAME = 'slp-local-workspace-handles'
const DB_VERSION = 1
const STORE_NAME = 'session_bindings'
const MAX_BINDINGS = 40

export interface PersistedDirectoryBinding<THandle = unknown> {
  bindingKey: string
  userId: string
  sessionId: string
  directoryName: string
  handle: THandle
  updatedAt: number
}

export function buildBindingKey(userId: string | null | undefined, sessionId: string | number | null | undefined): string {
  const uid = String(userId ?? '').trim()
  const sid = String(sessionId ?? '').trim()
  if (!uid || !sid || uid === 'null' || uid === 'undefined' || sid === 'null' || sid === 'undefined') {
    return ''
  }
  return `${uid}:${sid}`
}

function getIndexedDbFactory(): IDBFactory | null {
  try {
    if (typeof globalThis === 'undefined') return null
    const idb = (globalThis as { indexedDB?: IDBFactory }).indexedDB
    if (!idb || typeof idb.open !== 'function') return null
    return idb
  } catch {
    return null
  }
}

function openBindingsDb(): Promise<IDBDatabase | null> {
  const idb = getIndexedDbFactory()
  if (!idb) return Promise.resolve(null)
  return new Promise((resolve) => {
    try {
      const req = idb.open(DB_NAME, DB_VERSION)
      req.onupgradeneeded = () => {
        try {
          const db = req.result
          if (!db.objectStoreNames.contains(STORE_NAME)) {
            db.createObjectStore(STORE_NAME, { keyPath: 'bindingKey' })
          }
        } catch {
          // 忽略表初始化竞争
        }
      }
      req.onsuccess = () => resolve(req.result)
      req.onerror = () => resolve(null)
      req.onblocked = () => resolve(null)
    } catch {
      resolve(null)
    }
  })
}

export async function loadSessionDirectoryBinding<THandle = unknown>(
  userId: string | null | undefined,
  sessionId: string | number | null | undefined,
): Promise<PersistedDirectoryBinding<THandle> | null> {
  const key = buildBindingKey(userId, sessionId)
  if (!key) return null
  const db = await openBindingsDb()
  if (!db) return null
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readonly')
      const store = tx.objectStore(STORE_NAME)
      const req = store.get(key)
      req.onsuccess = () => {
        const res = (req.result as PersistedDirectoryBinding<THandle> | undefined) ?? null
        resolve(res && res.handle ? res : null)
      }
      req.onerror = () => resolve(null)
      tx.onabort = () => resolve(null)
    } catch {
      resolve(null)
    } finally {
      try {
        db.close()
      } catch {
        // 忽略关闭异常
      }
    }
  })
}

export async function saveSessionDirectoryBinding<THandle = unknown>(
  userId: string | null | undefined,
  sessionId: string | number | null | undefined,
  directoryName: string,
  handle: THandle,
): Promise<boolean> {
  const key = buildBindingKey(userId, sessionId)
  if (!key || !handle) return false
  const db = await openBindingsDb()
  if (!db) return false
  const record: PersistedDirectoryBinding<THandle> = {
    bindingKey: key,
    userId: String(userId).trim(),
    sessionId: String(sessionId).trim(),
    directoryName: String(directoryName || '已授权目录'),
    handle,
    updatedAt: Date.now(),
  }
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite')
      const store = tx.objectStore(STORE_NAME)
      store.put(record)
      if (typeof store.getAll === 'function') {
        const allReq = store.getAll()
        allReq.onsuccess = () => {
          try {
            const list = (allReq.result as PersistedDirectoryBinding[] | undefined) ?? []
            if (list.length > MAX_BINDINGS) {
              const sorted = [...list].sort((a, b) => (a.updatedAt || 0) - (b.updatedAt || 0))
              const toDrop = sorted.slice(0, list.length - MAX_BINDINGS)
              for (const stale of toDrop) {
                if (stale.bindingKey && stale.bindingKey !== key) {
                  store.delete(stale.bindingKey)
                }
              }
            }
          } catch {
            // 裁剪异常不阻断当前保存
          }
        }
      }
      tx.oncomplete = () => resolve(true)
      tx.onerror = () => resolve(false)
      tx.onabort = () => resolve(false)
    } catch {
      resolve(false)
    } finally {
      try {
        db.close()
      } catch {
        // 忽略关闭异常
      }
    }
  })
}

export async function removeSessionDirectoryBinding(
  userId: string | null | undefined,
  sessionId: string | number | null | undefined,
): Promise<boolean> {
  const key = buildBindingKey(userId, sessionId)
  if (!key) return false
  const db = await openBindingsDb()
  if (!db) return false
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite')
      tx.objectStore(STORE_NAME).delete(key)
      tx.oncomplete = () => resolve(true)
      tx.onerror = () => resolve(false)
      tx.onabort = () => resolve(false)
    } catch {
      resolve(false)
    } finally {
      try {
        db.close()
      } catch {
        // 忽略关闭异常
      }
    }
  })
}

export async function clearAllDirectoryBindings(): Promise<boolean> {
  const db = await openBindingsDb()
  if (!db) return false
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite')
      tx.objectStore(STORE_NAME).clear()
      tx.oncomplete = () => resolve(true)
      tx.onerror = () => resolve(false)
      tx.onabort = () => resolve(false)
    } catch {
      resolve(false)
    } finally {
      try {
        db.close()
      } catch {
        // 忽略关闭异常
      }
    }
  })
}
