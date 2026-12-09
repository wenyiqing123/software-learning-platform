import { api } from './http'
import type { RecommendationItem } from './types'

export const recommendations = (): Promise<RecommendationItem[]> => api.get<RecommendationItem[]>('/recommendations').then((r) => r.data)
