// 全局可视化色板与字体真相源：与 styles-design-system.css 中的浅/深色令牌保持一致
export const fontFamily = "'DM Sans Variable','DM Sans','Noto Sans SC','PingFang SC','Microsoft YaHei',sans-serif"

export interface VizPalette {
  text: string
  muted: string
  line: string
  chartSurface: string
  surfaceSoft: string
  accent: string
  accentStrong: string
  accentSoft: string
  accentMuted: string
  info: string
  warning: string
  danger: string
  terracotta: string
  borderStrong: string
  areaSoft: string
  radarAreaSoft: string
  series: readonly [string, string, string, string, string]
  heat: readonly [string, string, string]
}

export function getVizPalette(isDark = false): VizPalette {
  const base = isDark
    ? {
        text: '#e6f0ed',
        muted: '#adc2bc',
        line: '#293c37',
        chartSurface: '#172320',
        surfaceSoft: '#172320',
        accent: '#40b8a8',
        accentStrong: '#5dd0c0',
        accentSoft: '#183631',
        accentMuted: '#2d7c70',
        info: '#6bb0d1',
        warning: '#dfa34b',
        danger: '#e28175',
        terracotta: '#df997c',
        borderStrong: '#46635b',
        areaSoft: 'rgba(64,184,168,.16)',
        radarAreaSoft: 'rgba(64, 184, 168, 0.24)',
        heat: ['#1b2b27', '#24685f', '#5dd0c0'] as const,
      }
    : {
        text: '#172b27',
        muted: '#52645f',
        line: '#dce5e3',
        chartSurface: '#ffffff',
        surfaceSoft: '#f7f8fa',
        accent: '#0f665e',
        accentStrong: '#0b514b',
        accentSoft: '#e9f3f1',
        accentMuted: '#b7d9d2',
        info: '#355f75',
        warning: '#80591c',
        danger: '#94493f',
        terracotta: '#c98772',
        borderStrong: '#849b95',
        areaSoft: 'rgba(15,102,94,.10)',
        radarAreaSoft: 'rgba(15, 102, 94, 0.2)',
        heat: ['#eef2f3', '#5bb4a6', '#0b514b'] as const,
      }

  return {
    ...base,
    series: [base.accent, base.info, base.warning, base.terracotta, base.accentStrong] as const,
  }
}

export function series(isDark = false): readonly [string, string, string, string, string] {
  return getVizPalette(isDark).series
}

export function heat(isDark = false): readonly [string, string, string] {
  return getVizPalette(isDark).heat
}

export function graph2d(isDark = false) {
  const p = getVizPalette(isDark)
  if (isDark) {
    return {
      nodeSelectedFill: p.accent,
      nodeBridgeFill: '#2b4b43',
      nodeDefaultFill: p.heat[0],
      nodeBridgeStroke: '#6fe0cf',
      nodeDefaultStroke: p.accent,
      labelFill: p.text,
      edgeBridgeStroke: p.accentStrong,
      edgeWeakStroke: p.danger,
      edgeRepairedStroke: p.accentStrong,
      edgeDefaultStroke: '#5c7870',
      edgeLabelFill: p.muted,
      edgeLabelBackgroundFill: p.chartSurface,
    }
  }
  return {
    nodeSelectedFill: '#176b57',
    nodeBridgeFill: '#cdebe1',
    nodeDefaultFill: '#e6f3ed',
    nodeBridgeStroke: p.accentStrong,
    nodeDefaultStroke: '#348b70',
    labelFill: '#19332c',
    edgeBridgeStroke: p.accent,
    edgeWeakStroke: p.danger,
    edgeRepairedStroke: p.accent,
    edgeDefaultStroke: p.borderStrong,
    edgeLabelFill: '#475b56',
    edgeLabelBackgroundFill: p.surfaceSoft,
  }
}

export function mastery(isDark = false) {
  const p = getVizPalette(isDark)
  if (isDark) {
    return {
      masteredFill: '#183b32',
      blockedFill: '#38201e',
      pendingFill: '#362b16',
      masteredStroke: p.accent,
      blockedStroke: p.danger,
      pendingStroke: p.warning,
      labelFill: p.text,
      edgeStroke: '#5a766d',
      edgeLabelFill: p.muted,
    }
  }
  return {
    masteredFill: '#d9eee0',
    blockedFill: '#f4e2da',
    pendingFill: '#fff4d8',
    masteredStroke: '#4b986b',
    blockedStroke: '#b86d59',
    pendingStroke: '#c79a42',
    labelFill: '#19332c',
    edgeStroke: '#9bafa3',
    edgeLabelFill: '#60766e',
  }
}

export function mermaidThemeVariables(isDark = false) {
  const p = getVizPalette(isDark)
  if (isDark) {
    return {
      background: '#111a18',
      primaryColor: p.accentSoft,
      primaryTextColor: p.text,
      primaryBorderColor: p.accent,
      lineColor: '#86a099',
      secondaryColor: p.chartSurface,
      tertiaryColor: '#1e2e2a',
      fontFamily,
    }
  }
  return {
    background: p.chartSurface,
    primaryColor: p.accentSoft,
    primaryTextColor: p.text,
    primaryBorderColor: '#2c7c72',
    lineColor: p.muted,
    secondaryColor: p.surfaceSoft,
    tertiaryColor: '#eef2f3',
    fontFamily,
  }
}

export function threeGraph(isDark = false) {
  const p = getVizPalette(isDark)
  if (isDark) {
    return {
      background: p.surfaceSoft,
      labelFill: p.text,
      nodeDefault: '#2f7a6d',
      nodeSelected: p.accentStrong,
      edgeDefault: p.borderStrong,
      edgeSelected: p.accent,
      ambientLight: '#d9ece7',
      ambientIntensity: 2.2,
      directionalLight: p.accentStrong,
      directionalIntensity: 2.2,
    }
  }
  return {
    background: p.surfaceSoft,
    labelFill: p.text,
    nodeDefault: '#7dbda0',
    nodeSelected: p.accent,
    edgeDefault: '#9eb8aa',
    edgeSelected: '#2c7c72',
    ambientLight: p.chartSurface,
    ambientIntensity: 2.1,
    directionalLight: '#d7f2e2',
    directionalIntensity: 2.5,
  }
}
