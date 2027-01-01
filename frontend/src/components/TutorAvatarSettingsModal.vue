<script setup lang="ts">
import { ref } from 'vue'
import { Eye, EyeOff, RotateCcw, SlidersHorizontal, Volume2, X } from '@lucide/vue'
import SpringModal from './SpringModal.vue'
import { AVATAR_ORB_SIZES, type AvatarOrbSize } from '../composables/useTutorAvatarPrefs'
import { SPEECH_RATE_OPTIONS, LOCKED_CLONE_VOICE_LABEL, type SpeechRateOption } from '../composables/useTutorSpeechQueue'
import { vSquashTrack } from '../directives/vSquashTrack'

export interface AvatarSkinOption {
  id: string
  name: string
  fallbackImageUrl: string
  tone: string
}

const props = defineProps<{
  open: boolean
  nickname: string
  visible: boolean
  skinId: string
  skins: ReadonlyArray<AvatarSkinOption>
  orbSize: AvatarOrbSize
  lookAtEnabled: boolean
  autoSpeak: boolean
  rate: number
  isSpeaking: boolean
}>()

const emit = defineEmits<{
  close: []
  'update:nickname': [value: string]
  'update:visible': [value: boolean]
  'update:skinId': [value: string]
  'update:orbSize': [value: AvatarOrbSize]
  'update:lookAtEnabled': [value: boolean]
  'toggle-auto-speak': []
  'update:rate': [value: SpeechRateOption]
  'preview-voice': []
  'reset-position': []
  'reset-all': []
}>()

const closeBtnRef = ref<HTMLButtonElement | null>(null)
const sizeEntries: Array<{ key: AvatarOrbSize; label: string; diameter: number }> = [
  { key: 'sm', label: AVATAR_ORB_SIZES.sm.label, diameter: AVATAR_ORB_SIZES.sm.diameter },
  { key: 'md', label: AVATAR_ORB_SIZES.md.label, diameter: AVATAR_ORB_SIZES.md.diameter },
  { key: 'lg', label: AVATAR_ORB_SIZES.lg.label, diameter: AVATAR_ORB_SIZES.lg.diameter },
]

function skinDotStyle(skin: AvatarSkinOption): Record<string, string> {
  const allowed = new Set(['default', 'moonlight', 'sakura', 'cyber'])
  const token = allowed.has(skin.tone) ? skin.tone : 'default'
  return { backgroundColor: `var(--avatar-skin-${token})` }
}
</script>

<template>
  <SpringModal
    :open="open"
    :z-index="1250"
    backdrop-test-id="avatar-settings-backdrop"
    :initial-focus="() => closeBtnRef"
    @close="emit('close')"
  >
    <section
      class="avatar-settings-card"
      role="dialog"
      aria-modal="true"
      aria-labelledby="avatar-settings-title"
      data-testid="avatar-settings-modal"
    >
      <header class="avatar-settings-head">
        <div class="avatar-settings-title-wrap">
          <span class="avatar-settings-badge" aria-hidden="true">
            <SlidersHorizontal :size="15" />
          </span>
          <div>
            <h2 id="avatar-settings-title" class="avatar-settings-title">数字人助教设置</h2>
            <p class="avatar-settings-subtitle">自定义 2D 助教形象、换装皮肤、互动动效与同步语音朗读</p>
          </div>
        </div>
        <button
          ref="closeBtnRef"
          type="button"
          class="icon-button avatar-settings-close"
          aria-label="关闭设置弹窗"
          data-testid="avatar-settings-close"
          @click="emit('close')"
        >
          <X :size="16" />
        </button>
      </header>

      <div class="avatar-settings-body">
        <div class="form-section">
          <div class="form-section-head">
            <h3 class="form-section-title">2D 原画形象与外观</h3>
            <p class="form-section-desc">无边框透明立绘，支持休闲小动作与指读同步口型</p>
          </div>

          <div class="avatar-toggle-row">
            <div class="avatar-toggle-copy">
              <strong>在对话页显示数字人</strong>
              <small>可随时隐藏或在顶部栏点击“唤出数字人”</small>
            </div>
            <button
              type="button"
              role="switch"
              class="avatar-switch-pill"
              :class="{ 'is-active': visible }"
              :aria-checked="visible"
              data-testid="avatar-setting-visible"
              @click="emit('update:visible', !visible)"
            >
              <Eye v-if="visible" :size="13" aria-hidden="true" />
              <EyeOff v-else :size="13" aria-hidden="true" />
              <span>{{ visible ? '显示中' : '已隐藏' }}</span>
            </button>
          </div>

          <div class="avatar-two-col">
            <div class="form-field">
              <label class="form-label" for="avatar-nickname-input">助教昵称</label>
              <input
                id="avatar-nickname-input"
                type="text"
                class="avatar-setting-input"
                :value="nickname"
                maxlength="18"
                placeholder="小序 · 课程助教"
                data-testid="avatar-setting-nickname"
                @input="emit('update:nickname', ($event.target as HTMLInputElement).value)"
              />
            </div>

            <div class="form-field">
              <span class="form-label">立绘尺寸</span>
              <div v-squash-track="{ itemSelector: '.avatar-segment-btn', variant: 'accent-soft' }" class="avatar-segment-group" role="group" aria-label="立绘尺寸">
                <button
                  v-for="item in sizeEntries"
                  :key="item.key"
                  type="button"
                  class="avatar-segment-btn"
                  :class="{ active: orbSize === item.key }"
                  :title="`${item.label}（高度 ${item.diameter}px）`"
                  :data-testid="`avatar-setting-size-${item.key}`"
                  @click="emit('update:orbSize', item.key)"
                >
                  {{ item.label }}
                </button>
              </div>
            </div>
          </div>

          <div class="form-field">
            <span class="form-label">主题皮肤</span>
            <div v-squash-track="{ itemSelector: '.avatar-skin-card', variant: 'accent-soft-bordered' }" class="avatar-skin-grid" role="radiogroup" aria-label="选择数字人皮肤">
              <button
                v-for="skin in skins"
                :key="skin.id"
                type="button"
                role="radio"
                class="avatar-skin-card"
                :class="{ active: skinId === skin.id }"
                :aria-checked="skinId === skin.id"
                :data-testid="`avatar-setting-skin-${skin.id}`"
                @click="emit('update:skinId', skin.id)"
              >
                <img :src="skin.fallbackImageUrl" :alt="skin.name" class="avatar-skin-thumb" />
                <span class="avatar-skin-card-meta">
                  <span class="avatar-skin-card-dot" :style="skinDotStyle(skin)" aria-hidden="true"></span>
                  <span>{{ skin.name }}</span>
                </span>
              </button>
            </div>
          </div>
        </div>

        <div class="form-section">
          <div class="form-section-head">
            <h3 class="form-section-title">音文同步朗读与语速</h3>
            <p class="form-section-desc">回答时根据真实音频播放进度同步显示文字与嘴型，音色已固定为你的专属克隆音色</p>
          </div>

          <div class="avatar-toggle-row">
            <div class="avatar-toggle-copy">
              <strong>回答自动同步朗读</strong>
              <small>开启后回答将在语音合成就绪时逐字同步展现与朗读</small>
            </div>
            <button
              type="button"
              role="switch"
              class="avatar-switch-pill"
              :class="{ 'is-active': autoSpeak }"
              :aria-checked="autoSpeak"
              data-testid="avatar-setting-autospeak"
              @click="emit('toggle-auto-speak')"
            >
              <span>{{ autoSpeak ? '已开启' : '已静音' }}</span>
            </button>
          </div>

          <div class="avatar-two-col">
            <div class="form-field">
              <span class="form-label">当前音色</span>
              <div class="avatar-locked-voice-pill" data-testid="avatar-setting-locked-voice">
                <Volume2 :size="13" aria-hidden="true" />
                <span>{{ LOCKED_CLONE_VOICE_LABEL }}</span>
              </div>
            </div>

            <div class="form-field">
              <span class="form-label">语速调节</span>
              <div v-squash-track="{ itemSelector: '.avatar-segment-btn', variant: 'accent-soft' }" class="avatar-segment-group" role="group" aria-label="语速调节">
                <button
                  v-for="opt in SPEECH_RATE_OPTIONS"
                  :key="opt"
                  type="button"
                  class="avatar-segment-btn"
                  :class="{ active: Math.abs(rate - opt) < 0.01 }"
                  :data-testid="`avatar-setting-rate-${opt}`"
                  @click="emit('update:rate', opt)"
                >
                  {{ opt }}x
                </button>
              </div>
            </div>
          </div>

          <div class="avatar-preview-row">
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="avatar-setting-preview-voice"
              @click="emit('preview-voice')"
            >
              <Volume2 :size="14" aria-hidden="true" />
              <span>{{ isSpeaking ? '重新试听' : '试听当前音色' }}</span>
            </button>
          </div>
        </div>

        <div class="form-section">
          <div class="form-section-head">
            <h3 class="form-section-title">交互动效与位置</h3>
          </div>

          <div class="avatar-toggle-row">
            <div class="avatar-toggle-copy">
              <strong>鼠标贴近与眼神注视</strong>
              <small>鼠标靠近人物时转向看向指针并轻盈凑近互动</small>
            </div>
            <button
              type="button"
              role="switch"
              class="avatar-switch-pill"
              :class="{ 'is-active': lookAtEnabled }"
              :aria-checked="lookAtEnabled"
              data-testid="avatar-setting-lookat"
              @click="emit('update:lookAtEnabled', !lookAtEnabled)"
            >
              <Eye :size="13" aria-hidden="true" />
              <span>{{ lookAtEnabled ? '开启' : '关闭' }}</span>
            </button>
          </div>

          <div class="avatar-reset-row">
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="avatar-setting-reset-pos"
              @click="emit('reset-position')"
            >
              <RotateCcw :size="13" aria-hidden="true" />
              <span>恢复右下角默认位置</span>
            </button>
            <button
              type="button"
              class="button button-ghost button-small"
              data-testid="avatar-setting-reset-all"
              @click="emit('reset-all')"
            >
              恢复全部默认设置
            </button>
          </div>
        </div>
      </div>

      <footer class="form-actions avatar-settings-foot">
        <button
          type="button"
          class="button button-dark"
          data-testid="avatar-setting-done"
          @click="emit('close')"
        >
          完成
        </button>
      </footer>
    </section>
  </SpringModal>
</template>

<style scoped>
.avatar-settings-card {
  width: min(620px, calc(100vw - 32px));
  max-height: min(88vh, 820px);
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.avatar-settings-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-soft);
  flex-shrink: 0;
}

.avatar-settings-title-wrap {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.avatar-settings-badge {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: var(--radius-sm);
  color: var(--accent-strong);
  background: var(--accent-soft);
  flex-shrink: 0;
}

.avatar-settings-title {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 700;
  line-height: 1.3;
}

.avatar-settings-subtitle {
  margin: 2px 0 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.4;
}

.avatar-settings-close {
  width: 32px;
  height: 32px;
  min-height: 32px;
  flex-shrink: 0;
}

.avatar-settings-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px;
  display: grid;
  gap: 14px;
  overscroll-behavior: contain;
}

.avatar-setting-input {
  width: 100%;
  min-height: 38px;
  padding: 7px 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font: inherit;
  font-size: var(--fs-small);
  outline: none;
  transition: border-color var(--motion-fast), box-shadow var(--motion-fast);
}

.avatar-setting-input:hover:not(:disabled, :focus) {
  border-color: var(--border-strong);
}

.avatar-setting-input:focus {
  border-color: var(--accent);
  box-shadow: var(--focus-ring-soft);
  outline: none;
}

.avatar-locked-voice-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 38px;
  padding: 7px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--border-focus) 32%, var(--border-default));
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  font-weight: 600;
}

.avatar-skin-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.avatar-skin-card {
  display: grid;
  justify-items: center;
  gap: 6px;
  padding: 8px 6px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion), box-shadow var(--motion);
}

.avatar-skin-card:hover {
  border-color: var(--border-focus);
}

.avatar-skin-card.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
  box-shadow: var(--shadow-xs);
}

.avatar-skin-thumb {
  width: 48px;
  height: 54px;
  object-fit: contain;
  display: block;
}

.avatar-skin-card-meta {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-caption);
  font-weight: 600;
}

.avatar-skin-card-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}

.avatar-two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.avatar-segment-group {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 3px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.avatar-segment-btn {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-height: 30px;
  padding: 4px 8px;
  color: var(--text-muted);
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
}

.avatar-segment-btn.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.avatar-preview-row,
.avatar-reset-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.avatar-toggle-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.avatar-toggle-copy {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.avatar-toggle-copy strong {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.avatar-toggle-copy small {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.avatar-switch-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  flex-shrink: 0;
}

.avatar-switch-pill.is-active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.avatar-settings-foot {
  padding: 12px 20px 14px;
  background: var(--surface);
  border-top: 1px solid var(--border-soft);
  flex-shrink: 0;
}

@media (max-width: 620px) {
  .avatar-skin-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .avatar-two-col {
    grid-template-columns: 1fr;
  }
}
</style>
