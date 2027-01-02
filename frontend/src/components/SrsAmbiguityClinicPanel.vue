<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { AlertCircle, CheckCircle2, FileSearch, RotateCcw, Send } from '@lucide/vue'
import ContentSkeleton from './ContentSkeleton.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { apiError, learningApi } from '../api/client'
import type { SrsCasePublicView, SrsEvaluateResponse } from '../api/types'

const cases = ref<SrsCasePublicView[]>([])
const activeCaseId = ref('')
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const selectedTags = ref<string[]>([])
const rewriteText = ref('')
const result = ref<SrsEvaluateResponse | null>(null)
let loadSeq = 0
let submitSeq = 0

const activeCase = computed(() => cases.value.find((c) => c.caseId === activeCaseId.value) ?? null)
const caseIds = computed(() => cases.value.map((c) => c.caseId))

const tagLabelMap = computed(() => {
  const m = new Map<string, string>()
  for (const t of activeCase.value?.tagOptions ?? []) m.set(t.tagKey, t.label)
  return m
})

async function loadCases() {
  if (typeof learningApi.listSrsClinicCases !== 'function') return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    const list = await learningApi.listSrsClinicCases()
    if (seq !== loadSeq) return
    cases.value = Array.isArray(list) ? list : []
    if (cases.value.length && !cases.value.some((c) => c.caseId === activeCaseId.value)) {
      selectCase(cases.value[0].caseId)
    }
  } catch (cause) {
    if (seq !== loadSeq) return
    error.value = apiError(cause, '加载 SRS 需求歧义病例失败，请稍后重试。')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function selectCase(caseId: string) {
  submitSeq++
  submitting.value = false
  activeCaseId.value = caseId
  selectedTags.value = []
  rewriteText.value = ''
  result.value = null
  error.value = ''
}

function toggleTag(tagKey: string) {
  if (selectedTags.value.includes(tagKey)) {
    selectedTags.value = selectedTags.value.filter((k) => k !== tagKey)
  } else {
    selectedTags.value = [...selectedTags.value, tagKey]
  }
}

async function submitDiagnosis() {
  if (!activeCase.value || submitting.value || rewriteText.value.trim().length < 6) return
  const seq = ++submitSeq
  submitting.value = true
  error.value = ''
  try {
    const res = await learningApi.evaluateSrsClinic({
      caseId: activeCase.value.caseId,
      selectedTags: selectedTags.value,
      rewriteText: rewriteText.value.trim(),
    })
    if (seq !== submitSeq) return
    result.value = res
  } catch (cause) {
    if (seq !== submitSeq) return
    error.value = apiError(cause, '需求歧义核验失败，请稍后重试。')
  } finally {
    if (seq === submitSeq) submitting.value = false
  }
}

function onSessionChanged() {
  submitSeq++
  submitting.value = false
  selectedTags.value = []
  rewriteText.value = ''
  result.value = null
  error.value = ''
  void loadCases()
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
  void loadCases()
})

onBeforeUnmount(() => {
  loadSeq++
  submitSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="srs-clinic-panel" data-testid="srs-ambiguity-clinic-panel" aria-label="SRS 需求歧义诊所">
    <header class="srs-head">
      <div class="srs-title-wrap">
        <div class="srs-title-row">
          <FileSearch :size="16" aria-hidden="true" />
          <h3>SRS / User Story 需求歧义诊所（IEEE 830 / INVEST）</h3>
        </div>
        <p class="srs-sub">识别需求条目中的模糊形容词、代词二义性与缺失异常分支，并改写为可量化、可测试条款。</p>
      </div>
      <div class="srs-case-chips" role="group" aria-label="选择需求病例">
        <button
          v-for="item in cases"
          :key="item.caseId"
          type="button"
          class="srs-chip"
          :class="{ active: item.caseId === activeCaseId }"
          :aria-pressed="item.caseId === activeCaseId"
          :data-testid="`srs-case-${item.caseId}`"
          @click="selectCase(item.caseId)"
        >
          {{ item.title }}
        </button>
      </div>
    </header>

    <div v-if="error" class="srs-error" role="alert">
      <AlertCircle :size="14" aria-hidden="true" />
      <span>{{ error }}</span>
      <button v-if="!cases.length" type="button" class="srs-btn-outline" @click="loadCases">
        <RotateCcw :size="12" aria-hidden="true" />
        <span>重试加载</span>
      </button>
    </div>

    <ContentSkeleton v-if="loading && !cases.length" variant="cards" :delay-ms="0" label="正在加载需求歧义病例…" />

    <ContentSwapStage
      v-else-if="activeCase"
      :swap-key="activeCaseId"
      :order="caseIds"
    >
      <div class="srs-case-stage">
        <article class="srs-raw-box">
        <div class="srs-raw-meta">
          <span class="srs-badge">{{ activeCase.difficulty }}</span>
          <span class="srs-context">{{ activeCase.contextNote }}</span>
        </div>
        <p class="srs-raw-text">“{{ activeCase.rawRequirement }}”</p>
      </article>

      <div class="srs-tags-group" role="group" aria-label="标记缺陷类别">
        <span class="srs-field-label">1. 勾选检出的需求缺陷（可多选）：</span>
        <div class="srs-tags-grid">
          <button
            v-for="tag in activeCase.tagOptions"
            :key="tag.tagKey"
            type="button"
            class="srs-tag-btn"
            :class="{ active: selectedTags.includes(tag.tagKey) }"
            :aria-pressed="selectedTags.includes(tag.tagKey)"
            :data-testid="`srs-tag-${tag.tagKey}`"
            @click="toggleTag(tag.tagKey)"
          >
            {{ tag.label }}
          </button>
        </div>
      </div>

      <label class="srs-rewrite-box">
        <span class="srs-field-label">2. 改写为可量化、可测试的需求条款（建议含数值单位与 Given/When/Then 或异常分支）：</span>
        <textarea
          v-model="rewriteText"
          rows="4"
          maxlength="1200"
          class="srs-textarea"
          data-testid="srs-rewrite-input"
          placeholder="例如：当 500 并发用户提交登录时，P95 响应时间应 ≤ 1.5s；若密码连续错误 5 次，锁定账号 15 分钟并返回 HTTP 429。"
        ></textarea>
      </label>

      <div class="srs-actions">
        <span class="srs-len-hint">已输入 {{ rewriteText.trim().length }} 字 · 已选缺陷 {{ selectedTags.length }} 项</span>
        <button
          type="button"
          class="srs-btn-primary"
          :disabled="submitting || rewriteText.trim().length < 6"
          data-testid="srs-submit-btn"
          @click="submitDiagnosis"
        >
          <Send :size="14" aria-hidden="true" />
          <span>{{ submitting ? '核验中…' : '提交歧义诊断与改写' }}</span>
        </button>
      </div>

      <div v-if="result" class="srs-report" data-testid="srs-evaluation-report">
        <div class="srs-report-head">
          <span class="srs-score-pill" :class="result.evaluation.passed ? 'ok' : 'warn'">
            <CheckCircle2 v-if="result.evaluation.passed" :size="14" aria-hidden="true" />
            <span>{{ result.evaluation.score }} 分 · {{ result.evaluation.passed ? '条款可验证' : '仍需消歧' }}</span>
          </span>
          <span class="srs-stat-text">
            标签 F1 {{ result.evaluation.tagF1.toFixed(2) }} ·
            量化指标 {{ result.evaluation.quantifiedMetricsFound }} 项 ·
            条件句 {{ result.evaluation.hasTestableCondition ? '已具备' : '缺失' }}
          </span>
        </div>

        <p class="srs-summary">{{ result.evaluation.feedbackSummary }}</p>

        <div class="srs-diff-tags">
          <span v-for="t in result.evaluation.matchedTags" :key="`m-${t}`" class="srs-pill-hit">命中：{{ tagLabelMap.get(t) || t }}</span>
          <span v-for="t in result.evaluation.missedTags" :key="`ms-${t}`" class="srs-pill-miss">漏判：{{ tagLabelMap.get(t) || t }}</span>
          <span v-for="t in result.evaluation.wrongTags" :key="`w-${t}`" class="srs-pill-warn">误标：{{ tagLabelMap.get(t) || t }}</span>
          <span v-for="v in result.evaluation.remainingVagueTerms" :key="`v-${v}`" class="srs-pill-miss">残留模糊词：{{ v }}</span>
        </div>

        <div class="srs-ref-box">
          <strong>参考可验证改写：</strong>
          <p>{{ result.evaluation.referenceRewrite }}</p>
        </div>

        <div v-if="result.groundedEvidence.length" class="srs-evidence">
          <strong>关联图谱依据：</strong>
          <span v-for="(ev, i) in result.groundedEvidence" :key="i" class="srs-ev-pill">{{ ev }}</span>
        </div>
        <p class="srs-coaching">{{ result.coachingNote }}</p>
      </div>
      </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.srs-clinic-panel {
  display: grid;
  gap: 14px;
  font-variant-numeric: tabular-nums;
}
.srs-head {
  display: grid;
  gap: 10px;
}
.srs-title-wrap {
  display: grid;
  gap: 4px;
}
.srs-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text);
}
.srs-title-row h3 {
  margin: 0;
  font-size: var(--fs-title-sm);
}
.srs-sub {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.srs-case-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.srs-chip {
  min-height: 30px;
  padding: 4px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.srs-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}
.srs-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.srs-case-stage {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.srs-raw-box {
  display: grid;
  gap: 6px;
  padding: 12px 14px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.srs-raw-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.srs-badge {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-default);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.srs-context {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.srs-raw-text {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.6;
}
.srs-tags-group,
.srs-rewrite-box {
  display: grid;
  gap: 8px;
}
.srs-field-label {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}
.srs-tags-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.srs-tag-btn {
  min-height: 32px;
  padding: 4px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.srs-tag-btn.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}
.srs-textarea {
  width: 100%;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
  line-height: 1.6;
  resize: vertical;
}
.srs-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.srs-len-hint {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.srs-btn-primary,
.srs-btn-outline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 0 14px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.srs-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}
.srs-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
}
.srs-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.srs-report {
  display: grid;
  gap: 10px;
  padding: 14px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-focus);
  background: var(--surface-soft);
}
.srs-report-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.srs-score-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 700;
}
.srs-score-pill.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.srs-score-pill.warn {
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.srs-stat-text {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.srs-summary {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.55;
}
.srs-diff-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.srs-pill-hit,
.srs-pill-miss,
.srs-pill-warn {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
}
.srs-pill-hit {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.srs-pill-miss {
  background: var(--danger-soft);
  color: var(--danger);
}
.srs-pill-warn {
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.srs-ref-box {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-size: var(--fs-caption);
  color: var(--text);
}
.srs-ref-box p {
  margin: 0;
  line-height: 1.55;
}
.srs-evidence {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}
.srs-ev-pill {
  padding: 2px 6px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
}
.srs-coaching {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
</style>
