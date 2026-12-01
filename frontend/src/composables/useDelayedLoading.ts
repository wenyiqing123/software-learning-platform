import { computed, onScopeDispose, readonly, ref, toValue, watch, type MaybeRefOrGetter, type Ref } from 'vue'

export interface UseDelayedLoadingOptions {
  /** 延迟显示加载态的阈值（毫秒）。在此时长内返回的数据不闪烁骨架屏，默认 150ms。 */
  delayMs?: number
  /** 一旦显示加载态后保持的最短展示时长（毫秒），避免一闪而逝，默认 220ms。 */
  minDisplayMs?: number
}

export interface DelayedLoadingState {
  /** 经过防频闪延迟与最短展示窗口裁剪后，实际是否应显示骨架/Loading */
  showLoading: Readonly<Ref<boolean>>
  /** 原始异步请求是否仍在进行中 */
  isPending: Readonly<Ref<boolean>>
  /** 请求已结束、正处于最短展示时长收尾窗口中 */
  isSettling: Readonly<Ref<boolean>>
  /** 至少完成过一次从 pending 到完成（或初始非 loading）的周期，便于区分冷启动与后台刷新 */
  hasSettledOnce: Readonly<Ref<boolean>>
}

/**
 * 防“快响应频闪”加载状态控制器（Delayed Loading + Minimum Display Window）。
 *
 * 1. 若请求在 delayMs（默认 150ms）内完成，showLoading 始终为 false，绝不闪现一帧骨架屏。
 * 2. 若超过 delayMs 仍未完成，showLoading 转为 true 并记录显现时间戳。
 * 3. 若已显示骨架屏，即使随后请求立即返回，也会补足 minDisplayMs（默认 220ms）再平滑切出。
 */
export function useDelayedLoading(
  loadingSource: MaybeRefOrGetter<boolean>,
  options: UseDelayedLoadingOptions = {},
): DelayedLoadingState {
  const delayMs = Math.max(0, options.delayMs ?? 150)
  const minDisplayMs = Math.max(0, options.minDisplayMs ?? 220)

  const initialPending = Boolean(toValue(loadingSource))
  const isPending = ref(initialPending)
  const showLoading = ref(initialPending && delayMs === 0)
  const isSettling = ref(false)
  const hasSettledOnce = ref(!initialPending)

  let shownAt = showLoading.value ? Date.now() : 0
  let delayTimer: ReturnType<typeof setTimeout> | null = null
  let minDisplayTimer: ReturnType<typeof setTimeout> | null = null

  function clearDelayTimer() {
    if (delayTimer !== null) {
      clearTimeout(delayTimer)
      delayTimer = null
    }
  }

  function clearMinDisplayTimer() {
    if (minDisplayTimer !== null) {
      clearTimeout(minDisplayTimer)
      minDisplayTimer = null
    }
  }

  function enterVisibleLoading() {
    clearDelayTimer()
    clearMinDisplayTimer()
    isSettling.value = false
    showLoading.value = true
    shownAt = Date.now()
  }

  function handleStart() {
    isPending.value = true
    isSettling.value = false
    clearMinDisplayTimer()

    if (showLoading.value) {
      return
    }
    if (delayMs <= 0) {
      enterVisibleLoading()
      return
    }
    clearDelayTimer()
    delayTimer = setTimeout(() => {
      delayTimer = null
      if (isPending.value) {
        enterVisibleLoading()
      }
    }, delayMs)
  }

  function handleStop() {
    isPending.value = false
    clearDelayTimer()

    if (!showLoading.value) {
      hasSettledOnce.value = true
      isSettling.value = false
      return
    }

    const elapsed = Date.now() - shownAt
    const remaining = minDisplayMs - elapsed
    if (remaining <= 0) {
      showLoading.value = false
      isSettling.value = false
      hasSettledOnce.value = true
      return
    }

    isSettling.value = true
    clearMinDisplayTimer()
    minDisplayTimer = setTimeout(() => {
      minDisplayTimer = null
      if (!isPending.value) {
        showLoading.value = false
        isSettling.value = false
        hasSettledOnce.value = true
      }
    }, remaining)
  }

  if (initialPending) {
    handleStart()
  }

  watch(
    () => Boolean(toValue(loadingSource)),
    (next, prev) => {
      if (next === prev) return
      if (next) {
        handleStart()
      } else {
        handleStop()
      }
    },
    { flush: 'sync' },
  )

  onScopeDispose(() => {
    clearDelayTimer()
    clearMinDisplayTimer()
  })

  return {
    showLoading: readonly(showLoading),
    isPending: computed(() => isPending.value),
    isSettling: readonly(isSettling),
    hasSettledOnce: readonly(hasSettledOnce),
  }
}
