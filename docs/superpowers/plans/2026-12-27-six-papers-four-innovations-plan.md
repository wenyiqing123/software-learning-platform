# Six-Paper Four-Innovations Closure Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在零新增 Flyway 迁移（维持 V24）与单键 Redis ACL 约束下，全栈落地六篇顶会顶刊文献驱动的四项闭环能力：`JOL` 学习判断校准微测（F1）、逆向费曼“给迷糊学伴挑错”可教智能体（F2）、HippoRAG 式轻量 `PPR + BM25 + RRF` 多跳检索与向量缓存（F3）、以及 PPT 建课 `Space 3` 跨图谱先修环路检测与同义实体消歧（F4）。

**Architecture:** 将全部确定性数学/图论内核下沉至无外部依赖的 `learning-common`（纯 JDK 21）与 `python-knowledge-bridge`（纯 Python 标准库 + 既有 NumPy/PyTorch），在 `ai-service` 通过 `ROLE_STUDENT` / `X-Internal-Token` 受控接口与单键 `AgentStateStore` / `AclSafeRedisScaffoldStateStore` 衔接，前端复用既有设计令牌、确定性三元组出题底座与单层学术卡片完成交互闭环。

**Tech Stack:** Temurin JDK 21, Spring Boot 4.1.2, AgentScope Java 2.0.5, Python 3.11 FastAPI, NebulaGraph (`Space 3` 受控 / `Space 1&2` 只读), Vue 3.5 + TypeScript 5.9 + Vitest + Playwright.

**Spec:** `docs/superpowers/specs/2026-12-27-six-papers-four-innovations-design.md`

## Global Constraints

- **分支纪律**：从干净 `master`（`dac20a5`）切出独立分支 `feat/six-papers-four-innovations`；严禁直接改动 `master`，未经用户明确指令严禁执行 `git push`。
- **数据库迁移红线**：`backend/learning-service/src/main/resources/db/migration/*.sql` 严格维持 **24** 个脚本（`V24`，**0 新增迁移**），且 `learning-service` 业务代码保持零破坏。
- **Redis ACL 红线**：全仓生产 Redis 访问仅允许单键 `GET`、`SET EX`、`SET NX EX`、`DEL`、`PING`（严禁 `MGET`/`INCR`/`HSET`/`RPUSH`/`SCAN`/`KEYS`/`EVAL`），所有缓存均具备内存降级。
- **图空间与科研隔离红线**：外部 `Mecha-QA` 源码、模型权重及 NebulaGraph `Space 1` / `Space 2` 严格只读；`PPR + BM25 + RRF` 仅在 `space_id >= 2 and top_k > 0` 时启用（`space_id == 1` 与 `top_k == 0` 100% 走原检索路径）；`/internal/knowledge/graph-snapshot` 仅放行 `spaceId == 3`（`1/2` 返回 `403`）且严禁经 `learning-gateway` 暴露；`/api/ai/compare*` 实验对照链路物理隔离。
- **防泄密与学术合规红线**：微测作答前及 `TuteeChallengeResponse` 中严禁返回 `groundTruthTriple`、`flawType`、标准答案或后台系统提示词；8 份核心文档中 `SM-2` 零命中；不将确定性规则表述为神经网络知识追踪。
- **前端设计系统红线**：保持学生 5 大导航与管理员 3 大工作台不变；`0 !important`、`0 missing classes`、`0 v-html`、`0 .vue <style> #hex`、`0 transition: all`、字号符合设计系统离散阶梯（最小 `12px`）、`npm run build` `0 error / 0 chunk warning`、双视口 `1440×900` & `1280×800` 浅/深双主题 `0` 横向溢出。
- **本机验证工具链**：Java 使用 `D:\develop\Java\temurin-21` 下 `jdk-21*`，PowerShell Maven `-D` 参数必须加双引号；Python Bridge 使用 `python-knowledge-bridge\.venv\Scripts\python.exe`。

## Review Focus

1. **`Space 1` 与 `topK=0` 基线零污染**：当 `space_id=1`、`top_k=0` 或零词元命中时，`KnowledgeService.retrieve` 绝不能混入 PPR 未激活噪声边，且 `FakeScorer.score(question, triples)` 双参测试桩必须无报错兼容（钉入 Task 1）。
2. **迷思注入与同子图真实边碰撞**：`KgMisconceptionInjector` 在构造邻接张冠李戴 `(A, P, O2)` 或方向反转 `(B, P, A)` 时，若该组合恰好也存在于输入真实三元组集中，必须跳过该候选改用下一策略，严禁把真实正确事实当成“破绽”考学生（钉入 Task 2）。
3. **跨图谱正逆先修谓词混合成环与存量脏环防死循环**：`CrossGraphTopologyAuditor` 必须同时将 `A 前置于 B` 与 `B 先修 A` / `B 基础是 A` 归一化为同向依赖 `A -> B`，且当存量图谱自身已含局部环时，有界 BFS（`maxDepth=6, maxVisited=500`）必须正常终止（钉入 Task 2）。
4. **学伴挑错答案防预言机与跨学生会话隔离**：`POST /api/ai/feynman/tutee/challenge` 序列化 JSON 严禁包含 `groundTruth` / `corruptedTriple` / `flawType`；学生 B 使用学生 A 的 `sessionId` 请求 `/tutee/verify` 必须返回 `404` / `400` 找不到本人挑战记录（钉入 Task 3）。
5. **微测模糊遮罩复位防卡死**：学生在 `TutorAnswerCard` 点选 JOL 把握度开启 `.is-jol-masked` 正文遮罩后，若未答题直接点“取消自测”或消息重跑/切换会话，遮罩必须立即自动解除，严禁残留模糊态（钉入 Task 5）。

---

### Task 1: Python Bridge 向量 LRU 缓存、`PPR + BM25 + RRF` 多跳检索与 `Space 3` 内部拓扑快照（F3 + F4 Bridge）

**Files:**
- Create: `python-knowledge-bridge/ppr_hybrid_ranker.py`
- Modify: `python-knowledge-bridge/config.py`
- Modify: `python-knowledge-bridge/models.py`
- Modify: `python-knowledge-bridge/scoring.py`
- Modify: `python-knowledge-bridge/service.py`
- Modify: `python-knowledge-bridge/app.py`
- Test: `python-knowledge-bridge/test_ppr_and_snapshot.py`

**Interfaces:**
- Consumes: `KnowledgeService._triple_catalog(space_id) -> List[List[str]]`, `_require_internal_token(request)`
- Produces:
  - `Settings.hybrid_ppr_enabled: bool` (`BRIDGE_HYBRID_PPR_ENABLED`, default `True`), `Settings.scoring_cache_size: int` (`BRIDGE_SCORING_CACHE_SIZE`, default `2048`)
  - `SemanticScorer.score(question: str, triples: Sequence[Sequence[str]], space_id: int = 0) -> List[float]` & `SemanticScorer.invalidate_space(space_id: Optional[int] = None) -> None`
  - `ppr_hybrid_ranker.PprHybridIndex(triples: Sequence[Sequence[str]])` with `.supplement_candidates(question, seed_entities, relation, max_add=24) -> List[List[str]]` and `.fuse_and_rank(question, seed_entities, candidate_triples, dense_scores, top_k) -> Tuple[List[List[str]], List[float]]`
  - `GraphSnapshotResponse(spaceId: int, entityCount: int, tripleCount: int, entities: List[str], triples: List[List[str]])`
  - `GET /internal/knowledge/graph-snapshot?spaceId=3` (`X-Internal-Token` required; `spaceId != 3` -> HTTP `403`)

- [ ] **Step 1: 切出独立分支并提交设计规范与本计划文档**

Run:
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform"
git checkout -b feat/six-papers-four-innovations
git add docs/superpowers/specs/2026-12-27-six-papers-four-innovations-design.md docs/superpowers/plans/2026-12-27-six-papers-four-innovations-plan.md
git diff --cached --check
git commit -m "docs(spec,plan): add six-paper four-innovations closure design and implementation plan"
```
Expected: 分支 `feat/six-papers-four-innovations` 创建并完成首笔 `docs(spec,plan)` 提交。

- [ ] **Step 2: 编写 `python-knowledge-bridge/test_ppr_and_snapshot.py` 失败单测**

覆盖以下 6 条精确断言：
1. `test_ppr_recovers_two_hop_bridge_triple_on_space3`：构造链 `需求规格说明 -> 导出 -> 等价类划分`、`等价类划分 -> 设计 -> 测试用例` 与 15 条挂在泛化大枢纽 `软件测试` 上的干扰边，查询 `"需求规格说明如何衔接测试用例"`（种子命中 `需求规格说明` 与 `测试用例`），`space_id=3, top_k=5` 时两条中间桥接边均进入 Top-5。
2. `test_space1_and_topk0_bypass_ppr_completely`：`space_id=1` 或 `top_k=0` 时结果顺序与分数同 `hybrid_ppr_enabled=False` 严格一致；零匹配查询不补入无关边。
3. `test_semantic_scorer_lru_cache_hits_and_space_invalidation`：Mock `_model.encode` 计数，连续两次对相同 4 条 `space_id=3` 三元组打分，第 2 次仅编码 `1` 条问题文本（三元组 0 重复编码）；调用 `invalidate_space(3)` 后重新编码，而 `space_id=2` 缓存不受影响。
4. `test_double_arg_fake_scorer_backward_compatibility`：注入仅定义 `def score(self, question, triples):` 双参签名的 `FakeScorer` 时，`KnowledgeService.retrieve` 正常回退双参调用不抛 `TypeError`。
5. `test_graph_snapshot_requires_internal_token_and_forbids_space1_space2`：FastAPI `TestClient` 请求 `GET /internal/knowledge/graph-snapshot?spaceId=3` 无头返回 `401`、错头返回 `403`；带正确头请求 `spaceId=1` 或 `spaceId=2` 均返回 `403`；请求 `spaceId=3` 返回 `200` 及驼峰字段 `spaceId=3, entityCount, tripleCount, entities, triples`。

- [ ] **Step 3: 运行 Bridge 单测确认新用例按预期失败**

Run: `& ".\python-knowledge-bridge\.venv\Scripts\python.exe" -m unittest discover -s "python-knowledge-bridge" -p "test_ppr_and_snapshot.py" -v`
Expected: FAIL (`ImportError` / `404`).

- [ ] **Step 4: 实现 `ppr_hybrid_ranker.py`、LRU 向量缓存与 `/internal/knowledge/graph-snapshot`**

关键实现约束：
- `ppr_hybrid_ranker.py`：纯 Python + `math`，BM25 ($k_1=1.5, b=0.75$) 使用中文二元组（剔除 `_STOP_BIGRAMS`）+ 英文数字词元；PPR 转移权重 $w(u \to v) = 1 / \ln(2 + \deg(v))$，幂迭代 $T=12, \alpha=0.15$；`supplement_candidates` 仅纳入 `ppr_score > 0 or bm25_score > 0` 的正激活边；`fuse_and_rank` 使用加权 RRF ($k=60$, weights `0.55` dense + `0.25` PPR + `0.20` BM25) 排序，输出分数 `min(1.0, max(dense_score, 0.75 * dense_score + 0.25 * norm_ppr))` 保持与下游 CRAG `[0,1]` 量纲一致。
- `scoring.py`：线程安全 `RLock` + `OrderedDict` LRU（容量 `max(64, settings.scoring_cache_size)`），存储 L2 归一化 1D 向量；`KnowledgeService` 调用 scorer 时通过 `inspect.signature` 或 `try/except TypeError` 兼容双参 `FakeScorer`，并在 `upsert_triples` 时同步失效 `_ppr_index_cache` 与 `scorer.invalidate_space(space_id)`。
- `app.py` & `models.py` & `service.py`：新增 `GraphSnapshotResponse`、`KnowledgeService.get_graph_snapshot(space_id: int, max_triples: int = 10000)`（校验 `space_id in writable_space_ids`，否则抛 `PermissionError` -> HTTP `403`）与 `GET /internal/knowledge/graph-snapshot`。

- [ ] **Step 5: 运行全量 Python Bridge 单测并提交**

Run:
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform"
& ".\python-knowledge-bridge\.venv\Scripts\python.exe" -m unittest discover -s "python-knowledge-bridge" -p "test_*.py" -v
git add python-knowledge-bridge/
git diff --cached --check
git commit -m "feat(bridge): add HippoRAG-style PPR+BM25+RRF hybrid retrieval, vector LRU cache, and Space 3 snapshot endpoint"
```
Expected: Python Bridge `>= 47` tests `OK` (`0` errors).

---

### Task 2: `learning-common` 纯 JDK 21 三大零依赖算法内核（F1 + F2 + F4 Core）

**Files:**
- Create: `backend/learning-common/src/main/java/edu/wfust/learning/common/pedagogy/MetacognitiveCalibrationEvaluator.java`
- Create: `backend/learning-common/src/main/java/edu/wfust/learning/common/pedagogy/KgMisconceptionInjector.java`
- Create: `backend/learning-common/src/main/java/edu/wfust/learning/common/faithfulness/CrossGraphTopologyAuditor.java`
- Test: `backend/learning-common/src/test/java/edu/wfust/learning/common/pedagogy/MetacognitiveCalibrationAndInjectorTest.java`
- Test: `backend/learning-common/src/test/java/edu/wfust/learning/common/faithfulness/CrossGraphTopologyAuditorTest.java`

**Interfaces:**
- Consumes: 纯 JDK 21 标准库（零 Spring / Jackson 重型耦合）
- Produces:
  - `MetacognitiveCalibrationEvaluator.evaluate(int confidencePercent, boolean correct, String subject, String predicate, String object) -> CalibrationResult(CalibrationQuadrant quadrant, String quadrantLabel, double confidence, double signedBias, double absoluteError, double brierScore, String feedbackMessage, boolean shouldQueueRemediation)`
  - `KgMisconceptionInjector.inject(String topic, List<TripleFact> triples, int round) -> Optional<InjectedMisconception>` where `InjectedMisconception(FlawType flawType, String flawTypeLabel, TripleFact groundTruth, String corruptedStatement, String nonSpoilerHint, List<TripleFact> contextTriples)` and `KgMisconceptionInjector.verifyCritiqueDeterministically(InjectedMisconception injected, String studentCritique) -> CritiqueCheck(boolean errorDetected, boolean conceptRepaired, int coveredCount, int missingCount, int misconceptionCount, double comprehensionScore)`
  - `CrossGraphTopologyAuditor.audit(List<CandidateTriple> candidates, List<ExistingTriple> existingGraph, Set<String> existingEntities) -> Map<String, CrossGraphFinding>` where `CrossGraphFinding(List<String> flags, String conflictDetail, String canonicalSubjectSuggestion, String canonicalObjectSuggestion, boolean hasBlockingConflict)`

- [ ] **Step 1: 编写 `MetacognitiveCalibrationAndInjectorTest.java` 与 `CrossGraphTopologyAuditorTest.java` 失败单测**

断言覆盖：
1. 4 个校准象限精确值：`confidencePercent=100, correct=false` -> `ILLUSION_OF_COMPETENCE`, `signedBias=+1.0`, `brierScore=1.0`, `shouldQueueRemediation=true`；`confidencePercent=75, correct=true` -> `CALIBRATED_MASTERY`, `signedBias=-0.25`, `brierScore=0.0625`, `shouldQueueRemediation=false`；非法百分比钳制无 `NaN`。
2. `KgMisconceptionInjector`：给定 `黑盒测试` 三元组集，能按 `round` 确定性生成 `DIRECTION_REVERSAL`、`SIBLING_CONCEPT_SWAP` 或 `QUALIFIER_CONTORTION`，且生成的错误配对绝不与输入真实三元组集合重复；`verifyCritiqueDeterministically` 对“同时指出错误点并写出正确主宾关系 / 仅指出错了没写正确关系 / 仅背出相关词没指出错误 / 完全答偏”分别精确输出 `100.0 / 50.0 / 40.0 / 0.0`。
3. `CrossGraphTopologyAuditor`：
   - 存量含 `A -> 前置于 -> B` 与 `C -> 先修 -> B`（即 `B -> C`），新批次含 `C -> 前置于 -> A` 时检出 `CROSS_GRAPH_PREREQ_CYCLE` 且 `conflictDetail` 含 `C → A → B → C`，`hasBlockingConflict=true`；
   - 存量本身含环 `X <-> Y` 时对无关边 `M -> 前置于 -> N` 有界终止且不误报；
   - 检出跨图谱 `CROSS_GRAPH_ASYMMETRIC_CONFLICT` 与 `CROSS_GRAPH_OPPOSITE_CONFLICT`（`hasBlockingConflict=true`）；
   - 存量含实体 `SpringBoot`、`TCP协议` 时，对新候选 `SpringBoot框架`、`TCP 协议` 输出 `ENTITY_CANONICAL_SUGGESTION` 与对应建议名，且单纯同义建议 `hasBlockingConflict=false`。

- [ ] **Step 2: 运行 `learning-common` 测试确认编译/断言失败**

Run: `mvn -f backend/pom.xml -pl learning-common test` (with Temurin JDK 21)
Expected: FAIL.

- [ ] **Step 3: 实现三大纯 JDK 21 内核类**

严格遵守零外部依赖、所有浮点四舍五入防 `NaN`/`Infinity`、有界 BFS（`MAX_CYCLE_DEPTH = 6`, `MAX_VISITED = 500`）与先修谓词方向归一化（正向：`前置于`/`先于`/`导出前置` -> `S -> O`；逆向：`先修`/`先修课程`/`前置知识`/`基础是`/`依赖于先修` -> `O -> S`）。

- [ ] **Step 4: 运行 `learning-common` 测试并提交**

Run:
```powershell
mvn -f backend/pom.xml -pl learning-common test
git add backend/learning-common/
git diff --cached --check
git commit -m "feat(common): add JOL metacognitive calibration, KG misconception injector, and cross-graph topology auditor"
```
Expected: `learning-common` 全部测试通过（`>= 31` passed，0 failures）。

---

### Task 3: `ai-service` & `learning-gateway` 落地 F1 校准接口、F2 学伴挑错接口与观测台向后兼容指标

**Files:**
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/TutorCalibrationController.java`
- Create: `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanTuteeModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanController.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityStore.java`
- Test: `backend/ai-service/src/test/java/edu/wfust/learning/ai/JolCalibrationAndTuteeTest.java`
- Modify: `backend/ai-service/src/test/java/edu/wfust/learning/aitests/AiSecurityConfigTest.java`
- Modify: `backend/learning-gateway/src/test/java/edu/wfust/learning/gateway/GatewayRouteConfigurationTest.java`

**Interfaces:**
- Consumes: `MetacognitiveCalibrationEvaluator`, `KgMisconceptionInjector`, `AclSafeRedisScaffoldStateStore.saveFeynmanGaps` / `clearFeynmanGaps`, `AgentStateStore`
- Produces:
  - `POST /api/ai/tutor/jol-calibration` (`ROLE_STUDENT`): `JolCalibrationRequest` -> `JolCalibrationResponse`
  - `POST /api/ai/feynman/tutee/challenge` (`ROLE_STUDENT`): `TuteeChallengeRequest` -> `TuteeChallengeResponse` (零 `groundTruthTriple` / `flawType` 泄露)
  - `POST /api/ai/feynman/tutee/verify` (`ROLE_STUDENT`): `TuteeVerifyRequest` -> `TuteeVerifyResponse`
  - `AgentObservabilityModels.AgentCalibrationMetrics` & optional `calibration` field on `AgentObservabilityOverview` (保留原构造器重载并兼容旧版 Redis JSON 快照)

- [ ] **Step 1: 编写 `JolCalibrationAndTuteeTest.java` 并扩充 `AiSecurityConfigTest` / `GatewayRouteConfigurationTest`**

断言覆盖：
1. `POST /api/ai/tutor/jol-calibration`：高自信答错（`75%, correct=false`）返回 `ILLUSION_OF_COMPETENCE`，触发 `scaffoldStateStore.saveFeynmanGaps` 写入漏记三元组，并更新 `AgentObservabilityStore.snapshot(10).calibration()`（`totalChecks=1, illusionOfCompetenceCount=1, overconfidenceRate=1.0`）；旧版不含 `calibration` 字段的 Redis 快照 JSON 反序列化不报错。
2. `POST /api/ai/feynman/tutee/challenge`：返回学伴笔记与非剧透提示，序列化后的响应 JSON 不包含 `groundTruth`、`flawType` 或系统提示词标记；图谱离线透出 `503 KNOWLEDGE_UNAVAILABLE`；0 三元组返回 `available=false`。
3. `POST /api/ai/feynman/tutee/verify`：同一学生提交准确纠偏返回 `errorDetected=true, conceptRepaired=true, coveredCount=2, missingCount=0, misconceptionCount=0, comprehensionScore=100.0` 并揭晓 `groundTruthTriple`；模型抛异常或返回乱码时自动回退确定性评语仍正常返回 `200`；另一学生 `student-B` 用 `student-A` 的 `sessionId` 调用返回 `404`（跨学生隔离）。
4. `AiSecurityConfigTest` & `GatewayRouteConfigurationTest`：匿名访问 3 个新端点返回 `401`、`ADMIN` 返回 `403`、网关路由断言匹配 `/api/ai/tutor/jol-calibration`、`/api/ai/feynman/tutee/challenge`、`/api/ai/feynman/tutee/verify`。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -f backend/pom.xml -pl ai-service,learning-gateway -am test "-Dtest=JolCalibrationAndTuteeTest,AiSecurityConfigTest,GatewayRouteConfigurationTest"`
Expected: FAIL.

- [ ] **Step 3: 实现 F1 校准控制器、F2 可教智能体挑战/核验逻辑与观测台校准统计**

关键约束：
- 学伴状态存入 `AgentStateStore` 时使用命名空间 `"feynman_tutee:" + resolvedSessionId` 并绑定 `normUser`，绝不新增非白名单 Redis 命令；
- 模型输出统一经过 `EvidenceAndAntiCheatMiddleware.scrubModelOutput`；若学伴 `challenge` 模型输出意外包含“我是故意说错”或空串，自动回退确定性自然请教模板。

- [ ] **Step 4: 运行 `ai-service` 与 `learning-gateway` 测试验证通过**

Run: `mvn -f backend/pom.xml -pl ai-service,learning-gateway -am test`
Expected: 全部通过（`0` failures / `0` errors）。

---

### Task 4: `ai-service` 建课流水线集成 `Space 3` 跨图谱先修环路检测与实体消歧（F4 Backend）

**Files:**
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentScopeProperties.java`
- Modify: `backend/ai-service/src/main/resources/application.yml`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineModels.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineBridgeClient.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/Iter2TripleExtractionService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/OnlineBekoAndRulesSupport.java`
- Test: `backend/ai-service/src/test/java/edu/wfust/learning/ai/agent/pipeline/PptCrossGraphAuditTest.java`

**Interfaces:**
- Consumes: `CrossGraphTopologyAuditor`, Bridge `GET /internal/knowledge/graph-snapshot?spaceId=3`
- Produces:
  - `AgentScopeProperties.PptPipeline.crossGraphAuditEnabled` (`AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED:true`)
  - `PptPipelineModels.GraphSnapshotPayload(int spaceId, int entityCount, int tripleCount, List<String> entities, List<List<String>> triples)`
  - `PptPipelineModels.ExtractedTripleDraft` 18-arg canonical record appending `@JsonInclude(NON_NULL) String conflictDetail`, `@JsonInclude(NON_NULL) String canonicalSubjectSuggestion`, `@JsonInclude(NON_NULL) String canonicalObjectSuggestion` (保留既有 12 参与 15 参构造重载)
  - `PptPipelineBridgeClient.fetchSpace3GraphSnapshot(String traceId) -> GraphSnapshotPayload` (异常/未配置 token/空结果静默返回空快照，自动回退 `retrieveSpace3ForAlignment`)

- [ ] **Step 1: 编写 `PptCrossGraphAuditTest.java` 失败单测**

断言覆盖：
1. 当 `fetchSpace3GraphSnapshot` 返回存量 `黑盒测试 -> 前置于 -> 等价类划分` 与规范实体 `黑盒测试`、`SpringBoot` 时：
   - 新抽取的 `等价类划分 -> 前置于 -> 黑盒测试` 自动带上 `CROSS_GRAPH_ASYMMETRIC_CONFLICT` / `CROSS_GRAPH_PREREQ_CYCLE`、`conflictDetail` 非空且 **`selected == false`**；
   - 新抽取的 `SpringBoot框架 -> 包含 -> 自动装配` 自动带上 `ENTITY_CANONICAL_SUGGESTION`、`canonicalSubjectSuggestion == "SpringBoot"` 且因无阻断性拓扑冲突仍保持 **`selected == true`**。
2. 当 `fetchSpace3GraphSnapshot` 返回空或抛异常时，平滑回退既有 `retrieveSpace3ForAlignment`，既有 `PptPipelineServicesTest` 100% 原样通过。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -f backend/pom.xml -pl ai-service -am test "-Dtest=PptCrossGraphAuditTest,PptPipelineServicesTest"`
Expected: FAIL.

- [ ] **Step 3: 实现 `fetchSpace3GraphSnapshot` 与跨图谱审计接入**

- [ ] **Step 4: 运行后端四模块全量 Maven 测试并提交 Tasks 3–4**

Run:
```powershell
mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"
git add backend/
git diff --cached --check
git commit -m "feat(ai,gateway): wire JOL calibration, Feynman teachable tutee, and Space 3 cross-graph cycle/canonical audit"
```
Expected: 四模块 Maven `BUILD SUCCESS`（总计 `>= 692` passed，0 failures / 0 errors）。

---

### Task 5: 前端 F1 微校准遮罩卡、F2 费曼学伴挑错双模式、F4 建课环路/实体归并 UI 与观测台校准芯片

**Files:**
- Create: `frontend/src/components/TutorJolCalibrationCard.vue`
- Create: `frontend/src/components/TutorJolCalibrationCard.test.ts`
- Modify: `frontend/src/api/types.ts`
- Modify: `frontend/src/api/tutor.ts`
- Modify: `frontend/src/domain/kgTripleQuiz.ts`
- Modify: `frontend/src/domain/kgTripleQuiz.test.ts`
- Modify: `frontend/src/components/TutorAnswerCard.vue`
- Modify: `frontend/src/components/TutorAnswerCard.test.ts`
- Modify: `frontend/src/components/FeynmanTeachBackPanel.vue`
- Modify: `frontend/src/components/FeynmanTeachBackPanel.test.ts`
- Modify: `frontend/src/views/AdminPptPipelineView.vue`
- Modify: `frontend/src/views/AdminPptPipelineView.test.ts`
- Modify: `frontend/src/views/AdminAgentObservabilityView.vue`
- Modify: `frontend/src/views/AdminAgentObservabilityView.test.ts`
- Modify: `frontend/scripts/authenticated-ui-smoke.mjs`

**Interfaces:**
- Consumes: Task 3 & Task 4 REST contracts, existing `learningApi.recordFeynmanDiagnosis`
- Produces:
  - `buildSingleTurnCalibrationCheck(triples: ReadonlyArray<GraphTripleFact>, seed?: string) -> KgTripleQuizItem | null` (supports `>= 2` distinct valid triples with 2–4 non-colliding options)
  - `TutorJolCalibrationCard.vue` (`data-testid="tutor-jol-calibration-card"`, emits `mask-change(masked: boolean)` to toggle `.is-jol-masked` on `TutorAnswerCard` body, auto-unmasks on reset/unmount/prop change)
  - `FeynmanTeachBackPanel.vue` mode switcher (`data-testid="feynman-mode-examiner"` / `data-testid="feynman-mode-tutee"`), tutee challenge card (`data-testid="feynman-tutee-note"`), critique verify & auto-sync to `recordFeynmanDiagnosis`
  - `AdminPptPipelineView.vue` labels for `CROSS_GRAPH_PREREQ_CYCLE` / `CROSS_GRAPH_ASYMMETRIC_CONFLICT` / `CROSS_GRAPH_OPPOSITE_CONFLICT` / `ENTITY_CANONICAL_SUGGESTION`, `data-testid="ppt-triple-conflict-detail"` & `data-testid="ppt-canonical-apply-btn"`
  - `AdminAgentObservabilityView.vue` `data-testid="agent-obs-calibration-stats"` chip

- [ ] **Step 1: 编写/扩充前端 Vitest 失败单测**

断言覆盖：
1. `kgTripleQuiz.test.ts`：`buildSingleTurnCalibrationCheck` 在 `2` 条不同主宾三元组下成功生成 2 选 1 无碰撞微题，在 `< 2` 条或完全相同宾语/谓词不可区分时诚实返回 `null`。
2. `TutorJolCalibrationCard.test.ts` & `TutorAnswerCard.test.ts`：点选 `75%` 把握度后触发 `TutorAnswerCard` 正文 `.is-jol-masked` 模糊遮罩；点选错误选项后立即解除遮罩、调用 `submitJolCalibration` 并展示 `假懂预警` 徽章；若点选把握度后未答题但消息 `triples` 更新或点击取消，遮罩立即复位为 `false`。
3. `FeynmanTeachBackPanel.test.ts`：默认保持「自由主讲」100% 兼容旧测试；切换「给学伴挑错」后点击获取学伴笔记、提交纠偏后渲染双徽章与揭晓的三元组，并自动以返回的 `(coveredCount, missingCount, misconceptionCount)` 调用 `recordFeynmanDiagnosis`。
4. `AdminPptPipelineView.test.ts`：渲染 `跨图谱先修环路` 徽章与 `conflictDetail` 文本；点击「一键应用规范名」按钮后该行 `subject` 更新为规范实体名并移除归并建议。
5. `AdminAgentObservabilityView.test.ts`：当 `calibration.totalChecks > 0` 时展示 `agent-obs-calibration-stats`（含校准误差与假懂预警率），缺省旧快照不报错。

- [ ] **Step 2: 运行定向 Vitest 确认失败**

Run: `Set-Location frontend; npx vitest run src/domain/kgTripleQuiz.test.ts src/components/TutorJolCalibrationCard.test.ts src/components/FeynmanTeachBackPanel.test.ts src/views/AdminPptPipelineView.test.ts src/views/AdminAgentObservabilityView.test.ts`
Expected: FAIL.

- [ ] **Step 3: 实现前端组件、API 与 Playwright 双视口冒烟场景**

严格遵循全站 CSS 令牌规范（`0 #hex` in `.vue <style>`、`0 !important`、`0 transition: all`、`0 v-html`、离散字号 `>= 12px`）；在 `authenticated-ui-smoke.mjs` 扩充检验 `tutor-jol-calibration-card`、`feynman-mode-tutee`、`ppt-triple-conflict-detail` 与 `agent-obs-calibration-stats`（双视口 `0` 横向溢出）。

- [ ] **Step 4: 运行全量前端 Vitest、类名扫描、构建与 Playwright UI 冒烟，目视检图后清理并提交**

Run:
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\frontend"
npx vitest run --maxWorkers=2
node scripts/scan-vue-classes.mjs --check
npm run build
node scripts/authenticated-ui-smoke.mjs
```
目视核查新增截图无遮挡/无横向溢出/双主题清晰后，删除 `frontend/.ui-visual-review` 并提交：
```powershell
Remove-Item -Path "frontend\.ui-visual-review" -Recurse -Force -ErrorAction SilentlyContinue
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform"
git add frontend/
git diff --cached --check
git commit -m "feat(frontend): add JOL calibration mask check, Feynman teachable tutee UI, and PPT cross-graph cycle/canonical controls"
```
Expected: Vitest `>= 141` files / `>= 680` passed, `0 missing classes`, `0 !important`, `0 chunk warning`, Playwright `>= 242` passed (`0` overflow).

---

### Task 6: 双环境部署变量对齐、8 份核心文档刷新与全栈终版硬门禁收官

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

**Interfaces:**
- Consumes: Tasks 1–5 最终实现与精确测试数字
- Produces: 对齐 `BRIDGE_HYBRID_PPR_ENABLED`、`BRIDGE_SCORING_CACHE_SIZE`、`AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED` 的双环境编排配置与刷新至最新实测数字的 8 份核心文档

- [ ] **Step 1: 对齐 `deploy/` 四份配置文件并验证 `docker compose config --quiet`**

在 `python-bridge` 服务及 `.env.*.example` 中对齐 `BRIDGE_HYBRID_PPR_ENABLED=true`、`BRIDGE_SCORING_CACHE_SIZE=2048`；在 `ai-service` 服务及 `.env.*.example` 中对齐 `AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED=true`。
Run:
```powershell
docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet
docker compose --env-file deploy/.env.intranet.example -f deploy/compose.intranet.yml config --quiet
```
Expected: 两者退出码均为 `0`。

- [ ] **Step 2: 刷新 8 份核心文档并校验 `SM-2` 零命中**

将 F1–F4 四项文献驱动功能、新增端点、环境变量、答辩演示步骤及最终干净 HEAD 实测门禁数字同步至 8 份核心文档，运行 `Select-String -Pattern "SM-2"` 确认 `0` 命中。

- [ ] **Step 3: 提交部署与文档更新并在干净 HEAD 上执行全量终检**

Run:
```powershell
git add deploy/ README.md docs/api.md docs/ui-design.md docs/test-report.md "docs/功能扩展清单.md" docs/development/continuation-ledger.md "docs/毕业设计工程验收报告.md" "docs/答辩现场演示剧本与故障应急清单.md"
git diff --cached --check
git commit -m "chore(deploy,docs): align PPR/cross-graph env vars and refresh 8 core V24 docs for four literature innovations"
```
随后在干净 `HEAD` 复核：
1. Maven 四模块（Temurin JDK 21）：`0` failures / `0` errors；
2. Python Bridge：`0` errors；
3. 前端 Vitest、`scan-vue-classes --check`（`0 missing`）、`!important`（`0`）、`npm run build`（`0 warning`）；
4. Flyway 脚本数严格 `== 24`，`frontend/.ui-visual-review` 不存在，`git diff --check master..HEAD` 退出码 `0`，`git status -sb` 干净。
