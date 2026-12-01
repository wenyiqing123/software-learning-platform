<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  allocateModalId,
  getModalCardFocusableElements,
  registerModal,
  unregisterModal,
} from '../domain/springModalManager'
import {
  extractCurrentOpacity,
  extractCurrentScale,
  runSpringModalEnter,
  runSpringModalLeave,
  SPRING_MODAL_CONFIG,
  type SpringModalMotionHandle,
} from '../domain/springModalMotion'

const props = withDefaults(defineProps<{
  open: boolean
  teleported?: boolean
  zIndex?: number
  align?: 'center' | 'top'
  closeOnBackdrop?: boolean
  closeOnEsc?: boolean
  busy?: boolean
  lockScroll?: boolean
  backdropClass?: string
  backdropTestId?: string
  initialFocus?: (() => HTMLElement | null) | null
}>(), {
  teleported: true,
  zIndex: 1150,
  align: 'center',
  closeOnBackdrop: true,
  closeOnEsc: true,
  busy: false,
  lockScroll: true,
  backdropClass: '',
  backdropTestId: undefined,
  initialFocus: null,
})

const emit = defineEmits<{
  close: []
  'after-enter': []
  'after-leave': []
}>()

const modalId = allocateModalId()

const backdropRef = ref<HTMLElement | null>(null)
const scrimRef = ref<HTMLElement | null>(null)
const rendered = ref(Boolean(props.open))
const phase = ref<'closed' | 'entering' | 'open' | 'leaving'>(props.open ? 'entering' : 'closed')
const isNested = ref(false)

let mounted = false
let motionEpoch = 0
let activeMotion: SpringModalMotionHandle | null = null
let prevFocusedEl: HTMLElement | null = null

function getDialogCardElement(): HTMLElement | null {
  const backdrop = backdropRef.value
  if (!backdrop) return null
  const roleDialog = backdrop.querySelector<HTMLElement>('[role="dialog"]')
  if (roleDialog) return roleDialog
  for (const child of Array.from(backdrop.children)) {
    if (child instanceof HTMLElement && child !== scrimRef.value) {
      return child
    }
  }
  return null
}

function getTargetBackdropOpacity(): number {
  return isNested.value
    ? SPRING_MODAL_CONFIG.nestedBackdropOpacity
    : SPRING_MODAL_CONFIG.backdropOpacity
}

function capturePreviousFocus() {
  if (prevFocusedEl || typeof document === 'undefined') return
  const current = document.activeElement
  prevFocusedEl = current instanceof HTMLElement ? current : null
}

function restorePreviousFocus() {
  const target = prevFocusedEl
  prevFocusedEl = null
  if (!target || typeof target.focus !== 'function') return
  if (typeof target.isConnected === 'boolean' && !target.isConnected) return
  try {
    target.focus({ preventScroll: true })
  } catch {
    target.focus()
  }
}

function focusElementSafely(target: HTMLElement | null | undefined) {
  if (!target || typeof target.focus !== 'function') return
  try {
    target.focus({ preventScroll: true })
  } catch {
    target.focus()
  }
}

async function applyInitialFocus(epoch: number) {
  await nextTick()
  if (!mounted || !props.open || epoch !== motionEpoch) return

  const customTarget = props.initialFocus?.()
  if (customTarget) {
    focusElementSafely(customTarget)
    return
  }

  const card = getDialogCardElement()
  if (!card) return
  const focusables = getModalCardFocusableElements(card)
  if (focusables.length > 0) {
    focusElementSafely(focusables[0])
    return
  }
  if (card.tabIndex < 0) card.tabIndex = -1
  focusElementSafely(card)
}

function registerInModalStack() {
  const depth = registerModal({
    id: modalId,
    lockScroll: props.lockScroll,
    getContainer: getDialogCardElement,
    onDepthChange: (nextDepth) => {
      isNested.value = nextDepth > 0
    },
    onEscape: () => {
      if (!props.open || props.busy || !props.closeOnEsc) {
        return Boolean(props.open && props.busy)
      }
      emit('close')
      return true
    },
  })
  isNested.value = depth > 0
}

function onBackdropClick() {
  if (!props.open || props.busy || !props.closeOnBackdrop) return
  emit('close')
}

async function startEnterMotion(epoch: number) {
  await nextTick()
  if (!mounted || !props.open || epoch !== motionEpoch) return

  const scrim = scrimRef.value
  const card = getDialogCardElement()

  const wasLeaving = phase.value === 'leaving' && activeMotion !== null
  const fromScrimOpacity = wasLeaving
    ? extractCurrentOpacity(scrim, 0)
    : 0
  const fromCardOpacity = wasLeaving
    ? extractCurrentOpacity(card, 0)
    : 0
  const fromScale = wasLeaving
    ? extractCurrentScale(card, SPRING_MODAL_CONFIG.enterFromScale)
    : SPRING_MODAL_CONFIG.enterFromScale

  activeMotion?.cancel()
  activeMotion = null

  if (!props.open || epoch !== motionEpoch) return
  phase.value = 'entering'

  void applyInitialFocus(epoch)

  const handle = runSpringModalEnter(scrim, card, {
    targetBackdropOpacity: getTargetBackdropOpacity(),
    fromScrimOpacity,
    fromCardOpacity,
    fromScale,
    onFinish: () => {
      if (epoch !== motionEpoch || !props.open) return
      if (scrim) scrim.style.opacity = ''
      activeMotion = null
      phase.value = 'open'
      emit('after-enter')
    },
  })
  if (phase.value === 'entering') {
    activeMotion = handle
  }
}

function startLeaveMotion(epoch: number) {
  unregisterModal(modalId)
  restorePreviousFocus()

  if (!rendered.value) {
    activeMotion?.cancel()
    activeMotion = null
    phase.value = 'closed'
    return
  }

  const scrim = scrimRef.value
  const card = getDialogCardElement()
  const fromScrimOpacity = extractCurrentOpacity(scrim, getTargetBackdropOpacity())
  const fromCardOpacity = extractCurrentOpacity(card, 1)
  const fromScale = extractCurrentScale(card, 1)

  activeMotion?.cancel()
  activeMotion = null
  phase.value = 'leaving'

  const handle = runSpringModalLeave(scrim, card, {
    fromScrimOpacity,
    fromCardOpacity,
    fromScale,
    onFinish: () => {
      if (epoch !== motionEpoch || props.open) return
      activeMotion = null
      rendered.value = false
      phase.value = 'closed'
      emit('after-leave')
    },
  })
  if (phase.value === 'leaving') {
    activeMotion = handle
  }
}

watch(
  () => props.open,
  (isOpen, prevOpen) => {
    if (isOpen === prevOpen && mounted) return
    motionEpoch += 1
    const epoch = motionEpoch

    if (isOpen) {
      capturePreviousFocus()
      registerInModalStack()
      rendered.value = true
      if (mounted) {
        void startEnterMotion(epoch)
      }
    } else if (prevOpen !== undefined || rendered.value) {
      startLeaveMotion(epoch)
    }
  },
  { immediate: true, flush: 'sync' },
)

onMounted(() => {
  mounted = true
  if (props.open) {
    const epoch = motionEpoch
    void startEnterMotion(epoch)
  }
})

onBeforeUnmount(() => {
  mounted = false
  motionEpoch += 1
  activeMotion?.cancel()
  activeMotion = null
  unregisterModal(modalId)
  restorePreviousFocus()
})
</script>

<template>
  <Teleport to="body" :disabled="!teleported">
    <div
      v-if="rendered"
      ref="backdropRef"
      class="spring-modal-backdrop"
      :class="[
        align === 'top' ? 'spring-modal-align-top' : 'spring-modal-align-center',
        backdropClass,
        { 'is-leaving': phase === 'leaving', 'is-nested': isNested },
      ]"
      :style="{ zIndex }"
      :data-testid="backdropTestId"
      :data-modal-state="phase"
      @click.self="onBackdropClick"
    >
      <div ref="scrimRef" class="spring-modal-scrim" aria-hidden="true"></div>
      <slot />
    </div>
  </Teleport>
</template>
