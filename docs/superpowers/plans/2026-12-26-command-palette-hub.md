# 全局 Ctrl+K 快捷指挥台全能力打通 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将全局 `Ctrl+K`（`CommandPalette.vue`）升级为覆盖学生端与教师/管理端的全景内容直达与免跳页快捷动作指挥中心，并打通跨页深链承接与跨账号缓存隔离。

**Architecture:** 100% 复用既有前端 `learningApi` 接口、`domain/navigation.ts` 导航真相源与 `useFocusTimer` 全局专注计时器，零后端改动与零数据库迁移。先在 4 个目标视图补齐轻量路由 `query` 深链承接（`sessionId`、`knowledgePointId`、`weakEdges`、`questionId`），再升级 `CommandPalette.vue` 的双角色懒加载索引、分类胶囊与免跳页即时动作。

**Tech Stack:** Vue 3 (`<script setup>` + TypeScript), Vue Router 4, Vitest + `@vue/test-utils`, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-26-command-palette-hub-design.md`

## Global Constraints

- 零新增后端接口、零新增 Flyway 迁移（`backend/learning-service/src/main/resources/db/migration` 严格保持 `24` 个 `.sql` 脚本）。
- `.vue <style>` 严格 `0` 个 `#hex`、`0` 个 `!important`、`0` 个 `transition: all`；字号严格落在离散像素阶梯（`12px, 13px, 14px, 15px, 16px`）。
- 兼容既有单测部分 Mock（所有新增 `learningApi.*` 调用前均用 `typeof learningApi.xxx === 'function'` 守卫）。
- 监听 `window` 的 `session:changed` 与 `props.role` 变化，立即递增请求序号并清空全部动态缓存索引，杜绝跨账号数据残留。

## Review Focus

1. 旧单测仅在 `learningApi` 上 Mock 了 `knowledgePoints / notes / sessions` 时，`CommandPalette` 打开不得因未定义 `courses / wrongBook / adminUnresolvedQuestions` 抛 `TypeError`。
2. 用户在请求返回前触发 `session:changed`（登出/切号）时，迟到的旧账号 Promise 结果必须被序号丢弃，不得写入新账号列表。
3. 在 `CommandPalette` 执行“开启 25 分钟番茄专注”免跳页动作时，即使当前已在跑“15 分钟短冲”或处于暂停态，也必须精确切换到目标预设并处于 `running === true` 态，同时自动关闭弹窗。
4. 点击“随机抽 5 道薄弱题快练”时，若新账号 `adaptivePractice` 返回空数组或网络异常，必须平滑回退导航至 `/adaptive-practice` 而非卡死或报错。
5. `MicroLessonView` 收到 `?courseId=2&knowledgePointId=4`（无 `sectionId`）时，必须在加载完该课程章节后精确选中 `knowledgePointId === 4` 的小节请求微课，而非回退第 1 节。

---

### Task 1: 目标视图深链路由参数承接（`TutorView` / `MicroLessonView` / `GraphView` / `AdminUnresolvedQuestionsView`）

**Files:**
- Modify: `frontend/src/views/MicroLessonView.vue`
- Modify: `frontend/src/views/MicroLessonView.test.ts`
- Modify: `frontend/src/views/GraphView.vue`
- Modify: `frontend/src/views/GraphView.test.ts`
- Modify: `frontend/src/views/TutorView.vue`
- Modify: `frontend/src/views/AdminUnresolvedQuestionsView.vue`

**Interfaces:**
- Produces route query contracts consumed by Task 2:
  - `/micro-lessons?courseId=<number>&knowledgePointId=<number>` -> selects matching section's micro-lesson;
  - `/knowledge?weakEdges=1` (optional `entity=<string>`) -> auto-enables `weakModeOpen` and loads weak edges;
  - `/tutor?sessionId=<number>` -> auto-selects matching tutor session via `selectSessionById(id)`;
  - `/admin/content?tab=unresolved&questionId=<number>` -> pre-selects `selectedId = Number(questionId)` in `AdminUnresolvedQuestionsView`.

- [ ] **Step 1: Write failing tests in `MicroLessonView.test.ts` and `GraphView.test.ts` for `?knowledgePointId` and `?weakEdges=1` deep-link resolution**
- [ ] **Step 2: Run targeted Vitest to verify RED failure**
  Run: `npx vitest run src/views/MicroLessonView.test.ts src/views/GraphView.test.ts --maxWorkers=1`
  Expected: FAIL on deep-link assertions.
- [ ] **Step 3: Implement deep-link query handling in `MicroLessonView.vue`, `GraphView.vue`, `TutorView.vue`, and `AdminUnresolvedQuestionsView.vue`**
- [ ] **Step 4: Re-run targeted Vitest suites to verify GREEN**
  Run: `npx vitest run src/views/MicroLessonView.test.ts src/views/GraphView.test.ts src/views/TutorView.test.ts src/views/AdminUnresolvedQuestionsView.test.ts --maxWorkers=2`
  Expected: PASS (`0` failures).

---

### Task 2: `CommandPalette.vue` 双角色全景索引、分类筛选、免跳页动作与跨账号清零

**Files:**
- Modify: `frontend/src/components/CommandPalette.vue`
- Modify: `frontend/src/components/CommandPalette.test.ts`

**Interfaces:**
- Consumes:
  - `STUDENT_SECTIONS` & `ADMIN_SECTIONS` from `frontend/src/domain/navigation.ts`
  - `useFocusTimer()` from `frontend/src/composables/useFocusTimer.ts`
  - `readLastLearningContext()`, `courseHref()` from `frontend/src/domain/learningContext.ts`
  - Guarded `learningApi.courses`, `knowledgePoints`, `notes`, `sessions`, `wrongBook`, `adaptivePractice`, `adminUnresolvedQuestions`, `adminCoverageAudit`
  - Deep-link routes from Task 1.
- Produces:
  - Category filter pills (`data-testid="palette-cat-<key>"`)
  - Student items: courses (`course:<id>`), knowledge points (`kp:<id>`), micro-lessons (`micro:<id>`), open wrong questions (`wrong:<id>`), notes (`note:<id>`), sessions (`session:<id>` -> `/tutor?sessionId=<id>`), plus in-place focus timer actions (`action:focus-25`, `action:focus-15`, `action:focus-pause`, `action:focus-reset`), `action:resume-reading`, `action:quick-practice-5`, `action:weak-graph-edges`
  - Admin items: all 13 `ADMIN_SECTIONS` workbench tabs (`route:<path>:<tab>`), courses (`admin-course:<id>`), pending unresolved tickets (`ticket:<id>` -> `/admin/content?tab=unresolved&questionId=<id>`), and coverage audit gaps (`coverage:<kpId>` -> `/admin/content?tab=coverage`)
  - `session:changed` listener purging all cached student & admin arrays and invalidating in-flight requests.

- [ ] **Step 1: Expand `CommandPalette.test.ts` with RED tests covering student courses/micro-lessons/wrong-book/sessionId deep links, in-place focus timer toggle & quick-5 adaptive practice fallback, admin 13 tabs + unresolved ticket deep link, category pills, and `session:changed` cache purge**
- [ ] **Step 2: Run `CommandPalette.test.ts` to verify RED failure**
  Run: `npx vitest run src/components/CommandPalette.test.ts --maxWorkers=1`
  Expected: FAIL on newly added assertions.
- [ ] **Step 3: Implement the upgraded `CommandPalette.vue` adhering strictly to token-only CSS (`0 #hex`, `0 !important`, `0 transition: all`)**
- [ ] **Step 4: Re-run `CommandPalette.test.ts` to verify GREEN**
  Run: `npx vitest run src/components/CommandPalette.test.ts --maxWorkers=1`
  Expected: PASS (`0` failures).

---

### Task 3: 全栈回归门禁与本地双视口真机核验

**Files:**
- Verify: `frontend/` & `backend/`

- [ ] **Step 1: Run Vue class scanner, CSS red-line checks, full Vitest suite, and production build**
  Run: `node scripts/scan-vue-classes.mjs --check`, `git grep -n "!important" src/`, `npx vitest run --maxWorkers=2`, `npm run build`
  Expected: `0 missing classes`, `0 !important`, all Vitest files pass, `npm run build` succeeds with `0` chunk warnings.
- [ ] **Step 2: Verify Playwright dual-viewport (`1440×900` & `1280×800`) live `Ctrl+K` interaction for both Student and Admin roles + `git diff --check`**
  Expected: `0` horizontal overflow, live focus timer floating widget triggered directly from `Ctrl+K`, clean working tree diff (`git diff --check` exit `0`).
