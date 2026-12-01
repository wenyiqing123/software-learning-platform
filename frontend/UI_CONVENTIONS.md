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
