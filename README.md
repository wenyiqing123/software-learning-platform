# 知序 · 基于知识图谱与大语言模型的智能化学习平台

> 面向计算机科学与软件工程多学科（当前已启用 **9 门中文核心课程**，数据库架构 **Flyway V24**，默认对接 NebulaGraph 图空间 `spaceId=3`）的智能化学习平台，融合 **Vue 3 / TypeScript**、**Spring Boot 4.1 / JDK 21**、**NebulaGraph 知识图谱检索（只读 Bridge）** 与 **大语言模型（DeepSeek + 可选本地 Qwen3.5 LoRA 对照）**，实现“多学科课程研读 → 图谱探索与课件溯源 → 助教循证答疑与教师实时闭环 → 多源认知诊断与最简导学路径 → 智能练习与错题验证消错 → 透明间隔复习与半衰期记忆调度 → 对照实验与考前复习讲义”的完整数字化教学闭环。

---

## 一、技术栈与服务拓扑

| 模块 | 运行端口 | 技术栈 | 核心职责 |
| --- | ---: | --- | --- |
| **前端工作台（`frontend`）** | `5173`（开发）/ `80`（容器） | Vue 3.5 + TypeScript 5.9 + Vite 8 + Element Plus + G6 / Three.js / ECharts / Mermaid | 双角色界面（学生学习空间 & 管理员工作台）、知识图谱 2D/3D 渲染、Markdown 与实时 SSE 流式交互 |
| **API 网关（`learning-gateway`）** | `8080` | Spring Cloud Gateway（WebFlux） | 统一路由 `/api/ai/**` 与 `/api/**`、SSE 流式转发与 210s 响应超时控制 |
| **核心业务服务（`learning-service`）** | `8081` | Spring Boot 4.1.2 + JDK 21 + MyBatis-Plus 3.5.18 + Flyway V24 + MySQL 8 + Redis + RabbitMQ | JWT 认证与 Refresh Token 轮换、跨服务 Redis 撤销校验、多学科课程/题库/错题验证消错/闪卡调度、多源认知诊断、未解疑问转交与 SSE 心跳推送、学情档案聚合与管理台 |
| **智能问答服务（`ai-service`）** | `8082` | Spring Boot 4.1.2 + AgentScope Java 2.0.5 + Spring AI 2.0.2 + OpenAI 兼容协议 | 基于 AgentScope 2.0.5 多智能体编排（混合意图路由与按请求动态工具裁剪、Plan-and-Execute 多步规划、总控 + 学情/图谱双子智能体与复杂请求并行 `AgentFanoutExecutor`、多阶段守卫中间件、ACL 安全 Redis 会话持久化与上下文压缩、会话级隔离沙箱工作区与本机上下文 `nonce` 隔离、三态权限与 HITL 提案审批、多轮费曼收敛）、异步 `iter2` PPT 智能建课流水线（`PptPipelineOrchestrator`）、图谱增强问答（SSE 流式 `RANKED` & 苏格拉底引导）、1–3 级分步提示、物理隔离的对照实验与可选脱敏 Studio 桥接/观测台接口 |
| **既有知识检索桥接（`Python Bridge`）** | `8999` | FastAPI + NebulaGraph + PyTorch 语义评分模型 | 对外只读提供 `/health` 与 `/api/knowledge/retrieve`（支持 `spaceId=1/2/3` 隔离检索；`spaceId=2/3` 且 `topK>0` 时启用 HippoRAG 式 Hub 抑制型 `PPR + BM25 + RRF` 多跳检索与 2048 条目向量 LRU 缓存，`spaceId=1` 与 `topK=0` 100% 原路径隔离）；内部受控提供经 `X-Internal-Token` 鉴权的 `/internal/files/parse-pptx-slides`、`/internal/knowledge/graph-snapshot`（仅 `spaceId=3` 只读拓扑快照）与 `/internal/knowledge/triples/upsert`（仅允许 `WRITABLE_GRAPH_SPACES={3}` 受控增量写入，`spaceId=1/2` 永续锁定只读且绝不经网关暴露） |
| **可选本地模型服务（`model-training`）** | `8998` | Qwen3.5-0.8B 基座与 LoRA 适配器（本地推理） | 用于对照实验矩阵与交互式 `RANKED` 可选推理，默认关闭，不覆盖主配置 |

### 工程与数据边界

- **外部只读隔离**：`Mecha-QA`、`agent-chat-studio`、模型权重以及 NebulaGraph `spaceId=1` / `spaceId=2` 保持只读不修改；`spaceId=3`（`multi_subject_kg`）仅允许管理端经可视化审校确认后通过内部受控 `/internal/knowledge/triples/upsert` 增量写入。
- **专属环境隔离**：MySQL 使用 `software_learning` 专用数据库；RabbitMQ 使用 `/software-learning` 专用 vhost（启用 Outbox + 死信队列 DLQ）；Redis 使用 `slp:` 键前缀与独立 ACL。
- **离线诚实降级**：知识图谱或大模型依赖不可用时返回结构化 `503`，前端诚实提示并保留课程阅读、题库、错题与已发布微课可用，绝不伪造节点或虚构答案。

---

## 二、核心功能模块说明

### 1. 双角色权限隔离与账号安全
- 严格区分 **`STUDENT`（学生学习空间）** 与 **`ADMIN`（管理员管理空间）** 路由与后端方法级鉴权（`@PreAuthorize`）。
- 支持安全修改密码（`PATCH /api/auth/password`）：服务端校验后事务级撤销用户全部活跃 Refresh Token，客户端清空凭据回跳登录页；跨 `learning-service`、`ai-service` 与 `learning-gateway`（含 TTS 路由）统一执行 Redis Access Token 撤销与禁用（`enabled=false`）校验，全链路透传 `X-Trace-Id`（`TraceIdFilter`）、加固网关限流（可信 IP 解析与有界 LRU）与附件流式大小/魔数/定界符防护。
- HTTP 客户端实现 **Single-flight 并发 401 令牌刷新**：并发过期请求仅触发唯一一次 `/api/auth/refresh`，杜绝并发重刷死循环；登出或切换账号同步清理 SSE 通知订阅与按用户隔离的本地笔记草稿。
- 全局支持深色/浅色护眼主题同步、番茄钟专注计时、内容骨架屏（`ContentSkeleton`）、`Ctrl/Cmd + K` 快速检索面板、`?` 全局快捷键帮助浮层（带输入框与中文输入法防误触保护）及表单未保存离开确认（`useUnsavedChanges`）。

### 2. 学生端学习空间（左侧 5 大分组 + 顶栏使用文档）
1. **概览与课程**：
   - **学习概览（`/dashboard`）**：展示课程完成进度、今日待复习预警、掌握度衰减提示与推荐下一步。
   - **课程阅读（`/courses`）**：8 个软件工程章节正文与目标，右侧目录 ScrollSpy、阅读进度条、讲义导出，以及**划词浮窗**（直接划词向 AI 提问 / 写入个人笔记 / 创建概念闪卡）。
   - **笔记与收藏（`/notes`）**：支持自定义标签筛选、居中记笔记弹窗与课程小节联动回跳。
2. **图谱与助教**：
   - **知识图谱（`/knowledge`）**：2D（AntV G6）与 3D（Three.js）双视图全屏画布切换、1–2 跳邻域累加展开（基于实体信息度筛选高特异性扩展邻居）、基于 BEKO `EF-IDF` 实体重要度的双概念最短桥接路径优选（含 9 大学科 44 个通用枢纽降权）、三元组证据抽屉（在 `spaceId=2` 与 `spaceId=3` 图空间下支持只读 EKG 课件页码/小节、限定条件、逐字原文证据句与中文学科名 `subjectName` 标签溯源）；**先修学习路径**展示可解释 14 天半衰期衰减保持度（解锁门槛严格以历史单调峰值 `peakMastery` 为准）；**概念对比**基于两次只读图谱查询输出直接关联、共同节点与独有邻接三栏对比矩阵。
   - **掌握图谱（`/mastery-map`）**：拓扑展示个人对各知识点的客观答题掌握状态与先修依赖关系。
   - **AI 学习助教（`/tutor`）**：全视口双栏对话工作台，集成 **AgentScope Java 2.0.5 多智能体运行时**，顶栏支持 **「自由答疑 / 费曼自检 / 教师答疑」** 三分段活动：
     - *自由答疑、意图路由、多步规划、双端工作区与运行时治理闭环*：输入区支持 **`/` 斜杠技能指令菜单**（`/doc` `/diff` `/diag` `/plan` `/action` `/socratic`），由 `HybridTutorIntentRouter` 执行 `/` 显式→规则→轻量模型的混合意图路由与每请求工具裁剪（同步在轨迹面板显示意图徽标与“切换意图重跑”）；针对诊断规划及显式 `/plan` 请求触发 `TutorPlanAndExecuteService` 与实时 **`TutorExecutionPlanCard` 进度条**；由 `TutorCoordinator` 按需委派 `LearnerContextAnalyst`（6 个只读学情工具）与 `GraphEvidenceCoach`（3 个只读图谱/先修/微课工具），复合请求自动触发 `AgentFanoutExecutor`（`ToolkitConfig.parallel(true)` + `Mono.zip`）并行查证；内置 **显式 Agent Loop 运行时治理引擎**，覆盖步数/时长/Token/循环/熔断三类停止条件、工具参数预校验与三分法分类重试、超长工具输出冷外存卸载与 `read_offloaded_context` 回读、**运行中 `Steer`（追加约束/改道重规划/暂停存快照）与步级快照断点续跑**，以及四域 JDK 21 虚拟线程舱壁隔离与 Redis 6 命令 ACL 槽位配额/租约锁保护；检索增强链路融合 **ER 意图关系簇配额与弱目录边降权、`KGCDP-T` 免训练主题分组五槽位拓扑排序（检索定序确保正文 `[1]..[N]` 引文与抽屉零错位）以及三元组 + 逐字教材原文双源融合**；结合图谱三元组输出可溯源回答（正文 `[k]` 支持悬停/聚焦证据气泡与右侧引文抽屉联动，二跳扩搜采用 BEKO `EF-IDF` 抑制泛化枢纽噪声，支持 Mermaid 与 1–3 级**分步引导提示**）；内置 **「苏格拉底引导」** 模式开关、**`KG-FVA` 声明级符号证据忠实度核验（规则代理）与一键「按图谱证据修订」重跑闭环**（支持 `faithfulness_audited` 流式事件、`SUPPORTED`/`PARTIAL`/`UNSUPPORTED`/`CONTRADICTED` 判定及方向反转/否定冲突/限定词遗漏/数字无据/引用错位标签，零证据或豁免轮次自动省略）、**`EAPD` 证据自适应追问—解释对话策略与 `LAS-SRL` 学情感知双通道脚手架**（基于 `learning-common` 纯 JDK 21 `UnderstandingEvidenceAssessor` 实时评估图谱三元组理解证据分 $U_t$、靶向缺失联系 `TargetMissingLink`、交互负荷分 $L_t$ 与 7 级优先级状态机，在 `DIRECT_EXPLAIN` / `FOUNDATION_EXPLAIN_THEN_CHECK` / `TARGETED_LINK_PROBE` / `CONTRASTIVE_CHOICE_HINT` / `BUDGET_BAILOUT_EXPLAIN` 五类教学动作间自适应切换；连续追问硬上限 **2 轮** 自动切换完整讲透并兼容多概念客观题防套答守卫，切换知识点自动清零追问计数；回答卡片配套单层混合主动导学条 `.tutor-mixed-initiative-bar`，提供追问预算胶囊 `1/2`、一键快捷回应芯片、「跳过追问，直接看完整解释」主动退路、「已自主补齐核心联系」徽章与「考考关键联系」入口；费曼自检或课后 PMS 一句话微反思识别出的缺失三元组经单键 Redis `slp:as:ams:feynman-gap:{userId}` 回灌后续轮次优先补链）、L3 最小帮助自检门禁，以及默认折叠的 **`TutorAgentTracePanel`**（含教学动作徽章、`理解 U / 负荷 L` 指标芯片、三类停止条件徽章、学情策略徽标与依据、状态机流转条与按需展开的步级快照时间线），借助 ACL 安全 Redis 持久化与上下文自动压缩保持多轮记忆；支持 **服务端会话沙箱工作区 + 浏览器原生 `File System Access API` 本机学习目录协同（`TutorWorkspaceDrawer`）**：既可在服务端 `{userId}/{sessionId}` 生成与局部修订 `.md`/`.mmd`/`.csv`/`.txt` 并导出/转存笔记，也可由学生主动绑定本机学习文件夹引用安全文件至提问（经随机 `nonce` 定界符隔离且不落 Redis 原文），写回本机硬盘前强制展示「本机原版 -> AI 建议版」Unified Diff 经确认后方可落盘，非 Chromium 浏览器静默降级、切号即清句柄；当助教建议沉淀笔记/闪卡/计划/错题复习时生成 **内联 HITL 人工审批卡片（`TutorHitlProposalCard`）**；
     - *多轮费曼自检与逆向费曼“给迷糊学伴挑错”双模式*：自由主讲模式接入分布式会话状态机，支持多轮图谱挑漏与覆盖度收敛；新增 **「给学伴挑错（迷思纠偏）」可教智能体模式**（`POST /api/ai/feynman/tutee/challenge` & `/verify`，基于纯 JDK 21 `KgMisconceptionInjector` 受控注入方向颠倒、邻接张冠李戴或前提极性破绽且零答案泄露，按 V20 同构公式输出双维核验得分并自动同步至个人认知诊断画像）；同时在自由答疑回答底部新增 **`JOL` 学习判断把握度自评 + 10 秒正文模糊遮蔽脱辅微测卡（`TutorJolCalibrationCard`）**（`POST /api/ai/tutor/jol-calibration`，识别高自信答错的“流畅性错觉”并将漏记三元组回灌 `slp:as:ams:feynman-gap:{userId}`）；
     - *未解疑问转交教师 & 实时推送*：当图谱在线返回 **0 条三元组**（`knowledgeMatched=false`）时，AI 给出保守提示并自动生成教师答疑工单（`503` 服务异常时保持诚实报错、绝不误转）；任课教师解答后通过 **SSE（`/api/tutor/unresolved-questions/stream`）** 实时向学生端窗口右下角弹出提醒通知并在「教师答疑」中以 Markdown 展示与标记已读。
   - **证据微课（`/micro-lessons`）**：仅展示管理员已发布的知识点微课内容、先修与易错自测。
3. **练习与复习**：
   - **课程练习（`/practice`）** 与 **专项练习（`/adaptive-practice`）**：学生获取题目接口严格剥离标准答案，提交后服务端权威判题并关联错因诊断。
   - **错题整理（`/wrong-book`）**：展示知识点错题确定性分布统计条，支持“带题干问助教”上下文预填跳转、V21 错题 AI+真实三元组归因剖析（严格限制已入错题本题目、绝不编造未命中三元组），以及基于同源变式题/重做的验证式消错闭环与防错闪卡/笔记一键沉淀。
   - **到期复习（`/review`）** 与 **概念闪卡（`/flashcards`）**：结合 Flyway V18 闪卡状态与透明固定间隔复习规则（10 分钟 / 1 天 / 3 天 / 7 天）及 14 天半衰期衰减保持规则调度主动回忆（支持键盘 `Space` 翻面、`1–4` 快捷评分；`recallRating >= 2` 联动刷新保持时钟）。
4. **计划与推荐（V20 多源认知诊断与闭环导学）**：
   - **每日计划（`/study-plan`）** 与 **为我推荐（`/recommendations`）**：融合知识图谱先修拓扑约束、题目难度加权表现、费曼自检主观理解与 14 天半衰期保持规则生成可解释认知诊断画像（识别基础知识薄弱型、关键路径薄弱型等 6+1 类学情特征），按出度枢纽权重、掌握偏差度与先修就绪度计算优先级并经拓扑+BFS 裁剪输出 2–5 步最简先修路径；引入 **PAIRS-SRL 红/黄/绿自主权分层与防盲刷路由、一键「加入今日计划」闭环（联动先修就绪排序与已采纳推荐徽章）、章节掌握度横向对比条与逆向 BFS 裁剪减负提示**；支持 LLM 循证导学建议（离线自动降级为确定性规则说明）与前后测「完成学习并再诊断」闭环（达标移出薄弱集，未显著提升自动切换资源类型二次强化）。
5. **实验与评估**：
   - **实验任务（`/experiment-tasks`）**、**受限实验运行（`/experiment-run`）**、**学习评估（`/evaluation`）** 与 **学情报告（`/learning-report`）**：严格落实自愿知情同意、服务端权威状态机与组间任务顺序（`A→B` / `B→A`）、参考答案隔离、Paas 9 级心理努力度主观自评与 **可选 1–7 分三维主观认知负荷自评（`ICL`/`ECL`/`GCL`，零迁移编解码且匿名 CSV 仅导出数值列）** 及多维学情雷达图导出；并在学习报告页内置 **个人考前复习讲义 / 学习成长档案**（`GET /api/reports/portfolio`，按本人真实诊断、遗忘预警、错题归因、费曼遗漏与笔记收藏按需勾选汇编预览、支持 UTF-8 Markdown 导出与 `@media print` 清晰打印，绝不透出未作答答案与后台约束）。
6. **学生专属使用文档（`/guide`）**：
   - 入口位于学生端顶部导航栏 **`快速检索 Ctrl K` 紧邻左侧**的 **`使用文档`** 按钮（管理员界面严格隐藏），提供 7 大模块全流程操作指南与快捷键速查。

### 3. 管理员管理空间（3 大聚合工作台中心）
1. **教学与用户**：
   - **教学总览（`/teaching-dashboard`）**：展示课程维度总体活跃、作答正确率、薄弱知识点分布、真实频次统计的高频共性错因与卡壳三元组，以及匿名聚合班级认知诊断画像分布与导学闭环平均增益；支持从薄弱知识点/高频错因直接携带上下文预填跳转至微课、题库与错因诊断工作台。
   - **用户管理（`/admin/users`）**：支持账户启停、重置密码、撤销 Token 与白名单脱敏学情画像抽屉。
2. **内容与题库中心（`/admin/content`）**：
   - 聚合 **课程与知识点**、**题库与版本**（含 2MB JSON 批量导入与发布归档）、**错因诊断**、**微课管理**、只读 **覆盖体检**（按 SQL 聚合标注缺题/缺错因/缺微课/缺闪卡支撑）、**学生答疑**（受理 AI 转交工单、Markdown 解答并实时推送学生，带离开防丢保护）以及第 7 标签页 **PPT 智能建课（`AdminPptPipelineView`，`?tab=ppt-pipeline`）**（上传 `.pptx` <= 15MB → 异步执行逐页解析 / `iter2` 三元组抽取 / 大纲与 `DRAFT` 题库草案规划 → 管理员可视化 HITL 审校编辑器修改大纲/微调三元组/筛选草案题 → 事务性创建 V24 课程并受控增量写入 NebulaGraph `Space 3`，离线时诚实导出待补录三元组包）；同时将未解问题、共性错因与资产缺口串联为 **一键教研反哺工作流**（仅预填上下文与定位，不未经确认自动写库或触发 LLM）。
3. **实验与评价中心（`/admin/experiments`）**：
   - 聚合多模式问答对照实验（`DIRECT` / `TRIPLES` / `RANKED` `ranked-grounded-v3` 与消融，与日常智能体链路 100% 物理隔离）、8 条固定案例目录、**独立 4 臂文献消融通道 `KG_LITERATURE`（`DIRECT`/`ABLATION_FLAT_TRIPLES`/`ABLATION_KGCDP_GROUPED`/`HYBRID_KG_PASSAGE`，配 `2026.2` 多事实案例集与 `KM`/`eKM`/`rKM`/`entityOrderScore` 及 `KG-FVA` 无参考符号忠实度/三元组覆盖指标，`DIRECT` 零三元组诚实显示 `—`）**、**独立 3 臂追问—解释自适应策略对照通道 `PEDAGOGICAL_STRATEGY`（`STRATEGY_ALWAYS_DIRECT` 全程直接解释 / `STRATEGY_FIXED_PROBING` 固定连续追问 / `STRATEGY_EVIDENCE_ADAPTIVE` 理解证据自适应，配 `2026.3` 六案例多状态套件与 `detectedPedagogicalMove`/`strategyFitScore`/`linkGuidancePrecision`/`estimatedInteractionTurns` 四维量化评测及零 DDL 任务编解码 + 学生受试组单臂盲化隔离）**、纯浏览器内存批次队列、字符级 ROUGE-L / BLEU / 实体召回率统计与去标识化 CSV/JSON 导出；
   - **评价统计（`?tab=evaluation`）** 在既有 12 列 `1280×800` 零溢出主表下方独立集成 **`IE-STAT` Paas 相对教学效率 `E` / `R_GCL` / 顺序平衡审计与双条件非参数统计检验面板**（`GET /api/admin/evaluations/compare`，含 Mann-Whitney `U`/并列秩修正、Cliff's `δ`、Hedges' `g`、配对 Wilcoxon、`INSUFFICIENT_SAMPLE` 诚实提示与中性非因果声明，匿名 CSV 追加 4 个数值列且零 `userId`/自由文本）；
   - 第 4 标签页原生 **「智能体观测台」（`?tab=agent-observability`）** 展示多智能体总调用量、**6 类混合意图路由分布与平均裁剪无关工具数 / 多步规划占比**、**四域虚拟线程舱壁并发与限流、三类停止条件分布、工具防循环/熔断、冷外存卸载与 Steer/续跑统计**、**「符号证据忠实度核验（规则代理）」汇总、卡壳恢复率 `stallRecoveryRate`、学情自适应模式统计、`EAPD` 五类追问—解释动作分布与平均追问收敛轮次 / 2 轮保护直解 / 主动跳过追问统计、以及 `P → M → A → F` 4×4 元认知行为跃迁热力矩阵（向后兼容旧快照）**、SubAgent 委派与工具耗时/成功率（P95）、HITL 审批状态分布、`AgentScope Studio` 可选桥接状态（默认关闭）与去标识化 `traceId` 最近轨迹时间线（严格零隐私与零后台约束泄露）。

---

## 三、目录结构

```text
毕设/
├── 本地启动脚本/
│   ├── 一键启动学习平台.bat         # Windows 双击本地一键启动入口（已融合依赖、NebulaGraph、Bridge、Qwen 与平台拉起逻辑）
│   ├── 一键停止学习平台.bat         # Windows 双击安全停止入口（先检查存在/归属再停止前后端、模型服务与 NebulaGraph）
│   └── 一键启动说明.md
├── 服务器部署相关/
│   ├── 服务器部署README.md          # Linux Docker 部署、校验、冒烟与回滚指南
│   └── release-20261129-v19/       # V19 完整离线部署归档（images.tar + graph.tar + SHA256 + 配置脚本）
├── 主要参考文献/ & 毕设要求相关/    # 文献资料与开题任务书归档
└── software-learning-platform/     # 本项目主仓库
    ├── backend/                    # Spring Boot 多模块后端（learning-common/service/gateway + ai-service）
    ├── frontend/                   # Vue 3 + TypeScript 前端工程与 Playwright UI 巡检脚本
    ├── deploy/                     # Dockerfile、compose.server.yml、Nginx 与部署/初始化脚本
    ├── scripts/                    # 启动/停止（start.ps1/stop.ps1）、打包、冒烟与环境生成脚本
    ├── docs/                       # API 契约、UI 规范、验收报告、答辩剧本与开发台账
    ├── model-training/             # 领域微调数据集、本地 Qwen3.5 适配器与推理启动脚本
    └── tests/                      # 脚本集成测试与 AI 契约文档
```

---

## 四、快速开始与验证基线

### 1. 本机一键启动（推荐）
- 双击运行上一级目录中的 **[一键启动学习平台.bat](../本地启动脚本/一键启动学习平台.bat)**（要求存在已配置本地凭据的 `.env.local`，可参考 `.env.example`）。
- 默认访问地址：`http://127.0.0.1:5173/login`；运行日志输出至 `logs/`；停止前后端、模型服务与 NebulaGraph 可双击 **[一键停止学习平台.bat](../本地启动脚本/一键停止学习平台.bat)**（或仅停应用执行 `./scripts/stop.ps1`）。
- 如需手动分步启动或跳过本地 Qwen 服务，可运行 `../本地启动脚本/一键启动学习平台.bat -SkipQwen` 或 `./scripts/start.ps1`。

### 2. 全量回归与工程验收基线（V24 · 2026-12-27 Swarm P0/P1 安全并发与体验加固）
- **历史功能增量锚点（`53d8758..542eb10` 及 `0f443dd`..`3436637`，0 新增 Flyway 迁移）**：
  - **交互与学习闭环**：`/practice` 筛选续答与 **限时模拟考场 / 错题专测**（`?mode=exam`）、`/courses` 页内查图谱与随堂 3 题、`/knowledge?weakEdges=1` 虚线薄弱边双步修复、`/flashcards` 懒加载三元组骨架提示、`Ctrl+K` 双角色命令面板、0 记录冷启动引导 + `seed-demo-persona.ps1`、`/tutor` 会话搜索 + Markdown 导出 + 默认冷启动提问芯片、`/mastery-map` 2D PNG 导出、`/notes` 闪卡/图谱诊断直达及深链复制、`/dashboard` 与 `/learning-report` 连学节奏（Streak）/ 自定义每周目标 / 考前倒计时 / 打印 PDF、`/study-plan` 专注分钟数统计；
  - **教学与科研导出**：`/teaching-dashboard` 匿名周报（CSV/Markdown，统一 `CsvSanitizer` 防公式注入）、`/admin/experiments?tab=evaluation` 匿名 **论文实证数据包**（MD/JSON 快照）、管理端智能体观测台脱敏 JSON 快照导出（`slp-agent-observability-v1`）；
  - **本轮全栈安全/并发/无障碍与减包加固（`feat/swarm-p0-p1-hardening`，严格维持 V24 / 0 `P2` 混入）**：完成 `P0-01`~`P0-10`（未作答诊断 `403` 防答案预言机、`.ctx_offload` 目录遍历隔离与配额保护、`aiStreamWorkers` 16 并发匹配舱壁、续跑首帧失败零僵尸流、15MB PPTX 临时文件流式解析防 `-Xmx256m` OOM、观测台首次读 Redis 失败不覆写清零历史、`/tutor` 切号彻底清理与用户隔离 `step-hint`、异步代际守卫与延时 `revokeObjectURL`、实验批跑锁定与失败状态修正、热力矩阵 `48%` 峰值透明度恢复双主题 WCAG AA 及剪贴板失败诚实提示）与核心 `P1`（网关放行 `/api/auth/logout` 并剥离 `X-Internal-Token`、`TeachingDashboardMapper` 单次扫描重写、统一 `CsvSanitizer` 跳过全角/不间断空格、`AnswerStreamSession`/`PptPipelineOrchestrator` `ReentrantLock` 与心跳清理、`PromptBoundarySanitizer` 边界中和、`echarts/core` 按需瘦身、`--chart-4` 加深至 `#b26752`、`TutorWorkspaceDrawer` 焦点陷阱/ARIA/CSV 截断提示、`1280×800` 助教单行顶栏、Compose 默认口令与读超时 `75s` 加固）；
  - **轻量 PWA 与运维加固**：无 Service Worker 的 `manifest.webmanifest` + `icon.svg` + `beforeinstallprompt` 安装入口、`styles.css` 平板/手机响应式顶栏与侧栏修复、`deploy/compose.nebula.local.yml` Linux 命名卷适配、`scripts/backup-mysql.ps1` & `restore-mysql.ps1`（`--no-tablespaces` + SHA256 + `-DryRun`）、Bridge `/health` 宿主机路径脱敏与 `lifespan` 任务取消追踪。
- **CRAG 门控、流式 `faithfulness_patch` 与 Paas 象限/观测交叉筛选增量（`feat/swarm-p2-crag-and-paas-visual`，仅落地 2 项零迁移 `P2` 亮点 / V24）**：
  - `learning-common` 新增纯 JDK 21 `CragEvidenceGate`（`S_ev = 0.40*top1 + 0.35*entityCoverage + 0.25*meanTop3`；`CORRECT >= 0.62` / `AMBIGUOUS >= 0.35` / `INCORRECT < 0.35`，最多 1 次查询改写并保 `503` 与 V19 0 三元组转交红线，物理隔离 `/api/ai/compare*`）；`ai-service` 新增 `CragRetrievalGateSupport` 与流式有界 `faithfulness_patch` 核校建议（前端 `TutorAnswerCard.vue` 折叠卡片呈现）；
  - `EvaluationAdminView.vue` 基于 `echarts/core` 新增可导出 2x PNG 的 Paas 相对教学效率二维象限散点图（`E=0` 基准线、浅/深双主题响应、`SD==0` 空态）；`AdminAgentObservabilityView.vue` 支持意图条、停止条件芯片与 `P→M→A→F` 热力矩阵点击交叉过滤轨迹并新增 CRAG/patch 计数芯片；双环境 `compose.*.yml` 与 `.env.*.example` 对齐 6 项新增变量并通过 `config --quiet`；
  - **当前分支最新门禁基线（`feat/six-papers-four-innovations`，六篇顶会顶刊文献驱动四大创新闭环 / V24）**：
    - 落地 **F1 `JOL` 学习判断元认知校准 + 10 秒遮蔽脱辅微测**（`MetacognitiveCalibrationEvaluator` + `POST /api/ai/tutor/jol-calibration` + `TutorJolCalibrationCard.vue` + 观测台 `calibration` 指标）、**F2 逆向费曼“给迷糊学伴挑错”可教智能体**（`KgMisconceptionInjector` + `POST /api/ai/feynman/tutee/challenge|verify` + `FeynmanTeachBackPanel.vue` 双模式与 V20 同构画像沉淀）、**F3 HippoRAG 式 Hub 抑制型 `PPR + BM25 + RRF` 多跳检索与三元组向量 LRU 缓存**（`ppr_hybrid_ranker.py` + `scoring.py`，严格隔离 `Space 1` 与 `topK=0`）、**F4 PPT 建课 `Space 3` 跨图谱先修有向环路检测、逆边/极性冲突阻断与 EDC 存量规范实体一键归并**（`GET /internal/knowledge/graph-snapshot?spaceId=3` + `CrossGraphTopologyAuditor` + `AdminPptPipelineView.vue`）；
    - 全量实测：后端 **`693/693`**（`learning-common` **`30`** / `learning-service` **`340`** / `ai-service` **`310`** / `learning-gateway` **`13`**）、Python Bridge **`46/46`**、前端 Vitest **`141 文件 / 679 用例`**、`scan-vue-classes` **`103` 文件 / `5,515` 用法 / `0 missing classes`**、`!important` **`0` 命中**、`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`667.60 kB`**，较瘦身前 `1,117.02 kB` 净降 **`-40.2%`**）、Playwright 双视口 **`244/244`**、双环境 Compose `config --quiet` 退出码 **`0`**、Flyway 严格 **`24`** 脚本（V24，`learning-service` 零改动）。
  - **2026-12-28 教学记忆、实证导表与微课/错题闭环四大增强（`feat/four-closure-enhancements`，V24 零迁移 / `learning-service` 零改动）**：
    - 落地 **F1 跨会话易混概念情景记忆、满 2 次自主验证自动毕业与学生隐私台账**（单键 Redis `slp:as:mem:{userId}` `SET EX 7d` 上限 6 条三元组关系、零原始对话与题目答案留存、`GET/POST/DELETE /api/ai/memory*` + `/tutor` 顶栏 `TutorEpisodicMemoryPopover.vue`）、**F2 零 Token 确定性内核 54 例离线黄金基准回归与 LaTeX `booktabs` 三线表导出**（`GoldenEvalHarnessService` 直驱 6 大评测套件 + 单键 `slp:as:eval:latest` + `AdminAgentObservabilityView.vue` 一键导表）、**F3 错题 AI 剖析 `KG-FVA` 事实矛盾守卫与无字母三元组关系微检**（`WrongQuestionAnalyzeService` 剥离学生错因归因子句后核验事实矛盾并自动回退 `RULE_FAITHFULNESS_GUARD` + `WrongQuestionWorkbenchModal.vue` 联动回写跨会话易混记忆）、**F4 证据微课内嵌局部有向 SVG 证据拓扑与课后 `JOL` 遮蔽脱辅校准**（`MicroLessonEvidenceTopology.vue` 零第三方图库依赖双向联动正文原句 + `MicroLessonView.vue` 课后模糊遮蔽自测）；
    - 最新干净 `HEAD` 实测：后端 **`701/701`**（`learning-common` **`30`** / `learning-service` **`340`** / `ai-service` **`318`** / `learning-gateway` **`13`**）、Python Bridge **`46/46`**、前端 Vitest **`144 文件 / 688 用例`**、`scan-vue-classes` **`105` 文件 / `5,604` 用法 / `0 missing classes`**、`!important` **`0` 命中**、`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`667.60 kB`**）、Playwright 双视口 **`246/246`**、双环境 Compose `config --quiet` 退出码 **`0`**、Flyway 严格 **`24`** 脚本（V24），设计说明详见 [`docs/superpowers/specs/2026-12-28-four-closure-enhancements-design.md`](docs/superpowers/specs/2026-12-28-four-closure-enhancements-design.md)。
  - **2026-12-29 五项文献创新全栈融合（`feat/literature-five-innovations`，V24 零迁移）**：
    - 落地 **① BEKO 教师答疑三元组抽取与 `Space 3` 受控反哺闭环**（`POST /api/ai/admin/teacher-qa-graph/extract` + `POST /api/admin/unresolved-questions/{id}/graph-upsert` + `AdminUnresolvedQuestionsView.vue` 审校面板，无 DB 事务外写与单键 Redis 缓存失效，`教师答疑#ID` 溯源）、**② 二阶可教智能体 AlgoBo（CHI 2024）**（不透明槽位 `beliefGraph` 零泄密心智子图、`Teaching Helper` 三模式反馈与苏格拉底追问、`POST /api/ai/feynman/tutee/quiz` 隔离正式题库独立随堂小测）、**③ HippoRAG 2（ICML 2025）双部图协同 PPR + 确定性识别记忆**（`provenance_index.py` `entries_for_space` + `ppr_hybrid_ranker.py` `__passage__:` 节点与 `0.05` 权重 + 零 LLM 延迟种子准入门控，`Space 1` 与 `topK=0` 物理隔离）、**④ Fan & Gašević（BJET 2025）一阶马尔可夫 SRL 学习过程挖掘**（6 阶段 90s 时间窗折叠、转移矩阵、`aiOffloadingLoopRatio` 卸载往返识别、个人报告与匿名班级分布，行动跳转修正为 `/tutor?activity=feynman`）、**⑤ 刘娟（2025）无侵入行为效率 × 三维主观负荷（ICL/ECL/GCL）交叉校准**（`GET /api/admin/evaluations/load-calibration` 四象限与带并列秩校正 Spearman 秩相关，不依赖穿戴式设备）；
    - 最新全量实测：后端 **`746/746`**（`learning-common` **`30`** / `learning-service` **`359`** / `ai-service` **`344`** / `learning-gateway` **`13`**）、Python Bridge **`54/54`**、前端 Vitest **`145 文件 / 709 用例`**、`scan-vue-classes` **`105` 文件 / `5,796` 用法 / `0 missing classes`**、`!important` **`0` 命中**、`npm run build` **`0 error / 0 chunk warning`**（`2.67s`，`charts` chunk **`667.60 kB`**）、Playwright 双视口 **`246/246`**、双环境 Compose `config --quiet` 退出码 **`0`**、Flyway 严格 **`24`** 脚本（V24）。
  - **2026-12-29 八项国内外前沿论文与开源机制全栈落地（`feat/eight-literature-innovations`，V24 零迁移）**：
    - 归档 **12 篇** arXiv 开放获取 PDF 至上级 `主要参考文献/`（目录现共 `26` 篇 PDF + `新增八项顶会前沿创新与参考文献映射导读.md`），零新增 Flyway 迁移（维持 `24` 脚本 / V24）与零违规 Redis 命令，完整落地：`#5` Tutor CoPilot 教师答疑分层草稿副驾驶、`#6` KAQG/KGGDG/KGQuest 图谱约束变式题与迷思干扰项草稿工厂（兼容 V12 `DRAFT` 导入）、`#7` LightRAG 双层社区摘要检索（`space_id >= 2` 且 `top_k > 0`，`Space 1` 物理隔离）、`#8` Dialogue-KT 自由问答理解证据轨迹 + Classroom Simulacra 4×3 确定性仿真与 LaTeX 三线表导出、`#1` 学生自建概念图双对齐诊断、`#2` GenMentor 目标导向技能缺口与预算冲刺路径规划、`#3` 软件工程开放案例 KG-Rubric 透明采分诊断、`#4` OpenMAIC 双视角工程架构微研讨沙盒；
    - 最新全量实测：后端 **`769/769`**（`learning-common` **`40`** / `learning-service` **`361`** / `ai-service` **`355`** / `learning-gateway` **`13`**）、Python Bridge **`56/56`**、前端 Vitest **`146 文件 / 717 用例`**、`scan-vue-classes` **`113` 文件 / `6,008` 用法 / `0 missing classes`**、`!important` **`0` 命中**、`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`667.60 kB`**）、Playwright 双视口 **`252/252`**、双环境 Compose `config --quiet` 退出码 **`0`**、Flyway 严格 **`24`** 脚本（V24）。
  - **2026-12-29 软件工程专业特色创新与工程性能优化收官（`feat/se-clinic-modeling-faded-opt`，V24 零迁移）**：
    - 归档 **5 篇** arXiv 公开 PDF 至上级 `主要参考文献/`（`2507.23470`、`2412.17200`、`2410.08922`、`2405.04645`、`2401.11314`，目录现共 **`31`** 篇 PDF + `软件工程专业特色与工程性能优化参考文献映射导读.md`），严格维持 **0 新增 Flyway 迁移（24 脚本 / V24）**、单键 Redis ACL 白名单与物理隔离红线，完整落地 5 项工程优化（`O1` 3D 图谱 `defineAsyncComponent` 懒加载拆离 `graph-three` `565.99 kB` + 流式 Markdown 有界引用对齐缓存 + 图表 `useChartResizeObserver`、`O2` 观测台 `leading+trailing` 异步合并刷盘 + Bridge `NebulaRetriever` 池化并发 Session、`O3` 抽离 `TutorPromptContextAssembler` 与两个助教 composable、`O4` 离线黄金基准扩至 **10 套 78 例**、`O5` Windows 精准热重打包重启脚本 `scripts/rebuild-backend.ps1`）与 5 项软工特色新功能（`F-New-1` 工作区 `.mmd` 建模语义诊断、`F-New-2` 代码坏味道走查诊所与反事实重构 Diff、`F-New-3` 三阶渐隐式样例减负实训、`F-New-4` 教师端班级共性迷思热力叠加与一键干预、`F-New-5` AI 助教反事实边界追问微挑战）；
    - 最新全量实测：后端 **`786/786`**（`learning-common` **`49`** / `learning-service` **`362`** / `ai-service` **`362`** / `learning-gateway` **`13`**）、Python Bridge **`57/57`**、前端 Vitest **`148 文件 / 724 用例`**（全量修复 2 处后复跑 `29/29` 定向守卫与 `TeachingDashboardView.test.ts` `6/6` 全绿）、`scan-vue-classes` **`118` 文件 / `6,149` 用法 / `0 missing classes`**、`!important` **`0` 命中**、`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`667.60 kB`**，`GraphView`/`MasteryMapView` 异步拆分 `graph-three` **`565.99 kB`**）、Playwright 双视口 **`256/256`**（0 横向溢出 / 0 `pageerror`）、双环境 Compose `config --quiet` 与 `scripts/rebuild-backend.ps1 -DryRun` 均退出码 **`0`**、Flyway 严格 **`24`** 脚本（V24）。
  - **2026-12-30 第十二阶段：全栈加固闭环、包体积瘦身与软件工程 V 模型综合实训工坊（`feat/stage12-hardening-closure-vmodel`，V24 零迁移）**：
    - 归档 **5 篇** arXiv 公开 PDF 至上级 `主要参考文献/`（`2505.09830`、`2510.03641`、`2507.15157`、`2509.05995`、`2401.12125`，均校验 `%PDF-` 且 `> 50 KB`）并撰写 `第十二阶段_软件工程V模型全周期实训与系统加固参考文献映射导读.md`；
    - 严格维持 **0 新增 Flyway 迁移（24 脚本 / V24）**、单键 Redis ACL 白名单（将 `pedagogyLabs` 合入单键 `slp:as:obs:overview` 兼容快照）与物理隔离红线，落地：后端/Bridge 并发与安全加固（`NebulaRetriever` 写锁+信号量+防连坐、`scoring.py` 双检锁、有界 LRU、`FadedWorkedExampleSynthesizer` 防剧透、网关按已鉴权 `userId` 分桶限流、2B 快速档与 `512m` 舱壁收紧、观测快照与后审计协作者拆分）；前端第 10–11 阶段缺陷修复与整合（`FadedWorkedExampleModal` 弹窗壳、`TeacherQaCopilotBar` 切单防串稿、`TeachingMisconceptionOverlayPanel` 真实先修边与 `knowledgePointId` 绑定、`ConceptMapBuilderPanel` 节点直连、空态 UML 模板直测、`CommandPalette` 与首页四步闭环导览）；**前端瘦身**（彻底移除 `element-plus` 依赖与 CSS、`@antv/g6` 2D 动态导入、`MermaidDiagram` 模块级单例与重面板异步拆分）；以及 **软件工程 V 模型全周期实训工坊**（N1 黑盒 EP/BVA 测试台、N2 SRS/User Story 歧义诊所、N3 图谱驱动分层 Parsons 流程拼装题）与 **13 套件 `96` 例黄金基准（`2026.6-Golden-96`，0 Token）**；
    - 最新全量实测：后端四模块（Temurin JDK `21.0.13+9`）**`806/806 passed`**（`learning-common` **`61`** / `learning-service` **`363`** / `ai-service` **`368`** / `learning-gateway` **`14`**，0 失败 / 0 错误 / 0 跳过）、Python Bridge **`61/61 OK`**（`5.571s`）、前端 Vitest **`149 文件 / 728 用例 passed`**、`scan-vue-classes` **`122` 文件 / `6,344` 用法 / `0 missing classes`**、`!important` **`0` 命中**、`npm run build` **`0 error / 0 chunk warning`**（`2.97s`，`element-plus` chunk 彻底归零、`SeLifecycleStudioPanel` 独立懒加载 `24.78 kB`、`charts` chunk `667.60 kB`）、Playwright 双视口 **`258/258 passed`**（0 横向溢出 / 0 `pageerror`，抽检后已清空 `.ui-visual-review`）、双环境 Compose `config --quiet` 均退出码 **`0`**、Flyway 严格 **`24`** 脚本（V24）。
- **后端 Maven 四模块全量测试**（Temurin JDK `21.0.13+9`：`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`）：**674/674 passed**（`learning-common` **19**、`learning-service` **340**、`ai-service` **302**、`learning-gateway` **13**；0 失败 / 0 错误 / 0 跳过；含 `AiStreamConfigurationTest`、`QuizDiagnosisServiceTest` 未作答 `403`、`AgentObservabilityStoreTest` 首读失败保护、`SessionWorkspaceFileServiceTest` `.ctx_offload` 隔离、`AgentRunCheckpointAndSteerTest` 首帧失败零僵尸流与 `GatewayFiltersTest` `/api/auth/logout` 放行）。
- **Python Knowledge Bridge 单元测试**（`.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`）：**42/42 passed**（`7.542s`，`OK`；含 `lifespan` 预热任务取消追踪、`/health` 脱敏防泄露、`bytearray` 流式上传、`broken pipe`/`eof`/`socket` 重连与按 `space_id` 分锁防全图 RPC 阻塞）。
- **前端单元测试**（`cd frontend; npx vitest run --maxWorkers=2`）：**139 文件 / 668 用例 passed**（0 失败，含 `P0-07`~`P0-10`、`P1-11`/`P1-12` 回归用例、`design-system-contract` 与 `compliance-guard` 全绿）。
- **静态规范、包体积与生产构建**：`node scripts/scan-vue-classes.mjs --check` **102 文件 / 5,401 处类名 / 429 全局类 / 0 missing classes**；`git grep -n "!important" frontend/src/` **0 命中**；全站 102 个 `.vue` `<style>` **0 `#hex`** / **0 `transition: all`** / **0 `v-html`**；`npm run build` **0 error / 0 chunk warning**（`3.10s`），`echarts/core` 按需引入后 **`charts` chunk 从 `1,117.02 kB` 降至 `638.49 kB`（gzip `214.04 kB`，`-42.8%`）**。
- **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`）**242/242 场景 passed**（0 横向溢出，实测 `1280×800` `/tutor` 顶栏单行 `<= 52px`、工作区抽屉 `Tab` 焦点不逃逸、热力矩阵非零单元格透明度 `<= 48%`；目视抽检后已彻底清空 `.ui-visual-review`）；历史多视口双主题巡检 24 条核心路由 **`72/72 ISSUES=0`**。
- **真机全栈端到端与离线降级实测**：`slp-nebula` Linux 命名卷 4 容器启动 **`24.15s`**（停服后 Bridge 诚实返回 HTTP **`503`**）；新版 Bridge `/health` 返回 `{"status":"UP","nebulaConfigured":true,"scoringModelConfigured":true}`；`Space 3`（黑盒测试）冷检索 **`7.56s`** / 热检索 **`280ms`**（`6` 条三元组）；经 `gateway:8080` 执行 `scripts/smoke-test.ps1` **`18/18 PASS`**（`2.57s`，临时账号已清零）；`scripts/backup-mysql.ps1` 零报错导出 `1.51 MB`（`1.04s`）并通过 SHA256 `-DryRun` 校验。
- **容器编排、Nginx 与数据库基线**：`deploy/compose.server.yml`、`deploy/compose.intranet.yml` 与 `.env.*.example` 均通过 `docker compose config --quiet`（exit `0`）；Flyway 迁移严格维持 **24** 个脚本（**V24**，兼容 MySQL 8 `ONLY_FULL_GROUP_BY` 与 H2 MySQL 模式）。
- **真实 MySQL 8 + Space 3 全栈增量联调**：已实机完成 Flyway V24 迁移（`success=1`，保留并停用原 `SE-2026-FALL`；V23 软件工程版代码与完整 SQL 备份已推送远程归档分支 `archive/software-engineering-v23` 及标签 `v23-software-engineering`）、9 门中文课程 / 36 节 / 43 题生效、`GET /api/knowledge/graph` 实时返回图空间 3 与中文 `subjectName`，且图空间 1/2 保持完好。
- **服务器部署与技术文档指引**：详见 [`../服务器部署相关/服务器部署README.md`](../服务器部署相关/服务器部署README.md)、[`docs/superpowers/specs/2026-12-24-evidence-adaptive-pedagogical-dialogue-design.md`](docs/superpowers/specs/2026-12-24-evidence-adaptive-pedagogical-dialogue-design.md)、[`docs/superpowers/specs/literature-innovation-closure-design.md`](docs/superpowers/specs/literature-innovation-closure-design.md)、[`docs/superpowers/specs/agentscope-v3-platform-design.md`](docs/superpowers/specs/agentscope-v3-platform-design.md)、[`docs/superpowers/specs/agentscope-ppt-pipeline-and-workspace-design.md`](docs/superpowers/specs/agentscope-ppt-pipeline-and-workspace-design.md)、[`docs/superpowers/specs/agentscope-intent-plan-localfs-design.md`](docs/superpowers/specs/agentscope-intent-plan-localfs-design.md)、[`docs/superpowers/specs/agentscope-runtime-resilience-design.md`](docs/superpowers/specs/agentscope-runtime-resilience-design.md)、[`docs/superpowers/specs/2026-12-19-four-q1-papers-full-integration-plan.md`](docs/superpowers/specs/2026-12-19-four-q1-papers-full-integration-plan.md)、[`docs/development/edc-beko-fusion.md`](docs/development/edc-beko-fusion.md) 及仓库内 [`docs/api.md`](docs/api.md)、[`docs/test-report.md`](docs/test-report.md)、[`docs/毕业设计工程验收报告.md`](docs/毕业设计工程验收报告.md)。

---

## 五、线上 `EDC + BEKO` 协同逻辑在项目中的位置

> 本地离线抽图与核验仓库（`edc/`）与线上平台代码保持物理分离：线上侧在不改动离线 `edc/` 代码的前提下，将 **`EDC iter2` 三阶段抽取 + `Pass 1` 回收 + 轻量 `BEKO EKG` 原文逐字重定位 / 旁路溯源 + `EF-IDF` 枢纽降噪 + `rules_only` 确定性守卫** 分解落地于以下模块位置（详见设计说明 [`docs/development/edc-beko-fusion.md`](docs/development/edc-beko-fusion.md)）：

### 1. 管理端 PPT 在线建课闭环（`EDC iter2 + BEKO + rules_only` 写入链路）

| 所属服务/层 | 代码路径 | 核心类 / 方法 / 职责 |
| :--- | :--- | :--- |
| **`ai-service`（`EDC iter2` 核心抽取）** | [`backend/ai-service/.../pipeline/Iter2TripleExtractionService.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/Iter2TripleExtractionService.java) | 三阶段抽取：`Pass 1` 分片开放抽取（`splitIntoChunks` / `buildPass1SystemPrompt`）→ `Pass 2` 检索 `Space 3` 既有规范实体/谓词/三元组并标记 `EXISTS_IN_GRAPH` / `NEW`（`fetchSpace3Schema`）→ `Pass 3` 规范 Schema 精炼重抽（`buildPass3SystemPrompt`）；同时通过 `collectPass1RecoveryCandidates` 实现 `--baseline` `Pass 1` 回收（标注 `candidateStage = "PASS1_RECOVERY"` 且默认不勾选）。 |
| **`ai-service`（在线 `BEKO` 与 `rules_only`）** | [`backend/ai-service/.../pipeline/OnlineBekoAndRulesSupport.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/OnlineBekoAndRulesSupport.java) | 零额外 LLM 调用的在线双守卫：<br>1. **BEKO 原文逐字重定位（`relocateEvidence`）**：基于幻灯片正文/备注/标题按“同时逐字包含主语与宾语的最短连续原句”定位 `evidenceQuote` 与 `slideNumbers`，命中标为 `VERBATIM_MATCHED`（未逐字命中标为 `MODEL_SUMMARY` / `NONE`）；<br>2. **`rules_only` 结构守卫（`detectRuleFlags`）**：检测反自环 `POSSIBLE_IRREFLEXIVE_SELF_LOOP`、长从句主语 `POSSIBLE_CLAUSAL_SUBJECT`、`前置于` 非对称逆边冲突 `ASYMMETRIC_RELATION_CONFLICT` 与同主宾极性互斥冲突 `OPPOSITE_RELATION_CONFLICT`，命中告警自动取消默认勾选并交由教师终审。 |
| **`ai-service`（流水线编排与跨服务客户端）** | [`PptPipelineController.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineController.java)<br>[`PptPipelineOrchestrator.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineOrchestrator.java)<br>[`PptPipelineBridgeClient.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineBridgeClient.java)<br>[`PptPipelineModels.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineModels.java) | 承接 `/api/ai/admin/ppt-pipeline`（仅 `ADMIN`）上传、SSE 进度推送与审校提交编排；调用 Bridge `/internal/files/parse-pptx-slides` 解析课件、`retrieveSpace3ForAlignment` 只读对齐 `Space 3`、透传管理员 JWT 与 `X-Idempotency-Key` 调用 `learning-service` 落库；`ExtractedTripleDraft` 携带 `evidenceStatus`、`guardFlags` 与 `candidateStage`。 |
| **`learning-service`（短事务建课与受控写图）** | [`AdminPptImportController.java`](backend/learning-service/src/main/java/edu/wfust/learning/platform/pptpipeline/AdminPptImportController.java)<br>[`AdminPptImportService.java`](backend/learning-service/src/main/java/edu/wfust/learning/platform/pptpipeline/AdminPptImportService.java)<br>[`PythonGraphClient.java`](backend/learning-service/src/main/java/edu/wfust/learning/platform/knowledge/PythonGraphClient.java) | 提供 `POST /api/admin/ppt-pipeline/import-course`；使用 `TransactionTemplate` 短事务创建课程、`DRAFT` 题库与清理缓存，随后在事务外请求 Bridge `/internal/knowledge/triples/upsert` 受控写入 `Space 3`（图谱离线时保留课程并返回 `DEGRADED_EXPORT_PENDING`）。 |
| **`python-knowledge-bridge`（解析、写入白名单与运行时溯源持久化）** | [`python-knowledge-bridge/app.py`](python-knowledge-bridge/app.py)<br>[`python-knowledge-bridge/service.py`](python-knowledge-bridge/service.py)<br>[`python-knowledge-bridge/config.py`](python-knowledge-bridge/config.py)<br>[`python-knowledge-bridge/provenance_index.py`](python-knowledge-bridge/provenance_index.py) | `/internal/files/parse-pptx-slides` 与 `/internal/knowledge/triples/upsert` 强制校验 `X-Internal-Token`；`upsert_triples` 锁定可写白名单 `WRITABLE_GRAPH_SPACES = {3}`（`spaceId=1/2` 拒绝写入）；`ProvenanceIndex.register_entries` 将运行时新增三元组的课件出处与逐字依据原子持久化至 `space3_runtime_provenance.json`（可通过 `PROVENANCE_RUNTIME_SPACE3_PATH` 配置）。 |
| **`frontend`（管理员 HITL 可视化审校）** | [`frontend/src/views/AdminPptPipelineView.vue`](frontend/src/views/AdminPptPipelineView.vue) | 展示 `VERBATIM_MATCHED` 原文逐字依据徽章、`PASS1_RECOVERY` 回收标识及 `ruleFlagLabel` 规则告警标签，默认仅勾选安全且未在库的新三元组，经管理员编辑筛选后方可提交入库。 |

### 2. 在线问答检索与图谱探索闭环（`BEKO EKG 溯源` 与 `EF-IDF` 枢纽降噪）

| 所属服务/层 | 代码路径 | 核心实现与功能 |
| :--- | :--- | :--- |
| **`python-knowledge-bridge`（EKG 旁路溯源索引）** | [`python-knowledge-bridge/provenance_index.py`](python-knowledge-bridge/provenance_index.py)<br>[`nebula/build_space3_triples.py`](python-knowledge-bridge/nebula/build_space3_triples.py)<br>[`nebula/export_provenance_sidecar.py`](python-knowledge-bridge/nebula/export_provenance_sidecar.py) | `ProvenanceIndex.lookup` 按 `space_id=2/3` 返回 `sourceDocument`、`section`、`slideNumbers`、`evidenceQuote`、`qualifiers`、`subjectId`/`subjectName`（对应 [`space2_provenance.json`](python-knowledge-bridge/nebula/space2_provenance.json) 与 [`space3_provenance.json`](python-knowledge-bridge/nebula/space3_provenance.json) + 运行时增量文件），并在 `space_id=1` 与 `topK=0` 消融模式下严格省略。 |
| **`ai-service`（二跳扩搜 `EF-IDF` 降噪）** | [`KnowledgeRetrievalEnhancer.java`](backend/ai-service/src/main/java/edu/wfust/learning/ai/KnowledgeRetrievalEnhancer.java) | `discoverBridgeEntities` 基于一跳局部频次计算 `BEKO` 风格逆频度权重 `idf`，并对 `GENERIC_OUTLINE_ENTITIES` 中 `Space 3` 九大学科 44 个通用枢纽实体及目录容器施加降权惩罚，抑制二跳扩搜噪音。 |
| **`frontend`（桥梁路径优选与证据渲染）** | [`frontend/src/domain/graphAlgorithms.ts`](frontend/src/domain/graphAlgorithms.ts)<br>[`GraphEvidenceDrawer.vue`](frontend/src/components/GraphEvidenceDrawer.vue)<br>[`CitationInlinePopover.vue`](frontend/src/components/CitationInlinePopover.vue)<br>[`TutorAnswerCard.vue`](frontend/src/components/TutorAnswerCard.vue) | `findEntityBridgePath` 与 `selectSpecificNeighborsForExpansion` 按 `BEKO 4.2.1` `EF-IDF` 公式 $\ln((|V|+1)/(\deg(e)+1))+1$ 与 `GENERIC_HUB_ENTITIES` 降权优选最短桥梁路径与 2 跳扩展邻居；前端抽屉、气泡与问答卡片展示课件页码、小节与逐字原文证据句。 |
