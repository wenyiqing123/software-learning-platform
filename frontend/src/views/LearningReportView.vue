<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowRight, Award, BarChart3, BookOpenCheck, CalendarDays, Check, ChevronLeft, ChevronRight, CircleAlert, Download, FileText, Flame, Lightbulb, Printer, RotateCcw, Star, Target } from '@lucide/vue'
import { api, apiError, learningApi, type CheckinDayItem, type LearningReport, type StudyPortfolio } from '../api/client'
import SectionHeading from '../components/SectionHeading.vue'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import RevealSection from '../components/RevealSection.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import LearningAnalyticsCharts from '../components/LearningAnalyticsCharts.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import StudyPortfolioHandoutPanel from '../components/StudyPortfolioHandoutPanel.vue'
import DialogueTrajectoryPanel from '../components/DialogueTrajectoryPanel.vue'
import CheckinBadgeGrid from '../components/CheckinBadgeGrid.vue'
import { useCheckinState } from '../composables/useCheckinState'
import { useInViewOnce } from '../composables/useInViewOnce'
import { useObservableProgress } from '../composables/useObservableProgress'
import { vReveal } from '../directives/vReveal'
import { computeStudyStreak, daysUntilExam, readStudyGoalPrefs, saveStudyGoalPrefs } from '../domain/studyStreak'

interface Course { id: number; name: string; term: string }
const router = useRouter()
const route = useRoute()
const courses = ref<Course[]>([])
const courseId = ref<number | undefined>()
const days = ref(7)
const viewMode = ref<'analytics' | 'handout'>(route?.query?.mode === 'handout' ? 'handout' : 'analytics')
const report = ref<LearningReport | null>(null)
const portfolio = ref<StudyPortfolio | null>(null)
const loading = ref(true)
const portfolioLoading = ref(false)
const exporting = ref(false)
const knowledgePage = ref(1)
const knowledgePageSize = ref<10 | 20 | 40>(10)
const isPrinting = ref(false)
const exportProgress = useObservableProgress({ mode: 'determinate', delayMs: 150, completeHoldMs: 420 })
const error = ref('')
const portfolioError = ref('')
const completionRate = computed(() => report.value?.reading.totalSections ? Math.round(report.value.reading.completedSections / report.value.reading.totalSections * 100) : 0)
const planRate = computed(() => report.value?.plans.totalTasks ? Math.round(report.value.plans.completedTasks / report.value.plans.totalTasks * 100) : 0)
const reportHeatmapDays = computed(() =>
  (report.value?.dailyActivity ?? []).map((day) => ({
    date: day.date,
    count: (day.attempts || 0) + (day.readingCompleted || 0),
    correct: day.correct,
    readingCompleted: day.readingCompleted,
  })),
)
const goalPrefs = ref(readStudyGoalPrefs())
const goalEditorOpen = ref(false)
const draftGoalDays = ref(goalPrefs.value.weeklyGoalDays)
const draftExamDate = ref(goalPrefs.value.examDate)
const draftExamLabel = ref(goalPrefs.value.examLabel)

const reportStreak = computed(() =>
  computeStudyStreak(report.value?.dailyActivity ?? [], new Date(), goalPrefs.value.weeklyGoalDays),
)
const examCountdownDays = computed(() => daysUntilExam(goalPrefs.value.examDate))

const checkin = useCheckinState()
const checkinSummary = computed(() => checkin.summary.value)
const REPORT_WEEKDAY_HEADERS = ['一', '二', '三', '四', '五', '六', '日']
const REPORT_QUALIFIED_LABELS: Record<string, string> = {
  READING: '课程阅读',
  QUIZ: '练习答题',
  REVIEW: '到期复习',
  FLASHCARD: '概念闪卡',
}

interface ReportCalendarDayCell {
  kind: 'day'
  date: string
  day: number
  state: 'golden' | 'manual' | 'unchecked'
  isToday: boolean
  isFuture: boolean
  ariaLabel: string
}
interface ReportCalendarSpacerCell {
  kind: 'spacer'
  key: string
  position: 'leading' | 'trailing'
}
type ReportCalendarSlot = ReportCalendarDayCell | ReportCalendarSpacerCell

function parseReportMonthKey(raw: string | undefined, fallbackDate: string | undefined): { year: number; month: number } {
  const candidate = raw && /^\d{4}-\d{2}$/.test(raw)
    ? raw
    : fallbackDate && /^\d{4}-\d{2}/.test(fallbackDate)
      ? fallbackDate.slice(0, 7)
      : '2026-01'
  const [yStr, mStr] = candidate.split('-')
  const year = Number(yStr)
  const month = Number(mStr)
  if (!Number.isFinite(year) || !Number.isFinite(month) || month < 1 || month > 12) {
    return { year: 2026, month: 1 }
  }
  return { year, month }
}
function formatReportMonthKey(year: number, month: number): string {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}`
}
function shiftReportMonthKey(raw: string, delta: number, fallbackDate?: string): string {
  const { year, month } = parseReportMonthKey(raw, fallbackDate)
  const totalMonths = year * 12 + (month - 1) + delta
  const nextYear = Math.floor(totalMonths / 12)
  const nextMonth = ((totalMonths % 12) + 12) % 12 + 1
  return formatReportMonthKey(nextYear, nextMonth)
}

const checkinMonthParts = computed(() => parseReportMonthKey(checkinSummary.value?.month, checkinSummary.value?.today))
const checkinMonthKey = computed(() => formatReportMonthKey(checkinMonthParts.value.year, checkinMonthParts.value.month))
const checkinMonthLabel = computed(() => `${checkinMonthParts.value.year}年${String(checkinMonthParts.value.month).padStart(2, '0')}月`)
const checkinTodayMonthKey = computed(() => {
  const today = checkinSummary.value?.today
  if (today && /^\d{4}-\d{2}/.test(today)) return today.slice(0, 7)
  return checkinMonthKey.value
})
const checkinIsCurrentOrFutureMonth = computed(() => checkinMonthKey.value >= checkinTodayMonthKey.value)

// 周一起始 UTC 网格计算，首尾补占位格严格符合 WAI-ARIA grid -> row -> gridcell
const checkinCalendarWeeks = computed<ReportCalendarSlot[][]>(() => {
  const summary = checkinSummary.value
  if (!summary) return []
  const todayKey = summary.today.slice(0, 10)
  const { year, month } = checkinMonthParts.value
  const daysInMonth = new Date(Date.UTC(year, month, 0)).getUTCDate()
  const leading = (new Date(Date.UTC(year, month - 1, 1)).getUTCDay() + 6) % 7
  const monthPrefix = formatReportMonthKey(year, month)
  const dayMap = new Map<string, CheckinDayItem>()
  for (const entry of summary.days || []) {
    if (entry?.date) dayMap.set(entry.date.slice(0, 10), entry)
  }

  const slots: ReportCalendarSlot[] = []
  for (let i = 0; i < leading; i++) {
    slots.push({ kind: 'spacer', key: `leading-${i}`, position: 'leading' })
  }
  for (let day = 1; day <= daysInMonth; day++) {
    const date = `${monthPrefix}-${String(day).padStart(2, '0')}`
    const item = dayMap.get(date) ?? null
    const isToday = date === todayKey
    const isFuture = date > todayKey
    const state: ReportCalendarDayCell['state'] = item
      ? item.studyQualified
        ? 'golden'
        : 'manual'
      : 'unchecked'
    const labelParts = [`${year}年${month}月${day}日`]
    if (isToday) labelParts.push('今天')
    if (state === 'golden') {
      labelParts.push('金星学习日')
      const reason = item?.qualifiedReason ? REPORT_QUALIFIED_LABELS[item.qualifiedReason] : ''
      if (reason) labelParts.push(reason)
    } else if (state === 'manual') {
      labelParts.push('基础签到日')
    } else if (isFuture) {
      labelParts.push('未到日期')
    } else {
      labelParts.push('未签到')
    }
    slots.push({ kind: 'day', date, day, state, isToday, isFuture, ariaLabel: labelParts.join('，') })
  }
  const remainder = slots.length % 7
  if (remainder !== 0) {
    for (let i = 0; i < 7 - remainder; i++) {
      slots.push({ kind: 'spacer', key: `trailing-${i}`, position: 'trailing' })
    }
  }
  const weeks: ReportCalendarSlot[][] = []
  for (let i = 0; i < slots.length; i += 7) {
    weeks.push(slots.slice(i, i + 7))
  }
  return weeks
})
function changeCheckinMonth(delta: number) {
  if (!checkinSummary.value || checkin.loading.value) return
  if (delta > 0 && checkinIsCurrentOrFutureMonth.value) return
  void checkin.refresh(shiftReportMonthKey(checkinMonthKey.value, delta, checkinSummary.value.today))
}

function toggleGoalEditor() {
  if (!goalEditorOpen.value) {
    draftGoalDays.value = goalPrefs.value.weeklyGoalDays
    draftExamDate.value = goalPrefs.value.examDate
    draftExamLabel.value = goalPrefs.value.examLabel
  }
  goalEditorOpen.value = !goalEditorOpen.value
}

function saveGoalSettings() {
  goalPrefs.value = saveStudyGoalPrefs({
    weeklyGoalDays: draftGoalDays.value,
    examDate: draftExamDate.value,
    examLabel: draftExamLabel.value,
  })
  goalEditorOpen.value = false
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new Event('study-goal:changed'))
  }
}
const reportRadarPoints = computed(() =>
  (report.value?.knowledge ?? []).map((kp) => ({
    name: kp.pointName,
    value: kp.mastery,
  })),
)
const chapterPanelRef = ref<HTMLElement | null>(null)
const knowledgePanelRef = ref<HTMLElement | null>(null)
const remediationPanelRef = ref<HTMLElement | null>(null)
const { inView: chapterInView } = useInViewOnce(chapterPanelRef, { threshold: 0.2 })
const { inView: knowledgeInView } = useInViewOnce(knowledgePanelRef, { threshold: 0.2 })
const { inView: remediationInView } = useInViewOnce(remediationPanelRef, { threshold: 0.2 })
const maxErrorTypeCount = computed(() =>
  Math.max(1, ...(report.value?.wrongRemediation?.errorTypeDistribution ?? []).map(item => item.count || 0))
)
const primaryWeakKnowledgePoint = computed(() => {
  const kps = report.value?.knowledge ?? []
  const priority = kps.find(k => (k.dueReviewCount || 0) > 0)
    || [...kps].filter(k => (k.mastery ?? 100) < 100).sort((a, b) => (a.mastery ?? 0) - (b.mastery ?? 0))[0]
  return priority?.pointName || undefined
})
  function goWrongBook(knowledgePoint?: string) {
  void router?.push({
    path: '/wrong-book',
    ...(knowledgePoint ? { query: { knowledgePoint } } : {})
  })
}

function formatRatioPercent(ratio?: number | null): string {
  if (typeof ratio !== 'number' || !Number.isFinite(ratio)) return '0.0%'
  return `${(ratio * 100).toFixed(1)}%`
}

function srlPatternBadgeClass(code?: string | null): string {
  switch ((code || '').toUpperCase()) {
    case 'STRATEGIC_SELF_REGULATION':
      return 'srl-pattern-badge-positive'
    case 'METACOGNITIVE_LAZINESS_RISK':
    case 'TRIAL_AND_ERROR_DRILLING':
      return 'srl-pattern-badge-warning'
    default:
      return 'srl-pattern-badge-neutral'
  }
}

function goSrlRecommendedRoute(targetRoute?: string | null) {
  const path = (targetRoute || '').trim()
  if (!path) return
  void router?.push(path)
}

let reportLoadSeq = 0
let portfolioLoadSeq = 0
async function loadCourses() { try { courses.value = (await api.get<Course[]>('/courses')).data } catch { courses.value = [] } }
async function load() {
  const seq = ++reportLoadSeq
  loading.value = true
  error.value = ''
  try {
    const res = await learningApi.learningReport(days.value, courseId.value)
    if (seq !== reportLoadSeq) return
    report.value = res
  } catch (cause) {
    if (seq === reportLoadSeq) error.value = apiError(cause, '阶段性学习报告暂时无法加载。')
  } finally {
    if (seq === reportLoadSeq) loading.value = false
  }
}
async function loadPortfolio() {
  const seq = ++portfolioLoadSeq
  portfolioLoading.value = true
  portfolioError.value = ''
  try {
    const res = await learningApi.learningPortfolio(days.value, courseId.value)
    if (seq !== portfolioLoadSeq) return
    portfolio.value = res
  } catch (cause) {
    if (seq === portfolioLoadSeq) portfolioError.value = apiError(cause, '个人考前复习讲义暂时无法汇编，请稍后重试。')
  } finally {
    if (seq === portfolioLoadSeq) portfolioLoading.value = false
  }
}
const totalKnowledgePages = computed(() => {
  const count = report.value?.knowledge?.length ?? 0
  return Math.max(1, Math.ceil(count / knowledgePageSize.value))
})
const pagedKnowledge = computed(() => {
  const list = report.value?.knowledge ?? []
  if (isPrinting.value) return list
  const safePage = Math.min(Math.max(1, knowledgePage.value), totalKnowledgePages.value)
  const start = (safePage - 1) * knowledgePageSize.value
  return list.slice(start, start + knowledgePageSize.value)
})
watch(knowledgePageSize, () => { knowledgePage.value = 1 })
watch(totalKnowledgePages, (maxPage) => {
  if (knowledgePage.value > maxPage) knowledgePage.value = maxPage
})

function handleFilterChange() {
  knowledgePage.value = 1
  if (viewMode.value === 'handout') {
    report.value = null
    void loadPortfolio()
  } else {
    portfolio.value = null
    void load()
  }
}
function reloadActiveView() {
  if (viewMode.value === 'handout') {
    void loadPortfolio()
  } else {
    void load()
  }
}
function switchViewMode(nextMode: 'analytics' | 'handout') {
  if (viewMode.value === nextMode) return
  viewMode.value = nextMode
  if (nextMode === 'handout') {
    if (!portfolio.value && !portfolioLoading.value) void loadPortfolio()
  } else if (!report.value && !loading.value) {
    void load()
  }
}
async function download() {
  if (exporting.value) return
  exporting.value = true
  error.value = ''
  exportProgress.start({ mode: 'determinate', delayMs: 150, label: '正在导出阶段性学习报告 CSV…' })
  try {
    const blob = await learningApi.exportLearningReport(days.value, courseId.value, (ev) => {
      exportProgress.setBytesProgress(ev.loaded, ev.total, '正在导出阶段性学习报告 CSV…')
    })
    const url = URL.createObjectURL(blob); const link = document.createElement('a'); link.href = url; link.download = `learning-report-${report.value?.from || 'export'}.csv`; link.click(); URL.revokeObjectURL(url)
    exportProgress.complete({ label: '学习报告 CSV 导出完成' })
  } catch (cause) {
    const msg = apiError(cause, '报告导出失败，请稍后重试。')
    error.value = msg
    exportProgress.fail('报告导出失败', msg)
  } finally { exporting.value = false }
}
function onBeforePrint() { isPrinting.value = true }
function onAfterPrint() { isPrinting.value = false }
async function printReport() {
  if (typeof window === 'undefined' || typeof window.print !== 'function') return
  isPrinting.value = true
  if (typeof navigator !== 'undefined' && /jsdom/i.test(navigator.userAgent || '')) {
    window.print()
    isPrinting.value = false
    return
  }
  await nextTick()
  window.print()
  isPrinting.value = false
}
onMounted(async () => {
  if (typeof window !== 'undefined') {
    window.addEventListener('beforeprint', onBeforePrint)
    window.addEventListener('afterprint', onAfterPrint)
  }
  await loadCourses()
  void checkin.refresh()
  if (viewMode.value === 'handout') {
    loading.value = false
    await loadPortfolio()
  } else {
    await load()
  }
})
onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('beforeprint', onBeforePrint)
    window.removeEventListener('afterprint', onAfterPrint)
  }
})
</script>

<template>
  <div class="page-stack report-page">
    <SectionHeading v-reveal class="no-print" title="阶段性学习报告" description="按周期汇总阅读、练习、复习与计划执行数据">
      <div class="report-actions">
        <div class="report-mode-tabs" role="tablist" aria-label="报告视图模式">
          <button
            type="button"
            role="tab"
            class="report-mode-btn"
            :class="{ active: viewMode === 'analytics' }"
            :aria-selected="viewMode === 'analytics'"
            data-testid="report-mode-analytics"
            @click="switchViewMode('analytics')"
          >
            <BarChart3 :size="14" />阶段性报告
          </button>
          <button
            type="button"
            role="tab"
            class="report-mode-btn"
            :class="{ active: viewMode === 'handout' }"
            :aria-selected="viewMode === 'handout'"
            data-testid="report-mode-handout"
            @click="switchViewMode('handout')"
          >
            <FileText :size="14" />考前复习讲义
          </button>
        </div>
        <button class="button button-outline" aria-label="刷新学习报告" :disabled="viewMode === 'handout' ? portfolioLoading : loading" @click="reloadActiveView"><RotateCcw :size="15" />刷新</button>
        <button v-if="viewMode === 'analytics'" type="button" class="button button-outline no-print" :disabled="!report" data-testid="report-print-pdf" @click="printReport"><Printer :size="15" />打印 / 另存 PDF</button>
        <button v-if="viewMode === 'analytics'" class="button button-dark" :disabled="!report || exporting" @click="download"><Download :size="15" />{{ exporting ? '导出中…' : '导出 CSV' }}</button>
      </div>
    </SectionHeading>
    <RealProgressBar
      class="no-print"
      :visible="exportProgress.visible.value"
      :mode="exportProgress.mode.value"
      :status="exportProgress.status.value"
      :value="exportProgress.displayProgress.value"
      :label="exportProgress.label.value"
      :detail="exportProgress.detail.value"
      size="compact"
    />
    <div v-if="viewMode === 'analytics' && error" class="inline-notice no-print" role="alert"><CircleAlert :size="16" />{{ error }}<button class="text-button" @click="load">重试</button></div>
    <div v-if="viewMode === 'handout' && portfolioError" class="inline-notice no-print" role="alert"><CircleAlert :size="16" />{{ portfolioError }}<button class="text-button" @click="loadPortfolio">重试</button></div>
    <section class="report-controls workspace-toolbar no-print"><label><BarChart3 :size="15" />统计范围<select v-model.number="days" data-testid="report-days" @change="handleFilterChange"><option :value="7">近 7 天</option><option :value="14">近 14 天</option><option :value="30">近 30 天</option></select></label><label><BookOpenCheck :size="15" />课程<select v-model.number="courseId" data-testid="report-course" @change="handleFilterChange"><option :value="undefined">全部课程</option><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label><span v-if="viewMode === 'analytics' && report" class="report-period">{{ report.from }} 至 {{ report.to }} · {{ report.courseName }}</span><span v-else-if="viewMode === 'handout' && portfolio" class="report-period">{{ portfolio.from }} 至 {{ portfolio.to }} · {{ portfolio.courseName }}</span></section>
    <AsyncContentBoundary
      v-if="viewMode === 'handout'"
      :loading="portfolioLoading"
      :has-data="Boolean(portfolio)"
      :empty="!portfolioLoading && !portfolio && !portfolioError"
      skeleton="report"
      :skeleton-rows="4"
      min-height="340px"
      loading-title="正在汇编个人考前复习讲义"
      loading-text="正在汇总诊断摘要、遗忘预警、错题归因、费曼复述与个人笔记，请稍候。"
      empty-title="暂无复习讲义数据"
      empty-text="完成学习阅读、答题或笔记沉淀后，这里将自动汇总个人考前复习讲义。"
    >
      <StudyPortfolioHandoutPanel v-if="portfolio" :portfolio="portfolio" />
    </AsyncContentBoundary>
    <AsyncContentBoundary
      v-else
      :loading="loading"
      :has-data="Boolean(report)"
      :empty="!loading && !report && !error"
      skeleton="report"
      :skeleton-rows="4"
      min-height="340px"
      loading-title="正在汇总学习记录"
      loading-text="正在读取阅读、练习、复习和计划数据，请稍候。"
      empty-title="暂无学习报告"
      empty-text="完成一次阅读或练习后，这里会显示阶段性记录。"
    >
      <div v-if="report" class="page-stack">
        <StaggerGroup tag="section" class="report-kpis" :step-ms="40" :max-delay-ms="160">
          <article><span>课程阅读</span><strong><AnimatedNumber :value="report.reading.completedSections" :ready="Boolean(report)" /> / <AnimatedNumber :value="report.reading.totalSections" :ready="Boolean(report)" /></strong><small>总完成率 <AnimatedNumber :value="completionRate" :ready="Boolean(report)" suffix="%" /> · 本期新增 <AnimatedNumber :value="report.reading.completedInPeriod" :ready="Boolean(report)" /> 节</small></article>
          <article><span>练习正确率</span><strong><AnimatedNumber :value="report.practice.accuracy" :ready="Boolean(report)" decimals="auto" suffix="%" /></strong><small><AnimatedNumber :value="report.practice.correct" :ready="Boolean(report)" /> / <AnimatedNumber :value="report.practice.attempts" :ready="Boolean(report)" /> 次答题</small></article>
          <article><span>复习正确率</span><strong><AnimatedNumber :value="report.reviews.accuracy" :ready="Boolean(report)" decimals="auto" suffix="%" /></strong><small><AnimatedNumber :value="report.reviews.correct" :ready="Boolean(report)" /> / <AnimatedNumber :value="report.reviews.reviews" :ready="Boolean(report)" /> 次到期复习</small></article>
          <article><span>计划执行</span><strong><AnimatedNumber :value="report.plans.completedMinutes" :ready="Boolean(report)" /> / <AnimatedNumber :value="report.plans.plannedMinutes" :ready="Boolean(report)" /> 分钟</strong><small><AnimatedNumber :value="report.plans.completedTasks" :ready="Boolean(report)" /> / <AnimatedNumber :value="report.plans.totalTasks" :ready="Boolean(report)" /> 个任务 · <AnimatedNumber :value="planRate" :ready="Boolean(report)" suffix="%" /></small></article>
        </StaggerGroup>
        <section class="report-streak-strip" data-testid="report-streak-strip" aria-label="学习节奏与连续天数">
          <div class="report-streak-head">
            <span class="report-streak-title"><Flame :size="15" aria-hidden="true" />学习节奏</span>
            <div class="report-streak-metrics">
              <span>当前连续 <strong>{{ reportStreak.currentStreak }}</strong> 天</span>
              <span>最长连续 <strong>{{ reportStreak.longestStreak }}</strong> 天</span>
              <span>近 7 天活跃 <strong>{{ reportStreak.activeDaysInWeek }} / {{ reportStreak.weeklyGoalDays }}</strong> 天</span>
              <span v-if="examCountdownDays !== null" class="report-exam-pill" data-testid="report-exam-countdown">
                {{ goalPrefs.examLabel ? `距${goalPrefs.examLabel}` : '距目标考试' }} {{ examCountdownDays === 0 ? '就是今天' : `${examCountdownDays} 天` }}
              </span>
              <button
                type="button"
                class="text-button no-print"
                data-testid="report-goal-toggle"
                @click="toggleGoalEditor"
              >
                {{ goalEditorOpen ? '收起目标' : '目标设置' }}
              </button>
            </div>
          </div>
          <div class="report-streak-track" aria-hidden="true">
            <i :style="{ transform: `scaleX(${reportStreak.goalProgressPct / 100})` }"></i>
          </div>
          <form
            v-if="goalEditorOpen"
            class="report-goal-panel no-print"
            data-testid="report-goal-panel"
            @submit.prevent="saveGoalSettings"
          >
            <label>
              每周目标
              <select v-model.number="draftGoalDays" data-testid="report-goal-days">
                <option :value="3">3 天/周</option>
                <option :value="4">4 天/周</option>
                <option :value="5">5 天/周</option>
                <option :value="6">6 天/周</option>
                <option :value="7">7 天/周</option>
              </select>
            </label>
            <label>
              考试名称
              <input v-model="draftExamLabel" maxlength="32" placeholder="如：软工期末" data-testid="report-exam-label" />
            </label>
            <label>
              考试日期
              <input v-model="draftExamDate" type="date" data-testid="report-exam-date" />
            </label>
            <button type="submit" class="button button-dark button-small" data-testid="report-goal-save">保存目标</button>
          </form>
        </section>
        <section
          v-if="checkinSummary || checkin.loading.value || checkin.error.value"
          class="report-panel report-checkin-section"
          data-testid="report-checkin-section"
          aria-label="月度签到日历与学习徽章"
        >
          <div class="report-checkin-head">
            <h2 class="report-checkin-title">
              <CalendarDays :size="17" aria-hidden="true" />
              <span>月度签到日历与学习徽章</span>
            </h2>
            <div v-if="checkinSummary" class="report-checkin-stats">
              <span class="report-checkin-stat">
                <Flame :size="13" aria-hidden="true" />
                <span>连续签到 {{ checkinSummary.currentStreak }} 天</span>
              </span>
              <span class="report-checkin-stat">最长 {{ checkinSummary.longestStreak }} 天</span>
              <span class="report-checkin-stat is-accent">
                <Award :size="13" aria-hidden="true" />
                <span>累计 {{ checkinSummary.totalPoints }} 积分</span>
              </span>
              <span class="report-checkin-stat is-golden">
                <Star :size="13" aria-hidden="true" />
                <span>金星日 {{ checkinSummary.totalQualifiedDays }} 天</span>
              </span>
            </div>
          </div>

          <div v-if="checkin.error.value" class="inline-notice no-print" role="alert">
            <CircleAlert :size="15" aria-hidden="true" />{{ checkin.error.value }}
            <button class="text-button" :disabled="checkin.loading.value" @click="checkin.refresh()">重试</button>
          </div>

          <div v-if="checkin.loading.value && !checkinSummary" class="loading-row" role="status">
            <span class="spinner" aria-hidden="true"></span>
            <span>正在读取月度签到记录…</span>
          </div>

          <template v-else-if="checkinSummary">
            <div class="report-calendar-box" :aria-busy="checkin.loading.value">
              <div class="report-calendar-bar">
                <button
                  type="button"
                  class="report-month-btn no-print"
                  aria-label="上一月"
                  data-testid="report-checkin-prev-month"
                  :disabled="checkin.loading.value"
                  @click="changeCheckinMonth(-1)"
                >
                  <ChevronLeft :size="16" aria-hidden="true" />
                </button>
                <strong class="report-month-label">{{ checkinMonthLabel }}</strong>
                <button
                  type="button"
                  class="report-month-btn no-print"
                  aria-label="下一月"
                  data-testid="report-checkin-next-month"
                  :disabled="checkin.loading.value || checkinIsCurrentOrFutureMonth"
                  @click="changeCheckinMonth(1)"
                >
                  <ChevronRight :size="16" aria-hidden="true" />
                </button>
              </div>

              <div class="report-calendar-grid" role="grid" :aria-label="`${checkinMonthLabel}签到日历`">
                <div class="report-calendar-week" role="row">
                  <span
                    v-for="weekday in REPORT_WEEKDAY_HEADERS"
                    :key="weekday"
                    class="report-calendar-weekday"
                    role="columnheader"
                    :aria-label="`星期${weekday}`"
                  >
                    {{ weekday }}
                  </span>
                </div>
                <div
                  v-for="(week, weekIdx) in checkinCalendarWeeks"
                  :key="`week-${weekIdx}`"
                  class="report-calendar-week"
                  role="row"
                >
                  <template v-for="slot in week" :key="slot.kind === 'spacer' ? slot.key : slot.date">
                    <span
                      v-if="slot.kind === 'spacer'"
                      class="report-calendar-spacer"
                      role="gridcell"
                      aria-disabled="true"
                      :data-spacer="slot.position"
                    ></span>
                    <div
                      v-else
                      role="gridcell"
                      class="report-calendar-cell"
                      :class="[
                        `is-${slot.state}`,
                        { 'is-today': slot.isToday, 'is-future': slot.isFuture },
                      ]"
                      :data-date="slot.date"
                      :aria-current="slot.isToday ? 'date' : undefined"
                      :aria-label="slot.ariaLabel"
                    >
                      <span class="report-calendar-num">{{ slot.day }}</span>
                      <span class="report-calendar-mark" aria-hidden="true">
                        <Star v-if="slot.state === 'golden'" :size="12" />
                        <Check v-else-if="slot.state === 'manual'" :size="12" />
                        <span v-else class="report-calendar-dot"></span>
                      </span>
                    </div>
                  </template>
                </div>
              </div>

              <div class="report-calendar-legend" aria-label="日历图例">
                <span class="report-legend-item is-golden">
                  <Star :size="12" aria-hidden="true" />
                  <span>金星学习日</span>
                </span>
                <span class="report-legend-item is-manual">
                  <Check :size="12" aria-hidden="true" />
                  <span>基础签到日</span>
                </span>
                <span class="report-legend-item is-unchecked">
                  <span class="report-calendar-dot" aria-hidden="true"></span>
                  <span>未签到</span>
                </span>
              </div>
            </div>

            <p v-if="checkinSummary.dailyTip" class="report-checkin-tip">
              <Lightbulb :size="14" aria-hidden="true" />
              <span>{{ checkinSummary.dailyTip }}</span>
            </p>

            <CheckinBadgeGrid :badges="checkinSummary.badges" />
          </template>
        </section>
        <DialogueTrajectoryPanel class="no-print" />
        <div v-if="report.diagnosisClosure && report.diagnosisClosure.completedCycles > 0" class="report-closure-strip" data-testid="report-closure-strip">
          <strong>认知诊断与再诊断闭环进展</strong>
          <span>已完成 <AnimatedNumber :value="report.diagnosisClosure.completedCycles" :ready="Boolean(report)" /> 轮学习路径闭环 · 攻克薄弱知识点 <AnimatedNumber :value="report.diagnosisClosure.resolvedWeakPoints" :ready="Boolean(report)" /> 项 · 平均掌握度提升 <AnimatedNumber :value="report.diagnosisClosure.averageGain" :ready="Boolean(report)" decimals="auto" show-plus-sign suffix="%" /></span>
        </div>
        <RevealSection
          v-if="report.srlProcess"
          tag="section"
          class="report-panel srl-process-panel"
          :delay="45"
          data-testid="report-srl-process-panel"
          aria-label="一阶马尔可夫自调节学习过程画像"
        >
          <div class="srl-process-head">
            <div class="srl-process-title-row">
              <h2>自调节学习（SRL）行为流转画像</h2>
              <span class="srl-pattern-badge" :class="srlPatternBadgeClass(report.srlProcess.patternCode)">
                {{ report.srlProcess.patternLabel }}
              </span>
            </div>
            <div class="srl-process-head-right">
              <span class="srl-process-meta">
                共 {{ report.srlProcess.totalActions }} 次学习交互 · 归并 {{ report.srlProcess.episodeCount }} 个连续片段
              </span>
              <button
                v-if="report.srlProcess.recommendedRoute && report.srlProcess.recommendedActionLabel"
                type="button"
                class="button button-outline button-small no-print"
                data-testid="srl-recommended-action-btn"
                @click="goSrlRecommendedRoute(report.srlProcess.recommendedRoute)"
              >
                <span>{{ report.srlProcess.recommendedActionLabel }}</span>
                <ArrowRight :size="13" aria-hidden="true" />
              </button>
            </div>
          </div>

          <p class="srl-process-summary">{{ report.srlProcess.diagnosisSummary }}</p>

          <div class="srl-ratio-strip">
            <span>深度自调节流转占比：<strong>{{ formatRatioPercent(report.srlProcess.deepRegulationRatio) }}</strong></span>
            <span>助教—练习卸载往返占比：<strong>{{ formatRatioPercent(report.srlProcess.aiOffloadingLoopRatio) }}</strong></span>
          </div>

          <div v-if="report.srlProcess.stageCounts?.length" class="srl-stage-pills" role="list" aria-label="六阶段动作占比">
            <article
              v-for="stage in report.srlProcess.stageCounts"
              :key="stage.stageCode"
              role="listitem"
              class="srl-stage-pill"
            >
              <div class="srl-stage-pill-top">
                <strong>{{ stage.stageLabel }}</strong>
                <span class="srl-stage-code">{{ stage.shortCode }}</span>
              </div>
              <div class="srl-stage-pill-metrics">
                <strong>{{ Number(stage.sharePercent ?? 0).toFixed(1) }}%</strong>
                <small>{{ stage.count }} 次</small>
              </div>
              <div class="srl-stage-bar" aria-hidden="true">
                <i :style="{ width: `${Math.min(100, Math.max(0, Number(stage.sharePercent ?? 0)))}%` }"></i>
              </div>
            </article>
          </div>

          <div v-if="report.srlProcess.topTransitions?.length" class="srl-transitions-block">
            <h3>高频一阶马尔可夫状态转移流向 P(S_t+1 | S_t)</h3>
            <div class="srl-transitions-list">
              <div
                v-for="(tr, tIdx) in report.srlProcess.topTransitions"
                :key="`${tr.fromCode}-${tr.toCode}-${tIdx}`"
                class="srl-transition-item"
                :class="{ 'srl-transition-offloading': tr.isOffloadingLoop }"
                :data-testid="tr.isOffloadingLoop ? 'srl-offloading-edge' : undefined"
              >
                <div class="srl-transition-label">
                  <strong>{{ tr.fromLabel }} → {{ tr.toLabel }}</strong>
                  <span v-if="tr.isOffloadingLoop" class="srl-offloading-tag">卸载往返边</span>
                </div>
                <div class="srl-transition-meta">
                  <strong>{{ formatRatioPercent(tr.probability) }}</strong>
                  <small>（{{ tr.count }} 次）</small>
                </div>
              </div>
            </div>
          </div>
          <p class="srl-boundary-note">
            基于周期内无侵入式学习动作时间戳序列构建的一阶状态转移观察性参考，不作为终结性学业评定依据。
          </p>
        </RevealSection>
        <RevealSection
          v-if="report.wrongRemediation"
          tag="section"
          class="report-panel remediation-report"
          :delay="50"
          data-testid="report-wrong-remediation"
        >
          <div ref="remediationPanelRef" class="remediation-panel-inner" :class="{ 'is-chart-in-view': remediationInView }">
            <div class="report-panel-heading">
              <h2>错题闭环消错与高频错因</h2>
              <button type="button" class="text-button" data-testid="report-go-wrong-book" @click="goWrongBook()">
                前往错题本攻克 <ArrowRight :size="14" />
              </button>
            </div>
            <div class="remediation-kpis">
              <article>
                <span>待攻克错题</span>
                <strong><AnimatedNumber :value="report.wrongRemediation.unmasteredCount" :ready="Boolean(report)" :in-view="remediationInView" /></strong>
                <small>点击错题本进入 AI+三元组工作台</small>
              </article>
              <article>
                <span>验证式消错</span>
                <strong><AnimatedNumber :value="report.wrongRemediation.verifiedCount" :ready="Boolean(report)" :in-view="remediationInView" /> / <AnimatedNumber :value="report.wrongRemediation.masteredTotal" :ready="Boolean(report)" :in-view="remediationInView" /></strong>
                <small>累计已掌握中通过变式验证题数</small>
              </article>
              <article>
                <span>本周期消错</span>
                <strong><AnimatedNumber :value="report.wrongRemediation.periodRemediatedCount" :ready="Boolean(report)" :in-view="remediationInView" /></strong>
                <small>近 {{ report.days }} 天新增消错</small>
              </article>
              <article>
                <span>错题消错率</span>
                <strong><AnimatedNumber :value="report.wrongRemediation.remediationRate" :ready="Boolean(report)" :in-view="remediationInView" decimals="auto" suffix="%" /></strong>
                <small>闭环消错占历史错题比例</small>
              </article>
            </div>
            <div v-if="report.wrongRemediation.errorTypeDistribution.length" class="error-type-list">
              <button
                v-for="(errItem, eIdx) in report.wrongRemediation.errorTypeDistribution"
                :key="errItem.errorType"
                type="button"
                class="error-type-item"
                @click="goWrongBook(primaryWeakKnowledgePoint)"
              >
                <div class="error-type-head">
                  <strong>{{ errItem.errorType }}</strong>
                  <span><AnimatedNumber :value="errItem.count" :ready="Boolean(report)" :in-view="remediationInView" suffix=" 题" /></span>
                </div>
                <div class="error-type-progress">
                  <i :style="{ width: Math.round((errItem.count / maxErrorTypeCount) * 100) + '%', '--bar-delay': `${Math.min(eIdx * 45, 270)}ms` }"></i>
                </div>
              </button>
            </div>
            <p v-else class="report-empty">暂无错因剖析记录。</p>
          </div>
        </RevealSection>
        <RevealSection :delay="60">
          <LearningAnalyticsCharts :heatmap-days="reportHeatmapDays" :radar-points="reportRadarPoints" />
        </RevealSection>
        <RevealSection tag="section" class="report-columns" :delay="95">
          <div class="report-panel">
            <div class="report-panel-heading"><h2 id="report-activity-title">每日学习活动</h2><Target :size="18" /></div>
            <div v-if="report.dailyActivity.length" class="report-table-wrap">
              <table class="report-activity" aria-labelledby="report-activity-title">
                <thead><tr><th scope="col">日期</th><th scope="col">答题</th><th scope="col">答对</th><th scope="col">读完</th></tr></thead>
                <tbody><tr v-for="day in report.dailyActivity" :key="day.date"><td>{{ day.date }}</td><td>{{ day.attempts }}</td><td>{{ day.correct }}</td><td>{{ day.readingCompleted }}</td></tr></tbody>
              </table>
            </div>
            <p v-else class="report-empty">当前范围内暂无学习活动。</p>
          </div>
          <div ref="chapterPanelRef" class="report-panel" :class="{ 'is-chart-in-view': chapterInView }">
            <div class="report-panel-heading"><h2>章节阅读进度</h2><BookOpenCheck :size="18" /></div>
            <div v-if="report.chapters.length" class="chapter-list"><article v-for="(chapter, cIdx) in report.chapters" :key="chapter.chapterId"><div><strong>{{ chapter.chapterName }}</strong><span><AnimatedNumber :value="chapter.completedSections" :ready="Boolean(report)" :in-view="chapterInView" /> / <AnimatedNumber :value="chapter.totalSections" :ready="Boolean(report)" :in-view="chapterInView" /></span></div><div class="chapter-progress"><i :style="{ width: (chapter.totalSections ? chapter.completedSections / chapter.totalSections * 100 : 0) + '%', '--bar-delay': `${Math.min(cIdx * 45, 270)}ms` }"></i></div><small>本期完成 <AnimatedNumber :value="chapter.completedInPeriod" :ready="Boolean(report)" :in-view="chapterInView" /> 节</small></article></div>
            <p v-else class="report-empty">当前范围内暂无章节进度。</p>
          </div>
        </RevealSection>
        <RevealSection tag="section" class="report-panel knowledge-report" :delay="125"><div ref="knowledgePanelRef" class="knowledge-panel-inner" :class="{ 'is-chart-in-view': knowledgeInView }"><div class="report-panel-heading"><h2>知识点掌握记录</h2><span>掌握度来自答题统计</span></div><div class="knowledge-report-list"><article v-for="(point, pIdx) in pagedKnowledge" :key="point.pointId"><div class="knowledge-name"><strong>{{ point.pointName }}</strong><span><AnimatedNumber :value="Math.round(point.mastery)" :ready="Boolean(report)" :in-view="knowledgeInView" suffix="%" /></span></div><div class="knowledge-progress"><i :style="{ width: point.mastery + '%', '--bar-delay': `${Math.min(pIdx * 45, 270)}ms` }"></i></div><small>{{ point.correct }} / {{ point.attempts }} 次答对<span v-if="point.dueReviewCount"> · 待复习 {{ point.dueReviewCount }}</span></small><button v-if="point.dueReviewCount || point.mastery < 100" type="button" class="text-button knowledge-wrong-link" @click="goWrongBook(point.pointName)">攻克相关错题 <ArrowRight :size="13" /></button></article></div><nav v-if="totalKnowledgePages > 1" class="report-knowledge-pagination no-print" data-testid="report-knowledge-pagination" aria-label="知识点掌握记录分页"><div class="report-page-btns"><button type="button" class="button button-outline button-small" :disabled="knowledgePage <= 1" data-testid="report-knowledge-prev" @click="knowledgePage = Math.max(1, knowledgePage - 1)"><ChevronLeft :size="14" />上一页</button><button type="button" class="button button-outline button-small" :disabled="knowledgePage >= totalKnowledgePages" data-testid="report-knowledge-next" @click="knowledgePage = Math.min(totalKnowledgePages, knowledgePage + 1)">下一页<ChevronRight :size="14" /></button></div><div class="report-page-meta"><span>第 {{ knowledgePage }} / {{ totalKnowledgePages }} 页 · 共 {{ report.knowledge.length }} 个知识点</span><select v-model.number="knowledgePageSize" aria-label="每页显示知识点数" data-testid="report-knowledge-page-size"><option :value="10">10 条/页</option><option :value="20">20 条/页</option><option :value="40">40 条/页</option></select></div></nav></div></RevealSection>
      </div>
    </AsyncContentBoundary>
  </div>
</template>

<style scoped>
.report-page{font-variant-numeric:tabular-nums}
.report-actions,.report-controls,.report-controls label,.report-panel-heading{display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px}
.report-mode-tabs{display:inline-flex;align-items:center;gap:4px;padding:3px;background:var(--surface-soft);border:1px solid var(--border-default);border-radius:var(--radius-sm)}
.report-mode-btn{display:inline-flex;align-items:center;gap:5px;min-height:var(--control-height-small);padding:4px 12px;border:0;border-radius:var(--radius-xs);background:transparent;color:var(--text-muted);font:inherit;font-size:13px;font-weight:500;cursor:pointer;transition:background var(--motion),color var(--motion)}
.report-mode-btn:hover{color:var(--text)}
.report-mode-btn.active{background:var(--surface);color:var(--accent-strong);font-weight:600;box-shadow:var(--shadow-xs)}
.report-controls{padding:12px 16px;background:var(--surface-tint);border-radius:var(--radius-md);color:var(--text-muted);font-size:13px}
.report-controls select{min-height:var(--control-height-small)}
.report-period{margin-left:auto;font-size:12px}
.report-kpis,.report-panel{min-width:0;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--card-radius);box-shadow:var(--shadow-xs)}
.report-kpis{display:grid;grid-template-columns:repeat(4,minmax(0,1fr))}
.report-kpis article{display:grid;align-content:start;gap:4px;min-width:0;padding:16px;border-inline-end:1px solid var(--border-soft)}
.report-kpis article:last-child{border-inline-end:0}
.report-kpis span,.report-empty,.report-panel-heading span,.chapter-list small,.knowledge-report small{color:var(--text-muted);font-size:13px}
.report-kpis strong{font-size:24px;line-height:1.35;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.report-kpis small{color:var(--text-muted);font-size:12px}
.report-columns{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px}
.report-panel{padding:var(--card-padding)}
.report-panel-heading{justify-content:space-between;margin-bottom:12px;color:var(--accent)}
.report-panel-heading h2{margin:0;color:var(--text);font-size:16px}
.report-table-wrap{overflow-x:auto}
.report-activity{width:100%;min-width:320px;border-collapse:collapse}
.report-activity :is(th,td):not(:first-child){text-align:right}
.chapter-list,.knowledge-report-list{display:grid;gap:12px 20px}
.chapter-list article,.knowledge-report-list article{display:grid;gap:6px;min-width:0}
.chapter-list article>div:first-child,.knowledge-name{display:flex;justify-content:space-between;gap:8px;min-width:0;color:var(--text);font-size:14px;overflow-wrap:anywhere}
.chapter-list article>div:first-child strong,.knowledge-name strong{min-width:0;overflow-wrap:anywhere}
.chapter-progress,.knowledge-progress{height:5px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.chapter-progress i,.knowledge-progress i{display:block;height:100%;background:var(--accent);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms),width 520ms var(--ease-out-expo)}
.is-chart-in-view .chapter-progress i,.is-chart-in-view .knowledge-progress i{transform:scaleX(1)}
.knowledge-panel-inner{display:grid;min-width:0}
.knowledge-report-list{grid-template-columns:repeat(2,minmax(0,1fr))}
.report-closure-strip{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 16px;padding:12px 16px;background:var(--accent-soft);border-radius:var(--radius-md);color:var(--accent-strong);font-size:13px;overflow-wrap:anywhere}
.report-streak-strip{display:grid;gap:10px;padding:12px 16px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md)}
.report-streak-head{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 16px;font-size:13px;color:var(--text-muted);font-variant-numeric:tabular-nums}
.report-streak-title{display:inline-flex;align-items:center;gap:6px;color:var(--accent-strong);font-weight:600}
.report-streak-metrics{display:flex;align-items:center;flex-wrap:wrap;gap:8px 18px}
.report-streak-metrics strong{color:var(--text);font-size:14px}
.report-streak-track{height:6px;overflow:hidden;border-radius:var(--radius-pill);background:var(--surface-tint)}
.report-streak-track i{display:block;width:100%;height:100%;border-radius:inherit;background:var(--accent);transform-origin:left center;transition:transform 420ms var(--ease-out-expo)}
.report-exam-pill{display:inline-flex;align-items:center;padding:2px 9px;border-radius:var(--radius-pill);background:var(--warning-soft);color:var(--warning-strong);font-size:12px;font-weight:600;white-space:nowrap}
.report-goal-panel{display:flex;align-items:center;flex-wrap:wrap;gap:10px 14px;padding-top:10px;border-top:1px solid var(--border-soft);font-size:12px;color:var(--text-muted)}
.report-goal-panel label{display:inline-flex;align-items:center;gap:6px}
.report-goal-panel :is(select,input){min-height:30px;padding:2px 8px;font-size:12px}
.report-checkin-section{display:grid;gap:14px;min-width:0}
.report-checkin-head{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px 16px}
.report-checkin-title{display:inline-flex;align-items:center;gap:8px;margin:0;color:var(--text);font-size:16px;font-weight:650}
.report-checkin-title svg{color:var(--accent)}
.report-checkin-stats{display:flex;align-items:center;flex-wrap:wrap;gap:6px 8px}
.report-checkin-stat{display:inline-flex;align-items:center;gap:4px;padding:2px 9px;border-radius:var(--radius-pill);font-size:12px;font-weight:600;font-variant-numeric:tabular-nums;color:var(--text-muted);background:var(--surface-soft);border:1px solid var(--border-soft);white-space:nowrap}
.report-checkin-stat.is-accent{color:var(--accent-strong);background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 24%,transparent)}
.report-checkin-stat.is-golden{color:var(--warning-strong);background:var(--warning-soft);border-color:color-mix(in srgb,var(--warning) 36%,transparent)}
.report-calendar-box{display:grid;gap:10px;padding:14px;background:var(--surface-soft);border:1px solid var(--border-soft);border-radius:var(--radius-md);min-width:0}
.report-calendar-bar{display:flex;align-items:center;justify-content:center;gap:16px}
.report-month-label{color:var(--text);font-size:14px;font-weight:650;font-variant-numeric:tabular-nums}
.report-month-btn{display:grid;place-items:center;width:30px;height:30px;padding:0;color:var(--text-muted);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-sm);cursor:pointer;transition:color var(--motion),border-color var(--motion),background-color var(--motion)}
.report-month-btn:hover:not(:disabled){color:var(--accent-strong);background:var(--accent-soft);border-color:var(--border-focus)}
.report-month-btn:disabled{opacity:0.45;cursor:not-allowed}
.report-calendar-grid{display:grid;gap:6px;min-width:0}
.report-calendar-week{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:6px;min-width:0}
.report-calendar-weekday{text-align:center;color:var(--text-subtle);font-size:12px;font-weight:600;padding:2px 0}
.report-calendar-spacer{min-width:0}
.report-calendar-cell{display:grid;justify-items:center;align-content:center;gap:3px;min-width:0;min-height:42px;padding:5px 4px;border-radius:var(--radius-sm);background:var(--surface);border:1px solid var(--border-soft);color:var(--text-subtle);font-variant-numeric:tabular-nums}
.report-calendar-cell.is-future{background:transparent;border-style:dashed}
.report-calendar-cell.is-manual{color:var(--accent-strong);background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 28%,transparent)}
.report-calendar-cell.is-golden{color:var(--warning-strong);background:var(--warning-soft);border-color:color-mix(in srgb,var(--warning) 36%,transparent)}
.report-calendar-cell.is-today{border-color:var(--accent);box-shadow:inset 0 0 0 1px var(--accent)}
.report-calendar-num{font-size:12px;font-weight:600;line-height:1.2}
.report-calendar-mark{display:grid;place-items:center;height:14px}
.report-calendar-dot{width:5px;height:5px;border-radius:var(--radius-pill);background:var(--border-strong);opacity:0.6}
.report-calendar-legend{display:flex;align-items:center;flex-wrap:wrap;gap:12px;padding-top:6px;border-top:1px solid var(--border-soft)}
.report-legend-item{display:inline-flex;align-items:center;gap:5px;font-size:12px;color:var(--text-muted)}
.report-legend-item.is-golden svg{color:var(--warning-strong)}
.report-legend-item.is-manual svg{color:var(--accent-strong)}
.report-checkin-tip{display:flex;align-items:flex-start;gap:6px;margin:0;color:var(--text-muted);font-size:12px;line-height:1.5;overflow-wrap:anywhere}
.report-checkin-tip svg{flex:none;margin-top:2px;color:var(--warning)}
.remediation-report,.remediation-panel-inner{display:grid;gap:14px;min-width:0}
.remediation-kpis{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px}
.remediation-kpis article{display:grid;gap:4px;padding:12px;border-radius:var(--radius-sm);background:var(--surface-soft);border:1px solid var(--border-soft)}
.remediation-kpis span,.remediation-kpis small{color:var(--text-muted);font-size:12px}
.remediation-kpis strong{font-size:20px;line-height:1.3;color:var(--text);font-variant-numeric:tabular-nums}
.error-type-list{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:10px}
.error-type-item{display:grid;gap:6px;padding:10px 12px;border-radius:var(--radius-sm);border:1px solid var(--border-soft);background:var(--surface-soft);text-align:left;cursor:pointer;transition:border-color 160ms ease}
.error-type-item:hover{border-color:var(--accent)}
.error-type-head{display:flex;justify-content:space-between;gap:8px;font-size:13px;color:var(--text)}
.error-type-progress{height:5px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.error-type-progress i{display:block;height:100%;background:var(--danger);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms),width 520ms var(--ease-out-expo)}
.is-chart-in-view .error-type-progress i{transform:scaleX(1)}
.knowledge-wrong-link{justify-self:start;font-size:12px;padding:0}
.srl-process-panel{display:grid;gap:12px;min-width:0}
.srl-process-head{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 16px}
.srl-process-title-row,.srl-process-head-right{display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px}
.srl-process-title-row h2{margin:0;color:var(--text);font-size:16px}
.srl-pattern-badge{display:inline-flex;align-items:center;padding:3px 10px;border-radius:var(--radius-pill);font-size:12px;font-weight:600}
.srl-pattern-badge-positive{color:var(--accent-strong);background:var(--accent-soft)}
.srl-pattern-badge-warning{color:var(--warning-strong);background:var(--warning-soft)}
.srl-pattern-badge-neutral{color:var(--text-muted);background:var(--surface-tint)}
.srl-process-meta,.srl-boundary-note{margin:0;color:var(--text-muted);font-size:12px}
.srl-process-summary{margin:0;color:var(--text);font-size:13px;line-height:1.6}
.srl-ratio-strip{display:flex;align-items:center;flex-wrap:wrap;gap:8px 20px;padding:8px 12px;background:var(--surface-soft);border:1px solid var(--border-soft);border-radius:var(--radius-sm);color:var(--text-muted);font-size:12px}
.srl-ratio-strip strong{color:var(--text);font-size:13px}
.srl-stage-pills{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));gap:10px}
.srl-stage-pill{display:grid;gap:6px;min-width:0;padding:10px 12px;background:var(--surface-soft);border:1px solid var(--border-soft);border-radius:var(--radius-sm)}
.srl-stage-pill-top{display:flex;align-items:center;justify-content:space-between;gap:6px;font-size:12px;color:var(--text)}
.srl-stage-code{padding:1px 6px;border-radius:var(--radius-pill);background:var(--surface);border:1px solid var(--border-soft);color:var(--accent-strong);font-family:var(--font-mono);font-size:12px;font-weight:600}
.srl-stage-pill-metrics{display:flex;align-items:baseline;justify-content:space-between;gap:6px}
.srl-stage-pill-metrics strong{font-size:16px;color:var(--text)}
.srl-stage-pill-metrics small{font-size:12px;color:var(--text-muted)}
.srl-stage-bar{height:5px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.srl-stage-bar i{display:block;height:100%;background:var(--accent);border-radius:inherit}
.srl-transitions-block{display:grid;gap:8px}
.srl-transitions-block h3{margin:0;color:var(--text-muted);font-size:13px;font-weight:600}
.srl-transitions-list{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:8px}
.srl-transition-item{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:8px 12px;background:var(--surface-soft);border:1px solid var(--border-soft);border-radius:var(--radius-sm);font-size:13px}
.srl-transition-offloading{background:var(--warning-soft);border-color:color-mix(in srgb,var(--warning) 36%,var(--border-soft))}
.srl-transition-label{display:flex;align-items:center;flex-wrap:wrap;gap:6px;min-width:0;color:var(--text)}
.srl-offloading-tag{padding:1px 7px;border-radius:var(--radius-pill);background:var(--surface);color:var(--warning-strong);font-size:12px;font-weight:600}
.srl-transition-meta{display:inline-flex;align-items:baseline;gap:4px;flex-shrink:0;color:var(--text)}
.srl-transition-meta small{color:var(--text-muted);font-size:12px}
@media(max-width:1080px){.srl-stage-pills{grid-template-columns:repeat(3,minmax(0,1fr))}}
@media(max-width:620px){.srl-stage-pills{grid-template-columns:repeat(2,minmax(0,1fr))}.report-calendar-box{padding:10px}.report-calendar-grid,.report-calendar-week{gap:4px}.report-calendar-cell{min-height:38px;padding:4px 2px}}
.report-knowledge-pagination{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px 16px;margin-top:14px;padding-top:12px;border-top:1px solid var(--border-soft)}
.report-page-btns,.report-page-meta{display:inline-flex;align-items:center;flex-wrap:wrap;gap:8px}
.report-page-meta{color:var(--text-muted);font-size:13px}
.report-page-meta select{min-height:32px;padding:0 26px 0 10px;font-size:13px}
@media(max-width:900px){.remediation-kpis{grid-template-columns:repeat(2,minmax(0,1fr))}.report-kpis{grid-template-columns:repeat(2,minmax(0,1fr))}.report-kpis article:nth-child(2){border-inline-end:0}.report-kpis article:nth-child(n+3){border-top:1px solid var(--border-soft)}}
@media(max-width:700px){.report-columns,.knowledge-report-list{grid-template-columns:1fr}.report-period{width:100%;margin-left:0}.report-panel{padding:var(--card-padding)}.report-activity :is(th,td){padding-inline:8px}}
@media(max-width:460px){.remediation-kpis,.report-kpis{grid-template-columns:1fr}.report-kpis article{border-inline-end:0}.report-kpis article+article{border-top:1px solid var(--border-soft)}}
@media(prefers-reduced-motion:reduce){.chapter-progress i,.knowledge-progress i,.error-type-progress i,.report-streak-track i{transform:none;transition:none}.error-type-item{transition:none}}
@media print{
  .no-print{display:none}
  .report-kpis,.report-panel,.report-streak-strip,.report-checkin-section{box-shadow:none;break-inside:avoid}
  .report-calendar-box,.report-calendar-cell{box-shadow:none;border-color:var(--border-default)}
  .report-page{gap:12px}
}
</style>
