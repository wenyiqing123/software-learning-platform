<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ArrowUp } from '@lucide/vue'

const props = withDefaults(
  defineProps<{
    /** 是否启用（如登录页关闭） */
    enabled?: boolean
    /** 滚动超过多少像素后浮现胶囊 */
    threshold?: number
    /** 避让右下角教师答复 Toast */
    avoidBottomToast?: boolean
    /** 避让默认右下角停靠的番茄专注浮窗（none / pill / card） */
    avoidFocusMode?: 'none' | 'pill' | 'card'
    /** 处于 AI 助教页面（避让底部输入胶囊） */
    isOnTutor?: boolean
  }>(),
  {
    enabled: true,
    threshold: 260,
    avoidBottomToast: false,
    avoidFocusMode: 'none',
    isOnTutor: false,
  },
)

const scrollY = ref(0)
const scrollRatio = ref(0)
const isFullscreen = ref(false)
const viewportW = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)

let rafId: number | null = null
let fullscreenObserver: MutationObserver | null = null

const RING_RADIUS = 8
const RING_CIRCUMFERENCE = 2 * Math.PI * RING_RADIUS

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function readScrollState() {
  if (typeof window === 'undefined' || typeof document === 'undefined') return
  const docEl = document.documentElement
  const top = Math.max(0, window.scrollY || docEl.scrollTop || 0)
  const maxScroll = Math.max(0, docEl.scrollHeight - window.innerHeight)
  scrollY.value = top
  scrollRatio.value = maxScroll > 2 ? Math.min(1, top / maxScroll) : 0
  viewportW.value = window.innerWidth
  isFullscreen.value = docEl.classList.contains('has-fullscreen')
    || Boolean(document.querySelector('.visualization-viewport.is-fullscreen'))
}

function scheduleRead() {
  if (typeof window === 'undefined') return
  if (typeof window.requestAnimationFrame !== 'function') {
    readScrollState()
    return
  }
  if (rafId !== null) return
  let completed = false
  const handle = window.requestAnimationFrame(() => {
    completed = true
    rafId = null
    readScrollState()
  })
  if (!completed) rafId = handle
}

const isVisible = computed(() => props.enabled && !isFullscreen.value && scrollY.value >= props.threshold)

const ringDashOffset = computed(() => (RING_CIRCUMFERENCE * (1 - scrollRatio.value)).toFixed(2))

/** 按页面右下角已存在的悬浮层动态计算垂直避让偏移，避免重叠遮挡 */
const dynamicBottomStyle = computed<Record<string, string>>(() => {
  const isCompact = viewportW.value <= 620
  let bottomPx = isCompact ? 74 : 24
  if (props.avoidBottomToast) {
    bottomPx = isCompact ? 152 : 108
  } else if (props.isOnTutor) {
    bottomPx = isCompact ? 136 : 96
  }
  if (props.avoidFocusMode === 'pill') {
    bottomPx += 56
  } else if (props.avoidFocusMode === 'card') {
    bottomPx += 224
  }
  return isCompact
    ? { bottom: `calc(${bottomPx}px + env(safe-area-inset-bottom, 0px))` }
    : { bottom: `${bottomPx}px` }
})

function scrollToTop() {
  if (typeof window === 'undefined') return
  const behavior: ScrollBehavior = prefersReducedMotion() ? 'auto' : 'smooth'
  try {
    window.scrollTo?.({ top: 0, left: 0, behavior })
  } catch {
    window.scrollTo?.(0, 0)
  }
}

onMounted(() => {
  readScrollState()
  if (typeof window !== 'undefined') {
    window.addEventListener('scroll', scheduleRead, { passive: true })
    window.addEventListener('resize', scheduleRead, { passive: true })
  }
  if (typeof MutationObserver === 'function' && typeof document !== 'undefined') {
    fullscreenObserver = new MutationObserver(scheduleRead)
    fullscreenObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
  }
})

onBeforeUnmount(() => {
  if (rafId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
  if (typeof window !== 'undefined') {
    window.removeEventListener('scroll', scheduleRead)
    window.removeEventListener('resize', scheduleRead)
  }
  fullscreenObserver?.disconnect()
  fullscreenObserver = null
})
</script>

<template>
  <Teleport to="body">
    <Transition name="back-top-pop">
      <button
        v-if="isVisible"
        type="button"
        class="back-to-top-capsule no-print"
        :style="dynamicBottomStyle"
        aria-label="返回页面顶部"
        title="返回顶部"
        data-testid="back-to-top-capsule"
        @click="scrollToTop"
      >
        <span class="back-to-top-ring" aria-hidden="true">
          <svg class="back-to-top-svg" viewBox="0 0 22 22" width="22" height="22">
            <circle class="back-to-top-track" cx="11" cy="11" :r="RING_RADIUS" />
            <circle
              class="back-to-top-progress"
              cx="11"
              cy="11"
              :r="RING_RADIUS"
              :stroke-dasharray="RING_CIRCUMFERENCE.toFixed(2)"
              :stroke-dashoffset="ringDashOffset"
            />
          </svg>
          <ArrowUp class="back-to-top-arrow" :size="12" />
        </span>
        <span class="back-to-top-label">顶部</span>
      </button>
    </Transition>
  </Teleport>
</template>

<style scoped>
.back-to-top-capsule {
  position: fixed;
  right: 22px;
  bottom: 24px;
  z-index: var(--z-floating);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 38px;
  padding: 6px 13px 6px 8px;
  color: var(--text);
  background: color-mix(in srgb, var(--surface) 92%, transparent);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  box-shadow: var(--shadow-md);
  backdrop-filter: blur(8px);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion), box-shadow var(--motion), transform 180ms var(--ease-out-expo), bottom 220ms var(--ease-out-expo);
}

.back-to-top-capsule:hover {
  color: var(--accent-strong);
  background: var(--surface);
  border-color: var(--border-focus);
  box-shadow: var(--shadow-lg);
}

.back-to-top-capsule:focus-visible {
  outline: none;
  box-shadow: var(--focus-ring), var(--shadow-md);
}

.back-to-top-ring {
  position: relative;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.back-to-top-svg {
  position: absolute;
  inset: 0;
  transform: rotate(-90deg);
}

.back-to-top-track,
.back-to-top-progress {
  fill: none;
  stroke-width: 1.8;
}

.back-to-top-track {
  stroke: var(--border-soft);
}

.back-to-top-progress {
  stroke: var(--accent);
  stroke-linecap: round;
  transition: stroke-dashoffset 120ms ease-out;
}

.back-to-top-arrow {
  position: relative;
  z-index: 1;
  color: var(--accent-strong);
  transition: transform 180ms var(--ease-out-expo);
}

.back-to-top-label {
  line-height: 1;
}

.back-top-pop-leave-active {
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .back-to-top-capsule:hover {
    transform: translateY(-2px);
  }
  .back-to-top-capsule:hover .back-to-top-arrow {
    transform: translateY(-1px);
  }
  .back-to-top-capsule:not(:disabled):active {
    scale: 0.96;
  }
  .back-top-pop-enter-active {
    transition: opacity 180ms ease-out, transform 220ms var(--ease-out-expo);
  }
  .back-top-pop-leave-active {
    transition: opacity 140ms ease-in, transform 150ms ease-in;
  }
  .back-top-pop-enter-from,
  .back-top-pop-leave-to {
    opacity: 0;
    transform: translateY(10px) scale(0.96);
  }
}

@media (prefers-reduced-motion: reduce) {
  .back-to-top-capsule,
  .back-to-top-progress,
  .back-to-top-arrow {
    transition: none;
  }
  .back-top-pop-enter-active,
  .back-top-pop-leave-active {
    transition: opacity 120ms ease;
  }
  .back-top-pop-enter-from,
  .back-top-pop-leave-to {
    opacity: 0;
  }
}

@media (max-width: 620px) {
  .back-to-top-capsule {
    right: 14px;
    min-height: 36px;
    padding: 6px 10px 6px 7px;
  }
}

@media print {
  .back-to-top-capsule {
    display: none;
  }
}
</style>
