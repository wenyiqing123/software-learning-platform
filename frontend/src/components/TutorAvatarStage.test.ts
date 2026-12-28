import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TutorAvatarStage from './TutorAvatarStage.vue'
import { EMPTY_LIP_SYNC_WEIGHTS } from '../composables/useAudioLipSync'

function dispatchPointer(target: EventTarget, type: string, clientX: number, clientY: number) {
  if (typeof PointerEvent !== 'undefined') {
    target.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, clientX, clientY, button: 0, pointerType: 'mouse' }))
    return
  }
  const evt = new MouseEvent(type, { bubbles: true, cancelable: true, clientX, clientY, button: 0 })
  Object.defineProperty(evt, 'pointerType', { value: 'mouse' })
  target.dispatchEvent(evt)
}

describe('TutorAvatarStage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: 1440 })
    Object.defineProperty(window, 'innerHeight', { configurable: true, writable: true, value: 900 })
  })

  afterEach(() => {
    vi.useRealTimers()
    document.body.innerHTML = ''
    vi.restoreAllMocks()
  })

  it('keeps backwards compatibility with legacy v2 manifest without poses, reacts to hover/drag/click', async () => {
    const fetchMock = vi.fn(async (url: string) => {
      if (url === '/avatar/manifest.json') {
        return {
          ok: true,
          headers: { get: (): string => 'application/json' },
          json: async () => ({
            version: 2,
            defaultSkin: 'default',
            fallbackImageUrl: '/avatar/skins/default.png',
            tts: {
              defaultVoice: 'custom-audio-clone',
              voices: [{ id: 'custom-audio-clone', label: '音频同音色（默认 · 专属克隆）' }],
            },
            skins: [
              { id: 'default', name: '星光原版', imageUrl: '/avatar/skins/default.png', fallbackImageUrl: '/avatar/skins/default.png', tone: 'default', mouth: [137, 137] },
              { id: 'cyber', name: '赛博冰蓝', imageUrl: '/avatar/skins/cyber.png', fallbackImageUrl: '/avatar/skins/cyber.png', tone: 'cyber', mouth: [140.5, 138.5] },
            ],
          }),
        }
      }
      return { ok: false, headers: { get: (): string => 'text/html' } }
    })
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'idle',
        lipSyncWeights: EMPTY_LIP_SYNC_WEIGHTS,
        autoSpeak: true,
        isSpeaking: false,
        skinId: 'default',
        orbSize: 'md',
        position: { x: 1000, y: 500 },
      },
    })
    await flushPromises()

    expect(document.body.querySelector('.avatar-orb-viewport')).toBeNull()
    expect(document.body.querySelector('.avatar-orb-dock')).toBeNull()
    expect(document.body.querySelector('[data-testid="avatar-vrm-canvas"]')).toBeNull()
    expect(document.body.querySelector('[data-testid="avatar-orb-dock"]')).toBeNull()

    expect(document.body.querySelector('[data-testid="avatar-sprite-stage"]')).not.toBeNull()
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/default.png')

    const handle = document.body.querySelector('[data-testid="avatar-orb-handle"]') as HTMLElement

    // 1. 拖动超过 5px：更新位置，不弹出气泡
    dispatchPointer(handle, 'pointerdown', 1050, 550)
    dispatchPointer(window, 'pointermove', 920, 420)
    dispatchPointer(window, 'pointerup', 920, 420)
    await flushPromises()

    const emittedPos = wrapper.emitted('update:position')?.[0]?.[0] as { x: number; y: number } | undefined
    expect(emittedPos).toEqual({ x: 870, y: 370 })
    expect(document.body.querySelector('[data-testid="avatar-status-badge"]')).toBeNull()

    // 2. 纯点击（位移 <= 5px）：弹出互动气泡与开心嘴型
    dispatchPointer(handle, 'pointerdown', 920, 420)
    dispatchPointer(window, 'pointerup', 921, 420)
    await flushPromises()
    expect(document.body.querySelector('[data-testid="avatar-status-badge"]')).not.toBeNull()
    expect(document.body.querySelector('[data-testid="avatar-animated-mouth"]')).not.toBeNull()

    wrapper.unmount()
  })

  it('switches to dedicated left/right pointing reading pose sprites and guides toward active text without extra-arm artifact', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')))

    const readingBox = document.createElement('div')
    readingBox.setAttribute('data-speaking-active', 'true')
    readingBox.getBoundingClientRect = () =>
      ({ left: 200, top: 260, width: 420, height: 180, right: 620, bottom: 440, x: 200, y: 260, toJSON: () => ({}) }) as DOMRect
    document.body.appendChild(readingBox)

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'speaking',
        lipSyncWeights: { volume: 0.72, aa: 0.65, ih: 0.25, ou: 0.12, ee: 0.14, oh: 0.2 },
        sentenceEndedTick: 1,
        autoSpeak: true,
        isSpeaking: true,
        isWaitingForFirstAudio: true,
        speechBackend: 'edge-tts',
        skinId: 'cyber',
        position: { x: 1120, y: 460 },
      },
    })
    await flushPromises()

    // 首句音频仍在合成等待时：切换思考托腮等待态，绝不提前伸出指读引导
    expect(document.body.querySelector('[data-testid="avatar-status-badge"]')?.textContent?.trim()).toContain('同步语音准备中')
    expect(document.body.querySelector('[data-testid="avatar-pointing-arm"]')).toBeNull()
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/cyber-think.png')

    // 首句音频起播且目标文字在数字人左侧：切入左指读原画 + 左侧星光指字指引 + 实时口型
    await wrapper.setProps({ isWaitingForFirstAudio: false })
    await flushPromises()

    expect(document.body.querySelector('[data-testid="avatar-status-badge"]')?.textContent?.trim()).toContain('正在给你讲这段')
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/cyber-read-left.png')
    const arm = document.body.querySelector('[data-testid="avatar-pointing-arm"]')
    expect(arm).not.toBeNull()
    expect(arm?.classList.contains('is-left')).toBe(true)
    expect(document.body.querySelector('[data-testid="avatar-animated-mouth"]')).not.toBeNull()

    // 将数字人挪到文字左侧（目标文字变成在数字人右侧）：自动切换右指读原画与右侧指引
    await wrapper.setProps({ position: { x: 24, y: 320 } })
    await flushPromises()

    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/cyber-read-right.png')
    expect(document.body.querySelector('[data-testid="avatar-pointing-arm"]')?.classList.contains('is-right')).toBe(true)

    wrapper.unmount()
  })

  it('cycles through distinct multi-pose idle animations and drives natural eye blinking & expressive lip shapes', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')))

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'idle',
        lipSyncWeights: EMPTY_LIP_SYNC_WEIGHTS,
        autoSpeak: true,
        isSpeaking: false,
        skinId: 'default',
        position: { x: 960, y: 480 },
      },
    })
    await flushPromises()

    // 初始待机采用自然垂手睁眼态
    const root = document.body.querySelector('[data-testid="tutor-avatar-stage"]') as HTMLElement
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/default-idle.png')
    expect(document.body.querySelector('[data-testid="avatar-eye-overlay"]')).not.toBeNull()

    // 推进休闲动作节拍：轮换出至少多个不同姿态底图（如 cozy / rest / think / cheer）
    const seenSrcs = new Set<string>([
      document.body.querySelector('img.avatar-character-img')?.getAttribute('src') || '',
    ])
    for (let step = 0; step < 8; step++) {
      vi.advanceTimersByTime(4200)
      await flushPromises()
      const src = document.body.querySelector('img.avatar-character-img')?.getAttribute('src')
      if (src) seenSrcs.add(src)
    }
    expect(seenSrcs.size).toBeGreaterThanOrEqual(4)
    expect(seenSrcs.has('/avatar/skins/default-cozy.png')).toBe(true)
    expect(seenSrcs.has('/avatar/skins/default-rest.png')).toBe(true)

    // 思考态切到托腮图
    await wrapper.setProps({ avatarState: 'thinking' })
    await flushPromises()
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/default-think.png')

    // 朗读时依据音素权重变化口型几何与表情属性（高 aa 开口 vs 高 ou 圆口 vs 静音微笑）
    await wrapper.setProps({
      avatarState: 'speaking',
      isSpeaking: true,
      isWaitingForFirstAudio: false,
      lipSyncWeights: { volume: 0.86, aa: 0.88, ih: 0.1, ou: 0.05, ee: 0.05, oh: 0.1 },
    })
    await flushPromises()
    const mouthEl = document.body.querySelector('[data-testid="avatar-mouth-shape"]')
    expect(mouthEl).not.toBeNull()
    expect(root.getAttribute('data-mouth-viseme')).toBe('aa')
    expect(root.getAttribute('data-expression')).toBe('enthusiastic')

    await wrapper.setProps({
      lipSyncWeights: { volume: 0.55, aa: 0.1, ih: 0.1, ou: 0.82, ee: 0.05, oh: 0.4 },
    })
    await flushPromises()
    expect(root.getAttribute('data-mouth-viseme')).toBe('ou')

    await wrapper.setProps({
      lipSyncWeights: { volume: 0.02, aa: 0.01, ih: 0.01, ou: 0.01, ee: 0.01, oh: 0.01 },
    })
    await flushPromises()
    expect(root.getAttribute('data-mouth-viseme')).toBe('closed')

    wrapper.unmount()
  })

  it('tracks streaming cursor focus for pointing direction and falls back gracefully when a pose asset fails', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')))

    const wrapperBox = document.createElement('div')
    wrapperBox.setAttribute('data-speaking-active', 'true')
    wrapperBox.getBoundingClientRect = () =>
      ({ left: 100, top: 200, width: 1000, height: 300, right: 1100, bottom: 500, x: 100, y: 200, toJSON: () => ({}) }) as DOMRect
    const cursorEl = document.createElement('span')
    cursorEl.className = 'streaming-cursor'
    // 即使整个消息框偏宽居中，实际流式吐字光标处于数字人右侧
    cursorEl.getBoundingClientRect = () =>
      ({ left: 860, top: 340, width: 6, height: 18, right: 866, bottom: 358, x: 860, y: 340, toJSON: () => ({}) }) as DOMRect
    wrapperBox.appendChild(cursorEl)
    document.body.appendChild(wrapperBox)

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'speaking',
        lipSyncWeights: { volume: 0.5, aa: 0.4, ih: 0.2, ou: 0.1, ee: 0.1, oh: 0.1 },
        autoSpeak: true,
        isSpeaking: true,
        isWaitingForFirstAudio: false,
        skinId: 'sakura',
        position: { x: 420, y: 320 },
      },
    })
    await flushPromises()

    const img = document.body.querySelector('img.avatar-character-img') as HTMLImageElement
    expect(img.getAttribute('src')).toBe('/avatar/skins/sakura-read-right.png')

    // 若该特定姿态图加载出错，应安全退回当前皮肤兜底图而非崩溃或空白
    img.dispatchEvent(new Event('error'))
    await flushPromises()
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/sakura.png')

    wrapper.unmount()
  })

  it('animates dual-frame wave, entertainment play notes, and chewing dessert eat leisure states', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')))

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'idle',
        lipSyncWeights: EMPTY_LIP_SYNC_WEIGHTS,
        autoSpeak: true,
        isSpeaking: false,
        skinId: 'default',
        position: { x: 980, y: 480 },
      },
    })
    await flushPromises()

    const root = document.body.querySelector('[data-testid="tutor-avatar-stage"]') as HTMLElement
    const activityHistory = new Set<string>()
    let sawWaveAlt = false
    let sawEatChewOpen = false

    // 推进多个休闲节拍（覆盖 wave / play / eat / tilt / rest / ponder / stretch / hop）
    for (let i = 0; i < 12; i++) {
      vi.advanceTimersByTime(4050)
      await flushPromises()
      const act = root.getAttribute('data-idle-activity') || ''
      activityHistory.add(act)

      if (act === 'wave') {
        const frameA = document.body.querySelector('img.avatar-character-img')?.getAttribute('src')
        vi.advanceTimersByTime(380)
        await flushPromises()
        const frameB = document.body.querySelector('img.avatar-character-img')?.getAttribute('src')
        if (frameA !== frameB && (frameA?.includes('wave-alt') || frameB?.includes('wave-alt'))) {
          sawWaveAlt = true
        }
      }

      if (act === 'play') {
        expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/default-play.png')
        expect(document.body.querySelector('[data-testid="avatar-leisure-fx"]')).not.toBeNull()
      }

      if (act === 'eat') {
        expect(document.body.querySelector('[data-testid="avatar-eat-dessert"]')).not.toBeNull()
        const visemes = new Set<string>()
        for (let c = 0; c < 4; c++) {
          visemes.add(root.getAttribute('data-mouth-viseme') || '')
          vi.advanceTimersByTime(260)
          await flushPromises()
        }
        if (visemes.size >= 2) sawEatChewOpen = true
      }
    }

    expect(activityHistory.has('wave')).toBe(true)
    expect(activityHistory.has('play')).toBe(true)
    expect(activityHistory.has('eat')).toBe(true)
    expect(sawWaveAlt).toBe(true)
    expect(sawEatChewOpen).toBe(true)

    wrapper.unmount()
  })

  it('transitions into sleeping pose with Zzz after prolonged inactivity and wakes immediately on interaction', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')))

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'idle',
        lipSyncWeights: EMPTY_LIP_SYNC_WEIGHTS,
        autoSpeak: true,
        isSpeaking: false,
        skinId: 'moonlight',
        position: { x: 980, y: 480 },
      },
    })
    await flushPromises()

    const root = document.body.querySelector('[data-testid="tutor-avatar-stage"]') as HTMLElement
    // 连续闲置超过 45 秒未交互自动抱枕睡觉
    vi.advanceTimersByTime(46000)
    await flushPromises()

    expect(root.getAttribute('data-idle-activity')).toBe('sleep')
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/moonlight-sleep.png')
    expect(document.body.querySelector('[data-testid="avatar-sleep-zzz"]')).not.toBeNull()

    // 一旦开始思考回答问题或产生互动，立即从睡梦中惊醒
    await wrapper.setProps({ avatarState: 'thinking' })
    await flushPromises()

    expect(root.getAttribute('data-idle-activity')).not.toBe('sleep')
    expect(document.body.querySelector('[data-testid="avatar-sleep-zzz"]')).toBeNull()
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/moonlight-think.png')

    wrapper.unmount()
  })

  it('clamps avatar clear of open right and bottom obstructions without mutating saved position', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')))
    Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: 1280 })
    Object.defineProperty(window, 'innerHeight', { configurable: true, writable: true, value: 800 })

    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'idle',
        lipSyncWeights: EMPTY_LIP_SYNC_WEIGHTS,
        autoSpeak: true,
        isSpeaking: false,
        orbSize: 'md',
        position: { x: 1200, y: 700 },
        rightObstructionPx: 364,
        bottomObstructionPx: 156,
      },
    })
    await flushPromises()

    const root = document.body.querySelector('[data-testid="tutor-avatar-stage"]') as HTMLElement
    // 1280 - 155(w) - 364 = 761; 800 - 172(h) - 156 = 472
    expect(root.getAttribute('style')).toContain('translate3d(761px, 472px, 0)')
    expect(wrapper.emitted('update:position')).toBeUndefined()

    await wrapper.setProps({ rightObstructionPx: 0, bottomObstructionPx: 0 })
    await flushPromises()
    // 1280 - 155 - 12 = 1113; 800 - 172 - 12 = 616
    expect(root.getAttribute('style')).toContain('translate3d(1113px, 616px, 0)')

    wrapper.unmount()
  })

  it('clamps avatar away from expanded left sidebar via leftObstructionPx on desktop viewports', async () => {
    Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: 1440 })
    const wrapper = mount(TutorAvatarStage, {
      attachTo: document.body,
      props: {
        avatarState: 'idle',
        lipSyncWeights: { volume: 0, aa: 0, ih: 0, ou: 0, ee: 0, oh: 0 },
        autoSpeak: false,
        isSpeaking: false,
        position: { x: 40, y: 500 },
        leftObstructionPx: 304,
      },
    })
    await flushPromises()
    const root = document.body.querySelector('[data-testid="tutor-avatar-stage"]') as HTMLElement
    expect(root.getAttribute('style')).toContain('translate3d(304px,')
    wrapper.unmount()
  })
})
