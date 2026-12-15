import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorHitlProposalCard from './TutorHitlProposalCard.vue'
import type { HitlProposalItem } from '../api/types'

function makeProposal(overrides: Partial<HitlProposalItem> = {}): HitlProposalItem {
  return {
    proposalId: 'prop-note-1',
    sessionId: '1',
    actionType: 'CREATE_LEARNING_NOTE',
    actionLabel: '保存学习笔记',
    toolName: 'propose_create_learning_note',
    status: 'PENDING',
    title: '沉淀「需求分析」辨析笔记',
    summary: '整理需求边界与验收条件的核心易混点',
    payload: {
      knowledgePointName: '需求分析',
      title: '需求分析核心笔记',
      content: '先确认业务目标与系统边界，再逐条核对可测试的验收条件。',
      tags: ['需求分析', '助教整理'],
    },
    editableFields: ['title', 'content'],
    targetPath: '/notes',
    remainingSeconds: 600,
    createdAt: '2026-12-15T00:00:00Z',
    expiresAt: '2026-12-15T00:15:00Z',
    ...overrides,
  }
}

describe('TutorHitlProposalCard', () => {
  it('renders CREATE_LEARNING_NOTE proposal, expands editor, and emits sanitized overrides on approve', async () => {
    const wrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal(),
      },
    })

    expect(wrapper.get('[data-testid="hitl-proposal-status"]').text()).toBe('待你确认')
    expect(wrapper.get('[data-testid="hitl-proposal-title"]').text()).toContain('沉淀「需求分析」辨析笔记')
    expect(wrapper.text()).toContain('保存学习笔记')
    expect(wrapper.text()).toContain('需求分析 · 助教整理')

    await wrapper.get('[data-testid="hitl-edit-toggle"]').trigger('click')
    await wrapper.get('[data-testid="hitl-edit-title"]').setValue('  需求分析考前必记  ')
    await wrapper.get('[data-testid="hitl-edit-content"]').setValue('  补充系统边界与功能性约束区分要点。  ')
    await wrapper.get('[data-testid="hitl-approve-btn"]').trigger('click')

    const emitted = wrapper.emitted('approve')
    expect(emitted).toHaveLength(1)
    expect(emitted?.[0]?.[0]).toEqual({
      proposalId: 'prop-note-1',
      overrides: {
        title: '需求分析考前必记',
        content: '补充系统边界与功能性约束区分要点。',
      },
    })
  })

  it('renders ADD_STUDY_PLAN_ITEM proposal and clamps minutes within [5, 60]', async () => {
    const wrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({
          proposalId: 'prop-plan-1',
          actionType: 'ADD_STUDY_PLAN_ITEM',
          actionLabel: '追加学习计划',
          title: '为「数据流图」追加专项计划',
          summary: '强化父子图平衡规则练习',
          payload: {
            knowledgePointName: '数据流图',
            taskType: 'PRACTICE',
            minutes: 20,
            reason: '强化父子图平衡规则练习',
          },
          editableFields: ['minutes', 'reason'],
          targetPath: '/study-plan',
        }),
      },
    })

    expect(wrapper.text()).toContain('专项练习')
    expect(wrapper.text()).toContain('20 分钟')

    await wrapper.get('[data-testid="hitl-edit-toggle"]').trigger('click')
    await wrapper.get('[data-testid="hitl-edit-minutes"]').setValue('120')
    await wrapper.get('[data-testid="hitl-edit-reason"]').setValue('完成数据流图平衡专项巩固')
    await wrapper.get('[data-testid="hitl-approve-btn"]').trigger('click')

    expect(wrapper.emitted('approve')?.[0]?.[0]).toEqual({
      proposalId: 'prop-plan-1',
      overrides: {
        minutes: 60,
        reason: '完成数据流图平衡专项巩固',
      },
    })
  })

  it('renders non-editable flashcard and wrong-review proposals and emits approve/reject', async () => {
    const flashcardWrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({
          proposalId: 'prop-fc-1',
          actionType: 'CREATE_FLASHCARD',
          actionLabel: '加入记忆闪卡',
          title: '激活「软件测试」主动回忆闪卡',
          payload: { knowledgePointName: '软件测试' },
          editableFields: [],
          targetPath: '/flashcards',
        }),
      },
    })

    expect(flashcardWrapper.find('[data-testid="hitl-edit-toggle"]').exists()).toBe(false)
    await flashcardWrapper.get('[data-testid="hitl-approve-btn"]').trigger('click')
    expect(flashcardWrapper.emitted('approve')?.[0]?.[0]).toEqual({
      proposalId: 'prop-fc-1',
      overrides: undefined,
    })

    const reviewWrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({
          proposalId: 'prop-rev-1',
          actionType: 'SCHEDULE_WRONG_REVIEW',
          actionLabel: '安排错题复习',
          title: '优先复习错题 #101',
          payload: {
            knowledgePointName: '数据流图',
            questionSummary: '加工名称为什么要用动宾短语？',
          },
          editableFields: [],
          targetPath: '/review',
        }),
      },
    })

    expect(reviewWrapper.text()).toContain('加工名称为什么要用动宾短语？')
    await reviewWrapper.get('[data-testid="hitl-reject-btn"]').trigger('click')
    expect(reviewWrapper.emitted('reject')?.[0]?.[0]).toEqual({
      proposalId: 'prop-rev-1',
    })
  })

  it('prevents double submission while busy is true', async () => {
    const wrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal(),
        busy: true,
      },
    })

    const approveBtn = wrapper.get('[data-testid="hitl-approve-btn"]')
    const rejectBtn = wrapper.get('[data-testid="hitl-reject-btn"]')
    expect((approveBtn.element as HTMLButtonElement).disabled).toBe(true)
    expect((rejectBtn.element as HTMLButtonElement).disabled).toBe(true)
    await approveBtn.trigger('click')
    await rejectBtn.trigger('click')
    expect(wrapper.emitted('approve')).toBeUndefined()
    expect(wrapper.emitted('reject')).toBeUndefined()
  })

  it('renders APPROVED, REJECTED, EXPIRED and FAILED states accurately', async () => {
    const approvedWrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({
          status: 'APPROVED',
          resultSummary: '已保存到个人笔记',
          targetPath: '/notes',
        }),
      },
    })
    expect(approvedWrapper.get('[data-testid="hitl-proposal-status"]').text()).toBe('已确认执行')
    expect(approvedWrapper.get('[data-testid="hitl-approved-outcome"]').text()).toContain('已保存到个人笔记')
    expect(approvedWrapper.find('[data-testid="hitl-approve-btn"]').exists()).toBe(false)
    await approvedWrapper.get('[data-testid="hitl-open-target"]').trigger('click')
    expect(approvedWrapper.emitted('open-target')?.[0]).toEqual(['/notes'])

    const rejectedWrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({ status: 'REJECTED' }),
      },
    })
    expect(rejectedWrapper.get('[data-testid="hitl-proposal-status"]').text()).toBe('已拒绝')
    expect(rejectedWrapper.find('[data-testid="hitl-rejected-outcome"]').exists()).toBe(true)
    expect(rejectedWrapper.find('[data-testid="hitl-approve-btn"]').exists()).toBe(false)

    const expiredWrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({ status: 'EXPIRED' }),
      },
    })
    expect(expiredWrapper.get('[data-testid="hitl-proposal-status"]').text()).toBe('已过期')
    expect(expiredWrapper.find('[data-testid="hitl-expired-outcome"]').exists()).toBe(true)
    expect(expiredWrapper.find('[data-testid="hitl-approve-btn"]').exists()).toBe(false)

    const failedWrapper = mount(TutorHitlProposalCard, {
      props: {
        proposal: makeProposal({
          status: 'FAILED',
          errorMessage: '学习服务暂时繁忙，请稍后重试。',
        }),
      },
    })
    expect(failedWrapper.get('[data-testid="hitl-proposal-status"]').text()).toBe('执行失败')
    expect(failedWrapper.get('[data-testid="hitl-error-message"]').text()).toContain('学习服务暂时繁忙，请稍后重试。')
    expect(failedWrapper.get('[data-testid="hitl-approve-btn"]').text()).toContain('重试执行')
    await failedWrapper.get('[data-testid="hitl-approve-btn"]').trigger('click')
    expect(failedWrapper.emitted('approve')).toHaveLength(1)
  })
})
