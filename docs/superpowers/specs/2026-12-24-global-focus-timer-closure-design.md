# 全局专注倒计时悬浮窗与学习计划闭环设计

**日期：** 2026-12-24  
**范围：** `frontend/src/composables/useFocusTimer.ts`、`frontend/src/components/FocusTimerFloatingWidget.vue`、`frontend/src/components/PomodoroTimer.vue`、`frontend/src/views/StudyPlanView.vue`、`frontend/src/App.vue`

## 1. 背景与要解决的问题

学生在 `/study-plan`（每日学习计划）点击「开始专注」后，需要前往 `/courses`（课程阅读）、`/practice`（课程练习）、`/review`（到期复习）或 `/tutor`（AI 学习助教）完成真实学习操作。原实现将倒计时状态与 `setInterval` 存放在 `PomodoroTimer.vue` 局部状态并在 `onBeforeUnmount` 中销毁，导致：

1. **切页即断**：离开 `/study-plan` 后组件卸载，倒计时立刻消失并重置。
2. **启动与学习页割裂**：计划任务行无法一键带专注跳转，番茄钟启动后也无直达关联任务学习页入口；且今日计划全部 `COMPLETED` 时任务关联选择器直接消失。
3. **跨页学习与到点无闭环**：在其他页面完成阅读/答题触发 `learning:changed` 后计时器不感知任务状态变化；倒计时在非计划页归零（`00:00`）时无提醒，也缺少「核验标记任务完成 → 5 分钟休息 → 下一轮专注」的闭环衔接。
4. **后台节流漂移与账号隔离缺失**：纯 `remainingSeconds -= 1` 在后台标签页受浏览器节流影响漂移、同会话刷新即丢；且缺少 `session:changed` 登出/切号清零隔离。

## 2. 方案对比与选型

- **方案 A（采纳）：全局响应式单例 `useFocusTimer` + `App.vue` `<Teleport to="body">` 可折叠/可拖拽悬浮框 `FocusTimerFloatingWidget.vue`**  
  `/study-plan` 页内主卡片与跨页悬浮框共享同一状态源，在 `/study-plan` 本页自动隐藏悬浮框避免同屏双时钟，切往其他学生端页面时无缝接力展示，支持收起为迷你胶囊及拖拽避让。
- **方案 B（未采纳）：顶栏常驻胶囊** —— 顶栏右侧已承载 7 项全局操作，窄屏空间局促且到点提醒弱。
- **方案 C（未采纳）：路由 `<KeepAlive>` 保活 `StudyPlanView`** —— 仅保活组件无法在其他学习页面展示倒计时，且影响计划页切回刷新。

## 3. 核心设计

### 3.1 `useFocusTimer` 全局状态与墙钟校准
- **四态生命周期（`phase`）**：`idle`（初始未激活）→ `running`（计时中）↔ `paused`（暂停待续）→ `completed`（归零待确认闭环）；`isActiveSession = phase !== 'idle'`。
- **墙钟防漂移**：运行态记录 `endTimeMs = Date.now() + remainingSeconds * 1000`，每次 tick 及 `visibilitychange` 通过 `Math.ceil(Math.max(0, endTimeMs - Date.now()) / 1000)` 计算剩余秒数，兼容后台标签页唤醒与 Vitest `vi.useFakeTimers()`。
- **同会话恢复与跨账号隔离**：快照写入 `sessionStorage['slp:focus-timer:v1']` 并绑定当前用户标识（`slp-user-id` / `slp-access-token`）；收到 `session:changed`、退出登录或角色为 `ADMIN` 时立即停止计时并清空内存与 `sessionStorage`。
- **任务列表同步与全完成态兜底**：同步接收 `StudyPlanView` 传入的 `tasks`，并在跨页收到 `learning:changed`（或刷新后存在关联任务但列表未水合）时后台拉取 `studyPlanToday()` 刷新任务状态；支持绑定待办任务、复盘已完成任务或选择「自由专注（不绑定具体计划项）」，关联任务在专注中途变为 `COMPLETED` 时保留展示「已完成」正反馈而不清空上下文。

### 3.2 `FocusTimerFloatingWidget.vue` 全页面悬浮框
- **挂载与显隐**：挂载在 `App.vue` 根部 `<Teleport to="body">`，仅当 `isStudent && activePath !== '/login' && activePath !== '/study-plan' && isActiveSession` 时渲染。
- **双形态与拖拽避让**：
  - **展开态**：展示阶段徽章、等宽数字时钟 `MM:SS`、真实进度条、关联任务标题与「去完成 →」跳转按钮、暂停/继续、核验标记完成、重置/关闭及折叠按钮。
  - **迷你胶囊态**：单行紧凑显示阶段点、剩余时间、暂停/继续快捷钮与展开钮；倒计时归零进入 `completed` 态时自动展开提醒。
  - **停靠与避让**：默认停靠右下角（`right: 22px; bottom: 22px`），当教师答疑回复 Toast 显示时自动上移至 `bottom: 108px`，在 `/tutor` 页默认上移至 `bottom: 96px` 避让底部提问框，窄屏（`<= 620px`）自动上移至 `bottom: 74px` 避让底栏；支持指针拖拽并在视口安全边距内钳制位置。

### 3.3 任务—专注—真实学习核验闭环
1. **计划页一键专注跳转**：`StudyPlanView.vue` 待办任务行新增「专注开始」按钮，按任务 `minutes`（`<= 15` 选 `sprint15`，否则 `focus25`）自动绑定任务、启动计时并路由跳转至 `task.path`。
2. **跨页诚实核验完成**：在悬浮框或计划页点击「核验并标记完成」时，调用 `learningApi.updateStudyPlanTask(taskId, 'COMPLETE')`，成功后同步今日计划并派发 `learning:changed`；若后端返回 `409`（尚未完成对应阅读/正确答题/复习），在组件内就地提示后端校验说明并提供「前往该任务页 →」快捷跳转，**绝不因倒计时结束而跳过真实学习验收**。
3. **番茄循环衔接**：专注/短冲归零后提供「核验并标记完成」与「休息 5 分钟」一键切换；5 分钟休息归零后自动预选下一条待办任务并提供「开始下一轮专注」。

## 4. 约束与验收红线
- 0 新增后端接口与 0 Flyway 迁移（严格维持 V24）。
- Vue `<style>` 严格 `0` 个 `#hex`、`0` 个 `!important`、`0` 个 `transition: all`，字号仅使用离散规范刻度（`12/13/14/15/16/18/20/24/28px`），位移过渡包裹在 `@media (prefers-reduced-motion: no-preference)`，`scan-vue-classes.mjs --check` `0` 缺失类名。
- 恪守学术合规口径，无禁用术语。
