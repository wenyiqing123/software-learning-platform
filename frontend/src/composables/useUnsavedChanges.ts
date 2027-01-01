import { computed, onActivated, onBeforeUnmount, onDeactivated, unref, type Ref } from 'vue'
import { useRouter } from 'vue-router'

export type DirtySource = Ref<boolean> | (() => boolean) | boolean
export type UnsavedConfirmHandler = (message: string) => Promise<boolean> | boolean

export interface UnsavedChangesOptions {
  confirmLeave?: () => Promise<boolean> | boolean
  message?: string
}

let globalUnsavedConfirm: UnsavedConfirmHandler | null = null

export function registerGlobalUnsavedConfirm(handler: UnsavedConfirmHandler | null) {
  globalUnsavedConfirm = handler
}

export function useUnsavedChanges(
  isDirtySource: DirtySource,
  options: UnsavedChangesOptions = {},
) {
  const defaultMessage = '您有未保存的修改，确定要离开吗？未保存的内容将会丢失。'
  const confirmLeave = options.confirmLeave ?? (() => {
    const message = options.message || defaultMessage
    if (globalUnsavedConfirm) {
      return globalUnsavedConfirm(message)
    }
    return window.confirm(message)
  })

  // KeepAlive 缓存失活期间暂停拦截，防止隐藏页签幽灵阻止其他页面跳转
  let isComponentActive = true
  try {
    onActivated(() => {
      isComponentActive = true
    })
    onDeactivated(() => {
      isComponentActive = false
    })
  } catch {
    // 非组件 setup 上下文忽略生命周期钩子
  }

  function checkDirty(): boolean {
    if (typeof isDirtySource === 'function') {
      return Boolean(isDirtySource())
    }
    return Boolean(unref(isDirtySource))
  }

  // 1. 浏览器原生关闭/刷新拦截（必须为纯同步处理，禁止异步弹窗）
  function handleBeforeUnload(event: BeforeUnloadEvent) {
    if (!isComponentActive) return
    if (checkDirty()) {
      event.preventDefault()
      event.returnValue = options.message || defaultMessage
      return event.returnValue
    }
  }

  if (typeof window !== 'undefined') {
    window.addEventListener('beforeunload', handleBeforeUnload)
    onBeforeUnmount(() => {
      window.removeEventListener('beforeunload', handleBeforeUnload)
    })
  }

  // 2. Vue Router 路由切换拦截
  // 仅使用单个 router.beforeEach 守卫，同时覆盖跨路由离开与同路由 query/Tab 切换，避免与 onBeforeRouteLeave 双重触发
  let leaveGuardActive = false
  let approvedFromFullPath: string | null = null

  try {
    const router = useRouter()
    if (router && typeof router.beforeEach === 'function') {
      const removeBeforeEach = router.beforeEach(async (to, from) => {
        if (!isComponentActive) return true
        if (to.fullPath === from.fullPath) return true
        if (approvedFromFullPath !== null && from.fullPath === approvedFromFullPath) return true
        if (leaveGuardActive) return false
        if (!checkDirty()) return true
        leaveGuardActive = true
        try {
          const ok = await confirmLeave()
          if (ok) {
            approvedFromFullPath = from.fullPath
            return true
          }
          return false
        } finally {
          leaveGuardActive = false
        }
      })
      const removeAfterEach = typeof router.afterEach === 'function'
        ? router.afterEach(() => {
            approvedFromFullPath = null
          })
        : null
      const removeOnError = typeof router.onError === 'function'
        ? router.onError(() => {
            approvedFromFullPath = null
          })
        : null
      onBeforeUnmount(() => {
        approvedFromFullPath = null
        removeBeforeEach()
        removeAfterEach?.()
        removeOnError?.()
      })
    }
  } catch {
    // 非 router 上下文忽略
  }

  // 3. 手动离开检查（供组件内部切换 Tab 或选项时复用）
  async function confirmIfDirty(): Promise<boolean> {
    if (!checkDirty()) return true
    const ok = await confirmLeave()
    return Boolean(ok)
  }

  return {
    isDirty: computed(() => checkDirty()),
    confirmIfDirty,
  }
}

/**
 * 辅助表单深度快照 baseline 与 dirty 状态判断
 */
export function useFormBaseline<T extends Record<string, any>>(getValues: (() => T) | Ref<T>) {
  const read = () => (typeof getValues === 'function' ? getValues() : unref(getValues))
  let baseline = JSON.stringify(read())

  const isDirty = () => JSON.stringify(read()) !== baseline

  const resetBaseline = (custom?: T) => {
    baseline = JSON.stringify(custom ?? read())
  }

  return {
    isDirty,
    resetBaseline,
  }
}
