import type { LipSyncWeights } from '../composables/useAudioLipSync'

export type AvatarState = 'greeting' | 'idle' | 'thinking' | 'speaking' | 'happy'
export type AvatarPoseKey =
  | 'cheer'
  | 'idle'
  | 'cozy'
  | 'waveAlt'
  | 'rest'
  | 'play'
  | 'eat'
  | 'sleep'
  | 'think'
  | 'readLeft'
  | 'readRight'

export type IdleMotionKind =
  | 'breathe'
  | 'wave'
  | 'play'
  | 'tilt'
  | 'eat'
  | 'rest'
  | 'ponder'
  | 'stretch'
  | 'hop'
  | 'sway'
  | 'sleep'

export type AvatarExpression = 'calm' | 'pondering' | 'focused' | 'enthusiastic' | 'cheerful'
export type MouthViseme = 'closed' | 'aa' | 'oh' | 'ou' | 'ih' | 'cat' | 'pout'

export interface PoseAnchorConfig {
  mouth: [number, number]
  mouthMaskColor?: string
  eyeSkinColor?: string
  leftEye?: [number, number]
  rightEye?: [number, number]
  eyesClosed?: boolean
  leftEyeWink?: boolean
  fingertip?: [number, number] | null
}

export interface AvatarSkinEntry {
  id: string
  name: string
  imageUrl?: string
  fallbackImageUrl: string
  tone: string
  mouth?: [number, number]
  poses?: Partial<Record<AvatarPoseKey, string>>
  poseAnchors?: Partial<Record<AvatarPoseKey, PoseAnchorConfig>>
}

export interface AvatarManifest {
  version: number
  defaultSkin: string
  fallbackImageUrl: string
  tts?: {
    defaultVoice?: string
    defaultRate?: number
    defaultAutoSpeak?: boolean
  }
  poseAnchors?: Partial<Record<AvatarPoseKey, PoseAnchorConfig>>
  skins: AvatarSkinEntry[]
}

export const DEFAULT_POSE_ANCHORS: Partial<Record<AvatarPoseKey, PoseAnchorConfig>> = {
  idle: {
    mouth: [144.0, 130.5],
    mouthMaskColor: '#fcede8',
    eyeSkinColor: '#fbe0e0',
    leftEye: [118.0, 114.5],
    rightEye: [168.0, 114.5],
    eyesClosed: false,
    leftEyeWink: false,
  },
  cozy: {
    mouth: [141.6, 141.5],
    mouthMaskColor: '#fcede8',
    eyeSkinColor: '#fcede8',
    leftEye: [115.5, 124.5],
    rightEye: [164.5, 122.5],
    eyesClosed: false,
    leftEyeWink: true,
  },
  waveAlt: {
    mouth: [142.0, 141.5],
    mouthMaskColor: '#fbece7',
    eyeSkinColor: '#faece7',
    leftEye: [116.0, 125.0],
    rightEye: [164.5, 123.0],
    eyesClosed: false,
    leftEyeWink: true,
  },
  rest: {
    mouth: [142.5, 142.5],
    mouthMaskColor: '#fce9e2',
    eyeSkinColor: '#fce9e2',
    leftEye: [117.0, 125.5],
    rightEye: [166.0, 124.0],
    eyesClosed: true,
    leftEyeWink: true,
  },
  play: {
    mouth: [143.5, 131.5],
    mouthMaskColor: '#fbeae3',
    eyeSkinColor: '#fbeae3',
    leftEye: [118.0, 116.0],
    rightEye: [168.0, 116.0],
    eyesClosed: false,
    leftEyeWink: false,
  },
  sleep: {
    mouth: [144.0, 131.5],
    mouthMaskColor: '#fcece6',
    eyeSkinColor: '#fcece6',
    leftEye: [118.0, 116.0],
    rightEye: [168.0, 115.0],
    eyesClosed: true,
    leftEyeWink: true,
  },
  think: {
    mouth: [136.5, 135.5],
    mouthMaskColor: '#fdeee7',
    eyeSkinColor: '#fdeee7',
    leftEye: [112.5, 120.5],
    rightEye: [165.0, 120.5],
    eyesClosed: false,
    leftEyeWink: false,
  },
  readLeft: {
    mouth: [138.0, 131.5],
    mouthMaskColor: '#fbeee8',
    eyeSkinColor: '#f5e5e0',
    leftEye: [114.0, 116.5],
    rightEye: [162.5, 116.5],
    eyesClosed: false,
    leftEyeWink: false,
    fingertip: [42, 136],
  },
  readRight: {
    mouth: [148.0, 142.5],
    mouthMaskColor: '#fbeee8',
    eyeSkinColor: '#f8e3e1',
    leftEye: [122.0, 124.5],
    rightEye: [172.0, 123.5],
    eyesClosed: false,
    leftEyeWink: false,
    fingertip: [239, 140],
  },
}

function buildBuiltinSkin(
  id: string,
  name: string,
  mouth: [number, number],
): AvatarSkinEntry {
  return {
    id,
    name,
    imageUrl: `/avatar/skins/${id}.png`,
    fallbackImageUrl: `/avatar/skins/${id}.png`,
    tone: id,
    mouth,
    poses: {
      cheer: `/avatar/skins/${id}.png`,
      idle: `/avatar/skins/${id}-idle.png`,
      cozy: `/avatar/skins/${id}-cozy.png`,
      waveAlt: `/avatar/skins/${id}-wave-alt.png`,
      rest: `/avatar/skins/${id}-rest.png`,
      play: `/avatar/skins/${id}-play.png`,
      sleep: `/avatar/skins/${id}-sleep.png`,
      think: `/avatar/skins/${id}-think.png`,
      readLeft: `/avatar/skins/${id}-read-left.png`,
      readRight: `/avatar/skins/${id}-read-right.png`,
    },
  }
}

export const DEFAULT_AVATAR_SKINS: AvatarSkinEntry[] = [
  buildBuiltinSkin('default', '星光原版', [137, 137]),
  buildBuiltinSkin('moonlight', '月光银白', [144, 138]),
  buildBuiltinSkin('sakura', '樱花粉恋', [143, 138.5]),
  buildBuiltinSkin('cyber', '赛博冰蓝', [140.5, 138.5]),
]

export const DEFAULT_MANIFEST: AvatarManifest = {
  version: 3,
  defaultSkin: 'default',
  fallbackImageUrl: '/avatar/skins/default.png',
  tts: {
    defaultVoice: 'custom-audio-clone',
    defaultRate: 1.0,
    defaultAutoSpeak: true,
  },
  poseAnchors: DEFAULT_POSE_ANCHORS,
  skins: DEFAULT_AVATAR_SKINS,
}

export const IDLE_MOTION_SEQUENCE: readonly IdleMotionKind[] = [
  'breathe',
  'wave',
  'play',
  'tilt',
  'eat',
  'rest',
  'ponder',
  'stretch',
  'hop',
  'sway',
]

export const IDLE_MOTION_TO_POSE: Record<IdleMotionKind, AvatarPoseKey> = {
  breathe: 'idle',
  wave: 'cozy',
  play: 'play',
  tilt: 'idle',
  eat: 'idle',
  rest: 'rest',
  ponder: 'think',
  stretch: 'cheer',
  hop: 'cheer',
  sway: 'cozy',
  sleep: 'sleep',
}

// 模拟真实吃甜点咀嚼的唇形权重节拍包络
export const CHEW_LIP_CYCLE: readonly LipSyncWeights[] = [
  { volume: 0.72, aa: 0.72, ih: 0.12, ou: 0.05, ee: 0.08, oh: 0.12 },
  { volume: 0.04, aa: 0.02, ih: 0.02, ou: 0.02, ee: 0.02, oh: 0.02 },
  { volume: 0.45, aa: 0.22, ih: 0.48, ou: 0.06, ee: 0.36, oh: 0.08 },
  { volume: 0.03, aa: 0.02, ih: 0.02, ou: 0.02, ee: 0.02, oh: 0.02 },
  { volume: 0.62, aa: 0.46, ih: 0.14, ou: 0.35, ee: 0.08, oh: 0.32 },
  { volume: 0.04, aa: 0.02, ih: 0.02, ou: 0.02, ee: 0.02, oh: 0.02 },
]

export function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value))
}

export function resolvePoseAnchor(
  skin: AvatarSkinEntry,
  pose: AvatarPoseKey,
  manifestAnchors?: Partial<Record<AvatarPoseKey, PoseAnchorConfig>>,
): PoseAnchorConfig {
  const builtin = DEFAULT_AVATAR_SKINS.find(s => s.id === skin.id)
  const fallbackMouth = skin.mouth || builtin?.mouth || [140, 138]
  if (pose === 'cheer') {
    return {
      mouth: fallbackMouth,
      eyesClosed: true,
      leftEyeWink: true,
    }
  }
  const effectiveLookup: AvatarPoseKey = pose === 'eat' ? 'idle' : pose
  const merged = skin.poseAnchors?.[pose] || manifestAnchors?.[pose] || DEFAULT_POSE_ANCHORS[pose] || DEFAULT_POSE_ANCHORS[effectiveLookup]
  if (merged) return merged
  return {
    mouth: fallbackMouth,
    eyesClosed: false,
    leftEyeWink: false,
  }
}

export function resolveFacialExpression(params: {
  avatarState: AvatarState
  idleActivity?: IdleMotionKind
  isActivelySpeaking: boolean
  isWaitingForFirstAudio: boolean
  hoverExcited: boolean
  hasPokeTip: boolean
  cursorProximity: number
  lipSyncWeights: LipSyncWeights
}): AvatarExpression {
  if (params.isWaitingForFirstAudio || params.avatarState === 'thinking') {
    return 'pondering'
  }
  if (params.isActivelySpeaking) {
    if (params.lipSyncWeights.volume > 0.62 || params.lipSyncWeights.aa > 0.55) {
      return 'enthusiastic'
    }
    return 'focused'
  }
  if (
    params.hoverExcited ||
    params.hasPokeTip ||
    params.cursorProximity > 0.35 ||
    params.avatarState === 'happy' ||
    params.avatarState === 'greeting' ||
    params.idleActivity === 'eat' ||
    params.idleActivity === 'play' ||
    params.idleActivity === 'wave'
  ) {
    return 'cheerful'
  }
  return 'calm'
}

export function resolveMouthViseme(
  weights: LipSyncWeights,
  isLipDriven: boolean,
  expression: AvatarExpression,
): MouthViseme {
  if (!isLipDriven) {
    if (expression === 'pondering') return 'pout'
    if (expression === 'cheerful') return 'cat'
    return 'closed'
  }

  const peak = Math.max(weights.volume, weights.aa * 0.9, weights.oh * 0.85, weights.ou * 0.85, weights.ih * 0.8)
  if (peak < 0.06 && weights.volume < 0.05) {
    return 'closed'
  }
  if (weights.ou >= 0.34 && weights.ou >= weights.aa * 0.85) {
    return 'ou'
  }
  if (weights.oh >= 0.34 && weights.oh > weights.aa * 0.9) {
    return 'oh'
  }
  if (weights.aa >= 0.28 || weights.volume >= 0.52) {
    return 'aa'
  }
  if (weights.ih >= 0.18 || weights.ee >= 0.18) {
    return 'ih'
  }
  return 'aa'
}

export interface ComputedMouthVisual {
  viseme: MouthViseme
  mode: 'path' | 'circle'
  cx: number
  cy: number
  rx: number
  ry: number
  showTeeth: boolean
  showTongue: boolean
  strokeOnly: boolean
  pathD: string
  tonguePathD: string
  teethPathD: string
}

export function buildMouthVisual(
  anchorMouth: [number, number],
  weights: LipSyncWeights,
  isLipDriven: boolean,
  expression: AvatarExpression,
): ComputedMouthVisual {
  const [mx, my] = anchorMouth
  const viseme = resolveMouthViseme(weights, isLipDriven, expression)

  if (viseme === 'pout') {
    return {
      viseme,
      mode: 'circle',
      cx: mx,
      cy: my + 0.4,
      rx: 2.0,
      ry: 2.1,
      showTeeth: false,
      showTongue: false,
      strokeOnly: false,
      pathD: '',
      tonguePathD: '',
      teethPathD: '',
    }
  }

  if (viseme === 'closed') {
    const smileW = isLipDriven ? 4.4 : 4.0
    return {
      viseme,
      mode: 'path',
      cx: mx,
      cy: my,
      rx: smileW,
      ry: 1.4,
      showTeeth: false,
      showTongue: false,
      strokeOnly: true,
      pathD: `M ${(mx - smileW).toFixed(1)} ${(my - 0.5).toFixed(1)} Q ${mx.toFixed(1)} ${(my + 2.4).toFixed(1)} ${(mx + smileW).toFixed(1)} ${(my - 0.5).toFixed(1)}`,
      tonguePathD: '',
      teethPathD: '',
    }
  }

  if (viseme === 'cat') {
    const w = expression === 'cheerful' ? 5.2 : 4.4
    const dip = 2.6
    return {
      viseme,
      mode: 'path',
      cx: mx,
      cy: my,
      rx: w,
      ry: dip,
      showTeeth: false,
      showTongue: false,
      strokeOnly: true,
      pathD: `M ${(mx - w).toFixed(1)} ${(my - 0.5).toFixed(1)} Q ${(mx - w * 0.5).toFixed(1)} ${(my + dip).toFixed(1)} ${mx.toFixed(1)} ${(my - 0.2).toFixed(1)} Q ${(mx + w * 0.5).toFixed(1)} ${(my + dip).toFixed(1)} ${(mx + w).toFixed(1)} ${(my - 0.5).toFixed(1)}`,
      tonguePathD: '',
      teethPathD: '',
    }
  }

  if (viseme === 'ou') {
    const r = clamp(2.1 + weights.ou * 1.9 + weights.volume * 0.9, 2.0, 4.3)
    return {
      viseme,
      mode: 'circle',
      cx: mx,
      cy: my + 0.6,
      rx: r * 0.88,
      ry: r * 1.05,
      showTeeth: false,
      showTongue: false,
      strokeOnly: false,
      pathD: '',
      tonguePathD: '',
      teethPathD: '',
    }
  }

  const energy = Math.max(weights.volume, weights.aa * 0.9, weights.oh * 0.8, weights.ih * 0.7)
  const spread = viseme === 'ih'
    ? clamp(4.2 + weights.ih * 2.2 + weights.ee * 2.4, 3.8, 6.9)
    : viseme === 'oh'
      ? clamp(3.0 + weights.oh * 1.8, 2.8, 5.0)
      : clamp(3.5 + weights.aa * 2.4 + weights.ih * 1.3, 3.2, 6.6)
  const open = viseme === 'ih'
    ? clamp(1.8 + weights.ih * 2.2 + energy * 1.2, 1.8, 4.1)
    : viseme === 'oh'
      ? clamp(2.8 + weights.oh * 3.1 + energy * 1.2, 2.6, 5.8)
      : clamp(2.4 + weights.aa * 4.4 + energy * 1.4, 2.2, 6.4)

  const cy = my + Math.min(1.4, open * 0.14)
  const topY = cy - open * 0.36
  const botY = cy + open * 0.96
  const leftX = mx - spread
  const rightX = mx + spread

  const pathD = `M ${leftX.toFixed(1)} ${topY.toFixed(1)} Q ${mx.toFixed(1)} ${(topY + open * 0.22).toFixed(1)} ${rightX.toFixed(1)} ${topY.toFixed(1)} C ${rightX.toFixed(1)} ${botY.toFixed(1)}, ${leftX.toFixed(1)} ${botY.toFixed(1)}, ${leftX.toFixed(1)} ${topY.toFixed(1)} Z`

  const tTop = cy + open * 0.24
  const tBot = cy + open * 0.88
  const trX = spread * 0.68
  const tonguePathD = `M ${(mx - trX).toFixed(1)} ${tTop.toFixed(1)} Q ${mx.toFixed(1)} ${(tTop - open * 0.22).toFixed(1)} ${(mx + trX).toFixed(1)} ${tTop.toFixed(1)} Q ${mx.toFixed(1)} ${(tBot + 0.5).toFixed(1)} ${(mx - trX).toFixed(1)} ${tTop.toFixed(1)} Z`

  const teethSpan = spread * 0.72
  const teethDrop = topY + Math.min(1.5, open * 0.32)
  const teethPathD = `M ${(mx - teethSpan).toFixed(1)} ${topY.toFixed(1)} Q ${mx.toFixed(1)} ${(topY + open * 0.2).toFixed(1)} ${(mx + teethSpan).toFixed(1)} ${topY.toFixed(1)} L ${(mx + teethSpan * 0.85).toFixed(1)} ${teethDrop.toFixed(1)} Q ${mx.toFixed(1)} ${(teethDrop + 0.5).toFixed(1)} ${(mx - teethSpan * 0.85).toFixed(1)} ${teethDrop.toFixed(1)} Z`

  return {
    viseme,
    mode: 'path',
    cx: mx,
    cy,
    rx: spread,
    ry: open,
    showTeeth: open > 3.1,
    showTongue: open > 2.6,
    strokeOnly: false,
    pathD,
    tonguePathD,
    teethPathD,
  }
}
