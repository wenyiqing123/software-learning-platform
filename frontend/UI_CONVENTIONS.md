# 前端样式、动效与交互工程规范（UI Conventions）

本文档沉淀 `frontend/` 的底层基础设施、设计变量与交互原语用法，用于确保未来新增页面和组件能够**零额外样式补丁**地自动继承一致的高级质感、低延迟过渡与无闪烁加载体验。

---

## 1. 设计变量与样式契约（Design Tokens）

全局设计变量统一定义在 `src/styles-design-system.css` 的单一 `:root` 与 `html[data-theme="dark"]` 中，外壳布局与响应式媒体规则位于 `src/styles.css`。

### 核心新增变量
- **动效曲线与时长**：
  - `--ease-out-expo: cubic-bezier(0.22, 1, 0.36, 1)`（进场、渐显与浮层弹出的标准减速曲线）
  - `--motion: 150ms cubic-bezier(0.2, 0, 0, 1)`（常规控件边框/背景响应）
  - `--motion-fast: 120ms cubic-bezier(0.2, 0, 0, 1)`（菜单项、表单边界即时反馈）
  - `--motion-enter: 380ms cubic-bezier(0.22, 1, 0.36, 1)`（区块渐显入场默认时长）
  - `--reveal-distance: 14px`
- **分层表面与聚焦光晕**：
  - `--surface-popover` + `--shadow-popover`（悬停下拉菜单与浮层的磨砂背景与双层柔和阴影）
  - `--focus-ring-soft` / `--focus-ring-danger`（替代生硬默认蓝框的柔和外光晕）

### 自动化契约守护（提交前必须满足）
1. `src/styles-design-system.css` 全文仅允许存在 **1 个 `:root {`** 块；`@media` 或暗黑主题内必须使用 `html`。
2. 全站字号 `px` 必须严格属于允许集合 `{12, 13, 14, 15, 16, 18, 20, 24, 28, 32, 36, 40}`（推荐优先引用 `var(--fs-*)`）。
3. **禁止**在任何 `.vue` 文件 `<style>` 中编写 `#hex` 颜色字面量，必须使用 CSS 变量或 `color-mix()`。
4. 4 个全局 CSS 文件中**禁止出现 `!important`**，全站禁止编写 `transition: all`。
5. 模板中出现的每个类名都必须在 `node scripts/scan-vue-classes.mjs --check` 中有对应 CSS 选择器。

---

## 2. 路由切页与防闪烁加载（Anti-Flicker & SWR）

### 2.1 应用壳与滚动稳定
- `html` 全局启用 `scrollbar-gutter: stable`，`.page-content` 配置最小视口高度（`/tutor` 全屏聊天模式除外），切换长短不一的页面时不再发生滚动条引起的横向抖动。
- `App.vue` 持久化左侧导航与顶栏，`<RouterView>` 通过 `:key="route.path"` 挂载 `.route-fade` 轻量过渡（同一页面切换 `?tab=` 等查询参数不会销毁重建视图）。
- 菜单、面包屑与侧栏入口统一绑定 `src/domain/routePrefetch.ts` 中的 `prefetchRoute(path)`，在 `mouseenter` / `focus` 时预取懒加载 Chunk。

### 2.2 防快响应频闪与保留旧数据（SWR）
禁止在新页面直接使用裸 `v-if="loading"` 无延迟地切出全屏 Loading 盖掉旧数据。推荐以下 3 种方式：

1. **优先使用包装器 `<AsyncContentBoundary>`**（适合列表、看板、报告类视图）：
```vue
<AsyncContentBoundary
  :loading="loading"
  :has-data="Boolean(report)"
  :error="error"
  :empty="!loading && !report && !error"
  skeleton="cards"
  :skeleton-rows="4"
  min-height="320px"
  loading-title="正在汇总数据"
  @retry="load"
>
  <!-- 当 hasData 为 true 时重新拉取，旧 DOM 保持挂载并呈现 .is-refreshing + 顶部细线，绝不销毁图表与列表 -->
  <ReportBody v-if="report" :report="report" />
</AsyncContentBoundary>
```

2. **自定义布局使用 `useDelayedLoading`**（适合需要保留固定结构或特殊骨架的场景）：
```ts
import { useDelayedLoading } from '../composables/useDelayedLoading'

// 若接口 150ms 内返回则 showLoading 始终为 false；一旦出现则至少停留 220ms 避免频闪
const { showLoading } = useDelayedLoading(() => loading.value && !hasData.value, {
  delayMs: 150,
  minDisplayMs: 220,
})
```
冷启动等待 `< 150ms` 窗口期请放置 `<div class="feedback-state-placeholder" style="min-height: 260px" aria-busy="true"></div>` 保留布局高度（0 CLS）。

3. **直接使用 `<FeedbackState :delay-ms="150" ... />` 或 `<ContentSkeleton>`**：
- `<ContentSkeleton>` 默认内置 `140ms` CSS 渐显延迟，DOM 立即存在以支撑布局高度与测试断言，但快响应不会在视觉上闪出一帧骨架。
- 图表容器与图谱画布（如 ECharts、G6）必须在无数据时保留与图高一致的 `min-height`（如 `252px`、`390px`）。

---

## 3. 滚动渐显与阶梯入场（Scroll Reveal & Stagger）

所有渐显原语严格仅操作 GPU 合成属性 `transform` + `opacity`，默认 `once: true`、位移 `14px`、耗时 `360~380ms`、`cubic-bezier(0.22, 1, 0.36, 1)`，动画完自动释放 `will-change`，自动识别内部滚动父容器或文档视口，并自动响应 `@media (prefers-reduced-motion: reduce)`。

### 用法示例
- **指令 `v-reveal`**（单区块/标题入场；若在单测中独立挂载 `.vue` 文件，请在 `<script setup>` 显式 `import { vReveal } from '../directives/vReveal'`）：
```vue
<SectionHeading v-reveal title="课程学习" ... />
<section v-reveal="{ delay: 60 }" class="content-section">...</section>
```
- **组件 `<RevealSection>`**（包裹语义区块并可自定义 `tag`、`delay`、`distance`）：
```vue
<RevealSection tag="section" class="dashboard-hero" :delay="45">
  ...
</RevealSection>
```
- **阶梯组 `<StaggerGroup>`**（指标卡片、导航分组、列表卡片等；**总延迟上限强制 `<= 280ms`**）：
```vue
<StaggerGroup tag="section" class="metric-grid" :step-ms="45" :max-delay-ms="180">
  <MetricTile ... />
</StaggerGroup>
```

### 克制边界（禁止滥用）
以下高频交互区**严禁**添加滚动渐显动画：
- AI 对话流式输出气泡与消息列表
- 表格分页切换后的单行实时替换
- 弹窗内的表单实时输入检验与小按钮状态切换

---

## 4. 通用悬停菜单原语（`<HoverMenu>`）

所有顶部下拉或快捷切换菜单应复用 `src/components/HoverMenu.vue`，禁止再手写原生 `mouseenter`/`mouseleave` 定时器与定位样式。

- **内置能力**：Hover Intent（默认 `openDelay: 100ms` 防划过误弹、`closeDelay: 210ms` 防手抖误关）、外层 `.hover-menu-layer` 透明悬停桥接区（不受内层 `overflow-y: auto` 裁剪）、缩放微位移渐显动画、完整键盘操作（`Tab` / `Enter` / `Space` / `ArrowUp` / `ArrowDown` / `Home` / `End` / `Esc`）、点击 0ms 响应（兼顾触屏与单测）及外部点击自动关闭。

### 用法示例
```vue
<HoverMenu
  v-model:open="menuOpen"
  align="start"
  menu-class="breadcrumb-menu"
  menu-label="切换页面"
  :open-delay="100"
  :close-delay="210"
>
  <template #trigger="{ isOpen, toggle, onTriggerKeydown }">
    <button
      type="button"
      class="breadcrumb-current-btn"
      :aria-expanded="isOpen"
      aria-haspopup="menu"
      @click="toggle()"
      @keydown="onTriggerKeydown"
    >
      {{ currentLabel }}
    </button>
  </template>
  <template #default="{ close }">
    <RouterLink role="menuitem" :to="item.to" @click="close()">{{ item.label }}</RouterLink>
  </template>
</HoverMenu>
```

---

## 5. 全局表单与筛选栏规范（Form System）

新增或改造任何原生表单及弹窗表单时，统一复用 `src/styles-design-system.css` 中的表单规范类：

- **区块分组**：使用 `.form-section` + `.form-section-head`（`.form-section-title` / `.form-section-desc`）将复杂表单按业务模块分区。
- **字段与标签**：使用 `.form-field` 包裹标签与控件；标签用 `.form-label`，必填项加 `<span class="form-required" aria-hidden="true">*</span>`，字段说明使用 `.form-helper`。
- **平滑报错（不跳动）**：将接口或校验错误提示放入 `.form-error-slot`（配合 `:class="{ 'is-visible': Boolean(error) }"`）与 `.form-error-inner` > `.form-error-banner`，利用 CSS Grid `0fr -> 1fr` 平滑展开。
- **按钮主次与提交态**：底部操作区使用 `.form-actions`，遵循主按钮 `.button-dark`、次按钮 `.button-outline`、轻量操作 `.button-ghost`、危险操作 `.button-danger` 层级；提交中在按钮内部放置 `<span v-if="submitting" class="button-spinner" aria-hidden="true"></span>`。
- **顶部筛选工具栏**：使用 `.workspace-toolbar` 作为筛选栏容器，保证所有 `select`、`input` 与按钮基线对齐并自然响应式换行。

---

## 6. 五槽位循环展开卡片组（`<CycleExpandCards>`）

通用交互聚焦卡组位于 `src/components/CycleExpandCards.vue`，基于 5 槽位状态机（`slot -2` 隐藏、`slot -1` 紧凑胶囊、`slot 0` 居中展开、`slot +1` 紧凑胶囊、`slot +2` 隐藏）与 `requestAnimationFrame` 阻尼弹簧插值构建。

### 关键特性
- **固定舞台与标题栏**：舞台总高度锁定，卡片切换与展开绝不牵动页面下方内容跳动；顶部 `#header` 在胶囊态与展开态之间高度保持一致（默认 `56px`），避免标题折行突变，且不同槽位通过缩放（`scale`）、透明度（`opacity`）、层级（`z-index`）与盒阴影区分视差纵深。
- **跟手滚动 / 拖拽与惯性阻尼吸附**：开启 `:enable-wheel="true"` 后，支持鼠标刻度滚轮与触控板细腻滚动，以及触控/鼠标指针拖拽，滚动/拖动过程实时驱动连续虚拟偏移量与各槽位同步插值；停滚 `110ms` 或松手后依据释放速度惯性吸附到最近整数槽位。点击非激活胶囊带 `140ms` 防抖且拖拽后抑制误触。
- **页面滚动防锁死隔离**：仅当指针明确位于舞台内部、`:enable-wheel="true"` 且为有效纵向滚轮事件时拦截页面滚动；横向滚动（`|deltaX| > |deltaY|`）、缩放手势（`ctrlKey`/`metaKey`）与舞台外围滚动全部放行，绝不锁死整页滚动。
- **错峰正文显隐与速度耦合动态模糊**：离开 `slot 0` 的正文在前 30% 行程快速淡出，进入 `slot 0` 时在展开过半后柔顺淡入；移动期按实时速度施加 `filter: blur(...)`（默认峰值 `2.4px`），静止瞬间自动移除 `filter` 与 `will-change` 确保文字 100% 锐利，并遵循 `@media (prefers-reduced-motion: reduce)` 降级。
- **长列表指示器与安全索引收敛**：`items.length <= 8` 时展示全部指示圆点；超过 8 条自动切换为 **7 点滑动窗口圆点（两侧边缘渐小指示更多项）+ `当前 / 总数` 计数 + 迷你进度条**，结合 O(1) 模运算首尾零接缝循环支持 10~200+ 条长列表。当筛选/搜索/删除导致 `items.length` 缩减时，自动将激活索引安全收敛到 `[0, items.length - 1]` 避免越界或误跳回首项；同时做好 `0 / 1 / 2 / 3 / 4` 条数据兜底。

### 视图切换与状态记忆规范
- 浏览型长列表统一搭配 `src/composables/useDeckViewMode.ts`（`useDeckViewMode(storageKey, defaultMode)`）与 `src/styles-design-system.css` 中的 `.deck-view-switch` / `.deck-view-btn` 控件，提供`滚轮聚焦 / 全部列表`双向切换与 `localStorage` 记忆。
- 若页面存在卡片内多行内联编辑表单（如笔记编辑），进入编辑态前应自动切回列表视图或提供无裁切编辑区，保存/取消后优雅恢复。

### 调用示例
```vue
<CycleExpandCards
  :items="cards"
  :item-key="(item) => item.id"
  :expanded-height="232"
  :enable-wheel="true"
  aria-label="学习建议聚焦卡片组"
>
  <template #header="{ item, index, isActive }">
    <div class="my-card-head">
      <strong>{{ item.title }}</strong>
      <span v-if="!isActive">摘要</span>
    </div>
  </template>
  <template #body="{ item }">
    <p>{{ item.reason }}</p>
  </template>
</CycleExpandCards>
```

### 适用边界（严禁滥用）
- **适用**：个性化推荐聚焦、仪表盘重点知识点轮巡、错题巩固、自适应专项题单、个人笔记与收藏浏览、实验历史卡片浏览。
- **严禁**：管理端数据表格（如微课发布台、评测题库、用户/课程管理表）、复杂多字段表单、AI 助教实时流式对话区或高密度日志明细表。

---

## 7. 同构扫光骨架与无跳动交叉淡入（`<ShimmerSkeleton>` / `<SkeletonCrossfade>`）

- **`<ShimmerSkeleton>`**（`src/components/ShimmerSkeleton.vue`）：提供 `line` / `title` / `pill` / `circle` / `rect` / `card` / `chart` 预设，使用 `::after` + `linear-gradient` + `transform: translateX(-100%) -> translateX(100%)` 实现 GPU 合成扫光（浅色/深色主题由 `--shimmer-base` 与 `--shimmer-highlight` 控制），并在减弱动态模式下停用扫光动画。
- **`<ContentSkeleton>`**：除 `cards`、`reading`、`list`、`flashcard` 外，内置 `deck`、`dashboard-chart`、`report`、`teaching-dashboard`、`lesson`、`notes`、`drawer` 七种页面级同构骨架。
- **`<SkeletonCrossfade>`**（`src/components/SkeletonCrossfade.vue`）：使用同层 CSS Grid（`grid-area: 1 / 1`）叠放骨架层与内容层，集成 `useDelayedLoading` 防 `<150ms` 频闪、保持冷加载占位 `min-height`，加载完成时骨架层 `opacity: 1 -> 0`（并设 `pointer-events: none` 与 `exiting` 状态），真实内容层同步 `0 -> 1` 交叉淡入，`240ms` 结束后自动清理定时器并移除骨架 DOM（`<AsyncContentBoundary>` 已内置该容器）。

### 调用示例
```vue
<SkeletonCrossfade
  :loading="loading && !loaded"
  :has-content="loaded"
  :delay-ms="150"
  :min-display-ms="220"
  min-height="260px"
  label="正在加载数据"
>
  <template #skeleton="{ exiting }">
    <ContentSkeleton variant="notes" :rows="4" :delay-ms="0" :exiting="exiting" />
  </template>
  <MyContent v-if="loaded" />
</SkeletonCrossfade>
```

---

## 8. 全局弹簧居中弹窗规范（`<SpringModal>` 与 `springModalMotion`）

所有居中弹窗与二次确认框统一通过 `src/components/SpringModal.vue` 接入，严禁各自重复手写背景遮罩、滚动锁和全局 `Escape` 监听。

### 核心物理参数与行为契约
- **遮罩层（Scrim）**：纯色暗底层（`--modal-scrim-color`）驱动 `opacity`：`0 -> 0.45`（`220ms`, `cubic-bezier(0.22, 1, 0.36, 1)`）打开，`0.45 -> 0`（`180ms`, `cubic-bezier(0.4, 0, 1, 1)`）同步关闭；嵌套叠加时上层遮罩自动降为 `0.14` 避免过黑。
- **卡片进场（物理弹簧）**：以 `center center` 为缩放中心从 `scale(0.8)` 弹簧放大至 `1`（`stiffness = 260, damping = 20, mass = 1`，阻尼比 $\zeta \approx 0.62$，峰值过冲约 `1.0167`、`560ms` 收敛），并行快速淡入 `opacity: 0 -> 1`（`160ms`）；静止后清除临时 `transform` 与 `will-change` 保持文字与边框锐利。
- **卡片离场（无回弹）**：`180ms` 减速曲线（`cubic-bezier(0.4, 0, 1, 1)`）执行 `opacity: 1 -> 0` 与轻缩 `scale(1) -> scale(0.95)`；关闭瞬间对遮罩容器挂 `.is-leaving`（`pointer-events: none`），动画结束后再移除 DOM 并触发 `@after-leave`。
- **可打断、滚动稳定与无障碍**：基于 `src/domain/springModalMotion.ts` 的 WAAPI 采样与 `src/domain/springModalManager.ts` 弹窗栈，支持快速连续开关平滑衔接、`Tab` 焦点循环与关闭后焦点归还、栈式引用计数防 `body` 滚动条抖动；`@media (prefers-reduced-motion: reduce)` 下自动降级为纯透明度淡入淡出，在 JSDOM 测试环境中同步卸载兼容原有断言。
- **Element Plus 全局对齐**：`styles-design-system.css` 已将 `.el-overlay`、`.dialog-fade-*` 与 `.msgbox-fade-*` 对齐至同一 `0.45` 遮罩及 `--ease-modal-spring` / 退场规则。
- **排除边界**：仅用于居中模态弹窗与确认框；侧边抽屉（`AdminUserProfileDrawer`、`TutorView` 历史抽屉）与轻浮层（`<HoverMenu>`、Tooltip、气泡与 Toast）保持各自专属方向与定位动效。

### 调用示例
```vue
<SpringModal
  :open="open"
  :z-index="1200"
  :busy="submitting"
  backdrop-test-id="example-modal-backdrop"
  :initial-focus="() => primaryBtnRef"
  @close="onClose"
  @after-leave="onAfterLeave"
>
  <section class="my-modal-card" role="dialog" aria-modal="true" aria-label="标题">
    ...
  </section>
</SpringModal>
```

---

## 9. 模糊转清晰入场与图谱同构骨架规范（`<BlurReveal>` / `<BlurRevealImage>`）

- **纯 GPU 匀速扫光与三元组同构骨架**：
  - `<ShimmerSkeleton>` 与 `<ContentSkeleton>` 统一采用 `transform: translateX(-100%) -> translateX(100%)`、`1.45s linear infinite` 匀速循环扫光，`prefers-reduced-motion` 自动停用。
  - `<ContentSkeleton>` 新增 `graph-canvas`、`graph-sidebar`、`graph-mastery`、`graph-compare`、`graph-path`、`graph-quiz` 六种图谱与三元组同构骨架，统一由 `<SkeletonCrossfade>`（或 `<VisualizationViewport>` 延迟叠层）驱动平滑交叉退出。
- **`<BlurReveal>`**（`src/components/BlurReveal.vue`）：
  - 接收 `active`、`revealKey`、`blurPx`（默认 `14`）、`durationMs`（默认 `700`）、`delayMs` 与 `clipMode`（默认 `'animating'` 防止 `blur(14px)` 边缘溢散白边）。
  - 内容就绪后经双 `requestAnimationFrame` 从 `filter: blur(14px)` 沿 `cubic-bezier(0.22, 1, 0.36, 1)` 在 `700ms` 内平滑转清至 `blur(0px)`；动画完成（`transitionend` 或兜底计时）后立即彻底清除 `filter`、`will-change` 与 `transition` 内联样式，保证画布缩放、拖拽与文字绝对锐利。
- **`<BlurRevealImage>`**（`src/components/BlurRevealImage.vue`）：
  - 外层锁定 `aspectRatio`/`width`/`height` + `overflow: hidden` 防 CLS 与白边；加载期使用 `<ShimmerSkeleton>` 扫光占位，兼容 `img.complete && naturalWidth > 0` 浏览器缓存命中，就绪后执行 `14px -> 0px` (`700ms`) 模糊转清并在收尾清理 `filter` 与 `will-change`，失败时诚实展示兜底占位；开启 `prefers-reduced-motion: reduce` 时跳过模糊过渡直接清晰呈现。

---

## 10. 真实平滑进度条与严禁假进度规范（`useObservableProgress` + `<RealProgressBar>`）

- **唯一真实数据源原则与红线**：
  - 所有进度呈现统一接入 `src/composables/useObservableProgress.ts` 与 `src/components/RealProgressBar.vue`。
  - **绝对禁止使用 `setInterval` 或假计时器模拟匀速递增到 90% / 99% 的虚假进度**。仅在无真实百分比回报的黑盒长耗时单接口（如微课生成/发布、题库版本发布、单题多条件实验）中允许展示 `mode="indeterminate"`（并配合 `:show-percentage="false"` 与真实等待秒数），绝不伪造百分比。
- **四种诚实模式**：
  1. `determinate`：真实 `loaded / total` 字节或明确 `0 ~ 100` 占比（如本地 `FileReader.onprogress`、Axios `onUploadProgress` / 有 `Content-Length` 的 `onDownloadProgress`）。
  2. `segmented`：多状态分段批处理（`success` / `danger` / `active` / `pending`），如固定实验套件串行运行或题库批量导入结果占比。
  3. `stepped`：多请求并发/串行步进（`completedSteps / totalSteps`）或传 `milestones` 离散里程碑（如 AI 助教 SSE `连接服务 -> 图谱检索命中 N 条 -> 流式生成已接收 M 字 -> 整理完成`）。
  4. `indeterminate`：无法预知总大小/总时长的阶段（如题库上传达 100% 后的服务端逐行校验、缺失 `Content-Length` 的 Blob 流下载显示已接收字节、黑盒生成接口）。
- **平滑追赶与防频闪**：
  - `useObservableProgress` 内部维护 `displayProgress`，仅在真实 `targetProgress` 更新后通过 `requestAnimationFrame` 做帧率无关指数阻尼追赶（零跳格、不自增）；默认集成 `150ms` 防快响应频闪与 `420ms` 到达 100% 停留收起；响应 `@media (prefers-reduced-motion: reduce)` 立即吸附且停用流动扫光；`onScopeDispose` 完整释放所有 `rAF` 与定时器。

---

## 11. 全站图表进屏生长与同步数字计数规范（`useInViewOnce` / `<AnimatedNumber>` / ECharts 复用补间）

- **视口进屏一次性触发（`src/composables/useInViewOnce.ts`）**：
  - 使用 `IntersectionObserver`（默认 `threshold: 0.2`），自动调用 `findScrollableParent(el)` 定位项目实际可滚动父容器，触发一次后即刻 `unobserve` 与 `disconnect`；首屏可见元素经双 `rAF` 延时触发，保证原生 CSS 条形图先渲染 `scale(0)` 初始帧；不支持 `IntersectionObserver`（如 JSDOM 默认测试环境）自动降级为就绪。
- **同步计数原语（`src/composables/useSyncedCountUp.ts` + `src/components/AnimatedNumber.vue`）**：
  - 与图表生长共用 `800ms` 初始时长、`520ms` 更新时长及 `cubicOut` 减速曲线；实行“**数据已就绪 AND 容器已进屏**”双重门控。
  - 首次满足条件时从 `0` 计数至目标，支持 `decimals="auto"`、千分位、`showPlusSign` 与前后缀；数据因筛选/周期变化更新时从当前值平滑过渡，不闪烁归零重播；在 `prefers-reduced-motion: reduce` 或默认 JSDOM 测试环境中直接渲染终值（组件单测传 `forceAnimate` 验证中间帧）。
- **ECharts 动效底座（`src/domain/chartExport.ts`）**：
  - 全部 ECharts Option 构造器统一混入 `buildChartAnimationConfig(...)`（`animationDuration: 800`, `animationEasing: 'cubicOut'`, `animationDurationUpdate: 520`, 柱条错峰 `animationDelay`），减弱动态模式自动关闭。
  - 图表组件统一使用 `syncChartInstance(current, el, option)` 原地复用实例并增量 `setOption`，禁止每次筛选更新都 `safeDisposeChart` 销毁重建。
- **原生 CSS 条形/分布图生长约定**：
  - 容器绑定 `:class="{ 'is-chart-in-view': inView }"`；横向条初始 `transform: scaleX(0)`（`transform-origin: left center`），竖向柱初始 `scaleY(0)`（`bottom center`），进屏后切换至 `scale(1)`，过渡显式声明 `transform 800ms var(--ease-out-expo) var(--bar-delay, 0ms)` 与 `width`/`height 520ms var(--ease-out-expo)`；在 `@media (prefers-reduced-motion: reduce)` 中关闭过渡直接展现终态。

### 调用示例
```vue
<section ref="cardRef" :class="{ 'is-chart-in-view': inView }">
  <strong><AnimatedNumber :value="score" :ready="loaded" :in-view="inView" suffix="%" /></strong>
  <div class="bar-track"><i :style="{ width: `${score}%`, '--bar-delay': '45ms' }"></i></div>
</section>
```

---

## 12. 全套组合加载与交互动效速查矩阵

后续新增或迭代业务模块时，直接按场景对照下表组装基础设施，保持全站加载节奏、物理动效与主题兜底高度一致：

| 业务场景 | 标准组件组合 | 核心参数与减速曲线 | 静止态 / 交互收尾要求 |
| :--- | :--- | :--- | :--- |
| **页面冷启动与二次刷新** | `<SkeletonCrossfade>`（或 `<AsyncContentBoundary>`）+ `<ContentSkeleton>` / `<ShimmerSkeleton>` + `<RevealSection>` / `v-reveal` | `delayMs: 150` 防快响应频闪、`minDisplayMs: 220`、交叉淡入 `240ms`、`transform/opacity` GPU 扫光 `1.45s linear` | 有旧数据时保持挂起 `.is-refreshing`，严禁销毁图表与列表；完成后移除骨架 DOM |
| **三元组搜索与图谱 / 图片出图** | 同构骨架（`graph-*` / `<VisualizationViewport>`）+ `<BlurReveal>` / `<BlurRevealImage>` | 初始 `blur(14px)`、`opacity: 0.18`，`700ms cubic-bezier(0.22, 1, 0.36, 1)` 转清 | `settled` 瞬间必须彻底清除 `filter`、`transition` 与 `will-change` |
| **文件上传 / 下载与批处理** | `useObservableProgress` + `<RealProgressBar>` | `determinate` / `segmented` / `stepped`（真实数据源）；黑盒单接口用 `indeterminate` + `:show-percentage="false"` | 仅随真实数据经 `rAF` 平滑追赶，到达 `100%` 停留确认后优雅收起并释放合成层 |
| **全站图表与配套 KPI** | `useInViewOnce` + `<AnimatedNumber>` / `buildChartAnimationConfig` + `syncChartInstance` | `threshold: 0.2`，初始 `800ms`、更新 `520ms` 共用 `cubicOut` 曲线 | 实行 `ready && inView` 双重门控；筛选变更从旧值平滑过渡，禁止销毁实例重播 |
| **浏览型长列表** | `<CycleExpandCards>` + `useDeckViewMode` + `.deck-view-switch` | 5 槽位视差纵深 + `220/26` 阻尼弹簧；`:enable-wheel="true"` 停滚 `110ms` 惯性吸附；`> 8` 条启 7 点滑动窗口 + 进度条 | 静止清除 `filter` / `.is-moving`；`items.length` 缩减安全收敛索引；管理端表格禁用 |
| **居中弹窗与确认框** | `<SpringModal>` + `springModalMotion` / `<ConfirmDialog>` | 遮罩纯色底层 `0 -> 0.45`（`220ms`），卡片 `scale(0.8) -> 1` 弹簧（`260/20`），离场 `180ms` 无回弹轻缩至 `0.95` | 栈式管理层级、`Tab` 焦点陷阱与防 `body` 滚动抖动；抽屉与气泡保留原生方向动效 |
| **3D 翻面信息卡** | `<FlipCard3D>`（`v-model:flipped` / 非受控 + `instantResetKey`） | 舞台 `perspective: 1100px`（移动 `960px`），`display: grid` 同格叠放，`560ms cubic-bezier(0.22, 1, 0.36, 1)` 仅过渡 `transform` | `backface-visibility: hidden` + `translateZ(1px)` 防穿透；`transitionend` 释放 `will-change`；切卡 `is-instant` 瞬时归正 |

### 三条不可突破的工程红线
1. **严禁伪造假进度条**：全站任何位置禁止使用 `setInterval` 或假计时器匀速递增至 `90%` / `99%`；黑盒长耗时请求只能诚实呈现 `mode="indeterminate"` 与真实已等待秒数。
2. **静止后彻底清理 `filter` 与 `will-change`**：`<BlurReveal>`、`<BlurRevealImage>`、`<CycleExpandCards>`、`<SpringModal>` 及已完成进度条在静止状态下不得残留内联 `filter`、临时 `transform` 或 `will-change`。
3. **滚轮舞台绝不劫持外围页面滚动**：`<CycleExpandCards :enable-wheel="true">` 仅在指针明确位于卡片舞台内且为有效纵向滚轮时拦截事件；横向手势、缩放与外围页面留白滚动必须顺畅放行。

### 主题与无障碍核对清单
- **深浅色主题**：所有背景、高亮扫光（`--shimmer-base` / `--shimmer-highlight`）、遮罩底色（`--modal-scrim-color`）、进度语义色与卡片阴影均引用 `styles-design-system.css` 变量（`.vue` `<style>` 中严格保持 `0` 个 `#hex`）。
- **减弱动态效果（`prefers-reduced-motion: reduce`）**：停用扫光与流光动画，跳过 `14px` 模糊与弹簧位移直接呈现最终清晰稳态，同步关闭图表与数字补间，所有文本与内容保持 `opacity: 1` 可见可交互。

---

## 13. AI 助教无框 2D 数字人与音文同步朗读规范

AI 助教页（`/tutor`）采用**纯 2D 原画透明立绘（无任何圆框或底部栏约束）+ 顶栏独立设置弹窗**体系，由 `src/components/TutorAvatarStage.vue`（Teleport 至 `body` 的无框动效舞台）、`src/components/TutorAvatarSettingsModal.vue`（`<SpringModal>` 独立设置弹窗）、`src/composables/useTutorAvatarPrefs.ts`、`src/composables/useAudioLipSync.ts`、`src/composables/useTutorSpeechQueue.ts` 与 `src/domain/sanitizeTextForSpeech.ts` 协同构成。

### 资源配置与分层表情
- **静态资源目录**：`frontend/public/avatar/` 托管 4 套 `288×320` RGBA 原画透明立绘（`skins/default.png`、`moonlight.png`、`sakura.png`、`cyber.png`）与 `manifest.json`（含 `tts.defaultVoice: "custom-audio-clone"` 及每套皮肤口型坐标）。
- **无框物理动效与指读表情**：基于 `pointermove` 计算 `420px` 贴近吸引与立体视线转向（`rotateX/Y/Z`）、5 套自动轮播休闲小动作；朗读时定位 `[data-speaking-active="true"]` 文本区域坐标向文字方向伸手点指，并以 SVG 柔边表情层依据 `lipSyncWeights` 实时驱动樱桃嘴型张合；严格响应 `prefers-reduced-motion: reduce`。

### 音文同步、消息旁开关与资源回收
- **音文进度同步**：启用自动朗读且支持 Web Audio 时，首句短语（`6~24` 字）优先切分触发 TTS（并行预取后续 `3` 句，首音 `6.5s` 超时安全兜底）；文本随 `AudioBuffer` 实时播放进度（`AudioContext.currentTime / duration`）经 `sliceMarkdownSafely` 平滑同步显现，消除“字早出完、声后到”的割裂感。
- **声音开关贴近文本**：人物周边不保留任何工具按钮；声音开关按钮置于正在流式生成/朗读的消息卡片旁（`tutor-reading-sound-toggle`），关闭声音时立即停播并瞬间释放完整正文。
- **音频资源回收红线**：切出对话活动、隐藏数字人或离开 `/tutor` 时立即调用 `speech.stop()` / `speech.dispose()` 释放 `AudioContext`、`speechSynthesis`、事件监听与 `rAF`；布局严禁使用独立分栏 `.tutor-avatar-pane` 或 `.tutor-aside`。



## 错题闭环攻克工作台与教研预填约定

- **工作台弹窗范式**：`WrongQuestionWorkbenchModal.vue` 基于 `<SpringModal>` 承载三步闭环（Step 1 AI+三元组剖析、Step 2 `<RealProgressBar mode="stepped">` + 原地变式题验证、Step 3 闪卡/笔记幂等沉淀），供 `WrongBookView`、`PracticeView`、`ReviewView` 共用，避免撑破 5 槽位卡片舞台高度。
- **教研干预真预填**：`TeachingDashboardView.vue` 跳转 `/admin/content` 时携带 `tab`、`courseId`、`knowledgePointId`、`mistakeHint`，`MicroLessonAdminView.vue` 与 `AdminView.vue` 解析 `route.query` 并自动选中/预填对应上下文。

## 跨模块联动与收口约定

- **工作台双向出口**：`WrongQuestionWorkbenchModal.vue` 内图谱三元组跳转统一携带 `?entity=...` 对齐 `GraphView.vue`；费曼复述跳 `/tutor?activity=feynman&entity=...`；「让数字人语音精讲」携带 `prompt` + `autoSpeak=1` 跳 `/tutor`；「转交教师答疑」直调 `POST /api/tutor/unresolved-questions` 并做好客户端防连点。
- **答疑记忆沉淀**：`TutorTeacherQaPanel.vue` 对已解答工单提供幂等「存入笔记」「生成闪卡」，兼容 `teacherName`/`repliedByName`、`sessionId`/`tutorSessionId`、`messageId`/`tutorMessageId`。
- **微课与报告收口**：`MicroLessonView.vue` 提供小节进度打卡、可点击三元组与 `<LearningContextActions>`；`LearningReportView.vue` 展示错题验证式消错率与高频错因进度条（复用 `useInViewOnce` + `<AnimatedNumber>` + `prefers-reduced-motion`），并支持携带 `?knowledgePoint=` 直达 `WrongBookView.vue`。

---

## 14. 移动端友好 3D 翻面卡片规范（`<FlipCard3D>`）

为“正面概览 ↔ 背面详解”双态卡片统一提供 `src/components/FlipCard3D.vue` 原语，确保桌面与移动端均具备原地零移位、无文字镜像、无误触与防偷跑特性：

### 1. 核心 API 与 CSS 变量定制
- **Props**：`flipped?: boolean`（配合 `v-model:flipped` 受控；省略即走非受控内部态）、`defaultFlipped?: boolean`、`disabled?: boolean`、`instantResetKey?: string | number`（切卡键值变化时跳过过渡直接归位正面）、`ariaLabelFront` / `ariaLabelBack`、`perspective`、`surfaceTestId` / `frontTestId` / `backTestId`。
- **Emits / Slots**：`update:flipped`、`flip`；`#front` 与 `#back` 作用域插槽暴露 `{ flipped, toggle }`。
- **Token 变量**：页面可通过 `--flip-padding`、`--flip-surface`、`--flip-back-surface`、`--flip-border`、`--flip-radius`、`--flip-shadow`、`--flip-perspective` 定制表面质感，严格复用 `styles-design-system.css` 变量（`0 #hex`）。

### 2. 零布局偏移、防镜像与性能清理约定
- **CLS = 0 同格叠放**：`.flip-card-inner` 使用 `display: grid`，正反面（`.flip-card-face`）共占 `grid-area: 1 / 1`，容器高度始终锁定为双面最大值，翻面全程外层 `top / left / width / height` 不发生位移。
- **防镜像与中点 Z-fighting**：双面均声明 `backface-visibility: hidden` 与 `-webkit-backface-visibility: hidden`，分别应用 `rotateY(0deg) translateZ(1px)` 与 `rotateY(180deg) translateZ(1px)`，避免 Safari / 移动端 Chrome 在 90° 中点处图层穿插闪屏。
- **按需合成层**：仅对 `transform` 执行 `560ms var(--ease-out-expo)` 过渡（严禁 `transition: all`）；翻转开始时激活 `.is-animating`（`will-change: transform`），`transitionend`（或 650ms 兜底定时器）后立即卸载，保证静止文字锐利。

### 3. 移动端触控、切卡防偷跑与无障碍降级
- **触控与控件隔离**：舞台开启 `touch-action: manipulation` 与 `-webkit-tap-highlight-color: transparent`；点击命中内部 `button`、`a`、`input`、`textarea`、`select`、`label`、`summary`、`[role="link"]`、`[contenteditable="true"]`、`[data-no-flip]` 或存在非空划词选区时跳过翻面。
- **隐藏面惰性化与焦点回收**：非朝向面自动附带 `aria-hidden="true"`、`inert` 与 `pointer-events: none`，避免屏幕阅读器与移动端穿透点击隐藏控件；若翻面瞬间焦点落在新隐藏面内，自动回收到舞台焦点。
- **切卡瞬时归正（`instantResetKey`）**：列表/队列切换（含仅剩 1 张卡提交评分自增 epoch）同步挂载 `.is-instant`（`transition: none`）并复位到正面，经双帧 `requestAnimationFrame` 提交首帧后再恢复过渡，严禁闪出新卡背面答案后再缓慢翻回。
- **键盘与 `prefers-reduced-motion`**：舞台聚焦响应 `Enter` / `Space` 并阻止冒泡（避免与页面全局空格快捷键冲突）；在 `prefers-reduced-motion: reduce` 下自动关闭 3D 旋转，降级为同格柔和透明度切换。

### 4. 已落地场景与禁用边界
- **已落地页面**：`FlashcardsView.vue`（概念闪卡主卡）、`MasteryMapView.vue`（能力路线图 `.roadmap-card`）、`StudentGuideView.vue`（第 1 节学习闭环 3 张导览卡）。
- **明确禁用场景**：不得替代已使用 `<CycleExpandCards>` 的长列表卡片，也不得用于表单输入区、管理端数据表格、`MicroLessonView.vue` 长文流或需要同屏横向对照的 `ConceptComparisonPanel.vue`。
