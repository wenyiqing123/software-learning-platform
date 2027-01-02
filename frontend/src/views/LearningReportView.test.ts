import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import LearningReportView from './LearningReportView.vue'
import { resetCheckinState } from '../composables/useCheckinState'

const learning = vi.hoisted(() => ({
  learningReport: vi.fn(),
  learningPortfolio: vi.fn(),
  exportLearningReport: vi.fn(),
  checkinSummary: vi.fn(),
  checkinToday: vi.fn(),
}))
const http = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('../api/client', () => ({ learningApi: learning, api: http, apiError: vi.fn(() => '加载失败') }))

async function mountPage(initialPath = '/learning-report') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/learning-report', component: LearningReportView },
      { path: '/tutor', component: { template: '<div>助教页</div>' } },
      { path: '/wrong-book', component: { template: '<div>错题本</div>' } },
      { path: '/study-plan', component: { template: '<div>学习计划</div>' } },
    ],
  })
  await router.push(initialPath)
  await router.isReady()
  return { wrapper: mount(LearningReportView, { global: { plugins: [router] } }), router }
}

beforeEach(() => {
  vi.resetAllMocks()
  resetCheckinState()
  localStorage.setItem('slp-access-token', 'test-token')
  localStorage.setItem('slp-user-role', 'STUDENT')
  http.get.mockResolvedValue({ data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] })
  learning.checkinSummary.mockResolvedValue({
    today: '2026-12-31',
    month: '2026-12',
    checkedInToday: true,
    qualifiedToday: true,
    qualifiedReason: 'READING',
    todayPointsEarned: 15,
    totalPoints: 45,
    totalCheckinDays: 5,
    totalQualifiedDays: 2,
    currentStreak: 3,
    longestStreak: 4,
    streakAtRisk: false,
    dailyTip: '连续学习是最稳固的进步方式。',
    days: [
      { date: '2026-12-30', source: 'MANUAL', studyQualified: false, pointsEarned: 5 },
      { date: '2026-12-31', source: 'AUTO_STUDY', studyQualified: true, qualifiedReason: 'READING', pointsEarned: 15 },
    ],
    weekDays: [],
    badges: [
      { code: 'FIRST_CHECKIN', name: '初次打卡', description: '完成首次签到', unlocked: true, progressCurrent: 1, progressTarget: 1 },
      { code: 'STREAK_3', name: '三日坚持', description: '连续签到 3 天', unlocked: true, progressCurrent: 3, progressTarget: 3 },
      { code: 'STREAK_7', name: '七日星光', description: '连续签到 7 天', unlocked: false, progressCurrent: 3, progressTarget: 7 },
    ],
    nextBadge: { code: 'STREAK_7', name: '七日星光', progressCurrent: 3, progressTarget: 7 },
  })
  learning.checkinToday.mockResolvedValue({ alreadyCheckedIn: true, pointsAwarded: 0, newlyUnlockedBadges: [], summary: null })
  learning.learningReport.mockResolvedValue({ from: '2026-11-13', to: '2026-11-19', days: 7, courseName: '软件工程', reading: { totalSections: 8, completedSections: 3, completedInPeriod: 1 }, practice: { attempts: 4, correct: 3, accuracy: 75 }, reviews: { reviews: 2, correct: 1, accuracy: 50 }, plans: { totalTasks: 3, completedTasks: 2, plannedMinutes: 45, completedMinutes: 30 }, dailyActivity: [{ date: '2026-11-18', attempts: 2, correct: 1, readingCompleted: 1 }], chapters: [{ chapterId: 1, chapterName: '需求分析', totalSections: 4, completedSections: 2, completedInPeriod: 1 }], knowledge: [{ pointId: 1, pointName: '需求分析', mastery: 75, attempts: 4, correct: 3, dueReviewCount: 1 }] })
  learning.learningPortfolio.mockResolvedValue({
    from: '2026-11-13',
    to: '2026-11-19',
    days: 7,
    courseName: '软件工程',
    generatedAt: '2026-11-19T12:00:00',
    reading: { totalSections: 8, completedSections: 3, completedInPeriod: 1 },
    practice: { attempts: 4, correct: 3, accuracy: 75 },
    reviews: { reviews: 2, correct: 1, accuracy: 50 },
    plans: { totalTasks: 3, completedTasks: 2, plannedMinutes: 45, completedMinutes: 30 },
    diagnosis: {
      cycleId: 5,
      courseId: 1,
      courseName: '软件工程',
      profileType: 'FOUNDATION_WEAK',
      profileLabel: '基础知识薄弱型',
      status: 'ACTIVE',
      thresholdPercent: 60,
      resolvedWeakCount: 1,
      overview: '需先补强前置概念。',
      encouragement: '建议对照知识图谱完成二次复述。',
      evidenceHighlights: ['需求分析保持回落'],
    },
    retentionWarnings: [
      { pointId: 1, pointName: '需求分析', currentMastery: 75, peakMastery: 80, effectiveMastery: 42, daysSinceLastPractice: 15, reviewUrgency: 'DUE', attempts: 4, correct: 3, dueReviewCount: 1 },
    ],
    wrongQuestions: [
      { wrongId: 11, questionId: 21, courseId: 1, courseName: '软件工程', pointId: 1, pointName: '需求分析', questionType: 'SINGLE', stem: '加工如何命名？', wrongCount: 2, status: 'UNMASTERED', errorType: '概念混淆', rootCause: '误将名词短语当作加工命名规范', conceptContrast: '加工应使用动宾短语', relatedTriples: ['加工 → 命名规则 → 动宾短语'] },
    ],
    feynmanRecords: [
      { recordId: 31, pointId: 1, pointName: '需求分析', courseId: 1, courseName: '软件工程', coveredCount: 3, missingCount: 1, misconceptionCount: 0, comprehensionScore: 75, guidanceHint: '遗漏 1 项关联关键概念，建议补充。' },
    ],
    notes: [
      { noteId: 41, title: '需求要点', content: '区分功能与非功能需求', tags: ['考点'], courseId: 1, courseName: '软件工程', targetName: '需求分析' },
    ],
    bookmarks: [
      { targetType: 'SECTION', targetId: 51, title: '数据流图精讲', courseId: 1, courseName: '软件工程', pointName: '需求分析', graphEntity: '数据流图' },
    ],
  })
})

describe('learning report page', () => {
  it('shows traceable learning metrics and reloads the selected period', async () => {
    const { wrapper } = await mountPage()
    await flushPromises()
    expect(learning.learningReport).toHaveBeenCalledWith(7, undefined)
    expect(wrapper.text()).toContain('3 / 8')
    expect(wrapper.text()).toContain('75%')
    expect(wrapper.text()).toContain('需求分析')
    await wrapper.get('[data-testid="report-days"]').setValue('14')
    await flushPromises()
    expect(learning.learningReport).toHaveBeenLastCalledWith(14, undefined)
    expect(wrapper.find('[data-testid="learning-analytics-charts"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="analytics-heatmap-chart"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('switches to review handout mode, toggles sections live, and triggers utf-8 markdown download', async () => {
    const createObjectUrl = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:handout-test')
    const revokeObjectUrl = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    const { wrapper } = await mountPage()
    await flushPromises()
    expect(learning.learningPortfolio).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="report-mode-handout"]').trigger('click')
    await flushPromises()
    expect(learning.learningPortfolio).toHaveBeenCalledWith(7, undefined)
    expect(wrapper.find('[data-testid="study-portfolio-handout"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('基础知识薄弱型')
    expect(wrapper.text()).toContain('加工 → 命名规则 → 动宾短语')

    // 取消勾选错题归因板块后预览区实时隐藏
    await wrapper.get('[data-testid="handout-toggle-wrongQuestions"]').setValue(false)
    expect(wrapper.find('[data-testid="handout-section-wrongQuestions"]').exists()).toBe(false)

    // 触发导出 Markdown
    await wrapper.get('[data-testid="handout-export-md"]').trigger('click')
    expect(createObjectUrl).toHaveBeenCalledTimes(1)
    expect(clickSpy).toHaveBeenCalledTimes(1)
    expect(revokeObjectUrl).toHaveBeenCalledWith('blob:handout-test')

    createObjectUrl.mockRestore()
    revokeObjectUrl.mockRestore()
    clickSpy.mockRestore()
    wrapper.unmount()
  })

  it('supports opening directly with ?mode=handout and displays honest empty placeholders when student has no records', async () => {
    learning.learningPortfolio.mockResolvedValueOnce({
      from: '2026-11-13',
      to: '2026-11-19',
      days: 7,
      courseName: '全部启用课程',
      generatedAt: '2026-11-19T12:00:00',
      reading: { totalSections: 0, completedSections: 0, completedInPeriod: 0 },
      practice: { attempts: 0, correct: 0, accuracy: 0 },
      reviews: { reviews: 0, correct: 0, accuracy: 0 },
      plans: { totalTasks: 0, completedTasks: 0, plannedMinutes: 0, completedMinutes: 0 },
      diagnosis: null,
      retentionWarnings: [],
      wrongQuestions: [],
      feynmanRecords: [],
      notes: [],
      bookmarks: [],
    })
    const { wrapper } = await mountPage('/learning-report?mode=handout')
    await flushPromises()
    expect(learning.learningPortfolio).toHaveBeenCalledTimes(1)
    expect(learning.checkinSummary).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="report-checkin-section"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="handout-section-wrongQuestions"]').text()).toContain('暂无记录')
    expect(wrapper.find('[data-testid="handout-section-feynman"]').text()).toContain('暂无记录')
    wrapper.unmount()
  })

  it('paginates bottom knowledge mastery rows at 10 items per page and removes English eyebrow clutter', async () => {
    const fourteenPoints = Array.from({ length: 14 }, (_, idx) => ({
      pointId: idx + 1,
      pointName: `报告知识点-${String(idx + 1).padStart(2, '0')}`,
      mastery: 70,
      attempts: 4,
      correct: 3,
      dueReviewCount: 0,
    }))
    learning.learningReport.mockResolvedValueOnce({
      from: '2026-11-13',
      to: '2026-11-19',
      days: 7,
      courseName: '全部课程',
      reading: { totalSections: 36, completedSections: 12, completedInPeriod: 4 },
      practice: { attempts: 20, correct: 15, accuracy: 75 },
      reviews: { reviews: 4, correct: 3, accuracy: 75 },
      plans: { totalTasks: 4, completedTasks: 3, plannedMinutes: 60, completedMinutes: 45 },
      dailyActivity: [],
      chapters: [],
      knowledge: fourteenPoints,
    })

    const { wrapper } = await mountPage()
    await flushPromises()

    expect(wrapper.text()).not.toContain('BY KNOWLEDGE POINT')
    expect(wrapper.findAll('.knowledge-report-list article')).toHaveLength(10)
    const knowledgeHeader = wrapper.get('.knowledge-panel-head')
    expect(knowledgeHeader.find('[data-testid="report-knowledge-pagination"]').exists()).toBe(true)
    expect(knowledgeHeader.get('[data-testid="report-knowledge-pagination"]').text()).toContain('第 1 / 2 页')
    expect(wrapper.get('.knowledge-list-host').classes()).not.toContain('is-scrollable')

    await wrapper.get('[data-testid="report-knowledge-next"]').trigger('click')
    expect(wrapper.findAll('.knowledge-report-list article')).toHaveLength(4)
    expect(wrapper.text()).toContain('报告知识点-14')

    // 切换为 20 条/页：开启限高滚动容器，且顶部翻页控件保持可见以便随时切回 10 条/页
    await wrapper.get('[data-testid="report-knowledge-page-size"]').setValue('20')
    await flushPromises()
    const scrollHost = wrapper.get('.knowledge-list-host')
    expect(scrollHost.classes()).toContain('is-scrollable')
    expect(scrollHost.attributes('role')).toBe('region')
    expect(scrollHost.attributes('tabindex')).toBe('0')
    expect(wrapper.findAll('.knowledge-report-list article')).toHaveLength(14)
    expect(wrapper.find('[data-testid="report-knowledge-pagination"]').exists()).toBe(true)

    await wrapper.get('[data-testid="report-knowledge-page-size"]').setValue('10')
    await flushPromises()
    expect(wrapper.get('.knowledge-list-host').classes()).not.toContain('is-scrollable')
    expect(wrapper.findAll('.knowledge-report-list article')).toHaveLength(10)
    wrapper.unmount()
  })

  it('displays study streak rhythm strip and triggers window.print for PDF export in analytics mode', async () => {
    const printSpy = vi.spyOn(window, 'print').mockImplementation(() => {})
    const { wrapper } = await mountPage()
    await flushPromises()

    expect(wrapper.find('[data-testid="report-streak-strip"]').exists()).toBe(true)
    await wrapper.get('[data-testid="report-goal-toggle"]').trigger('click')
    await wrapper.get('[data-testid="report-goal-days"]').setValue('6')
    await wrapper.get('[data-testid="report-exam-label"]').setValue('软工期末')
    const future = new Date(Date.now() + 5 * 86_400_000).toISOString().slice(0, 10)
    await wrapper.get('[data-testid="report-exam-date"]').setValue(future)
    await wrapper.get('[data-testid="report-goal-panel"]').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-testid="report-streak-strip"]').text()).toContain('/ 6')
    expect(wrapper.get('[data-testid="report-exam-countdown"]').text()).toContain('距软工期末')

    await wrapper.get('[data-testid="report-print-pdf"]').trigger('click')
    expect(printSpy).toHaveBeenCalledTimes(1)

    printSpy.mockRestore()
    wrapper.unmount()
  })

  it('renders FOMM SRL process profile with 6-stage pills, Markov transitions, offloading loop highlight, and action jump', async () => {
    learning.learningReport.mockResolvedValueOnce({
      from: '2026-11-13',
      to: '2026-11-19',
      days: 7,
      courseName: '软件工程',
      reading: { totalSections: 8, completedSections: 3, completedInPeriod: 1 },
      practice: { attempts: 8, correct: 5, accuracy: 62.5 },
      reviews: { reviews: 1, correct: 1, accuracy: 100 },
      plans: { totalTasks: 2, completedTasks: 1, plannedMinutes: 30, completedMinutes: 15 },
      dailyActivity: [],
      chapters: [],
      knowledge: [],
      srlProcess: {
        totalActions: 18,
        episodeCount: 9,
        patternCode: 'METACOGNITIVE_LAZINESS_RISK',
        patternLabel: '存在元认知卸载倾向',
        aiOffloadingLoopRatio: 0.5,
        deepRegulationRatio: 0.125,
        diagnosisSummary: '近期在助教问答与做题之间高频往返，建议补充章节精读或费曼复述自检。',
        recommendedActionLabel: '前往费曼复述自检',
        recommendedRoute: '/tutor?activity=feynman',
        stageCounts: [
          { stageCode: 'PLANNING', stageLabel: '规划定标', shortCode: 'MC.P', count: 1, sharePercent: 5.6 },
          { stageCode: 'READING', stageLabel: '教材研读', shortCode: 'LC.FR', count: 2, sharePercent: 11.1 },
          { stageCode: 'AI_SCAFFOLD', stageLabel: '助教互动', shortCode: 'AI.S', count: 7, sharePercent: 38.9 },
          { stageCode: 'MONITORING', stageLabel: '练习监控', shortCode: 'MC.M', count: 6, sharePercent: 33.3 },
          { stageCode: 'EVALUATION', stageLabel: '消错评估', shortCode: 'MC.E', count: 1, sharePercent: 5.6 },
          { stageCode: 'ELABORATION', stageLabel: '精加工', shortCode: 'HC.EO', count: 1, sharePercent: 5.5 },
        ],
        topTransitions: [
          {
            fromCode: 'AI_SCAFFOLD',
            fromLabel: '助教互动',
            toCode: 'MONITORING',
            toLabel: '练习监控',
            count: 3,
            probability: 0.6,
            isOffloadingLoop: true,
          },
          {
            fromCode: 'READING',
            fromLabel: '教材研读',
            toCode: 'MONITORING',
            toLabel: '练习监控',
            count: 1,
            probability: 0.5,
            isOffloadingLoop: false,
          },
        ],
      },
    })

    const { wrapper, router } = await mountPage()
    await flushPromises()

    const srlPanel = wrapper.get('[data-testid="report-srl-process-panel"]')
    expect(srlPanel.text()).toContain('存在元认知卸载倾向')
    expect(srlPanel.text()).toContain('规划定标')
    expect(srlPanel.text()).toContain('MC.P')
    expect(srlPanel.text()).toContain('教材研读')
    expect(srlPanel.text()).toContain('LC.FR')
    expect(srlPanel.text()).toContain('助教互动')
    expect(srlPanel.text()).toContain('AI.S')
    expect(srlPanel.text()).toContain('练习监控')
    expect(srlPanel.text()).toContain('MC.M')
    expect(srlPanel.text()).toContain('消错评估')
    expect(srlPanel.text()).toContain('MC.E')
    expect(srlPanel.text()).toContain('精加工')
    expect(srlPanel.text()).toContain('HC.EO')
    expect(srlPanel.text()).toContain('助教互动 → 练习监控')
    expect(srlPanel.text()).toContain('60.0%')
    expect(srlPanel.find('[data-testid="srl-offloading-edge"]').exists()).toBe(true)

    await srlPanel.get('[data-testid="srl-recommended-action-btn"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/tutor?activity=feynman')
    wrapper.unmount()
  })

  it('preserves existing report-streak-strip, isolates month browsing from global state, and renders calendar grid with points aria-label', async () => {
    const { useCheckinState } = await import('../composables/useCheckinState')
    const { wrapper } = await mountPage()
    await flushPromises()

    expect(wrapper.find('[data-testid="report-streak-strip"]').exists()).toBe(true)
    const section = wrapper.get('[data-testid="report-checkin-section"]')
    expect(section.text()).toContain('月度签到日历与学习徽章')
    expect(section.text()).toContain('连续签到 3 天')
    expect(section.text()).toContain('最长 4 天')
    expect(section.text()).toContain('累计 45 积分')
    expect(section.text()).toContain('金星日 2 天')
    expect(section.find('[role="grid"]').exists()).toBe(true)
    expect(section.findAll('[role="columnheader"]')).toHaveLength(7)
    const rows = section.findAll('[role="row"]')
    // 固定 1 行表头 + 6 行周网格（共 42 格），防止切月时星期行数变化引发页面跳动
    expect(rows).toHaveLength(7)
    for (const row of rows.slice(1)) {
      expect(row.findAll('[role="gridcell"]')).toHaveLength(7)
    }
    expect(section.get('[data-date="2026-12-30"]').attributes('aria-label')).toContain('+5 分')
    expect(section.get('[data-date="2026-12-31"]').attributes('aria-label')).toContain('+15 分')
    expect(section.find('[data-testid="checkin-badge-grid"]').exists()).toBe(true)
    expect(section.text()).toContain('七日星光')

    // 切换上一月仅拉取历史月局部展示，不污染全局当月单例状态
    learning.checkinSummary.mockResolvedValueOnce({
      today: '2026-12-31',
      month: '2026-11',
      checkedInToday: false,
      qualifiedToday: false,
      qualifiedReason: null,
      todayPointsEarned: 0,
      totalPoints: 20,
      totalCheckinDays: 2,
      totalQualifiedDays: 1,
      currentStreak: 0,
      longestStreak: 2,
      streakAtRisk: false,
      dailyTip: '历史月提示',
      days: [],
      weekDays: [],
      badges: [],
      nextBadge: null,
    })
    expect(section.find('.report-calendar-viewport').exists()).toBe(true)
    expect(section.find('.report-month-label-viewport').exists()).toBe(true)
    await section.get('[data-testid="report-checkin-prev-month"]').trigger('click')
    await flushPromises()
    expect(learning.checkinSummary).toHaveBeenLastCalledWith('2026-11')
    expect(section.get('.report-calendar-box').attributes('data-slide-direction')).toBe('prev')
    expect(section.text()).toContain('2026年11月')
    const novRows = section.findAll('[role="row"]')
    expect(novRows).toHaveLength(7)
    for (const row of novRows.slice(1)) {
      expect(row.findAll('[role="gridcell"]')).toHaveLength(7)
    }
    await section.get('[data-testid="report-checkin-next-month"]').trigger('click')
    await flushPromises()
    expect(section.get('.report-calendar-box').attributes('data-slide-direction')).toBe('next')
    expect(section.text()).toContain('2026年12月')
    expect(useCheckinState().summary.value?.month).toBe('2026-12')
    wrapper.unmount()
  })

  it('still renders checkin calendar and badge wall in analytics mode when learningReport fails', async () => {
    learning.learningReport.mockRejectedValueOnce(new Error('report offline'))
    const { wrapper } = await mountPage()
    await flushPromises()

    const section = wrapper.get('[data-testid="report-checkin-section"]')
    expect(section.text()).toContain('月度签到日历与学习徽章')
    expect(section.find('[data-testid="checkin-badge-grid"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('paginates daily activity (7/page) and chapters (5/page), supports chapter status filtering, and expands fully on print', async () => {
    const tenDays = Array.from({ length: 10 }, (_, idx) => ({
      date: `2026-12-${String(22 + idx).padStart(2, '0')}`,
      attempts: idx + 1,
      correct: idx % 2,
      readingCompleted: idx < 5 ? 1 : 0,
    }))
    const eightChapters = [
      { chapterId: 1, chapterName: '已完成章节一', totalSections: 2, completedSections: 2, completedInPeriod: 1 },
      { chapterId: 2, chapterName: '已完成章节二', totalSections: 3, completedSections: 3, completedInPeriod: 2 },
      { chapterId: 3, chapterName: '进行中章节一', totalSections: 4, completedSections: 2, completedInPeriod: 1 },
      { chapterId: 4, chapterName: '进行中章节二', totalSections: 4, completedSections: 1, completedInPeriod: 1 },
      { chapterId: 5, chapterName: '未开始章节一', totalSections: 2, completedSections: 0, completedInPeriod: 0 },
      { chapterId: 6, chapterName: '未开始章节二', totalSections: 2, completedSections: 0, completedInPeriod: 0 },
      { chapterId: 7, chapterName: '未开始章节三', totalSections: 2, completedSections: 0, completedInPeriod: 0 },
      { chapterId: 8, chapterName: '未开始章节四', totalSections: 2, completedSections: 0, completedInPeriod: 0 },
    ]
    learning.learningReport.mockResolvedValueOnce({
      from: '2026-12-22',
      to: '2026-12-31',
      days: 14,
      courseName: '全部课程',
      reading: { totalSections: 21, completedSections: 8, completedInPeriod: 5 },
      practice: { attempts: 55, correct: 5, accuracy: 9.1 },
      reviews: { reviews: 0, correct: 0, accuracy: 0 },
      plans: { totalTasks: 0, completedTasks: 0, plannedMinutes: 0, completedMinutes: 0 },
      dailyActivity: tenDays,
      chapters: eightChapters,
      knowledge: [],
    })

    const { wrapper } = await mountPage()
    await flushPromises()

    // 每日学习活动：默认 7 行 + 汇总 + 翻页
    expect(wrapper.findAll('.report-activity tbody tr')).toHaveLength(7)
    expect(wrapper.get('[data-testid="report-activity-summary"]').text()).toContain('答题 55 · 答对 5 · 读完 5 节')
    expect(wrapper.get('[data-testid="report-activity-pagination"]').text()).toContain('1 / 2')
    await wrapper.get('[data-testid="report-activity-next"]').trigger('click')
    expect(wrapper.findAll('.report-activity tbody tr')).toHaveLength(3)

    // 章节阅读进度：默认 5 条 + 翻页
    expect(wrapper.findAll('.chapter-list article')).toHaveLength(5)
    expect(wrapper.get('[data-testid="report-chapter-pagination"]').text()).toContain('1 / 2')
    await wrapper.get('[data-testid="report-chapter-next"]').trigger('click')
    const chapterPage2 = wrapper.findAll('.chapter-list article')
    expect(chapterPage2).toHaveLength(3)
    expect(chapterPage2[0].text()).toContain('0 / 2')
    expect(chapterPage2[0].text()).toContain('本期完成 0 节')

    // 状态筛选：已完成 2 章，切回全部恢复 5 条分页
    await wrapper.get('[data-testid="report-chapter-filter-completed"]').trigger('click')
    expect(wrapper.findAll('.chapter-list article')).toHaveLength(2)
    expect(wrapper.find('[data-testid="report-chapter-pagination"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('已完成章节一')
    expect(wrapper.text()).not.toContain('未开始章节一')
    await wrapper.get('[data-testid="report-chapter-filter-all"]').trigger('click')
    expect(wrapper.findAll('.chapter-list article')).toHaveLength(5)

    // 打印展开：beforeprint 展开全量，afterprint 恢复分页
    window.dispatchEvent(new Event('beforeprint'))
    await flushPromises()
    expect(wrapper.findAll('.report-activity tbody tr')).toHaveLength(10)
    expect(wrapper.findAll('.chapter-list article')).toHaveLength(8)

    window.dispatchEvent(new Event('afterprint'))
    await flushPromises()
    // 每日活动保留打印前的第 2 页（3 行），章节筛选切回全部后处于第 1 页（5 条）
    expect(wrapper.findAll('.report-activity tbody tr')).toHaveLength(3)
    expect(wrapper.findAll('.chapter-list article')).toHaveLength(5)
    wrapper.unmount()
  })

  it('renders fixed-height scrollable regions for handout sections 2, 3, and 5 without truncating items', async () => {
    learning.learningPortfolio.mockResolvedValueOnce({
      from: '2026-12-01',
      to: '2026-12-31',
      days: 30,
      courseName: '全部启用课程',
      generatedAt: '2026-12-31T12:00:00',
      reading: { totalSections: 20, completedSections: 10, completedInPeriod: 5 },
      practice: { attempts: 30, correct: 20, accuracy: 66.7 },
      reviews: { reviews: 10, correct: 8, accuracy: 80 },
      plans: { totalTasks: 6, completedTasks: 4, plannedMinutes: 90, completedMinutes: 60 },
      diagnosis: null,
      retentionWarnings: Array.from({ length: 8 }, (_, idx) => ({
        pointId: idx + 1,
        pointName: `预警知识点-${idx + 1}`,
        currentMastery: 60,
        peakMastery: 80,
        effectiveMastery: 45,
        daysSinceLastPractice: 10 + idx,
        reviewUrgency: idx % 2 === 0 ? 'DUE' : 'FADING',
        attempts: 4,
        correct: 2,
        dueReviewCount: 1,
      })),
      wrongQuestions: Array.from({ length: 5 }, (_, idx) => ({
        wrongId: idx + 1,
        questionId: idx + 101,
        courseId: 1,
        courseName: '软件工程',
        pointId: idx + 1,
        pointName: `知识点-${idx + 1}`,
        questionType: 'SINGLE',
        stem: `错题题干-${idx + 1}`,
        wrongCount: 2,
        status: 'UNMASTERED',
        errorType: '概念混淆',
        rootCause: `根因-${idx + 1}`,
        conceptContrast: `辨析-${idx + 1}`,
        relatedTriples: [],
      })),
      feynmanRecords: [],
      notes: Array.from({ length: 6 }, (_, idx) => ({
        noteId: idx + 1,
        title: `笔记-${idx + 1}`,
        content: idx === 0
          ? '**题干摘要**：软件测试核心目标与 `边界值` 分析。'
          : `笔记内容-${idx + 1}`,
        tags: ['重点'],
        courseId: 1,
        courseName: '软件工程',
        targetName: `章节-${idx + 1}`,
      })),
      bookmarks: Array.from({ length: 4 }, (_, idx) => ({
        targetType: 'SECTION',
        targetId: idx + 1,
        title: `收藏小节-${idx + 1}`,
        courseId: 1,
        courseName: '软件工程',
        pointName: `知识点-${idx + 1}`,
        graphEntity: `实体-${idx + 1}`,
      })),
    })

    const { wrapper } = await mountPage('/learning-report?mode=handout')
    await flushPromises()

    const retentionScroll = wrapper.get('[data-testid="handout-retention-scroll"]')
    expect(retentionScroll.classes()).toContain('handout-hidden-scroll')
    expect(retentionScroll.attributes('role')).toBe('region')
    expect(retentionScroll.attributes('tabindex')).toBe('0')
    expect(retentionScroll.findAll('tbody tr')).toHaveLength(8)
    expect(wrapper.get('[data-testid="handout-section-retention"]').text()).toContain('共 8 项')

    // 方案 B：优先级筛选（急需复习 4 项）
    await wrapper.get('[data-testid="handout-retention-filter-DUE"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="handout-retention-scroll"]').findAll('tbody tr')).toHaveLength(4)
    await wrapper.get('[data-testid="handout-retention-filter-all"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="handout-retention-scroll"]').findAll('tbody tr')).toHaveLength(8)

    // 方案 C：错题本采用 5 槽位横向连续轮播弹簧轨道 + 3D 翻转自测卡，支持翻面、滚动边界保护、物理滑移切卡与防泄密
    // 以真实当前时间戳为起点向后推进，避免小于 Vue 事件监听挂载时间戳导致 click 被忽略
    let fakeNow = Date.now()
    const dateNowSpy = vi.spyOn(Date, 'now').mockImplementation(() => fakeNow)
    let rafQueue: FrameRequestCallback[] = []
    let nowMs = 0
    vi.stubGlobal('performance', { ...performance, now: () => nowMs })
    vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
      rafQueue.push(cb)
      return rafQueue.length
    })
    vi.stubGlobal('cancelAnimationFrame', vi.fn())
    const flushWrongSpring = (maxSteps = 120) => {
      for (let i = 0; i < maxSteps && rafQueue.length > 0; i++) {
        nowMs += 16
        const batch = rafQueue.splice(0, rafQueue.length)
        for (const cb of batch) cb(nowMs)
      }
    }

    const wrongDeck = wrapper.get('[data-testid="handout-wrong-deck"]')
    expect(wrongDeck.find('[data-testid="wrong-flip-card"]').exists()).toBe(true)
    expect(wrongDeck.get('[data-testid="wrong-deck-counter"]').text()).toBe('1 / 5')
    expect(wrongDeck.get('[data-testid="wrong-flip-card"]').attributes('aria-pressed')).toBe('false')
    expect(wrongDeck.text()).toContain('滚轮 / 点击邻卡 / 方向键切卡')

    // 点击翻面查看核心归因与概念辨析
    await wrongDeck.get('[data-testid="wrong-flip-card"]').trigger('click')
    await flushPromises()
    expect(wrongDeck.get('[data-testid="wrong-flip-card"]').attributes('aria-pressed')).toBe('true')
    expect(wrongDeck.get('[data-testid="wrong-flip-back"]').text()).toContain('核心根因')

    // 背面内部可滚动正文未到边界时，向下滚轮留给正文滚动，不拦截也不切卡
    const wrongBackScroll = wrongDeck.get('[data-testid="wrong-flip-back"] .handout-wrong-scroll').element as HTMLElement
    // JSDOM 不加载 SFC scoped CSS，显式设置 overflow-y 模拟真实浏览器计算样式
    wrongBackScroll.style.overflowY = 'auto'
    Object.defineProperty(wrongBackScroll, 'scrollHeight', { value: 280, configurable: true })
    Object.defineProperty(wrongBackScroll, 'clientHeight', { value: 120, configurable: true })
    wrongBackScroll.scrollTop = 0
    const innerWheel = new WheelEvent('wheel', { deltaY: 120, bubbles: true, cancelable: true })
    const innerPrevent = vi.spyOn(innerWheel, 'preventDefault')
    wrongBackScroll.dispatchEvent(innerWheel)
    await flushPromises()
    expect(innerPrevent).not.toHaveBeenCalled()
    expect(wrongDeck.get('[data-testid="wrong-deck-counter"]').text()).toBe('1 / 5')

    // 标记已记住后启动连续弹簧滑移：校验中间态旧主卡向左滑、右邻卡向中央滑（非原地换字）
    await wrongDeck.get('[data-testid="wrong-mark-known"]').trigger('click')
    expect(rafQueue.length).toBeGreaterThan(0)
    for (let i = 0; i < 4; i++) {
      nowMs += 16
      const batch = rafQueue.splice(0, rafQueue.length)
      for (const cb of batch) cb(nowMs)
    }
    await flushPromises()
    const card0Transform = (wrongDeck.get('.handout-wrong-slot[data-index="0"]').element as HTMLElement).style.transform
    const card1Transform = (wrongDeck.get('.handout-wrong-slot[data-index="1"]').element as HTMLElement).style.transform
    const matchX = (t: string) => parseFloat(t.match(/translate3d\((-?[\d.]+)px/)?.[1] ?? '0')
    expect(matchX(card0Transform)).toBeLessThan(0)
    expect(matchX(card1Transform)).toBeGreaterThan(0)
    expect(matchX(card1Transform)).toBeLessThan(344)

    flushWrongSpring()
    await flushPromises()
    expect(wrongDeck.get('[data-testid="wrong-deck-counter"]').text()).toBe('2 / 5')
    expect(wrongDeck.get('[data-testid="wrong-flip-card"]').attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('[data-testid="wrong-known-count"]').text()).toContain('1 / 5')

    // 在舞台（连续轮播轨道）上触发滚轮向下切至第 3 题，并验证冷却窗后可继续滚动回第 2 题
    const shelfStage = wrongDeck.get('.handout-wrong-carousel').element
    expect(wrongDeck.findAll('.handout-wrong-slot')).toHaveLength(5)
    expect(wrongDeck.get('[data-testid="wrong-peek-next"]').attributes('data-index')).toBe('2')
    const nextWheel = new WheelEvent('wheel', { deltaY: 120, bubbles: true, cancelable: true })
    const nextPrevent = vi.spyOn(nextWheel, 'preventDefault')
    shelfStage.dispatchEvent(nextWheel)
    flushWrongSpring()
    await flushPromises()
    expect(nextPrevent).toHaveBeenCalledTimes(1)
    expect(wrongDeck.get('[data-testid="wrong-deck-counter"]').text()).toBe('3 / 5')
    expect(wrongDeck.get('[data-testid="wrong-peek-prev"]').attributes('data-index')).toBe('1')
    expect(wrongDeck.get('[data-testid="wrong-peek-next"]').attributes('data-index')).toBe('3')

    fakeNow += 320
    const prevWheel = new WheelEvent('wheel', { deltaY: -120, bubbles: true, cancelable: true })
    shelfStage.dispatchEvent(prevWheel)
    flushWrongSpring()
    await flushPromises()
    expect(wrongDeck.get('[data-testid="wrong-deck-counter"]').text()).toBe('2 / 5')
    dateNowSpy.mockRestore()
    vi.unstubAllGlobals()

    expect(wrapper.get('[data-testid="handout-section-wrongQuestions"]').text()).toContain('共 5 题')

    // 方案 D：学习笔记主从双栏阅读器 + 活页书签索引分页（3 条/叠）+ Markdown 渲染 + 重点收藏标签排
    const notesReader = wrapper.get('[data-testid="handout-notes-reader"]')
    expect(notesReader.findAll('.handout-note-toc-item')).toHaveLength(3)
    expect(notesReader.get('[data-testid="handout-note-toc-range"]').text()).toBe('01–03 / 06')
    expect(notesReader.findAll('.handout-spine-tab')).toHaveLength(2)
    expect(notesReader.get('[data-testid="handout-note-counter"]').text()).toBe('1 / 6')
    const firstNoteMd = notesReader.find('[data-testid="handout-note-markdown"]')
    expect(firstNoteMd.find('strong').text()).toBe('题干摘要')
    expect(firstNoteMd.find('code').text()).toBe('边界值')
    expect(firstNoteMd.text()).not.toContain('**')
    // 手动翻至第 2 叠目录：左侧切为 04–06，同时第 1 个书签签片保留“当前阅读所在页”标记且不中断右侧正文
    await notesReader.get('[data-testid="handout-note-toc-tab-1"]').trigger('click')
    await flushPromises()
    expect(notesReader.get('[data-testid="handout-note-toc-range"]').text()).toBe('04–06 / 06')
    expect(notesReader.get('[data-testid="handout-note-toc-tab-0"]').classes()).toContain('has-active-note')
    expect(notesReader.get('[data-testid="handout-note-counter"]').text()).toBe('1 / 6')
    // 回到第 1 叠并选择第 3 条，再点右侧“下一条”跨页时左侧自动联动翻至第 2 叠
    await notesReader.get('[data-testid="handout-note-toc-prev"]').trigger('click')
    await flushPromises()
    await notesReader.get('[data-testid="handout-note-toc-2"]').trigger('click')
    await flushPromises()
    expect(notesReader.get('[data-testid="handout-note-counter"]').text()).toBe('3 / 6')
    expect(notesReader.get('[data-testid="handout-note-head-content"]').text()).toContain('笔记-3')
    expect(notesReader.get('[data-testid="handout-note-reader-pane"]').text()).toContain('笔记-3')
    await notesReader.get('[data-testid="handout-note-next"]').trigger('click')
    await flushPromises()
    expect(notesReader.get('[data-testid="handout-note-counter"]').text()).toBe('4 / 6')
    expect(notesReader.get('[data-testid="handout-note-head-content"]').text()).toContain('笔记-4')
    expect(notesReader.get('[data-testid="handout-note-toc-range"]').text()).toBe('04–06 / 06')
    expect(notesReader.get('[data-testid="handout-note-toc-3"]').classes()).toContain('active')
    expect(wrapper.get('[data-testid="handout-bookmarks-strip"]').findAll('li')).toHaveLength(4)
    expect(wrapper.get('[data-testid="handout-section-notes"]').text()).toContain('笔记 6 · 收藏 4')
    wrapper.unmount()
  })

  it('animates wrong-book pagination dots with stable item keys and sliding track for > 7 items', async () => {
    learning.learningPortfolio.mockResolvedValueOnce({
      from: '2026-12-01',
      to: '2026-12-31',
      days: 30,
      courseName: '全部启用课程',
      generatedAt: '2026-12-31T12:00:00',
      reading: { totalSections: 20, completedSections: 10, completedInPeriod: 5 },
      practice: { attempts: 30, correct: 20, accuracy: 66.7 },
      reviews: { reviews: 10, correct: 8, accuracy: 80 },
      plans: { totalTasks: 6, completedTasks: 4, plannedMinutes: 90, completedMinutes: 60 },
      diagnosis: null,
      retentionWarnings: [],
      wrongQuestions: Array.from({ length: 12 }, (_, idx) => ({
        wrongId: idx + 1,
        questionId: idx + 201,
        courseId: 1,
        courseName: '软件工程',
        pointId: idx + 1,
        pointName: `知识点-${idx + 1}`,
        questionType: 'SINGLE',
        stem: `错题题干-${idx + 1}`,
        wrongCount: 1,
        status: 'UNMASTERED',
        errorType: '概念混淆',
        rootCause: `根因-${idx + 1}`,
        conceptContrast: `辨析-${idx + 1}`,
        relatedTriples: [],
      })),
      feynmanRecords: [],
      notes: [],
      bookmarks: [],
    })

    const { wrapper } = await mountPage('/learning-report?mode=handout')
    await flushPromises()

    const wrongDeck = wrapper.get('[data-testid="handout-wrong-deck"]')
    const track = wrongDeck.get('[data-testid="wrong-dots-track"]')
    expect(wrongDeck.find('.handout-wrong-dots-viewport.is-windowed').exists()).toBe(true)
    expect(track.findAll('.handout-wrong-dot')).toHaveLength(12)
    expect((track.element as HTMLElement).style.transform).toBe('translate3d(-0px, 0, 0)')

    // 跳转到第 6 题（index 5）：激活点切到真实第 6 个圆点且滑轨向左平移 2 格（-28px）
    await wrongDeck.get('[data-testid="wrong-dot-5"]').trigger('click')
    await flushPromises()
    expect(wrongDeck.get('[data-testid="wrong-deck-counter"]').text()).toBe('6 / 12')
    expect(wrongDeck.get('[data-testid="wrong-dot-5"]').classes()).toContain('active')
    expect((track.element as HTMLElement).style.transform).toBe('translate3d(-28px, 0, 0)')

    wrapper.unmount()
  })
})
