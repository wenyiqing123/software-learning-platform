<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import axios from 'axios'
import { ArrowRight, BookOpen, Check } from '@lucide/vue'
import { apiError, type Course, type MicroLessonDraft } from '../api/client'
import { courseDomainApi } from '../api/domainServices'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import LearningContextActions from '../components/LearningContextActions.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import MicroLessonEvidenceTopology from '../components/MicroLessonEvidenceTopology.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import SectionHeading from '../components/SectionHeading.vue'
import TutorJolCalibrationCard from '../components/TutorJolCalibrationCard.vue'
import { useObservableProgress } from '../composables/useObservableProgress'
import { vReveal } from '../directives/vReveal'

interface StudySection { id: number; title: string; completed?: boolean; knowledgePointId?: number; graphEntity?: string }
interface StudyResponse { chapters?: { sections?: StudySection[] }[] }
const route = useRoute()
const router = useRouter()
const courses = ref<Course[]>([])
const sections = ref<StudySection[]>([])
const queryCourseId = Number(route?.query?.courseId)
const querySectionId = Number(route?.query?.sectionId)
const queryKnowledgePointId = computed(() => {
  const raw = Number(route?.query?.knowledgePointId)
  return Number.isInteger(raw) && raw > 0 ? raw : undefined
})
const courseId = ref<number | undefined>(Number.isInteger(queryCourseId) && queryCourseId > 0 ? queryCourseId : undefined)
const sectionId = ref<number | undefined>(Number.isInteger(querySectionId) && querySectionId > 0 ? querySectionId : undefined)
const lesson = ref<MicroLessonDraft>()
const loading = ref(true)
const error = ref('')
const completing = ref(false)
const completeNotice = ref('')
const activeTripleIndex = ref<number | null>(0)
const lessonMasked = ref(false)
let lessonLoadSeq = 0
let loadedLessonKey = ''
const hydrating = ref(true)
const initProgress = useObservableProgress({ mode: 'stepped', delayMs: 150, completeHoldMs: 360 })
const sectionOrder = computed(() => sections.value.map(s => s.id))
const currentSection = computed(() => sections.value.find(s => s.id === sectionId.value))
const sectionCompleted = computed(() => Boolean(currentSection.value?.completed))
const activeTriple = computed(() => {
  const list = lesson.value?.triples ?? []
  const idx = activeTripleIndex.value
  return idx !== null && idx >= 0 && idx < list.length ? list[idx] : null
})
const linkedLessonExcerpt = computed(() => {
  const text = (lesson.value?.generatedText || '').trim()
  const triple = activeTriple.value
  if (!text || !triple) return ''
  const cleanSentences = text
    .replace(/[#>*`]/g, '')
    .split(/[。！？\n]+/)
    .map(s => s.trim())
    .filter(s => s.length >= 4)
  const both = cleanSentences.find(s => s.includes(triple.subject) && s.includes(triple.object))
  if (both) return both
  return cleanSentences.find(s => s.includes(triple.subject) || s.includes(triple.object)) || ''
})

async function loadCourses() { try { courses.value = await courseDomainApi.listCourses<Course[]>(); if (!courseId.value || !courses.value.some(c => c.id === courseId.value)) courseId.value = courses.value[0]?.id } catch (cause) { error.value = apiError(cause, '课程列表暂时无法加载。') } }
async function loadSections() {
  if (!courseId.value) return
  try {
    const data = await courseDomainApi.getCourseStudy<StudyResponse>(courseId.value)
    sections.value = (data.chapters || []).flatMap(chapter => chapter.sections || [])
    if (!sectionId.value || !sections.value.some(s => s.id === sectionId.value)) {
      const targetKpId = queryKnowledgePointId.value
      const matchedByKp = targetKpId ? sections.value.find(s => s.knowledgePointId === targetKpId) : undefined
      sectionId.value = matchedByKp?.id ?? sections.value[0]?.id
    }
  } catch (cause) {
    error.value = apiError(cause, '课程小节暂时无法加载。')
  }
}
function isNotFoundError(cause: unknown): boolean {
  if (axios.isAxiosError(cause)) {
    return cause.response?.status === 404
  }
  if (cause && typeof cause === 'object' && 'response' in cause) {
    const status = (cause as { response?: { status?: number } }).response?.status
    return status === 404
  }
  return false
}
async function loadLesson() {
  const seq = ++lessonLoadSeq
  lessonMasked.value = false
  activeTripleIndex.value = 0
  if (!courseId.value || !sectionId.value) {
    lesson.value = undefined
    loadedLessonKey = ''
    error.value = ''
    if (!hydrating.value) loading.value = false
    return
  }
  const targetCourseId = courseId.value
  const targetSectionId = sectionId.value
  const nextKey = `${targetCourseId}:${targetSectionId}`
  if (loadedLessonKey !== nextKey) {
    lesson.value = undefined
    loadedLessonKey = ''
  }
  if (!hydrating.value) {
    loading.value = true
  }
  try {
    const data = await courseDomainApi.getSectionMicroLesson<MicroLessonDraft>(targetCourseId, targetSectionId)
    if (seq !== lessonLoadSeq) return
    lesson.value = data
    loadedLessonKey = nextKey
    error.value = ''
  } catch (cause) {
    if (seq !== lessonLoadSeq) return
    lesson.value = undefined
    loadedLessonKey = ''
    // 404 表示该小节尚未由教师发布微课，属于正常业务空态而非系统报错
    if (isNotFoundError(cause)) {
      error.value = ''
      return
    }
    error.value = apiError(cause, '证据微课暂时无法加载，请稍后重试。')
  } finally {
    if (seq === lessonLoadSeq && !hydrating.value) {
      loading.value = false
    }
  }
}
function openSelfTest(questionId: number) {
  const kpId = lesson.value?.evidence?.knowledgePointId
  void router?.push({
    path: '/practice',
    query: {
      ...(kpId ? { knowledgePointId: String(kpId) } : {}),
      questionId: String(questionId),
    },
  })
}
function openTripleInGraph(entity: string) {
  if (!entity) return
  void router?.push({ path: '/knowledge', query: { entity } })
}
function openCourseSection() {
  if (!courseId.value || !sectionId.value) return
  void router?.push({
    path: '/courses',
    query: { courseId: String(courseId.value), sectionId: String(sectionId.value) }
  })
}
async function completeMicroLesson() {
  if (!courseId.value || !sectionId.value || completing.value) return
  completing.value = true
  completeNotice.value = ''
  try {
    await courseDomainApi.updateSectionProgress(courseId.value, sectionId.value, true)
    sections.value = sections.value.map(s => s.id === sectionId.value ? { ...s, completed: true } : s)
    completeNotice.value = '已完成本节微课学习，已自动同步今日学习计划。'
    window.dispatchEvent(new Event('learning:changed'))
  } catch (cause) {
    error.value = apiError(cause, '保存微课学习进度失败，请稍后重试。')
  } finally {
    completing.value = false
  }
}
watch(() => [route?.query?.courseId, route?.query?.sectionId, route?.query?.knowledgePointId] as const, ([nextC, nextS, nextKp]) => {
  const cid = Number(nextC)
  const sid = Number(nextS)
  const kpId = Number(nextKp)
  if (Number.isInteger(cid) && cid > 0 && cid !== courseId.value) {
    courseId.value = cid
    return
  }
  if (Number.isInteger(sid) && sid > 0 && sid !== sectionId.value) {
    sectionId.value = sid
    return
  }
  if (!Number.isInteger(sid) && Number.isInteger(kpId) && kpId > 0) {
    const matched = sections.value.find(s => s.knowledgePointId === kpId)
    if (matched && matched.id !== sectionId.value) {
      sectionId.value = matched.id
    }
  }
})
watch(courseId, async (next, prev) => {
  if (hydrating.value) return
  lessonMasked.value = false
  activeTripleIndex.value = 0
  if (prev !== undefined && next !== prev) sectionId.value = undefined
  completeNotice.value = ''
  error.value = ''
  await loadSections()
  await loadLesson()
})
watch(sectionId, () => {
  if (hydrating.value) return
  lessonMasked.value = false
  activeTripleIndex.value = 0
  completeNotice.value = ''
  error.value = ''
  void loadLesson()
})
onBeforeUnmount(() => {
  lessonMasked.value = false
})
onMounted(async () => {
  initProgress.start({ mode: 'stepped', totalSteps: 3, label: '正在加载课程列表…' })
  try {
    await loadCourses()
    initProgress.setSteps(1, 3, '正在读取课程小节…')
    await loadSections()
    initProgress.setSteps(2, 3, '正在加载已发布微课与图谱证据…')
    await loadLesson()
    initProgress.setSteps(3, 3, '证据微课加载完成')
    initProgress.complete({ label: '证据微课加载完成' })
  } finally {
    hydrating.value = false
    loading.value = false
  }
})
</script>

<template>
  <div class="page-stack micro-lesson-page">
    <SectionHeading v-reveal title="证据微课" description="展示已审核发布微课与对应图谱证据" />
    <RealProgressBar
      :visible="initProgress.visible.value"
      :mode="initProgress.mode.value"
      :status="initProgress.status.value"
      :value="initProgress.displayProgress.value"
      :current-step="initProgress.completedSteps.value"
      :total-steps="initProgress.totalSteps.value"
      :label="initProgress.label.value"
      :detail="initProgress.detail.value"
      size="thin"
    />
    <section class="micro-selector"><label>课程<select v-model.number="courseId" aria-label="微课课程"><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label><label>小节<select v-model.number="sectionId" aria-label="微课小节"><option v-for="section in sections" :key="section.id" :value="section.id">{{ section.title }}</option></select></label></section>
    <ContentSwapStage
      :swap-key="lesson?.sectionId ?? sectionId"
      :order="sectionOrder"
      variant="slide"
      :disabled="hydrating"
    >
      <AsyncContentBoundary
        :loading="loading"
        :has-data="Boolean(lesson)"
        :error="error"
        :empty="!loading && !lesson && !error"
        skeleton="lesson"
        min-height="340px"
        loading-title="正在加载证据微课"
        loading-text="正在读取已发布的课程微课和图谱证据，请稍候。"
        empty-title="本小节暂未发布证据微课"
        empty-text="请切换其他课程小节，或先阅读本节课程原文。"
        empty-action-label="查看本小节课程原文"
        @retry="loadLesson"
        @action="openCourseSection"
      >
        <article v-if="lesson" class="content-section lesson-content">
          <header class="lesson-heading">
            <p class="eyebrow">{{ lesson.status === 'PUBLISHED' ? '已发布' : lesson.status }}</p>
            <h2>{{ lesson.title }}</h2>
          </header>
          <section class="lesson-grid">
            <div><h3>学习目标</h3><ul><li v-for="item in lesson.objectives" :key="item">{{ item }}</li></ul></div>
            <div><h3>先修知识</h3><ul v-if="lesson.prerequisites.length"><li v-for="item in lesson.prerequisites" :key="item.id">{{ item.name }}</li></ul><p v-else>暂无先修知识记录。</p></div>
          </section>
          <div
            class="lesson-maskable-zone"
            :class="{ 'is-jol-masked': lessonMasked }"
            data-testid="micro-lesson-maskable"
          >
            <MarkdownContent :content="lesson.generatedText" />
            <section class="evidence-panel">
              <div class="lesson-evidence-heading"><h3>关键三元组</h3><span>来源图谱实体：{{ lesson.evidence?.graphEntity }} · {{ lesson.evidence?.tripleCount || 0 }} 条（点击定位图谱）</span></div>
              <MicroLessonEvidenceTopology
                v-if="lesson.triples.length"
                :graph-entity="lesson.evidence?.graphEntity"
                :triples="lesson.triples"
                :active-index="activeTripleIndex"
                @select-triple="activeTripleIndex = $event"
                @open-graph="openTripleInGraph"
              />
              <ContentSwapStage
                v-if="linkedLessonExcerpt && activeTriple"
                :swap-key="activeTripleIndex"
                variant="rise"
              >
                <p
                  class="lesson-linked-excerpt"
                  data-testid="micro-lesson-linked-excerpt"
                >
                  <strong>正文证据联动（{{ activeTriple.subject }} → {{ activeTriple.predicate }} → {{ activeTriple.object }}）：</strong>
                  <span>「{{ linkedLessonExcerpt }}。」</span>
                </p>
              </ContentSwapStage>
              <ul>
                <li
                  v-for="(item, idx) in lesson.triples"
                  :key="item.subject + item.predicate + item.object"
                  class="lesson-triple-item"
                  :class="{ 'is-active': activeTripleIndex === idx }"
                >
                  <button type="button" class="text-button triple-link-btn" @click="activeTripleIndex = idx; openTripleInGraph(item.subject)">
                    {{ item.subject }} — {{ item.predicate }} — {{ item.object }}
                  </button>
                </li>
              </ul>
            </section>
          </div>
          <section v-if="lesson.commonErrors.length || lesson.selfTests.length" class="lesson-grid lesson-callout-grid">
            <div v-if="lesson.commonErrors.length"><h3>常见错误</h3><ul><li v-for="item in lesson.commonErrors" :key="item.stem">{{ item.stem }}<small>{{ item.explanation }}</small></li></ul></div>
            <div v-if="lesson.selfTests.length"><h3>自测题</h3><ul class="self-test-list"><li v-for="item in lesson.selfTests" :key="item.questionId"><button type="button" class="text-button self-test-btn" @click="openSelfTest(item.questionId)"><span>{{ item.stem }}</span><ArrowRight :size="13" aria-hidden="true" /></button></li></ul></div>
          </section>
          <footer class="lesson-closure-footer">
            <TutorJolCalibrationCard
              v-if="lesson.triples.length >= 2"
              :knowledge-point="lesson.title"
              :triples="lesson.triples"
              :seed="`ml-${lesson.id}`"
              @mask-change="lessonMasked = $event"
            />
            <div class="lesson-closure-actions">
              <button
                type="button"
                class="button button-small"
                :class="sectionCompleted ? 'button-outline' : 'button-dark'"
                :disabled="completing"
                data-testid="micro-lesson-complete-btn"
                @click="completeMicroLesson"
              >
                <Check :size="14" aria-hidden="true" />
                <span>{{ completing ? '保存中…' : (sectionCompleted ? '已完成本节微课学习' : '完成本节微课学习') }}</span>
              </button>
              <button type="button" class="button button-outline button-small" data-testid="micro-lesson-back-course" @click="openCourseSection">
                <BookOpen :size="14" aria-hidden="true" />
                <span>返回课程小节原文</span>
              </button>
            </div>
            <p v-if="completeNotice" class="lesson-complete-notice" role="status" data-testid="micro-lesson-complete-notice">{{ completeNotice }}</p>
            <LearningContextActions
              :context="{
                courseId,
                sectionId,
                knowledgePointId: lesson.evidence?.knowledgePointId ?? currentSection?.knowledgePointId,
                entity: lesson.evidence?.graphEntity ?? currentSection?.graphEntity
              }"
            />
          </footer>
        </article>
      </AsyncContentBoundary>
    </ContentSwapStage>
  </div>
</template>

<style scoped>
.micro-selector{display:flex;align-items:center;flex-wrap:wrap;gap:12px;padding:12px 16px;background:var(--surface-tint);border-radius:var(--radius-md)}
.micro-selector label{display:flex;align-items:center;flex-wrap:wrap;gap:8px;min-width:0;color:var(--text-muted);font-size:var(--fs-small)}
.lesson-content{display:grid;align-content:start;gap:20px;padding:24px clamp(20px,3vw,40px)}
.lesson-heading h2{margin:0;font-size:var(--fs-display);line-height:1.35;overflow-wrap:anywhere}
.lesson-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px 20px;padding-block:16px;border-block:1px solid var(--border-soft)}
.lesson-grid>div{min-width:0}
.lesson-grid h3,.evidence-panel h3{margin:0;font-size:var(--fs-title-sm)}
.lesson-grid ul,.evidence-panel ul{margin:6px 0 0;padding-left:20px;overflow-wrap:anywhere}
.lesson-grid p,.lesson-grid small,.lesson-evidence-heading span{color:var(--text-muted);font-size:var(--fs-small)}
.lesson-evidence-heading span{font-variant-numeric:tabular-nums}
.lesson-grid p{margin:6px 0 0}
.lesson-grid small{display:block;margin-top:3px}
.evidence-panel,.lesson-callout-grid{min-width:0;padding:16px;background:var(--surface-soft);border:1px solid var(--border-soft);border-radius:var(--radius-sm);overflow-wrap:anywhere}
.lesson-evidence-heading{display:flex;align-items:baseline;flex-wrap:wrap;justify-content:space-between;gap:6px 12px}
.self-test-list{list-style:none;padding-left:0}
.self-test-btn{display:inline-flex;align-items:center;gap:6px;min-width:0;padding:4px 0;text-align:left;color:var(--accent-strong);font-size:var(--fs-small)}
.self-test-btn span{min-width:0;overflow-wrap:anywhere}
.self-test-btn:hover,.triple-link-btn:hover{text-decoration:underline}
.triple-link-btn{display:inline;padding:2px 0;text-align:left;color:var(--accent-strong);font-size:var(--fs-small)}
.lesson-maskable-zone{display:grid;min-width:0;gap:20px;transition:filter var(--motion),opacity var(--motion)}
.lesson-maskable-zone :deep(.markdown-content){max-width:none;width:100%;min-width:0}
.lesson-maskable-zone.is-jol-masked{filter:blur(7px);opacity:.38;pointer-events:none;user-select:none}
.evidence-panel{display:grid;gap:12px}
.lesson-linked-excerpt{margin:0;padding:10px 12px;color:var(--text);background:var(--accent-soft);border-left:3px solid var(--accent);border-radius:var(--radius-xs);font-size:var(--fs-small);line-height:1.55}
.lesson-triple-item.is-active .triple-link-btn{font-weight:650;text-decoration:underline}
.lesson-closure-footer{display:grid;gap:12px;padding-top:16px;border-top:1px solid var(--border-soft)}
.lesson-closure-actions{display:flex;flex-wrap:wrap;gap:8px}
.lesson-complete-notice{margin:0;color:var(--success-strong);font-size:var(--fs-small)}
@media(max-width:620px){.lesson-grid{grid-template-columns:1fr}}
@media(max-width:620px){
  .lesson-content{padding:var(--card-padding)}
  .micro-selector label,.micro-selector select{width:100%;min-width:0}
}
</style>
