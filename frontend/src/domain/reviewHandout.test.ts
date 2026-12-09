import { describe, expect, it } from 'vitest'
import type { StudyPortfolio } from '../api/types'
import {
  buildReviewHandoutFilename,
  buildReviewHandoutMarkdown,
  createDefaultHandoutSelection,
  sanitizeMarkdownInline,
} from './reviewHandout'

function createSamplePortfolio(): StudyPortfolio {
  return {
    from: '2026-11-13',
    to: '2026-11-19',
    days: 7,
    courseId: 1,
    courseName: '软件工程 #复习专版',
    generatedAt: '2026-11-19T12:30:00',
    reading: { totalSections: 10, completedSections: 6, completedInPeriod: 2 },
    practice: { attempts: 12, correct: 9, accuracy: 75 },
    reviews: { reviews: 4, correct: 3, accuracy: 75 },
    plans: { totalTasks: 4, completedTasks: 3, plannedMinutes: 80, completedMinutes: 60 },
    diagnosisClosure: { completedCycles: 1, resolvedWeakPoints: 1, averageGain: 12.5 },
    wrongRemediation: { unmasteredCount: 2, masteredTotal: 3, verifiedCount: 2, periodRemediatedCount: 1, remediationRate: 60, errorTypeDistribution: [] },
    diagnosis: {
      cycleId: 21,
      courseId: 1,
      courseName: '软件工程',
      profileType: 'FOUNDATION_WEAK',
      profileLabel: '基础知识薄弱型',
      status: 'ACTIVE',
      thresholdPercent: 60,
      averageGain: 12.5,
      resolvedWeakCount: 1,
      overview: '需优先巩固共享先修知识点。',
      encouragement: '先夯实前置核心概念再攻克综合应用题。',
      evidenceHighlights: ['需求分析距上次练习已过 16 天'],
      updatedAt: '2026-11-19T10:00:00',
    },
    retentionWarnings: [
      {
        pointId: 12,
        pointName: '需求分析 | 核心',
        currentMastery: 72,
        peakMastery: 80,
        effectiveMastery: 32.5,
        daysSinceLastPractice: 16,
        reviewUrgency: 'DUE',
        attempts: 8,
        correct: 5,
        dueReviewCount: 2,
      },
    ],
    wrongQuestions: [
      {
        wrongId: 101,
        questionId: 201,
        courseId: 1,
        courseName: '软件工程',
        pointId: 12,
        pointName: '需求分析',
        questionType: 'SINGLE',
        stem: '关于数据流图加工命名规范的说法，正确的是？',
        wrongCount: 3,
        status: 'UNMASTERED',
        lastWrongAt: '2026-11-18T10:00:00',
        errorType: '概念混淆',
        rootCause: '未区分加工命名与数据存储命名规则',
        conceptContrast: '加工使用动宾短语，数据存储使用名词短语',
        relatedTriples: ['加工 → 命名规则 → 动宾短语'],
      },
    ],
    feynmanRecords: [
      {
        recordId: 301,
        pointId: 12,
        pointName: '需求分析',
        courseId: 1,
        courseName: '软件工程',
        coveredCount: 3,
        missingCount: 2,
        misconceptionCount: 1,
        comprehensionScore: 68.5,
        guidanceHint: '存在 1 处概念偏差与 2 项关键概念遗漏，建议考前结合知识图谱重新梳理。',
        createdAt: '2026-11-17T09:00:00',
      },
    ],
    notes: [
      {
        noteId: 401,
        title: '## 需求边界总结',
        content: '区分功能性需求\n与`非功能性`约束 | 必背',
        tags: ['考前重点', '需求工程'],
        courseId: 1,
        courseName: '软件工程',
        pointId: 12,
        targetName: '需求分析',
        sectionId: null,
        updatedAt: '2026-11-19T08:00:00',
      },
    ],
    bookmarks: [
      {
        targetType: 'SECTION',
        targetId: 501,
        title: '数据流图建模实战',
        courseId: 1,
        courseName: '软件工程',
        pointId: 12,
        pointName: '需求分析',
        graphEntity: '数据流图',
        createdAt: '2026-11-19T09:00:00',
      },
    ],
  }
}

describe('reviewHandout domain helpers', () => {
  it('renders all 5 portfolio sections into Markdown and escapes table/heading syntax', () => {
    const sample = createSamplePortfolio()
    const md = buildReviewHandoutMarkdown(sample, createDefaultHandoutSelection())

    expect(md).toContain('# 软件工程 #复习专版 · 个人考前复习讲义')
    expect(md).toContain('## 一、学习概况与认知诊断摘要')
    expect(md).toContain('基础知识薄弱型')
    expect(md).toContain('| 需求分析 \\| 核心 | 33% | 80% | 16 天 | 急需复习 | 2 |')
    expect(md).toContain('关于数据流图加工命名规范的说法，正确的是？')
    expect(md).toContain('加工 → 命名规则 → 动宾短语')
    expect(md).toContain('理解度 69%')
    expect(md).toContain('**需求边界总结**')
    expect(md).toContain('区分功能性需求 与\\`非功能性\\`约束 \\| 必背')
    expect(md).toContain('[课程小节] **数据流图建模实战**')
    expect(buildReviewHandoutFilename(sample)).toBe('review-handout-2026-11-13.md')

    // 学术合规与安全边界：不含 SM-2、ML 知识追踪宣称、系统提示词或答案字段
    for (const forbidden of ['SM-2', '机器学习知识追踪', 'AI 预测掌握度', 'answerJson', 'correctAnswer']) {
      expect(md).not.toContain(forbidden)
    }
  })

  it('filters unchecked sections and reports honest empty states when records are absent', () => {
    const empty: StudyPortfolio = {
      from: '2026-11-13',
      to: '2026-11-19',
      days: 7,
      courseId: null,
      courseName: '全部启用课程',
      generatedAt: '2026-11-19T12:30:00',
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
    }
    const selection = createDefaultHandoutSelection()
    selection.wrongQuestions = false
    selection.notes = false

    const md = buildReviewHandoutMarkdown(empty, selection)
    expect(md).toContain('## 一、学习概况与认知诊断摘要')
    expect(md).toContain('认知诊断摘要：暂无记录')
    expect(md).toContain('## 二、遗忘预警与薄弱知识点清单\n\n暂无记录')
    expect(md).not.toContain('## 三、错题本归因总结')
    expect(md).toContain('## 四、费曼自检遗漏点摘要\n\n暂无记录')
    expect(md).not.toContain('## 五、个人学习笔记与收藏精华')

    expect(sanitizeMarkdownInline('<script>\na|b\t`c`')).toBe('&lt;script&gt; a\\|b \\`c\\`')
  })
})
