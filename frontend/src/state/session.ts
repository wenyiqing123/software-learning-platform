import { readonly, ref } from 'vue'
import { learningApi } from '../api/client'
import { clearFeynmanDraftStorage } from '../api/http'

export interface SessionUser { id: number; username: string; displayName: string; role: string }
export interface RefreshSessionOptions {
  /** 是否忽略 15 秒缓存强制拉取 */
  force?: boolean
}

const SESSION_STALE_WINDOW_MS = 15_000

const user = ref<SessionUser | null>(null)
const loading = ref(false)
const error = ref('')
let accessToken: string | null = null
let requestId = 0
let pending: Promise<void> | null = null
let lastLoadedAt = 0

export function resetSession() {
  requestId++
  accessToken = null
  pending = null
  lastLoadedAt = 0
  user.value = null
  localStorage.removeItem('slp-user-role')
  localStorage.removeItem('slp-user-id')
  clearFeynmanDraftStorage()
  loading.value = false
  error.value = ''
}

export function refreshSession(options: RefreshSessionOptions = {}): Promise<void> {
  const token = localStorage.getItem('slp-access-token')
  if (!token) { resetSession(); return Promise.resolve() }
  if (token === accessToken && pending) return pending

  const force = options.force !== false
  const hasSameUser = token === accessToken && user.value !== null
  if (!force && hasSameUser && !error.value && Date.now() - lastLoadedAt < SESSION_STALE_WINDOW_MS) {
    return Promise.resolve()
  }

  if (token !== accessToken) {
    user.value = null
    lastLoadedAt = 0
  }
  accessToken = token
  const request = ++requestId
  if (!hasSameUser) loading.value = true
  error.value = ''
  pending = (async () => {
    try {
      const account: SessionUser = await learningApi.currentUser()
      if (request !== requestId) return
      if (localStorage.getItem('slp-access-token') !== token) { pending = null; return refreshSession() }
      if (!account || !account.username || typeof account.role !== 'string') throw new Error('Invalid account response')
      user.value = account
      lastLoadedAt = Date.now()
      localStorage.setItem('slp-user-role', account.role)
      if (typeof account.id === 'number' && Number.isFinite(account.id)) {
        localStorage.setItem('slp-user-id', String(account.id))
      }
    } catch {
      if (request !== requestId) return
      if (localStorage.getItem('slp-access-token') !== token) { pending = null; return refreshSession() }
      user.value = null
      error.value = '无法确认当前账户，请检查连接后重试。'
    } finally {
      if (request === requestId) { loading.value = false; pending = null }
    }
  })()
  return pending
}

export function useSession() {
  return { user: readonly(user), loading: readonly(loading), error: readonly(error), refresh: refreshSession }
}
