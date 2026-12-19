# 四篇 JCR Q1 顶刊文献全量融合：架构设计与分阶段执行计划

> **状态**：已审批待执行（供切换模型按里程碑 M1 → M4 逐阶段落地）  
> **基准基线**：`master` @ `c05c59d`（含工作区持久化、历史拒答免疫修复、全高遮罩推拉抽屉与 Scheme A1 本机 Diff 评审）  
> **目标分支**：`feat/four-q1-papers-integration`（由 M1 开工时从 `master` 切出）  
> **数据库迁移**：严格维持 **0 新增 Flyway 脚本**（锁定 **24** 个迁移脚本 / `V24__multi_subject_space3_switch.sql`）  
> **技术栈**：Java 21 + Spring Boot 3/4 + `io.agentscope:2.0.5` + Spring Cloud Gateway + Python FastAPI (`python-knowledge-bridge`) + NebulaGraph + MySQL 8 (`ONLY_FULL_GROUP_BY`) + Redis 6/7 (单键 ACL) + Vue 3 + TypeScript  
> **兼容模型**：本地 `Qwen/Qwen3.5-2B`（`16000` Token 预算）与云端 `DeepSeek` 双模型兼容

---

## 第 1 章：文献元信息、理论映射与毕设四层学术闭环

本章梳理 `D:\develop\PythonProject\pythonallwork\毕设\主要参考文献` 最新加入的 4 篇 **JCR Q1 / 中科院一区 TOP** 期刊论文，及其如何与本平台既有架构耦合形成严密的**四层理论与工程闭环**：

### 1.1 四篇核心参考文献清单

| 层级 | 编号 | 完整文献信息（作者 / 标题 / 期刊 / 年份 / DOI） | 对应本地 PDF 文件 | 核心吸收机制 |
| :--- | :--- | :--- | :--- | :--- |
| **检索层** | **论文 1** | Wenyu Huang, Guancheng Zhou, Mirella Lapata, Pavlos Vougiouklis, Sebastien Montella, Jeff Z. Pan*. *Prompting large language models with knowledge graphs for question answering involving long-tail facts*. **Knowledge-Based Systems**, Vol. 324, 113648, **2025**. DOI: `10.1016/j.knosys.2025.113648` | `Prompting large language models with knowledge graphs for question(KG增强问答）.pdf` | `(实体, 关系)` 意图对齐、弱教学目录边降权、单实体同关系簇配额轮转（防高频关系刷屏）、`KG Triples + Courseware Verbatim Passages (provenance.evidenceQuote)` 双源融合降低事实矛盾/幻觉率（论文实测 `C = 0.092`），以及 `KM / eKM / rKM` 多事实分层评测。 |
| **表达层** | **论文 2（KGCDP-T）** | Huan Rong, Shengjie Sun*, Tinghuai Ma*, Di Jin, Victor S. Sheng. *KGCDP-T: Interpreting knowledge graphs into text by content ordering and dynamic planning with three-level reconstruction*. **Knowledge-Based Systems**, Vol. 284, 111297, **2024**. DOI: `10.1016/j.knosys.2023.111297` | `KGCDP-T Interpreting knowledge graphs into text by content ordering and（三元组分组排序）.pdf` | 解决 `>= 5` 条扁平无序三元组输入本地 `Qwen/Qwen3.5-2B` 时主语跳跃、边界条件丢失与覆盖率下降问题（论文表 2 显示 6 条三元组加入 Group Planning + Triple Coverage 后 BLEU-2 从 `0.5696` 升至 `0.7095`）。在 Java 层实现免训练 `< 2ms` 的 **Group Planning（核心主概念组 → 对比概念组 → 二跳子概念细化组“先总后分” → 先修背景组）** + **五槽位教学静态拓扑排序** + **Triple Coverage 归一化去重**，并复用到助教问答、费曼追问与错题归因。 |
| **推荐与 SRL 层** | **论文 3（PAIRS-SRL）** | Shao-Chen Chang*, Ngoc Diep Dao. *An intelligent recommender system based on K-nearest neighbors to foster self-regulated learning and reduce cognitive load in online higher education*. **Computers & Education**, Vol. 240, 105470, **2026**. DOI: `10.1016/j.compedu.2025.105470` | `An intelligent recommender system（个性化推荐）.pdf` | 围绕 Zimmerman 自我调节学习（SRL：`Forethought 计划 → Performance 执行 → Self-reflection 反思`）闭环，引入确定性四象限学情状态分层、**红/黄/绿三色“引导式自主权（Guided Autonomy）”**、**防盲目刷题试错路由**（未读教材或先修未解锁时优先路由至小节精读/证据微课而非硬编码跳刷题）、**`L6（推荐）→ L7（一键采纳进今日计划）→ L8（完成任务）→ L1（再诊断反思）` 行为跃迁闭环**、先修就绪优先的每日计划生成，以及**章节掌握度横向对比条 + 反向 BFS 已裁剪达标先修节点减负量化提示**。 |
| **教学交互与实证评估层** | **论文 4（AMS vs. PMS）** | Jinfang Liu, Yi Zhang*, Wei Li, Qiyun Wang, Pingxiu Niu, Xue Zhang. *Adaptive vs. planned metacognitive scaffolding for computational thinking: Evidence from generative AI-supported programming in elementary education*. **Computers & Education**, Vol. 241, 105473, **2026**. DOI: `10.1016/j.compedu.2025.105473` | `Adaptive vs. planned metacognitive scaffolding for computational（自适应与元认知支架）.pdf` | 遵循最小帮助原则（Minimal-Help Rule）对抗“生成式 AI 自动化偏见（Automation Bias）”；吸收论文第 6.4/7 节核心实证结论——**课中自适应元认知支架（`AMS`：`Planning 拆解 → Monitoring 监控 → Adjusting 降坡度线索 → Fading 掌握消退`，迁移成绩高 $\eta_p^2 = 0.232$ 且内在负荷最低 `ICL = 3.440`）+ 课后计划型结构化微反思（`PMS`：任务收敛后一句话微费曼复述与 L3 提示解锁前轻量自解释确认，关联负荷最高 `GCL = 5.760`）时序混合架构**；在 `/evaluation` 扩展 **三维主观认知负荷量表（`ICL / ECL / GCL`）** 与匿名 CSV 导出，并在管理端智能体观测台暴露支架阶段分布与防抄答案拦截统计。 |

### 1.2 四层闭环总体架构图

```mermaid
flowchart TB
    subgraph L1["层一：检索层 (论文 1 · KBS 2025)"]
        P1A["P1-A: ER 意图对齐 + 弱目录边降权 + 关系簇配额轮转"]
        P1B["P1-B: 三元组 + provenance.evidenceQuote 双源融合"]
        P1C["P1-C: HYBRID_KG_PASSAGE 消融 + KM/eKM/rKM 指标"]
    end

    subgraph L2["层二：表达层 (论文 2 · KGCDP-T · KBS 2024)"]
        P2A["P2-A: TripleContentOrderingPlanner (去重 + 主题分组 + 五槽位拓扑)"]
        P2B["P2-B: KnowledgePromptLinearizer (锁定 1-based 角标 + 跨场景复用)"]
        P2C["P2-C: KG_LITERATURE 四臂消融 + entityOrderScore"]
    end

    subgraph L3["层三：推荐与自调节学习层 (论文 3 · PAIRS-SRL · C&E 2026)"]
        P3A["P3-A: 红/黄/绿三色引导自主权 + 防盲刷智能路由"]
        P3B["P3-B: L6 推荐 -> L7 一键采纳计划 -> L8 完成 -> L1 再诊断闭环"]
        P3C["P3-C: 章节掌握度横向对比条 + 反向 BFS 先修裁剪减负提示"]
    end

    subgraph L4["层四：教学交互与实证层 (论文 4 · AMS/PMS · C&E 2026)"]
        P4A["P4-A: AdaptiveMetacognitiveScaffoldPolicy (P->M->A->Fading + 防抄答案)"]
        P4B["P4-B: L3 提示自解释微门禁 + 课后 PMS 一句话微费曼反思卡"]
        P4C["P4-C: 三维认知负荷 ICL/ECL/GCL 评估导出 + 观测台支架指标"]
    end

    P1A --> P2A
    P1B --> P2B
    P2A --> P2B
    P2B --> P4A
    P4A --> P4B
    P4B -->|"回写 feynman_diagnosis_record"| P3A
    P3A --> P3B
    P3C --> P3B
    P3B -->|"再诊断驱动下一轮策略"| P4A
    P1C --> P2C
    P2C --> P4C
```

---

## 第 2 章：绝对不可逾越的基线与工程红线（一票否决清单）

执行 M1–M4 的任何模型都必须无条件遵守以下红线；任一条触犯均视为验证失败，必须回退修复：

### 2.1 Git 分支与零数据库迁移红线
- 当前干净基线：`master` @ `c05c59d`。
- M1 开工第一步必须从 `master` 切出独立特性分支 `feat/four-q1-papers-integration`，**严禁直接在 `master` 上提交**，**未经用户明确指令严禁推送远程**。
- **严格维持 0 新增 Flyway 迁移脚本**：`backend/learning-service/src/main/resources/db/migration` 必须严格锁定为 **24** 个 SQL 文件（最高版本 `V24__multi_subject_space3_switch.sql`）。
- 全部新增字段与指标统一复用既有 JSON/TEXT 列或 Redis 单键快照：
  - 文献消融指标：`ai_experiment.evaluation_json`
  - 三维主观认知负荷：`learning_evaluation_session.feedback` 结构化前缀标签 `[CL3D:ICL=x,ECL=y,GCL=z]`（匿名 CSV 仅导出数值列，不导出自由文本）
  - 推荐采纳来源：`daily_study_task.reason` 前缀（兼容既有 `StudyPlanService.CUSTOM_REASON_PREFIX = "助教建议 · "`）
  - 自适应支架会话态：Redis 单键 `slp:as:ams:{userId}:{sessionId}` + 有界内存降级

### 2.2 生产 Redis 6/7 单键 ACL 红线
- 任何新增或修改的 Redis 操作（包括 `AclSafeRedisScaffoldStateStore` 与 `AgentObservabilityStore`）**严格仅允许使用单键命令**：`GET`、`SET`（含 `EX` / `NX`）、`DEL`、`PING`。
- **绝对严禁**：`MGET` / `multiGet`、`HSET` / `HGET`、`RPUSH` / `LPOP` / `LRANGE`、`ZADD`、`INCR` / `DECR`、`SCAN`、`KEYS`、`EVAL` / `RedisScript` Lua 脚本。
- 必须同时提供有界内存降级实现（适配无 Redis 的单元测试与单机降级环境）。
- `slp:as:obs:overview` 必须兼容旧版 Redis 快照 JSON 反序列化（使用 `@JsonIgnoreProperties(ignoreUnknown = true)` 并保留所有历史 record 构造重载）。

### 2.3 外部只读、实验隔离与双模型 Token 预算红线
- **严禁触碰**外部 `Mecha-QA`、`edc` 源码目录以及 NebulaGraph `space_id=1, 2`（`WRITABLE_GRAPH_SPACES={3}`）。
- **既有实验接口零回归**：
  - 原 `/api/ai/compare`（`METHODS`：3 主模式 `DIRECT/TRIPLES/RANKED` + 4 既有消融 = 7 臂）与 `/api/ai/compare/qwen-matrix`（`QWEN_MATRIX`：6 臂）的返回条数、模式顺序、字段契约 **100% 保持不变**。
  - 注意 `AiExperimentController.RatingRequest` 设有 `@Size(max=8)` 限制！严禁向 `AnswerComparisonCoordinator.PRIMARY` 或 `ABLATIONS` 插入新模式；必须新增独立 `experimentType = "KG_LITERATURE"`（4 臂对照）与独立接口 `POST /api/ai/compare/literature`。
- **严禁**将 `DIRECT` / `TRIPLES` / `RANKED` 实验选择器引回日常 `/tutor` 界面。
- **保留 V19 与 503 语义**：NebulaGraph 在线返回 `triples: []` 时继续保留 V19 自动转交教师逻辑；Python Bridge / 图谱离线继续透出 `503` 诚实降级，绝不编造假图谱或假证据。
- **双模型 Token 预算保护**（兼顾本地 `Qwen/Qwen3.5-2B` 的 `16000` Token 上限与云端 `DeepSeek`）：
  - `evidenceQuote` 课件原文仅注入全局排序前 **6** 条有价值三元组，单条截断 `<= 110` 字符，归一化原文严格去重，全局原文增量上限 **`<= 660` 字符**；
  - `AdaptiveMetacognitiveScaffoldPolicy` 防自动化偏见支架**严禁拦截** `DOC_AUTHORING`、`LOCAL_FILE_INSPECT`、`STUDY_ACTION_HITL` 与 `/plan` 工作区写文件链路。

### 2.4 学术合规与 `frontend/tests/compliance-guard.test.ts` 禁用词红线
`frontend/tests/compliance-guard.test.ts` 会对核心前端视图、组件、领域文件以及 `README.md` 执行全文静态断言。**在任何被扫描的前端源码、界面文案、注释以及 `README.md` 中，绝对禁止出现以下任一子串**：

- `'SM-2'`
- `'机器学习知识追踪'`
- `'AI 预测掌握度'`
- `'采集生理信号'`
- `'已证明降低认知负荷'`
- `'系统已降低认知负荷'`
- `'系统提示词'`
- `'GROUNDED_ANSWER_V3'`、` 'EVIDENCE_SELECTION_V1'`
- `'每条答案必须明确包含对应三元组'`
- `'只输出 JSON，不输出标题、Markdown 或分析'`

**推荐合规表述口径**：
- 论文 3 四象限分层与红/黄/绿三色分层：诚实写为 **“借鉴 Chang & Dao (2026) PAIRS-SRL 框架的确定性多维阈值与先修拓扑分层规则”**（绝不虚构平台在线训练了 KNN 分类器）。
- 论文 3 先修路径裁剪提示：诚实写为 **“已自动跳过 N 个已达标先修节点（预计减少约 M 分钟重复学习步骤）”**（中性客观陈述，绝不宣称“已证明/系统已降低认知负荷”）。
- 论文 4 三维认知负荷量表：诚实写为 **“三维主观认知负荷评估（ICL 内在负荷 / ECL 外在负荷 / GCL 关联负荷，1–7 分自评）”**。
- 遗忘衰减规则：继续统一表述为 **“14 天记忆半衰期确定性规则”**（严禁出现禁用缩略词）。

### 2.5 前端 UI、设计系统与样式门禁红线
- 保持学生端 5 大顶层导航、管理员 3 大顶层工作台结构不变。
- 保持 `TutorWorkspaceDrawer.vue` 全高遮罩推拉抽屉与 `TutorAvatarStage.vue` 动态避让机制，严禁在 `/tutor` 新增第二个右侧抽屉。
- 严格满足：**`0 !important`**、**`0 missing classes`**（`node scripts/scan-vue-classes.mjs --check`）、**`0 chunk warning`**（`npm run build`）、**`0` 原生 `v-html`**、兼容浅色/暗黑双主题。

---

## 第 3 章：12 项全量融合功能（`P1-A` ~ `P4-C`）详细算法、DTO 契约与源码落点

本章所有路径均相对于仓库根目录 `d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform`。

---

### 3.1 `P1-A`：实体-关系簇配额轮转与弱教学目录边降权

- **目标文件**：`backend/ai-service/src/main/java/edu/wfust/learning/ai/KnowledgeRetrievalEnhancer.java`
- **精确改动**：
  1. 在 `prioritizeTriples(question, triples, plan, historyEntities, bridgeTargets)` 中识别查询关系倾向：
     - **对比类**（正则匹配 `区别|对比|异同|不同|优缺点|相比`）：包含 `区别|对比|特点|优势|缺点|适用|特征` 等谓词权重 **`+0.08`**；
     - **流程机制类**（`流程|步骤|如何|过程|阶段|怎么`）：包含 `步骤|流程|阶段|输入|输出|实现|规则|处理逻辑` 等谓词权重 **`+0.10`**；
     - **边界约束类**（`条件|限制|注意|前提|禁忌|为什么不能`）：包含 `条件|约束|注意|限制|边界|禁止|前提|风险|适用` 等谓词权重 **`+0.12`**；
     - **目录结构询问**（`章节|目录|哪一章|哪一节|大纲`）：标记 `catalogQuery = true`。
  2. 当 `!catalogQuery` 时，对纯目录归属弱谓词（`所属章节|所属小节|所属篇|章节归属|目录位置|包含小节`）施加 **`-0.18`** 降权，避免纯导航边挤占概念解释、规则与对比边。
  3. 新增包级可见静态方法：
     ```java
     static <T> List<T> applyRelationClusterQuota(
             List<T> sortedItems,
             Function<T, String> clusterKeyExtractor,
             int quotaPerCluster
     )
     ```
     （或在 `KnowledgeRetrievalEnhancer` 内部对 `List<ScoredTriple>` 提供 `applyRelationClusterQuota(List<ScoredTriple> sorted, int quotaPerCluster)`，默认 `quotaPerCluster = 2`）：
     - 簇键：`normalize(triple.subject()) + "\u0001" + normalize(triple.predicate())`；
     - **两趟轮转算法**：
       - 第一趟按 `effectiveScore` 降序遍历，若当前簇已入选 `< quotaPerCluster`（默认 `2`），放入 `primaryBucket` 并计数 +1，否则暂存 `overflowBucket`；
       - 第二趟将 `overflowBucket` 按原 `effectiveScore` 降序完整追加至 `primaryBucket` 末尾。
     - **保证**：总返回条数不减少、高分核心属性多维覆盖优先、100% 兼容既有召回率单测。

---

### 3.2 `P2-A`：KGCDP-T 免训练三元组主题分组与五槽位拓扑排序器

- **新建文件**：`backend/ai-service/src/main/java/edu/wfust/learning/ai/TripleContentOrderingPlanner.java`
- **关键调用位置**：在 `KnowledgeRetrievalEnhancer.retrieve(...)` 末尾（`prioritizeTriples` 执行之后、构造返回 `PythonKnowledgeResponse` 之前）调用：
  ```java
  List<PythonTriple> ordered = TripleContentOrderingPlanner.orderTriples(
          question, prioritized, plan.explicitNormalized(), bridgeTargets);
  ```
  > **核心架构不变式**：必须在 `TutorAgentOrchestrator` 调用 `reqCtx.recordKnowledge(initialKnowledge)` **之前**定序完成。这样才能保证 LLM Prompt 中的 `[1]..[N]`、SSE `knowledge` 事件载荷、前端引文抽屉列表顺序与 `GroundedEvidenceValidator` 越界引文清洗的 1-based 编号 **100% 精确一致，零角标错位**。
- **三阶段确定性规划算法（纯内存计算，耗时 `< 2ms`）**：
  1. **阶段 1 — Triple Coverage 归一化去重**：
     - 键为 `(normalize(subject), normalize(predicate), normalize(object))`；
     - 若出现重复三元组，保留 `provenance.evidenceQuote()` 更完整者（非空且长度更长）；原文长度相同时保留 `score()` 更高者（同分保留先出现者）。
  2. **阶段 2 — Group Planning（主题分组与组间话语排序）**：
     - 按 `normalize(subject)` 聚合为 `TripleTopicGroup(String topicKey, String displaySubject, TopicRole role, double maxScore, int firstAppearance, List<PythonTriple> triples)`；
     - 组角色枚举 `TopicRole` 与优先级 `roleRank`：
       - `PRIMARY_FOCUS`（rank = 1）：问题主焦点实体（命中 `explicitNormalized` 且最早出现在问题或分数最高，非对比题最多 1 个主焦点；若无显式实体，则取 `maxScore` 最高且非弱目录噪声的主语）；
       - `CONTRAST_FOCUS`（rank = 2）：对比型问题（命中 `区别|对比|异同|不同|优缺点|相比`）中的第二及后续命中 `explicitNormalized` / 问题正文出现的焦点实体；
       - `CHILD_ELABORATION`（rank = 3）：由一跳主概念通过桥接发现的 `bridgeTargets` 二跳子概念组（实现“先总后分”的层次展开）；
       - `CONTEXT_SUPPORT`（rank = 4）：其余关联与先修支撑概念组。
     - 组间排序键：`(roleRank ASC, maxScore DESC, firstAppearance ASC)`。
  3. **阶段 3 — Static Planning（组内五槽位教学认知拓扑排序）**：
     - 枚举 `CognitiveSlot`：
       1. `SLOT_1_TAXONOMY_PREREQ`：谓词命中 `属于|分类|类型|先修|前置|基础|依赖|归类|划分`
       2. `SLOT_2_DEFINITION_ESSENCE`：谓词命中 `定义|含义|实质|是指|概念|本质|表示|作用|目的|简介|说明|描述`
       3. `SLOT_3_STRUCTURE_COMPONENT`：谓词命中 `包含|包括|组成|构成|元素|结构|子系统|组件|字段|成员`
       4. `SLOT_4_MECHANISM_RULE`：谓词命中 `流程|步骤|阶段|实现|处理逻辑|规则|算法|语法|用法|机制|方法|原理|计算|执行`
       5. `SLOT_5_BOUNDARY_CONSTRAINT`：谓词命中 `条件|约束|注意|限制|边界|禁止|缺点|风险|前提|适用|例外|禁忌|错误` **或** `triple.provenance() != null && triple.provenance().qualifiers() != null && !triple.provenance().qualifiers().isEmpty()`
     - 默认未命中上述词表时落入 `SLOT_4_MECHANISM_RULE`（当 `qualifiers` 为空时）或 `SLOT_5_BOUNDARY_CONSTRAINT`（当 `qualifiers` 非空时）。
     - 组内按 `(slot.ordinal() ASC, originalPrioritizedIndex ASC)` 稳定排序，使**规则（Slot 4）与其边界限定条件（Slot 5）紧邻成对输出**。
  4. **公开工具 API**（供 `KnowledgePromptLinearizer`、`FeynmanEvaluationService` 与 `WrongQuestionAnalyzeService` 直接复用）：
     - `public static List<PythonTriple> orderTriples(String question, List<PythonTriple> triples, Set<String> explicitNormalized, List<String> bridgeTargets)`
     - `public static List<TripleTopicGroup> groupOrderedTriples(String question, List<PythonTriple> triples, Set<String> explicitNormalized, List<String> bridgeTargets)`
     - `public static CognitiveSlot classifySlot(PythonTriple triple)`

---

### 3.3 `P1-B` + `P2-B`：三元组 + 课件原文（Evidence Quote）双源分组线性化与跨场景复用

- **新建文件**：`backend/ai-service/src/main/java/edu/wfust/learning/ai/KnowledgePromptLinearizer.java`
- **双源分组渲染规范**（严格保持全局 1-based `[idx]` 编号与输入列表下标一一对应）：
  ```text
  【主题组 1：数据流图DFD（核心概念）】
  [1] 数据流图DFD — 定义 — 用图形化方式描述系统内数据流动与加工变换 ｜ 课件原文：“数据流图（DFD）是一种图形化工具，用于描绘信息流和数据从输入移动到输出的过程中所经受的变换。”
  [2] 数据流图DFD — 包含 — 加工、数据流、数据存储、外部实体
  【主题组 2：加工（细化展开）】
  [3] 加工 — 命名规则 — 采用动宾短语描述处理动作 ｜ 课件原文：“每个加工名应简洁明确，通常采用动宾结构……”（限定：仅针对顶层与子图加工）
  ```
- **核心常量与预算守卫**（适配本地 `Qwen/Qwen3.5-2B`）：
  - `MAX_QUOTED_TRIPLES = 6`：单次提示最多为全局排序前 **6** 条符合条件的三元组附加课件原文；
  - `MAX_SINGLE_QUOTE_CHARS = 110`：单条 `evidenceQuote` 超过 110 字符时智能截断并加 `…`；
  - `MAX_TOTAL_QUOTE_CHARS = 660`：累计注入原文字符数达到 660 字符后停止继续附带原文；
  - **价值过滤与去重**：仅当 `quote.length() > object.length() + 6`（确实补充了上下文语境而非机械复读宾语）且 `normalize(quote)` 未被前序已注入原文集合包含时才注入；
  - **限定词拼接**：若 `provenance.qualifiers()` 非空，截取前 2 条拼接简短提示 `（限定：...）`；
  - **安全清洗**：所有 `subject / predicate / object / quote` 中的控制换行压平为空格，防止伪造提示分隔符。
- **方法签名**：
  - `public static String formatGroupedDualSource(String question, List<PythonTriple> triples, int startIndex, boolean includeVerbatimQuotes)`
  - `public static String formatFlatTriples(List<PythonTriple> triples, int startIndex)`（供 `ABLATION_FLAT_TRIPLES` 消融对照组复用）
- **5 处全链路接入点**：
  1. `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java`：在 `buildUserMessage(...)` 中将初始知识证据段改为调用 `KnowledgePromptLinearizer.formatGroupedDualSource(request.effectiveQuestion(), reqCtx.allowedTriples(), 1, true)`；
  2. `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/GraphEvidenceTools.java`：在 `executeGraphRetrieve(...)` 返回工具增量证据时改为分组双源格式，**起始编号 `startIndex` 严格承接 `reqCtx` 当前已锁定证据偏移量**（严禁重置为 `1`）；
  3. `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerExecutionCoordinator.java`：在无工具降级交互问答 Prompt 组装中同步接入分组双源格式；
  4. `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java`：对 `missingTriples` 先通过 `TripleContentOrderingPlanner.orderTriples(...)` 按 `分类/定义 → 结构 → 规则 → 边界` 排序，再生成下一轮费曼漏点追问；
  5. `backend/ai-service/src/main/java/edu/wfust/learning/ai/WrongQuestionAnalyzeService.java`：将正确知识点关联三元组与学生误选干扰项三元组显式拆分为 `【正确概念核心证据组】` 与 `【易混干扰项辨析证据组】` 输入错题四步归因 Prompt。

---

### 3.4 `P1-C` + `P2-C`：文献四臂消融实验（`KG_LITERATURE`）与 `KM / eKM / rKM / entityOrderScore` 指标

#### （1）`ai-service` 侧改动
1. `backend/ai-service/src/main/java/edu/wfust/learning/ai/QaMode.java`：
   - 新增 3 个枚举值：
     - `ABLATION_FLAT_TRIPLES`（未分组平铺三元组基线）
     - `ABLATION_KGCDP_GROUPED`（KGCDP-T 主题分组 + 五槽位拓扑排序，不含原文）
     - `HYBRID_KG_PASSAGE`（KGCDP-T 分组拓扑排序 + 课件原文双源融合）
   - `experimentOnly()` 对这 3 个模式均返回 `true`；`requiresRawOrder()` 返回 `false`；`injectsScores()` 返回 `false`。
2. `backend/ai-service/src/main/java/edu/wfust/learning/ai/PromptStrategy.java`：
   - `ABLATION_FLAT_TRIPLES`：渲染平铺编号列表（`KnowledgePromptLinearizer.formatFlatTriples(triples, 1)`）；
   - `ABLATION_KGCDP_GROUPED`：先经 `TripleContentOrderingPlanner.orderTriples(...)` 排序，再以 `includeVerbatimQuotes = false` 线性化；
   - `HYBRID_KG_PASSAGE`：先经 `TripleContentOrderingPlanner.orderTriples(...)` 排序，再以 `includeVerbatimQuotes = true` 线性化；
   - **严禁修改** `DIRECT / TRIPLES / RANKED` 与既有 4 个 `ABLATION_*` 模式的 Prompt 模板。
3. `AnswerComparisonCoordinator.java`、`AnswerService.java`、`AiController.java`：
   - **严禁改动** `AnswerComparisonCoordinator.PRIMARY`（3 臂）与 `ABLATIONS`（4 臂）常量！
   - 新增方法 `List<AnswerResponse> compareLiterature(String question, Runnable requireConfigured)`：
     - 共享同一次检索快照（`preparation.retrieveSnapshot(question, false)`），按顺序并行提交 **4 臂**：
       `List.of(QaMode.DIRECT, QaMode.ABLATION_FLAT_TRIPLES, QaMode.ABLATION_KGCDP_GROUPED, QaMode.HYBRID_KG_PASSAGE)`；
     - 在 `AiController` 新增端点 `POST /api/ai/compare/literature`（权限与既有 `/api/ai/compare` 一致，调度域锁定 `BulkheadDomain.COMPARE_EXPERIMENT`）。

#### （2）`learning-service` 侧改动（0 表结构变更，复用 `ai_experiment.evaluation_json`）
1. `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/ExperimentMetrics.java`：
   - 扩展 `Scores` record：
     ```java
     public record Scores(
             Double rougeL,
             Double bleu4,
             Integer bleuOrder,
             Double entityRecall,
             String tokenizer,
             Double km,
             Double eKm,
             Double rKm,
             Double entityOrderScore
     ) {
         /** 兼容既有 5 参调用与历史单测 */
         public Scores(Double rougeL, Double bleu4, Integer bleuOrder, Double entityRecall, String tokenizer) {
             this(rougeL, bleu4, bleuOrder, entityRecall, tokenizer, null, null, null, null);
         }
     }
     ```
   - 指标精确公式（设去重非空 `expectedEntities` 列表长度为 $M$，回答文本中命中的子集大小为 $H$）：
     - 若 $M = 0$：`km = eKm = rKm = entityOrderScore = null`；
     - 若 $M \ge 1$：
       - `km`：$H \ge 1 ? 1.0 : 0.0$（Knowledge Match，至少命中 1 个期望实体）；
       - `eKm`：$H == M ? 1.0 : 0.0$（Exact Knowledge Match，全部期望实体精确命中）；
       - `rKm`：`round(H / (double) M)`（Ratio Knowledge Match，命中比例）；
       - `entityOrderScore`：提取已命中实体按 `expectedEntities` 顺序对应的首次出现字符下标数组 $p_0, p_1, \dots, p_{H-1}$：
         - 当 $M == 1$：`km`；
         - 当 $M \ge 2$ 且 $H == 0$：`0.0`；
         - 当 $M \ge 2$ 且 $H == 1$：`0.5`；
         - 当 $H \ge 2$：统计逆序对数量 $\text{inv} = |\{(i,j) : i < j \land p_i > p_j\}|$，计算 `round(1.0 - (2.0 * inv) / (H * (H - 1)))`。
2. `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/FixedExperimentSuite.java`：
   - 扩展 `CaseItem` record 增加 `Integer factCountTier`（`1, 2, 3, 4` 其中 `4` 表示 `> 3` 条事实的多跳/长尾题）与 `List<String> expectedEntities`，**保留原 4 参构造器**：
     `public CaseItem(String caseId, String question, String sourceSection, String knowledgePoint)`；
   - 更新 `SUITE_VERSION = "2026.2"`；
   - 为既有 8 道用例补齐 `factCountTier` 与 `expectedEntities`，并新增 2 道多事实对比/规则题：`BLACK_WHITE_BOX_COMPARE`（`factCountTier = 4`）与 `DFD_PROCESS_RULES`（`factCountTier = 4`）。
3. `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/AiComparisonClient.java`：
   - 新增 `compareLiterature(String question, String authorization)` 调用 `ai-service` 的 `POST /api/ai/compare/literature`。
4. `backend/learning-service/src/main/java/edu/wfust/learning/platform/experiment/AiExperimentController.java`：
   - 第 63 行允许集合扩展为 `Set.of("METHODS", "QWEN_MATRIX", "KG_LITERATURE")`；
   - 当 `experimentType.equals("KG_LITERATURE")` 时禁止 `includeAblations == true`（与 `QWEN_MATRIX` 一致抛 `400`）；
   - 调用 `ai.compareLiterature(question, authorization)`，因返回 4 臂完全满足 `RatingRequest @Size(max=8)` 无需放宽约束；
   - 在 `evaluation.note` 中注明中文客观口径：`文献四臂消融：DIRECT / 平铺三元组 / KGCDP-T 分组拓扑 / 双源原文融合；评测包含中文字符级 ROUGE-L、BLEU、KM/eKM/rKM 与实体提及顺序一致性（Order）。`
   - 若 `ExperimentExport.java` 需要导出新增列，在 `evaluation` JSON 或导出列中按向后兼容方式追加 `km, eKm, rKm, entityOrderScore`。

#### （3）`frontend` 侧改动
- `frontend/src/api/types.ts`、`frontend/src/views/ExperimentsView.vue`、`frontend/src/components/ExperimentComparisonCharts.vue`、`frontend/src/components/ExperimentResultGrid.vue`：
  - 新增实验类型选项：`文献四臂消融（分组排序 × 双源原文）`（`KG_LITERATURE`）；
  - 结果卡片与对比图表兼容展示 `KM`、`eKM`、`rKM`、`Order（实体顺序一致性）`、耗时（`ms`）与 `factCountTier` 多事实分层标签。

---

### 3.5 `P3-A`：红/黄/绿三色“引导式自主权”分层与防盲刷智能路由

- **涉及文件**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/CognitiveDiagnosisMapper.java`
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/recommendation/RecommendationService.java`
  - `frontend/src/api/types.ts`
  - `frontend/src/views/RecommendationsView.vue`
- **后端精确改动**：
  1. 在 `CognitiveDiagnosisMapper` 新增 `@Select` 方法 `sectionResourcesByUser(@Param("userId") long userId)`，一次性查出该学生在所有启用课程知识点下的小节与已发布微课状态（返回 `List<SectionResourceRow>`，直接复用现有 `SectionResourceRow` record，兼容 MySQL 8 `ONLY_FULL_GROUP_BY` 与 H2）。
  2. 在 `RecommendationService` 中：
     - **保留既有 6 参构造器与 7 参构造器原封不动**！
     - 在 `@Autowired` 主构造器末尾通过 `ObjectProvider<CognitiveDiagnosisMapper>` 可选注入 `diagnosisMapper`（为 `null` 时自动优雅降级，确保全部既有单测零破坏）。
     - 计算课程先修图各节点出度 `outDegree` 与 `maxOutDegree`；对先修已满足的基础枢纽节点增加归一化出度权重 `+ 8.0 * (outDegree / maxOutDegree)`。
     - 扩展 `Recommendation` record，**必须保留既有 6 参和 10 参构造器重载**：
       ```java
       public record Recommendation(
               Long id, String title, String knowledgePoint, String kind, double score, String reason,
               Double peakMastery, Double effectiveMastery, Long daysSinceLastPractice, String reviewUrgency,
               String autonomyLevel, String autonomyLabel, String srlQuadrant,
               String primaryActionType, String primaryActionLabel, String primaryRoute,
               Long courseId, Long sectionId
       ) {
           public Recommendation(Long id, String title, String knowledgePoint, String kind, double score, String reason) {
               this(id, title, knowledgePoint, kind, score, reason, null, null, null, null,
                       null, null, null, null, null, null, null, null);
           }
           public Recommendation(Long id, String title, String knowledgePoint, String kind, double score, String reason,
                                 Double peakMastery, Double effectiveMastery, Long daysSinceLastPractice, String reviewUrgency) {
               this(id, title, knowledgePoint, kind, score, reason, peakMastery, effectiveMastery, daysSinceLastPractice, reviewUrgency,
                       null, null, null, null, null, null, null, null);
           }
       }
       ```
     - **确定性三色自主权分层与防盲刷路由规则**：
       - **红色 `RED`（`autonomyLabel = "必修筑基"`）**：满足以下任一条件 →
         1. `!missingPrereqs.isEmpty()`（前置未达标）；
         2. `attemptCount == 0 && sectionExists && !sectionCompleted`（零作答且未读对应小节）；
         3. `effectiveMastery < 40.0 && wrong >= 2 && sectionExists && !sectionCompleted`（低掌握高频错且未读小节）。
         - **防盲刷路由**：若存在未达标先修，主路由优先指向首个未达标先修的未读小节（`/courses?courseId={c}&sectionId={s}`），无小节则指向该先修练习；否则指向自身小节阅读（若有已发布证据微课则 `primaryActionType = "MICRO_LESSON"` 并给出直达路由）。
       - **黄色 `YELLOW`（`autonomyLabel = "自主调节"`）**：先修已满足，且满足 `40.0 <= effectiveMastery < 75.0` 或 `reviewUrgency ∈ {FADING, DUE}` 或 `(attemptCount == 0 && sectionCompleted)`。
         - 主动作依状态指向 `REVIEW`（到期复习 `/review`）或 `PRACTICE`（靶向练习 `/practice?knowledgePointId={id}`），同时前端提供自主选学副按钮（`回看小节` / `费曼自检`）。
       - **绿色 `GREEN`（`autonomyLabel = "稳固进阶"`）**：先修已满足且 `effectiveMastery >= 75.0 && "FRESH".equals(reviewUrgency) && wrong == 0`。主推高阶练习或图谱拓展。
     - **确定性四象限 `srlQuadrant`（诚实口径，非 KNN 黑盒）**：
       - `HIGH_FLUENCY`（稳固流畅：`effectiveMastery >= 75 && wrong == 0`）
       - `STEADY_BUILDING`（稳步构建：`40 <= effectiveMastery < 75` 或 `attemptCount > 0 && wrong <= 1`）
       - `FOUNDATION_NEEDED`（先修夯实：`!missingPrereqs.isEmpty() || attemptCount == 0`）
       - `HIGH_FRICTION_STRUGGLE`（卡壳待疏导：`effectiveMastery < 40 && wrong >= 2`）

---

### 3.6 `P3-B`：`L6 → L7 → L8 → L1` 一键“采纳至今日计划”闭环与先修就绪计划生成

- **涉及文件**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/StudyPlanMapper.java`
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/studyplan/StudyPlanService.java`
  - `frontend/src/views/RecommendationsView.vue`
  - `frontend/src/components/CognitivePathwayPanel.vue`
  - `frontend/src/views/StudyPlanView.vue`
- **精确实现**：
  1. **`StudyPlanMapper.PracticeCandidate` 与 SQL 增强**：在 `practiceCandidates(userId)` 查询中增加 `kp.prerequisites_json AS prerequisitesJson`（同步读取该用户已掌握知识点 `unlockMastery` 集合，以 `max(peakMastery, currentMastery) >= 60.0` 判定先修就绪，保持 V17“已解锁能力不回退”口径）；
  2. **`StudyPlanService.generate(userId, budget)` 排序升级**：排入 `PRACTICE` 候选时改为按 `(prereqReady DESC, effectiveMastery ASC)` 排序；对先修已就绪项将原因文案升级为 `"先修已就绪 · 当前保持估值 X%，建议靶向巩固"`，未就绪项标注 `"存在未达标先修，建议优先完成前置阅读"`；
  3. **前端一键 `L6 → L7` 采纳闭环**：
     - 在 `RecommendationsView.vue`（滚轮聚焦与列表双视图）与 `CognitivePathwayPanel.vue` 路径步骤卡增加「加入今日计划」按钮，直接复用既有 `POST /api/study-plans/today/items`；
     - 映射规则：`READING`/`MICRO_LESSON` → `type: "READING"`（有 `sectionId` 时传 `targetId = sectionId`，否则传 `knowledgePointId`）；`REVIEW` → `type: "REVIEW"`；`PRACTICE`/`FEYNMAN` → `type: "PRACTICE"`（`targetId = knowledgePointId`）；`reason` 携带 `[推荐采纳·{autonomyLabel}] {短原因}`（满足 `@Size(max=260)`，且后端保留既有 `CUSTOM_REASON_PREFIX` 识别以防刷新计划被删）；
     - 采纳后按钮切为「已加入今日计划」，旁边出现轻链 `去执行 → /study-plan`。
  4. **前端 `L8 → L1` 反思闭环**：
     - 在 `StudyPlanView.vue` 对 `reason` 以 `"助教建议 · "` 或含 `"推荐采纳"` 的任务展示紧凑徽章 `已采纳推荐`；
     - 当当日计划任务总完成率 `>= 80%` 或所有采纳推荐的任务均达到 `COMPLETED` 时，显示温和 SRL 反思提示条：`今日计划阶段任务已完成，前往认知诊断重新评估掌握增益`，一键跳回 `/recommendations`。

---

### 3.7 `P3-C`：章节掌握度横向对比条与反向 BFS 先修裁剪减负量化

- **涉及文件**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/diagnosis/DiagnosisModels.java`
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/diagnosis/KnowledgePathPlanner.java`
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/diagnosis/CognitiveDiagnosisService.java`
  - `frontend/src/components/CognitivePathwayPanel.vue`
- **精确实现**：
  1. 在 `DiagnosisModels` 新增：
     ```java
     public record ChapterMasterySummary(
             Long chapterId,
             String chapterName,
             int sortOrder,
             int masteredCount,
             int totalCount,
             double averageMasteryPercent
     ) { }
     ```
  2. 在 `PlannedPathway` 末尾新增 `int prunedMasteredCount, int estimatedSavedMinutes`（**必须保留原 3 参构造器**）；
  3. 在 `LearningPathwayResponse` 末尾新增 `int prunedMasteredCount, int estimatedSavedMinutes, List<ChapterMasterySummary> chapterSummaries`（**必须保留原 11 参构造器**）；
  4. `KnowledgePathPlanner.plan(...)` 反向 BFS 搜索先修边时，用 `Set<Long> prunedIds` 记录因 `theta >= 0.60 && !DUE` 而被截断跳过不再向上展开的上游节点，`prunedMasteredCount = prunedIds.size()`，`estimatedSavedMinutes = prunedMasteredCount * 15`；
  5. `CognitiveDiagnosisService` 汇总 `nodeStates` 生成 `chapterSummaries`（按章节 `sortOrder` 排序，缺失章节名时兜底 `"第 {i} 章"`）；
  6. `CognitivePathwayPanel.vue` 展示：
     - 「各章节掌握度横向对比条」（兼容浅色/暗黑双主题）；
     - 路径头部紧凑客观提示：`本次路径已自动跳过 N 个已达标先修节点（预计减少约 M 分钟重复学习步骤）`（严格避开禁用词）。

---

### 3.8 `P4-A`：自适应元认知支架策略引擎（`AdaptiveMetacognitiveScaffoldPolicy`：`P → M → A → Fading`）

- **新建包与 4 个类**（`backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/`）：
  1. `MetacognitiveStage.java`：枚举 `NONE`, `PLANNING`, `MONITORING`, `ADJUSTING`, `FADED`（含中文 `label`）；
  2. `MetacognitiveScaffoldModels.java`：
     - `ScaffoldSessionState(String stage, int stallCount, int turnsInCycle, int completedCycles, boolean automationBiasGuarded, String lastEntity, String updatedAt)`
     - `ScaffoldDecision(MetacognitiveStage stage, String stageLabel, boolean automationBiasGuarded, boolean fadedThisTurn, int stallCount, int completedCycles, String promptConstraint, String reason)`
     - `MetacognitiveScaffoldView(String stage, String stageLabel, boolean automationBiasGuarded, int stallCount, int completedCycles, String summary)`
  3. `AclSafeRedisScaffoldStateStore.java`：
     - Redis 键：`slp:as:ams:{userId}:{sessionId}`，TTL `24h`；
     - **严格仅调用** `opsForValue().get(key)`、`opsForValue().set(key, json, TTL)`、`delete(key)`；
     - 无 Redis 或异常时自动回退至有界内存 LRU `LinkedHashMap`（容量上限 `1000` 条，使用 `ReentrantLock` 而非 `synchronized` 防止虚拟线程 pinning）；
  4. `AdaptiveMetacognitiveScaffoldPolicy.java`（0 额外模型调用，毫秒级确定性状态机）：
     - **第 1 条（强制豁免保护）**：若路由意图 ∈ `{DOC_AUTHORING, LOCAL_FILE_INSPECT, STUDY_ACTION_HITL}` **或** 当前轮启用了 `Plan-and-Execute`（`createdPlan != null`），立即返回 `MetacognitiveStage.NONE`（不写入支架约束，确保文档生成、本机文件改写与 HITL 工具 **100% 不受干扰**）。
     - **第 2 条（防自动化偏见守卫 `automationBiasGuarded`）**：在 `CONCEPT_QA` 或 `SOCRATIC_OR_FEYNMAN` 意图下，若学生输入满足：
       - 包含客观题选项特征（如 `(?m)[A-D][\.、．\s]` 出现 `>= 2` 项或含括号填空 `（\s*）`）且（含直接索要答案词 `直接给答案|选哪个|选什么|告诉我答案|答案是什么` 或长度 `>= 40` 的纯题干粘贴）；
       - 判定为 `automationBiasGuarded = true`，首轮进入 `PLANNING`（先拆解考察的图谱概念与选项排查切入点，暂缓报出最终选项字母）。
     - **第 3 条（卡壳升级与理解消退 `P → M → A → Fading`）**：
       - 若学生明确输入 `"我已理解，请给出完整总结"` / `"总结一下"` 且此前处于支架周期中，或学生在 `PLANNING / MONITORING / ADJUSTING` 后给出实质性理解推导（长度 `>= 18` 字 + 命中 `>= 1` 个本轮图谱实体/核心术语 + 无卡壳词）→ **`FADED`**（解除字数与禁给答案限制，输出体系化完整总结，`completedCycles + 1`，重置 `stallCount = 0`）；
       - 若此前处于 `PLANNING / MONITORING` 且当前轮命中卡壳词（`不会|不懂|不明白|卡住|不知道|太难|提示一下|没思路|还是不会`）→ **`ADJUSTING`**（`stallCount + 1`；注入 1~2 条核心三元组线索 + 低门槛二选一追问脚手架，帮助理清切入点）；
       - 若 `socraticMode == true` 或触发 `automationBiasGuarded`，且为新周期首轮 → **`PLANNING`**（拆解概念与步骤框架）；若已有 1 轮在周期内且无卡壳/未达消退 → **`MONITORING`**（核验学生当前思路与关键概念差异）。
     - **尾部硬约束注入**：当 `stage ∈ {PLANNING, MONITORING, ADJUSTING}` 时，生成紧贴用户消息尾部的简短硬约束（`<= 250` 字、禁止直接给出最终完整答案/选项字母、禁止输出工作区代码块、以 1~2 个针对性启发反问结尾），延续前序防历史 `/doc` 长文污染机制。
- **协议接入**：
  - `TutorAgentOrchestrator.java`（同步与流式两条链路）：在 `routeAndEmit` 与 `createdPlan` 确定后调用 `scaffoldPolicy.evaluate(...)`，通过 `reqCtx.emitTrace("scaffold_state", payload)` 推送 SSE 事件，并在构建 `AnswerResponse` 时填入可选末尾字段 `metacognitiveScaffold`（`AnswerResponse` **必须保留全部既有构造重载**，并在新字段标注 `@JsonInclude(JsonInclude.Include.NON_NULL)`）；
  - 观测台同步记数（`P4-C`）。

---

### 3.9 `P4-B`：“课中 AMS → 课后 PMS”微反思桥接与 L3 提示最小帮助门禁

- **涉及文件**：
  - `frontend/src/components/TutorStepHintCard.vue`
  - `frontend/src/components/TutorAnswerCard.vue`
  - `frontend/src/views/TutorView.vue`
- **精确实现**：
  1. **L3 分步提示轻量自解释微门禁**：
     - 在 `TutorStepHintCard.vue` 新增可选 prop `requireSelfCheckGate?: boolean`（**默认值 `false`**，确保既有 `TutorHints.test.ts` 独立挂载 `hint.level === 3` 时 100% 零破坏！）；
     - 在 `TutorAnswerCard.vue` 的学生交互流中传入 `:require-self-check-gate="hint.level >= 3 && !isRestoredHistory"`（或按消息维度的已解锁集合控制）：
       - 展示第 3 级核心结论前先显示单行轻量门禁条（`data-testid="hint-l3-self-explain-gate"`）；
       - 提供 2 个一键自检胶囊（`我已明确考点，核对推导细节` / `我卡在概念辨析，需看完整解析`）以及可选的一句话思路文本框，点击确认后平滑解锁完整第 3 级结论与解析。
  2. **课后 PMS 一句话微费曼图式巩固卡**：
     - 在 `TutorAnswerCard.vue` 底部（当 `message.metacognitiveScaffold?.stage === 'FADED'`，或 `message.knowledge?.triples?.length >= 3` 且存在明确焦点实体时）渲染默认收起、可一键展开的 **「课后图式巩固 · 一句话费曼微反思」** 折叠卡（`data-testid="pms-micro-reflection-card"`）；
     - 学生输入一句话复述并提交后，直接复用现有 `learningApi.evaluateFeynman(...)` 评估覆盖点/遗漏点/误区，并在获得 `knowledgePointId` 映射时调用 `learningApi.recordFeynmanDiagnosis(...)` 写回主观掌握度，闭合“课中支架 → 课后反思 → 认知诊断”回路。
  3. **跨账号清零**：`session:changed` 时清空前端内存中缓存的 L3 解锁状态与当前支架状态。

---

### 3.10 `P4-C`：三维主观认知负荷（`ICL / ECL / GCL`）评估导出与管理端支架观测台

#### （1）`learning-service` 三维认知负荷编码与匿名导出（0 迁移）
1. **新建文件**：`backend/learning-service/src/main/java/edu/wfust/learning/platform/evaluation/CognitiveLoadCodec.java`
   - 编码前缀格式：`[CL3D:ICL={1..7},ECL={1..7},GCL={1..7}] `（当 `icl/ecl/gcl` 全为 `null` 时不添加前缀，完全保持旧记录纯文本）；
   - 方法：`encode(Integer icl, Integer ecl, Integer gcl, String rawFeedback)`、`parse(String feedback)` 返回 `record CognitiveLoad3D(Integer icl, Integer ecl, Integer gcl)`、`stripPrefix(String feedback)`。
2. `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/EvaluationMapper.java`：
   - `completedRows` SQL 在 `SELECT` 列表中增加 `, MAX(s.feedback) AS rawFeedback`（严格兼容 MySQL 8 `ONLY_FULL_GROUP_BY` 与 H2！）；
   - `DetailRow` record 末尾新增 `String rawFeedback`，**保留原 10 参构造器**：
     `public DetailRow(Long userId, String conditionKey, String taskKey, String taskOrder, Integer elapsedSeconds, Integer effort, Double preScore, Double postScore, Double delayedScore, Boolean feedbackProvided)`。
3. `backend/learning-service/src/main/java/edu/wfust/learning/platform/evaluation/EvaluationService.java`：
   - `CompleteRequest` 末尾新增可选 `Integer iclScore, Integer eclScore, Integer gclScore`（非空时校验 `1 <= x <= 7`，否则抛 `400`；**保留原 3 参构造器**）；
   - `complete(...)` 调用 `CognitiveLoadCodec.encode(...)` 后再校验总长度 `<= 2000` 并落库；
   - `SummaryView` 末尾新增 `Double meanIcl, Double meanEcl, Double meanGcl`（**保留原 24 参构造器**），按非空样本分别求均值保留 2 位小数；
   - `exportAnonymized(...)` CSV 表头末尾追加 `,iclScore,eclScore,gclScore` 三列纯数值，**绝对严禁导出自由文本 `feedback`**（严守被试匿名隐私合规）。

#### （2）`ai-service` 智能体观测台扩展
- `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityModels.java` & `AgentObservabilityStore.java`：
  - 新增：
    ```java
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScaffoldingMetrics(
            long planningTurns,
            long monitoringTurns,
            long adjustingTurns,
            long fadedTurns,
            long automationBiasInterceptions,
            long completedPmaLoops
    ) {
        public static ScaffoldingMetrics empty() {
            return new ScaffoldingMetrics(0L, 0L, 0L, 0L, 0L, 0L);
        }
    }
    ```
  - 在 `OverviewResponse` 末尾追加 `@JsonInclude(JsonInclude.Include.NON_NULL) ScaffoldingMetrics scaffolding`，**必须保留原 8/9/10 参构造器重载**，确保旧版 Redis `slp:as:obs:overview` 快照反序列化零报错。

#### （3）`frontend` 评估页与管理端观测台
- `frontend/src/views/EvaluationView.vue`：
  - 保留既有 Paas 1–9 心理努力度单选，下方新增可选折叠/紧凑 **「三维主观认知负荷（1–7 分）」**：`ICL（内在负荷）`、`ECL（外在负荷）`、`GCL（关联负荷）`；
  - 预设实验条件标签补充快捷选项：`AMS_ADAPTIVE`、`PMS_PLANNED`、`HYBRID_AMS_PMS`、`PAIRS_SRL_GUIDED`。
- `frontend/src/views/EvaluationAdminView.vue`：汇总表增补 `ICL 均值`、`ECL 均值`、`GCL 均值` 列（缺省显示 `—`）。
- `frontend/src/views/AdminAgentObservabilityView.vue`：增设「元认知支架流转与防自动化偏见监控」板块（兼容无 `scaffolding` 字段的旧响应）。

---

## 第 4 章：四阶段里程碑拆分（M1 → M4）、涉及文件全清单与硬门禁

### 里程碑总览

| 阶段 | 范围 | 本地提交建议（暂不推送远程） | 关键硬门禁（不得低于 `c05c59d` 基线） |
| :--- | :--- | :--- | :--- |
| **M1** | 切分支 + 本规范入库 + `ai-service` 全部改造（`P1-A/B`、`P2-A/B`、`P4-A`、`P1-C/P2-C` ai 侧、`P4-C` 观测模型） | 1. `docs(spec): add four Q1 papers full integration plan`<br>2. `feat(ai): add relation quota, KGCDP-T ordering, dual-source linearizer, and literature 4-arm compare`<br>3. `feat(ai): add adaptive metacognitive scaffolding policy and observability stats` | 四模块 Maven `>= 595` passed（基线 `579`），`0 failures / 0 errors`；Python Bridge `>= 40` passed；Flyway **24** 个脚本；`git diff --check` 退出码 `0`。 |
| **M2** | `learning-service` 全部改造（`P3-A/B/C`、`P1-C/P2-C` 指标与 4 臂控制器、`P4-C` 三维负荷编码与匿名 CSV） | 1. `feat(learning): add guided autonomy routing, prereq-ready study plan, and chapter pruning metrics`<br>2. `feat(experiment): add KG_LITERATURE 4-arm suite, KM/eKM/rKM/order metrics, and 3D cognitive load CSV` | 四模块 Maven `>= 615` passed，`0 failures / 0 errors`；Flyway 严格 **24** 个脚本（V24）；MySQL 8 `ONLY_FULL_GROUP_BY` 兼容核验通过；`git diff --check` 退出码 `0`。 |
| **M3** | `frontend` 全栈交互、可视化、Vitest 单测与 Playwright 双视口 UI 冒烟 | 1. `feat(frontend): add guided autonomy recommendations, SRL plan loop, and chapter mastery chart`<br>2. `feat(frontend): add AMS/PMS scaffolding UI, L3 self-check gate, literature 4-arm charts, and 3D CL form` | Vitest `>= 133` 文件 / `>= 580` passed（含 `compliance-guard` & `design-system-contract`）；`scan-vue-classes` **0 missing classes**；`0 !important`；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口 `>= 236` passed（0 横向溢出，抽检后删 `.ui-visual-review`）。 |
| **M4** | 全仓 7 份核心文档对齐 + 部署配置核验 + 最终全仓卫生总检 | `docs: align four Q1 papers integration, metrics, and V24 final baseline` | 7 份文档完整刷新至最终干净 HEAD 实测数字；两套 `docker compose ... config --quiet` 退出码 `0`；7 份文档与受保护源码 `SM-2` **0 命中**；`git diff --check` 退出码 `0`；`git status -sb` 工作区干净。 |

### 各阶段精确新增/修改文件清单

- **M1（`ai-service`）**：
  - 新增：`TripleContentOrderingPlanner.java`、`KnowledgePromptLinearizer.java`、`agent/scaffold/MetacognitiveStage.java`、`agent/scaffold/MetacognitiveScaffoldModels.java`、`agent/scaffold/AclSafeRedisScaffoldStateStore.java`、`agent/scaffold/AdaptiveMetacognitiveScaffoldPolicy.java`
  - 修改：`KnowledgeRetrievalEnhancer.java`、`QaMode.java`、`PromptStrategy.java`、`AnswerComparisonCoordinator.java`、`AnswerService.java`、`AiController.java`、`AnswerResponse.java`、`AnswerExecutionCoordinator.java`、`FeynmanEvaluationService.java`、`WrongQuestionAnalyzeService.java`、`agent/TutorAgentOrchestrator.java`、`agent/GraphEvidenceTools.java`、`agent/AgentObservabilityModels.java`、`agent/AgentObservabilityStore.java`
  - 新增单测：`TripleContentOrderingPlannerTest.java`、`KnowledgePromptLinearizerTest.java`、`AdaptiveMetacognitiveScaffoldPolicyTest.java`、`LiteratureComparisonTest.java`
- **M2（`learning-service`）**：
  - 新增：`evaluation/CognitiveLoadCodec.java`
  - 修改：`mapper/CognitiveDiagnosisMapper.java`、`recommendation/RecommendationService.java`、`mapper/StudyPlanMapper.java`、`studyplan/StudyPlanService.java`、`diagnosis/DiagnosisModels.java`、`diagnosis/KnowledgePathPlanner.java`、`diagnosis/CognitiveDiagnosisService.java`、`experiment/ExperimentMetrics.java`、`experiment/FixedExperimentSuite.java`、`experiment/AiComparisonClient.java`、`experiment/AiExperimentController.java`、`mapper/EvaluationMapper.java`、`evaluation/EvaluationService.java`
  - 新增/扩展单测：`CognitiveLoadCodecTest.java`、`ExperimentMetricsLiteratureTest.java`、`RecommendationAutonomyTest.java`、`StudyPlanPrereqPriorityTest.java`、`KnowledgePathPlannerPruningTest.java`、`EvaluationServiceTest.java`
- **M3（`frontend`）**：
  - 修改：`src/api/types.ts`、`src/api/experiment.ts`（或既有实验请求模块）、`src/views/RecommendationsView.vue`、`src/components/CognitivePathwayPanel.vue`、`src/views/StudyPlanView.vue`、`src/components/TutorStepHintCard.vue`、`src/components/TutorAnswerCard.vue`、`src/views/TutorView.vue`、`src/views/ExperimentsView.vue`、`src/components/ExperimentComparisonCharts.vue`、`src/components/ExperimentResultGrid.vue`、`src/views/EvaluationView.vue`、`src/views/EvaluationAdminView.vue`、`src/views/AdminAgentObservabilityView.vue`、`scripts/authenticated-ui-smoke.mjs`
  - 新增/扩展单测：对应组件的 `.test.ts` 与 `tests/compliance-guard.test.ts`
- **M4（全仓 7 份核心文档）**：
  - `README.md`
  - `docs/api.md`
  - `docs/ui-design.md`
  - `docs/test-report.md`
  - `docs/毕业设计工程验收报告.md`
  - `docs/答辩现场演示剧本与故障应急清单.md`
  - `docs/development/continuation-ledger.md`

---

## 第 5 章：本机 Windows / PowerShell 5.1 工具链与验证命令速查表

> **Shell 重要提醒**：本机默认终端是 **Windows PowerShell 5.1**（不是 bash，也不是 PowerShell 7+）：
> 1. **禁止使用 `&&` 或 `||`**，改用 `;` 并显式检查 `$LASTEXITCODE`；
> 2. **Maven 的所有 `-D` 参数必须用双引号包裹**，如 `"-Dsurefire.failIfNoSpecifiedTests=false"`；
> 3. **JDK 21 位于 `D:\develop\Java\temurin-21`**（先探测实际 `jdk-21*` 目录并置于 `PATH` 首位）。

### 5.1 后端四模块全量测试（JDK 21）
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform"
$jdk = (Get-ChildItem "D:\develop\Java\temurin-21" -Directory -Filter "jdk-21*" | Select-Object -First 1).FullName
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"
java -version
mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"
```

### 5.2 Python Bridge 单测回归
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\python-knowledge-bridge"
.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v
```
（若 `.venv` 位于仓库根目录，改用 `d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\.venv\Scripts\python.exe`。）

### 5.3 前端全量 Vitest、样式扫描、生产构建与 Playwright 双视口 UI 冒烟
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\frontend"
npx vitest run --maxWorkers=2
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
node scripts/scan-vue-classes.mjs --check
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
npm run build
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
node scripts/authenticated-ui-smoke.mjs
```
> 冒烟完成后目视抽检新增双视口（`1440×900` 与 `1280×800`）截图确认无横向溢出与遮挡，再删除 `frontend/.ui-visual-review`。

### 5.4 `!important`、Flyway 脚本计数、`SM-2`、部署编排与仓库卫生检查
```powershell
Set-Location "d:\develop\PythonProject\pythonallwork\毕设\software-learning-platform"
# 1. Flyway 脚本数必须严格等于 24
(Get-ChildItem "backend/learning-service/src/main/resources/db/migration" -Filter "V*.sql").Count
# 2. frontend/src 必须 0 命中 !important
git grep -n "!important" frontend/src/
# 3. 双环境 Docker Compose 静态校验
docker compose -f deploy/compose.server.yml --env-file deploy/.env.server.example config --quiet
docker compose -f deploy/compose.intranet.yml --env-file deploy/.env.intranet.example config --quiet
# 4. 仓库空白符与状态
git diff --check
git status -sb
```

---

## 第 6 章：已识别的 7 个高危工程陷阱清单（Pitfalls Record）

以下代码级陷阱均在当前真实源码盘点中确认，开发模型开工前必须逐条避开：

1. **引文角标 `[1]..[k]` 漂移陷阱**：
   `TripleContentOrderingPlanner.orderTriples(...)` **必须**在 `KnowledgeRetrievalEnhancer.retrieve(...)` 末尾（即 `reqCtx.recordKnowledge(initialKnowledge)` **之前**）完成定序。绝不能只在组装 Prompt 时临时打乱顺序，否则回答里输出的 `[3]` 会与前端引文抽屉第 3 条三元组错位。`GraphEvidenceTools` 增量扩搜时起始编号必须承接 `reqCtx` 当前已锁定偏移量。
2. **既有实验断言与 `RatingRequest @Size(max=8)` 破坏陷阱**：
   绝不能往 `AnswerComparisonCoordinator.PRIMARY`（3 臂）或 `ABLATIONS`（4 臂）直接追加新 `QaMode`，否则会打破既有 3/7 臂单测，甚至超过 `AiExperimentController.RatingRequest` 的 `@Size(max=8)` 校验报 `400`。必须走独立 `experimentType = "KG_LITERATURE"` 4 臂通道与 `POST /api/ai/compare/literature`。
3. **本地 `Qwen/Qwen3.5-2B` 的 `16000` Token 预算溢出陷阱**：
   双源原文 `evidenceQuote` 绝不可全量塞给 20 条三元组。必须严格执行 Top-6、单条截断 `<= 110` 字符、归一化原文去重、`object` 子串增值过滤与全局 `<= 660` 字符封顶。
4. **防自动化偏见支架误杀工作区写文件陷阱**：
   当学生发送 `"帮我整理成 md 文档"`、`"修改本地文件"`、`/action` 或 `/plan` 时，`AdaptiveMetacognitiveScaffoldPolicy` 必须第一时间依据路由意图与 `createdPlan != null` 返回 `MetacognitiveStage.NONE`，严禁注入“不给完整答案/以反问结尾”约束。
5. **MySQL 8 `ONLY_FULL_GROUP_BY` 与匿名隐私导出陷阱**：
   `EvaluationMapper.completedRows` 已对 `s.id, s.user_id, ...` 执行 `GROUP BY`，新增读取 `s.feedback` 时必须写成聚合表达式 `MAX(s.feedback) AS rawFeedback`（直接写 `s.feedback` 会导致 H2 通过但线上 MySQL 8 直接报错！）。且 `exportAnonymized` 只导出解析出来的整数列 `iclScore,eclScore,gclScore`，严禁导出自由文本 `feedback`。
6. **Java Record 历史测试构造器兼容陷阱**：
   本仓有大量既有单测直接用老参数列表构造 record，扩展字段时**必须保留全部历史构造器重载**：
   `Recommendation`（保留 6/10 参）、`ExperimentMetrics.Scores`（保留 5 参）、`FixedExperimentSuite.CaseItem`（保留 4 参）、`PlannedPathway`（保留 3 参）、`LearningPathwayResponse`（保留 11 参）、`CompleteRequest`（保留 3 参）、`DetailRow`（保留 10 参）、`SummaryView`（保留 24 参）、`AnswerResponse`（保留既有全部重载）、`OverviewResponse`（保留 8/9/10 参）。
   同时 `TutorStepHintCard.vue` 的 `requireSelfCheckGate` 默认值必须为 `false`，确保既有 `TutorHints.test.ts` 零破坏。
7. **`compliance-guard.test.ts` 禁用词陷阱**：
   开发完成写 UI 文案与文档时，绝对避免出现第 2.4 节列出的全部禁用词（尤其是 `'SM-2'`、`'机器学习知识追踪'`、`'AI 预测掌握度'`、`'采集生理信号'`、`'已证明降低认知负荷'`、`'系统已降低认知负荷'`、`'系统提示词'`）。

---

## 第 7 章：分阶段执行指令索引

可直接复制给其他大模型执行的 M1–M4 Ready-to-Run 独立提示词已同步收录于主报告文件：
`D:\develop\PythonProject\pythonallwork\毕设\主要参考文献\四篇顶刊文献全量融合_架构设计与执行计划.md`（第 7 章 7.1–7.4 节）。

### 阶段顺序约束
1. **M1**：切分支 `feat/four-q1-papers-integration`，首笔 `docs(spec)` 提交纳入本规范文件，再落地 `ai-service`（`P1-A/B`、`P2-A/B`、`P1-C/P2-C` ai 侧、`P4-A`、`P4-C` 观测模型）与单测。
2. **M2**：在 `feat/four-q1-papers-integration` 上落地 `learning-service`（`P3-A/B/C`、`P1-C/P2-C` 指标与 4 臂控制器、`P4-C` 三维负荷编码与匿名 CSV）与单测。
3. **M3**：落地 `frontend` 交互、可视化、Vitest 单测与 Playwright 双视口 UI 冒烟（删除 `.ui-visual-review`）。
4. **M4**：刷新 7 份核心文档至最终干净 HEAD 精确门禁数据，执行 Compose 与卫生总检，等待用户确认合入 `master`。

---

## 第 8 章：验收交付清单与回滚预案

### 8.1 全量完成验收核对表
- [ ] **检索与表达**：`KnowledgeRetrievalEnhancer` 已实现 ER 意图对齐、弱目录边降权与关系簇配额轮转；`TripleContentOrderingPlanner` 在 `reqCtx.recordKnowledge()` 之前完成去重、主题分组与五槽位拓扑排序；`KnowledgePromptLinearizer` 完成 Top-6 / `<= 110` 字 / `<= 660` 字双源融合，且全链路 `[1]..[N]` 引文角标零错位。
- [ ] **文献消融实验**：原 `/api/ai/compare`（3/7 臂）与 `/api/ai/compare/qwen-matrix`（6 臂）零改动；新 `POST /api/ai/compare/literature` + `KG_LITERATURE`（4 臂）正常产出 `KM / eKM / rKM / entityOrderScore` 指标并在管理端可视化。
- [ ] **SRL 推荐闭环**：`/recommendations` 呈现红/黄/绿三色自主权分层与防盲刷路由；一键「加入今日计划」直连现有 `POST /api/study-plans/today/items`；`/study-plan` 按先修就绪排序并展示 `已采纳推荐` 与阶段反思条；`CognitivePathwayPanel` 展示章节掌握度对比条与裁剪减负提示。
- [ ] **自适应元认知支架与三维负荷**：`AdaptiveMetacognitiveScaffoldPolicy` 实现 `P → M → A → Fading` 且豁免全部工作区写文档/HITL 意图；L3 提示门禁（`requireSelfCheckGate` 默认 `false`）与课后 PMS 一句话微费曼反思卡工作正常；`/evaluation` 支持 `ICL / ECL / GCL` 1–7 分采集与匿名 CSV 数值列导出；管理端智能体观测台展示支架流转指标并兼容旧快照。
- [ ] **安全与卫生**：Flyway 严格 **24** 个脚本（V24）；Redis 严格单键 ACL（6 命令白名单）；MySQL 8 `ONLY_FULL_GROUP_BY` 兼容；`compliance-guard.test.ts` 与 `design-system-contract.test.ts` 全绿；`0 !important`、`0 missing classes`、`0 chunk warning`；7 份核心文档已刷新。

### 8.2 分层回滚与降级预案
- **单分支隔离**：所有改动均在 `feat/four-q1-papers-integration` 分支且 **0 数据库表结构变更**；若需整体回退，直接切回 `master`（`c05c59d`）即可零数据损失还原。
- **单功能无损降级**：
  - `RecommendationService` 在无 `CognitiveDiagnosisMapper` 时自动降级回原 10 字段推荐；
  - `AclSafeRedisScaffoldStateStore` 在 Redis 不可用时自动降级为有界内存 LRU；
  - `AgentObservabilityModels.OverviewResponse` 与 `EvaluationService.SummaryView` 均兼容历史无新字段数据；
  - `KnowledgePromptLinearizer` 可通过 `includeVerbatimQuotes = false` 快速退回纯三元组模式以排查本地 `Qwen/Qwen3.5-2B` Token 预算波动。
