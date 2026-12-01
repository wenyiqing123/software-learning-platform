<script setup lang="ts">
import { computed } from 'vue'
import { CircleAlert, Inbox, LoaderCircle } from '@lucide/vue'
import ContentSkeleton, { type SkeletonVariant } from './ContentSkeleton.vue'
import { useDelayedLoading } from '../composables/useDelayedLoading'

const props = withDefaults(defineProps<{
  loading?: boolean
  error?: string
  empty?: boolean
  skeleton?: SkeletonVariant
  skeletonRows?: number
  /** 防快响应频闪延迟（毫秒）；设为 0 时立即显示 */
  delayMs?: number
  /** 加载态显现后的最短停留时间（毫秒） */
  minDisplayMs?: number
  /** 延迟等待期间保留的最小高度，防止布局跳动 */
  minHeight?: string
  loadingTitle?: string
  loadingText?: string
  errorTitle?: string
  emptyTitle?: string
  emptyText?: string
  retryLabel?: string
  emptyActionLabel?: string
}>(), {
  loading: false,
  error: '',
  empty: false,
  skeleton: undefined,
  skeletonRows: 3,
  delayMs: 0,
  minDisplayMs: undefined,
  minHeight: '',
  loadingTitle: '正在加载',
  loadingText: '正在读取真实学习数据，请稍候。',
  errorTitle: '暂时无法完成请求',
  emptyTitle: '这里还没有内容',
  emptyText: '完成一次学习操作后，这里会显示相关记录。',
  retryLabel: '重试',
  emptyActionLabel: '',
})

const emit = defineEmits<{ retry: []; action: [] }>()

const effectiveMinDisplayMs = props.minDisplayMs ?? (props.delayMs > 0 ? 220 : 0)
const { showLoading } = useDelayedLoading(() => Boolean(props.loading), {
  delayMs: props.delayMs,
  minDisplayMs: effectiveMinDisplayMs,
})
const shouldShowLoading = computed(() => (props.delayMs > 0 ? showLoading.value : Boolean(props.loading)))
</script>

<template>
  <ContentSkeleton v-if="shouldShowLoading && skeleton" :variant="skeleton" :rows="skeletonRows" :delay-ms="0" :label="loadingTitle" />
  <section v-else-if="shouldShowLoading" class="feedback-state feedback-loading" role="status" aria-live="polite">
    <LoaderCircle class="feedback-icon feedback-spin" :size="24" />
    <strong>{{ loadingTitle }}</strong>
    <span>{{ loadingText }}</span>
  </section>
  <div
    v-else-if="loading"
    class="feedback-state-placeholder"
    :style="minHeight ? { minHeight } : undefined"
    role="status"
    aria-busy="true"
    :aria-label="loadingTitle"
  ></div>
  <section v-else-if="error" class="feedback-state feedback-error" role="alert">
    <CircleAlert class="feedback-icon" :size="24" />
    <strong>{{ errorTitle }}</strong>
    <span>{{ error }}</span>
    <button class="button button-outline button-small" type="button" @click="emit('retry')">{{ retryLabel }}</button>
  </section>
  <section v-else-if="empty" class="feedback-state feedback-empty" role="status">
    <Inbox class="feedback-icon" :size="24" />
    <strong>{{ emptyTitle }}</strong>
    <span>{{ emptyText }}</span>
    <button v-if="emptyActionLabel" class="button button-outline button-small" type="button" @click="emit('action')">{{ emptyActionLabel }}</button>
  </section>
  <slot v-else />
</template>

<style scoped>
.feedback-state {
  min-width: 0;
  overflow-wrap: anywhere;
}

@media (max-width: 620px) {
  .feedback-state {
    padding: 24px var(--card-padding);
  }
}
</style>
