# Space 3 九门课程证据微课与同源变式题厚度补齐 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 9 门启用 Space 3 中文课程的全部 36 个小节/知识点幂等补齐 36 篇已发布真实三元组证据微课与 65 道梯度同源变式题（及干扰项错因诊断），实现 `/micro-lessons` 全小节即开即学、`/wrong-book` 同源变式二次验证消错闭环与 `/admin/content?tab=coverage` 36/36 四维全覆盖。

**Architecture:** 保持 Flyway 严格 24 个迁移脚本不变，在 `learning-service` 新增类路径结构化资产文件 `seed/space3-teaching-assets.json` 与幂等引导服务 `Space3TeachingAssetBootstrap`（监听 `ApplicationReadyEvent` 并支持幂等重入）。引导器按 `(course.code, course.term, kp.graph_entity)` 动态绑定真实数据库主键，先补齐经 `QuestionPayloadValidator` 校验的 `SPACE3_VARIANT_SEED` 变式题与 `quiz_option_diagnosis`，再在存在 `ADMIN` 账号时为缺失已发布微课的小节装配带真实 `selfTests.questionId`、`prerequisites` 与真实 Space 3 三元组的 `PUBLISHED` 微课。

**Tech Stack:** JDK 21, Spring Boot 3, Spring JDBC / TransactionTemplate, Jackson (`tools.jackson`), H2 (MySQL mode) & MySQL 8.0, JUnit 5 + AssertJ.

**Spec:** `docs/superpowers/specs/2026-12-26-space3-teaching-asset-thickness-design.md`

## Global Constraints

- 严格维持 `backend/learning-service/src/main/resources/db/migration` 下 `.sql` 文件数为 `24`（零新增迁移、零改动 `V1..V24`）。
- 原有 `V24` 题目 `source = 'MULTI_SUBJECT_SEED'` 计数保持 `43` 不变；新增变式题统一使用 `source = 'SPACE3_VARIANT_SEED'`，且 100% 通过 `QuestionPayloadValidator.validate(...)`。
- 所有微课 `triples_json` 100% 取自 `python-knowledge-bridge/nebula/space3_triples.csv` 真实存在的三元组，零编造三元组。
- 全仓新增资产与代码严禁包含 `SM-2`、黑盒神经网络知识追踪或未经实证的因果宣称，`common_errors_json` 的 `wrongCount` 初始恒为 `0`。
- `AuthApiIntegrationTest`（`spring.flyway.enabled=false` 部分表切片环境）必须自动跳过且零报错。

## Review Focus

1. **重复启动幂等性**：连续调用 `seedIfNeeded()` 两次或服务重启，题目数（`108`）、错因诊断数（`108`）与已发布微课数（`36`）绝不翻倍。
2. **保护教师手工发布微课**：若某小节已存在教师手工审核发布的 `PUBLISHED` 微课，引导器绝不覆盖或归档教师版本。
3. **空库无管理员启动安全**：当 `sys_user` 中尚无 `ADMIN` 账号时，变式题与错因诊断正常落库，微课暂缓落库且不抛外键异常、不插入幽灵用户；一旦创建 `ADMIN` 后再次触发 `seedIfNeeded()` 即补齐 36 篇微课。
4. **自测题与相似题真实闭环**：每篇微课的 `selfTests` 均指向该知识点真实存在的 `quiz_question.id`，且任意知识点的任意题目在 `WrongQuestionClosedLoopService` 同知识点候选集中至少拥有 2 道其余启用同源变式题。
5. **三元组真实溯源一致性**：资产包中每条微课三元组 `(subject, predicate, object)` 均可在 `python-knowledge-bridge/nebula/space3_triples.csv` 中精确命中。

---

### Task 1: 编写 H2 V1..V24 全链路红灯集成测试 (`Space3TeachingAssetBootstrapTest`)

**Files:**
- Create: `backend/learning-service/src/test/java/edu/wfust/learning/platform/seed/Space3TeachingAssetBootstrapTest.java`

**Interfaces:**
- Consumes: `V1..V24` Flyway migrations, `KnowledgeCoverageAuditService`, `MicroLessonService`, `QuestionPayloadValidator`, `space3_triples.csv`
- Produces: Failing RED verification for `Space3TeachingAssetBootstrap.seedIfNeeded()`

- [ ] **Step 1: Write the failing test** covering:
  1. Empty-admin safety (variants seed to 108 questions / >=3 per KP without `ADMIN`, 0 phantom users);
  2. Creating an `ADMIN` user + calling `seedIfNeeded()` seeds 36 `PUBLISHED` micro-lessons across all 9 enabled courses, bringing `KnowledgeCoverageAuditService.audit(null)` to `totalPoints=36, fullyCoveredPoints=36, missingMicroLessonCount=0, missingQuestionsCount=0, missingDiagnosisCount=0`;
  3. Idempotency across repeated runs + preservation of custom teacher-published micro-lessons;
  4. Every seeded question passes `QuestionPayloadValidator` and every seeded micro-lesson triple exists verbatim in `python-knowledge-bridge/nebula/space3_triples.csv` with 0 forbidden compliance terms (`SM-2`).
- [ ] **Step 2: Run test with Temurin JDK 21 to verify RED failure** (`Space3TeachingAssetBootstrap` does not exist yet).

### Task 2: 生成真实 Space 3 教学资产包并实现 `Space3TeachingAssetBootstrap`

**Files:**
- Create: `backend/learning-service/src/main/resources/seed/space3-teaching-assets.json`
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/seed/Space3TeachingAssetBootstrap.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/admin/KnowledgeCoverageAuditService.java` (optional lazy `seedIfNeeded()` hook if admin was created after startup)
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/microcourse/MicroLessonService.java` (optional lazy `seedIfNeeded()` hook if admin was created after startup)

**Interfaces:**
- Produces: `Space3TeachingAssetBootstrap.seedIfNeeded()` returning `SeedReport(int insertedQuestions, int insertedDiagnoses, int insertedMicroLessons)`

- [ ] **Step 1: Build and validate `seed/space3-teaching-assets.json`** against `space3_triples.csv` and `V24` course/KP definitions (36 micro-lessons + 65 gradient variant questions + 65 distractor diagnoses).
- [ ] **Step 2: Implement `Space3TeachingAssetBootstrap`** with `TransactionTemplate`, `QuestionPayloadValidator`, idempotent SQL checks, dynamic `selfTests`/`prerequisites`/`commonErrors`/`evidence` assembly, and `RedisCacheClient` version bump.
- [ ] **Step 3: Run `Space3TeachingAssetBootstrapTest` to verify GREEN**.

### Task 3: 全四模块回归测试与本机 MySQL 8 真机热更新核验

**Files:**
- Verify: `backend/pom.xml`, running `learning-service` (`8081`), `http://127.0.0.1:8080/api/...`, Playwright UI check on `/micro-lessons` and `/admin/content`

- [ ] **Step 1: Run full 4-module Maven test suite with Temurin JDK 21** (`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`), confirming `ComplianceGuardTest` (24 migrations), `MultiSubjectSpace3MigrationTest` (43 `MULTI_SUBJECT_SEED`), `AuthApiIntegrationTest`, and `Space3TeachingAssetBootstrapTest` all pass with 0 failures / 0 errors.
- [ ] **Step 2: Repackage `learning-service` and restart local port `8081`**, inspecting startup log and MySQL 8 counts (`108` enabled Space 3 questions, `36` published micro-lessons).
- [ ] **Step 3: Verify live HTTP & Playwright dual-viewport rendering** on `/micro-lessons` and `/admin/content` (`36/36` full coverage).
