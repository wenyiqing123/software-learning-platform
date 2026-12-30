import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import AdminContentCenterView from './AdminContentCenterView.vue'
import AdminExperimentCenterView from './AdminExperimentCenterView.vue'
import { resetAdminUnresolvedCount, sharedAdminUnresolvedCount, useAdminUnresolvedCount } from '../composables/useAdminUnresolvedCount'

vi.mock('./AdminView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="course-center" />' } }))
vi.mock('./QuestionBankView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="question-center" />' } }))
vi.mock('./AdminDiagnosisView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="diagnosis-center" />' } }))
vi.mock('./MicroLessonAdminView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="micro-center" />' } }))
vi.mock('./AdminCoverageAuditView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="coverage-center" />' } }))
vi.mock('./AdminUnresolvedQuestionsView.vue', () => ({
  __esModule: true,
  __isTeleport: false,
  __isKeepAlive: false,
  __isSuspense: false,
  default: defineComponent({
    emits: ['pending-change'],
    template: '<div data-testid="unresolved-center"><button type="button" data-testid="emit-pending-change" @click="$emit(\'pending-change\', 4)" /></div>',
  }),
}))
vi.mock('./AdminPptPipelineView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="ppt-pipeline-center" />' } }))
vi.mock('./ExperimentsView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="experiment-center" />' } }))
vi.mock('./ExperimentTaskAdminView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="task-center" />' } }))
vi.mock('./EvaluationAdminView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="evaluation-center" />' } }))
vi.mock('./AdminAgentObservabilityView.vue', () => ({ __esModule: true, __isTeleport: false, __isKeepAlive: false, __isSuspense: false, default: { template: '<div data-testid="observability-center" />' } }))

async function mountWith(component: any, path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin/content', component: AdminContentCenterView },
      { path: '/admin/experiments', component: AdminExperimentCenterView },
    ],
  })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(component, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

describe('administrator workbench centers', () => {
  afterEach(() => {
    resetAdminUnresolvedCount()
  })

  it('omits redundant horizontal sub-tab rows and relies on left sidebar navigation', async () => {
    const content = await mountWith(AdminContentCenterView, '/admin/content?tab=course')
    expect(content.wrapper.find('.admin-center-tabs').exists()).toBe(false)
    expect(content.wrapper.find('[role="tablist"]').exists()).toBe(false)
    expect(content.wrapper.find('[data-testid="course-center"]').exists()).toBe(true)
    content.wrapper.unmount()

    const experiment = await mountWith(AdminExperimentCenterView, '/admin/experiments')
    expect(experiment.wrapper.find('.admin-center-tabs').exists()).toBe(false)
    expect(experiment.wrapper.find('[role="tablist"]').exists()).toBe(false)
    expect(experiment.wrapper.find('[data-testid="experiment-center"]').exists()).toBe(true)
    experiment.wrapper.unmount()
  })

  it('switches content tabs via route query updates from sidebar navigation', async () => {
    const { wrapper, router } = await mountWith(AdminContentCenterView, '/admin/content?tab=course')
    expect(wrapper.find('[data-testid="course-center"]').exists()).toBe(true)

    await router.replace({ path: '/admin/content', query: { tab: 'question-bank' } })
    await flushPromises()
    expect(wrapper.find('[data-testid="question-center"]').exists()).toBe(true)

    await router.replace({ path: '/admin/content', query: { tab: 'ppt-pipeline' } })
    await flushPromises()
    expect(wrapper.find('[data-testid="ppt-pipeline-center"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('mounts all 7 content center tabs correctly via direct deep link', async () => {
    const cases = [
      { tab: 'course', testId: 'course-center' },
      { tab: 'question-bank', testId: 'question-center' },
      { tab: 'diagnosis', testId: 'diagnosis-center' },
      { tab: 'micro-lessons', testId: 'micro-center' },
      { tab: 'coverage', testId: 'coverage-center' },
      { tab: 'unresolved', testId: 'unresolved-center' },
      { tab: 'ppt-pipeline', testId: 'ppt-pipeline-center' },
    ]

    for (const c of cases) {
      const { wrapper } = await mountWith(AdminContentCenterView, `/admin/content?tab=${c.tab}`)
      expect(wrapper.find(`[data-testid="${c.testId}"]`).exists()).toBe(true)
      expect(wrapper.find('.admin-center-tabs').exists()).toBe(false)
      wrapper.unmount()
    }
  })

  it('mounts all 4 experiment center tabs correctly via direct deep link', async () => {
    const cases = [
      { tab: 'comparison', testId: 'experiment-center' },
      { tab: 'tasks', testId: 'task-center' },
      { tab: 'evaluation', testId: 'evaluation-center' },
      { tab: 'agent-observability', testId: 'observability-center' },
    ]

    for (const c of cases) {
      const { wrapper } = await mountWith(AdminExperimentCenterView, `/admin/experiments?tab=${c.tab}`)
      expect(wrapper.find(`[data-testid="${c.testId}"]`).exists()).toBe(true)
      expect(wrapper.find('.admin-center-tabs').exists()).toBe(false)
      wrapper.unmount()
    }
  })

  it('renders exactly one top-level H1 per admin center page', async () => {
    const content = await mountWith(AdminContentCenterView, '/admin/content')
    expect(content.wrapper.findAll('h1')).toHaveLength(1)
    expect(content.wrapper.find('h1').text()).toBe('内容与题库中心')
    content.wrapper.unmount()

    const experiment = await mountWith(AdminExperimentCenterView, '/admin/experiments')
    expect(experiment.wrapper.findAll('h1')).toHaveLength(1)
    expect(experiment.wrapper.find('h1').text()).toBe('实验与评价中心')
    experiment.wrapper.unmount()
  })

  it('syncs unresolved QA pending count changes to shared sidebar store', async () => {
    expect(sharedAdminUnresolvedCount.value).toBe(0)

    const { wrapper } = await mountWith(AdminContentCenterView, '/admin/content?tab=unresolved')
    await wrapper.get('[data-testid="emit-pending-change"]').trigger('click')
    expect(sharedAdminUnresolvedCount.value).toBe(4)
    wrapper.unmount()
  })

  it('clears unresolved QA pending count reactively when role switches away from ADMIN', async () => {
    const { ref } = await import('vue')
    const { learningApi } = await import('../api/client')
    const prevFn = (learningApi as unknown as Record<string, unknown>).adminUnresolvedQuestions
    ;(learningApi as unknown as Record<string, unknown>).adminUnresolvedQuestions = vi.fn().mockResolvedValue({ pendingCount: 5 })
    localStorage.setItem('slp-access-token', 'admin-role-switch-token')
    const role = ref<string | undefined>('ADMIN')
    const Host = defineComponent({
      setup() {
        return useAdminUnresolvedCount(role)
      },
      template: '<div data-testid="count">{{ adminUnresolvedCount }}</div>',
    })
    const wrapper = mount(Host)
    await flushPromises()
    try {
      expect(wrapper.get('[data-testid="count"]').text()).toBe('5')
      role.value = 'STUDENT'
      await flushPromises()
      expect(wrapper.get('[data-testid="count"]').text()).toBe('0')
    } finally {
      if (prevFn === undefined) delete (learningApi as unknown as Record<string, unknown>).adminUnresolvedQuestions
      else (learningApi as unknown as Record<string, unknown>).adminUnresolvedQuestions = prevFn
      localStorage.removeItem('slp-access-token')
      wrapper.unmount()
    }
  })

  it('restores the selected experiment tab on query refresh', async () => {
    const { wrapper, router } = await mountWith(AdminExperimentCenterView, '/admin/experiments?tab=tasks')
    expect(wrapper.find('[data-testid="task-center"]').exists()).toBe(true)

    await router.replace({ path: '/admin/experiments', query: { tab: 'evaluation' } })
    await flushPromises()
    expect(wrapper.find('[data-testid="evaluation-center"]').exists()).toBe(true)

    await router.replace({ path: '/admin/experiments', query: { tab: 'agent-observability' } })
    await flushPromises()
    expect(wrapper.find('[data-testid="observability-center"]').exists()).toBe(true)
    wrapper.unmount()
  })
})
