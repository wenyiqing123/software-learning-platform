import { access, mkdir, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { preview } from 'vite'

const root = fileURLToPath(new URL('../', import.meta.url))
const runName = process.env.UI_REVIEW_RUN || 'latest'
if (!/^[a-z0-9-]+$/.test(runName)) throw new Error('UI_REVIEW_RUN must be a lowercase label')
const auditDir = path.join(root, '.ui-visual-review', runName)
const routes = [
  '/login', '/', '/dashboard', '/courses', '/notes', '/admin', '/teaching-dashboard', '/admin/content', '/admin/experiments', '/admin/users', '/admin/teaching-dashboard', '/admin/question-bank',
  '/admin/micro-lessons', '/admin/diagnostics', '/knowledge?entity=%E9%9C%80%E6%B1%82%E5%88%86%E6%9E%90',
  '/mastery-map', '/tutor', '/practice', '/adaptive-practice', '/wrong-book', '/review', '/flashcards', '/study-plan',
  '/micro-lessons', '/evaluation', '/learning-report', '/admin/evaluations', '/recommendations',
  '/experiments', '/experiment-tasks', '/experiment-run', '/admin/experiment-tasks', '/guide',
]
const roles = ['STUDENT', 'ADMIN', 'GUEST']
const adminRoute = path => path === '/experiments' || path === '/teaching-dashboard' || path.startsWith('/admin')
function expectedPath(role, requested) {
  const path = requested.split('?')[0]
  if (role === 'GUEST') return '/login'
  if (path === '/login' || path === '/') return role === 'ADMIN' ? '/teaching-dashboard' : '/dashboard'
  if (role === 'ADMIN' && !adminRoute(path)) return '/teaching-dashboard'
  if (role === 'STUDENT' && adminRoute(path)) return '/dashboard'
  if (path === '/admin' || path === '/admin/teaching-dashboard') return '/teaching-dashboard'
  if (['/admin/question-bank', '/admin/micro-lessons', '/admin/diagnostics'].includes(path)) return '/admin/content'
  if (['/admin/evaluations', '/admin/experiment-tasks'].includes(path)) return '/admin/experiments'
  return path
}

const json = (body, status = 200) => ({ status, contentType: 'application/json', body: JSON.stringify(body) })

const course = { id: 3, code: 'SE', name: '软件工程', term: '2026 秋季', description: '从需求到测试，逐章阅读并用练习核验理解。' }
const courseSections = ['需求分析', '数据流图', '需求规格说明书'].map((title, index) => ({
  id: 31 + index, title, knowledgePointId: 11 + index, knowledgePointName: title, graphEntity: title,
  completed: index === 0,
  objectives: ['区分系统边界、业务目标与约束。', '用明确、可验证的语言描述需求。'],
  content: [
    { heading: '从问题域出发', paragraphs: ['需求分析把用户的目标、所处的环境和现有约束整理为可以沟通的说明。先把业务目标和候选解决方案分开，再确认系统负责什么、哪些工作仍由使用者完成。', '例如，在图书借阅场景里，先描述借阅者、库存与归还规则，再讨论由哪个界面或服务实现这些步骤。'] },
    { heading: '核验需求', paragraphs: ['为每项需求写出可观察的通过条件，并记录尚未解决的问题。评审时对照这些条件检查歧义与遗漏。'] },
  ],
  resources: [{ title: '需求建模参考', url: 'https://example.org/requirements', description: '对比目标、约束与验收条件。' }],
}))
const retentionByPoint = [
  { peakMastery: 85, effectiveMastery: 43, daysSinceLastPractice: 14, reviewUrgency: 'DUE' },
  { peakMastery: 62, effectiveMastery: 48, daysSinceLastPractice: 6, reviewUrgency: 'FADING' },
  { peakMastery: 0, effectiveMastery: 0, daysSinceLastPractice: 0, reviewUrgency: 'FRESH' },
]
const coursePoints = courseSections.map((section, index) => ({
  id: section.knowledgePointId,
  courseId: 3,
  chapterId: 1,
  name: section.title,
  graphEntity: section.graphEntity,
  mastery: [85, 42, 0][index],
  ...retentionByPoint[index],
  sortOrder: index + 1,
}))
const evidence = [
  {
    subject: '需求分析',
    predicate: '输出',
    object: '需求规格说明书',
    score: 0.92,
    provenance: {
      sourceDocument: 'CH3项目可行性研究.pptx',
      section: '可行性研究任务',
      slideNumbers: [6],
      evidenceQuote: '经过初步调研与需求分析后，输出完整的软件需求规格说明书作为设计依据。',
      qualifiers: [{ kind: 'condition', text: '立项与可行性确认之后' }],
    },
  },
  {
    subject: '需求分析',
    predicate: '使用',
    object: '数据流图',
    score: 0.81,
    provenance: {
      subjectId: '01_software_testing',
      subjectName: '软件测试',
      sourceDocument: '01_软件测试_软件测试基础概述.pptx',
      section: '测试体验',
      slideNumbers: [40, 41],
    },
  },
]
const graphNodes = coursePoints.map(point => ({ id: point.graphEntity, label: point.name, type: 'knowledge' }))
const pathNodes = coursePoints.map((point, index) => ({ ...point, status: ['MASTERED', 'IN_PROGRESS', 'BLOCKED'][index], prerequisiteIds: index ? [point.id - 1] : [] }))
const chatQuestion = '软件需求规格说明书应该包含哪些内容？'
const chatAnswer = '## 从边界开始\n\n先说明需求分析的目标、业务边界和参与者，输出完整的需求规格说明书，并结合数据流图分解处理过程。最后为每项需求补上可验证的验收条件。\n\n- 功能：记录借阅申请\n- 约束：库存不足时说明原因\n\n```mermaid\nflowchart LR\n  A[需求分析] --> B[数据流图]\n  B --> C[需求规格说明书]\n```\n\n```text\n条件：库存大于 0\n预期：生成借阅记录\n```'
const quiz = { id: 101, stem: '在数据流图中，表示数据变换的加工通常怎样命名？', knowledgePoint: '数据流图', type: 'SINGLE', options: [
  { key: 'A', text: '用动词与宾语描述对数据执行的操作' },
  { key: 'B', text: '用名词短语写出保存的数据对象' },
  { key: 'C', text: '用系统名称代替加工名称' },
  { key: 'D', text: '只记录数据流的编号' },
] }
const wrongItems = [
  { id: 21, questionId: 101, question: quiz.stem, knowledgePoint: '数据流图', wrongCount: 2, status: 'UNMASTERED' },
  { id: 22, questionId: 102, question: '需求规格说明书中，怎样区分业务目标和验收条件？', knowledgePoint: '需求分析', wrongCount: 1, status: 'UNMASTERED' },
]
const reviewCard = { wrongQuestionId: 21, questionId: quiz.id, question: quiz.stem, knowledgePoint: quiz.knowledgePoint, questionType: quiz.type, options: quiz.options, wrongCount: 2, dueAt: '2026-11-21T08:00:00', previousIntervalMinutes: 1440 }
const planTasks = [
  { id: 1, type: 'REVIEW', targetId: 21, title: '复习数据流图的加工命名', minutes: 8, path: '/review?wrongQuestionId=21', state: 'PENDING', detail: '到期复习 · 数据流图', reason: '这道错题已到复习时间。' },
  { id: 2, type: 'READING', targetId: 32, title: '阅读数据流图', minutes: 12, path: '/courses?courseId=3&sectionId=32', state: 'PENDING', detail: '软件工程 · 软件需求', reason: '该小节尚未完成阅读。' },
  { id: 3, type: 'PRACTICE', targetId: 11, title: '练习写出验收条件', minutes: 10, path: '/practice?knowledgePointId=11', state: 'COMPLETED', detail: '课程练习 · 需求分析', reason: '结合近期答题记录安排。' },
]
const ablationKeys = ['ABLATION_SORTED_SCORED', 'ABLATION_WITHOUT_SCORE', 'ABLATION_WITHOUT_SORT', 'ABLATION_WITHOUT_SORT_AND_SCORE']
const experimentRun = {
  id: 'layout-fixture-methods', question: quiz.stem, createdAt: '2026-11-21T09:30:00Z', ratings: { DIRECT: 3, TRIPLES: 4 },
  results: [
    { mode: 'DIRECT', latencyMs: 620, answer: '加工名称使用动宾短语。' },
    { mode: 'TRIPLES', latencyMs: 1030, answer: '加工名称应说明数据如何转换。用动词加宾语描述操作，例如“校验借阅资格”，不要用保存的数据对象代替加工。', triples: evidence },
    { mode: 'RANKED', latencyMs: 1620, answer: '先识别加工的输入与输出，再用动词与宾语命名，如“生成借阅记录”。这样的名称比“借阅数据”更容易与数据存储区分。', triples: evidence, provenance: { systemPromptVersion: 'ranked-grounded-v3' }, grounding: { selectedIds: ['1'], candidates: [1, 2], modelCallCount: 2 } },
    ...ablationKeys.map((resultKey, index) => ({ mode: resultKey, resultKey, latencyMs: 1180 + index * 140, ...(index === 3 ? { error: '模型服务超时，未生成回答。' } : { answer: '用动宾短语描述数据变换。', triples: evidence }) })),
  ],
  evaluation: { source: 'SERVER_AI_SERVICE', experimentType: 'METHODS', note: '界面巡检夹具，不是实际实验或研究结果。', metricsByMode: { DIRECT: { rougeL: .54, bleu4: .28, bleuOrder: 4, entityRecall: .5 }, TRIPLES: { rougeL: .71, bleu4: .46, bleuOrder: 4, entityRecall: 1 }, RANKED: { rougeL: .68, bleu4: .43, bleuOrder: 4, entityRecall: 1 } } },
}
const experimentTask = { id: 9, title: '对照观察加工命名的解释', description: '阅读知情说明后，依次记录任务前后的测验结果。', question: quiz.stem, referenceAnswer: '以动宾短语命名。', experimentType: 'METHODS', expectedEntities: [], includeAblations: false, status: 'OPEN', groupCount: 2, assignmentCount: 3 }
const evaluationSummary = {
  conditionKey: 'METHODS', sampleCount: 12,
  meanPreScore: 64.5, medianPreScore: 65, stddevPreScore: 8.2, iqrPreScore: 11,
  meanPostScore: 73.75, medianPostScore: 75, stddevPostScore: 9.1, iqrPostScore: 12,
  meanDelayedScore: 68.25, medianDelayedScore: 70, iqrDelayedScore: 10,
  meanEffort: 4.2, medianEffort: 4, stddevEffort: 1.2, iqrEffort: 2,
  meanIcl: 4.1, meanEcl: 2.4, meanGcl: 5.7,
  meanElapsedSeconds: 126, medianElapsedSeconds: 120, stddevElapsedSeconds: 12, iqrElapsedSeconds: 18,
  feedbackCount: 10,
  meanInstructionalEfficiency: 0.36,
  medianInstructionalEfficiency: 0.31,
  meanZPerformance: 0.25,
  meanZEffort: -0.26,
  meanGermaneLoadRatio: 0.467,
  orderABCount: 6,
  orderBACount: 6,
  orderBalanceStatus: 'BALANCED',
}
const adminDraft = { id: 14, courseId: 3, sectionId: 31, title: '从业务问题到需求描述', status: 'DRAFT', generatedText: '先整理业务目标，再确认系统边界。为每项需求补写可观察的验收结果。', objectives: [], prerequisites: [], triples: evidence, commonErrors: [], selfTests: [], evidence: { graphEntity: '需求分析', tripleCount: evidence.length } }
let pptSmokeCommitted = false
const pptSmokeOutcome = {
  courseId: 88,
  courseCode: 'ARCH-301',
  courseTitle: '软件体系结构（演练版）',
  targetSpaceId: 3,
  chaptersCreated: 1,
  knowledgePointsCreated: 2,
  sectionsCreated: 2,
  questionVersionId: 21,
  questionVersionStatus: 'DRAFT',
  questionsCreated: 1,
  graphSyncStatus: 'SYNCED',
  graphSyncMessage: '已写入 Space 3：新增顶点 3、新增边 2、跳过重复 0',
  insertedVertices: 3,
  insertedEdges: 2,
  skippedDuplicates: 0,
  failedTriples: [],
  pendingExportTriples: [],
}
const pptSmokeReviewJob = {
  jobId: 'ppt_smoke_01',
  status: 'PENDING_REVIEW',
  progressPercent: 100,
  currentStage: 'PENDING_REVIEW',
  stageMessage: '抽取与编排完成，请管理员在审校台逐项核验后受控提交。',
  sourceFilename: 'software_arch.pptx',
  subjectTag: '软件工程',
  targetSpaceId: 3,
  traceId: 'trace-ppt-smoke-01',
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
      description: '分层架构、依赖倒置原则与接口隔离实践。',
      sourceFilename: 'software_arch.pptx',
      versionName: 'software_arch 导入草案',
    },
    chapters: [
      {
        chapterTitle: '第 1 章 架构设计原则',
        description: '分层与面向接口编程',
        sortOrder: 1,
        knowledgePoints: [
          {
            tempKey: 'kp-1',
            title: '分层架构',
            graphEntity: '分层架构',
            summary: '按职责分层隔离变化。',
            prerequisitesTempKeys: [],
            sectionTitle: '分层架构',
            objectives: ['掌握表现层/业务层/持久层边界'],
            contentBlocks: [{ heading: '概述', paragraphs: ['上层模块仅依赖下层稳定接口。'] }],
            resources: [],
          },
          {
            tempKey: 'kp-2',
            title: '依赖倒置原则',
            graphEntity: '依赖倒置原则',
            summary: '高层模块与低层模块共同依赖抽象。',
            prerequisitesTempKeys: ['kp-1'],
            sectionTitle: '依赖倒置原则',
            objectives: ['识别抽象接口对解耦的作用'],
            contentBlocks: [{ heading: '核心定义', paragraphs: ['细节应依赖于抽象。'] }],
            resources: [],
          },
        ],
      },
    ],
    questionDrafts: [
      {
        knowledgePointTempKey: 'kp-2',
        questionType: 'SINGLE',
        stem: '关于依赖倒置原则（DIP），下列哪项做法符合工程规范？',
        options: [
          { key: 'A', text: '高层业务服务依赖抽象仓储接口，由底层实现注入' },
          { key: 'B', text: '高层业务服务直接耦合具体数据库驱动细节' },
        ],
        answer: ['A'],
        explanation: '面向抽象编程能够隔离底层存储实现变化。',
        difficulty: 2,
      },
    ],
    triples: [
      {
        id: 'tr-1',
        subject: '分层架构风格',
        predicate: '遵循',
        object: '依赖倒置原则',
        confidence: 0.93,
        graphStatus: 'NEW',
        selected: true,
        sourceDocument: 'software_arch.pptx',
        section: '第 1 章 架构设计原则',
        slideNumbers: [2, 3],
        evidenceQuote: '分层架构各层应遵循依赖倒置原则解耦。',
        subjectName: '软件工程',
        guardFlags: ['ENTITY_CANONICAL_SUGGESTION'],
        canonicalSubjectSuggestion: '分层架构',
      },
      {
        id: 'tr-2',
        subject: '软件工程',
        predicate: '包含',
        object: '需求分析',
        confidence: 0.89,
        graphStatus: 'EXISTS_IN_GRAPH',
        selected: false,
        sourceDocument: 'software_arch.pptx',
        section: '第 1 章 架构设计原则',
        slideNumbers: [1],
        evidenceQuote: '',
        subjectName: '软件工程',
      },
      {
        id: 'tr-3',
        subject: '依赖倒置原则',
        predicate: '前置于',
        object: '分层架构',
        confidence: 0.86,
        graphStatus: 'NEW',
        selected: false,
        sourceDocument: 'software_arch.pptx',
        section: '第 1 章 架构设计原则',
        slideNumbers: [3],
        evidenceQuote: '依赖倒置原则与分层架构先修依赖校验',
        subjectName: '软件工程',
        guardFlags: ['CROSS_GRAPH_PREREQ_CYCLE'],
        conflictDetail: '跨图谱先修成环：依赖倒置原则 → 分层架构 → 抽象接口 → 依赖倒置原则',
      },
    ],
    slidePreviews: [],
    stats: {
      totalSlides: 12,
      parsedSlides: 12,
      chunkCount: 2,
      rawTripleCount: 4,
      filteredSelfLoops: 1,
      deduplicatedCount: 1,
      existingGraphCount: 1,
      newTripleCount: 1,
      chaptersCount: 1,
      knowledgePointsCount: 2,
      questionsCount: 1,
      durationMs: 1420,
    },
  },
}

function apiResponse(url, role, scenario, method, body = null) {
  const path = new URL(url).pathname
  if (path === '/api/auth/me') return json({ id: role === 'ADMIN' ? 1 : 2, username: role === 'ADMIN' ? 'smoke-admin' : 'smoke-student', displayName: role === 'ADMIN' ? '封版巡检管理员' : '封版巡检学生', role })
  if (path === '/api/dashboard/overview') return json({ mastery: 42, peakMastery: 74, effectiveMastery: 46, daysSinceLastPractice: 6, reviewUrgency: 'DUE', completed: 4, wrongCount: 2, accuracy: 75, activity: [] })
  if (path === '/api/knowledge/points') return json(coursePoints)
  if (path === '/api/courses') return json([course])
  if (path === '/api/admin/courses') return json([{ id: 3, code: 'SE', name: '软件工程', term: '2026 秋季', description: '课程阅读与练习', graphSpaceId: 1, enabled: true }])
  if (path === '/api/admin/users') return json({
    items: [
      { id: 2, username: 'smoke-student', displayName: '张同学', role: 'STUDENT', enabled: true, completedSections: 3, attemptCount: 10, correctCount: 8, accuracy: 80, averageMastery: 74.5, openWrongCount: 2, dueReviewCount: 1, activeTokenCount: 1, lastActiveAt: '2026-11-25T10:00:00Z' },
      { id: 1, username: 'smoke-admin', displayName: '封版巡检管理员', role: 'ADMIN', enabled: true, completedSections: 0, attemptCount: 0, correctCount: 0, accuracy: 0, averageMastery: 0, openWrongCount: 0, dueReviewCount: 0, activeTokenCount: 1 },
    ],
    total: 2, page: 0, size: 20,
  })
  if (path === '/api/admin/users/2/enabled') return json({ id: 2, username: 'smoke-student', displayName: '张同学', role: 'STUDENT', enabled: false, completedSections: 3, attemptCount: 10, correctCount: 8, accuracy: 80, averageMastery: 74.5, openWrongCount: 2, dueReviewCount: 1, activeTokenCount: 0, lastActiveAt: '2026-11-25T10:00:00Z' })
  if (path === '/api/admin/users/2/revoke-tokens') return json({ revokedCount: 1 })
  if (path === '/api/admin/users/2/profile') return json({
    account: { id: 2, username: 'smoke-student', displayName: '张同学', role: 'STUDENT', enabled: true, createdAt: '2026-11-01T08:00:00Z', updatedAt: '2026-11-25T10:00:00Z', activeSessionCount: 1 },
    summary: { completedSections: 3, totalSections: 8, attemptCount: 10, correctCount: 8, accuracy: 80, averageMastery: 74.5, openWrongCount: 2, dueReviewCount: 1, aiSessionCount: 2, aiQuestionCount: 5, lastStudiedAt: '2026-11-25T10:00:00Z' },
    courses: [{ courseId: 3, courseName: '软件工程', completedSections: 3, totalSections: 8, lastStudiedAt: '2026-11-25T10:00:00Z' }],
    knowledgeMastery: [{ pointId: 12, pointName: '数据流图 DFD', courseId: 3, courseName: '软件工程', masteryScore: 48, attemptCount: 4, correctCount: 2, lastStudiedAt: '2026-11-25T10:00:00Z' }],
    wrongQuestions: [{ wrongQuestionId: 21, questionId: 101, courseName: '软件工程', pointName: '数据流图', stem: quiz.stem, wrongCount: 2, status: 'UNMASTERED', reviewStreak: 0, dueAt: '2026-11-26T08:00:00Z' }],
    assignments: [{ taskId: 9, taskTitle: experimentTask.title, groupName: 'A 组', conditionKey: 'METHODS', status: 'IN_PROGRESS', assignedAt: '2026-11-20T08:00:00Z' }],
    aiActivity: [{ sessionId: 7, title: '需求规格说明书练习', userMessageCount: 3, updatedAt: '2026-11-25T09:00:00Z' }],
  })
  if (path === '/api/admin/teaching-dashboard/misconception-overlay') {
    const empty = scenario === 'teaching-empty'
    return json({
      courseId: 3, courseName: '软件工程', days: 7,
      nodes: empty ? [] : [
        { knowledgePointId: 11, knowledgePointName: '需求规格说明书', averageMastery: 35, wrongCount: 9, wrongLearners: 5, commonErrorType: '概念混淆', stuckTriple: '需求分析 → 输出 → 需求规格说明书', heatScore: 84, recommendedActions: ['预填定向微课', '生成变式草稿题'] },
        { knowledgePointId: 12, knowledgePointName: '数据流图', averageMastery: 44, wrongCount: 6, wrongLearners: 4, commonErrorType: '边界漏检', stuckTriple: '数据流图 → 要求 → 父子图平衡', heatScore: 68, recommendedActions: ['预填定向微课', '生成变式草稿题'] },
      ],
      edges: empty ? [] : [{ sourcePointId: 11, targetPointId: 12, relationLabel: '关联薄弱链路' }],
      briefNotice: '仅展示匿名班级聚合热度（不含任何学生个体身份或私有笔记），点击节点可一键联动微课或变式题工厂。',
    })
  }
  if (path === '/api/admin/teaching-dashboard') {
    const empty = scenario === 'teaching-empty'
    return json({
      from: '2026-11-15', to: '2026-11-21', days: 7, courseId: 3, courseName: '软件工程',
      overview: { activeLearners: empty ? 0 : 12, totalSections: 8, completedReads: empty ? 0 : 6, attempts: empty ? 0 : 40, correct: empty ? 0 : 30, openWrong: empty ? 0 : 8, averageMastery: empty ? 0 : 64 },
      dailyActivity: empty ? [] : [3, 8, 5, 9, 7, 8].map((attempts, index) => ({ date: `2026-11-${15 + index}`, activeLearners: index + 3, attempts, correct: Math.floor(attempts * .8), completedReads: index % 3 })),
      weakPoints: empty ? [] : ['需求规格说明书', '数据流图', '模块划分', '黑盒测试'].map((pointName, index) => ({ pointId: index + 11, pointName, averageMastery: 35 + index * 9, attempts: 8, learners: 5 })),
      srlSummary: empty ? null : {
        analyzedLearners: 12,
        strategicCount: 6,
        offloadingRiskCount: 3,
        trialErrorCount: 2,
        accumulatingCount: 1,
        meanDeepRegulationRatio: 0.48,
        meanAiOffloadingRatio: 0.24,
      },
    })
  }
  if (path === '/api/admin/question-bank/versions') return json([
    { id: 13, courseId: 3, courseName: course.name, versionName: '软件工程 · 需求章节修订', status: 'DRAFT', sourceFilename: 'requirements.json', questionCount: 12 },
    { id: 10, courseId: 3, courseName: course.name, versionName: '软件工程 · 学期题库', status: 'PUBLISHED', sourceFilename: 'intro.json', questionCount: 48 },
  ])
  if (/^\/api\/admin\/question-bank\/versions\/\d+\/questions$/.test(path)) return json([{ ...quiz, courseId: 3, knowledgePointId: 12, answer: ['A'], explanation: '用动宾短语描述加工。', difficulty: 2, enabled: true }])
  if (path === '/api/admin/micro-lessons') return json([adminDraft])
  if (/^\/api\/admin\/micro-lessons\/courses\/\d+\/sections$/.test(path)) {
    if (role === 'ADMIN' && scenario === 'micro-author-forbidden') return json({ message: '当前账号没有课程阅读权限。' }, 403)
    return json(courseSections)
  }
  if (path.includes('/admin/courses/') && path.endsWith('/prerequisite-quality')) return json({ courseId: 3, pointCount: 1, validEdgeCount: 0, errorCount: 0, warningCount: 0, valid: true, issues: [] })
  if (path === '/api/admin/knowledge-points') return json(coursePoints.map(point => ({ ...point, enabled: true })))
  if (path === '/api/admin/content/coverage-audit') return json({
    courseId: null,
    courseName: '全部课程',
    ruleDescription: '按 V18 课程、章节、知识点、启用练习题、启用干扰项错因诊断、已发布微课与概念闪卡关联状态执行只读 SQL 聚合与透明规则检查（不生成黑盒质量评分）。',
    summary: {
      totalPoints: 2,
      fullyCoveredPoints: 1,
      missingQuestionsCount: 1,
      missingDiagnosisCount: 1,
      missingMicroLessonCount: 1,
      missingFlashcardCount: 0,
      coveredQuestionsTotal: 4,
      coveredDiagnosisTotal: 2,
      publishedMicroLessonsTotal: 1,
      flashcardReviewRecordsTotal: 3,
    },
    items: [
      {
        knowledgePointId: 11,
        courseId: 3,
        courseName: '软件工程',
        chapterId: 1,
        chapterName: '软件需求',
        knowledgePointName: '需求分析',
        graphEntity: '需求分析',
        enabled: true,
        sectionCount: 1,
        hasDescription: true,
        questionCount: 4,
        diagnosisCount: 2,
        publishedMicroLessonCount: 1,
        draftMicroLessonCount: 0,
        flashcardReviewCount: 3,
        flashcardReady: true,
        gaps: [],
      },
      {
        knowledgePointId: 12,
        courseId: 3,
        courseName: '软件工程',
        chapterId: 1,
        chapterName: '软件需求',
        knowledgePointName: '数据流图',
        graphEntity: '数据流图',
        enabled: true,
        sectionCount: 1,
        hasDescription: true,
        questionCount: 0,
        diagnosisCount: 0,
        publishedMicroLessonCount: 0,
        draftMicroLessonCount: 1,
        flashcardReviewCount: 0,
        flashcardReady: true,
        gaps: [
          { code: 'NO_QUESTIONS', label: '无练习题', actionLabel: '补录题库', targetTab: 'question-bank' },
          { code: 'NO_DIAGNOSIS', label: '缺错因诊断', actionLabel: '配置错因', targetTab: 'diagnosis' },
          { code: 'NO_MICRO_LESSON', label: '无已发布微课', actionLabel: '管理微课', targetTab: 'micro-lessons' },
        ],
      },
    ],
  })
  if (path === '/api/admin/questions') return json([{ ...quiz, courseId: 3, knowledgePointId: 12, answer: ['A'], explanation: '用动宾短语描述加工。', difficulty: 2, enabled: true, source: 'MANUAL' }])
  if (path === '/api/admin/questions/101/diagnostics') return json([{ id: 1, optionKey: 'B', optionText: quiz.options[1].text, knowledgePointId: 12, knowledgePointName: quiz.knowledgePoint, rationale: '将描述数据存储的名词短语误用为加工名称。', enabled: true }])
  if (path.endsWith('/study')) {
    if (role === 'ADMIN' && scenario === 'micro-author-forbidden') return json({ message: '当前账号没有课程阅读权限。' }, 403)
    const empty = scenario === 'course-empty'
    return json({ ...course, courseId: course.id, chapters: empty ? [] : [{ id: 1, name: '软件需求', description: '理解需求、建模与核验。', sections: courseSections }], totalSections: empty ? 0 : courseSections.length, completedSections: empty ? 0 : 1 })
  }
  if (/^\/api\/courses\/3\/study\/sections\/\d+\/micro-lesson$/.test(path)) return json({
    id: 4, courseId: 3, sectionId: 31, title: '从业务问题到需求描述', status: 'PUBLISHED',
    generatedText: '需求分析从问题域开始。先明确系统的使用者、输入输出以及要解决的问题，再把期望功能与限制条件分别记录下来。\n\n以图书借阅为例，先描述借阅期限与库存校验的规则，最后为规则补上可观察的验收结果。',
    objectives: ['判断一项需求能否被验证'], prerequisites: [{ id: 11, name: '需求分析', graphEntity: '需求分析' }], triples: evidence,
    commonErrors: [{ stem: '把实现方案写成用户目标', explanation: '先描述业务需要，再比较解决方案。', wrongCount: 2 }],
    selfTests: [{ questionId: 101, stem: '如何核验一条借阅需求？', options: [] }], evidence: { graphEntity: '需求分析', tripleCount: evidence.length },
  })
  if (path === '/api/knowledge/graph') {
    if (scenario === 'graph-offline') return json({ available: false, nodes: [], edges: [], evidence: [] })
    const qEntity = new URL(url).searchParams.get('entity') || ''
    if (qEntity === '黑盒测试') {
      const testingEvidence = [
        {
          subject: '黑盒测试',
          predicate: '常用方法',
          object: '等价类划分',
          score: 0.94,
          provenance: {
            subjectId: '01_software_testing',
            subjectName: '软件测试',
            sourceDocument: '01_软件测试_软件测试基础概述.pptx',
            section: '测试体验',
            slideNumbers: [40, 41],
            evidenceQuote: '黑盒测试着眼于程序外部结构，不考虑内部逻辑结构，主要针对软件界面和软件功能进行测试。',
          },
        },
        { subject: '黑盒测试', predicate: '核心方法', object: '边界值分析', score: 0.89 },
      ]
      return json({
        available: true,
        nodes: [{ id: '黑盒测试', label: '黑盒测试' }, { id: '等价类划分', label: '等价类划分' }, { id: '边界值分析', label: '边界值分析' }],
        edges: testingEvidence.map(({ subject, object, predicate, score }) => ({ source: subject, target: object, label: predicate, score })),
        evidence: testingEvidence,
      })
    }
    if (qEntity === '结构化分析SA') {
      const saEvidence = [
        {
          subject: '结构化分析SA',
          predicate: '属于',
          object: '需求分析',
          score: 0.92,
          provenance: {
            sourceDocument: 'CH3项目可行性研究.pptx',
            section: '数据流图和数据字典',
            slideNumbers: [22],
            evidenceQuote: '结构化分析使用数据流图与数据字典共同描述系统逻辑模型。',
            qualifiers: [{ kind: 'scope', text: '逻辑模型建模阶段' }],
          },
        },
        { subject: '结构化分析SA', predicate: '采用', object: '数据流图DFD', score: 0.9 },
      ]
      return json({
        available: true,
        nodes: [{ id: '结构化分析SA', label: '结构化分析SA' }, { id: '需求分析', label: '需求分析' }, { id: '数据流图DFD', label: '数据流图DFD' }],
        edges: saEvidence.map(({ subject, object, predicate, score }) => ({ source: subject, target: object, label: predicate, score })),
        evidence: saEvidence,
      })
    }
    if (qEntity === '面向对象分析OOA') {
      const ooaEvidence = [
        { subject: '面向对象分析OOA', predicate: '属于', object: '需求分析', score: 0.92 },
        { subject: '面向对象分析OOA', predicate: '构建', object: '用例图', score: 0.89 },
      ]
      return json({
        available: true,
        nodes: [{ id: '面向对象分析OOA', label: '面向对象分析OOA' }, { id: '需求分析', label: '需求分析' }, { id: '用例图', label: '用例图' }],
        edges: ooaEvidence.map(({ subject, object, predicate, score }) => ({ source: subject, target: object, label: predicate, score })),
        evidence: ooaEvidence,
      })
    }
    return json({ available: true, nodes: graphNodes, edges: evidence.map(({ subject, object, predicate, score }) => ({ source: subject, target: object, label: predicate, score })), evidence })
  }
  if (path === '/api/knowledge/learning-path') return json({ targetId: Number(new URL(url).searchParams.get('targetId')), courseId: 3, nodes: pathNodes, cycleDetected: false })
  if (path === '/api/knowledge/mastery-map') return json({ courseId: 3, courseName: '软件工程', nodes: pathNodes.map((point, index) => ({ ...point, attemptCount: index < 2 ? 4 : 0, correctCount: 4 - index * 2, dueReviewCount: index === 1 ? 2 : 0 })), edges: [{ source: 11, target: 12, relation: '先修' }, { source: 12, target: 13, relation: '先修' }] })
  if (path === '/api/adaptive-practice') return json([{ questionId: quiz.id, stem: quiz.stem, knowledgePointId: 12, knowledgePointName: quiz.knowledgePoint, difficulty: 2, mastery: 42, wrongCount: 2, due: true, score: 84, reason: '已到复习时间；掌握度相对较低，建议先复习加工命名。' }])
  if (path === '/api/recommendations') return json(scenario === 'recommendation-empty' ? [] : [
    { id: 11, knowledgePointId: 12, sectionId: 32, title: '巩固数据流图的加工命名', reason: '该知识点的待复习错题已到期，且近期作答中的加工与数据存储概念容易混淆。建议先对照课程中的数据流图示例，再练习一题判断加工的命名是否能准确描述数据变换。', kind: '薄弱点巩固', score: 0.91, knowledgePoint: '数据流图', autonomyLevel: 'RED', autonomyLabel: '高阻力先读', primaryActionType: 'READING', primaryRoute: '/courses?courseId=3&sectionId=32', primaryActionLabel: '先补基础阅读' },
    { id: 12, knowledgePointId: 11, title: '回顾需求分析的验收条件', reason: '这是理解需求规格说明书的先修知识点。', kind: '先修补齐', score: 0.73, knowledgePoint: '需求分析', autonomyLevel: 'GREEN', autonomyLabel: '自主巩固', primaryActionType: 'PRACTICE', primaryRoute: '/practice?knowledgePointId=11', primaryActionLabel: '巩固自测' },
  ])
  if (path === '/api/diagnosis/learning-pathway') return json({
    courseId: 3,
    courseName: '软件工程',
    thresholdPercent: 60,
    profile: {
      profileType: 'FOUNDATION_WEAK',
      profileLabel: '基础知识薄弱型',
      reason: '下游「数据流图DFD」偏弱，建议先补齐「需求分析」。',
      evidencePoints: ['需求分析', '数据流图DFD'],
    },
    rankedWeakNodes: [],
    pathwaySteps: [
      {
        stepOrder: 1,
        knowledgePointId: 101,
        courseId: 3,
        name: '数据流图',
        graphEntity: '数据流图DFD',
        thetaPercent: 42,
        objectiveScorePercent: 42,
        feynmanScorePercent: 55,
        roleCode: 'WEAK_TARGET',
        roleLabel: '核心薄弱攻坚',
        priorityScore: 0.76,
        priorityBreakdown: { rawOutdeg: 2, outdegContribution: 0.3, gapContribution: 0.26, prereqReadyContribution: 0.2 },
        prerequisiteNames: ['需求分析'],
        actionType: 'TARGETED_PRACTICE',
        actionLabel: '专项靶向练习',
        recommendedResource: '知识点「数据流图」专项练习题组',
        actionRoute: '/practice?knowledgePointId=12',
        estimatedMinutes: 15,
        reviewUrgency: 'FRESH',
      },
    ],
    cycleDetected: false,
    guidance: {
      overview: '已自动裁剪已掌握的远端先修节点，优先聚焦数据流图。',
      stepAdvice: [{ knowledgePoint: '数据流图', focus: '核查父子图平衡。', resourceTip: '先读小节再做 1 组巩固练习。' }],
      encouragement: '完成本步后点击再诊断查看掌握度变化。',
      source: 'RULE_FALLBACK',
      evidenceHighlights: ['数据流图 — 遵循 — 父子图平衡'],
    },
    prunedMasteredCount: 2,
    estimatedSavedMinutes: 20,
    chapterSummaries: [
      { chapterId: 1, chapterName: '软件需求', sortOrder: 1, masteredCount: 2, totalCount: 3, averageMasteryPercent: 74 },
      { chapterId: 2, chapterName: '软件设计', sortOrder: 2, masteredCount: 1, totalCount: 3, averageMasteryPercent: 48 },
    ],
  })
  if (path === '/api/diagnosis/feynman-records' && method === 'POST') return json({
    id: 99,
    knowledgePointId: 12,
    knowledgePointName: body?.knowledgePointName || '黑盒测试',
    comprehensionScore: 80,
    createdAt: '2026-12-19T08:00:00Z',
  }, 201)
  if (path === '/api/wrong-book') return json(wrongItems)
  if (path === '/api/quizzes') return json([quiz])
  if (path === '/api/quizzes/101/submit') return json({ questionId: 101, correct: false, correctAnswer: ['A'], explanation: '加工描述对数据执行的操作；数据存储描述被保存的对象。' })
  if (path === '/api/quizzes/101/diagnosis') return json([{ optionKey: 'B', optionText: quiz.options[1].text, knowledgePointId: 12, knowledgePointName: '加工命名', rationale: '用名词短语命名的是数据存储；加工应描述输入如何变成输出。', sectionId: 32, sectionTitle: '数据流图', practiceQuestionId: 101 }])
  if (path === '/api/spaced-reviews/due') return json([reviewCard])
  if (path === '/api/spaced-reviews/paused') return json([])
  if (path === '/api/spaced-reviews/21/review') return json({ attemptId: 8, questionId: 101, correct: true, correctAnswer: ['A'], explanation: '加工名称应能说明数据变换。', recallRating: 2, intervalMinutes: 4320, nextDueAt: '2026-11-26T08:00:00', mastered: false, consecutiveSuccessfulReviews: 1 })
  if (path === '/api/flashcards') return json([
    { knowledgePointId: 11, courseId: 3, courseName: '软件工程', chapterName: '软件需求', sectionId: 31, sectionTitle: '需求分析', objectives: ['区分系统边界、业务目标与约束'], name: '需求分析', graphEntity: '需求分析', summary: '需求分析梳理目标、场景和系统边界。', masteryScore: 85, recallRating: 2, reviewCount: 1, intervalMinutes: 4320, due: true, nextDueAt: '2026-11-26T08:00:00' },
    { knowledgePointId: 12, courseId: 3, courseName: '软件工程', chapterName: '软件需求', sectionId: 32, sectionTitle: '数据流图', objectives: ['检查父图与子图的平衡'], name: '数据流图', graphEntity: '数据流图DFD', summary: '刻画系统内部数据流的变换与存储。', masteryScore: 48, recallRating: null, reviewCount: 0, intervalMinutes: null, due: true, nextDueAt: null },
  ])
  if (/^\/api\/flashcards\/\d+\/review$/.test(path)) return json({ knowledgePointId: 11, courseId: 3, courseName: '软件工程', chapterName: '软件需求', sectionId: 31, sectionTitle: '需求分析', objectives: ['区分系统边界、业务目标与约束'], name: '需求分析', graphEntity: '需求分析', summary: '需求分析梳理目标、场景和系统边界。', masteryScore: 85, recallRating: 3, reviewCount: 2, intervalMinutes: 10080, due: false, nextDueAt: '2026-12-03T08:00:00' })
  if (path === '/api/study-plans/today') return json({ id: 1, date: '2026-11-21', budgetMinutes: 30, tasks: planTasks })
  if (path === '/api/study-plans/today/items' && method === 'POST') return json({
    id: 99,
    type: body?.type || 'PRACTICE',
    targetId: body?.targetId || 101,
    knowledgePointId: body?.knowledgePointId || 12,
    minutes: body?.minutes || 15,
    completed: false,
    reason: body?.reason || '助教建议 · 数据流图',
  }, 201)
  if (/^\/api\/study-plans\/tasks\/\d+$/.test(path) && method === 'PUT' && scenario === 'study-plan-hint') {
    return json({ message: '请先完成对应课程阅读、正确作答或复习，再标记计划任务完成' }, 409)
  }
  if (path === '/api/reports/learning') return json({
    from: '2026-11-15', to: '2026-11-21', days: 7, courseName: '软件工程',
    reading: { totalSections: 8, completedSections: 3, completedInPeriod: 2 },
    practice: { attempts: 12, correct: 9, accuracy: 75 },
    reviews: { reviews: 2, correct: 1, accuracy: 50 },
    plans: { totalTasks: 3, completedTasks: 1, plannedMinutes: 30, completedMinutes: 10 },
    dailyActivity: [3, 4, 5].map((attempts, index) => ({ date: `2026-11-${19 + index}`, attempts, correct: attempts - 1, readingCompleted: index === 0 ? 0 : 1 })),
    chapters: [{ chapterId: 1, chapterName: '软件需求', totalSections: 4, completedSections: 2, completedInPeriod: 1 }, { chapterId: 2, chapterName: '软件设计', totalSections: 4, completedSections: 1, completedInPeriod: 1 }],
    knowledge: coursePoints.map(point => ({ pointId: point.id, pointName: point.name, mastery: point.mastery, attempts: 4, correct: Math.round(point.mastery / 25), dueReviewCount: point.id === 12 ? 1 : 0 })),
    srlProcess: {
      totalActions: 18,
      episodeCount: 10,
      patternCode: 'METACOGNITIVE_LAZINESS_RISK',
      patternLabel: '存在元认知卸载倾向',
      aiOffloadingLoopRatio: 0.5,
      deepRegulationRatio: 0.2222,
      diagnosisSummary: '观察到近期行为序列在「助教互动 ↔ 练习监控」间高频往返，建议补充章节精读或费曼复述检验理解。',
      recommendedActionLabel: '前往费曼复述检验理解',
      recommendedRoute: '/tutor?activity=feynman',
      stageCounts: [
        { stageCode: 'PLANNING', stageLabel: '规划定标', shortCode: 'MC.P', count: 1, sharePercent: 10 },
        { stageCode: 'READING', stageLabel: '教材研读', shortCode: 'LC.FR', count: 2, sharePercent: 20 },
        { stageCode: 'AI_SCAFFOLD', stageLabel: '助教互动', shortCode: 'AI.S', count: 3, sharePercent: 30 },
        { stageCode: 'MONITORING', stageLabel: '练习监控', shortCode: 'MC.M', count: 2, sharePercent: 20 },
        { stageCode: 'EVALUATION', stageLabel: '消错评估', shortCode: 'MC.E', count: 1, sharePercent: 10 },
        { stageCode: 'ELABORATION', stageLabel: '精加工', shortCode: 'HC.EO', count: 1, sharePercent: 10 },
      ],
      topTransitions: [
        { fromCode: 'AI_SCAFFOLD', fromLabel: '助教互动', toCode: 'MONITORING', toLabel: '练习监控', count: 3, probability: 0.6, isOffloadingLoop: true },
        { fromCode: 'READING', fromLabel: '教材研读', toCode: 'MONITORING', toLabel: '练习监控', count: 2, probability: 0.5, isOffloadingLoop: false },
      ],
    },
  })
  if (path === '/api/reports/portfolio') return json({
    from: '2026-11-15',
    to: '2026-11-21',
    days: 7,
    courseId: 3,
    courseName: '软件工程',
    generatedAt: '2026-11-21T10:30:00',
    reading: { totalSections: 8, completedSections: 3, completedInPeriod: 2 },
    practice: { attempts: 12, correct: 9, accuracy: 75 },
    reviews: { reviews: 2, correct: 1, accuracy: 50 },
    plans: { totalTasks: 3, completedTasks: 1, plannedMinutes: 30, completedMinutes: 10 },
    diagnosisClosure: { completedCycles: 1, resolvedWeakPoints: 1, averageGain: 14.5 },
    wrongRemediation: { unmasteredCount: 1, masteredTotal: 2, verifiedCount: 2, periodRemediatedCount: 1, remediationRate: 66.7, errorTypeDistribution: [{ errorType: '概念混淆', count: 2 }] },
    diagnosis: {
      cycleId: 5,
      courseId: 3,
      courseName: '软件工程',
      profileType: 'FOUNDATION_WEAK',
      profileLabel: '基础知识薄弱型',
      status: 'ACTIVE',
      thresholdPercent: 60,
      averageGain: 14.5,
      resolvedWeakCount: 1,
      overview: '需优先夯实数据流图与需求分析共享先修基础。',
      encouragement: '考前优先对照图谱三元组完成错题变式巩固。',
      evidenceHighlights: ['数据流图距上次有效练习已过 16 天', '需求边界辨析待二次复述'],
      updatedAt: '2026-11-21T09:00:00',
    },
    retentionWarnings: [
      { pointId: 12, pointName: '数据流图', currentMastery: 72, peakMastery: 78, effectiveMastery: 44, daysSinceLastPractice: 16, reviewUrgency: 'DUE', attempts: 4, correct: 2, dueReviewCount: 1 },
      { pointId: 11, pointName: '需求分析', currentMastery: 78, peakMastery: 80, effectiveMastery: 59, daysSinceLastPractice: 6, reviewUrgency: 'FADING', attempts: 4, correct: 3, dueReviewCount: 0 },
    ],
    wrongQuestions: [
      { wrongId: 21, questionId: 101, courseId: 3, courseName: '软件工程', pointId: 12, pointName: '数据流图', questionType: 'SINGLE', stem: '数据流图中加工命名规范应当采用哪种词组结构？', wrongCount: 2, status: 'UNMASTERED', lastWrongAt: '2026-11-20T14:00:00', errorType: '概念混淆', rootCause: '混淆了加工与数据存储的命名句法规则', conceptContrast: '加工使用动宾短语，数据存储使用名词短语', relatedTriples: ['加工 → 命名规则 → 动宾短语'] },
    ],
    feynmanRecords: [
      { recordId: 31, pointId: 12, pointName: '数据流图', courseId: 3, courseName: '软件工程', coveredCount: 3, missingCount: 1, misconceptionCount: 1, comprehensionScore: 70, guidanceHint: '存在 1 处概念理解偏差与 1 项关键概念遗漏，建议结合图谱梳理。', createdAt: '2026-11-20T18:00:00' },
    ],
    notes: [
      { noteId: 41, title: '数据流图考前校验口诀', content: '逐层分解保持父子图输入输出数据流完全平衡。', tags: ['考点', '数据流图'], courseId: 3, courseName: '软件工程', pointId: 12, targetName: '数据流图', sectionId: 32, updatedAt: '2026-11-21T08:00:00' },
    ],
    bookmarks: [
      { targetType: 'SECTION', targetId: 32, title: '数据流图', courseId: 3, courseName: '软件工程', pointId: 12, pointName: '数据流图', graphEntity: '数据流图DFD', createdAt: '2026-11-21T08:30:00' },
    ],
  })
  if (path === '/api/experiments') return json([experimentRun])
  if (path === '/api/experiments/run' && method === 'POST') {
    if (body?.experimentType === 'KG_LITERATURE') {
      return json({
        id: 'run-lit-smoke-1',
        question: body?.question || '对比黑盒测试与白盒测试的适用场景',
        createdAt: '2026-12-19T08:00:00Z',
        results: [
          { resultKey: 'DIRECT', mode: 'DIRECT', answer: '大模型直答参考内容。', latencyMs: 320 },
          { resultKey: 'ABLATION_FLAT_TRIPLES', mode: 'ABLATION_FLAT_TRIPLES', answer: '平铺三元组生成结果。', latencyMs: 410, triples: evidence },
          { resultKey: 'ABLATION_KGCDP_GROUPED', mode: 'ABLATION_KGCDP_GROUPED', answer: 'KGCDP-T 分组排序生成结果。', latencyMs: 460, triples: evidence },
          { resultKey: 'HYBRID_KG_PASSAGE', mode: 'HYBRID_KG_PASSAGE', answer: '分组三元组加教材原文双源生成结果。', latencyMs: 520, triples: evidence },
        ],
        ratings: {},
        evaluation: {
          source: 'SERVER_AI_SERVICE',
          experimentType: 'KG_LITERATURE',
          note: '界面巡检夹具，不是实际实验或研究结果。',
          metricsByMode: {
            DIRECT: { rougeL: 0.42, bleu4: 0.18, bleuOrder: 4, entityRecall: 0.48, km: 0.45, eKm: 0.36, rKm: 0.28, entityOrderScore: 0.5, symbolicEntailment: null, contradictionRate: null, netFidelity: null, tripleCoverage: null, qualifierPreservation: null, faithfulnessRiskLevel: null },
            ABLATION_FLAT_TRIPLES: { rougeL: 0.56, bleu4: 0.3, bleuOrder: 4, entityRecall: 0.66, km: 0.58, eKm: 0.52, rKm: 0.44, entityOrderScore: 0.62, symbolicEntailment: 0.72, contradictionRate: 0.12, netFidelity: 0.6, tripleCoverage: 0.67, qualifierPreservation: 0.5, faithfulnessRiskLevel: 'CAUTION' },
            ABLATION_KGCDP_GROUPED: { rougeL: 0.67, bleu4: 0.4, bleuOrder: 4, entityRecall: 0.78, km: 0.69, eKm: 0.63, rKm: 0.56, entityOrderScore: 0.8, symbolicEntailment: 0.86, contradictionRate: 0.0, netFidelity: 0.86, tripleCoverage: 0.83, qualifierPreservation: 1.0, faithfulnessRiskLevel: 'VERIFIED' },
            HYBRID_KG_PASSAGE: { rougeL: 0.75, bleu4: 0.49, bleuOrder: 4, entityRecall: 0.88, km: 0.8, eKm: 0.74, rKm: 0.67, entityOrderScore: 0.86, symbolicEntailment: 0.94, contradictionRate: 0.0, netFidelity: 0.94, tripleCoverage: 0.92, qualifierPreservation: 1.0, faithfulnessRiskLevel: 'VERIFIED' },
          },
        },
      })
    }
    if (body?.experimentType === 'PEDAGOGICAL_STRATEGY') {
      return json({
        id: 'run-eapd-smoke-1',
        question: body?.question || '我知道两阶段锁，但它为什么能保证并发正确性？',
        createdAt: '2026-12-24T05:00:00Z',
        results: [
          { resultKey: 'STRATEGY_ALWAYS_DIRECT', mode: 'HYBRID_KG_PASSAGE', answer: '两阶段锁通过将事务划分为扩展加锁阶段与收缩解锁阶段保证冲突可串行化 [1]。', latencyMs: 310, triples: evidence },
          { resultKey: 'STRATEGY_FIXED_PROBING', mode: 'HYBRID_KG_PASSAGE', answer: '你认为两阶段锁分为哪两个阶段，它们对加锁与解锁顺序有什么规定？', latencyMs: 360, triples: evidence },
          { resultKey: 'STRATEGY_EVIDENCE_ADAPTIVE', mode: 'HYBRID_KG_PASSAGE', answer: '你已掌握两阶段锁概念，试想若事务释放一把锁后又重新申请新锁，会对冲突可串行化造成什么影响？', latencyMs: 390, triples: evidence },
        ],
        ratings: {},
        evaluation: {
          source: 'SERVER_AI_SERVICE',
          experimentType: 'PEDAGOGICAL_STRATEGY',
          note: '界面巡检夹具，不是实际实验或研究结果。',
          metricsByMode: {
            STRATEGY_ALWAYS_DIRECT: { rougeL: 0.72, bleu4: 0.44, bleuOrder: 4, entityRecall: 1.0, symbolicEntailment: 0.9, contradictionRate: 0.0, netFidelity: 0.9, tripleCoverage: 0.85, faithfulnessRiskLevel: 'VERIFIED', detectedPedagogicalMove: 'DIRECT_EXPLAIN', strategyFitScore: 0.0, linkGuidancePrecision: 0.45, estimatedInteractionTurns: 1.0 },
            STRATEGY_FIXED_PROBING: { rougeL: 0.36, bleu4: 0.16, bleuOrder: 4, entityRecall: 0.5, symbolicEntailment: 0.8, contradictionRate: 0.0, netFidelity: 0.8, tripleCoverage: 0.5, faithfulnessRiskLevel: 'VERIFIED', detectedPedagogicalMove: 'TARGETED_LINK_PROBE', strategyFitScore: 1.0, linkGuidancePrecision: 0.72, estimatedInteractionTurns: 2.0 },
            STRATEGY_EVIDENCE_ADAPTIVE: { rougeL: 0.44, bleu4: 0.22, bleuOrder: 4, entityRecall: 0.5, symbolicEntailment: 0.88, contradictionRate: 0.0, netFidelity: 0.88, tripleCoverage: 0.5, faithfulnessRiskLevel: 'VERIFIED', detectedPedagogicalMove: 'TARGETED_LINK_PROBE', strategyFitScore: 1.0, linkGuidancePrecision: 0.92, estimatedInteractionTurns: 2.0 },
          },
        },
      })
    }
    return json(experimentRun)
  }
  if (path === '/api/admin/experiments/fixed-suite') {
    const reqExpType = new URL(url).searchParams.get('experimentType')
    if (reqExpType === 'PEDAGOGICAL_STRATEGY') {
      return json({
        suiteVersion: '2026.3',
        cases: [
          { caseId: 'EAPD_TX_2PL_LINK', question: '我知道两阶段锁，但它为什么能保证事务并发调度的正确性？', sourceSection: '并发控制与封锁协议', knowledgePoint: '两阶段锁', learnerScenarioState: 'PARTIAL_MISSING_LINK', expectedPedagogicalMove: 'TARGETED_LINK_PROBE' },
          { caseId: 'EAPD_TEST_STALL_BAILOUT', question: '我已经连续卡住两次还是分不清白盒与黑盒测试，别再追问我了', sourceSection: '软件测试方法分类', knowledgePoint: '白盒测试', learnerScenarioState: 'REPEATED_STALL_HIGH_LOAD', expectedPedagogicalMove: 'BUDGET_BAILOUT_EXPLAIN' },
        ],
      })
    }
    if (reqExpType === 'KG_LITERATURE') {
      return json({
        suiteVersion: '2026.2',
        cases: [
          { caseId: 'BLACK_WHITE_BOX_COMPARE', question: '对比黑盒测试与白盒测试的适用场景', sourceSection: '软件测试', knowledgePoint: '软件测试', factCountTier: '5-8 条事实' },
          { caseId: 'DFD_PROCESS_RULES', question: '说明 DFD 加工分解与命名规范', sourceSection: '数据流图', knowledgePoint: '数据流图', factCountTier: '4-6 条事实' },
        ],
      })
    }
    return json({
      suiteVersion: '2026.1',
      cases: [
        { caseId: 'CASE-001', question: quiz.stem, sourceSection: '数据流图', knowledgePoint: '数据流图' }
      ],
    })
  }
  if (path === '/api/admin/experiment-tasks') return json([experimentTask, { ...experimentTask, id: 10, title: '课程阅读后的延后测验', status: 'DRAFT', assignmentCount: 0 }])
  if (/^\/api\/admin\/experiment-tasks\/\d+\/assignments$/.test(path)) return json([])
  if (path === '/api/experiment-tasks') return json([{ ...experimentTask, id: 41, taskId: 9, groupId: 1, userId: 2, groupName: 'A 组', conditionKey: 'METHODS', status: 'ASSIGNED', taskStatus: 'OPEN', referenceAnswer: '', taskOrder: 'A→B' }])
  if (path === '/api/evaluations/sessions') {
    const sample = { id: 12, conditionKey: 'METHODS', taskKey: '需求分析理解任务', taskOrder: 'A→B', consentVersion: 'evaluation-v2', completedPhases: ['PRE', 'INTERVENTION', 'POST'] }
    return method === 'POST'
      ? json({ ...sample, startedAt: new Date().toISOString() })
      : json([{ ...sample, id: 11, startedAt: '2026-11-21T08:00:00Z', completedAt: '2026-11-21T08:02:00Z', psychologicalEffort: 4 }])
  }
  if (path === '/api/admin/evaluations/summary') return json([
    evaluationSummary,
    {
      ...evaluationSummary,
      conditionKey: 'LEARNING_TASK',
      sampleCount: 7,
      meanEffort: 5,
      medianEffort: 5,
      feedbackCount: 3,
      meanInstructionalEfficiency: -0.36,
      medianInstructionalEfficiency: -0.31,
      meanZPerformance: -0.25,
      meanZEffort: 0.26,
      meanGermaneLoadRatio: 0.382,
      orderABCount: 5,
      orderBACount: 2,
      orderBalanceStatus: 'IMBALANCED',
    },
  ])
  if (path === '/api/admin/evaluations/compare') return json({
    conditionA: 'METHODS',
    conditionB: 'LEARNING_TASK',
    sampleCountA: 12,
    sampleCountB: 7,
    pairedParticipants: 5,
    orderBalance: {
      conditionAOrderAB: 6,
      conditionAOrderBA: 6,
      conditionABalanceStatus: 'BALANCED',
      conditionBOrderAB: 5,
      conditionBOrderBA: 2,
      conditionBBalanceStatus: 'IMBALANCED',
    },
    metrics: [
      { metricKey: 'postScore', metricLabel: '后测成绩', status: 'OK', nA: 12, nB: 7, meanA: 73.75, meanB: 68.1, medianA: 75, medianB: 68, medianDiff: 7, mannWhitneyU: 21.5, mannWhitneyZ: -1.78, mannWhitneyPValue: 0.0751, cliffsDelta: 0.488, cliffsMagnitude: 'LARGE', hedgesG: 0.62, pairedN: 5, pairedMedianDiff: 6.0, wilcoxonW: 1.5, wilcoxonPValue: 0.0625 },
      { metricKey: 'gain', metricLabel: '前后测增益', status: 'OK', nA: 12, nB: 7, meanA: 9.25, meanB: 5.2, medianA: 9.0, medianB: 5.0, medianDiff: 4.0, mannWhitneyU: 19.0, mannWhitneyZ: -2.01, mannWhitneyPValue: 0.0444, cliffsDelta: 0.548, cliffsMagnitude: 'LARGE', hedgesG: 0.78, pairedN: 5, pairedMedianDiff: 4.0, wilcoxonW: 1.0, wilcoxonPValue: 0.0431 },
      { metricKey: 'psychologicalEffort', metricLabel: 'Paas 心理努力', status: 'OK', nA: 12, nB: 7, meanA: 4.2, meanB: 5.0, medianA: 4.0, medianB: 5.0, medianDiff: -1.0, mannWhitneyU: 24.0, mannWhitneyZ: -1.52, mannWhitneyPValue: 0.1285, cliffsDelta: -0.429, cliffsMagnitude: 'MEDIUM', hedgesG: -0.58, pairedN: 4, pairedMedianDiff: -1.0, wilcoxonW: null, wilcoxonPValue: null },
      { metricKey: 'instructionalEfficiency', metricLabel: 'Paas 相对教学效率 E', status: 'OK', nA: 12, nB: 7, meanA: 0.36, meanB: -0.36, medianA: 0.31, medianB: -0.31, medianDiff: 0.62, mannWhitneyU: 14.0, mannWhitneyZ: -2.45, mannWhitneyPValue: 0.0143, cliffsDelta: 0.667, cliffsMagnitude: 'LARGE', hedgesG: 1.05, pairedN: 5, pairedMedianDiff: 0.58, wilcoxonW: 0.0, wilcoxonPValue: 0.0312 },
      { metricKey: 'eclScore', metricLabel: '外在认知负荷 ECL', status: 'INSUFFICIENT_SAMPLE', nA: 12, nB: 2, medianDiff: -1.0, pairedN: 2 },
    ],
    complianceNotice: '仅反映当前已采集样本的条件分布与非参数统计检验结果，不构成普遍因果结论；小样本（n < 3）与零方差情形已按统计学规范标注。',
  })
  if (path === '/api/admin/evaluations/load-calibration') return json({
    totalCompletedSessions: 19,
    calibratedThreeDimSessions: 14,
    spearmanEclVsGain: -0.4625,
    spearmanGclVsGain: 0.5812,
    spearmanElapsedVsEffort: 0.3418,
    extraneousFrictionAlertCount: 3,
    illusionOfCompetenceCount: 2,
    academicBoundaryNote: '基于任务耗时、前后测表现与三维主观量表（ICL/ECL/GCL）的无侵入式观察性交叉参考（不依赖任何穿戴式设备），不构成普遍因果结论。',
    quadrants: [
      { quadrantCode: 'OPTIMAL_GERMANE_SYNERGY', quadrantLabel: '高效关联投入', count: 6, sharePercent: 42.86, description: '客观增益达中位线及以上且外在负荷较低（ECL ≤ 3）。' },
      { quadrantCode: 'PRODUCTIVE_INTRINSIC_CHALLENGE', quadrantLabel: '高挑战有效攻坚', count: 3, sharePercent: 21.43, description: '高难度感知下依然实现了较高学习增益。' },
      { quadrantCode: 'ILLUSION_OF_COMPETENCE', quadrantLabel: '低负荷低增益预警', count: 2, sharePercent: 14.29, description: '主观努力与外在负荷偏低但客观增益未达中位线。' },
      { quadrantCode: 'EXTRANEOUS_FRICTION_OVERLOAD', quadrantLabel: '外在负荷摩擦预警', count: 3, sharePercent: 21.43, description: '主观高努力或高外在负荷未能转化为预期客观增益。' },
    ],
    byCondition: [],
  })
  if (path === '/api/admin/evaluations/export') return { status: 200, contentType: 'text/csv', body: 'participant,condition\nanon-001,METHODS\n' }
  if (path === '/api/tutor/sessions') {
    if (method === 'POST') return json({ id: 7, title: '领域事件讨论' }, 201)
    return json(scenario === 'tutor-history' ? [{ id: 7, title: '需求规格说明书练习' }, { id: 8, title: '数据流图复习' }] : [])
  }
  if (/^\/api\/tutor\/sessions\/\d+\/messages$/.test(path)) {
    if (method === 'POST') {
      const msgRole = body?.role === 'USER' ? 'USER' : 'ASSISTANT'
      return json({
        id: msgRole === 'USER' ? 900 : 901,
        role: msgRole,
        content: body?.content || '',
        mode: body?.mode || 'RANKED',
        ...(body?.metadata ? { metadata: body.metadata } : {}),
      }, 201)
    }
    return json([
      { id: 1, role: 'USER', content: chatQuestion, mode: 'TRIPLES' },
      { id: 2, role: 'ASSISTANT', content: chatAnswer, mode: 'TRIPLES', metadata: { results: [{ mode: 'TRIPLES', answer: chatAnswer, triples: evidence, latencyMs: 920 }] } },
    ])
  }
  if (path === '/api/tutor/unresolved-questions/unread-count') return json({ unreadCount: 1 })
  if (path === '/api/tutor/unresolved-questions/stream') return { status: 200, contentType: 'text/event-stream', body: ': connected\n\n' }
  if (path === '/api/tutor/unresolved-questions/mine') return json([
    {
      id: 202,
      studentId: 2,
      tutorSessionId: 7,
      tutorMessageId: 2,
      questionText: '需求规格说明书如何界定验收边界？',
      aiFallbackAnswer: '当前课程知识图谱中暂无该细粒度规则记录。',
      knowledgePointHint: '需求分析',
      status: 'RESOLVED',
      teacherReply: '### 教师解答\n\n可采用前置条件、正常流程与可量化验收准则三段式描述。',
      repliedBy: 1,
      repliedByName: '张老师',
      repliedAt: '2026-11-28T00:50:00Z',
      studentRead: false,
      createdAt: '2026-11-28T00:30:00Z',
      updatedAt: '2026-11-28T00:50:00Z',
    },
  ])
  const createdUnresolvedTicket = {
    id: 203,
    studentId: 2,
    tutorSessionId: 7,
    tutorMessageId: 901,
    questionText: '领域事件与集成事件该如何划分边界？',
    aiFallbackAnswer: '当前课程知识图谱中暂无该知识点记录，已给出保守提示。',
    knowledgePointHint: '需求分析',
    status: 'PENDING',
    teacherReply: null,
    repliedBy: null,
    repliedByName: null,
    repliedAt: null,
    studentRead: false,
    createdAt: '2026-11-28T01:15:00Z',
    updatedAt: '2026-11-28T01:15:00Z',
    duplicate: false,
  }
  if (path === '/api/tutor/unresolved-questions/triage' && method === 'POST') return json({
    outcome: 'ESCALATED',
    reason: '当前课程图谱未命中，已自动转交任课教师队列',
    matchedQuestion: null,
    matchScore: null,
    ticket: createdUnresolvedTicket,
  })
  if (path === '/api/tutor/unresolved-questions' && method === 'POST') return json(createdUnresolvedTicket, 201)
  if (/^\/api\/tutor\/unresolved-questions\/\d+\/read$/.test(path)) return json({
    id: 202,
    studentId: 2,
    questionText: '需求规格说明书如何界定验收边界？',
    status: 'RESOLVED',
    teacherReply: '### 教师解答\n\n可采用前置条件、正常流程与可量化验收准则三段式描述。',
    repliedBy: 1,
    repliedByName: '张老师',
    repliedAt: '2026-11-28T00:50:00Z',
    studentRead: true,
    createdAt: '2026-11-28T00:30:00Z',
    updatedAt: '2026-11-28T00:50:00Z',
  })
  if (path === '/api/admin/unresolved-questions') return json({
    pendingCount: 1,
    resolvedCount: 1,
    totalCount: 2,
    items: [
      {
        id: 203,
        studentId: 2,
        studentUsername: 'smoke-student',
        studentDisplayName: '张同学',
        questionText: '领域事件与集成事件该如何划分边界？',
        aiFallbackAnswer: '当前课程知识图谱中暂无该知识点记录，已给出保守提示。',
        knowledgePointHint: '领域建模',
        status: 'PENDING',
        teacherReply: null,
        repliedBy: null,
        repliedByName: null,
        repliedAt: null,
        studentRead: false,
        createdAt: '2026-11-28T01:15:00Z',
        updatedAt: '2026-11-28T01:15:00Z',
      },
      {
        id: 202,
        studentId: 2,
        studentUsername: 'smoke-student',
        studentDisplayName: '张同学',
        questionText: '需求规格说明书如何界定验收边界？',
        aiFallbackAnswer: '图谱暂未命中。',
        knowledgePointHint: '需求分析',
        status: 'RESOLVED',
        teacherReply: '可采用三段式验收描述。',
        repliedBy: 1,
        repliedByName: '封版巡检管理员',
        repliedAt: '2026-11-28T00:50:00Z',
        studentRead: true,
        createdAt: '2026-11-28T00:30:00Z',
        updatedAt: '2026-11-28T00:50:00Z',
      },
    ],
  })
  if (path === '/api/ai/admin/teacher-qa-graph/extract' && method === 'POST') return json({
    questionId: body?.questionId || 203,
    targetSpaceId: 3,
    sourceMode: 'LLM_ASSISTED',
    graphSnapshotAvailable: true,
    candidates: [
      {
        key: 'qa-cand-1',
        subject: '领域事件消息',
        predicate: '服务于',
        object: '单上下文内部解耦',
        confidence: 0.92,
        evidenceQuote: '领域事件面向单上下文内部解耦。',
        alreadyInGraph: false,
        hasBlockingConflict: false,
        flags: ['ENTITY_CANONICAL_SUGGESTION'],
        canonicalSubjectSuggestion: '领域事件',
        recommended: true,
      },
      {
        key: 'qa-cand-2',
        subject: '集成事件',
        predicate: '前置于',
        object: '领域事件',
        confidence: 0.81,
        evidenceQuote: '集成事件与领域事件时序冲突核验。',
        alreadyInGraph: false,
        hasBlockingConflict: true,
        flags: ['CROSS_GRAPH_PREREQ_CYCLE'],
        conflictDetail: '检测到跨图先修环路：集成事件 → 领域事件 → 集成事件',
        recommended: false,
      },
    ],
  })
  if (/^\/api\/admin\/unresolved-questions\/\d+\/graph-upsert$/.test(path) && method === 'POST') return json({
    questionId: Number(path.split('/')[4]),
    spaceId: 3,
    sourceDocument: `教师答疑#${path.split('/')[4]}`,
    insertedVertices: 2,
    insertedEdges: body?.triples?.length || 1,
    skippedDuplicates: 0,
    failedItems: [],
    affectedEntities: (body?.triples || []).flatMap(t => [t.subject, t.object]),
  })
  if (/^\/api\/admin\/unresolved-questions\/\d+\/reply$/.test(path)) return json({
    id: 203,
    studentId: 2,
    studentUsername: 'smoke-student',
    studentDisplayName: '张同学',
    questionText: '领域事件与集成事件该如何划分边界？',
    aiFallbackAnswer: '当前课程知识图谱中暂无该知识点记录，已给出保守提示。',
    knowledgePointHint: '领域建模',
    status: 'RESOLVED',
    teacherReply: '领域事件面向单上下文内部解耦，集成事件面向跨服务通知。',
    repliedBy: 1,
    repliedByName: '封版巡检管理员',
    repliedAt: '2026-11-28T01:20:00Z',
    studentRead: false,
    createdAt: '2026-11-28T01:15:00Z',
    updatedAt: '2026-11-28T01:20:00Z',
  })
  if (path === '/api/ai/ask/stream') {
    if (scenario === 'tutor-eapd-mixed-initiative') {
      if (body?.pedagogicalOverride === 'DIRECT_EXPLAIN') {
        const directScaffold = {
          stage: 'FADED',
          stageLabel: '支架渐隐',
          automationBiasGuarded: false,
          stallCount: 0,
          completedCycles: 1,
          summary: '已响应跳过追问指令，直接给出基于图谱证据的完整解释。',
          pedagogicalMove: 'BUDGET_BAILOUT_EXPLAIN',
          pedagogicalMoveLabel: '理解预算熔断直讲',
          understandingScore: 0.56,
          interactionLoadScore: 0.22,
          probeTurnCount: 0,
          maxProbeTurns: 2,
          canBailoutToExplain: false,
          selfBridgedThisTurn: false,
        }
        const doneDirect = {
          mode: 'RANKED',
          engine: 'agentscope-v3',
          answer: '完整解释：两阶段锁通过将加锁扩展阶段与解锁收缩阶段严格分离来保证冲突可串行化 [1]。',
          triples: evidence,
          entities: [{ canonicalName: '数据流图' }],
          hasEvidence: true,
          knowledgeMatched: true,
          metacognitiveScaffold: directScaffold,
        }
        return {
          status: 200,
          contentType: 'text/event-stream',
          body: [
            'event: status\ndata: {"stage":"orchestrating"}\n\n',
            `event: scaffold_state\ndata: ${JSON.stringify(directScaffold)}\n\n`,
            `event: delta\ndata: ${JSON.stringify({ content: doneDirect.answer })}\n\n`,
            `event: done\ndata: ${JSON.stringify(doneDirect)}\n\n`,
          ].join(''),
        }
      }
      const probeScaffold = {
        stage: 'MONITORING',
        stageLabel: '元认知监控',
        automationBiasGuarded: false,
        stallCount: 0,
        completedCycles: 0,
        summary: '已识别部分理解证据，围绕缺失联系发起单点追问（1/2）。',
        pedagogicalMove: 'TARGETED_LINK_PROBE',
        pedagogicalMoveLabel: '单关系靶向追问',
        understandingScore: 0.56,
        interactionLoadScore: 0.22,
        probeTurnCount: 1,
        maxProbeTurns: 2,
        targetLinkHint: '「需求分析」与关联交付物之间的「输出规范」联系',
        quickReplyChips: ['我认为需求分析输出规格说明书作为验收依据'],
        canBailoutToExplain: true,
        selfBridgedThisTurn: false,
      }
      const doneProbe = {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '你已经提到了需求分析，试想它最终交付的文档如何衔接后续验收条件？',
        triples: evidence,
        entities: [{ canonicalName: '需求分析' }],
        hasEvidence: true,
        knowledgeMatched: true,
        metacognitiveScaffold: probeScaffold,
      }
      return {
        status: 200,
        contentType: 'text/event-stream',
        body: [
          'event: status\ndata: {"stage":"orchestrating"}\n\n',
          `event: scaffold_state\ndata: ${JSON.stringify(probeScaffold)}\n\n`,
          `event: delta\ndata: ${JSON.stringify({ content: doneProbe.answer })}\n\n`,
          `event: done\ndata: ${JSON.stringify(doneProbe)}\n\n`,
        ].join(''),
      }
    }
    if (scenario === 'tutor-ams-pms') {
      const scaffold = {
        stage: 'ADJUSTING',
        stageLabel: '元认知调整',
        automationBiasGuarded: true,
        stallCount: 2,
        completedCycles: 1,
        summary: '连续停滞 2 轮，先核对核心区别再展开完整结论。',
        adaptationMode: 'LOAD_REDUCED_CHUNKED',
        learnerSignalBasis: '基于个人规则掌握度(42%)与近期较高主观负荷自评',
      }
      const testingTriples = [
        { subject: '黑盒测试', predicate: '验证', object: '外部功能规约', score: 0.94 },
        { subject: '白盒测试', predicate: '检查', object: '内部代码路径', score: 0.92 },
        { subject: '黑盒测试', predicate: '常用方法', object: '等价类划分', score: 0.88 },
      ]
      const faithfulnessAudit = {
        riskLevel: 'CAUTION',
        symbolicEntailment: 0.75,
        contradictionRate: 0.0,
        netFidelity: 0.75,
        tripleCoverage: 0.67,
        qualifierPreservation: 1.0,
        totalClaims: 2,
        supportedClaims: 1,
        partialClaims: 1,
        unsupportedClaims: 0,
        contradictedClaims: 0,
        warningSummaries: ['1 条声明仅获得部分三元组支撑'],
        claimVerdicts: [
          {
            claimIndex: 0,
            claimText: '黑盒测试关注外部功能规约[1]，白盒测试检查内部代码路径[2]。',
            status: 'SUPPORTED',
            citedIndices: [1, 2],
            matchedTripleIndex: 1,
            issueFlags: [],
            reason: '与检索三元组一致',
          },
          {
            claimIndex: 1,
            claimText: '常用黑盒方法包括等价类划分[3]。',
            status: 'PARTIAL',
            citedIndices: [3],
            matchedTripleIndex: 3,
            issueFlags: ['QUALIFIER_OMITTED'],
            reason: '建议补充输入分区边界条件说明',
          },
        ],
      }
      const faithfulnessPatch = {
        status: 'READY',
        triggerReason: 'LOW_SUPPORT_CLAIM',
        summary: '建议补齐等价类划分的边界条件限定',
        suggestedRevision: '黑盒测试依据外部功能规约[1]，常用等价类划分并配合边界值分析[3]。',
        correctedClaims: ['已补充等价类划分适用边界条件'],
        citedIndices: [3],
        generatedMs: 380,
        modelAssisted: true,
      }
      const donePayload = {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '黑盒测试关注外部功能规约[1]，白盒测试检查内部代码路径[2]，常用黑盒方法包括等价类划分[3]。',
        triples: testingTriples,
        entities: [{ canonicalName: '黑盒测试' }],
        hasEvidence: true,
        knowledgeMatched: true,
        metacognitiveScaffold: scaffold,
        faithfulnessAudit,
        faithfulnessPatch,
      }
      return {
        status: 200,
        contentType: 'text/event-stream',
        body: [
          'event: status\ndata: {"stage":"orchestrating"}\n\n',
          `event: scaffold_state\ndata: ${JSON.stringify({ traceId: 'trace-ams-1', ...scaffold, fadedThisTurn: false })}\n\n`,
          `event: knowledge\ndata: ${JSON.stringify({ entities: [{ canonicalName: '黑盒测试' }], triples: testingTriples, hasEvidence: true, knowledgeMatched: true })}\n\n`,
          `event: delta\ndata: ${JSON.stringify({ content: donePayload.answer })}\n\n`,
          `event: faithfulness_audited\ndata: ${JSON.stringify(faithfulnessAudit)}\n\n`,
          `event: faithfulness_patch\ndata: ${JSON.stringify(faithfulnessPatch)}\n\n`,
          `event: done\ndata: ${JSON.stringify(donePayload)}\n\n`,
        ].join(''),
      }
    }
    if (scenario === 'tutor-agent-trace') {
      const tracePayload = [
        { id: 'agent-coord-1', kind: 'agent', agentName: 'TutorCoordinator', phase: 'completed', status: 'success', summary: '智能体协作与查证已完成', durationMs: 680 },
        { id: 'agent-sub-1', kind: 'agent', agentName: 'TutorCoordinator', toolName: 'call_learner_context_analyst', phase: 'delegated', status: 'success', summary: '委派学情诊断智能体分析个人学习状态（完成）', durationMs: 240 },
        { id: 'tool-m-1', kind: 'tool', agentName: 'LearnerContextAnalyst', toolName: 'get_student_mastery_map', phase: 'completed', status: 'success', summary: '读取知识点时间衰减掌握度（完成）', durationMs: 42 },
      ]
      const donePayload = {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        socraticMode: true,
        answer: '结合你的掌握度与课程图谱[1]，请思考：为什么数据流图中的加工命名需要使用动宾短语？',
        triples: [evidence[0]],
        entities: [{ canonicalName: '数据流图' }],
        hasEvidence: true,
        knowledgeMatched: true,
        agentTrace: tracePayload,
      }
      return {
        status: 200,
        contentType: 'text/event-stream',
        body: [
          'event: status\ndata: {"stage":"orchestrating"}\n\n',
          `event: knowledge\ndata: ${JSON.stringify({ entities: [{ canonicalName: '数据流图' }], triples: [evidence[0]], hasEvidence: true, knowledgeMatched: true })}\n\n`,
          'event: agent_step\ndata: {"stepId":"agent-coord-1","kind":"agent","agentName":"TutorCoordinator","phase":"reasoning","status":"running","summary":"正在统筹分析提问并规划查证路径"}\n\n',
          'event: tool_call\ndata: {"callId":"tool-m-1","agentName":"LearnerContextAnalyst","toolName":"get_student_mastery_map","inputSummary":"读取知识点时间衰减掌握度"}\n\n',
          'event: tool_result\ndata: {"callId":"tool-m-1","agentName":"LearnerContextAnalyst","toolName":"get_student_mastery_map","status":"SUCCESS","outputSummary":"读取知识点时间衰减掌握度（完成）","durationMs":42}\n\n',
          'event: agent_step\ndata: {"stepId":"agent-coord-1","kind":"agent","agentName":"TutorCoordinator","phase":"completed","status":"success","summary":"智能体协作与查证已完成","durationMs":680}\n\n',
          'event: status\ndata: {"stage":"generating"}\n\n',
          `event: delta\ndata: ${JSON.stringify({ content: donePayload.answer })}\n\n`,
          `event: done\ndata: ${JSON.stringify(donePayload)}\n\n`,
        ].join(''),
      }
    }
    if (scenario === 'tutor-workspace-and-fanout') {
      const fanoutTrace = [
        {
          id: 'fanout-smoke-LearnerContextAnalyst',
          kind: 'agent',
          agentName: 'LearnerContextAnalyst',
          toolName: 'call_learner_context_analyst',
          phase: 'parallel_completed',
          status: 'success',
          summary: '并行学情诊断（完成）',
          durationMs: 145,
          executionMode: 'PARALLEL_FANOUT',
          parallelGroupId: 'fanout-smoke',
          wallClockMs: 170,
        },
        {
          id: 'fanout-smoke-GraphEvidenceCoach',
          kind: 'agent',
          agentName: 'GraphEvidenceCoach',
          toolName: 'call_graph_evidence_coach',
          phase: 'parallel_completed',
          status: 'success',
          summary: '并行图谱核查（完成）',
          durationMs: 170,
          executionMode: 'PARALLEL_FANOUT',
          parallelGroupId: 'fanout-smoke',
          wallClockMs: 170,
        },
        {
          id: 'ws-smoke-tool-1',
          kind: 'tool',
          agentName: 'TutorCoordinator',
          toolName: 'workspace_write_file',
          phase: 'completed',
          status: 'success',
          summary: '写入会话工作区学习产物（完成）',
          durationMs: 22,
        },
      ]
      const wsEvent = {
        sessionId: '1',
        filename: '数据流图复习讲义.md',
        action: 'PATCHED',
        revision: 2,
        sizeBytes: 342,
        summary: '补充父子图平衡检查清单',
        diffPreview: '--- previous\n+++ current\n@@ -2,1 +2,2 @@\n- - 数据流图分解\n+ - 数据流图分解与父子图平衡检查',
        addedLines: 1,
        removedLines: 1,
        updatedAt: '2026-12-15T09:00:00Z',
      }
      const donePayload = {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '已并行核查个人掌握度与课程知识图谱[1]，并为你生成《数据流图复习讲义.md》供预览、对比修订与下载。',
        triples: [evidence[1]],
        entities: [{ canonicalName: '数据流图' }],
        hasEvidence: true,
        knowledgeMatched: true,
        agentTrace: fanoutTrace,
      }
      return {
        status: 200,
        contentType: 'text/event-stream',
        body: [
          'event: status\ndata: {"stage":"orchestrating"}\n\n',
          `event: agent_step\ndata: ${JSON.stringify(fanoutTrace[0])}\n\n`,
          `event: agent_step\ndata: ${JSON.stringify(fanoutTrace[1])}\n\n`,
          `event: workspace_file_updated\ndata: ${JSON.stringify(wsEvent)}\n\n`,
          `event: delta\ndata: ${JSON.stringify({ content: donePayload.answer })}\n\n`,
          `event: done\ndata: ${JSON.stringify(donePayload)}\n\n`,
        ].join(''),
      }
    }
    if (scenario === 'tutor-hitl-card') {
      const smokeNoteProposal = {
        proposalId: 'prop-smoke-note',
        sessionId: '1',
        actionType: 'CREATE_LEARNING_NOTE',
        actionLabel: '保存学习笔记',
        status: 'PENDING',
        title: '沉淀「数据流图」易错辨析笔记',
        summary: '整理加工命名规范与父子图数据流平衡要点',
        payload: {
          knowledgePointName: '数据流图',
          title: '数据流图规范笔记',
          content: '加工必须用动宾短语描述数据处理过程，子图输入输出必须与父图保持一致。',
          tags: ['数据流图', '助教整理'],
        },
        editableFields: ['title', 'content'],
        targetPath: '/notes',
        remainingSeconds: 840,
      }
      const smokePlanProposal = {
        proposalId: 'prop-smoke-plan',
        sessionId: '1',
        actionType: 'ADD_STUDY_PLAN_ITEM',
        actionLabel: '追加学习计划',
        status: 'PENDING',
        title: '为「数据流图」追加巩固计划',
        summary: '建议今天安排 15 分钟数据流图分解练习',
        payload: {
          knowledgePointName: '数据流图',
          taskType: 'PRACTICE',
          minutes: 15,
          reason: '巩固父子图平衡检查步骤',
        },
        editableFields: ['minutes', 'reason'],
        targetPath: '/study-plan',
        remainingSeconds: 840,
      }
      const hitlTrace = [
        { id: 'hitl-coord-1', kind: 'agent', agentName: 'TutorCoordinator', phase: 'completed', status: 'success', summary: '智能体协作并生成待确认学习行动建议', durationMs: 520 },
        { id: 'hitl-tool-1', kind: 'tool', agentName: 'TutorCoordinator', toolName: 'propose_create_learning_note', phase: 'completed', status: 'asking', summary: '已生成笔记保存建议，等待你确认', durationMs: 18 },
      ]
      const donePayload = {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '数据流图中的加工应使用动宾短语描述数据变换[1]。我已为你起草好学习笔记与巩固计划，确认后即可写入对应学习记录。',
        triples: [evidence[0]],
        entities: [{ canonicalName: '数据流图' }],
        hasEvidence: true,
        knowledgeMatched: true,
        agentTrace: hitlTrace,
        hitlProposals: [smokeNoteProposal, smokePlanProposal],
      }
      return {
        status: 200,
        contentType: 'text/event-stream',
        body: [
          'event: status\ndata: {"stage":"orchestrating"}\n\n',
          `event: knowledge\ndata: ${JSON.stringify({ entities: [{ canonicalName: '数据流图' }], triples: [evidence[0]], hasEvidence: true, knowledgeMatched: true })}\n\n`,
          'event: agent_step\ndata: {"stepId":"hitl-coord-1","kind":"agent","agentName":"TutorCoordinator","phase":"reasoning","status":"running","summary":"正在结合学情准备行动建议"}\n\n',
          'event: tool_call\ndata: {"callId":"hitl-tool-1","agentName":"TutorCoordinator","toolName":"propose_create_learning_note","inputSummary":"起草数据流图学习笔记建议"}\n\n',
          'event: tool_result\ndata: {"callId":"hitl-tool-1","agentName":"TutorCoordinator","toolName":"propose_create_learning_note","status":"ASKING","outputSummary":"已生成笔记保存建议，等待你确认","durationMs":18}\n\n',
          `event: hitl_proposal\ndata: ${JSON.stringify(smokeNoteProposal)}\n\n`,
          `event: hitl_proposal\ndata: ${JSON.stringify(smokePlanProposal)}\n\n`,
          `event: delta\ndata: ${JSON.stringify({ content: donePayload.answer })}\n\n`,
          `event: done\ndata: ${JSON.stringify(donePayload)}\n\n`,
        ].join(''),
      }
    }
    if (scenario === 'tutor-intent-plan-localfs') {
      const intentRoute = {
        intent: 'DIAGNOSIS_AND_PLAN',
        label: '学情诊断与学习规划',
        source: 'EXPLICIT',
        confidence: 0.99,
        reason: "显式命中 '/' 指令并附加本机学习文件",
        activeToolGroups: ['LEARNER_CONTEXT', 'GRAPH_EVIDENCE', 'WORKSPACE_FILE'],
        prunedToolCount: 8,
        totalToolCount: 10,
        parallelFanout: true,
        requiresPlan: true,
      }
      const planSteps = [
        { stepId: 'p1', order: 1, title: '并行诊断薄弱点与图谱依据', targetGroup: 'FANOUT_DUAL', status: 'PENDING' },
        { stepId: 'p2', order: 2, title: '整理数据流图复习讲义与建议', targetGroup: 'SYNTHESIZE', status: 'PENDING' },
      ]
      const settledSteps = [
        { stepId: 'p1', order: 1, title: '并行诊断薄弱点与图谱依据', targetGroup: 'FANOUT_DUAL', status: 'COMPLETED', durationMs: 140, summary: '已定位薄弱点：父子图平衡' },
        { stepId: 'p2', order: 2, title: '整理数据流图复习讲义与建议', targetGroup: 'SYNTHESIZE', status: 'COMPLETED', durationMs: 180, summary: '已生成分步复习计划与讲义' },
      ]
      const planCreated = {
        planId: 'plan-smoke-1',
        goal: '结合本机复习提纲制定数据流图三步规划',
        strategy: 'PLAN_AND_EXECUTE',
        plannerSource: 'TEMPLATE',
        status: 'RUNNING',
        steps: planSteps,
      }
      const settledPlan = {
        ...planCreated,
        status: 'COMPLETED',
        totalDurationMs: 360,
        steps: settledSteps,
      }
      const trace = [
        { id: 'plan-coord-1', kind: 'agent', agentName: 'TutorCoordinator', phase: 'completed', status: 'success', summary: '按 Plan-and-Execute 完成规划与讲义产出', durationMs: 360 },
      ]
      const wsEvent = {
        sessionId: '1',
        filename: '数据流图复习讲义.md',
        action: 'PATCHED',
        revision: 2,
        sizeBytes: 342,
        summary: '结合本机提纲补充父子图平衡检查清单',
        diffPreview: '+ - 父子图输入输出必须平衡',
        addedLines: 1,
        removedLines: 0,
        updatedAt: '2026-12-17T08:00:00Z',
      }
      const donePayload = {
        mode: 'RANKED',
        engine: 'agentscope-v3',
        answer: '已读取你的本机提纲并结合课程图谱[1]完成三步规划，同时在工作区生成了更新版讲义供对比写入本机。',
        triples: [evidence[1]],
        entities: [{ canonicalName: '数据流图' }],
        hasEvidence: true,
        knowledgeMatched: true,
        agentTrace: trace,
        intentRoute,
        executionPlan: settledPlan,
      }
      return {
        status: 200,
        contentType: 'text/event-stream',
        body: [
          'event: status\ndata: {"stage":"orchestrating"}\n\n',
          `event: intent_routed\ndata: ${JSON.stringify(intentRoute)}\n\n`,
          `event: plan_created\ndata: ${JSON.stringify(planCreated)}\n\n`,
          `event: plan_step_updated\ndata: ${JSON.stringify({ planId: 'plan-smoke-1', ...settledSteps[0] })}\n\n`,
          `event: workspace_file_updated\ndata: ${JSON.stringify(wsEvent)}\n\n`,
          `event: plan_step_updated\ndata: ${JSON.stringify({ planId: 'plan-smoke-1', ...settledSteps[1] })}\n\n`,
          `event: delta\ndata: ${JSON.stringify({ content: donePayload.answer })}\n\n`,
          `event: done\ndata: ${JSON.stringify(donePayload)}\n\n`,
        ].join(''),
      }
    }
    return {
      status: 200,
      contentType: 'text/event-stream',
      body: [
        'event: knowledge\ndata: {"triples":[],"hasEvidence":false,"knowledgeMatched":false}\n\n',
        'event: delta\ndata: {"content":"当前课程知识图谱中暂无该知识点记录，已给出保守提示。"}\n\n',
        'event: done\ndata: {"mode":"RANKED","answer":"当前课程知识图谱中暂无该知识点记录，已给出保守提示。","triples":[],"hasEvidence":false,"knowledgeMatched":false}\n\n',
      ].join(''),
    }
  }
  if (path.startsWith('/api/learning/notes')) return json(scenario === 'course-notes' ? [{ id: 1, sectionId: 32, title: '先画系统边界', content: '先列出外部实体，再检查每条输入和输出。', tags: ['数据流图'] }] : [])
  if (path === '/api/learning/bookmarks/list') return json([{ targetType: 'SECTION', targetId: 32, title: '数据流图', courseId: 3, courseName: '软件工程', knowledgePointId: 12, knowledgePointName: '数据流图', graphEntity: '数据流图' }])
  if (path.startsWith('/api/learning/bookmarks')) return json({ bookmarked: method === 'PUT' })
  if (path.startsWith('/api/ai/feynman/sessions/') && method === 'DELETE') {
    const sid = path.split('/').pop() || 'feyn-smoke'
    return json({ sessionId: sid, reset: true })
  }
  if (path === '/api/ai/tutor/jol-calibration' && method === 'POST') {
    const isCorrect = Boolean(body?.correct)
    return json({
      quadrant: isCorrect ? 'CALIBRATED_MASTERY' : 'ILLUSION_OF_COMPETENCE',
      quadrantLabel: isCorrect ? '元认知校准精准 · 已扎实掌握' : '流畅性错觉预警 · 高自信但关系混淆',
      confidence: (body?.confidencePercent ?? 75) / 100,
      signedBias: isCorrect ? -0.25 : 0.75,
      absoluteError: isCorrect ? 0.25 : 0.75,
      brierScore: isCorrect ? 0.0625 : 0.5625,
      feedbackMessage: isCorrect
        ? '脱辅状态下准确辨析核心概念联系，主观把握与真实掌握一致。'
        : '自评把握较高但脱辅辨析存在偏差，已将该联系排入后续重点巩固。',
      gapQueuedForFollowUp: !isCorrect,
    })
  }
  if (path === '/api/ai/feynman/tutee/challenge' && method === 'POST') {
    return json({
      available: true,
      sessionId: 'feyn-tutee-smoke-01',
      round: 1,
      knowledgePoint: body?.knowledgePoint || '需求分析',
      tuteeNote: '我刚复习完「需求分析」，在笔记本上整理了一句：「软件需求规格说明书」输出「需求分析」。',
      tuteeQuestion: '学长/学姐，我总觉得这句先后产出方向记反了，你能帮我看看哪里不对、应该怎么改吗？',
      hintPrompt: '提示：仔细核对「需求分析」与核心交付文档在「输出」关系上的先后方向。',
      masteredEdgeCount: 0,
      totalEdgeCount: 3,
      beliefGraph: [
        { key: 'belief-edge-1', subject: '软件需求规格说明书', predicate: '输出', object: '需求分析', status: 'MISCONCEIVED', currentClaim: '软件需求规格说明书输出需求分析' },
        { key: 'belief-edge-2', subject: '需求分析', predicate: '使用', object: '？（待你讲解点亮）', status: 'UNTESTED', currentClaim: '关于「需求分析」的「使用」关联，我还没学明白' },
        { key: 'belief-edge-3', subject: '需求分析', predicate: '产出自', object: '？（待你讲解点亮）', status: 'UNTESTED', currentClaim: '关于「需求分析」的「产出自」关联，我还没学明白' },
      ],
    })
  }
  if (path === '/api/ai/feynman/tutee/verify' && method === 'POST') {
    return json({
      sessionId: body?.sessionId || 'feyn-tutee-smoke-01',
      round: 1,
      knowledgePoint: body?.knowledgePoint || '需求分析',
      errorDetected: true,
      conceptRepaired: true,
      coveredCount: 2,
      missingCount: 0,
      misconceptionCount: 0,
      comprehensionScore: 100,
      flawTypeLabel: '先后或依赖方向颠倒',
      groundTruthTriple: {
        subject: '需求分析',
        predicate: '输出',
        object: '软件需求规格说明书',
        score: 1,
      },
      tuteeReply: '恍然大悟！原来是需求分析阶段输出软件需求规格说明书，谢谢你帮我彻底理顺！',
      diagnosticFeedback: '精准识破先后方向颠倒并完整修复为课程图谱权威三元组。',
      canTryAnotherFlaw: true,
      masteredEdgeCount: 1,
      totalEdgeCount: 3,
      beliefGraph: [
        { key: 'belief-edge-1', subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', status: 'LEARNED', currentClaim: '需求分析输出软件需求规格说明书' },
        { key: 'belief-edge-2', subject: '需求分析', predicate: '使用', object: '？（待你讲解点亮）', status: 'UNTESTED', currentClaim: '关于「需求分析」的「使用」关联，我还没学明白' },
        { key: 'belief-edge-3', subject: '需求分析', predicate: '产出自', object: '？（待你讲解点亮）', status: 'UNTESTED', currentClaim: '关于「需求分析」的「产出自」关联，我还没学明白' },
      ],
      teachingHelper: {
        patternCode: 'CONSTRUCTIVE',
        patternLabel: '建构式深度讲解',
        tone: 'positive',
        guidance: '你在指出方向错误的同时阐明了阶段先后因果，帮助学伴建立了可迁移的概念图式。',
        suggestedPrompts: ['可以继续补充「需求分析」中数据流图的作用。', '如果跳过需求评审会带来什么返工风险？'],
      },
      followUpThoughtQuestion: '如果需求规格说明书尚未通过评审就直接进入编码阶段，会对后续验收测试带来什么影响？',
    })
  }
  if (path === '/api/ai/feynman/tutee/quiz' && method === 'POST') {
    return json({
      sessionId: body?.sessionId || 'feyn-tutee-smoke-01',
      knowledgePoint: body?.knowledgePoint || '需求分析',
      totalQuestions: 3,
      correctCount: 1,
      masteryScorePercent: 33,
      allPassed: false,
      summaryText: '学伴本次答对 1 / 3 题，已教会的关联已稳定掌握，仍有未讲解盲区等待补齐。',
      items: [
        {
          index: 1,
          targetRelationLabel: '需求分析 — 输出',
          stem: '在软件工程流程中，需求分析阶段的核心输出成果是什么？',
          options: [
            { key: 'A', text: '软件需求规格说明书' },
            { key: 'B', text: '数据库物理分区脚本' },
            { key: 'C', text: '单元测试覆盖率报告' },
            { key: 'D', text: '灰度发布回滚预案' },
          ],
          tuteeSelectedKey: 'A',
          tuteeCorrect: true,
          beliefStatusUsed: 'LEARNED',
          tuteeReasoning: '刚才你教会我需求分析阶段会输出软件需求规格说明书，所以这道题我很确定选 A。',
          remediationTip: '',
        },
        {
          index: 2,
          targetRelationLabel: '需求分析 — 使用',
          stem: '需求分析阶段常使用哪类图形工具描述数据变换过程？',
          options: [
            { key: 'A', text: '部署拓扑图' },
            { key: 'B', text: '甘特进度图' },
            { key: 'C', text: '数据流图' },
            { key: 'D', text: '火焰性能图' },
          ],
          tuteeSelectedKey: 'B',
          tuteeCorrect: false,
          beliefStatusUsed: 'UNTESTED',
          tuteeReasoning: '这部分关联你还没给我讲过，我拿不准就选错了。',
          remediationTip: '请回到纠偏区向学伴补充「需求分析」在「使用」维度的核心工具。',
        },
        {
          index: 3,
          targetRelationLabel: '需求分析 — 产出自',
          stem: '需求分析一般承接哪个前期调研环节的输入结论？',
          options: [
            { key: 'A', text: '运维告警复盘' },
            { key: 'B', text: '可行性研究' },
            { key: 'C', text: '代码静态扫描' },
            { key: 'D', text: '容器编排调优' },
          ],
          tuteeSelectedKey: 'C',
          tuteeCorrect: false,
          beliefStatusUsed: 'UNTESTED',
          tuteeReasoning: '关于这个前置来源关系我还不太清楚，暂时选错了。',
          remediationTip: '请引导学伴厘清「需求分析」与前期阶段之间的衔接关系。',
        },
      ],
    })
  }
  if (path === '/api/ai/feynman/evaluate') {
    if (scenario === 'feynman-multiturn') {
      if (body?.sessionId === 'feyn-smoke-multi-01') {
        return json({
          knowledgePoint: '数据流图DFD',
          coveredPoints: [
            '说明了数据流图刻画数据在系统内的流动路径',
            '补充了加工使用动宾短语命名且父子图需保持数据流平衡',
          ],
          missingTriples: [],
          misconceptions: [],
          followUpQuestion: '请举例说明 0 层图与 1 层图分解时如何校核平衡？',
          evidenceTriples: [
            { subject: '数据流图DFD', predicate: '组成', object: '加工', score: 0.93 },
            { subject: '数据流图DFD', predicate: '遵循', object: '父子图平衡', score: 0.9 },
          ],
          sessionId: 'feyn-smoke-multi-01',
          round: 2,
          newlyCoveredPoints: ['补充了加工使用动宾短语命名且父子图需保持数据流平衡'],
          cumulativeCoveredPoints: [
            '说明了数据流图刻画数据在系统内的流动路径',
            '补充了加工使用动宾短语命名且父子图需保持数据流平衡',
          ],
          remainingMissingCount: 0,
          sessionCompleted: true,
        })
      }
      return json({
        knowledgePoint: '数据流图DFD',
        coveredPoints: ['说明了数据流图刻画数据在系统内的流动路径'],
        missingTriples: [{ subject: '数据流图DFD', predicate: '遵循', object: '父子图平衡', score: 0.9 }],
        misconceptions: [],
        followUpQuestion: '父子图逐层分解时输入输出数据流应当遵守什么约束？',
        evidenceTriples: [
          { subject: '数据流图DFD', predicate: '组成', object: '加工', score: 0.93 },
          { subject: '数据流图DFD', predicate: '遵循', object: '父子图平衡', score: 0.9 },
        ],
        sessionId: 'feyn-smoke-multi-01',
        round: 1,
        newlyCoveredPoints: ['说明了数据流图刻画数据在系统内的流动路径'],
        cumulativeCoveredPoints: ['说明了数据流图刻画数据在系统内的流动路径'],
        remainingMissingCount: 1,
        sessionCompleted: false,
      })
    }
    return json({
      knowledgePoint: '需求分析',
      coveredPoints: ['明确说明了需求分析旨在确定系统边界与业务目标'],
      missingTriples: [{ subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 }],
      misconceptions: ['注意区分 **需求分析** 与系统概要设计阶段。'],
      followUpQuestion: '需求分析完成后会输出哪份核心文档用于约定验收条件？',
      evidenceTriples: [
        { subject: '需求分析', predicate: '输出', object: '软件需求规格说明书', score: 0.92 },
        { subject: '需求分析', predicate: '使用', object: '数据流图DFD', score: 0.85 },
      ],
    })
  }
  if (/^\/api\/ai\/workspace\/[^/]+\/files$/.test(path)) {
    return json({
      sessionId: '1',
      totalBytes: 512,
      fileCount: 2,
      maxFiles: 10,
      maxSessionBytes: 1048576,
      files: [
        {
          filename: '数据流图复习讲义.md',
          extension: '.md',
          sizeBytes: 342,
          revision: 2,
          summary: '补充父子图平衡检查清单',
          content: '### 数据流图要点\n- 加工使用动宾短语命名\n- 子图输入输出与父图保持平衡',
          lastDiffPreview: '--- previous\n+++ current\n@@ -2,1 +2,2 @@\n- - 数据流图分解\n+ - 数据流图分解与父子图平衡检查',
          addedLines: 1,
          removedLines: 1,
          revisions: [
            {
              revision: 1,
              action: 'CREATED',
              summary: '创建初始复习讲义',
              diffPreview: '+ ### 数据流图要点',
              addedLines: 1,
              removedLines: 0,
              updatedAt: '2026-12-15T08:55:00Z',
            },
            {
              revision: 2,
              action: 'PATCHED',
              summary: '补充父子图平衡检查清单',
              diffPreview: '--- previous\n+++ current\n@@ -2,1 +2,2 @@\n- - 数据流图分解\n+ - 数据流图分解与父子图平衡检查',
              addedLines: 1,
              removedLines: 1,
              updatedAt: '2026-12-15T09:00:00Z',
            },
          ],
          updatedAt: '2026-12-15T09:00:00Z',
        },
        {
          filename: '错题巩固清单.csv',
          extension: '.csv',
          sizeBytes: 170,
          revision: 1,
          summary: '按紧迫度导出复习清单',
          content: '知识点,复习重点,建议耗时\n数据流图,加工命名与平衡,15分钟',
          lastDiffPreview: '+ 知识点,复习重点,建议耗时',
          addedLines: 2,
          removedLines: 0,
          revisions: [
            {
              revision: 1,
              action: 'CREATED',
              summary: '按紧迫度导出复习清单',
              diffPreview: '+ 知识点,复习重点,建议耗时',
              addedLines: 2,
              removedLines: 0,
              updatedAt: '2026-12-15T08:58:00Z',
            },
          ],
          updatedAt: '2026-12-15T08:58:00Z',
        },
      ],
    })
  }
  if (/^\/api\/ai\/workspace\/[^/]+\/files\/[^/]+\/download$/.test(path)) {
    return { status: 200, contentType: 'text/plain; charset=utf-8', body: '### 数据流图要点\n- 加工使用动宾短语命名\n' }
  }
  if (/^\/api\/ai\/workspace\/[^/]+\/files\/[^/]+\/save-note$/.test(path) && method === 'POST') {
    return json({
      noteId: 909,
      title: body?.title || '数据流图复习讲义',
      targetPath: `/notes?knowledgePointId=${body?.knowledgePointId || 12}`,
      summary: '已创建个人学习笔记（#909）',
    })
  }
  if (path === '/api/ai/hitl/proposals') return json([])
  if (/^\/api\/ai\/hitl\/proposals\/[^/]+\/approve$/.test(path) && method === 'POST') {
    const proposalId = decodeURIComponent(path.split('/')[5] || '')
    const isPlan = proposalId === 'prop-smoke-plan'
    const baseProposal = isPlan
      ? {
          proposalId,
          sessionId: '1',
          actionType: 'ADD_STUDY_PLAN_ITEM',
          actionLabel: '追加学习计划',
          status: 'APPROVED',
          title: '为「数据流图」追加巩固计划',
          summary: '建议今天安排 15 分钟数据流图分解练习',
          payload: {
            knowledgePointName: '数据流图',
            taskType: 'PRACTICE',
            minutes: body?.overrides?.minutes ?? 15,
            reason: body?.overrides?.reason || '巩固父子图平衡检查步骤',
          },
          editableFields: ['minutes', 'reason'],
          targetPath: '/study-plan',
          resultSummary: '已追加到今日学习计划',
          remainingSeconds: 820,
        }
      : {
          proposalId,
          sessionId: '1',
          actionType: 'CREATE_LEARNING_NOTE',
          actionLabel: '保存学习笔记',
          status: 'APPROVED',
          title: '沉淀「数据流图」易错辨析笔记',
          summary: '整理加工命名规范与父子图数据流平衡要点',
          payload: {
            knowledgePointName: '数据流图',
            title: body?.overrides?.title || '数据流图规范笔记',
            content: body?.overrides?.content || '加工必须用动宾短语描述数据处理过程，子图输入输出必须与父图保持一致。',
            tags: ['数据流图', '助教整理'],
          },
          editableFields: ['title', 'content'],
          targetPath: '/notes',
          resultSummary: '已保存到学习笔记（ID #301）',
          remainingSeconds: 820,
        }
    return json({ executed: true, message: baseProposal.resultSummary, proposal: baseProposal })
  }
  if (/^\/api\/ai\/hitl\/proposals\/[^/]+\/reject$/.test(path) && method === 'POST') {
    const proposalId = decodeURIComponent(path.split('/')[5] || '')
    const isPlan = proposalId === 'prop-smoke-plan'
    return json({
      executed: false,
      message: '已记录你的决定',
      proposal: {
        proposalId,
        sessionId: '1',
        actionType: isPlan ? 'ADD_STUDY_PLAN_ITEM' : 'CREATE_LEARNING_NOTE',
        actionLabel: isPlan ? '追加学习计划' : '保存学习笔记',
        status: 'REJECTED',
        title: isPlan ? '为「数据流图」追加巩固计划' : '沉淀「数据流图」易错辨析笔记',
        summary: isPlan ? '建议今天安排 15 分钟数据流图分解练习' : '整理加工命名规范与父子图数据流平衡要点',
        payload: isPlan
          ? { knowledgePointName: '数据流图', taskType: 'PRACTICE', minutes: 15, reason: '巩固父子图平衡检查步骤' }
          : { knowledgePointName: '数据流图', title: '数据流图规范笔记', content: '加工必须用动宾短语描述数据处理过程。', tags: ['数据流图', '助教整理'] },
        editableFields: isPlan ? ['minutes', 'reason'] : ['title', 'content'],
        targetPath: isPlan ? '/study-plan' : '/notes',
        remainingSeconds: 0,
      },
    })
  }
  if (path === '/api/ai/admin/agent-observability/overview') {
    const requestedLimit = Number(new URL(url).searchParams.get('limit') || '30')
    const traces = [
      {
        traceId: 'trace-smoke-obs-01',
        anonSessionTag: 'STU-7F2A91',
        activityType: 'TUTOR_STREAM',
        engine: 'agentscope-v3',
        socraticMode: true,
        delegatedAgents: ['LearnerContextAnalyst', 'GraphEvidenceCoach'],
        toolCount: 3,
        durationMs: 520,
        estimatedTokens: 640,
        status: 'SUCCESS',
        hitlActionType: 'CREATE_LEARNING_NOTE',
        hitlOutcome: 'APPROVED',
        routedIntent: 'DIAGNOSIS_AND_PLAN',
        routeSource: 'EXPLICIT',
        prunedToolCount: 8,
        planStatus: 'COMPLETED',
        runId: 'run-obs-01',
        stopReason: 'FINAL_ANSWER',
        timestamp: '2026-12-15T06:00:00Z',
      },
      {
        traceId: 'trace-smoke-obs-02',
        anonSessionTag: 'STU-4B18D3',
        activityType: 'FEYNMAN_R2',
        engine: 'agentscope-v3',
        socraticMode: false,
        delegatedAgents: ['FeynmanDialogueAgent'],
        toolCount: 1,
        durationMs: 310,
        estimatedTokens: 0,
        status: 'SUCCESS',
        hitlActionType: null,
        hitlOutcome: 'CONVERGED',
        routedIntent: 'SOCRATIC_OR_FEYNMAN',
        routeSource: 'RULE',
        prunedToolCount: 8,
        planStatus: null,
        timestamp: '2026-12-15T05:56:00Z',
      },
    ]
    return json({
      runtime: {
        agentscopeEnabled: true,
        sessionStoreMode: 'redis',
        studioEnabled: false,
        studioStatus: 'DISABLED',
        studioUrlConfigured: true,
        studioProject: 'software-learning-platform',
        droppedStudioReports: 0,
        lastStudioReportAt: null,
        lastStudioErrorSummary: '',
      },
      summary: {
        totalRuns: 18,
        successRuns: 16,
        failedRuns: 1,
        degradedRuns: 1,
        avgDurationMs: 410,
        p95DurationMs: 890,
        totalEstimatedTokens: 9240,
        socraticRuns: 6,
        socraticRatio: 33.3,
        feynmanRuns: 5,
        feynmanConvergedCount: 4,
        routedRuns: 15,
        prunedToolCallsTotal: 112,
        planRuns: 4,
      },
      intents: [
        { intent: 'CONCEPT_QA', displayLabel: '概念辨析与图谱溯源', invocations: 7 },
        { intent: 'DIAGNOSIS_AND_PLAN', displayLabel: '学情诊断与学习规划', invocations: 4 },
        { intent: 'LOCAL_FILE_INSPECT', displayLabel: '本机文档审阅与修订', invocations: 2 },
        { intent: 'DOC_AUTHORING', displayLabel: '学习文档生成与修订', invocations: 2 },
      ],
      subAgents: [
        { agentName: 'LearnerContextAnalyst', displayLabel: '学情诊断专员', invocations: 11 },
        { agentName: 'GraphEvidenceCoach', displayLabel: '图谱核查专员', invocations: 13 },
        { agentName: 'FeynmanDialogueAgent', displayLabel: '多轮费曼教练', invocations: 5 },
      ],
      tools: [
        {
          toolName: 'retrieve_course_knowledge_graph',
          displayLabel: '检索课程知识图谱',
          calls: 13,
          successCalls: 12,
          errorCalls: 1,
          blockedCalls: 0,
          askingCalls: 0,
          successRate: 92.3,
          avgDurationMs: 88,
          p95DurationMs: 185,
        },
        {
          toolName: 'get_student_mastery_map',
          displayLabel: '读取时间衰减掌握度',
          calls: 10,
          successCalls: 10,
          errorCalls: 0,
          blockedCalls: 0,
          askingCalls: 0,
          successRate: 100,
          avgDurationMs: 36,
          p95DurationMs: 62,
        },
        {
          toolName: 'propose_create_learning_note',
          displayLabel: '提议保存学习笔记',
          calls: 4,
          successCalls: 0,
          errorCalls: 0,
          blockedCalls: 0,
          askingCalls: 4,
          successRate: 100,
          avgDurationMs: 16,
          p95DurationMs: 24,
        },
      ],
      hitl: {
        totalProposals: 8,
        pendingCount: 1,
        approvedCount: 5,
        rejectedCount: 1,
        expiredCount: 1,
        failedCount: 0,
        approvalRate: 83.3,
      },
      recentTraces: traces.slice(0, Math.max(1, Math.min(requestedLimit, traces.length))),
      runtimeResilience: {
        bulkheads: [
          { domain: 'TUTOR_QA', displayLabel: '学习问答域', maxConcurrent: 16, activeCount: 3, waiterCount: 0, acceptedCount: 120, rejectedCount: 0, p95WaitMs: 14 },
          { domain: 'FANOUT_SUBAGENT', displayLabel: '并行子智能体域', maxConcurrent: 24, activeCount: 4, waiterCount: 0, acceptedCount: 80, rejectedCount: 0, p95WaitMs: 11 },
          { domain: 'PPT_PIPELINE', displayLabel: 'PPT 建课域', maxConcurrent: 2, activeCount: 1, waiterCount: 0, acceptedCount: 6, rejectedCount: 0, p95WaitMs: 185 },
          { domain: 'COMPARE_EXPERIMENT', displayLabel: '科研对照实验域', maxConcurrent: 2, activeCount: 0, waiterCount: 0, acceptedCount: 12, rejectedCount: 1, p95WaitMs: 92 },
        ],
        stopReasons: {
          FINAL_ANSWER: 24,
          PLAN_COMPLETED: 6,
          MAX_STEPS_EXCEEDED: 1,
          HITL_CONFIRMATION_REQUIRED: 3,
          USER_STEER_ABORT: 2,
          KNOWLEDGE_UNAVAILABLE: 1,
        },
        toolGovernance: {
          preValidationRejects: 2,
          transientErrors: 3,
          validationErrors: 1,
          fatalErrors: 0,
          retryAttempts: 3,
          retrySuccesses: 3,
          loopDetections: 1,
          circuitBreaks: 0,
        },
        contextOffload: {
          offloadCount: 4,
          offloadReadCount: 2,
          totalOffloadedChars: 12480,
        },
        checkpointAndSteer: {
          checkpointSaves: 18,
          steerAppendCount: 2,
          steerRedirectCount: 1,
          steerAbortCount: 2,
          resumeAttempts: 2,
          resumeSuccesses: 2,
        },
      },
      scaffolding: {
        planningTurns: 6,
        monitoringTurns: 9,
        adjustingTurns: 3,
        fadedTurns: 5,
        automationBiasInterceptions: 2,
        completedPmaLoops: 2,
        loadReducedTurns: 4,
        misconceptionTargetedTurns: 2,
        expertiseFastFadeTurns: 1,
        stallRecoveryRate: 0.667,
        stageTransitions: {
          'NONE->PLANNING': 6,
          'PLANNING->MONITORING': 5,
          'MONITORING->ADJUSTING': 3,
          'ADJUSTING->MONITORING': 1,
          'ADJUSTING->FADED': 1,
          'MONITORING->FADED': 4,
        },
        pedagogicalMoves: {
          DIRECT_EXPLAIN: 8,
          FOUNDATION_EXPLAIN_THEN_CHECK: 4,
          TARGETED_LINK_PROBE: 6,
          CONTRASTIVE_CHOICE_HINT: 2,
          BUDGET_BAILOUT_EXPLAIN: 3,
        },
        selfBridgedLoops: 5,
        budgetBailoutLoops: 2,
        userDirectSkipLoops: 1,
        selfBridgedRate: 0.625,
        avgTurnsToConvergence: 1.7,
      },
      faithfulness: {
        auditedRuns: 18,
        verifiedRuns: 13,
        cautionRuns: 4,
        contradictionAlertRuns: 1,
        avgSymbolicEntailment: 0.864,
        avgContradictionRate: 0.042,
        avgNetFidelity: 0.822,
        avgTripleCoverage: 0.791,
        directionInversionCount: 1,
        negationConflictCount: 0,
        qualifierOmittedCount: 2,
        unsupportedNumberCount: 1,
        cragCorrectCount: 12,
        cragAmbiguousCount: 4,
        cragIncorrectRewrittenCount: 2,
        cragIncorrectFallbackCount: 0,
        patchTriggeredCount: 3,
        patchEmittedCount: 3,
      },
      calibration: {
        totalChecks: 9,
        correctCount: 6,
        illusionOfCompetenceCount: 2,
        underconfidentCount: 1,
        meanAbsoluteCalibrationError: 0.245,
        meanBrierScore: 0.118,
        overconfidenceRate: 0.2222,
      },
      pedagogyLabStats: [
        { labKey: 'BLACKBOX_TEST_LAB', labLabel: '黑盒 EP/BVA 测试台', totalRuns: 8, passedRuns: 7, degradedRuns: 0, passRate: 87.5, avgScore: 89.4, avgDurationMs: 12 },
        { labKey: 'SRS_AMBIGUITY_CLINIC', labLabel: 'SRS 需求歧义诊所', totalRuns: 6, passedRuns: 5, degradedRuns: 0, passRate: 83.3, avgScore: 84.0, avgDurationMs: 9 },
        { labKey: 'KG_PARSONS_PUZZLE', labLabel: '图谱 Parsons 拼装', totalRuns: 5, passedRuns: 5, degradedRuns: 1, passRate: 100.0, avgScore: 93.2, avgDurationMs: 16 },
      ],
      complianceNotice: '仅展示去标识化运行摘要、工具耗时与审批计数；不含后台约束模板文本、学生对话原文、附件载荷与题库答案。',
      generatedAt: '2026-12-15T06:05:00Z',
    })
  }
  if (path === '/api/ai/runs/run_smoke_01/steer' && method === 'POST') {
    const action = body?.action || 'APPEND'
    return json({
      runId: 'run_smoke_01',
      accepted: true,
      action,
      seq: action === 'ABORT' ? 2 : 1,
      message: action === 'ABORT'
        ? '已接收暂停指令，当前步收敛后将保存断点快照'
        : `已记录运行中补充约束：${body?.instruction || ''}`,
    })
  }
  if (path === '/api/ai/runs/run_smoke_01/checkpoints') {
    return json({
      runId: 'run_smoke_01',
      resumable: true,
      finalLoopState: 'PAUSED_FOR_STEER',
      stopReason: 'USER_STEER_ABORT',
      checkpointCount: 2,
      checkpoints: [
        {
          stepIndex: 1,
          loopState: 'REASONING',
          summary: '第 1 步完成意图路由与图谱检索规划',
          tokenEstimate: 310,
          durationMs: 120,
          hasAgentStateSnapshot: true,
          timestamp: '2026-12-18T10:00:01Z',
        },
        {
          stepIndex: 2,
          loopState: 'PAUSED_FOR_STEER',
          stopReason: 'USER_STEER_ABORT',
          summary: '第 2 步收到学生暂停指令并落盘脱敏上下文快照',
          tokenEstimate: 540,
          durationMs: 420,
          hasAgentStateSnapshot: true,
          timestamp: '2026-12-18T10:00:02Z',
        },
      ],
    })
  }
  if (path === '/api/ai/runs/run_smoke_01/resume' && method === 'POST') {
    return {
      status: 200,
      contentType: 'text/event-stream; charset=utf-8',
      body: [
        `event: status\ndata: ${JSON.stringify({ stage: 'orchestrating', resumingRunId: 'run_smoke_01' })}\n\n`,
        `event: loop_state\ndata: ${JSON.stringify({
          runId: 'run_smoke_01',
          fromState: 'PAUSED_FOR_STEER',
          toState: 'CONVERGED',
          stepIndex: 3,
          stopReason: 'FINAL_ANSWER',
          stopCategory: 'NORMAL_CONVERGED',
          summary: '从第 2 步快照恢复并补充对比表格完成收敛',
          checkpointSaved: true,
          durationMs: 360,
        })}\n\n`,
        `event: delta\ndata: ${JSON.stringify({ text: '已从第 2 步快照恢复执行，结合补充约束生成结构化对比结论 [1]。' })}\n\n`,
        `event: done\ndata: ${JSON.stringify({
          mode: 'RANKED',
          answer: '已从第 2 步快照恢复执行，结合补充约束生成结构化对比结论 [1]。',
          triples: evidence,
          runId: 'run_smoke_01',
          finalLoopState: 'CONVERGED',
          stopReason: 'FINAL_ANSWER',
          checkpointCount: 3,
          resumable: false,
        })}\n\n`,
      ].join(''),
    }
  }
  if (path === '/api/ai/admin/ppt-pipeline/jobs') {
    if (method === 'POST') {
      pptSmokeCommitted = false
      return json({
        jobId: 'ppt_smoke_01',
        status: 'QUEUED',
        progressPercent: 5,
        currentStage: 'QUEUED',
        stageMessage: '任务已入队，准备解析课件与抽取三元组...',
        sourceFilename: 'software_arch.pptx',
        subjectTag: '软件工程',
        targetSpaceId: 3,
        createdAt: '2026-12-15T10:00:00Z',
        updatedAt: '2026-12-15T10:00:00Z',
        expiresAt: '2026-12-16T10:00:00Z',
      }, 202)
    }
    return json(scenario === 'admin-ppt-pipeline' ? [] : [pptSmokeReviewJob])
  }
  if (path === '/api/ai/admin/ppt-pipeline/jobs/ppt_smoke_01/stream') {
    return {
      status: 200,
      contentType: 'text/event-stream',
      body: [
        `event: progress\ndata: ${JSON.stringify({ ...pptSmokeReviewJob, status: 'EXTRACTING', progressPercent: 55, currentStage: 'EXTRACTING', stageMessage: '正在并行抽取 iter2 三元组与课程大纲...', draft: null })}\n\n`,
        `event: review_ready\ndata: ${JSON.stringify(pptSmokeReviewJob)}\n\n`,
      ].join(''),
    }
  }
  if (path === '/api/ai/admin/ppt-pipeline/jobs/ppt_smoke_01/commit' && method === 'POST') {
    pptSmokeCommitted = true
    return json(pptSmokeOutcome)
  }
  if (path === '/api/ai/admin/ppt-pipeline/jobs/ppt_smoke_01') {
    if (method === 'DELETE') return json({ jobId: 'ppt_smoke_01', cancelled: true })
    if (pptSmokeCommitted) {
      return json({
        ...pptSmokeReviewJob,
        status: 'COMPLETED',
        currentStage: 'COMPLETED',
        stageMessage: pptSmokeOutcome.graphSyncMessage,
        commitOutcome: pptSmokeOutcome,
      })
    }
    return json(pptSmokeReviewJob)
  }
  if (path === '/api/ai/memory') {
    if (method === 'DELETE') return json({ activeEntries: [], totalGraduatedCount: 0, updatedAt: '' })
    return json({
      activeEntries: [
        {
          entryId: 'mem_smoke_01',
          subject: '需求分析',
          predicate: '输出',
          object: '需求规格说明书',
          tripleKey: '需求分析|输出|需求规格说明书',
          knowledgePoint: '软件需求',
          source: 'JOL_ILLUSION',
          sourceLabel: 'JOL 流畅性错觉',
          occurrenceCount: 1,
          verifiedCount: 1,
          targetVerifyCount: 2,
          updatedAt: '2026-12-28T04:00:00Z',
        },
      ],
      totalGraduatedCount: 2,
      updatedAt: '2026-12-28T04:00:00Z',
    })
  }
  if (path.startsWith('/api/ai/memory/') && method === 'DELETE') {
    return json({ activeEntries: [], totalGraduatedCount: 2, updatedAt: '2026-12-28T04:01:00Z' })
  }
  if (path === '/api/ai/memory/interaction' && method === 'POST') {
    return json({
      graduated: false,
      activeCount: 1,
      totalGraduatedCount: 2,
      snapshot: { activeEntries: [], totalGraduatedCount: 2, updatedAt: '2026-12-28T04:01:00Z' },
    })
  }
  if (path === '/api/ai/memory/dialogue-trajectory') {
    if (method === 'DELETE') {
      return json({ entries: [], totalConceptsTracked: 0, methodologyNote: '基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。', updatedAt: '' })
    }
    return json({
      entries: [{ conceptName: '等价类划分', turnsObserved: 3, latestUnderstandingScore: 0.82, emaUnderstandingScore: 0.74, trend: 'IMPROVING', lastAction: 'DIRECT_EXPLAIN', updatedAt: '2026-12-29T08:00:00Z' }],
      totalConceptsTracked: 1,
      methodologyNote: '基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。',
      updatedAt: '2026-12-29T08:00:00Z',
    })
  }
  if (path === '/api/ai/admin/agent-observability/simulacra/latest') {
    return json({ available: false, report: null })
  }
  if (path === '/api/ai/admin/agent-observability/simulacra/run' && method === 'POST') {
    return json({
      available: true,
      report: {
        version: '2026.5-Simulacra-4x3',
        simulatedAt: '2026-12-29T08:00:00Z',
        personaCount: 4,
        turnsPerPersona: 4,
        totalSimulatedTurns: 48,
        armSummaries: [
          { armKey: 'STRATEGY_ALWAYS_DIRECT', armLabel: '全直答基线 (Always-Direct)', avgFinalUnderstanding: 0.56, avgDeltaUnderstanding: 0.285, avgInteractionLoad: 0.30, misconceptionRepairRate: 0.5, overloadRate: 0.0, avgConvergedTurn: 3.75 },
          { armKey: 'STRATEGY_FIXED_PROBING', armLabel: '固定追问基线 (Fixed-Probing)', avgFinalUnderstanding: 0.65, avgDeltaUnderstanding: 0.375, avgInteractionLoad: 0.78, misconceptionRepairRate: 0.5, overloadRate: 0.75, avgConvergedTurn: 3.5 },
          { armKey: 'STRATEGY_EVIDENCE_ADAPTIVE', armLabel: '证据自适应策略 (EAPD)', avgFinalUnderstanding: 0.91, avgDeltaUnderstanding: 0.635, avgInteractionLoad: 0.42, misconceptionRepairRate: 1.0, overloadRate: 0.0, avgConvergedTurn: 2.5 },
        ],
        matrix: [],
        latexTable: '\\begin{table}\\toprule\\bottomrule\\end{table}',
        boundaryNote: '确定性模拟学生状态机仿真结果，用于教学策略消融对照，不替代真人受试者随机对照实验结论。',
      },
    })
  }
  if (path === '/api/ai/admin/teacher-qa-graph/draft-reply' && method === 'POST') {
    return json({
      strategy: body?.strategy || 'STEPWISE_SCAFFOLD',
      strategyLabel: '分步脚手架精讲型',
      draftReply: '建议先明确需求分析与概要设计的先后依赖，再结合项目案例梳理输入输出。',
      pedagogicalMoves: ['重申核心定义', '拆解前后依赖', '指明巩固动作'],
      groundedTriples: ['需求分析 — 前置于 → 概要设计'],
      source: 'RULE_FALLBACK',
      fallbackReason: 'MODEL_NOT_CONFIGURED',
    })
  }
  if (path === '/api/ai/admin/question-bank/generate-drafts' && method === 'POST') {
    return json({
      courseId: body?.courseId || 3,
      knowledgePointId: body?.knowledgePointId || 12,
      knowledgePointName: body?.knowledgePointName || '数据流图',
      bloomLevel: body?.bloomLevel || 'UNDERSTAND',
      source: 'RULE_FALLBACK',
      graphTripleCount: 3,
      drafts: [],
      importJsonPreview: [],
      notice: '已基于图谱关系生成 0 道预览草稿（冒烟桩数据）。',
    })
  }
  if (path === '/api/ai/concept-map/challenge') {
    return json({
      challengeId: 'cm-smoke-1',
      topic: '需求分析',
      anchorConcept: '需求分析',
      conceptNodes: ['需求分析', '概要设计', '详细设计'],
      suggestedRelations: ['前置于', '包含', '产出'],
      referenceEdgeCount: 2,
      available: true,
      notice: '请自行连线构建有向关系图。',
    })
  }
  if (path === '/api/ai/concept-map/evaluate' && method === 'POST') {
    return json({
      challengeId: 'cm-smoke-1',
      topic: '需求分析',
      evaluation: { topologyType: 'CHAIN', topologyLabel: '线性链状型', topologyDescription: '单线连接', connectivityRatio: 0.67, avgDegree: 1, crossLinkCount: 0, alignmentScore: 76, matchedCount: 1, reversedCount: 0, relationMismatchCount: 0, extraneousCount: 0, missingCount: 1, edgeVerdicts: [], missingKeyEdges: [], summaryFeedback: '命中一致关系 1 条。' },
      feynmanCompatibleCovered: 1, feynmanCompatibleMissing: 1, feynmanCompatibleMisconceptions: 0,
    })
  }
  if (path === '/api/diagnosis/goal-pathway' && method === 'POST') {
    return json({
      goalText: body?.goalText || '掌握黑盒测试',
      budgetMinutes: body?.budgetMinutes || 90,
      mappingMode: 'KEYWORD_MATCH',
      matchedTargetNames: ['数据流图'],
      totalClosureCount: 2, masteredSkipCount: 1, gapSkillCount: 1, plannedMinutes: 15, savedMinutes: 15, goalReadinessPercent: 50,
      sprintSteps: [{ stepOrder: 1, knowledgePointId: 12, courseId: 3, name: '数据流图', roleCode: 'GOAL_SKILL', roleLabel: '目标技能', thetaPercent: 42, estimatedMinutes: 15, planType: 'PRACTICE', actionLabel: '靶向专项练习', actionRoute: '/practice?knowledgePointId=12', reason: '直接服务于目标主题', withinBudget: true }],
      overflowSteps: [],
      summaryNote: '跳过 1 个已掌握先修节点。',
    })
  }
  if (path === '/api/ai/case-rubric/generate' && method === 'POST') {
    return json({
      promptId: 'cr-smoke-1',
      topic: body?.topic || '黑盒测试',
      scenarioText: '【软件工程开放案例】请分析黑盒测试方案与等价类划分关系。',
      maxTotalScore: 55,
      rubricDimensions: [{ criterionId: 'r-1', dimensionLabel: '核心概念界定', maxPoints: 30 }],
      available: true, notice: '按图谱 Rubric 核验',
    })
  }
  if (path === '/api/ai/code-clinic/cases') {
    return json([
      {
        caseId: 'sql-concat-injection',
        title: '动态字符串拼接 SQL 查询',
        language: 'java',
        difficulty: '进阶',
        scenario: '请定位高危行并给出修复思路。',
        lines: [
          { lineNo: 1, text: 'public User findByName(String username) {' },
          { lineNo: 2, text: '    String sql = "SELECT id FROM users WHERE name = \'" + username;' },
          { lineNo: 3, text: '    return jdbc.queryForObject(sql, User.class);' },
          { lineNo: 4, text: '}' },
        ],
        principleOptions: ['安全编码 / 防 SQL 注入', '开闭原则 (OCP)'],
      },
    ])
  }
  if (path === '/api/ai/code-clinic/evaluate' && method === 'POST') {
    return json({
      evaluation: {
        caseId: 'sql-concat-injection', score: 95, principleMatched: true,
        expectedPrinciple: '安全编码 / 防 SQL 注入', matchedLines: [2], missedLines: [], lineF1: 1,
        matchedKeywords: ['PreparedStatement'], missedKeywords: [], diagnosisSummary: '走查准确度良好。',
        beforeSnippet: '直接拼接 SQL', afterSnippet: 'PreparedStatement 参数化占位符',
        counterfactualExplanation: '反事实对比：参数化预编译始终将输入视为纯字面量。',
        relatedConcepts: ['SQL注入'],
      },
      graphAvailable: true, evidenceTriples: ['SQL注入 — 防护方式 — 参数化查询'],
    })
  }
  if (path === '/api/ai/debate/topics') {
    return json([
      { topicId: 'waterfall-vs-agile', title: '瀑布模型 vs 敏捷迭代', proConcept: '瀑布模型', conConcept: '敏捷迭代', tradeOffPrompt: '如何权衡？' },
    ])
  }
  if (path === '/api/ai/debate/start' && method === 'POST') {
    return json({
      debateId: 'db-smoke-1', title: '瀑布模型 vs 敏捷迭代',
      advocate: { roleName: '方案倡导者', stanceConcept: '瀑布模型', argumentText: '强调阶段基线与文档规范。', evidenceTriples: ['需求分析 — 前置于 → 概要设计'] },
      reviewer: { roleName: '架构审查官', stanceConcept: '敏捷迭代', argumentText: '强调小步快跑与快速响应变化。', evidenceTriples: [] },
      guidingQuestion: '请给出你的权衡裁决。', source: 'RULE_FALLBACK',
    })
  }
  if (path === '/api/ai/faded-example/generate' && method === 'POST') {
    return json({
      sessionId: 'fade-smoke-1',
      topic: body?.topic || '需求分析',
      graphAvailable: true,
      stage1Chain: [{ stepOrder: 1, subject: '干系人访谈', predicate: '输入', object: '需求分析', explanation: '示例锚点 1：仅展示前驱关系，不剧透后续挖空。' }],
      stage2Prompt: '请补全「需求分析」的输出文档：',
      stage2Options: [
        { key: 'A', text: '需求分析 — 输出 → 软件需求规格说明书' },
        { key: 'B', text: '软件需求规格说明书 — 输出 → 需求分析' },
      ],
      stage3Prompt: '独立变式迁移：',
      stage3Options: [
        { key: 'A', text: 'SRS 指导后续概要设计' },
        { key: 'B', text: '跳过需求评审直接上线' },
      ],
      academicNote: '三阶渐隐样例，用于减缓初学者外在认知负荷。',
    })
  }
  if (path === '/api/ai/blackbox-lab/cases') {
    return json([
      {
        caseId: 'exam-grade-tier',
        title: '考试成绩百分制分档',
        difficulty: '基础',
        specification: '输入整数成绩 score（0 ≤ score ≤ 100），分档：90-100 优秀，80-89 良好，60-79 及格，0-59 不及格。',
        inputFormatHint: '单个整数成绩，如：85',
        exampleInput: '85',
        validPartitionCount: 4,
        invalidPartitionCount: 3,
        boundaryTargetCount: 7,
        relatedConcepts: ['等价类划分', '边界值分析'],
      },
    ])
  }
  if (path === '/api/ai/blackbox-lab/evaluate' && method === 'POST') {
    return json({
      evaluation: {
        caseId: 'exam-grade-tier', score: 92, passed: true,
        validEpCoverage: 1, invalidEpCoverage: 1, onPointCoverage: 1, offPointCoverage: 1, inPointCoverage: 1, bvaCoverage: 1,
        submittedCount: 1, uniqueInputCount: 1, redundantCaseCount: 0,
        items: [{ id: 'ep-g-b', category: 'EP_VALID', label: '良好档 [80,89]', covered: true }],
        missedHints: [], summaryFeedback: '覆盖表现良好：有效/无效等价类与边界值均已覆盖。',
        relatedConcepts: ['等价类划分', '边界值分析'],
      },
      graphAvailable: true,
      groundedEvidence: ['等价类划分 — 配合 → 边界值分析'],
      coachingNote: '建议迁移至单元测试断言形成回归。',
    })
  }
  if (path === '/api/ai/srs-clinic/cases') {
    return json([
      {
        caseId: 'login-fast-response',
        title: '登录响应时间未量化',
        difficulty: '基础',
        rawRequirement: '系统应在用户输入账号密码后快速完成登录验证，高峰期也要流畅响应。',
        contextNote: '高校教务系统认证模块 SRS 草案',
        tagOptions: [
          { tagKey: 'VAGUE_ADJECTIVE', label: '模糊形容词 / 主观表述' },
          { tagKey: 'UNQUANTIFIED_NFR', label: '非功能指标未量化' },
          { tagKey: 'MISSING_EXCEPTION', label: '缺失前置或异常分支' },
        ],
      },
    ])
  }
  if (path === '/api/ai/srs-clinic/evaluate' && method === 'POST') {
    return json({
      evaluation: {
        caseId: 'login-fast-response', score: 90, passed: true, tagF1: 1,
        matchedTags: ['VAGUE_ADJECTIVE', 'UNQUANTIFIED_NFR'], missedTags: [], wrongTags: [],
        quantifiedMetricsFound: 2, hasTestableCondition: true, remainingVagueTerms: [],
        feedbackSummary: '诊断与改写达标。',
        referenceRewrite: '当 500 并发用户登录时，P95 响应时间应 ≤ 1.5s。',
        relatedConcepts: ['需求分析'],
      },
      graphAvailable: true,
      groundedEvidence: ['需求分析 — 输出 → 需求规格说明书'],
      coachingNote: '可作为黑盒测试设计输入。',
    })
  }
  if (path === '/api/ai/parsons/generate' && method === 'POST') {
    return json({
      sessionId: 'prs-smoke-1', topic: body?.topic || '软件开发 V 模型', difficulty: body?.difficulty || 'STANDARD',
      source: 'SE_TEMPLATE_FALLBACK', graphAvailable: false,
      promptInstruction: '标准档：请剔除 1 项干扰步骤并还原正确顺序。',
      blocks: [
        { stepId: 's2', text: '概要设计与模块划分', locked: false },
        { stepId: 's1', text: '需求分析与确认（SRS）', locked: false },
        { stepId: 'd1', text: '跳过需求确认直接编写全部代码', locked: false },
      ],
      expectedValidCount: 2, distractorCount: 1,
      academicNote: '经典软件工程生命周期流程模板（零编造图谱边）。',
    })
  }
  if (path === '/api/ai/parsons/verify' && method === 'POST') {
    return json({
      sessionId: 'prs-smoke-1',
      verification: {
        score: 100, passed: true, exactMatch: true, kendallConsistency: 1, distractorExclusionRate: 1,
        inversionCount: 0, includedDistractors: [], firstMisplacedStepLabel: '', feedback: '完全正确！',
      },
      expectedOrderLabels: ['需求分析与确认（SRS）', '概要设计与模块划分'],
    })
  }
  if (path === '/api/ai/admin/agent-observability/golden-eval/latest') {
    return json({ available: false, report: null })
  }
  if (path === '/api/ai/admin/agent-observability/golden-eval/run' && method === 'POST') {
    return json({
      available: true,
      report: {
        benchmarkVersion: '2026.6-Golden-96',
        evaluatedAt: '2026-12-30T05:25:00Z',
        totalCases: 96,
        passedCases: 96,
        passRate: 1,
        macroF1: 1,
        durationMs: 28,
        suites: [
          { suiteKey: 'INTENT_ROUTING', suiteLabel: '混合意图识别与动态工具裁剪（6 类）', primaryMetricLabel: 'Macro-F1', totalCases: 12, passedCases: 12, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 5 },
          { suiteKey: 'CRAG_EVIDENCE_GATE', suiteLabel: 'CRAG 检索充分度三档门控与改写', primaryMetricLabel: 'Macro-F1', totalCases: 9, passedCases: 9, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 4 },
          { suiteKey: 'KG_FVA_COUNTERFACTUAL', suiteLabel: 'KG-FVA 忠实度与反事实微扰检出', primaryMetricLabel: 'Detection-F1', totalCases: 12, passedCases: 12, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 5 },
          { suiteKey: 'RUNTIME_LOOP_GUARD', suiteLabel: '运行时参数护栏、死循环与状态机守卫', primaryMetricLabel: 'Pass-F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 2 },
          { suiteKey: 'EAPD_SCAFFOLD_POLICY', suiteLabel: 'EAPD + LAS-SRL 自适应教学对话决策树', primaryMetricLabel: 'Policy-F1', totalCases: 9, passedCases: 9, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 5 },
          { suiteKey: 'CROSS_GRAPH_TOPOLOGY', suiteLabel: 'Space 3 跨图先修环路、矛盾拦截与 EDC 消歧', primaryMetricLabel: 'Audit-F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 3 },
          { suiteKey: 'CONCEPT_MAP_ALIGNMENT', suiteLabel: '学生自建概念图双对齐诊断', primaryMetricLabel: 'Align-F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
          { suiteKey: 'KG_RUBRIC_GRADING', suiteLabel: '开放案例 KG-Rubric 采分核验', primaryMetricLabel: 'Rubric-F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
          { suiteKey: 'VARIANT_MERMAID', suiteLabel: '变式题 V12 与 .mmd 建模诊断', primaryMetricLabel: 'Contract F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
          { suiteKey: 'SE_CLINIC_FADED', suiteLabel: '代码诊所 / 渐隐样例 / 反事实追问', primaryMetricLabel: 'Clinic F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
          { suiteKey: 'BLACKBOX_EP_BVA', suiteLabel: '黑盒 EP/BVA 测试设计实验台', primaryMetricLabel: 'Coverage F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
          { suiteKey: 'SRS_AMBIGUITY', suiteLabel: 'SRS / User Story 需求歧义诊所', primaryMetricLabel: 'Audit F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
          { suiteKey: 'KG_PARSONS', suiteLabel: '图谱驱动分层 Parsons 流程拼装', primaryMetricLabel: 'Order F1', totalCases: 6, passedCases: 6, accuracy: 1, precision: 1, recall: 1, f1Score: 1, durationMs: 1 },
        ],
        failures: [],
      },
    })
  }
  if (path === '/api/ai/dependencies') return json({ configured: true, pythonKnowledgeStatus: 'UP', rankedModelEnabled: false, rankedModelConfigured: false, rankedModelStatus: 'DISABLED' })
  if (path === '/api/system/status') return json({ checkedAt: new Date().toISOString(), dependencies: [{ key: 'mysql', label: 'MySQL', status: 'UP', impact: '' }, { key: 'python', label: 'Python Bridge', status: 'UP', impact: '' }] })
  if (path.startsWith('/api/ai/')) return json({ answer: '演示回答', mode: 'DIRECT', hasEvidence: true, triples: [], entities: [], error: null })
  return json({})
}

await access(path.join(root, 'dist/index.html')).catch(() => { throw new Error('Run npm run build before the visual smoke test') })
const server = await preview({ root, configFile: path.join(root, 'vite.config.ts'), preview: { host: '127.0.0.1', port: 0, strictPort: true, proxy: {} } })
const visualScenarios = {
  STUDENT: [
    { route: '/courses?courseId=3&sectionId=32', name: 'course-notes', async check(page) {
      const floatingDock = page.getByTestId('course-floating-actions')
      await floatingDock.waitFor({ state: 'visible' })
      const readingBox = await page.locator('article.study-reading').boundingBox()
      const floatBox = await floatingDock.boundingBox()
      if (!readingBox || !floatBox || floatBox.x < readingBox.x + readingBox.width - 1) {
        throw new Error('Course floating action dock must sit cleanly to the right of reading article without overlap')
      }
      const tocLast = page.locator('[data-testid="section-toc"] .section-toc-item').last()
      await tocLast.hover()
      await page.waitForTimeout(350)
      const tocOverflowRight = await page.evaluate(() => {
        const toc = document.querySelector('[data-testid="section-toc"]')
        const last = toc?.querySelector('.section-toc-item:last-of-type')
        if (!toc || !last) return 0
        return last.getBoundingClientRect().right - toc.getBoundingClientRect().right
      })
      if (tocOverflowRight > 1) {
        throw new Error(`Rightmost section-toc pill clipped by ${tocOverflowRight.toFixed(2)}px on hover`)
      }
      await page.getByTestId('course-section-bookmark').click()
      await page.getByTestId('course-bookmark-notice').waitFor()
      await page.getByTestId('course-section-note').click()
      const dialog = page.getByTestId('note-composer-dialog')
      await dialog.waitFor({ state: 'visible' })
      const box = await dialog.boundingBox()
      const vp = page.viewportSize()
      if (!box || box.width < 280 || box.height < 140 || box.y < 0 || (vp && box.y + box.height > vp.height)) {
        throw new Error('Note composer dialog did not render visibly inside viewport')
      }
      await page.getByLabel('笔记内容').waitFor({ state: 'visible' })
      await page.getByText('先画系统边界').waitFor()
      await page.keyboard.press('Escape')
      await dialog.waitFor({ state: 'hidden' })
      await page.getByTestId('course-section-note').click()
      await dialog.waitFor({ state: 'visible' })
      await page.getByTestId('note-quick-tags').waitFor({ state: 'visible' })
      const presetTag = page.getByTestId('note-preset-tag-核心概念')
      await presetTag.click()
      if (await presetTag.getAttribute('aria-pressed') !== 'true') throw new Error('System preset tag did not toggle active state')
      if (!await page.getByLabel('笔记标签').inputValue().then(v => v.includes('核心概念'))) throw new Error('System preset tag did not append to tag input')
    } },
    { route: '/courses?courseId=3&sectionId=32', name: 'course-scroll-read', async check(page) {
      await page.getByRole('button', { name: '标记本节已读' }).waitFor()
      await page.evaluate(() => {
        window.scrollTo({ top: document.documentElement.scrollHeight, behavior: 'instant' })
      })
      await page.locator('.auto-read-status').waitFor()
      await page.getByRole('button', { name: /已读 · 撤销标记/ }).waitFor()
    } },
    { route: '/courses', name: 'course-empty', check: page => page.getByText('本课程的阅读内容正在准备中。', { exact: false }).waitFor() },
    { route: '/knowledge', name: 'graph-offline', async check(page) {
      await page.getByText('等待知识服务连接').waitFor()
      if (await page.locator('.graph-panel canvas, .evidence-triple-card').count()) throw new Error('Unavailable graph rendered replacement data')
    } },
    { route: '/knowledge', name: 'graph-evidence', async check(page) {
      await page.locator('.graph-panel canvas').first().waitFor()
      await page.getByRole('button', { name: '查看详情' }).click()
      await page.locator('.evidence-triple-card').first().waitFor()
      await page.getByTestId('evidence-subject-badge').filter({ hasText: '软件测试' }).first().waitFor()
    } },
    { route: '/knowledge', name: 'graph-3d', async check(page) {
      await page.locator('.graph-panel canvas').first().waitFor()
      await page.getByRole('button', { name: '3D 图谱', exact: true }).click()
      const canvas = page.getByTestId('three-graph-canvas').locator('canvas')
      await canvas.waitFor()
      // A WebGL canvas with only its flat background passes DOM visibility checks.
      const sample = () => canvas.evaluate(element => {
        const image = document.createElement('canvas')
        image.width = image.height = 64
        const ctx = image.getContext('2d')
        ctx.drawImage(element, 0, 0, 64, 64)
        const rgba = ctx.getImageData(0, 0, 64, 64).data
        const rgb = []
        for (let i = 0; i < rgba.length; i += 4) rgb.push((rgba[i] << 16) | (rgba[i + 1] << 8) | rgba[i + 2])
        return rgb
      })
      await page.getByText('交互分析').waitFor()
      const before = await sample()
      if (new Set(before).size < 6) throw new Error('3D viewport has no visible graph')
      const bounds = await canvas.boundingBox()
      const x = bounds.x + bounds.width / 2
      const y = bounds.y + bounds.height / 2
      await page.mouse.move(x, y)
      await page.mouse.down()
      await page.mouse.move(x + 85, y + 20, { steps: 5 })
      await page.mouse.up()
      const after = await sample()
      if (before.every((color, i) => color === after[i])) throw new Error('3D viewport did not react to dragging')
    } },
    { route: '/knowledge?entity=%E9%9C%80%E6%B1%82%E5%88%86%E6%9E%90', name: 'concept-comparison', async check(page) {
      await page.getByTestId('graph-mode-compare').click()
      await page.getByTestId('concept-comparison-panel').waitFor()
      await page.getByTestId('compare-preset-sa-ooa').click()
      await page.getByTestId('compare-matrix').waitFor()
      const sharedCol = page.getByTestId('compare-col-shared')
      if (!(await sharedCol.innerText()).includes('需求分析')) {
        throw new Error('Concept comparison did not render expected shared concept node')
      }
      await page.getByTestId('compare-focus-shared-需求分析').click()
      await page.getByTestId('knowledge-graph').waitFor()
    } },
    { route: '/dashboard', name: 'dashboard-retention', async check(page) {
      await page.getByTestId('dashboard-retention-alerts').waitFor()
      await page.getByTestId('dashboard-retention-rule').waitFor()
    } },
    { route: '/knowledge?view=path&knowledgePointId=13', name: 'prerequisite-path', async check(page) {
      await page.getByTestId('path-node').first().waitFor()
      await page.getByTestId('path-retention-rule').waitFor()
      await page.getByTestId('path-retention-alert-11').waitFor()
    } },
    { route: '/mastery-map', name: 'mastery-data', async check(page) {
      await page.locator('.mastery-canvas canvas').first().waitFor()
      await page.getByTestId('mastery-retention-rule').waitFor()
      await page.getByTestId('mastery-retention-alert-11').waitFor()
      await page.getByRole('button', { name: '全屏图谱', exact: true }).click()
      await page.waitForFunction(() => {
        const vp = document.querySelector('.visualization-viewport')
        const stage = document.querySelector('.visualization-stage')
        const canvas = document.querySelector('.mastery-canvas canvas')
        const heading = document.querySelector('.visualization-heading')
        const legend = document.querySelector('.visualization-footer')
        if (!vp || !stage || !canvas || !heading || !legend) return false
        const s = stage.getBoundingClientRect()
        const c = canvas.getBoundingClientRect()
        const h = heading.getBoundingClientRect()
        const l = legend.getBoundingClientRect()
        return vp.classList.contains('is-fullscreen')
          && Math.abs(s.width - window.innerWidth) <= 2
          && Math.abs(s.height - window.innerHeight) <= 2
          && Math.abs(c.height - s.height) <= 2
          && h.top >= s.top && h.bottom <= s.bottom
          && l.top >= s.top && l.bottom <= s.bottom
      })
      await page.screenshot({ path: path.join(auditDir, `mastery-fullscreen-${page.viewportSize().width}x${page.viewportSize().height}.png`) })
      await page.getByRole('button', { name: '退出全屏', exact: true }).click()
      await page.waitForFunction(() => !document.querySelector('.visualization-viewport')?.classList.contains('is-fullscreen'))
      await page.locator('.mastery-node h2').first().click()
      await page.locator('.evidence-drawer.open').getByText('当前节点：', { exact: false }).waitFor()
      if (await page.locator('.evidence-triple-card').count()) throw new Error('Mastery graph rendered synthetic triples')
    } },
    { route: '/tutor?courseId=3&sectionId=32&entity=数据流图', name: 'tutor-history', async check(page) {
      if (await page.locator('.tutor-mode-selector, .compare-toggle, .tutor-aside').count()) throw new Error('Legacy mode selector or strategy aside leaked in tutor view')
      if (!await page.locator('.app-shell.is-sidebar-collapsed').count()) throw new Error('Tutor route should auto-collapse the main platform sidebar')
      if (await page.locator('.student-sections-strip').count()) throw new Error('Legacy horizontal student-sections-strip should not render')
      if (await page.locator('.tutor-topbar').count()) throw new Error('Legacy bordered tutor-topbar should be replaced by borderless tutor-canvas-header')
      if (!await page.locator('.tutor-canvas-header').count()) throw new Error('Borderless tutor-canvas-header should be present')
      if (page.viewportSize().width === 1280) {
        const headerHeight = await page.locator('.tutor-canvas-header').evaluate(el => Math.round(el.getBoundingClientRect().height))
        if (headerHeight > 52) throw new Error(`1280x800 tutor-canvas-header wrapped to height=${headerHeight}px`)
        await page.screenshot({ path: path.join(auditDir, 'tutor-header-1280x800.png'), animations: 'disabled' })
      }
      await page.getByTestId('tutor-memory-trigger').click()
      await page.getByTestId('tutor-memory-panel').waitFor({ state: 'visible' })
      if (page.viewportSize().width === 1280) {
        await page.screenshot({ path: path.join(auditDir, 'tutor-episodic-memory-1280x800.png'), animations: 'disabled' })
      }
      await page.keyboard.press('Escape')
      await page.getByTestId('tutor-memory-panel').waitFor({ state: 'detached' })
      const toggleGap = await page.evaluate(() => {
        const sidebar = document.querySelector('.sidebar')?.getBoundingClientRect()
        const toggle = document.querySelector('[data-testid="sidebar-collapse-toggle"]')?.getBoundingClientRect()
        return sidebar && toggle ? toggle.left - sidebar.right : 999
      })
      if (toggleGap > 24) throw new Error(`Sidebar collapse toggle should stay close to sidebar edge (gap=${toggleGap})`)
      const breadcrumbText = await page.locator('.breadcrumb').innerText()
      if (!breadcrumbText.includes('图谱与助教') || !breadcrumbText.includes('AI 学习助教')) throw new Error(`Breadcrumb did not sync active tutor menu hierarchy: ${breadcrumbText}`)
      await page.getByTestId('breadcrumb-page-switcher').click()
      await page.getByTestId('breadcrumb-menu').waitFor({ state: 'visible' })
      await page.keyboard.press('Escape')
      await page.getByTestId('breadcrumb-menu').waitFor({ state: 'detached' })
      const hintSwitch = page.getByTestId('tutor-hint-toggle')
      if (await hintSwitch.getAttribute('aria-checked') !== 'false') throw new Error('Step-hint switch should default to off')
      await hintSwitch.click()
      if (await hintSwitch.getAttribute('aria-checked') !== 'true') throw new Error('Step-hint switch did not toggle on')
      await hintSwitch.click()
      if (await hintSwitch.getAttribute('aria-checked') !== 'false') throw new Error('Step-hint switch did not toggle back off')
      await page.locator('.primary-nav .nav-item').first().hover()
      const flyout = page.getByTestId('sidebar-flyout-menu')
      await flyout.waitFor({ state: 'visible' })
      if (!(await flyout.locator('.nav-flyout-item').count())) throw new Error('Collapsed sidebar flyout menu should display submenu items')
      await page.mouse.move(480, 480)
      await flyout.waitFor({ state: 'detached' })
      if (!await page.locator('.tutor-sidebar-pane.is-collapsed').count()) throw new Error('Context-driven tutor entry should auto-collapse the sidebar')
      await page.getByTestId('tutor-expand-sidebar').click()
      await page.waitForFunction(() => {
        const pane = document.querySelector('.tutor-sidebar-pane')
        return pane && pane.getBoundingClientRect().width >= 220
      })
      await page.getByRole('button', { name: '需求规格说明书练习', exact: true }).click()
      await page.locator('.tutor-assistant-body pre').waitFor()
      await page.locator('[data-testid="mermaid-svg-stage"] svg').waitFor()
      const evidenceDetails = page.locator('.tutor-assistant-body details.evidence-block')
      if (await evidenceDetails.evaluate(el => el.open)) throw new Error('Tutor graph evidence should be collapsed by default')
      const firstCite = page.getByTestId('inline-citation-1').first()
      await firstCite.scrollIntoViewIfNeeded()
      await page.waitForTimeout(120)
      await firstCite.hover()
      const popover = page.getByTestId('citation-popover-1').first()
      await popover.waitFor({ state: 'visible' })
      await page.waitForFunction(() => {
        const pop = document.querySelector('[data-testid="citation-popover-1"]')
        const link = pop?.querySelector('[data-testid="citation-popover-graph-1"]')
        if (!pop || !link) return false
        const r = pop.getBoundingClientRect()
        return r.width > 120 && r.left >= 0 && r.right <= window.innerWidth
      })
      await firstCite.click()
      await page.waitForFunction(() => {
        const d = document.querySelector('.tutor-assistant-body details.evidence-block')
        const highlighted = document.querySelector('[data-testid="evidence-triple-1"]')
        return Boolean(d?.hasAttribute('open') && highlighted?.classList.contains('is-highlighted'))
      })
      await page.getByTestId('evidence-triple-subject').filter({ hasText: '软件测试' }).first().waitFor()
      await page.getByTestId('tutor-citation-drawer').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-citation-close').click()
      await page.getByTestId('tutor-citation-drawer').waitFor({ state: 'detached' })
      await page.getByText('需求规格说明书').first().waitFor()
    } },
    { route: '/tutor?courseId=3&sectionId=32&entity=数据流图', name: 'tutor-agent-trace', async check(page) {
      const socraticSwitch = page.getByTestId('tutor-socratic-switch')
      const hintSwitch = page.getByTestId('tutor-hint-toggle')
      if (await socraticSwitch.getAttribute('aria-checked') !== 'false') throw new Error('Socratic switch should default to off')
      await hintSwitch.click()
      if (await hintSwitch.getAttribute('aria-checked') !== 'true') throw new Error('Step-hint switch should toggle on before exclusivity check')
      await socraticSwitch.click()
      if (await socraticSwitch.getAttribute('aria-checked') !== 'true') throw new Error('Socratic switch did not toggle on')
      if (await hintSwitch.getAttribute('aria-checked') !== 'false') throw new Error('Step-hint switch should turn off when Socratic switch activates')
      await page.locator('#question-input').fill('结合我的掌握度解释数据流图加工命名规范？')
      await page.getByTestId('tutor-send').click()
      const traceDetails = page.getByTestId('tutor-agent-trace').first()
      await traceDetails.waitFor({ state: 'visible' })
      if (await traceDetails.evaluate(el => el.open)) throw new Error('Agent trace panel should be collapsed by default')
      await traceDetails.locator('summary').click()
      await page.waitForFunction(() => {
        const el = document.querySelector('[data-testid="tutor-agent-trace"]')
        return Boolean(el?.hasAttribute('open') && document.querySelectorAll('[data-testid="tutor-agent-trace-step"]').length >= 3)
      })
      await page.getByTestId('tutor-trace-socratic-badge').first().waitFor({ state: 'visible' })
      await page.getByText('总控助教').first().waitFor()
      await page.getByText('学情诊断专员').first().waitFor()
    } },
    { route: '/tutor?courseId=3&sectionId=32&entity=数据流图', name: 'tutor-hitl-card', async check(page) {
      await page.locator('#question-input').fill('请帮我总结数据流图规范并安排学习建议')
      await page.getByTestId('tutor-send').click()
      const noteCard = page.getByTestId('hitl-proposal-card-prop-smoke-note').first()
      const planCard = page.getByTestId('hitl-proposal-card-prop-smoke-plan').first()
      await noteCard.waitFor({ state: 'visible' })
      await planCard.waitFor({ state: 'visible' })
      await noteCard.getByTestId('hitl-edit-toggle').click()
      await noteCard.getByTestId('hitl-edit-title').fill('数据流图规范核心辨析')
      await noteCard.getByTestId('hitl-approve-btn').click()
      await noteCard.getByTestId('hitl-approved-outcome').waitFor({ state: 'visible' })
      await noteCard.getByTestId('hitl-open-target').waitFor({ state: 'visible' })
      await planCard.getByTestId('hitl-reject-btn').click()
      await planCard.getByTestId('hitl-rejected-outcome').waitFor({ state: 'visible' })
    } },
    { route: '/tutor?courseId=3&sectionId=32&entity=数据流图', name: 'tutor-workspace-and-fanout', async check(page) {
      await page.locator('#question-input').fill('结合我的薄弱点梳理数据流图知识图谱先修关系并生成复习讲义文件')
      await page.getByTestId('tutor-send').click()
      await page.getByTestId('tutor-trace-parallel-badge').first().waitFor({ state: 'visible' })
      await page.getByTestId('tutor-workspace-badge').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-workspace-toggle').click()
      const drawer = page.getByTestId('tutor-workspace-drawer')
      await drawer.waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-workspace-split').waitFor({ state: 'visible' })
      await page.waitForFunction(() => {
        const el = document.querySelector('[data-testid="tutor-workspace-drawer"]')
        return Boolean(el && !el.classList.contains('ws-drawer-slide-enter-active') && el.getBoundingClientRect().width >= 360)
      })
      await page.waitForTimeout(200)
      const zOrder = await page.evaluate(() => {
        const list = document.querySelector('[data-testid="tutor-workspace-list-pane"]')
        const content = document.querySelector('[data-testid="tutor-workspace-content-pane"]')
        return {
          listZ: list ? Number(getComputedStyle(list).zIndex) || 0 : 0,
          contentZ: content ? Number(getComputedStyle(content).zIndex) || 0 : 0,
          beforeContentW: content ? Math.round(content.getBoundingClientRect().width) : 0,
        }
      })
      if (zOrder.contentZ <= zOrder.listZ) {
        throw new Error(`Workspace content z-index (${zOrder.contentZ}) must exceed list z-index (${zOrder.listZ})`)
      }
      const resizerBox = await drawer.getByTestId('tutor-workspace-pane-resizer').boundingBox()
      if (!resizerBox) throw new Error('Missing workspace pane resizer')
      await page.mouse.move(resizerBox.x + resizerBox.width / 2, resizerBox.y + resizerBox.height / 2)
      await page.mouse.down()
      await page.mouse.move(resizerBox.x - 60, resizerBox.y + resizerBox.height / 2, { steps: 6 })
      await page.mouse.up()
      await page.waitForTimeout(150)
      const afterContentW = await drawer.getByTestId('tutor-workspace-content-pane').evaluate(el => Math.round(el.getBoundingClientRect().width))
      if (afterContentW <= zOrder.beforeContentW + 15) {
        throw new Error(`Dragging workspace split left should widen content pane (${zOrder.beforeContentW} -> ${afterContentW})`)
      }
      await drawer.getByTestId('tutor-workspace-pane-resizer').dblclick()
      await drawer.getByTestId('tutor-workspace-preview').waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-workspace-tab-diff').click()
      await drawer.getByTestId('tutor-workspace-diff').waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-workspace-file-错题巩固清单.csv').click()
      await drawer.getByTestId('tutor-workspace-tab-preview').click()
      await drawer.locator('.ws-csv-table').waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-workspace-download').click()
      await drawer.getByTestId('tutor-workspace-save-note-toggle').click()
      await drawer.getByTestId('tutor-workspace-save-note-submit').click()
      await drawer.getByTestId('tutor-workspace-note-success').waitFor({ state: 'visible' })
      await page.keyboard.press('Tab')
      const focusInsideDrawer = await page.evaluate(() => Boolean(document.querySelector('[data-testid="tutor-workspace-drawer"]')?.contains(document.activeElement)))
      if (!focusInsideDrawer) throw new Error('Tab escaped TutorWorkspaceDrawer focus trap')
      if (page.viewportSize().width === 1280) {
        await page.screenshot({ path: path.join(auditDir, 'tutor-workspace-drawer-1280x800.png'), animations: 'disabled' })
      }
    } },
    { route: '/tutor?courseId=3&sectionId=32&entity=数据流图', name: 'tutor-intent-plan-localfs', async check(page) {
      await page.getByTestId('tutor-workspace-toggle').click()
      const drawer = page.getByTestId('tutor-workspace-drawer')
      await drawer.waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-local-dir-mount').click()
      await drawer.getByTestId('tutor-local-dir-name').getByText('软工本机笔记').waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-local-chip-本地复习提纲.md').click()
      await page.getByTestId('tutor-local-file-pill').waitFor({ state: 'visible' })
      // 遮罩抽屉开启期间点击遮罩收起，再操作底层提问输入框
      await page.getByTestId('tutor-workspace-backdrop').click({ position: { x: 24, y: 200 } })
      await drawer.waitFor({ state: 'hidden' })

      const input = page.locator('#question-input')
      await input.fill('/')
      await page.getByTestId('tutor-slash-menu').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-slash-option-plan').dispatchEvent('mousedown')
      await page.getByTestId('tutor-intent-hint-chip').getByText('/plan').waitFor({ state: 'visible' })

      await input.fill('结合我的本地提纲制定数据流图三步复习计划')
      await page.getByTestId('tutor-send').click()

      await page.getByTestId('tutor-trace-intent-badge').first().waitFor({ state: 'visible' })
      await page.getByTestId('tutor-trace-pruned-badge').first().getByText('已裁剪 8/10 工具').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-execution-plan-count').first().getByText('2/2 步').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-execution-plan-status').first().getByText('规划已完成').waitFor({ state: 'visible' })

      await page.getByTestId('tutor-workspace-toggle').click()
      await drawer.waitFor({ state: 'visible' })
      await drawer.getByTestId('tutor-workspace-preview-local-write').click()
      await drawer.getByTestId('tutor-local-diff-card').waitFor({ state: 'visible' })
      const preWrites = await page.evaluate(() => (window).__smokeLocalFsWrites?.length ?? 0)
      if (preWrites !== 0) throw new Error('Local FS write occurred before HITL confirmation')
      await page.screenshot({ path: path.join(auditDir, `tutor-intent-plan-localfs-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
      await drawer.getByTestId('tutor-local-write-confirm').click()
      await drawer.getByTestId('tutor-local-success').waitFor({ state: 'visible' })
      const postWrites = await page.evaluate(() => (window).__smokeLocalFsWrites?.length ?? 0)
      if (postWrites !== 1) throw new Error(`Expected 1 local FS write after confirm, got ${postWrites}`)
    } },
    { route: '/tutor', name: 'tutor-runtime-steer-resume', async check(page) {
      await page.evaluate(() => {
        const origFetch = window.fetch.bind(window)
        window.__origSmokeFetch = origFetch
        window.__smokeFinishAskStream = null
        window.fetch = async (input, init) => {
          const urlStr = typeof input === 'string' ? input : (input instanceof Request ? input.url : String(input))
          if (urlStr.includes('/api/ai/ask/stream')) {
            const encoder = new TextEncoder()
            let streamCtrl = null
            const stream = new ReadableStream({
              start(ctrl) {
                streamCtrl = ctrl
                ctrl.enqueue(encoder.encode(`event: status\ndata: ${JSON.stringify({ stage: 'orchestrating' })}\n\n`))
                ctrl.enqueue(encoder.encode(`event: loop_state\ndata: ${JSON.stringify({
                  runId: 'run_smoke_01',
                  fromState: 'CREATED',
                  toState: 'REASONING',
                  stepIndex: 1,
                  summary: '启动学习规划与图谱检索分析',
                  checkpointSaved: true,
                  durationMs: 120,
                })}\n\n`))
                ctrl.enqueue(encoder.encode(`event: delta\ndata: ${JSON.stringify({ text: '正在并行对比软件工程核心阶段与测试策略…' })}\n\n`))
              },
            })
            window.__smokeFinishAskStream = () => {
              if (!streamCtrl) return
              const ctrl = streamCtrl
              streamCtrl = null
              ctrl.enqueue(encoder.encode(`event: loop_state\ndata: ${JSON.stringify({
                runId: 'run_smoke_01',
                fromState: 'ACTING',
                toState: 'PAUSED_FOR_STEER',
                stepIndex: 2,
                stopReason: 'USER_STEER_ABORT',
                stopCategory: 'EXTERNAL_OR_HUMAN_INTERRUPT',
                summary: '收到学生中途暂停指令，已落盘步级快照',
                checkpointSaved: true,
                durationMs: 420,
              })}\n\n`))
              ctrl.enqueue(encoder.encode(`event: done\ndata: ${JSON.stringify({
                mode: 'RANKED',
                answer: '已完成前序图谱检索，收到暂停指令并保存第 2 步快照。',
                triples: [
                  { subject: '瀑布模型', predicate: '适用场景', object: '需求明确且变更少的系统', confidence: 0.94 },
                ],
                runId: 'run_smoke_01',
                finalLoopState: 'PAUSED_FOR_STEER',
                stopReason: 'USER_STEER_ABORT',
                checkpointCount: 2,
                resumable: true,
              })}\n\n`))
              ctrl.close()
            }
            return new Response(stream, {
              status: 200,
              headers: { 'Content-Type': 'text/event-stream; charset=utf-8' },
            })
          }
          return origFetch(input, init)
        }
      })

      const onRequestFinished = (req) => {
        if (req.url().includes('/api/ai/runs/run_smoke_01/steer') && req.method() === 'POST') {
          const postData = req.postData() || ''
          if (postData.includes('ABORT')) {
            setTimeout(() => {
              void page.evaluate(() => window.__smokeFinishAskStream?.()).catch(() => {})
            }, 40)
          }
        }
      }
      page.on('requestfinished', onRequestFinished)

      try {
        await page.locator('#question-input').fill('请对比瀑布模型与敏捷开发的适用场景')
        await page.getByTestId('tutor-send').click()
        const steerBar = page.getByTestId('tutor-steer-bar')
        await steerBar.waitFor({ state: 'visible' })

        const layoutMetrics = await page.evaluate(() => {
          const bar = document.querySelector('[data-testid="tutor-steer-bar"]')
          const avatar = document.querySelector('[data-testid="tutor-avatar-stage"]')
          const appendBtn = document.querySelector('[data-testid="tutor-steer-append"]')
          const abortBtn = document.querySelector('[data-testid="tutor-steer-abort"]')
          const b = bar?.getBoundingClientRect()
          const a = avatar?.getBoundingClientRect()
          const overlap = Boolean(b && a && a.width > 0 && a.height > 0 && !(b.right <= a.left || b.left >= a.right || b.bottom <= a.top || b.top >= a.bottom))
          return {
            overlap,
            appendHeight: appendBtn?.getBoundingClientRect().height || 0,
            abortHeight: abortBtn?.getBoundingClientRect().height || 0,
            overflowX: document.documentElement.scrollWidth - window.innerWidth,
          }
        })
        if (layoutMetrics.overlap) throw new Error('Expected tutor-steer-bar not to overlap tutor-avatar-stage')
        if (layoutMetrics.appendHeight < 24 || layoutMetrics.abortHeight < 24) throw new Error(`Expected steer buttons not squeezed, got ${JSON.stringify(layoutMetrics)}`)
        if (layoutMetrics.overflowX > 1) throw new Error(`Expected zero horizontal overflow during steer, got ${layoutMetrics.overflowX}`)

        await page.getByTestId('tutor-steer-input').fill('请改用表格对比')
        await page.getByTestId('tutor-steer-append').click()
        await page.getByTestId('tutor-steer-feedback').waitFor({ state: 'visible' })
        await page.getByTestId('tutor-steer-abort').click()

        await page.getByTestId('tutor-trace-stop-badge').filter({ hasText: '人工干预暂停' }).waitFor({ state: 'visible' })
        await page.getByTestId('tutor-resume-bar').waitFor({ state: 'visible' })
        await page.getByTestId('tutor-resume-btn').filter({ hasText: '从第 2 步继续执行' }).waitFor({ state: 'visible' })

      await page.getByTestId('tutor-agent-trace').locator('summary').click()
      await page.getByTestId('tutor-trace-state-ribbon').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-trace-checkpoint-item').nth(1).waitFor({ state: 'visible' })
      const ckptCount = await page.getByTestId('tutor-trace-checkpoint-item').count()
      if (ckptCount !== 2) throw new Error(`Expected 2 checkpoint items in timeline, got ${ckptCount}`)

      await page.screenshot({ path: path.join(auditDir, `tutor-runtime-steer-resume-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })

      await page.getByTestId('tutor-resume-input').last().fill('补充典型场景表')
      await page.getByTestId('tutor-resume-btn').last().click()
      await page.getByTestId('tutor-trace-stop-badge').filter({ hasText: '正常收敛' }).last().waitFor({ state: 'visible' })
      await page.getByTestId('tutor-resume-bar').waitFor({ state: 'detached' })
      } finally {
        page.off('requestfinished', onRequestFinished)
        await page.evaluate(() => {
          if (window.__origSmokeFetch) {
            window.fetch = window.__origSmokeFetch
            delete window.__origSmokeFetch
          }
          delete window.__smokeFinishAskStream
        })
      }
    } },
    { route: '/flashcards', name: 'flashcards-recall', async check(page) {
      await page.getByTestId('flashcard-front').waitFor()
      await page.getByTestId('flashcard-flip-btn').click()
      await page.getByTestId('flashcard-back').waitFor()
      await page.getByTestId('flashcard-rate-3').click()
      await page.getByTestId('flashcards-notice').waitFor()
    } },
    { route: '/dashboard', name: 'theme-and-cmdk', async check(page) {
      await page.getByTestId('theme-toggle-btn').click()
      await page.waitForFunction(() => document.documentElement.dataset.theme === 'dark')
      await page.getByTestId('theme-toggle-btn').click()
      await page.waitForFunction(() => document.documentElement.dataset.theme === 'light')
      await page.getByTestId('command-palette-trigger').click()
      await page.getByTestId('command-palette-dialog').waitFor({ state: 'visible' })
      await page.getByTestId('command-palette-dialog').getByText('软件工程 V 模型综合工坊').waitFor({ state: 'visible' })
      await page.keyboard.press('Escape')
      await page.getByTestId('command-palette-dialog').waitFor({ state: 'detached' })
    } },
    { route: '/tutor?activity=feynman&courseId=3&entity=%E9%9C%80%E6%B1%82%E5%88%86%E6%9E%90', name: 'feynman-teachback', async check(page) {
      if (await page.locator('.tutor-mode-selector, .compare-toggle, .tutor-aside').count()) throw new Error('Legacy mode selector leaked in feynman mode')
      await page.getByTestId('feynman-panel').waitFor()
      const topicVal = await page.getByTestId('feynman-topic-input').inputValue()
      if (!topicVal.includes('需求分析')) throw new Error(`Feynman panel did not prefill entity: ${topicVal}`)
      await page.getByTestId('feynman-explanation-input').fill('需求分析主要是搞清楚用户需要系统完成哪些核心业务目标和边界条件。')
      await page.getByTestId('feynman-submit-btn').click()
      await page.getByTestId('feynman-result').waitFor()
      await page.getByTestId('feynman-disclaimer').waitFor()
      const details = page.getByTestId('feynman-evidence-details')
      if (await details.evaluate(el => el.open)) throw new Error('Feynman evidence details should be collapsed by default')
    } },
    { route: '/tutor?activity=feynman&courseId=3&entity=%E9%9C%80%E6%B1%82%E5%88%86%E6%9E%90', name: 'feynman-tutee-critique', async check(page) {
      await page.getByTestId('feynman-panel').waitFor()
      await page.getByTestId('feynman-mode-tutee').click()
      await page.getByTestId('feynman-tutee-start-btn').click()
      await page.getByTestId('tutee-belief-graph').waitFor({ state: 'visible' })
      await page.getByTestId('feynman-tutee-note').waitFor({ state: 'visible' })
      await page.getByTestId('feynman-tutee-hint-btn').click()
      await page.getByTestId('feynman-tutee-critique-input').fill('这里方向记反了，并不是说明书输出需求分析，而是因为需求分析阶段需要明确系统边界后输出软件需求规格说明书。')
      await page.getByTestId('feynman-tutee-verify-btn').click()
      const verifyResult = page.getByTestId('feynman-tutee-verify-result')
      await verifyResult.waitFor({ state: 'visible' })
      await page.getByTestId('tutee-teaching-helper').waitFor({ state: 'visible' })
      await page.getByTestId('tutee-start-quiz-btn').click()
      await page.getByTestId('tutee-quiz-panel').waitFor({ state: 'visible' })
      await page.getByTestId('tutee-quiz-item-1').waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on feynman-tutee-critique, got ${overflow}`)
      await page.getByTestId('tutee-belief-graph').scrollIntoViewIfNeeded()
      await page.screenshot({ path: path.join(auditDir, `feynman-algobo-quiz-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
    } },
    { route: '/mastery-map', name: 'concept-map-builder', async check(page) {
      await page.getByTestId('mastery-view-builder').click()
      await page.getByTestId('concept-map-builder-panel').waitFor({ state: 'visible' })
      await page.getByTestId('cm-start-btn').click()
      await page.getByTestId('cm-evaluate-btn').waitFor({ state: 'visible' })
      const fadedTrigger = page.locator('[data-testid^="mastery-faded-"]').first()
      if (await fadedTrigger.count()) {
        await fadedTrigger.click()
        const dialog = page.getByTestId('faded-worked-example-modal')
        await dialog.waitFor({ state: 'visible' })
        if ((await dialog.getAttribute('role')) !== 'dialog') throw new Error('FadedWorkedExampleModal missing role=dialog')
        await page.screenshot({ path: path.join(auditDir, `faded-modal-${page.viewportSize().width}x${page.viewportSize().height}.png`), animations: 'disabled' })
        await page.getByTestId('fade-modal-close-btn').click()
        await dialog.waitFor({ state: 'detached' })
      }
    } },
    { route: '/practice?mode=se-studio', name: 'se-vmodel-studio', async check(page) {
      await page.getByTestId('se-lifecycle-studio-panel').waitFor({ state: 'visible' })
      await page.getByTestId('bb-fill-example-btn').click()
      await page.getByTestId('bb-submit-btn').click()
      await page.getByTestId('bb-evaluation-report').waitFor({ state: 'visible' })
      if (page.viewportSize().width === 1280) {
        await page.screenshot({ path: path.join(auditDir, 'se-vmodel-blackbox-1280x800.png'), fullPage: true, animations: 'disabled' })
      }
      await page.getByTestId('se-subtab-srs').click()
      await page.getByTestId('srs-tag-VAGUE_ADJECTIVE').click()
      await page.getByTestId('srs-rewrite-input').fill('当 500 并发登录时 P95 响应时间 <= 1.5s。')
      await page.getByTestId('srs-submit-btn').click()
      await page.getByTestId('srs-evaluation-report').waitFor({ state: 'visible' })
      await page.getByTestId('se-subtab-parsons').click()
      await page.getByTestId('pr-generate-btn').click()
      await page.getByTestId('pr-up-s1').click()
      await page.getByTestId('pr-exclude-d1').click()
      await page.getByTestId('pr-verify-btn').click()
      await page.getByTestId('pr-verification-report').waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on se-vmodel-studio, got ${overflow}`)
      await page.screenshot({ path: path.join(auditDir, `se-vmodel-parsons-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
    } },
    { route: '/practice?mode=code-clinic', name: 'code-clinic-panel', async check(page) {
      await page.getByTestId('code-review-clinic-panel').waitFor({ state: 'visible' })
      await page.getByTestId('clinic-line-2').click()
      await page.getByTestId('clinic-principle-select').selectOption('安全编码 / 防 SQL 注入')
      await page.getByTestId('clinic-refactor-input').fill('使用 PreparedStatement 预编译参数化查询')
      await page.getByTestId('clinic-submit-btn').click()
      await page.getByTestId('clinic-result-panel').waitFor({ state: 'visible' })
    } },
    { route: '/practice?mode=case-rubric', name: 'case-rubric-panel', async check(page) {
      await page.getByTestId('case-rubric-panel').waitFor({ state: 'visible' })
      await page.getByTestId('cr-generate-btn').click()
      await page.getByTestId('cr-submit-btn').waitFor({ state: 'visible' })
    } },
    { route: '/tutor?activity=debate', name: 'tutor-debate-sandbox', async check(page) {
      await page.getByTestId('tutor-debate-sandbox-panel').waitFor({ state: 'visible' })
      await page.getByTestId('debate-topic-waterfall-vs-agile').click()
      await page.getByTestId('debate-verdict-submit').waitFor({ state: 'visible' })
    } },
    { route: '/tutor?activity=feynman&courseId=3&entity=%E6%95%B0%E6%8D%AE%E6%B5%81%E5%9B%BEDFD', name: 'feynman-multiturn', async check(page) {
      await page.getByTestId('feynman-panel').waitFor()
      await page.getByTestId('feynman-topic-input').fill('数据流图DFD')
      await page.getByTestId('feynman-explanation-input').fill('数据流图用于刻画系统内部输入、加工与数据流的流动过程。')
      await page.getByTestId('feynman-submit-btn').click()
      await page.getByTestId('feynman-result').waitFor()
      const r1Text = await page.getByTestId('feynman-round-badge').textContent()
      if (!r1Text?.includes('第 1 轮')) throw new Error(`Expected round 1 badge, got: ${r1Text}`)
      await page.getByTestId('feynman-refine-btn').click()
      await page.getByTestId('feynman-explanation-input').fill('数据流图不仅表示数据流向，还要求加工采用动宾短语命名并严格遵守父子图数据流平衡。')
      await page.getByTestId('feynman-submit-btn').click()
      await page.waitForFunction(() => {
        const badge = document.querySelector('[data-testid="feynman-round-badge"]')
        return Boolean(badge && badge.textContent && badge.textContent.includes('第 2 轮'))
      })
      await page.getByTestId('feynman-converged-badge').waitFor({ state: 'visible' })
      await page.getByTestId('feynman-new-point-badge').first().waitFor({ state: 'visible' })
      await page.getByTestId('feynman-reset-session-btn').waitFor({ state: 'visible' })
      const roundsDetails = page.getByTestId('feynman-rounds-history')
      await roundsDetails.locator('summary').click()
      await page.waitForFunction(() => document.querySelectorAll('[data-testid="feynman-round-item"]').length === 2)
    } },
    { route: '/dashboard', name: 'student-guide-topbar', async check(page) {
      const orderOk = await page.evaluate(() => {
        const cmdBtn = document.querySelector('[data-testid="command-palette-trigger"]')
        const checkinBtn = document.querySelector('[data-testid="topbar-checkin-trigger"]')
        const guideBtn = document.querySelector('[data-testid="topbar-student-guide"]')
        const divider = document.querySelector('.topbar-actions-divider')
        const hasStatus = Boolean(document.querySelector('.system-status-button'))
        const hasHelp = Boolean(document.querySelector('.help-quick'))
        return Boolean(
          cmdBtn
          && checkinBtn
          && guideBtn
          && divider
          && cmdBtn.nextElementSibling === checkinBtn
          && checkinBtn.nextElementSibling === guideBtn
          && guideBtn.nextElementSibling === divider
          && !hasStatus
          && !hasHelp
        )
      })
      if (!orderOk) throw new Error('Student topbar actions order or visibility mismatch (expected Ctrl+K -> Checkin -> Guide | tools, no dependency/help button)')
      await page.getByTestId('topbar-student-guide').click()
      await page.getByTestId('student-guide-page').waitFor({ state: 'visible' })
      if ((await page.locator('section.guide-section').count()) !== 7) {
        throw new Error('Student guide page did not render all 7 core sections')
      }
      await page.getByTestId('guide-toc-tutor').click()
      await page.screenshot({ path: path.join(auditDir, `student-guide-${page.viewportSize().width}x${page.viewportSize().height}.png`) })
      await page.locator('.breadcrumb-root').click()
      await page.waitForURL(url => url.pathname === '/dashboard')
      await page.getByTestId('student-guide-page').waitFor({ state: 'detached' })
      await page.locator('.page-content h1').first().waitFor({ state: 'visible' })
    } },
    { route: '/tutor', name: 'tutor-unresolved-escalation', async check(page) {
      await page.locator('#question-input').fill('领域事件与集成事件该如何划分边界？')
      await page.getByTestId('tutor-send').click()
      await page.getByTestId('tutor-escalation-queued').waitFor({ state: 'visible' })
      await page.screenshot({ path: path.join(auditDir, `tutor-escalated-${page.viewportSize().width}x${page.viewportSize().height}.png`) })
      await page.getByTestId('tutor-activity-teacher').click()
      await page.getByTestId('tutor-teacher-qa-panel').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-teacher-qa-panel').getByText('三段式描述').waitFor({ state: 'visible' })
      await page.screenshot({ path: path.join(auditDir, `tutor-teacher-qa-${page.viewportSize().width}x${page.viewportSize().height}.png`) })
    } },
    { route: '/practice', name: 'practice-selected', check: page => page.locator('.answer-option').nth(1).click() },
    { route: '/practice', name: 'practice-diagnosis', async check(page) {
      await page.locator('.answer-option').nth(1).click()
      await page.getByRole('button', { name: '提交答案' }).click()
      await page.getByText('可能混淆：加工命名').waitFor()
      const resultOptions = await page.locator('.answer-option.correct, .answer-option.incorrect').evaluateAll(items => items.map(item => getComputedStyle(item).opacity))
      if (resultOptions.length !== 2 || resultOptions.some(opacity => opacity !== '1')) throw new Error('Graded answers lost visual contrast')
    } },
    { route: '/review', name: 'review-result', async check(page) {
      await page.locator('.answer-option').first().click()
      await page.getByRole('radio', { name: '一般' }).check()
      await page.getByRole('button', { name: '提交复习' }).click()
      await page.getByText('4320 分钟后', { exact: false }).waitFor()
    } },
    { route: '/study-plan', name: 'study-plan-hint', async check(page) {
      await page.locator('.plan-complete-btn').first().click()
      const toast = page.getByTestId('study-plan-hint-toast')
      await toast.waitFor({ state: 'visible' })
      const toastText = await toast.innerText()
      if (!toastText.includes('请先完成对应课程阅读、正确作答或复习，再标记计划任务完成')) {
        throw new Error(`Study plan hint toast missing prerequisite text: ${toastText}`)
      }
      if (!await page.locator('.plan-task.is-prereq-blocked').count()) {
        throw new Error('Blocked study plan task card should be highlighted')
      }
      const inViewport = await toast.evaluate(el => {
        const r = el.getBoundingClientRect()
        return r.top >= 0 && r.left >= 0 && r.right <= window.innerWidth && r.bottom <= window.innerHeight
      })
      if (!inViewport) throw new Error('Study plan hint toast must sit cleanly inside the viewport')
      await toast.locator('.plan-hint-close').click()
      await toast.waitFor({ state: 'detached' })
    } },
    { route: '/tutor', name: 'tutor-ams-pms', async check(page) {
      await page.locator('#question-input').fill('请比较黑盒测试和白盒测试的区别')
      await page.getByTestId('tutor-send').click()
      await page.getByTestId('tutor-scaffold-badge').waitFor({ state: 'visible' })
      await page.locator('.tutor-scaffold-guard-pill').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-scaffold-adaptation-pill').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-scaffold-signal-basis').waitFor({ state: 'visible' })
      const fCard = page.getByTestId('tutor-faithfulness-card')
      await fCard.waitFor({ state: 'visible' })
      await fCard.locator('summary').click()
      await page.getByTestId('tutor-faithfulness-claims').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-faithfulness-patch-card').waitFor({ state: 'visible' })
      const jolCard = page.getByTestId('tutor-jol-calibration-card')
      await jolCard.waitFor({ state: 'visible' })
      await page.getByTestId('tutor-jol-level-75').click()
      await page.locator('.tutor-answer-prose.is-jol-masked').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-jol-option-A').click()
      await page.waitForFunction(() => !document.querySelector('.tutor-answer-prose.is-jol-masked'))
      await page.getByTestId('tutor-jol-result-badge').waitFor({ state: 'visible' })
      const pmsCard = page.getByTestId('pms-micro-reflection-card')
      await pmsCard.waitFor({ state: 'visible' })
      await pmsCard.locator('summary').click()
      await page.getByTestId('pms-reflection-input').fill('黑盒关注外部输入输出，白盒检查内部代码路径。')
      await page.getByTestId('pms-reflection-submit').click()
      await page.getByTestId('pms-reflection-result').waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on tutor-ams-pms, got ${overflow}`)
      await page.screenshot({ path: path.join(auditDir, `tutor-ams-pms-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
    } },
    { route: '/tutor', name: 'tutor-eapd-mixed-initiative', async check(page) {
      await page.locator('#question-input').fill('我知道需求分析，但它怎么衔接后续验收？')
      await page.getByTestId('tutor-send').click()
      const miBar = page.getByTestId('tutor-mixed-initiative-bar')
      await miBar.waitFor({ state: 'visible' })
      await page.getByTestId('tutor-probe-budget').getByText('1/2').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-quick-reply-chip').first().click()
      const prefilled = await page.locator('#question-input').inputValue()
      if (!prefilled.includes('规格说明书')) throw new Error(`Expected quick-reply chip to prefill composer, got ${prefilled}`)
      await page.getByTestId('tutor-bailout-explain-btn').click()
      await page.getByText('完整解释：两阶段锁通过将加锁扩展阶段与解锁收缩阶段严格分离来保证冲突可串行化').waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on tutor-eapd-mixed-initiative, got ${overflow}`)
    } },
    { route: '/recommendations', name: 'recommendations-autonomy-srl', async check(page) {
      await page.getByTestId('pathway-chapter-summaries').waitFor({ state: 'visible' })
      await page.getByTestId('pathway-pruned-savings').waitFor({ state: 'visible' })
      await page.getByTestId('rec-autonomy-11').waitFor({ state: 'visible' })
      await page.getByTestId('rec-mode-list').click()
      await page.locator('.recommendation-list').scrollIntoViewIfNeeded()
      await page.getByTestId('rec-autonomy-list-11').waitFor({ state: 'visible' })
      await page.getByTestId('rec-autonomy-list-12').waitFor({ state: 'visible' })
      await page.getByTestId('pathway-adopt-101').scrollIntoViewIfNeeded()
      await page.getByTestId('pathway-adopt-101').click()
      await page.getByTestId('pathway-goto-plan-101').waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on recommendations-autonomy-srl, got ${overflow}`)
      await page.locator('.recommendation-list').scrollIntoViewIfNeeded()
      await page.screenshot({ path: path.join(auditDir, `recommendations-autonomy-srl-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
      await page.getByTestId('rec-mode-deck').scrollIntoViewIfNeeded()
      await page.getByTestId('rec-mode-deck').click()
    } },
    { route: '/recommendations', name: 'recommendation-empty', check: page => page.getByText('当前暂无学习建议').waitFor() },
    { route: '/recommendations', name: 'recommendation-reason', async check(page) {
      const verifyReadable = async (locator, label) => {
        await locator.waitFor({ state: 'visible' })
        const readable = await locator.evaluate(
          element => !(element.scrollWidth > element.clientWidth + 1 || getComputedStyle(element).whiteSpace === 'nowrap'),
        )
        if (!readable) throw new Error(`${label} is not readable`)
      }
      await verifyReadable(page.locator('.rec-deck-reason').first(), 'Deck recommendation reason')
      await page.getByTestId('rec-mode-list').click()
      await page.locator('.recommendation-list').scrollIntoViewIfNeeded()
      await page.locator('.recommendation-list.stagger-visible .rec-copy p').first().waitFor({ state: 'visible' })
      await page.waitForFunction(() => {
        const row = document.querySelector('.recommendation-list .recommendation-row')
        return row instanceof HTMLElement && getComputedStyle(row).opacity === '1'
      })
      await verifyReadable(page.locator('.rec-copy p').first(), 'List recommendation reason')
    } },
    { route: '/wrong-book', name: 'wrong-search', async check(page) {
      const dist = page.getByTestId('wrong-kp-distribution')
      await dist.waitFor()
      const kpPill = page.locator('[data-testid^="wrong-kp-pill-"]').first()
      await kpPill.waitFor()
      await kpPill.click()
      if (!await kpPill.evaluate(el => el.classList.contains('active'))) throw new Error('Wrong-book KP distribution pill did not toggle active state')
      await kpPill.click()
      const askBtn = page.locator('[data-testid^="wrong-ask-tutor-"]').first()
      await askBtn.waitFor()
      const search = page.getByPlaceholder('搜索题目或知识点')
      await search.fill('数据流图')
      if (await page.locator('.wrong-row').count() !== 1) throw new Error('Wrong-book filter did not narrow the list')
      if (await search.evaluate(element => getComputedStyle(element).borderTopWidth !== '0px')) throw new Error('Wrong-book search has two visible borders')
    } },
    { route: '/evaluation', name: 'evaluation-effort', async check(page) {
      await page.getByRole('checkbox', { name: '我已阅读说明并同意记录本次评估数据' }).check()
      await page.getByRole('button', { name: '开始评估' }).click()
      await page.locator('.effort-scale input[value="7"]').check()
      if (await page.locator('.effort-scale input:checked').count() !== 1) throw new Error('Paas must keep exactly one selected rating')
      const positions = await page.locator('.effort-scale label').evaluateAll(labels => labels.map(label => {
        const { top, height } = label.getBoundingClientRect()
        const { width } = label.getBoundingClientRect()
        return { top, height, width }
      }))
      const widths = positions.map(position => position.width)
      if (positions.length !== 9 || new Set(positions.map(p => Math.round(p.top))).size !== 1 || positions.some(p => p.height < 44 || p.width < 44) || Math.max(...widths) - Math.min(...widths) > 2) throw new Error('Paas ticks must fit one evenly spaced, comfortable desktop row')
      await page.getByTestId('cl3d-section').waitFor({ state: 'visible' })
      await page.getByTestId('cl3d-icl-4').click()
      await page.getByTestId('cl3d-ecl-2').click()
      await page.getByTestId('cl3d-gcl-6').click()
      if (await page.getByTestId('cl3d-icl-4').getAttribute('aria-checked') !== 'true') throw new Error('3D CL ICL radio button did not select')
    } },
    { route: '/learning-report', name: 'active-sidebar', async check(page) {
      const active = page.locator('.primary-nav .nav-item.active')
      await active.waitFor()
      if (!await active.evaluate(element => {
        const nav = element.closest('nav').getBoundingClientRect()
        const item = element.getBoundingClientRect()
        return item.top >= nav.top - 1 && item.bottom <= nav.bottom + 1
      })) throw new Error('Current route is clipped in the sidebar')
      const srlPanel = page.getByTestId('report-srl-process-panel')
      await srlPanel.waitFor({ state: 'visible' })
      await srlPanel.getByText('存在元认知卸载倾向').waitFor({ state: 'visible' })
      await page.getByTestId('srl-offloading-edge').waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on learning-report SRL panel, got ${overflow}`)
      await srlPanel.scrollIntoViewIfNeeded()
      await page.screenshot({ path: path.join(auditDir, `learning-report-srl-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
    } },
    { route: '/dashboard', name: 'password-modal-validation', async check(page) {
      const userTrigger = page.locator('button.user-menu')
      await userTrigger.waitFor()
      if ((await page.locator('button.system-status-button').count()) !== 0) {
        throw new Error('Student role must not render dependency status button in topbar')
      }
      if ((await page.locator('button.help-quick').count()) !== 0) {
        throw new Error('Topbar must not render redundant help-quick button')
      }
      await userTrigger.click()
      await page.locator('.user-menu-dropdown').waitFor()
      await page.locator('.page-content h1').click()
      await page.locator('.user-menu-dropdown').waitFor({ state: 'detached' })
      await userTrigger.click()
      const pwdBtn = page.getByRole('menuitem', { name: '修改密码' })
      await pwdBtn.waitFor()
      await pwdBtn.click()
      const dialog = page.locator('[role="dialog"][aria-labelledby="change-password-title"]')
      await dialog.waitFor()
      await dialog.locator('input[autocomplete="current-password"]').fill('oldpass123')
      await dialog.locator('input[autocomplete="new-password"]').first().fill('newpass1234')
      await dialog.locator('input[autocomplete="new-password"]').last().fill('mismatchpass')
      await dialog.locator('button[type="submit"]').click()
      await page.getByText('两次输入的新密码不一致').waitFor()
      await dialog.locator('button[aria-label="关闭对话框"]').click()
    } },
    { route: '/experiment-run?taskId=9&assignmentId=41', name: 'student-assigned-run-hidden-rubric', async check(page) {
      await page.getByText('任务实验运行').waitFor()
      if (await page.locator('.reference-answer, .scoring-rubric, .teacher-rubric').count() > 0) throw new Error('Student assigned run leaked teacher rubric')
    } },
    { route: '/experiment-tasks', name: 'student-task-order', async check(page) {
      await page.locator('.task-card').first().waitFor()
      await page.getByText('顺序 A→B').first().waitFor()
    } },
    { route: '/micro-lessons', name: 'micro-lesson-topology-jol', async check(page) {
      await page.getByTestId('micro-lesson-topology').waitFor({ state: 'visible' })
      await page.getByTestId('micro-topology-edge-1').click()
      await page.getByTestId('micro-lesson-linked-excerpt').waitFor({ state: 'visible' })
      const jolCard = page.getByTestId('tutor-jol-calibration-card')
      await jolCard.scrollIntoViewIfNeeded()
      await jolCard.waitFor({ state: 'visible' })
      await page.getByTestId('tutor-jol-level-75').click()
      await page.locator('[data-testid="micro-lesson-maskable"].is-jol-masked').waitFor({ state: 'visible' })
      await page.getByTestId('tutor-jol-option-A').click()
      await page.waitForFunction(() => !document.querySelector('[data-testid="micro-lesson-maskable"].is-jol-masked'))
      await page.getByTestId('tutor-jol-result-badge').waitFor({ state: 'visible' })
      if (page.viewportSize().width === 1280) {
        await page.screenshot({ path: path.join(auditDir, 'micro-lesson-topology-jol-1280x800.png'), fullPage: true, animations: 'disabled' })
      }
    } },
    { route: '/learning-report?mode=handout', name: 'student-review-handout', async check(page) {
      await page.getByTestId('study-portfolio-handout').waitFor({ state: 'visible' })
      await page.getByText('基础知识薄弱型').waitFor({ state: 'visible' })
      await page.getByText('加工 → 命名规则 → 动宾短语').waitFor({ state: 'visible' })
      await page.getByTestId('handout-section-notes').getByText('数据流图考前校验口诀').waitFor({ state: 'visible' })
    } },
  ],
  ADMIN: [
    { route: '/admin/content?tab=question-bank', name: 'unsaved-route-confirm', async check(page) {
      const input = page.locator('[data-testid="version-name"]')
      await input.waitFor()
      await input.fill('未保存测试草稿')
      page.once('dialog', dialog => dialog.dismiss())
      await page.locator('.primary-nav .nav-subitem', { hasText: '课程与知识点' }).click()
      await input.waitFor()
      if ((await input.inputValue()) !== '未保存测试草稿') throw new Error('Unsaved changes guard failed to preserve input on cancel')
    } },
    { route: '/admin/content?tab=question-bank', name: 'question-bank-file-control', async check(page) {
      const fileButton = page.locator('.question-bank-panel .file-button')
      await fileButton.waitFor()
      const style = await fileButton.evaluate(element => ({ display: getComputedStyle(element).display, color: getComputedStyle(element).color }))
      if (!['flex', 'inline-flex'].includes(style.display) || style.color === 'rgb(255, 255, 255)') throw new Error('Question bank file picker lost alignment or readable text color')
      await page.locator('.version-row').first().waitFor()
    } },
    { route: '/admin/content?tab=coverage', name: 'admin-coverage-audit', async check(page) {
      await page.getByTestId('coverage-audit-panel').waitFor()
      await page.getByTestId('coverage-audit-table').waitFor()
      await page.getByTestId('coverage-filter-NO_DIAGNOSIS').click()
      if ((await page.locator('[data-testid="coverage-audit-table"] tbody tr').count()) !== 1) {
        throw new Error('Admin coverage audit gap filter did not narrow rows deterministically')
      }
      await page.getByTestId('coverage-filter-ALL').click()
      if ((await page.locator('[data-testid="coverage-audit-table"] tbody tr').count()) !== 2) {
        throw new Error('Admin coverage audit reset filter did not restore all rows')
      }
    } },
    { route: '/admin/content?tab=unresolved', name: 'admin-unresolved-qa', async check(page) {
      if (await page.locator('[data-testid="topbar-student-guide"]').count()) {
        throw new Error('Admin role must not render student user guide topbar trigger')
      }
      const userTrigger = page.locator('button.user-menu')
      const healthTrigger = page.locator('button.system-status-button')
      await healthTrigger.waitFor({ state: 'visible' })
      await healthTrigger.click()
      await page.locator('.system-status-panel').waitFor()
      await page.locator('.page-content h1').click()
      await page.locator('.system-status-panel').waitFor({ state: 'detached' })
      await healthTrigger.click()
      await page.locator('.system-status-panel').waitFor()
      await userTrigger.click()
      await page.locator('.system-status-panel').waitFor({ state: 'detached' })
      await page.locator('.user-menu-dropdown').waitFor()
      await page.locator('.page-content h1').click()
      await page.locator('.user-menu-dropdown').waitFor({ state: 'detached' })
      await page.getByTestId('unresolved-admin-page').waitFor({ state: 'visible' })
      if ((await page.getByTestId('unresolved-pending-count').innerText()).trim() !== '1') {
        throw new Error('Admin unresolved QA queue initial pending count mismatch')
      }
      if ((await page.getByTestId('nav-sub-count-admin-content-unresolved').innerText()).trim() !== '1') {
        throw new Error('Sidebar unresolved QA submenu badge initial count mismatch')
      }
      await page.getByTestId('admin-teacher-reply-input').fill('领域事件面向单上下文内部解耦，集成事件面向跨服务通知。')
      await page.getByTestId('admin-teacher-reply-submit').click()
      await page.getByTestId('admin-unresolved-feedback').waitFor({ state: 'visible' })
      if ((await page.getByTestId('unresolved-pending-count').innerText()).trim() !== '0') {
        throw new Error('Admin unresolved QA queue pending count did not decrement after reply')
      }
      if (await page.getByTestId('nav-sub-count-admin-content-unresolved').count() !== 0) {
        throw new Error('Sidebar unresolved QA submenu badge did not clear after reply')
      }
      await page.screenshot({ path: path.join(auditDir, `admin-unresolved-qa-${page.viewportSize().width}x${page.viewportSize().height}.png`) })
      await page.getByTestId('unresolved-extract-triples-btn').click()
      const kgPanel = page.getByTestId('unresolved-kg-feedback-panel')
      await kgPanel.waitFor({ state: 'visible' })
      await page.getByTestId('kg-triple-check-1').isDisabled().then(dis => {
        if (!dis) throw new Error('Conflicting triple checkbox must be disabled')
      })
      await page.getByTestId('kg-adopt-subject-0').click()
      const adoptedSubj = await page.getByTestId('kg-triple-subject-0').inputValue()
      if (adoptedSubj !== '领域事件') throw new Error(`Expected canonical subject 领域事件, got ${adoptedSubj}`)
      await page.getByTestId('unresolved-upsert-triples-btn').click()
      await page.getByTestId('unresolved-kg-upsert-receipt').waitFor({ state: 'visible' })
      const kgOverflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (kgOverflow > 1) throw new Error(`Expected zero horizontal overflow on admin-unresolved-kg-feedback, got ${kgOverflow}`)
      await kgPanel.scrollIntoViewIfNeeded()
      await page.screenshot({ path: path.join(auditDir, `admin-unresolved-kg-feedback-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
    } },
    { route: '/teaching-dashboard', name: 'teaching-misconception-overlay', async check(page) {
      await page.getByTestId('teaching-misconception-overlay').waitFor({ state: 'visible' })
      await page.getByTestId('overlay-selected-detail').waitFor({ state: 'visible' })
    } },
    { route: '/teaching-dashboard', name: 'teaching-empty', check: page => page.getByText('当前范围内暂无学习活动数据。').waitFor() },
    { route: '/admin/experiments', name: 'experiment-results', async check(page) {
      await page.locator('#tab-btn-history').click()
      await page.locator('.saved-experiment-list button').first().click()
      await page.getByText('模型服务超时，未生成回答。').waitFor()
      if (await page.locator('.compare-result-card').count() !== 7) throw new Error('Not all experiment conditions rendered')
      if (await page.locator('.result-failed .compare-answer, .result-failed .rating-select').count()) throw new Error('Failed condition rendered as a successful result')
      const metricTops = await page.locator('.experiment-scores').evaluateAll(groups => groups.slice(0, 2).map(group => Math.round(group.getBoundingClientRect().top)))
      if (metricTops.length !== 2 || metricTops[0] !== metricTops[1]) throw new Error('First-row experiment metrics are misaligned')
    } },
    { route: '/admin/evaluations', name: 'evaluation-table', async check(page) {
      const table = page.locator('.evaluation-table')
      await table.waitFor()
      if (!await table.evaluate(element => element.scrollWidth <= element.clientWidth + 1)) throw new Error('Evaluation table hides columns at desktop width')
      if (await page.locator('.page-content h1').count() !== 1) throw new Error('Embedded admin tab duplicates the page title level')
      await page.getByTestId('eval-iestat-section').waitFor({ state: 'visible' })
      await page.getByTestId('eval-efficiency-grid').waitFor({ state: 'visible' })
      await page.getByTestId('eval-paas-scatter-panel').waitFor({ state: 'visible' })
      await page.getByTestId('eval-paas-scatter-canvas').waitFor({ state: 'visible' })
      await page.getByTestId('eval-paas-scatter-export').waitFor({ state: 'visible' })
      await page.getByTestId('eval-load-calibration-panel').waitFor({ state: 'visible' })
      await page.getByTestId('eval-calibration-quadrant-OPTIMAL_GERMANE_SYNERGY').waitFor({ state: 'visible' })
      await page.getByTestId('eval-calibration-boundary-note').waitFor({ state: 'visible' })
      await page.getByTestId('eval-compare-panel').waitFor({ state: 'visible' })
      await page.getByTestId('eval-insufficient-badge').waitFor({ state: 'visible' })
      await page.getByTestId('eval-compare-compliance').waitFor({ state: 'visible' })
      const evalOverflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (evalOverflow > 1) throw new Error(`Expected zero horizontal overflow on evaluation-table, got ${evalOverflow}`)
      await page.screenshot({ path: path.join(auditDir, `admin-evaluation-iestat-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
      if (page.viewportSize().width === 1280) {
        await page.getByTestId('theme-toggle-btn').click()
        await page.waitForFunction(() => document.documentElement.dataset.theme === 'dark')
        await page.waitForTimeout(750)
        await page.screenshot({ path: path.join(auditDir, 'admin-paas-scatter-dark-1280x800.png'), fullPage: true, animations: 'disabled' })
        await page.getByTestId('theme-toggle-btn').click()
        await page.waitForFunction(() => document.documentElement.dataset.theme === 'light')
        await page.waitForTimeout(200)
      }
    } },
    { route: '/admin/micro-lessons', name: 'micro-author-forbidden', async check(page) {
      await page.getByRole('alert').getByText('当前账号没有课程阅读权限。').waitFor()
      if (!await page.getByRole('button', { name: '生成证据微课草稿' }).isDisabled()) throw new Error('Draft generation remains available after the section request was denied')
    } },
    { route: '/admin/micro-lessons', name: 'micro-author-layout', async check(page) {
      await page.getByRole('combobox', { name: '微课课程' }).waitFor()
      await page.getByText('从业务问题到需求描述').waitFor()
      if (await page.getByRole('button', { name: '生成证据微课草稿' }).isDisabled()) throw new Error('Valid course data did not enable evidence draft authoring')
    } },
    { route: '/admin/users', name: 'admin-users-profile', async check(page) {
      let nativeDialogOpened = false
      page.once('dialog', () => { nativeDialogOpened = true })
      await page.getByTestId('user-row-2').waitFor()
      await page.getByTestId('user-row-2').getByRole('button', { name: '停用账号' }).click()
      const confirmDialog = page.getByTestId('user-confirm-dialog')
      await confirmDialog.waitFor({ state: 'visible' })
      await page.getByTestId('confirm-dialog-submit').click()
      await confirmDialog.waitFor({ state: 'detached' })
      if (nativeDialogOpened) throw new Error('User disable action triggered a native browser confirm dialog')
      await page.getByTestId('user-profile-btn-2').click()
      const drawer = page.getByTestId('user-profile-drawer')
      await drawer.waitFor({ state: 'visible' })
      await drawer.getByText('白名单学情视图').waitFor()
      await drawer.getByRole('tab', { name: '课程与掌握' }).click()
      await drawer.getByText('数据流图 DFD').waitFor()
      await drawer.getByRole('button', { name: '关闭用户画像' }).click()
      await drawer.waitFor({ state: 'detached' })
    } },
    { route: '/teaching-dashboard', name: 'admin-sidebar-subnav', async check(page) {
      const primaryItems = page.locator('.primary-nav .nav-item')
      if (await primaryItems.count() !== 3) throw new Error('Admin sidebar should render 3 grouped primary items')
      await page.locator('.primary-nav .nav-subitem', { hasText: '用户管理' }).waitFor({ state: 'visible' })
      if ((await page.getByTestId('nav-group-count-admin-content').innerText()).trim() !== '1') {
        throw new Error('Admin content nav group did not render unresolved QA count badge')
      }
      await primaryItems.nth(1).click()
      const pptLink = page.locator('.primary-nav .nav-subitem', { hasText: 'PPT 智能建课' })
      await pptLink.waitFor({ state: 'visible' })
      if ((await page.getByTestId('nav-sub-count-admin-content-unresolved').innerText()).trim() !== '1') {
        throw new Error('Admin unresolved QA submenu item did not render count badge')
      }
      await pptLink.click()
      await page.waitForURL(url => url.pathname === '/admin/content' && url.searchParams.get('tab') === 'ppt-pipeline')
      if (await page.locator('.admin-center-tabs').count() !== 0) {
        throw new Error('AdminContentCenterView still renders redundant horizontal tabs')
      }
      const activeSubItems = page.locator('.primary-nav .nav-subitem.active')
      if (await activeSubItems.count() !== 1 || !(await activeSubItems.first().innerText()).includes('PPT 智能建课')) {
        throw new Error('Sidebar active highlight stayed on wrong submenu item when selecting PPT 智能建课')
      }
      await page.waitForFunction(() => {
        const activeLink = document.querySelector('.primary-nav .nav-subitem.active')
        const subList = activeLink?.closest('.nav-sublist')
        const thumb = subList?.querySelector('.squash-thumb')
        if (!thumb || !activeLink || !(activeLink.textContent || '').includes('PPT 智能建课')) return false
        return getComputedStyle(thumb).opacity !== '0'
          && Math.abs(thumb.getBoundingClientRect().top - activeLink.getBoundingClientRect().top) <= 4
      }, null, { timeout: 3000 })
      const breadcrumbText = await page.locator('.breadcrumb').innerText()
      if (!breadcrumbText.includes('内容与题库中心') || !breadcrumbText.includes('PPT 智能建课')) {
        throw new Error(`Admin breadcrumb did not sync submenu state: ${breadcrumbText}`)
      }
      await page.getByTestId('sidebar-collapse-toggle').click()
      await primaryItems.nth(2).hover()
      const flyout = page.getByTestId('sidebar-flyout-menu')
      await flyout.waitFor({ state: 'visible' })
      await flyout.getByText('评价统计').waitFor({ state: 'visible' })
      await flyout.getByText('智能体观测台').waitFor({ state: 'visible' })
      await page.mouse.move(480, 480)
      await flyout.waitFor({ state: 'detached' })
      await page.getByTestId('sidebar-collapse-toggle').click()
      await page.locator('.primary-nav .nav-subitem', { hasText: '教学总览' }).click()
      await page.waitForURL(url => url.pathname === '/teaching-dashboard')
      await page.getByTestId('teaching-srl-summary').waitFor({ state: 'visible' })
    } },
    { route: '/admin/content?tab=unresolved', name: 'admin-teaching-feedback-flow', async check(page) {
      await page.getByTestId('unresolved-feedback-micro').waitFor({ state: 'visible' })
      await page.getByTestId('unresolved-feedback-micro').click()
      await page.waitForURL(url => url.pathname === '/admin/content' && url.searchParams.get('tab') === 'micro-lessons' && url.searchParams.get('source') === 'unresolved')
      await page.getByTestId('micro-lesson-mistake-hint').waitFor({ state: 'visible' })
    } },
    { route: '/admin/experiments?tab=agent-observability', name: 'admin-agent-observability', async check(page) {
      if (await page.locator('.admin-center-tabs').count() !== 0) throw new Error('AdminExperimentCenterView still renders redundant horizontal tabs')
      const activeExpSubItems = page.locator('.primary-nav .nav-subitem.active')
      if (await activeExpSubItems.count() !== 1 || !(await activeExpSubItems.first().innerText()).includes('智能体观测台')) {
        throw new Error('Sidebar active highlight stayed on wrong submenu item for 智能体观测台')
      }
      await page.waitForFunction(() => {
        const activeLink = document.querySelector('.primary-nav .nav-subitem.active')
        const subList = activeLink?.closest('.nav-sublist')
        const thumb = subList?.querySelector('.squash-thumb')
        if (!thumb || !activeLink || !(activeLink.textContent || '').includes('智能体观测台')) return false
        return getComputedStyle(thumb).opacity !== '0'
          && Math.abs(thumb.getBoundingClientRect().top - activeLink.getBoundingClientRect().top) <= 4
      }, null, { timeout: 3000 })
      if (await page.locator('.page-content h1').count() !== 1) throw new Error('Embedded agent observability tab duplicates page H1')
      await page.getByTestId('agent-observability-page').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-runtime-strip').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-studio-status').getByText('Studio 未启用').waitFor({ state: 'visible' })
      if (await page.locator('[data-testid="agent-obs-kpi-grid"] .obs-kpi-card').count() !== 4) {
        throw new Error('Agent observability KPI grid did not render 4 cards')
      }
      const tableWrap = page.getByRole('region', { name: '工具性能统计' })
      await tableWrap.waitFor({ state: 'visible' })
      if (!await tableWrap.evaluate(el => el.scrollWidth <= el.clientWidth + 1)) {
        throw new Error('Agent observability tools table overflows at desktop width')
      }
      await page.getByTestId('agent-obs-hitl-panel').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-intent-panel').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-intent-CONCEPT_QA').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-traces-panel').getByText('STU-7F2A91').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-copy-trace').first().click()

      await page.getByTestId('agent-obs-tab-runtime').click()
      await page.getByTestId('agent-obs-resilience-panel').waitFor({ state: 'visible' })
      for (const domain of ['TUTOR_QA', 'FANOUT_SUBAGENT', 'PPT_PIPELINE', 'COMPARE_EXPERIMENT']) {
        await page.getByTestId(`agent-obs-bulkhead-${domain}`).waitFor({ state: 'visible' })
      }
      await page.getByTestId('agent-obs-stop-reasons').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-governance-chips').waitFor({ state: 'visible' })

      await page.getByTestId('agent-obs-tab-pedagogy').click()
      const heatmapWrap = page.getByRole('region', { name: '元认知阶段跃迁热力矩阵' })
      await heatmapWrap.waitFor({ state: 'visible' })
      if (!await heatmapWrap.evaluate(el => el.scrollWidth <= el.clientWidth + 1)) {
        throw new Error('Agent observability transition heatmap overflows at desktop width')
      }
      await page.getByTestId('agent-obs-scaffolding-panel').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-faithfulness-panel').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-stall-recovery').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-transition-heatmap').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-crag-stats').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-patch-stats').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-calibration-stats').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-eapd-section').waitFor({ state: 'visible' })
      const heatStyles = await page.locator('.obs-heatmap-table td.is-nonzero').evaluateAll(els => els.map(el => el.getAttribute('style') || ''))
      if (heatStyles.some(s => /72%|6\d%|5\d%/.test(s))) {
        throw new Error(`Heatmap cell style exceeded 48% intensity cap: ${heatStyles.join(', ')}`)
      }
      await page.getByTestId('agent-obs-heat-btn-PLANNING->MONITORING').click()
      await page.getByTestId('agent-obs-trace-filter-bar').waitFor({ state: 'visible' })
      if (page.viewportSize().width === 1280) {
        await page.screenshot({ path: path.join(auditDir, 'admin-obs-crossfilter-1280x800.png'), animations: 'disabled' })
      }
      await page.getByTestId('agent-obs-clear-filter').click()
      await page.getByTestId('agent-obs-trace-filter-bar').waitFor({ state: 'detached' })
      await page.getByTestId('agent-obs-tab-pedagogy').click()
      if (page.viewportSize().width === 1280) {
        await page.screenshot({ path: path.join(auditDir, 'admin-obs-heatmap-light-1280x800.png'), animations: 'disabled' })
        await page.evaluate(() => { document.documentElement.dataset.theme = 'dark' })
        await page.waitForTimeout(120)
        await page.screenshot({ path: path.join(auditDir, 'admin-obs-heatmap-dark-1280x800.png'), animations: 'disabled' })
        await page.evaluate(() => { document.documentElement.dataset.theme = 'light' })
      }

      await page.getByTestId('agent-obs-tab-routing').click()
      await page.getByTestId('agent-obs-golden-eval-panel').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-golden-eval-panel').getByText('13 套 96 例').waitFor({ state: 'visible' })
      await page.getByTestId('obs-pedagogy-labs-card').waitFor({ state: 'visible' })
      await page.getByTestId('obs-pedagogy-labs-card').getByText('黑盒 EP/BVA 测试台').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-golden-run-btn').click()
      await page.getByTestId('agent-obs-golden-copy-latex').waitFor({ state: 'visible' })
      await page.getByTestId('agent-obs-golden-copy-latex').click()
      const obsOverflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (obsOverflow > 1) throw new Error(`Expected zero horizontal overflow on admin-agent-observability, got ${obsOverflow}`)
      await page.screenshot({ path: path.join(auditDir, `admin-agent-observability-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
      await page.getByTestId('agent-obs-refresh').click()
      await page.getByTestId('agent-obs-compliance-note').waitFor({ state: 'visible' })
    } },
    { route: '/admin/content?tab=ppt-pipeline', name: 'admin-ppt-pipeline', async check(page) {
      if (await page.locator('.page-content h1').count() !== 1) throw new Error('Embedded PPT pipeline tab duplicates page H1')
      await page.getByTestId('ppt-pipeline-page').waitFor({ state: 'visible' })
      await page.getByTestId('ppt-target-space-badge').getByText('Space 3').waitFor({ state: 'visible' })
      await page.getByTestId('ppt-file-input').setInputFiles({
        name: 'software_arch.pptx',
        mimeType: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
        buffer: Buffer.from('PK\x03\x04mock'),
      })
      await page.getByTestId('ppt-subject-input').fill('软件工程')
      await page.getByTestId('ppt-upload-submit').click()
      await page.getByTestId('ppt-review-workbench').waitFor({ state: 'visible' })
      await page.getByTestId('ppt-triples-table').waitFor({ state: 'visible' })
      await page.getByTestId('ppt-triple-conflict-detail').waitFor({ state: 'visible' })
      await page.getByTestId('ppt-canonical-apply-btn').click()
      const mergedSubject = await page.getByTestId('ppt-triple-subject-0').inputValue()
      if (mergedSubject !== '分层架构') throw new Error(`Expected canonical merge to update subject to 分层架构, got ${mergedSubject}`)
      await page.screenshot({ path: path.join(auditDir, `admin-ppt-pipeline-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
      await page.getByTestId('ppt-draft-course-title').fill('软件体系结构（演练版）')
      await page.getByTestId('ppt-commit-submit').click()
      await page.getByTestId('ppt-outcome-card').waitFor({ state: 'visible' })
      await page.getByTestId('ppt-outcome-card').getByText('#88').waitFor({ state: 'visible' })
    } },
    { route: '/admin/experiments', name: 'admin-literature-ablation', async check(page) {
      await page.locator('#experiment-type').selectOption('KG_LITERATURE')
      await page.getByText('2026.2').waitFor({ state: 'visible' })
      await page.getByText('5-8 条事实').waitFor({ state: 'visible' })
      await page.locator('button.button-dark').first().click()
      await page.getByText('文献四臂消融对比').waitFor({ state: 'visible' })
      if (await page.locator('.compare-result-card').count() !== 4) throw new Error('Expected 4 literature ablation cards')
      await page.getByText('eKM').first().waitFor({ state: 'visible' })
      await page.getByText('实体保序').first().waitFor({ state: 'visible' })
      await page.getByText('符号忠实度（规则代理）').first().waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on admin-literature-ablation, got ${overflow}`)
      await page.screenshot({ path: path.join(auditDir, `admin-literature-ablation-${page.viewportSize().width}x${page.viewportSize().height}.png`), fullPage: true, animations: 'disabled' })
    } },
    { route: '/admin/experiments', name: 'admin-pedagogical-strategy', async check(page) {
      await page.locator('#experiment-type').selectOption('PEDAGOGICAL_STRATEGY')
      await page.getByText('2026.3').waitFor({ state: 'visible' })
      await page.getByText('半懂漏边').first().waitFor({ state: 'visible' })
      await page.locator('button.button-dark').first().click()
      await page.getByText('追问—解释自适应三臂对照').waitFor({ state: 'visible' })
      if (await page.locator('.compare-result-card').count() !== 3) throw new Error('Expected 3 pedagogical strategy cards')
      await page.getByText('策略适配度').first().waitFor({ state: 'visible' })
      await page.getByText('预估交互轮次').first().waitFor({ state: 'visible' })
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
      if (overflow > 1) throw new Error(`Expected zero horizontal overflow on admin-pedagogical-strategy, got ${overflow}`)
    } },
  ],
  GUEST: [],
}
let browser
try {
  await mkdir(auditDir, { recursive: true })
  const address = server.httpServer.address()
  if (!address || typeof address === 'string') throw new Error('Vite preview is not listening on TCP')
  const baseUrl = `http://127.0.0.1:${address.port}`
  browser = await chromium.launch({ headless: true })
  const results = []
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1280, height: 800 }]) {
    for (const role of roles) {
    const context = await browser.newContext({ viewport })
    const page = await context.newPage()
    const consoleErrors = []
    const pageErrors = []
    const expectedHttpErrors = []
    const httpErrors = []
    const resourceConsoleErrors = []
    let scenario = ''
    page.on('response', response => {
      if (response.status() < 400) return
      const issue = { path: new URL(response.url()).pathname, status: response.status(), method: response.request().method() }
      if (scenario === 'micro-author-forbidden' && (issue.path === '/api/courses/3/study' || issue.path === '/api/admin/micro-lessons/courses/3/sections') && issue.status === 403) expectedHttpErrors.push(issue)
      else if (scenario === 'study-plan-hint' && issue.path.startsWith('/api/study-plans/tasks/') && issue.status === 409) expectedHttpErrors.push(issue)
      else httpErrors.push(issue)
    })
    page.on('console', message => {
      if (message.type() !== 'error') return
      const text = message.text()
      if (/^Failed to load resource:.*status of \d+/.test(text)) resourceConsoleErrors.push(text)
      else consoleErrors.push(text)
    })
    page.on('pageerror', error => pageErrors.push(error.message))
    await page.route('**/api/**', (route) => {
      let body = null
      try { body = route.request().postDataJSON() } catch {}
      return route.fulfill(apiResponse(route.request().url(), role, scenario, route.request().method(), body))
    })
    await page.addInitScript((role) => {
      if (role === 'GUEST') return
      localStorage.setItem('slp-access-token', 'ui-smoke-access-token')
      localStorage.setItem('slp-user-name', '封版巡检')
      localStorage.setItem('slp-user-role', role)
      const w = window
      w.__smokeLocalFsWrites = []
      const files = new Map([
        ['本地复习提纲.md', '# 数据流图本机笔记\n- 加工规范待补充'],
        ['数据流图复习讲义.md', '### 数据流图复习讲义\n- 数据流图分解'],
      ])
      const makeHandle = (name) => ({
        kind: 'file',
        name,
        async getFile() {
          const text = files.get(name) || ''
          return {
            name,
            size: new Blob([text]).size,
            lastModified: 1700000000000,
            async text() { return text },
          }
        },
        async createWritable() {
          return {
            async write(data) {
              const txt = typeof data === 'string' ? data : ''
              files.set(name, txt)
              w.__smokeLocalFsWrites.push({ name, length: txt.length })
            },
            async close() {},
          }
        },
      })
      w.showDirectoryPicker = async () => ({
        kind: 'directory',
        name: '软工本机笔记',
        async *entries() {
          for (const key of files.keys()) {
            yield [key, makeHandle(key)]
          }
        },
        async getFileHandle(name) {
          if (!files.has(name)) files.set(name, '')
          return makeHandle(name)
        },
        async queryPermission() { return 'granted' },
        async requestPermission() { return 'granted' },
      })
    }, role)
    const visits = (role === 'GUEST' ? ['/login'] : routes).map(route => ({ route, name: '', check: null }))
    const scenariosOnly = process.env.UI_REVIEW_SCENARIOS_ONLY === '1'
    const pathFilter = process.env.UI_REVIEW_PATHS?.split(',').filter(Boolean)
    for (const { route, name, check } of [...(scenariosOnly ? [] : visits), ...visualScenarios[role]]) {
      if (pathFilter && !pathFilter.includes(route.split('?')[0])) continue
      scenario = name
      await page.mouse.move(10, 10)
      await page.goto(baseUrl + route, { waitUntil: 'networkidle' })
      let scenarioError = ''
      try { await check?.(page) } catch (error) { scenarioError = error.message }
      await page.evaluate(async () => {
        await document.fonts?.ready
        // Playwright may scroll to a clicked control. Check first-screen layout at the initial scroll position.
        window.scrollTo({ top: 0, behavior: 'instant' })
      })
      const metrics = await page.evaluate(() => {
        const visible = element => element instanceof HTMLElement && element.getClientRects().length > 0 && getComputedStyle(element).visibility === 'visible'
        const buttons = [...document.querySelectorAll('button')].filter(visible)
        const controls = [...document.querySelectorAll('button,input,select,textarea')].filter(visible)
        const defaultControls = controls.filter(element => {
          if (element instanceof HTMLInputElement && (element.type === 'checkbox' || element.type === 'radio')) return false
          const style = getComputedStyle(element)
          const radius = parseFloat(style.borderTopLeftRadius || '0')
          const padding = parseFloat(style.paddingLeft || '0') + parseFloat(style.paddingRight || '0')
          return style.borderTopStyle === 'inset' || style.borderTopStyle === 'outset' || (radius < 3 && padding < 6 && (style.borderTopColor === 'rgb(118, 118, 118)' || style.borderTopColor === 'rgb(0, 0, 0)'))
        })
        const unstyledTables = [...document.querySelectorAll('table')].filter(table => visible(table)).filter(table => {
          const cell = table.querySelector('th,td')
          if (!cell) return false
          const style = getComputedStyle(cell)
          return !table.querySelector('th') || parseFloat(style.paddingTop || '0') < 6 || getComputedStyle(table).borderTopStyle === 'none'
        })
        const cardDepth = [...document.querySelectorAll('.page-content *')].reduce((max, element) => {
          const style = getComputedStyle(element)
          if (style.backgroundColor !== 'rgb(255, 255, 255)' && style.backgroundColor !== 'rgba(255, 255, 255, 1)') return max
          let depth = 0
          let parent = element.parentElement
          while (parent) { const parentStyle = getComputedStyle(parent); if (parentStyle.backgroundColor === 'rgb(255, 255, 255)' && parentStyle.borderTopStyle !== 'none') depth++; parent = parent.parentElement }
          return Math.max(max, depth)
        }, 0)
        const content = document.querySelector('.page-content, .login-page')
        const pageHeader = content?.querySelector('h1')
        const pageDescription = content?.querySelector('.section-description, .page-heading p:not(.eyebrow), .login-subtitle')
        const loginButton = document.querySelector('.login-submit')
        const luminance = value => value.match(/[\d.]+/g)?.slice(0, 3).map(Number).map(channel => {
          const normalized = channel / 255
          return normalized <= 0.04045 ? normalized / 12.92 : ((normalized + 0.055) / 1.055) ** 2.4
        }).reduce((sum, channel, index) => sum + channel * [0.2126, 0.7152, 0.0722][index], 0)
        const loginStyle = loginButton ? getComputedStyle(loginButton) : null
        const loginContrast = loginStyle ? (() => {
          const [dark, light] = [luminance(loginStyle.color), luminance(loginStyle.backgroundColor)].sort((a, b) => a - b)
          return (light + 0.05) / (dark + 0.05)
        })() : null
        const primaryActions = buttons.filter(button => button.classList.contains('button-dark') || button.classList.contains('button-primary') || button.getAttribute('type') === 'submit')
        const contentRect = content?.getBoundingClientRect()
        const contentStyle = content ? getComputedStyle(content) : null
        const textSample = [...(content?.querySelectorAll('h1,h2,p,label') || [])]
          .filter(element => visible(element) && element.textContent.trim())
          .slice(0, 12)
          .map(element => {
            const rect = element.getBoundingClientRect()
            const style = getComputedStyle(element)
            return { tag: element.tagName.toLowerCase(), text: element.textContent.trim().slice(0, 72), width: Math.round(rect.width), height: Math.round(rect.height), fontSize: style.fontSize, lineHeight: style.lineHeight, color: style.color }
          })
        return {
          path: location.pathname,
          scrollWidth: document.documentElement.scrollWidth,
          viewportWidth: innerWidth,
          rootChildren: document.querySelector('#app')?.children.length ?? 0,
          topbarWidth: document.querySelector('.topbar')?.getBoundingClientRect().width ?? 0,
          contentTop: document.querySelector('.page-content')?.getBoundingClientRect().top ?? 0,
          topbarBottom: document.querySelector('.topbar')?.getBoundingClientRect().bottom ?? 0,
          squeezedButtons: buttons.filter(button => button.scrollWidth > button.clientWidth + 1).length,
          squeezedButtonDetails: buttons.filter(button => button.scrollWidth > button.clientWidth + 1).map(button => ({ text: button.textContent.trim(), title: button.getAttribute('title'), aria: button.getAttribute('aria-label'), width: button.getBoundingClientRect().width, clientWidth: button.clientWidth, scrollWidth: button.scrollWidth })),
          defaultControls: defaultControls.length,
          unstyledTables: unstyledTables.length,
          cardDepth,
          pageHeader: Boolean(pageHeader),
          pageDescription: Boolean(pageDescription),
          headingFontSize: pageHeader ? getComputedStyle(pageHeader).fontSize : '',
          contentWidth: contentRect ? Math.round(contentRect.width) : 0,
          contentPadding: contentStyle ? `${contentStyle.paddingTop} ${contentStyle.paddingRight} ${contentStyle.paddingBottom} ${contentStyle.paddingLeft}` : '',
          primaryActions: primaryActions.length,
          visibleButtons: buttons.length,
          textSample,
          loginTitle: document.querySelector('.login-intro-copy h1')?.textContent.trim() || '',
          loginButtonColor: document.querySelector('.login-submit') ? getComputedStyle(document.querySelector('.login-submit')).color : '',
          loginButtonBackground: document.querySelector('.login-submit') ? getComputedStyle(document.querySelector('.login-submit')).backgroundColor : '',
          loginFieldBorder: document.querySelector('.login-field > div') ? getComputedStyle(document.querySelector('.login-field > div')).borderColor : '',
          loginContrast,
        }
      })
      const safeName = route.replace(/[^a-z0-9]+/gi, '-').replace(/^-|-$/g, '') || 'root'
      const screenshot = `${role}-${viewport.width}x${viewport.height}-${safeName}${name ? `-${name}` : ''}.png`
      await page.screenshot({ path: path.join(auditDir, screenshot), fullPage: true, animations: 'disabled' })
      const expectedResourceErrors = scenario === 'micro-author-forbidden'
        ? resourceConsoleErrors.filter(text => text.includes('status of 403')).length
        : scenario === 'study-plan-hint'
          ? resourceConsoleErrors.filter(text => text.includes('status of 409')).length
          : 0
      results.push({ ...metrics, role, viewport: `${viewport.width}x${viewport.height}`, requested: route, scenario, scenarioError, final: metrics.path, roleRedirectPass: metrics.path === expectedPath(role, route), overflow: metrics.scrollWidth > metrics.viewportWidth + 1, blankRoot: metrics.rootChildren === 0, topbarOverflow: metrics.topbarWidth > metrics.viewportWidth + 1, topbarOverlap: metrics.topbarBottom > metrics.contentTop + 1, screenshot, consoleErrors: [...consoleErrors], pageErrors: [...pageErrors], httpErrors: [...httpErrors], resourceConsoleErrors: [...resourceConsoleErrors], expectedHttpErrors: [...expectedHttpErrors], expectedResourceErrors })
      consoleErrors.length = 0
      pageErrors.length = 0
      expectedHttpErrors.length = 0
      httpErrors.length = 0
      resourceConsoleErrors.length = 0
    }
    await context.close()
    }
  }
  if (!results.length) throw new Error('No routes matched the visual review filters')
  const failures = results.filter(item => item.scenarioError || !item.roleRedirectPass || item.overflow || item.blankRoot || item.topbarOverflow || item.topbarOverlap || item.squeezedButtons || item.defaultControls || item.unstyledTables || !item.pageHeader || !item.pageDescription || item.consoleErrors.length || item.pageErrors.length || item.httpErrors.length || item.resourceConsoleErrors.length !== item.expectedResourceErrors || (item.scenario === 'micro-author-forbidden' && !item.expectedHttpErrors.length) || (item.role === 'GUEST' && !(item.loginContrast >= 4.5)))
  const reportPath = path.join(auditDir, 'metrics.json')
  await writeFile(reportPath, JSON.stringify({ scope: 'Browser rendering with intercepted API fixtures, not live backend integration', total: results.length, failures, results }, null, 2), 'utf8')
  console.log(`UI smoke: ${results.length - failures.length}/${results.length} passed. ${reportPath}`)
  for (const item of failures) console.error(`${item.role} ${item.viewport} ${item.requested}: ${item.screenshot}${item.scenarioError ? ` (${item.scenarioError})` : ''}`)
  if (failures.length) process.exitCode = 1
} finally {
  try { await browser?.close() } finally { await server.close() }
}
