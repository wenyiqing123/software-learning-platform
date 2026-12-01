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
- **固定舞台与标题栏**：舞台总高度锁定，卡片切换与展开绝不牵动页面下方内容跳动；顶部 `#header` 在胶囊态与展开态之间高度保持一致（默认 `56px`），避免标题折行突变。
- **错峰正文献隐与动态模糊**：离开 `slot 0` 的正文在前 30% 行程快速淡出，进入 `slot 0` 时在展开过半后柔顺淡入；移动期速度耦合 `filter: blur(...)`（默认峰值 `2.4px`），静止瞬间自动清除 `filter` 样式确保文字 100% 锐利。
- **边界数据兜底**：支持 `0`、`1`、`2`、`3`、`4` 及 `5+` 条数据的自适应槽位映射与无限循环；支持连续快速点击重定目标（Retargeting）、方向键切换与 `@media (prefers-reduced-motion: reduce)` 降级。

### 调用示例
```vue
<CycleExpandCards :items="cards" :expanded-height="232" aria-label="学习建议聚焦卡片组">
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
- **适用**：个性化推荐聚焦、仪表盘重点知识点轮巡、概念提示/阶段洞察等卡片流。
- **严禁**：数据表格、复杂多字段表单、AI 助教实时流式对话区或高密度日志列表。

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
