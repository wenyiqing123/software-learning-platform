# 文献理论深化、开源最佳实践与全链路创新闭环架构设计

> **状态**：模式 A 架构设计待审阅（当前未修改任何业务源码，未切开发分支）  
> **基准基线**：`master` @ `8179013`（Flyway 严格锁定 **24** 个脚本 / `V24__multi_subject_space3_switch.sql`；实测基线：后端四模块 `615/615`、Python Bridge `40/40`、前端 Vitest `132` 文件 / `590` 项、Playwright 双视口 `238/238`、0 missing classes、0 `!important`、0 chunk warning）  
> **目标分支（审批后切出）**：`feat/literature-innovation-closure`  
> **技术栈**：JDK 21 + Spring Boot 4.1 + `io.agentscope:2.0.5` + Spring Cloud Gateway + Python FastAPI (`python-knowledge-bridge`) + NebulaGraph (`spaceId=3`, 严格保护 `spaceId=1/2` 只读) + MySQL 8 + Redis 6/7（单键 ACL 6 命令）+ Vue 3.5 / TypeScript  
> **兼容模型**：云端 `DeepSeek` 与可选本地 `Qwen/Qwen3.5-2B`（`16000` Token 预算）双模型兼容

---

## 第 1 章：本地《主要参考文献》深度盘点与理论台账

本次完整精读了 `D:\develop\PythonProject\pythonallwork\毕设\主要参考文献` 中的全部 **9 篇核心论文**（8 篇 PDF + 1 份中文译文 DOCX）及 2 份历史融合设计文档（`融合认知诊断与个性化推荐_毕设融合方案README.md`、`四篇顶刊文献全量融合_架构设计与执行计划.md`），并与基线 `8179013` 源码逐模块交叉核对，形成如下《参考文献理论台账》：

| 编号 | 论文标题与出处 | 核心理论模型与关键公式/机制 | 论文评测指标 | `8179013` 已有落地 | 诊断出的“理论—功能—实验”逻辑断层 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **L1** | 马杰, 孙望淳等. *基于相关性提示的知识图谱问答*. 《软件学报》, 2025, 36(9): 4056–4071 | “检索—相关性评估—问答”框架，通过相关性评分排序将噪声与相关知识区分，并将分数纳入 Prompt 抑制噪声 | 准确率、ROUGE、BLEU、消融实验（去排序/去评分/全去） | Python Bridge 语义打分 + `DIRECT`/`TRIPLES`/`RANKED` + 4 消融 + `GroundedRankedAnswer` | `GroundedEvidenceValidator` 仅运行在旧单轮对照 `RANKED` 链路；**日常 AgentScope 助教与实验指标体系缺乏对生成答案的声明级忠实度与噪声污染核验**。 |
| **L2** | 刘娟, 胡雪莲等. *数字化学习中认知负荷智能化评估研究进展*. 《武汉大学学报（理学版）》, 2025, 71(4): 427–441 | 认知负荷三元结构（ICL/ECL/GCL）、Paas 心理努力量表、**主观+行为多通道评估**、**“认知负荷评估 → 动态调节教学策略 → 个性化干预”闭环**与 Yerkes-Dodson 适度负荷区间 | Paas 心理努力、三元负荷分量、任务绩效与时间、**教学效率** | `/evaluation` 已落地 Paas 9 级 + 可选 1–7 分 `ICL/ECL/GCL` 与分组描述统计 | ① **评估与教学彻底割裂**：学生提交的高 ECL / 高心理努力结果只停留在静态汇总表，**从未反向反馈到 AI 助教的降载讲解与支架策略**；② 管理端缺少**相对教学效率 $E$** 与组间统计检验。 |
| **L3** | 刘超. *融合大语言模型与知识图谱的认知诊断与个性化学习推荐*. 《信息记录材料》, 2026, 27(18): 81–84 | 多源认知状态 $\theta_{u,v}$、优先级 $\text{score}(v)=0.3\widehat{\text{outdeg}}(v)+0.5(1-\theta_{u,v})+0.2\text{pre}(v)$、拓扑+BFS 最简路径、6 类学情画像与“诊断—推荐—学习—再诊断”闭环 | AUC/ACC/RMSE、学习增益 $\Delta\theta$、满意度 | V20 `CognitiveStateCalculator`、`LearnerProfileClassifier`、`KnowledgePathPlanner`、再诊断周期 | **6 类学情画像与薄弱错因仅停留在 `/recommendations` 静态展示**，未实时联动到 `/tutor` 多智能体教学对话的支架强度与讲解粒度。 |
| **L4** | Zhang B, Soh H. *Extract, Define, Canonicalize (EDC)*. EMNLP 2024: 9820–9836 | 三阶段开放抽取—语义定义—事后规范化 + 迭代优化（`EDC+R`）；附录 E 重点指出**有向关系头尾方向反转错误**需靠语义定义与校验拦截 | Partial/Exact F1、人工评估、方向纠错 | 离线 `edc/` 与在线 `Iter2TripleExtractionService`、`OnlineBekoAndRulesSupport`（建课期） | 方向反转守卫仅用于管理端 PPT 建课入图期；**问答生成期未检测 LLM 输出是否把有向关系（如 `前置于`/`包含`/`依赖`）主宾颠倒**。 |
| **L5** | 吴信东, 黄满宗, 卜晨阳. *BEKO：大语言模型与知识图谱的双向增强*. 《计算机学报》, 2025, 48(7): 1572–1588 | 增强知识图谱 EKG（实体↔原文双层链接）、`EF-IDF` 枢纽降权、单路径推理→多路径融合、§4.4 `Verify(s, r, o, t_i)` 证据一致性核验 | F1、连通率 CR、轮次噪声演化 | `ProvenanceIndex` 旁路原文、`EF-IDF` 44 枢纽降权、建课逐字重定位 | 仅实现了建课与检索端，**回答生成端缺少类似 §4.4 `Verify` 的声明—三元组—原文限定词（`qualifiers`）一致性核验闭环**。 |
| **L6** | Huang W, Zhou G, Pan J Z, et al. *Prompting large language models with knowledge graphs for QA involving long-tail facts*. Knowledge-Based Systems, 2025, 324: 113648 | `(实体, 关系)` 对齐、关系配额、**KG Triples + Verbatim Passages 双源融合降幻觉**（论文实测矛盾率 `C = 0.092`） | `KM`、`eKM`、`rKM` 及 **NLI 蕴含度 $E$、矛盾度 $C$、净忠实度 $E-C$** | 关系簇配额、`KnowledgePromptLinearizer` 双源融合、`KM/eKM/rKM`、`KG_LITERATURE` 4 臂 | **核心断层**：论文最关键的无参考幻觉度量——**蕴含度 $E$、矛盾度 $C$ 与净忠实度 $E-C$**——在 `ExperimentMetrics` 与实时助教中均为空白。 |
| **L7** | Rong H, Sun S, Ma T, et al. *KGCDP-T: Interpreting knowledge graphs into text by content ordering and dynamic planning with three-level reconstruction*. Knowledge-Based Systems, 2024, 284: 111297 | Pipe 1 `Content Ordering`（主题分组 + 排序）+ Pipe 2 `Dynamic Planning` + **Three-Level Reconstruction**（核验生成文本对三元组组、排序三元组与实体边界的重建完整性） | BLEU、ROUGE-L、METEOR、**Triple Coverage（覆盖度）**、逻辑连贯性 | `TripleContentOrderingPlanner`（主题分组 + 五槽位排序）+ `entityOrderScore` | 仅落地了输入前排序；**生成后缺少对“规划三元组是否被实际完整重建（Triple Coverage）以及是否引入未支撑事实”的闭环校验**。 |
| **L8** | Chang S C, Dao N D. *An intelligent recommender system based on K-nearest neighbors to foster self-regulated learning and reduce cognitive load in online higher education*. Computers & Education, 2026, 240: 105470 | Zimmerman SRL 三阶段（Forethought → Performance → Self-reflection）、引导式自主权（红/黄/绿）、防盲刷路由、认知负荷与学业成就联合分析 | 学业成就、SRL 量表、认知负荷、学习行为转移 | 红/黄/绿自主权分层、一键采纳进计划、章节掌握度条与先修裁剪提示 | 推荐页自主权分层与助教对话未打通；**缺乏与学习评估联合的相对教学效率 $E$ 及组间效应量/非参数检验闭环**。 |
| **L9** | Liu J, Zhang Y, et al. *Adaptive vs. planned metacognitive scaffolding for computational thinking*. Computers & Education, 2026, 241: 105473 | **Conbot（知识级）+ Xiaotongbao（元认知级）双协同**、课中 `AMS`（`Planning → Monitoring → Adjusting → Fading`）+ 课后 `PMS` 微反思、防自动化偏见、**元认知调节行为编码与转移网络分析（ENA）**、三元负荷 `ICL/ECL/GCL` 代理 | 任务表现（Product）、技能过程（Process / 行为转移网络）、元认知调节与 `ICL/ECL/GCL`（Mechanism） | `AdaptiveMetacognitiveScaffoldPolicy`（纯正则会话状态机）、L3 门禁、PMS 微反思卡、6 项原始计数 | ① `AdaptiveMetacognitiveScaffoldPolicy` **对学习者画像、掌握度 $\theta_{u,v}$、错因和高负荷状态完全盲区**（仅看单句正则），无法防止高水平学生的“专业逆转效应”或针对薄弱生主动降载；② 观测台只有孤立计数，缺少**元认知状态转移矩阵与卡壳恢复率**。 |

---

## 第 2 章：GitHub 高相关权威开源项目定向调研与模式提炼

围绕上述诊断出的三大核心断层，定向检索并核验了以下 **6 个高星/顶会官方且协议合规（Apache-2.0 / MIT / CC0-1.0）** 的开源项目（排除了许可证不明确的仓库如 `icalk-nlp/EduChat`，仅在学术脉络中提及而不借鉴其代码；`hwy9855/LTGen` 当前无公开高牵引仓库索引，故不作为代码模式依赖）：

| 开源项目（GitHub） | Star / 协议 | 核心算法与架构亮点 | 如何剥离重型依赖并原生适配至本项目（Java 21 + AgentScope + Vue 3） |
| :--- | :--- | :--- | :--- |
| **[vibrantlabsai/ragas](https://github.com/vibrantlabsai/ragas)**（原 `explodinggradients/ragas`） | ~16.7k Stars / **Apache-2.0** | 提出无参考 **Faithfulness** 评测范式：将模型回答拆解为原子声明（Claim Decomposition），逐条验证每条声明能否被检索上下文支撑，计算 `supportedClaims / totalClaims`，将忠实度与相关性彻底解耦。 | 剥离其 Python + LLM-as-a-Judge 昂贵多轮调用开销，在 `learning-common` 以纯 JDK 21 实现 `< 5ms` 确定性中文声明分句与符号证据对齐内核，同时赋能实时 `/tutor` 与离线 `/api/experiments`。 |
| **[confident-ai/deepeval](https://github.com/confident-ai/deepeval)** | ~20.4k Stars / **Apache-2.0** | 声明级核验输出结构化 **Verdict（`SUPPORTED / PARTIAL / CONTRADICTED / UNSUPPORTED`）+ 可读 Reason**，将忠实度指标纳入自动化回归测试与可观测追踪。 | 借鉴其结构化 `ClaimVerdict(status + issueFlags + reason)` 审计契约，在 `AnswerResponse`、SSE 事件 `faithfulness_audited` 与 `AgentObservabilityStore` 中输出逐句可解释核验原因，并在前端以非侵入式徽章与抽屉呈现。 |
| **[OpenSPG/KAG](https://github.com/OpenSPG/KAG)** | ~9.2k Stars / **Apache-2.0** | 提出图谱结构与原文文本块的**互索引表征（Mutual Indexing）**以及融合符号逻辑约束的 **Verifier**，强调通过有向关系语义、条件约束与数值边界交叉校验抑制幻觉。 | 剥离重型 SPG 引擎，直接复用本项目已有的 `PythonTriple` + `provenance.evidenceQuote` + `provenance.qualifiers` 双源互索引结构，在 Java 层实现方向反转、极性冲突、限定词缺失与数值越界四类符号 Verifier。 |
| **[langchain-ai/langgraph](https://github.com/langchain-ai/langgraph)** | ~46.5k Stars / **MIT** | Self-RAG 与 Corrective RAG（CRAG）生产级状态机编排：在生成节点后挂接可控的反思/核验边，低忠实度时触发有界自我修复或显式风险提示，避免无限循环。 | 直接复用本项目既有 `AgentLoopStateMachine`（AgentScope 2.0.5）在终态收敛前挂接只读核验阶段；流式输出保持零闪烁（通过 `faithfulness_audited` 事件 + 前端“按图谱证据修订重答”一键重跑），同步/缓冲模式支持有界单次修补。 |
| **[stanford-futuredata/ARES](https://github.com/stanford-futuredata/ARES)** | ~740+ Stars / **Apache-2.0** | 强调评估系统不能只停留在点估计均值，必须输出**统计严谨的显著性检验与置信度/效应量证据**，并在样本不足时诚实告警。 | 剥离其微调 DeBERTa 裁判依赖，在 `learning-service` 以纯 JDK 21 数学实现 Mann-Whitney $U$（含并列秩修正）、配对 Wilcoxon、Cliff's $\delta$、Hedges' $g$、Paas 教学效率 $E$ 与顺序平衡审计。 |
| **[GeminiLight/gen-mentor](https://github.com/GeminiLight/gen-mentor)**（WWW 2025 Oral）& **[ArnaudGuiovanna/tutor-mcp](https://github.com/ArnaudGuiovanna/tutor-mcp)** | ~138 Stars (**CC0-1.0**) / ~120 Stars (**MIT**) | `gen-mentor` 构建动态多维学习者画像（认知状态 + 行为模式 + 错误偏好）持续驱动助教策略；`tutor-mcp` 以认知科学先修与负荷原则动态校准脚手架坡度。 | 剥离 Next.js / 独立 LLM 画像模拟器，直接打通本项目已落地的 V20 认知诊断画像 + PAIRS-SRL 自主权 + 错题错因 + 近期认知负荷自评，以 `400ms` 超时 + Redis 单键缓存驱动 `AdaptiveMetacognitiveScaffoldPolicy`。 |

---

## 第 3 章：《参考文献与 GitHub 项目溯源映射表》

综合文献台账与开源模式提炼，本设计提炼出 **3 项高辨识度、零重叠、全链路互锁的原生创新点**，彻底打通“**知识图谱 → 智能体推理/核验/辅导 → 学习者多源状态反馈 → 管理端观测与科研对照实验统计检验**”四大环节：

| 创新编号与名称 | 文献 & GitHub 来源 | 核心理论 / 算法机制 | 当前系统逻辑断层 | 原生工程落地方案 | 可量化验证指标 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **创新一（`KG-FVA`）**<br>细粒度声明级知识图谱忠实度核验、矛盾检测与无参考评测闭环 | Huang et al. (KBS 2025) `E, C, E-C`；BEKO (2025) §4.4 `Verify`；KGCDP-T (2024) 覆盖重建；EDC (2024) 方向反转；马杰等 (2025)；`ragas` / `deepeval` / `OpenSPG/KAG` / `langgraph` | 中文原子声明拆解 + 符号证据支持度 $E_{\text{sym}}$ + 四类矛盾检测（方向反转、否定极性反转、BEKO 限定词遗漏、数值/复杂度越界）$C_{\text{contra}}$ + 净忠实度 $E_{\text{sym}}-C_{\text{contra}}$ + 三元组重建覆盖率 $Cov_{\text{triple}}$ | ① 实时 `/tutor` 仅校验 `[k]` 编号越界，零事实核验；<br>② 实验模块仅算依赖参考答案的 `ROUGE/BLEU/KM`，缺失无参考忠实度与矛盾度指标。 | `learning-common` 新建纯 JDK 21 `KnowledgeFaithfulnessAuditor`；`ai-service` 实时推送 `faithfulness_audited` SSE + 观测台统计 + 非破坏性预警与“按图谱证据修订”一键重跑；`learning-service` `ExperimentMetrics` 与 `ExperimentExport` 全量接入无参考忠实度指标；前端展示忠实度徽章、声明级抽屉与实验 4 臂对比图。 | 实时助教与实验对比均可量化输出：$E_{\text{sym}}$、$C_{\text{contra}}$、$E_{\text{sym}}-C_{\text{contra}}$、$Cov_{\text{triple}}$、$Q_{\text{pres}}$ 与矛盾告警拦截率；单次核验延迟 `< 5ms`。 |
| **创新二（`LAS-SRL`）**<br>学情感知双通道自适应元认知支架与行为跃迁网络分析 | Liu et al. (C&E 2026) AMS/PMS + ENA 行为转移；Chang & Dao (C&E 2026) PAIRS-SRL；刘超 (2026) 6 类学情画像；刘娟等 (2025) 负荷干预闭环；`gen-mentor` / `tutor-mcp` | 将学习者画像、红/黄/绿自主权、概念掌握度 $\theta_{u,v}$、高频错因与近期高外在负荷预警耦合进 `AMS`（`P→M→A→F`）；实现薄弱生降载分段、错因辨析、绿区防专业逆转快速消退；记录有向状态转移矩阵与卡壳恢复率 | ① `AdaptiveMetacognitiveScaffoldPolicy` 仅看单句正则，与 V20 诊断/自主权/错题/认知负荷彻底割裂；<br>② 观测台无行为跃迁矩阵，无法量化学生从卡壳（Adjusting）到恢复/消退的元认知演化。 | `learning-service` 新增 `GET /api/diagnosis/learner-scaffold-signal`（Redis 单键 `slp:diag:scaffold:{userId}` 缓存）；`ai-service` 升级 `AdaptiveMetacognitiveScaffoldPolicy`（`400ms` 超时安全降级）并扩展 `AgentObservabilityStore` 元认知跃迁矩阵；前端展示支架学情依据胶囊与观测台状态跃迁热力矩阵。 | 支架触发精准度、薄弱生降载激活率、绿区快速消退率（防专业逆转）、卡壳恢复率（`A→M/F` 转移占比）与跨服务降级零阻断率（100%）。 |
| **创新三（`IE-STAT`）**<br>认知负荷相对教学效率（Paas $E$）与顺序平衡非参数统计检验工作台 | Paas (1992/1993) 相对教学效率 $E$；刘娟等 (2025) 三元认知负荷；Chang & Dao (2026)；Liu et al. (2026)；开题报告 §4 统计承诺；`stanford-futuredata/ARES` | 相对教学效率 $E=\frac{Z_P - Z_M}{\sqrt{2}}$、有效关联负荷占比 $R_{\text{GCL}}=\frac{\text{GCL}}{\text{ICL}+\text{ECL}+\text{GCL}}$、`A→B` vs `B→A` 顺序平衡核查、Mann-Whitney $U$（含并列秩修正）双尾 $p$、配对 Wilcoxon、无分布效应量 Cliff's $\delta$ 与 Hedges' $g$ | `EvaluationStatistics` 仅算单组均值/中位数/SD/IQR，缺少教学效率、顺序平衡校验与两条件非参数检验，实验闭环与论文第 5 章实证分析脱节。 | `learning-service` 扩展 `EvaluationStatistics` + 新增纯 JDK 21 `EvaluationInferenceEngine` + `GET /api/admin/evaluations/compare` + 匿名 CSV 扩列；前端 `EvaluationAdminView` 新增 Paas 教学效率 $E$ 象限对比、顺序平衡审计条与双条件交互式非参数统计检验面板（不破坏原 12 列表格 `1280×800` 零溢出）。 | 统计公式经标准测试集（含并列秩/小样本/配对样本）高精度验证（误差 `< 1e-4`）；样本不足自动诚实标注 `INSUFFICIENT_SAMPLE`；CSV 零隐私泄露。 |

---

## 第 4 章：全链路逻辑闭合架构图

```mermaid
flowchart TB
    subgraph KG["1. 知识图谱与双源证据层 (NebulaGraph Space 3 + Sidecar)"]
        TRIPLES["Python Knowledge Bridge (三元组 + EF-IDF + 逐字 evidenceQuote + qualifiers)"]
        LINEAR["KnowledgeRetrievalEnhancer + TripleContentOrderingPlanner + Linearizer"]
        TRIPLES --> LINEAR
    end

    subgraph AGENT["2. AgentScope 2.0.5 多智能体推理与双通道辅导层 (ai-service)"]
        SIGNAL["学情与负荷信号缓存 (slp:diag:scaffold:userId / 画像 / 自主权 / θ / 错因 / 高负荷预警)"]
        SCAFFOLD["创新二 LAS-SRL：学情感知双通道 AMS/PMS 支架 (薄弱降载 / 错因辨析 / 绿区快退 / 转移追踪)"]
        ORCH["TutorAgentOrchestrator (意图路由 / Plan / 运行时治理 / 双端工作区)"]
        AUDIT["创新一 KG-FVA (共享 learning-common)：声明级忠实度 E_sym / 矛盾 C_contra / 限定词保留 Q_pres / 覆盖率 Cov_triple"]
        LINEAR --> ORCH
        SIGNAL -->|"400ms 非阻塞读取 / 超时降级"| SCAFFOLD
        SCAFFOLD -->|"动态约束注入"| ORCH
        ORCH -->|"生成答复 + 允许三元组"| AUDIT
        AUDIT -->|"SSE faithfulness_audited + 一键按证据重修"| STUDENT_UI["学生端 /tutor (忠实度徽章 + 学情支架依据 + PMS 微反思)"]
    end

    subgraph FEEDBACK["3. 学习者多源状态回流层 (learning-service)"]
        DIAG["V20 多源认知诊断 + 错题本 + 费曼沉淀"]
        EVAL["/evaluation 实验评估 (Paas 9点 + ICL/ECL/GCL + 前/后/延后测)"]
        STUDENT_UI -->|"PMS 微反思 / 答题 / 评估"| DIAG
        STUDENT_UI -->|"任务完成自评"| EVAL
        DIAG -->|"失效并刷新单键缓存"| SIGNAL
        EVAL -->|"高负荷阈值回流信号"| SIGNAL
    end

    subgraph EXP_OBS["4. 管理端观测台与科研对照实验层"]
        OBS["AdminAgentObservabilityView (忠实度均值与矛盾分布 + 元认知状态跃迁热力矩阵 P->M->A->F)"]
        EXP["ExperimentsView (METHODS / QWEN / KG_LITERATURE 复用 KG-FVA 无参考忠实度与覆盖对比)"]
        STAT["创新三 IE-STAT (EvaluationAdminView：Paas 教学效率 E 四象限 + 顺序平衡核查 + Mann-Whitney U / Wilcoxon / Cliff's δ)"]
        AUDIT -->|"脱敏统计"| OBS
        SCAFFOLD -->|"状态跃迁边"| OBS
        AUDIT -.->|"共享 learning-common 内核"| EXP
        EVAL --> STAT
    end
```

---

## 第 5 章：详细技术方案与工程约束

### 5.1 创新一（`KG-FVA`）：声明级知识图谱忠实度核验与无参考评测闭环

#### 5.1.1 共享核验内核（`backend/learning-common/.../faithfulness/`）
新增纯 JDK 21 零外部依赖包 `edu.wfust.learning.common.faithfulness`：
- `FaithfulnessModels.java`：
  - `EvidenceTripleInput(int index, String subject, String predicate, String object, String evidenceQuote, List<QualifierInput> qualifiers)`
  - `QualifierInput(String kind, String text)`
  - `ClaimVerdict(int claimIndex, String claimText, String status, List<Integer> citedIndices, Integer matchedTripleIndex, List<String> issueFlags, String reason)`（`status ∈ {SUPPORTED, PARTIAL, UNSUPPORTED, CONTRADICTED}`；`issueFlags ∈ {DIRECTION_INVERSION, NEGATION_CONFLICT, QUALIFIER_OMITTED, UNSUPPORTED_NUMBER, CITATION_MISMATCH}`）
  - `FaithfulnessAuditReport(String riskLevel, double symbolicEntailment, double contradictionRate, double netFidelity, double tripleCoverage, Double qualifierPreservation, int totalClaims, int supportedClaims, int partialClaims, int unsupportedClaims, int contradictedClaims, List<String> warningSummaries, List<ClaimVerdict> claimVerdicts)`
- `KnowledgeFaithfulnessAuditor.java`：
  1. **预处理与声明分句**：先剔除围栏代码块、Mermaid 图代码与 Markdown 标题符号，按中文句末标点（`。！？；` 与列表换行）切分；过滤长度 `< 8` 字符的寒暄/过渡句、纯问句（以 `？/?` 结尾且处于引导提问态）以及明确诚实声明“图谱未收录/暂无证据”的保守句（防止把诚实拒答误判为幻觉）。最多审计前 `24` 条核心声明，保障时间复杂度严格有界（`< 5ms`）。
  2. **原子声明对齐与支撑判定**：
     - 若声明包含行内引文 `[k]`（`1 <= k <= triples.size()`），优先校验其所指第 `k` 条三元组（含其 `evidenceQuote`）；同时在全部三元组中寻找最高实体+二字组重叠匹配项；
     - 匹配得分：主体命中（+0.40）+ 客体有效词元覆盖率（+0.40）+ 谓词语义簇或原文二字组重合（+0.20）；若引用 `[k]` 与声明重叠 `< 0.20` 而另一条三元组重叠 `>= 0.55`，标记 `CITATION_MISMATCH`；
     - 得分 `>= 0.65` 判为 `SUPPORTED`，`[0.35, 0.65)` 判为 `PARTIAL`，`< 0.35` 判为 `UNSUPPORTED`。
  3. **四类确定性矛盾与严谨性检测**：
     - **有向关系反转（`DIRECTION_INVERSION`）**：对非对称关系簇（`前置于`/`先修于`/`依赖`/`属于`/`包含`/`继承`/`派生`），提取声明中主体与客体首次出现位置及连接动词方向；若三元组为 `A 前置于 B` 而声明表述为 `B 前置于 A` / `A 依赖于 B`（反向），判定 `CONTRADICTED` + `DIRECTION_INVERSION`。
     - **否定极性冲突（`NEGATION_CONFLICT`）**：比较声明与对应三元组/原文在关键命题窗口内的否定标记集合（`不/非/无/未/禁止/不能/不可/并非/无需`）奇偶极性；当主体与客体均命中但极性相反（排除双重否定“并非不能/不得不”），判定 `CONTRADICTED` + `NEGATION_CONFLICT`。
     - **BEKO 限定词遗漏（`QUALIFIER_OMITTED`）**：当命中的三元组附带 `qualifiers`（`condition/scope/negation/time`），检查声明及紧邻上下文是否包含限定词核心实词（有效二字组命中 `>= 1`）；若完全遗漏，标记 `QUALIFIER_OMITTED`（计入 `qualifierPreservation` 分母扣减；若为 `negation` 类限定词遗漏直接升级为 `CONTRADICTED`）。
     - **数值与复杂度越界（`UNSUPPORTED_NUMBER`）**：提取声明中的显式量化断言（时间/空间复杂度 `O(...)`、端口号、阈值百分比、明确数量词），排除 Markdown 序号（`1.`/`[1]`）与常见年份/版本，若均未出现在所有三元组、`evidenceQuote` 或学生原问题中，标记 `UNSUPPORTED_NUMBER`。
  4. **汇总指标计算**（全部保留 4 位小数）：
     - $E_{\text{sym}} = \frac{|C_{\text{sup}}| + 0.5 |C_{\text{part}}|}{|C_{\text{total}}|}$
     - $C_{\text{contra}} = \frac{|C_{\text{contra\_claims}}|}{|C_{\text{total}}|}$
     - $\text{netFidelity} = \text{clamp}(E_{\text{sym}} - C_{\text{contra}}, -1.0, 1.0)$
     - $Cov_{\text{triple}} = \frac{\text{被回答覆盖的核心三元组数}}{\min(8, |T|)}$（参照 KGCDP-T 三元组覆盖度，聚焦 Top-8 规划核心三元组防长列表稀释）
     - $Q_{\text{pres}} = \frac{\text{已保留限定词的受检三元组数}}{\text{含限定词的命中三元组数}}$（分母为 0 时返回 `null`）
     - 风险分级：`contradictedClaims > 0` → `CONTRADICTION_ALERT`；否则若 `symbolicEntailment >= 0.65 && (qualifierPreservation == null || qualifierPreservation >= 0.75)` → `VERIFIED`；否则 → `CAUTION`。

#### 5.1.2 `ai-service` 集成与流式/非流式边界
- **配置属性**（`AgentScopeProperties.Faithfulness`）：
  - `agentscope.faithfulness.enabled=true`
  - `agentscope.faithfulness.auto-repair-sync-enabled=false`（默认仅审计标注、零额外模型延迟；开启后仅对非流式同步调用在检测到 `CONTRADICTION_ALERT` 且剩余时间预算 `> 4s` 时执行最多 1 次有界纠偏，流式路径严禁回撤已推 Delta，改由前端展示预警与一键“按图谱证据修订重答”按钮）。
- **豁免条件**：
  - `hasEvidence == false || allowedTriples.isEmpty()`（保持 V19 零证据转交教师逻辑不变）；
  - 纯苏格拉底反问模式且无陈述句（`totalClaims == 0` 时返回 `null` 不误报）；
  - `DOC_AUTHORING` / `LOCAL_FILE_INSPECT` / `STUDY_ACTION_HITL` 不触发阻塞或重试，仅做轻量信息审计。
- **SSE 与 DTO 扩展（向后兼容）**：
  - `AnswerResponse` 新增可选末尾字段 `@JsonInclude(NON_NULL) FaithfulnessAuditView faithfulnessAudit`（保留全部历史构造重载）；
  - `/api/ai/ask/stream` 在 `done` 之前推送 `faithfulness_audited` 事件（仅含脱敏汇总与前 6 条告警/支撑声明摘要，绝不含任何后台约束模板或答案字段）；
  - `AgentObservabilityModels` 新增 `FaithfulnessMetrics(long auditedRuns, long verifiedRuns, long cautionRuns, long contradictionAlertRuns, double avgSymbolicEntailment, double avgContradictionRate, double avgNetFidelity, double avgTripleCoverage, long directionInversionCount, long negationConflictCount, long qualifierOmittedCount, long unsupportedNumberCount)`，存入既有单键 `slp:as:obs:overview`（带 `@JsonIgnoreProperties(ignoreUnknown = true)` 兼容旧快照）。

#### 5.1.3 `learning-service` 实验无参考忠实度闭环
- `ExperimentMetrics.Scores` 扩展 6 个可选字段（保留旧 5 参/9 参构造器向后兼容）：
  - `Double symbolicEntailment`、`Double contradictionRate`、`Double netFidelity`、`Double tripleCoverage`、`Double qualifierPreservation`、`String faithfulnessRiskLevel`；
- `ExperimentMetrics.evaluate(answer, reference, entities, triples)` 新增重载，调用共享 `KnowledgeFaithfulnessAuditor`；`AiExperimentController.run(...)` 直接从每条 `result.get("triples")` 抽取三元组与 `provenance` 传入（`DIRECT` 模式 `triples` 为空，忠实度字段诚实返回 `null`，绝不伪造 0 或 1）；
- `ExperimentExport.HEADERS` 末尾追加 `symbolicEntailment,contradictionRate,netFidelity,tripleCoverage,qualifierPreservation,faithfulnessRiskLevel`，保持导出零提示词正文红线。

---

### 5.2 创新二（`LAS-SRL`）：学情感知双通道自适应元认知支架与行为跃迁分析

#### 5.2.1 `learning-service` 学情支架信号接口（零 Flyway 迁移）
- **新增接口**：`GET /api/diagnosis/learner-scaffold-signal`（挂在既有 `@PreAuthorize("hasRole('STUDENT')")` 的 `CognitiveDiagnosisController` 下，严格绑定 `authentication.getName()` 当前学生，跨账号绝无入口；支持可选查询参数 `focusEntity`、`courseId`）。
- **数据来源（100% 复用 V24 既有表）**：
  1. `CognitiveDiagnosisService.computeCourseStates` → 取得 `profileType`（6+1 学情画像）、目标焦点概念匹配度 $\theta_{u,v}$、先修是否解锁、`autonomyLevel`（复用 `RecommendationService` 同口径红/黄/绿判定规则）；
  2. `WrongQuestionAnalysisMapper` / `WrongQuestionMapper` → 提取当前学生最近未掌握错题的高频错因类型名称 Top-2（仅取诊断标签名，**绝不读取任何题目 `answer_json` 或标准解析**）；
  3. `EvaluationMapper.listOwned(userId)` → 读取当前学生最近 1 条已完成评估的 `psychologicalEffort` 与解析后的 `CognitiveLoad3D.ecl()`，判定客观阈值 `recentHighLoadAlert = (effort >= 7) || (ecl != null && ecl >= 5)`（标注来源为 `SELF_REPORTED_RECENT`，严禁出现任何“生理/AI预测”措辞）。
- **ACL 安全 Redis 单键缓存**：
  - 键：`slp:diag:scaffold:{userId}`（`SET EX 300` / `GET` / `DEL`，严格单键白名单，无 Redis 时直算不报错）；
  - 在 `recordFeynman`、答题事件消费（`KnowledgeMasteryConsumer`）、`EvaluationService.complete` 成功后单键 `DEL slp:diag:scaffold:{userId}` 失效。
- **响应 DTO `LearnerScaffoldSignal`**：
  ```json
  {
    "profileType": "FOUNDATION_WEAK",
    "profileLabel": "基础知识薄弱型",
    "autonomyLevel": "RED",
    "focusConceptName": "黑盒测试",
    "focusConceptMastery": 0.42,
    "prerequisiteBlocked": true,
    "recentMisconceptionTags": ["边界值与等价类混淆"],
    "recentHighLoadAlert": true,
    "recommendedHintIntensity": "HIGH_SUPPORT",
    "signalBasis": "基于个人规则掌握度(42%)、先修未稳固与近期较高主观负荷自评"
  }
  ```

#### 5.2.2 `ai-service` 双通道耦合与元认知状态跃迁矩阵
- `LearningContextClient` 新增 `fetchLearnerScaffoldSignal(StudentRequestContext ctx, String focusEntity)`：使用独立短超时（默认 `400ms`，可配置 `agentscope.scaffolding.signal-timeout=400ms`），失败/超时/未登录均静默返回 `null` 回退既有纯对话策略，**零阻断主问答**。
- `AdaptiveMetacognitiveScaffoldPolicy` 扩展重载 `evaluate(..., LearnerScaffoldSignal signal)`（保留原 7 参签名兼容全部现有单测）：
  - **规则 1（薄弱生 / 高主观负荷分段降载）**：若 `signal != null` 且（`recentHighLoadAlert` 或 `FOUNDATION_WEAK` + `RED` 或 `prerequisiteBlocked`），在非豁免概念问答中即使未手动开启苏格拉底也激活 `cognitiveLoadAdaptation = "LOAD_REDUCED_CHUNKED"`：向尾部约束追加“单段不超过 3 个核心要点、先用 1 句生活/工程直觉铺垫前置概念再展开、避免一次性堆砌过多术语”；
  - **规则 2（高频错因定向辨析）**：若 `recentMisconceptionTags` 非空且与当前提问主题有词元交集，在 `MONITORING`/`ADJUSTING` 尾部约束中补充“重点辨析历史易混点（如：`边界值与等价类混淆`），引导对比而非直报题库答案”；
  - **规则 3（绿区高掌握防专业逆转快速消退）**：若 `autonomyLevel == GREEN && focusConceptMastery >= 0.80` 且非直接贴整道客观题索要答案（`!automationBias`），且非用户手动强开苏格拉底，直接标记 `expertiseReversalFaded = true` 跳至 `FADED` 给出精炼高阶综合总结，避免冗余初级支架干扰高水平学习者；
  - **规则 4（严格豁免写改/工具意图）**：`DOC_AUTHORING`、`LOCAL_FILE_INSPECT`、`STUDY_ACTION_HITL`、`hasExecutionPlan`、`hasLocalFiles` 保持 100% 豁免。
- **元认知行为跃迁追踪（轻量确定性状态转移矩阵）**：
  - `ScaffoldDecision` 新增 `previousStage`、`adaptationMode`（`NONE | LOAD_REDUCED_CHUNKED | MISCONCEPTION_TARGETED | EXPERTISE_FAST_FADE`）与 `learnerSignalBasis`；
  - `AgentObservabilityModels.ScaffoldingMetrics` 扩展（保留旧 6 参构造重载，兼容旧快照）：
    - `Map<String, Long> stageTransitions`（如 `"NONE->PLANNING"`, `"PLANNING->MONITORING"`, `"MONITORING->ADJUSTING"`, `"ADJUSTING->MONITORING"`, `"ADJUSTING->FADED"`, `"MONITORING->FADED"`, `"PLANNING->FADED"`）；
    - `long loadReducedTurns`、`long misconceptionTargetedTurns`、`long expertiseFastFadeTurns`、`double stallRecoveryRate`（`(A->M + A->F) / max(1, adjustingTurns)`）。

---

### 5.3 创新三（`IE-STAT`）：Paas 相对教学效率 $E$ 与非参数统计检验引擎

#### 5.3.1 数学模型与纯 JDK 21 实现（`backend/learning-service/.../evaluation/`）
- **扩展 `EvaluationStatistics.java`**（保留旧 `Row` 与 `Summary` 构造器向后兼容）：
  1. **Paas & Van Merriënboer (1993) 相对教学效率 $E$**：
     - 在当前查询范围的全体已完成有效行（同时具有 `postScore` 与 `psychologicalEffort`）上计算合并均值 $\bar{P}, \bar{M}$ 与样本标准差 $s_P, s_M$（无偏分母 $N-1$）；
     - 若 $N < 2$ 或 $s_P == 0$ 或 $s_M == 0$，则每行 $Z_P, Z_M, E$ 诚实返回 `null`；
     - 否则对每行 $i$ 计算：
       $$Z_{P,i} = \frac{P_i - \bar{P}}{s_P}, \quad Z_{M,i} = \frac{M_i - \bar{M}}{s_M}, \quad E_i = \frac{Z_{P,i} - Z_{M,i}}{\sqrt{2}}$$
     - 按条件汇总 `meanInstructionalEfficiency`、`medianInstructionalEfficiency`、`meanZPerformance`、`meanZEffort`；
  2. **三维有效负荷结构比（Germane Load Ratio）**：
     - 对每条包含完整 `ICL/ECL/GCL`（均为 `1..7`）的记录计算 $R_{\text{GCL}} = \frac{\text{GCL}}{\text{ICL} + \text{ECL} + \text{GCL}}$，汇总 `meanGermaneLoadRatio`；
  3. **顺序平衡审计（Counterbalancing Check）**：
     - 按条件统计 `orderABCount`（`A→B`）、`orderBACount`（`B→A`）与 `orderBalanceStatus`（`BALANCED` / `IMBALANCED` / `UNASSIGNED`；当两者均 `>= 1` 且比例差 `<= 0.25` 为 `BALANCED`）。
- **新增 `EvaluationInferenceEngine.java`**（纯数学、零依赖）：
  - **接口**：`GET /api/admin/evaluations/compare?conditionA=...&conditionB=...`（挂在 `@PreAuthorize("hasRole('ADMIN')")` 的 `EvaluationAdminController` 下）；
  - **对 7 个核心观测维度逐一输出比较卡片**：`postScore`（后测成绩）、`gain`（前后测增益）、`psychologicalEffort`（Paas 心理努力）、`instructionalEfficiency`（相对教学效率 $E$）、`eclScore`（外在认知负荷）、`gclScore`（关联认知负荷）、`elapsedSeconds`（任务用时）；
  - **核心统计检验算法**：
    - **小样本诚实门控**：若 $n_A < 3$ 或 $n_B < 3$，直接标注 `status = "INSUFFICIENT_SAMPLE"`（不强算伪 $p$ 值），仅输出样本量、均值与中位数差；
    - **Mann-Whitney $U$ 检验（含并列秩 Tie Correction）**：合并两组升序赋平均秩，计算 $U_A = R_A - \frac{n_A(n_A+1)}{2}$，$U = \min(U_A, n_A n_B - U_A)$，方差修正项 $\sigma_U = \sqrt{\frac{n_A n_B}{12}\left[(N+1) - \frac{\sum (t_k^3 - t_k)}{N(N-1)}\right]}$，连续性修正 $z = \frac{|U - \mu_U| - 0.5}{\sigma_U}$，经高精度 Abramowitz–Stegun 7.1.26 误差函数 `erfc(|z|/\sqrt{2})` 计算双尾 $p$ 值；
    - **无分布效应量 Cliff's $\delta$**：$\delta = \frac{\#(a_i > b_j) - \#(a_i < b_j)}{n_A n_B} \in [-1, 1]$，按 Romano et al. (2006) 阈值分级：`< 0.147` 可忽略、`[0.147, 0.33)` 小、`[0.33, 0.474)` 中、`>= 0.474` 大；
    - **修正效应量 Hedges' $g$**：$g = J(df) \cdot \frac{\bar{X}_A - \bar{X}_B}{s_{\text{pooled}}}$（$J = 1 - \frac{3}{4(n_A+n_B)-9}$）；
    - **同参与者跨条件配对 Wilcoxon 符号秩检验**：自动按 `userId` 匹配同时参与 A 与 B 的配对样本（严格不暴露 `userId` 仅报配对数 `pairedN`），当有效非零差值对 `>= 5` 时附加输出配对中位数差与 Wilcoxon 双尾 $p$ 值；
  - **匿名 CSV 导出向后兼容扩列**：在 `EvaluationService.exportAnonymized` 既有 12 列末尾追加 `zPerformance,zEffort,instructionalEfficiency,germaneLoadRatio`，仍零 `userId`、零自由文本。

---

### 5.4 安全、ACL、合规与前端 UI 边界清单
1. **零新增 Flyway 迁移**：严格锁定 `backend/learning-service/src/main/resources/db/migration` 为 **24** 个脚本（`V24`）；全部新数据复用 `ai_experiment.evaluation_json`、`learning_evaluation_session` 既有列以及 ACL 安全 Redis 单键。
2. **Redis 6/7 命令 ACL 白名单**：新增唯一缓存键 `slp:diag:scaffold:{userId}` 仅使用 `GET`、`SET EX`、`DEL`，同步更新 `slp:as:obs:overview` 单键 JSON；绝不引入 `MGET`/`INCR`/`HSET`/`RPUSH`/`SCAN`/`KEYS`/`EVAL`。
3. **JDK 21 虚拟线程安全**：任何异步或缓存路径严禁在 `synchronized` 锁内执行阻塞 IO。
4. **外部只读与鉴权隐私**：
   - 绝不修改外部 `Mecha-QA` 源码与模型权重，绝不触碰 NebulaGraph `Space 1/2`（单元测试 100% Mock）；
   - `GET /api/diagnosis/learner-scaffold-signal` 严格 `@PreAuthorize("hasRole('STUDENT')")` 且仅查当前 JWT `userId`，不返回任何题库标准答案或解析；
   - `GET /api/admin/evaluations/compare` 严格 `@PreAuthorize("hasRole('ADMIN')")` 且输出零 `userId`；
   - `KnowledgeFaithfulnessAuditor` 仅审计答案正文与学生可见三元组/原文，绝不接触或透出后台固定约束模板。
5. **学术合规守卫（`compliance-guard.test.ts` 100% 绿灯）**：
   - 忠实度指标诚实命名为 **“符号证据忠实度（规则代理）”**，绝不冒充 DeBERTa NLI 神经网络模型；
   - 教学效率与统计检验卡片强制展示中性合规提示：**“仅反映当前已采集样本的条件分布与统计检验结果，不构成普遍因果结论”**；
   - 全仓界面文案与文档保持 0 命中全部合规禁用词（遗忘规则统一表述为 14 天记忆半衰期确定性规则，诊断与推荐保持白盒规则可解释口径）。
6. **前端 UI 契约与双视口保护**：
   - 保持学生端 5 大导航、管理员 3 大工作台、`/tutor` 唯一互斥抽屉及数字人避让不变；
   - `EvaluationAdminView.vue` 原有 12 列表格不新增宽列，新增的 **Paas 教学效率 $E$ 象限对比卡片** 与 **双条件非参数统计检验卡片** 置于表格下方独立响应式栅格，确保 `1280×800` 与 `1440×900` 均严格 **0 横向溢出**；
   - 全仓保持 **0 `!important`**、**0 `missing classes`**、**0 原生 `v-html`**、**0 chunk warning**，兼容浅色/暗黑双主题（无紫蓝渐变、无白卡套白卡）。

---

## 第 6 章：分阶段实施计划（M1 后端 + M2 前端、观测与文档）

### 里程碑 M1：后端核心算法、跨服务联动与全量单测（暂不改 `frontend/` 与 7 份核心文档）
- **分支与首笔提交**：基于 `master`（`8179013`）切出 `feat/literature-innovation-closure`，纳入本设计文档作为首笔 `docs(spec)` 提交；
- **提交 1（`learning-common` + `ai-service`：`KG-FVA` + `LAS-SRL`）**：
  - 新增 `backend/learning-common/.../faithfulness/FaithfulnessModels.java`、`KnowledgeFaithfulnessAuditor.java` 及 `KnowledgeFaithfulnessAuditorTest.java`（覆盖支撑声明、方向反转、否定极性冲突、BEKO 限定词遗漏、数值越界、引用错位、三元组覆盖率与保守拒答豁免）；
  - 新增 `backend/ai-service/.../agent/scaffold/LearnerScaffoldSignal.java`；
  - 更新 `LearningContextClient.java`（新增 `fetchLearnerScaffoldSignal`，`400ms` 超时安全降级）、`AdaptiveMetacognitiveScaffoldPolicy.java`（双通道 4 规则耦合 + 状态跃迁记录）、`MetacognitiveScaffoldModels.java`、`AclSafeRedisScaffoldStateStore.java`、`TutorAgentOrchestrator.java`（接入信号读取、声明级忠实度审计与 `faithfulness_audited` SSE 推送）、`AnswerResponse.java`、`AgentExecutionModels.java`、`AgentScopeProperties.java`、`AgentObservabilityModels.java`、`AgentObservabilityStore.java`、`application.yml`；
  - 新增/扩展单测：`AdaptiveMetacognitiveScaffoldPolicyTest.java`、`TutorAgentOrchestratorFaithfulnessTest.java`、`AgentObservabilityStoreTest.java`、`ComplianceGuardTest.java`。
- **提交 2（`learning-service`：`KG-FVA` 实验闭环 + `LAS-SRL` 信号接口 + `IE-STAT` 统计检验）**：
  - 更新 `ExperimentMetrics.java`、`AiExperimentController.java`、`ExperimentExport.java`（接入共享 `KnowledgeFaithfulnessAuditor` 无参考忠实度指标与 CSV/JSON 扩列）；
  - 更新 `CognitiveDiagnosisController.java`、`CognitiveDiagnosisService.java`、`DiagnosisModels.java`、`KnowledgeMasteryConsumer.java`、`EvaluationService.java`（新增 `GET /api/diagnosis/learner-scaffold-signal`、单键 Redis 缓存 `slp:diag:scaffold:{userId}` 及变更失效）；
  - 新增 `backend/learning-service/.../evaluation/EvaluationInferenceEngine.java`；更新 `EvaluationStatistics.java`、`EvaluationService.java`、`EvaluationAdminController.java`（Paas 教学效率 $E$、三维 $R_{\text{GCL}}$、顺序平衡核查、Mann-Whitney $U$/Wilcoxon/Cliff's $\delta$/Hedges' $g$ 对比接口与匿名 CSV 扩列）；
  - 新增/扩展单测：`ExperimentMetricsLiteratureTest.java`、`ExperimentExportTest.java`、`LearnerScaffoldSignalTest.java`（含角色鉴权与单键 Redis ACL 断言）、`EvaluationInferenceEngineTest.java`（高精度数值与并列秩/小样本/配对测试）、`EvaluationServiceTest.java`、`ComplianceGuardTest.java`。
- **M1 硬门禁**：
  - JDK 21 后端四模块 `mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`：`> 615` passed（0 failures / 0 errors）；
  - Python Bridge `40/40` passed；前端只读回归 `132` 文件 / `590` 项 passed；Flyway 维持 **24** 脚本。

### 里程碑 M2：前端交互闭环、观测台可视化、部署对齐、Playwright 双视口与 7 份核心文档
- **提交 1（`frontend/` 交互与可视化 + 单测 + Playwright 双视口）**：
  - 协议对齐：`api/types.ts`、`api/tutor.ts`、`api/admin.ts`、`api/evaluation.ts`、`domain/tutorChat.ts`、`domain/experimentExport.ts`、`domain/experimentComparisonCharts.ts`；
  - `/tutor` 闭环：`TutorAnswerCard.vue`（新增忠实度验证徽章 + 可展开声明级核验与矛盾警告条 + “按图谱证据修订”一键重跑 + 学情驱动支架依据胶囊）、`TutorView.vue`（监听 `faithfulness_audited` SSE）；
  - `/admin/experiments` 实验对照：`ExperimentResultGrid.vue` & `ExperimentComparisonCharts.vue` & `ExperimentsView.vue`（展示无参考忠实度 $E_{\text{sym}}$、矛盾度 $C_{\text{contra}}$、净忠实度 $E-C$、三元组覆盖率柱状对比）；
  - `/admin/experiments?tab=evaluation` 评估统计：`EvaluationAdminView.vue`（表格下方新增 **Paas 教学效率 $E$ 象限对比图**、**顺序平衡审计提示** 与 **双条件非参数统计检验交互卡片**，支持任意选定 Condition A vs B 实时查看 $U$、双尾 $p$、Cliff's $\delta$、Hedges' $g$ 与配对 Wilcoxon）；
  - `/admin/experiments?tab=agent-observability` 智能体观测台：`AdminAgentObservabilityView.vue`（新增 **证据忠实度与矛盾拦截监控卡** 与 **元认知状态跃迁热力矩阵（`P→M→A→F` & 卡壳恢复率）**，向后兼容旧快照）；
  - 补齐对应 Vitest 单测（含 `compliance-guard.test.ts` 与 `design-system-contract.test.ts`）及 `scripts/authenticated-ui-smoke.mjs` 双视口场景（`1440×900` & `1280×800` 覆盖忠实度徽章/警告条、学情支架依据、实验忠实度对比图、评估教学效率与双条件检验卡片、观测台跃迁矩阵，0 横向溢出，抽检截图后彻底删除 `frontend/.ui-visual-review`）。
- **提交 2（`deploy/` 双环境配置对齐）**：
  - 在 `deploy/compose.server.yml`、`deploy/compose.intranet.yml`、`deploy/.env.server.example`、`deploy/.env.intranet.example` 对齐 `AGENTSCOPE_FAITHFULNESS_*` 与 `AGENTSCOPE_SCAFFOLDING_*` 环境变量，验证两份 `docker compose ... config --quiet` 均退出码 `0`。
- **提交 3（全仓 7 份核心文档收口 + 终检）**：
  - 同步更新 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md`、`docs/development/continuation-ledger.md`；
  - 执行全量硬门禁复测（后端 `> 615`、Bridge `>= 40`、前端 `> 132` 文件 / `> 590` 项、0 missing classes、0 `!important`、0 chunk warning、Playwright 双视口 `> 238`、两份 Compose exit `0`、Flyway 24 脚本、`git diff --check` exit `0`）与可选零污染真机冒烟（还原数据库、Redis 与端口基线）。
