<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { learningApi } from '../api/client'
import SectionHeading from '../components/SectionHeading.vue'
import { vSquashTrack } from '../directives/vSquashTrack'
import AdminView from './AdminView.vue'
import QuestionBankView from './QuestionBankView.vue'
import AdminDiagnosisView from './AdminDiagnosisView.vue'
import MicroLessonAdminView from './MicroLessonAdminView.vue'
import AdminCoverageAuditView from './AdminCoverageAuditView.vue'
import AdminUnresolvedQuestionsView from './AdminUnresolvedQuestionsView.vue'
import AdminPptPipelineView from './AdminPptPipelineView.vue'

const route = useRoute()
const router = useRouter()
const tabs = [
  { key: 'course', label: '课程与知识点', component: AdminView },
  { key: 'question-bank', label: '题库与版本', component: QuestionBankView },
  { key: 'diagnosis', label: '错因诊断', component: AdminDiagnosisView },
  { key: 'micro-lessons', label: '微课管理', component: MicroLessonAdminView },
  { key: 'coverage', label: '覆盖体检', component: AdminCoverageAuditView },
  { key: 'unresolved', label: '学生答疑', component: AdminUnresolvedQuestionsView },
  { key: 'ppt-pipeline', label: 'PPT 智能建课', component: AdminPptPipelineView },
]
const unresolvedPendingCount = ref(0)
const activeKey = computed(() => tabs.some(tab => tab.key === route.query.tab) ? String(route.query.tab) : 'course')
const activeTab = computed(() => tabs.find(tab => tab.key === activeKey.value) || tabs[0])
function selectTab(key: string) { void router.replace({ path: '/admin/content', query: { tab: key } }) }
function onPendingChange(count: number) {
  unresolvedPendingCount.value = Math.max(0, Number(count) || 0)
}

onMounted(async () => {
  if (typeof learningApi?.adminUnresolvedQuestions !== 'function') return
  try {
    const summary = await learningApi.adminUnresolvedQuestions({ status: 'PENDING' })
    unresolvedPendingCount.value = Math.max(0, Number(summary?.pendingCount ?? 0))
  } catch {
    // 队列计数静默降级，切换至学生答疑 Tab 后会按完整态重载
  }
})
</script>

<template>
  <div class="page-stack admin-center-page">
    <SectionHeading eyebrow="管理员工作台 · 内容资产" title="内容与题库中心" description="在同一个工作台维护课程、知识点、题库版本、错因诊断、已发布微课与学生未解疑问答疑。" />
    <nav v-squash-track="{ variant: 'surface' }" class="admin-center-tabs" role="tablist" aria-label="内容与题库中心">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        role="tab"
        :data-testid="`tab-${tab.key}`"
        :aria-selected="activeKey === tab.key"
        :class="{ active: activeKey === tab.key }"
        @click="selectTab(tab.key)"
      >
        <span>{{ tab.label }}</span>
        <em
          v-if="tab.key === 'unresolved' && unresolvedPendingCount > 0"
          class="admin-tab-badge"
          data-testid="admin-unresolved-tab-badge"
        >{{ unresolvedPendingCount > 99 ? '99+' : unresolvedPendingCount }}</em>
      </button>
    </nav>
    <component :is="activeTab.component" embedded @pending-change="onPendingChange" />
  </div>
</template>

<style scoped>
.admin-center-page {
  min-width: 0;
}

.admin-center-tabs {
  max-width: 100%;
}

.admin-center-tabs button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.admin-tab-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: 12px;
  font-style: normal;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
</style>

