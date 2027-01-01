<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import AnimatedNumber from './AnimatedNumber.vue'
import { useInViewOnce } from '../composables/useInViewOnce'
import {
  ArrowRight,
  CalendarPlus,
  Check,
  CheckCircle2,
  Clock3,
  Compass,
  GitBranch,
  RefreshCw,
  RotateCcw,
  Sparkles,
  TrendingUp,
} from '@lucide/vue'
import { learningApi } from '../api/client'
import type { CognitiveDiagnosisPathwayResponse, CognitivePathNode, RediagnosisReport } from '../api/types'

const props = withDefaults(defineProps<{
  pathway: CognitiveDiagnosisPathwayResponse
  busyGuidance?: boolean
  busyRediagnose?: boolean
  busyStartCycle?: boolean
  rediagnosisReport?: RediagnosisReport | null
  errorMessage?: string
}>(), {
  busyGuidance: false,
  busyRediagnose: false,
  busyStartCycle: false,
  rediagnosisReport: null,
  errorMessage: '',
})

const emit = defineEmits<{
  'refresh-guidance': []
  'start-cycle': []
  rediagnose: []
}>()

const router = useRouter()

const stepListRef = ref<HTMLElement | null>(null)
const { inView: pathwayInView } = useInViewOnce(stepListRef, { threshold: 0.2 })

const activeReport = computed(() => props.rediagnosisReport ?? props.pathway.activeCycle?.latestRediagnosis ?? null)
const prunedCount = computed(() => Math.max(0, Number(props.pathway.prunedMasteredCount ?? 0)))
const savedMinutes = computed(() => Number(props.pathway.estimatedSavedMinutes ?? prunedCount.value * 15))
const chapterSummaries = computed(() => props.pathway.chapterSummaries ?? [])
const adoptBusyMap = ref<Record<number, boolean>>({})
const adoptedMap = ref<Record<number, boolean>>({})
const adoptFeedback = ref('')

function goRoute(route: string) {
  if (!route) return
  void router.push(route)
}

async function adoptStepToPlan(step: CognitivePathNode) {
  if (typeof learningApi?.addStudyPlanTodayItem !== 'function') return
  const kpId = step.knowledgePointId
  if (adoptBusyMap.value[kpId] || adoptedMap.value[kpId]) return
  adoptBusyMap.value = { ...adoptBusyMap.value, [kpId]: true }
  adoptFeedback.value = ''
  try {
    const isReading = step.actionType === 'READ_SECTION' || step.actionType === 'STUDY_MICRO_LESSON'
    await learningApi.addStudyPlanTodayItem({
      type: isReading ? 'READING' : 'PRACTICE',
      knowledgePointId: kpId,
      minutes: Math.min(60, Math.max(5, step.estimatedMinutes || 15)),
      reason: `[推荐采纳·${step.roleLabel}] ${step.recommendedResource || step.name}`.slice(0, 240),
    })
    adoptedMap.value = { ...adoptedMap.value, [kpId]: true }
    adoptFeedback.value = `已将「${step.name}」加入今日学习计划。`
  } catch {
    adoptFeedback.value = `暂时无法将「${step.name}」加入今日计划，请确认课程小节或练习已启用。`
  } finally {
    const { [kpId]: _done, ...rest } = adoptBusyMap.value
    adoptBusyMap.value = rest
  }
}

function formatTime(value?: string | null) {
  if (!value) return '刚刚'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

function formatScore2(value: number) {
  return (Math.round(value * 100 + Number.EPSILON) / 100).toFixed(2)
}
</script>

<template>
  <section v-if="pathway?.profile" class="pathway-workbench" aria-label="多源认知诊断与闭环导学工作台" data-testid="cognitive-pathway-panel">
    <header class="pathway-header">
      <div class="pathway-profile-copy">
        <div class="pathway-profile-badges">
          <span class="pathway-eyebrow">
            <Compass :size="14" aria-hidden="true" />
            多源认知诊断画像 · {{ pathway.courseName }}
          </span>
          <span class="pathway-profile-pill" data-testid="diagnosis-profile-label">
            {{ pathway.profile.profileLabel }}
          </span>
          <span class="pathway-threshold-tag">达标线 {{ pathway.thresholdPercent }}%</span>
        </div>
        <p class="pathway-profile-reason" data-testid="diagnosis-profile-reason">
          {{ pathway.profile.reason }}
        </p>
      </div>
      <div class="pathway-header-actions">
        <button
          type="button"
          class="button button-outline button-small"
          :disabled="busyGuidance"
          data-testid="pathway-refresh-guidance-btn"
          @click="emit('refresh-guidance')"
        >
          <RefreshCw :size="14" aria-hidden="true" />
          <span>{{ busyGuidance ? '正在生成建议…' : '刷新导学建议' }}</span>
        </button>
        <button
          type="button"
          class="button button-outline button-small"
          :disabled="busyStartCycle"
          data-testid="pathway-start-cycle-btn"
          @click="emit('start-cycle')"
        >
          <RotateCcw :size="14" aria-hidden="true" />
          <span>{{ busyStartCycle ? '重置中…' : '开启新一轮周期' }}</span>
        </button>
      </div>
    </header>

    <div v-if="errorMessage" class="pathway-inline-alert" role="alert" data-testid="pathway-error">
      {{ errorMessage }}
    </div>

    <div v-if="chapterSummaries.length" class="pathway-chapters-box" data-testid="pathway-chapter-summaries">
      <div class="pathway-chapters-head">
        <strong>各章节掌握度横向对比</strong>
        <span>达标线 {{ pathway.thresholdPercent }}%</span>
      </div>
      <div class="pathway-chapter-list">
        <div
          v-for="chapter in chapterSummaries"
          :key="chapter.chapterId"
          class="pathway-chapter-row"
          :data-testid="`pathway-chapter-${chapter.chapterId}`"
        >
          <span class="pathway-chapter-name">{{ chapter.chapterName }}</span>
          <div
            class="pathway-chapter-track"
            role="progressbar"
            :aria-valuenow="Math.max(0, Math.min(100, chapter.averageMasteryPercent))"
            aria-valuemin="0"
            aria-valuemax="100"
            :aria-label="`${chapter.chapterName} 平均掌握度 ${chapter.averageMasteryPercent}%`"
          >
            <i
              class="pathway-chapter-fill"
              :class="{ 'is-low': chapter.averageMasteryPercent < pathway.thresholdPercent }"
              :style="{ width: Math.max(0, Math.min(100, chapter.averageMasteryPercent)) + '%' }"
            ></i>
          </div>
          <span class="pathway-chapter-stat">
            {{ chapter.averageMasteryPercent }}% · {{ chapter.masteredCount }}/{{ chapter.totalCount }} 达标
          </span>
        </div>
      </div>
    </div>

    <div v-if="pathway.pathwaySteps?.length" class="pathway-section">
      <div class="pathway-section-head">
        <h2>
          <GitBranch :size="16" aria-hidden="true" />
          图谱先修约束最简学习路径（共 {{ pathway.pathwaySteps.length }} 步）
        </h2>
        <span class="pathway-formula-note">
          综合出度枢纽权重 0.3 + 掌握偏差 0.5 + 先修就绪度 0.2 规划，自动裁剪已掌握远端节点
        </span>
      </div>
      <p v-if="prunedCount > 0" class="pathway-pruned-banner" data-testid="pathway-pruned-savings">
        本次路径已自动跳过 {{ prunedCount }} 个已达标先修节点（预计减少约 {{ savedMinutes }} 分钟重复学习步骤）
      </p>
      <p v-if="adoptFeedback" class="pathway-adopt-feedback" role="status">{{ adoptFeedback }}</p>

      <ol ref="stepListRef" class="pathway-step-list" :class="{ 'is-chart-in-view': pathwayInView }">
        <li
          v-for="(step, sIdx) in pathway.pathwaySteps"
          :key="step.knowledgePointId"
          class="pathway-step-card"
          :data-testid="`pathway-step-${step.knowledgePointId}`"
        >
          <div class="pathway-step-index">{{ step.stepOrder }}</div>
          <div class="pathway-step-main">
            <div class="pathway-step-top">
              <strong>{{ step.name }}</strong>
              <span
                class="pathway-role-badge"
                :class="{
                  'is-prereq': step.roleCode === 'PREREQ_FIX',
                  'is-guard': step.roleCode === 'RETENTION_GUARD',
                }"
              >{{ step.roleLabel }}</span>
              <span class="pathway-duration-tag">
                <Clock3 :size="12" aria-hidden="true" />
                约 {{ step.estimatedMinutes }} 分钟
              </span>
            </div>

            <div class="pathway-progress-row">
              <div
                class="pathway-progress-bar"
                role="progressbar"
                :aria-valuenow="Math.max(0, Math.min(100, step.thetaPercent))"
                aria-valuemin="0"
                aria-valuemax="100"
                :aria-label="`${step.name} 当前认知状态 ${step.thetaPercent}%`"
              >
                <i :style="{ width: Math.max(0, Math.min(100, step.thetaPercent)) + '%', '--bar-delay': `${Math.min(sIdx * 45, 270)}ms` }"></i>
              </div>
              <span class="pathway-score-nums">
                当前认知状态 <AnimatedNumber :value="step.thetaPercent" :in-view="pathwayInView" suffix="%" />
                <template v-if="typeof step.feynmanScorePercent === 'number'">
                  · 费曼复述 <AnimatedNumber :value="Math.round(step.feynmanScorePercent)" :in-view="pathwayInView" suffix="%" />
                </template>
              </span>
            </div>

            <p class="pathway-step-meta">
              <span v-if="step.prerequisiteNames.length">前置依赖：{{ step.prerequisiteNames.join('、') }} · </span>
              <span>公式优先级 {{ formatScore2(step.priorityScore) }}（出度贡献 {{ formatScore2(step.priorityBreakdown.outdegContribution) }} / 偏差 {{ formatScore2(step.priorityBreakdown.gapContribution) }} / 先修 {{ formatScore2(step.priorityBreakdown.prereqReadyContribution) }}）</span>
            </p>
            <p class="pathway-resource-line">
              匹配资源：<strong>{{ step.recommendedResource }}</strong>
            </p>
          </div>
          <div class="pathway-step-cta">
            <button
              type="button"
              class="pathway-action-primary"
              :data-testid="`pathway-go-${step.knowledgePointId}`"
              @click="goRoute(step.actionRoute)"
            >
              <span>{{ step.actionLabel }}</span>
              <ArrowRight :size="14" aria-hidden="true" />
            </button>
            <button
              type="button"
              class="button button-outline button-small"
              :disabled="Boolean(adoptBusyMap[step.knowledgePointId] || adoptedMap[step.knowledgePointId])"
              :data-testid="`pathway-adopt-${step.knowledgePointId}`"
              @click="adoptStepToPlan(step)"
            >
              <Check v-if="adoptedMap[step.knowledgePointId]" :size="13" aria-hidden="true" />
              <CalendarPlus v-else :size="13" aria-hidden="true" />
              <span>{{ adoptedMap[step.knowledgePointId] ? '已加入今日计划' : '加入今日计划' }}</span>
            </button>
            <RouterLink
              v-if="adoptedMap[step.knowledgePointId]"
              class="pathway-plan-link"
              :data-testid="`pathway-goto-plan-${step.knowledgePointId}`"
              to="/study-plan"
            >
              去执行 →
            </RouterLink>
          </div>
        </li>
      </ol>
    </div>

    <div v-if="pathway.guidance" class="pathway-guidance-box" data-testid="pathway-guidance-box">
      <div class="pathway-guidance-head">
        <strong>
          <Sparkles :size="15" aria-hidden="true" />
          可解释导学建议
        </strong>
        <span
          class="pathway-source-pill"
          :class="{ 'is-fallback': pathway.guidance.source === 'RULE_FALLBACK' }"
          data-testid="guidance-source-badge"
        >
          {{ pathway.guidance.source === 'RULE_FALLBACK' ? '规则引擎离线兜底' : 'AI 循证导学' }}
        </span>
      </div>
      <p class="pathway-guidance-overview">{{ pathway.guidance.overview }}</p>
      <ul v-if="pathway.guidance.stepAdvice?.length" class="pathway-advice-list">
        <li v-for="(item, idx) in pathway.guidance.stepAdvice" :key="`${idx}-${item.knowledgePoint}`">
          <strong>{{ item.knowledgePoint }}：</strong>{{ item.focus }} <em>{{ item.resourceTip }}</em>
        </li>
      </ul>
      <p v-if="pathway.guidance.evidenceHighlights?.length" class="pathway-evidence-note">
        参考图谱三元组：{{ pathway.guidance.evidenceHighlights.join('；') }}
      </p>
      <p class="pathway-guidance-footer">{{ pathway.guidance.encouragement }}</p>
    </div>

    <footer class="pathway-closure-bar" data-testid="pathway-closure-bar">
      <div class="pathway-closure-meta">
        <TrendingUp :size="16" aria-hidden="true" />
        <div>
          <strong>学习效果再诊断闭环</strong>
          <small>
            基线建立于 {{ formatTime(pathway.activeCycle?.createdAt) }}
            <template v-if="activeReport">
              · 最近再诊断：{{ activeReport.summary }}
            </template>
          </small>
        </div>
      </div>
      <button
        type="button"
        class="pathway-action-primary"
        :disabled="busyRediagnose || !pathway.activeCycle?.cycleId"
        data-testid="pathway-rediagnose-btn"
        @click="emit('rediagnose')"
      >
        <CheckCircle2 :size="14" aria-hidden="true" />
        <span>{{ busyRediagnose ? '正在再诊断…' : '完成学习并再诊断' }}</span>
      </button>
    </footer>

    <div v-if="activeReport" class="pathway-rediagnosis-report" data-testid="rediagnosis-report">
      <div class="pathway-rediagnosis-head">
        <strong>本轮再诊断前后测对比</strong>
        <span>
          平均变化 {{ activeReport.averageGain >= 0 ? '+' : '' }}{{ activeReport.averageGain }}% ·
          达标移出 {{ activeReport.resolvedWeakCount }} / {{ activeReport.totalTargetCount }} 项
        </span>
      </div>
      <div class="rediagnosis-delta-list">
        <article
          v-for="item in activeReport.nodeDeltas"
          :key="item.knowledgePointId"
          class="rediagnosis-delta-row"
          :data-testid="`rediagnosis-node-${item.knowledgePointId}`"
        >
          <div class="rediagnosis-delta-copy">
            <div class="rediagnosis-delta-title">
              <strong>{{ item.knowledgePointName }}</strong>
              <span
                class="rediagnosis-badge"
                :class="{
                  'is-resolved': item.outcome === 'RESOLVED',
                  'is-reinforce': item.outcome === 'NEEDS_REINFORCEMENT',
                }"
              >{{ item.outcomeLabel }}</span>
              <span class="rediagnosis-scores">
                {{ item.beforePercent }}% → {{ item.afterPercent }}%
                （{{ item.deltaPercent >= 0 ? '+' : '' }}{{ item.deltaPercent }}%）
              </span>
            </div>
            <p>{{ item.explanation }}</p>
            <small>后续建议：{{ item.adjustedResource }}</small>
          </div>
          <button
            type="button"
            class="button button-outline button-small"
            :data-testid="`rediagnosis-action-${item.knowledgePointId}`"
            @click="goRoute(item.adjustedRoute)"
          >
            {{ item.adjustedActionLabel }}
            <ArrowRight :size="13" aria-hidden="true" />
          </button>
        </article>
      </div>
    </div>
  </section>
</template>

<style scoped>
.pathway-workbench {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  font-variant-numeric: tabular-nums;
}

.pathway-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
}

.pathway-profile-copy {
  display: grid;
  gap: 6px;
  min-width: 0;
  flex: 1;
}

.pathway-profile-badges {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.pathway-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-caption);
  font-weight: 650;
  color: var(--accent-strong);
}

.pathway-profile-pill {
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 700;
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.pathway-threshold-tag {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  color: var(--text-muted);
  background: var(--surface-tint);
}

.pathway-profile-reason {
  margin: 0;
  font-size: var(--fs-body);
  line-height: 1.6;
  color: var(--text);
  overflow-wrap: anywhere;
}

.pathway-header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.pathway-inline-alert {
  padding: 12px;
  border-radius: var(--radius-sm);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.pathway-section {
  display: grid;
  gap: 12px;
  min-width: 0;
}

.pathway-section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
}

.pathway-section-head h2 {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  font-size: var(--fs-title-sm);
  color: var(--text);
}

.pathway-formula-note {
  font-size: var(--fs-caption);
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.pathway-step-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 12px;
}

.pathway-step-card {
  display: grid;
  grid-template-columns: 32px minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px 16px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  transition: border-color var(--motion), background-color var(--motion);
}

.pathway-step-card:hover {
  border-color: var(--border-strong);
}

.pathway-step-index {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 700;
}

.pathway-step-main {
  display: grid;
  gap: 6px;
  min-width: 0;
}

.pathway-step-top {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.pathway-step-top strong {
  font-size: var(--fs-reading);
  color: var(--text);
  overflow-wrap: anywhere;
}

.pathway-role-badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.pathway-role-badge.is-prereq {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.pathway-role-badge.is-guard {
  color: var(--text-muted);
  background: var(--surface-tint);
}

.pathway-duration-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.pathway-progress-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.pathway-progress-bar {
  flex: 0 1 180px;
  min-width: 110px;
  height: 6px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}

.pathway-progress-bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
  transform: scaleX(0);
  transform-origin: left center;
  transition: transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms), width 520ms var(--ease-out-expo);
}

.is-chart-in-view .pathway-progress-bar i {
  transform: scaleX(1);
}

.pathway-score-nums {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.pathway-step-meta,
.pathway-resource-line {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.pathway-resource-line strong {
  color: var(--text);
  font-weight: 600;
}

.pathway-step-cta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.pathway-plan-link {
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  text-decoration: none;
  white-space: nowrap;
}

.pathway-plan-link:hover {
  text-decoration: underline;
}

.pathway-pruned-banner,
.pathway-adopt-feedback {
  margin: 0;
  padding: 8px 12px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.pathway-chapters-box {
  display: grid;
  gap: 10px;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.pathway-chapters-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: var(--fs-small);
  color: var(--text);
}

.pathway-chapters-head span {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.pathway-chapter-list {
  display: grid;
  gap: 8px;
}

.pathway-chapter-row {
  display: grid;
  grid-template-columns: minmax(100px, 160px) minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px 12px;
  font-size: var(--fs-caption);
}

.pathway-chapter-name {
  color: var(--text);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pathway-chapter-track {
  height: 8px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
}

.pathway-chapter-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 320ms var(--ease-out-expo);
}

.pathway-chapter-fill.is-low {
  background: var(--warning);
}

.pathway-chapter-stat {
  color: var(--text-muted);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.pathway-action-primary {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 6px 12px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: var(--accent);
  color: var(--on-accent);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), opacity var(--motion), transform var(--motion);
}

.pathway-action-primary:hover:not(:disabled) {
  background: var(--accent-strong);
}

.pathway-action-primary:active:not(:disabled) {
  transform: scale(0.97);
}

.pathway-action-primary:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.pathway-guidance-box {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 16px;
  background: var(--surface-tint);
  border-radius: var(--radius-sm);
}

.pathway-guidance-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.pathway-guidance-head strong {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-body);
  color: var(--text);
}

.pathway-source-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--accent-strong);
  background: var(--surface);
}

.pathway-source-pill.is-fallback {
  color: var(--text-muted);
}

.pathway-guidance-overview {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.65;
  color: var(--text);
  overflow-wrap: anywhere;
}

.pathway-advice-list {
  margin: 0;
  padding-left: 20px;
  display: grid;
  gap: 5px;
  font-size: var(--fs-small);
  line-height: 1.55;
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.pathway-advice-list strong {
  color: var(--text);
}

.pathway-advice-list em {
  font-style: normal;
  color: var(--accent-strong);
}

.pathway-evidence-note,
.pathway-guidance-footer {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.pathway-closure-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  padding-top: 12px;
  border-top: 1px solid var(--border-soft);
}

.pathway-closure-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  color: var(--accent-strong);
}

.pathway-closure-meta > div {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.pathway-closure-meta strong {
  font-size: var(--fs-body);
  color: var(--text);
}

.pathway-closure-meta small {
  font-size: var(--fs-caption);
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.pathway-rediagnosis-report {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.pathway-rediagnosis-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: var(--fs-small);
}

.pathway-rediagnosis-head span {
  color: var(--accent-strong);
  font-weight: 600;
}

.rediagnosis-delta-list {
  display: grid;
  gap: 8px;
}

.rediagnosis-delta-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  min-width: 0;
  padding: 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.rediagnosis-delta-copy {
  display: grid;
  gap: 4px;
  min-width: 0;
  flex: 1;
  overflow-wrap: anywhere;
}

.rediagnosis-delta-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.rediagnosis-badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.rediagnosis-badge.is-resolved {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.rediagnosis-badge.is-reinforce {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.rediagnosis-scores {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--text);
}

.rediagnosis-delta-copy p,
.rediagnosis-delta-copy small {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

@media (max-width: 900px) {
  .pathway-step-card {
    grid-template-columns: 28px minmax(0, 1fr);
  }

  .pathway-step-cta {
    grid-column: 1 / -1;
  }
}

@media (max-width: 620px) {
  .pathway-step-card,
  .pathway-guidance-box,
  .pathway-rediagnosis-report {
    padding: var(--card-padding);
  }
}

@media (prefers-reduced-motion: reduce) {
  .pathway-progress-bar i {
    transform: none;
    transition: none;
  }
}
</style>
