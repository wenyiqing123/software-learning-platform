import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope } from 'vue'
import { formatBytes, useObservableProgress } from './useObservableProgress'

describe('useObservableProgress', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: false,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('prevents flicker for fast requests completing within 150ms', async () => {
    const scope = effectScope()
    const ctrl = scope.run(() => useObservableProgress({ delayMs: 150 }))!

    ctrl.start({ label: '快速导出' })
    ctrl.setPercent(45)
    expect(ctrl.visible.value).toBe(false)

    await vi.advanceTimersByTimeAsync(100)
    ctrl.complete({ label: '导出完成' })

    expect(ctrl.visible.value).toBe(false)
    expect(ctrl.status.value).toBe('completed')
    expect(ctrl.displayProgress.value).toBe(100)

    await vi.advanceTimersByTimeAsync(500)
    expect(ctrl.visible.value).toBe(false)
    scope.stop()
  })

  it('smoothly interpolates displayProgress via rAF without jumping or fabricating progress', async () => {
    const scope = effectScope()
    const ctrl = scope.run(() => useObservableProgress({ delayMs: 150, completeHoldMs: 400 }))!

    ctrl.start({ label: '上传文件' })
    ctrl.setPercent(80)

    // 首帧之后展示平滑中间值，不直接跳格到 80，且未满 150ms 暂不显示
    await vi.advanceTimersByTimeAsync(20)
    expect(ctrl.displayProgress.value).toBeGreaterThan(0)
    expect(ctrl.displayProgress.value).toBeLessThan(80)
    expect(ctrl.visible.value).toBe(false)

    // 跨过 150ms 阈值显现，且 rAF 逐步逼近并稳定在真实目标 80，无新事件时绝不虚增超过 80
    await vi.advanceTimersByTimeAsync(300)
    expect(ctrl.visible.value).toBe(true)
    expect(ctrl.targetProgress.value).toBe(80)
    expect(ctrl.displayProgress.value).toBeLessThanOrEqual(80)

    await vi.advanceTimersByTimeAsync(800)
    expect(ctrl.displayProgress.value).toBe(80)
    expect(ctrl.targetProgress.value).toBe(80)

    // 调用 complete 后先平滑追赶至 100，再停留 400ms 后自动收起
    ctrl.complete({ label: '上传完成' })
    expect(ctrl.status.value).toBe('completing')
    await vi.advanceTimersByTimeAsync(700)
    expect(ctrl.displayProgress.value).toBe(100)
    await vi.advanceTimersByTimeAsync(450)
    expect(ctrl.status.value).toBe('completed')
    expect(ctrl.visible.value).toBe(false)

    scope.stop()
  })

  it('handles determinate and indeterminate byte progress accurately', () => {
    const scope = effectScope()
    const ctrl = scope.run(() => useObservableProgress({ delayMs: 0 }))!

    ctrl.start()
    ctrl.setBytesProgress(512, 2048, '正在下载')
    expect(ctrl.mode.value).toBe('determinate')
    expect(ctrl.targetProgress.value).toBe(25)
    expect(ctrl.detail.value).toBe('512 B / 2.0 KB')

    // 缺少 Content-Length 时诚实切换为 indeterminate
    ctrl.setBytesProgress(4096, undefined, '正在下载')
    expect(ctrl.mode.value).toBe('indeterminate')
    expect(ctrl.targetProgress.value).toBe(0)
    expect(ctrl.detail.value).toBe('已接收 4.0 KB')
    expect(formatBytes(1024 * 1024 * 1.5)).toBe('1.50 MB')

    scope.stop()
  })

  it('tracks segmented batch progress, stepped progress, cancel and fail states cleanly', async () => {
    const scope = effectScope()
    const ctrl = scope.run(() => useObservableProgress({ delayMs: 0, autoHideOnComplete: false }))!

    ctrl.start({ mode: 'segmented' })
    ctrl.setSegments(
      [
        { key: 'success', count: 2, tone: 'success', label: '成功' },
        { key: 'failed', count: 1, tone: 'danger', label: '失败' },
        { key: 'running', count: 1, tone: 'active', label: '运行中' },
        { key: 'pending', count: 1, tone: 'pending', label: '待执行' },
      ],
      5,
      '批量执行',
      '成功 2 · 失败 1',
    )
    expect(ctrl.targetProgress.value).toBe(60)
    await vi.advanceTimersByTimeAsync(800)
    expect(ctrl.segments.value[0]?.displayPercent).toBeCloseTo(40, 0)
    expect(ctrl.segments.value[1]?.displayPercent).toBeCloseTo(20, 0)

    ctrl.cancel('已停止')
    expect(ctrl.status.value).toBe('canceled')
    expect(ctrl.label.value).toBe('已停止')

    ctrl.setSteps(2, 4, '并发加载')
    expect(ctrl.mode.value).toBe('stepped')
    expect(ctrl.completedSteps.value).toBe(2)
    expect(ctrl.totalSteps.value).toBe(4)
    expect(ctrl.targetProgress.value).toBe(50)

    ctrl.advanceStep()
    expect(ctrl.completedSteps.value).toBe(3)
    expect(ctrl.targetProgress.value).toBe(75)

    ctrl.fail('请求异常', '网络超时')
    expect(ctrl.status.value).toBe('error')
    expect(ctrl.visible.value).toBe(true)

    scope.stop()
  })

  it('snaps immediately under prefers-reduced-motion and cleans up timers on scope dispose', async () => {
    vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
      matches: query === '(prefers-reduced-motion: reduce)',
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))

    const scope = effectScope()
    const ctrl = scope.run(() => useObservableProgress({ delayMs: 150, completeHoldMs: 300 }))!
    ctrl.start()
    ctrl.setPercent(65)
    expect(ctrl.displayProgress.value).toBe(65)

    scope.stop()
    await vi.advanceTimersByTimeAsync(500)
    expect(ctrl.visible.value).toBe(false)
  })
})
