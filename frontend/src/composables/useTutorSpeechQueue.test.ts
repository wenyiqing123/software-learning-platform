import { effectScope } from 'vue'
import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useTutorSpeechQueue } from './useTutorSpeechQueue'

const synthesizeSpeechMock = vi.hoisted(() => vi.fn())

vi.mock('../api/tts', () => ({
  synthesizeSpeech: synthesizeSpeechMock,
}))

function createSpeechHarness() {
  const scope = effectScope()
  const queue = scope.run(() => useTutorSpeechQueue())!
  return { queue, stopScope: () => scope.stop() }
}

describe('useTutorSpeechQueue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.removeItem('slp-tutor-speech-prefs')
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: undefined,
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    Object.defineProperty(window, 'AudioContext', {
      configurable: true,
      writable: true,
      value: undefined,
    })
  })

  it('locks voice strictly to custom-audio-clone, removes setVoice, and force-migrates legacy prefs', () => {
    const first = createSpeechHarness()
    expect(first.queue.autoSpeak.value).toBe(true)
    expect(first.queue.voice.value).toBe('custom-audio-clone')
    expect(first.queue.rate.value).toBe(1.0)
    expect((first.queue as Record<string, unknown>).setVoice).toBeUndefined()

    first.queue.toggleAutoSpeak()
    first.queue.setRate(1.15)
    first.stopScope()

    const second = createSpeechHarness()
    expect(second.queue.autoSpeak.value).toBe(false)
    expect(second.queue.rate.value).toBe(1.15)
    expect(second.queue.voice.value).toBe('custom-audio-clone')
    second.stopScope()

    // 历史版本里无论保存过什么其他音色，都必须强制锁定并迁回专属克隆音色
    for (const legacyVoice of ['zh-CN-XiaoxiaoNeural', 'zh-CN-YunxiNeural', 'zh-CN-XiaoyiNeural']) {
      localStorage.setItem(
        'slp-tutor-speech-prefs',
        JSON.stringify({ autoSpeak: true, rate: 1.15, voice: legacyVoice, voiceVersion: 2 }),
      )
      const migrated = createSpeechHarness()
      expect(migrated.queue.voice.value).toBe('custom-audio-clone')
      expect(migrated.queue.rate.value).toBe(1.15)
      expect(JSON.parse(localStorage.getItem('slp-tutor-speech-prefs') || '{}')).toMatchObject({
        voice: 'custom-audio-clone',
        voiceVersion: 3,
      })
      migrated.stopScope()
    }
  })

  it('splits SSE stream sentences, prefetches N+1 sentence, and supports aborting mid-flight', async () => {
    let resolveFirst!: (buf: ArrayBuffer) => void
    const abortedSignals: boolean[] = []

    synthesizeSpeechMock.mockImplementation(({ signal }: { signal?: AbortSignal }) => {
      return new Promise<ArrayBuffer>((resolve, reject) => {
        if (!resolveFirst) {
          resolveFirst = resolve
          signal?.addEventListener('abort', () => {
            abortedSignals.push(true)
            reject(new DOMException('Aborted', 'AbortError'))
          })
          return
        }
        signal?.addEventListener('abort', () => {
          abortedSignals.push(true)
          reject(new DOMException('Aborted', 'AbortError'))
        })
      })
    })

    const { queue, stopScope } = createSpeechHarness()
    queue.beginStreamSession('__stream__')
    queue.pushStreamDelta('第一句说明软件工程的目标。第二句介绍需求分析的产物。')
    queue.finishStreamSession()

    // 流水线窗口应同时请求第 1 句与预取第 2 句
    expect(synthesizeSpeechMock).toHaveBeenCalledTimes(2)
    expect(synthesizeSpeechMock.mock.calls[0][0].text).toBe('第一句说明软件工程的目标。')
    expect(synthesizeSpeechMock.mock.calls[1][0].text).toBe('第二句介绍需求分析的产物。')
    expect(queue.isSpeaking.value).toBe(true)

    // 打断停止应立即终止在途请求并复位状态
    queue.stop()
    expect(queue.isSpeaking.value).toBe(false)
    expect(abortedSignals.length).toBeGreaterThanOrEqual(2)
    stopScope()
  })

  it('does not fetch TTS during stream when autoSpeak is toggled off, yet allows manual message playback', async () => {
    synthesizeSpeechMock.mockRejectedValue(new Error('network offline'))
    const { queue, stopScope } = createSpeechHarness()
    queue.setAutoSpeak(false)

    queue.beginStreamSession('__stream__')
    queue.pushStreamDelta('这是一段自动播报会被跳过的文字。')
    queue.finishStreamSession()
    expect(synthesizeSpeechMock).not.toHaveBeenCalled()

    // 降级到 Web Speech API（mock utterance）验证中文音色选择与降级播报
    const speakSpy = vi.fn((utt: { onstart?: () => void; onend?: () => void }) => {
      utt.onstart?.()
      utt.onend?.()
    })
    const cancelSpy = vi.fn()
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: {
        getVoices: () => [{ lang: 'en-US' }, { lang: 'zh-CN', name: 'Xiaoxiao' }],
        speak: speakSpy,
        cancel: cancelSpy,
      },
    })
    ;(globalThis as unknown as { SpeechSynthesisUtterance?: unknown }).SpeechSynthesisUtterance = class {
      text: string
      lang = ''
      rate = 1
      voice: unknown = null
      onstart?: () => void
      onend?: () => void
      onerror?: () => void
      constructor(text: string) {
        this.text = text
      }
    }

    queue.speakMessage('msg-1', '请点击朗读这句话。')
    await flushPromises()

    expect(synthesizeSpeechMock).toHaveBeenCalledTimes(1)
    expect(speakSpy).toHaveBeenCalledTimes(1)
    stopScope()
  })

  it('synchronizes streaming text display with AudioBuffer playback progress and releases immediately when muted', async () => {
    let ctxTime = 0
    let activeSource: { onended?: (() => void) | null } | null = null
    const rafState = { cb: null as FrameRequestCallback | null }
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      rafState.cb = cb
      return 1
    })
    vi.stubGlobal('cancelAnimationFrame', vi.fn())

    class FakeAudioContext {
      state: 'running' | 'suspended' | 'closed' = 'running'
      sampleRate = 22050
      destination = {}
      get currentTime() {
        return ctxTime
      }
      resume = vi.fn().mockResolvedValue(undefined)
      close = vi.fn().mockResolvedValue(undefined)
      createAnalyser() {
        return {
          fftSize: 512,
          frequencyBinCount: 256,
          smoothingTimeConstant: 0.45,
          connect: vi.fn(),
          getByteTimeDomainData: (arr: Uint8Array) => arr.fill(160),
          getByteFrequencyData: (arr: Uint8Array) => arr.fill(90),
        }
      }
      decodeAudioData = vi.fn().mockResolvedValue({ duration: 2.0 })
      createBufferSource() {
        const src = {
          buffer: null as unknown,
          onended: null as (() => void) | null,
          connect: vi.fn(),
          start: vi.fn(() => {
            activeSource = src
          }),
          stop: vi.fn(),
          disconnect: vi.fn(),
        }
        return src
      }
    }
    Object.defineProperty(window, 'AudioContext', {
      configurable: true,
      writable: true,
      value: FakeAudioContext,
    })

    let resolveFirstTts!: (buf: ArrayBuffer) => void
    synthesizeSpeechMock.mockImplementationOnce(
      () => new Promise<ArrayBuffer>((resolve) => {
        resolveFirstTts = resolve
      }),
    )
    synthesizeSpeechMock.mockImplementation(() => new Promise<ArrayBuffer>(() => {}))

    const { queue, stopScope } = createSpeechHarness()
    queue.beginStreamSession('__stream__')
    queue.pushStreamDelta('先来看软件工程的需求规格，包括功能需求与非功能需求。')

    expect(queue.isSyncingText.value).toBe(true)
    expect(queue.isWaitingForFirstAudio.value).toBe(true)
    expect(queue.syncedText.value).toBe('')

    // 首句音频到来并开始播放后，停止等待并随进度同步展现文字
    resolveFirstTts(new ArrayBuffer(16))
    await flushPromises()
    expect(queue.isWaitingForFirstAudio.value).toBe(false)

    ctxTime = 1.0 // duration=2.0 -> progress=0.5
    rafState.cb?.(16)
    expect(queue.syncedText.value.length).toBeGreaterThan(0)
    expect(queue.syncedText.value.length).toBeLessThan('先来看软件工程的需求规格，'.length)

    // 流式结束并保存为 id:9-0 卡片时，无缝交接同步状态
    queue.finishStreamSession()
    queue.transferStreamToMessage('id:9-0')
    expect(queue.syncedMessageKey.value).toBe('id:9-0')
    expect(queue.activeMessageKey.value).toBe('id:9-0')

    // 若用户点击关闭声音，应立即停播并关闭同步门控以展示完整全文
    queue.setAutoSpeak(false)
    expect(queue.isSyncingText.value).toBe(false)
    expect(queue.isSpeaking.value).toBe(false)
    expect(activeSource).not.toBeNull()

    vi.unstubAllGlobals()
    stopScope()
  })

  it('never switches to OS speechSynthesis mid-answer after cloned voice playback has started', async () => {
    const speakSpy = vi.fn()
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: { getVoices: () => [{ lang: 'zh-CN', name: 'Other' }], speak: speakSpy, cancel: vi.fn() },
    })
    ;(globalThis as unknown as { SpeechSynthesisUtterance?: unknown }).SpeechSynthesisUtterance = class {
      constructor(public text: string) {}
    }

    let activeSource: { onended?: (() => void) | null } | null = null
    class FakeAudioContext {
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
          getByteTimeDomainData: (arr: Uint8Array) => arr.fill(128),
          getByteFrequencyData: (arr: Uint8Array) => arr.fill(0),
        }
      }
      decodeAudioData = vi.fn().mockResolvedValue({ duration: 0.5 })
      createBufferSource() {
        const src = { buffer: null as unknown, onended: null as (() => void) | null, connect: vi.fn(), start: vi.fn(() => { activeSource = src }), stop: vi.fn(), disconnect: vi.fn() }
        return src
      }
    }
    Object.defineProperty(window, 'AudioContext', { configurable: true, writable: true, value: FakeAudioContext })

    synthesizeSpeechMock
      .mockResolvedValueOnce(new ArrayBuffer(16))
      .mockRejectedValueOnce(new Error('temporary glitch'))

    const { queue, stopScope } = createSpeechHarness()
    queue.beginStreamSession('__stream__')
    queue.pushStreamDelta('第一句用克隆音色正常播放。第二句就算异常也不能切换音色。')
    queue.finishStreamSession()
    await flushPromises()

    // 结束第 1 句，触发第 2 句（第 2 句失败但因同轮已使用克隆音色，严禁调用 speechSynthesis 变声）
    const playedSource = activeSource as { onended?: (() => void) | null } | null
    playedSource?.onended?.()
    await flushPromises()
    expect(speakSpy).not.toHaveBeenCalled()

    stopScope()
  })

  it('falls back to web speech when audio decode fails before playback starts, trips circuit breaker on TimeoutError, and guards stuck speechSynthesis with watchdog', async () => {
    vi.useFakeTimers()
    const speakSpy = vi.fn((utt: { onstart?: () => void; onend?: () => void }) => {
      utt.onstart?.()
      // 刻意不调用 onend，验证 watchdog 能安全解锁卡死的语音播放
    })
    const cancelSpy = vi.fn()
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: { getVoices: () => [{ lang: 'zh-CN', name: 'Xiaoxiao' }], speak: speakSpy, cancel: cancelSpy },
    })
    ;(globalThis as unknown as { SpeechSynthesisUtterance?: unknown }).SpeechSynthesisUtterance = class {
      constructor(public text: string) {}
    }

    class BrokenDecodeAudioContext {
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
      decodeAudioData = vi.fn().mockRejectedValue(new Error('corrupt mp3'))
    }
    Object.defineProperty(window, 'AudioContext', { configurable: true, writable: true, value: BrokenDecodeAudioContext })

    // 2 次连续 TimeoutError 后应触发熔断：第 3 句不再发起后端请求
    synthesizeSpeechMock
      .mockResolvedValueOnce(new ArrayBuffer(12))
      .mockRejectedValueOnce(new DOMException('TTS request timed out', 'TimeoutError'))
      .mockRejectedValueOnce(new DOMException('TTS request timed out', 'TimeoutError'))

    const { queue, stopScope } = createSpeechHarness()
    queue.speakMessage('msg-decode-fail', '第一句解码失败降级播。')
    await flushPromises()

    expect(speakSpy).toHaveBeenCalledTimes(1)
    expect(queue.speechFallbackNotice.value).toContain('标准')
    expect(queue.isSpeaking.value).toBe(true)

    // 推进 watchdog 超时，强制解锁卡住的 speechSynthesis
    await vi.advanceTimersByTimeAsync(15000)
    await flushPromises()
    expect(cancelSpy).toHaveBeenCalled()
    expect(queue.isSpeaking.value).toBe(false)

    // 再次请求：连续两次 TimeoutError 应计入 consecutiveTtsFailures>=2 触发熔断，第 3 句直走降级
    synthesizeSpeechMock.mockClear()
    queue.beginStreamSession('__timeout__')
    queue.pushStreamDelta('超时第一句结束。超时第二句结束。第三句应当熔断跳过网络。')
    queue.finishStreamSession()
    await flushPromises()
    for (let step = 0; step < 4; step++) {
      await vi.advanceTimersByTimeAsync(15000)
      await flushPromises()
    }

    expect(synthesizeSpeechMock).toHaveBeenCalledTimes(2)
    stopScope()
  })
})
