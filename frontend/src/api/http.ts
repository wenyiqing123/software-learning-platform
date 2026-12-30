import axios from 'axios'

export const api = axios.create({ baseURL: '/api', timeout: 20_000, headers: { 'Content-Type': 'application/json' } })

let refreshInFlight: Promise<string> | null = null
const inFlightGets = new Map<string, Promise<unknown>>()

export function clearInFlightGetCache() {
  inFlightGets.clear()
}

function currentScopeToken(): string {
  try {
    const token = localStorage.getItem('slp-access-token') || ''
    return token ? token.slice(-16) : 'anon'
  } catch {
    return 'anon'
  }
}

/**
 * 对并发发出的相同只读 GET 请求执行 in-flight 去重合并，按当前登录态隔离并在切号/登出时自动清理。
 */
export function dedupGet<T>(key: string, fetcher: () => Promise<T>): Promise<T> {
  const scopedKey = `${currentScopeToken()}:${key}`
  const existing = inFlightGets.get(scopedKey)
  if (existing) return existing as Promise<T>
  const pending = fetcher().finally(() => {
    if (inFlightGets.get(scopedKey) === pending) {
      inFlightGets.delete(scopedKey)
    }
  })
  inFlightGets.set(scopedKey, pending)
  return pending
}

export function notifySessionChanged() {
  clearInFlightGetCache()
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new Event('session:changed'))
  }
}

export function clearFeynmanDraftStorage() {
  if (typeof window === 'undefined') return
  try {
    const storage = window.sessionStorage
    if (!storage) return
    for (let i = storage.length - 1; i >= 0; i--) {
      const key = storage.key(i)
      if (key && (key.startsWith('slp:feynman-') || key.startsWith('slp:hitl-'))) {
        storage.removeItem(key)
      }
    }
  } catch {
    // 忽略隐私模式或测试环境存储不可用异常
  }
}

export function clearSession() {
  clearInFlightGetCache()
  for (const key of ['slp-access-token', 'slp-refresh-token', 'slp-user-name', 'slp-user-role', 'slp-user-id']) {
    localStorage.removeItem(key)
  }
  clearFeynmanDraftStorage()
  notifySessionChanged()
  if (window.location.pathname !== '/login') {
    try {
      window.location.assign('/login')
    } catch {
      // Ignore navigation unsupported in test jsdom environment
    }
  }
}

export function refreshAccessToken(): Promise<string> {
  const refreshToken = localStorage.getItem('slp-refresh-token')
  if (!refreshToken) { clearSession(); return Promise.reject(new Error('请重新登录')) }
  refreshInFlight ??= axios.post('/api/auth/refresh', { refreshToken }, { timeout: 10_000 }).then(({ data }) => {
    localStorage.setItem('slp-access-token', data.accessToken)
    localStorage.setItem('slp-refresh-token', data.refreshToken)
    return data.accessToken as string
  }).catch((error) => {
    if (error.response?.status === 401 || error.response?.status === 403) clearSession()
    throw error
  }).finally(() => { refreshInFlight = null })
  return refreshInFlight
}

export function shouldRefreshAfterUnauthorized(url?: string): boolean {
  if (!url) return false
  const endpoint = url.split('?')[0]
  return !['/auth/login', '/auth/register', '/auth/refresh', '/auth/logout'].includes(endpoint)
}

api.interceptors.request.use((config) => {
  const token = localStorage.getItem('slp-access-token')
  if (token) config.headers.Authorization = 'Bearer ' + token
  return config
})

api.interceptors.response.use((response) => response, async (error) => {
  const config = error.config as (typeof error.config & { _slpRetried?: boolean }) | undefined
  if (error.response?.status !== 401 || !config || config._slpRetried || !shouldRefreshAfterUnauthorized(config.url)) return Promise.reject(error)
  config._slpRetried = true
  const token = await refreshAccessToken()
  config.headers.Authorization = 'Bearer ' + token
  return api(config)
})

export function extractApiErrorDetail(payload: unknown, fallback = '请求未完成，请稍后重试'): string {
  if (!payload) return fallback
  if (typeof payload === 'string') return payload.trim() || fallback
  if (typeof payload !== 'object') return fallback
  const data = payload as { detail?: unknown; message?: unknown; error?: unknown }
  if (typeof data.detail === 'string' && data.detail.trim()) return data.detail
  if (Array.isArray(data.detail) && data.detail.length > 0) {
    const first = data.detail[0] as { msg?: unknown; loc?: unknown } | string
    if (typeof first === 'string' && first.trim()) return first
    if (first && typeof first === 'object' && typeof first.msg === 'string' && first.msg.trim()) {
      return first.msg
    }
  }
  if (typeof data.message === 'string' && data.message.trim()) return data.message
  if (typeof data.error === 'string' && data.error.trim()) return data.error
  return fallback
}

export function apiError(error: unknown, fallback = '请求未完成，请稍后重试'): string {
  if (axios.isAxiosError(error)) {
    const detail = extractApiErrorDetail(error.response?.data, '')
    if (detail) return detail
    return error.code === 'ECONNABORTED' ? '请求耗时较长，请稍后重试' : fallback
  }
  return error instanceof Error ? error.message : fallback
}
