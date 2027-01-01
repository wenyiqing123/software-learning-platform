<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { AlertCircle, ArrowDown, ArrowUp, CheckCircle2, ListOrdered, Lock, Send, X } from '@lucide/vue'
import ContentSkeleton from './ContentSkeleton.vue'
import { apiError, learningApi } from '../api/client'
import type { ParsonsDifficulty, ParsonsGenerateResponse, ParsonsStepBlock, ParsonsVerifyResponse } from '../api/types'

const QUICK_TOPICS = ['软件开发 V 模型', '黑盒测试设计流程', '需求工程迭代流程', 'Git 协作与持续集成']
const DIFFICULTIES: Array<{ key: ParsonsDifficulty; label: string }> = [
  { key: 'GUIDED', label: '引导档（锁定首步）' },
  { key: 'STANDARD', label: '标准档（1 干扰项）' },
  { key: 'CHALLENGE', label: '挑战档（2 干扰项）' },
]

const topic = ref('软件开发 V 模型')
const difficulty = ref<ParsonsDifficulty>('STANDARD')
const loading = ref(false)
const verifying = ref(false)
const error = ref('')
const puzzle = ref<ParsonsGenerateResponse | null>(null)
const orderedBlocks = ref<ParsonsStepBlock[]>([])
const excludedBlocks = ref<ParsonsStepBlock[]>([])
const result = ref<ParsonsVerifyResponse | null>(null)
let genSeq = 0
let verifySeq = 0

async function generatePuzzle(preset?: string) {
  if (preset) topic.value = preset
  const cleanTopic = topic.value.trim()
  if (!cleanTopic || loading.value || typeof learningApi.generateParsonsPuzzle !== 'function') return
  const seq = ++genSeq
  verifySeq++
  loading.value = true
  verifying.value = false
  error.value = ''
  result.value = null
  try {
    const res = await learningApi.generateParsonsPuzzle({ topic: cleanTopic, difficulty: difficulty.value })
    if (seq !== genSeq) return
    puzzle.value = res
    orderedBlocks.value = [...res.blocks]
    excludedBlocks.value = []
  } catch (cause) {
    if (seq !== genSeq) return
    error.value = apiError(cause, '生成 Parsons 拼装题失败，请稍后重试。')
  } finally {
    if (seq === genSeq) loading.value = false
  }
}

function moveUp(idx: number) {
  if (idx <= 0) return
  if (orderedBlocks.value[idx].locked || orderedBlocks.value[idx - 1].locked) return
  const next = [...orderedBlocks.value]
  ;[next[idx - 1], next[idx]] = [next[idx], next[idx - 1]]
  orderedBlocks.value = next
  result.value = null
}

function moveDown(idx: number) {
  if (idx >= orderedBlocks.value.length - 1) return
  if (orderedBlocks.value[idx].locked || orderedBlocks.value[idx + 1].locked) return
  const next = [...orderedBlocks.value]
  ;[next[idx], next[idx + 1]] = [next[idx + 1], next[idx]]
  orderedBlocks.value = next
  result.value = null
}

function excludeBlock(idx: number) {
  const target = orderedBlocks.value[idx]
  if (!target || target.locked) return
  orderedBlocks.value = orderedBlocks.value.filter((_, i) => i !== idx)
  excludedBlocks.value = [...excludedBlocks.value, target]
  result.value = null
}

function restoreBlock(idx: number) {
  const target = excludedBlocks.value[idx]
  if (!target) return
  excludedBlocks.value = excludedBlocks.value.filter((_, i) => i !== idx)
  orderedBlocks.value = [...orderedBlocks.value, target]
  result.value = null
}

async function verifyOrder() {
  if (!puzzle.value || verifying.value || !orderedBlocks.value.length) return
  const seq = ++verifySeq
  verifying.value = true
  error.value = ''
  try {
    const res = await learningApi.verifyParsonsPuzzle({
      sessionId: puzzle.value.sessionId,
      submittedStepIds: orderedBlocks.value.map((b) => b.stepId),
    })
    if (seq !== verifySeq) return
    result.value = res
  } catch (cause) {
    if (seq !== verifySeq) return
    error.value = apiError(cause, '核验拼装顺序失败，请稍后重试。')
  } finally {
    if (seq === verifySeq) verifying.value = false
  }
}

function onSessionChanged() {
  genSeq++
  verifySeq++
  loading.value = false
  verifying.value = false
  puzzle.value = null
  orderedBlocks.value = []
  excludedBlocks.value = []
  result.value = null
  error.value = ''
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
})

onBeforeUnmount(() => {
  genSeq++
  verifySeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="parsons-panel" data-testid="kg-parsons-puzzle-panel" aria-label="图谱驱动分层 Parsons 拼装题">
    <header class="pr-head">
      <div class="pr-title-wrap">
        <div class="pr-title-row">
          <ListOrdered :size="16" aria-hidden="true" />
          <h3>图谱驱动分层 Parsons 流程/拓扑拼装</h3>
        </div>
        <p class="pr-sub">使用上移/下移按键重排工程步骤，并将疑似干扰项移入右侧排除池，系统基于 Kendall 一致率精确判分。</p>
      </div>
      <div class="pr-quick-chips" role="group" aria-label="经典主题快选">
        <button
          v-for="t in QUICK_TOPICS"
          :key="t"
          type="button"
          class="pr-chip"
          :disabled="loading"
          :data-testid="`pr-topic-${t}`"
          @click="generatePuzzle(t)"
        >
          {{ t }}
        </button>
      </div>
    </header>

    <div class="pr-controls">
      <input
        v-model="topic"
        type="text"
        maxlength="80"
        class="pr-input"
        placeholder="输入课程主题（如：需求分析、黑盒测试）"
        aria-label="Parsons 主题"
        data-testid="pr-topic-input"
      />
      <select v-model="difficulty" class="pr-select" aria-label="难度分档" data-testid="pr-difficulty-select">
        <option v-for="d in DIFFICULTIES" :key="d.key" :value="d.key">{{ d.label }}</option>
      </select>
      <button type="button" class="pr-btn-primary" :disabled="loading || !topic.trim()" data-testid="pr-generate-btn" @click="generatePuzzle()">
        {{ loading ? '生成中…' : '生成拼装挑战' }}
      </button>
    </div>

    <p v-if="error" class="pr-error" role="alert">
      <AlertCircle :size="14" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <ContentSkeleton v-if="loading && !puzzle" variant="list" :rows="4" :delay-ms="0" label="正在合成乱序步骤块…" />
    <div v-else-if="!puzzle" class="pr-empty">
      请选择上方主题与难度档位，开启流程/先修拓扑重排训练。
    </div>

    <template v-else>
      <p class="pr-instruction">
        <span class="pr-source-badge">{{ puzzle.source === 'KG_CHAIN' ? '图谱多跳链生成' : '经典工程模板' }}</span>
        <span>{{ puzzle.promptInstruction }}</span>
      </p>

      <div class="pr-workspace">
        <div class="pr-col">
          <h4>待排主序列（{{ orderedBlocks.length }} 步，目标有效步数 {{ puzzle.expectedValidCount }}）</h4>
          <ol class="pr-list">
            <li v-for="(block, idx) in orderedBlocks" :key="block.stepId" class="pr-block" :class="{ 'is-locked': block.locked }" :data-testid="`pr-block-${block.stepId}`">
              <span class="pr-order-num">{{ idx + 1 }}</span>
              <span class="pr-block-text">{{ block.text }}</span>
              <span v-if="block.locked" class="pr-lock-tag" title="已锚定首步">
                <Lock :size="12" aria-hidden="true" />
                <span>已锁定</span>
              </span>
              <div v-else class="pr-block-btns">
                <button type="button" class="pr-icon-btn" :disabled="idx === 0 || orderedBlocks[idx - 1]?.locked" aria-label="上移步骤" :data-testid="`pr-up-${block.stepId}`" @click="moveUp(idx)">
                  <ArrowUp :size="13" aria-hidden="true" />
                </button>
                <button type="button" class="pr-icon-btn" :disabled="idx === orderedBlocks.length - 1" aria-label="下移步骤" :data-testid="`pr-down-${block.stepId}`" @click="moveDown(idx)">
                  <ArrowDown :size="13" aria-hidden="true" />
                </button>
                <button type="button" class="pr-icon-btn" aria-label="移入干扰排除池" title="视为干扰项排除" :data-testid="`pr-exclude-${block.stepId}`" @click="excludeBlock(idx)">
                  <X :size="13" aria-hidden="true" />
                </button>
              </div>
            </li>
          </ol>
        </div>

        <aside class="pr-col pr-trash-col">
          <h4>疑似干扰项排除池（{{ excludedBlocks.length }}）</h4>
          <p v-if="!excludedBlocks.length" class="pr-muted">若识别出违背先修逻辑的干扰步骤，可点击主序列右侧 × 移至此处。</p>
          <ul v-else class="pr-list">
            <li v-for="(block, idx) in excludedBlocks" :key="block.stepId" class="pr-block is-excluded">
              <span class="pr-block-text">{{ block.text }}</span>
              <button type="button" class="pr-btn-outline pr-restore-btn" @click="restoreBlock(idx)">放回序列</button>
            </li>
          </ul>
        </aside>
      </div>

      <div class="pr-actions">
        <button type="button" class="pr-btn-primary" :disabled="verifying || !orderedBlocks.length" data-testid="pr-verify-btn" @click="verifyOrder">
          <Send :size="14" aria-hidden="true" />
          <span>{{ verifying ? '核验中…' : '核验拼装顺序' }}</span>
        </button>
      </div>

      <div v-if="result" class="pr-report" data-testid="pr-verification-report">
        <div class="pr-report-head">
          <span class="pr-score-pill" :class="result.verification.passed ? 'ok' : 'warn'">
            <CheckCircle2 v-if="result.verification.passed" :size="14" aria-hidden="true" />
            <span>{{ result.verification.score }} 分 · {{ result.verification.exactMatch ? '完全匹配' : (result.verification.passed ? '高一致率通过' : '需继续调整') }}</span>
          </span>
          <span class="pr-stat-text">
            Kendall 一致率 {{ Math.round(result.verification.kendallConsistency * 100) }}% ·
            干扰排除率 {{ Math.round(result.verification.distractorExclusionRate * 100) }}% ·
            逆序对 {{ result.verification.inversionCount }} 个
          </span>
        </div>
        <p class="pr-feedback">{{ result.verification.feedback }}</p>
        <ol v-if="result.expectedOrderLabels.length" class="pr-expected-list">
          <li v-for="(label, i) in result.expectedOrderLabels" :key="i">{{ label }}</li>
        </ol>
      </div>

      <small class="pr-note">{{ puzzle.academicNote }}</small>
    </template>
  </section>
</template>

<style scoped>
.parsons-panel {
  display: grid;
  gap: 14px;
  font-variant-numeric: tabular-nums;
}
.pr-head {
  display: grid;
  gap: 10px;
}
.pr-title-wrap {
  display: grid;
  gap: 4px;
}
.pr-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text);
}
.pr-title-row h3 {
  margin: 0;
  font-size: var(--fs-title-sm);
}
.pr-sub {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.pr-quick-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.pr-chip {
  min-height: 28px;
  padding: 2px 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.pr-controls {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.pr-input {
  flex: 1 1 200px;
  min-width: 0;
  min-height: 36px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
}
.pr-select {
  min-height: 36px;
  padding: 0 10px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
}
.pr-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.pr-empty,
.pr-muted {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
}
.pr-instruction {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text);
}
.pr-source-badge {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.pr-workspace {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(220px, 1fr);
  gap: 12px;
}
.pr-col {
  display: grid;
  align-content: start;
  gap: 8px;
  padding: 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-soft);
  background: var(--surface-soft);
}
.pr-col h4 {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text);
}
.pr-trash-col {
  border-style: dashed;
}
.pr-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.pr-block {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-small);
}
.pr-block.is-locked {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.pr-block.is-excluded {
  opacity: 0.82;
}
.pr-order-num {
  display: grid;
  place-items: center;
  flex: none;
  width: 22px;
  height: 22px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 700;
}
.pr-block-text {
  flex: 1 1 auto;
  min-width: 0;
  overflow-wrap: anywhere;
}
.pr-lock-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}
.pr-block-btns {
  display: flex;
  gap: 4px;
  flex: none;
}
.pr-icon-btn {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  cursor: pointer;
}
.pr-icon-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.pr-actions {
  display: flex;
  gap: 8px;
}
.pr-btn-primary,
.pr-btn-outline {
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
.pr-restore-btn {
  min-height: 28px;
  padding: 0 8px;
  flex: none;
}
.pr-btn-primary {
  border: 1px solid var(--accent);
  background: var(--accent);
  color: var(--on-accent);
}
.pr-btn-outline {
  border: 1px solid var(--border-default);
  background: var(--surface);
  color: var(--text);
}
.pr-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.pr-report {
  display: grid;
  gap: 8px;
  padding: 14px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-focus);
  background: var(--surface-soft);
}
.pr-report-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.pr-score-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 700;
}
.pr-score-pill.ok {
  background: var(--accent-soft);
  color: var(--accent-strong);
}
.pr-score-pill.warn {
  background: var(--warning-soft);
  color: var(--warning-strong);
}
.pr-stat-text {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
.pr-feedback {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
}
.pr-expected-list {
  margin: 0;
  padding-left: 20px;
  font-size: var(--fs-caption);
  color: var(--accent-strong);
  display: grid;
  gap: 3px;
}
.pr-note {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}
@media (max-width: 900px) {
  .pr-workspace {
    grid-template-columns: 1fr;
  }
}
</style>
