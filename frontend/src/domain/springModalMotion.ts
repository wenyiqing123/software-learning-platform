/**
 * 弹窗物理弹簧动效基础设施
 *
 * 基于标准有阻尼谐振子解析解（stiffness = 260, damping = 20, mass = 1，阻尼比 ζ ≈ 0.62），
 * 配合 Web Animations API（WAAPI）驱动纯 GPU 属性（transform、opacity），
 * 在 JSDOM / happy-dom 及减弱动态模式下自动降级，避免阻塞单元测试与辅助技术。
 */

export const SPRING_MODAL_CONFIG = {
  stiffness: 260,
  damping: 20,
  mass: 1,
  enterFromScale: 0.8,
  enterToScale: 1,
  enterDurationMs: 560,
  enterOpacityDurationMs: 160,
  enterOpacityEasing: 'cubic-bezier(0.22, 1, 0.36, 1)',
  exitToScale: 0.95,
  exitDurationMs: 180,
  exitEasing: 'cubic-bezier(0.4, 0, 1, 1)',
  backdropOpacity: 0.45,
  nestedBackdropOpacity: 0.14,
  backdropEnterDurationMs: 220,
  backdropEnterEasing: 'cubic-bezier(0.22, 1, 0.36, 1)',
  backdropExitDurationMs: 180,
  backdropExitEasing: 'cubic-bezier(0.4, 0, 1, 1)',
  reducedMotionDurationMs: 150,
} as const

export interface SpringModalMotionHandle {
  animations: Animation[]
  finished: Promise<void>
  cancel: () => void
}

export interface SpringModalEnterOptions {
  targetBackdropOpacity?: number
  fromScale?: number
  fromCardOpacity?: number
  fromScrimOpacity?: number
  onFinish?: () => void
}

export interface SpringModalLeaveOptions {
  fromScale?: number
  fromCardOpacity?: number
  fromScrimOpacity?: number
  onFinish?: () => void
}

/**
 * 标准阻尼弹簧阶跃响应解析解 y(t)：y(0) = 0，y(∞) = 1。
 */
export function evaluateSpring(
  tSec: number,
  stiffness: number = SPRING_MODAL_CONFIG.stiffness,
  damping: number = SPRING_MODAL_CONFIG.damping,
  mass: number = SPRING_MODAL_CONFIG.mass,
): number {
  if (!Number.isFinite(tSec) || tSec <= 0) return 0

  const safeMass = Math.max(0.001, mass)
  const safeStiffness = Math.max(0.001, stiffness)
  const safeDamping = Math.max(0, damping)

  const omega0 = Math.sqrt(safeStiffness / safeMass)
  const zeta = safeDamping / (2 * Math.sqrt(safeStiffness * safeMass))

  if (zeta < 1 - 1e-6) {
    const sqrtTerm = Math.sqrt(1 - zeta * zeta)
    const omegaD = omega0 * sqrtTerm
    const decay = Math.exp(-zeta * omega0 * tSec)
    const displacement = decay * (
      Math.cos(omegaD * tSec) + (zeta / sqrtTerm) * Math.sin(omegaD * tSec)
    )
    return 1 - displacement
  }

  if (Math.abs(zeta - 1) <= 1e-6) {
    const decay = Math.exp(-omega0 * tSec)
    return 1 - decay * (1 + omega0 * tSec)
  }

  const rootTerm = Math.sqrt(zeta * zeta - 1)
  const r1 = -omega0 * (zeta - rootTerm)
  const r2 = -omega0 * (zeta + rootTerm)
  const displacement = (r2 * Math.exp(r1 * tSec) - r1 * Math.exp(r2 * tSec)) / (r2 - r1)
  return 1 - displacement
}

/**
 * 生成从 fromScale 弹簧缩放至 toScale 的 WAAPI Keyframe 数组（首帧与末帧精确锁定）。
 */
export function sampleSpringScaleKeyframes(
  fromScale: number = SPRING_MODAL_CONFIG.enterFromScale,
  toScale: number = SPRING_MODAL_CONFIG.enterToScale,
  steps = 56,
  durationMs: number = SPRING_MODAL_CONFIG.enterDurationMs,
): Keyframe[] {
  const safeSteps = Math.max(2, Math.round(steps))
  const durationSec = Math.max(0.05, durationMs / 1000)
  const delta = toScale - fromScale
  const keyframes: Keyframe[] = []

  for (let i = 0; i <= safeSteps; i++) {
    const offset = i / safeSteps
    let scale: number
    if (i === 0) {
      scale = fromScale
    } else if (i === safeSteps) {
      scale = toScale
    } else {
      const progress = evaluateSpring(offset * durationSec)
      scale = fromScale + delta * progress
    }
    keyframes.push({
      offset,
      transform: `scale(${scale.toFixed(5)})`,
    })
  }

  return keyframes
}

/**
 * 生成精简版 CSS `linear()` 弹簧时间函数，供第三方对话框动画与样式文档复用。
 */
export function generateSpringLinearEasing(
  steps = 24,
  durationMs: number = SPRING_MODAL_CONFIG.enterDurationMs,
): string {
  const safeSteps = Math.max(2, Math.round(steps))
  const durationSec = Math.max(0.05, durationMs / 1000)
  const points: string[] = []

  for (let i = 0; i <= safeSteps; i++) {
    const ratio = i / safeSteps
    if (i === 0) {
      points.push('0')
    } else if (i === safeSteps) {
      points.push('1')
    } else {
      const y = evaluateSpring(ratio * durationSec)
      const pct = Number((ratio * 100).toFixed(1))
      points.push(`${Number(y.toFixed(4))} ${pct}%`)
    }
  }

  return `linear(${points.join(', ')})`
}

export function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

export function supportsModalWaapi(el: Element | null | undefined): boolean {
  if (!el || typeof window === 'undefined' || typeof navigator === 'undefined') return false
  if (/jsdom|happy-dom/i.test(navigator.userAgent || '')) return false
  return typeof (el as HTMLElement).animate === 'function'
}

export function extractCurrentScale(el: HTMLElement | null | undefined, fallback = 1): number {
  if (!el || typeof window === 'undefined' || typeof window.getComputedStyle !== 'function') {
    return fallback
  }
  const transform = window.getComputedStyle(el).transform
  if (!transform || transform === 'none') return fallback

  const matrix2d = transform.match(/^matrix\(([^)]+)\)$/)
  if (matrix2d && matrix2d[1]) {
    const parts = matrix2d[1].split(',').map((s) => Number.parseFloat(s.trim()))
    if (parts.length >= 2 && Number.isFinite(parts[0]) && Number.isFinite(parts[1])) {
      return Math.hypot(parts[0]!, parts[1]!)
    }
  }

  const matrix3d = transform.match(/^matrix3d\(([^)]+)\)$/)
  if (matrix3d && matrix3d[1]) {
    const parts = matrix3d[1].split(',').map((s) => Number.parseFloat(s.trim()))
    if (parts.length >= 1 && Number.isFinite(parts[0])) {
      return Math.abs(parts[0]!)
    }
  }

  return fallback
}

export function extractCurrentOpacity(el: HTMLElement | null | undefined, fallback = 1): number {
  if (!el || typeof window === 'undefined' || typeof window.getComputedStyle !== 'function') {
    return fallback
  }
  const parsed = Number.parseFloat(window.getComputedStyle(el).opacity)
  return Number.isFinite(parsed) ? parsed : fallback
}

function createNoopHandle(onFinish?: () => void): SpringModalMotionHandle {
  onFinish?.()
  return {
    animations: [],
    finished: Promise.resolve(),
    cancel: () => {},
  }
}

function safeCancelAnimation(anim: Animation) {
  try {
    anim.cancel()
  } catch {
    // 忽略测试环境或已失效动画实例的 cancel 异常
  }
}

function cleanupCardWillChange(cardEl: HTMLElement | null) {
  if (!cardEl) return
  cardEl.style.willChange = ''
}

function cleanupScrimWillChange(scrimEl: HTMLElement | null) {
  if (!scrimEl) return
  scrimEl.style.willChange = ''
}

/**
 * 播放弹窗进场动画（遮罩渐显至目标透明度 + 卡片 260/20 弹簧缩放 + 快速淡入）。
 */
export function runSpringModalEnter(
  scrimEl: HTMLElement | null,
  cardEl: HTMLElement | null,
  options: SpringModalEnterOptions = {},
): SpringModalMotionHandle {
  const targetBackdropOpacity = options.targetBackdropOpacity ?? SPRING_MODAL_CONFIG.backdropOpacity

  if (!supportsModalWaapi(scrimEl) && !supportsModalWaapi(cardEl)) {
    if (scrimEl) scrimEl.style.opacity = String(targetBackdropOpacity)
    return createNoopHandle(options.onFinish)
  }

  const reduced = prefersReducedMotion()
  const fromScrimOpacity = options.fromScrimOpacity ?? 0
  const fromCardOpacity = options.fromCardOpacity ?? 0
  const fromScale = options.fromScale ?? SPRING_MODAL_CONFIG.enterFromScale

  let cancelled = false
  const animations: Animation[] = []

  if (scrimEl && supportsModalWaapi(scrimEl)) {
    scrimEl.style.willChange = 'opacity'
    scrimEl.style.opacity = String(fromScrimOpacity)
    const scrimAnim = scrimEl.animate(
      [{ opacity: fromScrimOpacity }, { opacity: targetBackdropOpacity }],
      {
        duration: reduced
          ? SPRING_MODAL_CONFIG.reducedMotionDurationMs
          : SPRING_MODAL_CONFIG.backdropEnterDurationMs,
        easing: SPRING_MODAL_CONFIG.backdropEnterEasing,
        fill: 'forwards',
      },
    )
    animations.push(scrimAnim)
  }

  if (cardEl && supportsModalWaapi(cardEl)) {
    cardEl.style.transformOrigin = 'center center'
    cardEl.style.willChange = reduced ? 'opacity' : 'transform, opacity'

    const opacityAnim = cardEl.animate(
      [{ opacity: fromCardOpacity }, { opacity: 1 }],
      {
        duration: reduced
          ? SPRING_MODAL_CONFIG.reducedMotionDurationMs
          : SPRING_MODAL_CONFIG.enterOpacityDurationMs,
        easing: SPRING_MODAL_CONFIG.enterOpacityEasing,
        fill: 'forwards',
      },
    )
    animations.push(opacityAnim)

    if (!reduced) {
      const scaleAnim = cardEl.animate(
        sampleSpringScaleKeyframes(fromScale, SPRING_MODAL_CONFIG.enterToScale),
        {
          duration: SPRING_MODAL_CONFIG.enterDurationMs,
          easing: 'linear',
          fill: 'forwards',
        },
      )
      animations.push(scaleAnim)
    }
  }

  const finished = Promise.all(animations.map((anim) => anim.finished.catch(() => undefined))).then(() => {
    if (cancelled) return
    if (scrimEl) {
      scrimEl.style.opacity = String(targetBackdropOpacity)
      cleanupScrimWillChange(scrimEl)
    }
    if (cardEl) {
      cardEl.style.transform = ''
      cardEl.style.opacity = ''
      cleanupCardWillChange(cardEl)
    }
    for (const anim of animations) {
      safeCancelAnimation(anim)
    }
    options.onFinish?.()
  })

  return {
    animations,
    finished,
    cancel: () => {
      if (cancelled) return
      cancelled = true
      for (const anim of animations) {
        safeCancelAnimation(anim)
      }
      cleanupScrimWillChange(scrimEl)
      cleanupCardWillChange(cardEl)
    },
  }
}

/**
 * 播放弹窗离场动画（无回弹：遮罩柔和淡出 + 卡片 1 -> 0.95 轻缩淡出）。
 */
export function runSpringModalLeave(
  scrimEl: HTMLElement | null,
  cardEl: HTMLElement | null,
  options: SpringModalLeaveOptions = {},
): SpringModalMotionHandle {
  if (!supportsModalWaapi(scrimEl) && !supportsModalWaapi(cardEl)) {
    return createNoopHandle(options.onFinish)
  }

  const reduced = prefersReducedMotion()
  const fromScrimOpacity = options.fromScrimOpacity ?? SPRING_MODAL_CONFIG.backdropOpacity
  const fromCardOpacity = options.fromCardOpacity ?? 1
  const fromScale = options.fromScale ?? 1

  let cancelled = false
  const animations: Animation[] = []

  if (scrimEl && supportsModalWaapi(scrimEl)) {
    scrimEl.style.willChange = 'opacity'
    const scrimAnim = scrimEl.animate(
      [{ opacity: fromScrimOpacity }, { opacity: 0 }],
      {
        duration: reduced
          ? SPRING_MODAL_CONFIG.reducedMotionDurationMs
          : SPRING_MODAL_CONFIG.backdropExitDurationMs,
        easing: SPRING_MODAL_CONFIG.backdropExitEasing,
        fill: 'forwards',
      },
    )
    animations.push(scrimAnim)
  }

  if (cardEl && supportsModalWaapi(cardEl)) {
    cardEl.style.transformOrigin = 'center center'
    cardEl.style.willChange = reduced ? 'opacity' : 'transform, opacity'
    const keyframes: Keyframe[] = reduced
      ? [{ opacity: fromCardOpacity }, { opacity: 0 }]
      : [
          { opacity: fromCardOpacity, transform: `scale(${fromScale})` },
          { opacity: 0, transform: `scale(${SPRING_MODAL_CONFIG.exitToScale})` },
        ]
    const cardAnim = cardEl.animate(keyframes, {
      duration: reduced
        ? SPRING_MODAL_CONFIG.reducedMotionDurationMs
        : SPRING_MODAL_CONFIG.exitDurationMs,
      easing: SPRING_MODAL_CONFIG.exitEasing,
      fill: 'forwards',
    })
    animations.push(cardAnim)
  }

  const finished = Promise.all(animations.map((anim) => anim.finished.catch(() => undefined))).then(() => {
    if (cancelled) return
    cleanupScrimWillChange(scrimEl)
    cleanupCardWillChange(cardEl)
    for (const anim of animations) {
      safeCancelAnimation(anim)
    }
    options.onFinish?.()
  })

  return {
    animations,
    finished,
    cancel: () => {
      if (cancelled) return
      cancelled = true
      for (const anim of animations) {
        safeCancelAnimation(anim)
      }
      cleanupScrimWillChange(scrimEl)
      cleanupCardWillChange(cardEl)
    },
  }
}
