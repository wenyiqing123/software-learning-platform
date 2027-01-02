<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { apiError, type Course, type QuestionBankImportResult, type QuestionBankPreviewQuestion, type QuestionBankVersion, type QuestionCalibrationItem } from '../api/client'
import { adminCourseApi, adminQuestionBankApi } from '../api/domainServices'
import { buildQuestionBankTemplateJson, formatFeedbackSourceLabel, hasFeedbackContextSignal, parseTeachingFeedbackQuery } from '../domain/teachingFeedback'
import SectionHeading from '../components/SectionHeading.vue'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import FeedbackState from '../components/FeedbackState.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import QuestionBankVariantFactoryPanel from '../components/QuestionBankVariantFactoryPanel.vue'
import { formatBytes, useObservableProgress } from '../composables/useObservableProgress'
import { useFormBaseline, useUnsavedChanges } from '../composables/useUnsavedChanges'
import { vSquashTrack } from '../directives/vSquashTrack'

const courses = ref<Course[]>([])
const selectedCourseId = ref<number>()
const versions = ref<QuestionBankVersion[]>([])
const selectedVersionId = ref<number>()
const versionName = ref('')
const sourceFilename = ref('')
const questionsJson = ref('')
const importResult = ref<QuestionBankImportResult>()
const notice = ref('')
const error = ref('')
const loading = ref(true)
const working = ref(false)
const publishing = ref(false)
const publishElapsed = ref(0)
let publishTimer: ReturnType<typeof setInterval> | null = null
const confirmPublishVersionId = ref<number | null>(null)
const workspaceView = ref<'all' | 'import' | 'versions'>('all')
const WORKSPACE_VIEW_ORDER = ['all', 'import', 'versions'] as const
const previewVersionId = ref<number | null>(null)
const previewQuestions = ref<QuestionBankPreviewQuestion[]>([])
const previewLoading = ref(false)
const previewError = ref('')
const calibrationItems = ref<QuestionCalibrationItem[]>([])
const calibrationLoading = ref(false)
const calibrationBusyId = ref<number | null>(null)
const calibrationError = ref('')
const calibrationOpen = ref(false)

async function loadCalibration() {
  if (!selectedCourseId.value) { calibrationItems.value = []; return }
  calibrationLoading.value = true
  calibrationError.value = ''
  try {
    const data = await adminQuestionBankApi.listCalibrations(selectedCourseId.value)
    calibrationItems.value = Array.isArray(data) ? data : []
  } catch (cause) {
    calibrationError.value = apiError(cause, '暂时无法读取题库实证标定结果。')
  } finally {
    calibrationLoading.value = false
  }
}

async function applyCalibration(questionId: number) {
  if (calibrationBusyId.value !== null) return
  calibrationBusyId.value = questionId
  calibrationError.value = ''
  try {
    const updated = await adminQuestionBankApi.applyCalibration(questionId)
    if (updated) {
      calibrationItems.value = calibrationItems.value.map(item =>
        item.questionId === questionId ? updated : item,
      )
    }
    notice.value = `题目 #${questionId} 难度已校准并同步影响自适应选题。`
  } catch (cause) {
    calibrationError.value = apiError(cause, '难度校准失败。')
  } finally {
    calibrationBusyId.value = null
  }
}

function toggleCalibrationPanel() {
  calibrationOpen.value = !calibrationOpen.value
  if (calibrationOpen.value) {
    void loadCalibration()
  }
}
const importProgress = useObservableProgress({
  mode: 'determinate',
  delayMs: 150,
  completeHoldMs: 420,
  autoHideOnComplete: true,
})
const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const route = useRoute()
const feedbackContext = computed(() => parseTeachingFeedbackQuery(route?.query as Record<string, unknown> | undefined))
const feedbackDismissed = ref(false)
const showFeedbackBanner = computed(() => !feedbackDismissed.value && hasFeedbackContextSignal(feedbackContext.value))
const feedbackSourceLabel = computed(() => formatFeedbackSourceLabel(feedbackContext.value.source))
const initialVariantTopic = computed(() => {
  const raw = route?.query?.variantTopic
  return typeof raw === 'string' && raw.trim() ? raw.trim() : undefined
})
const initialVariantKpId = computed(() => {
  const raw = Number(route?.query?.knowledgePointId)
  if (Number.isInteger(raw) && raw > 0) return raw
  return feedbackContext.value.knowledgePointId
})
const variantFactoryWrap = ref<HTMLElement | null>(null)
const variantFactoryHighlighted = ref(false)
let variantHighlightTimer: ReturnType<typeof setTimeout> | null = null

function focusVariantFactoryIfLinked() {
  if (!initialVariantTopic.value && !initialVariantKpId.value) return
  if (workspaceView.value === 'versions') workspaceView.value = 'all'
  variantFactoryHighlighted.value = true
  if (variantHighlightTimer) clearTimeout(variantHighlightTimer)
  variantHighlightTimer = setTimeout(() => {
    variantFactoryHighlighted.value = false
  }, 2400)
  void nextTick(() => {
    variantFactoryWrap.value?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
  })
}

const jsonPrecheck = computed(() => {
  const raw = questionsJson.value.trim()
  if (!raw) return null
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    return { valid: false, total: 0, errors: ['JSON 格式有误，请检查括号与引号。'] }
  }
  const rows = Array.isArray(parsed) ? parsed : (parsed as { questions?: unknown })?.questions
  if (!Array.isArray(rows) || !rows.length) {
    return { valid: false, total: 0, errors: ['导入内容必须是非空题目数组。'] }
  }
  const rowErrors: string[] = []
  rows.forEach((row, idx) => {
    const item = (row || {}) as Record<string, unknown>
    const rowNo = idx + 1
    if (!Number.isInteger(Number(item.courseId)) || Number(item.courseId) <= 0) rowErrors.push(`第 ${rowNo} 行缺少有效 courseId`)
    if (!Number.isInteger(Number(item.knowledgePointId)) || Number(item.knowledgePointId) <= 0) rowErrors.push(`第 ${rowNo} 行缺少有效 knowledgePointId`)
    if (!['SINGLE', 'MULTIPLE', 'TRUE_FALSE'].includes(String(item.type || ''))) rowErrors.push(`第 ${rowNo} 行 type 需为 SINGLE/MULTIPLE/TRUE_FALSE`)
    if (typeof item.stem !== 'string' || !item.stem.trim()) rowErrors.push(`第 ${rowNo} 行缺少题干 stem`)
    if (!Array.isArray(item.options) || item.options.length < 2) rowErrors.push(`第 ${rowNo} 行 options 至少需要 2 项`)
    if (!Array.isArray(item.answer) || !item.answer.length) rowErrors.push(`第 ${rowNo} 行 answer 不能为空`)
  })
  return { valid: rowErrors.length === 0, total: rows.length, errors: rowErrors.slice(0, 5), extraErrorCount: Math.max(0, rowErrors.length - 5) }
})

function downloadTemplate() {
  const sample = [
    {
      courseId: selectedCourseId.value || feedbackContext.value.courseId || 1,
      knowledgePointId: feedbackContext.value.knowledgePointId || 1,
      type: 'SINGLE',
      stem: '软件需求分析阶段最重要的输出文档是什么？',
      options: [
        { key: 'A', text: '软件需求规格说明书' },
        { key: 'B', text: '系统测试用例' },
      ],
      answer: ['A'],
      explanation: '需求分析的结果主要沉淀在《软件需求规格说明书》中。',
      difficulty: 2,
    },
  ]
  const blob = new Blob([JSON.stringify(sample, null, 2)], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = 'question-bank-template.json'
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

function prefillFeedbackTemplate() {
  workspaceView.value = 'all'
  const label = feedbackContext.value.knowledgePointName || feedbackContext.value.topic || '重点知识点'
  if (!versionName.value.trim()) {
    versionName.value = `盲区巩固_${label.slice(0, 20)}`
  }
  questionsJson.value = buildQuestionBankTemplateJson(feedbackContext.value, selectedCourseId.value || 1)
  notice.value = '已将盲区针对性题目模板预填到草稿区（请修改题干和选项后手动创建版本并导入）。'
}

async function togglePreview(versionId: number) {
  if (previewVersionId.value === versionId) {
    previewVersionId.value = null
    return
  }
  previewVersionId.value = versionId
  previewQuestions.value = []
  previewError.value = ''
  previewLoading.value = true
  try {
    previewQuestions.value = await adminQuestionBankApi.listVersionQuestions(versionId)
  } catch (cause) {
    previewError.value = apiError(cause, '无法读取版本题目明细。')
  } finally {
    previewLoading.value = false
  }
}

const formDraft = computed(() => ({
  versionName: versionName.value,
  sourceFilename: sourceFilename.value,
  questionsJson: questionsJson.value,
}))
const { isDirty, resetBaseline } = useFormBaseline(formDraft)
useUnsavedChanges(isDirty)

async function loadCourses() {
  try {
    courses.value = await adminCourseApi.listCourses<Course[]>()
    const queryCourseId = feedbackContext.value.courseId
    if (!selectedCourseId.value && courses.value.length) {
      selectedCourseId.value = (queryCourseId && courses.value.some(c => c.id === queryCourseId) ? queryCourseId : undefined) ?? courses.value[0].id
    }
  } catch (cause) { error.value = apiError(cause, '课程列表暂时无法加载。') }
}

async function loadVersions() {
  if (!selectedCourseId.value) { versions.value = []; return }
  try {
    versions.value = await adminQuestionBankApi.listVersions(selectedCourseId.value)
    if (selectedVersionId.value && !versions.value.some(version => version.id === selectedVersionId.value)) selectedVersionId.value = undefined
    selectedVersionId.value ||= versions.value.find(version => version.status === 'DRAFT')?.id
  } catch (cause) { error.value = apiError(cause, '题库版本暂时无法加载。') }
}

async function createVersion() {
  if (!selectedCourseId.value || !versionName.value.trim()) { error.value = '请选择课程并填写版本名称。'; return }
  working.value = true; error.value = ''; notice.value = ''
  try {
    const version = await adminQuestionBankApi.createVersion({ courseId: selectedCourseId.value, versionName: versionName.value.trim(), sourceFilename: sourceFilename.value.trim() })
    selectedVersionId.value = version.id
    versionName.value = ''
    notice.value = '题库草稿已创建。'
    resetBaseline()
    await loadVersions()
  } catch (cause) { error.value = apiError(cause, '题库草稿创建失败。') }
  finally { working.value = false }
}

async function importQuestions() {
  if (!selectedVersionId.value) { error.value = '请先选择一个草稿版本。'; return }
  let parsed: unknown
  try { parsed = JSON.parse(questionsJson.value) } catch { error.value = 'JSON 格式不正确，请修正后再导入。'; return }
  const questions = Array.isArray(parsed) ? parsed : (parsed as { questions?: unknown })?.questions
  if (!Array.isArray(questions) || !questions.length) { error.value = '导入内容必须是非空题目数组。'; return }
  working.value = true; error.value = ''; notice.value = ''
  importProgress.start({ mode: 'determinate', delayMs: 150, label: '正在上传题库数据…' })
  try {
    importResult.value = await adminQuestionBankApi.importVersionQuestions(
      selectedVersionId.value,
      questions,
      (ev) => {
        const total = typeof ev.total === 'number' && ev.total > 0 ? ev.total : undefined
        importProgress.setBytesProgress(ev.loaded, total, '正在上传题库数据…')
        const finishedUpload = (total !== undefined && ev.loaded >= total)
          || (typeof ev.progress === 'number' && ev.progress >= 1)
        if (finishedUpload) {
          importProgress.setIndeterminate(
            '数据已上传，服务端正在逐行校验与入库…',
            formatBytes(ev.loaded),
          )
        }
      },
    )
    notice.value = '题目批次已导入，合法题目仍需发布后才对学生可见。'
    resetBaseline()
    const totalRows = importResult.value.totalRows
    const successCount = importResult.value.successCount
    const errorCount = importResult.value.errorCount
    if (totalRows > 0) {
      importProgress.setSegments(
        [
          { key: 'success', count: successCount, tone: 'success', label: '导入成功' },
          { key: 'error', count: errorCount, tone: 'danger', label: '校验失败' },
        ],
        totalRows,
        '导入校验完成',
        `成功 ${successCount} / 共 ${totalRows} 条`,
      )
      importProgress.complete({
        autoHide: false,
        forceShow: true,
        label: '导入校验完成',
        detail: `成功 ${successCount} / 共 ${totalRows} 条`,
      })
    } else {
      importProgress.complete({ label: '导入完成' })
    }
    await loadVersions()
  } catch (cause) {
    const msg = apiError(cause, '题库导入失败。')
    error.value = msg
    importProgress.fail('题库导入失败', msg)
  } finally { working.value = false }
}

function clearPublishTimer() {
  if (publishTimer !== null) {
    clearInterval(publishTimer)
    publishTimer = null
  }
}

function publishVersion(id: number) {
  confirmPublishVersionId.value = id
}
async function executePublishVersion() {
  const id = confirmPublishVersionId.value
  if (!id || working.value) return
  working.value = true; publishing.value = true; publishElapsed.value = 0; error.value = ''; notice.value = ''
  clearPublishTimer()
  const startedAt = Date.now()
  publishTimer = setInterval(() => {
    publishElapsed.value = Math.floor((Date.now() - startedAt) / 1000)
  }, 1000)
  try {
    await adminQuestionBankApi.publishVersion(id)
    confirmPublishVersionId.value = null
    notice.value = '题库版本已发布，旧版本已归档。'
    await loadVersions()
  }
  catch (cause) { error.value = apiError(cause, '题库版本发布失败。') }
  finally { clearPublishTimer(); publishing.value = false; working.value = false }
}

onBeforeUnmount(() => {
  clearPublishTimer()
  if (variantHighlightTimer) clearTimeout(variantHighlightTimer)
})

async function readFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  if (!file.name.toLowerCase().endsWith('.json') || file.size > 2 * 1024 * 1024) {
    error.value = '请选择不超过 2MB 的 JSON 文件。'
    input.value = ''
    return
  }
  sourceFilename.value = file.name
  importProgress.start({ mode: 'determinate', delayMs: 150, label: '正在读取本地 JSON 文件…' })
  if (typeof FileReader !== 'undefined' && file instanceof Blob) {
    try {
      const content = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader()
        reader.onprogress = (ev) => {
          const total = ev.lengthComputable && ev.total > 0 ? ev.total : file.size
          importProgress.setBytesProgress(ev.loaded, total, '正在读取本地 JSON 文件…')
        }
        reader.onload = () => {
          resolve(typeof reader.result === 'string' ? reader.result : '')
        }
        reader.onerror = () => {
          reject(reader.error || new Error('读取失败'))
        }
        reader.readAsText(file, 'utf-8')
      })
      questionsJson.value = content
      importProgress.complete({ label: 'JSON 文件读取完成', detail: formatBytes(file.size), autoHide: true })
      return
    } catch {
      // 模拟对象未完整实现 FileReader 时尝试回退 file.text()
    }
  }
  try {
    questionsJson.value = await file.text()
    importProgress.complete({ label: 'JSON 文件读取完成', detail: formatBytes(file.size), autoHide: true })
  } catch (cause) {
    const msg = apiError(cause, '本地 JSON 文件读取失败。')
    error.value = msg
    importProgress.fail('本地 JSON 文件读取失败', msg)
  }
}

watch(selectedCourseId, () => { selectedVersionId.value = undefined; importResult.value = undefined; importProgress.reset(); void loadVersions(); if (calibrationOpen.value) void loadCalibration() })
onMounted(async () => {
  loading.value = true
  await loadCourses()
  await loadVersions()
  loading.value = false
  if (route?.query?.variantTopic) focusVariantFactoryIfLinked()
})
</script>

<template>
  <div class="page-stack question-bank-page">
    <SectionHeading
      :embedded="props.embedded"
      title="题库导入与版本管理"
      description="导入草稿并校验逐行结果，发布后对学生开放"
    />
    <div v-if="error" class="inline-notice" role="alert">{{ error }}</div>
    <div v-if="notice" class="inline-notice success" role="status">{{ notice }}</div>
    <section v-if="showFeedbackBanner" class="bank-feedback-banner" data-testid="question-bank-feedback-banner">
      <div class="bank-feedback-copy">
        <strong>{{ feedbackSourceLabel }}<template v-if="feedbackContext.knowledgePointName"> · {{ feedbackContext.knowledgePointName }}</template></strong>
        <span v-if="feedbackContext.mistakeHint || feedbackContext.topic">{{ feedbackContext.mistakeHint || feedbackContext.topic }}</span>
      </div>
      <div class="bank-feedback-actions">
        <button type="button" class="template-button" data-testid="question-bank-prefill-btn" @click="prefillFeedbackTemplate">预填针对性题目模板（不自动导入）</button>
        <button type="button" class="text-button" @click="feedbackDismissed = true">收起</button>
      </div>
    </section>
    <FeedbackState v-if="loading" :loading="loading" :delay-ms="150" skeleton="cards" :skeleton-rows="3" min-height="260px" loading-title="正在加载题库配置" loading-text="正在读取课程版本和导入状态，请稍候。" />
    <template v-else>
      <section class="question-bank-toolbar workspace-toolbar">
        <label>课程<select v-model.number="selectedCourseId" aria-label="题库课程"><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label>
        <label>草稿版本<select v-model.number="selectedVersionId" aria-label="题库版本"><option :value="undefined">请选择版本</option><option v-for="version in versions" :key="version.id" :value="version.id">{{ version.versionName }} · {{ version.status }}</option></select></label>
        <div v-squash-track="{ variant: 'surface' }" class="workspace-tabs" role="tablist" aria-label="工作区视图">
          <button type="button" role="tab" class="workspace-tab" :class="{ active: workspaceView === 'all' }" :aria-selected="workspaceView === 'all'" @click="workspaceView = 'all'">全部</button>
          <button type="button" role="tab" class="workspace-tab" :class="{ active: workspaceView === 'import' }" :aria-selected="workspaceView === 'import'" @click="workspaceView = 'import'">导入题目</button>
          <button type="button" role="tab" class="workspace-tab" :class="{ active: workspaceView === 'versions' }" :aria-selected="workspaceView === 'versions'" @click="workspaceView = 'versions'">版本历史</button>
        </div>
      </section>
      <ContentSwapStage
        :swap-key="workspaceView"
        :filter-key="selectedCourseId"
        :order="WORKSPACE_VIEW_ORDER"
        variant="slide"
      >
        <div class="question-bank-stage-stack">
          <section v-if="workspaceView !== 'versions'" class="question-bank-columns">
            <article class="question-bank-panel">
              <div class="panel-heading"><h2>创建导入草稿</h2></div>
              <label class="form-field"><span class="form-label">版本名称<span class="form-required" aria-hidden="true">*</span></span><input data-testid="version-name" v-model="versionName" maxlength="120" placeholder="例如：2026 秋季第一次题库" /></label>
              <label class="form-field"><span class="form-label">来源文件名</span><input data-testid="source-filename" v-model="sourceFilename" maxlength="255" placeholder="questions.json" /></label>
              <button class="primary-button" aria-label="创建题库草稿" :disabled="working" @click="createVersion">{{ working ? '正在处理…' : '创建草稿' }}</button>
            </article>
            <article class="question-bank-panel">
              <div class="panel-heading"><h2>导入题目 JSON</h2><div class="import-head-actions"><button type="button" class="template-button" data-testid="download-bank-template" @click="downloadTemplate">下载 JSON 模板</button><label class="file-button">选择文件<input type="file" accept=".json,application/json" @change="readFile" /></label></div></div>
              <textarea data-testid="questions-json" v-model="questionsJson" rows="12" placeholder="粘贴题目数组，或上传 JSON 文件"></textarea>
              <div v-if="jsonPrecheck" class="precheck-banner" :class="{ ok: jsonPrecheck.valid }" data-testid="json-precheck">
                <strong v-if="jsonPrecheck.valid">预检通过：已识别 {{ jsonPrecheck.total }} 道题目结构</strong>
                <template v-else>
                  <strong>前端预检提示（共 {{ jsonPrecheck.total }} 行）：</strong>
                  <ul><li v-for="(msg, i) in jsonPrecheck.errors" :key="i">{{ msg }}</li></ul>
                  <span v-if="jsonPrecheck.extraErrorCount">另有 {{ jsonPrecheck.extraErrorCount }} 处格式提醒</span>
                </template>
              </div>
              <RealProgressBar
                data-testid="question-bank-import-progress"
                :visible="importProgress.visible.value"
                :mode="importProgress.mode.value"
                :status="importProgress.status.value"
                :value="importProgress.displayProgress.value"
                :segments="importProgress.segments.value"
                :label="importProgress.label.value"
                :detail="importProgress.detail.value"
                size="compact"
              />
              <button class="primary-button" aria-label="导入题目" :disabled="working || !selectedVersionId" @click="importQuestions">导入到当前草稿</button>
              <p class="field-hint">每行题目需要包含 courseId、knowledgePointId、type、stem、options、answer、explanation 和 difficulty。错误行不会阻断同批合法题目。</p>
            </article>
          </section>
          <section v-if="importResult" class="import-result" aria-live="polite"><strong>本批次：共 {{ importResult.totalRows }} 条，成功 {{ importResult.successCount }} 条，错误 {{ importResult.errorCount }} 条</strong><ul><li v-for="item in importResult.errors" :key="item.rowNumber">第 {{ item.rowNumber }} 行：{{ item.message }}</li></ul></section>
          <div
            v-if="workspaceView !== 'versions'"
            ref="variantFactoryWrap"
            class="variant-factory-anchor"
            :class="{ 'is-highlighted': variantFactoryHighlighted }"
          >
            <QuestionBankVariantFactoryPanel
              :course-id="selectedCourseId"
              :initial-knowledge-point-id="initialVariantKpId"
              :initial-topic="initialVariantTopic"
              :disabled="working"
              @fill-import-json="(text) => { questionsJson = text; notice = '已将图谱变式题草稿填入导入区，请人工审校后导入草稿版本。' }"
            />
          </div>
          <section class="question-bank-panel calibration-panel" data-testid="question-bank-calibration-panel">
            <div class="panel-heading">
              <div>
                <p class="eyebrow">PSYCHOMETRIC CALIBRATION</p>
                <h2>EduCAT 题库实证标定（通过率 p · 区分度 r_pb）</h2>
              </div>
              <button type="button" class="template-button" data-testid="question-bank-calibration-toggle" @click="toggleCalibrationPanel">
                {{ calibrationOpen ? '收起标定' : '加载标定报告' }}
              </button>
            </div>
            <template v-if="calibrationOpen">
              <p v-if="calibrationError" class="preview-error">{{ calibrationError }}</p>
              <p v-else-if="calibrationLoading" class="field-hint">正在汇总真实作答样本计算通过率与点二列区分度…</p>
              <p v-else-if="!calibrationItems.length" class="field-hint">当前课程暂无启用题目。</p>
              <div v-else class="calibration-table-wrap">
                <table class="calibration-table">
                  <thead>
                    <tr>
                      <th>题目</th>
                      <th>样本数</th>
                      <th>通过率 p</th>
                      <th>区分度 r_pb</th>
                      <th>当前 / 建议难度</th>
                      <th>状态</th>
                      <th>操作</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="item in calibrationItems" :key="item.questionId">
                      <td class="calibration-stem">{{ item.stem }}</td>
                      <td>{{ item.sampleSize }}</td>
                      <td>{{ Math.round(item.empiricalPassRate * 100) }}%</td>
                      <td>{{ item.pointBiserial.toFixed(2) }}</td>
                      <td>{{ item.currentDifficulty }} → {{ item.calibratedDifficulty }}</td>
                      <td><span class="status-tag" :class="item.status === 'HEALTHY' ? 'published' : (item.status === 'REVIEW_REQUIRED' ? 'archived' : 'draft')">{{ item.statusLabel }}</span></td>
                      <td>
                        <button
                          type="button"
                          class="text-button"
                          :disabled="item.sampleSize < 5 || item.currentDifficulty === item.calibratedDifficulty || calibrationBusyId === item.questionId"
                          @click="applyCalibration(item.questionId)"
                        >
                          {{ calibrationBusyId === item.questionId ? '应用中…' : '一键校准' }}
                        </button>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
          </section>
          <section v-if="workspaceView !== 'import'" class="version-list"><div class="panel-heading"><div><p class="eyebrow">VERSION HISTORY</p><h2>版本记录</h2></div></div><RealProgressBar data-testid="question-bank-publish-progress" :visible="publishing" mode="indeterminate" size="compact" :show-percentage="false" label="正在发布题库版本并归档旧版本…" :detail="`已等待 ${publishElapsed}s`" /><div v-if="!versions.length" class="empty-state">暂无题库版本，请先创建导入草稿。</div><div v-else class="version-table"><div v-for="version in versions" :key="version.id" class="version-row"><div><strong>{{ version.versionName }}</strong><small>{{ version.sourceFilename || '未填写来源文件' }} · {{ version.questionCount }} 条题目</small></div><span :class="['status-tag', version.status.toLowerCase()]">{{ version.status === 'DRAFT' ? '草稿' : version.status === 'PUBLISHED' ? '已发布' : '已归档' }}</span><div class="version-row-actions"><button type="button" class="text-button" :data-testid="'preview-version-' + version.id" @click="togglePreview(version.id)">{{ previewVersionId === version.id ? '收起题目' : '预览题目' }}</button><button v-if="version.status === 'DRAFT'" class="text-button" :aria-label="'发布题库版本 ' + version.id" :disabled="working || version.questionCount === 0" @click="publishVersion(version.id)">发布版本</button></div></div></div>
          <div v-if="previewVersionId !== null" class="version-preview-panel" data-testid="version-preview-panel">
            <h3>版本 #{{ previewVersionId }} 题目明细</h3>
            <p v-if="previewLoading" class="field-hint">正在读取题目列表…</p>
            <p v-else-if="previewError" class="preview-error">{{ previewError }}</p>
            <p v-else-if="!previewQuestions.length" class="field-hint">该版本下暂无已导入题目。</p>
            <ul v-else class="preview-question-list">
              <li v-for="q in previewQuestions" :key="q.id" class="preview-question-item">
                <div class="preview-question-meta"><span>{{ q.type }}</span><span>难度 {{ q.difficulty }}</span><span>答案：{{ q.answer.join('、') }}</span><span>{{ q.enabled ? '已启用' : '未启用' }}</span></div>
                <strong>{{ q.stem }}</strong>
                <small>{{ q.explanation }}</small>
              </li>
            </ul>
          </div>
          </section>
        </div>
      </ContentSwapStage>
    </template>
    <ConfirmDialog
      :open="confirmPublishVersionId !== null"
      title="发布题库版本"
      message="发布后将归档当前课程的旧版本，并对学生开放新版本，确认继续吗？"
      confirm-label="确认发布"
      tone="default"
      :busy="working"
      @cancel="confirmPublishVersionId = null"
      @confirm="executePublishVersion"
    />
  </div>
</template>

<style scoped>
.question-bank-page{min-width:0;font-variant-numeric:tabular-nums}
.question-bank-stage-stack{display:flex;flex-direction:column;gap:16px;min-width:0}
.variant-factory-anchor{border-radius:var(--radius-md);transition:box-shadow var(--motion)}.variant-factory-anchor.is-highlighted{box-shadow:var(--focus-ring)}.question-bank-toolbar,.question-bank-panel,.version-list,.import-result{min-width:0;background:var(--surface);border:1px solid var(--line);border-radius:var(--radius-md);box-shadow:var(--shadow-sm)}
.question-bank-toolbar{display:flex;gap:16px;flex-wrap:wrap;align-items:end;padding:16px 20px}.workspace-tabs{display:inline-flex;gap:4px;max-width:100%;overflow-x:auto;margin-left:auto;padding:3px;background:var(--surface-soft);border:1px solid var(--border-default);border-radius:var(--radius-sm)}.workspace-tab{min-height:30px;padding:4px 12px;color:var(--text-muted);background:transparent;border:0;border-radius:var(--radius-xs);font-size:var(--fs-caption);font-weight:600;cursor:pointer}.workspace-tab.active{color:var(--accent-strong);background:var(--surface)}.import-head-actions,.version-row-actions{display:flex;flex-wrap:wrap;align-items:center;gap:8px}.template-button{min-height:32px;padding:4px 12px;color:var(--accent-strong);background:var(--accent-soft);border:1px solid var(--border-focus);border-radius:var(--radius-sm);font-size:var(--fs-caption);cursor:pointer}.precheck-banner{padding:12px;background:var(--warning-soft);border-radius:var(--radius-sm);font-size:var(--fs-caption);color:var(--warning-strong);overflow-wrap:anywhere}.precheck-banner.ok{background:var(--accent-soft);color:var(--accent-strong)}.precheck-banner ul{margin:6px 0 0;padding-left:20px}.version-preview-panel{margin-top:12px;min-width:0;padding:16px;background:var(--surface-soft);border-radius:var(--radius-sm)}.version-preview-panel h3{margin:0 0 10px;font-size:var(--fs-body)}.preview-error{color:var(--danger);font-size:var(--fs-caption)}.preview-question-list{display:grid;gap:8px;margin:0;padding:0;list-style:none}.preview-question-item{display:grid;gap:4px;min-width:0;padding:12px;background:var(--surface);border:1px solid var(--border-soft);border-radius:var(--radius-xs);font-size:var(--fs-small);overflow-wrap:anywhere}.preview-question-meta{display:flex;flex-wrap:wrap;gap:8px;color:var(--text-muted);font-size:var(--fs-caption)}.question-bank-toolbar label,.question-bank-panel label:not(.file-button){display:grid;gap:6px;min-width:0;color:var(--text-muted);font-size:var(--fs-caption)}.question-bank-toolbar select,.question-bank-panel input:not([type=file]),.question-bank-panel textarea{border:1px solid var(--border-default);border-radius:var(--radius-sm);background:var(--surface);color:var(--text);font:inherit;min-width:0;max-width:100%}.question-bank-toolbar select,.question-bank-panel input:not([type=file]){min-height:36px;padding:0 12px}.question-bank-columns{display:grid;grid-template-columns:minmax(260px,.7fr) minmax(380px,1.3fr);gap:16px}.question-bank-panel,.version-list{display:grid;gap:16px;padding:var(--card-padding)}.panel-heading{display:flex;align-items:flex-start;justify-content:space-between;gap:12px;flex-wrap:wrap}.panel-heading h2,.version-list h2{margin:0;color:var(--text);font-size:var(--fs-reading)}.question-bank-panel textarea{width:100%;max-height:240px;overflow-y:auto;resize:vertical;padding:12px;line-height:1.55}.primary-button{min-height:36px;border:0;border-radius:var(--radius-sm);padding:0 16px;background:var(--accent);color:var(--surface);cursor:pointer}.primary-button:hover:not(:disabled){background:var(--accent-strong)}.primary-button:disabled,.text-button:disabled{opacity:.5;cursor:not-allowed}.field-hint{margin:0;color:var(--text-muted);font-size:var(--fs-caption);line-height:1.6}.file-button{display:inline-flex;align-items:center;gap:6px;padding:6px 9px;border:1px solid var(--border-default);border-radius:var(--radius-sm);color:var(--text);cursor:pointer}.file-button:focus-within{outline:2px solid var(--accent);outline-offset:2px}.file-button input{position:absolute;width:1px;height:1px;opacity:0}.import-result{padding:16px;color:var(--text);font-size:var(--fs-caption);font-variant-numeric:tabular-nums;overflow-wrap:anywhere}.import-result ul{margin:10px 0 0;padding-left:20px;color:var(--danger)}.version-list{margin-top:16px}.version-table{display:grid}.version-row{display:grid;grid-template-columns:minmax(0,1fr) auto auto;align-items:center;gap:16px;min-width:0;padding:12px 0;border-top:1px solid var(--border-soft);overflow-wrap:anywhere}.version-row strong,.version-row small{display:block}.version-row small{margin-top:4px;color:var(--text-muted);font-size:var(--fs-caption)}.status-tag{padding:4px 7px;border-radius:var(--radius-sm);font-size:var(--fs-caption)}.status-tag.draft{background:var(--warning-soft);color:var(--warning)}.status-tag.published{background:var(--accent-soft);color:var(--accent)}.status-tag.archived{background:var(--surface-soft);color:var(--text-muted)}.text-button{border:0;background:transparent;color:var(--accent);cursor:pointer;font:inherit;font-size:var(--fs-caption)}.success{border-color:var(--accent-soft);color:var(--accent)}.bank-feedback-banner{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:12px 16px;padding:12px 16px;background:var(--accent-soft);border:1px solid var(--border-focus);border-radius:var(--radius-sm)}.bank-feedback-copy{display:grid;gap:3px;min-width:0;flex:1 1 260px;overflow-wrap:anywhere}.bank-feedback-copy strong{color:var(--accent-strong);font-size:var(--fs-small)}.bank-feedback-copy span{color:var(--text);font-size:var(--fs-caption)}.bank-feedback-actions{display:flex;flex-wrap:wrap;align-items:center;gap:10px}.calibration-panel{margin-top:16px}.calibration-table-wrap{width:100%;overflow-x:auto}.calibration-table{width:100%;border-collapse:collapse;font-size:var(--fs-caption);font-variant-numeric:tabular-nums}.calibration-table th,.calibration-table td{padding:8px 10px;text-align:left;border-bottom:1px solid var(--border-soft);white-space:nowrap}.calibration-table th{color:var(--text-muted);font-weight:600;background:var(--surface-soft)}.calibration-stem{max-width:280px;overflow:hidden;text-overflow:ellipsis}@media(max-width:1180px){.question-bank-columns{grid-template-columns:1fr}}@media(max-width:900px){.version-row{grid-template-columns:1fr auto}.version-row .text-button{grid-column:1/-1;justify-self:start}}@media(max-width:620px){.question-bank-toolbar,.question-bank-panel,.version-list,.import-result{padding:var(--card-padding)}.question-bank-toolbar label{width:100%}.workspace-tabs{margin-left:0}}
</style>
