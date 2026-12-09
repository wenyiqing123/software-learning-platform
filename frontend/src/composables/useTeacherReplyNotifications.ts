import { readonly, ref } from 'vue'
import { learningApi, refreshAccessToken } from '../api/client'
import type { TeacherReplySsePayload } from '../api/types'
import { SseDecoder } from '../domain/sse'

const RECONNECT_DELAY_MS = 4000
const TOAST_AUTO_HIDE_MS = 10000

const unreadCount = ref(0)
const latestToast = ref<TeacherReplySsePayload | null>(null)
const lastReplyEvent = ref<TeacherReplySsePayload | null>(null)
const streamConnected = ref(false)

let active = false
let streamAbort: AbortController | null = null
let reconnectTimer: ReturnType<typeof setTimeout> | null = null
let toastTimer: ReturnType<typeof setTimeout> | null = null
let loopGeneration = 0
let activeToken: string | null = null
let sessionListenerRegistered = false

function clearReconnectTimer() {
  if (reconnectTimer) {
    clearTimeout(reconnectTimer)
    reconnectTimer = null
  }
}

function clearToastTimer() {
  if (toastTimer) {
    clearTimeout(toastTimer)
    toastTimer = null
  }
}

export function dismissTeacherReplyToast() {
  clearToastTimer()
  latestToast.value = null
}

function showReplyToast(payload: TeacherReplySsePayload) {
  latestToast.value = payload
  lastReplyEvent.value = payload
  clearToastTimer()
  toastTimer = setTimeout(() => {
    latestToast.value = null
  }, TOAST_AUTO_HIDE_MS)
}

export async function syncUnreadTeacherReplies(): Promise<number> {
  if (typeof learningApi.unresolvedUnreadCount !== 'function') {
    return unreadCount.value
  }
  const token = typeof localStorage !== 'undefined' ? localStorage.getItem('slp-access-token') : null
  if (!token) return unreadCount.value
  try {
    const res = await learningApi.unresolvedUnreadCount()
    if (res && typeof res.unreadCount === 'number' && Number.isFinite(res.unreadCount)) {
      unreadCount.value = Math.max(0, res.unreadCount)
    }
  } catch {
    // 后台未读数同步失败时保留现有状态，不阻塞界面
  }
  return unreadCount.value
}

export function setUnreadTeacherReplies(count: number) {
  unreadCount.value = Math.max(0, Math.floor(count || 0))
}

export function decrementUnreadTeacherReplies() {
  if (unreadCount.value > 0) {
    unreadCount.value -= 1
  }
}

async function openSseOnce(generation: number): Promise<'retry' | 'stop'> {
  if (!active || generation !== loopGeneration) return 'stop'
  if (typeof fetch !== 'function' || typeof localStorage === 'undefined') return 'stop'
  const token = localStorage.getItem('slp-access-token')
  if (!token) return 'stop'

  streamAbort?.abort()
  const controller = new AbortController()
  streamAbort = controller

  const request = () => fetch('/api/tutor/unresolved-questions/stream', {
    method: 'GET',
    signal: controller.signal,
    headers: {
      Authorization: 'Bearer ' + (localStorage.getItem('slp-access-token') || ''),
      Accept: 'text/event-stream',
    },
  })

  try {
    let response = await request()
    if (!active || generation !== loopGeneration || controller.signal.aborted) return 'stop'
    if (response.status === 401 && typeof refreshAccessToken === 'function') {
      try {
        await refreshAccessToken()
      } catch {
        return 'stop'
      }
      if (!active || generation !== loopGeneration || controller.signal.aborted) return 'stop'
      if (!localStorage.getItem('slp-access-token')) return 'stop'
      response = await request()
    }
    if (response.status === 401 || response.status === 403) {
      return 'stop'
    }
    if (!response.ok || !response.body || typeof response.body.getReader !== 'function') {
      return 'retry'
    }
    streamConnected.value = true
    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    const parser = new SseDecoder(({ event, data }) => {
      let payload: any = null
      try {
        payload = JSON.parse(data)
      } catch {
        return
      }
      if (event === 'connected' && typeof payload?.unreadCount === 'number') {
        unreadCount.value = Math.max(0, payload.unreadCount)
        return
      }
      if (event === 'teacher-reply' && payload && typeof payload.questionId === 'number') {
        if (typeof payload.unreadCount === 'number') {
          unreadCount.value = Math.max(0, payload.unreadCount)
        }
        showReplyToast(payload as TeacherReplySsePayload)
      }
    })
    try {
      while (active && generation === loopGeneration && !controller.signal.aborted) {
        const { value, done } = await reader.read()
        parser.push(decoder.decode(value || new Uint8Array(), { stream: !done }))
        if (done) break
      }
      parser.finish()
      return active && generation === loopGeneration ? 'retry' : 'stop'
    } finally {
      streamConnected.value = false
      await reader.cancel().catch(() => {})
      reader.releaseLock()
    }
  } catch {
    streamConnected.value = false
    return !active || generation !== loopGeneration || controller.signal.aborted || !localStorage.getItem('slp-access-token')
      ? 'stop'
      : 'retry'
  } finally {
    if (streamAbort === controller) {
      streamAbort = null
    }
  }
}

function scheduleReconnect(generation: number) {
  if (!active || generation !== loopGeneration) return
  clearReconnectTimer()
  reconnectTimer = setTimeout(() => {
    void runStreamLoop(generation)
  }, RECONNECT_DELAY_MS)
}

async function runStreamLoop(generation: number) {
  if (!active || generation !== loopGeneration) return
  const outcome = await openSseOnce(generation)
  if (!active || generation !== loopGeneration) return
  if (outcome === 'stop') {
    stopTeacherReplyNotifications()
    return
  }
  scheduleReconnect(generation)
}

function syncSessionNotifications() {
  if (typeof localStorage === 'undefined') return
  const token = localStorage.getItem('slp-access-token')
  if (!token) {
    resetTeacherReplyNotifications()
    return
  }
  if (active && activeToken && token !== activeToken) {
    resetTeacherReplyNotifications()
    startTeacherReplyNotifications()
  }
}

function ensureSessionListener() {
  if (sessionListenerRegistered || typeof window === 'undefined') return
  sessionListenerRegistered = true
  window.addEventListener('session:changed', syncSessionNotifications)
  window.addEventListener('storage', (event) => {
    if (event.key === null || event.key === 'slp-access-token' || event.key === 'slp-user-role') {
      syncSessionNotifications()
    }
  })
}

export function startTeacherReplyNotifications() {
  ensureSessionListener()
  const token = typeof localStorage !== 'undefined' ? localStorage.getItem('slp-access-token') : null
  if (!token) return
  if (active && activeToken === token) return
  if (active && activeToken !== token) {
    resetTeacherReplyNotifications()
  }
  active = true
  activeToken = token
  const generation = ++loopGeneration
  void syncUnreadTeacherReplies()
  void runStreamLoop(generation)
}

export function stopTeacherReplyNotifications() {
  active = false
  activeToken = null
  loopGeneration++
  clearReconnectTimer()
  if (streamAbort) {
    streamAbort.abort()
    streamAbort = null
  }
  streamConnected.value = false
}

export function resetTeacherReplyNotifications() {
  stopTeacherReplyNotifications()
  dismissTeacherReplyToast()
  unreadCount.value = 0
  lastReplyEvent.value = null
}

export function useTeacherReplyNotifications() {
  return {
    unreadCount: readonly(unreadCount),
    latestToast: readonly(latestToast),
    lastReplyEvent: readonly(lastReplyEvent),
    streamConnected: readonly(streamConnected),
    syncUnreadCount: syncUnreadTeacherReplies,
    setUnreadCount: setUnreadTeacherReplies,
    decrementUnread: decrementUnreadTeacherReplies,
    dismissToast: dismissTeacherReplyToast,
    start: startTeacherReplyNotifications,
    stop: stopTeacherReplyNotifications,
    reset: resetTeacherReplyNotifications,
  }
}
