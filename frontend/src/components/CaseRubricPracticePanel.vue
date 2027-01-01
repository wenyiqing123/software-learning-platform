<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { FileCheck2, Send, AlertCircle } from '@lucide/vue'
import ContentSkeleton from './ContentSkeleton.vue'
import { apiError, learningApi } from '../api/client'
import type { CasePromptResponse, EvaluateCaseResponse } from '../api/types'

const props = defineProps<{
  defaultTopic?: string
}>()

const topicInput = ref(props.defaultTopic || '黑盒测试')
const generating = ref(false)
const evaluating = ref(false)
const error = ref('')
const casePrompt = ref<CasePromptResponse | null>(null)
const answerText = ref('')
const result = ref<EvaluateCaseResponse | null>(null)
let genSeq = 0
let evalSeq = 0

watch(() => props.defaultTopic, (next) => {
  if (next && next.trim()) {
    topicInput.value = next.trim()
  }
})

const STATUS_LABELS: Record<string, string> = {
  FULL: '完整命中',
  PARTIAL: '部分命中',
  MISSING: '未覆盖',
  CONTRADICTED: '逻辑矛盾',
}

async function generateCase() {
  const topic = topicInput.value.trim()
  if (!topic || generating.value) return
  const seq = ++genSeq
  evalSeq++
  generating.value = true
  evaluating.value = false
  error.value = ''
  result.value = null
  answerText.value = ''
  try {
    const res = await learningApi.generateCaseRubricPrompt(topic)
    if (seq !== genSeq) return
    casePrompt.value = res
  } catch (cause) {
    if (seq !== genSeq) return
    error.value = apiError(cause, '生成开放案例简答题失败，请检查图谱服务。')
  } finally {
    if (seq === genSeq) generating.value = false
  }
}

async function submitAnswer() {
  if (!casePrompt.value?.promptId || answerText.value.trim().length < 5 || evaluating.value) return
  const seq = ++evalSeq
  evaluating.value = true
  error.value = ''
  try {
    const res = await learningApi.evaluateCaseRubricAnswer({
      promptId: casePrompt.value.promptId,
      answerText: answerText.value.trim(),
    })
    if (seq !== evalSeq) return
    result.value = res
  } catch (cause) {
    if (seq !== evalSeq) return
    error.value = apiError(cause, 'Rubric 采分核验失败，请稍后重试。')
  } finally {
    if (seq === evalSeq) evaluating.value = false
  }
}

function onSessionChanged() {
  genSeq++
  evalSeq++
  generating.value = false
  evaluating.value = false
  casePrompt.value = null
  answerText.value = ''
  result.value = null
  error.value = ''
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
})

onBeforeUnmount(() => {
  genSeq++
  evalSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="case-rubric-panel" data-testid="case-rubric-panel">
    <header class="cr-head">
      <div class="cr-title">
        <FileCheck2 :size="16" aria-hidden="true" />
        <strong>软件工程开放案例 KG-Rubric 透明采分自测</strong>
        <span class="cr-sub">基于课程知识图谱推导采分细则，符号层确定性打分并定位逻辑断裂边</span>
      </div>
      <div class="cr-bar">
        <input
          v-model="topicInput"
          type="text"
          maxlength="80"
          placeholder="输入主题（如：黑盒测试、需求分析）"
          aria-label="案例主题"
          data-testid="cr-topic-input"
        />
        <button type="button" class="cr-btn-primary" :disabled="generating || !topicInput.trim()" data-testid="cr-generate-btn" @click="generateCase">
          {{ generating ? '生成中…' : '生成开放案例' }}
        </button>
      </div>
    </header>

    <p v-if="error" class="cr-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <ContentSkeleton v-if="generating && !casePrompt" variant="cards" :delay-ms="0" label="正在基于图谱推导开放案例与采分细则…" />
    <div v-else-if="!casePrompt" class="cr-empty">
      输入核心知识点即可生成开放式工程案例简答题，作答后可查看逐条采分点覆盖度与逻辑断裂提示。
    </div>
    <div v-else-if="!casePrompt.available" class="cr-empty">
      {{ casePrompt.notice }}
    </div>
    <template v-else>
      <article class="cr-prompt-box">
        <p class="cr-scenario">{{ casePrompt.scenarioText }}</p>
        <div class="cr-dims">
          <span v-for="d in casePrompt.rubricDimensions" :key="d.criterionId" class="cr-dim-pill">
            {{ d.dimensionLabel }}（{{ d.maxPoints }} 分）
          </span>
        </div>
      </article>

      <div class="cr-editor">
        <textarea
          v-model="answerText"
          rows="5"
          maxlength="3000"
          placeholder="请结合课程概念定义、先后依赖关系与适用边界分点阐述你的分析（至少 5 字）..."
          aria-label="开放案例作答"
          data-testid="cr-answer-input"
        />
        <div class="cr-editor-actions">
          <small>当前已输入 {{ answerText.trim().length }} 字 · 总分 {{ casePrompt.maxTotalScore }} 分</small>
          <button type="button" class="cr-btn-primary" :disabled="evaluating || answerText.trim().length < 5" data-testid="cr-submit-btn" @click="submitAnswer">
            <Send :size="13" aria-hidden="true" />
            <span>{{ evaluating ? '核验采分中…' : '提交 Rubric 核验' }}</span>
          </button>
        </div>
      </div>

      <div v-if="result" class="cr-report" data-testid="cr-evaluation-report">
        <div class="cr-score-row">
          <span class="cr-score-badge">得分 {{ result.report.totalScore }} / {{ result.report.maxTotalScore }}</span>
          <span class="cr-summary">{{ result.report.summaryFeedback }}</span>
        </div>
        <ul class="cr-criteria-list">
          <li v-for="c in result.report.criterionResults" :key="c.criterionId" class="cr-criterion-item">
            <div class="cr-criterion-head">
              <strong>{{ c.title }}</strong>
              <span class="cr-status-pill" :class="c.status.toLowerCase()">
                {{ STATUS_LABELS[c.status] || c.status }} · {{ c.earnedPoints }}/{{ c.maxPoints }}
              </span>
            </div>
            <small>{{ c.gapHint }}</small>
          </li>
        </ul>
        <p class="cr-coaching">
          <strong>改进建议：</strong>{{ result.coachingNote }}
        </p>
      </div>
    </template>
  </section>
</template>

<style scoped>
.case-rubric-panel {
  display: grid;
  gap: 14px;
  padding: 18px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  font-variant-numeric: tabular-nums;
}

.cr-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.cr-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-body);
}

.cr-sub {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}

.cr-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.cr-bar input,
.cr-editor textarea {
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
}

.cr-bar input {
  min-height: 34px;
  padding: 0 10px;
}

.cr-btn-primary {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 34px;
  padding: 0 14px;
  border: 1px solid var(--accent);
  border-radius: var(--radius-sm);
  background: var(--accent);
  color: var(--on-accent);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.cr-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.cr-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.cr-empty {
  padding: 16px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.cr-prompt-box {
  display: grid;
  gap: 10px;
  padding: 14px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.cr-scenario {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.65;
}

.cr-dims {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.cr-dim-pill {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-default);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cr-editor {
  display: grid;
  gap: 8px;
}

.cr-editor textarea {
  width: 100%;
  padding: 10px 12px;
  resize: vertical;
  line-height: 1.6;
}

.cr-editor-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cr-report {
  display: grid;
  gap: 10px;
  padding: 14px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-focus);
}

.cr-score-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.cr-score-badge {
  padding: 2px 10px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 600;
}

.cr-summary {
  color: var(--text);
  font-size: var(--fs-caption);
}

.cr-criteria-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.cr-criterion-item {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
}

.cr-criterion-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-small);
  color: var(--text);
}

.cr-criterion-item small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.cr-status-pill {
  padding: 2px 6px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.cr-status-pill.full {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.cr-status-pill.partial {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.cr-status-pill.missing,
.cr-status-pill.contradicted {
  background: var(--danger-soft);
  color: var(--danger);
}

.cr-coaching {
  margin: 0;
  padding-top: 6px;
  border-top: 1px solid var(--border-soft);
  color: var(--text);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
</style>
