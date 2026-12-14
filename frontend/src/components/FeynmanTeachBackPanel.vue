<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import {
  ArrowRight,
  BookOpen,
  CheckSquare,
  ChevronDown,
  CircleAlert,
  CircleCheck,
  Database,
  GraduationCap,
  Layers,
  Network,
  RotateCcw,
  SendHorizontal,
  Sparkles,
  Trash2,
} from '@lucide/vue'
import { apiError, learningApi, type FeynmanEvaluateResponse, type KnowledgePoint } from '../api/client'
import { buildMissingTripleRemediations } from '../domain/feynmanRemediation'
import MarkdownContent from './MarkdownContent.vue'
import RealProgressBar from './RealProgressBar.vue'
import { vSquashTrack } from '../directives/vSquashTrack'
import { vFloatingDock } from '../directives/vFloatingDock'

const props = withDefaults(defineProps<{
  initialKnowledgePoint?: string
  courseId?: number
  referenceExcerpt?: string
}>(), {
  initialKnowledgePoint: '',
  courseId: undefined,
  referenceExcerpt: '',
})

const emit = defineEmits<{
  'open-graph': [entity?: string]
}>()

const router = useRouter()

const FEYNMAN_DRAFT_KEY_PREFIX = 'slp:feynman-draft:'
function resolveFeynmanDraftScope(): string {
  if (typeof localStorage === 'undefined') return 'anon'
  return (
    localStorage.getItem('slp-user-id')?.trim()
    || localStorage.getItem('slp-user-name')?.trim()
    || 'anon'
  )
}
function resolveFeynmanDraftKey(scope = resolveFeynmanDraftScope()): string {
  return `${FEYNMAN_DRAFT_KEY_PREFIX}${scope}`
}

interface FeynmanDraftCache {
  topic: string
  explanation: string
}
interface FeynmanRoundSnapshot {
  round: number
  topic: string
  coveredCount: number
  missingCount: number
  misconceptionCount: number
  time: string
}

let activeFeynmanScope = resolveFeynmanDraftScope()

function readDraftCache(scope = activeFeynmanScope): FeynmanDraftCache | null {
  try {
    const raw = window.sessionStorage?.getItem(resolveFeynmanDraftKey(scope))
    if (!raw) return null
    const parsed = JSON.parse(raw) as Partial<FeynmanDraftCache>
    if (typeof parsed.topic !== 'string' || typeof parsed.explanation !== 'string') return null
    return { topic: parsed.topic, explanation: parsed.explanation }
  } catch {
    return null
  }
}

const savedDraft = readDraftCache()
const initialTopicTrimmed = props.initialKnowledgePoint.trim()
const knowledgePoint = ref(initialTopicTrimmed || savedDraft?.topic || '')
const studentExplanation = ref(
  savedDraft && (!initialTopicTrimmed || savedDraft.topic.trim() === initialTopicTrimmed)
    ? savedDraft.explanation
    : '',
)
const isComposing = ref(false)
const points = ref<KnowledgePoint[]>([])
const pointsLoading = ref(false)

const loading = ref(false)
const error = ref('')
const result = ref<FeynmanEvaluateResponse | null>(null)
const diagnosisSynced = ref<{ knowledgePointName: string; comprehensionScore: number } | null>(null)
const rounds = ref<FeynmanRoundSnapshot[]>([])
const explanationRef = ref<HTMLTextAreaElement | null>(null)

watch([knowledgePoint, studentExplanation], ([nextTopic, nextExplanation]) => {
  const key = resolveFeynmanDraftKey(activeFeynmanScope)
  try {
    if (!nextTopic.trim() && !nextExplanation.trim()) {
      window.sessionStorage?.removeItem(key)
      return
    }
    window.sessionStorage?.setItem(
      key,
      JSON.stringify({ topic: nextTopic, explanation: nextExplanation }),
    )
  } catch {
    // 忽略隐私模式或配额导致的存储异常
  }
})

watch(
  () => props.initialKnowledgePoint,
  (next) => {
    const trimmed = next.trim()
    if (trimmed && !knowledgePoint.value.trim()) {
      knowledgePoint.value = trimmed
    }
  },
)

const trimmedTopic = computed(() => knowledgePoint.value.trim())
const trimmedExplanation = computed(() => studentExplanation.value.trim())
const trimmedLength = computed(() => trimmedExplanation.value.length)
const canSubmit = computed(
  () =>
    !loading.value
    && trimmedTopic.value.length > 0
    && trimmedTopic.value.length <= 100
    && trimmedLength.value >= 10
    && studentExplanation.value.length <= 2000,
)

const topicOptions = computed(() => points.value.slice(0, 8))

async function loadCoursePoints() {
  pointsLoading.value = true
  try {
    const list = await learningApi.knowledgePoints(props.courseId)
    points.value = Array.isArray(list) ? list : []
  } catch {
    points.value = []
  } finally {
    pointsLoading.value = false
  }
}

function syncFeynmanSessionBoundary() {
  const token = typeof localStorage !== 'undefined' ? localStorage.getItem('slp-access-token') : null
  const nextScope = resolveFeynmanDraftScope()
  if (!token || nextScope !== activeFeynmanScope) {
    activeFeynmanScope = nextScope
    if (!token) {
      knowledgePoint.value = props.initialKnowledgePoint.trim()
      studentExplanation.value = ''
      error.value = ''
      result.value = null
      diagnosisSynced.value = null
      rounds.value = []
      return
    }
    const restored = readDraftCache(nextScope)
    const initialTrimmed = props.initialKnowledgePoint.trim()
    knowledgePoint.value = initialTrimmed || restored?.topic || ''
    studentExplanation.value = restored && (!initialTrimmed || restored.topic.trim() === initialTrimmed)
      ? restored.explanation
      : ''
    error.value = ''
    result.value = null
    diagnosisSynced.value = null
  }
}

function onFeynmanStorageSync(event: StorageEvent) {
  if (event.key === null || event.key === 'slp-access-token' || event.key === 'slp-user-id' || event.key === 'slp-user-name') {
    syncFeynmanSessionBoundary()
  }
}

onMounted(() => {
  void loadCoursePoints()
  if (typeof window !== 'undefined') {
    window.addEventListener('session:changed', syncFeynmanSessionBoundary)
    window.addEventListener('storage', onFeynmanStorageSync)
  }
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('session:changed', syncFeynmanSessionBoundary)
    window.removeEventListener('storage', onFeynmanStorageSync)
  }
})

watch(() => props.courseId, () => {
  void loadCoursePoints()
})

function selectQuickTopic(point: KnowledgePoint) {
  knowledgePoint.value = (point.graphEntity || point.name || '').trim()
}

function clearForm() {
  studentExplanation.value = ''
  error.value = ''
  result.value = null
  diagnosisSynced.value = null
  try {
    window.sessionStorage?.removeItem(resolveFeynmanDraftKey(activeFeynmanScope))
  } catch {
    // 忽略存储清理异常
  }
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !isComposing.value) {
    event.preventDefault()
    void submit()
  }
}

const currentTopicRounds = computed(() => {
  const key = result.value?.knowledgePoint || trimmedTopic.value
  return rounds.value.filter(item => item.topic === key)
})

const roundDelta = computed(() => {
  const list = currentTopicRounds.value
  if (list.length < 2) return null
  const prev = list[list.length - 2]
  const latest = list[list.length - 1]
  return {
    prevRound: prev.round,
    latestRound: latest.round,
    coveredDiff: latest.coveredCount - prev.coveredCount,
    missingDiff: latest.missingCount - prev.missingCount,
  }
})

const missingRemediations = computed(() => {
  if (!result.value) return []
  return buildMissingTripleRemediations(
    result.value.missingTriples,
    result.value.knowledgePoint || trimmedTopic.value,
    points.value,
    props.courseId,
  )
})

async function syncDiagnosisRecord(response: FeynmanEvaluateResponse, topicKey: string) {
  if (!response.evidenceTriples?.length || typeof learningApi?.recordFeynmanDiagnosis !== 'function') {
    diagnosisSynced.value = null
    return
  }
  const matchedPoint = points.value.find(
    p => p.graphEntity === topicKey || p.name === topicKey || p.name.includes(topicKey) || topicKey.includes(p.name),
  )
  try {
    const saved = await learningApi.recordFeynmanDiagnosis({
      ...(matchedPoint?.id ? { knowledgePointId: matchedPoint.id } : {}),
      knowledgePointName: topicKey,
      ...(props.courseId ? { courseId: props.courseId } : {}),
      coveredCount: response.coveredPoints?.length ?? 0,
      missingCount: response.missingTriples?.length ?? 0,
      misconceptionCount: response.misconceptions?.length ?? 0,
    })
    if (saved && typeof saved.comprehensionScore === 'number') {
      diagnosisSynced.value = {
        knowledgePointName: saved.knowledgePointName || topicKey,
        comprehensionScore: saved.comprehensionScore,
      }
    }
  } catch {
    // 静默容错，不阻断费曼自检结果呈现
  }
}

async function submit() {
  if (!canSubmit.value) return
  loading.value = true
  error.value = ''
  diagnosisSynced.value = null
  try {
    const response = await learningApi.evaluateFeynmanExplanation({
      knowledgePoint: trimmedTopic.value,
      studentExplanation: trimmedExplanation.value,
      ...(props.courseId ? { courseId: props.courseId } : {}),
    })
    result.value = response
    const topicKey = response.knowledgePoint || trimmedTopic.value
    const sameTopicCount = rounds.value.filter(item => item.topic === topicKey).length
    rounds.value.push({
      round: sameTopicCount + 1,
      topic: topicKey,
      coveredCount: response.coveredPoints.length,
      missingCount: response.missingTriples.length,
      misconceptionCount: response.misconceptions.length,
      time: new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }),
    })
    void syncDiagnosisRecord(response, topicKey)
  } catch (cause) {
    error.value = apiError(cause, '费曼图谱自检服务或知识检索暂不可用，已保留你的讲解草稿，请稍后重试。')
  } finally {
    loading.value = false
  }
}

async function applyFollowUpRevision() {
  if (!result.value?.followUpQuestion) return
  const cue = `补充回应追问（${result.value.followUpQuestion}）：`
  if (!studentExplanation.value.includes(cue)) {
    studentExplanation.value = studentExplanation.value.trimEnd()
      ? `${studentExplanation.value.trimEnd()}\n\n${cue}`
      : cue
  }
  await nextTick()
  explanationRef.value?.focus()
}

function jumpToGraph(entity: string) {
  emit('open-graph', entity)
  if (!entity) return
  void router.push({
    path: '/knowledge',
    query: {
      entity,
      ...(props.courseId ? { courseId: String(props.courseId) } : {}),
    },
  })
}
</script>

<template>
  <section class="feynman-scroll" aria-label="费曼以教促学自检区" data-testid="feynman-panel">
    <div class="feynman-shell">
      <header class="feynman-hero">
        <div class="feynman-hero-badge">
          <GraduationCap :size="15" aria-hidden="true" />
          <span>费曼学习法 · 图谱对照自检</span>
        </div>
        <h1 class="feynman-title">费曼“以教促学”自检</h1>
        <p class="section-description">
          请尝试用自己的话向初学者解释该概念的核心定义、作用与关联关系；系统将对照课程知识图谱三元组反馈已覆盖要点与遗漏关联。
        </p>
        <div v-if="referenceExcerpt" class="feynman-reference-box" data-testid="feynman-reference-excerpt">
          <small>课程阅读参考摘录：</small>
          <p>{{ referenceExcerpt }}</p>
        </div>
      </header>

      <form class="feynman-form-surface" @submit.prevent="submit">
        <div class="feynman-field-row">
          <label class="feynman-field-label" for="feynman-topic-input">目标知识点</label>
          <input
            id="feynman-topic-input"
            v-model="knowledgePoint"
            type="text"
            class="feynman-topic-input"
            maxlength="100"
            list="feynman-topic-suggestions"
            placeholder="输入或点击选择知识点，如：黑盒测试、SpringBoot、动态规划"
            data-testid="feynman-topic-input"
          />
          <datalist id="feynman-topic-suggestions">
            <option v-for="point in points" :key="point.id" :value="point.graphEntity || point.name">
              {{ point.name }}
            </option>
          </datalist>
          <div v-if="topicOptions.length" v-squash-track="{ itemSelector: '.feynman-chip-btn', variant: 'surface' }" v-floating-dock="{ itemSelector: '.feynman-chip-btn', variant: 'pill' }" class="feynman-topic-chips" aria-label="课程知识点快选">
            <button
              v-for="point in topicOptions"
              :key="point.id"
              type="button"
              class="feynman-chip-btn"
              :class="{ active: trimmedTopic === (point.graphEntity || point.name) }"
              :disabled="loading"
              @click="selectQuickTopic(point)"
            >
              <span class="dock-label">{{ point.name }}</span>
            </button>
          </div>
          <span v-else-if="pointsLoading" class="feynman-subhint">正在加载课程知识点列表…</span>
        </div>

        <div class="feynman-field-row">
          <label class="feynman-field-label" for="feynman-explanation-input">
            用自己的话向初学者解释（Ctrl/Cmd + Enter 提交）
          </label>
          <textarea
            id="feynman-explanation-input"
            ref="explanationRef"
            v-model="studentExplanation"
            class="feynman-textarea"
            rows="5"
            maxlength="2000"
            placeholder="例如：黑盒测试的核心在于不依赖内部源码实现，直接依据需求规格与外部接口设计等价类和边界值用例，重点验证正常路径与异常边界行为..."
            data-testid="feynman-explanation-input"
            @compositionstart="isComposing = true"
            @compositionend="isComposing = false"
            @keydown="onKeydown"
          ></textarea>
        </div>

        <div class="feynman-form-footer">
          <span class="feynman-char-count" :class="{ 'is-ready': trimmedLength >= 10 }">
            {{ trimmedLength }} / 2000 字（{{ trimmedLength >= 10 ? '已达自检字数要求' : '至少需输入 10 个有效字符' }}）
          </span>
          <div class="feynman-form-actions">
            <button
              type="button"
              class="button button-outline button-small"
              data-testid="feynman-clear-btn"
              :disabled="loading || (!studentExplanation && !result)"
              @click="clearForm"
            >
              <Trash2 :size="14" aria-hidden="true" />
              <span>清空</span>
            </button>
            <button
              type="submit"
              class="button button-dark button-small"
              data-testid="feynman-submit-btn"
              :disabled="!canSubmit"
            >
              <SendHorizontal :size="14" aria-hidden="true" />
              <span>{{ loading ? '正在对照图谱评估…' : '开始图谱自检' }}</span>
            </button>
          </div>
        </div>
      </form>

      <div v-if="error" class="inline-notice" role="alert" data-testid="feynman-error">
        <CircleAlert :size="16" aria-hidden="true" />
        <span>{{ error }}</span>
        <button type="button" class="text-button" :disabled="!canSubmit" @click="submit">重试</button>
      </div>

      <RealProgressBar
        :visible="loading"
        mode="indeterminate"
        size="compact"
        :show-percentage="false"
        :label="`正在只读检索「${trimmedTopic}」课程知识图谱并生成诊断…`"
        detail="黑盒语义评估中，完成后将自动展开图谱对照反馈"
        data-testid="feynman-loading"
      />

      <section v-if="result" class="feynman-report" aria-label="费曼自检诊断结果" data-testid="feynman-result">
        <div class="feynman-report-head">
          <h2>图谱对照自检反馈 · {{ result.knowledgePoint }}</h2>
          <button
            type="button"
            class="text-button"
            @click="jumpToGraph(result.knowledgePoint)"
          >
            <Network :size="14" aria-hidden="true" />
            <span>在图谱中查看</span>
          </button>
        </div>

        <div
          v-if="currentTopicRounds.length"
          class="feynman-rounds-bar"
          data-testid="feynman-rounds-history"
        >
          <span class="feynman-rounds-label">自检迭代记录（{{ currentTopicRounds.length }} 轮）</span>
          <div class="feynman-rounds-chips">
            <span
              v-for="item in currentTopicRounds"
              :key="item.round"
              class="feynman-round-chip"
            >
              第 {{ item.round }} 轮（{{ item.time }}）：覆盖 {{ item.coveredCount }} · 遗漏 {{ item.missingCount }}
            </span>
          </div>
          <span v-if="roundDelta" class="feynman-round-delta">
            较第 {{ roundDelta.prevRound }} 轮：已覆盖 {{ roundDelta.coveredDiff >= 0 ? `+${roundDelta.coveredDiff}` : roundDelta.coveredDiff }} · 遗漏 {{ roundDelta.missingDiff >= 0 ? `+${roundDelta.missingDiff}` : roundDelta.missingDiff }}
          </span>
        </div>

        <div class="feynman-grid">
          <article class="feynman-section-card" data-testid="feynman-covered">
            <h3>
              <CircleCheck :size="15" aria-hidden="true" />
              <span>已覆盖要点</span>
            </h3>
            <ul v-if="result.coveredPoints.length" class="feynman-bullet-list">
              <li v-for="(point, idx) in result.coveredPoints" :key="idx">{{ point }}</li>
            </ul>
            <p v-else class="feynman-empty-note">暂无明确匹配到图谱三元组的要点，建议结合核心定义再梳理一遍。</p>
          </article>

          <article class="feynman-section-card" data-testid="feynman-missing">
            <h3>
              <CircleAlert :size="15" aria-hidden="true" />
              <span>遗漏的图谱关联</span>
            </h3>
            <div v-if="missingRemediations.length" class="feynman-missing-list">
              <div
                v-for="(plan, idx) in missingRemediations"
                :key="`${idx}-${plan.triple.subject}-${plan.triple.predicate}-${plan.triple.object}`"
                class="feynman-missing-item"
              >
                <button
                  type="button"
                  class="feynman-triple-jump"
                  @click="jumpToGraph(plan.graphTarget)"
                >
                  <span class="feynman-triple-text">
                    <strong>{{ plan.triple.subject }}</strong> — {{ plan.triple.predicate }} — {{ plan.triple.object }}
                  </span>
                  <ArrowRight :size="14" aria-hidden="true" />
                </button>
                <div class="feynman-remediation-links" data-testid="feynman-remediation-links">
                  <RouterLink
                    v-if="plan.practiceTarget"
                    :to="plan.practiceTarget"
                    class="remediation-link-pill"
                    data-testid="feynman-remediate-practice"
                  >
                    <CheckSquare :size="12" aria-hidden="true" />
                    <span>练「{{ plan.matchedPoint?.name }}」</span>
                  </RouterLink>
                  <RouterLink
                    v-if="plan.courseTarget"
                    :to="plan.courseTarget"
                    class="remediation-link-pill"
                    data-testid="feynman-remediate-course"
                  >
                    <BookOpen :size="12" aria-hidden="true" />
                    <span>回看课程小节</span>
                  </RouterLink>
                  <RouterLink
                    :to="plan.flashcardsTarget"
                    class="remediation-link-pill"
                    data-testid="feynman-remediate-flashcard"
                  >
                    <Layers :size="12" aria-hidden="true" />
                    <span>复习闪卡</span>
                  </RouterLink>
                </div>
              </div>
            </div>
            <p v-else class="feynman-empty-note">本次未发现明显遗漏的检索图谱关联。</p>
          </article>
        </div>

        <article class="feynman-section-card" data-testid="feynman-misconceptions">
          <h3>
            <Sparkles :size="15" aria-hidden="true" />
            <span>易混纠偏与补充提示</span>
          </h3>
          <div v-if="result.misconceptions.length" class="feynman-markdown-list">
            <MarkdownContent
              v-for="(item, idx) in result.misconceptions"
              :key="idx"
              :content="item"
            />
          </div>
          <p v-else class="feynman-empty-note">暂未发现明显的术语混淆或概念偏差。</p>
        </article>

        <article class="feynman-followup-card" data-testid="feynman-followup">
          <div class="feynman-followup-copy">
            <span class="eyebrow">启发式追问</span>
            <p>{{ result.followUpQuestion }}</p>
          </div>
          <button
            type="button"
            class="button button-outline button-small"
            data-testid="feynman-refine-btn"
            @click="applyFollowUpRevision"
          >
            <RotateCcw :size="14" aria-hidden="true" />
            <span>基于追问继续完善讲解</span>
          </button>
        </article>

        <details
          v-if="result.evidenceTriples.length"
          class="evidence-block"
          data-testid="feynman-evidence-details"
        >
          <summary class="evidence-capsule-summary">
            <Database :size="14" class="evidence-capsule-icon" />
            <span class="evidence-capsule-label">本次对照的 {{ result.evidenceTriples.length }} 条真实图谱证据</span>
            <ChevronDown :size="14" class="evidence-chevron" />
          </summary>
          <div class="evidence-panel">
            <div class="evidence-triple-list">
              <div
                v-for="(triple, idx) in result.evidenceTriples"
                :key="`${idx}-${triple.subject}-${triple.object}`"
                class="evidence-triple"
              >
                <span class="evidence-index-badge">[{{ idx + 1 }}]</span>
                <button
                  type="button"
                  class="triple-subject-link"
                  @click="jumpToGraph(triple.subject)"
                >
                  {{ triple.subject }}
                </button>
                <i class="triple-predicate">— {{ triple.predicate }} —</i>
                <span class="triple-object">{{ triple.object }}</span>
              </div>
            </div>
          </div>
        </details>

        <div v-if="diagnosisSynced" class="feynman-diagnosis-sync" data-testid="feynman-diagnosis-synced">
          <span>
            <CircleCheck :size="14" aria-hidden="true" />
            本次概念复述理解分（{{ Math.round(diagnosisSynced.comprehensionScore) }}%）已同步至「{{ diagnosisSynced.knowledgePointName }}」个人认知诊断画像
          </span>
          <RouterLink class="feynman-sync-link" to="/recommendations">
            查看导学路径 <ArrowRight :size="13" aria-hidden="true" />
          </RouterLink>
        </div>

        <p class="feynman-disclaimer" data-testid="feynman-disclaimer">
          基于当前课程知识图谱三元组对照生成的辅助自检建议，仅供学习参考，不作为正式成绩评定。
        </p>
      </section>
    </div>
  </section>
</template>

<style scoped>
.feynman-scroll {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 24px 36px;
}

.feynman-shell {
  width: 100%;
  max-width: 780px;
  min-width: 0;
  margin: 0 auto;
  display: grid;
  gap: 16px;
}

.feynman-hero {
  display: grid;
  gap: 6px;
}

.feynman-hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  width: max-content;
  padding: 4px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
}

.feynman-title {
  margin: 0;
  font-size: 20px;
  line-height: 1.3;
  color: var(--text);
}

.feynman-form-surface {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.feynman-field-row {
  display: grid;
  gap: 8px;
}

.feynman-field-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.feynman-topic-input,
.feynman-textarea {
  width: 100%;
  padding: 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: 14px;
  line-height: 1.6;
}

.feynman-topic-input {
  min-height: 40px;
}

.feynman-textarea {
  resize: vertical;
  min-height: 120px;
}

.feynman-topic-input:focus,
.feynman-textarea:focus {
  outline: none;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
}

.feynman-topic-chips {
  display: flex;
  flex-wrap: nowrap;
  gap: 6px;
  padding: 12px 6px 8px;
  margin: -12px -6px;
  overflow-x: auto;
  scrollbar-width: none;
}

.feynman-chip-btn {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  padding: 4px 12px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: 12px;
  cursor: pointer;
}

.feynman-chip-btn:hover:not(:disabled) {
  color: var(--dock-selected-text);
  border-color: var(--dock-selected-border);
}

.feynman-chip-btn.active {
  color: var(--dock-selected-text);
  background: var(--dock-selected-bg);
  border-color: var(--dock-selected-border);
  font-weight: 600;
}

.feynman-subhint {
  color: var(--text-muted);
  font-size: 12px;
}

.feynman-form-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
}

.feynman-char-count {
  color: var(--text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.feynman-char-count.is-ready {
  color: var(--accent-strong);
}

.feynman-form-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.feynman-loading-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 12px 16px;
  color: var(--text-muted);
  background: var(--surface-tint);
  border-radius: var(--radius-sm);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.feynman-report {
  display: grid;
  gap: 12px;
  min-width: 0;
}

.feynman-report-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.feynman-report-head h2 {
  margin: 0;
  font-size: 16px;
  color: var(--text);
}

.feynman-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.feynman-section-card {
  display: grid;
  gap: 8px;
  align-content: start;
  min-width: 0;
  padding: 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.feynman-section-card h3 {
  margin: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  color: var(--text);
}

.feynman-section-card h3 svg {
  color: var(--accent-strong);
}

.feynman-bullet-list {
  margin: 0;
  padding-left: 20px;
  display: grid;
  gap: 6px;
  font-size: 14px;
  color: var(--text);
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.feynman-missing-list {
  display: grid;
  gap: 8px;
}

.feynman-missing-item {
  display: grid;
  gap: 5px;
}

.feynman-remediation-links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding-inline-start: 2px;
}

.remediation-link-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  text-decoration: none;
  transition: background-color 150ms cubic-bezier(0.2,0,0,1), border-color 150ms cubic-bezier(0.2,0,0,1);
}

.remediation-link-pill:hover {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.feynman-triple-jump {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  padding: 8px 12px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  text-align: left;
  font-size: 13px;
  cursor: pointer;
}

.feynman-triple-jump:hover {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.feynman-triple-text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.feynman-empty-note {
  margin: 0;
  color: var(--text-muted);
  font-size: 13px;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.feynman-markdown-list {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.feynman-followup-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  min-width: 0;
  padding: 16px;
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-sm);
}

.feynman-followup-copy {
  display: grid;
  gap: 4px;
  min-width: 0;
  flex: 1 1 280px;
}

.feynman-followup-copy .eyebrow {
  margin: 0;
  color: var(--accent-strong);
}

.feynman-followup-copy p {
  margin: 0;
  color: var(--text);
  font-size: 14px;
  font-weight: 550;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.feynman-disclaimer {
  margin: 2px 0 0;
  color: var(--text-subtle);
  font-size: 12px;
  line-height: 1.5;
}

.evidence-block {
  min-width: 0;
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  background: var(--surface-soft);
}

.evidence-capsule-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  cursor: pointer;
  list-style: none;
  color: var(--text-muted);
  font-size: 13px;
}

.evidence-capsule-summary::-webkit-details-marker {
  display: none;
}

.evidence-capsule-icon {
  color: var(--accent-strong);
  flex-shrink: 0;
}

.evidence-capsule-label {
  font-weight: 600;
  color: var(--text);
  font-variant-numeric: tabular-nums;
}

.evidence-chevron {
  margin-left: auto;
  transition: transform var(--motion);
}

.evidence-block[open] .evidence-chevron {
  transform: rotate(180deg);
}

.evidence-panel {
  padding: 0 12px 12px;
}

.evidence-triple-list {
  display: grid;
  gap: 6px;
}

.evidence-triple {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  padding: 6px 8px;
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-xs);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.evidence-index-badge {
  color: var(--accent-strong);
  font-weight: 600;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.triple-subject-link {
  padding: 0;
  color: var(--accent-strong);
  background: transparent;
  border: 0;
  font-weight: 600;
  cursor: pointer;
}

.triple-subject-link:hover {
  text-decoration: underline;
}

.triple-predicate {
  color: var(--text-muted);
  font-style: normal;
}

.triple-object {
  color: var(--text);
}

.feynman-rounds-bar {
  display: grid;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.feynman-rounds-label {
  color: var(--text);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.feynman-rounds-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.feynman-round-chip {
  padding: 2px 8px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.feynman-round-delta {
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.feynman-reference-box {
  min-width: 0;
  margin-top: 10px;
  padding: 12px;
  background: var(--surface-soft);
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-xs);
  text-align: left;
}

.feynman-reference-box small {
  display: block;
  color: var(--accent-strong);
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 4px;
}

.feynman-reference-box p {
  margin: 0;
  color: var(--text-muted);
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.feynman-diagnosis-sync {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  min-width: 0;
  padding: 9px 12px;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.feynman-diagnosis-sync span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.feynman-sync-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--accent-strong);
  font-weight: 600;
  text-decoration: none;
}

.feynman-sync-link:hover {
  text-decoration: underline;
}

@media (max-width: 780px) {
  .feynman-scroll {
    padding: 12px 16px 28px;
  }

  .feynman-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .feynman-scroll {
    padding: 12px var(--card-padding) 28px;
  }

  .feynman-section-card,
  .feynman-followup-card {
    padding: var(--card-padding);
  }
}
</style>
