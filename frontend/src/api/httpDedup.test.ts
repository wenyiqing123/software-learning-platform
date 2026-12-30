import { beforeEach, describe, expect, it, vi } from 'vitest'
import { clearInFlightGetCache, dedupGet, notifySessionChanged } from './http'

describe('dedupGet', () => {
  beforeEach(() => {
    localStorage.clear()
    clearInFlightGetCache()
  })

  it('merges concurrent identical GET calls and isolates by token scope', async () => {
    localStorage.setItem('slp-access-token', 'tok-user-1111111111111111')
    const fetcher = vi.fn(() => new Promise<string>((resolve) => setTimeout(() => resolve('ok-1'), 20)))

    const [a, b] = await Promise.all([
      dedupGet('GET:/courses', fetcher),
      dedupGet('GET:/courses', fetcher),
    ])
    expect(a).toBe('ok-1')
    expect(b).toBe('ok-1')
    expect(fetcher).toHaveBeenCalledTimes(1)

    // 完成后再次调用允许发起新请求
    await dedupGet('GET:/courses', fetcher)
    expect(fetcher).toHaveBeenCalledTimes(2)
  })

  it('clears in-flight cache on session change', async () => {
    localStorage.setItem('slp-access-token', 'tok-user-aaaaaaaaaaaaaaaa')
    const fetcher1 = vi.fn(() => new Promise<string>((resolve) => setTimeout(() => resolve('first'), 30)))
    const fetcher2 = vi.fn(() => Promise.resolve('second'))

    const p1 = dedupGet('GET:/system/status', fetcher1)
    notifySessionChanged()
    const res2 = await dedupGet('GET:/system/status', fetcher2)
    expect(res2).toBe('second')
    expect(fetcher2).toHaveBeenCalledTimes(1)
    expect(await p1).toBe('first')
  })
})
