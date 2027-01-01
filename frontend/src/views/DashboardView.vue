<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref } from 'vue'
import { Activity, ArrowUpRight, Award, BookOpen, BrainCircuit, CalendarCheck, Check, CircleCheck, Clock3, Flame, Lightbulb, Network, RotateCcw, Sparkles, Star } from '@lucide/vue'
import { useCheckinState } from '../composables/useCheckinState'
import { useLearningMetrics, weeklyActivity } from '../composables/useLearningMetrics'
import { useInViewOnce } from '../composables/useInViewOnce'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import MetricTile from '../components/MetricTile.vue'
import SectionHeading from '../components/SectionHeading.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
const LearningAnalyticsCharts = defineAsyncComponent(() => import('../components/LearningAnalyticsCharts.vue'))
import DashboardOnboardingCard from '../components/DashboardOnboardingCard.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import CycleExpandCards from '../components/CycleExpandCards.vue'
import RevealSection from '../components/RevealSection.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import { vReveal } from '../directives/vReveal'
import { courseHref, readLastLearningContext, practiceHref } from '../domain/learningContext'
import { computeStudyStreak, daysUntilExam, readStudyGoalPrefs } from '../domain/studyStreak'
import {
  clampMasteryPercent,
  effectiveMasteryPercent,
  normalizeReviewUrgency,
  peakMasteryPercent,
  retentionAlertLabel,
  RETENTION_RULE_SUMMARY,
} from '../domain/masteryRetention'

const { points, overview, dueReviewCount, dueFlashcardCount, loading, refreshing, error, reload } = useLearningMetrics()
const checkin = useCheckinState()
const checkinSummary = computed(() => checkin.summary.value)
const checkinBtnText = computed(() => {
  if (checkin.submitting.value) return '签到中…'
  if (!checkinSummary.value?.checkedInToday) return '立即签到 +5'
  return checkinSummary.value.qualifiedToday ? '金星已完成' : '今日已签'
})
const checkinNextRemaining = computed(() => {
  const next = checkinSummary.value?.nextBadge
  if (!next) return 0
  return Math.max(0, Number(next.progressTarget) - Number(next.progressCurrent))
})
function weekDayAriaLabel(day: { date: string; label: string; checkedIn: boolean; studyQualified: boolean; isToday: boolean }): string {
  const parts = [`周${day.label}（${day.date}）`]
  if (day.isToday) parts.push('今天')
  if (day.studyQualified) parts.push('金星学习日')
  else if (day.checkedIn) parts.push('基础签到日')
  else parts.push('未签到')
  return parts.join('，')
}
const loopPendingReviewCount = computed(() => Math.max(0, Number(overview.value?.wrongCount || 0)) + Math.max(0, Number(dueReviewCount?.value || 0)) + Math.max(0, Number(dueFlashcardCount?.value || 0)))
const now = ref(new Date())
let clock: ReturnType<typeof setInterval> | undefined
onMounted(() => { clock = setInterval(() => { now.value = new Date() }, 60_000) })
onBeforeUnmount(() => clearInterval(clock))
const completion = computed(() => overview.value && overview.value.completed > 0 && Number.isFinite(overview.value.mastery)
  ? Math.max(0, Math.min(100, overview.value.mastery)) : null)
const cumulativeAccuracy = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return 0
  return Math.min(100, Math.max(0, Math.round(Number(overview.value.accuracy) || 0)))
})
const weeklySharePct = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return 0
  return Math.min(100, Math.max(0, Math.round((weeklyTotal.value * 100) / overview.value.completed)))
})
const totalMetricDetail = computed(() => {
  if (!overview.value) return '等待服务端统计'
  if (overview.value.completed <= 0) return '尚无答题记录'
  return `近 7 天占 ${weeklySharePct.value}%`
})
const wrongBadgeText = computed(() => {
  if (!overview.value) return ''
  return overview.value.wrongCount > 0 ? '待处理' : '已清零'
})
const wrongBadgeTone = computed<'neutral' | 'accent' | 'warning'>(() => {
  if (!overview.value) return 'neutral'
  return overview.value.wrongCount > 0 ? 'warning' : 'accent'
})
const masteryEffectiveVal = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return null
  return clampMasteryPercent(overview.value.effectiveMastery) ?? completion.value ?? 0
})
const masteryPeakVal = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return null
  return clampMasteryPercent(overview.value.peakMastery) ?? completion.value ?? 0
})
const masteryBadgeInfo = computed<{ text: string; tone: 'neutral' | 'accent' | 'warning' | 'danger' }>(() => {
  if (!overview.value || overview.value.completed <= 0) return { text: '', tone: 'neutral' }
  const urgency = normalizeReviewUrgency(overview.value)
  if (urgency === 'DUE') return { text: '遗忘预警', tone: 'danger' }
  if (urgency === 'FADING') return { text: '待巩固', tone: 'warning' }
  return { text: '保持良好', tone: 'accent' }
})
const masteryFooterText = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return '尚无练习记录'
  const daysSince = overview.value.daysSinceLastPractice
  if (typeof daysSince === 'number' && daysSince > 0) return `已隔 ${daysSince} 天`
  return '近期保持练习'
})
const masteryRangeLabel = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return '完成练习后生成保持度曲线'
  return `当前保持 ${masteryEffectiveVal.value ?? 0}% · 历史峰值 ${masteryPeakVal.value ?? 0}%`
})
const masteryDetail = computed(() => {
  if (!overview.value || overview.value.completed <= 0) return '练习记录统计，不代表课程完成度'
  const effective = clampMasteryPercent(overview.value.effectiveMastery)
  const peak = clampMasteryPercent(overview.value.peakMastery)
  if (effective === null && peak === null) return '练习记录统计，不代表课程完成度'
  const effectiveLabel = effective ?? completion.value ?? 0
  const peakLabel = peak ?? completion.value ?? 0
  const alert = retentionAlertLabel(overview.value)
  return `当前保持 ${effectiveLabel}% · 历史峰值 ${peakLabel}%${alert ? ' · ' + alert : ''}`
})
const milestones = computed(() => points.value.slice(0, 3).map((point, index) => {
  const hasScore = typeof point.effectiveMastery === 'number' || typeof point.mastery === 'number'
  return {
    id: point.id,
    courseId: point.courseId,
    title: point.name,
    entity: point.graphEntity,
    text: point.graphEntity,
    progress: hasScore ? effectiveMasteryPercent(point) : null,
    peakProgress: hasScore ? peakMasteryPercent(point) : null,
    alertText: retentionAlertLabel(point),
    urgency: normalizeReviewUrgency(point),
    color: ['mint', 'coral', 'sky'][index],
    icon: [BrainCircuit, Network, BookOpen][index],
  }
}))
const atRiskPoints = computed(() =>
  points.value
    .map(point => ({
      point,
      alertText: retentionAlertLabel(point),
      urgency: normalizeReviewUrgency(point),
      effective: effectiveMasteryPercent(point),
      peak: peakMasteryPercent(point),
    }))
    .filter(item => Boolean(item.alertText))
    .slice(0, 3),
)
const focusPoints = computed(() =>
  points.value.slice(0, 6).map((point, index) => ({
    id: point.id,
    courseId: point.courseId,
    name: point.name,
    entity: point.graphEntity,
    effective: effectiveMasteryPercent(point),
    peak: peakMasteryPercent(point),
    alertText: retentionAlertLabel(point),
    urgency: normalizeReviewUrgency(point),
    daysSinceLastPractice: point.daysSinceLastPractice ?? 0,
    color: ['mint', 'coral', 'sky'][index % 3],
    icon: [BrainCircuit, Network, BookOpen][index % 3],
  })),
)
const days = computed(() => weeklyActivity(overview.value?.activity || [], now.value))
const radarPoints = computed(() =>
  points.value.map((point) => ({
    name: point.name,
    value: effectiveMasteryPercent(point),
  })),
)
const weeklyTotal = computed(() => days.value.reduce((sum, day) => sum + day.count, 0))
const weeklyPeakCount = computed(() => Math.max(...days.value.map(day => day.count), 0))
const weeklyFooterText = computed(() => {
  if (!overview.value) return '答题记录暂不可用'
  if (overview.value.completed === 0) return '尚无答题记录'
  return weeklyPeakCount.value > 0 ? `峰值 ${weeklyPeakCount.value} 题/日` : '近七天暂无提交'
})
const goalPrefsVersion = ref(0)
const studyGoalPrefs = computed(() => {
  void goalPrefsVersion.value
  return readStudyGoalPrefs()
})
const streak = computed(() => computeStudyStreak(overview.value?.activity || [], now.value, studyGoalPrefs.value.weeklyGoalDays))
const examCountdownDays = computed(() => daysUntilExam(studyGoalPrefs.value.examDate, now.value))
const maxActivity = computed(() => Math.max(...days.value.map(day => day.count), 1))
const lastContext = ref(readLastLearningContext())
const nextPoint = computed(() => points.value.find(point => (point.mastery ?? 0) < 60) || points.value[0])
const lastLearningHref = computed(() => lastContext.value ? courseHref(lastContext.value) : { path: '/courses' })
const nextPracticeHref = computed(() => nextPoint.value ? practiceHref({ knowledgePointId: nextPoint.value.id, courseId: nextPoint.value.courseId, entity: nextPoint.value.graphEntity }) : { path: '/practice' })
const focusWrapRef = ref<HTMLElement | null>(null)
const learningSectionRef = ref<HTMLElement | null>(null)
const activitySectionRef = ref<HTMLElement | null>(null)
const { inView: focusInView } = useInViewOnce(focusWrapRef, { threshold: 0.2 })
const { inView: learningInView } = useInViewOnce(learningSectionRef, { threshold: 0.2 })
const { inView: activityInView } = useInViewOnce(activitySectionRef, { threshold: 0.2 })

function currentOnboardingStorageKey(): string {
  try {
    const uid = localStorage.getItem('slp-user-id') || 'guest'
    return `slp:onboarding-dismissed:${uid}`
  } catch {
    return 'slp:onboarding-dismissed:guest'
  }
}
function readOnboardingDismissed(): boolean {
  try {
    return localStorage.getItem(currentOnboardingStorageKey()) === '1'
  } catch {
    return false
  }
}
const onboardingDismissed = ref(readOnboardingDismissed())
const onboardingSessionActive = ref(false)
const showOnboarding = computed(() =>
  !onboardingDismissed.value &&
  !loading.value &&
  !error.value &&
  Boolean(overview.value) &&
  (overview.value!.completed === 0 || onboardingSessionActive.value),
)
function dismissOnboarding() {
  onboardingDismissed.value = true
  onboardingSessionActive.value = false
  try {
    localStorage.setItem(currentOnboardingStorageKey(), '1')
  } catch {
    // 忽略受限存储异常
  }
}
function onDashboardSessionChanged() {
  onboardingSessionActive.value = false
  onboardingDismissed.value = readOnboardingDismissed()
  refreshContext()
  try {
    if (localStorage.getItem('slp-access-token')) {
      void reload()
    }
  } catch {
    // 忽略受限存储异常
  }
}

function onStudyGoalChanged() {
  goalPrefsVersion.value += 1
}
function refreshContext() { lastContext.value = readLastLearningContext() }
onMounted(() => {
  void checkin.refresh()
  window.addEventListener('learning:changed', refreshContext)
  window.addEventListener('session:changed', onDashboardSessionChanged)
  window.addEventListener('study-goal:changed', onStudyGoalChanged)
})
onBeforeUnmount(() => {
  window.removeEventListener('learning:changed', refreshContext)
  window.removeEventListener('session:changed', onDashboardSessionChanged)
  window.removeEventListener('study-goal:changed', onStudyGoalChanged)
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal title="学习概览" description="今日学习进度、掌握保持与待复习入口">
      <RouterLink class="button button-outline" to="/tutor"><Sparkles :size="16" />问问 AI 助教</RouterLink>
    </SectionHeading>
    <StaggerGroup tag="section" class="metric-grid dash-metric-grid" :step-ms="45" :max-delay-ms="180" aria-label="学习统计" :aria-busy="loading || refreshing">
      <MetricTile
        label="累计答题"
        :value="overview?.completed ?? '—'"
        :detail="totalMetricDetail"
        tone="green"
        :badge="overview && overview.completed > 0 ? `正确率 ${cumulativeAccuracy}%` : ''"
        badge-tone="accent"
        to="/practice"
        action-label="去练习"
      >
        <template #icon><CircleCheck :size="16" /></template>
        <template #value><AnimatedNumber :value="overview?.completed ?? null" :ready="Boolean(overview)" suffix=" 次" /></template>
        <template #visual>
          <div class="dash-kpi-meter">
            <div class="dash-kpi-meter-meta">
              <span>累计正确率</span>
              <span>{{ overview && overview.completed > 0 ? `${cumulativeAccuracy}%` : '—' }}</span>
            </div>
            <div
              class="dash-kpi-track"
              role="progressbar"
              aria-label="累计答题正确率"
              aria-valuemin="0"
              aria-valuemax="100"
              :aria-valuenow="cumulativeAccuracy"
            >
              <span class="dash-kpi-fill is-accent" :style="{ width: `${overview && overview.completed > 0 ? cumulativeAccuracy : 0}%` }"></span>
            </div>
          </div>
        </template>
      </MetricTile>

      <MetricTile
        label="待复习错题"
        :value="overview?.wrongCount ?? '—'"
        detail="个人未掌握错题"
        tone="orange"
        :badge="wrongBadgeText"
        :badge-tone="wrongBadgeTone"
        to="/review"
        action-label="去复习"
      >
        <template #icon><RotateCcw :size="16" /></template>
        <template #value><AnimatedNumber :value="overview?.wrongCount ?? null" :ready="Boolean(overview)" suffix=" 道" /></template>
        <template #visual>
          <div class="dash-kpi-chips">
            <template v-if="overview && (overview.wrongCount > 0 || dueReviewCount > 0 || dueFlashcardCount > 0)">
              <span class="dash-kpi-chip is-warning">到期复习 {{ dueReviewCount }}</span>
              <span class="dash-kpi-chip">闪卡待复 {{ dueFlashcardCount }}</span>
            </template>
            <span v-else-if="overview" class="dash-kpi-chip is-accent">复习队列已清空</span>
            <span v-else class="dash-kpi-chip">等待错题记录</span>
          </div>
        </template>
      </MetricTile>

      <MetricTile
        label="近七天答题"
        :value="overview ? weeklyTotal + ' 题' : '—'"
        :detail="weeklyFooterText"
        tone="blue"
        :badge="overview ? `活跃 ${streak.activeDaysInWeek}/7 天` : ''"
        badge-tone="info"
        to="/learning-report"
        action-label="看报告"
      >
        <template #icon><Activity :size="16" /></template>
        <template #value><AnimatedNumber :value="overview ? weeklyTotal : null" :ready="Boolean(overview)" suffix=" 题" /></template>
        <template #visual>
          <div class="dash-kpi-spark" role="img" :aria-label="`近七天每日答题趋势，合计 ${weeklyTotal} 题`">
            <span
              v-for="(day, idx) in days"
              :key="day.key"
              class="dash-kpi-spark-bar"
              :class="{ 'is-empty': day.count === 0, 'is-today': idx === 6 && day.count > 0 }"
              :style="{ height: day.count > 0 ? `${Math.max(24, Math.round((day.count / maxActivity) * 100))}%` : '18%' }"
              :title="`${day.key}：${day.count} 题`"
            ></span>
          </div>
        </template>
      </MetricTile>

      <MetricTile
        label="记录掌握度"
        :value="completion === null ? '—' : completion + '%'"
        :detail="masteryFooterText"
        tone="green"
        :badge="masteryBadgeInfo.text"
        :badge-tone="masteryBadgeInfo.tone"
        to="/mastery-map"
        action-label="看图谱"
        :title="masteryDetail"
      >
        <template #icon><BrainCircuit :size="16" /></template>
        <template #value><AnimatedNumber :value="completion" :ready="completion !== null" suffix="%" /></template>
        <template #visual>
          <div class="dash-kpi-meter">
            <div class="dash-kpi-meter-meta">
              <span class="dash-kpi-range-text">{{ masteryRangeLabel }}</span>
            </div>
            <div
              class="dash-kpi-track is-dual"
              role="progressbar"
              aria-label="当前记忆保持度"
              aria-valuemin="0"
              aria-valuemax="100"
              :aria-valuenow="masteryEffectiveVal ?? 0"
            >
              <span class="dash-kpi-fill-peak" :style="{ width: `${masteryPeakVal ?? 0}%` }"></span>
              <span class="dash-kpi-fill is-accent" :style="{ width: `${masteryEffectiveVal ?? 0}%` }"></span>
            </div>
          </div>
        </template>
      </MetricTile>
    </StaggerGroup>
    <div v-if="error" class="inline-notice" role="alert"><span class="notice-dot"></span>{{ error }}<button class="text-button" :disabled="loading || refreshing" @click="reload()">重试</button></div>
    <DashboardOnboardingCard
      v-if="showOnboarding"
      :points="points"
      @session-started="onboardingSessionActive = true"
      @dismiss="dismissOnboarding"
    />
    <RevealSection
      v-if="checkinSummary || checkin.loading.value || checkin.error.value"
      tag="section"
      class="content-section dash-checkin-card"
      :delay="30"
      data-testid="dashboard-checkin-card"
      aria-label="每日签到与积分"
    >
      <div class="dash-checkin-head">
        <div class="dash-checkin-title-group">
          <span class="dash-checkin-icon" aria-hidden="true">
            <CalendarCheck :size="18" />
          </span>
          <div class="dash-checkin-title-copy">
            <h2>每日签到</h2>
            <div v-if="checkinSummary" class="dash-checkin-badges">
              <span class="dash-checkin-pill">
                <Flame :size="13" aria-hidden="true" />
                <span>连续签到 {{ checkinSummary.currentStreak }} 天</span>
              </span>
              <span class="dash-checkin-pill is-accent">
                <Award :size="13" aria-hidden="true" />
                <span>累计 {{ checkinSummary.totalPoints }} 积分</span>
              </span>
            </div>
          </div>
        </div>
        <button
          v-if="checkinSummary"
          type="button"
          class="button dash-checkin-btn"
          :class="checkinSummary.checkedInToday ? 'button-outline' : 'button-dark'"
          data-testid="dashboard-checkin-btn"
          :disabled="checkinSummary.checkedInToday || checkin.submitting.value"
          @click="checkin.checkInToday()"
        >
          <span v-if="checkin.submitting.value" class="button-spinner" aria-hidden="true"></span>
          <Star v-else-if="checkinSummary.qualifiedToday" :size="14" aria-hidden="true" />
          <Check v-else-if="checkinSummary.checkedInToday" :size="14" aria-hidden="true" />
          <span>{{ checkinBtnText }}</span>
        </button>
      </div>

      <div v-if="checkin.error.value" class="inline-notice" role="alert">
        <span class="notice-dot"></span>{{ checkin.error.value }}
        <button class="text-button" :disabled="checkin.loading.value" @click="checkin.refresh()">重试</button>
      </div>

      <div v-if="checkin.loading.value && !checkinSummary" class="loading-row" role="status">
        <span class="spinner" aria-hidden="true"></span>
        <span>正在读取签到记录…</span>
      </div>

      <template v-else-if="checkinSummary">
        <p class="dash-checkin-hint">
          <template v-if="checkinSummary.qualifiedToday">今日已点亮金星，学习进度与 +{{ checkinSummary.todayPointsEarned }} 积分已记录。</template>
          <template v-else>完成 1 节阅读 / 3 题练习 / 1 次复习 / 1 次闪卡即可点亮金星再 +10 分</template>
        </p>

        <ul v-if="checkinSummary.weekDays.length" class="dash-week-strip" aria-label="本周 7 天签到进度">
          <li
            v-for="day in checkinSummary.weekDays"
            :key="day.date"
            class="dash-week-cell"
            :class="{
              'is-golden': day.studyQualified,
              'is-manual': day.checkedIn && !day.studyQualified,
              'is-today': day.isToday,
            }"
            :aria-current="day.isToday ? 'date' : undefined"
            :aria-label="weekDayAriaLabel(day)"
          >
            <span class="dash-week-label">{{ day.label }}</span>
            <span class="dash-week-mark" aria-hidden="true">
              <Star v-if="day.studyQualified" :size="13" />
              <Check v-else-if="day.checkedIn" :size="13" />
              <span v-else class="dash-week-dot"></span>
            </span>
          </li>
        </ul>

        <div v-if="checkinSummary.nextBadge || checkinSummary.dailyTip" class="dash-checkin-meta">
          <span v-if="checkinSummary.nextBadge" class="dash-checkin-next">
            距「{{ checkinSummary.nextBadge.name }}」还差 {{ checkinNextRemaining }}
          </span>
          <span v-if="checkinSummary.dailyTip" class="dash-checkin-tip">
            <Lightbulb :size="13" aria-hidden="true" />
            <span>{{ checkinSummary.dailyTip }}</span>
          </span>
        </div>
      </template>
    </RevealSection>
    <RevealSection tag="section" class="dashboard-hero" :delay="45" aria-label="课程学习概览">
      <div class="section-title-row"><h2>快捷继续学习</h2><RouterLink class="text-button" to="/knowledge">探索关系 <ArrowUpRight :size="16" /></RouterLink></div>
      <section class="learning-next-strip dash-loop-strip" data-testid="dashboard-loop-strip" aria-label="四步学习闭环导览">
        <RouterLink class="learning-next-card next-primary" :to="lastLearningHref"><span class="next-icon"><BookOpen :size="17" /></span><span><small>01 · 学读与图谱</small><strong>{{ lastContext ? '回到上次阅读的小节' : '选择课程开始阅读' }}</strong></span><ArrowUpRight :size="16" /></RouterLink>
        <RouterLink class="learning-next-card" :to="{ path: '/tutor', query: { activity: 'feynman' } }"><span class="next-icon next-blue"><BrainCircuit :size="17" /></span><span><small>02 · 费曼与研讨</small><strong>复述自检或架构微研讨</strong></span><ArrowUpRight :size="16" /></RouterLink>
        <RouterLink class="learning-next-card" :to="nextPracticeHref"><span class="next-icon"><CalendarCheck :size="17" /></span><span><small>03 · 练习与 V 模型</small><strong>{{ nextPoint ? '攻克“' + nextPoint.name + '”与实训' : '打开综合实训工坊' }}</strong></span><ArrowUpRight :size="16" /></RouterLink>
        <RouterLink class="learning-next-card" to="/review"><span class="next-icon next-warm"><RotateCcw :size="17" /></span><span><small>04 · 错题与复习</small><strong>{{ overview?.wrongCount ? '有 ' + overview.wrongCount + ' 道错题待处理' : (loopPendingReviewCount > 0 ? loopPendingReviewCount + ' 项待复习闭环' : '队列清爽，保持节奏') }}</strong></span><ArrowUpRight :size="16" /></RouterLink>
      </section>
    </RevealSection>
    <RevealSection v-if="focusPoints.length" tag="section" class="content-section dash-focus-section" :delay="65" aria-label="知识点掌握聚焦轮巡">
      <div ref="focusWrapRef" class="dash-focus-wrap" :class="{ 'is-chart-in-view': focusInView }">
        <div class="section-title-row">
          <h2>掌握保持与复习聚焦</h2>
          <RouterLink class="text-button" to="/mastery-map">看掌握图谱 <ArrowUpRight :size="15" /></RouterLink>
        </div>
        <CycleExpandCards
          :items="focusPoints"
          :item-key="(item) => item.id"
          :expanded-height="208"
          :enable-wheel="true"
          aria-label="知识点掌握聚焦卡片组"
        >
          <template #header="{ item, index }">
            <div class="dash-focus-head">
              <span class="dash-focus-index">0{{ index + 1 }}</span>
              <span class="path-icon dash-focus-icon" :class="item.color"><component :is="item.icon" :size="17" /></span>
              <strong class="dash-focus-title">{{ item.name }}</strong>
              <div class="dash-focus-head-meta">
                <span v-if="item.alertText" class="dash-alert-badge" :class="'urgency-' + item.urgency.toLowerCase()">{{ item.alertText }}</span>
                <span class="dash-focus-pct">保持 <AnimatedNumber :value="item.effective" :in-view="focusInView" suffix="%" /></span>
              </div>
            </div>
          </template>
          <template #body="{ item }">
            <div class="dash-focus-body">
              <div class="dash-focus-bars">
                <div class="dash-focus-bar-label">
                  <span>当前记忆保持度 <AnimatedNumber :value="item.effective" :in-view="focusInView" suffix="%" /> · 历史峰值 <AnimatedNumber :value="item.peak" :in-view="focusInView" suffix="%" /></span>
                  <span>{{ item.daysSinceLastPractice ? `距上次练习 ${item.daysSinceLastPractice} 天` : '近期保持练习中' }}</span>
                </div>
                <div class="dash-focus-track">
                  <span class="dash-focus-peak" :style="{ width: `${item.peak}%` }"></span>
                  <i :style="{ width: `${item.effective}%` }"></i>
                </div>
              </div>
              <div class="dash-focus-actions">
                <RouterLink class="button button-dark button-small" :to="{ path: '/knowledge', query: { entity: item.entity } }" @click.stop>知识图谱 <ArrowUpRight :size="14" /></RouterLink>
                <RouterLink class="button button-outline button-small" :to="practiceHref({ knowledgePointId: item.id, courseId: item.courseId, entity: item.entity })" @click.stop>定向练习</RouterLink>
                <RouterLink class="button button-outline button-small" :to="courseHref({ courseId: item.courseId, entity: item.entity })" @click.stop>课程阅读</RouterLink>
              </div>
            </div>
          </template>
        </CycleExpandCards>
      </div>
    </RevealSection>
    <RevealSection class="dashboard-columns" :delay="85">
      <section ref="learningSectionRef" class="content-section learning-section" :class="{ 'is-refreshing': refreshing, 'is-chart-in-view': learningInView }"><div class="section-title-row"><h2>知识点掌握记录</h2><RouterLink class="text-button" to="/knowledge">打开知识图谱 <ArrowUpRight :size="15" /></RouterLink></div>
        <SkeletonCrossfade
          :loading="loading && !milestones.length"
          :has-content="!loading || milestones.length > 0"
          :delay-ms="0"
          label="正在加载知识点"
        >
          <template #skeleton="{ exiting }">
            <ContentSkeleton variant="list" :rows="3" :delay-ms="0" :exiting="exiting" label="正在加载知识点" />
          </template>
          <div v-if="milestones.length" class="path-list">
            <RouterLink v-for="(item, index) in milestones" :key="item.entity" class="path-row" :to="{ path: '/knowledge', query: { entity: item.entity } }">
              <span class="path-index">0{{ index + 1 }}</span>
              <span class="path-icon" :class="item.color"><component :is="item.icon" :size="18" /></span>
              <span class="path-main">
                <strong>{{ item.title }}</strong>
                <small>{{ item.text }}<template v-if="item.progress !== null"> · 历史峰值 <AnimatedNumber :value="item.peakProgress" :ready="item.peakProgress !== null" :in-view="learningInView" suffix="%" /></template></small>
                <span v-if="item.progress !== null" class="mini-progress"><i :style="{ width: item.progress + '%', '--bar-delay': `${Math.min(index * 55, 220)}ms` }"></i></span>
              </span>
              <span class="path-percent">
                <template v-if="item.progress === null">暂无记录</template>
                <AnimatedNumber v-else :value="item.progress" :in-view="learningInView" suffix="%" />
                <span v-if="item.alertText" class="dash-alert-badge" :class="'urgency-' + item.urgency.toLowerCase()">{{ item.alertText }}</span>
              </span>
            </RouterLink>
          </div>
          <div v-else class="empty-state"><strong>{{ error ? '知识点暂不可用' : '暂无课程知识点' }}</strong></div>
        </SkeletonCrossfade>
        <div v-if="atRiskPoints.length" class="dash-retention-alerts" data-testid="dashboard-retention-alerts">
          <div v-for="entry in atRiskPoints" :key="entry.point.id" class="dash-retention-alert-row">
            <div class="dash-retention-alert-copy">
              <span class="dash-alert-badge" :class="'urgency-' + entry.urgency.toLowerCase()">{{ entry.alertText }}</span>
              <strong>{{ entry.point.name }}</strong>
              <small>保持度 {{ entry.effective }}% / 峰值 {{ entry.peak }}%</small>
            </div>
            <div class="dash-retention-alert-actions">
              <RouterLink class="text-button" :to="practiceHref({ knowledgePointId: entry.point.id, courseId: entry.point.courseId, entity: entry.point.graphEntity })">定向复习</RouterLink>
              <RouterLink class="text-button" to="/review">间隔复习</RouterLink>
            </div>
          </div>
        </div>
        <p class="dash-rule-note" data-testid="dashboard-retention-rule">{{ RETENTION_RULE_SUMMARY }}</p>
      </section>
      <section ref="activitySectionRef" class="content-section activity-section" :class="{ 'is-refreshing': refreshing, 'is-chart-in-view': activityInView }"><div class="section-title-row"><h2>每日答题记录</h2><span class="week-total"><Clock3 :size="15" /> {{ days[0].key.slice(5) }} – {{ days[6].key.slice(5) }}</span></div>
        <SkeletonCrossfade
          :loading="loading && !overview"
          :has-content="!loading || Boolean(overview)"
          :delay-ms="0"
          label="正在读取答题记录"
        >
          <template #skeleton="{ exiting }">
            <ContentSkeleton variant="dashboard-chart" :rows="1" :delay-ms="0" :exiting="exiting" label="正在读取答题记录" />
          </template>
          <div v-if="overview" class="weekly-chart" role="img" aria-label="按 Asia/Shanghai 日期统计的近七天每日答题量柱状图"><div v-for="(day, index) in days" :key="day.key" class="bar-column" :title="day.key + '：' + day.count + ' 题'"><span class="bar-value"><AnimatedNumber :value="day.count" :ready="Boolean(overview)" :in-view="activityInView" suffix="题" /></span><div class="bar-track"><i :class="{ today: index === 6 }" :style="{ height: day.count / maxActivity * 100 + '%', '--bar-delay': `${Math.min(index * 55, 330)}ms` }"></i></div><span class="bar-day">{{ day.label }}</span></div></div>
          <div v-else class="empty-state"><strong>答题记录暂不可用</strong></div>
        </SkeletonCrossfade>
        <div class="activity-footer">
          <span><Flame :size="15" /><template v-if="overview">近七天共提交 <AnimatedNumber :value="weeklyTotal" :ready="Boolean(overview)" :in-view="activityInView" /> 题</template><template v-else>等待服务端答题记录</template></span>
          <span v-if="overview" class="dash-streak-pill" data-testid="dashboard-streak-pill">连续学习 {{ streak.currentStreak }} 天</span>
          <span v-if="examCountdownDays !== null" class="dash-countdown-pill" data-testid="dashboard-exam-countdown">
            {{ studyGoalPrefs.examLabel ? `距${studyGoalPrefs.examLabel}` : '距考试' }} {{ examCountdownDays === 0 ? '就是今天' : `${examCountdownDays} 天` }}
          </span>
          <span class="week-total">按答题次数统计</span>
        </div>
      </section>
    </RevealSection>
    <RevealSection :delay="110">
      <LearningAnalyticsCharts :show-heatmap="false" :radar-points="radarPoints" radar-title="知识点保持度能力分布" />
    </RevealSection>
    <RevealSection tag="section" class="recommend-strip" :delay="140"><div class="recommend-symbol"><Sparkles :size="20" /></div><div><h2>个性化学习推荐</h2><span>基于答题与复习记录生成下一步建议</span></div><RouterLink class="button button-dark" to="/recommendations">查看推荐 <ArrowUpRight :size="16" /></RouterLink><CircleCheck class="recommend-check" :size="20" /></RevealSection>
  </div>
</template>

<style scoped>
.dash-loop-strip{grid-template-columns:repeat(4,minmax(0,1fr))}
.dash-kpi-meter{display:grid;gap:5px;width:100%;min-width:0}
.dash-kpi-meter-meta{display:flex;align-items:center;justify-content:space-between;gap:6px;min-width:0;color:var(--text-muted);font-size:var(--fs-caption);line-height:1.25;font-variant-numeric:tabular-nums}
.dash-kpi-range-text{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.dash-kpi-track{position:relative;height:6px;width:100%;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.dash-kpi-fill{position:relative;z-index:1;display:block;height:100%;border-radius:inherit;transition:width 420ms var(--ease-out-expo)}
.dash-kpi-fill.is-accent{background:var(--accent)}
.dash-kpi-fill-peak{position:absolute;inset-block:0;left:0;border-radius:inherit;background:color-mix(in srgb,var(--accent) 28%,transparent);transition:width 420ms var(--ease-out-expo)}
.dash-kpi-chips{display:flex;align-items:center;flex-wrap:wrap;gap:6px;min-width:0}
.dash-kpi-chip{display:inline-flex;align-items:center;padding:2px 8px;border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:500;line-height:1.35;white-space:nowrap;color:var(--text-muted);background:var(--surface-soft);border:1px solid var(--border-soft);font-variant-numeric:tabular-nums}
.dash-kpi-chip.is-warning{color:var(--warning-strong);background:var(--warning-soft);border-color:color-mix(in srgb,var(--warning) 24%,transparent)}
.dash-kpi-chip.is-accent{color:var(--accent-strong);background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 24%,transparent)}
.dash-kpi-spark{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));align-items:end;gap:4px;width:100%;height:26px;padding:2px 0 0}
.dash-kpi-spark-bar{display:block;width:100%;min-height:4px;border-radius:3px 3px 2px 2px;background:color-mix(in srgb,var(--info) 45%,var(--surface-tint));transition:height 360ms var(--ease-out-expo),background-color var(--motion)}
.dash-kpi-spark-bar.is-empty{background:var(--border-soft)}
.dash-kpi-spark-bar.is-today{background:var(--info)}
.dash-metric-grid{align-items:stretch}
@media (max-width:1180px){.dash-metric-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.dash-loop-strip{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media (max-width:620px){.dash-loop-strip{grid-template-columns:1fr}}
.dash-focus-section{display:grid;gap:14px}
.dash-focus-wrap{display:grid;gap:14px;min-width:0}
.dash-focus-head{display:flex;align-items:center;gap:10px;width:100%;min-width:0}
.dash-focus-index{color:var(--text-subtle);font-size:var(--fs-caption);font-variant-numeric:tabular-nums;flex:none}
.dash-focus-icon{width:30px;height:30px;flex:none}
.dash-focus-title{margin:0;flex:1 1 auto;min-width:0;color:var(--text);font-size:var(--fs-reading);font-weight:650;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.dash-focus-head-meta{display:inline-flex;align-items:center;gap:8px;flex:none}
.dash-focus-pct{color:var(--text-muted);font-size:var(--fs-caption);font-weight:600;font-variant-numeric:tabular-nums}
.dash-focus-body{display:flex;flex-direction:column;justify-content:space-between;gap:14px;height:100%;padding-top:10px}
.dash-focus-bars{display:grid;gap:8px}
.dash-focus-bar-label{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:6px 12px;color:var(--text-muted);font-size:var(--fs-caption);font-variant-numeric:tabular-nums}
.dash-focus-track{position:relative;height:8px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.dash-focus-peak{position:absolute;inset-block:0;left:0;background:color-mix(in srgb,var(--accent) 26%,transparent);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo),width 520ms var(--ease-out-expo)}
.dash-focus-track i{position:relative;z-index:1;display:block;height:100%;background:var(--accent);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo),width 520ms var(--ease-out-expo)}
.is-chart-in-view .dash-focus-peak,.is-chart-in-view .dash-focus-track i{transform:scaleX(1)}
.dash-focus-actions{display:flex;flex-wrap:wrap;gap:8px}
.path-row .path-percent{display:grid;justify-items:end;gap:4px;font-variant-numeric:tabular-nums}
.dash-alert-badge{display:inline-flex;align-items:center;padding:2px 8px;border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:600;font-variant-numeric:tabular-nums;white-space:nowrap}
.dash-alert-badge.urgency-fading{color:var(--warning-strong);background:var(--warning-soft)}
.dash-alert-badge.urgency-due{color:var(--danger);background:var(--danger-soft)}
.dash-retention-alerts{display:grid;gap:8px;margin-top:12px;padding:12px;background:var(--surface-tint);border-radius:var(--radius-sm)}
.dash-retention-alert-row{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 12px;min-width:0}
.dash-retention-alert-copy{display:flex;align-items:center;flex-wrap:wrap;gap:6px 8px;min-width:0;font-size:var(--fs-small);overflow-wrap:anywhere}
.dash-retention-alert-copy strong{min-width:0;overflow-wrap:anywhere}
.dash-retention-alert-copy small{color:var(--text-muted);font-variant-numeric:tabular-nums}
.dash-retention-alert-actions{display:flex;align-items:center;gap:12px;font-size:var(--fs-small)}
.dash-rule-note{margin:12px 0 0;color:var(--text-muted);font-size:var(--fs-caption);line-height:1.55;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.dash-streak-pill{display:inline-flex;align-items:center;padding:2px 10px;border-radius:var(--radius-pill);background:var(--accent-soft);color:var(--accent-strong);font-size:var(--fs-caption);font-weight:600;font-variant-numeric:tabular-nums;white-space:nowrap}
.dash-countdown-pill{display:inline-flex;align-items:center;padding:2px 10px;border-radius:var(--radius-pill);background:var(--warning-soft);color:var(--warning-strong);font-size:var(--fs-caption);font-weight:600;font-variant-numeric:tabular-nums;white-space:nowrap}
.dash-checkin-card{display:grid;gap:12px;min-width:0}
.dash-checkin-head{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;min-width:0}
.dash-checkin-title-group{display:flex;align-items:center;gap:12px;min-width:0}
.dash-checkin-icon{display:grid;place-items:center;flex:none;width:36px;height:36px;border-radius:var(--radius-sm);color:var(--accent-strong);background:var(--accent-soft)}
.dash-checkin-title-copy{display:grid;gap:6px;min-width:0}
.dash-checkin-title-copy h2{margin:0;color:var(--text);font-size:var(--fs-title-sm);font-weight:650;line-height:1.3}
.dash-checkin-badges{display:flex;align-items:center;flex-wrap:wrap;gap:6px}
.dash-checkin-pill{display:inline-flex;align-items:center;gap:4px;padding:2px 8px;border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:600;font-variant-numeric:tabular-nums;color:var(--text-muted);background:var(--surface-soft);border:1px solid var(--border-soft);white-space:nowrap}
.dash-checkin-pill.is-accent{color:var(--accent-strong);background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 24%,transparent)}
.dash-checkin-btn{flex:none;white-space:nowrap}
.dash-checkin-hint{margin:0;color:var(--text-muted);font-size:var(--fs-small);line-height:1.5;overflow-wrap:anywhere}
.dash-week-strip{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:8px;margin:0;padding:0;list-style:none;min-width:0}
.dash-week-cell{display:grid;justify-items:center;align-content:center;gap:4px;min-width:0;min-height:52px;padding:6px 4px;border-radius:var(--radius-sm);background:var(--surface-soft);border:1px solid var(--border-soft);color:var(--text-subtle)}
.dash-week-cell.is-manual{color:var(--accent-strong);background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 28%,transparent)}
.dash-week-cell.is-golden{color:var(--warning-strong);background:var(--warning-soft);border-color:color-mix(in srgb,var(--warning) 36%,transparent)}
.dash-week-cell.is-today{border-color:var(--accent);box-shadow:inset 0 0 0 1px var(--accent)}
.dash-week-label{font-size:var(--fs-caption);font-weight:600;line-height:1.2}
.dash-week-mark{display:grid;place-items:center;height:14px}
.dash-week-dot{width:5px;height:5px;border-radius:var(--radius-pill);background:var(--border-strong);opacity:0.6}
.dash-checkin-meta{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 16px;padding-top:10px;border-top:1px solid var(--border-soft);font-size:var(--fs-caption);color:var(--text-muted)}
.dash-checkin-next{font-weight:600;color:var(--accent-strong);font-variant-numeric:tabular-nums}
.dash-checkin-tip{display:inline-flex;align-items:center;gap:5px;min-width:0;overflow-wrap:anywhere}
.dash-checkin-tip svg{flex:none;color:var(--warning)}
@media (max-width:620px){
  .dash-week-strip{gap:4px}
  .dash-week-cell{min-height:46px;padding:4px 2px}
  .dash-checkin-btn{width:100%}
  .path-row{grid-template-columns:20px 34px minmax(0,1fr)}
  .path-row .path-percent{grid-column:3;grid-auto-flow:column;justify-content:start;justify-items:start;align-items:center;gap:8px}
}
@media (prefers-reduced-motion:reduce){
  .dash-focus-peak,.dash-focus-track i,.dash-kpi-fill,.dash-kpi-fill-peak,.dash-kpi-spark-bar{transform:none;transition:none}
}
</style>
