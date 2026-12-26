import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const learning = vi.hoisted(() => ({
  studyPlanToday: vi.fn(),
  updateStudyPlanTask: vi.fn(),
}))

vi.mock('../api/client', () => ({ learningApi: learning }))

import {
  resetFocusTimer,
  restoreFocusTimerFromStorage,
  useFocusTimer,
  type FocusablePlanTask,
} from './useFocusTimer'

const sampleTasks: FocusablePlanTask[] = [
  {
    id: 4,
    type: 'READING',
    title: '阅读需求分析',
    detail: '软件工程 · 第一章',
    minutes: 15,
    state: 'PENDING',
    path: '/courses?courseId=1&sectionId=101',
  },
  {
    id: 5,
    type: 'PRACTICE',
    title: '黑盒测试专项题',
    detail: '软件测试 · 第二章',
    minutes: 25,
    state: 'PENDING',
    path: '/practice?courseId=2',
  },
]

beforeEach(() => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-12-24T10:00:00Z'))
  vi.resetAllMocks()
  localStorage.clear()
  sessionStorage.clear()
  localStorage.setItem('slp-access-token', 'token-student-a')
  localStorage.setItem('slp-user-id', '101')
  localStorage.setItem('slp-user-role', 'STUDENT')
  resetFocusTimer()
})

afterEach(() => {
  resetFocusTimer()
  vi.useRealTimers()
})

describe('useFocusTimer global singleton & closure logic', () => {
  it('stays accurate via wall-clock endTimeMs even when background tab throttling skips interval callbacks', () => {
    const timer = useFocusTimer()
    timer.syncTasks(sampleTasks)
    timer.toggleRun()
    expect(timer.phase.value).toBe('running')
    expect(timer.isActiveSession.value).toBe(true)

    // 模拟浏览器后台标签页挂起 95 秒，期间未逐秒触发递减，唤醒时按墙钟校准
    vi.setSystemTime(new Date('2026-12-24T10:01:35Z'))
    document.dispatchEvent(new Event('visibilitychange'))

    expect(timer.remainingSeconds.value).toBe(25 * 60 - 95)
    expect(timer.formattedClock.value).toBe('23:25')
  })

  it('recovers an active countdown across F5 reload for the same user and rejects cross-user or ADMIN snapshots', () => {
    const timer = useFocusTimer()
    timer.startFocusForTask(sampleTasks[0])
    expect(timer.selectedPresetKey.value).toBe('sprint15')
    expect(timer.selectedTaskId.value).toBe(4)

    // 模拟页面刷新前保存的快照在 40 秒后恢复
    const rawSnapshot = sessionStorage.getItem('slp:focus-timer:v1')
    expect(rawSnapshot).toBeTruthy()
    resetFocusTimer()
    sessionStorage.setItem('slp:focus-timer:v1', rawSnapshot!)
    vi.setSystemTime(new Date('2026-12-24T10:00:40Z'))

    restoreFocusTimerFromStorage()
    expect(timer.running.value).toBe(true)
    expect(timer.selectedPresetKey.value).toBe('sprint15')
    expect(timer.selectedTaskId.value).toBe(4)
    expect(timer.remainingSeconds.value).toBe(15 * 60 - 40)

    // 切换为另一名学生或收到 session:changed 时必须彻底清零，严禁跨账号串状态
    localStorage.setItem('slp-user-id', '202')
    localStorage.setItem('slp-access-token', 'token-student-b')
    window.dispatchEvent(new Event('session:changed'))

    expect(timer.phase.value).toBe('idle')
    expect(timer.isActiveSession.value).toBe(false)
    expect(timer.selectedTaskId.value).toBeNull()
    expect(sessionStorage.getItem('slp:focus-timer:v1')).toBeNull()
  })

  it('verifies bound task honestly against backend (409 blocked vs 200 completed) and transitions focus -> break5 -> next pending task', async () => {
    const timer = useFocusTimer()
    timer.syncTasks(structuredClone(sampleTasks))
    timer.startFocusForTask(sampleTasks[0])

    // 倒计时归零，进入 completed 态（自动展开，绝不伪造任务完成）
    timer.setCollapsed(true)
    vi.advanceTimersByTime(15 * 60 * 1000)
    expect(timer.phase.value).toBe('completed')
    expect(timer.collapsed.value).toBe(false)
    expect(timer.focusedTask.value?.state).toBe('PENDING')

    // 未完成课程阅读时点击核验，后端返回 409，保留 PENDING 并给出带跳转路径的诚实提示
    learning.updateStudyPlanTask.mockRejectedValueOnce({
      response: {
        status: 409,
        data: { message: '请先完成对应课程阅读，再标记计划任务完成' },
      },
    })
    const blockedOk = await timer.completeFocusedTask()
    expect(blockedOk).toBe(false)
    expect(timer.verificationFeedback.value).toEqual(
      expect.objectContaining({
        kind: 'blocked',
        message: '请先完成对应课程阅读，再标记计划任务完成',
        taskPath: '/courses?courseId=1&sectionId=101',
      }),
    )

    // 学生完成阅读后再次点击核验，后端通过并刷新今日计划
    const updatedTasks = [
      { ...sampleTasks[0], state: 'COMPLETED' },
      { ...sampleTasks[1], state: 'PENDING' },
    ]
    learning.updateStudyPlanTask.mockResolvedValueOnce(updatedTasks[0])
    learning.studyPlanToday.mockResolvedValueOnce({
      id: 1,
      date: '2026-12-24',
      budgetMinutes: 45,
      tasks: updatedTasks,
    })
    const completedOk = await timer.completeFocusedTask()
    expect(completedOk).toBe(true)
    expect(timer.focusedTask.value?.state).toBe('COMPLETED')
    expect(timer.verificationFeedback.value?.kind).toBe('success')

    // 一键切入 5 分钟休息 -> 休息结束后一键进入下一条待办任务（id=5, 25 分钟）
    timer.startBreak()
    expect(timer.selectedPresetKey.value).toBe('break5')
    expect(timer.phase.value).toBe('running')
    vi.advanceTimersByTime(5 * 60 * 1000)
    expect(timer.phase.value).toBe('completed')

    timer.startNextFocusRound()
    expect(timer.phase.value).toBe('running')
    expect(timer.selectedTaskId.value).toBe(5)
    expect(timer.selectedPresetKey.value).toBe('focus25')
  })

  it('refreshes task completion state when learning:changed fires on another page', async () => {
    const timer = useFocusTimer()
    timer.syncTasks(structuredClone(sampleTasks))
    timer.startFocusForTask(sampleTasks[0])

    learning.studyPlanToday.mockResolvedValueOnce({
      id: 1,
      date: '2026-12-24',
      budgetMinutes: 45,
      tasks: [
        { ...sampleTasks[0], state: 'COMPLETED' },
        { ...sampleTasks[1], state: 'PENDING' },
      ],
    })

    window.dispatchEvent(new Event('learning:changed'))
    await Promise.resolve()
    await Promise.resolve()

    expect(learning.studyPlanToday).toHaveBeenCalledTimes(1)
    expect(timer.focusedTask.value?.state).toBe('COMPLETED')
  })

  it('continues counting down and keeps session active when switching from 25m focus to 15m sprint while running', () => {
    const timer = useFocusTimer()
    expect(timer.selectedPresetKey.value).toBe('focus25')

    timer.toggleRun()
    vi.advanceTimersByTime(3000)
    expect(timer.formattedClock.value).toBe('24:57')
    expect(timer.running.value).toBe(true)

    // 运行中切换到 15 分钟短冲：必须无缝从 15:00 继续倒计时，绝不中断或回退为 idle
    timer.selectPreset('sprint15')
    expect(timer.selectedPresetKey.value).toBe('sprint15')
    expect(timer.running.value).toBe(true)
    expect(timer.phase.value).toBe('running')
    expect(timer.isActiveSession.value).toBe(true)
    expect(timer.formattedClock.value).toBe('15:00')
    expect(sessionStorage.getItem('slp:focus-timer:v1')).not.toBeNull()

    vi.advanceTimersByTime(2000)
    expect(timer.formattedClock.value).toBe('14:58')

    // 运行中重复点击当前已激活的预设，不得误清已有倒计时进度
    timer.selectPreset('sprint15')
    expect(timer.formattedClock.value).toBe('14:58')
    expect(timer.running.value).toBe(true)
  })

  it('retains paused active session when switching preset while paused until explicit resetTimer', () => {
    const timer = useFocusTimer()
    timer.toggleRun()
    vi.advanceTimersByTime(5000)
    timer.toggleRun()
    expect(timer.phase.value).toBe('paused')
    expect(timer.isActiveSession.value).toBe(true)

    // 暂停态切换预设：保持 paused 激活态（悬浮窗不消失），直到用户显式点击重置
    timer.selectPreset('sprint15')
    expect(timer.running.value).toBe(false)
    expect(timer.formattedClock.value).toBe('15:00')
    expect(timer.phase.value).toBe('paused')
    expect(timer.isActiveSession.value).toBe(true)
    expect(sessionStorage.getItem('slp:focus-timer:v1')).not.toBeNull()

    timer.resetTimer()
    expect(timer.phase.value).toBe('idle')
    expect(timer.isActiveSession.value).toBe(false)
    expect(sessionStorage.getItem('slp:focus-timer:v1')).toBeNull()
  })
})
