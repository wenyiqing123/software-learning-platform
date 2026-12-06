import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import TutorTeacherQaPanel from './TutorTeacherQaPanel.vue'
import * as tutorApi from '../api/tutor'

vi.mock('../api/tutor', () => ({
  createTeacherQaNote: vi.fn(),
  createTeacherQaFlashcard: vi.fn()
}))

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { template: '<div />' } },
    { path: '/notes', component: { template: '<div />' } },
    { path: '/flashcards', component: { template: '<div />' } }
  ]
})

describe('TutorTeacherQaPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(tutorApi.createTeacherQaNote).mockResolvedValue({
      noteId: 501,
      knowledgePointId: 5,
      alreadyExists: false,
      message: '已保存至学习笔记'
    })
    vi.mocked(tutorApi.createTeacherQaFlashcard).mockResolvedValue({
      knowledgePointId: 5,
      knowledgePointName: 'UML 用例图',
      alreadyExists: true,
      message: '该知识点的复习闪卡已在调度队列中'
    })
  })

  it('displays backend teacherName and supports idempotent note and flashcard seeding', async () => {
    const wrapper = mount(TutorTeacherQaPanel, {
      props: {
        items: [
          {
            id: 12,
            questionText: '用例图和时序图有什么区别？',
            knowledgePointHint: 'UML 用例图',
            status: 'RESOLVED',
            teacherReply: '用例图描述功能需求与参与者，时序图描述对象消息交互时序。',
            teacherName: '李教授',
            studentRead: true,
            createdAt: '2026-12-07T01:00:00',
            updatedAt: '2026-12-07T02:00:00'
          }
        ]
      },
      global: {
        plugins: [router],
        stubs: {
          MarkdownContent: {
            props: ['content'],
            template: '<div>{{ content }}</div>'
          }
        }
      }
    })

    expect(wrapper.text()).toContain('教师回复（李教授）')

    await wrapper.find('[data-testid="teacher-qa-to-note"]').trigger('click')
    await flushPromises()
    expect(tutorApi.createTeacherQaNote).toHaveBeenCalledWith(12)
    expect(wrapper.find('[data-testid="teacher-qa-seed-notice"]').text()).toContain('已保存至学习笔记')

    await wrapper.find('[data-testid="teacher-qa-to-flashcard"]').trigger('click')
    await flushPromises()
    expect(tutorApi.createTeacherQaFlashcard).toHaveBeenCalledWith(12)
    expect(wrapper.find('[data-testid="teacher-qa-seed-notice"]').text()).toContain('已在调度队列中')
  })
})
