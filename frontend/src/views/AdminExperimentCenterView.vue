<script setup lang="ts">
import { computed, defineAsyncComponent } from 'vue'
import { useRoute } from 'vue-router'
import SectionHeading from '../components/SectionHeading.vue'

const ExperimentsView = defineAsyncComponent(() => import('./ExperimentsView.vue'))
const ExperimentTaskAdminView = defineAsyncComponent(() => import('./ExperimentTaskAdminView.vue'))
const EvaluationAdminView = defineAsyncComponent(() => import('./EvaluationAdminView.vue'))
const AdminAgentObservabilityView = defineAsyncComponent(() => import('./AdminAgentObservabilityView.vue'))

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
    <SectionHeading title="实验与评价中心" description="问答对照、实验任务、去标识化评估与智能体观测" />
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
