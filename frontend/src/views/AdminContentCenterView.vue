<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import SectionHeading from '../components/SectionHeading.vue'
import { setAdminUnresolvedCount } from '../composables/useAdminUnresolvedCount'
import AdminView from './AdminView.vue'
import QuestionBankView from './QuestionBankView.vue'
import AdminDiagnosisView from './AdminDiagnosisView.vue'
import MicroLessonAdminView from './MicroLessonAdminView.vue'
import AdminCoverageAuditView from './AdminCoverageAuditView.vue'
import AdminUnresolvedQuestionsView from './AdminUnresolvedQuestionsView.vue'
import AdminPptPipelineView from './AdminPptPipelineView.vue'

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
    <SectionHeading eyebrow="管理员工作台 · 内容资产" title="内容与题库中心" description="在同一个工作台维护课程、知识点、题库版本、错因诊断、已发布微课与学生未解疑问答疑。" />
    <component :is="activeTab.component" embedded @pending-change="onPendingChange" />
  </div>
</template>

<style scoped>
.admin-center-page {
  min-width: 0;
}
</style>

