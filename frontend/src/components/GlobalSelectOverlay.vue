<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type CSSProperties } from 'vue'
import { useRoute } from 'vue-router'
import { Check } from '@lucide/vue'
import { vSquashTrack } from '../directives/vSquashTrack'

interface SelectOptionEntry {
  index: number
  label: string
  meta: string
  disabled: boolean
  selected: boolean
  groupLabel: string
  showGroupHeader: boolean
}

const route = useRoute()
const activeSelect = ref<HTMLSelectElement | null>(null)
const menuRef = ref<HTMLElement | null>(null)
const options = ref<SelectOptionEntry[]>([])
const menuTitle = ref('请选择')
const focusedIdx = ref(-1)
const isFlipped = ref(false)
const panelStyle = ref<CSSProperties>({})

let selectMutationObserver: MutationObserver | null = null
let rafRepositionId: number | null = null
let openedByKeyboard = false

const isOpen = computed(() => activeSelect.value !== null && options.value.length > 0)
const enabledOptionCount = computed(() => options.value.filter((item) => !item.disabled).length)

function resolveEnhanceableSelect(target: EventTarget | null): HTMLSelectElement | null {
  if (!(target instanceof HTMLSelectElement)) return null
  if (target.disabled || target.multiple || target.size > 1) return null
  if (target.hasAttribute('data-native-select')) return null
  if (target.options.length === 0) return null
  return target
}

function splitOptionLabel(rawText: string): { label: string; meta: string } {
  const cleaned = rawText.replace(/\s+/g, ' ').trim()
  if (!cleaned.includes(' · ')) {
    return { label: cleaned, meta: '' }
  }
  const parts = cleaned.split(' · ')
  const head = (parts[0] ?? '').trim()
  const tail = parts.slice(1).join(' · ').trim()
  if (head.length >= 2 && tail.length >= 1 && tail.length <= 16 && !/^#\d+$/.test(head)) {
    return { label: head, meta: tail }
  }
  return { label: cleaned, meta: '' }
}

function resolveSelectTitle(select: HTMLSelectElement): string {
  const ariaLabel = select.getAttribute('aria-label')?.trim()
  if (ariaLabel) return ariaLabel

  const labelEl = (select.labels && select.labels.length > 0 ? select.labels[0] : null)
    ?? select.closest('label')
  if (labelEl) {
    const clone = labelEl.cloneNode(true) as HTMLElement
    clone.querySelectorAll('select, input, textarea, button, svg').forEach((node) => node.remove())
    const text = (clone.textContent || '')
      .replace(/[*：:]/g, '')
      .replace(/\s+/g, ' ')
      .trim()
    if (text && text.length <= 24) return text
  }
  return '选择选项'
}

function readSelectOptions(select: HTMLSelectElement): SelectOptionEntry[] {
  const list: SelectOptionEntry[] = []
  const selectedIndex = select.selectedIndex

  const pushOption = (opt: HTMLOptionElement, groupLabel: string, groupDisabled: boolean, isFirstInGroup: boolean) => {
    const parsed = splitOptionLabel(opt.textContent || opt.label || '')
    list.push({
      index: opt.index,
      label: parsed.label,
      meta: parsed.meta,
      disabled: opt.disabled || groupDisabled,
      selected: opt.index === selectedIndex,
      groupLabel,
      showGroupHeader: isFirstInGroup && Boolean(groupLabel),
    })
  }

  for (const child of Array.from(select.children)) {
    if (child instanceof HTMLOptGroupElement) {
      const groupLabel = (child.label || '').trim()
      const groupDisabled = child.disabled
      let first = true
      for (const opt of Array.from(child.children)) {
        if (opt instanceof HTMLOptionElement) {
          pushOption(opt, groupLabel, groupDisabled, first)
          first = false
        }
      }
    } else if (child instanceof HTMLOptionElement) {
      pushOption(child, '', false, false)
    }
  }

  return list
}

function computePanelPosition(select: HTMLSelectElement): boolean {
  if (!select.isConnected || typeof select.getBoundingClientRect !== 'function') return false
  const rect = select.getBoundingClientRect()
  if (rect.width <= 0 && rect.height <= 0) return false

  const vw = window.innerWidth || 1280
  const vh = window.innerHeight || 720
  const gap = 6
  const edgePad = 12

  if (rect.bottom < -16 || rect.top > vh + 16) return false

  const maxWidth = Math.min(368, Math.max(168, vw - edgePad * 2))
  const width = Math.min(maxWidth, Math.max(Math.round(rect.width), 184))
  let left = rect.left
  if (left + width > vw - edgePad) {
    left = rect.right - width
  }
  left = Math.max(edgePad, Math.min(left, vw - edgePad - width))

  const groupCount = options.value.filter((item) => item.showGroupHeader).length
  const estimatedHeight = 40 + options.value.length * 38 + groupCount * 24 + 14
  const maxHeight = Math.min(Math.round(vh * 0.56), 348)
  const spaceBelow = vh - rect.bottom - gap - edgePad
  const spaceAbove = rect.top - gap - edgePad
  const shouldFlip = spaceBelow < Math.min(estimatedHeight, 220) && spaceAbove > spaceBelow
  isFlipped.value = shouldFlip

  const availHeight = Math.max(120, Math.min(maxHeight, shouldFlip ? spaceAbove : spaceBelow))
  const style: CSSProperties = {
    position: 'fixed',
    zIndex: 2200,
    left: `${Math.round(left)}px`,
    minWidth: `${Math.round(width)}px`,
    maxWidth: `${Math.round(maxWidth)}px`,
    maxHeight: `${Math.round(availHeight)}px`,
  }

  if (shouldFlip) {
    style.bottom = `${Math.round(vh - rect.top + gap)}px`
  } else {
    style.top = `${Math.round(rect.bottom + gap)}px`
  }

  panelStyle.value = style
  return true
}

function clearSelectObserver() {
  selectMutationObserver?.disconnect()
  selectMutationObserver = null
}

function clearActiveSelectState(select: HTMLSelectElement | null) {
  if (!select) return
  delete select.dataset.selectOpen
  select.removeAttribute('aria-expanded')
}

function closeMenu(restoreFocus = false) {
  const prev = activeSelect.value
  clearSelectObserver()
  if (rafRepositionId !== null && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(rafRepositionId)
    rafRepositionId = null
  }
  clearActiveSelectState(prev)
  activeSelect.value = null
  options.value = []
  focusedIdx.value = -1
  isFlipped.value = false

  if (restoreFocus && prev && prev.isConnected && !prev.disabled) {
    try {
      prev.focus({ preventScroll: true })
    } catch {
      prev.focus()
    }
  }
}

function findNextEnabledPos(startPos: number, step: 1 | -1): number {
  const len = options.value.length
  if (!len) return -1
  for (let i = 0; i < len; i++) {
    const idx = (startPos + step * i + len) % len
    if (!options.value[idx]?.disabled) return idx
  }
  return -1
}

function focusOptionButton(pos: number) {
  focusedIdx.value = pos
  const menu = menuRef.value
  if (!menu) return
  const btn = menu.querySelector<HTMLButtonElement>(`[data-option-pos="${pos}"]`)
  if (!btn) return
  try {
    btn.focus({ preventScroll: true })
  } catch {
    btn.focus()
  }
  btn.scrollIntoView?.({ block: 'nearest' })
}

function openMenuFor(select: HTMLSelectElement, focusFirstOption = false) {
  const prev = activeSelect.value
  if (prev && prev !== select) {
    clearActiveSelectState(prev)
    clearSelectObserver()
  }

  const nextOptions = readSelectOptions(select)
  if (!nextOptions.length) {
    closeMenu(false)
    return
  }

  menuTitle.value = resolveSelectTitle(select)
  options.value = nextOptions
  activeSelect.value = select
  openedByKeyboard = focusFirstOption
  select.dataset.selectOpen = 'true'
  select.setAttribute('aria-expanded', 'true')

  if (!computePanelPosition(select)) {
    closeMenu(false)
    return
  }

  const selectedPos = nextOptions.findIndex((item) => item.selected && !item.disabled)
  focusedIdx.value = selectedPos >= 0 ? selectedPos : findNextEnabledPos(0, 1)

  if (typeof MutationObserver !== 'undefined') {
    selectMutationObserver = new MutationObserver(() => {
      const current = activeSelect.value
      if (!current || !current.isConnected || current.disabled) {
        closeMenu(false)
        return
      }
      options.value = readSelectOptions(current)
      if (!options.value.length || !computePanelPosition(current)) {
        closeMenu(false)
      }
    })
    selectMutationObserver.observe(select, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['disabled'],
    })
  }

  void nextTick(() => {
    const menu = menuRef.value
    if (!menu || activeSelect.value !== select) return
    const activeBtn = menu.querySelector<HTMLButtonElement>('.global-select-option.active')
    activeBtn?.scrollIntoView?.({ block: 'nearest' })
    if (focusFirstOption && focusedIdx.value >= 0) {
      focusOptionButton(focusedIdx.value)
    }
  })
}

function commitOption(item: SelectOptionEntry) {
  const select = activeSelect.value
  if (!select || item.disabled) return
  const prevIndex = select.selectedIndex
  const shouldRestoreFocus = openedByKeyboard
  closeMenu(shouldRestoreFocus)
  if (item.index !== prevIndex) {
    select.selectedIndex = item.index
    select.dispatchEvent(new Event('input', { bubbles: true }))
    select.dispatchEvent(new Event('change', { bubbles: true }))
  }
}

function onDocumentMouseDown(event: MouseEvent) {
  if (event.button !== 0) return
  const select = resolveEnhanceableSelect(event.target)
  if (!select) return

  event.preventDefault()

  if (activeSelect.value === select) {
    closeMenu(false)
  } else {
    openMenuFor(select, false)
  }
}

function onDocumentPointerDown(event: PointerEvent) {
  if (!activeSelect.value) return
  const target = event.target as Node | null
  if (!target) {
    closeMenu(false)
    return
  }
  if (target === activeSelect.value || activeSelect.value.contains(target)) return
  if (menuRef.value && menuRef.value.contains(target)) return
  closeMenu(false)
}

function onWindowKeydown(event: KeyboardEvent) {
  if (activeSelect.value) {
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      event.stopImmediatePropagation()
      closeMenu(true)
      return
    }
    if (event.key === 'Tab') {
      closeMenu(false)
      return
    }
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      const nextPos = findNextEnabledPos(focusedIdx.value + 1, 1)
      if (nextPos >= 0) focusOptionButton(nextPos)
      return
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault()
      const start = focusedIdx.value > 0 ? focusedIdx.value - 1 : options.value.length - 1
      const prevPos = findNextEnabledPos(start, -1)
      if (prevPos >= 0) focusOptionButton(prevPos)
      return
    }
    if (event.key === 'Home') {
      event.preventDefault()
      const firstPos = findNextEnabledPos(0, 1)
      if (firstPos >= 0) focusOptionButton(firstPos)
      return
    }
    if (event.key === 'End') {
      event.preventDefault()
      const lastPos = findNextEnabledPos(options.value.length - 1, -1)
      if (lastPos >= 0) focusOptionButton(lastPos)
      return
    }
    if (event.key === 'Enter' || event.key === ' ') {
      const targetItem = options.value[focusedIdx.value]
      if (targetItem && !targetItem.disabled) {
        event.preventDefault()
        commitOption(targetItem)
      }
      return
    }
    return
  }

  const select = resolveEnhanceableSelect(event.target)
  if (!select) return
  if (event.key === ' ' || event.key === 'Enter' || event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    openMenuFor(select, true)
  }
}

function scheduleReposition(event?: Event) {
  if (!activeSelect.value) return
  if (event && event.target instanceof Node && menuRef.value?.contains(event.target)) {
    return
  }
  if (rafRepositionId !== null) return
  const run = () => {
    rafRepositionId = null
    if (!activeSelect.value) return
    if (!computePanelPosition(activeSelect.value)) {
      closeMenu(false)
    }
  }
  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    let done = false
    const handle = window.requestAnimationFrame(() => {
      done = true
      run()
    })
    if (!done) rafRepositionId = handle
  } else {
    run()
  }
}

function onWindowBlur() {
  if (activeSelect.value) closeMenu(false)
}

watch(
  () => route?.fullPath,
  () => {
    if (activeSelect.value) closeMenu(false)
  },
)

onMounted(() => {
  if (typeof window === 'undefined') return
  document.addEventListener('mousedown', onDocumentMouseDown, true)
  window.addEventListener('pointerdown', onDocumentPointerDown, true)
  window.addEventListener('keydown', onWindowKeydown, true)
  window.addEventListener('resize', scheduleReposition, { passive: true })
  window.addEventListener('scroll', scheduleReposition, { capture: true, passive: true })
  window.addEventListener('blur', onWindowBlur)
})

onBeforeUnmount(() => {
  closeMenu(false)
  if (typeof window === 'undefined') return
  document.removeEventListener('mousedown', onDocumentMouseDown, true)
  window.removeEventListener('pointerdown', onDocumentPointerDown, true)
  window.removeEventListener('keydown', onWindowKeydown, true)
  window.removeEventListener('resize', scheduleReposition)
  window.removeEventListener('scroll', scheduleReposition, true)
  window.removeEventListener('blur', onWindowBlur)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="global-select-pop">
      <div
        v-if="isOpen"
        ref="menuRef"
        v-squash-track="{ itemSelector: '.global-select-option:not(:disabled)', trackHover: true, variant: 'menu', durationMs: 280 }"
        class="global-select-menu"
        :class="{ 'is-flipped': isFlipped }"
        :style="panelStyle"
        role="listbox"
        :aria-label="menuTitle"
        data-testid="global-select-menu"
      >
        <div class="global-select-header">
          <span class="global-select-title">{{ menuTitle }}</span>
          <span class="global-select-count">共 {{ enabledOptionCount }} 项</span>
        </div>
        <div class="global-select-list">
          <template v-for="(item, pos) in options" :key="`${item.index}-${item.label}`">
            <div v-if="item.showGroupHeader" class="global-select-group" role="presentation">
              {{ item.groupLabel }}
            </div>
            <button
              type="button"
              role="option"
              class="global-select-option"
              :class="{ active: item.selected, 'is-focused': pos === focusedIdx }"
              :disabled="item.disabled"
              :aria-selected="item.selected"
              :data-option-pos="pos"
              :data-testid="`global-select-option-${item.index}`"
              @mousedown.prevent
              @mouseenter="focusedIdx = pos"
              @click="commitOption(item)"
            >
              <span class="global-select-option-main">
                <span class="global-select-option-name">{{ item.label }}</span>
                <span v-if="item.meta" class="global-select-option-meta">{{ item.meta }}</span>
              </span>
              <span class="global-select-check" :class="{ 'is-visible': item.selected }" aria-hidden="true">
                <Check :size="14" />
              </span>
            </button>
          </template>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.global-select-menu {
  position: fixed;
  z-index: var(--z-select, 2200);
  display: grid;
  gap: 4px;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 6px;
  background: var(--surface-popover);
  backdrop-filter: blur(12px);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-popover);
  transform-origin: top center;
  scrollbar-width: thin;
  scrollbar-color: var(--border-strong) transparent;
}

.global-select-menu.is-flipped {
  transform-origin: bottom center;
}

.global-select-menu.squash-track[data-squash-variant="menu"] > :deep(.squash-thumb) {
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  box-sizing: border-box;
  border-radius: var(--radius-sm);
}

.global-select-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 4px 10px 7px;
  margin-bottom: 2px;
  border-bottom: 1px solid var(--border-soft);
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.global-select-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.global-select-count {
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}

.global-select-list {
  display: grid;
  gap: 2px;
}

.global-select-group {
  padding: 6px 10px 3px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 650;
  letter-spacing: 0.02em;
}

.global-select-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  min-height: 36px;
  padding: 6px 10px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text);
  font-size: var(--fs-small);
  text-align: left;
  cursor: pointer;
  transition: color var(--motion-fast), background-color var(--motion-fast);
}

.global-select-option:hover:not(:disabled),
.global-select-option:focus-visible:not(:disabled),
.global-select-option.is-focused:not(:disabled) {
  color: var(--accent-strong);
  background: var(--surface-soft);
  outline: none;
}

.global-select-option.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  font-weight: 600;
}

.global-select-option:disabled {
  color: var(--text-subtle);
  opacity: 0.55;
  cursor: not-allowed;
}

.global-select-menu.squash-track[data-squash-positioned="true"][data-squash-track="ready"] .global-select-option.active,
.global-select-menu.squash-track[data-squash-hover="true"][data-squash-positioned="true"][data-squash-track="ready"] .global-select-option:not(:disabled):is(:hover, :focus-visible) {
  background: transparent;
  color: var(--accent-strong);
}

.global-select-option-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex: 1 1 auto;
  min-width: 0;
}

.global-select-option-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.global-select-option-meta {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  color: var(--text-subtle);
  background: var(--surface-soft);
  font-size: var(--fs-caption);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.global-select-option.active .global-select-option-meta {
  color: var(--accent-strong);
  background: color-mix(in srgb, var(--surface) 78%, transparent);
}

.global-select-check {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  width: 18px;
  height: 18px;
  color: var(--accent-strong);
  opacity: 0;
  transform: scale(0.75);
  transition: opacity var(--motion-fast), transform var(--motion-fast);
}

.global-select-check.is-visible {
  opacity: 1;
  transform: scale(1);
}

.global-select-pop-enter-active,
.global-select-pop-leave-active {
  transition: opacity 150ms var(--ease-out-expo), transform 170ms var(--ease-out-expo);
}

.global-select-pop-enter-from,
.global-select-pop-leave-to {
  opacity: 0;
  transform: translateY(-4px) scale(0.985);
}

.global-select-pop-enter-from.is-flipped,
.global-select-pop-leave-to.is-flipped {
  transform: translateY(4px) scale(0.985);
}

@media (prefers-reduced-motion: reduce) {
  .global-select-option,
  .global-select-check,
  .global-select-pop-enter-active,
  .global-select-pop-leave-active {
    transition: none;
  }

  .global-select-pop-enter-from,
  .global-select-pop-leave-to,
  .global-select-pop-enter-from.is-flipped,
  .global-select-pop-leave-to.is-flipped {
    transform: none;
  }
}
</style>

<style>
/* 随组件同步注入的展开态单边框兜底，避免外部样式热更新延迟时出现 :focus-visible 双边框 */
:root select:not([multiple]):not([size]):not([data-native-select]):is(:focus, :focus-visible, [data-select-open="true"]):not(:disabled) {
  outline: none;
  outline-offset: 0;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring-soft), var(--shadow-sm);
}

:root select:not([multiple]):not([size]):not([data-native-select])[data-select-open="true"]:not(:disabled) {
  background-color: color-mix(in srgb, var(--accent-soft) 28%, var(--surface));
  background-image: var(--select-chevron-open);
}
</style>
