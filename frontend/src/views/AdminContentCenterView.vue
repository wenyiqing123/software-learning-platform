<script setup lang="ts">
import { computed, defineAsyncComponent } from 'vue'
import { useRoute } from 'vue-router'
import SectionHeading from '../components/SectionHeading.vue'
import { setAdminUnresolvedCount } from '../composables/useAdminUnresolvedCount'

const AdminView = defineAsyncComponent(() => import('./AdminView.vue'))
const QuestionBankView = defineAsyncComponent(() => import('./QuestionBankView.vue'))
const AdminDiagnosisView = defineAsyncComponent(() => import('./AdminDiagnosisView.vue'))
const MicroLessonAdminView = defineAsyncComponent(() => import('./MicroLessonAdminView.vue'))
const AdminCoverageAuditView = defineAsyncComponent(() => import('./AdminCoverageAuditView.vue'))
const AdminUnresolvedQuestionsView = defineAsyncComponent(() => import('./AdminUnresolvedQuestionsView.vue'))
const AdminPptPipelineView = defineAsyncComponent(() => import('./AdminPptPipelineView.vue'))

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
const activeKey = computed(() => tabs.some(tab => tab.key === route.query.tab) ? String(route.query.tab) : 'course')
const activeTab = computed(() => tabs.find(tab => tab.key === activeKey.value) || tabs[0])

function onPendingChange(count: number) {
  setAdminUnresolvedCount(count)
}
</script>

<template>
  <div class="page-stack admin-center-page">
    <SectionHeading title="内容与题库中心" description="统一维护课程、题库版本、错因诊断、微课与学生答疑" />
    <component :is="activeTab.component" embedded @pending-change="onPendingChange" />
  </div>
</template>

<style scoped>
.admin-center-page {
  min-width: 0;
}
</style>

