import { api } from './http'
import type { CheckinActionResult, CheckinSummary } from './types'

/**
 * 获取指定月份的每日签到摘要、近 7 日进度及学习徽章墙数据。
 */
export const checkinSummary = (month?: string) =>
  api.get<CheckinSummary>('/checkin/summary', { params: month ? { month } : undefined }).then((r) => r.data)

/**
 * 执行今日主动签到（服务端按日幂等，无补签接口）。
 */
export const checkinToday = () =>
  api.post<CheckinActionResult>('/checkin/today').then((r) => r.data)
