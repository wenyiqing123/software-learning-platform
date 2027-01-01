<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { vSquashTrack, type SquashTrackBindingValue } from '../directives/vSquashTrack'

const props = withDefaults(defineProps<{
  /** 可选外部受控开关状态（配合 v-model:open 使用） */
  open?: boolean
  /** 是否开启悬停展开（桌面鼠标交互默认开启） */
  openOnHover?: boolean
  /** 悬停触发防误触延迟（毫秒），推荐 80~120ms */
  openDelay?: number
  /** 移出防误关延迟（毫秒），推荐 180~240ms */
  closeDelay?: number
  /** 下拉面板对齐方向 */
  align?: 'start' | 'end'
  /** 追加在面板上的样式类 */
  menuClass?: string
  /** 面板无障碍角色，默认 menu */
  menuRole?: string
  /** 面板无障碍标签 */
  menuLabel?: string
  /** 可选面板 data-testid */
  menuTestId?: string
  /** 可选菜单项 Squash & Stretch 跟随滑块配置 */
  menuSquash?: SquashTrackBindingValue
  /** 是否禁用交互 */
  disabled?: boolean
}>(), {
  open: undefined,
  openOnHover: true,
  openDelay: 100,
  closeDelay: 210,
  align: 'start',
  menuClass: '',
  menuRole: 'menu',
  menuLabel: undefined,
  menuTestId: undefined,
  menuSquash: false,
  disabled: false,
})

const emit = defineEmits<{
  'update:open': [value: boolean]
  open: []
  close: []
}>()

const rootRef = ref<HTMLElement | null>(null)
const panelRef = ref<HTMLElement | null>(null)
const internalOpen = ref(false)

let openTimer: ReturnType<typeof setTimeout> | null = null
let closeTimer: ReturnType<typeof setTimeout> | null = null
let openedByHover = false
let openedAt = 0
let lastPointerType = 'mouse'

const isOpen = computed({
  get: () => (props.open !== undefined ? props.open : internalOpen.value),
  set: (value: boolean) => {
    const prev = props.open !== undefined ? props.open : internalOpen.value
    internalOpen.value = value
    emit('update:open', value)
    if (value && !prev) emit('open')
    if (!value && prev) emit('close')
  },
})

function clearTimers() {
  if (openTimer !== null) {
    clearTimeout(openTimer)
    openTimer = null
  }
  if (closeTimer !== null) {
    clearTimeout(closeTimer)
    closeTimer = null
  }
}

function openNow(viaHover = false) {
  if (props.disabled) return
  clearTimers()
  openedByHover = viaHover
  openedAt = Date.now()
  if (!isOpen.value) {
    isOpen.value = true
  }
}

function closeNow() {
  clearTimers()
  openedByHover = false
  if (isOpen.value) {
    isOpen.value = false
  }
}

function toggleNow() {
  if (props.disabled) return
  if (isOpen.value) {
    // 鼠标刚经过 hover 展开随即点击时固定菜单，防止瞬间闪开闪关
    if (openedByHover && Date.now() - openedAt < 350) {
      openedByHover = false
      clearTimers()
      return
    }
    closeNow()
  } else {
    openNow(false)
  }
}

function onPointerDown(event: PointerEvent) {
  lastPointerType = event.pointerType || 'mouse'
}

function onMouseEnter() {
  clearTimers()
  if (!props.openOnHover || props.disabled || lastPointerType === 'touch') return
  if (isOpen.value) return
  if (props.openDelay <= 0) {
    openNow(true)
    return
  }
  openTimer = setTimeout(() => {
    openTimer = null
    openNow(true)
  }, props.openDelay)
}

function onMouseLeave() {
  if (openTimer !== null) {
    clearTimeout(openTimer)
    openTimer = null
  }
  if (!isOpen.value) return
  if (props.closeDelay <= 0) {
    closeNow()
    return
  }
  closeTimer = setTimeout(() => {
    closeTimer = null
    closeNow()
  }, props.closeDelay)
}

function getFocusableMenuItems(): HTMLElement[] {
  const panel = panelRef.value
  if (!panel) return []
  return Array.from(
    panel.querySelectorAll<HTMLElement>('[role="menuitem"]:not(:disabled), a[href]:not([aria-disabled="true"]), button:not(:disabled)'),
  )
}

function getTriggerElement(): HTMLElement | null {
  const root = rootRef.value
  if (!root) return null
  const panel = panelRef.value
  const candidates = root.querySelectorAll<HTMLElement>('button, a[href], [tabindex]')
  for (const el of candidates) {
    if (!panel || !panel.contains(el)) return el
  }
  return null
}

async function focusMenuItem(target: 'first' | 'last') {
  await nextTick()
  const items = getFocusableMenuItems()
  if (!items.length) return
  const el = target === 'last' ? items[items.length - 1] : items[0]
  el?.focus()
}

function onTriggerKeydown(event: KeyboardEvent) {
  if (props.disabled) return
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    openNow(false)
    void focusMenuItem('first')
    return
  }
  if (event.key === 'ArrowUp') {
    event.preventDefault()
    openNow(false)
    void focusMenuItem('last')
    return
  }
  if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    if (isOpen.value) {
      closeNow()
    } else {
      openNow(false)
      void focusMenuItem('first')
    }
    return
  }
  if (event.key === 'Escape' && isOpen.value) {
    event.preventDefault()
    event.stopPropagation()
    closeNow()
  }
}

function onPanelKeydown(event: KeyboardEvent) {
  if (!isOpen.value) return
  const items = getFocusableMenuItems()
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    closeNow()
    getTriggerElement()?.focus()
    return
  }
  if (event.key === 'Tab') {
    closeNow()
    return
  }
  if (!items.length) return
  const activeIndex = items.indexOf(document.activeElement as HTMLElement)
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    const nextIdx = activeIndex >= 0 ? (activeIndex + 1) % items.length : 0
    items[nextIdx]?.focus()
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    const prevIdx = activeIndex >= 0 ? (activeIndex - 1 + items.length) % items.length : items.length - 1
    items[prevIdx]?.focus()
  } else if (event.key === 'Home') {
    event.preventDefault()
    items[0]?.focus()
  } else if (event.key === 'End') {
    event.preventDefault()
    items[items.length - 1]?.focus()
  }
}

function onDocumentInteract(event: Event) {
  if (!isOpen.value) return
  const root = rootRef.value
  const target = event.target as Node | null
  if (!root || !target || !root.contains(target)) {
    closeNow()
  }
}

function onWindowKeydown(event: KeyboardEvent) {
  if (!isOpen.value || event.key !== 'Escape') return
  closeNow()
}

onMounted(() => {
  if (typeof window !== 'undefined') {
    window.addEventListener('pointerdown', onDocumentInteract, true)
    window.addEventListener('click', onDocumentInteract, true)
    window.addEventListener('keydown', onWindowKeydown)
  }
})

onBeforeUnmount(() => {
  clearTimers()
  if (typeof window !== 'undefined') {
    window.removeEventListener('pointerdown', onDocumentInteract, true)
    window.removeEventListener('click', onDocumentInteract, true)
    window.removeEventListener('keydown', onWindowKeydown)
  }
})
</script>

<template>
  <div
    ref="rootRef"
    class="hover-menu-wrap"
    @pointerdown="onPointerDown"
    @mouseenter="onMouseEnter"
    @mouseleave="onMouseLeave"
  >
    <slot
      name="trigger"
      :is-open="isOpen"
      :open="() => openNow(false)"
      :close="closeNow"
      :toggle="toggleNow"
      :on-trigger-keydown="onTriggerKeydown"
    />

    <Transition name="hover-menu-pop">
      <div
        v-if="isOpen"
        class="hover-menu-layer"
        :class="{ 'align-end': align === 'end' }"
        @mouseenter="clearTimers"
      >
        <div
          ref="panelRef"
          v-squash-track="menuSquash"
          class="hover-menu-panel"
          :class="menuClass"
          :role="menuRole"
          :aria-label="menuLabel"
          :data-testid="menuTestId"
          @mouseenter="clearTimers"
          @keydown="onPanelKeydown"
        >
          <slot :close="closeNow" :is-open="isOpen" />
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.hover-menu-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  min-width: 0;
}

/* 外层定位容器自带顶部透明桥接 padding，避免内层 overflow-y: auto 裁剪伪元素安全区 */
.hover-menu-layer {
  position: absolute;
  top: 100%;
  left: 0;
  padding-top: 6px;
  z-index: var(--z-popover);
  transform-origin: top left;
}

.hover-menu-layer.align-end {
  left: auto;
  right: 0;
  transform-origin: top right;
}

.hover-menu-panel {
  position: relative;
}
@media (prefers-reduced-motion: reduce) {
  .hover-menu-panel {
    transition: none;
    transform: none;
  }
}
</style>
