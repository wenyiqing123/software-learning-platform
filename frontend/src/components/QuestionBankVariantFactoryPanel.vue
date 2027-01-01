<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { Sparkles, FileDown, AlertCircle } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { KnowledgePoint, VariantBloomLevel, VariantQuestionDraftResponse } from '../api/types'

const props = defineProps<{
  courseId?: number
  disabled?: boolean
  initialKnowledgePointId?: number
  initialTopic?: string
}>()

const emit = defineEmits<{
  'fill-import-json': [jsonText: string]
}>()

const BLOOM_OPTIONS: Array<{ value: VariantBloomLevel; label: string }> = [
  { value: 'REMEMBER', label: '记忆（基础定义）' },
  { value: 'UNDERSTAND', label: '理解（概念辨析）' },
  { value: 'APPLY', label: '应用（工程场景）' },
  { value: 'ANALYZE', label: '分析（约束拆解）' },
]

const points = ref<KnowledgePoint[]>([])
const selectedKpId = ref<number | undefined>()
const customKpName = ref(props.initialTopic || '')
const bloomLevel = ref<VariantBloomLevel>('UNDERSTAND')
const count = ref(3)
const loading = ref(false)
const pointsLoading = ref(false)
const error = ref('')
const result = ref<VariantQuestionDraftResponse | null>(null)
let loadSeq = 0
let generateSeq = 0

function applyPreferredSelection() {
  if (!points.value.length) {
    selectedKpId.value = undefined
    return
  }
  // 优先级：显式 knowledgePointId > initialTopic 名称匹配 > 首项
  if (props.initialKnowledgePointId) {
    const byId = points.value.find(p => p.id === props.initialKnowledgePointId)
    if (byId) {
      selectedKpId.value = byId.id
      return
    }
  }
  const normalizedTopic = props.initialTopic?.trim().toLowerCase()
  if (normalizedTopic) {
    const byName = points.value.find(
      p => p.name.trim().toLowerCase() === normalizedTopic
        || p.name.trim().toLowerCase().includes(normalizedTopic)
        || normalizedTopic.includes(p.name.trim().toLowerCase()),
    )
    if (byName) {
      selectedKpId.value = byName.id
      return
    }
  }
  if (!selectedKpId.value || !points.value.some(p => p.id === selectedKpId.value)) {
    selectedKpId.value = points.value[0]?.id
  }
}

watch(
  () => [props.initialKnowledgePointId, props.initialTopic] as const,
  ([, nextTopic]) => {
    if (nextTopic && nextTopic.trim()) customKpName.value = nextTopic.trim()
    applyPreferredSelection()
  },
)

async function loadPoints(courseId?: number) {
  const seq = ++loadSeq
  if (!courseId) {
    points.value = []
    selectedKpId.value = undefined
    pointsLoading.value = false
    return
  }
  pointsLoading.value = true
  try {
    const data = await learningApi.knowledgePoints(courseId)
    if (seq !== loadSeq) return
    points.value = Array.isArray(data) ? data : []
    applyPreferredSelection()
  } catch {
    if (seq !== loadSeq) return
    points.value = []
    selectedKpId.value = undefined
  } finally {
    if (seq === loadSeq) pointsLoading.value = false
  }
}

watch(() => props.courseId, (id) => {
  generateSeq++
  result.value = null
  error.value = ''
  void loadPoints(id)
}, { immediate: true })

async function generate() {
  if (props.disabled || loading.value || !props.courseId) return
  const kp = points.value.find(p => p.id === selectedKpId.value)
  const kpName = customKpName.value.trim() || kp?.name || ''
  const kpId = kp?.id || selectedKpId.value || 0
  if (!kpId || !kpName) {
    error.value = '请先选择课程知识点后再生成变式题草稿。'
    return
  }
  const seq = ++generateSeq
  loading.value = true
  error.value = ''
  try {
    const res = await learningApi.generateVariantQuestionDrafts({
      courseId: props.courseId,
      knowledgePointId: kpId,
      knowledgePointName: kpName,
      bloomLevel: bloomLevel.value,
      count: count.value,
    })
    if (seq !== generateSeq) return
    result.value = res
  } catch (cause) {
    if (seq !== generateSeq) return
    error.value = apiError(cause, '变式题草稿生成失败，请检查知识图谱与 AI 服务。')
  } finally {
    if (seq === generateSeq) loading.value = false
  }
}

onBeforeUnmount(() => {
  loadSeq++
  generateSeq++
})

function pushToImportArea() {
  if (!result.value?.importJsonPreview?.length) return
  emit('fill-import-json', JSON.stringify(result.value.importJsonPreview, null, 2))
}
</script>

<template>
  <section class="variant-factory-panel" data-testid="question-bank-variant-factory">
    <div class="vf-head">
      <div class="vf-title-group">
        <Sparkles :size="15" aria-hidden="true" />
        <strong>AI 图谱变式题与迷思干扰项草稿工厂</strong>
        <span class="vf-sub">基于课程知识图谱合成草稿，须经人工审校并导入 V12 草稿版本后方可发布</span>
      </div>
    </div>

    <div class="vf-controls">
      <label class="vf-field">
        <span>目标知识点</span>
        <select v-model.number="selectedKpId" :disabled="disabled || loading || pointsLoading || !points.length" aria-label="变式题目标知识点" data-testid="vf-kp-select">
          <option v-if="!points.length" :value="undefined">暂无知识点</option>
          <option v-for="p in points" :key="p.id" :value="p.id">{{ p.name }}</option>
        </select>
      </label>
      <label class="vf-field">
        <span>检索词微调（可选）</span>
        <input v-model="customKpName" type="text" maxlength="80" :disabled="disabled || loading" placeholder="留空则使用所选知识点名" data-testid="vf-kp-override" />
      </label>
      <label class="vf-field">
        <span>布鲁姆认知层次</span>
        <select v-model="bloomLevel" :disabled="disabled || loading" aria-label="布鲁姆认知层次" data-testid="vf-bloom-select">
          <option v-for="opt in BLOOM_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
        </select>
      </label>
      <label class="vf-field vf-field-narrow">
        <span>数量</span>
        <select v-model.number="count" :disabled="disabled || loading" aria-label="生成题数" data-testid="vf-count-select">
          <option v-for="n in [1, 2, 3, 4, 5]" :key="n" :value="n">{{ n }} 题</option>
        </select>
      </label>
      <button
        type="button"
        class="vf-gen-btn"
        :disabled="disabled || loading || !courseId || !selectedKpId"
        data-testid="vf-generate-btn"
        @click="generate"
      >
        {{ loading ? '正在合成…' : '生成变式题草稿' }}
      </button>
    </div>

    <p v-if="error" class="vf-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <div v-if="result" class="vf-results" data-testid="vf-results">
      <div class="vf-results-bar">
        <span class="vf-meta">
          <span class="vf-source-pill">{{ result.source === 'LLM_REFINED' ? '图谱骨架 + 模型润色' : '图谱确定性规则合成' }}</span>
          <span>{{ result.notice }}</span>
        </span>
        <button
          v-if="result.importJsonPreview.length"
          type="button"
          class="vf-fill-btn"
          data-testid="vf-fill-import-btn"
          @click="pushToImportArea"
        >
          <FileDown :size="14" aria-hidden="true" />
          <span>一键填入草稿导入区</span>
        </button>
      </div>

      <ul v-if="result.drafts.length" class="vf-draft-list">
        <li v-for="d in result.drafts" :key="d.draftId" class="vf-draft-card">
          <div class="vf-draft-meta">
            <span class="vf-tag">难度 {{ d.difficulty }} / 5</span>
            <span class="vf-tag">{{ d.difficultySignals.bloomLabel }}层次</span>
            <span class="vf-tag">答案：{{ d.answer.join('、') }}</span>
            <span class="vf-triple-ref">依据：{{ d.sourceTriple }}</span>
          </div>
          <p class="vf-stem">{{ d.stem }}</p>
          <ul class="vf-options">
            <li v-for="opt in d.options" :key="opt.key" :class="{ correct: d.answer.includes(opt.key) }">
              <strong>{{ opt.key }}.</strong> {{ opt.text }}
            </li>
          </ul>
          <details class="vf-rationales">
            <summary>查看干扰项迷思依据与难度信号</summary>
            <p class="vf-signal-line">
              子图三元组 {{ d.difficultySignals.subgraphTripleCount }} 条 · 实体度 {{ d.difficultySignals.entityDegree }} · 干扰项近似度 {{ d.difficultySignals.distractorPlausibility }}
            </p>
            <ul>
              <li v-for="r in d.distractorRationales" :key="r.optionKey">
                <strong>{{ r.optionKey }}（{{ r.flawLabel }}）：</strong>{{ r.rationale }}
              </li>
            </ul>
          </details>
        </li>
      </ul>
    </div>
  </section>
</template>

<style scoped>
.variant-factory-panel {
  display: grid;
  gap: 12px;
  padding: 16px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
}

.vf-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.vf-title-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--accent-strong);
  font-size: var(--fs-body);
}

.vf-sub {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}

.vf-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px;
}

.vf-field {
  display: grid;
  gap: 4px;
  min-width: 140px;
  flex: 1 1 160px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.vf-field-narrow {
  flex: 0 0 96px;
  min-width: 96px;
}

.vf-field select,
.vf-field input {
  min-height: 34px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-caption);
}

.vf-gen-btn {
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

.vf-gen-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.vf-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.vf-results {
  display: grid;
  gap: 12px;
  padding-top: 8px;
  border-top: 1px solid var(--border-soft);
}

.vf-results-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.vf-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.vf-source-pill {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.vf-fill-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 0 12px;
  border: 1px solid var(--accent);
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}

.vf-draft-list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.vf-draft-card {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.vf-draft-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
}

.vf-tag {
  padding: 2px 6px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text);
}

.vf-triple-ref {
  color: var(--text-muted);
  overflow-wrap: anywhere;
}

.vf-stem {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  line-height: 1.5;
}

.vf-options {
  display: grid;
  gap: 4px;
  margin: 0;
  padding-left: 4px;
  list-style: none;
  font-size: var(--fs-caption);
  color: var(--text);
}

.vf-options li.correct {
  color: var(--accent-strong);
  font-weight: 600;
}

.vf-rationales {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.vf-rationales summary {
  cursor: pointer;
  color: var(--accent);
}

.vf-signal-line {
  margin: 6px 0 4px;
}

.vf-rationales ul {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 2px;
}
</style>
