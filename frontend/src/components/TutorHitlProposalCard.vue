<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  ArrowRight,
  BookMarked,
  CalendarPlus,
  Check,
  CheckCircle2,
  CircleAlert,
  Clock3,
  Edit3,
  Layers,
  RotateCcw,
  XCircle,
} from '@lucide/vue'
import type { HitlProposalItem } from '../api/types'

const props = withDefaults(defineProps<{
  proposal: HitlProposalItem
  busy?: boolean
  errorMessage?: string
}>(), {
  busy: false,
  errorMessage: '',
})

const emit = defineEmits<{
  approve: [payload: { proposalId: string; overrides?: Record<string, unknown> }]
  reject: [payload: { proposalId: string; reason?: string }]
  'open-target': [path: string]
}>()

const editOpen = ref(false)
const editTitle = ref('')
const editContent = ref('')
const editMinutes = ref<number>(15)
const editReason = ref('')

function syncDraftFromProposal(item: HitlProposalItem) {
  const payload = item.payload || {}
  editTitle.value = typeof payload.title === 'string' ? payload.title : (item.title || '')
  editContent.value = typeof payload.content === 'string' ? payload.content : ''
  const mins = Number(payload.minutes)
  editMinutes.value = Number.isFinite(mins) && mins >= 5 ? Math.min(60, Math.round(mins)) : 15
  editReason.value = typeof payload.reason === 'string' ? payload.reason : (item.summary || '')
}

watch(
  () => props.proposal,
  (next) => {
    syncDraftFromProposal(next)
  },
  { immediate: true, deep: true },
)

const statusUpper = computed(() => String(props.proposal.status || 'PENDING').toUpperCase())
const canDecide = computed(() => statusUpper.value === 'PENDING' || statusUpper.value === 'FAILED')
const hasEditableFields = computed(() =>
  canDecide.value && Array.isArray(props.proposal.editableFields) && props.proposal.editableFields.length > 0
)

const statusBadgeText = computed(() => {
  switch (statusUpper.value) {
    case 'APPROVED':
      return '已确认执行'
    case 'REJECTED':
      return '已拒绝'
    case 'EXPIRED':
      return '已过期'
    case 'FAILED':
      return '执行失败'
    default:
      return '待你确认'
  }
})

const statusClass = computed(() => {
  switch (statusUpper.value) {
    case 'APPROVED':
      return 'is-approved'
    case 'REJECTED':
    case 'EXPIRED':
      return 'is-muted'
    case 'FAILED':
      return 'is-failed'
    default:
      return 'is-pending'
  }
})

const actionBadgeLabel = computed(() => props.proposal.actionLabel || '学习行动建议')

const previewMeta = computed(() => {
  const payload = props.proposal.payload || {}
  const items: Array<{ label: string; value: string }> = []
  if (typeof payload.knowledgePointName === 'string' && payload.knowledgePointName.trim()) {
    items.push({ label: '关联知识点', value: payload.knowledgePointName.trim() })
  }
  if (props.proposal.actionType === 'ADD_STUDY_PLAN_ITEM') {
    const typeMap: Record<string, string> = { REVIEW: '错题复习', READING: '课程阅读', PRACTICE: '专项练习' }
    const taskType = String(payload.taskType || 'PRACTICE')
    items.push({ label: '任务类型', value: typeMap[taskType] || taskType })
    if (payload.minutes) {
      items.push({ label: '建议时长', value: `${payload.minutes} 分钟` })
    }
  }
  if (props.proposal.actionType === 'CREATE_LEARNING_NOTE' && Array.isArray(payload.tags) && payload.tags.length) {
    items.push({ label: '笔记标签', value: payload.tags.map(String).join(' · ') })
  }
  if (props.proposal.actionType === 'SCHEDULE_WRONG_REVIEW' && typeof payload.questionSummary === 'string' && payload.questionSummary.trim()) {
    items.push({ label: '错题摘要', value: payload.questionSummary.trim() })
  }
  return items
})

const notePreviewExcerpt = computed(() => {
  if (props.proposal.actionType !== 'CREATE_LEARNING_NOTE') return ''
  const raw = typeof props.proposal.payload?.content === 'string' ? props.proposal.payload.content.trim() : ''
  if (!raw) return ''
  return raw.length > 220 ? `${raw.slice(0, 220)}...` : raw
})

const remainingHint = computed(() => {
  if (statusUpper.value !== 'PENDING') return ''
  const sec = Number(props.proposal.remainingSeconds || 0)
  if (sec <= 0) return '即将过期'
  const mins = Math.max(1, Math.ceil(sec / 60))
  return `约 ${mins} 分钟内有效`
})

const effectiveError = computed(() => {
  if (props.errorMessage?.trim()) return props.errorMessage.trim()
  if (statusUpper.value === 'FAILED' && props.proposal.errorMessage?.trim()) {
    return props.proposal.errorMessage.trim()
  }
  return ''
})

function buildOverrides(): Record<string, unknown> | undefined {
  if (!hasEditableFields.value || !editOpen.value) return undefined
  if (props.proposal.actionType === 'CREATE_LEARNING_NOTE') {
    const out: Record<string, unknown> = {}
    if (editTitle.value.trim()) out.title = editTitle.value.trim().slice(0, 120)
    if (editContent.value.trim()) out.content = editContent.value.trim().slice(0, 4000)
    return Object.keys(out).length ? out : undefined
  }
  if (props.proposal.actionType === 'ADD_STUDY_PLAN_ITEM') {
    const clampedMinutes = Number.isFinite(editMinutes.value)
      ? Math.max(5, Math.min(60, Math.round(editMinutes.value)))
      : 15
    const out: Record<string, unknown> = { minutes: clampedMinutes }
    if (editReason.value.trim()) out.reason = editReason.value.trim().slice(0, 240)
    return out
  }
  return undefined
}

function handleApprove() {
  if (props.busy || !canDecide.value) return
  emit('approve', {
    proposalId: props.proposal.proposalId,
    overrides: buildOverrides(),
  })
}

function handleReject() {
  if (props.busy || !canDecide.value) return
  emit('reject', { proposalId: props.proposal.proposalId })
}

function handleOpenTarget() {
  const path = props.proposal.targetPath?.trim()
  if (path) emit('open-target', path)
}
</script>

<template>
  <section
    class="hitl-card"
    :class="statusClass"
    :data-testid="`hitl-proposal-card-${proposal.proposalId}`"
    :data-proposal-id="proposal.proposalId"
    :aria-label="`学习行动建议：${proposal.title}`"
  >
    <header class="hitl-card-head">
      <div class="hitl-head-left">
        <span class="hitl-action-chip">
          <BookMarked v-if="proposal.actionType === 'CREATE_LEARNING_NOTE'" :size="13" aria-hidden="true" />
          <Layers v-else-if="proposal.actionType === 'CREATE_FLASHCARD'" :size="13" aria-hidden="true" />
          <CalendarPlus v-else-if="proposal.actionType === 'ADD_STUDY_PLAN_ITEM'" :size="13" aria-hidden="true" />
          <RotateCcw v-else :size="13" aria-hidden="true" />
          <span>{{ actionBadgeLabel }}</span>
        </span>
        <span class="hitl-status-pill" :class="statusClass" data-testid="hitl-proposal-status">
          <CheckCircle2 v-if="statusUpper === 'APPROVED'" :size="12" aria-hidden="true" />
          <XCircle v-else-if="statusUpper === 'REJECTED'" :size="12" aria-hidden="true" />
          <CircleAlert v-else-if="statusUpper === 'FAILED' || statusUpper === 'EXPIRED'" :size="12" aria-hidden="true" />
          <Clock3 v-else :size="12" aria-hidden="true" />
          <span>{{ statusBadgeText }}</span>
        </span>
      </div>
      <span v-if="remainingHint" class="hitl-expiry-hint">{{ remainingHint }}</span>
    </header>

    <div class="hitl-card-body">
      <h4 class="hitl-card-title" data-testid="hitl-proposal-title">{{ proposal.title }}</h4>
      <p v-if="proposal.summary" class="hitl-card-summary">{{ proposal.summary }}</p>

      <dl v-if="previewMeta.length" class="hitl-meta-grid">
        <div v-for="entry in previewMeta" :key="entry.label" class="hitl-meta-item">
          <dt>{{ entry.label }}</dt>
          <dd>{{ entry.value }}</dd>
        </div>
      </dl>

      <blockquote v-if="notePreviewExcerpt && !editOpen" class="hitl-note-preview">
        {{ notePreviewExcerpt }}
      </blockquote>

      <div v-if="hasEditableFields" class="hitl-edit-block">
        <button
          type="button"
          class="hitl-edit-toggle"
          data-testid="hitl-edit-toggle"
          :disabled="busy"
          @click="editOpen = !editOpen"
        >
          <Edit3 :size="12" aria-hidden="true" />
          <span>{{ editOpen ? '收起微调' : '微调内容后确认' }}</span>
        </button>
        <div v-if="editOpen" class="hitl-edit-form" data-testid="hitl-edit-form">
          <template v-if="proposal.actionType === 'CREATE_LEARNING_NOTE'">
            <label class="hitl-field-label">
              <span>笔记标题</span>
              <input
                v-model="editTitle"
                type="text"
                maxlength="120"
                class="hitl-field-input"
                data-testid="hitl-edit-title"
                :disabled="busy"
              >
            </label>
            <label class="hitl-field-label">
              <span>笔记正文</span>
              <textarea
                v-model="editContent"
                rows="3"
                maxlength="4000"
                class="hitl-field-textarea"
                data-testid="hitl-edit-content"
                :disabled="busy"
              ></textarea>
            </label>
          </template>
          <template v-else-if="proposal.actionType === 'ADD_STUDY_PLAN_ITEM'">
            <label class="hitl-field-label">
              <span>计划时长（5–60 分钟）</span>
              <input
                v-model.number="editMinutes"
                type="number"
                min="5"
                max="60"
                class="hitl-field-input"
                data-testid="hitl-edit-minutes"
                :disabled="busy"
              >
            </label>
            <label class="hitl-field-label">
              <span>追加理由</span>
              <input
                v-model="editReason"
                type="text"
                maxlength="240"
                class="hitl-field-input"
                data-testid="hitl-edit-reason"
                :disabled="busy"
              >
            </label>
          </template>
        </div>
      </div>

      <p v-if="effectiveError" class="hitl-feedback-error" role="alert" data-testid="hitl-error-message">
        {{ effectiveError }}
      </p>

      <div v-if="statusUpper === 'APPROVED'" class="hitl-outcome-row" data-testid="hitl-approved-outcome">
        <span class="hitl-outcome-text">{{ proposal.resultSummary || '已写入你的学习记录。' }}</span>
        <button
          v-if="proposal.targetPath"
          type="button"
          class="hitl-target-link"
          data-testid="hitl-open-target"
          @click="handleOpenTarget"
        >
          <span>前往查看</span>
          <ArrowRight :size="13" aria-hidden="true" />
        </button>
      </div>

      <p v-else-if="statusUpper === 'REJECTED'" class="hitl-outcome-muted" data-testid="hitl-rejected-outcome">
        {{ proposal.rejectionReason ? `已取消执行：${proposal.rejectionReason}` : '你已取消本次建议，未写入任何数据。' }}
      </p>

      <p v-else-if="statusUpper === 'EXPIRED'" class="hitl-outcome-muted" data-testid="hitl-expired-outcome">
        该确认卡片已超过有效时间，如需执行请重新向助教发起请求。
      </p>
    </div>

    <footer v-if="canDecide" class="hitl-card-actions">
      <button
        type="button"
        class="hitl-approve-btn"
        data-testid="hitl-approve-btn"
        :disabled="busy"
        @click="handleApprove"
      >
        <Check :size="14" aria-hidden="true" />
        <span>{{ busy ? '执行中…' : statusUpper === 'FAILED' ? '重试执行' : '确认执行' }}</span>
      </button>
      <button
        type="button"
        class="hitl-reject-btn"
        data-testid="hitl-reject-btn"
        :disabled="busy"
        @click="handleReject"
      >
        <span>拒绝</span>
      </button>
    </footer>
  </section>
</template>

<style scoped>
.hitl-card {
  min-width: 0;
  display: grid;
  gap: 10px;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.hitl-card.is-approved {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.hitl-card.is-failed {
  border-left-color: var(--danger);
  border-color: var(--danger-border);
}

.hitl-card.is-muted {
  border-left-color: var(--border-strong);
  opacity: 0.88;
}

.hitl-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.hitl-head-left {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.hitl-action-chip,
.hitl-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.hitl-action-chip {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.hitl-status-pill.is-pending {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.hitl-status-pill.is-approved {
  color: var(--accent-strong);
  background: transparent;
  border: 1px solid var(--border-focus);
}

.hitl-status-pill.is-failed {
  color: var(--danger-strong);
  background: var(--danger-soft);
}

.hitl-status-pill.is-muted {
  color: var(--text-muted);
  background: transparent;
  border: 1px solid var(--border-soft);
}

.hitl-expiry-hint {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.hitl-card-body {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.hitl-card-title {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  line-height: 1.4;
}

.hitl-card-summary {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.5;
}

.hitl-meta-grid {
  margin: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
}

.hitl-meta-item {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  font-size: var(--fs-caption);
  line-height: 1.4;
}

.hitl-meta-item dt {
  color: var(--text-subtle);
  font-weight: 500;
}

.hitl-meta-item dd {
  margin: 0;
  color: var(--text);
  font-weight: 600;
}

.hitl-note-preview {
  margin: 0;
  padding: 4px 10px;
  color: var(--text-muted);
  background: transparent;
  border: none;
  border-left: 2px solid var(--border-default);
  border-radius: 0;
  font-size: var(--fs-caption);
  line-height: 1.55;
  white-space: pre-wrap;
}

.hitl-edit-block {
  display: grid;
  gap: 8px;
}

.hitl-edit-toggle {
  justify-self: start;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 26px;
  padding: 2px 8px;
  color: var(--accent-strong);
  background: transparent;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.hitl-edit-toggle:hover:not(:disabled) {
  background: var(--surface-tint);
  border-color: var(--border-focus);
}

.hitl-edit-form {
  display: grid;
  gap: 8px;
  padding: 10px 0 2px;
  background: transparent;
  border: none;
  border-top: 1px dashed var(--border-default);
  border-radius: 0;
}

.hitl-field-label {
  display: grid;
  gap: 4px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.hitl-field-input,
.hitl-field-textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 6px 9px;
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-family: inherit;
  font-size: var(--fs-small);
  line-height: 1.45;
}

.hitl-field-input:focus,
.hitl-field-textarea:focus {
  outline: none;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring-soft);
}

.hitl-feedback-error {
  margin: 0;
  padding: 7px 10px;
  color: var(--danger-strong);
  background: var(--danger-soft);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.hitl-outcome-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: var(--fs-small);
}

.hitl-outcome-text {
  color: var(--accent-strong);
  font-weight: 600;
}

.hitl-target-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  color: var(--accent-strong);
  background: transparent;
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.hitl-target-link:hover {
  background: var(--surface-tint);
}

.hitl-outcome-muted {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.hitl-card-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.hitl-approve-btn,
.hitl-reject-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 4px 12px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), opacity var(--motion);
}

.hitl-approve-btn {
  color: var(--on-accent);
  background: var(--accent);
  border: 1px solid var(--accent);
}

.hitl-approve-btn:hover:not(:disabled) {
  background: var(--accent-strong);
  border-color: var(--accent-strong);
}

.hitl-reject-btn {
  color: var(--text-muted);
  background: transparent;
  border: 1px solid var(--border-default);
}

.hitl-reject-btn:hover:not(:disabled) {
  color: var(--danger-strong);
  border-color: var(--danger-border);
  background: var(--danger-soft);
}

.hitl-approve-btn:disabled,
.hitl-reject-btn:disabled,
.hitl-edit-toggle:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
</style>
