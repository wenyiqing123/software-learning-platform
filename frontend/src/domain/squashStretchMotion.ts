/**
 * 分段切换与导航菜单 Squash & Stretch 物理动效引擎
 *
 * 复用 springModalMotion 的解析阻尼谐振子模型，采用「前导边缘（快/轻欠阻尼）+ 后随边缘（柔/阻尼跟随）」
 * 双弹簧错相包络驱动独立滑块层：
 * - 起步阶段前缘先冲向目标形成横向/纵向连续拉伸，并按体积近似守恒收紧正交轴；
 * - 抵达目标时经历轻微弹性过冲与微挤压，随后平稳收敛恢复原始宽高；
 * - 全程仅作用在独立背景滑块节点上，保持按钮文案、图标、角标与外层背景轨道绝对静止。
 */

import {
  evaluateSpring,
  prefersReducedMotion,
  supportsModalWaapi,
} from './springModalMotion'

export type SquashAxis = 'x' | 'y'

export interface SquashRect {
  left: number
  top: number
  width: number
  height: number
}

export interface SquashStretchOptions {
  durationMs?: number
  steps?: number
  leadingStiffness?: number
  leadingDamping?: number
  trailingStiffness?: number
  trailingDamping?: number
  mass?: number
  maxStretchRatio?: number
  crossAxisCoupling?: number
  settleSquashAmount?: number
  onFinish?: () => void
}

export interface SquashAnimationHandle {
  animation: Animation | null
  finished: Promise<void>
  cancel: () => void
}

export const SQUASH_STRETCH_CONFIG = {
  durationMs: 340,
  steps: 36,
  leadingStiffness: 380,
  leadingDamping: 31,
  trailingStiffness: 220,
  trailingDamping: 27,
  mass: 1,
  maxStretchRatio: 1.28,
  crossAxisCoupling: 0.24,
  settleSquashAmount: 0.015,
} as const

export function resolvePrimaryAxis(fromRect: SquashRect, toRect: SquashRect): SquashAxis {
  const fromCx = fromRect.left + fromRect.width * 0.5
  const fromCy = fromRect.top + fromRect.height * 0.5
  const toCx = toRect.left + toRect.width * 0.5
  const toCy = toRect.top + toRect.height * 0.5
  return Math.abs(toCx - fromCx) >= Math.abs(toCy - fromCy) ? 'x' : 'y'
}

/**
 * 解析元素的实时缩放因子（用于中断过渡捕获带 scale3d 的滑块真实未缩放包围盒）。
 */
function extractTransformScaleXY(el: HTMLElement): { sx: number; sy: number } {
  if (typeof window === 'undefined' || typeof window.getComputedStyle !== 'function') {
    return { sx: 1, sy: 1 }
  }
  const transform = window.getComputedStyle(el).transform
  if (!transform || transform === 'none') return { sx: 1, sy: 1 }
  const match = transform.match(/^matrix\(([^)]+)\)$/)
  if (match && match[1]) {
    const parts = match[1].split(',').map((s) => Number.parseFloat(s.trim()))
    if (parts.length >= 4 && Number.isFinite(parts[0]) && Number.isFinite(parts[3])) {
      const sx = Math.abs(parts[0]!) > 0.05 ? Math.abs(parts[0]!) : 1
      const sy = Math.abs(parts[3]!) > 0.05 ? Math.abs(parts[3]!) : 1
      return { sx, sy }
    }
  }
  return { sx: 1, sy: 1 }
}

/**
 * 测量子元素相对定位轨道容器内部 padding-box 的未缩放 CSS 坐标，
 * 自动抵消轨道边框厚度、横向/纵向滚动偏移，以及弹窗/下拉入场阶段的父级 transform scale。
 */
export function measureRelativeRect(trackEl: HTMLElement, targetEl: HTMLElement, compensateSelfScale = false): SquashRect {
  const trackRect = trackEl.getBoundingClientRect()
  const targetRect = targetEl.getBoundingClientRect()
  const scaleX = trackEl.offsetWidth > 0 && trackRect.width > 0 ? trackRect.width / trackEl.offsetWidth : 1
  const scaleY = trackEl.offsetHeight > 0 && trackRect.height > 0 ? trackRect.height / trackEl.offsetHeight : 1

  const cs = typeof window !== 'undefined' && typeof window.getComputedStyle === 'function'
    ? window.getComputedStyle(trackEl)
    : null
  const borderLeft = cs ? Number.parseFloat(cs.borderLeftWidth || '0') || 0 : 0
  const borderTop = cs ? Number.parseFloat(cs.borderTopWidth || '0') || 0 : 0

  let left = (targetRect.left - trackRect.left) / scaleX - borderLeft + (trackEl.scrollLeft || 0)
  let top = (targetRect.top - trackRect.top) / scaleY - borderTop + (trackEl.scrollTop || 0)
  let width = targetRect.width / scaleX
  let height = targetRect.height / scaleY

  if (compensateSelfScale) {
    const { sx, sy } = extractTransformScaleXY(targetEl)
    const rawW = width / sx
    const rawH = height / sy
    left += (width - rawW) * 0.5
    top += (height - rawH) * 0.5
    width = rawW
    height = rawH
  }

  return { left, top, width, height }
}

export function rectsNearlyEqual(a: SquashRect, b: SquashRect, tolerance = 0.75): boolean {
  return (
    Math.abs(a.left - b.left) <= tolerance
    && Math.abs(a.top - b.top) <= tolerance
    && Math.abs(a.width - b.width) <= tolerance
    && Math.abs(a.height - b.height) <= tolerance
  )
}

function buildKeyframe(rect: SquashRect, scaleX = 1, scaleY = 1, offset?: number): Keyframe {
  const frame: Keyframe = {
    left: `${rect.left.toFixed(2)}px`,
    top: `${rect.top.toFixed(2)}px`,
    width: `${Math.max(0, rect.width).toFixed(2)}px`,
    height: `${Math.max(0, rect.height).toFixed(2)}px`,
    transform: `scale3d(${scaleX.toFixed(4)}, ${scaleY.toFixed(4)}, 1)`,
  }
  if (offset !== undefined) {
    frame.offset = offset
  }
  return frame
}

/**
 * 采样双弹簧 Squash & Stretch 连续形变 WAAPI Keyframe 序列：
 * 首帧严格对齐 fromRect，末帧严格收敛回 toRect 且 scale3d(1, 1, 1)。
 */
export function sampleSquashStretchKeyframes(
  fromRect: SquashRect,
  toRect: SquashRect,
  options: SquashStretchOptions = {},
): Keyframe[] {
  const steps = Math.max(12, Math.round(options.steps ?? SQUASH_STRETCH_CONFIG.steps))
  const durationMs = Math.max(80, options.durationMs ?? SQUASH_STRETCH_CONFIG.durationMs)
  const durationSec = durationMs / 1000
  const leadingStiffness = options.leadingStiffness ?? SQUASH_STRETCH_CONFIG.leadingStiffness
  const leadingDamping = options.leadingDamping ?? SQUASH_STRETCH_CONFIG.leadingDamping
  const trailingStiffness = options.trailingStiffness ?? SQUASH_STRETCH_CONFIG.trailingStiffness
  const trailingDamping = options.trailingDamping ?? SQUASH_STRETCH_CONFIG.trailingDamping
  const mass = options.mass ?? SQUASH_STRETCH_CONFIG.mass
  const maxStretchRatio = options.maxStretchRatio ?? SQUASH_STRETCH_CONFIG.maxStretchRatio
  const crossCoupling = options.crossAxisCoupling ?? SQUASH_STRETCH_CONFIG.crossAxisCoupling
  const settleSquashAmount = options.settleSquashAmount ?? SQUASH_STRETCH_CONFIG.settleSquashAmount

  const axis = resolvePrimaryAxis(fromRect, toRect)
  const isX = axis === 'x'

  const fromPrimaryPos = isX ? fromRect.left : fromRect.top
  const fromPrimarySize = isX ? fromRect.width : fromRect.height
  const toPrimaryPos = isX ? toRect.left : toRect.top
  const toPrimarySize = isX ? toRect.width : toRect.height
  const fromPrimaryEnd = fromPrimaryPos + fromPrimarySize
  const toPrimaryEnd = toPrimaryPos + toPrimarySize

  const fromCrossPos = isX ? fromRect.top : fromRect.left
  const fromCrossSize = isX ? fromRect.height : fromRect.width
  const toCrossPos = isX ? toRect.top : toRect.left
  const toCrossSize = isX ? toRect.height : toRect.width

  const centerDelta = (toPrimaryPos + toPrimarySize * 0.5) - (fromPrimaryPos + fromPrimarySize * 0.5)
  const travel = Math.abs(centerDelta)
  const dir = centerDelta >= 0 ? 1 : -1

  const minSafeSize = Math.max(6, Math.min(fromPrimarySize, toPrimarySize) * 0.92)
  const maxSafeSize = Math.max(fromPrimarySize, toPrimarySize) * maxStretchRatio + Math.min(travel * 0.14, 28)
  const minDesiredStretch = travel >= 1
    ? Math.min(Math.max(fromPrimarySize, toPrimarySize) * 0.15, Math.max(travel * 0.26, fromPrimarySize * 0.10))
    : 0

  const keyframes: Keyframe[] = []

  for (let i = 0; i <= steps; i++) {
    const offset = i / steps
    if (i === 0) {
      keyframes.push(buildKeyframe(fromRect, 1, 1, 0))
      continue
    }
    if (i === steps) {
      keyframes.push(buildKeyframe(toRect, 1, 1, 1))
      continue
    }

    const tSec = offset * durationSec
    const pLead = evaluateSpring(tSec, leadingStiffness, leadingDamping, mass)
    const pTrail = evaluateSpring(tSec, trailingStiffness, trailingDamping, mass)
    const pMid = (pLead + pTrail) * 0.5

    let edgeStart: number
    let edgeEnd: number
    if (travel >= 1) {
      const pStart = dir > 0 ? pTrail : pLead
      const pEnd = dir > 0 ? pLead : pTrail
      edgeStart = fromPrimaryPos + (toPrimaryPos - fromPrimaryPos) * pStart
      edgeEnd = fromPrimaryEnd + (toPrimaryEnd - fromPrimaryEnd) * pEnd
    } else {
      edgeStart = fromPrimaryPos + (toPrimaryPos - fromPrimaryPos) * pMid
      edgeEnd = fromPrimaryEnd + (toPrimaryEnd - fromPrimaryEnd) * pMid
    }

    const baseSize = fromPrimarySize + (toPrimarySize - fromPrimarySize) * pMid
    let primarySize = Math.max(minSafeSize, edgeEnd - edgeStart)

    // 起步前 58% 时段对短距切换补足拉伸脉冲，让小步长选项卡同样具有清晰流动感
    if (minDesiredStretch > 0 && offset < 0.58) {
      const launchEnvelope = Math.pow(Math.sin((offset / 0.58) * Math.PI), 1.15)
      const naturalExtra = primarySize - baseSize
      const boost = Math.max(0, minDesiredStretch - naturalExtra) * launchEnvelope
      if (boost > 0) {
        if (dir > 0) edgeEnd += boost
        else edgeStart -= boost
        primarySize += boost
      }
    }

    // 抵达阶段轻微压缩回弹
    if (travel >= 1 && offset >= 0.56 && offset < 0.94) {
      const settleWave = Math.sin(((offset - 0.56) / 0.38) * Math.PI)
      const squashDelta = Math.max(0, toPrimarySize * settleSquashAmount * settleWave)
      if (primarySize - squashDelta >= minSafeSize) {
        if (dir > 0) edgeEnd -= squashDelta
        else edgeStart += squashDelta
        primarySize -= squashDelta
      }
    }

    // 远距离跨多标签跳转时限制极端形变比例，保留领先边界的动态速度感
    if (primarySize > maxSafeSize) {
      if (dir > 0) {
        edgeStart = edgeEnd - maxSafeSize
      } else {
        edgeEnd = edgeStart + maxSafeSize
      }
      primarySize = maxSafeSize
    }

    const crossPos = fromCrossPos + (toCrossPos - fromCrossPos) * pTrail
    const crossSize = fromCrossSize + (toCrossSize - fromCrossSize) * pTrail

    const stretchRatio = primarySize / Math.max(1, baseSize)
    const orthoScale = Math.min(
      1.018,
      Math.max(0.91, Math.pow(1 / Math.max(0.84, stretchRatio), crossCoupling)),
    )

    const sampleRect: SquashRect = isX
      ? { left: edgeStart, top: crossPos, width: primarySize, height: crossSize }
      : { left: crossPos, top: edgeStart, width: crossSize, height: primarySize }

    keyframes.push(
      buildKeyframe(
        sampleRect,
        isX ? 1 : orthoScale,
        isX ? orthoScale : 1,
        Number(offset.toFixed(4)),
      ),
    )
  }

  return keyframes
}

export function applyThumbRect(thumbEl: HTMLElement, rect: SquashRect): void {
  thumbEl.style.left = `${rect.left.toFixed(2).replace(/\.00$/, '')}px`
  thumbEl.style.top = `${rect.top.toFixed(2).replace(/\.00$/, '')}px`
  thumbEl.style.width = `${Math.max(0, rect.width).toFixed(2).replace(/\.00$/, '')}px`
  thumbEl.style.height = `${Math.max(0, rect.height).toFixed(2).replace(/\.00$/, '')}px`
}

/**
 * 驱动独立滑块节点完成从 fromRect 到 toRect 的弹性形变移动；
 * 在减弱动态或无 WAAPI 环境直接瞬时同步终态并清零临时合成标记。
 */
export function animateSquashThumb(
  thumbEl: HTMLElement,
  fromRect: SquashRect,
  toRect: SquashRect,
  options: SquashStretchOptions = {},
): SquashAnimationHandle {
  applyThumbRect(thumbEl, toRect)

  if (
    prefersReducedMotion()
    || !supportsModalWaapi(thumbEl)
    || rectsNearlyEqual(fromRect, toRect)
  ) {
    thumbEl.style.willChange = ''
    thumbEl.style.transform = ''
    options.onFinish?.()
    return {
      animation: null,
      finished: Promise.resolve(),
      cancel: () => {},
    }
  }

  const duration = Math.max(80, options.durationMs ?? SQUASH_STRETCH_CONFIG.durationMs)
  const keyframes = sampleSquashStretchKeyframes(fromRect, toRect, { ...options, durationMs: duration })

  let settled = false
  const cleanup = () => {
    if (settled) return
    settled = true
    thumbEl.style.willChange = ''
    thumbEl.style.transform = ''
  }

  thumbEl.style.willChange = 'left, top, width, height, transform'
  const animation = thumbEl.animate(keyframes, {
    duration,
    easing: 'linear',
    fill: 'none',
  })

  animation.onfinish = () => {
    cleanup()
    options.onFinish?.()
  }
  animation.oncancel = () => {
    cleanup()
  }

  const finished = Promise.resolve(animation.finished)
    .catch(() => {})
    .then(() => {
      cleanup()
    })

  return {
    animation,
    finished,
    cancel: () => {
      try {
        animation.cancel()
      } catch {
        // Ignore already-finished animations
      }
      cleanup()
    },
  }
}
