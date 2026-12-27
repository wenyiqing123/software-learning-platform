# 六篇顶会顶刊文献驱动的四大全栈功能闭合设计规范

- **日期**：2026-12-27
- **基线版本**：`master` `dac20a5`（Flyway 严格 **24** 个迁移脚本 / `V24`；后端四模块 `681/681`、Python Bridge `42/42`、前端 Vitest `140` 文件 / `672` 用例、Playwright UI 冒烟 `242/242`）
- **新增本地参考文献目录**：`D:\develop\PythonProject\pythonallwork\毕设\主要参考文献`（6 篇原版 PDF + 导读文档已入库校验）

---

## 一、背景意图与为什么现在做（Intent & Why）

平台目前已建立“知识图谱检索（`EDC + BEKO + KGCDP-T + CRAG`）→ 智能体教学对话（`AgentScope 2.0.5 + LAS-SRL + EAPD + KG-FVA`）→ 认知诊断与实验评价（`PAIRS-SRL + IE-STAT`）”主链路。对照最新入库的 6 篇 2024–2025 顶会/顶刊文献，当前系统在**学习者元认知校准、低门槛逆向以教促学、多跳联想检索与增量建图拓扑一致性**四个环节仍存在明确的闭合空间：

1. **防“流畅性错觉（Illusion of Competence）”闭环缺失**（*Fan & Gašević et al., BJET 2025*）：当 AI 助教给出结构工整的直接解释或 2 轮兜底直解后，学生极易将“阅读流畅度”误判为“自身掌握度”（元认知懒惰与校准失真），缺少**学习判断（JOL）自评 + 即时脱辅微测**的校准反馈。
2. **费曼自检“空白框冷启动”负荷过高**（*Jin et al., ACM CHI 2024, TeachYou/AlgoBo*）：既有费曼模块仅支持“学生从零长文主讲 → AI 考官挑漏”，对基础薄弱学生外在表达负荷高；引入**受控注入图谱迷思的“迷糊 AI 学伴”**让学生挑错纠偏，可显著降低启动门槛并激活门徒效应（Protégé Effect）。
3. **跨章节多跳图谱关联召回与重复编码瓶颈**（*Gutiérrez et al., NeurIPS 2024 HippoRAG & 2025 HippoRAG 2*）：Python Bridge 现有检索以词面二元组补全与无缓存逐条 CPU 编码为主，2–3 跳跨概念综合问题易断链且热查询重复计算向量。
4. **PPT 增量建课缺少跨图谱先修环路与同义实体规范化守卫**（*Zhang & Soh, EMNLP 2024 EDC*；*Pan et al., IEEE TKDE 2024*）：现有 `OnlineBekoAndRulesSupport` 仅做单次上传批次内的局部冲突检查，尚未与 `Space 3` 存量图谱联立检测跨课件先修有向环（`A → B → C → A`）与同义异形实体碎片化。

---

## 二、目标、非目标与反目标（Goals, Non-Goals & Anti-Goals）

### 1. 核心目标（Goals）
- **F1 · `JOL` 学习判断校准 + 10 秒脱辅微测闭环**：在 `/tutor` 解释收敛后提供零 LLM 等待的两步微校准卡（4 档 JOL 把握度 + 遮蔽正文的真实三元组关系微测），计算校准偏差 $\Delta_{\text{cal}}$ 与 Brier 分数，检出“高自信假懂”自动回灌 `slp:as:ams:feynman-gap:{userId}` 并纳入管理端观测台聚合监控。
- **F2 · 逆向费曼“给迷糊 AI 学伴挑错”可教智能体（Teachable Agent）**：在 `/tutor?activity=feynman` 内提供「自由主讲」与「给学伴挑错」双模式，基于 `Space 3` 真实三元组确定性注入受控破绽，双维评估“破绽识破 + 概念修复”并复用既有 V20 费曼诊断接口沉淀主观理解分。
- **F3 · HippoRAG 式 Hub 抑制型轻量 `PPR + BM25 + RRF` 多跳检索与向量 LRU 缓存**：在 `python-knowledge-bridge` 为 `Space 2/3` 提供有界三元组向量 LRU 缓存（4096 条）及度惩罚个性化网页排名（PPR）+ BM25 + 稠密语义的三路 RRF 融合检索。
- **F4 · 建课 `Space 3` 跨批次冲突仲裁、先修 DAG 环路检测与实体规范化消歧**：通过受 `X-Internal-Token` 保护的 `Space 3` 拓扑快照接口，在 HITL 审校台标出跨图谱先修环路、逆边/极性冲突与规范实体归并建议，冲突项自动取消默认勾选。

### 2. 非目标（Non-Goals）
- 不新增任何 Flyway SQL 迁移脚本（严格维持 **24** 个脚本 / `V24`）。
- 不改变学生端 5 大顶层导航与管理员 3 大顶层工作台结构，不向日常 `/tutor` 引入实验模式切换器。
- 不引入图神经网络训练、外部向量数据库（Milvus/Qdrant）或消息中间件重构。

### 3. 反目标（Anti-Goals：即使技术跑通也视为失败的情形）
- **严禁**触碰或污染外部 `Mecha-QA` 源码、模型权重以及 NebulaGraph `Space 1` / `Space 2`（`Space 1` 与 `topK=0` 实验消融路径检索结果必须保持 100% 字节级兼容）。
- **严禁**使用违反生产 6/7 命令白名单的 Redis 命令（仅允许单键 `GET`、`SET EX`、`SET NX EX`、`DEL`、`PING`）。
- **严禁**在微测判题前或学伴出题响应中向浏览器泄露标准答案或注入破绽的 Ground-Truth 字段。
- **严禁**将确定性校准/检索规则夸大包装为“深度神经网络知识追踪”或输出 `SM-2` 等违规术语。

---

## 三、全局硬约束（Constraints）

1. **资源与运行时**：适配 `ai-service` `-Xmx256m`（容器 `512m`）与 JDK 21 虚拟线程（禁止在 `synchronized` 内做阻塞 IO）；Python Bridge 向量 LRU 缓存上限 `4096` 条（`float32` 768 维约 `12.5 MB` 以内，默认上限 `2048` 条约 `6 MB`）。
2. **安全鉴权**：
   - 学生新接口 `/api/ai/tutor/jol-calibration`、`/api/ai/feynman/tutee/challenge`、`/api/ai/feynman/tutee/verify` 均受 `AiSecurityConfig` URL 级 `hasRole("STUDENT")` + `@PreAuthorize("hasRole('STUDENT')")` 双重保护（匿名 `401`、`ADMIN` `403`）；
   - Python Bridge `/internal/knowledge/graph-snapshot` 强制 `_require_internal_token`（缺令牌 `401`、错令牌 `403`），且仅允许 `spaceId == 3`（传入 `1` 或 `2` 一律返回 `403`），**绝不**经 `learning-gateway` 对外暴露。
3. **前端设计系统契约**：`0 !important`、`0 missing classes`、`0 v-html`、`0 .vue <style> #hex`、`0 transition: all`、字号严格落在设计系统离散阶梯（最小 `12px`），`1440×900` 与 `1280×800` 浅/深双主题 `0` 横向溢出，`npm run build` `0 error / 0 chunk warning`。

---

## 四、方案权衡与已选路线（Approaches）

| 维度 | **方案 A（已选定）**：零迁移确定性内核 + 单键 Redis/内存状态 | **方案 B（已放弃）**：Flyway V25 新表 + 在线 LLM 自由编造微测题 |
| --- | --- | --- |
| 数据库影响 | **0 新增迁移**（严格维持 24 个 `.sql` / V24） | 需新增 `V25` 迁移脚本，增加跨环境升级风险 |
| 微测延迟与事实性 | 前端复用增强 `kgTripleQuiz.ts` 从当前真实三元组 0ms 确定性构造，**100% 循证无幻觉** | 每次额外等待 2–5s LLM 调用，且易编出无图谱依据的伪干扰项 |
| 学伴迷思可控性 | `KgMisconceptionInjector` 先在真实三元组上确定性制造靶向破绽并存入服务端会话，LLM 仅做自然语言包装；模型异常可退回纯模板 | 纯靠 Prompt 让 LLM 自由装傻，模型经常“忍不住讲出正确答案”或偏离课程图谱 |

---

## 五、四大功能详细技术架构

```mermaid
flowchart TB
    subgraph Bridge["Python Knowledge Bridge (8999)"]
        LRU["Bounded Vector LRU Cache (2048 entries, per space_id)"]
        PPR["ppr_hybrid_ranker.py: Degree-Penalized PPR + BM25 + Cosine -> Weighted RRF (Space 2/3 only)"]
        SNAP["GET /internal/knowledge/graph-snapshot?spaceId=3 (X-Internal-Token)"]
    end

    subgraph Common["learning-common (Pure JDK 21)"]
        JOLCORE["MetacognitiveCalibrationEvaluator (Delta_cal, Brier, 4-Quadrant)"]
        TUTEE_INJ["KgMisconceptionInjector (Direction Inversion / Qualifier Omission / Sibling Swap)"]
        TOPO["CrossGraphTopologyAuditor (Bounded DFS Prereq Cycle <=6 + Conflict + Entity Canonicalizer)"]
    end

    subgraph AIService["ai-service (8082)"]
        JOLAPI["POST /api/ai/tutor/jol-calibration -> Redis feynman-gap + Observability"]
        TUTEEAPI["POST /api/ai/feynman/tutee/challenge & /verify -> AgentStateStore"]
        PPTPIPE["Iter2TripleExtractionService + OnlineBekoAndRulesSupport"]
        OBS["AgentObservabilityStore (Calibration Metrics, backward-compatible)"]
    end

    subgraph Frontend["Vue 3 Frontend"]
        JOLCARD["TutorJolCalibrationCard.vue (4-level JOL + Masked 10s Triple Check)"]
        FEYNMAN["FeynmanTeachBackPanel.vue (Examiner Mode <-> Teachable Peer Mode)"]
        PPTVIEW["AdminPptPipelineView.vue (Cycle Chain Alert + Canonical Merge Chip)"]
        OBSVIEW["AdminAgentObservabilityView.vue (ECE / Brier / Illusion Alert Chips)"]
    end

    PPR --> LRU
    SNAP --> PPTPIPE
    TOPO --> PPTPIPE --> PPTVIEW
    JOLCORE --> JOLAPI --> OBS --> OBSVIEW
    JOLCARD --> JOLAPI
    TUTEE_INJ --> TUTEEAPI --> FEYNMAN
```

### 5.1 功能 F1：`JOL` 学习判断校准 + 10 秒脱辅微测闭环

1. **纯 JDK 21 评估内核（`backend/learning-common/.../pedagogy/MetacognitiveCalibrationEvaluator.java`）**：
   - 输入：`confidence` $C_{\text{JOL}} \in \{0.25, 0.50, 0.75, 1.00\}$（钳制至 $[0, 1]$），客观作答结果 `correct`（$Y \in \{0, 1\}$），关联三元组 `(subject, predicate, object)`。
   - 计算公式：
     - 有向校准偏差：$\Delta_{\text{cal}} = C_{\text{JOL}} - Y \in [-1.0, +1.0]$
     - 绝对校准误差（ACE）：$|\Delta_{\text{cal}}|$
     - Brier 分数：$\text{Brier} = (C_{\text{JOL}} - Y)^2 \in [0.0, 1.0]$
   - 四象限判定（`CalibrationQuadrant`）：
     - `CALIBRATED_MASTERY`：$Y = 1 \land C_{\text{JOL}} \ge 0.75$（精准掌握）
     - `UNDERCONFIDENT_MASTERY`：$Y = 1 \land C_{\text{JOL}} < 0.75$（低估掌握，给予正向信心反馈）
     - `ILLUSION_OF_COMPETENCE`：$Y = 0 \land C_{\text{JOL}} \ge 0.75$（**流畅性错觉 / 假懂预警**）
     - `CALIBRATED_GAP`：$Y = 0 \land C_{\text{JOL}} < 0.75$（诚实识别盲区）

2. **`ai-service` 接口与联动（`POST /api/ai/tutor/jol-calibration`）**：
   - 控制器：新增 `TutorCalibrationController`（`@RequestMapping("/api/ai/tutor")`，`@PreAuthorize("hasRole('STUDENT')")`）。
   - 请求 `JolCalibrationRequest`：`sessionId`（可选，`<=64`）、`knowledgePoint`（必填，`<=100`）、`confidencePercent`（`25 | 50 | 75 | 100`）、`correct`（`boolean`）、`testedTriple`（`{ subject, predicate, object }`）。
   - 响应 `JolCalibrationResponse`：`quadrant`、`quadrantLabel`、`signedBias`、`brierScore`、`feedbackMessage`、`gapQueuedForFollowUp`（`boolean`）。
   - 状态联动：
     - 当 `quadrant == ILLUSION_OF_COMPETENCE` 或 `CALIBRATED_GAP`（即 $Y=0$）且 `testedTriple` 非空时，调用 `AclSafeRedisScaffoldStateStore.saveFeynmanGaps(userId, knowledgePoint, List.of(tripleKey))`（复用既有单键 `slp:as:ams:feynman-gap:{userId}`，`SET EX 2h`），使下一轮 `EAPD` 自动优先针对该漏记联系追问！
     - 同步记录至 `AgentObservabilityStore.recordJolCalibration(quadrant, absError, brierScore)`；`AgentObservabilityOverview` 向后兼容新增可选 `calibration`（`totalChecks`、`correctCount`、`illusionOfCompetenceCount`、`underconfidentCount`、`meanAbsoluteCalibrationError`、`meanBrierScore`、`overconfidenceRate`），旧版 Redis 快照缺省反序列化为全 `0`。

3. **前端微校准交互（`frontend/src/domain/kgTripleQuiz.ts` + `TutorJolCalibrationCard.vue` + `TutorAnswerCard.vue`）**：
   - 在 `kgTripleQuiz.ts` 新增 `buildSingleTurnCalibrationCheck(triples, seed)`：放宽至当本轮回答携带 `>= 2` 条有效不同三元组时即可构造 **1 道双选/三选/四选关系或宾语辨析微题**（当 `>= 4` 条时构造标准 4 选 1；当 `2~3` 条时构造 2~3 选 1 辨析题，干扰项严格取自同轮其余真实三元组且校验 `(subject, predicate, distractor)` 不在真实集合中；`< 2` 条有效区分三元组时不渲染校准卡）。
   - 触发时机：仅在非错误、非 V19 零证据、且当前轮次已给出实质解释（无活跃追问阻断，即 `!canBailoutToExplain` 或 `pedagogicalMove` 为 `DIRECT_EXPLAIN` / `BUDGET_BAILOUT_EXPLAIN` / 缺省）且 `buildSingleTurnCalibrationCheck` 就绪时，在回答卡片底部单层呈现默认紧凑折叠条 **「30 秒脱辅自测 · 检验是否真懂」**：
     - 点击选择 `25% / 50% / 75% / 100%` 把握度后，卡片进入微测态并通过给当前 `TutorAnswerCard` 正文区添加临时模糊遮罩类 `.is-jol-masked`（`filter: blur(6px); user-select: none`）防止瞄答案；
     - 学生点选选项后立即解除正文遮罩、本地揭晓正误，并异步调用 `POST /api/ai/tutor/jol-calibration` 展示校准象限徽章（如 `假懂预警 · 已加入下轮重点补链` 或 `元认知校准精准`）。

---

### 5.2 功能 F2：逆向费曼“给迷糊 AI 学伴挑错”可教智能体（Teachable Agent）

1. **纯 JDK 21 确定性图谱迷思注入器（`backend/learning-common/.../pedagogy/KgMisconceptionInjector.java`）**：
   - 输入：主题 `knowledgePoint`、检索到的真实三元组列表 `List<TripleFact>`（`>= 2` 条；若仅 `1` 条则仅允许方向反转或关系极性反转）、可选 `round` 序号（用于多轮换不同破绽）。
   - 三类确定性破绽构造策略（`FlawType`）：
     1. `DIRECTION_REVERSAL`（非对称方向反转）：针对 `前置于`/`依赖`/`生成`/`决定`/`属于`/`输出` 等有向谓词，将 `(A, P, B)` 反转为错误命题 `(B, P, A)`；
     2. `QUALIFIER_CONTORTION`（条件/极性篡改）：当三元组含限定词或肯定关系时，将“仅在 X 条件下适用 / 必须满足 Y”篡改为“无需考虑 X 在任何场景均适用”或肯定变否定；
     3. `SIBLING_CONCEPT_SWAP`（同域邻接张冠李戴）：存在同谓词或相邻不同主语/宾语三元组 `(A, P1, O1)` 与 `(B, P2, O2)`（$O_1 \ne O_2$ 且 $(A, P_1, O_2)$ 不在真实三元组集中）时，构造张冠李戴命题 `(A, P1, O2)`。
   - 输出 `InjectedMisconception`：`flawType`、`flawTypeLabel`、`groundTruthTriple` `(S, P, O)`、`corruptedStatement`（确定性生成的含错命题文本）、`supportingContextTriples`（其余 1–2 条正确背景三元组，供学伴说对一部分、说错关键一处，增强逼真度）。

2. **`ai-service` 学伴挑错接口（扩展 `FeynmanController` & `FeynmanEvaluationService`）**：
   - **`POST /api/ai/feynman/tutee/challenge`**（仅 `STUDENT`）：
     - 请求 `TuteeChallengeRequest`：`knowledgePoint`（必填，`1..100` 字）、可选 `sessionId`、可选 `nextRound`（`Boolean`）。
     - 流程：检索 `Space 3` 真实三元组（离线诚实返回 `503 KNOWLEDGE_UNAVAILABLE`；0 三元组返回 `available=false` 保守提示，不编造破绽）；调用 `KgMisconceptionInjector.inject(...)` 生成靶向破绽；调用模型（`maxTokens=512`，短超时，若模型异常/空输出则直接回退确定性模板：“学长/学姐好！我刚复习完「主题」，整理了一句笔记：……我总觉得哪里不太踏实，你能帮我看看这句话对不对、为什么吗？”），**经 `EvidenceAndAntiCheatMiddleware` 清洗且校验输出未直接自曝“我是故意写错的”**；
     - 将 `InjectedMisconception` 存入 `AgentStateStore`（命名空间 `feynman_tutee:{sessionId}`，绑定 `userId` 单键隔离）；
     - 响应 `TuteeChallengeResponse`：`available`、`sessionId`、`round`、`knowledgePoint`、`tuteeNote`（迷糊学伴笔记）、`tuteeQuestion`（请教追问）、`hintPrompt`（非剧透线索，如 `提示：留意概念之间的因果/方向或适用前提`，**绝不返回 `groundTruthTriple` 或 `flawType` 答案**）。
   - **`POST /api/ai/feynman/tutee/verify`**（仅 `STUDENT`）：
     - 请求 `TuteeVerifyRequest`：`sessionId`（必填）、`knowledgePoint`（必填）、`studentCritique`（必填，`10..2000` 字）。
     - 流程：按 `(userId, feynman_tutee:{sessionId})` 读取已注入的 `InjectedMisconception`（若会话过期/不存在返回 `404` 或 `400` 引导重新生成笔记）；
     - **双层核验（确定性规则锚定 + LLM 自然语言学伴反馈）**：
       - 先用确定性规则 + `UnderstandingEvidenceAssessor` 检查学生纠偏文本：① `errorDetected`（是否指出错误点/否定错误方向或点出被篡改要素）；② `conceptRepaired`（是否覆盖 `groundTruthTriple` 的正确主宾与关系语义）；
       - 再由模型生成学伴恍然大悟或继续追问的简短回应（模型超时/非 JSON 自动回退确定性反馈）；
       - **架构师决策（与 V20 `learning-service` 服务端权威算分零改动同构对齐）**：按 2 项核验目标输出 `coveredCount = (errorDetected ? 1 : 0) + (conceptRepaired ? 1 : 0)`、`missingCount = 2 - coveredCount`、`misconceptionCount = errorDetected ? 0 : 1`，并按与 `CognitiveDiagnosisService.recordFeynman` 完全相同的权威公式 $\max(0, \frac{\text{covered}}{2} \times 100 - 10 \times \text{misconception})$ 计算 `comprehensionScore`（对应 `100 / 50 / 40 / 0` 分）；这样 `learning-service` 保持 100% 零改动、不开客户端直传任意分数的后门，且与 `StudyPortfolio` 档案页计数文案及落库分数 100% 同分对齐；若 `conceptRepaired == true` 清理 `feynman-gap`，否则将未修复的 `groundTruthTriple` 写入 `feynman-gap`。
     - 响应 `TuteeVerifyResponse`：`sessionId`、`round`、`knowledgePoint`、`errorDetected`、`conceptRepaired`、`coveredCount`、`missingCount`、`misconceptionCount`、`comprehensionScore`、`flawTypeLabel`、`groundTruthTriple`（提交后正式揭晓真实图谱证据！）、`tuteeReply`、`diagnosticFeedback`、`canTryAnotherFlaw`。

3. **前端交互（`FeynmanTeachBackPanel.vue`）**：
   - 在面板顶部新增紧凑二选一模式胶囊：`[data-testid="feynman-mode-examiner"]` **「自由主讲（考官挑漏）」**（默认，100% 保留原有全部功能与测试兼容） vs `[data-testid="feynman-mode-tutee"]` **「给学伴挑错（迷思纠偏）」**；
   - 切到「给学伴挑错」后：选择或输入知识点点击「让学伴先讲一段」→ 展示单层浅底学伴请教卡（带非剧透线索开关）→ 学生输入纠偏理由提交 → 展示“破绽识破 / 关系修复”双徽章、揭晓原图谱三元组证据，并自动调用既有 `learningApi.recordFeynmanDiagnosis(...)`（上报 `coveredCount`/`missingCount`/`misconceptionCount`）将本次纠偏得分沉淀进 V20 认知诊断画像！

---

### 5.3 功能 F3：HippoRAG 式 Hub 抑制型 `PPR + BM25 + RRF` 多跳检索与向量缓存

1. **有界三元组向量 LRU 缓存（`python-knowledge-bridge/scoring.py`）**：
   - 在 `SemanticScorer` 中增加线程安全 `OrderedDict` LRU 缓存 `_triple_emb_cache`（键：`(space_id, "s\0p\0o")`，存储归一化后的 CPU 1D `numpy.ndarray` / `Tensor`，默认容量 `SCORING_CACHE_MAX_ENTRIES=2048`）：
   - 打分时仅对未命中缓存的新三元组批量调用 `self._model.encode(...)`，问题向量每次实时编码 1 条后与候选三元组矩阵做点积余弦；
   - 提供 `invalidate_space(space_id: Optional[int] = None)`，在 `KnowledgeService.upsert_triples` 成功后同步清理对应 `space_id` 向量缓存；
   - 向后兼容保留原 `score(question, triples, space_id=0)` 默认参数签名（既有双参调用与 `FakeScorer` Mock 无需改动）；`ppr_hybrid_ranker` 仅补召回具有正激活（`S_PPR > 0` 或 `S_BM25 > 0`）的边，不向零匹配查询混入无关噪声。

2. **轻量 `PPR + BM25 + RRF` 混合检索器（新建 `python-knowledge-bridge/ppr_hybrid_ranker.py`）**：
   - **严格隔离边界**：在 `Settings` 新增 `hybrid_ppr_enabled: bool = True`（环境变量 `BRIDGE_HYBRID_PPR_ENABLED`，默认 `true`）与 `scoring_cache_size: int = 2048`（`BRIDGE_SCORING_CACHE_SIZE`）。**仅当 `hybrid_ppr_enabled and space_id >= 2 and bool(request.top_k)` 时启用**；`space_id == 1` 或 `top_k == 0`（原始消融研究）100% 执行原路径！
   - **三路信号构建（基于内存已缓存的 `_triple_catalog(space_id)`，`Space 3` 仅 2,462 条边，纯 Python 耗时 `< 8ms`）**：
     1. **BM25 稀疏词法路**：将每条三元组 `s p o` 提取中文字符二元组 + 英文数字词元建立轻量倒排与 IDF（随 `_triple_catalog` 同生命周期缓存，无需每次重算），对查询计算标准 Okapi BM25（$k_1=1.5, b=0.75$）排序；
     2. **Hub 抑制型个性化网页排名（Degree-Penalized PPR）**：
        - 种子节点初始化 $p^{(0)}$：由 `EntityResolver` 解析命中的规范实体（权重 $1.0$）+ BM25 Top-5 三元组关联实体（权重 $0.35$）归一化构成重启分布 $s$；
        - 转移概率（抑制 44 个泛化课程大枢纽）：无向邻接边 $(u, v)$ 的转移权重 $w(u \to v) = \frac{1}{\ln(2 + \deg(v))}$，行归一化得转移矩阵 $M$；
        - 幂迭代（$T = 12$ 步，重启概率 $\alpha = 0.15$）：$p^{(t+1)} = \alpha \cdot s + (1 - \alpha) M^\top p^{(t)}$；
        - 每条三元组 $e = (u, r, v)$ 的图拓扑激活分：$S_{\text{PPR}}(e) = p^{(T)}(u) + p^{(T)}(v)$（连接两个高激活种子之间的 2–3 跳桥接边会获得双端叠加高分！）。
     3. **加权 RRF 多跳候选补全与重排**：
        - 先用 `BM25` 与 `PPR` 的 RRF 组合从全图目录召回 Top-24 高价值多跳桥接候选三元组并入 `triples` 候选池（替代原先仅靠死板词面计数的漏召回短板）；
        - 对候选池计算稠密语义余弦分 $S_{\text{dense}}$，最终对 `(Dense Rank, PPR Rank, BM25 Rank)` 执行加权倒数秩融合（RRF，$k=60$，权重 $0.55 : 0.25 : 0.20$）选出 Top-`top_k`，**同时保留展示给下游的 `TripleHit.score` 为可解释归一化融合相关度（钳制在 `[0, 1]` 且与既有阈值如 CRAG `0.62/0.35` 量纲对齐：以 `max(S_dense, 0.75*S_dense + 0.25*S_ppr_norm)` 保底不压低精确命中的原始余弦分，同时抬升多跳桥接边）**！

---

### 5.4 功能 F4：建课 `Space 3` 跨批次冲突仲裁、先修环路检测与实体规范化消歧

1. **Python Bridge 内部只读快照端点（`GET /internal/knowledge/graph-snapshot`）**：
   - 鉴权：挂载 `Depends(_require_internal_token)`；查询参数 `spaceId: int = 3`；若 `spaceId not in settings.writable_space_ids`（即非 `3`），立即抛出 `HTTPException(status_code=403, detail="仅允许导出可写扩展图空间快照")`。
   - 实现：复用 `knowledge_service.get_graph_snapshot(space_id=3)`（内部直接读取 `_triple_catalog(3)` 内存缓存，限流上限返回 `10,000` 条三元组与去重规范实体列表），响应模型 `GraphSnapshotResponse(spaceId, entityCount, tripleCount, entities, triples)`。

2. **纯 JDK 21 跨图谱拓扑与实体消歧审计器（`backend/learning-common/.../faithfulness/CrossGraphTopologyAuditor.java`）**：
   - 零外部依赖，输入：① 待审校新批次候选三元组 `List<CandidateEdge>`；② 存量 `Space 3` 快照三元组 `List<ExistingEdge>` 与既有实体集 `Set<String>`。
   - **四项确定性审计能力**：
     1. **跨图谱先修有向环路检测（`CROSS_GRAPH_PREREQ_CYCLE`）**：提取先修类谓词（`前置于`、`先修`、`前置知识`、`基础是` 注意方向归一为 `prereq -> target`：其中 `A 前置于 B` 表示 `A -> B`；`B 先修 A` / `B 基础是 A` 同样归一为 `A -> B`），构建“存量先修有向图 + 当前批次待入库先修边”，对每条新先修边 $(u \to v)$ 执行有界 BFS/DFS（最大深度 `6`，最多访问节点 `500`）查找是否存在从 $v$ 回到 $u$ 的存量/混合路径；若存在则标记 `CROSS_GRAPH_PREREQ_CYCLE` 并输出精确环路描述：`跨图谱先修成环：u → ... → v → u`！
     2. **跨图谱非对称逆边冲突（`CROSS_GRAPH_ASYMMETRIC_CONFLICT`）**：新边 $(A, \text{前置于}, B)$ 与存量图谱中已有的 $(B, \text{前置于}, A)$ 直接冲突（也是长度为 2 的二元环特例，给出专门提示）。
     3. **跨图谱同主宾极性互斥冲突（`CROSS_GRAPH_OPPOSITE_CONFLICT`）**：新边 $(A, \text{支持}, B)$ 与存量图谱中已有的 $(A, \text{不支持}, B)$ 极性冲突。
     4. **EDC 事后同义实体规范化归并建议（`ENTITY_CANONICAL_SUGGESTION`）**：当新三元组的主语或宾语不在存量 `entities` 精确集合中，但经归一化（去空格/连字符/括号英文缩写、统一大小写、剥离尾缀 `概念`/`技术`/`框架`/`协议`/`算法`/`方法`，或字符二元组 Jaccard $\ge 0.72$ 且包含前缀长度 $\ge 3$）匹配到存量唯一规范实体 $E_{\text{canon}}$（例如 `SpringBoot框架` → `SpringBoot`，`TCP 协议` → `TCP协议`）时，附加 `ENTITY_CANONICAL_SUGGESTION` 提示并填入 `canonicalSubjectSuggestion` / `canonicalObjectSuggestion`（**注意**：仅同义建议不视为破坏性错误，教师可一键点击采纳替换，也可保留原名；而命中上述 3 类拓扑/极性冲突的候选三元组一律强制 `defaultSelected = false`）。

3. **`ai-service` 与前端 `AdminPptPipelineView.vue` 集成**：
   - `PptPipelineBridgeClient` 新增 `fetchSpace3GraphSnapshot(String traceId)`（超时、未 Mock 或 Bridge 离线返回空快照时，`Iter2TripleExtractionService` 自动回退既有 `retrieveSpace3ForAlignment` 局部对齐，确保既有单测与离线审校 100% 兼容）。
   - `PptPipelineModels.ExtractedTripleDraft` 向后兼容新增 3 个可选字段：`conflictDetail`、`canonicalSubjectSuggestion`、`canonicalObjectSuggestion`（保留原 12 参、15 参构造器重载）。
   - `AdminPptPipelineView.vue`：
     - `ruleFlagLabel` 支持全部 4 类新标签；
     - 当存在 `conflictDetail` 时在三元组行下方以语义警告色展示具体环路/冲突证据（如 `跨图谱先修成环：黑盒测试 → 等价类划分 → 黑盒测试`）；
     - 当存在 `canonicalSubjectSuggestion` 或 `canonicalObjectSuggestion` 时渲染轻量芯片 **「归并至存量实体：XXX（一键应用）」**，点击直接更新该行 `subject`/`object` 并清除该归并提示。

---

## 六、环境变量与双环境部署对齐

新增可配置项（全部提供开箱即用安全默认值，同步写入 `application.yml`、`deploy/compose.server.yml`、`deploy/compose.intranet.yml`、`deploy/.env.server.example`、`deploy/.env.intranet.example`）：

- `BRIDGE_HYBRID_PPR_ENABLED=true`（Python Bridge `Space 2/3` PPR+BM25+RRF 混合检索开关）
- `BRIDGE_SCORING_CACHE_SIZE=2048`（Python Bridge 三元组向量 LRU 缓存条目上限）
- `AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED=true`（PPT 建课 `Space 3` 跨图谱环路与消歧审计开关）

---

## 七、分阶段验证与硬门禁（Verification Matrix）

| 阶段 | 交付模块 | 必过验证指标 |
| --- | --- | --- |
| **M1** | `python-knowledge-bridge`（F3 PPR+BM25+RRF + LRU 缓存 + F4 `/internal/knowledge/graph-snapshot`） | Python Bridge `unittest` 全绿（新增 `test_ppr_hybrid_ranker.py` 与快照 `401/403/200` 单测，验证 `Space 1` & `topK=0` 零改动、缓存命中零重复 `encode`、3 跳桥接召回提升） |
| **M2** | `learning-common` + `ai-service` + `learning-gateway`（F1 JOL 校准内核与接口 + F2 可教智能体挑错接口 + F4 跨图谱先修环路/冲突/消歧审计） | Temurin JDK 21 四模块 Maven 全量 `> 681` 全绿（`0` 失败 / `0` 错误；含 4 象限校准、迷思注入不泄密、3 跳跨图谱环路阻断、Redis 单键 ACL 与旧观测快照兼容测试） |
| **M3** | `frontend` + `deploy` + 8 份核心文档（F1 微校准遮罩卡 + 观测台校准芯片、F2 费曼学伴挑错双模式、F4 建课环路与一键实体归并 UI、Playwright 双视口冒烟、Compose 与文档收口） | Vitest 全绿（`> 140` 文件 / `> 672` 用例）、`scan-vue-classes` `0 missing`、`0 !important`、`npm run build` `0 error / 0 warning`、Playwright `>= 242` 双视口双主题 `0` 溢出、Compose `exit 0`、Flyway 严格 `24` 脚本、8 份文档 `SM-2` `0` 命中 |
