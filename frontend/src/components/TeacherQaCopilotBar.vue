<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { Sparkles, Check, AlertCircle } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { TeacherQaDraftResponse, TeacherQaDraftStrategy } from '../api/types'

const props = defineProps<{
  questionId?: number | null
  questionText: string
  knowledgePointHint?: string | null
  disabled?: boolean
}>()

const emit = defineEmits<{
  'apply-draft': [draft: string]
}>()

const STRATEGIES: Array<{ key: TeacherQaDraftStrategy; label: string; desc: string }> = [
  { key: 'STEPWISE_SCAFFOLD', label: '分步脚手架', desc: '先定义后步骤再巩固' },
  { key: 'SOCRATIC_PROBE', label: '启发追问', desc: '引导思考不直接给结论' },
  { key: 'MISCONCEPTION_CONTRAST', label: '反例辨析', desc: '对比易混概念与边界' },
]

const selectedStrategy = ref<TeacherQaDraftStrategy>('STEPWISE_SCAFFOLD')
const learnerWeakContext = ref('')
const loading = ref(false)
const error = ref('')
const draftResult = ref<TeacherQaDraftResponse | null>(null)
const applied = ref(false)
let draftSeq = 0

function resetDraftState() {
  draftSeq++
  loading.value = false
  error.value = ''
  draftResult.value = null
  applied.value = false
  learnerWeakContext.value = ''
}

watch(
  () => [props.questionId, props.questionText] as const,
  () => {
    resetDraftState()
  },
)

onBeforeUnmount(() => {
  draftSeq++
})

async function generateDraft() {
  if (props.disabled || loading.value || !props.questionText.trim()) return
  const seq = ++draftSeq
  loading.value = true
  error.value = ''
  applied.value = false
  try {
    const res = await learningApi.draftTeacherQaReply({
      ...(props.questionId ? { questionId: props.questionId } : {}),
      questionText: props.questionText.trim(),
      ...(props.knowledgePointHint?.trim() ? { knowledgePointHint: props.knowledgePointHint.trim() } : {}),
      strategy: selectedStrategy.value,
      ...(learnerWeakContext.value.trim() ? { learnerWeakContext: learnerWeakContext.value.trim() } : {}),
    })
    if (seq !== draftSeq) return
    draftResult.value = res
  } catch (cause) {
    if (seq !== draftSeq) return
    error.value = apiError(cause, 'AI 副驾驶起草失败，请稍后重试或直接人工撰写。')
  } finally {
    if (seq === draftSeq) loading.value = false
  }
}

function applyDraft() {
  if (!draftResult.value?.draftReply) return
  emit('apply-draft', draftResult.value.draftReply)
  applied.value = true
}
</script>

<template>
  <div class="qa-copilot-bar" data-testid="teacher-qa-copilot-bar">
    <div class="qa-copilot-head">
      <div class="qa-copilot-title">
        <Sparkles :size="14" aria-hidden="true" />
        <strong>AI 答疑起草副驾驶</strong>
        <span class="qa-copilot-sub">仅生成审校草稿，不自动发送</span>
      </div>
      <div class="qa-copilot-strategies" role="group" aria-label="答疑策略选择">
        <button
          v-for="s in STRATEGIES"
          :key="s.key"
          type="button"
          class="qa-copilot-chip"
          :class="{ active: selectedStrategy === s.key }"
          :aria-pressed="selectedStrategy === s.key"
          :title="s.desc"
          :disabled="disabled || loading"
          :data-testid="`copilot-strategy-${s.key}`"
          @click="selectedStrategy = s.key"
        >
          {{ s.label }}
        </button>
      </div>
    </div>

    <div class="qa-copilot-controls">
      <input
        v-model="learnerWeakContext"
        type="text"
        class="qa-copilot-context-input"
        maxlength="240"
        :disabled="disabled || loading"
        placeholder="可选：补充脱敏学情备注（如：先修链薄弱、常混淆等价类与边界值）"
        aria-label="脱敏学情备注"
        data-testid="copilot-context-input"
      />
      <button
        type="button"
        class="qa-copilot-gen-btn"
        :disabled="disabled || loading || !questionText.trim()"
        data-testid="copilot-generate-btn"
        @click="generateDraft"
      >
        {{ loading ? '正在起草…' : 'AI 循证起草回复' }}
      </button>
    </div>

    <p v-if="error" class="qa-copilot-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <div v-if="draftResult" class="qa-copilot-preview" data-testid="copilot-draft-preview">
      <div class="qa-copilot-preview-meta">
        <span class="qa-copilot-source-badge" :class="draftResult.source === 'LLM' ? 'llm' : 'rule'">
          {{ draftResult.source === 'LLM' ? '图谱增强 LLM 草稿' : '图谱规则兜底草稿' }}
        </span>
        <span class="qa-copilot-moves">
          <span v-for="(move, idx) in draftResult.pedagogicalMoves" :key="idx" class="qa-copilot-move-tag">
            {{ move }}
          </span>
        </span>
        <button
          type="button"
          class="qa-copilot-apply-btn"
          :disabled="disabled"
          data-testid="copilot-apply-btn"
          @click="applyDraft"
        >
          <Check v-if="applied" :size="13" aria-hidden="true" />
          <span>{{ applied ? '已填入编辑框' : '一键填入编辑框' }}</span>
        </button>
      </div>
      <p class="qa-copilot-draft-text">{{ draftResult.draftReply }}</p>
      <div v-if="draftResult.groundedTriples.length" class="qa-copilot-triples">
        <span>参考证据：</span>
        <span v-for="(t, i) in draftResult.groundedTriples.slice(0, 3)" :key="i" class="qa-copilot-triple-pill">
          {{ t }}
        </span>
      </div>
      <small v-if="draftResult.fallbackReason === 'FAITHFULNESS_CONTRADICTION_GUARD'" class="qa-copilot-guard-note">
        已触发图谱忠实度守卫：模型初稿存在与图谱矛盾的陈述，已自动切换为确定性规则草稿。
      </small>
    </div>
  </div>
</template>

<style scoped>
.qa-copilot-bar {
  display: grid;
  gap: 10px;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.qa-copilot-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.qa-copilot-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--accent-strong);
  font-size: var(--fs-small);
}

.qa-copilot-sub {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}

.qa-copilot-strategies {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.qa-copilot-chip {
  min-height: 28px;
  padding: 2px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  cursor: pointer;
}

.qa-copilot-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.qa-copilot-chip:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.qa-copilot-controls {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

.qa-copilot-context-input {
  flex: 1 1 220px;
  min-width: 0;
  min-height: 34px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-caption);
}

.qa-copilot-gen-btn {
  min-height: 34px;
  padding: 0 14px;
  border: 1px solid var(--accent);
  border-radius: var(--radius-sm);
  background: var(--accent);
  color: var(--on-accent);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
}

.qa-copilot-gen-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.qa-copilot-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.qa-copilot-preview {
  display: grid;
  gap: 8px;
  padding: 10px 12px;
  background: var(--surface);
  border: 1px solid var(--border-focus);
  border-radius: var(--radius-sm);
}

.qa-copilot-preview-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.qa-copilot-source-badge {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.qa-copilot-source-badge.llm {
  background: var(--accent-soft);
  color: var(--accent-strong);
}

.qa-copilot-source-badge.rule {
  background: var(--info-soft);
  color: var(--info);
}

.qa-copilot-moves {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  flex: 1 1 auto;
}

.qa-copilot-move-tag {
  padding: 2px 6px;
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.qa-copilot-apply-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 2px 10px;
  border: 1px solid var(--accent);
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.qa-copilot-draft-text {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.qa-copilot-triples {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.qa-copilot-triple-pill {
  padding: 2px 6px;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
}

.qa-copilot-guard-note {
  color: var(--warning-strong);
  font-size: var(--fs-caption);
}
</style>
