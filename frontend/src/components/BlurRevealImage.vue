<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type CSSProperties } from 'vue'
import { ImageOff } from '@lucide/vue'
import ShimmerSkeleton from './ShimmerSkeleton.vue'

type LoadStatus = 'loading' | 'loaded' | 'error'
type ImagePhase = 'blurred' | 'revealing' | 'settled'

const props = withDefaults(defineProps<{
  src: string
  alt: string
  width?: string | number
  height?: string | number
  aspectRatio?: string
  objectFit?: 'cover' | 'contain' | 'fill' | 'scale-down'
  radius?: string
  eager?: boolean
  blurPx?: number
  durationMs?: number
  fallbackText?: string
}>(), {
  width: undefined,
  height: undefined,
  aspectRatio: undefined,
  objectFit: 'cover',
  radius: 'var(--radius-sm)',
  eager: false,
  blurPx: 14,
  durationMs: 700,
  fallbackText: '图片暂无法加载',
})

const imgRef = ref<HTMLImageElement | null>(null)
const status = ref<LoadStatus>('loading')
const skeletonMounted = ref(true)
const skeletonExiting = ref(false)
const imgPhase = ref<ImagePhase>('blurred')
const loadEpoch = ref(0)
let handledEpoch = -1

let raf1: number | null = null
let raf2: number | null = null
let fallbackTimer: ReturnType<typeof setTimeout> | null = null
let settleTimer: ReturnType<typeof setTimeout> | null = null
let skeletonTimer: ReturnType<typeof setTimeout> | null = null

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function clearTimers(): void {
  if (raf1 !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(raf1)
  }
  if (raf2 !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(raf2)
  }
  raf1 = null
  raf2 = null
  if (fallbackTimer !== null) {
    clearTimeout(fallbackTimer)
    fallbackTimer = null
  }
  if (settleTimer !== null) {
    clearTimeout(settleTimer)
    settleTimer = null
  }
  if (skeletonTimer !== null) {
    clearTimeout(skeletonTimer)
    skeletonTimer = null
  }
}

function toSizeValue(val: string | number | undefined): string | undefined {
  if (val === undefined || val === '') return undefined
  return typeof val === 'number' ? `${val}px` : val
}

const containerStyle = computed<CSSProperties>(() => {
  const style: CSSProperties = {
    borderRadius: props.radius,
  }
  const w = toSizeValue(props.width)
  const h = toSizeValue(props.height)
  if (w) style.width = w
  if (h) style.height = h
  if (props.aspectRatio) style.aspectRatio = props.aspectRatio
  return style
})

const imgStyle = computed<CSSProperties>(() => {
  const base: CSSProperties = {
    objectFit: props.objectFit,
  }
  if (imgPhase.value === 'settled') {
    return base
  }
  if (imgPhase.value === 'blurred') {
    return {
      ...base,
      filter: `blur(${Math.max(0, props.blurPx)}px)`,
      opacity: '0.18',
      willChange: 'filter, opacity',
      transition: 'none',
    }
  }
  const duration = Math.max(0, props.durationMs)
  const opacityDuration = Math.max(120, Math.round(duration * 0.6))
  return {
    ...base,
    filter: 'blur(0px)',
    opacity: '1',
    willChange: 'filter, opacity',
    transition: `filter ${duration}ms cubic-bezier(0.22, 1, 0.36, 1), opacity ${opacityDuration}ms cubic-bezier(0.22, 1, 0.36, 1)`,
  }
})

function settleImageReveal(epoch: number): void {
  if (epoch !== loadEpoch.value) return
  if (settleTimer !== null) {
    clearTimeout(settleTimer)
    settleTimer = null
  }
  imgPhase.value = 'settled'
}

function handleImageLoaded(epoch = loadEpoch.value): void {
  if (epoch !== loadEpoch.value || handledEpoch === epoch) return
  handledEpoch = epoch
  status.value = 'loaded'

  if (prefersReducedMotion() || props.durationMs <= 0 || props.blurPx <= 0) {
    skeletonMounted.value = false
    skeletonExiting.value = false
    imgPhase.value = 'settled'
    return
  }

  skeletonExiting.value = true
  skeletonTimer = setTimeout(() => {
    skeletonTimer = null
    if (epoch === loadEpoch.value) {
      skeletonMounted.value = false
      skeletonExiting.value = false
    }
  }, 220)

  imgPhase.value = 'blurred'
  const enterRevealing = () => {
    if (epoch !== loadEpoch.value) return
    imgPhase.value = 'revealing'
    settleTimer = setTimeout(() => settleImageReveal(epoch), Math.max(0, props.durationMs) + 48)
  }

  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    raf1 = window.requestAnimationFrame(() => {
      raf1 = null
      raf2 = window.requestAnimationFrame(() => {
        raf2 = null
        enterRevealing()
      })
    })
  } else {
    fallbackTimer = setTimeout(() => {
      fallbackTimer = null
      enterRevealing()
    }, 16)
  }
}

function handleImageError(epoch = loadEpoch.value): void {
  if (epoch !== loadEpoch.value) return
  clearTimers()
  status.value = 'error'
  skeletonMounted.value = false
  skeletonExiting.value = false
  imgPhase.value = 'settled'
}

function onImgTransitionEnd(event: TransitionEvent): void {
  if (imgPhase.value !== 'revealing') return
  if (event.target !== imgRef.value) return
  if (event.propertyName === 'filter') {
    settleImageReveal(loadEpoch.value)
  }
}

async function resetAndProbe(): Promise<void> {
  clearTimers()
  const epoch = ++loadEpoch.value
  handledEpoch = -1

  if (!props.src?.trim()) {
    handleImageError(epoch)
    return
  }

  status.value = 'loading'
  skeletonMounted.value = true
  skeletonExiting.value = false
  imgPhase.value = prefersReducedMotion() || props.durationMs <= 0 ? 'settled' : 'blurred'

  await nextTick()
  if (epoch !== loadEpoch.value) return
  const el = imgRef.value
  if (el && el.complete && el.naturalWidth > 0) {
    handleImageLoaded(epoch)
  }
}

watch(() => props.src, () => {
  void resetAndProbe()
})

onMounted(() => {
  void resetAndProbe()
})

onBeforeUnmount(clearTimers)
</script>

<template>
  <figure
    class="blur-reveal-image"
    :class="`is-${status}`"
    :style="containerStyle"
    :data-image-status="status"
    :data-blur-phase="imgPhase"
  >
    <div
      v-if="skeletonMounted && status !== 'error'"
      class="blur-reveal-image-skeleton"
      :class="{ 'is-exiting': skeletonExiting }"
      aria-hidden="true"
    >
      <ShimmerSkeleton shape="rect" width="100%" height="100%" radius="0" />
    </div>

    <div
      v-if="status === 'error'"
      class="blur-reveal-image-fallback"
      role="img"
      :aria-label="alt || fallbackText"
    >
      <ImageOff :size="20" aria-hidden="true" />
      <span>{{ fallbackText }}</span>
    </div>

    <img
      v-else
      ref="imgRef"
      class="blur-reveal-image-img"
      :src="src"
      :alt="alt"
      :loading="eager ? 'eager' : 'lazy'"
      decoding="async"
      :style="imgStyle"
      @load="handleImageLoaded(loadEpoch)"
      @error="handleImageError(loadEpoch)"
      @transitionend="onImgTransitionEnd"
    />
  </figure>
</template>

<style scoped>
.blur-reveal-image {
  position: relative;
  display: block;
  margin: 0;
  min-width: 0;
  overflow: hidden;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.blur-reveal-image-skeleton {
  position: absolute;
  inset: 0;
  z-index: 2;
  opacity: 1;
  transition: opacity 220ms var(--ease-out-expo, cubic-bezier(0.22, 1, 0.36, 1));
  pointer-events: none;
}

.blur-reveal-image-skeleton.is-exiting {
  opacity: 0;
}

.blur-reveal-image-img {
  display: block;
  width: 100%;
  height: 100%;
}

.blur-reveal-image-fallback {
  display: grid;
  place-content: center;
  justify-items: center;
  gap: 6px;
  width: 100%;
  height: 100%;
  min-height: 96px;
  padding: 16px;
  color: var(--text-muted);
  background: var(--surface-soft);
  font-size: 12px;
  text-align: center;
}

@media (prefers-reduced-motion: reduce) {
  .blur-reveal-image-skeleton {
    transition: none;
  }
  .blur-reveal-image-img {
    filter: none;
    opacity: 1;
    transition: none;
  }
}
</style>
