<script setup lang="ts">
import { computed, ref } from 'vue'
import { BookOpen, Check, ChevronDown } from '@lucide/vue'
import HoverMenu from './HoverMenu.vue'

export interface CourseSelectItem {
  id: number
  name: string
  term?: string
}

const props = withDefaults(defineProps<{
  modelValue: number | null
  courses: readonly CourseSelectItem[]
  disabled?: boolean
  label?: string
  placeholder?: string
}>(), {
  disabled: false,
  label: '当前课程',
  placeholder: '请选择课程',
})

const emit = defineEmits<{
  'update:modelValue': [value: number]
  change: [value: number]
}>()

const menuOpen = ref(false)

const selectedCourse = computed(() =>
  props.courses.find((course) => course.id === props.modelValue) ?? null,
)

const isInteractiveDisabled = computed(() => props.disabled || props.courses.length === 0)

function handleSelect(id: number, close: () => void) {
  close()
  if (id === props.modelValue) return
  emit('update:modelValue', id)
  emit('change', id)
}
</script>

<template>
  <div class="course-select-shell" :class="{ 'is-disabled': isInteractiveDisabled }">
    <HoverMenu
      v-model:open="menuOpen"
      :open-on-hover="false"
      align="end"
      menu-class="course-select-menu"
      menu-role="listbox"
      :menu-label="label"
      menu-test-id="course-picker-menu"
      :disabled="isInteractiveDisabled"
      :menu-squash="{ itemSelector: '.course-select-option', trackHover: true, variant: 'menu', durationMs: 280 }"
    >
      <template #trigger="{ isOpen, toggle, onTriggerKeydown }">
        <button
          type="button"
          class="course-select-trigger"
          :class="{ 'is-open': isOpen }"
          :disabled="isInteractiveDisabled"
          :aria-label="label"
          aria-haspopup="listbox"
          :aria-expanded="isOpen"
          data-testid="course-picker-trigger"
          @click="toggle()"
          @keydown="onTriggerKeydown"
        >
          <span class="course-select-badge" aria-hidden="true">
            <BookOpen :size="15" />
          </span>
          <span class="course-select-copy">
            <span class="course-select-meta">
              <span class="course-select-kicker">{{ label }}</span>
              <span v-if="selectedCourse?.term" class="course-select-term">{{ selectedCourse.term }}</span>
            </span>
            <strong class="course-select-name">{{ selectedCourse ? selectedCourse.name : placeholder }}</strong>
          </span>
          <ChevronDown class="course-select-chevron" :class="{ 'is-rotated': isOpen }" :size="15" aria-hidden="true" />
        </button>
      </template>

      <template #default="{ close }">
        <div class="course-select-header">
          <span>切换学习课程</span>
          <span class="course-select-count">共 {{ courses.length }} 门</span>
        </div>
        <div class="course-select-list">
          <button
            v-for="course in courses"
            :key="course.id"
            type="button"
            role="option"
            class="course-select-option"
            :class="{ active: course.id === modelValue }"
            :aria-selected="course.id === modelValue"
            :data-testid="`course-picker-option-${course.id}`"
            @click="handleSelect(course.id, close)"
          >
            <span class="course-select-option-main">
              <span class="course-select-option-name">{{ course.name }}</span>
              <span v-if="course.term" class="course-select-option-term">{{ course.term }}</span>
            </span>
            <span class="course-select-check" :class="{ 'is-visible': course.id === modelValue }" aria-hidden="true">
              <Check :size="14" />
            </span>
          </button>
        </div>
      </template>
    </HoverMenu>
  </div>
</template>

<style scoped>
.course-select-shell {
  display: inline-flex;
  align-items: center;
  min-width: 0;
  max-width: 100%;
}

.course-select-shell.is-disabled {
  opacity: 0.65;
}

.course-select-trigger {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  width: min(296px, calc(100vw - 48px));
  min-height: 46px;
  padding: 6px 12px 6px 8px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--motion),
    background-color var(--motion),
    box-shadow var(--motion);
}

.course-select-trigger:hover:not(:disabled) {
  border-color: var(--border-focus);
  background: color-mix(in srgb, var(--accent-soft) 28%, var(--surface));
  box-shadow: var(--shadow-sm);
}

.course-select-trigger.is-open,
.course-select-trigger:focus-visible {
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring-soft), var(--shadow-sm);
  outline: none;
}

.course-select-trigger:disabled {
  cursor: not-allowed;
}

.course-select-badge {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-sm);
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 18%, transparent);
  transition: background-color var(--motion), color var(--motion), border-color var(--motion);
}

.course-select-trigger.is-open .course-select-badge,
.course-select-trigger:hover:not(:disabled) .course-select-badge {
  color: var(--on-accent);
  background: var(--accent);
  border-color: var(--accent);
}

.course-select-copy {
  display: grid;
  gap: 2px;
  flex: 1 1 auto;
  min-width: 0;
}

.course-select-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.course-select-kicker {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 500;
  line-height: 1.2;
  white-space: nowrap;
}

.course-select-term {
  padding: 0 6px;
  border-radius: var(--radius-pill);
  color: var(--accent-strong);
  background: var(--accent-soft);
  font-size: var(--fs-caption);
  font-weight: 500;
  line-height: 1.35;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.course-select-name {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.course-select-chevron {
  flex-shrink: 0;
  color: var(--text-subtle);
  transition: transform 180ms var(--ease-out-expo), color var(--motion);
}

.course-select-trigger:hover:not(:disabled) .course-select-chevron,
.course-select-chevron.is-rotated {
  color: var(--accent-strong);
}

.course-select-chevron.is-rotated {
  transform: rotate(180deg);
}

:deep(.course-select-menu) {
  display: grid;
  gap: 4px;
  min-width: 288px;
  max-width: min(360px, calc(100vw - 28px));
  max-height: min(62dvh, 360px);
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 6px;
  background: var(--surface-popover);
  backdrop-filter: blur(12px);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-popover);
  scrollbar-width: thin;
  scrollbar-color: var(--border-strong) transparent;
}

:deep(.course-select-menu.squash-track[data-squash-variant="menu"] > .squash-thumb) {
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  box-sizing: border-box;
  border-radius: var(--radius-sm);
}

.course-select-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 4px 10px 7px;
  margin-bottom: 2px;
  border-bottom: 1px solid var(--border-soft);
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.course-select-count {
  font-variant-numeric: tabular-nums;
}

.course-select-list {
  display: grid;
  gap: 2px;
}

.course-select-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  min-height: 38px;
  padding: 7px 10px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text);
  font-size: var(--fs-small);
  text-align: left;
  cursor: pointer;
  transition: color var(--motion-fast), background-color var(--motion-fast);
}

.course-select-option:hover,
.course-select-option:focus-visible {
  color: var(--accent-strong);
  background: var(--surface-soft);
  outline: none;
}

.course-select-option.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  font-weight: 600;
}

:deep(.course-select-menu.squash-track[data-squash-positioned="true"][data-squash-track="ready"]) .course-select-option.active,
:deep(.course-select-menu.squash-track[data-squash-hover="true"][data-squash-positioned="true"][data-squash-track="ready"]) .course-select-option:is(:hover, :focus-visible) {
  background: transparent;
  color: var(--accent-strong);
}

.course-select-option-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex: 1 1 auto;
  min-width: 0;
}

.course-select-option-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.course-select-option-term {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  color: var(--text-subtle);
  background: var(--surface-soft);
  font-size: var(--fs-caption);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.course-select-option.active .course-select-option-term {
  color: var(--accent-strong);
  background: color-mix(in srgb, var(--surface) 78%, transparent);
}

.course-select-check {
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

.course-select-check.is-visible {
  opacity: 1;
  transform: scale(1);
}

@media (max-width: 620px) {
  .course-select-shell,
  .course-select-trigger {
    width: 100%;
    max-width: 100%;
  }
}

@media (prefers-reduced-motion: reduce) {
  .course-select-trigger,
  .course-select-badge,
  .course-select-chevron,
  .course-select-option,
  .course-select-check {
    transition: none;
  }
}
</style>
