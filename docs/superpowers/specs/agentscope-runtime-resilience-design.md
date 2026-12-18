# 基于 AgentScope Java 2.0.5 的生产级智能体运行时治理、断点续跑与高并发舱壁隔离架构设计

> **状态**：待审阅（模式 A：架构设计审批制 — 审批通过前不切分支、不修改任何业务源码）  
> **基准基线**：`master` @ `5543113`，Flyway `V24`（严格维持 24 个 SQL 迁移脚本），外部 `Mecha-QA` / `edc` / NebulaGraph `space_id=1,2` 只读边界锁定  
> **技术栈**：JDK 21（含 Virtual Threads）+ Spring Boot 3 + Project Reactor + `io.agentscope:2.0.5` + Spring Cloud Gateway + Redis 6/7（严格 6 命令 ACL 白名单）+ Python FastAPI (`python-knowledge-bridge`) + MySQL 8 + Vue 3 + TypeScript

---

## 1. 设计目标、既有底座复用与一票否决红线

### 1.1 五项生产级 Agent 运行时工程能力
在不推倒重构既有 AgentScope Java 2.0.5 多智能体底座的前提下，增量补齐五个面向真实高并发教学场景的运行时工程层能力：

1. **显式 Agent Loop 状态机、数据流与三类停止条件**：在 `agent/runtime/` 建立可审计、防非法跃迁的 `AgentLoopStateMachine`，显式建模 `CREATED -> ROUTING -> PLANNING -> REASONING -> ACTING -> OBSERVING -> PAUSED_FOR_HITL | PAUSED_FOR_STEER -> CONVERGED | STOPPED_BY_BUDGET | STOPPED_BY_ERROR | CANCELLED` 全生命周期与三类 `AgentStopReason`，经 SSE `loop_state` 事件与 `done` 元数据透出至前端轨迹面板。
2. **上层工程防护层增强（参数预校验 + 工具错误三分法分类重试 + 权限闭环）**：在 `ThreeStateToolPermissionMiddleware`（`order=300`）之后紧接 `ToolGuardAndRetryMiddleware`（`order=250`）与 `ToolRetryExecutor`，实施结构化参数预校验（零无效下游请求）、`TRANSIENT / VALIDATION / PERMISSION_OR_FATAL` 三分法错误治理（仅幂等只读工具在剩余预算内有限次指数退避+抖动重试）、连续错误熔断与重复死循环检测（`LOOP_DETECTED`）。
3. **三层上下文体系补齐（热消息 + 温摘要 + 冷外存 Artifact Offload）**：升级 `ToolOutputBoundMiddleware`（`order=400`）接入隔离 `ContextOffloadStore`（Redis `slp:as:offload:*` + 沙箱隐藏目录 `.ctx_offload/` + 有界内存降级），大工具输出无损卸载并替换为紧凑指针，新增只读基础设施工具 `read_offloaded_context(artifact_id, offset, limit)` 按需分段回读，同时更新 `ContextCompactionMiddleware` 摘要保留外存清单。
4. **步级快照（Step Checkpoint）断点续跑（Resume）与运行中用户中途改指令（Mid-run Steering）**：建立 ACL 安全 `AgentRunCheckpointStore` 与双通道 `MidRunSteeringCoordinator`，每步 `OBSERVING` 或 `PAUSED_*` 边界原子保存脱敏步级快照；支持流式运行期 `POST /api/ai/runs/{runId}/steer`（`APPEND` / `REDIRECT` / `ABORT`）与中断/暂停后的 `POST /api/ai/runs/{runId}/resume`（分布式租约互斥 + SSE 续跑）。
5. **高并发无状态调度、四域舱壁隔离（Bulkhead）与异步背压编排**：建立基于 JDK 21 虚拟线程 + 独立 `Semaphore` 与有界等待槽位的四域调度器 `AgentBulkheadDispatcher`（`INTERACTIVE_QA` / `TOOL_FANOUT` / `PPT_PIPELINE` / `COMPARE_EXPERIMENT`），叠加 Redis `slp:as:lease:*` 会话/运行租约与单学生并发配额保护；舱壁过载快速失败返回 `429 Too Many Requests` + `Retry-After`；SSE 断连立即级联取消上游并零泄漏释放资源；在管理端「智能体观测台」新增「运行时调度、容错与续跑监控」面板。

### 1.2 既有底座精确复用清单（严禁推倒重写）

| 模块 | 直接复用的既有类 / 组件 | 增量扩展方式（零破坏） |
|---|---|---|
| 编排、路由与规划 | `TutorAgentOrchestrator`, `HybridTutorIntentRouter`, `TutorIntent`, `TutorPlanAndExecuteService`, `AgentFanoutExecutor`, `PptPipelineOrchestrator`, `AnswerComparisonCoordinator` | `TutorAgentOrchestrator` 接入 `AgentLoopStateMachine`、步级快照、Steering 检查与 `executeResumeStream(...)`；`AgentFanoutExecutor`、`PptPipelineOrchestrator` 与 `AnswerComparisonCoordinator` 接入对应独立舱壁域（`COMPARE_EXPERIMENT` 仅做并发槽位隔离，内部逻辑 100% 物理隔离不走 AgentScope） |
| 中间件与防护 | `TraceAndMetricsMiddleware` (`600`), `InputGuardAndBudgetMiddleware` (`500`), `ToolOutputBoundMiddleware` (`400`), `ContextCompactionMiddleware` (`380`), `ThreeStateToolPermissionMiddleware` (`300`), `EvidenceAndAntiCheatMiddleware` (`200`), `ReadOnlyToolPermissionMiddleware` | 外层新增 `AgentLoopRuntimeMiddleware` (`650`)；权限之后新增 `ToolGuardAndRetryMiddleware` (`250`)；升级 `ToolOutputBoundMiddleware` 支持冷外存卸载；`ThreeStateToolPermissionMiddleware` 放行基础设施只读工具 `read_offloaded_context`（保持 `M1_ALLOWED_TOOLS` 11 项常量与 `TutorIntent.ALL_COORDINATOR_TOOLS` 10 项教学业务工具基数不变，零破坏已有单测） |
| 状态存储、外存与观测 | `AclSafeRedisAgentStateStore`, `BoundedInMemoryAgentStateStore`, `AgentStateSanitizer`, `HitlProposalService`, `AclSafeRedisHitlProposalStore`, `SessionWorkspaceFileService`, `AgentObservabilityStore`, `AgentObservabilityModels`, `AgentScopeProperties` | 复用 `AclSafeRedisAgentStateStore.sanitizeSegment(...)`、`AgentStateSanitizer.sanitizeState(...)` 与 `EvidenceAndAntiCheatMiddleware.scrubModelOutput(...)`；扩展 `AgentObservabilityStore` 与 `AgentObservabilityModels`（全部新增字段向后兼容旧版 Redis `slp:as:obs:overview` 快照反序列化） |
| 流式入口与安全 | `AiController`, `AnswerService`, `AnswerStreamSession`, `AiStreamConfiguration`, `AiFailure`, `AiExceptionHandler`, `AiSecurityConfig`, `GatewayRateLimitGlobalFilter` | `AiController` 与 `AnswerStreamSession` 接入 `INTERACTIVE_QA` 舱壁、分布式会话租约与 `runId` 透传；`AiExceptionHandler` 支持 `429` 附带 `Retry-After` 响应头；`AiSecurityConfig` 增加 `/api/ai/runs/**` `hasRole("STUDENT")`；网关已有 `Path=/api/ai/**` 自动透传 |
| 前端助教与管理端 | `TutorView.vue`, `TutorComposer.vue`, `TutorMessageList.vue`, `TutorAnswerCard.vue`, `TutorAgentTracePanel.vue`, `AdminAgentObservabilityView.vue`, `api/tutor.ts`, `api/types.ts`, `domain/tutorChat.ts`, `state/session.ts` | 增量扩展 SSE 事件消费（`loop_state` / `checkpoint_saved` / `run_steered`）、流式期中途改指令/暂停微交互条、卡片级断点续跑按钮与快照时间线、管理端「运行时调度、容错与续跑监控」面板；`session:changed` 同步清零活跃 `runId` 与续跑状态 |

### 1.3 必须死守的红线约束（一票否决）
1. **生产 Redis 6/7 命令 ACL 红线**：全部新增运行态 Key（`slp:as:run:*`、`slp:as:ckpt:*`、`slp:as:steer:*`、`slp:as:lease:*`、`slp:as:offload:*`、`slp:as:quota:*`）**严格仅使用单键命令 `GET`、`SET`（含 `EX`/`NX`）、`DEL`、`PING`**；严禁调用 `MGET`/`multiGet`、`HSET`/`HGET`、`RPUSH`/`LRANGE`、`SADD`/`ZADD`、`EXISTS`/`hasKey`、`SCAN`、`KEYS`、`EVAL`；所有存储均内置**有界内存降级实现**。
2. **零新增 Flyway 迁移与零重型外部依赖**：严格维持 **24** 个 SQL 脚本（`V24`）；不引入 Kafka、Temporal、Quartz 集群或 K8s Operator，100% 基于 JDK 21 + Spring Boot 3 + Project Reactor + Redis ACL 实现。
3. **鉴权、跨人防越权与零泄密红线**：
   - `/api/ai/runs/**` 全部接口双重声明 URL 级 `hasRole("STUDENT")` + 方法级 `@PreAuthorize("hasRole('STUDENT')")`（匿名 `401`，`ADMIN` `403`），并强制校验 `run.studentId == currentUserId`（跨学生访问/干预/续跑一律返回 `403`）；
   - 快照、冷外存与观测数据写入前必须经过 `AgentStateSanitizer` + `EvidenceAndAntiCheatMiddleware.scrubModelOutput` + `scrubToolAnswers`，严禁落库后台系统提示词、`localFiles` 全文、附件 Base64 或未作答题目标准答案；
   - `/api/ai/compare*` 实验对照链路保持 **100% 物理隔离**；保留 V19 在线 0 三元组转交教师、`503` 图谱离线诚实降级与 `DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)` 适配；
   - 前端严守 `0 !important`、`0 missing classes`、`0 chunk warning`、零原生 `v-html`、浅色/暗黑双主题一致、管理员 3 大顶层工作台不变与数字人抽屉避让。

---

## 2. 总体运行时架构与 Middleware 责任链分层

```mermaid
flowchart TB
    subgraph Client["前端 /tutor & 管理端观测台"]
        UI["TutorView / TutorComposer<br/>流式问答 · 中途改指令 · 暂停 · 断点续跑"]
        ObsUI["AdminAgentObservabilityView<br/>四域舱壁 · 停止分布 · 重试 · 外存 · 续跑监控"]
    end

    subgraph GW["learning-gateway :8080"]
        GWR["/api/ai/** 路由 + JWT 撤销单键 GET + 限流"]
    end

    subgraph AI["ai-service :8082 (JDK 21 Virtual Threads + AgentScope 2.0.5)"]
        subgraph Bulkhead["AgentBulkheadDispatcher (四域舱壁隔离)"]
            B1["INTERACTIVE_QA<br/>(问答 & Resume 快通道)"]
            B2["TOOL_FANOUT<br/>(并行子智能体 IO)"]
            B3["PPT_PIPELINE<br/>(管理端低并发重任务)"]
            B4["COMPARE_EXPERIMENT<br/>(科研对照独立槽位 · 物理隔离)"]
        end

        Lease["DistributedSessionLeaseManager<br/>slp:as:lease:* + 单用户活跃 Run 配额"]
        Orch["TutorAgentOrchestrator & AgentRunService<br/>AgentLoopStateMachine · MidRunSteering · Resume"]

        subgraph MW["AgentScope Middleware 责任链 (order 从外到内)"]
            M650["650 AgentLoopRuntimeMiddleware<br/>状态跃迁 · 预算/死循环硬停 · 步级快照 · Steering 消费"]
            M600["600 TraceAndMetricsMiddleware<br/>MDC TraceId · 轨迹与 Plan 同步"]
            M500["500 InputGuardAndBudgetMiddleware<br/>不可信定界符 · 苏格拉底 · 剩余超时"]
            M400["400 ToolOutputBoundMiddleware<br/>热/冷阈值判定 -> ContextOffloadStore 卸载指针"]
            M380["380 ContextCompactionMiddleware<br/>热消息 -> 温摘要 + 外存清单保留"]
            M300["300 ThreeStateToolPermissionMiddleware<br/>ALLOW / ASK(HITL) / DENY(含动态裁剪与越权)"]
            M250["250 ToolGuardAndRetryMiddleware<br/>参数预校验 · 三分法分类重试 · 熔断 · 死循环检测"]
            M200["200 EvidenceAndAntiCheatMiddleware<br/>屏蔽标准答案键 · 出口清洗后台标记"]
        end

        Stores[("Redis 6/7 ACL (仅 GET/SET/DEL) + 内存降级<br/>slp:as:state / run / ckpt / steer / lease / offload / obs")]
    end

    UI -->|"POST /ask/stream · /runs/{id}/steer · /runs/{id}/resume"| GW
    ObsUI -->|"GET /api/ai/admin/agent-observability/overview"| GW
    GW --> B1
    B1 --> Lease --> Orch --> M650 --> M600 --> M500 --> M400 --> M380 --> M300 --> M250 --> M200
    Orch <--> Stores
    M400 <--> Stores
    M650 <--> Stores
```

---

## 3. 能力 1：显式 Agent Loop 状态机、数据流与三类停止条件

### 3.1 `AgentLoopState` 状态机与合法跃迁图

新增包 `edu.wfust.learning.ai.agent.runtime`，核心类：`AgentLoopState`、`AgentStopReason`、`AgentStopCategory`、`AgentLoopTransition`、`AgentLoopStateMachine`。

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> ROUTING: "开始意图路由"
    CREATED --> REASONING: "从快照恢复续跑 (Resume)"
    CREATED --> STOPPED_BY_ERROR: "前置探针 503 / 参数失败"
    CREATED --> CANCELLED: "排队/初始化前断连"

    ROUTING --> PLANNING: "命中复合目标或 /plan"
    ROUTING --> REASONING: "单步直连 / 一跳 HITL / Fanout 预查"
    ROUTING --> STOPPED_BY_ERROR: "前置异常"
    ROUTING --> CANCELLED: "客户端断连"

    PLANNING --> REASONING: "计划创建并完成前置聚合"
    PLANNING --> PAUSED_FOR_STEER: "规划期收到 ABORT"
    PLANNING --> STOPPED_BY_ERROR: "前置图谱 503 或异常"
    PLANNING --> CANCELLED: "客户端断连"

    REASONING --> ACTING: "LLM 发起工具调用"
    REASONING --> CONVERGED: "LLM 输出无工具终答"
    REASONING --> PAUSED_FOR_STEER: "beforeReasoning 消费 ABORT"
    REASONING --> STOPPED_BY_BUDGET: "maxSteps / 超时 / Token / LOOP_DETECTED"
    REASONING --> STOPPED_BY_ERROR: "模型/图谱不可恢复异常"
    REASONING --> CANCELLED: "客户端断连"

    ACTING --> OBSERVING: "本步工具批完成"
    ACTING --> STOPPED_BY_BUDGET: "连续错误熔断 / 死循环拦截"
    ACTING --> STOPPED_BY_ERROR: "图谱 503 或致命故障"
    ACTING --> CANCELLED: "客户端断连"

    OBSERVING --> REASONING: "保存步级快照 · 继续下一轮推理 (含 APPEND/REDIRECT)"
    OBSERVING --> PAUSED_FOR_HITL: "存在待人工审批的挂起操作"
    OBSERVING --> PAUSED_FOR_STEER: "afterActing 消费 ABORT"
    OBSERVING --> CONVERGED: "Plan 全部步骤收敛或已有终答"
    OBSERVING --> STOPPED_BY_BUDGET: "步数/时间预算耗尽"
    OBSERVING --> CANCELLED: "客户端断连"

    PAUSED_FOR_HITL --> REASONING: "Resume 恢复执行"
    PAUSED_FOR_STEER --> REASONING: "Resume 恢复执行"

    CONVERGED --> [*]
    STOPPED_BY_BUDGET --> [*]
    STOPPED_BY_ERROR --> [*]
    CANCELLED --> [*]
```

**强约束守卫**：
- 终态集合 `TERMINAL_STATES = {CONVERGED, STOPPED_BY_BUDGET, STOPPED_BY_ERROR, CANCELLED}`：进入任意终态后，**同一实例禁止任何回跳**（非法跃迁抛出 `IllegalStateException` 或在幂等保护下被拒绝记录，绝不污染轨迹）；
- 可挂起续跑态 `RESUMABLE_STATES = {PAUSED_FOR_HITL, PAUSED_FOR_STEER, STOPPED_BY_BUDGET, STOPPED_BY_ERROR, CANCELLED}`（当且仅当已保存至少 1 个有效步级快照时可经 `resume` 重建新状态机从 `checkpoint.stepIndex + 1` 继续）；
- 每次跃迁生成不可变 `AgentLoopTransition(stepIndex, fromState, toState, stopReason, toolName, tokenEstimate, durationMs, summary, timestamp)`，摘要经 `EvidenceAndAntiCheatMiddleware.scrubModelOutput(...)` 清洗。

### 3.2 三类显式停止条件表（`AgentStopCategory` + `AgentStopReason`）

| 停止大类 (`AgentStopCategory`) | 具体停止原因 (`AgentStopReason`) | 对应终态 / 挂起态 | 触发判据 | 默认可续跑 (`resumable`) |
|---|---|---|---|---|
| `NORMAL_CONVERGED` | `FINAL_ANSWER` | `CONVERGED` | LLM 输出无工具调用的自然终答 | `false` |
| `NORMAL_CONVERGED` | `PLAN_COMPLETED` | `CONVERGED` | Plan-and-Execute 所有步骤收敛且输出终答 | `false` |
| `SAFETY_OR_BUDGET_LIMIT` | `MAX_STEPS_EXCEEDED` | `STOPPED_BY_BUDGET` | `stepIndex >= properties.getRuntime().getMaxLoopSteps()`（默认 `8`） | `true` |
| `SAFETY_OR_BUDGET_LIMIT` | `TIME_BUDGET_EXCEEDED` | `STOPPED_BY_BUDGET` | 单轮剩余时间低于安全推理阈值（`< 1500ms`）或总预算超时 | `true` |
| `SAFETY_OR_BUDGET_LIMIT` | `TOKEN_BUDGET_EXCEEDED` | `STOPPED_BY_BUDGET` | 单轮累计估算 Token 超过 `maxTokensPerRun`（默认 `16000`） | `true` |
| `SAFETY_OR_BUDGET_LIMIT` | `TOOL_CIRCUIT_OPEN` | `STOPPED_BY_BUDGET` | 单轮内工具连续失败达到熔断阈值（默认 `3` 次） | `true` |
| `SAFETY_OR_BUDGET_LIMIT` | `LOOP_DETECTED` | `STOPPED_BY_BUDGET` | 同 `(toolName + canonicalArgsHash)` 连续重复调用/失败达到阈值（默认 `2` 次） | `true` |
| `EXTERNAL_OR_HUMAN_INTERRUPT` | `HITL_CONFIRMATION_REQUIRED` | `PAUSED_FOR_HITL` | 触发写提案/人工确认挂起需要等待学生审批后再继续 | `true` |
| `EXTERNAL_OR_HUMAN_INTERRUPT` | `USER_STEER_ABORT` | `PAUSED_FOR_STEER` | 学生在运行中发送 `mode=ABORT` 主动暂停并保留快照 | `true` |
| `EXTERNAL_OR_HUMAN_INTERRUPT` | `CLIENT_DISCONNECTED` | `CANCELLED` | SSE 客户端主动断开 / 切换页面 / 点击硬停止 | `true`（若有快照） |
| `SYSTEM_ERROR`（归入异常收敛） | `KNOWLEDGE_UNAVAILABLE` | `STOPPED_BY_ERROR` | Bridge / NebulaGraph 离线 `503`（严格透出，不伪造答案） | `true` |
| `SYSTEM_ERROR`（归入异常收敛） | `UNRECOVERABLE_ERROR` | `STOPPED_BY_ERROR` | 鉴权失败、模型不可达或其他未捕获运行时错误 | `true`（若有快照） |

> 注：当系统在 `CONVERGED` 前生成了 HITL 待确认提案卡片（现有 `ASK` 写提案仍可附带中文引导回复自然结束本轮）时，若为纯提案卡片引导回复则终态记 `CONVERGED` + `FINAL_ANSWER`（兼容现有全部 HITL 交互体验）；若某步明确挂起等待人工确认后再执行后续 Plan 步骤（`Plan` 中 `HITL_WRITE` 后仍有依赖步骤或 `workspace.writePermission=ask` 挂起），则标记 `PAUSED_FOR_HITL` + `HITL_CONFIRMATION_REQUIRED`，支持审批后一键 `resume`。

### 3.3 新增 SSE 事件 `loop_state` 与 `done` 扩展字段

- **SSE `loop_state` 事件载荷**（严格增量，不影响现有 `status`/`knowledge`/`intent_routed`/`plan_created`/`plan_step_updated`/`agent_step`/`tool_call`/`tool_result`/`hitl_proposal`/`workspace_file_updated`/`delta`/`done`/`error`）：
```json
{
  "runId": "run_8f2a9c10b4e14d7c",
  "stepIndex": 2,
  "fromState": "ACTING",
  "toState": "OBSERVING",
  "stopCategory": null,
  "stopReason": null,
  "toolName": "retrieve_course_knowledge_graph",
  "tokenEstimate": 1420,
  "durationMs": 318,
  "summary": "已完成第 2 步工具观测并保存脱敏快照",
  "checkpointSaved": true,
  "timestamp": "2026-12-18T10:30:12.410Z"
}
```
- **`AnswerResponse`（即 SSE `done` 与 `/api/ai/ask` 响应）新增 `@JsonInclude(NON_NULL)` 可选字段**：
  - `runId`: `String`
  - `finalLoopState`: `String`（如 `"CONVERGED"` / `"PAUSED_FOR_STEER"` / `"STOPPED_BY_BUDGET"`）
  - `stopReason`: `String`（如 `"FINAL_ANSWER"` / `"LOOP_DETECTED"` / `"USER_STEER_ABORT"`）
  - `checkpointCount`: `Integer`
  - `resumable`: `Boolean`
  - 保留全部既有 6 个 `AnswerResponse` 重载构造函数，旧单测与旧客户端零回归。

---

## 4. 能力 2：上层工程防护层（参数预校验 + 工具错误三分法重试 + 权限闭环）

### 4.1 `ToolGuardAndRetryMiddleware`（`order = 250`）核心职责

挂载在 `ThreeStateToolPermissionMiddleware`（`order = 300`）之后、`EvidenceAndAntiCheatMiddleware`（`order = 200`）之前。

#### 1) 结构化参数预校验（`ToolParameterValidator`）
在发起任何下游 HTTP / 文件系统 / 图谱调用前，对模型生成的 `ToolUseBlock.getInput()` 执行确定性校验：

| 工具名 | 必填与类型规则 | 边界与防注入规则 | 失败纠偏行为（`0` 次下游请求） |
|---|---|---|---|
| `get_student_mastery_map` / `get_cognitive_learning_pathway` | `course_id` 可选 | 若传入，必须为正整数（`> 0` 且 `<= 1_000_000_000`）；拒绝 `<= 0`、小数或非数字字符串 | 拦截并返回：`参数校验未通过(VALIDATION)：course_id 若未知请直接省略(传 null)，严禁传入 0、负数或非数字。` |
| `get_wrong_book_summary` | `course_id` 可选、`limit` 可选 | `course_id` 若传须 `> 0`；`limit` 范围 `[1, 30]` | 返回合法范围提示 |
| `get_prerequisite_path` | `knowledge_point_id` 必填 | 必须为正整数 `> 0` | 返回：`请先通过学情工具获取真实 knowledge_point_id，或改用 retrieve_course_knowledge_graph 按概念名称检索。` |
| `get_published_micro_lesson` | `course_id`、`section_id` 均必填 | 均必须为正整数 `> 0` | 返回必填正整数纠偏提示 |
| `retrieve_course_knowledge_graph` | `query` 必填 | `1 <= length <= 500`；拦截闭合标签注入片段；`entities` 若传须 `<= 300` 字 | 返回精简检索词提示 |
| `workspace_write_file` / `workspace_patch_file` / `workspace_read_file` | `filename` 必填 | 复用 `SessionWorkspaceFileService.isSafeWorkspaceFilename`（禁止 `..`、`/`、`\`、隐藏前缀、非白名单后缀）；`content <= 256KB`；`target_snippet` 非空且 `<= 32KB` | 拦截并提示正确后缀（`.md`/`.mmd`/`.csv`/`.txt`）与安全文件名规则 |
| `read_offloaded_context` | `artifact_id` 必填 | `artifact_id` 必须匹配 `^ctx_[a-f0-9]{12,24}$`；`offset >= 0`；`limit` 范围 `[200, 3000]` | 返回合法 `artifact_id` 与分页范围提示 |
| 全部 4 个 `propose_*` 工具 | 已由 `ThreeStateToolPermissionMiddleware` 做业务参数校验 | 此处额外兜底非正整数 ID 与超长字符串截断检查 | 保持现有 `ASK` 提案体验 |

> **关键实现细节（保障 `AgentScope 2.0.5` `tool_call_id` 完整配对）**：  
> 经 `javap` 核实 `ReActAgent$CallExecution.actingStream(...)`，若中间件在 `onActing` 阶段拦截了非法 `ToolUseBlock` 且不转发给 `next.apply(...)`，`ReActAgent` 不会自动将其结果写入 `AgentState.contextMutable()`。因此当 `ctx != null && ctx.getAgentState() != null` 时，`ToolGuardAndRetryMiddleware` 拦截非法调用后必须：
> 1. 使用 `MessageUtils.replaceToolUseBlocks(state.contextMutable(), Map.of(callId, call.withState(ToolCallState.FINISHED)))` 闭合该 `ToolUseBlock`；
> 2. 向 `state.contextMutable()` 追加配对的 `ToolResultMessage(ToolResultBlock.text(guidance).withIdAndName(callId, toolName).withState(ToolResultState.ERROR))`；
> 3. 向下游事件流发出合成 `ToolResultStartEvent` -> `ToolResultTextDeltaEvent` -> `ToolResultEndEvent(ERROR)` 以便 `TraceAndMetricsMiddleware` 与观测台完整记录。  
> 如此实现**真正零下游 HTTP 消耗 + 100% DeepSeek `tool_call_id` 协议合规**。

#### 2) 工具错误三分法分类与分级重试策略（`ToolErrorCategory` + `ToolRetryExecutor`）

引入内部结构化异常 `ClassifiedToolException(ToolErrorCategory category, int httpStatus, String errorCode, String guidanceMessage, Throwable cause)`，并仅在 `StudentRequestContext.isToolGuardEnabled()` 为 `true`（即受 `TutorAgentOrchestrator` 管理执行期）由 `LearningContextClient` / 工具层抛出（独立单测直接调用 `LearningContextClient` 时保持原有友好字符串返回，100% 兼容既有单测）：

| 错误分类 (`ToolErrorCategory`) | 识别信号 | 重试策略 | 下游与状态机行为 |
|---|---|---|---|
| **`TRANSIENT`**（瞬时故障） | `HttpTimeoutException`、`ConnectException`、`SocketTimeoutException`、HTTP `408` / `429` / `502` / `503`（非图谱整体离线）/ `504` | **仅限 `IDEMPOTENT_READ_ONLY_TOOLS` 白名单内工具**执行最多 `2` 次指数退避 + `±25%` 随机抖动重试（基础 `200ms`，倍增 `2x`，即约 `200ms` / `400ms`）；每次重试前检查 `reqCtx.remainingTimeout() > 1500ms` 且未收到 `ABORT`；**写操作/提案/工作区写工具 `0` 次重试** | 重试成功计入 `toolRetrySuccesses`；耗尽仍失败返回降级说明并递增连续失败计数 |
| **`VALIDATION`**（参数/业务语义错） | 前置 `ToolParameterValidator` 失败、HTTP `400` / `404` / `422`、JSON 语法或字段类型错 | **`0` 次重试** | 立即转换为结构化中文纠偏提示返还 LLM 自主修复（例如 `404` 课程不存在提示省略 `course_id`） |
| **`PERMISSION_OR_FATAL`**（越权/不可恢复） | HTTP `401` / `403`、`PermissionBehavior.DENY`、以及 **`KnowledgeServiceUnavailableException`（NebulaGraph / Bridge 离线 `503`）** | **`0` 次重试** | 立即短路；其中 `KnowledgeServiceUnavailableException` **原样向上抛出**以严格保留 `503 KNOWLEDGE_UNAVAILABLE` 诚实降级与 V19 不误建工单红线；其余致命错递增熔断计数与脱敏审计 |

**`IDEMPOTENT_READ_ONLY_TOOLS` 白名单（仅此集合允许 `TRANSIENT` 重试）**：
`get_student_mastery_map`, `get_cognitive_learning_pathway`, `get_wrong_book_summary`, `get_due_spaced_reviews`, `get_today_study_plan`, `get_learning_recommendations`, `get_prerequisite_path`, `get_published_micro_lesson`, `workspace_list_files`, `workspace_read_file`, `read_offloaded_context`。  
（`retrieve_course_knowledge_graph` 若触发 `KnowledgeServiceUnavailableException` 按 `PERMISSION_OR_FATAL` 零重试诚实透出 `503`；`propose_*`、`workspace_write_file`、`workspace_patch_file` 严禁自动重试。）

#### 3) 重复死循环检测与连续失败熔断
- **死循环检测（`LOOP_DETECTED`）**：对每次调用计算规范签名 `toolName + ":" + sha256(canonicalSortedJson(args))`。单轮内同一签名连续重复调用（无论是否失败）达到 `maxIdenticalToolCalls = 2` 次（可配置），直接拦截当前调用、记录观测计数、在 `reqCtx` 置 `loopDetected = true`，由 `AgentLoopRuntimeMiddleware` 在当前步结束后以 `STOPPED_BY_BUDGET` + `LOOP_DETECTED` 安全收敛，避免小参数模型陷入无限调工具死循环。
- **连续失败熔断（`TOOL_CIRCUIT_OPEN`）**：单轮内连续工具执行失败（`TRANSIENT` 耗尽 / `PERMISSION_OR_FATAL` / `VALIDATION` 反复错）达到 `circuitBreakerThreshold = 3` 次（任一次工具成功即清零），立刻熔断置 `toolCircuitOpen = true`，状态机安全收敛。

---

## 5. 能力 3：三层上下文体系补齐（热消息 + 温摘要 + 冷外存 Artifact Offload）

### 5.1 三层上下文协同模型

| 层级 | 负责组件 | 存储介质与隔离边界 | 触发阈值与容量控制 | 脱敏与安全保障 |
|---|---|---|---|---|
| **L1 热上下文（Hot）** | `AclSafeRedisAgentStateStore` + 最近消息窗口 | Redis `slp:as:state:{userId}:{sessionId}:agent_state`（TTL `24h`） | 最近 `keepRecentMessages = 6` 条，单工具热输出 `<= toolOutputMaxChars`（默认 `2400` 字） | `AgentStateSanitizer` 剔除 `SYSTEM`、折叠 `localFiles` 全文与图片 Base64 |
| **L2 温摘要（Warm）** | `ContextCompactionMiddleware` (`order=380`) | `AgentState.summary` 字段 | 超过 `12` 条消息或 `12000` 字符时按完整轮次压缩，不拆散 `tool_use`/`tool_result` 配对 | 新增保留本会话活跃冷外存 `artifactId` 清单摘要 |
| **L3 冷外存（Cold Offload）** | `ToolOutputBoundMiddleware` (`order=400`) + `ContextOffloadStore` + `ContextOffloadTools` | 优先 Redis 单键 `slp:as:offload:{userId}:{sessionId}:{artifactId}`（仅 `GET`/`SET EX`/`DEL`，TTL `24h`）；大体积超 Redis 单键预算或 Redis 不可用时落盘 `{workspaceBaseDir}/{userId}/{sessionId}/.ctx_offload/{artifactId}.txt`（隐藏目录不暴露给用户工作区列表）；再降级为有界内存 LRU | 当某条 `TOOL` 输出长度 `> offloadThresholdChars`（默认与 `toolOutputMaxChars=2400` 对齐）且长度 `<= maxOffloadChars`（默认 `65536` 字）时自动无损卸载 | 卸载写入前强制执行 `scrubToolAnswers` + `scrubModelOutput`，严禁将标准答案或系统提示词写入冷外存 |

### 5.2 冷外存紧凑指针格式与幂等卸载机制
- **卸载发生时机**：在 `ToolOutputBoundMiddleware.onReasoning(...)` 扫描 `MsgRole.TOOL` 时执行（同时回写修改 `ctx.getAgentState().contextMutable()` 中对应 `ToolResultBlock`），并基于 `toolCallId` 在 `StudentRequestContext` 记录 `offloadedByCallId` 映射，确保同一工具输出在多轮推理中**只卸载一次、绝不重复生成新 `artifactId`**。
- **热上下文替换指针模板**：
```text
[已卸载至会话冷外存 artifactId=ctx_9a4c1f0e2b7d1a88, 原始长度=5842字, 来源工具=get_student_mastery_map]
前置摘要：<脱敏后的前 360 字内容...>
如需查看完整分段细节，请调用只读工具：read_offloaded_context(artifact_id="ctx_9a4c1f0e2b7d1a88", offset=0, limit=1500)
```
- **新增只读基础设施工具 `read_offloaded_context`（`ContextOffloadTools`）**：
  - `@Tool(name = "read_offloaded_context")`
  - 参数：`artifact_id`（必填）、`offset`（可选，默认 `0`）、`limit`（可选，默认 `1500`，上限 `3000`）；
  - 强绑定 `ctx.userId()` 与 `ctx.rawSessionId()`：即使模型伪造或猜到其他用户的 `artifactId`，因 Key 含 `{userId}:{sessionId}` 前缀且强制核验归属，跨用户/跨会话一律返回无权访问错误；
  - 返回结构含当前分段文本、`offset`、`returnedChars`、`totalChars`、`hasMore`、`nextOffset`；
  - 权限配置：在 `ThreeStateToolPermissionMiddleware` 中始终作为 `ALLOW` 基础设施工具（总控与子智能体均可调用），不计入 `TutorIntent.ALL_COORDINATOR_TOOLS` 10 个教学业务工具基数，避免影响现有意图裁剪统计与单测断言。

---

## 6. 能力 4：步级快照（Step Checkpoint）、Mid-run Steering 与断点续跑（Resume）

### 6.1 Redis 6/7 ACL 安全键设计（全量仅使用 `GET` / `SET EX` / `SET NX EX` / `DEL`）

| Redis Key 模板 | 命令集合 | 默认 TTL | 存储载荷与安全约束 |
|---|---|---|---|
| `slp:as:run:{userId}:{runId}` | `GET`, `SET EX`, `DEL` | `24h` | `AgentRunRecord` JSON：运行元信息、当前状态、停止原因、已保存步号列表 `checkpointSteps[]`、最近脱敏摘要、意图路由与 Plan 视图 |
| `slp:as:run:owner:{runId}` | `GET`, `SET EX`, `DEL` | `24h` | 纯字符串 `{userId}`：用于 `/api/ai/runs/{runId}/**` 的 O(1) 跨学生越权防线（不匹配直接 `403`） |
| `slp:as:ckpt:{userId}:{runId}:s{step}` | `GET`, `SET EX`, `DEL` | `24h` | `AgentStepCheckpoint` JSON：单步脱敏快照（`stepIndex`, `loopState`, `stopReason`, `intentRoute`, `executionPlan`, `allowedTriples`, `entities`, `workspaceFileSummaries`, `offloadedArtifactIds`, `partialAnswer`, `traceSteps`, `sanitizedStateJson`）；经 `AgentStateSanitizer` 清洗且单键上限 `131072 B` |
| `slp:as:steer:{runId}` | `GET`, `SET EX`, `DEL` | `15m` | `SteeringSignalQueue` JSON（最多 8 条信号）：`[{steerId, studentId, mode, instruction, createdAt, consumed}]`；支持跨节点投递 |
| `slp:as:lease:session:{userId}:{sessionId}` | `GET`, `SET NX EX`, `SET EX`, `DEL` | `45s`（每 `15s` 续约） | `{nodeId}:{runId}`：多实例下同会话写互斥租约；节点宕机 `45s` 后自动释放，另一实例无缝接管 |
| `slp:as:lease:run:{runId}` | `GET`, `SET NX EX`, `SET EX`, `DEL` | `45s`（每 `15s` 续约） | `{nodeId}:{attemptId}`：防止同 `runId` 并发重复 `resume`（冲突返回 `409 RUN_ALREADY_ACTIVE`） |
| `slp:as:offload:{userId}:{sessionId}:{artifactId}` | `GET`, `SET EX`, `DEL` | `24h` | 脱敏后的大工具完整文本（超 `128 KB` 退至沙箱隐藏目录 `.ctx_offload/`） |
| `slp:as:quota:user:{userId}` | `GET`, `SET EX`, `DEL` | `5m` | `{activeRuns: [{runId, nodeId, expiresAt}]}`：单学生跨实例并发活跃 Run 软配额（默认 `<= 2`，过期条目读时自动剔除防泄漏） |

> 所有动态分段均经 `AclSafeRedisAgentStateStore.sanitizeSegment(...)` 清洗防键名注入；若 `agentscope.session.store=memory` 或 Redis 瞬时不可达，全部组件平滑降级至各自有界内存存储（`BoundedInMemory*`），绝不拖垮主问答链路。

### 6.2 Mid-run Steering 与 Checkpoint Resume 时序图

```mermaid
sequenceDiagram
    actor Student as 学生浏览器 (/tutor)
    participant AI as ai-service 节点 A
    participant Redis as Redis ACL (GET/SET/DEL)
    participant AI2 as ai-service 节点 B (无状态接管)

    Student->>AI: POST /api/ai/ask/stream (sessionId, question)
    AI->>Redis: SET NX EX slp:as:lease:session:{u}:{s} (45s)
    AI-->>Student: SSE status + loop_state(CREATED->ROUTING->REASONING, runId)
    AI->>AI: Step 1: ACTING -> OBSERVING (工具查证完成)
    AI->>Redis: SET EX slp:as:ckpt:{u}:{runId}:s1 (脱敏步级快照)
    AI-->>Student: SSE loop_state(OBSERVING) + checkpoint_saved(step=1)

    par 运行中途改指令 (Mid-run Steering)
        Student->>AI: POST /api/ai/runs/{runId}/steer {mode:"REDIRECT", instruction:"改用表格对比"}
        AI->>Redis: GET slp:as:run:owner:{runId} (校验 studentId==当前用户)
        AI->>Redis: SET EX slp:as:steer:{runId} (写入指令队列)
        AI->>AI: 唤醒本地 ActiveRunRegistry 信号
        AI-->>Student: HTTP 202 {accepted:true, deliveredLocally:true}
    end

    AI->>AI: beforeReasoning / afterActing 边界消费 Steering
    AI-->>Student: SSE run_steered(mode="REDIRECT") + plan_step_updated(旧步 SKIPPED)
    alt 用户触发 ABORT 暂停或节点 A 异常中断
        AI->>Redis: SET EX slp:as:ckpt:{u}:{runId}:s2 (loopState=PAUSED_FOR_STEER)
        AI->>Redis: DEL slp:as:lease:session:{u}:{s}
        AI-->>Student: SSE loop_state(PAUSED_FOR_STEER) + done(resumable=true, checkpointCount=2)
    end

    Note over Student,AI2: 稍后学生点击「从第 2 步继续执行」（可路由至任意节点 B）
    Student->>AI2: POST /api/ai/runs/{runId}/resume {fromStepIndex:2, instruction:"补充复杂度对比"}
    AI2->>Redis: GET slp:as:run:owner:{runId} (强校验归属，越权 403)
    AI2->>Redis: SET NX EX slp:as:lease:run:{runId} + session 租约
    AI2->>Redis: GET slp:as:ckpt:{u}:{runId}:s2 (恢复三元组/Plan/AgentState/外存ID)
    AI2-->>Student: SSE loop_state(REASONING, step=3) + delta... + done(CONVERGED)
    AI2->>Redis: DEL slp:as:lease:run:{runId} & session 租约
```

### 6.3 新增学生端 HTTP 接口契约（全部 `@PreAuthorize("hasRole('STUDENT')")`）

| 方法与路径 | 请求体 / 查询参数 | 响应状态与载荷 | 安全与边界规则 |
|---|---|---|---|
| `POST /api/ai/runs/{runId}/steer` | `{ "instruction": "请改用表格对比", "mode": "APPEND" \| "REDIRECT" \| "ABORT" }`（`ABORT` 允许 `instruction` 为空；`APPEND`/`REDIRECT` 必填且 `<= 500` 字） | `202 Accepted`: `{ runId, steerId, mode, accepted, deliveredLocally, currentState, acceptedAt }` | 匿名 `401`；`ADMIN` `403`；跨学生 `403`；不存在 `404`；已进入终态 `CONVERGED` 返回 `409 RUN_ALREADY_FINISHED` |
| `GET /api/ai/runs/{runId}/checkpoints` | 无 | `200 OK`: `{ runId, sessionId, currentState, stopReason, resumable, latestStepIndex, checkpoints: [{ stepIndex, loopState, stopReason, summary, tokenEstimate, tripleCount, planProgress, createdAt }] }` | 匿名 `401`；`ADMIN` `403`；跨学生 `403`；不存在 `404`；响应绝不含系统提示词、原始 `localFiles` 或标准答案 |
| `POST /api/ai/runs/{runId}/resume` | `{ "fromStepIndex": 2, "instruction": "可选补充要求" }`（均可选，`instruction <= 500` 字） | `200 OK` (`text/event-stream` SSE 流)：复用 `/api/ai/ask/stream` 全套事件协议，增量发送 `loop_state`、`checkpoint_saved`、`delta`、`done` | 匿名 `401`；`ADMIN` `403`；跨学生 `403`；不存在或无快照 `404`；同 `runId` 并发续跑 `409 RUN_ALREADY_ACTIVE`；舱壁满载 `429` + `Retry-After`；已 `CONVERGED` 且无新指令返回 `409` |

---

## 7. 能力 5：面向高并发的分布式调度、四域舱壁资源隔离与异步背压编排

### 7.1 四域舱壁隔离调度器（`AgentBulkheadDispatcher`）

采用 **JDK 21 虚拟线程（`Executors.newVirtualThreadPerTaskExecutor()`）+ 四域独立信号量（`Semaphore(maxConcurrent, true)`）+ 有界排队计数 + 限时等待**，取代散落的重型平台线程池，避免 512MB 容器内存下的线程栈膨胀与重型任务饥饿拖垮学生快通道：

| 舱壁域 (`BulkheadDomain`) | 承载业务入口 | 默认最大并发 (`maxConcurrent`) | 默认最大等待队列 (`maxQueueWaiters`) | 获取超时 (`acquireTimeoutMs`) | 满载快速失败行为 |
|---|---|---|---|---|---|
| `INTERACTIVE_QA` | `/api/ai/ask`、`/api/ai/ask/stream`、`/api/ai/runs/{runId}/resume` | `16` | `32` | `1500ms` | 抛出 `BulkheadRejectedException` -> `HTTP 429` + `Retry-After: 2`（SSE 建立前返回 JSON `429`，绝不占满 Tomcat 线程） |
| `TOOL_FANOUT` | `AgentFanoutExecutor` 并行子智能体与工具并发 IO | `24` | `48` | `1000ms` | 并行分支受控降级为串行或单分支降级，不阻塞主通道 |
| `PPT_PIPELINE` | `PptPipelineOrchestrator` 后台 PPTX 解析/抽取/规划 | `2` | `4` | `500ms` | 明确返回 `429` + `Retry-After: 5` 提示排队中，**100% 禁止抢占学生端算力** |
| `COMPARE_EXPERIMENT` | `/api/ai/compare`、`/api/ai/compare/qwen-matrix` | `2` | `4` | `1000ms` | 独立槽位保护；内部仍完全走 `AnswerComparisonCoordinator`（与 AgentScope 物理隔离） |

> 所有配额与超时均通过 `agentscope.runtime.bulkhead.*` 在 `AgentScopeProperties` 与 `application.yml` / `deploy/compose.*.yml` / `deploy/.env.*.example` 可配置。

### 7.2 分布式无状态租约、单用户配额与异步背压取消
1. **无状态租约与断机恢复**：
   - 每次流式问答或续跑先抢占 `slp:as:lease:session:{userId}:{sessionId}`（`SET NX EX 45s`）；后台 `ScheduledExecutorService` 每 `15s` 对仍活跃的租约校验持有者值匹配后调用 `SET EX 45s` 续期；结束、异常或断连时校验值匹配后 `DEL`。
   - 若同会话已有另一运行正在进行，先等待短暂退避（`300ms`）仍冲突则返回 `409 SESSION_BUSY`（或引导使用 `steer` 干预当前运行）。
   - 若节点 A 异常崩溃，45 秒后租约自动过期，学生点「继续执行」路由到节点 B 时直接从 Redis `slp:as:ckpt:*` 恢复无缝续跑。
2. **单用户活跃 Run 配额**：
   - `DistributedSessionLeaseManager` 维护每学生并发活跃 Run 上限 `maxActiveRunsPerUser = 2`（本地快速计数 + Redis `slp:as:quota:user:{userId}` 单键 JSON 自动过期剔除），超限返回 `429 Too Many Requests` + `Retry-After: 3`。
3. **异步背压与断连级联取消**：
   - `AnswerStreamSession` 与 `AgentRunResumeSession` 在 `emitter.onCompletion` / `emitter.onError` / `emitter.onTimeout` 以及 `Flux.doOnCancel` 中通过单一幂等 `cleanup(...)` 触发：
     - `activeRun.cancel()` + `upstream.dispose()`；
     - 状态机安全跃迁至 `CANCELLED`（`CLIENT_DISCONNECTED`）并在有中间进展时同步固化当前步脱敏快照；
     - 幂等释放 `BulkheadPermit`、用户活跃 Run 槽位及 Redis 租约（零泄漏，压测断言释放后 `activeCount == 0`）。
4. **高并发隔离压测单测（`AgentBulkheadConcurrencyTest`）**：
   - 使用 JDK 21 虚拟线程并发模拟 200+ 任务混合冲击四域舱壁：
     - 验证 `PPT_PIPELINE` 与 `COMPARE_EXPERIMENT` 100% 满载阻塞时，`INTERACTIVE_QA` 快通道请求在 `< 100ms` 内稳定通过、零阻塞；
     - 验证超过 `maxConcurrent + maxQueueWaiters` 时快速抛出 `BulkheadRejectedException`（`429` + `Retry-After`）；
     - 验证并发断连/取消下 `activeCount`、`waiterCount`、`lease` 全部归零、无死锁、无泄漏。

---

## 8. 管理端观测台升级与前端 `/tutor` 交互设计

### 8.1 `AgentObservabilityStore` 与 `AdminAgentObservabilityView.vue` 扩展
- **`AgentObservabilityModels` 新增 `RuntimeResilienceMetrics`（挂入 `OverviewResponse.runtimeResilience`，向后兼容）**：
  - `bulkheads`: `List<BulkheadDomainStat>`（域名称、中文标签、最大并发、当前活跃、排队数、累计通过、累计拒绝 `429`、P95 排队耗时）；
  - `stopReasons`: `Map<String, Long>`（按三类大类与具体 `AgentStopReason` 统计次数）；
  - `toolGovernance`: `{ preValidationRejects, transientErrors, validationErrors, fatalErrors, retryAttempts, retrySuccesses, loopDetections, circuitBreaks }`；
  - `contextOffload`: `{ offloadCount, offloadReadCount, totalOffloadedChars }`；
  - `checkpointAndSteer`: `{ checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount, resumeAttempts, resumeSuccesses }`；
- **`AdminAgentObservabilityView.vue`**：在现有「混合意图路由与多步规划分布」面板下方新增 **「运行时调度、容错与续跑监控」** 面板（`data-testid="agent-obs-resilience-panel"`），保持管理员 3 大顶层工作台不变：
  - 4 张四域舱壁负载微条（`INTERACTIVE_QA` / `TOOL_FANOUT` / `PPT_PIPELINE` / `COMPARE_EXPERIMENT` 活跃/上限 + 拒绝次数）；
  - 三类停止原因分布胶囊条；
  - 工具三分法错误与重试、冷外存卸载/回读、Mid-run Steering 与断点续跑 KPI 摘要芯片；
  - 严守设计系统规范：复用 `--surface` / `--surface-soft` / `--accent` / `--warning` / `--danger` 语义变量，`0 !important`，无紫蓝渐变与白卡套白卡，浅色/暗黑双主题一致。

### 8.2 前端 `/tutor` 轻量克制交互设计
1. **流式运行期「中途改指令 / 暂停」微交互条（`TutorComposer.vue` / `TutorView.vue`）**：
   - 仅当 `loading && activeRunId` 时在输入框上方轻盈浮现（不遮挡 `/` 技能菜单，不与 `TutorAvatarStage` 或右侧抽屉冲突）；
   - 提供轻量输入框（placeholder：`运行中可补充要求或切换方向...`）与 3 个克制按钮：
     - **「补充约束」**（`APPEND`）
     - **「转向新指令」**（`REDIRECT`）
     - **「暂停并存快照」**（`ABORT` — 优先温和发 `ABORT` 保存可续跑快照，避免直接暴力掐断丢失已查证成果）
   - 收到 `run_steered` 事件后在流式轨迹区给出清晰反馈胶囊（如「已接收中途补充约束，将于下一步生效」）。
2. **轨迹面板状态机与快照时间线（`TutorAgentTracePanel.vue`）**：
   - 摘要行增量展示当前/最终停止原因徽章（如「正常收敛」/「预算保护停止」/「已暂停 · 可续跑」/「防死循环保护」）；
   - 展开体内新增紧凑的 **状态机流转条**（`ROUTING → PLANNING → REASONING → ACTING → OBSERVING → CONVERGED`）与 **步级快照列表**（显示 `第 N 步`、状态、耗时、可点击从该步续跑）。
3. **卡片级「从第 N 步继续执行」续跑入口（`TutorAnswerCard.vue`）**：
   - 当某条回答 `item.resumable && item.runId` 时，在回答正文下方展示克制的续跑条（`data-testid="tutor-resume-bar"`）：支持可选填入补充说明并点击 **「从第 N 步继续执行」**，调用 `POST /api/ai/runs/{runId}/resume` 以 SSE 流式续跑并将最终合并结果无缝写回当前消息卡片；
   - `handleSessionChanged`、切换会话、新建会话与组件卸载时同步清空 `activeRunId`、Steering 态与续跑缓冲，杜绝跨账号残留。

---

## 9. 分阶段施工清单（严格两阶段 M1 + M2）

### 里程碑 M1：后端核心运行时、中间件防护、快照/Steering/Resume 与高并发舱壁隔离（仅 `backend/`）

1. **新增文件（`backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/runtime/`）**：
   - `AgentLoopState.java`、`AgentStopCategory.java`、`AgentStopReason.java`、`AgentLoopStateMachine.java`
   - `AgentLoopRuntimeMiddleware.java`（`order=650`）
   - `ToolErrorCategory.java`、`ClassifiedToolException.java`、`ToolParameterValidator.java`、`ToolRetryExecutor.java`、`ToolGuardAndRetryMiddleware.java`（`order=250`）
   - `ContextOffloadStore.java`、`AclSafeRedisContextOffloadStore.java`、`ContextOffloadTools.java`
   - `AgentRunModels.java`（Run/Checkpoint/Steer/Resume DTO 与视图）
   - `AgentRunCheckpointStore.java`、`AclSafeRedisAgentRunCheckpointStore.java`、`BoundedInMemoryAgentRunCheckpointStore.java`
   - `MidRunSteeringCoordinator.java`、`ActiveRunRegistry.java`
   - `BulkheadDomain.java`、`BulkheadRejectedException.java`、`AgentBulkheadDispatcher.java`
   - `DistributedSessionLeaseManager.java`
   - `AgentRuntimeConfiguration.java`（Spring Bean 装配：按 `agentscope.session.store` 装配 Redis/Memory 实现）
   - `AgentRunController.java`（`/api/ai/runs/{runId}/steer`、`/checkpoints`、`/resume`）
2. **修改既有文件（`backend/ai-service`）**：
   - `AgentScopeProperties.java`（新增 `Runtime` 子配置：`maxLoopSteps`、`maxTokensPerRun`、`toolRetryMaxAttempts`、`toolRetryBaseBackoffMs`、`maxIdenticalToolCalls`、`circuitBreakerThreshold`、`offloadThresholdChars`、`checkpointTtl`、`leaseTtl`、`maxActiveRunsPerUser`、`bulkhead.*`）
   - `AgentExecutionModels.java`（`StudentRequestContext` 增量持有 `runId`、`AgentLoopStateMachine`、`ToolRetryExecutor`、冷外存映射、死循环/熔断/Steering 标记）
   - `TutorAgentOrchestrator.java`（接入状态机、新中间件、步级快照、Steering 消费与 `executeResumeStream(...)`）
   - `ToolOutputBoundMiddleware.java`（升级接入 `ContextOffloadStore` 无损卸载指针 + 向后兼容原有构造）
   - `ContextCompactionMiddleware.java`（温摘要追加保留活跃冷外存 `artifactId` 清单）
   - `ThreeStateToolPermissionMiddleware.java`（放行基础设施只读工具 `read_offloaded_context`，零改动 `M1_ALLOWED_TOOLS` 与 10 工具基数）
   - `TraceAndMetricsMiddleware.java`（新增 `read_offloaded_context` 标签与重试/卸载状态映射）
   - `LearningContextClient.java`（受管模式抛出 `ClassifiedToolException`，独立直调保持原有友好字符串返回）
   - `AgentFanoutExecutor.java`、`PptPipelineOrchestrator.java`、`AnswerComparisonCoordinator.java`、`AnswerService.java`、`AiController.java`、`AnswerStreamSession.java`、`AiExceptionHandler.java`、`AiSecurityConfig.java`（接入四域舱壁、分布式会话租约、`429 Retry-After`、`/api/ai/runs/**` 权限与 SSE 取消资源释放）
   - `AnswerResponse.java`（新增 5 个 `@JsonInclude(NON_NULL)` 运行时元数据字段，保留全部旧构造）
   - `AgentObservabilityModels.java`、`AgentObservabilityStore.java`（新增 `RuntimeResilienceMetrics` 及旧快照反序列化兼容）
   - `backend/ai-service/src/main/resources/application.yml`（补全 `agentscope.runtime.*` 默认值与环境变量映射）
3. **M1 单元测试与并发压测（`backend/ai-service/src/test/java/...`）**：
   - `AgentLoopStateMachineTest.java`（全跃迁路径、非法终态回跳拒绝、三类停止原因）
   - `ToolGuardAndRetryMiddlewareTest.java`（参数预校验零下游请求、`TRANSIENT` 幂等重试 + 预算截断、写工具零重试、`VALIDATION` 零重试纠偏、`PERMISSION_OR_FATAL` 与 `503` 原样透出、死循环检测与熔断）
   - `ContextOffloadStoreAndMiddlewareTest.java`（冷外存卸载指针、幂等去重、`read_offloaded_context` 分段回读、跨用户/跨会话越权拦截、脱敏防答案泄露）
   - `AgentRunCheckpointAndSteerTest.java`（步级快照读写、ACL 单键 Redis 命令断言零 `MGET`/`SCAN`/`EVAL`/`HSET`、`APPEND`/`REDIRECT`/`ABORT` 消费、断点 `resume` 与并发锁 `409`、跨学生 `403` / 匿名 `401` / 管理员 `403`）
   - `AgentBulkheadConcurrencyTest.java`（200+ 虚拟线程并发混合压测：重型通道满载不影响 `INTERACTIVE_QA` 快通道、`429` + `Retry-After`、断连取消零租约/许可泄漏）
   - 同步更新 `AiSecurityConfigTest.java`、`ComplianceGuardTest.java`、`AgentObservabilityStoreTest.java`、`GatewayRouteConfigurationTest.java`（验证 `/api/ai/runs/**` 路由透传）

### 里程碑 M2：前端交互、观测台、部署配置对齐、双视口 UI 冒烟与 7 份核心文档收口

1. **前端接口与状态（`frontend/src/`）**：
   - `api/types.ts`、`api/tutor.ts`、`api/client.ts`、`domain/tutorChat.ts`（新增 `AgentLoopState`、`AgentStopReason`、`AgentCheckpointSummary`、`SteerRunRequest/Response`、`ResumeRunRequest`、`RuntimeResilienceMetrics` 与 `steerRun`/`fetchRunCheckpoints`/`streamResumeRun`）
   - `views/TutorView.vue`、`components/TutorComposer.vue`、`components/TutorMessageList.vue`、`components/TutorAnswerCard.vue`、`components/TutorAgentTracePanel.vue`（流式期中途改指令/暂停、卡片断点续跑、状态机轨迹与停止原因徽章、`session:changed` 清理）
   - `views/AdminAgentObservabilityView.vue`（新增「运行时调度、容错与续跑监控」面板）
2. **前端单测与双视口 Playwright 冒烟（`frontend/`）**：
   - `components/TutorAgentTracePanel.test.ts`、`views/TutorView.test.ts`、`views/AdminAgentObservabilityView.test.ts`（补齐状态机/停止徽章、中途改指令/暂停、断点续跑、观测台四域舱壁与容错监控、跨账号清理单测）
   - `scripts/authenticated-ui-smoke.mjs`（新增中途改指令 + 断点续跑 + 管理端调度监控双视口 `1280×800` & `1440×900` 校验，抽检截图后删除 `frontend/.ui-visual-review`）
3. **部署配置与 7 份核心文档终版同步**：
   - `deploy/compose.server.yml`、`deploy/compose.intranet.yml`、`deploy/.env.server.example`、`deploy/.env.intranet.example`（补齐 `AGENTSCOPE_RUNTIME_*` 舱壁与快照环境变量，双 `docker compose config --quiet` 通过）
   - 同步更新全仓 7 份核心文档（确保 `SM-2` 零命中、Flyway V24 与最新门禁数据一致）：
     1. `README.md`
     2. `docs/api.md`
     3. `docs/ui-design.md`
     4. `docs/test-report.md`
     5. `docs/功能扩展清单.md`
     6. `docs/毕业设计工程验收报告.md`
     7. `docs/答辩现场演示剧本与故障应急清单.md`

---

## 10. 关键工程取舍说明

1. **为什么 `ToolGuardAndRetryMiddleware` 在 `onActing` 拦截预校验失败时同时写入 `AgentState.contextMutable()`？**  
   经核实 `io.agentscope.core.ReActAgent$CallExecution` 字节码，框架仅将经 `next.apply(...)` 真正执行过的 `ToolResultBlock` 写回上下文。若预校验拦截未同步补写配对 `ToolResultMessage`，DeepSeek/OpenAI 兼容接口将在下一轮直接报 `400 missing tool_call_id`。在受管周期内显式闭合 `ToolUseBlock` 并追加 `ToolResultMessage` 可兼得「零下游请求消耗」与「100% 协议兼容」。
2. **为什么冷外存工具 `read_offloaded_context` 不计入 `TutorIntent.ALL_COORDINATOR_TOOLS` 10 工具基数？**  
   `read_offloaded_context` 是运行时内存/外存基础设施能力而非特定教学意图工具；将其独立纳入权限 `ALLOW` 白名单且保持 `M1_ALLOWED_TOOLS`（11 项）与 `ALL_COORDINATOR_TOOLS`（10 项）不变，可避免破坏既有意图裁剪 `prunedToolCount / 10` 指标与已有单测契约。
3. **为什么四域舱壁选用 JDK 21 虚拟线程 + `Semaphore` 而非扩建 4 组平台线程池？**  
   当前 `ai-service` 容器内存配额为 `512m`（`-Xmx256m`），AI/图谱/学情链路以高等待比网络 IO 为主；虚拟线程消除栈内存膨胀，公平 `Semaphore` + 有界等待槽位提供精确隔离与快速 `429` 降级，确保 `PPT_PIPELINE` / `COMPARE_EXPERIMENT` 满载时对 `INTERACTIVE_QA` 零干扰。
4. **为什么 Mid-run Steering 采用「Redis 单键队列 + 本地活跃表」双通道？**  
   单机场景下本地信号零延迟即时中断/注入；多实例负载均衡场景下，即使 `POST /steer` 落到另一节点，运行节点在每步 `beforeReasoning`/`afterActing` 边界也能从 `slp:as:steer:{runId}` 消费指令，同时严格遵守仅 `GET`/`SET EX`/`DEL` 的 Redis ACL 红线。
5. **为什么 `COMPARE_EXPERIMENT` 仅接入舱壁槽位而不经过 `AgentLoopStateMachine` / `AgentScope`？**  
   死守科研消融实验物理隔离红线，确保 `/api/ai/compare*` 与固定 8 案例三档位实验数据 100% 纯净可复现，同时防止批量实验请求挤占学生实时问答资源。
