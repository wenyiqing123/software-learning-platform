<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { AVATAR_ORB_SIZES, type AvatarOrbPosition, type AvatarOrbSize } from '../composables/useTutorAvatarPrefs'
import { DEFAULT_SPEECH_VOICES, type SpeechVoiceOption } from '../composables/useTutorSpeechQueue'
import type { LipSyncWeights } from '../composables/useAudioLipSync'

export type AvatarState = 'greeting' | 'idle' | 'thinking' | 'speaking' | 'happy'
export type IdleMotionKind = 'breathe' | 'hop' | 'tilt' | 'sway' | 'stretch'

export interface AvatarSkinEntry {
  id: string
  name: string
  imageUrl?: string
  fallbackImageUrl: string
  tone: string
  mouth?: [number, number]
}

interface AvatarManifest {
  version: number
  defaultSkin: string
  fallbackImageUrl: string
  tts?: {
    defaultVoice?: string
    defaultRate?: number
    defaultAutoSpeak?: boolean
    voices?: SpeechVoiceOption[]
  }
  skins: AvatarSkinEntry[]
}

const DEFAULT_MANIFEST: AvatarManifest = {
  version: 2,
  defaultSkin: 'default',
  fallbackImageUrl: '/avatar/skins/default.png',
  tts: {
    defaultVoice: 'custom-audio-clone',
    defaultRate: 1.0,
    defaultAutoSpeak: true,
    voices: [...DEFAULT_SPEECH_VOICES],
  },
  skins: [
    { id: 'default', name: '星光原版', imageUrl: '/avatar/skins/default.png', fallbackImageUrl: '/avatar/skins/default.png', tone: 'default', mouth: [137, 137] },
    { id: 'moonlight', name: '月光银白', imageUrl: '/avatar/skins/moonlight.png', fallbackImageUrl: '/avatar/skins/moonlight.png', tone: 'moonlight', mouth: [144, 138] },
    { id: 'sakura', name: '樱花粉恋', imageUrl: '/avatar/skins/sakura.png', fallbackImageUrl: '/avatar/skins/sakura.png', tone: 'sakura', mouth: [143, 138.5] },
    { id: 'cyber', name: '赛博冰蓝', imageUrl: '/avatar/skins/cyber.png', fallbackImageUrl: '/avatar/skins/cyber.png', tone: 'cyber', mouth: [140.5, 138.5] },
  ],
}

const POKE_LINES = [
  '有什么软件工程难题尽管点我聊聊 ✨',
  '拖住我就能把我放到页面任意位置哦~',
  '鼠标凑近时，我会好好看着你的！',
  '点击顶部「数字人设置」可以帮我换装和换音色~',
]

const IDLE_MOTION_SEQUENCE: readonly IdleMotionKind[] = ['breathe', 'hop', 'tilt', 'sway', 'stretch']

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value))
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
})

const emit = defineEmits<{
  'update:position': [value: AvatarOrbPosition]
  'manifest-loaded': [payload: { skins: AvatarSkinEntry[]; voices: SpeechVoiceOption[]; defaultVoice?: string }]
}>()

const manifest = ref<AvatarManifest>(DEFAULT_MANIFEST)
const spriteLoadFailed = ref(false)
const nodPulseActive = ref(false)
const pokeTip = ref('')
const idleMotion = ref<IdleMotionKind>('breathe')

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
const pointAngleDeg = ref(24)

const figureHeight = computed(() => AVATAR_ORB_SIZES[props.orbSize]?.diameter ?? AVATAR_ORB_SIZES.md.diameter)
const figureWidth = computed(() => Math.round(figureHeight.value * 0.9))

const skinList = computed<AvatarSkinEntry[]>(() => {
  return manifest.value.skins?.length ? manifest.value.skins : DEFAULT_MANIFEST.skins
})

const currentSkin = computed<AvatarSkinEntry>(() => {
  const match = skinList.value.find(item => item.id === props.skinId)
  return match || skinList.value[0] || DEFAULT_MANIFEST.skins[0]
})

const skinImageSrc = computed(() => currentSkin.value.imageUrl || currentSkin.value.fallbackImageUrl)

const mouthCoords = computed<[number, number]>(() => {
  const defaultEntry = DEFAULT_MANIFEST.skins.find(s => s.id === currentSkin.value.id)
  return currentSkin.value.mouth || defaultEntry?.mouth || [140, 138]
})

const mouthMaskFillVar = computed(() => {
  const allowed = new Set(['default', 'moonlight', 'sakura', 'cyber'])
  const key = allowed.has(currentSkin.value.tone) ? currentSkin.value.tone : 'default'
  return `var(--avatar-mouth-mask-${key})`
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
  const minX = 12
  const minY = 72
  const maxX = Math.max(minX, viewportW.value - w - 12)
  const maxY = Math.max(minY, viewportH.value - h - 12)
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
  const scale = 1 + prox * 0.13 + (hoverExcited.value ? 0.03 : 0)
  return {
    '--pull-x': `${pullOffset.value.x.toFixed(1)}px`,
    '--pull-y': `${pullOffset.value.y.toFixed(1)}px`,
    '--prox-scale': scale.toFixed(3),
    '--tilt-x': `${tiltAngles.value.x.toFixed(2)}deg`,
    '--tilt-y': `${tiltAngles.value.y.toFixed(2)}deg`,
    '--tilt-z': `${tiltAngles.value.z.toFixed(2)}deg`,
    '--prox-level': prox.toFixed(3),
    '--blush-alpha': (0.28 + prox * 0.56 + (isActivelySpeaking.value ? 0.2 : 0)).toFixed(3),
  }
})

// 2D 分层表情与口型 SVG 几何计算
const showAnimatedMouth = computed(() => {
  return (
    isActivelySpeaking.value ||
    props.isWaitingForFirstAudio ||
    props.avatarState === 'thinking' ||
    props.avatarState === 'happy' ||
    Boolean(pokeTip.value) ||
    hoverExcited.value
  )
})

const mouthGeometry = computed(() => {
  const [mx, my] = mouthCoords.value
  const w = props.lipSyncWeights
  const activeEnergy = isActivelySpeaking.value ? Math.max(w.volume, w.aa * 0.85, w.oh * 0.8, w.ih * 0.7) : 0

  if (!isActivelySpeaking.value) {
    if (props.avatarState === 'thinking' || props.isWaitingForFirstAudio) {
      // 思考嘟嘴小圆点
      return {
        mode: 'circle' as const,
        cx: mx,
        cy: my + 0.5,
        rx: 2.3,
        ry: 2.4,
        showTongue: false,
      }
    }
    // 开心/靠近互动/点头微笑微张
    return {
      mode: 'smile' as const,
      cx: mx,
      cy: my,
      rx: 4.4,
      ry: hoverExcited.value || pokeTip.value ? 3.2 : 2.2,
      showTongue: Boolean(hoverExcited.value || pokeTip.value),
    }
  }

  // 朗读实时音素融合：aa（张大）、oh/ou（圆口）、ih/ee（横展）
  const spread = 3.1 + w.ih * 2.5 + w.ee * 3.1 - w.ou * 1.15
  const open = 1.3 + w.aa * 4.8 + w.oh * 3.4 + w.ou * 2.6 + activeEnergy * 1.4
  return {
    mode: w.ou > 0.36 && w.ou > w.aa ? ('circle' as const) : ('smile' as const),
    cx: mx,
    cy: my + Math.min(1.5, open * 0.14),
    rx: clamp(spread, 2.2, 6.8),
    ry: clamp(open, 1.3, 6.4),
    showTongue: open > 2.8,
  }
})

const mouthPathD = computed(() => {
  const { cx, cy, rx, ry } = mouthGeometry.value
  const topY = cy - ry * 0.35
  const botY = cy + ry * 0.95
  const leftX = cx - rx
  const rightX = cx + rx
  return `M ${leftX.toFixed(1)} ${topY.toFixed(1)} Q ${cx.toFixed(1)} ${(topY + ry * 0.25).toFixed(1)} ${rightX.toFixed(1)} ${topY.toFixed(1)} C ${rightX.toFixed(1)} ${botY.toFixed(1)}, ${leftX.toFixed(1)} ${botY.toFixed(1)}, ${leftX.toFixed(1)} ${topY.toFixed(1)} Z`
})

const tonguePathD = computed(() => {
  const { cx, cy, rx, ry } = mouthGeometry.value
  const tTop = cy + ry * 0.24
  const tBot = cy + ry * 0.88
  const trX = rx * 0.68
  return `M ${(cx - trX).toFixed(1)} ${tTop.toFixed(1)} Q ${cx.toFixed(1)} ${(tTop - ry * 0.22).toFixed(1)} ${(cx + trX).toFixed(1)} ${tTop.toFixed(1)} Q ${cx.toFixed(1)} ${(tBot + 0.6).toFixed(1)} ${(cx - trX).toFixed(1)} ${tTop.toFixed(1)} Z`
})

const pointingArmStyle = computed<Record<string, string>>(() => {
  const bobDeg = Math.sin(props.lipSyncWeights.volume * Math.PI * 1.5) * 6
  const effectiveAngle = pointSide.value === 'left'
    ? pointAngleDeg.value + bobDeg
    : -pointAngleDeg.value - bobDeg
  return {
    '--arm-angle': `${effectiveAngle.toFixed(1)}deg`,
  }
})

const statusBubbleText = computed(() => {
  if (pokeTip.value) return pokeTip.value
  if (props.isWaitingForFirstAudio) return '同步语音准备中…'
  if (isActivelySpeaking.value) return '看这里，正在给你讲这段 ✨'
  if (props.avatarState === 'thinking') return '正在翻阅图谱梳理答案…'
  if (props.avatarState === 'greeting') return `你好呀，我是${props.nickname.split('·')[0].trim()}~`
  if (props.avatarState === 'happy') return '讲解完成啦，还有哪里想看？'
  return ''
})

// 全局鼠标跟踪 + 朗读目标方向探测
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
let pokeIdx = 0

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

  const normDenom = Math.max(48, dist)
  const nx = dx / normDenom
  const ny = dy / normDenom

  targetProx = prox
  targetPullX = nx * 34 * prox
  targetPullY = ny * 24 * prox
  targetTiltY = clamp(nx * 22 * prox, -22, 22)
  targetTiltX = clamp(-ny * 14 * prox, -14, 14)
  targetTiltZ = clamp(nx * 7 * prox, -7, 7)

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
  const cy = pos.y + figureHeight.value * 0.48

  const targetEl =
    document.querySelector('[data-speaking-active="true"]') ||
    document.querySelector('.tutor-assistant-body') ||
    document.querySelector('.tutor-main-pane')

  if (!targetEl || typeof targetEl.getBoundingClientRect !== 'function') {
    pointSide.value = cx >= viewportW.value * 0.45 ? 'left' : 'right'
    pointAngleDeg.value = 22
    return
  }

  const rect = targetEl.getBoundingClientRect()
  const targetX = rect.left + rect.width * 0.5
  const targetY = rect.top + Math.min(rect.height * 0.35, 160)
  pointSide.value = targetX <= cx ? 'left' : 'right'

  const dx = Math.max(80, Math.abs(targetX - cx))
  const dy = targetY - cy
  const rad = Math.atan2(dy, dx)
  // 正值代表朝向目标消息抬高指读，负值代表向下方消息压低指读
  pointAngleDeg.value = clamp(Math.round((-rad * 180) / Math.PI), -24, 38)
}

function triggerPokeInteraction() {
  pokeTip.value = POKE_LINES[pokeIdx % POKE_LINES.length]
  pokeIdx += 1
  if (pokeTimer) clearTimeout(pokeTimer)
  pokeTimer = setTimeout(() => {
    pokeTip.value = ''
  }, 2800)

  // 轻点角色顺便来个小蹦跳
  idleMotion.value = 'hop'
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
  } else {
    dragPosition.value = null
    triggerPokeInteraction()
  }
}

function onFigurePointerDown(event: PointerEvent) {
  if (event.button !== 0 && event.pointerType !== 'touch') return
  event.preventDefault()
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
    if (props.avatarState !== 'idle' || isDragging.value || hoverExcited.value || prefersReducedMotion()) return
    const curIdx = IDLE_MOTION_SEQUENCE.indexOf(idleMotion.value)
    const nextIdx = (curIdx + 1) % IDLE_MOTION_SEQUENCE.length
    idleMotion.value = IDLE_MOTION_SEQUENCE[nextIdx]
  }, 5200)
}

async function loadManifest() {
  if (typeof fetch !== 'function') {
    emit('manifest-loaded', {
      skins: skinList.value,
      voices: [...DEFAULT_SPEECH_VOICES],
      defaultVoice: 'custom-audio-clone',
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
        skins: parsed.skins,
      }
    }
  } catch {
    manifest.value = DEFAULT_MANIFEST
  }
  emit('manifest-loaded', {
    skins: skinList.value,
    voices: manifest.value.tts?.voices?.length ? manifest.value.tts.voices : [...DEFAULT_SPEECH_VOICES],
    defaultVoice: manifest.value.tts?.defaultVoice,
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
  isActivelySpeaking,
  (speaking) => {
    if (speaking) {
      updateReadingPointDirection()
      if (!readingDetectTimer) {
        readingDetectTimer = setInterval(updateReadingPointDirection, 600)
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

watch(
  () => props.skinId,
  () => {
    spriteLoadFailed.value = false
  },
)

onMounted(async () => {
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', handleWindowResize)
    window.addEventListener('pointermove', onWindowPointerMove, { passive: true })
    document.addEventListener('mouseleave', onDocumentMouseLeave)
  }
  startIdleMotionCycle()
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
        `is-idle-${idleMotion}`,
        {
          'is-dragging': isDragging,
          'is-speaking': isActivelySpeaking,
          'is-waiting-audio': isWaitingForFirstAudio,
          'is-excited': hoverExcited || cursorProximity > 0.35,
          'is-nodding': nodPulseActive,
          'is-pointing-left': isActivelySpeaking && pointSide === 'left',
          'is-pointing-right': isActivelySpeaking && pointSide === 'right',
        },
      ]"
      :style="rootFigureStyle"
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
        @pointerenter="hoverExcited = true"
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
              v-if="!spriteLoadFailed"
              :src="skinImageSrc"
              :alt="`${nickname}（${currentSkin.name}）`"
              class="avatar-character-img"
              draggable="false"
              @error="spriteLoadFailed = true"
            />
            <div v-else class="avatar-character-fallback" aria-hidden="true">
              {{ nickname.slice(0, 1) }}
            </div>

            <!-- 288x320 严格对齐的面部表情与实时口型同步层 -->
            <svg
              class="avatar-face-overlay"
              viewBox="0 0 288 320"
              aria-hidden="true"
              data-testid="avatar-face-overlay"
            >
              <defs>
                <radialGradient :id="`mouthMaskGrad-${currentSkin.id}`" cx="50%" cy="50%" r="50%">
                  <stop offset="0%" :stop-color="mouthMaskFillVar" stop-opacity="0.98" />
                  <stop offset="62%" :stop-color="mouthMaskFillVar" stop-opacity="0.9" />
                  <stop offset="100%" :stop-color="mouthMaskFillVar" stop-opacity="0" />
                </radialGradient>
              </defs>

              <!-- 靠近/朗读/开心时的软萌腮红微光 -->
              <ellipse
                class="avatar-cheek-blush"
                :cx="mouthCoords[0] - 25"
                :cy="mouthCoords[1] - 6"
                rx="9.5"
                ry="5"
              />
              <ellipse
                class="avatar-cheek-blush"
                :cx="mouthCoords[0] + 25"
                :cy="mouthCoords[1] - 6"
                rx="9.5"
                ry="5"
              />

              <!-- 柔边肤色遮罩与实时樱桃嘴型（仅在朗读、思考或兴奋互动时覆盖） -->
              <g v-if="showAnimatedMouth" class="avatar-mouth-group" data-testid="avatar-animated-mouth">
                <ellipse
                  :cx="mouthCoords[0]"
                  :cy="mouthCoords[1]"
                  rx="8.8"
                  ry="6.8"
                  :fill="`url(#mouthMaskGrad-${currentSkin.id})`"
                />
                <ellipse
                  v-if="mouthGeometry.mode === 'circle'"
                  :cx="mouthGeometry.cx"
                  :cy="mouthGeometry.cy"
                  :rx="mouthGeometry.rx"
                  :ry="mouthGeometry.ry"
                  class="avatar-mouth-shape"
                />
                <path
                  v-else
                  :d="mouthPathD"
                  class="avatar-mouth-shape"
                />
                <path
                  v-if="mouthGeometry.showTongue"
                  :d="tonguePathD"
                  class="avatar-mouth-tongue"
                />
              </g>
            </svg>

            <!-- 朗读时从实际袖口小手处伸出并朝向正读文本的 Q 版指读食指与星光教鞭 -->
            <svg
              v-if="isActivelySpeaking"
              class="avatar-pointing-arm"
              :class="pointSide === 'left' ? 'is-left' : 'is-right'"
              :style="pointingArmStyle"
              viewBox="0 0 288 320"
              aria-hidden="true"
              data-testid="avatar-pointing-arm"
            >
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
  z-index: 45;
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
  max-width: 240px;
  padding: 5px 12px;
  color: var(--text);
  background: var(--surface-popover);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  box-shadow: var(--shadow-sm);
  font-size: 12px;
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
}

.avatar-character-motion-layer {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: visible;
  transform-origin: center 78%;
  animation: char-idle-breathe 4s ease-in-out infinite;
}

.avatar-character-root.is-idle-hop .avatar-character-motion-layer {
  animation: char-idle-hop 2.4s cubic-bezier(0.22, 1, 0.36, 1) infinite;
}

.avatar-character-root.is-idle-tilt .avatar-character-motion-layer {
  animation: char-idle-tilt 3.6s ease-in-out infinite;
}

.avatar-character-root.is-idle-sway .avatar-character-motion-layer {
  animation: char-idle-sway 3.2s ease-in-out infinite;
}

.avatar-character-root.is-idle-stretch .avatar-character-motion-layer {
  animation: char-idle-stretch 3.4s ease-in-out infinite;
}

.avatar-character-root.is-state-thinking .avatar-character-motion-layer,
.avatar-character-root.is-waiting-audio .avatar-character-motion-layer {
  animation: char-think-ponder 2.6s ease-in-out infinite;
}

.avatar-character-root.is-speaking .avatar-character-motion-layer {
  animation: char-speak-bounce 0.85s ease-in-out infinite;
}

.avatar-character-root.is-speaking.is-pointing-left .avatar-character-rig {
  transform: perspective(680px) rotateY(calc(var(--tilt-y, 0deg) - 6deg)) rotateX(var(--tilt-x, 0deg)) rotateZ(calc(var(--tilt-z, 0deg) - 4deg));
}

.avatar-character-root.is-speaking.is-pointing-right .avatar-character-rig {
  transform: perspective(680px) rotateY(calc(var(--tilt-y, 0deg) + 6deg)) rotateX(var(--tilt-x, 0deg)) rotateZ(calc(var(--tilt-z, 0deg) + 4deg));
}

.avatar-character-root.is-nodding .avatar-character-motion-layer {
  transform: translateY(5px) rotate(-2deg);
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

.avatar-mouth-group {
  transform-origin: center;
}

.avatar-mouth-shape {
  fill: var(--avatar-mouth-fill);
  stroke: var(--avatar-mouth-stroke);
  stroke-width: 1.3;
  stroke-linejoin: round;
}

.avatar-mouth-tongue {
  fill: var(--avatar-mouth-tongue);
}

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
  50% { transform: translateY(-5px) scale(1.022); }
}

@keyframes char-idle-hop {
  0%, 100% { transform: translateY(0) scale(1, 1); }
  20% { transform: translateY(3px) scale(1.04, 0.95); }
  45% { transform: translateY(-12px) scale(0.97, 1.04); }
  65% { transform: translateY(2px) scale(1.03, 0.97); }
  82% { transform: translateY(-4px) scale(1); }
}

@keyframes char-idle-tilt {
  0%, 100% { transform: rotate(0deg) translateY(0); }
  30% { transform: rotate(-7deg) translateY(-3px); }
  70% { transform: rotate(6deg) translateY(-2px); }
}

@keyframes char-idle-sway {
  0%, 100% { transform: translateX(0) rotate(0deg); }
  25% { transform: translateX(-5px) rotate(-4deg); }
  75% { transform: translateX(5px) rotate(4deg); }
}

@keyframes char-idle-stretch {
  0%, 100% { transform: translateY(0) scale(1); }
  45% { transform: translateY(-7px) scale(1.045, 1.07); }
}

@keyframes char-think-ponder {
  0%, 100% { transform: rotate(-4deg) translateY(-2px); }
  50% { transform: rotate(3deg) translateY(-6px); }
}

@keyframes char-speak-bounce {
  0%, 100% { transform: translateY(0) scale(1); }
  50% { transform: translateY(-4px) scale(1.025); }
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
  .avatar-character-img,
  .avatar-character-sparkles,
  .avatar-cheek-blush {
    transition: none;
  }

  .avatar-character-motion-layer,
  .avatar-sparkle-star,
  .avatar-sparkle-dot,
  .avatar-arm-pivot-left,
  .avatar-arm-pivot-right,
  .avatar-arm-pointer-star {
    animation: none;
  }
}
</style>
