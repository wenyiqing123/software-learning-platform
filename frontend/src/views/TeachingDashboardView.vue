<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { BarChart3, CircleAlert, Download, FileText, RefreshCw, Users } from '@lucide/vue'
import { apiError, learningApi, type MisconceptionOverlayResponse, type TeachingCommonMistake, type TeachingDashboard } from '../api/client'
import { adminCourseApi, teachingDashboardApi } from '../api/domainServices'
import { buildTeachingFeedbackRoute } from '../domain/teachingFeedback'
import { buildTeachingReportCsv, buildTeachingReportMarkdown, triggerTextDownload } from '../domain/studyStreak'

type TeachingWeakPoint = TeachingDashboard['weakPoints'][number]
import SectionHeading from '../components/SectionHeading.vue'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import RevealSection from '../components/RevealSection.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import TeachingDashboardCharts from '../components/TeachingDashboardCharts.vue'
import TeachingMisconceptionOverlayPanel from '../components/TeachingMisconceptionOverlayPanel.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import { useInViewOnce } from '../composables/useInViewOnce'
import { vReveal } from '../directives/vReveal'

interface Course { id: number; name: string; term: string }
const router=useRouter()
const courses=ref<Course[]>([]);const courseId=ref<number|undefined>();const days=ref(7);const dashboard=ref<TeachingDashboard|null>(null);const overlay=ref<MisconceptionOverlayResponse|null>(null);const loading=ref(true);const error=ref('')
const accuracy=computed(()=>dashboard.value?.overview.attempts?Math.round(dashboard.value.overview.correct/dashboard.value.overview.attempts*100):0)
const readingRate=computed(()=>dashboard.value?.overview.totalSections?Math.round(dashboard.value.overview.completedReads/dashboard.value.overview.totalSections*100):0)
const diagnosisTotalLearners=computed(()=>dashboard.value?.diagnosisSummary?.profiles?.reduce((sum,p)=>sum+p.learnerCount,0)??0)
const hasDiagnosisSummary=computed(()=>{const s=dashboard.value?.diagnosisSummary;return Boolean(s&&(s.completedCycles>0||s.profiles.length>0))})
const weakListRef=ref<HTMLElement|null>(null)
const diagnosisInnerRef=ref<HTMLElement|null>(null)
const {inView:weakListInView}=useInViewOnce(weakListRef,{threshold:0.2})
const {inView:diagnosisInView}=useInViewOnce(diagnosisInnerRef,{threshold:0.2})
let loadSeq=0
async function loadCourses(){try{courses.value=await adminCourseApi.listCourses<Course[]>()}catch(cause){error.value=apiError(cause,'课程列表暂时无法加载。')}}
async function load(){
  const seq=++loadSeq
  loading.value=true;error.value=''
  try{
    const res=await teachingDashboardApi.getDashboard<TeachingDashboard>({days:days.value,courseId:courseId.value})
    if(seq!==loadSeq) return
    dashboard.value=res
    if(res && typeof learningApi?.getMisconceptionOverlay==='function'){
      void learningApi.getMisconceptionOverlay({days:days.value,courseId:courseId.value}).then(ov=>{
        if(seq===loadSeq) overlay.value=ov
      }).catch(()=>{ if(seq===loadSeq) overlay.value=null })
    }
  }catch(cause){
    if(seq===loadSeq) error.value=apiError(cause,'教学看板暂时无法加载。')
  }finally{
    if(seq===loadSeq) loading.value=false
  }
}
function openGovernance(tab: 'course' | 'diagnosis' | 'micro-lessons', point?: TeachingWeakPoint) {
  const target = buildTeachingFeedbackRoute(tab, {
    ...(point ? { source: 'teaching-weak' as const } : {}),
    courseId: courseId.value,
    ...(point ? {
      knowledgePointId: point.pointId,
      knowledgePointName: point.pointName,
      topic: point.pointName,
      mistakeHint: `薄弱知识点「${point.pointName}」平均掌握度 ${point.averageMastery}%（${point.learners} 名学习者，${point.attempts} 次作答）`,
    } : {}),
  })
  void router?.push(target)
}

function openIntervention(tab: 'micro-lessons' | 'course' | 'diagnosis', item: TeachingCommonMistake) {
  const hint = [item.commonErrorType, item.topWrongOption ? `高频误选 ${item.topWrongOption}` : '', item.stuckTriple ? `卡壳三元组 ${item.stuckTriple}` : '']
    .filter(Boolean)
    .join(' · ')
  const target = buildTeachingFeedbackRoute(tab, {
    source: 'teaching-mistake',
    courseId: item.courseId || courseId.value,
    knowledgePointId: item.knowledgePointId,
    knowledgePointName: item.knowledgePointName,
    questionId: item.questionId,
    topWrongOption: item.topWrongOption || undefined,
    topic: item.questionStem,
    mistakeHint: hint || item.commonErrorType,
    referenceSummary: item.commonRootCause || undefined,
  })
  void router?.push(target)
}
function exportCsv() {
  if (!dashboard.value) return
  const csv = buildTeachingReportCsv(dashboard.value)
  triggerTextDownload(`teaching-weekly-report-${dashboard.value.from || 'export'}.csv`, csv, 'text/csv;charset=utf-8')
}
function exportMarkdown() {
  if (!dashboard.value) return
  const md = buildTeachingReportMarkdown(dashboard.value)
  triggerTextDownload(`teaching-weekly-report-${dashboard.value.from || 'export'}.md`, md, 'text/markdown;charset=utf-8')
}
function formatCohortRatio(ratio?: number | null): string {
  if (typeof ratio !== 'number' || !Number.isFinite(ratio)) return '0.0%'
  return `${(ratio * 100).toFixed(1)}%`
}
function cohortSharePct(count?: number | null, total?: number | null): number {
  const n = Number(count ?? 0)
  const d = Number(total ?? 0)
  if (!d || d <= 0) return 0
  return Math.min(100, Math.round((n / d) * 100))
}
onMounted(async()=>{await loadCourses();await load()})
</script>

<template>
  <div class="page-stack teaching-dashboard-page">
    <SectionHeading v-reveal title="教学看板" description="课程层面匿名聚合趋势（不含学生身份、私人笔记与评价原文）">
      <div class="teaching-head-actions">
        <button type="button" class="button button-outline" :disabled="!dashboard || loading" data-testid="teaching-export-csv" @click="exportCsv"><Download :size="15"/>导出周报 CSV</button>
        <button type="button" class="button button-outline" :disabled="!dashboard || loading" data-testid="teaching-export-md" @click="exportMarkdown"><FileText :size="15"/>导出 Markdown</button>
        <button class="button button-outline" aria-label="刷新教学看板" :disabled="loading" @click="load"><RefreshCw :size="15"/>刷新</button>
      </div>
    </SectionHeading>
    <div v-if="error" class="inline-notice" role="alert"><CircleAlert :size="16"/>{{ error }}<button class="text-button" @click="load">重试</button></div>
    <section class="dashboard-filters workspace-toolbar"><label><Users :size="15"/>课程<select v-model="courseId" data-testid="dashboard-course" @change="load"><option :value="undefined">全部启用课程</option><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label><label><BarChart3 :size="15"/>范围<select v-model.number="days" data-testid="dashboard-days" @change="load"><option :value="7">近 7 天</option><option :value="14">近 14 天</option><option :value="30">近 30 天</option></select></label><span v-if="dashboard" class="dashboard-period">{{ dashboard.from }} 至 {{ dashboard.to }} · {{ dashboard.courseName }}</span></section>
    <AsyncContentBoundary
      :loading="loading"
      :has-data="Boolean(dashboard)"
      :empty="!loading && !dashboard && !error"
      skeleton="teaching-dashboard"
      :skeleton-rows="5"
      min-height="360px"
      loading-title="正在汇总课程学习数据"
      loading-text="正在读取匿名聚合指标和薄弱知识点，请稍候。"
      empty-title="暂无教学聚合数据"
      empty-text="当前筛选范围内还没有可展示的课程学习记录。"
    >
      <div v-if="dashboard" class="page-stack">
        <StaggerGroup tag="section" class="teaching-kpis" :step-ms="40" :max-delay-ms="160">
          <article><span>活跃学习者</span><strong><AnimatedNumber :value="dashboard.overview.activeLearners" :ready="Boolean(dashboard)" suffix=" 人" /></strong><small>统计周期内有答题记录的账户</small></article>
          <article><span>练习正确率</span><strong><AnimatedNumber :value="accuracy" :ready="Boolean(dashboard)" suffix="%" /></strong><small><AnimatedNumber :value="dashboard.overview.correct" :ready="Boolean(dashboard)" /> / <AnimatedNumber :value="dashboard.overview.attempts" :ready="Boolean(dashboard)" /> 次答题</small></article>
          <article><span>阅读完成</span><strong><AnimatedNumber :value="dashboard.overview.completedReads" :ready="Boolean(dashboard)" /> / <AnimatedNumber :value="dashboard.overview.totalSections" :ready="Boolean(dashboard)" /></strong><small>周期完成率 <AnimatedNumber :value="readingRate" :ready="Boolean(dashboard)" suffix="%" /></small></article>
          <article><span>平均掌握度</span><strong><AnimatedNumber :value="dashboard.overview.averageMastery" :ready="Boolean(dashboard)" decimals="auto" suffix="%" /></strong><small>基于已产生掌握记录的匿名平均值</small></article>
          <article><span>待处理错题</span><strong><AnimatedNumber :value="dashboard.overview.openWrong" :ready="Boolean(dashboard)" suffix=" 次" /></strong><small>当前课程未掌握错题</small></article>
        </StaggerGroup>
        <RevealSection :delay="60">
          <TeachingDashboardCharts :daily-activity="dashboard.dailyActivity" :weak-points="dashboard.weakPoints" />
        </RevealSection>
        <RevealSection v-if="dashboard.dailyActivity.length || dashboard.weakPoints.length" tag="section" class="teaching-columns" :delay="95" aria-label="学情明细">
          <section v-if="dashboard.dailyActivity.length" class="teaching-panel">
            <div class="teaching-panel-heading"><h2>每日学习活动</h2></div>
            <table aria-label="每日学习活动"><thead><tr><th scope="col">日期</th><th scope="col">活跃人数</th><th scope="col">答题</th><th scope="col">答对</th><th scope="col">阅读</th></tr></thead><tbody><tr v-for="row in dashboard.dailyActivity" :key="row.date"><td>{{ row.date }}</td><td>{{ row.activeLearners }}</td><td>{{ row.attempts }}</td><td>{{ row.correct }}</td><td>{{ row.completedReads }}</td></tr></tbody></table>
          </section>
          <section v-if="dashboard.weakPoints.length" class="teaching-panel">
            <div class="teaching-panel-heading"><h2>薄弱知识点</h2></div>
            <div ref="weakListRef" class="weak-point-list" :class="{'is-chart-in-view':weakListInView}"><article v-for="(point,pIdx) in dashboard.weakPoints" :key="point.pointId"><div><strong>{{ point.pointName }}</strong><span><AnimatedNumber :value="point.averageMastery" :ready="Boolean(dashboard)" :in-view="weakListInView" decimals="auto" suffix="%" /></span></div><div class="weak-progress"><i :style="{width:point.averageMastery+'%','--bar-delay':`${Math.min(pIdx*45,270)}ms`}"></i></div><div class="weak-point-foot"><small>{{ point.learners }} 名学习者 · {{ point.attempts }} 次答题</small><div class="weak-actions"><button type="button" class="text-button" :data-testid="`weak-intervene-micro-${point.pointId}`" @click="openGovernance('micro-lessons', point)">草拟微课</button><button type="button" class="text-button" @click="openGovernance('course', point)">维护题目</button><button type="button" class="text-button" @click="openGovernance('diagnosis', point)">配置错因</button></div></div></article></div>
          </section>
        </RevealSection>
        <RevealSection v-if="hasDiagnosisSummary && dashboard.diagnosisSummary" tag="section" class="teaching-panel teaching-diagnosis-panel" :delay="120" data-testid="teaching-diagnosis-panel" aria-label="班级认知诊断画像分布">
          <div ref="diagnosisInnerRef" class="diagnosis-panel-inner" :class="{'is-chart-in-view':diagnosisInView}">
            <div class="teaching-panel-heading">
              <h2>班级认知诊断画像分布与闭环增益</h2>
            </div>
            <div class="diagnosis-summary-metrics">
              <span>已完成闭环周期：<strong><AnimatedNumber :value="dashboard.diagnosisSummary.completedCycles" :ready="Boolean(dashboard)" :in-view="diagnosisInView" suffix=" 次" /></strong></span>
              <span>平均再诊断增益：<strong><AnimatedNumber :value="dashboard.diagnosisSummary.averageGain" :ready="Boolean(dashboard)" :in-view="diagnosisInView" decimals="auto" show-plus-sign suffix="%" /></strong></span>
              <span>累计攻克薄弱知识点：<strong><AnimatedNumber :value="dashboard.diagnosisSummary.totalResolvedWeakPoints" :ready="Boolean(dashboard)" :in-view="diagnosisInView" suffix=" 项" /></strong></span>
            </div>
            <div v-if="dashboard.diagnosisSummary.profiles.length" class="diagnosis-profile-bars">
              <div v-for="(item,dIdx) in dashboard.diagnosisSummary.profiles" :key="item.profileType" class="diagnosis-profile-row">
                <div class="diagnosis-profile-head">
                  <strong>{{ item.profileLabel }}</strong>
                  <span><AnimatedNumber :value="item.learnerCount" :ready="Boolean(dashboard)" :in-view="diagnosisInView" suffix=" 人" /></span>
                </div>
                <div class="weak-progress"><i :style="{ width: (diagnosisTotalLearners ? Math.round(item.learnerCount / diagnosisTotalLearners * 100) : 0) + '%', '--bar-delay': `${Math.min(dIdx * 45, 270)}ms` }"></i></div>
              </div>
            </div>
          </div>
        </RevealSection>
        <RevealSection
          v-if="dashboard.srlSummary && dashboard.srlSummary.analyzedLearners > 0"
          tag="section"
          class="teaching-panel teaching-srl-panel"
          :delay="130"
          data-testid="teaching-srl-summary"
          aria-label="匿名班级自调节学习过程分布"
        >
          <div class="teaching-panel-heading">
            <h2>匿名班级自调节学习（SRL）过程分布</h2>
          </div>
          <div class="teaching-srl-metrics">
            <span>纳入分析学习者：<strong>{{ dashboard.srlSummary.analyzedLearners }} 人</strong></span>
            <span>班级平均深度调节流转比：<strong>{{ formatCohortRatio(dashboard.srlSummary.meanDeepRegulationRatio) }}</strong></span>
            <span>班级平均助教卸载往返比：<strong>{{ formatCohortRatio(dashboard.srlSummary.meanAiOffloadingRatio) }}</strong></span>
          </div>
          <div class="teaching-srl-grid">
            <article class="teaching-srl-tile">
              <div class="teaching-srl-tile-head">
                <strong>策略性自调节协同</strong>
                <span>{{ dashboard.srlSummary.strategicCount }} 人（{{ cohortSharePct(dashboard.srlSummary.strategicCount, dashboard.srlSummary.analyzedLearners) }}%）</span>
              </div>
              <div class="teaching-srl-track">
                <i class="teaching-srl-fill-ok" :style="{ width: `${cohortSharePct(dashboard.srlSummary.strategicCount, dashboard.srlSummary.analyzedLearners)}%` }"></i>
              </div>
            </article>
            <article class="teaching-srl-tile">
              <div class="teaching-srl-tile-head">
                <strong>存在元认知卸载倾向</strong>
                <span>{{ dashboard.srlSummary.offloadingRiskCount }} 人（{{ cohortSharePct(dashboard.srlSummary.offloadingRiskCount, dashboard.srlSummary.analyzedLearners) }}%）</span>
              </div>
              <div class="teaching-srl-track">
                <i class="teaching-srl-fill-warn" :style="{ width: `${cohortSharePct(dashboard.srlSummary.offloadingRiskCount, dashboard.srlSummary.analyzedLearners)}%` }"></i>
              </div>
            </article>
            <article class="teaching-srl-tile">
              <div class="teaching-srl-tile-head">
                <strong>高频试错刷题倾向</strong>
                <span>{{ dashboard.srlSummary.trialErrorCount }} 人（{{ cohortSharePct(dashboard.srlSummary.trialErrorCount, dashboard.srlSummary.analyzedLearners) }}%）</span>
              </div>
              <div class="teaching-srl-track">
                <i class="teaching-srl-fill-warn" :style="{ width: `${cohortSharePct(dashboard.srlSummary.trialErrorCount, dashboard.srlSummary.analyzedLearners)}%` }"></i>
              </div>
            </article>
            <article class="teaching-srl-tile">
              <div class="teaching-srl-tile-head">
                <strong>轨迹积累中</strong>
                <span>{{ dashboard.srlSummary.accumulatingCount }} 人（{{ cohortSharePct(dashboard.srlSummary.accumulatingCount, dashboard.srlSummary.analyzedLearners) }}%）</span>
              </div>
              <div class="teaching-srl-track">
                <i class="teaching-srl-fill-muted" :style="{ width: `${cohortSharePct(dashboard.srlSummary.accumulatingCount, dashboard.srlSummary.analyzedLearners)}%` }"></i>
              </div>
            </article>
          </div>
        </RevealSection>
        <TeachingMisconceptionOverlayPanel v-if="overlay && overlay.nodes.length" :overlay="overlay" />
        <RevealSection v-if="dashboard.commonMistakes?.length" tag="section" class="teaching-panel" :delay="140" data-testid="teaching-common-mistakes" aria-label="班级共性错因与卡壳三元组">
          <header><h2>班级共性错因与卡壳三元组</h2><span>高频错题 TOP {{ dashboard.commonMistakes.length }} · 一键教研干预</span></header>
          <div class="common-mistakes-grid">
            <article v-for="mistake in dashboard.commonMistakes" :key="mistake.questionId" class="mistake-card">
              <div class="mistake-card-head">
                <span class="mistake-kp-chip">{{ mistake.knowledgePointName }}</span>
                <span class="mistake-type-chip">{{ mistake.commonErrorType }}</span>
              </div>
              <strong class="mistake-stem">{{ mistake.questionStem }}</strong>
              <p class="mistake-meta">
                累计错答 {{ mistake.totalWrongCount }} 次（{{ mistake.wrongLearners }} 名学生）
                <span v-if="mistake.topWrongOption"> · 高频误选：{{ mistake.topWrongOption }}</span>
              </p>
              <p v-if="mistake.stuckTriple" class="mistake-triple">卡壳三元组：{{ mistake.stuckTriple }}</p>
              <p v-if="mistake.commonRootCause" class="mistake-root">{{ mistake.commonRootCause }}</p>
              <div class="mistake-actions">
                <button type="button" class="text-button" :data-testid="`intervene-micro-${mistake.questionId}`" @click="openIntervention('micro-lessons', mistake)">生成定向微课草稿</button>
                <button type="button" class="text-button" :data-testid="`intervene-quiz-${mistake.questionId}`" @click="openIntervention('course', mistake)">补录巩固变式题</button>
                <button type="button" class="text-button" :data-testid="`intervene-diagnosis-${mistake.questionId}`" @click="openIntervention('diagnosis', mistake)">配置错因诊断</button>
              </div>
            </article>
          </div>
        </RevealSection>
      </div>
    </AsyncContentBoundary>
  </div>
</template>

<style scoped>
.teaching-dashboard-page{min-width:0}
.teaching-head-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.dashboard-filters{gap:12px 20px}
.dashboard-filters label{display:flex;align-items:center;gap:8px;min-width:0;max-width:100%;color:var(--text-muted);font-size:var(--fs-small)}
.dashboard-filters select{min-width:0;max-width:100%}
.dashboard-period{margin-left:auto;color:var(--text-muted);font-size:var(--fs-caption);font-variant-numeric:tabular-nums}
.teaching-kpis{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));overflow:hidden;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);font-variant-numeric:tabular-nums}
.teaching-kpis article{display:grid;align-content:start;gap:5px;min-width:0;padding:16px;border-right:1px solid var(--border-soft);overflow-wrap:anywhere}
.teaching-kpis article:last-child{border-right:0}
.common-mistakes-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:12px}
.mistake-card{display:grid;gap:8px;padding:12px;border-radius:var(--radius-sm);border:1px solid var(--border-soft);background:var(--surface-soft)}
.mistake-card-head{display:flex;flex-wrap:wrap;gap:6px}
.mistake-kp-chip,.mistake-type-chip{display:inline-flex;align-items:center;padding:2px 8px;border-radius:999px;font-size:var(--fs-caption);font-weight:600}
.mistake-kp-chip{background:color-mix(in srgb,var(--accent) 12%,transparent);color:var(--accent)}
.mistake-type-chip{background:color-mix(in srgb,var(--danger) 12%,transparent);color:var(--danger)}
.mistake-stem{font-size:var(--fs-body);color:var(--text)}
.mistake-meta,.mistake-triple,.mistake-root{margin:0;font-size:var(--fs-caption);color:var(--text-muted)}
.mistake-triple{color:var(--accent)}
.mistake-actions{display:flex;flex-wrap:wrap;gap:12px}
.teaching-kpis span,.teaching-kpis small{font-size:var(--fs-caption);color:var(--text-muted)}
.teaching-kpis strong{color:var(--text);font-size:var(--fs-display-lg);line-height:1.3}
.teaching-columns{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,370px),1fr));align-items:start;gap:16px}
.teaching-panel{min-width:0;font-variant-numeric:tabular-nums}
.teaching-panel-heading{margin-bottom:10px}.teaching-panel-heading .eyebrow{margin-bottom:4px}.teaching-panel-heading h2{margin:0;font-size:var(--fs-title-sm)}
th:not(:first-child),td:not(:first-child){text-align:right}
.weak-point-list{min-width:0;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);padding:4px 16px}
.weak-point-list article{display:grid;gap:7px;min-width:0;padding:12px 0;overflow-wrap:anywhere}.weak-point-list article+article{border-top:1px solid var(--border-soft)}
.weak-point-list article>div:first-child{display:flex;justify-content:space-between;gap:8px}.weak-point-list small{color:var(--text-muted);font-size:var(--fs-caption)}
.weak-progress{height:5px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}.weak-progress i{display:block;height:100%;background:var(--accent);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo) var(--bar-delay,0ms),width 520ms var(--ease-out-expo)}.is-chart-in-view .weak-progress i{transform:scaleX(1)}
.weak-point-foot{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:6px 12px}
.weak-actions{display:flex;align-items:center;gap:12px;font-size:var(--fs-caption)}
.teaching-diagnosis-panel{min-width:0;padding:var(--card-padding);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);display:grid;gap:12px;font-variant-numeric:tabular-nums}
.diagnosis-panel-inner{display:grid;gap:12px;min-width:0}
.diagnosis-summary-metrics{display:flex;align-items:center;flex-wrap:wrap;gap:12px 24px;font-size:var(--fs-small);color:var(--text-muted)}
.diagnosis-summary-metrics strong{color:var(--accent-strong)}
.diagnosis-profile-bars{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:12px 16px}
.diagnosis-profile-row{display:grid;gap:6px;min-width:0}
.diagnosis-profile-head{display:flex;justify-content:space-between;gap:8px;font-size:var(--fs-small);font-variant-numeric:tabular-nums}
.teaching-srl-panel{min-width:0;padding:var(--card-padding);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);display:grid;gap:12px;font-variant-numeric:tabular-nums}
.teaching-srl-metrics{display:flex;align-items:center;flex-wrap:wrap;gap:12px 24px;font-size:var(--fs-small);color:var(--text-muted)}
.teaching-srl-metrics strong{color:var(--accent-strong)}
.teaching-srl-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:12px}
.teaching-srl-tile{display:grid;gap:6px;padding:10px 12px;background:var(--surface-soft);border:1px solid var(--border-soft);border-radius:var(--radius-sm)}
.teaching-srl-tile-head{display:flex;justify-content:space-between;gap:8px;font-size:var(--fs-small);color:var(--text)}
.teaching-srl-tile-head span{color:var(--text-muted);font-size:var(--fs-caption)}
.teaching-srl-track{height:5px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.teaching-srl-track i{display:block;height:100%;border-radius:inherit}
.teaching-srl-fill-ok{background:var(--accent)}
.teaching-srl-fill-warn{background:var(--warning)}
.teaching-srl-fill-muted{background:var(--text-subtle)}
@media(max-width:900px){.teaching-kpis{grid-template-columns:repeat(2,minmax(0,1fr))}.teaching-kpis article:nth-child(2n){border-right:0}.teaching-kpis article:nth-child(n+3){border-top:1px solid var(--border-soft)}.dashboard-period{margin-left:0}}
@media(max-width:620px){.teaching-kpis article,.weak-point-list,.teaching-diagnosis-panel{padding:var(--card-padding)}}
@media(prefers-reduced-motion:reduce){.weak-progress i{transform:none;transition:none}}
</style>
