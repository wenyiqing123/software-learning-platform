import type { GraphEdge, GraphNode, GraphResponse, MasteryMapEdge, MasteryMapNode, SpacedReviewCard } from '../api/types'
import { effectiveMasteryPercent, peakMasteryPercent, retentionAlertLabel } from './masteryRetention'

export function mergeGraphResponses(base: GraphResponse, incoming: GraphResponse): GraphResponse {
  const nodeMap = new Map<string, GraphNode>()
  for (const n of base.nodes || []) {
    if (n?.id) nodeMap.set(n.id, n)
  }
  for (const n of incoming.nodes || []) {
    if (n?.id && !nodeMap.has(n.id)) nodeMap.set(n.id, n)
  }

  const edgeMap = new Map<string, GraphEdge>()
  for (const e of [...(base.edges || []), ...(incoming.edges || [])]) {
    if (!e?.source || !e?.target) continue
    const key = `${e.source}::${e.label || ''}::${e.target}`
    if (!edgeMap.has(key)) edgeMap.set(key, e)
  }

  const evidenceMap = new Map<string, unknown>()
  for (const ev of [...(base.evidence || []), ...(incoming.evidence || [])]) {
    if (!ev || typeof ev !== 'object') continue
    const obj = ev as Record<string, unknown>
    const key = `${String(obj.subject || '')}::${String(obj.predicate || '')}::${String(obj.object || '')}`
    const existing = evidenceMap.get(key) as Record<string, unknown> | undefined
    if (!existing || (!existing.provenance && obj.provenance)) {
      evidenceMap.set(key, ev)
    }
  }

  return {
    available: Boolean(base.available || incoming.available),
    nodes: Array.from(nodeMap.values()),
    edges: Array.from(edgeMap.values()),
    evidence: Array.from(evidenceMap.values()),
  }
}

export function computeNodeDegrees(nodes: ReadonlyArray<GraphNode>, edges: ReadonlyArray<GraphEdge>): Map<string, number> {
  const degrees = new Map<string, number>()
  for (const n of nodes) degrees.set(n.id, 0)
  for (const e of edges) {
    degrees.set(e.source, (degrees.get(e.source) || 0) + 1)
    degrees.set(e.target, (degrees.get(e.target) || 0) + 1)
  }
  return degrees
}

export interface BridgePathStep {
  from: string
  relation: string
  to: string
}

export interface BridgePathResult {
  found: boolean
  nodeIds: string[]
  steps: BridgePathStep[]
  efIdfScore?: number
  candidatePathCount?: number
}

const MAX_SHORTEST_BRIDGE_PATHS = 32

/**
 * 基于 BEKO 4.2.1 节 EF-IDF 思想的确定性最短桥梁路径优选：
 * 先通过 BFS 定位起止概念的最短跳数，再枚举最多 32 条等长无环最短路径，
 * 以节点逆度数信息量 IDF(e) = ln((|V| + 1) / (deg(e) + 1)) + 1 抑制高度数泛化枢纽噪声，
 * 结合边证据分择优返回信息密度最高的桥梁路径。
 */
export function findEntityBridgePath(
  edges: ReadonlyArray<GraphEdge>,
  sourceEntity: string,
  targetEntity: string,
): BridgePathResult {
  const start = sourceEntity.trim()
  const goal = targetEntity.trim()
  if (!start || !goal) return { found: false, nodeIds: [], steps: [] }
  if (start === goal) return { found: true, nodeIds: [start], steps: [], candidatePathCount: 1 }

  const adj = new Map<string, Array<{ neighbor: string; relation: string; score: number }>>()
  const degreeMap = new Map<string, number>()
  const pushAdj = (u: string, v: string, relation: string, score: number) => {
    const list = adj.get(u) || []
    list.push({ neighbor: v, relation, score })
    adj.set(u, list)
  }
  for (const e of edges) {
    if (!e.source || !e.target) continue
    const numericScore = typeof e.score === 'number' && Number.isFinite(e.score) ? e.score : 0
    pushAdj(e.source, e.target, `${e.label} →`, numericScore)
    pushAdj(e.target, e.source, `← ${e.label}`, numericScore)
    degreeMap.set(e.source, (degreeMap.get(e.source) || 0) + 1)
    degreeMap.set(e.target, (degreeMap.get(e.target) || 0) + 1)
  }

  if (!adj.has(start) || !adj.has(goal)) {
    return { found: false, nodeIds: [], steps: [] }
  }

  // 第一步：BFS 求最短距离与前驱边集合
  const dist = new Map<string, number>([[start, 0]])
  const parents = new Map<string, Array<{ prev: string; relation: string; score: number }>>()
  const queue: string[] = [start]

  while (queue.length > 0) {
    const cur = queue.shift()!
    const curDist = dist.get(cur)!
    const goalDist = dist.get(goal)
    if (goalDist !== undefined && curDist >= goalDist) continue

    for (const edge of adj.get(cur) || []) {
      const nextDist = curDist + 1
      const known = dist.get(edge.neighbor)
      if (known === undefined) {
        dist.set(edge.neighbor, nextDist)
        parents.set(edge.neighbor, [{ prev: cur, relation: edge.relation, score: edge.score }])
        queue.push(edge.neighbor)
      } else if (known === nextDist) {
        const list = parents.get(edge.neighbor) || []
        const exists = list.some(p => p.prev === cur && p.relation === edge.relation)
        if (!exists) {
          list.push({ prev: cur, relation: edge.relation, score: edge.score })
          parents.set(edge.neighbor, list)
        }
      }
    }
  }

  if (!dist.has(goal)) {
    return { found: false, nodeIds: [], steps: [] }
  }

  // 第二步：有界回溯收集所有等长最短无环路径（上限 MAX_SHORTEST_BRIDGE_PATHS）
  interface CandidatePath {
    nodeIds: string[]
    steps: BridgePathStep[]
    edgeScoreSum: number
  }
  const candidates: CandidatePath[] = []

  const backtrack = (node: string, revNodes: string[], revSteps: BridgePathStep[], scoreSum: number) => {
    if (candidates.length >= MAX_SHORTEST_BRIDGE_PATHS) return
    if (node === start) {
      candidates.push({
        nodeIds: [...revNodes].reverse(),
        steps: [...revSteps].reverse(),
        edgeScoreSum: scoreSum,
      })
      return
    }
    for (const edge of parents.get(node) || []) {
      if (revNodes.includes(edge.prev)) continue
      revNodes.push(edge.prev)
      revSteps.push({ from: edge.prev, relation: edge.relation, to: node })
      backtrack(edge.prev, revNodes, revSteps, scoreSum + edge.score)
      revNodes.pop()
      revSteps.pop()
      if (candidates.length >= MAX_SHORTEST_BRIDGE_PATHS) return
    }
  }
  backtrack(goal, [goal], [], 0)

  if (!candidates.length) {
    return { found: false, nodeIds: [], steps: [] }
  }

  // 第三步：按 BEKO EF-IDF 实体信息量公式对等长候选路径确定性排序，并对泛化中间枢纽降权
  const totalNodes = Math.max(1, degreeMap.size)
  const scorePath = (cand: CandidatePath): number => {
    const idfSum = cand.nodeIds.reduce((sum, id, index) => {
      const deg = degreeMap.get(id) || 1
      const baseIdf = Math.log((totalNodes + 1) / (deg + 1)) + 1
      const isIntermediateHub = index > 0
        && index < cand.nodeIds.length - 1
        && GENERIC_HUB_ENTITIES.has(normalizeGenericHubKey(id))
      return sum + (isIntermediateHub ? baseIdf * 0.45 : baseIdf)
    }, 0)
    const meanEfIdf = idfSum / Math.max(1, cand.nodeIds.length)
    const meanEdgeScore = cand.steps.length ? cand.edgeScoreSum / cand.steps.length : 0
    return meanEfIdf + 0.1 * meanEdgeScore
  }

  let best = candidates[0]
  let bestScore = scorePath(best)
  for (let i = 1; i < candidates.length; i++) {
    const s = scorePath(candidates[i])
    if (s > bestScore + 1e-9) {
      best = candidates[i]
      bestScore = s
    }
  }

  return {
    found: true,
    nodeIds: best.nodeIds,
    steps: best.steps,
    efIdfScore: Number(bestScore.toFixed(3)),
    candidatePathCount: candidates.length,
  }
}

function normalizeGenericHubKey(value: string): string {
  return value.trim().toLowerCase().replace(/\s+/g, '')
}

const GENERIC_HUB_ENTITIES = new Set(
  [
    // Space 2 既有目录容器
    '软件工程课程', '第一篇', '第二篇', '第三篇', '第四篇',
    // Space 3 九大学科 BEKO EF-IDF 44 个通用枢纽实体
    '软件测试', '自动化测试', '软件需求说明书',
    'ddl（表操作）', 'mysql',
    'tomcat', 'http协议', 'http响应格式',
    'javascript', 'vue',
    'r语言', 'anaconda',
    'find命令', 'command模式', 'linux操作系统', 'shell', 'vi', 'grep命令',
    'cp命令', 'ls命令', 'sed', 'touch命令', 'iconv命令', 'tar命令',
    '命令行执行过程', '根目录', '正则表达式',
    '分组交换', '计算机网络', 'tcp/ip体系结构',
    'chain', 'langchain', 'model', 'runnablewithmessagehistory', 'fewshotprompttemplate',
    'rag', 'langchain组件', 'stroutputparser', 'conversation_chain', 'chattongyi',
    'jsonloader', 'messages列表', 'aimessage',
    'o(1)',
  ].map(normalizeGenericHubKey),
)

/**
 * 为 2 跳子图扩展挑选高信息度邻居节点：
 * 结合与中心节点邻边的最高证据分及邻居在当前子图中的逆度数特异性排序，
 * 避免盲目截断前 3 个顺序节点或优先展开泛化目录大节点。
 */
export function selectSpecificNeighborsForExpansion(
  centerId: string,
  nodes: ReadonlyArray<GraphNode>,
  edges: ReadonlyArray<GraphEdge>,
  limit = 3,
): GraphNode[] {
  const normalizedCenter = centerId.trim()
  const candidates = nodes.filter(n => n?.id && n.id !== normalizedCenter)
  if (candidates.length <= limit) return candidates

  const degrees = computeNodeDegrees(nodes, edges)
  const totalNodes = Math.max(1, nodes.length)
  const maxIncidentScore = new Map<string, number>()

  for (const e of edges) {
    const s = typeof e.score === 'number' && Number.isFinite(e.score) ? e.score : 0
    if (e.source === normalizedCenter && e.target !== normalizedCenter) {
      maxIncidentScore.set(e.target, Math.max(maxIncidentScore.get(e.target) || 0, s))
    } else if (e.target === normalizedCenter && e.source !== normalizedCenter) {
      maxIncidentScore.set(e.source, Math.max(maxIncidentScore.get(e.source) || 0, s))
    }
  }

  return candidates
    .map((node, index) => {
      const deg = degrees.get(node.id) || 1
      const rawIdf = Math.log((totalNodes + 1) / (deg + 1)) + 1
      const idf = GENERIC_HUB_ENTITIES.has(normalizeGenericHubKey(node.id)) ? rawIdf * 0.45 : rawIdf
      const edgeScore = maxIncidentScore.get(node.id) || 0
      return { node, index, rank: edgeScore + 0.2 * idf }
    })
    .sort((a, b) => (b.rank - a.rank) || (a.index - b.index))
    .slice(0, limit)
    .map(item => item.node)
}

export interface RoadmapStage {
  stageIndex: number
  title: string
  nodes: MasteryMapNode[]
}

export function buildPrerequisiteRoadmapStages(
  nodes: ReadonlyArray<MasteryMapNode>,
  edges: ReadonlyArray<MasteryMapEdge>,
): RoadmapStage[] {
  if (!nodes.length) return []

  const nodeById = new Map<number, MasteryMapNode>()
  const indegree = new Map<number, number>()
  const outgoing = new Map<number, number[]>()

  for (const n of nodes) {
    nodeById.set(n.id, n)
    indegree.set(n.id, 0)
    outgoing.set(n.id, [])
  }

  const seenEdge = new Set<string>()
  const addLink = (fromId: number, toId: number) => {
    if (fromId === toId || !nodeById.has(fromId) || !nodeById.has(toId)) return
    const key = `${fromId}->${toId}`
    if (seenEdge.has(key)) return
    seenEdge.add(key)
    outgoing.get(fromId)!.push(toId)
    indegree.set(toId, (indegree.get(toId) || 0) + 1)
  }

  for (const n of nodes) {
    for (const preId of n.prerequisiteIds || []) {
      addLink(preId, n.id)
    }
  }
  for (const e of edges) {
    addLink(e.source, e.target)
  }

  const remaining = new Set(nodes.map((n) => n.id))
  const stages: RoadmapStage[] = []

  while (remaining.size > 0) {
    let layerIds = Array.from(remaining).filter((id) => (indegree.get(id) || 0) === 0)
    if (!layerIds.length) {
      // 有环或异常先修时安全收拢全部剩余节点，防止死循环
      layerIds = Array.from(remaining)
    }
    const layerNodes = layerIds
      .map((id) => nodeById.get(id)!)
      .sort((a, b) => (a.chapterId ?? 0) - (b.chapterId ?? 0) || a.id - b.id)

    const idx = stages.length + 1
    stages.push({
      stageIndex: idx,
      title: idx === 1 ? `第 ${idx} 阶段 · 基础起点` : `第 ${idx} 阶段 · 进阶路径`,
      nodes: layerNodes,
    })

    for (const id of layerIds) {
      remaining.delete(id)
      for (const nextId of outgoing.get(id) || []) {
        if (remaining.has(nextId)) {
          indegree.set(nextId, Math.max(0, (indegree.get(nextId) || 0) - 1))
        }
      }
    }
  }

  return stages
}

export interface RoadmapStageProgressStats {
  totalCount: number
  masteredCount: number
  inProgressCount: number
  blockedCount: number
  upNextCount: number
  alertCount: number
  masteredPercent: number
  inProgressPercent: number
  avgEffectiveMastery: number
  avgPeakMastery: number
  state: 'completed' | 'active' | 'pending'
}

export function computeRoadmapStageStats(stage: RoadmapStage): RoadmapStageProgressStats {
  const nodes = stage.nodes || []
  const totalCount = nodes.length
  let masteredCount = 0
  let inProgressCount = 0
  let blockedCount = 0
  let upNextCount = 0
  let alertCount = 0
  let effectiveSum = 0
  let peakSum = 0

  for (const node of nodes) {
    if (node.status === 'MASTERED') masteredCount += 1
    else if (node.status === 'IN_PROGRESS') inProgressCount += 1
    else if (node.status === 'BLOCKED') blockedCount += 1
    else upNextCount += 1

    if (Boolean(retentionAlertLabel(node)) || node.dueReviewCount > 0) {
      alertCount += 1
    }
    effectiveSum += effectiveMasteryPercent(node)
    peakSum += peakMasteryPercent(node)
  }

  const masteredPercent = totalCount ? Math.round((masteredCount / totalCount) * 100) : 0
  const rawInProgress = totalCount ? Math.round((inProgressCount / totalCount) * 100) : 0
  const inProgressPercent = Math.min(100 - masteredPercent, rawInProgress)
  const avgEffectiveMastery = totalCount ? Math.round(effectiveSum / totalCount) : 0
  const avgPeakMastery = totalCount ? Math.round(peakSum / totalCount) : 0

  let state: RoadmapStageProgressStats['state'] = 'pending'
  if (totalCount > 0 && masteredCount === totalCount) {
    state = 'completed'
  } else if (masteredCount > 0 || inProgressCount > 0 || avgEffectiveMastery > 0) {
    state = 'active'
  }

  return {
    totalCount,
    masteredCount,
    inProgressCount,
    blockedCount,
    upNextCount,
    alertCount,
    masteredPercent,
    inProgressPercent,
    avgEffectiveMastery,
    avgPeakMastery,
    state,
  }
}

export interface RoadmapStageTransition {
  fromStageIndex: number
  toStageIndex: number
  fromMasteredPercent: number
  fromAvgEffectiveMastery: number
  crossEdgeCount: number
  unlockedNextCount: number
  nextTotalCount: number
  unlockedPercent: number
  status: 'complete' | 'progress' | 'locked'
  summaryLabel: string
}

export function computeRoadmapStageTransition(
  fromStage: RoadmapStage,
  toStage: RoadmapStage,
  allEdges: ReadonlyArray<MasteryMapEdge>,
): RoadmapStageTransition {
  const fromStats = computeRoadmapStageStats(fromStage)
  const fromIds = new Set(fromStage.nodes.map((n) => n.id))
  const toIds = new Set(toStage.nodes.map((n) => n.id))

  const seenCrossEdges = new Set<string>()
  const addCross = (sourceId: number, targetId: number) => {
    if (!fromIds.has(sourceId) || !toIds.has(targetId)) return
    seenCrossEdges.add(`${sourceId}->${targetId}`)
  }

  for (const node of toStage.nodes) {
    for (const preId of node.prerequisiteIds || []) {
      addCross(preId, node.id)
    }
  }
  for (const edge of allEdges) {
    addCross(edge.source, edge.target)
  }

  const crossEdgeCount = seenCrossEdges.size
  const nextTotalCount = toStage.nodes.length
  const unlockedNextCount = toStage.nodes.filter((n) => n.status !== 'BLOCKED').length
  const unlockedPercent = nextTotalCount ? Math.round((unlockedNextCount / nextTotalCount) * 100) : 0

  let status: RoadmapStageTransition['status'] = 'locked'
  if (fromStats.masteredPercent === 100) {
    status = 'complete'
  } else if (fromStats.masteredPercent > 0 || unlockedNextCount > 0) {
    status = 'progress'
  }

  let summaryLabel: string
  if (crossEdgeCount > 0) {
    if (nextTotalCount > 0 && unlockedNextCount === nextTotalCount) {
      summaryLabel = `跨阶先修 ${crossEdgeCount} 条 · 下一阶已全部解锁`
    } else {
      summaryLabel = `跨阶先修 ${crossEdgeCount} 条 · 下阶已解锁 ${unlockedNextCount}/${nextTotalCount}`
    }
  } else {
    summaryLabel = `第 ${fromStage.stageIndex} 阶段达成 ${fromStats.masteredPercent}% · 推进至第 ${toStage.stageIndex} 阶段`
  }

  return {
    fromStageIndex: fromStage.stageIndex,
    toStageIndex: toStage.stageIndex,
    fromMasteredPercent: fromStats.masteredPercent,
    fromAvgEffectiveMastery: fromStats.avgEffectiveMastery,
    crossEdgeCount,
    unlockedNextCount,
    nextTotalCount,
    unlockedPercent,
    status,
    summaryLabel,
  }
}

export function computeRoadmapColumns(containerWidthPx: number): 1 | 2 | 3 {
  if (!Number.isFinite(containerWidthPx) || containerWidthPx <= 0) return 3
  if (containerWidthPx >= 684) return 3
  if (containerWidthPx >= 452) return 2
  return 1
}

export interface RoadmapStagePageSlice<T> {
  items: T[]
  page: number
  totalPages: number
  startIndex: number
  endIndex: number
  pageSize: number
}

export function paginateRoadmapStageNodes<T>(
  nodes: ReadonlyArray<T>,
  page: number,
  pageSize: number,
  disablePagination = false,
): RoadmapStagePageSlice<T> {
  if (disablePagination) {
    return {
      items: Array.from(nodes),
      page: 1,
      totalPages: 1,
      startIndex: nodes.length ? 1 : 0,
      endIndex: nodes.length,
      pageSize: Math.max(1, nodes.length),
    }
  }

  const safePageSize = Math.max(1, Math.floor(pageSize))
  if (!nodes.length) {
    return {
      items: [],
      page: 1,
      totalPages: 1,
      startIndex: 0,
      endIndex: 0,
      pageSize: safePageSize,
    }
  }

  const totalPages = Math.max(1, Math.ceil(nodes.length / safePageSize))
  const safePage = Math.min(Math.max(1, Math.floor(page || 1)), totalPages)
  const startOffset = (safePage - 1) * safePageSize
  const items = nodes.slice(startOffset, startOffset + safePageSize)

  return {
    items,
    page: safePage,
    totalPages,
    startIndex: startOffset + 1,
    endIndex: startOffset + items.length,
    pageSize: safePageSize,
  }
}

export interface RatingIntervalPreview {
  rating: 0 | 1 | 2 | 3
  label: string
  correctMinutes: number
  correctText: string
  wrongText: string
}

const FIXED_INTERVAL_MINUTES: Record<0 | 1 | 2 | 3, number> = {
  0: 10,
  1: 1_440,
  2: 4_320,
  3: 10_080,
}

export function formatIntervalLabel(minutes: number): string {
  if (minutes < 60) return `${minutes} 分钟后`
  if (minutes < 1_440) return `${Math.round(minutes / 60)} 小时后`
  return `${Math.round(minutes / 1_440)} 天后`
}

export function getSpacedRatingPreviews(): RatingIntervalPreview[] {
  const labels: Record<0 | 1 | 2 | 3, string> = { 0: '忘记了', 1: '困难', 2: '一般', 3: '轻松' }
  return ([0, 1, 2, 3] as const).map((rating) => ({
    rating,
    label: labels[rating],
    correctMinutes: FIXED_INTERVAL_MINUTES[rating],
    correctText: formatIntervalLabel(FIXED_INTERVAL_MINUTES[rating]),
    wrongText: '10 分钟后',
  }))
}

export interface ForecastDayBucket {
  key: string
  label: string
  dueCount: number
}

export function buildSevenDayReviewForecast(
  dueCards: ReadonlyArray<SpacedReviewCard>,
  pausedCards: ReadonlyArray<SpacedReviewCard>,
  now = new Date(),
): { buckets: ForecastDayBucket[]; pausedCount: number } {
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()
  const dayMs = 86_400_000
  const buckets: ForecastDayBucket[] = Array.from({ length: 7 }, (_, offset) => {
    const d = new Date(startOfToday + offset * dayMs)
    const mm = String(d.getMonth() + 1).padStart(2, '0')
    const dd = String(d.getDate()).padStart(2, '0')
    return {
      key: `${d.getFullYear()}-${mm}-${dd}`,
      label: offset === 0 ? '今日/已到期' : offset === 1 ? '明天' : `${mm}/${dd}`,
      dueCount: 0,
    }
  })

  for (const card of dueCards) {
    const ts = card.dueAt ? Date.parse(card.dueAt) : NaN
    if (!Number.isFinite(ts) || ts <= startOfToday + dayMs) {
      buckets[0].dueCount += 1
      continue
    }
    const dayOffset = Math.floor((ts - startOfToday) / dayMs)
    if (dayOffset >= 1 && dayOffset < 7) {
      buckets[dayOffset].dueCount += 1
    }
  }

  return {
    buckets,
    pausedCount: pausedCards.length,
  }
}
