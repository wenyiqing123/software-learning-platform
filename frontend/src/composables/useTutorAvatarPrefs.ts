import { ref, shallowReadonly } from 'vue'

export type AvatarOrbSize = 'sm' | 'md' | 'lg'

export interface AvatarOrbPosition {
  x: number
  y: number
}

export interface AvatarOrbSizeMetric {
  diameter: number
  label: string
}

export const AVATAR_ORB_SIZES: Record<AvatarOrbSize, AvatarOrbSizeMetric> = {
  sm: { diameter: 132, label: '小巧' },
  md: { diameter: 172, label: '标准' },
  lg: { diameter: 224, label: '大号' },
}

const PREFS_STORAGE_KEY = 'slp-tutor-avatar-prefs'
const LEGACY_SKIN_STORAGE_KEY = 'slp-tutor-avatar-skin'
const DEFAULT_NICKNAME = '小序 · 课程助教'

export interface PersistedTutorAvatarPrefs {
  nickname: string
  skinId: string
  orbSize: AvatarOrbSize
  lookAtEnabled: boolean
  visible: boolean
  position: AvatarOrbPosition | null
}

function defaultPrefs(): PersistedTutorAvatarPrefs {
  let legacySkin = 'default'
  if (typeof window !== 'undefined') {
    try {
      const s = window.localStorage.getItem(LEGACY_SKIN_STORAGE_KEY)
      if (s && s.trim()) legacySkin = s.trim()
    } catch {
      legacySkin = 'default'
    }
  }
  return {
    nickname: DEFAULT_NICKNAME,
    skinId: legacySkin,
    orbSize: 'md',
    lookAtEnabled: true,
    visible: true,
    position: null,
  }
}

function loadPersistedPrefs(): PersistedTutorAvatarPrefs {
  const defaults = defaultPrefs()
  if (typeof window === 'undefined') return defaults
  try {
    const raw = window.localStorage.getItem(PREFS_STORAGE_KEY)
    if (!raw) return defaults
    const parsed = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object') return defaults

    const pos =
      parsed.position &&
      typeof parsed.position === 'object' &&
      Number.isFinite(parsed.position.x) &&
      Number.isFinite(parsed.position.y)
        ? { x: Number(parsed.position.x), y: Number(parsed.position.y) }
        : null

    return {
      nickname:
        typeof parsed.nickname === 'string' && parsed.nickname.trim()
          ? parsed.nickname.trim().slice(0, 18)
          : DEFAULT_NICKNAME,
      skinId: typeof parsed.skinId === 'string' && parsed.skinId.trim() ? parsed.skinId.trim() : defaults.skinId,
      orbSize: parsed.orbSize === 'sm' || parsed.orbSize === 'lg' ? parsed.orbSize : 'md',
      lookAtEnabled: typeof parsed.lookAtEnabled === 'boolean' ? parsed.lookAtEnabled : true,
      visible: typeof parsed.visible === 'boolean' ? parsed.visible : true,
      position: pos,
    }
  } catch {
    return defaults
  }
}

function savePersistedPrefs(prefs: PersistedTutorAvatarPrefs) {
  if (typeof window === 'undefined') return
  try {
    window.localStorage.setItem(PREFS_STORAGE_KEY, JSON.stringify(prefs))
    window.localStorage.setItem(LEGACY_SKIN_STORAGE_KEY, prefs.skinId)
  } catch {
    // 忽略隐私模式或存储受限错误
  }
}

/**
 * AI 助教 2D 无框交互数字人偏好管理与持久化：
 * 记忆助教昵称、皮肤、立绘尺寸、鼠标贴近视线跟随、可见性与自由拖拽坐标。
 */
export function useTutorAvatarPrefs() {
  const initial = loadPersistedPrefs()

  const nickname = ref(initial.nickname)
  const skinId = ref(initial.skinId)
  const orbSize = ref<AvatarOrbSize>(initial.orbSize)
  const lookAtEnabled = ref(initial.lookAtEnabled)
  const visible = ref(initial.visible)
  const position = ref<AvatarOrbPosition | null>(initial.position)

  function flush() {
    savePersistedPrefs({
      nickname: nickname.value,
      skinId: skinId.value,
      orbSize: orbSize.value,
      lookAtEnabled: lookAtEnabled.value,
      visible: visible.value,
      position: position.value,
    })
  }

  function setNickname(next: string) {
    const trimmed = next.trim().slice(0, 18)
    nickname.value = trimmed || DEFAULT_NICKNAME
    flush()
  }

  function setSkinId(next: string) {
    if (!next.trim()) return
    skinId.value = next.trim()
    flush()
  }

  function setOrbSize(next: AvatarOrbSize) {
    orbSize.value = next
    flush()
  }

  function cycleOrbSize() {
    const order: AvatarOrbSize[] = ['sm', 'md', 'lg']
    const idx = order.indexOf(orbSize.value)
    orbSize.value = order[(idx + 1) % order.length]
    flush()
  }

  function setLookAtEnabled(next: boolean) {
    lookAtEnabled.value = next
    flush()
  }

  function setVisible(next: boolean) {
    visible.value = next
    flush()
  }

  function setPosition(next: AvatarOrbPosition | null) {
    position.value = next ? { x: Math.round(next.x), y: Math.round(next.y) } : null
    flush()
  }

  function resetPosition() {
    position.value = null
    flush()
  }

  function resetAll() {
    nickname.value = DEFAULT_NICKNAME
    skinId.value = 'default'
    orbSize.value = 'md'
    lookAtEnabled.value = true
    visible.value = true
    position.value = null
    flush()
  }

  return {
    nickname: shallowReadonly(nickname),
    skinId: shallowReadonly(skinId),
    orbSize: shallowReadonly(orbSize),
    lookAtEnabled: shallowReadonly(lookAtEnabled),
    visible: shallowReadonly(visible),
    position: shallowReadonly(position),
    setNickname,
    setSkinId,
    setOrbSize,
    cycleOrbSize,
    setLookAtEnabled,
    setVisible,
    setPosition,
    resetPosition,
    resetAll,
  }
}
