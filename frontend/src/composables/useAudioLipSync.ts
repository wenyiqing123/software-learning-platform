import { ref, shallowReadonly } from 'vue'

export interface LipSyncWeights {
  volume: number
  aa: number
  ih: number
  ou: number
  ee: number
  oh: number
}

export const EMPTY_LIP_SYNC_WEIGHTS: LipSyncWeights = Object.freeze({
  volume: 0,
  aa: 0,
  ih: 0,
  ou: 0,
  ee: 0,
  oh: 0,
})

export interface PlayAudioBufferCallbacks {
  onStart?: (meta: { durationSec: number }) => void
  onProgress?: (progress01: number) => void
  onEnded?: () => void
  onError?: (error: unknown) => void
}

function clamp01(value: number): number {
  if (!Number.isFinite(value)) return 0
  return Math.max(0, Math.min(1, value))
}

function smoothStep(prev: number, target: number, attack = 0.44, release = 0.24): number {
  const factor = target >= prev ? attack : release
  return prev + (target - prev) * factor
}

function resolveAudioContextCtor(): typeof AudioContext | null {
  if (typeof window === 'undefined') return null
  const win = window as unknown as {
    AudioContext?: typeof AudioContext
    webkitAudioContext?: typeof AudioContext
  }
  return win.AudioContext || win.webkitAudioContext || null
}

interface AudioEnvelopeBounds {
  activeStartSec: number
  activeSpanSec: number
}

function detectAudibleBounds(decoded: AudioBuffer, fallbackDurationSec: number): AudioEnvelopeBounds {
  if (typeof decoded.getChannelData !== 'function' || !decoded.length || !decoded.sampleRate) {
    return { activeStartSec: 0, activeSpanSec: fallbackDurationSec }
  }
  const channel = decoded.getChannelData(0)
  const sampleRate = decoded.sampleRate
  const hop = Math.max(1, Math.round(sampleRate * 0.01))
  const frameCount = Math.floor(channel.length / hop)
  if (frameCount < 4) {
    return { activeStartSec: 0, activeSpanSec: fallbackDurationSec }
  }

  const peaks = new Float32Array(frameCount)
  let globalPeak = 0
  for (let f = 0; f < frameCount; f++) {
    const start = f * hop
    const end = Math.min(channel.length, start + hop)
    let frameMax = 0
    for (let i = start; i < end; i++) {
      const abs = Math.abs(channel[i])
      if (abs > frameMax) frameMax = abs
    }
    peaks[f] = frameMax
    if (frameMax > globalPeak) globalPeak = frameMax
  }

  if (globalPeak <= 0.002) {
    return { activeStartSec: 0, activeSpanSec: fallbackDurationSec }
  }

  const threshold = Math.max(0.012, globalPeak * 0.03)
  let firstActive = 0
  while (firstActive < frameCount - 1 && peaks[firstActive] < threshold) {
    firstActive += 1
  }
  let lastActive = frameCount - 1
  while (lastActive > firstActive && peaks[lastActive] < threshold) {
    lastActive -= 1
  }

  const activeStartSec = Math.max(0, (firstActive * hop) / sampleRate - 0.02)
  const activeEndSec = Math.min(fallbackDurationSec, ((lastActive + 1) * hop) / sampleRate + 0.03)
  const activeSpanSec = Math.max(0.08, activeEndSec - activeStartSec)
  return { activeStartSec, activeSpanSec }
}

/**
 * 实时音频口型分析器：
 * - Web Audio API 路径：经 AnalyserNode 实时提取时域 RMS 振幅与低/中/高频能量，驱动 aa / ih / ou / ee / oh 平滑开合；
 * - Web Speech API 降级路径：基于自然语速音节包络生成灵动伪口型，避免嘴唇僵直。
 */
export function useAudioLipSync() {
  const weights = ref<LipSyncWeights>({ ...EMPTY_LIP_SYNC_WEIGHTS })
  const isAnalyzing = ref(false)

  let audioCtx: AudioContext | null = null
  let analyser: AnalyserNode | null = null
  let currentSource: AudioBufferSourceNode | null = null
  let timeData: Uint8Array<ArrayBuffer> | null = null
  let freqData: Uint8Array<ArrayBuffer> | null = null
  let rafId: number | null = null
  let fallbackActive = false
  let fallbackRate = 1.0
  let fallbackStartedAt = 0
  let playbackStartCtxTime = 0
  let playbackDurationSec = 0
  let playbackActiveStartSec = 0
  let playbackActiveSpanSec = 0
  let playbackGen = 0
  let settleActivePlayback: (() => void) | null = null
  let activeCallbacks: PlayAudioBufferCallbacks | null = null

  function ensureContext(): { audioCtx: AudioContext; analyser: AnalyserNode } | null {
    const Ctor = resolveAudioContextCtor()
    if (!Ctor) return null

    if (!audioCtx || audioCtx.state === 'closed') {
      try {
        audioCtx = new Ctor()
        analyser = audioCtx.createAnalyser()
        analyser.fftSize = 512
        analyser.smoothingTimeConstant = 0.45
        analyser.connect(audioCtx.destination)
        timeData = new Uint8Array(analyser.fftSize)
        freqData = new Uint8Array(analyser.frequencyBinCount)
      } catch {
        audioCtx = null
        analyser = null
        return null
      }
    }
    if (!analyser) return null
    return { audioCtx, analyser }
  }

  function unlock(): boolean {
    const ctxPair = ensureContext()
    if (!ctxPair) return false
    if (ctxPair.audioCtx.state === 'suspended') {
      void ctxPair.audioCtx.resume().catch(() => {})
    }
    return true
  }

  function cancelFrameLoop() {
    if (rafId !== null && typeof cancelAnimationFrame === 'function') {
      cancelAnimationFrame(rafId)
    }
    rafId = null
  }

  function clearCurrentSource() {
    if (!currentSource) return
    const src = currentSource
    currentSource = null
    src.onended = null
    try {
      src.stop()
    } catch {
      // 音源可能已自动停止
    }
    try {
      src.disconnect()
    } catch {
      // 忽略断开异常
    }
  }

  function resetWeights() {
    weights.value = { ...EMPTY_LIP_SYNC_WEIGHTS }
  }

  function sampleAnalyser() {
    if (!analyser || !timeData || !freqData || !currentSource) {
      rafId = null
      return
    }

    analyser.getByteTimeDomainData(timeData)
    let sumSq = 0
    for (let i = 0; i < timeData.length; i++) {
      const normalized = (timeData[i] - 128) / 128
      sumSq += normalized * normalized
    }
    const rms = Math.sqrt(sumSq / timeData.length)
    const targetVolume = clamp01((rms - 0.015) * 4.6)

    analyser.getByteFrequencyData(freqData)
    const sampleRate = audioCtx?.sampleRate || 44100
    const binHz = sampleRate / analyser.fftSize
    const lowEnd = Math.max(1, Math.min(freqData.length - 1, Math.round(900 / binHz)))
    const midEnd = Math.max(lowEnd + 1, Math.min(freqData.length - 1, Math.round(2200 / binHz)))
    const highEnd = Math.max(midEnd + 1, Math.min(freqData.length, Math.round(4400 / binHz)))

    let lowSum = 0
    let midSum = 0
    let highSum = 0
    for (let i = 1; i < lowEnd; i++) lowSum += freqData[i]
    for (let i = lowEnd; i < midEnd; i++) midSum += freqData[i]
    for (let i = midEnd; i < highEnd; i++) highSum += freqData[i]

    const lowAvg = lowSum / Math.max(1, lowEnd - 1) / 255
    const midAvg = midSum / Math.max(1, midEnd - lowEnd) / 255
    const highAvg = highSum / Math.max(1, highEnd - midEnd) / 255

    const nowSec = (typeof performance !== 'undefined' ? performance.now() : Date.now()) * 0.001
    const phaseA = 0.5 + 0.5 * Math.sin(nowSec * 9.5)
    const phaseB = 0.5 + 0.5 * Math.cos(nowSec * 6.8 + 1.1)

    const targetAa = clamp01(targetVolume * (0.62 + 0.52 * lowAvg))
    const targetOh = clamp01(targetVolume * (0.16 + 0.45 * lowAvg * (1 - highAvg) * phaseB))
    const targetOu = clamp01(targetVolume * (0.12 + 0.36 * Math.max(0, lowAvg - midAvg * 0.4) * (1 - phaseA)))
    const targetIh = clamp01(targetVolume * (0.14 + 0.48 * midAvg * phaseA))
    const targetEe = clamp01(targetVolume * (0.1 + 0.42 * highAvg * (0.4 + 0.6 * phaseB)))

    const prev = weights.value
    weights.value = {
      volume: smoothStep(prev.volume, targetVolume),
      aa: smoothStep(prev.aa, targetAa),
      ih: smoothStep(prev.ih, targetIh),
      ou: smoothStep(prev.ou, targetOu),
      ee: smoothStep(prev.ee, targetEe),
      oh: smoothStep(prev.oh, targetOh),
    }

    if (audioCtx && playbackDurationSec > 0) {
      const elapsedSec = audioCtx.currentTime - playbackStartCtxTime
      const span = playbackActiveSpanSec > 0 ? playbackActiveSpanSec : playbackDurationSec
      const progress = clamp01((elapsedSec - playbackActiveStartSec) / span)
      activeCallbacks?.onProgress?.(progress)
    }

    if (typeof requestAnimationFrame === 'function') {
      rafId = requestAnimationFrame(sampleAnalyser)
    }
  }

  function tickFallbackEnvelope() {
    if (!fallbackActive) {
      rafId = null
      return
    }
    const elapsedSec = ((typeof performance !== 'undefined' ? performance.now() : Date.now()) - fallbackStartedAt) * 0.001
    const cadence = elapsedSec * Math.max(0.7, fallbackRate)
    // 组合音节脉冲与语句换气停顿
    const phraseGate = clamp01(0.68 + 0.45 * Math.sin(cadence * 2.1) + 0.18 * Math.cos(cadence * 0.9))
    const syllable = Math.abs(Math.sin(cadence * 11.4)) * 0.72 + Math.abs(Math.sin(cadence * 17.8 + 0.7)) * 0.28
    const env = clamp01(phraseGate * (0.18 + 0.82 * syllable))

    const prev = weights.value
    weights.value = {
      volume: smoothStep(prev.volume, env, 0.36, 0.22),
      aa: smoothStep(prev.aa, env * (0.55 + 0.4 * Math.max(0, Math.sin(cadence * 7.2)))),
      ih: smoothStep(prev.ih, env * 0.42 * (0.5 + 0.5 * Math.cos(cadence * 9.1))),
      ou: smoothStep(prev.ou, env * 0.34 * (0.5 + 0.5 * Math.sin(cadence * 5.6 + 1.5))),
      ee: smoothStep(prev.ee, env * 0.3 * (0.5 + 0.5 * Math.sin(cadence * 8.4 + 2.2))),
      oh: smoothStep(prev.oh, env * 0.38 * (0.5 + 0.5 * Math.cos(cadence * 6.3 + 0.4))),
    }

    if (typeof requestAnimationFrame === 'function') {
      rafId = requestAnimationFrame(tickFallbackEnvelope)
    }
  }

  const AUDIO_RESUME_TIMEOUT_MS = 1800

  function withTimeout<T>(promise: Promise<T>, timeoutMs: number, message: string): Promise<T> {
    return new Promise<T>((resolve, reject) => {
      const timer = globalThis.setTimeout(() => {
        reject(new DOMException(message, 'TimeoutError'))
      }, timeoutMs)
      promise.then(
        (value) => {
          globalThis.clearTimeout(timer)
          resolve(value)
        },
        (err) => {
          globalThis.clearTimeout(timer)
          reject(err)
        },
      )
    })
  }

  async function playAudioBuffer(arrayBuffer: ArrayBuffer, callbacks?: PlayAudioBufferCallbacks): Promise<void> {
    const ctxPair = ensureContext()
    if (!ctxPair || typeof ctxPair.audioCtx.decodeAudioData !== 'function') {
      throw new Error('Web Audio API 不可用')
    }

    stop()
    const myGen = playbackGen

    if (ctxPair.audioCtx.state === 'suspended') {
      await withTimeout(ctxPair.audioCtx.resume(), AUDIO_RESUME_TIMEOUT_MS, 'AudioContext resume timed out')
      if (myGen !== playbackGen) return
    }

    const decoded = await ctxPair.audioCtx.decodeAudioData(arrayBuffer.slice(0))
    if (myGen !== playbackGen) return

    const source = ctxPair.audioCtx.createBufferSource()
    source.buffer = decoded
    source.connect(ctxPair.analyser)
    currentSource = source
    playbackDurationSec = Math.max(0.12, Number.isFinite(decoded.duration) ? decoded.duration : 0.12)
    const bounds = detectAudibleBounds(decoded, playbackDurationSec)
    playbackActiveStartSec = bounds.activeStartSec
    playbackActiveSpanSec = bounds.activeSpanSec
    activeCallbacks = callbacks || null

    await new Promise<void>((resolve, reject) => {
      let settled = false
      const finish = (cancelled = false) => {
        if (settled) return
        settled = true
        if (settleActivePlayback === cancelResolve) {
          settleActivePlayback = null
        }
        source.onended = null
        const endedCallbacks = activeCallbacks
        if (currentSource === source) {
          currentSource = null
          activeCallbacks = null
          playbackDurationSec = 0
          playbackActiveStartSec = 0
          playbackActiveSpanSec = 0
          cancelFrameLoop()
          resetWeights()
          isAnalyzing.value = false
        }
        try {
          source.disconnect()
        } catch {
          // 忽略断开异常
        }
        if (!cancelled) {
          endedCallbacks?.onProgress?.(1)
          endedCallbacks?.onEnded?.()
        }
        resolve()
      }
      const cancelResolve = () => finish(true)
      settleActivePlayback = cancelResolve

      source.onended = () => finish(false)
      try {
        isAnalyzing.value = true
        playbackStartCtxTime = ctxPair.audioCtx.currentTime
        source.start(0)
        callbacks?.onStart?.({ durationSec: playbackDurationSec })
        callbacks?.onProgress?.(0)
        if (typeof requestAnimationFrame === 'function') {
          rafId = requestAnimationFrame(sampleAnalyser)
        }
      } catch (err) {
        if (settled) return
        settled = true
        if (settleActivePlayback === cancelResolve) {
          settleActivePlayback = null
        }
        source.onended = null
        currentSource = null
        activeCallbacks = null
        playbackDurationSec = 0
        playbackActiveStartSec = 0
        playbackActiveSpanSec = 0
        cancelFrameLoop()
        resetWeights()
        isAnalyzing.value = false
        callbacks?.onError?.(err)
        reject(err)
      }
    })
  }

  function startFallbackEnvelope(rate = 1.0) {
    stop()
    fallbackActive = true
    fallbackRate = rate
    fallbackStartedAt = typeof performance !== 'undefined' ? performance.now() : Date.now()
    isAnalyzing.value = true
    if (typeof requestAnimationFrame === 'function') {
      rafId = requestAnimationFrame(tickFallbackEnvelope)
    } else {
      weights.value = { volume: 0.48, aa: 0.42, ih: 0.18, ou: 0.12, ee: 0.1, oh: 0.16 }
    }
  }

  function stopFallbackEnvelope() {
    if (!fallbackActive) return
    fallbackActive = false
    cancelFrameLoop()
    resetWeights()
    isAnalyzing.value = false
  }

  function stop() {
    playbackGen += 1
    fallbackActive = false
    const settlePending = settleActivePlayback
    settleActivePlayback = null
    activeCallbacks = null
    playbackDurationSec = 0
    playbackActiveStartSec = 0
    playbackActiveSpanSec = 0
    clearCurrentSource()
    settlePending?.()
    cancelFrameLoop()
    resetWeights()
    isAnalyzing.value = false
  }

  function dispose() {
    stop()
    analyser = null
    timeData = null
    freqData = null
    if (audioCtx && audioCtx.state !== 'closed') {
      void audioCtx.close().catch(() => {})
    }
    audioCtx = null
  }

  return {
    weights: shallowReadonly(weights),
    isAnalyzing: shallowReadonly(isAnalyzing),
    unlock,
    playAudioBuffer,
    startFallbackEnvelope,
    stopFallbackEnvelope,
    stop,
    dispose,
  }
}
