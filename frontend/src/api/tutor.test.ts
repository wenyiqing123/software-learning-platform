import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  fetchRunCheckpoints,
  renameSession,
  resumeAgentRunStream,
  steerAgentRun,
  streamAsk,
  tutorHint,
} from './tutor'

const http = vi.hoisted(() => ({ patch: vi.fn(), post: vi.fn(), get: vi.fn() }))
const refreshAccessTokenMock = vi.hoisted(() => vi.fn())
vi.mock('./http', () => ({ api: http, refreshAccessToken: refreshAccessTokenMock }))

function sseResponse(events: string[], status = 200, headers?: Record<string, string>) {
  const encoder = new TextEncoder()
  const stream = new ReadableStream({
    start(controller) {
      controller.enqueue(encoder.encode(events.join('')))
      controller.close()
    },
  })
  return new Response(stream, {
    status,
    headers: { 'Content-Type': 'text/event-stream', ...(headers || {}) },
  })
}

describe('tutor API', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.setItem('slp-access-token', 'token-123')
  })

  it('renames a tutor session through the owned session endpoint', async () => {
    http.patch.mockResolvedValue({ data: { id: 7, title: '数据流图复习' } })

    await expect(renameSession(7, '数据流图复习')).resolves.toEqual({ id: 7, title: '数据流图复习' })
    expect(http.patch).toHaveBeenCalledWith('/tutor/sessions/7', { title: '数据流图复习' })
  })

  it('forwards optional explicit entities when calling tutorHint', async () => {
    http.post.mockResolvedValue({ data: { level: 1, content: '提示' } })

    await tutorHint('如何命名？', 1, [], [], ['加工'])
    expect(http.post).toHaveBeenCalledWith('/ai/tutor/hint', {
      question: '如何命名？',
      level: 1,
      historyMessages: [],
      historyEntities: [],
      entities: ['加工'],
    }, { timeout: 90_000 })
  })

  it('calls steerAgentRun with action field and fetchRunCheckpoints on owned endpoints', async () => {
    http.post.mockResolvedValue({
      data: {
        runId: 'run_abc123',
        steerSeq: 1,
        action: 'APPEND',
        accepted: true,
        appliedImmediately: false,
        message: '已收到补充要求（序号 #1）',
        timestamp: '2026-12-18T10:00:00Z',
      },
    })
    http.get.mockResolvedValue({
      data: {
        runId: 'run_abc123',
        sessionId: '5',
        currentState: 'PAUSED_FOR_STEER',
        stopReason: 'USER_STEER_ABORT',
        resumable: true,
        checkpoints: [
          {
            stepIndex: 1,
            loopState: 'OBSERVING',
            summary: '已完成图谱证据检索',
            tokenEstimate: 320,
            durationMs: 140,
            hasAgentStateSnapshot: true,
            timestamp: '2026-12-18T10:00:00Z',
          },
        ],
      },
    })

    const receipt = await steerAgentRun('run_abc123', { action: 'APPEND', instruction: '用表格对比' })
    expect(http.post).toHaveBeenCalledWith('/ai/runs/run_abc123/steer', {
      action: 'APPEND',
      instruction: '用表格对比',
    })
    expect(receipt.steerSeq).toBe(1)

    const ckpts = await fetchRunCheckpoints('run_abc123')
    expect(http.get).toHaveBeenCalledWith('/ai/runs/run_abc123/checkpoints')
    expect(ckpts.resumable).toBe(true)
    expect(ckpts.checkpoints).toHaveLength(1)
  })

  it('streams resumeAgentRunStream events, refreshes 401 once, and surfaces 429 Retry-After / 409 conflicts clearly', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({ message: 'expired' }), { status: 401 }))
      .mockResolvedValueOnce(sseResponse([
        'event: status\ndata: {"stage":"generating","resumingRunId":"run_abc123"}\n\n',
        'event: loop_state\ndata: {"runId":"run_abc123","stepIndex":2,"fromState":"PAUSED_FOR_STEER","toState":"CONVERGED","stopReason":"FINAL_ANSWER","checkpointSaved":false}\n\n',
        'event: delta\ndata: {"content":"已补充表格对比"}\n\n',
        'event: done\ndata: {"answer":"已补充表格对比","runId":"run_abc123","finalLoopState":"CONVERGED","stopReason":"FINAL_ANSWER","resumable":false,"triples":[]}\n\n',
      ]))
    vi.stubGlobal('fetch', fetchMock)

    const received: string[] = []
    const done = await resumeAgentRunStream(
      'run_abc123',
      { fromStepIndex: 1, extraInstruction: '补充表格对比' },
      (name) => received.push(name),
    )
    expect(refreshAccessTokenMock).toHaveBeenCalledTimes(1)
    expect(received).toEqual(['status', 'loop_state', 'delta', 'done'])
    expect(done.finalLoopState).toBe('CONVERGED')

    // 429 限流读取 Retry-After 头并透传到 streamAsk / resumeAgentRunStream 错误文本
    fetchMock.mockResolvedValueOnce(new Response(
      JSON.stringify({ code: 'BULKHEAD_SATURATED_INTERACTIVE_QA', message: '交互问答并发队列繁忙' }),
      { status: 429, headers: { 'Retry-After': '4' } },
    ))
    await expect(
      streamAsk('测试问题', 'RANKED', () => {}),
    ).rejects.toThrow('交互问答并发队列繁忙（建议 4 秒后重试）')

    fetchMock.mockResolvedValueOnce(new Response(
      JSON.stringify({ code: 'RUN_RESUME_CONFLICT', message: '该运行任务已在恢复中' }),
      { status: 409 },
    ))
    await expect(
      resumeAgentRunStream('run_abc123', undefined, () => {}),
    ).rejects.toThrow('该运行任务已在恢复中')

    vi.unstubAllGlobals()
  })
})
