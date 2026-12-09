import { onScopeDispose, ref, shallowReadonly } from 'vue'
import { synthesizeSpeech } from '../api/tts'
import {
  createSpeechSentenceSplitter,
  sliceMarkdownSafely,
  type SpeechSegment,
} from '../domain/sanitizeTextForSpeech'
import { useAudioLipSync } from './useAudioLipSync'

export type SpeechRateOption = 0.9 | 1.0 | 1.15 | 1.25

export const LOCKED_CLONE_VOICE_ID = 'custom-audio-clone'
export const LOCKED_CLONE_VOICE_LABEL = '专属克隆音色（与参考音频一致）'

export interface SpeechVoiceOption {
  id: string
  label: string
}

export const SPEECH_RATE_OPTIONS: readonly SpeechRateOption[] = [0.9, 1.0, 1.15, 1.25]

export const DEFAULT_SPEECH_VOICES: readonly SpeechVoiceOption[] = [
  { id: LOCKED_CLONE_VOICE_ID, label: LOCKED_CLONE_VOICE_LABEL },
]

const SPEECH_PREFS_STORAGE_KEY = 'slp-tutor-speech-prefs'
const SPEECH_VOICE_VERSION = 3
const DEFAULT_VOICE_ID = LOCKED_CLONE_VOICE_ID
const PREFETCH_AHEAD = 2
const FIRST_AUDIO_SYNC_TIMEOUT_MS = 22000

function supportsWebAudio(): boolean {
  if (typeof window === 'undefined') return false
  const win = window as unknown as {
    AudioContext?: unknown
    webkitAudioContext?: unknown
  }
  return Boolean(win.AudioContext || win.webkitAudioContext)
}

interface PersistedSpeechPrefs {
  autoSpeak: boolean
  rate: SpeechRateOption
  voice: string
  voiceVersion?: number
}

function normalizeRateOption(value: unknown): SpeechRateOption {
  const num = Number(value)
  if (SPEECH_RATE_OPTIONS.includes(num as SpeechRateOption)) {
    return num as SpeechRateOption
  }
  return 1.0
}

function loadSpeechPrefs(): PersistedSpeechPrefs {
  const defaults: PersistedSpeechPrefs = {
    autoSpeak: true,
    rate: 1.0,
    voice: DEFAULT_VOICE_ID,
    voiceVersion: SPEECH_VOICE_VERSION,
  }
  if (typeof window === 'undefined') return defaults
  try {
    const raw = window.localStorage.getItem(SPEECH_PREFS_STORAGE_KEY)
    if (!raw) return defaults
    const parsed = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object') return defaults

    const savedVersion = Number(parsed.voiceVersion || 0)
    const rawVoice = typeof parsed.voice === 'string' ? parsed.voice.trim() : ''
    const needsForceReset = savedVersion < SPEECH_VOICE_VERSION || rawVoice !== LOCKED_CLONE_VOICE_ID

    const normalized: PersistedSpeechPrefs = {
      autoSpeak: typeof parsed.autoSpeak === 'boolean' ? parsed.autoSpeak : true,
      rate: normalizeRateOption(parsed.rate),
      voice: LOCKED_CLONE_VOICE_ID,
      voiceVersion: SPEECH_VOICE_VERSION,
    }
    if (needsForceReset) {
      persistSpeechPrefs(normalized)
    }
    return normalized
  } catch {
    return defaults
  }
}

function persistSpeechPrefs(prefs: PersistedSpeechPrefs) {
  if (typeof window === 'undefined') return
  try {
    window.localStorage.setItem(SPEECH_PREFS_STORAGE_KEY, JSON.stringify(prefs))
  } catch {
    // 忽略存储配额限制或隐私模式写入失败
  }
}

function pickZhSpeechSynthesisVoice(): SpeechSynthesisVoice | null {
  if (typeof window === 'undefined' || !window.speechSynthesis?.getVoices) return null
  try {
    const voices = window.speechSynthesis.getVoices() || []
    return (
      voices.find(v => /^zh[-_]cn/i.test(v.lang)) ||
      voices.find(v => /^zh/i.test(v.lang)) ||
      null
    )
  } catch {
    return null
  }
}

interface SpeechQueueTask {
  text: string
  raw: string
  gen: number
  voice: string
  rate: SpeechRateOption
  controller: AbortController | null
  audioPromise: Promise<ArrayBuffer | null> | null
}

/**
 * AI 助教流式语音播报队列与口型联动管理器：
 * - 支持 SSE delta 增量首句短切分并并行预取第 N+1~3 句消除句间卡顿；
 * - 实时依据 Web Audio 解码时长与播放进度推进文字显现，消除“字早出、声后响”；
 * - 后端 TTS 超时/故障/离线时自动释放全文并静默降级到浏览器原生 speechSynthesis；
 * - 严格按 generation 隔离并发状态，支持任意时刻打断与单条重播。
 */
export function useTutorSpeechQueue() {
  const initialPrefs = loadSpeechPrefs()
  const autoSpeak = ref(initialPrefs.autoSpeak)
  const rate = ref<SpeechRateOption>(initialPrefs.rate)
  const voice = ref<string>(initialPrefs.voice)

  const isSpeaking = ref(false)
  const activeMessageKey = ref('')
  const speechBackend = ref<'idle' | 'edge-tts' | 'web-speech'>('idle')
  const sentenceEndedTick = ref(0)
  const lastError = ref('')
  const speechFallbackNotice = ref('')

  // 音文进度同步状态（仅在启用自动朗读且支持 Web Audio 时激活门控）
  const isSyncingText = ref(false)
  const isWaitingForFirstAudio = ref(false)
  const syncedMessageKey = ref('')
  const syncedText = ref('')

  const lipSync = useAudioLipSync()
  const splitter = createSpeechSentenceSplitter({
    minLength: 10,
    maxLength: 78,
    firstChunkMaxLength: 22,
    firstChunkSoftBreak: true,
  })

  const queue: SpeechQueueTask[] = []
  let generation = 0
  let streamActive = false
  let streamEnqueuedAny = false
  let completedRaw = ''
  let draining = false
  let consecutiveTtsFailures = 0
  let usedClonedBackendInTurn = false
  let cancelActivePlaybackWait: (() => void) | null = null
  let firstAudioTimeoutTimer: ReturnType<typeof setTimeout> | null = null

  function clearFirstAudioTimeout() {
    if (firstAudioTimeoutTimer) {
      globalThis.clearTimeout(firstAudioTimeoutTimer)
      firstAudioTimeoutTimer = null
    }
  }

  function releaseSyncedText() {
    clearFirstAudioTimeout()
    isSyncingText.value = false
    isWaitingForFirstAudio.value = false
    syncedMessageKey.value = ''
    syncedText.value = ''
  }

  function armFirstAudioTimeout(expectedGen: number) {
    clearFirstAudioTimeout()
    firstAudioTimeoutTimer = globalThis.setTimeout(() => {
      if (generation === expectedGen && isWaitingForFirstAudio.value) {
        releaseSyncedText()
      }
    }, FIRST_AUDIO_SYNC_TIMEOUT_MS)
  }

  function savePrefs() {
    persistSpeechPrefs({
      autoSpeak: autoSpeak.value,
      rate: rate.value,
      voice: voice.value,
      voiceVersion: SPEECH_VOICE_VERSION,
    })
  }

  function startTaskPrefetch(task: SpeechQueueTask) {
    if (task.audioPromise) return
    if (task.gen !== generation || consecutiveTtsFailures >= 2) {
      task.audioPromise = Promise.resolve(null)
      return
    }
    const controller = new AbortController()
    task.controller = controller
    task.audioPromise = synthesizeSpeech({
      text: task.text,
      voice: task.voice,
      rate: task.rate,
      signal: controller.signal,
    })
      .then((buffer) => {
        if (task.gen === generation) {
          consecutiveTtsFailures = 0
        }
        return buffer
      })
      .catch((err) => {
        const errName = (err as { name?: string } | null)?.name
        const isTimeout = errName === 'TimeoutError'
        const isUserCancel =
          !isTimeout && (
            task.gen !== generation
            || controller.signal.aborted
            || errName === 'AbortError'
          )
        if (!isUserCancel && task.gen === generation) {
          consecutiveTtsFailures += 1
        }
        return null
      })
  }

  function schedulePrefetch() {
    const windowSize = Math.min(PREFETCH_AHEAD, queue.length)
    for (let i = 0; i < windowSize; i++) {
      startTaskPrefetch(queue[i])
    }
  }

  function playWithWebSpeech(text: string, taskGen: number, speechRate: SpeechRateOption): Promise<void> {
    if (taskGen !== generation) return Promise.resolve()
    if (
      typeof window === 'undefined' ||
      !window.speechSynthesis ||
      typeof SpeechSynthesisUtterance === 'undefined'
    ) {
      speechBackend.value = 'web-speech'
      lipSync.startFallbackEnvelope(speechRate)
      return new Promise<void>((resolve) => {
        const estimatedMs = Math.min(2400, Math.max(220, Math.round((text.length * 90) / speechRate)))
        const timer = globalThis.setTimeout(() => {
          lipSync.stopFallbackEnvelope()
          resolve()
        }, estimatedMs)
        cancelActivePlaybackWait = () => {
          globalThis.clearTimeout(timer)
          lipSync.stopFallbackEnvelope()
          resolve()
        }
      })
    }

    return new Promise<void>((resolve) => {
      let settled = false
      let watchdogTimer: ReturnType<typeof setTimeout> | null = null
      const cleanup = () => {
        if (settled) return
        settled = true
        if (watchdogTimer) {
          globalThis.clearTimeout(watchdogTimer)
          watchdogTimer = null
        }
        if (cancelActivePlaybackWait === cancelHandler) {
          cancelActivePlaybackWait = null
        }
        lipSync.stopFallbackEnvelope()
        resolve()
      }

      const cancelHandler = () => {
        try {
          window.speechSynthesis.cancel()
        } catch {
          // 忽略浏览器语音取消异常
        }
        cleanup()
      }
      cancelActivePlaybackWait = cancelHandler

      const watchdogMs = Math.min(30_000, Math.max(8_000, Math.round((text.length * 450) / speechRate) + 4_000))
      watchdogTimer = globalThis.setTimeout(() => {
        if (!settled) {
          cancelHandler()
        }
      }, watchdogMs)

      try {
        const utterance = new SpeechSynthesisUtterance(text)
        utterance.lang = 'zh-CN'
        utterance.rate = speechRate
        const zhVoice = pickZhSpeechSynthesisVoice()
        if (zhVoice) utterance.voice = zhVoice
        utterance.onstart = () => {
          if (taskGen !== generation) return
          speechBackend.value = 'web-speech'
          lipSync.startFallbackEnvelope(speechRate)
        }
        utterance.onend = cleanup
        utterance.onerror = cleanup

        speechBackend.value = 'web-speech'
        lipSync.startFallbackEnvelope(speechRate)
        window.speechSynthesis.speak(utterance)
      } catch (err) {
        lastError.value = err instanceof Error ? err.message : '浏览器语音合成不可用'
        cleanup()
      }
    })
  }

  async function playSingleTask(task: SpeechQueueTask) {
    if (task.gen !== generation) return
    startTaskPrefetch(task)
    schedulePrefetch()

    isSpeaking.value = true
    const audioBuffer = await task.audioPromise
    if (task.gen !== generation) return

    if (audioBuffer) {
      try {
        await new Promise<void>((resolve, reject) => {
          let settled = false
          const cancelWait = () => {
            if (settled) return
            settled = true
            lipSync.stop()
            resolve()
          }
          cancelActivePlaybackWait = cancelWait

          lipSync
            .playAudioBuffer(audioBuffer, {
              onStart: () => {
                if (task.gen === generation) {
                  usedClonedBackendInTurn = true
                  speechBackend.value = 'edge-tts'
                  speechFallbackNotice.value = ''
                  clearFirstAudioTimeout()
                  isWaitingForFirstAudio.value = false
                }
              },
              onProgress: (progress01) => {
                if (task.gen === generation && isSyncingText.value) {
                  syncedText.value = `${completedRaw}${sliceMarkdownSafely(task.raw, progress01)}`
                }
              },
            })
            .then(() => {
              if (settled) return
              settled = true
              if (cancelActivePlaybackWait === cancelWait) {
                cancelActivePlaybackWait = null
              }
              resolve()
            })
            .catch((err) => {
              if (settled) return
              settled = true
              if (cancelActivePlaybackWait === cancelWait) {
                cancelActivePlaybackWait = null
              }
              reject(err)
            })
        })
        if (task.gen === generation) {
          completedRaw += task.raw
          if (isSyncingText.value) {
            syncedText.value = completedRaw
          }
          sentenceEndedTick.value += 1
        }
        return
      } catch {
        if (task.gen !== generation) return
      }
    }

    if (task.gen === generation && isSyncingText.value) {
      releaseSyncedText()
    }
    if (usedClonedBackendInTurn) {
      if (task.gen === generation) {
        completedRaw += task.raw
        sentenceEndedTick.value += 1
      }
      return
    }
    if (task.gen === generation) {
      speechFallbackNotice.value = '专属声线暂时忙碌，已切换标准音色朗读'
    }
    await playWithWebSpeech(task.text, task.gen, task.rate)
    if (task.gen === generation) {
      completedRaw += task.raw
      sentenceEndedTick.value += 1
    }
  }

  async function drainQueue() {
    if (draining) return
    draining = true
    try {
      while (queue.length > 0) {
        const nextTask = queue[0]
        if (nextTask.gen !== generation) {
          queue.shift()
          continue
        }
        schedulePrefetch()
        await playSingleTask(nextTask)
        if (queue[0] === nextTask) {
          queue.shift()
        }
      }
    } finally {
      draining = false
      if (queue.length === 0) {
        isSpeaking.value = false
        speechBackend.value = 'idle'
        lipSync.stop()
        if (!streamActive) {
          activeMessageKey.value = ''
          releaseSyncedText()
        }
      }
    }
  }

  function enqueueSegments(segments: SpeechSegment[]) {
    if (!segments.length) return
    const currentGen = generation
    let appended = false
    for (const seg of segments) {
      const clean = seg.speech.trim()
      if (!clean) continue
      streamEnqueuedAny = true
      appended = true
      queue.push({
        text: clean,
        raw: seg.raw,
        gen: currentGen,
        voice: LOCKED_CLONE_VOICE_ID,
        rate: rate.value,
        controller: null,
        audioPromise: null,
      })
    }
    if (appended && isWaitingForFirstAudio.value && !firstAudioTimeoutTimer) {
      armFirstAudioTimeout(currentGen)
    }
    schedulePrefetch()
    void drainQueue()
  }

  function unlockAudio(): boolean {
    return lipSync.unlock()
  }

  function stop() {
    generation += 1
    streamActive = false
    streamEnqueuedAny = false
    completedRaw = ''
    usedClonedBackendInTurn = false
    splitter.reset()
    lastError.value = ''
    releaseSyncedText()

    while (queue.length > 0) {
      const task = queue.shift()
      task?.controller?.abort()
    }

    const cancelPending = cancelActivePlaybackWait
    cancelActivePlaybackWait = null
    cancelPending?.()

    if (typeof window !== 'undefined' && window.speechSynthesis) {
      try {
        window.speechSynthesis.cancel()
      } catch {
        // 忽略清理异常
      }
    }

    lipSync.stop()
    isSpeaking.value = false
    activeMessageKey.value = ''
    speechBackend.value = 'idle'
    speechFallbackNotice.value = ''
  }

  function beginStreamSession(messageKey = '__stream__') {
    stop()
    consecutiveTtsFailures = 0
    usedClonedBackendInTurn = false
    speechFallbackNotice.value = ''
    streamActive = true
    streamEnqueuedAny = false
    completedRaw = ''
    activeMessageKey.value = autoSpeak.value ? messageKey : ''
    if (autoSpeak.value && supportsWebAudio()) {
      isSyncingText.value = true
      isWaitingForFirstAudio.value = true
      syncedMessageKey.value = messageKey
      syncedText.value = ''
    }
  }

  function pushStreamDelta(delta: string) {
    if (!streamActive || !autoSpeak.value || !delta) return
    const segments = splitter.pushWithRaw(delta)
    enqueueSegments(segments)
  }

  function finishStreamSession() {
    if (!streamActive) return
    streamActive = false
    if (!autoSpeak.value) {
      splitter.reset()
      releaseSyncedText()
      return
    }
    const tail = splitter.flushWithRaw()
    enqueueSegments(tail)
    if (!streamEnqueuedAny || (!draining && queue.length === 0)) {
      activeMessageKey.value = ''
      releaseSyncedText()
    }
  }

  function transferStreamToMessage(nextMessageKey: string) {
    if (!nextMessageKey) return
    const stillPlayingOrSyncing = isSpeaking.value || queue.length > 0 || isSyncingText.value
    if (!stillPlayingOrSyncing) return
    if (activeMessageKey.value === '__stream__' || !activeMessageKey.value) {
      activeMessageKey.value = nextMessageKey
    }
    if (isSyncingText.value && (syncedMessageKey.value === '__stream__' || !syncedMessageKey.value)) {
      syncedMessageKey.value = nextMessageKey
    }
  }

  function speakMessage(messageKey: string, rawText: string) {
    if (!rawText.trim()) return
    if (isSpeaking.value && activeMessageKey.value === messageKey) {
      stop()
      return
    }
    stop()
    unlockAudio()
    consecutiveTtsFailures = 0
    activeMessageKey.value = messageKey

    const localSplitter = createSpeechSentenceSplitter({ minLength: 8, maxLength: 90 })
    const segments = [...localSplitter.pushWithRaw(rawText), ...localSplitter.flushWithRaw()]
    enqueueSegments(segments)
  }

  function setAutoSpeak(enabled: boolean) {
    autoSpeak.value = enabled
    savePrefs()
    if (!enabled) {
      stop()
    }
  }

  function toggleAutoSpeak() {
    setAutoSpeak(!autoSpeak.value)
  }

  function setRate(nextRate: SpeechRateOption) {
    rate.value = normalizeRateOption(nextRate)
    savePrefs()
  }

  function dispose() {
    stop()
    lipSync.dispose()
  }

  onScopeDispose(dispose)

  return {
    autoSpeak: shallowReadonly(autoSpeak),
    rate: shallowReadonly(rate),
    voice: shallowReadonly(voice),
    isSpeaking: shallowReadonly(isSpeaking),
    activeMessageKey: shallowReadonly(activeMessageKey),
    speechBackend: shallowReadonly(speechBackend),
    sentenceEndedTick: shallowReadonly(sentenceEndedTick),
    lastError: shallowReadonly(lastError),
    speechFallbackNotice: shallowReadonly(speechFallbackNotice),
    isSyncingText: shallowReadonly(isSyncingText),
    isWaitingForFirstAudio: shallowReadonly(isWaitingForFirstAudio),
    syncedMessageKey: shallowReadonly(syncedMessageKey),
    syncedText: shallowReadonly(syncedText),
    lipSyncWeights: lipSync.weights,
    unlockAudio,
    beginStreamSession,
    pushStreamDelta,
    finishStreamSession,
    transferStreamToMessage,
    speakMessage,
    stop,
    setAutoSpeak,
    toggleAutoSpeak,
    setRate,
    dispose,
  }
}
