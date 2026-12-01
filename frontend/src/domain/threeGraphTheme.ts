import { threeGraph } from './vizPalette'

export interface ThreeGraphPalette {
  background: string
  labelFill: string
  nodeDefault: string
  nodeSelected: string
  edgeDefault: string
  edgeSelected: string
  ambientLight: string
  ambientIntensity: number
  directionalLight: string
  directionalIntensity: number
}

// 3D 知识图谱浅/深色主题色板，统一从 vizPalette 获取颜色令牌
export function resolveThreeGraphPalette(isDark: boolean): ThreeGraphPalette {
  return threeGraph(isDark)
}
