<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, ref, type Component } from 'vue'
import { useRoute } from 'vue-router'
import { Database, RefreshCw } from '@lucide/vue'
import { apiError, learningApi, type SearchIndexStatus } from '../api/client'
import AsyncTabError from '../components/AsyncTabError.vue'
import AsyncTabLoading from '../components/AsyncTabLoading.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import SectionHeading from '../components/SectionHeading.vue'
import { setAdminUnresolvedCount } from '../composables/useAdminUnresolvedCount'

const asyncTab = (loader: () => Promise<Component>) => defineAsyncComponent({
  loader,
  loadingComponent: AsyncTabLoading,
  errorComponent: AsyncTabError,
  delay: 120,
  timeout: 20_000,
})

const AdminView = asyncTab(() => import('./AdminView.vue'))
const QuestionBankView = asyncTab(() => import('./QuestionBankView.vue'))
const AdminDiagnosisView = asyncTab(() => import('./AdminDiagnosisView.vue'))
const MicroLessonAdminView = asyncTab(() => import('./MicroLessonAdminView.vue'))
const AdminCoverageAuditView = asyncTab(() => import('./AdminCoverageAuditView.vue'))
const AdminUnresolvedQuestionsView = asyncTab(() => import('./AdminUnresolvedQuestionsView.vue'))
const AdminPptPipelineView = asyncTab(() => import('./AdminPptPipelineView.vue'))

const route = useRoute()
const tabs = [
  { key: 'course', label: '课程与知识点', component: AdminView },
  { key: 'question-bank', label: '题库与版本', component: QuestionBankView },
  { key: 'diagnosis', label: '错因诊断', component: AdminDiagnosisView },
  { key: 'micro-lessons', label: '微课管理', component: MicroLessonAdminView },
  { key: 'coverage', label: '覆盖体检', component: AdminCoverageAuditView },
  { key: 'unresolved', label: '学生答疑', component: AdminUnresolvedQuestionsView },
  { key: 'ppt-pipeline', label: 'PPT 智能建课', component: AdminPptPipelineView },
]
const tabOrder = tabs.map(tab => tab.key)
const activeKey = computed(() => tabs.some(tab => tab.key === route.query.tab) ? String(route.query.tab) : 'course')
const activeTab = computed(() => tabs.find(tab => tab.key === activeKey.value) || tabs[0])

const searchStatus = ref<SearchIndexStatus | null>(null)
const reindexing = ref(false)
const searchFeedback = ref('')

async function loadSearchStatus() {
  const apiRecord = learningApi as Record<string, unknown>
  if (typeof apiRecord.adminSearchStatus !== 'function') return
  try {
    searchStatus.value = await learningApi.adminSearchStatus()
  } catch {
    searchStatus.value = null
  }
}

async function handleReindex() {
  const apiRecord = learningApi as Record<string, unknown>
  if (reindexing.value || typeof apiRecord.adminSearchReindex !== 'function') return
  reindexing.value = true
  searchFeedback.value = ''
  try {
    const result = await learningApi.adminSearchReindex()
    searchFeedback.value = result.message || '索引重建完成'
    await loadSearchStatus()
  } catch (err) {
    searchFeedback.value = apiError(err, '全文索引重建失败，请确认 Elasticsearch 状态。')
  } finally {
    reindexing.value = false
  }
}

function onPendingChange(count: number) {
  setAdminUnresolvedCount(count)
}

onMounted(() => {
  void loadSearchStatus()
})
</script>

<template>
  <div class="page-stack admin-center-page">
    <SectionHeading title="内容与题库中心" description="统一维护课程、题库版本、错因诊断、微课与学生答疑" />
    <Transition name="admin-search-fold">
      <section
        v-if="searchStatus && activeKey === 'course'"
        class="admin-search-bar"
        data-testid="admin-search-index-bar"
        aria-label="长文本全文检索索引状态"
      >
        <div class="admin-search-meta">
          <Database :size="15" aria-hidden="true" />
          <strong>全文检索索引</strong>
          <span
            class="admin-search-badge"
            :class="searchStatus.healthy ? 'is-online' : 'is-fallback'"
          >
            {{ searchStatus.healthy ? 'Elasticsearch 在线' : 'MySQL 兜底' }}
          </span>
          <span class="admin-search-desc">
            {{ searchStatus.healthy ? `索引 ${searchStatus.indexName} · ${searchStatus.documentCount} 篇文档` : searchStatus.message }}
          </span>
        </div>
        <div class="admin-search-actions">
          <span v-if="searchFeedback" class="admin-search-feedback" role="status">{{ searchFeedback }}</span>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="admin-search-reindex-btn"
            :disabled="reindexing || !searchStatus.enabled"
            @click="handleReindex"
          >
            <RefreshCw :size="13" aria-hidden="true" />
            {{ reindexing ? '重建中…' : '重建全文索引' }}
          </button>
        </div>
      </section>
    </Transition>
    <ContentSwapStage :swap-key="activeKey" :order="tabOrder" variant="slide">
      <KeepAlive>
        <component :is="activeTab.component" embedded @pending-change="onPendingChange" />
      </KeepAlive>
    </ContentSwapStage>
  </div>
</template>

<style scoped>
.admin-center-page {
  min-width: 0;
}

.admin-search-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 14px;
  padding: 10px 14px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  font-variant-numeric: tabular-nums;
}

.admin-search-meta,
.admin-search-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}

.admin-search-meta strong {
  font-size: var(--fs-small);
  color: var(--text);
}

.admin-search-desc,
.admin-search-feedback {
  font-size: var(--fs-caption);
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.admin-search-badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.admin-search-badge.is-online {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.admin-search-badge.is-fallback {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.admin-search-fold-enter-active,
.admin-search-fold-leave-active {
  overflow: hidden;
  max-height: 200px;
  transition: opacity 220ms var(--ease-out-expo), transform 220ms var(--ease-out-expo), max-height 240ms var(--ease-out-expo), padding-top 240ms var(--ease-out-expo), padding-bottom 240ms var(--ease-out-expo);
}

.admin-search-fold-enter-from,
.admin-search-fold-leave-to {
  opacity: 0;
  transform: translateY(-6px);
  max-height: 0;
  padding-top: 0;
  padding-bottom: 0;
  border-top-width: 0;
  border-bottom-width: 0;
}

@media (prefers-reduced-motion: reduce) {
  .admin-search-fold-enter-active,
  .admin-search-fold-leave-active {
    transition: none;
  }
}
</style>

