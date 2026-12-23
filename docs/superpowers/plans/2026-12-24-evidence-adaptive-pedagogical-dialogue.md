# Evidence-Adaptive Pedagogical Dialogue (EAPD) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Evidence-Adaptive Pedagogical Dialogue (EAPD) closed loop so the learning QA agent selects among five probing/explanation moves from deterministic KG understanding evidence and interaction-load budgets, adds mixed-initiative UI controls, and enables dual-track three-arm pedagogical strategy experiments without adding Flyway migrations.

**Architecture:** `learning-common` hosts a zero-dependency JDK 21 `UnderstandingEvidenceAssessor` (`< 5ms`) shared by live `/tutor` scaffolding and offline experiment scoring. `ai-service` evolves `AdaptiveMetacognitiveScaffoldPolicy` into a 7-rule deterministic five-move state machine with a 2-turn probe bailout, bridges Feynman/PMS missing triples via a single-key Redis cache, and exposes an isolated `/api/ai/compare/pedagogical-strategy` 3-arm comparison endpoint. `learning-service` encodes extended task types losslessly inside `expected_entities_json` to satisfy MySQL 8 `ck_experiment_task_type` with 0 DDL changes while enforcing student-mode condition blinding, and `frontend` renders mixed-initiative chips, bailout controls, observability metrics, and 3-arm strategy visualizations.

**Tech Stack:** Temurin JDK 21 (`D:\develop\Java\temurin-21\jdk-21.0.13+9`), Spring Boot 4.1.2, `io.agentscope:2.0.5`, MyBatis-Plus 3.5.18, Flyway V24 (locked at 24 scripts), Redis 6/7 single-key ACL (`GET` / `SET EX` / `DEL`), Vue 3.5, TypeScript 5.9, Vitest, Playwright, Windows PowerShell 5.1.

**Spec:** `docs/superpowers/specs/2026-12-24-evidence-adaptive-pedagogical-dialogue-design.md`

## Global Constraints

- **Flyway schema lock:** Strictly **24** SQL scripts in `backend/learning-service/src/main/resources/db/migration` (`V24`); zero new migrations and zero edits to existing `V1..V24` files.
- **Redis 6/7 single-key ACL:** Only single-key `GET`, `SET` (with `EX`/`NX`), `DEL`, `PING` under `slp:as:*` / `slp:diag:*`; never `MGET`/`multiGet`, `INCR`, `HSET`, `RPUSH`, `SCAN`, `KEYS`, `EVAL`, and never block I/O inside `synchronized` locks.
- **External & experiment isolation:** Never touch `Mecha-QA`, `edc/`, model weights, or NebulaGraph `Space 1/2`; `/api/ai/compare/**` remains stateless and isolated under `BulkheadDomain.COMPARE_EXPERIMENT`.
- **Academic & UI compliance:** Never expose `DIRECT`/`TRIPLES`/`RANKED` selectors in `/tutor`; `0 !important`, `0 missing classes`, `0 v-html`, `0` `#hex` in `.vue <style>`, allowed font sizes `{12,13,14,15,16,18,20,24,28,32,36,40}px`, `0` horizontal overflow at `1440×900` & `1280×800`, and `0` hits for banned phrases (`SM-2`, `系统提示词`, `机器学习知识追踪`, `AI 预测掌握度`, `采集生理信号`, `已证明降低认知负荷`, `DeBERTa`).
- **Windows PowerShell 5.1:** Never use `&&` or `||`; chain with `;` and check `$LASTEXITCODE`; wrap Maven `-D` flags in double quotes (e.g. `"-Dtest=..."`, `"-Dsurefire.failIfNoSpecifiedTests=false"`).

## Review Focus

- **Mid-session topic switch resets probe/stall counters:** When a student was probed once on "两阶段锁" (`probeTurnCount=1, stallCount=1`) and switches in the same `sessionId` to ask "什么是红黑树？", `probeTurnCount` and `stallCount` reset to `0` so the new topic is not prematurely bailed out, while `userDirectSkipCount` session preference is preserved (pinned in Task 2).
- **Empty claimed understanding does not inflate self-bridged rate:** Replying `"我已理解，请总结一下"` without establishing any new `verifiedLink` fades the scaffold to direct summary as requested, but sets `selfBridgedThisTurn = false` and does not increment `selfBridgedLoops` (pinned in Task 1 & Task 2).
- **Stale cross-topic Feynman gap is ignored:** Cached `slp:as:scaf:feynman-gap:{userId}` triples from "黑盒测试" are ignored when the student asks about unrelated "TCP 三次握手" whose retrieved `rankedTriples` share zero `tripleKey` overlap (pinned in Task 1 & Task 2).
- **Task-type sentinel never leaks into `expectedEntities` or recall metrics:** `ExperimentTaskTypeCodec` strips `"__EXP_TYPE__:PEDAGOGICAL_STRATEGY"` across `TaskView`, `AssignedRunSpec`, and `StudentAssignmentView` so `ExperimentMetrics.evaluate` can still reach `entityRecall == 1.0` and admin UI inputs never display the sentinel (pinned in Task 4).
- **Streaming or account-switch race disables mixed-initiative triggers:** While an SSE answer stream is active, mixed-initiative chips and the bailout/probe buttons are disabled; firing `session:changed` clears active overrides and draft prefills (pinned in Task 5).

---

### Task 1: Branch Setup & Shared JDK 21 Understanding Evidence Assessor (`learning-common`)

**Files:**
- Create: `backend/learning-common/src/main/java/edu/wfust/learning/common/pedagogy/PedagogicalModels.java`
- Create: `backend/learning-common/src/main/java/edu/wfust/learning/common/pedagogy/UnderstandingEvidenceAssessor.java`
- Test: `backend/learning-common/src/test/java/edu/wfust/learning/common/pedagogy/UnderstandingEvidenceAssessorTest.java`

**Interfaces:**
- Consumes: `edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput`
- Produces:
  - `PedagogicalModels.PedagogicalMove` enum: `DIRECT_EXPLAIN("直接结构化精讲")`, `FOUNDATION_EXPLAIN_THEN_CHECK("垫脚石讲解与微确认")`, `TARGETED_LINK_PROBE("遗漏联系定点追问")`, `CONTRASTIVE_CHOICE_HINT("二选一线索辨析")`, `BUDGET_BAILOUT_EXPLAIN("负荷预算熔断直讲")` with `String label()`
  - `PedagogicalModels.MisconceptionFinding(int tripleIndex, String kind, String summary)`
  - `PedagogicalModels.TargetMissingLink(int tripleIndex, String tripleKey, String subject, String predicate, String object, String nonSpoilerHint, String selectionReason)`
  - `PedagogicalModels.UnderstandingAssessmentInput(String studentUtterance, String lastFocusEntity, List<EvidenceTripleInput> rankedTriples, Set<String> priorVerifiedLinkKeys, List<String> feynmanMissingLinkKeys, Double focusConceptMastery, boolean prerequisiteBlocked, boolean recentHighLoadAlert, List<String> recentMisconceptionTags)`
  - `PedagogicalModels.UnderstandingAssessmentResult(double understandingScore, double turnEvidenceScore, List<String> verifiedLinkKeys, List<String> newlyVerifiedLinkKeys, List<String> isolatedEntities, List<MisconceptionFinding> misconceptions, TargetMissingLink targetMissingLink, boolean singleFactLookup, boolean explicitUnderstoodConfirmed, String evidenceBasisSummary)`
  - `UnderstandingEvidenceAssessor.assess(UnderstandingAssessmentInput input) -> UnderstandingAssessmentResult`
  - `UnderstandingEvidenceAssessor.tripleKey(String subject, String predicate, String object) -> String`

- [ ] **Step 1: Create branch `feat/evidence-adaptive-pedagogical-dialogue` and commit spec + plan**

Run in `d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform`:
```powershell
git checkout -b feat/evidence-adaptive-pedagogical-dialogue; git add docs/superpowers/specs/2026-12-24-evidence-adaptive-pedagogical-dialogue-design.md docs/superpowers/plans/2026-12-24-evidence-adaptive-pedagogical-dialogue.md; git diff --cached --check; git commit -m "docs(spec): add EAPD design spec and implementation plan"
```
Expected: Branch created from `a38ac36` and clean initial `docs(spec)` commit.

- [ ] **Step 2: Write the failing unit tests in `UnderstandingEvidenceAssessorTest.java`**

Cover 7 deterministic cases:
1. `distinguishesIsolatedConceptMentionFromVerifiedRelationLink`: mentioning only `"两阶段锁"` in `"两阶段锁在这门课里到底怎么理解它的作用？"` (>18 chars) yields `newlyVerifiedLinkKeys.isEmpty()`, `isolatedEntities` containing `"两阶段锁"`, `understandingScore < 0.55`, and `targetMissingLink.nonSpoilerHint()` hiding the unmentioned object `"冲突可串行化"`.
2. `verifiesCompleteSubjectPredicateObjectLinkAndComputesHighScore`: `"两阶段锁通过划分加锁阶段与解锁阶段来保证冲突可串行化"` marks triple 1 verified (`newlyVerifiedLinkKeys` size 1, `understandingScore >= 0.72`).
3. `detectsDirectionInversionAndNegationConflictAsMisconceptions`: saying `"集成测试前置于单元测试"` against `("单元测试", "前置于", "集成测试")` records `DIRECTION_INVERSION`, excludes it from `verifiedLinkKeys`, and selects that triple as `targetMissingLink`.
4. `emptyClaimedUnderstandingDoesNotSetExplicitUnderstoodConfirmed`: `"我已理解，请总结一下"` with `priorVerifiedLinkKeys = Set.of()` keeps `explicitUnderstoodConfirmed == false` and `newlyVerifiedLinkKeys.isEmpty()`.
5. `prioritizesMatchingFeynmanGapAndIgnoresUnrelatedTopicFeynmanGap`: when `feynmanMissingLinkKeys` contains `"黑盒测试|包括|边界值分析"` and `"两阶段锁|避免|脏写"`, assessing TCP handshake triples (`"SYN"`, `"ACK"`) ignores both stale Feynman keys and picks the top ZPD TCP triple instead.
6. `flagsSingleFactLookupForSimpleDefinitionQueries`: `"HTTP默认端口号是多少？"` with 1 triple sets `singleFactLookup == true`, whereas `"为什么两阶段锁能保证可串行化却还会死锁？"` sets `singleFactLookup == false`.
7. `executesUnderBoundedLatencyWithNullSafeInputs`: handles `null`/empty triples gracefully (`understandingScore == 0.0`, `targetMissingLink == null`).

- [ ] **Step 3: Run Maven test for `learning-common` to verify compilation/test failure**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common test "-Dtest=UnderstandingEvidenceAssessorTest"
```
Expected: FAIL (`PedagogicalModels` / `UnderstandingEvidenceAssessor` not found).

- [ ] **Step 4: Implement `PedagogicalModels.java` and `UnderstandingEvidenceAssessor.java`**

Implement exact formulas from Spec §4.1.1–§4.1.2 using pure `java.*` standard library only:
- Normalize `tripleKey` as `norm(s) + "|" + norm(p) + "|" + norm(o)` (`trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT)`).
- Evaluate top `Math.min(8, rankedTriples.size())` triples; core window `K_core = Math.min(4, evaluatedCount)`.
- Check asymmetric direction inversion (`前置于/先修于/先于` vs `依赖于/后置于/需要先学`; `属于/继承自/派生自` vs `包含/包括`) and negation parity (`DOUBLE_NEGATIONS` & `TECHNICAL_NEG_TERMS` stripped before counting `NEGATION_TOKENS`).
- Compute `U_turn` and blend with `theta = focusConceptMastery != null ? focusConceptMastery : 0.45` (`0.70 * U_turn + 0.30 * theta` when substantive attempt, else `0.35 * U_turn + 0.65 * theta`), rounded to 2 decimals.
- Build `TargetMissingLink.nonSpoilerHint`: if student has NOT mentioned `object`, emit `"「" + subject + "」与关联概念之间的「" + generalizePredicateCategory(predicate) + "」联系"`; if both `subject` and `object` were mentioned without verified link, emit `"「" + subject + "」↔「" + object + "」的作用机制"`.

- [ ] **Step 5: Run `learning-common` full test suite**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common test
```
Expected: PASS (all existing 11 tests + 7 new tests = `18/18` passed, 0 failures).

- [ ] **Step 6: Commit Task 1**

```powershell
git add backend/learning-common/; git diff --cached --check; git commit -m "feat(common): add pure JDK 21 KG understanding evidence assessor for EAPD"
```

---

### Task 2: Five-Move Pedagogical State Machine, 2-Turn Bailout, Feynman Gap Bridge & Observability (`ai-service`)

**Files:**
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerRequest.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentScopeProperties.java`
- Modify: `backend/ai-service/src/main/resources/application.yml`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/MetacognitiveScaffoldModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/AclSafeRedisScaffoldStateStore.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/AdaptiveMetacognitiveScaffoldPolicy.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityStore.java`
- Create: `backend/ai-service/src/test/java/edu/wfust/learning/ai/agent/scaffold/PedagogicalMovePolicyTest.java`
- Modify: `backend/ai-service/src/test/java/edu/wfust/learning/ai/agent/AgentObservabilityStoreTest.java`

**Interfaces:**
- Consumes: `PedagogicalModels.*` and `UnderstandingEvidenceAssessor` from Task 1.
- Produces:
  - `AnswerRequest` 11-component canonical record adding `@Size(max = 32) String pedagogicalOverride` (normalized to `null` | `"AUTO"` | `"DIRECT_EXPLAIN"` | `"TARGETED_PROBE"`, preserving all 10/8/6/5/4/2-arg constructors).
  - `AgentScopeProperties.Scaffolding`: `int maxProbeTurns = 2` (`AGENTSCOPE_SCAFFOLDING_MAX_PROBE_TURNS`), `boolean autoZpdProbeEnabled = true` (`AGENTSCOPE_SCAFFOLDING_AUTO_ZPD_PROBE_ENABLED`).
  - `AclSafeRedisScaffoldStateStore`:
    - `saveRecentFeynmanGaps(String userId, String topic, List<String> missingTripleKeys)` -> single-key `SET EX 7200` on `slp:as:scaf:feynman-gap:{userId}` (or `DEL` when empty)
    - `loadRecentFeynmanGaps(String userId) -> List<String>` -> single-key `GET` + memory fallback
  - `MetacognitiveScaffoldModels.MetacognitiveScaffoldView` extended with `@JsonInclude(NON_NULL)` fields:
    `String pedagogicalMove`, `String pedagogicalMoveLabel`, `Double understandingScore`, `Double interactionLoadScore`, `Integer probeTurnCount`, `Integer maxProbeTurns`, `String targetLinkHint`, `List<String> quickReplyChips`, `Boolean canBailoutToExplain`, `Boolean selfBridgedThisTurn` (preserving 6-arg and 8-arg constructors).
  - `AgentObservabilityModels.ScaffoldingMetrics` extended with:
    `Map<String, Long> pedagogicalMoves`, `long selfBridgedLoops`, `long budgetBailoutLoops`, `long userDirectSkipLoops`, `double selfBridgedRate`, `double avgTurnsToConvergence` (preserving 6-arg and 11-arg constructors).

- [ ] **Step 1: Write failing tests in `PedagogicalMovePolicyTest.java` and `AgentObservabilityStoreTest.java`**

Pin 8 behaviors in `PedagogicalMovePolicyTest`:
1. `routesZpdLearnerWithMissingBridgeLinkToTargetedSingleQuestionProbe`: with `YELLOW` `LearnerScaffoldSignal` ($\theta = 0.52$) asking `"为什么两阶段锁能保证可串行化但还会死锁？"` (mentioning isolated `"两阶段锁"`), selects `TARGETED_LINK_PROBE`, `probeTurnCount == 1`, `canBailoutToExplain == true`, `quickReplyChips` non-empty (`<= 3`), and `targetLinkHint` free of the unmentioned object literal.
2. `enforcesTwoTurnBudgetBailoutForConceptProbing`: after 2 consecutive `TARGETED_LINK_PROBE`/`CONTRASTIVE_CHOICE_HINT` turns without full link verification (`!automationBiasGuarded`), turn 3 selects `BUDGET_BAILOUT_EXPLAIN` (`stage == FADED`, `canBailoutToExplain == false`, resets `probeTurnCount == 0`).
3. `preservesObjectiveQuestionAntiCheatWithoutLeakingOptionOnBailout`: when `automationBiasGuarded == true` (pasted `A./B./C./D.` question), turn 3 stall or `pedagogicalOverride = "DIRECT_EXPLAIN"` stays guarded (`ADJUSTING` or principle-only constraint explicitly forbidding option letter disclosure) and existing `AdaptiveMetacognitiveScaffoldPolicyTest` 4-turn cycle remains untouched.
4. `resetsProbeAndStallCountersOnMidSessionTopicSwitchWhileKeepingUserSkipPreference`: after 1 probe + 1 skip (`userDirectSkipCount == 1`) on `"两阶段锁"`, asking about `"红黑树"` resets `probeTurnCount` and `stallCount` for the new entity while carrying `userDirectSkipCount == 1` into $L$.
5. `userDirectExplainOverrideTriggersImmediateExplanationAndRaisesSessionFriction`: sending `pedagogicalOverride = "DIRECT_EXPLAIN"` during an active probe immediately transitions to `BUDGET_BAILOUT_EXPLAIN` (`stage == FADED`), increments `userDirectSkipCount`, and suppresses auto-ZPD probing on the next borderline query.
6. `emptyUnderstoodClaimFadesWithoutCountingSelfBridgedLoop`: replying `"我已理解，请给出完整总结"` with zero newly verified triples fades (`FADED`, `DIRECT_EXPLAIN`) with `selfBridgedThisTurn == false`, whereas replying with the verified triple link sets `selfBridgedThisTurn == true`.
7. `bridgesFeynmanMissingTriplesIntoSubsequentTutorTurnAndClearsOnCompletion`: `AclSafeRedisScaffoldStateStore.saveRecentFeynmanGaps("42", "事务隔离", List.of("可重复读|结合next-key lock抑制|当前读幻读"))` causes the next tutor turn on matching triples to target that exact missing triple (and ignores it on unrelated TCP triples), using only `GET` / `SET EX` / `DEL`.
8. `observabilityTracksFiveMovesSelfBridgedRateAndBackwardCompatibleJson`: in `AgentObservabilityStoreTest`, verify `pedagogicalMoves`, `selfBridgedLoops`, `budgetBailoutLoops`, `userDirectSkipLoops`, `selfBridgedRate`, and `avgTurnsToConvergence` aggregate accurately and legacy JSON without new fields deserializes cleanly.

- [ ] **Step 2: Run targeted `ai-service` tests to confirm failure**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common,ai-service test "-Dtest=PedagogicalMovePolicyTest,AgentObservabilityStoreTest"
```
Expected: FAIL (missing `PedagogicalMovePolicy` fields/methods).

- [ ] **Step 3: Implement DTO, store, policy, Feynman gap hook, orchestrator wiring, and observability**

- In `AnswerRequest.java`: add 11th field `@Size(max = 32) String pedagogicalOverride`; normalize valid values (`"AUTO"`, `"DIRECT_EXPLAIN"`, `"TARGETED_PROBE"`, `"FIXED_PROBING"` internal-only; unknown values normalized to `null`); keep all existing constructors delegating with `null`.
- In `AgentScopeProperties.Scaffolding` and `application.yml`: add `maxProbeTurns` (default `2`, clamped `1..5`) and `autoZpdProbeEnabled` (default `true`, `${AGENTSCOPE_SCAFFOLDING_MAX_PROBE_TURNS:2}` and `${AGENTSCOPE_SCAFFOLDING_AUTO_ZPD_PROBE_ENABLED:true}`).
- In `MetacognitiveScaffoldModels.java` & `AclSafeRedisScaffoldStateStore.java`: extend `ScaffoldSessionState` (`@JsonIgnoreProperties(ignoreUnknown = true)`, preserving 7-arg constructor) with `probeTurnCount`, `userDirectSkipCount`, `pendingTargetLinkKey`, `verifiedLinkKeys`, `lastPedagogicalMove`; add `saveRecentFeynmanGaps` / `loadRecentFeynmanGaps` under key prefix `<keyPrefix>:ams:feynman-gap:<userId>` (2h TTL, single-key `GET`/`SET EX`/`DEL` + `ReentrantLock` LRU fallback).
- In `FeynmanEvaluationService.java`: when `normUser` is not `"__anon__"` and `stateStore` / `scaffoldStateStore` (injected via optional `@Autowired(required = false)` setter or constructor provider so existing constructors stay 100% intact) is available, call `saveRecentFeynmanGaps` with `evaluated.missingTriples()` keys (or empty list to `DEL` when `Boolean.TRUE.equals(evaluated.sessionCompleted())`).
- In `AdaptiveMetacognitiveScaffoldPolicy.java`: implement the 7-priority deterministic router from Spec §4.2.1–§4.2.2, preserving exact legacy behavior when `signal == null && !isSocraticGuidanceTurn && !automationBias && request.pedagogicalOverride() == null` so all existing integration tests remain 100% green.
- In `TutorAgentOrchestrator.java`: load `feynmanGaps` from `AclSafeRedisScaffoldStateStore` when evaluating non-exempt turns and pass into `scaffoldPolicy.evaluate(...)`.
- In `AgentObservabilityModels.java` & `AgentObservabilityStore.java`: aggregate `pedagogicalMoves`, `selfBridgedLoops`, `budgetBailoutLoops`, `userDirectSkipLoops`, `selfBridgedRate`, and `avgTurnsToConvergence`.

- [ ] **Step 4: Run `AdaptiveMetacognitiveScaffoldPolicyTest`, `PedagogicalMovePolicyTest`, and `AgentObservabilityStoreTest`**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common,ai-service test "-Dtest=AdaptiveMetacognitiveScaffoldPolicyTest,PedagogicalMovePolicyTest,AgentObservabilityStoreTest,FeynmanEvaluationServiceTest"
```
Expected: PASS (0 failures, including 100% green existing tests).

- [ ] **Step 5: Commit Task 2**

```powershell
git add backend/ai-service/; git diff --cached --check; git commit -m "feat(ai): implement 5-move EAPD state machine, 2-turn bailout, Feynman gap bridge, and metrics"
```

---

### Task 3: Isolated Three-Arm Pedagogical Strategy Comparison Endpoint (`ai-service`)

**Files:**
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerPreparationCoordinator.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerComparisonCoordinator.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/AiController.java`
- Create: `backend/ai-service/src/test/java/edu/wfust/learning/ai/PedagogicalStrategyComparisonTest.java`

**Interfaces:**
- Consumes: `UnderstandingEvidenceAssessor`, `PedagogicalModels`, `QaMode.HYBRID_KG_PASSAGE`, `BulkheadDomain.COMPARE_EXPERIMENT`.
- Produces:
  - `POST /api/ai/compare/pedagogical-strategy` (`@PreAuthorize("hasRole('ADMIN') or hasAuthority('INTERNAL_EXPERIMENT_CALL')")`, body `CompareMatrixRequest(question)`) returning exactly 3 `AnswerResponse` items with `experimentType = "PEDAGOGICAL_STRATEGY"`, `mode = QaMode.HYBRID_KG_PASSAGE`, and `resultKey` in exact order:
    1. `"STRATEGY_ALWAYS_DIRECT"`
    2. `"STRATEGY_FIXED_PROBING"`
    3. `"STRATEGY_EVIDENCE_ADAPTIVE"`

- [ ] **Step 1: Write failing unit tests in `PedagogicalStrategyComparisonTest.java`**

Assert 4 invariants:
1. `comparePedagogicalStrategySharesOneRetrievalSnapshotAcrossThreeArms`: calls `PythonKnowledgeClient` once, returns 3 results tagged `experimentType = "PEDAGOGICAL_STRATEGY"` and `resultKey = STRATEGY_ALWAYS_DIRECT / STRATEGY_FIXED_PROBING / STRATEGY_EVIDENCE_ADAPTIVE`, without modifying `QaMode` enum values or `compare` / `compareLiterature` outputs.
2. `adaptiveArmRoutesPartialMissingLinkCaseToTargetedProbeAndRepeatedStallCaseToDirectBailout`:
   - For a partial-understanding query (`"我知道两阶段锁有加锁和解锁两个阶段，但它和冲突可串行化是怎么关联起来的？"`), adaptive arm prompt contains single-link probing guidance while `ALWAYS_DIRECT` requests direct explanation;
   - For a repeated-stall high-load query (`"我已经卡住两次了还是不会推导死锁条件，别再追问我了，请直接帮我理清"`), adaptive arm bails out to direct explanation while `FIXED_PROBING` still forces Socratic questioning.
3. `sanitizesReturnedPromptOrNeverExposesRankedInternalPromptMarkers`: returned `AnswerResponse` objects pass `ComplianceGuardTest` boundaries and propagate retrieval `503` failures honestly across all 3 arms when `PythonKnowledgeClient` fails.

- [ ] **Step 2: Run `PedagogicalStrategyComparisonTest` to verify failure**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common,ai-service test "-Dtest=PedagogicalStrategyComparisonTest"
```
Expected: FAIL (`comparePedagogicalStrategy` undefined).

- [ ] **Step 3: Implement `comparePedagogicalStrategy` across `AnswerPreparationCoordinator`, `AnswerComparisonCoordinator`, `AnswerService`, and `AiController`**

- In `AnswerPreparationCoordinator.java`: add package-private `prepareWithPedagogicalInstruction(AnswerRequest request, AnswerSnapshot snapshot, String comparisonId, String strategyInstruction)` appending the arm's pedagogical instruction cleanly to the `HYBRID_KG_PASSAGE` prompt while keeping `AnswerResponse.prompt()` sanitized (store only the clean question + evidence summary without internal instruction templates).
- In `AnswerComparisonCoordinator.java`: implement `comparePedagogicalStrategy(String question, Runnable requireConfigured)`:
  - Retrieve one `AnswerSnapshot` via `preparation.retrieveSnapshot(question, false)`.
  - Convert `snapshot.knowledge().triples()` into `List<EvidenceTripleInput>` and run `UnderstandingEvidenceAssessor.assess(...)` + stall/mastery cue detection on `question` to determine the adaptive arm's move (`TARGETED_LINK_PROBE`, `CONTRASTIVE_CHOICE_HINT`, `BUDGET_BAILOUT_EXPLAIN`, or `DIRECT_EXPLAIN`).
  - Submit the 3 arms in parallel on `comparisons`, tagging each result with `experimentType = "PEDAGOGICAL_STRATEGY"` and `resultKey` (`STRATEGY_ALWAYS_DIRECT`, `STRATEGY_FIXED_PROBING`, `STRATEGY_EVIDENCE_ADAPTIVE`), plus `modelVariant` carrying the resolved adaptive move code (e.g. `"DIRECT_EXPLAIN"`, `"FIXED_TARGETED_PROBE"`, `"ADAPTIVE:" + adaptiveMove.name()`) so `learning-service` can audit actual strategy execution deterministically.
- In `AnswerService.java` & `AiController.java`: expose `comparePedagogicalStrategy(String question)` guarded by `BulkheadDomain.COMPARE_EXPERIMENT` and `@PostMapping("/compare/pedagogical-strategy")`.

- [ ] **Step 4: Run all `ai-service` tests**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common,ai-service test
```
Expected: PASS (all existing 285 + new tests green, 0 failures, including `ComplianceGuardTest`).

- [ ] **Step 5: Commit Task 3**

```powershell
git add backend/ai-service/; git diff --cached --check; git commit -m "feat(ai): add isolated three-arm pedagogical strategy comparison endpoint"
```

---

### Task 4: Dual-Track Pedagogical Experiments, Zero-DDL Type Codec & Student Blinding (`learning-service`)

**Files:**
- Create: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experimenttask/ExperimentTaskTypeCodec.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experimenttask/ExperimentTaskService.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/ExperimentAssignmentMapper.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/FixedExperimentSuite.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/FixedExperimentSuiteController.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/AiComparisonClient.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/ExperimentMetrics.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/ExperimentExport.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/AiExperimentController.java`
- Create: `backend/learning-service/src/test/java/edu/wfust/learning/platform/experiment/PedagogicalStrategyExperimentTest.java`

**Interfaces:**
- Consumes: `POST /api/ai/compare/pedagogical-strategy` from Task 3, `UnderstandingEvidenceAssessor` & `PedagogicalModels` from Task 1.
- Produces:
  - `ExperimentTaskTypeCodec`:
    - `SENTINEL_PREFIX = "__EXP_TYPE__:"`
    - `physicalColumnType(String logicalType) -> String` (`"QWEN_MATRIX"` -> `"QWEN_MATRIX"`, `"METHODS"` / `"KG_LITERATURE"` / `"PEDAGOGICAL_STRATEGY"` -> `"METHODS"`)
    - `encodeEntitiesWithType(String logicalType, List<String> entities) -> List<String>`
    - `resolveLogicalType(String dbType, List<String> rawEntities) -> String`
    - `stripTypeSentinel(List<String> rawEntities) -> List<String>`
  - `FixedExperimentSuite.PEDAGOGICAL_SUITE_VERSION = "2026.3"` & `getPedagogicalStrategySuite()` returning 6 multi-state cases (`CaseItem` extended with `String learnerScenarioState` and `String expectedPedagogicalMove`, preserving 4-arg and 5-arg constructors).
  - `ExperimentTaskService.AssignedRunSpec` extended with `String assignedConditionKey` (preserving 7-arg constructor).
  - `ExperimentMetrics.Scores` extended with 4 trailing fields: `String detectedPedagogicalMove`, `Double strategyFitScore`, `Double linkGuidancePrecision`, `Double estimatedInteractionTurns` (preserving 5/9/15-arg constructors; `null` for non-`PEDAGOGICAL_STRATEGY` runs), and `ExperimentExport.HEADERS` appending those 4 columns.

- [ ] **Step 1: Write failing tests in `PedagogicalStrategyExperimentTest.java`**

Cover 5 critical checks:
1. `codecPersistsPedagogicalStrategyAndKgLiteratureAgainstRealV14CheckConstraintWithoutSentinelLeak`: run against H2 MySQL mode executing the real `V14__experiment_task_management.sql` `CHECK (experiment_type IN ('METHODS', 'QWEN_MATRIX'))` DDL; create a `PEDAGOGICAL_STRATEGY` task with `expectedEntities = List.of("两阶段锁", "冲突可串行化")`, assign a student to group `conditionKey = "STRATEGY_EVIDENCE_ADAPTIVE"`, and verify `listTasks()`, `studentAssignments()`, and `getAssignedRunSpec()` all return `experimentType == "PEDAGOGICAL_STRATEGY"`, `expectedEntities == List.of("两阶段锁", "冲突可串行化")` (0 sentinel leakage!), and `assignedConditionKey == "STRATEGY_EVIDENCE_ADAPTIVE"`.
2. `fixedSuiteReturnsVersion2026_3WithSixBalancedLearnerStateCases`: `GET /api/admin/experiments/fixed-suite?experimentType=PEDAGOGICAL_STRATEGY` returns `suiteVersion == "2026.3"` and 6 cases spanning `PARTIAL_MISSING_LINK` (2), `REPEATED_STALL_HIGH_LOAD` (2), and `VERIFIED_MASTERY` (2).
3. `rejectsIncludeAblationsTrueForPedagogicalStrategy`: both `ExperimentTaskService.createTask` and `AiExperimentController.run` reject `PEDAGOGICAL_STRATEGY` + `includeAblations=true` with `400 BAD_REQUEST`.
4. `blindsStudentRunToAssignedSingleArmWhileReturningAllThreeArmsToAdmin`: when an `ADMIN` runs `PEDAGOGICAL_STRATEGY`, `ExperimentView.results()` has 3 arms; when a `STUDENT` assigned to `STRATEGY_FIXED_PROBING` runs `taskId`, `ExperimentView.results()` contains only the 1 `STRATEGY_FIXED_PROBING` arm so `STRATEGY_ALWAYS_DIRECT`'s full answer is never leaked across groups.
5. `evaluatesPedagogicalFitPrecisionAndTurnCostAndExportsCsvColumns`: verifies `ExperimentMetrics.evaluatePedagogicalArm(...)` scores adaptive probing `strategyFitScore == 1.0` / `estimatedInteractionTurns == 2.0` on `PARTIAL_MISSING_LINK` (while direct spoiler gets `strategyFitScore == 0.0`) and scores adaptive bailout `strategyFitScore == 1.0` / `estimatedInteractionTurns == 1.0` on `REPEATED_STALL_HIGH_LOAD` (while fixed probing gets `strategyFitScore == 0.0` / `estimatedInteractionTurns >= 3.5`), and `ExperimentExport.csv(...)` includes the 4 new columns.

- [ ] **Step 2: Run `PedagogicalStrategyExperimentTest` to verify failure**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common,learning-service test "-Dtest=PedagogicalStrategyExperimentTest"
```
Expected: FAIL (`ExperimentTaskTypeCodec` and new methods undefined).

- [ ] **Step 3: Implement `ExperimentTaskTypeCodec`, 2026.3 suite, comparison client, metrics, export, and student blinding**

- Implement `ExperimentTaskTypeCodec.java` and wire it in `ExperimentTaskService` (`createTask`, `view`, `getAssignedRunSpec`, `studentAssignmentView`) and `ExperimentAssignmentMapper.findForUser` (add `t.expected_entities_json AS expectedEntitiesJson` to `AssignmentRow`, keeping backward-compatible constructor overload on `AssignmentRow`). Validate allowed `experimentType` in `Set.of("METHODS", "QWEN_MATRIX", "KG_LITERATURE", "PEDAGOGICAL_STRATEGY")` and reject `PEDAGOGICAL_STRATEGY` + `includeAblations == true` with `400`.
- In `FixedExperimentSuite.java` & `FixedExperimentSuiteController.java`: add `PEDAGOGICAL_SUITE_VERSION = "2026.3"` with 6 structured cases across Software Engineering, Database Transactions, Operating Systems, and Computer Networks.
- In `AiComparisonClient.java`: add `comparePedagogicalStrategy(String question, String authorization)` calling `/api/ai/compare/pedagogical-strategy` and validating `result.size() == 3`.
- In `ExperimentMetrics.java` & `ExperimentExport.java`: add the 4 trailing fields on `Scores` (preserving 5/9/15-arg constructors), implement deterministic `evaluatePedagogicalStrategy(question, answer, modeKey, modelVariant, reference, entities, triples)`, and append the 4 CSV/JSON export fields.
- In `AiExperimentController.java`: accept `"PEDAGOGICAL_STRATEGY"`, invoke `ai.comparePedagogicalStrategy`, compute pedagogical metrics per arm, and when `!isAdmin && "PEDAGOGICAL_STRATEGY".equals(experimentType)` with a matching `spec.assignedConditionKey()`, filter `results` and `perMode` to only that assigned arm before returning/saving the student's run view.

- [ ] **Step 4: Run full `learning-service` and `learning-gateway` test suites**

Run:
```powershell
$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml -pl learning-common,learning-service,learning-gateway test "-Dsurefire.failIfNoSpecifiedTests=false"
```
Expected: PASS (all existing `327 + 13` tests + 5 new tests green, 0 failures, Flyway still strictly 24 scripts).

- [ ] **Step 5: Commit Task 4**

```powershell
git add backend/learning-service/; git diff --cached --check; git commit -m "feat(learning): add pedagogical strategy 3-arm experiments, zero-DDL task codec, and student blinding"
```

---

### Task 5: Frontend `/tutor` Mixed-Initiative Bar, Trace Transparency & Observability UI (`frontend/`)

**Files:**
- Modify: `frontend/src/api/types.ts`
- Modify: `frontend/src/domain/tutorChat.ts`
- Modify: `frontend/src/components/TutorAnswerCard.vue`
- Modify: `frontend/src/components/TutorMessageList.vue`
- Modify: `frontend/src/components/TutorAgentTracePanel.vue`
- Modify: `frontend/src/views/TutorView.vue`
- Modify: `frontend/src/views/AdminAgentObservabilityView.vue`
- Modify: `frontend/src/components/TutorAnswerCard.test.ts`
- Modify: `frontend/src/components/TutorAgentTracePanel.test.ts`
- Modify: `frontend/src/views/TutorView.test.ts`
- Modify: `frontend/src/views/AdminAgentObservabilityView.test.ts`

**Interfaces:**
- Consumes: `AnswerRequest.pedagogicalOverride`, `MetacognitiveScaffoldView` new fields, and `ScaffoldingMetrics` new fields from Task 2.
- Produces:
  - `PedagogicalMoveCode = 'DIRECT_EXPLAIN' | 'FOUNDATION_EXPLAIN_THEN_CHECK' | 'TARGETED_LINK_PROBE' | 'CONTRASTIVE_CHOICE_HINT' | 'BUDGET_BAILOUT_EXPLAIN'`
  - `PedagogicalOverrideMode = 'AUTO' | 'DIRECT_EXPLAIN' | 'TARGETED_PROBE'`
  - `TutorAnswerCard` emits: `'bailout-explain': []`, `'prefill-reply': [text: string]`, `'probe-missing-link': []` and prop `interactionBusy?: boolean`

- [ ] **Step 1: Write failing Vitest cases in `TutorAnswerCard.test.ts`, `TutorAgentTracePanel.test.ts`, `TutorView.test.ts`, and `AdminAgentObservabilityView.test.ts`**

Assert:
1. `TutorAnswerCard.test.ts`:
   - When `metacognitiveScaffold` has `pedagogicalMove: 'TARGETED_LINK_PROBE'`, `probeTurnCount: 1`, `maxProbeTurns: 2`, `targetLinkHint: '「两阶段锁」与关联概念之间的「约束机制」联系'`, `quickReplyChips: ['我认为是围绕加锁与解锁阶段…']`, `canBailoutToExplain: true`, renders `[data-testid="tutor-mixed-initiative-bar"]`, budget badge `1/2`, quick chip emitting `prefill-reply`, and `[data-testid="tutor-bailout-explain-btn"]` emitting `bailout-explain`; when `interactionBusy === true`, both buttons are `disabled`.
   - When `selfBridgedThisTurn: true`, renders `[data-testid="tutor-self-bridged-badge"]`; when `!canBailoutToExplain` and `triples.length >= 2`, renders `[data-testid="tutor-probe-link-btn"]` emitting `probe-missing-link`.
2. `TutorAgentTracePanel.test.ts`: displays `pedagogicalMoveLabel`, formatted `understandingScore` (`U`), and `interactionLoadScore` (`L`) chip without any banned prompt wording.
3. `TutorView.test.ts`: clicking `[data-testid="tutor-bailout-explain-btn"]` dispatches stream ask with `pedagogicalOverride: 'DIRECT_EXPLAIN'`; firing `window.dispatchEvent(new Event('session:changed'))` clears any pending prefill/override state.
4. `AdminAgentObservabilityView.test.ts`: renders the 5-move pedagogical distribution bars, `selfBridgedRate`, `avgTurnsToConvergence`, and `budgetBailoutLoops` / `userDirectSkipLoops`, while remaining error-free on legacy snapshots missing those fields.

- [ ] **Step 2: Run targeted Vitest files to verify failure**

Run in `d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\frontend`:
```powershell
npx vitest run src/components/TutorAnswerCard.test.ts src/components/TutorAgentTracePanel.test.ts src/views/TutorView.test.ts src/views/AdminAgentObservabilityView.test.ts
```
Expected: FAIL (missing `tutor-mixed-initiative-bar` and observability elements).

- [ ] **Step 3: Implement mixed-initiative UI, trace chips, `TutorView` handlers, and observability bars**

- Update `frontend/src/api/types.ts` & `frontend/src/domain/tutorChat.ts` to carry `pedagogicalOverride` on ask requests and all new `MetacognitiveScaffoldInfo` / `AgentObservabilityScaffolding` fields on SSE `scaffold_state` and `done`.
- In `TutorAnswerCard.vue` & `TutorMessageList.vue`: add single-layer `.tutor-mixed-initiative-bar` using semantic CSS tokens (`var(--surface-muted)`, `var(--border-subtle)`, `color-mix(in srgb, ...)` — zero `#hex`, zero `!important`, font sizes `12px`/`13px` only), disabling actions when `interactionBusy` is true.
- In `TutorAgentTracePanel.vue`: add compact `pedagogicalMoveLabel` + `理解证据 U` / `交互负荷 L` chips.
- In `TutorView.vue`: wire `@bailout-explain` (resends focused question with `pedagogicalOverride: 'DIRECT_EXPLAIN'`), `@probe-missing-link` (sends with `pedagogicalOverride: 'TARGETED_PROBE'`), `@prefill-reply` (sets composer `question` text and focuses textarea), and reset on `session:changed`.
- In `AdminAgentObservabilityView.vue`: extend the scaffolding panel with 5-move distribution bars and `平均收敛轮次` / `知识联系自主补齐率` / `预算熔断与跳过` KPI chips (`min-width: 0` responsive grid, 0 horizontal overflow).

- [ ] **Step 4: Run targeted Vitest + `design-system-contract` + `compliance-guard` + `scan-vue-classes`**

Run in `d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\frontend`:
```powershell
npx vitest run src/components/TutorAnswerCard.test.ts src/components/TutorAgentTracePanel.test.ts src/views/TutorView.test.ts src/views/AdminAgentObservabilityView.test.ts tests/design-system-contract.test.ts tests/compliance-guard.test.ts; node scripts/scan-vue-classes.mjs --check
```
Expected: PASS (0 failures, `0 missing classes`).

- [ ] **Step 5: Commit Task 5**

```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform"; git add frontend/; git diff --cached --check; git commit -m "feat(frontend): add EAPD mixed-initiative tutor controls and 5-move observability metrics"
```

---

### Task 6: Three-Arm Pedagogical Experiment UI, Deploy Alignment, Docs & Full Final Gates

**Files:**
- Modify: `frontend/src/domain/experimentComparisonCharts.ts`
- Modify: `frontend/src/domain/experimentExport.ts`
- Modify: `frontend/src/components/ExperimentResultGrid.vue`
- Modify: `frontend/src/components/ExperimentComparisonCharts.vue`
- Modify: `frontend/src/views/ExperimentsView.vue`
- Modify: `frontend/src/views/ExperimentTaskAdminView.vue`
- Modify: `frontend/src/views/ExperimentsView.test.ts`
- Modify: `frontend/src/views/ExperimentTaskAdminView.test.ts`
- Modify: `frontend/src/components/ExperimentResultGrid.test.ts`
- Modify: `frontend/src/domain/experimentComparisonCharts.test.ts`
- Modify: `frontend/src/domain/experimentExport.test.ts`
- Modify: `frontend/tests/compliance-guard.test.ts`
- Modify: `frontend/scripts/authenticated-ui-smoke.mjs`
- Modify: `deploy/compose.server.yml`
- Modify: `deploy/compose.intranet.yml`
- Modify: `deploy/.env.server.example`
- Modify: `deploy/.env.intranet.example`
- Modify: `README.md`, `docs/api.md`, `docs/ui-design.md`, `docs/test-report.md`, `docs/功能扩展清单.md`, `docs/development/continuation-ledger.md`, `docs/毕业设计工程验收报告.md`, `docs/答辩现场演示剧本与故障应急清单.md`

**Interfaces:**
- Consumes: `PEDAGOGICAL_STRATEGY` API, `2026.3` fixed suite, and 4 new `Scores` fields from Task 3 & Task 4.
- Produces: Complete `PEDAGOGICAL_STRATEGY` experiment & task admin UI, aligned Docker Compose configs, Playwright dual-viewport coverage, and synchronized V24 final documentation.

- [ ] **Step 1: Write failing Vitest cases for `PEDAGOGICAL_STRATEGY` across experiment views, grid, charts, and export**

Assert:
1. `ExperimentsView.test.ts`: switching to `[data-testid="exp-type-pedagogical"]` (`PEDAGOGICAL_STRATEGY`) loads `fixed-suite?experimentType=PEDAGOGICAL_STRATEGY` (`2026.3`), displays learner scenario badges (`半懂漏边` / `连续卡壳` / `掌握确认`), disables `includeAblations`, and submits `experimentType: 'PEDAGOGICAL_STRATEGY'`.
2. `ExperimentResultGrid.test.ts` & `experimentComparisonCharts.test.ts` & `experimentExport.test.ts`: renders human labels for `STRATEGY_ALWAYS_DIRECT` (`固定直接解释`), `STRATEGY_FIXED_PROBING` (`固定持续追问`), `STRATEGY_EVIDENCE_ADAPTIVE` (`理解证据自适应`), displays `策略适配度`, `联系聚焦度`, and `预估交互轮次`, preserves all 4 `compliance-guard` assertions on `ExperimentResultGrid.vue`, and exports the 4 new CSV/JSON fields.
3. `ExperimentTaskAdminView.test.ts`: allows selecting `PEDAGOGICAL_STRATEGY`, forces `includeAblations = false`, and offers quick condition presets for the 3 pedagogical arms.

- [ ] **Step 2: Run targeted experiment Vitest suite to verify failure**

Run in `d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\frontend`:
```powershell
npx vitest run src/views/ExperimentsView.test.ts src/views/ExperimentTaskAdminView.test.ts src/components/ExperimentResultGrid.test.ts src/domain/experimentComparisonCharts.test.ts src/domain/experimentExport.test.ts
```
Expected: FAIL (`PEDAGOGICAL_STRATEGY` option and metrics not yet rendered).

- [ ] **Step 3: Implement `PEDAGOGICAL_STRATEGY` frontend views, Playwright smoke extensions, and `deploy/` env alignment**

- Update `ExperimentsView.vue`, `ExperimentResultGrid.vue` (keeping `result.error ? '失败' : '成功'`, `v-else class="compare-answer"`, `result.mode !== 'RANKED'`, `!isRankedMode(result.mode, result.resultKey)` untouched!), `ExperimentComparisonCharts.vue`, `experimentComparisonCharts.ts`, `experimentExport.ts`, and `ExperimentTaskAdminView.vue`.
- Extend `frontend/tests/compliance-guard.test.ts` to verify EAPD views contain 0 banned phrases.
- Extend `frontend/scripts/authenticated-ui-smoke.mjs` (`1440×900` & `1280×800`) to assert `/tutor` mixed-initiative bar + bailout button, `/admin/experiments` `PEDAGOGICAL_STRATEGY` 3-arm cards, and `/admin/experiments?tab=agent-observability` 5-move distribution with `0` horizontal overflow.
- Add `AGENTSCOPE_SCAFFOLDING_MAX_PROBE_TURNS` (`2`) and `AGENTSCOPE_SCAFFOLDING_AUTO_ZPD_PROBE_ENABLED` (`true`) to `deploy/compose.server.yml`, `deploy/compose.intranet.yml`, `deploy/.env.server.example`, and `deploy/.env.intranet.example`.

- [ ] **Step 4: Run full hard verification gates (Backend 4 modules + Bridge + Full Vitest + Static/Build + Full Playwright + Dual Compose)**

Run sequentially in PowerShell 5.1 and record exact untruncated counts:
1. Backend 4 modules (Temurin JDK 21):
   `$env:JAVA_HOME="D:\develop\Java\temurin-21\jdk-21.0.13+9"; $env:PATH="$env:JAVA_HOME\bin;$env:PATH"; mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` -> expect **`> 636` passed, 0 failures / 0 errors**.
2. Python Bridge:
   `Set-Location python-knowledge-bridge; .\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v; Set-Location ..` -> expect **`40/40` passed**.
3. Frontend static, build, and full Vitest:
   `Set-Location frontend; node scripts/scan-vue-classes.mjs --check; npm run build; npx vitest run --maxWorkers=2; Set-Location ..` -> expect **`0 missing classes`, `0 error / 0 chunk warning`, `132` files / `> 599` tests passed**; `git grep -n "!important" frontend/src/` -> **0 hits**.
4. Full Playwright dual-viewport smoke + immediate visual directory cleanup:
   `Set-Location frontend; node scripts/authenticated-ui-smoke.mjs; Remove-Item -Recurse -Force .\.ui-visual-review; Set-Location ..` -> expect **`>= 238/238` passed, 0 failures**, and `.ui-visual-review` deleted.
5. Dual Docker Compose validation:
   `docker compose -f deploy/compose.server.yml --env-file deploy/.env.server.example config --quiet` (exit `0`) and `docker compose -f deploy/compose.intranet.yml --env-file deploy/.env.intranet.example config --quiet` (exit `0`).

- [ ] **Step 5: Commit frontend + deploy changes, then synchronize all 8 core docs and run final hygiene checks**

1. Commit frontend & deploy:
   ```powershell
   git add frontend/ deploy/; git diff --cached --check; git commit -m "feat(experiment): add 3-arm pedagogical strategy UI, smoke coverage, and deploy env alignment"
   ```
2. Update `README.md`, `docs/api.md`, `docs/ui-design.md`, `docs/test-report.md`, `docs/功能扩展清单.md`, `docs/development/continuation-ledger.md`, `docs/毕业设计工程验收报告.md`, and `docs/答辩现场演示剧本与故障应急清单.md` with exact verified numbers from Step 4.
3. Commit docs and run final clean-HEAD checks:
   ```powershell
   git add README.md docs/; git diff --cached --check; git commit -m "docs: align EAPD evidence-adaptive pedagogical dialogue and 3-arm experiments in final V24 docs"
   ```
4. Re-verify `npx vitest run tests/compliance-guard.test.ts` (`6+/6+` passed), Flyway count == `24`, `SM-2` grep across docs == `0` hits, `git diff --check master..HEAD` exit `0`, and `git status -sb` completely clean (do NOT merge to `master` or push until user review).
