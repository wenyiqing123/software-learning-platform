import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { synthesizeSpeech } from './tts'

const httpMocks = vi.hoisted(() => ({
  refreshAccessToken: vi.fn(),
}))

vi.mock('./http', async () => {
  const actual = await vi.importActual<typeof import('./http')>('./http')
  return {
    ...actual,
    refreshAccessToken: httpMocks.refreshAccessToken,
  }
})

describe('tts api client', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('rejects with TimeoutError on timeout and keeps caller abort as AbortError', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('fetch', vi.fn((_url: string, init?: RequestInit) => (
      new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(init.signal?.reason)
        }, { once: true })
      })
    )))

    const timedOut = synthesizeSpeech({ text: '超时测试文本', timeoutMs: 25 }).catch(err => err)
    await vi.advanceTimersByTimeAsync(30)
    const err = await timedOut
    expect(err).toBeInstanceOf(DOMException)
    expect((err as DOMException).name).toBe('TimeoutError')

    const callerController = new AbortController()
    const aborted = synthesizeSpeech({ text: '取消测试', signal: callerController.signal }).catch(e => e)
    callerController.abort()
    const abortErr = await aborted
    expect((abortErr as DOMException).name).toBe('AbortError')
  })

  it('triggers refreshAccessToken on 401 even without localStorage refreshToken and extracts 422 array detail', async () => {
    localStorage.setItem('slp-access-token', 'expired-token')
    httpMocks.refreshAccessToken.mockRejectedValueOnce(new Error('请重新登录'))
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(null, { status: 401 })))

    await expect(synthesizeSpeech({ text: '刷新失败兜底' })).rejects.toThrow('请重新登录')
    expect(httpMocks.refreshAccessToken).toHaveBeenCalledTimes(1)

    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(
      new Response(JSON.stringify({ detail: [{ msg: '文本超过最大长度限制' }] }), {
        status: 422,
        headers: { 'Content-Type': 'application/json' },
      }),
    ))
    await expect(synthesizeSpeech({ text: '字段校验测试' })).rejects.toThrow('文本超过最大长度限制')
  })
})
