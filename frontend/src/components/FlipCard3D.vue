<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'

defineOptions({
  name: 'FlipCard3D',
})

const props = withDefaults(defineProps<{
  /** 受控翻转状态（传入布尔值启用 v-model:flipped 受控模式；不传走非受控模式） */
  flipped?: boolean
  /** 非受控模式初始是否处于背面 */
  defaultFlipped?: boolean
  /** 禁用交互与键盘翻面 */
  disabled?: boolean
  /** 切卡防答案泄露的瞬时复位键值，变更时跳过动画立即归位正面 */
  instantResetKey?: string | number
  /** 正面朝向时的无障碍读屏文案 */
  ariaLabelFront?: string
  /** 背面朝向时的无障碍读屏文案 */
  ariaLabelBack?: string
  /** 自定义透视视距 CSS 值（如 '1100px'） */
  perspective?: string
  /** 透传给最外层交互舞台的 data-testid */
  surfaceTestId?: string
  /** 透传给正面容器的 data-testid */
  frontTestId?: string
  /** 透传给背面容器的 data-testid */
  backTestId?: string
}>(), {
  flipped: undefined,
  defaultFlipped: false,
  disabled: false,
  instantResetKey: undefined,
  ariaLabelFront: '卡片正面：点击或按回车键翻面查看详情',
  ariaLabelBack: '卡片背面：点击或按回车键翻回正面',
  perspective: undefined,
  surfaceTestId: undefined,
  frontTestId: undefined,
  backTestId: undefined,
})

const emit = defineEmits<{
  'update:flipped': [value: boolean]
  flip: [value: boolean]
}>()

const INTERACTIVE_SELECTOR = 'button, a, input, textarea, select, label, summary, [role="link"], [contenteditable="true"], [data-no-flip]'

const stageRef = ref<HTMLElement | null>(null)
const frontFaceRef = ref<HTMLElement | null>(null)
const backFaceRef = ref<HTMLElement | null>(null)

const internalFlipped = ref(props.defaultFlipped)
const isAnimating = ref(false)
const isInstant = ref(false)

let animateFallbackTimer: ReturnType<typeof setTimeout> | null = null
let instantRaf1: number | null = null
let instantRaf2: number | null = null
let instantFallbackTimer: ReturnType<typeof setTimeout> | null = null

const isControlled = computed(() => props.flipped !== undefined)
const isFlipped = computed(() => (isControlled.value ? Boolean(props.flipped) : internalFlipped.value))

const currentAriaLabel = computed(() => (isFlipped.value ? props.ariaLabelBack : props.ariaLabelFront))

const stageStyle = computed(() => {
  if (!props.perspective) return undefined
  return { '--flip-perspective': props.perspective }
})

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function clearAnimatingTimers() {
  if (animateFallbackTimer !== null) {
    clearTimeout(animateFallbackTimer)
    animateFallbackTimer = null
  }
}

function clearInstantTimers() {
  if (typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    if (instantRaf1 !== null) window.cancelAnimationFrame(instantRaf1)
    if (instantRaf2 !== null) window.cancelAnimationFrame(instantRaf2)
  }
  instantRaf1 = null
  instantRaf2 = null
  if (instantFallbackTimer !== null) {
    clearTimeout(instantFallbackTimer)
    instantFallbackTimer = null
  }
}

function stopAnimating() {
  clearAnimatingTimers()
  isAnimating.value = false
}

function startAnimating() {
  if (isInstant.value || prefersReducedMotion()) {
    stopAnimating()
    return
  }
  clearAnimatingTimers()
  isAnimating.value = true
  // 若 transitionend 在极端环境或降级样式下未触发，650ms 后兜底释放合成层
  animateFallbackTimer = setTimeout(() => {
    animateFallbackTimer = null
    isAnimating.value = false
  }, 650)
}

function reclaimFocusIfHidden(nextFlipped: boolean) {
  if (typeof document === 'undefined') return
  const active = document.activeElement
  if (!active || active === stageRef.value) return
  const hidingFace = nextFlipped ? frontFaceRef.value : backFaceRef.value
  if (hidingFace && hidingFace.contains(active)) {
    stageRef.value?.focus?.({ preventScroll: true })
  }
}

function setFlippedState(next: boolean, triggerAnimation = true) {
  if (next === isFlipped.value) return
  reclaimFocusIfHidden(next)
  if (!isControlled.value) {
    internalFlipped.value = next
  }
  if (triggerAnimation && !isInstant.value) {
    startAnimating()
  }
  emit('update:flipped', next)
  emit('flip', next)
}

function toggle() {
  if (props.disabled) return
  setFlippedState(!isFlipped.value, true)
}

function isInteractiveTarget(target: EventTarget | null): boolean {
  if (!(target instanceof Element)) return false
  const hit = target.closest(INTERACTIVE_SELECTOR)
  return Boolean(hit && hit !== stageRef.value)
}

function hasActiveTextSelection(): boolean {
  if (typeof window === 'undefined' || typeof window.getSelection !== 'function') return false
  try {
    return Boolean(window.getSelection()?.toString().trim())
  } catch {
    return false
  }
}

function onStageClick(event: MouseEvent) {
  if (props.disabled) return
  if (isInteractiveTarget(event.target)) return
  if (hasActiveTextSelection()) return
  toggle()
}

function onStageKeydown(event: KeyboardEvent) {
  if (props.disabled) return
  if (isInteractiveTarget(event.target)) return
  if (event.key === 'Enter' || event.key === ' ' || event.code === 'Space') {
    event.preventDefault()
    event.stopPropagation()
    toggle()
  }
}

function onInnerTransitionEnd(event: TransitionEvent) {
  if (event.target !== event.currentTarget) return
  if (event.propertyName === 'transform') {
    stopAnimating()
  }
}

function releaseInstantNextFrame() {
  clearInstantTimers()
  const release = () => {
    clearInstantTimers()
    isInstant.value = false
  }
  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    instantRaf1 = window.requestAnimationFrame(() => {
      instantRaf1 = null
      instantRaf2 = window.requestAnimationFrame(() => {
        instantRaf2 = null
        release()
      })
    })
    // 在部分后台标签页或未调度 rAF 的测试环境中 32ms 后兜底恢复过渡
    instantFallbackTimer = setTimeout(release, 32)
  } else {
    instantFallbackTimer = setTimeout(release, 32)
  }
}

watch(
  isFlipped,
  (next, prev) => {
    if (next === prev) return
    reclaimFocusIfHidden(next)
    if (!isInstant.value) {
      startAnimating()
    }
  },
  { flush: 'sync' },
)

watch(
  () => props.instantResetKey,
  (next, prev) => {
    if (prev === undefined || next === prev) return
    stopAnimating()
    isInstant.value = true
    if (isFlipped.value) {
      reclaimFocusIfHidden(false)
      if (!isControlled.value) {
        internalFlipped.value = false
      }
      emit('update:flipped', false)
      emit('flip', false)
    }
    releaseInstantNextFrame()
  },
  { flush: 'sync' },
)

onBeforeUnmount(() => {
  clearAnimatingTimers()
  clearInstantTimers()
})
</script>

<template>
  <div
    ref="stageRef"
    class="flip-card-stage"
    :class="{
      'is-flipped': isFlipped,
      'is-animating': isAnimating,
      'is-instant': isInstant,
      'is-disabled': disabled,
    }"
    role="button"
    :tabindex="disabled ? -1 : 0"
    :aria-pressed="isFlipped"
    :aria-disabled="disabled ? 'true' : undefined"
    :aria-label="currentAriaLabel"
    :data-testid="surfaceTestId || undefined"
    :style="stageStyle"
    @click="onStageClick"
    @keydown="onStageKeydown"
  >
    <div
      class="flip-card-inner"
      :class="{
        'is-flipped': isFlipped,
        'is-animating': isAnimating,
        'is-instant': isInstant,
      }"
      @transitionend="onInnerTransitionEnd"
    >
      <div
        ref="frontFaceRef"
        class="flip-card-face flip-card-face-front"
        :class="{ 'is-hidden-face': isFlipped }"
        :aria-hidden="isFlipped ? 'true' : 'false'"
        :inert="isFlipped || undefined"
        :data-testid="frontTestId || undefined"
      >
        <slot name="front" :flipped="isFlipped" :toggle="toggle" />
      </div>

      <div
        ref="backFaceRef"
        class="flip-card-face flip-card-face-back"
        :class="{ 'is-hidden-face': !isFlipped }"
        :aria-hidden="!isFlipped ? 'true' : 'false'"
        :inert="!isFlipped || undefined"
        :data-testid="backTestId || undefined"
      >
        <slot name="back" :flipped="isFlipped" :toggle="toggle" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.flip-card-stage {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-width: 0;
  perspective: var(--flip-perspective, 1100px);
  touch-action: manipulation;
  -webkit-tap-highlight-color: transparent;
  cursor: pointer;
  border-radius: var(--flip-radius, var(--radius-md));
  outline: none;
}

.flip-card-stage.is-disabled {
  cursor: default;
}

.flip-card-stage:focus-visible {
  box-shadow: var(--focus-ring);
}

.flip-card-inner {
  flex: 1 1 auto;
  display: grid;
  width: 100%;
  height: 100%;
  min-width: 0;
  transform-style: preserve-3d;
  -webkit-transform-style: preserve-3d;
  transform-origin: center center;
  transform: rotateY(0deg);
  transition: transform 560ms var(--ease-out-expo);
}

.flip-card-inner.is-flipped {
  transform: rotateY(180deg);
}

.flip-card-inner.is-animating {
  will-change: transform;
}

.flip-card-inner.is-instant {
  transition: none;
}

.flip-card-face {
  grid-area: 1 / 1;
  width: 100%;
  min-width: 0;
  min-height: 100%;
  display: flex;
  flex-direction: column;
  backface-visibility: hidden;
  -webkit-backface-visibility: hidden;
  background: var(--flip-surface, var(--surface));
  border: 1px solid var(--flip-border, var(--border-default));
  border-radius: var(--flip-radius, var(--radius-md));
  box-shadow: var(--flip-shadow, var(--shadow-sm));
  overflow-wrap: anywhere;
  transition: border-color var(--motion), box-shadow 260ms var(--ease-out-expo);
}

.flip-card-stage:not(.is-disabled):hover .flip-card-face {
  border-color: var(--border-focus);
}

.flip-card-stage.is-animating .flip-card-face {
  box-shadow: var(--shadow-md);
}

.flip-card-face-front {
  transform: rotateY(0deg) translateZ(1px);
  padding: var(--flip-padding, 24px);
}

.flip-card-face-back {
  transform: rotateY(180deg) translateZ(1px);
  background: var(--flip-back-surface, var(--surface-soft));
  padding: var(--flip-padding, 24px);
}

.flip-card-face.is-hidden-face {
  pointer-events: none;
}

.flip-card-stage.is-instant .flip-card-face {
  transition: none;
}

@media (max-width: 640px) {
  .flip-card-stage {
    perspective: var(--flip-perspective, 960px);
  }
}

@media (prefers-reduced-motion: reduce) {
  .flip-card-stage {
    perspective: none;
  }

  .flip-card-inner,
  .flip-card-inner.is-flipped,
  .flip-card-inner.is-animating {
    transform: none;
    transition: none;
    will-change: auto;
  }

  .flip-card-face,
  .flip-card-face-front,
  .flip-card-face-back {
    transform: none;
    backface-visibility: visible;
    -webkit-backface-visibility: visible;
    opacity: 1;
    visibility: visible;
    transition: opacity 180ms ease, border-color var(--motion);
  }

  .flip-card-face.is-hidden-face {
    opacity: 0;
    visibility: hidden;
    pointer-events: none;
  }
}
</style>
