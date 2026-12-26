# 全局 Ctrl+K 快捷指挥台全能力打通设计规范

**日期**：2026-12-26  
**范围**：方向三（`CommandPalette.vue` 学生端与教师/管理端全景内容直达、免跳页即时动作、深链路由参数承接与跨账号缓存隔离），零新增后端接口、零新增 Flyway 迁移（严格维持 24 个脚本 / V24）。

## 1. 背景与目标

当前顶栏与快捷键 `Ctrl+K` / `Cmd+K` 唤起的全局指挥台（`CommandPalette.vue`）存在以下体验断层：
1. **学生端索引不全与深链丢失**：仅加载静态路由、知识点、笔记和会话标题；缺少 **9 门课程直达、36 篇证据微课直达、个人待消错错题直达**；点击历史助教会话仅跳往裸 `/tutor`，未携带 `sessionId` 自动定位目标对话。
2. **缺少免跳页即时动作**：学生无法在阅读或做题途中按 `Ctrl+K` 直接启停全局番茄专注计时器（`useFocusTimer`）、一键回到上次阅读位置、抽取 5 道薄弱题快练或直达知识图谱薄弱边诊断。
3. **教师/管理端仅硬编码 4 条一级入口**：未接入 `domain/navigation.ts` 中 `ADMIN_SECTIONS` 的全部 **13 个二级工作台页签**（如覆盖体检、学生答疑、PPT 智能建课、智能体观测台等），也无法直接按关键词检索课程或待回复学生答疑工单。
4. **跨账号内存索引残留**：登出或切换账号触发 `session:changed` 时，`CommandPalette.vue` 未清空已缓存的学生/管理员动态索引。

## 2. 架构约束与非目标

- **零后端侵入**：100% 复用既有前端 `learningApi` 方法（`courses`、`knowledgePoints`、`notes`、`sessions`、`wrongBook`、`adaptivePractice`、`adminUnresolvedQuestions`、`adminCoverageAudit`）与 `useFocusTimer` 单例状态，不新增后端接口与数据库迁移。
- **按需懒加载与容错**：仅在用户首次打开 `CommandPalette`（`open === true`）且对应角色索引尚未加载时并发拉取，`Promise.allSettled` 保证任一子接口离线不影响其余命令检索。
- **跨账号绝对清零**：监听 `window` 的 `session:changed`（以及 `props.role` 变更），立即作废在途请求序号并清空学生端与管理端缓存数组及 `loaded*` 标记。
- **前端样式契约**：`.vue <style>` 严格 `0` 个 `#hex`、`0` 个 `!important`、`0` 个 `transition: all`；字号严格使用离散像素阶梯（`12px, 13px, 14px, 15px, 16px`）。

## 3. 详细方案设计

### 3.1 目标页深链参数承接（4 处轻量补齐）
1. **`TutorView.vue`（`?sessionId=<id>`）**：会话列表加载完成后及 `route.query.sessionId` 变化时，若参数为正整数且存在于 `sessions` 列表中，自动调用 `selectSessionById(id)` 打开该历史会话。
2. **`MicroLessonView.vue`（`?courseId=<cid>&knowledgePointId=<kpId>`）**：在 `loadSections()` 中，当路由未显式传 `sectionId` 但传了正整数 `knowledgePointId` 时，优先匹配 `s.knowledgePointId === queryKpId` 的小节，实现从知识点一键直达对应已发布证据微课。
3. **`GraphView.vue`（`?weakEdges=1`）**：当路由携带 `weakEdges=1` 进入图谱浏览模式时，在首轮实体图谱加载后自动开启 `weakModeOpen` 并拉取个人薄弱知识边虚线高亮。
4. **`AdminUnresolvedQuestionsView.vue`（`?tab=unresolved&questionId=<id>`）**：读取并监听 `route.query.questionId`，若列表包含匹配 `id` 的答疑工单则自动选中该条并同步回复草稿。

### 3.2 学生端 `Ctrl+K` 能力矩阵
- **即时动作（`group: '快捷操作'`）**：
  1. **番茄专注控制（免跳页）**：联动 `useFocusTimer()`：
     - 若当前正在运行计时：提供 `暂停当前番茄专注（剩余 MM:SS）`（调用 `toggleRun()` 并关闭面板）；
     - 若未运行：提供 `开启 25 分钟番茄专注`（调用 `selectPreset('focus25')` + 若未运行则 `toggleRun()`，唤起全站悬浮计时窗）与 `开启 15 分钟短冲专注`（`sprint15`）；
     - 若存在活跃计时会话：提供 `重置并关闭番茄专注计时`（`resetTimer()`）。
  2. **继续上次阅读**：当 `readLastLearningContext()` 存在记录时，置顶展示 `继续上次学习：回到上次阅读小节`（跳转 `courseHref(ctx)`）。
  3. **随机抽 5 道薄弱题快练**：调用 `learningApi.adaptivePractice({ limit: 5 })`，若返回题单则跳往 `/practice?questionIds=id1,id2,...`，若为空或失败则回退跳往 `/adaptive-practice`。
  4. **开启知识图谱薄弱边诊断**：跳往 `/knowledge?weakEdges=1`（若存在最近学习实体则附带 `entity`）。
  5. **保留既有动作**：深浅色主题切换、开启费曼试讲自检（`/tutor?activity=feynman`）、打开学生端使用文档（`/guide`）。
- **全景内容索引（打开时按需并发懒加载）**：
  - **课程直达**（`learningApi.courses()`）：匹配课程名、代码、学期，回车跳 `/courses?courseId=<id>`；
  - **知识点阅读直达**（`learningApi.knowledgePoints()`）：回车跳 `/courses?courseId=<cid>&knowledgePointId=<id>`；
  - **证据微课直达**（同源派生自 `knowledgePoints`）：每个知识点生成微课检索项（关键词含 `微课`、课程名、知识点名与图谱实体），回车跳 `/micro-lessons?courseId=<cid>&knowledgePointId=<id>`；
  - **待攻克错题直达**（`learningApi.wrongBook()`）：展示题干摘要、所属知识点与累计错误次数，回车跳 `/practice?wrongItemId=<wrong.id>`；
  - **学习笔记**（`learningApi.notes()`）：回车跳 `/notes`；
  - **历史助教对话**（`learningApi.sessions()`）：回车跳 `/tutor?sessionId=<s.id>`。

### 3.3 教师/管理端 `Ctrl+K` 能力矩阵
- **全量二级工作台导航**：直接从 `domain/navigation.ts` 的 `ADMIN_SECTIONS` 构建全部 **13 个管理工作台入口**（含 `query.tab` 参数，如 `/admin/content?tab=coverage`、`/admin/content?tab=unresolved`、`/admin/content?tab=ppt-pipeline`、`/admin/experiments?tab=agent-observability` 等）。
- **管理端动态索引（打开时按需并发懒加载）**：
  1. **课程内容维护直达**（`learningApi.courses()`）：跳往 `/admin/content?tab=course&courseId=<id>`；
  2. **待回复学生答疑工单**（`learningApi.adminUnresolvedQuestions({ status: 'PENDING' })`）：展示学生姓名/账号、课程知识点与提问摘要，回车跳往 `/admin/content?tab=unresolved&questionId=<ticket.id>`；
  3. **覆盖体检异常知识点直达**（`learningApi.adminCoverageAudit()`）：对存在缺项（`!fullyCovered`）或全部知识点生成覆盖体检检索项，回车跳往 `/admin/content?tab=coverage`。

### 3.4 分类筛选胶囊与键盘无障碍体验
- 在搜索框下方增加轻量分类筛选条（学生端：`全部 / 快捷与页面 / 课程与微课 / 错题与笔记 / 助教会话`；管理端：`全部 / 工作台页签 / 待回工单 / 课程与体检`），支持鼠标点击切换或保持 `全部` 全局混排检索，键盘 `↑ / ↓ / Enter / Esc` 焦点始终留在搜索输入框无断触。
