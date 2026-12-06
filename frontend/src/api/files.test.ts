import { beforeEach, describe, expect, it, vi } from 'vitest'
import { parseTutorFiles } from './files'

const refreshAccessToken = vi.fn()
vi.mock('./http', () => ({
  refreshAccessToken: () => refreshAccessToken(),
}))

describe('parseTutorFiles', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
  })

  it('posts multipart files with bearer token and refreshes once on 401', async () => {
    localStorage.setItem('slp-access-token', 'expired-token')
    localStorage.setItem('slp-refresh-token', 'refresh-token')
    refreshAccessToken.mockImplementationOnce(async () => {
      localStorage.setItem('slp-access-token', 'fresh-token')
      return 'fresh-token'
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({ code: 'UNAUTHORIZED' }), { status: 401 }))
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            files: [
              {
                id: 'f1',
                name: 'notes.md',
                extension: 'md',
                category: 'text',
                mimeType: 'text/markdown',
                sizeBytes: 12,
                charCount: 4,
                truncated: false,
                summaryHint: '文本 · 4 字',
                extractedText: '测试内容',
                imageDataUrl: null,
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        ),
      )
    vi.stubGlobal('fetch', fetchMock)

    const file = new File(['测试内容'], 'notes.md', { type: 'text/markdown' })
    const result = await parseTutorFiles([file])

    expect(refreshAccessToken).toHaveBeenCalledTimes(1)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(fetchMock.mock.calls[1][0]).toBe('/api/files/parse')
    expect((fetchMock.mock.calls[1][1] as RequestInit).headers).toEqual({
      Authorization: 'Bearer fresh-token',
    })
    expect(result).toHaveLength(1)
    expect(result[0].extractedText).toBe('测试内容')
  })
})
