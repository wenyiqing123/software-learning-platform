import { api, dedupGet } from './http'
import type { AiDependencySummary, SystemStatus } from '../domain/systemStatus'
import type { FullTextSearchResponse, ReindexResult, SearchIndexStatus } from './types'

export const dependencies = () => api.get<AiDependencySummary>('/ai/dependencies').then((r) => r.data)
export const systemStatus = () => dedupGet('GET:/system/status', () => api.get<SystemStatus>('/system/status').then((r) => r.data))
export const matrixHealth = () => api.get<{ status: string; qwenMatrixEnabled: boolean; qwenMatrixConfigured: boolean; qwenMatrixBaseModel?: string; qwenMatrixAdapterModel?: string }>('/ai/matrix-health').then((r) => r.data)
export const fullTextSearch = (q: string, type?: string, limit = 8) =>
  api.get<FullTextSearchResponse>('/search/fulltext', { params: { q, ...(type ? { type } : {}), limit } }).then((r) => r.data)
export const adminSearchStatus = () => api.get<SearchIndexStatus>('/admin/search/status').then((r) => r.data)
export const adminSearchReindex = () => api.post<ReindexResult>('/admin/search/reindex').then((r) => r.data)
