# 练习阅读体验去割裂化与图谱薄弱知识边靶向修补 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 分两阶段完成 `/practice` 课程筛选/折叠答题卡/刷新续答、`/courses` 划词页内查图谱与节末 3 题微自测（阶段一），以及 `/knowledge` 个人薄弱知识边虚线高亮与双步服务端实证修补点亮闭环（阶段二）。

**Architecture:** 严格维持 24 个 Flyway 迁移脚本不变。后端在 `learning-service` 向后兼容扩展 `GET /api/quizzes?courseId=...` 并新增 `GET /api/knowledge/weak-edges`（聚合未掌握错题、14 天半衰期低保持度知识点与真实 Space 3 三元组）。前端新增独立高内聚子组件 `CourseSelectionGraphPopover.vue`、`CourseInlineQuizCard.vue` 与 `WeakEdgeRepairPanel.vue`，复用 `vizPalette.ts` 语义色板与真实判分接口完成无假状态闭环。

**Tech Stack:** JDK 21, Spring Boot 3, MyBatis-Plus, Vue 3 (`<script setup>`), TypeScript, AntV G6, Vitest, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-12-26-practice-reading-and-weak-graph-edges-design.md`

## Global Constraints

- 严格保持 `db/migration` 下 `.sql` 迁移脚本数为 `24`（0 新增表/列）。
- `GET /api/quizzes` 与 `GET /api/knowledge/weak-edges` 返回的题目对象严禁包含 `answer` / `answerJson`；图谱离线时诚实透出 `503`，零伪造三元组。
- `.vue <style>` 严格 `0` 个 `#hex`、`0` 个 `!important`、`0` 个 `transition: all`；字号仅取离散合法像素阶梯。
- `PracticeView` 本地会话续存必须按登录用户分桶并在 `session:changed` 时清空；`CourseView` 节末自测必须懒加载并在切小节时立即清零旧小节状态。

## Review Focus

1. **既有单测向后兼容**：`PracticeView.test.ts`（仅 mock `learningApi` 部分方法）、`CourseView.test.ts`（严格校验首屏 `http.get` 路径白名单）与 `GraphView.test.ts` 必须 100% 保持绿灯。
2. **跨账号与刷新隔离**：用户 A 在 `/practice` 留下的草稿与已判分状态在 F5 刷新后可恢复，但登出或切换用户 B 后绝不可见。
3. **跨小节零串台**：在 `/courses` 展开小节 101 的节末微自测后切换到小节 102，旧自测题目与作答结果必须立即清空重置。
4. **图谱薄弱边诚实降级**：当 Python Bridge 返回 0 三元组或离线 `503` 时，`GET /api/knowledge/weak-edges` 与 `WeakEdgeRepairPanel` 诚实展示服务不可用或无待修补边，绝不编造假边。
5. **双步修补真实持久化**：只有 Step 1 符号完形正确且 Step 2 服务端判分返回 `correct: true` 时，画布虚线边才闭合点亮为实线边并广播 `learning:changed`。

---

### Task 1: `/practice` 后端 `courseId` 过滤扩展与前端筛选、折叠答题卡、刷新续答

**Files:**
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/QuizController.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/QuizService.java`
- Test: `backend/learning-service/src/test/java/edu/wfust/learning/platform/quiz/QuizServiceValidationTest.java`
- Modify: `frontend/src/api/practice.ts`
- Modify: `frontend/src/domain/practiceSession.ts`
- Test: `frontend/src/domain/practiceSession.test.ts`
- Modify: `frontend/src/views/PracticeView.vue`
- Test: `frontend/src/views/PracticeView.test.ts`

- [ ] **Step 1: Write failing backend & frontend tests** for `courseId` filtering, `courseId/knowledgePointId` projection (still 0 `answer` leak), course/type/status filtering, `>24` slot window folding, and `sessionStorage` restore + `session:changed` purge.
- [ ] **Step 2: Run tests to verify RED**.
- [ ] **Step 3: Implement backend `QuizController`/`QuizService` + frontend `PracticeView` enhancements**.
- [ ] **Step 4: Run backend & frontend tests to verify GREEN**.

### Task 2: `/courses` 划词即查图谱证据浮层与节末 3 题微自测快答卡

**Files:**
- Create: `frontend/src/components/CourseSelectionGraphPopover.vue`
- Create: `frontend/src/components/CourseInlineQuizCard.vue`
- Modify: `frontend/src/views/CourseView.vue`
- Test: `frontend/src/views/CourseView.test.ts`

- [ ] **Step 1: Write failing tests in `CourseView.test.ts`** for clicking `selection-to-graph` (fetches `/knowledge/graph` in-place without changing route) and expanding `course-inline-quiz-toggle` (lazily fetches `/quizzes?knowledgePointId=...`, submits answer via `/quizzes/{id}/submit`, and resets on section switch).
- [ ] **Step 2: Run `CourseView.test.ts` to verify RED**.
- [ ] **Step 3: Implement `CourseSelectionGraphPopover.vue`, `CourseInlineQuizCard.vue`, and wire into `CourseView.vue`**.
- [ ] **Step 4: Run `CourseView.test.ts` to verify GREEN**.

### Task 3: 后端个人薄弱知识边聚合服务 (`GET /api/knowledge/weak-edges`)

**Files:**
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/knowledge/WeakKnowledgeEdgeService.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/knowledge/KnowledgeController.java`
- Create: `backend/learning-service/src/test/java/edu/wfust/learning/platform/knowledge/WeakKnowledgeEdgeServiceTest.java`

- [ ] **Step 1: Write failing unit tests (`WeakKnowledgeEdgeServiceTest`)** covering wrong-question triples, `<60%` 14-day retention triples, sibling variant verification question selection without answer leakage, and honest Bridge `503` propagation.
- [ ] **Step 2: Run Maven test to verify RED**.
- [ ] **Step 3: Implement `WeakKnowledgeEdgeService` and wire `GET /api/knowledge/weak-edges` in `KnowledgeController`**.
- [ ] **Step 4: Run Maven test to verify GREEN**.

### Task 4: 前端图谱虚线知识边高亮与双步修补点亮 (`WeakEdgeRepairPanel.vue` + `GraphView.vue`)

**Files:**
- Modify: `frontend/src/api/types.ts`
- Modify: `frontend/src/api/knowledge.ts`
- Modify: `frontend/src/domain/vizPalette.ts`
- Create: `frontend/src/components/WeakEdgeRepairPanel.vue`
- Modify: `frontend/src/views/GraphView.vue`
- Test: `frontend/src/views/GraphView.test.ts`

- [ ] **Step 1: Write failing tests in `GraphView.test.ts`** verifying weak-edge toggle fetches `weakKnowledgeEdges`, passes dashed stroke style (`lineDash`) to G6 edges, and completing Step 1 cloze + Step 2 server verification marks the edge repaired and emits `learning:changed`.
- [ ] **Step 2: Run `GraphView.test.ts` to verify RED**.
- [ ] **Step 3: Implement `WeakEdgeRepairPanel.vue`, `vizPalette.ts` tokens, and `GraphView.vue` integration**.
- [ ] **Step 4: Run `GraphView.test.ts` to verify GREEN**.

### Task 5: 全栈门禁回归与本机真机热重启联调核验

- [ ] **Step 1: Run full 4-module Maven tests (JDK 21), full Vitest suite, `scan-vue-classes.mjs --check`, `npm run build`, and `git diff --check`**.
- [ ] **Step 2: Repackage & restart local `learning-service` (`8081`) and run live HTTP + Playwright dual-viewport (`1440×900` & `1280×800`) verification across `/practice`, `/courses`, and `/knowledge`**.
