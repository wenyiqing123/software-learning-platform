<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Box, Expand, LocateFixed, Minimize2, Network, RotateCcw, Search } from '@lucide/vue'
import { useDelayedLoading } from '../composables/useDelayedLoading'
import BlurReveal from './BlurReveal.vue'
import ContentSkeleton, { type SkeletonVariant } from './ContentSkeleton.vue'
import { vFloatingDock } from '../directives/vFloatingDock'

const props = withDefaults(defineProps<{
  title: string
  description?: string
  mode?: '2d' | '3d'
  status?: string
  loading?: boolean
  loadingLabel?: string
  skeletonVariant?: SkeletonVariant
  revealKey?: string | number
  blurReveal?: boolean
  error?: string
  unavailable?: boolean
  empty?: boolean
  searchable?: boolean
  searchValue?: string
  searchPlaceholder?: string
}>(), {
  mode: '2d',
  description: '',
  status: 'G6 2D',
  loading: false,
  loadingLabel: '正在加载可视化数据',
  skeletonVariant: 'graph-canvas',
  revealKey: 0,
  blurReveal: true,
  error: '',
  unavailable: false,
  empty: false,
  searchable: false,
  searchValue: '',
  searchPlaceholder: '搜索节点',
})

const emit = defineEmits<{
  retry: []
  reset: []
  'mode-change': [mode: '2d' | '3d']
  search: [value: string]
  focus: []
  'fullscreen-change': [fullscreen: boolean]
}>()

const viewport = ref<HTMLElement | null>(null)
const { showLoading: showDelayedLoading } = useDelayedLoading(() => Boolean(props.loading), {
  delayMs: 140,
  minDisplayMs: 220,
})
const skeletonMounted = ref(false)
const skeletonExiting = ref(false)
let skeletonExitTimer: ReturnType<typeof setTimeout> | null = null

function clearSkeletonTimer() {
  if (skeletonExitTimer !== null) {
    clearTimeout(skeletonExitTimer)
    skeletonExitTimer = null
  }
}

watch(
  [showDelayedLoading, () => Boolean(props.loading)],
  ([showSkel, rawLoading]) => {
    clearSkeletonTimer()
    if (showSkel) {
      skeletonMounted.value = true
      skeletonExiting.value = false
      return
    }
    if (!rawLoading && skeletonMounted.value) {
      skeletonExiting.value = true
      skeletonExitTimer = setTimeout(() => {
        skeletonExitTimer = null
        skeletonMounted.value = false
        skeletonExiting.value = false
      }, 220)
    }
  },
  { flush: 'sync' },
)

const hasFeedbackState = computed(() => Boolean(skeletonMounted.value || props.error || props.unavailable || props.empty))
const canRevealCanvas = computed(() =>
  Boolean(props.blurReveal && !props.loading && !props.error && !props.unavailable && !props.empty),
)
const isFullscreen = ref(false)
const usedNativeFullscreen = ref(false)

async function enterFullscreen() {
  if (!viewport.value) return
  if (typeof viewport.value.requestFullscreen === 'function') {
    try {
      await viewport.value.requestFullscreen()
      usedNativeFullscreen.value = true
      isFullscreen.value = true
      return
    } catch {
      // 浏览器禁用或无头环境下平滑回退至页内固定全屏
    }
  }
  usedNativeFullscreen.value = false
  isFullscreen.value = true
}

async function exitFullscreen() {
  if (document.fullscreenElement) {
    try {
      await document.exitFullscreen()
    } catch {
      // 忽略退出全屏异常，直接复位组件状态
    }
  }
  usedNativeFullscreen.value = false
  isFullscreen.value = false
}

async function toggleFullscreen() {
  if (!viewport.value) return
  if (isFullscreen.value || document.fullscreenElement === viewport.value) await exitFullscreen()
  else await enterFullscreen()
}

function handleFullscreenChange() {
  if (!viewport.value) return
  const active = document.fullscreenElement === viewport.value
  if (active) {
    usedNativeFullscreen.value = true
    isFullscreen.value = true
  } else if (usedNativeFullscreen.value) {
    usedNativeFullscreen.value = false
    isFullscreen.value = false
  }
}

function handleKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && isFullscreen.value && !document.fullscreenElement) {
    isFullscreen.value = false
  }
}

watch(isFullscreen, (next) => {
  emit('fullscreen-change', next)
})

onMounted(() => {
  document.addEventListener('fullscreenchange', handleFullscreenChange)
  document.addEventListener('keydown', handleKeydown)
})

onBeforeUnmount(() => {
  clearSkeletonTimer()
  document.removeEventListener('fullscreenchange', handleFullscreenChange)
  document.removeEventListener('keydown', handleKeydown)
  if (viewport.value && document.fullscreenElement === viewport.value) {
    void document.exitFullscreen?.().catch(() => {})
  }
})
</script>

<template>
  <section ref="viewport" class="visualization-viewport" :class="{ 'is-fullscreen': isFullscreen }">
    <header class="visualization-toolbar">
      <div class="visualization-heading">
        <span class="visualization-mark"><Network :size="17" /></span>
        <div>
          <div class="visualization-title-row"><strong>{{ title }}</strong><span class="viz-status-pill">{{ status }}</span></div>
          <p v-if="description">{{ description }}</p>
        </div>
      </div>
      <div v-if="searchable" class="visualization-search"><Search :size="14" /><input :value="searchValue" :placeholder="searchPlaceholder" aria-label="搜索图谱节点" @input="emit('search', ($event.target as HTMLInputElement).value)" @keydown.enter.prevent="emit('search', ($event.target as HTMLInputElement).value)" /></div>
      <div v-floating-dock="{ itemSelector: '.viz-tool-btn', variant: 'icon', expandContainer: false, maxScale: 1.18, maxLiftPx: 4, radiusPx: 92, maxMarginBonusPx: 2.5, maxTotalExpandPx: 14, selectionMode: 'reactive', singleRowScroll: false }" class="visualization-actions" aria-label="图谱工具">
        <button type="button" class="viz-tool-btn" :class="{ active: mode === '2d' }" title="2D 图谱" aria-label="2D 图谱" :aria-pressed="mode === '2d'" @click="emit('mode-change', '2d')"><Network :size="15" /></button>
        <button type="button" class="viz-tool-btn" :class="{ active: mode === '3d' }" title="Three.js 3D 图谱" aria-label="3D 图谱" :aria-pressed="mode === '3d'" @click="emit('mode-change', '3d')"><Box :size="15" /></button>
        <button type="button" class="viz-tool-btn" title="重置视图" aria-label="重置视图" @click="emit('reset')"><RotateCcw :size="15" /></button>
        <button type="button" class="viz-tool-btn" title="居中当前节点" aria-label="居中当前节点" @click="emit('focus')"><LocateFixed :size="15" /></button>
        <button type="button" class="viz-tool-btn" :class="{ active: isFullscreen }" :title="isFullscreen ? '退出全屏' : '全屏图谱'" :aria-label="isFullscreen ? '退出全屏' : '全屏图谱'" :aria-pressed="isFullscreen" @click="toggleFullscreen"><Minimize2 v-if="isFullscreen" :size="15" /><Expand v-else :size="15" /></button>
      </div>
    </header>
    <div class="visualization-stage" :class="{ 'has-feedback': hasFeedbackState }">
      <BlurReveal
        class="visualization-canvas-reveal"
        :active="canRevealCanvas"
        :reveal-key="revealKey"
        :blur-px="14"
        :duration-ms="700"
        clip-mode="always"
      >
        <slot :fullscreen="isFullscreen" />
      </BlurReveal>
      <div
        v-if="skeletonMounted"
        class="visualization-skeleton-overlay"
        :class="{ 'is-exiting': skeletonExiting }"
        data-testid="visualization-skeleton-overlay"
      >
        <ContentSkeleton :variant="skeletonVariant" :delay-ms="0" :exiting="skeletonExiting" :label="loadingLabel" />
      </div>
      <div v-else-if="error && !loading" class="visualization-state visualization-error" role="alert"><Network :size="26" /><strong>可视化数据暂时不可用</strong><span>{{ error }}</span><button type="button" class="viz-retry-btn is-primary" aria-label="重试图谱" @click="emit('retry')">重新连接</button></div>
      <div v-else-if="unavailable && !loading" class="visualization-state visualization-error" role="status"><Network :size="26" /><strong>等待知识服务连接</strong><span>图谱暂未返回数据，恢复连接后才能查看真实知识关系。</span><button type="button" class="viz-retry-btn" aria-label="重试图谱" @click="emit('retry')">检查连接</button></div>
      <div v-else-if="empty && !loading" class="visualization-state" role="status"><Network :size="26" /><strong>暂无可显示的知识关系</strong><span>尝试搜索其他课程概念或调整筛选条件。</span></div>
    </div>
    <footer v-if="$slots.footer" class="visualization-footer"><slot name="footer" :fullscreen="isFullscreen" /></footer>
    <div v-if="isFullscreen && $slots.overlay" class="visualization-overlay"><slot name="overlay" :fullscreen="isFullscreen" /></div>
  </section>
</template>

<style scoped>
.visualization-viewport{position:relative;display:grid;grid-template-rows:auto minmax(0,1fr);grid-auto-rows:auto;min-width:0;overflow:hidden;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-xs)}
.visualization-viewport.is-fullscreen,.visualization-viewport:fullscreen{position:fixed;inset:0;z-index:var(--z-fullscreen);display:block;width:100%;height:100vh;height:100dvh;border:0;border-radius:0;box-shadow:none;background:var(--surface-soft)}
.visualization-toolbar{position:relative;z-index:2;display:flex;flex-wrap:wrap;align-items:center;gap:8px 10px;padding:12px 14px;border-bottom:1px solid var(--border-soft)}
.visualization-viewport.is-fullscreen .visualization-toolbar,.visualization-viewport:fullscreen .visualization-toolbar{position:absolute;top:16px;left:16px;right:16px;z-index:4;padding:0;border-bottom:0;align-items:flex-start;justify-content:space-between;gap:12px;pointer-events:none}
.visualization-heading,.visualization-title-row,.visualization-actions,.visualization-search{display:flex;align-items:center;gap:8px}
.visualization-heading{flex:3 1 298px;min-width:0}
.visualization-heading>div{min-width:0;overflow-wrap:anywhere}
.visualization-viewport.is-fullscreen .visualization-heading,.visualization-viewport:fullscreen .visualization-heading{flex:0 1 auto;max-width:min(560px,calc(100vw - 32px));padding:12px 16px;background:color-mix(in srgb,var(--surface) 88%,transparent);backdrop-filter:blur(12px);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-sm);pointer-events:auto}
.visualization-mark{display:grid;place-items:center;flex:0 0 32px;height:32px;color:var(--accent);background:var(--accent-soft);border-radius:var(--radius-sm)}
.visualization-title-row{flex-wrap:wrap;font-size:var(--fs-body)}
.visualization-heading p{margin:3px 0 0;color:var(--text-muted);font-size:var(--fs-caption);line-height:1.5;overflow-wrap:anywhere}
.visualization-search{flex:0.55 3 114px;max-width:168px;flex-wrap:nowrap;min-width:0;min-height:36px;padding:0 9px;color:var(--text-muted);background:var(--surface-soft);border:1px solid var(--border-default);border-radius:var(--radius-sm);transition:border-color var(--motion),box-shadow var(--motion)}
.visualization-search:hover{border-color:var(--border-strong)}
.visualization-search:focus-within{border-color:var(--border-focus);box-shadow:var(--focus-ring);outline:2px solid transparent;outline-offset:0}
.visualization-search>svg{flex:none;pointer-events:none}
.visualization-viewport.is-fullscreen .visualization-search,.visualization-viewport:fullscreen .visualization-search{flex:0 1 260px;max-width:100%;min-height:46px;background:color-mix(in srgb,var(--surface) 92%,transparent);backdrop-filter:blur(12px);box-shadow:var(--shadow-sm);pointer-events:auto}
.visualization-search input{flex:1 1 auto;width:auto;min-width:0;min-height:34px;padding:0;border:0;border-radius:0;outline:0;background:transparent;box-shadow:none;color:var(--text);font-size:var(--fs-small)}
.visualization-search input:is(:hover,:focus,:focus-visible,:-moz-ui-invalid){border:0;outline:0;box-shadow:none;background:transparent}
.visualization-search input:is(:autofill,:-webkit-autofill,:-webkit-autofill:hover,:-webkit-autofill:focus){-webkit-text-fill-color:var(--text);-webkit-box-shadow:0 0 0 1000px var(--surface-soft) inset;box-shadow:0 0 0 1000px var(--surface-soft) inset;caret-color:var(--text)}
.visualization-viewport.is-fullscreen .visualization-search input:is(:autofill,:-webkit-autofill,:-webkit-autofill:hover,:-webkit-autofill:focus),.visualization-viewport:fullscreen .visualization-search input:is(:autofill,:-webkit-autofill,:-webkit-autofill:hover,:-webkit-autofill:focus){-webkit-box-shadow:0 0 0 1000px var(--surface) inset;box-shadow:0 0 0 1000px var(--surface) inset}
.visualization-actions{flex:none;justify-content:center;flex-wrap:nowrap;gap:5px;padding:4px 10px;background:var(--surface-tint);border-radius:var(--radius-sm)}
.visualization-viewport.is-fullscreen .visualization-actions,.visualization-viewport:fullscreen .visualization-actions{margin-left:auto;background:color-mix(in srgb,var(--surface) 90%,transparent);backdrop-filter:blur(12px);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-sm);pointer-events:auto}
.viz-status-pill{display:inline-flex;align-items:center;padding:2px 8px;border:1px solid var(--border-default);border-radius:var(--radius-xs);background:var(--surface-soft);color:var(--text-muted);font-size:var(--fs-caption);line-height:1.4;font-weight:500}
.viz-retry-btn{display:inline-flex;align-items:center;justify-content:center;min-height:30px;padding:0 12px;border:1px solid var(--border-default);border-radius:var(--radius-sm);background:var(--surface);color:var(--text);font-size:var(--fs-caption);font-weight:600;cursor:pointer;transition:border-color var(--motion),background-color var(--motion),color var(--motion)}
.viz-retry-btn:hover{border-color:var(--border-focus);color:var(--accent-strong)}
.viz-retry-btn.is-primary{border-color:var(--accent);background:var(--accent-soft);color:var(--accent-strong)}
.visualization-actions .viz-tool-btn{display:grid;place-items:center;width:36px;height:36px;padding:0;margin:0;color:var(--text-muted);background:transparent;border:1px solid transparent;border-radius:var(--radius-sm);cursor:pointer;transition:color var(--motion),background-color var(--motion),border-color var(--motion),box-shadow var(--motion)}
.visualization-actions .viz-tool-btn:hover{color:var(--dock-selected-text);background:var(--surface);box-shadow:var(--shadow-xs)}
.visualization-actions .viz-tool-btn[aria-pressed=true],.visualization-actions .viz-tool-btn.active{color:var(--dock-selected-text);background:var(--dock-selected-bg);border-color:var(--dock-selected-border);box-shadow:var(--dock-selected-ring)}
.visualization-actions .viz-tool-btn:focus-visible{outline:none;box-shadow:var(--focus-ring)}
.visualization-stage{position:relative;display:grid;grid-template-rows:minmax(0,1fr);isolation:isolate;min-height:390px;background:var(--surface-soft) radial-gradient(var(--border-default) 1px,transparent 1px) 0 0 / 20px 20px}
.visualization-viewport.is-fullscreen .visualization-stage,.visualization-viewport:fullscreen .visualization-stage{position:absolute;inset:0;width:100%;height:100%;min-height:100%;z-index:0}
.visualization-stage > :slotted(*){width:100%;height:100%;min-width:0}
.visualization-canvas-reveal{width:100%;height:100%;min-width:0;min-height:inherit}
.visualization-canvas-reveal :deep(> *){width:100%;height:100%;min-width:0}
.visualization-viewport.is-fullscreen .visualization-stage > :slotted(*),.visualization-viewport:fullscreen .visualization-stage > :slotted(*),.visualization-viewport.is-fullscreen .visualization-canvas-reveal,.visualization-viewport:fullscreen .visualization-canvas-reveal,.visualization-viewport.is-fullscreen .visualization-canvas-reveal :deep(> *),.visualization-viewport:fullscreen .visualization-canvas-reveal :deep(> *){width:100%;height:100%;min-height:100%}
.visualization-skeleton-overlay{position:absolute;inset:0;z-index:3;display:grid;background:var(--surface-soft);opacity:1;transition:opacity 220ms var(--ease-out-expo,cubic-bezier(0.22,1,0.36,1))}
.visualization-skeleton-overlay.is-exiting{opacity:0;pointer-events:none}
.visualization-stage.has-feedback{min-height:390px;background:var(--surface-soft)}
.visualization-viewport.is-fullscreen .visualization-stage.has-feedback,.visualization-viewport:fullscreen .visualization-stage.has-feedback{min-height:100%}
.visualization-state{display:grid;place-items:center;align-content:center;gap:8px;min-width:0;padding:24px;color:var(--text-muted);text-align:center;font-size:var(--fs-small);overflow-wrap:anywhere}
.visualization-stage:has(.visualization-state) > .visualization-canvas-reveal{display:none}
.visualization-state strong{color:var(--text);font-size:var(--fs-title-sm)}
.visualization-state span{max-width:44ch}
.visualization-state svg{color:var(--accent)}
.visualization-error{background:var(--danger-soft)}
.visualization-error :is(strong,svg){color:var(--danger)}
.visualization-footer{padding:12px 16px;border-top:1px solid var(--border-soft)}
.visualization-viewport.is-fullscreen .visualization-footer,.visualization-viewport:fullscreen .visualization-footer{position:absolute;bottom:16px;left:16px;right:auto;z-index:4;max-width:calc(100vw - 32px);padding:8px 16px;border-top:0;background:color-mix(in srgb,var(--surface) 88%,transparent);backdrop-filter:blur(12px);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-sm);pointer-events:auto}
.visualization-overlay{position:absolute;right:16px;bottom:56px;z-index:4;max-width:min(320px,calc(100vw - 32px));pointer-events:auto}
@media(max-width:900px){.visualization-stage{min-height:320px}.visualization-toolbar,.visualization-footer{padding-inline:12px}.visualization-search{flex:1 1 180px;max-width:none}}
@media(max-width:620px){.visualization-state{padding:var(--card-padding)}.visualization-actions{min-width:0;max-width:100%;overflow-x:auto}.visualization-viewport.is-fullscreen .visualization-toolbar,.visualization-viewport:fullscreen .visualization-toolbar{top:12px;left:12px;right:12px}.visualization-viewport.is-fullscreen .visualization-footer,.visualization-viewport:fullscreen .visualization-footer{bottom:12px;left:12px;max-width:calc(100vw - 24px)}.visualization-overlay{right:12px;bottom:64px;max-width:calc(100vw - 24px)}}
</style>
