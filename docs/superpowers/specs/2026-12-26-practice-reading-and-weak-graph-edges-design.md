# 练习阅读体验去割裂化与图谱薄弱知识边靶向修补设计规范

**日期**：2026-12-26  
**范围**：阶段一（`/practice` 筛选折叠续答 + `/courses` 划词查图谱与节末微自测）与阶段二（`/knowledge` 个人薄弱知识边虚线高亮与双步修补点亮），严格维持 0 新增 Flyway 迁移（V24）。

## 1. 背景与目标

1. **阶段一（练习与阅读体验去割裂化）**：
   - 9 门启用课程题库扩充至 `108` 题后，`/practice` 默认混排 9 门学科全部题目且无课程/题型/状态筛选，超过 24 题时答题卡占屏偏高，刷新页面会丢失作答草稿与已判分状态；
   - `/courses` 划词工具条点击后直接跨页跳转打断阅读滚动位置，且读完一节后缺少页内即时自测闭环。
2. **阶段二（图谱 × 错因联动：个人薄弱知识边靶向修补）**：
   - 知识图谱画布与学生个人真实错题/记忆衰减数据尚未在“知识边（三元组）”粒度直接联动。通过将学生未消错错题与低保持度（`< 60%`）知识点关联的真实 `Space 3` 三元组渲染为虚线待修补边，结合“符号三元组完形校准 + 绑定真题服务端判分”双步验证，实现无需新建数据库表的真实修补点亮闭环。

## 2. 架构红线与约束

- **零新增数据库迁移**：严格维持 `db/migration` 24 个脚本（V24），直接复用 `wrong_question`、`wrong_question_analysis`、`quiz_question`、`quiz_option_diagnosis` 与 `knowledge_mastery`。
- **考前保密与诚实图谱**：题目查询接口严禁提前暴露 `answer_json` 或 `explanation`；图谱服务不可用时诚实透出 `503` 或未命中空态，严禁伪造任何三元组。
- **跨账号会话隔离**：`PracticeView` 的 `sessionStorage` 作答续存按 `userId` 分桶并在 `session:changed` 事件时立刻清理，杜绝跨账号残留。
- **前端样式契约**：`.vue <style>` 严格 `0` 个 `#hex`、`0` 个 `!important`、`0` 个 `transition: all`；G6 画布颜色统一由 `vizPalette.ts` 提供；`<SectionHeading>` 在 `src/views/` 中保持 `0` 个顶层 `eyebrow`。

## 3. 阶段一详细设计

### 3.1 后端 `GET /api/quizzes` 向后兼容扩展
- `QuizController.questions` 增加可选 `@RequestParam(required = false) Long courseId`；
- `QuizService.questions(Long knowledgePointId, Long courseId)` 支持按 `course_id` 与 `knowledge_point_id` 组合过滤（保留单参数 `questions(Long)` 重载）；
- `QuizService.QuestionView` 扩展返回 `(Long id, Long courseId, Long knowledgePointId, String type, String stem, List<OptionView> options, String knowledgePoint, Integer difficulty)`（保留 6 参数兼容构造器）。

### 3.2 前端 `/practice` 筛选、折叠答题卡与刷新续答
- 非单题定向（`!targeted && !isBatch`）模式下展示 `.workspace-toolbar` 筛选栏：
  - **课程**（默认取路由 `courseId` 或 `readLastLearningContext()?.courseId`，支持切换“全部课程”）；
  - **知识点**（随当前课程题目集动态派生）；
  - **题型**（全部 / 单选 / 多选 / 判断）；
  - **状态**（全部 / 未作答 / 已答错 / 已标存疑）。
- 筛选后题量 `> 24` 时，答题卡默认窗口化展示当前题附近 `24` 个题号，提供「展开全部 N 题 / 收起答题卡」切换按钮。
- 使用 `sessionStorage['slp:practice-session:v1:' + userId]` 持久化当前标签页内的 `draftsById`、`outcomesById` 与 `flaggedIds`，提供「清空本轮记录」按钮并监听 `session:changed` 自动清零。

### 3.3 前端 `/courses` 划词查图谱浮层与节末 3 题微自测
- **划词即查图谱证据**（`CourseSelectionGraphPopover.vue`）：在划词工具条新增「查图谱证据」按钮，点击后通过 `api.get('/knowledge/graph', { params: { entity } })` 在页内固定浮层展示命中的真实 Space 3 三元组与课件溯源，支持一键跳转完整图谱，不丢失当前阅读滚动位置。
- **节末内嵌微自测**（`CourseInlineQuizCard.vue`）：在每节正文末尾、页脚上方挂载按需展开的「本节即时自测」卡片；点击展开时懒加载 `api.get('/quizzes', { params: { knowledgePointId } })` 前 3 题，调用 `api.post('/quizzes/{id}/submit')` 真实判分，切换小节自动重置状态防串台。

## 4. 阶段二详细设计

### 4.1 后端个人薄弱知识边聚合接口
- 新增 `WeakKnowledgeEdgeService` 与 `KnowledgeController` 端点 `GET /api/knowledge/weak-edges`（`ROLE_STUDENT`，可选参数 `courseId`、`entity`）：
  1. 采集当前学生的两类真实薄弱信号：
     - `WRONG_QUESTION`：未掌握错题（`wrong_question.status <> 'MASTERED'`），优先提取 `wrong_question_analysis.related_triples_json` 与错因摘要；
     - `LOW_RETENTION`：按 14 天记忆半衰期计算当前有效保持度 `< 60%`（含 `0%` 未练）的知识点。
  2. 对目标实体/知识点调用 `PythonGraphClient.retrieve(..., 24)`（复用 `RedisKeys.graphEntity` 缓存；Bridge 离线时诚实抛 `503`），筛选真实存在于图谱响应中的三元组边（最多返回 `6` 条高价值待修补边）。
  3. 为每条薄弱边绑定：
     - 符号完形题数据（`clozeKind`、4 个基于同子图真实关系/实体的候选干扰项 `clozeOptions`）；
     - 服务端实证校验题（`remediationMode = WRONG_REMEDIATION | MASTERY_BOOST`、`sourceQuestionId`、不含标准答案的 `verificationQuestion`）。

### 4.2 前端图谱虚线高亮与双步靶向修补点亮
- `vizPalette.ts` 的 `graph2d(isDark)` 新增 `edgeWeakStroke` 与 `edgeRepairedStroke` 语义色；
- `GraphView.vue` 工具栏新增「薄弱知识边诊断」开关：
  - 开启后拉取 `learningApi.weakKnowledgeEdges({ courseId, entity: selectedNode })`，将匹配的边在 G6 画布上以 `lineDash: [6, 5]` 虚线高亮（必要时并入当前子图边集）；
  - 点击 G6 虚线边或右侧 `WeakEdgeRepairPanel.vue` 列表项，依次完成 **Step 1 关系完形校准** 与 **Step 2 关联真题服务端提交**（`WRONG_REMEDIATION` 调 `/quiz/wrong-questions/{sourceId}/verify-attempt`，`MASTERY_BOOST` 调 `/quizzes/{id}/submit`）；
  - 服务端判分正确后，该边即时转为实线点亮态并触发 `learning:changed` 同步掌握度卡片。
