<script setup lang="ts">
import { computed } from 'vue'
import FeedbackState from './FeedbackState.vue'
import { type SkeletonVariant } from './ContentSkeleton.vue'
import { useDelayedLoading } from '../composables/useDelayedLoading'

const props = withDefaults(defineProps<{
  /** 当前请求是否处于加载中 */
  loading: boolean
  /** 业务数据是否已就绪（有数据时优先保留旧内容进行 SWR 平滑刷新） */
  hasData: boolean
  /** 错误文案 */
  error?: string
  /** 是否为空状态 */
  empty?: boolean
  /** 加载骨架类型 */
  skeleton?: SkeletonVariant
  skeletonRows?: number
  /** 延迟显现加载态时间（毫秒） */
  delayMs?: number
  /** 加载态显示后保持的最短时长（毫秒） */
  minDisplayMs?: number
  /** 冷加载等待期的最小占位高度 */
  minHeight?: string
  loadingTitle?: string
  loadingText?: string
  errorTitle?: string
  emptyTitle?: string
  emptyText?: string
  retryLabel?: string
  emptyActionLabel?: string
}>(), {
  error: '',
  empty: false,
  skeleton: 'cards',
  skeletonRows: 3,
  delayMs: 150,
  minDisplayMs: 220,
  minHeight: '180px',
  loadingTitle: '正在加载',
  loadingText: '正在读取真实学习数据，请稍候。',
  errorTitle: '暂时无法完成请求',
  emptyTitle: '这里还没有内容',
  emptyText: '完成一次学习操作后，这里会显示相关记录。',
  retryLabel: '重试',
  emptyActionLabel: '',
})

const emit = defineEmits<{ retry: []; action: [] }>()

const { showLoading } = useDelayedLoading(() => props.loading && !props.hasData, {
  delayMs: props.delayMs,
  minDisplayMs: props.minDisplayMs,
})

const isBackgroundRefreshing = computed(() => props.loading && props.hasData)
</script>

<template>
  <div class="async-boundary">
    <template v-if="hasData">
      <div v-if="isBackgroundRefreshing" class="async-boundary-bar" aria-hidden="true"></div>
      <div class="async-boundary-content" :class="{ 'is-refreshing': isBackgroundRefreshing }" :aria-busy="isBackgroundRefreshing">
        <slot />
      </div>
    </template>

    <FeedbackState
      v-else-if="error"
      :error="error"
      :error-title="errorTitle"
      :retry-label="retryLabel"
      @retry="emit('retry')"
    />

    <FeedbackState
      v-else-if="showLoading"
      :loading="true"
      :skeleton="skeleton"
      :skeleton-rows="skeletonRows"
      :delay-ms="0"
      :loading-title="loadingTitle"
      :loading-text="loadingText"
    />

    <div
      v-else-if="loading"
      class="feedback-state-placeholder"
      :style="minHeight ? { minHeight } : undefined"
      role="status"
      aria-busy="true"
      :aria-label="loadingTitle"
    ></div>

    <FeedbackState
      v-else-if="empty"
      :empty="true"
      :empty-title="emptyTitle"
      :empty-text="emptyText"
      :empty-action-label="emptyActionLabel"
      @action="emit('action')"
    />

    <slot v-else />
  </div>
</template>
