# NebulaGraph 图空间 3（九学科融合图谱）与平台全量课程切换实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新建并灌入 NebulaGraph `space_id = 3`（`multi_subject_kg`，九门学科 2,462 条 BEKO-EKG 三元组），打通 Step 5.1–5.3 多空间课件溯源与 `EF-IDF` 桥梁路径优选，并通过 Flyway `V24` 将平台全部教学与界面数据切换为九门中文学科（同时完整保留 `space_id = 1/2` 与远程 `archive/software-engineering-v23` 软件工程快照）。

**Architecture:** Python Knowledge Bridge 升级为按 `spaceId` 注册加载多份 provenance sidecar（支持透传 `subjectId` / `subjectName` 并保持 `spaceId=1` 及 `topK=0` 不输出溯源）；Java 端增加 `spaceId` 缓存键隔离、`44` 个九科通用枢纽抑制及 `{1, 3}` 课程图空间校验；Flyway `V24` 停用 `SE-2026-FALL` 并幂等写入 9 门中文学科 / 36 知识点 / 36 小节 / 45 道核验题与错因；Vue 3 前端渲染中文学科徽章并提供跨学科图谱探索与通用化文案。

**Tech Stack:** NebulaGraph 3.x (Docker), Python 3.11 + FastAPI, Java 21 + Spring Boot 4.1.2 + MyBatis-Plus + Flyway, MySQL 8 + H2, Vue 3.5 + TypeScript 5.9 + Vitest + Playwright

**Spec:** `docs/superpowers/specs/2026-12-15-space3-multisubject-switch-design.md`

## Global Constraints

- 绝不修改外部 `Mecha-QA` 源码/权重、`edc/*.py` 与 `verification/*.py`，绝不清空或修改 NebulaGraph `space_id = 1` 与 `space_id = 2`。
- 绝不修改既有 `V1`–`V23` 迁移脚本；新增迁移 `V24__multi_subject_space3_switch.sql` 必须同时兼容 H2 MySQL 模式与 MySQL 8 `ONLY_FULL_GROUP_BY`。
- 不删改或弱化既有单测；课程空间白名单保持 `{1, 3}`，使 `AdminStudyWorkflowTest` 中 `graphSpaceId: 2 -> 400` 保持原样通过；保留 `FixedExperimentSuite.java` 固定 8 案例与 `RANKED` 提示词零泄露。
- 后端运行命令统一设置 `JAVA_HOME` 为 `D:\develop\Java\temurin-21` 下对应 JDK 21 目录，Maven `-D` 参数必须加双引号；前端遵守 `0 !important`、`0 missing classes`、`0 chunk warning` 与双主题约束。

## Review Focus

- `space_id = 1` 或 `topK = 0`（`DIRECT` / 消融模式）时 `provenance` 必须保持省略（`None`），不得意外注入 `subjectName`。
- Redis 缓存键必须区分 `spaceId`（`slp:graph:entity:s{spaceId}:{sha256}`），防止切空间或跨空间测试互相串读旧数据。
- 当用户直接查询通用枢纽概念本身（如 `Vue`、`MySQL`、`RAG`、`Linux操作系统`）时，1 跳本体三元组不得被枢纽惩罚屏蔽；惩罚仅针对 2 跳扩展与中间桥梁节点。
- H2 轻量单元测试若只构建最小表结构，不得因 `DashboardController` / `QuizAttemptMapper` 增加 `course.enabled` 联表而失效；须检查每张 H2 测试建表并安全隔离。
- 新增 36 个知识点及 45 道题在 `V24` 插入时，`prerequisites_json` 内引用必须全部落在本课程内形成无环 DAG，所有题目均通过 `QuestionPayloadValidator.validate(...)`。

---

### Task 1: 启动 NebulaGraph、建图空间 3 (`multi_subject_kg`) 并导入 2,462 条三元组

**Files:**
- Modify: `python-knowledge-bridge/nebula/NebulaDatabase.py:8`
- Create: `python-knowledge-bridge/nebula/build_space3_triples.py` (生成并导出 `space3_triples.csv` 与 `space3_provenance.json` 的可复用脚本，只读消费 `edc/output/edc+beko/`)
- Create: `python-knowledge-bridge/nebula/space3_triples.csv`

**Interfaces:**
- Produces: NebulaGraph `multi_subject_kg` (`space_id = 3`) 实体与关系索引、`NebulaDatabase.space_dict[3] = "multi_subject_kg"`。

- [ ] **Step 1: 启动 Docker Engine 与 NebulaGraph Desktop 容器并核验端口与既有空间**
  - 检查 `docker info`，若未启动则拉起 Docker Desktop 等待就绪；执行 `docker compose -f "$env:APPDATA\nebulagraph-desktop\.nebulagraph-desktop\docker-compose.yml" start` 并等待 `metad`/`storaged`/`graphd`/`studio` healthy、`127.0.0.1:9669` 可连。
  - 用 Python `nebula3` 验证 `SHOW SPACES;` 包含 `air_ticket`(id 1) 与 `textbook_ch3_pptx`(id 2) 且行数未变。

- [ ] **Step 2: 编写只读数据汇编脚本 `build_space3_triples.py` 并生成 `space3_triples.csv`**
  - 读取 `../edc/output/edc+beko/combined/all_beko_ekg_triples.jsonl` 中全部 `guard_status == "pass"` 条目，校验跨学科去重后恰有 2,462 条唯一 `(subject, predicate, object)` 且 0 冲突，写出标准头 `subject,predicate,object` 的 `nebula/space3_triples.csv`。

- [ ] **Step 3: 使用 `import_edc_space.py` 创建并导入 `multi_subject_kg`（验证 Space ID = 3）**
  - 运行 `python nebula/import_edc_space.py --csv nebula/space3_triples.csv --space multi_subject_kg`；验证 `SHOW SPACES;` 显示 `multi_subject_kg` 且计数验证 `2,462` 条边与 `3,389` 个实体顶点完整入图，`space 1` 与 `space 2` 行数无变化。

- [ ] **Step 4: 更新 `python-knowledge-bridge/nebula/NebulaDatabase.py:8` 注册图空间 3**
  - 更新 `space_dict = {1: "air_ticket", 2: "textbook_ch3_pptx", 3: "multi_subject_kg"}`。

- [ ] **Step 5: 提交 Task 1**
  - `git add python-knowledge-bridge/nebula/NebulaDatabase.py python-knowledge-bridge/nebula/build_space3_triples.py python-knowledge-bridge/nebula/space3_triples.csv`
  - `git commit -m "feat(nebula): create multi_subject_kg space 3 and register bridge mapping"`

---

### Task 2: Step 5.1 (Python Bridge) — 多空间 Sidecar 溯源路由与中文 `subjectName` 透传

**Files:**
- Create: `python-knowledge-bridge/nebula/space3_provenance.json`
- Modify: `python-knowledge-bridge/models.py:41-55`
- Modify: `python-knowledge-bridge/config.py:1-53`
- Modify: `python-knowledge-bridge/provenance_index.py:1-103`
- Modify: `python-knowledge-bridge/app.py` (装配多空间索引映射)
- Modify: `python-knowledge-bridge/test_provenance_index.py`

**Interfaces:**
- Consumes: Task 1 `space_dict[3]`、`edc/output/edc+beko/subjects/*/provenance_sidecar.json`
- Produces: `TripleProvenance(source_document, section, slide_numbers, evidence_quote, qualifiers, subject_id, subject_name)`；`ProvenanceIndex.lookup(space_id, subject, predicate, object) -> Optional[TripleProvenance]`

- [ ] **Step 1: 写出 `test_provenance_index.py` 新增失败用例**
  - 断言 `space_id = 3` 加载 `space3_provenance.json` 后可命中带 `subjectName`（中文如 `软件测试` / `MySQL与数据库`）的 `TripleProvenance`；
  - 断言 `space_id = 2` 仍正常返回原有 `space2_provenance.json` 字段且不含 `subjectName`；
  - 断言 `space_id = 1` 与 `topK = 0` 时 `provenance` 严格为 `None`。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `python-knowledge-bridge\.venv\Scripts\python.exe -m unittest discover -s python-knowledge-bridge -p "test_*.py" -v`

- [ ] **Step 3: 生成 `space3_provenance.json` 并更新 `models.py`、`config.py`、`provenance_index.py`、`app.py`**
  - 扩展 `build_space3_triples.py`（或同脚本双产物导出）合并各学科 `provenance_sidecar.json`，为每条 entry 写入 `subjectId` 与 `subjectName` 到 `nebula/space3_provenance.json`；
  - `models.py`：`TripleProvenance` 新增 `subject_id: Optional[str] = None` 与 `subject_name: Optional[str] = None`；
  - `config.py`：`Settings` 支持多空间映射表 `provenance_sidecars: Dict[int, Path]`（默认包含 `2 -> space2_provenance.json`、`3 -> space3_provenance.json`，仍允许 `PROVENANCE_SIDECAR_PATH` 覆盖当前空间）；
  - `provenance_index.py`：`ProvenanceIndex` 改为按 `space_id` 持有独立的 `_entries_by_space: Dict[int, Dict[str, TripleProvenance]]`，严格拒绝未启用 `space_id`（例如 `space_id = 1`）。

- [ ] **Step 4: 运行 Python Bridge 全量单测确认全绿**
  - Run: `python-knowledge-bridge\.venv\Scripts\python.exe -m unittest discover -s python-knowledge-bridge -p "test_*.py" -v`

- [ ] **Step 5: 提交 Task 2**
  - `git add python-knowledge-bridge/`
  - `git commit -m "feat(bridge): support multi-space provenance routing and Chinese subjectName for space 3"`

---

### Task 3: Step 5.1 & 5.2 (Java 微服务) — 中文学科透传、空间隔离缓存与 `EF-IDF` 44 枢纽抑制

**Files:**
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/client/PythonTriple.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/knowledge/PythonGraphClient.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/cache/RedisKeys.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/knowledge/KnowledgeController.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/WrongQuestionClosedLoopService.java`
- Modify: `backend/ai-service/src/main/java/edu/wfust/learning/ai/KnowledgeRetrievalEnhancer.java`
- Test: `PythonKnowledgeClientTest.java`, `PythonGraphClientTest.java`, `KnowledgeControllerTest.java`, `KnowledgeRetrievalEnhancerTest.java`

**Interfaces:**
- Produces: `TripleProvenance(..., String subjectId, String subjectName)`；`RedisKeys.graphEntity(int spaceId, String normalizedEntity)`；`KnowledgeRetrievalEnhancer` 九科 44 枢纽归一化集合与别名表。

- [ ] **Step 1: 为 `PythonKnowledgeClientTest`、`KnowledgeControllerTest`、`KnowledgeRetrievalEnhancerTest` 补写失败测试**
  - 测试 JSON 反序列化与透传包含 `subjectId` / `subjectName`；
  - 测试 `RedisKeys.graphEntity(3, "MySQL")` 与 `RedisKeys.graphEntity(2, "MySQL")` 生成不同 key；
  - 测试在 `KnowledgeRetrievalEnhancer` 中当 `MySQL` 与具体表结构三元组竞争 2-hop 扩展名额时，位于 44 个通用枢纽中的 `MySQL` / `Linux操作系统` / `LangChain` 降权，而直接查询通用枢纽自身（`alreadyQueried` 已含）不受影响。

- [ ] **Step 2: 更新 `PythonTriple`、`PythonGraphClient`、`RedisKeys`、`KnowledgeController`、`WrongQuestionClosedLoopService` 与 `KnowledgeRetrievalEnhancer`**
  - 保留双构造/重载兼容性，零破坏现有测试构造调用；注意 `AnswerPreparationCoordinator.retrieveSnapshot(question, rawOrder)` 对消融隔离不变。

- [ ] **Step 3: 在 JDK 21 下运行 `ai-service` 与 `learning-service` 相关单测验证全绿**

- [ ] **Step 4: 提交 Task 3**
  - `git commit -m "feat(backend): propagate subject provenance, isolate graph cache by spaceId, and suppress 9-subject generic hubs"`

---

### Task 4: Flyway `V24` 课程切换、后台空间白名单 `{1, 3}` 与 `course.enabled` 收口

**Files:**
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/admin/AdminPayloads.java:11`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/admin/AdminService.java`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/dashboard/DashboardController.java` (核查 H2 测试建表后按启用课程过滤或增加过滤查询)
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/QuizAttemptMapper.java` & `WrongQuestionMapper.java` (仅增安全过滤方法或先验 H2 建表再修改)
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/recommendation/RecommendationService.java:108-110`
- Modify: `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/AdminContentAuditMapper.java:64-66`
- Modify: Java 非实验兜底文案（核查单测断言后调整 `QuizService.java:225`、`TeachingDashboardMapper.java:60`、`TutorUnresolvedQuestionService.java:266` 与通用助教提示语，绝不动 `FixedExperimentSuite.java`）
- Create: `backend/learning-service/src/main/resources/db/migration/V24__multi_subject_space3_switch.sql`
- Create: `backend/learning-service/src/test/java/edu/wfust/learning/platform/course/MultiSubjectSpace3MigrationTest.java`

- [ ] **Step 1: 核查所有 `DashboardController` / `QuizAttemptMapper` / `WrongQuestionMapper` 相关 H2 单元测试，确认建表兼容性**
- [ ] **Step 2: 编写 `MultiSubjectSpace3MigrationTest.java`（先行红测）**
  - 在 H2 MySQL 模式下从 Flyway 基线（含 `V1`、`V4`、`V8`、`V9`、`V11`、`V12`、`V13`..`V23` 或完整 `V1..V24`）运行至 `V24`；
  - 断言 `SE-2026-FALL` 记录完整保留且 `enabled = FALSE`；
  - 断言新增 9 门课程全部 `enabled = TRUE, graph_space_id = 3`、18 章节、36 知识点、`graph_entity` 全部对齐九科实体且 `prerequisites_json` 无环、36 学习小节正文均大于 400 字且结构化 JSON 合法、>= 36（45）道复习题全数通过 `QuestionPayloadValidator.validate(...)`、并配有静态错因映射与 `teaching_dashboard_config`。
- [ ] **Step 3: 实现 `V24__multi_subject_space3_switch.sql` 与后台/推荐/看板 `c.enabled = TRUE` / `{1, 3}` 白名单收口**
- [ ] **Step 4: 运行全量后端 4 模块测试验证 0 failures / 0 errors（确保 `AdminStudyWorkflowTest` L227–231 原样通过）**
  - Run: `mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`
- [ ] **Step 5: 提交 Task 4**
  - `git commit -m "feat(curriculum): add Flyway V24 multi-subject space 3 switch and enforce enabled-course isolation"`

---

### Task 5: Step 5.3 (Vue 3 前端) — 中文学科徽章、9 科图谱探索、枢纽抑制与多学科文案

**Files:**
- Modify: `frontend/src/api/types.ts`
- Modify: `frontend/src/domain/citationAlignment.ts` & `citationAlignment.test.ts`
- Modify: `frontend/src/domain/graphAlgorithms.ts` & `graphAlgorithms.test.ts`
- Modify: `frontend/src/components/GraphEvidenceDrawer.vue` & `GraphEvidenceDrawer.test.ts`
- Modify: `frontend/src/components/CitationInlinePopover.vue`
- Modify: `frontend/src/components/TutorAnswerCard.vue` & `TutorAnswerCard.test.ts`
- Modify: `frontend/src/views/TutorView.vue`
- Modify: `frontend/src/views/GraphView.vue` & `GraphView.test.ts`
- Modify: `frontend/src/domain/conceptComparison.ts`
- Modify: `frontend/src/views/DashboardView.vue`, `LoginView.vue`, `StudentGuideView.vue`, `QuestionBankView.vue`, `ExperimentTaskAdminView.vue`, `AdminCoverageAuditView.vue`
- Modify: `frontend/src/components/AdminCoursePanel.vue`, `FeynmanTeachBackPanel.vue`, `TutorAvatarStage.vue`, `TutorComposer.vue`, `TutorMessageList.vue`, `WrongQuestionWorkbenchModal.vue`
- Modify: `frontend/scripts/authenticated-ui-smoke.mjs`

- [ ] **Step 1: 为 `citationAlignment.test.ts`、`graphAlgorithms.test.ts`、`GraphEvidenceDrawer.test.ts`、`TutorAnswerCard.test.ts` 补写失败单测**
  - 验证 `formatTripleProvenanceSubject` 提取中文 `subjectName`，证据抽屉/卡片/气泡渲染中文学科徽章；
  - 验证 `findEntityBridgePath` 与 `selectSpecificNeighborsForExpansion` 对 9 科 44 个通用枢纽施加信息量折扣；
  - 验证 `GraphView` 默认/快捷学科切换不破坏 `?entity=需求分析` 测试契约。
- [ ] **Step 2: 实施前端类型、算法、组件及页面多学科更新（严守 `0 !important`、`0 missing classes`、`compliance-guard.test.ts`）**
- [ ] **Step 3: 同步更新 `frontend/scripts/authenticated-ui-smoke.mjs` 夹具验证 `subjectName` 徽章渲染**
- [ ] **Step 4: 运行前端 Vitest、`scan-vue-classes.mjs --check`、`git grep "!important"`、`npm run build`**
- [ ] **Step 5: 提交 Task 5**
  - `git commit -m "feat(frontend): display Chinese subject provenance badges and adapt UI workflows for 9 subjects"`

---

### Task 6: 环境配置更新、实库 V24 迁移及 V24 架构文档全量对齐

**Files:**
- Modify: `.env.local` (`PYTHON_KNOWLEDGE_SPACE_ID=3`, `NEBULA_SPACE_ID=3` — 注意 `.env.local` 不入 git)
- Modify: `scripts/check-knowledge-ready.ps1` (支持 `spaceId == 3` 探活)
- Modify: `README.md`, `docs/api.md`, `docs/ui-design.md`, `docs/test-report.md`, `docs/毕业设计工程验收报告.md`, `docs/答辩现场演示剧本与故障应急清单.md`, `docs/development/continuation-ledger.md`, `docs/development/edc-beko-fusion.md`

- [ ] **Step 1: 更新 `scripts/check-knowledge-ready.ps1` 与本机 `.env.local` 默认空间为 3**
- [ ] **Step 2: 打包最新后端 JAR (`mvn -f backend/pom.xml package "-DskipTests"`) 并在真实本机全栈环境验证 Flyway `V24` 迁移与 `space 3` 联调接口**
  - 验证 MySQL `flyway_schema_history` `V24` `success=1`，`course` 表 `id=1` `enabled=0`、9 门新课程 `enabled=1, graph_space_id=3`；
  - 验证 `/api/courses` 返回 9 门中文学科；`/api/knowledge/graph?entity=MySQL` 与 `?entity=黑盒测试` 返回真实 `space 3` 节点/三元组及中文 `subjectName` 课件溯源；
  - 验证 `/api/tutor` / 错题 / 诊断 / 复习讲义在九门学科下端到端可用；
  - 验证结束后清理任何临时测试账号并干净停服（端口 `8080/8081/8082/8999/5173` 监听归 0）。
- [ ] **Step 3: 执行全量硬门禁（Python Bridge 单测、后端 4 模块单测、前端 Vitest、样式扫描、`!important`、`npm run build`、Playwright `1440×900` & `1280×800` 双视口 UI 巡检与目视核验清理）**
- [ ] **Step 4: 用精确实测数字更新 8 份核心文档至 V24 + Space 3 终版并 `git diff --check`**
- [ ] **Step 5: 提交 Task 6（并确认工作区完全干净）**
  - `git commit -m "docs: align V24 multi-subject space 3 architecture and record final verification gates"`
