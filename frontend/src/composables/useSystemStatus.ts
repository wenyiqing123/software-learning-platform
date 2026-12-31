import { onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
import { apiError, learningApi } from '../api/client'
import { mergeAiDependency, type SystemStatus } from '../domain/systemStatus'

export interface ReloadStatusOptions {
  /** 是否强制重查系统依赖（路由切换时传入 false 避免重复轮询） */
  force?: boolean
}

const STATUS_STALE_WINDOW_MS = 30_000

const status = ref<SystemStatus | null>(null)
const loading = ref(false)
const error = ref('')
let timer: ReturnType<typeof setInterval> | null = null
let pending: Promise<void> | null = null
let requestId = 0
let lastLoadedAt = 0
let ownerToken: string | null = null

export function resetSystemStatus() {
  requestId++
  ownerToken = null
  status.value = null
  loading.value = false
  error.value = ''
  pending = null
  lastLoadedAt = 0
}

async function load(options: ReloadStatusOptions = {}, role?: Readonly<Ref<string | undefined>>) {
  if (role && role.value !== 'ADMIN') {
    resetSystemStatus()
    return
  }
  const token = localStorage.getItem('slp-access-token')
  if (!token) { resetSystemStatus(); return }
  if (token === ownerToken && pending) return pending

  const force = options.force !== false
  if (!force && token === ownerToken && status.value && !error.value && Date.now() - lastLoadedAt < STATUS_STALE_WINDOW_MS) {
    return
  }

  if (token !== ownerToken) {
    status.value = null
    error.value = ''
    lastLoadedAt = 0
  }
  ownerToken = token

  const request = ++requestId
  loading.value = true
  error.value = ''
  pending = Promise.allSettled([learningApi.systemStatus(), learningApi.dependencies()]).then(([systemResult, aiResult]) => {
    if (request !== requestId || localStorage.getItem('slp-access-token') !== token) return
    if (systemResult.status === 'fulfilled') {
      const ai = aiResult.status === 'fulfilled' ? aiResult.value : null
      status.value = mergeAiDependency(systemResult.value, ai)
      lastLoadedAt = Date.now()
      if (aiResult.status === 'rejected') error.value = '大模型配置状态暂不可确认。'
    } else {
      status.value = null
      error.value = apiError(systemResult.reason, '系统依赖状态暂不可用。')
    }
  }).finally(() => {
    loading.value = false
    pending = null
  })
  return pending
}

export function useSystemStatus(role?: Readonly<Ref<string | undefined>>) {
  const canQuery = () => !role || role.value === 'ADMIN'
  const reload = (options?: ReloadStatusOptions) => load(options, role)
  const onSessionChanged = () => {
    if (!canQuery()) {
      resetSystemStatus()
      return
    }
    const token = localStorage.getItem('slp-access-token')
    if (!token) {
      resetSystemStatus()
      return
    }
    requestId++
    pending = null
    lastLoadedAt = 0
    void load({ force: true }, role)
  }
  const onStorage = (event: StorageEvent) => {
    if (event.key === null || event.key === 'slp-access-token') {
      onSessionChanged()
    }
  }
  onMounted(() => {
    if (canQuery()) {
      void load({ force: false }, role)
    }
    timer = window.setInterval(() => {
      if (canQuery()) {
        void load({ force: true }, role)
      }
    }, 60_000)
    window.addEventListener('storage', onStorage)
    window.addEventListener('session:changed', onSessionChanged)
  })
  if (role) {
    watch(role, (nextRole) => {
      if (nextRole === 'ADMIN') {
        void load({ force: true }, role)
      } else {
        resetSystemStatus()
      }
    })
  }
  onBeforeUnmount(() => {
    if (timer !== null) window.clearInterval(timer)
    timer = null
    window.removeEventListener('storage', onStorage)
    window.removeEventListener('session:changed', onSessionChanged)
  })
  return { status, loading, error, reload, reset: resetSystemStatus }
}
