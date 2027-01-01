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
    expect(wrapper.get('[data-testid="report-knowledge-pagination"]').text()).toContain('第 1 / 2 页')

    await wrapper.get('[data-testid="report-knowledge-next"]').trigger('click')
    expect(wrapper.findAll('.knowledge-report-list article')).toHaveLength(4)
    expect(wrapper.text()).toContain('报告知识点-14')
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
    expect(rows.length).toBeGreaterThanOrEqual(5)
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
    await section.get('[data-testid="report-checkin-prev-month"]').trigger('click')
    await flushPromises()
    expect(learning.checkinSummary).toHaveBeenLastCalledWith('2026-11')
    expect(section.text()).toContain('2026年11月')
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
})
