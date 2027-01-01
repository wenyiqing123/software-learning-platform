<script setup lang="ts">
import { CircleAlert, GraduationCap } from '@lucide/vue'
import type { FeynmanTuteeQuizResponse } from '../api/types'

defineProps<{
  canStart: boolean
  loading: boolean
  busy: boolean
  error: string
  result: FeynmanTuteeQuizResponse | null
}>()

const emit = defineEmits<{
  start: []
  continueTeach: []
}>()

function quizBeliefStatusClass(status: string) {
  if (status === 'LEARNED') return 'tutee-quiz-belief-learned'
  if (status === 'MISCONCEIVED') return 'tutee-quiz-belief-misconceived'
  return 'tutee-quiz-belief-untested'
}

function quizBeliefStatusLabel(status: string) {
  switch ((status || '').toUpperCase()) {
    case 'LEARNED':
      return '依赖已教会知识'
    case 'MISCONCEIVED':
      return '受未消除迷思误导'
    default:
      return '因尚未讲到而卡壳'
  }
}
</script>

<template>
  <div v-if="canStart" class="tutee-quiz-trigger-bar">
    <div class="tutee-quiz-trigger-copy">
      <strong>检验教学成效 · 派学伴参加随堂小测</strong>
      <small>学伴仅凭当前已点亮的心智信念独立完成 3 道概念辨析题，未教透的迷思或盲区将如实暴露。</small>
    </div>
    <button
      type="button"
      class="button button-outline button-small"
      :disabled="loading || busy"
      data-testid="tutee-start-quiz-btn"
      @click="emit('start')"
    >
      <GraduationCap :size="14" aria-hidden="true" />
      <span>{{ loading ? '学伴正在独立作答…' : '派学伴参加随堂小测' }}</span>
    </button>
  </div>

  <div v-if="error" class="inline-notice" role="alert" data-testid="tutee-quiz-error">
    <CircleAlert :size="16" aria-hidden="true" />
    <span>{{ error }}</span>
  </div>

  <article
    v-if="result"
    class="tutee-quiz-card"
    data-testid="tutee-quiz-panel"
  >
    <div class="tutee-quiz-head">
      <strong>学伴独立随堂小测成绩单 · {{ result.knowledgePoint }}</strong>
      <span
        class="tutee-quiz-score-pill"
        :class="result.allPassed ? 'tutee-quiz-score-pass' : 'tutee-quiz-score-gap'"
      >
        答对 {{ result.correctCount }} / {{ result.totalQuestions }} 题（{{ result.masteryScorePercent }}%）
      </span>
    </div>
    <p class="tutee-quiz-summary">{{ result.summaryText }}</p>

    <div class="tutee-quiz-list">
      <div
        v-for="qItem in result.items"
        :key="qItem.index"
        class="tutee-quiz-item"
        :data-testid="`tutee-quiz-item-${qItem.index}`"
      >
        <div class="tutee-quiz-item-head">
          <strong>第 {{ qItem.index }} 题 · {{ qItem.targetRelationLabel }}</strong>
          <div class="feynman-tutee-badges">
            <span
              class="tutee-quiz-verdict"
              :class="qItem.tuteeCorrect ? 'tutee-quiz-verdict-ok' : 'tutee-quiz-verdict-err'"
            >
              {{ qItem.tuteeCorrect ? '学伴答对' : '学伴答错' }}
            </span>
            <span class="tutee-quiz-belief" :class="quizBeliefStatusClass(qItem.beliefStatusUsed)">
              {{ quizBeliefStatusLabel(qItem.beliefStatusUsed) }}
            </span>
          </div>
        </div>
        <p class="tutee-quiz-stem">{{ qItem.stem }}</p>
        <ul class="tutee-quiz-options">
          <li
            v-for="opt in qItem.options"
            :key="opt.key"
            class="tutee-quiz-option"
            :class="{
              'tutee-quiz-option-picked': opt.key === qItem.tuteeSelectedKey,
              'tutee-quiz-option-picked-ok': opt.key === qItem.tuteeSelectedKey && qItem.tuteeCorrect,
              'tutee-quiz-option-picked-err': opt.key === qItem.tuteeSelectedKey && !qItem.tuteeCorrect,
            }"
          >
            <strong>{{ opt.key }}.</strong>
            <span>{{ opt.text }}</span>
            <small v-if="opt.key === qItem.tuteeSelectedKey">（学伴选择）</small>
          </li>
        </ul>
        <p class="tutee-quiz-reasoning">学伴心声：「{{ qItem.tuteeReasoning }}」</p>
        <p v-if="!qItem.tuteeCorrect && qItem.remediationTip" class="tutee-quiz-tip">
          改进指引：{{ qItem.remediationTip }}
        </p>
      </div>
    </div>

    <div v-if="!result.allPassed" class="tutee-quiz-remediate-bar">
      <span>学伴仍有未消解的迷思或未讲到的关联盲区，请回到纠偏区补充原理解释后再测。</span>
      <button
        type="button"
        class="button button-dark button-small"
        data-testid="tutee-quiz-continue-teach-btn"
        @click="emit('continueTeach')"
      >
        继续教学伴补齐薄弱关联
      </button>
    </div>
  </article>
</template>

<style scoped>
.tutee-quiz-card {
  display: grid;
  gap: 12px;
  padding: var(--card-padding);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.tutee-quiz-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.tutee-quiz-list {
  display: grid;
  gap: 10px;
}

.tutee-quiz-item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.feynman-tutee-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.tutee-quiz-score-pill,
.tutee-quiz-verdict,
.tutee-quiz-belief {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tutee-quiz-score-pass,
.tutee-quiz-verdict-ok,
.tutee-quiz-belief-learned {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.tutee-quiz-score-gap,
.tutee-quiz-belief-misconceived {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.tutee-quiz-belief-untested {
  color: var(--text-muted);
  background: var(--surface-tint);
}

.tutee-quiz-verdict-err {
  color: var(--danger);
  background: var(--danger-soft);
}

.tutee-quiz-summary {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.tutee-quiz-trigger-bar,
.tutee-quiz-remediate-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border: 1px dashed var(--border-default);
  border-radius: var(--radius-md);
}

.tutee-quiz-trigger-copy {
  display: grid;
  gap: 3px;
  min-width: 0;
  flex: 1 1 260px;
}

.tutee-quiz-trigger-copy strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.tutee-quiz-trigger-copy small,
.tutee-quiz-remediate-bar span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.tutee-quiz-item {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.tutee-quiz-item-head strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.tutee-quiz-stem {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.55;
}

.tutee-quiz-options {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 6px;
}

.tutee-quiz-option {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 10px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: var(--fs-small);
}

.tutee-quiz-option-picked {
  font-weight: 600;
  color: var(--text);
}

.tutee-quiz-option-picked-ok {
  background: var(--accent-soft);
  border-color: color-mix(in srgb, var(--accent) 36%, transparent);
  color: var(--accent-strong);
}

.tutee-quiz-option-picked-err {
  background: var(--warning-soft);
  border-color: color-mix(in srgb, var(--warning) 36%, transparent);
  color: var(--warning-strong);
}

.tutee-quiz-reasoning,
.tutee-quiz-tip {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.55;
}

.tutee-quiz-reasoning {
  color: var(--text-muted);
}

.tutee-quiz-tip {
  padding: 6px 10px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-xs);
}
</style>
