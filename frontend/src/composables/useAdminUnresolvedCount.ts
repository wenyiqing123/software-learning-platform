import { onBeforeUnmount, onMounted, readonly, ref, watch, type Ref } from 'vue'
import { learningApi } from '../api/client'
import type { LoadMetricsOptions } from './useLearningMetrics'

const STALE_WINDOW_MS = 15_000

const adminUnresolvedCount = ref(0)
export const sharedAdminUnresolvedCount = readonly(adminUnresolvedCount)
let ownerToken: string | null = null
let requestId = 0
let pending: Promise<void> | null = null
let lastLoadedAt = 0

export function resetAdminUnresolvedCount() {
  requestId++
  ownerToken = null
  pending = null
  lastLoadedAt = 0
  adminUnresolvedCount.value = 0
}

export function setAdminUnresolvedCount(count: number) {
  adminUnresolvedCount.value = Math.max(0, Number(count) || 0)
  lastLoadedAt = Date.now()
}

function load(role?: Readonly<Ref<string | undefined>>, options: LoadMetricsOptions = {}): Promise<void> {
  if (role?.value !== 'ADMIN') {
    resetAdminUnresolvedCount()
    return Promise.resolve()
  }
  const token = localStorage.getItem('slp-access-token')
  if (!token || typeof learningApi?.adminUnresolvedQuestions !== 'function') {
    resetAdminUnresolvedCount()
    return Promise.resolve()
  }
  if (token === ownerToken && pending) {
    return pending
  }
  if (!options.force && token === ownerToken && Date.now() - lastLoadedAt < STALE_WINDOW_MS) {
    return Promise.resolve()
  }

  const currentRequest = ++requestId
  if (ownerToken !== null && token !== ownerToken) {
    adminUnresolvedCount.value = 0
    lastLoadedAt = 0
  }
  ownerToken = token
  pending = learningApi.adminUnresolvedQuestions({ status: 'PENDING' })
    .then((summary) => {
      if (currentRequest !== requestId) return
      adminUnresolvedCount.value = Math.max(0, Number(summary?.pendingCount ?? 0))
      lastLoadedAt = Date.now()
    })
    .catch(() => {
      // 队列计数静默降级，不阻断全局导航壳渲染
    })
    .finally(() => {
      if (currentRequest === requestId) {
        pending = null
      }
    })
  return pending
}

export function useAdminUnresolvedCount(role?: Readonly<Ref<string | undefined>>) {
  const onSessionChanged = () => {
    void load(role, { force: true })
  }
  onMounted(() => {
    if (role?.value === 'ADMIN') {
      void load(role)
    }
    window.addEventListener('session:changed', onSessionChanged)
  })
  if (role) {
    watch(role, (nextRole) => {
      if (nextRole === 'ADMIN') {
        void load(role, { force: true })
      } else {
        resetAdminUnresolvedCount()
      }
    })
  }
  onBeforeUnmount(() => {
    window.removeEventListener('session:changed', onSessionChanged)
  })
  return {
    adminUnresolvedCount,
    reload: (options?: LoadMetricsOptions) => load(role, options),
    reset: resetAdminUnresolvedCount,
    setCount: setAdminUnresolvedCount,
  }
}
