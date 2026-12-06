# 分段与导航切换 Squash & Stretch 形变动效设计文档

**日期**：2026-12-04  
**状态**：已确认并准备落地

## 1. 设计目标与反目标

- **目标**：为全站分段切换控件、左侧主/次导航菜单及面包屑最后一项下拉菜单引入物理驱动的 **Squash & Stretch（挤压与拉伸）** 滑块形变动效：
  1. 滑块起步时沿移动方向明显拉伸（横向分段水平拉伸、纵向菜单垂直拉伸）；
  2. 移动过程中保持连续平滑形变，并按体积近似守恒对正交轴施加微克制收缩；
  3. 到达目标位置时经历短暂微挤压并搭配弹性缓动回弹，精确恢复目标按钮/菜单项的原始宽高与边距；
  4. **文字、图标、徽章与外层背景轨道全程保持静止且不变形**；
  5. 高频连续切换支持从实时位置无缝打断反转；在 `prefers-reduced-motion: reduce` 或无真实布局环境（如 JSDOM 默认环境）下平稳降级。
- **反目标**：
  - 绝不对 `.active` 按钮或包含文字的容器施加形变，防止文案/图标随滑块一起拉扁；
  - 绝不使用纯 CSS 固定宽度/固定下标方案（无法兼容动态中文文本宽与增删项）；
  - 不对带有绿/红答题语义底色的题号格子（如 `GraphTripleQuizPanel` `.kg-quiz-pills`）强行覆盖背景滑块。

## 2. 方案选型结论

选用**共享双弹簧前/后缘错相 WAAPI 物理基础设施（`squashStretchMotion.ts` + `v-squash-track` + CSS 变量驱动变体）**：
- 在目标轨道容器内动态管理一枚独立的 `<span class="squash-thumb" aria-hidden="true">`（`position: absolute; z-index: 0; pointer-events: none`）；
- 所有子交互项置于 `position: relative; z-index: 1` 且在滑块就位后将自身的 `.active` 实心背景交给 `.squash-thumb` 绘制（保留静止文案对比度与焦点环）；
- 复用 `springModalMotion.ts` 中的解析阻尼谐振子 `evaluateSpring`。

## 3. 核心物理模型设计

设当前矩形 `fromRect = { left, top, width, height }`，目标矩形 `toRect = { left, top, width, height }`：

1. **主/正交轴自适应**：比较中心位移 `|dx|` 与 `|dy|`，自动确定主移动轴（水平分段为 `x`，左侧菜单与面包屑下拉为 `y`）。
2. **前导/后随双弹簧错相包络（`durationMs = 340` / 菜单跟随 `280`）**：
   - **前导边缘（Leading Edge）**：轻欠阻尼弹簧（`k = 380, c = 31, m = 1`，$\zeta \approx 0.795$），起步率先冲向目标并在抵达时仅保留约 `1.6%` 极细微缓停过冲，质感干脆自然；
   - **后随边缘（Trailing Edge）**：高阻尼平顺跟随弹簧（`k = 220, c = 27, m = 1`，$\zeta \approx 0.910$），滞后顺滑追踪且几乎无回弹（过冲 $\approx 0.1\%$）；
   - **短距起步最小脉冲 & 超长距封顶**：对短距相邻跳转补充柔和 `launchEnvelope` 拉伸脉冲（起步期约 `10%~15%` 自然延展，着陆期约 `1.5%` 轻柔缓冲），同时封顶最大拉伸倍率为 `1.28×` 以避免远距跳转拉扯过猛；
   - **正交轴体积守恒补偿**：按主轴拉伸比 $r$ 对正交轴施加克制微调（`transform: scaleX/Y(clamp(r^-0.24, 0.91, 1.018))`），随后精准回归 `scale(1, 1)` 并清零内联 `transform` 与 `will-change`。
3. **缩放母容器与滚动偏移校正**：测量 `trackEl.getBoundingClientRect().width / trackEl.offsetWidth` 反解真实未缩放 CSS 像素，并扣除轨道边框厚度与累加 `scrollLeft/scrollTop`，确保弹窗内、抽屉内、`HoverMenu` 弹出过渡期间及横向可滚标签栏均零偏差。

## 4. 全站应用场景清单

| 场景类别 | 接入控件与位置 | 交互行为 |
| :--- | :--- | :--- |
| 左侧菜单切换 | [App.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/App.vue) `.nav-group-items`（含折叠态 72px 图标轨）、`.nav-sublist`、`.nav-flyout-menu` | 一二级激活项纵向拉伸切换（同步携带左侧强调条）；悬浮二级菜单支持鼠标与键盘焦点实时弹性跟随并回落至当前项 |
| 面包屑导航最后一项下拉菜单切换 | [App.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/App.vue) `.breadcrumb-menu` & `.user-menu-dropdown` | 展开时定位到当前页面 `.active` 项，鼠标悬停 / 键盘上下键浏览同级菜单项时纵向弹性跟踪，离开时滑回激活项；顶栏按钮文案平滑切换 |
| 全局共享视图与管理中心 | `.deck-view-switch`（错题/专项/笔记/实验历史 4 处）、`.admin-center-tabs`（内容与实验中心） | 白色卡片或悬浮高亮药丸横向拉伸弹性滑动，背景轨道静止 |
| 学习、图谱与助教页 | [GraphView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/GraphView.vue)、[MasteryMapView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/MasteryMapView.vue)、[TutorView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/TutorView.vue)、[TutorComposer.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorComposer.vue)、[TutorAvatarSettingsModal.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorAvatarSettingsModal.vue) | 图谱模式/跳数、掌握画布/路线图与筛选、助教活动标签、发送框小开关拇指（横向拉伸关键帧）及数字人尺寸/语速/皮肤网格 |
| 复习、题库、微课与后台筛选 | [WrongBookView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/WrongBookView.vue)、[PracticeView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/PracticeView.vue)、[FlashcardsView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/FlashcardsView.vue)、[RecommendationsView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/RecommendationsView.vue)、[NotesAndBookmarksView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/NotesAndBookmarksView.vue)、[QuestionBankView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/QuestionBankView.vue)、[ExperimentsView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/ExperimentsView.vue)、[AdminCoverageAuditView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/AdminCoverageAuditView.vue)、[AdminUserProfileDrawer.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/AdminUserProfileDrawer.vue)、[MermaidDiagram.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/MermaidDiagram.vue)、[CourseView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/CourseView.vue) | 全部分段选项卡、章节目录（`.study-outline > div`）、段落索引（`.section-toc`）及图表源码视图统一启用滑块形变动效 |

## 5. 合规与工程约束

- **禁止硬编码色值**：所有 `.vue` `<style>` 中不得出现 `#hex`，全量复用 `--surface`、`--accent-soft`、`--border-focus` 等设计系统 CSS 变量；
- **CSS 类静态扫描通过**：`scripts/scan-vue-classes.mjs --check` 保持 `0 missing classes`；
- **禁写 `transition: all`**：延续 `design-system-contract.test.ts` 规范，显式声明变换属性。
