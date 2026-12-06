import { refreshAccessToken } from './http'

export type TutorAttachmentCategory = 'word' | 'pdf' | 'ppt' | 'excel' | 'text' | 'code' | 'image'

export interface TutorUploadedAttachment {
  id: string
  name: string
  extension: string
  category: TutorAttachmentCategory
  mimeType: string
  sizeBytes: number
  charCount: number
  truncated: boolean
  summaryHint: string
  extractedText: string
  imageDataUrl?: string | null
  status?: 'parsing' | 'ready' | 'error'
  error?: string
  previewUrl?: string
}

export async function parseTutorFiles(files: File[]): Promise<TutorUploadedAttachment[]> {
  if (!files.length) return []

  const sendRequest = () => {
    const formData = new FormData()
    for (const file of files) {
      formData.append('files', file, file.name)
    }
    const token = typeof localStorage !== 'undefined' ? (localStorage.getItem('slp-access-token') || '') : ''
    const headers: Record<string, string> = {}
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
    return fetch('/api/files/parse', {
      method: 'POST',
      headers,
      body: formData,
    })
  }

  let response = await sendRequest()
  if (response.status === 401 && typeof localStorage !== 'undefined' && localStorage.getItem('slp-refresh-token')) {
    await refreshAccessToken()
    response = await sendRequest()
  }

  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    throw new Error(payload?.detail || payload?.message || `文件解析失败 (${response.status})`)
  }
  return Array.isArray(payload?.files) ? payload.files : []
}
