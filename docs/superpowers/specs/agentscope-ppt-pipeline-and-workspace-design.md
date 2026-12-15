# 基于 AgentScope Java 2.0.5 的会话隔离工作区、PPT 智能建课流水线与并行编排架构设计

> **状态**：待审阅（模式 A：架构设计审批制 — 审批通过前不修改任何业务源码）  
> **基准基线**：`master` @ `c885982`，Flyway `V24`（共 24 个 SQL 迁移脚本），外部 `Mecha-QA` / `edc` / NebulaGraph `space_id=1,2` 只读边界锁定  
> **技术栈**：Java 21 + Spring Boot 3 + `io.agentscope:2.0.5` + Spring Cloud Gateway + Python FastAPI (`python-knowledge-bridge`) + NebulaGraph + MySQL 8 + Redis 6 (ACL) + Vue 3 + TypeScript  

---

## 1. 设计目标与既有底座核查

### 1.1 本次增量建设的三大目标
在平台已上线的 AgentScope Java 2.0.5 底座之上，补充三项高价值、端到端闭环能力：
1. **学习助手「会话级隔离沙箱工作区文件工具」**：使 `/tutor` 对话助手能够在严格受控的学生会话沙箱目录内创建、读取、精准局部修订 `.md` / `.mmd` / `.csv` / `.txt` 学习产物，生成前后修订 Diff，支持前端抽屉实时渲染预览、UTF-8 安全下载与一键转存为个人正式学习笔记。
2. **管理端「上传 PPT → `iter2` 三元组抽取 → 图空间写入 → 自动创建课程/章节/知识点/题目草案」流水线**：复用 `python-knowledge-bridge` 与 `edc` 仓库经验证的 `iter2`（OIE → Schema 对齐/Canonicalize → 精细重抽）方法论，通过 AgentScope 多阶段串并行流水线构建建课草案，强制经过管理员前端可视化审校闸门（HITL）后，事务性写入 MySQL V24 课程/题库表并受控增量写入目标 NebulaGraph 课程图空间（默认 `space_id=3`，支持图谱离线降级导出）。
3. **复杂学习请求的并行子智能体编排优化**：对同时涉及“个人学情诊断/薄弱点/遗忘风险”和“课程知识图谱关联/路径”的多维复杂提问，利用 `io.agentscope:2.0.5` 原生并行机制协同调度 `LearnerContextAnalyst` 与 `GraphEvidenceCoach` 并发取证，并将并行执行轨迹与耗时纳入 `TutorAgentTracePanel` 与 `AgentObservabilityStore`。

---

### 1.2 `io.agentscope:2.0.5` 真实产物与并发 API 核验（`.m2` 实测）
动手设计前已核查本地 Maven 仓库 `agentscope-bom:2.0.5` 与 `agentscope-core-2.0.5.jar` 类索引及字节码签名（`jar tf` + `javap`）：
- **关键版本差异事实**：`io.agentscope:agentscope-core:2.0.5` **已移除** `1.x` 时代的 `io.agentscope.core.pipeline.FanoutPipeline` 与 `io.agentscope.core.pipeline.SequentialPipeline` 类，不应在设计中假定不存在的包名。
- **`2.0.5` 原生并行与编排原语**：
  1. **工具级并行**：`ToolkitConfig.builder().parallel(boolean).executorService(ExecutorService).executionConfig(ExecutionConfig).defaultContext(ToolExecutionContext).build()` 配合 `new Toolkit(ToolkitConfig)`，在 `Toolkit.callTools(...)` 内通过 `ToolExecutor.executeAll(..., parallel, ...)` 并发执行同批次多个只读工具调用。
  2. **多智能体 Fanout / Sequential 编排**：基于 Project Reactor（`Mono.zip` / `Flux.flatMap`）在 `ai-service` 内封装两个轻量编排器：
     - `AgentFanoutExecutor`：携带隔离的 `StudentRequestContext` 与 `TraceId`，以 `Mono.zip` + 有界工作线程池并行驱动多枚 `ReActAgent`（配置 `DeepSeekFormatter` 与 `.nativeStructuredOutputWithTools(false)`）并实施分支超时控制；
     - `AgentSequentialPipeline`：面向 PPT 建课流水线，按确定性阶段状态机串联执行，并在每阶段结束将检查点持久化到 ACL 安全 Redis 存储。

---

### 1.3 既有底座复用清单（严禁重复造轮子）

| 模块 | 直接复用的既有类/组件 | 本次增量职责 |
|---|---|---|
| `ai-service` Agent 底座 | `TutorAgentOrchestrator`, `AgentScopeProperties`, `AgentScopeModelFactory`, `AgentExecutionModels` | 扩展沙箱工具注册、复杂请求并行 Fanout 分发、PPT 多阶段编排 |
| `ai-service` 会话与安全 | `AclSafeRedisAgentStateStore`, `BoundedInMemoryAgentStateStore`, `AgentStateSanitizer`, `AgentStateStoreConfiguration`, `AiSecurityConfig` | 复用 `slp:as:*` ACL 仅 `GET/SET/DEL/PING` 规范与脱敏器，新增 `/api/ai/workspace/**` 学生鉴权与 `/api/ai/admin/ppt-pipeline/**` 管理员鉴权 |
| `ai-service` 中间件与工具 | `InputGuardAndBudgetMiddleware`, `ToolOutputBoundMiddleware`, `ThreeStateToolPermissionMiddleware`, `EvidenceAndAntiCheatMiddleware`, `TraceAndMetricsMiddleware`, `ContextCompactionMiddleware`, `HitlProposalService`, `AgentObservabilityStore` | 纳管沙箱文件工具权限策略与输出限长、记录并行 Fanout 指标与步骤轨迹 |
| `ai-service` 业务客户端 | `LearningContextClient`, `LearningWriteClient`, `AnswerStreamSession` | 复用 `LearningWriteClient` 沉淀笔记，扩展 PPT 建课落库客户端与 SSE `workspace_file_updated` 事件 |
| `learning-service` | `AdminController`, `AdminService`, `QuestionPayloadValidator`, `PythonGraphClient`, `KnowledgeController`, `LearningNotesService`, `RedisKeys`, `SecurityConfig` | 复用 `AdminService.evictCatalogCaches(courseId)`、题库校验器与笔记接口；新增 PPT 事务建课接口与图谱增量入库客户端方法 |
| `python-knowledge-bridge` | `app.py`, `service.py`, `file_parser.py`, `nebula_retriever.py`, `entity_resolver.py`, `nebula/import_edc_space.py` | 扩展 OOXML 幻灯片结构化提取（内部接口）与 `space_id=3` 受控增量写入/清缓存接口 |
| `frontend` | `TutorView.vue`, `TutorAgentTracePanel.vue`, `MarkdownContent.vue`, `MermaidDiagram.vue`, `AdminContentCenterView.vue`, `navigation.ts`, `routePrefetch.ts`, `tutor.ts`, `admin.ts`, `types.ts`, `session.ts` | 新增 `TutorWorkspaceDrawer.vue` 与 `AdminPptPipelineView.vue`，扩展并行轨迹展示 |

---

### 1.4 绝对不可逾越的红线清单
1. **0 新增 Flyway 迁移**：本轮全部课程、章节、知识点、学习小节与题库草案均直接落入 V1–V24 现有表（`course`、`teaching_dashboard_config`、`course_chapter`、`knowledge_point`、`course_study_section`、`question_bank_version`、`question_bank_import`、`quiz_question`），严格保持 24 个迁移脚本（V24 终版）。
2. **外部只读与图空间保护**：绝不改动外部 `Mecha-QA`、模型权重及本仓只读参考目录 `edc/`；NebulaGraph `space_id=1`（`air_ticket`）与 `space_id=2`（`textbook_ch3_pptx`）永久锁定为只读，仅允许 `writable_space_ids={3}`（`multi_subject_kg`）在管理员审校确认后增量写入。
3. **跨模块绝对隔离**：`/api/ai/compare*` 科研对照实验链路 100% 物理隔离；`RANKED` 后台系统提示词正文绝不进入 SSE 事件、沙箱文件、PPT 草案、Redis 缓存、观测台或日志；绝不向学生返回或写入未作答题目 `answer_json` / `explanation`。
4. **生产 Redis 6 命令 ACL 合规**：全部新增 Redis 状态键均使用 `slp:as:*` 前缀，**严格只允许调用 `GET`、`SET`（含 `EX` / `NX`）、`DEL`、`PING`**，严禁使用 `EXISTS`、`HSET`、`RPUSH`、`SCAN`、`KEYS`、`EVAL`。
5. **模型适配与样式硬门禁**：所有新增 Agent 继续通过 `AgentScopeModelFactory` 显式装配 `DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)`；前端严格保持 `0 !important`、`0 missing classes`、`0 chunk warning`、浅色/暗黑双主题无紫蓝渐变与白卡套白卡、保持管理员 3 大顶层工作台与单滚动视口约束。

---

## 2. 总体架构拓扑

```mermaid
flowchart TB
    subgraph FE["Vue 3 前端"]
        TutorUI["/tutor 工作台<br/>TutorWorkspaceDrawer + 并行轨迹"]
        AdminUI["/admin/content?tab=ppt-pipeline<br/>PPT 智能建课审校台 (HITL)"]
    end

    subgraph GW["learning-gateway :8080"]
        SecFilter["TraceAndSecurityGlobalFilter<br/>GatewayRateLimitGlobalFilter<br/>TtsJwtAuthGlobalFilter"]
    end

    subgraph AI["ai-service :8082 (AgentScope Java 2.0.5)"]
        Coord["TutorCoordinator"]
        Fanout["AgentFanoutExecutor<br/>(Mono.zip + Toolkit parallel=true)"]
        SubL["LearnerContextAnalyst"]
        SubG["GraphEvidenceCoach"]
        WsTool["WorkspaceFileTools<br/>SessionWorkspaceFileService"]
        PptPipe["PptPipelineOrchestrator<br/>(AgentSequentialPipeline)"]
        Mid["6 层 Middleware 守卫"]
        RedisACL[("ACL-Safe Redis<br/>slp:as:* (GET/SET/DEL)")]
        SandboxFS[("隔离沙箱磁盘<br/>{base}/{userId}/{sessionId}/")]
    end

    subgraph LS["learning-service :8081"]
        NotesAPI["POST /api/learning/notes"]
        PptImportAPI["POST /api/admin/ppt-pipeline/import-course"]
        GraphClient["PythonGraphClient"]
        MySQL[("MySQL 8 (V24)")]
    end

    subgraph PY["python-knowledge-bridge :8999 (内部边界)"]
        PptParse["POST /internal/files/parse-pptx-slides"]
        TriUpsert["POST /internal/knowledge/triples/upsert"]
        Nebula[("NebulaGraph :9669<br/>只读: space 1,2 | 可写: space 3")]
    end

    TutorUI -->|/api/ai/ask/stream & /api/ai/workspace/**| SecFilter
    AdminUI -->|/api/ai/admin/ppt-pipeline/**| SecFilter
    SecFilter --> AI

    Coord --> Mid --> Fanout
    Fanout --> SubL
    Fanout --> SubG
    Coord --> WsTool --> SandboxFS
    WsTool -.->|归属/Diff元数据| RedisACL
    PptPipe -->|阶段检查点与草案| RedisACL

    SubL -->|学生JWT + X-Trace-Id| LS
    WsTool -->|save-note 转发| NotesAPI --> MySQL
    PptPipe -->|Internal Token| PptParse
    PptPipe -->|管理员确认 commit| PptImportAPI --> MySQL
    PptImportAPI -->|事务外受控写图| GraphClient -->|Internal Token| TriUpsert --> Nebula
```

---

## 3. 能力一：学习助手「会话级隔离沙箱工作区文件工具」

### 3.1 沙箱安全路径校验规范（10 条强制红线）
所有磁盘文件操作收敛在 `SessionWorkspaceFileService` 单一入口，严禁任何其他类或子智能体直接读写沙箱：
1. **身份来源锁定**：`userId` 强制取自当前 `AuthenticatedUser.userId()`，绝不从工具入参或请求 JSON 接收；
2. **`sessionId` 合法性**：必须匹配正则 `^[a-zA-Z0-9_-]{8,64}$`，不符合直接抛出 `400 BAD_REQUEST`；
3. **会话归属硬绑定（防跨用户探测/读取）**：
   - 使用 ACL-safe Redis（或有界内存降级）键 `slp:as:ws:owner:{sessionId}` 存储首位创建者 `userId`（`SET ... EX 86400 NX`）；
   - 若键已存在且值不等于当前 `userId`，无论沙箱目录是否有文件，统一抛出 `403 FORBIDDEN`（严格满足“学生 B 访问学生 A 的 `sessionId` 返回 `403`”）；
   - 磁盘物理路径再按 `{workspaceBaseDir}/{userId}/{sessionId}/` 分桶双层隔离；
4. **`filename` 白名单正则**：`^[\u4e00-\u9fa5a-zA-Z0-9._-]{1,80}\.(md|mmd|csv|txt)$`，禁止空字节 `\0`、路径分隔符 `/` `\`、`..`、以及任何以 `.` 开头的文件名（如 `.env`、`.htaccess`）；
5. **真实规范化路径校验**：
   - 计算 `Path sessionRoot = workspaceBaseDir.toAbsolutePath().normalize().resolve(String.valueOf(userId)).resolve(sessionId).normalize();`
   - 计算 `Path target = sessionRoot.resolve(filename).normalize();`
   - 校验 `!Files.isSymbolicLink(sessionRoot)`、`!Files.isSymbolicLink(target)`、`target.startsWith(sessionRoot)` 且 `sessionRoot.equals(target.getParent())`（仅允许单层扁平文件，禁止创建子目录）；
6. **扩展名白名单**：仅允许 `.md`、`.mmd`、`.csv`、`.txt`；明确拒绝 `.html`、`.htm`、`.svg`、`.js`、`.sh`、`.yml`、`.yaml`、`.json`、`.xml`；
7. **内容安全与敏感防泄密检查**：写入或修改前调用 `AgentStateSanitizer` 扫描，若检测到疑似 `RANKED` 后台证据约束系统提示词片段，立即脱敏拦截并记录脱敏审计日志；
8. **容量与数量硬上限**：
   - 单文件 UTF-8 编码大小 `<= 256 KB`（`262,144` 字节）；
   - 单会话文件总数 `<= 10` 个（允许覆写或 patch 已有文件，新建第 11 个文件时拒绝并提示工具先整理或合并已有文件）；
   - 单会话磁盘总配额 `<= 1 MB`（`1,048,576` 字节）；
9. **精确局部修订校验（`workspace_patch_file`）**：
   - 必须保证目标文件已存在，`targetSnippet` 非空且在当前文本中**精确出现 1 次**；出现 0 次或 `>= 2` 次均拒绝覆写，并返回明确结构化错误（列出前后文提示）引导智能体提供唯一锚点片段；
   - 修订前后通过轻量 Java 行级 Unified Diff 生成器产出 `diffPreview` 与 `+add / -del` 行统计，写入元数据键 `slp:as:ws:meta:{userId}:{sessionId}`（仅使用 `GET`/`SET EX`/`DEL`，每文件最多保留最近 5 条修订记录，不占用沙箱 10 文件目录配额）；
10. **生命周期与容器卷安全**：
    - `SessionWorkspaceCleanupScheduler` 每 30 分钟扫描过期（默认 `ttlSeconds=86400`）会话目录并安全清理，同时受原子文件锁保护避免误删正在读写的会话；
    - 生产 Docker 部署绑定专用受限目录 `/app/workspace-sandbox`（禁用项目源码或 `.env` 挂载）。

---

### 3.2 Agent 工具定义、权限分级与 SSE 事件
在 `TutorCoordinator` 的 `Toolkit` 上新增注册 `WorkspaceFileTools`（`LearnerContextAnalyst` 与 `GraphEvidenceCoach` **严禁注册写工具**）：

| 工具名 | 参数 | 权限分级 (`ThreeStateToolPermissionMiddleware`) | 说明 |
|---|---|---|---|
| `workspace_write_file` | `filename`, `content`, `summary` | 默认 `ALLOW`（可配 `agentscope.workspace.write-permission=ALLOW\|ASK`） | 创建或全量更新沙箱学习产物，产生版本序号与 Diff |
| `workspace_patch_file` | `filename`, `targetSnippet`, `replacementSnippet`, `reason` | 默认 `ALLOW`（可配 `ALLOW\|ASK`） | 局部段落精准修订并记录修订原因与 Unified Diff |
| `workspace_read_file` | `filename` | `ALLOW` | 读取当前会话文件全文，受 `ToolOutputBoundMiddleware` 最大输出字符裁剪 |
| `workspace_list_files` | 无 | `ALLOW` | 列出当前会话文件名、大小、修订次数与摘要 |

- **SSE 增量协议扩展**：在 `/api/ai/ask/stream` 新增事件 `workspace_file_updated`（不破坏原有 `agent_step` / `tool_call` / `tool_result` / `hitl_proposal` / `delta` / `done` / `error`）：
  ```json
  {
    "type": "workspace_file_updated",
    "sessionId": "tutor-session-xxx",
    "filename": "软件工程需求分析复习讲义.md",
    "action": "PATCHED",
    "revision": 2,
    "sizeBytes": 4280,
    "summary": "补充用例图与数据流图区分表格",
    "diffPreview": "@@ -18,3 +18,7 @@ ...",
    "addedLines": 4,
    "removedLines": 0,
    "updatedAt": "2026-12-15T16:40:00Z"
  }
  ```
- 若管理员配置 `agentscope.workspace.write-permission=ASK`，`workspace_write_file` / `workspace_patch_file` 自动复用到已有 `HitlProposalService`（扩展提案类型 `WORKSPACE_WRITE` / `WORKSPACE_PATCH`），由前端 `TutorHitlProposalCard` 审批后执行并发送 `workspace_file_updated`。

---

### 3.3 学生沙箱工作区 REST 接口与转存笔记闭环
全部挂在 `WorkspaceController`（路径前缀 `/api/ai/workspace`，`AiSecurityConfig` 配置 `.requestMatchers("/api/ai/workspace/**").hasRole("STUDENT")` 且类级 `@PreAuthorize("hasRole('STUDENT')")`）：

| 方法与路径 | 请求 / 响应 | 核心校验与闭环逻辑 |
|---|---|---|
| `GET /api/ai/workspace/{sessionId}/files` | 响应：`WorkspaceFileListResponse`（文件列表、元信息、最新内容与最近修订 Diff） | 校验 `sessionId` 归属（他人访问 403）、读取磁盘 + Redis `slp:as:ws:meta:*` 元数据 |
| `GET /api/ai/workspace/{sessionId}/files/{filename}/download` | 响应：`byte[]`（UTF-8） | `Content-Type: text/plain; charset=utf-8` + `Content-Disposition: attachment; filename*=UTF-8''...` + `X-Content-Type-Options: nosniff`，严防 XSS |
| `POST /api/ai/workspace/{sessionId}/files/{filename}/save-note` | 请求：`SaveWorkspaceNoteRequest(Long courseId, Long knowledgePointId, Long sectionId, String title, List<String> tags)` | 调用 `LearningWriteClient.createNote(...)` 透传当前学生 JWT + `X-Request-Id` 到 `learning-service` `POST /api/learning/notes`。遵循 `LearningNotesService.target()` 强约束：**`sectionId` 与 `knowledgePointId` 必须二选一非空**；前端抽屉在未关联上下文 KP 时提供轻量下拉选择启用课程与知识点后再保存。 |

---

### 3.4 前端 `/tutor` 集成设计（`TutorWorkspaceDrawer.vue`）
- **交互入口**：在 `TutorView.vue` 对话顶部工具条展示轻量胶囊按钮「学习产物（N）」（无文件时保持低调可点击，有新增/修订时显示数量徽章与状态微动效）；
- **单抽屉互斥纪律**：`TutorView.vue` 右侧仅保持唯一抽屉槽位，`inspectedCitation`（引文详情）与 `workspaceDrawerOpen`（学习产物工作区）互斥切换，不破坏既有双栏视口布局与数字人区；
- **组件功能（`TutorWorkspaceDrawer.vue`）**：
  - 左侧/顶部文件标签切换、文件大小/字节占比/修订版本指示；
  - 预览区：`.md` / `.mmd` 复用 `MarkdownContent.vue`（含原生 `MermaidDiagram` 交互缩放与导出），`.csv` 解析为响应式轻量表格（转义文本防注入），`.txt` 展示只读等宽代码块；
  - 修订 Diff 切换页签：直观高亮新增行/删除行及修订说明；
  - 操作区：「下载文件」与「转存为学习笔记」（内联展开知识点/章节选择器与标签输入，提交后提示笔记已沉淀至个人学习笔记）。

---

## 4. 能力二：管理端 PPT 智能建课与 `iter2` 图谱写入流水线

### 4.1 多阶段流水线架构与 `AgentSequentialPipeline` 状态机

```mermaid
stateDiagram-v2
    [*] --> PARSING_SLIDES: 管理员上传 .pptx (<=15MB)
    PARSING_SLIDES --> EXTRACTING_ITER2: Bridge 提取逐页标题/要点/备注
    PARSING_SLIDES --> FAILED: OOXML异常/超过页数上限/Zip炸弹拦截

    EXTRACTING_ITER2 --> COMPILING_COURSE: iter2 三轮抽取(OIE->Align->Refined) & 规划草案
    COMPILING_COURSE --> PENDING_REVIEW: 汇总草案存入 slp:as:ppt:job:{jobId}
    EXTRACTING_ITER2 --> FAILED: 模型/Bridge不可用或超时

    PENDING_REVIEW --> COMMITTING: 管理员审校确认 commit (SET NX EX 防重锁)
    PENDING_REVIEW --> CANCELLED: 管理员作废/放弃草案
    PENDING_REVIEW --> EXPIRED: 超过 24h TTL 自动过期

    COMMITTING --> COMPLETED: MySQL V24 事务建课 + Nebula Space 3 受控入库成功
    COMMITTING --> PARTIAL_SUCCESS_GRAPH_PENDING: MySQL 建课成功, Nebula离线 -> 导出待补录三元组包
    COMMITTING --> PENDING_REVIEW: 建课参数校验失败(可修正后重试)
```

### 4.2 Step 1：`python-knowledge-bridge` 逐页 PPTX 结构化解析
1. **解析能力扩展（`python-knowledge-bridge/file_parser.py`）**：
   - 新增 `parse_pptx_slides(raw_bytes: bytes, filename: str)`，继承既有魔数验证（`PK\x03\x04`）、Zip 炸弹解压比/总字节限制、路径遍历清理规则，新增：
     - 最大幻灯片页数上限 `MAX_PPTX_SLIDES = 120`；
     - 单页最大字符上限 `MAX_SLIDE_CHARS = 4000`；
     - 结构化按页返回 `PptSlidePayload(slideIndex, title, bullets, speakerNotes, rawText, charCount)`，剔除装饰性页眉页脚与无意义空白页。
2. **内部服务安全端点（`python-knowledge-bridge/app.py`）**：
   - **安全关键发现**：当前 `learning-gateway` 的 `TtsJwtAuthGlobalFilter` 对 `/api/files/**` 仅校验登录态（学生和管理员均持有合法 JWT）。因此，**绝不能**把管理端 PPT 建课解析与图谱写入端点暴露在 `/api/files/**` 或公开路径下；
   - 新增内部端点 `POST /internal/files/parse-pptx-slides`，**严格校验请求头 `X-Internal-Token`**（由 `ai-service` 与 `python-bridge` 通过环境变量 `PYTHON_BRIDGE_INTERNAL_TOKEN` 共享，未配置或令牌错误直接返回 `403`），Gateway 中不转发 `/internal/**` 路径；
   - 同步在 `ai-service` `application.yml` 显式配置：
     ```yaml
     spring:
       servlet:
         multipart:
           max-file-size: 15MB
           max-request-size: 20MB
     ```

### 4.3 Step 2：AgentScope `iter2` 抽取与课程编排 Schema
为规避大 PPT 长文档单次 LLM 调用输出截断和同源幻觉，流水线由 `PptPipelineOrchestrator` 通过 `AgentSequentialPipeline` + `AgentFanoutExecutor` 分批调度：

1. **阶段 A（课件分段与大纲定位）**：按幻灯片页数窗口（默认每 `6~8` 页一个语义片段，相邻保留 1 页标题重叠避免跨页关系断裂）切片。
2. **阶段 B（并行 `AgentFanoutExecutor` 双智能体编排）**：
   - **分支 1：`Iter2TripleExtractionAgent`（复刻 `edc` 的 `iter2` 三步法，零改动 `edc` 源码）**：
     - *Pass 1 — OIE 初始抽取*：从每片段文本提取开放域三元组 `(head, relation, tail, confidence, sourceSlide, evidenceSnippet)`；
     - *Pass 2 — 真实图谱实体与关系 Schema 对齐*：通过只读工具拉取目标课程图空间（`space_id=3`）既有高频实体与标准教材关系词表（如 `包含`、`前置`、`依赖于`、`用于`、`实现`、`属于`、`对比`、`优化`、`对应`），将同义实体/偏斜关系归一对齐（例如统一大小写、清除修饰冠词、合并别名）；
     - *Pass 3 — Iter-2 精细重抽（Refined OIE）与确定性后处理守卫*：携带规范化实体清单回代该片段补充遗漏关系，随后执行确定性清洗守卫：
       - 自环剔除（`normalize(head).equals(normalize(tail))`）；
       - 跨页 `sourceSlide` 范围校验（`1 <= sourceSlide <= totalSlides`）；
       - 同源/完全重复三元组折叠合并，并对比现有空间 3 图谱，精准标记 `status = "NEW" | "EXISTS_IN_GRAPH"`；
       - 默认启用/停用建议（低置信度 `< 0.55` 自动标为默认不勾选待人工核验）。
   - **分支 2：`CourseSyllabusPlannerAgent`（课程与草案题目编排）**：
     - 产出严格对齐 MySQL V24 表约束的草案 Schema：
       - `courseDraft`: `courseTitle`, `courseCode`, `description`, `targetSpaceId=3`, `mode="CREATE_NEW" | "ATTACH_EXISTING"`, `existingCourseId?`
       - `chapters[]`: `chapterTitle`, `sortOrder`, `knowledgePoints[]`
       - `knowledgePoints[]`: `tempKey`, `title`, `summary`, `graphEntity`, `prerequisitesTempKeys[]`, `objectives[]`, `contentBlocks[]`（用于写入 `course_study_section` 的 `objectives_json`、`content_json`、`resources_json`）
       - `questionDrafts[]`: `knowledgePointTempKey`, `questionType`（`SINGLE`|`MULTIPLE`|`TRUE_FALSE`）, `stem`, `options[]`（A-D 格式，严格匹配 `QuestionPayloadValidator`）, `answer[]`, `explanation`, `difficulty`（`1..5`）
3. **检查点与任务存储（ACL 安全 Redis）**：
   - `PptPipelineJobStore` 使用键 `slp:as:ppt:job:{jobId}` 与索引清单键 `slp:as:ppt:jobs:{adminUserId}`（纯 JSON 单键 `GET`/`SET EX`/`DEL`，TTL 24h，无 Redis 时自动降级有界内存；索引键仅维护最近 `20` 条任务 ID 摘要），**严禁写入 `.pptx` 二进制或任何系统提示词**。

### 4.4 Step 3 & Step 4：审校闸门与事务建课 + NebulaGraph 受控入库契约

#### 管理员 `ai-service` PPT 流水线 API（全部 `@PreAuthorize("hasRole('ADMIN')")` + URL 级 `/api/ai/admin/**`）
| 方法与路径 | 说明 |
|---|---|
| `POST /api/ai/admin/ppt-pipeline/jobs` | `multipart/form-data` 上传 `.pptx` 及可选参数（`courseTitleHint`, `courseId?`, `subjectTag`, `targetSpaceId`），校验后缀/MIME/大小与 `targetSpaceId == 3` 白名单，立即返回 `202` + `jobId` |
| `GET /api/ai/admin/ppt-pipeline/jobs` | 列出当前管理员近期 PPT 建课流水线任务状态摘要（最近 20 条） |
| `GET /api/ai/admin/ppt-pipeline/jobs/{jobId}` | 查询阶段进度（`0..100%`、当前阶段名、已解析页数）及 `PENDING_REVIEW` 全量可视化审校草案 DTO |
| `GET /api/ai/admin/ppt-pipeline/jobs/{jobId}/stream` | 增量 SSE 推流流水线阶段进度事件（兼容 210s 网关超时内分段心跳） |
| `POST /api/ai/admin/ppt-pipeline/jobs/{jobId}/commit` | 接收管理员**审校修改并勾选**后的最终草案（`approvedTriples`, `courseDraft`, `chapters`, `questionDrafts`）+ `Idempotency-Key`；抢占 `SET NX EX` 执行锁防止重复落库；依次触发 `learning-service` 事务建课与图谱增量入库 |
| `DELETE /api/ai/admin/ppt-pipeline/jobs/{jobId}` | 作废尚未提交的审校草案并清理状态键 |
| `GET /api/ai/admin/ppt-pipeline/jobs/{jobId}/pending-triples/export` | 当图谱离线降级为 `PARTIAL_SUCCESS_GRAPH_PENDING` 时，导出本次审核通过但待补录的标准三元组 CSV/JSON 包 |

#### `learning-service` 内部聚合落库契约（`POST /api/admin/ppt-pipeline/import-course`）
- **权限**：`@PreAuthorize("hasRole('ADMIN')")` + `SecurityConfig` URL 级 `/api/admin/**` 拦截 + 强制仅允许指定 `targetSpaceId == 3`。
- **Step 4a：MySQL V24 事务建课（复用既有 V4/V11/V12 表，0 新增迁移）**：
  1. 在 `@Transactional`（或 `TransactionTemplate` 仅包裹 DB 写入阶段，**绝不包含外部 HTTP / Nebula IO**）内完成：
     - `course` 插入新课程（或校验已存在 `courseId` 合法性）+ 插入默认 `teaching_dashboard_config`（确保新建课程立即在教学看板可选）；
     - `course_chapter` 批量按序创建；
     - `knowledge_point` 批量创建（严格维护 `course_id` + `graph_entity` 唯一键 `uk_knowledge_course_graph_entity`，映射 `tempKey -> 真实 id` 并序列化真实先修 `prerequisites_json`）；
     - `course_study_section` 为核心知识点创建对应精读小节（维护 `uk_study_section_point`，填充 `objectives_json`、`content_json`、`resources_json`）；
     - 若存在审校通过的 `questionDrafts`：创建状态为 **`DRAFT`** 的 `question_bank_version`（**严禁直接设为 `PUBLISHED`，绝不跳过管理员题库发布审核**）+ 经过 `QuestionPayloadValidator` 全校验的 `quiz_question`（默认 `enabled = false`）；
  2. 注册 `TransactionSynchronization.afterCommit()` 回调 `AdminService.evictCatalogCaches(courseId)`，原子清理 `RedisKeys.courseCatalog()` 并递增 `catalogVersion`、`teachingDashboardVersion` 与 `teachingDashboardVersion(courseId)`。
- **Step 4b：NebulaGraph `space_id=3` 受控增量入库（事务外执行 + 离线诚实降级）**：
  1. `learning-service` 在 MySQL 事务提交后，调用 `PythonGraphClient.upsertTriples(spaceId, subjectName, triples)` 请求 `python-knowledge-bridge` `POST /internal/knowledge/triples/upsert`（带 `X-Internal-Token` 与 `X-Trace-Id`）；
  2. `python-knowledge-bridge` 核心安全机制：
     - **图空间写入白名单**：`config.py` 定义 `WRITABLE_GRAPH_SPACES = {3}`；传入 `1`、`2` 或任意未知 ID 直接拒绝返回 `403 SPACE_READ_ONLY`；
     - **只读磁盘防踩踏**：生产 `deploy/compose.server.yml` 挂载 `/opt/bridge-data/nebula` 为 `read_only: true`，因此增量入库只通过 NebulaGraph TCP `:9669` 执行 `INSERT VERTEX IF NOT EXISTS` 与 `INSERT EDGE`，不强行写只读挂载目录文件；
     - **VID 生成与 `@rank` 防覆盖保护**：沿用 `import_edc_space.py` 规范化 16 进制 MD5 VID 算法；入库前先批量查询目标 `(h_vid, t_vid)` 在 `space_id=3` 已有边与最大 `@rank`：
       - 同 `(h_vid, relation, t_vid)` 已存在 → 跳过并累计 `skippedDuplicates`；
       - 同 `(h_vid, t_vid)` 已有其他关系边 → 新边 `@rank = max_rank + 1`，彻底防止同实体对多关系覆写丢失；
       - `ENTITY` 顶点采用 `INSERT VERTEX IF NOT EXISTS`（带 `name` 与 `subject` 属性，如已存在则保留原主体属性不覆盖已有学科标签）；
     - **双端即时缓存清理**：入库提交完成后，立即删除/刷新 `EntityResolver._catalog_cache[space_id]` 与 `KnowledgeService._triple_cache[space_id]`，返回受影响实体列表供 Java 端删除对应 `RedisKeys.graphEntity(spaceId, entity)` 缓存；
  3. **图谱离线优雅降级**：若 `PythonGraphClient` 抛出 `KnowledgeUnavailableException`（NebulaGraph 断连/Bridge 503/超时），Step 4a 创建的 MySQL 课程、章节、知识点与草案题库**完整保留不回滚**，接口返回 `200 OK` 且 `graphSyncStatus = "DEGRADED_EXPORT_PENDING"` + 待补录三元组清单，前端明显标示黄色降级提示并提供一键导出待补录三元组包。

---

## 5. 能力三：复杂学习请求的并行子智能体编排优化

### 5.1 可解释触发器（`ComplexLearningQueryClassifier`）
延续平台学术合规准则，采用**可解释、确定性规则分类器**（不使用任何黑盒权重或宣称“深度学习理解”），同时具备配置开关 `agentscope.fanout.enabled=true`（默认开启，可一键回退既有协调者串行模式）：
- **维度 A（个人学情诊断信号）**：包含 `薄弱`、`掌握度`、`保持度`、`遗忘`、`错题`、`错因`、`学习计划`、`复习`、`先修`、`诊断`、`我的进度`、`怎么补救` 等；
- **维度 B（课程图谱结构与概念证据信号）**：包含 `知识图谱`、`三元组`、`关系`、`前置`、`路径`、`依赖`、`对比`、`联系`、`体系`、`推导`、`有哪些概念` 等；
- **判定逻辑**：
  1. 当非附件纯简单问答、且同时命中 **维度 A（>=1）** 与 **维度 B（>=1）** 时，判定为 `PARALLEL_FANOUT`；
  2. 苏格拉底启发模式（`socraticMode=true`）若为会话首轮复合困惑同样允许一次 `PARALLEL_FANOUT` 并行摸底学情与图谱后再发起苏格拉底首问；后续追问按默认协调者控制保持轻量节奏。

### 5.2 `AgentFanoutExecutor` 执行链路与容错机制

```mermaid
sequenceDiagram
    actor S as 学生 (/tutor)
    participant Orch as TutorAgentOrchestrator
    participant Cls as ComplexLearningQueryClassifier
    participant Fan as AgentFanoutExecutor (Mono.zip)
    participant L as LearnerContextAnalyst<br/>(Toolkit parallel=true)
    participant G as GraphEvidenceCoach<br/>(Toolkit parallel=true)
    participant Coord as TutorCoordinator

    S->>Orch: 复合学习提问 (JWT + sessionId)
    Orch->>Cls: classify(question, hasAttachment)
    Cls-->>Orch: PARALLEL_FANOUT (命中维度 A + B)
    Orch-->>S: SSE agent_step (mode=PARALLEL_FANOUT, 开始并行查证)
    par 并行分支 1 & 分支 2 (共享 TraceId & StudentContext)
        Fan->>L: 分析个人学情/薄弱点/错题/计划
        L-->>Fan: LearnerSnapshot (脱敏摘要)
    and
        Fan->>G: 检索课程图谱三元组与路径证据
        G-->>Fan: EvidenceTriples (真实白名单校验)
    end
    Note over Fan: 若 GraphEvidenceCoach 抛 503 -> 立即诚实透出 503
    Fan-->>Orch: 合并双路结果 + 墙钟耗时统计
    Orch->>Coord: 基于双路结果流式合成回答 / 按需调用沙箱工作区工具
    Coord-->>S: SSE delta + workspace_file_updated? + done
```

- **工具并行加速**：`LearnerContextAnalyst` 与 `GraphEvidenceCoach` 各自绑定的 `Toolkit` 均通过 `ToolkitConfig.builder().parallel(true).executorService(boundedFanoutPool).build()` 创建，使得单分支内部多个只读 Tool（如同时查 V17 掌握度、错题汇总与今日计划）同样并行执行；
- **线程上下文与 `TraceId` 透传**：Reactor `Mono.zip` 显式捕获并在每个异步任务内恢复 `TraceContextHolder` / SLF4J `MDC` 与 `StudentRequestContext`（保证下游 `LearningContextClient` 携带正确 JWT 与 `X-Trace-Id`）；
- **分支异常隔离与 V19 零破坏**：
  - 若 `GraphEvidenceCoach` 遇到 NebulaGraph/Bridge 离线（`503`），直接透传 `KnowledgeUnavailableException`，**绝不降级成无图谱瞎编或误触发 V19 自动转交**；
  - 若 `GraphEvidenceCoach` 正常在线返回 `0` 条三元组，完整保留 `triples: []` 供既有 `V19` 自动转交教师逻辑正常触发；
  - 若 `LearnerContextAnalyst` 非致命超时（默认分支超时 `15000ms`），记录 `DEGRADED_PARTIAL` 轨迹降级为纯图谱回答并诚实说明“学情画像读取超时，先依据课程图谱分析”。
- **观测埋点与轨迹**：
  - `AgentStepEvent` 增量追加可选字段：`executionMode`, `parallelGroupId`, `wallClockMs`；
  - `TutorAgentTracePanel.vue` 自动把同属一个 `parallelGroupId` 的卡片分组高亮展示「并行查证（节省耗时）」角标；
  - `AgentObservabilityStore` 增加 `parallelFanoutInvocations` 与 `avgFanoutWallClockMs` 脱敏统计指标。

---

## 6. 前后端完整文件变更矩阵

### 6.1 后端新增与变更清单
| 服务 | 新增/修改文件 | 职责说明 |
|---|---|---|
| `ai-service` | `agent/workspace/WorkspaceProperties.java` / `SessionWorkspaceFileService.java` / `WorkspaceDiffGenerator.java` / `WorkspaceFileTools.java` / `WorkspaceController.java` / `SessionWorkspaceCleanupScheduler.java` | 会话隔离沙箱盘控制、10 条安全边界校验、Unified Diff、工具封装、REST 接口与定时清理 |
| `ai-service` | `agent/fanout/ComplexLearningQueryClassifier.java` / `agent/fanout/AgentFanoutExecutor.java` | 可解释复合提问分类器与 `Mono.zip` 并行分支执行器 |
| `ai-service` | `agent/pipeline/AgentSequentialPipeline.java` / `PptPipelineProperties.java` / `PptPipelineModels.java` / `PptPipelineJobStore.java` / `Iter2TripleExtractionService.java` / `CourseSyllabusPlannerService.java` / `PptPipelineOrchestrator.java` / `PptPipelineController.java` | AgentScope PPT 多阶段编排、ACL Redis 任务态存储、管理员审校/提交/导出接口 |
| `ai-service` | 更新 `AgentScopeProperties.java`, `TutorAgentOrchestrator.java`, `ThreeStateToolPermissionMiddleware.java`, `AgentObservabilityStore.java`, `LearningWriteClient.java`, `AiSecurityConfig.java`, `application.yml`, `AnswerStreamSession.java` | 串联沙箱工具、Fanout 执行、SSE 增量事件、15MB 上传、ACL 路由鉴权与观测指标 |
| `learning-service` | 新增 `admin/AdminPptImportController.java`, `admin/AdminPptImportService.java`, `admin/AdminPptImportPayloads.java`；更新 `knowledge/PythonGraphClient.java`, `SecurityConfig.java` | `@Transactional` V24 建课/章节/KP/小节/`DRAFT` 题库落库、`afterCommit` 缓存失效与事务外图谱受控入库 |
| `python-knowledge-bridge` | 更新 `file_parser.py`, `app.py`, `service.py`, `config.py`, `models.py`, `nebula_retriever.py` | `parse_pptx_slides`、`/internal/files/parse-pptx-slides`、`/internal/knowledge/triples/upsert`、`writable_space_ids={3}`、`@rank` 防覆盖与内部令牌认证 |
| `learning-gateway` & `deploy` | 核验 `learning-gateway/src/main/resources/application.yml` & `GatewayRouteConfigurationTest.java`；更新 `compose.server.yml`, `compose.intranet.yml`, `.env.*.example` | 验证 `/api/ai/workspace/**` 与 `/api/ai/admin/ppt-pipeline/**` 路由；对齐内部 token、沙箱目录限制与 `WRITABLE_GRAPH_SPACES=3` |

### 6.2 前端新增与变更清单
| 文件 | 职责与门禁注意项 |
|---|---|
| `frontend/src/api/types.ts`, `api/tutor.ts`, `api/admin.ts` | 新增沙箱工作区、SSE `workspace_file_updated`、`executionMode` 并行字段与 PPT 建课审校台全部 TS 类型与 API 方法 |
| `frontend/src/components/TutorWorkspaceDrawer.vue` | `/tutor` 沙箱学习产物抽屉：Markdown/Mermaid/CSV/TXT 渲染、修订 Diff 对比、UTF-8 下载、一键转存个人笔记 |
| `frontend/src/views/TutorView.vue`, `components/TutorAgentTracePanel.vue`, `domain/tutorChat.ts` | 集成右侧唯一互斥抽屉槽位、工作区徽章、SSE 增量更新处理、切换账号/登出清空状态、并行轨迹分组展示 |
| `frontend/src/views/AdminPptPipelineView.vue` | 管理员「PPT 智能建课流水线」可视化审校台：.pptx 上传进度条、章节/知识点/草案题编辑、三元组勾选编辑与影响预检、提交落库与降级导出 |
| `frontend/src/views/AdminContentCenterView.vue`, `domain/navigation.ts`, `domain/routePrefetch.ts` | 在「课程与内容中心」新增第 7 个 Tab `'ppt-pipeline'`（**维持管理员 3 大顶层工作台结构不变**），同步更新 `AppRoleNavigation.test.ts` 与 `AdminCentersView.test.ts` 导航数量断言 |

---

## 7. 分 3 个里程碑施工计划与硬门禁标准

> [!IMPORTANT]
> 本设计文档经审阅批准后，将基于干净 `master`（`c885982`）切出独立特性分支（如 `feat/agentscope-ppt-workspace`），严格按 M1 → M2 → M3 依次实施与语义化本地提交，暂不推送远程，每完成一个里程碑运行对应全套测试门禁。

### 里程碑 M1：学生沙箱工作区工具 + 复杂请求并行 Fanout + `/tutor` 前端闭环
1. **后端 (`ai-service`)**：落地 `SessionWorkspaceFileService`（10 条安全规则 + Diff）、`WorkspaceFileTools`、`WorkspaceController`、`LearningWriteClient.createNote` 扩展；落地 `ComplexLearningQueryClassifier` 与 `AgentFanoutExecutor`，打通 SSE `workspace_file_updated` 与并行轨迹埋点。
2. **前端 (`frontend`)**：落地 `TutorWorkspaceDrawer.vue`、改造 `TutorView.vue` 与 `TutorAgentTracePanel.vue`，补齐转存笔记知识点选择器与账号隔离清理。
3. **M1 单测与门禁**：
   - 新增目录穿越/symlink/扩展名黑名单/256KB/10 文件/跨用户 403/补丁锚点碰撞/转存笔记/并行分类器/并发 Fanout/`503` 透传单测；
   - 新增 Vitest 沙箱抽屉预览、Diff 切换、并行轨迹分组单测；
   - 保持 `0 !important`、`0 missing classes`、`0 chunk warning`。

### 里程碑 M2：PPT 逐页解析 + `iter2` 多阶段抽取流水线 + `learning-service` 事务建课 + 图谱受控入库
1. **`python-knowledge-bridge`**：实现 `parse_pptx_slides`、`/internal/files/parse-pptx-slides`、`/internal/knowledge/triples/upsert`、`writable_space_ids={3}` 硬锁、`@rank` 防覆盖与双端缓存清除。
2. **`ai-service`**：实现 `AgentSequentialPipeline`、`PptPipelineOrchestrator`（`iter2` 三步抽取 + 大纲/题库规划并发 Fanout）、`PptPipelineJobStore`、`PptPipelineController` 与 15MB 上传放行。
3. **`learning-service`**：实现 `AdminPptImportController` & `AdminPptImportService`（事务写 V24 表、`DRAFT` 题库版本、`afterCommit` 清缓存 + 事务外图谱增量入库与降级导出）。
4. **M2 单测与门禁**：
   - Python `unittest` 覆盖 PPTX 结构化解析、页数/Zip 炸弹上限、`space_id=1/2` 写入拒绝 `403`、`@rank` 增量防覆盖与 `X-Internal-Token` 鉴权（**`> 34` passed**）；
   - Java 单测覆盖 `iter2` 去重自环守卫、管理员/学生/匿名 `202/403/401`、防重 `commit`、H2 MySQL 模式事务落库与图谱离线 `DEGRADED_EXPORT_PENDING` 降级。

### 里程碑 M3：管理端 PPT 可视化审校台 + 部署对齐 + 双视口 UI 冒烟与全仓文档封口
1. **前端 (`frontend`)**：实现 `AdminPptPipelineView.vue` 并集成至 `AdminContentCenterView.vue` 第 7 标签页，更新 `navigation.ts` / `routePrefetch.ts` 与既有导航测试；支持浅色/暗黑双主题与 `1440×900` / `1280×800` 无横向溢出。
2. **部署与合规**：更新 `deploy/compose.server.yml`、`deploy/compose.intranet.yml` 与 `.env.*.example`（验证 `docker compose config --quiet`）；同步全仓文档（`README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/development/continuation-ledger.md`）。
3. **最终全量硬门禁**（基线只涨不跌）：
   - 后端四模块 Maven 测试：**`>= 496` passed**（0 failures / 0 errors，JDK 21，分别列出 4 模块精确计数）；
   - Python Bridge 单测：**`>= 34` passed**；
   - 前端全量 Vitest：**`>= 124` 文件 / `>= 524` passed**（含 `compliance-guard.test.ts` 与 `design-system-contract.test.ts`）；
   - 样式与构建：`node scripts/scan-vue-classes.mjs --check` **0 missing classes**、**0 `!important`**、`npm run build` **0 error / 0 chunk warning**；
   - Playwright 双视口 UI 冒烟：`node scripts/authenticated-ui-smoke.mjs` **`>= 224` passed**（新增工作区抽屉与 PPT 流水线审校台双视口场景，0 横向溢出，抽检截图后删除 `frontend/.ui-visual-review`）；
   - 仓库卫生：维持 Flyway **24 个脚本（V24）**、`git diff --check` 退出码 0。
