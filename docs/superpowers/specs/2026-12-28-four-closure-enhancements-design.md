# 四大教学与实证闭环增强架构设计规范（2026-12-28）

## 1. 背景与设计目标（Intent & Why）

在平台完成七阶段文献创新闭环（`EAPD`、`KG-FVA`、`LAS-SRL`、`IE-STAT`、`CRAG`、`JOL` 元认知校准、逆向费曼挑错学伴、HippoRAG 多跳检索、PPT 跨图先修环路检测）后，跨模块链路仍存在四处高价值闭环断点：

1. **跨会话迷思失忆与黑盒记忆焦虑（F1）**：单会话上下文压缩（24h）与 `feynman-gap`（2h）无法跨天跨会话延续学生的结构化概念混淆记录，且学习者无法直观看到 AI 记住了自己的哪些薄弱关系、也无法自主清除记忆。
2. **智能体确定性内核缺少零成本离线回归基准台（F2）**：管理端观测台仅统计在线流量，论文第 5 章撰写与答辩现场缺少零 Token 成本、`< 500ms` 秒级复现的确定性模块基准回归与 LaTeX / Markdown 实证表导出能力。
3. **错题剖析缺少忠实度守卫与脱字母理解核验（F3）**：`WrongQuestionAnalyzeService` 生成的错因解析尚未经过 `KnowledgeFaithfulnessAuditor` 矛盾拦截，且学生重做原题时易凭记忆原选项字母（`A/B/C/D`）产生“假性消错”。
4. **证据微课缺少页内局部拓扑联动与完课防假读自检（F4）**：`/micro-lessons` 仅以纯文本列表展示三元组（点击需跳离微课页），且完课打卡缺少即时遮罩关系自检。

本设计将上述四点整合为一条**「微课/错题暴露关系迷思 → 跨会话情景记忆追踪与巩固毕业 → 观测台离线黄金集一键量化出表」**的全栈闭环。

---

## 2. 目标、非目标与红线（Goals, Non-Goals & Anti-Goals）

### 2.1 核心目标（Goals）
- **零数据库迁移**：严格维持 Flyway `V24`（共 **24** 个 `.sql` 脚本），`learning-service` 零改动。
- **Redis 单键 ACL 合规**：仅使用单键 `GET`、`SET EX`、`DEL`（配合 `ReentrantLock` 有界内存 LRU 降级），严禁 `SCAN`/`KEYS`/`HSET`/`EVAL`/`MGET`。
- **双层鉴权与防泄密**：新增学生接口严格 `ROLE_STUDENT` + 当前登录用户 `authentication.getName()` 绑定；新增管理接口严格 `ROLE_ADMIN`；全程零系统提示词、零未作答题目标准答案泄露。
- **前端设计系统零妥协**：保持学生 5 大顶层导航与管理 3 大顶层工作台不变；`.vue` `<style>` 严格 `0 #hex`、`0 !important`、`0 transition: all`、`0 missing classes`、`0 chunk warning`，`1280×800` 与 `1440×900` 浅/深双主题 `0` 横向溢出。

### 2.2 非目标与反目标（Non-Goals & Anti-Goals）
- **不触碰间隔复习规则**：跨会话迷思情景记忆**仅用于 AI 助教对话中的概念关系防踩坑引导**，绝不修改错题间隔复习模块的固定间隔与 14 天记忆半衰期保持规则，全仓保持 `SM-2` 零命中。
- **不污染科研对照基线**：`/api/ai/compare*` 实验链路保持 100% 物理隔离；外部 `Mecha-QA` 与 NebulaGraph `Space 1/2` 保持只读。
- **不存储原始隐私对话**：情景记忆仅存储清洗后的结构化图谱三元组关系与来源枚举，不存储学生原始输入语句或题库选项答案。

---

## 3. 架构方案对比与选型（Approaches）

| 方案 | 核心做法 | 权衡结论 |
| --- | --- | --- |
| **方案 A（已选定）** | 严格 V24 零新增迁移 + 单键 Redis ACL（`slp:as:mem:{userId}`、`slp:as:eval:latest`）+ `ai-service` 纯 JDK 21 确定性内核 + 前端原生 SVG 局部拓扑 | **采用**：零数据库风险、零包体积膨胀、直驱真实 Java 算法内核，论文实证与安全合规双优 |
| 方案 B | 新增 Flyway `V25` MySQL 表持久化迷思账本与黄金集评测历史 | 放弃：打破 V24 冻结红线且引入跨服务写库耦合 |
| 方案 C | 纯浏览器 `localStorage` 保存迷思账本并在前端模拟黄金集评测 | 放弃：跨端失效且无法真实评测后端 Java 路由器、`CRAG` 与 `KG-FVA` 内核 |

---

## 4. 四大功能详细技术设计

### 4.1 F1：跨会话学习者迷思情景记忆、自动毕业与透明遗忘

1. **数据结构与单键存储（`AclSafeRedisEpisodicMemoryStore`）**
   - Redis 键：`slp:as:mem:{userId}`，TTL：`7` 天（`Duration.ofDays(7)`），单用户上限 `MAX_ENTRIES = 6`（超出按最近更新时间保留最新 6 条，同 `tripleKey` 自动合并更新）。
   - 条目模型 `EpisodicMisconceptionEntry`：
     - `entryId`（基于 `tripleKey` 的确定性短哈希，12 位十六进制）
     - `subject`、`predicate`、`object`、`tripleKey`（均经 `PromptBoundarySanitizer` 清洗并截断长度 `<= 80`）
     - `knowledgePoint`（所属知识点名）
     - `source`（`JOL_ILLUSION` | `JOL_GAP` | `TUTEE_BLIND_SPOT` | `WRONG_QUESTION_MICRO_CHECK` | `EAPD_MISCONCEPTION`）
     - `sourceLabel`（中文可读来源标签）
     - `occurrenceCount`（累计暴露次数）
     - `verifiedCount`（跨轮/跨会话自主正确建立该联系次数，初值 `0`）
     - `targetVerifyCount`（固定为 `2`，当 `verifiedCount >= 2` 时自动标记毕业并从活跃待攻克列表移入近期已毕业计数 `graduatedCount`）
     - `updatedAt`（ISO-8601 时间戳）
   - 快照模型 `EpisodicMemorySnapshot`：`List<EpisodicMisconceptionEntry> activeEntries`、`int totalGraduatedCount`、`String updatedAt`。

2. **多源蒸馏写入与跨会话支架桥接**
   - **写入点**：
     1. `TutorCalibrationController`：当 `evaluated.shouldQueueRemediation()` 且 `testedTriple` 非空时，按象限记录 `JOL_ILLUSION` 或 `JOL_GAP`；若 `correct == true` 且该 `tripleKey` 存在于活跃账本中，执行一次 `recordVerification(userId, tripleKey)` 推进毕业进度！
     2. `FeynmanEvaluationService.verifyTuteeCritique`：若学生未能修正注入迷思对应的真实三元组（`coveredCount == 0` 或 `misconceptionCount > 0`），将该真实三元组记入 `TUTEE_BLIND_SPOT`；若完整识破并正确阐述，对该 `tripleKey` 执行 `recordVerification`。
     3. 错题关系辨析微测（见 F3）：若学生在脱字母三元组微测中答错，前端可调用受控学生接口 `POST /api/ai/memory/record-gap` 记入 `WRONG_QUESTION_MICRO_CHECK`，答对则调用 `POST /api/ai/memory/record-verify` 推进毕业。
   - **跨会话支架消费与自动毕业（`AdaptiveMetacognitiveScaffoldPolicy` & `TutorAgentOrchestrator`）**：
     - 在非豁免对话轮次中读取当前学生活跃迷思条目：
       - 若本轮理解评估 `assessment.newlyVerifiedLinkKeys()` 或 `assessment.verifiedLinkKeys()` 命中活跃条目 `tripleKey` 且无当轮误解，自动调用 `recordVerification`（满 2 次即自动毕业销项）；
       - 若当前检索到的图谱子图或问题实体命中某条尚未毕业的活跃迷思条目（主实体或宾实体匹配），向支架提示尾部追加 1 行紧凑非剧透提醒（`<= 80` Tokens）：`[跨会话易混记忆提醒] 该生曾对关系「S -> P -> O」存在混淆，请在讲解关联概念时用 1 句自然点明该关系的准确方向与条件，不泄露任何题库答案。`，并在 `ScaffoldDecision` 暴露脱敏标记 `episodicMemoryApplied` / `episodicGraduatedThisTurn`。

3. **学生透明查看与遗忘接口（`LearnerEpisodicMemoryController`）**
   - 路径前缀：`/api/ai/memory`，类级 `@PreAuthorize("hasRole('STUDENT')")`（同步更新 `AiSecurityConfig` 显式要求 `hasRole("STUDENT")`）。
   - `GET /api/ai/memory`：返回当前学生本人的 `EpisodicMemorySnapshot`。
   - `POST /api/ai/memory/interaction`：记录前端确定性微测（如错题三元组关系辨析微测）的结果（`subject`, `predicate`, `object`, `knowledgePoint`, `correct`），内部执行长度/边界清洗。
   - `DELETE /api/ai/memory/{entryId}`：移除单条迷思记忆。
   - `DELETE /api/ai/memory`：执行单键 `DEL slp:as:mem:{userId}` 一键彻底遗忘全部情景记忆。
   - **前端 `/tutor` 呈现**：在 `TutorView.vue` 顶栏新增紧凑的「易混记忆」按钮（带活跃条数角标，展开轻量浮层/面板展示待攻克三元组、`verifiedCount / 2` 进度、已毕业计数、单条移除与「一键全部遗忘」；监听 `session:changed` 即时清空状态，`1280×800` 下保持单行顶栏零溢出）。

---

### 4.2 F2：迹驱动智能体离线黄金集一键回归与实证导表评测台（Golden Eval Harness）

1. **评测内核（`GoldenEvalHarnessService`）**
   - 零外部 LLM 调用、零网络 IO、纯 JDK 21 内存确定性执行，`Semaphore(1)` 防并发重入（并发点击返回 `409` 或复用最新运行），单次全量执行耗时 `< 500ms`。
   - 内置 **54 例** 多学科（软件工程、计算机网络、数据库、操作系统、SpringBoot、数据结构）脱敏黄金基准集，划分为 **6 大评测套件**：
     1. `INTENT_ROUTING`（12 例）：验证 `HybridTutorIntentRouter` 对 6 类意图与工具动态裁剪集合的判定准确率与 Macro-F1；
     2. `CRAG_EVIDENCE_GATE`（9 例）：验证 `CragEvidenceGate` 对 `CORRECT` / `AMBIGUOUS` / `INCORRECT` 三档门控及查询改写触发的准确率；
     3. `KG_FVA_COUNTERFACTUAL`（12 例）：4 组忠实正例 + 8 组反事实微扰（方向反转、否定极性注入、限定词遗漏），计算矛盾/失真检出 Precision、Recall 与 F1；
     4. `RUNTIME_LOOP_GUARD`（6 例）：验证同参重复工具调用死循环熔断与预算停止状态机的 100% 拦截率；
     5. `EAPD_SCAFFOLD_POLICY`（9 例）：验证 `AdaptiveMetacognitiveScaffoldPolicy` 对直讲、单点追问、卡壳二选一、满 2 轮负荷熔断与客观题防套答守卫的策略命中率；
     6. `CROSS_GRAPH_TOPOLOGY`（6 例）：验证 `CrossGraphTopologyAuditor` 对跨图先修有向环（含正逆谓词混用）、极性冲突拦截与 EDC 同义实体规范化的准确率。
   - 持久化缓存：单键 `slp:as:eval:latest`（`SET EX 24h` + `ReentrantLock` 内存降级）。

2. **管理端接口与前端导表**
   - 在 `AdminAgentObservabilityController`（严格 `@PreAuthorize("hasRole('ADMIN')")`）新增：
     - `GET /api/ai/admin/agent-observability/golden-eval/latest`（若尚未运行过，首次可返回空态或按需惰性初始化，推荐返回 `Optional` 包装的 `available: false` 直至点击或支持一键即跑）；
     - `POST /api/ai/admin/agent-observability/golden-eval/run`：立即执行 54 例回归并返回结构化 `GoldenEvalReport`（总用例数、通过数、总体通过率、总耗时 `durationMs`、6 大套件分项 `precision/recall/f1/accuracy` 及失败样例列表）。
   - 前端 `AdminAgentObservabilityView.vue` 新增 **「离线黄金基准一键回归（0 Token · 论文第 5 章实证导表）」** 卡片：
     - 一键触发回归并渲染 6 套件指标表格；
     - 提供 **「复制 LaTeX 三线表（`booktabs`）」** 与 **「下载 Markdown 实证报告」** 两个按钮（前端纯函数 `buildGoldenEvalLatexTable` / `buildGoldenEvalMarkdown` 生成规范学术表格）。

---

### 4.3 F3：错题 AI 剖析 `KG-FVA` 忠实度门控 + 防背字母「图谱关系辨析微变式」

1. **后端 `WrongQuestionAnalyzeService` 接入 `KG-FVA`**
   - 当 `triples` 非空且 LLM 成功解析出 `WrongQuestionAnalyzeResponse` 时，将 `parsed.rootCause() + "。" + parsed.conceptContrast()` 连同检索到的 `EvidenceTripleInput` 送入 `KnowledgeFaithfulnessAuditor.audit(...)`：
     - 若 `audit.contradictedClaims() > 0`（LLM 错因剖析与课程知识图谱三元组存在方向颠倒或否定极性冲突），**自动拦截该幻觉输出**，回退至确定性 `ruleFallback` 并标记 `source = "RULE_FAITHFULNESS_GUARD"`，同时保留拦截审计摘要 `faithfulnessAudit`（`verdict = "GUARD_FALLBACK"`、`supportRate`、`contradictedClaims`、`checkedTriples`）；
     - 若无矛盾，则正常返回 `source = "LLM"` 并附带 `faithfulnessAudit`（`verdict = audit.overallVerdict()`、`supportRate`、`contradictedClaims = 0`、`checkedTriples`）。
   - 保持历史 6 参数构造器 `WrongQuestionAnalyzeResponse(...)` 重载 100% 兼容既有单测！

2. **前端 `WrongQuestionWorkbenchModal.vue` 忠实度标签与脱字母关系微测**
   - 在 Step 1 标题栏旁新增紧凑的 `KG-FVA` 忠实度核验标签（`图谱证据核验通过 · 支持度 X%` 或 `已拦截矛盾并切换图谱规则归因`）。
   - 当 `analysis.relatedTriples`（或上下文三元组）不少于 `2` 条可区分三元组时，在 Step 1 底部渲染 **「脱字母图谱关系辨析微测」**（复用 `buildMaskedTripleQuiz` 构造完全不含原题 `A/B/C/D` 选项字母的三元组关系填空辨析题）：
     - 答对：提示“已脱离原选项确认核心概念关系”并异步调用 `POST /api/ai/memory/interaction`（`correct: true`）推进迷思毕业；
     - 答错：提示正确三元组关系并异步调用 `POST /api/ai/memory/interaction`（`correct: false`）写入跨会话迷思情景记忆账本。

---

### 4.4 F4：证据微课内嵌局部证据拓扑联动图 + 完课 `JOL` 遮罩自检

1. **轻量局部证据拓扑联动组件（`MicroLessonEvidenceTopology.vue`）**
   - 嵌入 `MicroLessonView.vue` 的关键三元组面板上方（当 `lesson.triples.length >= 1` 时渲染）。
   - 采用响应式原生 `<svg viewBox="0 0 680 260">` 中心辐射有向布局（中心节点为 `lesson.evidence?.graphEntity` 或高频主实体，周围均匀排布关联实体节点与带箭头谓词边），纯 CSS 语义变量着色（`var(--surface)`、`var(--accent)`、`var(--border-soft)`、`var(--text)`，严格 `0 #hex`、`0 !important`），零额外第三方图库分包体积。
   - **双向联动**：点击或键盘聚焦任意拓扑边 / 下方三元组条目时，同步高亮对应 SVG 有向边与三元组列表项，并在微课正文容器中检索包含该三元组主/宾实体的段落执行柔和边缘高亮提示，同时提供「在完整知识图谱中打开」快捷跳转。

2. **完课区 `JOL` 10 秒遮罩关系微自测**
   - 在 `MicroLessonView.vue` 完课操作区上方（当 `lesson.triples.length >= 2` 时）挂载既有 `TutorJolCalibrationCard`：
     - 学生点选对本节微课的把握度（`25% / 50% / 75% / 100%`）后，组件触发 `@mask-change="lessonMasked = $event"` 对微课正文与三元组拓扑区施加临时模糊遮罩（切小节、切课程或卸载时自动解除遮罩）；
     - 提交微测结果调用既有 `POST /api/ai/tutor/jol-calibration`（后端已自动联动 `feynman-gap` 与 F1 跨会话迷思情景记忆账本！），同时保留原有的「完成本节微课学习」打卡按钮不锁死，100% 兼容既有微课完课流程与测试。

---

## 5. 配置与文档同步清单

- **配置开关（`AgentScopeProperties` / `application.yml` / 双环境 `compose.*.yml` & `.env.*.example`）**：
  - `AGENTSCOPE_EPISODIC_MEMORY_ENABLED=true`（默认 `true`，支持一键关闭降级）
  - `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED=true`（默认 `true`）
- **核心文档刷新**：同步更新全仓 8 份核心文档（`README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/功能扩展清单.md`、`docs/development/continuation-ledger.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md`），保持 `SM-2` 零命中与干净 HEAD 精确门禁计数一致。
