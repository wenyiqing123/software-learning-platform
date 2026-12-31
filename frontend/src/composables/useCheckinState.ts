import { ref } from 'vue'
import { apiError, learningApi } from '../api/client'
import type { CheckinActionResult, CheckinSummary } from '../api/types'

const LEARNING_CHANGED_DEBOUNCE_MS = 1500

const summary = ref<CheckinSummary | null>(null)
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const lastReward = ref<CheckinActionResult | null>(null)
const activeMonth = ref('')

let requestSeq = 0
let resetSeq = 0
let submitSeq = 0
let debounceTimer: ReturnType<typeof setTimeout> | null = null
let listenersBound = false

function clearDebounceTimer(): void {
  if (debounceTimer !== null) {
    clearTimeout(debounceTimer)
    debounceTimer = null
  }
}

/**
 * 仅在浏览器环境、已登录学生角色且非对照实验页时允许请求签到接口。
 */
function canFetchStudentCheckin(): boolean {
  if (typeof window === 'undefined' || typeof localStorage === 'undefined') {
    return false
  }
  try {
    if (!localStorage.getItem('slp-access-token')) {
      return false
    }
    if (localStorage.getItem('slp-user-role') !== 'STUDENT') {
      return false
    }
  } catch {
    return false
  }
  return window.location.pathname.replace(/\/+$/, '') !== '/experiment-run'
}

/**
 * 立即清空全局签到单例状态并取消待执行的防抖与过期响应。
 */
export function resetCheckinState(): void {
  clearDebounceTimer()
  resetSeq++
  requestSeq++
  submitSeq++
  summary.value = null
  loading.value = false
  submitting.value = false
  error.value = ''
  lastReward.value = null
  activeMonth.value = ''
}

function clearLastReward(): void {
  lastReward.value = null
}

async function refresh(month?: string): Promise<CheckinSummary | null> {
  if (!canFetchStudentCheckin()) {
    return null
  }
  const hasExplicitMonth = month !== undefined
  const normalizedMonth = hasExplicitMonth ? month.trim() : activeMonth.value
  if (hasExplicitMonth) {
    activeMonth.value = normalizedMonth
  }
  const targetMonth = normalizedMonth || undefined
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  try {
    const data = await learningApi.checkinSummary(targetMonth)
    if (seq !== requestSeq) {
      return null
    }
    summary.value = data
    if (!activeMonth.value && data?.month) {
      activeMonth.value = data.month
    }
    return data
  } catch (cause) {
    if (seq !== requestSeq) {
      return null
    }
    error.value = apiError(cause, '签到状态加载失败，请稍后重试')
    return null
  } finally {
    if (seq === requestSeq) {
      loading.value = false
    }
  }
}

async function checkInToday(): Promise<CheckinActionResult | null> {
  if (submitting.value || !canFetchStudentCheckin()) {
    return null
  }
  clearDebounceTimer()
  const myResetSeq = resetSeq
  const actionId = ++submitSeq
  submitting.value = true
  error.value = ''
  try {
    const res = await learningApi.checkinToday()
    if (myResetSeq !== resetSeq) {
      return null
    }
    // 签到提交返回最新汇总时递增 requestSeq，避免更早在飞的 refresh() 覆盖签到后状态
    requestSeq++
    loading.value = false
    summary.value = res.summary
    lastReward.value = res
    if (res.summary?.month) {
      activeMonth.value = res.summary.month
    }
    return res
  } catch (cause) {
    if (myResetSeq === resetSeq) {
      error.value = apiError(cause, '签到未完成，请稍后重试')
    }
    return null
  } finally {
    if (actionId === submitSeq) {
      submitting.value = false
    }
  }
}

function handleSessionChanged(): void {
  resetCheckinState()
  if (canFetchStudentCheckin()) {
    void refresh()
  }
}

function handleLearningChanged(): void {
  if (!canFetchStudentCheckin()) {
    return
  }
  clearDebounceTimer()
  debounceTimer = setTimeout(() => {
    debounceTimer = null
    if (submitting.value || !canFetchStudentCheckin()) {
      return
    }
    void refresh(activeMonth.value || undefined)
  }, LEARNING_CHANGED_DEBOUNCE_MS)
}

function ensureListeners(): void {
  if (listenersBound || typeof window === 'undefined') {
    return
  }
  listenersBound = true
  window.addEventListener('session:changed', handleSessionChanged)
  window.addEventListener('learning:changed', handleLearningChanged)
}

/**
 * 按指定月份只读拉取签到日历汇总，不覆盖全局当月单例状态（防止跨视图翻月互相污染）。
 */
async function fetchMonthSummary(month: string): Promise<CheckinSummary | null> {
  if (!canFetchStudentCheckin()) {
    return null
  }
  const myResetSeq = resetSeq
  const targetMonth = month.trim() || undefined
  const data = await learningApi.checkinSummary(targetMonth)
  if (myResetSeq !== resetSeq) {
    return null
  }
  return data
}

/**
 * 全局共享的学生每日签到状态，自动处理切号清空与学习动作防抖刷新。
 */
export function useCheckinState() {
  ensureListeners()
  return {
    summary,
    loading,
    submitting,
    error,
    lastReward,
    activeMonth,
    refresh,
    fetchMonthSummary,
    checkInToday,
    clearLastReward,
  }
}
