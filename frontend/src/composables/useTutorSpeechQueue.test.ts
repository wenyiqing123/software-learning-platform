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

  it('enables autoSpeak with default cloned voice custom-audio-clone and migrates legacy default prefs', () => {
    const first = createSpeechHarness()
    expect(first.queue.autoSpeak.value).toBe(true)
    expect(first.queue.voice.value).toBe('custom-audio-clone')
    expect(first.queue.rate.value).toBe(1.0)

    first.queue.toggleAutoSpeak()
    first.queue.setRate(1.15)
    first.queue.setVoice('zh-CN-YunxiNeural')
    first.stopScope()

    const second = createSpeechHarness()
    expect(second.queue.autoSpeak.value).toBe(false)
    expect(second.queue.rate.value).toBe(1.15)
    expect(second.queue.voice.value).toBe('zh-CN-YunxiNeural')
    second.stopScope()

    // 老版本默认 zh-CN-XiaoxiaoNeural 缓存（无 voiceVersion）应自动迁移到新默认音色并保留语速
    localStorage.setItem(
      'slp-tutor-speech-prefs',
      JSON.stringify({ autoSpeak: true, rate: 1.15, voice: 'zh-CN-XiaoxiaoNeural' }),
    )
    const migrated = createSpeechHarness()
    expect(migrated.queue.voice.value).toBe('custom-audio-clone')
    expect(migrated.queue.rate.value).toBe(1.15)
    expect(JSON.parse(localStorage.getItem('slp-tutor-speech-prefs') || '{}')).toMatchObject({
      voice: 'custom-audio-clone',
      voiceVersion: 2,
    })
    migrated.stopScope()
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
})
