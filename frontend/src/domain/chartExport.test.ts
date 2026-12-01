import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  buildAriaConfig,
  buildChartAnimationConfig,
  buildSaveAsImageToolbox,
  exportChartAsPng,
  safeInitChart,
  syncChartInstance,
} from './chartExport'

describe('chartExport utilities', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('builds accessible aria decal config and 2x DPI PNG toolbox options', () => {
    const aria = buildAriaConfig('实验柱状图', true)
    expect(aria.enabled).toBe(true)
    expect(aria.decal.show).toBe(true)

    const lightBox = buildSaveAsImageToolbox('slp-experiment-comparison', false)
    expect(lightBox.feature.saveAsImage.pixelRatio).toBe(2)
    expect(lightBox.feature.saveAsImage.name).toBe('slp-experiment-comparison')
    expect(lightBox.feature.saveAsImage.backgroundColor).toBe('#ffffff')

    const darkBox = buildSaveAsImageToolbox('slp-experiment-comparison', true)
    expect(darkBox.feature.saveAsImage.backgroundColor).toBe('#172320')
  })

  it('degrades safely when chart instance is missing or canvas is unavailable in JSDOM', () => {
    const host = document.createElement('div')
    expect(safeInitChart(host)).toBeNull()
    expect(exportChartAsPng(null, 'missing')).toBe(false)
    expect(
      exportChartAsPng({ getDataURL: () => 'invalid-data-url' }, 'broken'),
    ).toBe(false)
  })

  it('triggers anchor download with sanitized png filename when getDataURL succeeds', () => {
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const ok = exportChartAsPng(
      { getDataURL: () => 'data:image/png;base64,iVBORw0KGgo=' },
      'slp report / fig 1',
      true,
    )
    expect(ok).toBe(true)
    expect(clickSpy).toHaveBeenCalledOnce()
    clickSpy.mockRestore()
  })

  it('builds unified growth animation config and respects prefers-reduced-motion', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: false }))
    const normal = buildChartAnimationConfig({ staggerStepMs: 45, maxStaggerMs: 180 })
    expect(normal.animation).toBe(true)
    expect(normal.animationDuration).toBe(800)
    expect(normal.animationEasing).toBe('cubicOut')
    expect(normal.animationDurationUpdate).toBe(520)
    expect(normal.animationDelay?.(2)).toBe(90)
    expect(normal.animationDelay?.(10)).toBe(180)

    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: true }))
    const reduced = buildChartAnimationConfig({ staggerStepMs: 45 })
    expect(reduced.animation).toBe(false)
    expect(reduced.animationDuration).toBe(0)
    expect(reduced.animationDurationUpdate).toBe(0)
  })

  it('reuses active ECharts instance across option updates and disposes cleanly when cleared', () => {
    const host = document.createElement('div')
    const setOption = vi.fn()
    const dispose = vi.fn()
    const mockChart = {
      setOption,
      dispose,
      isDisposed: () => false,
      getDom: () => host,
    } as any

    const reused = syncChartInstance(mockChart, host, { series: [{ data: [1, 2] }] })
    expect(reused).toBe(mockChart)
    expect(dispose).not.toHaveBeenCalled()
    expect(setOption).toHaveBeenCalledWith({ series: [{ data: [1, 2] }] }, { notMerge: true, lazyUpdate: false })

    const cleared = syncChartInstance(mockChart, null, null)
    expect(cleared).toBeNull()
    expect(dispose).toHaveBeenCalledOnce()
  })
})
