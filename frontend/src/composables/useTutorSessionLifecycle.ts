/**
 * TutorView 会话生命周期辅助：统一管理异步请求代际守卫与切号/登出清理，
 * 防止慢请求跨账号或跨会话回写界面状态。
 */
export interface GenerationGuard {
  /** 递增当前代际并返回新令牌 */
  next: () => number
  /** 检查给定令牌是否仍为最新代际 */
  isCurrent: (token: number) => boolean
  /** 立即作废所有在途令牌 */
  invalidate: () => void
}

export function createGenerationGuard(): GenerationGuard {
  let version = 0
  return {
    next() {
      version += 1
      return version
    },
    isCurrent(token: number) {
      return token === version
    },
    invalidate() {
      version += 1
    },
  }
}

export const TUTOR_USER_SCOPED_STORAGE_PREFIXES = [
  'slp:feynman-',
  'slp:hitl-',
  'slp-tutor-step-hint-sessions',
] as const

export function clearTutorUserScopedStorage(storage: Storage | null | undefined): number {
  if (!storage) return 0
  let removed = 0
  try {
    for (let i = storage.length - 1; i >= 0; i--) {
      const key = storage.key(i)
      if (!key) continue
      if (TUTOR_USER_SCOPED_STORAGE_PREFIXES.some((prefix) => key.startsWith(prefix))) {
        storage.removeItem(key)
        removed += 1
      }
    }
  } catch {
    return removed
  }
  return removed
}
