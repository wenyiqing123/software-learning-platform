import { describe, expect, it } from 'vitest'
import {
  formatCountdown,
  pickExamQuestions,
  summarizeMockExamResults,
} from './mockExam'

describe('mockExam domain helpers', () => {
  it('picks deterministic unique subset up to requested count and reports actual available count', () => {
    const bank = Array.from({ length: 12 }, (_, idx) => ({
      id: idx + 1,
      courseId: 2,
      knowledgePointId: 10 + (idx % 3),
      type: 'SINGLE' as const,
      stem: `题 ${idx + 1}`,
      options: [{ key: 'A', text: '选A' }, { key: 'B', text: '选B' }],
      knowledgePoint: `知识点${idx % 3}`,
    }))

    const picked6 = pickExamQuestions(bank, 6)
    expect(picked6).toHaveLength(6)
    expect(new Set(picked6.map((q) => q.id)).size).toBe(6)

    const pickedOver = pickExamQuestions(bank.slice(0, 4), 12)
    expect(pickedOver).toHaveLength(4)
  })

  it('formats countdown mm:ss and summarizes score, per-kp accuracy, and missed questions honestly', () => {
    expect(formatCountdown(605)).toBe('10:05')
    expect(formatCountdown(0)).toBe('00:00')
    expect(formatCountdown(-9)).toBe('00:00')

    const questions = [
      { id: 1, type: 'SINGLE' as const, stem: 'Q1', options: [], knowledgePoint: '黑盒测试' },
      { id: 2, type: 'SINGLE' as const, stem: 'Q2', options: [], knowledgePoint: '黑盒测试' },
      { id: 3, type: 'SINGLE' as const, stem: 'Q3', options: [], knowledgePoint: '白盒测试' },
      { id: 4, type: 'SINGLE' as const, stem: 'Q4', options: [], knowledgePoint: '白盒测试' },
    ]
    const outcomes = {
      1: { questionId: 1, selected: ['A'], correct: true, correctAnswer: ['A'], explanation: 'ok' },
      2: { questionId: 2, selected: ['B'], correct: false, correctAnswer: ['A'], explanation: 'err' },
      3: { questionId: 3, selected: ['A'], correct: true, correctAnswer: ['A'], explanation: 'ok' },
      // Q4 未作答，诚实计 0 分并纳入错题清单
    }

    const summary = summarizeMockExamResults(questions, outcomes)
    expect(summary.totalQuestions).toBe(4)
    expect(summary.answeredCount).toBe(3)
    expect(summary.unansweredCount).toBe(1)
    expect(summary.correctCount).toBe(2)
    expect(summary.score).toBe(50)
    expect(summary.accuracy).toBe(50)
    expect(summary.missedItems.map((i) => i.question.id)).toEqual([2, 4])
    expect(summary.byKnowledgePoint).toEqual([
      { name: '黑盒测试', total: 2, correct: 1, accuracy: 50 },
      { name: '白盒测试', total: 2, correct: 1, accuracy: 50 },
    ])
  })
})
