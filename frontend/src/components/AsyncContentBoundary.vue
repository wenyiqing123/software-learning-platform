<script setup lang="ts">
import { computed } from 'vue'
import FeedbackState from './FeedbackState.vue'
import ContentSkeleton, { type SkeletonVariant } from './ContentSkeleton.vue'
import SkeletonCrossfade from './SkeletonCrossfade.vue'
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
  /** 骨架到真实内容的交叉淡入时长（毫秒） */
  crossfadeMs?: number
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
  crossfadeMs: 240,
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

const { showLoading: showRefreshBar } = useDelayedLoading(
  () => props.loading && props.hasData,
  {
    delayMs: Math.min(props.delayMs, 120),
    minDisplayMs: 180,
  },
)

const isColdLoading = computed(() => props.loading && !props.hasData && !props.error)
const hasResolvedBody = computed(() => props.hasData || Boolean(props.error) || Boolean(props.empty))
</script>

<template>
  <div class="async-boundary">
    <SkeletonCrossfade
      :loading="isColdLoading"
      :has-content="hasResolvedBody"
      :delay-ms="delayMs"
      :min-display-ms="minDisplayMs"
      :crossfade-ms="crossfadeMs"
      :min-height="minHeight"
      :label="loadingTitle"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton
          :variant="skeleton"
          :rows="skeletonRows"
          :delay-ms="0"
          :exiting="exiting"
          :label="loadingTitle"
        />
      </template>

      <template v-if="hasData">
        <div v-if="showRefreshBar" class="async-boundary-bar" aria-hidden="true"></div>
        <div
          class="async-boundary-content"
          :class="{ 'is-refreshing': showRefreshBar }"
          :aria-busy="loading && hasData"
        >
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
        v-else-if="empty"
        :empty="true"
        :empty-title="emptyTitle"
        :empty-text="emptyText"
        :empty-action-label="emptyActionLabel"
        @action="emit('action')"
      />

      <slot v-else />
    </SkeletonCrossfade>
  </div>
</template>
