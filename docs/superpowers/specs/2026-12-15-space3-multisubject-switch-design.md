# NebulaGraph 图空间 3（九学科融合图谱）与平台全量课程切换设计方案

> **文档状态**：待用户审批（遵循 `brainstorming` 规范，获批后生成实施计划再编码落地）  
> **适用基线**：分支 `fix/p0-backend-closure`（HEAD `5a3d898`，Flyway `V23`，`edc+beko` 产物 2,462 条 `guard_status="pass"` 三元组）  
> **核心目标**：完整保留既有 `space_id = 1`（`air_ticket`）、`space_id = 2`（`textbook_ch3_pptx`）与软件工程课程（`SE-2026-FALL`，`course.id = 1`）数据可随时一键切回；新建 `space_id = 3`（`multi_subject_kg`）导入全量九门学科三元组，完成 `edc+beko/README.md` 第五点前三步（Step 5.1–5.3）的多学科泛化与中文学科前端展示，并将平台日常教学/图谱/助教/练习/诊断/报告数据全部切换为九门中文学科。

---

## 一、硬性约束与不变量（Red Lines）

1. **既有空间与外部工程零破坏**：绝不修改外部 `Mecha-QA` 源码、模型权重，绝不修改/删除 `edc/*.py` 与 `verification/*.py`，绝不清空或改写 NebulaGraph `space_id = 1` 与 `space_id = 2`。
2. **软工课程数据远程仓库归档 + 库内零删除**：已将原软件工程版本全部本地源码（`5a3d898`）及 MySQL `software_learning` 完整数据库快照（`deploy/backups/software_learning_se_v23.sql`）推送至远程仓库归档分支 `archive/software-engineering-v23` 与标签 `v23-software-engineering`（不再采用本地回退脚本）；当前库中 `SE-2026-FALL`（`course.id = 1`）及其关联记录亦保留不删除，仅通过 Flyway `V24` 设为 `enabled = FALSE` 从日常学生端隐藏。
3. **测试与实验基准兼容性**：
   - 不得改动既有 `V1`–`V23` 迁移脚本，新增数据库切换迁移使用 `V24__multi_subject_space3_switch.sql`（H2 MySQL 模式与 MySQL 8 `ONLY_FULL_GROUP_BY` 双重兼容）。
   - `AdminStudyWorkflowTest` 等历史测试依赖 `@Max(1)` / `graphSpaceId: 2 -> 400` 校验，因此课程空间白名单设定为 `{1, 3}`（`2` 仍作为单章课件对比实验专有空间禁止从课程管理 API 绑定），不弱化或破坏任何既有单测。
   - 保留 `FixedExperimentSuite.java` 固定 8 案例软件工程消融实验基线与 `topK = 0`（`DIRECT` / 原始顺序）契约不变，`RANKED` 系统提示词零泄露。
4. **学术合规与工程门禁**：离线诚实降级不伪造数据，全仓保持 `0 !important`、`0 missing classes`、`0 chunk warning`、双主题无紫蓝渐变与白卡套白卡。

---

## 二、总体切换架构

```text
+-----------------------------------------------------------------------+
|                     NebulaGraph (127.0.0.1:9669)                      |
|  [保留] space 1: air_ticket         (基准实验 / 只读)                  |
|  [保留] space 2: textbook_ch3_pptx  (软工第3章实验 / 917 triples)      |
|  [新建] space 3: multi_subject_kg   (九门学科统一图空间 / 2,462 triples)|
+-----------------------------------------------------------------------+
             ^                                     ^
             | spaceId=3 (激活配置)                   | spaceId=2 (远程档案保留)
+-----------------------------------------------------------------------+
|         Python Knowledge Bridge (:8999) + Space-Aware Sidecar         |
|  - space_dict = {1:"air_ticket", 2:"textbook_ch3_pptx", 3:"multi_subject_kg"}
|  - ProvenanceIndex 按 spaceId 注册路由:                               |
|      space 2 -> nebula/space2_provenance.json                         |
|      space 3 -> nebula/space3_provenance.json (含中文 subjectName)     |
|      space 1 或 topK=0 -> 不返回 provenance                           |
+-----------------------------------------------------------------------+
             ^                                     ^
+-----------------------------------------------------------------------+
|      Java 微服务 (learning-service :8081 / ai-service :8082)          |
|  - TripleProvenance 透传 subjectId / subjectName                      |
|  - RedisKeys.graphEntity(spaceId, normalizedEntity) 按空间隔离图谱缓存 |
|  - KnowledgeRetrievalEnhancer 注入 9 科 44 个通用枢纽惩罚 + 9 科别名   |
|  - Flyway V24: SE-2026-FALL enabled=FALSE; 新增 9 门中文学科 enabled=TRUE|
+-----------------------------------------------------------------------+
             ^
+-----------------------------------------------------------------------+
|             Vue 3 前端 (:5173) + 多学科中文 UI 展示                     |
|  - 图谱证据抽屉 / 助教引文气泡 / 证据清单展示中文学科徽章 [subjectName]  |
|  - 图谱页提供九大学科核心实体快捷探索；全站去"仅限软件工程"硬编码文案     |
|  - 课程/练习/诊断/掌握图谱/报告全部基于 enabled=TRUE 的九门中文学科      |
+-----------------------------------------------------------------------+
```

---

## 三、分模块详细设计

### 3.1 新建 NebulaGraph 图空间 3（`multi_subject_kg`）与数据入图

- **入图数据源**：仅消费 `D:\develop\PythonProject\pythonallwork\毕设\edc\output\edc+beko\combined\all_beko_ekg_triples.jsonl` 中 `guard_status == "pass"` 的 **2,462 条**高质量三元组。
- **预检已确认指标**：
  - 跨学科 `(subject, predicate, object)` 冲突：**0 条**；
  - `murmur64` UTF-8 顶点 ID 哈希冲突：**0 起**（共 **3,389** 个唯一实体顶点）；
  - 仅 12 个通用运算符/基础概念跨科自然共享节点，且全部可在双层证据抽屉通过 `subjectName` 清晰区分出处。
- **建空间脚本与 Schema**：
  - 由 `all_beko_ekg_triples.jsonl` 导出标准 `subject,predicate,object` CSV（`python-knowledge-bridge/nebula/space3_triples.csv` 或由脚本直接读取 jsonl 过滤生成，若体积适中可纳入脚本生成或仓库数据）。
  - 复用 `python-knowledge-bridge/nebula/import_edc_space.py` 建表结构：`CREATE SPACE IF NOT EXISTS multi_subject_kg(partition_num=10, replica_factor=1, vid_type=FIXED_STRING(64))`，创建 `TAG entity(name string)`、`EDGE relation(name string)` 及对应索引并批量写入 2,462 条边，验证 `SHOW SPACES;`、`MATCH (v:entity) RETURN COUNT(v)` 与 `MATCH ()-[e:relation]->() RETURN COUNT(e)` 与导入目标一致。
  - 更新 `python-knowledge-bridge/nebula/NebulaDatabase.py` 中 `space_dict` 为：
    ```python
    space_dict = {1: "air_ticket", 2: "textbook_ch3_pptx", 3: "multi_subject_kg"}
    ```

### 3.2 `edc+beko/README.md` 第五点前三步落地（面向图空间 3 与多学科）

#### Step 5.1：EKG 多学科课件溯源 Sidecar 与后端无损透传
1. **生成 `space3_provenance.json`**：
   - 将 `edc/output/edc+beko/subjects/*/provenance_sidecar.json` 合并为统一索引 `python-knowledge-bridge/nebula/space3_provenance.json`（保留既有 `space2_provenance.json` 不动），顶层 `spaceId = 3`，包含全部 2,462 条通过三元组的溯源条目，每条保留 `subjectId`、`subjectName`（中文学科名）、`sourceDocument`、`section`、`slideNumbers`、`evidenceQuote`（及可选 `qualifiers`）。
2. **Python Bridge 多空间索引路由**：
   - `python-knowledge-bridge/models.py`：`TripleProvenance` 新增可选字段 `subject_id: Optional[str] = None` 与 `subject_name: Optional[str] = None`（`response_model_exclude_none=True` 保证 `space_id = 1/2` 现有 JSON 输出零多余字段）。
   - `python-knowledge-bridge/provenance_index.py` & `config.py`：从单一 `(sidecar_path, enabled_space_ids=(2,))` 升级为 `space_sidecars: dict[int, Path]` 注册表（默认加载 `2 -> nebula/space2_provenance.json`、`3 -> nebula/space3_provenance.json`），严格维持 `space_id = 1` 及 `topK = 0` 时返回 `None`。补充/扩展 `test_provenance_index.py` 校验 `space_id = 3` 返回 `subjectName` 且 `space_id = 1` 与 `topK = 0` 仍不返回溯源。
3. **Java 微服务透传与缓存空间隔离**：
   - `PythonGraphClient.TripleProvenance`（`learning-service`）与 `PythonTriple.TripleProvenance`（`ai-service`）新增 `String subjectId, String subjectName`（`@JsonInclude(NON_EMPTY)` 保持对 `space_id = 2` 零变更兼容）。
   - `RedisKeys.java` 新增空间感知方法 `graphEntity(int spaceId, String normalizedEntity)`（格式 `slp:graph:entity:s{spaceId}:{sha256}`），并在 `KnowledgeController` 与 `WrongQuestionClosedLoopService` 调用处传入 `spaceId`（保留旧 1 参方法不破坏既有测试），杜绝在 `space 2` 与 `space 3` 间切换时读到旧空间缓存。

#### Step 5.2：BEKO `EF-IDF` 确定性桥梁排序与九科 44 个通用枢纽抑制
1. **九科 44 个 `is_generic_hub=true` 实体清单（源自 `ef_idf_entities.json` 实测均值+2倍标准差阈值）**：
   - 软件测试（3）：`软件测试`、`自动化测试`、`软件需求说明书`
   - MySQL 与数据库（2）：`DDL（表操作）`、`MySQL`
   - Java 与后端开发（3）：`Tomcat`、`HTTP协议`、`HTTP响应格式`
   - Web 前端与 Vue（2）：`JavaScript`、`Vue`
   - Python 与数据分析（2）：`R语言`、`Anaconda`
   - Linux 操作系统（15）：`find命令`、`Command模式`、`Linux操作系统`、`Shell`、`Vi`、`grep命令`、`cp命令`、`ls命令`、`sed`、`touch命令`、`iconv命令`、`tar命令`、`命令行执行过程`、`根目录`、`正则表达式`
   - 计算机网络（3）：`分组交换`、`计算机网络`、`TCP/IP 体系结构`
   - 大数据与人工智能（13）：`chain`、`LangChain`、`model`、`RunnableWithMessageHistory`、`FewShotPromptTemplate`、`RAG`、`LangChain组件`、`StrOutputParser`、`conversation_chain`、`ChatTongyi`、`JSONLoader`、`messages列表`、`AIMessage`
   - 数据结构与算法（1）：`O(1)`
   - 以及原 `space 2`（5）：`软件工程课程`、`第一篇`、`第二篇`、`第三篇`、`第四篇`
2. **后端二跳桥接优选（`KnowledgeRetrievalEnhancer.java`）**：
   - 将上述全集纳入 `GENERIC_OUTLINE_ENTITIES` 归一化集合（小写去空白标点后精确匹配）。惩罚**仅作用在 `newOverlap == 0` 的 2-hop 扩展候选节点**（当用户直接查询 `Vue` / `MySQL` / `RAG` 本身时，一跳直接返回其定义与子关系三元组不受影响）。
   - 扩展 `COURSE_ALIAS_RULES` 覆盖九学科高频简称/中英文缩写（如 `mysql -> MySQL`、`springboot -> SpringBoot`、`vue -> Vue`、`js -> JavaScript`、`dom -> DOM`、`rag -> RAG`、`langchain -> LangChain`、`tcp/ip -> TCP/IP 体系结构`、`大o -> 复杂度的大O表示法`、`黑盒 -> 黑盒测试`、`白盒 -> 白盒测试`、`ddl -> DDL（表操作）` 等）。
   - 严格保持 `AnswerPreparationCoordinator.retrieveSnapshot(question, rawOrder)` 对消融实验的 `enhanceInteractive=false` 隔离边界。
3. **前端最短桥梁路径与二跳扩展优选（`frontend/src/domain/graphAlgorithms.ts`）**：
   - 在 `findEntityBridgePath` 与 `selectSpecificNeighborsForExpansion` 中加入轻量确定的 `GENERIC_HUB_ENTITIES` 信息量折扣系数（仅对中间桥梁节点与二跳扩展候选生效，不改变起止节点匹配），使连接两个具体概念的最短桥梁优先经过专有概念（如 `ChatPromptTemplate`、`黑盒测试`），而非退化成“概念 A -> `Linux操作系统` -> 概念 B”。

#### Step 5.3：双层证据与中文学科 UI 展现、全站去 SE 单科锁死
1. **中文学科徽章展示**：
   - `frontend/src/api/types.ts`：`TripleProvenance` 新增 `subjectId?: string; subjectName?: string;`。
   - `frontend/src/domain/citationAlignment.ts`：保留 `formatTripleProvenanceSource` 原有输出格式确保原有单测全绿，同时新增 `formatTripleProvenanceSubject(provenance)` 工具函数。
   - `GraphEvidenceDrawer.vue`、`CitationInlinePopover.vue`、`TutorAnswerCard.vue`、`TutorView.vue`：当存在 `provenance.subjectName` 时展示中文学科徽章（如 `软件测试`、`MySQL与数据库`），明确标注三元组所属学科与课件页码。
2. **知识图谱页与助教跨学科交互改造**：
   - `GraphView.vue`：提供覆盖九门学科的热门实体快捷切换芯片（例如：`黑盒测试`、`MySQL`、`SpringBoot`、`Vue`、`Python`、`Shell`、`TCP`、`RAG`、`动态规划`），并允许通过学科分类快速点选；默认进入无 `?entity=` 参数时优先选取已启用课程首个知识点 `graphEntity`（或默认九科代表概念，保证与 `GraphView.test.ts` 中显式传 `?entity=需求分析` 测试 100% 兼容）。
   - `DashboardView.vue`、`LoginView.vue`、`TutorView.vue`、`TutorComposer.vue`、`TutorAvatarStage.vue`、`TutorMessageList.vue`、`WrongQuestionWorkbenchModal.vue`、`FeynmanTeachBackPanel.vue`、`conceptComparison.ts`、`StudentGuideView.vue`：
     - 将“围绕软件工程课程”“把软件工程学扎实”升级为“覆盖九门计算机核心学科的多学科智能学习平台”表述；
     - `conceptComparison.ts` 更新典型双概念对比预设为跨学科高频辨析组（如 `黑盒测试 vs 白盒测试`、`MySQL DDL vs DML`、`HTTP GET vs POST`、`JavaScript DOM vs BOM`、`TCP vs UDP`、`分治算法 vs 动态规划`）；
     - 确保严格符合 `compliance-guard.test.ts` 与双主题样式标准。

---

## 四、平台课程内容全量切换（Flyway `V24`）

### 4.1 九门中文学科目录与图谱实体对齐矩阵

全部 9 门课程 `enabled = TRUE`、`graph_space_id = 3`，固定 `term = '2026 秋季'`，每门配置 **2 个章节、4 个核心知识点（共 36 个知识点与 36 个 3 段式教学小节）、含无环 DAG 先修关系 `prerequisites_json`、至少 36–45 道覆盖各知识点的复习客观题（`source = 'MULTI_SUBJECT_SEED'`，严格通过 `QuestionPayloadValidator`）与干扰项错因诊断 `quiz_option_diagnosis`**：

| 序号 | `course.code` | 中文课程名称（前端主显示） | 关联图空间 | 核心知识点（4 个/科，全部验证精确命中 Space 3） | 典型先修依赖 (DAG) |
| :-: | :--- | :--- | :-: | :--- | :--- |
| 1 | `SUBJ-01-TESTING` | 软件测试 | 3 | `软件测试`、`软件测试原则`、`黑盒测试`、`软件缺陷` | 软件测试 → 软件测试原则 → 黑盒测试 → 软件缺陷 |
| 2 | `SUBJ-02-MYSQL` | MySQL与数据库 | 3 | `MySQL`、`SQL`、`DDL（表操作）`、`DML` | MySQL → SQL → DDL（表操作） → DML |
| 3 | `SUBJ-03-JAVA` | Java与后端开发 | 3 | `HTTP协议`、`Tomcat`、`Spring`、`SpringBoot` | HTTP协议 → Tomcat → Spring → SpringBoot |
| 4 | `SUBJ-04-WEB` | Web前端与Vue | 3 | `JavaScript`、`DOM`、`BOM`、`Vue` | JavaScript → DOM / BOM → Vue |
| 5 | `SUBJ-05-PYTHON` | Python与数据分析 | 3 | `Python`、`Anaconda`、`PyCharm`、`数据挖掘` | Python → Anaconda → PyCharm / 数据挖掘 |
| 6 | `SUBJ-06-LINUX` | Linux操作系统 | 3 | `Linux操作系统`、`Shell`、`ls命令`、`grep命令` | Linux操作系统 → Shell → ls命令 → grep命令 |
| 7 | `SUBJ-07-NETWORK` | 计算机网络 | 3 | `计算机网络`、`分组交换`、`TCP/IP 体系结构`、`路由器` | 计算机网络 → 分组交换 → TCP/IP 体系结构 → 路由器 |
| 8 | `SUBJ-08-AI-RAG` | 大数据与人工智能 | 3 | `RAG`、`余弦相似度`、`LangChain`、`ChatPromptTemplate` | RAG → 余弦相似度 → LangChain → ChatPromptTemplate |
| 9 | `SUBJ-09-DSA` | 数据结构与算法 | 3 | `算法`、`复杂度的大O表示法`、`分治算法`、`动态规划` | 算法 → 复杂度的大O表示法 → 分治算法 → 动态规划 |

### 4.2 数据库迁移与后端多学科隔离检查

1. **`V24__multi_subject_space3_switch.sql`**：
   - 将既有 `SE-2026-FALL` 设为停用：`UPDATE course SET enabled = FALSE WHERE code = 'SE-2026-FALL';`（保留全部存量记录不删除）。
   - 幂等写入上述 9 门课程（含 `teaching_dashboard_config`）、18 个章节、36 个知识点及对应 `prerequisites_json`（通过子查询动态回填本课程内真实数字 ID）、36 节 3 段式结构化学习小节（正文 > 400 字且客观真实对照各科课件要点）、45 道客观题（涵盖单选/多选/判断，每题选项/答案/解析完整）及对应的 `quiz_option_diagnosis` 静态错因映射。
   - 编写 `MultiSubjectSpace3MigrationTest.java` 在 H2 MySQL 模式下验证迁移成功、36 知识点 `graph_entity` 非空、DAG 无环且 45 道题全数通过 `QuestionPayloadValidator.validate(...)`。
2. **后台课程与图空间权限放开 `{1, 3}`**：
   - `AdminPayloads.CourseRequest` 将 `@Max(1)` 放宽为 `@Min(1) @Max(3)`；
   - `AdminService` 校验 `graphSpaceId` 仅允许 `{1, 3}`（传入 `2` 等未开放课程空间仍返回 `400 Bad Request`），`copyCourse` 真实持久化 `r.graphSpaceId()` 而非写死 `1`。既支持管理员正常维护 9 门 `graph_space_id = 3` 的课程，又保证既有 `AdminStudyWorkflowTest` L227–231（传 `graphSpaceId=2` 期望 `400`）零改动通过！
   - `AdminCoursePanel.vue` 更新辅助说明为区分图空间 1 与图空间 3 的合理提示并展示当前 `course.graphSpaceId`。
3. **跨模块 `c.enabled = TRUE` 一致性收口**（确保停用软工后不污染当前学习数据，切回软工后自动恢复显示）：
   - `DashboardController` + `QuizAttemptMapper` / `WrongQuestionMapper`：学生概览统计（答题总数、正确率、近 7 日活跃、未掌握错题数）仅计入 `course.enabled = TRUE` 所属题目（先排查 H2 单测最小建表约束后再稳妥修改或新增过滤方法）。
   - `RecommendationService`：`all = points.selectList(...)` 增加 `.inSql("course_id", "SELECT id FROM course WHERE enabled = 1")`。
   - `AdminContentAuditMapper`：未传 `courseId` 查总表时追加 `<if test="courseId == null">c.enabled = TRUE</if>`，明确传入 `courseId=1` 仍可审计软工历史课程（兼容 `AdminCoverageAuditTest`）。
   - `TutorUnresolvedQuestionService.java` L266、`QuizService.java` L225、`TeachingDashboardMapper.java` L60、AI 提示词系统消息中的“软件工程课程/软件工程基础”统一升级为通用的计算机多学科课程表述（如`计算机与软件工程课程`）。
   - `AdminCoverageAuditView.vue` 与其他管理端下拉默认只列或优先高亮启用课程（并标识已停用历史课程），学生端 `/courses`、`/practice`、`/adaptive-practice`、`/mastery-map`、`/learning-report` 可在全部 9 门中文学科间流畅切换。

---

## 五、环境配置与版本档案

1. **环境变量（`.env.local`）**：
   - 调整为 `PYTHON_KNOWLEDGE_SPACE_ID=3`、`NEBULA_SPACE_ID=3`。
   - 保持 `backend/*/application.yml` 与 Python `Settings` 单元测试默认值为 `1`，确保脱离 `.env.local` 运行 `mvn test` / `unittest` 零外部依赖冲突。
2. **健康检查脚本升级（`scripts/check-knowledge-ready.ps1`）**：
   - 增加 `spaceId == 3` 时的探活实体（例如 `黑盒测试` 或 `RAG`），保留 `spaceId == 2`（`订票`）与 `spaceId == 1`（`需求分析`）逻辑。
3. **软件工程版本远程快照**：
   - 不采用本地回退脚本；软件工程版本全量源码与 `software_learning` 数据库 SQL 已提交并推送至 `origin` 的 `archive/software-engineering-v23` 分支与 `v23-software-engineering` 标签。

---

## 六、交付物与验收标准

1. **NebulaGraph 物理验证**：`multi_subject_kg`（`space_id = 3`）包含 `2,462` 条通过边、`3,389` 个实体顶点；`space_id = 1` 与 `space_id = 2` 原封不动。
2. **Python Bridge 单测**：全量通过且新增 `space_id = 3` 中文 `subjectName` 溯源与多空间路由单测。
3. **Java 四模块全量单测（JDK 21）**：全量 0 失败，新增 `MultiSubjectSpace3MigrationTest` 验证 H2 兼容与 9 门学科 36 知识点 / DAG / 题目合法性。
4. **前端全量单测 + 样式/构建/UI 巡检**：Vitest 全绿（含 `compliance-guard.test.ts` 与 `graphAlgorithms.test.ts` / `citationAlignment.test.ts` / 证据组件新增 `subjectName` 用例）、`0 missing classes`、`0 !important`、`0 chunk warning`、`authenticated-ui-smoke.mjs` 双视口全绿。
5. **真实全栈切换核验**：实库运行 `V24` 迁移、接口实测 `/api/courses` 返回 9 门中文学科、`/api/knowledge/graph` 返回 `space 3` 三元组与中文 `subjectName` 课件溯源、核验 `space 1` 与 `space 2` 图数据及远程 `v23-software-engineering` 归档均完整有效。
