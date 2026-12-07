import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import FlashcardsView from './FlashcardsView.vue'

const mocks = vi.hoisted(() => ({
  getCourses: vi.fn(),
  flashcards: vi.fn(),
  reviewFlashcard: vi.fn(),
}))

vi.mock('../api/client', () => ({
  api: { get: mocks.getCourses },
  apiError: (_cause: unknown, fallback: string) => fallback,
  learningApi: {
    flashcards: mocks.flashcards,
    reviewFlashcard: mocks.reviewFlashcard,
  },
}))

const sampleCards = [
  {
    knowledgePointId: 10,
    courseId: 1,
    courseName: '软件工程',
    chapterName: '第 1 章 需求分析',
    sectionId: 101,
    sectionTitle: '1.1 需求获取',
    objectives: ['区分用户目标与系统边界'],
    name: '需求分析',
    graphEntity: '需求分析',
    summary: '需求分析回答系统必须完成什么并明确系统边界。',
    masteryScore: 70,
    recallRating: null,
    reviewCount: 0,
    intervalMinutes: null,
    due: true,
    nextDueAt: null,
    lastReviewedAt: null,
  },
  {
    knowledgePointId: 11,
    courseId: 1,
    courseName: '软件工程',
    chapterName: '第 2 章 建模方法',
    sectionId: 102,
    sectionTitle: '2.1 数据流图',
    objectives: ['校验父图子图平衡'],
    name: '数据流图 DFD',
    graphEntity: '数据流图DFD',
    summary: '用外部实体、加工、数据流和数据存储刻画数据变换。',
    masteryScore: 55,
    recallRating: 2,
    reviewCount: 1,
    intervalMinutes: 4320,
    due: false,
    nextDueAt: '2026-11-29T08:00:00',
    lastReviewedAt: '2026-11-26T08:00:00',
  },
]

async function mountFlashcards() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/flashcards', component: FlashcardsView },
      { path: '/courses', component: { template: '<div />' } },
      { path: '/knowledge', component: { template: '<div />' } },
      { path: '/tutor', component: { template: '<div />' } },
    ],
  })
  await router.push('/flashcards')
  await router.isReady()
  const wrapper = mount(FlashcardsView, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.resetAllMocks()
  mocks.getCourses.mockResolvedValue({ data: [{ id: 1, name: '软件工程', term: '2026 秋季' }] })
  mocks.flashcards.mockResolvedValue(structuredClone(sampleCards))
  mocks.reviewFlashcard.mockImplementation(async (id: number, rating: number) => ({
    ...sampleCards[0],
    knowledgePointId: id,
    recallRating: rating,
    reviewCount: 1,
    intervalMinutes: rating === 3 ? 10080 : 10,
    due: false,
  }))
})

describe('FlashcardsView', () => {
  it('flips card front/back, submits active recall rating to server, and advances queue', async () => {
    const { wrapper } = await mountFlashcards()

    const surface = wrapper.get('[data-testid="flashcard-surface"]')
    expect(wrapper.get('[data-testid="flashcard-front"]').text()).toContain('需求分析')
    expect(surface.attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('[data-testid="flashcard-back"]').attributes('aria-hidden')).toBe('true')

    await wrapper.get('[data-testid="flashcard-flip-btn"]').trigger('click')
    const back = wrapper.get('[data-testid="flashcard-back"]')
    expect(surface.attributes('aria-pressed')).toBe('true')
    expect(back.attributes('aria-hidden')).toBe('false')
    expect(back.text()).toContain('需求分析回答系统必须完成什么')
    expect(back.text()).toContain('区分用户目标与系统边界')

    await wrapper.get('[data-testid="flashcard-rate-3"]').trigger('click')
    await flushPromises()

    expect(mocks.reviewFlashcard).toHaveBeenCalledWith(10, 3)
    expect(wrapper.get('[data-testid="flashcards-notice"]').text()).toContain('7 天后')
    // 自动切到下一张卡片并瞬时回到正面
    expect(surface.attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('[data-testid="flashcard-back"]').attributes('aria-hidden')).toBe('true')
    expect(wrapper.get('[data-testid="flashcard-front"]').text()).toContain('数据流图 DFD')

    wrapper.unmount()
  })

  it('switches to due-only mode and handles empty queue gracefully', async () => {
    mocks.flashcards.mockImplementation(async ({ dueOnly }: { dueOnly?: boolean }) =>
      dueOnly ? [] : structuredClone(sampleCards),
    )

    const { wrapper } = await mountFlashcards()
    await wrapper.get('[data-testid="flashcards-tab-due"]').trigger('click')
    await flushPromises()

    expect(mocks.flashcards).toHaveBeenLastCalledWith({ dueOnly: true })
    expect(wrapper.text()).toContain('当前没有待回忆的概念闪卡')
    wrapper.unmount()
  })

  it('toggles once on focused Space without double-flipping and isolates back entity link clicks', async () => {
    const { wrapper, router } = await mountFlashcards()
    const surface = wrapper.get('[data-testid="flashcard-surface"]')

    // 聚焦舞台按 Space 仅翻转一次，不会因冒泡到 window 二次抵消
    await surface.trigger('keydown', { key: ' ', code: 'Space' })
    expect(surface.attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-testid="flashcard-back"]').attributes('aria-hidden')).toBe('false')

    // 点击背面「翻回正面」按钮正常切回正面
    await wrapper.get('[data-testid="flashcard-flip-back-btn"]').trigger('click')
    expect(surface.attributes('aria-pressed')).toBe('false')

    // 再翻至背面并点击图谱实体跳转按钮，不应误翻回正面且能跳转图谱
    await surface.trigger('click')
    expect(surface.attributes('aria-pressed')).toBe('true')
    await wrapper.get('[data-testid="flashcard-entity-jump"]').trigger('click')
    await flushPromises()

    expect(surface.attributes('aria-pressed')).toBe('true')
    expect(router.currentRoute.value.path).toBe('/knowledge')
    expect(router.currentRoute.value.query).toEqual({ entity: '需求分析', courseId: '1' })
    wrapper.unmount()
  })
})
