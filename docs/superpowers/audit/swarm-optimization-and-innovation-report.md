# 多专家联合审计与微创新核验总报告

> **审计基线**：`master` 分支 `HEAD = 3436637`（领先 `origin/master` **2** 个提交；Flyway 严格 **24** 个迁移脚本 / `V24`）
> **核验范围**：综合 `backend-architect`（#8）、`ai-innovator`（#9）、`frontend-ux`（#7）、`security-redteam`（#10）四份只读审计报告，逐条对照真实源码与行号复核去重。
> **铁律与边界**：严格维持 **Flyway V24 零新增迁移**、**Redis 6/7 单键 ACL（仅 `GET` / `SET EX` / `SET NX EX` / `DEL` / `PING`）**、**外部 `Mecha-QA` / `edc` 与 NebulaGraph `Space 1/2` 零改动**、**不引入 Kafka / K8s / GPU 黑盒训练等重型依赖**、**全站设计系统红线**（`0 !important`、`0 missing classes`、`0 v-html`、`0 .vue <style> #hex`、`0 transition: all`）与**学术合规红线**（违规间隔复习调度算法禁词零命中）。
> **排序原则**：按「**答辩/简历增益 × 落地风险比（ROI）**」分为 `P0 必修隐患`（**10** 条）、`P1 高性价比工程优化`（**13** 条）、`P2 高亮点微创新功能`（**7** 条），共 **30** 条通过核验项。

---

## 一、总览与实时基线速查

| 维度 | 实时核验结果（HEAD `3436637`） |
| --- | --- |
| Git 状态 | `3436637`（`master...origin/master [ahead 2]`）；近期提交：`0f443dd`（共享 `CsvSanitizer`）、`3436637`（观测台脱敏 JSON 快照导出） |
| 数据库迁移 | `backend/**/src/main/resources/db/migration/*.sql` 严格 **24** 个脚本（`V1`–`V24`） |
| 容器配额基线（`deploy/compose.server.yml`） | `ai-service` `mem_limit: 512m`（`-Xmx256m`、`ExitOnOutOfMemoryError`）、`learning-service` `320m`（`-Xmx160m`）、`learning-gateway` `224m`（`-Xmx96m`）、`python-bridge` `960m` |
| 前端设计系统与产物体积 | `102` 个 `.vue` 文件；`0 !important`、`0 v-html`、`0 .vue <style> #hex`、`0 transition: all`；`frontend/dist/assets/charts-DOSpK4x4.js` 实测 **1090.8 KB**（另有 `mermaid-elk` 1429.1 KB、`graph-g6` 1334.1 KB、`mermaid-core` 1276.9 KB） |
| 鉴权与 Redis ACL 专项 | 49 个 `*Controller.java` 双层鉴权无高危裸露端点；14 个生产 Redis 调用类 **禁用命令 0 命中**；观测台 JSON 快照仅含脱敏 `anonSessionTag` / `traceId` / 聚合计数 |
| 虚拟线程实况 | 全仓未开启 `spring.threads.virtual.enabled=true`；仅 `AgentBulkheadDispatcher.java:59` 定义了 `virtualExecutor`（`submitVirtual` 在 L116），目前无全站 pinning 崩溃风险，仅作潜在风险标注 |
| 本次报告规模 | `P0` **10** 条 / `P1` **13** 条 / `P2` **7** 条（合计 **30** 条） |

---

## 二、P0 必修隐患（10 条）

### P0-01 【安全/高危】未作答题目标准答案排除预言机
- **来源**：`security-redteam` #1
- **精确 `file:line` 证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/QuizDiagnosisController.java:19-23`
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/QuizDiagnosisService.java:68-82`
  - 前端调用：`frontend/src/api/practice.ts:39`
- **核验结论**：**通过（实锤高危）**。`POST /api/quizzes/{questionId}/diagnosis` 仅校验 `ROLE_STUDENT` 与题目启用，完全不校验当前学生是否已提交本题作答，且内部执行 `.filter(key -> !correct.contains(key))`。已登录学生在练习或限时模拟考场中依次探测 `["A"]`..`["D"]`，正确选项必返回 `[]`，配置了错因的干扰项返回非空诊断列表，可逐项反推标准答案。
- **改动范围估算**：后端 2 个文件 + 1 个新测试文件；前端核查 1–2 个调用点（约 60–100 行）。
- **具体实施步骤**：
  1. 在 `QuizDiagnosisService.diagnose(...)` 中强制校验当前登录学生对 `questionId` 存在已提交 `quiz_attempt` 记录，且诊断范围限定于其本人历史错选选项（或绑定本人 `attemptId`）。
  2. 未作答或仅作答他人 `attemptId` 时返回 `403` / `404`。
  3. 核查练习页与模拟考场仅在判题提交后触发 `diagnoseAnswer`。
- **量化验证方式**：新增 `QuizDiagnosisWorkflowTest`，断言：未作答学生调用返回 `403`；已答错学生探测未选选项返回空或 `403`；跨学生 `attemptId` 返回 `403`/`404`；正常答错诊断流程 100% 回归通过。

### P0-02 【安全/高危】冷外存 `.ctx_offload` 绕过配额统计且被工作区 LRU 误删
- **来源**：`security-redteam` #2
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/runtime/AclSafeRedisContextOffloadStore.java:57-61`
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/workspace/SessionWorkspaceFileService.java:947-975`
- **核验结论**：**通过（实锤高危）**。冷外存写入 `{workspace.baseDir}/.ctx_offload/{user}/{session}/{artifactId}.txt`（目录深度 4），而 `measureGlobalSandboxBytes(baseRoot)` 使用 `Files.walk(baseRoot, 3)`（统计不到深度 4 文件），导致冷外存完全绕过 `maxTotalBytes`；同时 `listAllSessionDirsByMtime` 未排除 `.ctx_offload`，工作区触顶淘汰时会把活跃用户的 `.ctx_offload` 当普通会话目录误删。
- **改动范围估算**：后端 2 个文件 + 1 个单测文件（约 50–80 行）。
- **具体实施步骤**：
  1. 推荐将 `.ctx_offload` 迁移至 `{baseDir}` 同级独立目录（如 `{parent}/.ctx_offload`），或最小改动在 `measureGlobalSandboxBytes`、`listAllSessionDirsByMtime`、`cleanupExpiredSessions` 中显式跳过 `.ctx_offload`。
  2. 为 `AclSafeRedisContextOffloadStore` 增加独立磁盘总字节上限与按 `mtime` 的 TTL 过期清理。
- **量化验证方式**：单测在 `baseDir` 同时写入 `.ctx_offload/{u1}/{s1}/off-1.txt` 与超配额普通工作区文件，触发淘汰后断言 `.ctx_offload` 完好保留，且冷外存自身超配额时可独立触发回收。

### P0-03 【并发/极高 ROI】`aiStreamWorkers` 线程池与舱壁并发严重失配 + 单 deadline 线程
- **来源**：`backend-architect` #1
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/AiStreamConfiguration.java:11-21`
  - `deploy/compose.server.yml:148,220-221`（注：核验校正精确行号，`PYTHON_KNOWLEDGE_READ_TIMEOUT: 90s` 位于 `L148`，`BH_QA_CONCURRENT: 16 / QUEUE: 32` 位于 `L220-221`）
- **核验结论**：**通过（极高确定性隐患）**。`ThreadPoolExecutor(2, 8, 30s, new ArrayBlockingQueue<>(32))` 在队列排满 32 个前**不会扩容超过 core=2**；而 `aiStreamDeadlines` 仅 1 个线程。在 90s 图谱读超时下，仅 **2 个慢图谱查询**即可阻塞全站 3–34 路并发流式问答初始化；单 deadline 线程若遇锁等待或发送阻塞，全站 SSE 超时兜底同时失灵。
- **改动范围估算**：`AiStreamConfiguration.java`（`< 20` 行）+ 新增 `AiStreamConfigurationTest`（约 60 行）。
- **具体实施步骤**：
  1. 将 `aiStreamWorkers` 调整为 `core=8~16, max=16, queue=32` 并开启 `allowCoreThreadTimeOut(true)`（与 `BH_QA_CONCURRENT` 对齐）。
  2. 将 `aiStreamDeadlines` 线程数提升至 `2`，确保超时任务仅触发快速非阻塞取消标记与异步清理。
- **量化验证方式**：新增 `AiStreamConfigurationTest`，模拟 4 个慢 `probeAgentKnowledge` 占满前 4 线程，断言第 5 个快速请求在 `< 100ms` 内进入执行而不被前 2 个慢请求阻塞。

### P0-04 【资源泄漏/极高 ROI】`AgentRunController` 续跑 SSE 首帧失败仍启动僵尸流 + 硬编码起始状态
- **来源**：`backend-architect` #3（与 `security-redteam` #8 交叉背书，已去重合并）
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/runtime/AgentRunController.java:244-275,319-338`
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java:2386`
- **核验结论**：**通过（实锤泄漏）**。`ResumeSseSession.start()` 在持 `lock` 时调用 `send("status", ...)`（L255），失败时虽置 `terminal=true` 并调用 `cleanup(true)`（此时 `disposable == null`），但**未提前 `return`**，随后仍无条件调用 `orchestrator.startResumeStream(...)`，泄漏无人消费的 LLM 流与槽位；`fail()`（L319-335）在 `send("error")` 失败后也未提前返回；另 `TutorAgentOrchestrator.java:2386` 未读取 `meta.latestState()`。
- **改动范围估算**：2 个 Java 文件（约 20–30 行）+ 扩展 `AgentRunCheckpointAndSteerTest`（约 50 行）。
- **具体实施步骤**：
  1. 在 `start()` 中改为 `if (!send("status", ...)) return;`；将 `orchestrator.startResumeStream(...)` 移出 `lock` 并在返回后若已 `terminal` 立即 `disposable.dispose()`。
  2. 在 `fail()` 中校验 `send("error", payload)` 返回值，避免重复 `complete()`。
  3. 续跑初始化优先读取 `meta.latestState()`（缺失时再回退 `PAUSED_FOR_STEER`）。
- **量化验证方式**：单测 mock `SseEmitter.send` 首帧抛 `IOException`，断言 `orchestrator.startResumeStream` 调用次数为 **0**，且 `bulkheadPermit` 与 `userQuotaSlot` 释放次数均为 **1**。

### P0-05 【稳定性/512m OOM】PPTX 上传 15MB 整包驻堆放大，威胁 `-Xmx256m` 容器
- **来源**：`backend-architect` #2
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineOrchestrator.java:280`（`file.getBytes()`）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineBridgeClient.java:108-137`（`ByteArrayResource`）
  - `deploy/compose.server.yml:180,224-226,250-254`
- **核验结论**：**通过（512m 容器真实 OOM 风险）**。单份 15MB 上限 PPTX 被整包读入 `byte[]` 并随任务进入 `PPT_PIPELINE` 舱壁（并发 2 + 队列 4），极端情况下仅上传字节就达 `6 × 15MB = 90MB`，叠加 multipart 与传输缓冲极易在 `-Xmx256m -XX:+ExitOnOutOfMemoryError` 下触发容器退出。
- **改动范围估算**：2–3 个 Java 文件 + 单测（约 80–120 行）。
- **具体实施步骤**：
  1. `startMultipartJob` 改为流式落盘受控临时文件（校验 `maxFileBytes` 与磁盘剩余空间），`PipelineExecutionContext` 仅存 `Path` 引用。
  2. `PptPipelineBridgeClient` 改用 `FileSystemResource` 流式转发，在 `finally` / 取消回调中可靠删除临时文件。
- **量化验证方式**：单测验证上传后上下文不再持有大 `byte[]` 且成功/异常/取消路径临时文件残留数为 **0**；3 并发 12MB PPTX 压测堆内存峰值稳定低于 `180MB`。

### P0-06 【数据一致性/高 ROI】`AgentObservabilityStore` 首次加载失败永不重试抹零历史 + 同步全量写放大
- **来源**：`backend-architect` #4
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentObservabilityStore.java:1095-1105`（`ensureSnapshotLoaded`）
- **核验结论**：**通过（实锤数据清零风险）**。`if (!snapshotLoaded.compareAndSet(false, true) || !useRedis()) return;` 在真正读取 Redis 前即永久置位 `snapshotLoaded=true`。若启动首次 Redis 抖动抛出异常并被吞掉，后续埋点会直接把内存全 0 快照覆写进 `slp:as:obs:overview`，永久抹掉历史指标；此外每次埋点在请求线程同步序列化整份 JSON 并 `SET`，且部分动态累加 Map 缺乏最大键数上限。
- **改动范围估算**：`AgentObservabilityStore.java` 局部改动（约 60–90 行）+ 扩展对应单测。
- **具体实施步骤**：
  1. Redis 首次读取异常时回退 `snapshotLoaded.set(false)` 并加冷却时间戳（如 10s），避免雪崩重试。
  2. 写入路径改为 `AtomicBoolean dirty` + 后台单线程 1–3s 节流刷盘，并在 `@PreDestroy` 执行一次停机 flush（继续严格仅使用 `GET` / `SET EX`）。
  3. 为动态累加 Map（工具、停机原因、脚手架跃迁与教学动作）设置上限键数，超限键折叠入 `__other__`。
- **量化验证方式**：单测模拟首次 Redis `get` 抛异常、第二次恢复返回历史快照，断言历史计数不被清零；高频连调 50 次 `recordTutorRun` 断言 Redis `SET` 次数显著下降（`<= 5` 次）。

### P0-07 【前端跨账号状态泄漏】`TutorView.vue` 切号清理不全与全局 localStorage 键
- **来源**：`frontend-ux` #1
- **精确 `file:line` 证据**：
  - `frontend/src/views/TutorView.vue:365-369`（`watch(currentUserId)` 绑旧 `sessionId.value`）
  - `frontend/src/views/TutorView.vue:542-569`（全局 key `slp-tutor-step-hint-sessions` 无 `userId` 前缀）
  - `frontend/src/views/TutorView.vue:1178-1195`（`handleSessionChanged` 遗漏大量状态字段）
- **核验结论**：**通过（实锤串号隐患）**。`handleSessionChanged` 未清理 `myUnresolvedQuestions`、`localEscalations`、`localTriageResults`、`escalationPayloads`、`escalationBusyKeys`/`ErrorKeys`、`selectedUnresolvedId`、`unresolvedError`、`inspectedCitation`、`pendingAttachments`（及未释放 `blob:` URL）、`failedAttachments`、`error`、`historyError`、`confirmDeleteSessionId`、`draftStepHint`、`socraticMode`、`resolvedPointName`；`watch(currentUserId)` 可能在 `sessionId` 清空前把新账号绑定到旧会话。
- **改动范围估算**：`TutorView.vue` 约 40–60 行 + `TutorView.test.ts` 切号断言用例。
- **具体实施步骤**：
  1. 抽离 `resetAllTutorState()` 统一清零上述全部响应式状态并释放所有预览 `blob:` URL，`handleSessionChanged` 统一调用。
  2. `watch(currentUserId)` 切号时传入 `null` 绑定或交由 `session:changed` 唯一驱动。
  3. 将 `STEP_HINT_STORAGE_KEY` 改为 `${STEP_HINT_STORAGE_KEY}:${userId}`，兼容读取后自动按用户隔离。
- **量化验证方式**：在 `TutorView.test.ts` 预填账号 A 的答疑记录、附件预览、错误态与 `draftStepHint`，触发 `session:changed` 切换账号 B，断言全部状态清空且 `URL.revokeObjectURL` 被调用。

### P0-08 【前端竞态与死链接】`TutorView.vue` 多处异步无代际守卫 + `failedAttachments` 死 `blob:` URL
- **来源**：`frontend-ux` #2
- **精确 `file:line` 证据**：
  - `frontend/src/views/TutorView.vue:2163,2209-2211`（`clearPendingAttachments()` 后又写入 `failedAttachments.value = attachmentsToSend`）
  - `frontend/src/views/TutorView.vue:2192-2222`（`submit` 的 `catch`/`finally` 无请求令牌守卫）
  - `frontend/src/views/TutorView.vue:482-498`（`handleWorkspaceSaveNote`）、`L948-961`（`loadMyUnresolvedQuestions`）、`L1231-1300`（`handleApproveHitl`/`handleRejectHitl`）、`L1578,1621`（`requestHint`/`submitStepHint`）
- **核验结论**：**通过（实锤竞态）**。附件发送失败且 `appendUserPrompt` 已完成时，`failedAttachments` 持有的预览 URL 已被提前 revoke；切会话/新建会话中止 SSE 后，`submit` 的 `catch`/`finally` 仍可向新会话写回旧错误与旧附件，或清除新请求的 loading 状态；在途提示/转存/答疑/HITL 请求返回后均无代际校验。
- **改动范围估算**：`TutorView.vue` 约 60–90 行 + deferred promise 竞态单测。
- **具体实施步骤**：
  1. 引入递增 `sessionEpoch` 与 `activeRequestSeq`；在 `newSession`、`selectSession`、`handleSessionChanged` 递增代际并重置 `hintLoading`。
  2. 所有异步入口在 `then`/`catch`/`finally` 写入前比对快照代际与 `seq`。
  3. 仅在发送确认成功且附件不会进入 `failedAttachments` 时调用 `revokeObjectURL`。
- **量化验证方式**：新增 Vitest deferred promise 用例覆盖「快切会话后旧请求 reject/resolve」与「附件流失败后重试预览 URL 有效」。

### P0-09 【前端批跑竞态】`ExperimentsView.vue` 卸载不停批跑、批跑中可切方案、`finally` 伪完成
- **来源**：`frontend-ux` #5
- **精确 `file:line` 证据**：
  - `frontend/src/views/ExperimentsView.vue:319-322`（`onBeforeUnmount` 未置 `batchCanceled.value = true`）
  - `frontend/src/views/ExperimentsView.vue:324-335`（`loadFixedSuite` 无序号守卫）
  - `frontend/src/views/ExperimentsView.vue:399-400,788`（`<select id="experiment-type">` 未禁用且循环内动态读 `experimentType.value`）
  - `frontend/src/views/ExperimentsView.vue:530`（`finally` 中 `if (latest.value) executionPhase.value = 'complete'`）
- **核验结论**：**通过（实锤科研实验数据污染风险）**。批跑中切页仍会在后台持续消耗 LLM 调用；批跑中途切下拉会导致同一批次混跑两种实验方案；存在历史 `latest` 时二次运行失败会被 `finally` 覆写为 `complete` 误导评委。
- **改动范围估算**：`ExperimentsView.vue` 约 25–40 行 + 单测扩充。
- **具体实施步骤**：
  1. `onBeforeUnmount` 置 `batchCanceled.value = true`。
  2. `runBatchItems` 入参快照锁定 `experimentType` / `includeAblations`，同时 `:disabled="batchRunning || running"` 锁定 `<select id="experiment-type">`。
  3. `loadFixedSuite` 增加 `fixedSuiteSeq`；`runComparison` 用局部变量 `succeeded` 守卫 `executionPhase = 'complete'`。
- **量化验证方式**：单测覆盖组件卸载中止后续批跑项、批跑中切换方案不影响快照参数、二次运行报错时 `executionPhase` 不为 `'complete'`。

### P0-10 【WCAG 硬失败 + 虚假反馈】观测台热力矩阵双主题对比度不达标、`RUNNING` 误归类、剪贴板误报
- **来源**：`frontend-ux` #6 与五.1（实测对比度已独立 Python 复算确认）
- **精确 `file:line` 证据**：
  - `frontend/src/views/AdminAgentObservabilityView.vue:251-259`（最高混入 `72%` `--accent`）
  - `frontend/src/views/AdminAgentObservabilityView.vue:334`（`badge.category !== 'RUNNING' ? badge.category : 'SYSTEM_ERROR'`）
  - `frontend/src/views/AdminAgentObservabilityView.vue:442-467`（`load()` 无序号守卫；剪贴板异常仍置 `copiedTraceId`）
  - `frontend/src/views/AdminAgentObservabilityView.vue:131`（`toolTotals` 将 `askingCalls` 计入成功率）
- **核验结论**：**通过（独立复算证实硬失败）**。
  - 浅色 72% 混合底 `#508f8a` vs `#172b27` = **3.99:1**（FAIL WCAG AA 4.5:1）；
  - 深色 72% 混合底 `#358e82` vs `#e6f0ed` = **3.38:1**（FAIL WCAG AA 4.5:1）；
  - 收敛上限至 `48%` 后实测：浅色 `#88b2af` vs `#172b27` = **6.40:1**，深色 `#2b6b61` vs `#e6f0ed` = **5.34:1**（均稳过 AA）。
- **改动范围估算**：`AdminAgentObservabilityView.vue` 约 35 行 + `AdminAgentObservabilityView.test.ts` 扩充。
- **具体实施步骤**：
  1. `heatmapCellStyle` 混合上限由 `72` 收敛至 `48`（保留清晰梯度且双主题稳过 AA）。
  2. `L334` 遇到 `RUNNING` 单独计入或跳过，不再归入 `SYSTEM_ERROR`。
  3. `load()` 增 `loadSeq` 守卫，刷新/报错/切条数时清理 `exportNotice`；剪贴板失败显式提示“复制失败”；工具指标区分“纯成功率”与“含待确认完成率”。
- **量化验证方式**：自动化脚本复算双主题对比度 `>= 4.5:1`；Vitest 覆盖 `RUNNING` 状态分类与剪贴板 reject 分支。

---

## 三、P1 高性价比工程优化（13 条）

### P1-01 【并发/Bridge】`NebulaRetriever` 全局串行锁与 `service.py` 持锁全图 RPC / N+1
- **来源**：`backend-architect` #5
- **精确 `file:line` 证据**：`python-knowledge-bridge/nebula_retriever.py:526-544`（错误词缺 `"broken pipe"`/`"eof"`/`"socket"`）、`python-knowledge-bridge/service.py:114-120,157-170,298-303`
- **核验结论**：**通过**。单共享 `Session` + 全局 `RLock` 使 `Space 2/3` 所有读写串行，`_triple_catalog` 在持 `_cache_lock` 下执行全图 `list_triples`，异常断开词遗漏可能退化为逐条重试独占锁。
- **改动范围估算**：2 个 Python 文件（约 80–120 行）+ `test_nebula_retriever.py` 并发单测。
- **具体实施步骤**：改为轻量 `queue.Queue` Session 小池（Size=4，基于既有 `ConnectionPool`）解除全局串行锁；`_triple_catalog` 改按 `space_id` 分锁/singleflight；补充断开关键词；给 `resolver` 增加公开 `invalidate_space(space_id)` 方法。
- **量化验证方式**：4 线程并发压测 `retrieve`（混入 1 路慢查询），断言其余 3 路延迟不线性叠加；单测验证 `"broken pipe"` 立即触发重连而非 50 次重试。

### P1-02 【SQL 性能/零迁移】`TeachingDashboardMapper` 重复扫表 3 遍与 O(K²) 相关子查询重写
- **来源**：`backend-architect` #6（**已剔除新增 SQL 索引迁移，严格维持 V24**）
- **精确 `file:line` 证据**：`backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/TeachingDashboardMapper.java:18-25,49,56-119`
- **核验结论**：**通过（仅保留 SQL 重写方案）**。`overview` 扫 `quiz_attempt` 3 遍；`commonMistakes` 在 `LEFT JOIN wrong_question_analysis a` 内再套 `a2` 统计子查询呈 O(K²)；`weakPoints` 存在冗余子查询物化。全站 `GROUP BY` 未发现 `ONLY_FULL_GROUP_BY` 违规。
- **改动范围估算**：1 个 Mapper 文件（约 50 行 SQL 重写）+ 复用现有 3 个测试类。
- **具体实施步骤**：`overview` 合并 `quiz_attempt` 3 次子查询为单次条件聚合；`commonMistakes` 用窗口函数/预聚合派生表（MySQL 8 & H2 双兼容）消除 `a1 × a2`；去除 `weakPoints` 冗余物化。
- **量化验证方式**：复跑 `TeachingDashboardCommonMistakesH2Test`、`TeachingDashboardMapperRoleTest`、`TeachingDashboardServiceTest` 全绿，并在 MySQL 8 `EXPLAIN` 确认 `quiz_attempt` 扫描次数从 3 降为 1。

### P1-03 【安全/中危】网关漏放行 `/api/auth/logout` 致过期令牌无法吊销 `refreshToken`
- **来源**：`security-redteam` #3
- **精确 `file:line` 证据**：`backend/learning-gateway/src/main/java/edu/wfust/learning/gateway/TtsJwtAuthGlobalFilter.java:35-40,81-118`
- **核验结论**：**通过**。`PUBLIC_API_PATHS` 仅含 `login`/`register`/`refresh`/`matrix-health`，遗漏 `/api/auth/logout`，导致 Access Token 过期后前端登出被网关拦截 `401`，`refreshToken` 长期残留有效。
- **改动范围估算**：2 个网关文件（`< 15` 行）+ 1 个网关单测。
- **具体实施步骤**：将 `/api/auth/logout` 加入 `TtsJwtAuthGlobalFilter.PUBLIC_API_PATHS`，并同步纳入 `GatewayRateLimitGlobalFilter` 的 `AUTH` 限流组。
- **量化验证方式**：网关单测携带过期 JWT 发起 `POST /api/auth/logout`，断言过滤器放行至下游 `learning-service` 且受 `AUTH` 限流约束。

### P1-04 【安全/防泄密与注入】流式分块防泄密绕过、降级直答漏清洗与 Prompt 边界缺口
- **来源**：`security-redteam` #4、#5（合并同类项）
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerService.java:289`（注：核验校正为 `L289`，非 `L295`；仅调 `scrubModelOutput`）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/EvidenceAndAntiCheatMiddleware.java:32-44,145`
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java:154-156,367-375`（注：核验校正非 JSON 回显位于 `L367-375`，非 `L343-348`）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/AttachmentPromptSupport.java:169-174,302-304`（注：核验校正 `neutralizeBoundaryTags` 位于 `L302-304`，非 `L297-299`）
- **核验结论**：**通过**。流式出口逐 chunk 正则可被跨 chunk 拆分绕过（如 `"\"answer_"` + `"json\":\"A\""`）；降级直答漏调 `scrubAssistantOutput` 与 `scrubToolAnswers`；费曼 `topic` 未中和闭合标签且非 JSON 时可能把 `scrubModelOutput(rawText)` 原样塞进反馈列表；附件 `neutralizeBoundaryTags` 仅替换闭合标签，未中和起始标签及 `untrusted_user_input`。
- **改动范围估算**：4–5 个文件（新增轻量 `PromptBoundarySanitizer` 共享工具，约 100–140 行）。
- **具体实施步骤**：
  1. 流式出口增加 96 字符有界滑动尾缓冲检测敏感前缀。
  2. `AnswerService.sanitizeFallbackResponse` 升级为 `scrubToolAnswers(scrubAssistantOutput(...))`。
  3. 抽离 `PromptBoundarySanitizer` 统一中和起始与闭合边界标签（覆盖 `topic`、附件正文、文件名、图谱文本）；费曼非 JSON 降级改为固定安全文案，不回显模型原文。
- **量化验证方式**：单测构造跨 chunk 拆分的敏感 JSON 键与模板标记、含 `<untrusted_attachment_content>` 伪造起始/闭合标签的 `topic` 与附件、以及非 JSON 费曼输出，断言敏感片段与原始标签 0 泄露。

### P1-05 【并发/SSE】`PptPipelineOrchestrator` 并发写与心跳泄漏 + `AnswerStreamSession` 锁内阻塞 IO
- **来源**：`backend-architect` #7、#9（与 `security-redteam` #8 去重合并）
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineOrchestrator.java:416,430-445,993-1007`
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/AnswerStreamSession.java:74,119,133,145,184` 等（实测共 **17** 处 `synchronized`）
- **核验结论**：**通过**。`PptPipelineOrchestrator` 心跳线程与状态广播无锁并发写非线程安全的 `SseEmitter`，且异常未取消 `ScheduledFuture`、未清理空 entry；`AnswerStreamSession` 在监视器锁内执行阻塞 IO 与 `onRelease.run()`（无本地 `AtomicBoolean` 幂等守卫）。
- **改动范围估算**：2 个 Java 文件 + 并发单测（约 80–110 行）。
- **具体实施步骤**：
  1. `PptPipelineOrchestrator` 封装 `EmittingHandle`（`ReentrantLock` + `ScheduledFuture` + `cleanup()`），SSE 超时对齐网关（`<= 200s`）。
  2. `AnswerStreamSession` 将 `synchronized` 迁为 `ReentrantLock`，为 `onRelease` 增加 `AtomicBoolean released` 守卫，重型收尾移出锁外。
- **量化验证方式**：并发测试同时触发心跳与状态广播，断言零 `IllegalStateException` 且断连后定时任务取消；断言 `AnswerStreamSession` 的 `onRelease` 至多执行 **1** 次。

### P1-06 【安全/CSV 收口】补齐 `0f443dd` `CsvSanitizer` 漏网之鱼与下载安全头
- **来源**：`security-redteam` #6（与 `backend-architect` 交叉提示去重合并）
- **精确 `file:line` 证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/evaluation/EvaluationService.java:253-264`（手写 `csvSafe` 未跳过前导空格，可绕过）
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/evaluation/EvaluationAdminController.java:19`（死代码 `private String csv`）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/PptPipelineOrchestrator.java:976-984`（手写 `csvCell` 未复用共享工具）
  - `backend/learning-common/src/main/java/edu/wfust/learning/common/CsvSanitizer.java:11,64`（仅跳过 ASCII `' '`，未覆盖 `\u00A0` / 全角空格 / `\n`）
  - 工作区 `.csv` 导出（`SessionWorkspaceFileService.java` / `WorkspaceController.java`）
- **核验结论**：**通过**。核验确认 `EvaluationService.csvSafe` 确实漏掉 `" =1+1"` 前导空格绕过，`EvaluationAdminController.java:19` 确实残留死代码，`CsvSanitizer` 仅处理 ASCII 空格。
- **改动范围估算**：5–6 个小改动文件（约 50–80 行）+ 扩充 `CsvSanitizerTest` / `EvaluationServiceTest`。
- **具体实施步骤**：统一复用 `CsvSanitizer.escapeCell` / `quoteAlways` 并删死代码；`CsvSanitizer` 与前端 `experimentExport.ts`、`studyStreak.ts` 扩展跳过 `Character.isWhitespace` 与 `\u00A0` / `\u3000` 并拦截 `\n`；CSV 下载接口统一 `ContentDisposition.attachment()` 并显式设置 `X-Content-Type-Options: nosniff`；工作区 `.csv` 下载逐单元格中和。
- **量化验证方式**：单测覆盖 `" =1+1"`、`"\u00A0=CMD"`、`"\n+1"`、`"\u3000@SUM"` 四类载荷在全站导出端点与工作区 `.csv` 下载中全部被中和。

### P1-07 【部署与网关安全】反代信任为空、内网弱默认口令、多余挂载与请求头剥离
- **来源**：`security-redteam` #7（与 `backend-architect` 交叉提示去重合并）
- **精确 `file:line` 证据**（已逐行核验校正）：
  - `deploy/compose.server.yml:62`（`learning-service` 多余挂载 `ai_workspace_data`；全模块 `src/main` 0 引用）、`L288`（`GATEWAY_TRUSTED_PROXIES:-` 默认为空）
  - `deploy/compose.intranet.yml:159`（`NEBULA_PASSWORD:-nebula` 弱默认口令）、`L333`（`learning-service` 多余挂载）、`L401`（`GATEWAY_TRUSTED_PROXIES:-` 默认为空）
  - `backend/learning-gateway/src/main/java/edu/wfust/learning/gateway/TraceAndSecurityGlobalFilter.java:38`（仅移除 `INTERNAL_SERVICE_TOKEN_HEADER`，未移除 `X-Internal-Token`）
  - `backend/learning-common/src/main/java/edu/wfust/learning/common/AuthRevocationKeys.java:64-72`（令牌为空时与 `JWT_SECRET` 同源派生）
- **核验结论**：**通过**。全部 5 处均已实证确认（已修正 `security-redteam` 原报的 4 处行号偏移）。
- **改动范围估算**：2 个 Compose 文件 + 1 个过滤器（`< 25` 行）+ 1 个网关单测。
- **具体实施步骤**：移除两份 Compose 中 `learning-service` 的 `ai_workspace_data` 挂载；内网 Compose 将 `NEBULA_PASSWORD` 改为必填 `:?`；部署模板补充 `GATEWAY_TRUSTED_PROXIES` 配置与生产独立 `AI_INTERNAL_SERVICE_TOKEN` 说明；网关 `TraceAndSecurityGlobalFilter` 同步 `headers.remove("X-Internal-Token")`。
- **量化验证方式**：双环境 `docker compose --env-file ... config --quiet` exit `0`；网关单测断言外部注入 `X-Internal-Token` 被剥离；去掉挂载后冒烟测试全绿。

### P1-08 【超时预算 + 网关与配额性能】消除 60s 零余量、EventLoop 排序加节流与配额扫描收敛
- **来源**：`backend-architect` #8、#10
- **精确 `file:line` 证据**：
  - `deploy/compose.server.yml:95,139-140`（`AI_SERVICE_READ_TIMEOUT: 60s` == `AI_MODEL_HTTP_TIMEOUT: 60s` 零余量；`AI_STREAM_TIMEOUT: 200s`）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/runtime/AgentRunController.java:162`（硬编码 `115s`）
  - `backend/learning-gateway/src/main/java/edu/wfust/learning/gateway/GatewayRateLimitGlobalFilter.java:132-151`
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/workspace/SessionWorkspaceFileService.java:472-516`
- **核验结论**：**通过**（关于网关+下游重复查 Redis 3 次 GET 已作为 ACL 合规权衡保留在驳回/备注区，不改为批量命令）。
- **改动范围估算**：4 个文件（约 80 行）+ 定向单测。
- **具体实施步骤**：`AI_SERVICE_READ_TIMEOUT` 提至 `>= AI_MODEL_HTTP_TIMEOUT + 10s`（如 `75s`），`AgentRunController` 改为注入 `ai.stream.timeout` 减 5s 余量；`GatewayRateLimitGlobalFilter.cleanupIfOversized` 增加 `AtomicBoolean cleaning` 与最小间隔节流；`SessionWorkspaceFileService` 增加 `AtomicLong approxGlobalBytes`、淘汰前 `tryLock(otherSession)` 避开活跃写入、异步触发 `lazyCleanupIfDue`。
- **量化验证方式**：并发单测断言 `cleanupIfOversized` 仅单线程执行；多会话并发触顶写入测试断言零误删、零 `NoSuchFileException`。

### P1-09 【低成本尾项打包】后端与 Bridge 6 项小瑕疵顺手修
- **来源**：`backend-architect` #11、`security-redteam` #8（合并去重）
- **精确 `file:line` 证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/AdminUserMapper.java:19-20,40-41`（双通配符 `LOWER(...) LIKE CONCAT('%', ...)`）
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/WrongQuestionClosedLoopService.java:845-875`（空结果缺负缓存）
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/SpacedReviewService.java:191-213,227-233`（锁内 `Thread.sleep`）
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/diagnosis/CognitiveDiagnosisService.java:254-320`（`refreshGuidance=true` 无双击去重）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java:2076`（核验校正为 `L2076`，兜底硬编码 `2048` vs 默认 `1024`）
  - `python-knowledge-bridge/app.py:83-93,170-189`（异常分支重复 `reset(token)` 与 `chunks` + `b"".join` 翻倍内存）及 `file_parser.py:157,342,535`（Zip 解压流字节上限与异常回显脱敏）、`UnresolvedQuestionNotificationBroker.java:105-136`（先踢旧再抢全局槽位顺序）
- **核验结论**：**通过**（低风险、单点独立；其中 `app.py` 重复 `reset` 已有 `except ValueError` 兜底，属卫生清理）。
- **改动范围估算**：各文件 5–20 行，总计约 100 行，可拆分或单批独立回滚。
- **具体实施步骤**：按文件依次补负缓存（TTL 60s）、将 `sleep` 移出锁外、增加并发去重、对齐 `maxTokens` 兜底、改 `bytearray` 缓冲与流式解压限制、调整 SSE 槽位申请顺序（先抢槽再逐旧）。
- **量化验证方式**：各模块对应既有单测 + 针对负缓存命中、Zip 伪造头流式拦截、并发满额不断旧连接的 3 个新增用例全绿。

### P1-10 【前端性能与包体积】`echarts/core` 按需引入 + `ResizeObserver` + 流式 Markdown 记忆化
- **来源**：`frontend-ux` 三.1、三.2
- **精确 `file:line` 证据**：
  - `frontend/src/domain/chartExport.ts:1`（`import * as echarts from 'echarts'`；`frontend/dist/assets/charts-DOSpK4x4.js` 实测 **1090.8 KB**）
  - `frontend/src/components/ExperimentComparisonCharts.vue:68-90`（仅监听 `window.resize`，未响应侧栏 `240px <-> 72px` 折叠）
  - `frontend/src/components/MarkdownContent.vue:38-45`（流式逐 token 重解析）
  - `frontend/src/components/MermaidDiagram.vue:32,48`（重复初始化）
- **核验结论**：**通过**（dist chunk 大小已独立核验属实）。
- **改动范围估算**：5–6 个前端文件（约 120–160 行）。
- **具体实施步骤**：迁移至 `echarts/core` 按需注册实际使用的 Chart / Component / CanvasRenderer；抽离 `useChartResize(hostRef, chartRef)`（基于 `ResizeObserver`）替换各图表组件纯 `window.resize`；`MarkdownContent` 对已完成段落按引用记忆化并配合 `requestAnimationFrame` 节流流式更新；`MermaidDiagram` 将模块 Promise 与主题态提升至模块级单例。
- **量化验证方式**：`npm run build` 实测 `charts` chunk 体积预计下降 **35%–55%**（`<= 650 KB`）且保持 `0 error / 0 chunk warning`；手动/Playwright 切换左侧栏折叠态断言图表无裁切。

### P1-11 【前端交互与下载一致性】路由上下文刷新、跨文件残余清空、CSV 截断提示与延时 revoke
- **来源**：`frontend-ux` #3、#4、#6（`EvaluationAdminView` 部分）、#7
- **精确 `file:line` 证据**：
  - `frontend/src/views/TutorView.vue:446`（同步 revoke）、`L852`（watch 未调 `resolvePointContext()`）、`L2325`（桌面端误改 `mobileDrawerOpen`）
  - `frontend/src/components/TutorWorkspaceDrawer.vue:205`（`lines.slice(0, 60)` 静默截断）、`L1192`（切换文件未清转存结果）
  - `frontend/src/views/EvaluationAdminView.vue:130-162`（无序号守卫且 `<2` 条件不清旧 `compareReport`）、`L189-214`（吞掉 `observability` 拉取异常）、`L280`（未用 `conditionLabel`）
  - 同步 revoke 其余 3 处：`AdminAgentObservabilityView.vue:486`、`MermaidDiagram.vue:193`、`domain/studyExport.ts:102`
- **核验结论**：**通过**（全部行号已复核确认）。
- **改动范围估算**：6 个前端文件（约 70–100 行）+ 对应测试补充。
- **具体实施步骤**：抽离共享 `downloadBlobDelayed(blob, filename)`（1000ms 后 revoke）替换 4 处同步 revoke；`TutorView` 路由变化重调 `resolvePointContext()` 且仅 `innerWidth <= 900` 切换 `mobileDrawerOpen`；抽屉切文件 emit `clear-save-note-status` 并显示 CSV “仅预览前 60 / 共 N 行”；`EvaluationAdminView` 补 `loadSeq`、`<2` 条件清报告、实证包降级提示与中文条件名。
- **量化验证方式**：Vitest 断言：切换文件转存状态归空、61 行 CSV 呈现截断提示、路由 `knowledgePointId` 切换刷新标题、`downloadBlobDelayed` 在 1000ms 后释放 URL。

### P1-12 【前端无障碍与 1280×800】`--chart-4` 对比度修正、图例防重叠、焦点陷阱与顶栏折叠
- **来源**：`frontend-ux` 四.1、五.2、五.3、五.4
- **精确 `file:line` 证据**：
  - `frontend/src/domain/experimentComparisonCharts.ts:233,305-311`（`--chart-4` `#c98772` 白底对比度实测 **2.92:1** < 3:1；固定 `grid.top: 38`）
  - `frontend/src/components/ExperimentComparisonCharts.vue:160`（静态 `aria-label`）
  - `frontend/src/components/TutorWorkspaceDrawer.vue:769,1173,1215,1355`（缺少焦点陷阱/`inert`；删除按钮嵌套在 `role="tablist"` 内）
  - `frontend/src/views/AdminAgentObservabilityView.vue:613,717,1053`（核验校正进度条样式在 `L717`；`obs-hitl-bar` 静态 `aria-label`）
  - `frontend/src/views/TutorView.vue:2314-2465`（1280×800 顶栏拥挤折行）
- **核验结论**：**通过**（`#c98772` 白底对比度 **2.92:1** 已独立复算证实 FAIL WCAG 1.4.11）。
- **改动范围估算**：5 个前端文件 + 令牌变量（约 90–130 行）。
- **具体实施步骤**：加深 `--chart-4` 确保白底 `>= 3.0:1`（如调整至 `#b26752` 区间并复算）；`grid.top` 随 `legendData.length` 动态预留（`>=7` 项时 `60–68`）并动态生成 `aria-label`；抽屉接入 focus trap + `previousActiveElement` 回焦 + 背景 `inert`；将删除按钮移出 `role="tablist"` 并为各 `tablist` 补齐方向键导航；`obs-hitl-bar` 动态拼入各状态占比；`<1280px` 将次要操作收进“更多”菜单。
- **量化验证方式**：Playwright 在 `1280×800` 与 `1440×900` 双主题检查：`tutor-canvas-header` 单行高度 `<= 48px`、`KG_LITERATURE` 图例与柱顶零重叠、Tab 键无法逃逸抽屉遮罩、`--chart-4` 对比度 `>= 3.0:1`、`scan-vue-classes` 维持 `0 missing classes`。

### P1-13 【测试盲区与文档基线同步】补齐关键单测并刷新 8 份核心文档
- **来源**：四位专家综合 + `security-redteam` 第三节
- **精确 `file:line` 证据**：见下文《六、文档与基线数字对齐清单》。
- **核验结论**：**通过**。`AiStreamConfiguration`（0 测试）、`AgentRunController`（缺首帧 IO 异常）、`AnswerStreamSession`（缺并发幂等）、`PptPipelineOrchestrator`（缺并发心跳与大文件释放）、`QuizDiagnosisService`（缺未作答拦截）、`SessionWorkspaceFileService`（缺 `.ctx_offload` 隔离与淘汰竞态）均为高价值盲区；文档滞后于 `3436637`。
- **改动范围估算**：建议在 P0/P1 修复批次收尾时同步补测与刷新文档。
- **具体实施步骤**：每项 P0/P1 修复绑定对应回归单测，全部通过后一次性重跑三端测试并更新 `README.md`、`docs/api.md`、`docs/test-report.md`、`docs/功能扩展清单.md`、`docs/毕业设计工程验收报告.md`、`docs/development/nightly-optimization-log.md`。
- **量化验证方式**：三端全量测试全绿且权威实测计数在 8 份核心文档中完全一致（零漂移）；违规禁词扫描 `0` 命中。

---

## 四、P2 高亮点微创新功能（7 条）

### P2-01 【答辩+论文 ROI 第 1】Space 3 PPT 入库跨批次语义冲突仲裁、先修环路检测与实体消歧建议
- **来源**：`ai-innovator` 提案 3
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/OnlineBekoAndRulesSupport.java:134-205`（仅检测批内自环、长从句主语、逆边冲突与极性互斥）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/pipeline/Iter2TripleExtractionService.java:238,261,382-405`（仅发起 1–2 次模糊检索并以精确字符串 `existingTripleKeys().contains(...)` 判重）
- **核验结论**：**通过（零迁移、严格只读 `Space 3`、不碰 `Space 1/2`）**。真实缺口确凿，答辩现场演示“上传第二份含先修矛盾课件即刻弹出 `A → B → C → A` 环路路径并自动取消默认勾选”，视觉冲击力与科研价值极强。
- **改动范围估算**：Python Bridge 1 个内部端点（仅放行 `space_id == 3`，`1/2` 返回 `403`）+ Java 流水线 2–3 类 + 前端审校红框告警（约 250–350 行）。
- **具体实施步骤**：
  1. Bridge 新增 `GET /internal/knowledge/graph-snapshot?space_id=3`（校验 `X-Internal-Token`，复用 `_triple_cache`）。
  2. 新增 `CROSS_GRAPH_ASYMMETRIC_CONFLICT`、`CROSS_GRAPH_OPPOSITE_CONFLICT`、`CROSS_GRAPH_PREREQ_CYCLE`（有界 DFS 深度 `<=6`、访问节点 `<=500`）与 `ENTITY_MERGE_SUGGESTION`（缩写 + bigram Jaccard `>=0.65` + 可选向量余弦 `>=0.85`）。
  3. 命中项降级 `defaultSelected = false` 并附 `conflictEvidence` 交由教师 HITL 裁决。
- **量化验证方式**：构造含逆边/极性冲突/3 跳先修环/同义简称的合成测试 PPT，统计冲突拦截率、环路阻断率、重复顶点缩减率与误报率（并验证请求 `space_id=1/2` 均返回 `403`）。

### P2-02 【答辩+论文 ROI 第 2】CRAG 检索前证据充分度门控 + 流式 KG-FVA `faithfulness_patch` 闭环
- **来源**：`ai-innovator` 提案 2
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AgentScopeProperties.java:992`（默认 `autoRepairSyncEnabled = false`）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/TutorAgentOrchestrator.java:1121,2054,2087-2099`（流式链路传 `precomputedAudit=null`，仅事后被动审计）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/WrongQuestionAnalyzeService.java:171-205`（仅白名单校验三元组结构，未调 `KnowledgeFaithfulnessAuditor`）
- **核验结论**：**通过（零迁移、复用既有审计器与 SSE 通道）**。
- **改动范围估算**：`ai-service` 3 个核心类 + `TutorView.vue` / `TutorAnswerCard.vue` 轻量补丁卡片（约 220–320 行）。
- **具体实施步骤**：
  1. 检索后计算充分度 `S_ev = 0.45·top1 + 0.30·entityCov + 0.25·meanTop3`：`>=0.62` 直达、`[0.35,0.62)` 单次放宽重检（发 `crag_action`）、`<0.35` 快速诚实拒答+转交教师。
  2. 流式终态命中 `CONTRADICTION_ALERT` 且剩余超时 `> 4s` 时触发单次纠偏，推送新增可选 SSE 事件 `faithfulness_patch`；仅在净忠实度上升且冲突下降时采纳渲染。
  3. 在 `WrongQuestionAnalyzeService.parseJsonResponse` 后复用 `KnowledgeFaithfulnessAuditor.audit`，若检出矛盾则标警或回退确定性规则兜底。
- **量化验证方式**：论文第 5 章对照开关前后的冲突告警率、净忠实度、无证据无效 Token 节省率、错题矛盾拦截率与常规首字延迟回归（目标 `<= 5ms`）。

### P2-03 【论文第 5 章核心】HippoRAG-2 式轻量 PPR + BM25 + RRF 多路检索与三元组向量 LRU 缓存
- **来源**：`ai-innovator` 提案 1
- **精确 `file:line` 证据**：
  - `python-knowledge-bridge/service.py:111-116,194-225`（仅无权重 bigram hits 补全 + 单一余弦截断）
  - `python-knowledge-bridge/scoring.py:27-41`（每次全量 CPU encode，无向量缓存）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/KnowledgeRetrievalEnhancer.java:73,244`（静态 `GENERIC_OUTLINE_ENTITIES` 枢纽惩罚）
- **核验结论**：**通过（零迁移、低内存增量 `< 10MB`、开关隔离 `space_id=1` 基准）**。依赖建议：在 `P1-01` 解除全局串行锁后落地。
- **改动范围估算**：`python-knowledge-bridge` 2–3 个文件（约 200–280 行）+ 评估单测。
- **具体实施步骤**：
  1. 在 `scoring.py` 增加按 `(space_id, hash(s,p,o))` 索引的有界 LRU 向量缓存（上限 4096 条，约 3–6MB；`upsert_triples` 后按 `space_id` 失效）。
  2. 新增 BM25 稀疏路与 Hub 抑制型轻量 PPR（`T=12, α=0.15`，`W(u→v) ∝ 1/log(1+deg(v))`，仅 `Space 2/3` 开启），用加权 RRF（`k=60`）融合三路排名。
  3. 环境变量控制开关，`space_id=1` 默认严格走原逻辑确保基线零污染。
- **量化验证方式**：多跳测试集对比 `Recall@10` / `MRR` / `nDCG@10` 及 Bridge retrieve P50/P95 延迟（冷启动后预计下降 55%–75%）。

### P2-04 【工程/面试深度】迹驱动自动化智能体黄金集回归评测台（Golden Eval Harness）
- **来源**：`ai-innovator` 提案 4（**已修正“ablation 零命中”措辞，区分在线消融与离线黄金集回归**）
- **精确 `file:line` 证据**：`backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/AdminAgentObservabilityController.java:13,22`（当前仅在线聚合与快照导出）；全库检索 `golden-agent|eval_harness|GoldenEval` 确为 **0** 命中。
- **核验结论**：**通过（零迁移、零 LLM 成本、单键 Redis `slp:as:eval:latest` 合规）**。
- **改动范围估算**：1 个静态 JSON 黄金集（48–60 例）+ 1 个评测执行器 + 2 个 `ADMIN` 端点 + 观测台卡片（约 250–320 行）。
- **具体实施步骤**：构造覆盖 6 维能力与 3 类反事实微扰（逆边翻转、注入否定词、同参死循环）的脱敏黄金集，零 LLM 成本直驱 `HybridTutorIntentRouter`、`ToolGuardAndRetryMiddleware`、`AgentLoopStateMachine`、`KnowledgeFaithfulnessAuditor` 与 `AdaptiveMetacognitiveScaffoldPolicy`；新增 `POST /golden-eval/run`（`Semaphore(1)`）与 `GET /golden-eval/latest`（仅 `ROLE_ADMIN`）。
- **量化验证方式**：单次执行 `< 500ms`，直接输出可入论文第 5 章的模块级消融基准表（路由 Macro-F1、工具误裁率、矛盾召回 P/R/F1、死循环 100% 拦截率）。

### P2-05 【纵向闭环特色】跨会话学习者情景记忆蒸馏、自动毕业与一键遗忘
- **来源**：`ai-innovator` 提案 5
- **精确 `file:line` 证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/ContextCompactionMiddleware.java:216,240`（仅单会话 24h）
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/agent/scaffold/AclSafeRedisScaffoldStateStore.java:28-29,135`（仅 2h `feynmanGapKey`）
- **核验结论**：**通过（零迁移、单键 Redis `slp:as:mem:{userId}` `GET`/`SET EX 7d`/`DEL` 合规；必须显式限定仅用于对话易错提醒优先级，绝不触碰间隔复习模块 14 天半衰期调度规则）**。
- **改动范围估算**：1 个记忆 Store 类 + 2 个学生透明接口（`GET/DELETE /api/ai/memory`）+ 脚手架注入点（约 180–240 行）。
- **具体实施步骤**：每轮零 LLM 蒸馏写入结构化易错项（上限 6 条、`<=1500` 字符，不存原始对话或题库答案，双过 `scrubModelOutput / scrubToolAnswers`）；按时间显著度与验证次数衰减，累计自主桥接 `verifiedCount >= 2` 自动毕业；暴露 `ROLE_STUDENT` 本人查看/一键遗忘接口。
- **量化验证方式**：纵向轨迹测试「Session 1 误解关系方向 → 换 Session 2 命中 1 行非剧透提醒 → 桥接 2 次自动清除 → `DELETE` 一键清空 100%」，校验额外 Prompt 开销 `<= 80` Tokens。

### P2-06 【答辩视觉增强】`EvaluationAdminView` Paas 二维散点图与观测台交叉筛选
- **来源**：`frontend-ux` 四.2
- **精确 `file:line` 证据**：`frontend/src/views/EvaluationAdminView.vue`（全文 0 个 ECharts 实例，仅表格与卡片）、`frontend/src/views/AdminAgentObservabilityView.vue:717`（舱壁高利用率无告警色，无交叉筛选）
- **核验结论**：**通过（零新增后端接口，复用 `P1-10` 按需 ECharts）**。
- **改动范围估算**：2 个管理端视图（约 180–260 行）。
- **具体实施步骤**：在 `EvaluationAdminView` 增加 Paas 相对教学效率二维散点图（横轴 `Z_M`、纵轴 `Z_P`、斜线 `E=0` 等效率基线，下拉选项附 `(n=X)` 样本量）；在 `AdminAgentObservabilityView` 增加点击意图/舱壁/停机原因交叉筛选 `recentTraces`、舱壁利用率 `>=80%` 或 `rejectedCount > 0` 告警色、工具表按 P95/失败率排序与可选自动轮询。
- **量化验证方式**：Vitest 覆盖筛选联动与空/小样本（`n < 3`）降级态；Playwright 双视口双主题截图检查零溢出与清晰可读。

### P2-07 【可维护性渐进重构】前后端巨型单文件分批无破坏拆分
- **来源**：`backend-architect` 第三节、`frontend-ux` 三.3
- **精确 `file:line` 证据**（实测总行数，含空行）：
  - 后端：`TutorAgentOrchestrator.java`（**2853**）、`AgentObservabilityStore.java`（**1970**）、`SessionWorkspaceFileService.java`（**1207**）、`CognitiveDiagnosisService.java`（**1149**）、`WrongQuestionClosedLoopService.java`（**1107**）、`PptPipelineOrchestrator.java`（**1095**）
  - 前端：`TutorView.vue`（**3419**）、`TutorWorkspaceDrawer.vue`（**2967**）、`TutorAnswerCard.vue`（**2065**）、`AdminAgentObservabilityView.vue`（**1941**）
- **核验结论**：**通过（建议放在 P0/P1/高亮点功能稳定后按独立小 PR 渐进执行，绝不与功能变更混提交）**。
- **改动范围估算**：每类/每组件 1 次纯结构重构提交，保持外部 API / props / emits 零破坏。
- **具体实施步骤**：优先拆离 `TutorView.vue`（`useTutorWorkspacePanel`、`useTutorEscalation`、`useTutorHitlActions`、`useTutorRuntimeStream`）与 `TutorAgentOrchestrator.java`（续跑管理器、忠实度审计协作器、学情预取器），目标主文件降至 `< 1000` 行。
- **量化验证方式**：每次拆分后零新增警告、全量单测数不变且 100% 通过。

---

## 五、驳回与去重记录

| 类型 | 原报告来源与条目 | 核验结论与理由 |
| --- | --- | --- |
| **已实现/已修复（防重复）** | `AdminPptImportService` 缓存失效、`app.py` 预热取消与 `/health` 脱敏、`SessionWorkspaceFileService` `Collections.synchronizedMap`、`ResumeSseSession` `ReentrantLock`、`AppRoleNavigation`/`ExperimentTaskAdminView` 告警 | 经真实源码与提交历史确认均已落地（如 `AdminPptImportService.java:207`、`app.py:55-68,111-117`、`SessionWorkspaceFileService.java:77-88`、`1bfdd4e`），不重复排期 |
| **跨报告去重合并** | `PptPipelineOrchestrator.csvCell`（#8↔#10）、`X-Internal-Token` 剥离（#8↔#10）、`AgentRunController` 首帧 IO 失败泄漏（#8↔#10）、`AnswerStreamSession` 锁内阻塞 IO（#8↔#10）、`app.py` 重复 `reset(token)`（#8↔#10）、`memoryOwners` 降级权衡（#8↔#10） | 已合并至 `P0-04`、`P1-05`、`P1-06`、`P1-07`、`P1-09` 单条跟进，避免重复计费与双改冲突 |
| **红线驳回（V24 零迁移）** | `backend-architect` #6 附带的 `quiz_attempt(submitted_at)` / `course_study_progress(completed, updated_at)` 新增 Flyway 索引迁移 | **驳回在当前 V24 版本新增 SQL 脚本**；仅采纳其零迁移 SQL 重写方案，索引项留作未来跨版本备选 |
| **红线驳回（Redis 单键 ACL）** | `security-redteam` #8 讨论引入 Lua 消除极窄 GC 误删窗口；`backend-architect` #10 提及网关与下游重复查 3 次 Redis（6 次 GET） | **驳回引入 Lua/`EVAL` 与 `MGET` 合并方案**；严守单键 ACL 白名单，保留续租周期 `< TTL/3` 与纵深防御现状说明 |
| **措辞失实勘误** | `ai-innovator` 提案 4 称“全库检索 `golden\|eval_harness\|benchmark\|replay\|ablation` 零命中” | **部分驳回**：`ablation` 在在线消融代码（`PythonKnowledgeClient.java:95,104`、`AiController.java:93,245`）中存在命中；真正 0 命中的是离线黄金集回归评测台，已修正表述 |
| **数字/行号勘误** | ① `backend-architect` 报“后端 160 个 `*Test*.java`”；② `security-redteam` 报告若干行号偏移；③ `backend-architect` / `frontend-ux` 个别 ±1~3 行偏移 | ① 排除构建产物后实测 `backend/**/src/test/**/*Test*.java` 为 **156** 个（658 个测试注解）；② 修正 `compose.server.yml`（`L62`/`L288`）、`compose.intranet.yml`（`L159`/`L333`/`L401`）、`AnswerService.java:289`、`FeynmanEvaluationService.java:367-375`、`AttachmentPromptSupport.java:302-304`、`docs/功能扩展清单.md`（无 `53d8758..542eb10` 字样）；③ 修正 `TutorAgentOrchestrator.java:2076`、`compose.server.yml:95,148,220-221`、`AdminAgentObservabilityView.vue:717` |

---

## 六、文档与基线数字对齐清单

针对旧基线数字 **`636 / 40 / 599 / 238`** 及 `8692b4a` 文档更新后的最新漂移，实测对齐如下：

| 指标维度 | 历史旧基线（已标注为阶段快照，可保留） | 文档当前宣称（`8692b4a` 时点） | `HEAD 3436637` 实测现状与对齐建议 |
| --- | --- | --- | --- |
| **后端 Maven 四模块测试** | **`636/636`**（`11/327/285/13`；见 `docs/test-report.md:621`、`docs/毕业设计工程验收报告.md:501`） | **`665/665`**（`18/336/298/13`；见 `README.md:107`、`docs/test-report.md:659`、`docs/毕业设计工程验收报告.md:529`、`nightly-optimization-log.md:29`） | 静态扫描 `src/test` 共 **156 个 `*Test*.java` / 658 个 `@Test/@ParameterizedTest/@RepeatedTest` 注解**；因 `0f443dd` 新增 `CsvSanitizerTest` 等用例，**须在批次修复后重跑 `mvn test` 刷新权威值（预计 `> 665`）** |
| **Python Knowledge Bridge 测试** | **`40/40`**（见 `docs/test-report.md:569,586,606,626,646`、`docs/毕业设计工程验收报告.md:451,468,485,502,519`） | **`41/41`**（见 `README.md:108`、`docs/test-report.md:660`、`docs/毕业设计工程验收报告.md:529`、`nightly-optimization-log.md:30,78,93`） | **已漂移 -1**：`69138f3` 在 `test_app_observability.py:83` 新增 `test_lifespan_tracks_and_cancels_warmup_task_on_shutdown`，实测根目录 7 个 `test_*.py` 共 **`42` 个 `def test_`**，应刷新为 `42/42` |
| **前端 Vitest 测试** | **`132 文件 / 599 项`**（见 `docs/test-report.md:627`、`docs/毕业设计工程验收报告.md:503`；后续快照 `132 / 608` 见 `docs/test-report.md:647`） | **`139 文件 / 660 项`**（见 `README.md:109`、`docs/test-report.md:661`、`docs/毕业设计工程验收报告.md:529`、`nightly-optimization-log.md:31`） | 测试文件数仍为 **139** 个；因 `6af99ac`/`eb7775f`/`0f443dd`/`3436637` 均新增测试用例，**须重跑 `npx vitest run` 刷新权威值（预计 `> 660`）** |
| **Playwright 冒烟场景数** | **`238/238`** 双视口（见 `docs/ui-design.md:341,356`、`docs/test-report.md:610,630`、`docs/毕业设计工程验收报告.md:488,505`） | `242/242`（`docs/test-report.md:650`）+ 多视口双主题 `72/72 ISSUES=0`（`nightly-optimization-log.md:36`） | 历史快照合理；本批 `P0-10`/`P1-12`/`P2-06` 改动后重跑并补充 `1280×800` 单行顶栏与热力对比度校验 |
| **提交范围锚点滞后** | `README.md:103`、`docs/api.md:330` 停留 `53d8758..542eb10`；`nightly-optimization-log.md:7` 写“领先 10 提交” | `L43` 称 `AppRoleNavigation`/`ExperimentTaskAdminView` 仍有告警 | 现 `HEAD` 为 `3436637`（`ahead 2`），漏记 `15bf0d9`..`3436637` 共 8 个提交，且 `1bfdd4e` 已清理上述告警；另 `README.md:105` 等防公式注入“已收口”表述与 `P1-06` 存在温差 |
| **Flyway 与合规禁词** | 严格 **24** 个 `.sql`（`V24`） | 严格 **24** 个 `.sql`（`V24`） | 复核 **24** 个脚本无变化；8 份核心文档违规间隔复习算法禁词 **0 命中** |

---

## 七、推荐执行批次与回滚边界

遵循「**先止血安全与崩溃、再稳并发与体验、最后叠论文亮点与拆分**」原则，每一批均为独立原子提交集合，可按 `git revert` 整批无损回滚（**全程零新增 Flyway 迁移、无数据结构破坏性变更**）：

| 批次 | 包含条目 | 预估风险 | 核心回滚边界 | 放行门禁 |
| --- | --- | --- | --- | --- |
| **Batch 1 · 紧急止血（安全+泄漏+状态）** | `P0-01`、`P0-02`、`P0-03`、`P0-04`、`P0-06`、`P0-07`、`P0-08`、`P0-09`、`P0-10` | 低–中 | 每条独立子系统（题库诊断 / 冷外存 / 流线程池 / 观测台 / 前端视图），回滚不影响数据库与已有 Redis 键结构 | 对应新增单测 + 三端全量单测 + 对比度复算 |
| **Batch 2 · 512m OOM 与中危安全收口** | `P0-05`、`P1-03`、`P1-04`、`P1-05`、`P1-06`、`P1-07` | 低–中 | 仅改文件流转、过滤器、脱敏工具、Compose 配置；零破坏外部接口契约 | Compose `config --quiet` + 防注入/防公式单测 + 3 并发 PPTX 压测 |
| **Batch 3 · 并发/SQL/性能与无障碍** | `P1-01`、`P1-02`、`P1-08`、`P1-09`、`P1-10`、`P1-11`、`P1-12` | 低–中 | SQL 重写兼容 H2/MySQL 8；`echarts/core` 仅影响前端打包；无新接口 | `EXPLAIN` 确认 + `npm run build` chunk 体积对比 + Playwright 双视口双主题 |
| **Batch 4 · 论文第 5 章与答辩亮点** | `P2-01`、`P2-02`、`P2-03`、`P2-04`、`P2-05`、`P2-06`（推荐顺序：`P2-01` → `P2-02` → `P2-03` → `P2-04` → `P2-06` → `P2-05`） | 中 | 每项均挂独立配置开关（如 `space_id=1` 走原路径、可选 SSE 事件），出问题可秒级关开关降级 | 合成测试集指标表 + `Space 1/2` 只读 403 断言 + 端到端演示演练 |
| **Batch 5 · 渐进拆分与权威文档收官** | `P2-07`（纯结构重构，独立小 PR）+ `P1-13`（统一刷新 8 份核心文档） | 极低 | 不与功能逻辑混提交，单文件回滚零副作用 | 全量门禁复跑 + 报告/文档计数 100% 一致 + `git diff --check` exit `0` |
