import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { resetLearningMetrics, useLearningMetrics } from './useLearningMetrics'

const apiMocks = vi.hoisted(() => ({
  overview: vi.fn(),
  knowledgePoints: vi.fn(),
  spacedReviewsDue: vi.fn(),
  flashcards: vi.fn(),
}))

vi.mock('../api/client', () => ({ learningApi: apiMocks }))

const MetricsHarness = defineComponent({
  setup() {
    return useLearningMetrics()
  },
  template: '<div />',
})

describe('useLearningMetrics', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetLearningMetrics()
    localStorage.setItem('slp-access-token', 'token-student')
  })

  it('loads due review count and scheduled due flashcard count alongside overview', async () => {
    apiMocks.overview.mockResolvedValue({ mastery: 72, completed: 10, wrongCount: 7, accuracy: 80, activity: [] })
    apiMocks.knowledgePoints.mockResolvedValue([{ id: 1, name: '需求分析', graphEntity: '需求分析', sortOrder: 1 }])
    apiMocks.spacedReviewsDue.mockResolvedValue([{ wrongQuestionId: 1 }, { wrongQuestionId: 2 }, { wrongQuestionId: 3 }])
    apiMocks.flashcards.mockResolvedValue([
      { knowledgePointId: 1, due: true, reviewCount: 1, lastReviewedAt: '2026-12-06T10:00:00', nextDueAt: '2026-12-07T10:00:00' },
      { knowledgePointId: 2, due: true, reviewCount: 0, lastReviewedAt: null, nextDueAt: '2026-12-07T09:00:00' },
      // 未曾学习过的空白知识点不计入未处理到期角标
      { knowledgePointId: 3, due: true, reviewCount: 0, lastReviewedAt: null, nextDueAt: null },
      { knowledgePointId: 4, due: false, reviewCount: 2, lastReviewedAt: '2026-12-07T08:00:00', nextDueAt: '2026-12-10T08:00:00' },
    ])

    const wrapper = mount(MetricsHarness)
    await flushPromises()

    expect(apiMocks.flashcards).toHaveBeenCalledWith({ dueOnly: true })
    expect(wrapper.vm.overview?.wrongCount).toBe(7)
    expect(wrapper.vm.dueReviewCount).toBe(3)
    expect(wrapper.vm.dueFlashcardCount).toBe(2)
    expect(wrapper.vm.error).toBe('')

    wrapper.unmount()
    resetLearningMetrics()
    expect(wrapper.vm.dueReviewCount).toBe(0)
    expect(wrapper.vm.dueFlashcardCount).toBe(0)
  })

  it('keeps overview healthy when due review or flashcard count endpoints reject', async () => {
    apiMocks.overview.mockResolvedValue({ mastery: 65, completed: 8, wrongCount: 4, accuracy: 75, activity: [] })
    apiMocks.knowledgePoints.mockResolvedValue([])
    apiMocks.spacedReviewsDue.mockRejectedValue(new Error('network error'))
    apiMocks.flashcards.mockRejectedValue(new Error('network error'))

    const wrapper = mount(MetricsHarness)
    await flushPromises()

    expect(wrapper.vm.overview?.wrongCount).toBe(4)
    expect(wrapper.vm.dueReviewCount).toBe(0)
    expect(wrapper.vm.dueFlashcardCount).toBe(0)
    expect(wrapper.vm.error).toBe('')
    wrapper.unmount()
  })
})
