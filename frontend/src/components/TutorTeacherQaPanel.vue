<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { BookmarkPlus, CheckCircle2, Clock3, Layers, MessageCircleQuestion, RotateCcw, Search, Sparkles } from '@lucide/vue'
import { createTeacherQaFlashcard, createTeacherQaNote } from '../api/tutor'
import type { StudentUnresolvedQuestion, UnresolvedQuestionStatus } from '../api/types'
import ContentSkeleton from './ContentSkeleton.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import MarkdownContent from './MarkdownContent.vue'

const props = withDefaults(defineProps<{
  items: StudentUnresolvedQuestion[]
  loading?: boolean
  error?: string
  selectedQuestionId?: number | null
}>(), {
  loading: false,
  error: '',
  selectedQuestionId: null,
})

const emit = defineEmits<{
  select: [item: StudentUnresolvedQuestion]
  refresh: []
  'mark-read': [item: StudentUnresolvedQuestion]
  'ask-followup': [questionText: string]
}>()

const router = useRouter()
const QA_STATUS_ORDER = ['ALL', 'PENDING', 'RESOLVED'] as const
const statusFilter = ref<'ALL' | UnresolvedQuestionStatus>('ALL')
const keyword = ref('')
const activeId = ref<number | null>(props.selectedQuestionId ?? null)
const savingNote = ref(false)
const savingFlashcard = ref(false)
const seedNotice = ref<{ text: string; route: string; label: string } | null>(null)
const seedError = ref('')

watch(
  () => props.selectedQuestionId,
  (next) => {
    if (next) activeId.value = next
  },
)

const filteredItems = computed(() => {
  const q = keyword.value.trim().toLocaleLowerCase()
  return props.items.filter((item) => {
    if (statusFilter.value !== 'ALL' && item.status !== statusFilter.value) {
      return false
    }
    if (!q) return true
    return (
      item.questionText.toLocaleLowerCase().includes(q)
      || (item.teacherReply || '').toLocaleLowerCase().includes(q)
      || (item.knowledgePointHint || '').toLocaleLowerCase().includes(q)
    )
  })
})

const selectedItem = computed<StudentUnresolvedQuestion | null>(() => {
  if (!filteredItems.value.length) return null
  return filteredItems.value.find(item => item.id === activeId.value) || filteredItems.value[0] || null
})

watch(
  () => selectedItem.value?.id,
  () => {
    seedNotice.value = null
    seedError.value = ''
  },
)

async function saveQaToNote() {
  const item = selectedItem.value
  if (!item || item.status !== 'RESOLVED' || savingNote.value) return
  const targetId = item.id
  savingNote.value = true
  seedError.value = ''
  try {
    const res = await createTeacherQaNote(targetId)
    if (selectedItem.value?.id !== targetId) return
    seedNotice.value = {
      text: res.alreadyExists ? `提示：${res.message}` : res.message,
      route: '/notes',
      label: '前往学习笔记'
    }
  } catch {
    if (selectedItem.value?.id === targetId) {
      seedError.value = '存入学习笔记失败，请稍后重试。'
    }
  } finally {
    savingNote.value = false
  }
}

async function saveQaToFlashcard() {
  const item = selectedItem.value
  if (!item || item.status !== 'RESOLVED' || savingFlashcard.value) return
  const targetId = item.id
  savingFlashcard.value = true
  seedError.value = ''
  try {
    const res = await createTeacherQaFlashcard(targetId)
    if (selectedItem.value?.id !== targetId) return
    seedNotice.value = {
      text: res.alreadyExists ? `提示：${res.message}` : res.message,
      route: '/flashcards',
      label: '前往复习闪卡'
    }
  } catch {
    if (selectedItem.value?.id === targetId) {
      seedError.value = '生成复习闪卡失败，请稍后重试。'
    }
  } finally {
    savingFlashcard.value = false
  }
}

function goTarget(path: string) {
  void router?.push(path)
}

watch(
  selectedItem,
  (item) => {
    if (item) {
      activeId.value = item.id
      if (item.status === 'RESOLVED' && !item.studentRead) {
        emit('mark-read', item)
      }
    }
  },
  { immediate: true },
)

const pendingCount = computed(() => props.items.filter(item => item.status === 'PENDING').length)
const resolvedCount = computed(() => props.items.filter(item => item.status === 'RESOLVED').length)

function selectQuestion(item: StudentUnresolvedQuestion) {
  activeId.value = item.id
  emit('select', item)
  if (item.status === 'RESOLVED' && !item.studentRead) {
    emit('mark-read', item)
  }
}

function formatDateTime(value?: string | null): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}
</script>

<template>
  <section class="teacher-qa-panel" data-testid="tutor-teacher-qa-panel">
    <div class="teacher-qa-head">
      <div>
        <h1>教师答疑记录与实时解答</h1>
        <p class="section-description">当 AI 助教识别到问题超出当前课程知识图谱覆盖范围时，问题会自动转交任课教师；教师回复后将实时推送至此处。</p>
      </div>
      <button
        type="button"
        class="button button-outline button-small"
        :disabled="loading"
        data-testid="teacher-qa-refresh"
        @click="emit('refresh')"
      >
        <RotateCcw :size="14" aria-hidden="true" />
        <span>刷新记录</span>
      </button>
    </div>

    <div class="teacher-qa-toolbar">
      <div class="teacher-qa-filters" role="group" aria-label="答疑状态筛选">
        <button
          type="button"
          class="button button-small"
          :class="statusFilter === 'ALL' ? 'button-dark' : 'button-outline'"
          data-testid="teacher-qa-filter-all"
          @click="statusFilter = 'ALL'"
        >
          全部 ({{ items.length }})
        </button>
        <button
          type="button"
          class="button button-small"
          :class="statusFilter === 'PENDING' ? 'button-dark' : 'button-outline'"
          data-testid="teacher-qa-filter-pending"
          @click="statusFilter = 'PENDING'"
        >
          待教师解答 ({{ pendingCount }})
        </button>
        <button
          type="button"
          class="button button-small"
          :class="statusFilter === 'RESOLVED' ? 'button-dark' : 'button-outline'"
          data-testid="teacher-qa-filter-resolved"
          @click="statusFilter = 'RESOLVED'"
        >
          教师已解答 ({{ resolvedCount }})
        </button>
      </div>

      <label class="teacher-qa-search" aria-label="检索我的转交提问">
        <Search :size="14" aria-hidden="true" />
        <input
          v-model="keyword"
          type="search"
          placeholder="搜索提问内容或老师解答..."
          data-testid="teacher-qa-search"
        >
      </label>
    </div>

    <p v-if="error" class="admin-message error" role="alert">
      {{ error }}
    </p>

    <ContentSkeleton v-if="loading && !items.length" :rows="4" />

    <ContentSwapStage
      v-else
      :swap-key="statusFilter"
      :order="QA_STATUS_ORDER"
      variant="slide"
    >
      <div v-if="!filteredItems.length" class="teacher-qa-empty" data-testid="teacher-qa-empty">
        <MessageCircleQuestion :size="24" aria-hidden="true" />
        <strong>{{ items.length ? '没有匹配筛选条件的提问' : '暂无转交教师的未解决问题' }}</strong>
        <small>在「自由答疑」中提问课程知识图谱尚未覆盖的问题后，系统会自动为你建立教师答疑工单。</small>
      </div>

      <div v-else class="teacher-qa-split">
        <aside class="teacher-qa-list" aria-label="我的教师答疑工单">
          <button
            v-for="item in filteredItems"
            :key="item.id"
            type="button"
            class="teacher-qa-item"
            :class="{ active: selectedItem?.id === item.id }"
            :data-testid="`teacher-qa-item-${item.id}`"
            @click="selectQuestion(item)"
          >
            <div class="teacher-qa-item-head">
              <span class="status-tag" :class="item.status === 'RESOLVED' ? 'completed' : 'draft'">
                <CheckCircle2 v-if="item.status === 'RESOLVED'" :size="12" aria-hidden="true" />
                <Clock3 v-else :size="12" aria-hidden="true" />
                <span>{{ item.status === 'RESOLVED' ? '已解答' : '待解答' }}</span>
              </span>
              <span v-if="item.status === 'RESOLVED' && !item.studentRead" class="teacher-qa-unread-dot" data-testid="teacher-qa-unread-pill">
                未读回复
              </span>
              <small>{{ formatDateTime(item.updatedAt || item.createdAt) }}</small>
            </div>
            <strong class="teacher-qa-item-title">{{ item.questionText }}</strong>
            <small v-if="item.knowledgePointHint" class="teacher-qa-item-topic">关联知识点：{{ item.knowledgePointHint }}</small>
          </button>
        </aside>

        <ContentSwapStage
          v-if="selectedItem"
          :swap-key="activeId"
          variant="rise"
        >
          <article class="teacher-qa-detail" data-testid="teacher-qa-detail">
        <header class="teacher-qa-detail-head">
          <span class="status-tag" :class="selectedItem.status === 'RESOLVED' ? 'completed' : 'draft'">
            {{ selectedItem.status === 'RESOLVED' ? '教师已解答' : '等待教师回复' }}
          </span>
          <span v-if="selectedItem.knowledgePointHint" class="teacher-qa-topic-chip">
            知识点：{{ selectedItem.knowledgePointHint }}
          </span>
          <small>提交时间：{{ formatDateTime(selectedItem.createdAt) }}</small>
        </header>

        <div class="teacher-qa-question-block">
          <span class="teacher-qa-block-label">我的提问</span>
          <h3>{{ selectedItem.questionText }}</h3>
        </div>

        <div v-if="selectedItem.status === 'RESOLVED' && selectedItem.teacherReply" class="teacher-qa-reply-block" data-testid="teacher-qa-reply-content">
          <div class="teacher-qa-reply-header">
            <span class="teacher-qa-block-label">教师回复（{{ selectedItem.teacherName || selectedItem.repliedByName || '任课教师' }}）</span>
            <small>{{ formatDateTime(selectedItem.repliedAt) }}</small>
          </div>
          <MarkdownContent :content="selectedItem.teacherReply" />
        </div>
        <div v-else class="teacher-qa-waiting-block">
          <strong>工单已送达教师端答疑台</strong>
          <p>任课教师解答后，你将立即在页面顶部收到实时提醒，也可以随时回到此标签页查看。</p>
        </div>

        <div class="teacher-qa-detail-actions">
          <button
            v-if="selectedItem.status === 'RESOLVED'"
            type="button"
            class="button button-dark button-small"
            :disabled="savingNote"
            data-testid="teacher-qa-to-note"
            @click="saveQaToNote"
          >
            <BookmarkPlus :size="13" aria-hidden="true" />
            <span>{{ savingNote ? '保存中…' : '一键存入学习笔记' }}</span>
          </button>
          <button
            v-if="selectedItem.status === 'RESOLVED'"
            type="button"
            class="button button-outline button-small"
            :disabled="savingFlashcard"
            data-testid="teacher-qa-to-flashcard"
            @click="saveQaToFlashcard"
          >
            <Layers :size="13" aria-hidden="true" />
            <span>{{ savingFlashcard ? '生成中…' : '一键生成复习闪卡' }}</span>
          </button>
          <button
            type="button"
            class="button button-outline button-small"
            @click="emit('ask-followup', `结合教师关于「${selectedItem.questionText.slice(0, 40)}」的思路，再给我出一道巩固自测题。`)"
          >
            <Sparkles :size="13" aria-hidden="true" />
            <span>回到自由答疑继续追问</span>
          </button>
        </div>
        <p v-if="seedNotice" class="teacher-qa-seed-notice" data-testid="teacher-qa-seed-notice">
          <span>{{ seedNotice.text }}</span>
          <button type="button" class="text-button" @click="goTarget(seedNotice.route)">{{ seedNotice.label }}</button>
        </p>
        <p v-if="seedError" class="admin-message error" role="alert">{{ seedError }}</p>
          </article>
        </ContentSwapStage>
      </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.teacher-qa-panel {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 24px 28px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  background: var(--surface);
}

.teacher-qa-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.teacher-qa-head h1 {
  margin: 0;
  font-size: var(--fs-display);
  font-weight: 700;
  color: var(--text);
}

.teacher-qa-head .section-description {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.55;
}

.teacher-qa-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 12px;
  background: var(--surface-tint);
  border-radius: var(--radius-md);
}

.teacher-qa-filters {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
  font-variant-numeric: tabular-nums;
}

.teacher-qa-search {
  display: inline-flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 7px;
  flex: 1 1 220px;
  max-width: 320px;
  min-width: 0;
  padding: 0 12px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  color: var(--text-subtle);
  transition: border-color var(--motion), box-shadow var(--motion);
}

.teacher-qa-search:hover {
  border-color: var(--border-strong);
}

.teacher-qa-search:focus-within {
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
  outline: 2px solid transparent;
  outline-offset: 0;
}

.teacher-qa-search > svg {
  flex: none;
  pointer-events: none;
}

.teacher-qa-search input {
  flex: 1 1 auto;
  width: auto;
  min-width: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  outline: none;
  min-height: 30px;
  padding: 0;
  font-size: var(--fs-small);
  color: var(--text);
}

.teacher-qa-search input:is(:hover, :focus, :focus-visible, :-moz-ui-invalid) {
  border: 0;
  outline: none;
  box-shadow: none;
  background: transparent;
}

.teacher-qa-search input:is(:autofill, :-webkit-autofill, :-webkit-autofill:hover, :-webkit-autofill:focus) {
  -webkit-text-fill-color: var(--text);
  -webkit-box-shadow: 0 0 0 1000px var(--surface) inset;
  box-shadow: 0 0 0 1000px var(--surface) inset;
  caret-color: var(--text);
}

.teacher-qa-empty {
  display: grid;
  justify-items: center;
  gap: 6px;
  padding: 36px 20px;
  background: var(--surface-soft);
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-md);
  color: var(--text-muted);
  text-align: center;
}

.teacher-qa-split {
  display: grid;
  grid-template-columns: minmax(250px, 320px) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.teacher-qa-list {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.teacher-qa-item {
  display: grid;
  gap: 6px;
  width: 100%;
  min-width: 0;
  padding: 12px;
  text-align: left;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}

.teacher-qa-item:hover {
  background: var(--surface-soft);
  border-color: var(--border-focus);
}

.teacher-qa-item.active {
  background: var(--accent-soft);
  border-color: var(--accent);
}

.teacher-qa-item-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.teacher-qa-item-head .status-tag {
  gap: 4px;
}

.teacher-qa-item-head small {
  margin-left: auto;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.teacher-qa-unread-dot {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: var(--fs-caption);
  font-weight: 700;
}

.teacher-qa-item-title {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.teacher-qa-item-topic {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  overflow-wrap: anywhere;
}

.teacher-qa-detail {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-xs);
}

.teacher-qa-detail-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-soft);
}

.teacher-qa-detail-head small {
  margin-left: auto;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.teacher-qa-topic-chip {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.teacher-qa-block-label {
  display: block;
  margin-bottom: 4px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  font-weight: 650;
}

.teacher-qa-question-block h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.teacher-qa-reply-block {
  min-width: 0;
  padding: 16px;
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.teacher-qa-reply-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 6px;
}

.teacher-qa-reply-header small {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}

.teacher-qa-waiting-block {
  min-width: 0;
  padding: 12px 16px;
  background: var(--warning-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.teacher-qa-waiting-block strong {
  display: block;
  color: var(--warning-strong);
  font-size: var(--fs-body);
}

.teacher-qa-waiting-block p {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.55;
}

.teacher-qa-detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.teacher-qa-seed-notice {
  margin: 0;
  padding: 8px 12px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-small);
  color: var(--success-strong);
}

@media (max-width: 900px) {
  .teacher-qa-panel {
    padding: 16px 16px 24px;
  }

  .teacher-qa-split {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .teacher-qa-panel {
    padding: 16px var(--card-padding) 24px;
  }

  .teacher-qa-head {
    flex-wrap: wrap;
  }

  .teacher-qa-search {
    max-width: none;
    width: 100%;
  }

  .teacher-qa-item,
  .teacher-qa-reply-block,
  .teacher-qa-waiting-block {
    padding: var(--card-padding);
  }
}
</style>
