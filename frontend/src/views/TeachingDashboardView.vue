<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { BarChart3, CircleAlert, RefreshCw, Users } from '@lucide/vue'
import { api, apiError, type TeachingDashboard } from '../api/client'
import SectionHeading from '../components/SectionHeading.vue'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import RevealSection from '../components/RevealSection.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import TeachingDashboardCharts from '../components/TeachingDashboardCharts.vue'
import { vReveal } from '../directives/vReveal'

interface Course { id: number; name: string; term: string }
const router=useRouter()
const courses=ref<Course[]>([]);const courseId=ref<number|undefined>();const days=ref(7);const dashboard=ref<TeachingDashboard|null>(null);const loading=ref(true);const error=ref('')
const accuracy=computed(()=>dashboard.value?.overview.attempts?Math.round(dashboard.value.overview.correct/dashboard.value.overview.attempts*100):0)
const readingRate=computed(()=>dashboard.value?.overview.totalSections?Math.round(dashboard.value.overview.completedReads/dashboard.value.overview.totalSections*100):0)
const diagnosisTotalLearners=computed(()=>dashboard.value?.diagnosisSummary?.profiles?.reduce((sum,p)=>sum+p.learnerCount,0)??0)
const hasDiagnosisSummary=computed(()=>{const s=dashboard.value?.diagnosisSummary;return Boolean(s&&(s.completedCycles>0||s.profiles.length>0))})
async function loadCourses(){try{courses.value=(await api.get<Course[]>('/admin/courses')).data}catch(cause){error.value=apiError(cause,'课程列表暂时无法加载。')}}
async function load(){loading.value=true;error.value='';try{dashboard.value=(await api.get<TeachingDashboard>('/admin/teaching-dashboard',{params:{days:days.value,courseId:courseId.value}})).data}catch(cause){error.value=apiError(cause,'教学看板暂时无法加载。')}finally{loading.value=false}}
function openGovernance(tab:'course'|'diagnosis'){void router?.push({path:'/admin/content',query:{tab,...(courseId.value?{courseId:String(courseId.value)}:{})}})}
onMounted(async()=>{await loadCourses();await load()})
</script>

<template>
  <div class="page-stack teaching-dashboard-page">
    <SectionHeading v-reveal eyebrow="管理员视角 · 匿名聚合" title="教学看板" description="只展示课程层面的学习趋势，不显示学生身份、私有笔记或原始评估文本。"><button class="button button-outline" aria-label="刷新教学看板" :disabled="loading" @click="load"><RefreshCw :size="15"/>刷新</button></SectionHeading>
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
          <article><span>活跃学习者</span><strong>{{ dashboard.overview.activeLearners }} 人</strong><small>统计周期内有答题记录的账户</small></article>
          <article><span>练习正确率</span><strong>{{ accuracy }}%</strong><small>{{ dashboard.overview.correct }} / {{ dashboard.overview.attempts }} 次答题</small></article>
          <article><span>阅读完成</span><strong>{{ dashboard.overview.completedReads }} / {{ dashboard.overview.totalSections }}</strong><small>周期完成率 {{ readingRate }}%</small></article>
          <article><span>平均掌握度</span><strong>{{ dashboard.overview.averageMastery }}%</strong><small>基于已产生掌握记录的匿名平均值</small></article>
          <article><span>待处理错题</span><strong>{{ dashboard.overview.openWrong }} 次</strong><small>当前课程未掌握错题</small></article>
        </StaggerGroup>
        <RevealSection :delay="60">
          <TeachingDashboardCharts :daily-activity="dashboard.dailyActivity" :weak-points="dashboard.weakPoints" />
        </RevealSection>
        <RevealSection v-if="dashboard.dailyActivity.length || dashboard.weakPoints.length" tag="section" class="teaching-columns" :delay="95" aria-label="学情明细">
          <section v-if="dashboard.dailyActivity.length" class="teaching-panel">
            <div class="teaching-panel-heading"><p class="eyebrow">活动明细</p><h2>每日学习活动</h2></div>
            <table aria-label="每日学习活动"><thead><tr><th scope="col">日期</th><th scope="col">活跃人数</th><th scope="col">答题</th><th scope="col">答对</th><th scope="col">阅读</th></tr></thead><tbody><tr v-for="row in dashboard.dailyActivity" :key="row.date"><td>{{ row.date }}</td><td>{{ row.activeLearners }}</td><td>{{ row.attempts }}</td><td>{{ row.correct }}</td><td>{{ row.completedReads }}</td></tr></tbody></table>
          </section>
          <section v-if="dashboard.weakPoints.length" class="teaching-panel">
            <div class="teaching-panel-heading"><p class="eyebrow">掌握明细</p><h2>薄弱知识点</h2></div>
            <div class="weak-point-list"><article v-for="point in dashboard.weakPoints" :key="point.pointId"><div><strong>{{ point.pointName }}</strong><span>{{ point.averageMastery }}%</span></div><div class="weak-progress"><i :style="{width:point.averageMastery+'%'}"></i></div><div class="weak-point-foot"><small>{{ point.learners }} 名学习者 · {{ point.attempts }} 次答题</small><div class="weak-actions"><button type="button" class="text-button" @click="openGovernance('course')">维护题目</button><button type="button" class="text-button" @click="openGovernance('diagnosis')">配置错因</button></div></div></article></div>
          </section>
        </RevealSection>
        <RevealSection v-if="hasDiagnosisSummary && dashboard.diagnosisSummary" tag="section" class="teaching-panel teaching-diagnosis-panel" :delay="120" data-testid="teaching-diagnosis-panel" aria-label="班级认知诊断画像分布">
          <div class="teaching-panel-heading">
            <p class="eyebrow">闭环统计 · 匿名聚合</p>
            <h2>班级认知诊断画像分布与闭环增益</h2>
          </div>
          <div class="diagnosis-summary-metrics">
            <span>已完成闭环周期：<strong>{{ dashboard.diagnosisSummary.completedCycles }} 次</strong></span>
            <span>平均再诊断增益：<strong>{{ dashboard.diagnosisSummary.averageGain >= 0 ? '+' : '' }}{{ dashboard.diagnosisSummary.averageGain }}%</strong></span>
            <span>累计攻克薄弱知识点：<strong>{{ dashboard.diagnosisSummary.totalResolvedWeakPoints }} 项</strong></span>
          </div>
          <div v-if="dashboard.diagnosisSummary.profiles.length" class="diagnosis-profile-bars">
            <div v-for="item in dashboard.diagnosisSummary.profiles" :key="item.profileType" class="diagnosis-profile-row">
              <div class="diagnosis-profile-head">
                <strong>{{ item.profileLabel }}</strong>
                <span>{{ item.learnerCount }} 人</span>
              </div>
              <div class="weak-progress"><i :style="{ width: (diagnosisTotalLearners ? Math.round(item.learnerCount / diagnosisTotalLearners * 100) : 0) + '%' }"></i></div>
            </div>
          </div>
        </RevealSection>
      </div>
    </AsyncContentBoundary>
  </div>
</template>

<style scoped>
.teaching-dashboard-page{min-width:0}
.dashboard-filters{gap:12px 20px}
.dashboard-filters label{display:flex;align-items:center;gap:8px;min-width:0;max-width:100%;color:var(--text-muted);font-size:13px}
.dashboard-filters select{min-width:0;max-width:100%}
.dashboard-period{margin-left:auto;color:var(--text-muted);font-size:12px;font-variant-numeric:tabular-nums}
.teaching-kpis{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));overflow:hidden;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);font-variant-numeric:tabular-nums}
.teaching-kpis article{display:grid;align-content:start;gap:5px;min-width:0;padding:16px;border-right:1px solid var(--border-soft);overflow-wrap:anywhere}
.teaching-kpis article:last-child{border-right:0}
.teaching-kpis span,.teaching-kpis small{font-size:12px;color:var(--text-muted)}
.teaching-kpis strong{color:var(--text);font-size:24px;line-height:1.3}
.teaching-columns{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,370px),1fr));align-items:start;gap:16px}
.teaching-panel{min-width:0;font-variant-numeric:tabular-nums}
.teaching-panel-heading{margin-bottom:10px}.teaching-panel-heading .eyebrow{margin-bottom:4px}.teaching-panel-heading h2{margin:0;font-size:16px}
th:not(:first-child),td:not(:first-child){text-align:right}
.weak-point-list{min-width:0;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);padding:4px 16px}
.weak-point-list article{display:grid;gap:7px;min-width:0;padding:12px 0;overflow-wrap:anywhere}.weak-point-list article+article{border-top:1px solid var(--border-soft)}
.weak-point-list article>div:first-child{display:flex;justify-content:space-between;gap:8px}.weak-point-list small{color:var(--text-muted);font-size:12px}
.weak-progress{height:5px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}.weak-progress i{display:block;height:100%;background:var(--accent);border-radius:inherit}
.weak-point-foot{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:6px 12px}
.weak-actions{display:flex;align-items:center;gap:12px;font-size:12px}
.teaching-diagnosis-panel{min-width:0;padding:var(--card-padding);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);display:grid;gap:12px;font-variant-numeric:tabular-nums}
.diagnosis-summary-metrics{display:flex;align-items:center;flex-wrap:wrap;gap:12px 24px;font-size:13px;color:var(--text-muted)}
.diagnosis-summary-metrics strong{color:var(--accent-strong)}
.diagnosis-profile-bars{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:12px 16px}
.diagnosis-profile-row{display:grid;gap:6px;min-width:0}
.diagnosis-profile-head{display:flex;justify-content:space-between;gap:8px;font-size:13px;font-variant-numeric:tabular-nums}
@media(max-width:850px){.teaching-kpis{grid-template-columns:repeat(2,minmax(0,1fr))}.teaching-kpis article:nth-child(2n){border-right:0}.teaching-kpis article:nth-child(n+3){border-top:1px solid var(--border-soft)}.dashboard-period{margin-left:0}}
@media(max-width:620px){.teaching-kpis article,.weak-point-list,.teaching-diagnosis-panel{padding:var(--card-padding)}}
</style>
