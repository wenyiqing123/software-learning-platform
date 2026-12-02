import { afterEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TutorAvatarSettingsModal from './TutorAvatarSettingsModal.vue'
import { DEFAULT_SPEECH_VOICES } from '../composables/useTutorSpeechQueue'

const SKINS = [
  { id: 'default', name: '星光原版', fallbackImageUrl: '/avatar/skins/default.png', tone: 'default' },
  { id: 'moonlight', name: '月光银白', fallbackImageUrl: '/avatar/skins/moonlight.png', tone: 'moonlight' },
  { id: 'sakura', name: '樱花粉恋', fallbackImageUrl: '/avatar/skins/sakura.png', tone: 'sakura' },
  { id: 'cyber', name: '赛博冰蓝', fallbackImageUrl: '/avatar/skins/cyber.png', tone: 'cyber' },
]

describe('TutorAvatarSettingsModal', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('removes 3D/VRM options and allows toggling visibility, skin, size, lookAt and voice settings', async () => {
    const wrapper = mount(TutorAvatarSettingsModal, {
      attachTo: document.body,
      props: {
        open: true,
        nickname: '小序 · 课程助教',
        visible: true,
        skinId: 'default',
        skins: SKINS,
        orbSize: 'md',
        lookAtEnabled: true,
        autoSpeak: true,
        rate: 1.0,
        voice: 'custom-audio-clone',
        voices: DEFAULT_SPEECH_VOICES,
        isSpeaking: false,
      },
    })
    await flushPromises()

    const modal = document.body.querySelector('[data-testid="avatar-settings-modal"]')
    expect(modal).not.toBeNull()
    // 确认已彻底移除 3D/VRM 相关选项
    expect(document.body.querySelector('[data-testid="avatar-setting-mode-auto"]')).toBeNull()
    expect(document.body.querySelector('[data-testid="avatar-setting-import-vrm"]')).toBeNull()

    ;(document.body.querySelector('[data-testid="avatar-setting-visible"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('update:visible')?.[0]).toEqual([false])

    const nicknameInput = document.body.querySelector('[data-testid="avatar-setting-nickname"]') as HTMLInputElement
    nicknameInput.value = '星光小助手'
    nicknameInput.dispatchEvent(new Event('input'))
    expect(wrapper.emitted('update:nickname')?.[0]).toEqual(['星光小助手'])

    ;(document.body.querySelector('[data-testid="avatar-setting-skin-cyber"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('update:skinId')?.[0]).toEqual(['cyber'])

    ;(document.body.querySelector('[data-testid="avatar-setting-size-lg"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('update:orbSize')?.[0]).toEqual(['lg'])

    ;(document.body.querySelector('[data-testid="avatar-setting-autospeak"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('toggle-auto-speak')).toHaveLength(1)

    const voiceSelect = document.body.querySelector('[data-testid="avatar-setting-voice"]') as HTMLSelectElement
    voiceSelect.value = 'zh-CN-YunxiNeural'
    voiceSelect.dispatchEvent(new Event('change'))
    expect(wrapper.emitted('update:voice')?.[0]).toEqual(['zh-CN-YunxiNeural'])

    ;(document.body.querySelector('[data-testid="avatar-setting-rate-1.15"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('update:rate')?.[0]).toEqual([1.15])

    ;(document.body.querySelector('[data-testid="avatar-setting-preview-voice"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('preview-voice')).toHaveLength(1)

    ;(document.body.querySelector('[data-testid="avatar-setting-lookat"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('update:lookAtEnabled')?.[0]).toEqual([false])

    ;(document.body.querySelector('[data-testid="avatar-setting-reset-pos"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('reset-position')).toHaveLength(1)

    ;(document.body.querySelector('[data-testid="avatar-setting-done"]') as HTMLButtonElement).click()
    expect(wrapper.emitted('close')).toHaveLength(1)

    wrapper.unmount()
  })
})
