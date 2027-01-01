<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, useId, type CSSProperties } from 'vue'
import { Network } from '@lucide/vue'
import {
  formatQualifierKindLabel,
  formatTripleProvenanceSource,
  formatTripleProvenanceSubject,
  type NormalizedCitationTriple,
} from '../domain/citationAlignment'

const props = defineProps<{
  index: number
  triple?: NormalizedCitationTriple
  preview: string
}>()

const emit = defineEmits<{
  'select-citation': [index: number]
  'open-graph': [entity: string]
}>()

const tooltipId = useId()
const wrapRef = ref<HTMLElement | null>(null)
const triggerRef = ref<HTMLButtonElement | null>(null)
const popoverRef = ref<HTMLElement | null>(null)
const popoverOpen = ref(false)
const vertical = ref<'top' | 'bottom'>('top')
const popoverStyle = ref<CSSProperties>({})
const provenanceSubject = computed(() => formatTripleProvenanceSubject(props.triple?.provenance))
const provenanceSource = computed(() => formatTripleProvenanceSource(props.triple?.provenance))
const hasProvenancePreview = computed(() => Boolean(
  provenanceSubject.value
  || provenanceSource.value
  || props.triple?.provenance?.evidenceQuote?.trim()
  || props.triple?.provenance?.qualifiers?.length,
))

let closeTimer: ReturnType<typeof setTimeout> | null = null
let listenersBound = false

function clearCloseTimer() {
  if (closeTimer) {
    clearTimeout(closeTimer)
    closeTimer = null
  }
}

function handleViewportScroll(event: Event) {
  const target = event.target
  if (typeof Node !== 'undefined' && target instanceof Node && popoverRef.value?.contains(target)) return
  closePopover(false)
}

function handleViewportResize() {
  if (!popoverOpen.value) return
  updatePlacement()
}

function bindViewportListeners() {
  if (listenersBound || typeof window === 'undefined') return
  listenersBound = true
  window.addEventListener('scroll', handleViewportScroll, true)
  window.addEventListener('resize', handleViewportResize)
}

function unbindViewportListeners() {
  if (!listenersBound || typeof window === 'undefined') return
  listenersBound = false
  window.removeEventListener('scroll', handleViewportScroll, true)
  window.removeEventListener('resize', handleViewportResize)
}

function updatePlacement() {
  if (typeof window === 'undefined' || !wrapRef.value) return
  const triggerRect = wrapRef.value.getBoundingClientRect()
  if (triggerRect.width === 0 && triggerRect.height === 0) {
    vertical.value = 'top'
    popoverStyle.value = {}
    return
  }

  const pad = 12
  const gap = 8
  const viewportWidth = window.innerWidth || document.documentElement.clientWidth || 1280
  const viewportHeight = window.innerHeight || document.documentElement.clientHeight || 800
  const measuredRect = popoverRef.value?.getBoundingClientRect()
  const popWidth = measuredRect && measuredRect.width > 0
    ? measuredRect.width
    : Math.min(320, Math.round(viewportWidth * 0.82))
  const popHeight = measuredRect && measuredRect.height > 0 ? measuredRect.height : 196

  const spaceAbove = triggerRect.top - pad
  const spaceBelow = viewportHeight - triggerRect.bottom - pad
  vertical.value = (spaceAbove >= popHeight + gap || spaceAbove >= spaceBelow) ? 'top' : 'bottom'

  const rawTop = vertical.value === 'top'
    ? triggerRect.top - popHeight - gap
    : triggerRect.bottom + gap
  const maxTop = Math.max(pad, viewportHeight - popHeight - pad)
  const top = Math.max(pad, Math.min(maxTop, rawTop))

  const idealLeft = triggerRect.left + triggerRect.width / 2 - popWidth / 2
  const maxLeft = Math.max(pad, viewportWidth - popWidth - pad)
  const left = Math.max(pad, Math.min(maxLeft, idealLeft))

  popoverStyle.value = {
    top: `${Math.round(top)}px`,
    left: `${Math.round(left)}px`,
    bottom: 'auto',
    right: 'auto',
    transform: 'none',
  }
}

function openPopover() {
  clearCloseTimer()
  popoverOpen.value = true
  updatePlacement()
  bindViewportListeners()
  void nextTick(() => {
    if (popoverOpen.value) {
      updatePlacement()
    }
  })
}

function scheduleClose() {
  clearCloseTimer()
  closeTimer = setTimeout(() => {
    closePopover(false)
  }, 110)
}

function closePopover(restoreFocus = false) {
  clearCloseTimer()
  popoverOpen.value = false
  unbindViewportListeners()
  if (restoreFocus && wrapRef.value?.contains(document.activeElement)) {
    triggerRef.value?.focus()
  }
}

function handleFocusOut(event: FocusEvent) {
  const nextTarget = event.relatedTarget as Node | null
  if (nextTarget && wrapRef.value?.contains(nextTarget)) return
  closePopover(false)
}

function openGraphNode(entity: string) {
  closePopover(false)
  emit('open-graph', entity)
}

onBeforeUnmount(() => {
  clearCloseTimer()
  unbindViewportListeners()
})
</script>

<template>
  <span
    ref="wrapRef"
    class="citation-ref-wrap"
    @mouseenter="openPopover"
    @mouseleave="scheduleClose"
    @focusin="openPopover"
    @focusout="handleFocusOut"
    @keydown.esc.stop="closePopover(true)"
  >
    <button
      ref="triggerRef"
      type="button"
      class="inline-citation-btn"
      :aria-label="`查看图谱证据 [${index}]：${preview}`"
      :aria-describedby="tooltipId"
      :aria-expanded="popoverOpen ? 'true' : 'false'"
      :data-testid="`inline-citation-${index}`"
      @mouseenter="openPopover"
      @click="emit('select-citation', index)"
    >[{{ index }}]</button>
    <span
      ref="popoverRef"
      :id="tooltipId"
      class="citation-hover-preview citation-hover-popover"
      :class="{
        'is-open': popoverOpen,
        'side-bottom': vertical === 'bottom',
      }"
      :style="popoverStyle"
      role="tooltip"
      :data-testid="`citation-popover-${index}`"
      @mouseenter="clearCloseTimer"
      @mouseleave="scheduleClose"
    >
      <span class="citation-popover-head">
        <strong>[{{ index }}]</strong>
        <span class="citation-popover-label">图谱证据预览</span>
      </span>
      <span v-if="triple" class="citation-popover-triple">
        <span class="citation-popover-subject">{{ triple.subject }}</span>
        <span class="citation-popover-predicate"> — {{ triple.predicate }} — </span>
        <span class="citation-popover-object">{{ triple.object }}</span>
      </span>
      <span v-else class="citation-popover-triple">{{ preview }}</span>
      <span v-if="hasProvenancePreview" class="citation-popover-provenance" data-testid="citation-popover-provenance">
        <span v-if="provenanceSubject" class="citation-popover-subject-badge" data-testid="citation-popover-subject">{{ provenanceSubject }}</span>
        <span v-if="provenanceSource" class="citation-popover-source">课件溯源 · {{ provenanceSource }}</span>
        <span v-if="triple?.provenance?.qualifiers?.length" class="citation-popover-qualifiers">
          <span
            v-for="(q, qIdx) in triple.provenance.qualifiers"
            :key="`${q.kind}-${qIdx}`"
            class="citation-popover-qualifier"
          >[{{ formatQualifierKindLabel(q.kind) }}] {{ q.text }}</span>
        </span>
        <span v-if="triple?.provenance?.evidenceQuote" class="citation-popover-quote">“{{ triple.provenance.evidenceQuote }}”</span>
      </span>
      <span class="citation-popover-footer">
        <span class="citation-popover-hint">点击 [{{ index }}] 高亮证据抽屉</span>
        <button
          v-if="triple?.subject"
          type="button"
          class="citation-popover-graph-link"
          :data-testid="`citation-popover-graph-${index}`"
          @click.stop="openGraphNode(triple.subject)"
        >
          <Network :size="12" aria-hidden="true" />
          <span>在图谱中查看</span>
        </button>
      </span>
    </span>
  </span>
</template>

<style scoped>
.citation-ref-wrap {
  position: relative;
  display: inline-block;
  margin-left: 2px;
  vertical-align: baseline;
}

.inline-citation-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 20px;
  padding: 1px 5px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 24%, transparent);
  border-radius: 4px;
  font-size: var(--fs-caption);
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
  vertical-align: super;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), box-shadow var(--motion);
}

.inline-citation-btn:hover {
  background: color-mix(in srgb, var(--accent) 18%, var(--surface));
  border-color: var(--border-focus);
}

.inline-citation-btn:focus-visible {
  background: color-mix(in srgb, var(--accent) 18%, var(--surface));
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
  outline: none;
}

.citation-hover-preview,
.citation-hover-popover {
  position: fixed;
  left: 12px;
  top: 12px;
  z-index: var(--z-popover);
  display: none;
  gap: 6px;
  width: max-content;
  min-width: min(220px, 82vw);
  max-width: min(320px, 82vw);
  padding: 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  box-shadow: var(--shadow-md);
  font-size: var(--fs-caption);
  font-weight: 450;
  line-height: 1.45;
  white-space: normal;
  overflow-wrap: anywhere;
  pointer-events: auto;
}

/* Hover bridge between trigger button and popover so moving pointer up to graph link never drops focus */
.citation-hover-popover::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  top: 100%;
  height: 12px;
}

.citation-hover-popover.side-bottom::after {
  top: auto;
  bottom: 100%;
}

.citation-hover-popover.is-open {
  display: grid;
}

.citation-popover-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.citation-popover-head strong {
  color: var(--accent-strong);
  font-weight: 700;
}

.citation-popover-label {
  color: var(--text-muted);
  font-weight: 600;
}

.citation-popover-triple {
  display: block;
  padding: 6px 8px;
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  line-height: 1.5;
}

.citation-popover-subject {
  font-weight: 600;
}

.citation-popover-predicate {
  color: var(--accent-strong);
}

.citation-popover-object {
  color: var(--text-muted);
}

.citation-popover-provenance {
  display: grid;
  gap: 4px;
  padding: 6px 8px;
  background: var(--surface-tint);
  border-left: 2px solid var(--accent);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.citation-popover-subject-badge {
  justify-self: start;
  padding: 1px 7px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.citation-popover-source {
  color: var(--accent-strong);
  font-weight: 600;
}

.citation-popover-qualifiers {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.citation-popover-qualifier {
  padding: 1px 6px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.citation-popover-quote {
  color: var(--text-muted);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.citation-popover-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}

.citation-popover-hint {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.citation-popover-graph-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 2px 8px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 26%, transparent);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), box-shadow var(--motion);
}

.citation-popover-graph-link:hover {
  background: color-mix(in srgb, var(--accent) 20%, var(--surface));
  border-color: var(--border-focus);
}

.citation-popover-graph-link:focus-visible {
  background: color-mix(in srgb, var(--accent) 20%, var(--surface));
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
  outline: none;
}
</style>
