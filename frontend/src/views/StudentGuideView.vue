<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import {
  ArrowRight,
  BookOpen,
  Compass,
  FlaskConical,
  Keyboard,
  Layers,
  MessageCircleQuestion,
  Network,
  RotateCw,
  Sparkles,
} from '@lucide/vue'
import KbdBadge from '../components/KbdBadge.vue'
import FlipCard3D from '../components/FlipCard3D.vue'
import SectionHeading from '../components/SectionHeading.vue'
import StaggerGroup from '../components/StaggerGroup.vue'
import { vReveal } from '../directives/vReveal'

interface GuideSectionNav {
  id: string
  title: string
  badge: string
}

const sections: GuideSectionNav[] = [
  { id: 'overview', title: '1. 快速上手与学习路径', badge: '导览' },
  { id: 'courses', title: '2. 课程研读、笔记与微课', badge: '研读' },
  { id: 'knowledge', title: '3. 知识图谱与掌握诊断', badge: '图谱' },
  { id: 'tutor', title: '4. AI 助教与教师实时答疑', badge: '闭环' },
  { id: 'practice', title: '5. 练习、错题与间隔复习', badge: '巩固' },
  { id: 'experiments', title: '6. 学习任务实验与报告', badge: '评估' },
  { id: 'shortcuts', title: '7. 效率工具与快捷键速查', badge: '效率' },
]

const SCROLL_SPY_THRESHOLD_PX = 160
const BOTTOM_REACH_THRESHOLD_PX = 24
const PROGRAMMATIC_SCROLL_LOCK_MS = 650

const activeSectionId = ref('overview')
const tocCardRef = ref<HTMLElement | null>(null)

let scrollRafId: number | null = null
let programmaticTargetId: string | null = null
let programmaticTimer: ReturnType<typeof setTimeout> | null = null

function clearProgrammaticScrollLock() {
  programmaticTargetId = null
  if (programmaticTimer !== null) {
    clearTimeout(programmaticTimer)
    programmaticTimer = null
  }
}

function getWindowScrollMetrics() {
  if (typeof window === 'undefined' || typeof document === 'undefined' || !document.documentElement) {
    return null
  }
  const doc = document.documentElement
  const viewportHeight = window.innerHeight || doc.clientHeight || 0
  const scrollHeight = doc.scrollHeight || 0
  const scrollTop = window.scrollY ?? window.pageYOffset ?? doc.scrollTop ?? 0
  return { viewportHeight, scrollHeight, scrollTop, maxScroll: Math.max(0, scrollHeight - viewportHeight) }
}

function syncActiveTocIntoView() {
  const container = tocCardRef.value
  if (!container || container.scrollHeight <= container.clientHeight) return
  const activeItem = container.querySelector('.guide-toc-item.active') as HTMLElement | null
  if (!activeItem) return
  const box = container.getBoundingClientRect()
  const item = activeItem.getBoundingClientRect()
  if (item.top < box.top + 8) {
    container.scrollTop += item.top - box.top - 8
  } else if (item.bottom > box.bottom - 8) {
    container.scrollTop += item.bottom - box.bottom + 8
  }
}

function resolveActiveSectionIdFromScroll(): string {
  const metrics = getWindowScrollMetrics()
  // 滚到底部时末尾章节可能无法顶到吸顶阈值线，直接激活最后一节避免遗漏。
  if (metrics && metrics.maxScroll > 2 && metrics.scrollTop + metrics.viewportHeight >= metrics.scrollHeight - BOTTOM_REACH_THRESHOLD_PX) {
    return sections[sections.length - 1].id
  }

  let current = sections[0].id
  for (const sec of sections) {
    const el = typeof document !== 'undefined' ? document.getElementById(`guide-section-${sec.id}`) : null
    if (!el || typeof el.getBoundingClientRect !== 'function') continue
    if (el.getBoundingClientRect().top <= SCROLL_SPY_THRESHOLD_PX) {
      current = sec.id
    }
  }
  return current
}

function syncActiveSectionFromScroll() {
  if (programmaticTargetId !== null) return
  const nextId = resolveActiveSectionIdFromScroll()
  if (nextId !== activeSectionId.value) {
    activeSectionId.value = nextId
  }
}

watch(activeSectionId, () => {
  syncActiveTocIntoView()
}, { flush: 'post' })

function onWindowScroll() {
  if (typeof window === 'undefined') return
  if (typeof window.requestAnimationFrame === 'function') {
    if (scrollRafId !== null) return
    let rafCompleted = false
    const handle = window.requestAnimationFrame(() => {
      rafCompleted = true
      scrollRafId = null
      syncActiveSectionFromScroll()
    })
    if (!rafCompleted) scrollRafId = handle
    return
  }
  syncActiveSectionFromScroll()
}

function onScrollEnd() {
  clearProgrammaticScrollLock()
}

function onUserKeyScroll(event: KeyboardEvent) {
  if (['ArrowDown', 'ArrowUp', 'PageDown', 'PageUp', 'Home', 'End', ' '].includes(event.key)) {
    clearProgrammaticScrollLock()
  }
}

function scrollToSection(id: string) {
  activeSectionId.value = id

  // 防止平滑滚动过渡帧与触底吸附覆盖用户刚点击的目标序号。
  clearProgrammaticScrollLock()
  const metrics = getWindowScrollMetrics()
  if (metrics && metrics.maxScroll > 2) {
    programmaticTargetId = id
    programmaticTimer = setTimeout(() => {
      clearProgrammaticScrollLock()
    }, PROGRAMMATIC_SCROLL_LOCK_MS)
  }

  const target = typeof document !== 'undefined' ? document.getElementById(`guide-section-${id}`) : null
  target?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
}

onMounted(() => {
  if (typeof window === 'undefined') return
  window.addEventListener('scroll', onWindowScroll, { passive: true })
  window.addEventListener('resize', onWindowScroll, { passive: true })
  window.addEventListener('wheel', clearProgrammaticScrollLock, { passive: true })
  window.addEventListener('touchstart', clearProgrammaticScrollLock, { passive: true })
  window.addEventListener('keydown', onUserKeyScroll)
  window.addEventListener('scrollend', onScrollEnd)
  syncActiveSectionFromScroll()
})

onBeforeUnmount(() => {
  clearProgrammaticScrollLock()
  if (typeof window === 'undefined') return
  window.removeEventListener('scroll', onWindowScroll)
  window.removeEventListener('resize', onWindowScroll)
  window.removeEventListener('wheel', clearProgrammaticScrollLock)
  window.removeEventListener('touchstart', clearProgrammaticScrollLock)
  window.removeEventListener('keydown', onUserKeyScroll)
  window.removeEventListener('scrollend', onScrollEnd)
  if (scrollRafId !== null && typeof window.cancelAnimationFrame === 'function') {
    window.cancelAnimationFrame(scrollRafId)
    scrollRafId = null
  }
})

const currentSectionLabel = computed(() => sections.find(s => s.id === activeSectionId.value)?.title || sections[0].title)
</script>

<template>
  <div class="page-stack guide-page" data-testid="student-guide-page">
    <SectionHeading
      v-reveal
      title="平台使用指南"
      description="课程阅读、知识图谱、AI 助教、间隔复习与快捷键速查"
    />

    <StaggerGroup tag="div" class="guide-quick-strip" :step-ms="45" :max-delay-ms="135" aria-label="高频直达入口">
      <RouterLink class="guide-quick-link" to="/courses">
        <BookOpen :size="16" aria-hidden="true" />
        <div>
          <strong>进入课程阅读</strong>
          <small>章节定位、划词追问与讲义笔记</small>
        </div>
        <ArrowRight :size="14" aria-hidden="true" />
      </RouterLink>
      <RouterLink class="guide-quick-link" to="/knowledge">
        <Network :size="16" aria-hidden="true" />
        <div>
          <strong>打开知识图谱</strong>
          <small>2D/3D 双视图、桥接路径与三元组证据</small>
        </div>
        <ArrowRight :size="14" aria-hidden="true" />
      </RouterLink>
      <RouterLink class="guide-quick-link" to="/tutor">
        <Sparkles :size="16" aria-hidden="true" />
        <div>
          <strong>使用 AI 学习助教</strong>
          <small>自由答疑、费曼自检与教师答疑闭环</small>
        </div>
        <ArrowRight :size="14" aria-hidden="true" />
      </RouterLink>
    </StaggerGroup>

    <div class="guide-mobile-nav">
      <label class="guide-mobile-select-label" for="guide-mobile-toc">当前章节（{{ currentSectionLabel }}）</label>
      <select
        id="guide-mobile-toc"
        :value="activeSectionId"
        @change="scrollToSection(($event.target as HTMLSelectElement).value)"
      >
        <option v-for="sec in sections" :key="sec.id" :value="sec.id">
          {{ sec.title }}
        </option>
      </select>
    </div>

    <div class="guide-layout">
      <aside class="guide-toc" aria-label="文档目录导航">
        <div ref="tocCardRef" class="guide-toc-card">
          <strong class="guide-toc-heading">文档目录</strong>
          <nav class="guide-toc-list">
            <button
              v-for="sec in sections"
              :key="sec.id"
              type="button"
              class="guide-toc-item"
              :class="{ active: activeSectionId === sec.id }"
              :aria-current="activeSectionId === sec.id ? 'location' : undefined"
              :data-testid="`guide-toc-${sec.id}`"
              @click="scrollToSection(sec.id)"
            >
              <span>{{ sec.title }}</span>
              <small>{{ sec.badge }}</small>
            </button>
          </nav>
        </div>
      </aside>

      <div class="guide-content">
        <section id="guide-section-overview" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <Compass :size="18" aria-hidden="true" />
            <h2>1. 快速上手与推荐学习闭环</h2>
          </div>
          <p class="guide-lead">
            平台将学习过程组织为清晰的「<strong>学 → 探 → 问 → 练 → 固 → 评</strong>」六步闭环，左侧主导航固定归纳为 5 个核心模块，便于随时聚焦当前任务：
          </p>
          <div class="guide-step-grid">
            <FlipCard3D
              class="guide-step-card"
              aria-label-front="01 概览与课程：点击翻面查看功能入口"
              aria-label-back="01 概览与课程详情：点击空白处翻回正面"
              surface-test-id="guide-step-card-01"
              front-test-id="guide-step-front-01"
              back-test-id="guide-step-back-01"
            >
              <template #front>
                <div class="guide-step-face">
                  <span class="guide-step-num">01</span>
                  <strong>概览与课程</strong>
                  <p class="guide-step-summary">把握每日学习节奏、章节阅读完成度与个人讲义沉淀。</p>
                  <span class="guide-step-hint">点击翻面查看功能入口</span>
                </div>
              </template>
              <template #back="{ toggle }">
                <div class="guide-step-face">
                  <div class="guide-step-back-head">
                    <span class="guide-step-num">01</span>
                    <strong>概览与课程</strong>
                    <button
                      type="button"
                      class="text-button guide-step-back-btn"
                      data-testid="guide-step-back-btn-01"
                      @click="toggle"
                    >
                      <RotateCw :size="12" aria-hidden="true" />翻回
                    </button>
                  </div>
                  <p>从 <RouterLink to="/dashboard">学习概览</RouterLink> 掌握今日计划与掌握进度，在 <RouterLink to="/courses">课程阅读</RouterLink> 中完成章节研读与笔记沉淀。</p>
                </div>
              </template>
            </FlipCard3D>

            <FlipCard3D
              class="guide-step-card"
              aria-label-front="02 图谱与助教：点击翻面查看功能入口"
              aria-label-back="02 图谱与助教详情：点击空白处翻回正面"
              surface-test-id="guide-step-card-02"
              front-test-id="guide-step-front-02"
              back-test-id="guide-step-back-02"
            >
              <template #front>
                <div class="guide-step-face">
                  <span class="guide-step-num">02</span>
                  <strong>图谱与助教</strong>
                  <p class="guide-step-summary">理清概念关联与先修路径，随时开启图谱溯源或费曼试讲。</p>
                  <span class="guide-step-hint">点击翻面查看功能入口</span>
                </div>
              </template>
              <template #back="{ toggle }">
                <div class="guide-step-face">
                  <div class="guide-step-back-head">
                    <span class="guide-step-num">02</span>
                    <strong>图谱与助教</strong>
                    <button
                      type="button"
                      class="text-button guide-step-back-btn"
                      data-testid="guide-step-back-btn-02"
                      @click="toggle"
                    >
                      <RotateCw :size="12" aria-hidden="true" />翻回
                    </button>
                  </div>
                  <p>使用 <RouterLink to="/knowledge">知识图谱</RouterLink> 理清概念关联，遇到疑惑可在 <RouterLink to="/tutor">AI 学习助教</RouterLink> 开展图文溯源提问或费曼试讲。</p>
                </div>
              </template>
            </FlipCard3D>

            <FlipCard3D
              class="guide-step-card"
              aria-label-front="03 练习、复习与评估：点击翻面查看功能入口"
              aria-label-back="03 练习、复习与评估详情：点击空白处翻回正面"
              surface-test-id="guide-step-card-03"
              front-test-id="guide-step-front-03"
              back-test-id="guide-step-back-03"
            >
              <template #front>
                <div class="guide-step-face">
                  <span class="guide-step-num">03</span>
                  <strong>练习、复习与评估</strong>
                  <p class="guide-step-summary">通过错题归因、阶梯间隔闪卡记忆与阶段报告实现有效巩固。</p>
                  <span class="guide-step-hint">点击翻面查看功能入口</span>
                </div>
              </template>
              <template #back="{ toggle }">
                <div class="guide-step-face">
                  <div class="guide-step-back-head">
                    <span class="guide-step-num">03</span>
                    <strong>练习、复习与评估</strong>
                    <button
                      type="button"
                      class="text-button guide-step-back-btn"
                      data-testid="guide-step-back-btn-03"
                      @click="toggle"
                    >
                      <RotateCw :size="12" aria-hidden="true" />翻回
                    </button>
                  </div>
                  <p>通过 <RouterLink to="/practice">课程练习</RouterLink>、<RouterLink to="/wrong-book">错题整理</RouterLink> 与 <RouterLink to="/flashcards">概念闪卡</RouterLink> 按周期巩固记忆，在 <RouterLink to="/learning-report">学习报告</RouterLink> 查看阶段成效。</p>
                </div>
              </template>
            </FlipCard3D>
          </div>
          <div class="guide-callout">
            <strong>账户角色隔离说明：</strong>学生端账号仅访问个人学习记录与练习数据，无教师端题库编排或管理功能，确保学习与评测环境互不干扰。
          </div>
        </section>

        <section id="guide-section-courses" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <BookOpen :size="18" aria-hidden="true" />
            <h2>2. 课程研读、划词交互、笔记与微课</h2>
          </div>
          <ul class="guide-bullet-list">
            <li><strong>章节目录定位与阅读进度：</strong>在 <RouterLink to="/courses">课程阅读</RouterLink> 右侧自动跟随高亮当前小节，顶部进度条实时反映本节阅读完成度；支持一键导出结构化课程讲义。</li>
            <li><strong>划词浮窗三大动作：</strong>鼠标选中教材正文中的任意术语或段落后，会弹出便捷操作浮窗：可<strong>直接带上下文向 AI 助教提问</strong>、<strong>写入个人笔记</strong>或<strong>快速生成概念闪卡</strong>。</li>
            <li><strong>居中记笔记与标签整理：</strong>所有笔记集中归档在 <RouterLink to="/notes">笔记与收藏</RouterLink>，支持自定义标签、关键词过滤以及与课程章节联动回跳。</li>
            <li><strong>证据微课与每日计划：</strong><RouterLink to="/micro-lessons">证据微课</RouterLink> 提供按知识点拆分的精简学习单元；<RouterLink to="/study-plan">每日计划</RouterLink> 与 <RouterLink to="/recommendations">为我推荐</RouterLink> 根据你的复习到期情况动态排程学习清单。</li>
          </ul>
        </section>

        <section id="guide-section-knowledge" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <Network :size="18" aria-hidden="true" />
            <h2>3. 知识图谱探索与掌握状态诊断</h2>
          </div>
          <ul class="guide-bullet-list">
            <li><strong>2D / 3D 双视图自由切换：</strong>在 <RouterLink to="/knowledge">知识图谱</RouterLink> 检索核心术语（如「黑盒测试」「MySQL」「动态规划」），可在清晰可读的 2D 力导图与立体 3D 空间视图间一键切换，并支持 1–2 跳邻域累加展开。</li>
            <li><strong>双概念桥接与对比分析：</strong>输入两个目标概念可检索它们之间的<strong>最短图谱关联路径</strong>，并通过对比分析面板核对共用关系与差异属性。</li>
            <li><strong>拓扑掌握图谱与先修路径：</strong>在 <RouterLink to="/mastery-map">掌握图谱</RouterLink> 中，系统依据客观答题表现与先修关系规则标示各节点掌握状态，为你梳理先学后练的合理前置路径。</li>
            <li><strong>依赖离线诚实降级：</strong>若知识图谱数据库临时维护或不可用，界面会如实提示当前图谱不可用状态，不伪造任何节点或评分，你仍可继续阅读本地已发布课程与微课内容。</li>
          </ul>
        </section>

        <section id="guide-section-tutor" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <MessageCircleQuestion :size="18" aria-hidden="true" />
            <h2>4. AI 学习助教与「未解疑问 -> 教师答疑」实时闭环</h2>
          </div>
          <div class="guide-feature-blocks">
            <div class="guide-sub-card">
              <h3>自由答疑与图谱内联引文 <code>[1][2]</code></h3>
              <p>
                在 <RouterLink to="/tutor">AI 学习助教</RouterLink> 提问时，助教会自动结合课程知识图谱三元组作答。将鼠标悬停或点击回答中的
                <code>[1]</code> 等数字引文徽章，即可在气泡与右侧抽屉中查看对应「主体 — 关系 — 客体」证据，并支持直达图谱节点或围绕该节点追问。
              </p>
            </div>
            <div class="guide-sub-card">
              <h3>分步引导提示与费曼自检</h3>
              <p>
                不想直接看最终答案？开启输入区「分步提示」或点击回答下方的<strong>分步提示</strong>（1–3 级递进）；切换到
                <RouterLink :to="{ path: '/tutor', query: { activity: 'feynman' } }">费曼自检</RouterLink>
                标签，用自己的语言复述概念，系统会对照图谱证据为你指出遗漏与可补充点。
              </p>
            </div>
            <div class="guide-sub-card is-highlight">
              <h3>未命中图谱资料自动检索教师库与转交 + 实时推送</h3>
              <p>
                当提问涉及当前课程知识图谱尚未覆盖的内容（检索返回 0 条图谱三元组）时，AI 助教不会虚构无依据结论，而是提示当前暂未查询到相关资料，并<strong>优先检索教师既往答疑库</strong>；若仍无相似解答，系统会过滤无效寒暄后<strong>自动为你提交人工答疑工单</strong>至任课教师端「学生答疑」队列。
              </p>
              <p>
                任课教师提交解答后，无论你当前处于平台哪个页面，窗口右下角都会立即收到<strong>实时通知卡片</strong>；你也可以随时点击助教顶部
                <RouterLink :to="{ path: '/tutor', query: { activity: 'teacher' } }">教师答疑</RouterLink>
                标签查看 Markdown 完整解答并自动标记已读。
              </p>
            </div>
          </div>
        </section>

        <section id="guide-section-practice" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <Layers :size="18" aria-hidden="true" />
            <h2>5. 课程练习、错题归因与间隔衰减复习</h2>
          </div>
          <ul class="guide-bullet-list">
            <li><strong>课程常规练习与专项强化：</strong><RouterLink to="/practice">课程练习</RouterLink> 按章节测验巩固理解；<RouterLink to="/adaptive-practice">专项练习</RouterLink> 聚焦薄弱知识点定向加练。</li>
            <li><strong>软件工程 V 模型综合工坊：</strong>在 <RouterLink to="/practice?mode=se-studio">V 模型工坊</RouterLink> 中体验黑盒等价类与边界值实验台（EP/BVA）、SRS 需求歧义诊所（IEEE 830 / INVEST）与图谱驱动分层 Parsons 流程拼装题，全程确定性规则判分并关联个人薄弱记忆。</li>
            <li><strong>错题整理与错因诊断：</strong>答错题目自动汇入 <RouterLink to="/wrong-book">错题整理</RouterLink>，支持标注四类错因、关联微课回看以及在线错题重做检验。</li>
            <li><strong>多源认知诊断画像与最简导学路径：</strong>在 <RouterLink to="/recommendations">为你推荐</RouterLink> 中，平台融合课程知识图谱先修拓扑约束、多源主客观学情特征（客观答题难度加权与费曼主观复述）与 14 天半衰期保持规则生成可解释认知诊断画像，自动规划 2–5 步最简先修路径与循证导学建议；学完后点击「完成学习并再诊断」，达标节点将移出薄弱集，未显著提升节点会自动切换学习资源形态进行二次强化。</li>
            <li><strong>概念闪卡与到期复习：</strong>在 <RouterLink to="/flashcards">概念闪卡</RouterLink> 使用阶梯间隔重复评分（1–4 级），在 <RouterLink to="/review">到期复习</RouterLink> 中依据<strong>确定性规则（含 14 天记忆半衰期衰减计算）</strong>科学安排每天待复习卡片，避免盲目刷题。</li>
            <li><strong>每日签到与学习徽章：</strong>点击顶栏「签到」按钮或学习概览签到卡片可打开月度学习日历与徽章面板。完成当日基础签到可得积分；当天完成 <strong>1 节阅读 / 3 题练习 / 1 次复习 / 1 次闪卡</strong> 任意一项即可点亮金星并解锁更多连签徽章。</li>
          </ul>
        </section>

        <section id="guide-section-experiments" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <FlaskConical :size="18" aria-hidden="true" />
            <h2>6. 学习实验任务与阶段性学习报告</h2>
          </div>
          <p class="guide-lead">
            部分课程阶段会发布对照学习任务，帮助教师评估不同提示策略对学习理解与主观努力度的影响：
          </p>
          <ul class="guide-bullet-list">
            <li><strong>自愿知情与均衡分组：</strong>在 <RouterLink to="/experiment-tasks">实验任务</RouterLink> 开始前需阅读清晰的研究说明并在<strong>完全自愿原则</strong>下确认同意，系统采用交叉平衡（A→B / B→A）顺序安排作答。</li>
            <li><strong>Paas 9 级心理努力度评定：</strong>每轮任务完成后，请如实填写 1–9 分主观投入程度自评，平台仅采集你的文本作答、耗时与自评数据，不涉及任何生理信号监测。</li>
            <li><strong>学习评估与可打印报告：</strong>在 <RouterLink to="/evaluation">学习评估</RouterLink> 与 <RouterLink to="/learning-report">学习报告</RouterLink> 中可查看知识掌握覆盖与练习统计，并支持导出/打印成长报告。</li>
          </ul>
        </section>

        <section id="guide-section-shortcuts" v-reveal class="content-section guide-section">
          <div class="guide-section-head">
            <Keyboard :size="18" aria-hidden="true" />
            <h2>7. 效率工具与常用快捷键速查</h2>
          </div>
          <div class="guide-shortcuts-grid">
            <div class="guide-shortcut-row">
              <span>打开全站快速检索（命令面板）</span>
              <span class="guide-kbd-group"><KbdBadge :keys="['Ctrl', 'K']" /></span>
            </div>
            <div class="guide-shortcut-row">
              <span>随时弹出或关闭快捷键帮助浮层</span>
              <span class="guide-kbd-group"><KbdBadge>?</KbdBadge></span>
            </div>
            <div class="guide-shortcut-row">
              <span>关闭浮层、菜单与模态弹窗</span>
              <span class="guide-kbd-group"><KbdBadge>Esc</KbdBadge></span>
            </div>
            <div class="guide-shortcut-row">
              <span>AI 助教发送提问 / 换行输入</span>
              <span class="guide-kbd-group"><KbdBadge>Enter</KbdBadge> / <KbdBadge :keys="['Shift', 'Enter']" /></span>
            </div>
            <div class="guide-shortcut-row">
              <span>概念闪卡翻转卡面</span>
              <span class="guide-kbd-group"><KbdBadge>Space</KbdBadge></span>
            </div>
            <div class="guide-shortcut-row">
              <span>概念闪卡快速熟悉度评分</span>
              <span class="guide-kbd-group"><KbdBadge>1</KbdBadge> – <KbdBadge>4</KbdBadge></span>
            </div>
          </div>
          <p class="guide-footer-tip">
            顶部导航栏右侧常驻「快速检索 Ctrl+K」「每日签到与学习日历」「使用文档」「快捷键速查 (?)」以及「深色护眼主题切换」快捷入口，祝你学习高效顺畅！
          </p>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
.guide-page {
  min-width: 0;
}

.guide-quick-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.guide-quick-link {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  color: var(--text);
  text-decoration: none;
  box-shadow: var(--shadow-xs);
  overflow-wrap: anywhere;
  transition: border-color var(--motion), background-color var(--motion);
}

.guide-quick-link:hover {
  border-color: var(--border-focus);
  background: var(--accent-soft);
}

.guide-quick-link > svg:first-child {
  color: var(--accent-strong);
  flex-shrink: 0;
}

.guide-quick-link > div {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 2px;
}

.guide-quick-link strong {
  font-size: var(--fs-body);
  font-weight: 650;
}

.guide-quick-link small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.guide-quick-link > svg:last-child {
  color: var(--text-subtle);
  flex-shrink: 0;
}

.guide-mobile-nav {
  display: none;
}

.guide-layout {
  display: grid;
  grid-template-columns: 236px minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}

.guide-toc {
  position: sticky;
  top: calc(var(--topbar-height, 64px) + 16px);
}

.guide-toc-card {
  display: grid;
  gap: 8px;
  max-height: calc(100dvh - var(--topbar-height, 64px) - 32px);
  overflow-y: auto;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}

.guide-toc-heading {
  font-size: var(--fs-small);
  color: var(--text-subtle);
  padding: 0 6px;
}

.guide-toc-list {
  display: grid;
  gap: 4px;
}

.guide-toc-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  padding: 8px 12px;
  text-align: left;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.guide-toc-item:hover {
  color: var(--accent-strong);
  background: var(--surface-soft);
}

.guide-toc-item.active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-soft);
  font-weight: 650;
}

.guide-toc-item small {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint);
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  flex-shrink: 0;
}

.guide-toc-item.active small {
  background: var(--surface);
  color: var(--accent-strong);
}

.guide-content {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.guide-section {
  scroll-margin-top: 84px;
  display: grid;
  gap: 12px;
}

.guide-section-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--accent-strong);
}

.guide-section-head h2 {
  margin: 0;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.guide-lead {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-body);
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.guide-step-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.guide-step-card {
  --flip-padding: 16px;
  --flip-surface: var(--surface-soft);
  --flip-back-surface: var(--surface);
  --flip-border: var(--border-soft);
  --flip-radius: var(--radius-sm);
  --flip-shadow: none;
}

.guide-step-face {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  overflow-wrap: anywhere;
}

.guide-step-back-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.guide-step-back-btn {
  margin-left: auto;
  flex-shrink: 0;
  min-height: 28px;
  font-size: var(--fs-caption);
}

.guide-step-summary {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.65;
}

.guide-step-hint {
  margin-top: auto;
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.guide-step-num {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: fit-content;
  min-width: 32px;
  height: 24px;
  padding: 0 8px;
  border-radius: var(--radius-pill);
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: var(--fs-caption);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.guide-step-card strong {
  color: var(--text);
  font-size: var(--fs-body);
}

.guide-step-card p {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.65;
  overflow-wrap: anywhere;
}

.guide-callout {
  padding: 12px 16px;
  background: var(--surface-tint);
  border-inline-start: 3px solid var(--accent);
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.65;
  overflow-wrap: anywhere;
}

.guide-bullet-list {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 8px;
  color: var(--text-muted);
  font-size: var(--fs-body);
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.guide-bullet-list strong {
  color: var(--text);
}

.guide-section a {
  color: var(--accent-strong);
  font-weight: 600;
  text-decoration: underline;
  text-underline-offset: 2px;
}

.guide-feature-blocks {
  display: grid;
  gap: 12px;
}

.guide-sub-card {
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  overflow-wrap: anywhere;
}

.guide-sub-card.is-highlight {
  background: var(--accent-soft);
  border-color: var(--border-focus);
}

.guide-sub-card h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-reading);
  font-weight: 650;
}

.guide-sub-card p {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.68;
}

.guide-sub-card code {
  padding: 1px 6px;
  border-radius: var(--radius-xs);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}

.guide-shortcuts-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px 12px;
}

.guide-shortcut-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
  color: var(--text);
  overflow-wrap: anywhere;
}

.guide-kbd-group {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.guide-footer-tip {
  margin: 2px 0 0;
  color: var(--text-subtle);
  font-size: var(--fs-small);
  line-height: 1.6;
  overflow-wrap: anywhere;
}

@media (max-width: 900px) {
  .guide-quick-strip,
  .guide-step-grid,
  .guide-shortcuts-grid {
    grid-template-columns: 1fr;
  }

  .guide-layout {
    grid-template-columns: 1fr;
  }

  .guide-toc {
    display: none;
  }

  .guide-mobile-nav {
    display: grid;
    gap: 6px;
    padding: 12px;
    background: var(--surface-soft);
    border: 1px solid var(--border-default);
    border-radius: var(--card-radius);
  }

  .guide-mobile-nav select {
    width: 100%;
    min-width: 0;
  }

  .guide-mobile-select-label {
    font-size: var(--fs-caption);
    font-weight: 600;
    color: var(--text-muted);
  }
}

@media (max-width: 620px) {
  .guide-quick-link,
  .guide-sub-card,
  .guide-mobile-nav {
    padding: var(--card-padding);
  }
  .guide-step-card {
    --flip-padding: var(--card-padding);
  }

  .guide-shortcut-row {
    flex-wrap: wrap;
  }
}
</style>
