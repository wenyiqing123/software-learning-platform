<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Check, CircleAlert, Clock3, FileCheck2, ShieldCheck } from '@lucide/vue'
import { RouterLink, useRoute } from 'vue-router'
import { apiError, learningApi, type EvaluationSession } from '../api/client'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import SectionHeading from '../components/SectionHeading.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import { vReveal } from '../directives/vReveal'

const route = useRoute()
const consentAccepted = ref(false)
const conditionKey = ref(typeof route.query.conditionKey === 'string' ? route.query.conditionKey : 'METHODS')
const taskKey = ref(typeof route.query.taskKey === 'string' ? route.query.taskKey : 'AI_QA_TASK_1')
const taskOrder = ref(typeof route.query.taskOrder === 'string' ? route.query.taskOrder : 'A→B')
const preScore = ref<number | null>(null)
const postScore = ref<number | null>(null)
const delayedScore = ref<number | null>(null)
const effort = ref<number | null>(null)
const iclScore = ref<number | null>(null)
const eclScore = ref<number | null>(null)
const gclScore = ref<number | null>(null)
const feedback = ref('')

const cl3dDimensions = computed(() => [
  { key: 'icl', label: '内在负荷（ICL）', hint: '任务本身的知识点复杂度', value: iclScore.value },
  { key: 'ecl', label: '外在负荷（ECL）', hint: '界面操作与信息呈现带来的额外负担', value: eclScore.value },
  { key: 'gcl', label: '相关负荷（GCL）', hint: '用于构建理解与图式整合的有效投入', value: gclScore.value },
])

function toggleCl3dScore(key: string, val: number) {
  if (key === 'icl') iclScore.value = iclScore.value === val ? null : val
  else if (key === 'ecl') eclScore.value = eclScore.value === val ? null : val
  else if (key === 'gcl') gclScore.value = gclScore.value === val ? null : val
}
const session = ref<EvaluationSession | null>(null)
const history = ref<EvaluationSession[]>([])
const loading = ref(true)
const saving = ref(false)
const confirmAbandonOpen = ref(false)
const error = ref('')
const notice = ref('')
const elapsed = ref(0)

const assignmentId = computed(() => Number(route.query.assignmentId) || undefined)
watch(
  () => [route.query.conditionKey, route.query.taskKey, route.query.taskOrder, route.query.assignmentId, route.query.taskId] as const,
  ([nextCond, nextTask, nextOrder], [prevCond, prevTask, prevOrder]) => {
    if (nextCond === prevCond && nextTask === prevTask && nextOrder === prevOrder) return
    // 仅在未开始进行中评估会话时同步路由参数，防止冲掉填写中的状态
    if (!session.value || session.value.completedAt) {
      if (typeof nextCond === 'string' && nextCond) conditionKey.value = nextCond
      if (typeof nextTask === 'string' && nextTask) taskKey.value = nextTask
      if (typeof nextOrder === 'string' && nextOrder) taskOrder.value = nextOrder
      void load()
    }
  },
)
let timer: ReturnType<typeof setInterval> | undefined

const serverCompletedPhases = computed<string[]>(() => session.value?.completedPhases || [])
const isPreDone = computed(() => serverCompletedPhases.value.includes('PRE'))
const isPostDone = computed(() => serverCompletedPhases.value.includes('POST'))
const isDelayedDone = computed(() => serverCompletedPhases.value.includes('DELAYED'))
const isSessionCompleted = computed(() => Boolean(session.value?.completedAt))

const elapsedText = computed(() => Math.floor(elapsed.value / 60) + '分 ' + String(elapsed.value % 60).padStart(2, '0') + '秒')

function getEffortAnchor(val: number | null): string {
  switch (val) {
    case 1: return '非常低'
    case 2: return '很低'
    case 3: return '较低'
    case 4: return '偏低'
    case 5: return '中等'
    case 6: return '偏高'
    case 7: return '较高'
    case 8: return '很高'
    case 9: return '非常高'
    default: return ''
  }
}

const wizardSteps = computed(() => [
  {
    id: 1,
    title: '知情说明',
    status: !session.value ? 'current' : 'done',
    statusText: !session.value ? '进行中' : '已确认'
  },
  {
    id: 2,
    title: '前测',
    status: !session.value ? 'pending' : isPreDone.value ? 'done' : 'current',
    statusText: !session.value ? '待开始评估' : isPreDone.value ? '已完成' : '待填写'
  },
  {
    id: 3,
    title: '任务与计时',
    status: !session.value || !isPreDone.value ? 'pending' : (isPostDone.value || isSessionCompleted.value ? 'done' : 'current'),
    statusText: !session.value || !isPreDone.value ? '待前测完成' : (isPostDone.value || isSessionCompleted.value ? '已完成' : '计时中')
  },
  {
    id: 4,
    title: '后测',
    status: !session.value || !isPreDone.value ? 'pending' : isPostDone.value ? 'done' : 'current',
    statusText: !session.value || !isPreDone.value ? '待任务完成' : isPostDone.value ? '已完成' : '待填写'
  },
  {
    id: 5,
    title: 'Paas 心理努力',
    status: !session.value || !isPostDone.value ? 'pending' : isSessionCompleted.value ? 'done' : 'current',
    statusText: !session.value || !isPostDone.value ? '待后测完成' : isSessionCompleted.value ? `${session.value?.psychologicalEffort || effort.value} 级已完成` : '待自评'
  },
  {
    id: 6,
    title: '延后测验',
    status: !session.value ? 'pending' : isDelayedDone.value ? 'done' : 'current',
    statusText: !session.value ? '待解锁' : isDelayedDone.value ? '已补录' : '约定时间补录'
  }
])

function stopTimer() {
  if (timer) {
    clearInterval(timer)
    timer = undefined
  }
}

function syncTimer() {
  stopTimer()
  if (session.value && !session.value.completedAt) {
    updateTimer()
    timer = setInterval(updateTimer, 1000)
  }
}

function updateTimer() {
  if (!session.value?.startedAt || session.value.completedAt) return
  elapsed.value = Math.max(0, Math.floor((Date.now() - new Date(session.value.startedAt).getTime()) / 1000))
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    history.value = await learningApi.evaluationSessions()
    const targetAssId = assignmentId.value
    const match = history.value.find(s =>
      (targetAssId && s.assignmentId === targetAssId && !s.completedAt) ||
      (!targetAssId && !s.completedAt && s.taskKey === taskKey.value)
    )
    if (match) {
      session.value = match
      notice.value = '已从服务器恢复进行中的评估会话。'
      syncTimer()
    }
  } catch (cause) {
    error.value = apiError(cause, '评估记录暂时无法读取。')
  } finally {
    loading.value = false
  }
}

async function start() {
  if (!consentAccepted.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    session.value = await learningApi.startEvaluation({
      conditionKey: conditionKey.value,
      taskKey: taskKey.value,
      taskOrder: taskOrder.value,
      assignmentId: assignmentId.value,
      consentVersion: 'evaluation-v2',
      consentAccepted: true
    })
    syncTimer()
    notice.value = '评估会话已开始，请按当前顺序完成前测、学习任务、后测和主观反馈。'
  } catch (cause) {
    error.value = apiError(cause, '无法开始评估，请检查输入和服务连接。')
  } finally {
    saving.value = false
  }
}

async function measure(phase: 'PRE' | 'POST' | 'DELAYED') {
  if (!session.value || saving.value) return
  const score = phase === 'PRE' ? preScore.value : phase === 'POST' ? postScore.value : delayedScore.value
  if (score === null || score < 0 || score > 100) {
    error.value = '请输入0到100之间的测验得分。'
    return
  }
  saving.value = true
  error.value = ''
  try {
    await learningApi.recordEvaluationMeasurement(session.value.id, { phase, score })
    if (!session.value.completedPhases) session.value.completedPhases = []
    if (!session.value.completedPhases.includes(phase)) {
      session.value.completedPhases.push(phase)
    }
    notice.value = (phase === 'PRE' ? '前测' : phase === 'POST' ? '后测' : '延后测验') + '已保存。'
  } catch (cause) {
    error.value = apiError(cause, '测验结果保存失败，请重试。')
  } finally {
    saving.value = false
  }
}

async function complete() {
  if (!session.value || saving.value) return
  if (!isPreDone.value) {
    error.value = '必须先完成前测 (PRE)'
    return
  }
  if (!isPostDone.value) {
    error.value = '必须先完成后测 (POST)'
    return
  }
  if (effort.value === null) {
    error.value = '请选择 1–9 级心理努力自评'
    return
  }
  saving.value = true
  error.value = ''
  updateTimer()
  try {
    const finished = await learningApi.completeEvaluation(session.value.id, {
      elapsedSeconds: Math.max(1, elapsed.value),
      psychologicalEffort: effort.value,
      feedback: feedback.value,
      ...(iclScore.value != null ? { iclScore: iclScore.value } : {}),
      ...(eclScore.value != null ? { eclScore: eclScore.value } : {}),
      ...(gclScore.value != null ? { gclScore: gclScore.value } : {}),
    })
    session.value = finished
    history.value = [finished, ...history.value.filter(item => item.id !== finished.id)]
    notice.value = '评估已完成，数据仅用于匿名聚合分析。'
    stopTimer()
  } catch (cause) {
    error.value = apiError(cause, '评估完成信息保存失败，请重试。')
  } finally {
    saving.value = false
  }
}

async function reset() {
  if (saving.value) return
  if (session.value && !session.value.completedAt) {
    confirmAbandonOpen.value = true
    return
  }
  clearLocalSession()
}

function clearLocalSession() {
  session.value = null
  preScore.value = null
  postScore.value = null
  delayedScore.value = null
  effort.value = null
  iclScore.value = null
  eclScore.value = null
  gclScore.value = null
  feedback.value = ''
  notice.value = ''
  error.value = ''
  consentAccepted.value = false
  elapsed.value = 0
  stopTimer()
}

async function confirmAbandon() {
  const active = session.value
  if (!active || saving.value) return
  saving.value = true
  error.value = ''
  try {
    await learningApi.abandonEvaluation(active.id)
    confirmAbandonOpen.value = false
    history.value = history.value.filter(item => item.id !== active.id)
    clearLocalSession()
    notice.value = '已放弃本次未完成评估，服务器记录已清除。'
  } catch (cause) {
    confirmAbandonOpen.value = false
    error.value = apiError(cause, '放弃评估会话失败，请重试。')
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  void load()
})

onBeforeUnmount(() => {
  stopTimer()
})
</script>

<template>
  <div class="page-stack evaluation-page">
    <SectionHeading v-reveal title="学习投入与效果记录" description="记录测验成绩、任务用时与心理努力自评（不等同于完整认知负荷测量）">
      <span class="evaluation-status"><ShieldCheck :size="15" />数据按账号隔离</span>
    </SectionHeading>

    <!-- 评估流程 stepper (6 步固定视觉槽位) -->
    <nav class="evaluation-stepper" aria-label="评估流程进度">
      <div
        v-for="s in wizardSteps"
        :key="s.id"
        class="step-item"
        :class="['status-' + s.status]"
      >
        <span class="step-badge">{{ s.id }}</span>
        <div class="step-body">
          <span class="step-title">{{ s.title }}</span>
          <span class="step-desc">{{ s.statusText }}</span>
        </div>
      </div>
    </nav>

    <div v-if="error" class="inline-notice error-notice" role="alert"><CircleAlert :size="16" />{{ error }}</div>
    <div v-if="notice" class="inline-notice success" role="status"><Check :size="16" />{{ notice }}</div>

    <SkeletonCrossfade
      :loading="loading && !session"
      :has-content="!loading || Boolean(session) || Boolean(error)"
      :delay-ms="0"
      min-height="320px"
      label="正在读取评估会话"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="report" :delay-ms="0" :exiting="exiting" label="正在读取评估会话" />
      </template>

      <ContentSwapStage
        :swap-key="Boolean(session)"
        :order="[false, true]"
        variant="slide"
      >
      <section v-if="!session" class="content-section evaluation-consent">
      <div class="evaluation-consent-copy">
        <p class="eyebrow">开始前说明</p>
        <h2>自愿参与，数据用于去标识化统计</h2>
        <p>本流程记录实验条件、任务顺序、前测/后测/延后测验、任务用时、Paas 九点心理努力评分和可选反馈。系统不采集任何生理信号，不把单次评分直接解释为认知负荷，也不预设学习效果结论。</p>
        <ol class="evaluation-protocol">
          <li>阅读知情说明并确认任务条件和顺序。</li>
          <li>完成前测后执行指定课程/问答任务，计时从开始到完成自动记录。</li>
          <li>完成后测和 1–9 级心理努力评分；延后测验可在约定时间补录。</li>
        </ol>
      </div>
      <div class="evaluation-form form-section">
        <label class="form-field"><span class="form-label">实验条件</span>
          <select v-model="conditionKey">
            <option value="METHODS">问答方法对照</option>
            <option value="QWEN_MATRIX">Qwen 基座与 LoRA 对照</option>
            <option value="LEARNING_TASK">课程学习任务</option>
            <option value="AMS_ADAPTIVE">自适应元认知脚手架（AMS）</option>
            <option value="PMS_PLANNED">任务后规划反思脚手架（PMS）</option>
            <option value="HYBRID_AMS_PMS">AMS + PMS 混合脚手架</option>
            <option value="PAIRS_SRL_GUIDED">自主性分层与学习闭环（PAIRS-SRL）</option>
            <option value="STRATEGY_ALWAYS_DIRECT">固定直接解释策略</option>
            <option value="STRATEGY_FIXED_PROBING">固定持续追问策略</option>
            <option value="STRATEGY_EVIDENCE_ADAPTIVE">理解证据自适应策略</option>
          </select>
        </label>
        <label class="form-field"><span class="form-label">任务编号<span class="form-required" aria-hidden="true">*</span></span><input v-model="taskKey" maxlength="120" /></label>
        <label class="form-field"><span class="form-label">任务顺序</span><input v-model="taskOrder" maxlength="120" placeholder="例如 A→B 或 先图谱后直答" /></label>
        <label class="consent-check"><input v-model="consentAccepted" type="checkbox" />我已阅读说明并同意记录本次评估数据</label>
        <button class="button button-dark" :disabled="!consentAccepted || saving" @click="start"><span v-if="saving" class="button-spinner" aria-hidden="true"></span><FileCheck2 v-else :size="16" /><span>开始评估</span></button>
      </div>
    </section>

    <section v-else class="evaluation-workspace">
      <div class="evaluation-topline">
        <div><p class="eyebrow">{{ session.conditionKey }} · {{ session.taskOrder || taskOrder }}</p><h2>{{ session.taskKey }}</h2></div>
        <span class="evaluation-timer"><Clock3 :size="15" />{{ elapsedText }}</span>
      </div>
      <div class="evaluation-grid">
        <article class="evaluation-card">
          <p class="eyebrow">1 · 前测</p><h3>开始学习前完成</h3>
          <label>得分（0–100）<input v-model.number="preScore" type="number" min="0" max="100" :disabled="isPreDone || saving" /></label>
          <button class="button button-outline button-small" :disabled="saving || preScore === null || isPreDone" @click="measure('PRE')">{{ isPreDone ? '前测已保存' : '保存前测' }}</button>
        </article>
        <article class="evaluation-card" :class="{ 'step-blocked': !isPreDone }">
          <p class="eyebrow">2 · 当前任务</p><h3>完成课程学习或问答任务</h3>
          <p>可返回课程、知识图谱、练习或 AI 助教完成任务；用时由系统计时。</p>
          <ContentSwapStage v-if="!isPreDone || Boolean(route.query.taskId)" :swap-key="isPreDone" variant="rise">
            <span v-if="!isPreDone" class="step-blocked-hint">请先完成并保存前测，再解锁此任务。</span>
            <RouterLink v-else-if="route.query.taskId" class="button button-outline button-small" :to="{ path: '/experiment-run', query: { taskId: String(route.query.taskId), assignmentId: assignmentId ? String(assignmentId) : (route.query.assignmentId ? String(route.query.assignmentId) : undefined) } }">进入问答任务</RouterLink>
          </ContentSwapStage>
        </article>
        <article class="evaluation-card" :class="{ 'step-blocked': !isPreDone }">
          <p class="eyebrow">3 · 后测</p><h3>完成任务后填写</h3>
          <ContentSwapStage :swap-key="isPreDone" variant="rise">
            <span v-if="!isPreDone" class="step-blocked-hint">请先完成前测与任务。</span>
            <div v-else class="evaluation-post-fields">
              <label>得分（0–100）<input v-model.number="postScore" type="number" min="0" max="100" :disabled="isPostDone || saving" /></label>
              <button class="button button-outline button-small" :disabled="saving || postScore === null || isPostDone" @click="measure('POST')">{{ isPostDone ? '后测已保存' : '保存后测' }}</button>
            </div>
          </ContentSwapStage>
        </article>
      </div>
      <section class="content-section evaluation-complete" :class="{ 'step-blocked': !isPostDone }">
        <div>
          <p class="eyebrow">4 · Paas 心理努力评分</p>
          <h3 id="effort-title">请评价完成本任务时的心理努力</h3>
          <p id="effort-description">1 = 非常低，3 = 较低，5 = 中等，7 = 较高，9 = 非常高。</p>
        </div>
        <fieldset class="effort-scale" :disabled="!isPostDone || isSessionCompleted || saving" aria-labelledby="effort-title" aria-describedby="effort-description">
          <label v-for="value in 9" :key="value" :class="{ selected: effort === value }">
            <span class="effort-num">{{ value }}</span>
            <input v-model="effort" type="radio" name="effort" :value="value" :aria-label="value + ' 级 · ' + getEffortAnchor(value)" />
          </label>
        </fieldset>
        <div v-if="effort !== null" class="effort-selection-guide">
          已选择：<strong>{{ effort }} 级</strong>（{{ getEffortAnchor(effort) }}）
        </div>
        <div
          class="cl3d-section"
          data-testid="cl3d-section"
          :aria-disabled="!isPostDone || isSessionCompleted || saving"
        >
          <div class="cl3d-header">
            <h4>三维主观认知负荷自评（1–7，可选）</h4>
            <p>分别记录内在负荷 ICL、外在负荷 ECL 与相关负荷 GCL，仅用于去标识化描述性统计。</p>
          </div>
          <div class="cl3d-rows">
            <div v-for="dim in cl3dDimensions" :key="dim.key" class="cl3d-row">
              <div class="cl3d-label-col">
                <span class="cl3d-dim-name">{{ dim.label }}</span>
                <small class="cl3d-dim-hint">{{ dim.hint }}</small>
              </div>
              <div class="cl3d-scale" role="radiogroup" :aria-label="dim.label">
                <button
                  v-for="n in 7"
                  :key="n"
                  type="button"
                  role="radio"
                  class="cl3d-btn"
                  :class="{ 'is-selected': dim.value === n }"
                  :aria-checked="dim.value === n"
                  :data-testid="`cl3d-${dim.key}-${n}`"
                  :disabled="!isPostDone || isSessionCompleted || saving"
                  @click="toggleCl3dScore(dim.key, n)"
                >
                  {{ n }}
                </button>
              </div>
            </div>
          </div>
        </div>
        <label>可选反馈<textarea v-model="feedback" maxlength="2000" rows="2" placeholder="可以描述任务难度、证据是否有帮助或页面体验。"></textarea></label>
        <div class="evaluation-actions">
          <button class="button button-outline" :disabled="saving || isSessionCompleted" @click="reset">放弃本次</button>
          <button class="button button-dark" :disabled="saving || effort === null || !isPostDone || isSessionCompleted" @click="complete"><Check :size="16" />完成并保存</button>
        </div>
      </section>
      <section class="content-section delayed-card">
        <div><p class="eyebrow">5 · 短时延后测验</p><h3>在约定时间补录理解成绩</h3><p>延后测验独立保存，不会改写任务用时或 Paas 评分。</p></div>
        <label>延后测验得分（0–100）<input v-model.number="delayedScore" type="number" min="0" max="100" /></label>
        <button class="button button-outline button-small" :disabled="saving || delayedScore === null" @click="measure('DELAYED')">保存延后测验</button>
      </section>
    </section>
      </ContentSwapStage>
    </SkeletonCrossfade>

    <ConfirmDialog
      :open="confirmAbandonOpen"
      title="放弃本次评估"
      message="放弃后将删除服务端当前未完成的评估会话及已录入的阶段测量，确认继续吗？"
      confirm-label="确认放弃"
      tone="danger"
      :busy="saving"
      @cancel="confirmAbandonOpen = false"
      @confirm="confirmAbandon"
    />

    <section v-if="!loading && history.length" class="content-section evaluation-history">
      <div class="section-title-row"><h2>最近评估会话</h2><span>{{ history.length }} 条</span></div>
      <div class="evaluation-history-row" v-for="item in history" :key="item.id"><strong>{{ item.conditionKey }}</strong><span>{{ item.taskKey }}</span><span>{{ item.completedAt ? '已完成' : '进行中' }}</span><span v-if="item.psychologicalEffort">心理努力 {{ item.psychologicalEffort }}/9</span></div>
    </section>
  </div>
</template>

<style scoped>
.evaluation-page {
  font-variant-numeric: tabular-nums;
}

.evaluation-status,
.evaluation-timer {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
}

/* Stepper 6 slots */
.evaluation-stepper {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 8px;
  min-width: 0;
  margin-bottom: 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  padding: 12px 16px;
}

.step-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px;
  border-radius: var(--radius-sm);
  min-width: 0;
  transition: background-color var(--motion), border-color var(--motion), color var(--motion);
}

.step-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  font-size: var(--fs-caption);
  font-weight: 700;
  flex-shrink: 0;
  background: var(--surface-soft);
  color: var(--text-muted);
  border: 1px solid var(--border-soft);
}

.step-body {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.step-title {
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.step-desc {
  font-size: var(--fs-caption);
  color: var(--text-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* Stepper states */
.step-item.status-done .step-badge {
  background: var(--accent-soft);
  color: var(--accent-strong);
  border-color: var(--accent);
}

.step-item.status-done .step-title {
  color: var(--accent-strong);
}

.step-item.status-current {
  background: var(--surface-soft);
  border: 1px solid var(--accent-soft);
}

.step-item.status-current .step-badge {
  background: var(--accent);
  color: var(--surface);
  border-color: var(--accent);
}

.step-item.status-current .step-title {
  color: var(--text);
  font-weight: 700;
}

.step-item.status-pending {
  opacity: 0.55;
}

.step-blocked {
  opacity: 0.7;
}

.step-blocked-hint {
  display: block;
  font-size: var(--fs-caption);
  color: var(--text-muted);
  margin-top: 6px;
}

.step-item.status-pending .step-title,
.step-item.status-pending .step-desc {
  color: var(--text-muted);
}

.evaluation-consent {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
  gap: 24px;
}

.evaluation-consent h2,
.evaluation-topline h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title);
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.evaluation-topline > div {
  min-width: 0;
}

.evaluation-consent-copy p:not(.eyebrow),
.evaluation-protocol,
.evaluation-workspace p:not(.eyebrow) {
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.65;
}

.evaluation-protocol {
  margin: 12px 0 0;
  padding-left: 20px;
}

.evaluation-protocol li + li {
  margin-top: 6px;
}

.evaluation-form,
.evaluation-workspace,
.evaluation-complete,
.evaluation-card {
  display: grid;
  align-content: start;
  gap: 12px;
  min-width: 0;
}

.evaluation-form {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-content: start;
  padding-inline-start: 20px;
  border-inline-start: 1px solid var(--border-soft);
}

.evaluation-form label,
.evaluation-workspace label:not(.effort-scale label) {
  display: grid;
  gap: 5px;
  min-width: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.evaluation-form > label:first-child,
.evaluation-form > .consent-check {
  grid-column: 1 / -1;
}

.evaluation-form > .consent-check {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
}

.evaluation-form :is(input:not([type=checkbox]), select),
.evaluation-card input,
.evaluation-complete textarea,
.delayed-card input {
  width: 100%;
}

.evaluation-form > .button,
.evaluation-card > .button {
  justify-self: start;
}

.evaluation-topline,
.evaluation-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 12px;
}

.evaluation-actions {
  justify-content: flex-end;
}

.evaluation-timer {
  padding: 6px 12px;
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
}

.evaluation-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.evaluation-card {
  gap: 8px;
  padding: var(--card-padding);
  transition: opacity var(--motion);
}

.evaluation-post-fields {
  display: grid;
  align-content: start;
  gap: 8px;
  min-width: 0;
}

.evaluation-post-fields > .button {
  justify-self: start;
}

.evaluation-card + .evaluation-card {
  border-inline-start: 1px solid var(--border-soft);
}

.evaluation-card :is(p, h3),
.evaluation-complete :is(p, h3),
.delayed-card :is(p, h3) {
  margin: 0;
}

.evaluation-card .eyebrow,
.evaluation-complete .eyebrow,
.delayed-card .eyebrow {
  margin-bottom: 3px;
}

.evaluation-workspace h3 {
  color: var(--text);
  font-size: var(--fs-title-sm);
  line-height: 1.45;
}

.effort-scale {
  display: grid;
  grid-template-columns: repeat(9, minmax(0, 1fr));
  gap: 8px;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}

.effort-scale label {
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 3px;
  min-height: 48px;
  min-width: 44px;
  padding: 4px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--fs-title);
  font-weight: 650;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.effort-scale label:hover,
.effort-scale label.selected {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.effort-scale label:has(:focus-visible) {
  box-shadow: var(--focus-ring);
}

.effort-scale input {
  width: 14px;
  height: 14px;
  margin: 0;
}

.effort-num {
  line-height: 1;
}

.effort-selection-guide {
  font-size: var(--fs-small);
  color: var(--accent-strong);
  padding: 8px 12px;
  background: var(--accent-soft);
  border-radius: var(--radius-sm);
  display: inline-block;
}

.cl3d-section {
  display: grid;
  gap: 10px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.cl3d-header h4 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.cl3d-header p {
  margin: 3px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cl3d-rows {
  display: grid;
  gap: 8px;
}

.cl3d-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.cl3d-label-col {
  display: grid;
  gap: 2px;
  min-width: 180px;
}

.cl3d-dim-name {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.cl3d-dim-hint {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cl3d-scale {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.cl3d-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 34px;
  min-height: 34px;
  padding: 4px 8px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.cl3d-btn:hover:not(:disabled),
.cl3d-btn.is-selected {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.cl3d-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.delayed-card {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(140px, 210px) auto;
  align-items: end;
  gap: 12px;
}

.evaluation-history {
  display: grid;
  gap: 8px;
}

.evaluation-history-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr) minmax(0, 0.65fr) minmax(0, 1fr);
  gap: 12px;
  min-width: 0;
  padding: 12px 0;
  border-bottom: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.evaluation-history-row:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

@media (max-width: 900px) {
  .evaluation-stepper {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .evaluation-consent,
  .delayed-card {
    grid-template-columns: 1fr;
  }
  .evaluation-form {
    border-inline-start: 0;
    border-top: 1px solid var(--border-soft);
    padding: 16px 0 0;
  }
}

@media (max-width: 620px) {
  .evaluation-stepper {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    padding: var(--card-padding);
  }
  .evaluation-grid,
  .evaluation-form {
    grid-template-columns: 1fr;
  }
  .evaluation-card {
    padding: var(--card-padding);
  }
  .evaluation-card + .evaluation-card {
    border-inline-start: 0;
    border-top: 1px solid var(--border-soft);
  }
  .effort-scale {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .evaluation-history-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
