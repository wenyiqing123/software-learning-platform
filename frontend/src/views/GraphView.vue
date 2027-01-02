<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowUpRight, BookOpen, CheckSquare, CircleHelp, Clock3, GitCommitHorizontal, GraduationCap, Network, Plus, Sparkles, Wrench } from '@lucide/vue'
import { learningApi, type GraphEdge, type GraphNode, type GraphResponse, type KnowledgePoint, type WeakKnowledgeEdgeItem } from '../api/client'
import { useTheme } from '../composables/useTheme'
import { computeNodeDegrees, findEntityBridgePath, mergeGraphResponses, selectSpecificNeighborsForExpansion } from '../domain/graphAlgorithms'
import { bindGraphViewportSync, graphViewportPadding, type GraphViewportInstance } from '../domain/graphViewport'
import { graph2d } from '../domain/vizPalette'
import { effectiveMasteryPercent, peakMasteryPercent, retentionAlertLabel } from '../domain/masteryRetention'
import SectionHeading from '../components/SectionHeading.vue'
import PrerequisitePathPanel from './PrerequisitePathPanel.vue'
import VisualizationViewport from '../components/VisualizationViewport.vue'
const ThreeGraphCanvas = defineAsyncComponent(() => import('../components/ThreeGraphCanvas.vue'))
import GraphEvidenceDrawer, { type EvidenceTriple } from '../components/GraphEvidenceDrawer.vue'
import ConceptComparisonPanel from '../components/ConceptComparisonPanel.vue'
import GraphTripleQuizPanel from '../components/GraphTripleQuizPanel.vue'
import WeakEdgeRepairPanel from '../components/WeakEdgeRepairPanel.vue'
import BlurReveal from '../components/BlurReveal.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import RealProgressBar from '../components/RealProgressBar.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import { useInViewOnce } from '../composables/useInViewOnce'
import { useObservableProgress } from '../composables/useObservableProgress'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

const graphHost = ref<HTMLElement | null>(null)
const graphRenderSeq = ref(0)
const route = useRoute()
const router = useRouter()
const GRAPH_MODE_ORDER: ReadonlyArray<'graph' | 'path' | 'compare' | 'quiz'> = ['graph', 'path', 'compare', 'quiz']
const mode = ref<'graph' | 'path' | 'compare' | 'quiz'>(
  route.query.view === 'path'
    ? 'path'
    : route.query.view === 'compare'
      ? 'compare'
      : route.query.view === 'quiz'
        ? 'quiz'
        : 'graph',
)
const courseId = computed(() => Number(route.query.courseId) || undefined)
const pathTargetId = computed(() => Number(route.query.knowledgePointId) || undefined)
const routeEntity = typeof route.query.entity === 'string' ? route.query.entity.trim() : ''
const entity = ref(routeEntity || '黑盒测试')
const selectedNode = ref(routeEntity || '黑盒测试')
const graphData = ref<GraphResponse>({ nodes: [], edges: [], evidence: [], available: false })
const coursePoints = ref<KnowledgePoint[]>([])
const loading = ref(false)
const error = ref('')
const entityPanelRef = ref<HTMLElement | null>(null)
const { inView: entityPanelInView } = useInViewOnce(entityPanelRef, { threshold: 0.2 })
const expandProgress = useObservableProgress({ mode: 'stepped', delayMs: 150, completeHoldMs: 360 })
let searchTimer: ReturnType<typeof setTimeout> | null = null
const graphUnavailable = computed(() => !loading.value && !error.value && !graphData.value.available)
const renderMode = ref<'2d' | '3d'>('2d')
const isFullscreen = ref(false)
const hopDepth = ref<1 | 2>(1)
const expandingHop = ref(false)
const bridgeTarget = ref('')
const bridgeChecked = ref(false)
const relationFilter = ref('ALL')
const weakModeOpen = ref(route.query.weakEdges === '1' || route.query.weakEdges === 'true')
const weakEdgesLoading = ref(false)
const weakEdgesError = ref('')
const weakEdgeItems = ref<WeakKnowledgeEdgeItem[]>([])
const selectedWeakEdgeId = ref('')
const repairedWeakEdgeIds = ref<string[]>([])
const repairedWeakEdgeKeys = ref<string[]>([])
let weakReqSeq = 0

function makeEdgeTripleKey(source: string, label: string, target: string): string {
  return `${source.trim()}\t${label.trim()}\t${target.trim()}`
}

const activeWeakEdgeByKey = computed(() => {
  const map = new Map<string, WeakKnowledgeEdgeItem>()
  if (!weakModeOpen.value) return map
  for (const item of weakEdgeItems.value) {
    map.set(makeEdgeTripleKey(item.subject, item.predicate, item.object), item)
  }
  return map
})

const repairedWeakKeySet = computed(() => new Set(repairedWeakEdgeKeys.value))

const displayGraphNodes = computed<GraphNode[]>(() => {
  if (!weakModeOpen.value || !weakEdgeItems.value.length || !graphData.value.available) {
    return graphData.value.nodes
  }
  const seen = new Set(graphData.value.nodes.map((n) => n.id))
  const extra: GraphNode[] = []
  for (const item of weakEdgeItems.value) {
    for (const endpoint of [item.subject, item.object]) {
      const id = endpoint.trim()
      if (id && !seen.has(id)) {
        seen.add(id)
        extra.push({ id, label: id })
      }
    }
  }
  return extra.length ? [...graphData.value.nodes, ...extra] : graphData.value.nodes
})

const displayGraphEdges = computed<GraphEdge[]>(() => {
  if (!weakModeOpen.value || !weakEdgeItems.value.length || !graphData.value.available) {
    return graphData.value.edges
  }
  const seen = new Set(graphData.value.edges.map((e) => makeEdgeTripleKey(e.source, e.label, e.target)))
  const extra: GraphEdge[] = []
  for (const item of weakEdgeItems.value) {
    const key = makeEdgeTripleKey(item.subject, item.predicate, item.object)
    if (!seen.has(key)) {
      seen.add(key)
      extra.push({ source: item.subject, target: item.object, label: item.predicate, score: item.score })
    }
  }
  return extra.length ? [...graphData.value.edges, ...extra] : graphData.value.edges
})

const { isDark } = useTheme()
const relationOptions = computed(() => Array.from(new Set(displayGraphEdges.value.map(edge => edge.label))).sort())
const visibleEdges = computed(() => relationFilter.value === 'ALL' ? displayGraphEdges.value : displayGraphEdges.value.filter(edge => edge.label === relationFilter.value))
const nodeDegrees = computed(() => computeNodeDegrees(displayGraphNodes.value, visibleEdges.value))
const bridgeResult = computed(() => {
  if (!bridgeChecked.value || !bridgeTarget.value.trim()) return null
  return findEntityBridgePath(visibleEdges.value, selectedNode.value, bridgeTarget.value)
})
const bridgeNodeSet = computed(() => new Set(bridgeResult.value?.found ? bridgeResult.value.nodeIds : []))
const averageEvidenceScore = computed(() => { const values = visibleEdges.value.map(edge => edge.score).filter((score): score is number => typeof score === 'number'); return values.length ? (values.reduce((sum, score) => sum + score, 0) / values.length).toFixed(2) : '—' })
const evidenceOpen = ref(false)
const selectedEvidence = computed<EvidenceTriple[]>(() => graphData.value.evidence.filter((value): value is EvidenceTriple => {
  if (!value || typeof value !== 'object') return false
  const triple = value as Partial<EvidenceTriple>
  return typeof triple.subject === 'string' && typeof triple.predicate === 'string' && typeof triple.object === 'string' && (triple.subject === selectedNode.value || triple.object === selectedNode.value)
}))
let graph: GraphViewportInstance | null = null
let viewportSync: ReturnType<typeof bindGraphViewportSync> | null = null

function destroyGraph() {
  viewportSync?.destroy()
  viewportSync = null
  graph?.destroy()
  graph = null
}

async function drawGraph() {
  await nextTick()
  if (!graphHost.value) return
  destroyGraph()
  if (!displayGraphNodes.value.length || !visibleEdges.value.length) return

  const { Graph } = await import('@antv/g6')
  if (!graphHost.value || !displayGraphNodes.value.length || !visibleEdges.value.length) return

  const dark = isDark.value
  const palette = graph2d(dark)
  const weakByKey = activeWeakEdgeByKey.value
  const repairedKeys = repairedWeakKeySet.value
  const instance = new Graph({
    container: graphHost.value,
    autoResize: true,
    autoFit: 'view',
    padding: graphViewportPadding(isFullscreen.value),
    data: {
      nodes: displayGraphNodes.value.map((node) => {
        const isSelected = node.id === selectedNode.value
        const isBridge = bridgeNodeSet.value.has(node.id)
        const degree = nodeDegrees.value.get(node.id) || 0
        const computedSize = isSelected ? 60 : Math.min(62, 38 + degree * 5)
        return {
          id: node.id,
          data: { label: node.label },
          style: {
            fill: isSelected
              ? palette.nodeSelectedFill
              : isBridge
                ? palette.nodeBridgeFill
                : palette.nodeDefaultFill,
            stroke: isBridge ? palette.nodeBridgeStroke : palette.nodeDefaultStroke,
            lineWidth: isSelected || isBridge ? 2.2 : 1.4,
            size: computedSize,
            labelText: node.label,
            labelFill: palette.labelFill,
            labelFontSize: 12,
            labelPlacement: 'bottom',
            labelOffsetY: 7,
          },
        }
      }),
      edges: visibleEdges.value.map((edge, index) => {
        const tripleKey = makeEdgeTripleKey(edge.source, edge.label, edge.target)
        const weakItem = weakByKey.get(tripleKey)
        const isRepairedEdge = Boolean(weakItem && repairedKeys.has(tripleKey))
        const isUnrepairedWeakEdge = Boolean(weakItem && !isRepairedEdge)
        const isBridgeEdge = bridgeNodeSet.value.has(edge.source) && bridgeNodeSet.value.has(edge.target)
        const strokeColor = isRepairedEdge
          ? palette.edgeRepairedStroke
          : isUnrepairedWeakEdge
            ? palette.edgeWeakStroke
            : isBridgeEdge
              ? palette.edgeBridgeStroke
              : palette.edgeDefaultStroke
        const strokeWidth = isRepairedEdge
          ? 2.4
          : isUnrepairedWeakEdge
            ? 2.3
            : isBridgeEdge
              ? 2.2
              : 1.4
        return {
          id: weakItem ? 'weak-g6-' + weakItem.id : 'edge-' + index,
          source: edge.source,
          target: edge.target,
          data: { label: edge.label, weakEdgeId: weakItem?.id },
          style: {
            stroke: strokeColor,
            lineWidth: strokeWidth,
            ...(isUnrepairedWeakEdge ? { lineDash: [6, 5] } : {}),
            endArrow: true,
            labelText: edge.label,
            labelFill: palette.edgeLabelFill,
            labelFontSize: 12,
            labelBackground: true,
            labelBackgroundFill: palette.edgeLabelBackgroundFill,
          },
        }
      }),
    },
    layout: { type: 'force', preventOverlap: true, linkDistance: 160, nodeSize: 56, gravity: 14 },
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element', 'click-select'],
  }) as GraphViewportInstance
  graph = instance
  viewportSync = bindGraphViewportSync(graphHost.value, () => graph, () => isFullscreen.value)
  instance.on('afterlayout', () => { viewportSync?.syncFit(false) })
  instance.on('node:click', (event) => {
    const nodeId = (event as { target?: { id?: string } }).target?.id
    if (typeof nodeId === 'string') { selectedNode.value = nodeId; evidenceOpen.value = true }
  })
  instance.on('edge:click', (event) => {
    const rawId = (event as { target?: { id?: string } }).target?.id
    if (typeof rawId === 'string' && rawId.startsWith('weak-g6-')) {
      selectedWeakEdgeId.value = rawId.slice('weak-g6-'.length)
    }
  })
  await instance.render()
  viewportSync.syncFit(false)
}

async function searchEntity(value = entity.value) {
  if (searchTimer) {
    clearTimeout(searchTimer)
    searchTimer = null
  }
  const normalized = value.trim()
  if (!normalized) return
  entity.value = normalized
  selectedNode.value = normalized
  loading.value = true
  error.value = ''
  const isTwoHop = hopDepth.value === 2
  if (isTwoHop) {
    expandProgress.start({ mode: 'stepped', totalSteps: 2, label: `正在检索「${normalized}」一跳子图…` })
  } else {
    expandProgress.reset()
  }
  try {
    const base = await learningApi.graph(normalized)
    let merged = base
    if (isTwoHop && base.available && base.nodes.length) {
      const neighbors = selectSpecificNeighborsForExpansion(normalized, base.nodes, base.edges, 3)
      if (neighbors.length) {
        const total = 1 + neighbors.length
        let done = 1
        expandProgress.setSteps(done, total, `正在扩展 2 跳邻域（1/${total}）…`)
        const expansions = await Promise.allSettled(
          neighbors.map((n) =>
            learningApi.graph(n.id).finally(() => {
              done++
              expandProgress.setSteps(done, total, `正在扩展 2 跳邻域（${done}/${total}）…`)
            }),
          ),
        )
        for (const res of expansions) {
          if (res.status === 'fulfilled' && res.value?.available) {
            merged = mergeGraphResponses(merged, res.value)
          }
        }
      }
    }
    graphData.value = merged
    if (weakModeOpen.value) {
      await loadWeakEdges(normalized)
    } else if (renderMode.value === '2d') {
      void drawGraph()
    }
    if (merged.available) graphRenderSeq.value++
    if (isTwoHop) expandProgress.complete({ label: '2 跳邻域图谱检索完成' })
  } catch {
    graphData.value = { nodes: [], edges: [], evidence: [], available: false }
    error.value = '知识服务暂时不可用，请确认 Python Bridge 与 NebulaGraph 已启动。'
    if (isTwoHop) expandProgress.fail('2 跳邻域图谱检索失败')
    destroyGraph()
  } finally {
    loading.value = false
  }
}

function scheduleSearch(value: string) {
  entity.value = value
  if (searchTimer) clearTimeout(searchTimer)
  const normalized = value.trim()
  if (!normalized) return
  searchTimer = setTimeout(() => {
    void searchEntity(normalized)
  }, 260)
}

async function loadKnowledgePoints() {
  if (typeof learningApi.knowledgePoints !== 'function') return
  try {
    const list = await learningApi.knowledgePoints(courseId.value)
    coursePoints.value = Array.isArray(list) ? list : []
  } catch {
    coursePoints.value = []
  }
}
function focusGraph() {
  if (graph?.focusElement && selectedNode.value) graph.focusElement(selectedNode.value, { duration: 350 })
  else graph?.fitView?.({ when: 'always' }, { duration: 350 })
}
function onFullscreenChange(fullscreen: boolean) {
  isFullscreen.value = fullscreen
  if (renderMode.value === '2d') viewportSync?.syncFit(true)
}

const exampleEntities = ['黑盒测试', 'MySQL', 'SpringBoot', 'Vue', 'PyCharm', 'Shell', 'TCP/IP 体系结构', 'RAG', '动态规划']
const selectedRelations = computed(() => visibleEdges.value.filter((edge) => edge.source === selectedNode.value || edge.target === selectedNode.value))
const selectedMasteryPoint = computed(() =>
  coursePoints.value.find((point) => point.graphEntity === selectedNode.value || point.name === selectedNode.value) ?? null,
)
function askTutorWithEntity(entity?: string) {
  const target = (entity || selectedNode.value || '').trim()
  void router.push({
    path: '/tutor',
    query: target ? { entity: target } : undefined,
  })
}

function setPathEntity(value: string) {
  selectedNode.value = value
  entity.value = value
}

async function switchMode(next: 'graph' | 'path' | 'compare' | 'quiz') {
  if (mode.value === next) return
  mode.value = next
  if (next !== 'graph') {
    destroyGraph()
    if (next === 'quiz' && !graphData.value.available && !loading.value && !error.value) {
      await searchEntity(entity.value)
    }
    return
  }
  if (graphData.value.available && graphData.value.nodes.length && renderMode.value === '2d') await drawGraph()
  else await searchEntity(entity.value)
}

async function focusComparedEntity(target: string) {
  const next = target.trim()
  if (!next) return
  entity.value = next
  selectedNode.value = next
  mode.value = 'graph'
  await searchEntity(next)
}

function askTutorComparison(payload: { entity: string; prompt: string }) {
  void router.push({
    path: '/tutor',
    query: {
      entity: payload.entity,
      ...(courseId.value ? { courseId: String(courseId.value) } : {}),
      prompt: payload.prompt,
    },
  })
}

async function switchRenderMode(next: '2d' | '3d') {
  if (renderMode.value === next) return
  renderMode.value = next
  if (next === '3d') {
    destroyGraph()
    if (graphData.value.available) graphRenderSeq.value++
    return
  }
  if (graphData.value.available && graphData.value.nodes.length) {
    await drawGraph()
    graphRenderSeq.value++
  }
}
async function expandSelectedNode() {
  const target = selectedNode.value.trim()
  if (!target || expandingHop.value || loading.value) return
  expandingHop.value = true
  try {
    const expansion = await learningApi.graph(target)
    if (expansion?.available) {
      graphData.value = mergeGraphResponses(graphData.value, expansion)
      if (renderMode.value === '2d') void drawGraph()
      graphRenderSeq.value++
    }
  } finally {
    expandingHop.value = false
  }
}

async function analyzeBridgePath(fetchTargetIfMissing = false) {
  const target = bridgeTarget.value.trim()
  if (!target) return
  bridgeChecked.value = true
  if (fetchTargetIfMissing && !graphData.value.nodes.some((n) => n.id === target)) {
    expandingHop.value = true
    try {
      const extra = await learningApi.graph(target)
      if (extra?.available) {
        graphData.value = mergeGraphResponses(graphData.value, extra)
      }
    } finally {
      expandingHop.value = false
    }
  }
  if (renderMode.value === '2d' && graphData.value.nodes.length) {
    void drawGraph()
  }
}

function setHopDepth(depth: 1 | 2) {
  if (hopDepth.value === depth) return
  hopDepth.value = depth
  if (mode.value === 'graph') void searchEntity(entity.value)
}

async function loadWeakEdges(focusTarget = selectedNode.value) {
  if (typeof learningApi.weakKnowledgeEdges !== 'function') return
  const seq = ++weakReqSeq
  weakEdgesLoading.value = true
  weakEdgesError.value = ''
  try {
    const res = await learningApi.weakKnowledgeEdges({
      courseId: courseId.value,
      entity: focusTarget.trim() || undefined,
    })
    if (seq !== weakReqSeq) return
    const items = Array.isArray(res?.items) ? res.items : []
    weakEdgeItems.value = items
    if (!items.some((item) => item.id === selectedWeakEdgeId.value)) {
      selectedWeakEdgeId.value = items[0]?.id ?? ''
    }
    if (mode.value === 'graph' && renderMode.value === '2d' && graphData.value.available) {
      await drawGraph()
    }
  } catch {
    if (seq !== weakReqSeq) return
    weakEdgeItems.value = []
    weakEdgesError.value = '薄弱知识边诊断暂时不可用，请确认知识图谱服务已连接。'
    if (mode.value === 'graph' && renderMode.value === '2d' && graphData.value.available) {
      await drawGraph()
    }
  } finally {
    if (seq === weakReqSeq) {
      weakEdgesLoading.value = false
    }
  }
}

async function toggleWeakMode() {
  weakModeOpen.value = !weakModeOpen.value
  if (weakModeOpen.value) {
    await loadWeakEdges(selectedNode.value)
  } else {
    weakEdgesError.value = ''
    if (mode.value === 'graph' && renderMode.value === '2d' && graphData.value.available) {
      await drawGraph()
    }
  }
}

function handleWeakEdgeRepaired(item: WeakKnowledgeEdgeItem) {
  if (!repairedWeakEdgeIds.value.includes(item.id)) {
    repairedWeakEdgeIds.value = [...repairedWeakEdgeIds.value, item.id]
  }
  const key = makeEdgeTripleKey(item.subject, item.predicate, item.object)
  if (!repairedWeakEdgeKeys.value.includes(key)) {
    repairedWeakEdgeKeys.value = [...repairedWeakEdgeKeys.value, key]
  }
  if (mode.value === 'graph' && renderMode.value === '2d' && graphData.value.available) {
    void drawGraph()
  }
}

function resetWeakSessionState() {
  weakReqSeq++
  weakModeOpen.value = false
  weakEdgesLoading.value = false
  weakEdgesError.value = ''
  weakEdgeItems.value = []
  selectedWeakEdgeId.value = ''
  repairedWeakEdgeIds.value = []
  repairedWeakEdgeKeys.value = []
  if (mode.value === 'graph' && renderMode.value === '2d' && graphData.value.available) {
    void drawGraph()
  }
}

watch(relationFilter, () => {
  if (renderMode.value === '2d') void drawGraph()
  if (graphData.value.available) graphRenderSeq.value++
})
watch(isDark, () => { if (mode.value === 'graph' && renderMode.value === '2d' && graphData.value.available) void drawGraph() })
watch(() => route.query.weakEdges, (next) => {
  if ((next === '1' || next === 'true') && !weakModeOpen.value) {
    mode.value = 'graph'
    void toggleWeakMode()
  }
})

onMounted(() => {
  void loadKnowledgePoints()
  if (mode.value === 'graph') searchEntity(routeEntity || new URLSearchParams(window.location.search).get('entity') || entity.value)
  window.addEventListener('knowledge:select', onSelectEntity)
  window.addEventListener('session:changed', resetWeakSessionState)
})
function onSelectEntity(event: Event) {
  const value = (event as CustomEvent<string>).detail
  if (value) {
    if (value === entity.value && (loading.value || graphData.value.available)) return
    entity.value = value
    selectedNode.value = value
    mode.value = 'graph'
    void searchEntity(value)
  }
}
onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
  window.removeEventListener('knowledge:select', onSelectEntity)
  window.removeEventListener('session:changed', resetWeakSessionState)
  destroyGraph()
})
</script>

<template>
  <div class="page-stack graph-page">
    <SectionHeading title="知识图谱" description="检索概念节点与跨课程关联脉络">
      <RouterLink
        class="button button-outline"
        :to="{ path: '/tutor', query: selectedNode ? { entity: selectedNode } : undefined }"
      ><Sparkles :size="16" />围绕此知识提问</RouterLink>
    </SectionHeading>
    <div v-squash-track="{ variant: 'surface' }" class="graph-mode-switch" role="tablist" aria-label="知识关系视图"><button :class="{ active: mode === 'graph' }" role="tab" aria-label="图谱浏览" :aria-selected="mode === 'graph'" aria-controls="knowledge-graph-panel" @click="switchMode('graph')">图谱浏览</button><button :class="{ active: mode === 'path' }" role="tab" aria-label="先修学习路径" :aria-selected="mode === 'path'" aria-controls="prerequisite-path-panel" @click="switchMode('path')">先修学习路径</button><button :class="{ active: mode === 'compare' }" role="tab" aria-label="概念对比" :aria-selected="mode === 'compare'" aria-controls="concept-comparison-panel" data-testid="graph-mode-compare" @click="switchMode('compare')">概念对比</button><button :class="{ active: mode === 'quiz' }" role="tab" aria-label="关系辨析" :aria-selected="mode === 'quiz'" aria-controls="kg-triple-quiz-panel" data-testid="graph-mode-quiz" @click="switchMode('quiz')">关系辨析</button></div>
    <ContentSwapStage
      :swap-key="mode"
      :order="GRAPH_MODE_ORDER"
      variant="slide"
      :clip="!isFullscreen"
    >
    <PrerequisitePathPanel v-if="mode === 'path'" id="prerequisite-path-panel" role="tabpanel" :course-id="courseId" :initial-target-id="pathTargetId" @target-change="setPathEntity" />
    <ConceptComparisonPanel v-else-if="mode === 'compare'" id="concept-comparison-panel" role="tabpanel" :course-points="coursePoints" :initial-left="selectedNode" @focus-entity="focusComparedEntity" @ask-tutor="askTutorComparison" />
    <GraphTripleQuizPanel v-else-if="mode === 'quiz'" id="kg-triple-quiz-panel" role="tabpanel" :graph-data="graphData" :selected-entity="selectedNode" :graph-error="error" :expanding="expandingHop" :loading="loading" @expand-hop="expandSelectedNode" @focus-entity="focusComparedEntity" @retry="searchEntity()" />
    <div v-else id="knowledge-graph-panel" class="graph-browser" role="tabpanel">
    <section class="graph-toolbar" aria-label="图谱数据概况">
      <span class="graph-count" :class="{ 'is-loading-stat': loading }"><Network :size="16" />{{ displayGraphNodes.length }} 个实体</span>
      <span class="graph-count" :class="{ 'is-loading-stat': loading }">{{ displayGraphEdges.length }} 条关系</span>
      <span class="graph-count" :class="{ 'is-loading-stat': loading }">当前查询：{{ selectedNode }}</span>
      <div class="graph-hop-controls">
        <button
          type="button"
          class="button button-outline button-small graph-weak-toggle"
          :class="{ 'is-weak-active': weakModeOpen }"
          :aria-pressed="weakModeOpen"
          data-testid="graph-weak-edges-toggle"
          @click="toggleWeakMode()"
        >
          <Wrench :size="14" aria-hidden="true" />
          <span>{{ weakModeOpen ? '关闭薄弱边诊断' : '薄弱知识边诊断' }}</span>
        </button>
        <div v-squash-track="{ itemSelector: '.graph-hop-btn', variant: 'accent-soft' }" class="graph-hop-pills" role="group" aria-label="图谱探索跳数">
          <button type="button" class="graph-hop-btn" :class="{ active: hopDepth === 1 }" data-testid="graph-hop-1" @click="setHopDepth(1)">1 跳邻域</button>
          <button type="button" class="graph-hop-btn" :class="{ active: hopDepth === 2 }" data-testid="graph-hop-2" @click="setHopDepth(2)">2 跳扩展</button>
        </div>
        <button type="button" class="button button-outline button-small" :disabled="expandingHop || loading || !selectedNode" data-testid="graph-expand-node" @click="expandSelectedNode()">
          <Plus :size="14" /><span>{{ expandingHop ? '扩展中…' : `展开「${selectedNode}」+1跳` }}</span>
        </button>
      </div>
    </section>
    <section class="graph-explore-layout">
      <div class="graph-panel">
        <RealProgressBar
          data-testid="graph-expand-progress"
          :visible="expandProgress.visible.value"
          :mode="expandProgress.mode.value"
          :status="expandProgress.status.value"
          :value="expandProgress.displayProgress.value"
          :current-step="expandProgress.completedSteps.value"
          :total-steps="expandProgress.totalSteps.value"
          :label="expandProgress.label.value"
          :detail="expandProgress.detail.value"
          size="thin"
        />
        <VisualizationViewport
          title="课程知识关系"
          description="拖动节点、缩放画布，或切换实体查看相邻关系。"
          :mode="renderMode"
          :status="renderMode === '3d' ? 'Three.js 3D' : 'G6 2D'"
          :loading="loading"
          loading-label="正在从知识图谱检索实体与三元组关系"
          skeleton-variant="graph-canvas"
          :reveal-key="graphRenderSeq"
          :error="error"
          :unavailable="graphUnavailable"
          :empty="!graphData.nodes.length && graphData.available"
          searchable
          :search-value="entity"
          @search="scheduleSearch"
          @focus="focusGraph"
          @retry="searchEntity()"
          @reset="searchEntity('黑盒测试')"
          @mode-change="switchRenderMode"
          @fullscreen-change="onFullscreenChange"
        >
          <ThreeGraphCanvas v-if="renderMode === '3d'" :nodes="displayGraphNodes" :edges="visibleEdges" :selected-id="selectedNode" @select="selectedNode = $event" />
          <div v-else ref="graphHost" class="graph-canvas" data-testid="knowledge-graph"></div>
          <template #footer>
            <div class="graph-viewport-footer"><div class="graph-legend"><span><i class="legend-node"></i>课程知识点</span><span><i class="legend-line"></i>知识关系</span><span v-if="weakModeOpen"><i class="legend-line-weak"></i>待修补薄弱边</span><span v-if="weakModeOpen && repairedWeakEdgeIds.length"><i class="legend-line-repaired"></i>已点亮修补</span><span class="graph-hint"><CircleHelp :size="14" />拖动节点或画布探索</span></div><div v-squash-track="{ itemSelector: 'button', variant: 'surface' }" v-floating-dock="{ itemSelector: 'button', variant: 'pill', singleRowScroll: false, expandContainer: false, maxLiftPx: 3.5, maxScale: 1.12, maxMarginBonusPx: 2.5, maxTotalExpandPx: 14 }" class="graph-examples"><span>快速查看</span><button v-for="item in exampleEntities" :key="item" :class="{ active: entity.trim() === item }" :aria-pressed="entity.trim() === item" @click="searchEntity(item)"><span class="dock-label">{{ item }}</span></button></div></div>
          </template>
          <template #overlay>
            <article v-if="selectedNode" class="fullscreen-node-card">
              <div class="fullscreen-node-head"><strong>{{ selectedNode }}</strong><span class="fullscreen-node-tag">{{ selectedRelations.length }} 条相邻关系</span></div>
              <div class="fullscreen-node-actions"><RouterLink class="text-button" :to="{ path: '/tutor', query: selectedNode ? { entity: selectedNode } : undefined }"><Sparkles :size="13" />围绕此知识提问</RouterLink></div>
            </article>
          </template>
        </VisualizationViewport>
      </div>
      <aside class="entity-panel">
        <SkeletonCrossfade
          :loading="loading"
          :has-content="!loading"
          :delay-ms="140"
          :min-display-ms="220"
          min-height="360px"
          label="正在整理实体关联与证据三元组"
        >
          <template #skeleton="{ exiting }">
            <ContentSkeleton variant="graph-sidebar" :delay-ms="0" :exiting="exiting" label="正在整理实体关联与证据三元组" />
          </template>
          <div v-if="!loading" ref="entityPanelRef" class="entity-panel-body" :class="{ 'is-chart-in-view': entityPanelInView }">
            <ContentSwapStage :swap-key="weakModeOpen" variant="rise" :clip="false">
              <WeakEdgeRepairPanel
                v-if="weakModeOpen"
                :loading="weakEdgesLoading"
                :error="weakEdgesError"
                :items="weakEdgeItems"
                :selected-edge-id="selectedWeakEdgeId"
                :repaired-ids="repairedWeakEdgeIds"
                @select="selectedWeakEdgeId = $event"
                @repaired="handleWeakEdgeRepaired"
                @retry="loadWeakEdges(selectedNode)"
                @focus-entity="searchEntity($event)"
              />
            </ContentSwapStage>
            <BlurReveal :active="!loading" :reveal-key="graphRenderSeq" :blur-px="10" :duration-ms="540" :delay-ms="80">
              <p class="eyebrow">{{ graphData.available ? '当前选中实体' : '查询实体' }}</p><h2>{{ selectedNode }}</h2><span v-if="graphData.available" class="entity-type">课程知识点</span>
              <div class="entity-stats"><div><strong><AnimatedNumber :value="selectedRelations.length" :ready="!loading" :in-view="entityPanelInView" /></strong><span>关联关系</span></div><div><strong><AnimatedNumber :value="graphData.evidence.length" :ready="!loading" :in-view="entityPanelInView" /></strong><span>证据三元组</span></div></div>
              <div v-if="selectedMasteryPoint" class="entity-mastery-card" data-testid="entity-mastery-card">
                <div class="entity-mastery-head">
                  <span>个人掌握保持度</span>
                  <strong><AnimatedNumber :value="effectiveMasteryPercent(selectedMasteryPoint)" :ready="!loading" :in-view="entityPanelInView" suffix="%" /></strong>
                </div>
                <div class="entity-mastery-bar">
                  <i :style="{ width: effectiveMasteryPercent(selectedMasteryPoint) + '%' }"></i>
                </div>
                <div class="entity-mastery-meta">
                  <span>历史峰值 <AnimatedNumber :value="peakMasteryPercent(selectedMasteryPoint)" :ready="!loading" :in-view="entityPanelInView" suffix="%" /></span>
                  <span v-if="retentionAlertLabel(selectedMasteryPoint)" class="entity-mastery-alert">
                    <Clock3 :size="12" aria-hidden="true" />{{ retentionAlertLabel(selectedMasteryPoint) }}
                  </span>
                </div>
                <div class="entity-mastery-actions">
                  <button type="button" class="text-button" @click="router.push({ path: '/courses', query: { courseId: String(selectedMasteryPoint.courseId), knowledgePointId: String(selectedMasteryPoint.id) } })"><BookOpen :size="13" />阅读小节</button>
                  <button type="button" class="text-button" @click="router.push({ path: '/practice', query: { knowledgePointId: String(selectedMasteryPoint.id) } })"><CheckSquare :size="13" />专项练习</button>
                  <button type="button" class="text-button" @click="router.push({ path: '/tutor', query: { activity: 'feynman', entity: selectedMasteryPoint.graphEntity || selectedMasteryPoint.name, courseId: String(selectedMasteryPoint.courseId) } })"><GraduationCap :size="13" />费曼自检</button>
                </div>
              </div>
            </BlurReveal>
            <BlurReveal :active="!loading" :reveal-key="graphRenderSeq" :blur-px="10" :duration-ms="540" :delay-ms="160">
              <div v-if="renderMode === '3d'" class="graph-analysis"><p class="mini-heading">交互分析</p><label>关系筛选<select v-model="relationFilter" aria-label="关系类型筛选"><option value="ALL">全部关系</option><option v-for="item in relationOptions" :key="item" :value="item">{{ item }}</option></select></label><div><span>节点度数</span><strong>{{ selectedRelations.length }}</strong></div><div><span>平均证据分</span><strong>{{ averageEvidenceScore }}</strong></div></div>
              <div class="relation-list"><p class="mini-heading">相邻知识</p><div v-if="selectedRelations.length === 0" class="empty-relations">搜索并加载图谱后查看相邻知识。</div><button v-for="edge in selectedRelations" :key="edge.source + edge.label + edge.target" class="relation-item" @click="searchEntity(edge.source === selectedNode ? edge.target : edge.source)"><span>{{ edge.source === selectedNode ? edge.label + ' →' : '← ' + edge.label }}</span><strong>{{ edge.source === selectedNode ? edge.target : edge.source }}</strong><ArrowUpRight :size="14" /></button></div>
              <div class="graph-bridge-panel" data-testid="graph-bridge-panel">
                <p class="mini-heading"><GitCommitHorizontal :size="14" /> 概念桥梁路径发现</p>
                <div class="graph-bridge-form">
                  <input v-model="bridgeTarget" type="text" list="graph-bridge-suggestions" placeholder="输入目标概念（如 数据字典）" aria-label="桥梁发现目标概念" data-testid="graph-bridge-input" @keyup.enter="analyzeBridgePath(false)" />
                  <datalist id="graph-bridge-suggestions">
                    <option v-for="n in graphData.nodes" :key="n.id" :value="n.id" />
                    <option v-for="kp in coursePoints" :key="'kp-' + kp.id" :value="kp.graphEntity || kp.name" />
                  </datalist>
                  <button type="button" class="button button-outline button-small" :disabled="!bridgeTarget.trim() || expandingHop" data-testid="graph-bridge-btn" @click="analyzeBridgePath(true)">查找桥接</button>
                </div>
                <div v-if="bridgeResult" class="graph-bridge-result" data-testid="graph-bridge-result">
                  <template v-if="bridgeResult.found">
                    <p v-if="!bridgeResult.steps.length">「{{ selectedNode }}」与目标概念为同一节点。</p>
                    <ol v-else class="graph-bridge-steps">
                      <li v-for="(step, sIdx) in bridgeResult.steps" :key="sIdx">
                        <strong>{{ step.from }}</strong>
                        <span>{{ step.relation }}</span>
                        <strong>{{ step.to }}</strong>
                      </li>
                    </ol>
                    <p
                      v-if="(bridgeResult.candidatePathCount || 0) > 1"
                      class="graph-bridge-efidf-meta"
                      data-testid="graph-bridge-efidf-meta"
                    >
                      已从 {{ bridgeResult.candidatePathCount }} 条等长路径中按实体信息度（EF-IDF）优选桥梁路径
                    </p>
                  </template>
                  <p v-else class="graph-bridge-empty">当前已加载子图中暂未发现「{{ selectedNode }}」到「{{ bridgeTarget }}」的连通路径，可点击上方扩展邻域或切换 2 跳后再试。</p>
                </div>
              </div>
            </BlurReveal>
            <BlurReveal :active="!loading" :reveal-key="graphRenderSeq" :blur-px="8" :duration-ms="500" :delay-ms="230">
              <GraphEvidenceDrawer v-model="evidenceOpen" :node="selectedNode" :triples="selectedEvidence" @ask="askTutorWithEntity($event)" />
            </BlurReveal>
          </div>
        </SkeletonCrossfade>
      </aside>
    </section>
    </div>
    </ContentSwapStage>
  </div>
</template>

<style scoped>
.entity-panel-body {
  display: grid;
  gap: 0;
  min-width: 0;
}
.graph-count.is-loading-stat {
  opacity: 0.65;
  transition: opacity var(--motion);
}
.entity-mastery-card {
  display: grid;
  gap: 8px;
  min-width: 0;
  margin-top: 12px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.entity-mastery-head,
.entity-mastery-meta,
.entity-mastery-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
}
.entity-mastery-head {
  justify-content: space-between;
  font-size: var(--fs-small);
  color: var(--text-muted);
}
.entity-mastery-head strong {
  color: var(--accent-strong);
  font-size: var(--fs-body);
  font-variant-numeric: tabular-nums;
}
.entity-mastery-bar {
  height: 5px;
  overflow: hidden;
  background: var(--surface-tint);
  border-radius: var(--radius-pill);
}
.entity-mastery-bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: inherit;
  transform: scaleX(0);
  transform-origin: left center;
  transition: transform 800ms var(--ease-out-expo), width 520ms var(--ease-out-expo);
}
.is-chart-in-view .entity-mastery-bar i {
  transform: scaleX(1);
}
.entity-mastery-meta {
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.entity-mastery-alert {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  color: var(--warning-strong);
  font-weight: 600;
}
.graph-hop-controls {
  margin-left: auto;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.graph-hop-pills {
  display: inline-flex;
  padding: 2px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}
.graph-hop-btn {
  padding: 4px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.graph-hop-btn.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
}
.graph-weak-toggle.is-weak-active {
  border-color: var(--danger);
  background: var(--danger-soft);
  color: var(--danger-strong);
}
.legend-line-weak {
  display: inline-block;
  width: 16px;
  height: 0;
  border-top: 2px dashed var(--danger);
  vertical-align: middle;
}
.legend-line-repaired {
  display: inline-block;
  width: 16px;
  height: 2px;
  background: var(--accent);
  vertical-align: middle;
}
.graph-bridge-panel {
  display: grid;
  gap: 8px;
  min-width: 0;
  margin-top: 16px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}
.graph-bridge-panel .mini-heading {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
}
.graph-bridge-form {
  display: flex;
  gap: 6px;
}
.graph-bridge-form input {
  flex: 1;
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
}
.graph-bridge-result {
  min-width: 0;
  font-size: var(--fs-caption);
  color: var(--text-muted);
  overflow-wrap: anywhere;
}
.graph-bridge-steps {
  margin: 0;
  padding-left: 20px;
  display: grid;
  gap: 4px;
  font-variant-numeric: tabular-nums;
}
.graph-bridge-steps span {
  margin: 0 5px;
  color: var(--accent-strong);
}
.graph-bridge-empty {
  margin: 0;
  line-height: 1.5;
}
.graph-bridge-efidf-meta {
  margin: 6px 0 0;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  line-height: 1.45;
}
@media (max-width: 620px) {
  .graph-hop-controls {
    margin-left: 0;
    width: 100%;
  }
  .graph-bridge-form {
    flex-wrap: wrap;
  }
  .entity-mastery-card,
  .graph-bridge-panel {
    padding: var(--card-padding);
  }
}
@media (prefers-reduced-motion: reduce) {
  .entity-mastery-bar i {
    transform: none;
    transition: none;
  }
}
</style>
