<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowRight, BrainCircuit, CalendarPlus, Check, Clock3, Network, RotateCcw, Target } from '@lucide/vue'
import {
  learningApi,
  type CognitiveDiagnosisPathwayResponse,
  type RecommendationItem,
  type RediagnosisReport,
} from '../api/client'
import SectionHeading from '../components/SectionHeading.vue'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import CognitivePathwayPanel from '../components/CognitivePathwayPanel.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import GoalSkillGapPanel from '../components/GoalSkillGapPanel.vue'
import CycleExpandCards from '../components/CycleExpandCards.vue'
import RevealSection from '../components/RevealSection.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import { useDeckViewMode } from '../composables/useDeckViewMode'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'
import {
  effectiveMasteryPercent,
  normalizeReviewUrgency,
  peakMasteryPercent,
  retentionAlertLabel,
  RETENTION_RULE_SUMMARY,
} from '../domain/masteryRetention'

const router = useRouter()
const cards = ref<RecommendationItem[]>([])
const loading = ref(true)
const error = ref('')
const pathway = ref<CognitiveDiagnosisPathwayResponse | null>(null)
const rediagnosisReport = ref<RediagnosisReport | null>(null)
const busyGuidance = ref(false)
const busyRediagnose = ref(false)
const busyStartCycle = ref(false)
const pathwayError = ref('')
const adoptBusyIds = ref<Record<number, boolean>>({})
const adoptedIds = ref<Record<number, boolean>>({})
const adoptNotice = ref('')
const adoptError = ref('')
const icons = [BrainCircuit, RotateCcw, Network, Target]
let requestId = 0
let pathwayRequestId = 0
const { viewMode } = useDeckViewMode('slp-view-mode-recommendations', 'deck')
const hasCards = computed(() => !error.value && cards.value.length > 0)
const isPathwayMutating = computed(() => busyGuidance.value || busyStartCycle.value || busyRediagnose.value)
async function loadPathway(refreshGuidance = false) {
  if (typeof learningApi?.cognitiveDiagnosisPathway !== 'function') return
  if (refreshGuidance && isPathwayMutating.value) return
  const seq = ++pathwayRequestId
  pathwayError.value = ''
  if (refreshGuidance) busyGuidance.value = true
  try {
    const data = await learningApi.cognitiveDiagnosisPathway(undefined, refreshGuidance)
    if (seq !== pathwayRequestId) return
    pathway.value = data?.profile ? data : null
    if (data?.activeCycle?.latestRediagnosis && !rediagnosisReport.value) {
      rediagnosisReport.value = data.activeCycle.latestRediagnosis
    }
  } catch {
    if (seq === pathwayRequestId && refreshGuidance) pathwayError.value = '导学建议暂时无法刷新，请稍后重试。'
  } finally {
    if (seq === pathwayRequestId) busyGuidance.value = false
  }
}
async function handleStartCycle() {
  if (typeof learningApi?.startDiagnosisCycle !== 'function' || isPathwayMutating.value) return
  const seq = ++pathwayRequestId
  busyStartCycle.value = true
  pathwayError.value = ''
  try {
    const data = await learningApi.startDiagnosisCycle()
    if (seq !== pathwayRequestId) return
    pathway.value = data
    rediagnosisReport.value = null
  } catch {
    if (seq === pathwayRequestId) pathwayError.value = '开启新一轮周期失败，请稍后重试。'
  } finally {
    if (seq === pathwayRequestId) busyStartCycle.value = false
  }
}
async function handleRediagnose() {
  const cycleId = pathway.value?.activeCycle?.cycleId
  if (!cycleId || typeof learningApi?.rediagnoseCycle !== 'function' || isPathwayMutating.value) return
  const seq = ++pathwayRequestId
  busyRediagnose.value = true
  pathwayError.value = ''
  try {
    const report = await learningApi.rediagnoseCycle(cycleId)
    if (seq !== pathwayRequestId) return
    rediagnosisReport.value = report
    await loadPathway(false)
  } catch {
    if (seq === pathwayRequestId) pathwayError.value = '再诊断暂时无法完成，请稍后重试。'
  } finally {
    if (seq === pathwayRequestId) busyRediagnose.value = false
  }
}
async function reload() {
  const request = ++requestId
  loading.value = true
  error.value = ''
  try {
    const [recResponse] = await Promise.all([
      learningApi.recommendations(),
      loadPathway(false),
    ])
    if (request !== requestId) return
    if (!Array.isArray(recResponse)) throw new Error('Invalid recommendation response')
    cards.value = recResponse
  } catch {
    if (request === requestId) { cards.value = []; error.value = '个性化推荐服务暂不可用，请检查连接后重试。' }
  } finally {
    if (request === requestId) loading.value = false
  }
}
function pointId(item: RecommendationItem) {
  const id = item.knowledgePointId ?? item.id
  return Number.isSafeInteger(id) && id > 0 ? id : undefined
}
function practice(item: RecommendationItem) {
  const id = pointId(item)
  if (id !== undefined) void router.push({ path: '/practice', query: { knowledgePointId: String(id) } })
}
function primaryAction(item: RecommendationItem) {
  if (item.primaryRoute && item.primaryRoute.startsWith('/') && !item.primaryRoute.startsWith('//')) {
    void router.push(item.primaryRoute)
    return
  }
  practice(item)
}
function autonomyClass(level?: string | null) {
  const norm = String(level || '').toUpperCase()
  if (norm === 'RED') return 'is-red'
  if (norm === 'GREEN') return 'is-green'
  return 'is-yellow'
}
async function adoptRecommendationToPlan(item: RecommendationItem) {
  if (typeof learningApi?.addStudyPlanTodayItem !== 'function') return
  const kpId = pointId(item)
  if (adoptBusyIds.value[item.id] || adoptedIds.value[item.id]) return
  adoptBusyIds.value = { ...adoptBusyIds.value, [item.id]: true }
  adoptError.value = ''
  adoptNotice.value = ''
  try {
    const actionType = String(item.primaryActionType || '').toUpperCase()
    const isReading = actionType === 'READING' || actionType === 'MICRO_LESSON'
    const reasonText = `[推荐采纳·${item.autonomyLabel || '学习建议'}] ${item.reason || item.title}`.slice(0, 240)
    await learningApi.addStudyPlanTodayItem({
      type: isReading ? 'READING' : 'PRACTICE',
      ...(isReading && item.sectionId ? { targetId: item.sectionId } : {}),
      ...(kpId !== undefined ? { knowledgePointId: kpId } : {}),
      minutes: isReading ? 15 : 10,
      reason: reasonText,
    })
    adoptedIds.value = { ...adoptedIds.value, [item.id]: true }
    adoptNotice.value = `已将「${item.title}」加入今日学习计划。`
  } catch {
    adoptError.value = `未能将「${item.title}」加入今日计划，请确认该知识点已绑定启用小节或题目。`
  } finally {
    const { [item.id]: _done, ...rest } = adoptBusyIds.value
    adoptBusyIds.value = rest
  }
}
function graph(item: RecommendationItem) {
  if (item.knowledgePoint) void router.push({ path: '/knowledge', query: { entity: item.knowledgePoint } })
}
function refreshRecommendations() { void reload() }
onMounted(() => {
  void reload()
  window.addEventListener('learning:changed', refreshRecommendations)
})
onBeforeUnmount(() => {
  requestId++
  pathwayRequestId++
  window.removeEventListener('learning:changed', refreshRecommendations)
})
</script>

<template>
  <div class="page-stack">
    <SectionHeading v-reveal title="为你推荐" description="基于掌握度、错题与先修关系的可解释规则推荐。">
      <div class="rec-header-tools">
        <div v-squash-track="{ variant: 'surface' }" class="rec-mode-switch" role="tablist" aria-label="推荐展示模式">
          <button type="button" role="tab" class="rec-mode-btn" :class="{ active: viewMode === 'deck' }" :aria-selected="viewMode === 'deck'" data-testid="rec-mode-deck" @click="viewMode = 'deck'">滚轮聚焦</button>
          <button type="button" role="tab" class="rec-mode-btn" :class="{ active: viewMode === 'list' }" :aria-selected="viewMode === 'list'" data-testid="rec-mode-list" @click="viewMode = 'list'">全部列表</button>
        </div>
        <button class="button button-outline" :disabled="loading" @click="reload"><RotateCcw :size="15" />{{ loading ? '正在读取' : '刷新推荐' }}</button>
      </div>
    </SectionHeading>
    <RevealSection v-if="pathway?.profile && (!error || hasCards)" :delay="40" :class="{ 'is-refreshing': loading }">
      <CognitivePathwayPanel
        :pathway="pathway"
        :busy-guidance="busyGuidance"
        :busy-rediagnose="busyRediagnose"
        :busy-start-cycle="busyStartCycle"
        :rediagnosis-report="rediagnosisReport"
        :error-message="pathwayError"
        @refresh-guidance="loadPathway(true)"
        @start-cycle="handleStartCycle"
        @rediagnose="handleRediagnose"
      />
    </RevealSection>
    <GoalSkillGapPanel :course-id="pathway?.courseId" />
    <AsyncContentBoundary
      :loading="loading"
      :has-data="hasCards"
      :error="error"
      :empty="!loading && !error && !hasCards"
      skeleton="deck"
      :skeleton-rows="4"
      min-height="356px"
      loading-title="正在读取学习建议"
      loading-text="正在整理当前账户的掌握度、错题与先修关系。"
      error-title="暂时无法确认推荐内容"
      retry-label="重试"
      empty-title="当前暂无学习建议"
      empty-text="可以先完成课程练习，再刷新查看服务端推荐。"
      empty-action-label="开始练习"
      @retry="reload"
      @action="router.push('/practice')"
    >
      <ContentSwapStage
        :swap-key="viewMode"
        :order="['deck', 'list']"
      >
        <CycleExpandCards
          v-if="viewMode === 'deck'"
          :items="cards"
          :item-key="(item) => item.id"
          :expanded-height="232"
          :enable-wheel="true"
          aria-label="学习建议聚焦卡片组"
        >
          <template #header="{ item, index, isActive }">
            <div class="rec-deck-head">
              <span class="rec-deck-icon"><component :is="icons[index % icons.length]" :size="17" /></span>
              <span
                v-if="item.autonomyLevel"
                class="rec-autonomy-badge"
                :class="autonomyClass(item.autonomyLevel)"
                :data-testid="`rec-autonomy-${item.id}`"
              >
                {{ item.autonomyLabel || '自主调节' }}
              </span>
              <span class="recommend-kind">{{ item.kind || '学习建议' }}</span>
              <h3 class="rec-deck-title">{{ item.title }}</h3>
              <div class="rec-deck-head-meta">
                <span
                  v-if="retentionAlertLabel(item)"
                  class="rec-retention-badge"
                  :class="'urgency-' + normalizeReviewUrgency(item).toLowerCase()"
                >
                  <Clock3 :size="12" aria-hidden="true" />
                  {{ retentionAlertLabel(item) }}
                </span>
                <span v-if="!isActive && typeof item.effectiveMastery === 'number'" class="rec-retention-meta">
                  保持 {{ effectiveMasteryPercent(item) }}%
                </span>
              </div>
            </div>
          </template>

          <template #body="{ item }">
            <div class="rec-deck-body">
              <div class="rec-deck-metrics">
                <span v-if="typeof item.effectiveMastery === 'number'" class="rec-retention-meta">
                  保持 {{ effectiveMasteryPercent(item) }}% / 峰值 {{ peakMasteryPercent(item) }}%
                </span>
                <span v-if="Number.isFinite(item.score)" class="rec-score" title="仅用于推荐排序，不代表掌握度">排序分 {{ item.score }}</span>
              </div>
              <p class="rec-deck-reason">{{ item.reason }}</p>
              <p v-if="item.transferPrior?.notice" class="rec-transfer-hint" data-testid="rec-transfer-prior">{{ item.transferPrior.notice }}</p>
              <div class="rec-actions rec-deck-actions">
                <button class="button button-dark button-small" :disabled="pointId(item) === undefined && !item.primaryRoute" @click.stop="primaryAction(item)">{{ item.primaryActionLabel || '针对练习' }} <ArrowRight :size="14" /></button>
                <button
                  type="button"
                  class="button button-outline button-small"
                  :disabled="Boolean(adoptBusyIds[item.id] || adoptedIds[item.id])"
                  :data-testid="`rec-adopt-plan-${item.id}`"
                  @click.stop="adoptRecommendationToPlan(item)"
                >
                  <Check v-if="adoptedIds[item.id]" :size="14" aria-hidden="true" />
                  <CalendarPlus v-else :size="14" aria-hidden="true" />
                  <span>{{ adoptedIds[item.id] ? '已加入今日计划' : (adoptBusyIds[item.id] ? '加入中…' : '加入今日计划') }}</span>
                </button>
                <RouterLink v-if="adoptedIds[item.id]" class="rec-plan-go-link" :data-testid="`rec-goto-plan-${item.id}`" to="/study-plan" @click.stop>去执行 →</RouterLink>
                <button class="button button-outline button-small" :disabled="!item.knowledgePoint" @click.stop="graph(item)">查看图谱 <Network :size="14" /></button>
                <RouterLink v-if="normalizeReviewUrgency(item) !== 'FRESH'" class="button button-outline button-small" to="/review" @click.stop>间隔复习</RouterLink>
              </div>
            </div>
          </template>
        </CycleExpandCards>

        <StaggerGroup v-else tag="section" class="recommendation-list" :step-ms="45" :max-delay-ms="225" aria-label="学习建议">
          <article v-for="(item, index) in cards" :key="item.id" class="recommendation-row">
            <span class="rec-icon"><component :is="icons[index % icons.length]" :size="18" /></span>
            <div class="rec-copy">
              <div>
                <span
                  v-if="item.autonomyLevel"
                  class="rec-autonomy-badge"
                  :class="autonomyClass(item.autonomyLevel)"
                  :data-testid="`rec-autonomy-list-${item.id}`"
                >
                  {{ item.autonomyLabel || '自主调节' }}
                </span>
                <span class="recommend-kind">{{ item.kind || '学习建议' }}</span>
                <span
                  v-if="retentionAlertLabel(item)"
                  class="rec-retention-badge"
                  :class="'urgency-' + normalizeReviewUrgency(item).toLowerCase()"
                >
                  <Clock3 :size="12" aria-hidden="true" />
                  {{ retentionAlertLabel(item) }}
                </span>
                <span v-if="typeof item.effectiveMastery === 'number'" class="rec-retention-meta">
                  保持 {{ effectiveMasteryPercent(item) }}% / 峰值 {{ peakMasteryPercent(item) }}%
                </span>
                <span v-if="Number.isFinite(item.score)" class="rec-score" title="仅用于推荐排序，不代表掌握度">排序分 {{ item.score }}</span>
              </div>
              <h3>{{ item.title }}</h3><p>{{ item.reason }}</p>
              <p v-if="item.transferPrior?.notice" class="rec-transfer-hint" data-testid="rec-transfer-prior">{{ item.transferPrior.notice }}</p>
            </div>
            <div class="rec-actions">
              <button class="button button-dark button-small" :disabled="pointId(item) === undefined && !item.primaryRoute" @click="primaryAction(item)">{{ item.primaryActionLabel || '针对练习' }} <ArrowRight :size="14" /></button>
              <button
                type="button"
                class="button button-outline button-small"
                :disabled="Boolean(adoptBusyIds[item.id] || adoptedIds[item.id])"
                :data-testid="`rec-adopt-plan-${item.id}`"
                @click="adoptRecommendationToPlan(item)"
              >
                <Check v-if="adoptedIds[item.id]" :size="14" aria-hidden="true" />
                <CalendarPlus v-else :size="14" aria-hidden="true" />
                <span>{{ adoptedIds[item.id] ? '已加入今日计划' : (adoptBusyIds[item.id] ? '加入中…' : '加入今日计划') }}</span>
              </button>
              <RouterLink v-if="adoptedIds[item.id]" class="rec-plan-go-link" :data-testid="`rec-goto-plan-${item.id}`" to="/study-plan">去执行 →</RouterLink>
              <button class="button button-outline button-small" :disabled="!item.knowledgePoint" @click="graph(item)">查看图谱 <Network :size="14" /></button>
              <RouterLink v-if="normalizeReviewUrgency(item) !== 'FRESH'" class="button button-outline button-small" to="/review">间隔复习</RouterLink>
            </div>
          </article>
        </StaggerGroup>
      </ContentSwapStage>
    </AsyncContentBoundary>
    <p v-if="adoptNotice" class="rec-adopt-notice" role="status" data-testid="rec-adopt-notice">
      <span>{{ adoptNotice }}</span>
      <RouterLink to="/study-plan">前往今日计划</RouterLink>
    </p>
    <p v-if="adoptError" class="rec-adopt-error" role="alert" data-testid="rec-adopt-error">{{ adoptError }}</p>
    <div v-if="hasCards" class="recommend-formula"><strong>可解释规则推荐依据</strong><span>{{ RETENTION_RULE_SUMMARY }} 红/黄/绿引导自主权分层借鉴 PAIRS-SRL 框架，基于确定性多维阈值与先修拓扑规则划分；排序分仅作优先级参考，不代表已验证的学习成效。</span></div>
  </div>
</template>

<style scoped>
.rec-header-tools{display:flex;align-items:center;flex-wrap:wrap;gap:10px}
.rec-mode-switch{display:inline-flex;gap:3px;padding:3px;background:var(--surface-soft);border:1px solid var(--border-default);border-radius:var(--radius-sm)}
.rec-mode-btn{min-height:28px;padding:4px 10px;border:0;border-radius:var(--radius-xs);background:transparent;color:var(--text-muted);font-size:var(--fs-caption);font-weight:600;cursor:pointer}
.rec-mode-btn.active{color:var(--accent-strong);background:var(--surface);box-shadow:var(--shadow-xs)}
.rec-deck-head{display:flex;align-items:center;gap:10px;width:100%;min-width:0}
.rec-deck-icon{width:32px;height:32px;flex:none;display:grid;place-items:center;border-radius:var(--radius-sm);color:var(--accent);background:var(--accent-soft)}
.rec-deck-title{margin:0;flex:1 1 auto;min-width:0;color:var(--text);font-size:var(--fs-reading);font-weight:650;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.rec-deck-head-meta{display:inline-flex;align-items:center;gap:8px;flex:none}
.rec-deck-body{display:flex;flex-direction:column;justify-content:space-between;gap:10px;height:100%;min-width:0;padding-top:10px}
.rec-deck-metrics{display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px}
.rec-deck-reason{margin:0;color:var(--text-muted);font-size:var(--fs-body);line-height:1.55;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.rec-deck-actions{display:flex;flex-wrap:wrap;gap:8px;margin-top:auto}
.rec-retention-badge{display:inline-flex;align-items:center;gap:4px;padding:3px 8px;border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:600;font-variant-numeric:tabular-nums;white-space:nowrap}
.rec-retention-badge.urgency-fading{color:var(--warning-strong);background:var(--warning-soft)}
.rec-retention-badge.urgency-due{color:var(--danger);background:var(--danger-soft)}
.rec-retention-meta{color:var(--text-muted);font-size:var(--fs-caption);font-variant-numeric:tabular-nums}
.rec-autonomy-badge{display:inline-flex;align-items:center;padding:2px 8px;border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:700;white-space:nowrap}
.rec-autonomy-badge.is-red{color:var(--danger);background:var(--danger-soft)}
.rec-autonomy-badge.is-yellow{color:var(--warning-strong);background:var(--warning-soft)}
.rec-autonomy-badge.is-green{color:var(--accent-strong);background:var(--accent-soft)}
.rec-plan-go-link{display:inline-flex;align-items:center;padding:4px 8px;color:var(--accent-strong);font-size:var(--fs-caption);font-weight:600;text-decoration:none;white-space:nowrap}
.rec-plan-go-link:hover{text-decoration:underline}
.rec-adopt-notice,.rec-adopt-error{display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin:0;padding:10px 12px;border-radius:var(--radius-sm);font-size:var(--fs-small)}
.rec-adopt-notice{color:var(--accent-strong);background:var(--accent-soft)}
.rec-adopt-notice a{color:var(--accent-strong);font-weight:650}
.rec-adopt-error{color:var(--danger);background:var(--danger-soft)}
.rec-transfer-hint{margin:4px 0 0;padding:4px 8px;border-radius:var(--radius-xs);background:var(--accent-soft);color:var(--accent-strong);font-size:var(--fs-caption);line-height:1.45}
.recommend-formula{min-width:0;overflow-wrap:anywhere}
@media (max-width:620px){
  .recommendation-row{padding:var(--card-padding)}
  .rec-deck-head-meta{display:none}
}
</style>
