<script setup lang="ts">
import { CheckCircle2 } from '@lucide/vue'
import type { Course, KnowledgePoint } from '../api/types'

defineProps<{
  courses: Course[]
  filteredPoints: KnowledgePoint[]
  chosenCourseId?: number
  chosenPointId?: number
  noteTitleInput: string
  noteTagsInput: string
  savingNote: boolean
  saveNoteError: string
  saveNoteResult: { summary: string; targetPath?: string } | null
}>()

const emit = defineEmits<{
  'update:chosenCourseId': [value: number | undefined]
  'update:chosenPointId': [value: number | undefined]
  'update:noteTitleInput': [value: string]
  'update:noteTagsInput': [value: string]
  submit: []
  'open-note-target': [targetPath: string]
}>()

function onCourseChange(event: Event) {
  const raw = (event.target as HTMLSelectElement).value
  emit('update:chosenCourseId', raw ? Number(raw) : undefined)
}

function onPointChange(event: Event) {
  const raw = (event.target as HTMLSelectElement).value
  emit('update:chosenPointId', raw ? Number(raw) : undefined)
}
</script>

<template>
  <div class="ws-save-note-card" data-testid="tutor-workspace-save-note-form">
    <div class="ws-save-grid">
      <label class="ws-field">
        <span>所属课程（必选）</span>
        <select :value="chosenCourseId" data-testid="tutor-workspace-note-course" @change="onCourseChange">
          <option v-if="!courses.length" :value="undefined">暂无可选课程</option>
          <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.name }}</option>
        </select>
      </label>
      <label class="ws-field">
        <span>关联知识点（必选）</span>
        <select :value="chosenPointId" data-testid="tutor-workspace-note-point" @change="onPointChange">
          <option v-if="!filteredPoints.length" :value="undefined">当前课程暂无知识点</option>
          <option v-for="kp in filteredPoints" :key="kp.id" :value="kp.id">{{ kp.name }}</option>
        </select>
      </label>
      <label class="ws-field">
        <span>笔记标题</span>
        <input
          :value="noteTitleInput"
          type="text"
          maxlength="160"
          data-testid="tutor-workspace-note-title"
          @input="emit('update:noteTitleInput', ($event.target as HTMLInputElement).value)"
        >
      </label>
      <label class="ws-field">
        <span>标签（逗号分隔）</span>
        <input
          :value="noteTagsInput"
          type="text"
          maxlength="120"
          placeholder="工作区产物, 复习总结"
          @input="emit('update:noteTagsInput', ($event.target as HTMLInputElement).value)"
        >
      </label>
    </div>
    <p v-if="saveNoteError" class="ws-inline-error" role="alert" data-testid="tutor-workspace-note-error">
      {{ saveNoteError }}
    </p>
    <div v-if="saveNoteResult" class="ws-save-success" data-testid="tutor-workspace-note-success">
      <CheckCircle2 :size="14" aria-hidden="true" />
      <span>{{ saveNoteResult.summary }}</span>
      <button
        v-if="saveNoteResult.targetPath"
        type="button"
        class="ws-link-btn"
        @click="emit('open-note-target', saveNoteResult.targetPath)"
      >
        前往笔记查看
      </button>
    </div>
    <div class="ws-save-footer">
      <button
        type="button"
        class="button button-dark button-small"
        :disabled="savingNote || !chosenCourseId || !chosenPointId"
        data-testid="tutor-workspace-save-note-submit"
        @click="emit('submit')"
      >
        {{ savingNote ? '正在转存...' : '确认转存为个人笔记' }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.ws-save-note-card {
  flex-shrink: 0;
  max-height: 46%;
  overflow-y: auto;
  overscroll-behavior: contain;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-default);
  background: var(--surface-soft);
}

.ws-save-grid {
  display: grid;
  grid-template-columns: 1fr;
  gap: 8px 12px;
}

.ws-save-footer {
  display: flex;
  justify-content: flex-end;
}

.ws-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.ws-field span {
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--text-muted);
}

.ws-field select,
.ws-field input {
  min-height: 32px;
  padding: 4px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
}

.ws-inline-error {
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
  overflow-wrap: anywhere;
}

.ws-save-success {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 7px 10px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
}

.ws-link-btn {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 700;
  text-decoration: underline;
  cursor: pointer;
}
</style>
