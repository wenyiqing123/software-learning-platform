# `EDC × BEKO` 知识图谱与大语言模型协同增强融合设计说明

> **文档定位**：本说明梳理本课题既有离线课件图谱构建流水线（`edc` + `EDC_Verification_v1_1`，保持 100% 只读零改动）与吴信东等《BEKO：大语言模型与知识图谱的双向增强》（《计算机学报》2025）的**理论对标、工程融合落地架构、毕业论文可复用对比论述及答辩追问应答要点**。

---

## 一、标准参考文献格式（GB/T 7714）

```text
[X] 吴信东, 黄满宗, 卜晨阳. BEKO：大语言模型与知识图谱的双向增强[J]. 计算机学报, 2025, 48(7): 1572-1588. DOI:10.11897/SP.J.1016.2025.01572.
```

> 可直接补充至毕业论文参考文献列表（CCF 中文 T1 顶级期刊、2025 年 7 月发表，契合本科毕业设计“近五年文献不少于三分之二”的要求），与马杰等《基于相关性提示的知识图谱问答》（《软件学报》2025）及 Pan 等（IEEE TKDE 2024）共同支撑本课题的图谱增强问答理论脉络。

---

## 二、`EDC + EDC_Verification_v1_1` 与 `BEKO` 的机制同构与范式差异

### 2.1 四大重合机制（避免重复造轮子）

| 技术维度 | BEKO（《计算机学报》2025） | 本课题既有 `edc` + 核验流水线 | 教学场景对比优势 |
| :--- | :--- | :--- | :--- |
| **实体抽取与合并（NER / EL）** | 4.1.2 节：LLM 命名实体识别与实体链接 | `edc/entity_extraction.py` + `construct_refinement_hint` 独立抽概念并与上一轮主宾实体合并消歧 | 已针对中文《软件工程》课件适配少样本提示 |
| **向量召回 + 约束关系对齐** | 4.2.2 节：向量取句后强约束从封闭列表单选关系 | `SchemaCanonicalizer`（`m3e-base` Top-5 召回 + LLM 多选对齐）+ `enrich_schema` 新关系自发现 | 支持课程教材涌现新关系，不被封闭关系表锁死 |
| **异构强模型证据一致性核验** | 4.4 节：`Verify(s, r, o, t_i)` 调强模型返回二值 `True / False` | 本地 `Qwen2.5-14B` 抽取 + 云端 `DeepSeek` 异构四维检查（`source / relation / direction / conditions`）+ 逐字偏移校验 + 确定性守卫 + `apply_teacher_review.py` 教师终审 | 避免粗糙二值放行导致的幻觉入图与条件丢失 |
| **保留原文溯源防语义丢失** | 4.1.1 节：EKG 保留“实体 ↔ 文档节点”与证据句 $t_i$ | `edc` 产物已完整保存 `slide_numbers`、`section`、`source_text`、`evidence` 及 `qualifiers`（`condition / scope / negation / time`） | 本次零侵入旁路打通后，前端直接展示原文与限定词 |

### 2.2 三大本质范式差异（论文写作需严格区分）

1. **关系抽取时机相反（离线预抽取 vs 在线延迟抽取）**：
   - BEKO 采用查询驱动延迟抽取（构建期不抽关系，在线提问时沿 Top-10 多跳路径逐跳调用 LLM 抽关系、单路径推理再多路径融合），单次查询需触发十余次 LLM 请求，适用于离线关系挖掘，但难以满足教学助教的实时流式交互延迟要求，也会破坏受控问答消融实验的固定证据输入条件。
   - 本课题坚持**“离线 `EDC` 精细抽取与异构核验 + 在线低延迟检索重排”**，同时吸收 BEKO 的 **EKG 原文双层溯源**理念，兼顾响应速度与语义完整性。
2. **“多轮迭代”的物理含义相反**：
   - `EDC+R`（`iter0 → iter1 → iter2`）是在**同一段 PPT 文本内部**注入上一轮实体/关系提示词的提纯循环，10 页 PPT 实测呈现 `89 → 72 → 61` 条去噪收紧趋势，需配合 `--baseline` 回收候选并由教师审阅；
   - `BEKO+MRE`（`R0 → R10`）是将跨文档多跳推理新三元组持续写回图谱的增量循环（连通率 `CR` 由 `0.677` 升至 `0.780`），但论文 5.2.3 节明确指出纯大模型自动回写会持续引入图谱噪声。
3. **教育场景安全门控差异**：
   - 教学平台对事实正确性要求极高，绝不允许将学生日常问答的 LLM 输出自动写回生产图谱；本课题通过“**图谱 0 命中转交教师（V19）→ 教师权威解答与教研反哺（R3-NF-1）→ 教师确认后方可进入扩展图空间 `space_id=2`**”形成安全可控的人机协同演进机制，并严格保持原基线图空间 `space_id=1`（`air_ticket`）只读不变。

---

## 三、本课题落地的两大零侵入工程融合点

在不改动 `edc` 任何源码、不修改原图空间 `space_id=1`、不改动 `prompt_builder.py` 与 `ranked-grounded-v3` 实验基线、不新增数据库迁移（维持 Flyway V23）的前提下，平台侧落地了两项与 BEKO 高度互补的增强能力：

### 3.1 融合点 A：EKG 课件原文溯源旁路索引（Sidecar Provenance）

- **数据生成（只读消费 `edc` 产物）**：`python-knowledge-bridge/nebula/export_provenance_sidecar.py` 只读读取 `edc/output/textbook_ch3_pptx/triples.jsonl`、`edc/datasets/textbook_ch3_pptx_meta.json` 以及已核验报告（仅采纳 `status == "accepted"` 且 `origin == "current"` 项或教师终审 `final_graph.jsonl`），生成内置自包含的 `python-knowledge-bridge/nebula/space2_provenance.json`（覆盖 `space_id=2` 全部 **917** 条三元组，其中 **907** 条自动匹配到原始课件切片的逐字连续证据句，未逐字命中条目诚实留空引文，绝不编造文字）。
- **服务隔离与透传**：
  - `ProvenanceIndex` 严格限定仅在 `space_id = 2` 且 `topK > 0` 时返回可选 `provenance` 字段；对原始只读图空间 `space_id = 1` 及 `topK = 0`（原始顺序消融模式）恒返回 `None` 并由 FastAPI `response_model_exclude_none=True` 与 Jackson `@JsonInclude(NON_NULL)` 完全省略该字段，保持既有实验基线字节级兼容。
  - `learning-service`（`PythonGraphClient.Triple`）与 `ai-service`（`PythonTriple`）无损透传 `sourceDocument`、`section`、`slideNumbers`、`evidenceQuote` 与 `qualifiers`，并支持 Redis 缓存完整往返。
- **前端多处联动展示**：
  - 知识图谱证据抽屉（`GraphEvidenceDrawer.vue`）、助教正文 `[k]` 悬停证据气泡（`CitationInlinePopover.vue`）、助教底部折叠证据清单（`TutorAnswerCard.vue`）及右侧引文详情抽屉（`TutorView.vue`）均在存在 `provenance` 时呈现**课件小节与页码出处、条件/范围/时间/否定限定词标签与逐字原文证据句**，从源头缓解三元组结构化压缩带来的语义丢失，减少学生跨页回查课件的外在认知负荷。

### 3.2 融合点 B：基于 BEKO `EF-IDF` 思想的确定性桥梁路径优选与二跳降噪

- **理论公式（借鉴 BEKO 4.2.1 节）**：针对多跳检索中高频泛化枢纽实体（如“软件工程课程”“通用阶段”等高度数节点）易产生低信息量桥接路径的问题，引入纯确定性、完全可解释的逆度数/逆局部频次实体重要度权重：
  - **前端最短桥梁路径优选**（`frontend/src/domain/graphAlgorithms.ts` `findEntityBridgePath`）：在无向子图上先通过 BFS 确定最短跳数，再有界回溯收集最多 32 条等长无环最短路径，计算各节点逆度数信息量 $\text{IDF}(e) = \ln\left(\frac{|V|+1}{\text{deg}(e)+1}\right) + 1$，按路径平均实体重要度叠加边证据分 $\text{Score}(P_i) = \frac{1}{|E_{P_i}|}\sum_{e \in P_i}\text{IDF}(e) + 0.1\cdot\overline{s}(P_i)$ 确定性选出最具领域专有性的桥梁路径；并在 `GraphView.vue` 中提示等长候选路径数，同时用 `selectSpecificNeighborsForExpansion` 优化 2 跳扩展邻居选取。
  - **后端二跳桥接扩搜降噪**（`backend/ai-service/.../KnowledgeRetrievalEnhancer.java` `discoverBridgeEntities`）：统计一跳检索三元组中各实体的局部出现频次 $\text{freq}(e)$，以 $\text{idf}(e) = \ln\left(\frac{N+1}{\text{freq}(e)+1}\right)$ 调节候选桥接分并对宽泛目录容器型节点施加惩罚，使受限 2 跳扩搜名额（`MAX_BRIDGE_ENTITIES = 3`）优先分配给高信息度课程子概念。

---

## 四、毕业论文可直接参考的论述片段

### 4.1 相关工作（图谱与大模型协同增强）

> 近年来，针对大语言模型在垂直领域问答中的幻觉与长尾知识遗忘问题，结合外部知识图谱的检索增强方法受到广泛关注。马杰等[1]提出基于相关性提示的知识图谱问答方法，通过语义相关性评分筛选排序三元组以降低检索噪声；吴信东等[X]进一步指出传统单向知识图谱增强存在建图成本高、三元组压缩导致语义丢失及知识单向流动等局限，提出基于增强知识图谱（EKG）与多轮双向增强的 BEKO 框架，通过保留实体与原始文档的链接缓解语义丢失，并利用 `EF-IDF` 路径重要度排序过滤泛化枢纽噪声。然而，BEKO 采用查询期延迟关系抽取与纯大模型自动验证回写机制，前者在多跳场景下触发高频大模型调用、难以满足在线教学助教的低延迟交互需求，后者在多轮回写中仍可能向图谱引入推理误差噪声。为此，本文面向《软件工程》课程教学场景，采用“离线 EDC 抽取与异构四维核验建图 + 教师终审门控 + 在线 EKG 课件原文旁路溯源 + `EF-IDF` 确定性桥接路径优选”的协同架构，在保障线上毫秒级检索与教学内容严谨性的同时，实现了结构化三元组与课件原文证据的双层可溯源呈现。

### 4.2 答辩高频追问与应答要点

1. **追问：既然参考了 BEKO，为什么没有把学生日常助教回答由大模型自动写回知识图谱？**
   - **应答**：BEKO 论文第 5.2.3 节明确实验表明，纯依赖大模型推理与自动 `Verify` 写回图谱会随轮次引入错误噪声。教育场景容错率极低，一次幻觉入图会污染后续全班学生的循证答疑。因此本系统将“自动回写”改造为**教师在环门控闭环**：学生遇到图谱 0 命中问题时通过 V19 自动转交任课教师解答，教师可经教研反哺沉淀微课/题库，并经 `EDC_Verification_v1_1` 规则守卫与教师审核表（`apply_teacher_review.py`）确认后增量更新扩展课件图空间（`space_id=2`），同时严守原基准图空间（`space_id=1`）只读不改。
2. **追问：引入 `EF-IDF` 与旁路原文溯源后，是否改变了你开题报告中 `DIRECT / TRIPLES / RANKED` 对照实验的公平性？**
   - **应答**：完全没有。首先，旁路原文溯源严格仅针对扩展课件图空间 `space_id=2` 且在 `topK=0` 原始消融模式下自动关闭；其次，Python Bridge 的 `build_original_prompt` 与 `ai-service` 的 `ranked-grounded-v3` 提示词模板均保持原样未改，实验对照链路输入与哈希指纹完全可复现；再次，`EF-IDF` 桥接排序属于纯确定性可解释图规则，不依赖额外模型训练，不构成黑盒机器学习预测。

---

## 五、图空间 3 九门中文学科扩展融合（V24，2026-12-15）

在维持外部 `edc` 与 `Mecha-QA` 源码及原有 `space_id=1` / `space_id=2` 完整只读保留的基础上，平台通过新建 NebulaGraph 图空间 `space_id=3`（`multi_subject_kg`）与 Flyway `V24__multi_subject_space3_switch.sql` 完成全平台九门中文学科切换：

- **只读数据装配与学科归属注入**：`python-knowledge-bridge/nebula/build_space3_triples.py` 只读汇聚 `edc/output/edc+beko/subjects/*` 中全部 9 门学科通过核验的 `guard_status="pass"` 三元组，生成 `2,462` 条去重三元组与 `space3_provenance.json`（含 `subjectId` 与前端直接展示的中文 `subjectName`，`2,376` 条自带逐字证据句），经 `ProvenanceIndex` 按 `space_id` 独立路由并在 `topK=0` 或 `space_id=1` 时自动省略。
- **跨学科 44 个泛化大节点 `EF-IDF` 协同抑制**：依托 `edc+beko` 离线统计的 9 大学科 `EF-IDF` 通用枢纽节点表（如 `软件测试`、`MySQL`、`JavaScript`、`Vue`、`Shell`、`分组交换`、`LangChain`、`RAG`、`O(1)` 等 44 个高于均值加两倍标准差的高连接中心词），后端 `KnowledgeRetrievalEnhancer` 与前端 `graphAlgorithms.ts` 协同对其执行特异性降权（仅对中间路径和扩搜邻居生效，保留用户直接检索起点完整度），避免跨学科浏览与 2 跳问答陷入目录级泛化噪音。
- **多空间缓存与课程架构隔离**：后端对 `spaceId>=2` 采用 `slp:graph:entity:s{spaceId}:{hash}` 缓存隔离，课程主数据通过 `V24` 保留原 `SE-2026-FALL`（`enabled=FALSE`）并将默认活跃课程切至图空间 3 九门中文学科（`archive/software-engineering-v23` 分支与 `v23-software-engineering` 标签留存完整软件工程版本代码与 SQL 导出）。
