import { describe, expect, it } from 'vitest'
import { resolveThreeGraphPalette } from './threeGraphTheme'

describe('threeGraphTheme', () => {
  it('returns distinct light and dark palettes aligned with design system tokens', () => {
    const light = resolveThreeGraphPalette(false)
    const dark = resolveThreeGraphPalette(true)

    expect(light.background).toBe('#f7f8fa')
    expect(light.labelFill).toBe('#172b27')
    expect(dark.background).toBe('#172320')
    expect(dark.labelFill).toBe('#e6f0ed')
    expect(dark.background).not.toBe(light.background)
    expect(dark.nodeSelected).not.toBe(light.nodeSelected)
  })
})
