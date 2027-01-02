<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { apiError, type Course, type MicroLessonDraft } from '../api/client'
import { adminCourseApi, adminMicroLessonApi } from '../api/domainServices'
import { buildMicroLessonAppendDraft, formatFeedbackSourceLabel, hasFeedbackContextSignal, parseTeachingFeedbackQuery } from '../domain/teachingFeedback'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import FeedbackState from '../components/FeedbackState.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import SectionHeading from '../components/SectionHeading.vue'
import { useObservableProgress } from '../composables/useObservableProgress'
import { useUnsavedChanges } from '../composables/useUnsavedChanges'

const props = withDefaults(defineProps<{
  embedded?: boolean
}>(), {
  embedded: false
})
const route = useRoute()
const feedbackContext = computed(() => parseTeachingFeedbackQuery(route?.query as Record<string, unknown> | undefined))
const feedbackDismissed = ref(false)
const showFeedbackBanner = computed(() => !feedbackDismissed.value && hasFeedbackContextSignal(feedbackContext.value))
const feedbackSourceLabel = computed(() => formatFeedbackSourceLabel(feedbackContext.value.source))

interface StudySection { id: number; chapterName?: string; title: string; knowledgePointId?: number; knowledgePointName?: string }
const courses = ref<Course[]>([])
const sections = ref<StudySection[]>([])
const drafts = ref<MicroLessonDraft[]>([])
const courseId = ref<number>()
const sectionId = ref<number>()
const loading = ref(true)
const working = ref(false)
const workingActionLabel = ref('')
const workingElapsed = ref(0)
let workingTimer: ReturnType<typeof setInterval> | null = null
const initProgress = useObservableProgress({ mode: 'stepped', delayMs: 150, completeHoldMs: 360 })

function beginWorking(actionLabel: string) {
  working.value = true
  workingActionLabel.value = actionLabel
  workingElapsed.value = 0
  if (workingTimer) clearInterval(workingTimer)
  const startedAt = Date.now()
  workingTimer = setInterval(() => {
    workingElapsed.value = Math.floor((Date.now() - startedAt) / 1000)
  }, 1000)
}

function endWorking() {
  working.value = false
  workingActionLabel.value = ''
  if (workingTimer) {
    clearInterval(workingTimer)
    workingTimer = null
  }
}
const confirmPublishLessonId = ref<number | null>(null)
const editingDraftId = ref<number | null>(null)
const editTitle = ref('')
const editGeneratedText = ref('')
const editBaseline = ref<{ title: string; generatedText: string } | null>(null)
const error = ref('')
const notice = ref('')
let sectionsLoadSeq = 0
let draftsLoadSeq = 0

const isDraftDirty = computed(() =>
  editingDraftId.value !== null
  && editBaseline.value !== null
  && (editTitle.value !== editBaseline.value.title || editGeneratedText.value !== editBaseline.value.generatedText),
)
useUnsavedChanges(isDraftDirty, { message: '当前微课草稿修订尚未保存，确定要离开吗？' })

async function loadCourses() {
  try {
    const list = await adminCourseApi.listCourses<Course[]>()
    courses.value = Array.isArray(list) ? list : []
    const queryCourseId = feedbackContext.value.courseId
    if (!courseId.value) {
      courseId.value = (queryCourseId && courses.value.some(c => c.id === queryCourseId) ? queryCourseId : undefined) ?? courses.value[0]?.id
    }
  } catch (cause) { error.value = apiError(cause, '课程列表暂时无法加载。') }
}
async function loadSections() {
  const seq = ++sectionsLoadSeq
  const selectedCourseId = courseId.value
  if (!selectedCourseId) { sections.value = []; sectionId.value = undefined; return }
  try {
    const list = await adminMicroLessonApi.listCourseSections<StudySection[]>(selectedCourseId)
    if (seq !== sectionsLoadSeq || courseId.value !== selectedCourseId) return
    sections.value = Array.isArray(list) ? list : []
    if (!sectionId.value || !sections.value.some(section => section.id === sectionId.value)) {
      const targetKpId = feedbackContext.value.knowledgePointId
      const targetKpName = feedbackContext.value.knowledgePointName?.trim().toLowerCase()
      const byKpId = targetKpId
        ? sections.value.find(section => section.knowledgePointId === targetKpId)
        : undefined
      const byKpName = !byKpId && targetKpName
        ? sections.value.find(section =>
            (section.knowledgePointName || '').trim().toLowerCase() === targetKpName
            || (section.knowledgePointName || '').trim().toLowerCase().includes(targetKpName)
            || section.title.trim().toLowerCase().includes(targetKpName),
          )
        : undefined
      sectionId.value = byKpId?.id ?? byKpName?.id ?? sections.value[0]?.id
    }
  } catch (cause) { if (seq === sectionsLoadSeq) error.value = apiError(cause, '课程小节暂时无法加载。') }
}
async function loadDrafts() {
  const seq = ++draftsLoadSeq
  const selectedCourseId = courseId.value
  if (!selectedCourseId) { drafts.value = []; return }
  try {
    const list = await adminMicroLessonApi.listDrafts(selectedCourseId)
    if (seq !== draftsLoadSeq || courseId.value !== selectedCourseId) return
    drafts.value = Array.isArray(list) ? list : []
  } catch (cause) { if (seq === draftsLoadSeq) error.value = apiError(cause, '微课草稿暂时无法加载。') }
}
async function generate() {
  if (working.value || !courseId.value || !sectionId.value) { if (!courseId.value || !sectionId.value) error.value = '请选择课程小节。'; return }
  beginWorking('正在服务端生成证据微课草稿…'); error.value = ''; notice.value = ''
  try { await adminMicroLessonApi.generateDraft({ courseId: courseId.value, sectionId: sectionId.value }); notice.value = '证据微课草稿已生成，发布前不会影响正式课程正文。'; await loadDrafts() }
  catch (cause) { error.value = apiError(cause, '证据微课生成失败。') }
  finally { endWorking() }
}
function startEditDraft(draft: MicroLessonDraft) {
  editingDraftId.value = draft.id
  editTitle.value = draft.title
  editGeneratedText.value = draft.generatedText
  editBaseline.value = { title: draft.title, generatedText: draft.generatedText }
  error.value = ''
  notice.value = ''
}
function cancelEditDraft() {
  editingDraftId.value = null
  editTitle.value = ''
  editGeneratedText.value = ''
  editBaseline.value = null
}
function appendFeedbackToDraft() {
  const snippet = buildMicroLessonAppendDraft(feedbackContext.value)
  const current = editGeneratedText.value.trimEnd()
  editGeneratedText.value = current ? `${current}\n\n${snippet}` : snippet
  notice.value = '已将盲区参考要点追加至当前草稿正文（未自动保存，请审校后保存）。'
}
async function saveEditDraft() {
  if (!editingDraftId.value || working.value) return
  if (!editTitle.value.trim() || !editGeneratedText.value.trim()) {
    error.value = '微课标题和正文内容不能为空。'
    return
  }
  beginWorking('正在保存微课草稿修订…'); error.value = ''; notice.value = ''
  try {
    await adminMicroLessonApi.updateDraft(editingDraftId.value, {
      title: editTitle.value.trim(),
      generatedText: editGeneratedText.value.trim(),
    })
    editingDraftId.value = null
    editBaseline.value = null
    notice.value = '微课草稿内容已更新。'
    await loadDrafts()
  } catch (cause) { error.value = apiError(cause, '微课草稿保存失败。') }
  finally { endWorking() }
}
function publish(id: number) {
  confirmPublishLessonId.value = id
}
async function executePublish() {
  const id = confirmPublishLessonId.value
  if (!id || working.value) return
  beginWorking('正在发布证据微课…'); error.value = ''; notice.value = ''
  try {
    await adminMicroLessonApi.publishDraft(id)
    confirmPublishLessonId.value = null
    notice.value = '微课已发布，学生现在可以查看。'
    await loadDrafts()
  }
  catch (cause) { error.value = apiError(cause, '微课发布失败。') }
  finally { endWorking() }
}
watch(courseId, async () => { cancelEditDraft(); sectionId.value = undefined; await loadSections(); await loadDrafts() })
onMounted(async () => {
  initProgress.start({ mode: 'stepped', totalSteps: 3, label: '正在加载课程列表…' })
  try {
    await loadCourses()
    initProgress.setSteps(1, 3, '正在读取课程小节…')
    await loadSections()
    initProgress.setSteps(2, 3, '正在读取微课草稿记录…')
    await loadDrafts()
    initProgress.setSteps(3, 3, '微课工作台加载完成')
    if (error.value) {
      initProgress.fail('微课工作台部分加载失败', error.value)
    } else {
      initProgress.complete({ label: '微课工作台加载完成' })
    }
  } finally {
    loading.value = false
  }
})
onBeforeUnmount(() => {
  if (workingTimer) {
    clearInterval(workingTimer)
    workingTimer = null
  }
})
</script>

<template>
  <div class="page-stack micro-lesson-admin-page">
    <SectionHeading
      :embedded="props.embedded"
      title="证据微课草稿"
      description="基于课程小节与图谱证据生成草稿，审核发布后可见"
    />
    <div v-if="error" class="inline-notice" role="alert">{{ error }}</div>
    <div v-if="notice" class="inline-notice success" role="status">{{ notice }}</div>
    <div v-if="showFeedbackBanner" class="inline-notice feedback-context-banner" data-testid="micro-lesson-mistake-hint">
      <div class="feedback-banner-body">
        <strong>{{ feedbackSourceLabel }}<template v-if="feedbackContext.knowledgePointName"> · {{ feedbackContext.knowledgePointName }}</template></strong>
        <p v-if="feedbackContext.mistakeHint || feedbackContext.topic">教研干预参考：{{ feedbackContext.mistakeHint || feedbackContext.topic }}</p>
        <small v-if="feedbackContext.referenceSummary">答疑/归因参考：{{ feedbackContext.referenceSummary }}</small>
      </div>
      <button type="button" class="text-button" @click="feedbackDismissed = true">收起提示</button>
    </div>
    <RealProgressBar
      :visible="initProgress.visible.value"
      :mode="initProgress.mode.value"
      :status="initProgress.status.value"
      :value="initProgress.displayProgress.value"
      :current-step="initProgress.completedSteps.value"
      :total-steps="initProgress.totalSteps.value"
      :label="initProgress.label.value"
      :detail="initProgress.detail.value"
      size="compact"
    />
    <RealProgressBar
      v-if="!loading"
      data-testid="micro-lesson-working-progress"
      :visible="working"
      mode="indeterminate"
      size="compact"
      :show-percentage="false"
      :label="workingActionLabel || '正在处理请求…'"
      :detail="`已等待 ${workingElapsed}s`"
    />
    <FeedbackState
      v-if="loading"
      :loading="loading"
      :delay-ms="150"
      skeleton="lesson"
      :skeleton-rows="3"
      min-height="260px"
      loading-title="正在加载课程内容"
      loading-text="正在读取课程小节和微课草稿，请稍候。"
    />
    <template v-else>
      <section class="micro-toolbar">
        <label>课程
          <select v-model.number="courseId" :disabled="working" aria-label="微课课程">
            <option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option>
          </select>
        </label>
        <label>小节
          <select v-model.number="sectionId" aria-label="微课小节">
            <option v-for="section in sections" :key="section.id" :value="section.id">{{ section.title }}</option>
          </select>
        </label>
        <button class="primary-button" aria-label="生成证据微课草稿" :disabled="working || !sectionId" @click="generate">生成草稿</button>
      </section>
      <ContentSwapStage :swap-key="`${courseId ?? ''}-${sectionId ?? ''}`" variant="rise">
        <div class="micro-stage-stack">
          <section class="micro-source" v-if="sections.find(section => section.id === sectionId)">
            <strong>{{ sections.find(section => section.id === sectionId)?.title }}</strong>
            <span>{{ sections.find(section => section.id === sectionId)?.knowledgePointName || '课程知识点' }}</span>
            <small>生成结果独立保存，不覆盖课程正文。</small>
          </section>
          <section class="draft-list">
            <div class="panel-heading">
              <h2>草稿记录</h2>
            </div>
            <div v-if="!drafts.length" class="empty-state">当前课程还没有微课草稿。</div>
            <article v-for="draft in drafts" :key="draft.id" class="draft-card">
              <div class="draft-heading">
                <div>
                  <strong>{{ draft.title }}</strong>
                  <small>图谱证据 {{ draft.evidence?.tripleCount || 0 }} 条 · {{ draft.evidence?.graphEntity || '未返回实体' }}</small>
                </div>
                <span :class="['status-tag', draft.status.toLowerCase()]">{{ draft.status === 'DRAFT' ? '草稿' : draft.status === 'PUBLISHED' ? '已发布' : '已归档' }}</span>
              </div>
              <ContentSwapStage :swap-key="editingDraftId === draft.id ? 'edit' : 'view'" variant="rise">
                <form v-if="editingDraftId === draft.id" class="draft-editor" @submit.prevent="saveEditDraft">
                  <label>微课标题<input v-model="editTitle" :aria-label="'编辑微课标题 ' + draft.id" maxlength="160" :disabled="working" /></label>
                  <label>微课正文（Markdown）<textarea v-model="editGeneratedText" :aria-label="'编辑微课正文 ' + draft.id" rows="6" maxlength="12000" :disabled="working"></textarea></label>
                  <div class="draft-editor-actions">
                    <button
                      v-if="hasFeedbackContextSignal(feedbackContext)"
                      type="button"
                      class="text-button"
                      data-testid="micro-lesson-append-feedback"
                      :disabled="working"
                      @click="appendFeedbackToDraft"
                    >
                      追加盲区参考到正文（不自动保存）
                    </button>
                    <button type="button" class="text-button" :disabled="working" @click="cancelEditDraft">取消</button>
                    <button type="submit" class="primary-button" :disabled="working || !editTitle.trim() || !editGeneratedText.trim()">保存修改</button>
                  </div>
                </form>
                <div v-else class="draft-markdown">
                  <MarkdownContent :content="draft.generatedText" />
                </div>
              </ContentSwapStage>
              <div class="draft-actions">
                <button v-if="draft.status === 'DRAFT' && editingDraftId !== draft.id" type="button" class="text-button" :aria-label="'编辑微课 ' + draft.id" :disabled="working" @click="startEditDraft(draft)">编辑草稿</button>
                <button v-if="draft.status === 'DRAFT'" class="text-button" :aria-label="'发布微课 ' + draft.id" :disabled="working" @click="publish(draft.id)">发布微课</button>
                <span v-else class="published-note">学生可见</span>
              </div>
            </article>
          </section>
        </div>
      </ContentSwapStage>
    </template>
    <ConfirmDialog
      :open="confirmPublishLessonId !== null"
      title="发布证据微课"
      message="发布后学生将可以看到这份证据微课，确认继续吗？"
      confirm-label="确认发布"
      tone="default"
      :busy="working"
      @cancel="confirmPublishLessonId = null"
      @confirm="executePublish"
    />
  </div>
</template>

<style scoped>
.micro-lesson-admin-page {
  min-width: 0;
  font-variant-numeric: tabular-nums;
}

.micro-stage-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.micro-toolbar,
.micro-source,
.draft-list {
  min-width: 0;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
}

.micro-toolbar {
  display: flex;
  align-items: flex-end;
  gap: 16px;
  flex-wrap: wrap;
  padding: 16px 20px;
}

.micro-toolbar label {
  display: grid;
  gap: 8px;
  min-width: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.micro-toolbar select {
  min-height: 36px;
  min-width: 220px;
  max-width: 100%;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  padding: 0 12px;
  background: var(--surface);
  color: var(--text);
}

.primary-button {
  min-height: 36px;
  border: 0;
  border-radius: var(--radius-sm);
  padding: 0 16px;
  background: var(--accent);
  color: var(--surface);
  cursor: pointer;
  font-weight: 500;
}

.primary-button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.micro-source {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 20px;
  margin-top: 16px;
  overflow-wrap: anywhere;
}

.micro-source strong {
  color: var(--ink);
}

.micro-source span {
  color: var(--accent);
  font-size: var(--fs-caption);
}

.micro-source small {
  margin-left: auto;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.draft-list {
  display: grid;
  gap: 0;
  padding: 20px 24px;
  margin-top: 24px;
}

.panel-heading {
  display: flex;
  justify-content: space-between;
  margin-bottom: 16px;
}

.panel-heading h2 {
  margin: 0;
  font-size: var(--fs-reading);
  color: var(--ink);
}

.draft-card {
  min-width: 0;
  padding: 16px 0;
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  overflow-wrap: anywhere;
}

.draft-card + .draft-card {
  border-top: 1px solid var(--line);
}

.draft-heading {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
}

.draft-heading strong,
.draft-heading small {
  display: block;
}

.draft-heading small {
  margin-top: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.draft-card p {
  margin: 12px 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.7;
  white-space: pre-wrap;
}

.draft-actions {
  display: flex;
  justify-content: flex-end;
  gap: 16px;
}

.draft-markdown {
  margin: 12px 0;
}

.draft-editor {
  display: grid;
  gap: 12px;
  margin: 12px 0;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.draft-editor label {
  display: grid;
  gap: 5px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.draft-editor-actions {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 12px;
}

.text-button {
  border: 0;
  background: transparent;
  color: var(--accent);
  cursor: pointer;
  font: inherit;
  font-size: var(--fs-caption);
}

.published-note {
  color: var(--accent);
  font-size: var(--fs-caption);
}

.status-tag {
  padding: 4px 8px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  align-self: flex-start;
}

.status-tag.draft {
  background: var(--warning-soft);
  color: var(--warning);
}

.status-tag.published {
  background: var(--accent-soft);
  color: var(--accent);
}

.status-tag.archived {
  background: var(--surface-soft);
  color: var(--text-muted);
}

.success {
  border-color: var(--accent-soft);
  color: var(--accent);
}

.feedback-context-banner {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  background: var(--accent-soft);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-sm);
}

.feedback-banner-body {
  display: grid;
  gap: 4px;
  min-width: 0;
  overflow-wrap: anywhere;
}

.feedback-banner-body strong {
  color: var(--accent-strong);
  font-size: var(--fs-small);
}

.feedback-banner-body p {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
}

.feedback-banner-body small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

@media (max-width: 900px) {
  .micro-source {
    align-items: flex-start;
    flex-direction: column;
    gap: 8px;
  }
  .micro-source small {
    margin-left: 0;
  }
}

@media (max-width: 620px) {
  .micro-toolbar,
  .micro-source,
  .draft-list {
    padding: var(--card-padding);
  }

  .micro-toolbar label,
  .micro-toolbar select {
    min-width: 0;
    width: 100%;
  }

  .draft-heading {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
