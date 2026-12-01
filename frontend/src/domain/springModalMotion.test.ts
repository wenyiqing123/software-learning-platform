import { describe, expect, it } from 'vitest'
import {
  evaluateSpring,
  generateSpringLinearEasing,
  sampleSpringScaleKeyframes,
  SPRING_MODAL_CONFIG,
} from './springModalMotion'

describe('springModalMotion physics & keyframes', () => {
  it('evaluates damped harmonic spring (k=260, c=20, m=1) with subtle overshoot and clean settling', () => {
    expect(SPRING_MODAL_CONFIG.stiffness).toBe(260)
    expect(SPRING_MODAL_CONFIG.damping).toBe(20)
    expect(SPRING_MODAL_CONFIG.mass).toBe(1)
    expect(SPRING_MODAL_CONFIG.backdropOpacity).toBe(0.45)

    expect(evaluateSpring(0)).toBe(0)
    expect(evaluateSpring(-0.1)).toBe(0)

    // 首次峰值时间 t = pi / omega_d ≈ 0.248s，预期小幅过冲 ~1.083
    let maxProgress = 0
    for (let t = 0; t <= 0.6; t += 0.002) {
      maxProgress = Math.max(maxProgress, evaluateSpring(t))
    }
    expect(maxProgress).toBeGreaterThan(1.05)
    expect(maxProgress).toBeLessThan(1.12)

    // 收敛到稳态 1
    expect(Math.abs(evaluateSpring(0.56) - 1)).toBeLessThan(0.01)
    expect(Math.abs(evaluateSpring(1.2) - 1)).toBeLessThan(0.0001)
  })

  it('samples scale keyframes from 0.8 to 1 with exact endpoints and gentle overshoot', () => {
    const keyframes = sampleSpringScaleKeyframes(0.8, 1, 56, 560)
    expect(keyframes.length).toBe(57)
    expect(keyframes[0]).toEqual({ offset: 0, transform: 'scale(0.80000)' })
    expect(keyframes[keyframes.length - 1]).toEqual({ offset: 1, transform: 'scale(1.00000)' })

    const scales = keyframes.map((kf) => {
      const m = String(kf.transform).match(/scale\(([^)]+)\)/)
      return Number.parseFloat(m?.[1] ?? '0')
    })
    const peakScale = Math.max(...scales)
    expect(peakScale).toBeGreaterThan(1.01)
    expect(peakScale).toBeLessThan(1.025)
  })

  it('supports interrupted enter re-sampling starting from current scale', () => {
    const keyframes = sampleSpringScaleKeyframes(0.96, 1, 20, 560)
    expect(keyframes[0]).toEqual({ offset: 0, transform: 'scale(0.96000)' })
    expect(keyframes[keyframes.length - 1]).toEqual({ offset: 1, transform: 'scale(1.00000)' })
  })

  it('generates valid CSS linear() easing curve starting at 0 and ending at 1', () => {
    const easing = generateSpringLinearEasing(20, 560)
    expect(easing.startsWith('linear(0,')).toBe(true)
    expect(easing.endsWith(', 1)')).toBe(true)
  })
})
