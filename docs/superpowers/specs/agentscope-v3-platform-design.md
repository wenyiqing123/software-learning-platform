# 基于 AgentScope Java 2.0.5 的重度平台级 AI 学习助手升级架构设计（方案 3）

> **文档状态**：待用户审阅（Design Doc Review Pending）  
> **目标分支策略**：审批通过后基于干净基线切出独立分支 `feat/agentscope-v3-tutor`，按 **M1 → M2 → M3 → M4** 分阶段实施并逐段通过全量门禁与本地提交  
> **核心约束**：**0 新增 Flyway 数据库迁移（严格维持 V24 终版）**；科研对照/消融链路 `/api/ai/compare*` **100% 物理隔离**；外部 `Mecha-QA`、`edc`、模型权重与 NebulaGraph 图空间 **绝对只读零改动**。

---

## 0. 背景、方案比选与当前仓库实测基线

### 0.1 改造意图（Intent & Why）

当前平台的 AI 学习助手（`/tutor`、`ai-service`）采用“固定两跳图谱检索 + 单轮 Prompt 拼装 + 单次大模型流式输出”的线性流水线，且自由答疑、L1–L3 分步提示与费曼自检三块彼此独立，缺乏对学生实时掌握度、错题归因、先修路径和间隔复习任务的动态调度与多轮持久状态管理。

本设计引入阿里巴巴官方 **AgentScope Java `2.0.5`**（`io.agentscope`）构建重度平台级智能体运行时：通过 **总控协调 + 专职 SubAgent + 6 阶段 Middleware 工程守卫 + 三态权限与 HITL 审批写闭环 + ACL 安全 Redis 分布式会话持久化/压缩 + 多轮费曼自检 + 原生管理端观测台与 AgentScope Studio 可选接入**，实现可解释、可控、可扩展的智能化学习闭环升级。

### 0.2 候选方案比选与已选路线

| 评估维度 | 路线 B：独立 Python AgentScope 微服务 | 路线 A-1：单 ReAct 只读试水 | 路线 A-2：多智能体全只读闭环 | **路线 A-3（已选）：Java 2.0.5 重度平台级** |
| :--- | :--- | :--- | :--- | :--- |
| 部署形态 | 新增 Python 3.11 FastAPI 进程 | 并入 `ai-service` | 并入 `ai-service` | **并入 `ai-service`（不增进程端口）** |
| 多智能体与过程观测 | Python `MsgHub` + Studio | 单 `ReActAgent` | `Coordinator + SubAgent` | **`Coordinator + SubAgent + 6 阶段 Middleware`** |
| 写闭环与审批（HITL） | 跨语言内部调用鉴权 | 无（纯只读） | 无（纯只读） | **三态 `PermissionEngine` + HITL 原子提案/幂等落库** |
| 状态与上下文治理 | Python `JSONSession` | 随请求传历史 | 轻量记忆 | **ACL 安全 `RedisAgentStateStore` + 上下文自动压缩 + 多轮费曼** |
| 运维/科研追踪 | 需独立 Studio | 仅日志 | SSE 轨迹 | **平台原生管理端观测台 + Studio 可选异步接入** |

**选择理由**：用户明确指定采用 **Java AgentScope（路线 A）+ 方案 3（重度平台级全闭环）**，并通过 **BOM 依赖瘦身 + ACL 安全自研 `AgentStateStore` 适配层 + 4 里程碑渐进验收** 规避重量级传递依赖与生产 Redis ACL 冲突。

### 0.3 当前本地仓库与部署环境实测基线

1. **Git 与 Flyway 基线**：
   - 当前分支 `fix/p0-backend-closure`，HEAD `efcdb3a`（工作区干净），软件工程 V23 基线已远程归档至 `archive/software-engineering-v23`（`f6d1b21`）与标签 `v23-software-engineering`。
   - 最新 Flyway 迁移为 **`V24__multi_subject_space3_switch.sql`**（激活 9 门中文学科及 Space 3 `multi_subject_kg`，已落地 V23 索引优化与 R3-NF-1/R3-NF-3）。
2. **V24 全量门禁基线（M1–M4 验收期间只涨不跌）**：
   - 后端 Maven 四模块（Temurin JDK `21.0.13+9`）：`learning-common` **5/5**、`learning-service` **284/284**、`ai-service` **153/153**、`learning-gateway` **13/13**，合计 **455/455 passed**。
   - Python Knowledge Bridge（`.venv` Python `3.11.16`）：**34/34 passed**。
   - 前端 Vitest：**121 文件 / 509 用例 passed**（含 `compliance-guard.test.ts`、`design-system-contract.test.ts`）。
   - AST 样式与构建：`scan-vue-classes.mjs --check` **90 Vue 文件 / 4,023 类用法 / 0 missing**；全仓 **0 `!important`**；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口 UI 冒烟 **216/216 passed**（`1440×900` & `1280×800`）。
3. **生产 Redis ACL 与容器约束（关键硬件约束）**：
   - 实测 [`deploy/server/provision-data.sh`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/server/provision-data.sh#L104-L105)：生产专用 Redis 用户仅授予 **`~slp:*`** 键前缀与 **`+get +set +del +ping +hello +info`** 共 6 个基础命令（**禁止** `RPUSH`、`LRANGE`、`SADD`、`SMEMBERS`、`SCAN`、`EVAL`、`EXISTS` 等）。
   - 实测 [`deploy/compose.server.yml`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/compose.server.yml#L108-L146) 与 [`deploy/compose.intranet.yml`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/compose.intranet.yml#L173-L220)：当前 `ai-service` 容器尚未注入 `LEARNING_SERVICE_URL` 环境变量，且服务器配置 `mem_limit: 256m`（`-Xmx128m -XX:MaxMetaspaceSize=96m`），后续 M1/M4 需同步补齐环境变量并做保守依赖瘦身与内存余量核验。

---

## 1. `io.agentscope:2.0.5` 真实坐标、冲突排除与核心 API 核验

### 1.1 Maven 产物实测核验与排除清单

对 Maven Central `io.agentscope` `2.0.5` 的 POM 与 `-sources.jar` 实测结果如下：

- **统一 BOM**：`io.agentscope:agentscope-bom:2.0.5`（在 `backend/pom.xml` 或 `backend/ai-service/pom.xml` `<dependencyManagement>` 中 `import`）。
- **版本包结构澄清**：`agentscope-extensions-session-redis:2.0.5` 与 `agentscope-extensions-autocontext-memory:2.0.5` 在 Maven Central 为 **404（不存在）**——2.0.5 中 Redis 存储位于 `agentscope-extensions-redis`，上下文压缩位于 `agentscope-harness`。
- **Jackson 3 与 Jackson 2 共存性**：本项目 Spring Boot `4.1.2` 默认使用 Jackson 3（`tools.jackson.databind.*`），而 `agentscope-core:2.0.5` 使用 Jackson 2 `2.21.1`（`com.fasterxml.jackson.*`），两者包名完全隔离；且 `ai-service` 内 `WrongQuestionAnalyzeService` 已并存使用 Jackson 2 `ObjectMapper`。

| Maven 坐标 | 落地阶段 | 是否引入 | 冲突排除与架构决策依据 |
| :--- | :---: | :---: | :--- |
| `io.agentscope:agentscope-core:2.0.5` | M1 | **引入（裁剪）** | 显式 `<exclusion>` 剔除实测源码零引用的重型传递依赖：`com.aliyun.oss:aliyun-sdk-oss`、`io.fabric8:kubernetes-client`、`org.xerial:sqlite-jdbc`、`redis.clients:jedis`、`io.github.bonede:tree-sitter`、`io.github.bonede:tree-sitter-bash`、`org.apache.commons:commons-compress`、`com.google.protobuf:protobuf-java`；`reactor-core` 由 Spring Boot `4.1.2` 托管 |
| `io.agentscope:agentscope-extensions-model-openai:2.0.5` | M1 | **引入** | 提供 `OpenAIChatModel`、`OpenAIChatFormatter`、`DeepSeekFormatter`；需显式对 DeepSeek 兼容端设置 `.nativeStructuredOutputWithTools(false)`，避免 `response_format` 与 `tools` 同时下发导致模型跳过 tool calling |
| `io.agentscope:agentscope-extensions-studio:2.0.5` | M4 | **引入** | 提供 `StudioManager`、`StudioConfig`、`StudioClient`、`StudioWebSocketClient`、`TelemetryTracer`（见 1.3 源码缺陷规避策略） |
| `io.agentscope:agentscope-extensions-redis:2.0.5` | — | **不引入** | 强拉 `jedis:7.4.1` + `redisson:4.2.0` + `lettuce`，且源码 `LettuceClientAdapter` 硬依赖 `RPUSH`/`SADD`/`SCAN`/`EVAL`，与生产 Redis ACL（仅 6 命令）必然触发 `NOPERM`；改为基于 `agentscope-core` 的 `AgentStateStore` SPI 复用 Spring `StringRedisTemplate` 实现 |
| `io.agentscope:agentscope-harness:2.0.5` | — | **不引入** | 耦合 `sqlite-jdbc`、`commons-compress` 与本地磁盘 `WorkspaceManager`；改为实现 `MiddlewareBase` 轻量 `ContextCompactionMiddleware` 完成同样压缩语义 |
| `io.agentscope:agentscope-spring-boot-starter:2.0.5` | — | **不引入** | 避免自动装配意外注册非隔离 Bean 影响既有实验链路与自定义 `ModelSettings`；直接使用精确可控的 Spring Java Config 装配 |

### 1.2 核心类与精确方法签名（对照 2.0.5 `-sources.jar`）

1. **`io.agentscope.core.ReActAgent.Builder`**：
   - `.name(String)` / `.description(String)` / `.sysPrompt(String)` / `.model(Model)` / `.toolkit(Toolkit)`
   - `.maxIters(int)` / `.middleware(MiddlewareBase)` / `.middlewares(List<? extends MiddlewareBase>)`
   - `.stateStore(AgentStateStore)` / `.permissionContext(PermissionContextState)` / `.enablePendingToolRecovery(true)`
2. **流式与执行 API（不使用已 `@Deprecated(forRemoval = true)` 的 `stream(...)`）**：
   - `Flux<AgentEvent> streamEvents(List<Msg> msgs, RuntimeContext context)` / `streamEvents(Msg msg, RuntimeContext context)`
   - 关键事件类型（`io.agentscope.core.event.AgentEventType`）：`AGENT_START`、`MODEL_CALL_START`、`THINKING_BLOCK_START/DELTA/END`、`TEXT_BLOCK_START/DELTA/END`、`TOOL_CALL_START/DELTA/END`、`TOOL_RESULT_START/TEXT_DELTA/END`、`REQUIRE_USER_CONFIRM`、`USER_CONFIRM_RESULT`、`SUBAGENT_EXPOSED`、`AGENT_RESULT`、`AGENT_END`、`EXCEED_MAX_ITERS`、`ALL_TOOLS_DENIED`、`MODEL_CALL_END`。
3. **SubAgent 委托（2.0.5 原生取代已移除的 1.x `MsgHub` / `SequentialPipeline`）**：
   - `toolkit.registration().subAgent(SubAgentProvider<?> provider, SubAgentConfig config)`
   - `SubAgentConfig.builder().toolName(...).description(...).forwardEvents(true).stateStore(stateStore).build()`
4. **5 钩点洋葱中间件（`io.agentscope.core.middleware.MiddlewareBase`）**：
   - `int order()`（数值越大越外层）、`onAgent(...)`、`onReasoning(...)`、`onActing(...)`、`onModelCall(...)`、`onSystemPrompt(...)`。
5. **三态权限与 HITL**：
   - `PermissionEngine`、`PermissionContextState`（`allowRules`/`askRules`/`denyRules`）、`PermissionRule(toolName, ruleContent, behavior, source)`、`PermissionBehavior`（`ALLOW`、`ASK`、`DENY`、`PASSTHROUGH`）
   - `RequireUserConfirmEvent`（携带 `replyId`、`List<ToolUseBlock> toolCalls`）与 `ConfirmResult(confirmed, toolCall, rules, reason)`（经 `Msg.METADATA_CONFIRM_RESULTS` 写回或触发续跑）。
6. **状态持久化 SPI（`io.agentscope.core.state.AgentStateStore`）**：
   - `save(userId, sessionId, key, State)` / `save(userId, sessionId, key, List<? extends State>)` / `get(...)` / `getList(...)` / `exists(...)` / `delete(...)` / `listSessionIds(...)` / `supportsVersioning()` / `getVersioned(...)` / `saveIfVersion(...)`。

### 1.3 已排查的 2.0.5 框架源码陷阱与规避策略

1. **DeepSeek / 兼容端 Tool Calling 与 `response_format` 冲突**：`OpenAIChatModel.java:446-455` 注释指出 DeepSeek 等模型同时携带 `response_format` 和 `tools` 时会优先满足前者而跳过工具调用。设计中显式启用 `.nativeStructuredOutputWithTools(false)` 并对 DeepSeek BaseUrl/Model 自动选用 `DeepSeekFormatter`。
2. **`StudioManager` URL 解析缺陷与未脱敏全局 Hook**：`StudioManager.java:254` 当 `tracingUrl == null` 时使用 `URI.create(studioUrl).getPath() + "/v1/traces"`（会丢失协议和主机名），且 `initialize()` 会向 `AgentBase` 注册未脱敏全局 `StudioMessageHook`。方案中**禁用自动全局 Hook**，显式传递完整 `tracingUrl`，并通过自研脱敏异步 `SanitizedStudioBridgeMiddleware` 发送数据。
3. **跨轮残留 `ASKING` 挂起态卡死保护**：若学生触发 HITL 提案后未点确认/拒绝而是直接发新问题，旧轮会话 `AgentState` 中仍保留 `ASKING` 挂起工具。若直接把普通文本消息喂给 `ReActAgent`，内部 `validateAndAcceptConfirmResults` 会校验缺少 `ConfirmResult` 并抛出 `IllegalStateException`。方案在进入新一轮常规提问前由 `InputGuardAndBudgetMiddleware` 检查待确认挂起状态，先按“已过期/用户转入新话题”结案再开启新轮推理。

---

## 2. 全局微服务拓扑与隔离边界

```mermaid
flowchart TD
    UI["Vue 3 前端 (/tutor & 管理端观测台)"] -->|HTTPS + JWT + X-Trace-Id| GW["learning-gateway (8080, Auth/限流/TraceId)"]
    GW -->|"/api/ai/ask, /ask/stream, /feynman/**, /tutor/hitl/**, /admin/**"| AI["ai-service (8082, AgentScope 2.0.5 Runtime)"]
    GW -->|"/api/ai/compare*"| EXP["AnswerComparisonCoordinator (物理隔离科研实验)"]
    GW -->|"/api/courses/**, /api/knowledge/**, /api/quiz/**, ..."| LS["learning-service (8081)"]

    subgraph "ai-service 运行时隔离"
        AI -->|agentscope.enabled=true| COORD["TutorCoordinator & FeynmanDialogueAgent"]
        AI -->|agentscope.enabled=false 或多模态附件兜底| LEGACY["AnswerExecutionCoordinator (稳健回退链路)"]
        COORD -->|SubAgentTool| SUB1["LearnerContextAnalyst (学情诊断)"]
        COORD -->|SubAgentTool| SUB2["GraphEvidenceCoach (图谱/启发)"]
        COORD -.->|6 阶段 Middleware| MW["Trace / InputGuard / Compaction / Permission / Evidence / Studio"]
    end

    SUB1 -->|"Student JWT + X-Trace-Id (只读)"| LS
    COORD -->|"HITL APPROVED 幂等写落库 (X-Idempotency-Key)"| LS
    SUB2 -->|"Space 3 只读检索 (503 诚实报错)"| PB["python-knowledge-bridge (8999)"]
    PB -->|"只读"| NG["NebulaGraph Space 3"]
    COORD <-->|"slp:as:* (GET/SET/DEL)"| RD["Redis (ACL 隔离)"]
    MW -.->|"agentscope.studio.enabled=true 异步脱敏上报"| ST["AgentScope Studio (可选外部进程)"]
```

### 2.1 目标（Goals）与非目标（Non-Goals / Anti-Goals）

- **Goals**：
  1. `/tutor` 自由答疑、苏格拉底引导、个人学情串联与多轮费曼自检全面由 AgentScope `2.0.5` 多智能体编排驱动；
  2. 提供实时、可折叠、严格脱敏的工具调用与 SubAgent 协作轨迹；
  3. 上线 4 个高价值 HITL 写工具（闪卡、学习计划、笔记、错题优先复习），严格经过提案 → 前端确认 → `learning-service` 幂等落库 → 记忆回写闭环；
  4. 提供基于 `slp:as:*` ACL 安全命令集的 Redis 会话持久化与长对话自动压缩；
  5. 管理端「实验与评价中心」增设「智能体观测台」，并支持 `agentscope-extensions-studio` 非阻塞可选对接。
- **Non-Goals / Anti-Goals**：
  1. **绝不修改** `/api/ai/compare`、`/api/ai/compare/qwen-matrix`、`GroundedRankedAnswer` 与固定 8 案例实验运行机制；
  2. **绝不在对话中直接未经确认写库**（所有状态变更必须走 HITL `ASK` 审批）；
  3. **绝不新增 Flyway 迁移（维持 V24）**，HITL 提案与观测摘要依托 Redis 与现有 `learning-service` 业务表；
  4. **绝不触碰外部 `Mecha-QA`、`edc`、模型权重及 NebulaGraph 图空间数据**。

### 2.2 一键切换与安全降级开关矩阵

| 配置项 | 默认值 | 降级行为与影响 |
| :--- | :--- | :--- |
| `agentscope.enabled` | `true`（测试可覆写） | 设为 `false` 时，`/api/ai/ask` 与 `/api/ai/ask/stream` 无缝路由回既有 `AnswerExecutionCoordinator`；已配置可随时秒级切回 |
| `agentscope.session.store` | `redis` | 可选 `memory`；当选 `redis` 且 Redis 短时异常时，Agent 会话与压缩状态降级至 `InMemoryAgentStateStore` 并记录脱敏告警（**不影响登录认证 Token 撤销校验的 Fail-Closed 策略**） |
| `agentscope.studio.enabled` | `false` | 保持默认关闭；仅当显式开启且 Studio 服务可达时异步脱敏发送消息与 Trace，断连/超时零报错吞吐不影响主问答 |
| 多模态图像附件请求 | 自动识别路由 | 若 `AnswerRequest.hasAttachments()` 且含 `imageDataUrl`（多模态视觉），继续交由 `AttachmentPromptSupport` + `AiModelClient` 多模态直连/流式处理并附带图谱检索；纯文本附件经 `AttachmentPromptSupport` 注入定界符隔离后可进入 `TutorCoordinator` |

---

## 3. 多智能体编排与专业分工（Multi-Agent & Toolkit）

### 3.1 智能体角色拓扑

1. **`TutorCoordinator`（总控编排 Agent，M1）**：
   - 模型配置：复用 `ModelSettings` 构建 `OpenAIChatModel`（DeepSeek 兼容端使用 `DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)`）；`maxIters = 6`。
   - 职责：识别学生意图（概念精讲 / 错因联动诊断 / 复习规划建议 / 苏格拉底启发），决定委派哪个 SubAgent、是否聚合多个学情维度，以及在合适时机提议 HITL 行动卡片；严格遵循后台只读约束，回答涉及课程概念必须引用 `GraphEvidenceCoach` 返回的真实三元组并自然使用 `[k]` 引用标记，保障前端 [TutorAnswerCard.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorAnswerCard.vue) 内联引用对齐正常。
   - **苏格拉底启发模式（Socratic Mode）**：当请求 `socraticMode = true` 时，通过动态 `onSystemPrompt` 转换器（绝不依赖写死静态一句话模板）引导协调器：先结合 `LearnerContextAnalyst` 查明学生真实前置薄弱点或错题记录 → 不一次性抛出完整结论，而是先肯定正确思路，提出 1–2 个针对性启发反问并给出最小线索；同步完整保留 `/api/ai/tutor/hint` L1–L3 既有端点与前端兼容。
2. **`LearnerContextAnalyst`（学情诊断 SubAgent，M1）**：
   - 通过 `Toolkit.registration().subAgent(provider, config)` 注册为总控工具 `call_learner_context_analyst`（`forwardEvents = true`，`stateStore` 共享）。
   - 绑定 **6 个只读学情 Tool**（全部经 `LearningContextClient` 透传请求头中的学生 `Authorization: Bearer ...` 与 `X-Trace-Id` 调用 `learning-service`）：
     1. `get_student_mastery_map(courseId?)` → `GET /api/knowledge/mastery-map`（含 V17 有效保持度与薄弱分布）
     2. `get_cognitive_learning_pathway(courseId?)` → `GET /api/diagnosis/learning-pathway`（V20 多源认知诊断与学习路径，绝不传 `refreshGuidance=true` 避免在子调用中重复大耗时 LLM）
     3. `get_wrong_book_summary(courseId?, limit?)` → `GET /api/wrong-book`（仅提取题干摘要、知识点、错误次数与已入本状态，严禁输出或查询任何答案字段）
     4. `get_due_spaced_reviews()` → `GET /api/spaced-reviews/due`（到期/待复习错题队列）
     5. `get_today_study_plan()` → `GET /api/study-plans/today`（今日计划任务摘要与预算余量）
     6. `get_learning_recommendations()` → `GET /api/recommendations`（确定性规则推荐列表）
3. **`GraphEvidenceCoach`（图谱核查与启发 SubAgent，M1）**：
   - 注册为总控工具 `call_graph_evidence_coach`（`forwardEvents = true`）。
   - 绑定 **3 个只读图谱与课程 Tool**：
     1. `retrieve_course_knowledge_graph(query, entities?)` → 复用 [`KnowledgeRetrievalEnhancer`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/KnowledgeRetrievalEnhancer.java)（Space 3 九学科检索 + BEKO EF-IDF 2 跳 + 课件溯源）。将检索得到的原始 `PythonTriple` 列表同步暂存进本次 `RuntimeContext` 证据快照，用于 `knowledge` SSE 事件下发与白名单校验。**若在线检索返回 0 三元组且主问句无图谱匹配，明确回传 `knowledgeMatched=false` 以保留 V19 自动转交教师工单；若 Python Bridge 离线（`KnowledgeServiceUnavailableException`），必须中止该支路并返回 `503 KNOWLEDGE_UNAVAILABLE`，严禁误建 V19 工单或编造证据。**
     2. `get_prerequisite_path(knowledgePointId)` → `GET /api/knowledge/learning-path?targetId=`（获取前置先修知识点链路）
     3. `get_published_micro_lesson(courseId, sectionId)` → `GET /api/courses/{courseId}/study/sections/{sectionId}/micro-lesson`（获取教师审核已发布的微课内容）
4. **`FeynmanDialogueAgent`（多轮费曼自检升级，M2）**：
   - 在 `FeynmanEvaluationService` 内以 `AgentScope` `ReActAgent` + `AclSafeRedisAgentStateStore` 驱动多轮对话状态：
     - 首轮围绕目标 `knowledgePoint` 检索真实课程图谱三元组，缓存本次会话基准证据集合 `evidenceTriples`（防止后续轮次脱离权威证据）；
     - 后续同 `sessionId` 请求基于持久化会话记忆对比“历史已覆盖要点 vs 当前补充讲解”，输出增量反馈：`round`（轮次）、`coveredDelta`（本轮新补全要点）、`remainingMissingCount`、`converged`（是否全部核心三元组均已讲透）；
     - 严格沿用既有 `FEYNMAN_EVALUATE_MAX_TOKENS = 4096`、`isLikelyRawOrTruncatedJson` 安全兜底以及 `missingTriples` **必须属于真实检索三元组白名单**的硬校验；
     - **完全向后兼容**：不传 `sessionId` 的 `POST /api/ai/feynman/evaluate` 请求保留原有单轮契约与字段结构；所有新增字段以 `@JsonInclude(NON_NULL)` 扩展。

---

## 4. 6 阶段 Middleware 工程守卫链（Middleware Pipeline）

全部中间件实现 `io.agentscope.core.middleware.MiddlewareBase`，挂载在 `TutorCoordinator` 与各专职 `SubAgent`（部分仅主控挂载），按 `order()` 从大到小构成洋葱调用链：

| 顺序 (`order`) | 中间件类名 | 拦截钩点 | 核心工程职责与安全边界 |
| :---: | :--- | :--- | :--- |
| **600** | `TraceAndMetricsMiddleware` | `onAgent` / `onModelCall` | 1. 绑定并透传 MDC `traceId` 至 Reactor `Context` 与下游 HTTP Client；<br>2. 记录 Agent 总耗时、各 SubAgent 委托次数、Tool 调用耗时/成败与 Token 用量摘要写入观测台环形缓冲区（**严禁记录任何系统指令全文或学生隐私全文**） |
| **500** | `InputGuardAndBudgetMiddleware` | `onAgent` / `onSystemPrompt` | 1. 对用户输入与文本附件正文执行 `AttachmentPromptSupport` 定界符隔离与防注入标签包裹；<br>2. 强制执行 `maxIters=6` 与单次全流总超时预算（受 `ai.stream.timeout` 控制）；<br>3. **残留 `ASKING` 自动清理恢复**：在主控每次开启新普通问答前检查会话是否存在未结案 `ASKING` 工具调用，若存在则自动按过期/转移话题提交否定 `ConfirmResult` 完成清理，防止 `ReActAgent` 卡死 |
| **400** | `ContextCompactionMiddleware` | `onReasoning` | 1. **超长工具结果剪裁**：单条工具返回值超过 `2,400` 字符时保留结构化摘要与首尾关键三元组/实体，防止长列表撑爆 `deepseek-flash` 上下文；<br>2. **多轮摘要压缩**：当会话上下文消息数 `> 16` 或估算字符/Token 超过模型上下文窗口配置阈值（默认保留最近 `6` 条完整消息、触发阈值为 `14` 条消息或 `12,000` 字符，可配置）时，异步调用模型对早期前缀提炼结构化学习摘要（已掌握概念、暴露薄弱点、已审批/拒绝的 HITL 决策），压回会话状态；压缩本身失败时记告警日志并截断过旧历史继续执行，绝不阻塞主答疑 |
| **300** | `PermissionAndHitlMiddleware` | `onActing` | 协同 `PermissionEngine` 对即将执行的每个工具调用做三态判定：`ALLOW` 直接放行；`DENY` 立即拒绝并写入不可执行说明；`ASK`（M3 HITL 写工具）暂停执行实际落库，创建 Redis 原子提案卡片并向 SSE 推送 `hitl_proposal`（及内部 `RequireUserConfirmEvent`）等待学生审批 |
| **200** | `EvidenceAndAntiCheatMiddleware` | `onActing` / `onAgent` | 1. 检查所有下游工具返回体，强制剥离或阻断任何意外出现的标准答案字段（`answer_json`、`correctOptions`、`correctAnswer`、`standardExplanation`）；<br>2. 汇总 `GraphEvidenceCoach` 返回的真实检索三元组集合作为本轮白名单；<br>3. 在 `AGENT_RESULT` / 输出文本边界执行最后一道脱敏扫描：拦截任何后台约束模板标识符及跨模式实验提示词，剔除模型擅自编造的伪三元组标注 |
| **100** | `SanitizedStudioBridgeMiddleware` | `onAgent` / `onReasoning` | （M4 接入，仅 `agentscope.studio.enabled=true` 生效）对脱敏后的工具名、实体名、匿名化会话 ID 与非敏感回答摘要执行异步非阻塞上报；异常与超时静默捕获 |

---

## 5. ACL 兼容 Redis 分布式会话持久化与自动压缩

### 5.1 为何必须采用 ACL 安全适配方案

实测 [`deploy/server/provision-data.sh`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/server/provision-data.sh#L104-L105)：生产环境中应用专用 Redis ACL 账户仅授予：
- **键空间限制**：`~slp:*`
- **命令白名单**：`+get +set +del +ping +hello +info`

而官方 `agentscope-extensions-redis:2.0.5` 的 `LettuceClientAdapter` 源码使用了 `RPUSH`、`LRANGE`、`LLEN`、`SADD`、`SMEMBERS`、`SCARD`、`EXISTS`、`SCAN`、`EVAL`，在线上环境中执行任何会话读写都会直接触发 Redis `NOPERM` 错误。因此本方案基于 `agentscope-core` 的 `AgentStateStore` 一等接口与平台现有的 `StringRedisTemplate`（Lettuce 连接池），实现 **`AclSafeRedisAgentStateStore`**：仅使用 `opsForValue().get`（`GET`）、`opsForValue().set(..., ttl)`（`SET EX`）、`opsForValue().setIfAbsent(..., ttl)`（`SET NX EX`）与 `delete`（`DEL`）。

### 5.2 全量 Redis Key 命名规范（100% 落在 `slp:as:*` 内）

| Key 模式（全带 `slp:` 前缀） | 数据格式 | TTL | 允许命令 | 用途说明 |
| :--- | :--- | :---: | :--- | :--- |
| `slp:as:state:{userId}:{sessionId}:{stateKey}` | JSON String | 24h | `GET` / `SET EX` / `DEL` | 存储 AgentScope `AgentState`、`memory_messages`、`permission_context` 等单值与列表状态 |
| `slp:as:meta:{userId}:{sessionId}` | JSON String (`Set<String>`) | 24h | `GET` / `SET EX` / `DEL` | 记录该会话关联的全部 `stateKey` 清单，使 `delete(userId, sessionId)` / `exists` 无需 `SCAN` 与 `SADD` |
| `slp:as:sessions:{userId}` | JSON String (有界 `List<String>`, 上限 50) | 7d | `GET` / `SET EX` / `DEL` | 维护用户活跃智能体会话索引，使 `listSessionIds(userId)` 无需全局 `SCAN` |
| `slp:as:ver:{userId}:{sessionId}:{stateKey}` | 数值 String | 24h | `GET` / `SET EX` / `DEL` | 乐观并发版本号，配合 `slp:as:lock:state:{userId}:{sessionId}` (`SET NX EX 5`) 原子化实现 `saveIfVersion` 无需 Lua `EVAL` |
| `slp:as:feynman:sess:{userId}:{sessionId}` | JSON String | 12h | `GET` / `SET EX` / `DEL` | 存储多轮费曼基准三元组证据快照、历史覆盖要点、误区记录与当前轮次 |
| `slp:as:hitl:prop:{userId}:{proposalId}` | JSON String | 900s | `GET` / `SET EX` / `DEL` | 存储 HITL 写提案实体、目标工具、参数、状态与生命周期时间戳 |
| `slp:as:hitl:owner:{proposalId}` | 纯文本 `userId` | 900s | `GET` / `SET EX` / `DEL` | 提案归属快速反查索引，精确区分 `404`（不存在/过期）与 `403`（非本人提案越权审批） |
| `slp:as:hitl:lock:{userId}:{proposalId}` | 锁标志 `"1"` | 15s | `SET NX EX` / `DEL` | 审批提交防双击并发互斥锁 |
| `slp:as:hitl:idem:{userId}:{proposalId}` | JSON String | 3600s | `GET` / `SET EX` | 幂等执行结果缓存，重复重放返回同结果或冲突语义 |
| `slp:as:obs:summary` / `slp:as:obs:traces` | JSON String | 24h | `GET` / `SET EX` | 管理端智能体观测台脱敏聚合指标与最近 100 条执行摘要环形列表 |

### 5.3 会话存储降级策略

- 默认配置 `agentscope.session.store=redis`；测试或离线轻量启动可配置为 `memory`。
- 当配置为 `redis` 且运行期发生 `DataAccessException`（网络抖动或临时不可达）：
  - `AclSafeRedisAgentStateStore` 捕获异常并将当前会话态读写降级写入本地有界缓存（`InMemoryAgentStateStore` 包装，最大容量 512 会话 LRU 淘汰），记录 WARN 日志并继续服务当前对话；
  - 绝不干扰 [`AiTokenRevocationChecker`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/security/AiTokenRevocationChecker.java#L17) 的 **Fail-Closed 安全红线**（鉴权模块独立保持 Redis 异常拒绝访问）。

---

## 6. 三态权限引擎与 HITL 写操作审批闭环

### 6.1 三态工具分级权限表（`PermissionContextState`）

| 权限级别 | 适用工具 / 操作范围 | 执行行为 |
| :--- | :--- | :--- |
| **`ALLOW`（自动放行）** | `call_learner_context_analyst`、`call_graph_evidence_coach`、`get_student_mastery_map`、`get_cognitive_learning_pathway`、`get_wrong_book_summary`、`get_due_spaced_reviews`、`get_today_study_plan`、`get_learning_recommendations`、`retrieve_course_knowledge_graph`、`get_prerequisite_path`、`get_published_micro_lesson` | 在当前学生 JWT 作用域内自动执行并写入轨迹事件 `tool_call` / `tool_result` |
| **`ASK`（强制 HITL 审批）** | 1. `propose_create_flashcard`（加入 V18 概念闪卡复习队列）<br>2. `propose_add_study_plan_item`（向今日学习计划追加任务）<br>3. `propose_create_learning_note`（沉淀辨析笔记与真实图谱溯源）<br>4. `propose_schedule_wrong_review`（将错题加入/优先调度间隔复习） | `PermissionEngine` 返回 `ASK`；工具**不直接写库**，而是写入 Redis `PENDING` 提案并推送 `hitl_proposal` SSE 事件；学生确认后经 `POST /api/ai/tutor/hitl/proposals/{id}/decision` 校验权限并幂等落库 |
| **`DENY`（严格禁止）** | 1. 任何未在白名单注册的工具名；<br>2. 跨学生 ID 数据参数（工具参数不接受外部传入 `userId`，强行只读后端 JWT）；<br>3. 管理员接口、修改 `knowledge_mastery` 分数、获取未作答题目标准答案、写 NebulaGraph 图数据库 | 立即被 `PermissionEngine`（最高优先级 `denyRules`）与 Tool 自检双重拦截并返回可读拒绝原因 |

### 6.2 HITL 提案原子状态机与全链路时序

```mermaid
stateDiagram-v2
    [*] --> PENDING: "Agent 调用 propose_* 生成提案 (TTL 900s)"
    PENDING --> LOCKED: "学生提交 decision + GET/SET NX EX 15 加锁"
    PENDING --> EXPIRED: "超过 900s TTL 或用户切入新请求自动作废"
    LOCKED --> APPROVED: "decision=APPROVE -> 调 learning-service 2xx -> 写回幂等结果与记忆"
    LOCKED --> REJECTED: "decision=REJECT -> 写回拒绝结果与原因至 Agent 记忆"
    LOCKED --> FAILED: "learning-service 暂时不可用 -> 释放锁, 保留错误原因"
    FAILED --> LOCKED: "学生点击重试 -> 重新加锁并携带相同 Idempotency-Key 执行"
```

```mermaid
sequenceDiagram
    autonumber
    participant S as "学生端 TutorView"
    participant AI as "ai-service (TutorCoordinator)"
    participant RD as "Redis (slp:as:hitl:*)"
    participant LS as "learning-service (8081)"

    S->>AI: "POST /api/ai/ask/stream (带着疑问提问 + JWT)"
    AI->>AI: "ReAct 推理并执行 ALLOW 查证工具"
    AI->>AI: "触发 propose_create_learning_note -> PermissionEngine 返回 ASK"
    AI->>RD: "SET slp:as:hitl:prop:{uid}:{pid} (PENDING, 900s) & owner 映射"
    AI-->>S: "SSE: hitl_proposal {proposalId, actionType, editableArgs, expiresAt}"
    AI-->>S: "SSE: delta & done (附带提案清单与待确认提示)"
    Note over S: "学生在对话流内预览/微调标题或内容并点击确认执行"
    S->>AI: "POST /api/ai/tutor/hitl/proposals/{pid}/decision (APPROVE + editedPayload)"
    AI->>RD: "校验 owner == currentUserId (非本人 403) + SET NX EX 15 加锁"
    AI->>LS: "POST /api/learning/notes (透传 Student JWT + X-Trace-Id + X-Idempotency-Key)"
    LS-->>AI: "201 Created {noteId}"
    AI->>RD: "更新状态为 APPROVED + 写回 Agent 会话记忆上下文"
    AI-->>S: "200 OK {status: APPROVED, targetId: noteId, summary}"
```

### 6.3 HITL 写提案下沉 `learning-service` 的 4 个落库闭环（0 新增 Flyway 迁移）

为彻底复用 `learning-service` 已验证的 V23 跨表写锁顺序与缓存失效逻辑，`ai-service` **禁止直连 MySQL**，全部走 HTTP 客户端透传学生 JWT + `X-Trace-Id` + `X-Idempotency-Key`：

1. **沉淀个人笔记（`propose_create_learning_note`）**：
   - 调用**现有**接口 `POST /api/learning/notes`（[`LearningNotesController`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/notes/LearningNotesController.java#L20)）；仅使用已查证的 `sectionId`/`knowledgePointId`、脱敏标题（`<=160` 字）与正文（含真实三元组来源标注，严禁夹带标准答案）。
2. **加入 V18 概念闪卡队列（`propose_create_flashcard`）**：
   - 在 [`FlashcardController`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/flashcard/FlashcardController.java) 与 [`FlashcardService`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/flashcard/FlashcardService.java) 新增 **`POST /api/flashcards/{knowledgePointId}/queue`**（`@PreAuthorize("hasRole('STUDENT')")`），校验知识点存在且所属课程已启用后复用现有 `FlashcardMapper.insertQueuedState(...)` 插入待复习排队状态并触发事务提交后缓存失效（无需改表，支持幂等重放返回当前卡片状态）。
3. **追加今日学习计划专项任务（`propose_add_study_plan_item`）**：
   - 在 [`StudyPlanController`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/studyplan/StudyPlanController.java) 与 [`StudyPlanService`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/studyplan/StudyPlanService.java) 新增 **`POST /api/study-plans/today/items`**（`@PreAuthorize("hasRole('STUDENT')")`），接收 `{ type: "REVIEW"|"READING"|"PRACTICE", targetId, title?, detail?, minutes? }`，校验对应启用资源存在、不重复插入同 `(type, targetId)`、必要时在预算范围内安全扩展或排队写入既有 `daily_study_plan` / `daily_study_task`（V6 既定表结构），严格复用既有用户行锁顺序避免死锁。
4. **优先调度错题间隔复习（`propose_schedule_wrong_review`）**：
   - 在 [`SpacedReviewController`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/SpacedReviewController.java) 与 [`SpacedReviewService`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/SpacedReviewService.java) 新增 **`POST /api/spaced-reviews/{wrongQuestionId}/prioritize`**（`@PreAuthorize("hasRole('STUDENT')")`），严格复用 `SpacedReviewService` 既有的 `USER_SYNC_LOCKS` 分段同步锁与 `wrong_question FOR UPDATE -> spaced_review_schedule` 锁定顺序（防 AB-BA 死锁），将本人该未掌握错题的 `due_at` 调度至即时到期（`now`）并开启 `ACTIVE` 状态且失效看板缓存。

**记忆回写闭环**：无论学生在前端点击「确认执行（APPROVE）」还是「暂不采纳（REJECT）」，`HitlProposalService` 均将该次审批动作的 `ConfirmResult` 语义摘要写入 `AclSafeRedisAgentStateStore` 对应会话上下文中，并更新挂起标记——保证下一轮学生继续提问“刚才那张闪卡/计划加好了吗”或要求换一个方案时，智能体能准确承接历史决策，绝不重复提出同一份被拒绝的提案。

---

## 7. API / SSE 扩展契约、观测台与学术合规脱敏边界

### 7.1 向后兼容的后端接口与 SSE 事件契约

1. **自由答疑输入输出扩展（兼容既有 [`AnswerRequest`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerRequest.java) 与 [`AnswerResponse`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerResponse.java)）**：
   - `AnswerRequest` 新增可选字段：`@Size(max = 64) String sessionId`、`Boolean socraticMode`（保留既有 1/2/4/5/6 参构造器完全兼容）。
   - `AnswerResponse` 新增可选字段（统一 `@JsonInclude(JsonInclude.Include.NON_NULL)`，不传或旧链路时返回 `null` 不污染现有结构）：
     - `String engine`（`"agentscope-java"` 或 `"legacy"`）
     - `Boolean socraticMode`
     - `List<AgentTraceStep> agentTrace`（脱敏步骤列表：`agentName`, `stepType`, `toolName`, `status`, `durationMs`, `summary`）
     - `List<HitlProposalView> hitlProposals`（待审批提案列表：`proposalId`, `toolName`, `actionType`, `title`, `summary`, `status`, `editablePayload`, `expiresAt`）
2. **`POST /api/ai/ask/stream` SSE 事件扩展协议**：
   - 完全保留原有 5 个事件名与字段语义：`status`、`knowledge`（保留 `entities` / `triples` / `hasEvidence` / `knowledgeMatched` / `provenance`）、`delta`、`done`、`error`（含 `traceId`）。
   - 增量扩展 **4 个结构化观测事件**（前端 [frontend/src/api/tutor.ts](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/api/tutor.ts) 回调透传给状态机，老客户端可直接忽略不影响阅读）：
     - `agent_step`：`{ stepId, agentName, phase, summary, durationMs?, traceId }`（如 `TutorCoordinator` 分派至 `LearnerContextAnalyst` / `GraphEvidenceCoach`）
     - `tool_call`：`{ callId, agentName, toolName, inputSummary }`（仅脱敏摘要参数，绝不输出敏感字段）
     - `tool_result`：`{ callId, toolName, status: "SUCCESS"|"EMPTY"|"BLOCKED"|"ERROR", outputSummary, durationMs }`
     - `hitl_proposal`：`{ proposalId, sessionId, toolName, actionType, title, summary, status: "PENDING", editablePayload, expiresAt }`
3. **HITL 提案查询与审批接口（`@PreAuthorize("hasRole('STUDENT')")`）**：
   - `GET /api/ai/tutor/hitl/proposals?sessionId=`：返回当前学生本人未过期的会话提案列表；
   - `POST /api/ai/tutor/hitl/proposals/{proposalId}/decision`：请求体 `{ decision: "APPROVE"|"REJECT", editedPayload?: Map<String, Object>, reason?: String }`，响应 `{ proposalId, status, targetType, targetId, message, updatedAt }`；非提案所有者强制返回 `403 Forbidden`，未登录 `401 Unauthorized`，已过期返回 `410 Gone`，并发竞争锁冲突返回 `409 Conflict`。
4. **多轮费曼接口扩展（[`FeynmanController`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanController.java)）**：
   - [`FeynmanEvaluateRequest`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluateRequest.java) 新增可选字段 `@Size(max = 64) String sessionId`、`Boolean resetSession`（保留旧 3 参构造器）；
   - [`FeynmanEvaluateResponse`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluateResponse.java) 新增可选字段（`@JsonInclude(NON_NULL)`）：`sessionId`、`Integer round`、`List<String> coveredDelta`、`Integer remainingMissingCount`、`Boolean converged`；
   - 新增 `POST /api/ai/feynman/sessions/{sessionId}/reset`（`@PreAuthorize("hasRole('STUDENT')")`），清空当前学生在 Redis 中的费曼上下文记忆并重置轮次计数。
5. **管理端原生「智能体观测台」接口（新增路径归入 `/api/ai/admin/**`，`AiSecurityConfig` 显式配置 `.requestMatchers("/api/ai/admin/**").hasRole("ADMIN")` + 类级 `@PreAuthorize("hasRole('ADMIN')")`）**：
   - `GET /api/ai/admin/agent-observability/summary`：返回脱敏统计总览（总调用数、Agentscope 启用比例、降级/离线比例、SubAgent 委派分布、各 Tool 成功率与 P95 耗时、HITL 提案总数/通过/拒绝/过期计数）；
   - `GET /api/ai/admin/agent-observability/traces?limit=30`：返回最近去标识化的执行摘要时间线（`traceId`、`anonUserTag` 如 `STU-8f2a`、`engine`、`socraticMode`、`totalDurationMs`、`subAgentsUsed`、`toolsCalled`、`outcomeStatus`、`createdAt`——**绝不含用户姓名、原问题全文、系统指令正文或回答全文**）；
   - `GET /api/ai/admin/agent-observability/studio-status`：返回 `{ studioEnabled, studioConnected, studioUrlConfigured, lastReportAt, lastErrorSummary }`（不泄露任何凭据）。

### 7.2 前端设计系统与界面集成规范

- **学生端（`/tutor`）**：保持现有 3 标签页（「自由答疑」「费曼自检」「教师答疑」）及 5 大顶层侧栏分组不变：
  - [TutorComposer.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorComposer.vue)：增加克制的「苏格拉底引导」开关芯片（与既有分步提示协同互斥展示状态提示）；
  - 新建 `TutorAgentTracePanel.vue`（引入 `TutorMessageList.vue` / `TutorAnswerCard.vue`）：流式阶段实时展示运行里程碑，完成后默认收起为简洁的状态条（例如“已协同 2 个智能体、完成 3 次真实查证 · 展开轨迹”），严格遵循 `styles-design-system.css`（0 `!important`，无紫蓝渐变，无白卡套白卡）；
  - 新建 `TutorHitlProposalCard.vue`：内联渲染 HITL 提案，支持微调笔记标题/正文或复习计划时长，点击「确认加入」/「暂不需要」后立即锁定态防双击并更新卡片结果徽章；
  - [FeynmanTeachBackPanel.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/FeynmanTeachBackPanel.vue)：支持保持同一知识点连续多轮追问（携带 `sessionId`、显示第 `N` 轮覆盖度演进与“本轮新补齐要点”，并提供“重置本轮记忆”按钮）。
- **管理端（`/admin/experiments?tab=agent-observability`）**：在 [`AdminExperimentCenterView.vue`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/AdminExperimentCenterView.vue) 新增第 4 个子标签 **「智能体观测台」**（对应同步 [`navigation.ts`](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/domain/navigation.ts) 的 `admin-experiments` 与 `ADMIN_TAB_CONFIG`），严格维持管理员 3 大顶层工作台导航结构不变，新增 `AdminAgentObservabilityView.vue` 并适配 `1440×900` / `1280×800` 双视口零横向溢出。

### 7.3 学术合规与零泄露硬红线矩阵

| 合规核查项 | 防护机制 | 归口守卫层 / 自动化测试 |
| :--- | :--- | :--- |
| **系统约束模板零泄露** | `RANKED` 后台私有约束标识符与规则句式绝不进入前端 `.vue`/`.ts`、SSE `agent_step`/`tool_result`、Redis `slp:as:*`、观测台 `traces` 及 Studio 上报数据；注意前端 UI 文案中**连“系统提示词”五字本身亦禁用**（统一改用“后台约束模板”/“内部配置”） | `EvidenceAndAntiCheatMiddleware`、`SanitizedStudioBridgeMiddleware`、`frontend/tests/compliance-guard.test.ts`、`ComplianceGuardTest.java` |
| **防作弊与禁止泄题** | 所有学情只读 Tool 与返回清洗器拦截并剔除 `answer_json`、未作答变式题标准选项与解析 | `LearningContextClient` 投影白名单 + `EvidenceAndAntiCheatMiddleware` + 后端单测 |
| **图谱证据真实性与 V19 闭环** | 仅允许引用并展示本次 `KnowledgeRetrievalEnhancer` 检索返回的三元组；在线 0 三元组下发 `knowledgeMatched=false` 正常触发 V19 教师转交；503 离线异常诚实返回错误不造假且不误建工单 | `GraphEvidenceCoach` + `AnswerStreamSession` + 回归测试 |
| **科研合规措辞规范** | 绝不宣称“机器学习知识追踪（BKT/DKT）”“AI 预测掌握度”“SM-2 遗忘曲线”“采集生理信号”“系统已降低认知负荷”等越界表述 | `frontend/tests/compliance-guard.test.ts` 扩展扫描新增全部 Vue 与 domain 文件 |

---

## 8. M1–M4 里程碑拆分、文件变更矩阵与门禁计划

> **施工纪律**：审批通过后，从 `fix/p0-backend-closure`（`efcdb3a`）切出独立分支 `feat/agentscope-v3-tutor`，严格按 M1 → M2 → M3 → M4 顺序推进。每个里程碑完成后**先跑全量四模块 Maven + Python Bridge + 前端 Vitest + 样式扫描 + Build + diff 检查**，确认全绿且工作区干净后再做一次或数次语义化本地提交（**暂不推送远程**）。

### 里程碑 M1：AgentScope Java 2.0.5 核心底座 + 多智能体读闭环 + 前端轨迹与苏格拉底开关

- **目标**：在不改变原有数据库与 Redis 状态存储的前提下，打通 `ReActAgent`（`TutorCoordinator`）+ 2 个专职 `SubAgent` + 9 个只读学情/图谱 Tool + 5 项基础 Middleware + `/api/ai/ask/stream` 增量轨迹事件 + 前端可折叠轨迹面板与苏格拉底模式开关，同时确保 `agentscope.enabled=false` 时 100% 退回稳健旧链路。
- **文件改动清单**：
  - **后端 `ai-service`**：
    - [pom.xml](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/pom.xml)：引入 `agentscope-bom:2.0.5`、`agentscope-core:2.0.5`（附带前述 8 项无用重型依赖 `<exclusion>`）与 `agentscope-extensions-model-openai:2.0.5`；
    - [application.yml](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/resources/application.yml)：新增 `agentscope.*`、`learning.service.base-url` 等配置段；
    - 新建 `edu.wfust.learning.ai.agent` 包：`AgentScopeProperties.java`、`AgentScopeModelFactory.java`、`LearningContextClient.java`（携带学生 JWT + `X-Trace-Id`）、`LearnerContextTools.java`（6 个只读 Tool）、`GraphEvidenceTools.java`（3 个只读 Tool）、`TutorAgentOrchestrator.java`（构建 Coordinator + 2 SubAgents + `streamEvents` 转换）、`AgentStreamTraceBridge.java`、`TraceAndMetricsMiddleware.java`、`InputGuardAndBudgetMiddleware.java`、`EvidenceAndAntiCheatMiddleware.java`、`AgentExecutionModels.java`；
    - 改造 [AnswerRequest.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerRequest.java)、[AnswerResponse.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerResponse.java)、[AiController.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AiController.java)、[AnswerService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerService.java)、[AnswerStreamSession.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerStreamSession.java)；
  - **前端 `frontend`**：
    - 更新 `src/api/tutor.ts`、`src/api/types.ts`、`src/domain/tutorChat.ts`；
    - 新建 `src/components/TutorAgentTracePanel.vue`；
    - 更新 [TutorComposer.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorComposer.vue)、[TutorMessageList.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorMessageList.vue)、[TutorAnswerCard.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorAnswerCard.vue)、[TutorView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/TutorView.vue)。
- **M1 验证焦点**：`mvn dependency:tree` 确认无 Redis/SQLite/Kubernetes/OSS 泄漏且无 Jackson/Reactor 冲突；单测覆盖 Coordinator+SubAgent 模拟流事件、只读 Tool 脱敏投影、503 诚实降级与零证据 V19 标记保留、`/api/ai/compare*` 未受影响、前端轨迹面板与苏格拉底状态渲染测试。

### 里程碑 M2：ACL 安全 Redis 会话持久化 + 上下文自动压缩 + 多轮费曼自检升级

- **目标**：落地完全兼容生产 Redis ACL 6 命令集的 `AclSafeRedisAgentStateStore`、第 3 个核心中间件 `ContextCompactionMiddleware`（超长工具输出裁剪 + 多轮历史摘要压缩）及多轮上下文记忆版费曼自检前后端升级。
- **文件改动清单**：
  - **后端 `ai-service`**：
    - 新建 `edu.wfust.learning.ai.agent.state`：`AclSafeRedisAgentStateStore.java`（支持 `redis` / `memory` 切换与运行期容错回退）、`AgentStateStoreConfiguration.java`；
    - 新建 `ContextCompactionMiddleware.java` 并挂载至 `TutorCoordinator` 与 `FeynmanDialogueAgent`；
    - 新建 `FeynmanDialogueAgent.java`、`FeynmanSessionStore.java`；升级 [FeynmanEvaluationService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java)、[FeynmanController.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanController.java)、[FeynmanEvaluateRequest.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluateRequest.java)、[FeynmanEvaluateResponse.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluateResponse.java)；
  - **前端 `frontend`**：
    - 更新 `src/api/tutor.ts`、`src/api/types.ts`、`src/components/FeynmanTeachBackPanel.vue`（多轮会话标识、覆盖度演进展示、重置本轮记忆）。
- **M2 验证焦点**：静态/单测断言 `AclSafeRedisAgentStateStore` 仅调用 `GET`/`SET EX`/`SET NX EX`/`DEL` 且全部键均以 `slp:as:` 开头；验证 Redis 故障回退 `InMemoryAgentStateStore`；验证长历史压缩触发、压缩异常静默降级、多轮费曼单轮旧契约兼容与白名单防编造回归。

### 里程碑 M3：三态权限引擎 + HITL 写操作审批闭环

- **目标**：启用 AgentScope `PermissionEngine`（`ALLOW`/`ASK`/`DENY`）+ `PermissionAndHitlMiddleware` + `HitlProposalService` 原子状态机，打通 4 个写提案工具经学生前端审批后幂等落库 `learning-service` 并回写 Agent 会话记忆的完整闭环。
- **文件改动清单**：
  - **后端 `learning-service`**（**0 新增迁移**）：
    - 扩展 `FlashcardController` / `FlashcardService`（`POST /api/flashcards/{knowledgePointId}/queue`）；
    - 扩展 `StudyPlanController` / `StudyPlanService`（`POST /api/study-plans/today/items`）；
    - 扩展 `SpacedReviewController` / `SpacedReviewService`（`POST /api/spaced-reviews/{wrongQuestionId}/prioritize`，复用 `USER_SYNC_LOCKS` + V23 锁序）；
  - **后端 `ai-service`**：
    - 新建 `edu.wfust.learning.ai.agent.hitl`：`AgentPermissionPolicy.java`、`PermissionAndHitlMiddleware.java`、`TutorWriteProposalTools.java`（4 个 `propose_*` 工具）、`HitlProposalModels.java`、`HitlProposalService.java`、`HitlProposalController.java`、`LearningWriteClient.java`（携带 JWT + `X-Trace-Id` + `X-Idempotency-Key`）；
  - **前端 `frontend`**：
    - 新建 `src/components/TutorHitlProposalCard.vue`；
    - 更新 `src/api/tutor.ts`、`src/api/types.ts`、`src/domain/tutorChat.ts`、`src/components/TutorAnswerCard.vue`、`src/components/TutorMessageList.vue`、`src/views/TutorView.vue`。
- **M3 验证焦点**：`learning-service` 与 `ai-service` 角色隔离 MVC 测试（匿名 401、管理员调学生 HITL 返回 403、学生 A 审批学生 B 提案严格返回 403）；并发双击加锁与幂等性测试；提案 900s 过期返回 410 测试；拒绝与确认结果回写 Agent 会话记忆及下一轮可感知测试；`ASKING` 挂起态未审批即切换新提问自恢复测试。

### 里程碑 M4：Studio 可选接入 + 原生观测台 + 部署对齐 + 全量门禁与文档收口

- **目标**：接入可选异步 `agentscope-extensions-studio`、完成管理端「智能体观测台」、对齐 Docker Compose 部署环境变量与资源配置，并执行全栈自动化门禁、Playwright 双视口验收与全仓文档同步。
- **文件改动清单**：
  - **后端 `ai-service`**：
    - [pom.xml](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/pom.xml)：按需增补 `agentscope-extensions-studio:2.0.5`；
    - 更新 `AiSecurityConfig.java`（严格 `/api/ai/admin/**` → `ADMIN`）；
    - 新建 `edu.wfust.learning.ai.agent.observability`：`AgentObservabilityService.java`（脱敏内存环形 + Redis 聚合）、`AdminAgentObservabilityController.java`、`SanitizedStudioBridgeMiddleware.java`、`AgentStudioLifecycle.java`（修复 URL 拼路径 bug，默认关闭且后台异步建连不阻塞启动）；
  - **前端 `frontend`**：
    - 新建 `src/views/AdminAgentObservabilityView.vue` 与单测；
    - 更新 `src/api/admin.ts`、`src/api/types.ts`、`src/domain/navigation.ts`、[AdminExperimentCenterView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/AdminExperimentCenterView.vue)；
    - 扩展 `frontend/tests/compliance-guard.test.ts` 与 `scripts/authenticated-ui-smoke.mjs`（新增 `tutor-agent-trace`、`tutor-hitl-card`、`admin-agent-observability` 双视口场景）；
  - **部署与全仓文档**：
    - 对齐 [compose.server.yml](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/compose.server.yml)、[compose.intranet.yml](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/compose.intranet.yml)、[.env.server.example](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/.env.server.example)、[.env.intranet.example](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/deploy/.env.intranet.example)（补全 `LEARNING_SERVICE_URL`、`AGENTSCOPE_ENABLED`、`AGENTSCOPE_SESSION_STORE`、`AGENTSCOPE_STUDIO_ENABLED`、`AGENTSCOPE_STUDIO_URL` 并按需保守调优 `ai-service` `MaxMetaspaceSize` / `mem_limit`）；
    - 同步更新 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md`、`docs/development/continuation-ledger.md`。
- **M4 终版全量硬门禁**（须全部实测通过并清理 `.ui-visual-review` 临时目录）：
  1. 后端四模块 Maven（Temurin JDK 21）：合计 **`>= 455`** passed，0 failures / 0 errors；
  2. Python Bridge：`.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` **`>= 34`** passed；
  3. 前端 Vitest：`npx vitest run --maxWorkers=2` **`>= 121` 文件 / `>= 509` passed**（含合规与设计契约）；
  4. 样式与构建：`node scripts/scan-vue-classes.mjs --check`（0 missing classes）、`git grep -n "!important" frontend/src/`（0 命中）、`npm run build`（0 error / 0 chunk warning）；
  5. Playwright 双视口（`1440×900` & `1280×800`）：**`>= 216`** 全场景通过、0 横向溢出；
  6. `git diff --check` 退出码 0，全仓仅在约定分支本地提交，**暂不推送远程**。
