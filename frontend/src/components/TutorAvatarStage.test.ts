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
    document.body.innerHTML = ''
    vi.restoreAllMocks()
  })

  it('renders frameless 2D character without circle border or bottom dock, reacts to hover/drag/click', async () => {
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

    // 确认无圆框、无 3D 画布、无底部控制按钮栏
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

  it('displays pointing hand toward active message and animated lip-sync mouth while speaking', async () => {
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

    // 首句音频仍在合成等待时：显示等待提示，绝不提前伸出指读手势
    expect(document.body.querySelector('[data-testid="avatar-status-badge"]')?.textContent?.trim()).toContain('同步语音准备中')
    expect(document.body.querySelector('[data-testid="avatar-pointing-arm"]')).toBeNull()

    // 首句音频正式起播：切入指读手势与实时口型
    await wrapper.setProps({ isWaitingForFirstAudio: false })
    await flushPromises()

    expect(document.body.querySelector('[data-testid="avatar-status-badge"]')?.textContent?.trim()).toContain('正在给你讲这段')
    expect(document.body.querySelector('img.avatar-character-img')?.getAttribute('src')).toBe('/avatar/skins/cyber.png')
    const arm = document.body.querySelector('[data-testid="avatar-pointing-arm"]')
    expect(arm).not.toBeNull()
    expect(arm?.classList.contains('is-left')).toBe(true)
    expect(document.body.querySelector('[data-testid="avatar-animated-mouth"]')).not.toBeNull()

    wrapper.unmount()
  })
})
