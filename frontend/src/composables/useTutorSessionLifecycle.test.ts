import { describe, expect, it } from 'vitest'
import { clearTutorUserScopedStorage, createGenerationGuard } from './useTutorSessionLifecycle'

describe('useTutorSessionLifecycle', () => {
  it('tracks generation guard tokens and invalidates stale calls', () => {
    const guard = createGenerationGuard()
    const t1 = guard.next()
    expect(guard.isCurrent(t1)).toBe(true)

    const t2 = guard.next()
    expect(guard.isCurrent(t1)).toBe(false)
    expect(guard.isCurrent(t2)).toBe(true)

    guard.invalidate()
    expect(guard.isCurrent(t2)).toBe(false)
  })

  it('clears only user-scoped tutor storage keys', () => {
    localStorage.clear()
    localStorage.setItem('slp-tutor-step-hint-sessions:11', '["a"]')
    localStorage.setItem('slp:feynman-draft:11', 'draft')
    localStorage.setItem('slp:hitl-pending:11', 'pending')
    localStorage.setItem('slp-theme', 'dark')

    const removed = clearTutorUserScopedStorage(localStorage)
    expect(removed).toBe(3)
    expect(localStorage.getItem('slp-theme')).toBe('dark')
  })
})
