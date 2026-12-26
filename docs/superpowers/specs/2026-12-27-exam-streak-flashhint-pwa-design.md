# 限时模拟考场、学习节奏与周报导出、闪卡骨架提示及轻量 PWA 设计规范

**日期**：2026-12-27  
**范围**：一次性分四阶段落地用户批准的 4 项功能（#1 课程限时模拟考场模式、#2 Streak 连续学习天数 + 报告打印 PDF + 教师端匿名周报导出、#3 概念闪卡渐进三元组骨架提示 + 笔记图谱/闪卡联动、#4 轻量 PWA 桌面应用安装 + 快捷键手册全景同步）。零新增后端接口、零新增 Flyway 迁移（严格维持 24 个脚本 / V24）。

## 1. 全局红线与约束

- **零后端与零数据库变更**：100% 复用既有 API（`courses`, `quizzes`, `quizzes/{id}/submit`, `knowledge/graph`, `reports/learning`, `admin/teaching-dashboard`），不新增后端表或 Flyway 脚本。
- **考前保密与零剧透**：模拟考场作答期间严禁展示正确答案或解析，严禁预先向前端暴露 `answer`；闪卡骨架提示仅在用户主动点击时从真实 Space 3 拉取三元组并遮蔽谓词/客体，切卡立即清空防剧透。
- **学术诚实与隐私红线**：Streak 严格由服务端 `dailyActivity` 计算，新账号诚实 `0` 天；教师匿名教学周报严禁包含任何学生姓名/ID/私人笔记/评价原文，CSV 导出强制防御公式注入（`=`, `+`, `-`, `@`, `\t`, `\r` 前置 `'`）；PWA **严禁注册缓存动态 API 的 Service Worker**，杜绝跨账号缓存泄露。
- **样式契约**：`.vue <style>` 严格 `0 #hex`、`0 !important`、`0 transition: all`、`0 missing classes`、`0 chunk warning`，遵循离散 `px` 字号阶梯。

## 2. 四项功能技术设计

### 2.1 #1 课程限时模拟自测 / 考场模式
- **纯逻辑模块 `frontend/src/domain/mockExam.ts`**：
  - `pickExamQuestions(questions, count)`：按 `id` 稳定均匀抽取最多 `count` 题（不足时如实返回全量）；
  - `formatCountdown(seconds)`：`MM:SS` 零补位；
  - `summarizeMockExamResults(questions, outcomes)`：计算总题数、已答、正确数、百分制得分、正确率、分知识点掌握明细及错题清单；
  - `sessionStorage` 暂存（按 `userId` 分键 `slp:mock-exam:v1:<userId>`，监听 `session:changed` 清零）。
- **独立组件 `frontend/src/components/PracticeMockExamPanel.vue`**：
  - **配置态**：选课程（默认最近学习课程）、选试卷题量（`6 / 12` 题）、选限时（`10 / 20` 分钟）；
  - **答题态**：实时倒计时（`<= 60s` 警示色）、到点自动交卷、答题卡快速跳转、存疑标记、隐藏即时正误反馈；
  - **交卷判分与成绩单**：交卷时顺序/小批调用 `learningApi.submitAnswer(q.id, answer)` 真实判分（显示实时进度，未作答题诚实计 `0` 分不伪造提交），展示总分、正确率、分知识点正确率条、错题复盘列表及一键「去图谱薄弱边修补 / 错题本复盘」。
- **入口**：在 `PracticeView.vue` 非定向（`!targeted && !isBatch`）模式下新增轻量双态切换 `逐题精练 / 限时模拟考场`（支持 `?mode=exam`）。

### 2.2 #2 连续学习天数（Streak）、报告打印 PDF 与教师匿名教学周报
- **纯工具模块 `frontend/src/domain/studyStreak.ts`**：
  - `computeStudyStreak(dailyActivity, nowDate?, weeklyGoalDays = 5)`：按 `Asia/Shanghai` 日期计算当前连续学习天数（今天有记录从今天起算，今天暂未开始则兼容昨天连续未中断）、区间内最长连续天数、近 7 天活跃天数与目标达成率；
  - `buildTeachingReportCsv(dashboard)` 与 `buildTeachingReportMarkdown(dashboard)`：导出纯匿名聚合教学周报（含概览、每日趋势、薄弱知识点、高频共性错因、认知诊断画像分布与教学建议）。
- **视图接入**：
  - `DashboardView.vue`：在「每日答题记录」底栏展示 `连续学习 N 天` 轻量徽章（`0` 天诚实展示）；
  - `LearningReportView.vue`：新增「学习节奏与连续打卡」紧凑卡片；在 `analytics` 视图顶部新增「打印 / 另存 PDF」按钮（调用 `window.print()`，配合 `@media print` 解除分页限高与隐藏 `.no-print` 工具条）；
  - `TeachingDashboardView.vue`：顶栏新增「导出周报 CSV」与「导出周报 MD」按钮，使用安全公式转义与 Blob 下载。

### 2.3 #3 概念闪卡「渐进三元组骨架提示」+ 笔记图谱/闪卡联动
- **`FlashcardsView.vue`**：
  - 在闪卡正面增加按需按钮 `data-testid="flashcard-kg-hint-toggle"`（「查看图谱关系线索」），首次点击懒加载 `learningApi.graph(card.graphEntity || card.name)`；
  - 选取最多 3 条真实 Space 3 三元组，默认遮蔽谓词渲染为 `subject — [ ? ] → object`，每条支持点击单独揭晓完整关系；离线或无三元组诚实提示，严禁伪造；切卡或翻面立即重置状态。
- **`NotesAndBookmarksView.vue`**：
  - 在 `deck` 与 `list` 两种视图中，为关联 `knowledgePointId` 的笔记补充「去闪卡复习」与「图谱薄弱边」快捷直达，完善「笔记 ↔ 闪卡 ↔ 练习 ↔ 图谱」闭环。

### 2.4 #4 轻量 PWA 桌面应用安装 + 快捷键手册全景完善
- **PWA 清单与矢量图标**：新增 `frontend/public/icon.svg`、`frontend/public/manifest.webmanifest`（`standalone` 独立窗口，`theme_color: "#0f665e"`），在 `frontend/index.html` 引入；**不注册任何 Service Worker**。
- **安装提示入口**：在 `App.vue` 监听 `beforeinstallprompt` / `appinstalled`，当浏览器支持安装时于用户菜单展示「安装为桌面应用」入口。
- **快捷键速查同步**：更新 `frontend/src/domain/shortcuts.ts`，完整覆盖 `Ctrl+K` 指挥台动作、练习页 `1~4` 快选、闪卡提示与图谱/模拟考常用快捷键。
