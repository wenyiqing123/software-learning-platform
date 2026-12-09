import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import { useAudioLipSync } from './useAudioLipSync'

describe('useAudioLipSync', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
    Object.defineProperty(window, 'AudioContext', {
      configurable: true,
      writable: true,
      value: undefined,
    })
  })

  it('times out suspended AudioContext.resume so autoplay restrictions never lock the queue', async () => {
    class SuspendedAudioContext {
      state: 'running' | 'suspended' | 'closed' = 'suspended'
      sampleRate = 22050
      destination = {}
      currentTime = 0
      resume = vi.fn(() => new Promise<void>(() => {}))
      close = vi.fn().mockResolvedValue(undefined)
      createAnalyser() {
        return {
          fftSize: 512,
          frequencyBinCount: 256,
          smoothingTimeConstant: 0.45,
          connect: vi.fn(),
          getByteTimeDomainData: vi.fn(),
          getByteFrequencyData: vi.fn(),
        }
      }
      decodeAudioData = vi.fn()
      createBufferSource = vi.fn()
    }
    Object.defineProperty(window, 'AudioContext', {
      configurable: true,
      writable: true,
      value: SuspendedAudioContext,
    })

    const lipSync = useAudioLipSync()
    const playPromise = lipSync.playAudioBuffer(new ArrayBuffer(8)).catch(err => err)

    await vi.advanceTimersByTimeAsync(2000)
    await flushPromises()
    const error = await playPromise

    expect(error).toBeInstanceOf(DOMException)
    expect((error as DOMException).name).toBe('TimeoutError')
    lipSync.dispose()
  })

  it('settles playAudioBuffer immediately on stop() without triggering onEnded and drops stale decode results', async () => {
    let resolveFirstDecode!: (buf: { duration: number }) => void
    const firstDecodePending = new Promise<{ duration: number }>((resolve) => {
      resolveFirstDecode = resolve
    })
    let callCount = 0
    const createdSources: Array<{ onended: (() => void) | null; start: ReturnType<typeof vi.fn>; stop: ReturnType<typeof vi.fn> }> = []

    class ResolvingAudioContext {
      state: 'running' | 'suspended' | 'closed' = 'running'
      sampleRate = 22050
      destination = {}
      currentTime = 0
      resume = vi.fn().mockResolvedValue(undefined)
      close = vi.fn().mockResolvedValue(undefined)
      createAnalyser() {
        return {
          fftSize: 512,
          frequencyBinCount: 256,
          smoothingTimeConstant: 0.45,
          connect: vi.fn(),
          getByteTimeDomainData: vi.fn(),
          getByteFrequencyData: vi.fn(),
        }
      }
      decodeAudioData = vi.fn(() => {
        callCount += 1
        return callCount === 1 ? firstDecodePending : Promise.resolve({ duration: 0.5 })
      })
      createBufferSource() {
        const src = {
          buffer: null as unknown,
          onended: null as (() => void) | null,
          connect: vi.fn(),
          start: vi.fn(),
          stop: vi.fn(),
          disconnect: vi.fn(),
        }
        createdSources.push(src)
        return src
      }
    }
    Object.defineProperty(window, 'AudioContext', {
      configurable: true,
      writable: true,
      value: ResolvingAudioContext,
    })

    const lipSync = useAudioLipSync()
    const onStartFirst = vi.fn()
    const firstPlay = lipSync.playAudioBuffer(new ArrayBuffer(8), { onStart: onStartFirst })

    // 解码尚未完成即 stop()，旧解码迟到返回时不应起播
    lipSync.stop()
    resolveFirstDecode({ duration: 1.0 })
    await firstPlay
    expect(onStartFirst).not.toHaveBeenCalled()
    expect(createdSources).toHaveLength(0)

    // 正常播放期间调用 stop()，playAudioBuffer 必须立刻 settle 且不触发 onEnded
    const onEndedSecond = vi.fn()
    let secondSettled = false
    const secondPlay = lipSync.playAudioBuffer(new ArrayBuffer(8), { onEnded: onEndedSecond }).then(() => {
      secondSettled = true
    })
    await flushPromises()
    expect(createdSources).toHaveLength(1)
    expect(secondSettled).toBe(false)

    lipSync.stop()
    await secondPlay
    expect(secondSettled).toBe(true)
    expect(onEndedSecond).not.toHaveBeenCalled()
    lipSync.dispose()
  })
})
