import { ref, watch, type Ref } from 'vue'

export type DeckViewMode = 'deck' | 'list'

function readStoredViewMode(storageKey: string, defaultMode: DeckViewMode): DeckViewMode {
  if (typeof window === 'undefined') return defaultMode
  try {
    const raw = window.localStorage.getItem(storageKey)
    if (raw === 'deck' || raw === 'list') return raw
  } catch {
    // 忽略隐私模式或禁用本地存储时的读取异常
  }
  return defaultMode
}

function writeStoredViewMode(storageKey: string, mode: DeckViewMode) {
  if (typeof window === 'undefined') return
  try {
    window.localStorage.setItem(storageKey, mode)
  } catch {
    // 忽略隐私模式或禁用本地存储时的写入异常
  }
}

/**
 * 持久化记住长列表页面的“滚轮聚焦 / 全部列表”视图选择
 */
export function useDeckViewMode(
  storageKey: string,
  defaultMode: DeckViewMode,
): { viewMode: Ref<DeckViewMode>; setViewMode: (next: DeckViewMode) => void } {
  const viewMode = ref<DeckViewMode>(readStoredViewMode(storageKey, defaultMode))

  const setViewMode = (next: DeckViewMode) => {
    viewMode.value = next
  }

  watch(viewMode, (next) => {
    writeStoredViewMode(storageKey, next)
  })

  return { viewMode, setViewMode }
}
