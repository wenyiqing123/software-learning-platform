import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import LearningAnalyticsCharts from './LearningAnalyticsCharts.vue'

const chartExportMocks = vi.hoisted(() => {
  const instance = {
    setOption: vi.fn(),
    resize: vi.fn(),
    dispose: vi.fn(),
    getDataURL: vi.fn(),
    isDisposed: vi.fn(() => false),
  }
  return {
    instance,
    syncChartInstance: vi.fn((cur: unknown, el: HTMLElement | null, opt: unknown) => {
      if (!el || !opt) return null
      return cur || instance
    }),
    safeDisposeChart: vi.fn(),
    exportChartAsPng: vi.fn(),
  }
})

vi.mock('../domain/chartExport', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../domain/chartExport')>()
  return {
    ...actual,
    syncChartInstance: chartExportMocks.syncChartInstance,
    safeDisposeChart: chartExportMocks.safeDisposeChart,
    exportChartAsPng: chartExportMocks.exportChartAsPng,
  }
})

describe('LearningAnalyticsCharts viewport gating and instance reuse', () => {
  const callbacks: IntersectionObserverCallback[] = []

  beforeEach(() => {
    vi.clearAllMocks()
    callbacks.length = 0
    class MockObserver {
      constructor(cb: IntersectionObserverCallback) {
        callbacks.push(cb)
      }
      observe = vi.fn()
      unobserve = vi.fn()
      disconnect = vi.fn()
      takeRecords = () => []
      root = null
      rootMargin = ''
      thresholds = []
    }
    vi.stubGlobal('IntersectionObserver', MockObserver)
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('defers initialization until card enters viewport and reuses instance across data updates', async () => {
    const wrapper = mount(LearningAnalyticsCharts, {
      props: {
        showHeatmap: true,
        showRadar: false,
        heatmapDays: [
          { date: '2026-11-20', count: 3, correct: 2, readingCompleted: 1 },
        ],
      },
    })
    await flushPromises()

    // 进屏前不执行图标初始化渲染
    expect(chartExportMocks.syncChartInstance).not.toHaveBeenCalled()

    // 模拟卡片进入视口
    callbacks[0]?.([{ isIntersecting: true, intersectionRatio: 0.4 } as IntersectionObserverEntry], {} as IntersectionObserver)
    await flushPromises()

    expect(chartExportMocks.syncChartInstance).toHaveBeenCalledTimes(1)
    expect(chartExportMocks.syncChartInstance.mock.calls[0][0]).toBeNull()
    expect(chartExportMocks.syncChartInstance.mock.calls[0][2]).toBeTruthy()

    // 切换统计范围更新数据时，原地复用同一个实例而非销毁重建
    await wrapper.setProps({
      heatmapDays: [
        { date: '2026-11-20', count: 5, correct: 4, readingCompleted: 1 },
      ],
    })
    await flushPromises()

    const latestCall = chartExportMocks.syncChartInstance.mock.calls.at(-1)!
    expect(latestCall[0]).toBe(chartExportMocks.instance)
    expect(chartExportMocks.safeDisposeChart).not.toHaveBeenCalled()

    wrapper.unmount()
    expect(chartExportMocks.safeDisposeChart).toHaveBeenCalledWith(chartExportMocks.instance)
  })
})
