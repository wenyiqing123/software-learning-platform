import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import AdminPptPipelineView from './AdminPptPipelineView.vue'
import type { PptPipelineCommitOutcome, PptPipelineJobSummary, PptPipelineJobView } from '../api/types'

const mocks = vi.hoisted(() => ({
  apiGet: vi.fn(),
  createPptPipelineJob: vi.fn(),
  listPptPipelineJobs: vi.fn(),
  getPptPipelineJob: vi.fn(),
  commitPptPipelineJob: vi.fn(),
  cancelPptPipelineJob: vi.fn(),
  exportPptPipelinePendingTriples: vi.fn(),
  streamPptPipelineJob: vi.fn(),
}))

vi.mock('../api/client', async () => {
  const actual = await vi.importActual<typeof import('../api/client')>('../api/client')
  return {
    ...actual,
    api: {
      ...actual.api,
      get: mocks.apiGet,
    },
    apiError: (_err: unknown, fallback = '请求失败') => (_err instanceof Error && _err.message ? _err.message : fallback),
    learningApi: {
      ...actual.learningApi,
      createPptPipelineJob: mocks.createPptPipelineJob,
      listPptPipelineJobs: mocks.listPptPipelineJobs,
      getPptPipelineJob: mocks.getPptPipelineJob,
      commitPptPipelineJob: mocks.commitPptPipelineJob,
      cancelPptPipelineJob: mocks.cancelPptPipelineJob,
      exportPptPipelinePendingTriples: mocks.exportPptPipelinePendingTriples,
      streamPptPipelineJob: mocks.streamPptPipelineJob,
    },
  }
})

function buildReviewJob(overrides: Partial<PptPipelineJobView> = {}): PptPipelineJobView {
  return {
    jobId: 'ppt_unit_01',
    status: 'PENDING_REVIEW',
    progressPercent: 100,
    currentStage: 'PENDING_REVIEW',
    stageMessage: '抽取与编排完成，请管理员审校确认。',
    sourceFilename: 'software_arch.pptx',
    subjectTag: '软件工程',
    targetSpaceId: 3,
    traceId: 'trace-ppt-unit-1',
    createdAt: '2026-12-15T10:00:00Z',
    updatedAt: '2026-12-15T10:00:12Z',
    expiresAt: '2026-12-16T10:00:00Z',
    errorMessage: null,
    commitOutcome: null,
    pendingExportTriples: [],
    draft: {
      courseDraft: {
        mode: 'CREATE_NEW',
        existingCourseId: null,
        targetSpaceId: 3,
        courseCode: 'ARCH-301',
        courseTitle: '软件体系结构',
        term: '2026 秋季',
        description: '从架构风格到设计模式',
        sourceFilename: 'software_arch.pptx',
        versionName: 'software_arch 导入草案',
      },
      chapters: [
        {
          chapterTitle: '第 1 章 分层架构',
          description: '表现层、业务层与持久层边界',
          sortOrder: 1,
          knowledgePoints: [
            {
              tempKey: 'kp-1',
              title: '分层架构',
              graphEntity: '分层架构',
              summary: '按职责分层隔离变化',
              prerequisitesTempKeys: [],
              sectionTitle: '分层架构',
              objectives: ['掌握分层职责边界'],
              contentBlocks: [{ heading: '概述', paragraphs: ['每层只依赖下层稳定接口。'] }],
              resources: [],
            },
          ],
        },
      ],
      questionDrafts: [
        {
          knowledgePointTempKey: 'kp-1',
          questionType: 'SINGLE',
          stem: '分层架构设计最关键的原则是什么？',
          options: [
            { key: 'A', text: '面向稳定抽象接口依赖' },
            { key: 'B', text: '跨层直接访问底层数据表' },
          ],
          answer: ['A'],
          explanation: '层间通过抽象接口解耦实现细节。',
          difficulty: 2,
        },
      ],
      triples: [
        {
          id: 'tr-1',
          subject: '分层架构',
          predicate: '遵循',
          object: '依赖倒置原则',
          confidence: 0.92,
          graphStatus: 'NEW',
          selected: true,
          sourceDocument: 'software_arch.pptx',
          section: '第 1 章 分层架构',
          slideNumbers: [2, 3],
          evidenceQuote: '分层架构依赖抽象接口而非具体实现',
          subjectName: '软件工程',
        },
        {
          id: 'tr-2',
          subject: '软件工程',
          predicate: '包含',
          object: '需求分析',
          confidence: 0.88,
          graphStatus: 'EXISTS_IN_GRAPH',
          selected: false,
          sourceDocument: 'software_arch.pptx',
          section: '第 1 章 分层架构',
          slideNumbers: [1],
          evidenceQuote: '',
          subjectName: '软件工程',
        },
      ],
      slidePreviews: [],
      stats: {
        totalSlides: 10,
        parsedSlides: 10,
        chunkCount: 2,
        rawTripleCount: 4,
        filteredSelfLoops: 1,
        deduplicatedCount: 1,
        existingGraphCount: 1,
        newTripleCount: 1,
        chaptersCount: 1,
        knowledgePointsCount: 1,
        questionsCount: 1,
        durationMs: 1850,
      },
    },
    ...overrides,
  }
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin/content', component: AdminPptPipelineView },
      { path: '/teaching-dashboard', component: { template: '<div />' } },
    ],
  })
  await router.push('/admin/content?tab=ppt-pipeline')
  await router.isReady()
  const wrapper = mount(AdminPptPipelineView, {
    attachTo: document.body,
    props: { embedded: true },
    global: { plugins: [router] },
  })
  await flushPromises()
  return { wrapper, router }
}

describe('AdminPptPipelineView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.apiGet.mockResolvedValue({ data: [] })
    mocks.listPptPipelineJobs.mockResolvedValue([])
  })

  afterEach(() => {
    vi.restoreAllMocks()
    document.body.innerHTML = ''
  })

  it('rejects non-pptx and oversized (>15MB) files before uploading', async () => {
    const { wrapper } = await mountView()
    const input = wrapper.get('[data-testid="ppt-file-input"]').element as HTMLInputElement

    const badExt = new File(['abc'], 'notes.pdf', { type: 'application/pdf' })
    Object.defineProperty(input, 'files', { value: [badExt], configurable: true })
    await wrapper.get('[data-testid="ppt-file-input"]').trigger('change')
    expect(wrapper.get('[data-testid="ppt-error-notice"]').text()).toContain('.pptx')
    expect(mocks.createPptPipelineJob).not.toHaveBeenCalled()

    const huge = new File(['x'], 'huge.pptx', { type: 'application/vnd.openxmlformats-officedocument.presentationml.presentation' })
    Object.defineProperty(huge, 'size', { value: 16 * 1024 * 1024 })
    Object.defineProperty(input, 'files', { value: [huge], configurable: true })
    await wrapper.get('[data-testid="ppt-file-input"]').trigger('change')
    expect(wrapper.get('[data-testid="ppt-error-notice"]').text()).toContain('15 MB')
    expect(mocks.createPptPipelineJob).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('uploads pptx, streams progress to PENDING_REVIEW, edits draft and commits into Space 3', async () => {
    const queuedSummary: PptPipelineJobSummary = {
      jobId: 'ppt_unit_01',
      status: 'QUEUED',
      progressPercent: 5,
      currentStage: 'QUEUED',
      stageMessage: '任务已入队',
      sourceFilename: 'software_arch.pptx',
      subjectTag: '软件工程',
      targetSpaceId: 3,
      createdAt: '2026-12-15T10:00:00Z',
      updatedAt: '2026-12-15T10:00:00Z',
    }
    const reviewJob = buildReviewJob()
    const completedOutcome: PptPipelineCommitOutcome = {
      courseId: 66,
      courseCode: 'ARCH-301',
      courseTitle: '软件体系结构（精讲）',
      targetSpaceId: 3,
      chaptersCreated: 1,
      knowledgePointsCreated: 1,
      sectionsCreated: 1,
      questionVersionId: 12,
      questionVersionStatus: 'DRAFT',
      questionsCreated: 1,
      graphSyncStatus: 'SYNCED',
      graphSyncMessage: '已写入 Space 3：新增顶点 2、新增边 1、跳过重复 0',
      insertedVertices: 2,
      insertedEdges: 1,
      skippedDuplicates: 0,
      failedTriples: [],
      pendingExportTriples: [],
    }

    mocks.createPptPipelineJob.mockResolvedValue(queuedSummary)
    mocks.streamPptPipelineJob.mockImplementation(async (_jobId, onEvent) => {
      onEvent('progress', { ...reviewJob, status: 'PARSING', progressPercent: 25, draft: null })
      onEvent('review_ready', reviewJob)
      return reviewJob
    })
    mocks.commitPptPipelineJob.mockResolvedValue(completedOutcome)
    mocks.getPptPipelineJob.mockResolvedValue({
      ...reviewJob,
      status: 'COMPLETED',
      progressPercent: 100,
      currentStage: 'COMPLETED',
      stageMessage: completedOutcome.graphSyncMessage,
      commitOutcome: completedOutcome,
    })

    const { wrapper } = await mountView()
    const input = wrapper.get('[data-testid="ppt-file-input"]').element as HTMLInputElement
    const validFile = new File(['PK\x03\x04pptx'], 'software_arch.pptx', {
      type: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
    })
    Object.defineProperty(input, 'files', { value: [validFile], configurable: true })
    await wrapper.get('[data-testid="ppt-file-input"]').trigger('change')
    await wrapper.get('[data-testid="ppt-subject-input"]').setValue('软件工程')
    await wrapper.get('[data-testid="ppt-upload-submit"]').trigger('click')
    await flushPromises()

    expect(mocks.createPptPipelineJob).toHaveBeenCalledTimes(1)
    const sentForm = mocks.createPptPipelineJob.mock.calls[0][0] as FormData
    expect(sentForm.get('targetSpaceId')).toBe('3')
    expect(wrapper.find('[data-testid="ppt-review-workbench"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="ppt-triple-selected-count"]').text()).toContain('1 / 2')

    // 编辑课程名与第一条三元组
    await wrapper.get('[data-testid="ppt-draft-course-title"]').setValue('软件体系结构（精讲）')
    await wrapper.get('[data-testid="ppt-triple-subject-0"]').setValue('分层架构模式')
    expect(wrapper.find('[data-testid="ppt-dirty-indicator"]').exists()).toBe(true)

    await wrapper.get('[data-testid="ppt-commit-submit"]').trigger('click')
    await flushPromises()

    expect(mocks.commitPptPipelineJob).toHaveBeenCalledTimes(1)
    const commitArgs = mocks.commitPptPipelineJob.mock.calls[0]
    expect(commitArgs[0]).toBe('ppt_unit_01')
    expect(commitArgs[1].courseDraft.targetSpaceId).toBe(3)
    expect(commitArgs[1].courseDraft.courseTitle).toBe('软件体系结构（精讲）')
    expect(commitArgs[1].approvedTriples).toHaveLength(1)
    expect(commitArgs[1].approvedTriples[0].subject).toBe('分层架构模式')

    expect(wrapper.get('[data-testid="ppt-outcome-card"]').text()).toContain('#66')
    expect(wrapper.get('[data-testid="ppt-outcome-card"]').text()).toContain('DRAFT')
    wrapper.unmount()
  })

  it('shows DEGRADED_EXPORT_PENDING export actions and guards unsaved review edits on route leave', async () => {
    const degradedJob: PptPipelineJobView = {
      ...buildReviewJob(),
      status: 'DEGRADED_EXPORT_PENDING',
      currentStage: 'DEGRADED_EXPORT_PENDING',
      stageMessage: '课程已创建，图谱服务暂不可用',
      draft: null,
      commitOutcome: {
        courseId: 68,
        courseCode: 'ARCH-302',
        courseTitle: '软件体系结构',
        targetSpaceId: 3,
        chaptersCreated: 1,
        knowledgePointsCreated: 1,
        sectionsCreated: 1,
        questionVersionId: 13,
        questionVersionStatus: 'DRAFT',
        questionsCreated: 1,
        graphSyncStatus: 'DEGRADED_EXPORT_PENDING',
        graphSyncMessage: '课程与草案题库已入库保存；图谱服务当前不可用，已保留待补录三元组清单。',
        insertedVertices: 0,
        insertedEdges: 0,
        skippedDuplicates: 0,
        failedTriples: [],
        pendingExportTriples: [
          {
            id: 'tr-1',
            subject: '分层架构',
            predicate: '遵循',
            object: '依赖倒置原则',
            confidence: 0.9,
            graphStatus: 'NEW',
            selected: true,
            slideNumbers: [2],
          },
        ],
      },
      pendingExportTriples: [
        {
          id: 'tr-1',
          subject: '分层架构',
          predicate: '遵循',
          object: '依赖倒置原则',
          confidence: 0.9,
          graphStatus: 'NEW',
          selected: true,
          slideNumbers: [2],
        },
      ],
    }

    const createObjectURL = vi.fn(() => 'blob:ppt-export')
    const revokeObjectURL = vi.fn()
    vi.stubGlobal('URL', { createObjectURL, revokeObjectURL })
    mocks.listPptPipelineJobs.mockResolvedValue([degradedJob])
    mocks.getPptPipelineJob.mockResolvedValue(degradedJob)
    mocks.exportPptPipelinePendingTriples.mockResolvedValue(new Blob(['[]'], { type: 'application/json' }))

    const { wrapper, router } = await mountView()
    expect(wrapper.find('[data-testid="ppt-export-json"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="ppt-export-csv"]').exists()).toBe(true)

    await wrapper.get('[data-testid="ppt-export-csv"]').trigger('click')
    await flushPromises()
    expect(mocks.exportPptPipelinePendingTriples).toHaveBeenCalledWith('ppt_unit_01', 'csv')
    expect(createObjectURL).toHaveBeenCalled()
    expect(revokeObjectURL).toHaveBeenCalled()
    wrapper.unmount()

    // 验证 PENDING_REVIEW 未提交更改离开路由守卫拦截
    const reviewJob = buildReviewJob()
    mocks.listPptPipelineJobs.mockResolvedValue([reviewJob])
    mocks.getPptPipelineJob.mockResolvedValue(reviewJob)
    const second = await mountView()
    await second.wrapper.get('[data-testid="ppt-draft-course-title"]').setValue('已修改未保存')
    expect(second.wrapper.find('[data-testid="ppt-dirty-indicator"]').exists()).toBe(true)
    const navPromise = second.router.push('/teaching-dashboard')
    await flushPromises()
    const dialog = document.body.querySelector('[data-testid="confirm-dialog"]') as HTMLElement | null
    expect(dialog).not.toBeNull()
    const cancelBtn = dialog?.querySelector('button:not(.confirm-dialog-confirm)') as HTMLButtonElement | null
    expect(cancelBtn).not.toBeNull()
    cancelBtn?.click()
    await navPromise
    expect(second.router.currentRoute.value.path).toBe('/admin/content')
    second.wrapper.unmount()
  })

  it('displays BEKO verbatim badges, rules_only flags, and excludes flagged or recovery rows from select-new', async () => {
    const job = buildReviewJob()
    job.draft!.stats.verbatimMatchedCount = 2
    job.draft!.stats.guardFlaggedCount = 1
    job.draft!.stats.recoveryCandidateCount = 1
    job.draft!.triples = [
      {
        id: 'tr-1',
        subject: '黑盒测试',
        predicate: '包含',
        object: '等价类划分',
        confidence: 0.92,
        graphStatus: 'NEW',
        selected: false,
        slideNumbers: [1],
        evidenceQuote: '黑盒测试包含等价类划分与判定表法',
        evidenceStatus: 'VERBATIM_MATCHED',
        guardFlags: [],
        candidateStage: 'ITER2_PRIMARY',
      },
      {
        id: 'tr-2',
        subject: '边界值分析',
        predicate: '前置于',
        object: '等价类划分',
        confidence: 0.85,
        graphStatus: 'NEW',
        selected: true,
        slideNumbers: [2],
        evidenceQuote: '边界值分析前置于等价类划分',
        evidenceStatus: 'VERBATIM_MATCHED',
        guardFlags: ['ASYMMETRIC_RELATION_CONFLICT'],
        candidateStage: 'ITER2_PRIMARY',
      },
      {
        id: 'rec-3',
        subject: '等价类划分',
        predicate: '常配合',
        object: '边界值分析',
        confidence: 0.81,
        graphStatus: 'NEW',
        selected: true,
        slideNumbers: [2],
        evidenceQuote: '等价类划分常配合边界值分析',
        evidenceStatus: 'MODEL_SUMMARY',
        guardFlags: [],
        candidateStage: 'PASS1_RECOVERY',
      },
    ]

    mocks.listPptPipelineJobs.mockResolvedValue([job])
    mocks.getPptPipelineJob.mockResolvedValue(job)

    const { wrapper } = await mountView()
    expect(wrapper.findAll('[data-testid="ppt-triple-verbatim-badge"]').length).toBe(2)
    expect(wrapper.find('[data-testid="ppt-triple-guard-badge"]').text()).toContain('前置于逆边冲突')
    expect(wrapper.find('[data-testid="ppt-triple-recovery-badge"]').text()).toContain('Pass 1 回收')

    const selectNewBtn = wrapper.findAll('button').find(b => b.text().includes('仅选新增'))
    expect(selectNewBtn).toBeDefined()
    await selectNewBtn!.trigger('click')

    // 仅选新增只勾选无告警的主三元组，跳过 rules_only 告警与 Pass 1 回收项
    expect((wrapper.get('[data-testid="ppt-triple-check-0"]').element as HTMLInputElement).checked).toBe(true)
    expect((wrapper.get('[data-testid="ppt-triple-check-1"]').element as HTMLInputElement).checked).toBe(false)
    expect((wrapper.get('[data-testid="ppt-triple-check-2"]').element as HTMLInputElement).checked).toBe(false)
    wrapper.unmount()
  })

  it('renders cross-graph prereq cycle detail and supports one-click canonical entity merge', async () => {
    const job = buildReviewJob()
    job.draft!.triples = [
      {
        id: 'tr-cycle',
        subject: '边界值分析',
        predicate: '前置于',
        object: '黑盒测试',
        confidence: 0.9,
        graphStatus: 'NEW',
        selected: false,
        slideNumbers: [1],
        evidenceQuote: '边界值分析与黑盒测试',
        evidenceStatus: 'VERBATIM_MATCHED',
        guardFlags: ['CROSS_GRAPH_PREREQ_CYCLE'],
        candidateStage: 'ITER2_PRIMARY',
        conflictDetail: '跨图谱先修成环：边界值分析 → 黑盒测试 → 等价类划分 → 边界值分析',
      },
      {
        id: 'tr-canon',
        subject: 'SpringBoot框架',
        predicate: '包含',
        object: '自动装配',
        confidence: 0.94,
        graphStatus: 'NEW',
        selected: true,
        slideNumbers: [2],
        evidenceQuote: 'SpringBoot框架包含自动装配',
        evidenceStatus: 'VERBATIM_MATCHED',
        guardFlags: ['ENTITY_CANONICAL_SUGGESTION'],
        candidateStage: 'ITER2_PRIMARY',
        canonicalSubjectSuggestion: 'SpringBoot',
      },
    ]

    mocks.listPptPipelineJobs.mockResolvedValue([job])
    mocks.getPptPipelineJob.mockResolvedValue(job)

    const { wrapper } = await mountView()
    expect(wrapper.text()).toContain('跨图谱先修环路')
    expect(wrapper.get('[data-testid="ppt-triple-conflict-detail"]').text()).toContain(
      '跨图谱先修成环：边界值分析 → 黑盒测试 → 等价类划分 → 边界值分析',
    )

    const applyBtn = wrapper.get('[data-testid="ppt-canonical-apply-btn"]')
    expect(applyBtn.text()).toContain('SpringBoot')
    await applyBtn.trigger('click')

    expect((wrapper.get('[data-testid="ppt-triple-subject-1"]').element as HTMLInputElement).value).toBe('SpringBoot')
    expect(wrapper.find('[data-testid="ppt-canonical-apply-btn"]').exists()).toBe(false)
    wrapper.unmount()
  })
})
