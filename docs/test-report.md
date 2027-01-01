# 验收与验证报告

日期：2026-11-12。应用位置：D:/develop/PythonProject/pythonallwork/毕设/software-learning-platform。

## 追加验收（2026-11-19）

- 后端使用 Temurin OpenJDK 21.0.13+9 执行 `mvn -f backend/pom.xml test`：learning-service 91 项、ai-service 85 项、learning-gateway 2 项通过，共 178 项，0 失败、0 错误。新增覆盖 F5 自适应专项练习、F6 错因关联、F7 个性化掌握图谱和 F8 阶段性学习报告；F6 的 V8/V9 Flyway 迁移已在本机专用库应用。
- 前端执行 `npm test -- --run`：16 个测试文件、40 项测试通过；`npm run build`（包含 vue-tsc）成功。Element Plus 仅引入必要组件样式；G6/可视化容器仍按页面懒加载，构建保留大 chunk 警告但不影响结果。
- 当前本地 5173、8080、8081、8082 均监听，三个 Java Actuator 健康状态均为 UP。登录后真实 API 冒烟：专项题单返回 5 个候选；掌握图谱返回 8 个节点、7 条先修边；阶段性报告按课程返回 2 个章节、8 个知识点；报告 CSV 返回 200；管理员错因配置读取为空，说明临时冒烟配置已清理。
- F6 真实联调曾发现并修复 `MasteryMapMapper` 注解 SQL 中 XML 实体比较符导致的 MySQL 语法错误；修复后掌握图谱接口再次返回 200。该修复没有修改 NebulaGraph 或 Mecha-QA。
- 本次追加验收未启动 Python Bridge 8999；因此知识图谱/AI 实时检索依赖是否可用仍以单独 Bridge/NebulaGraph 启动状态为准，不把它计入上述学习服务功能的成功证据。
- 本次后续复核已启动并验证 NebulaGraph 与 Python Bridge：Flyway 当前版本为 V9，`quiz_option_diagnosis` 有 27 条课程种子关联；实际图谱检索返回 7 条三元组，图谱接口返回 8 个节点、7 条边。F7 的“全部课程”逻辑修复已通过回归测试和重新打包的运行实例验证。

## 自动化验证

- 后端：JDK 21.0.13+9，执行 mvn -f backend/pom.xml test。学习服务 51 项测试通过，AI 服务 47 项测试通过；总计 98 项，0 失败、0 错误。覆盖认证与刷新轮换、管理员角色、题目答案隐私、无效答案、停用课程、课程进度隔离、前置知识推荐、图谱 HTTP 契约、HTTP/1.1 Bridge 连接、消融安全限制、消息 outbox 拒收、实验指标与用户隔离、模型缺失、对比超时、SSE 取消及安全 ERROR/ASYNC 分派。
- 前端：npm test，5 个测试文件、17 项测试通过；npm run build（包含 vue-tsc）。生产构建成功。
- 构建保留一条 G6 图谱懒加载 chunk 体积警告：约 1.41 MB，gzip 约 406 KB。该 chunk 只在进入图谱页面时加载；非图谱路由保持分块加载。
- PowerShell start.ps1、stop.ps1 和 smoke-test.ps1 通过语法解析。

## 本机真实服务

- start.ps1 已在 JDK 21 下实际启动学习服务、AI 服务、Gateway 和 Vite。四个健康检查通过。
- Flyway 在专用 MySQL 8.0.33 schema software_learning 中成功应用 V4、V5，当前版本 V5。未重置或升级既有 MySQL、Redis、RabbitMQ 或 Nacos 安装。
- learning-service 使用专用 RabbitMQ vhost /software-learning 成功连接。本地答题接口提交并更新错题与推荐，界面数据由 MySQL 返回。
- 在 Docker Desktop 启动本机原有 NebulaGraph Desktop 容器（metad/storaged/graphd 均 healthy），并启动 Mecha-QA/python-knowledge-bridge 的 uvicorn Bridge（8999）。没有重建/删除容器、重置卷、导入数据或写入 NebulaGraph。
- repeatable smoke-test.ps1 对本机 HTTP API 执行认证、管理员、课程内容/阅读进度、题库、无效答案、错题复习、推荐、会话归属与登出检查，18/18 通过。模型已配置时另行验证了模型路径。每次烟测创建唯一 smoke_ 和 isolation_ 学生记录并写入本应用专用库；脚本不会清理用户数据。

## 浏览器人工验证

- 使用真实注册表单创建本地学生账户并查看软件工程课程首页，包含八个可读小节、章节目录、学习目标、正文、延伸阅读和个人阅读进度。
- 提交一题错误答案后，界面显示服务端正确答案/解析、累计次数和错题数量；从错题本打开 questionId + wrongItemId 定向复习，答对后待复习数量归零。
- 推荐页实际展示前置知识优先顺序、当前掌握度与逐项解释。
- Python Bridge/NebulaGraph 离线提示此前曾在服务停止状态验证；本轮重启后，知识图谱页面已实际显示 NebulaGraph 返回的图数据。
- AI 助教的 DeepSeek 缺省密钥处理此前以未配置状态验证；当前已配置 deepseek-flash 并完成了真实直答与图谱增强调用。
- 用户提供的 DeepSeek API Key 已存入本地 .env.local，AI 服务通过兼容端点和 deepseek-flash 实际完成直答测试。模型 Key 仅存放在被 Git 忽略的配置文件中，不进入项目源码。
- /auth/me 的刷新拦截回归由 Vitest 覆盖；使用真实浏览器验证了课程到练习、错题及推荐导航。

## Qwen3.5 LoRA RANKED 接入补充验收（2026-11-18）

- 本地适配器位于 `model-training/local-adapter/best-adapter`，配置对应 `Qwen/Qwen3.5-0.8B`。本机推理服务 `127.0.0.1:8998` 在 RTX 3050 Laptop GPU 上报告 `UP`，Python Knowledge Bridge `127.0.0.1:8999` 同时可用。
- 本地模型直连接口以附带课程三元组的 5 个问题做生成冒烟，5/5 返回非空答案并命中预设关键实体；单题耗时约 0.64–1.39 秒。该检查只验证推理与样例输出，不代表正式准确率。
- 在临时启用 `RANKED_MODEL_ENABLED=true` 的 Java 服务进程中，交互式 RANKED 五个课程知识点全部由 `qwen35-ranked-lora` 完成，五条均为 `EVIDENCE_CHECK_PASSED`。原始问答、选中证据 ID、延迟及未审校标签说明记录在 `model-training/results/qwen35-integration-20261118/ranked-live-cases.json`。
- 浏览器验收截图 `model-training/results/qwen35-integration-20261118/frontend-ranked-qwen.png` 显示 AI 学习助教的 RANKED 交互、Qwen 回答及 7 条图谱证据。实时 SSE 验收顺序为 `status → knowledge → delta → done`，最终事件携带 Qwen 来源与通过校验的答案。
- 隔离与失败策略由 AI 服务测试覆盖：仅交互式 RANKED 使用专用客户端；DIRECT、TRIPLES 和 compare 仍使用默认客户端；Qwen 调用失败不静默切换模型；无充分证据时停止答案生成。本次重新执行 `mvn -f backend/pom.xml -pl ai-service test`，75 项通过、0 失败；`npm test -- --run`，28 项通过、0 失败。
- 回退实测：当前 `.env.local` 保持 `RANKED_MODEL_ENABLED=false`，依赖接口报告 `DISABLED`，Qwen 推理服务仍可单独运行。随后通过本地 RANKED API 实测，来源为 `deepseek-flash`，答案正常且无错误码，耗时 1272 ms；此旧默认路径不生成 Qwen 专用 `grounding` 轨迹。
- 训练标签仍未经教师审校。上述五题和浏览器检查证明模型接入、路由、图谱证据校验与回退行为，不证明课程问答总体准确率或教学效果提升。

## 尚未验证与限制

- 问答实验比较型 RANKED 当前使用 `ranked-grounded-v3`：两阶段证据选择与受限生成，要求回答覆盖每条选中三元组的主体、关系和宾语，并按关系词语义自然组织汉语句子；“规则、类型、方式、形式”等标签关系直接接宾语，“实质、定义、含义”等名词性判断关系使用“是/为”，不机械用冒号替代连接词。服务端逐项校验三元组覆盖，轨迹记录候选、选择、原始回答、校验、调用耗时和 token。新版本与 v2 及更早策略历史分开统计。策略不会为贴近参考答案而补入图谱未收录的例子；文本相似度指标需结合证据覆盖范围解释。准确率与学习效果仍需在固定题集上复测并人工盲评。

- 本轮已启动 NebulaGraph Desktop 原有容器和只读 Python Bridge。图谱接口对“需求分析”返回 8 个节点、7 条边、7 条证据。未重建容器、删除卷、重导入数据或写图；Mecha-QA 源码未修改。
- 实际运行 DIRECT、TRIPLES、RANKED 及四种消融模式，7/7 成功。RANKED Java 返回的 Prompt 与同问题 Python Bridge 返回 Prompt 逐字一致。实验 run 4 和七项人工评分已保存在 MySQL。实时验收摘要见 logs/live-nebula-deepseek-verification.log。
- 验收参考答案和实体由开发验收输入，不构成正式评测集或科学性能结论。ROUGE/BLEU 结果、教师盲评与准确率提升研究仍需准备固定样本和规范。
- 人工浏览器检查在本次开发视口完成；没有独立 Playwright 浏览器矩阵，移动端仍应在项目答辩设备上做最终视觉复核。
- 个人实验评价目前使用有参考答案时的中文字符级 ROUGE-L、有效阶数 BLEU、期望实体召回率以及人工 1–5 分。未实现 LLM-as-a-judge 分数。正式论文需要自行提供固定题集与评分规范并按模型/问题分组评估。
- Redis 当前用于个性化推荐缓存与失效；未实现图谱查询/课程目录缓存。

## 环境依赖

MySQL 8.0.33、Redis 5.0.14.1、RabbitMQ 4.2.3 和 Nacos 2.2.0 为用户本机原有版本，本项目没有修改它们。NebulaGraph Desktop 的 graphd、metad、storaged 原容器通过 Docker Desktop 启动，不重建和不重置卷。当前 Nacos 不在 Gateway 运行路径中。JDK 使用项目启动脚本显式选择的 Temurin OpenJDK 21.0.13+9。

## 优化阶段验收（2026-11-20）

- 基线：`mvn -f backend/pom.xml test` 共 199 项通过（learning-service 105、ai-service 92、learning-gateway 2）；前端 `npm test -- --run` 为 23 个测试文件、48 项通过；`npm run build` 成功，仍保留图谱/Three.js 懒加载 chunk 体积提示。
- 新增 `GET /api/system/status` 聚合状态接口。单元测试覆盖 MySQL 故障导致 `DOWN`、知识图谱故障导致 `DEGRADED`、检查时间和固定依赖顺序；状态响应不包含内部地址、密钥或异常栈。PythonGraphClient 增加只读 `/health` 探测。
- 前端新增状态映射、AI 配置降级合并和 CSV 展平导出测试；新增实验 CSV 导出字段包括运行、策略、模型变体、成功/失败、耗时、ROUGE-L、BLEU、实体召回率、人工评分、回答和错误。
- Playwright 视觉核验：1440×900 桌面依赖状态弹层可打开，390×844 移动视口底部导航位于 `y=782`、高度 62px，`scrollWidth === clientWidth`，未发现横向溢出。使用无效演示令牌时界面显示“请重新登录”，未将服务失败伪装为正常。
- 未修改 Mecha-QA、Python Bridge 代码、模型权重、NebulaGraph 图空间和已执行 Flyway 迁移；本阶段没有新增数据库表。

## 最终回归（2026-11-20）

- 修复新状态服务的 Spring 构造器选择问题后重新执行 `mvn -f backend/pom.xml test`：learning-service 107 项、ai-service 92 项、learning-gateway 2 项，共 201 项通过，0 失败、0 错误。
- 前端重新执行 `npm test -- --run`：26 个测试文件、52 项通过；`npm run build` 成功。图谱/Three.js chunk 体积警告仍存在，但不影响非图谱路由加载。
- 重新打包并启动本项目 Java/Vite 服务后，真实临时账号调用 `/api/system/status` 返回 `overall=UP`，MySQL、Redis、RabbitMQ、knowledge、ai 五项均为 `UP`。
- `scripts/smoke-test.ps1` 完成 18/18 项真实 HTTP 验收，覆盖认证刷新、管理员权限、课程进度隔离、题库答案隐私、答题/错题/推荐、会话归属和退出登录。
- 重新启动过程只停止并启动本项目进程；未停止 MySQL、Redis、RabbitMQ、NebulaGraph 或 Python Bridge，也未修改 Mecha-QA 和图空间。

## Wave 2 前端验收（2026-11-20）

- 前端全量 `npm test -- --run`：29 个测试文件、57 项通过，包含新增上下文路由、Markdown 安全渲染、统一反馈状态和既有课程/图谱/掌握图谱/助教回归。
- 前端生产 `npm run build`：成功；新增共享组件和学习闭环代码通过 `vue-tsc`，仍保留 Three.js 图谱 chunk 体积提示（约 2.06 MB，gzip 约 575 KB），作为 Wave 3 拆分候选。
- 实际浏览器：1440×900 图谱页真实返回 8 个实体、7 条关系，显示节点搜索、2D 工具栏和只读证据抽屉；390×844 课程页无横向溢出，底部导航高度 62px，课程目录、阅读进度、笔记面板和三条上下文快捷入口可见。
- 诚实降级核验：使用无效令牌访问图谱会按现有鉴权逻辑离开业务页；使用真实临时本地账号才进行图谱视觉检查，未通过前端绕过认证或注入静态图谱数据。
- 代码红线核查：RANKED 固定系统提示词未在新增前端组件中展示；推荐文案未使用机器学习知识追踪或已验证学习成效措辞；未采集生理信号；未修改 Mecha-QA、Python Bridge、模型权重、NebulaGraph 图空间或数据库迁移。

## Wave 3 实验与认知负荷验收（2026-11-20）

- 后端全量 `mvn -f backend/pom.xml test`：learning-service 112 项、ai-service 92 项、learning-gateway 2 项，共 206 项通过，0 失败、0 错误。
- 前端全量 `npm test -- --run`：30 个测试文件、58 项通过；`npm run build` 成功。新增覆盖实验导出字段、EvaluationView 延后测验、实验任务进入评估流程、有效阶数 BLEU 和匿名统计。
- 问答实验：服务端新增 `/api/experiments/export` CSV 和 `/api/experiments/export/json` JSON；导出固定问题、实验类型、条件、证据返回顺序、耗时、模型/生成参数、提示词版本/hash、ROUGE-L、有效阶数 BLEU、实体召回率、人工评分和失败状态；提示词正文不导出，RANKED 固定系统提示词不透出。
- 认知负荷评价：V15 新增任务顺序和 assignment 关联字段，允许 `PRE`、`POST`、`DELAYED`、`EQUIVALENT` 测量；管理端按条件展示 n、均值、中位数、标准差、四分位距，并导出去标识化参与者编号、分组、顺序、用时、Paas、前/后/延后测验和反馈数量。
- 学术边界：未采集生理信号；界面没有“已降低认知负荷”的结论性表述；文本相似度、人工评分、Paas 与任务用时分开呈现，不被合并为事实正确性或学习成效。

## Wave 4 后端稳定性、安全与管理台验收（2026-11-20）

- AI 服务全量 Maven 测试：99 项通过，0 失败，0 错误；新增问答策略选择器、grounded 证据规则、空模型输出、空知识证据和流式空答案回归。
- learning-service 全量 Maven 测试：117 项通过，0 失败，0 错误；新增 PythonGraphClient 超时配置、未知学习事件重试/DLQ、已处理事件幂等、学生题目答案投影和错题归属回归。
- learning-gateway 全量 Maven 测试：2 项通过，0 失败，0 错误。后端合计 218 项通过。
- 前端全量 Vitest：30 个测试文件、58 项通过；生产构建成功。新增题库发布确认测试，管理台和报表样式使用统一设计 token。
- 稳定性：AiModelClient 对空文本返回 MODEL_EMPTY；AnswerStreamSession 不再以空答案发送 done；PythonGraphClient 支持 PYTHON_GRAPH_CONNECT_TIMEOUT/PYTHON_GRAPH_READ_TIMEOUT 并拒绝空响应和非法三元组；未知 outbox 事件抛错后按 Rabbit 重试/DLQ 处理，Redis 推荐缓存仍按事务提交后失效。
- 安全：学生题目列表 DTO 不包含 answer/answerJson；错题变更按 user_id 查询；管理员接口保留 ADMIN 方法级鉴权；代码和配置扫描未发现真实 API key、密码、私钥或模型权重，测试中的 sk-* 仅为脱敏字符串断言。
- 管理台：课程/题目启停、题库发布、微课发布增加二次确认；导入 JSON 限制 2MB；课程、错因、题库、微课、教学看板和学习报告使用统一加载/空数据/错误反馈；没有改变外部 Python/NebulaGraph 契约。

## 任务 3：后端核心瘦身、安全与事件韧性验收（2026-11-21）

- AnswerService：456 行 / 29,213 B → 149 行 / 9,248 B；缩减 307 行、19,965 B（约 68.3%）。新增 AnswerSnapshot、AnswerPreparationCoordinator、AnswerExecutionCoordinator、AnswerComparisonCoordinator；原有 REST、SSE、比较矩阵和 RANKED 行为保持兼容。
- 安全修复：评估启动校验 assignmentId 必须属于当前用户；学生实验任务使用不含 userId 的 StudentAssignmentView；题目列表提交前答案字段保护、笔记/会话/错题/复习/计划/报告/实验记录归属查询和管理员角色鉴权均完成代码审计。
- 事件与缓存：掌握度消费成功后在事务提交阶段同时删除 slp:recommendation:{userId} Redis 缓存和 recommendation_snapshot 用户快照；未知 outbox 事件继续拒绝并进入 Rabbit 重试/DLQ；新增重复消费、Redis/快照失效、不可路由消息和缓存损坏降级测试。
- RANKED 合规：后台固定证据约束系统提示词只保留服务端版本/hash/grounding 元数据，不出现在前端源码、实验导出或 Controller 返回的提示词正文中；仓库扫描未发现真实凭据。

## 任务 1：网关、代理与部署路由审计（2026-11-21）

| 链路 | 核查结论 |
| --- | --- |
| frontend/vite.config.ts | /api 统一转发到 127.0.0.1:8080；SSE 使用同一 API 入口，不存在前端直连服务端口。 |
| Gateway AI 路由 | /api/ai/** 优先级 -1，转发到 AI_SERVICE_URL，覆盖 ask、compare、Qwen matrix、micro-lesson、tutor hint、dependencies、matrix-health 和 /ask/stream。 |
| Gateway 学习路由 | /api/** 兜底转发到 LEARNING_SERVICE_URL，覆盖认证、课程、图谱、题库、错题、推荐、报告、实验、评估、管理台等新增接口。 |
| Gateway SSE | connect-timeout=3000、response-timeout=210s；大于 AI 服务 120s SSE 超时，避免网关先断流。 |
| Nginx /api/ | 转发到 127.0.0.1:18084，proxy_buffering off、proxy_request_buffering off、proxy_cache off、X-Accel-Buffering no，读写超时 300s。 |
| Nginx / | 转发到前端 127.0.0.1:18083，前后端入口职责分离。 |
| Compose 环境 | AI_SERVICE_URL、LEARNING_SERVICE_URL、PYTHON_KNOWLEDGE_URL、RABBITMQ_VHOST 均有明确传递；RabbitMQ vhost 与 .env.example、deploy/.env.server.example、Java 配置保持一致。 |
| Flyway | V1–V15 文件连续存在，learning-service 使用 classpath:db/migration 自动执行。 |

GatewayRouteConfigurationTest 当前 5/5 通过，新增路径矩阵覆盖 14 个学习服务路径和 7 个 AI/SSE 路径；Compose config --quiet、部署 Bash 语法检查通过。当前机器未安装 Nginx CLI，因此 Nginx 采用配置文本断言核查，生产机仍需执行 nginx -t。

## 任务 2：前端 CSS 与核心交互精修验收（2026-11-21）

| 项目 | 重构前 | 重构后 |
| --- | ---: | ---: |
| styles-design-system.css | 18,552 B | 16,993 B |
| styles.css | 14,769 B | 12,590 B |
| styles-graph.css | 15,673 B | 13,890 B |
| styles-learning.css | 26,592 B | 23,658 B |
| 合计 | 75,586 B | 67,131 B |

- 巨型视图：AdminView 23,664 → 16,088 B；ExperimentsView 20,350 → 17,689 B；TutorView 17,086 → 15,940 B；PracticeView 15,826 → 11,905 B。
- 新拆分组件：AdminCoursePanel、AdminQuestionPanel、ExperimentResultGrid、TutorModeSelector、TutorAnswerCard、PracticeQuestionCard。
- 前端全量 Vitest：35 个测试文件、64 项通过；npm run build 成功；Three.js chunk 体积警告仍存在但不影响构建。
- 合规核查：LoginView 无敏感凭证；TutorView/TutorAnswerCard 不展示 RANKED 后台固定证据提示词；EvaluationView 保留 V15 顺序与延后测验流程，未采集生理信号且无降低认知负荷结论文案。

任务 3 实测门禁：AI 100 项、learning-service 122 项、learning-gateway 5 项，前端 35 个测试文件/64 项，生产构建成功；git diff --check 通过。前端 RANKED 提示词扫描无命中，凭据扫描无真实凭据。

## 任务 4/5：红线守卫、运行态巡检与最终构建（2026-11-21）

### 新增守卫测试

| 套件 | 新增/覆盖 | 实测结果 |
| --- | --- | --- |
| ai-service | 证据不足不生成答案；grounding 仅输出版本/hash，不输出固定系统提示词正文 | `ComplianceGuardTest` 2/2 |
| learning-service | 实验导出不含提示词正文；图谱依赖故障不生成节点；题目提交前不含标准答案；Controller 边界清洗 RANKED 提示词 | `ComplianceGuardTest` 3/3 + `AiExperimentResponseGuardTest` 1/1 |
| frontend | RANKED 标识/约束正文不进浏览器；学术措辞红线；图谱离线态；失败实验不渲染成功回答 | `compliance-guard.test.ts` 4/4 |

### 最终门禁实测

```text
ai-service:       102 tests, 0 failures, 0 errors
learning-service: 126 tests, 0 failures, 0 errors
learning-gateway:   5 tests, 0 failures, 0 errors
frontend:          40 test files, 76 tests passed
npm run build:     success, no chunk-size warning
git diff --check:  passed
CSS !important:   0 matches in the four global stylesheets
```

### Vite 分包对比

| 构建阶段 | 结果 |
| --- | --- |
| 任务 3 基线 | Three.js/图谱相关单块约 2.06 MB，gzip 约 575 KB，存在超限提示 |
| 任务 4/5 最终 | `graph-three` 565.99 kB / gzip 139.14 kB；`graph-g6` 1,366.15 kB / gzip 392.77 kB；另有 `graph-algorithm` 39.03 kB / gzip 10.52 kB；无构建警告 |

阈值调整是在实际供应商拆包完成后将 1.5 MB 作为图谱运行时上限，未通过单纯放大阈值掩盖业务包；Three.js 已从应用大块中独立为图谱路由级懒加载块。

### 真实运行态

使用 `vite preview` 和 Playwright 对 1440×900、1280×800 各访问 14 个入口，共 28 次访问。未登录状态下受保护路由均按设计重定向 `/login`；登录页根节点正常，所有访问无控制台错误、未捕获异常和横向滚动。该巡检证明路由壳和登录入口可加载，不替代已登录真实数据联调。

### 合规结论

本轮未修改外部 Mecha-QA、Python Bridge、NebulaGraph 图空间或模型权重；没有把自动文本指标当成事实正确性，没有采集生理信号，也没有预设认知负荷结论。前端与学习服务源码未命中 RANKED 固定系统提示词标识，凭据扫描未发现真实 API Key、密码、私钥或模型权重。

### 最终 CSS 体积与样式扫描

| 文件 | 当前字节数 | `!important` |
| --- | ---: | ---: |
| `styles-design-system.css` | 16,983 B | 0 |
| `styles.css` | 12,590 B | 0 |
| `styles-graph.css` | 13,890 B | 0 |
| `styles-learning.css` | 23,608 B | 0 |
| 合计 | 67,071 B | 0 |

## 封版前最后精修（2026-11-21）

- 部署模板：Compose 的 46 个变量插值全部能在 `deploy/.env.server.example` 找到；补齐 RabbitMQ vhost、JWT 过期时间、Python 图谱超时、AI 生成参数、Gateway 地址和可选 RANKED/Qwen 参数，模板不含真实密码或 API Key。
- 仓库卫生：Qwen 验收脚本迁移到 `scripts/qwen-ranked-backend-acceptance.ps1` 与 `scripts/qwen-ranked-five-case-acceptance.ps1`；`backend/.idea` 已从 Git 索引移除并加入 `.gitignore`；合规测试移至 `frontend/tests/`，删除 `frontend/src/node-shims.d.ts`。
- API 兼容门面：`frontend/src/api/client.ts` 保留原有 `learningApi` 和导出名，实际请求拆到 11 个业务域模块，现有视图无需更改 import。
- GroundedRankedAnswer 已完成审视；证据规则由 `GroundedEvidenceValidator` 内聚承担，剩余 prompt、模型编排、trace 和失败边界保持在同一策略类，避免无收益拆分；AI 102 项测试通过。
- 新增四个核心主视图测试；前端最终为 40 个测试文件、76 项通过。
- 隔离已登录态 Playwright 在 1440×900、1280×800 各巡检 14 个入口，共 28 次，控制台错误、未捕获异常、横向溢出、空挂载、顶部遮挡和按钮内容溢出均为 0。该结果仅验证前端已登录态渲染与排版，不替代真实全栈后端/图谱联调。

```text
ai-service:       102/102
learning-service: 126/126
learning-gateway:   5/5
frontend:          40 个测试文件 / 76 项
npm run build:     success, 0 chunk warnings
docker compose config --quiet: pass
git diff --check:  pass
```

## 双角色权限与管理工作台收口（2026-11-22）

- 前端路由显式使用 `meta.roles`；学生登录落到 `/dashboard`，管理员登录落到 `/teaching-dashboard`。学生访问管理路由、管理员访问学生路由都会重定向到各自首页并显示轻量角色提示。
- 管理员导航从 7 个平级入口收敛为 3 个：教学总览、内容与题库中心、实验与评价中心。旧 `/admin/*` 路由继续重定向到对应 Tab。
- 后端学生专属控制器增加 STUDENT 角色约束；TeachingDashboard/EvaluationMapper 统计只纳入 STUDENT；实验任务分配拒绝 ADMIN 账号。learning-service 全量测试最终 `128/128`。
- 双角色 Playwright 运行态检查覆盖 28 条路径 × 2 角色 × 2 分辨率，共 `112/112`；角色重定向、控制台错误、横向溢出、默认控件和未样式化表格均为 0。
- 前端最终 `43` 个测试文件、`82` 项通过；生产构建成功且 0 chunk warnings。

## 学习助手多会话对话（2026-11-22）

- 后端新增 `PATCH /api/tutor/sessions/{id}` 会话重命名，并继续执行 `STUDENT` 角色和 `user_id` 归属校验；`TutorSessionServiceTest` 全量 `5/5`，learning-service 全量 `131/131`。
- 前端新增会话列表、消息列表、输入区和助教消息类型；组件测试覆盖会话操作、快捷提问、停止生成、历史 Markdown/证据和失败重试。前端全量 `48` 个测试文件、`92` 项通过。
- `npm run build` 成功，Vite 输出无 chunk warning；ai-service `102/102`、learning-gateway `5/5`。
- 双角色 Playwright 巡检覆盖 28 条路径 × 2 角色 × 2 分辨率，共 `112/112`；无控制台错误、未捕获异常、角色重定向错误、横向溢出、默认控件或未样式化表格问题。该巡检仅验证已登录态前端渲染与排版，不替代真实后端/图谱联调；临时 `.ui-audit/` 已清理。
- 本轮未修改外部 Mecha-QA、Python Bridge、NebulaGraph 图空间、模型权重或凭据；RANKED 固定系统提示词守卫继续通过。

## 教学总览可视化（2026-11-22）

- 新增 `TeachingDashboardCharts.vue` 和 `teachingDashboardCharts.ts`，复用现有 ECharts 依赖渲染学习活动趋势、薄弱知识点掌握度排行；数据完全来自教学看板既有响应，不修改后端接口或匿名统计口径。
- 定向测试：`teachingDashboardCharts.test.ts` 与 `TeachingDashboardView.test.ts` 共 `2` 个文件 / `3` 项通过。
- 前端全量回归：`44` 个测试文件 / `84` 项通过；`npm run build` 成功，输出无 chunk warning。
- 双角色 Playwright：`node scripts/authenticated-ui-smoke.mjs` 覆盖 28 条路径 × 2 角色 × 2 分辨率，共 `112/112`；无控制台错误、页面异常、横向溢出、默认控件或未样式化表格问题。报告只验证已登录态前端渲染与排版，不替代真实后端/图谱联调；临时 `.ui-audit/` 已清理。

## 平台重构与终版验收测试报告（2026-11-24）

本章节记录平台重构全阶段（M1～M4）完成后的最终全量自动化测试与运行态验收数据。所有指标均基于当前工作区真实执行并校验通过。

### 1. 执行环境与基准命令

- **操作系统**：Windows 11 (PowerShell 7)
- **Java 环境**：Temurin OpenJDK 21.0.13 (`D:\develop\Java\temurin-21\jdk-21.0.13+9`)
- **Node.js 环境**：v20+ / npm 10+
- **测试执行命令**：
  ```powershell
  # 1. Java 后端三模块全量回归
  $env:JAVA_HOME = "D:\develop\Java\temurin-21\jdk-21.0.13+9"
  $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
  mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"

  # 2. 前端单元与集成测试（Vitest）
  cd frontend
  npm test

  # 3. 前端 AST 幽灵类名扫描
  node scripts/scan-vue-classes.mjs --check

  # 4. 前端生产打包构建
  npm run build

  # 5. 双角色运行态视觉巡检（Playwright UI Smoke）
  node scripts/authenticated-ui-smoke.mjs

  # 6. Docker Compose 配置静态校验
  docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet
  ```

### 2. 测试套件结果汇总

| 类别 / 模块 | 涉及范围 / 测试文件 | 执行用例数 | 通过数 | 失败 / 错误 | 状态 |
| --- | --- | ---: | ---: | ---: | --- |
| **Java** `learning-service` | 44 个测试类（含 M3 新增认证/密码、实验分组流转、受限实验、固定案例目录等） | 175 | 175 | 0 / 0 | **PASSED** |
| **Java** `ai-service` | 20 个测试类（含 GroundedEvidenceValidator、ComplianceGuard 等） | 102 | 102 | 0 / 0 | **PASSED** |
| **Java** `learning-gateway` | 1 个测试类（GatewaySecurityTest 鉴权路由边界） | 5 | 5 | 0 / 0 | **PASSED** |
| **Java 后端总计** | **65 个测试类** | **282** | **282** | **0 / 0** | **100% PASSED** |
| **前端** Vitest 单元/集成 | 56 个测试文件（组件状态机、API 客户端、合规守卫、草稿防丢拦截等） | 189 | 189 | 0 / 0 | **100% PASSED** |
| **前端生产构建** | Vite 生产编译（Rolldown / Three.js 与 G6 独立分包） | - | - | 0 chunk warnings | **SUCCESS** |
| **AST 幽灵类名扫描** | 49 个 SFC 视图组件，1,155 处模板类名引用 | 1,155 | 1,155 | 0 缺失 | **100% MATCH** |
| **UI Smoke 视觉矩阵** | 29 条页面路由 × 双视口 × 双角色 + 4 个专项业务场景 | 170 | 170 | 0 异常 | **100% PASSED** |

### 3. API 隔离运行态巡检 vs 真实后端联调分栏说明

为确保工程与学术陈述的诚实性，测试体系明确区分以下两类运行验证：

| 验证维度 | 机制与数据源 | 覆盖范围与断言目标 | 结论边界（不越界声明） |
| --- | --- | --- | --- |
| **API Fixture Smoke 运行态巡检** (`authenticated-ui-smoke.mjs`) | 使用 Vite Preview 独立测试服务器，通过 Playwright 注入规范化双角色认证状态与最小合法 JSON Fixture。 | 覆盖 1440×900 和 1280×800 两种视口下 29 条页面路由（含 Canonical 路由与 302 重定向），以及学生受限实验、密码修改弹窗、草稿防丢拦截、A→B 顺序展示等 4 个专项场景（共 170 场景）。断言 0 控制台错误、0 未捕获异常、0 布局横向溢出、0 默认原生控件泄漏。 | **仅验证前端 DOM 挂载、响应式排版契约与双角色路由守卫有效性**；不替代真实全栈高并发/分布式图谱环境联调。 |
| **Real Backend Integration 自动化集成测试** | 基于 Spring Boot Test 与 H2 内存数据库，在真实 Spring 上下文中运行 HTTP/Service 链路。 | 覆盖密码修改与 Refresh 令牌级联撤销、实验分组与任务顺序权威控制、学生作答与答案服务端隔离、固定案例目录只读访问等业务契约。 | 验证业务核心状态机与数据安全隔离契约；**独立 MySQL/NebulaGraph/Qwen API 真实线上联调在此单元/集成套件中标记为 `not run`**（需专用外部网络与容器基础设施）。 |

### 4. 运行态 Smoke Matrix 覆盖明细（170 场景）

- **视口配置**：桌面基准（`1440×900`）与笔记本基准（`1280×800`）。
- **角色分布**：
  - **学生端角色（STUDENT）**：85 个场景（含 5 大核心学习模块、受限实验运行页 `/experiment-run`、任务顺序展示、密码修改安全弹窗、草稿离开确认等）。
  - **管理员角色（ADMIN）**：85 个场景（含教学总览、内容与题库中心、实验与评价中心 3 大工作台及 Tab 切换、权限拦截越权回到首页等）。
- **专项场景实测结果**：
  1. **学生受限实验运行页**：成功隔离参考答案与评分 Rubric，不向学生端暴露；
  2. **实验组评估顺序**：学生任务卡片权威展示 `顺序 A→B`；
  3. **未保存草稿离开拦截**：表单处于 dirty 状态时准确弹出离开确认对话框，防止意外丢弃；
  4. **修改密码安全对话框**：新旧密码一致性及必填校验完全符合安全交互规范。
- **巡检结论**：170 场景全部通过，无控制台错误，无水平滚动条溢出，巡检生成的临时截图目录 `.ui-visual-review` 已自动清理。

### 5. 全局四份 CSS 体系与代码卫生扫描

| 文件 | 精确字节数 (Bytes) | `!important` 次数 | 核心职责归属 |
| --- | ---: | ---: | --- |
| `styles-design-system.css` | 28,734 B | 0 | 全局 Design Tokens、排版规范、状态语义色、原子工具类 |
| `styles.css` | 15,535 B | 0 | 基础通用布局、导航栏、顶部栏、弹窗卡片与通用反馈骨架 |
| `styles-learning.css` | 11,389 B | 0 | 学习中心、微课、练习、测试与评估向导等业务样式 |
| `styles-graph.css` | 3,297 B | 0 | 知识图谱画布容器、图谱抽屉与缩放工具条专用样式 |
| **四 CSS 合计** | **58,955 B** | **0** | **全仓 Vue SFC 与全局样式 `!important` 严格清零** |

- **样式契约验收**：通过 `frontend/tests/design-system-contract.test.ts` 自动化断言四文件全部存在、加载顺序一致，且全仓 `frontend/src` 中 `!important` 出现次数为 **0**。四份样式表完整覆盖 5+3 路由体系与复杂业务交互，无冗余幽灵样式。

### 6. 数据库迁移与安全凭据合规核验

- **数据库迁移版本状态**：
  - 当前 Flyway 迁移链已包含 `V16__add_task_group_order.sql`，支持 `task_group_order` 组间评估顺序字段与实验任务状态机持久化；
  - **基线说明（2026-11-24 M1–M4 快照）**：截至 2026-11-24 收口时终版 Schema 为 V16，真实 MySQL 端到端迁移在当时标记为 `not run`；此后 2026-11-25 在 `feat/learning-enhancements` 分支已新增并实测应用 V17（见下文终版章节）。
- **安全与学术合规守卫**：
  - `compliance-guard.test.ts`（4/4 通过）：严禁向前端暴露任何系统内部固定提示词（如 RANKED 标识或具体 Prompt 正文）；严禁在界面与报告中出现“降低认知负荷”、“采集生理信号”等无依据的越界学术宣称；
  - 敏感凭据扫描：本地执行全仓正则与敏感词排查（`Get-Command gitleaks` 在本地 Windows 环境未安装，标记为 `not run`；已通过 `rg` 针对各类 API Key、Token、私钥和密码模式全面排查），全仓仅包含测试用 Mock 占位符（如 `dummy-token`、`test-password`），无任何真实线上凭据泄露。
- **Docker Compose 配置合规**：
  - 运行 `docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet` 退出码为 0，46 个环境变量全部与模板规范严格对齐。

## 学习增强终版增量验收与真机联调封口报告（2026-11-25）

本章节汇总 `feat/learning-enhancements` 分支在完成【句子级知识图谱内联引用联动】、【软件工程 Mermaid 交互图表渲染】、【V17 双值掌握度（历史峰值 + 14 天半衰期衰减保持度）与遗忘预警】及【费曼“以教促学”图谱对照自检】四项增强，并完成真机全栈增量联调与 `d6b816d` 定点修复后的终版实测结果。

### 1. 终版全量自动化测试与静态扫描基线

| 验收维度 | 验证命令与范围 | 实测结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端总体验收** | `mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **311/311 passed** | **100% 通过** |
| ├─ `learning-service` | 含 `KnowledgeMasteryPeakMigrationTest`、`MasteryRetentionPolicyTest` 等全部测试 | 192/192 passed | 0 失败 / 0 错误 |
| ├─ `ai-service` | 含 `FeynmanEvaluationServiceTest`（提交 `d6b816d` 新增配额与截断清洗回归后由 113 增至 114）、`FeynmanControllerTest`、`AiSecurityConfigTest` | 114/114 passed | 0 失败 / 0 错误 |
| └─ `learning-gateway` | `GatewayRouteConfigurationTest`（含 `/api/ai/feynman/evaluate` 与 SSE 路由匹配） | 5/5 passed | 0 失败 / 0 错误 |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2` | **61 文件 / 237 项 passed** | **100% 通过** |
| **AST 模板类名扫描** | `cd frontend; node scripts/scan-vue-classes.mjs --check` | 53 个 Vue 文件 / **1,552** 处用法 / **0 missing classes** | **100% 匹配** |
| **Playwright 视觉冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（1440×900 与 1280×800 双视口） | **180/180 场景 passed** | **100% 通过** |
| **前端生产构建与 CSS** | `npm run build` 及 `git grep -n "!important" frontend/src/` | 构建 0 error / **0 chunk warning**；四份全局 CSS 共 **66,159 B**，全仓 `!important` 为 **0** | **通过** |

- **全局 CSS 精确字节基线**：`styles-design-system.css`（30,169 B）、`styles.css`（20,374 B）、`styles-learning.css`（11,389 B）、`styles-graph.css`（4,227 B），全仓 `!important` 严格为 `0`。

### 2. 真实全栈增量联调核验记录（两轮实测与定点修复）

在真实本机环境（Windows 11 / Temurin JDK 21.0.13+9 / MySQL 8.0.33 `software_learning` / Redis / RabbitMQ / NebulaGraph Desktop `9669` / 只读 Python Bridge `8999` / DeepSeek `deepseek-flash`）依次打包最新 JAR 并执行以下实测：

1. **真实 MySQL 8 Flyway V17 迁移与双值掌握度接口**：
   - `learning-service` 启动日志实时记录 `Migrating schema software_learning to version "17 - knowledge mastery peak"` -> `now at version v17 (00:00.205s)`；
   - `flyway_schema_history` 中 `version=17, success=1`；`knowledge_mastery.peak_mastery`（`decimal(5,2) NOT NULL DEFAULT 0.00`）创建且 12 条既有记录自动回填 `peak_mastery = mastery_score`（包括基线用户 `user_id=1` `student_f2021a07` 的 `33.33 -> 33.33`，并通过管理员接口 `GET /api/admin/users/1/profile` 只读核对基线档案；严守凭据边界未重置其密码或伪造 JWT）；
   - 通过网关调用 `GET /api/dashboard/overview`、`GET /api/knowledge/mastery-map`（8 节点）与 `GET /api/knowledge/learning-path?targetId=2` 均返回 `200 OK`，完整携带可选双值字段 `peakMastery`、`effectiveMastery`、`daysSinceLastPractice`、`reviewUrgency`。
2. **费曼在线权限边界、思考模型配额Bug暴露与修复后复验**：
   - **系统状态与鉴权边界**：`GET /api/system/status` 返回 `200 OK`（`overallStatus=UP`，`mysql`/`redis`/`rabbitmq`/`knowledge`/`ai` 均为 `UP`）；匿名调用 `POST /api/ai/feynman/evaluate` 返回 `401 Unauthorized`；管理员账号 `slp_admin` 越权调用返回 `403 Forbidden`；
   - **第一轮真机暴露 Bug 与定点修复（`d6b816d`）**：首轮真机联调发现 `deepseek-flash` 思考模型单次消耗 `reasoning_tokens=827`，导致默认 `max_tokens=1024` 预算下正文仅输出 752 字符即触发 `finish_reason=length` 截断，且原兜底分支将半截 JSON 原文写入 `misconceptions[0]`。提交 `d6b816d` 后，[FeynmanEvaluationService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/main/java/edu/wfust/learning/ai/FeynmanEvaluationService.java) 显式采用 `FEYNMAN_EVALUATE_MAX_TOKENS = 4096` 并对截断/原始 JSON 片段执行安全中文兜底清洗；
   - **第二轮重新打包复验通过**：热加载 Python Bridge（8999，检索“需求分析”返回 7 条三元组）后，临时学生账号经网关调用 `POST /api/ai/feynman/evaluate` 返回 **`200 OK`**：`coveredPoints` 返回 2 条清晰要点、`missingTriples` 返回 5 条遗漏三元组（全部为真实 `evidenceTriples` 7 条的子集，准确包含《软件需求规格说明书》）、`misconceptions` 返回 1 条自然语言诊断且零 `{` / 残缺 JSON 片段、`followUpQuestion` 可读（36 字符），响应体逐字扫描 **0 后台系统提示词泄露**。
3. **费曼离线诚实降级与环境清理复原**：
   - 临时停止 Python Bridge（8999，`PORT_8999_LISTENING_COUNT=0`）后再次调用 `POST /api/ai/feynman/evaluate`，系统诚实返回 `503 Service Unavailable`（`code="KNOWLEDGE_UNAVAILABLE"`），绝不编造假三元组；
   - 验收结束后已停止全部本轮临时启动的 Java/Python 后台进程（`8080/8081/8082/8999/5173` 监听数均归零），并在 MySQL 事务内按主键精确删除本轮全部临时验证学生账号及其关联记录，确认 `sys_user` 无残留验证用户、`knowledge_mastery=12`、`ai_experiment_run=12`、`learning_evaluation_session=2` 与基线一致。

## V18 架构与开源标杆交互两批次全量验收补充报告（2026-11-26）

在已有 **V18** 数据库架构（含 `V18__flashcard_review_state.sql` 概念闪卡复习表）基线上，于 `feat/oss-benchmark-opt` 分支依次交付第 1 批 4 项纯前端高感知精修（`UI-1` 骨架屏、`UI-2` `?` 快捷键帮助浮层与 `<KbdBadge>`、`FN-1` `[k]` 悬停/聚焦证据气泡、`FN-2` 错题分布与带题干问助教）及第 2 批 2 项毕设高价值新功能（`NF-1` 双概念图谱结构化对比矩阵、`NF-2` 管理端只读知识资产覆盖度体检）；全程严守 **0 新增 Flyway 迁移（维持 V18）** 与 **外部 Mecha-QA/Python Bridge/NebulaGraph 零修改** 红线。

| 验收维度 | 执行命令与范围 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端三模块全量回归** | Temurin JDK `21.0.13+9`，`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **325/325 passed** | **100% 通过** |
| ├─ `learning-service` | 含新增 `AdminCoverageAuditTest`（3 项：匿名 401/学生 403、空课程容错/404、V18 聚合与缺口规则）及 `AdminStudyWorkflowTest`（28 项）等全部用例 | **206/206 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 `FeynmanEvaluationServiceTest`、`AiSecurityConfigTest` 等全部用例 | **114/114 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayRouteConfigurationTest` | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（含 `ContentSkeleton`、`KeyboardShortcutsModal`、`CitationInlinePopover`/`MarkdownContent`/`TutorAnswerCard`、`WrongBookView`、`conceptComparison`、`GraphView`、`AdminCoverageAuditView`、`AdminCentersView`、`design-system-contract`、`compliance-guard`） | **76 文件 / 297 项 passed** | **100% 通过** |
| **AST 模板类名扫描** | `cd frontend; node scripts/scan-vue-classes.mjs --check` | **67** 个 Vue 文件 / **2,233** 处用法 / **0 missing classes** | **100% 匹配** |
| **前端生产构建与 CSS** | `npm run build` 及 `git grep -n "!important" frontend/src/` | 构建 **2.75s**（0 error / **0 chunk warning**）；四份全局 CSS 共 **70,515 B**，`!important` 为 **0** | **通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（含 `tutor-history` 气泡悬停、`wrong-search` 分布筛选、`concept-comparison` 与 `admin-coverage-audit`，`1440×900` & `1280×800`） | **202/202 场景 passed**（`failures: []`、`overflowCount: 0`、`failedCount: 0`，截图抽检后已清空 `.ui-visual-review`） | **100% 通过** |
| **工作区与代码规范卫生** | `git diff --check` | 退出码 **0**（0 处空白格式违规） | **通过** |

## V19 师生答疑实时闭环与学生使用文档专项验收报告（2026-11-28）

在 V18 终版基础上新增 **V19** 数据库迁移（`V19__tutor_unresolved_questions.sql`）并落地【AI 0-三元组未覆盖提问转交教师 -> 管理端解答 -> SSE 实时推送学生】闭环及【学生端专属使用文档（`/guide` + 顶栏 `使用文档` 按钮紧邻 `Ctrl K` 左侧）】，全仓实测验收数据如下：

| 验收维度 | 执行命令与范围 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端三模块全量回归** | Temurin JDK `21.0.13+9`，`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **331/331 passed** | **100% 通过** |
| ├─ `learning-service` | 含 `TutorUnresolvedQuestionMigrationTest`（V18->V19 增量迁移）与 `TutorUnresolvedQuestionWorkflowTest`（401/403、去重幂等、跨生隔离、管理员回复及 SSE 推送验证）等全部测试 | **209/209 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 `AnswerServiceTest` 与 `AnswerStreamSessionTest` 对在线 0-三元组（`knowledgeMatched: false`、零后台提示词泄露）及 503 离线降级的最新回归 | **117/117 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayRouteConfigurationTest`（新增 7 个学生/管理员未解问题及 SSE 路由匹配断言） | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（含 `useTeacherReplyNotifications`、`TutorView` 转交/不误转/已读同步、`AdminUnresolvedQuestionsView`、`AdminCentersView`、`StudentGuideView`、`AppRoleNavigation`、`CommandPalette`、`router-role`、`design-system-contract`、`compliance-guard`） | **83 文件 / 318 项 passed** | **100% 通过** |
| **AST 模板类名扫描** | `cd frontend; node scripts/scan-vue-classes.mjs --check` | **71** 个 Vue 文件 / **2,572** 处用法 / **0 missing classes** | **100% 匹配** |
| **前端生产构建与 CSS** | `npm run build` 及 `git grep -n "!important" frontend/src/` | 构建 **3.09s**（0 error / **0 chunk warning**）；四份全局 CSS 共 **73,609 B**，`!important` 为 **0** | **通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（新增 `student-guide-topbar`、`tutor-unresolved-escalation`、`admin-unresolved-qa` 场景与 `/guide` 角色鉴权路由，`1440×900` & `1280×800`） | **212/212 场景 passed**（`failures: []`、0 按钮挤压、0 横向溢出，目视核检四组截图后已清空 `.ui-visual-review`） | **100% 通过** |
| **工作区与代码规范卫生** | `git diff --check` | 退出码 **0**（0 处空白格式违规） | **通过** |

## V22 终版全项目答辩前全量回归与端到端验收报告（2026-12-07）

在完成 **V21/V22** 错题闭环（`V21__wrong_question_closed_loop.sql`、`V22__wrong_question_indexes.sql`）、跨模块逻辑衔接、缓存/并发加固、轻量化 2D 数字人语音讲题与双环境部署对齐后，于答辩前对 `backend/` 4 个 Maven 模块、`python-knowledge-bridge/`、`frontend/` 与 `deploy/` 执行了全链路真实验收，期间发现的 7 项缺陷已全部当场修复并完成复测清零。

### 1. 全项目实测通过数矩阵

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml -pl learning-common,ai-service,learning-service,learning-gateway test` | **389/389 passed**（01:01 min，exit 0） | **100% 通过** |
| ├─ `learning-common` | `TraceHeadersTest` | **2/2 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 含 `WrongQuestionClosedLoopMigrationTest`（4/4，V21+V22 DDL 与联合索引）、`WrongQuestionClosedLoopServiceTest`（8/8，短事务/防原题绕过/计划同步容错/并发冲突重试/幂等）、`TutorUnresolvedQuestionSeedTest`（2/2，RESOLVED 工单幂等转笔记与闪卡）、`TeachingDashboardServiceTest`（1/1，`commonMistakes` 聚合）等 | **243/243 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 `WrongQuestionAnalyzeServiceTest`（2/2）及问答/流式降级全部用例 | **134/134 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest`（4/4，含 `TtsJwtAuthGlobalFilter`、`GatewayRateLimitGlobalFilter`、`TraceAndSecurityGlobalFilter`）+ `GatewayRouteConfigurationTest`（6/6） | **10/10 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python 桥接服务测试** | `python-knowledge-bridge/.venv`（Python `3.11.16`）；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`（注：`.venv` 未安装 `pytest`，使用内置 `unittest discover`） | **16/16 passed**（6.675s，exit 0） | **100% 通过** |
| ├─ 文档解析与混合检索 | `test_file_parser.py`（7/7）+ `test_hybrid_retrieval.py`（2/2） | **9/9 passed** | 0 失败 / 0 错误 |
| └─ TTS 语音合成防滥用与降级 | `test_tts_service.py`（默认音色锁定、语速钳制、非法/超长拦截、504/503 兜底） | **7/7 passed** | 0 失败 / 0 错误 |
| **AST 模板类名一致性扫描** | `cd frontend; node scripts/scan-vue-classes.mjs --check` | **88** 个 Vue 文件 / **3,829** 处模板用法 / **423** 个全局类 / **0 missing classes** | **100% 匹配** |
| **CSS 与进度基础设施红线全扫** | 四份全局 CSS（`styles-design-system.css` 57,994 B、`styles.css` 28,471 B、`styles-learning.css` 12,246 B、`styles-graph.css` 4,630 B，共 103,341 B）与全站 `.vue`/工具源码静态扫描 | 单 `:root`（**1** 个）、`!important`（**0**）、`transition: all`（**0**）、`.vue <style>` `#hex`（**0**）、非法字号（**0**）、`RealProgressBar.vue`/`useObservableProgress.ts` 假递增 `setInterval`（**0**） | **100% 合规** |
| **前端类型检查与生产构建** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **6,011** 模块转换、**2.90s** 构建完成、0 错误 / **0 chunk warning** | **100% 通过** |
| **前端单元与组件集成测试** | Node `v22.23.2`；`cd frontend; npx vitest run --maxWorkers=4`（含 `WrongQuestionWorkbenchModal.test.ts` 与 `TeachingInterventionFlow.test.ts` 新增回归用例） | **115 文件 / 461 项 passed**（86.20s，exit 0） | **100% 通过** |
| **Playwright 7 大端到端链路核验** | 无头 Chromium + `vite preview` + 全契约 Mock API；覆盖全部 7 大链路（11 个子链），结束立即清理临时脚本且 `.ui-visual-review` 不存在 | **11/11 子链 passed**（全程 `consoleErrors=0`、`pageErrors=0`） | **100% 通过** |
| **部署编排双环境语法校验** | `docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet` 与 `deploy/.env.intranet.example -f deploy/compose.intranet.yml config --quiet` | `serverCompose=0`、`intranetCompose=0` | **100% 通过** |

### 2. 本轮实测发现并修复的缺陷清单（7 项已清零）

1. **`frontend/src/components/WrongQuestionWorkbenchModal.vue`**：修复 `<SpringModal>` 无效属性透传（标题/副标题/最大宽度迁移至内层 `<section role="dialog" aria-modal="true" data-testid="wq-workbench-modal">` 并补充 `[data-testid="wq-workbench-close"]`）、补齐 `<RealProgressBar>` 的 `:value="verifyProgressPercent"` 与 `:current-step`/`:total-steps`、将 `<ContentSkeleton preset="list">` 修正为 `variant="list"` 并补充 `[data-testid="wq-analyze-skeleton"]` 骨架占位，以及将未定义 CSS 变量（`--fs-12..15`、`--surface-subtle`、`--surface-elevated`、`--border-subtle`、`--text-primary`、`--text-secondary`）全部收敛至设计系统令牌。
2. **`frontend/src/views/TeachingDashboardView.vue`**：将未定义 CSS 变量 `--surface-subtle` 与 `--text-primary` 分别修复为 `var(--surface-soft)` 与 `var(--text)`。
3. **`frontend/src/views/AdminView.vue`**：补齐 `/teaching-dashboard` 共性错因卡片跳转 `/admin/content?tab=course&...` 时的表单真预填逻辑（`prefillCourseId`、`prefillKpId`、`prefillHint`、`prefillApplied`、`resetQuestionBaseline()` 与 `[data-testid="admin-question-prefill-hint"]`），并补充组件单测。
4. **`frontend/src/views/MicroLessonAdminView.vue`**：补齐路由 `queryCourseId` / `queryKnowledgePointId` 目标微课小节自动匹配与 `[data-testid="micro-lesson-mistake-hint"]` 错因提示条，并补充组件单测。
5. **`frontend/src/views/LearningReportView.vue`**：新增 `primaryWeakKnowledgePoint` 计算属性，使点击 `[data-testid="report-wrong-remediation"] .error-type-item` 可携带薄弱知识点参数直接跳转 `/wrong-book?knowledgePoint=...`。
6. **`frontend/src/views/RecommendationsView.vue` & `frontend/src/components/CognitivePathwayPanel.vue`**：针对历史 UI 冒烟暴露的 `/api/learning/cognitive-diagnosis/pathway` 返回 `{}` 或缺失 `.profile` 引发的 `TypeError: Cannot read properties of undefined (reading 'profileLabel')` 崩溃，补充 `data?.profile ? data : null`、`v-if="pathway?.profile"` 及路径步骤/建议列表可选链防护。
7. **`deploy/compose.server.yml`**：修复 L26 与 L30 嵌套变量插值 `${BRIDGE_DATA_ROOT:-${MECHA_QA_ROOT:?Set BRIDGE_DATA_ROOT}}`（Docker Compose v2 在 `.env.server.example` 已定义 `BRIDGE_DATA_ROOT` 时仍会提前校验内层 `MECHA_QA_ROOT:?` 导致 `docker compose config` 返回退出码 1），统一简化为 `${BRIDGE_DATA_ROOT:?Set BRIDGE_DATA_ROOT}` 后双环境均通过校验。

### 3. 前端分包结构与部署安全静态复核说明

- **数字人架构与重型懒加载分块（实测确认）**：数字人采用轻量化 **2D 透明立绘 + SVG 表情骨骼**（`TutorAvatarStage.vue` + `domain/avatarRig.ts`），未引入 3D VRM 依赖及 `avatar-vrm` 分块；`vite.config.ts` 按需拆分的重型可视化/图表懒加载分块均正常产出，包括 `mermaid-elk`（1,463.38 kB）、`graph-g6`（1,366.15 kB）、`mermaid-core`（1,307.55 kB）、`charts`（1,117.02 kB）、`mermaid-layout`（766.80 kB）、`graph-three`（565.99 kB）与 `mermaid-math`（258.97 kB）。
- **Playwright 7 大链路核验明细（11/11 通过，全程 `consoleErrors=0`、`pageErrors=0`）**：
  - `Link 1a / 1b`：学生越权访问 `/admin/content`、`/teaching-dashboard` 正确重定向，管理员正常进入并渲染课程选项与 `commonMistakes` 卡片；
  - `Link 2`：`/practice`、`/review` 答错拉起工作台（`<SpringModal>` 遮罩 `0.45`、AI 骨架扫光 0 裸转圈）-> 三元组跳转 `/knowledge` 骨架与 `BlurReveal`（静止后 `filter === 'none'`）-> 原地作答 2 道变式题进度 `0% -> 50% -> 100%` 与 `VERIFIED` 消错 -> `/wrong-book?knowledgePoint=...` 双视图过滤与“验证已掌握”徽章 -> “生成防错闪卡”二次点击幂等提示；
  - `Link 3`：工作台 `[data-testid="wq-speak-tutor"]` 跳 `/tutor?autoSpeak=1` 验证数字人状态机 `thinking -> speaking -> happy -> idle`、4 套皮肤切换、语速/静音切换及 `/api/tts/synthesize` 返回 `502` 时零控制台错误平滑降级；工作台转交教师后，在 `TutorTeacherQaPanel` 验证教师署名及 `[data-testid="teacher-qa-to-note"]` / `[data-testid="teacher-qa-to-flashcard"]` 二次点击幂等提示；
  - `Link 4 / 4b`：`/dashboard`、`/review`、`/learning-report`、`/teaching-dashboard` 首屏外图表滚动进屏渲染及 `remediationRate`（37.5%）与错因分布点击跳 `/wrong-book?knowledgePoint=...`；
  - `Link 5`：`/courses` -> `/micro-lessons` 打卡触发 `PUT .../progress`、三元组跳图谱及返回课程；
  - `Link 6a / 6b`：`/adaptive-practice`、`/wrong-book`、`/notes`、`/recommendations` 5 槽位滚轮循环与首尾无缝衔接、静止 0 `filter` 残留、舞台外垂直滚动正常、`dark <-> light` 主题切换正常，以及 `prefers-reduced-motion: reduce` 模拟下 0 个可见区块卡在 `opacity: 0`；
  - `Link 7a / 7b`：`/teaching-dashboard` `commonMistakes` 跳转 `/admin/content` 微课与题目表单真预填验证、`/experiments` 批量分段进度与单题无假百分比不定态验证，以及 `RULE_FALLBACK` 降级剖析正常渲染。
- **双环境部署与网关路由核验**：
  - `compose.server.yml` / `.env.server.example` 与 `compose.intranet.yml` / `.env.intranet.example` 均与 `TZ=Asia/Shanghai`、`GATEWAY_RATE_LIMIT_TTS_PER_MINUTE=180`、服务器 `OPENAI_MODEL=deepseek-chat`（`PYTHON_KNOWLEDGE_SPACE_ID=1`）及内网 `OPENAI_MODEL=qwen35-base`（`PYTHON_KNOWLEDGE_SPACE_ID=2`、`127.0.0.1:9669:9669`、MySQL `utf8mb4_0900_ai_ci`）保持一致；
  - `.env.server.example` 与 `.env.intranet.example` 敏感凭据均使用 `replace-with-*` 占位符，唯 `.env.intranet.example` 中的 `NEBULA_PASSWORD=nebula` 为 NebulaGraph 示例默认口令（生产部署前须替换为高强度密码）；
  - 两份 Nginx 配置（`deploy/docker/frontend.intranet.nginx.conf` 与 `deploy/server/nginx-software-learning.conf`）均配置 `client_max_body_size 80m;`、`gzip off;` 及 `X-Accel-Buffering no always`；`backend/learning-gateway/src/main/resources/application.yml` 已配置 `tts-service`（`order: -2`，`Path=/api/tts/**` 转发至 `${PYTHON_KNOWLEDGE_URL:http://127.0.0.1:8999}`）与 TTS 限流配置。

### 4. 答辩现场仍需手动确认的外部依赖检查项

1. **Docker 容器化真实网络连通与镜像版本**：确认 MySQL 8.0（已自动执行至 **V23** Flyway 迁移，共 23 个不可变脚本）、Redis、RabbitMQ、NebulaGraph（含图空间与 `NEBULA_PASSWORD` 非默认口令）服务均处于健康状态；
2. **外部大模型与 TTS 运行时凭证**：确认真实环境中已配置有效 `OPENAI_API_KEY` 与目标模型服务（`deepseek-chat` / `qwen35-base`），以及 `python-knowledge-bridge` 宿主可正常连通轻量语音合成端点（`edge-tts` / 备选兜底）或确认离线降级静音展示策略。

## V23 深度体检加固与第 3 批新功能收官验收报告（2026-12-09）

基于 `11a7391` 在独立分支 `fix/p0-backend-closure` 完成 **第 1 批后端高危安全/长事务止血与合规纠偏**（`4c176bd`、`73467d8`、`4a70842`、`380ac07`）、**第 2 批前端隐私/状态机闭环与后端死锁/信号/缓存/链路追踪加固**（`a8389ae`、`32252c2`、`93d913c`、`137d5a1`，含 `V23__batch2_reliability_indexes.sql`），以及 **第 3 批两大收官新功能**（`R3-NF-1` 教研反哺闭环、`R3-NF-3` 个人考前复习讲义组装导出；严格维持 **V23 零新增数据库迁移**）。

### 1. V23 终版全仓门禁实测矩阵

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **445/445 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`（3/3）、`TraceHeadersTest`（2/2） | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 含 `LearningReportServiceTest`（3/3）、`LearningReportPortfolioIntegrationTest`（1/1，H2 MySQL 模式 V10/V20/V21 实跑跨生隔离与 `ONLY_FULL_GROUP_BY` 去重）、`RoleBoundaryMvcTest`（6/6，含 `/api/reports/portfolio` 学生 200/管理员 403）、`Batch2IndexMigrationTest`、`AuthAndAdminSseDisconnectTest` 等全部用例 | **278/278 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 `AiTokenRevocationCheckerTest`、`WrongQuestionAnalyzeServiceTest`、`AttachmentPromptSupportTest`、`AiSecurityConfigTest` 等全部用例 | **149/149 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest`（7/7）+ `GatewayRouteConfigurationTest`（6/6） | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`（含文件流式/魔数/Zip Bomb/路径清洗、NebulaGraph 503 透传与 TTS 预算/ffmpeg 超时降级） | **27/27 passed**（`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（含 `teachingFeedback.test.ts`、`reviewHandout.test.ts`、`LearningReportView.test.ts`、全部教研反哺测试、`design-system-contract.test.ts`、`compliance-guard.test.ts`） | **121 文件 / 501 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **90** Vue 文件 / **3,999** 类用法 / **0 missing classes**；4 份全局 CSS 共 **104,014 B**；**0 `!important`**；0 `.vue <style>` `#hex` / 非法字号 | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | 构建 **3.14s**（**0 error / 0 chunk warning**） | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（新增 `student-review-handout` 与 `admin-teaching-feedback-flow`，强化 `student-guide-topbar` 回退等待；`1440×900` & `1280×800`） | **216/216 场景 passed**（0 横向溢出、0 按钮挤压、0 控制台异常；抽检新场景双视口截图后已清空 `.ui-visual-review`） | **100% 通过** |
| **代码规范与迁移卫生** | `git diff --check` & `backend/.../db/migration` 脚本盘点 | `git diff --check` 退出码 **0**；Flyway 严格停留在 **V23**（共 **23** 个脚本） | **通过** |

### 2. 第 3 批新增特性专项校验要点

1. **`R3-NF-1` 教研反哺联动核验**：`AdminUnresolvedQuestionsView`、`TeachingDashboardView`、`AdminCoverageAuditView` 跳转传参经纯函数 `buildTeachingFeedbackRoute` 统一组装，跳转微课、课程题库、批量题库与错因诊断后只展示来源上下文并供显式按需预填，不未经教师确认自动写库或自动发起高成本 LLM 生成；存在未提交回复草稿时由 `ConfirmDialog` 确认丢弃后再重置基线跳转，杜绝二次确认弹窗与跨人草稿串扰。
2. **`R3-NF-3` 个人复习讲义汇编核验**：后端 `GET /api/reports/portfolio` 严格锁定 `ROLE_STUDENT` 本人数据，实测 `ADMIN` 越权返回 `403`；H2 集成测试实测隔离其他学生记录、过滤停用课程题目并严格不查询 `answer_json`；前端支持 5 板块实时勾选隐藏、无数据时诚实显示“暂无记录”、Markdown 转义（防止 `#`/`|`/`<script>` 破坏结构）及 `@media print` 清晰排版（0 `!important`）。

## `EDC × BEKO` 零侵入协同增强增量验收报告（2026-12-14）

在严格保证外部 **`edc` 代码与产物 0 改动**、**原默认图空间 `space_id=1`（`air_ticket`）只读零改动**、**`prompt_builder.py` 与 `ranked-grounded-v3` 实验基线零改动** 及 **Flyway 维持 V23 零新增迁移** 的前提下，于 `fix/p0-backend-closure` 分支完成 EKG 课件原文溯源旁路索引（`space_id=2` 917 条三元组中 907 条自动关联逐字原句）与 BEKO `EF-IDF` 确定性桥接路径/二跳扩搜优选落地，全仓门禁实测结果如下：

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **449/449 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`（3/3）、`TraceHeadersTest`（2/2） | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 新增 `PythonGraphClientTest` 与 `KnowledgeControllerTest` 溯源反序列化及 Redis 缓存往返验证 | **280/280 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 新增 `PythonKnowledgeClientTest` 溯源透传与 `KnowledgeRetrievalEnhancerTest` `EF-IDF` 二跳泛化枢纽降噪验证 | **151/151 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest`（7/7）+ `GatewayRouteConfigurationTest`（6/6） | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`（新增 `test_provenance_index.py` 5 项测试覆盖 `space_id=2` 溯源、`space_id=1` 隔离、`topK=0` 消融隔离与降级） | **32/32 passed**（`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（新增 `GraphEvidenceDrawer`、`graphAlgorithms` `EF-IDF`、`citationAlignment`、`TutorAnswerCard` 溯源测试，含 `compliance-guard.test.ts` 与 `design-system-contract.test.ts`） | **121 文件 / 505 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **90** Vue 文件 / **4,019** 类用法 / **0 missing classes**；4 份全局 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | 构建 **4.48s**（**0 error / 0 chunk warning**） | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（含 `provenance` 溯源夹具；`1440×900` & `1280×800`） | **216/216 场景 passed**（0 横向溢出，`.ui-visual-review` 已清理） | **100% 通过** |
| **外部 `edc` 与迁移卫生** | `git -C ../edc status -sb` / `diff --stat` & `git diff --check` | `edc` 零改动；`git diff --check` 退出码 **0**；Flyway 维持 **V23** | **通过** |

## Flyway V24 图空间 3 九门中文学科切换全量验收报告（2026-12-15）

在将原 **V23 软件工程版** 代码与完整 MySQL 导出备份归档至远程分支 `archive/software-engineering-v23`（`f6d1b21`）与标签 `v23-software-engineering` 后，于分支 `fix/p0-backend-closure` 完成 **NebulaGraph 图空间 3（`multi_subject_kg`）创建与导入**、**Flyway `V24__multi_subject_space3_switch.sql` 零删除课程切换** 及 **Bridge / Java / 前端多学科中文溯源联调**，全仓实测门禁与真机验收如下：

### 1. V24 终版全仓测试与门禁矩阵（最终编辑后全量实测）

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **455/455 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`（3/3）、`TraceHeadersTest`（2/2） | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 新增 `MultiSubjectSpace3MigrationTest`（2/2，H2 MySQL 模式实跑 V23→V24、DAG 无环校验、43 题 `QuestionPayloadValidator` 与 `graphSpaceId=3` Bean 校验）等 | **284/284 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 `PythonKnowledgeClientTest` 与 `KnowledgeRetrievalEnhancerTest` 9 大学科 44 通用枢纽 `EF-IDF` 降权测试 | **153/153 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest`（7/7）+ `GatewayRouteConfigurationTest`（6/6） | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`（含 `space3_provenance.json`、`subjectId/subjectName`、Space 1 隔离与 `topK=0` 隔离测试） | **34/34 passed**（`OK`，4.622s） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（含 `citationAlignment.test.ts`、`graphAlgorithms.test.ts`、`GraphEvidenceDrawer.test.ts`、`TutorAnswerCard.test.ts`、`GraphView.test.ts`、`design-system-contract.test.ts`、`compliance-guard.test.ts`） | **121 文件 / 509 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **90** Vue 文件 / **4,023** 类用法 / **429** 全局类 / **0 missing**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | 构建 **3.38s**（**0 error / 0 chunk warning**） | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，含图谱抽屉与助教 `[软件测试]` 学科徽章目视抽检并清扫） | **216/216 场景 passed**（0 横向溢出、0 按钮挤压） | **100% 通过** |

### 2. 真实 NebulaGraph + MySQL 8 + 三端微服务增量实机核验

1. **NebulaGraph 多空间并发隔离核验**：成功导入 `multi_subject_kg`（Space `id=2201` / 逻辑 `space_id=3`，**3,389** 实体节点、**2,462** 条去重三元组边），原 `air_ticket`（Space 1，495 节点）与 `textbook_ch3_pptx`（Space 2，622 节点）完整保留且各自返回原有响应与隔离 `provenance`（`space_id=1` 仍为 `None`）。
2. **真实 MySQL 8 Flyway V24 迁移实测**：启动 `learning-service` 在真实 `software_learning` 库顺利执行 `V24__multi_subject_space3_switch.sql`（`flyway_schema_history` 记录 `version=24, success=1`）；原 `SE-2026-FALL` 置为 `enabled=0, graph_space_id=1` 且保留历史记录；9 门中文启用课程（`graph_space_id=3`）、18 章、36 知识点、36 学习小节、43 道 `MULTI_SUBJECT_SEED` 题、43 条选项诊断与 9 份看板配置全部落库。
3. **网关全链路接口与清库收尾**：`./scripts/check-knowledge-ready.ps1`（`spaceId=3`, `黑盒测试`）返回 6 条三元组；经 `127.0.0.1:8080` 网关验证 `GET /api/courses` 返回全部 9 门中文课程、`GET /api/quizzes` 返回 43 题且无 `answer`/`explanation` 泄露、`GET /api/knowledge/graph?entity=黑盒测试` 返回 `subjectName=软件测试`、`GET /api/knowledge/graph?entity=MySQL` 返回 `subjectName=MySQL与数据库`、管理员 `GET /api/admin/teaching-dashboard` 在 `ONLY_FULL_GROUP_BY` 下返回 `totalSections=36`；停服后确认 `8080/8081/8082/8999/5173` 监听数全部为 `0`，临时测试用户精准删除并恢复 `sys_user` 基线 `85` 条记录。

---

## V24 + AgentScope Java 2.0.5 全闭环升级验收矩阵（M1–M4，2026-12-15）

> 分支 `feat/agentscope-v3-tutor` 在完整保留 V24 多学科与历史门禁基础上，分 M1（多智能体读闭环与轨迹）、M2（ACL 安全 Redis 会话 + 上下文压缩 + 多轮费曼）、M3（三态权限引擎 + HITL 人工审批）、M4（可选脱敏 Studio 桥接 + 管理端原生观测台）四个里程碑交付，Flyway 迁移严格维持 **24 个脚本（V24）**。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **496/496 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`、`TraceHeadersTest` | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 含 `HitlLearningWriteEndpointsSecurityTest`、`StudyPlanMapperIntegrationTest`、`StudyPlanServiceTest`、`SpacedReviewServiceTest` 等 | **289/289 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 M1–M4 新增多智能体编排、ACL 安全 Redis 存储、上下文压缩、多轮费曼、三态权限与 HITL 审批、脱敏 Studio 桥接、观测台及 `ComplianceGuardTest`、`AiSecurityConfigTest` | **189/189 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest` + `GatewayRouteConfigurationTest`（含 `/api/ai/hitl/**`、`/api/ai/feynman/**`、`/api/ai/admin/**` 透传验证） | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` | **34/34 passed** | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（含 `TutorAgentTracePanel`、`FeynmanTeachBackPanel`、`TutorHitlProposalCard`、`AdminAgentObservabilityView`、`AdminCentersView`、`AppRoleNavigation`、`design-system-contract`、`compliance-guard`） | **124 文件 / 524 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **93** Vue 文件 / **4,165** 类用法 / **429** 全局类 / **0 missing**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning** | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，覆盖轨迹面板/苏格拉底开关、多轮费曼收敛时间线、HITL 审批卡片、管理端智能体观测台并清扫临时目录） | **224/224 场景 passed**（0 横向溢出、0 按钮挤压） | **100% 通过** |
| **容器编排配置校验** | `docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet` 与 `deploy/compose.intranet.yml` | **均返回 exit 0**（含 `LEARNING_SERVICE_URL`、`AGENTSCOPE_*` 与内存上限对齐） | **100% 通过** |

---

## V24 工作区、并行编排与 PPT 智能建课流水线终版验收矩阵（2026-12-15）

> 在分支 `feat/agentscope-workspace-and-ppt-pipeline` 严格按 **设计规范（`804181b`）→ M1（会话沙箱工作区 + 并行 `AgentFanoutExecutor`：`df69b84`、`0d344b6`）→ M2（PPT `iter2` 抽取 + V24 事务建课 + `Space 3` 受控写入后端全链路：`0b5c2b5`、`c3f63f6`、`59b2560`）→ M3（管理端可视化 HITL 审校台 + 部署/Nginx 对齐 + 终版文档收口：`3cb5363`、`398bd35`、`docs`）** 推进交付，Flyway 迁移严格维持 **24 个脚本（V24）**，全部自动化单测均通过 Mock 验证，严禁测试写入真实 NebulaGraph。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **521/521 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`、`TraceHeadersTest` | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 新增 `AdminPptImportIntegrationTest`（事务建课、`DRAFT`/`enabled=false`、`afterCommit` 缓存失效、`QuestionPayloadValidator`、`DEGRADED_EXPORT_PENDING` 降级）与 `PythonGraphClientTest` | **295/295 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 新增 `SessionWorkspaceFileServiceTest`、`WorkspaceDiffGeneratorTest`、`WorkspaceControllerTest`、`ComplexLearningQueryClassifierTest`、`AgentFanoutExecutorTest`、`PptPipelineServicesTest`、`PptPipelineControllerTest` 及 `ComplianceGuardTest`、`AiSecurityConfigTest` 扩充 | **208/208 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest` + `GatewayRouteConfigurationTest`（新增 `/api/ai/admin/ppt-pipeline/**` 路由验证） | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v`（新增 `test_ppt_pipeline_bridge.py`，覆盖 `X-Internal-Token` 校验、Zip Bomb 与 120 页上限防护、`WRITABLE_GRAPH_SPACES={3}`、`spaceId=1/2` 403 拦截与 Mock `@rank` 防覆盖写入） | **38/38 passed**（`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（新增 `TutorWorkspaceDrawer.test.ts`、`TutorView.test.ts`、`TutorAgentTracePanel.test.ts`、`AdminPptPipelineView.test.ts`，同步更新 `AdminCentersView`、`AppRoleNavigation`、`navigation`、`compliance-guard`） | **126 文件 / 532 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **95** Vue 文件 / **4,400** 类用法 / **429** 全局类 / **0 missing classes**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning** | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，新增 `tutor-workspace` 与 `admin-ppt-pipeline` 双视口与完成态检验并彻底清理 `.ui-visual-review`） | **228/228 场景 passed**（0 横向溢出、0 按钮挤压） | **100% 通过** |
| **部署编排与 Nginx 对齐** | `docker compose --env-file deploy/.env.server.example -f deploy/compose.server.yml config --quiet` 与 `deploy/compose.intranet.yml` | **均返回 exit 0**（对齐 `PYTHON_BRIDGE_INTERNAL_TOKEN`、`AI_INTERNAL_SERVICE_TOKEN`、`AGENTSCOPE_WORKSPACE_*` / `FANOUT_*` / `PPT_*`、`-Xmx256m`/`MaxMetaspaceSize=144m` 与 `frontend.nginx.conf` `client_max_body_size 25m;`） | **100% 通过** |

---

## V24 混合意图路由、Plan-and-Execute 与本机学习目录协作增量验收报告（2026-12-17）

> 在分支 `feat/agentscope-intent-plan-localfs`（基于基线 V24）严格遵循 **规范设计（`856899f`）→ M1 后端路由、规划器与本机上下文防注入底座（`7c20635`、`6792438`）→ M2 前端 `/` 指令、Plan 进度条、浏览器 File System Access API 本机目录 HITL Diff 直写、观测台、部署配置与全仓文档收口（`dce37fc`、`b820af7`、`docs`）** 执行，继续保持 **Flyway V24（24 脚本）零新增迁移**、**/api/ai/compare* 实验 100% 物理隔离** 及 **外部 Mecha-QA / edc / NebulaGraph 只读不改**。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **547/547 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`、`TraceHeadersTest` | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 含 `AdminPptImportIntegrationTest`、`RoleBoundaryMvcTest`、`MultiSubjectSpace3MigrationTest` 等全部用例 | **295/295 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 新增 `HybridTutorIntentRouterTest`、`TutorPlanAndExecuteServiceTest`、`TutorIntentPlanAndLocalFilesIntegrationTest`，验证 `/` 与规则/L2 路由、工具裁剪、Plan 终态收敛、`localFiles[]` `nonce` 防注入与 Redis 折叠剥离及 `ComplianceGuardTest` | **234/234 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest` + `GatewayRouteConfigurationTest` | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` | **40/40 passed**（`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（新增 `localDiff.test.ts`、`useLocalDirectoryWorkspace.test.ts`、`TutorExecutionPlanCard.test.ts` 并扩充 `TutorComposer`、`TutorAgentTracePanel`、`TutorWorkspaceDrawer`、`AdminAgentObservabilityView`、`TutorView` 及 `compliance-guard`、`design-system-contract`） | **129 文件 / 561 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **96** Vue 文件 / **4,562** 类用法 / **429** 全局类 / **0 missing classes**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning** | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，覆盖 `tutor-intent-plan-localfs` 全链路及 `admin-agent-observability` 意图分布面板，目视抽检截图后清空 `.ui-visual-review`） | **230/230 场景 passed**（0 横向溢出、0 按钮挤压） | **100% 通过** |
| **部署配置与仓库卫生** | `docker compose --env-file ... config --quiet`、`git diff --check`、Flyway 与学术口径扫描 | Compose 双环境均 **exit 0**；Flyway 严格 **24** 脚本；7 份核心文档严守可解释规则口径且遗忘算法禁用词 **0 命中**；`git diff --check` 退出码 **0** | **100% 通过** |

---

## V24 运行时治理、断点续跑与四域舱壁终版验收矩阵（2026-12-18）

> 在分支 `feat/agentscope-runtime-resilience` 严格按 **设计规范（`302f6f8`）→ M1 后端显式状态机、工具三分法守卫、冷外存卸载、Step Checkpoint / Steer / Resume、单键 Redis ACL 槽位配额与四域虚拟线程舱壁（`66efd58`、`e262745`、`dbd03c3`、`85489f2`）→ M2 前端状态机轨迹 / Steer / 续跑 / 观测台监控、双环境 31 项 `AGENTSCOPE_RUNTIME_*` 变量对齐与全仓文档收口（`0b154c5`、`91aea02`、`docs`）** 推进交付，继续严守 **Flyway V24（24 脚本）零新增迁移**、**/api/ai/compare* 实验 100% 物理隔离** 与 **外部 `Mecha-QA` / `edc` / NebulaGraph 只读不改**。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"`（覆盖状态机与三类停止条件、参数预校验与三分法重试、`ToolResultMessage` 配对闭合、冷外存卸载、Steer/Resume 跨生 `403` 与并发 `409`、单键 Redis ACL 禁令断言与虚拟线程舱壁隔离） | **569/569 passed** | **100% 通过** |
| **200 虚拟线程舱壁并发压测** | `AgentBulkheadConcurrencyTest`（`TUTOR_QA` `120` 并发、`FANOUT_SUBAGENT` `80` 并发与重型域饱和并发交叉压测） | `qa=120/120`、`fanout=80/80`、`fastWallMs=127`、`heavyRejected=24/24`、**`0` 许可泄漏** | **100% 通过** |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` | **40/40 passed**（`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（覆盖 `domain/agentRuntime`、`tutor.ts` SSE / steer / resume、`.tutor-steer-bar`、`TutorAgentTracePanel` 状态机流转与懒加载快照、`.tutor-resume-bar`、`TutorView` 切号清态、`AdminAgentObservabilityView` 四域舱壁及全仓合规守卫） | **129 文件 / 568 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **96** Vue 文件 / **4,636** 类用法 / **429** 全局类 / **0 missing classes**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning** | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，覆盖 `tutor-runtime-steer-resume` 运行中追加/暂停、2 步快照时间线、断点续跑与 `admin-agent-observability` 四域舱壁监控，目视核验双视口截图后彻底清空 `.ui-visual-review`） | **232/232 场景 passed**（0 横向溢出、0 按钮挤压） | **100% 通过** |
| **部署配置与仓库卫生** | `docker compose --env-file ... config --quiet`、`git diff --check`、Flyway 与合规词扫描 | Compose 双环境均 **exit 0**（对齐 31 项 `AGENTSCOPE_RUNTIME_*` 变量）；Flyway 严格 **24** 脚本；禁词 **0 命中**；`git diff --check` 退出码 **0** | **100% 通过** |

---

## V24 四篇顶刊文献全量融合终版验收矩阵（2026-12-19）

> 在分支 `feat/four-q1-papers-integration`（基线 `c05c59d`）严格按 **规范入库（`a3a3e26`）→ M1 `ai-service`（`35f8ef7`、`8dc48ed`）→ M2 `learning-service`（`002c08c`、`9ea92d1`、`da8d08c`）→ M3 `frontend`（`27bb8e0`、`ac5004b`）→ M4 文档与总检** 顺序推进，严格维持 **Flyway V24（24 脚本）零新增迁移**、**单键 Redis ACL**、**`/api/ai/compare*` 实验物理隔离** 与 **外部 `Mecha-QA` / `edc` / NebulaGraph `Space 1/2` 只读不改**。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **615/615 passed** | **100% 通过** |
| ├─ `learning-common` | `AuthRevocationKeysTest`、`TraceHeadersTest` | **5/5 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 含 `RecommendationAutonomyTest`、`StudyPlanPrereqPriorityTest`、`StudyPlanMapperIntegrationTest`、`KnowledgePathPlannerPruningTest`、`CognitiveLoadCodecTest`、`ExperimentMetricsLiteratureTest`、`FixedExperimentSuiteTest`、`ExperimentTaskServiceTest`、`AiExperimentControllerTest`、`EvaluationServiceTest`、`EvaluationMapperProgressIntegrationTest` | **317/317 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 含 `TripleContentOrderingPlannerTest`、`KnowledgePromptLinearizerTest`、`LiteratureComparisonTest`、`AdaptiveMetacognitiveScaffoldPolicyTest`、`AnswerStreamSessionTest` 与既有运行时治理/合规守卫/200 虚拟线程舱壁并发测试 | **280/280 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest` + `GatewayRouteConfigurationTest` | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` | **40/40 passed** | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（覆盖自主权推荐、章节对比与裁剪、SRL 计划、L3 自检门禁、AMS/PMS 微反思、`KG_LITERATURE` 四臂与任务禁用守卫、三维认知负荷与匿名表、观测台脚手架面板、`design-system-contract`、`compliance-guard`） | **132 文件 / 590 项 passed** | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **96** Vue 文件 / **4,774** 类用法 / **429** 全局类 / **0 missing classes**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning**（3.37s） | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，新增 `tutor-ams-pms`、`recommendations-autonomy-srl`、`admin-literature-ablation`，并验证 `evaluation-table` 12 列与 `admin-agent-observability` 脚手架面板；目视抽检截图后彻底删除 `.ui-visual-review`） | **238/238 场景 passed**（0 failures / 0 横向溢出） | **100% 通过** |
| **部署配置与仓库卫生** | 双环境 `docker compose ... config --quiet`、Flyway 计数、7 份文档禁词扫描与 `git diff --check` | Compose 双环境均 **exit 0**；Flyway 严格 **24** 脚本；禁词 **0 命中**；`git diff --check` 退出码 **0** | **100% 通过** |

---

## V24 文献创新逻辑闭合终版验收矩阵（`KG-FVA` + `LAS-SRL` + `IE-STAT`，2026-12-24）

> 在分支 `feat/literature-innovation-closure`（基线 `8179013`）严格按 **设计规范（`f28c235`）→ M1 后端 `learning-common`（`9de1190`）→ `learning-service`（`eeda5c6`）→ `ai-service`（`bb2b53d`）→ M2 前端（`c2d339d`）→ 双环境部署对齐（`41af932`）→ 核心文档封口（Commit 3）** 推进，严守 **Flyway V24（24 脚本）零新增迁移**、**单键 Redis ACL**、**`/api/ai/compare*` 物理隔离** 与 **外部 `Mecha-QA` / `edc` / NebulaGraph `Space 1/2` 只读不改**。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **636/636 passed** | **100% 通过** |
| ├─ `learning-common` | 含 `KnowledgeFaithfulnessAuditorTest`（6/6）、`AuthRevocationKeysTest`、`TraceHeadersTest` | **11/11 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 新增并验证 `KG-FVA` 无参考实验指标、`GET /api/diagnosis/learner-scaffold-signal` 权限与单键 Redis 缓存失效、`EvaluationInferenceEngine` 黄金算例与 `SD==0`/`n<3` 边界保护 | **327/327 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 新增并验证 `faithfulness_audited` 流式核验、`LAS-SRL` 400ms 双通道耦合、`AgentObservabilityStore` 旧快照兼容与 `P→M→A→F` 跃迁统计，以及既有运行时治理与 200 虚拟线程舱壁并发测试 | **285/285 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest` + `GatewayRouteConfigurationTest` | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` | **40/40 passed**（`3.459s`，`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（扩充 `TutorAnswerCard`、`TutorAgentTracePanel`、`TutorView`、`ExperimentResultGrid`、`experimentComparisonCharts`、`experimentExport`、`ExperimentsView`、`AdminAgentObservabilityView`、`EvaluationAdminView`、`compliance-guard`） | **132 文件 / 599 项 passed**（`163.86s`） | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `cd frontend; node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **96** Vue 文件 / **4,850** 类用法 / **429** 全局类 / **0 missing classes**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning**（`3.28s`） | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，覆盖忠实度卡片、一键修订、`KG_LITERATURE` 无参考忠实度与 `DIRECT` 留空、`P→M→A→F` 跃迁热力矩阵与 `evaluation-table` 表下 `IE-STAT` 面板；目视抽检截图后彻底删除 `.ui-visual-review`） | **238/238 场景 passed**（0 failures / 0 横向溢出） | **100% 通过** |
| **部署配置与仓库卫生** | 双环境 `docker compose --env-file ... config --quiet`、Flyway 计数、8 份核心文档禁词扫描与 `git diff --check master..HEAD` | Compose 双环境均 **exit 0**（对齐 4 项新增开关与超时变量）；Flyway 严格 **24** 脚本；禁词 **0 命中**；`git diff --check` 退出码 **0** | **100% 通过** |

---

## V24 证据自适应追问—解释对话策略终版验收矩阵（`EAPD`，2026-12-24）

> 在分支 `feat/evidence-adaptive-pedagogical-dialogue`（基线 `a38ac36`）围绕核心研究问题“学习型问答智能体如何依据学生的理解证据选择适当的追问与解释方式，在促进独立理解的同时减少不必要的交互负荷”，严格按 **设计规范与实施计划（`48e5b8c`）→ `learning-common` 纯 JDK 21 理解证据评估器（`cf1c641`）→ `ai-service` 五动作状态机与 2 轮硬上限退路（`81c41f2`）→ `ai-service` 物理隔离三臂对照端点（`839ecb2`）→ `learning-service` `2026.3` 套件、零 DDL 任务编解码与学生单臂盲化（`fd3e907`）→ `frontend` 混合主动导学与观测台指标（`73c7db7`）→ `frontend/deploy` 三臂实验 UI、双视口冒烟与双环境配置对齐（`6c6305c`）→ 核心文档收口** 推进，严守 **Flyway V24（24 脚本）零新增迁移**、**单键 Redis ACL**、**`/api/ai/compare*` 物理隔离** 与 **外部 `Mecha-QA` / `edc` / NebulaGraph `Space 1/2` 只读不改**。

| 验收维度 | 运行环境与执行命令 | 实测通过结果 | 结论 |
| --- | --- | ---: | --- |
| **Java 后端四模块全量回归** | Temurin JDK `21.0.13+9`；`mvn -f backend/pom.xml test "-Dsurefire.failIfNoSpecifiedTests=false"` | **661/661 passed** | **100% 通过** |
| ├─ `learning-common` | 新增 `UnderstandingEvidenceAssessorTest`（7/7，含零偏移 `<untrusted_` 剥离与同源连续卡壳识别），连同 `KnowledgeFaithfulnessAuditorTest`（6/6）、`AuthRevocationKeysTest`（3/3）、`TraceHeadersTest`（2/2） | **18/18 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `learning-service` | 新增 `PedagogicalStrategyExperimentTest`（5/5，覆盖 `2026.3` 6 案例、`ExperimentMetrics` 四维指标、H2 真实 V14 `CHECK` 约束零 DDL 编解码、建组 `conditionKey` 强校验与学生单臂 Fail-Closed `409` 盲法隔离） | **332/332 passed** | 0 失败 / 0 错误 / 0 跳过 |
| ├─ `ai-service` | 新增 `PedagogicalStrategyComparisonTest`（5/5）与 `PedagogicalMovePolicyTest`（9/9，含自动 ZPD 无开关陈述句第 2 轮推进与收敛、多概念客观题跨选项追问防套答、桥接靶点延续、换题清零、PMS 单键回灌），并扩展 `AiSecurityConfigTest` 与 `AgentObservabilityStoreTest` | **298/298 passed** | 0 失败 / 0 错误 / 0 跳过 |
| └─ `learning-gateway` | `GatewayFiltersTest` + `GatewayRouteConfigurationTest` | **13/13 passed** | 0 失败 / 0 错误 / 0 跳过 |
| **Python Knowledge Bridge** | `python-knowledge-bridge/.venv`；`.\.venv\Scripts\python.exe -m unittest discover -s . -p "test_*.py" -v` | **40/40 passed**（`4.242s`，`OK`） | **100% 通过** |
| **前端单元与集成测试** | `cd frontend; npx vitest run --maxWorkers=2`（扩充 `TutorAnswerCard`、`TutorAgentTracePanel`、`TutorView`、`AdminAgentObservabilityView`、`ExperimentsView`、`ExperimentTaskAdminView`、`ExperimentResultGrid`、`experimentComparisonCharts`、`experimentExport`、`compliance-guard`） | **132 文件 / 608 项 passed**（`148.02s`） | **100% 通过** |
| **AST 类名与 CSS 合规扫描** | `cd frontend; node scripts/scan-vue-classes.mjs --check` & `git grep -n "!important" frontend/src/` | **96** Vue 文件 / **4,880** 类用法 / **429** 全局类 / **0 missing classes**；4 份 CSS **104,014 B**；**0 `!important`** | **100% 合规** |
| **前端生产构建与类型检查** | `cd frontend; npm run build`（`vue-tsc -b && vite build`） | **0 error / 0 chunk warning**（`2.68s`） | **100% 通过** |
| **Playwright 双视口 UI 冒烟** | `cd frontend; node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`，新增 `tutor-eapd-mixed-initiative` 与 `admin-pedagogical-strategy` 双视口校验并核验 `agent-obs-eapd-section`，完成后自动清理 `.ui-visual-review`） | **242/242 场景 passed**（0 failures / 0 横向溢出） | **100% 通过** |
| **部署配置与仓库卫生** | 双环境 `docker compose --env-file ... config --quiet`、Flyway 计数、8 份核心文档禁词扫描与 `git diff --check master..HEAD` | Compose 双环境均 **exit 0**（对齐 `AGENTSCOPE_SCAFFOLDING_MAX_PROBE_TURNS` 与 `AUTO_ZPD_PROBE_ENABLED`）；Flyway 严格 **24** 脚本；禁词 **0 命中**；`git diff --check` 退出码 **0** | **100% 通过** |


## 追加验收：2026-12-27 夜间多轮自主迭代与真机全栈复核（V24）

- **前端新增功能与体验收口（`53d8758..542eb10`，0 新增 Flyway 迁移）**：落地课程限时模拟考场与错题专测、Streak 连学节奏/自定义目标/考前倒计时/报告打印 PDF、教师端匿名周报 CSV/Markdown 导出、概念闪卡懒加载三元组骨架提示、笔记跨页直达、轻量 PWA（无 Service Worker）、助教会话搜索/Markdown 导出/默认提问芯片、掌握图谱 PNG 导出、管理端论文实证数据包（MD/JSON），并修复 `styles.css` 平板断点 `.nav-sublist`/顶栏重叠与手机面包屑遮挡缺陷。
- **后端与 Bridge 安全/并发加固（`542eb10`）**：`python-knowledge-bridge/app.py` 脱敏 `GET /health` 宿主机绝对路径与内网地址、迁移 `@app.on_event` 至 FastAPI `lifespan`；`AgentRunController.java` 将 `ResumeSseSession` 阻塞 IO 锁由 `synchronized` 替换为 `ReentrantLock` 防 JDK 21 虚拟线程 Pinning；新增 `scripts/backup-mysql.ps1`（`--no-tablespaces` + SHA256）与 `scripts/restore-mysql.ps1`（`-DryRun` + `-ConfirmRestore`）。
- **精确自动化门禁**：
  - 后端四模块（Temurin JDK `21.0.13+9`）：**`665/665 passed`**（`learning-common` `18`、`learning-service` `336`、`ai-service` `298`、`learning-gateway` `13`；`AgentBulkheadConcurrencyTest` `qa=120/120 fanout=80/80 fastWallMs=132 heavyRejected=24/24`）；
  - Python Knowledge Bridge：**`41/41 passed`**（`3.562s`，`OK`）；
  - 前端全量 Vitest：**`139` 文件 / `660` passed**（含 `compliance-guard.test.ts` 全绿，清理高频视图路由测试告警）；
  - 静态规范与生产构建：`scan-vue-classes` `102` Vue 文件 / `5391` 用法 / **`0 missing classes`**；全站 `.vue` `<style>` `0 !important`、`0 #hex`、`0 transition: all`、`0 v-html`；`npm run build` **`0 error / 0 chunk warning`**（`3.08s`）；
  - 多视口双主题 Playwright 巡检：`light-1280` / `dark-768` / `light-390` × 24 条核心路由 **`72/72 ISSUES=0`**；生产 `dist/` 新功能双视口冒烟 `10/10 OVERFLOW_OK`，`/manifest.webmanifest` 与 `/icon.svg` HTTP `200`。
- **真机全栈端到端与离线降级实测**：
  - `slp-nebula` Linux 命名卷 4 容器全健康冷启动 **`24.15s`**；停服后 Bridge 检索诚实返回 HTTP **`503`**；
  - 新版 Bridge `GET /health` 返回 `{"status":"UP","nebulaConfigured":true,"scoringModelConfigured":true}`；
  - `Space 3`（黑盒测试）冷检索 **`7.56s`** / 热检索 **`280ms`**（返回 `6` 条三元组）；
  - 经 `gateway:8080` 执行 `scripts/smoke-test.ps1`：**`18/18 PASS`**（`2.57s`），本轮测试账号 `163/164` 已精确清理至 `0` 残留；
  - MySQL 安全备份实测：`1.51 MB` / `1.04s`（零权限警告），`-DryRun` SHA256 一致且无 `-ConfirmRestore` / 篡改 hash 均被拒绝。
- **合规备注**：Flyway 严格维持 **24** 个脚本（V24）；Redis ACL 生产代码禁用命令 `0` 命中；违规调度算法禁词扫描 `0` 命中；未触碰外部 `Mecha-QA` 与 NebulaGraph `Space 1/2`。

## 追加验收：2026-12-27 Swarm P0-01~P0-10 与核心 P1 加固全量门禁（`feat/swarm-p0-p1-hardening`，V24）

- **范围**：依据已核验审计报告 [`docs/superpowers/audit/swarm-optimization-and-innovation-report.md`](superpowers/audit/swarm-optimization-and-innovation-report.md)，完成全部 `P0-01`~`P0-10` 必修隐患与核心 `P1`（网关/CSV/Prompt 边界/`ReentrantLock` SSE/SQL 单扫/`echarts/core` 按需瘦身/无障碍与 `1280×800` 单行顶栏/Compose 默认口令与读超时）修复，**未混入任何 `P2` 功能、0 新增 Flyway 迁移（V24）**。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`674/674 passed`**（`learning-common` **19**、`learning-service` **340**、`ai-service` **302**、`learning-gateway` **13**；0 失败 / 0 错误 / 0 跳过）；
  - **Python Knowledge Bridge 单元测试**：**`42/42 passed`**（`7.542s`，`OK`；含 `lifespan` 预热任务追踪与取消）；
  - **前端全量 Vitest**：**`139` 文件 / `668` passed**（0 失败，含 `P0-07`~`P0-10`、`P1-11`/`P1-12` 回归用例、`design-system-contract` 与 `compliance-guard` 全绿）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`102` Vue 文件 / `5,401` 用法 / `429` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`3.10s`），`echarts/core` 优化后 **`charts` chunk 从 `1,117.02 kB` 降至 `638.49 kB`（gzip `214.04 kB`，`-42.8%`）**；
  - **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`）**`242/242` passed**（0 横向溢出；新增 `1280×800` `/tutor` 单行顶栏 `<= 52px`、工作区抽屉 `Tab` 焦点陷阱、热力矩阵 `<= 48%` 透明度校验；目视抽检截图后已删除 `.ui-visual-review`）；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；核心文档违规算法禁词 **`0` 命中**。

## 追加验收：2026-12-27 Swarm P2（CRAG 门控 + 流式 `faithfulness_patch` + Paas 象限散点 + 观测交叉筛选，`feat/swarm-p2-crag-and-paas-visual`，V24）

- **范围**：严格仅落地 2 项零迁移 `P2` 亮点（CRAG 确定性证据门控与流式 `faithfulness_patch` 闭环；Paas 二维象限散点图与观测台多维交叉筛选），**未发散其余 `P2` 项、0 新增 Flyway 迁移（维持 24 脚本 / V24）**。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`681/681 passed`**（`learning-common` **23**、`learning-service` **340**、`ai-service` **305**、`learning-gateway` **13**；0 失败 / 0 错误 / 0 跳过；含 `CragEvidenceGateTest` 4 项与 `CragAndFaithfulnessPatchTest`）；
  - **Python Knowledge Bridge 单元测试**：**`42/42 passed`**（`3.847s`，`OK`）；
  - **前端全量 Vitest**：**`140` 文件 / `672` passed**（`172.99s`，0 失败，含 `paasEfficiencyChart.test.ts`、`TutorAnswerCard.test.ts`、`EvaluationAdminView.test.ts`、`AdminAgentObservabilityView.test.ts`、`design-system-contract` 与 `compliance-guard` 全绿）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`102` Vue 文件 / `5,433` 用法 / `429` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.94s`），`charts` chunk **`667.60 kB`（gzip `222.80 kB`）**，较瘦身前 `1,117.02 kB` 仍净降 **`-449.42 kB`（`-40.2%`）**；
  - **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`）**`242/242` passed**（0 横向溢出；含 `tutor-faithfulness-patch-card`、`eval-paas-scatter-panel` 双主题真实 `theme-toggle-btn` 切换与 `admin-obs-crossfilter` 热力矩阵点击过滤及复位）；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**（对齐 6 项 `AGENTSCOPE_CRAG_*` / `AGENTSCOPE_FAITHFULNESS_STREAM_PATCH_*` 变量）；Flyway 严格 **`24`** 脚本；8 份核心文档违规算法禁词 **`0` 命中**。

## 追加验收：2026-12-27 六篇顶会顶刊文献驱动四大创新全量门禁（`feat/six-papers-four-innovations`，V24）

- **范围**：全栈落地 F1（`JOL` 学习判断元认知校准 + 10 秒遮蔽微测）、F2（逆向费曼“给迷糊学伴挑错”可教智能体与 V20 同构算分同步）、F3（HippoRAG 式 Hub 抑制型 `PPR + BM25 + RRF` 多跳检索与 2048 条目向量 LRU 缓存，严格隔离 `Space 1` 与 `topK=0`）、F4（PPT 建课 `Space 3` 只读拓扑快照、跨图谱有界 BFS 先修环路/冲突阻断与 EDC 存量规范实体一键归并），**严格保持 0 新增 Flyway 迁移（24 脚本 / V24）且 `learning-service` 业务源码零修改**。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`693/693 passed`**（`learning-common` **30**、`learning-service` **340**、`ai-service` **310**、`learning-gateway` **13**；0 失败 / 0 错误 / 0 跳过；新增 `MetacognitiveCalibrationAndInjectorTest`、`CrossGraphTopologyAuditorTest`、`JolCalibrationAndTuteeTest`、`PptCrossGraphAuditTest` 并扩充 `AiSecurityConfigTest` 与 `GatewayRouteConfigurationTest`）；
  - **Python Knowledge Bridge 单元测试**：**`46/46 passed`**（`3.637s`，`OK`；新增 `test_ppr_and_snapshot.py` 覆盖 2 跳桥接召回、`Space 1`/`topK=0` 零改动隔离、向量 LRU 命中与按空间失效、双参 `FakeScorer` 兼容及 `/internal/knowledge/graph-snapshot` `401/403/200` 边界）；
  - **前端全量 Vitest**：**`141` 文件 / `679` passed**（`150.23s`，0 失败，新增 `TutorJolCalibrationCard.test.ts` 并扩充 `kgTripleQuiz.test.ts`、`TutorAnswerCard.test.ts`、`FeynmanTeachBackPanel.test.ts`、`AdminPptPipelineView.test.ts`、`AdminAgentObservabilityView.test.ts`，`design-system-contract` 与 `compliance-guard` 全绿）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`103` Vue 文件 / `5,515` 用法 / `429` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.80s`，`charts` chunk **`667.60 kB`**）；
  - **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`）**`244/244` passed**（0 横向溢出；覆盖 `tutor-jol-calibration-card` 遮蔽与揭晓、`feynman-tutee-critique` 学伴挑错闭环、`admin-ppt-pipeline` 跨图谱环路详情与规范实体归并、`admin-agent-observability` 校准统计芯片，目视抽检双视口截图后彻底清空 `.ui-visual-review`）；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**（对齐 `BRIDGE_HYBRID_PPR_ENABLED`、`BRIDGE_SCORING_CACHE_SIZE`、`AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED`）；Flyway 严格 **`24`** 脚本；8 份核心文档违规算法禁词 **`0` 命中**。

## 追加验收：2026-12-28 跨会话易混记忆、54 例黄金回归、错题忠实度守卫与微课拓扑校准（`feat/four-closure-enhancements`，V24）

- **范围**：全栈落地 F1（跨会话易混概念情景记忆、满 2 次自主验证自动毕业与学生隐私台账浮层）、F2（零 Token 确定性内核 `54` 例离线黄金基准回归与 LaTeX `booktabs` / Markdown 一键导出）、F3（错题 AI 剖析 `KG-FVA` 事实矛盾守卫与无字母三元组关系微检）、F4（证据微课内嵌局部有向 SVG 拓扑原句联动与课后 `JOL` 遮蔽脱辅校准），**严格保持 0 新增 Flyway 迁移（24 脚本 / V24）且 `backend/learning-service` 业务源码 0 改动**。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`701/701 passed`**（`learning-common` **30**、`learning-service` **340**、`ai-service` **318**、`learning-gateway` **13**；0 失败 / 0 错误 / 0 跳过；新增 `EpisodicMisconceptionMemoryTest` 4 项、`GoldenEvalHarnessServiceTest` 54 例全套断言、`WrongQuestionFaithfulnessGuardTest` 2 项并扩充 `AiSecurityConfigTest` 角色边界）；
  - **Python Knowledge Bridge 单元测试**：**`46/46 passed`**（`6.329s`，`OK`）；
  - **前端全量 Vitest**：**`144` 文件 / `688` passed**（`156.86s`，0 失败；新增 `goldenEvalExport.test.ts`、`TutorEpisodicMemoryPopover.test.ts`、`MicroLessonEvidenceTopology.test.ts` 并扩充 `TutorView.test.ts`、`AdminAgentObservabilityView.test.ts`、`WrongQuestionWorkbenchModal.test.ts`、`MicroLessonView.test.ts`；`design-system-contract` 与 `compliance-guard` 全绿）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`105` Vue 文件 / `5,604` 用法 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.98s`，`charts` chunk **`667.60 kB`** / gzip `222.80 kB`）；
  - **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`）**`246/246` passed**（0 横向溢出；新增 `tutor-episodic-memory-ledger`、`micro-lesson-topology-jol` 与观测台 `54` 例黄金回归表格/导出契约抽检，目视核验双视口截图后彻底清空 `.ui-visual-review`）；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**（对齐 `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED` 与 `AGENTSCOPE_EPISODIC_MEMORY_ENABLED`）；Flyway 严格 **`24`** 脚本；8 份核心文档违规算法禁词 **`0` 命中**。

## 追加验收：2026-12-29 五项文献创新全栈闭环门禁（`feat/literature-five-innovations`，V24）

- **范围**：全栈落地 A1（BEKO 教师答疑三元组抽取、跨图拓扑审计与 `Space 3` 受控反哺）、B1（AlgoBo 二阶可教智能体心智信念子图、Teaching Helper 与隔离随堂小测）、C1-HippoRAG2（段落—短语双部图协同 PPR + 确定性识别记忆种子门控）、C1-SRL（Fan & Gašević 2025 一阶马尔可夫 SRL 过程挖掘与匿名班级汇总，同时修正卸载模式跳转路由 `/tutor?activity=feynman`）与功能 5（刘娟 2025 无侵入行为效率 × 三维主观认知负荷交叉校准与 Spearman 秩相关）。严格维持 **0 新增 Flyway 迁移（24 脚本 / V24）**、**单键 Redis ACL**、**`Space 1/2` 只读物理隔离**。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`746/746 passed`**（`learning-common` **30**、`learning-service` **359**、`ai-service` **344**、`learning-gateway` **13**；0 失败 / 0 错误 / 0 跳过；`1m22s`）；
  - **Python Knowledge Bridge 单元测试**：**`54/54 passed`**（`4.016s`，`OK`；较基线 `46` 新增 `8` 项 HippoRAG 2 双部图与识别记忆用例）；
  - **前端全量 Vitest**：**`145` 文件 / `709` passed**（`158.05s`，0 失败；含 `literatureInnovations.test.ts`、`compliance-guard.test.ts` 与 `design-system-contract.test.ts` 全绿）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`105` Vue 文件 / `5,796` 用法 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.67s`，`charts` chunk **`667.60 kB`** / gzip `222.80 kB`）；
  - **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs`（`1440×900` & `1280×800`）**`246/246` passed**（`5m16s`，0 横向溢出 / 0 `pageerror`；已扩充并目视验图教师答疑反哺面板、AlgoBo 心智图与小测、学习报告 SRL 行为流转画像及评价统计交叉校准面板，完成后彻底清空 `.ui-visual-review`）；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；`git diff --check` 退出码 **`0`**；8 份核心文档违规禁用词 **`0` 命中**。

## 追加验收：2026-12-29 八项国内外前沿论文与开源机制全栈闭环门禁（`feat/eight-literature-innovations`，V24）

- **范围**：归档 **12 篇** arXiv 开放获取 PDF 至上级 `主要参考文献/`（目录现共 `26` 篇 PDF + 映射导读文档），严格维持 **0 新增 Flyway 迁移（24 脚本 / V24）**、**单键 Redis ACL 白名单** 与 **`Space 1/2` / `/api/ai/compare*` 物理隔离**，完整落地 `#5` Tutor CoPilot、`#6` KAQG/KGGDG/KGQuest 变式题草稿工厂、`#7` LightRAG 双层社区摘要检索、`#8` Dialogue-KT 理解证据轨迹 + Classroom Simulacra 4×3 仿真压测、`#1` 学生自建概念图双对齐诊断、`#2` GenMentor 目标技能缺口与预算冲刺路径、`#3` 开放案例 KG-Rubric 透明采分诊断、`#4` OpenMAIC 双视角工程架构微研讨沙盒。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`769/769 passed`**（`learning-common` **`40`**、`learning-service` **`361`**、`ai-service` **`355`**、`learning-gateway` **`13`**；0 失败 / 0 错误 / 0 跳过；较基线 `746` 新增 `23` 项测试）；注：运行 JAR `spring-boot:repackage` 因本机后台运行中的旧服务进程（PID `23740`、`16724`、`13524`）占用文件锁，未强杀用户进程，停服后重跑 `mvn -f backend/pom.xml "-DskipTests" package` 即可生成新版 JAR；
  - **Python Knowledge Bridge 单元测试**：**`56/56 passed`**（`4.708s`，`OK`；较基线 `54` 新增 `2` 项 `test_community_index.py` 双层社区隔离与确定性用例）；
  - **前端全量 Vitest**：**`146` 文件 / `717` passed**（`189.76s`，0 失败；含 `eightLiteratureInnovations.test.ts` 8 项、`compliance-guard.test.ts` 6 项与 `design-system-contract.test.ts` 12 项全绿）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`113` Vue 文件 / `6,008` 用法 / `429` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`charts` chunk **`667.60 kB`** / gzip `222.80 kB`）；
  - **Playwright 双视口 UI 冒烟**：修复 `TutorDebateSandboxPanel.vue` 为语义化 `<h1>` + `<p class="section-description db-sub">` 后，全量重跑 `node scripts/authenticated-ui-smoke.mjs` **`252/252` passed**（`0` 横向溢出 / `0 pageerror` / `pageHeader: true` / `pageDescription: true`），目视抽检 `concept-map-builder`、`case-rubric-panel` 与 `tutor-debate-sandbox` 截图后已彻底清空 `.ui-visual-review`；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**（对齐 `BRIDGE_DUAL_LEVEL_COMMUNITY_ENABLED` 与 `BRIDGE_DUAL_LEVEL_MAX_COMMUNITIES`）；Flyway 严格 **`24`** 脚本；`git diff --check master..HEAD` 退出码 **`0`**；8 份核心文档违规禁用词 **`0` 命中**。

## 追加验收：2026-12-29 软件工程专业特色创新与工程性能优化全栈门禁（`feat/se-clinic-modeling-faded-opt`，V24）

- **范围**：归档 **5 篇** arXiv 开放获取 PDF 至上级 `主要参考文献/`（目录现共 `31` 篇 PDF + 映射导读文档），严格维持 **0 新增 Flyway 迁移（24 脚本 / V24）**、**单键 Redis ACL 白名单** 与 **`Space 1/2` / `/api/ai/compare*` / 外部 `Mecha-QA` 物理隔离**，完整落地 `O1`–`O5`（3D 图谱懒加载、Markdown 引用对齐记忆化、图表 `ResizeObserver`、观测台异步合并刷盘、Bridge Session 小池化、黄金基准扩至 `10` 套 `78` 例、无损抽离 3 个协作者/composable、`scripts/rebuild-backend.ps1`）与 `F-New-1`–`F-New-5`（`.mmd` 建模语义诊断、静态代码走查诊所、渐隐式样例减负实训、教师班级迷思热力叠加与一键干预、AI 助教反事实边界追问）。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`786/786 passed`**（`learning-common` **`49`**、`learning-service` **`362`**、`ai-service` **`362`**、`learning-gateway` **`13`**；0 失败 / 0 错误 / 0 跳过；`01:27 min`，较基线 `769` 新增 `17` 项测试）；
  - **Python Knowledge Bridge 单元测试**：**`57/57 passed`**（`5.515s`，`OK`；较基线 `56` 新增 `1` 项并发 Session 池测试）；
  - **前端 Vitest**：全量跑批 **`148` 文件 / `724` 用例**（首次 `722/724`，修复 `TeachingMisconceptionOverlayPanel` 字号 `11px → 12px` 与 `TeachingDashboardView` 可选链 mock 兼容性后，定向复跑 `design-system-contract` + `compliance-guard` + `seClinicAndOptInnovations` + `TeachingDashboardView` **`29/29 passed`**）；
  - **样式扫描、包体积与生产构建**：`scan-vue-classes` **`118` Vue 文件 / `6,149` 用法 / `429` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`3.33s`，`charts` chunk **`667.60 kB`**，`graph-three` **`565.99 kB`** 已从 `GraphView`/`MasteryMapView` 异步拆离）；
  - **Playwright 双视口 UI 冒烟**：`node scripts/authenticated-ui-smoke.mjs` **`256/256 passed`**（`5m32s`，`0` 横向溢出 / `0 pageerror`），目视复核 `code-clinic-panel` 与 `teaching-misconception-overlay` `1280×800` 全窗口截图排版清晰、对比度良好后彻底清空 `.ui-visual-review`；
  - **运维、部署与合规**：`scripts/rebuild-backend.ps1 -DryRun` 退出码 **`0`**（准确识别本地 PID `23740/16724/13524`）；`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**；Flyway 严格 **`24`** 脚本；`git diff --check master..HEAD` 退出码 **`0`**；8 份核心文档违规禁用词 **`0` 命中**。


## 追加验收：2026-12-30 第十二阶段全栈加固、前端瘦身与 V 模型综合工坊门禁（`feat/stage12-hardening-closure-vmodel`，V24）

- **范围**：落地 6 笔语义化原子提交（Batch 1 后端/Bridge 并发与规则引擎加固 → Batch 2 观测单键收口/鉴权/2B 快速档/`512m` 舱壁/限流分桶/协作者拆分 → Batch 3 前端 Defects 修复/闭环整合/移除 `element-plus` 与动态 `@antv/g6` 瘦身 → Batch 4 V 模型 N1/N2/N3 后端与 13 套件 96 例黄金基准 → Batch 5 V 模型前端工坊与观测台统计卡 → Batch 6 5 篇 arXiv PDF 归档、Playwright 冒烟与 8 份核心文档刷新）。
- **精确自动化门禁数字**：
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`806/806 passed`**（`learning-common` **`61`** / `learning-service` **`363`** / `ai-service` **`368`** / `learning-gateway` **`14`**；0 失败 / 0 错误 / 0 跳过；含 `2026.6-Golden-96` 13 套件 96 例 0 Token 回归）；
  - **Python Knowledge Bridge 单元测试**：**`61/61 OK`**（`5.571s`，新增并发写锁、信号量上限、非连接异常防连坐与模型单次加载双检锁用例）；
  - **前端全量 Vitest**：**`149` 文件 / `728` 用例 passed**（0 失败；含 `seVModelStudioAndClosure.test.ts`、`AdminCentersView.test.ts`、`TutorView.test.ts`、`design-system-contract` 与 `compliance-guard` 全绿）；
  - **样式扫描、减包与生产构建**：`scan-vue-classes` **`122` Vue 文件 / `6,344` 用法 / `429` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；`npm run build` **`0 error / 0 chunk warning`**（`2.97s`，`element-plus` chunk 归零、`SeLifecycleStudioPanel` `24.78 kB` / gzip `7.91 kB`、`charts` `667.60 kB`、`graph-three` `565.99 kB`）；
  - **Playwright 双视口 UI 冒烟**：修复 `TutorDebateSandboxPanel.vue` 语义化 `<h1>` 后全量重跑 `node scripts/authenticated-ui-smoke.mjs` **`258/258 passed`**（`1440×900` & `1280×800`，`0` 横向溢出 / `0 pageerror`），目视抽检 `se-vmodel-blackbox`、`se-vmodel-parsons`、`faded-modal`、`admin-agent-observability`、`tutor-debate-sandbox` 截图后已彻底删除 `.ui-visual-review`；
  - **部署与合规**：`compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**；Flyway（排除 `\target\`）严格 **`24`** 脚本（V24）；5 篇 arXiv PDF（`2505.09830`、`2510.03641`、`2507.15157`、`2509.05995`、`2401.12125`）已校验 `%PDF-` 且 `> 50 KB`；`git diff --check master..HEAD` 退出码 **`0`**；8 份核心文档违规禁用词 **`0` 命中**。

## 追加验收：2026-12-31 V25 每日双轨签到与学习徽章全量门禁（`feat/v25-daily-checkin`）

- **范围**：基于 `108bd01`（spec + plan `f972891`）完成 `V25__user_checkin_and_badges.sql`（移除冗余 `idx_user_checkin_user_date`，仅保留唯一键 `uk_user_checkin_date`）、后端 `checkin` 域服务与 4 项 `afterCommit` 实质学习金星钩子、前端 `useCheckinState` / `CheckinCalendarModal` / `CheckinBadgeGrid` / 顶栏与概览及报告页集成、以及 8 份核心活跃文档基线刷新。
- **精确自动化门禁数字**：
  - **Flyway 迁移脚本**：`backend/learning-service/src/main/resources/db/migration/` 严格 **`25`** 个 `.sql` 脚本（**V25**，递归去重 basename 亦为 **`25`**）；
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`865/865 passed`**（`learning-common` **`62`** / `learning-service` **`412`** / `ai-service` **`375`** / `learning-gateway` **`16`**；0 失败 / 0 错误 / 0 跳过；含 `UserCheckinMigrationTest` **`2/2`**、`CheckinControllerTest` **`4/4`**、`CheckinLearningHooksTest` **`6/6`**、`CheckinServiceTest` **`18/18`**、`platform.compliance.ComplianceGuardTest` **`5/5`**、`ai.ComplianceGuardTest` **`7/7`**）；
  - **前端全量 Vitest（`--maxWorkers=2`）**：**`155` 文件 / `780` 用例 passed**（0 失败；含 `design-system-contract.test.ts` **`13/13`**、`compliance-guard.test.ts` **`6/6`**、`AppRoleNavigation.test.ts` **`19/19`**、`DashboardView.test.ts` **`6/6`**、`CourseView.test.ts` **`10/10`**、`useCheckinState.test.ts` **`15/15`**、`CheckinCalendarModal.test.ts` 等全绿）；
  - **样式扫描与生产构建**：`scan-vue-classes.mjs --check` **`125` Vue 文件 / `6,585` 用法 / `434` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；新增 `.vue <style>` **`0 #hex` / `0 transition: all`**；`npm run build` **`0 error / 0 chunk warning`**（`2.98s`，`charts` chunk **`667.60 kB`**、`graph-three` **`565.99 kB`**）；
  - **学术合规与仓库卫生**：8 份核心文档遗忘算法禁用词 **`0` 命中**。

## 追加验收：2027-01-01 第十四阶段闭环打通与前沿防护迁移全量门禁（Stage 14，零新增 Flyway 迁移 / V25）

- **范围**：综合落地 Stage 14 Batch A（① SSE 主通道 `AnswerStreamSession` 接通 `MeanCache` 语义缓存快路径与观测台命中率；② `MRBench` 八维教学法在线审计、观测台 8 维条形卡与 ES 全文佐证前端透出；③ `EduCAT` 题库实证标定 `GET /api/admin/question-bank/calibration` 与 `POST /api/admin/question-bank/calibration/{questionId}/apply`，留一法 `r_pb` 与反哺 `AdaptivePracticeService`；④ `FSRS-DSR` 未来 7 天负荷预测 `GET /api/study-plans/forecast` 与 `BLOCKED | INTERLEAVED` 穿插每日计划）及 Batch B（⑤ `ScaffoldingCollapseGuard` 防支架崩塌与抗盲从护栏 + **`2026.8-Golden-126`** 16 套件 126 例；⑥ `TransKT` 跨课程概念迁移冷启动只读先验提示；⑦ `Graphusion`/`TutorQA` 笔记图谱覆盖度体检闭环 `POST /api/learning/notes/{id}/coverage-audit` 与一键加入闪卡/助教补漏），并归档 **6 篇**新 arXiv PDF 至 `主要参考文献/`（`2502.18940`、`2510.02663`、`2505.13489`、`2410.17600`、`2504.19413`、`2607.19371`，均校验 `%PDF-` 且 `> 1 MB`，目录现共 **52 篇** PDF）。
- **精确自动化门禁数字**：
  - **Flyway 迁移脚本**：`backend/learning-service/src/main/resources/db/migration/` 严格 **`25`** 个 `.sql` 脚本（**V25**，零新增迁移）；
  - **后端 Maven 四模块（Temurin JDK `21.0.13+9`）**：**`887/887 passed`**（`learning-common` **`68`** / `learning-service` **`423`** / `ai-service` **`380`** / `learning-gateway` **`16`**；0 失败 / 0 错误 / 0 跳过；含新增 `AnswerStreamSessionTest` SSE 缓存命中与绕过、`QuestionItemCalibrationServiceTest`、`StudyPlanServiceTest` 穿插与 7 天预测、`ScaffoldingCollapseGuardTest`、`GoldenEvalHarnessServiceTest` 16 套件 126 例、`CrossCourseTransferAnalyzerTest`、`NoteCoverageAuditorTest`）；
  - **Python Knowledge Bridge 核心单元测试**：`.venv\Scripts\python.exe -m unittest test_pcst_pruner.py test_ppr_hybrid_ranker.py test_ppr_and_snapshot.py -v` **`15/15 OK`**（`0.219s`）；
  - **前端全量 Vitest（`--maxWorkers=2`）**：**`155` 文件 / `783` 用例 passed**（`181.57s`，0 失败；含 `StudyPlanAndReviewView.test.ts` 新增 `INTERLEAVED` 与 7 天预测测试及 `design-system-contract`、`compliance-guard` 全绿）；
  - **样式扫描与生产构建**：`scan-vue-classes.mjs --check` **`126` Vue 文件 / `6,740` 用法 / `436` 全局类 / `0 missing classes`**；`git grep -n "!important" frontend/src/` **`0` 命中**；本轮修改 `.vue <style>` **`0 #hex` / `0 transition: all`**；`npm run build` **`0 error / 0 chunk warning`**（`3.86s`，`charts` chunk **`667.60 kB`**、`graph-three` **`565.99 kB`**）；
  - **学术合规与仓库卫生**：`git diff --check` 退出码 **`0`**；生产代码与活跃核心文档 `docs/api.md`、`docs/test-report.md`、`README.md` 中违规遗忘算法名称 **`0` 命中**（8 处命中均为自动化负向断言）。
