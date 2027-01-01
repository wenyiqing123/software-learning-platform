import { computed, ref } from 'vue'
import { learningApi } from '../api/client'
import { readFocusMinutesSummary, recordFocusMinutes } from '../domain/studyStreak'

export type FocusPresetKey = 'focus25' | 'sprint15' | 'break5'
export type FocusTimerPhase = 'idle' | 'running' | 'paused' | 'completed'

export interface FocusPreset {
  key: FocusPresetKey
  label: string
  shortLabel: string
  seconds: number
  isBreak: boolean
}

export interface FocusablePlanTask {
  id: number
  title: string
  state: string
  minutes?: number
  type?: string
  path?: string
  detail?: string
}

export interface FocusWidgetPosition {
  left: number
  top: number
}

export interface FocusTaskVerificationFeedback {
  kind: 'success' | 'blocked' | 'error'
  message: string
  taskPath?: string
  taskTitle?: string
}

interface StoredFocusSnapshot {
  ownerKey: string
  presetKey: FocusPresetKey
  remainingSeconds: number
  endTimeMs: number | null
  running: boolean
  sessionActive?: boolean
  hasCompletedRound: boolean
  finishedNotice: string
  selectedTaskId: number | null
  userSelectedFreeFocus: boolean
  collapsed: boolean
  customPosition: FocusWidgetPosition | null
}

const STORAGE_KEY = 'slp:focus-timer:v1'

export const FOCUS_PRESETS: readonly FocusPreset[] = [
  { key: 'focus25', label: '25 分钟专注', shortLabel: '专注 25m', seconds: 25 * 60, isBreak: false },
  { key: 'sprint15', label: '15 分钟短冲', shortLabel: '短冲 15m', seconds: 15 * 60, isBreak: false },
  { key: 'break5', label: '5 分钟休息', shortLabel: '休息 5m', seconds: 5 * 60, isBreak: true },
] as const

const selectedPresetKey = ref<FocusPresetKey>('focus25')
const tasks = ref<FocusablePlanTask[]>([])
const selectedTaskId = ref<number | null>(null)
const userSelectedFreeFocus = ref(false)
const remainingSeconds = ref(25 * 60)
const running = ref(false)
const sessionActive = ref(false)
const hasCompletedRound = ref(false)
const finishedNotice = ref('')
const collapsed = ref(false)
const customPosition = ref<FocusWidgetPosition | null>(null)
const verifyingTask = ref(false)
const verificationFeedback = ref<FocusTaskVerificationFeedback | null>(null)
const focusStatsVersion = ref(0)
const inlineHostVisibleCount = ref(0)
const hasVisibleInlineHost = computed(() => inlineHostVisibleCount.value > 0)
const focusMinutesSummary = computed(() => {
  void focusStatsVersion.value
  return readFocusMinutesSummary()
})

function setInlineHostVisible(visible: boolean) {
  inlineHostVisibleCount.value = Math.max(0, inlineHostVisibleCount.value + (visible ? 1 : -1))
}

let endTimeMs: number | null = null
let timerHandle: ReturnType<typeof setInterval> | null = null
let activeOwnerKey = ''
let listenersRegistered = false
let isDispatchingInternalLearningChange = false
let refreshTasksSeq = 0

function currentOwnerKey(): string {
  if (typeof localStorage === 'undefined') return ''
  try {
    if (localStorage.getItem('slp-user-role') === 'ADMIN') return ''
    const token = localStorage.getItem('slp-access-token')
    if (!token) return ''
    return localStorage.getItem('slp-user-id') || token
  } catch {
    return ''
  }
}

function isValidPresetKey(key: unknown): key is FocusPresetKey {
  return key === 'focus25' || key === 'sprint15' || key === 'break5'
}

function presetByKey(key: FocusPresetKey): FocusPreset {
  return FOCUS_PRESETS.find((item) => item.key === key) ?? FOCUS_PRESETS[0]
}

function buildFinishMessage(key: FocusPresetKey): string {
  return key === 'break5'
    ? '休息时间结束，可以回到今日学习任务继续保持专注。'
    : '专注计时已结束！请在对应阅读、答题或复习界面完成真实学习操作后，再手动标记任务完成。'
}

function clearIntervalOnly() {
  if (timerHandle !== null) {
    clearInterval(timerHandle)
    timerHandle = null
  }
}

function removeStoredSnapshot() {
  if (typeof sessionStorage === 'undefined') return
  try {
    sessionStorage.removeItem(STORAGE_KEY)
  } catch {
    // 忽略受限存储异常
  }
}

function persistToStorage() {
  if (typeof sessionStorage === 'undefined') return
  const ownerKey = currentOwnerKey()
  if (!ownerKey) {
    removeStoredSnapshot()
    return
  }
  const isIdleDefault =
    !sessionActive.value &&
    !running.value &&
    !hasCompletedRound.value &&
    !finishedNotice.value &&
    remainingSeconds.value === presetByKey(selectedPresetKey.value).seconds
  if (isIdleDefault) {
    removeStoredSnapshot()
    return
  }
  const snapshot: StoredFocusSnapshot = {
    ownerKey,
    presetKey: selectedPresetKey.value,
    remainingSeconds: remainingSeconds.value,
    endTimeMs,
    running: running.value,
    sessionActive: sessionActive.value,
    hasCompletedRound: hasCompletedRound.value,
    finishedNotice: finishedNotice.value,
    selectedTaskId: selectedTaskId.value,
    userSelectedFreeFocus: userSelectedFreeFocus.value,
    collapsed: collapsed.value,
    customPosition: customPosition.value,
  }
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(snapshot))
  } catch {
    // 忽略配额异常
  }
}

const currentPreset = computed<FocusPreset>(() => presetByKey(selectedPresetKey.value))
const totalDurationSeconds = computed<number>(() => currentPreset.value.seconds)
const pendingTasks = computed<FocusablePlanTask[]>(() =>
  tasks.value.filter((item) => item.state === 'PENDING'),
)
const selectableTasks = computed<FocusablePlanTask[]>(() => {
  const pending = tasks.value.filter((item) => item.state === 'PENDING')
  const others = tasks.value.filter((item) => item.state !== 'PENDING')
  return [...pending, ...others]
})
const focusedTask = computed<FocusablePlanTask | null>(() => {
  if (selectedTaskId.value === null) return null
  return tasks.value.find((item) => item.id === selectedTaskId.value) ?? null
})
const focusedTaskTitle = computed<string>(() => focusedTask.value?.title ?? '')

const formattedClock = computed<string>(() => {
  const safe = Math.max(0, Math.floor(remainingSeconds.value))
  const mins = Math.floor(safe / 60)
  const secs = safe % 60
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
})

const progressPct = computed<number>(() => {
  const total = totalDurationSeconds.value || 1
  return Math.min(100, Math.max(0, Math.round(((total - remainingSeconds.value) / total) * 100)))
})

const phase = computed<FocusTimerPhase>(() => {
  if (running.value) return 'running'
  if (hasCompletedRound.value || Boolean(finishedNotice.value)) return 'completed'
  if (
    sessionActive.value ||
    (remainingSeconds.value > 0 && remainingSeconds.value < totalDurationSeconds.value)
  ) {
    return 'paused'
  }
  return 'idle'
})

const isActiveSession = computed<boolean>(() => phase.value !== 'idle')

function finishCountdown() {
  clearIntervalOnly()
  running.value = false
  sessionActive.value = true
  endTimeMs = null
  remainingSeconds.value = 0
  hasCompletedRound.value = true
  collapsed.value = false
  const preset = presetByKey(selectedPresetKey.value)
  if (!preset.isBreak) {
    recordFocusMinutes(Math.round(preset.seconds / 60))
    focusStatsVersion.value += 1
  }
  finishedNotice.value = buildFinishMessage(selectedPresetKey.value)
  persistToStorage()
}

function syncRemainingFromClock() {
  if (!running.value || endTimeMs === null) return
  const leftMs = Math.max(0, endTimeMs - Date.now())
  const nextSeconds = Math.ceil(leftMs / 1000)
  if (nextSeconds <= 0) {
    finishCountdown()
  } else {
    remainingSeconds.value = nextSeconds
    persistToStorage()
  }
}

function startIntervalLoop() {
  clearIntervalOnly()
  timerHandle = setInterval(() => {
    syncRemainingFromClock()
  }, 1000)
}

function pauseTicking() {
  if (running.value && endTimeMs !== null) {
    const leftMs = Math.max(0, endTimeMs - Date.now())
    remainingSeconds.value = Math.max(0, Math.ceil(leftMs / 1000))
  }
  clearIntervalOnly()
  endTimeMs = null
  running.value = false
  persistToStorage()
}

function startRunningFromCurrentRemaining() {
  if (remainingSeconds.value <= 0) {
    remainingSeconds.value = totalDurationSeconds.value
  }
  activeOwnerKey = currentOwnerKey()
  sessionActive.value = true
  hasCompletedRound.value = false
  finishedNotice.value = ''
  running.value = true
  endTimeMs = Date.now() + remainingSeconds.value * 1000
  startIntervalLoop()
  persistToStorage()
}

export function syncTasks(nextTasks: FocusablePlanTask[]) {
  tasks.value = Array.isArray(nextTasks) ? nextTasks.map((item) => ({ ...item })) : []
  if (!tasks.value.length) {
    if (!isActiveSession.value) {
      selectedTaskId.value = null
    }
    return
  }
  if (selectedTaskId.value !== null && tasks.value.some((item) => item.id === selectedTaskId.value)) {
    // 保留当前已绑定的任务（即使中途由 PENDING 变为 COMPLETED，也保留完成态正反馈）
    return
  }
  if (!userSelectedFreeFocus.value) {
    selectedTaskId.value = pendingTasks.value[0]?.id ?? null
  }
}

async function refreshTasksFromServer() {
  if (!currentOwnerKey()) return
  const api = learningApi as { studyPlanToday?: () => Promise<{ tasks?: FocusablePlanTask[] } | undefined> }
  if (typeof api?.studyPlanToday !== 'function') return
  const seq = ++refreshTasksSeq
  try {
    const latestPlan = await api.studyPlanToday()
    if (seq !== refreshTasksSeq) return
    if (latestPlan && Array.isArray(latestPlan.tasks)) {
      syncTasks(latestPlan.tasks)
    }
  } catch {
    // 后台刷新计划失败时保持现有任务快照，不打断专注计时
  }
}

function selectTask(taskId: number | null) {
  selectedTaskId.value = taskId
  userSelectedFreeFocus.value = taskId === null
  verificationFeedback.value = null
  persistToStorage()
}

function selectPreset(key: FocusPresetKey) {
  ensureListenersRegistered()
  if (key === selectedPresetKey.value && (running.value || phase.value === 'idle')) {
    return
  }
  const wasRunning = running.value
  pauseTicking()
  selectedPresetKey.value = key
  hasCompletedRound.value = false
  finishedNotice.value = ''
  verificationFeedback.value = null
  remainingSeconds.value = presetByKey(key).seconds
  if (wasRunning) {
    startRunningFromCurrentRemaining()
  } else {
    persistToStorage()
  }
}

function toggleRun() {
  ensureListenersRegistered()
  if (running.value) {
    pauseTicking()
    return
  }
  startRunningFromCurrentRemaining()
}

function choosePresetForMinutes(minutes?: number): FocusPresetKey {
  return typeof minutes === 'number' && minutes > 0 && minutes <= 15 ? 'sprint15' : 'focus25'
}

function startFocusForTask(task: FocusablePlanTask): FocusPresetKey {
  ensureListenersRegistered()
  if (!tasks.value.some((item) => item.id === task.id)) {
    tasks.value = [{ ...task }, ...tasks.value]
  }
  const chosenPreset = choosePresetForMinutes(task.minutes)
  pauseTicking()
  selectedPresetKey.value = chosenPreset
  selectedTaskId.value = task.id
  userSelectedFreeFocus.value = false
  verificationFeedback.value = null
  collapsed.value = false
  remainingSeconds.value = presetByKey(chosenPreset).seconds
  startRunningFromCurrentRemaining()
  return chosenPreset
}

function startBreak() {
  ensureListenersRegistered()
  pauseTicking()
  selectedPresetKey.value = 'break5'
  verificationFeedback.value = null
  collapsed.value = false
  remainingSeconds.value = presetByKey('break5').seconds
  startRunningFromCurrentRemaining()
}

function startNextFocusRound() {
  ensureListenersRegistered()
  pauseTicking()
  const current = focusedTask.value
  let nextTask: FocusablePlanTask | null = current && current.state === 'PENDING' ? current : null
  if (!nextTask && !userSelectedFreeFocus.value) {
    nextTask = pendingTasks.value[0] ?? null
  }
  selectedTaskId.value = nextTask ? nextTask.id : null
  const chosenPreset = nextTask ? choosePresetForMinutes(nextTask.minutes) : 'focus25'
  selectedPresetKey.value = chosenPreset
  verificationFeedback.value = null
  collapsed.value = false
  remainingSeconds.value = presetByKey(chosenPreset).seconds
  startRunningFromCurrentRemaining()
}

async function completeFocusedTask(): Promise<boolean> {
  const target = focusedTask.value
  if (!target || verifyingTask.value) return false
  if (target.state === 'COMPLETED') {
    verificationFeedback.value = {
      kind: 'success',
      message: `「${target.title}」已完成核验。`,
      taskPath: target.path,
      taskTitle: target.title,
    }
    return true
  }
  const api = learningApi as {
    updateStudyPlanTask?: (taskId: number, action: 'COMPLETE' | 'SKIP') => Promise<unknown>
  }
  if (typeof api?.updateStudyPlanTask !== 'function') return false

  verifyingTask.value = true
  verificationFeedback.value = null
  try {
    await api.updateStudyPlanTask(target.id, 'COMPLETE')
    tasks.value = tasks.value.map((item) =>
      item.id === target.id ? { ...item, state: 'COMPLETED' } : item,
    )
    await refreshTasksFromServer()
    if (typeof window !== 'undefined') {
      isDispatchingInternalLearningChange = true
      try {
        window.dispatchEvent(new Event('learning:changed'))
      } finally {
        isDispatchingInternalLearningChange = false
      }
    }
    verificationFeedback.value = {
      kind: 'success',
      message: `已核验完成「${target.title}」，可休息 5 分钟或继续下一项任务。`,
      taskPath: target.path,
      taskTitle: target.title,
    }
    return true
  } catch (cause) {
    const err = cause as {
      response?: { status?: number; data?: { message?: string; detail?: string } }
    }
    const msg =
      err.response?.data?.message ||
      err.response?.data?.detail ||
      '请先完成对应课程阅读、正确作答或复习，再标记计划任务完成'
    verificationFeedback.value = {
      kind: err.response?.status === 409 ? 'blocked' : 'error',
      message: msg,
      taskPath: target.path,
      taskTitle: target.title,
    }
    return false
  } finally {
    verifyingTask.value = false
  }
}

function clearVerificationFeedback() {
  verificationFeedback.value = null
}

function resetTimer() {
  clearIntervalOnly()
  endTimeMs = null
  running.value = false
  sessionActive.value = false
  hasCompletedRound.value = false
  finishedNotice.value = ''
  verificationFeedback.value = null
  collapsed.value = false
  remainingSeconds.value = totalDurationSeconds.value
  removeStoredSnapshot()
}

function setCollapsed(value: boolean) {
  collapsed.value = Boolean(value)
  persistToStorage()
}

function toggleCollapsed() {
  setCollapsed(!collapsed.value)
}

function setCustomPosition(pos: FocusWidgetPosition | null) {
  customPosition.value = pos ? { left: Math.round(pos.left), top: Math.round(pos.top) } : null
  persistToStorage()
}

export function resetFocusTimer() {
  refreshTasksSeq++
  clearIntervalOnly()
  endTimeMs = null
  activeOwnerKey = ''
  selectedPresetKey.value = 'focus25'
  tasks.value = []
  selectedTaskId.value = null
  userSelectedFreeFocus.value = false
  remainingSeconds.value = 25 * 60
  running.value = false
  sessionActive.value = false
  hasCompletedRound.value = false
  finishedNotice.value = ''
  collapsed.value = false
  customPosition.value = null
  verifyingTask.value = false
  verificationFeedback.value = null
  removeStoredSnapshot()
}

export function restoreFocusTimerFromStorage() {
  ensureListenersRegistered()
  if (typeof sessionStorage === 'undefined') return
  const ownerKey = currentOwnerKey()
  if (!ownerKey) {
    removeStoredSnapshot()
    return
  }
  let parsed: StoredFocusSnapshot | null = null
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return
    parsed = JSON.parse(raw) as StoredFocusSnapshot
  } catch {
    removeStoredSnapshot()
    return
  }
  if (!parsed || parsed.ownerKey !== ownerKey || !isValidPresetKey(parsed.presetKey)) {
    removeStoredSnapshot()
    return
  }

  clearIntervalOnly()
  activeOwnerKey = ownerKey
  selectedPresetKey.value = parsed.presetKey
  selectedTaskId.value = typeof parsed.selectedTaskId === 'number' ? parsed.selectedTaskId : null
  userSelectedFreeFocus.value = Boolean(parsed.userSelectedFreeFocus)
  collapsed.value = Boolean(parsed.collapsed)
  customPosition.value =
    parsed.customPosition &&
    typeof parsed.customPosition.left === 'number' &&
    typeof parsed.customPosition.top === 'number'
      ? { left: parsed.customPosition.left, top: parsed.customPosition.top }
      : null

  if (parsed.running && typeof parsed.endTimeMs === 'number') {
    sessionActive.value = true
    const leftMs = parsed.endTimeMs - Date.now()
    if (leftMs <= 0) {
      finishCountdown()
    } else {
      endTimeMs = parsed.endTimeMs
      remainingSeconds.value = Math.ceil(leftMs / 1000)
      hasCompletedRound.value = false
      finishedNotice.value = ''
      running.value = true
      startIntervalLoop()
    }
  } else {
    endTimeMs = null
    running.value = false
    hasCompletedRound.value = Boolean(parsed.hasCompletedRound)
    finishedNotice.value = typeof parsed.finishedNotice === 'string' ? parsed.finishedNotice : ''
    const maxSecs = presetByKey(parsed.presetKey).seconds
    remainingSeconds.value =
      typeof parsed.remainingSeconds === 'number' && parsed.remainingSeconds >= 0
        ? Math.min(maxSecs, Math.floor(parsed.remainingSeconds))
        : maxSecs
    sessionActive.value = Boolean(
      parsed.sessionActive ||
        hasCompletedRound.value ||
        finishedNotice.value ||
        remainingSeconds.value < maxSecs,
    )
  }

  if (selectedTaskId.value !== null && tasks.value.length === 0) {
    void refreshTasksFromServer()
  }
}

function onAccountBoundaryCheck() {
  const nextOwner = currentOwnerKey()
  focusStatsVersion.value += 1
  if (!nextOwner || (activeOwnerKey && nextOwner !== activeOwnerKey)) {
    resetFocusTimer()
    return
  }
  activeOwnerKey = nextOwner
}

function onStorageChange(event: StorageEvent) {
  if (
    event.key === null ||
    event.key === 'slp-access-token' ||
    event.key === 'slp-user-id' ||
    event.key === 'slp-user-role'
  ) {
    onAccountBoundaryCheck()
  }
}

function onVisibilityChange() {
  if (typeof document !== 'undefined' && !document.hidden) {
    syncRemainingFromClock()
  }
}

function onExternalLearningChanged() {
  if (isDispatchingInternalLearningChange) return
  if (isActiveSession.value || tasks.value.length > 0) {
    void refreshTasksFromServer()
  }
}

function ensureListenersRegistered() {
  if (listenersRegistered || typeof window === 'undefined') return
  listenersRegistered = true
  window.addEventListener('session:changed', onAccountBoundaryCheck)
  window.addEventListener('storage', onStorageChange)
  window.addEventListener('learning:changed', onExternalLearningChanged)
  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', onVisibilityChange)
  }
}

ensureListenersRegistered()
restoreFocusTimerFromStorage()

export function useFocusTimer() {
  ensureListenersRegistered()
  return {
    presets: FOCUS_PRESETS,
    selectedPresetKey,
    currentPreset,
    tasks,
    pendingTasks,
    selectableTasks,
    selectedTaskId,
    focusedTask,
    focusedTaskTitle,
    remainingSeconds,
    totalDurationSeconds,
    formattedClock,
    progressPct,
    running,
    phase,
    isActiveSession,
    finishedNotice,
    collapsed,
    customPosition,
    verifyingTask,
    verificationFeedback,
    focusMinutesSummary,
    hasVisibleInlineHost,
    setInlineHostVisible,
    syncTasks,
    selectTask,
    selectPreset,
    toggleRun,
    startFocusForTask,
    startBreak,
    startNextFocusRound,
    completeFocusedTask,
    clearVerificationFeedback,
    resetTimer,
    setCollapsed,
    toggleCollapsed,
    setCustomPosition,
  }
}
