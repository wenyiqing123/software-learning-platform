import { refreshAccessToken } from './http'

export interface TtsSynthesizeOptions {
  text: string
  voice?: string
  rate?: number | string
  signal?: AbortSignal
  timeoutMs?: number
}

const DEFAULT_TTS_TIMEOUT_MS = 35000
const LOCKED_CLONE_VOICE_ID = 'custom-audio-clone'

export async function synthesizeSpeech(options: TtsSynthesizeOptions): Promise<ArrayBuffer> {
  const cleanText = options.text.trim()
  if (!cleanText) {
    throw new Error('TTS 文本不能为空')
  }
  if (options.signal?.aborted) {
    throw new DOMException('TTS request aborted', 'AbortError')
  }

  const timeoutController = new AbortController()
  const timeoutMs = options.timeoutMs ?? DEFAULT_TTS_TIMEOUT_MS
  const timer = globalThis.setTimeout(() => {
    timeoutController.abort(new DOMException('TTS request timed out', 'AbortError'))
  }, timeoutMs)

  const forwardAbort = () => {
    timeoutController.abort(options.signal?.reason ?? new DOMException('TTS request aborted', 'AbortError'))
  }
  options.signal?.addEventListener('abort', forwardAbort, { once: true })

  const payload = JSON.stringify({
    text: cleanText,
    voice: LOCKED_CLONE_VOICE_ID,
    ...(options.rate !== undefined ? { rate: options.rate } : {}),
  })

  const sendRequest = () => {
    const token = typeof localStorage !== 'undefined' ? (localStorage.getItem('slp-access-token') || '') : ''
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      Accept: 'audio/mpeg, audio/*',
    }
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
    return fetch('/api/tts/synthesize', {
      method: 'POST',
      signal: timeoutController.signal,
      headers,
      body: payload,
    })
  }

  try {
    let response = await sendRequest()
    if (response.status === 401 && typeof localStorage !== 'undefined' && localStorage.getItem('slp-refresh-token')) {
      await refreshAccessToken()
      response = await sendRequest()
    }
    if (!response.ok) {
      const detail = await response.json().catch(() => ({}))
      throw new Error(detail?.message || detail?.detail || `TTS 请求失败 (${response.status})`)
    }
    const contentType = (response.headers.get('content-type') || '').toLowerCase()
    if (contentType && !contentType.includes('audio/') && !contentType.includes('application/octet-stream')) {
      throw new Error(`无效的音频响应类型: ${contentType}`)
    }
    const buffer = await response.arrayBuffer()
    if (!buffer || buffer.byteLength === 0) {
      throw new Error('TTS 返回空音频数据')
    }
    return buffer
  } finally {
    globalThis.clearTimeout(timer)
    options.signal?.removeEventListener('abort', forwardAbort)
  }
}
