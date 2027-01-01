<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Target, CalendarPlus, ArrowRight, CheckCircle2, AlertCircle } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { GoalSkillGapResponse, SkillGapStep } from '../api/types'

const props = defineProps<{
  courseId?: number
}>()

const router = useRouter()
const goalText = ref('')
const budgetMinutes = ref(90)
const loading = ref(false)
const error = ref('')
const plan = ref<GoalSkillGapResponse | null>(null)
const importing = ref(false)
const importedDone = ref(false)
const importNotice = ref('')
let planSeq = 0

const QUICK_GOALS = [
  '掌握软件测试等价类划分与边界值分析',
  '梳理需求分析到概要设计的先修流程',
  '突破软件工程核心薄弱知识点',
]

function isSafeInternalRoute(routePath: string): boolean {
  return typeof routePath === 'string' && routePath.startsWith('/') && !routePath.startsWith('//')
}

async function runPlan(preset?: string) {
  if (preset) goalText.value = preset
  if (loading.value) return
  const seq = ++planSeq
  loading.value = true
  error.value = ''
  importNotice.value = ''
  importedDone.value = false
  try {
    const res = await learningApi.planGoalSkillGap({
      ...(props.courseId ? { courseId: props.courseId } : {}),
      goalText: goalText.value.trim(),
      budgetMinutes: budgetMinutes.value,
    })
    if (seq !== planSeq) return
    plan.value = res
  } catch (cause) {
    if (seq !== planSeq) return
    error.value = apiError(cause, '生成目标冲刺路径失败，请稍后重试。')
  } finally {
    if (seq === planSeq) loading.value = false
  }
}

async function importToTodayPlan() {
  if (!plan.value?.sprintSteps?.length || importing.value || importedDone.value) return
  importing.value = true
  importNotice.value = ''
  error.value = ''
  const batch = plan.value.sprintSteps.slice(0, 3)
  let added = 0
  let failed = 0
  try {
    for (const step of batch) {
      try {
        await learningApi.addStudyPlanTodayItem({
          type: step.planType === 'REVIEW' ? 'REVIEW' : (step.planType === 'READING' ? 'READING' : 'PRACTICE'),
          knowledgePointId: step.knowledgePointId,
          minutes: Math.max(5, Math.min(60, step.estimatedMinutes)),
          reason: `目标冲刺：${step.name}（${step.roleLabel}）`,
        })
        added++
      } catch {
        failed++
      }
    }
    if (added > 0) {
      importedDone.value = failed === 0
      importNotice.value = failed > 0
        ? `已成功导入 ${added} 项冲刺任务，另有 ${failed} 项导入失败（请稍后在学习计划中核对）。`
        : `已将 ${added} 项冲刺任务导入今日学习计划。`
    } else if (failed > 0) {
      error.value = '冲刺任务导入今日计划失败，请稍后重试。'
    }
  } finally {
    importing.value = false
  }
}

function goStep(step: SkillGapStep) {
  if (!isSafeInternalRoute(step.actionRoute)) return
  void router?.push(step.actionRoute)
}

function onSessionChanged() {
  planSeq++
  loading.value = false
  importing.value = false
  importedDone.value = false
  plan.value = null
  importNotice.value = ''
  error.value = ''
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
})

onBeforeUnmount(() => {
  planSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="goal-gap-panel" data-testid="goal-skill-gap-panel">
    <div class="gg-head">
      <div class="gg-title">
        <Target :size="16" aria-hidden="true" />
        <strong>目标导向技能缺口与冲刺路径（GenMentor）</strong>
        <span class="gg-sub">输入学习目标与时间预算，自动扣除已稳固先修并生成拓扑冲刺路线</span>
      </div>
      <div class="gg-quick-chips">
        <button
          v-for="q in QUICK_GOALS"
          :key="q"
          type="button"
          class="gg-chip"
          @click="runPlan(q)"
        >
          {{ q }}
        </button>
      </div>
    </div>

    <div class="gg-controls">
      <input
        v-model="goalText"
        type="text"
        maxlength="160"
        placeholder="输入具体学习目标，如：备考软件测试等价类划分"
        aria-label="学习目标"
        data-testid="gg-goal-input"
      />
      <select v-model.number="budgetMinutes" aria-label="时间预算" data-testid="gg-budget-select">
        <option :value="30">预算 30 分钟</option>
        <option :value="60">预算 60 分钟</option>
        <option :value="90">预算 90 分钟</option>
        <option :value="120">预算 120 分钟</option>
        <option :value="180">预算 180 分钟</option>
      </select>
      <button type="button" class="gg-btn-primary" :disabled="loading" data-testid="gg-generate-btn" @click="runPlan()">
        {{ loading ? '规划中…' : '规划冲刺路径' }}
      </button>
    </div>

    <p v-if="error" class="gg-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>
    <p v-if="importNotice" class="gg-ok" role="status">
      <CheckCircle2 :size="13" aria-hidden="true" />
      <span>{{ importNotice }}</span>
    </p>

    <div v-if="plan" class="gg-result" data-testid="gg-result">
      <div class="gg-stats">
        <span class="gg-stat-pill accent">目标就绪度 {{ plan.goalReadinessPercent }}%</span>
        <span class="gg-stat-pill">跳过已掌握先修 {{ plan.masteredSkipCount }} 个（省约 {{ plan.savedMinutes }} min）</span>
        <span class="gg-stat-pill">本轮计划 {{ plan.plannedMinutes }} / {{ plan.budgetMinutes }} min</span>
        <button
          v-if="plan.sprintSteps.length"
          type="button"
          class="gg-btn-outline"
          :disabled="importing"
          data-testid="gg-import-today-btn"
          @click="importToTodayPlan"
        >
          <CalendarPlus :size="14" aria-hidden="true" />
          <span>{{ importing ? '导入中…' : '导入今日学习计划' }}</span>
        </button>
      </div>
      <p class="gg-note">{{ plan.summaryNote }}</p>

      <ol v-if="plan.sprintSteps.length" class="gg-steps">
        <li v-for="step in plan.sprintSteps" :key="step.knowledgePointId" class="gg-step-card">
          <div class="gg-step-main">
            <span class="gg-step-index">0{{ step.stepOrder }}</span>
            <div class="gg-step-copy">
              <strong>{{ step.name }} <span class="gg-role-tag">{{ step.roleLabel }}</span></strong>
              <small>{{ step.reason }} · 预计 {{ step.estimatedMinutes }} min</small>
            </div>
          </div>
          <button type="button" class="gg-step-btn" @click="goStep(step)">
            <span>{{ step.actionLabel }}</span>
            <ArrowRight :size="13" aria-hidden="true" />
          </button>
        </li>
      </ol>
      <p v-else class="gg-empty">目标技能及其先修均已达标，当前无须额外补学！</p>
      <p v-if="plan.overflowSteps.length" class="gg-overflow-hint">
        另有 {{ plan.overflowSteps.length }} 个缺口节点超出当前预算，可在完成本轮后顺延冲刺：{{ plan.overflowSteps.map(s => s.name).join('、') }}
      </p>
    </div>
  </section>
</template>

<style scoped>
.goal-gap-panel {
  display: grid;
  gap: 12px;
  padding: 18px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  font-variant-numeric: tabular-nums;
}

.gg-head {
  display: grid;
  gap: 8px;
}

.gg-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-body);
}

.gg-sub {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}

.gg-quick-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.gg-chip {
  min-height: 28px;
  padding: 2px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
}

.gg-chip:hover {
  border-color: var(--accent);
  color: var(--accent-strong);
}

.gg-controls {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.gg-controls input {
  flex: 1 1 240px;
  min-width: 0;
  min-height: 36px;
  padding: 0 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
}

.gg-controls select {
  min-height: 36px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-caption);
}

.gg-btn-primary,
.gg-btn-outline,
.gg-step-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 34px;
  padding: 0 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
}

.gg-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}

.gg-btn-outline {
  border: 1px solid var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.gg-step-btn {
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--accent-strong);
}

.gg-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.gg-ok {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
}

.gg-result {
  display: grid;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.gg-stats {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.gg-stat-pill {
  padding: 4px 10px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
}

.gg-stat-pill.accent {
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.gg-note,
.gg-empty,
.gg-overflow-hint {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.gg-steps {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.gg-step-card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.gg-step-main {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.gg-step-index {
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 600;
}

.gg-step-copy {
  display: grid;
  gap: 2px;
}

.gg-step-copy strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.gg-step-copy small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.gg-role-tag {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}
</style>
