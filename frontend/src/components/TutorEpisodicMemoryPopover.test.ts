import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorEpisodicMemoryPopover from './TutorEpisodicMemoryPopover.vue'
import type { EpisodicMemorySnapshot } from '../api/types'

function sampleSnapshot(): EpisodicMemorySnapshot {
  return {
    activeEntries: [
      {
        entryId: 'mem_a1b2c3d4e5f6',
        subject: '黑盒测试',
        predicate: '依据',
        object: '需求规格说明书',
        tripleKey: '黑盒测试|依据|需求规格说明书',
        knowledgePoint: '软件测试',
        source: 'JOL_ILLUSION',
        sourceLabel: 'JOL 流畅性错觉',
        occurrenceCount: 2,
        verifiedCount: 1,
        targetVerifyCount: 2,
        updatedAt: '2026-12-28T04:00:00Z',
      },
    ],
    totalGraduatedCount: 3,
    updatedAt: '2026-12-28T04:00:00Z',
  }
}

describe('TutorEpisodicMemoryPopover', () => {
  it('toggles transparent memory ledger, displays graduation progress, and emits ask/remove/clear actions', async () => {
    const wrapper = mount(TutorEpisodicMemoryPopover, {
      props: {
        snapshot: sampleSnapshot(),
        busy: false,
      },
    })

    const trigger = wrapper.get('[data-testid="tutor-memory-trigger"]')
    expect(trigger.text()).toContain('易混记忆')
    expect(wrapper.get('[data-testid="tutor-memory-badge"]').text()).toBe('1')
    expect(wrapper.find('[data-testid="tutor-memory-panel"]').exists()).toBe(false)

    await trigger.trigger('click')
    const panel = wrapper.get('[data-testid="tutor-memory-panel"]')
    expect(panel.text()).toContain('黑盒测试 → 依据 → 需求规格说明书')
    expect(panel.text()).toContain('JOL 流畅性错觉')
    expect(panel.text()).toContain('1 / 2 次验证')
    expect(panel.text()).toContain('累计自动毕业 3 项')

    await wrapper.get('[data-testid="tutor-memory-ask-mem_a1b2c3d4e5f6"]').trigger('click')
    expect(wrapper.emitted('prefill-practice')?.[0]?.[0]).toContain('黑盒测试')

    // Reopen after prefill close and test remove & clear-all
    await trigger.trigger('click')
    await wrapper.get('[data-testid="tutor-memory-remove-mem_a1b2c3d4e5f6"]').trigger('click')
    expect(wrapper.emitted('remove-entry')?.[0]).toEqual(['mem_a1b2c3d4e5f6'])

    await wrapper.get('[data-testid="tutor-memory-clear-all"]').trigger('click')
    expect(wrapper.emitted('clear-all')).toHaveLength(1)
    wrapper.unmount()
  })

  it('renders clean empty state when no active misconceptions exist', async () => {
    const wrapper = mount(TutorEpisodicMemoryPopover, {
      props: {
        snapshot: { activeEntries: [], totalGraduatedCount: 0, updatedAt: '' },
        busy: false,
      },
    })

    expect(wrapper.find('[data-testid="tutor-memory-badge"]').exists()).toBe(false)
    await wrapper.get('[data-testid="tutor-memory-trigger"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-memory-panel"]').text()).toContain('当前暂无待攻克的跨会话易混关系')
    wrapper.unmount()
  })
})
