<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ArrowRight,
  BellRing,
  BookOpenCheck,
  CheckCircle2,
  Coffee,
  GripHorizontal,
  Maximize2,
  Minimize2,
  Pause,
  Play,
  RotateCcw,
  Timer,
  X,
} from '@lucide/vue'
import { useFocusTimer } from '../composables/useFocusTimer'
import { vSquashTrack } from '../directives/vSquashTrack'

const props = withDefaults(
  defineProps<{
    enabled?: boolean
    avoidBottomToast?: boolean
  }>(),
  {
    enabled: true,
    avoidBottomToast: false,
  },
)

const route = useRoute()
const router = useRouter()
const timer = useFocusTimer()

const shellRef = ref<HTMLElement | null>(null)
const isDragging = ref(false)
const viewportW = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)
const viewportH = ref(typeof window !== 'undefined' ? window.innerHeight : 800)

let dragPointerId: number | null = null
let dragStartX = 0
let dragStartY = 0
let dragOriginLeft = 0
let dragOriginTop = 0

const isHiddenRoute = computed(() => route.path === '/login')
const isOnTutorRoute = computed(() => route.path === '/tutor')
const shouldRender = computed(
  () => props.enabled && !isHiddenRoute.value && !timer.hasVisibleInlineHost.value && timer.isActiveSession.value,
)

const phaseBadgeText = computed(() => {
  if (timer.phase.value === 'completed') {
    return timer.currentPreset.value.isBreak ? '休息到点' : '专注到点'
  }
  if (timer.phase.value === 'paused') return '已暂停'
  return timer.currentPreset.value.isBreak ? '休息恢复中' : timer.currentPreset.value.shortLabel
})

const taskTypeLabel = computed(() => {
  const type = timer.focusedTask.value?.type
  if (type === 'REVIEW') return '间隔复习'
  if (type === 'READING') return '课程阅读'
  if (type === 'PRACTICE') return '针对练习'
  return '关联任务'
})

const isAlreadyOnFocusedTaskRoute = computed(() => {
  const path = timer.focusedTask.value?.path
  return Boolean(path && route.fullPath === path)
})

const clampedPositionStyle = computed<Record<string, string> | undefined>(() => {
  const pos = timer.customPosition.value
  if (!pos) return undefined
  const width = shellRef.value?.offsetWidth || (timer.collapsed.value ? 200 : 320)
  const height = shellRef.value?.offsetHeight || (timer.collapsed.value ? 44 : 210)
  const maxLeft = Math.max(12, viewportW.value - width - 12)
  const maxTop = Math.max(72, viewportH.value - height - 12)
  const left = Math.min(Math.max(12, pos.left), maxLeft)
  const top = Math.min(Math.max(72, pos.top), maxTop)
  return {
    left: `${left}px`,
    top: `${top}px`,
    right: 'auto',
    bottom: 'auto',
  }
})

function jumpToPath(targetPath?: string) {
  if (!targetPath) return
  void router.push(targetPath)
}

function onStartNextRound() {
  timer.startNextFocusRound()
  const nextPath = timer.focusedTask.value?.path
  if (nextPath && route.fullPath !== nextPath) {
    void router.push(nextPath)
  }
}

function onDragPointerDown(event: PointerEvent) {
  if (event.button !== 0) return
  const target = event.target as HTMLElement | null
  if (target?.closest('button, a, input, select')) return
  const el = shellRef.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  dragPointerId = event.pointerId
  dragStartX = event.clientX
  dragStartY = event.clientY
  dragOriginLeft = rect.left
  dragOriginTop = rect.top
  isDragging.value = false
  try {
    el.setPointerCapture?.(event.pointerId)
  } catch {
    // 测试环境下忽略不支持 setPointerCapture 的节点
  }
  window.addEventListener('pointermove', onDragPointerMove)
  window.addEventListener('pointerup', onDragPointerUp)
  window.addEventListener('pointercancel', onDragPointerUp)
}

function onDragPointerMove(event: PointerEvent) {
  if (dragPointerId === null || event.pointerId !== dragPointerId) return
  const dx = event.clientX - dragStartX
  const dy = event.clientY - dragStartY
  if (!isDragging.value && Math.hypot(dx, dy) < 4) return
  isDragging.value = true
  const el = shellRef.value
  const width = el?.offsetWidth || 300
  const height = el?.offsetHeight || 180
  const maxLeft = Math.max(12, viewportW.value - width - 12)
  const maxTop = Math.max(72, viewportH.value - height - 12)
  timer.setCustomPosition({
    left: Math.min(Math.max(12, dragOriginLeft + dx), maxLeft),
    top: Math.min(Math.max(72, dragOriginTop + dy), maxTop),
  })
}

function cleanupDragListeners() {
  dragPointerId = null
  isDragging.value = false
  window.removeEventListener('pointermove', onDragPointerMove)
  window.removeEventListener('pointerup', onDragPointerUp)
  window.removeEventListener('pointercancel', onDragPointerUp)
}

function onDragPointerUp(event: PointerEvent) {
  if (dragPointerId !== null && event.pointerId === dragPointerId) {
    cleanupDragListeners()
  }
}

function onViewportResize() {
  if (typeof window === 'undefined') return
  viewportW.value = window.innerWidth
  viewportH.value = window.innerHeight
}

onMounted(() => {
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', onViewportResize)
  }
})

onBeforeUnmount(() => {
  cleanupDragListeners()
  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', onViewportResize)
  }
})
</script>

<template>
  <Teleport to="body">
    <Transition name="focus-float-pop">
      <aside
        v-if="shouldRender"
        ref="shellRef"
        class="focus-floating-shell"
        :class="{
          'is-collapsed': timer.collapsed.value,
          'is-completed': timer.phase.value === 'completed',
          'is-break': timer.currentPreset.value.isBreak,
          'is-avoiding-toast': props.avoidBottomToast && !timer.customPosition.value,
          'is-on-tutor': isOnTutorRoute && !timer.customPosition.value,
          'is-dragging': isDragging,
        }"
        :style="clampedPositionStyle"
        :role="timer.phase.value === 'completed' ? 'alert' : 'region'"
        aria-label="全局番茄专注倒计时"
        data-testid="focus-floating-widget"
      >
        <!-- 迷你胶囊形态 -->
        <div
          v-if="timer.collapsed.value"
          class="focus-floating-pill"
          data-testid="focus-floating-pill"
          @pointerdown="onDragPointerDown"
        >
          <span class="focus-status-dot" :class="`phase-${timer.phase.value}`" aria-hidden="true"></span>
          <strong class="focus-pill-clock">{{ timer.formattedClock.value }}</strong>
          <span v-if="timer.focusedTaskTitle.value" class="focus-pill-task">
            {{ timer.focusedTaskTitle.value }}
          </span>
          <span v-else class="focus-pill-task">{{ phaseBadgeText }}</span>
          <button
            type="button"
            class="focus-icon-btn"
            :title="timer.running.value ? '暂停专注计时' : '继续专注计时'"
            :aria-label="timer.running.value ? '暂停专注计时' : '继续专注计时'"
            @click="timer.toggleRun()"
          >
            <Pause v-if="timer.running.value" :size="13" />
            <Play v-else :size="13" />
          </button>
          <button
            type="button"
            class="focus-icon-btn"
            title="展开专注控制面板"
            aria-label="展开专注控制面板"
            data-testid="focus-floating-expand"
            @click="timer.setCollapsed(false)"
          >
            <Maximize2 :size="13" />
          </button>
        </div>

        <!-- 展开卡片形态 -->
        <div v-else class="focus-floating-card" data-testid="focus-floating-card">
          <header
            class="focus-card-head"
            data-testid="focus-floating-drag-handle"
            title="按住可拖动位置，双击恢复右下角停靠"
            @pointerdown="onDragPointerDown"
            @dblclick="timer.setCustomPosition(null)"
          >
            <div class="focus-head-title">
              <span class="focus-head-icon" aria-hidden="true">
                <BellRing v-if="timer.phase.value === 'completed'" :size="15" />
                <Coffee v-else-if="timer.currentPreset.value.isBreak" :size="15" />
                <Timer v-else :size="15" />
              </span>
              <span class="focus-phase-chip">{{ phaseBadgeText }}</span>
              <GripHorizontal :size="13" class="focus-grip-icon" aria-hidden="true" />
            </div>
            <div class="focus-head-tools">
              <button
                v-if="timer.customPosition.value"
                type="button"
                class="focus-icon-btn"
                title="恢复默认右下角停靠"
                aria-label="恢复默认右下角停靠"
                @click="timer.setCustomPosition(null)"
              >
                <RotateCcw :size="13" />
              </button>
              <button
                type="button"
                class="focus-icon-btn"
                title="收起为迷你胶囊"
                aria-label="收起为迷你胶囊"
                data-testid="focus-floating-collapse"
                @click="timer.setCollapsed(true)"
              >
                <Minimize2 :size="13" />
              </button>
              <button
                type="button"
                class="focus-icon-btn"
                title="结束并关闭专注悬浮窗"
                aria-label="结束并关闭专注悬浮窗"
                data-testid="focus-floating-dismiss"
                @click="timer.resetTimer()"
              >
                <X :size="14" />
              </button>
            </div>
          </header>

          <div
            v-squash-track="{ itemSelector: '.focus-preset-chip', variant: 'surface' }"
            class="focus-preset-bar"
            role="group"
            aria-label="切换专注时长预设"
          >
            <button
              v-for="preset in timer.presets"
              :key="preset.key"
              type="button"
              class="focus-preset-chip"
              :class="{ active: timer.selectedPresetKey.value === preset.key }"
              :data-testid="`focus-floating-preset-${preset.key}`"
              @click="timer.selectPreset(preset.key)"
            >
              {{ preset.shortLabel }}
            </button>
          </div>

          <div class="focus-clock-row">
            <strong class="focus-card-clock" data-testid="focus-floating-clock">
              {{ timer.formattedClock.value }}
            </strong>
            <div v-if="timer.phase.value !== 'completed'" class="focus-clock-btns">
              <button
                type="button"
                class="button button-dark button-small"
                data-testid="focus-floating-toggle"
                @click="timer.toggleRun()"
              >
                <Pause v-if="timer.running.value" :size="13" />
                <Play v-else :size="13" />
                <span>{{ timer.running.value ? '暂停' : '继续' }}</span>
              </button>
              <button
                type="button"
                class="button button-outline button-small"
                data-testid="focus-floating-reset"
                @click="timer.resetTimer()"
              >
                重置
              </button>
            </div>
          </div>

          <div class="focus-progress-track" aria-hidden="true">
            <i :style="{ width: `${timer.progressPct.value}%` }"></i>
          </div>

          <div v-if="timer.focusedTask.value" class="focus-task-strip">
            <div class="focus-task-meta">
              <span class="focus-task-kind">{{ taskTypeLabel }}</span>
              <span
                v-if="timer.focusedTask.value.state === 'COMPLETED'"
                class="focus-task-done-badge"
              >
                <CheckCircle2 :size="12" aria-hidden="true" />已完成
              </span>
            </div>
            <div class="focus-task-row">
              <strong class="focus-task-name">{{ timer.focusedTask.value.title }}</strong>
              <button
                v-if="timer.focusedTask.value.path && !isAlreadyOnFocusedTaskRoute"
                type="button"
                class="focus-link-btn"
                data-testid="focus-floating-jump-task"
                @click="jumpToPath(timer.focusedTask.value.path)"
              >
                <span>去完成</span>
                <ArrowRight :size="12" aria-hidden="true" />
              </button>
              <span v-else-if="isAlreadyOnFocusedTaskRoute" class="focus-here-tag">当前学习页</span>
            </div>
          </div>

          <div
            v-if="timer.verificationFeedback.value"
            class="focus-verify-feedback"
            :class="`is-${timer.verificationFeedback.value.kind}`"
            role="status"
            data-testid="focus-floating-verify-feedback"
          >
            <p>{{ timer.verificationFeedback.value.message }}</p>
            <button
              v-if="
                timer.verificationFeedback.value.kind === 'blocked' &&
                timer.verificationFeedback.value.taskPath &&
                route.fullPath !== timer.verificationFeedback.value.taskPath
              "
              type="button"
              class="focus-link-btn"
              @click="jumpToPath(timer.verificationFeedback.value.taskPath)"
            >
              <span>前往该任务页</span>
              <ArrowRight :size="12" aria-hidden="true" />
            </button>
          </div>

          <!-- 倒计时归零闭环操作区 -->
          <div v-if="timer.phase.value === 'completed'" class="focus-complete-box">
            <p class="focus-complete-copy">{{ timer.finishedNotice.value }}</p>
            <div class="focus-complete-actions">
              <template v-if="!timer.currentPreset.value.isBreak">
                <button
                  v-if="timer.focusedTask.value && timer.focusedTask.value.state === 'PENDING'"
                  type="button"
                  class="button button-dark button-small"
                  :disabled="timer.verifyingTask.value"
                  data-testid="focus-floating-complete-task"
                  @click="timer.completeFocusedTask()"
                >
                  <BookOpenCheck :size="13" />
                  <span>{{ timer.verifyingTask.value ? '核验中…' : '核验并标记完成' }}</span>
                </button>
                <button
                  type="button"
                  class="button button-outline button-small"
                  data-testid="focus-floating-start-break"
                  @click="timer.startBreak()"
                >
                  <Coffee :size="13" />
                  <span>休息 5 分钟</span>
                </button>
                <button
                  type="button"
                  class="button button-outline button-small"
                  @click="jumpToPath('/study-plan')"
                >
                  回每日计划
                </button>
              </template>
              <template v-else>
                <button
                  type="button"
                  class="button button-dark button-small"
                  data-testid="focus-floating-next-round"
                  @click="onStartNextRound"
                >
                  <Play :size="13" />
                  <span>开始下一轮专注</span>
                </button>
                <button
                  type="button"
                  class="button button-outline button-small"
                  @click="jumpToPath('/study-plan')"
                >
                  回每日计划
                </button>
              </template>
            </div>
          </div>

          <!-- 运行/暂停态快捷核验与回计划页闭环条 -->
          <div v-else class="focus-running-foot">
            <button
              v-if="
                !timer.currentPreset.value.isBreak &&
                timer.focusedTask.value &&
                timer.focusedTask.value.state === 'PENDING'
              "
              type="button"
              class="focus-foot-action"
              :disabled="timer.verifyingTask.value"
              data-testid="focus-floating-verify-running"
              @click="timer.completeFocusedTask()"
            >
              <BookOpenCheck :size="13" aria-hidden="true" />
              <span>{{ timer.verifyingTask.value ? '核验中…' : '已完成学习？核验标记' }}</span>
            </button>
            <button
              type="button"
              class="focus-link-btn"
              data-testid="focus-floating-goto-plan"
              @click="jumpToPath('/study-plan')"
            >
              <span>每日计划</span>
              <ArrowRight :size="12" aria-hidden="true" />
            </button>
          </div>
        </div>
      </aside>
    </Transition>
  </Teleport>
</template>

<style scoped>
.focus-floating-shell {
  position: fixed;
  right: 22px;
  bottom: 22px;
  z-index: var(--z-floating);
  max-width: calc(100vw - 24px);
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
}

.focus-floating-shell.is-collapsed {
  border-radius: var(--radius-pill);
}

.focus-floating-shell.is-completed {
  border-color: var(--border-focus);
}

.focus-floating-shell.is-on-tutor {
  bottom: 96px;
}

.focus-floating-shell.is-avoiding-toast {
  bottom: 108px;
}

.focus-floating-shell.is-dragging {
  user-select: none;
  cursor: grabbing;
}

.focus-floating-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 40px;
  padding: 6px 10px 6px 12px;
  cursor: grab;
  touch-action: none;
}

.focus-status-dot {
  width: 8px;
  height: 8px;
  flex-shrink: 0;
  border-radius: var(--radius-pill);
  background: var(--accent);
}

.focus-status-dot.phase-paused {
  background: var(--warning);
}

.focus-status-dot.phase-completed {
  background: var(--accent-strong);
}

.focus-pill-clock {
  font-family: var(--font-mono);
  font-size: var(--fs-body);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--text);
}

.focus-pill-task {
  max-width: 132px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.focus-floating-card {
  display: grid;
  gap: 10px;
  width: min(324px, calc(100vw - 24px));
  padding: 12px 14px;
}

.focus-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  cursor: grab;
  touch-action: none;
}

.focus-head-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.focus-head-icon {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.focus-phase-chip {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.is-completed .focus-phase-chip {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.focus-grip-icon {
  color: var(--text-subtle);
  flex-shrink: 0;
}

.focus-head-tools {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.focus-icon-btn {
  width: 26px;
  height: 26px;
  min-height: 26px;
  display: grid;
  place-items: center;
  padding: 0;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  transition: background-color var(--motion-fast), color var(--motion-fast);
}

.focus-icon-btn:hover {
  background: var(--surface-tint);
  color: var(--text);
}

.focus-icon-btn:focus-visible {
  outline: none;
  box-shadow: var(--focus-ring);
}

.focus-preset-bar {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px;
  padding: 3px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.focus-preset-chip {
  padding: 4px 6px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  text-align: center;
  cursor: pointer;
}

.focus-preset-chip.active {
  color: var(--accent-strong);
  background: var(--surface);
  box-shadow: var(--shadow-xs);
}

.focus-preset-bar.squash-ready .focus-preset-chip.active {
  background: transparent;
  box-shadow: none;
}

.focus-clock-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.focus-card-clock {
  font-family: var(--font-mono);
  font-size: var(--fs-display-lg);
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
  color: var(--text);
}

.focus-clock-btns {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.focus-progress-track {
  height: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
}

.focus-progress-track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 250ms linear;
}

.focus-task-strip {
  display: grid;
  gap: 4px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.focus-task-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.focus-task-kind {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.focus-task-done-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.focus-task-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.focus-task-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.focus-here-tag {
  flex-shrink: 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.focus-link-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  flex-shrink: 0;
  padding: 2px 6px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.focus-link-btn:hover {
  background: var(--accent-soft);
}

.focus-verify-feedback {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.focus-verify-feedback.is-blocked,
.focus-verify-feedback.is-error {
  background: var(--warning-soft);
  color: var(--warning);
}

.focus-verify-feedback p {
  margin: 0;
  flex: 1 1 180px;
  min-width: 0;
  overflow-wrap: anywhere;
}

.focus-complete-box {
  display: grid;
  gap: 8px;
  padding-top: 4px;
  border-top: 1px solid var(--border-soft);
}

.focus-complete-copy {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.focus-complete-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.focus-running-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 4px;
  border-top: 1px solid var(--border-soft);
}

.focus-foot-action {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.focus-foot-action:hover:not(:disabled) {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.focus-foot-action:disabled {
  opacity: 0.65;
  cursor: default;
}

.focus-float-pop-leave-active {
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .focus-float-pop-enter-active,
  .focus-float-pop-leave-active {
    transition: opacity 160ms cubic-bezier(0.2, 0, 0, 1), transform 180ms cubic-bezier(0.22, 1, 0.36, 1);
  }
  .focus-float-pop-enter-from,
  .focus-float-pop-leave-to {
    opacity: 0;
    transform: translateY(10px) scale(0.97);
  }
  .focus-icon-btn:not(:disabled):active {
    scale: 0.96;
  }
}

@media (max-width: 620px) {
  .focus-floating-shell {
    right: 14px;
    bottom: 74px;
  }
  .focus-floating-shell.is-avoiding-toast {
    bottom: 152px;
  }
}

@media print {
  .focus-floating-shell {
    display: none;
  }
}
</style>
