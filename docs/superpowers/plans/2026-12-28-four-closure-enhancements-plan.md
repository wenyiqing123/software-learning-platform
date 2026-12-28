# Four Closure Enhancements Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver cross-session episodic misconception memory with transparent forgetting (F1), zero-LLM deterministic golden evaluation harness with LaTeX/Markdown table export (F2), wrong-question `KG-FVA` contradiction guard with letter-free triple relation micro-check (F3), and micro-lesson interactive local evidence topology with post-lesson `JOL` masked check (F4) under strict Flyway V24 zero-migration constraints.

**Architecture:** All stateful additions remain inside `ai-service` and `frontend` (`learning-service` untouched, 24 Flyway scripts unchanged), persisting exclusively through single-key Redis ACL commands (`GET`, `SET EX`, `DEL`) with `ReentrantLock` bounded LRU memory fallback. Deterministic Java 21 evaluators in `learning-common` and `ai-service` power both online guardrails and the offline golden evaluation harness, while native token-styled SVG and existing `TutorJolCalibrationCard` keep frontend bundle chunks lean.

**Tech Stack:** Temurin JDK 21, Spring Boot 3, AgentScope 2.0.5, Redis single-key ACL, Vue 3 + TypeScript, Vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-28-four-closure-enhancements-design.md`

## Global Constraints

- Strictly **24** Flyway `.sql` scripts (`V24`, 0 new migrations); `backend/learning-service` untouched (`0` changed files).
- Redis commands strictly restricted to single-key `GET`, `SET EX`, `SET NX EX`, `DEL`, `PING` with `ReentrantLock` bounded memory fallback; zero `synchronized` blocking IO on virtual-thread paths.
- Role double-enforcement: `/api/ai/memory/**` requires `ROLE_STUDENT` (`AiSecurityConfig` + `@PreAuthorize`), `/api/ai/admin/**` requires `ROLE_ADMIN`; zero system prompt or unanswered standard answer leakage.
- `/api/ai/compare*`, external `Mecha-QA`, and NebulaGraph `Space 1/2` remain 100% untouched and isolated; academic compliance maintains `0` hits for `SM-2`.
- Frontend `.vue` `<style>` blocks strictly maintain `0 #hex`, `0 !important`, `0 transition: all`, `0 missing classes`, `0 v-html`, `0 chunk warning`, and `0` horizontal overflow at `1440×900` & `1280×800` in light/dark themes.

## Review Focus

1. **Prompt boundary injection in episodic memory fields:** `subject`/`predicate`/`object` containing `<untrusted_user_input>` or oversized text must be neutralized and truncated (`<= 80` chars) before storage and scaffold tail assembly (`Task 1`).
2. **Account switch leakage & idempotent memory deletion:** Switching accounts (`session:changed`) in `/tutor` must immediately clear episodic memory UI state; deleting a non-existent `entryId` or clearing an empty ledger must return HTTP `200` with an empty snapshot (`Task 1` & `Task 5`).
3. **Concurrent golden-eval clicks & Redis-less fallback:** Concurrent `POST .../golden-eval/run` calls must serialize or return latest without race corruption via `Semaphore(1)`, and `GET .../golden-eval/latest` must work when Redis is absent (`Task 2`).
4. **Over-zealous wrong-question faithfulness blocking:** `WrongQuestionAnalyzeService` must skip `KG-FVA` blocking when `triples` is empty and only fallback to `RULE_FAITHFULNESS_GUARD` when `contradictedClaims > 0` (`Task 3`).
5. **Stuck blur mask when switching micro-lesson section/course:** Changing `courseId` or `sectionId` while `TutorJolCalibrationCard` has blurred the micro-lesson body must immediately reset `lessonMasked = false` (`Task 4`).

---

### Task 1: Backend Episodic Misconception Memory Store, Graduation Loop & Student Privacy API (F1)

**Files:**
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/memory/EpisodicMemoryModels.java`
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/memory/AclSafeRedisEpisodicMemoryStore.java`
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/LearnerEpisodicMemoryController.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/security/AiSecurityConfig.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentScopeProperties.java`
- Modify: `backend/ai-service/src/main/resources/application.yml`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/TutorCalibrationController.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/MetacognitiveScaffoldModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/AdaptiveMetacognitiveScaffoldPolicy.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java`
- Test: `backend/ai-service/src/test/java/edu/wfust/learning/ai/agent/memory/EpisodicMisconceptionMemoryTest.java`
- Modify: `backend/ai-service/src/test/java/edu/wfust/learning/aitests/AiSecurityConfigTest.java`

**Interfaces:**
- Produces:
  - `AclSafeRedisEpisodicMemoryStore`:
    - `EpisodicMemorySnapshot loadSnapshot(String userId)`
    - `EpisodicMemorySnapshot recordMisconception(String userId, String subject, String predicate, String object, String knowledgePoint, MisconceptionSource source)`
    - `VerificationOutcome recordVerification(String userId, String tripleKey)` (`graduatedThisTurn`, `snapshot`)
    - `EpisodicMemorySnapshot removeEntry(String userId, String entryId)`
    - `EpisodicMemorySnapshot clearAll(String userId)`
  - REST endpoints under `/api/ai/memory` (`ROLE_STUDENT`):
    - `GET /api/ai/memory` -> `EpisodicMemorySnapshot`
    - `POST /api/ai/memory/interaction` (`MemoryInteractionRequest(subject, predicate, object, knowledgePoint, correct, source)`) -> `MemoryInteractionResponse(graduated, activeCount, totalGraduatedCount, snapshot)`
    - `DELETE /api/ai/memory/{entryId}` -> `EpisodicMemorySnapshot`
    - `DELETE /api/ai/memory` -> `EpisodicMemorySnapshot`

- [ ] **Step 1: Write failing unit & security tests in `EpisodicMisconceptionMemoryTest.java` and `AiSecurityConfigTest.java`**
  - Assert single-key `slp:as:mem:{userId}` (`SET EX 7d`, max 6 entries), boundary-tag sanitization on `<untrusted_user_input>`, automatic graduation after `2` verifications (`verifiedCount: 0 -> 1 -> graduated`, `totalGraduatedCount == 1`), cross-session scaffold prompt injection (`<= 80` tokens, non-spoiler) when focus entity matches an active entry, idempotent `removeEntry` / `clearAll`, `JOL` illusion & Feynman tutee blind-spot auto-recording, and `401` (anon) / `403` (`ADMIN`) / `200` (`STUDENT`) on `/api/ai/memory`.

- [ ] **Step 2: Run targeted Maven tests to verify RED failure**
  - Run: `mvn -f backend/pom.xml -pl ai-service test "-Dtest=EpisodicMisconceptionMemoryTest,AiSecurityConfigTest"`
  - Expected: FAIL (missing `EpisodicMemoryModels` / `AclSafeRedisEpisodicMemoryStore` / `LearnerEpisodicMemoryController`).

- [ ] **Step 3: Implement episodic memory store, controller, security rule, and calibration/tutee/scaffold wiring**
  - Add `AGENTSCOPE_EPISODIC_MEMORY_ENABLED` (`agentscope.scaffolding.episodic-memory-enabled: true`) in `AgentScopeProperties` & `application.yml`.
  - Wire `AclSafeRedisEpisodicMemoryStore` into `TutorCalibrationController`, `FeynmanEvaluationService`, `AdaptiveMetacognitiveScaffoldPolicy` (backward-compatible constructor overloads), and `TutorAgentOrchestrator`.

- [ ] **Step 4: Run `ai-service` tests to verify GREEN**
  - Run: `mvn -f backend/pom.xml -pl ai-service test "-Dtest=EpisodicMisconceptionMemoryTest,AiSecurityConfigTest,JolCalibrationAndTuteeTest,PedagogicalMovePolicyTest"`
  - Expected: PASS (`0` failures).

- [ ] **Step 5: Commit Task 1**
  - Commit message: `feat(ai): add cross-session episodic misconception memory with auto-graduation and transparent forgetting`

---

### Task 2: Backend Trace-Driven Offline Golden Eval Harness & Wrong-Question `KG-FVA` Contradiction Guard (F2 & F3 Backend)

**Files:**
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/eval/GoldenEvalModels.java`
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/eval/GoldenEvalHarnessService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AdminAgentObservabilityController.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/WrongQuestionAnalyzeModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/WrongQuestionAnalyzeService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentScopeProperties.java`
- Modify: `backend/ai-service/src/main/resources/application.yml`
- Test: `backend/ai-service/src/test/java/edu/wfust/learning/ai/agent/eval/GoldenEvalHarnessServiceTest.java`
- Test: `backend/ai-service/src/test/java/edu/wfust/learning/ai/WrongQuestionFaithfulnessGuardTest.java`

**Interfaces:**
- Produces:
  - `AdminAgentObservabilityController` (`ROLE_ADMIN`):
    - `GET /api/ai/admin/agent-observability/golden-eval/latest` -> `GoldenEvalEnvelope(boolean available, GoldenEvalReport report)`
    - `POST /api/ai/admin/agent-observability/golden-eval/run` -> `GoldenEvalEnvelope` (`54` cases across 6 suites: `INTENT_ROUTING`, `CRAG_EVIDENCE_GATE`, `KG_FVA_COUNTERFACTUAL`, `RUNTIME_LOOP_GUARD`, `EAPD_SCAFFOLD_POLICY`, `CROSS_GRAPH_TOPOLOGY`; single-key `slp:as:eval:latest` `SET EX 24h`)
  - `WrongQuestionAnalyzeModels`:
    - `FaithfulnessGuardSummary(String verdict, double supportRate, int contradictedClaims, int checkedTriples, boolean guardTriggered)`
    - `WrongQuestionAnalyzeResponse` gains 7th component `FaithfulnessGuardSummary faithfulnessAudit` while keeping 6-arg canonical overload constructor for backward compatibility.

- [ ] **Step 1: Write failing tests `GoldenEvalHarnessServiceTest.java` and `WrongQuestionFaithfulnessGuardTest.java`**
  - Assert `GoldenEvalHarnessService.runEvaluation()` executes `54` deterministic cases in `< 1500ms` with `0` LLM calls, caches under `slp:as:eval:latest`, handles concurrent `runEvaluation()` safely, and blocks non-admin access.
  - Assert `WrongQuestionAnalyzeService` preserves normal LLM output when `contradictedClaims == 0` (including zero-triple empty bypass), and intercepts contradicted LLM output (`"白盒测试 完全忽略 内部逻辑路径"` vs `("白盒测试", "检查", "内部逻辑路径")`) by falling back to `source == "RULE_FAITHFULNESS_GUARD"` with `faithfulnessAudit.guardTriggered() == true`.

- [ ] **Step 2: Run targeted tests to verify RED failure**
  - Run: `mvn -f backend/pom.xml -pl ai-service test "-Dtest=GoldenEvalHarnessServiceTest,WrongQuestionFaithfulnessGuardTest"`
  - Expected: FAIL.

- [ ] **Step 3: Implement `GoldenEvalHarnessService`, admin endpoints, and `WrongQuestionAnalyzeService` `KG-FVA` guard**
  - Add `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED` (`agentscope.faithfulness.wrong-analysis-guard-enabled: true`).

- [ ] **Step 4: Run full 4-module backend Maven test suite to verify GREEN**
  - Run: `mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`
  - Expected: All 4 modules PASS (`0` failures, `0` errors).

- [ ] **Step 5: Commit Task 2**
  - Commit message: `feat(ai): add 54-case deterministic golden eval harness and wrong-question KG-FVA contradiction guard`

---

### Task 3: Frontend Episodic Memory Ledger in `/tutor` & Golden Eval LaTeX/MD Export in Observability (F1 & F2 Frontend)

**Files:**
- Create: `frontend/src/domain/goldenEvalExport.ts`
- Create: `frontend/src/domain/goldenEvalExport.test.ts`
- Create: `frontend/src/components/TutorEpisodicMemoryPopover.vue`
- Create: `frontend/src/components/TutorEpisodicMemoryPopover.test.ts`
- Modify: `frontend/src/api/types.ts`
- Modify: `frontend/src/api/tutor.ts`
- Modify: `frontend/src/api/admin.ts`
- Modify: `frontend/src/views/TutorView.vue`
- Modify: `frontend/src/views/TutorView.test.ts`
- Modify: `frontend/src/views/AdminAgentObservabilityView.vue`
- Modify: `frontend/src/views/AdminAgentObservabilityView.test.ts`

**Interfaces:**
- Produces:
  - `tutorApi.getEpisodicMemory()`, `tutorApi.recordMemoryInteraction(...)`, `tutorApi.deleteEpisodicMemoryEntry(entryId)`, `tutorApi.clearEpisodicMemory()`
  - `adminApi.getLatestGoldenEval()`, `adminApi.runGoldenEval()`
  - `buildGoldenEvalLatexTable(report)` & `buildGoldenEvalMarkdown(report)`

- [ ] **Step 1: Write failing Vitest tests (`goldenEvalExport.test.ts`, `TutorEpisodicMemoryPopover.test.ts`, and extensions in `TutorView.test.ts` & `AdminAgentObservabilityView.test.ts`)**
  - Assert LaTeX `booktabs` (`\toprule`, `\midrule`, `\bottomrule`, escaped `%` / `_`) and Markdown table generation; assert `/tutor` episodic memory pill displays active count, supports single-entry delete & full forget, refreshes after `JOL` submit, and clears on `session:changed`; assert `AdminAgentObservabilityView` triggers golden eval run, renders 6 suite rows, and copies/downloads LaTeX & Markdown tables.

- [ ] **Step 2: Run targeted Vitest tests to verify RED failure**
  - Run: `npx vitest run src/domain/goldenEvalExport.test.ts src/components/TutorEpisodicMemoryPopover.test.ts src/views/AdminAgentObservabilityView.test.ts`
  - Expected: FAIL.

- [ ] **Step 3: Implement API methods, `goldenEvalExport.ts`, `TutorEpisodicMemoryPopover.vue`, and wire `TutorView.vue` + `AdminAgentObservabilityView.vue`**
  - Keep `/tutor` header single-row at `1280×800`; strictly `0 #hex`, `0 !important`, `0 transition: all` in `<style>`.

- [ ] **Step 4: Run targeted Vitest tests & class scanner to verify GREEN**
  - Run: `npx vitest run src/domain/goldenEvalExport.test.ts src/components/TutorEpisodicMemoryPopover.test.ts src/views/TutorView.test.ts src/views/AdminAgentObservabilityView.test.ts` and `node scripts/scan-vue-classes.mjs --check`
  - Expected: PASS (`0` missing classes).

- [ ] **Step 5: Commit Task 3**
  - Commit message: `feat(frontend): add tutor episodic memory privacy popover and observability golden eval LaTeX exporter`

---

### Task 4: Frontend Wrong-Question Relation Micro-Check & Micro-Lesson Local Topology + `JOL` Closure (F3 & F4 Frontend)

**Files:**
- Create: `frontend/src/components/MicroLessonEvidenceTopology.vue`
- Create: `frontend/src/components/MicroLessonEvidenceTopology.test.ts`
- Modify: `frontend/src/components/WrongQuestionWorkbenchModal.vue`
- Modify: `frontend/src/components/WrongQuestionWorkbenchModal.test.ts`
- Modify: `frontend/src/views/MicroLessonView.vue`
- Modify: `frontend/src/views/MicroLessonView.test.ts`
- Modify: `frontend/scripts/authenticated-ui-smoke.mjs`

**Interfaces:**
- Consumes: `buildMaskedTripleQuiz` (`src/domain/kgTripleQuiz.ts`), `TutorJolCalibrationCard.vue`, `tutorApi.recordMemoryInteraction`
- Produces:
  - `WrongQuestionWorkbenchModal.vue`: `KG-FVA` badge (`data-testid="wq-faithfulness-badge"`) + letter-free triple relation micro-check (`data-testid="wq-triple-micro-check"`) syncing results to episodic memory
  - `MicroLessonEvidenceTopology.vue` (`data-testid="micro-lesson-topology"`): SVG radial directed graph with bidirectional triple highlight & jump-to-graph action, wired into `MicroLessonView.vue` alongside post-lesson `TutorJolCalibrationCard` (`lessonMasked` auto-reset on `courseId`/`sectionId` watch and `onBeforeUnmount`)

- [ ] **Step 1: Write failing Vitest tests (`MicroLessonEvidenceTopology.test.ts`, extensions in `WrongQuestionWorkbenchModal.test.ts` & `MicroLessonView.test.ts`)**
  - Assert `WrongQuestionWorkbenchModal` displays `RULE_FAITHFULNESS_GUARD` / `LLM` faithfulness badge, renders letter-free triple micro-check when `>= 2` distinguishable triples exist, and calls `tutorApi.recordMemoryInteraction`.
  - Assert `MicroLessonEvidenceTopology` renders center entity + directed SVG edges, emits `select-triple` on click/keyboard, and `MicroLessonView` applies/clears `is-jol-masked` when `TutorJolCalibrationCard` emits `mask-change` or when `sectionId` changes.

- [ ] **Step 2: Run targeted Vitest tests to verify RED failure**
  - Run: `npx vitest run src/components/MicroLessonEvidenceTopology.test.ts src/components/WrongQuestionWorkbenchModal.test.ts src/views/MicroLessonView.test.ts`
  - Expected: FAIL.

- [ ] **Step 3: Implement `MicroLessonEvidenceTopology.vue` and update `WrongQuestionWorkbenchModal.vue`, `MicroLessonView.vue`, and `authenticated-ui-smoke.mjs`**
  - Add dual-viewport (`1440×900` & `1280×800`) Playwright assertions for `/tutor` episodic memory pill, observability golden eval table, and `/micro-lessons` local topology + `JOL` card (`0` horizontal overflow).

- [ ] **Step 4: Run full Vitest, class scan, production build, and Playwright dual-viewport UI smoke + visual screenshot check**
  - Run: `npx vitest run --maxWorkers=2`, `node scripts/scan-vue-classes.mjs --check`, `npm run build`, `node scripts/authenticated-ui-smoke.mjs`, inspect new screenshots, and remove `frontend/.ui-visual-review`.
  - Expected: PASS (`0` missing classes, `0` build warnings, `0` overflow).

- [ ] **Step 5: Commit Task 4**
  - Commit message: `feat(frontend): add wrong-question faithfulness micro-check and micro-lesson topology with JOL closure`

---

### Task 5: Deploy Env Alignment, 8 Core Docs Refresh & Clean-HEAD Final Gate Verification

**Files:**
- Modify: `deploy/compose.server.yml`
- Modify: `deploy/compose.intranet.yml`
- Modify: `deploy/.env.server.example`
- Modify: `deploy/.env.intranet.example`
- Modify: `README.md`
- Modify: `docs/api.md`
- Modify: `docs/ui-design.md`
- Modify: `docs/test-report.md`
- Modify: `docs/功能扩展清单.md`
- Modify: `docs/development/continuation-ledger.md`
- Modify: `docs/毕业设计工程验收报告.md`
- Modify: `docs/答辩现场演示剧本与故障应急清单.md`

- [ ] **Step 1: Align `AGENTSCOPE_EPISODIC_MEMORY_ENABLED` & `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED` across all 4 deploy files and validate `docker compose config --quiet`**
- [ ] **Step 2: Refresh all 8 core V24 docs with the 4 new closure features, API contracts, demo steps, and exact clean-HEAD test counts (`0` `SM-2` hits)**
- [ ] **Step 3: Commit Task 5 (`chore(deploy,docs): align episodic memory/faithfulness env vars and refresh 8 core V24 docs`)**
- [ ] **Step 4: Execute clean-HEAD full verification suite (Maven 4-module, Python Bridge, Vitest, class scan, build, Playwright UI smoke, Flyway `24` check, `git diff --check`)**
