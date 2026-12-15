<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { BookmarkPlus, CheckCircle2, Download, FileCode2, FileSpreadsheet, FileText, FolderKanban, GitCompareArrows, RefreshCw, X } from '@lucide/vue'
import MarkdownContent from './MarkdownContent.vue'
import MermaidDiagram from './MermaidDiagram.vue'
import type {
  Course,
  KnowledgePoint,
  SaveWorkspaceNotePayload,
  SaveWorkspaceNoteResponse,
  WorkspaceFileItem,
  WorkspaceFileListResponse,
} from '../api/types'

const props = withDefaults(defineProps<{
  open: boolean
  workspace: WorkspaceFileListResponse | null
  loading?: boolean
  error?: string
  highlightFilename?: string
  courses?: Course[]
  knowledgePoints?: KnowledgePoint[]
  defaultCourseId?: number
  defaultKnowledgePointId?: number
  downloading?: boolean
  savingNote?: boolean
  saveNoteResult?: SaveWorkspaceNoteResponse | null
  saveNoteError?: string
}>(), {
  loading: false,
  error: '',
  highlightFilename: '',
  courses: () => [],
  knowledgePoints: () => [],
  defaultCourseId: undefined,
  defaultKnowledgePointId: undefined,
  downloading: false,
  savingNote: false,
  saveNoteResult: null,
  saveNoteError: '',
})

const emit = defineEmits<{
  close: []
  refresh: []
  download: [filename: string]
  'save-note': [payload: { filename: string; request: SaveWorkspaceNotePayload }]
  'open-note-target': [targetPath: string]
}>()

const selectedFilename = ref('')
const viewTab = ref<'preview' | 'diff'>('preview')
const selectedRevisionNum = ref<number | null>(null)

const saveFormOpen = ref(false)
const chosenCourseId = ref<number | undefined>(props.defaultCourseId)
const chosenPointId = ref<number | undefined>(props.defaultKnowledgePointId)
const noteTitleInput = ref('')
const noteTagsInput = ref('工作区产物')

const files = computed(() => props.workspace?.files || [])

const activeFile = computed<WorkspaceFileItem | null>(() => {
  if (!files.value.length) return null
  return files.value.find(f => f.filename === selectedFilename.value) || files.value[0]
})

const activeRevision = computed(() => {
  const file = activeFile.value
  if (!file || !file.revisions?.length) return null
  if (selectedRevisionNum.value != null) {
    const matched = file.revisions.find(r => r.revision === selectedRevisionNum.value)
    if (matched) return matched
  }
  return file.revisions[file.revisions.length - 1]
})

const activeDiffLines = computed(() => {
  const raw = activeRevision.value?.diffPreview || activeFile.value?.lastDiffPreview || ''
  if (!raw.trim()) return []
  return raw.split(/\r?\n/).map((line, index) => {
    let kind: 'meta' | 'hunk' | 'add' | 'del' | 'ctx' = 'ctx'
    if (line.startsWith('--- ') || line.startsWith('+++ ')) kind = 'meta'
    else if (line.startsWith('@@')) kind = 'hunk'
    else if (line.startsWith('+')) kind = 'add'
    else if (line.startsWith('-')) kind = 'del'
    return { id: index, kind, text: line }
  })
})

const csvGrid = computed(() => {
  const file = activeFile.value
  if (!file || file.extension !== '.csv') return { headers: [] as string[], rows: [] as string[][] }
  const lines = file.content.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
  if (!lines.length) return { headers: [] as string[], rows: [] as string[][] }
  const parseRow = (line: string) => {
    const out: string[] = []
    let cur = ''
    let inQuotes = false
    for (let i = 0; i < line.length; i++) {
      const ch = line[i]
      if (ch === '"') {
        if (inQuotes && line[i + 1] === '"') {
          cur += '"'
          i++
        } else {
          inQuotes = !inQuotes
        }
      } else if (ch === ',' && !inQuotes) {
        out.push(cur.trim())
        cur = ''
      } else {
        cur += ch
      }
    }
    out.push(cur.trim())
    return out
  }
  const parsed = lines.slice(0, 60).map(parseRow)
  return {
    headers: parsed[0] || [],
    rows: parsed.slice(1),
  }
})

const filteredPoints = computed(() => {
  if (!props.knowledgePoints?.length) return []
  if (!chosenCourseId.value) return props.knowledgePoints
  return props.knowledgePoints.filter(p => p.courseId === chosenCourseId.value)
})

const quotaSummary = computed(() => {
  if (!props.workspace) return ''
  const kb = (props.workspace.totalBytes / 1024).toFixed(1)
  return `${props.workspace.fileCount}/${props.workspace.maxFiles} 文件 · ${kb} KB`
})

watch(
  () => props.highlightFilename,
  (next) => {
    if (next) {
      selectedFilename.value = next
      selectedRevisionNum.value = null
      viewTab.value = 'preview'
    }
  },
)

watch(
  files,
  (list) => {
    if (!list.length) {
      selectedFilename.value = ''
      saveFormOpen.value = false
      return
    }
    if (!list.some(f => f.filename === selectedFilename.value)) {
      selectedFilename.value = list[0].filename
      selectedRevisionNum.value = null
    }
  },
  { immediate: true },
)

watch(
  activeFile,
  (file) => {
    if (file) {
      selectedRevisionNum.value = null
      noteTitleInput.value = file.filename.replace(/\.(md|mmd|csv|txt)$/i, '')
    }
  },
  { immediate: true },
)

watch(
  () => [props.defaultCourseId, props.courses, props.defaultKnowledgePointId, props.knowledgePoints] as const,
  ([defCourse, courseList, defPoint, pointList]) => {
    if (!chosenCourseId.value) {
      chosenCourseId.value = defCourse || courseList?.[0]?.id
    }
    if (!chosenPointId.value) {
      const candidatePoints = chosenCourseId.value
        ? (pointList || []).filter(p => p.courseId === chosenCourseId.value)
        : (pointList || [])
      chosenPointId.value = defPoint || candidatePoints[0]?.id
    }
  },
  { immediate: true },
)

watch(chosenCourseId, (nextCourseId) => {
  if (!nextCourseId) return
  const matching = (props.knowledgePoints || []).filter(p => p.courseId === nextCourseId)
  if (!matching.some(p => p.id === chosenPointId.value)) {
    chosenPointId.value = matching[0]?.id
  }
})

function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 1024) return `${Math.max(0, Math.round(bytes))} B`
  return `${(bytes / 1024).toFixed(1)} KB`
}

function submitSaveToNote() {
  const file = activeFile.value
  if (!file || !chosenCourseId.value || !chosenPointId.value || props.savingNote) return
  const tags = noteTagsInput.value
    .split(/[,，\s]+/)
    .map(t => t.trim())
    .filter(Boolean)
    .slice(0, 6)
  emit('save-note', {
    filename: file.filename,
    request: {
      courseId: chosenCourseId.value,
      knowledgePointId: chosenPointId.value,
      title: noteTitleInput.value.trim() || file.filename.replace(/\.(md|mmd|csv|txt)$/i, ''),
      tags: tags.length ? tags : ['工作区产物'],
    },
  })
}
</script>

<template>
  <aside
    v-if="open"
    class="tutor-workspace-drawer"
    data-testid="tutor-workspace-drawer"
    aria-label="学习产物工作区"
  >
    <header class="ws-drawer-head">
      <div class="ws-drawer-title">
        <FolderKanban :size="15" aria-hidden="true" />
        <strong>学习产物工作区</strong>
        <span v-if="quotaSummary" class="ws-quota-pill">{{ quotaSummary }}</span>
      </div>
      <div class="ws-drawer-head-actions">
        <button
          type="button"
          class="icon-button"
          title="刷新工作区列表"
          aria-label="刷新工作区列表"
          :disabled="loading"
          data-testid="tutor-workspace-refresh"
          @click="emit('refresh')"
        >
          <RefreshCw :size="14" />
        </button>
        <button
          type="button"
          class="icon-button"
          title="关闭工作区抽屉"
          aria-label="关闭工作区抽屉"
          data-testid="tutor-workspace-close"
          @click="emit('close')"
        >
          <X :size="15" />
        </button>
      </div>
    </header>

    <div class="ws-drawer-body">
      <p v-if="error" class="ws-inline-error" role="alert" data-testid="tutor-workspace-error">
        {{ error }}
      </p>

      <div v-if="loading && !files.length" class="ws-empty-state">
        <strong>正在读取会话学习产物…</strong>
      </div>

      <div v-else-if="!files.length" class="ws-empty-state" data-testid="tutor-workspace-empty">
        <FileText :size="20" aria-hidden="true" />
        <strong>当前会话尚无工作区产物</strong>
        <p>可让助教为您「整理 Markdown 复习讲义」「绘制 Mermaid 架构图」或「生成错题复习清单 CSV」，产出后可在此预览渲染、对比修订 Diff 与转存笔记。</p>
      </div>

      <template v-else-if="activeFile">
        <div class="ws-file-tabs" role="tablist" aria-label="会话工作区文件列表">
          <button
            v-for="file in files"
            :key="file.filename"
            type="button"
            role="tab"
            class="ws-file-tab"
            :class="{ active: file.filename === activeFile.filename }"
            :aria-selected="file.filename === activeFile.filename"
            :data-testid="`tutor-workspace-file-${file.filename}`"
            @click="selectedFilename = file.filename; saveFormOpen = false"
          >
            <FileCode2 v-if="file.extension === '.mmd'" :size="13" aria-hidden="true" />
            <FileSpreadsheet v-else-if="file.extension === '.csv'" :size="13" aria-hidden="true" />
            <FileText v-else :size="13" aria-hidden="true" />
            <span class="ws-file-tab-name">{{ file.filename }}</span>
            <em class="ws-rev-badge">v{{ file.revision }}</em>
          </button>
        </div>

        <div class="ws-file-meta-card">
          <div class="ws-file-meta-top">
            <span class="ws-file-ext-chip">{{ activeFile.extension }}</span>
            <span class="ws-file-size">{{ formatFileSize(activeFile.sizeBytes) }}</span>
            <span v-if="activeFile.addedLines || activeFile.removedLines" class="ws-diff-stats">
              +{{ activeFile.addedLines }} / -{{ activeFile.removedLines }}
            </span>
          </div>
          <p class="ws-file-summary">{{ activeFile.summary }}</p>

          <div class="ws-mode-switch" role="tablist" aria-label="文件视图切换">
            <button
              type="button"
              role="tab"
              class="ws-mode-btn"
              :class="{ active: viewTab === 'preview' }"
              :aria-selected="viewTab === 'preview'"
              data-testid="tutor-workspace-tab-preview"
              @click="viewTab = 'preview'"
            >
              内容预览
            </button>
            <button
              type="button"
              role="tab"
              class="ws-mode-btn"
              :class="{ active: viewTab === 'diff' }"
              :aria-selected="viewTab === 'diff'"
              data-testid="tutor-workspace-tab-diff"
              @click="viewTab = 'diff'"
            >
              <GitCompareArrows :size="13" aria-hidden="true" />
              <span>修订对比 ({{ activeFile.revisions.length }})</span>
            </button>
          </div>
        </div>

        <div v-if="viewTab === 'preview'" class="ws-preview-surface" data-testid="tutor-workspace-preview">
          <MarkdownContent v-if="activeFile.extension === '.md'" :content="activeFile.content" />
          <MermaidDiagram v-else-if="activeFile.extension === '.mmd'" :code="activeFile.content" />
          <div v-else-if="activeFile.extension === '.csv'" class="ws-csv-wrap">
            <table class="ws-csv-table">
              <thead>
                <tr>
                  <th v-for="(header, idx) in csvGrid.headers" :key="idx" scope="col">{{ header }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(row, rIdx) in csvGrid.rows" :key="rIdx">
                  <td v-for="(cell, cIdx) in row" :key="cIdx">{{ cell }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <pre v-else class="ws-text-preview"><code>{{ activeFile.content }}</code></pre>
        </div>

        <div v-else class="ws-diff-surface" data-testid="tutor-workspace-diff">
          <div v-if="activeFile.revisions.length > 1" class="ws-revision-pills">
            <button
              v-for="rev in activeFile.revisions"
              :key="rev.revision"
              type="button"
              class="ws-rev-pill"
              :class="{ active: activeRevision?.revision === rev.revision }"
              @click="selectedRevisionNum = rev.revision"
            >
              v{{ rev.revision }} · {{ rev.action === 'PATCHED' ? '局部修订' : rev.action === 'UPDATED' ? '全量更新' : '初始创建' }}
            </button>
          </div>
          <p v-if="activeRevision?.summary" class="ws-rev-note">
            v{{ activeRevision.revision }} 说明：{{ activeRevision.summary }}
          </p>
          <div v-if="activeDiffLines.length" class="ws-diff-lines">
            <div
              v-for="line in activeDiffLines"
              :key="line.id"
              class="ws-diff-line"
              :class="`is-${line.kind}`"
            >
              {{ line.text }}
            </div>
          </div>
          <p v-else class="ws-diff-empty">当前版本暂无行级变化记录。</p>
        </div>

        <div class="ws-actions-bar">
          <button
            type="button"
            class="button button-outline button-small"
            :disabled="downloading"
            data-testid="tutor-workspace-download"
            @click="emit('download', activeFile.filename)"
          >
            <Download :size="13" aria-hidden="true" />
            <span>{{ downloading ? '下载中...' : '下载文件' }}</span>
          </button>
          <button
            type="button"
            class="button button-dark button-small"
            data-testid="tutor-workspace-save-note-toggle"
            @click="saveFormOpen = !saveFormOpen"
          >
            <BookmarkPlus :size="13" aria-hidden="true" />
            <span>{{ saveFormOpen ? '收起转存' : '一键转存到笔记' }}</span>
          </button>
        </div>

        <div v-if="saveFormOpen" class="ws-save-note-card" data-testid="tutor-workspace-save-note-form">
          <label class="ws-field">
            <span>所属课程（必选）</span>
            <select v-model="chosenCourseId" data-testid="tutor-workspace-note-course">
              <option v-if="!courses.length" :value="undefined">暂无可选课程</option>
              <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.name }}</option>
            </select>
          </label>
          <label class="ws-field">
            <span>关联知识点（必选）</span>
            <select v-model="chosenPointId" data-testid="tutor-workspace-note-point">
              <option v-if="!filteredPoints.length" :value="undefined">当前课程暂无知识点</option>
              <option v-for="kp in filteredPoints" :key="kp.id" :value="kp.id">{{ kp.name }}</option>
            </select>
          </label>
          <label class="ws-field">
            <span>笔记标题</span>
            <input v-model="noteTitleInput" type="text" maxlength="160" data-testid="tutor-workspace-note-title">
          </label>
          <label class="ws-field">
            <span>标签（逗号分隔）</span>
            <input v-model="noteTagsInput" type="text" maxlength="120" placeholder="工作区产物, 复习总结">
          </label>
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
          <button
            type="button"
            class="button button-dark button-small"
            :disabled="savingNote || !chosenCourseId || !chosenPointId"
            data-testid="tutor-workspace-save-note-submit"
            @click="submitSaveToNote"
          >
            {{ savingNote ? '正在转存...' : '确认转存为个人笔记' }}
          </button>
        </div>
      </template>
    </div>
  </aside>
</template>

<style scoped>
.tutor-workspace-drawer {
  width: 348px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--surface-soft);
  border-left: 1px solid var(--border-default);
}

.ws-drawer-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-soft);
}

.ws-drawer-title {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px 7px;
  min-width: 0;
  color: var(--text);
  font-size: 14px;
}

.ws-drawer-title strong {
  white-space: nowrap;
}

.ws-drawer-title svg {
  color: var(--accent);
  flex-shrink: 0;
}

.ws-quota-pill {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: 12px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.ws-drawer-head-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.ws-drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.ws-inline-error {
  margin: 0;
  padding: 8px 10px;
  border-radius: var(--radius-xs);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
  color: var(--danger);
  font-size: 12px;
  line-height: 1.5;
}

.ws-empty-state {
  display: grid;
  justify-items: center;
  text-align: center;
  gap: 8px;
  padding: 24px 14px;
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text-muted);
}

.ws-empty-state strong {
  color: var(--text);
  font-size: 14px;
}

.ws-empty-state p {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
}

.ws-file-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ws-file-tab {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  max-width: 100%;
  min-height: 28px;
  padding: 3px 9px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.ws-file-tab.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
  font-weight: 600;
}

.ws-file-tab-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 170px;
}

.ws-rev-badge {
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--text-subtle);
}

.ws-file-meta-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface);
}

.ws-file-meta-top {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}

.ws-file-ext-chip {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text);
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 600;
}

.ws-file-size,
.ws-diff-stats {
  color: var(--text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.ws-file-summary {
  margin: 0;
  color: var(--text);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.ws-mode-switch {
  display: inline-flex;
  align-self: flex-start;
  gap: 2px;
  padding: 2px;
  background: var(--surface-tint);
  border-radius: var(--radius-xs);
}

.ws-mode-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 2px 10px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
}

.ws-mode-btn.active {
  background: var(--surface);
  color: var(--accent-strong);
  font-weight: 600;
  box-shadow: var(--shadow-xs);
}

.ws-preview-surface,
.ws-diff-surface {
  padding: 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  min-width: 0;
  overflow-x: auto;
}

.ws-csv-wrap {
  overflow-x: auto;
}

.ws-csv-table {
  width: 100%;
  border-collapse: collapse;
  border: 1px solid var(--border-soft);
  font-size: 12px;
}

.ws-csv-table th,
.ws-csv-table td {
  padding: 7px 10px;
  border: 1px solid var(--border-soft);
  text-align: left;
  color: var(--text);
}

.ws-csv-table th {
  background: var(--surface-soft);
  font-weight: 600;
}

.ws-text-preview {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.6;
  color: var(--text);
}

.ws-revision-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 8px;
}

.ws-rev-pill {
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
}

.ws-rev-pill.active {
  border-color: var(--border-focus);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.ws-rev-note,
.ws-diff-empty {
  margin: 0 0 8px;
  color: var(--text-muted);
  font-size: 12px;
}

.ws-diff-lines {
  display: grid;
  gap: 2px;
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.5;
}

.ws-diff-line {
  padding: 1px 6px;
  border-radius: var(--radius-xs);
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--text);
}

.ws-diff-line.is-meta,
.ws-diff-line.is-hunk {
  color: var(--info-strong);
  background: var(--info-soft);
}

.ws-diff-line.is-add {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.ws-diff-line.is-del {
  color: var(--danger);
  background: var(--danger-soft);
}

.ws-actions-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.ws-save-note-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
}

.ws-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.ws-field span {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-muted);
}

.ws-field select,
.ws-field input {
  min-height: 32px;
  padding: 4px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  font-size: 13px;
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
  font-size: 12px;
}

.ws-link-btn {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 700;
  text-decoration: underline;
  cursor: pointer;
}

@media (max-width: 1120px) {
  .tutor-workspace-drawer {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    z-index: 25;
    width: min(348px, 90%);
    box-shadow: var(--shadow-md);
  }
}

@media (max-width: 620px) {
  .tutor-workspace-drawer {
    width: 100%;
  }
}
</style>
