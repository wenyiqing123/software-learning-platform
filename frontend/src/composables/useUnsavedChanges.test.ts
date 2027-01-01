import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'
import { KeepAlive, defineComponent, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { registerGlobalUnsavedConfirm, useFormBaseline, useUnsavedChanges } from './useUnsavedChanges'

describe('useUnsavedChanges and useFormBaseline', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    registerGlobalUnsavedConfirm(null)
  })
  afterEach(() => {
    registerGlobalUnsavedConfirm(null)
  })

  function createTestRouter(component: any) {
    return createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component },
        { path: '/other', component: { template: '<div>Other Page</div>' } },
      ],
    })
  }

  const RouterRoot = defineComponent({
    template: '<router-view />',
  })

  it('allows route leave without prompt when form is clean', async () => {
    const confirmSpy = vi.fn().mockResolvedValue(false)
    const TestComponent = defineComponent({
      setup() {
        const isDirty = ref(false)
        useUnsavedChanges(isDirty, { confirmLeave: confirmSpy })
        return { isDirty }
      },
      template: '<div>Clean Form</div>',
    })

    const router = createTestRouter(TestComponent)
    await router.push('/')
    await router.isReady()
    const wrapper = mount(RouterRoot, { global: { plugins: [router] } })

    await router.push('/other')
    expect(confirmSpy).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/other')
    wrapper.unmount()
  })

  it('blocks route leave when dirty and user rejects confirmation', async () => {
    const confirmSpy = vi.fn().mockResolvedValue(false)
    const TestComponent = defineComponent({
      setup() {
        const isDirty = ref(true)
        useUnsavedChanges(isDirty, { confirmLeave: confirmSpy })
        return { isDirty }
      },
      template: '<div>Dirty Form</div>',
    })

    const router = createTestRouter(TestComponent)
    await router.push('/')
    await router.isReady()
    const wrapper = mount(RouterRoot, { global: { plugins: [router] } })

    await router.push('/other')
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    // 依然留在原路径
    expect(router.currentRoute.value.path).toBe('/')
    wrapper.unmount()
  })

  it('allows route leave when dirty and user accepts confirmation', async () => {
    const confirmSpy = vi.fn().mockResolvedValue(true)
    const TestComponent = defineComponent({
      setup() {
        const isDirty = ref(true)
        useUnsavedChanges(isDirty, { confirmLeave: confirmSpy })
        return { isDirty }
      },
      template: '<div>Dirty Form</div>',
    })

    const router = createTestRouter(TestComponent)
    await router.push('/')
    await router.isReady()
    const wrapper = mount(RouterRoot, { global: { plugins: [router] } })

    await router.push('/other')
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.path).toBe('/other')
    wrapper.unmount()
  })

  it('prompts only once on same-route query switch, concurrent navigation, and redirect chain', async () => {
    let resolveConfirm!: (ok: boolean) => void
    const confirmSpy = vi.fn().mockImplementation(
      () => new Promise<boolean>((resolve) => { resolveConfirm = resolve }),
    )
    const TabComponent = defineComponent({
      setup() {
        const isDirty = ref(true)
        useUnsavedChanges(isDirty, { confirmLeave: confirmSpy })
        return { isDirty }
      },
      template: '<div>Tab Component</div>',
    })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/admin/content', component: TabComponent },
        { path: '/redirect', redirect: '/other' },
        { path: '/other', component: { template: '<div>Other Page</div>' } },
      ],
    })
    await router.push('/admin/content?tab=unresolved')
    await router.isReady()
    const wrapper = mount(RouterRoot, { global: { plugins: [router] } })

    // 1. 同一路由内切换 query 仅弹窗 1 次；弹窗开启期间再次点击跳转不重复弹窗且被阻塞
    const firstNav = router.push('/admin/content?tab=course')
    await Promise.resolve()
    const duplicateNav = router.push('/other')
    await duplicateNav
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.fullPath).toBe('/admin/content?tab=unresolved')

    resolveConfirm(false)
    await firstNav
    expect(router.currentRoute.value.fullPath).toBe('/admin/content?tab=unresolved')

    // 2. 确认离开且目标路由发生 redirect 时，仍只触发 1 次确认并完成跳转
    confirmSpy.mockClear()
    confirmSpy.mockResolvedValue(true)
    await router.push('/redirect')
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.path).toBe('/other')
    wrapper.unmount()
  })

  it('installs beforeunload listener and removes it on unmount', async () => {
    const addEventSpy = vi.spyOn(window, 'addEventListener')
    const removeEventSpy = vi.spyOn(window, 'removeEventListener')

    const isDirty = ref(true)
    const TestComponent = defineComponent({
      setup() {
        useUnsavedChanges(isDirty)
        return {}
      },
      template: '<div>Unload Component</div>',
    })

    const router = createTestRouter(TestComponent)
    await router.push('/')
    await router.isReady()
    const wrapper = mount(TestComponent, { global: { plugins: [router] } })
    expect(addEventSpy).toHaveBeenCalledWith('beforeunload', expect.any(Function))

    // 触发 beforeunload 事件测试同步 returnValue
    const event = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent
    window.dispatchEvent(event)
    expect(event.defaultPrevented).toBe(true)

    wrapper.unmount()
    expect(removeEventSpy).toHaveBeenCalledWith('beforeunload', expect.any(Function))
  })

  it('useFormBaseline tracks deep changes and resets baseline', () => {
    const form = ref({
      title: '初始标题',
      tags: ['A', 'B'],
      meta: { count: 1 },
    })

    const { isDirty, resetBaseline } = useFormBaseline(() => form.value)
    expect(isDirty()).toBe(false)

    // 修改内部属性
    form.value.title = '新标题'
    expect(isDirty()).toBe(true)

    // 恢复原值
    form.value.title = '初始标题'
    expect(isDirty()).toBe(false)

    // 数组变动
    form.value.tags.push('C')
    expect(isDirty()).toBe(true)

    // 重置 baseline
    resetBaseline()
    expect(isDirty()).toBe(false)
  })

  it('confirmIfDirty helper can be called programmatically for tab switching', async () => {
    let dirtyVal = true
    const confirmSpy = vi.fn().mockImplementation(() => Promise.resolve(false))

    const TestComponent = defineComponent({
      setup() {
        const hook = useUnsavedChanges(() => dirtyVal, { confirmLeave: confirmSpy })
        return { hook }
      },
      template: '<div>Tab Component</div>',
    })

    const router = createTestRouter(TestComponent)
    await router.push('/')
    await router.isReady()
    const wrapper = mount(TestComponent, { global: { plugins: [router] } })
    const canLeaveRejected = await wrapper.vm.hook.confirmIfDirty()
    expect(canLeaveRejected).toBe(false)
    expect(confirmSpy).toHaveBeenCalled()

    // 设为 clean 状态
    dirtyVal = false
    confirmSpy.mockClear()
    const canLeaveAllowed = await wrapper.vm.hook.confirmIfDirty()
    expect(canLeaveAllowed).toBe(true)
    expect(confirmSpy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('skips route and beforeunload interception while deactivated inside KeepAlive and resumes on reactivate', async () => {
    const confirmSpy = vi.fn().mockResolvedValue(false)
    const activeTab = ref<'dirty' | 'other'>('dirty')
    const DirtyPanel = defineComponent({
      name: 'DirtyPanel',
      setup() {
        const isDirty = ref(true)
        useUnsavedChanges(isDirty, { confirmLeave: confirmSpy })
        return {}
      },
      template: '<div>Dirty Cached Panel</div>',
    })
    const OtherPanel = defineComponent({
      name: 'OtherPanel',
      template: '<div>Other Panel</div>',
    })
    const Host = defineComponent({
      components: { KeepAlive, DirtyPanel, OtherPanel },
      setup() {
        return { activeTab }
      },
      template: '<div><KeepAlive><component :is="activeTab === \'dirty\' ? \'DirtyPanel\' : \'OtherPanel\'" /></KeepAlive><router-view /></div>',
    })

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: { template: '<div>Home</div>' } },
        { path: '/other', component: { template: '<div>Other Route</div>' } },
      ],
    })
    await router.push('/')
    await router.isReady()
    const wrapper = mount(Host, { global: { plugins: [router] } })

    // 激活态下应正常拦截路由离开与刷新
    await router.push('/other')
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.path).toBe('/')

    // 切换到 KeepAlive 缓存中的另一页签，失活后不再幽灵拦截
    activeTab.value = 'other'
    await nextTick()
    confirmSpy.mockClear()
    const unloadEvent = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent
    window.dispatchEvent(unloadEvent)
    expect(unloadEvent.defaultPrevented).toBe(false)

    await router.push('/other')
    expect(confirmSpy).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/other')

    // 重新切回激活态后恢复拦截
    activeTab.value = 'dirty'
    await nextTick()
    await router.push('/')
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.path).toBe('/other')
    wrapper.unmount()
  })

  it('prefers registered global async confirm handler over window.confirm', async () => {
    const windowConfirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const globalHandler = vi.fn().mockResolvedValue(true)
    registerGlobalUnsavedConfirm(globalHandler)

    const TestComponent = defineComponent({
      setup() {
        useUnsavedChanges(ref(true), { message: '草稿未保存' })
        return {}
      },
      template: '<div>Global Confirm Form</div>',
    })

    const router = createTestRouter(TestComponent)
    await router.push('/')
    await router.isReady()
    const wrapper = mount(RouterRoot, { global: { plugins: [router] } })

    await router.push('/other')
    expect(globalHandler).toHaveBeenCalledWith('草稿未保存')
    expect(windowConfirmSpy).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/other')
    wrapper.unmount()
  })
})
