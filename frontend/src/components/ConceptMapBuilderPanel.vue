<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Network, Plus, Trash2, CheckCircle2, AlertCircle, Send } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { ConceptMapChallengeResponse, ConceptMapEvaluationResponse, ConceptMapStudentEdge } from '../api/types'
import ContentSkeleton from './ContentSkeleton.vue'
import SkeletonCrossfade from './SkeletonCrossfade.vue'

const props = withDefaults(defineProps<{
  courseId?: number
  defaultTopic?: string
  /** 挂载时是否自动生成默认主题的概念图并展示扫光骨架屏 */
  autoStart?: boolean
}>(), {
  autoStart: false,
})

const topicInput = ref(props.defaultTopic || '需求分析')
const loadingChallenge = ref(false)
const evaluating = ref(false)
const syncingDiagnosis = ref(false)
const syncDone = ref(false)
const error = ref('')
const challenge = ref<ConceptMapChallengeResponse | null>(null)
const edges = ref<ConceptMapStudentEdge[]>([])
const evaluation = ref<ConceptMapEvaluationResponse | null>(null)
const pendingLinkSource = ref<string | null>(null)
const markerId = `cm-arrow-${Math.random().toString(36).slice(2, 8)}`
let challengeSeq = 0
let evalSeq = 0

const draftSource = ref('')
const draftRelation = ref('前置于')
const draftTarget = ref('')

const VERDICT_LABEL: Record<string, string> = {
  MATCHED: '关系一致',
  REVERSED_DIRECTION: '方向颠倒',
  RELATION_MISMATCH: '关系需微调',
  EXTRANEOUS_OR_WRONG: '待核实关联',
}

const nodePositions = computed(() => {
  const nodes = challenge.value?.conceptNodes ?? []
  const count = Math.max(1, nodes.length)
  const cx = 260
  const cy = 140
  const rx = 180
  const ry = 95
  const pos: Record<string, { x: number; y: number }> = {}
  nodes.forEach((name, idx) => {
    const angle = (Math.PI * 2 * idx) / count - Math.PI / 2
    pos[name] = {
      x: Math.round(cx + rx * Math.cos(angle)),
      y: Math.round(cy + ry * Math.sin(angle)),
    }
  })
  return pos
})

function edgeStrokeClass(edge: ConceptMapStudentEdge): string {
  const verdicts = evaluation.value?.evaluation?.edgeVerdicts ?? []
  const hit = verdicts.find(v => v.source === edge.source && v.relation === edge.relation && v.target === edge.target)
  if (!hit) return 'cm-edge-neutral'
  if (hit.status === 'MATCHED') return 'cm-edge-ok'
  if (hit.status === 'REVERSED_DIRECTION' || hit.status === 'RELATION_MISMATCH') return 'cm-edge-warn'
  return 'cm-edge-err'
}

async function startChallenge() {
  const topic = topicInput.value.trim()
  if (!topic || loadingChallenge.value) return
  const seq = ++challengeSeq
  evalSeq++
  loadingChallenge.value = true
  evaluating.value = false
  error.value = ''
  evaluation.value = null
  edges.value = []
  syncDone.value = false
  pendingLinkSource.value = null
  try {
    const res = await learningApi.getConceptMapChallenge(topic, 6)
    if (seq !== challengeSeq) return
    challenge.value = res
    if (res.conceptNodes.length >= 2) {
      draftSource.value = res.conceptNodes[0]
      draftTarget.value = res.conceptNodes[1]
    }
    if (res.suggestedRelations.length) {
      draftRelation.value = res.suggestedRelations[0]
    }
  } catch (cause) {
    if (seq !== challengeSeq) return
    error.value = apiError(cause, '加载概念图挑战失败，请检查知识图谱服务。')
  } finally {
    if (seq === challengeSeq) loadingChallenge.value = false
  }
}

function appendEdge(source: string, target: string) {
  if (!source || !target || source === target) return
  const rel = draftRelation.value.trim() || '相关'
  const exists = edges.value.some(e => e.source === source && e.target === target && e.relation === rel)
  if (!exists && edges.value.length < 24) {
    edges.value.push({ source, relation: rel, target })
    evaluation.value = null
    syncDone.value = false
  }
}

function addEdge() {
  appendEdge(draftSource.value, draftTarget.value)
}

function onCanvasNodeClick(nodeName: string) {
  if (!pendingLinkSource.value) {
    pendingLinkSource.value = nodeName
    draftSource.value = nodeName
    return
  }
  if (pendingLinkSource.value === nodeName) {
    pendingLinkSource.value = null
    return
  }
  draftSource.value = pendingLinkSource.value
  draftTarget.value = nodeName
  appendEdge(pendingLinkSource.value, nodeName)
  pendingLinkSource.value = null
}

function onCanvasNodeKeydown(event: KeyboardEvent, nodeName: string) {
  if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    onCanvasNodeClick(nodeName)
  } else if (event.key === 'Escape' && pendingLinkSource.value) {
    event.preventDefault()
    pendingLinkSource.value = null
  }
}

function onGlobalEsc(event: KeyboardEvent) {
  if (event.key === 'Escape' && pendingLinkSource.value) {
    pendingLinkSource.value = null
  }
}

function removeEdge(idx: number) {
  edges.value.splice(idx, 1)
  evaluation.value = null
  syncDone.value = false
}

async function submitEvaluation() {
  if (!challenge.value?.challengeId || evaluating.value) return
  const seq = ++evalSeq
  evaluating.value = true
  error.value = ''
  try {
    const res = await learningApi.evaluateConceptMap({
      challengeId: challenge.value.challengeId,
      edges: edges.value,
    })
    if (seq !== evalSeq) return
    evaluation.value = res
  } catch (cause) {
    if (seq !== evalSeq) return
    error.value = apiError(cause, '概念图对齐评估失败，请稍后重试。')
  } finally {
    if (seq === evalSeq) evaluating.value = false
  }
}

function onSessionChanged() {
  challengeSeq++
  evalSeq++
  loadingChallenge.value = false
  evaluating.value = false
  challenge.value = null
  edges.value = []
  evaluation.value = null
  syncDone.value = false
  pendingLinkSource.value = null
  error.value = ''
}

watch(
  () => props.defaultTopic,
  (nextTopic, prevTopic) => {
    const trimmedNext = (nextTopic || '').trim()
    const trimmedPrev = (prevTopic || '需求分析').trim()
    if (!trimmedNext || trimmedNext === trimmedPrev) return
    if (topicInput.value.trim() === trimmedPrev) {
      topicInput.value = trimmedNext
      if (props.autoStart && !loadingChallenge.value) {
        void startChallenge()
      }
    }
  },
)

onMounted(() => {
  window.addEventListener('keydown', onGlobalEsc)
  window.addEventListener('session:changed', onSessionChanged)
  if (props.autoStart && topicInput.value.trim()) {
    void startChallenge()
  }
})

onBeforeUnmount(() => {
  challengeSeq++
  evalSeq++
  window.removeEventListener('keydown', onGlobalEsc)
  window.removeEventListener('session:changed', onSessionChanged)
})

async function syncToDiagnosis() {
  if (!evaluation.value || syncingDiagnosis.value || syncDone.value) return
  syncingDiagnosis.value = true
  try {
    await learningApi.recordFeynmanDiagnosis({
      knowledgePointName: evaluation.value.topic,
      ...(props.courseId ? { courseId: props.courseId } : {}),
      coveredCount: evaluation.value.feynmanCompatibleCovered,
      missingCount: evaluation.value.feynmanCompatibleMissing,
      misconceptionCount: evaluation.value.feynmanCompatibleMisconceptions,
    })
    syncDone.value = true
  } catch (cause) {
    error.value = apiError(cause, '同步认知诊断失败，请稍后重试。')
  } finally {
    syncingDiagnosis.value = false
  }
}
</script>

<template>
  <section class="cm-builder-panel" data-testid="concept-map-builder-panel">
    <header class="cm-head">
      <div class="cm-title">
        <Network :size="16" aria-hidden="true" />
        <strong>交互式概念图自建与双对齐诊断</strong>
        <span class="cm-sub">亲手连线构建概念关系，对比课程标准图谱检验结构拓扑与命题方向</span>
      </div>
      <div class="cm-topic-bar">
        <input
          v-model="topicInput"
          type="text"
          maxlength="80"
          placeholder="输入核心主题（如：需求分析、黑盒测试）"
          aria-label="概念图主题"
          data-testid="cm-topic-input"
        />
        <button type="button" class="cm-btn-primary cm-start-btn" :disabled="loadingChallenge || !topicInput.trim()" data-testid="cm-start-btn" @click="startChallenge">
          <span v-if="loadingChallenge" class="button-spinner" aria-hidden="true"></span>
          <span>{{ loadingChallenge ? '生成概念图中…' : '开启概念图自检' }}</span>
        </button>
      </div>
    </header>

    <p v-if="error" class="cm-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <SkeletonCrossfade
      :loading="loadingChallenge"
      :has-content="!loadingChallenge"
      :delay-ms="0"
      :crossfade-ms="240"
      min-height="332px"
      label="正在从知识图谱抽取核心概念并生成概念图…"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton
          variant="concept-map-builder"
          :delay-ms="0"
          :exiting="exiting"
          label="正在从知识图谱抽取核心概念并生成概念图…"
        />
      </template>

      <div v-if="!challenge" class="cm-empty">
        输入任意课程知识点并点击「开启概念图自检」，系统将从知识图谱抽取核心概念节点（不展示标准连线），由你亲手组织概念网络。
      </div>
      <div v-else-if="!challenge.available" class="cm-empty">
        {{ challenge.notice }}
      </div>
      <div v-else class="cm-content-stack">
        <div class="cm-layout">
        <div class="cm-canvas-wrap">
          <svg viewBox="0 0 520 280" class="cm-svg" role="img" aria-label="学生自建概念图画布">
            <defs>
              <marker :id="markerId" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto">
                <path d="M0,1 L7,4 L0,7 Z" class="cm-arrow-fill" />
              </marker>
            </defs>
            <g v-for="(edge, idx) in edges" :key="`${edge.source}-${edge.relation}-${edge.target}-${idx}`">
              <line
                v-if="nodePositions[edge.source] && nodePositions[edge.target]"
                :x1="nodePositions[edge.source].x"
                :y1="nodePositions[edge.source].y"
                :x2="nodePositions[edge.target].x"
                :y2="nodePositions[edge.target].y"
                :class="['cm-edge-line', edgeStrokeClass(edge)]"
                :marker-end="`url(#${markerId})`"
              />
              <text
                v-if="nodePositions[edge.source] && nodePositions[edge.target]"
                :x="(nodePositions[edge.source].x + nodePositions[edge.target].x) / 2"
                :y="(nodePositions[edge.source].y + nodePositions[edge.target].y) / 2 - 6"
                class="cm-edge-label"
              >{{ edge.relation }}</text>
            </g>
            <g
              v-for="node in challenge.conceptNodes"
              :key="node"
              class="cm-node-group"
              :class="{ 'is-link-source': pendingLinkSource === node }"
              tabindex="0"
              role="button"
              :aria-pressed="pendingLinkSource === node"
              :aria-label="pendingLinkSource ? `将 ${pendingLinkSource} 连接到 ${node}` : `选择起点概念 ${node}`"
              @click="onCanvasNodeClick(node)"
              @keydown="onCanvasNodeKeydown($event, node)"
            >
              <title>{{ node }}（点击一次选起点，再点另一节点直连；Esc 取消）</title>
              <rect
                v-if="nodePositions[node]"
                :x="nodePositions[node].x - 58"
                :y="nodePositions[node].y - 17"
                width="116"
                height="34"
                rx="8"
                class="cm-node-rect"
              />
              <text
                v-if="nodePositions[node]"
                :x="nodePositions[node].x"
                :y="nodePositions[node].y + 4"
                class="cm-node-text"
              >{{ node.length > 8 ? node.slice(0, 8) + '…' : node }}</text>
            </g>
          </svg>
          <p class="cm-canvas-tip" role="status">
            <template v-if="pendingLinkSource">已选起点「{{ pendingLinkSource }}」：请再点击终点节点完成「{{ draftRelation }}」直连（Esc 取消）。</template>
            <template v-else>提示：点击画布节点可两步直连创建关系边，或使用右侧下拉框添加。</template>
          </p>
        </div>

        <div class="cm-side">
          <p class="cm-hint">参考网络共含约 {{ challenge.referenceEdgeCount }} 条核心关系。添加你的有向连线：</p>
          <div class="cm-edge-form">
            <select v-model="draftSource" aria-label="起点概念" data-testid="cm-source-select">
              <option v-for="n in challenge.conceptNodes" :key="'s-' + n" :value="n">{{ n }}</option>
            </select>
            <select v-model="draftRelation" aria-label="关系标签" data-testid="cm-relation-select">
              <option v-for="r in challenge.suggestedRelations" :key="'r-' + r" :value="r">{{ r }}</option>
            </select>
            <select v-model="draftTarget" aria-label="终点概念" data-testid="cm-target-select">
              <option v-for="n in challenge.conceptNodes" :key="'t-' + n" :value="n">{{ n }}</option>
            </select>
            <button type="button" class="cm-btn-outline" :disabled="draftSource === draftTarget" data-testid="cm-add-edge-btn" @click="addEdge">
              <Plus :size="13" aria-hidden="true" />
              <span>添加连线</span>
            </button>
          </div>

          <ul v-if="edges.length" class="cm-edge-list">
            <li v-for="(edge, idx) in edges" :key="idx">
              <span>{{ edge.source }} — <em>{{ edge.relation }}</em> → {{ edge.target }}</span>
              <button type="button" class="cm-del-btn" aria-label="移除连线" @click="removeEdge(idx)">
                <Trash2 :size="13" aria-hidden="true" />
              </button>
            </li>
          </ul>
          <p v-else class="cm-hint">尚未添加任何连线，也可直接提交体验空图基线诊断。</p>

          <button type="button" class="cm-btn-primary" :disabled="evaluating" data-testid="cm-evaluate-btn" @click="submitEvaluation">
            <Send :size="13" aria-hidden="true" />
            <span>{{ evaluating ? '对齐评估中…' : '提交双对齐诊断' }}</span>
          </button>
        </div>
      </div>

      <div v-if="evaluation" class="cm-report" data-testid="cm-evaluation-report">
        <div class="cm-report-head">
          <span class="cm-score-badge">对齐分 {{ evaluation.evaluation.alignmentScore }}</span>
          <span class="cm-topo-badge">拓扑结构：{{ evaluation.evaluation.topologyLabel }}</span>
          <span class="cm-stat">命中 {{ evaluation.evaluation.matchedCount }} · 逆边 {{ evaluation.evaluation.reversedCount }} · 漏建 {{ evaluation.evaluation.missingCount }}</span>
          <button type="button" class="cm-btn-outline" :disabled="syncingDiagnosis || syncDone" data-testid="cm-sync-diagnosis-btn" @click="syncToDiagnosis">
            <CheckCircle2 v-if="syncDone" :size="13" aria-hidden="true" />
            <span>{{ syncDone ? '已同步至认知诊断' : '同步至认知诊断画像' }}</span>
          </button>
        </div>
        <p class="cm-summary">{{ evaluation.evaluation.summaryFeedback }}</p>
        <ul v-if="evaluation.evaluation.edgeVerdicts.length" class="cm-verdict-list">
          <li v-for="(v, i) in evaluation.evaluation.edgeVerdicts" :key="i">
            <span class="cm-verdict-tag" :class="v.status.toLowerCase()">{{ VERDICT_LABEL[v.status] || v.status }}</span>
            <span>{{ v.source }} → {{ v.target }}（{{ v.relation }}）：{{ v.suggestion }}</span>
          </li>
        </ul>
          <div v-if="evaluation.evaluation.missingKeyEdges.length" class="cm-missing-box">
            <strong>建议补充的核心关系：</strong>
            <span v-for="(m, idx) in evaluation.evaluation.missingKeyEdges" :key="idx" class="cm-missing-pill">
              {{ m.subject }} — {{ m.predicate }} → {{ m.object }}
            </span>
          </div>
        </div>
      </div>
    </SkeletonCrossfade>
  </section>
</template>

<style scoped>
.cm-builder-panel {
  display: grid;
  gap: 14px;
  padding: 18px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
}

.cm-node-group {
  cursor: pointer;
}

.cm-node-group:focus-visible {
  outline: none;
}

.cm-node-group:focus-visible .cm-node-rect,
.cm-node-group.is-link-source .cm-node-rect {
  stroke: var(--accent-strong);
  stroke-width: 2.5;
  fill: var(--accent-soft);
}

.cm-canvas-tip {
  margin: 8px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cm-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.cm-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-body);
}

.cm-sub {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}

.cm-topic-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

.cm-topic-bar input,
.cm-edge-form select {
  min-height: 34px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-caption);
}

.cm-btn-primary,
.cm-btn-outline {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 34px;
  padding: 0 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.cm-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}

.cm-start-btn {
  min-width: 126px;
  justify-content: center;
  white-space: nowrap;
}

.cm-content-stack {
  display: grid;
  gap: 14px;
  min-width: 0;
}

.cm-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text);
}

.cm-btn-primary:disabled,
.cm-btn-outline:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.cm-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.cm-empty {
  padding: 16px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.cm-layout {
  display: grid;
  grid-template-columns: minmax(300px, 1.3fr) minmax(260px, 1fr);
  gap: 16px;
}

.cm-canvas-wrap {
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  padding: 8px;
}

.cm-svg {
  width: 100%;
  height: auto;
  display: block;
}

.cm-arrow-fill {
  fill: var(--text-muted);
}

.cm-edge-line {
  stroke-width: 2;
}

.cm-edge-neutral {
  stroke: var(--text-muted);
}

.cm-edge-ok {
  stroke: var(--accent);
}

.cm-edge-warn {
  stroke: var(--warning);
  stroke-dasharray: 5 3;
}

.cm-edge-err {
  stroke: var(--danger);
  stroke-dasharray: 3 3;
}

.cm-edge-label {
  fill: var(--text-muted);
  font-size: var(--fs-caption);
  text-anchor: middle;
}

.cm-node-rect {
  fill: var(--surface);
  stroke: var(--accent);
  stroke-width: 1.5;
}

.cm-node-text {
  fill: var(--text);
  font-size: var(--fs-caption);
  font-weight: 600;
  text-anchor: middle;
}

.cm-side {
  display: grid;
  align-content: start;
  gap: 10px;
}

.cm-hint {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cm-edge-form {
  display: grid;
  gap: 8px;
}

.cm-edge-list {
  display: grid;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 150px;
  overflow-y: auto;
}

.cm-edge-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 8px;
  background: var(--surface-soft);
  border-radius: var(--radius-xs);
  color: var(--text);
  font-size: var(--fs-caption);
}

.cm-del-btn {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
}

.cm-report {
  display: grid;
  gap: 10px;
  padding: 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-sm);
}

.cm-report-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.cm-score-badge,
.cm-topo-badge {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.cm-score-badge {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.cm-topo-badge {
  background: var(--info-soft);
  color: var(--info);
}

.cm-stat {
  flex: 1 1 auto;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cm-summary {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
}

.cm-verdict-list {
  display: grid;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: var(--fs-caption);
  color: var(--text);
}

.cm-verdict-tag {
  margin-right: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-xs);
  font-weight: 600;
}

.cm-verdict-tag.matched {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.cm-verdict-tag.reversed_direction,
.cm-verdict-tag.relation_mismatch {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.cm-verdict-tag.extraneous_or_wrong {
  background: var(--danger-soft);
  color: var(--danger);
}

.cm-missing-box {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cm-missing-pill {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-default);
  color: var(--text);
}

@media (max-width: 900px) {
  .cm-layout {
    grid-template-columns: 1fr;
  }
}
</style>
