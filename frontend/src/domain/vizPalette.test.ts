import { describe, expect, it } from 'vitest'
import {
  fontFamily,
  getVizPalette,
  graph2d,
  heat,
  mastery,
  mermaidThemeVariables,
  series,
  threeGraph,
} from './vizPalette'

describe('vizPalette runtime helpers', () => {
  it('provides complete light/dark palettes, series, heat scales, and DM Sans Variable font', () => {
    expect(fontFamily).toContain('DM Sans Variable')

    const light = getVizPalette(false)
    const dark = getVizPalette(true)

    expect(light.series).toEqual(series(false))
    expect(dark.series).toEqual(series(true))
    expect(light.series).toHaveLength(5)
    expect(dark.series).toHaveLength(5)

    expect(light.heat).toEqual(heat(false))
    expect(dark.heat).toEqual(heat(true))
    expect(light.heat).toHaveLength(3)
    expect(dark.heat).toHaveLength(3)

    expect(dark.chartSurface).not.toBe(light.chartSurface)
    expect(dark.text).not.toBe(light.text)
    expect(dark.accent).not.toBe(light.accent)
  })

  it('provides distinct theme palettes for 2D graph, mastery map, 3D graph, and mermaid diagrams', () => {
    const gLight = graph2d(false)
    const gDark = graph2d(true)
    expect(gDark.nodeDefaultFill).not.toBe(gLight.nodeDefaultFill)
    expect(gDark.edgeLabelBackgroundFill).not.toBe(gLight.edgeLabelBackgroundFill)

    const mLight = mastery(false)
    const mDark = mastery(true)
    expect(mDark.masteredFill).not.toBe(mLight.masteredFill)
    expect(mDark.blockedStroke).not.toBe(mLight.blockedStroke)

    const mmLight = mermaidThemeVariables(false)
    const mmDark = mermaidThemeVariables(true)
    expect(mmLight.fontFamily).toBe(fontFamily)
    expect(mmDark.fontFamily).toBe(fontFamily)
    expect(mmDark.background).not.toBe(mmLight.background)

    const tLight = threeGraph(false)
    const tDark = threeGraph(true)
    expect(tDark.background).not.toBe(tLight.background)
    expect(tDark.nodeSelected).not.toBe(tLight.nodeSelected)
  })
})
