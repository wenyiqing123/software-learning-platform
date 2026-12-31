import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import type { CheckinActionResult, CheckinSummary } from '../api/types'
import { resetCheckinState, useCheckinState } from './useCheckinState'

const clientMocks = vi.hoisted(() => ({
  checkinSummary: vi.fn(),
  checkinToday: vi.fn(),
  apiError: vi.fn((_err: unknown, fallback = '请求未完成，请稍后重试') => fallback),
}))

vi.mock('../api/client', () => ({
  learningApi: {
    checkinSummary: clientMocks.checkinSummary,
    checkinToday: clientMocks.checkinToday,
  },
  apiError: clientMocks.apiError,
}))

function buildSummary(overrides: Partial<CheckinSummary> = {}): CheckinSummary {
  return {
    today: '2026-12-31',
    month: '2026-12',
    checkedInToday: false,
    qualifiedToday: false,
    qualifiedReason: null,
    todayPointsEarned: 0,
    totalPoints: 20,
    totalCheckinDays: 4,
    totalQualifiedDays: 1,
    currentStreak: 2,
    longestStreak: 3,
    streakAtRisk: true,
    dailyTip: '每天完成一个小节即可保持学习节奏。',
    days: [],
    weekDays: [],
    badges: [],
    nextBadge: null,
    ...overrides,
  }
}

function buildActionResult(overrides: Partial<CheckinActionResult> = {}): CheckinActionResult {
  return {
    alreadyCheckedIn: false,
    pointsAwarded: 5,
    newlyUnlockedBadges: [
      {
        code: 'FIRST_CHECKIN',
        name: '初启知序',
        description: '完成首次每日签到',
        unlocked: true,
        unlockedAt: '2026-12-31T09:00:00',
        progressCurrent: 1,
        progressTarget: 1,
      },
    ],
    summary: buildSummary({
      checkedInToday: true,
      todayPointsEarned: 5,
      totalPoints: 25,
      totalCheckinDays: 5,
      currentStreak: 3,
      streakAtRisk: false,
    }),
    ...overrides,
  }
}

describe('useCheckinState', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetCheckinState()
    localStorage.clear()
    localStorage.setItem('slp-access-token', 'student-jwt-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    window.history.pushState({}, '', '/dashboard')
  })

  afterEach(() => {
    resetCheckinState()
    localStorage.clear()
    window.history.pushState({}, '', '/')
    vi.useRealTimers()
  })

  it('fetches check-in summary via refresh and respects optional month parameter', async () => {
    const december = buildSummary({ month: '2026-12', totalPoints: 30 })
    const november = buildSummary({ month: '2026-11', totalPoints: 15 })
    clientMocks.checkinSummary
      .mockResolvedValueOnce(december)
      .mockResolvedValueOnce(november)

    const state = useCheckinState()
    const first = await state.refresh()
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(1, undefined)
    expect(first).toEqual(december)
    expect(state.summary.value).toEqual(december)
    expect(state.activeMonth.value).toBe('')
    expect(state.loading.value).toBe(false)
    expect(state.error.value).toBe('')

    const second = await state.refresh('2026-11')
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(2, '2026-11')
    expect(second).toEqual(november)
    expect(state.summary.value).toEqual(november)
    expect(state.activeMonth.value).toBe('2026-11')
  })

  it('calls checkinToday and updates summary and lastReward', async () => {
    const actionResult = buildActionResult()
    clientMocks.checkinToday.mockResolvedValueOnce(actionResult)

    const state = useCheckinState()
    const result = await state.checkInToday()

    expect(clientMocks.checkinToday).toHaveBeenCalledTimes(1)
    expect(result).toEqual(actionResult)
    expect(state.summary.value).toEqual(actionResult.summary)
    expect(state.lastReward.value).toEqual(actionResult)
    expect(state.submitting.value).toBe(false)
    expect(state.error.value).toBe('')

    state.clearLastReward()
    expect(state.lastReward.value).toBeNull()
  })

  it('ignores stale out-of-order refresh responses using generation guard', async () => {
    let resolveOld!: (value: CheckinSummary) => void
    let resolveNew!: (value: CheckinSummary) => void
    const oldPromise = new Promise<CheckinSummary>((resolve) => {
      resolveOld = resolve
    })
    const newPromise = new Promise<CheckinSummary>((resolve) => {
      resolveNew = resolve
    })
    clientMocks.checkinSummary.mockImplementation((month?: string) => {
      if (month === '2026-10') return oldPromise
      if (month === '2026-12') return newPromise
      return Promise.resolve(buildSummary({ month: month || '2026-12' }))
    })

    const state = useCheckinState()
    const oldRefresh = state.refresh('2026-10')
    const newRefresh = state.refresh('2026-12')

    const latestSummary = buildSummary({ month: '2026-12', totalPoints: 88 })
    resolveNew(latestSummary)
    await newRefresh
    expect(state.summary.value).toEqual(latestSummary)
    expect(state.loading.value).toBe(false)

    resolveOld(buildSummary({ month: '2026-10', totalPoints: 10 }))
    await oldRefresh
    expect(state.summary.value).toEqual(latestSummary)
    expect(state.activeMonth.value).toBe('2026-12')
  })

  it('clears previous summary and lastReward immediately on session:changed and refetches for new student', async () => {
    const oldUserSummary = buildSummary({ totalPoints: 99, currentStreak: 7 })
    const oldReward = buildActionResult({ summary: oldUserSummary })
    const nextUserSummary = buildSummary({ totalPoints: 5, currentStreak: 1 })
    let resolveNext!: (value: CheckinSummary) => void
    const nextPromise = new Promise<CheckinSummary>((resolve) => {
      resolveNext = resolve
    })

    clientMocks.checkinToday.mockResolvedValueOnce(oldReward)
    clientMocks.checkinSummary.mockReturnValueOnce(nextPromise)

    const state = useCheckinState()
    await state.checkInToday()
    expect(state.summary.value?.totalPoints).toBe(99)
    expect(state.lastReward.value).toEqual(oldReward)

    // 切换学生账号后，旧账号状态必须在新请求返回前立即清空
    localStorage.setItem('slp-access-token', 'another-student-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    window.dispatchEvent(new Event('session:changed'))

    expect(state.summary.value).toBeNull()
    expect(state.lastReward.value).toBeNull()
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(1)

    resolveNext(nextUserSummary)
    await flushPromises()
    expect(state.summary.value).toEqual(nextUserSummary)

    // 退出登录后立即清空且不再发起请求
    localStorage.removeItem('slp-access-token')
    localStorage.removeItem('slp-user-role')
    window.dispatchEvent(new Event('session:changed'))
    expect(state.summary.value).toBeNull()
    expect(state.lastReward.value).toBeNull()
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(1)
  })

  it('debounces learning:changed refreshes by 1500ms', async () => {
    vi.useFakeTimers()
    const updated = buildSummary({ month: '2026-11', qualifiedToday: true, qualifiedReason: 'READING' })
    clientMocks.checkinSummary
      .mockResolvedValueOnce(buildSummary({ month: '2026-11' }))
      .mockResolvedValueOnce(updated)

    const state = useCheckinState()
    await state.refresh('2026-11')
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(1)

    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(1000)
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(1)

    // 1000ms 时再次触发应重置 1500ms 防抖窗口
    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(1499)
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1)
    await flushPromises()
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(2)
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(2, undefined)
    expect(state.summary.value).toEqual(updated)
  })

  it('skips requests when token is missing, role is ADMIN, or pathname is /experiment-run', async () => {
    vi.useFakeTimers()
    const state = useCheckinState()

    // 1. 无 access token
    localStorage.removeItem('slp-access-token')
    expect(await state.refresh()).toBeNull()
    expect(await state.checkInToday()).toBeNull()
    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(2000)

    // 2. 管理员角色
    localStorage.setItem('slp-access-token', 'admin-jwt-token')
    localStorage.setItem('slp-user-role', 'ADMIN')
    expect(await state.refresh()).toBeNull()
    expect(await state.checkInToday()).toBeNull()
    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(2000)

    // 3. 对照实验运行页 /experiment-run 与尾斜杠 /experiment-run/
    localStorage.setItem('slp-access-token', 'student-jwt-token')
    localStorage.setItem('slp-user-role', 'STUDENT')
    window.history.pushState({}, '', '/experiment-run')
    expect(await state.refresh()).toBeNull()
    expect(await state.checkInToday()).toBeNull()
    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(2000)

    window.history.pushState({}, '', '/experiment-run/')
    expect(await state.refresh()).toBeNull()
    expect(await state.checkInToday()).toBeNull()
    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(2000)

    expect(clientMocks.checkinSummary).not.toHaveBeenCalled()
    expect(clientMocks.checkinToday).not.toHaveBeenCalled()
  })

  it('skips requests safely when localStorage throws', async () => {
    const spy = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('storage unavailable')
    })
    try {
      const state = useCheckinState()
      expect(await state.refresh()).toBeNull()
      expect(await state.checkInToday()).toBeNull()
      expect(clientMocks.checkinSummary).not.toHaveBeenCalled()
      expect(clientMocks.checkinToday).not.toHaveBeenCalled()
    } finally {
      spy.mockRestore()
    }
  })

  it('keeps reward and skips debounce refresh when learning:changed fires during in-flight checkInToday', async () => {
    vi.useFakeTimers()
    let resolveStaleRefresh!: (value: CheckinSummary) => void
    let resolveCheckin!: (value: CheckinActionResult) => void
    const staleRefreshPromise = new Promise<CheckinSummary>((resolve) => {
      resolveStaleRefresh = resolve
    })
    const checkinPromise = new Promise<CheckinActionResult>((resolve) => {
      resolveCheckin = resolve
    })

    clientMocks.checkinSummary.mockReturnValueOnce(staleRefreshPromise)
    clientMocks.checkinToday.mockReturnValueOnce(checkinPromise)

    const state = useCheckinState()
    const staleRefresh = state.refresh('2026-12')
    const actionPromise = state.checkInToday()

    // 签到提交在飞期间触发 learning:changed 并跨越 1500ms 防抖窗口，不应发起新的刷新
    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(2000)
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(1)

    // 签到提交完成应保留奖励结果，且递增 requestSeq 丢弃稍后到达的旧 refresh 响应
    const actionResult = buildActionResult()
    resolveCheckin(actionResult)
    const returned = await actionPromise
    expect(returned).toEqual(actionResult)
    expect(state.lastReward.value).toEqual(actionResult)
    expect(state.summary.value).toEqual(actionResult.summary)
    expect(state.loading.value).toBe(false)
    expect(state.submitting.value).toBe(false)

    resolveStaleRefresh(buildSummary({ month: '2026-12', checkedInToday: false, totalPoints: 20 }))
    await staleRefresh
    expect(state.summary.value).toEqual(actionResult.summary)
  })

  it('does not discard checkInToday reward when a concurrent refresh starts while submitting', async () => {
    let resolveCheckin!: (value: CheckinActionResult) => void
    const checkinPromise = new Promise<CheckinActionResult>((resolve) => {
      resolveCheckin = resolve
    })
    clientMocks.checkinToday.mockReturnValueOnce(checkinPromise)
    clientMocks.checkinSummary.mockResolvedValueOnce(buildSummary({ month: '2026-12', totalPoints: 20 }))

    const state = useCheckinState()
    const actionPromise = state.checkInToday()
    await state.refresh('2026-12')

    const actionResult = buildActionResult()
    resolveCheckin(actionResult)
    const returned = await actionPromise

    expect(returned).toEqual(actionResult)
    expect(state.lastReward.value).toEqual(actionResult)
    expect(state.summary.value).toEqual(actionResult.summary)
  })

  it('syncs activeMonth to res.summary.month when checking in from a historical month', async () => {
    clientMocks.checkinSummary.mockResolvedValueOnce(buildSummary({ month: '2026-11', totalPoints: 15 }))
    clientMocks.checkinToday.mockResolvedValueOnce(
      buildActionResult({
        summary: buildSummary({ month: '2026-12', checkedInToday: true, totalPoints: 25 }),
      }),
    )

    const state = useCheckinState()
    await state.refresh('2026-11')
    expect(state.activeMonth.value).toBe('2026-11')

    await state.checkInToday()
    expect(state.activeMonth.value).toBe('2026-12')
    expect(state.summary.value?.month).toBe('2026-12')
  })

  it('fetches historical month via fetchMonthSummary without mutating global summary or activeMonth', async () => {
    const december = buildSummary({ month: '2026-12', totalPoints: 30, currentStreak: 4 })
    const november = buildSummary({ month: '2026-11', totalPoints: 12, currentStreak: 1 })
    clientMocks.checkinSummary
      .mockResolvedValueOnce(december)
      .mockResolvedValueOnce(november)

    const state = useCheckinState()
    await state.refresh()
    expect(state.summary.value).toEqual(december)
    expect(state.activeMonth.value).toBe('')

    const hist = await state.fetchMonthSummary('2026-11')
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(2, '2026-11')
    expect(hist).toEqual(november)
    // 全局单例仍停留在当月，未被历史月份查询污染
    expect(state.summary.value).toEqual(december)
    expect(state.activeMonth.value).toBe('')

    // 切号或退出后，在飞的 fetchMonthSummary 响应应被丢弃
    let resolveStale!: (value: CheckinSummary) => void
    clientMocks.checkinSummary.mockReturnValueOnce(new Promise((resolve) => { resolveStale = resolve }))
    const stalePromise = state.fetchMonthSummary('2026-10')
    resetCheckinState()
    resolveStale(buildSummary({ month: '2026-10', totalPoints: 5 }))
    expect(await stalePromise).toBeNull()

    // 非学生或 /experiment-run 守卫下直接返回 null 且不发请求
    localStorage.setItem('slp-user-role', 'ADMIN')
    expect(await state.fetchMonthSummary('2026-09')).toBeNull()
    expect(clientMocks.checkinSummary).toHaveBeenCalledTimes(3)
  })

  it('sets error and resets loading and submitting on API failures', async () => {
    clientMocks.checkinSummary.mockRejectedValueOnce(new Error('network error'))
    clientMocks.checkinToday.mockRejectedValueOnce(new Error('server error'))

    const state = useCheckinState()
    expect(await state.refresh()).toBeNull()
    expect(state.loading.value).toBe(false)
    expect(state.error.value).toBe('签到状态加载失败，请稍后重试')

    expect(await state.checkInToday()).toBeNull()
    expect(state.submitting.value).toBe(false)
    expect(state.error.value).toBe('签到未完成，请稍后重试')
  })

  it('does not lock activeMonth on parameterless refresh so subsequent refresh and learning:changed omit month', async () => {
    vi.useFakeTimers()
    const december = buildSummary({ month: '2026-12', totalPoints: 20 })
    const january = buildSummary({ month: '2027-01', today: '2027-01-01', totalPoints: 25 })
    clientMocks.checkinSummary
      .mockResolvedValueOnce(december)
      .mockResolvedValueOnce(january)
      .mockResolvedValueOnce(january)

    const state = useCheckinState()
    await state.refresh()
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(1, undefined)
    expect(state.activeMonth.value).toBe('')

    // 跨午夜后无参刷新仍应传 undefined，让后端返回最新月份
    await state.refresh()
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(2, undefined)
    expect(state.summary.value?.month).toBe('2027-01')
    expect(state.activeMonth.value).toBe('')

    window.dispatchEvent(new Event('learning:changed'))
    await vi.advanceTimersByTimeAsync(1500)
    await flushPromises()
    expect(clientMocks.checkinSummary).toHaveBeenNthCalledWith(3, undefined)
  })

  it('leaves activeMonth unchanged when explicit refresh(month) rejects', async () => {
    clientMocks.checkinSummary
      .mockResolvedValueOnce(buildSummary({ month: '2026-12', totalPoints: 20 }))
      .mockRejectedValueOnce(new Error('network error'))

    const state = useCheckinState()
    await state.refresh('2026-12')
    expect(state.activeMonth.value).toBe('2026-12')

    const failed = await state.refresh('2026-11')
    expect(failed).toBeNull()
    expect(state.activeMonth.value).toBe('2026-12')
    expect(state.error.value).toBe('签到状态加载失败，请稍后重试')
  })

  it('clears error set by an earlier failed refresh when checkInToday succeeds', async () => {
    let rejectRefresh!: (reason?: unknown) => void
    let resolveCheckin!: (value: CheckinActionResult) => void
    clientMocks.checkinSummary.mockReturnValueOnce(new Promise((_, reject) => {
      rejectRefresh = reject
    }))
    clientMocks.checkinToday.mockReturnValueOnce(new Promise((resolve) => {
      resolveCheckin = resolve
    }))

    const state = useCheckinState()
    const refreshPromise = state.refresh()
    const checkinPromise = state.checkInToday()

    // 在飞 refresh 先失败写入 error，随后签到提交成功必须清空该过期错误并保留奖励
    rejectRefresh(new Error('temporary error'))
    await refreshPromise
    expect(state.error.value).toBe('签到状态加载失败，请稍后重试')

    const actionResult = buildActionResult()
    resolveCheckin(actionResult)
    const returned = await checkinPromise

    expect(returned).toEqual(actionResult)
    expect(state.error.value).toBe('')
    expect(state.lastReward.value).toEqual(actionResult)
    expect(state.summary.value).toEqual(actionResult.summary)
  })
})
