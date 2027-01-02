<script setup lang="ts">
import { computed, defineAsyncComponent, type Component } from 'vue'
import { useRoute } from 'vue-router'
import AsyncTabError from '../components/AsyncTabError.vue'
import AsyncTabLoading from '../components/AsyncTabLoading.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import SectionHeading from '../components/SectionHeading.vue'

const asyncTab = (loader: () => Promise<Component>) => defineAsyncComponent({
  loader,
  loadingComponent: AsyncTabLoading,
  errorComponent: AsyncTabError,
  delay: 120,
  timeout: 20_000,
})

const ExperimentsView = asyncTab(() => import('./ExperimentsView.vue'))
const ExperimentTaskAdminView = asyncTab(() => import('./ExperimentTaskAdminView.vue'))
const EvaluationAdminView = asyncTab(() => import('./EvaluationAdminView.vue'))
const AdminAgentObservabilityView = asyncTab(() => import('./AdminAgentObservabilityView.vue'))

const route = useRoute()
const tabs = [
  { key: 'comparison', label: '问答对照实验', component: ExperimentsView },
  { key: 'tasks', label: '任务与分组', component: ExperimentTaskAdminView },
  { key: 'evaluation', label: '评价统计', component: EvaluationAdminView },
  { key: 'agent-observability', label: '智能体观测台', component: AdminAgentObservabilityView },
]
const tabOrder = tabs.map(tab => tab.key)
const activeKey = computed(() => tabs.some(tab => tab.key === route.query.tab) ? String(route.query.tab) : 'comparison')
const activeTab = computed(() => tabs.find(tab => tab.key === activeKey.value) || tabs[0])
</script>

<template>
  <div class="page-stack admin-center-page">
    <SectionHeading title="实验与评价中心" description="问答对照、实验任务、去标识化评估与智能体观测" />
    <ContentSwapStage :swap-key="activeKey" :order="tabOrder" variant="slide">
      <KeepAlive>
        <component :is="activeTab.component" embedded />
      </KeepAlive>
    </ContentSwapStage>
  </div>
</template>

<style scoped>
.admin-center-page {
  min-width: 0;
}
</style>
