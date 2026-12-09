import { describe, expect, it } from 'vitest'
import {
  buildMicroLessonAppendDraft,
  buildQuestionBankTemplateJson,
  buildTeachingFeedbackRoute,
  formatFeedbackSourceLabel,
  hasFeedbackContextSignal,
  parseTeachingFeedbackQuery,
} from './teachingFeedback'

describe('teachingFeedback domain helpers', () => {
  it('builds and parses structured feedback route query while sanitizing control chars and oversized fields', () => {
    const route = buildTeachingFeedbackRoute('micro-lessons', {
      source: 'unresolved',
      courseId: 3,
      knowledgePointId: 12,
      knowledgePointName: '领域建模',
      questionId: 41,
      topWrongOption: 'B',
      topic: '领域事件与\n集成事件\t如何区分？',
      mistakeHint: '未覆盖实体：领域建模',
      referenceSummary: 'x'.repeat(450),
    })

    expect(route.path).toBe('/admin/content')
    expect(route.query.tab).toBe('micro-lessons')
    expect(route.query.source).toBe('unresolved')
    expect(route.query.topic).toBe('领域事件与 集成事件 如何区分？')
    expect(route.query.referenceSummary.length).toBeLessThanOrEqual(401)

    const parsed = parseTeachingFeedbackQuery(route.query)
    expect(parsed.source).toBe('unresolved')
    expect(parsed.courseId).toBe(3)
    expect(parsed.knowledgePointId).toBe(12)
    expect(parsed.knowledgePointName).toBe('领域建模')
    expect(parsed.questionId).toBe(41)
    expect(parsed.topWrongOption).toBe('B')
    expect(hasFeedbackContextSignal(parsed)).toBe(true)
    expect(formatFeedbackSourceLabel(parsed.source)).toBe('来自学生未解疑问')
  })

  it('ignores non-positive numeric params and detects plain course filter without false feedback banner', () => {
    const parsed = parseTeachingFeedbackQuery({
      tab: 'diagnosis',
      courseId: '3',
      knowledgePointId: '-2',
      questionId: ['0', '9'],
      source: 'unknown-source',
    })

    expect(parsed.courseId).toBe(3)
    expect(parsed.knowledgePointId).toBeUndefined()
    expect(parsed.questionId).toBeUndefined()
    expect(parsed.source).toBeUndefined()
    expect(hasFeedbackContextSignal(parsed)).toBe(false)
  })

  it('builds safe prefill templates without executing mutations', () => {
    const draft = buildMicroLessonAppendDraft({
      source: 'teaching-mistake',
      knowledgePointName: '数据流图',
      mistakeHint: '高频误选 B',
      referenceSummary: '加工必须用动宾短语命名',
    })
    expect(draft).toContain('教研盲区定向点拨：数据流图')
    expect(draft).toContain('高频误选 B')
    expect(draft).toContain('加工必须用动宾短语命名')

    const templateJson = buildQuestionBankTemplateJson({
      courseId: 3,
      knowledgePointId: 12,
      knowledgePointName: '数据流图',
      mistakeHint: '加工与存储混用',
    })
    const parsed = JSON.parse(templateJson) as Array<Record<string, unknown>>
    expect(parsed).toHaveLength(1)
    expect(parsed[0].courseId).toBe(3)
    expect(parsed[0].knowledgePointId).toBe(12)
    expect(String(parsed[0].stem)).toContain('【待教师完善题干】')
    expect(String(parsed[0].explanation)).toContain('加工与存储混用')
  })
})
