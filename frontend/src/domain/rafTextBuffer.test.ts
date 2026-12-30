import { describe, expect, it, vi } from 'vitest'
import { createRafTextBuffer } from './rafTextBuffer'

describe('createRafTextBuffer', () => {
  it('flushes the first chunk synchronously and batches subsequent rapid chunks to the next frame', () => {
    let time = 100
    let nextId = 1
    const frames = new Map<number, () => void>()
    const flushed: string[] = []

    const buffer = createRafTextBuffer(
      (chunk) => flushed.push(chunk),
      {
        minIntervalMs: 24,
        now: () => time,
        scheduleFrame: (cb) => {
          const id = nextId++
          frames.set(id, cb)
          return id
        },
        cancelFrame: (id) => {
          frames.delete(id)
        },
      },
    )

    buffer.push('首')
    expect(flushed).toEqual(['首'])
    expect(frames.size).toBe(0)

    time = 108
    buffer.push('字')
    buffer.push('之')
    buffer.push('后')
    expect(flushed).toEqual(['首'])
    expect(frames.size).toBe(1)

    const [[frameId, cb]] = [...frames.entries()]
    frames.delete(frameId)
    time = 124
    cb()
    expect(flushed).toEqual(['首', '字之后'])

    // 超过 minIntervalMs 后再次推送立即同步刷新
    time = 160
    buffer.push('！')
    expect(flushed).toEqual(['首', '字之后', '！'])
  })

  it('commits pending chunks immediately on flush and cancels scheduled frames on reset', () => {
    let time = 0
    const cancelFrame = vi.fn()
    const flushed: string[] = []
    const frames: Array<() => void> = []

    const buffer = createRafTextBuffer(
      (chunk) => flushed.push(chunk),
      {
        minIntervalMs: 24,
        now: () => time,
        scheduleFrame: (cb) => {
          frames.push(cb)
          return frames.length
        },
        cancelFrame,
      },
    )

    buffer.push('A')
    time = 5
    buffer.push('B')
    buffer.push('C')
    expect(flushed).toEqual(['A'])

    buffer.flush()
    expect(flushed).toEqual(['A', 'BC'])
    expect(cancelFrame).toHaveBeenCalledTimes(1)

    time = 10
    buffer.push('D')
    buffer.reset()
    expect(cancelFrame).toHaveBeenCalledTimes(2)
    buffer.flush()
    expect(flushed).toEqual(['A', 'BC'])
  })
})
