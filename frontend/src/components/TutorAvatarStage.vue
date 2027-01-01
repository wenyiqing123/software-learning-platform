<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { AVATAR_ORB_SIZES, type AvatarOrbPosition, type AvatarOrbSize } from '../composables/useTutorAvatarPrefs'
import type { LipSyncWeights } from '../composables/useAudioLipSync'
import {
  buildMouthVisual,
  CHEW_LIP_CYCLE,
  clamp,
  DEFAULT_MANIFEST,
  IDLE_MOTION_SEQUENCE,
  IDLE_MOTION_TO_POSE,
  resolveFacialExpression,
  resolvePoseAnchor,
  type AvatarExpression,
  type AvatarManifest,
  type AvatarPoseKey,
  type AvatarSkinEntry,
  type AvatarState,
  type IdleMotionKind,
  type MouthViseme,
  type PoseAnchorConfig,
} from '../domain/avatarRig'

export type {
  AvatarExpression,
  AvatarManifest,
  AvatarPoseKey,
  AvatarSkinEntry,
  AvatarState,
  IdleMotionKind,
  MouthViseme,
  PoseAnchorConfig,
}

const POKE_LINES = [
  '有什么课程难题尽管点我聊聊 ✨',
  '拖住我就能把我放到页面任意位置哦~',
  '鼠标凑近时，我会好好看着你的！',
  '朗读时我会用手指帮你指着正在讲解的内容哦~',
  '闲下来时我会自己玩游戏、吃甜点或打个小盹~',
  '点击顶部「数字人设置」可以帮我换装和调语速~',
]

const IDLE_ROTATE_INTERVAL_MS = 3800
const SLEEP_INACTIVITY_MS = 44000

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

const props = withDefaults(defineProps<{
  avatarState: AvatarState
  lipSyncWeights: LipSyncWeights
  sentenceEndedTick?: number
  autoSpeak: boolean
  isSpeaking: boolean
  isWaitingForFirstAudio?: boolean
  speechBackend?: 'idle' | 'edge-tts' | 'web-speech'
  nickname?: string
  skinId?: string
  orbSize?: AvatarOrbSize
  lookAtEnabled?: boolean
  position?: AvatarOrbPosition | null
  collapsed?: boolean
  leftObstructionPx?: number
  rightObstructionPx?: number
  bottomObstructionPx?: number
}>(), {
  sentenceEndedTick: 0,
  isWaitingForFirstAudio: false,
  speechBackend: 'idle',
  nickname: '小序 · 课程助教',
  skinId: 'default',
  orbSize: 'md',
  lookAtEnabled: true,
  position: null,
  collapsed: false,
  leftObstructionPx: 0,
  rightObstructionPx: 0,
  bottomObstructionPx: 0,
})

const emit = defineEmits<{
  'update:position': [value: AvatarOrbPosition]
  'manifest-loaded': [payload: { skins: AvatarSkinEntry[] }]
}>()

const manifest = ref<AvatarManifest>(DEFAULT_MANIFEST)
const failedUrls = ref<Record<string, boolean>>({})
const nodPulseActive = ref(false)
const pokeTip = ref('')
const idleMotion = ref<IdleMotionKind>('breathe')
const isSleeping = ref(false)
const waveAltFrame = ref(false)
const chewPhaseIdx = ref(0)
const isBlinking = ref(false)

const figureStageRef = ref<HTMLElement | null>(null)
const viewportW = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)
const viewportH = ref(typeof window !== 'undefined' ? window.innerHeight : 800)

// 鼠标贴近互动状态（全局 pointermove 感知，经 rAF 平滑趋近）
const cursorProximity = ref(0)
const pullOffset = ref({ x: 0, y: 0 })
const tiltAngles = ref({ x: 0, y: 0, z: 0 })
const hoverExcited = ref(false)

// 朗读指读目标计算
const isActivelySpeaking = computed(() => props.isSpeaking && !props.isWaitingForFirstAudio)
const pointSide = ref<'left' | 'right'>('left')
const pointAngleDeg = ref(16)

const figureHeight = computed(() => AVATAR_ORB_SIZES[props.orbSize]?.diameter ?? AVATAR_ORB_SIZES.md.diameter)
const figureWidth = computed(() => Math.round(figureHeight.value * 0.9))

const skinList = computed<AvatarSkinEntry[]>(() => {
  return manifest.value.skins?.length ? manifest.value.skins : DEFAULT_MANIFEST.skins
})

const currentSkin = computed<AvatarSkinEntry>(() => {
  const match = skinList.value.find(item => item.id === props.skinId)
  return match || skinList.value[0] || DEFAULT_MANIFEST.skins[0]
})

const activeIdleActivity = computed<IdleMotionKind | null>(() => {
  if (props.avatarState !== 'idle') return null
  if (isSleeping.value) return 'sleep'
  return idleMotion.value
})

const isWavingActive = computed(() => {
  if (props.avatarState === 'greeting') return true
  if (props.avatarState !== 'idle' || isSleeping.value) return false
  return idleMotion.value === 'wave' || Boolean(pokeTip.value) || hoverExcited.value
})

const isEatingActive = computed(() => activeIdleActivity.value === 'eat')
const isPlayingActive = computed(() => activeIdleActivity.value === 'play')
const isSleepingActive = computed(() => activeIdleActivity.value === 'sleep')

const activePoseKey = computed<AvatarPoseKey>(() => {
  if (props.isWaitingForFirstAudio || props.avatarState === 'thinking') return 'think'
  if (isActivelySpeaking.value) {
    return pointSide.value === 'left' ? 'readLeft' : 'readRight'
  }
  if (props.avatarState === 'happy') return 'cheer'
  if (props.avatarState === 'greeting') {
    return waveAltFrame.value && currentSkin.value.poses?.waveAlt ? 'waveAlt' : 'cozy'
  }
  if (isSleeping.value) return 'sleep'
  if (pokeTip.value || hoverExcited.value) {
    return waveAltFrame.value && currentSkin.value.poses?.waveAlt ? 'waveAlt' : 'cozy'
  }
  if (idleMotion.value === 'wave') {
    return waveAltFrame.value && currentSkin.value.poses?.waveAlt ? 'waveAlt' : 'cozy'
  }
  if (idleMotion.value === 'eat') {
    return currentSkin.value.poses?.eat ? 'eat' : 'idle'
  }
  return IDLE_MOTION_TO_POSE[idleMotion.value] || 'idle'
})

const hasDedicatedPose = computed(() => Boolean(currentSkin.value.poses?.[activePoseKey.value]))
const hasDedicatedReadPose = computed(() =>
  Boolean(currentSkin.value.poses?.readLeft && currentSkin.value.poses?.readRight),
)

const resolvedPrimarySrc = computed(() => {
  const skin = currentSkin.value
  const poseUrl = skin.poses?.[activePoseKey.value]
  return poseUrl || skin.imageUrl || skin.fallbackImageUrl
})

const skinImageSrc = computed(() => {
  const primary = resolvedPrimarySrc.value
  if (!failedUrls.value[primary]) return primary
  const fallback = currentSkin.value.fallbackImageUrl || manifest.value.fallbackImageUrl
  if (!failedUrls.value[fallback]) return fallback
  return ''
})

const isShowingDedicatedPose = computed(() => {
  return hasDedicatedPose.value && skinImageSrc.value === resolvedPrimarySrc.value
})

const activeAnchor = computed<PoseAnchorConfig>(() => {
  const effectivePose: AvatarPoseKey = isShowingDedicatedPose.value ? activePoseKey.value : 'cheer'
  return resolvePoseAnchor(currentSkin.value, effectivePose, manifest.value.poseAnchors)
})

const mouthCoords = computed<[number, number]>(() => activeAnchor.value.mouth)

const mouthMaskFill = computed(() => {
  if (activeAnchor.value.mouthMaskColor) {
    return activeAnchor.value.mouthMaskColor
  }
  const allowed = new Set(['default', 'moonlight', 'sakura', 'cyber'])
  const key = allowed.has(currentSkin.value.tone) ? currentSkin.value.tone : 'default'
  return `var(--avatar-mouth-mask-${key})`
})

const eyeSkinFill = computed(() => activeAnchor.value.eyeSkinColor || mouthMaskFill.value)

const facialExpression = computed<AvatarExpression>(() =>
  resolveFacialExpression({
    avatarState: props.avatarState,
    idleActivity: activeIdleActivity.value || undefined,
    isActivelySpeaking: isActivelySpeaking.value,
    isWaitingForFirstAudio: props.isWaitingForFirstAudio,
    hoverExcited: hoverExcited.value,
    hasPokeTip: Boolean(pokeTip.value),
    cursorProximity: cursorProximity.value,
    lipSyncWeights: props.lipSyncWeights,
  }),
)

const effectiveLipWeights = computed<LipSyncWeights>(() => {
  if (isActivelySpeaking.value) return props.lipSyncWeights
  if (isEatingActive.value) {
    return CHEW_LIP_CYCLE[chewPhaseIdx.value % CHEW_LIP_CYCLE.length]
  }
  return props.lipSyncWeights
})

const isLipDriven = computed(() => isActivelySpeaking.value || isEatingActive.value)

const mouthVisual = computed(() =>
  buildMouthVisual(
    mouthCoords.value,
    effectiveLipWeights.value,
    isLipDriven.value,
    facialExpression.value,
  ),
)

const showAnimatedMouth = computed(() => {
  return (
    isActivelySpeaking.value ||
    isEatingActive.value ||
    props.avatarState === 'happy' ||
    Boolean(pokeTip.value) ||
    hoverExcited.value ||
    ((props.avatarState === 'thinking' || props.isWaitingForFirstAudio) && !isShowingDedicatedPose.value)
  )
})

const canShowEyeLayer = computed(() => !activeAnchor.value.eyesClosed && Boolean(activeAnchor.value.leftEye && activeAnchor.value.rightEye))

function buildEyeArcD(cx: number, cy: number, happyLift = false): string {
  const rx = 11.5
  const curveY = happyLift ? cy - 5.2 : cy + 4.4
  return `M ${(cx - rx).toFixed(1)} ${cy.toFixed(1)} Q ${cx.toFixed(1)} ${curveY.toFixed(1)} ${(cx + rx).toFixed(1)} ${cy.toFixed(1)}`
}

const leftEyeLidD = computed(() => {
  const [lx, ly] = activeAnchor.value.leftEye || [116, 120]
  return buildEyeArcD(lx, ly + 1.5, facialExpression.value === 'cheerful')
})

const rightEyeLidD = computed(() => {
  const [rx, ry] = activeAnchor.value.rightEye || [166, 120]
  return buildEyeArcD(rx, ry + 1.5, facialExpression.value === 'cheerful')
})

const leftBrowD = computed(() => {
  const [lx, ly] = activeAnchor.value.leftEye || [116, 120]
  const lift = facialExpression.value === 'enthusiastic' ? -1.8 : 0
  return `M ${(lx - 8.5).toFixed(1)} ${(ly - 14 + lift).toFixed(1)} Q ${lx.toFixed(1)} ${(ly - 17.5 + lift).toFixed(1)} ${(lx + 7.5).toFixed(1)} ${(ly - 14 + lift).toFixed(1)}`
})

const rightBrowD = computed(() => {
  const [rx, ry] = activeAnchor.value.rightEye || [166, 120]
  const lift = facialExpression.value === 'enthusiastic' ? -1.8 : 0
  return `M ${(rx - 7.5).toFixed(1)} ${(ry - 14 + lift).toFixed(1)} Q ${rx.toFixed(1)} ${(ry - 17.5 + lift).toFixed(1)} ${(rx + 8.5).toFixed(1)} ${(ry - 14 + lift).toFixed(1)}`
})

const fingertipCoords = computed<[number, number]>(() => {
  if (activeAnchor.value.fingertip) {
    return activeAnchor.value.fingertip
  }
  return pointSide.value === 'left' ? [42, 136] : [239, 140]
})

// 悬浮定位与边界钳制
const isDragging = ref(false)
const dragPosition = ref<AvatarOrbPosition | null>(null)
let dragPointerId: number | null = null
let dragStartPointerX = 0
let dragStartPointerY = 0
let dragStartBoxX = 0
let dragStartBoxY = 0
let dragMovedBeyondThreshold = false

function clampPosition(raw: AvatarOrbPosition): AvatarOrbPosition {
  const w = figureWidth.value
  const h = figureHeight.value
  const minX = viewportW.value >= 900 ? Math.max(12, props.leftObstructionPx || 0) : 12
  const minY = 72
  const rightInset = viewportW.value >= 900 ? Math.max(12, props.rightObstructionPx || 0) : 12
  const bottomInset = viewportW.value >= 900 ? Math.max(12, props.bottomObstructionPx || 0) : 12
  const maxX = Math.max(minX, viewportW.value - w - rightInset)
  const maxY = Math.max(minY, viewportH.value - h - bottomInset)
  return {
    x: Math.round(clamp(raw.x, minX, maxX)),
    y: Math.round(clamp(raw.y, minY, maxY)),
  }
}

const resolvedPosition = computed<AvatarOrbPosition>(() => {
  if (dragPosition.value) return clampPosition(dragPosition.value)
  if (props.position) return clampPosition(props.position)
  return clampPosition({
    x: viewportW.value - figureWidth.value - 24,
    y: viewportH.value - figureHeight.value - 20,
  })
})

const rootFigureStyle = computed<Record<string, string>>(() => {
  const pos = resolvedPosition.value
  return {
    transform: `translate3d(${pos.x}px, ${pos.y}px, 0)`,
    '--avatar-w': `${figureWidth.value}px`,
    '--avatar-h': `${figureHeight.value}px`,
    '--speech-energy': props.lipSyncWeights.volume.toFixed(3),
  }
})

const interactiveStageStyle = computed<Record<string, string>>(() => {
  const prox = cursorProximity.value
  const scale = 1 + prox * 0.12 + (hoverExcited.value ? 0.03 : 0)
  const pitchFollowDeg = isActivelySpeaking.value
    ? clamp(pointAngleDeg.value * 0.22, -6, 6) * (pointSide.value === 'left' ? -1 : 1)
    : 0
  return {
    '--pull-x': `${pullOffset.value.x.toFixed(1)}px`,
    '--pull-y': `${pullOffset.value.y.toFixed(1)}px`,
    '--prox-scale': scale.toFixed(3),
    '--tilt-x': `${tiltAngles.value.x.toFixed(2)}deg`,
    '--tilt-y': `${tiltAngles.value.y.toFixed(2)}deg`,
    '--tilt-z': `${(tiltAngles.value.z + pitchFollowDeg).toFixed(2)}deg`,
    '--prox-level': prox.toFixed(3),
    '--blush-alpha': (
      0.22 +
      prox * 0.5 +
      (isActivelySpeaking.value ? 0.22 : 0) +
      (isEatingActive.value ? 0.34 : 0) +
      (facialExpression.value === 'enthusiastic' ? 0.16 : 0)
    ).toFixed(3),
  }
})

const pointingArmStyle = computed<Record<string, string>>(() => {
  const bobDeg = Math.sin(props.lipSyncWeights.volume * Math.PI * 1.4) * 5.5
  const effectiveAngle = pointSide.value === 'left'
    ? pointAngleDeg.value + bobDeg
    : -pointAngleDeg.value - bobDeg
  const [fx, fy] = fingertipCoords.value
  return {
    '--arm-angle': `${effectiveAngle.toFixed(1)}deg`,
    '--finger-x': `${fx}px`,
    '--finger-y': `${fy}px`,
  }
})

const statusBubbleText = computed(() => {
  if (pokeTip.value) return pokeTip.value
  if (props.isWaitingForFirstAudio) return '同步语音准备中…'
  if (isActivelySpeaking.value) {
    return props.speechBackend === 'web-speech'
      ? '标准音色为你讲解这段 ✨'
      : '看这里，正在给你讲这段 ✨'
  }
  if (props.avatarState === 'thinking') return '正在翻阅图谱梳理答案…'
  if (props.avatarState === 'greeting') return `你好呀，我是${props.nickname.split('·')[0].trim()}~`
  if (props.avatarState === 'happy') return '讲解完成啦，还有哪里想看？'
  return ''
})

// 全局鼠标跟踪 + 朗读目标方向探测 + 休闲多态调度
let targetProx = 0
let targetPullX = 0
let targetPullY = 0
let targetTiltX = 0
let targetTiltY = 0
let targetTiltZ = 0
let motionRafId: number | null = null
let nodTimer: ReturnType<typeof setTimeout> | null = null
let pokeTimer: ReturnType<typeof setTimeout> | null = null
let idleCycleTimer: ReturnType<typeof setInterval> | null = null
let readingDetectTimer: ReturnType<typeof setInterval> | null = null
let blinkScheduleTimer: ReturnType<typeof setTimeout> | null = null
let blinkCloseTimer: ReturnType<typeof setTimeout> | null = null
let doubleBlinkTimer: ReturnType<typeof setTimeout> | null = null
let waveFrameTimer: ReturnType<typeof setInterval> | null = null
let chewTimer: ReturnType<typeof setInterval> | null = null
let sleepInactivityTimer: ReturnType<typeof setTimeout> | null = null
let pokeIdx = 0

function handleImageError(src: string) {
  if (!src) return
  failedUrls.value = { ...failedUrls.value, [src]: true }
}

function scheduleSleepTimer() {
  if (sleepInactivityTimer) {
    clearTimeout(sleepInactivityTimer)
    sleepInactivityTimer = null
  }
  if (props.avatarState !== 'idle' || prefersReducedMotion()) return
  sleepInactivityTimer = setTimeout(() => {
    if (props.avatarState === 'idle' && !isDragging.value && !hoverExcited.value && !pokeTip.value) {
      isSleeping.value = true
    }
  }, SLEEP_INACTIVITY_MS)
}

function wakeFromSleep() {
  if (isSleeping.value) {
    isSleeping.value = false
    if (idleMotion.value === 'sleep') {
      idleMotion.value = 'breathe'
    }
  }
  scheduleSleepTimer()
}

function syncWaveTimer(active: boolean) {
  if (waveFrameTimer) {
    clearInterval(waveFrameTimer)
    waveFrameTimer = null
  }
  if (!active || prefersReducedMotion()) {
    waveAltFrame.value = false
    return
  }
  waveFrameTimer = setInterval(() => {
    waveAltFrame.value = !waveAltFrame.value
  }, 340)
}

function syncChewTimer(active: boolean) {
  if (chewTimer) {
    clearInterval(chewTimer)
    chewTimer = null
  }
  if (!active || prefersReducedMotion()) {
    chewPhaseIdx.value = 0
    return
  }
  chewPhaseIdx.value = 0
  chewTimer = setInterval(() => {
    chewPhaseIdx.value = (chewPhaseIdx.value + 1) % CHEW_LIP_CYCLE.length
  }, 220)
}

function triggerBlinkCycle() {
  if (prefersReducedMotion()) return
  const nextDelay = 2800 + Math.round(Math.random() * 2000)
  blinkScheduleTimer = setTimeout(() => {
    if (!activeAnchor.value.eyesClosed && !isDragging.value) {
      isBlinking.value = true
      if (blinkCloseTimer) clearTimeout(blinkCloseTimer)
      blinkCloseTimer = setTimeout(() => {
        isBlinking.value = false
        if (Math.random() < 0.25) {
          if (doubleBlinkTimer) clearTimeout(doubleBlinkTimer)
          doubleBlinkTimer = setTimeout(() => {
            isBlinking.value = true
            blinkCloseTimer = setTimeout(() => {
              isBlinking.value = false
            }, 115)
          }, 125)
        }
      }, 145)
    }
    triggerBlinkCycle()
  }, nextDelay)
}

function stepInteractiveSpring() {
  const reduced = prefersReducedMotion()
  const alpha = reduced ? 1 : 0.16

  cursorProximity.value += (targetProx - cursorProximity.value) * alpha
  pullOffset.value = {
    x: pullOffset.value.x + (targetPullX - pullOffset.value.x) * alpha,
    y: pullOffset.value.y + (targetPullY - pullOffset.value.y) * alpha,
  }
  tiltAngles.value = {
    x: tiltAngles.value.x + (targetTiltX - tiltAngles.value.x) * alpha,
    y: tiltAngles.value.y + (targetTiltY - tiltAngles.value.y) * alpha,
    z: tiltAngles.value.z + (targetTiltZ - tiltAngles.value.z) * alpha,
  }

  const settled =
    Math.abs(targetProx - cursorProximity.value) < 0.004 &&
    Math.abs(targetPullX - pullOffset.value.x) < 0.12 &&
    Math.abs(targetPullY - pullOffset.value.y) < 0.12 &&
    Math.abs(targetTiltX - tiltAngles.value.x) < 0.08 &&
    Math.abs(targetTiltY - tiltAngles.value.y) < 0.08

  if (!settled && typeof requestAnimationFrame === 'function') {
    motionRafId = requestAnimationFrame(stepInteractiveSpring)
  } else {
    cursorProximity.value = targetProx
    pullOffset.value = { x: targetPullX, y: targetPullY }
    tiltAngles.value = { x: targetTiltX, y: targetTiltY, z: targetTiltZ }
    motionRafId = null
  }
}

function scheduleInteractiveSpring() {
  if (motionRafId !== null || typeof requestAnimationFrame !== 'function') return
  motionRafId = requestAnimationFrame(stepInteractiveSpring)
}

function updateLookTargetFromClientPoint(clientX: number, clientY: number) {
  if (!props.lookAtEnabled || isDragging.value || props.collapsed) return
  const pos = resolvedPosition.value
  const cx = pos.x + figureWidth.value * 0.5
  const cy = pos.y + figureHeight.value * 0.45
  const dx = clientX - cx
  const dy = clientY - cy
  const dist = Math.hypot(dx, dy)

  const radius = 420
  const linearProx = clamp(1 - dist / radius, 0, 1)
  const prox = Math.pow(linearProx, 0.72)

  if (prox > 0.25) {
    wakeFromSleep()
  }

  const normDenom = Math.max(48, dist)
  const nx = dx / normDenom
  const ny = dy / normDenom

  targetProx = prox
  targetPullX = nx * 30 * prox
  targetPullY = ny * 22 * prox
  targetTiltY = clamp(nx * 20 * prox, -20, 20)
  targetTiltX = clamp(-ny * 13 * prox, -13, 13)
  targetTiltZ = clamp(nx * 6 * prox, -6, 6)

  if (prefersReducedMotion()) {
    targetPullX = 0
    targetPullY = 0
    targetTiltX = 0
    targetTiltY = 0
    targetTiltZ = 0
  }

  scheduleInteractiveSpring()
}

function resetLookTarget() {
  targetProx = 0
  targetPullX = 0
  targetPullY = 0
  targetTiltX = 0
  targetTiltY = 0
  targetTiltZ = 0
  hoverExcited.value = false
  scheduleInteractiveSpring()
}

function onWindowPointerMove(event: PointerEvent) {
  if (isDragging.value) return
  updateLookTargetFromClientPoint(event.clientX, event.clientY)
}

function onDocumentMouseLeave() {
  resetLookTarget()
}

function updateReadingPointDirection() {
  if (typeof document === 'undefined') return
  const pos = resolvedPosition.value
  const cx = pos.x + figureWidth.value * 0.5
  const cy = pos.y + figureHeight.value * 0.46

  const activeContainer =
    document.querySelector('[data-speaking-active="true"]') ||
    document.querySelector('.tutor-assistant-body') ||
    document.querySelector('.tutor-main-pane')

  if (!activeContainer || typeof activeContainer.getBoundingClientRect !== 'function') {
    pointSide.value = cx >= viewportW.value * 0.45 ? 'left' : 'right'
    pointAngleDeg.value = 16
    return
  }

  const cursorFocus = activeContainer.querySelector?.('.streaming-cursor')
  const proseFocus =
    activeContainer.querySelector?.('.tutor-answer-prose, .tutor-streaming-prose, .markdown-prose') ||
    activeContainer

  const rectSource = (cursorFocus && typeof cursorFocus.getBoundingClientRect === 'function')
    ? cursorFocus.getBoundingClientRect()
    : proseFocus.getBoundingClientRect()

  const targetX = rectSource.left + Math.max(rectSource.width, 16) * 0.5
  const targetY = rectSource.height > 200
    ? rectSource.top + Math.min(rectSource.height * 0.4, 175)
    : rectSource.top + rectSource.height * 0.5

  pointSide.value = targetX <= cx ? 'left' : 'right'

  const dx = Math.max(84, Math.abs(targetX - cx))
  const dy = targetY - cy
  const rad = Math.atan2(dy, dx)
  pointAngleDeg.value = clamp(Math.round((-rad * 180) / Math.PI), -22, 34)
}

function triggerPokeInteraction() {
  wakeFromSleep()
  pokeTip.value = POKE_LINES[pokeIdx % POKE_LINES.length]
  pokeIdx += 1
  if (pokeTimer) clearTimeout(pokeTimer)
  pokeTimer = setTimeout(() => {
    pokeTip.value = ''
  }, 2800)

  idleMotion.value = 'wave'
  nodPulseActive.value = true
  if (nodTimer) clearTimeout(nodTimer)
  nodTimer = setTimeout(() => {
    nodPulseActive.value = false
  }, 620)
}

// 拖拽移动交互（区分 <= 5px 纯点击与 > 5px 拖拽）
function onDragMove(event: PointerEvent) {
  if (!isDragging.value || (dragPointerId !== null && event.pointerId !== dragPointerId)) return
  const dx = event.clientX - dragStartPointerX
  const dy = event.clientY - dragStartPointerY
  if (!dragMovedBeyondThreshold && Math.hypot(dx, dy) > 5) {
    dragMovedBeyondThreshold = true
    resetLookTarget()
  }
  if (dragMovedBeyondThreshold) {
    dragPosition.value = clampPosition({
      x: dragStartBoxX + dx,
      y: dragStartBoxY + dy,
    })
  }
}

function cleanupDragListeners() {
  if (typeof window === 'undefined') return
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
  window.removeEventListener('pointercancel', onDragEnd)
}

function onDragEnd(event: PointerEvent) {
  if (!isDragging.value || (dragPointerId !== null && event.pointerId !== dragPointerId)) return
  cleanupDragListeners()
  isDragging.value = false
  dragPointerId = null

  if (dragMovedBeyondThreshold && dragPosition.value) {
    const finalPos = clampPosition(dragPosition.value)
    dragPosition.value = null
    emit('update:position', finalPos)
    updateReadingPointDirection()
    scheduleSleepTimer()
  } else {
    dragPosition.value = null
    triggerPokeInteraction()
  }
}

function onFigurePointerDown(event: PointerEvent) {
  if (event.button !== 0 && event.pointerType !== 'touch') return
  event.preventDefault()
  wakeFromSleep()
  const start = resolvedPosition.value
  dragPointerId = event.pointerId
  dragStartPointerX = event.clientX
  dragStartPointerY = event.clientY
  dragStartBoxX = start.x
  dragStartBoxY = start.y
  dragMovedBeyondThreshold = false
  isDragging.value = true

  window.addEventListener('pointermove', onDragMove)
  window.addEventListener('pointerup', onDragEnd)
  window.addEventListener('pointercancel', onDragEnd)
}

function onFigurePointerEnter() {
  hoverExcited.value = true
  wakeFromSleep()
}

function onFigureKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    triggerPokeInteraction()
  }
}

function handleWindowResize() {
  if (typeof window === 'undefined') return
  viewportW.value = window.innerWidth
  viewportH.value = window.innerHeight
  if (props.position) {
    const clamped = clampPosition(props.position)
    if (clamped.x !== props.position.x || clamped.y !== props.position.y) {
      emit('update:position', clamped)
    }
  }
  if (isActivelySpeaking.value) {
    updateReadingPointDirection()
  }
}

function startIdleMotionCycle() {
  if (idleCycleTimer) clearInterval(idleCycleTimer)
  idleCycleTimer = setInterval(() => {
    if (props.avatarState !== 'idle' || isSleeping.value || isDragging.value || hoverExcited.value || prefersReducedMotion()) return
    const curIdx = IDLE_MOTION_SEQUENCE.indexOf(idleMotion.value)
    const nextIdx = (curIdx + 1) % IDLE_MOTION_SEQUENCE.length
    idleMotion.value = IDLE_MOTION_SEQUENCE[nextIdx]
  }, IDLE_ROTATE_INTERVAL_MS)
}

async function loadManifest() {
  if (typeof fetch !== 'function') {
    emit('manifest-loaded', {
      skins: skinList.value,
    })
    return
  }
  try {
    const resp = await fetch('/avatar/manifest.json', { cache: 'no-cache' })
    if (!resp.ok) throw new Error('manifest unavailable')
    const contentType = (resp.headers?.get?.('content-type') || '').toLowerCase()
    if (!contentType.includes('application/json') && !contentType.includes('text/json')) {
      throw new Error('manifest not json')
    }
    const parsed = await resp.json() as Partial<AvatarManifest>
    if (parsed && Array.isArray(parsed.skins) && parsed.skins.length) {
      manifest.value = {
        ...DEFAULT_MANIFEST,
        ...parsed,
        tts: { ...DEFAULT_MANIFEST.tts, ...parsed.tts },
        poseAnchors: parsed.poseAnchors || DEFAULT_MANIFEST.poseAnchors,
        skins: parsed.skins,
      }
    }
  } catch {
    manifest.value = DEFAULT_MANIFEST
  }
  emit('manifest-loaded', {
    skins: skinList.value,
  })
}

watch(
  () => props.sentenceEndedTick,
  () => {
    nodPulseActive.value = true
    if (nodTimer) clearTimeout(nodTimer)
    nodTimer = setTimeout(() => {
      nodPulseActive.value = false
    }, 340)
  },
)

watch(
  () => props.avatarState,
  (state) => {
    if (state !== 'idle') {
      isSleeping.value = false
      if (sleepInactivityTimer) {
        clearTimeout(sleepInactivityTimer)
        sleepInactivityTimer = null
      }
    } else {
      scheduleSleepTimer()
    }
  },
  { immediate: true },
)

watch(isWavingActive, syncWaveTimer, { immediate: true })
watch(isEatingActive, syncChewTimer, { immediate: true })

watch(
  () => [isActivelySpeaking.value, props.position?.x, props.position?.y] as const,
  ([speaking]) => {
    if (speaking) {
      updateReadingPointDirection()
      if (!readingDetectTimer) {
        readingDetectTimer = setInterval(updateReadingPointDirection, 380)
      }
    } else if (readingDetectTimer) {
      clearInterval(readingDetectTimer)
      readingDetectTimer = null
    }
  },
  { immediate: true },
)

watch(
  () => props.lookAtEnabled,
  (enabled) => {
    if (!enabled) resetLookTarget()
  },
)

onMounted(async () => {
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', handleWindowResize)
    window.addEventListener('pointermove', onWindowPointerMove, { passive: true })
    document.addEventListener('mouseleave', onDocumentMouseLeave)
  }
  startIdleMotionCycle()
  triggerBlinkCycle()
  scheduleSleepTimer()
  await loadManifest()
})

onBeforeUnmount(() => {
  cleanupDragListeners()
  if (motionRafId !== null && typeof cancelAnimationFrame === 'function') {
    cancelAnimationFrame(motionRafId)
  }
  if (nodTimer) clearTimeout(nodTimer)
  if (pokeTimer) clearTimeout(pokeTimer)
  if (idleCycleTimer) clearInterval(idleCycleTimer)
  if (readingDetectTimer) clearInterval(readingDetectTimer)
  if (blinkScheduleTimer) clearTimeout(blinkScheduleTimer)
  if (blinkCloseTimer) clearTimeout(blinkCloseTimer)
  if (doubleBlinkTimer) clearTimeout(doubleBlinkTimer)
  if (waveFrameTimer) clearInterval(waveFrameTimer)
  if (chewTimer) clearInterval(chewTimer)
  if (sleepInactivityTimer) clearTimeout(sleepInactivityTimer)
  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', handleWindowResize)
    window.removeEventListener('pointermove', onWindowPointerMove)
    document.removeEventListener('mouseleave', onDocumentMouseLeave)
  }
})
</script>

<template>
  <Teleport to="body">
    <aside
      v-if="!collapsed"
      class="avatar-character-root"
      :class="[
        `is-state-${avatarState}`,
        `is-idle-${activeIdleActivity || idleMotion}`,
        `is-pose-${activePoseKey}`,
        `is-expr-${facialExpression}`,
        {
          'is-dragging': isDragging,
          'is-speaking': isActivelySpeaking,
          'is-waiting-audio': isWaitingForFirstAudio,
          'is-excited': hoverExcited || cursorProximity > 0.35,
          'is-nodding': nodPulseActive,
          'is-blinking': isBlinking,
          'is-sleeping': isSleepingActive,
          'is-pointing-left': isActivelySpeaking && pointSide === 'left',
          'is-pointing-right': isActivelySpeaking && pointSide === 'right',
        },
      ]"
      :style="rootFigureStyle"
      :data-pose="activePoseKey"
      :data-idle-activity="activeIdleActivity || undefined"
      :data-expression="facialExpression"
      :data-mouth-viseme="mouthVisual.viseme"
      data-testid="tutor-avatar-stage"
      aria-label="可拖动交互数字人助教"
    >
      <div
        v-if="statusBubbleText && !isDragging"
        class="avatar-character-bubble"
        role="status"
        data-testid="avatar-status-badge"
      >
        <span class="avatar-character-bubble-dot" aria-hidden="true"></span>
        <span>{{ statusBubbleText }}</span>
      </div>

      <div
        ref="figureStageRef"
        class="avatar-character-stage"
        :style="interactiveStageStyle"
        role="button"
        tabindex="0"
        :title="`靠近看看我，拖动可放到任意位置，点击与「${nickname}」互动`"
        :aria-label="`${nickname}：拖动调整位置，点击互动`"
        data-testid="avatar-orb-handle"
        @pointerdown="onFigurePointerDown"
        @pointerenter="onFigurePointerEnter"
        @pointerleave="hoverExcited = false"
        @keydown="onFigureKeydown"
      >
        <!-- 无边框微光气氛星点（随鼠标靠近或朗读亮起） -->
        <svg class="avatar-character-sparkles" viewBox="0 0 288 320" aria-hidden="true">
          <path class="avatar-sparkle-star is-s1" d="M 38 72 L 42 82 L 52 86 L 42 90 L 38 100 L 34 90 L 24 86 L 34 82 Z" />
          <path class="avatar-sparkle-star is-s2" d="M 248 56 L 251 64 L 259 67 L 251 70 L 248 78 L 245 70 L 237 67 L 245 64 Z" />
          <circle class="avatar-sparkle-dot is-d1" cx="256" cy="148" r="4" />
          <circle class="avatar-sparkle-dot is-d2" cx="28" cy="182" r="3.5" />
        </svg>

        <!-- 立体动效层：承载鼠标贴近吸引、注视倾斜、休闲呼吸与动作 -->
        <div class="avatar-character-rig">
          <div class="avatar-character-motion-layer" data-testid="avatar-sprite-stage">
            <img
              v-if="skinImageSrc"
              :src="skinImageSrc"
              :alt="`${nickname}（${currentSkin.name}）`"
              class="avatar-character-img"
              draggable="false"
              @error="handleImageError(skinImageSrc)"
            />
            <div v-else class="avatar-character-fallback" aria-hidden="true">
              {{ nickname.slice(0, 1) }}
            </div>

            <!-- 288x320 严格对齐的面部表情（眨眼/挑眉/腮红）与多音素同步口型层 -->
            <svg
              class="avatar-face-overlay"
              viewBox="0 0 288 320"
              aria-hidden="true"
              data-testid="avatar-face-overlay"
            >
              <defs>
                <radialGradient :id="`mouthMaskGrad-${currentSkin.id}-${activePoseKey}`" cx="50%" cy="50%" r="50%">
                  <stop offset="0%" :stop-color="mouthMaskFill" stop-opacity="0.99" />
                  <stop offset="68%" :stop-color="mouthMaskFill" stop-opacity="0.94" />
                  <stop offset="100%" :stop-color="mouthMaskFill" stop-opacity="0" />
                </radialGradient>
                <radialGradient :id="`eyeMaskGrad-${currentSkin.id}-${activePoseKey}`" cx="50%" cy="50%" r="50%">
                  <stop offset="0%" :stop-color="eyeSkinFill" stop-opacity="0.98" />
                  <stop offset="72%" :stop-color="eyeSkinFill" stop-opacity="0.92" />
                  <stop offset="100%" :stop-color="eyeSkinFill" stop-opacity="0" />
                </radialGradient>
              </defs>

              <!-- 动态红晕腮红 -->
              <ellipse
                class="avatar-cheek-blush"
                :cx="mouthCoords[0] - 25"
                :cy="mouthCoords[1] - 5"
                rx="9.5"
                ry="4.8"
              />
              <ellipse
                class="avatar-cheek-blush"
                :cx="mouthCoords[0] + 25"
                :cy="mouthCoords[1] - 5"
                rx="9.5"
                ry="4.8"
              />

              <!-- 睁眼态动态眨眼 / 挑眉 / 星眼高光层 -->
              <g
                v-if="canShowEyeLayer"
                class="avatar-eye-overlay"
                data-testid="avatar-eye-overlay"
              >
                <g v-if="isBlinking || (facialExpression === 'cheerful' && isActivelySpeaking)">
                  <template v-if="!activeAnchor.leftEyeWink && activeAnchor.leftEye">
                    <ellipse
                      :cx="activeAnchor.leftEye[0]"
                      :cy="activeAnchor.leftEye[1]"
                      rx="14"
                      ry="11"
                      :fill="`url(#eyeMaskGrad-${currentSkin.id}-${activePoseKey})`"
                    />
                    <path :d="leftEyeLidD" class="avatar-eyelid-arc" />
                  </template>
                  <template v-if="activeAnchor.rightEye">
                    <ellipse
                      :cx="activeAnchor.rightEye[0]"
                      :cy="activeAnchor.rightEye[1]"
                      rx="14"
                      ry="11"
                      :fill="`url(#eyeMaskGrad-${currentSkin.id}-${activePoseKey})`"
                    />
                    <path :d="rightEyeLidD" class="avatar-eyelid-arc" />
                  </template>
                </g>

                <g v-if="!isBlinking && (facialExpression === 'enthusiastic' || hoverExcited || isPlayingActive || isEatingActive)">
                  <path :d="leftBrowD" class="avatar-eyebrow-arc" />
                  <path :d="rightBrowD" class="avatar-eyebrow-arc" />
                  <circle
                    v-if="!activeAnchor.leftEyeWink && activeAnchor.leftEye"
                    class="avatar-eye-glint"
                    :cx="activeAnchor.leftEye[0] - 2.5"
                    :cy="activeAnchor.leftEye[1] - 2.5"
                    r="2.1"
                  />
                  <circle
                    v-if="activeAnchor.rightEye"
                    class="avatar-eye-glint"
                    :cx="activeAnchor.rightEye[0] - 2.5"
                    :cy="activeAnchor.rightEye[1] - 2.5"
                    r="2.1"
                  />
                </g>
              </g>

              <!-- 柔边肤色遮罩与高表现力多音素口型（说话与咀嚼吃甜点共用驱动） -->
              <g v-if="showAnimatedMouth" class="avatar-mouth-group" data-testid="avatar-animated-mouth">
                <ellipse
                  :cx="mouthCoords[0]"
                  :cy="mouthCoords[1]"
                  rx="8.6"
                  ry="6.4"
                  :fill="`url(#mouthMaskGrad-${currentSkin.id}-${activePoseKey})`"
                />
                <ellipse
                  v-if="mouthVisual.mode === 'circle'"
                  :cx="mouthVisual.cx"
                  :cy="mouthVisual.cy"
                  :rx="mouthVisual.rx"
                  :ry="mouthVisual.ry"
                  class="avatar-mouth-shape"
                  data-testid="avatar-mouth-shape"
                />
                <path
                  v-else-if="mouthVisual.strokeOnly"
                  :d="mouthVisual.pathD"
                  class="avatar-mouth-smile-line"
                  data-testid="avatar-mouth-shape"
                />
                <template v-else>
                  <path
                    :d="mouthVisual.pathD"
                    class="avatar-mouth-shape"
                    data-testid="avatar-mouth-shape"
                  />
                  <path
                    v-if="mouthVisual.showTeeth"
                    :d="mouthVisual.teethPathD"
                    class="avatar-mouth-teeth"
                  />
                  <path
                    v-if="mouthVisual.showTongue"
                    :d="mouthVisual.tonguePathD"
                    class="avatar-mouth-tongue"
                  />
                </template>
              </g>

              <!-- 休闲生活化道具与粒子层：娱乐音符 ♪ / 吃蛋糕与爱心 / 睡觉 Zzz -->
              <g
                v-if="isPlayingActive"
                class="avatar-leisure-fx"
                data-testid="avatar-leisure-fx"
              >
                <ellipse class="avatar-console-screen-glow" cx="144" cy="178" rx="18" ry="10" />
                <text class="avatar-fx-note is-n1" x="62" y="102">♪</text>
                <text class="avatar-fx-note is-n2" x="218" y="88">♫</text>
                <text class="avatar-fx-note is-n3" x="236" y="122">♩</text>
              </g>

              <g
                v-if="isEatingActive"
                class="avatar-eat-dessert"
                data-testid="avatar-eat-dessert"
              >
                <g class="avatar-cake-plate-group">
                  <ellipse class="avatar-cake-plate" cx="176" cy="176" rx="22" ry="7" />
                  <path class="avatar-cake-sponge" d="M 160 172 L 192 172 L 188 158 L 164 158 Z" />
                  <path class="avatar-cake-cream" d="M 161 161 Q 168 166 176 161 Q 184 166 191 161 L 189 156 L 163 156 Z" />
                  <circle class="avatar-cake-strawberry" cx="176" cy="151" r="6" />
                  <path class="avatar-cake-leaf" d="M 173 145 L 176 142 L 179 145 L 176 147 Z" />
                </g>
                <text class="avatar-fx-heart is-h1" x="102" y="104">♥</text>
                <text class="avatar-fx-heart is-h2" x="192" y="114">♥</text>
              </g>

              <g
                v-if="isSleepingActive"
                class="avatar-sleep-zzz"
                data-testid="avatar-sleep-zzz"
              >
                <text class="avatar-sleep-z is-z1" x="186" y="86">z</text>
                <text class="avatar-sleep-z is-z2" x="202" y="68">z</text>
                <text class="avatar-sleep-z is-z3" x="218" y="48">Z</text>
              </g>
            </svg>

            <!-- 朗读指字视觉引导层 -->
            <svg
              v-if="isActivelySpeaking"
              class="avatar-pointing-arm"
              :class="[
                pointSide === 'left' ? 'is-left' : 'is-right',
                hasDedicatedReadPose ? 'is-fingertip-beacon' : 'is-legacy-arm',
              ]"
              :style="pointingArmStyle"
              viewBox="0 0 288 320"
              aria-hidden="true"
              data-testid="avatar-pointing-arm"
            >
              <template v-if="hasDedicatedReadPose">
                <g
                  class="avatar-beacon-pivot"
                  :transform="`translate(${fingertipCoords[0]}, ${fingertipCoords[1]})`"
                >
                  <g :class="pointSide === 'left' ? 'avatar-beacon-dir-left' : 'avatar-beacon-dir-right'">
                    <circle class="avatar-beacon-halo" cx="0" cy="0" r="8" />
                    <path
                      v-if="pointSide === 'left'"
                      class="avatar-beacon-ray"
                      d="M -6 0 L -34 0"
                    />
                    <path
                      v-else
                      class="avatar-beacon-ray"
                      d="M 6 0 L 34 0"
                    />
                    <path
                      class="avatar-arm-pointer-star"
                      :transform="pointSide === 'left' ? 'translate(-40, 0)' : 'translate(40, 0)'"
                      d="M 0 -10 L 3 -3 L 10 0 L 3 3 L 0 10 L -3 3 L -10 0 L -3 -3 Z"
                    />
                  </g>
                </g>
              </template>
              <template v-else>
                <g v-if="pointSide === 'left'" class="avatar-arm-pivot-left">
                  <circle class="avatar-arm-cuff-badge" cx="74" cy="120" r="10.5" />
                  <path
                    class="avatar-arm-sleeve"
                    d="M 74 111 L 46 113 Q 40 120 46 127 L 74 129 Z"
                  />
                  <path
                    class="avatar-arm-hand"
                    d="M 48 112 C 42 110 34 113 18 114 C 12 114 11 121 18 122 L 35 122 C 34 127 40 130 47 128 Z"
                  />
                  <path
                    class="avatar-arm-wand"
                    d="M 16 118 L -18 118"
                  />
                  <path
                    class="avatar-arm-pointer-star"
                    d="M -26 107 L -22 115 L -14 118 L -22 121 L -26 129 L -30 121 L -38 118 L -30 115 Z"
                  />
                </g>
                <g v-else class="avatar-arm-pivot-right">
                  <circle class="avatar-arm-cuff-badge" cx="214" cy="120" r="10.5" />
                  <path
                    class="avatar-arm-sleeve"
                    d="M 214 111 L 242 113 Q 248 120 242 127 L 214 129 Z"
                  />
                  <path
                    class="avatar-arm-hand"
                    d="M 240 112 C 246 110 254 113 270 114 C 276 114 277 121 270 122 L 253 122 C 254 127 248 130 241 128 Z"
                  />
                  <path
                    class="avatar-arm-wand"
                    d="M 272 118 L 306 118"
                  />
                  <path
                    class="avatar-arm-pointer-star"
                    d="M 314 107 L 318 115 L 326 118 L 318 121 L 314 129 L 310 121 L 302 118 L 310 115 Z"
                  />
                </g>
              </template>
            </svg>
          </div>
        </div>
      </div>
    </aside>
  </Teleport>
</template>

<style scoped>
.avatar-character-root {
  position: fixed;
  left: 0;
  top: 0;
  z-index: var(--z-floating);
  width: var(--avatar-w, 155px);
  height: var(--avatar-h, 172px);
  pointer-events: none;
  user-select: none;
  touch-action: none;
  transition: transform 220ms var(--ease-out-expo);
}

.avatar-character-root.is-dragging {
  transition: none;
}

.avatar-character-bubble {
  position: absolute;
  bottom: calc(100% + 4px);
  left: 50%;
  transform: translateX(-50%);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 248px;
  padding: 5px 12px;
  color: var(--text);
  background: var(--surface-popover);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  box-shadow: var(--shadow-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  pointer-events: none;
}

.avatar-character-bubble-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
  flex-shrink: 0;
}

.avatar-character-root.is-state-thinking .avatar-character-bubble-dot,
.avatar-character-root.is-waiting-audio .avatar-character-bubble-dot {
  background: var(--warning);
}

.avatar-character-root.is-speaking .avatar-character-bubble-dot {
  background: var(--accent-strong);
}

.avatar-character-stage {
  position: relative;
  width: 100%;
  height: 100%;
  pointer-events: auto;
  cursor: grab;
  outline: none;
  overflow: visible;
  transform: translate3d(var(--pull-x, 0px), var(--pull-y, 0px), 0) scale(var(--prox-scale, 1));
  transition: width 220ms var(--ease-out-expo), height 220ms var(--ease-out-expo);
}

.avatar-character-stage:focus-visible {
  filter: drop-shadow(0 0 8px var(--accent));
}

.avatar-character-root.is-dragging .avatar-character-stage {
  cursor: grabbing;
  transform: translate3d(0, -4px, 0) scale(1.06);
}

.avatar-character-rig {
  width: 100%;
  height: 100%;
  overflow: visible;
  transform-style: preserve-3d;
  transform: perspective(680px) rotateY(var(--tilt-y, 0deg)) rotateX(var(--tilt-x, 0deg)) rotateZ(var(--tilt-z, 0deg));
  transition: transform 260ms var(--ease-out-expo);
}

.avatar-character-motion-layer {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: visible;
  transform-origin: center 82%;
  animation: char-idle-breathe 4s ease-in-out infinite;
}

.avatar-character-root.is-idle-wave .avatar-character-motion-layer {
  animation: char-idle-wave 1.5s ease-in-out infinite;
}

.avatar-character-root.is-idle-play .avatar-character-motion-layer {
  animation: char-idle-play 1.1s ease-in-out infinite;
}

.avatar-character-root.is-idle-eat .avatar-character-motion-layer {
  animation: char-idle-eat 1.8s ease-in-out infinite;
}

.avatar-character-root.is-idle-rest .avatar-character-motion-layer {
  animation: char-idle-rest 4.2s ease-in-out infinite;
}

.avatar-character-root.is-idle-sleep .avatar-character-motion-layer,
.avatar-character-root.is-sleeping .avatar-character-motion-layer {
  animation: char-idle-sleep 4.6s ease-in-out infinite;
}

.avatar-character-root.is-idle-ponder .avatar-character-motion-layer {
  animation: char-think-ponder 2.8s ease-in-out infinite;
}

.avatar-character-root.is-idle-hop .avatar-character-motion-layer {
  animation: char-idle-hop 2.2s cubic-bezier(0.22, 1, 0.36, 1) infinite;
}

.avatar-character-root.is-idle-tilt .avatar-character-motion-layer {
  animation: char-idle-tilt 3.4s ease-in-out infinite;
}

.avatar-character-root.is-idle-sway .avatar-character-motion-layer {
  animation: char-idle-sway 3.0s ease-in-out infinite;
}

.avatar-character-root.is-idle-stretch .avatar-character-motion-layer {
  animation: char-idle-stretch 3.2s ease-in-out infinite;
}

.avatar-character-root.is-state-thinking .avatar-character-motion-layer,
.avatar-character-root.is-waiting-audio .avatar-character-motion-layer {
  animation: char-think-ponder 2.6s ease-in-out infinite;
}

.avatar-character-root.is-speaking .avatar-character-motion-layer {
  animation: char-speak-bounce 0.9s ease-in-out infinite;
}

.avatar-character-root.is-speaking.is-pointing-left .avatar-character-rig {
  transform: perspective(680px) rotateY(calc(var(--tilt-y, 0deg) - 9deg)) rotateX(var(--tilt-x, 0deg)) rotateZ(var(--tilt-z, 0deg));
}

.avatar-character-root.is-speaking.is-pointing-right .avatar-character-rig {
  transform: perspective(680px) rotateY(calc(var(--tilt-y, 0deg) + 9deg)) rotateX(var(--tilt-x, 0deg)) rotateZ(var(--tilt-z, 0deg));
}

.avatar-character-root.is-nodding .avatar-character-motion-layer {
  transform: translateY(4px) rotate(-1.6deg);
}

.avatar-character-root.is-excited .avatar-character-motion-layer {
  filter: drop-shadow(0 14px 24px color-mix(in srgb, var(--accent) 28%, transparent));
}

.avatar-character-img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
  user-select: none;
  filter: drop-shadow(0 12px 22px color-mix(in srgb, var(--text) 14%, transparent));
  transition: filter 220ms var(--ease-out-expo);
}

.avatar-character-fallback {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  font-size: 36px;
  font-weight: 700;
  color: var(--accent-strong);
}

.avatar-character-sparkles,
.avatar-face-overlay,
.avatar-pointing-arm {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
  overflow: visible;
}

.avatar-character-sparkles {
  opacity: calc(0.2 + var(--prox-level, 0) * 0.8);
  transition: opacity 220ms var(--ease-out-expo);
}

.avatar-character-root.is-speaking .avatar-character-sparkles {
  opacity: 0.95;
}

.avatar-sparkle-star {
  fill: var(--avatar-skin-default);
  transform-box: fill-box;
  transform-origin: center;
  animation: sparkle-twinkle 2.8s ease-in-out infinite;
}

.avatar-sparkle-star.is-s2 {
  fill: var(--accent);
  animation-delay: 0.9s;
}

.avatar-sparkle-dot {
  fill: var(--avatar-skin-sakura);
  animation: sparkle-float 3.2s ease-in-out infinite;
}

.avatar-sparkle-dot.is-d2 {
  fill: var(--avatar-skin-cyber);
  animation-delay: 1.3s;
}

.avatar-cheek-blush {
  fill: var(--avatar-blush-color);
  opacity: var(--blush-alpha, 0.25);
  transition: opacity 200ms var(--ease-out-expo);
}

.avatar-eye-overlay {
  pointer-events: none;
}

.avatar-eyelid-arc {
  fill: none;
  stroke: var(--avatar-eyelid-stroke);
  stroke-width: 2.6;
  stroke-linecap: round;
}

.avatar-eyebrow-arc {
  fill: none;
  stroke: var(--avatar-eyebrow-stroke);
  stroke-width: 1.7;
  stroke-linecap: round;
  opacity: 0.85;
}

.avatar-eye-glint {
  fill: var(--avatar-mouth-highlight);
  opacity: 0.9;
}

.avatar-mouth-group {
  transform-origin: center;
}

.avatar-mouth-shape {
  fill: var(--avatar-mouth-fill);
  stroke: var(--avatar-mouth-stroke);
  stroke-width: 1.3;
  stroke-linejoin: round;
}

.avatar-mouth-smile-line {
  fill: none;
  stroke: var(--avatar-mouth-stroke);
  stroke-width: 1.65;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.avatar-mouth-teeth {
  fill: var(--avatar-mouth-highlight);
}

.avatar-mouth-tongue {
  fill: var(--avatar-mouth-tongue);
}

/* 娱乐游戏与音乐粒子效果 */
.avatar-leisure-fx,
.avatar-eat-dessert,
.avatar-sleep-zzz {
  pointer-events: none;
}

.avatar-console-screen-glow {
  fill: var(--avatar-console-glow);
  animation: fx-screen-pulse 1.2s ease-in-out infinite;
}

.avatar-fx-note {
  font-size: var(--fs-title-sm);
  font-weight: 700;
  fill: var(--avatar-fx-music);
  animation: fx-float-up 2s ease-in-out infinite;
}

.avatar-fx-note.is-n2 {
  fill: var(--avatar-fx-music-alt);
  animation-delay: 0.55s;
}

.avatar-fx-note.is-n3 {
  font-size: var(--fs-body);
  fill: var(--accent);
  animation-delay: 1.1s;
}

/* 吃草莓蛋糕与爱心特效 */
.avatar-cake-plate-group {
  transform-box: fill-box;
  transform-origin: center;
  animation: fx-dessert-bob 0.9s ease-in-out infinite;
}

.avatar-cake-plate {
  fill: var(--avatar-cake-plate);
  stroke: var(--avatar-cake-stroke);
  stroke-width: 1.6;
}

.avatar-cake-sponge {
  fill: var(--avatar-cake-sponge);
  stroke: var(--avatar-cake-stroke);
  stroke-width: 1.6;
  stroke-linejoin: round;
}

.avatar-cake-cream {
  fill: var(--avatar-cake-cream);
  stroke: var(--avatar-cake-stroke);
  stroke-width: 1.5;
  stroke-linejoin: round;
}

.avatar-cake-strawberry {
  fill: var(--avatar-cake-strawberry);
  stroke: var(--avatar-cake-stroke);
  stroke-width: 1.5;
}

.avatar-cake-leaf {
  fill: var(--avatar-cake-leaf);
  stroke: var(--avatar-cake-stroke);
  stroke-width: 1.1;
  stroke-linejoin: round;
}

.avatar-fx-heart {
  font-size: var(--fs-reading);
  font-weight: 700;
  fill: var(--avatar-fx-heart);
  animation: fx-float-up 1.9s ease-in-out infinite;
}

.avatar-fx-heart.is-h2 {
  font-size: var(--fs-caption);
  animation-delay: 0.7s;
}

/* 睡觉 Zzz 气泡动画 */
.avatar-sleep-z {
  font-size: var(--fs-body);
  font-weight: 700;
  fill: var(--avatar-fx-sleep);
  animation: fx-sleep-drift 2.8s ease-in-out infinite;
}

.avatar-sleep-z.is-z2 {
  font-size: var(--fs-title-sm);
  animation-delay: 0.65s;
}

.avatar-sleep-z.is-z3 {
  font-size: var(--fs-display);
  animation-delay: 1.3s;
}

/* 新版指尖星芒指引光束（伴随真实指读手势） */
.avatar-beacon-pivot {
  pointer-events: none;
}

.avatar-beacon-dir-left {
  transform: rotate(var(--arm-angle, 16deg));
  animation: beacon-pulse-left 0.72s ease-in-out infinite;
}

.avatar-beacon-dir-right {
  transform: rotate(var(--arm-angle, -16deg));
  animation: beacon-pulse-right 0.72s ease-in-out infinite;
}

.avatar-beacon-halo {
  fill: color-mix(in srgb, var(--accent) 26%, transparent);
  stroke: var(--accent);
  stroke-width: 1.5;
}

.avatar-beacon-ray {
  stroke: var(--accent);
  stroke-width: 2.6;
  stroke-linecap: round;
  stroke-dasharray: 5 4;
  opacity: 0.9;
}

/* 旧版无姿态 manifest 兜底 SVG 手臂 */
.avatar-arm-pivot-left {
  transform-box: view-box;
  transform-origin: 74px 120px;
  transform: rotate(var(--arm-angle, 22deg));
  animation: arm-point-bob-left 0.72s ease-in-out infinite;
}

.avatar-arm-pivot-right {
  transform-box: view-box;
  transform-origin: 214px 120px;
  transform: rotate(var(--arm-angle, -22deg));
  animation: arm-point-bob-right 0.72s ease-in-out infinite;
}

.avatar-arm-cuff-badge {
  fill: var(--avatar-sleeve-fill);
  stroke: var(--avatar-sleeve-stroke);
  stroke-width: 2.2;
}

.avatar-arm-sleeve {
  fill: var(--avatar-sleeve-fill);
  stroke: var(--avatar-sleeve-stroke);
  stroke-width: 2.4;
  stroke-linejoin: round;
}

.avatar-arm-hand {
  fill: var(--avatar-hand-skin);
  stroke: var(--avatar-sleeve-stroke);
  stroke-width: 2.1;
  stroke-linejoin: round;
}

.avatar-arm-wand {
  stroke: var(--accent);
  stroke-width: 2.8;
  stroke-linecap: round;
}

.avatar-arm-pointer-star {
  fill: var(--accent-strong);
  stroke: var(--avatar-mouth-highlight);
  stroke-width: 1.2;
  transform-box: fill-box;
  transform-origin: center;
  animation: sparkle-twinkle 1.1s ease-in-out infinite;
}

@keyframes char-idle-breathe {
  0%, 100% { transform: translateY(0) scale(1); }
  50% { transform: translateY(-4px) scale(1.018); }
}

@keyframes char-idle-wave {
  0%, 100% { transform: translateY(0) rotate(-2deg); }
  50% { transform: translateY(-5px) rotate(3deg); }
}

@keyframes char-idle-play {
  0%, 100% { transform: translateY(0) rotate(-1.5deg); }
  25% { transform: translateY(-4px) rotate(1.8deg); }
  50% { transform: translateY(-1px) rotate(-1deg); }
  75% { transform: translateY(-4px) rotate(2deg); }
}

@keyframes char-idle-eat {
  0%, 100% { transform: translateY(0) scale(1); }
  45% { transform: translateY(-4px) scale(1.022, 0.99); }
}

@keyframes char-idle-rest {
  0%, 100% { transform: translateY(0) rotate(-1.5deg) scale(1); }
  50% { transform: translateY(-3px) rotate(2deg) scale(1.012, 0.99); }
}

@keyframes char-idle-sleep {
  0%, 100% { transform: translateY(0) scale(1); }
  50% { transform: translateY(-3px) scale(1.026, 0.985); }
}

@keyframes char-idle-hop {
  0%, 100% { transform: translateY(0) scale(1, 1); }
  20% { transform: translateY(3px) scale(1.04, 0.95); }
  45% { transform: translateY(-11px) scale(0.97, 1.04); }
  65% { transform: translateY(2px) scale(1.03, 0.97); }
  82% { transform: translateY(-4px) scale(1); }
}

@keyframes char-idle-tilt {
  0%, 100% { transform: rotate(0deg) translateY(0); }
  35% { transform: rotate(-6.5deg) translateY(-3px); }
  72% { transform: rotate(5.5deg) translateY(-2px); }
}

@keyframes char-idle-sway {
  0%, 100% { transform: translateX(0) rotate(0deg); }
  25% { transform: translateX(-5px) rotate(-3.8deg); }
  75% { transform: translateX(5px) rotate(3.8deg); }
}

@keyframes char-idle-stretch {
  0%, 100% { transform: translateY(0) scale(1); }
  45% { transform: translateY(-7px) scale(1.04, 1.06); }
}

@keyframes char-think-ponder {
  0%, 100% { transform: rotate(-3.2deg) translateY(-2px); }
  50% { transform: rotate(2.6deg) translateY(-5px); }
}

@keyframes char-speak-bounce {
  0%, 100% { transform: translateY(0) scale(1); }
  50% { transform: translateY(-3.5px) scale(1.018); }
}

@keyframes fx-screen-pulse {
  0%, 100% { opacity: 0.28; }
  50% { opacity: 0.72; }
}

@keyframes fx-float-up {
  0% { opacity: 0; transform: translateY(6px) scale(0.8); }
  30% { opacity: 0.95; transform: translateY(-4px) scale(1.06); }
  100% { opacity: 0; transform: translateY(-22px) scale(0.92); }
}

@keyframes fx-dessert-bob {
  0%, 100% { transform: translateY(0) rotate(-2deg); }
  50% { transform: translateY(-6px) rotate(2deg); }
}

@keyframes fx-sleep-drift {
  0% { opacity: 0; transform: translate(0, 6px) scale(0.8); }
  35% { opacity: 0.9; transform: translate(3px, -5px) scale(1.05); }
  100% { opacity: 0; transform: translate(7px, -18px) scale(1.18); }
}

@keyframes beacon-pulse-left {
  0%, 100% { transform: rotate(var(--arm-angle, 16deg)) translateX(0); }
  50% { transform: rotate(calc(var(--arm-angle, 16deg) + 3deg)) translateX(-4px); }
}

@keyframes beacon-pulse-right {
  0%, 100% { transform: rotate(var(--arm-angle, -16deg)) translateX(0); }
  50% { transform: rotate(calc(var(--arm-angle, -16deg) - 3deg)) translateX(4px); }
}

@keyframes arm-point-bob-left {
  0%, 100% { transform: rotate(var(--arm-angle, 22deg)) translateX(0); }
  50% { transform: rotate(calc(var(--arm-angle, 22deg) + 4deg)) translateX(-4px); }
}

@keyframes arm-point-bob-right {
  0%, 100% { transform: rotate(var(--arm-angle, -22deg)) translateX(0); }
  50% { transform: rotate(calc(var(--arm-angle, -22deg) - 4deg)) translateX(4px); }
}

@keyframes sparkle-twinkle {
  0%, 100% { opacity: 0.45; transform: scale(0.85) rotate(0deg); }
  50% { opacity: 1; transform: scale(1.18) rotate(12deg); }
}

@keyframes sparkle-float {
  0%, 100% { transform: translateY(0); opacity: 0.45; }
  50% { transform: translateY(-6px); opacity: 0.95; }
}

@media (prefers-reduced-motion: reduce) {
  .avatar-character-root,
  .avatar-character-stage,
  .avatar-character-rig,
  .avatar-character-img,
  .avatar-character-sparkles,
  .avatar-cheek-blush {
    transition: none;
  }

  .avatar-character-motion-layer,
  .avatar-sparkle-star,
  .avatar-sparkle-dot,
  .avatar-console-screen-glow,
  .avatar-fx-note,
  .avatar-cake-plate-group,
  .avatar-fx-heart,
  .avatar-sleep-z,
  .avatar-beacon-dir-left,
  .avatar-beacon-dir-right,
  .avatar-arm-pivot-left,
  .avatar-arm-pivot-right,
  .avatar-arm-pointer-star {
    animation: none;
  }
}
</style>
