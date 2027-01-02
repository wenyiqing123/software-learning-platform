<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, ArrowRight, BookOpen, CheckCircle2, CircleAlert, Eye, GraduationCap, Layers, Lightbulb, Network, RotateCw } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import { courseDomainApi } from '../api/domainServices'
import type { FlashcardItem } from '../api/flashcards'
import { getSpacedRatingPreviews } from '../domain/graphAlgorithms'
import SectionHeading from '../components/SectionHeading.vue'
import FeedbackState from '../components/FeedbackState.vue'
import ContentSkeleton from '../components/ContentSkeleton.vue'
import SkeletonCrossfade from '../components/SkeletonCrossfade.vue'
import KbdBadge from '../components/KbdBadge.vue'
import FlipCard3D from '../components/FlipCard3D.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import { vReveal } from '../directives/vReveal'
import { vSquashTrack } from '../directives/vSquashTrack'

interface Course { id: number; name: string; term: string }

const route = useRoute()
const router = useRouter()

const courses = ref<Course[]>([])
const courseId = ref<number | undefined>(Number(route.query.courseId) || undefined)
const dueOnly = ref(false)
const scopeSwapKey = computed(() => `${dueOnly.value}-${courseId.value ?? ''}`)
const scopeSwapDir = ref<1 | -1>(1)
const cardSlideDir = ref<1 | -1>(1)
watch(
  [dueOnly, courseId],
  ([nextDue, nextCourse], [prevDue, prevCourse]) => {
    if (nextDue !== prevDue) {
      scopeSwapDir.value = nextDue ? 1 : -1
      return
    }
    if (nextCourse !== prevCourse) {
      scopeSwapDir.value = 1
    }
  },
  { flush: 'sync' },
)
const cards = ref<FlashcardItem[]>([])
const currentIndex = ref(0)
const flipped = ref(false)
const cardResetEpoch = ref(0)
const loading = ref(true)
const hasLoadedOnce = ref(false)
const submitting = ref(false)
const error = ref('')
const feedbackNotice = ref('')
const sessionReviewedCount = ref(0)
let cardLoadSeq = 0
let hintReqSeq = 0

interface KgHintTriple {
  source: string
  label: string
  target: string
  revealed: boolean
}

const hintOpen = ref(false)
const hintLoading = ref(false)
const hintError = ref('')
const hintUnavailable = ref(false)
const hintTriples = ref<KgHintTriple[]>([])

function resetKgHintState() {
  hintReqSeq += 1
  hintOpen.value = false
  hintLoading.value = false
  hintError.value = ''
  hintUnavailable.value = false
  hintTriples.value = []
}

function extractHintTriples(edges: unknown[], evidence: unknown[]): KgHintTriple[] {
  const out: KgHintTriple[] = []
  const seen = new Set<string>()
  const push = (source: unknown, label: unknown, target: unknown) => {
    const s = typeof source === 'string' ? source.trim() : ''
    const l = typeof label === 'string' ? label.trim() : ''
    const t = typeof target === 'string' ? target.trim() : ''
    if (!s || !l || !t) return
    const key = `${s}|${l}|${t}`
    if (seen.has(key)) return
    seen.add(key)
    out.push({ source: s, label: l, target: t, revealed: false })
  }
  for (const edge of edges) {
    if (out.length >= 3) break
    if (edge && typeof edge === 'object') {
      const e = edge as Record<string, unknown>
      push(e.source, e.label ?? e.relation ?? e.predicate, e.target)
    }
  }
  if (out.length < 3) {
    for (const ev of evidence) {
      if (out.length >= 3) break
      if (ev && typeof ev === 'object') {
        const item = ev as Record<string, unknown>
        push(
          item.source ?? item.subject ?? item.head,
          item.label ?? item.predicate ?? item.relation,
          item.target ?? item.object ?? item.tail,
        )
      }
    }
  }
  return out
}

async function toggleKgHint() {
  const card = currentCard.value
  if (!card) return
  if (hintOpen.value) {
    resetKgHintState()
    return
  }
  const entity = card.graphEntity || card.name
  const seq = ++hintReqSeq
  hintOpen.value = true
  hintLoading.value = true
  hintError.value = ''
  hintUnavailable.value = false
  hintTriples.value = []
  try {
    const res = await learningApi.graph(entity)
    if (seq !== hintReqSeq) return
    if (res?.available === false) {
      hintUnavailable.value = true
      return
    }
    hintTriples.value = extractHintTriples(
      Array.isArray(res?.edges) ? res.edges : [],
      Array.isArray(res?.evidence) ? res.evidence : [],
    )
  } catch (cause) {
    if (seq !== hintReqSeq) return
    hintError.value = apiError(cause, '知识图谱骨架线索暂时无法读取，请稍后重试。')
  } finally {
    if (seq === hintReqSeq) {
      hintLoading.value = false
    }
  }
}

function revealKgHint(index: number) {
  const target = hintTriples.value[index]
  if (target) target.revealed = true
}

const ratingPreviews = getSpacedRatingPreviews()

const dueCount = computed(() => cards.value.filter((c) => c.due).length)
const currentCard = computed(() => cards.value[currentIndex.value] ?? null)
const cardResetKey = computed(() =>
  currentCard.value ? `${currentCard.value.knowledgePointId}:${currentIndex.value}:${cardResetEpoch.value}` : 'empty',
)

function resetCardToFront() {
  cardResetEpoch.value += 1
  flipped.value = false
  resetKgHintState()
}

async function loadCourses() {
  try {
    courses.value = await courseDomainApi.listCourses<Course[]>()
  } catch {
    courses.value = []
  }
}

async function loadCards(keepIndex = false) {
  const seq = ++cardLoadSeq
  loading.value = true
  error.value = ''
  try {
    const list = await learningApi.flashcards({
      ...(courseId.value ? { courseId: courseId.value } : {}),
      dueOnly: dueOnly.value,
    })
    if (seq !== cardLoadSeq) return
    cards.value = Array.isArray(list) ? list : []
    if (!keepIndex || currentIndex.value >= cards.value.length) {
      currentIndex.value = 0
    }
    resetCardToFront()
    hasLoadedOnce.value = true
  } catch (cause) {
    if (seq === cardLoadSeq) {
      error.value = apiError(cause, '主动回忆闪卡暂时无法加载，请稍后重试。')
      cards.value = []
    }
  } finally {
    if (seq === cardLoadSeq) {
      loading.value = false
    }
  }
}

function toggleFlip() {
  if (!currentCard.value || submitting.value) return
  flipped.value = !flipped.value
}

function goPrev() {
  if (!cards.value.length) return
  cardSlideDir.value = -1
  currentIndex.value = (currentIndex.value - 1 + cards.value.length) % cards.value.length
  resetCardToFront()
}

function goNext() {
  if (!cards.value.length) return
  cardSlideDir.value = 1
  currentIndex.value = (currentIndex.value + 1) % cards.value.length
  resetCardToFront()
}

async function submitRecall(rating: 0 | 1 | 2 | 3) {
  const card = currentCard.value
  if (!card || submitting.value) return
  const seq = cardLoadSeq
  submitting.value = true
  error.value = ''
  feedbackNotice.value = ''
  try {
    const updated = await learningApi.reviewFlashcard(card.knowledgePointId, rating)
    if (seq !== cardLoadSeq) return
    window.dispatchEvent(new Event('learning:changed'))
    sessionReviewedCount.value += 1
    const preview = ratingPreviews.find((p) => p.rating === rating)
    const nextInterval = updated.intervalMinutes
    const scheduleText = nextInterval && nextInterval >= 1440
      ? `${Math.round(nextInterval / 1440)} 天后`
      : nextInterval
        ? `${nextInterval} 分钟后`
        : (preview?.correctText || '稍后')
    const fireText = updated.implicitCredits?.length
      ? `（同时隐式巩固先修：${updated.implicitCredits.join('、')}）`
      : ''
    feedbackNotice.value = `已记录「${card.name}」回忆评价，FSRS-DSR 安排于 ${scheduleText} 再次复习${fireText}`

    if (dueOnly.value && !updated.due) {
      cardSlideDir.value = 1
      cards.value = cards.value.filter((item) => item.knowledgePointId !== card.knowledgePointId)
      if (currentIndex.value >= cards.value.length) {
        currentIndex.value = 0
      }
      resetCardToFront()
    } else {
      cards.value = cards.value.map((item) =>
        item.knowledgePointId === updated.knowledgePointId ? updated : item,
      )
      goNext()
    }
  } catch (cause) {
    if (seq === cardLoadSeq) error.value = apiError(cause, '保存闪卡复习结果失败，请稍后重试。')
  } finally {
    submitting.value = false
  }
}

function onCourseFilterChange() {
  feedbackNotice.value = ''
  void loadCards(false)
}

function setDueOnlyMode(nextDueOnly: boolean) {
  if (dueOnly.value === nextDueOnly) return
  dueOnly.value = nextDueOnly
  feedbackNotice.value = ''
  void loadCards(false)
}

function openReading(card: FlashcardItem) {
  void router.push({
    path: '/courses',
    query: {
      courseId: String(card.courseId),
      knowledgePointId: String(card.knowledgePointId),
      ...(card.sectionId ? { sectionId: String(card.sectionId) } : {}),
    },
  })
}

function openGraph(card: FlashcardItem) {
  void router.push({
    path: '/knowledge',
    query: { entity: card.graphEntity || card.name, courseId: String(card.courseId) },
  })
}

function openFeynman(card: FlashcardItem) {
  void router.push({
    path: '/tutor',
    query: {
      activity: 'feynman',
      courseId: String(card.courseId),
      knowledgePointId: String(card.knowledgePointId),
      entity: card.graphEntity || card.name,
    },
  })
}

function onFlashcardKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  if (event.altKey || event.ctrlKey || event.metaKey || target?.closest('input, textarea, select, [contenteditable="true"]')) {
    return
  }
  if (!currentCard.value || loading.value) return
  if (event.code === 'Space') {
    event.preventDefault()
    toggleFlip()
    return
  }
  if (event.key === 'ArrowLeft') {
    event.preventDefault()
    goPrev()
    return
  }
  if (event.key === 'ArrowRight') {
    event.preventDefault()
    goNext()
    return
  }
  if (flipped.value && !submitting.value && ['1', '2', '3', '4'].includes(event.key)) {
    event.preventDefault()
    void submitRecall((Number(event.key) - 1) as 0 | 1 | 2 | 3)
  }
}

watch(
  () => route.query.courseId,
  (raw) => {
    if (route.path !== '/flashcards') return
    const next = Number(raw) || undefined
    if (next !== courseId.value) {
      courseId.value = next
      void loadCards(false)
    }
  },
)

onMounted(async () => {
  window.addEventListener('keydown', onFlashcardKeydown)
  await loadCourses()
  await loadCards(false)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onFlashcardKeydown)
})
</script>

<template>
  <div class="page-stack flashcards-page">
    <SectionHeading
      v-reveal
      title="概念闪卡"
      description="主动回忆核心定义并按熟练度排期复习"
    >
      <div class="flashcard-filters">
        <label class="flashcard-course-select">
          <span>课程</span>
          <select v-model.number="courseId" aria-label="闪卡筛选课程" @change="onCourseFilterChange">
            <option :value="undefined">全部课程</option>
            <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.name }} · {{ c.term }}</option>
          </select>
        </label>
        <div v-squash-track="{ variant: 'accent-soft' }" class="flashcard-mode-tabs" role="tablist" aria-label="闪卡范围切换">
          <button
            type="button"
            role="tab"
            class="flashcard-mode-tab"
            :class="{ active: !dueOnly }"
            :aria-selected="!dueOnly"
            data-testid="flashcards-tab-all"
            @click="setDueOnlyMode(false)"
          >
            全部卡片
          </button>
          <button
            type="button"
            role="tab"
            class="flashcard-mode-tab"
            :class="{ active: dueOnly }"
            :aria-selected="dueOnly"
            data-testid="flashcards-tab-due"
            @click="setDueOnlyMode(true)"
          >
            仅到期回忆
          </button>
        </div>
      </div>
    </SectionHeading>

    <section class="flashcard-metrics" aria-label="闪卡队列统计">
      <div class="flashcard-stat">
        <span>当前队列</span>
        <strong>{{ cards.length }} 张</strong>
      </div>
      <div class="flashcard-stat">
        <span>待到期回忆</span>
        <strong>{{ dueCount }} 张</strong>
      </div>
      <div class="flashcard-stat">
        <span>本轮已自评</span>
        <strong>{{ sessionReviewedCount }} 张</strong>
      </div>
      <span class="flashcard-shortcut-hint">
        <span>快捷键：</span>
        <KbdBadge :keys="['Space']" /><span>翻面</span>
        <KbdBadge :keys="['←', '→']" separator="/" /><span>切卡</span>
        <KbdBadge :keys="['1', '4']" separator="~" /><span>评分</span>
      </span>
    </section>

    <div v-if="error" class="inline-notice error-notice" role="alert">
      <CircleAlert :size="16" /><span>{{ error }}</span>
      <button class="text-button" @click="loadCards(true)">重试</button>
    </div>
    <div v-if="feedbackNotice" class="inline-notice success" role="status" data-testid="flashcards-notice">
      <CheckCircle2 :size="16" /><span>{{ feedbackNotice }}</span>
    </div>

    <SkeletonCrossfade
      :loading="!hasLoadedOnce && loading"
      :has-content="hasLoadedOnce"
      :delay-ms="150"
      :min-display-ms="220"
      min-height="300px"
      label="正在整理知识点闪卡"
    >
      <template #skeleton="{ exiting }">
        <ContentSkeleton variant="flashcard" :delay-ms="0" :exiting="exiting" label="正在整理知识点闪卡" />
      </template>

      <ContentSwapStage
        :swap-key="scopeSwapKey"
        :direction="scopeSwapDir"
        variant="slide"
      >
      <FeedbackState
        v-if="!currentCard"
        :empty="true"
        :empty-title="dueOnly ? '太棒了！当前没有待回忆的概念闪卡' : '当前课程暂未配置启用知识点'"
        :empty-text="dueOnly ? '你可以切换为“全部卡片”主动复习，或前往每日计划与练习。' : '选择其他课程后再试。'"
        :empty-action-label="dueOnly ? '查看全部卡片' : ''"
        @action="setDueOnlyMode(false)"
      />

      <section v-else class="flashcard-stage-wrap" aria-label="闪卡交互练习区">
      <div class="flashcard-stage-top">
        <span>第 {{ currentIndex + 1 }} / {{ cards.length }} 张 · {{ currentCard.courseName }}</span>
        <span class="flashcard-due-badge" :class="{ 'is-due': currentCard.due }">
          {{ currentCard.due ? '待回忆' : '未到期' }} · 已练 {{ currentCard.reviewCount }} 次
        </span>
      </div>

      <ContentSwapStage
        :swap-key="currentCard?.knowledgePointId ?? currentIndex"
        :direction="cardSlideDir"
        variant="slide"
        :clip="false"
      >
      <FlipCard3D
        v-model:flipped="flipped"
        class="flashcard-card"
        :disabled="submitting"
        :instant-reset-key="cardResetKey"
        aria-label-front="闪卡正面：点击或按空格键翻面查看解析"
        aria-label-back="闪卡背面：点击空白处或按空格键翻回正面"
        surface-test-id="flashcard-surface"
        front-test-id="flashcard-front"
        back-test-id="flashcard-back"
      >
        <template #front>
          <div class="flashcard-front-body">
            <div class="flashcard-face-eyebrow">
              <Layers :size="15" aria-hidden="true" />
              <span>{{ currentCard.chapterName || currentCard.courseName }}</span>
            </div>
            <h2 class="flashcard-concept">{{ currentCard.name }}</h2>
            <p class="flashcard-entity-pill">图谱实体：{{ currentCard.graphEntity || currentCard.name }}</p>
            <p class="flashcard-prompt-copy">请尝试不看提示，口头复述该概念的核心定义、工程用途及常见联系…</p>
            <div class="flashcard-hint-actions" @click.stop @keydown.space.stop>
              <button
                type="button"
                class="button button-outline button-small"
                data-testid="flashcard-kg-hint-toggle"
                :aria-expanded="hintOpen"
                @click.stop="toggleKgHint"
              >
                <Lightbulb :size="14" aria-hidden="true" />
                {{ hintOpen ? '收起图谱线索' : '三元组骨架提示' }}
              </button>
            </div>
            <div
              v-if="hintOpen"
              class="flashcard-hint-box"
              data-testid="flashcard-kg-hint-box"
              role="region"
              aria-label="知识图谱三元组骨架线索"
              @click.stop
              @keydown.space.stop
            >
              <p v-if="hintLoading" class="flashcard-hint-meta">正在检索图谱三元组骨架…</p>
              <p v-else-if="hintUnavailable" class="flashcard-hint-meta">知识图谱服务暂未在线，暂时无法加载骨架线索。</p>
              <p v-else-if="hintError" class="flashcard-hint-meta">{{ hintError }}</p>
              <p v-else-if="!hintTriples.length" class="flashcard-hint-meta">当前概念暂未检索到可展示的三元组线索。</p>
              <ul v-else class="flashcard-hint-list">
                <li v-for="(triple, tIdx) in hintTriples" :key="`${triple.source}-${triple.target}-${tIdx}`" class="flashcard-hint-item">
                  <span class="flashcard-hint-triple">
                    <strong>{{ triple.source }}</strong>
                    <span class="flashcard-hint-rel" :class="{ 'is-revealed': triple.revealed }">
                      {{ triple.revealed ? triple.label : '？' }}
                    </span>
                    <strong>{{ triple.target }}</strong>
                  </span>
                  <button
                    v-if="!triple.revealed"
                    type="button"
                    class="text-button"
                    :data-testid="`flashcard-kg-hint-reveal-${tIdx}`"
                    @click.stop="revealKgHint(tIdx)"
                  >
                    揭晓关系
                  </button>
                </li>
              </ul>
            </div>
            <span class="flashcard-flip-cta"><Eye :size="15" aria-hidden="true" />点击卡片或按空格键查看参考要点</span>
          </div>
        </template>

        <template #back="{ toggle }">
          <div class="flashcard-back-body">
            <div class="flashcard-back-head">
              <div>
                <small>{{ currentCard.sectionTitle || currentCard.chapterName || currentCard.courseName }}</small>
                <h2>{{ currentCard.name }}</h2>
              </div>
              <button
                type="button"
                class="button button-outline button-small"
                data-testid="flashcard-flip-back-btn"
                @click="toggle"
              >
                <RotateCw :size="14" aria-hidden="true" />翻回正面
              </button>
            </div>

            <div class="flashcard-summary-box">
              <strong>核心要点</strong>
              <p>{{ currentCard.summary || '可结合对应课程小节与知识图谱回顾详细解释。' }}</p>
            </div>

            <div class="flashcard-evidence-row">
              <button
                type="button"
                class="flashcard-entity-link"
                data-testid="flashcard-entity-jump"
                @click="openGraph(currentCard)"
              >
                <Network :size="14" aria-hidden="true" />
                <span>关联图谱依据：{{ currentCard.graphEntity || currentCard.name }}</span>
              </button>
            </div>

            <div v-if="currentCard.objectives.length" class="flashcard-objectives">
              <strong>关联学习目标</strong>
              <ul>
                <li v-for="(obj, oIdx) in currentCard.objectives" :key="oIdx">{{ obj }}</li>
              </ul>
            </div>

            <div class="flashcard-links">
              <button
                type="button"
                class="text-button"
                data-testid="flashcard-open-reading"
                @click="openReading(currentCard)"
              >
                <BookOpen :size="14" aria-hidden="true" />课程阅读
              </button>
              <button
                type="button"
                class="text-button"
                data-testid="flashcard-open-graph"
                @click="openGraph(currentCard)"
              >
                <Network :size="14" aria-hidden="true" />知识图谱
              </button>
              <button
                type="button"
                class="text-button"
                data-testid="flashcard-open-feynman"
                @click="openFeynman(currentCard)"
              >
                <GraduationCap :size="14" aria-hidden="true" />费曼试讲
              </button>
              <span class="flashcard-back-hint">点击空白处或按空格键翻回正面</span>
            </div>
          </div>
        </template>
      </FlipCard3D>
      </ContentSwapStage>

      <div class="flashcard-controls">
        <button type="button" class="button button-outline" :disabled="cards.length <= 1" data-testid="flashcard-prev" @click="goPrev">
          <ArrowLeft :size="15" />上一张
        </button>

        <ContentSwapStage
          class="flashcard-action-stage"
          :class="{ 'is-rating': flipped }"
          :swap-key="flipped"
          variant="rise"
          :clip="false"
        >
          <div v-if="!flipped" class="flashcard-reveal-wrap">
            <button type="button" class="button button-dark" data-testid="flashcard-flip-btn" @click="toggleFlip">
              <Eye :size="15" />显示答案并自评
            </button>
          </div>
          <div v-else class="flashcard-rating-grid" role="group" aria-label="主动回忆自评反馈">
            <button
              v-for="item in ratingPreviews"
              :key="item.rating"
              type="button"
              class="flashcard-rate-btn"
              :class="`rate-${item.rating}`"
              :disabled="submitting"
              :data-testid="`flashcard-rate-${item.rating}`"
              @click="submitRecall(item.rating)"
            >
              <strong>{{ item.rating + 1 }}. {{ item.label }}</strong>
              <small>{{ item.correctText }}</small>
            </button>
          </div>
        </ContentSwapStage>

        <button type="button" class="button button-outline" :disabled="cards.length <= 1" data-testid="flashcard-next" @click="goNext">
          下一张<ArrowRight :size="15" />
        </button>
      </div>
      </section>
      </ContentSwapStage>
    </SkeletonCrossfade>
  </div>
</template>

<style scoped>
.flashcards-page { min-width: 0; }
.flashcard-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; min-width: 0; }
.flashcard-course-select { display: inline-flex; align-items: center; gap: 8px; min-width: 0; max-width: 100%; color: var(--text-muted); font-size: var(--fs-small); }
.flashcard-course-select select { min-height: var(--control-height-small); min-width: 0; max-width: 100%; }
.flashcard-mode-tabs { display: inline-flex; gap: 4px; padding: 3px; background: var(--surface); border: 1px solid var(--border-default); border-radius: var(--radius-sm); }
.flashcard-mode-tab { min-height: 28px; padding: 4px 12px; border: 0; border-radius: var(--radius-xs); background: transparent; color: var(--text-muted); font-size: var(--fs-small); font-weight: 600; cursor: pointer; }
.flashcard-mode-tab.active { color: var(--accent-strong); background: var(--accent-soft); }

.flashcard-metrics { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 24px; padding: 12px 16px; background: var(--surface-tint); border-radius: var(--radius-md); }
.flashcard-stat { display: flex; align-items: baseline; gap: 8px; font-size: var(--fs-small); color: var(--text-muted); }
.flashcard-stat strong { font-size: var(--fs-title-sm); color: var(--text); font-variant-numeric: tabular-nums; }
.flashcard-shortcut-hint { margin-left: auto; display: inline-flex; flex-wrap: wrap; align-items: center; gap: 6px; font-size: var(--fs-caption); color: var(--text-subtle); }

.flashcard-stage-wrap { display: grid; gap: 16px; max-width: 820px; width: 100%; min-width: 0; margin: 0 auto; }
.flashcard-stage-top { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; color: var(--text-muted); font-size: var(--fs-small); font-variant-numeric: tabular-nums; }
.flashcard-due-badge { padding: 4px 12px; border-radius: var(--radius-pill); background: var(--surface-tint); color: var(--text-muted); font-size: var(--fs-caption); font-weight: 600; font-variant-numeric: tabular-nums; }
.flashcard-due-badge.is-due { background: var(--warning-soft); color: var(--warning-strong); }

.flashcard-card {
  --flip-padding: 28px;
  --flip-surface: var(--surface);
  --flip-back-surface: var(--surface);
  min-height: 300px;
}

.flashcard-front-body {
  flex: 1;
  width: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  gap: 16px;
}
.flashcard-face-eyebrow { display: inline-flex; align-items: center; gap: 6px; color: var(--text-subtle); font-size: var(--fs-small); font-weight: 600; }
.flashcard-concept { margin: 0; font-size: var(--fs-display-lg); color: var(--text); line-height: 1.3; overflow-wrap: anywhere; }
.flashcard-entity-pill { margin: 0; padding: 4px 12px; max-width: 100%; border-radius: var(--radius-pill); background: var(--accent-soft); color: var(--accent-strong); font-size: var(--fs-small); font-weight: 600; overflow-wrap: anywhere; }
.flashcard-prompt-copy { margin: 4px 0 0; max-width: 52ch; color: var(--text-muted); font-size: var(--fs-body); line-height: 1.65; }
.flashcard-hint-actions { display: flex; justify-content: center; }
.flashcard-hint-box { width: min(560px, 100%); padding: 10px 14px; border: 1px dashed var(--border-default); border-radius: var(--radius-sm); background: var(--surface-tint); text-align: left; }
.flashcard-hint-meta { margin: 0; color: var(--text-muted); font-size: var(--fs-caption); text-align: center; }
.flashcard-hint-list { margin: 0; padding: 0; list-style: none; display: grid; gap: 8px; }
.flashcard-hint-item { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 6px 12px; font-size: var(--fs-small); color: var(--text); }
.flashcard-hint-triple { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 6px; min-width: 0; overflow-wrap: anywhere; }
.flashcard-hint-rel { display: inline-flex; align-items: center; justify-content: center; min-width: 28px; padding: 1px 8px; border-radius: var(--radius-pill); background: var(--surface); border: 1px solid var(--border-default); color: var(--text-muted); font-size: var(--fs-caption); font-weight: 600; }
.flashcard-hint-rel.is-revealed { background: var(--accent-soft); border-color: var(--accent); color: var(--accent-strong); }
.flashcard-flip-cta { margin-top: 8px; display: inline-flex; align-items: center; gap: 6px; color: var(--accent-strong); font-size: var(--fs-small); font-weight: 600; }

.flashcard-back-body {
  flex: 1;
  width: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.flashcard-back-head { display: flex; align-items: flex-start; justify-content: space-between; flex-wrap: wrap; gap: 12px; padding-bottom: 12px; border-bottom: 1px solid var(--border-soft); }
.flashcard-back-head > div { min-width: 0; flex: 1; }
.flashcard-back-head small { color: var(--text-subtle); font-size: var(--fs-caption); }
.flashcard-back-head h2 { margin: 4px 0 0; font-size: var(--fs-display); color: var(--text); overflow-wrap: anywhere; }
.flashcard-summary-box,
.flashcard-objectives { display: grid; gap: 6px; min-width: 0; }
.flashcard-summary-box strong,
.flashcard-objectives strong { font-size: var(--fs-small); color: var(--accent-strong); }
.flashcard-summary-box p { margin: 0; color: var(--text); font-size: var(--fs-reading); line-height: 1.7; overflow-wrap: anywhere; }
.flashcard-evidence-row { display: flex; flex-wrap: wrap; gap: 8px; }
.flashcard-entity-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  min-height: 36px;
  padding: 6px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-small);
  font-weight: 600;
  text-align: left;
  overflow-wrap: anywhere;
  cursor: pointer;
  transition: border-color var(--motion), background-color var(--motion);
}
.flashcard-entity-link:hover { border-color: var(--border-focus); }
.flashcard-objectives ul { margin: 0; padding-left: 20px; color: var(--text-muted); font-size: var(--fs-body); line-height: 1.65; overflow-wrap: anywhere; }
.flashcard-links {
  margin-top: auto;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px 16px;
  padding-top: 12px;
  border-top: 1px solid var(--border-soft);
}
.flashcard-links .text-button { min-height: 36px; }
.flashcard-back-hint { margin-left: auto; color: var(--text-subtle); font-size: var(--fs-caption); }

.flashcard-controls { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; }
.flashcard-action-stage { flex: 1; min-width: 0; }
.flashcard-reveal-wrap { flex: 1; display: flex; justify-content: center; }
.flashcard-rating-grid { flex: 1; display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.flashcard-rate-btn { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 2px; min-height: 54px; padding: 8px; border: 1px solid var(--border-default); border-radius: var(--radius-sm); background: var(--surface); color: var(--text); font-variant-numeric: tabular-nums; cursor: pointer; transition: border-color var(--motion), background-color var(--motion); }
.flashcard-rate-btn strong { font-size: var(--fs-small); }
.flashcard-rate-btn small { font-size: var(--fs-caption); color: var(--text-muted); }
.flashcard-rate-btn.rate-0:hover { border-color: var(--danger); background: var(--danger-soft); color: var(--danger); }
.flashcard-rate-btn.rate-1:hover { border-color: var(--warning); background: var(--warning-soft); color: var(--warning-strong); }
.flashcard-rate-btn.rate-2:hover,
.flashcard-rate-btn.rate-3:hover { border-color: var(--border-focus); background: var(--accent-soft); color: var(--accent-strong); }

@media (max-width: 900px) {
  .flashcard-shortcut-hint { width: 100%; margin-left: 0; }
  .flashcard-action-stage.is-rating { width: 100%; flex-basis: 100%; order: -1; }
  .flashcard-rating-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); width: 100%; }
  .flashcard-back-hint { width: 100%; margin-left: 0; }
}
@media (max-width: 620px) {
  .flashcard-metrics {
    padding: var(--card-padding);
  }
  .flashcard-card {
    --flip-padding: var(--card-padding);
    min-height: 260px;
  }
  .flashcard-concept {
    font-size: var(--fs-display);
  }
}
</style>
