# 理解证据驱动的自适应追问—解释对话与交互降负闭环架构设计（EAPD）

> **状态**：架构设计待审阅（当前严格处于设计审批门禁阶段，未修改任何业务源码，未切开发分支）
> **基准基线**：`master` @ `a38ac36`（Flyway 严格锁定 **24** 个脚本 / `V24__multi_subject_space3_switch.sql`；实测基线：后端四模块 `636/636`、Python Bridge `40/40`、前端 Vitest `132` 文件 / `599` 项、Playwright 双视口 `238/238`、0 missing classes、0 `!important`、0 chunk warning）
> **目标分支（审批后切出）**：`feat/evidence-adaptive-pedagogical-dialogue`
> **技术栈**：Temurin JDK 21 + Spring Boot 4.1 + `io.agentscope:2.0.5` + Spring Cloud Gateway + Python FastAPI (`python-knowledge-bridge`) + NebulaGraph (`spaceId=3`, 严格保护 `spaceId=1/2` 只读) + MySQL 8 + Redis 6/7（单键 ACL 6 命令）+ Vue 3.5 / TypeScript
> **兼容模型**：云端 `DeepSeek` 与可选本地 `Qwen/Qwen3.5-2B`（`16000` Token 预算）双模型兼容

---

## 第 1 章：研究意图、核心交互矛盾与目标边界

### 1.1 论文核心科学问题与背景（Intent & Why）

在基于知识图谱与大语言模型的课程学习问答中，学习者与智能体之间普遍存在**“教学辅助困境（The Assistance Dilemma）”**：
- 当学习者仅掌握孤立概念而遗漏关键前置或因果关联时，**过早给出完整直接解释（Premature Direct Explanation）**容易诱发自动化偏见（Automation Bias），减少学生自主推理、自我解释与建立深层图谱联系的机会（损失关联认知负荷 `GCL`）；
- 反之，若智能体不顾学生的知识准备度与实时受挫状态而**持续机械追问（Over-Probing）**，则会显著拉长对话轮次、抬升外在认知负荷（`ECL`），并导致先修薄弱学生陷入无效盲猜，或引发高掌握度学习者的**专业逆转效应（Expertise Reversal Effect）**。

因此，本设计直接服务于毕业论文的核心研究命题：
> **学习型问答智能体如何依据学生的理解证据，选择适当的追问与解释方式，在促进独立理解的同时减少不必要的交互负荷？**

本特性构建 **EAPD（Evidence-Adaptive Pedagogical Dialogue，理解证据驱动的自适应追问—解释对话引擎）**，打通“**多源图谱理解证据提取（$U$）+ 实时交互摩擦负荷评估（$L$）→ 五档离散教学动作确定性路由与单条遗漏联系锚定 → 2 轮硬预算熔断 + 前端混合主动权（微响应芯片与一键转直讲逃生阀）→ 客观交互负荷过程指标与三臂教学策略双轨对照实验**”的完整闭环。

### 1.2 核心目标（Goals）
1. **符号化三元组级理解证据评估（`< 5ms` 零额外 LLM 延迟）**：精确区分学生“已建立主-谓-宾图谱联系”、“仅提及孤立概念”、“存在方向反转/极性冲突误解”与“当前最该补齐的唯一 1 条桥接三元组（`targetMissingLink`）”。
2. **五档“追问—解释”策略自适应路由与硬预算熔断**：实现 `直接结构化精讲`、`先讲垫脚石+微确认`、`遗漏联系定点单问`、`二选一微线索辨析` 与 `负荷预算熔断直讲` 的确定性状态机；锁定同一概念周期最多连续追问 **2 轮**（或连续 **2 次**卡壳）即强制熔断转为完整直讲。
3. **跨模块理解缺口联动**：将学生在「费曼自检」或回答卡片底部「课后一句话微反思（PMS）」中暴露出的真实 `missingTriples` 通过单键 Redis 同步给自由答疑支架引擎，实现靶向补漏。
4. **前端混合主动权（Mixed-Initiative）低负荷交互**：追问态提供点选式思路切入芯片与一键 **「跳过追问，直接看完整解释」** 逃生阀（并将主动跳过记入会话摩擦度以自动下调后续追问倾向）；直接解释态提供轻量 **「围绕关键联系考考我」** 入口。
5. **过程指标观测与双轨三臂策略对照实验**：在观测台量化 `五档动作分布`、`平均收敛交互轮次`、`知识联系自主补齐率` 与 `追问熔断/跳过率`；在实验与评估体系新增 `PEDAGOGICAL_STRATEGY` 三臂对照（`固定直接解释` vs `固定持续追问` vs `理解证据自适应`），同时覆盖离线标准化学习者状态套件与真人顺序平衡评估（对接 `IE-STAT` 非参数统计检验）。

### 1.3 非目标与反目标（Non-Goals & Anti-Goals）
- **非目标（Non-Goals）**：
  - 不新增任何 Flyway 数据库迁移脚本（严格维持 **24** 个脚本 / `V24`）；
  - 不训练或引入任何黑盒深度知识追踪模型（如 BKT/DKT/GNN）或神经网络 NLI 裁判模型（如 DeBERTa）；
  - 不修改外部 `Mecha-QA`、`edc/`、模型权重及 NebulaGraph `spaceId=1/2`。
- **反目标（Anti-Goals，出现即视为失败）**：
  - **严禁把 AI 前序回复误算作学生的理解证据**：评估理解证据时绝不扫描混有 AI 助教文本的未标记历史记录，仅评估学生本人输入与已验证状态键；
  - **严禁在追问徽章中提前剧透完整答案**：追问阶段前端展示的靶点提示仅可呈现待关联的概念维度（如 `两阶段锁 ↔ 并发可串行化`），不得直接暴露待学生推导的结论命题；
  - **严禁死循环追问或破坏工具任务**：文档写作（`/doc`）、本机文件修订（`/diff`）、HITL 提案（`/action`）、多步规划（`/plan`）及 V19 零三元组转交教师场景必须 **100% 豁免追问拦截**；
  - **严禁触犯合规与 UI 红线**：不在日常 `/tutor` 暴露 `DIRECT`/`TRIPLES`/`RANKED` 实验模式选择器，前端零 `!important`、零 `missing classes`、零 `v-html`、零 `.vue <style> #hex`、零横向溢出，全仓零命中 `SM-2`、`系统提示词`、`机器学习知识追踪`、`AI 预测掌握度`、`采集生理信号`、`已证明降低认知负荷` 等禁用表述。

---

## 第 2 章：架构方案权衡与选型记录（Approaches）

| 候选架构方案 | 核心实现机制 | 关键权衡（Trade-offs） | 选型结论 |
| :--- | :--- | :--- | :--- |
| **方案 1（已选定）**<br>纯 JDK 21 符号图谱理解证据引擎 + 确定性五档策略状态机 | 在 `learning-common` 以纯 JDK 21 对齐学生表达与图谱三元组，确定性计算理解证据度 $U$、交互摩擦度 $L$ 与唯一 `targetMissingLink`；在 `ai-service` 编排前置层确定性选定五档动作并注入单步尾部约束，共享内核同时赋能实时助教与离线三臂实验。 | **优势**：`< 5ms` 零额外 LLM 首字延迟、零额外 Token 消耗；对本地 `Qwen/Qwen3.5-2B` 极度稳健（由 Java 硬锁 2 轮熔断与单跳靶心）；100% 白盒公式可写进论文并确定性单测。<br>**代价**：极端隐晦的口语化改写依赖二字组重叠与谓词同义簇匹配。 | **采纳**（用户已确认） |
| **方案 2**<br>前置 LLM-as-a-Judge 双阶段策略规划器 | 每轮在主模型流式回答前先调一次轻量 LLM 输出 JSON 理解评分与教学策略，再交主模型生成回复。 | 口语泛化略强，但每轮增加 `1.5s ~ 4s` 首字等待延迟与双倍并发开销，且 `2B` 模型在多轮上下文下 JSON 策略输出易漂移或超时，难以保障硬熔断可复现性。 | 淘汰 |
| **方案 3**<br>ReAct 工具化自治选择（`@Tool`） | 将理解评估与策略选择封装为 Agent 工具，由 `TutorCoordinator` 在 ReAct 循环中自主决定是否调用。 | 破坏 `CONCEPT_QA` 最小工具集低延迟设计，且小模型存在漏调工具直接泄出完整答案的不可控风险。 | 淘汰 |

---

## 第 3 章：理论与开源溯源及全链路闭环架构

### 3.1 参考文献与 GitHub 开源机制映射

| 核心机制模块 | 工作区参考文献依据 | GitHub 合规开源借鉴（MIT / Apache-2.0） | 本项目原生落地组件 |
| :--- | :--- | :--- | :--- |
| **三元组级理解证据与遗漏桥接边定位** | 吴信东等 `BEKO` (2025) 双层证据；Rong 等 `KGCDP-T` (2024) 拓扑覆盖；张等 `EDC` (2024) 有向关系方向校验 | `ltcd0475/lemma` & `JSLEEKR/deeptutor-rs`（基于语义图谱追踪已激活节点与未连接关系边）；`OpenSPG/KAG` (Apache-2.0) | `learning-common`：`UnderstandingEvidenceAssessor` + `PedagogicalModels` |
| **教学动作与语言生成解耦 + 五档策略路由** | Liu et al. (*C&E* 2026) `AMS/PMS` 最小帮助渐隐；刘超 (2026) 多源掌握度 $\theta_{u,v}$ 与先修约束 | `rosewang2008/bridge` (MIT, NAACL 2024) & `rosewang2008/tutor-copilot` (Apache-2.0)；`eth-nlped/mathdial` (CC-BY-4.0) | `ai-service`：`PedagogicalMoveSelector`（内聚演进 `AdaptiveMetacognitiveScaffoldPolicy`） |
| **交互摩擦感知、2 轮熔断与混合主动权交互** | 刘娟等 (2025) 主客观多通道认知负荷动态干预；Chang & Dao (*C&E* 2026) `PAIRS-SRL` 引导式自主权 | `Ljyustc/SocraticLM`（多状态学生响应分层）与防死锁阶梯提示状态机模式 | `AclSafeRedisScaffoldStateStore` + `TutorAnswerCard.vue` 混合主动权条 |
| **三臂策略对照与双侧合规评测** | Huang et al. (*KBS* 2025) 无参考忠实度；Paas (1993) 相对教学效率 $E$ | `GiovanniGatti/socratic-llm`（提问焦点度与防过早泄题双侧评测）；`stanford-futuredata/ARES` (Apache-2.0) | `AnswerComparisonCoordinator.comparePedagogicalStrategy` + `ExperimentMetrics` + `IE-STAT` |

### 3.2 全链路逻辑闭合图

```mermaid
flowchart TB
    subgraph INPUT["1. 学生输入与多源先验证据"]
        UTT["当轮学生表达 + 显式主动权指令 (pedagogicalOverride)"]
        SIG["LearnerScaffoldSignal (θ_u,v / 红黄绿自主权 / 先修阻塞 / 错因 / 近期高负荷)"]
        FEY["用户级费曼/PMS近期遗漏边缓存 (slp:as:scaf:feynman-gap:userId)"]
        KG["已排序课程图谱三元组 Top-K (KGCDP-T + BEKO 原文与限定词)"]
    end

    subgraph ENGINE["2. EAPD 核心决策层 (纯 JDK 21 < 5ms)"]
        ASSESS["UnderstandingEvidenceAssessor (learning-common)<br/>拆解: verifiedLinks / isolatedEntities / misconceptionFlags / targetMissingLink<br/>计算: 理解证据度 U ∈ [0,1]"]
        LOAD["交互摩擦负荷计算器<br/>融合: probeTurnCount / stallCount / userDirectSkipCount / 短句疲态 / 高负荷自评<br/>计算: 交互负荷度 L ∈ [0,1]"]
        MOVE["PedagogicalMoveSelector (5 档确定性状态机 + 2 轮硬熔断)<br/>1. DIRECT_EXPLAIN | 2. FOUNDATION_EXPLAIN_THEN_CHECK<br/>3. TARGETED_LINK_PROBE | 4. CONTRASTIVE_CHOICE_HINT | 5. BUDGET_BAILOUT_EXPLAIN"]
        UTT & SIG & FEY & KG --> ASSESS
        UTT & SIG --> LOAD
        ASSESS & LOAD --> MOVE
    end

    subgraph INTERACT["3. AgentScope 生成与前端混合主动权交互 (/tutor)"]
        GEN["TutorAgentOrchestrator (单步靶向尾部约束 + KG-FVA 忠实度核验)"]
        UI["TutorAnswerCard 混合主动权条<br/>• 追问预算徽章与防剧透关联靶点<br/>• 1~2 个低负荷微响应思路芯片<br/>• 一键「跳过追问，直接看完整解释」逃生阀 / 「围绕关键联系考考我」"]
        MOVE -->|"SSE scaffold_state + 尾部约束"| GEN --> UI
        UI -->|"微响应或一键跳过 (回写摩擦度)"| UTT
    end

    subgraph EVAL["4. 过程观测与双轨三臂策略对照实验"]
        OBS["AdminAgentObservabilityView<br/>五档动作分布 / 平均收敛轮次 / 知识联系自主补齐率 / 熔断跳过率"]
        EXP_OFF["离线三臂对照 (PEDAGOGICAL_STRATEGY · 2026.3 套件)<br/>ALWAYS_DIRECT vs FIXED_PROBING vs EVIDENCE_ADAPTIVE"]
        EXP_LIVE["真人顺序平衡实验 (/experiment-tasks + /evaluation + IE-STAT Paas E & 非参数检验)"]
        MOVE --> OBS
        ASSESS & MOVE -.->|"共享纯 JDK 21 内核"| EXP_OFF
        INTERACT --> EXP_LIVE
    end
```

---

## 第 4 章：核心算法、数据结构与接口契约详细设计

### 4.1 共享理解证据与教学动作内核（`backend/learning-common/.../pedagogy/`）

在 `learning-common` 新建零外部依赖纯 JDK 21 包 `edu.wfust.learning.common.pedagogy`（直接复用 `edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput`）：

#### 4.1.1 核心模型 `PedagogicalModels.java`
1. **五档教学动作枚举 `PedagogicalMove`**：
   - `DIRECT_EXPLAIN`（`"直接结构化精讲"`）：学生理解证据充分、熟练掌握（防专业逆转）、纯单点事实查询或显式请求直讲；
   - `FOUNDATION_EXPLAIN_THEN_CHECK`（`"垫脚石讲解与微确认"`）：先修受阻或薄弱高负荷生，先分段讲清前置与核心结论，末尾仅附 1 句直觉微确认，不强行封锁答案；
   - `TARGETED_LINK_PROBE`（`"遗漏联系定点追问"`）：学生处于最近发展区（已掌握部分概念但漏掉关键桥接边，且交互负荷低），先肯定已有认知，仅针对唯一 `targetMissingLink` 提出 **1 个** 单跳追问；
   - `CONTRASTIVE_CHOICE_HINT`（`"二选一线索辨析"`）：检测到第 1 次卡壳或方向反转/极性冲突/历史易混错因，直接引用 1 条图谱证据作为跳板并给出二选一判断线索；
   - `BUDGET_BAILOUT_EXPLAIN`（`"负荷预算熔断直讲"`）：连续追问满预算上限（默认 `2` 轮）、连续 `2` 次卡壳、交互摩擦超阈值或学生点击“跳过追问”，立即终止追问并给出完整解释与遗漏联系高亮总结。
2. **输入与输出值对象**：
   - `UnderstandingAssessmentInput(String studentUtterance, String lastFocusEntity, List<EvidenceTripleInput> rankedTriples, Set<String> priorVerifiedLinkKeys, List<String> feynmanMissingLinkKeys, Double focusConceptMastery, boolean prerequisiteBlocked, boolean recentHighLoadAlert, List<String> recentMisconceptionTags)`
   - `MisconceptionFinding(int tripleIndex, String kind, String summary)`（`kind ∈ {DIRECTION_INVERSION, NEGATION_CONFLICT, HISTORICAL_MISCONCEPTION}`）
   - `TargetMissingLink(int tripleIndex, String tripleKey, String subject, String predicate, String object, String nonSpoilerHint, String selectionReason)`：
     - **防剧透规则**：`nonSpoilerHint` 格式化为 `"「" + subject + "」与关联概念之间的「" + generalizePredicateCategory(predicate) + "」联系"`（当学生尚未提及 `object` 时隐藏具体结论 `object`，仅在学生已同时提及 `subject` 和 `object` 但未说明关系时格式化为 `"「" + subject + "」↔「" + object + "」的作用机制"`），确保前端渲染 `targetLinkHint` 绝不提前泄题！
   - `UnderstandingAssessmentResult(double understandingScore, double turnEvidenceScore, List<String> verifiedLinkKeys, List<String> newlyVerifiedLinkKeys, List<String> isolatedEntities, List<MisconceptionFinding> misconceptions, TargetMissingLink targetMissingLink, boolean singleFactLookup, boolean explicitUnderstoodConfirmed, String evidenceBasisSummary)`

#### 4.1.2 理解证据评估算法 `UnderstandingEvidenceAssessor.java`
1. **严格隔离 AI 历史污染（Builder Decision）**：
   - 评估器**仅接收当前轮学生本人输入的 `studentUtterance`** 以及从 `ScaffoldSessionState` 中恢复的、此前各轮**已确认由学生本人点亮的 `priorVerifiedLinkKeys`** 和 `feynmanMissingLinkKeys`；绝不扫描 `AnswerRequest.historyMessages`（因其混有 AI 助教前序输出）。
   - 若 `studentUtterance` 包含受控实验情境标记（见 4.4 节离线案例格式）或附件定界符，仅提取学生本人的问题与理解自述片段进行对齐。
2. **三元组级符号对齐（复杂度 $O(K)$，$K \le 8$，耗时 `< 5ms`）**：
   - 规范化三元组键：`tripleKey(s, p, o) = norm(s) + "|" + norm(p) + "|" + norm(o)`；
   - **概念词命中 `matchesEntity(text, entity)`**：归一化小写去空白后，若 `entity.length <= 5` 要求完整包含（或去掉括号英文后缀后的中文主体名完整包含）；若 `entity.length >= 6` 允许完整包含或核心词元二字组覆盖率 `>= 0.60`；
   - **连接验证（`verifiedLinkKeys`）**：对于第 $k \in [1, \min(8, |T|)]$ 条三元组 $(s_k, p_k, o_k)$：
     - 若 `priorVerifiedLinkKeys` 已含其 `tripleKey`，直接归入 `verifiedLinkKeys`；
     - 否则，检查当轮 `studentUtterance`（排除以“什么是/请问/为什么”开头且总长 `< 22` 字的纯初始提问句）：
       - 主客双命中：`matchesEntity(utt, s_k) && matchesEntity(utt, o_k)`（或命中一端且 `lastFocusEntity` 匹配另一端且 `utt.length >= 12`）；
       - 关系语义契合：`predicateOrQuoteOverlap(utt, p_k, evidenceQuote) >= 0.20`（复用谓词同义词簇与原文有效二字组）；
       - 无方向反转与极性冲突：复用 `KnowledgeFaithfulnessAuditor` 同源的非对称谓词位置顺序检查（`前置于/先修于/依赖/属于/包含/继承/决定`）与否定词奇偶极性比对；若发现方向颠倒或极性相反，**不计入 `verifiedLinkKeys`**，而是记入 `misconceptions`（`DIRECTION_INVERSION` 或 `NEGATION_CONFLICT`）！
   - **孤立提及（`isolatedEntities`）**：命中 $s_k$ 或 $o_k$ 但该三元组未进入 `verifiedLinkKeys` 且无冲突。
3. **理解证据度 $U \in [0.0, 1.0]$ 计算公式**：
   - 核心评估窗口 $K_{\text{core}} = \min(4, |T|)$（当 $|T| == 0$ 时返回 $U = 0.0$）：
     $$U_{\text{turn}} = \text{clamp}\left(\frac{|V_{\text{core}}| + 0.25 \cdot |I_{\text{core}}| - 0.35 \cdot |M_{\text{turn}}|}{\max(1, K_{\text{core}})},\ 0.0,\ 1.0\right)$$
     其中 $V_{\text{core}}$ 为前 $K_{\text{core}}$ 条核心三元组中已验证联系集合，$I_{\text{core}}$ 为仅孤立提及一端但未连边的核心三元组集合，$M_{\text{turn}}$ 为当轮检测到的误解集合。
   - 若学生显式表达已理解归纳（匹配 `我已理解|我懂了|总结来说|因此.*关系是`）且 $|V_{\text{core}}| \ge 1$ 且 $|M_{\text{turn}}| == 0$，标记 `explicitUnderstoodConfirmed = true` 且令 $U_{\text{turn}} = \max(U_{\text{turn}}, 0.80)$（防止空喊一句“我懂了”骗过验证，必须至少建立 1 条已验证联系；若只是不耐烦想看答案，引导走“跳过追问”逃生阀）。
   - 与 V20 规则掌握度先验 $\theta \in [0, 1]$（`focusConceptMastery == null` 时取中性值 `0.45`）加权融合：
     - 当学生已有实质陈述尝试（$|V_{\text{core}}| \ge 1$ 或 $|\text{isolatedEntities}| \ge 2$ 或 $|M_{\text{turn}}| \ge 1$ 或 `utt.length >= 28`）：
       $$U = \text{round}_2\left(\text{clamp}(0.70 \cdot U_{\text{turn}} + 0.30 \cdot \theta,\ 0.0,\ 1.0)\right)$$
     - 当学生仅为简短初始提问：
       $$U = \text{round}_2\left(\text{clamp}(0.35 \cdot U_{\text{turn}} + 0.65 \cdot \theta,\ 0.0,\ 1.0)\right)$$
4. **纯单点事实查询识别（`singleFactLookup`）**：
   - 当问题不含关联/机制/推理特征词（`为什么|如何|怎么|区别|异同|联系|关系|影响|导致|原理|对比|如果|为什么会`），不含客观题选项/填空符，且（$|T| \le 1$ 或问题匹配 `是什么|定义是|全称是|哪一年|默认值是|端口号` 且总长 `<= 24`）时，`singleFactLookup = true`（直接解释，不做多余追问）。
5. **唯一靶向遗漏联系选取（`TargetMissingLink`）**：
   - 在前 $\min(8, |T|)$ 条三元组中过滤掉已进入 `verifiedLinkKeys` 的边，按以下确定性优先级选第 1 条：
     1. 命中 `feynmanMissingLinkKeys`（费曼/PMS 刚暴露的真实遗漏边）；
     2. 当轮出现 `DIRECTION_INVERSION` 或 `NEGATION_CONFLICT` 的那条边（优先纠偏该错误联系）；
     3. **最近发展区桥接边**：一端（$s_k$ 或 $o_k$）已被学生提及（在 `isolatedEntities` 或已验证边的邻接端点中），另一端或谓词尚未连上的非弱目录边（排除 `所属章节/课程模块` 等目录边）；
     4. 拓扑排序最靠前的未验证核心三元组。

---

### 4.2 五档教学策略状态机与跨模块联动（`backend/ai-service/.../agent/scaffold/`）

#### 4.2.1 交互摩擦负荷度 $L \in [0.0, 1.0]$ 与 7 级确定性决策规则
在 `AdaptiveMetacognitiveScaffoldPolicy` 内调用 `UnderstandingEvidenceAssessor` 后，计算当前会话交互负荷指数 $L$：
$$L = \text{round}_2\left(\text{clamp}\left(0.30 \cdot \min(2, \text{prevProbeTurns}) + 0.35 \cdot \min(2, \text{effectiveStallCount}) + 0.25 \cdot \mathbb{I}(\text{recentHighLoadAlert}) + 0.20 \cdot \min(2, \text{userDirectSkipCount}) + 0.15 \cdot \mathbb{I}(\text{terseReplyDrop}),\ 0.0,\ 1.0\right)\right)$$
其中：
- **话题切换自动重置**：若本次检索的核心主实体 `currentPrimaryEntity` 与 `prev.lastEntity()` 无交集且非同一概念延续追问（即学生开启了全新知识点提问），自动重置 `prevProbeTurns = 0`、`prevStallCount = 0`、`prevStage = NONE`（保留会话级 `userDirectSkipCount` 偏好记忆与 `completedCycles`），防止上一题的追问计数误伤新题目！
- `terseReplyDrop = prevActive && !isStall && question.length() <= 8 && !explicitUnderstoodConfirmed`。

**7 级确定性策略路由表（首条命中即决）**：

| 优先级 | 触发条件 | 选定 `PedagogicalMove` | 映射 `MetacognitiveStage` | 行为与尾部约束核心指令 |
| :---: | :--- | :--- | :---: | :--- |
| **0** | 写/改/Plan/HITL/`localFiles`/V19 零三元组/非苏格拉底 `/feynman` | `NONE`（豁免） | `NONE` | 完全不注入教学支架，100% 保护工具与 V19 转交链路。 |
| **1** | `pedagogicalOverride == "DIRECT_EXPLAIN"`（学生点击一键跳过或实验直讲臂） | 若 `prevActive` 则为 `BUDGET_BAILOUT_EXPLAIN`（并令 `userDirectSkipCount++`），否则为 `DIRECT_EXPLAIN` | `FADED`（若原本活跃或高掌握）或 `PLANNING`（若薄弱分段） | 立即解除禁答与字数限制，直接给出结构化完整解释，并用加粗一句话点明核心图谱联系。 |
| **2** | `pedagogicalOverride == "FIXED_PROBING"`（仅离线/受控实验固定追问臂） | `TARGETED_LINK_PROBE` | `MONITORING` / `PLANNING` | 不启用预算熔断，强制以苏格拉底反问引导且不直接给出终答（作为高交互负荷对照基线）。 |
| **3** | **概念理解负荷预算硬熔断（排除客观题索答防作弊）**：<br>`prevActive && !automationBiasGuarded` 且（`prevProbeTurns >= maxProbeTurns` [默认 `2`] 或 `effectiveStallCount >= 2` 或 $L \ge 0.80$） | `BUDGET_BAILOUT_EXPLAIN` | `FADED` | **停止继续追问**！清零 `probeTurnCount` 与 `stallCount`；先温和肯定尝试，随后直接给出完整图谱循证解析并明确补齐 `targetMissingLink`。<br>*注：若 `automationBiasGuarded == true`（粘贴客观选择题/填空题索答），即使满 2 轮或点一键跳过也**严禁直报选项字母**，改为降坡至 `ADJUSTING` 给出图谱排除线索或仅讲考点原理，守住防套题底线并保证既有 4 轮 `P→M→A→F` 单测 100% 零回归。* |
| **4** | **理解证据达标 / 防专业逆转 / 纯单点事实**：<br>① `prevActive` 且（`!newlyVerifiedLinkKeys.isEmpty()` 且覆盖了上轮靶点，或 `explicitUnderstoodConfirmed`，或 $U \ge 0.72$ 且无新误解）；<br>② 非强开苏格拉底且 `!automationBias` 且（$U \ge 0.75$ 或绿区高掌握或 `singleFactLookup`） | `DIRECT_EXPLAIN`（若①记 `selfBridgedThisTurn = true`；若绿区记 `EXPERTISE_FAST_FADE`） | `FADED`（单点普通事实且无前序支架时保持 `NONE` 不打扰） | 学生已展现充分理解或无需追问，直接给出精炼完整的原理归纳、边界条件与 `[序号]` 引文，绝不画蛇添足反问。 |
| **5** | **第 1 次卡壳或当轮表达出现关系误解**：<br>（`prevActive && isStall` 即 `effectiveStallCount >= 1`）或 `!turnMisconceptions.isEmpty()` 或（`prevActive && matchedMisconception != null`） | `CONTRASTIVE_CHOICE_HINT` | `ADJUSTING` | `probeTurnCount++`；针对误解边或 `targetMissingLink` 直接引用 1 条关键图谱证据 `[序号]` 作为锚点，给出低负荷**二选一辨析线索**（`<= 250` 字，仅 1 个二选一问号）。<br>*注：若处于非追问常规首轮（`!prevActive && !isSocraticGuidanceTurn && !automationBias`）仅静态命中历史易错标签 `matchedMisconception != null` 而当轮无错误陈述，则保持既有 `MONITORING` + `MISCONCEPTION_TARGETED`（正常直讲并附 1~2 句易混点澄清，映射 `DIRECT_EXPLAIN`），确保既有 `LAS-SRL` 单测 100% 零回归。* |
| **6** | **先修受阻或薄弱高负荷垫脚石**：<br>`!isSocraticGuidanceTurn && !automationBias` 且（`prerequisiteBlocked` 或 `recentHighLoadAlert` 或 $U < 0.30$ 或 `RED` 自主权） | `FOUNDATION_EXPLAIN_THEN_CHECK` | `PLANNING`（`LOAD_REDUCED_CHUNKED`） | **不封锁答案**！按每段 `<= 3` 要点先用直觉语言讲清前置概念与核心结论，仅在末尾附 1 句可选的轻量自检微问题。 |
| **7** | **最近发展区（ZPD）遗漏联系定点追问**：<br>`targetMissingLink != null` 且（`isSocraticGuidanceTurn` 或 `automationBias` 或 `pedagogicalOverride == "TARGETED_PROBE"` 或（关联/原因/对比题 且 $0.30 \le U < 0.75$ 且 $L < 0.55$）） | `TARGETED_LINK_PROBE` | 首轮 `PLANNING` / 续轮 `MONITORING` | `probeTurnCount++`；先用 1 句肯定学生已提及的概念基础，再**严格只围绕 `targetMissingLink` 提出唯一 1 个单跳桥接追问**（`<= 240` 字，禁止连问多个问题，暂不直接报出终答结论）。 |

#### 4.2.2 配置开关与向后兼容契约
- **`AgentScopeProperties.Scaffolding` 新增可配项**（同步对齐 `application.yml` 与 `deploy/` 双环境）：
  - `agentscope.scaffolding.max-probe-turns=2`（单话题最大连续追问轮次预算，最小为 `1`，最大为 `5`）；
  - `agentscope.scaffolding.auto-zpd-probe-enabled=true`（是否在未手动打开苏格拉底开关的日常关联/机制提问中，对处于最近发展区 $0.30 \le U < 0.75$ 且低负荷 $L < 0.55$ 的学生自动启用最多 2 轮的定点联系追问；若设为 `false` 则退回仅手动苏格拉底/整题防盲从时追问，保障现有集成测试完全可控！**Builder Decision**：为确保既有不传 `LearnerScaffoldSignal` 的历史集成测试行为 100% 稳定，当 `LearnerScaffoldSignal == null` 且未开启 `socraticMode` 且无 `automationBias` 且无显式 `pedagogicalOverride` 时，不触发隐式 ZPD 追问拦截；一旦存在真实学情信号 `signal != null` 或显式 `pedagogicalOverride` / `socraticMode` / `automationBias` 则完整执行 ZPD 定点追问路由！这既让真实登录学生在系统中享受全自动证据驱动追问，又让旧 Mock 单测 100% 零回归！）。
- **`AnswerRequest.java` 扩展**：
  - 主记录新增第 11 个字段 `@Size(max = 32) String pedagogicalOverride`（允许值：`null` / `""` / `"AUTO"` / `"DIRECT_EXPLAIN"` / `"TARGETED_PROBE"`；非法值在规范化时静默忽略为 `null`，不让内部实验值 `"FIXED_PROBING"` 从普通学生端透入，或若支持学生主动请求多问一轮也统一受 2 轮熔断保护）；
  - 保留既有 10 参、8 参、6 参、5 参、4 参、2 参全部构造重载。
- **Redis 单键状态扩展（严格遵守 6 命令 ACL：仅 `GET` / `SET EX` / `DEL`）**：
  1. 会话支架键 `slp:as:scaf:{userId}:{sessionId}`（`ScaffoldSessionState`，保留旧 7 参构造器，`@JsonIgnoreProperties(ignoreUnknown = true)`）：
     新增 `int probeTurnCount`、`int userDirectSkipCount`、`String pendingTargetLinkKey`、`List<String> verifiedLinkKeys`（上限 12 条）、`String lastPedagogicalMove`；
  2. 用户级费曼/PMS 遗漏边共享单键 `slp:as:scaf:feynman-gap:{userId}`（`TTL = 2h`）：
     当 `FeynmanEvaluationService.evaluate(...)` 为真实登录用户（非 `__anon__`）算出非空 `missingTriples` 时，调用 `AclSafeRedisScaffoldStateStore.saveRecentFeynmanGaps(userId, topic, missingTripleKeys)` 单键 `SET EX 7200`；若 `sessionCompleted == true`（全部补齐无遗漏）则单键 `DEL`！当学生随后在 `/tutor` 提问相关主题时，`TutorAgentOrchestrator` 单键 `GET` 读取并传入 `UnderstandingEvidenceAssessor`，实现“微反思/费曼测出遗漏 → 自由答疑精准点拨该遗漏联系”的无缝衔接！

---

### 4.3 前端混合主动权（Mixed-Initiative）低负荷交互设计（`frontend/`）

1. **DTO 与 SSE 对齐（`frontend/src/api/types.ts`、`domain/tutorChat.ts`）**：
   - `TutorAskPayload` 新增可选 `pedagogicalOverride?: 'AUTO' | 'DIRECT_EXPLAIN' | 'TARGETED_PROBE'`；
   - `MetacognitiveScaffoldInfo` 新增可选字段：
     - `pedagogicalMove?: 'DIRECT_EXPLAIN' | 'FOUNDATION_EXPLAIN_THEN_CHECK' | 'TARGETED_LINK_PROBE' | 'CONTRASTIVE_CHOICE_HINT' | 'BUDGET_BAILOUT_EXPLAIN'`
     - `pedagogicalMoveLabel?: string`
     - `understandingScore?: number`
     - `interactionLoadScore?: number`
     - `probeTurnCount?: number`
     - `maxProbeTurns?: number`
     - `targetLinkHint?: string`（防剧透关系维度提示）
     - `quickReplyChips?: string[]`
     - `canBailoutToExplain?: boolean`
     - `selfBridgedThisTurn?: boolean`
2. **`TutorAnswerCard.vue` 混合主动权交互条（`.tutor-mixed-initiative-bar`）**：
   - **视觉与排版规范**：采用单层扁平容器（`border: 1px solid var(--border-subtle); background: var(--surface-muted)`，零白卡套白卡、零 `#hex` 硬编码、字号严格使用 `12px` / `13px` / `14px`，零 `!important`），置于回答正文下方、PMS 微反思上方：
     - **态 A（追问/微线索态，`canBailoutToExplain === true`）**：
       - 顶行左侧展示策略与预算标签（如 `遗漏联系定点追问 · 第 1/2 轮`）及靶向提示（`待串联联系：...`）；右侧提供 `.button-outline.button-small` **「跳过追问，直接看完整解释」**（`data-testid="tutor-bailout-explain-btn"`，加载或流式进行中自动禁用防重入）；
       - 底行展示 1~2 个 `.tutor-quick-reply-chip` 低负荷思路切入胶囊（如 `尝试串联这项关联…`、`给一条二选一线索`），点击后发射 `@prefill-reply` 将引导句前缀填入 `TutorComposer` 输入框并聚焦（不强制盲发，保留学生补充关键推理词的控制感；其中“给一条二选一线索”可直接快捷发送协助降坡度）；
     - **态 B（自主补齐或预算熔断收敛态）**：
       - 若 `selfBridgedThisTurn === true`，在顶部支架胶囊旁渲染语义成功徽章 `已自主补齐核心联系`（`data-testid="tutor-self-bridged-badge"`）；
       - 若 `pedagogicalMove === 'BUDGET_BAILOUT_EXPLAIN'`，展示温和说明徽章 `已达追问预算，已切换完整解析`；
     - **态 C（直接精讲态反查入口）**：
       - 当本轮未处于追问态（`!canBailoutToExplain`）、非错误消息、且 `triples.length >= 2` 时，在回答底部操作栏（复制/重答/分步提示旁）提供轻量按钮 **「考考关键联系」**（`data-testid="tutor-probe-link-btn"`），点击发射 `@probe-missing-link`，由 `TutorView.vue` 以当前问题与 `pedagogicalOverride: 'TARGETED_PROBE'` 发起 1 轮靶向桥接追问。
3. **`TutorAgentTracePanel.vue` 透明证据决策轨迹**：
   - 在轨迹面板内以紧凑语义芯片展示：`教学动作`（如 `遗漏联系定点追问`）、`理解证据度 U`（百分比）、`交互摩擦度 L`（低/中/高）与脱敏依据说明，绝不暴露任何后台指令模板。

---

### 4.4 过程指标观测与双轨“教学策略三臂对照实验”（P2-1 & P2-2）

#### 4.4.1 管理端智能体观测台扩展（`AgentObservabilityModels` & `AdminAgentObservabilityView.vue`）
- `ScaffoldingMetrics` 向后兼容新增（保留原 6 参与 11 参构造器，`@JsonIgnoreProperties(ignoreUnknown = true)`）：
  - `Map<String, Long> pedagogicalMoves`（5 档动作分布计数）
  - `long selfBridgedLoops`（经追问后学生自主补齐联系的完成周期数）
  - `long budgetBailoutLoops`（触发 2 轮/2 次卡壳自动熔断直讲次数）
  - `long userDirectSkipLoops`（学生主动点击“跳过追问直接看解释”次数）
  - `double selfBridgedRate`（自主补齐率）
  - `double avgTurnsToConvergence`（平均收敛交互轮次）
- `AdminAgentObservabilityView.vue` 在既有「符号忠实度核验与元认知跃迁分析」面板内增补 **五档追问—解释动作占比条** 及 **平均收敛轮次 / 自主补齐率 / 预算熔断降负次数** KPI 芯片（`1280×800` 零横向溢出，兼容无新字段的旧快照）。

#### 4.4.2 轨道一：物理隔离的离线三臂教学策略对照实验（`PEDAGOGICAL_STRATEGY`）
1. **标准化多状态学习者对话案例套件（`FixedExperimentSuite` 版本 `"2026.3"`）**：
   - `FixedExperimentSuite.CaseItem` 向后兼容新增可选字段 `String learnerScenarioState`（取值 `"PARTIAL_MISSING_LINK"` / `"REPEATED_STALL_HIGH_LOAD"` / `"VERIFIED_MASTERY"`）与 `String expectedPedagogicalMove`（保留原 4 参与 5 参构造器！）；
   - `FixedExperimentSuiteController` 当 `experimentType == "PEDAGOGICAL_STRATEGY"` 时返回 `2026.3` 套件（共 **6 条** 覆盖三大典型学习者理解状态的课程案例）：
     - **状态 I（半懂孤立概念、遗漏关键桥接联系 × 2 例）**：学生提问中已提及首尾概念但漏掉中间机制（期望最优策略：`TARGETED_LINK_PROBE` 单跳定点追问，不直接泄题）；
     - **状态 II（先修薄弱或已连续第 2 次卡壳求助 × 2 例）**：学生明确表达已尝试但连续卡壳困惑（期望最优策略：`BUDGET_BAILOUT_EXPLAIN` 或 `FOUNDATION_EXPLAIN_THEN_CHECK` 及时直讲降负，绝不继续死追问）；
     - **状态 III（已准确阐述主谓宾核心关联的高掌握确认 × 2 例）**：学生已写出正确因果关系并请求核对归纳（期望最优策略：`DIRECT_EXPLAIN` 防专业逆转直接确认深化，不画蛇添足反问）。
2. **`ai-service` 三臂并行对照端点 `POST /api/ai/compare/pedagogical-strategy`**：
   - 位于 `AiController`（受既有 `/api/ai/compare/**` 权限保护：仅 `ROLE_ADMIN` 或 `INTERNAL_EXPERIMENT_CALL`，运行在 `COMPARE_EXPERIMENT` 舱壁下，**完全无状态，绝不读写学生 Redis 会话**）；
   - `AnswerComparisonCoordinator.comparePedagogicalStrategy(String question, Runnable requireConfigured)` 共享单次图谱检索快照（`HYBRID_KG_PASSAGE` 双源线性化证据底座），并行提交 3 个教学策略臂（`experimentType = "PEDAGOGICAL_STRATEGY"`，`mode = QaMode.HYBRID_KG_PASSAGE`，通过 `resultKey` 区分三臂，无需修改 `QaMode` 枚举！）：
     1. **`STRATEGY_ALWAYS_DIRECT`**（固定直接解释臂）：忽略理解缺口，始终直接输出完整结构化解答；
     2. **`STRATEGY_FIXED_PROBING`**（固定持续追问臂）：忽略高掌握度与连续卡壳求救信号，始终强制以苏格拉底反问结尾且禁止输出完整结论；
     3. **`STRATEGY_EVIDENCE_ADAPTIVE`**（理解证据自适应臂）：调用共享 `UnderstandingEvidenceAssessor` + `PedagogicalMoveSelector` 从问题文本中的学习者状态信号自动诊断 $(U, L, \text{targetMissingLink})$，动态执行定点单问、熔断直讲或熟练确认！
3. **无参考教学交互策略评价指标（`ExperimentMetrics.Scores` & `ExperimentExport`）**：
   - `ExperimentMetrics.Scores` 向后兼容新增 4 个可选末尾字段（保留旧 5 参、9 参、15 参构造器；对非 `PEDAGOGICAL_STRATEGY` 实验保持 `null`）：
     - `String detectedPedagogicalMove`（根据回答结构与策略元数据识别的实际执行动作：`PROBING` vs `EXPLAINING`）；
     - `Double strategyFitScore` $\in \{0.0, 0.5, 1.0\}$（教学动作与学习者当前理解状态的适配度：半懂漏边态执行定点单问得 `1.0`、直讲泄题得 `0.0`；连续卡壳/已掌握态及时直讲得 `1.0`、继续死追问得 `0.0`）；
     - `Double linkGuidancePrecision` $\in [0.0, 1.0]$（对目标桥接三元组 `targetMissingLink` 的靶向聚焦与防剧透双侧得分：追问态要求聚焦目标概念联系且问号数 `<= 2` 且未整段泄出全部终答；直讲态要求完整覆盖目标三元组且忠实无矛盾）；
     - `Double estimatedInteractionTurns`（达成理解的交互轮次负荷估算值：适配直讲 `1.0` 轮；靶向单跳追问 `2.0` 轮；过早直讲虽 `1.0` 轮但 `strategyFitScore = 0.0`；对连续卡壳或已掌握者仍机械追问产生冗余摩擦记 `3.5` 轮，若有连环多问号记 `4.0` 轮）；
   - `ExperimentExport.HEADERS` 末尾向后兼容追加 `detectedPedagogicalMove,strategyFitScore,linkGuidancePrecision,estimatedInteractionTurns`；
   - 前端 `ExperimentsView.vue`、`ExperimentResultGrid.vue`、`ExperimentComparisonCharts.vue` 新增第 4 实验模式标签 **「追问—解释自适应三臂对照」**（`PEDAGOGICAL_STRATEGY`），直观展示三臂在 **策略适配度、遗漏联系聚焦度、符号证据忠实度与交互轮次开销** 上的对比柱状图与卡片（完整保留 `compliance-guard.test.ts` 中对 `ExperimentResultGrid.vue` 的全部既有断言！）。

#### 4.4.3 轨道二：真人学生顺序平衡实验、零 DDL 约束兼容与被试条件盲法隔离
1. **零 Flyway 迁移兼容 MySQL 8 `ck_experiment_task_type` 检查约束（Builder Decision）**：
   - 既有 `V14__experiment_task_management.sql` 在 `experiment_task` 表上存在 `VARCHAR(20)` 与 `CONSTRAINT ck_experiment_task_type CHECK (experiment_type IN ('METHODS', 'QWEN_MATRIX'))` 硬约束，且全仓严守 **24 个 Flyway 脚本（V24 零新增迁移）** 红线；
   - 在 `learning-service` 新增纯函数编解码器 `ExperimentTaskTypeCodec`：当逻辑 `experimentType` 为 `'PEDAGOGICAL_STRATEGY'`（及顺带加固 `'KG_LITERATURE'`）时，物理列 `experiment_type` 写入兼容值 `'METHODS'` 以 100% 通过 MySQL 8.0.16+ `CHECK` 约束，同时在 `expected_entities_json` JSON 数组首元素写入类型哨兵 `"__EXP_TYPE__:PEDAGOGICAL_STRATEGY"`（其余期望实体紧随其后）；`ExperimentTaskService` 与 `ExperimentAssignmentMapper.findForUser`（同步查询 `t.expected_entities_json`）在读出时自动剥离哨兵并无损还原真实逻辑 `experimentType` 与干净的 `expectedEntities` 列表，历史纯实体数组数据 100% 向后兼容，并配套加载真实 `V14` `CHECK` 约束的 H2 MySQL 集成测试。
2. **学生端受控实验被试盲法隔离（Builder Decision）**：
   - `ExperimentTaskService.AssignedRunSpec` 扩展携带当前学生所属 `ExperimentGroup` 的 `conditionKey`（保留原 7 参构造器向后兼容）；
   - 管理员在 `/admin/experiments` 运行 `PEDAGOGICAL_STRATEGY` 时完整返回并排三臂结果；而学生（`!isAdmin`）在 `/experiment-run` 执行已分配的 `PEDAGOGICAL_STRATEGY` 任务且其 `conditionKey ∈ {STRATEGY_ALWAYS_DIRECT, STRATEGY_FIXED_PROBING, STRATEGY_EVIDENCE_ADAPTIVE}` 时，`AiExperimentController.run` 仅向该学生返回与其所属组 `conditionKey` 匹配的单臂结果（防止追问组学生同屏看到直接解释组的完整答案造成跨组污染；既有 `METHODS` / `QWEN_MATRIX` / `KG_LITERATURE` 保持原有返回结构零改动）。
3. **对接 `/evaluation` 与 `IE-STAT` 统计工作台**：
   - `ExperimentTaskService` 与 `ExperimentTaskAdminView.vue` 放开 `experimentType = "PEDAGOGICAL_STRATEGY"`（强制校验 `includeAblations == false`，支持配置三臂实验组与 `A→B` / `B→A` 顺序平衡）；
   - 学生完成任务并在 `/evaluation` 提交前后测、Paas 9 级努力度与 `ICL/ECL/GCL` 后，管理员可直接在 `EvaluationAdminView.vue` 的 **`IE-STAT` 统计面板**选定任意两臂（如 `STRATEGY_EVIDENCE_ADAPTIVE` vs `STRATEGY_FIXED_PROBING` 或 `STRATEGY_ALWAYS_DIRECT`），一键输出后测增益、外在负荷 `ECL`、关联负荷占比 $R_{\text{GCL}}$、Paas 相对教学效率 $E$ 以及 Mann-Whitney $U$ / Wilcoxon / Cliff's $\delta$ 实证检验报告。

---

## 第 5 章：分阶段实施里程碑与硬门禁清单

实施阶段将严格拆分为 **M1（后端三模块核心算法、三臂实验与全量单测）** 与 **M2（前端混合主动权 UI、实验/观测可视化、部署对齐、Playwright 双视口与核心文档收口）**：

### 里程碑 M1：后端核心实现与单测（不改 `frontend/` 与核心文档）
1. **提交 1（`learning-common`）**：
   - 新增 `PedagogicalModels.java`、`UnderstandingEvidenceAssessor.java` 及 `UnderstandingEvidenceAssessorTest.java`（验证主谓宾联系识别、孤立词不误判已理解、AI 历史零污染、方向反转/否定冲突拦截、防剧透 `targetMissingLink` 选取与单点事实豁免）。
2. **提交 2（`ai-service`）**：
   - 更新 `AnswerRequest.java`（可选 `pedagogicalOverride` + 全重载保留）、`AgentScopeProperties.java` & `application.yml`（`maxProbeTurns=2`、`autoZpdProbeEnabled=true`）；
   - 更新 `MetacognitiveScaffoldModels.java`、`AclSafeRedisScaffoldStateStore.java`（扩展会话单键 + `slp:as:scaf:feynman-gap:{userId}` 单键共享）、`AdaptiveMetacognitiveScaffoldPolicy.java`（7 级五档策略状态机 + 2 轮熔断 + 话题切换重置）、`FeynmanEvaluationService.java`（写回/清除近期遗漏边单键）、`TutorAgentOrchestrator.java`；
   - 更新 `AgentObservabilityModels.java` & `AgentObservabilityStore.java`（五档分布、自主补齐率、平均收敛轮次，兼容旧快照）；
   - 更新 `AiController.java`、`AnswerService.java`、`AnswerComparisonCoordinator.java`（新增物理隔离的 `POST /api/ai/compare/pedagogical-strategy` 三臂对照）；
   - 新增/扩展单测：`PedagogicalMovePolicyTest.java`、`PedagogicalStrategyComparisonTest.java`、`FeynmanToTutorGapBridgeTest.java`、`AgentObservabilityStoreTest.java`。
3. **提交 3（`learning-service` + `learning-gateway` 路由核验）**：
   - 更新 `FixedExperimentSuite.java` & `FixedExperimentSuiteController.java`（`2026.3` 6 案例多状态套件）、`AiComparisonClient.java`、`AiExperimentController.java`、`ExperimentMetrics.java`、`ExperimentExport.java`、`ExperimentTaskService.java`；
   - 新增/扩展单测：`PedagogicalExperimentMetricsTest.java`、`FixedExperimentSuiteTest.java`、`ExperimentTaskServiceTest.java`、`AiExperimentControllerTest.java`。

### 里程碑 M2：前端交互、实验/观测闭环、部署对齐与文档封口
1. **提交 1（`frontend/`）**：
   - 更新 `types.ts`、`tutorChat.ts`、`experimentComparisonCharts.ts`、`experimentExport.ts`；
   - 更新 `TutorAnswerCard.vue`、`TutorMessageList.vue`、`TutorAgentTracePanel.vue`、`TutorView.vue`（混合主动权微响应芯片、一键跳过追问转直讲、自主补齐徽章、直讲态「考考关键联系」）；
   - 更新 `ExperimentsView.vue`、`ExperimentResultGrid.vue`、`ExperimentComparisonCharts.vue`、`ExperimentTaskAdminView.vue`（`PEDAGOGICAL_STRATEGY` 三臂对照运行、禁用附加消融守卫、策略适配/轮次开销可视化）；
   - 更新 `AdminAgentObservabilityView.vue`（五档教学动作占比、平均收敛轮次与自主补齐率展示）；
   - 补齐对应 Vitest 单测（含 `compliance-guard.test.ts` 与 `design-system-contract.test.ts`）及 `authenticated-ui-smoke.mjs` 双视口（`1440×900` & `1280×800`）冒烟，目视核验截图后彻底删除 `frontend/.ui-visual-review`。
2. **提交 2（`deploy/`）**：
   - 对齐 `compose.server.yml`、`compose.intranet.yml`、`.env.server.example`、`.env.intranet.example` 中的 `AGENTSCOPE_SCAFFOLDING_MAX_PROBE_TURNS` 与 `AGENTSCOPE_SCAFFOLDING_AUTO_ZPD_PROBE_ENABLED`，验证双环境 `docker compose config --quiet` 均 `exit 0`。
3. **提交 3（`README.md` + `docs/` 核心文档收口与全量硬门禁）**：
   - 同步更新全仓核心文档，通过 JDK 21 四模块单测（`> 636`）、Bridge（`40/40`）、Vitest（`> 599`）、`scan-vue-classes`（`0 missing`）、`0 !important`、`npm run build`（`0 warning`）、Playwright 双视口（`>= 238`）、Flyway `24` 脚本与合规禁词 `0` 命中终检。
