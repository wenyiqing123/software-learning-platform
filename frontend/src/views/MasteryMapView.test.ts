import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import MasteryMapView from './MasteryMapView.vue'

const learning = vi.hoisted(() => ({ masteryMap: vi.fn(), getConceptMapChallenge: vi.fn() }))
const http = vi.hoisted(() => ({ get: vi.fn() }))
const graphApi = vi.hoisted(() => ({ instances: [] as Array<{ render: ReturnType<typeof vi.fn>; destroy: ReturnType<typeof vi.fn>; on: ReturnType<typeof vi.fn> }> }))
vi.mock('@antv/g6', () => ({ Graph: class {
  render = vi.fn().mockResolvedValue(undefined)
  destroy = vi.fn()
  on = vi.fn()
  constructor() { graphApi.instances.push(this) }
} }))
vi.mock('../api/client', () => ({ learningApi: learning, api: http }))

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/mastery-map', component: MasteryMapView },
    { path: '/courses', component: { template: '<div />' } },
    { path: '/practice', component: { template: '<div />' } },
    { path: '/review', component: { template: '<div />' } },
    { path: '/knowledge', component: { template: '<div />' } },
    { path: '/tutor', component: { template: '<div />' } },
  ] })
  await router.push('/mastery-map')
  await router.isReady()
  return { wrapper: mount(MasteryMapView, { global: { plugins: [router] } }), router }
}

beforeEach(() => {
  vi.resetAllMocks()
  graphApi.instances = []
  http.get.mockResolvedValue({ data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] })
  learning.masteryMap.mockResolvedValue({ courseId: 1, courseName: '软件工程', nodes: [
    { id: 1, courseId: 1, chapterId: 1, name: '需求分析', graphEntity: '需求分析', mastery: 80, attemptCount: 5, correctCount: 4, dueReviewCount: 0, status: 'MASTERED', prerequisiteIds: [] },
    { id: 2, courseId: 1, chapterId: 1, name: '数据流图', graphEntity: '数据流图DFD', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 2, status: 'BLOCKED', prerequisiteIds: [1] },
  ], edges: [{ source: 1, target: 2, relation: '先修' }] })
})

describe('personal mastery map', () => {
  it('shows status, due review evidence and study links', async () => {
    const { wrapper, router } = await mountPage()
    await flushPromises()
    expect(learning.masteryMap).toHaveBeenCalledWith(undefined)
    expect(graphApi.instances).toHaveLength(1)
    expect(graphApi.instances[0].render).toHaveBeenCalledOnce()
    expect(wrapper.find('[data-testid="mastery-export-png"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('需求分析')
    expect(wrapper.text()).toContain('掌握程度')
    expect(wrapper.text()).toContain('已掌握')
    expect(wrapper.text()).toContain('被先修知识点阻塞')
    expect(wrapper.text()).toContain('待复习 2')
    await wrapper.get('button[aria-label="全屏图谱"]').trigger('click')
    expect(wrapper.find('.visualization-viewport.is-fullscreen').exists()).toBe(true)
    await wrapper.get('button[aria-label="退出全屏"]').trigger('click')
    expect(wrapper.find('.visualization-viewport.is-fullscreen').exists()).toBe(false)
    await wrapper.get('.mastery-node').trigger('click')
    expect(wrapper.get('.evidence-drawer').text()).toContain('当前节点：需求分析')
    expect(wrapper.find('.evidence-triple-card').exists()).toBe(false)
    await wrapper.get('[data-testid="mastery-practice-2"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/practice?knowledgePointId=2')
    wrapper.unmount()
  })

  it('displays dual-value retention, forgetting alerts, and spaced-review shortcut', async () => {
    learning.masteryMap.mockResolvedValueOnce({
      courseId: 1,
      courseName: '软件工程',
      nodes: [
        {
          id: 1,
          courseId: 1,
          chapterId: 1,
          name: '需求分析',
          graphEntity: '需求分析',
          mastery: 80,
          peakMastery: 85,
          effectiveMastery: 40,
          daysSinceLastPractice: 14,
          reviewUrgency: 'DUE',
          attemptCount: 5,
          correctCount: 4,
          dueReviewCount: 1,
          status: 'MASTERED',
          prerequisiteIds: [],
        },
      ],
      edges: [],
    })
    const { wrapper, router } = await mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="mastery-retention-rule"]').text()).toContain('半衰期 14 天')
    expect(wrapper.text()).toContain('当前保持度 40%')
    expect(wrapper.text()).toContain('历史峰值 85%')
    expect(wrapper.get('[data-testid="mastery-retention-alert-1"]').text()).toContain('遗忘预警 · 已隔 14 天')

    await wrapper.get('[data-testid="mastery-review-1"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/review')
    wrapper.unmount()
  })

  it('filters visible mastery nodes by status chip', async () => {
    const { wrapper } = await mountPage()
    await flushPromises()
    expect(wrapper.findAll('.mastery-node')).toHaveLength(2)

    await wrapper.get('[data-testid="mastery-filter-BLOCKED"]').trigger('click')
    expect(wrapper.findAll('.mastery-node')).toHaveLength(1)
    expect(wrapper.text()).toContain('数据流图')

    await wrapper.get('[data-testid="mastery-filter-ALL"]').trigger('click')
    expect(wrapper.findAll('.mastery-node')).toHaveLength(2)

    await wrapper.get('[data-testid="mastery-view-roadmap"]').trigger('click')
    const board = wrapper.get('[data-testid="mastery-roadmap-board"]')
    expect(board.text()).toContain('第 1 阶段 · 基础起点')
    expect(board.text()).toContain('第 2 阶段 · 进阶路径')
    expect(board.text()).toContain('先修: 需求分析')

    await wrapper.get('[data-testid="mastery-view-graph"]').trigger('click')
    expect(wrapper.find('[data-testid="mastery-roadmap-board"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('flips roadmap knowledge cards to show prerequisite details and action links without misfires', async () => {
    const { wrapper, router } = await mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="mastery-view-roadmap"]').trigger('click')
    const card2 = wrapper.get('[data-testid="roadmap-flip-card-2"]')
    const card2Back = wrapper.get('[data-testid="roadmap-flip-back-2"]')

    expect(card2.attributes('aria-pressed')).toBe('false')
    expect(card2Back.attributes('aria-hidden')).toBe('true')

    // 点击路线图卡片正面翻转至背面
    await card2.trigger('click')
    expect(card2.attributes('aria-pressed')).toBe('true')
    expect(card2Back.attributes('aria-hidden')).toBe('false')
    expect(card2Back.text()).toContain('先修: 需求分析')

    // 点击背面「图谱证据」按钮应打开抽屉且保持在背面
    await wrapper.get('[data-testid="roadmap-evidence-2"]').trigger('click')
    expect(card2.attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('.evidence-drawer').text()).toContain('当前节点：数据流图')

    // 点击背面「翻回」按钮恢复正面
    await wrapper.get('[data-testid="roadmap-flip-back-btn-2"]').trigger('click')
    expect(card2.attributes('aria-pressed')).toBe('false')

    // 再翻开后点击背面「专项练习」路由跳转
    await card2.trigger('click')
    await wrapper.get('[data-testid="roadmap-practice-2"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/practice?knowledgePointId=2')

    wrapper.unmount()
  })

  it('paginates the bottom mastery node list, resets on filter/page-size change, and syncs page when selecting a graph node', async () => {
    const fourteenNodes = Array.from({ length: 14 }, (_, idx) => {
      const id = idx + 1
      return {
        id,
        courseId: 1,
        chapterId: 1,
        name: `知识点-${String(id).padStart(2, '0')}`,
        graphEntity: `实体-${id}`,
        mastery: id <= 11 ? 85 : 20,
        attemptCount: 4,
        correctCount: id <= 11 ? 4 : 1,
        dueReviewCount: 0,
        status: (id <= 11 ? 'MASTERED' : 'BLOCKED') as 'MASTERED' | 'BLOCKED',
        prerequisiteIds: [],
      }
    })
    learning.masteryMap.mockResolvedValueOnce({
      courseId: 1,
      courseName: '软件测试',
      nodes: fourteenNodes,
      edges: [],
    })

    const { wrapper } = await mountPage()
    await flushPromises()

    // 默认每页 6 条，共 14 个节点分 3 页
    expect(wrapper.findAll('.mastery-node')).toHaveLength(6)
    expect(wrapper.text()).toContain('知识点-01')
    expect(wrapper.text()).toContain('知识点-06')
    expect(wrapper.text()).not.toContain('知识点-07')

    const pager = wrapper.get('[data-testid="mastery-pagination"]')
    expect(pager.text()).toContain('第 1 / 3 页')
    expect(pager.text()).toContain('共 14 个知识点')

    // 点击下一页到第 2 页（07..12）
    await wrapper.get('[data-testid="mastery-page-next"]').trigger('click')
    expect(wrapper.findAll('.mastery-node')).toHaveLength(6)
    expect(wrapper.text()).toContain('知识点-07')
    expect(wrapper.text()).toContain('知识点-12')
    expect(wrapper.text()).not.toContain('知识点-01')

    // 点击页码按钮跳到第 3 页（13..14）
    await wrapper.get('[data-testid="mastery-page-btn-3"]').trigger('click')
    expect(wrapper.findAll('.mastery-node')).toHaveLength(2)
    expect(wrapper.text()).toContain('知识点-13')
    expect(wrapper.text()).toContain('知识点-14')

    // 在上方 G6 画布点击第 2 页的节点（id=9）时，下方列表自动翻到对应页并高亮选中项
    const nodeClickCall = graphApi.instances[0].on.mock.calls.find((call) => call[0] === 'node:click')
    expect(nodeClickCall).toBeTruthy()
    nodeClickCall![1]({ target: { id: '9' } })
    await wrapper.vm.$nextTick()
    expect(wrapper.get('[data-testid="mastery-pagination"]').text()).toContain('第 2 / 3 页')
    expect(wrapper.get('.mastery-node.selected').text()).toContain('知识点-09')

    // 切换每页条数为 10 条/页 -> 自动回到第 1 页（共 2 页）
    await wrapper.get('[data-testid="mastery-page-size"]').setValue('10')
    expect(wrapper.findAll('.mastery-node')).toHaveLength(10)
    expect(wrapper.get('[data-testid="mastery-pagination"]').text()).toContain('第 1 / 2 页')

    // 切换状态筛选到「先修阻塞」（仅 3 条 <= 10 条/页）-> 自动归回第 1 页并隐藏冗余分页条
    await wrapper.get('[data-testid="mastery-filter-BLOCKED"]').trigger('click')
    expect(wrapper.findAll('.mastery-node')).toHaveLength(3)
    expect(wrapper.find('[data-testid="mastery-pagination"]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('paginates each roadmap stage by 1 or 2 rows, shows stage progress bars, and renders cross-stage arrow connectors', async () => {
    const stage1Nodes = [
      { id: 1, courseId: 1, chapterId: 1, name: 'MySQL', graphEntity: 'MySQL', mastery: 100, peakMastery: 100, effectiveMastery: 58, daysSinceLastPractice: 11, reviewUrgency: 'FADING', attemptCount: 4, correctCount: 4, dueReviewCount: 0, status: 'MASTERED' as const, prerequisiteIds: [] },
      { id: 2, courseId: 1, chapterId: 1, name: '软件测试', graphEntity: '软件测试', mastery: 50, peakMastery: 50, effectiveMastery: 25, attemptCount: 2, correctCount: 1, dueReviewCount: 0, status: 'IN_PROGRESS' as const, prerequisiteIds: [] },
      ...Array.from({ length: 7 }, (_, i) => ({
        id: i + 3,
        courseId: 1,
        chapterId: 1,
        name: `基础章节-${i + 3}`,
        graphEntity: `基础-${i + 3}`,
        mastery: 0,
        attemptCount: 0,
        correctCount: 0,
        dueReviewCount: 0,
        status: 'UP_NEXT' as const,
        prerequisiteIds: [],
      })),
    ]
    const stage2Nodes = [
      { id: 10, courseId: 1, chapterId: 2, name: 'SQL进阶', graphEntity: 'SQL', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'UP_NEXT' as const, prerequisiteIds: [1] },
      { id: 11, courseId: 1, chapterId: 2, name: '测试原则', graphEntity: '测试原则', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'BLOCKED' as const, prerequisiteIds: [2] },
      { id: 12, courseId: 1, chapterId: 2, name: 'Tomcat调优', graphEntity: 'Tomcat', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'UP_NEXT' as const, prerequisiteIds: [3] },
      { id: 13, courseId: 1, chapterId: 2, name: '接口安全', graphEntity: '接口安全', mastery: 0, attemptCount: 0, correctCount: 0, dueReviewCount: 0, status: 'BLOCKED' as const, prerequisiteIds: [4] },
    ]
    learning.masteryMap.mockResolvedValueOnce({
      courseId: 1,
      courseName: '全部启用课程',
      nodes: [...stage1Nodes, ...stage2Nodes],
      edges: [
        { source: 1, target: 10, relation: '先修' },
        { source: 2, target: 11, relation: '先修' },
        { source: 3, target: 12, relation: '先修' },
        { source: 4, target: 13, relation: '先修' },
      ],
    })

    const { wrapper } = await mountPage()
    await flushPromises()
    await wrapper.get('[data-testid="mastery-view-roadmap"]').trigger('click')

    // 左侧阶段内进度条
    const s1Progress = wrapper.get('[data-testid="roadmap-stage-progress-1"]')
    expect(s1Progress.text()).toContain('11%')
    expect(s1Progress.text()).toContain('已掌握 1/9')
    expect(s1Progress.text()).toContain('学习中 1')
    expect(s1Progress.text()).toContain('平均保持度 9%')
    expect(s1Progress.text()).toContain('1 项待巩固')

    // 阶段间竖向进度箭头连接器
    const connector = wrapper.get('[data-testid="roadmap-connector-1-2"]')
    expect(connector.text()).toContain('第 1 → 2 阶段')
    expect(connector.text()).toContain('11%')
    expect(connector.text()).toContain('跨阶先修 4 条 · 下阶已解锁 2/4')

    // 默认 2 行/页（jsdom 默认 3 列 -> 6 项/页）
    const stage1 = wrapper.get('[data-testid="roadmap-stage-1"]')
    const stage2 = wrapper.get('[data-testid="roadmap-stage-2"]')
    expect(stage1.findAll('.roadmap-card')).toHaveLength(6)
    expect(wrapper.get('[data-testid="roadmap-stage-pagination-1"]').text()).toContain('第 1 / 2 页 · 显示 1–6 / 共 9 个')
    expect(stage2.findAll('.roadmap-card')).toHaveLength(4)
    expect(wrapper.find('[data-testid="roadmap-stage-pagination-2"]').exists()).toBe(false)

    // 翻面卡片 1 后翻到第 2 页，再翻回第 1 页应自动重置翻面状态
    await wrapper.get('[data-testid="roadmap-flip-card-1"]').trigger('click')
    expect(wrapper.get('[data-testid="roadmap-flip-card-1"]').attributes('aria-pressed')).toBe('true')
    await wrapper.get('[data-testid="roadmap-stage-1-next"]').trigger('click')
    expect(wrapper.get('[data-testid="roadmap-stage-1"]').findAll('.roadmap-card')).toHaveLength(3)
    expect(wrapper.get('[data-testid="roadmap-stage-pagination-1"]').text()).toContain('第 2 / 2 页 · 显示 7–9 / 共 9 个')
    await wrapper.get('[data-testid="roadmap-stage-1-prev"]').trigger('click')
    expect(wrapper.get('[data-testid="roadmap-flip-card-1"]').attributes('aria-pressed')).toBe('false')

    // 切换为 1 行/页（3 项/页）-> 第 1 阶段分 3 页，第 2 阶段分 2 页
    await wrapper.get('[data-testid="roadmap-rows-1"]').trigger('click')
    expect(wrapper.get('[data-testid="roadmap-stage-1"]').findAll('.roadmap-card')).toHaveLength(3)
    expect(wrapper.get('[data-testid="roadmap-stage-pagination-1"]').text()).toContain('第 1 / 3 页')
    expect(wrapper.get('[data-testid="roadmap-stage-2"]').findAll('.roadmap-card')).toHaveLength(3)
    expect(wrapper.get('[data-testid="roadmap-stage-pagination-2"]').text()).toContain('第 1 / 2 页')

    // 筛选「已掌握」后重置并隐藏冗余分页，阶段达成 100%
    await wrapper.get('[data-testid="mastery-filter-MASTERED"]').trigger('click')
    expect(wrapper.find('[data-testid="roadmap-stage-pagination-1"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="roadmap-stage-progress-1"]').text()).toContain('100%')

    wrapper.unmount()
  })

  it('shows shimmer skeleton while generating concept map builder challenge and hides it once ready', async () => {
    let resolveFirst!: (value: unknown) => void
    let resolveSecond!: (value: unknown) => void
    learning.getConceptMapChallenge
      .mockReturnValueOnce(new Promise((resolve) => { resolveFirst = resolve }))
      .mockReturnValueOnce(new Promise((resolve) => { resolveSecond = resolve }))

    const { wrapper } = await mountPage()
    await flushPromises()

    // 点击顶部「概念图自建」按钮：立即开启扫光骨架屏
    await wrapper.get('[data-testid="mastery-view-builder"]').trigger('click')
    await wrapper.vm.$nextTick()

    const panel = wrapper.get('[data-testid="concept-map-builder-panel"]')
    expect(learning.getConceptMapChallenge).toHaveBeenCalledWith('需求分析', 6)
    expect(panel.find('[data-testid="content-skeleton"]').exists()).toBe(true)
    expect(panel.find('.skeleton-cm-layout').exists()).toBe(true)

    // 首次生成完成：关闭扫光骨架屏并展示真实概念节点画布
    resolveFirst({
      available: true,
      challengeId: 'cm-1',
      topic: '需求分析',
      conceptNodes: ['需求分析', '用例图', '数据流图'],
      suggestedRelations: ['包含', '前置于'],
      referenceEdgeCount: 3,
      notice: '',
    })
    await flushPromises()

    expect(panel.find('[data-testid="content-skeleton"]').exists()).toBe(false)
    expect(panel.find('.cm-svg').exists()).toBe(true)
    expect(panel.text()).toContain('用例图')

    // 更换主题再次点击「开启概念图自检」按钮：再次开启扫光骨架屏，生成好后关闭
    await panel.get('[data-testid="cm-topic-input"]').setValue('黑盒测试')
    await panel.get('[data-testid="cm-start-btn"]').trigger('click')
    await wrapper.vm.$nextTick()

    expect(learning.getConceptMapChallenge).toHaveBeenNthCalledWith(2, '黑盒测试', 6)
    expect(panel.find('[data-testid="content-skeleton"]').exists()).toBe(true)

    resolveSecond({
      available: true,
      challengeId: 'cm-2',
      topic: '黑盒测试',
      conceptNodes: ['黑盒测试', '等价类划分', '边界值分析'],
      suggestedRelations: ['包含', '用于'],
      referenceEdgeCount: 4,
      notice: '',
    })
    await flushPromises()

    expect(panel.find('[data-testid="content-skeleton"]').exists()).toBe(false)
    expect(panel.text()).toContain('等价类划分')

    wrapper.unmount()
  })
})
