import { describe, expect, it } from 'vitest'
import {
  computeDockInfluence,
  computeDockTargetMetrics,
  computeDynamicMarginPx,
  computeInverseLabelScale,
  createIdleDockItemState,
  getFloatingDockPreset,
  isDockItemSettled,
  resolveEffectiveMaxScale,
  stepDockSpring,
} from './floatingDockMotion'

describe('floatingDockMotion physics', () => {
  it('computes C1 raised-cosine proximity influence decaying smoothly to zero at radius', () => {
    expect(computeDockInfluence(0, 140)).toBeCloseTo(1, 5)
    expect(computeDockInfluence(70, 140)).toBeCloseTo(0.5, 5)
    expect(computeDockInfluence(-70, 140)).toBeCloseTo(0.5, 5)
    expect(computeDockInfluence(140, 140)).toBeCloseTo(0, 6)
    expect(computeDockInfluence(220, 140)).toBe(0)
  })

  it('guarantees zero overlap via symmetric dynamic margin push and exact inverse label scale', () => {
    const preset = getFloatingDockPreset('pill')
    const baseWidth = 100
    const target = computeDockTargetMetrics(
      { centerOffsetX: 150, baseWidth, baseHeight: 30 },
      150,
      preset,
      false,
    )

    expect(target.influence).toBeCloseTo(1, 5)
    expect(target.scale).toBeCloseTo(preset.maxScale, 4)
    expect(target.liftPx).toBeCloseTo(preset.maxLiftPx, 4)

    // 视觉半宽扩展 w * (s - 1) / 2，动态单侧边距必须大于视觉扩展半宽，避免遮挡相邻图标/按钮
    const visualHalfExpand = (baseWidth * (target.scale - 1)) / 2
    expect(target.marginPx).toBeGreaterThanOrEqual(visualHalfExpand + preset.maxMarginBonusPx - 0.01)

    // 反向缩放标签确保组合渲染倍率恒定为 1.0（文字字号恒定不模糊、不跳变）
    expect(target.scale * target.labelScale).toBeCloseTo(1, 6)
    expect(computeInverseLabelScale(1.25)).toBeCloseTo(0.8, 6)
  })

  it('caps horizontal expansion on wide Chinese pills while preserving overlap-free margins', () => {
    const wideMax = resolveEffectiveMaxScale(220, 1.2, 22)
    expect(wideMax).toBeCloseTo(1.1, 4)
    const margin = computeDynamicMarginPx(wideMax, 220, wideMax, 4)
    // 总膨胀 22px -> 半膨胀 11px + bonus 4px = 15px
    expect(margin).toBeCloseTo(15, 4)
  })

  it('produces an underdamped elastic bounce and converges cleanly back to rest on exit', () => {
    const preset = getFloatingDockPreset('pill')
    let scale = { value: preset.maxScale, velocity: 0 }
    let lift = { value: preset.maxLiftPx, velocity: 0 }
    let minLiftSeen = lift.value
    let minScaleSeen = scale.value

    // 以 60fps 模拟 800ms 离场弹性回落
    for (let i = 0; i < 48; i++) {
      scale = stepDockSpring(scale, 1, 1 / 60, preset.exitStiffness, preset.exitDamping)
      lift = stepDockSpring(lift, 0, 1 / 60, preset.exitStiffness, preset.exitDamping)
      minLiftSeen = Math.min(minLiftSeen, lift.value)
      minScaleSeen = Math.min(minScaleSeen, scale.value)
    }

    // 欠阻尼离场应产生轻微过冲回弹（scale 略小于 1，lift 略低于 0），随后稳定收敛回静止态
    expect(minScaleSeen).toBeLessThan(1)
    expect(minLiftSeen).toBeLessThan(0)
    expect(Math.abs(scale.value - 1)).toBeLessThan(0.01)
    expect(Math.abs(lift.value)).toBeLessThan(0.25)

    const settledState = createIdleDockItemState(preset.maxScale)
    expect(isDockItemSettled(settledState)).toBe(true)
  })

  it('stays neutral under prefers-reduced-motion', () => {
    const preset = getFloatingDockPreset('icon')
    const reduced = computeDockTargetMetrics(
      { centerOffsetX: 60, baseWidth: 40, baseHeight: 40 },
      60,
      preset,
      true,
    )
    expect(reduced.scale).toBe(1)
    expect(reduced.liftPx).toBe(0)
    expect(reduced.marginPx).toBe(0)
    expect(reduced.labelScale).toBe(1)
  })

  it('supports vertical Y-axis menu docks with cross-axis horizontal safety budget', () => {
    const preset = getFloatingDockPreset('menu')
    // 全宽 210px 菜单项受到 maxCrossExpandPx=10 约束：最大放大倍率约 1.0476（左右各仅扩展 5px，绝不裁切侧栏）
    const target = computeDockTargetMetrics(
      { centerOffsetX: 105, centerOffsetY: 90, baseWidth: 210, baseHeight: 42 },
      90,
      preset,
      false,
      'y',
    )

    expect(target.influence).toBeCloseTo(1, 5)
    expect(target.scale).toBeCloseTo(1 + 10 / 210, 4)
    expect(target.liftPx).toBeCloseTo(preset.maxLiftPx, 4)
    expect(target.marginPx).toBeGreaterThanOrEqual((42 * (target.scale - 1)) / 2 + preset.maxMarginBonusPx - 0.01)
    expect(target.scale * target.labelScale).toBeCloseTo(1, 6)
  })
})
