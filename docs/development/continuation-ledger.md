# 实施记录（2026-11-12）

- 用户已经批准开发；继续完成全部学习闭环，无需重复确认。
- 工作目录固定为当前独立新建项目，保留原 Mecha-QA 与 agent-chat-studio。现有项目无首个提交，在此目录原位实现以满足指定交付位置，不创建额外工作树。
- 本机 MySQL 8.0.33、Redis 5.0.14.1、RabbitMQ 4.2.3 保持原安装与数据，项目使用专属 schema/vhost/key 前缀。
- 主工作：认证异常、推荐/消息可靠性、会话与实验保存、联调、脚本和文档。
- 独立任务 A：管理端课程题库和课程阅读（V4）。
- 独立任务 B：AI 模式、同证据比较、超时与缺少配置处理。
- 独立任务 C：前端真实统计、定向错题和错误提示。
- 回归证据：认证集成测试首次 5 项中 4 项失败；修正后 5/5 通过。错误原因是 ERROR 分派被安全过滤器变为 401、expiresIn 写死。
- 后端实验由业务服务调用 AI 服务并保存；避免接收浏览器自由提交的科研结果。
- 最终验收需要区分契约测试与真实 Python/Nebula/LLM 依赖联调。

## 追加记录（2026-11-19）

- 按 `docs/功能扩展清单.md` 完成 F4–F8 首版：学习评估（V7）、规则式自适应专项练习、课程错因关联（V8/V9）、个人掌握图谱和阶段性学习报告/CSV 导出。
- F5–F8 均增加 Java 接口、Vue 页面、用户或管理员权限边界、测试和接口验收；F6 明确禁止根据一次错误答案由模型臆测错因，F7/F8 只使用 MySQL 中当前用户的学习记录，NebulaGraph 继续只读。
- 全量回归证据：learning-service 91/91、ai-service 85/85、learning-gateway 2/2；前端 16 个测试文件/40 项通过，生产构建成功。组合 API 冒烟覆盖专项题单、掌握图谱、报告 JSON/CSV 和管理员诊断读取。
- 当前运行服务为 Vue 5173、Gateway 8080、learning-service 8081、ai-service 8082；Python Bridge 8999 本轮未启动，故图谱/AI 检索依赖需按原有启动说明单独检查。
- 后续复核已启动 NebulaGraph 与 Python Bridge 8999；真实需求分析检索返回 7 条三元组，F7 “全部课程”修复已进入 8081 运行 JAR。
- F9 已完成第一版：V10 笔记/收藏表、用户隔离接口、课程阅读页笔记面板和 3 项服务测试；真实 API 已验证创建、查询、更新、删除和收藏切换，临时验收笔记已清理。

## 优化记录（2026-11-20）

- 基于基线 199 项后端测试、48 项前端测试和成功生产构建，新增优化路线图 `docs/superpowers/plans/2026-11-20-platform-optimization-roadmap.md`。
- 完成真实依赖状态聚合：`SystemStatusService` 探测 MySQL、Redis、RabbitMQ、Python Bridge/知识图谱和 AI 服务；MySQL 故障为 `DOWN`，其他依赖故障为 `DEGRADED`，不返回凭据或内部地址。新增 2 项聚合测试，并验证 Python Graph Client 的 `/health` 只读调用。
- 完成 App shell 导航减负：学习、练习、研究评估和管理工作台分组折叠；移动端使用核心学习底部导航；顶部增加低干扰依赖状态面板。
- 完成实验 CSV 展平导出，JSON 原始导出保持兼容；失败运行以 `FAILED` 保留但不进入成功指标。新增 CSV 单元测试和 ExperimentsView 回归测试。
- Playwright 视觉检查覆盖桌面/移动端，移动端无横向溢出；下一步全量回归后再决定是否继续拆分后端 AI 策略类，当前不做无证据的架构重构。
- 最终回归：后端 201/201、前端 52/52、生产构建成功；真实 `/api/system/status` 五项依赖均为 UP；`scripts/smoke-test.ps1` 18/18 通过。重新打包时发现并修复 Spring 多构造器注入问题，随后只重启本项目服务完成真实接口验收；新增状态请求会校验请求序号和令牌，避免旧账号响应回写。

## Wave 2 记录（2026-11-20）

- 前端样式系统：重构 `styles.css`、`styles-graph.css`、`styles-learning.css` 的根变量和关键容器/题卡/图谱/错题规则，新增统一 token bridge；`styles-design-system.css` 增加 surface、text、border、accent、radius、shadow、feedback、context、evidence、Markdown 和移动端布局 token。
- 学习闭环：新增 `frontend/src/domain/learningContext.ts` 及测试，接通总览继续学习/复习/推荐入口，课程目录 hash 锚点、最近学习上下文、本节图谱/助教/练习入口；路由新增 hash 平滑滚动。
- 图谱：`VisualizationViewport` 增加节点搜索、居中工具；`GraphEvidenceDrawer` 展示当前真实证据；`GraphView` 和 `MasteryMapView` 增加证据/节点上下文和 2D/3D 视口交互。Bridge/NebulaGraph 仍只读，离线时不生成静态图。
- 助教：新增安全 `renderSimpleMarkdown`/`MarkdownContent`，回答和流式输出支持分段、列表、代码块；RANKED 前端不展示后台固定系统提示词，三元组证据可折叠。
- 学习状态：新增 `FeedbackState` 共享组件；专项练习、每日计划、推荐、课程、练习、错题、复习页面的加载/错误/空数据入口统一使用设计 token；推荐文案明确为“基于掌握度、错题与先修关系的可解释规则推荐”。
- 视觉验收：真实临时本地账号检查 1440px 图谱页，返回 8 个实体/7 条关系并显示证据抽屉；390px 课程页 `scrollWidth === clientWidth`，底部导航位于 `y=782`、高度 62px，目录/进度/笔记/三条上下文入口均可见。
- Wave 3/4 待办：管理员页面反馈状态统一、业务大视图继续拆分、图谱 chunk 进一步拆分、固定评测集和认知负荷数据复核；不修改 Mecha-QA/Python/NebulaGraph，不虚构实验或学习效果。

## Wave 3 记录（2026-11-20）

- 问答实验后端：`ExperimentMetrics` 增加有效 BLEU 阶数；`ExperimentExport` 提供服务端 CSV/JSON 导出，保存问题、实验类型、证据返回顺序、耗时、模型/生成参数、提示词版本/hash、分项指标、人工评分和失败状态，明确排除 `prompt` 正文。
- 问答实验前端：执行状态面板区分预期条件、实际返回数、运行时长和失败条件；结果卡并排展示答案、证据返回顺序、耗时、ROUGE-L、BLEU、有效阶数、实体召回率、人工评分和运行配置。RANKED 卡片不展示提示词正文。
- 认知负荷后端：新增 V15 `evaluation_order_and_delayed_measurement` 迁移；评估会话支持 `taskOrder`、`assignmentId`，测量阶段支持 `DELAYED`；`EvaluationStatistics` 提供匿名参与者编号、均值/中位数/标准差/IQR；管理员 CSV 不返回真实 userId。
- 认知负荷前端：评估页增加知情说明、流程顺序、任务顺序、Paas 1/3/5/7/9 语义锚点、延后测验入口；实验任务页先进入评估流程，再进入真实问答任务；管理员页展示论文统计所需分项描述统计。
- Wave 3 验收：后端 206/206、前端 58/58、生产构建成功；新增测试验证提示词正文不进入导出、匿名编号不暴露用户 ID、延后测量独立保存和按实验条件分组统计。

## Wave 4 记录（2026-11-20）

- 后端 AI 问答执行增加显式策略选择器：Chat 策略处理 DIRECT、TRIPLES、消融和未启用专用模型的交互式 RANKED；Grounded 策略处理实验 RANKED 与专用 RANKED。AnswerService 的既有 REST/SSE 契约、Python 原始 Prompt 和隐藏系统提示词边界保持不变。
- GroundedRankedAnswer 的证据覆盖、单/多事实判定、回退相关性评分和归一化规则已拆到独立 GroundedEvidenceValidator；新增空知识证据、实体/关系/宾语覆盖和多事实判定测试。
- 稳定性终审：普通模型空文本返回 MODEL_EMPTY；流式请求没有文本时发送结构化错误；PythonGraphClient 增加可配置连接/读取超时、空响应与非法三元组拒绝；未知学习事件不再静默确认，Rabbit listener 使用不重回队的 DLQ 配置；已处理事件保持幂等，推荐 Redis 失效仍在事务提交后执行。
- 安全终审：学生题目列表投影明确不含标准答案字段；错题变更测试验证 user_id 归属；管理员端继续由 ADMIN 方法鉴权保护；仓库扫描未发现真实凭据、私钥或模型权重。
- 管理台终审：课程和题目启停、题库版本发布、微课发布加入二次确认；题库 JSON 文件限制为 2MB；Admin、错因、题库、微课、教学看板和学习报告接入共享反馈状态并统一设计 token，窄屏不依赖固定宽度表格。
- Wave 4 实测：AI 99/99、learning-service 117/117、gateway 2/2，后端合计 218/218；前端 30 个测试文件、59 项通过；生产构建成功。未修改 Mecha-QA、Python Bridge、NebulaGraph、模型权重或既有图空间。

## 任务 2 记录（2026-11-21）

- 全局 CSS 从 75,586 bytes 收敛到 67,131 bytes，采用 AST 压缩、重复根变量移除和设计 token 统一；未新增全局样式表。
- 完成 LoginView、ThreeGraphCanvas、PrerequisitePathPanel、LearningNotesPanel、ExperimentTaskAdminView 的视觉/交互精修；三维节点、先修路径、笔记折叠和实验任务状态均保留真实数据与诚实错误态。
- 完成巨型视图职责拆分：AdminCoursePanel、AdminQuestionPanel、ExperimentResultGrid、TutorModeSelector、TutorAnswerCard、PracticeQuestionCard；AdminView、ExperimentsView、TutorView、PracticeView 体积均下降。
- 新增 LoginView、TutorView、TutorAnswerCard、PracticeQuestionCard、ExperimentResultGrid 测试；EvaluationView 增加 V15 taskOrder 回归断言。RANKED 后台固定证据约束提示词未出现在前端渲染路径。
- 任务 2 最终验证：前端 35 个测试文件、64 项通过，生产构建成功；后端接口代码未修改，既有后端测试契约不受影响。

## 任务 3 记录（2026-11-21）

- AnswerService 从 456 行/29,213 B 精简到 149 行/9,248 B。检索与 Provenance 由 AnswerPreparationCoordinator 负责，模型/矩阵执行和响应组装由 AnswerExecutionCoordinator 负责，比较并发和 Qwen 2×3 编排由 AnswerComparisonCoordinator 负责；AnswerService 仅保留兼容门面、依赖状态和委托方法。
- 安全审计新增并修复：EvaluationService 启动会话校验 assignmentId 归属；ExperimentTaskStudentController 使用不含 userId 的学生 DTO；既有 Quiz/Notes/Tutor/StudyPlan/Report/Review/Experiment 所有权查询和 ADMIN 鉴权通过检查。
- 异步一致性：KnowledgeMasteryConsumer 在 afterCommit 同时失效 Redis 推荐键与 MySQL recommendation_snapshot；OutboxRelay 对 nack/returned message 保持 pending；新增边界测试。
- 任务 3 相关定向测试已通过：AI 协作者/原有问答测试、EvaluationService、ExperimentTaskService、KnowledgeMasteryConsumer、OutboxRelay、RecommendationService。全量回归已通过，准备本地提交，不推送远程。

## 任务 1 路由审计记录（2026-11-21）

- 复核全部 learning-service/ai-service Controller 前缀：AI 统一 /api/ai/**，学习服务统一 /api/** 兜底；新增系统状态、评估管理、实验导出、微课、题库版本、实验任务和 SSE 均有对应覆盖。
- GatewayRouteConfigurationTest 扩展为 5 项：14 个学习服务路径和 7 个 AI/SSE 路径通过 PathPattern 实际匹配断言，并验证 AI route order=-1 与 210s 响应超时。
- Nginx 文本审计确认 /api/ 关闭代理缓冲、请求缓冲和缓存，设置 X-Accel-Buffering no 与 300s 超时；Vite /api 代理保持指向 Gateway。
- V1–V15 迁移连续存在。修复部署一致性：learning-service RabbitMQ vhost 改为读取 RABBITMQ_VHOST，Compose 和本地 .env.example 显式提供 /software-learning 默认值。

## 任务 4/5 终版收口（2026-11-21）

- 新增后端/前端合规守卫测试：固定 RANKED 系统提示词仅允许服务端版本/hash元数据；实验导出、Controller 响应和浏览器源码不含提示词正文；图谱/Python 依赖失败不生成假节点；学生提交前题目投影不含答案；核心文案不越过认知负荷与推荐解释边界。
- Vite 通过 Rolldown `manualChunks` 拆分 `graph-three`、`graph-g6`、`graph-layout`、`graph-renderer`、`graph-ui`、`graph-algorithm`、`element-plus`、`vue-core` 和 `ui-vendor`。最终无 chunk 警告，Three.js 运行时块为 565.99 kB / gzip 139.14 kB，G6 为 1,366.15 kB / gzip 392.77 kB。
- 使用 `vite preview` + Playwright 在 1440×900 与 1280×800 各访问 14 个入口，共 28 次；未登录页面按设计重定向到 `/login`，无控制台错误、未捕获异常或横向溢出。该结果不冒充已登录业务数据联调。
- 终版实测：ai-service 102/102、learning-service 126/126、learning-gateway 5/5、前端 40 个测试文件/76 项，生产构建和 `git diff --check` 通过；四份全局 CSS 均为 0 个 `!important`。新增答辩剧本与故障应急清单，README/API/UI/测试报告/工程验收报告均已对齐当前提交。
- 本轮未修改外部 Mecha-QA、Python Bridge、NebulaGraph 图空间、模型权重或任何凭据；远程仓库保持未推送。

## 封版前最后精修（2026-11-21）

- Compose 与服务器环境模板完成全量变量对齐，脚本迁移到 `scripts/`，`backend/.idea` 从 Git 索引移除，测试专用 Node 类型声明移出应用源码。
- `frontend/src/api/client.ts` 已收敛为兼容门面，业务请求拆分到认证、课程、知识、练习、评估、实验、管理、推荐、系统和助教模块；GroundedRankedAnswer 保持现有内聚结构，避免破坏 prompt/trace 契约。
- 新增 Dashboard、WrongBook、Recommendations、EvaluationAdmin 四个视图测试；前端 40 个测试文件/76 项通过。
- 已登录态隔离 Playwright 脚本覆盖 1440×900 与 1280×800 的 14 个学生/管理入口，共 28 次，无控制台错误、页面异常、横向溢出、顶部遮挡和按钮内容溢出；报告明确不替代真实全栈联调。

## 全仓样式一致性审计（2026-11-21）

- 静态幽灵类名扫描覆盖 41 个 Vue 源文件，真实静态缺失类名从初始清单收敛到 0；补齐统一页面骨架、管理/评估表单、实验结果、微课/报告/教学台页面和拆分子组件的基础样式。
- 运行态脚本从 14 条扩展到 router 的 24 条路由，1440×900、1280×800 共 48 次访问；默认控件、原生表格、卡片层级、页头骨架、控制台错误、横向溢出和遮挡指标均通过。
- 设计系统新增 Element Plus 变量映射、原生控件/表格兜底、阅读宽度和数据数字排版；未引入 `!important`，未改后端、路由参数、接口契约或外部知识图谱。

## 双角色权限与管理工作台收口（2026-11-22）

- 路由使用 `meta.roles` 实现 STUDENT/ADMIN 互斥；学生首页 `/dashboard`，管理员首页 `/teaching-dashboard`，旧 `/admin/*` 入口重定向兼容。
- 管理员菜单收敛为教学总览、内容与题库中心、实验与评价中心；新增两个 Tab 工作台，移除管理员个人学习入口。
- 学生个人控制器增加角色约束；教学/评价统计过滤管理员账号；实验任务分配校验目标账号必须为 STUDENT。
- 前端路由与工作台测试新增，前端 43 个测试文件/82 项通过；learning-service 128/128；双角色 Playwright 112/112。

## 教学总览可视化（2026-11-22）

- 管理员教学总览新增真实数据可视化：学习活动趋势和薄弱知识点掌握度排行，复用既有 `TeachingDashboard` DTO 的 `dailyActivity`/`weakPoints` 字段，不改变后端统计接口、匿名口径或外部图谱依赖。
- 新增 `TeachingDashboardCharts.vue`、`teachingDashboardCharts.ts` 及适配器测试；组件在无数据时显示空态，ECharts 实例在更新、尺寸变化和卸载时清理。
- 本轮前端实测为 44 个测试文件/84 项通过，生产构建成功且无 chunk warning；双角色 Playwright 112/112；未修改 Mecha-QA、Python Bridge、NebulaGraph、模型权重或任何凭据。

## 学习助手多会话对话（2026-11-22）

- 按已确认设计完成学习助手工作台：复用 SSE 流式问答和 V5 会话表，新增会话重命名接口；没有引入 WebSocket AI 通道或示例项目的社交功能。
- 新增 `TutorConversationList`、`TutorMessageList`、`TutorComposer` 和 `domain/tutorChat.ts`；`TutorView` 保留提示分层、三种问答模式、对比实验、证据展示、停止和历史持久化。
- 路由上下文 `courseId/sectionId/knowledgePointId/entity` 以可见标签保留，不自动发起请求；会话重命名、读写、删除均保持当前用户归属检查。
- 最终实测：ai-service `102/102`、learning-service `131/131`、learning-gateway `5/5`、前端 `48` 个测试文件/`92` 项；生产构建成功且无 chunk warning；双角色 Playwright `112/112`；临时巡检目录已清理。
- 未修改 Mecha-QA、Python Bridge、NebulaGraph 图空间、模型权重或任何凭据；RANKED 后台提示词、离线图谱和学术措辞合规边界保持不变。

## 全站视觉升级第 1 批（2026-11-23）

- 按四个独立提交推进：全局/入口，课程/图谱/助教，练习/学习记录，实验/管理台。本批基线审计发现重复主题根、页头字号竞争、总览装饰挤占内容、图表辅助字过小。
- 清理重复主题根、失效装饰及基础按钮/提示样式；四份全局 CSS 从 80,610 B 减至 69,612 B。按钮、表格、壳层与 Element Plus 使用同一套主题 token，登录、学生总览和教学总览重新复拍核对。
- `authenticated-ui-smoke.mjs` 通过生产构建和 API 拦截进行 1440×900、1280×800 角色渲染验证，116/116；Guest 登录主按钮对比度 6.81:1；教学看板有数据与空态单独采集。截图目录在提交前删除。
- 前端 49 文件 / 95 项通过；生产构建成功、0 chunk warnings；`git diff --check` 通过；四份全局 CSS 无 `!important`。题库视图原有的局部 `!important` 留待第 4 批源规则整理。无后端或接口改动。

## 全站视觉升级第 2 批（2026-11-23）

- 课程正文解除笔记嵌套和重复学习入口，目录侧保留可展开的笔记和收藏；知识图谱、先修路径与掌握图谱统一画布工具、关系标识、故障状态与证据组件。
- 助教右侧策略移至会话下方，扩大对话列；模型模式、消息流、输入区和证据展开统一样式。Markdown 代码复制两项回归测试、掌握图谱真实空证据回归通过，既有接口和问答逻辑不变。
- 50 文件 / 97 项 Vitest 通过；生产构建成功、0 chunk warnings；双尺寸 Playwright 132/132，包括 3D 非空画布/拖动、图谱离线、课程笔记和助教历史场景。四份全局 CSS 合计 59,519 B。

## 全站视觉升级第 3 批（2026-11-23）

- 确认判题禁用态降低对比度、错题搜索双边框和推荐理由截断，三项浏览器回归检查在两个视口均经历先失败后通过。题卡、复习、专项、错题、每日计划、推荐、微课和学习报告已逐页复拍。
- 全路由 144/144、Vitest 50 文件 / 97 项；生产构建成功、0 chunk warnings，`git diff --check` 通过。四份全局 CSS 55,383 B；学生答案、接口与报告统计口径不变。截图清理后本地提交。

## 全站视觉升级第 4 批（2026-11-23）

- 本批范围为问答对照实验、认知负荷评价、题库、微课和两个管理员中心；未修改后端、API 契约、实验口径、图数据或外部模型。
- 修复 Paas 量表视觉回归：9 个刻度桌面一行等宽、窄屏三列，单选与键盘焦点保持清晰；实验结果卡使用共享行轨道对齐指标，失败实验仍明确展示失败且无答案评分操作。
- 评价管理员统计表改为带语义行/列标题的原生表格并适配桌面宽度；管理员中心嵌入页标题降级，移除页面重复 H1；`/experiments` 正确高亮实验管理导航入口且当前项保持可见。
- 题库文件选择器与普通字段 label 样式解耦，删除历史强制覆盖规则；浏览器断言验证它在两个桌面视口均保持横向按钮布局和可读颜色。
- Playwright 为微课页面新增正常数据与真实权限拒绝两个隔离场景。管理员调用学生专属 `/api/courses/3/study` 仍如实得到 403，页面显示错误且禁用生成；脚本通过 response URL/status/method 明确归类，只容许命名故障场景的该接口 403，其他 HTTP、资源、控制台和页面错误均失败。
- 最终前端测试为 50 文件 / 97 项通过；`npm run build` 通过且无 chunk 告警；双尺寸全角色 Playwright 158/158（学生每视口 44、管理员每视口 34、访客登录每视口 1）。控制台错误、未捕获异常、非预期 HTTP 错误、横向溢出、按钮挤压、裸控件及未样式表格均为 0；命名权限拒绝态另有 4 个预期 403 响应（每视口 2 次调用）。
- 四份全局 CSS 为 47,560 B，较第 3 批减少 7,823 B；CSS/Vue 强制覆盖规则扫描为 0。临时截图已清理，`git diff --check` 通过。仅前端与文档改动，待创建第 4 个独立本地提交，暂不推送。

## 里程碑 M1 收口记录（2026-11-24）

- 完成施工任务书【里程碑 M1】全部 9 项原子任务（M1-T1 ~ M1-T9）落地与逐项单任务定向验证。
- 前端核心改动：
  - `M1-T1`：学生端导航收敛为五个一级入口（学习概览、知识图谱、AI 助教、练习与评测、实验与认知负荷），管理员保持教学总览、内容与题库中心、实验与评价中心三大工作台；
  - `M1-T2`：新增 `StudentLearningSections` 二级分段导航，通过 query 参数在练习与评测（刷题/自适应/错题/复习/每日计划）、实验与认知负荷（问答实验/认知负荷）下实现平滑子页面分段切换；
  - `M1-T3`：路由兼容性升级，保留 `/practice/adaptive`、`/practice/review` 等历史 URL 自动映射并高亮所属一级导航；强化角色守卫矩阵，学生与管理员未授权互斥阻断并正确定向；
  - `M1-T4`：管理工作台 Tab 与旧入口无缝映射，移除重复面包屑与冗余入口。
- 后端核心改动：
  - `M1-T5`：后端实验与学习接口双向互斥，管理员访问学生自适应练习、微课学习返回 403，学生访问管理员中心返回 403；新增 `RoleBoundaryMvcTest`；
  - `M1-T6`：管理工作流测试账号语义校准，在 `AdminStudyWorkflowTest` 中注入独立 ADMIN 账号（`id=3`），学生接口保持 `STUDENT` 身份，新增管理员访问学习进度 403 检查；
  - `M1-T7`：教学统计 SQL 护栏测试，新增 `TeachingDashboardMapperRoleTest` 反射校验个人指标 SQL 均已 join `sys_user.role='STUDENT'`；
  - `M1-T8`：评价统计 STUDENT 样本护栏测试，新增 `EvaluationMapperRoleTest` 反射校验评价统计与导出 SQL 均锁定 STUDENT 角色且公共 DTO 绝不泄露 userId；
  - `M1-T9`：实验分组派发学生身份护栏，在 `ExperimentTaskService` 将方法安全注解从 `isAuthenticated()` 收敛强化为 `hasRole('STUDENT')`。
- 门禁实测通过情况：
  - 前端全量测试：51 个测试文件，117 项测试全部通过；
  - 前端生产构建：`npm run build` 成功完成，0 chunk warning；
  - 后端 M1 核心测试集（RoleBoundaryMvcTest、AdminStudyWorkflowTest、TeachingDashboardMapperRoleTest、TeachingDashboardServiceTest、EvaluationMapperRoleTest、EvaluationServiceTest、ExperimentTaskServiceTest）：54 项全部通过；
  - 后端全量测试：learning-service（102 项通过）、ai-service（通过）、learning-gateway（5 项通过），三模块 BUILD SUCCESS；
  - 代码质量与规范：`git diff --check` 通过；全局 CSS 与 Vue 模板 `!important` 扫描结果为 0；
  - 施工任务书：`M1-T1` ~ `M1-T9` 全部勾选为 `[x]`。
- 严格遵循红线与纪律：未修改外部 Mecha-QA、Python Bridge、NebulaGraph 图空间与模型权重，未透出 RANKED 后台固定证据约束系统提示词，未删改或弱化既有测试。本地合并提交，暂不推送远程。

## 里程碑 M2 推进记录（第一/二批：M2-T1 ~ M2-T7，2026-11-24）

- 贯彻施工任务书【里程碑 M2】全站视觉美学重构与 CSS 净瘦身，采用分批 checkpoint 提交模式稳健推进。
- 第一批已锁定本地提交（`4fcded7`：`style(ui): establish css ownership and element-plus theme bridge (M2-T1..M2-T3)`）：
  - `M2-T1`：`styles.css` 成为壳层布局唯一 owner，合并 900px/620px 响应式壳选择器；
  - `M2-T2`：`main.ts` 按严格顺序引入 Element Plus 组件级样式；`styles-design-system.css` 完整补齐 `--el-*` 变量映射体系；原生 baseline 限制于 `:is(.app-shell, .login-page)`；`compliance-guard.test.ts` 扩展管理端与微课/评价 copy 守卫；
  - `M2-T3`：`styles-graph.css` 移出通用 spinner，添加 `.graph-page{min-width:0}`；新建 `GraphEvidenceDrawer.test.ts`（覆盖真实三元组证据、空提示及 disclosure 展开折叠）。
- 第二批完成并验证（`M2-T4` ~ `M2-T7`）：
  - `M2-T4`：学习域 CSS 重复与空态统一。将通用 `.empty-state`、`.loading-row`、`.empty-check` 以及 `@media (prefers-reduced-motion:reduce)` 迁入 `styles-design-system.css`；从 `styles-learning.css` 剥离非学习域通用反馈，使其纯粹内聚于 quiz/wrong/review/plan/recommend/experiment，单文件净瘦身 700 字节；
  - `M2-T5`：登录与学生总览视觉层级精修。`DashboardView.vue` 将“问问 AI 助教”调整为次级按钮样式（`button-outline`），保持唯一深色“继续上次学习”主行动点清晰；强化视图层级测试；
  - `M2-T6`：教学总览 KPI 与图表层级精修。`TeachingDashboardView.vue` KPI 指标严格按照 activeLearners / accuracy / completedReads / averageMastery 为主数，错题待复习呈现为“2 次”；补充 KPI 顺序与真实空态测试；
  - `M2-T7`：课程阅读与笔记单层工作台。`CourseView.vue` 目录支持粘顶滚动与移动端折叠，正文限宽 `--reading-width`（72ch），切节路由 hash 联动；新增 `CourseView.test.ts` 验证目录、正文宽度类、笔记初始折叠态及切节路由 hash。
- 门禁实测结果：
  - 定向测试：11 个测试文件，26 项测试全部通过（26 passed）；
  - 生产构建：`npm run build` 成功完成，0 错误，0 chunk warning；
  - 代码格式与规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 严格保持为 0；
  - 任务书勾选状态：`M2-T1` ~ `M2-T7` 已全部勾选为 `[x]`。

## 里程碑 M2 第三批推进记录（M2-T8 ~ M2-T11，2026-11-24）

- 完成施工任务书【里程碑 M2】第三批共 4 项原子任务落地与定向验证：
  - `M2-T8`：图谱及证据抽屉。`VisualizationViewport.vue` 工具栏 action 固定高 40px、间距对齐；证据抽屉使用单层 surface，三元组卡片采用浅底分行排布；`GraphView.vue` 图谱离线/异常时诚实降级并展示空状态，绝不捏造假节点；扩展 `GraphView.test.ts`；
  - `M2-T9`：Three.js 与先修路径细节。`ThreeGraphCanvas.vue` 保持透明背景、阻尼拖动与生命周期注销；`PrerequisitePathPanel.vue` 连接线使用 `border-soft`，四类节点状态（已掌握/学习中/下一步/阻塞）浅底深字区分，当前目标增加非颜色星标与徽标指示，支持 320px 窄屏适配；扩展 `PrerequisitePathPanel.test.ts`；
  - `M2-T10`：Tutor 对话工作台布局。桌面保持会话列+消息列流式布局，策略说明采用原生 `<details>` 折叠收纳且徽标实时联动当前模式；会话列定高内部滚动；输入区预填实体上下文但不自动发送请求；扩展 `TutorView.test.ts` 覆盖会话操作、对比模式、分层提示与快速提问填词；
  - `M2-T11`：Tutor Answer/Mode/Markdown 子组件。`TutorModeSelector.vue` 模式切换按钮最小高度保持 44px 以上，对比模式显式样式区分；`TutorAnswerCard.vue` 证据三元组主体/谓词/客体网格对齐，严格保持 `RANKED` 模式不暴露后台系统提示词正文；`MarkdownContent.vue` 保持 HTML 转义不执行，提供复制代码键盘操作与失败回馈。
- 门禁实测结果：
  - 本批定向测试与合规守卫：11 个测试文件，30 项测试全部通过（30 passed）；
  - 生产构建：`npm run build` 成功完成，0 错误，0 chunk warning，`graph-three` 与 `graph-g6` chunk 分包清晰；
  - 代码规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 扫描结果为 0；
  - 任务书勾选状态：`M2-T8` ~ `M2-T11` 全部勾选为 `[x]`。

## 里程碑 M2 第四批推进记录（M2-T12 ~ M2-T15，2026-11-24）

- 完成施工任务书【里程碑 M2】第四批共 4 项原子任务落地与定向验证：
  - `M2-T12`：课程练习与自适应练习。题干字号统一调整为 18px，选项整行可点（高 48px），选项选中/正确/错误状态均提供文字+图标双编码（正确 Check、错误 CircleX），判题后保持高对比度（opacity 为 1）；提交前绝不泄露正确答案；扩展 `PracticeQuestionCard.test.ts`；
  - `M2-T13`：错题本与间隔复习。错题列表搜索在统一工具条流中，行内容题干、错误次数、状态、定向复习和已掌握动作分列；`ReviewView.vue` 保持单题聚焦，选项补充错误图标双编码，在学生提交复习前绝不泄露正确答案与解析；暂停/恢复/评分 requestKey 保持业务兼容；
  - `M2-T14`：学习计划与规则推荐。学习计划预算/筛选工具条与任务列表排布规范，complete/skip 仅在 PENDING 状态可操作；`RecommendationsView.vue` 推荐理由完整换行不截断，严格使用“基于掌握度、错题与先修关系的可解释规则推荐”合规措辞，不出现“机器学习”“预测掌握度”；扩展 `RecommendationsView.test.ts`；
  - `M2-T15`：报告与发布微课阅读。学习报告严格按 KPI→活动趋势→章节/知识点表格顺序呈现，数据统一使用 tabular-nums，导出 CSV 为唯一深色主按钮；微课页面 Markdown 文本限宽 72ch 与 1.7 行高，关键证据三元组与常见错因采用浅底卡片分组。
- 门禁实测结果：
  - 本批定向测试与合规守卫：10 个测试文件，25 项测试全部通过（25 passed）；
  - 生产构建：`npm run build` 成功完成，0 错误，0 chunk warning；
  - 代码规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 扫描结果为 0；
  - 任务书勾选状态：`M2-T12` ~ `M2-T15` 全部勾选为 `[x]`。

## 里程碑 M2 第五批推进记录（M2-T16 ~ M2-T19，2026-11-24）

- 完成施工任务书【里程碑 M2】第五批共 4 项原子任务落地与定向验证：
  - `M2-T16`：课程与基础题库管理视图。`AdminCoursePanel.vue` 编辑表单与课程列表网格设为 `repeat(2, minmax(0, 1fr))`，内容贴顶对齐，消除固定高容器；`AdminView.vue` 接收可选 `embedded` prop 并传给 `SectionHeading :embedded`，使其在内容中心中渲染为嵌入态 H2，而在 standalone 路由中保持 H1；
  - `M2-T17`：错因诊断与版本题库视图。`AdminDiagnosisView.vue` 工具栏采用弹性流布局，`SectionHeading` 响应 `embedded` prop；`QuestionBankView.vue` 接收 `embedded` prop 并切换 H1/H2 标题，题库导入 JSON 编辑区设置内部滚动，文件上传选择器支持键盘聚焦导航；
  - `M2-T18`：微课与实验任务管理员。`MicroLessonAdminView.vue` 工具栏、数据源及草稿记录垂直间距规范为 8/16/24 spacing，草稿列表采用单层 surface，各条草稿记录以 divider 分隔，移除白卡套白卡；`MicroLessonAdminView.vue` 与 `ExperimentTaskAdminView.vue` 接收 `embedded` prop 并将主标题降级为 H2；扩展两个组件的单元测试；
  - `M2-T19`：学生评估向导视觉与任务入口。`EvaluationView.vue` 新增 6 阶段评估向导视觉 stepper（知情说明→前测→任务/计时→后测→Paas→延后测验），不可达步骤视觉置灰并标明“待开始评估”或“待解锁”；Paas 九点心理努力评分保持横排等宽/窄屏 3 列、每格 >= 48px，选中后展示编号与锚点文字辅助；`ExperimentTasksView.vue` 任务指定问题仅取自 assigned DTO，绝不暴露管理员列表或身份；文案严格剔除采集生理信号或先验降低认知负荷的学术偏颇措辞；扩展单元测试。
- 门禁实测结果：
  - 本批定向测试与合规守卫：9 个测试文件，29 项测试全部通过（29 passed）；
  - 生产构建：`npm run build` 成功完成，0 错误，0 chunk warning；
  - 代码规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 扫描结果为 0；四份全局 CSS 字节数完全保持稳定（总计 57,983 B）；
  - 任务书勾选状态：`M2-T16` ~ `M2-T19` 全部勾选为 `[x]`。

## 里程碑 M2 终局收口记录（M2-T20 ~ M2-T23 与 M2 完整收口门禁，2026-11-24）

- 完成施工任务书【里程碑 M2】终局批次 4 项原子任务落地与全量门禁验收：
  - `M2-T20`：管理统计表与匿名导出视图。`EvaluationAdminView.vue` 添加语义 `<caption>`、表头 `scope="col"`、数据行 `scope="row"`，所有统计指标启用 tabular-nums；小屏横向滚动区域添加 `tabindex="0"` 和 `aria-label`；严格保持去标识化展示与匿名 CSV 导出，绝不泄露学生姓名、学号或网络标识；扩展 `EvaluationAdminView.test.ts`；
  - `M2-T21`：实验结果网格和结果历史。`ExperimentResultGrid.vue` 保持 CSS Subgrid 4 直接子元素结构，严格保持 `result.mode !== 'RANKED' && result.resultKey !== 'RANKED'` 隐藏后台提示词正文，失败实验卡片诚实展示错误原因与耗时，严禁渲染虚假评分；`ExperimentsView.vue` 采用 run/summary/history 语义选项卡与首屏流式布局；扩展 `ExperimentResultGrid.test.ts` 与 `ExperimentsView.test.ts`；
  - `M2-T22`：两个管理员工作台密度与可访问性。`AdminContentCenterView.vue` 与 `AdminExperimentCenterView.vue` 统一标题层级（单个 H1，子视图 H2），采用浅底分组表面消除白卡套白卡，Active Tab 与路由保持同步并在视口内居中；扩展 `AdminCentersView.test.ts` 与 `AppRoleNavigation.test.ts`；
  - `M2-T23`：AST 级幽灵类名验收工具。新增 `frontend/scripts/scan-vue-classes.mjs`，依赖 `@vue/compiler-sfc`、`@babel/parser`、`postcss` 与 `css-tree` 提取全仓 41 个 Vue SFC 模板类名并与全局/局部 CSS 选择器比对；排查并修复全仓 14 处真实缺失类名与冗余幽灵类，达到 **0 missing classes**；`tests/design-system-contract.test.ts` 扩展 AST 检查集成断言。
- 【里程碑 M2 完整收口门禁】实测结果：
  - AST 幽灵类名扫描：`node scripts/scan-vue-classes.mjs --check` 检查 41 个 SFC，0 missing classes，0 dynamicUnknown，0 allowlisted，通过；
  - 全量前端测试：`npm test`（53 个测试文件，137 项测试全绿，137 passed），通过；
  - 生产构建：`npm run build` 成功完成，0 error，0 chunk warning，分包清晰；
  - 真实运行态视觉巡检：`node scripts/authenticated-ui-smoke.mjs` 覆盖双角色/访客 24 条路由共 158 个场景，158/158 零失败，巡检临时目录已彻底清理；
  - 样式质量与规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 严格为 0；四份全局 CSS 最终大小为 58,263 B（`styles-design-system.css` 28,734 B、`styles.css` 14,843 B、`styles-graph.css` 3,297 B、`styles-learning.css` 11,389 B）；
  - 任务书勾选状态：【里程碑 M2】全量 23 项原子任务（`M2-T1` ~ `M2-T23`）已全部标记为 `[x]`！

## 里程碑 M3 第一批推进记录（M3-T1 ~ M3-T3，2026-11-24）

- 完成施工任务书【里程碑 M3】第一批共 3 项原子任务落地与定向验证：
  - `M3-T1`：V16 为实验组持久化顺序。新增 `V16__experiment_group_task_order.sql` 为 `experiment_group` 添加 nullable `task_order VARCHAR(3)` 字段；更新 `ExperimentGroupEntity.java` 实体；新建 `ExperimentTaskOrderMigrationTest.java` 验证从 V14 基线经由 V15/V16 迁移后旧组数据保持 NULL、新列可读写 `A→B`/`B→A`；
  - `M3-T2`：Assignment DTO 返回服务器顺序。`ExperimentAssignmentMapper.findForUser` 联查 `experiment_group` 并提取 `g.task_order AS taskOrder`；从学生 DTO `StudentAssignmentView` 和 SQL projection 中彻底删除 `userId` 与 `referenceAnswer`，断言学生投影绝不暴露真实答案或他人身份；扩展 `ExperimentTaskServiceTest.java`；
  - `M3-T3`：管理端组读取与派发原子性。`ExperimentTaskController.java` 新增 ADMIN-only `GET /api/admin/experiment-tasks/{id}/groups`；`addGroup` 严格校验 `taskOrder` 必须为 `'A→B'` 或 `'B→A'`（非法或空返回 400）；`assign` 实现 1–500 正整数校验、重复 ID 拦截、task/group 归属校验及全部用户存在且为 STUDENT 的预校验，任一非法整批 0 写入，全量合法使用 `INSERT IGNORE` 幂等派发；扩展 `ExperimentTaskServiceTest.java` 覆盖 10 项单元测试场景。
- 门禁实测结果：
  - 后端定向与全量测试：`mvn -f backend/pom.xml -pl learning-service test` 152 项测试全绿通过（152 passed）；
  - 前端契约与合规测试：`tests/design-system-contract.test.ts` 与 `tests/compliance-guard.test.ts` 全部通过（11 passed）；
  - 样式与代码规范：`scan-vue-classes.mjs --check` 0 missing classes；`!important` 扫描结果为 0；`git diff --check` 通过；
  - 任务书勾选状态：`M3-T1` ~ `M3-T3` 已全部标记为 `[x]`。

## 里程碑 M3 第二批推进记录（M3-T4 ~ M3-T6，2026-11-24）

- 完成施工任务书【里程碑 M3】第二批共 3 项原子任务落地与定向验证：
  - `M3-T4`：管理端分组/顺序与学生 ID 派发 UI。`ExperimentTaskAdminView.vue` 展示各任务关联的真实实验组列表及其 `taskOrder` 徽标；新增实验组表单必选 `A→B` / `B→A` 顺序，明示其为预设实验协议步骤；学生 ID 派发支持 1–500 正整数逗号/换行输入解析与重复校验，二次确认弹窗明示目标任务/组名/顺序/总人数，取消 0 请求，400 失败保留原输入；扩展 `ExperimentTaskAdminView.test.ts`（7 项测试全绿）；
  - `M3-T5`：指派学生实验的服务端 Rubric 与答案隔离。`ExperimentTaskService.java` 新增内部 `AssignedRunSpec` 及 `getAssignedRunSpec(userId, taskId)` 严格校验任务归属与 OPEN 状态；`AiExperimentController.java` 对学生请求以 taskId 为准，彻底忽略客户端伪造的 question/rubric，并在返回结果中脱敏剔除 `referenceAnswer` 与 `expectedEntities`；`GET /api/experiments`、导出与评分端点严格限制为 ADMIN-only；新建 `AiExperimentControllerTest.java` 并更新 `AiExperimentResponseGuardTest.java` 与 `ExperimentExportTest.java`；
  - `M3-T6`：学生分配任务受限实验运行页。`router.ts` 新增 STUDENT-only `/experiment-run` 指向 `ExperimentsView`（`studentTaskMode=true`），`EvaluationView.vue` 任务链接指向 `/experiment-run` 并保留 `taskId` 与 `assignmentId`；`ExperimentsView.vue` 学生模式下通过 `experimentAssignments` 获取当前学生分配任务并只读展示题干，彻底隐藏参考答案、期望实体、实验方案、消融选项、历史/统计 tabs、导出按钮与人工评分；学生点击运行仅向后端发送 `{ taskId }`，失败照实呈现并允许重试；更新 `EvaluationView.test.ts` 与 `ExperimentsView.test.ts`（13 项测试全绿）。
- 门禁实测结果：
  - 后端全量测试：`mvn -f backend/pom.xml -pl learning-service test` 157 项测试全绿通过（157 passed，0 failed，0 error）；
  - 前端定向与契约测试：`EvaluationView.test.ts`（4/4）、`ExperimentsView.test.ts`（9/9）、`ExperimentTaskAdminView.test.ts`（7/7）、`design-system-contract.test.ts`（7/7）、`compliance-guard.test.ts`（4/4）全量通过；
  - 前端 AST 类名检查：`node scripts/scan-vue-classes.mjs --check` 扫描 48 个 SFC 模板（1078 处类名），0 missing classes；
  - 前端生产构建：`npm run build` 成功完成，0 error，0 chunk warning，分包清晰；
  - 样式与代码规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 扫描严格为 0；
  - 任务书勾选状态：`M3-T4` ~ `M3-T6` 全部勾选为 `[x]`。

## 里程碑 M3 第三批推进记录（M3-T7 ~ M3-T10，2026-11-24）

- 完成施工任务书【里程碑 M3】第三批共 4 项原子任务落地与定向验证：
  - `M3-T7`：评估顺序以 assignment group 为权威。`ExperimentAssignmentMapper.java` 新增 `findDetailForUser(assignmentId, userId)`，按 assignmentId+userId 联查 group/task 返回 order/status；`EvaluationService.start` 对 assignment-linked session 确立 server order 为唯一权威，客户端篡改拒绝 400，非 OPEN 任务、已完成 assignment 或 legacy NULL 顺序拒绝 409，未分配 session 保持客户端指定顺序；扩展 `EvaluationServiceTest.java`；
  - `M3-T8`：服务端权威用时。不改 schema/controller，客户端 `elapsedSeconds` 保持必传契约但 service 完成时忽略其值；assignment-linked 会话以 `experiment_assignment.started_at` 为起点，未关联会话以 `learning_evaluation_session.started_at` 为起点，通过 `Duration.between` 严格计算 1–86400 秒权威用时，缺起点或越界拒绝 400；扩展 `EvaluationServiceTest.java`；
  - `M3-T9`：问答运行不得提前完成实验分配。`AiExperimentController.java` 彻底移除实验运行成功后调用 `completeRun` 的提前结单副作用；`bindRun` 仅将任务从 ASSIGNED 推进至 IN_PROGRESS；任意实验 run success/failure 都不触发 assignment 完成；更新 `ExperimentTaskServiceTest.java` 并扩展 `AiExperimentControllerTest.java`；
  - `M3-T10`：提交评估后才完成 assignment。`EvaluationMapper.java` 新增 owner-scoped `hasMeasurement(userId, sessionId, phase)` 与 `listOwnedPhaseStatuses(userId)`；`EvaluationService.mine` 以两次查询组装 `SessionView.completedPhases`，杜绝跨用户数据污染；assignment-linked 评估完成必须严格满足 PRE + POST + 1–9 心理努力评分 + 同一 owner assignment 持久化成功 run，缺条件拒绝 409，全部通过在同一事务内完成会话并调用 `taskService.completeRun(userId, assignmentId, true)`；新建 `EvaluationMapperProgressIntegrationTest.java`（H2 MySQL mode，2/2 passed）并扩展 `EvaluationServiceTest.java`。
- 门禁实测结果：
  - 本批组合定向测试：`EvaluationServiceTest`（15/15）、`EvaluationMapperProgressIntegrationTest`（2/2）、`EvaluationMapperRoleTest`（4/4）、`ExperimentTaskServiceTest`（10/10）、`AiExperimentControllerTest`（5/5）、`ComplianceGuardTest`（3/3）、`RoleBoundaryMvcTest`（6/6）共 45 项全部通过（45 passed，0 failed）；
  - 后端全量测试：`mvn -f backend/pom.xml -pl learning-service test` 168 项测试全绿通过（168 passed，0 failed，0 error）；
  - 前端契约与 AST 类名检查：`design-system-contract.test.ts` 与 `compliance-guard.test.ts` 全部通过（11 passed）；`scan-vue-classes.mjs --check` 0 missing classes；本批未改动前端代码；
  - 样式与代码规范：`git diff --check` 通过；全仓 CSS/Vue 中 `!important` 扫描严格为 0；
  - 任务书勾选状态：`M3-T7` ~ `M3-T10` 全部勾选为 `[x]`。

## 里程碑 M3 第四批推进记录（M3-T11 ~ M3-T14，2026-11-24）

- 完成施工任务书【里程碑 M3】第四批共 4 项原子任务落地与定向验证：
  - `M3-T11`：服务端固定实验案例目录。新建 `FixedExperimentSuite.java` 静态内置 V4 seed 8 个基准测试案例（逐字匹配题干、来源小节与知识点），绝不包含答案/解析/rubric/prompt 等敏感属性；新建 `FixedExperimentSuiteController.java` 暴露 ADMIN-only `GET /api/admin/experiments/fixed-suite`；新建 `FixedExperimentSuiteTest.java` 覆盖 8 个 case 逐字校验、非敏感属性断言、ADMIN 200 与 STUDENT 403 权限边界校验（10 项测试全绿）；
  - `M3-T12`：前端加载并选择固定实验案例。`frontend/src/api/types.ts` 新增 `FixedExperimentCase` 与 `FixedExperimentSuite` 类型，`frontend/src/api/experiment.ts` 导出 `getFixedExperimentSuite`；`ExperimentsView.vue` 管理端挂载时载入 8 个 manifest cases，默认全选，支持全选/清空/单选，展示 caseId、sourceSection、knowledgePoint 与 question（纯只读文本，绝无答案/参考答案框），支持将题目填入单题输入框；接口异常时给出明确错误提示与“重试加载”按钮；学生受限模式（`studentTaskMode`）严格隐藏案例目录；
  - `M3-T13`：固定案例串行批量运行。`ExperimentsView.vue` 支持对选中的固定案例进行串行批量运行，依次调用 `/api/experiments/run`，请求仅发 question，referenceAnswer 与 expectedEntities 留空，未生成 reference 指标；提供实时进度指示（当前索引、耗时、成功数、失败数）；失败项诚实标记并保留错误信息，失败继续执行不阻塞后续案例；支持中途安全取消（保留已完成项）与仅重试失败项；已成功项不重复执行；
  - `M3-T14`：批量结果 UTF-8 CSV/JSON 导出。`frontend/src/domain/experimentExport.ts` 为导出结果增加 `suiteVersion`、`caseId`、`sourceSection`、`batchId`、`batchStatus` 扩展字段；CSV 导出严格带 UTF-8 BOM（`\uFEFF`）与 CRLF 换行；JSON 导出支持白名单字段重建和可选 `batch` 汇总元数据，彻底剥离学生 PII、参考答案与后台系统提示词正文；扩展 `experimentExport.test.ts` 覆盖 BOM、白名单脱敏、失败行空值处理等测试。
- 门禁实测结果：
  - 后端全量测试：`mvn -f backend/pom.xml -pl learning-service -am test` 172 项测试全部通过（172 passed，0 failures，0 errors）；
  - 前端全量测试：`npx vitest run` 53 个测试文件、156 项测试全部通过（156 passed，0 failures）；
  - 前端 AST 类名检查：`node scripts/scan-vue-classes.mjs --check` 扫描 48 个 SFC 模板（1119 处类名使用），0 missing classes；
  - 前端生产构建：`npm run build` 成功完成，0 error，0 chunk warning；清理了 `ExperimentsView.vue` 中重复的 `<style scoped>` 块，文件体积减少近半；
  - 样式与代码规范：`git diff --check` 通过，0 处空白错误；全仓 CSS/Vue 中 `!important` 严格为 0；
  - 任务书勾选状态：`M3-T11` ~ `M3-T14` 全部勾选为 `[x]`。

## 里程碑 M3 第五批推进记录（M3-T15 ~ M3-T18，2026-11-24）

- 完成施工任务书【里程碑 M3】第五批共 4 项原子任务落地与定向验证：
  - `M3-T15`：学生领取任务读取真实分组顺序。`frontend/src/views/ExperimentTasksView.vue` 严格以服务端返回的 `taskOrder` 为唯一权威呈现实验顺序；若为 legacy NULL 则提示“顺序未记录”并禁用评估入口，不默认假设 A→B；移除开始前提前触发的 `POST /start`，点击直接携带 `taskId` 与 `assignmentId` 导航至 `/evaluation`；扩展 `ExperimentTasksView.test.ts`（3 项测试全绿）；
  - `M3-T16`：评估分步向导状态机。`frontend/src/views/EvaluationView.vue` 完整实现 6 步严格状态机：`consent` → `PRE` → `assigned run` → `POST` → `Paas 1–9` → `optional DELAYED`；知情同意前绝不预先创建评估会话；前测未保存前严格阻塞任务入口（`step-blocked`）和后测填写；未完成后测与 1–9 心理努力自评前严格阻断 final complete 提交；页面挂载自动根据服务端 `completedPhases` 恢复步骤，断言本地未提交数据不虚标 complete；接口异常保留当前步骤与输入并支持原位重试；扩展 `EvaluationView.test.ts`（6 项测试全绿）；
  - `M3-T17`：跨页学习上下文回链。`frontend/src/domain/learningContext.ts` 扩展 `updatedAt` 时间戳并保持对无 `updatedAt` 的旧本地缓存兼容；提供 `returnHref` 在缺失上下文时安全回退至 `/courses`，绝不调用无保护的 `history.back()`；增强 `frontend/src/components/LearningContextActions.vue` 呈现“课程→小节→知识点”面包屑路径与“返回此学习内容”链接，支持基于 `currentView` 进行当前目标智能去重；新建 `LearningContextActions.test.ts` 与更新 `learningContext.test.ts`（8 项测试全绿）；
  - `M3-T18`：Tutor 知识点上下文预填。`frontend/src/views/TutorView.vue` 对 point-only context 调用 `knowledgePoints(courseId)` 精准匹配知识点名称并预填入输入框，绝不自动触发 submit 发送；`route.query.entity` 优先且不覆盖用户已有输入；未知 point ID、接口失败或加载中不编造虚假名称；quick prompts 自动联动解析名称；`SectionHeading` 集成 `LearningContextActions`；扩展 `TutorView.test.ts` 覆盖 exact match、unknown ID、API failure、editable prompt 等场景（8 项测试全绿）。
- 门禁实测结果：
  - 本批关联测试：`ExperimentTasksView.test.ts`（3/3）、`EvaluationView.test.ts`（6/6）、`learningContext.test.ts`（4/4）、`LearningContextActions.test.ts`（4/4）、`TutorView.test.ts`（8/8）共 25 项测试全部通过；
  - 前端全量测试：`npx vitest run` 54 个测试文件、168 项测试全部通过（168 passed，0 failures）；
  - 前端 AST 类名检查：`node scripts/scan-vue-classes.mjs --check` 扫描 48 个 SFC 模板（1134 处类名使用），0 missing classes（100% 匹配）；
  - 前端生产构建：`npm run build` 成功完成，0 error，0 chunk warning，类型检查通过；
  - 样式与代码规范：`git diff --check` 通过，0 处空白错误；全仓 CSS/Vue 中 `!important` 严格为 0；
  - 任务书勾选状态：`M3-T15` ~ `M3-T18` 全部勾选为 `[x]`。

## 里程碑 M3 第六批推进记录（M3-T19 ~ M3-T21，2026-11-24）

- 完成施工任务书【里程碑 M3】第六批共 3 项原子任务落地与双端定向验证：
  - `M3-T19`：当前账户修改密码与刷新令牌撤销。`AuthController.java` 暴露 authenticated `PATCH /api/auth/password`，固定请求体 `{currentPassword, newPassword}`，严格由安全主体解析当前用户；`AuthService.java` 实现新密码校验（至少 8 个 Unicode code points、UTF-8 编码 bytes `<=72`、空白拒绝），校验旧密码 BCrypt 匹配（不匹配返回 401）；事务内 BCrypt 更新并调用 `RefreshTokenMapper.revokeAllActiveByUserId` 撤销该用户所有尚有效的 refresh token（仅更新 `revoked_at`，不返回任何 token/hash），成功返回 204；扩展 `AuthApiIntegrationTest.java` 覆盖未认证 401、错当前密码 401、新密码规则 400、本人所有有效 refresh token 被撤销、其他用户 refresh token 保持有效、新旧密码登录状态机闭环（10 项集成测试全绿）；
  - `M3-T20`：前端修改密码安全对话框。`frontend/src/api/auth.ts` 导出 `changePassword`；新建 `ChangePasswordDialog.vue` 对话框，包含当前密码、新密码、确认密码，校验空白、密码一致性与客户端 Unicode 长度 `>=8`，提交失败不回显密码、清空当前旧密码且保留新密码；成功后彻底清理 4 个 localStorage 本地凭据（`slp-access-token`, `slp-refresh-token`, `slp-user-name`, `slp-user-role`），调用 `resetSession` 与 `resetLearningMetrics` 并路由重定向至 `/login`；`App.vue` 用户菜单集成“修改密码”弹窗入口与下拉面板；新建 `ChangePasswordDialog.test.ts`（6 项测试全绿）；
  - `M3-T21`：Refresh 请求 Single-flight 回归。`frontend/src/api/http.ts` 完善 `clearSession` 同步清除 `slp-user-role` 并安全处理测试环境跳转；扩展 `frontend/src/api/client.test.ts` 增加并发 deferred adapter 回归测试，断言 5 个并发请求同时收到 401 时仅发出唯一次 `/api/auth/refresh` 请求，成功后每个原请求均使用新 token 恰好重放 1 次；refresh 失败时一次性清理本地会话并拒绝所有等待中的请求；重试后依然 401 停止重试，杜绝死循环（8 项测试全绿）。
- 门禁实测结果：
  - 后端全量测试：`mvn -f backend/pom.xml -pl learning-service test` 175 项测试全绿通过（175 passed，0 failures，0 errors）；
  - 前端全量测试：`npx vitest run` 55 个测试文件、177 项测试全绿通过（177 passed，0 failures）；
  - 前端设计系统契约与安全合规守卫：`design-system-contract.test.ts` 与 `compliance-guard.test.ts` 全部通过（11 passed）；
  - 前端 AST 类名检查：`node scripts/scan-vue-classes.mjs --check` 扫描 49 个 SFC 模板（1155 处类名使用），0 missing classes（100% 匹配）；
  - 前端生产构建：`npm run build` 成功完成，0 error，0 chunk warning，类型检查通过；
  - 样式与代码规范：`git diff --check` 通过，0 处空白错误；全仓 CSS/Vue 中 `!important` 严格为 0；
  - 任务书勾选状态：`M3-T19` ~ `M3-T21` 全部标记为 `[x]`。

## 里程碑 M3 终局推进与收口门禁记录（M3-T22 ~ M3-T25 与 M3 收口，2026-11-24）

- 完成施工任务书【里程碑 M3】最后 4 项原子任务与 M3 完整收口门禁：
  - `M3-T22`：未保存表单离开确认原语。`frontend/src/composables/useUnsavedChanges.ts` 实现 `useUnsavedChanges` 和 `useFormBaseline`，支持浏览器同步 `beforeunload`（纯同步 preventDefault/returnValue 阻断）、Vue Router 路由切换拦截（兼顾顶级路由页面与嵌入式 Tab 组件）、以及手动 `confirmIfDirty`，离开时异步确认，取消即终止路由跳转；保存成功更新 baseline；新建 `useUnsavedChanges.test.ts`（6 守护测试全绿）；
  - `M3-T23`：Admin 课程与错因诊断表单 dirty guard。`AdminView.vue` 对课程与题目草稿做深度基线比较，new/edit/save/reset 均更新 baseline；`AdminDiagnosisView.vue` 对错因配置草稿做基线对比，改变课程/题目若 dirty 弹出确认，取消则恢复 select 原值并保留草稿；扩展 `AdminCourseViews.test.ts` 与 `AdminDiagnosisView.test.ts`；
  - `M3-T24`：题库导入 dirty guard。`QuestionBankView.vue` 引入 `useFormBaseline` 与 `useUnsavedChanges`，对 `versionName/sourceFilename/questionsJson` 深度比较，创建/导入成功更新 baseline，失败保留 dirty 与 payload；扩展 `QuestionBankView.test.ts`（4 项测试全绿）；
  - `M3-T25`：ExperimentTask draft dirty guard。`ExperimentTaskAdminView.vue` 引入防丢守卫，对 `title/question/description/referenceAnswer` 相比空 baseline 进行 dirty 判定，创建成功清空并重置 baseline，失败保留输入与 dirty；`OPEN/CLOSED` 沿用状态二次确认且不触发草稿守卫；扩展 `ExperimentTaskAdminView.test.ts`（9 项测试全绿）。
- 【里程碑 M3 完整收口门禁实测结果】：
  - 前端专项相关测试：`npx vitest run src/views/ExperimentsView.test.ts ...` 共 12 个测试文件、78 项测试 100% 通过（78 passed）；
  - 前端全量测试：`npm test` 56 个测试文件、189 项测试全部通过（189 passed，0 failure）；
  - AST 幽灵类名扫描：`node scripts/scan-vue-classes.mjs --check` 扫描 49 个 SFC、1155 处类名使用，0 missing classes（100% 匹配）；
  - 前端生产构建：`npm run build` 成功完成，0 error，0 chunk warning；
  - 后端 M3 专项集成测试：`mvn -f backend/pom.xml -pl learning-service -am ...` 44 项测试全部通过（44 passed，0 failure，0 error）；
  - 后端三模块全量回归测试：`mvn -f backend/pom.xml test` 全部通过（BUILD SUCCESS，总计 201 个测试）：
    - `learning-service`: 94 tests, 0 failures, 0 errors, 0 skipped
    - `ai-service`: 102 tests, 0 failures, 0 errors, 0 skipped
    - `learning-gateway`: 5 tests, 0 failures, 0 errors, 0 skipped
  - 运行态视觉巡检：`node scripts/authenticated-ui-smoke.mjs` 覆盖全部角色场景，158/158 零失败，巡检临时目录 `.ui-visual-review` 已彻底清理；
  - 代码规范与合规：`git diff --check` 通过（0 处空白错误）；全仓 CSS/Vue 中 `!important` 严格为 0；
  - 任务书勾选状态：【里程碑 M3】全量 25 项原子任务（`M3-T1` ~ `M3-T25`）已全部标记为 `[x]`！

## 里程碑 M4：文档对齐与终版验收完成记录（2026-11-24）

- **前序 HEAD**：`a33b1d817e2ea74bb49ca2b40fcd12a831d1f5bb`（M3 完整收口提交）；
- **完成任务项**：
  - `M4-T1`：README 与 API 合同对齐。同步更新 `README.md` 与 `docs/api.md`，对齐学生端 5 大核心模块与管理端 3 大工作台中心路由体系；增加 `PATCH /auth/password`、`GET /admin/experiments/fixed-suite`（ADMIN-only，仅暴露 8 个固定案例元数据，无标准答案）、V16 组间评估顺序字段与向导状态机闭环；末尾声明 V16 为终版架构，不存在 V17 迁移；
  - `M4-T2`：UI 设计说明与答辩剧本对齐。`docs/ui-design.md` 记录四份 CSS 职责与精确体积、表单防丢离开确认、修改密码弹窗、固定案例目录与纯浏览器批次队列、评估向导流转及 170/170 视觉基线；`docs/答辩现场演示剧本与故障应急清单.md` 对齐 Canonical 路由点击路径与应急处置方案，严格锁定学术红线；
  - `M4-T3`：测试报告与工程验收报告同步。`docs/test-report.md` 与 `docs/毕业设计工程验收报告.md` 追加 2026-11-24 终版验收章节，严格填写真实实测数据（后端 282 项、前端 189 项、Smoke 170 场景、四 CSS 58,955 B），明确区分 API fixture smoke 运行态与 real backend integration，未在本地执行的真实独立 MySQL/外部二进制工具标记为 `not run`；
  - `M4-T4`：Continuation ledger 与 smoke matrix 锁定。更新本台账，锁定 `frontend/scripts/authenticated-ui-smoke.mjs`（170 场景矩阵）、`frontend/tests/design-system-contract.test.ts` 契约测试，完成所有 61 项原子任务勾选。
- **全量门禁实测数据锁定（重点纠偏与核对）**：
  - **Java 后端三模块测试**（OpenJDK 21）：总计 **282/282 全部通过**（纠偏上一轮构建日志截断导致的误读）：
    - `learning-service`: **175** tests, 0 failures, 0 errors, 0 skipped
    - `ai-service`: **102** tests, 0 failures, 0 errors, 0 skipped
    - `learning-gateway`: **5** tests, 0 failures, 0 errors, 0 skipped
  - **前端自动化测试**（Vitest）：**56 个测试文件、189 项测试全部通过**（189 passed，0 failures，0 errors）；
  - **前端生产分包构建**：`built in 10.59s`，**0 error，0 chunk warning**；
  - **AST 幽灵类名扫描**：49 个 SFC 视图组件，1,155 处模板类名引用，**0 missing classes（100% 匹配）**；
  - **双角色运行态视觉巡检（Smoke Matrix）**：
    - 脚本：`frontend/scripts/authenticated-ui-smoke.mjs`
    - 视口覆盖：桌面 `1440×900` 与便携笔记本 `1280×800`
    - 路由与场景覆盖：29 条页面路由 × 双角色 + 4 个新增专项场景（受限实验运行参考答案隔离、A→B 顺序展示、未保存草稿离开拦截、密码修改对话框校验）
    - 实测结果：**170/170 场景 100% 通过（85 student + 85 admin）**，0 控制台错误，0 页面异常，0 水平滚动条溢出，巡检生成的临时截图目录 `.ui-visual-review` 已彻底清理；
  - **全局四份 CSS 体系与代码卫生**：
    - `styles-design-system.css`: 28,734 B (0 `!important`)
    - `styles.css`: 15,535 B (0 `!important`)
    - `styles-learning.css`: 11,389 B (0 `!important`)
    - `styles-graph.css`: 3,297 B (0 `!important`)
    - 四 CSS 合计 58,955 B，全仓 `!important` 严格为 **0**，退出码 0；
  - **Docker Compose 配置校验**：`docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet` 退出码 0，46 个环境变量插值完全合规；
  - **数据库迁移版本**：已应用 `V16__add_task_group_order.sql`；声明不存在 V17 迁移；
  - **学术合规与凭据自查**：合规守卫 4/4 通过；全仓无 RANKED 固定提示词泄露，无真实生产凭据泄露。
- **遗留风险与陈述边界**：
  - UI Smoke 巡检通过 Vite Preview 注入 Mock 响应断言前端排版与路由守卫，不替代全栈真实联调；
  - 正式毕业论文中的实验效果与认知负荷结论必须依托规范的实验流程、受试者样本与教师人工盲评，严禁将工程验收数据直接作为论文实验结论。
- **任务书完成度**：
  - 里程碑 M1（10 项）、M2（23 项）、M3（25 项）、M4（4 项）共 **61 项原子任务全部 100% 勾选为 `[x]`，全仓施工完美收官！**

## AI 学习助教界面产品化重构记录（2026-11-25）

- **产品目标与边界坚守**：
  - 面向日常学生高频学习场景重构 `/tutor` AI 学习助教界面，彻底剥离 `DIRECT` / `TRIPLES` / `RANKED` 三档位切换器、“策略说明”折叠区及多模式对比渲染；后端 Java 代码、外部 Mecha-QA、Python Bridge、NebulaGraph 图空间，以及实验模块（`ExperimentsView`、`/experiment-run`）的三档位对照与消融实验能力保持 100% 不受影响；
  - 前端静默锁定 `RANKED` 图谱增强模式请求既有流式接口（`/api/ai/ask/stream`），界面不暴露任何实验模式词与后台固定证据约束系统提示词正文，并兼容平滑渲染历史遗留不同模式对话正文与真实三元组证据（自动清理历史前缀）；
  - 严格保持服务异常时的诚实降级展示与重试入口，绝不伪造图谱证据或虚构回答。
- **核心界面与交互重构**：
  - **组件清理与更新**：确认全仓无其他页面引用后干净删除 `TutorModeSelector.vue`；重构 `TutorView.vue`、`TutorConversationList.vue`、`TutorMessageList.vue`、`TutorAnswerCard.vue`、`TutorComposer.vue` 及领域辅助工具 `domain/tutorChat.ts`；
  - **全视口双栏壳层与呼吸感精雕**：通过 `styles.css` 中的 `.app-shell:has(.tutor-page)` 锁定 `100dvh` 全画布贴合（去除工作台外框与多余边距）、将大页头与对话顶栏二合一为单一 `50px` 紧凑顶栏，并引入 `228px` 智能折叠侧栏策略（视口 `< 1360px` 或带上下文跳入默认折叠以释放宽阔对话画布，宽屏无参默认展开）；会话行采用单行省略标题与 hover/聚焦浮现的重命名/删除按钮；
  - **现代对话流、轻量欢迎卡片与引用胶囊**：无消息时居中展示简洁标题与去密度的 2×2 推荐卡片（点击填入不自动发送）；消息区居中限宽 `760px`，用户提问右对齐轻量气泡，助教回复采用去外框的纯净 Markdown 编辑排版；三元组证据默认折叠为“已参考 N 条课程图谱证据”引用来源胶囊，支持展开与一键跳转知识图谱；输入胶囊上方配备 20px 柔光渐隐遮罩与圆形“回到底部”按钮；分层学习提示平滑融合进对话流与输入胶囊中；
  - **底部悬浮胶囊输入区**：采用居中单层圆角胶囊、自动增高多行 `<textarea>`（`Enter` 发送、`Shift+Enter` 换行，严格检查 `event.isComposing`、`compositionstart/end` 与 `keyCode === 229` 防止中文输入法组合态误发送）、支持关闭的上下文标签与停止生成控制。
- **门禁与全量验收结果**：
  - **前端全量测试**（Vitest）：**56 个测试文件、196 项测试全部通过**（含 `TutorView.test.ts` 新增的 B1 智能折叠默认行为测试，以及 `TutorAnswerCard.test.ts`、`TutorComposer.test.ts`、`TutorConversationList.test.ts`、`TutorMessageList.test.ts`、`TutorHints.test.ts`、`compliance-guard.test.ts`、`design-system-contract.test.ts` 全绿）；
  - **AST 幽灵类名扫描**：`node scripts/scan-vue-classes.mjs --check` 扫描 48 个 Vue SFC、1,175 处模板类名引用，**0 missing classes（100% 匹配）**；
  - **全仓样式与代码规范**：全仓 CSS/Vue `!important` 扫描命中 **0**；`git diff --check` 零空白错误；四份全局 CSS 字节数：`styles-design-system.css` 28,734 B、`styles.css` 15,854 B（+319 B 视口锁及全画布贴合规则）、`styles-learning.css` 11,389 B、`styles-graph.css` 3,297 B，合计 **59,274 B**；
  - **前端生产构建**：`npm run build` 耗时 `2.11s`，**0 error、0 chunk warning**；
  - **Playwright 全路由视觉巡检**：`node scripts/authenticated-ui-smoke.mjs` 在 `1440×900` 与 `1280×800` 双桌面视口覆盖全路由与助教无模式、上下文跳入默认折叠、侧栏展开交互及默认折叠证据胶囊展开，实测 **170/170 场景全部通过**；巡检生成的临时目录 `.ui-visual-review` 已彻底清理。

### 导航精简与 `/tutor` 沉浸态自动收起优化记录（2026-11-25）

- **单行顶栏与子导航整合（方案 2）**：移除顶部 `.student-sections-strip` 二级条，将 `STUDENT_SECTIONS` 分组子导航整合至左侧主栏（展开态展示 `.nav-sublist` / `.nav-subitem`，保持 `.primary-nav .nav-item` 仍为 5 项），顶栏精简为单行并新增 `[data-testid="sidebar-collapse-toggle"]` 手动展开/收起按钮与 `学习空间 / 图谱与助教` 面包屑。
- **进入 `/tutor` 自动收起与悬浮子菜单**：进入 `/tutor` 自动开启 `.app-shell.is-sidebar-collapsed`（`72px` 图标轨）并隐藏左侧重复的 `.help-box`，离开 `/tutor` 自动恢复；收缩态悬停或聚焦主菜单图标通过 `<Teleport to="body">` 弹出 `[data-testid="sidebar-flyout-menu"]` 展示全部分组子页面。
- **无边框画布一体页头**：移除 `.tutor-topbar` 分割边框，升级为融合画布的 `.tutor-canvas-header`，并在 `TutorMessageList.vue` 空状态欢迎区承载唯一 `<h1>`（`AI 学习助教`）与引导卡片。
- **全套实测记录**：
  - `npx vitest run`：56 个测试文件、197 个测试用例全部通过（含 `AppRoleNavigation.test.ts` 与 `TutorMessageList.test.ts`、`design-system-contract.test.ts`、`compliance-guard.test.ts`）。
  - `node scripts/scan-vue-classes.mjs --check`：1189 处模板 class 全部匹配（0 个缺失 class）。
  - `npm run build`：Vite 生产构建耗时 `1.55s` 通过。
  - `node scripts/authenticated-ui-smoke.mjs`：170/170 全量视觉巡检通过（已目视确认 `1440×900` 与 `1280×800` 截图并清理 `.ui-visual-review`）。
  - 全局 CSS：`styles-design-system.css`（28,734 B）、`styles.css`（18,564 B）、`styles-learning.css`（11,389 B）、`styles-graph.css`（3,297 B），合计 **61,984 B**，`frontend/src/` 全仓 `!important` 为 `0`。

### 顶栏缩展按钮左移、同步可点击面包屑与对话级分步提示开关记录（2026-11-25）

- **顶栏收缩按钮左移**：`.topbar` 左侧 `padding` 收紧为 `12px`，使 `[data-testid="sidebar-collapse-toggle"]` 紧靠左侧导航分割线（移动端 `< 620px` 仍恢复对称间距），并增加细竖分隔线 `.topbar-divider`。
- **可点击同步三级面包屑**：在 `App.vue` 基于 `studentNavGroups`、`STUDENT_SECTIONS` 与 `adminItems` 同源推导三级导航路径（`学习空间 / 主菜单分组 / 当前页面 ▾`，管理员为 `管理空间 / 管理工作台 / 当前页面 ▾`），空间链接回首页、分组链接切分组入口、末级按钮 `[data-testid="breadcrumb-page-switcher"]` 弹出同分组页面菜单 `[data-testid="breadcrumb-menu"]` 实现一键切页（支持点击空白处、路由跳转及 `Escape` 自动关闭）。
- **AI 助教“分步提示”对话级开关**：将 `TutorComposer.vue` 原单次触发按钮改造为切换开关 `[data-testid="tutor-hint-toggle"]`（`role="switch"` + `:aria-checked`），`TutorView.vue` 按 `sessionId` 维度管理开关状态并同步 `localStorage`（`slp-tutor-step-hint-sessions`）；开启后当前对话所有提交提问均持续走 `/api/ai/tutor/hint` 分步引导并展示 `TutorMessageList.vue` 加载占位与重试支持，切换或新建对话独立隔离。
- **全套实测记录**：
  - `npx vitest run`：56 个测试文件、198 个测试用例全部通过（含 `AppRoleNavigation.test.ts`、`TutorComposer.test.ts`、`TutorHints.test.ts`、`TutorView.test.ts` 与 `design-system-contract.test.ts`）。
  - `node scripts/scan-vue-classes.mjs --check`：1209 处模板 class 全部匹配（0 个缺失 class）。
  - `npm run build`：Vite 生产构建耗时 `1.72s` 通过。
  - `node scripts/authenticated-ui-smoke.mjs`：170/170 全量视觉巡检通过（已目视核查 `/tutor`、`/dashboard` 与管理员 `/admin/content` 截图并清理 `.ui-visual-review`）。
  - 全局 CSS：`styles-design-system.css`（28,734 B）、`styles.css`（20,374 B）、`styles-learning.css`（11,389 B）、`styles-graph.css`（3,297 B），合计 **63,794 B**，`frontend/src/` 全仓 `!important` 为 `0`。

### AI 助教二/三级分步提示防重复展开 Bug 修复记录（2026-11-25）

- **缺陷成因**：同一轮问答点击展开第 2 级与第 3 级分步提示后，前序第 1 级/第 2 级提示下方的“展开第 2/3 级提示”触发按钮未根据本轮已展开状态隐去，且 `TutorView.vue` 的 `requestHint` 缺少同轮次已有层级校验，再次点击即在对话尾部重复追加。
- **修复实现**：
  - 在 `frontend/src/domain/tutorChat.ts` 新增 `expandedHintLevelsInTurn` 与 `hasHintLevelInLatestTurn`，以 `USER` 消息界定当前提问轮次并计算已展开提示层级集合；
  - 在 `frontend/src/components/TutorMessageList.vue` 隐去同轮次已展开下一级的“展开第 N 级提示”按钮（后续新提问轮次保持独立不受影响），当本轮已生成第 1 级提示时同步禁用普通回答卡片底部“分步提示”按钮，并透传消息索引 `sourceIndex`；
  - 在 `frontend/src/views/TutorView.vue` `requestHint` 入口补充双重幂等拦截，杜绝并发或手动调用导致同级提示重复追加。
- **验证结果**：
  - `npx vitest run`：**56 个测试文件、201 个测试用例全部通过**（新增 `TutorMessageList.test.ts`、`TutorHints.test.ts` 与 `TutorView.test.ts` 1→2→3 级展开防重与幂等拦截回归测试）；
  - `node scripts/scan-vue-classes.mjs --check`：**1209** 处模板 class 全部匹配（`0 missing classes`）；`npm run build` 耗时 `1.60s` 通过；`node scripts/authenticated-ui-smoke.mjs` **170/170** 场景通过且 `.ui-visual-review` 已清理。

### 分步提示三级差异化展示与证据去重优化记录（2026-11-25）

- **方案一落地实现**：调整 `frontend/src/components/TutorMessageList.vue` 分步提示渲染逻辑与 scoped 样式（新增 `.hint-evidence-direct`、`.hint-evidence-header`、`.hint-evidence-count`、`.hint-graph-jump`）：
  - **第 1 级**仅显示思考方向与 `展开第 2 级提示`，不附带剧透三元组的折叠面板；
  - **第 2 级**（`evidence.length > 0`）直接渲染结构化图谱证据卡片与 `在图谱中查看` 按钮，消除“Markdown 文本清单 + 折叠胶囊”双重重复；无结构化证据时降级渲染正文；
  - **第 3 级**展示完整解析与轻量 `复制 / 前往图谱` 操作条；当 `expandedLevelsAt(index).has(2)` 为真（同轮已显示第 2 级）时隐藏重复的折叠证据面板，独立历史记录兜底保留默认折叠的来源胶囊。
- **验证结果**：
  - `npx vitest run`：**56 个测试文件、202 个测试用例全部通过**（更新 `TutorHints.test.ts` 与 `TutorMessageList.test.ts` 分层证据渲染断言）；
  - `node scripts/scan-vue-classes.mjs --check`：**1218** 处模板 class 全部匹配（`0 missing classes`），`frontend/src/` 全仓 `!important` 为 `0`；
  - `npm run build` 耗时 `1.58s` 通过；`node scripts/authenticated-ui-smoke.mjs` **170/170** 场景通过且 `.ui-visual-review` 已彻底清理。

### 助教图谱检索别名对齐、有界二跳扩展与焦点排序优化记录（2026-11-25）

- **问题根因与只读实测结论**：问句 `"数据流图中的加工应该如何规范命名？"` 中，“数据流图”在 NebulaGraph 内节点名为 `数据流图DFD`，词典未直接命中后退化拆出前缀词 `数据流`；同时真正包含答案的三元组位于 2 跳子实体 `加工的命名`（`规则 -> 应使用动宾短语描述处理逻辑`、`0.7351`）及 `加工命名`（`语法结构 -> 必须采用动词+宾语的动宾短语形式...`、`0.6767`）；原有 1 跳查询加上按实体顺序切片截断直接把 `加工` 相关边丢在 Top 5 之外。
- **工程完善（外部 Mecha-QA 与实验基线零改动）**：
  - 新增 `backend/ai-service/.../KnowledgeRetrievalEnhancer.java`：维护轻量课程术语别名映射（如 `数据流图 -> 数据流图DFD`）、识别结构性桥接尾实体（如 `加工 -> 包含 -> 加工命名`、`数据流图DFD -> 绘制注意事项2 -> 加工的命名`）发起有界 2 跳扩搜并重新交由 Python Bridge 打分汇总，最后通过 `isSubsumedPrefixNoise` 抑制被长复合词包裹的局部前缀噪声（不改写真实 `score` 分值，也不误伤独立问 `数据流` 的场景）；
  - `TutorHintService.java` 与 `AnswerPreparationCoordinator.java` 交互式问答链路统一接入 `KnowledgeRetrievalEnhancer`，实验对照/消融基线 `retrieveSnapshot(question, ...)` 保持原始一跳/原始排序不变；
  - `AnswerRequest.java`、`TutorHintRequest.java` 与前端 `frontend/src/api/tutor.ts`、`frontend/src/views/TutorView.vue` 新增向后兼容的可选 `entities` 字段，把当前有效学习上下文焦点实体透传至检索服务（关闭上下文标签后停止透传）。
- **验证与实测记录**：
  - 后端单测：`mvn -pl ai-service test`（JDK 21）**106 tests run, 0 failures, 0 errors, 0 skipped**（含 `KnowledgeRetrievalEnhancerTest`、`TutorHintServiceTest`、`TutorHintControllerTest`、`AnswerRequestTest`）；
  - 前端验证：`npx vitest run` **56 个测试文件、204 个测试用例全部通过**；`node scripts/scan-vue-classes.mjs --check` **1218** 处模板类全匹配（`0 missing classes`）；`npm run build` 耗时 `1.51s`；`node scripts/authenticated-ui-smoke.mjs` **170/170** 场景通过（`.ui-visual-review` 已彻底清理）；
  - 真机网关实测（经 `127.0.0.1:8080` + 新版 `ai-service` `8082` + `8999` Bridge）：`"数据流图中的加工应该如何规范命名？"` 的分步提示 1/2/3 级与 `RANKED` 问答均正确定位 `加工的命名` 与 `加工命名` 核心证据并准确回答动宾短语规范，`HAS_PROMPT_LEAK` 为 `False`。

### 助教分步提示消息持久化 400 校验拦截修复记录（2026-11-25）

- **缺陷成因**：`backend/learning-service/.../TutorSessionService.MessageInput` 的 `mode` 字段仅允许 `@Pattern(regexp="DIRECT|TRIPLES|RANKED|COMPARE")`，而助教页持久化 1/2/3 级分步引导提示时传参为 `TUTOR_HINT_1` / `TUTOR_HINT_2` / `TUTOR_HINT_3`，导致 `POST /api/tutor/sessions/{id}/messages` 被 `ApiExceptionHandler` 返回 `400 INVALID_INPUT`（`输入格式不正确，请检查必填项与长度限制`），提示气泡未能写入 MySQL `ai_message`。
- **修复实现**：
  - 将 `TutorSessionService.MessageInput.mode` 校验放宽为 `@Pattern(regexp="DIRECT|TRIPLES|RANKED|COMPARE|TUTOR_HINT_[1-3]")`（匹配表列 `VARCHAR(30)` 并继续拦截非法模式名）；
  - 在 `frontend/src/views/TutorView.vue` 为 `saveAndPushHintMessage` 补充 `20,000` 字符保护截断，并在 `selectSession` 切换会话与提示保存成功后清理残留 `historyError`。
- **验证结果**：
  - 后端单测：`mvn -pl learning-service -am package`（JDK 21）**178 tests run, 0 failures, 0 errors, 0 skipped**（含新增 `TutorSessionControllerTest` MockMvc `@Valid` 校验测试与 `TutorSessionServiceTest` 多级提示持久化测试）；
  - 前端验证：`npx vitest run` **56 个测试文件、204 个测试用例全部通过**；`node scripts/scan-vue-classes.mjs --check` **1218** 处模板类全匹配；`npm run build` 耗时 `1.55s`；`node scripts/authenticated-ui-smoke.mjs` **170/170** 场景通过且 `.ui-visual-review` 已彻底清理；
  - 真机 MySQL + 网关全链路实测（经 `8080 -> 8081 -> MySQL 8`）：新建会话依次写入并读回 `['RANKED', 'TUTOR_HINT_1', 'TUTOR_HINT_2', 'TUTOR_HINT_3']` 全部 `201/200` 成功（临时验证账号与测试数据已清理归零）。

### 分步提示二三级表格化与 Markdown 排版升级记录（2026-11-25）

- **问题背景**：分步学习提示第 2 级原本将三元组以扁平文本卡片堆叠展示，信息扫读效率一般；第 3 级与普通助教回复在缺少完整 Markdown 区块解析时易出现 `**...**` 原文外露、标题/列表/引用/表格层次不清的问题。
- **核心改动**：
  - `frontend/src/components/HintEvidenceTable.vue` & `frontend/src/components/TutorMessageList.vue`：抽出可复用三元组表格组件（`核心实体` 可点跳转 `.hint-entity-link`、`图谱关系` 徽标 `.hint-relation-pill`、`关联结论 / 对象`，表头与单元格满足 `1px solid var(--border-default)` 边框与 `9px 12px` 内边距），在第 2 级直出区与第 3 级独立历史兜底折叠面板中统一复用，并清理失效卡片面板样式。
  - `frontend/src/domain/markdown.ts` & `frontend/src/components/MarkdownContent.vue` & `frontend/src/styles-design-system.css`：升级 `parseInlineMarkdown` / `parseSimpleMarkdown` / `renderSimpleMarkdown` 纯数据结构解析，安全渲染三/四级标题、行内加粗/斜体/代码、有序与无序列表、`>` 引用块、`---`/`***` 分割线与管道表格，无任何 `v-html` 注入；四份全局 CSS 合计 **65,229 B**（`styles-design-system.css` 30,169 B、`styles.css` 20,374 B、`styles-learning.css` 11,389 B、`styles-graph.css` 3,297 B），全仓 `!important` 为 **0**。
  - `backend/ai-service/src/main/java/edu/wfust/learning/ai/TutorHintService.java`：优化第 3 级 `completeAnswer` 系统提示词（严格保留“只根据给出的课程证据”事实约束），引导 LLM 输出 `### 核心结论`、关键术语加粗、`### 要点解析` 列表及示例引用块等标准 Markdown 结构，并补充单测覆盖。
- **实测验证结果（最终改动后）**：
  - 后端单测（JDK 21 `mvn -pl ai-service -am package`）：**106 tests run, 0 failures, 0 errors, 0 skipped**，`BUILD SUCCESS`。
  - 前端单测（`npx vitest run`）：**56 passed (56)** 个测试文件、**206 passed (206)** 条用例全部通过。
  - 模板类名 AST 扫描（`node scripts/scan-vue-classes.mjs --check`）：共检查 **1226** 处模板类用法，**0** 缺失。
  - 前端生产构建（`npm run build`）：**1.66s** 完成构建。
  - Playwright 真实鉴权 UI 冒烟（`node scripts/authenticated-ui-smoke.mjs`）：**170/170** 全部通过，已清理 `frontend/.ui-visual-review` 临时目录。
  - 真实网关联动实测（`POST http://127.0.0.1:8080/api/ai/tutor/hint`，`level=3` 提问“数据流图中的加工应该如何规范命名？”）：基于重启后的 `ai-service`（`8082` 端口）返回规范 Markdown（包含 `### 核心结论`、术语加粗、`- ` 列表与 `> 示例：...` 引用块）。

### 全屏图谱沉浸布局与图谱视口重适配记录（2026-11-25）

- **问题现象**：全屏图谱模式下顶部白栏（`.visualization-toolbar`）和底部白栏（`.visualization-footer`）在缺省 Grid 行分配下占用多余空白带并将点阵区夹在中间，产生上下白色/透明裁切边界，导致靠近顶边/底边的图谱节点被直接切半，且全屏后“个人掌握关系”标题说明栏与“掌握程度”图例未能融入点阵背景内部布局。
- **核心改动**：
  - `frontend/src/components/VisualizationViewport.vue`：强化常态与全屏双向切换（兼容浏览器 `:fullscreen` 与页内 `.is-fullscreen` fixed 兜底、`Escape` 退出、卸载自动安全退出全屏，tooltip 全屏态切换为 `:teleported="false"` + `placement="bottom"`）；全屏下 `.visualization-stage` 及内置画布通过绝对定位与 `height: 100%` 完整铺满 `100vw × 100dvh`，`.visualization-toolbar`（含标题说明卡片、搜索框、右侧 2D/3D/重置/居中/退出全屏工具条）与 `.visualization-footer`（含掌握程度图例与图谱快捷查看）改为半透明磨砂悬浮卡片直接布局在点阵背景内部；新增全屏 `#overlay` 插槽。
  - `frontend/src/domain/graphViewport.ts` *(新增)* & `frontend/src/views/MasteryMapView.vue` & `frontend/src/views/GraphView.vue`：抽离 `bindGraphViewportSync` 与 `graphViewportPadding`，结合 G6 `afterlayout`、容器 `ResizeObserver`、全屏状态回调（`@fullscreen-change`）和 `gravity: 14` 抑制离散子图过度扩散，自动执行 `resize()` + `fitView()`；在 `MasteryMapView` 图例中明确标出 `掌握程度` 标题，并在全屏 `#overlay` 提供选中节点悬浮学习卡片（课程阅读/专项练习/围绕此知识提问）。
  - `frontend/src/components/ThreeGraphCanvas.vue` & `frontend/src/styles-graph.css`：补全 3D/2D 画布容器 `height: 100%` 高度撑满、全屏悬浮卡共享样式 `.fullscreen-node-card`，优化 3D 提示条磨砂边框及窄屏防碰撞规则；四份全局 CSS 合计 **66,159 B**（`styles-design-system.css` 30,169 B、`styles.css` 20,374 B、`styles-learning.css` 11,389 B、`styles-graph.css` 4,227 B），全仓 `!important` 为 **0**。
  - `frontend/src/components/VisualizationViewport.test.ts`、`frontend/src/views/MasteryMapView.test.ts` & `frontend/scripts/authenticated-ui-smoke.mjs`：补充全屏进入/退出、`#overlay`、键盘 `Escape` 退出单测，以及 1440×900 / 1280×800 下全屏点阵全铺、canvas 100% 高度、标题与掌握程度图例位于画布内的真实浏览器断言。
- **实测验证结果（最终改动后）**：
  - 前端单测（`npx vitest run --maxWorkers=2`）：**56 passed (56)** 个测试文件、**207 passed (207)** 条用例全部通过。
  - 模板类名 AST 扫描（`node scripts/scan-vue-classes.mjs --check`）：共检查 **1243** 处模板类用法，**0** 缺失。
  - 生产构建（`npm run build`）：**1.69s** 完成构建，零 `!important`。
  - Playwright 真实鉴权 UI 冒烟（`node scripts/authenticated-ui-smoke.mjs`）：**170/170** 全部通过（已目视复核 1440×900 与 1280×800 全屏图谱截图并清理 `frontend/.ui-visual-review` 临时目录）。

### 顶栏系统依赖与用户菜单弹窗外点关闭修复记录（2026-11-25）

- **问题现象**：顶栏系统依赖状态弹窗（`.system-status-panel` / `healthOpen`）与用户头像下拉菜单（`.user-menu-dropdown` / `userMenuOpen`）点击空白/其他区域不会自动关闭，且两者会同时保持打开叠加显示。
- **核心改动**：
  - `frontend/src/App.vue`：为 `.system-status-wrap` 与 `.user-menu-wrap` 绑定模板引用（`healthWrapRef`、`userMenuRef`），与 `breadcrumbSwitcherRef` 一并纳入捕获阶段 `window` `pointerdown` / `click` 全局外点关闭处理器，并在 `toggleHealthMenu`、`toggleUserMenu`、`toggleBreadcrumbMenu` 及路由切换监听中实现三者互斥收起与全关清理。
  - `frontend/src/AppRoleNavigation.test.ts` & `frontend/scripts/authenticated-ui-smoke.mjs`：补充外点关闭、弹窗内部点击防误关、双弹窗互斥切换的 Vitest 单测及真实 Chromium 浏览器交互断言。
- **实测验证结果（最终改动后）**：Vitest **56** 文件 / **208** 用例全部通过，`scan-vue-classes.mjs --check` **1243** 处用法 **0** 缺失，`!important` 为 **0**，`npm run build` **1.79s** 成功，`authenticated-ui-smoke.mjs` **170/170** 通过并清理 `.ui-visual-review`。

### 管理端用户管理与白名单学情画像落地记录（2026-11-25）

- **需求背景**：管理端原有三大中心缺少账号列表与生命周期管理，实验任务派发仅能手填正整数学生 ID，且需要在不突破科研隐私与私有笔记隔离线的前提下支持管理员查看单用户独立学习情况。
- **核心改动**：
  - **后端用户治理与白名单接口**：抽出共享密码校验策略 `PasswordPolicy`（供 `AuthService` 与 `AdminUserService` 复用）；新增 `AdminUserMapper`、`AdminUserService` 与 `AdminUserController`（`/api/admin/users` 分页检索、创建、资料/角色更新、启停、重置密码、强制吊销 Refresh Token 令牌、`/api/admin/users/{id}/profile` 独立画像），拦截管理员停用/降权自己，确保不查询也不泄露 `learning_note`、评估打分或 `ai_message` 正文原文；同步更新 `GatewayRouteConfigurationTest` 与新增 `AdminUserWorkflowTest`。
  - **前端用户与学情管理中心**：在 `App.vue` 新增第 4 个管理员一级入口“用户管理”（`/admin/users`）；新建 `AdminUserManagementView.vue` 与 `AdminUserProfileDrawer.vue` 呈现白名单 4 维画像（账号与实验履约、课程进度与知识点掌握、错题与艾宾浩斯待复习、助教活跃主题概况）；在 `ExperimentTaskAdminView.vue` 增设按需拉取勾选学生账号的选择器；扩充 `AdminUserManagementView.test.ts`、`ExperimentTaskAdminView.test.ts`、`AppRoleNavigation.test.ts` 与 `authenticated-ui-smoke.mjs`。
- **实测验证结果（最终改动后）**：
  - 后端构建与测试（JDK 21 `mvn -pl learning-gateway,learning-service -am package`）：`learning-service` **182** tests run、`learning-gateway` **5** tests run，0 failures，0 errors，0 skipped（含隐私脱敏、本人保护防呆与 MySQL/H2 兼容性测试）。
  - 前端单测（`npx vitest run --maxWorkers=2`）：**57 passed (57)** 个文件、**212 passed (212)** 条用例全部通过。
  - AST 类名扫描（`node scripts/scan-vue-classes.mjs --check`）：**1383** 处模板类用法 **0** 缺失；四份全局 CSS `!important` 为 **0**。
  - 生产构建与 Playwright 冒烟：`npm run build` **1.84s** 完成；`authenticated-ui-smoke.mjs` **176/176** 通过（已目视确认 `/admin/users` 界面截图并清理 `.ui-visual-review`）。

### 用户管理页防闪烁与页内确认弹窗优化记录（2026-11-25）

- **问题现象**：操作用户（启停、改资料、重置密码、查看或刷新学情画像、强制下线）时，整张用户表与抽屉内部会经历 `v-if="loading"` 卸载重写、文档流通知条推挤以及遮罩 `backdrop-filter` 合成层重绘导致画面明显闪烁；停用与强制下线仍使用浏览器原生 `window.confirm` 弹窗。
- **核心改动**：
  - `frontend/src/views/AdminUserManagementView.vue` & `frontend/src/components/AdminUserProfileDrawer.vue`：拆分首次空表加载（`initialLoading`）与静默刷新（`refreshing` / `upsertUserRow` 原地更新行），抽屉在已有 `profile` 时保留当前视图与 Tab 不触发卸载重绘（仅切换不同用户时重置），操作反馈改为右下角浮动轻提示 `.user-toast` 消除文档流推挤，移除大面积遮罩 `backdrop-filter` 避免 Chromium 模糊重绘闪烁；新增页面内通用二次确认对话框（`confirmDialog`，支持遮罩点击与 `Escape` 关闭），完全替换 `window.confirm`（零浏览器原生弹窗）。
  - `frontend/src/views/AdminUserManagementView.test.ts` & `frontend/scripts/authenticated-ui-smoke.mjs`：验证操作行数据不销毁重挂主表格 DOM、不调用原生 `confirm` 且完整覆盖页内确认弹窗与画像切换流程。
- **实测验证结果（最终改动后）**：`window.confirm(` 扫描为 0；Vitest **57** 文件 / **212** 用例全通过；`scan-vue-classes.mjs --check` **1402** 处用法 **0** 缺失；`!important` 为 **0**；`npm run build` **2.02s** 完成；`authenticated-ui-smoke.mjs` **176/176** 通过并已清理 `.ui-visual-review`。

### 句子级图谱内联引用联动与 Mermaid 图表落地记录（2026-11-25）

- **分支与边界**：在新建分支 `feat/learning-enhancements` 上完成纯前端实现，严格保持 `backend/` Java 代码、外部 Mecha-QA、Python Bridge、NebulaGraph 及模型权重零改动，`/tutor` 仍隐藏实验模式选择器与后台系统提示词正文。
- **核心改动**：
  - **功能 1（句子级内联引用与证据联动）**：新增 `frontend/src/domain/citationAlignment.ts` 与单测 `citationAlignment.test.ts`，在 `MarkdownContent.vue`（段落、列表、引用块句子级对齐）与 `TutorAnswerCard.vue`（实体覆盖概览胶囊、带 `[k]` 序号条目的可点击证据行 `evidence-triple-k`、`focusEvidenceCitation` 展开定位高亮）之间建立双向联动。
  - **功能 2（软件工程 Mermaid 交互图表）**：在 `frontend/package.json` 引入 `mermaid`（`12.3.0`），更新 `frontend/src/domain/markdown.ts` 区分流式闭合状态，新建 `frontend/src/components/MermaidDiagram.vue`（按需动态 `import('mermaid')`、`securityLevel: 'strict'`、SVG DOM 清理、视图切换/源码复制/放大重置弹窗/SVG 下载、语法错误诚实源码降级），并在 `CourseView.vue`（接入 `MarkdownContent`）、`TutorMessageList.vue`（新增 Mermaid 流程图示例卡）与 `vite.config.ts`（配置 `mermaid-core`、`mermaid-elk`、`mermaid-layout`、`mermaid-math` 独立分包并保留动态子图懒加载）完成整合。
- **实测验证结果（最终改动后）**：
  - 前端全量单测（`npx vitest run --maxWorkers=2`）：**59 passed (59)** 个文件、**227 passed (227)** 条用例全部通过（新增 `citationAlignment.test.ts`、`MermaidDiagram.test.ts`，扩充 `markdown.test.ts`、`MarkdownContent.test.ts`、`TutorAnswerCard.test.ts`、`TutorMessageList.test.ts`）。
  - AST 类名与规范检查：`node scripts/scan-vue-classes.mjs --check` 共检查 **1455** 处模板类用法、**0 missing classes**；`frontend/src/` 全仓 `!important` 为 **0**；`backend/` 改动文件数 **0**。
  - 生产构建（`npm run build`）：耗时 **2.59s** 通过，**0 error、0 chunk warning**（`mermaid-elk` 1,463.38 kB、`mermaid-core` 1,307.51 kB、`mermaid-layout` 766.80 kB、`mermaid-math` 258.97 kB，均在按需动态加载路径中）。
  - Playwright 真实鉴权 UI 冒烟（`node scripts/authenticated-ui-smoke.mjs`）：更新 `tutor-history` 覆盖 Mermaid SVG 与 `[1]` 点击联动断言，**176/176** 场景全绿通过，`.ui-visual-review` 临时目录已彻底删除。

### 双值掌握度与遗忘预警落地记录（2026-11-25）

- **范围与学术边界**：继续在 `feat/learning-enhancements` 分支推进（严守只做双值掌握度与遗忘预警边界，未触碰费曼自检、已落地的内联图谱引用/Mermaid 组件、外部 Mecha-QA、Python Bridge、NebulaGraph 及模型权重）。所有衰减采用可解释确定性半衰期公式（`HALF_LIFE_DAYS = 14`，`<= 1` 天不衰减），杜绝黑盒预测与 BKT/DKT 等越界表述；接口新字段全部以可选字段向后兼容追加。
- **后端改动（`learning-service`）**：
  - Flyway `V17__knowledge_mastery_peak.sql` 为 `knowledge_mastery` 增加 `peak_mastery DECIMAL(5,2)` 并对旧行执行 `UPDATE knowledge_mastery SET peak_mastery = mastery_score WHERE peak_mastery IS NULL` 自动回填；更新 `KnowledgeMasteryEntity`、`KnowledgeMasteryMapper.recordAttempt` 与 `KnowledgeMasteryConsumer` 单调维护 `peakMastery = max(existingPeak, newMastery)`；新增 `KnowledgeMasteryPeakMigrationTest` 验证从 V16 升级到 V17 幂等回填与默认写入兼容。
  - 新增 `MasteryRetentionPolicy.java`（注入 `Clock`，输出 `currentMastery`、`peakMastery`、`effectiveMastery`、`daysSinceLastPractice`、`reviewUrgency = FRESH|FADING|DUE`）及单元测试 `MasteryRetentionPolicyTest`；改造 `PrerequisitePathService` 与 `MasteryMapService` 严格按 `max(peakMastery, masteryScore) >= 60` 判定先修解锁，并在 `MasteryMapService`、`PrerequisitePathService`、`DashboardController`、`CourseController` 与 `RecommendationService` 追加双值字段，将 `FADING`/`DUE` 遗忘预警平滑融合进可解释推荐评分与推荐理由。
- **前端改动**：更新 `types.ts`、`useLearningMetrics.ts` 及新建 `domain/masteryRetention.ts`，在 `MasteryMapView.vue`、`PrerequisitePathPanel.vue`、`DashboardView.vue` 与 `RecommendationsView.vue` 展示“当前保持度 / 历史峰值”、`FADING`/`DUE` 非纯颜色语义徽章、14 天半衰期可解释规则说明及 `/practice`、`/review` 一键巩固入口。
- **全量验证结果**：
  - 后端三模块 Maven 全量回归（JDK 21，`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`）：`learning-service` **192** tests run、`ai-service` **106** tests run、`learning-gateway` **5** tests run，全部 0 failures、0 errors、0 skipped。
  - 前端全量单测（`npx vitest run --maxWorkers=2`）：**60 passed (60)** 个文件、**233 passed (233)** 条用例全部通过（新增 `masteryRetention.test.ts`，扩充 `MasteryMapView.test.ts`、`PrerequisitePathPanel.test.ts`、`DashboardView.test.ts`、`RecommendationsView.test.ts`，含 `design-system-contract.test.ts` 与 `compliance-guard.test.ts`）。
  - AST 样式与构建检查：`node scripts/scan-vue-classes.mjs --check` **1480** 处类名用法 **0 missing classes**；`frontend/src/` 全仓 `!important` 为 **0**；`npm run build` 耗时 **4.37s**，**0 error、0 chunk warning**；Playwright `authenticated-ui-smoke.mjs` **178/178** 全路由双视口通过并已删除 `.ui-visual-review` 临时目录。

### 费曼“以教促学”图谱对照自检落地记录（2026-11-25）

- **范围与红线**：继续在 `feat/learning-enhancements` 分支完成最终增强功能，未触碰既有内联图谱引用、Mermaid 图表、双值掌握度（V17）以及外部 Mecha-QA、Python Bridge、NebulaGraph 与模型权重；`/tutor` 仍严格隐藏 `DIRECT`/`TRIPLES`/`RANKED` 实验模式选择器与后台系统提示词正文，并明确展示非正式成绩评定免责说明。
- **后端改动（`ai-service` & `learning-gateway`）**：
  - `AiSecurityConfig.java` 启用 `@EnableMethodSecurity` 并配置 `/api/ai/feynman/**` 仅允许 `ROLE_STUDENT` 访问；`FeynmanController.java` 类级叠加 `@PreAuthorize("hasRole('STUDENT')")`；`AiExceptionHandler.java` 在全局 `RuntimeException` 兜底前新增 `AccessDeniedException` 处理器，确保越权请求返回 `403 FORBIDDEN` JSON。
  - 新增 `FeynmanEvaluateRequest.java`、`FeynmanEvaluateResponse.java`（零 `prompt`/`systemPrompt` 字段）与 `FeynmanEvaluationService.java`：通过 `KnowledgeRetrievalEnhancer` 只读检索课程知识图谱三元组，图谱/Bridge 不可用时透传 `KnowledgeServiceUnavailableException` 返回 `503 KNOWLEDGE_UNAVAILABLE`；图谱返回 0 条三元组时诚实返回空证据结构而不调用大模型；解析模型 JSON 时兼容围栏与尾逗号并在解析失败时退回纯文本结构化兜底，同时严格过滤 `missingTriples` 仅保留真实检索三元组；新增 `FeynmanEvaluationServiceTest.java`、`FeynmanControllerTest.java`，并扩展 `AiSecurityConfigTest.java`（实测 401/403/200）与 `GatewayRouteConfigurationTest.java`（网关路由匹配 `/api/ai/feynman/evaluate`）。
- **前端改动**：
  - 更新 `types.ts`、`tutor.ts`（`evaluateFeynmanExplanation`）、`learningContext.ts`（`feynmanHref`）与 `LearningContextActions.vue`（新增学生端费曼自检快捷入口并在 `currentView === 'tutor'` 时去重）。
  - 新建 `FeynmanTeachBackPanel.vue` 与单测 `FeynmanTeachBackPanel.test.ts`（3 条），支持知识点快选、10–2000 字防输入法误触提交、失败保留草稿重试、覆盖点/遗漏三元组跳转 `/knowledge?entity=...`/Markdown 误区修正/`基于追问继续完善讲解`模板追加、默认折叠 `details.evidence-block` 与底部小字合规声明；改造 `TutorView.vue`（顶栏“自由答疑 / 费曼自检”双活动切换、`<KeepAlive>` 跨切换保留草稿、`/tutor?activity=feynman&entity=...` 深链接预填）并扩充 `TutorView.test.ts`（共 13 条）与 `LearningContextActions.test.ts`。
- **全量验证结果（最终代码定稿后）**：
  - 后端三模块 Maven 全量回归（JDK 21，`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`）：`learning-service` **192** tests run、`ai-service` **113** tests run、`learning-gateway` **5** tests run，合计 **310** 条用例全部 0 failures、0 errors、0 skipped。
  - 前端全量单测（`npx vitest run --maxWorkers=2`）：**61 passed (61)** 个文件、**237 passed (237)** 条用例全部通过。
  - AST 样式与构建检查：`node scripts/scan-vue-classes.mjs --check` **53** 个文件 **1552** 处用法 **0 missing classes**；`frontend/src/` 全仓 `!important` 为 **0**；`npm run build` 耗时 **2.90s**，**0 error、0 chunk warning**；Playwright `authenticated-ui-smoke.mjs` **180/180** 全场景双视口通过并已删除 `.ui-visual-review` 临时目录。

### 增量真机联调、费曼配额修复与终版封口记录（2026-11-25）

- **第一轮全栈真机核验（基于 `08558a7`）**：
  - 重新打包 JAR 并启动完整本机依赖后，真实 MySQL 8（`software_learning`）成功从 V16 自动执行 Flyway `V17__knowledge_mastery_peak.sql`（`success=1`，耗时 `0.205s`），`knowledge_mastery.peak_mastery` 列与 12 条既有记录回填均通过；`/api/dashboard/overview`、`/api/knowledge/mastery-map`、`/api/knowledge/learning-path?targetId=2` 均返回 `200 OK` 并正确携带双值掌握度字段（同时经管理员接口只读核对了 `student_f2021a07` 的基线档案）。
  - `/api/system/status` 报告 `overallStatus=UP`；`POST /api/ai/feynman/evaluate` 实测匿名 `401 Unauthorized`、`slp_admin` 越权 `403 Forbidden`，停止 Python Bridge（8999）后实测 `503 KNOWLEDGE_UNAVAILABLE`（绝不编造三元组）。
  - **真机发现的 Bug**：在学生在线调用 `POST /api/ai/feynman/evaluate` 时，真实 `deepseek-flash` 模型单次消耗 `827` 个 `reasoning_tokens`，在默认 `max_tokens=1024` 预算下仅输出 752 字符正文即触发 `finish_reason=length` 截断；`FeynmanEvaluationService` 原纯文本兜底将半截 JSON 原文直接写入 `misconceptions[0]`。按发布收口纪律第一时间停下汇报现场证据与日志。
- **定点修复（提交 `d6b816d`）**：
  - 仅修改 `FeynmanEvaluationService.java` 与 `FeynmanEvaluationServiceTest.java`：新增 `FEYNMAN_EVALUATE_MAX_TOKENS = 4096` 并改为调用三参 `model.call(userPrompt, systemPrompt, FEYNMAN_EVALUATE_MAX_TOKENS)`，补充紧凑 JSON 约束提示词，并在 `parseAndGroundResponse` 兜底分支增加 `isLikelyRawOrTruncatedJson` 检测，截断 JSON 一律拦截为可读中文友好提示而非原始碎片；新增单测验证 `maxTokens=4096` 与半截 JSON 安全兜底。
  - 修复后重新运行三模块后端全量回归（JDK 21）：`learning-service` **192**、`ai-service` **114**、`learning-gateway` **5**，合计 **311/311** 全部通过，重新打包最新 JAR。
- **第二轮真机复验与封口收尾**：
  - 拉起 NebulaGraph（9669）、只读 Python Bridge（8999，预热后返回 7 条三元组）与最新后端服务，再次验证 `/api/system/status=UP`、匿名 `401`、管理员 `403`，学生调用 `POST /api/ai/feynman/evaluate`（主题 `需求分析`）稳定返回 `200 OK`：`coveredPoints` **2** 条、`missingTriples` **5** 条（全部属于 `evidenceTriples` **7** 条子集，含《软件需求规格说明书》）、`misconceptions` **1** 条自然语言提示且零 `{` 或 JSON 原文、`followUpQuestion` **36** 字符，响应体 **0** 系统提示词泄露。
  - 停止全部本轮临时 Java/Python 进程（8080/8081/8082/8999/5173 监听均已归零），在 MySQL 事务内按主键精确删除本轮临时测试用户及关联记录，复核基线数据库表零脏数据残留（`remaining_test_users=0`、`km_rows=12`、`ai_exp_cnt=12`、`eval_sess_cnt=2`）。
  - 终版全仓基线统一锁定为：后端 **311/311**（192 + 114 + 5）、前端 Vitest **61 文件 / 237 项**、AST **53 文件 / 1,552 用法 / 0 missing**、Playwright **180/180**、构建 **0 error / 0 chunk warning**、CSS `!important` **0**（四文件共 `66,159 B`），并同步封口至 `docs/test-report.md` 与 `docs/毕业设计工程验收报告.md`。

### 开源标杆前端交互与循证体验第 1 批落地记录（2026-11-26）

- **分支与范围边界**：基于干净 `master`（`45398b4`）切出独立分支 `feat/oss-benchmark-opt`，先纳入调研规划 `docs/development/oss-benchmark-optimization-plan.md`（`9033e82`），随后严格按序以独立语义化提交完成第 1 批 4 项纯前端高感知优化（`backend/` 改动 **0 文件**，未触碰 `NF-1`/`NF-2` 与外部 Mecha-QA/Python Bridge/NebulaGraph）：
  1. **`UI-1`（`d126f43`）**：新增 `ContentSkeleton.vue` 与单测，拓展 `FeedbackState.vue`，并在 `DashboardView`、`CourseView`、`WrongBookView`、`FlashcardsView` 落地令牌化骨架屏占位。
  2. **`UI-2`（`6589369`）**：新增 `domain/shortcuts.ts`、`KbdBadge.vue`、`KeyboardShortcutsModal.vue` 与单测，升级 `App.vue` 全局 `?` 快捷键帮助浮层（含可编辑元素与 IME 双重防误触及 `Escape`/焦点恢复）与 `FlashcardsView.vue` 键帽提示，补充 `AppRoleNavigation.test.ts` 验证。
  3. **`FN-1`（`799265a`）**：抽离 `CitationInlinePopover.vue` 并升级 `MarkdownContent.vue` / `TutorAnswerCard.vue` 的 `[k]` 内联引用交互，支持悬停或键盘聚焦显示结构化三元组与直达 `/knowledge?entity=...` 链接并保留既有点击展开高亮抽屉与零 `RANKED` 后台系统提示词泄露；更新 `MarkdownContent.test.ts`、`TutorAnswerCard.test.ts` 与 Playwright `tutor-history` 断言。
  4. **`FN-2`（`eb10bc6`）**：升级 `WrongBookView.vue` 增加确定性计数统计的知识点错题分布条与点击筛选，并在每条错题增加“带题干问助教”快捷按钮（`.wrong-ask-tutor-btn`，预填 `/tutor` 输入框，绝不自动发起请求或泄露答案）；补充 `WrongBookView.test.ts`（增至 5 项）与 Playwright `wrong-search` 断言。
- **全量门禁复核结果**：
  - `git grep -n "!important" frontend/src/`：严格 **0** 命中；`backend/` 变更文件数 **0**。
  - `npm run build`：通过（**0 error、0 chunk warning**）。
  - `node scripts/scan-vue-classes.mjs --check`：**65** 个 Vue 文件、**2,114** 处模板类用法、**0 missing classes**。
  - `npx vitest run --maxWorkers=2`：**74 passed (74)** 个测试文件、**291 passed (291)** 条测试用例全部通过。
  - `node scripts/authenticated-ui-smoke.mjs`：**198/198** 场景全绿通过（`1440×900` 与 `1280×800` 双视口零溢出、`failures: []`），已目视抽检截图并彻底删除 `frontend/.ui-visual-review`。

### 第 2 批高价值新功能（`NF-1`/`NF-2`）与 V18 全仓文档对齐（2026-11-26）

- **范围与红线**：继续在同一分支 `feat/oss-benchmark-opt` 严格按序落地 `NF-1` 与 `NF-2`，保持 **0 新增 Flyway 迁移（维持终版 V18）**、**0 修改外部 Mecha-QA/Python Bridge/NebulaGraph/模型权重**，并完整保留第 1 批已落地的 `ContentSkeleton`、`KeyboardShortcutsModal`、`CitationInlinePopover` 与错题本增强。
  1. **`NF-1`（`8f36d5c`）**：新建纯函数引擎 `domain/conceptComparison.ts`（含 `conceptComparison.test.ts`）与 `ConceptComparisonPanel.vue`，并在 `GraphView.vue` 新增第 3 标签 **“概念对比”**（保留 2D/3D、多跳与桥接路径）；对两侧真实只读图谱查询结果计算直接关联、共同关联节点与各自独有邻接关系三栏对比矩阵，支持课程预设、同概念校验拦截、点击聚焦主图谱、带对比上下文跳转 `/tutor` 预填（绝不自动提交）及 503 诚实降级；扩充 `GraphView.test.ts` 与 Playwright `concept-comparison` 检查。
  2. **`NF-2`（`cb0ad8a`）**：
     - 后端（`learning-service`）：新建只读聚合映射 `AdminContentAuditMapper.java`（按外键预聚合子查询再 `LEFT JOIN`，严格兼容 H2 MySQL 模式与真实 MySQL 8 `ONLY_FULL_GROUP_BY`）、`KnowledgeCoverageAuditService.java` 与 `@PreAuthorize("hasRole('ADMIN')")` 控制器 `AdminCoverageAuditController.java`（`GET /api/admin/content/coverage-audit`），对 V18 知识点/章节/启用题目/干扰项错因/已发布微课/概念闪卡关联给出透明确定性缺口标签（无黑盒评分），新增 `AdminCoverageAuditTest.java`（实测匿名 401、学生 403、空课程 200、未知课程 404 与聚合口径）；
     - 前端：更新 `types.ts`、`admin.ts`、`navigation.ts`（在管理员内容与题库中心增设第 5 子菜单 **“覆盖体检”**，保持 3 大顶层工作台不变），新建 `AdminCoverageAuditView.vue` 与 `AdminCoverageAuditView.test.ts`，接入 `AdminContentCenterView.vue` 并更新 `AdminCentersView.test.ts`、`AppRoleNavigation.test.ts` 与 Playwright `admin-coverage-audit` 场景。
- **第 2 批及全仓终版实测结果（JDK 21 `D:\develop\Java\temurin-21\jdk-21.0.13+9`）**：
  - 后端三模块 Maven 全量回归（`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`）：`learning-service` **206/206**、`ai-service` **114/114**、`learning-gateway` **5/5**，合计 **325/325 passed**（0 failures / 0 errors / 0 skipped）。
  - 前端全量 Vitest（`npx vitest run --maxWorkers=2`）：**76 passed (76)** 个文件、**297 passed (297)** 项通过（含 `design-system-contract.test.ts` 与 `compliance-guard.test.ts`）。
  - 样式与构建：`node scripts/scan-vue-classes.mjs --check` **67** 文件 **2,233** 处用法 **0 missing classes**；`git grep -n "!important" frontend/src/` 严格 **0** 命中；`npm run build` 耗时 **2.75s**（**0 error / 0 chunk warning**）。
  - Playwright 双视口 UI 冒烟（`node scripts/authenticated-ui-smoke.mjs`）：**202/202 场景 passed**（`failures: []`、`overflowCount: 0`、`1440×900` & `1280×800`），目视抽检 `admin-coverage-audit` 与 `knowledge` 截图无异常后已彻底清除 `frontend/.ui-visual-review`。
  - V18 文档对齐：`README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md` 与本账本已统一同步至 V18 及最新实测数据。

### AI 未解问题转交教师闭环与学生使用文档（V19，2026-11-28）

- **分支与工程范围**：基于 `master`（`2a1d0ea`）切出独立分支 `feat/teacher-qa-and-student-guide`（暂不推送远程），严格守住外部 Mecha-QA/Python Bridge/NebulaGraph/模型权重零修改红线、零 `RANKED` 后台提示词泄露及双角色权限隔离，按语义化 4 个本地提交完成：
  1. **后端 V19 闭环（`5f26306`）**：
     - `ai-service`：`AnswerResponse` 显式增加 `knowledgeMatched` 字段，`PromptStrategy` 对在线 `RANKED` `0` 三元组且 Python prompt 为空场景返回安全保守提示而不误抛 `PYTHON_PROMPT_MISSING`，`AnswerStreamSession` 通过 `knowledge` SSE 同步携带 `knowledgeMatched`，新增 `AnswerServiceTest` / `AnswerStreamSessionTest` 回归；
     - `learning-service`：新增 `V19__tutor_unresolved_questions.sql` 建表迁移、`SecurityConfig` 放行 `DispatcherType.ASYNC`（保障 SSE 异步结束不误报 401/403）、`UnresolvedQuestionNotificationBroker` 学生定向 `SseEmitter`（120s 超时 < 网关 210s）、`TutorUnresolvedQuestionService` / `TutorUnresolvedQuestionController` / `AdminUnresolvedQuestionController`（严格跨生隔离、幂等去重、事务提交后推送及 MySQL 8 `ONLY_FULL_GROUP_BY` 汇总），补充 `TutorUnresolvedQuestionMigrationTest`、`TutorUnresolvedQuestionWorkflowTest` 与 `GatewayRouteConfigurationTest` 7 条路由断言。
  2. **前端师生答疑 UI 与实时推送（`c31a913`）**：新增 `useTeacherReplyNotifications`（仅 `STUDENT` 建连、4s 断线退避重连与零阻塞 `networkidle`）、`TutorTeacherQaPanel.vue` 与 `AdminUnresolvedQuestionsView.vue`（含 `useUnsavedChanges` 防丢保护）；在 `/tutor` 落地 0-三元组自动转交/失败重试/内联解答/第 3 标签 **“教师答疑”**（注意不因 503 误转交），在 `App.vue` 落地右下角实时提醒浮窗，在 `AdminContentCenterView.vue` 与 `navigation.ts` 接入第 6 标签 **“学生答疑”**；补充单元测试并同步 `AppRoleNavigation.test.ts`、`AdminCentersView.test.ts` 与 `TutorView.test.ts`。
  3. **学生端专属使用文档（`63d5999`）**：新增 `/guide` 路由（仅 `STUDENT` 角色可访）与 `StudentGuideView.vue`（吸顶目录 + 移动端下拉 + 7 大合规功能使用章节 + `<KbdBadge>` 快捷键速查 + 跨模块深链接），并在 `App.vue` 顶栏 `快速检索 Ctrl K` **紧邻左侧**放置 **“使用文档”** 按钮，同步更新 `CommandPalette.vue`、`router-role.test.ts`、`CommandPalette.test.ts` 与 `AppRoleNavigation.test.ts`。
  4. **Playwright 场景扩容与全仓 V19 文档对齐**：扩充 `authenticated-ui-smoke.mjs`（新增 `student-guide-topbar`、`tutor-unresolved-escalation`、`admin-unresolved-qa` 与 `/guide` 路线）并修复 `TutorTeacherQaPanel` 语义化 `<h1>` 层级后全绿通关。
- **V19 全仓终版复测实测结果**：
  - 后端 Maven 全量（JDK 21 `21.0.13+9`）：`learning-service` **209/209**、`ai-service` **117/117**、`learning-gateway` **5/5**，合计 **331/331 passed**（0 失败 / 0 错误 / 0 跳过）；
  - 前端 Vitest：`83 passed (83)` 测试文件、**318 passed (318)** 用例；
  - 样式、构建与 Playwright：`scan-vue-classes.mjs --check` **71 文件 / 2,572 处类名 / 0 missing**；全仓 `0 !important`（4 份全局 CSS 共 `73,609 B`）；`npm run build` **3.09s**（`0 error / 0 chunk warning`）；Playwright 双视口 **212/212 场景 passed**（目视抽检 `student-guide`、`tutor-escalated`、`tutor-teacher-qa` 与 `admin-unresolved-qa` 截图后已清空 `.ui-visual-review`）；`git diff --check` 退出码 **0**。

### V23 深度闭环审计加固与第 3 批收官记录（2026-12-09）

- **分支与策略边界**：基于 `11a7391` 在独立分支 `fix/p0-backend-closure` 分三批次稳健推进（先审计记录 `adbfb37` `docs/development/audit-and-oss-round3-plan.md`，再先后完成第 1、2 批全栈缺陷止血闭环与第 3 批 2 项收官新功能），全程严守 **外部 Mecha-QA / NebulaGraph / 模型权重零修改**、**`RANKED` 后台约束零泄露** 与 **不推送远程** 红线，最终数据库结构严格定格在 **Flyway V23**（共 23 个不可变迁移脚本）。
- **第 1 批 — 后端安全止血、长事务拆解与学术纠偏**：
  1. `4c176bd`（`fix(security)`）：打通 `learning-service` / `ai-service`（`AiJwtFilter`） / `learning-gateway`（`TraceAndSecurityGlobalFilter`、`TtsJwtAuthGlobalFilter`）的 Redis Access Token 撤销与禁用校验；消除 `TokenRevocationService` 与网关限流边界风险及 XFF 首值信任漏洞；收紧 `/api/ai/micro-lesson` 与 `/api/ai/compare*` 为 `ADMIN` 角色；加固 `AttachmentPromptSupport` 与 `python-knowledge-bridge` 解析魔数/流式限长/Zip Bomb/图像像素限制。
  2. `73467d8`（`fix(compliance)`）：封堵未作答变式题套取标准答案旁路；`WrongQuestionAnalyzeService` 对三元组实施检索白名单过滤；`python-knowledge-bridge` 透出 NebulaGraph 503 异常；修正降级来源误标、Qwen 矩阵脱敏与合规守卫范围（同步全面替换过期措辞为“透明固定间隔复习规则”）。
  3. `4a70842`（`fix(reliability)`）& `380ac07`（`fix(deploy)`）：将 `MicroLessonService`、`CognitiveDiagnosisService` 远程 IO 彻底移出 DB 事务，加固 `UnresolvedQuestionNotificationBroker` 原子列表维护与连接数上限，对齐图谱缓存键与 MySQL 8 `ONLY_FULL_GROUP_BY` 共性错因众数聚合，并对齐 `compose.server.yml`。
- **第 2 批 — 前端状态机/隐私隔离、后端死锁/信号/缓存/链路追踪闭环**：
  1. `a8389ae`（`fix(frontend)`）：修复 `AdminUnresolvedQuestionsView` 切换筛选/选项时的脏草稿错发、`useTeacherReplyNotifications` 登出退订重置、`LearningNotesPanel` 按账号隔离草稿、`WrongQuestionWorkbenchModal` 递增序号与 `try/catch` 兜底，以及 `useAudioLipSync` / `useTutorSpeechQueue` 超时锁死与熔断计次漏洞，补齐前后端 DTO 与 `useUnsavedChanges` 防丢守卫。
  2. `32252c2`（`fix(backend)`）：新增 `V23__batch2_reliability_indexes.sql`，统一跨表写锁顺序消除 AB-BA 死锁，修复错传主键与事务前解锁问题，将 V17 保持度与 V18 闪卡 `recallRating >= 2` 刷钟贯通全链路并补全缓存与快照失效闭环。
  3. `93d913c`（`fix(observability)`）& `137d5a1`（`test(frontend)`）：贯通 `AnswerStreamSession`、`ComparisonExecutor` 及 Python Bridge 的全链路 `X-Trace-Id` 透传，补齐 `/api/admin/**` 安全兜底与 SSE 25s 心跳/用户下线断流，收紧 `tts_service.py` 20s 总预算与 `ffmpeg` 子进程超时；对齐冒烟夹具并通过全部门禁。
- **第 3 批 — 高价值新功能收官与 V23 文档同步（0 新增迁移，维持 V23）**：
  1. **`R3-NF-1`（`27cd321` `feat(admin): connect blind-spot insights to micro-lesson and question-bank workflows`）**：新建 `domain/teachingFeedback.ts`，将 `AdminUnresolvedQuestionsView`、`TeachingDashboardView`、`AdminCoverageAuditView` 的盲区一键路由跳转至 `MicroLessonAdminView`、`AdminView`、`QuestionBankView`、`AdminDiagnosisView` 并支持显式预填（绝不未经确认自动落库或触发 LLM），同步修正跳转脏草稿二次确认弹窗与 11px 字号违规。
  2. **`R3-NF-3`（`86245f9` `feat(report): add student study portfolio and printable review handout export`）**：扩展 `LearningReportMapper`（6 条 H2/MySQL8 兼容只读查询，严禁查询 `answer_json`）、`LearningReportService.portfolio(...)` 与 `LearningReportController` `GET /api/reports/portfolio`（`@PreAuthorize("hasRole('STUDENT')")`），补充 `LearningReportServiceTest`、`RoleBoundaryMvcTest` 与 `LearningReportPortfolioIntegrationTest`；前端新增 `domain/reviewHandout.ts`、`StudyPortfolioHandoutPanel.vue`、改造 `LearningReportView.vue` 与 `@media print` 样式并扩充 `authenticated-ui-smoke.mjs`（新增 `student-review-handout` 与 `admin-teaching-feedback-flow`，强化 `student-guide-topbar` 回退等待）。
  3. **`P2-4`（Commit 3 本次文档对齐）**：全面同步 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md` 与本台账至 **V23**。
- **V23 终版全仓实测门禁结果**：
  - 后端 Maven 四模块（Temurin JDK `21.0.13+9`）：`learning-common` **5/5**、`learning-service` **278/278**、`ai-service` **149/149**、`learning-gateway` **13/13**，合计 **445/445 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**27/27 passed**；
  - 前端全量 Vitest（`npx vitest run --maxWorkers=2`）：**121 passed (121)** 个测试文件 / **501 passed (501)** 项用例通过；
  - AST 样式与生产构建：`scan-vue-classes.mjs --check` **90** Vue 文件 / **3,999** 处用法 / **0 missing classes**；全仓 `git grep -n "!important" frontend/src/` 严格 **0** 命中；4 份全局 CSS 共 **104,014 B**；`npm run build` 耗时 **3.14s**（**0 error / 0 chunk warning**）；
  - Playwright 双视口 UI 冒烟（`node scripts/authenticated-ui-smoke.mjs`）：**216/216 场景 passed**（`1440×900` & `1280×800`，0 横向溢出，抽检确认后已彻底删除 `frontend/.ui-visual-review`）；`git diff --check` 退出码 **0**。

### `EDC × BEKO` 零侵入协同增强融合记录（2026-12-14）

- **边界与原则**：基于 `fix/p0-backend-closure`（`54d10f4`）继续推进，严格保证 **`d:\develop\PythonProject\pythonallwork\毕设\edc` 100% 只读零改动**、**原 `space_id=1`（`air_ticket`）零改动**、**`prompt_builder.py` 与 `ranked-grounded-v3` 零改动**、**Flyway 维持 V23 零新增迁移**、**暂不推送远程**。
- **3 笔语义化本地提交**：
  1. `d784adc`（`feat(bridge): attach read-only EDC courseware provenance sidecar for space 2 EKG grounding`）：新增只读导出工具 `python-knowledge-bridge/nebula/export_provenance_sidecar.py` 与内置旁路数据 `space2_provenance.json`（覆盖 `space_id=2` 全部 917 条三元组、907 条逐字原句，绝不编造文字），新增 `provenance_index.py`（严格仅作用于 `space_id=2` 且跳过 `topK=0` 原始消融），更新 `models.py` / `config.py` / `service.py` / `app.py`（`response_model_exclude_none=True`）并新增 `test_provenance_index.py`（Python Bridge 单测增至 **32/32 passed**）。
  2. `e0335c3`（`feat(backend): propagate EKG triple provenance and apply EF-IDF specificity to 2-hop bridge selection`）：扩展 `PythonGraphClient.Triple` 与 `PythonTriple` 保留 4 参向后兼容构造器与 `@JsonInclude(NON_NULL)`，在 `KnowledgeRetrievalEnhancer.discoverBridgeEntities` 接入 BEKO 局部 `EF-IDF` 逆频度特异性加权与宽泛目录容器降权，补充 4 处单测（四模块 Maven 增至 **449/449 passed**：`learning-common` 5、`learning-service` 280、`ai-service` 151、`learning-gateway` 13）。
  3. Commit 3（`feat(frontend,docs): render EKG source provenance, rank bridge paths with EF-IDF, and add BEKO thesis fusion guide`）：扩展 `types.ts` / `tutorChat.ts` / `citationAlignment.ts` / `graphAlgorithms.ts`（`findEntityBridgePath` 升级为等长最短路径有界枚举 + BEKO `EF-IDF` 信息度优选，新增 `selectSpecificNeighborsForExpansion`），在 `GraphEvidenceDrawer.vue`、`CitationInlinePopover.vue`、`TutorAnswerCard.vue`、`TutorView.vue`、`GraphView.vue` 落地 EKG 课件溯源展示与 `EF-IDF` 路径标注；新增毕业论文融合专章 `docs/development/edc-beko-fusion.md` 并同步 V23 全仓文档。
- **全量门禁实测结果**：
  - Python Bridge：**32/32 passed**；Java 后端四模块：**449/449 passed**；前端 Vitest：**121 文件 / 505 用例 passed**；`scan-vue-classes.mjs --check`：**90 文件 / 4,019 处类名 / 0 missing classes**；全仓 **0 `!important`**（4 份全局 CSS 共 **104,014 B**）；`npm run build`：**4.48s**（**0 error / 0 chunk warning**）；Playwright 双视口 UI 冒烟：**216/216 场景 passed**（0 横向溢出，已删除 `.ui-visual-review`）；`edc` 仓库执行前后 `git status -sb` / `git diff --stat` 完全一致（0 改动）。

### NebulaGraph 图空间 3 九门中文学科全面切换（Flyway V24，2026-12-15）

- **远程软件工程基线备份与边界**：放弃本地回退脚本方案，将原 V23 软件工程版代码与完整 MySQL 数据导出（`deploy/backups/software_learning_se_v23.sql`，`989,268 B`）独立提交至归档分支 `archive/software-engineering-v23`（`f6d1b21`）并打注释标签 `v23-software-engineering` 推送远程保存；随后基于 `fix/p0-backend-closure` 完成图空间 3 多学科切换，全程严守外部 `edc` 与 `Mecha-QA` 源码、模型权重及 NebulaGraph 图空间 1/2 零改动红线。
- **分段语义化提交链**：
  1. `ac9a288`（`feat(bridge)`）：新增 `nebula/build_space3_triples.py` 与内置产物 `space3_triples.csv`（`2,462` 条去重 `pass` 三元组）/ `space3_provenance.json`（`2,462` 条含 `subjectId` 与中文 `subjectName`，其中 `2,376` 条含逐字引文）；创建并导入 NebulaGraph Space `3`（`multi_subject_kg`，Space `id=2201`，`3,389` 顶点、`2,462` 边），扩展 `NebulaDatabase.py` / `config.py` / `models.py` / `provenance_index.py` / `service.py` 与 `test_provenance_index.py`（**34/34 passed**）。
  2. `ae1bfa3`（`feat(backend)`）：为 `PythonTriple` / `PythonGraphClient` 传递可选 `subjectId`/`subjectName`；`RedisKeys.graphEntity` 对 `spaceId>=2` 按 `slp:graph:entity:s{spaceId}:{hash}` 隔离缓存；`KnowledgeRetrievalEnhancer` 纳入 9 大学科 44 个 BEKO `EF-IDF` 实测通用枢纽节点降权与跨学科同义词对齐。
  3. `ed07e63`（`feat(db)`）：生成并验证 `V24__multi_subject_space3_switch.sql`（保留并停用 `SE-2026-FALL`，激活 `SUBJ-01-TESTING`..`SUBJ-09-DSA` 9 门中文课程、18 章、36 知识点、36 节正文、43 题、43 选项诊断与 9 看板配置），所有 `courseId` 缺省查询统一过滤 `c.enabled=TRUE`；`AdminService` 允许 `graphSpaceId` `1`/`3` 且禁止绑定 `2`；新增 `MultiSubjectSpace3MigrationTest` 验证 H2 全流程。
  4. `cda93e7`（`feat(ui)`）：前端 `GraphEvidenceDrawer`、`CitationInlinePopover`、`TutorAnswerCard` 支持按需渲染中文学科徽章，并修正三栏证据卡片内 `.evidence-provenance-box` 的 `grid-column: 1 / -1` 与 `white-space: nowrap` 排布；`GraphView.vue` 默认入口切至 `黑盒测试`（同步支持 `route.query.entity`）并提供 9 门学科快捷芯片栏；`graphAlgorithms.ts` 同步 44 个通用枢纽降权；`conceptComparison.ts`、`AdminView.vue`、`LoginView.vue` 等全线通配多学科，扩充 `authenticated-ui-smoke.mjs` 中文学科标签实测断言。
  5. `3cff187`（`chore(config)`）：统一将 `application.yml`、`.env.example`、`.env.local`、`deploy/.env.intranet.example`、`deploy/compose.intranet.yml`、`scripts/check-knowledge-ready.ps1` 与 `scripts/smoke-test.ps1` 对齐至 `spaceId=3` 与新题库规模。
  6. 文档同步提交（`docs`）：全仓同步 `README.md` 与全部工程技术文档至 V24 终版实测基线。
- **V24 终版全仓实测门禁与真实联调结果**：
  - 后端 Maven 四模块（Temurin JDK `21.0.13+9`）：`learning-common` **5/5**、`learning-service` **284/284**、`ai-service` **153/153**、`learning-gateway` **13/13**，合计 **455/455 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**34/34 passed**（4.622s）；
  - 前端全量 Vitest（`npx vitest run --maxWorkers=2`）：**121 passed (121)** 个测试文件 / **509 passed (509)** 项用例；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **90** Vue 文件 / **4,023** 类用法 / **429** 全局类 / **0 missing classes**；4 份全局 CSS 共 **104,014 B**；**0 `!important`**；`npm run build` **3.38s**（**0 error / 0 chunk warning**）；
  - Playwright 双视口 UI 冒烟：**216/216 场景 passed**（0 横向溢出，抽检截图确认后已删除 `.ui-visual-review`）；
  - 真实 MySQL 8 + Space 3 全栈联调：`flyway_schema_history` `version=24, success=1`、`GET /api/courses` 9 门课、`GET /api/quizzes` 43 题无答案泄露、`GET /api/knowledge/graph` 实时返回图空间 3 与 `subjectName`、Bridge Space 1/2 检索正常、停服后 `8080/8081/8082/8999/5173` 端口清空且临时测试用户精准删除恢复 `sys_user=85`。

### AgentScope Java 2.0.5 平台级多智能体闭环升级（M1–M4，V24，2026-12-15）

- **设计收敛与分支基线**：在分支 `feat/agentscope-v3-tutor`（基线 `efcdb3a` V24）首先沉淀 [agentscope-v3-platform-design.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/agentscope-v3-platform-design.md)（`b3724c7`），明确四大技术取舍（裁剪重型传递依赖、`AclSafeRedisAgentStateStore` 严格兼容 6 命令生产 ACL、`DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)`、脱敏异步 Studio 桥接与过期 `ASKING` 自动结案），并严守 **0 新增 Flyway 迁移（维持 24 脚本 / V24）**、`/api/ai/compare*` 实验物理隔离与外部 `Mecha-QA`/`edc`/NebulaGraph 零改动红线。
- **M1–M4 分阶段语义化提交链**：
  1. `ba0be8a`（`feat(ai)`）：引入 `agentscope-bom:2.0.5` / `agentscope-core:2.0.5` / `agentscope-extensions-model-openai:2.0.5`（剔除零引用重型传递依赖），实现 `TutorAgentOrchestrator`（`agentscope.enabled` 开关秒级退回）、`TutorCoordinator` + `LearnerContextAnalyst`（6 只读学情 Tool）+ `GraphEvidenceCoach`（3 只读图谱/先修/微课 Tool）+ 5 阶段守卫中间件（输入防注入/预算、输出截断、只读权限、真实三元组与零泄露校验、`X-Trace-Id` 透传），对齐 `deploy/compose.*.yml` 与 `.env.*.example`。
  2. `1d44180`（`feat(tutor)`）：`/api/ai/ask/stream` 增量扩展 `agent_step`/`tool_call`/`tool_result` SSE 事件，前端新增默认折叠的 `TutorAgentTracePanel.vue` 与苏格拉底引导模式开关，保持数字人 TTS 口型、`[k]` 引用气泡与 Mermaid 兼容。
  3. `ce2ccf0`（`feat(ai)`）：实现 `AclSafeRedisAgentStateStore`（前缀 `slp:as:`，严格仅调 `GET`/`SET`/`DEL`/`PING`，支持 `memory` 回退）、`AgentStateSanitizer`（剥离敏感提示与大载荷）与 `ContextCompactionMiddleware` 确定性上下文压缩，贯穿 `/tutor` 多轮记忆。
  4. `06f1c1b` & `5ee3229`（`feat(ai)` / `feat(tutor)`）：升级 `FeynmanEvaluationService`、`FeynmanController`（`DELETE /api/ai/feynman/sessions/{sessionId}`）与 `FeynmanTeachBackPanel.vue`，支持多轮费曼讲解收敛（第 N 轮徽章、累计已覆盖与剩余遗漏计数、历史轮次时间线、重置与跨号状态清理）。
  5. `0d60d95` & `0e0a277` & `d563800`（`feat(learning)` / `feat(ai)` / `feat(tutor)`）：`learning-service` 补充学生专属写端点（`POST /api/flashcards/{id}/queue`、`POST /api/study-plans/today/items`、`POST /api/spaced-reviews/{id}/prioritize`）；`ai-service` 升级 `ThreeStateToolPermissionMiddleware`（`ALLOW`/`ASK`/`DENY`）、注册 4 个 `TutorWriteProposalTools`、`AclSafeRedisHitlProposalStore`（`SET NX EX` 原子执行锁）与 `HitlProposalController`（审批/拒绝并将结果回写 `AgentStateStore`）；前端落地 `TutorHitlProposalCard.vue` 内联编辑审批、直达目标页与 `session:changed` 切号清态。
  6. `25ac30c` & `c406627`（`feat(ai)` / `feat(admin)`）：引入 `agentscope-extensions-studio:2.0.5`（默认 `agentscope.studio.enabled=false`），通过 `SanitizedStudioBridge` 显式传入完整 `resolvedTracingUrl()` + 有界队列异步脱敏上报；新增 `AgentObservabilityStore`（ACL 安全快照 `slp:as:obs:overview`，`STU-xxxxxx` SHA-256 脱敏）与 `AdminAgentObservabilityController`（`@PreAuthorize("hasRole('ADMIN')")` + URL 双重鉴权）；前端新增 `AdminAgentObservabilityView.vue` 并作为第 4 标签页（`?tab=agent-observability`）融入管理端「实验与评价中心」，同步扩充 `authenticated-ui-smoke.mjs`、`ComplianceGuardTest` 与 `compliance-guard.test.ts`。
- **M4 终版全仓实测门禁结果**：
  - 后端 Maven 四模块（Temurin JDK `21.0.13+9`）：`learning-common` **5/5**、`learning-service` **289/289**、`ai-service` **189/189**、`learning-gateway` **13/13**，合计 **496/496 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**34/34 passed**；
  - 前端全量 Vitest（`npx vitest run --maxWorkers=2`）：**124 passed (124)** 个测试文件 / **524 passed (524)** 项用例；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **93** Vue 文件 / **4,165** 类用法 / **429** 全局类 / **0 missing classes**；4 份全局 CSS 共 **104,014 B**；**0 `!important`**；`npm run build` **0 error / 0 chunk warning**；
  - Playwright 双视口 UI 冒烟：**224/224 场景 passed**（`1440×900` & `1280×800`，0 横向溢出，抽检后已彻底清理 `.ui-visual-review`）；
  - 容器编排与数据库：`deploy/compose.server.yml` 与 `deploy/compose.intranet.yml` 的 `docker compose config --quiet` 均通过（exit `0`），Flyway 严格维持 **24** 个脚本（**V24**）。

### AgentScope 会话工作区、并行扇出与 PPT 智能建课流水线收官（M1–M3，V24，2026-12-15）

- **设计与基线边界**：切出独立分支 `feat/agentscope-workspace-and-ppt-pipeline` 先行沉淀 [agentscope-ppt-pipeline-and-workspace-design.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/agentscope-ppt-pipeline-and-workspace-design.md)（`804181b`），明确采用 `ToolkitConfig.parallel(true)` + `Mono.zip` 替代 1.x 移除类、零新增 Flyway 迁移（维持 **24** 个脚本 / **V24**）、Python 内部接口强制 `X-Internal-Token` 隔离不经过网关、以及硬编码 `WRITABLE_GRAPH_SPACES={3}` 与 `@rank` 防覆盖机制（`Space 1/2` 与外部 `Mecha-QA`/`edc` 绝对只读）。
- **M1–M3 语义化提交链**：
  1. `df69b84`（`feat(ai)`）：实现 `SessionWorkspaceFileService`、`WorkspaceDiffGenerator`、`WorkspaceFileTools`（`workspace_write_file` / `patch` / `read` / `list`）、`WorkspaceController`（`/api/ai/workspace/**`）及 `SessionWorkspaceCleanupScheduler`，强化路径规范化与软链校验、扩展名白名单、单文件 `256KB` / 会话 `1MB` / 全局 `128MB` 容量护栏、Redis `slp:as:ws:*` 6 命令 ACL 兼容以及敏感约束/标准答案写入拦截；落地 `ComplexLearningQueryClassifier` 与 `AgentFanoutExecutor`（`ToolkitConfig.parallel(true)` + `Mono.zip` 并行驱动 `LearnerContextAnalyst` 与 `GraphEvidenceCoach`），接入 `ThreeStateToolPermissionMiddleware`、`ContextCompactionMiddleware` 与 `AgentObservabilityStore`。
  2. `0d344b6`（`feat(tutor)`）：新建 `TutorWorkspaceDrawer.vue` 集成至 `TutorView.vue` 右侧互斥抽屉（Markdown/Mermaid 安全预览、行级 Unified Diff 对比、UTF-8 下载、一键转存个人笔记与 `session:changed` 切号清态），扩展 `TutorAgentTracePanel.vue` 并行阶段与耗时展示并新增双视口 `tutor-workspace` UI 冒烟。
  3. `0b5c2b5`（`feat(bridge)`）：在 `python-knowledge-bridge` 新增受 `X-Internal-Token` 鉴权保护的 `/internal/files/parse-pptx-slides`（Zip Bomb 防护、`15MB` 流式限长与 `120` 页上限）与 `/internal/knowledge/triples/upsert`（强制 `WRITABLE_GRAPH_SPACES={3}`、`Space 1/2` 403 拦截与 `@rank` 自增防覆盖），新增 `test_ppt_pipeline_bridge.py`（Mock NebulaGraph 38/38 passed）。
  4. `c3f63f6`（`feat(learning)`）：在 `learning-service` 新增 `@PreAuthorize("hasRole('ADMIN')")` 接口 `POST /api/admin/ppt-pipeline/import-course`（`AdminPptImportController` / `AdminPptImportService` / `AdminPptBootstrapMapper` / `PythonGraphClient`），在短事务内校验 `QuestionPayloadValidator` 并落库 V24 课程/章节/知识点/精读小节与 `DRAFT`/`enabled=false` 题库草案，通过 `afterCommit` 调用 `evictCatalogCaches`，再于事务外执行 Space 3 写入及 `DEGRADED_EXPORT_PENDING` 诚实降级包输出。
  5. `59b2560`（`feat(ai)`）：在 `ai-service` 新增 `AgentSequentialPipeline`、`Iter2TripleExtractionService`、`CourseSyllabusPlannerService`、`PptJsonSupport`、`PptPipelineBridgeClient`、`PptPipelineJobStore`（`slp:as:ppt:job:*` 严格 6 命令 Redis ACL）、`PptPipelineOrchestrator` 与 `PptPipelineController`（`/api/ai/admin/ppt-pipeline/**`，含 SSE 实时进度与待补录三元组导出），补充 `ComplianceGuardTest` 与 `GatewayRouteConfigurationTest`。
  6. `3cb5363`（`feat(admin)`）：新建 `AdminPptPipelineView.vue` 作为「内容与题库中心」第 7 标签页（`?tab=ppt-pipeline`，保持管理员 3 大工作台不变），补齐 `admin.ts`/`types.ts`/`navigation.ts`（Bearer `fetch` SSE + `AbortController`、上传检验、HITL 三区审校编辑器、`useUnsavedChanges` + `ConfirmDialog` 防丢、提交防重入锁与降级 CSV/JSON 导出），扩充 `AdminPptPipelineView.test.ts` 与 Playwright `admin-ppt-pipeline` 双视口场景。
  7. `398bd35`（`chore(deploy)`）：在 `compose.server.yml`、`compose.intranet.yml`、`.env.*.example` 对齐 `PYTHON_BRIDGE_INTERNAL_TOKEN`、`AI_INTERNAL_SERVICE_TOKEN`、`AGENTSCOPE_WORKSPACE_*` / `FANOUT_*` / `PPT_*` 与 `ai-service` 内存（`-Xmx256m`、`MaxMetaspaceSize=144m`），在 `deploy/docker/frontend.nginx.conf` 对齐 `client_max_body_size 25m;`。
  8. Commit 3（`docs`）：全仓同步 7 份核心技术与答辩文档至终版基线。
- **终版全量硬门禁实测结果（JDK 21）**：
  - 后端四模块：`learning-common` **5/5**、`learning-service` **295/295**、`ai-service` **208/208**、`learning-gateway` **13/13**，合计 **521/521 passed**；
  - Python Bridge（`.venv` `unittest discover`）：**38/38 passed**；
  - 前端 Vitest（`--maxWorkers=2`）：**126 文件 / 532 用例 passed**；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **95 Vue 文件 / 4,400 处类名 / 429 全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**；**0 `!important`**；`npm run build` **0 error / 0 chunk warning**；
  - Playwright 双视口 UI 冒烟：**228/228 场景 passed**（0 横向溢出，抽检清理 `.ui-visual-review`）；
  - 容器编排与仓库：`compose.server.yml` & `compose.intranet.yml` `config --quiet` 均 `exit 0`；Flyway 维持 **24** 脚本（**V24**）；`git diff --check` 退出码 **0**。

### AgentScope 混合意图路由、Plan-and-Execute 与本机学习目录直连协作（M1–M2，V24，2026-12-17）

- **设计与基线边界**：基于 `master`（`9d35cf7` V24）切出独立分支 `feat/agentscope-intent-plan-localfs`，先行沉淀 [agentscope-intent-plan-localfs-design.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/agentscope-intent-plan-localfs-design.md)（`856899f`），明确 `localFiles[]` 与 `attachments[]` 解耦保 V19/503、每请求精简 `Toolkit` + 运行期 `DENY` 屏障、单流式 `TutorCoordinator` 融合 Plan-and-Execute、以及观测台向后兼容扩展，严格保持 **0 新增 Flyway 迁移（维持 24 脚本 / V24）** 与 **`/api/ai/compare*` 实验 100% 物理隔离**。
- **M1–M2 语义化提交链**：
  1. `7c20635` & `6792438`（M1 `feat(ai-service)`）：落地 `HybridTutorIntentRouter`（`/` 显式 → L1 确定性规则 → L2 轻量模型可配 `l2MaxTokens=512` / `l2Timeout=4s` → `FALLBACK` 保底）、6 类教学意图与每请求动态工具裁剪 + 运行期 `DENY` 二次校验、`TutorPlanAndExecuteService`（可配 `maxSteps=4` / `plannerMaxTokens=1024` / `plannerTimeout=5s` 兼 `done`/异常强收敛步骤终态）、`AnswerRequest.localFiles[]`（复用 `AttachmentPromptSupport` 随机 `nonce` 防注入并保留 V19 0-三元组转交与 `503` 降级）、`AgentStateSanitizer` 剥离完整本机正文防落 Redis，以及 `AgentObservabilityStore` 兼容扩展 `routedRuns`/`prunedToolCallsTotal`/`planRuns`/`intents[]`；补充集成与单测使四模块后端升至 **547/547 passed**（`ai-service` **234/234**）。
  2. `dce37fc`（M2 `feat(tutor)`）：新建 [localDiff.ts](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/domain/localDiff.ts)（LCS Unified Diff 与大文本前缀/后缀降级、敏感标记检测）、[useLocalDirectoryWorkspace.ts](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/composables/useLocalDirectoryWorkspace.ts)（`File System Access API` 顶层目录绑定、`.md`/`.mmd`/`.csv`/`.txt` 与 `<= 256 KB` / `14,500` 字保护、`markRaw`/`shallowRef` 守护、`prepareLocalWritePreview` 写前 ZERO 写盘 + `confirmWriteToLocalDirectory` 权限复检与防双击锁、`session:changed` 句柄清零）、[TutorExecutionPlanCard.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorExecutionPlanCard.vue)；升级 `TutorComposer.vue`（`/` `role="listbox"` 技能菜单 + 本机引用胶囊）、`TutorAgentTracePanel.vue`（意图徽标 + 裁剪统计 + 切换意图重跑）、`TutorWorkspaceDrawer.vue`（融入本机目录挂载与 HITL Diff 直写卡片，无第二抽屉）、`TutorView.vue`（桌面端右侧抽屉动态让位宽度与数字人 `bottomObstructionPx` 避让，杜绝遮挡发送按钮）及 `AdminAgentObservabilityView.vue`（混合意图与规划分布面板及追踪标签）；扩充 Vitest 与 Playwright 双视口场景。
  3. `b820af7`（M2 `chore(deploy)`）：对齐 `deploy/compose.server.yml`、`deploy/compose.intranet.yml`、`.env.server.example` 与 `.env.intranet.example` 的 10 项 `AGENTSCOPE_INTENT_ROUTER_*` 与 `AGENTSCOPE_PLANNER_*` 环境变量并通过 `docker compose config --quiet`。
  4. Commit 3（M2 `docs`）：全仓同步 7 份核心技术、测试、验收、答辩与台账文档至终版基线。
- **终版全量硬门禁实测结果（JDK 21 `21.0.13+9`）**：
  - 后端四模块：`learning-common` **5/5**、`learning-service` **295/295**、`ai-service` **234/234**、`learning-gateway` **13/13**，合计 **547/547 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**40/40 passed**（`6.586s` `OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**129 文件 / 561 用例 passed**；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **96 Vue 文件 / 4,562 处类名 / 429 全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**；全仓 **0 `!important`**；`npm run build` **0 error / 0 chunk warning**；
  - Playwright 双视口 UI 冒烟：**230/230 场景 passed**（`1440×900` & `1280×800`，0 横向溢出，抽检截图确认后彻底删除 `.ui-visual-review`）；
  - 部署与仓库：`compose.server.yml` & `compose.intranet.yml` `config --quiet` 均 `exit 0`；Flyway 维持 **24** 脚本（**V24**）；7 份核心文档严守可解释规则口径且遗忘算法禁用词扫描 **0 命中**；`git diff --check` 退出码 **0**。

### 四篇顶刊文献全量融合（M1–M4，V24，2026-12-19）

- **设计与基线边界**：基于 `master`（`c05c59d` V24）切出独立特性分支 `feat/four-q1-papers-integration`，先行沉淀 [2026-12-19-four-q1-papers-full-integration-plan.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/2026-12-19-four-q1-papers-full-integration-plan.md)（`a3a3e26`），完整融入 4 篇顶刊文献（Huang *KBS* 2025、Rong *KBS* 2024 `KGCDP-T`、Chang & Dao *C&E* 2026 `PAIRS-SRL`、Liu & Zhang *C&E* 2026 `AMS vs. PMS`）共 12 项机制，严守 **0 新增 Flyway 迁移（24 脚本 / V24）**、**单键 Redis ACL**、**MySQL 8 `ONLY_FULL_GROUP_BY`**、**`/api/ai/compare*` 实验物理隔离** 与 **外部 `Mecha-QA` / `edc` / `Space 1&2` 只读不改**。
- **M1–M4 语义化提交链**：
  1. `a3a3e26`（`docs(spec)`）：纳入四篇顶刊文献全量融合架构设计与执行计划（632 行）。
  2. `35f8ef7`（M1 `feat(ai)`）：落地 `KnowledgeRetrievalEnhancer` ER 关系簇配额与弱目录边降权、`TripleContentOrderingPlanner`（于 `reqCtx.recordKnowledge` 前定序防 `[1]..[N]` 错位）、`KnowledgePromptLinearizer` 双源融合（Top-6/`<=110` 字/`<=660` 字）与独立 `POST /api/ai/compare/literature` 四臂消融接口。
  3. `8dc48ed`（M1 `feat(ai)`）：落地 `AdaptiveMetacognitiveScaffoldPolicy`、`AclSafeRedisScaffoldStateStore`（`slp:as:scaf:*` 单键 ACL）与 `AgentObservabilityModels.ScaffoldingMetrics` 兼容扩展。
  4. `002c08c`（M2 `feat(learning)`）：落地 `RecommendationService` 红/黄/绿自主权与防盲刷路由、`StudyPlanService` 先修就绪排序、`KnowledgePathPlanner` 逆向 BFS 裁剪减负统计与 `CognitiveDiagnosisService` 章节掌握度汇总。
  5. `9ea92d1`（M2 `feat(experiment)`）：落地 `CognitiveLoadCodec` 零迁移编解码、`ExperimentMetrics` `km`/`eKm`/`rKM`/`entityOrderScore`、`FixedExperimentSuite` `2026.2` 多事实案例、`AiExperimentController`/`ExperimentTaskService` 拦截 `KG_LITERATURE + includeAblations=true` 与 `EvaluationMapper` `MAX(s.feedback)` + 匿名数值 CSV 导出。
  6. `da8d08c`（M2 `test(learning)`）：补齐 4 项后端 M2 契约测试（`FixedExperimentSuiteTest`、`ExperimentTaskServiceTest`、`RecommendationAutonomyTest`、`StudyPlanMapperIntegrationTest`），JDK 21 四模块达到 **615/615 passed**（`5 + 317 + 280 + 13`）。
  7. `27bb8e0`（M3 `feat(frontend)`）：完成 `types.ts`/API 对齐、`RecommendationsView.vue` 自主权三色与一键入计划、`CognitivePathwayPanel.vue` 章节横向对比与裁剪横幅、`StudyPlanView.vue` 采纳徽章与阶段反思条及 3 套 Vitest 回归测试。
  8. `ac5004b`（M3 `feat(frontend)`）：完成助教页 `scaffold_state` / L3 自检门禁 / PMS 一句话费曼微反思卡、`ExperimentsView.vue` & 图表/网格 `KG_LITERATURE` 四臂 5 系列展示、`ExperimentTaskAdminView.vue` 禁用非 `METHODS` 消融（还原并追加 `ExperimentTaskAdminView.test.ts` 至 12/12）、`EvaluationView.vue` `role="radio"` 三维负荷、`EvaluationAdminView.vue` 12 列 1280×800 防溢出表格、`AdminAgentObservabilityView.vue` 脚手架统计面板、`TutorStepHintCard.test.ts`、`TutorScaffoldReflection.test.ts`、`compliance-guard.test.ts` 及 `authenticated-ui-smoke.mjs`（238/238 passed）。
  9. M4 `docs`：全仓同步 7 份核心文档至 V24 终版基线并完成双环境 Compose 与全仓卫生终检。
- **M3 关键排障记录**：
  1. `authenticated-ui-smoke.mjs` 在 `study-plan-hint` 后跳转 `/tutor` 连续 2 次触发 `networkidle` 超时——根因为点击右下角 `.plan-hint-close` 后指针停留在 `TutorAvatarStage` 上触发 `hoverExcited` 与 `waveAltFrame` 每 280ms 切图（`<500ms` 静默窗）；在每次 `page.goto` 前追加 `await page.mouse.move(10, 10)` 彻底根除。
  2. `1280×800` 下 `recommendations-autonomy-srl` 与 `recommendation-reason` 因 `StaggerGroup` 未进入视口保持 `opacity: 0`；切换列表后显式 `scrollIntoViewIfNeeded()` 且末尾恢复 `rec-mode-deck`，消除跨场景状态污染；`tutor-intent-plan-localfs` 在点击遮罩关闭抽屉后补点 `tutor-workspace-toggle` 校验 HITL Local Diff。
  3. `EvaluationAdminView.vue` 新增 3 列后通过保留 `min-width: 680px`、`padding: 10px 8px` 与允许表头换行，确保 12 列在 `1280×800` 下零横向溢出。
- **终版全量硬门禁实测结果（Temurin JDK `21.0.13+9`）**：
  - 后端四模块：`learning-common` **5/5**、`learning-service` **317/317**、`ai-service` **280/280**、`learning-gateway` **13/13**，合计 **615/615 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**40/40 passed**；
  - 前端 Vitest（`--maxWorkers=2`）：**132 文件 / 590 用例 passed**（基线 `c05c59d` 为 130 文件，新增 2 文件共 132 文件）；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **96 Vue 文件 / 4,774 处类名 / 429 全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**；全仓 **0 `!important`**；`npm run build` **0 error / 0 chunk warning**；
  - Playwright 双视口 UI 冒烟：**238/238 场景 passed**（0 failures / 0 横向溢出，抽检 `1440×900` & `1280×800` 截图后彻底删除 `.ui-visual-review`）；
  - 部署与仓库：`compose.server.yml` & `compose.intranet.yml` `config --quiet` 均 `exit 0`；Flyway 维持 **24** 脚本（**V24**）；7 份核心文档严守可解释规则口径且禁用词扫描 **0 命中**；`git diff --check` 退出码 **0**。

### 文献创新逻辑闭合：`KG-FVA` + `LAS-SRL` + `IE-STAT`（M1–M2，V24，2026-12-24）

- **设计与基线边界**：基于干净 `master`（`8179013` V24）切出独立特性分支 `feat/literature-innovation-closure`，先行沉淀 [literature-innovation-closure-design.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/literature-innovation-closure-design.md)（`f28c235`），聚焦三大可量化闭合机制：`KG-FVA`（纯 JDK 21 声明级符号证据忠实度与矛盾核验 + 无参考实验评测 + 一键修订）、`LAS-SRL`（`GET /api/diagnosis/learner-scaffold-signal` 短期+长期双通道自适应元认知支架 + `P→M→A→F` 跃迁热力矩阵）、`IE-STAT`（Paas 相对教学效率 `E`、`R_GCL`、顺序平衡审计与双条件非参数统计检验），严格保持 **0 新增 Flyway 迁移（维持 24 脚本 / V24）**、**单键 Redis ACL**、**`/api/ai/compare*` 实验物理隔离** 与 **外部 `Mecha-QA` / `edc` / `Space 1&2` 只读不改**。
- **M1–M2 语义化提交链**：
  1. `f28c235`（`docs(spec)`）：纳入 `KG-FVA` + `LAS-SRL` + `IE-STAT` 文献创新逻辑闭合设计规范。
  2. `9de1190`（M1 `feat(common)`）：新增零外部依赖纯 JDK 21 `KnowledgeFaithfulnessAuditor` 与 `FaithfulnessModels`（5 类判定/标签，含 6 项核心单测）。
  3. `eeda5c6`（M1 `feat(learning)`）：扩展 `KG-FVA` 实验无参考指标（`DIRECT` 诚实返回 `null`）、新增 `GET /api/diagnosis/learner-scaffold-signal`（双重 `ROLE_STUDENT` 校验、`slp:diag:scaffold:{userId}` 单键 Redis TTL 与写事件主动 `DEL` 失效），以及 `EvaluationStatistics` / `EvaluationInferenceEngine`（`GET /api/admin/evaluations/compare`，黄金算例验证并严防 `NaN`/`Infinity`）。
  4. `bb2b53d`（M1 `feat(ai)`）：接入 `faithfulness_audited` SSE 核验事件、`LAS-SRL` 400ms 超时可控学情信号双通道融合（豁免文档/Plan/HITL 意图），以及 `AgentObservabilityStore` 旧快照兼容的 `faithfulness` 汇总与 `P→M→A→F` 跃迁统计。
  5. `c2d339d`（M2 `feat(frontend)`）：完成 25 个前端源码、单测与冒烟文件闭环（`TutorAnswerCard` 符号证据忠实度卡片与一键修订、`TutorAgentTracePanel` 学情感知策略、`ExperimentResultGrid`/`ExperimentComparisonCharts`/`ExperimentsView` 无参考忠实度与 `DIRECT` 诚实 `—`、`AdminAgentObservabilityView` 忠实度汇总与 CSS 变量透明度热力矩阵、`EvaluationAdminView` 12 列原表下方独立 Paas `E`/双条件非参数检验面板，以及 `compliance-guard.test.ts` 与 `authenticated-ui-smoke.mjs` 扩展）。
  6. `41af932`（M2 `chore(deploy)`）：对齐 `deploy/compose.server.yml`、`deploy/compose.intranet.yml`、`deploy/.env.server.example` 与 `deploy/.env.intranet.example` 的 4 项新增开关与超时变量（`AGENTSCOPE_FAITHFULNESS_ENABLED`、`AGENTSCOPE_FAITHFULNESS_AUTO_REPAIR_SYNC`、`AGENTSCOPE_SCAFFOLDING_SIGNAL_ENABLED`、`AGENTSCOPE_SCAFFOLDING_SIGNAL_TIMEOUT`），双环境 `docker compose config --quiet` 均退出码 `0`。
  7. Commit 3（M2 `docs`）：清理设计规范尾随空格并同步 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/功能扩展清单.md`、`docs/development/continuation-ledger.md`、`docs/毕业设计工程验收报告.md` 与 `docs/答辩现场演示剧本与故障应急清单.md` 至最新终版实测数据。
- **M2 关键排障记录**：
  1. `ExperimentResultGrid.test.ts` 初始全量误报（`598/599`）：断言 `not.toContain('0.0%')` 误命中了 `ROUGE-L: 40.0%` 的子串；改为精准校验 4 项忠实度 `<dd>` 严格为 `'—'` 且不含 `'%'` 后通过。
  2. `authenticated-ui-smoke.mjs` 初始全量严格模式报错（`236/238`）：管理端观测台新增的 `P→M→A→F` 跃迁热力矩阵同样复用 `.obs-table-wrap`，导致 `.obs-table-wrap` 命中 2 个元素；改为分别定位 `role="region"`（`工具性能统计` 与 `元认知阶段跃迁热力矩阵`）校验零横向溢出后全量通过 **238/238**。
- **终版全量硬门禁实测结果（Temurin JDK `21.0.13+9`）**：
  - 后端四模块：`learning-common` **11/11**、`learning-service` **327/327**、`ai-service` **285/285**、`learning-gateway` **13/13**，合计 **636/636 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**40/40 passed**（`3.459s`，`OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**132 文件 / 599 用例 passed**（`163.86s`）；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **96 Vue 文件 / 4,850 处类名 / 429 全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**；全仓 **0 `!important`**；`npm run build` **0 error / 0 chunk warning**（`3.28s`）；
  - Playwright 双视口 UI 冒烟：**238/238 场景 passed**（0 failures / 0 横向溢出，抽检截图后已彻底删除 `frontend/.ui-visual-review`）；
  - 部署与仓库：`compose.server.yml` & `compose.intranet.yml` `config --quiet` 均 `exit 0`；Flyway 严格维持 **24** 脚本（**V24**）；全部核心文档严守学术合规口径且遗忘算法禁词扫描 **0 命中**；`git diff --check master..HEAD` 退出码 **0**。

### 证据自适应追问—解释对话策略与三臂对照：`EAPD`（Tasks 1–6，V24，2026-12-24）

- **核心研究问题与设计边界**：基于干净 `master`（`a38ac36` V24）切出独立特性分支 `feat/evidence-adaptive-pedagogical-dialogue`，先行沉淀 [2026-12-24-evidence-adaptive-pedagogical-dialogue-design.md](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/docs/superpowers/specs/2026-12-24-evidence-adaptive-pedagogical-dialogue-design.md) 与实施计划（`48e5b8c`），聚焦解决“学习型问答智能体如何依据学生的理解证据选择适当的追问与解释方式，在促进独立理解的同时减少不必要的交互负荷”，严格保持 **0 新增 Flyway 迁移（维持 24 脚本 / V24）**、**单键 Redis ACL**、**`/api/ai/compare*` 实验物理隔离** 与 **外部 `Mecha-QA` / `edc` / `Space 1&2` 只读不改**。
- **语义化提交链**：
  1. `48e5b8c`（`docs(spec)`）：纳入 `EAPD` 架构设计规范与 6 阶段实施计划。
  2. `cf1c641`（`feat(common)`）：在 `learning-common` 新增零外部依赖纯 JDK 21 `PedagogicalModels` 与 `UnderstandingEvidenceAssessor`（主宾共现、关系语义提示、限定词提及、局部子句否定极性与 `META_DESCRIPTIVE_PREDICATE` 边界处理），单测 `18/18 passed`。
  3. `81c41f2`（`feat(ai)`）：升级 `AdaptiveMetacognitiveScaffoldPolicy` 为 7 级优先级 5 动作状态机（含 `maxProbeTurns=2` 硬上限直解、换题清零、`AnswerRequest.pedagogicalOverride`、客观题防套答守卫兼容、单键 Redis `slp:as:ams:feynman-gap:{userId}` 微反思缺口回灌）并扩展 `AgentObservabilityStore` 五动作与平均追问收敛轮次指标。
  4. `839ecb2`（`feat(ai)`）：新增无状态物理隔离三臂对照接口 `POST /api/ai/compare/pedagogical-strategy`（`STRATEGY_ALWAYS_DIRECT` / `STRATEGY_FIXED_PROBING` / `STRATEGY_EVIDENCE_ADAPTIVE`，运行于 `BulkheadDomain.COMPARE_EXPERIMENT`），`ai-service` 全量 `296/296 passed`。
  5. `fd3e907`（`feat(learning)`）：新增零 DDL `ExperimentTaskTypeCodec`（在不改 V14 `ck_experiment_task_type` 检查约束与不加 V25 的前提下透明编解码 `PEDAGOGICAL_STRATEGY`/`KG_LITERATURE`）、`FixedExperimentSuite` `2026.3` 6 案例多状态套件、`ExperimentMetrics.evaluatePedagogicalStrategy` 4 项指标、CSV/JSON 导出列以及 `AiExperimentController` 学生受试组单臂盲化过滤，`learning-service` 全量 `332/332 passed`。
  6. `73c7db7`（`feat(frontend)`）：在 `TutorAnswerCard.vue` / `TutorMessageList.vue` / `TutorView.vue` 落地 `.tutor-mixed-initiative-bar`（`追问预算 1/2`、快捷回应芯片、「跳过追问，直接看完整解释」退路、「已自主补齐核心联系」徽章、「考考关键联系」入口与 `session:changed` 清理），在 `TutorAgentTracePanel.vue` 展示教学动作与 `理解 U / 负荷 L` 胶囊，在 `AdminAgentObservabilityView.vue` 增设五动作分布与收敛统计面板。
  7. `6c6305c`（`feat(experiment)`）：在 `ExperimentsView.vue` / `ExperimentTaskAdminView.vue` / `ExperimentResultGrid.vue` / `ExperimentComparisonCharts.vue` / `experimentExport.ts` 完成 `PEDAGOGICAL_STRATEGY` 三臂对照、6 案例情境徽章、4 项新指标展示与导出、三臂 `conditionKey` 快捷预设、Playwright 双视口 `tutor-eapd-mixed-initiative` + `admin-pedagogical-strategy` 冒烟场景及双环境 `deploy/` 变量对齐。
  8. `720ce27` & 独立五轴代码审查加固提交：同步更新 `README.md` 及 `docs/` 下全部 7 份核心工程与答辩文档，并完成独立代码审查发现项修复（`ExperimentTaskService.addGroup` 三臂 `conditionKey` 强校验 + `AiExperimentController` 学生受试 Fail-Closed `409` 盲法防护、自动 ZPD 无开关陈述句第 2 轮推进与收敛防僵尸态、多概念客观题跨选项追问 `automationBiasGuarded` 保持与桥接靶点延续、`AnswerRequest` 拦截外部 `FIXED_PROBING`、`stripUntrustedBlocks` `tagIdx >= 0` 边界修复与精确 DTO 契约对齐）。
- **关键工程排障记录**：
  1. `UnderstandingEvidenceAssessor` 否定极性溢出与零偏移不可信块防护：仅统计 `predicate` 与 `negation` 限定词（绝不混入含否定背景词的 `evidenceQuote`），学生侧否定词检测收敛至主宾局部窗口 `extractTargetClauseWindow`，豁免 `完整吗`/`对吗` 掌握确认尾缀，并对 `tagIdx == 0` 的前导 `<untrusted_` 块完整剥离。
  2. H2 2.4 `CHECK` 约束连接生命周期：`PedagogicalStrategyExperimentTest` 在执行 MyBatis `SqlSession` 期间保持建表 `Connection` 存活，避免 H2 `ConditionInConstantSet` 因初始会话关闭抛出 `[90098-240]`，真实校验 `V14` `ck_experiment_task_type` 通过且非法列值被拦截。
  3. `vue-tsc -b` 严格空类型修正：`experimentComparisonCharts.ts` 将 `diffPct` 参数签名放宽为 `number | null | undefined`，生产构建 `0 error / 0 chunk warning`。
- **终版全量硬门禁实测结果（Temurin JDK `21.0.13+9`）**：
  - 后端四模块：`learning-common` **18/18**、`learning-service` **332/332**、`ai-service` **298/298**、`learning-gateway` **13/13**，合计 **661/661 passed**（0 失败 / 0 错误 / 0 跳过）；
  - Python Knowledge Bridge（`.venv` `unittest discover`）：**40/40 passed**（`4.242s`，`OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**132 文件 / 608 用例 passed**（`148.02s`）；
  - 静态样式与构建：`scan-vue-classes.mjs --check` **96 Vue 文件 / 4,880 处类名 / 429 全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**；全仓 **0 `!important`**；`npm run build` **0 error / 0 chunk warning**（`2.68s`）；
  - Playwright 双视口 UI 冒烟：**242/242 场景 passed**（0 failures / 0 横向溢出，执行完毕后立即删除 `frontend/.ui-visual-review`）；
  - 部署与仓库：`compose.server.yml` & `compose.intranet.yml` `config --quiet` 均 `exit 0`；Flyway 严格维持 **24** 脚本（**V24**）；全部核心文档严守学术合规口径且禁词扫描 **0 命中**；`git diff --check master..HEAD` 退出码 **0**。

## 2026-12-27 分支 `feat/swarm-p0-p1-hardening`：Swarm P0-01~P0-10 与核心 P1 加固台账（V24，未合入 `master` / 未推送）

- **提交链路**：
  1. `ea0a3ac`：`docs(audit): add verified swarm optimization and innovation report`（5 人专家只读审计报告，严格排除已实现与违反红线项）；
  2. `2dd6123`：`fix(backend,bridge,gateway): resolve P0-01..P0-06 and core P1 security/concurrency/SQL gaps`（35 文件，`+959/-309`）；
  3. `410a1f8`：`fix(frontend): resolve P0-07..P0-10, adopt echarts/core tree-shaking, and harden a11y/1280 layout`（21 文件，`+691/-113`）；
  4. 本次 Commit 4：`chore(deploy,docs): harden compose defaults and refresh 8 core V24 baseline docs`。
- **精确验证数字**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：`learning-common` **19/19**、`learning-service` **340/340**、`ai-service` **302/302**、`learning-gateway` **13/13**，合计 **`674/674`**；
  - Python Bridge：`42/42` passed（`7.542s`，`OK`）；
  - 前端 Vitest：`139` 文件 / **`668`** passed（`TutorView.test.ts` 30/30、`design-system-contract` 12/12、`compliance-guard` 6/6 全绿）；
  - 静态与构建：`scan-vue-classes` **`102` Vue / `5,401` 用法 / `429` 全局类 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`1,117.02 kB` -> `638.49 kB`**, gzip `214.04 kB`, **`-42.8%`**）；
  - Playwright 双视口 UI 冒烟：**`242/242`** passed（`0` 横向溢出，抽检 `1280×800` 单行顶栏/工作区抽屉/观测台双主题截图后彻底删除 `.ui-visual-review`）；
  - Compose/迁移/合规：双环境 `config --quiet` 均 **`exit 0`**；Flyway 严格 **`24`** 脚本；8 份核心文档违规禁词 **`0` 命中**。
- **边界声明**：本分支严格未包含任何 `P2` 新功能，未修改 `master`，未执行 `git push`；待人工验收后合入。

### Swarm P2 零迁移创新收官：`CRAG` + `faithfulness_patch` + `Paas 散点` + `观测交叉筛选`（`feat/swarm-p2-crag-and-paas-visual`，V24，2026-12-27）

- **分支与严格边界**：基于干净 `master`（`b9899d7`）切出 `feat/swarm-p2-crag-and-paas-visual`（暂不合入 `master`、暂不推送远程），严格仅落地 2 项零迁移 `P2` 亮点，**0 新增 Flyway 迁移（维持 24 脚本 / V24）**、**`/api/ai/compare*` 物理隔离**、**单键 Redis ACL**。
- **3 笔语义化本地提交链**：
  1. `4e34166`（`feat(ai,common)`）：新增纯 JDK 21 `CragEvidenceGate`、`CragRetrievalGateSupport`、`FaithfulnessPatchView` 有界流式核校建议（复用 `AgentJsonHelper.invokeSingleTurnText` / `DeepSeekFormatter` / `nativeStructuredOutputWithTools(false)` 并经防泄密清洗）、`AgentObservabilityStore` 6 项 CRAG/patch 计数与旧快照兼容及 `application.yml` 6 项变量。
  2. Commit 2（`feat(frontend)`）：新增 `paasEfficiencyChart.ts`（`ScatterChart`/`MarkLineComponent`/`MarkAreaComponent`）、`TutorAnswerCard.vue` `faithfulness_patch` 折叠核校建议卡、`TutorView.vue` SSE 缓存、`EvaluationAdminView.vue` Paas 二维象限图（双主题 PNG 导出 + `SD==0` 空态）、`AdminAgentObservabilityView.vue` 热力/意图/停止条件交叉筛选与 CRAG/patch 芯片、Vitest 与 Playwright 冒烟扩展（修复 `12.5px -> 12px`、还原 `td[title]`、将冒烟深色散点切换改为真实点击 `theme-toggle-btn`）。
  3. Commit 3（`chore(deploy,docs)`）：对齐 6 项 `AGENTSCOPE_CRAG_*` / `AGENTSCOPE_FAITHFULNESS_STREAM_PATCH_*` 双环境部署变量并刷新全仓 8 份核心文档。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`681/681 passed`**（`23 + 340 + 305 + 13`）；
  - Python Bridge（`.venv` `unittest discover`）：**`42/42 passed`**（`3.847s`，`OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**`140` 文件 / `672` passed**（`172.99s`）；
  - 静态样式、包体积与构建：`scan-vue-classes.mjs --check` **`102` 文件 / `5,433` 用法 / `429` 全局类 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.94s`，`charts` chunk **`667.60 kB`** / gzip `222.80 kB`，较瘦身前 `1,117.02 kB` 净降 **`-40.2%`**）；
  - Playwright 双视口 UI 冒烟：**`242/242` passed**（0 横向溢出，复核深色散点图与交叉筛选截图后清理 `.ui-visual-review`）；
  - 部署与卫生：双环境 `docker compose config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；核心文档禁词 **`0` 命中**。

### 六篇顶会顶刊文献驱动四大创新收官：`JOL` 微校准 + 费曼可教学伴 + HippoRAG 多跳检索 + 建课跨图谱环路/消歧（`feat/six-papers-four-innovations`，V24，2026-12-27）

- **分支与严格边界**：基于干净 `master`（`dac20a5`）切出 `feat/six-papers-four-innovations`（暂不合入 `master`、暂不推送远程），配套 6 篇 OA 顶会顶刊原文 PDF 已下载校验并归档至工作区上级 `主要参考文献/` 目录；全栈严守 **0 新增 Flyway 迁移（维持 24 脚本 / V24）**、**`learning-service` 业务源码零修改**、**单键 Redis ACL**、**`Space 1/2` 与 `/api/ai/compare*` 物理隔离**。
- **语义化本地提交链**：
  1. `80c9be8`（`docs(spec,plan)`）：纳入设计规范 `docs/superpowers/specs/2026-12-27-six-papers-four-innovations-design.md` 与实施计划 `docs/superpowers/plans/2026-12-27-six-papers-four-innovations-plan.md`。
  2. `2ab553b`（`feat(bridge)`）：新增 `ppr_hybrid_ranker.py`（未覆盖词元辅助种子、逆度数惩罚 PPR + Okapi BM25 + 三路加权 RRF）、`scoring.py` 2048 条目 L2 归一化向量 LRU 缓存与按空间失效、双参 `FakeScorer` 兼容以及 `GET /internal/knowledge/graph-snapshot?spaceId=3`（`X-Internal-Token` + `Space 1/2` `403`），Bridge 单测 `46/46 OK`。
  3. `4aec188`（`feat(common)`）：在 `learning-common` 新增零外部依赖纯 JDK 21 `MetacognitiveCalibrationEvaluator`、`KgMisconceptionInjector`（含真实子图防碰撞与 V20 同构四档评分）及 `CrossGraphTopologyAuditor`（正逆先修归一有界 BFS `<=6` 跳环路检测、逆边/极性冲突阻断与 EDC 实体归并建议），`learning-common` 单测 `30/30 passed`。
  4. `e124e47`（`feat(ai,gateway)`）：落地 `TutorCalibrationController`（`POST /api/ai/tutor/jol-calibration`）、`FeynmanTuteeModels` 与 `FeynmanController`/`FeynmanEvaluationService` 学伴挑战及核验端点（零答案泄露、跨生 `404` 隔离、自剧透拦截回退）、`AgentObservabilityStore` 向后兼容 `calibration` 统计、`PptPipelineBridgeClient.fetchSpace3GraphSnapshot` 与 `Iter2TripleExtractionService` 跨图谱审计接入，四模块 Maven `693/693 passed`。
  5. `399a4f1`（`feat(frontend)`）：新增 `buildSingleTurnCalibrationCheck`、`TutorJolCalibrationCard.vue`（正文 `.is-jol-masked` 模糊遮蔽与取消/重跑自动复位）、`FeynmanTeachBackPanel.vue` 学伴挑错双模式（配 `useDelayedLoading` 防快响应频闪与 V20 画像自动同步）、`AdminPptPipelineView.vue` 环路告警与一键规范实体归并、`AdminAgentObservabilityView.vue` 校准芯片及 Playwright 双视口冒烟（`244/244 passed`，目视核验截图后彻底删除 `.ui-visual-review`）。
  6. Commit 6（`chore(deploy,docs)`）：双环境 `compose.*.yml` 与 `.env.*.example` 对齐 `BRIDGE_HYBRID_PPR_ENABLED`、`BRIDGE_SCORING_CACHE_SIZE`、`AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED` 并刷新全仓 8 份核心文档。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`693/693 passed`**（`30 + 340 + 310 + 13`，0 失败 / 0 错误）；
  - Python Bridge（`.venv` `unittest discover`）：**`46/46 passed`**（`3.637s`，`OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**`141` 文件 / `679` passed**（`150.23s`）；
  - 静态样式、包体积与构建：`scan-vue-classes.mjs --check` **`103` 文件 / `5,515` 用法 / `429` 全局类 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.80s`，`charts` chunk **`667.60 kB`**）；
  - Playwright 双视口 UI 冒烟：**`244/244` passed**（0 横向溢出，`.ui-visual-review` 已清空）；
  - 部署与卫生：双环境 `docker compose config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；8 份核心文档违规算法禁词 **`0` 命中**。

### 教学记忆、实证导表与微课/错题闭环四大增强收官（`feat/four-closure-enhancements`，V24，2026-12-28）

- **分支与严格边界**：前序 `feat/six-papers-four-innovations`（`5059fdb`）合入并推送 `origin/master` 后，基于干净 `master`（`5059fdb`）切出 `feat/four-closure-enhancements`（暂不合入 `master`、暂不推送远程）；全栈严守 **0 新增 Flyway 迁移（维持 24 脚本 / V24）**、**`backend/learning-service` 业务源码 0 改动**、**单键 Redis ACL 白名单**、**`Space 1/2` 与 `/api/ai/compare*` 物理隔离**。
- **语义化本地提交链**：
  1. `2fd5f10`（`docs(spec,plan)`）：新增设计规范 `docs/superpowers/specs/2026-12-28-four-closure-enhancements-design.md` 与实施计划 `docs/superpowers/plans/2026-12-28-four-closure-enhancements-plan.md`。
  2. `d3de413`（`feat(ai)`）：落地 F1 `EpisodicMemoryModels`、`AclSafeRedisEpisodicMemoryStore`（`slp:as:mem:{userId}` 单键 `SET EX 7d`、上限 6 条结构化三元组、满 2 次自主验证自动毕业、`ReentrantLock` 有界内存兜底）、`LearnerEpisodicMemoryController`（`ROLE_STUDENT` 双层守卫），并联通 `JOL` 校准、费曼正/逆向核验与 `AdaptiveMetacognitiveScaffoldPolicy` 非剧透辨析提示。
  3. `0d22787`（`feat(ai)`）：落地 F2 `GoldenEvalHarnessService`（0 Token 毫秒级直驱 6 套件 54 例确定性黄金用例 + 单键 `slp:as:eval:latest`）及 F3 `WrongQuestionAnalyzeService` `KG-FVA` 矛盾守卫（剥离学生归因子句防误杀，检出事实矛盾自动回退 `source = "RULE_FAITHFULNESS_GUARD"`）。
  4. `65fc5b5`（`feat(frontend)`）：落地 `TutorEpisodicMemoryPopover.vue`、`domain/goldenEvalExport.ts`（LaTeX `booktabs` 转义三线表与 Markdown 导出）及 `TutorView.vue` / `AdminAgentObservabilityView.vue` 集成与单测。
  5. `5f6cc1f`（`feat(frontend)`）：落地 `MicroLessonEvidenceTopology.vue`（原生有向 SVG 局部拓扑双向联动正文原句）、`MicroLessonView.vue` 课后 `JOL` 模糊遮蔽脱辅校准、`WrongQuestionWorkbenchModal.vue` `KG-FVA` 核验徽章与无字母三元组微检、观测台黄金表顶边框合规样式及 Playwright 双视口冒烟扩展（`246/246 passed`，目视核验截图后彻底删除 `.ui-visual-review`）。
  6. Commit 6（`chore(deploy,docs)`）：双环境 `compose.*.yml` 与 `.env.*.example` 对齐 `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED`、`AGENTSCOPE_EPISODIC_MEMORY_ENABLED` 并刷新全仓 8 份核心文档。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`701/701 passed`**（`30 + 340 + 318 + 13`，0 失败 / 0 错误）；
  - Python Bridge（`.venv` `unittest discover`）：**`46/46 passed`**（`6.329s`，`OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**`144` 文件 / `688` passed**（`156.86s`）；
  - 静态样式、包体积与构建：`scan-vue-classes.mjs --check` **`105` 文件 / `5,604` 用法 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.98s`，`charts` chunk **`667.60 kB`**）；
  - Playwright 双视口 UI 冒烟：**`246/246` passed**（0 横向溢出，`.ui-visual-review` 已清空）；
  - 部署与卫生：双环境 `docker compose config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；8 份核心文档违规算法禁词 **`0` 命中**。

### 五项文献创新全栈融合收口（`feat/literature-five-innovations`，V24，2026-12-29）

- **协作与交付模式**：4 位并行作者物理隔离开发（`@bridge-hipporag2`、`@ai-author`、`@learning-author`、`@frontend-author`），由 `@qa-verifier` 执行跨端契约核验、全栈门禁实测、双视口 UI 验图、文档对齐与 4 笔本地原子提交（严禁 `git push`）。
- **契约核验修复**：审查发现 `SrlProcessMiningAnalyzer.java` 中 `METACOGNITIVE_LAZINESS_RISK` 推荐路由 `/tutor?mode=feynman` 与 `TutorView.vue` 实际监听的 `route.query.activity` 不一致，已最小对齐修复为 `/tutor?activity=feynman` 并同步更新前后端单测。
- **4 笔语义化本地原子提交**：
  1. `feat(pedagogy-kg): add BEKO teacher QA Space 3 feedback loop and AlgoBo belief-state tutee quiz`（第一批 A1+B1）；
  2. `feat(bridge): upgrade Space 2/3 PPR to HippoRAG 2 passage-phrase bipartite graph with recognition filter`（第二批 C1-HippoRAG2）；
  3. `feat(analytics): add FOMM SRL process mining and 3D cognitive load behavioral cross-calibration`（第三批 C1-SRL+CL）；
  4. `docs: sync five literature innovations, API contracts, and verified test baselines`（8 份核心文档与冒烟脚本）。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`746/746 passed`**（`30 + 359 + 344 + 13`，0 失败 / 0 错误 / 0 跳过）；
  - Python Bridge（`.venv` `unittest discover`）：**`54/54 passed`**（`4.016s`，`OK`）；
  - 前端 Vitest（`--maxWorkers=2`）：**`145` 文件 / `709` passed**（`158.05s`）；
  - 静态样式、包体积与构建：`scan-vue-classes.mjs --check` **`105` 文件 / `5,796` 用法 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.67s`，`charts` chunk **`667.60 kB`**）；
  - Playwright 双视口 UI 冒烟：**`246/246` passed**（`5m16s`，0 横向溢出 / 0 `pageerror`，目视验图后 `.ui-visual-review` 已彻底删除）；
  - 部署与卫生：双环境 `docker compose config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；`git diff --check` 退出码 **`0`**；8 份核心文档禁用词 **`0` 命中**。

### 八项国内外前沿论文与开源机制全栈落地收口（`feat/eight-literature-innovations`，V24，2026-12-29）

- **文献归档**：于上级 `主要参考文献/` 新增 **12 篇** arXiv 开放获取 PDF（均校验 `%PDF-` 文件头与体积，目录现共 `26` 篇 PDF）与 `新增八项顶会前沿创新与参考文献映射导读.md`。
- **语义化本地提交链（严禁 `git push`）**：
  1. `bb13bbb`（`feat(teacher-copilot,question-bank)`）：`#5` Tutor CoPilot 教师答疑分层草稿副驾驶 + `#6` KAQG/KGGDG/KGQuest 图谱约束变式题草稿工厂（对齐 V12 `DRAFT` 导入 JSON 格式）。
  2. `43f2f70`（`feat(bridge,observability)`）：`#7` LightRAG 双层社区检索（`community_index.py`，`Space 1`/`top_k=0` 隔离）+ `#8` Dialogue-KT 轨迹与 Classroom Simulacra 4×3 仿真压测及 LaTeX 导表。
  3. `1ac0fab`（`feat(concept-map,goal-path)`）：`#1` 学生自建概念图双对齐诊断 + `#2` GenMentor 目标技能缺口与预算冲刺路径规划。
  4. `f8087fa`（`feat(rubric,debate)`）：`#3` 开放案例 KG-Rubric 透明采分（含中文相邻分句主语省略识别）+ `#4` OpenMAIC 双视角工程微研讨沙盒 + `TutorAgentOrchestrator` `[宏观主题脉络]` 摘要注入 + `StudentSimulacraServiceTest`。
  5. 批次 5（`chore(deploy,docs)`）：部署环境变量对齐、辩论面板语义页头修正、Playwright UI 冒烟与 8 份核心文档同步。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`769/769 passed`**（`40 + 361 + 355 + 13`，0 失败 / 0 错误 / 0 跳过）；注：`repackage` 因本机运行中的旧服务进程占用 JAR 锁，未强杀用户进程。
  - Python Bridge：**`56/56 passed`**（`4.708s`，`OK`）。
  - 前端 Vitest：**`146` 文件 / `717` passed**（`189.76s`）。
  - 静态样式、包体积与构建：`scan-vue-classes` **`113` 文件 / `6,008` 用法 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`667.60 kB`**）。
  - Playwright 双视口 UI 冒烟：修复 `TutorDebateSandboxPanel` 语义页头后全量重跑 **`252/252` passed**（0 横向溢出 / 0 `pageerror`），目视验图后 `.ui-visual-review` 已清空。
  - 部署与卫生：双环境 `docker compose config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；`git diff --check master..HEAD` 退出码 **`0`**；8 份核心文档禁用词 **`0` 命中**。

### 软件工程专业特色创新与工程性能优化收口（`feat/se-clinic-modeling-faded-opt`，V24，2026-12-29）

- **主分支基线推送与文献归档**：已将 `feat/eight-literature-innovations` fast-forward 至 `master`（`2f819b5`）并成功推送 `origin/master`；基于 `2f819b5` 切出 `feat/se-clinic-modeling-faded-opt`；于上级 `主要参考文献/` 新增 **5 篇** arXiv 开放获取 PDF（`2507.23470`、`2412.17200`、`2410.08922`、`2405.04645`、`2401.11314`，共 `31` 篇 PDF）及映射导读文档。
- **语义化本地提交链（新分支暂不推送）**：
  1. `3928387` `perf(full-stack)`: `O1`（3D 懒加载、Markdown 引用对齐记忆化、图表 `ResizeObserver`）+ `O2`（观测台异步合并刷盘、Bridge Session 小池化）+ `O5`（`scripts/rebuild-backend.ps1`）。
  2. `ae83d6c` `feat(se-pedagogy)`: `F-New-1`（`.mmd` 建模语义双诊断）+ `F-New-2`（静态代码坏味道走查诊所与反事实重构 Diff）。
  3. `a8a9f12` `feat(pedagogy-closure)`: `F-New-3`（三阶渐隐式样例减负实训）+ `F-New-4`（教师端班级共性迷思热力叠加与一键干预）+ `F-New-5`（AI 助教反事实边界追问微挑战）。
  4. `4baa223` `feat(observability)`: `O4` 扩充 `GoldenEvalHarnessService` 至 `10` 套 **`78`** 例（`2026.5-Golden-78`）。
  5. `ddbb29c` `refactor(tutor)`: `O3` 无损抽离 `TutorPromptContextAssembler`、`useTutorStepHintState`、`useTutorUnresolvedEscalation`。
  6. 批次 5（`chore(docs,ui-smoke)`）：修复 2 处 1 行前端单测瑕疵、新增 `seClinicAndOptInnovations.test.ts`、扩充 Playwright 冒烟至 `256/256` 并刷新 8 份核心文档。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`786/786 passed`**（`49 + 362 + 362 + 13`，`01:27 min`）。
  - Python Bridge：**`57/57 passed`**（`5.515s`，`OK`）。
  - 前端 Vitest：`148` 文件 / `724` 用例（修复 2 处后定向复跑 `29/29 passed`）。
  - 样式、包体积与构建：`scan-vue-classes` **`118` 文件 / `6,149` 用法 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`charts` `667.60 kB`，`graph-three` `565.99 kB` 异步拆离）。
  - Playwright 双视口 UI 冒烟：**`256/256 passed`**（0 横向溢出 / 0 `pageerror`），目视验图后 `.ui-visual-review` 已清空。
  - 运维与卫生：`scripts/rebuild-backend.ps1 -DryRun` 退出码 **`0`**；双环境 `docker compose config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；`git diff --check master..HEAD` 退出码 **`0`**；8 份核心文档禁用词 **`0` 命中**。


## 2026-12-30 第十二阶段：全栈加固闭环、包体积瘦身与 V 模型综合工坊（`feat/stage12-hardening-closure-vmodel`，V24）

- **本地提交清单（严格未执行 `git push`）**：
  1. `d96a159` `fix(common,platform,bridge,deploy)`: 规则引擎防剧透/否定窗/Mermaid 归一化、教师看板真实先修边、Bridge 写锁+信号量+防连坐+双检锁、`compose.intranet`/`compose.server` 2B 快速档与 `512m` 舱壁收紧。
  2. `65cbf8c` `feat(ai,gateway)`: 有界 LRU 缓存、观测单键 `slp:as:obs:overview` 收口与 POJO 默认同步刷盘、协作者无损拆分、学生端依赖脱敏、第 10–11 阶段记忆/轨迹/观测闭环、网关按 `userId` 分桶限流。
  3. `c27ee86` `fix(frontend)`: 修复 `FadedWorkedExampleModal` 弹窗壳、`TeacherQaCopilotBar` 切单防串稿、`TeachingMisconceptionOverlayPanel` 先修箭头与 `knowledgePointId` 绑定、9 组件竞态/切号/A11y 补齐、概念图直连与空态 UML 直测、首页四步闭环导览与 `CommandPalette` 扩充、彻底移除 `element-plus` 与动态 `@antv/g6` 减包。
  4. `0535ea6` `feat(common,ai)`: 新增黑盒 EP/BVA、SRS 需求歧义诊所、图谱 Parsons 拼装后端 3 套模块及单测，黄金基准升级 `2026.6-Golden-96`（13 套 96 例）。
  5. `c319126` `feat(frontend)`: 新增 `BlackBoxTestLabPanel`、`SrsAmbiguityClinicPanel`、`KgParsonsPuzzlePanel`、`SeLifecycleStudioPanel` 挂载 `PracticeView` 第 5 Tab，观测台新增 `obs-pedagogy-labs-card` 与 96 例回归文案，新增 `seVModelStudioAndClosure.test.ts`。
  6. 批次 6（`chore(docs,ui-smoke)`）：恢复 `TutorDebateSandboxPanel` 语义化 `<h1>`、`authenticated-ui-smoke.mjs` 扩充至 `258/258 passed` 并目视抽检后删除 `.ui-visual-review`，下载校验 5 篇 arXiv PDF 与映射导读，刷新 8 份核心 V24 文档。
- **终版全量硬门禁实测结果**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`806/806 passed`**（`61 + 363 + 368 + 14`，0 失败 / 0 错误 / 0 跳过）。
  - Python Bridge：**`61/61 OK`**（`5.571s`）。
  - 前端 Vitest：**`149 文件 / 728 用例 passed`**（`165.16s`，改回 `<h1>` 后定向复跑 `26/26 passed`）。
  - 样式、包体积与构建：`scan-vue-classes` **`122` 文件 / `6,344` 用法 / `0 missing classes`**；`!important` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.97s`，`element-plus` chunk 归零、`SeLifecycleStudioPanel` `24.78 kB`、`charts` `667.60 kB`、`graph-three` `565.99 kB`）。
  - Playwright 双视口 UI 冒烟：**`258/258 passed`**（0 横向溢出 / 0 `pageerror`），抽检后 `.ui-visual-review` 已删除。
  - 部署与合规：双环境 Compose `config --quiet` 退出码 **`0`**；Flyway（排除 `\target\`）严格 **`24`** 脚本；`git diff --check master..HEAD` 退出码 **`0`**；8 份核心文档禁词 **`0` 命中**。

## 2026-12-31 V25 每日双轨签到与学习徽章（`feat/v25-daily-checkin` → `master`）

- **基线与提交清单**：自 `108bd01` 切出 `feat/v25-daily-checkin`（设计规范与实施计划 `f972891`），按 7 个任务推进：`5001303`（V25 专表、Redis 键与 `ComplianceGuardTest` V25 断言）、`8a31fb3` + `11af1aa`（`checkin` 领域服务、目录、控制器及独立短事务隔离）、`8fccea0`（阅读/满 3 题/复习/闪卡 4 个 `afterCommit` 钩子）、`991ceb2` + `de28975`（前端 API 与 `useCheckinState`）、`2fe814a` + `7f3d253`（`CheckinBadgeGrid` 与 `CheckinCalendarModal`）、`05528c1` + `18c0840`（顶栏/概览/报告页集成与 helper 去重）、`03580c6`（移除 V25 冗余 `idx_user_checkin_user_date`、对齐设计规范 §4/§5.3 `{YYYY-MM}`、全量门禁与 8 份核心文档刷新）、`6b0d8f2`（修复跨午夜 `activeMonth` 锁死旧月、成功分支清错误与快捷键清历史月），以及补齐 `?` 关窗/焦点/`learning:changed`/历史月与幂等接口/近午夜 TTL 截断边界测试。
- **终版全量硬门禁实测结果**：
  - Flyway 脚本：严格 **`25`** 个 `.sql`（**V25**，递归去重 `25`）。
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`865/865 passed`**（`62 + 412 + 375 + 16`，0 失败 / 0 错误 / 0 跳过）。
  - 前端 Vitest：**`155 文件 / 780 用例 passed`**。
  - 样式、构建与合规：`scan-vue-classes` **`125` 文件 / `6,585` 用法 / `434` 全局类 / `0 missing classes`**；`!important` **`0` 命中**；新增 `.vue <style>` **`0 #hex` / `0 transition: all`**；`npm run build` **`0 error / 0 chunk warning`**（`2.98s`）；8 份核心文档遗忘算法禁用词 **`0` 命中**。
