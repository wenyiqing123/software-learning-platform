import { computed, onScopeDispose, readonly, ref, toValue, watch, type MaybeRefOrGetter, type Ref } from 'vue'
import { prefersReducedMotion } from './useScrollReveal'

export const CHART_ANIMATION_DURATION_MS = 800
export const CHART_UPDATE_DURATION_MS = 520

export function easeCubicOut(t: number): number {
  const clamped = Math.min(1, Math.max(0, t))
  return 1 - Math.pow(1 - clamped, 3)
}

export interface FormatAnimatedNumberOptions {
  /** 小数位数，'auto' 自动保留目标数值原本的小数位，默认 0 */
  decimals?: number | 'auto'
  /** 是否启用千分位分隔符，默认 false */
  useGrouping?: boolean
  /** 前缀（如 '+' 或 '约 '） */
  prefix?: string
  /** 后缀（如 '%' / ' 题' / 'ms'） */
  suffix?: string
  /** 非负数（>= 0）是否显式带 '+' 号，默认 false */
  showPlusSign?: boolean
  /** 数值为空或不可用时的占位符，默认 '—' */
  fallback?: string
}

export interface UseSyncedCountUpOptions {
  /** 数据是否已就绪，默认 true */
  ready?: MaybeRefOrGetter<boolean>
  /** 容器是否已进入视口，默认 true */
  inView?: MaybeRefOrGetter<boolean>
  /** 首次从 0 计数的时长（ms），与图表生长统一，默认 800 */
  durationMs?: number
  /** 后续筛选/数据变更时从旧值到新值的补间时长（ms），默认 520 */
  updateDurationMs?: number
  /** 即使处于 JSDOM（无 IntersectionObserver）仍强制运行 rAF 计数（用于组件计数单元测试） */
  forceAnimate?: boolean
}

function inferDecimals(value: number): number {
  const rounded = Number(value.toFixed(4))
  const text = String(rounded)
  const dot = text.indexOf('.')
  return dot >= 0 ? text.length - dot - 1 : 0
}

/**
 * 格式化同步计数结果，支持小数保留、千分位、正号及前后缀单位。
 */
export function formatAnimatedNumber(
  value: number | null | undefined,
  options: FormatAnimatedNumberOptions = {},
  targetReference?: number | null,
): string {
  const fallback = options.fallback ?? '—'
  if (typeof value !== 'number' || !Number.isFinite(value)) {
    return fallback
  }

  const refVal = typeof targetReference === 'number' && Number.isFinite(targetReference)
    ? targetReference
    : value
  const decimals = options.decimals === 'auto'
    ? inferDecimals(refVal)
    : Math.min(6, Math.max(0, Math.round(options.decimals ?? 0)))

  const fixed = value.toFixed(decimals)
  const numericFixed = Number(fixed)
  const isZero = Math.abs(numericFixed) === 0
  const isNegative = !isZero && numericFixed < 0
  const absText = isZero
    ? (decimals > 0 ? `0.${'0'.repeat(decimals)}` : '0')
    : fixed.replace(/^-/, '')

  const [intPart, fracPart] = absText.split('.')
  const groupedInt = options.useGrouping
    ? intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
    : intPart
  const numberBody = fracPart !== undefined ? `${groupedInt}.${fracPart}` : groupedInt

  const sign = isNegative ? '-' : (options.showPlusSign ? '+' : '')
  return `${options.prefix ?? ''}${sign}${numberBody}${options.suffix ?? ''}`
}

/**
 * 图表配套数字同步计数 Composable：
 * - 实行 “数据已就绪 AND 容器已进屏” 双重门控；
 * - 首次激活时按 cubicOut 在 800ms 内从 0 平滑计数至目标值；
 * - 后续目标变更时从当前旧值平滑补间至新值，不闪烁归零重播；
 * - 减弱动态或无原生视口/rAF能力环境直接显示目标终值，确保测试稳定与无障碍兼容。
 */
export function useSyncedCountUp(
  source: MaybeRefOrGetter<number | null | undefined>,
  options: UseSyncedCountUpOptions = {},
): {
  displayValue: Readonly<Ref<number | null>>
  targetValue: Readonly<Ref<number | null>>
  isAnimating: Readonly<Ref<boolean>>
} {
  const durationMs = Math.max(0, options.durationMs ?? CHART_ANIMATION_DURATION_MS)
  const updateDurationMs = Math.max(0, options.updateDurationMs ?? CHART_UPDATE_DURATION_MS)

  const targetValue = computed<number | null>(() => {
    const raw = toValue(source)
    return typeof raw === 'number' && Number.isFinite(raw) ? raw : null
  })
  const isReady = computed(() => options.ready === undefined ? true : Boolean(toValue(options.ready)))
  const isInView = computed(() => options.inView === undefined ? true : Boolean(toValue(options.inView)))

  const displayValue = ref<number | null>(null)
  const isAnimating = ref(false)
  let hasActivated = false
  let rafId: number | null = null

  function canRunRafAnimation(): boolean {
    if (prefersReducedMotion()) return false
    if (typeof window === 'undefined' || typeof window.requestAnimationFrame !== 'function') return false
    if (!options.forceAnimate && typeof IntersectionObserver === 'undefined') return false
    return true
  }

  function stopRaf() {
    if (rafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
      window.cancelAnimationFrame(rafId)
    }
    rafId = null
    isAnimating.value = false
  }

  function animateValue(from: number, to: number, totalDuration: number) {
    stopRaf()
    if (!canRunRafAnimation() || totalDuration <= 0 || Math.abs(to - from) < 1e-6) {
      displayValue.value = to
      return
    }

    isAnimating.value = true
    displayValue.value = from
    let startTime: number | null = null

    const tick = (now: number) => {
      if (startTime === null) {
        startTime = now
      }
      const elapsed = Math.max(0, now - startTime)
      const progress = Math.min(1, elapsed / totalDuration)
      const eased = easeCubicOut(progress)
      displayValue.value = from + (to - from) * eased

      if (progress >= 1) {
        displayValue.value = to
        rafId = null
        isAnimating.value = false
        return
      }
      rafId = window.requestAnimationFrame(tick)
    }

    rafId = window.requestAnimationFrame(tick)
  }

  watch(
    () => [targetValue.value, isReady.value, isInView.value] as const,
    ([nextTarget, ready, inView]) => {
      if (nextTarget === null || !ready) {
        stopRaf()
        displayValue.value = null
        hasActivated = false
        return
      }

      if (!canRunRafAnimation()) {
        stopRaf()
        hasActivated = true
        displayValue.value = nextTarget
        return
      }

      if (!inView) {
        if (!hasActivated) {
          stopRaf()
          displayValue.value = 0
        }
        return
      }

      if (!hasActivated) {
        hasActivated = true
        animateValue(0, nextTarget, durationMs)
        return
      }

      const startFrom = typeof displayValue.value === 'number' && Number.isFinite(displayValue.value)
        ? displayValue.value
        : 0
      animateValue(startFrom, nextTarget, updateDurationMs)
    },
    { immediate: true, flush: 'sync' },
  )

  onScopeDispose(() => {
    stopRaf()
  })

  return {
    displayValue: readonly(displayValue),
    targetValue: readonly(targetValue),
    isAnimating: readonly(isAnimating),
  }
}
