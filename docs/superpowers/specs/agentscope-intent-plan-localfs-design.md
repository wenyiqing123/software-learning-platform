# 基于 AgentScope Java 2.0.5 的混合意图路由、Plan-and-Execute 规划与本机学习目录协作架构设计

> **状态**：待审阅（模式 A：架构设计审批制 — 审批通过前不切分支、不修改任何业务源码）  
> **基准基线**：`master` @ `9d35cf7`（包含 `e2bb48c` 以来全部工作区、部署与 UI 演进提交），Flyway `V24`（严格维持 24 个 SQL 迁移脚本），外部 `Mecha-QA` / `edc` / NebulaGraph `space_id=1,2` 只读边界锁定  
> **技术栈**：Java 21 + Spring Boot 3 + `io.agentscope:2.0.5` + Spring Cloud Gateway + Python FastAPI (`python-knowledge-bridge`) + NebulaGraph + MySQL 8 + Redis 6/7 (ACL) + Vue 3 + TypeScript + Browser File System Access API

---

## 1. 设计目标、既有底座复用与不可逾越红线

### 1.1 本次增量建设的三大能力目标
在不重构既有 AgentScope Java 2.0.5 底座的前提下，于 AI 学习助教（`/tutor`）及管理端智能体观测台增量落地三项端到端能力：
1. **混合意图识别与动态工具裁剪（Hybrid Intent Router + `/` 斜杠指令）**：通过“显式 `/` 指令 → L1 确定性规则层 → L2 轻量结构化模型兜底”三级路由识别 6 类学习意图，为单次 `TutorCoordinator` 运行按需装配 Tool Group，减少无关工具 Schema 暴露与推理延迟，并在 `/tutor` 提供轻量 `/` 斜杠指令菜单与可追溯意图徽章（支持一键纠偏重跑）。
2. **Plan-and-Execute 可视化多步学习规划器（`TutorPlanAndExecuteService`）**：在复合学习目标（如“诊断薄弱点 + 检索图谱 + 整理讲义/创建闪卡”）或显式触发 `/plan` 时，先生成 `2~4` 步确定性约束计划，逐步编排既有的 `AgentFanoutExecutor`、`LearnerContextAnalyst`、`GraphEvidenceCoach`、`WorkspaceFileTools` 与 `TutorWriteProposalTools`，并通过实时 SSE 事件驱动回答顶部进度条渲染；简单单步问答继续走低延迟直连 ReAct。
3. **浏览器原生本机学习目录挂载与 HITL Diff 直写本机（File System Access API）**：严格只在前端通过 `window.showDirectoryPicker()` 访问学生明确授权的单个本地学习文件夹，支持勾选白名单文件（`.md`/`.mmd`/`.csv`/`.txt`，`<= 256 KB`）经服务端 `nonce` 定界符隔离后送入 AI 对照图谱审阅，并将 AI 修订产物与本地原文件计算行级 Unified Diff，强制经学生点击「确认写入本机」审批后再落盘；不支持环境与非安全上下文自动静默降级为服务端工作区下载。

---

### 1.2 既有底座精确复用清单（严禁推倒重写）

| 模块 | 直接复用的既有类 / 组件 | 本次增量扩展方式 |
|---|---|---|
| `ai-service` 编排与并行 | `TutorAgentOrchestrator`, `ComplexLearningQueryClassifier`, `AgentFanoutExecutor`, `AgentScopeModelFactory`, `AgentScopeProperties` | 将 `ComplexLearningQueryClassifier` 整合进 `HybridTutorIntentRouter`（开关可退回原链路）；保持 `DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)`；复用 `AgentFanoutExecutor` 执行计划中的 `FANOUT_DUAL` 步骤 |
| `ai-service` 会话与安全 | `AclSafeRedisAgentStateStore`, `BoundedInMemoryAgentStateStore`, `AgentStateSanitizer`, `InputGuardAndBudgetMiddleware`, `AttachmentPromptSupport`, `EvidenceAndAntiCheatMiddleware` | `AttachmentPromptSupport` 新增本地文件受控定界构造（随机 `nonce`）；`AgentStateSanitizer` 强制折叠/剥离历史 `local_workspace` 正文防入库；复用 `slp:as:*` ACL 规范 |
| `ai-service` 权限与观测 | `ThreeStateToolPermissionMiddleware`, `TraceAndMetricsMiddleware`, `ContextCompactionMiddleware`, `HitlProposalService`, `AgentObservabilityStore`, `AgentObservabilityModels` | `ThreeStateToolPermissionMiddleware` 叠加当轮裁剪工具的运行时拒绝兜底；`AgentObservabilityStore` 扩展脱敏意图与计划统计指标（兼容旧版 Redis 快照反序列化） |
| `ai-service` 沙箱与协议 | `SessionWorkspaceFileService`, `WorkspaceFileTools`, `WorkspaceController`, `WorkspaceDiffGenerator`, `AnswerRequest`, `AnswerResponse`, `AnswerStreamSession`, `AnswerService` | `AnswerRequest` 新增可选 `intentHint` 与 `localFiles`（保留全部重载构造）；`AnswerStreamSession` 增量发送 `intent_routed`、`plan_created`、`plan_step_updated`；无工具模型降级同步兼容 `localFiles` 与讲义写出 |
| `frontend` `/tutor` 与管理端 | `TutorView.vue`, `TutorComposer.vue`, `TutorAgentTracePanel.vue`, `TutorAnswerCard.vue`, `TutorMessageList.vue`, `TutorWorkspaceDrawer.vue`, `TutorAvatarStage.vue`, `AdminAgentObservabilityView.vue`, `api/tutor.ts`, `api/types.ts`, `domain/tutorChat.ts`, `state/session.ts` | 新增 `useLocalDirectoryWorkspace.ts` 与 `localDiff.ts`；在现有 `TutorWorkspaceDrawer.vue` 内增量融入本机目录挂载与 HITL Diff 确认写盘（**不新增第二个右侧抽屉**，保留 IDE 左右分栏与数字人避让）；扩展观测台意图/计划卡片 |

---

### 1.3 必须死守的红线约束

1. **本机磁盘边界红线（前后端物理隔离）**：
   - Java 后端**绝不**接收客户端本地绝对路径、绝不读写服务器宿主任意目录，仍严格锁定 `{workspaceBaseDir}/{userId}/{sessionId}/`。
   - 浏览器端 `useLocalDirectoryWorkspace` 仅操作学生主动授权的单个顶层文件夹句柄（`FileSystemDirectoryHandle`），严禁递归扫描隐藏目录（`.git` 等），强制校验证书安全后缀（仅 `.md`、`.mmd`、`.csv`、`.txt`）、单文件 `<= 256 KB`（`262,144` 字节）及安全文件名正则（禁止 `..`、`/`、`\`、控制字符）。
   - **HITL 本机写盘强制确认**：任何 AI 产出写回本机硬盘前，必须先展示目标文件名（新建 vs 覆盖）及行级 Unified Diff，经用户点击「确认写入本机」后方可写入。
   - **切换账号立即清零**：目录句柄与本地文件内容仅存内存响应式状态（严禁写入 `localStorage`/`IndexedDB`），监听 `session:changed` 事件即时清空句柄、文件列表与待确认队列。
2. **科研隔离、防作弊与提示词零泄露**：
   - `/api/ai/compare` 与 `/api/ai/compare/qwen-matrix` 实验对照链路继续 **100% 物理隔离**，不走路由器、规划器与 AgentScope。
   - 严禁将 `DIRECT` / `TRIPLES` / `RANKED` 选择器引回 `/tutor` 日常界面。
   - 所有新增路由器提示词、规划器提示词、意图理由、计划步骤摘要、`AnswerResponse` 与观测台快照均通过 `EvidenceAndAntiCheatMiddleware.scrubModelOutput(...)` 清洗，绝不泄露后台证据约束正文或未作答题目 `answer_json` / 标准解析。
   - **保留 V19 与离线降级语义**：`localFiles` 挂载时**不跳过** `probeInitialKnowledge`（区别于纯图片/大附件）；NebulaGraph 在线 0 三元组保持返回 `triples: []` 保障 V19 自动转交教师；NebulaGraph / Python Bridge 离线继续透出 `503` 诚实降级。
3. **Redis ACL、数据库与工程门禁**：
   - **0 新增 Flyway 迁移（维持 24 个脚本 / V24）**。
   - 不新增违禁 Redis 命令（全仓继续仅用单键 `GET` / `SET EX` / `SET NX EX` / `DEL` / `PING`，严禁 `MGET`/`SCAN`/`KEYS`/`EVAL`/`HSET`）。
   - 保持学术合规口径（确定性规则，全仓保持时间衰减半衰期口径、零机器学习知识追踪宣称）；前端严格保持 `0 !important`、`0 missing classes`、`0 chunk warning`、零原生 `v-html`、浅色/暗黑双主题一致。

---

## 2. 总体架构与请求生命周期

```mermaid
flowchart TB
    subgraph FE["Vue 3 前端 (/tutor & 管理端)"]
        Comp["TutorComposer<br/>/ 斜杠指令 + 本机引用标签"]
        Drawer["TutorWorkspaceDrawer<br/>服务端沙箱 + 本机目录挂载 + HITL Diff 直写"]
        TraceUI["TutorAgentTracePanel & TutorAnswerCard<br/>意图徽章 + 切换意图重跑 + Plan 进度条"]
        LocalFS[("Browser File System Access API<br/>仅内存句柄 · session:changed 清空")]
    end

    subgraph AI["ai-service :8082 (AgentScope Java 2.0.5)"]
        Probe["probeInitialKnowledge<br/>(前置 Nebula/Bridge 探针 · 503/V19 守护)"]
        Router["HybridTutorIntentRouter<br/>Stage0 显式 -> L1 规则 -> L2 轻量模型(4s) -> Fallback"]
        Pruner["Dynamic Tool Pruning<br/>按意图构造 Coordinator ToolGroups + 运行时 DENY 屏障"]
        PlanExec["TutorPlanAndExecuteService<br/>2~4 步计划 (RULE / LLM 5s)"]
        Fanout["AgentFanoutExecutor (Mono.zip)"]
        Coord["TutorCoordinator + SubAgents"]
        Obs["AgentObservabilityStore<br/>(slp:as:obs:overview GET/SET EX)"]
    end

    Comp -->|intentHint + localFiles| Probe
    Drawer <-->|选文件/HITL Diff写盘| LocalFS
    Probe -->|在线| Router
    Router -->|intent_routed| TraceUI
    Router -->|复合目标 /plan| PlanExec
    Router -->|单步常规意图| Pruner
    PlanExec -->|plan_created / plan_step_updated| TraceUI
    PlanExec --> Fanout --> Pruner --> Coord
    Coord -->|workspace_file_updated / delta / done| Drawer
    Coord --> Obs
```

### 2.1 `localFiles` 独立字段设计取舍（关键架构决策）
- **问题**：既有的 `AnswerRequest.attachments` 在 `TutorAgentOrchestrator.probeInitialKnowledge(...)` 中会跳过知识图谱初检（`if (request.hasAttachments()) return null`），而「本机学习文档对照图谱核查（`LOCAL_FILE_INSPECT`）」恰恰依赖初始图谱探针与 `V19 / 503` 语义。
- **取舍**：在 `AnswerRequest` 新增独立字段 `localFiles`（上限 3 份）而非复用 `attachments`：
  1. `probeInitialKnowledge(request)` 继续基于 `request.effectiveQuestion()` 执行图谱初检（即使带了本机文件，仍保证 `503` 快速失败与真实 `allowedTriples` 注入）；
  2. 新增 `AttachmentPromptSupport.prepareLocalFilesForAgent(List<LocalFileContextInput>)`，复用同一套 `SecureRandom` 16 进制 `nonce` 生成 `<untrusted_attachment_content source="local_workspace" nonce="...">...</untrusted_attachment_content>`，总字符上限独立控制（`3600` 字符按文件公平切分），并将闭合标签中和防注入；
  3. 同步扩展 `AgentStateSanitizer`：凡 `role == USER` 且带 `<untrusted_attachment_content ...>` 的消息在写入 `AclSafeRedisAgentStateStore` 前被强制折叠或替换为 `[已省略历史本机文件上下文：<filename>]`，确保完整本机文档原文**永不落入 Redis**；
  4. `attachments.size() + localFiles.size() <= 5` 总载荷门限保护单轮上下文。

---

## 3. 能力一：混合意图识别与动态工具裁剪（`HybridTutorIntentRouter`）

### 3.1 6 类教学意图与动态工具集裁剪映射

系统总控 `TutorCoordinator` 全量可选工具共 **10** 个工具描述符，划分为 4 个逻辑 Tool Group：
- **`GRAPH_EVIDENCE`（1 个子智能体入口 -> 3 个底工具）**：`call_graph_evidence_coach`（内部含 `retrieve_course_knowledge_graph`、`get_prerequisite_path`、`get_published_micro_lesson`）
- **`LEARNER_CONTEXT`（1 个子智能体入口 -> 6 个底工具）**：`call_learner_context_analyst`（内部含 `get_student_mastery_map`、`get_cognitive_learning_pathway`、`get_wrong_book_summary`、`get_due_spaced_reviews`、`get_today_study_plan`、`get_learning_recommendations`）
- **`WORKSPACE_FILE`（4 个工作区工具）**：`workspace_write_file`、`workspace_patch_file`、`workspace_read_file`、`workspace_list_files`
- **`HITL_WRITE`（4 个学习闭环写提案工具）**：`propose_create_learning_note`、`propose_create_flashcard`、`propose_add_study_plan_item`、`propose_schedule_wrong_review`

| 意图枚举 (`TutorIntent`) | 中文标签 | `/` 指令 (`intentHint`) | L1 确定性命中规则（优先级由高到低） | 挂载 Tool Groups | 裁剪工具数 (`pruned/10`) | 编排增强策略 |
|---|---|---|---|---|---|---|
| `LOCAL_FILE_INSPECT` | `本机文档审阅与修订` | `/diff` | 携带非空 `localFiles[]`，或显式 `/diff` | `GRAPH_EVIDENCE`, `WORKSPACE_FILE` | **5**（裁 `LEARNER_CONTEXT` + `HITL_WRITE`） | 注入 `nonce` 本机文档定界提示 + 指引同名写工作区产出 Unified Diff 供本机确认写回 |
| `DIAGNOSIS_AND_PLAN` | `学情诊断与学习规划` | `/diag`、`/plan` | 显式 `/diag`/`/plan`；或命中学习规划/补救/诊断；或同时命中「个人学情词」与「图谱词」（原 `ComplexLearningQueryClassifier` 条件） | 基础：`LEARNER_CONTEXT`, `GRAPH_EVIDENCE`；复合 Plan 时按步按需叠加 `WORKSPACE_FILE` / `HITL_WRITE` | **0–8**（纯诊断裁剪 **8** 个） | 自动启用 `AgentFanoutExecutor` 并行分支；命中复合目标或 `/plan` 时触发 Plan-and-Execute |
| `STUDY_ACTION_HITL` | `学习闭环行动确认` | `/action` | 明确含“记笔记/保存笔记/加闪卡/创建闪卡/加入今日计划/安排错题复习”等业务写库动词（排除工作区文件导出） | `HITL_WRITE`, `LEARNER_CONTEXT`, `GRAPH_EVIDENCE` | **4**（裁 `WORKSPACE_FILE`） | 先向学情工具核验真实 `knowledgePointId`/`wrongQuestionId` 再生成 `TutorHitlProposalCard` |
| `DOC_AUTHORING` | `学习文档生成与修订` | `/doc` | 命中 `WorkspaceArtifactIntent.detect(...)`，或含“导出/生成/整理/修订 + `.md`/`.mmd`/`.csv`/讲义/架构图/流程图/复习清单/工作区” | `WORKSPACE_FILE`, `GRAPH_EVIDENCE`（若同时命中个人错题/薄弱点词则升级 `requiresPlan=true` 并叠加 `LEARNER_CONTEXT`） | **5**（裁 `LEARNER_CONTEXT` + `HITL_WRITE`） | 优先输出结构化文档写入会话工作区，并推送 `workspace_file_updated` |
| `SOCRATIC_OR_FEYNMAN` | `苏格拉底启发与费曼引导` | `/socratic`、`/feynman` | 前端开启 `socraticMode=true`（且未显式指定 `/doc`/`/diff`/`/action`/`/plan`），或提问含“苏格拉底/反问我/考考我/费曼自检” | `GRAPH_EVIDENCE`, `LEARNER_CONTEXT` | **8**（裁 `WORKSPACE_FILE` + `HITL_WRITE`） | 强制注入苏格拉底渐进引导 Prompt；若显含“费曼自检”则附带引导切至费曼标签页建议 |
| `CONCEPT_QA` | `概念辨析与图谱溯源` | `/qa` | 命中定义/区别/原理/概念/举例/解释词且未命中其他维度的单步问答（或默认兜底） | `GRAPH_EVIDENCE` | **9**（裁 `LEARNER_CONTEXT` + `WORKSPACE_FILE` + `HITL_WRITE`） | 低延迟单协调者 + 真实图谱 `[k]` 溯源，显著减少 Prompt Token 与无关工具误调 |

> **动态裁剪实现机制取舍**：采用 **每请求按意图构造精简 `Toolkit` + `ThreeStateToolPermissionMiddleware` 显式追加当轮被裁剪工具 `DENY` 规则** 双保险，而不依赖单实例可变 `Toolkit.setActiveGroups` 共享状态：
> 1. 大模型 `ToolSchema` 载荷中彻底剔除未启用 Group 的 JSON Schema，直接降低 Token 与 DeepSeek 工具选择干扰；
> 2. 与并发多学生请求 100% 线程隔离，无状态串扰风险；
> 3. `ThreeStateToolPermissionMiddleware` 若捕获模型幻觉调用到本轮未激活工具名称，在受管 ReAct 周期内由 `PermissionEngine` 统一返回 `ToolResultState.DENIED`，维持 `tool_call_id` 配对不断裂。

### 3.2 三级路由决策流与 L2 轻量模型分类器设计

1. **Stage 0（`EXPLICIT`，置信度 `1.0`，`0ms`）**：解析 `AnswerRequest.intentHint`；别名映射大小写不敏感（`doc`、`diff`/`local`、`diag`、`plan`、`action`、`socratic`/`feynman`、`qa`）。
2. **Stage L1（`RULE`，`0ms`，零 Token 消耗）**：按表 3.1 优先级匹配确定性规则与组合信号评分：
   - 命中单一清晰规则（`confidence >= properties.getIntentRouter().getL1ConfidenceThreshold()`，默认 `0.75`）立即返回，**不触发 L2 模型调用**；
   - 当同时命中 2 个以上独立动作维度的复合目标（如“`薄弱点/错题` + `图谱` + `讲义/闪卡/计划`”，或显含 `先...再.../并...` 时序连接词）时，直接判定 `intent = DIAGNOSIS_AND_PLAN` 且 **`requiresPlan = true`**。
3. **Stage L2（`LLM`，预算 `<= 4s`，`maxTokens <= 180`，温度 `0.0`）**：
   - 仅当 L1 未达阈值（`confidence < 0.75`）、`llmFallbackEnabled=true`、模型已配置、未熔断工具不支持标记、且提问长度 `>= 4` 时触发；
   - 使用 `AgentScopeModelFactory.createStructuredModel(false, 180)`（继承 `DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)`），经 `PptJsonSupport.parseModelJson` 剥离 `<think>` 与代码围栏并解析：
   ```json
   {
     "type": "object",
     "additionalProperties": false,
     "required": ["intent", "confidence", "requiresPlan", "reason"],
     "properties": {
       "intent": {
         "type": "string",
         "enum": ["CONCEPT_QA", "DOC_AUTHORING", "LOCAL_FILE_INSPECT", "DIAGNOSIS_AND_PLAN", "STUDY_ACTION_HITL", "SOCRATIC_OR_FEYNMAN"]
       },
       "confidence": { "type": "number", "minimum": 0.0, "maximum": 1.0 },
       "requiresPlan": { "type": "boolean" },
       "reason": { "type": "string", "maxLength": 60 }
     }
   }
   ```
4. **Stage Fallback（`FALLBACK`，置信度 `0.50`）**：L2 超时（`> 4s`）、异常或输出非法 JSON 时，静默降级回 `CONCEPT_QA`（若 L1 有弱学情词命中则降级为 `DIAGNOSIS_AND_PLAN`），绝不阻断学生问答。

### 3.3 `/` 斜杠技能指令菜单（`TutorComposer.vue`）
- 当用户在 `TutorComposer` 输入框键入以 `/` 开头且光标位于指令片段内（或输入 `/` 后未含换行/多句）时，自动浮出无模态键盘可选技能菜单（`role="listbox"`）：
  - `/doc` — **生成学习讲义**（`DOC_AUTHORING`：整理 Markdown 讲义、Mermaid 架构图或 CSV 复习清单写入工作区）
  - `/diff` — **审阅修订本机文件**（`LOCAL_FILE_INSPECT`：对照知识图谱检查已挂载或上传文档并输出 Diff）
  - `/diag` — **学情诊断查证**（`DIAGNOSIS_AND_PLAN`：并行读取掌握度、错题本、先修路径与图谱依据）
  - `/plan` — **多步学习规划**（`DIAGNOSIS_AND_PLAN` + `plan`：拆解 2~4 步先查后练/产物生成计划）
  - `/action` — **沉淀闭环行动**（`STUDY_ACTION_HITL`：发起笔记、闪卡、今日计划或错题复习待确认卡片）
  - `/socratic` — **苏格拉底引导**（`SOCRATIC_OR_FEYNMAN`：渐进反问启发推导）
- 支持 `ArrowUp` / `ArrowDown` / `Enter`（或点击）选中指令：绑定当前轮次的显式 `intentHint` 胶囊（可随时点 `×` 取消恢复自动识别），并保留或补全简洁输入前缀；`Esc` 或继续输入常规文本自动关闭菜单。

---

## 4. 能力二：Plan-and-Execute 可视化多步学习规划器

### 4.1 触发决策与与 ReAct / Fanout 的融合方式
为避免简单问答增加无效延迟，仅当满足以下任一条件时由 `TutorPlanAndExecuteService` 接管执行：
1. 显式指令 `/plan`（`intentHint = "plan"`）；
2. `HybridTutorIntentRouter` 判定 `requiresPlan == true`（复合目标：同时涉及「个人学情/图谱检索」与「工作区产物写入或 HITL 行动沉淀」）；
3. 用户明确请求多阶段学习任务（且 `agentscope.planner.enabled=true`，非 `QaMode.DIRECT`，且模型支持工具调用）。

### 4.2 Plan-and-Execute JSON Schema 与超时预算

```java
public record ExecutionPlanStep(
        String stepId,          // "step-1" .. "step-4"
        int order,              // 1..4
        String title,           // 不超过 40 字的中文步骤标题
        String targetGroup,     // FANOUT_DUAL | LEARNER_CONTEXT | GRAPH_EVIDENCE | WORKSPACE_FILE | HITL_WRITE | SYNTHESIZE
        String objective,       // 给执行层的脱敏子目标（不暴露前端或固定提示词）
        String status,          // PENDING | RUNNING | COMPLETED | SKIPPED | FAILED
        Long durationMs,        // 执行耗时（ms）
        String summary          // 脱敏结果摘要（<= 120 字）
) {}
```

**Planner 生成阶段约束与预算**：
- **`plannerMode = RULE`（默认优先，`< 5ms`）**：针对高频复合模式提供 3 组确定性高可靠规划模板：
  1. *诊断 + 产物模板*：`[step-1 FANOUT_DUAL: 并行读取个人学情与图谱证据] -> [step-2 WORKSPACE_FILE: 整理并生成学习产物写入工作区] -> [step-3 SYNTHESIZE: 汇总薄弱点解析与复习建议]`；
  2. *诊断 + 闭环行动模板*：`[step-1 FANOUT_DUAL: 并行读取薄弱点 ID 与图谱依据] -> [step-2 HITL_WRITE: 生成笔记/闪卡/计划待确认卡片] -> [step-3 SYNTHESIZE: 输出执行清单与确认引导]`；
  3. *全闭环 /plan 模板*：`[step-1 FANOUT_DUAL: 并行核查个人掌握度与课程图谱] -> [step-2 WORKSPACE_FILE: 产出可下载专项讲义] -> [step-3 HITL_WRITE: 生成巩固行动提案卡片] -> [step-4 SYNTHESIZE: 汇总学习路径与复盘结论]`。
- **`plannerMode = LLM`（超时预算 `<= 5s`，`maxTokens = 360`）**：当需求不属于上述标准模板（如 `/plan` 携带自定义多目标）时，调用轻量模型输出 2–4 步 JSON（Schema 强制 `steps.size() in [2, 4]` 且 `targetGroup` 必须在允许枚举集内），解析或超时失败立即无感降级为最匹配的确定性模板，绝不报错中断。

### 4.3 分步调度与流式合成时序

```mermaid
sequenceDiagram
    actor U as 学生 (/tutor)
    participant Orch as TutorAgentOrchestrator
    participant PE as TutorPlanAndExecuteService
    participant Fan as AgentFanoutExecutor
    participant Coord as TutorCoordinator (Streaming)

    U->>Orch: 发送复合学习问题 (/plan 或多目标)
    Orch->>PE: buildPlan(route, reqCtx)
    PE-->>U: SSE plan_created (steps: PENDING[])
    loop 前置查证类步骤 (FANOUT_DUAL / LEARNER_CONTEXT / GRAPH_EVIDENCE)
        PE-->>U: SSE plan_step_updated (step-1: RUNNING)
        PE->>Fan: 并行执行学情专员 + 图谱专员 (分支超时 15s)
        alt Bridge / Nebula 离线 (503)
            Fan--xU: step-1 FAILED -> 立即透出 503 诚实降级
        else 正常返回（含 0 三元组）
            Fan-->>PE: 更新 reqCtx 真实三元组 + 学情诊断摘要
            PE-->>U: SSE plan_step_updated (step-1: COMPLETED, durationMs)
        end
    end
    Note over PE,Coord: 将已验证的步骤事实写入结构化执行上下文，<br/>只保留剩余 deliverable 所需 Tool Groups 交给流式 Coordinator
    PE-->>U: SSE plan_step_updated (step-2: RUNNING)
    PE->>Coord: streamEvents(交付步骤目标 + 事实摘要)
    Coord-->>U: tool_call/tool_result -> SSE plan_step_updated (step-2: COMPLETED)
    Coord-->>U: SSE plan_step_updated (step-3 SYNTHESIZE: RUNNING -> COMPLETED) + delta
    Coord-->>U: SSE done (含 intentRoute, executionPlan, agentTrace, triples)
```

---

## 5. 新增 SSE 事件与响应体契约

### 5.1 增量 SSE 事件定义（向后 100% 兼容）

| 事件名 | 推送时机 | 核心 JSON 字段 | 前端处理逻辑 |
|---|---|---|---|
| `intent_routed` | 前置图谱探针后、执行 Coordinator/Planner 前 | `{ intent, label, source, confidence, reason, activeToolGroups, prunedToolCount, totalToolCount, requiresPlan }` | 立即渲染 `TutorAgentTracePanel` 顶部「意图路由徽章」（含来源标签与已裁剪工具数） |
| `plan_created` | 触发 Plan-and-Execute 规划器时 | `{ planId, goal, strategy, plannerSource, status, steps[] }` | 在回答流上方初始化多步学习计划进度条与步骤列表 |
| `plan_step_updated` | 每个计划步骤进入 `RUNNING` / `COMPLETED` / `SKIPPED` / `FAILED` | `{ planId, stepId, order, title, targetGroup, status, durationMs?, summary? }` | 原地增量刷新对应步骤图标、勾选态、耗时与摘要 |

### 5.2 `AnswerResponse` 与 `AnswerRequest` DTO 扩展
- **`AnswerRequest`**：
  ```java
  public record AnswerRequest(
          @Size(max = 2000) String question,
          QaMode mode,
          @Size(max = 10) List<@NotBlank @Size(max = 2000) String> historyMessages,
          @Size(max = 20) List<@NotBlank @Size(max = 200) String> historyEntities,
          @Size(max = 10) List<@NotBlank @Size(max = 200) String> entities,
          @Size(max = 5) List<@Valid AttachmentInput> attachments,
          @Size(max = 64) String sessionId,
          Boolean socraticMode,
          @Size(max = 32) String intentHint,
          @Size(max = 3) List<@Valid LocalFileContextInput> localFiles
  ) {
      public record LocalFileContextInput(
              @NotBlank @Size(max = 120) String filename,
              @Size(max = 16) String extension,
              @NotBlank @Size(max = 15000) String content,
              @Size(max = 64) String sha256
      ) {}
  }
  ```
  新增 `@AssertTrue` 校验：
  1. `!question.isBlank() || !attachments.isEmpty() || !localFiles.isEmpty()`；
  2. `attachments.size() + localFiles.size() <= 5`；
  3. 对非空 `localFiles[].filename`，扩展名与安全文件名校验（仅 `.md`、`.mmd`、`.csv`、`.txt`，禁止 `..`、`/`、`\`）。
- **`AnswerResponse`**：保留既有全系列重载构造，末尾增量追加可选字段（`@JsonInclude(JsonInclude.Include.NON_NULL)`）：
  - `IntentRouteView intentRoute`
  - `ExecutionPlanView executionPlan`

---

## 6. 能力三：浏览器本机学习目录挂载与 HITL Diff 直写（File System Access API）

### 6.1 权限、安全边界与降级状态机

```mermaid
stateDiagram-v2
    [*] --> UNSUPPORTED: 非 Chromium / 无 showDirectoryPicker / 非安全上下文(!isSecureContext)
    [*] --> READY_UNMOUNTED: 支持 window.showDirectoryPicker

    UNSUPPORTED --> [*]: 静默展示"当前环境仅支持下载/云端工作区"，零弹窗报错

    READY_UNMOUNTED --> MOUNTED_RW: mountLocalDirectory() 授权读写成功
    READY_UNMOUNTED --> MOUNTED_RO: 读写被拒，降级只读枚举与引用
    READY_UNMOUNTED --> READY_UNMOUNTED: 用户取消 picker (AbortError 静默忽略)

    MOUNTED_RW --> DIFF_REVIEW_PENDING: 选定待写入产物 + 与本机原文件计算 Unified Diff
    DIFF_REVIEW_PENDING --> WRITING_LOCAL: 用户点击「确认写入本机」 (防双击锁)
    WRITING_LOCAL --> MOUNTED_RW: requestPermission('readwrite') 通过 -> FileSystemWritableFileStream 落盘并刷新列表
    WRITING_LOCAL --> PERMISSION_DENIED: 写权限撤销 -> 保留 Draft，提示改用下载文件

    MOUNTED_RW --> READY_UNMOUNTED: 手动解绑 / session:changed 登出切号自动清零句柄
    MOUNTED_RO --> READY_UNMOUNTED: 手动解绑 / session:changed
    PERMISSION_DENIED --> READY_UNMOUNTED: 手动解绑 / session:changed
```

### 6.2 前端独立封装合约（`useLocalDirectoryWorkspace.ts` & `localDiff.ts`）
1. **能力检测**：`isFileSystemAccessSupported()` 检查 `typeof window !== 'undefined' && typeof (window as any).showDirectoryPicker === 'function' && window.isSecureContext !== false`。
2. **目录扫描守卫**：
   - `mountLocalDirectory()` 调用 `showDirectoryPicker({ mode: 'readwrite' })` 后，仅枚举选定目录顶层条目（最多扫描 60 项、保留前 40 个合规文件）；
   - 严格过滤文件名：正则 `/^[\u4e00-\u9fa5A-Za-z0-9][\u4e00-\u9fa5A-Za-z0-9._-]{0,79}\.(md|mmd|csv|txt)$/`，跳出 `.git`、dotfiles、子目录、超长/非法扩展名及 `size > 262144` 字节文件；
   - 文件元数据标记：`{ name, extension, sizeBytes, lastModified, oversized, handle }`。
3. **本机 → AI 受限读取（`attachLocalFileToPrompt`）**：
   - 按需调用 `handle.getFile()` 读取 UTF-8 正文，二次校验证书尺寸 `<= 262144` 字节；若全文超过 14,500 字符则在前端智能截取首尾/前段并附截断标注（保证满足服务端 DTO `@Size(max = 15000)` 校验，绝不因 256 KB 内大文件正文稍长触发 400），计算轻量 SHA-256（降级 `fnv1a`），放入 `TutorView` 的 `attachedLocalFiles`（最多 3 个）；
   - 发送后随 `AnswerRequest.localFiles` 提交至后端，在 `TutorAgentOrchestrator` 中经 `AttachmentPromptSupport.prepareLocalFilesForAgent`（按总预算 `3600` 字符公平分配）包装随机 `nonce` 定界符隔离。
4. **AI → 本机 HITL Diff 直写（`prepareLocalWritePreview` + `confirmWriteToLocalDirectory`）**：
   - 在 `TutorWorkspaceDrawer.vue` 内直接复利用现有右侧唯一抽屉（顶部新增紧凑型「本机学习目录」挂载条；不新增第二个抽屉，保持与引文抽屉互斥及 `TutorAvatarStage` `rightObstructionPx` 避让）：
     - 若本机目录已挂载，内容区工具条在「下载文件」「一键转存到笔记」旁展示 **「对比并写入本机」** 按钮（或当目标文件在本机目录中存在同名文件时显示 `+X/-Y 与本机差异` 标记）；
     - 点击后在内容区展开清晰可控的 **HITL 本机写盘确认条**：
       - 显示写入模式（`新建本机文件` 或 `覆盖修订本机原文件`）、本机目录名称、目标文件名（校验白名单与大小）；
       - 复用 `localDiff.ts`（LCS 行级 Diff 算法，大文本降级防卡顿，算法与后端 `WorkspaceDiffGenerator` 对齐）实时计算 **`本机硬盘当前版本` -> `AI 工作区新版本`** Unified Diff 视图；
       - 仅当学生明确点击 **「确认写入本机」** 后，复查 `queryPermission/requestPermission({ mode: 'readwrite' })` → `getFileHandle(validFilename, { create: true })` → `createWritable()` → `write()` → `close()`，写入后清除旧 Diff 缓存并提示真实成功状态。
5. **跨账号安全清零（`session:changed`）**：
   - 在 `useLocalDirectoryWorkspace.ts` 模块与 `TutorView.vue` 的 `handleSessionChanged` 中双向监听 `session:changed`：立即置空 `directoryHandle`、清零 `localFiles`、`attachedLocalFiles`、`writeStatus` 与错误状态，杜绝同机切号残留上一位学生的本地目录权限引用。

---

## 7. 管理端原生「智能体观测台」指标扩展

遵循与现有 `AgentObservabilityStore` 完全一致的脱敏原则与 Redis ACL 规范（单键 `slp:as:obs:overview` `GET`/`SET EX`）：

### 7.1 `AgentObservabilityModels` 增量字段（向后兼容旧缓存快照）
1. **`SummaryMetrics` 新增字段**（保留 11/14 参旧构造重载）：
   - `long l1RuleIntentHits`（L1 确定性规则命中次数）
   - `long l2ModelIntentHits`（L2 轻量模型分类次数）
   - `long explicitSlashIntentHits`（显式 `/` 指令命中次数）
   - `double avgPrunedToolCount`（平均每轮动态裁剪工具数）
   - `long planExecutedRuns`（触发 Plan-and-Execute 的轮次数）
   - `long planCompletedSteps`（计划累计完成步骤数）
2. **新增 `IntentStat` 记录 & `OverviewResponse.intents`**：
   ```java
   @JsonIgnoreProperties(ignoreUnknown = true)
   public record IntentStat(
           String intent,
           String displayLabel,
           long invocations,
           double ratioPct,
           double avgPrunedTools
   ) {}
   ```
   `OverviewResponse` 末尾追加 `@JsonIgnoreProperties` 兼容字段 `List<IntentStat> intents`（保留旧构造重载）。
3. **`RecentTraceItem` 新增可选脱敏字段**：
   - `String routedIntent`（例如 `DIAGNOSIS_AND_PLAN`）
   - `String intentSource`（`EXPLICIT` / `RULE` / `LLM` / `FALLBACK`）
   - `Boolean planExecuted`
   - 严禁记录用户提问全文、本地文件正文、Plan 目标中可能夹带的原始用户输入片段或系统提示词正文。

### 7.2 前端管理端观测台扩展（`AdminAgentObservabilityView.vue`）
- 在既有 4 个 KPI 卡片与「智能体委派与工具调用明细」之间（保持管理员 3 大顶层工作台不变），增设 **「意图路由与多步规划分布」** 面板：
  - 展示 L1 规则直出命中率、平均动态裁剪工具数（e.g. `平均裁剪 X/10 个工具`）、显式 `/` 指令使用数与 Plan-and-Execute 执行次数；
  - 展示 6 类意图的横向占比标签条；
  - 最近轨迹时间线行内新增克制胶囊徽章：`routedIntent` + `intentSource` + `多步规划`。

---

## 8. 两阶段施工与测试验收清单（审批通过后切分支执行）

> [!IMPORTANT]
> 本设计文档经审批通过后，从干净 `master`（`9d35cf7`）切出独立特性分支 `feat/agentscope-intent-plan-localfs`，先提交本文档作为首笔 `docs(spec)` 提交，再严格按 **M1（后端闭环）→ M2（前端、UI 冒烟与全仓文档收口）** 分阶段语义化提交（暂不推送远程）。

### 里程碑 M1：后端混合意图路由、动态工具裁剪、Plan-and-Execute 与本地上下文安全隔离（`ai-service` + 配置）

#### M1 精确文件改动清单
| 操作 | 文件路径（相对 `backend/ai-service/`） | 职责与关键要求 |
|---|---|---|
| 新增 | `src/main/java/edu/wfust/learning/ai/agent/routing/TutorIntent.java` | 6 类意图枚举、中文标签、允许的 Tool Group 集合与 `/` 指令别名归一化 |
| 新增 | `src/main/java/edu/wfust/learning/ai/agent/routing/TutorIntentModels.java` | `IntentRouteDecision`、`IntentRouteView`（SSE `intent_routed` 与 `AnswerResponse.intentRoute` 序列化模型） |
| 新增 | `src/main/java/edu/wfust/learning/ai/agent/routing/HybridTutorIntentRouter.java` | 三级混合路由器（Explicit -> L1 确定性规则 -> L2 轻量 4s 结构化模型 -> Fallback），整合并兼容原 `ComplexLearningQueryClassifier` |
| 新增 | `src/main/java/edu/wfust/learning/ai/agent/plan/TutorPlanModels.java` | `ExecutionPlanStep`、`ExecutionPlanView`、SSE `plan_created`/`plan_step_updated` 载荷模型 |
| 新增 | `src/main/java/edu/wfust/learning/ai/agent/plan/TutorPlanAndExecuteService.java` | 确定性/LLM 计划生成器（2–4 步，5s 超时预算）+ 步进编排 `AgentFanoutExecutor`/SubAgent/Streaming Coordinator |
| 更新 | `src/main/java/edu/wfust/learning/ai/AnswerRequest.java` | 新增可选 `intentHint` 与 `localFiles` (`LocalFileContextInput`)，保留全套旧构造函数兼容与组合大小校验 |
| 更新 | `src/main/java/edu/wfust/learning/ai/AnswerResponse.java` | 新增 `@JsonInclude(NON_NULL)` 可选 `intentRoute` 与 `executionPlan` 字段及重载构造 |
| 更新 | `src/main/java/edu/wfust/learning/ai/AttachmentPromptSupport.java` | 新增 `prepareLocalFilesForAgent(...)`（随机 `nonce` `<untrusted_attachment_content source="local_workspace">` 定界隔离与文件白名单校验） |
| 更新 | `src/main/java/edu/wfust/learning/ai/agent/AgentStateSanitizer.java` | 在 Redis 落库前强制将 `local_workspace` 定界块折叠替换为 `[已省略历史本机文件上下文：<filename>]` |
| 更新 | `src/main/java/edu/wfust/learning/ai/agent/AgentScopeProperties.java` & `src/main/resources/application.yml` | 新增 `agentscope.intent-router.*`（`enabled=true`, `llmFallbackEnabled=true`, `l1ConfidenceThreshold=0.75`, `l2Timeout=4s`）与 `agentscope.planner.*`（`enabled=true`, `maxSteps=4`, `plannerTimeout=5s`） |
| 更新 | `src/main/java/edu/wfust/learning/ai/agent/AgentExecutionModels.java` | `StudentRequestContext` 新增记录当轮 `IntentRouteView`、`ExecutionPlanView` 与步骤更新辅助方法 |
| 更新 | `src/main/java/edu/wfust/learning/ai/agent/ThreeStateToolPermissionMiddleware.java` & `TraceAndMetricsMiddleware.java` | 支持按当轮启用工具集合构建收紧后的运行时 DENY 边界；支持与计划步骤联动触发 `plan_step_updated` |
| 更新 | `src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java`, `AnswerService.java`, `AnswerStreamSession.java` | 串联混合路由 -> 工具裁剪 -> 按需 Plan-and-Execute / Fanout -> 流式输出；`probeInitialKnowledge` 对 `localFiles` 仍保持执行，科研 `/api/ai/compare*` 物理隔离不变 |
| 更新 | `src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityModels.java`, `AgentObservabilityStore.java` | 新增意图分布 `IntentStat`、L1/L2 命中计数、平均裁剪工具数与多步规划统计（兼容旧快照反序列化） |

#### M1 测试清单（`backend/ai-service/src/test/java/`）
- **新增** `HybridTutorIntentRouterTest.java`：覆盖 Explicit `/` 覆盖、6 类 L1 规则准确命中、L1 低置信度走 L2 模型、L2 超时/坏 JSON 安全退回 Fallback、工具裁剪集合与 `prunedToolCount` 精确计算、开关 `intentRouter.enabled=false` 退回原行为。
- **新增** `TutorPlanAndExecuteServiceTest.java`：覆盖 `/plan` 与复合请求触发 2–4 步计划、`FANOUT_DUAL` + `WORKSPACE_FILE`/`HITL_WRITE` 步骤推进回调、LLM 规划超时自动切确定性模板、Bridge `503` 快速透出与在线 0 三元组 V19 保留。
- **扩展** `AgentStateStoreAndCompactionTest.java`、`AttachmentPromptSupportTest.java`、`AnswerRequestTest.java`、`TutorAgentOrchestratorTest.java`、`AgentObservabilityStoreTest.java`、`AdminAgentObservabilityControllerTest.java`、`ComplianceGuardTest.java`：验证 `localFiles` `nonce` 防注入（提示词注入标签闭合失效）、Redis 快照不含本机文件正文、`/api/ai/compare*` 隔离、观测台新字段脱敏与零提示词泄露。

---

### 里程碑 M2：前端 `/` 斜杠技能、Plan 进度条、本机学习目录 HITL Diff 直写、观测台、部署与 7 份文档封口

#### M2 精确文件改动清单
| 操作 | 文件路径 | 职责与关键要求 |
|---|---|---|
| 新增 | `frontend/src/domain/localDiff.ts` | 纯前端确定性 LCS Unified Diff 计算工具（含行统计 `+add/-del`、大文件退化保护与敏感模式拦截） |
| 新增 | `frontend/src/composables/useLocalDirectoryWorkspace.ts` | 封装 Browser File System Access API 能力/安全上下文检测、扁平目录授权扫描、扩展名/.env/256KB 安全校验、HITL `confirmWriteToLocalDirectory`、`session:changed` 强清零与静默降级 |
| 更新 | `frontend/src/api/types.ts`, `frontend/src/api/tutor.ts`, `frontend/src/domain/tutorChat.ts` | 新增 `TutorIntentCode`, `TutorIntentRoute`, `TutorExecutionPlan`, `LocalFileAttachmentPayload` 与 `streamAsk` 参数透传 |
| 更新 | `frontend/src/components/TutorComposer.vue` | 实现 `/` 斜杠技能指令浮层（6 项技能、键盘导航、`Esc` 关闭、选中意图胶囊）+ 已引用本机文件胶囊展示 |
| 更新 | `frontend/src/components/TutorAgentTracePanel.vue` | 展示「意图路由徽章（来源 + 裁剪数）」与克制的「切换意图重跑」入口 |
| 更新 | `frontend/src/components/TutorAnswerCard.vue` & `TutorMessageList.vue` | 渲染回答顶部紧凑型多步 `executionPlan` 进度条与步骤清单（完成后优雅收拢） |
| 更新 | `frontend/src/components/TutorWorkspaceDrawer.vue` | 顶部集成「本机学习目录」挂载条 + 「引用到提问」 + Local Diff (`本机原版 -> AI 建议版`) 对比 + HITL「确认写入本机」审批按钮（零新增抽屉、零 `v-html`、浅暗双主题适配） |
| 更新 | `frontend/src/views/TutorView.vue` | 处理 `intent_routed` / `plan_created` / `plan_step_updated` SSE 事件、附带本机文件提问、切换意图重跑、登出清零本机目录句柄、保持数字人避让 |
| 更新 | `frontend/src/views/AdminAgentObservabilityView.vue` | 新增意图路由分布、规则命中率、平均裁剪数与多步规划 KPI/图表展示（零 `!important`、零硬编码 hex、通过设计系统契约） |
| 更新 | `deploy/compose.server.yml`, `deploy/compose.intranet.yml`, `deploy/.env.server.example`, `deploy/.env.intranet.example` | 补齐 `AGENTSCOPE_INTENT_ROUTER_*` 与 `AGENTSCOPE_PLANNER_*` 环境变量及合理默认值（`docker compose config --quiet` 通过） |
| 更新 | 全仓 7 份核心文档 | 同步更新：`README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/development/continuation-ledger.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md` |

#### M2 前端单测、UI 冒烟与全仓最终硬门禁
- **前端 Vitest**：
  - 新增 `useLocalDirectoryWorkspace.test.ts`（Mock `showDirectoryPicker` / `FileSystemWritableFileStream`：目录挂载、非法扩展名与 `>256KB` 拦截、强制 HITL 确认前零写盘、确认写盘调用、不支持环境静默降级、`session:changed` 句柄清零）、`localDiff.test.ts`；
  - 扩展 `TutorComposer.test.ts`（`/` 斜杠菜单键控选型与取消）、`TutorAgentTracePanel.test.ts`（意图徽章与重跑事件）、`TutorWorkspaceDrawer.test.ts`（本机目录条、引用到提问与 Local Diff 确认写入）、`AdminAgentObservabilityView.test.ts`、`TutorView.test.ts`、`compliance-guard.test.ts`、`design-system-contract.test.ts`。
- **Playwright 双视口 UI 冒烟（`frontend/scripts/authenticated-ui-smoke.mjs`）**：
  - 新增交互场景：在 `1440×900` 与 `1280×800` 双视口下验证 `/` 斜杠指令菜单选 `/plan` → 流式渲染意图徽章 + 多步 Plan 进度条 → 在工作区抽屉挂载 Mock 本机学习目录、引用文档、预览与本机差异并点击「确认写入本机」完成本地写盘反馈；0 横向溢出，目视抽检截图后彻底删除 `frontend/.ui-visual-review`。
- **全仓最终硬门禁目标（只能涨不能跌）**：
  1. 后端四模块（JDK 21，`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`）：**`>= 521`** passed，0 failures / 0 errors（分别汇报 4 模块精确数字）；
  2. Python Bridge（`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`）：**`>= 38`** passed；
  3. 前端全量 Vitest（`npx vitest run --maxWorkers=2`）：**`>= 126`** 文件 / **`>= 532`** passed；
  4. 样式与构建：`node scripts/scan-vue-classes.mjs --check`（**0 missing classes**）、`git grep -n "!important" frontend/src/`（**0 命中**）、`npm run build`（**0 error / 0 chunk warning**）；
  5. Playwright 双视口 UI 冒烟：`node scripts/authenticated-ui-smoke.mjs`（**`>= 228`** passed，0 横向溢出）；
  6. 仓库与迁移卫生：`docker compose config --quiet` 退出码 `0`、Flyway 严格维持 **24** 个脚本（V24）、全仓合规守卫通过、`git diff --check` 退出码 `0`、`git status -sb` 工作区干净。
