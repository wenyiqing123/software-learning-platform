import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { parseTutorFiles } from './files'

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

describe('files api client', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('calls refreshAccessToken on 401 even when refresh token is missing and unwraps 422 Pydantic validation detail', async () => {
    httpMocks.refreshAccessToken.mockRejectedValueOnce(new Error('请重新登录'))
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(null, { status: 401 })))

    const sample = new File(['hello'], 'notes.txt', { type: 'text/plain' })
    await expect(parseTutorFiles([sample])).rejects.toThrow('请重新登录')
    expect(httpMocks.refreshAccessToken).toHaveBeenCalledTimes(1)

    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(
      new Response(JSON.stringify({ detail: [{ loc: ['body', 'files'], msg: '不支持该文件格式' }] }), {
        status: 422,
        headers: { 'Content-Type': 'application/json' },
      }),
    ))
    await expect(parseTutorFiles([sample])).rejects.toThrow('不支持该文件格式')
  })
})
