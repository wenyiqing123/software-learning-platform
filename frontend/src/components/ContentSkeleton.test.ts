import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import ContentSkeleton from './ContentSkeleton.vue'

describe('ContentSkeleton', () => {
  it('renders accessible status semantics and variant-specific layout placeholders', () => {
    const reading = mount(ContentSkeleton, {
      props: { variant: 'reading', label: '正在加载课程内容' },
    })
    const status = reading.get('[data-testid="content-skeleton"]')
    expect(status.attributes('role')).toBe('status')
    expect(status.attributes('aria-busy')).toBe('true')
    expect(status.attributes('aria-label')).toBe('正在加载课程内容')
    expect(reading.find('.skeleton-reading-layout').exists()).toBe(true)
    expect(reading.findAll('.sk-outline-item')).toHaveLength(5)
    reading.unmount()

    const list = mount(ContentSkeleton, {
      props: { variant: 'list', rows: 4, label: '正在加载错题' },
    })
    expect(list.findAll('.skeleton-list-row')).toHaveLength(4)
    list.unmount()

    const flashcard = mount(ContentSkeleton, {
      props: { variant: 'flashcard', label: '正在加载闪卡' },
    })
    expect(flashcard.find('.skeleton-flashcard').exists()).toBe(true)
    flashcard.unmount()
  })

  it('supports isomorphic variants for deck, charts, reports, lesson, notes, and drawer, plus exiting aria semantics', () => {
    const variants: Array<{
      variant: 'deck' | 'dashboard-chart' | 'report' | 'teaching-dashboard' | 'lesson' | 'notes' | 'drawer'
      selector: string
    }> = [
      { variant: 'deck', selector: '.skeleton-deck-stage' },
      { variant: 'dashboard-chart', selector: '.skeleton-dashboard-chart' },
      { variant: 'report', selector: '.skeleton-kpi-4' },
      { variant: 'teaching-dashboard', selector: '.skeleton-kpi-5' },
      { variant: 'lesson', selector: '.skeleton-lesson' },
      { variant: 'notes', selector: '.skeleton-notes-grid' },
      { variant: 'drawer', selector: '.skeleton-drawer' },
    ]

    for (const entry of variants) {
      const w = mount(ContentSkeleton, {
        props: { variant: entry.variant, label: `加载-${entry.variant}` },
      })
      expect(w.find(entry.selector).exists()).toBe(true)
      expect(w.find('[data-testid="content-skeleton"]').exists()).toBe(true)
      w.unmount()
    }

    const exiting = mount(ContentSkeleton, {
      props: { variant: 'deck', exiting: true, label: '淡出骨架' },
    })
    expect(exiting.find('[data-testid="content-skeleton"]').exists()).toBe(false)
    const el = exiting.get('[data-testid="content-skeleton-exiting"]')
    expect(el.attributes('aria-hidden')).toBe('true')
    expect(el.attributes('role')).toBeUndefined()
    exiting.unmount()
  })

  it('supports isomorphic graph & triple variants cleanly', () => {
    const graphVariants: Array<{
      variant: 'graph-canvas' | 'graph-sidebar' | 'graph-mastery' | 'graph-compare' | 'graph-path' | 'graph-quiz'
      selector: string
    }> = [
      { variant: 'graph-canvas', selector: '.skeleton-graph-stage' },
      { variant: 'graph-sidebar', selector: '.skeleton-graph-sidebar' },
      { variant: 'graph-mastery', selector: '.skeleton-graph-mastery' },
      { variant: 'graph-compare', selector: '.skeleton-compare-grid' },
      { variant: 'graph-path', selector: '.skeleton-graph-path' },
      { variant: 'graph-quiz', selector: '.skeleton-graph-quiz' },
    ]

    for (const entry of graphVariants) {
      const w = mount(ContentSkeleton, {
        props: { variant: entry.variant, label: `加载-${entry.variant}` },
      })
      expect(w.find(entry.selector).exists()).toBe(true)
      expect(w.find('[data-testid="content-skeleton"]').exists()).toBe(true)
      w.unmount()
    }
  })

  it('sets --skeleton-delay to 0ms explicitly when delayMs is 0 so shimmer appears immediately', () => {
    const immediate = mount(ContentSkeleton, {
      props: { variant: 'report', delayMs: 0, label: '正在加载页面…' },
    })
    const styleAttr = immediate.get('[data-testid="content-skeleton"]').attributes('style') || ''
    expect(styleAttr).toContain('--skeleton-delay: 0ms')
    immediate.unmount()
  })
})
