<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowRight, ChevronLeft, ChevronRight, CircleAlert, Clock3, Download, GitFork, ListTree, Network, RotateCcw, RotateCw } from '@lucide/vue'
import { api, apiError, learningApi, type MasteryMap, type MasteryMapNode } from '../api/client'
import { useTheme } from '../composables/useTheme'
import { buildPrerequisiteRoadmapStages } from '../domain/graphAlgorithms'
import { bindGraphViewportSync, graphViewportPadding, type GraphViewportInstance } from '../domain/graphViewport'
import { mastery } from '../domain/vizPalette'
import {
  effectiveMasteryPercent,
  normalizeReviewUrgency,
  peakMasteryPercent,
  retentionAlertLabel,
  RETENTION_RULE_SUMMARY,
} from '../domain/masteryRetention'
import SectionHeading from '../components/SectionHeading.vue'
import VisualizationViewport from '../components/VisualizationViewport.vue'
import GraphEvidenceDrawer from '../components/GraphEvidenceDrawer.vue'
const ThreeGraphCanvas = defineAsyncComponent(() => import('../components/ThreeGraphCanvas.vue'))
import LearningContextActions from '../components/LearningContextActions.vue'
import ConceptMapBuilderPanel from '../components/ConceptMapBuilderPanel.vue'
import FadedWorkedExampleModal from '../components/FadedWorkedExampleModal.vue'
import BlurReveal from '../components/BlurReveal.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import AnimatedNumber from '../components/AnimatedNumber.vue'
import FlipCard3D from '../components/FlipCard3D.vue'
import { useInViewOnce } from '../composables/useInViewOnce'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

interface Course { id: number; name: string; term: string }
const router = useRouter()
const fadedOpen = ref(false)
const fadedTopic = ref('')
function openFadedExample(node: MasteryMapNode) {
  fadedTopic.value = node.graphEntity || node.name || '软件工程'
  fadedOpen.value = true
}
const route = useRoute()
const host = ref<HTMLElement | null>(null)
const courses = ref<Course[]>([])
const courseId = ref<number | undefined>(Number(route.query.courseId) || undefined)
const statusFilter = ref<'ALL' | 'WEAK' | 'DUE' | 'BLOCKED' | 'MASTERED'>('ALL')
const map = ref<MasteryMap | null>(null)
const mapRenderSeq = ref(0)
const loading = ref(true)
const error = ref('')
const renderMode = ref<'2d' | '3d'>('2d')
const mapViewMode = ref<'graph' | 'roadmap' | 'builder'>('graph')
const isFullscreen = ref(false)
const selectedNodeId = ref<number | undefined>()
const evidenceOpen = ref(false)
const roadmapFlippedIds = ref<Record<number, boolean>>({})
const roadmapResetEpoch = ref(0)
const masteryListRef = ref<HTMLElement | null>(null)
const pageSize = ref<6 | 10 | 20>(6)
const currentPage = ref(1)
const isPrinting = ref(false)
const exportNotice = ref('')

function isRoadmapFlipped(nodeId: number) {
  return Boolean(roadmapFlippedIds.value[nodeId])
}

function setRoadmapFlipped(nodeId: number, value: boolean) {
  if (value) {
    roadmapFlippedIds.value = { ...roadmapFlippedIds.value, [nodeId]: true }
    return
  }
  if (roadmapFlippedIds.value[nodeId]) {
    const next = { ...roadmapFlippedIds.value }
    delete next[nodeId]
    roadmapFlippedIds.value = next
  }
}

function resetRoadmapFlips() {
  roadmapFlippedIds.value = {}
  roadmapResetEpoch.value += 1
}

function openNodeEvidence(nodeId: number) {
  selectNodeAndSyncPage(nodeId, true)
}
const { inView: masteryListInView } = useInViewOnce(masteryListRef, { threshold: 0.2 })
const { isDark } = useTheme()
let graph: GraphViewportInstance | null = null
let viewportSync: ReturnType<typeof bindGraphViewportSync> | null = null

const selectedNode = computed(() => map.value?.nodes.find(node => node.id === selectedNodeId.value) ?? null)
const filteredNodes = computed(() => {
  const nodes = map.value?.nodes ?? []
  switch (statusFilter.value) {
    case 'WEAK':
      return nodes.filter(node => effectiveMasteryPercent(node) < 60)
    case 'DUE':
      return nodes.filter(node => Boolean(retentionAlertLabel(node)) || node.dueReviewCount > 0)
    case 'BLOCKED':
      return nodes.filter(node => node.status === 'BLOCKED')
    case 'MASTERED':
      return nodes.filter(node => node.status === 'MASTERED')
    default:
      return nodes
  }
})

interface MasteryPageButtonItem {
  key: string
  page: number | null
  label: string
}

const totalPages = computed(() => Math.max(1, Math.ceil(filteredNodes.value.length / pageSize.value)))

const pagedNodes = computed(() => {
  const safePage = Math.min(Math.max(1, currentPage.value), totalPages.value)
  const start = (safePage - 1) * pageSize.value
  return filteredNodes.value.slice(start, start + pageSize.value)
})

const displayedNodes = computed(() => (isPrinting.value ? filteredNodes.value : pagedNodes.value))

const visiblePageItems = computed<MasteryPageButtonItem[]>(() => {
  const total = totalPages.value
  const current = currentPage.value
  if (total <= 7) {
    return Array.from({ length: total }, (_, idx) => ({
      key: `p-${idx + 1}`,
      page: idx + 1,
      label: String(idx + 1),
    }))
  }
  const pages = new Set<number>([1, total, current, current - 1, current + 1])
  if (current <= 3) {
    pages.add(2); pages.add(3); pages.add(4)
  } else if (current >= total - 2) {
    pages.add(total - 1); pages.add(total - 2); pages.add(total - 3)
  }
  const sorted = Array.from(pages).filter((p) => p >= 1 && p <= total).sort((a, b) => a - b)
  const items: MasteryPageButtonItem[] = []
  for (let i = 0; i < sorted.length; i++) {
    const p = sorted[i]
    const prev = sorted[i - 1]
    if (prev !== undefined && p - prev > 1) {
      items.push({ key: `gap-${prev}-${p}`, page: null, label: '…' })
    }
    items.push({ key: `p-${p}`, page: p, label: String(p) })
  }
  return items
})

function goToPage(nextPage: number) {
  const clamped = Math.min(Math.max(1, nextPage), totalPages.value)
  if (clamped === currentPage.value) return
  currentPage.value = clamped
}

function selectNodeAndSyncPage(nodeId: number, openDrawer = false) {
  selectedNodeId.value = nodeId
  if (openDrawer) evidenceOpen.value = true
  const idx = filteredNodes.value.findIndex((item) => item.id === nodeId)
  if (idx >= 0) {
    currentPage.value = Math.floor(idx / pageSize.value) + 1
  }
}

function destroyGraph() {
  viewportSync?.destroy()
  viewportSync = null
  graph?.destroy()
  graph = null
}
function statusLabel(status: MasteryMapNode['status']) { return ({ MASTERED: '已掌握', IN_PROGRESS: '学习中', BLOCKED: '被先修知识点阻塞', UP_NEXT: '下一步学习' }[status]) }
function statusClass(status: MasteryMapNode['status']) { return 'mastery-' + status.toLowerCase() }
async function draw() {
  await nextTick()
  if (!host.value || !map.value) return
  destroyGraph()
  const { Graph } = await import('@antv/g6')
  if (!host.value || !map.value) return
  const dark = isDark.value
  const palette = mastery(dark)
  const instance = new Graph({
    container: host.value,
    autoResize: true,
    autoFit: 'view',
    padding: graphViewportPadding(isFullscreen.value),
    data: {
      nodes: map.value.nodes.map(node => ({
        id: String(node.id),
        data: { label: node.name },
        style: {
          fill: node.status === 'MASTERED'
            ? palette.masteredFill
            : node.status === 'BLOCKED'
              ? palette.blockedFill
              : palette.pendingFill,
          stroke: node.status === 'MASTERED'
            ? palette.masteredStroke
            : node.status === 'BLOCKED'
              ? palette.blockedStroke
              : palette.pendingStroke,
          lineWidth: 1.5,
          size: 50,
          labelText: node.name,
          labelFill: palette.labelFill,
          labelFontSize: 11,
          labelPlacement: 'bottom',
          labelOffsetY: 7,
        },
      })),
      edges: map.value.edges.map((edge, index) => ({
        id: 'mastery-edge-' + index,
        source: String(edge.source),
        target: String(edge.target),
        data: { label: edge.relation },
        style: {
          stroke: palette.edgeStroke,
          lineWidth: 1.2,
          endArrow: true,
          labelText: edge.relation,
          labelFill: palette.edgeLabelFill,
          labelFontSize: 9,
        },
      })),
    },
    layout: { type: 'force', preventOverlap: true, linkDistance: 150, nodeSize: 56, gravity: 14 },
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element'],
  }) as GraphViewportInstance
  graph = instance
  viewportSync = bindGraphViewportSync(host.value, () => graph, () => isFullscreen.value)
  instance.on('afterlayout', () => { viewportSync?.syncFit(false) })
  instance.on('node:click', (event) => {
    const id = (event as { target?: { id?: string } }).target?.id
    if (id) selectNodeAndSyncPage(Number(id), true)
  })
  await instance.render()
  viewportSync.syncFit(false)
}
async function load() {
  loading.value = true; error.value = ''
  resetRoadmapFlips()
  try { map.value = await learningApi.masteryMap(courseId.value) }
  catch (cause) { map.value = null; destroyGraph(); error.value = apiError(cause, '个人掌握图谱暂时无法加载。') }
  finally {
    loading.value = false
    if (map.value && renderMode.value === '2d') {
      await nextTick()
      await draw()
    }
    if (map.value) {
      mapRenderSeq.value++
    }
  }
}
const graphNodes = computed(() => map.value?.nodes.map(node => ({ id: String(node.id), label: node.name })) || [])
const graphEdges = computed(() => map.value?.edges.map(edge => ({ source: String(edge.source), target: String(edge.target), label: edge.relation })) || [])
const roadmapStages = computed(() => buildPrerequisiteRoadmapStages(filteredNodes.value, map.value?.edges ?? []))
const nodeNameById = computed(() => {
  const dict = new Map<number, string>()
  for (const n of map.value?.nodes ?? []) dict.set(n.id, n.name)
  return dict
})
function switchMapViewMode(next: 'graph' | 'roadmap' | 'builder') {
  mapViewMode.value = next
  if (next === 'roadmap' || next === 'builder') {
    destroyGraph()
    if (next === 'roadmap') resetRoadmapFlips()
    if (map.value) mapRenderSeq.value++
  } else if (renderMode.value === '2d' && map.value) {
    void draw()
    mapRenderSeq.value++
  }
}
watch(statusFilter, () => {
  currentPage.value = 1
  resetRoadmapFlips()
})
watch(pageSize, () => {
  currentPage.value = 1
})
watch(totalPages, (maxPage) => {
  if (currentPage.value > maxPage) currentPage.value = maxPage
})
watch(isDark, () => {
  if (mapViewMode.value === 'graph' && renderMode.value === '2d' && map.value) void draw()
})
function switchRenderMode(next: '2d' | '3d') {
  renderMode.value = next
  if (next === '3d') destroyGraph()
  else void draw()
  if (map.value) mapRenderSeq.value++
}
function onFullscreenChange(fullscreen: boolean) {
  isFullscreen.value = fullscreen
  if (renderMode.value === '2d') viewportSync?.syncFit(true)
}
function focusSelected() {
  if (selectedNodeId.value && graph?.focusElement) graph.focusElement(String(selectedNodeId.value), { duration: 350 })
  else graph?.fitView?.({ when: 'always' }, { duration: 350 })
}
async function loadCourses() {
  try { courses.value = (await api.get<Course[]>('/courses')).data } catch { courses.value = [] }
}
function practice(node: MasteryMapNode) { void router.push({ path: '/practice', query: { knowledgePointId: String(node.id) } }) }
function study(node: MasteryMapNode) { void router.push({ path: '/courses', query: { courseId: String(node.courseId), knowledgePointId: String(node.id) } }) }
function review() { void router.push({ path: '/review' }) }
async function exportMasteryPng() {
  exportNotice.value = ''
  if (mapViewMode.value !== 'graph' || renderMode.value !== '2d') {
    exportNotice.value = '请先切换至「关系画布 · 2D」模式后再导出高清 PNG 图片。'
    return
  }
  const graphAny = graph as unknown as { toDataURL?: (type?: string) => Promise<string> | string } | null
  let dataUrl = ''
  try {
    if (graphAny && typeof graphAny.toDataURL === 'function') {
      dataUrl = await graphAny.toDataURL('image/png')
    } else {
      const canvas = host.value?.querySelector('canvas')
      if (canvas && typeof canvas.toDataURL === 'function') {
        dataUrl = canvas.toDataURL('image/png')
      }
    }
  } catch {
    dataUrl = ''
  }
  if (!dataUrl || !dataUrl.startsWith('data:image/')) {
    exportNotice.value = '当前环境未能生成图谱画布图片，请稍后重试或使用浏览器打印保存。'
    return
  }
  const link = document.createElement('a')
  link.href = dataUrl
  link.download = `mastery-map-${new Date().toISOString().slice(0, 10)}.png`
  document.body.appendChild(link)
  link.click()
  link.remove()
  exportNotice.value = '已导出个人掌握图谱 PNG 图片'
}
function onCourseChange() {
  currentPage.value = 1
  const nextQuery = { ...route.query }
  if (courseId.value) nextQuery.courseId = String(courseId.value)
  else delete nextQuery.courseId
  void router.replace({ query: nextQuery })
  void load()
}
watch(() => route.query.courseId, (raw) => {
  const next = Number(raw) || undefined
  if (next !== courseId.value) {
    courseId.value = next
    currentPage.value = 1
    void load()
  }
})
function onBeforePrint() { isPrinting.value = true }
function onAfterPrint() { isPrinting.value = false }
onMounted(async () => {
  if (typeof window !== 'undefined') {
    window.addEventListener('beforeprint', onBeforePrint)
    window.addEventListener('afterprint', onAfterPrint)
  }
  await loadCourses()
  await load()
})
onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('beforeprint', onBeforePrint)
    window.removeEventListener('afterprint', onAfterPrint)
  }
  destroyGraph()
})
</script>

<template>
  <div class="page-stack mastery-page">
    <SectionHeading v-reveal title="个性化掌握图谱" description="基于答题记录、复习队列与课程先修配置生成">
      <div class="mastery-head-actions no-print">
        <button type="button" class="button button-outline" :disabled="loading || !map?.nodes?.length" data-testid="mastery-export-png" @click="exportMasteryPng"><Download :size="15" />导出图谱 PNG</button>
        <button class="button button-outline" :disabled="loading" @click="load"><RotateCcw :size="15" />刷新</button>
      </div>
    </SectionHeading>
    <div v-if="exportNotice" class="inline-notice no-print" role="status" data-testid="mastery-export-notice">{{ exportNotice }}</div>
    <div v-if="error" class="inline-notice" role="alert"><CircleAlert :size="16" />{{ error }}<button class="text-button" @click="load">重试</button></div>
    <section class="mastery-controls workspace-toolbar"><label><Network :size="15" />课程<select v-model.number="courseId" @change="onCourseChange"><option :value="undefined">全部课程</option><option v-for="course in courses" :key="course.id" :value="course.id">{{ course.name }} · {{ course.term }}</option></select></label><div v-squash-track="{ itemSelector: '.mastery-view-btn', variant: 'accent-soft' }" class="mastery-view-switch" role="tablist" aria-label="掌握视图形态"><button type="button" role="tab" class="mastery-view-btn" :class="{ active: mapViewMode === 'graph' }" :aria-selected="mapViewMode === 'graph'" data-testid="mastery-view-graph" @click="switchMapViewMode('graph')"><GitFork :size="14" />关系画布</button><button type="button" role="tab" class="mastery-view-btn" :class="{ active: mapViewMode === 'roadmap' }" :aria-selected="mapViewMode === 'roadmap'" data-testid="mastery-view-roadmap" @click="switchMapViewMode('roadmap')"><ListTree :size="14" />能力路线图</button><button type="button" role="tab" class="mastery-view-btn" :class="{ active: mapViewMode === 'builder' }" :aria-selected="mapViewMode === 'builder'" data-testid="mastery-view-builder" @click="switchMapViewMode('builder')"><Network :size="14" />概念图自建</button></div><span v-if="map" class="mastery-summary">{{ map.courseName }} · {{ map.nodes.length }} 个知识点 · {{ map.edges.length }} 条先修关系</span></section>
    <SkeletonCrossfade
      :loading="loading && !map"
      :has-content="Boolean(map) || Boolean(error)"
      :delay-ms="140"
      :min-display-ms="220"
      min-height="460px"
      label="正在汇总个人掌握记录"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="graph-mastery" :delay-ms="0" :exiting="exiting" label="正在汇总个人掌握记录" />
      </template>
      <div v-if="map" class="page-stack">
        <ConceptMapBuilderPanel v-if="mapViewMode === 'builder'" :course-id="courseId" :default-topic="map.nodes[0]?.name || '需求分析'" />
        <BlurReveal v-else-if="mapViewMode === 'roadmap'" :active="Boolean(map) && !loading" :reveal-key="mapRenderSeq" :blur-px="14" :duration-ms="700">
          <section class="roadmap-board" data-testid="mastery-roadmap-board" aria-label="先修分层能力路线图">
            <div v-if="!roadmapStages.length" class="empty-state"><strong>当前筛选条件下暂无路线图节点</strong></div>
            <div v-for="stage in roadmapStages" :key="stage.stageIndex" class="roadmap-stage">
              <div class="roadmap-stage-rail">
                <span class="roadmap-stage-badge">{{ stage.stageIndex }}</span>
                <h3>{{ stage.title }}</h3>
                <small>{{ stage.nodes.length }} 个知识点</small>
              </div>
              <div class="roadmap-stage-cards">
                <FlipCard3D
                  v-for="node in stage.nodes"
                  :key="node.id"
                  :flipped="isRoadmapFlipped(node.id)"
                  :instant-reset-key="roadmapResetEpoch"
                  class="roadmap-card"
                  :class="[statusClass(node.status), { selected: selectedNodeId === node.id }]"
                  :aria-label-front="`${node.name}：点击翻面查看先修依赖与学习入口`"
                  :aria-label-back="`${node.name} 详情：点击空白处翻回正面`"
                  :surface-test-id="`roadmap-flip-card-${node.id}`"
                  :front-test-id="`roadmap-flip-front-${node.id}`"
                  :back-test-id="`roadmap-flip-back-${node.id}`"
                  @update:flipped="setRoadmapFlipped(node.id, $event)"
                >
                  <template #front>
                    <div class="roadmap-card-face-body">
                      <div class="roadmap-card-head">
                        <strong>{{ node.name }}</strong>
                        <span class="roadmap-status-pill">{{ statusLabel(node.status) }}</span>
                      </div>
                      <div class="mastery-progress">
                        <span class="mastery-progress-peak" :style="{ width: peakMasteryPercent(node) + '%' }"></span>
                        <i :style="{ width: effectiveMasteryPercent(node) + '%' }"></i>
                      </div>
                      <p class="roadmap-card-meta">保持度 {{ effectiveMasteryPercent(node) }}% · 峰值 {{ peakMasteryPercent(node) }}%</p>
                      <p v-if="retentionAlertLabel(node)" class="roadmap-alert-row">
                        <span class="retention-alert-badge" :class="'urgency-' + normalizeReviewUrgency(node).toLowerCase()">
                          <Clock3 :size="12" aria-hidden="true" />{{ retentionAlertLabel(node) }}
                        </span>
                      </p>
                      <span class="roadmap-flip-hint">点击翻面查看先修与入口</span>
                    </div>
                  </template>
                  <template #back="{ toggle }">
                    <div class="roadmap-card-face-body">
                      <div class="roadmap-back-head">
                        <div>
                          <small class="roadmap-entity-label">{{ node.graphEntity || node.name }}</small>
                          <strong>{{ node.name }}</strong>
                        </div>
                        <button
                          type="button"
                          class="text-button roadmap-back-close"
                          :data-testid="`roadmap-flip-back-btn-${node.id}`"
                          @click="toggle"
                        >
                          <RotateCw :size="13" aria-hidden="true" />翻回
                        </button>
                      </div>
                      <p class="roadmap-card-meta">
                        答对 {{ node.correctCount }} / {{ node.attemptCount }} 次
                        <template v-if="typeof node.feynmanScore === 'number'"> · 费曼复述 {{ Math.round(node.feynmanScore) }}%</template>
                        <template v-if="node.dueReviewCount"> · 待复习 {{ node.dueReviewCount }}</template>
                      </p>
                      <p v-if="node.prerequisiteIds.length" class="roadmap-prereq-line">
                        先修: {{ node.prerequisiteIds.map(pid => nodeNameById.get(pid) || `#${pid}`).join('、') }}
                      </p>
                      <div class="roadmap-card-actions">
                        <button type="button" class="text-button" :data-testid="`roadmap-evidence-${node.id}`" @click="openNodeEvidence(node.id)">图谱证据<ArrowRight :size="13" aria-hidden="true" /></button>
                        <button type="button" class="text-button" :data-testid="`roadmap-study-${node.id}`" @click="study(node)">课程阅读<ArrowRight :size="13" aria-hidden="true" /></button>
                        <button type="button" class="text-button" :data-testid="`roadmap-practice-${node.id}`" @click="practice(node)">专项练习<ArrowRight :size="13" aria-hidden="true" /></button>
                        <button v-if="retentionAlertLabel(node) || node.dueReviewCount > 0" type="button" class="text-button mastery-review-btn" :data-testid="`roadmap-review-${node.id}`" @click="review()">间隔复习<ArrowRight :size="13" aria-hidden="true" /></button>
                      </div>
                    </div>
                  </template>
                </FlipCard3D>
              </div>
            </div>
          </section>
        </BlurReveal>
        <VisualizationViewport
          v-else
          title="个人掌握关系"
          description="颜色表示当前掌握状态；可切换 2D/3D 视图并从节点继续学习。"
          :mode="renderMode"
          :status="renderMode === '3d' ? 'Three.js 3D' : 'G6 2D'"
          :loading="loading"
          loading-label="正在汇总个人掌握关系图谱"
          skeleton-variant="graph-canvas"
          :reveal-key="mapRenderSeq"
          :error="error"
          :empty="!map.nodes.length"
          @retry="load"
          @reset="load"
          @focus="focusSelected"
          @mode-change="switchRenderMode"
          @fullscreen-change="onFullscreenChange"
        >
          <ThreeGraphCanvas v-if="renderMode === '3d'" :nodes="graphNodes" :edges="graphEdges" :selected-id="selectedNodeId ? String(selectedNodeId) : undefined" @select="selectNodeAndSyncPage(Number($event), false)" />
          <div v-else ref="host" class="mastery-canvas" aria-label="个人掌握关系图"></div>
          <template #footer><div class="mastery-legend"><strong class="mastery-legend-title">掌握程度</strong><span><i class="legend-dot legend-mastered"></i>已掌握</span><span><i class="legend-dot legend-in-progress"></i>学习中/下一步</span><span><i class="legend-dot legend-blocked"></i>先修阻塞</span></div></template>
          <template #overlay>
            <article v-if="selectedNode" class="fullscreen-node-card">
              <div class="fullscreen-node-head"><strong>{{ selectedNode.name }}</strong><span class="fullscreen-node-tag" :class="{ 'is-warning': selectedNode.status === 'IN_PROGRESS' || selectedNode.status === 'UP_NEXT', 'is-danger': selectedNode.status === 'BLOCKED' }">{{ statusLabel(selectedNode.status) }}</span></div>
              <p class="fullscreen-node-meta">
                当前保持度 {{ effectiveMasteryPercent(selectedNode) }}% · 历史峰值 {{ peakMasteryPercent(selectedNode) }}% · {{ selectedNode.correctCount }} / {{ selectedNode.attemptCount }} 次答对<template v-if="typeof selectedNode.feynmanScore === 'number'"> · 费曼复述 {{ Math.round(selectedNode.feynmanScore) }}%</template>
              </p>
              <p v-if="retentionAlertLabel(selectedNode)" class="fullscreen-node-meta">
                <span class="retention-alert-badge" :class="'urgency-' + normalizeReviewUrgency(selectedNode).toLowerCase()"><Clock3 :size="12" aria-hidden="true" />{{ retentionAlertLabel(selectedNode) }}</span>
              </p>
              <div class="fullscreen-node-actions"><button class="text-button" type="button" @click="study(selectedNode)">课程阅读<ArrowRight :size="13" /></button><button class="text-button" type="button" @click="practice(selectedNode)">专项练习<ArrowRight :size="13" /></button><button v-if="retentionAlertLabel(selectedNode) || selectedNode.dueReviewCount > 0" class="text-button" type="button" @click="review()">间隔复习<ArrowRight :size="13" /></button></div>
            </article>
          </template>
        </VisualizationViewport>
        <BlurReveal :active="Boolean(map) && !loading" :reveal-key="mapRenderSeq" :blur-px="10" :duration-ms="560" :delay-ms="110">
          <div class="page-stack">
            <GraphEvidenceDrawer v-model="evidenceOpen" :node="selectedNode?.name || ''" title="掌握图谱证据" empty-text="掌握图谱只使用当前账户的 MySQL 学习记录和课程先修配置；本视图不伪造 NebulaGraph 证据。" />
            <p class="mastery-retention-rule" data-testid="mastery-retention-rule"><Clock3 :size="14" aria-hidden="true" /><span>{{ RETENTION_RULE_SUMMARY }}</span></p>
            <div v-squash-track="{ itemSelector: '.mastery-filter-chip', variant: 'accent-soft-bordered' }" v-floating-dock="{ itemSelector: '.mastery-filter-chip', variant: 'pill' }" class="mastery-filter-bar" role="tablist" aria-label="知识点状态筛选">
              <button v-for="tab in [{ id: 'ALL', label: '全部节点' }, { id: 'WEAK', label: '薄弱待巩固' }, { id: 'DUE', label: '遗忘预警/待复习' }, { id: 'BLOCKED', label: '先修阻塞' }, { id: 'MASTERED', label: '已掌握' }]" :key="tab.id" type="button" role="tab" class="mastery-filter-chip" :class="{ active: statusFilter === tab.id }" :aria-selected="statusFilter === tab.id" :data-testid="`mastery-filter-${tab.id}`" @click="statusFilter = tab.id as any"><span class="dock-label">{{ tab.label }}</span></button>
            </div>
            <div v-if="!filteredNodes.length" class="empty-state"><strong>当前筛选条件下暂无知识点</strong><button class="text-button" @click="statusFilter = 'ALL'">查看全部节点</button></div>
            <template v-else>
              <section ref="masteryListRef" class="mastery-node-list" :class="{ 'is-chart-in-view': masteryListInView }">
                <article v-for="(node, mIdx) in displayedNodes" :key="node.id" role="button" tabindex="0" class="mastery-node" :class="[statusClass(node.status), { selected: selectedNodeId === node.id }]" @click="selectedNodeId = node.id; evidenceOpen = true" @keydown.enter.prevent="selectedNodeId = node.id; evidenceOpen = true" @keydown.space.prevent="selectedNodeId = node.id; evidenceOpen = true">
                  <div class="mastery-node-main">
                    <div class="mastery-node-top">
                      <span class="eyebrow">{{ node.graphEntity }}</span>
                      <div class="mastery-node-badges">
                        <span
                          v-if="retentionAlertLabel(node)"
                          class="retention-alert-badge"
                          :class="'urgency-' + normalizeReviewUrgency(node).toLowerCase()"
                          :data-testid="`mastery-retention-alert-${node.id}`"
                        >
                          <Clock3 :size="12" aria-hidden="true" />
                          {{ retentionAlertLabel(node) }}
                        </span>
                        <strong>{{ statusLabel(node.status) }}</strong>
                      </div>
                    </div>
                    <h2>{{ node.name }}</h2>
                    <div class="mastery-progress" :aria-label="`${node.name} 当前保持度 ${effectiveMasteryPercent(node)}%，历史峰值 ${peakMasteryPercent(node)}%`">
                      <span class="mastery-progress-peak" :style="{ width: peakMasteryPercent(node) + '%', '--bar-delay': `${Math.min(mIdx * 45, 270)}ms` }"></span>
                      <i :style="{ width: effectiveMasteryPercent(node) + '%', '--bar-delay': `${Math.min(mIdx * 45, 270)}ms` }"></i>
                    </div>
                    <div class="mastery-meta">
                      <span>当前保持度 <AnimatedNumber :value="effectiveMasteryPercent(node)" :ready="!loading" :in-view="masteryListInView" suffix="%" /></span>
                      <span>历史峰值 <AnimatedNumber :value="peakMasteryPercent(node)" :ready="!loading" :in-view="masteryListInView" suffix="%" /></span>
                      <span>{{ node.correctCount }} / {{ node.attemptCount }} 次答对</span>
                      <span v-if="typeof node.feynmanScore === 'number'" :data-testid="`mastery-feynman-${node.id}`">费曼复述 <AnimatedNumber :value="Math.round(node.feynmanScore)" :ready="!loading" :in-view="masteryListInView" suffix="%" /></span>
                      <span v-if="node.dueReviewCount">待复习 {{ node.dueReviewCount }}</span>
                    </div>
                    <LearningContextActions compact :context="{ courseId: node.courseId, knowledgePointId: node.id, entity: node.graphEntity }" />
                  </div>
                  <div class="mastery-actions">
                    <button class="text-button" :data-testid="`mastery-study-${node.id}`" @click.stop="study(node)">课程阅读<ArrowRight :size="13" /></button>
                    <button class="text-button" :data-testid="`mastery-practice-${node.id}`" @click.stop="practice(node)">专项练习<ArrowRight :size="13" /></button>
                    <button v-if="node.status !== 'MASTERED'" type="button" class="text-button" :data-testid="`mastery-faded-${node.id}`" @click.stop="openFadedExample(node)">渐隐样例练<ArrowRight :size="13" /></button>
                    <button v-if="retentionAlertLabel(node) || node.dueReviewCount > 0" class="text-button mastery-review-btn" :data-testid="`mastery-review-${node.id}`" @click.stop="review()">间隔复习<ArrowRight :size="13" /></button>
                  </div>
                </article>
              </section>
              <FadedWorkedExampleModal :open="fadedOpen" :topic="fadedTopic" @close="fadedOpen = false" />

              <nav
                v-if="totalPages > 1"
                class="mastery-pagination no-print"
                data-testid="mastery-pagination"
                aria-label="掌握知识点列表分页"
              >
                <div class="mastery-page-controls">
                  <button
                    type="button"
                    class="button button-outline button-small"
                    :disabled="currentPage <= 1"
                    data-testid="mastery-page-prev"
                    @click="goToPage(currentPage - 1)"
                  >
                    <ChevronLeft :size="14" />上一页
                  </button>
                  <div
                    v-squash-track="{ itemSelector: '.mastery-page-num', variant: 'accent-soft-bordered' }"
                    class="mastery-page-numbers"
                  >
                    <template v-for="item in visiblePageItems" :key="item.key">
                      <button
                        v-if="item.page !== null"
                        type="button"
                        class="mastery-page-num"
                        :class="{ active: item.page === currentPage }"
                        :aria-current="item.page === currentPage ? 'page' : undefined"
                        :data-testid="`mastery-page-btn-${item.page}`"
                        @click="goToPage(item.page)"
                      >
                        {{ item.label }}
                      </button>
                      <span v-else class="mastery-page-ellipsis" aria-hidden="true">{{ item.label }}</span>
                    </template>
                  </div>
                  <button
                    type="button"
                    class="button button-outline button-small"
                    :disabled="currentPage >= totalPages"
                    data-testid="mastery-page-next"
                    @click="goToPage(currentPage + 1)"
                  >
                    下一页<ChevronRight :size="14" />
                  </button>
                </div>

                <div class="mastery-pagination-meta">
                  <span class="mastery-pagination-status">
                    第 {{ currentPage }} / {{ totalPages }} 页 · 共 {{ filteredNodes.length }} 个知识点
                  </span>
                  <label class="mastery-page-size-picker">
                    <select
                      v-model.number="pageSize"
                      aria-label="每页显示知识点数"
                      data-testid="mastery-page-size"
                    >
                      <option :value="6">6 条/页</option>
                      <option :value="10">10 条/页</option>
                      <option :value="20">20 条/页</option>
                    </select>
                  </label>
                </div>
              </nav>
            </template>
          </div>
        </BlurReveal>
      </div>
    </SkeletonCrossfade>
  </div>
</template>

<style scoped>
.mastery-head-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.mastery-controls,.mastery-node-list{border-radius:var(--radius-md)}
.mastery-controls{gap:12px}
.mastery-controls label,.mastery-legend span{display:flex;align-items:center;gap:8px;color:var(--text-muted)}
.mastery-controls select{min-height:var(--control-height-small)}
.mastery-summary{margin-left:auto;color:var(--text-muted);font-size:13px;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.mastery-canvas{width:100%;height:100%;min-height:390px}
.mastery-legend{display:flex;align-items:center;flex-wrap:wrap;gap:8px 16px;font-size:12px}
.mastery-legend-title{color:var(--text);font-size:12px;font-weight:650}
.legend-dot{width:8px;height:8px;border-radius:50%;background:var(--accent)}
.legend-mastered{background:var(--accent)}.legend-in-progress{background:var(--warning)}.legend-blocked{background:var(--danger)}
.mastery-node-list{background:var(--surface);border:1px solid var(--border-default);overflow:hidden}
.mastery-node{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:16px;align-items:center;padding:16px;border-top:1px solid var(--border-soft);font-variant-numeric:tabular-nums;cursor:pointer}
.mastery-node:first-child{border-top:0}
.mastery-node:hover{background:var(--surface-soft)}
.mastery-node.selected{background:var(--accent-soft);box-shadow:inset 3px 0 var(--accent)}
.mastery-node-top,.mastery-node-badges,.mastery-meta,.mastery-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px}
.mastery-node-top{justify-content:space-between}
.mastery-node-badges{gap:6px}
.mastery-node-top .eyebrow{margin:0}
.mastery-node-top strong{padding:3px 8px;color:var(--warning);background:var(--warning-soft);border-radius:var(--radius-pill);font-size:12px}
.mastery-mastered .mastery-node-top strong{color:var(--accent-strong);background:var(--accent-soft)}
.mastery-blocked .mastery-node-top strong{color:var(--danger);background:var(--danger-soft)}
.retention-alert-badge{display:inline-flex;align-items:center;gap:4px;padding:3px 8px;border-radius:var(--radius-pill);font-size:12px;font-weight:600}
.retention-alert-badge.urgency-fading{color:var(--warning-strong);background:var(--warning-soft)}
.retention-alert-badge.urgency-due{color:var(--danger);background:var(--danger-soft)}
.mastery-retention-rule{display:flex;align-items:flex-start;gap:8px;margin:0;padding:12px 16px;color:var(--text-muted);background:var(--surface-tint);border-radius:var(--radius-sm);font-size:13px;line-height:1.55;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.mastery-retention-rule svg{flex:none;margin-top:2px;color:var(--accent-strong)}
.mastery-node h2{margin:4px 0 8px;font-size:16px;overflow-wrap:anywhere}
.mastery-progress{position:relative;height:6px;overflow:hidden;background:var(--surface-tint);border-radius:var(--radius-pill)}
.mastery-progress-peak{position:absolute;inset:0 auto 0 0;height:100%;background:color-mix(in srgb,var(--accent) 26%,transparent);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo) var(--bar-delay,0ms),width 520ms var(--ease-out-expo)}
.mastery-progress i{position:relative;z-index:1;display:block;height:100%;background:var(--accent);border-radius:inherit;transform:scaleX(0);transform-origin:left center;transition:transform 800ms var(--ease-out-expo) var(--bar-delay,0ms),width 520ms var(--ease-out-expo)}
.is-chart-in-view .mastery-progress-peak,.is-chart-in-view .mastery-progress i{transform:scaleX(1)}
.mastery-meta{margin-top:8px;color:var(--text-muted);font-size:12px}
.mastery-review-btn{color:var(--warning-strong)}
.mastery-pagination{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px 16px;padding:10px 14px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);font-variant-numeric:tabular-nums}
.mastery-page-controls,.mastery-page-numbers,.mastery-pagination-meta,.mastery-page-size-picker{display:inline-flex;align-items:center;flex-wrap:wrap;gap:6px}
.mastery-page-num{min-width:32px;min-height:32px;padding:0 8px;border:1px solid var(--border-default);border-radius:var(--radius-xs);background:var(--surface);color:var(--text-muted);font-size:13px;font-weight:600;font-variant-numeric:tabular-nums;cursor:pointer;transition:border-color var(--motion-fast),color var(--motion-fast),background-color var(--motion-fast)}
.mastery-page-num:hover:not(.active){border-color:var(--border-strong);color:var(--text);background:var(--surface-soft)}
.mastery-page-num.active{color:var(--dock-selected-text);background:var(--dock-selected-bg);border-color:var(--dock-selected-border)}
.mastery-page-ellipsis{padding:0 4px;color:var(--text-subtle);font-size:13px}
.mastery-pagination-meta{gap:12px;margin-left:auto}
.mastery-pagination-status{color:var(--text-muted);font-size:13px}
.mastery-page-size-picker select{min-height:32px;padding:0 26px 0 10px;font-size:13px}
.mastery-filter-bar{display:flex;flex-wrap:nowrap;gap:8px;padding:12px 6px 8px;margin:-12px -6px 0;overflow-x:auto;scrollbar-width:none;font-variant-numeric:tabular-nums}
.mastery-filter-chip{min-height:30px;padding:4px 12px;color:var(--text-muted);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-pill);font-size:12px;font-weight:600;cursor:pointer}
.mastery-filter-chip.active{color:var(--dock-selected-text);background:var(--dock-selected-bg);border-color:var(--dock-selected-border)}
.mastery-view-switch{display:inline-flex;gap:4px;padding:3px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-sm)}
.mastery-view-btn{display:inline-flex;align-items:center;gap:5px;min-height:28px;padding:4px 12px;border:0;border-radius:var(--radius-xs);background:transparent;color:var(--text-muted);font-size:12px;font-weight:600;cursor:pointer}
.mastery-view-btn.active{color:var(--accent-strong);background:var(--accent-soft)}
.roadmap-board{display:grid;gap:16px;min-width:0;font-variant-numeric:tabular-nums}
.roadmap-stage{display:grid;grid-template-columns:210px minmax(0,1fr);gap:16px;min-width:0;padding:16px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-xs)}
.roadmap-stage-rail{display:flex;flex-direction:column;align-items:flex-start;gap:4px;min-width:0;padding-right:12px;border-right:1px solid var(--border-soft)}
.roadmap-stage-rail h3{margin:2px 0 0;font-size:14px;color:var(--text)}
.roadmap-stage-rail small{color:var(--text-subtle);font-size:12px}
.roadmap-stage-badge{width:24px;height:24px;display:grid;place-items:center;border-radius:50%;background:var(--accent-soft);color:var(--accent-strong);font-size:12px;font-weight:700}
.roadmap-stage-cards{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(240px,100%),1fr));gap:12px;min-width:0}
.roadmap-board .mastery-progress-peak,.roadmap-board .mastery-progress i{transform:scaleX(1)}
.roadmap-card{--flip-padding:14px;--flip-surface:var(--surface-soft);--flip-back-surface:var(--surface);--flip-border:var(--border-soft);--flip-radius:var(--radius-sm);--flip-shadow:none}
.roadmap-card.selected{--flip-border:var(--border-focus);--flip-surface:var(--accent-soft)}
.roadmap-card-face-body{flex:1;display:flex;flex-direction:column;gap:8px;min-width:0}
.roadmap-card-head{display:flex;align-items:center;justify-content:space-between;gap:8px;min-width:0}
.roadmap-card-head strong{font-size:14px;color:var(--text);overflow-wrap:anywhere}
.roadmap-status-pill{padding:2px 8px;border-radius:var(--radius-pill);font-size:12px;font-weight:600;background:var(--warning-soft);color:var(--warning);white-space:nowrap}
.roadmap-card.mastery-mastered .roadmap-status-pill{color:var(--accent-strong);background:var(--accent-soft)}
.roadmap-card.mastery-blocked .roadmap-status-pill{color:var(--danger);background:var(--danger-soft)}
.roadmap-card-meta,.roadmap-prereq-line{margin:0;color:var(--text-muted);font-size:12px;line-height:1.45;overflow-wrap:anywhere}
.roadmap-alert-row{margin:0}
.roadmap-flip-hint{margin-top:auto;font-size:12px;color:var(--text-subtle);font-weight:500}
.roadmap-back-head{display:flex;align-items:flex-start;justify-content:space-between;gap:8px;min-width:0}
.roadmap-back-head>div{display:grid;gap:2px;min-width:0}
.roadmap-entity-label{font-size:12px;color:var(--accent-strong);font-weight:600;overflow-wrap:anywhere}
.roadmap-back-head strong{font-size:14px;color:var(--text);overflow-wrap:anywhere}
.roadmap-back-close{flex-shrink:0;min-height:28px;font-size:12px}
.roadmap-card-actions{margin-top:auto;display:flex;flex-wrap:wrap;gap:6px 10px;padding-top:6px;border-top:1px solid var(--border-soft)}
.roadmap-card-actions .text-button{min-height:32px}
@media(max-width:700px){.mastery-summary{width:100%;margin-left:0}.mastery-node{grid-template-columns:minmax(0,1fr)}.mastery-canvas{min-height:320px}.roadmap-stage{grid-template-columns:1fr}.roadmap-stage-rail{padding-right:0;padding-bottom:12px;border-right:0;border-bottom:1px solid var(--border-soft)}.mastery-pagination{justify-content:center}.mastery-pagination-meta{margin-left:0;justify-content:center}}
@media(max-width:620px){.mastery-node,.roadmap-stage{padding:var(--card-padding)}.roadmap-card{--flip-padding:14px}}
@media print{.mastery-pagination{display:none}}
@media(prefers-reduced-motion:reduce){.mastery-progress-peak,.mastery-progress i{transform:none;transition:none}}
</style>
