import * as echarts from 'echarts/core'
import { BarChart, HeatmapChart, LineChart, RadarChart, ScatterChart } from 'echarts/charts'
import {
  AriaComponent,
  GridComponent,
  LegendComponent,
  MarkAreaComponent,
  MarkLineComponent,
  RadarComponent,
  ToolboxComponent,
  TooltipComponent,
  VisualMapComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { prefersReducedMotion } from '../composables/useScrollReveal'
import { fontFamily, getVizPalette } from './vizPalette'

echarts.use([
  BarChart,
  LineChart,
  HeatmapChart,
  RadarChart,
  ScatterChart,
  GridComponent,
  TooltipComponent,
  LegendComponent,
  MarkLineComponent,
  MarkAreaComponent,
  VisualMapComponent,
  ToolboxComponent,
  AriaComponent,
  RadarComponent,
  CanvasRenderer,
])

export interface ChartAnimationOptions {
  duration?: number
  updateDuration?: number
  easing?: string
  staggerStepMs?: number
  maxStaggerMs?: number
}

export interface ChartAnimationConfig {
  animation: boolean
  animationDuration: number
  animationDurationUpdate: number
  animationEasing?: string
  animationEasingUpdate?: string
  animationDelay?: (idx: number) => number
}

/**
 * 构建全站统一的 ECharts 生长与更新动效配置：
 * - 统一初次进屏从 0 生长时长（800ms）与增量更新时长（520ms）及减速曲线（cubicOut）；
 * - 柱状/分类图按索引附加错峰延迟；
 * - 尊重系统 prefers-reduced-motion 自动关闭动效。
 */
export function buildChartAnimationConfig(options: ChartAnimationOptions = {}): ChartAnimationConfig {
  if (prefersReducedMotion()) {
    return {
      animation: false,
      animationDuration: 0,
      animationDurationUpdate: 0,
    }
  }
  const duration = Math.max(0, options.duration ?? 800)
  const updateDuration = Math.max(0, options.updateDuration ?? 520)
  const easing = options.easing ?? 'cubicOut'
  const staggerStep = Math.max(0, options.staggerStepMs ?? 0)
  const maxStagger = Math.max(0, options.maxStaggerMs ?? 300)

  return {
    animation: true,
    animationDuration: duration,
    animationEasing: easing,
    animationDurationUpdate: updateDuration,
    animationEasingUpdate: easing,
    ...(staggerStep > 0
      ? { animationDelay: (idx: number) => Math.min(Math.max(0, idx) * staggerStep, maxStagger) }
      : {}),
  }
}

export interface ChartSurfacePalette {
  text: string
  muted: string
  line: string
  surface: string
}

let zhixuThemeRegistered = false

function ensureZhixuThemeRegistered(): void {
  if (zhixuThemeRegistered) return
  try {
    if (typeof echarts.registerTheme === 'function') {
      echarts.registerTheme('zhixu', { textStyle: { fontFamily } })
    }
    zhixuThemeRegistered = true
  } catch {
    // 忽略测试环境 mock 导致的主题注册异常
  }
}

export function getChartSurfacePalette(isDark = false): ChartSurfacePalette {
  const palette = getVizPalette(isDark)
  return {
    text: palette.text,
    muted: palette.muted,
    line: palette.line,
    surface: palette.chartSurface,
  }
}

/**
 * 构建支持屏幕阅读器与无障碍网纹图案的 ECharts ARIA 配置。
 * 在柱状图等分类系列开启 decal 后，色盲或灰度打印仍可通过纹理区分系列。
 */
export function buildAriaConfig(description: string, enableDecal = true) {
  return {
    enabled: true,
    label: {
      description,
    },
    decal: {
      show: enableDecal,
    },
  }
}

/**
 * 构建论文级高清（2x DPI）图片导出工具栏配置，显式指定导出文件名与主题底色。
 */
export function buildSaveAsImageToolbox(exportName: string, isDark = false) {
  const palette = getChartSurfacePalette(isDark)
  return {
    show: true,
    right: 4,
    top: -2,
    itemSize: 13,
    iconStyle: {
      borderColor: palette.muted,
    },
    emphasis: {
      iconStyle: {
        borderColor: palette.text,
      },
    },
    feature: {
      saveAsImage: {
        show: true,
        type: 'png' as const,
        name: exportName,
        title: '导出高清 PNG',
        pixelRatio: 2,
        backgroundColor: palette.surface,
        excludeComponents: ['toolbox'],
      },
    },
  }
}

/**
 * 探测当前运行环境是否具备可用 2D Canvas 上下文（防止 JSDOM / SSR 环境报错）。
 */
export function canRenderCanvas(): boolean {
  if (typeof document === 'undefined') return false
  try {
    const probe = document.createElement('canvas')
    return Boolean(typeof probe.getContext === 'function' && probe.getContext('2d'))
  } catch {
    return false
  }
}

export function safeDisposeChart(chart: echarts.ECharts | null): void {
  if (!chart) return
  try {
    chart.dispose()
  } catch {
    // 忽略无 Canvas 环境下的销毁异常
  }
}

export function safeInitChart(el: HTMLElement | null): echarts.ECharts | null {
  if (!el || !canRenderCanvas()) return null
  try {
    ensureZhixuThemeRegistered()
    return echarts.init(el, 'zhixu')
  } catch {
    return null
  }
}

/**
 * 复用已有 ECharts 实例并增量应用配置，实现丝滑过渡补间；
 * 当宿主节点变化或 option 缺失时自动销毁旧实例释放资源。
 */
export function syncChartInstance(
  current: echarts.ECharts | null,
  el: HTMLElement | null,
  option: Record<string, unknown> | null,
): echarts.ECharts | null {
  if (!el || !option) {
    safeDisposeChart(current)
    return null
  }
  let instance = current
  const sameHost = Boolean(
    instance
    && (typeof instance.isDisposed !== 'function' || !instance.isDisposed())
    && (typeof instance.getDom !== 'function' || instance.getDom() === el),
  )
  if (!sameHost) {
    safeDisposeChart(instance)
    instance = safeInitChart(el)
  }
  if (!instance) return null
  try {
    instance.setOption(option as echarts.EChartsCoreOption, { notMerge: true, lazyUpdate: false })
  } catch {
    // 忽略无 Canvas 上下文的受限环境
  }
  return instance
}

/**
 * 将已挂载的 ECharts 实例导出为 2x DPI PNG 下载（自动剔除内部工具箱图标，适配论文与汇报插图）。
 */
export function exportChartAsPng(
  chart: Pick<echarts.ECharts, 'getDataURL'> | null | undefined,
  filename: string,
  isDark = false,
): boolean {
  if (!chart || typeof document === 'undefined') return false
  try {
    const dataUrl = chart.getDataURL({
      type: 'png',
      pixelRatio: 2,
      backgroundColor: getChartSurfacePalette(isDark).surface,
      excludeComponents: ['toolbox'],
    })
    if (!dataUrl || !dataUrl.startsWith('data:image/')) return false
    const link = document.createElement('a')
    const safeName = (filename.trim() || 'chart-export').replace(/[^a-zA-Z0-9\u4e00-\u9fa5_-]+/g, '-')
    link.href = dataUrl
    link.download = safeName.endsWith('.png') ? safeName : `${safeName}.png`
    document.body.appendChild(link)
    link.click()
    link.remove()
    return true
  } catch {
    return false
  }
}
