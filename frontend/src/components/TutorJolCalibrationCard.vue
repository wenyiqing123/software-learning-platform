<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { CheckCircle2, EyeOff, RotateCcw, ShieldAlert, Sparkles } from '@lucide/vue'
import { learningApi } from '../api/client'
import type { JolCalibrationResponse } from '../api/types'
import { buildSingleTurnCalibrationCheck, type GraphTripleFact } from '../domain/kgTripleQuiz'
import ContentSwapStage from './ContentSwapStage.vue'

const props = withDefaults(defineProps<{
  knowledgePoint?: string
  sessionId?: string
  triples: ReadonlyArray<Partial<GraphTripleFact>>
  seed?: string
  disabled?: boolean
}>(), {
  knowledgePoint: '课程核心概念',
  sessionId: '',
  seed: 'jol',
  disabled: false,
})

const emit = defineEmits<{
  'mask-change': [masked: boolean]
}>()

const CONFIDENCE_LEVELS = [25, 50, 75, 100] as const
const JOL_PHASE_ORDER = ['idle', 'masked-quiz', 'done'] as const

const phase = ref<'idle' | 'masked-quiz' | 'done'>('idle')
const selectedConfidence = ref<number | null>(null)
const selectedOption = ref<string | null>(null)
const submitting = ref(false)
const calibrationResult = ref<JolCalibrationResponse | null>(null)

const quizItem = computed(() =>
  buildSingleTurnCalibrationCheck(props.triples, `${props.seed}|${props.knowledgePoint}`),
)

function buildLocalFallbackCalibration(pct: number, correct: boolean): JolCalibrationResponse {
  const clamped = Math.max(0, Math.min(100, pct))
  const conf = Math.round((clamped / 100) * 10000) / 10000
  const y = correct ? 1 : 0
  const diff = Math.round((conf - y) * 10000) / 10000
  const brier = Math.round(diff * diff * 10000) / 10000
  const high = conf >= 0.75
  if (correct && high) {
    return {
      quadrant: 'CALIBRATED_MASTERY',
      quadrantLabel: '元认知校准精准 · 已扎实掌握',
      confidence: conf,
      signedBias: diff,
      absoluteError: Math.abs(diff),
      brierScore: brier,
      feedbackMessage: `脱辅辨析正确（自评把握 ${clamped}%），主观判断与真实掌握一致。`,
      gapQueuedForFollowUp: false,
    }
  }
  if (correct) {
    return {
      quadrant: 'UNDERCONFIDENT_MASTERY',
      quadrantLabel: '低估自身掌握 · 实际理解准确',
      confidence: conf,
      signedBias: diff,
      absoluteError: Math.abs(diff),
      brierScore: brier,
      feedbackMessage: `自评把握 ${clamped}%，但脱辅辨析完全正确，可增强自信继续推进。`,
      gapQueuedForFollowUp: false,
    }
  }
  if (high) {
    return {
      quadrant: 'ILLUSION_OF_COMPETENCE',
      quadrantLabel: '流畅性错觉预警 · 高自信但关系混淆',
      confidence: conf,
      signedBias: diff,
      absoluteError: Math.abs(diff),
      brierScore: brier,
      feedbackMessage: `自评把握达 ${clamped}%，但脱辅辨析出现偏差，已将该知识联系排入后续巩固。`,
      gapQueuedForFollowUp: true,
    }
  }
  return {
    quadrant: 'CALIBRATED_GAP',
    quadrantLabel: '盲区识别准确 · 已排入重点补链',
    confidence: conf,
    signedBias: diff,
    absoluteError: Math.abs(diff),
    brierScore: brier,
    feedbackMessage: `你准确识别出对该联系尚不笃定（自评 ${clamped}%），已记录供后续补链。`,
    gapQueuedForFollowUp: true,
  }
}

function resetState(unmask = true) {
  const wasMasked = phase.value === 'masked-quiz'
  phase.value = 'idle'
  selectedConfidence.value = null
  selectedOption.value = null
  submitting.value = false
  calibrationResult.value = null
  if (unmask || wasMasked) {
    emit('mask-change', false)
  }
}

watch(
  () => props.triples,
  () => {
    resetState(true)
  },
)

function selectConfidence(level: number) {
  if (props.disabled || !quizItem.value) return
  selectedConfidence.value = level
  selectedOption.value = null
  calibrationResult.value = null
  phase.value = 'masked-quiz'
  emit('mask-change', true)
}

function cancelCheck() {
  resetState(true)
}

async function chooseOption(optionValue: string) {
  const item = quizItem.value
  const pct = selectedConfidence.value
  if (!item || pct === null || submitting.value) return

  selectedOption.value = optionValue
  phase.value = 'done'
  emit('mask-change', false)

  const isCorrect = optionValue === item.correctValue
  const localFallback = buildLocalFallbackCalibration(pct, isCorrect)
  calibrationResult.value = localFallback

  if (typeof learningApi?.submitJolCalibration !== 'function') {
    return
  }
  submitting.value = true
  try {
    const res = await learningApi.submitJolCalibration({
      ...(props.sessionId ? { sessionId: props.sessionId } : {}),
      knowledgePoint: (props.knowledgePoint || item.subject || '课程概念').slice(0, 100),
      confidencePercent: pct,
      correct: isCorrect,
      testedTriple: {
        subject: item.sourceTriple.subject,
        predicate: item.sourceTriple.predicate,
        object: item.sourceTriple.object,
      },
    })
    if (res && res.quadrant) {
      calibrationResult.value = res
    }
  } catch {
    // 校准记录接口瞬时不可用时保留本地同构计算结果，零报错阻塞
  } finally {
    submitting.value = false
  }
}

const quadrantToneClass = computed(() => {
  const q = calibrationResult.value?.quadrant
  if (q === 'ILLUSION_OF_COMPETENCE') return 'is-illusion'
  if (q === 'CALIBRATED_GAP') return 'is-gap'
  return 'is-mastered'
})

onBeforeUnmount(() => {
  if (phase.value === 'masked-quiz') {
    emit('mask-change', false)
  }
})
</script>

<template>
  <section
    v-if="quizItem"
    class="jol-calibration-card"
    data-testid="tutor-jol-calibration-card"
    aria-label="学习判断脱辅微校准"
  >
    <ContentSwapStage
      :swap-key="phase"
      :order="JOL_PHASE_ORDER"
      variant="rise"
    >
      <div v-if="phase === 'idle'" class="jol-idle-bar">
      <span class="jol-idle-title">
        <Sparkles :size="13" aria-hidden="true" />
        <span>10 秒脱辅自测 · 先评估你对本段核心联系的把握度：</span>
      </span>
      <div class="jol-level-group" role="group" aria-label="学习判断把握度选择">
        <button
          v-for="pct in CONFIDENCE_LEVELS"
          :key="pct"
          type="button"
          class="jol-level-btn"
          :data-testid="`tutor-jol-level-${pct}`"
          :disabled="disabled"
          @click="selectConfidence(pct)"
        >
          {{ pct }}%
        </button>
      </div>
    </div>

    <div v-else-if="phase === 'masked-quiz'" class="jol-quiz-panel">
      <div class="jol-quiz-head">
        <span class="jol-mask-notice">
          <EyeOff :size="13" aria-hidden="true" />
          <span>正文已临时遮蔽（自评把握 {{ selectedConfidence }}%），请凭理解补全图谱关系：</span>
        </span>
        <button
          type="button"
          class="jol-cancel-btn"
          data-testid="tutor-jol-cancel-btn"
          @click="cancelCheck"
        >
          取消自测
        </button>
      </div>

      <p class="jol-quiz-stem" data-testid="tutor-jol-stem">
        <strong>{{ quizItem.promptParts.left }}</strong>
        <span class="jol-stem-sep">— {{ quizItem.promptParts.middle }} →</span>
        <strong>{{ quizItem.promptParts.right }}</strong>
      </p>

      <div class="jol-options-grid">
        <button
          v-for="opt in quizItem.options"
          :key="opt.key"
          type="button"
          class="jol-option-btn"
          :data-testid="`tutor-jol-option-${opt.key}`"
          :disabled="submitting"
          @click="chooseOption(opt.value)"
        >
          <span class="jol-option-key">{{ opt.key }}</span>
          <span>{{ opt.value }}</span>
        </button>
      </div>
    </div>

    <div v-else-if="phase === 'done' && calibrationResult" class="jol-result-panel">
      <div class="jol-result-head">
        <span
          class="jol-result-badge"
          :class="quadrantToneClass"
          data-testid="tutor-jol-result-badge"
        >
          <ShieldAlert v-if="calibrationResult.quadrant === 'ILLUSION_OF_COMPETENCE'" :size="13" aria-hidden="true" />
          <CheckCircle2 v-else :size="13" aria-hidden="true" />
          <span>{{ calibrationResult.quadrantLabel }}</span>
        </span>
        <span
          v-if="calibrationResult.gapQueuedForFollowUp"
          class="jol-remediation-tag"
          data-testid="tutor-jol-remediation-tag"
        >
          已排入下轮重点补链
        </span>
        <button
          type="button"
          class="jol-cancel-btn"
          data-testid="tutor-jol-reset-btn"
          @click="resetState(true)"
        >
          <RotateCcw :size="12" aria-hidden="true" />
          <span>重测</span>
        </button>
      </div>
      <p class="jol-result-truth">
        你的选择：<strong>{{ selectedOption }}</strong> · 图谱真值：<strong>{{ quizItem.sourceTriple.subject }} — {{ quizItem.sourceTriple.predicate }} → {{ quizItem.sourceTriple.object }}</strong>
      </p>
      <p class="jol-result-feedback">{{ calibrationResult.feedbackMessage }}</p>
    </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.jol-calibration-card {
  min-width: 0;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  display: grid;
  gap: 8px;
}

.jol-idle-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.jol-idle-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.jol-level-group {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.jol-level-btn {
  min-height: 26px;
  padding: 2px 10px;
  color: var(--accent-strong);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease, color 150ms ease;
}

.jol-level-btn:hover:not(:disabled) {
  background: var(--accent-soft);
  border-color: var(--accent);
}

.jol-level-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.jol-quiz-panel,
.jol-result-panel {
  display: grid;
  gap: 8px;
}

.jol-quiz-head,
.jol-result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.jol-mask-notice {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.jol-cancel-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 24px;
  padding: 2px 8px;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: color 150ms ease, border-color 150ms ease;
}

.jol-cancel-btn:hover {
  color: var(--text);
  border-color: var(--border-default);
}

.jol-quiz-stem {
  margin: 0;
  padding: 8px 10px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  line-height: 1.5;
}

.jol-stem-sep {
  margin: 0 6px;
  color: var(--text-muted);
}

.jol-options-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.jol-option-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 4px 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
}

.jol-option-btn:hover:not(:disabled) {
  background: var(--accent-soft);
  border-color: var(--accent);
}

.jol-option-key {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 700;
}

.jol-result-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 24px;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.jol-result-badge.is-mastered {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.jol-result-badge.is-illusion {
  color: var(--danger);
  background: color-mix(in srgb, var(--danger) 12%, var(--surface));
}

.jol-result-badge.is-gap {
  color: var(--warning);
  background: color-mix(in srgb, var(--warning) 14%, var(--surface));
}

.jol-remediation-tag {
  display: inline-flex;
  align-items: center;
  min-height: 22px;
  padding: 2px 8px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.jol-result-truth,
.jol-result-feedback {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--text-muted);
}

.jol-result-truth strong {
  color: var(--text);
}
</style>
