<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  AlertCircle,
  Bookmark,
  BookOpen,
  BookOpenCheck,
  Compass,
  FileText,
  MessageCircleQuestion,
  MessageSquare,
  Moon,
  Network,
  Pause,
  Play,
  RotateCcw,
  Search,
  ShieldAlert,
  Sparkles,
  Sun,
  Wrench,
  X,
  Zap,
} from '@lucide/vue'
import { learningApi } from '../api/client'
import type { TutorSession } from '../api/tutor'
import type {
  AdaptivePracticeItem,
  AdminUnresolvedQuestionItem,
  Course,
  CoverageAuditItem,
  FullTextSearchHit,
  HighlightSegment,
  KnowledgePoint,
  LearningBookmarkItem,
  LearningNote,
  WrongQuestionView,
} from '../api/types'
import { useFocusTimer } from '../composables/useFocusTimer'
import { useObservableProgress } from '../composables/useObservableProgress'
import { courseHref, readLastLearningContext, type LearningContext } from '../domain/learningContext'
import { ADMIN_SECTIONS, STUDENT_SECTIONS } from '../domain/navigation'
import SpringModal from './SpringModal.vue'
import RealProgressBar from './RealProgressBar.vue'
import ContentSwapStage from './ContentSwapStage.vue'

type PaletteItemKind =
  | 'route'
  | 'action'
  | 'course'
  | 'knowledge'
  | 'micro'
  | 'wrong'
  | 'note'
  | 'bookmark'
  | 'session'
  | 'ticket'
  | 'coverage'
  | 'fulltext'

interface PaletteCategoryTab {
  key: string
  label: string
  match: (item: PaletteItem) => boolean
}

interface PaletteItem {
  id: string
  group: string
  label: string
  hint: string
  segments?: HighlightSegment[]
  keywords: string
  kind: PaletteItemKind
  actionTag?: string
  run: () => void | Promise<void>
}

const props = withDefaults(
  defineProps<{
    open: boolean
    role?: string
    isDark?: boolean
  }>(),
  {
    role: 'STUDENT',
    isDark: false,
  },
)

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void
  (e: 'toggle-theme'): void
}>()

const router = useRouter()
const focusTimer = useFocusTimer()

const query = ref('')
const activeCategory = ref('all')
const activeIndex = ref(0)
const runningActionId = ref('')
const inputRef = ref<HTMLInputElement | null>(null)
const listRef = ref<HTMLElement | null>(null)
const loadingData = ref(false)
const loadedStudentData = ref(false)
const loadedAdminData = ref(false)
const indexProgress = useObservableProgress({ mode: 'stepped', delayMs: 150, completeHoldMs: 320 })

const courseItems = ref<Course[]>([])
const knowledgeItems = ref<KnowledgePoint[]>([])
const noteItems = ref<LearningNote[]>([])
const bookmarkItems = ref<LearningBookmarkItem[]>([])
const sessionItems = ref<TutorSession[]>([])
const wrongItems = ref<WrongQuestionView[]>([])
const pendingTicketItems = ref<AdminUnresolvedQuestionItem[]>([])
const coverageItems = ref<CoverageAuditItem[]>([])
const fullTextHits = ref<FullTextSearchHit[]>([])
const fullTextEngine = ref('')
const fullTextLoading = ref(false)
const lastLearningCtx = ref<LearningContext | null>(readLastLearningContext())

let indexReqSeq = 0
let fullTextReqSeq = 0
let fullTextDebounceTimer: ReturnType<typeof setTimeout> | null = null

const isAdmin = computed(() => props.role === 'ADMIN')

const STUDENT_GROUP_LABELS: Record<string, string> = {
  overview: '概览与课程',
  'graph-tutor': '图谱与助教',
  practice: '练习与复习',
  plan: '计划与推荐',
  experiment: '实验与评估',
}

const ADMIN_GROUP_LABELS: Record<string, string> = {
  'admin-teaching': '教学与用户管理',
  'admin-content': '内容与题库中心',
  'admin-experiments': '实验与观测中心',
}

const ADMIN_TAB_HINTS: Record<string, string> = {
  '/teaching-dashboard': '班级掌握趋势与薄弱环节分析',
  '/admin/users': '师生账号、角色权限与令牌吊销配置',
  'course': '维护课程章节结构与知识点图谱实体映射',
  'question-bank': '导入、审校与发布课程练习题库版本',
  'diagnosis': '配置选项级典型错因与消错跳转指引',
  'micro-lessons': '生成、审核与发布基于图谱证据的微课',
  'coverage': '逐知识点审计微课、习题、错因与闪卡覆盖度',
  'unresolved': '查看并回复学生零证据转交答疑工单',
  'ppt-pipeline': '上传课件 PPT 自动抽取三元组受控写入图空间',
  'comparison': '运行并对比多臂知识图谱增强问答实验',
  'tasks': '管理实验任务、分组分配与结果导出',
  'evaluation': '查看 Paas 教学效率与双条件非参数统计检验',
  'agent-observability': '监控四域舱壁调度、工具容错、忠实度与支架跃迁',
}

const categoryTabs = computed<PaletteCategoryTab[]>(() => {
  if (isAdmin.value) {
    return [
      { key: 'all', label: '全部', match: () => true },
      { key: 'workbench', label: '工作台页签', match: (item) => item.kind === 'route' || item.kind === 'action' },
      { key: 'tickets', label: '待回工单', match: (item) => item.kind === 'ticket' },
      { key: 'content', label: '课程与体检', match: (item) => item.kind === 'course' || item.kind === 'coverage' },
    ]
  }
  return [
    { key: 'all', label: '全部', match: () => true },
    { key: 'quick', label: '快捷与页面', match: (item) => item.kind === 'route' || item.kind === 'action' },
    {
      key: 'course-micro',
      label: '课程与微课',
      match: (item) => item.kind === 'course' || item.kind === 'knowledge' || item.kind === 'micro',
    },
    { key: 'wrong-note', label: '错题·笔记·收藏', match: (item) => item.kind === 'wrong' || item.kind === 'note' || item.kind === 'bookmark' },
    { key: 'session', label: '助教会话', match: (item) => item.kind === 'session' },
  ]
})

const categoryOrder = computed(() => categoryTabs.value.map((tab) => tab.key))

function clearFullTextState() {
  if (fullTextDebounceTimer !== null) {
    clearTimeout(fullTextDebounceTimer)
    fullTextDebounceTimer = null
  }
  fullTextReqSeq++
  fullTextHits.value = []
  fullTextEngine.value = ''
  fullTextLoading.value = false
}

function resetSearchIndex() {
  indexReqSeq++
  clearFullTextState()
  loadingData.value = false
  loadedStudentData.value = false
  loadedAdminData.value = false
  courseItems.value = []
  knowledgeItems.value = []
  noteItems.value = []
  bookmarkItems.value = []
  sessionItems.value = []
  wrongItems.value = []
  pendingTicketItems.value = []
  coverageItems.value = []
  lastLearningCtx.value = readLastLearningContext()
  indexProgress.reset()
}

function closePalette() {
  emit('update:open', false)
}

function selectCategory(key: string) {
  activeCategory.value = key
  activeIndex.value = 0
  inputRef.value?.focus()
}

function navigateTo(path: string, routeQuery?: Record<string, string | number>) {
  closePalette()
  if (!routeQuery) {
    void router.push({ path })
    return
  }
  const normalizedQuery: Record<string, string> = {}
  for (const [k, v] of Object.entries(routeQuery)) {
    if (v !== undefined && v !== null && String(v) !== '') {
      normalizedQuery[k] = String(v)
    }
  }
  void router.push(Object.keys(normalizedQuery).length ? { path, query: normalizedQuery } : { path })
}

async function ensureStudentSearchIndex() {
  if (isAdmin.value || loadedStudentData.value || loadingData.value) return
  const seq = ++indexReqSeq
  loadingData.value = true
  indexProgress.start({ mode: 'stepped', totalSteps: 6, label: '正在同步学习检索索引…' })
  try {
    const apiRecord = learningApi as Record<string, unknown>
    const callCourses =
      typeof apiRecord.courses === 'function'
        ? (apiRecord.courses as () => Promise<Course[]>)()
        : Promise.resolve([])
    const callKps =
      typeof learningApi.knowledgePoints === 'function'
        ? learningApi.knowledgePoints()
        : Promise.resolve([])
    const callNotes =
      typeof learningApi.notes === 'function'
        ? learningApi.notes()
        : Promise.resolve([])
    const callBookmarks =
      typeof apiRecord.bookmarksList === 'function'
        ? (apiRecord.bookmarksList as () => Promise<LearningBookmarkItem[]>)()
        : Promise.resolve([])
    const callSessions =
      typeof learningApi.sessions === 'function'
        ? learningApi.sessions()
        : Promise.resolve([])
    const callWrongBook =
      typeof apiRecord.wrongBook === 'function'
        ? (apiRecord.wrongBook as () => Promise<WrongQuestionView[]>)()
        : Promise.resolve([])

    const [coursesRes, kpsRes, notesRes, bookmarksRes, sessionsRes, wrongRes] = await Promise.allSettled([
      callCourses.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步学习检索索引…') }),
      callKps.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步学习检索索引…') }),
      callNotes.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步学习检索索引…') }),
      callBookmarks.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步学习检索索引…') }),
      callSessions.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步学习检索索引…') }),
      callWrongBook.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步学习检索索引…') }),
    ])

    if (seq !== indexReqSeq) return
    courseItems.value = coursesRes.status === 'fulfilled' && Array.isArray(coursesRes.value) ? coursesRes.value : []
    knowledgeItems.value = kpsRes.status === 'fulfilled' && Array.isArray(kpsRes.value) ? kpsRes.value : []
    noteItems.value = notesRes.status === 'fulfilled' && Array.isArray(notesRes.value) ? notesRes.value : []
    bookmarkItems.value = bookmarksRes.status === 'fulfilled' && Array.isArray(bookmarksRes.value) ? bookmarksRes.value : []
    sessionItems.value = sessionsRes.status === 'fulfilled' && Array.isArray(sessionsRes.value) ? sessionsRes.value : []
    wrongItems.value =
      wrongRes.status === 'fulfilled' && Array.isArray(wrongRes.value)
        ? wrongRes.value.filter((item) => item.status !== 'MASTERED')
        : []
    loadedStudentData.value = true
    indexProgress.complete({ label: '索引同步完成' })
  } finally {
    if (seq === indexReqSeq) {
      loadingData.value = false
    }
  }
}

async function ensureAdminSearchIndex() {
  if (!isAdmin.value || loadedAdminData.value || loadingData.value) return
  const seq = ++indexReqSeq
  loadingData.value = true
  indexProgress.start({ mode: 'stepped', totalSteps: 3, label: '正在同步教学工作台索引…' })
  try {
    const apiRecord = learningApi as Record<string, unknown>
    const callCourses =
      typeof apiRecord.courses === 'function'
        ? (apiRecord.courses as () => Promise<Course[]>)()
        : Promise.resolve([])
    const callUnresolved =
      typeof apiRecord.adminUnresolvedQuestions === 'function'
        ? (apiRecord.adminUnresolvedQuestions as (p?: { status?: string }) => Promise<{ items?: AdminUnresolvedQuestionItem[] }>)({ status: 'PENDING' })
        : Promise.resolve({ items: [] })
    const callCoverage =
      typeof apiRecord.adminCoverageAudit === 'function'
        ? (apiRecord.adminCoverageAudit as () => Promise<{ items?: CoverageAuditItem[] }>)()
        : Promise.resolve({ items: [] })

    const [coursesRes, unresolvedRes, coverageRes] = await Promise.allSettled([
      callCourses.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步教学工作台索引…') }),
      callUnresolved.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步教学工作台索引…') }),
      callCoverage.finally(() => { if (seq === indexReqSeq) indexProgress.advanceStep('正在同步教学工作台索引…') }),
    ])

    if (seq !== indexReqSeq) return
    courseItems.value = coursesRes.status === 'fulfilled' && Array.isArray(coursesRes.value) ? coursesRes.value : []
    pendingTicketItems.value =
      unresolvedRes.status === 'fulfilled' && Array.isArray(unresolvedRes.value?.items)
        ? unresolvedRes.value.items
        : []
    coverageItems.value =
      coverageRes.status === 'fulfilled' && Array.isArray(coverageRes.value?.items)
        ? coverageRes.value.items
        : []
    loadedAdminData.value = true
    indexProgress.complete({ label: '索引同步完成' })
  } finally {
    if (seq === indexReqSeq) {
      loadingData.value = false
    }
  }
}

function startPresetFocusInPlace(presetKey: 'focus25' | 'sprint15') {
  focusTimer.setCollapsed(false)
  focusTimer.selectPreset(presetKey)
  if (!focusTimer.running.value) {
    focusTimer.toggleRun()
  }
  closePalette()
}

async function startQuickFivePractice() {
  if (runningActionId.value) return
  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.adaptivePractice !== 'function') {
    navigateTo('/adaptive-practice')
    return
  }
  runningActionId.value = 'action:quick-practice-5'
  try {
    const items = await (apiRecord.adaptivePractice as (p: { limit: number; courseId?: number }) => Promise<AdaptivePracticeItem[]>)({
      limit: 5,
      ...(lastLearningCtx.value?.courseId ? { courseId: lastLearningCtx.value.courseId } : {}),
    })
    const ids = Array.isArray(items)
      ? items
          .map((item) => Number(item.questionId))
          .filter((id) => Number.isInteger(id) && id > 0)
          .slice(0, 5)
      : []
    if (ids.length > 0) {
      navigateTo('/practice', { questionIds: ids.join(',') })
    } else {
      navigateTo('/adaptive-practice')
    }
  } catch {
    navigateTo('/adaptive-practice')
  } finally {
    runningActionId.value = ''
  }
}

const courseNameById = computed(() => {
  const map = new Map<number, string>()
  for (const c of courseItems.value) {
    map.set(c.id, c.name)
  }
  return map
})

const allItems = computed<PaletteItem[]>(() => {
  const items: PaletteItem[] = []

  if (isAdmin.value) {
    for (const [groupId, entries] of Object.entries(ADMIN_SECTIONS)) {
      const groupName = ADMIN_GROUP_LABELS[groupId] || '管理工作台'
      for (const entry of entries) {
        const tabKey = entry.query?.tab
        const itemId = tabKey ? `route:${entry.path}:${tabKey}` : `route:${entry.path}`
        const hint = (tabKey ? ADMIN_TAB_HINTS[tabKey] : ADMIN_TAB_HINTS[entry.path]) || `${groupName} · ${entry.path}`
        items.push({
          id: itemId,
          group: '管理工作台',
          label: entry.label,
          hint: `${groupName} · ${hint}`,
          keywords: `${entry.label} ${groupName} ${entry.path} ${tabKey || ''} ${hint}`,
          kind: 'route',
          run: () => navigateTo(entry.path, entry.query),
        })
      }
    }

    items.push({
      id: 'action:toggle-theme',
      group: '快捷操作',
      label: props.isDark ? '切换到浅色模式' : '切换到深色护眼模式',
      hint: '同步界面与图表配色主题',
      keywords: '主题 深色 浅色 dark light theme',
      kind: 'action',
      actionTag: '免跳页',
      run: () => {
        emit('toggle-theme')
        closePalette()
      },
    })

    items.push(
      {
        id: 'admin-action:variant-factory',
        group: '教研与观测快捷',
        label: '变式题与迷思干扰项草稿工厂',
        hint: '基于课程知识图谱合成 V12 草稿题（需人工审校导入）',
        keywords: '变式题 迷思 干扰项 草稿 工厂 variant question bank',
        kind: 'action',
        run: () => navigateTo('/admin/content', { tab: 'question-bank' }),
      },
      {
        id: 'admin-action:misconception-overlay',
        group: '教研与观测快捷',
        label: '班级共性迷思图谱热力叠加',
        hint: '匿名聚合薄弱节点并直达微课/变式题定向干预',
        keywords: '迷思 热力 叠加 班级 薄弱 misconception overlay dashboard',
        kind: 'action',
        run: () => navigateTo('/teaching-dashboard'),
      },
      {
        id: 'admin-action:simulacra',
        group: '教研与观测快捷',
        label: '多画像模拟学生策略压测（Simulacra）',
        hint: '零 Token 复现 4 画像 × 3 策略臂教学仿真并导出 LaTeX',
        keywords: '模拟 学生 策略 压测 仿真 simulacra observability',
        kind: 'action',
        run: () => navigateTo('/admin/experiments', { tab: 'agent-observability' }),
      },
      {
        id: 'admin-action:golden-eval',
        group: '教研与观测快捷',
        label: '黄金回归基准（96 例零 Token）',
        hint: '在智能体观测台查看 13 套件工程实训与核心规则回归',
        keywords: '黄金 回归 基准 golden eval observability 96',
        kind: 'action',
        run: () => navigateTo('/admin/experiments', { tab: 'agent-observability' }),
      },
    )

    for (const ticket of pendingTicketItems.value) {
      const studentName = ticket.studentDisplayName || ticket.studentUsername || `学生 #${ticket.studentId}`
      const kpHint = ticket.knowledgePointHint ? ` · ${ticket.knowledgePointHint}` : ''
      const summaryText = (ticket.questionText || '').trim()
      items.push({
        id: `ticket:${ticket.id}`,
        group: '待回工单',
        label: summaryText.slice(0, 44) || `待答疑工单 #${ticket.id}`,
        hint: `${studentName}${kpHint} · 点击直达答疑处理台`,
        keywords: `答疑 工单 待回复 ${studentName} ${ticket.studentUsername || ''} ${ticket.knowledgePointHint || ''} ${summaryText}`,
        kind: 'ticket',
        run: () => navigateTo('/admin/content', { tab: 'unresolved', questionId: ticket.id }),
      })
    }

    for (const c of courseItems.value) {
      items.push({
        id: `admin-course:${c.id}`,
        group: '课程维护',
        label: c.name,
        hint: `${c.code || '课程'}${c.term ? ' · ' + c.term : ''} · 打开课程与知识点维护`,
        keywords: `课程 维护 ${c.name} ${c.code || ''} ${c.term || ''} ${c.description || ''}`,
        kind: 'course',
        run: () => navigateTo('/admin/content', { tab: 'course', courseId: c.id }),
      })
    }

    for (const cov of coverageItems.value) {
      const gapList = Array.isArray(cov.gaps) ? cov.gaps : []
      const gapText =
        gapList.length === 0
          ? '四项教学资产已全覆盖'
          : `待补齐：${gapList.map((g) => g.label).join('、')}`
      items.push({
        id: `coverage:${cov.knowledgePointId}`,
        group: '覆盖体检',
        label: `${cov.courseName} · ${cov.knowledgePointName}`,
        hint: `${gapText}（题 ${cov.questionCount} / 错因 ${cov.diagnosisCount} / 微课 ${cov.publishedMicroLessonCount}）`,
        keywords: `覆盖 体检 审计 ${cov.courseName} ${cov.knowledgePointName} ${cov.graphEntity || ''} ${gapText}`,
        kind: 'coverage',
        run: () => navigateTo('/admin/content', { tab: 'coverage', courseId: cov.courseId }),
      })
    }

    return items
  }

  // 学生端：1. 高频免跳页动作与上下文直达动作
  if (lastLearningCtx.value?.courseId) {
    const ctx = lastLearningCtx.value
    const targetTitle = ctx.sectionTitle || ctx.knowledgePointTitle || ctx.courseTitle || '上次阅读小节'
    items.push({
      id: 'action:resume-reading',
      group: '快捷操作',
      label: `继续上次学习：${targetTitle}`,
      hint: '直接回到最近一次课程阅读位置',
      keywords: `继续 上次 阅读 学习 回到 ${targetTitle} ${ctx.entity || ''}`,
      kind: 'action',
      run: () => {
        const href = courseHref(ctx)
        closePalette()
        void router.push(href)
      },
    })
  }

  if (focusTimer.running.value) {
    items.push({
      id: 'action:focus-pause',
      group: '快捷操作',
      label: `暂停当前番茄专注（剩余 ${focusTimer.formattedClock.value}）`,
      hint: '不离开当前页面，即时暂停右上角/悬浮专注倒计时',
      keywords: '暂停 番茄 专注 计时 pause timer focus',
      kind: 'action',
      actionTag: '免跳页',
      run: () => {
        focusTimer.toggleRun()
        closePalette()
      },
    })
  } else if (focusTimer.isActiveSession.value && focusTimer.phase.value === 'paused') {
    items.push({
      id: 'action:focus-resume',
      group: '快捷操作',
      label: `继续当前番茄专注（剩余 ${focusTimer.formattedClock.value}）`,
      hint: '不离开当前页面，恢复已暂停的专注倒计时悬浮窗',
      keywords: '继续 恢复 番茄 专注 计时 resume timer focus',
      kind: 'action',
      actionTag: '免跳页',
      run: () => {
        focusTimer.setCollapsed(false)
        focusTimer.toggleRun()
        closePalette()
      },
    })
  }

  items.push({
    id: 'action:focus-25',
    group: '快捷操作',
    label: '开启 25 分钟番茄专注',
    hint: '免跳页直接启动全站悬浮专注计时器（25:00）',
    keywords: '开启 启动 25 分钟 番茄 专注 计时 pomodoro focus timer',
    kind: 'action',
    actionTag: '免跳页',
    run: () => startPresetFocusInPlace('focus25'),
  })

  items.push({
    id: 'action:focus-15',
    group: '快捷操作',
    label: '开启 15 分钟短冲专注',
    hint: '免跳页启动 15 分钟轻量冲刺倒计时悬浮窗',
    keywords: '开启 启动 15 分钟 短冲 番茄 专注 计时 sprint timer',
    kind: 'action',
    actionTag: '免跳页',
    run: () => startPresetFocusInPlace('sprint15'),
  })

  if (focusTimer.isActiveSession.value) {
    items.push({
      id: 'action:focus-reset',
      group: '快捷操作',
      label: '重置并关闭番茄专注计时',
      hint: '结束当前番茄计时并收起全站悬浮计时窗',
      keywords: '重置 关闭 结束 番茄 专注 计时 reset timer',
      kind: 'action',
      actionTag: '免跳页',
      run: () => {
        focusTimer.resetTimer()
        closePalette()
      },
    })
  }

  items.push({
    id: 'action:quick-practice-5',
    group: '快捷操作',
    label: '随机抽 5 道薄弱题快练',
    hint: '按个人薄弱度与到期状态即时组卷 5 题进入精练',
    keywords: '随机 抽 5 道 薄弱题 快练 刷题 专项 adaptive practice',
    kind: 'action',
    run: () => startQuickFivePractice(),
  })

  items.push({
    id: 'action:weak-graph-edges',
    group: '快捷操作',
    label: '开启知识图谱薄弱知识边诊断',
    hint: '在 G6 画布虚线高亮个人错题/遗忘关联边并双步靶向修补',
    keywords: '薄弱知识边诊断 虚线 修补 知识图谱 错因 weak edge graph',
    kind: 'action',
    run: () =>
      navigateTo('/knowledge', {
        weakEdges: '1',
        ...(lastLearningCtx.value?.entity ? { entity: lastLearningCtx.value.entity } : {}),
      }),
  })

  items.push({
    id: 'action:toggle-theme',
    group: '快捷操作',
    label: props.isDark ? '切换到浅色模式' : '切换到深色护眼模式',
    hint: '同步界面与图表配色主题',
    keywords: '主题 深色 浅色 dark light theme',
    kind: 'action',
    actionTag: '免跳页',
    run: () => {
      emit('toggle-theme')
      closePalette()
    },
  })

  items.push({
    id: 'action:feynman',
    group: '快捷操作',
    label: '开启费曼试讲自检',
    hint: '在 AI 学习助教中口述知识点并检验三元组覆盖程度',
    keywords: '费曼 feynman 自检 试讲 AI 助教 tutor',
    kind: 'action',
    run: () => navigateTo('/tutor', { activity: 'feynman' }),
  })

  items.push({
    id: 'action:student-guide',
    group: '快捷操作',
    label: '打开学生端使用文档',
    hint: '查看平台核心功能流程、教师实时答疑与快捷键',
    keywords: '使用文档 帮助 指南 guide help doc',
    kind: 'action',
    run: () => navigateTo('/guide'),
  })

  items.push(
    {
      id: 'action:code-clinic',
      group: '工程实训工坊',
      label: '代码坏味道与设计原则走查诊所',
      hint: '纯静态审查反模式代码行并输出最小重构 Diff',
      keywords: '代码 走查 坏味道 重构 设计原则 clinic practice',
      kind: 'action',
      run: () => navigateTo('/practice', { mode: 'code-clinic' }),
    },
    {
      id: 'action:case-rubric',
      group: '工程实训工坊',
      label: '开放案例 KG-Rubric 透明采分自测',
      hint: '基于课程知识图谱推导采分细则并核验逻辑断裂边',
      keywords: '开放 案例 简答 采分 rubric practice',
      kind: 'action',
      run: () => navigateTo('/practice', { mode: 'case-rubric' }),
    },
    {
      id: 'action:concept-map-builder',
      group: '工程实训工坊',
      label: '交互式概念图自建与双对齐诊断',
      hint: '在掌握图谱中亲手连线构建概念网络检验方向与拓扑',
      keywords: '概念图 自建 连线 双对齐 mastery builder',
      kind: 'action',
      run: () => navigateTo('/mastery-map'),
    },
    {
      id: 'action:architecture-debate',
      group: '工程实训工坊',
      label: '双视角工程架构微研讨沙盒',
      hint: '倡导者与审查官循证立论，由你完成工程权衡裁决',
      keywords: '辩论 研讨 架构 权衡 debate openmaic tutor',
      kind: 'action',
      run: () => navigateTo('/tutor', { activity: 'debate' }),
    },
    {
      id: 'action:goal-skill-gap',
      group: '工程实训工坊',
      label: '目标导向技能缺口与冲刺规划',
      hint: '输入目标与时间预算，跳过已掌握先修生成冲刺路径',
      keywords: '目标 冲刺 技能缺口 规划 genmentor study plan',
      kind: 'action',
      run: () => navigateTo('/study-plan'),
    },
    {
      id: 'action:se-vmodel-studio',
      group: '工程实训工坊',
      label: '软件工程 V 模型综合工坊',
      hint: '一站式演练等价类/边界值测试、SRS 歧义诊所与图谱 Parsons 拼装',
      keywords: 'V模型 软件工程 黑盒 EP BVA 需求歧义 SRS Parsons 拼装 practice se-studio',
      kind: 'action',
      run: () => navigateTo('/practice', { mode: 'se-studio' }),
    },
  )

  // 2. 学生端页面导航
  for (const [groupId, entries] of Object.entries(STUDENT_SECTIONS)) {
    const groupName = STUDENT_GROUP_LABELS[groupId] || '学习导航'
    for (const entry of entries) {
      items.push({
        id: `route:${entry.path}`,
        group: '学习导航',
        label: entry.label,
        hint: `${groupName} · ${entry.path}`,
        keywords: `${entry.label} ${groupName} ${entry.path}`,
        kind: 'route',
        run: () => navigateTo(entry.path),
      })
    }
  }

  // 3. 9 门课程直达
  for (const c of courseItems.value) {
    const desc = (c.description || '').trim()
    items.push({
      id: `course:${c.id}`,
      group: '课程直达',
      label: c.name,
      hint: `${c.term ? c.term + ' · ' : ''}${desc ? desc.slice(0, 36) : '进入该课程章节阅读与自测'}`,
      keywords: `课程 ${c.name} ${c.code || ''} ${c.term || ''} ${desc}`,
      kind: 'course',
      run: () => navigateTo('/courses', { courseId: c.id }),
    })
  }

  // 4. 知识点阅读直达 + 36 篇已发布证据微课直达
  for (const kp of knowledgeItems.value) {
    const desc = (kp.description || '').trim()
    const cName = courseNameById.value.get(kp.courseId) || ''
    items.push({
      id: `kp:${kp.id}`,
      group: '知识点直达',
      label: kp.name,
      hint: `${cName ? cName + ' · ' : ''}${kp.graphEntity ? kp.graphEntity + (desc ? ' · ' : '') : ''}${desc ? desc.slice(0, 34) : kp.graphEntity ? '' : '核心知识点'}`,
      keywords: `${kp.name} ${cName} ${kp.graphEntity || ''} ${desc}`,
      kind: 'knowledge',
      run: () =>
        navigateTo('/courses', {
          ...(kp.courseId ? { courseId: kp.courseId } : {}),
          knowledgePointId: kp.id,
        }),
    })

    items.push({
      id: `micro:${kp.id}`,
      group: '证据微课',
      label: `微课：${kp.name}`,
      hint: `${cName ? cName + ' · ' : ''}查看该节已发布证据微课与溯源三元组`,
      keywords: `证据微课 微课 ${kp.name} ${cName} ${kp.graphEntity || ''}`,
      kind: 'micro',
      run: () =>
        navigateTo('/micro-lessons', {
          ...(kp.courseId ? { courseId: kp.courseId } : {}),
          knowledgePointId: kp.id,
        }),
    })
  }

  // 5. 个人待消错错题直达
  for (const wrong of wrongItems.value) {
    const stem = (wrong.question || '').trim()
    items.push({
      id: `wrong:${wrong.id}`,
      group: '待攻克错题',
      label: stem.slice(0, 46) || `错题 #${wrong.questionId}`,
      hint: `${wrong.knowledgePoint || '关联知识点'} · 累计答错 ${wrong.wrongCount} 次 · 点击重做消错`,
      keywords: `错题 待复习 消错 ${wrong.knowledgePoint || ''} ${stem}`,
      kind: 'wrong',
      run: () => navigateTo('/practice', { wrongItemId: wrong.id }),
    })
  }

  // 6. 学习笔记
  for (const note of noteItems.value) {
    items.push({
      id: `note:${note.id}`,
      group: '学习笔记',
      label: note.title || '未命名笔记',
      hint: note.tags?.length ? `标签: ${note.tags.join(' / ')}` : (note.content || '').slice(0, 40),
      keywords: `笔记 ${note.title || ''} ${note.content || ''} ${(note.tags || []).join(' ')}`,
      kind: 'note',
      run: () => navigateTo('/notes', { noteId: note.id }),
    })
  }

  // 6.5 收藏内容直达
  for (const bm of bookmarkItems.value) {
    const kindText = bm.targetType === 'SECTION' ? '课程小节' : '知识点'
    items.push({
      id: `bookmark:${bm.targetType}:${bm.targetId}`,
      group: '收藏直达',
      label: bm.title || `收藏${kindText}`,
      hint: `${bm.courseName ? bm.courseName + ' · ' : ''}已收藏${kindText}${bm.knowledgePointName && bm.targetType === 'SECTION' ? ' · ' + bm.knowledgePointName : ''}`,
      keywords: `收藏 ${kindText} ${bm.title || ''} ${bm.courseName || ''} ${bm.knowledgePointName || ''} ${bm.graphEntity || ''}`,
      kind: 'bookmark',
      run: () => {
        if (bm.targetType === 'SECTION') {
          navigateTo('/courses', {
            ...(bm.courseId ? { courseId: bm.courseId } : {}),
            sectionId: bm.targetId,
          })
        } else if (bm.courseId && bm.knowledgePointId) {
          navigateTo('/courses', { courseId: bm.courseId, knowledgePointId: bm.knowledgePointId })
        } else if (bm.graphEntity) {
          navigateTo('/knowledge', { entity: bm.graphEntity })
        } else {
          navigateTo('/notes', { tab: 'bookmarks' })
        }
      },
    })
  }

  // 7. 历史助教会话（精确携带 sessionId 直达）
  for (const s of sessionItems.value) {
    items.push({
      id: `session:${s.id}`,
      group: '历史助教对话',
      label: s.title || `助教会话 #${s.id}`,
      hint: '打开 AI 学习助教并切换到该条历史对话',
      keywords: `${s.title || ''} 对话 助教 会话 session`,
      kind: 'session',
      run: () => navigateTo('/tutor', { sessionId: s.id }),
    })
  }

  return items
})

const categoryFilteredItems = computed(() => {
  const tab = categoryTabs.value.find((t) => t.key === activeCategory.value) ?? categoryTabs.value[0]
  return tab ? allItems.value.filter((item) => tab.match(item)) : allItems.value
})

const filteredItems = computed(() => {
  const kw = query.value.trim().toLowerCase()
  const source = categoryFilteredItems.value
  if (!kw) {
    if (activeCategory.value !== 'all') {
      return source.slice(0, 24)
    }
    if (isAdmin.value) {
      const base = source.filter((item) => item.kind === 'route' || item.kind === 'action')
      const tickets = source.filter((item) => item.kind === 'ticket').slice(0, 4)
      return [...tickets, ...base].slice(0, 24)
    }
    const actionsAndRoutes = source.filter((item) => item.kind === 'action' || item.kind === 'route')
    const extraCourses = source.filter((item) => item.kind === 'course').slice(0, 4)
    const extraWrongs = source.filter((item) => item.kind === 'wrong').slice(0, 3)
    return [...actionsAndRoutes, ...extraCourses, ...extraWrongs].slice(0, 26)
  }
  const tokens = kw.split(/\s+/).filter(Boolean)
  const localMatches = source
    .filter((item) => {
      const haystack = `${item.label} ${item.hint} ${item.group} ${item.keywords}`.toLowerCase()
      return tokens.every((t) => haystack.includes(t))
    })
    .slice(0, 20)

  const remoteItems: PaletteItem[] =
    activeCategory.value === 'all' && kw.length >= 2
      ? fullTextHits.value.map((hit) => ({
          id: `fulltext:${hit.docId}`,
          group: hit.docTypeLabel || '正文全文',
          label: hit.title || '全文命中',
          hint: hit.snippet || '',
          segments: hit.segments,
          keywords: '',
          kind: 'fulltext' as const,
          actionTag: fullTextEngine.value === 'ELASTICSEARCH' ? 'ES' : 'MySQL',
          run: () => navigateFullTextHit(hit),
        }))
      : []

  return [...localMatches, ...remoteItems].slice(0, 28)
})

function navigateFullTextHit(hit: FullTextSearchHit) {
  switch (hit.docType) {
    case 'COURSE_SECTION':
      navigateTo('/courses', {
        ...(hit.courseId ? { courseId: hit.courseId } : {}),
        ...(hit.sectionId ? { sectionId: hit.sectionId } : {}),
      })
      return
    case 'MICRO_LESSON':
      navigateTo('/micro-lessons', {
        ...(hit.courseId ? { courseId: hit.courseId } : {}),
        ...(hit.sectionId ? { sectionId: hit.sectionId } : {}),
        ...(hit.knowledgePointId ? { knowledgePointId: hit.knowledgePointId } : {}),
      })
      return
    case 'NOTE':
      navigateTo('/notes', { noteId: hit.sourceId })
      return
    case 'TUTOR_MESSAGE':
      navigateTo('/tutor', {
        ...(hit.sessionId ? { sessionId: hit.sessionId } : {}),
      })
      return
    case 'TEACHER_QA':
      if (isAdmin.value) {
        navigateTo('/admin/content', { tab: 'unresolved' })
      } else {
        navigateTo('/tutor', { activity: 'teacher-qa' })
      }
      return
    default:
      navigateTo('/dashboard')
  }
}

watch(query, (raw) => {
  if (!props.open) return
  if (fullTextDebounceTimer !== null) {
    clearTimeout(fullTextDebounceTimer)
    fullTextDebounceTimer = null
  }
  const trimmed = raw.trim()
  if (trimmed.length < 2) {
    fullTextReqSeq++
    fullTextHits.value = []
    fullTextEngine.value = ''
    fullTextLoading.value = false
    return
  }
  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.fullTextSearch !== 'function') return
  const callSearch = apiRecord.fullTextSearch as (q: string, type?: string, limit?: number) => Promise<{ engine: string; hits: FullTextSearchHit[] }>
  const seq = ++fullTextReqSeq
  fullTextLoading.value = true
  fullTextDebounceTimer = setTimeout(async () => {
    fullTextDebounceTimer = null
    try {
      const resp = await callSearch(trimmed, undefined, 8)
      if (seq !== fullTextReqSeq) return
      fullTextEngine.value = resp?.engine || ''
      fullTextHits.value = Array.isArray(resp?.hits) ? resp.hits : []
    } catch {
      if (seq !== fullTextReqSeq) return
      fullTextHits.value = []
      fullTextEngine.value = ''
    } finally {
      if (seq === fullTextReqSeq) fullTextLoading.value = false
    }
  }, 260)
})

watch(filteredItems, (list) => {
  if (list.length === 0) {
    activeIndex.value = -1
  } else if (activeIndex.value < 0 || activeIndex.value >= list.length) {
    activeIndex.value = 0
  }
})

watch(
  () => props.role,
  () => {
    resetSearchIndex()
    activeCategory.value = 'all'
  },
)

watch(
  () => props.open,
  (opened) => {
    if (opened) {
      query.value = ''
      activeCategory.value = 'all'
      activeIndex.value = 0
      clearFullTextState()
      lastLearningCtx.value = readLastLearningContext()
      if (isAdmin.value) {
        void ensureAdminSearchIndex()
      } else {
        void ensureStudentSearchIndex()
      }
    } else {
      clearFullTextState()
    }
  },
  { immediate: true },
)

watch(activeIndex, async (idx) => {
  if (idx < 0 || !listRef.value) return
  await nextTick()
  const el = listRef.value.querySelector(`[data-palette-index="${idx}"]`) as HTMLElement | null
  if (el && typeof el.scrollIntoView === 'function') {
    el.scrollIntoView({ block: 'nearest' })
  }
})

function moveSelection(delta: number) {
  const total = filteredItems.value.length
  if (!total) return
  activeIndex.value = (activeIndex.value + delta + total) % total
}

function executeActive() {
  const item = filteredItems.value[activeIndex.value]
  if (item) void item.run()
}

function onInputKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    moveSelection(1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    moveSelection(-1)
  } else if (event.key === 'Enter' && !event.isComposing) {
    event.preventDefault()
    executeActive()
  }
}

onMounted(() => {
  window.addEventListener('session:changed', resetSearchIndex)
})

onBeforeUnmount(() => {
  clearFullTextState()
  window.removeEventListener('session:changed', resetSearchIndex)
})
</script>

<template>
  <SpringModal
    :open="open"
    align="top"
    :z-index="1600"
    backdrop-class="command-palette-backdrop"
    backdrop-test-id="command-palette-backdrop"
    :initial-focus="() => inputRef"
    @close="closePalette"
  >
    <div
      class="command-palette-dialog"
      role="dialog"
      aria-modal="true"
      aria-label="全局命令与快速搜索"
      data-testid="command-palette-dialog"
    >
      <div class="command-palette-head">
        <Search :size="17" class="command-palette-search-icon" aria-hidden="true" />
        <input
          ref="inputRef"
          v-model="query"
          type="text"
          class="command-palette-input"
          data-testid="command-palette-input"
          :placeholder="
            isAdmin
              ? '搜索 13 个管理工作台、课程、待回复答疑工单或覆盖体检…'
              : '搜索课程、微课、知识点、错题、笔记、会话或输入番茄专注动作…'
          "
          aria-label="搜索命令与学习内容"
          @keydown="onInputKeydown"
        >
        <span v-if="loadingData || fullTextLoading" class="command-palette-status">{{ fullTextLoading ? '全文检索中' : '索引同步中' }}</span>
        <span
          v-else-if="fullTextEngine && query.trim().length >= 2"
          class="palette-engine-badge"
          data-testid="palette-search-engine"
        >{{ fullTextEngine === 'ELASTICSEARCH' ? 'Elasticsearch' : 'MySQL 兜底' }}</span>
        <button
          type="button"
          class="command-palette-close"
          data-testid="command-palette-close"
          aria-label="关闭快速检索"
          @click="closePalette"
        >
          <X :size="16" />
        </button>
      </div>

      <div class="command-palette-categories" role="tablist" aria-label="快捷检索分类">
        <button
          v-for="tab in categoryTabs"
          :key="tab.key"
          type="button"
          role="tab"
          class="command-palette-cat-pill"
          :class="{ active: activeCategory === tab.key }"
          :aria-selected="activeCategory === tab.key"
          :data-testid="'palette-cat-' + tab.key"
          @click="selectCategory(tab.key)"
        >
          {{ tab.label }}
        </button>
      </div>

      <RealProgressBar
        :visible="indexProgress.visible.value"
        :mode="indexProgress.mode.value"
        :status="indexProgress.status.value"
        :value="indexProgress.displayProgress.value"
        :current-step="indexProgress.completedSteps.value"
        :total-steps="indexProgress.totalSteps.value"
        :label="indexProgress.label.value"
        :detail="indexProgress.detail.value"
        size="thin"
      />

      <div ref="listRef" class="command-palette-list" role="listbox" aria-label="匹配结果">
        <ContentSwapStage
          class="command-palette-list-stage"
          :swap-key="activeCategory"
          :order="categoryOrder"
          variant="slide"
          :clip="false"
        >
        <div v-if="!filteredItems.length" class="command-palette-empty">
          {{
            query.trim()
              ? `未找到匹配 “${query}” 的功能、课程或记录`
              : '当前分类下暂无可直达记录'
          }}
        </div>
        <button
          v-for="(item, idx) in filteredItems"
          :key="item.id"
          type="button"
          role="option"
          :aria-selected="idx === activeIndex"
          :data-palette-index="idx"
          :data-testid="'palette-item-' + item.id"
          class="command-palette-item"
          :class="{ active: idx === activeIndex }"
          @mouseenter="activeIndex = idx"
          @click="item.run()"
        >
          <span class="command-palette-item-icon" aria-hidden="true">
            <Compass v-if="item.kind === 'route'" :size="16" />
            <Sun v-else-if="item.id === 'action:toggle-theme' && isDark" :size="16" />
            <Moon v-else-if="item.id === 'action:toggle-theme'" :size="16" />
            <Pause v-else-if="item.id === 'action:focus-pause'" :size="16" />
            <Play v-else-if="item.id === 'action:focus-25' || item.id === 'action:focus-15' || item.id === 'action:focus-resume'" :size="16" />
            <RotateCcw v-else-if="item.id === 'action:focus-reset'" :size="16" />
            <Wrench v-else-if="item.id === 'action:weak-graph-edges'" :size="16" />
            <Zap v-else-if="item.id === 'action:quick-practice-5'" :size="16" />
            <Sparkles v-else-if="item.kind === 'action'" :size="16" />
            <Network v-else-if="item.kind === 'course'" :size="16" />
            <BookOpenCheck v-else-if="item.kind === 'micro'" :size="16" />
            <BookOpen v-else-if="item.kind === 'knowledge'" :size="16" />
            <AlertCircle v-else-if="item.kind === 'wrong'" :size="16" />
            <FileText v-else-if="item.kind === 'note'" :size="16" />
            <Bookmark v-else-if="item.kind === 'bookmark'" :size="16" />
            <MessageCircleQuestion v-else-if="item.kind === 'ticket'" :size="16" />
            <ShieldAlert v-else-if="item.kind === 'coverage'" :size="16" />
            <MessageSquare v-else :size="16" />
          </span>
          <span class="command-palette-item-body">
            <strong>{{ item.label }}</strong>
            <small v-if="item.segments && item.segments.length">
              <template v-for="(seg, sIdx) in item.segments" :key="sIdx">
                <mark v-if="seg.matched" class="palette-hl">{{ seg.text }}</mark>
                <template v-else>{{ seg.text }}</template>
              </template>
            </small>
            <small v-else>{{ item.hint }}</small>
          </span>
          <span v-if="item.actionTag" class="command-palette-action-tag">{{ item.actionTag }}</span>
          <span class="command-palette-item-group">{{ item.group }}</span>
        </button>
        </ContentSwapStage>
      </div>

      <div class="command-palette-foot">
        <span>↑↓ 选择</span>
        <span>Enter 跳转/即时执行</span>
        <span>点击顶部分类可快速收窄范围</span>
        <span>Esc 关闭</span>
      </div>
    </div>
  </SpringModal>
</template>

<style scoped>
.command-palette-dialog {
  width: min(660px, 100%);
  min-width: 0;
  max-height: min(76vh, 590px);
  display: flex;
  flex-direction: column;
  background: var(--surface);
  color: var(--text);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.command-palette-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-soft);
  transition: box-shadow var(--motion);
}

.command-palette-head:focus-within {
  box-shadow: inset 0 -2px 0 var(--accent);
}

.command-palette-search-icon {
  color: var(--text-subtle);
  flex-shrink: 0;
}

.command-palette-input {
  flex: 1 1 auto;
  min-width: 0;
  padding: 0;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  background: transparent;
  color: var(--text);
  font: inherit;
  font-size: var(--fs-reading);
  outline: none;
}

.command-palette-input:is(:hover, :focus, :focus-visible, :-moz-ui-invalid) {
  border: 0;
  outline: none;
  box-shadow: none;
  background: transparent;
}

.command-palette-input:is(:autofill, :-webkit-autofill, :-webkit-autofill:hover, :-webkit-autofill:focus) {
  -webkit-text-fill-color: var(--text);
  -webkit-box-shadow: 0 0 0 1000px var(--surface) inset;
  box-shadow: 0 0 0 1000px var(--surface) inset;
  caret-color: var(--text);
}

.command-palette-input::placeholder {
  color: var(--text-subtle);
}

.command-palette-status {
  font-size: var(--fs-caption);
  color: var(--text-subtle);
  white-space: nowrap;
}

.palette-engine-badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.palette-hl {
  background: var(--warning-soft);
  color: var(--warning-strong);
  border-radius: var(--radius-xs);
  padding: 0 2px;
}

.command-palette-close {
  width: 30px;
  height: 30px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--text-muted);
  display: grid;
  place-items: center;
  cursor: pointer;
}

.command-palette-close:hover {
  color: var(--text);
  border-color: var(--border-strong);
}

.command-palette-categories {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--border-soft);
  background: var(--surface-soft);
}

.command-palette-cat-pill {
  padding: 4px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), color var(--motion);
}

.command-palette-cat-pill:hover {
  border-color: var(--border-strong);
  color: var(--text);
}

.command-palette-cat-pill.active {
  background: var(--accent-soft);
  border-color: var(--dock-selected-border);
  color: var(--accent-strong);
}

.command-palette-list {
  flex: 1;
  overflow-y: auto;
  overflow-x: clip;
  overscroll-behavior: contain;
  padding: 8px;
  display: flex;
  flex-direction: column;
}

.command-palette-list-stage {
  width: 100%;
  min-width: 0;
}

.command-palette-list-stage :deep(.content-swap-body) {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.command-palette-empty {
  padding: 28px 16px;
  text-align: center;
  color: var(--text-subtle);
  font-size: var(--fs-body);
  overflow-wrap: anywhere;
}

.command-palette-item {
  width: 100%;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text);
  text-align: left;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion);
}

.command-palette-item.active,
.command-palette-item:hover {
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 26%, var(--border-default));
}

.command-palette-item-icon {
  width: 32px;
  height: 32px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--accent-strong);
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.command-palette-item-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.command-palette-item-body strong {
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.command-palette-item-body small {
  font-size: var(--fs-caption);
  color: var(--text-subtle);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.command-palette-action-tag {
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid var(--dock-selected-border);
  border-radius: var(--radius-pill);
  padding: 2px 8px;
  white-space: nowrap;
  flex-shrink: 0;
}

.command-palette-item-group {
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  padding: 3px 8px;
  white-space: nowrap;
  flex-shrink: 0;
}

.command-palette-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  padding: 8px 16px;
  border-top: 1px solid var(--border-soft);
  background: var(--surface-soft);
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

@media (max-width: 620px) {
  .command-palette-head,
  .command-palette-categories,
  .command-palette-foot {
    padding: 10px var(--card-padding);
  }
}

@media (prefers-reduced-motion: reduce) {
  .command-palette-head,
  .command-palette-cat-pill,
  .command-palette-item {
    transition: none;
  }
}
</style>
