<script setup lang="ts">
import { ref, watch } from 'vue'
import { Bug, FileSearch, FlaskConical, Layers, ListOrdered } from '@lucide/vue'
import BlackBoxTestLabPanel from './BlackBoxTestLabPanel.vue'
import InteractiveDebugLabPanel from './InteractiveDebugLabPanel.vue'
import SrsAmbiguityClinicPanel from './SrsAmbiguityClinicPanel.vue'
import KgParsonsPuzzlePanel from './KgParsonsPuzzlePanel.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { vSquashTrack } from '../directives/vSquashTrack'

export type SeStudioSubTab = 'blackbox-test' | 'srs-clinic' | 'parsons' | 'debug-lab'
const SUB_TAB_ORDER: readonly SeStudioSubTab[] = ['blackbox-test', 'srs-clinic', 'parsons', 'debug-lab']

const props = withDefaults(
  defineProps<{
    initialSubTab?: SeStudioSubTab
  }>(),
  {
    initialSubTab: 'blackbox-test',
  },
)

const activeSubTab = ref<SeStudioSubTab>(props.initialSubTab)

watch(
  () => props.initialSubTab,
  (next) => {
    if (next === 'blackbox-test' || next === 'srs-clinic' || next === 'parsons' || next === 'debug-lab') {
      activeSubTab.value = next
    }
  },
)
</script>

<template>
  <section class="se-studio-shell" data-testid="se-lifecycle-studio-panel" aria-label="软件工程 V 模型综合实训工坊">
    <header class="se-studio-head">
      <div class="se-studio-title">
        <Layers :size="18" aria-hidden="true" />
        <div>
          <h2>软件工程 V 模型全周期实训工坊</h2>
          <p>覆盖需求规范消歧（SRS）、流程拓扑拼装（Parsons）与黑盒用例覆盖实验（EP/BVA），全程确定性评分零模型幻觉。</p>
        </div>
      </div>

      <div
        v-squash-track="{ itemSelector: '.se-subtab-btn', variant: 'surface' }"
        class="se-subtab-bar"
        role="tablist"
        aria-label="V 模型实训子模块"
      >
        <button
          type="button"
          role="tab"
          class="se-subtab-btn"
          :class="{ active: activeSubTab === 'blackbox-test' }"
          :aria-selected="activeSubTab === 'blackbox-test'"
          data-testid="se-subtab-blackbox"
          @click="activeSubTab = 'blackbox-test'"
        >
          <FlaskConical :size="14" aria-hidden="true" />
          <span>黑盒 EP/BVA 测试台</span>
        </button>
        <button
          type="button"
          role="tab"
          class="se-subtab-btn"
          :class="{ active: activeSubTab === 'srs-clinic' }"
          :aria-selected="activeSubTab === 'srs-clinic'"
          data-testid="se-subtab-srs"
          @click="activeSubTab = 'srs-clinic'"
        >
          <FileSearch :size="14" aria-hidden="true" />
          <span>SRS 需求歧义诊所</span>
        </button>
        <button
          type="button"
          role="tab"
          class="se-subtab-btn"
          :class="{ active: activeSubTab === 'parsons' }"
          :aria-selected="activeSubTab === 'parsons'"
          data-testid="se-subtab-parsons"
          @click="activeSubTab = 'parsons'"
        >
          <ListOrdered :size="14" aria-hidden="true" />
          <span>图谱 Parsons 拼装</span>
        </button>
        <button
          type="button"
          role="tab"
          class="se-subtab-btn"
          :class="{ active: activeSubTab === 'debug-lab' }"
          :aria-selected="activeSubTab === 'debug-lab'"
          data-testid="se-subtab-debug-lab"
          @click="activeSubTab = 'debug-lab'"
        >
          <Bug :size="14" aria-hidden="true" />
          <span>白盒断点调试</span>
        </button>
      </div>
    </header>

    <div class="se-studio-body">
      <ContentSwapStage :swap-key="activeSubTab" :order="SUB_TAB_ORDER">
        <KeepAlive>
          <BlackBoxTestLabPanel v-if="activeSubTab === 'blackbox-test'" />
          <SrsAmbiguityClinicPanel v-else-if="activeSubTab === 'srs-clinic'" />
          <InteractiveDebugLabPanel v-else-if="activeSubTab === 'debug-lab'" />
          <KgParsonsPuzzlePanel v-else />
        </KeepAlive>
      </ContentSwapStage>
    </div>
  </section>
</template>

<style scoped>
.se-studio-shell {
  display: grid;
  gap: 16px;
  padding: 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
}
.se-studio-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--border-soft);
}
.se-studio-title {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  color: var(--text);
  min-width: 0;
}
.se-studio-title h2 {
  margin: 0;
  font-size: var(--fs-title-sm);
}
.se-studio-title p {
  margin: 4px 0 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}
.se-subtab-bar {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 3px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
}
.se-subtab-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 4px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.se-subtab-btn.active {
  background: var(--surface);
  color: var(--accent-strong);
  box-shadow: var(--shadow-xs);
}
.se-studio-body {
  min-width: 0;
}
</style>
