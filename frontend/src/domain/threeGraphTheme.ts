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

// 3D 知识图谱浅/深色主题色板，与 2D 图谱和全局设计令牌保持一致
export function resolveThreeGraphPalette(isDark: boolean): ThreeGraphPalette {
  if (isDark) {
    return {
      background: '#172320',
      labelFill: '#e6f0ed',
      nodeDefault: '#2f7a6d',
      nodeSelected: '#5dd0c0',
      edgeDefault: '#46635b',
      edgeSelected: '#40b8a8',
      ambientLight: '#d9ece7',
      ambientIntensity: 2.2,
      directionalLight: '#5dd0c0',
      directionalIntensity: 2.2,
    }
  }
  return {
    background: '#f7f8fa',
    labelFill: '#172b27',
    nodeDefault: '#7dbda0',
    nodeSelected: '#0f665e',
    edgeDefault: '#9eb8aa',
    edgeSelected: '#2c7c72',
    ambientLight: '#ffffff',
    ambientIntensity: 2.1,
    directionalLight: '#d7f2e2',
    directionalIntensity: 2.5,
  }
}
