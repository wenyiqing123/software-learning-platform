<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  ArrowLeft,
  BookOpenText,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Layers,
  RotateCcw,
  RotateCw,
  Sparkles,
} from '@lucide/vue'
import { RouterLink } from 'vue-router'
import FlipCard3D from '../components/FlipCard3D.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import SectionHeading from '../components/SectionHeading.vue'
import { vReveal } from '../directives/vReveal'

type DeckMode = 'wrong' | 'notes'

interface DemoWrongCard {
  id: string
  pointName: string
  errorType: string
  wrongCount: number
  status: 'UNMASTERED' | 'MASTERED'
  stem: string
  rootCause: string
  conceptContrast: string
  relatedTriples: string[]
}

interface DemoNoteCard {
  id: string
  title: string
  courseName: string
  targetName: string
  promptHint: string
  tags: string[]
  content: string
}

const DEMO_WRONG_CARDS: DemoWrongCard[] = [
  {
    id: 'w-1',
    pointName: '软件测试',
    errorType: '概念混淆',
    wrongCount: 2,
    status: 'UNMASTERED',
    stem: '关于软件测试的核心目标与工程定位，下列哪项表述最准确？',
    rootCause: '容易把“测试通过”误等同于“软件完全没有缺陷”。',
    conceptContrast: '测试只能揭示缺陷的存在，不能穷尽证明零缺陷；调试则负责定位并修复已发现的缺陷。',
    relatedTriples: ['软件测试 → 目的 → 发现缺陷', '软件测试 → 区别 → 调试', '软件测试 → 贯穿 → 软件生命周期'],
  },
  {
    id: 'w-2',
    pointName: '黑盒测试',
    errorType: '边界遗漏',
    wrongCount: 3,
    status: 'UNMASTERED',
    stem: '输入年龄范围为 18~60（含边界）时，边界值分析至少应重点验证哪些取值？',
    rootCause: '仅选取了合法区间内部值（如 25、40），遗漏离点 17 与 61。',
    conceptContrast: '等价类划分关注区间代表值，边界值分析补充上点（18、60）与紧邻离点（17、61）。',
    relatedTriples: ['边界值分析 → 补充 → 等价类划分', '黑盒测试 → 依据 → 需求规格说明'],
  },
  {
    id: 'w-3',
    pointName: '数据流图DFD',
    errorType: '命名不规范',
    wrongCount: 1,
    status: 'UNMASTERED',
    stem: '绘制分层 DFD 时，“父图与子图平衡”具体约束什么？',
    rootCause: '子图中新增了父图对应加工中不存在的外部输入数据流。',
    conceptContrast: '父图某加工的输入输出数据流，必须与对应子图边界数据流在数量和含义上保持一致。',
    relatedTriples: ['数据流图DFD → 约束 → 父子图平衡', '加工 → 命名 → 动宾短语'],
  },
  {
    id: 'w-4',
    pointName: 'MySQL',
    errorType: '机制理解偏差',
    wrongCount: 2,
    status: 'MASTERED',
    stem: '执行 DDL（如 ALTER TABLE）后，能否在当前事务中通过 ROLLBACK 回滚？',
    rootCause: '误将 DDL 当作普通 DML 行操作来预期事务回滚。',
    conceptContrast: 'DML（INSERT/UPDATE/DELETE）受事务控制可回滚；MySQL 中 DDL 通常会触发隐式提交。',
    relatedTriples: ['DDL → 触发 → 隐式提交', 'DML → 支持 → 事务回滚'],
  },
  {
    id: 'w-5',
    pointName: '软件维护',
    errorType: '分类混淆',
    wrongCount: 1,
    status: 'UNMASTERED',
    stem: '将系统从 JDK 17 升级适配至 JDK 21 并调整容器运行参数，属于哪类维护？',
    rootCause: '将“适配外部运行环境变化”与“新增业务功能”混为一谈。',
    conceptContrast: '适应性维护应对软硬件环境变化；完善性维护聚焦性能改进与需求扩展；改正性维护修复线上缺陷。',
    relatedTriples: ['适应性维护 → 应对 → 环境变化', '完善性维护 → 聚焦 → 功能扩展'],
  },
]

const DEMO_NOTE_CARDS: DemoNoteCard[] = [
  {
    id: 'n-1',
    title: '错题复盘：软件测试核心定位',
    courseName: '软件测试',
    targetName: '软件测试原则',
    promptHint: '尝试用两句话说出“测试 vs 调试”以及测试的 7 条原则核心。',
    tags: ['错题归因', '闭环复盘'],
    content: '**题干摘要**：关于软件测试的核心目标与工程定位。\n\n**核心结论**：\n- 测试可以**揭示缺陷的存在**，但无法穷尽证明零缺陷；\n- 尽早介入（`Shift-Left`），越晚发现缺陷修复成本越高；\n- 测试与调试分工明确：前者发现并暴露偏差，后者定位并修复根因。',
  },
  {
    id: 'n-2',
    title: 'MySQL 存储引擎对比速记',
    courseName: 'MySQL与数据库',
    targetName: 'MySQL',
    promptHint: '不翻面，回忆 InnoDB 相比 MyISAM 独有的 3 个关键特性。',
    tags: ['高频考点', '事务'],
    content: '### InnoDB 核心特性\n1. **支持事务**：符合 `ACID` 与 `MVCC` 多版本并发控制；\n2. **行级锁**：高并发写入竞争远低于表级锁；\n3. **聚簇索引与外键**：保障实体完整性与参照完整性。\n\n> 适用场景：绝大多数在线交易（OLTP）与强一致性业务表。',
  },
  {
    id: 'n-3',
    title: '等价类划分 + 边界值组合模板',
    courseName: '软件测试',
    targetName: '黑盒测试',
    promptHint: '闭环检查：设计测试用例时应优先覆盖哪 3 类输入？',
    tags: ['用例设计', '黑盒'],
    content: '针对闭区间 `[min, max]` 的标准检查表：\n- **有效等价类**：区间中值 + 上点 `min`、`max`\n- **无效等价类**：小于下界、大于上界、空值/非法类型\n- **关键离点**：`min - 1` 与 `max + 1`\n\n```text\n示例 [18, 60] => 17(离点) / 18(上点) / 35(内点) / 60(上点) / 61(离点)\n```',
  },
  {
    id: 'n-4',
    title: 'HTTP 与 Web 通信无状态特征',
    courseName: '计算机网络',
    targetName: 'Web通信协议',
    promptHint: '想想服务器如何弥补 HTTP 无状态来识别已登录用户？',
    tags: ['协议', '鉴权'],
    content: 'HTTP 本身**无状态**，每次请求相互独立。\n\n常见会话维持方案：\n1. **Cookie + Session**：服务端存状态，客户端带会话标识；\n2. **JWT 无状态令牌**：`Authorization: Bearer <token>` 携带签名声明；\n3. 配合 **Redis 吊销名单** 实现主动登出即时失效。',
  },
]

const deckMode = ref<DeckMode>('wrong')
const activeIndex = ref(0)
const isFlipped = ref(false)
const slideDirection = ref<'prev' | 'next'>('next')
const masteredMap = ref<Record<string, 'known' | 'review'>>({})

const currentDeck = computed<Array<DemoWrongCard | DemoNoteCard>>(() => (
  deckMode.value === 'wrong' ? DEMO_WRONG_CARDS : DEMO_NOTE_CARDS
))

const activeCard = computed(() => currentDeck.value[activeIndex.value] ?? currentDeck.value[0]!)
const activeWrongCard = computed(() => (deckMode.value === 'wrong' ? activeCard.value as DemoWrongCard : null))
const activeNoteCard = computed(() => (deckMode.value === 'notes' ? activeCard.value as DemoNoteCard : null))

const prevCardPreview = computed(() => {
  const len = currentDeck.value.length
  if (len <= 1) return null
  const idx = (activeIndex.value - 1 + len) % len
  return { index: idx, card: currentDeck.value[idx]! }
})

const nextCardPreview = computed(() => {
  const len = currentDeck.value.length
  if (len <= 1) return null
  const idx = (activeIndex.value + 1) % len
  return { index: idx, card: currentDeck.value[idx]! }
})

const knownCountInDeck = computed(() => (
  currentDeck.value.filter((item) => masteredMap.value[item.id] === 'known').length
))

const deckProgressPct = computed(() => {
  const total = currentDeck.value.length
  if (!total) return 0
  return Math.round(((activeIndex.value + 1) / total) * 100)
})

const activeCardMark = computed(() => masteredMap.value[activeCard.value.id] ?? null)

function switchMode(mode: DeckMode) {
  if (deckMode.value === mode) return
  deckMode.value = mode
  activeIndex.value = 0
  isFlipped.value = false
  slideDirection.value = 'next'
}

function goToCard(targetIndex: number) {
  const len = currentDeck.value.length
  if (!len) return
  const normalized = ((targetIndex % len) + len) % len
  if (normalized === activeIndex.value) return
  const forwardDist = (normalized - activeIndex.value + len) % len
  const backwardDist = (activeIndex.value - normalized + len) % len
  slideDirection.value = forwardDist <= backwardDist ? 'next' : 'prev'
  activeIndex.value = normalized
  isFlipped.value = false
}

function stepCard(delta: -1 | 1) {
  const len = currentDeck.value.length
  if (len <= 1) return
  slideDirection.value = delta > 0 ? 'next' : 'prev'
  activeIndex.value = (activeIndex.value + delta + len) % len
  isFlipped.value = false
}

function markCard(state: 'known' | 'review') {
  masteredMap.value = { ...masteredMap.value, [activeCard.value.id]: state }
  if (state === 'known' && currentDeck.value.length > 1) {
    stepCard(1)
  }
}

function resetMarks() {
  const next = { ...masteredMap.value }
  for (const item of currentDeck.value) {
    delete next[item.id]
  }
  masteredMap.value = next
  activeIndex.value = 0
  isFlipped.value = false
}

function previewTitle(card: DemoWrongCard | DemoNoteCard): string {
  if ('stem' in card) return `[${card.pointName}] ${card.errorType}`
  return card.title
}

function previewMeta(card: DemoWrongCard | DemoNoteCard): string {
  if ('stem' in card) return `错 ${card.wrongCount} 次 · ${card.status === 'MASTERED' ? '已掌握' : '待攻克'}`
  return `${card.courseName} · ${card.targetName}`
}

function onGlobalKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  if (target?.closest('input, textarea, select, [contenteditable="true"]')) return
  if (event.key === 'ArrowLeft') {
    event.preventDefault()
    stepCard(-1)
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    stepCard(1)
  } else if (event.key.toLowerCase() === 'r' && !event.ctrlKey && !event.metaKey) {
    resetMarks()
  }
}

watch(deckMode, () => {
  isFlipped.value = false
})

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGlobalKeydown)
})
</script>

<template>
  <div class="page-stack flip-demo-page" data-testid="handout-flip-demo-page">
    <SectionHeading
      v-reveal
      title="方案 C 演示 · 横向书架 3D 翻转复习卡"
      description="点击卡片或按空格/回车 3D 翻面核对解析，两侧露出邻卡可横向切卡，切卡瞬间归位防止答案泄露"
    >
      <div class="demo-header-actions">
        <span class="demo-badge-notice">交互演示数据 · 不写入学习记录</span>
        <RouterLink class="button button-outline button-small" to="/learning-report?mode=handout">
          <ArrowLeft :size="14" aria-hidden="true" />
          <span>返回学习报告</span>
        </RouterLink>
      </div>
    </SectionHeading>

    <section class="demo-toolbar">
      <div class="demo-mode-tabs" role="tablist" aria-label="切换演示卡片堆">
        <button
          type="button"
          role="tab"
          class="demo-mode-btn"
          :class="{ active: deckMode === 'wrong' }"
          :aria-selected="deckMode === 'wrong'"
          data-testid="demo-mode-wrong"
          @click="switchMode('wrong')"
        >
          <Layers :size="15" aria-hidden="true" />
          <span>错题本自测卡堆 ({{ DEMO_WRONG_CARDS.length }})</span>
        </button>
        <button
          type="button"
          role="tab"
          class="demo-mode-btn"
          :class="{ active: deckMode === 'notes' }"
          :aria-selected="deckMode === 'notes'"
          data-testid="demo-mode-notes"
          @click="switchMode('notes')"
        >
          <BookOpenText :size="15" aria-hidden="true" />
          <span>Markdown 笔记卡堆 ({{ DEMO_NOTE_CARDS.length }})</span>
        </button>
      </div>

      <div class="demo-stats-group">
        <span class="demo-stat-pill" data-testid="demo-known-count">
          <Sparkles :size="13" aria-hidden="true" />
          <span>本轮已记住 {{ knownCountInDeck }} / {{ currentDeck.length }}</span>
        </span>
        <button
          type="button"
          class="button button-outline button-small"
          data-testid="demo-reset-btn"
          @click="resetMarks"
        >
          <RotateCcw :size="13" aria-hidden="true" />
          <span>重置演示</span>
        </button>
      </div>
    </section>

    <section class="demo-shelf-card" aria-label="横向书架 3D 翻转复习卡舞台">
      <div class="demo-shelf-progress" aria-hidden="true">
        <span :style="{ transform: `scaleX(${deckProgressPct / 100})` }"></span>
      </div>

      <div class="demo-shelf-stage" :data-slide-direction="slideDirection">
        <button
          v-if="prevCardPreview"
          type="button"
          class="demo-peek-card is-prev"
          data-testid="demo-peek-prev"
          :aria-label="`切换到上一张：${previewTitle(prevCardPreview.card)}`"
          @click="stepCard(-1)"
        >
          <span class="demo-peek-index">#{{ prevCardPreview.index + 1 }}</span>
          <strong>{{ previewTitle(prevCardPreview.card) }}</strong>
          <small>{{ previewMeta(prevCardPreview.card) }}</small>
          <span class="demo-peek-cta"><ChevronLeft :size="14" aria-hidden="true" />上一张</span>
        </button>

        <div class="demo-center-slot">
          <Transition :name="slideDirection === 'next' ? 'deck-slide-next' : 'deck-slide-prev'" mode="out-in">
            <div :key="`${deckMode}-${activeCard.id}`" class="demo-card-frame">
              <FlipCard3D
                v-model:flipped="isFlipped"
                :instant-reset-key="`${deckMode}-${activeCard.id}`"
                surface-test-id="demo-flip-card"
                front-test-id="demo-flip-front"
                back-test-id="demo-flip-back"
                :aria-label-front="`卡片正面 ${activeIndex + 1}/${currentDeck.length}，点击或回车翻面查看详情`"
                :aria-label-back="`卡片背面 ${activeIndex + 1}/${currentDeck.length}，点击或回车翻回正面`"
              >
                <template #front>
                  <div v-if="activeWrongCard" class="demo-face-layout">
                    <div class="demo-face-head">
                      <div class="demo-face-tags">
                        <span class="demo-chip is-accent">{{ activeWrongCard.pointName }}</span>
                        <span class="demo-chip">{{ activeWrongCard.errorType }}</span>
                      </div>
                      <span class="demo-chip is-warn">错 {{ activeWrongCard.wrongCount }} 次</span>
                    </div>

                    <div class="demo-face-main">
                      <p class="demo-card-kicker">第 {{ activeIndex + 1 }} 题 · 主动回忆自测</p>
                      <h2 class="demo-card-stem">{{ activeWrongCard.stem }}</h2>
                    </div>

                    <div class="demo-face-foot">
                      <span class="demo-flip-hint"><RotateCw :size="14" aria-hidden="true" />先回忆根因与辨析，点击翻面核对答案</span>
                      <span v-if="activeCardMark === 'known'" class="demo-chip is-ok">已标记住</span>
                      <span v-else-if="activeCardMark === 'review'" class="demo-chip is-warn">待再看</span>
                    </div>
                  </div>

                  <div v-else-if="activeNoteCard" class="demo-face-layout">
                    <div class="demo-face-head">
                      <div class="demo-face-tags">
                        <span class="demo-chip is-accent">{{ activeNoteCard.courseName }}</span>
                        <span class="demo-chip">{{ activeNoteCard.targetName }}</span>
                      </div>
                      <span class="demo-chip">笔记 #{{ activeIndex + 1 }}</span>
                    </div>

                    <div class="demo-face-main">
                      <h2 class="demo-card-stem">{{ activeNoteCard.title }}</h2>
                      <p class="demo-note-prompt">{{ activeNoteCard.promptHint }}</p>
                      <div class="demo-triple-row">
                        <span v-for="tag in activeNoteCard.tags" :key="tag" class="demo-mini-tag"># {{ tag }}</span>
                      </div>
                    </div>

                    <div class="demo-face-foot">
                      <span class="demo-flip-hint"><RotateCw :size="14" aria-hidden="true" />点击卡片 3D 翻面查看完整 Markdown 笔记</span>
                      <span v-if="activeCardMark === 'known'" class="demo-chip is-ok">已标掌握</span>
                      <span v-else-if="activeCardMark === 'review'" class="demo-chip is-warn">待再看</span>
                    </div>
                  </div>
                </template>

                <template #back>
                  <div v-if="activeWrongCard" class="demo-face-layout">
                    <div class="demo-face-head">
                      <span class="demo-chip is-accent">核心归因与概念辨析</span>
                      <button
                        type="button"
                        class="demo-inline-flip-btn"
                        data-testid="demo-flip-back-btn"
                        @click.stop="isFlipped = false"
                      >
                        <RotateCw :size="13" aria-hidden="true" />翻回题目
                      </button>
                    </div>

                    <div class="demo-back-scroll">
                      <div class="demo-answer-block">
                        <strong>核心根因</strong>
                        <p>{{ activeWrongCard.rootCause }}</p>
                      </div>
                      <div class="demo-answer-block is-contrast">
                        <strong>概念辨析</strong>
                        <p>{{ activeWrongCard.conceptContrast }}</p>
                      </div>
                      <div v-if="activeWrongCard.relatedTriples.length" class="demo-triple-row">
                        <span v-for="triple in activeWrongCard.relatedTriples" :key="triple" class="demo-mini-tag">
                          {{ triple }}
                        </span>
                      </div>
                    </div>

                    <div class="demo-face-foot is-actions" data-no-flip>
                      <button
                        type="button"
                        class="button button-outline button-small"
                        data-testid="demo-mark-review"
                        @click.stop="markCard('review')"
                      >
                        还需要再看
                      </button>
                      <button
                        type="button"
                        class="button button-dark button-small"
                        data-testid="demo-mark-known"
                        @click.stop="markCard('known')"
                      >
                        <CheckCircle2 :size="14" aria-hidden="true" />
                        <span>已记住，下一张</span>
                      </button>
                    </div>
                  </div>

                  <div v-else-if="activeNoteCard" class="demo-face-layout">
                    <div class="demo-face-head">
                      <strong class="demo-back-title">{{ activeNoteCard.title }}</strong>
                      <button
                        type="button"
                        class="demo-inline-flip-btn"
                        data-testid="demo-flip-back-btn"
                        @click.stop="isFlipped = false"
                      >
                        <RotateCw :size="13" aria-hidden="true" />翻回封面
                      </button>
                    </div>

                    <div class="demo-back-scroll demo-md-wrap">
                      <MarkdownContent :content="activeNoteCard.content" />
                    </div>

                    <div class="demo-face-foot is-actions" data-no-flip>
                      <button
                        type="button"
                        class="button button-outline button-small"
                        data-testid="demo-mark-review"
                        @click.stop="markCard('review')"
                      >
                        标记待复习
                      </button>
                      <button
                        type="button"
                        class="button button-dark button-small"
                        data-testid="demo-mark-known"
                        @click.stop="markCard('known')"
                      >
                        <CheckCircle2 :size="14" aria-hidden="true" />
                        <span>已掌握，下一张</span>
                      </button>
                    </div>
                  </div>
                </template>
              </FlipCard3D>
            </div>
          </Transition>
        </div>

        <button
          v-if="nextCardPreview"
          type="button"
          class="demo-peek-card is-next"
          data-testid="demo-peek-next"
          :aria-label="`切换到下一张：${previewTitle(nextCardPreview.card)}`"
          @click="stepCard(1)"
        >
          <span class="demo-peek-index">#{{ nextCardPreview.index + 1 }}</span>
          <strong>{{ previewTitle(nextCardPreview.card) }}</strong>
          <small>{{ previewMeta(nextCardPreview.card) }}</small>
          <span class="demo-peek-cta">下一张<ChevronRight :size="14" aria-hidden="true" /></span>
        </button>
      </div>

      <footer class="demo-shelf-footer">
        <button
          type="button"
          class="button button-outline button-small"
          data-testid="demo-prev-btn"
          @click="stepCard(-1)"
        >
          <ChevronLeft :size="15" aria-hidden="true" />
          <span>上一张</span>
        </button>

        <div class="demo-pagination-center">
          <span class="demo-counter" data-testid="demo-counter">{{ activeIndex + 1 }} / {{ currentDeck.length }}</span>
          <div class="demo-dots" role="tablist" aria-label="快速跳转至指定卡片">
            <button
              v-for="(item, idx) in currentDeck"
              :key="item.id"
              type="button"
              role="tab"
              class="demo-dot"
              :class="{
                active: idx === activeIndex,
                'is-known': masteredMap[item.id] === 'known',
                'is-review': masteredMap[item.id] === 'review',
              }"
              :aria-selected="idx === activeIndex"
              :aria-label="`第 ${idx + 1} 张卡片`"
              :data-testid="`demo-dot-${idx}`"
              @click="goToCard(idx)"
            ></button>
          </div>
          <button
            type="button"
            class="text-button"
            data-testid="demo-toggle-flip-btn"
            @click="isFlipped = !isFlipped"
          >
            <RotateCw :size="13" aria-hidden="true" />
            <span>{{ isFlipped ? '翻回正面' : '翻面查看' }}</span>
          </button>
        </div>

        <button
          type="button"
          class="button button-outline button-small"
          data-testid="demo-next-btn"
          @click="stepCard(1)"
        >
          <span>下一张</span>
          <ChevronRight :size="15" aria-hidden="true" />
        </button>
      </footer>

      <p class="demo-kbd-tip">快捷键：<kbd>←</kbd> <kbd>→</kbd> 切换卡片 · <kbd>Space</kbd> / <kbd>Enter</kbd> 翻转卡片 · <kbd>R</kbd> 重置进度</p>
    </section>
  </div>
</template>

<style scoped>
.flip-demo-page {
  font-variant-numeric: tabular-nums;
}

.demo-header-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.demo-badge-notice {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.demo-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 12px 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}

.demo-mode-tabs {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 3px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.demo-mode-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: var(--control-height-small);
  padding: 4px 12px;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--text-muted);
  font: inherit;
  font-size: var(--fs-small);
  font-weight: 500;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), box-shadow var(--motion);
}

.demo-mode-btn:hover {
  color: var(--text);
}

.demo-mode-btn.active {
  background: var(--surface);
  color: var(--accent-strong);
  font-weight: 600;
  box-shadow: var(--shadow-xs);
}

.demo-stats-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.demo-stat-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.demo-shelf-card {
  display: grid;
  gap: 18px;
  padding: 20px 24px 18px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
  overflow: hidden;
}

.demo-shelf-progress {
  height: 3px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  overflow: hidden;
}

.demo-shelf-progress span {
  display: block;
  width: 100%;
  height: 100%;
  background: var(--accent);
  transform-origin: left center;
  transition: transform 280ms var(--ease-out-expo);
}

.demo-shelf-stage {
  display: grid;
  grid-template-columns: minmax(140px, 210px) minmax(0, 680px) minmax(140px, 210px);
  justify-content: center;
  align-items: center;
  gap: 18px;
  min-width: 0;
  padding-block: 6px;
}

.demo-peek-card {
  display: grid;
  align-content: space-between;
  gap: 8px;
  height: 280px;
  padding: 18px 16px;
  text-align: left;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  color: var(--text-muted);
  cursor: pointer;
  opacity: 0.72;
  transform: scale(0.94);
  transition: opacity var(--motion), transform 220ms var(--ease-out-expo), border-color var(--motion), background-color var(--motion);
}

.demo-peek-card:hover {
  opacity: 0.96;
  transform: scale(0.97);
  border-color: var(--border-focus);
  background: var(--surface);
}

.demo-peek-card strong {
  color: var(--text);
  font-size: var(--fs-body);
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.demo-peek-card small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.demo-peek-index {
  font-size: var(--fs-caption);
  font-weight: 700;
  color: var(--accent-strong);
}

.demo-peek-cta {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.demo-center-slot {
  position: relative;
  min-width: 0;
  min-height: 360px;
  display: grid;
}

.demo-card-frame {
  width: 100%;
  height: 360px;
  min-width: 0;
}

.demo-face-layout {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 14px;
  height: 100%;
  min-height: 0;
  min-width: 0;
}

.demo-face-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.demo-face-tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.demo-chip {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.demo-chip.is-accent {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.demo-chip.is-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.demo-chip.is-ok {
  color: var(--success-strong);
  background: var(--success-soft);
}

.demo-face-main {
  flex: 1;
  display: grid;
  align-content: center;
  gap: 12px;
  min-width: 0;
}

.demo-card-kicker {
  margin: 0;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.demo-card-stem {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.demo-note-prompt {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-body);
  line-height: 1.65;
}

.demo-back-title {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 650;
  overflow-wrap: anywhere;
}

.demo-inline-flip-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 2px 9px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  background: var(--surface);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.demo-inline-flip-btn:hover {
  color: var(--accent-strong);
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.demo-back-scroll {
  flex: 1;
  display: grid;
  align-content: start;
  gap: 10px;
  min-height: 0;
  overflow-y: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
  padding-right: 2px;
}

.demo-back-scroll::-webkit-scrollbar {
  display: none;
}

.demo-answer-block {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-left: 3px solid var(--accent);
}

.demo-answer-block.is-contrast {
  border-left-color: var(--info);
}

.demo-answer-block strong {
  color: var(--text);
  font-size: var(--fs-small);
}

.demo-answer-block p {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.demo-md-wrap :deep(.markdown-content) {
  max-width: none;
  width: 100%;
  font-size: var(--fs-small);
  line-height: 1.6;
}

.demo-md-wrap :deep(.markdown-content h3) {
  margin: 6px 0 4px;
  font-size: var(--fs-body);
}

.demo-md-wrap :deep(.markdown-content :is(p, ul, ol)) {
  margin: 0 0 6px;
}

.demo-md-wrap :deep(.markdown-content > *:last-child) {
  margin-bottom: 0;
}

.demo-triple-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.demo-mini-tag {
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--surface-tint);
  border: 1px solid var(--border-default);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.demo-face-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border-soft);
}

.demo-face-foot.is-actions {
  justify-content: flex-end;
}

.demo-flip-hint {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.deck-slide-next-enter-active,
.deck-slide-next-leave-active,
.deck-slide-prev-enter-active,
.deck-slide-prev-leave-active {
  transition: transform 240ms var(--ease-out-expo), opacity 180ms ease-out;
}

.deck-slide-next-enter-from {
  opacity: 0;
  transform: translateX(34px) scale(0.98);
}

.deck-slide-next-leave-to {
  opacity: 0;
  transform: translateX(-34px) scale(0.98);
}

.deck-slide-prev-enter-from {
  opacity: 0;
  transform: translateX(-34px) scale(0.98);
}

.deck-slide-prev-leave-to {
  opacity: 0;
  transform: translateX(34px) scale(0.98);
}

.demo-shelf-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 14px;
  border-top: 1px solid var(--border-soft);
}

.demo-pagination-center {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
}

.demo-counter {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  min-width: 44px;
  text-align: center;
}

.demo-dots {
  display: inline-flex;
  align-items: center;
  gap: 7px;
}

.demo-dot {
  width: 9px;
  height: 9px;
  min-height: 9px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  opacity: 0.45;
  cursor: pointer;
  transition: width 200ms var(--ease-out-expo), background-color var(--motion), opacity var(--motion);
}

.demo-dot.is-known {
  background: var(--success);
  opacity: 0.78;
}

.demo-dot.is-review {
  background: var(--warning);
  opacity: 0.78;
}

.demo-dot.active {
  width: 24px;
  background: var(--accent);
  opacity: 1;
}

.demo-kbd-tip {
  margin: 0;
  text-align: center;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.demo-kbd-tip kbd {
  display: inline-grid;
  place-items: center;
  min-width: 20px;
  padding: 1px 5px;
  margin-inline: 2px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--surface-soft);
  color: var(--text);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}

@media (max-width: 1180px) {
  .demo-shelf-stage {
    grid-template-columns: minmax(0, 720px);
  }

  .demo-peek-card {
    display: none;
  }
}

@media (max-width: 620px) {
  .demo-shelf-card {
    padding: 14px;
  }

  .demo-card-frame {
    height: 400px;
  }

  .demo-center-slot {
    min-height: 400px;
  }

  .demo-shelf-footer {
    justify-content: center;
  }
}

@media (prefers-reduced-motion: reduce) {
  .demo-shelf-progress span,
  .demo-peek-card,
  .demo-dot,
  .demo-mode-btn,
  .demo-inline-flip-btn,
  .deck-slide-next-enter-active,
  .deck-slide-next-leave-active,
  .deck-slide-prev-enter-active,
  .deck-slide-prev-leave-active {
    transition: none;
  }

  .deck-slide-next-enter-from,
  .deck-slide-next-leave-to,
  .deck-slide-prev-enter-from,
  .deck-slide-prev-leave-to {
    transform: none;
  }
}
</style>
