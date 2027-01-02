<script setup lang="ts">
import PomodoroTimer from '../components/PomodoroTimer.vue'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ArrowRight, BookOpenCheck, CalendarDays, CircleAlert, Clock3, RotateCcw, SkipForward, Timer, X } from '@lucide/vue'
import { RouterLink, useRouter } from 'vue-router'
import { learningApi, type StudyPlan, type StudyPlanForecast, type StudyPlanTask } from '../api/client'
import { useFocusTimer } from '../composables/useFocusTimer'
import SectionHeading from '../components/SectionHeading.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import { useInViewOnce } from '../composables/useInViewOnce'
import { vReveal } from '../directives/vReveal'
interface TaskHint {
  taskId: number
  title: string
  type: StudyPlanTask['type']
  path: string
  message: string
}
const router=useRouter()
const focusTimer=useFocusTimer()
const plan=ref<StudyPlan|null>(null)
const forecast=ref<StudyPlanForecast|null>(null)
const forecastCardRef=ref<HTMLElement|null>(null)
const { inView: forecastInView }=useInViewOnce(forecastCardRef)
const budget=ref(45)
const scheduleMode=ref<'BLOCKED'|'INTERLEAVED'>('BLOCKED')
const loading=ref(true)
const saving=ref(false)
const error=ref('')
const planRegenSeq=ref(0)
const taskHint=ref<TaskHint|null>(null)
let hintTimer:ReturnType<typeof setTimeout>|null=null
let loadSeq=0
const used=computed(()=>plan.value?.tasks.filter(task=>task.state==='COMPLETED').reduce((sum,task)=>sum+task.minutes,0)??0)
const scheduled=computed(()=>plan.value?.tasks.reduce((sum,task)=>sum+task.minutes,0)??0)
function isAdoptedTask(task:StudyPlanTask){return Boolean(task.reason&&(task.reason.startsWith('助教建议 · ')||task.reason.includes('推荐采纳')))}
const showReflectionBanner=computed(()=>{
  const tasks=plan.value?.tasks??[]
  if(!tasks.length) return false
  const completedCount=tasks.filter(task=>task.state==='COMPLETED').length
  if(completedCount/tasks.length>=0.8) return true
  const adopted=tasks.filter(isAdoptedTask)
  return adopted.length>0 && adopted.every(task=>task.state==='COMPLETED')
})
function clearHintTimer(){
  if(hintTimer){
    clearTimeout(hintTimer)
    hintTimer=null
  }
}
function scheduleHintDismiss(){
  clearHintTimer()
  hintTimer=setTimeout(()=>{
    taskHint.value=null
    hintTimer=null
  },6500)
}
function dismissTaskHint(){
  clearHintTimer()
  taskHint.value=null
}
function showTaskHint(task:StudyPlanTask,message:string){
  taskHint.value={ taskId:task.id, title:task.title, type:task.type, path:task.path, message }
  scheduleHintDismiss()
}
async function load(){
  const seq=++loadSeq
  loading.value=true;error.value=''
  try{
    const loaded=await learningApi.studyPlanToday()
    if(seq!==loadSeq) return
    plan.value=loaded;budget.value=loaded.budgetMinutes
    if(loaded.scheduleMode==='INTERLEAVED'||loaded.scheduleMode==='BLOCKED') scheduleMode.value=loaded.scheduleMode
    if(typeof learningApi.studyPlanForecast==='function'){
      learningApi.studyPlanForecast(7).then(res=>{if(seq===loadSeq && res) forecast.value=res}).catch(()=>{})
    }
  }catch{
    if(seq===loadSeq) error.value='暂时无法读取每日计划，请检查服务连接后重试。'
  }finally{
    if(seq===loadSeq) loading.value=false
  }
}
async function generate(){
  if(saving.value)return
  const seq=++loadSeq
  saving.value=true;error.value='';dismissTaskHint()
  try{
    const generated = scheduleMode.value === 'INTERLEAVED'
      ? await learningApi.generateStudyPlan(budget.value, 'INTERLEAVED')
      : await learningApi.generateStudyPlan(budget.value)
    if(seq===loadSeq){
      plan.value=generated
      planRegenSeq.value++
    }
  }catch(cause){
    if(seq===loadSeq){const e=cause as {response?:{data?:{message?:string;detail?:string}}};error.value=e.response?.data?.message||e.response?.data?.detail||'计划生成失败，请检查服务连接。'}
  }finally{saving.value=false}
}
async function action(task:StudyPlanTask,kind:'COMPLETE'|'SKIP'){
  if(saving.value)return
  const seq=++loadSeq
  saving.value=true;error.value=''
  try{
    await learningApi.updateStudyPlanTask(task.id,kind)
    if(taskHint.value?.taskId===task.id) dismissTaskHint()
    const refreshed=await learningApi.studyPlanToday()
    if(seq===loadSeq) plan.value=refreshed
  }catch(cause){
    if(seq!==loadSeq) return
    const e=cause as {response?:{data?:{message?:string;detail?:string}}}
    const msg=e.response?.data?.message||e.response?.data?.detail||'请先完成对应课程阅读、正确作答或复习，再标记计划任务完成'
    if(kind==='COMPLETE'){
      showTaskHint(task,msg)
    }else{
      error.value=msg
    }
  }finally{saving.value=false}
}
const forecastMaxMinutes=computed(()=>Math.max(30,...(forecast.value?.items??[]).map(d=>d.estimatedMinutes)))
function shortDate(dateStr:string){return dateStr.length>=10?dateStr.slice(5):dateStr}
function label(type:string){return type==='REVIEW'?'间隔复习':type==='READING'?'课程阅读':'针对练习'}
function startTaskWithFocus(task:StudyPlanTask){
  if(plan.value?.tasks) focusTimer.syncTasks(plan.value.tasks)
  focusTimer.startFocusForTask(task)
  void router.push(task.path)
}
function onLearningChanged(){
  if(!saving.value) void load()
}
onMounted(()=>{
  void load()
  window.addEventListener('learning:changed',onLearningChanged)
})
onBeforeUnmount(()=>{
  clearHintTimer()
  window.removeEventListener('learning:changed',onLearningChanged)
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal title="每日学习计划" description="按到期复习、未读小节与薄弱题生成；完成对应学习后可标记完成"><button class="button button-outline" :disabled="loading||saving" @click="load"><RotateCcw :size="15"/>刷新</button></SectionHeading>
    <div v-if="error" class="inline-notice" role="alert"><CircleAlert :size="16"/><span>{{ error }}</span><button class="text-button" @click="load">重试</button></div>
    <section class="plan-controls workspace-toolbar"><label><Clock3 :size="16"/>每日时间预算<select v-model.number="budget" :disabled="saving"><option :value="15">15 分钟</option><option :value="30">30 分钟</option><option :value="45">45 分钟</option><option :value="60">60 分钟</option><option :value="90">90 分钟</option><option :value="120">120 分钟</option></select></label><label>编排模式<select v-model="scheduleMode" :disabled="saving" data-testid="study-plan-mode-select"><option value="BLOCKED">集中分块</option><option value="INTERLEAVED">交叉穿插</option></select></label><button class="button button-dark" :disabled="loading||saving" @click="generate"><CalendarDays :size="15"/>{{ saving?'保存中…':'生成计划' }}</button><div v-if="plan" class="plan-summary"><span>{{ plan.date }}</span><span>已完成 {{ used }} 分钟</span><span>计划 {{ scheduled }} / {{ plan.budgetMinutes }} 分钟</span></div></section>
    <section
      v-if="forecast?.items?.length"
      ref="forecastCardRef"
      class="plan-forecast-card"
      :class="{ 'is-chart-in-view': forecastInView }"
      data-testid="study-plan-forecast-card"
    >
      <div class="plan-forecast-head">
        <strong>未来 {{ forecast.days }} 天复习负荷预测（FSRS-DSR）</strong>
        <span>累计到期 <AnimatedNumber :value="forecast.totalDueCount" :ready="Boolean(forecast)" :in-view="forecastInView" /> 项 · 峰值 {{ shortDate(forecast.peakDate) }}（约 <AnimatedNumber :value="forecast.peakEstimatedMinutes" :ready="Boolean(forecast)" :in-view="forecastInView" /> 分钟）</span>
      </div>
      <div class="plan-forecast-bars" role="list" aria-label="未来七天到期负荷">
        <div v-for="(day, dayIdx) in forecast.items" :key="day.date" class="plan-forecast-col" role="listitem" :title="`${day.date}：错题 ${day.reviewDueCount} 项，闪卡 ${day.flashcardDueCount} 张，预计 ${day.estimatedMinutes} 分钟`">
          <span class="plan-forecast-val"><AnimatedNumber :value="day.totalCount" :ready="Boolean(forecast)" :in-view="forecastInView" /></span>
          <div class="plan-forecast-track">
            <span
              class="plan-forecast-fill"
              :class="{ 'is-overloaded': day.overloaded }"
              :style="{
                height: `${Math.max(day.totalCount > 0 ? 12 : 4, Math.round((day.estimatedMinutes / forecastMaxMinutes) * 100))}%`,
                '--bar-delay': `${Math.min(dayIdx * 55, 330)}ms`,
              }"
            ></span>
          </div>
          <span class="plan-forecast-date">{{ shortDate(day.date) }}</span>
        </div>
      </div>
    </section>
    <section v-if="showReflectionBanner" class="plan-reflection-banner" role="status" data-testid="plan-srl-reflection-banner">
      <span>今日计划阶段任务已完成，前往认知诊断重新评估掌握增益</span>
      <RouterLink class="button button-outline button-small" to="/recommendations">前往再诊断<ArrowRight :size="14"/></RouterLink>
    </section>
    <AsyncContentBoundary
      :loading="loading"
      :has-data="Boolean(plan?.tasks.length)"
      :empty="!loading && !plan?.tasks.length"
      skeleton="list"
      :skeleton-rows="4"
      min-height="240px"
      loading-title="正在生成今日计划"
      loading-text="正在读取当前账户的到期复习、课程阅读和练习任务。"
      empty-title="今日没有可安排任务"
      empty-text="练习错题或新增课程进度后可以重新生成计划。"
    >
      <ContentSwapStage v-if="plan?.tasks.length" :swap-key="planRegenSeq" variant="rise">
        <StaggerGroup tag="section" class="plan-task-list" :step-ms="40" :max-delay-ms="200">
          <article v-for="(task,index) in plan.tasks" :key="task.id" class="plan-task" :class="['task-'+task.state.toLowerCase(), { 'is-prereq-blocked': taskHint?.taskId===task.id }]"><div class="plan-index">{{ String(index+1).padStart(2,'0') }}</div><div class="plan-task-copy"><div class="plan-task-top"><span class="eyebrow">{{ label(task.type) }}</span><span v-if="isAdoptedTask(task)" class="plan-adopted-badge" data-testid="plan-adopted-badge">已采纳推荐</span><span class="plan-minutes"><Clock3 :size="13"/>{{ task.minutes }} 分钟</span></div><h2>{{ task.title }}</h2><p>{{ task.detail }}</p><small>{{ task.reason }}</small></div><div class="plan-task-actions"><button v-if="task.state==='PENDING'" type="button" class="button button-outline button-small plan-focus-start-btn" title="自动开启番茄专注计时并前往该学习任务" data-testid="plan-task-focus-start" @click="startTaskWithFocus(task)"><Timer :size="14"/><span>专注开始</span></button><RouterLink class="button button-outline button-small" :to="task.path">开始<ArrowRight :size="14"/></RouterLink><button v-if="task.state==='PENDING'" class="icon-button" title="跳过任务" aria-label="跳过任务" :disabled="saving" @click="action(task,'SKIP')"><SkipForward :size="16"/></button><button v-if="task.state==='PENDING'" type="button" class="button button-outline button-small plan-complete-btn" title="完成任务（需先完成对应学习行为）" :disabled="saving" @click="action(task,'COMPLETE')"><BookOpenCheck :size="14"/><span>标记完成</span></button><span v-else class="task-state-label">{{ task.state==='COMPLETED'?'已完成':'已跳过' }}</span></div></article>
        </StaggerGroup>
      </ContentSwapStage>
    </AsyncContentBoundary>
    <Transition name="plan-toast-fade">
      <div
        v-if="taskHint"
        class="plan-hint-toast"
        role="alert"
        aria-live="assertive"
        data-testid="study-plan-hint-toast"
        @mouseenter="clearHintTimer"
        @mouseleave="scheduleHintDismiss"
      >
        <CircleAlert :size="18" class="plan-hint-icon" aria-hidden="true" />
        <div class="plan-hint-copy">
          <strong>暂不能直接完成「{{ taskHint.title }}」</strong>
          <p>{{ taskHint.message }}</p>
          <div class="plan-hint-actions">
            <RouterLink class="plan-hint-link" :to="taskHint.path" @click="dismissTaskHint">
              <span>前往完成{{ label(taskHint.type) }}</span>
              <ArrowRight :size="13" aria-hidden="true" />
            </RouterLink>
          </div>
        </div>
        <button type="button" class="plan-hint-close" aria-label="关闭提示" @click="dismissTaskHint">
          <X :size="15" aria-hidden="true" />
        </button>
      </div>
    </Transition>
    <PomodoroTimer :tasks="plan?.tasks || []" />
  </div>
</template>

<style scoped>
.plan-task{transition:background var(--motion),box-shadow var(--motion)}
.plan-task-copy h2,.plan-task-copy p,.plan-task-copy small{min-width:0;overflow-wrap:anywhere}
.plan-task.is-prereq-blocked{background:var(--warning-soft);box-shadow:inset 3px 0 0 var(--warning)}
.plan-complete-btn{color:var(--accent-strong);border-color:var(--border-default)}
.plan-focus-start-btn{color:var(--accent-strong);background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 30%,var(--border-default))}
.plan-focus-start-btn:hover{background:var(--surface-tint);border-color:var(--border-focus)}
.plan-adopted-badge{display:inline-flex;align-items:center;padding:2px 8px;border-radius:var(--radius-pill);background:var(--accent-soft);color:var(--accent-strong);font-size:var(--fs-caption);font-weight:600;white-space:nowrap}
.plan-reflection-banner{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;padding:12px 16px;background:var(--accent-soft);border:1px solid color-mix(in srgb,var(--accent) 28%,var(--border-default));border-radius:var(--radius-md);color:var(--accent-strong);font-size:var(--fs-small);font-weight:600}
.plan-forecast-card{display:grid;gap:10px;padding:14px 16px;background:var(--surface);border:1px solid var(--border-soft);border-radius:var(--radius-md);font-variant-numeric:tabular-nums}
.plan-forecast-head{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px;font-size:var(--fs-small);color:var(--text)}
.plan-forecast-head span{color:var(--text-muted);font-size:var(--fs-caption)}
.plan-forecast-bars{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:10px;align-items:end}
.plan-forecast-col{display:grid;gap:4px;justify-items:center}
.plan-forecast-val{font-size:var(--fs-caption);color:var(--text);font-weight:600}
.plan-forecast-track{width:100%;max-width:34px;height:68px;display:flex;align-items:flex-end;background:var(--surface-soft);border-radius:var(--radius-xs);overflow:hidden}
.plan-forecast-fill{width:100%;border-radius:var(--radius-xs);background:var(--accent);transform:scaleY(0);transform-origin:bottom center;transition:transform 800ms var(--ease-out-expo) var(--bar-delay,0ms),height 520ms var(--ease-out-expo)}
.is-chart-in-view .plan-forecast-fill{transform:scaleY(1)}
.plan-forecast-fill.is-overloaded{background:var(--warning)}
.plan-forecast-date{font-size:var(--fs-caption);color:var(--text-muted)}
.plan-hint-toast{position:fixed;right:24px;bottom:24px;z-index:var(--z-toast);display:grid;grid-template-columns:auto minmax(0,1fr) auto;align-items:start;gap:12px;width:min(420px,calc(100vw - 32px));padding:12px 16px;color:var(--text);background:var(--surface);border:1px solid color-mix(in srgb,var(--warning) 45%,var(--border-default));border-left:4px solid var(--warning);border-radius:var(--radius-md);box-shadow:var(--shadow-md)}
.plan-hint-icon{margin-top:2px;color:var(--warning);flex-shrink:0}
.plan-hint-copy{min-width:0}
.plan-hint-copy strong{display:block;color:var(--text);font-size:var(--fs-body);line-height:1.4;overflow-wrap:anywhere}
.plan-hint-copy p{margin:4px 0 0;color:var(--warning);font-size:var(--fs-small);line-height:1.55;overflow-wrap:anywhere}
.plan-hint-actions{margin-top:8px}
.plan-hint-link{display:inline-flex;align-items:center;gap:4px;color:var(--accent-strong);font-size:var(--fs-small);font-weight:600;text-decoration:none}
.plan-hint-link:hover{text-decoration:underline}
.plan-hint-close{width:28px;height:28px;min-height:28px;display:grid;place-items:center;padding:0;color:var(--text-muted);background:transparent;border:0;border-radius:var(--radius-xs);cursor:pointer}
.plan-hint-close:hover{color:var(--text);background:var(--surface-soft)}
.plan-toast-fade-enter-active,.plan-toast-fade-leave-active{transition:opacity var(--motion),transform var(--motion)}
.plan-toast-fade-enter-from,.plan-toast-fade-leave-to{opacity:0;transform:translateY(8px)}
@media (max-width:620px){
  .plan-task{padding:var(--card-padding)}
  .plan-hint-toast{right:14px;left:14px;bottom:76px;width:auto}
}
@media (prefers-reduced-motion:reduce){
  .plan-task,.plan-forecast-fill,.plan-toast-fade-enter-active,.plan-toast-fade-leave-active{transition:none}
  .plan-forecast-fill{transform:scaleY(1)}
}
</style>
