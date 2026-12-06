import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  animateSquashThumb,
  measureRelativeRect,
  resolvePrimaryAxis,
  sampleSquashStretchKeyframes,
  SQUASH_STRETCH_CONFIG,
  type SquashRect,
} from './squashStretchMotion'

function parsePx(value: unknown): number {
  return Number.parseFloat(String(value ?? '0'))
}

function parseScale3d(transform: unknown): { sx: number; sy: number } {
  const match = String(transform ?? '').match(/scale3d\(([^,]+),\s*([^,]+),\s*[^)]+\)/)
  if (!match) return { sx: 1, sy: 1 }
  return {
    sx: Number.parseFloat(match[1] ?? '1'),
    sy: Number.parseFloat(match[2] ?? '1'),
  }
}

describe('squashStretchMotion physics & WAAPI keyframes', () => {
  const origMatchMedia = window.matchMedia
  afterEach(() => {
    vi.restoreAllMocks()
    Object.defineProperty(window, 'matchMedia', { value: origMatchMedia, configurable: true, writable: true })
  })

  it('determines primary motion axis from delta geometry', () => {
    const base: SquashRect = { left: 4, top: 4, width: 80, height: 32 }
    expect(resolvePrimaryAxis(base, { left: 100, top: 4, width: 80, height: 32 })).toBe('x')
    expect(resolvePrimaryAxis(base, { left: 4, top: 72, width: 80, height: 32 })).toBe('y')
    expect(resolvePrimaryAxis(base, { left: 140, top: 44, width: 80, height: 32 })).toBe('x')
    expect(resolvePrimaryAxis(base, { left: 20, top: 88, width: 80, height: 32 })).toBe('y')
  })

  it('stretches width horizontally during takeoff & travel, squashes orthogonally, then settles elastically back to exact target width', () => {
    const fromRect: SquashRect = { left: 4, top: 4, width: 80, height: 32 }
    const toRect: SquashRect = { left: 172, top: 4, width: 80, height: 32 }

    const keyframes = sampleSquashStretchKeyframes(fromRect, toRect)
    expect(keyframes.length).toBeGreaterThanOrEqual(30)

    const first = keyframes[0]!
    const last = keyframes[keyframes.length - 1]!
    expect(parsePx(first.left)).toBeCloseTo(4, 2)
    expect(parsePx(first.width)).toBeCloseTo(80, 2)
    expect(parseScale3d(first.transform)).toEqual({ sx: 1, sy: 1 })

    expect(parsePx(last.left)).toBeCloseTo(172, 2)
    expect(parsePx(last.top)).toBeCloseTo(4, 2)
    expect(parsePx(last.width)).toBeCloseTo(80, 2)
    expect(parsePx(last.height)).toBeCloseTo(32, 2)
    expect(parseScale3d(last.transform)).toEqual({ sx: 1, sy: 1 })

    const widths = keyframes.map((kf) => parsePx(kf.width))
    const rightEdges = keyframes.map((kf) => parsePx(kf.left) + parsePx(kf.width))
    const scalesY = keyframes.map((kf) => parseScale3d(kf.transform).sy)

    // 起步与途中发生自然流畅的横向拉伸
    const peakWidth = Math.max(...widths)
    expect(peakWidth).toBeGreaterThan(80 * 1.12)
    expect(peakWidth).toBeLessThan(80 * SQUASH_STRETCH_CONFIG.maxStretchRatio + 32)

    // 起步期宽度连续增大，不存在瞬间跳变
    expect(widths[2]!).toBeGreaterThan(widths[0]!)
    expect(widths[5]!).toBeGreaterThan(widths[2]!)

    // 横向拉伸阶段正交轴 Y 轻柔收缩，避免夸张扁塌
    expect(Math.min(...scalesY)).toBeLessThan(0.98)
    expect(Math.min(...scalesY)).toBeGreaterThanOrEqual(0.91)

    // 克制弹性缓动：前导右边缘微弱过冲后顺滑落稳回目标 252
    const peakRight = Math.max(...rightEdges)
    expect(peakRight).toBeGreaterThan(252.2)
    expect(peakRight).toBeLessThan(258)
  })

  it('stretches vertically along Y axis for vertical sidebar/menu switches while compressing X slightly', () => {
    const fromRect: SquashRect = { left: 8, top: 6, width: 204, height: 38 }
    const toRect: SquashRect = { left: 8, top: 120, width: 204, height: 38 }

    const keyframes = sampleSquashStretchKeyframes(fromRect, toRect)
    const heights = keyframes.map((kf) => parsePx(kf.height))
    const scalesX = keyframes.map((kf) => parseScale3d(kf.transform).sx)

    expect(Math.max(...heights)).toBeGreaterThan(38 * 1.12)
    expect(Math.min(...scalesX)).toBeLessThan(0.98)

    const last = keyframes[keyframes.length - 1]!
    expect(parsePx(last.top)).toBeCloseTo(120, 2)
    expect(parsePx(last.height)).toBeCloseTo(38, 2)
    expect(parseScale3d(last.transform)).toEqual({ sx: 1, sy: 1 })
  })

  it('handles narrow-to-wide, wide-to-narrow, and tiny-step jumps cleanly without collapsing', () => {
    const narrow: SquashRect = { left: 4, top: 4, width: 48, height: 28 }
    const wide: SquashRect = { left: 164, top: 4, width: 156, height: 28 }

    const fwd = sampleSquashStretchKeyframes(narrow, wide)
    const rev = sampleSquashStretchKeyframes(wide, narrow)

    for (const kf of [...fwd, ...rev]) {
      expect(parsePx(kf.width)).toBeGreaterThanOrEqual(48 * 0.9)
    }
    expect(parsePx(fwd[fwd.length - 1]!.width)).toBeCloseTo(156, 2)
    expect(parsePx(rev[rev.length - 1]!.width)).toBeCloseTo(48, 2)

    // 小距离切换（如紧邻小开关或相邻 28px 位移）也应提供克制自然拉伸脉冲
    const tinyA: SquashRect = { left: 2, top: 2, width: 32, height: 24 }
    const tinyB: SquashRect = { left: 30, top: 2, width: 32, height: 24 }
    const tinyFrames = sampleSquashStretchKeyframes(tinyA, tinyB)
    expect(Math.max(...tinyFrames.map((kf) => parsePx(kf.width)))).toBeGreaterThan(32 * 1.07)
  })

  it('compensates parent CSS transform scale, border thickness, and track scroll offset when measuring rects', () => {
    const trackEl = document.createElement('div')
    const itemEl = document.createElement('button')
    trackEl.appendChild(itemEl)

    Object.defineProperty(trackEl, 'offsetWidth', { value: 200, configurable: true })
    Object.defineProperty(trackEl, 'offsetHeight', { value: 100, configurable: true })
    Object.defineProperty(trackEl, 'scrollLeft', { value: 24, configurable: true })
    Object.defineProperty(trackEl, 'scrollTop', { value: 12, configurable: true })

    vi.spyOn(window, 'getComputedStyle').mockReturnValue({
      borderLeftWidth: '2px',
      borderTopWidth: '1px',
    } as CSSStyleDeclaration)

    // 模拟父弹窗进入动画处于 scale(0.8) 时的 getBoundingClientRect
    trackEl.getBoundingClientRect = () =>
      ({ left: 100, top: 50, width: 160, height: 80, right: 260, bottom: 130, x: 100, y: 50, toJSON: () => ({}) }) as DOMRect
    itemEl.getBoundingClientRect = () =>
      ({ left: 160, top: 74, width: 64, height: 24, right: 224, bottom: 98, x: 160, y: 74, toJSON: () => ({}) }) as DOMRect

    const rect = measureRelativeRect(trackEl, itemEl)
    // raw deltaLeft = (160 - 100) / 0.8 = 75 -> minus border 2 + scrollLeft 24 = 97
    expect(rect.left).toBeCloseTo(97, 2)
    // raw deltaTop = (74 - 50) / 0.8 = 30 -> minus border 1 + scrollTop 12 = 41
    expect(rect.top).toBeCloseTo(41, 2)
    expect(rect.width).toBeCloseTo(80, 2)
    expect(rect.height).toBeCloseTo(30, 2)
  })

  it('uses WAAPI animate when supported and clears temporary willChange cleanly on finish or reduced motion', () => {
    const thumb = document.createElement('span')
    const mockAnim = {
      cancel: vi.fn(),
      finished: Promise.resolve(),
      onfinish: null as null | (() => void),
    } as unknown as Animation
    const animateSpy = vi.fn(() => mockAnim)
    ;(thumb as unknown as { animate: typeof animateSpy }).animate = animateSpy

    vi.spyOn(window.navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 Chrome/126.0')
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: false } as MediaQueryList),
      configurable: true,
      writable: true,
    })

    const fromRect: SquashRect = { left: 4, top: 4, width: 72, height: 30 }
    const toRect: SquashRect = { left: 84, top: 4, width: 92, height: 30 }
    const handle = animateSquashThumb(thumb, fromRect, toRect)

    expect(animateSpy).toHaveBeenCalledTimes(1)
    expect(thumb.style.left).toBe('84px')
    expect(thumb.style.width).toBe('92px')
    expect(thumb.style.willChange).toContain('transform')

    mockAnim.onfinish?.(new Event('finish') as unknown as AnimationPlaybackEvent)
    expect(thumb.style.willChange).toBe('')
    expect(thumb.style.transform).toBe('')

    handle.cancel()

    // prefers-reduced-motion: reduce 立即静默定位且不触发 WAAPI 动画
    animateSpy.mockClear()
    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn().mockReturnValue({ matches: true } as MediaQueryList),
      configurable: true,
      writable: true,
    })
    animateSquashThumb(thumb, fromRect, { left: 180, top: 4, width: 70, height: 30 })
    expect(animateSpy).not.toHaveBeenCalled()
    expect(thumb.style.left).toBe('180px')
    expect(thumb.style.width).toBe('70px')
  })
})
