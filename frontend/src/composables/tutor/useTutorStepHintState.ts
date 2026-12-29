export const STEP_HINT_STORAGE_KEY = 'slp-tutor-step-hint-sessions'

/**
 * 按登录用户维度隔离分步提示偏好存储键，防止切号串扰。
 */
export function buildStepHintStorageKey(uid: string | null): string {
  return `${STEP_HINT_STORAGE_KEY}:${uid && uid.trim() ? uid.trim() : 'anon'}`
}

export function loadStoredStepHintSessions(uid: string | null): Record<number, boolean> {
  if (typeof window === 'undefined') return {}
  try {
    const raw = window.localStorage.getItem(buildStepHintStorageKey(uid))
    if (!raw) return {}
    const parsed = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object') return {}
    const clean: Record<number, boolean> = {}
    for (const [key, value] of Object.entries(parsed)) {
      const id = Number(key)
      if (Number.isInteger(id) && id > 0 && typeof value === 'boolean') {
        clean[id] = value
      }
    }
    return clean
  } catch {
    return {}
  }
}

export function saveStoredStepHintSessions(map: Record<number, boolean>, uid: string | null): void {
  if (typeof window === 'undefined') return
  try {
    window.localStorage.setItem(buildStepHintStorageKey(uid), JSON.stringify(map))
  } catch {
    // 忽略存储配额限制或隐私模式写入失败
  }
}
