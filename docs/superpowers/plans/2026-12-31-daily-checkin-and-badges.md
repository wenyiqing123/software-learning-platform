# 每日双轨签到与学习徽章 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 `software-learning-platform` 落地基于 Flyway `V25` 专表的每日双轨签到（手动 +5 分 / 真实学习自动点亮金星再 +10 分或直接 +15 分）、6 枚里程碑徽章、顶栏学生胶囊、月度日历弹窗、概览页 7 天打卡卡与学习报告页日历徽章墙。

**Architecture:** 后端在 `learning-service` 新增 `V25__user_checkin_and_badges.sql`（3 张专表，兼容 MySQL 8 与 H2 MySQL 模式）与独立的 `checkin` 领域包（`CheckinBadgeCatalog` / `CheckinDailyTipCatalog` / `CheckinMapper` / `CheckinService` / `CheckinController`），采用 Redis `db2` `slp:ver:checkin:{userId}` 版本化单键缓存（严格 `+get/+set/+del`），并在 4 个真实学习服务提交后经 `afterCommit` + 独立短事务触发金星升级；前端新增 `api/checkin.ts`、`useCheckinState.ts`、`CheckinBadgeGrid.vue`、`CheckinCalendarModal.vue`，接入 `App.vue`、`DashboardView.vue`、`LearningReportView.vue` 与 `CourseView.vue`。

**Tech Stack:** JDK 21, Spring Boot 4 / Security, MyBatis-Plus, Flyway, MySQL 8 / H2 MySQL 模式, Redis 6/7 ACL (`db2`), Vue 3, TypeScript, Vitest, Lucide Vue

**Spec:** [2026-12-31-daily-checkin-and-badges-design.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/2026-12-31-daily-checkin-and-badges-design.md)

## Global Constraints

- Flyway 迁移由 `V24`（24 个脚本）升级为 **`V25`**（**25** 个 `.sql` 脚本），双向兼容 MySQL 8 与 H2 MySQL 模式；
- **无补签卡、无补签接口、不做历史数据回填**（从零起算）；
- 双指标并存：保留现有 `dash-streak-pill` 与 `report-streak-strip`，新模块统一使用「连续签到」文案；
- 对照实验零干扰：`/experiment-run` 路由下完全隐藏顶栏签到胶囊与提示圆点，全站绝不自动弹出签到弹窗或 Toast；
- 严守 Redis ACL（仅 `+get / +set / +del`，`db2`，`~slp:*`），严禁 Bitmap；
- 严禁在主事务内嵌套 `REQUIRES_NEW`（适配 `hikari.maximum-pool-size: 8`）；
- 时区统一 `Asia/Shanghai`（复用 `LearningTimeConfiguration` 注入的 `Clock`）；
- 权限：全部 `/api/checkin/**` 仅限 `@PreAuthorize("hasRole('STUDENT')")`；
- 前端样式：仅用语义 CSS 变量、0 `!important`、Vue `<style>` 0 `#hex` / 0 `transition: all`、字号 `>= 12px`、`scan-vue-classes` `0 missing`；
- 学术合规：`SM-2` 零命中，签到积分与掌握度/实验评估严格物理隔离。

## Review Focus

1. **并发首次建档与并发双签/双升级**：两个请求同时点击 `POST /api/checkin/today` 或同时完成学习任务 → 只能写入 1 条当日日志，积分严格加一次（`+5` 或 `+10` 或 `+15`），不抛出 `500`。
2. **`CourseStudyService` 重复提交已读 / 取消再标已读**：对已读小节重发 `completed=true` 不触发金星；从 `false → true` 真实跃迁才触发 `READING`（Task 3 单测覆盖）。
3. **跨午夜与历史月翻页**：`Asia/Shanghai` 23:59 → 00:01 自然日切分正确；翻看上月（如 `2026-11`）时在今日签到后重查上月必须拿到最新的 `totalPoints` / `currentStreak` / `badges`（依赖 `slp:ver:checkin:{userId}` 版本化缓存，Task 2 单测覆盖）。
4. **主学习事务隔离**：签到钩子抛异常时，答题、阅读、错题复习与闪卡复习仍正常提交返回 `200`（Task 3 单测覆盖）。
5. **切换账号与 `/experiment-run` 隐藏**：学生 A 切到学生 B 或管理员时，`useCheckinState` 立即清空避免残留；处于 `/experiment-run` 时顶栏胶囊不可见且不发起 `/api/checkin/summary` 请求（Task 5 & 6 单测覆盖）。

---

### Task 1: Flyway V25 迁移脚本与 Redis 缓存键

**Files:**
- Create: `backend/learning-service/src/main/resources/db/migration/V25__user_checkin_and_badges.sql`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/cache/RedisKeys.java`
- Modify: `backend/ai-service/src/test/java/edu/wfust/learning/ai/ComplianceGuardTest.java:190-255`
- Test: `backend/learning-service/src/test/java/edu/wfust/learning/platform/checkin/UserCheckinMigrationTest.java`

**Interfaces:**
- Produces:
  - 数据库表 `user_checkin_profile`、`user_checkin_log`、`user_checkin_badge`（含 `uk_user_checkin_date`、`uk_user_checkin_badge` 与 `ON DELETE CASCADE` 外键）
  - `RedisKeys.userCheckinVersion(long userId)` → `"slp:ver:checkin:" + userId`
  - `RedisKeys.checkinSummary(long userId, String userCheckinVer, String yearMonth)` → `"slp:checkin:summary:" + userId + ":" + safeVer + ":" + yearMonth`

- [ ] **Step 1: 编写失败测试 `UserCheckinMigrationTest`**
  - 在 H2 MySQL 模式下加载 V1~V24 基线（或建最小 `sys_user` 表）并执行 `V25__user_checkin_and_badges.sql`；
  - 断言三张表创建成功、向同一 `(user_id, checkin_date)` 插入两条日志抛出唯一约束异常、向同一 `(user_id, badge_code)` 插入两条徽章抛出唯一约束异常、删除 `sys_user` 级联删除签到记录。
- [ ] **Step 2: 运行测试验证失败**
  - `mvn -f backend/pom.xml -pl learning-service -am test "-Dtest=UserCheckinMigrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"` → FAIL（V25 脚本不存在）。
- [ ] **Step 3: 编写 `V25__user_checkin_and_badges.sql`、更新 `RedisKeys.java` 与 `ComplianceGuardTest.java`**
  - DDL 与设计规范第 4 节完全一致；
  - `ComplianceGuardTest.java` 将 `runtimeGovernancePreservesRedisAclNoPinningCompareIsolationAndV24Migrations` 改为 `...AndV25Migrations` 并将 `assertThat(count).isEqualTo(24L)` 更新为 `25L`（其余全部断言不动）。
- [ ] **Step 4: 运行迁移与合规护栏测试**
  - `mvn -f backend/pom.xml -pl learning-service,ai-service -am test "-Dtest=UserCheckinMigrationTest,ComplianceGuardTest" "-Dsurefire.failIfNoSpecifiedTests=false"` → PASS。

---

### Task 2: Checkin 领域层（目录、Mapper、Service、Controller）与并发/缓存单测

**Files:**
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/checkin/CheckinModels.java`
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/checkin/CheckinBadgeCatalog.java`
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/checkin/CheckinDailyTipCatalog.java`
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/checkin/CheckinMapper.java`
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/checkin/CheckinService.java`
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/checkin/CheckinController.java`
- Test: `backend/learning-service/src/test/java/edu/wfust/learning/platform/checkin/CheckinServiceTest.java`
- Test: `backend/learning-service/src/test/java/edu/wfust/learning/platform/checkin/CheckinControllerTest.java`

**Interfaces:**
- Produces:
  - `CheckinService.getSummary(long userId, String monthOrNull): CheckinModels.CheckinSummaryResponse`
  - `CheckinService.checkInToday(long userId): CheckinModels.CheckinActionResponse`
  - `CheckinService.recordStudyQualificationAfterCommit(long userId, String reason): void`
  - `CheckinService.recordQuizAttemptQualificationAfterCommit(long userId): void`
  - `GET /api/checkin/summary?month=YYYY-MM`（`@PreAuthorize("hasRole('STUDENT')")`）
  - `POST /api/checkin/today`（`@PreAuthorize("hasRole('STUDENT')")`）
  - 响应字段严格匹配设计规范第 6 节 JSON 契约。

- [ ] **Step 1: 编写失败测试 `CheckinServiceTest` 与 `CheckinControllerTest`**
  - 覆盖：主动签到 `+5` 分、重复签到幂等（`alreadyCheckedIn = true` 不双加分）、`MANUAL` → `READING` 升级金星补 `+10` 分（重复/并发调用仅生效一次）、未手动签到直接达标写入 `AUTO_STUDY` 一次 `+15` 分、当日满 3 题（含启用过滤）才触发 `QUIZ`（2 题不触发）、全部 6 枚徽章（`FIRST_CHECKIN`/`STREAK_3`/`STREAK_7`/`STREAK_21`/`GOLDEN_5`/`POINTS_100`）解锁边界、`Asia/Shanghai` 跨午夜与 `streakAtRisk` 保签、历史月查询经 `bumpVersion` 失效后拿到最新累计数据；
  - Controller 测试覆盖：学生 `200`、管理员 `403`、未登录 `401`、非法 `month`（如 `2026-13`、`abc`）返回 `400`。
- [ ] **Step 2: 运行测试验证失败**
  - `mvn -f backend/pom.xml -pl learning-service -am test "-Dtest=CheckinServiceTest,CheckinControllerTest" "-Dsurefire.failIfNoSpecifiedTests=false"` → FAIL。
- [ ] **Step 3: 实现 `checkin` 包 6 个类**
  - `CheckinDailyTipCatalog` 内置 30 条原创课程微贴士（零外部依赖）；
  - `CheckinBadgeCatalog` 集中定义 6 枚徽章名称、描述与目标值；
  - `CheckinMapper` 使用 `@Select`/`@Insert`/`@Update` 显式 SQL（`FOR UPDATE` 锁定 profile、原子条件 `UPDATE ... AND study_qualified = FALSE`、当日 `quiz_attempt` JOIN 启用 `quiz_question`/`course` 计数）；
  - `CheckinService` 通过 `TransactionSynchronizationManager.registerSynchronization` 在 `afterCommit` 内用 `TransactionTemplate` 执行独立短事务并兜底捕获 `RuntimeException`，提交后调用 `cache.bumpVersion(RedisKeys.userCheckinVersion(userId))`。
- [ ] **Step 4: 运行测试验证通过**
  - `mvn -f backend/pom.xml -pl learning-service -am test "-Dtest=CheckinServiceTest,CheckinControllerTest" "-Dsurefire.failIfNoSpecifiedTests=false"` → PASS。

---

### Task 3: 接入 4 个真实学习服务金星钩子与主事务隔离测试

**Files:**
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/course/content/CourseStudyMapper.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/course/content/CourseStudyService.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/QuizService.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/SpacedReviewService.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/flashcard/FlashcardService.java`
- Test: `backend/learning-service/src/test/java/edu/wfust/learning/platform/checkin/CheckinLearningHooksTest.java`

**Interfaces:**
- Consumes: `ObjectProvider<CheckinService>`（保持既有非 Spring 单测构造器 100% 向后兼容）

- [ ] **Step 1: 编写失败测试 `CheckinLearningHooksTest`**
  - 验证 `CourseStudyService.saveProgress`：`null/false → true` 触发 `READING`，`true → true` 重复标已读不触发；
  - 验证 `QuizService`（普通提交与 `submitForSpacedReview`）触发 `recordQuizAttemptQualificationAfterCommit`；
  - 验证 `SpacedReviewService.review` 触发 `REVIEW`、`FlashcardService.review` 触发 `FLASHCARD`；
  - 验证当 `CheckinService` 抛出 `RuntimeException` 时，上述 4 个主业务方法均正常返回不回滚。
- [ ] **Step 2: 运行测试验证失败**
- [ ] **Step 3: 接入 4 处可选 `CheckinService` 钩子**
  - `CourseStudyMapper` 新增 `Boolean findCompleted(@Param("userId") Long userId, @Param("sectionId") Long sectionId)`（`SELECT completed FROM course_study_progress WHERE user_id=#{userId} AND section_id=#{sectionId} LIMIT 1`）；
  - 4 个服务均在原有构造器外通过 `@Autowired` 注入 `ObjectProvider<CheckinService>`，并在调用钩子时包一层 `try/catch (RuntimeException)` 记录 warn。
- [ ] **Step 4: 运行测试验证通过**
  - `mvn -f backend/pom.xml -pl learning-service -am test "-Dtest=CheckinLearningHooksTest" "-Dsurefire.failIfNoSpecifiedTests=false"` → PASS。

---

### Task 4: 前端 API、类型契约与全局签到状态 `useCheckinState`

**Files:**
- Modify: `frontend/src/api/types.ts`
- Create: `frontend/src/api/checkin.ts`
- Modify: `frontend/src/api/client.ts`
- Create: `frontend/src/composables/useCheckinState.ts`
- Modify: `frontend/src/views/CourseView.vue:120-145`（已读保存成功后补发 `learning:changed`）
- Test: `frontend/src/composables/useCheckinState.test.ts`

**Interfaces:**
- Produces:
  - `CheckinDayItem`, `CheckinWeekDayItem`, `CheckinBadgeItem`, `CheckinNextBadge`, `CheckinSummary`, `CheckinActionResult`
  - `learningApi.checkinSummary(month?: string)`、`learningApi.checkinToday()`
  - `useCheckinState()`（暴露 `summary`, `loading`, `submitting`, `error`, `lastReward`, `refresh(month?)`, `checkInToday()`, `clearLastReward()`）与 `resetCheckinState()`

- [ ] **Step 1: 编写失败测试 `useCheckinState.test.ts`**
  - 覆盖拉取摘要、一键签到更新状态与 `lastReward`、`session:changed` 立即清空、`learning:changed` 防抖 1.5s 后刷新金星态、无 token 或非 STUDENT 不发请求。
- [ ] **Step 2: 运行测试验证失败**
- [ ] **Step 3: 实现 `types.ts` 追加类型、`api/checkin.ts`、`client.ts`、`useCheckinState.ts` 及 `CourseView.vue` 事件补发**
- [ ] **Step 4: 运行测试验证通过**
  - `npx vitest run src/composables/useCheckinState.test.ts` → PASS。

---

### Task 5: 徽章墙与月度日历弹窗组件

**Files:**
- Create: `frontend/src/components/CheckinBadgeGrid.vue`
- Create: `frontend/src/components/CheckinCalendarModal.vue`
- Test: `frontend/src/components/CheckinCalendarModal.test.ts`

**Interfaces:**
- Consumes: `CheckinSummary`, `CheckinActionResult`, `CheckinBadgeItem`
- Produces:
  - `CheckinBadgeGrid`: props `{ badges: CheckinBadgeItem[]; compact?: boolean }`
  - `CheckinCalendarModal`: props `{ open: boolean; summary: CheckinSummary | null; loading?: boolean; submitting?: boolean; error?: string; lastReward?: CheckinActionResult | null }`，emits `close`, `checkin`, `change-month`

- [ ] **Step 1: 编写失败测试 `CheckinCalendarModal.test.ts`**
  - 渲染当月日历（金星日/基础签到日/未签日图标与文字区分）、无任何补签卡/补签按钮、点击“立即签到 +5”触发 `checkin`、切换上月触发 `change-month`、按 `Escape` 触发 `close`、`role="dialog"` 与 `aria-modal="true"` 存在。
- [ ] **Step 2: 运行测试验证失败**
- [ ] **Step 3: 实现 `CheckinBadgeGrid.vue` 与 `CheckinCalendarModal.vue`**（严守语义 CSS 变量、0 `!important`、0 `#hex`、0 `transition: all`、字号 `>= 12px`、适配浅色/暗黑与 `390px`）。
- [ ] **Step 4: 运行测试验证通过**

---

### Task 6: 接入顶栏胶囊、学习概览 7 天打卡卡与学习报告日历徽章墙

**Files:**
- Modify: `frontend/src/App.vue`
- Modify: `frontend/src/styles.css`
- Modify: `frontend/src/views/DashboardView.vue`
- Modify: `frontend/src/views/LearningReportView.vue`
- Modify: `frontend/src/AppRoleNavigation.test.ts`
- Modify: `frontend/src/views/DashboardView.test.ts`
- Modify: `frontend/src/views/LearningReportView.test.ts`

- [ ] **Step 1: 为 `AppRoleNavigation.test.ts`、`DashboardView.test.ts`、`LearningReportView.test.ts` 补齐失败用例**
  - 验证学生端常规页面顶栏显示 `[data-testid="topbar-checkin-trigger"]`，管理员不显示，且 **`/experiment-run` 路由下完全隐藏**；
  - 验证概览页同时存在 `[data-testid="dashboard-checkin-card"]`（连续签到）与原有 `[data-testid="dashboard-streak-pill"]`（连续学习）；
  - 验证学习报告页同时保留 `[data-testid="report-streak-strip"]` 并新增 `[data-testid="report-checkin-section"]`（月度日历 + 徽章墙）。
- [ ] **Step 2: 运行 3 个测试文件验证失败**
- [ ] **Step 3: 更新 `App.vue`、`styles.css`、`DashboardView.vue`、`LearningReportView.vue`**
  - 顶栏 `.checkin-trigger` 复用 `.guide-trigger` 的响应式折叠规则（`<=900px` 仅显示 `34×34` 图标与右上提示点，保证 `1280×800`/`900px`/`620px`/`390px` 零溢出），退出登录与切号调用 `resetCheckinState()`；
  - 概览页与报告页使用 `useCheckinState()`（避免重复请求）。
- [ ] **Step 4: 运行 3 个测试文件验证通过**

---

### Task 7: 全量门禁验证与核心文档基线刷新

**Files:**
- Modify: `README.md` 及相关 `docs/` 核心文档中记录“24 个脚本 / V24”的基线表述刷新为 **`V25` / 25 个脚本**（先 `git grep` 精准核查，不误改历史设计归档文档）

- [ ] **Step 1: 刷新活跃核心文档基线口径**（保持 `SM-2` 零命中）
- [ ] **Step 2: 运行后端四模块全量测试（JDK 21）**
  - `mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` → `0 failures / 0 errors`
- [ ] **Step 3: 运行前端全量测试、类名扫描、样式卫生与构建**
  - `npx vitest run --maxWorkers=2` → 全绿
  - `node scripts/scan-vue-classes.mjs --check` → `0 missing classes`
  - `git grep -n "!important" frontend/src/` → `0` 命中，新增 Vue `<style>` 0 `#hex` / 0 `transition: all`
  - `npm run build` → `0 error / 0 chunk warning`
- [ ] **Step 4: `git diff --check` 退出码 `0`，核查 Flyway `.sql` 脚本数严格为 `25`**（暂不自动 commit/push，交用户验收）。
