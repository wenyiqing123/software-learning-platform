<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { MessageSquareText, Send, AlertCircle, RotateCcw } from '@lucide/vue'
import ContentSkeleton from './ContentSkeleton.vue'
import ContentSwapStage from './ContentSwapStage.vue'
import { apiError, learningApi } from '../api/client'
import type { DebateTopicOption, DebateVerdictResponse, StartDebateResponse } from '../api/types'

const topics = ref<DebateTopicOption[]>([])
const loadingTopics = ref(false)
const topicsError = ref('')
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const session = ref<StartDebateResponse | null>(null)
const verdictText = ref('')
const verdict = ref<DebateVerdictResponse | null>(null)
let topicsSeq = 0
let startSeq = 0
let verdictSeq = 0

async function loadTopics() {
  if (typeof learningApi.listDebateTopics !== 'function') return
  const seq = ++topicsSeq
  loadingTopics.value = true
  topicsError.value = ''
  try {
    const res = await learningApi.listDebateTopics()
    if (seq !== topicsSeq) return
    topics.value = Array.isArray(res) ? res : []
  } catch (cause) {
    if (seq !== topicsSeq) return
    topics.value = []
    topicsError.value = apiError(cause, '加载研讨议题失败，请重试。')
  } finally {
    if (seq === topicsSeq) loadingTopics.value = false
  }
}

async function startTopic(topic: DebateTopicOption) {
  if (loading.value) return
  const seq = ++startSeq
  verdictSeq++
  loading.value = true
  submitting.value = false
  error.value = ''
  verdict.value = null
  verdictText.value = ''
  try {
    const res = await learningApi.startArchitectureDebate({
      proConcept: topic.proConcept,
      conConcept: topic.conConcept,
      title: topic.title,
    })
    if (seq !== startSeq) return
    session.value = res
  } catch (cause) {
    if (seq !== startSeq) return
    error.value = apiError(cause, '发起工程微研讨失败，请稍后重试。')
  } finally {
    if (seq === startSeq) loading.value = false
  }
}

async function submitVerdict() {
  if (!session.value?.debateId || verdictText.value.trim().length < 10 || submitting.value) return
  const seq = ++verdictSeq
  submitting.value = true
  error.value = ''
  try {
    const res = await learningApi.submitDebateVerdict({
      debateId: session.value.debateId,
      verdictText: verdictText.value.trim(),
    })
    if (seq !== verdictSeq) return
    verdict.value = res
  } catch (cause) {
    if (seq !== verdictSeq) return
    error.value = apiError(cause, '提交工程权衡裁决失败。')
  } finally {
    if (seq === verdictSeq) submitting.value = false
  }
}

function onSessionChanged() {
  startSeq++
  verdictSeq++
  loading.value = false
  submitting.value = false
  session.value = null
  verdictText.value = ''
  verdict.value = null
  error.value = ''
  void loadTopics()
}

onMounted(() => {
  window.addEventListener('session:changed', onSessionChanged)
  void loadTopics()
})

onBeforeUnmount(() => {
  topicsSeq++
  startSeq++
  verdictSeq++
  window.removeEventListener('session:changed', onSessionChanged)
})
</script>

<template>
  <section class="debate-sandbox-panel" data-testid="tutor-debate-sandbox-panel">
    <header class="db-head">
      <div class="db-title">
        <MessageSquareText :size="16" aria-hidden="true" />
        <h1>双视角工程架构微研讨沙盒（OpenMAIC）</h1>
        <p class="section-description db-sub">方案倡导者与架构审查官基于课程图谱证据立论，由你完成工程权衡裁决</p>
      </div>
      <div class="db-topic-chips">
        <button
          v-for="t in topics"
          :key="t.topicId"
          type="button"
          class="db-topic-chip"
          :class="{ active: session?.title === t.title }"
          :aria-pressed="session?.title === t.title"
          :disabled="loading"
          :data-testid="`debate-topic-${t.topicId}`"
          @click="startTopic(t)"
        >
          {{ t.title }}
        </button>
      </div>
    </header>

    <div v-if="topicsError" class="db-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ topicsError }}</span>
      <button type="button" class="db-retry-btn" @click="loadTopics">
        <RotateCcw :size="12" aria-hidden="true" />
        <span>重试加载</span>
      </button>
    </div>
    <p v-if="error" class="db-error" role="alert">
      <AlertCircle :size="13" aria-hidden="true" />
      <span>{{ error }}</span>
    </p>

    <ContentSkeleton v-if="loadingTopics || (loading && !session)" variant="cards" :delay-ms="0" label="正在准备双视角工程研讨立论…" />
    <div v-else-if="!session" class="db-empty">
      请选择上方任一经典软件工程权衡议题，开启双角色循证微研讨。
    </div>
    <ContentSwapStage
      v-else
      :swap-key="session?.debateId ?? ''"
      variant="slide"
    >
      <div class="db-session-stage">
        <div class="db-columns">
        <article class="db-speaker-card pro">
          <div class="db-speaker-head">
            <strong>{{ session.advocate.roleName }}</strong>
            <span>立足「{{ session.advocate.stanceConcept }}」</span>
          </div>
          <p class="db-arg">{{ session.advocate.argumentText }}</p>
          <div v-if="session.advocate.evidenceTriples.length" class="db-evidence">
            <span v-for="(e, i) in session.advocate.evidenceTriples" :key="i" class="db-ev-pill">{{ e }}</span>
          </div>
        </article>
        <article class="db-speaker-card con">
          <div class="db-speaker-head">
            <strong>{{ session.reviewer.roleName }}</strong>
            <span>立足「{{ session.reviewer.stanceConcept }}」</span>
          </div>
          <p class="db-arg">{{ session.reviewer.argumentText }}</p>
          <div v-if="session.reviewer.evidenceTriples.length" class="db-evidence">
            <span v-for="(e, i) in session.reviewer.evidenceTriples" :key="i" class="db-ev-pill">{{ e }}</span>
          </div>
        </article>
      </div>

      <div class="db-verdict-box">
        <p class="db-guide">{{ session.guidingQuestion }}</p>
        <textarea
          v-model="verdictText"
          rows="3"
          maxlength="2000"
          placeholder="输入你的工程权衡裁决与适用前提（至少 10 字）..."
          aria-label="工程权衡裁决"
          data-testid="debate-verdict-input"
        />
        <div class="db-verdict-actions">
          <small>已输入 {{ verdictText.trim().length }} 字</small>
          <button type="button" class="db-btn-primary" :disabled="submitting || verdictText.trim().length < 10" data-testid="debate-verdict-submit" @click="submitVerdict">
            <Send :size="13" aria-hidden="true" />
            <span>{{ submitting ? '点评中…' : '提交我的工程裁决' }}</span>
          </button>
        </div>
      </div>

      <div v-if="verdict" class="db-feedback" data-testid="debate-verdict-feedback">
        <div class="db-fb-head">
          <span class="db-score-pill">权衡思维分 {{ verdict.tradeOffScore }}</span>
          <span>正方覆盖：{{ verdict.mentionsPro ? '已提及' : '未提及' }} · 反方覆盖：{{ verdict.mentionsCon ? '已提及' : '未提及' }} · 引用证据 {{ verdict.citedEvidenceCount }} 条</span>
        </div>
        <p class="db-fb-text">{{ verdict.feedback }}</p>
      </div>
      </div>
    </ContentSwapStage>
  </section>
</template>

<style scoped>
.debate-sandbox-panel {
  display: grid;
  gap: 14px;
  padding: 18px 20px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
}

.db-head {
  display: grid;
  gap: 10px;
}

.db-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--text);
  font-size: var(--fs-body);
}

.db-title h1 {
  margin: 0;
  font-size: var(--fs-title-sm);
  font-weight: 600;
  color: var(--text);
}

.db-sub {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 400;
}

.db-topic-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.db-topic-chip {
  min-height: 30px;
  padding: 4px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}

.db-topic-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.db-error {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}
.db-retry-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 0 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface);
  color: var(--text);
  font-size: var(--fs-caption);
  cursor: pointer;
}

.db-empty {
  padding: 16px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.db-session-stage {
  display: grid;
  gap: 14px;
  min-width: 0;
}

.db-columns {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.db-speaker-card {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.db-speaker-card.pro {
  border-top: 3px solid var(--accent);
}

.db-speaker-card.con {
  border-top: 3px solid var(--warning);
}

.db-speaker-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  font-size: var(--fs-small);
  color: var(--text);
}

.db-speaker-head span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.db-arg {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.db-evidence {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.db-ev-pill {
  padding: 2px 6px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.db-verdict-box {
  display: grid;
  gap: 8px;
}

.db-guide {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
}

.db-verdict-box textarea {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--text);
  font: inherit;
  font-size: var(--fs-small);
  resize: vertical;
}

.db-verdict-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.db-btn-primary {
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

.db-btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.db-feedback {
  display: grid;
  gap: 6px;
  padding: 12px 14px;
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
  border: 1px solid var(--border-focus);
}

.db-fb-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-caption);
  color: var(--text-muted);
}

.db-score-pill {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-weight: 600;
}

.db-fb-text {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}

@media (max-width: 900px) {
  .db-columns {
    grid-template-columns: 1fr;
  }
}
</style>
