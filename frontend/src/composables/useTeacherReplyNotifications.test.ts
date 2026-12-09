import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import {
  resetTeacherReplyNotifications,
  useTeacherReplyNotifications,
} from './useTeacherReplyNotifications'

const clientMocks = vi.hoisted(() => ({
  unresolvedUnreadCount: vi.fn(),
  refreshAccessToken: vi.fn(),
}))

vi.mock('../api/client', () => ({
  learningApi: {
    unresolvedUnreadCount: clientMocks.unresolvedUnreadCount,
  },
  refreshAccessToken: clientMocks.refreshAccessToken,
}))

describe('useTeacherReplyNotifications', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.setItem('slp-access-token', 'student-jwt')
    clientMocks.unresolvedUnreadCount.mockResolvedValue({ unreadCount: 1 })
    clientMocks.refreshAccessToken.mockResolvedValue(undefined)
  })

  afterEach(() => {
    resetTeacherReplyNotifications()
    localStorage.removeItem('slp-access-token')
    vi.unstubAllGlobals()
  })

  it('syncs unread count and handles connected + teacher-reply SSE events', async () => {
    const encoder = new TextEncoder()
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode('event: connected\ndata: {"unreadCount":2}\n\n'))
        controller.enqueue(
          encoder.encode(
            'event: teacher-reply\ndata: {"questionId":19,"questionSummary":"什么是黑盒测试等价类？","teacherReply":"可按有效与无效等价类划分。","teacherName":"张老师","repliedAt":"2026-11-28T01:00:00Z","unreadCount":3}\n\n',
          ),
        )
        controller.close()
      },
    })

    const fetchMock = vi.fn().mockResolvedValue(
      new Response(stream, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream' },
      }),
    )
    vi.stubGlobal('fetch', fetchMock)

    const notifications = useTeacherReplyNotifications()
    notifications.start()
    await flushPromises()
    await new Promise(resolve => setTimeout(resolve, 20))
    await flushPromises()

    expect(clientMocks.unresolvedUnreadCount).toHaveBeenCalledTimes(1)
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/tutor/unresolved-questions/stream',
      expect.objectContaining({ method: 'GET' }),
    )
    expect(notifications.unreadCount.value).toBe(3)
    expect(notifications.latestToast.value?.questionId).toBe(19)
    expect(notifications.latestToast.value?.teacherName).toBe('张老师')
    expect(notifications.lastReplyEvent.value?.teacherReply).toContain('等价类')

    notifications.decrementUnread()
    expect(notifications.unreadCount.value).toBe(2)

    notifications.dismissToast()
    expect(notifications.latestToast.value).toBeNull()
  })

  it('ignores stream open errors gracefully without throwing', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('Network down')))
    const notifications = useTeacherReplyNotifications()
    notifications.start()
    await flushPromises()

    expect(notifications.unreadCount.value).toBe(1)
    expect(notifications.latestToast.value).toBeNull()
    notifications.stop()
  })

  it('stops reconnect loop on 403 or failed token refresh and resets state on logout', async () => {
    vi.useFakeTimers()
    try {
      const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 403 }))
      vi.stubGlobal('fetch', fetchMock)
      const notifications = useTeacherReplyNotifications()
      notifications.setUnreadCount(4)
      notifications.start()
      await flushPromises()

      expect(fetchMock).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(10000)
      expect(fetchMock).toHaveBeenCalledTimes(1)

      notifications.setUnreadCount(3)
      localStorage.removeItem('slp-access-token')
      window.dispatchEvent(new Event('session:changed'))
      expect(notifications.unreadCount.value).toBe(0)
      expect(notifications.latestToast.value).toBeNull()

      notifications.reset()
      expect(notifications.unreadCount.value).toBe(0)
    } finally {
      vi.useRealTimers()
    }
  })
})
