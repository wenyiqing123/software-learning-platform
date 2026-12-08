# V22 深度逻辑闭环体检与第三轮开源优化方案（模式 A 待审批版）

> **审计基准**：`master` 分支 Commit `11a7391`（数据库架构 **Flyway V22**，已含 `python-knowledge-bridge` NebulaGraph 会话过期自动重连修复）  
> **审计日期**：2026-12-08  
> **执行模式**：**模式 A（深度源码体检 + GitHub 开源调研 + 方案审批制）**——本阶段仅产出诊断与迭代方案，**未修改任何业务源码，未切出新分支，未执行提交或推送**。

---

## 零、前置盘点：V22 基线核验与一票否决红线

### 0.1 已通读基线与实测通过基线

发起源码审计与开源检索前，已完整盘点 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/development/continuation-ledger.md`、`docs/development/oss-benchmark-optimization-plan.md` 与 `docs/development/oss-benchmark-round2-plan.md`，确认截至 `11a7391` / V22 的自动化验证基线如下（[test-report.md](../test-report.md) 实测记录）：

- **Java 后端四模块**：**389/389 passed**（`learning-common` **2**、`learning-gateway` **10**、`learning-service` **243**、`ai-service` **134**，Temurin JDK `21.0.13+9`）；
- **Python 知识与语音桥接服务**：**21/21 passed**（`test_file_parser.py` 7 + `test_hybrid_retrieval.py` 2 + `test_tts_service.py` 7 + `11a7391` 新增 `test_nebula_retriever.py` 5）；
- **前端工程与静态门禁**：Vitest **115 文件 / 461 项 passed**；AST 模板类名扫描 **88 文件 / 3,829 处用法 / 0 missing classes**；全仓 **0 `!important`**；Vite 生产构建 6,011 模块（**0 error / 0 chunk warning**）；Playwright 双视口与 V22 7 大闭环（11 子链）全通过。

### 0.2 已落地能力排除清单（严禁重复提议）

- **基础与安全**：双角色权限隔离、修改密码级联撤销、单机 `TokenRevocationService`、`LoginRateLimiter`、`GatewayRateLimitGlobalFilter`、全链路 `TraceIdFilter`、`TtsJwtAuthGlobalFilter`、`RedisCacheClient`、RabbitMQ Outbox + DLQ、暗黑模式、`Ctrl/Cmd+K`、`?` 快捷键浮层、骨架屏、番茄钟、学生使用文档 `/guide`。
- **图谱与助教**：2D G6 + 3D Three.js 图谱、1–2 跳探索、最短桥接路径、双概念对比矩阵、三元组关系自测（`GraphTripleQuizPanel`）、静默锁定 `RANKED` 的助教工作台、附件提问（`AttachmentPromptSupport`）、句子级 `[k]` 内联引用气泡、Mermaid 交互图表、1–3 级分步提示、费曼自检持久化、V19 AI 0-三元组转交教师 + `ResolvedQuestionMatcher` + SSE 回复推送、2D 轻量化数字人语音讲题。
- **诊断、练习与记忆**：V17 双值时间衰减（14 天半衰期）与历史峰值解锁、V18 主动回忆概念闪卡、V20 认知诊断闭环（`CognitiveStateCalculator` / `LearnerProfileClassifier` / `KnowledgePathPlanner` / `LearningGuidanceService`）、V21–V22 错题 AI+三元组归因与变式验证消错闭环（`WrongQuestionClosedLoopService` / `WrongQuestionAnalyzeService`）、间隔复习、每日计划、热力图/雷达图、学情报告导出。
- **管理端与科研**：教学总览与 V22 `commonMistakes`、用户治理与 4 维白名单画像、版本题库、微课审核、覆盖度体检、教师答疑工作台、固定 8 案例批量实验、任务分组顺序派发与 6 步认知负荷评估向导。

### 0.3 不可逾越的一票否决红线

1. **外部只读边界**：绝不修改外部 `Mecha-QA`、`agent-chat-studio`、评分模型权重、图数据及 NebulaGraph 图空间。
2. **`RANKED` 提示词零泄露**：`RANKED` 后台固定系统提示词正文严禁进入前端、API 响应或导出文件；日常 `/tutor` 严禁恢复 `DIRECT` / `TRIPLES` / `RANKED` 三档切换器。
3. **双向权限严格隔离**：严格保持 `STUDENT` 与 `ADMIN` 双向互斥（未登录 401、越权 403，管理员不进学生统计）。
4. **可解释确定性学术边界**：推荐、诊断、衰减与复习规则严格保持确定性可解释公式，**绝不**引入或宣称 BKT/DKT/FSRS 机器学习知识追踪或先验认知负荷降低结论，**绝不**伪造离线图谱节点/三元组。
5. **双数据库方言兼容**：所有新增/修改 SQL 必须同时兼容 H2（MySQL 模式）与真实 MySQL 8 `ONLY_FULL_GROUP_BY`（新增 Flyway 迁移必须附带 H2 增量迁移单测）。
6. **前端视觉与构建红线**：严守 `0 !important`、`0 missing classes`、`0 chunk warning`，浅/暗双主题禁止紫蓝渐变与白卡套白卡。

---

## 一、P0 必修复缺陷清单（12 项 · 已逐行源码核验）

> 以下 12 项缺陷均为直接影响系统安全、事务/连接池稳定性、防作弊泄密与核心闭环正确性的确凿问题，强烈建议在推进任何 P3 新功能前优先全部清零。

### `P0-1` 跨微服务 Token 撤销与账户禁用闭环断裂，且 Redis 异常/超容全清退化为 Fail-Open
- **所属维度**：维度 2（跨微服务鉴权与 Token 撤销闭环）
- **代码证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/security/TokenRevocationService.java:62-91, 108-146, 148-161`：`TokenRevocationService` 仅存在于 `learning-service`；`MAX_LOCAL_ENTRIES = 4096`，超限后在 L152、L158 执行 `localBlacklistUntilMs.clear()` 与 `localUserRevokedBefore.clear()` 全量清空。
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/cache/RedisCacheClient.java:95-109`：`getString()` 捕获所有 `RuntimeException` 仅记录 warn 并返回 `Optional.empty()`，无法区分“Key 不存在”与“Redis 异常”。
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/security/JwtAuthenticationFilter.java:33-35, 44-51`：不校验数据库 `sys_user.enabled`，且 `TokenRevocationService` 通过 `ObjectProvider` 可选注入。
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/security/AiJwtFilter.java:20-34`、`backend/ai-service/pom.xml:11-63`：无 Redis 依赖与配置，仅无状态验签与 `exp`。
  - `backend/learning-gateway/src/main/java/edu/wfust/learning/gateway/TtsJwtAuthGlobalFilter.java:51-82`、`backend/learning-gateway/pom.xml:11-47`：对 `/api/tts/**` 与 `/api/files/**` 仅无状态验签，未查询撤销黑名单。
  - `deploy/compose.server.yml:106-195`：`ai-service` 与 `learning-gateway` 均未配置 `REDIS_*` 环境变量及 Redis 网络接入。
- **复现路径与影响分析**：
  1. 用户登出（`/api/auth/logout`）、修改密码（`PATCH /api/auth/password`）或被管理员禁用（`enabled=false`）/降权（`ADMIN -> STUDENT`）/重置密码/踢下线后，原 Access Token 在剩余有效期（默认 20 分钟）内仍可 100% 畅通盗刷 `/api/ai/**`、`/api/tts/**` 与 `/api/files/**`。
  2. Redis 故障期间若实例重启或黑名单写入超 4096 条触发 `.clear()`，已被禁号账户与已吊销令牌在 `learning-service` 同样退化为 Fail-Open 放行。
- **最小修复方案**：
  - 将 `slp:auth:blacklist:*`、`slp:auth:revoked-before:*`、`sha256Hex` 与 `iatMs` 判定契约上移至 `learning-common`。
  - 在 `learning-gateway` 引入 `spring-boot-starter-data-redis-reactive`，新增全局 JWT 撤销拦截器覆盖所有认证路由（含 `/api/ai/**`、`/api/tts/**`、`/api/files/**`、`/api/**`）；`ai-service` 同步接入只读 Redis 撤销校验防止内网直连绕过。
  - 为 `sys_user` 增加 `token_valid_after` 列并随改密/禁号/改角色/踢下线同步更新；Redis 读异常时改走 **DB Fail-Closed 回退**校验 `enabled = true` 与签发时刻；移除 4096 条 `.clear()`，改为过期淘汰/有界 LRU；双环境 Compose 补齐只读 Redis 配置。

---

### `P0-2` V21–V22 错题闭环旁路答案泄密：`analyze` 与 `to-note` 未校验学生错题归属
- **所属维度**：维度 6（学术合规与答案防偷看）
- **代码证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/WrongQuestionClosedLoopService.java:229-273`：`analyze(userId, questionId, ...)` 仅调 `requireQuestion(questionId)`（未校验 `(userId, questionId)` 是否存在于 `wrong_question` 或有历史作答，也未校 `enabled=true`），L256 直接读取 `question.getAnswerJson()`、L264 读取 `question.getExplanation()` 传给 `aiClient.analyze(...)`。
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/WrongQuestionClosedLoopService.java:598-652`：`toNote(userId, questionId)` 同理未校错题归属，无 `analysis` 时 L636 直接把 `question.getExplanation()` 写入个人笔记并返回。
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/WrongQuestionAnalyzeService.java:211-216` & `AiWrongQuestionClient.java:166-171`：`RULE_FALLBACK` 直接返回 `"而正确答案为 [...]，核心依据：[标准解析]"`，LLM 分支同样在解析中暴露答案。
- **复现路径与影响分析**：学生调用 `GET /api/quiz/wrong-questions/{id}/similar-questions` 获得未作答的推荐变式题 ID 后，无需提交答案即可直接 `POST /api/quiz/wrong-questions/{similarId}/analyze` 或 `/to-note` 提前套取该变式题（乃至全题库任意启用/停用题目）的标准答案与解析，严重破坏防偷看红线。
- **最小修复方案**：
  - 在 `WrongQuestionClosedLoopService` 新增 `requireOwnedWrongQuestion(userId, questionId)`，强制校验 `wrong_question` 表存在该学生记录且题目与所属课程均 `enabled=true`（缺失返回 `404`/`403`），覆盖 `analyze`、`remediationContext`、`similarQuestions`、`toNote`、`toFlashcard` 及 `verifyAttempt` 入口。
  - 在 `ComplianceGuardTest` 中补充“未作答变式题调用 `/analyze` 与 `/to-note` 被拒绝且不泄露 `answerJson`/`explanation`”回归断言。

---

### `P0-3` V21 错题归因未对 LLM 返回的 `relatedTriples` 做真实三元组白名单校验，图谱离线时可编造虚假三元组入库
- **所属维度**：维度 6（学术合规与零幻觉防线）
- **代码证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/WrongQuestionAnalyzeService.java:24-36, 79-105, 128-133, 153-168`：图谱离线时 `resolveTriples` 捕获异常返回 `List.of()`，但 `SYSTEM_PROMPT` 仍指示输出 `relatedTriples`，且 `parseJsonResponse()` L153-168 直接采信 LLM 输出的任何 `(subject, predicate, object)`，完全未像 `FeynmanEvaluationService.filterGroundedMissingTriples`（L198-227）那样对照输入真实三元组做白名单过滤。
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/WrongQuestionClosedLoopService.java:319`：直接持久化进 `wrong_question_analysis.related_triples_json`，并在学生工作台呈现点击跳转及教师看板 `stuckTriple` 聚合展示。
- **复现路径与影响分析**：当 Python Bridge / NebulaGraph 离线或未命中三元组时，大模型仍会编造“合理但不真实”的图谱三元组并落库，违反离线诚实降级与零静态/零伪造节点红线。
- **最小修复方案**：在 `WrongQuestionAnalyzeService.parseJsonResponse`（及 `AiWrongQuestionClient` 响应校验）中按 `fallbackTriples` 构建规范化白名单：当真实 `triples` 为空时强制 `relatedTriples = List.of()` 并在 prompt 中明示严禁编造；非空时仅保留命中真实检索集合的三元组，LLM 只负责补充 `interpretation`。

---

### `P0-4` `MicroLessonService.generate` 在 `@Transactional` 内先后同步调用 Python 图谱与微课 LLM，单连接最长占用 206 秒
- **所属维度**：维度 1（长事务与连接池雪崩风险）
- **代码证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/microcourse/MicroLessonService.java:50-87`：L51 标注 `@Transactional`；L62 同步 `graph.retrieve(...)`（connect 3s + read 20s = 最长 23s）；L69 三元表达式重复查询 `drafts.commonErrors(point.getId())` 两遍；L76 同步 `ai.generate(...)`（connect 3s + read 180s = 最长 183s）；仅 L85 执行 1 次 `drafts.insert(row)`。
  - `backend/learning-service/src/main/resources/application.yml:11-13, 64-72`：HikariCP `maximum-pool-size: 8`、`connection-timeout: 10000`。
- **复现路径与影响分析**：仅需 8 个并发慢 AI 请求（微课生成或与认知诊断叠加），`learning-service` 的 8 个数据库连接即被全部霸占，10 秒后全站登录、答题、消费事件全面抛出 `HikariPool - Connection is not available`。
- **最小修复方案**：去掉 `generate` 方法上的 `@Transactional`；前置只读校验、`graph.retrieve` 与 `ai.generate` 全部置于无事务阶段，仅用 `TransactionTemplate` 包裹 L78-86 `drafts.insert(row)` 落库；同时用局部变量接收 `drafts.commonErrors(point.getId())` 消除重复查询。

---

### `P0-5` `CognitiveDiagnosisService.learningPathway` 与 `startNewCycle` 事务内调 LLM（63s）、先锁行后 IO 且 GET 必写库致全站看板缓存雪崩
- **所属维度**：维度 1（长事务） & 维度 3（一致性与缓存雪崩）
- **代码证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/diagnosis/CognitiveDiagnosisService.java:181-253`：L181 `learningPathway` 与 L247 `startNewCycle` 均带 `@Transactional`；L197/L203 同步调用 `guidanceClient.generate`（connect 3s + read 60s）；`startNewCycle` L250 先执行 `supersedeActiveCycles` 对 `(user_id, course_id, 'ACTIVE')` 加排他锁再阻塞 63s 调用 AI；L207-212 每次 GET 即使毫无学情变化仍强制 `UPDATE` 并全局 `bumpTeachingDashboardAfterCommit()`。
  - `backend/learning-service/src/main/resources/db/migration/V20__cognitive_diagnosis_closed_loop.sql:17-38`：`idx_cdc_user_course_status` 为普通索引而非唯一约束。
- **复现路径与影响分析**：① 学生高频调用 `GET /api/diagnosis/learning-pathway` 极易打满 8 连接池；② `startNewCycle` 持行锁最长 63s 超越 MySQL 默认 `innodb_lock_wait_timeout=50s`，并发触发 `WrongQuestionClosedLoopService.invalidateActiveCycleGuidance` 会锁等待超时；③ 任意学生刷新推荐页即打穿全平台教师看板缓存；④ 并发首访同用户同课程可写入两条并存的 `status='ACTIVE'` 记录。
- **最小修复方案**：移除 `@Transactional`，按“无事务聚合计算 → 无事务调用 `guidanceClient.generate` → `TransactionTemplate` 短事务幂等落库（更新前先清理旧残留 ACTIVE）”改造；仅在 `profileType` 或 `recommendedPathJson` 真正变更时写库；当步骤改变/费曼更新/错题变化时主动失效 `guidance_json` 防止图文割裂。

---

### `P0-6` 附件问答零 `SystemMessage`/定界符隔离（OWASP LLM01）且上传整包读入内存缺 Zip/Image Bomb 防护
- **所属维度**：维度 4（边界安全与反提示词注入）
- **代码证据**：
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/AttachmentPromptSupport.java:26-81, 112-133` & `AnswerExecutionCoordinator.java:51,58,78,103`：带附件问答向模型传入 `systemMessage = null`，将提示要求、文件名、正文/OCR 文本直接拼接进单条 `UserMessage`；客户端 `AnswerRequest` 可直接伪造传入 `extractedText`/`imageDataUrl` 并跳过零证据短路与 Grounded 校验；L120 仅校验 `mimeRaw.startsWith("image/")` 放行 `image/svg+xml`。
  - `python-knowledge-bridge/app.py:76-86`：L77 执行 `raw = await upload.read()` 全量读入内存后再判定 15MB 上限，配合 Nginx `client_max_body_size 80m` 在 `640m` 限制容器内极易 OOM。
  - `python-knowledge-bridge/file_parser.py:112,143,169,202,212,256,274,285-287,330`：OOXML（docx/pptx/xlsx）缺解压体积与条目数检测（Zip Bomb）；图像缺紧缩像素上限（默认 89M 像素）；PDF 渲染缺最大边长限制；CSV 先全量读入列表；放行含宏 `.xlsm`；Linux 下保留反斜杠路径段与控制字符/换行；原样返回伪造 MIME。
- **复现路径与影响分析**：在文档/OCR 中插入指令即可劫持助教输出；上传大文件或高压缩比 OOXML/高分辨率单色 PNG 可引发 `python-bridge` OOM Kill 拖垮全站图谱与 TTS。
- **最小修复方案**：独立出带反注入约束的 `SystemMessage` 与带随机 nonce 的 `<attachment>`/`<user_question>` 数据定界符；附件解析结果改由服务端 Redis 短期托管或 HMAC 验签引用；`app.py` 改 64KB 分块流式读取；`file_parser.py` 增加 Zip Bomb 预检（条目 `<=500`、累计解压 `<=60MB`）、`Image.MAX_IMAGE_PIXELS=25_000_000`、PDF 渲染边长 `<=2048px`、CSV 流式切片、文件头魔数校验、移除 `.xlsm` 与 `image/svg+xml` 并规范化文件名清洗。

---

### `P0-7` 网关限流信任可伪造 `X-Forwarded-For` 首值 + 超容全清，且 `ai-service` 高成本接口与 Bridge 无保护暴露
- **所属维度**：维度 2（跨服务安全边界与限流）
- **代码证据**：
  - `backend/learning-gateway/src/main/java/edu/wfust/learning/gateway/GatewayRateLimitGlobalFilter.java:112-120, 131-142, 144-158`：取 `X-Forwarded-For` 最左逗号前首值（客户端可直接伪造）；超过 4096 桶触发 `buckets.clear()`；`/api/auth/refresh` 未进入 `AUTH` 限流组。
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/AiMicroLessonController.java:12-34`（`/api/ai/micro-lesson` 无 `@PreAuthorize`）& `AiController.java:48-56`（`/api/ai/compare`、`/compare/qwen-matrix` 无角色或内部来源校验）。
  - `backend/learning-gateway/src/main/resources/application.yml:25-29`（`Path=/api/ai/**` 全量对外暴露）& `deploy/compose.server.yml:10-11,45-47`（`python-bridge` 零鉴权且接入外部网络 `agent-chat-stack-net`，`/health` 暴露内部路径与 Nebula 地址）。
- **复现路径与影响分析**：攻击者每次换伪造 `X-Forwarded-For` 头可 100% 绕过全站限流，发 4097 个头即可清空全站限流计数器；任何学生可直接经网关调 `/api/ai/micro-lesson`（2048 token）或 `/api/ai/compare*`（绕过实验分配规则刷 6–8 路并发模型）；外部同网络容器可直调 Bridge。
- **最小修复方案**：仅信任受控反代覆盖的 `X-Real-IP`（直连取 `remoteAddress`），移除 `.clear()`；收缩网关 `/api/ai/**` 路由为显式公开白名单（拦截 `/api/ai/micro-lesson`、`/api/ai/compare*`、`/api/ai/learning-guidance`、`/api/ai/wrong-question/analyze` 公网访问）；内部接口与 `python-bridge` 补齐 `X-Internal-Token` 鉴权并收敛 `/health` 输出；`AiMicroLessonController` 补 `@PreAuthorize("hasRole('ADMIN')")`。

---

### `P0-8` `UnresolvedQuestionNotificationBroker` 存在 `ConcurrentHashMap` TOCTOU 竞态、异常句柄未关闭且无连接数上限
- **所属维度**：维度 4（SSE 稳定性与并发资源安全）
- **代码证据**：`backend/learning-service/src/main/java/edu/wfust/learning/platform/tutor/UnresolvedQuestionNotificationBroker.java:21, 42-67, 73-86, 94-99`（L56 `computeIfAbsent(...).add(emitter)` 与 L95-98 `computeIfPresent` 移除空列表返 `null` 形成 TOCTOU 孤儿列表；L49-51 发送 `connected` 异常未调用 `completeWithError`；单学生与全局连接数无上限；L73-86 `publishTeacherReply` 在事务回调同步串行遍历发送）。
- **复现路径与影响分析**：连接交替关闭与重连时新 `emitter` 落入脱离 Map 的孤儿列表，120s 内静默丢失全部教师答疑实时通知；单账号多页签或恶意建连在 `320m` 容器极易耗尽异步容器资源，或拖慢教师回复提交响应。
- **最小修复方案**：`registerEmitter` 改为原子 `emittersByStudent.compute(...)`；限制单学生最多 3–5 条连接（超限主动淘汰最旧并 `complete()`）+ 全局连接上限；初始发送失败补 `emitter.completeWithError(disconnected)`；`publishTeacherReply` 提交至有界异步线程池发送。

---

### `P0-9` 图谱缓存键跨模块错位（100% Cache Miss）+ 教师看板共性错因拿最后 1 人冒充全班众数
- **所属维度**：维度 3（跨模块数据一致性）
- **代码证据**：
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/WrongQuestionClosedLoopService.java:242,254,356,361,756-779`（始终传 `kp.getName()` 如 `数据流图 DFD`）vs `KnowledgeController.java:46-47`（传 `kp.getGraphEntity()` 如 `数据流图DFD`）
  - `backend/learning-service/src/main/java/edu/wfust/learning/platform/mapper/TeachingDashboardMapper.java:63-66, 82-89`（`commonMistakes` 子查询 `ORDER BY a1.updated_at DESC, a1.id DESC LIMIT 1`）
- **复现路径与影响分析**：① 错题分析与相似题召回永远无法命中 `KnowledgeController` 图谱缓存，且因实体命名不一致降低图谱命中率、Miss 后也不回填缓存；② 若 50 名学生误选 B（概念混淆），最后 1 名学生误选 D（条件遗漏），教师看板即错误展示全班最高频误选为 D、共性错因为条件遗漏。
- **最小修复方案**：`WrongQuestionClosedLoopService` 优先使用 `kp.getGraphEntity()`（空回落 `kp.getName()`）并在命中非空三元组后回填缓存；`TeachingDashboardMapper.commonMistakes` 改按 `GROUP BY` 统计真实最高频误选选项与错因类型，再关联代表性解析（严格兼容 H2 与 MySQL 8 `ONLY_FULL_GROUP_BY`）。

---

### `P0-10` 教师答疑筛选刷新跨工单草稿串发 + 跨账号 SSE 通知串号与笔记草稿隐私泄漏
- **所属维度**：维度 5（前端安全与状态机一致性）
- **代码证据**：
  - `frontend/src/views/AdminUnresolvedQuestionsView.vue:138-142, 189-198, 313`：切换筛选/关键词搜索未检查 `isDirty`，若原 `selectedId` 不在新列表，代码切到 `items[0]`（学生 B）却因 L140 `if (!isDirty.value)` 跳过草稿同步，将学生 A 的回复草稿留在输入区并直接错发、SSE 推送给学生 B；提交期间队列切换/筛选未禁用。
  - `frontend/src/composables/useTeacherReplyNotifications.ts:162-201` & `frontend/src/App.vue:270, 287-295, 317-323` & `frontend/src/api/http.ts:9`：未暴露 `reset`，登出不清空 `unreadCount`/`lastReplyEvent`；同页签或跨标签从学生 A 切到学生 B 时因 `isStudent` 仍为 `true` 继续复用学生 A 的 SSE 流，导致学生 B 弹出学生 A 的教师回复通知；`session:changed` 无人监听；401/403 后仍每 4s 无限重试。
  - `frontend/src/components/LearningNotesPanel.vue:11, 138-155`：模块级单例 `draftCache = new Map<number, SectionDraft>()` 未按 `userId` 隔离且登出不清空，同机换号直接恢复并可覆盖提交上一学生的私密笔记草稿。
- **最小修复方案**：`AdminUnresolvedQuestionsView` 切换筛选/搜索前走 `askDiscardDraft()`，切工单强制隔离（按 `Map<questionId, string>` 存储或重置）并在 `submitting` 时禁用队列切换；`useTeacherReplyNotifications` 暴露 `reset` 并在 `App.vue` 登出、进 `/login`、`session:changed` 及当前 `user.id` 变化时全量清理重连（401 刷新失败/403 停连）；`LearningNotesPanel` 键改 `${userId}:${sectionId}` 且登出清空缓存。

---

### `P0-11` `WrongQuestionWorkbenchModal.vue` 三处关键提交缺失 `catch` 且异步响应无切题序号校验
- **所属维度**：维度 5（核心闭环前端状态机）
- **代码证据**：`frontend/src/components/WrongQuestionWorkbenchModal.vue:168, 327-438, 485-516`（`submitSimilar` / `seedFlashcard` / `seedNote` 仅有 `try ... finally` 无 `catch`，409/400/断网直接 Unhandled Rejection 且 UI 无报错提示；6 个异步方法全部缺失 `sessionSeq` / 目标 `questionId` 校验与打开态校验；多道变式题仅按 `submittingId === item.id` 禁用，允许并发提交互覆结果）。
- **复现路径与影响分析**：快切错题 A → 关闭 → 打开错题 B 时，错题 A 长达数十秒的 AI 归因响应返回后会直接覆盖错题 B 的界面并错误 `emit('updated')` 改写列表上错题 B 的状态；失败静默让用户无所适从。
- **最小修复方案**：补全 3 处 `catch (cause)` 透传 `apiError` 提示；维护递增 `activeSessionSeq` 校验打开态与当前 `props.questionId`；`submitSimilar` 改为全局 `submittingId !== null` 互斥并在所有动作入口补防重入锁。

---

### `P0-12` 前端 TTS 与数字人状态机三大漏洞（`resume()`/Web Speech 无超时锁死、解码失败跳过降级、35s 超时绕过熔断）
- **所属维度**：维度 4 & 维度 5
- **代码证据**：
  - `frontend/src/composables/useAudioLipSync.ts:274-348`：L283 `await ctxPair.audioCtx.resume()` 无超时，浏览器拦截 Autoplay 时永久 pending，导致 `isSpeaking` 永久锁死在 `true`；L286 `decodeAudioData` 异步期间被 `stop()`/`dispose()` 后缺代数检验，恢复后仍会幽灵起播 `source.start(0)`。
  - `frontend/src/composables/useTutorSpeechQueue.ts:219-228, 261-304, 318, 370-386`：Web Speech 缺少 `utterance` 超时 watchdog（Chromium 漏发 `onend` 即永久卡死）；L318 在 `playAudioBuffer` 前提前置 `usedClonedBackendInTurn = true`，一旦音频损坏解码失败进 L370 空 `catch` 后在 L379 跳过 `playWithWebSpeech`，整条消息彻底静默；`tts.ts:26` 35s 超时抛 `AbortError` 被 L220-226 判为取消而跳过 `consecutiveTtsFailures++`，熔断器形同虚设。
- **最小修复方案**：为 `audioCtx.resume()` 增 1200ms 超时并友好提示授权播放；`useAudioLipSync` 增 `playToken` 与 `disposed` 校验；为 `source.onended` 与 Web Speech 增时长 watchdog；`usedClonedBackendInTurn = true` 移入 `onStart` 回调；`tts.ts` 超时抛出独立 `TimeoutError`（或仅看 `controller.signal.aborted`），确保超时正常触发熔断降级。

---

## 二、P1 逻辑闭环与架构优化清单（6 大类）

### `P1-1` 跨表 AB-BA 死锁环消除、分布式锁时序修正与事务内 N+1 治理（维度 1）
1. **消除三方死锁环（`daily_study_task` <-> `wrong_question` <-> `spaced_review_schedule`）**：
   - `StudyPlanService.java:27-60`、`SpacedReviewService.java:125-201` 与 `WrongQuestionClosedLoopService.java:497-545, 723-733` 存在多方向交替加锁（且 `StudyPlanService.generate` 与 `SpacedReviewService.submit/setState` 绕过了 `USER_SYNC_LOCKS` 分片锁与重试，在写事务内裸调 `synchronize*`；`WrongQuestionClosedLoopService.verifyAttempt` 先锁 `wrong_question` 再写 `daily_study_task` 且在 `syncStudyPlanTasks` `catch (RuntimeException)` 吞错，一旦死锁会触发 `UnexpectedRollbackException`）。
   - **修复**：将 `synchronize*` 收口至 `SpacedReviewService.synchronizeSafely(userId)` 且强制置于业务写事务开启之前执行；将 `syncStudyPlanTasks` 与 `invalidateActiveCycleGuidance` 移出 `verifyAttempt` 事务改为 `afterCommit` 独立短事务；`WrongQuestionClosedLoopService.java:537` 修正传 `wrongLocked.getId()`（原误传 `sourceQuestionId`）；`GET /api/study-plans/today` 已存在当日计划且无变动时不执行删除重建。
2. **修正事务内先释放 Redis 锁与并发去重竞态**：
   - `WrongQuestionClosedLoopService.java:598-652`（`toNote` 在 `@Transactional` 方法提交前即 `finally` 释放 Redis 锁，并发双击可在提交间隙双插）；`TutorUnresolvedQuestionService.java:187-332, 566-590`（`triageZeroEvidence/submit` 与 `toNote` 仅靠非唯一索引查重，且 `findByUserAndMarker` 使用 `%marker%` 前导通配符全扫描）。
   - **修复**：`toNote` 改为“外层 Redis 锁 → 内层 `TransactionTemplate` → `finally` 释放锁”；新增迁移为 `learning_note` 增 `(user_id, source_key)` 唯一约束、为 `tutor_unresolved_question` 增 `(student_id, tutor_message_id)` 唯一约束。
3. **批处理 N+1 与 Outbox/限流原子化**：
   - 优化 `QuestionBankService.importQuestions`（L117-151，1000 题循环查/插）与 `ExperimentTaskService.assign`（L44，500 人循环查/插）为批量预处理与批量写；
   - 为 `learning_event` 补充 `(published_at, id)` 联合索引并放大 `OutboxRelay.LOCK_LEASE`（当前 2.5s < 5s confirm 超时）；移除 `triageZeroEvidence` 只读路径与 `AuthService.login` BCrypt 阶段的冗余 `@Transactional`；`LoginRateLimiter.java:72-81, 116-123` 本地状态改原子 `compute` 并取消 4096 全清。

### `P1-2` 决策信号口径全面对齐（V17 / V18 / V20 / V21 / V19）（维度 3）
1. **修复先修阻塞 `LIMIT` 截断误判**：`AdaptivePracticeService.java:21-27` 仅用被 `LIMIT` 截断的候选集构造 `mastery` Map，导致已高分掌握的前置知识点因排名靠后被截断而被误判为 `0.0 < 60`（先修未掌握）！改为独立加载全量用户 `knowledge_mastery` 计算 `max(peakMastery, currentMastery) >= 60`。
2. **统一接入 V17 时间衰减与 `enabled=TRUE` 过滤**：抽取统一 `MasterySnapshotService`，接入 `StudyPlanMapper:46-56`、`AdaptivePracticeMapper:13,22-23`、`WrongQuestionClosedLoopService:392-394,423`、`FlashcardMapper:20`、`LearningReportMapper:75`、`TeachingDashboardMapper:23-24,46-52`、`AdminUserMapper:100-104`、`DashboardController:76,82-83`、`WrongQuestionMapper:10`、`QuizService:150-201`；过滤已停用课程/知识点/题目，彻底解决停用旧错题在错题本点开报 404 的“死错题”问题及总览/明细对不上账问题。
3. **打通 V18 闪卡与 V17/V20 闭环**：当闪卡 `recallRating >= 2` 时刷新记忆保持时钟，供 `MasteryRetentionPolicy` 与 V20 `CognitiveStateCalculator` 计算，打破“推荐催做闪卡 → 做完闪卡再诊断 +0.0% 增益 → 继续催做闪卡”的死循环；为 `FlashcardService` 新增专用 `enqueueForImmediateReview(userId, kpId)` 替换 `WrongQuestionClosedLoopService:590` 与 `TutorUnresolvedQuestionService:606` 的 `review(..., 0)` 伪造复习与 `+10min` 延迟。
4. **消错状态收口与异步窗口修正**：所有将错题置 `MASTERED` 的入口（V21 闭环、手动标记、老重做）同步关闭 `spaced_review_schedule.state = 'MASTERED'`（修正 `AdminUserMapper` 待复习数虚高）；`LearningReportMapper:89-92` 严格按 2 次有效验证统计 `verifiedCount`；`CognitiveStateCalculator:84-95` 取 `max(last_studied_at, latest_quiz_attempt_at)` 避免 Outbox 3 秒延迟窗口内用旧时间衰减新答对题；修正 `TutorUnresolvedQuestionService.java:659` 匹配不到知识点时静默挂载到 `points.getFirst()` 的错误。

### `P1-3` 全仓 Redis 缓存与 DB 快照表失效完整性治理（维度 3）
- 为 `slp:recommendation:{userId}`、`slp:dashboard:overview:{userId}` 引入内容版本号，解决 `AdminService:45-141`、`QuestionBankService:153-173`、`AdminUserService:134-195`（变更角色）后学生缓存与看板长周期脏读；
- `QuizDiagnosisService.replace`（L68-90）同步失效受影响 `wrong_question_analysis`；`MicroLessonService.publish`（L97-108）、`CognitiveDiagnosisService.recordFeynman`（L150-179）及路径变更同步置空 `ACTIVE` 周期 `guidance_json`；
- 将 `KnowledgeMasteryConsumer.java:100-108` 中的 `snapshots.deleteForUser` 移回主事务内，消除 `afterCommit` 并发反向删错新快照的竞态；看板版本号拆分课程粒度；清理 `WrongQuestionClosedLoopService.java:271` 重复 bump，收归锁键至 `RedisKeys`，`RedisCacheClient.runAfterCommit` 叠加 `isActualTransactionActive()`。

### `P1-4` 全链路 `X-Request-Id` 透传、可观测性与 Bridge 异常诚实传播闭环（维度 4 & 维度 6）
- `ai-service`：`AiStreamConfiguration` / `AnswerStreamSession`（L46-66,128,162）与 `ComparisonExecutor`（L19-31）透传并清理 MDC（修复流式问答与对比实验调用 Bridge 丢失 `X-Request-Id` 问题），SSE `error` 事件补充 `traceId`；`SseEmitter` 设 `streamTimeout + 5s` 避免与 `deadlines` 双超时竞争。
- `python-knowledge-bridge`：`app.py` 增 `X-Request-Id` Middleware + 日志上下文 + 响应头 + 脱敏错误体（隐藏内部 `{exc}`）；**修复 `service.py:124-127` 静默吞掉 `list_triples` 异常返回 HTTP 200 空三元组的问题**（消除 300s 实体缓存有效期内 NebulaGraph 宕机触发 V19 误建教师工单）。
- 三个 Java 服务配置 `%X{traceId}` 日志 Pattern；`SystemStatusService.java:39` 补充 `tracePropagationInterceptor()`；补齐 Security `AuthenticationEntryPoint`/`AccessDeniedHandler` 与 Gateway `ErrorWebExceptionHandler` 统一 JSON `traceId`；Outbox/RabbitMQ 载荷透传 `traceId`。

### `P1-5` 鉴权纵深兜底、SSE 心跳/多实例演进与后端 TTS 超时预算治理（维度 2 & 维度 4）
- `SecurityConfig.java:25` 增加 `.requestMatchers("/api/admin/**").hasRole("ADMIN")` URL 级兜底；为 `TeachingDashboardController`/`MicroLessonController`/`QuestionBankController` 补类级 `ADMIN` 注解，`QuizDiagnosisController` 与 `CourseController.knowledgePoints` 补 `STUDENT` 限制；`/api/ai/ask*` 与 `/api/ai/tutor/hint` 补 `STUDENT` 隔离；JWT 过滤器增加 `subject` 正整数与 `role ∈ {STUDENT, ADMIN}` 白名单校验。
- `UnresolvedQuestionNotificationBroker` 增 25s 保活心跳与登出/禁号/改密主动 `disconnectUser(userId)`；`AiController.stream` 增单用户并发流上限（如 2 路）。
- `tts_service.py:185-207` 改全链路单一超时预算（20s），声纹转换失败/超时降级返回 `raw_audio` 并加 `X-TTS-Degraded` 头；`openvoice_lite/converter.py:20,95` `ffmpeg` 子进程加 `timeout=15`；统一将 `learning-service` 的 `SimpleClientHttpRequestFactory` 替换为连接池化的 `JdkClientHttpRequestFactory` 并校准上下游超时预算（解决 60s vs 15s+60s 倒挂）。

### `P1-6` 超大 Service 职责拆解与学术合规边界/守卫补全（维度 1 & 维度 6）
- 职责拆解：将 `WrongQuestionClosedLoopService`（955 行/22 依赖）拆为 `WrongQuestionAnalysisService`、`SimilarQuestionRecommender`、`WrongQuestionSeedService` 与无状态 `WrongQuestionRemediationPolicy`（消除与 `QuizService` 双向循环依赖）；将 `CognitiveDiagnosisService`（672 行）与 `TutorUnresolvedQuestionService`（661 行）分离编排、领域计算与持久化服务。
- 合规修正与守卫扩展：`LearningGuidanceService.java:209` 模板兜底 `source` 由 `"LLM_GROUNDED"` 改为 `"RULE_FALLBACK"`；`AiExperimentController.java:150-158` 与 `ExperimentResultGrid.vue:114` 修正对 `QWEN_BASE_RANKED`/`QWEN_LORA_RANKED` 的 `prompt` 剥离漏判；更正 `StudentGuideView.vue:347,439,445`、`README.md:3,50`、`docs/ui-design.md:149` 将“SM-2 遗忘曲线 / 艾宾浩斯”统一为“透明固定间隔复习规则（10 分钟 / 1 天 / 3 天 / 7 天）”；扩展前后端 `compliance-guard` 测试覆盖 V19–V22 全部视图、组件与接口。

---

## 三、P2 功能体验与前后端契约优化清单（4 大项）

1. **`P2-1` 前后端 API 契约与错误解析 100% 对齐**（维度 5）：
   - `AdminUnresolvedQuestionsView.vue:365,374` 回复字符长度限制对齐后端 `2–4000`（原 `maxlength="8000"` 且 1 字放行）并增字数计数器；
   - `WrongQuestionWorkbenchModal.vue:127-129` 答错后 `masteryDelta` 为负时去掉硬编码 `prefix="+"` 并加负向语义样式；
   - `frontend/src/api/types.ts`：`MasteryMap.courseId` 改 `number | null`（L12），`DiagnosisCycleSummary.status` 收窄为 `'ACTIVE' | 'COMPLETED' | 'SUPERSEDED'`（L522），补齐或裁剪 `LearningPathwayResponse.nodeStates`（L531-541），补齐 `studentReadAt` 与 `TeacherQaNoteSeedResponse.knowledgePointId: number | null`，为 `api/recommendation.ts:3` 补充 `Promise<RecommendationItem[]>` 泛型并清理局部死字段；
   - `frontend/src/api/tts.ts:64-65` 与 `files.ts:48-50` 兼容 FastAPI 422 数组型 `detail` 避免 `[object Object]`；
   - `AdminDiagnosisView.vue:138` 解析消费 `TeachingDashboardView.vue:28` 传入的 `route.query.courseId`。
2. **`P2-2` 前端核心视图交互竞态、重复请求与状态同步精修**（维度 5）：
   - `PracticeView.vue:166-245,450-458`：提交判分期间禁用答题卡切题并在请求前锁定 `submittedQuestion`；
   - `ReviewView.vue:104-127,179-193,247,268,308-315`：工作台弹窗打开时屏蔽 `Enter` 快捷键穿透、绑定 `@updated` 刷新队列、暂停/掌握按钮加 `:disabled="submitting"`、`load()` 增请求序号；
   - `TutorView.vue:539-654,725-741,925-996,1212` & `TutorTeacherQaPanel.vue:114-136` & `FeynmanTeachBackPanel.vue:221-223,268-278`：会话切换/提示请求加 `sessionLoadSeq` 校验与切换禁用、消除点击未读工单并发发双 `PATCH .../read` 请求、删除 `jumpToGraph` 双重导航、为费曼诊断同步补充失败重试；
   - `RecommendationsView.vue:55-97` & `CognitivePathwayPanel.vue:45,86,96,229`：首屏诊断失败显示错误与重试、三动作互斥锁、新周期明确区分本轮与上轮报告；
   - `StudyPlanView.vue:77-88`（消除错误态与空态并存、重试加禁用）、`WrongBookView.vue:246`（重开错题同步重置 `remediationStatus`）、`MicroLessonAdminView.vue:143-161`（消除首屏双重加载）、`FlashcardsView.vue`/`TeachingDashboardView.vue`/`LearningReportView.vue` 增请求序号与切卡防并发。
3. **`P2-3` 跨账号隔离、未保存草稿保护与诚实降级 UI**（维度 2 / 4 / 5）：
   - `FeynmanTeachBackPanel.vue:43` `sessionStorage` 键绑定 `userId` 并随登出清理；`App.vue:284` 无 `refreshToken` 但存在 `accessToken` 时仍调用 `/api/auth/logout`；修复 `useSystemStatus.ts:15,53-56,72` 与 `useLearningMetrics.ts:86-87,121` 切号竞态；
   - 为 `MicroLessonAdminView.vue`、`AdminView.vue`（`pointDraft`）、`NotesAndBookmarksView.vue` 接入 `useUnsavedChanges`；
   - `TutorAvatarStage.vue`/`TutorAnswerCard.vue` 消费 `speechBackend` 与 `lastError`，诚实呈现降级音色或浏览器无语音不支持提示（杜绝“无声张嘴”）。
4. **`P2-4` V22 核心文档全面对齐**（维度 6）：
   - 将 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/毕业设计工程验收报告.md` 与 `docs/development/continuation-ledger.md` 同步更新至 V22+ 实测现状，补齐 `qwen-matrix`、`matrix-health`、`tts/synthesize`、`files/parse`、`/admin/users/**` 等接口摘要。

---

## 四、P3 GitHub 开源借鉴新功能与架构升级矩阵（宽松协议实时核验）

### 4.1 实时核验参考仓库台账（严格限定 MIT / Apache-2.0 / BSD-3-Clause）

| 类别 | 开源仓库 | GitHub URL | Star 量级 | 开源协议 | 核心可借鉴设计与本仓落地点 |
| --- | --- | --- | :---: | :---: | --- |
| 后端可靠性 | **`resilience4j/resilience4j`** | https://github.com/resilience4j/resilience4j | ~10.8k–11k | Apache-2.0 | 轻量 Java `CircuitBreaker` + `TimeLimiter` 超时预算与降级，用于保护 `learning-service -> ai-service` / `PythonGraphClient` |
| 后端 AI 编排 | **`spring-projects/spring-ai`** | https://github.com/spring-projects/spring-ai | ~9.7k | Apache-2.0 | `ChatClient` / Advisor 观测链与结构化输出降级边界 |
| 分布式 SSE | **`centrifugal/centrifugo`** | https://github.com/centrifugal/centrifugo | ~11.1k | Apache-2.0 | 实时通道心跳保活、断线退避重连与单用户多端约束 |
| 分布式 SSE | **`spring-projects/spring-data-redis`** / [`vpavic/samples-spring-sse-redis`](https://github.com/vpavic/samples-spring-sse-redis) | https://github.com/spring-projects/spring-data-redis | ~1.9k / ~6 | Apache-2.0 | Spring Boot + Redis Pub/Sub 跨实例 SSE 广播范式 |
| 缓存与限流 | **`alibaba/jetcache`** & **`bucket4j/bucket4j`** | https://github.com/alibaba/jetcache <br> https://github.com/bucket4j/bucket4j | ~5.6k / ~2.8k | Apache-2.0 | 版本号化多级缓存一致性、防缓存穿透与令牌桶限流 |
| 全链路追踪 | **`micrometer-metrics/micrometer`** & **`micrometer-metrics/tracing`** | https://github.com/micrometer-metrics/micrometer | ~4.9k / ~302 | Apache-2.0 | 跨线程池与 WebFlux Reactor Context 的 `traceId` 上下文传递 |
| 教师人在回路 | **`argilla-io/argilla`** & **`infiniflow/ragflow`** | https://github.com/argilla-io/argilla <br> https://github.com/infiniflow/ragflow | ~5.2k+ / ~73k+ | Apache-2.0 | 专家反馈审核反哺知识库/图谱与错因沉淀闭环（Teacher-in-the-Loop） |
| 评估与诊断 | **`deepset-ai/haystack`** & **`CAHLR/OATutor`** | https://github.com/deepset-ai/haystack <br> https://github.com/CAHLR/OATutor | ~26k+ / ~289+ | Apache-2.0 / MIT | 结构化确定性评估管道、知识组件（KC）缺口回流诊断与错因晋升 |
| 模拟考务 | **`freeCodeCamp/freeCodeCamp`** & **`freeCodeCamp/exam-platform`** | https://github.com/freeCodeCamp/freeCodeCamp | ~459k+ | BSD-3-Clause | 限时模考状态机、服务端权威交卷、防提前泄密与考后逐题多维复盘 |
| 表单与交互 | **`surveyjs/survey-library`**（仅核心库） & **`oppia/oppia`** | https://github.com/surveyjs/survey-library <br> https://github.com/oppia/oppia | ~4.9k+ / ~7.0k+ | MIT / Apache-2.0 | 题卡结构化呈现与错题诊断向专项补强跳转 |
| 学习档案导出 | **`imzbf/md-editor-v3`** & **`parallax/jsPDF`** & **`typst/typst`** | https://github.com/imzbf/md-editor-v3 <br> https://github.com/parallax/jsPDF | ~2.6k / ~31.3k / ~57k | MIT / Apache-2.0 | 结构化学习讲义实时预览、分页版式规范与 Markdown / PDF 一键汇编 |
| 前端无障碍 | **`unovue/reka-ui`** & **`vueuse/vueuse`** | https://github.com/unovue/reka-ui <br> https://github.com/vueuse/vueuse | ~6.9k–7k / ~22.4k | MIT | WCAG 2.2 弹窗焦点陷阱（Focus Trap）与最新异步竞态保护原语 |

- **已核验并严格排除的非宽松许可 / 归档仓库**：`mindskip/xzs`（~3.6k+ Stars，**AGPL-3.0**）、`openedx/edx-platform`（~8.3k+ Stars，**AGPL-3.0**）、`PrairieLearn/PrairieLearn`（含专有/混合条款）、`learning-commons-org/knowledge-graph`（部分数据集非开放/混合条款）、`flohoss/quiz`（已只读归档）。

---

### 4.2 P3 高价值候选新功能与架构升级矩阵

| 编号 | 候选功能 / 升级项 | 开源灵感来源与协议 | 改动范围 | 是否涉 Flyway 迁移 | 毕设论文 / 答辩价值 | 风险评估 |
| --- | --- | --- | --- | --- | --- | --- |
| **`R3-NF-1`** | **教师端“高频盲区 → 一键草拟微课 / 补充题目 / 晋升错因”教研反哺闭环** | `argilla-io/argilla` (Apache-2.0)、`infiniflow/ragflow` (Apache-2.0)、`CAHLR/OATutor` (MIT) | 前后端联动：`AdminCoverageAudit` + `AdminTeachingDashboard` + `MicroLessonService` + `QuizDiagnosisService` | **可选轻量 `V23`**（为 `tutor_unresolved_question` 补 `course_id`/`knowledge_point_id`） | 把 V19 未解疑问、V21 真众数共性错因与覆盖体检（新增“变式不足/热点缺错因/微课陈旧”标签）串成完整教研自驱闭环，并支持教师审核晋升静态错因与一键载入微课/出题素材 | **中低**（需配 H2 迁移单测与 `ADMIN` 隔离单测） |
| **`R3-NF-2`** | **全真限时模拟测验与考后多维诊断报告（严守交卷前零答案泄露）** | `freeCodeCamp/freeCodeCamp` (BSD-3-Clause)、`surveyjs/survey-library` (MIT)、`oppia/oppia` (Apache-2.0) | 前后端联动：组卷与计时交卷服务 + 前端模考大厅/答题卡/倒计时/考后诊断雷达页 | **需要 `V23`**（新增 `mock_exam_session` / `mock_exam_item` 两表 + H2 迁移单测） | 按课程/章节/题型确定性抽题组卷 + 服务端权威计时倒数与防提前判题泄密；交卷后输出章节得分率、难度梯度拆解、薄弱点清单，错题一键进入 V21 消错工作台 | **中**（涉及倒计时权威边界、状态机恢复与防偷看单测） |
| **`R3-NF-3`** | **学生个人学习成长档案 / 考前复习讲义一键汇编导出** | `imzbf/md-editor-v3` (MIT)、`parallax/jsPDF` (MIT)、`typst/typst` (Apache-2.0 版式思想) | **0 迁移**（纯前端多域聚合或新增 1 个只读聚合接口） | **否（0 迁移）** | 100% 确定性汇编 V20 认知画像与薄弱路径、V21 错题归因要点、费曼自检待补点、个人笔记/教师解答精华与 NebulaGraph 只读核心三元组，支持按章节勾选预览并导出 Markdown 或打印级 PDF 讲义 | **低**（纯只读聚合与排版导出，无写入风险） |
| **`R3-NF-4`** | **后端可观测熔断降级与 Redis Pub/Sub 分布式 SSE 底座** | `resilience4j/resilience4j` (Apache-2.0)、`centrifugal/centrifugo` (Apache-2.0)、`alibaba/jetcache` (Apache-2.0)、`micrometer-metrics/micrometer` (Apache-2.0) | 纯后端基础设施升级（`learning-service` + `ai-service` + `learning-gateway`） | **否（0 业务表变更）** | 为 AI 与图谱客户端接入断路器与超时预算；将单机内存 SSE Broker 升级为 Redis Pub/Sub 跨实例广播 + 25s 心跳保活，显著强化论文“系统可靠性与高可用架构设计”章节实证厚度 | **中**（需编写故障注入、熔断开启/半开恢复与跨节点通知测试） |
| **`R3-NF-5`** | **Vue 3 WCAG 2.2 焦点陷阱（Focus Trap）与全站异步竞态防御基础设施** | `unovue/reka-ui` (MIT)、`vueuse/vueuse` (MIT) | **纯前端**（通用 `useFocusTrap` 与 `useLatestAsync` + 弹窗与列表视图接入） | **否（0 迁移）** | 加固 `SpringModal`、`WrongQuestionWorkbenchModal`、`ConfirmDialog` 键盘焦点陷阱与 `Esc` 归位，并用统一请求序号/中止机制根除全站切换筛选竞态（严格 `0 !important`、`0 missing classes`） | **极低**（零后端风险，高 UI/可访问性评分） |

---

## 五、Top 3 推荐落地组合（待审批勾选）

> 请审阅以下组合方案；在确认范围前，**暂不创建分支或修改业务代码**。

### 组合一（首选推荐 · 安全止血 + 教研反哺闭环包，综合性价比最高）
- **包含清单**：全量 **P0（`P0-1` ~ `P0-12`）** + 核心 **P1（`P1-1` 死锁/锁时序、`P1-2` 决策信号统一、`P1-3` 缓存失效、`P1-4` TraceId/Bridge 异常、`P1-6` 合规修正）** + **`R3-NF-1`（教师端“高频盲区 → 教研反哺”闭环）** + **`P2-4` 文档对齐**。
- **核心优势**：集中拔除跨服务撤销断链、答案旁路泄密、206s/63s 长事务、跨工单错发与 TTS 锁死等全部高危炸弹；同时把现有 V19 未解问题、V21 众数错因、覆盖体检和微课/错因沉淀彻底贯通，在答辩与论文架构章形成最强差异化亮点。

### 组合二（零复杂业务表 · 安全稳健 + 学习成长档案交付包）
- **包含清单**：全量 **P0（`P0-1` ~ `P0-12`）** + 核心 **P1（安全/死锁/信号/缓存）** + **`R3-NF-3`（个人学习成长档案 / 考前复习讲义一键汇编导出）** + **`R3-NF-5`（WCAG 2.2 焦点陷阱与异步竞态防线）** + **`P2-1`~`P2-4`**。
- **核心优势**：除 `P0-1` 与 `P1-1` 必要安全/幂等字段约束外不新增复杂业务表，改动风险最低；前端可一键生成并打印融合五大模块真实数据的“个人考前复习讲义”，答辩直观演示效果极佳。

### 组合三（完整演进大满贯 · 分三批独立分支/提交推进）
- **第 1 批（安全与稳定基石）**：全量 **P0（`P0-1` ~ `P0-12`）** + **`P1-1`** + **`P1-6`** 合规修复（率先拉绿全部安全、长事务与合规门禁）；
- **第 2 批（架构与全端打磨）**：**`P1-2`~`P1-5`** + 全量 **P2（`P2-1`~`P2-4`）** + **`R3-NF-4`**（熔断与分布式 SSE） + **`R3-NF-5`**；
- **第 3 批（高价值业务闭环）**：**`R3-NF-1`**（教研反哺闭环） + **`R3-NF-2`**（全真限时模拟测验与考后诊断） + **`R3-NF-3`**（个人学习成长档案导出）。

---

### 下一步审批确认引导

请回复确认您的选择（支持组合编号或自由点选条目 ID）：
1. **指定实施范围**（例如：“先只做 **P0-1 ~ P0-12**”，“选择 **推荐组合一**”，或自由组合如“`P0-1..12 + P1-2 + P1-3 + R3-NF-1 + R3-NF-3`”）；
2. **明确施工指令**（例如：“确认按上述范围**启用模式 B 自动实施**，切出 `fix/closure-audit-and-round3` 分支分批提交并跑通全部门禁”）。
