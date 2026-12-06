/**
 * 多方向 Floating Dock 邻近缩放与弹性回落物理计算引擎（支持横向胶囊/图标栏与纵向左侧菜单栏）
 *
 * 为水平胶囊导航栏、图标工具栏与纵向左侧菜单项提供 macOS Dock 式平滑交互数学模型：
 * - 按指针沿主轴距离（raised-cosine C¹ 连续衰减函数）计算每项的放大倍率、上移高度与双轴扩展上限；
 * - 依据主轴实时尺寸增量与额外呼吸间距计算对称动态外边距（横向推开 marginLeft/Right，纵向推开 marginTop/Bottom），杜绝互相遮挡；
 * - 为内部 `.dock-label` 提供精确倒数缩放 `1 / scale`，保证浮起放大时文字字号在视觉上恒定不变；
 * - 离场采用欠阻尼弹性弹簧子步积分，收敛后干净清空全部内联样式。
 */

import { prefersReducedMotion } from './springModalMotion'

export type FloatingDockAxis = 'x' | 'y'
export type FloatingDockVariant = 'pill' | 'icon' | 'menu'

export interface FloatingDockMotionConfig {
  /** 最大放大倍率（>= 1） */
  maxScale: number
  /** 最大上移距离（px，实际通过 translateY(-liftPx) 向上位移） */
  maxLiftPx: number
  /** 指针邻近影响半径（px，超出该主轴距离影响为 0） */
  radiusPx: number
  /** 满倍率时主轴两侧各额外推开的间距增量（px） */
  maxMarginBonusPx: number
  /** 主轴单项最大总膨胀预算（px） */
  maxTotalExpandPx: number
  /** 正交轴最大总膨胀预算（px，为 0 表示不限制；用于限制全宽左侧菜单向两侧外扩避免裁切与出现横滚条） */
  maxCrossExpandPx: number
  /** 悬停追踪弹簧刚度与阻尼（快跟随、零拖影） */
  hoverStiffness: number
  hoverDamping: number
  /** 离场回落弹簧刚度与阻尼（欠阻尼 ζ≈0.57，呈现自然弹性回落） */
  exitStiffness: number
  exitDamping: number
}

export interface DockItemBaseMetric {
  /** 静止态水平中心坐标（以容器内部内容左边界为原点，含 scrollLeft） */
  centerOffsetX: number
  /** 静止态垂直中心坐标（以容器内部内容上边界为原点，含 scrollTop） */
  centerOffsetY?: number
  /** 静止态元素宽度（px） */
  baseWidth: number
  /** 静止态元素高度（px） */
  baseHeight: number
}

export interface DockTargetMetrics {
  /** 归一化邻近权重 [0, 1] */
  influence: number
  /** 目标缩放倍率 (>= 1) */
  scale: number
  /** 目标上移像素 (>= 0) */
  liftPx: number
  /** 主轴两侧对称动态外边距 (px, >= 0) */
  marginPx: number
  /** 当前项受双轴膨胀预算约束后的有效最大缩放倍率 */
  effectiveMaxScale: number
  /** 内部标签反向缩放倍率 (1 / scale) */
  labelScale: number
}

export interface DockSpringChannel {
  value: number
  velocity: number
}

export interface DockItemSpringState {
  scale: DockSpringChannel
  liftPx: DockSpringChannel
  marginPx: number
  effectiveMaxScale: number
}

export const FLOATING_DOCK_CONFIG: Record<FloatingDockVariant, FloatingDockMotionConfig> = {
  pill: {
    maxScale: 1.16,
    maxLiftPx: 5,
    radiusPx: 148,
    maxMarginBonusPx: 4,
    maxTotalExpandPx: 22,
    maxCrossExpandPx: 0,
    hoverStiffness: 520,
    hoverDamping: 38,
    exitStiffness: 310,
    exitDamping: 20,
  },
  icon: {
    maxScale: 1.22,
    maxLiftPx: 4.5,
    radiusPx: 104,
    maxMarginBonusPx: 4,
    maxTotalExpandPx: 18,
    maxCrossExpandPx: 0,
    hoverStiffness: 520,
    hoverDamping: 38,
    exitStiffness: 310,
    exitDamping: 20,
  },
  menu: {
    maxScale: 1.055,
    maxLiftPx: 2,
    radiusPx: 118,
    maxMarginBonusPx: 3.5,
    maxTotalExpandPx: 12,
    maxCrossExpandPx: 10,
    hoverStiffness: 520,
    hoverDamping: 38,
    exitStiffness: 310,
    exitDamping: 20,
  },
} as const

export function getFloatingDockPreset(variant: FloatingDockVariant = 'pill'): FloatingDockMotionConfig {
  return { ...FLOATING_DOCK_CONFIG[variant] }
}

/**
 * Raised-cosine 邻近影响曲线：距离为 0 时返回 1，距离 >= radiusPx 时平滑衰减为 0 且一阶导连续。
 */
export function computeDockInfluence(distancePx: number, radiusPx: number): number {
  if (!Number.isFinite(distancePx) || !Number.isFinite(radiusPx) || radiusPx <= 0) {
    return 0
  }
  const absDist = Math.abs(distancePx)
  if (absDist >= radiusPx) return 0
  return 0.5 * (1 + Math.cos((Math.PI * absDist) / radiusPx))
}

/**
 * 计算单项在主轴与正交轴膨胀预算共同约束下的最大允许缩放倍率：
 * 既让短徽章拥有明确弹性，又确保左侧全宽菜单向左右外扩不超过容器留白，不触发横向滚动条或裁切。
 */
export function resolveEffectiveMaxScale(
  basePrimarySize: number,
  maxScale: number,
  maxTotalExpandPx: number,
  baseCrossSize = 0,
  maxCrossExpandPx = 0,
): number {
  let effective = Math.max(1, Number.isFinite(maxScale) ? maxScale : 1)
  if (Number.isFinite(basePrimarySize) && basePrimarySize > 0 && Number.isFinite(maxTotalExpandPx) && maxTotalExpandPx > 0) {
    effective = Math.min(effective, 1 + maxTotalExpandPx / basePrimarySize)
  }
  if (Number.isFinite(baseCrossSize) && baseCrossSize > 0 && Number.isFinite(maxCrossExpandPx) && maxCrossExpandPx > 0) {
    effective = Math.min(effective, 1 + maxCrossExpandPx / baseCrossSize)
  }
  return Math.max(1, effective)
}

/**
 * 根据实时缩放倍率与主轴基础尺寸计算单侧对称外边距（>= 0），
 * 精确补偿 scale(s) 向两侧扩展的尺寸 s_primary*(s-1)/2，并叠加呼吸边距。
 */
export function computeDynamicMarginPx(
  scale: number,
  basePrimarySize: number,
  effectiveMaxScale: number,
  maxMarginBonusPx: number,
): number {
  if (!Number.isFinite(scale) || scale <= 1) return 0
  const safeSize = Math.max(0, Number.isFinite(basePrimarySize) ? basePrimarySize : 0)
  const scaleDelta = scale - 1
  const halfExpand = (safeSize * scaleDelta) * 0.5
  const denom = Math.max(0.001, effectiveMaxScale - 1)
  const progress = Math.min(1.25, Math.max(0, scaleDelta / denom))
  const bonus = Math.max(0, Number.isFinite(maxMarginBonusPx) ? maxMarginBonusPx : 0) * progress
  return Math.max(0, halfExpand + bonus)
}

/**
 * 计算反向缩放倍率，使处于缩放容器内部的文字标签保持视觉字号 1:1 恒定。
 */
export function computeInverseLabelScale(itemScale: number): number {
  if (!Number.isFinite(itemScale) || itemScale <= 0.1) return 1
  return 1 / itemScale
}

/**
 * 基于静止中心坐标与指针沿主轴坐标计算单项完整目标态（支持 `'x'` 横向与 `'y'` 纵向）。
 */
export function computeDockTargetMetrics(
  metric: DockItemBaseMetric,
  pointerContentCoord: number | null,
  config: FloatingDockMotionConfig,
  reducedMotion = prefersReducedMotion(),
  axis: FloatingDockAxis = 'x',
): DockTargetMetrics {
  const basePrimary = axis === 'y' ? metric.baseHeight : metric.baseWidth
  const baseCross = axis === 'y' ? metric.baseWidth : metric.baseHeight
  const centerPrimary = axis === 'y' ? (metric.centerOffsetY ?? metric.centerOffsetX) : metric.centerOffsetX

  const effectiveMaxScale = resolveEffectiveMaxScale(
    basePrimary,
    config.maxScale,
    config.maxTotalExpandPx,
    baseCross,
    config.maxCrossExpandPx,
  )

  if (reducedMotion || pointerContentCoord === null || !Number.isFinite(pointerContentCoord)) {
    return {
      influence: 0,
      scale: 1,
      liftPx: 0,
      marginPx: 0,
      effectiveMaxScale,
      labelScale: 1,
    }
  }

  const influence = computeDockInfluence(pointerContentCoord - centerPrimary, config.radiusPx)
  const scale = 1 + (effectiveMaxScale - 1) * influence
  const liftPx = Math.max(0, config.maxLiftPx) * influence
  const marginPx = computeDynamicMarginPx(
    scale,
    basePrimary,
    effectiveMaxScale,
    config.maxMarginBonusPx,
  )

  return {
    influence,
    scale,
    liftPx,
    marginPx,
    effectiveMaxScale,
    labelScale: computeInverseLabelScale(scale),
  }
}

/**
 * 固定子步长的半隐式欧拉阻尼弹簧积分器：
 * 在掉帧或切页回来时自动限制最大步进时长并分片积分，保证欠阻尼弹性回落绝不发散。
 */
export function stepDockSpring(
  channel: DockSpringChannel,
  target: number,
  dtSec: number,
  stiffness: number,
  damping: number,
): DockSpringChannel {
  const clampedDt = Math.min(0.05, Math.max(0, Number.isFinite(dtSec) ? dtSec : 0))
  if (clampedDt <= 0) return { ...channel }

  const subStepMax = 0.008
  const steps = Math.max(1, Math.ceil(clampedDt / subStepMax))
  const subDt = clampedDt / steps

  let x = Number.isFinite(channel.value) ? channel.value : target
  let v = Number.isFinite(channel.velocity) ? channel.velocity : 0

  for (let i = 0; i < steps; i++) {
    const force = -stiffness * (x - target) - damping * v
    v += force * subDt
    x += v * subDt
  }

  return { value: x, velocity: v }
}

/**
 * 判断一项是否已完全收敛回静止态（可停止 rAF 并清理全部内联变换）。
 */
export function isDockItemSettled(state: DockItemSpringState): boolean {
  return (
    Math.abs(state.scale.value - 1) < 0.0008
    && Math.abs(state.scale.velocity) < 0.004
    && Math.abs(state.liftPx.value) < 0.04
    && Math.abs(state.liftPx.velocity) < 0.25
    && state.marginPx < 0.04
  )
}

export function createIdleDockItemState(effectiveMaxScale = 1.16): DockItemSpringState {
  return {
    scale: { value: 1, velocity: 0 },
    liftPx: { value: 0, velocity: 0 },
    marginPx: 0,
    effectiveMaxScale,
  }
}
