<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import SectionHeading from '../components/SectionHeading.vue'
import ExperimentsView from './ExperimentsView.vue'
import ExperimentTaskAdminView from './ExperimentTaskAdminView.vue'
import EvaluationAdminView from './EvaluationAdminView.vue'
import AdminAgentObservabilityView from './AdminAgentObservabilityView.vue'

const route = useRoute()
const tabs = [
  { key: 'comparison', label: '问答对照实验', component: ExperimentsView },
  { key: 'tasks', label: '任务与分组', component: ExperimentTaskAdminView },
  { key: 'evaluation', label: '评价统计', component: EvaluationAdminView },
  { key: 'agent-observability', label: '智能体观测台', component: AdminAgentObservabilityView },
]
const activeKey = computed(() => tabs.some(tab => tab.key === route.query.tab) ? String(route.query.tab) : 'comparison')
const activeTab = computed(() => tabs.find(tab => tab.key === activeKey.value) || tabs[0])
</script>

<template>
  <div class="page-stack admin-center-page">
    <SectionHeading eyebrow="管理员工作台 · 研究与评价" title="实验与评价中心" description="统一管理问答对照、实验任务分组、去标识化评价统计与智能体运行观测。" />
    <KeepAlive>
      <component :is="activeTab.component" embedded />
    </KeepAlive>
  </div>
</template>

<style scoped>
.admin-center-page {
  min-width: 0;
}
</style>
