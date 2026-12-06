# 分段与导航切换 Squash & Stretch 形变动效实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为全站分段切换控件、左侧主/次导航及面包屑最后一项下拉菜单实现连续的 Squash & Stretch 滑块形变动效，保持文字与背景轨道静止且零布局偏移。

**Architecture:** 复用 `springModalMotion.ts` 的解析弹簧公式构建 `squashStretchMotion.ts`（双弹簧前/后缘错相 + 正交体积守恒计算与 WAAPI 调度），封装通用指令 `vSquashTrack` 与全局 CSS 滑块变体规则，接入 `App.vue` 导航/面包屑菜单及全站适合切换的场景控件。

**Tech Stack:** Vue 3.5 + TypeScript + Web Animations API (WAAPI) + CSS Custom Properties + Vitest / Vue Test Utils + JSDOM。

**Spec:** [2026-12-04-squash-stretch-switching-design.md](../specs/2026-12-04-squash-stretch-switching-design.md)

## Global Constraints

- 零新增第三方运行时依赖。
- `.vue` 文件 `<style>` 中严禁出现 `#hex` 十六进制字面量，`styles-design-system.css` / `styles.css` 等中严禁出现 `transition: all`。
- `scripts/scan-vue-classes.mjs --check` 必须通过（`0 missing classes`）。
- `@media (prefers-reduced-motion: reduce)` 下滑块不产生位移动画与形变，瞬时到位；静止状态不残留 `will-change` 与临时内联 `transform`。
- 保留 `.active`、`.nav-item`、`role="tablist"`、`aria-selected`、`aria-expanded` 与键盘导航既有行为，不破坏现存单元测试。

## Review Focus

- **短距 & 大跨度极端尺寸跳转**：短距（如 `10px`~`30px`）仍能看出起步拉伸与着陆轻回弹，大跨度（> 400px）不会拉得过细断裂，且从窄标签跳宽标签时宽度变化平滑无负值坍缩。
- **父容器缩放与滚动偏移补偿**：在 `<HoverMenu>`（`scale(0.97)` 入场）、`<SpringModal>`（`scale(0.8 -> 1)` 入场）以及 `.workspace-tabs` / `.breadcrumb-menu` 存在滚动条时，计算滑块坐标精准对齐实际像素。
- **悬停/键盘聚焦预览与离开回弹**：在 `.breadcrumb-menu` 与 `.nav-flyout-menu` 中 `mouseenter` 或 `ArrowUp/ArrowDown` 切项时实时滑动跟随，鼠标离开与失焦时平滑滑回 `.active` 项。
- **高频连续切换中途打断**：在 420ms 动画尚在中途时连续点击第 3、第 4 项，滑块从实时 `getBoundingClientRect()` 无缝接管起跳，无跳闪。
- **零测量/隐藏容器/JSDOM 安全回退**：在未布局完成或宽高为 `0` 的环境中不置 `data-squash-positioned="true"`，保留原生 `.active` 静态外观不丢激活样式。

---

### Task 1: 构建形变物理核心模块 `squashStretchMotion.ts` 与测试（TDD）

**Files:**
- Create: `software-learning-platform/frontend/src/domain/squashStretchMotion.test.ts`
- Create: `software-learning-platform/frontend/src/domain/squashStretchMotion.ts`
- Reference: `software-learning-platform/frontend/src/domain/springModalMotion.ts`

- [ ] **Step 1:** 编写 `squashStretchMotion.test.ts`（覆盖水平/垂直轴判断、起步期拉伸峰值 > 起止宽、中段连续形变、末帧精确收敛回目标宽高且 `scale(1, 1)`、短距最小脉冲与超长距封顶、中断重采样及减动效即时降级）。
- [ ] **Step 2:** 运行 `npx vitest run src/domain/squashStretchMotion.test.ts` 确认 RED 失败。
- [ ] **Step 3:** 实现 `squashStretchMotion.ts`，导出 `SquashRect`、`SquashAxis`、`SQUASH_STRETCH_CONFIG`、`resolvePrimaryAxis`、`sampleSquashStretchKeyframes`、`animateSquashThumb` 与矩形测量辅助 `measureRelativeRect`。
- [ ] **Step 4:** 运行 `npx vitest run src/domain/squashStretchMotion.test.ts` 确认 GREEN 通过。

### Task 2: 实现通用指令 `vSquashTrack`、滑块全局样式及指令单元测试（TDD）

**Files:**
- Create: `software-learning-platform/frontend/src/directives/vSquashTrack.test.ts`
- Create: `software-learning-platform/frontend/src/directives/vSquashTrack.ts`
- Modify: `software-learning-platform/frontend/src/styles-design-system.css`
- Modify: `software-learning-platform/frontend/src/styles.css`
- Modify: `software-learning-platform/frontend/src/main.ts`

- [ ] **Step 1:** 编写 `vSquashTrack.test.ts`（模拟真实 `getBoundingClientRect` / `offsetWidth` 几何环境，测试 `.squash-thumb` 注入、文字层级隔离、激活切换触发 WAAPI `element.animate` 传出拉伸关键帧、`trackHover` 悬停与 `focusin` 跟随并移出回落 `.active`、`data-squash-positioned` 设置、以及卸载清理监听器）。
- [ ] **Step 2:** 运行 `npx vitest run src/directives/vSquashTrack.test.ts` 确认 RED 失败。
- [ ] **Step 3:** 实现 `vSquashTrack.ts`（含 `MutationObserver`、`ResizeObserver`、`scroll` 监听、`pointerenter/mouseover/mouseleave`、`focusin/focusout`，以及带父容器 `scaleX/Y` 补偿与同项纯尺寸变动防抖静默更新）；在 `styles-design-system.css` 与 `styles.css` 补充 `.squash-track` / `.squash-thumb` 各主题变体规则及减弱动态降级规则，在 `main.ts` 注册指令。
- [ ] **Step 4:** 运行 `npx vitest run src/directives/vSquashTrack.test.ts tests/design-system-contract.test.ts` 确认全部通过。

### Task 3: 接入左侧菜单切换与面包屑最后一项下拉菜单切换（`App.vue` + 验证测试）

**Files:**
- Modify: `software-learning-platform/frontend/src/App.vue`
- Modify: `software-learning-platform/frontend/src/AppRoleNavigation.test.ts`

- [ ] **Step 1:** 在 `App.vue` 中接入：
  - `.nav-group-items` 挂载 `v-squash-track="{ itemSelector: '.nav-item', variant: 'nav-primary' }"`；
  - `.nav-sublist` 挂载 `v-squash-track="{ itemSelector: '.nav-subitem', variant: 'nav-sub' }"`；
  - `.nav-flyout-menu` 挂载 `v-squash-track="{ itemSelector: '.nav-flyout-item', trackHover: true, variant: 'menu' }"`；
  - `HoverMenu` 内的 `.breadcrumb-menu` 绑定 `v-squash-track="{ itemSelector: '.breadcrumb-menu-item', trackHover: true, variant: 'menu' }"`（通过 `HoverMenu.vue` / `App.vue` 暴露或在 `HoverMenu` 支持菜单内部滑块配置 `menuSquashTrack`），并为 `.user-menu-dropdown` 启用同款悬停/焦点跟随滑块。
  - 为面包屑按钮 `.breadcrumb-current-btn` 文案切换添加平稳的轻微弹性过渡支持（仅在偏好动效时启用）。
- [ ] **Step 2:** 在 `AppRoleNavigation.test.ts` 补充左侧菜单切换、折叠悬浮二级菜单与面包屑下拉悬停/键盘切换的滑块行为断言（含现有所有路由测试回归）。
- [ ] **Step 3:** 运行 `npx vitest run src/AppRoleNavigation.test.ts tests/design-system-contract.test.ts` 确认全绿。

### Task 4: 全站分段控件、开关与选项卡场景接入与校验

**Files:**
- Modify: `software-learning-platform/frontend/src/views/AdaptivePracticeView.vue`
- Modify: `software-learning-platform/frontend/src/views/AdminContentCenterView.vue`
- Modify: `software-learning-platform/frontend/src/views/AdminCoverageAuditView.vue`
- Modify: `software-learning-platform/frontend/src/views/AdminExperimentCenterView.vue`
- Modify: `software-learning-platform/frontend/src/views/CourseView.vue`
- Modify: `software-learning-platform/frontend/src/views/ExperimentsView.vue`
- Modify: `software-learning-platform/frontend/src/views/FlashcardsView.vue`
- Modify: `software-learning-platform/frontend/src/views/GraphView.vue`
- Modify: `software-learning-platform/frontend/src/views/MasteryMapView.vue`
- Modify: `software-learning-platform/frontend/src/views/NotesAndBookmarksView.vue`
- Modify: `software-learning-platform/frontend/src/views/PracticeView.vue`
- Modify: `software-learning-platform/frontend/src/views/QuestionBankView.vue`
- Modify: `software-learning-platform/frontend/src/views/RecommendationsView.vue`
- Modify: `software-learning-platform/frontend/src/views/TutorView.vue`
- Modify: `software-learning-platform/frontend/src/views/WrongBookView.vue`
- Modify: `software-learning-platform/frontend/src/components/AdminUserProfileDrawer.vue`
- Modify: `software-learning-platform/frontend/src/components/MermaidDiagram.vue`
- Modify: `software-learning-platform/frontend/src/components/TutorAvatarSettingsModal.vue`
- Modify: `software-learning-platform/frontend/src/components/TutorComposer.vue`

- [ ] **Step 1:** 按视觉变体（`'surface'` / `'accent-soft'` / `'accent-soft-bordered'`）统一接入各视图分段切换控件、章节目录及 `TutorComposer` 小开关 `Squash & Stretch` 关键帧，清理重叠过渡并确保每份 `.vue` 的 `<style>` 无 `#hex` 与缺失 CSS 类。
- [ ] **Step 2:** 为代表性视图/组件（如 `TutorView`、`GraphView`、`TutorComposer`、`WrongBookView`）运行定向 Vitest 测试 + `tests/design-system-contract.test.ts`。

### Task 5: 全量前端回归测试与生产构建验证

- [ ] **Step 1:** 运行 `npx vitest run --maxWorkers=4` 验证所有测试文件零失败、零跳过。
- [ ] **Step 2:** 运行 `npm run build`（`vue-tsc -b && vite build`）确认 TypeScript 类型检查与生产打包通过。
