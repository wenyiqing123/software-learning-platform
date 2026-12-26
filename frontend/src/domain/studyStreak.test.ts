import { describe, expect, it } from 'vitest'
import {
  buildTeachingReportCsv,
  buildTeachingReportMarkdown,
  computeStudyStreak,
  daysUntilExam,
  readFocusMinutesSummary,
  readStudyGoalPrefs,
  recordFocusMinutes,
  saveStudyGoalPrefs,
} from './studyStreak'

describe('studyStreak and anonymous teaching report export helpers', () => {
  it('computes current streak, longest streak, and weekly active days using Asia/Shanghai calendar dates', () => {
    // 基准日期：2026-12-27；12-27 未学但 12-26, 12-25, 12-24 连续 3 天学习 -> 当前仍保签 3 天
    const rows = [
      { date: '2026-12-20', attempts: 1, readingCompleted: 0 },
      { date: '2026-12-21', attempts: 2, readingCompleted: 1 },
      { date: '2026-12-22', attempts: 0, readingCompleted: 0 },
      { date: '2026-12-24', attempts: 1, readingCompleted: 0 },
      { date: '2026-12-25', attempts: 0, readingCompleted: 2 },
      { date: '2026-12-26', attempts: 3, readingCompleted: 1 },
    ]
    const s = computeStudyStreak(rows, new Date('2026-12-27T08:00:00+08:00'), 5)
    expect(s.currentStreak).toBe(3)
    expect(s.longestStreak).toBe(3)
    expect(s.activeDaysInWeek).toBe(4)
    expect(s.weeklyGoalDays).toBe(5)
    expect(s.goalProgressPct).toBe(80)

    // 零记录新账号诚实返回 0
    const empty = computeStudyStreak([], new Date('2026-12-27T08:00:00+08:00'), 5)
    expect(empty.currentStreak).toBe(0)
    expect(empty.longestStreak).toBe(0)
    expect(empty.activeDaysInWeek).toBe(0)
    expect(empty.goalProgressPct).toBe(0)
  })

  it('escapes formula injection characters in CSV and emits anonymous-only Markdown teaching summary', () => {
    const dashboard = {
      from: '2026-12-20',
      to: '2026-12-26',
      days: 7,
      courseName: '=cmd|"/c calc"!A0',
      overview: {
        activeLearners: 12,
        totalSections: 36,
        completedReads: 20,
        attempts: 80,
        correct: 60,
        openWrong: 5,
        averageMastery: 72.5,
      },
      dailyActivity: [{ date: '2026-12-26', activeLearners: 5, attempts: 14, correct: 10, completedReads: 3 }],
      weakPoints: [{ pointId: 2, pointName: '+数据流图', averageMastery: 35, attempts: 8, learners: 4 }],
      commonMistakes: [
        {
          questionId: 41,
          questionStem: '@加工命名规范',
          knowledgePointName: '数据流图',
          wrongLearners: 3,
          totalWrongCount: 5,
          topWrongOption: 'B',
          commonErrorType: '概念混淆',
          commonRootCause: '混淆名词与动宾短语',
          stuckTriple: '数据流图-表示-加工',
        },
      ],
    }

    const csv = buildTeachingReportCsv(dashboard)
    expect(csv).toContain("\"'=cmd|\"\"/c calc\"\"!A0\"")
    expect(csv).toContain("\"'+数据流图\"")
    expect(csv).toContain("\"'@加工命名规范\"")
    expect(csv).not.toContain('studentUsername')
    expect(csv).not.toContain('displayName')

    const md = buildTeachingReportMarkdown(dashboard)
    expect(md).toContain('# 知序匿名教学周报')
    expect(md).toContain('活跃学习者：12 人')
    expect(md).toContain('数据流图')
    expect(md).toContain('概念混淆')
  })

  it('persists per-user study goal prefs, exam countdown, and rolling focus minutes', () => {
    localStorage.clear()
    localStorage.setItem('slp-user-id', '101')
    saveStudyGoalPrefs({ weeklyGoalDays: 9, examDate: '2027-01-10', examLabel: '软件测试期末' })
    expect(readStudyGoalPrefs()).toEqual({ weeklyGoalDays: 7, examDate: '2027-01-10', examLabel: '软件测试期末' })
    expect(daysUntilExam('2027-01-10', new Date('2027-01-03T10:00:00+08:00'))).toBe(7)
    expect(daysUntilExam('2027-01-01', new Date('2027-01-03T10:00:00+08:00'))).toBeNull()

    recordFocusMinutes(25, new Date('2027-01-03T10:00:00+08:00'))
    recordFocusMinutes(15, new Date('2027-01-01T10:00:00+08:00'))
    recordFocusMinutes(30, new Date('2026-12-20T10:00:00+08:00'))
    expect(readFocusMinutesSummary(new Date('2027-01-03T10:00:00+08:00'))).toEqual({
      todayMinutes: 25,
      weekMinutes: 40,
    })

    // 切换账号后互不串扰
    localStorage.setItem('slp-user-id', '202')
    expect(readStudyGoalPrefs().weeklyGoalDays).toBe(5)
    expect(readFocusMinutesSummary(new Date('2027-01-03T10:00:00+08:00'))).toEqual({
      todayMinutes: 0,
      weekMinutes: 0,
    })
  })
})
