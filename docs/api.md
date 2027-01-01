# 接口摘要

统一入口为 http://127.0.0.1:8080/api。除注册、登录、刷新、退出和健康检查外，使用 Authorization: Bearer <accessToken>。管理员接口要求当前签名令牌角色为 ADMIN，后端执行角色校验。

| 方法 | 路径（省略 /api） | 请求或说明 |
| --- | --- | --- |
| POST | /auth/register | username、password（8–72字符）、displayName；返回201及访问/刷新令牌 |
| POST | /auth/login | username、password |
| POST | /auth/refresh | refreshToken；一次使用后立即轮换，并发 401 客户端执行 Single-flight 保护 |
| POST | /auth/logout | refreshToken；返回204 |
| PATCH | /auth/password | currentPassword、newPassword（8–72字符）；修改成功返回204并撤销当前用户所有活跃刷新令牌 |
| GET | /auth/me | 当前用户ID、显示名称和角色 |
| GET | /system/status | 当前账号可见的 MySQL、Redis、RabbitMQ、Python Bridge/知识图谱和 AI 服务状态；只返回状态、检查时间和功能影响，不返回地址、密钥或异常栈 |
| GET | /courses | 启用的课程 |
| GET | /courses/{courseId}/study | 章节、小节正文、目标、资源和本人完成状态 |
| PUT | /courses/{courseId}/study/sections/{sectionId}/progress | completed；身份来自令牌 |
| GET | /knowledge/points | 可选 courseId；个人掌握度与可选双值保持字段（peakMastery、effectiveMastery、daysSinceLastPractice、reviewUrgency） |
| GET | /knowledge/graph?entity=... | nodes、edges、evidence、available；2D G6 与 3D Three.js 共用该只读响应，离线503；当 `spaceId=2`（课件扩展图空间）或 `spaceId=3`（九门中文学科图空间）命中时，`evidence` 三元组可附带只读 EKG 课件溯源 `provenance`（`sourceDocument`、`section`、`slideNumbers`、`evidenceQuote`、`qualifiers`；`spaceId=3` 额外返回 `subjectId`、`subjectName`），`spaceId=1` 不附带 |
| GET | /knowledge/learning-path?targetId=... | 当前用户的传递先修路径；先修解锁严格以历史峰值 `max(peakMastery, mastery)` 为准；节点含 mastery/status/prerequisiteIds 及可选 peakMastery/effectiveMastery/daysSinceLastPractice/reviewUrgency，循环关系有界返回并标记 cycleDetected |
| GET | /knowledge/mastery-map?courseId=... | 当前用户的知识点掌握图谱；返回节点掌握度、答题统计、到期复习数量、先修状态、边与可选双值保持字段（peakMastery/effectiveMastery/daysSinceLastPractice/reviewUrgency）及可选费曼主观评估分 `feynmanScore`；不写入图空间 |
| GET | /quizzes | 可选 knowledgePointId；不返回答案 |
| POST | /quizzes/{id}/submit | answer: 字符串数组；返回 correct、correctAnswer、explanation |
| POST | /quizzes/{id}/diagnosis | selected: 本次选择的选项键；只返回管理员已配置且与所选干扰项匹配的错因、课程小节和类似题，不根据一次错误答案臆测原因 |
| GET | /wrong-book | 本人尚未掌握的错题 |
| POST | /wrong-book/{id}/review | answer；对原错题进行判分 |
| POST | /wrong-book/{id}/mastered | 手动标记已掌握，204 |
| GET | /spaced-reviews/due | 本人到期复习队列；可选 wrongQuestionId 定点打开；返回题目、客观作答和间隔 |
| GET | /spaced-reviews/paused | 本人暂停中的复习项 |
| POST | /spaced-reviews/{wrongQuestionId}/review | answer、recallRating(0–3)、requestKey(UUID)；同请求幂等；错答缩短至10分钟 |
| PUT | /spaced-reviews/{wrongQuestionId}/state | ACTIVE、PAUSED、MASTERED |
| GET | /flashcards | 可选 courseId、dueOnly；读取本人 V18 概念闪卡（融合知识点摘要、小节学习目标与间隔状态，仅 STUDENT） |
| POST | /flashcards/{knowledgePointId}/review | recallRating(0–3)；提交主动回忆自评并按固定间隔规则持久化至 `flashcard_review_state`（仅 STUDENT） |
| GET | /study-plans/today | 读取或生成本人今日计划 |
| POST | /study-plans | budgetMinutes(5–240)，生成/重新生成本人今日计划 |
| PUT | /study-plans/tasks/{taskId} | action=COMPLETE 或 SKIP；完成需有课程阅读/正确答题/正确复习记录 |
| GET | /dashboard/overview | 掌握度、总答题、正确率、未掌握错题、最近七日答题次数及可选汇总双值保持字段（peakMastery、effectiveMastery、daysSinceLastPractice、reviewUrgency） |
| GET | /recommendations | 知识点、优先级、推荐类型、解释及可选保持度/预警字段；结合基于半衰期（14 天）的 FADING/DUE 遗忘预警纳入可解释排序与理由；五分钟缓存、MySQL快照 |
| POST | /diagnosis/feynman-records | 仅 STUDENT；将 AI 助教费曼自检结果（覆盖要点/遗漏/误区数）沉淀入 `feynman_diagnosis_record`，按服务端公式计算主观理解分 `comprehensionScore` 并失效个人推荐缓存 |
| GET | /diagnosis/learning-pathway | 仅 STUDENT；可选 `courseId`、`refreshGuidance`；融合难度加权客观表现、14 天半衰期保持、费曼主观理解与未掌握错题计算多源认知状态 `theta`，判定 6+1 类典型学情画像，按公式(3)（`0.3*outdeg + 0.5*(1-theta) + 0.2*pre`）与拓扑+BFS 生成 2–5 步最简先修路径，调用 `/ai/learning-guidance` 生成循证导学建议（离线时自动降级 `RULE_FALLBACK`），并维护 `ACTIVE` 闭环周期快照 |
| POST | /diagnosis/cycles/start | 仅 STUDENT；可选 `courseId`；归档既有 `ACTIVE` 周期为 `SUPERSEDED`，以当前认知状态作为新基线开启新一轮导学闭环 |
| POST | /diagnosis/cycles/{cycleId}/rediagnose | 仅 STUDENT 且仅归属本人（越权返回 404）；对比初诊基线与当前多源认知状态计算增益 `averageGain`，达标（≥ 60%）节点标记 `RESOLVED` 移出薄弱集，增幅不显著（< 5%）节点标记 `NEEDS_REINFORCEMENT` 并自动切换推荐学习资源类型进行二次强化 |
| GET | /reports/learning?days=7&courseId=... | 当前用户阶段性学习报告；days 为1–30，按课程返回阅读、练习、复习、计划、每日活动、章节、知识点数据及可选 `diagnosisClosure`/`wrongRemediation` 闭环汇总 |
| GET | /reports/learning/export?days=7&courseId=... | 同口径 UTF-8 CSV 导出；仅导出当前用户可见汇总 |
| GET | /reports/portfolio?days=7&courseId=... | **仅 STUDENT（ADMIN 403、未登录 401）**；零迁移只读聚合个人学习成长档案 / 考前复习讲义，返回最新 V20 认知诊断摘要、V17 遗忘预警薄弱清单、V21 错题本归因要点与真实关联三元组（绝不含 `answer_json`/`explanation`）、费曼自检遗漏点、个人笔记与启用课程收藏 |
| GET | /learning/notes?sectionId=... | 当前用户的课程小节笔记；可选知识点筛选，结果按最近更新时间排序 |
| POST | /learning/notes | 创建本人笔记；sectionId 与 knowledgePointId 必须二选一，支持标题、正文和最多10个标签 |
| PUT / DELETE | /learning/notes/{id} | 更新或删除本人笔记；不能操作其他用户记录 |
| GET / PUT | /learning/bookmarks | 查询或设置本人课程小节/知识点收藏状态 |
| GET / POST | /tutor/sessions | 查询个人会话 / 创建会话 title |
| GET / POST | /tutor/sessions/{id}/messages | 查询 / 保存 role、content、mode、metadata；每会话最多200条 |
| PATCH | /tutor/sessions/{id} | 重命名本人会话；title 必须为1–120个非空字符；不属于当前用户时返回404 |
| DELETE | /tutor/sessions/{id} | 仅删除本人会话，204 |
| POST | /tutor/unresolved-questions | 仅 STUDENT；提交 AI 0-三元组未覆盖提问工单（`questionText`、可选 `sessionId`/`messageId`/`aiFallbackAnswer`/`knowledgePointHint`），按 `(studentId, tutorMessageId)` 与 `PENDING` 重复去重幂等返回 |
| POST | /tutor/unresolved-questions/triage | 仅 STUDENT；方案 2 零证据分级分流：过滤寒暄/无效短句（`SKIPPED_CHITCHAT`），优先检索教师既往 `RESOLVED` 答疑知识库脱敏复用权威回复（`MATCHED_RESOLVED`，不泄露原提问学生身份），仍未命中则自动建单（`ESCALATED`，不写入多余 AI 保守文本） |
| GET | /tutor/unresolved-questions/mine | 仅 STUDENT；查询本人转交记录，支持 `status=ALL/PENDING/RESOLVED` 与 `keyword` |
| GET | /tutor/unresolved-questions/unread-count | 仅 STUDENT；返回已由教师解答且学生尚未查收的 `{ unreadCount }` |
| PATCH | /tutor/unresolved-questions/{id}/read | 仅 STUDENT 且仅归属本人；标记教师回复已读，跨学生访问返回403 |
| GET | /tutor/unresolved-questions/stream | 仅 STUDENT SSE 通知流（`text/event-stream`）；建连发送 `event: connected`，管理员回复提交事务提交后实时推送 `event: teacher-reply` |
| POST | /ai/ask | question、mode；可带有界 historyMessages/historyEntities |
| POST | /ai/micro-lesson | 内部微课生成接口；使用直接输出 system prompt 和 2048 token 专用上限，避免推理型模型耗尽默认 1024 token 后正文为空 |
| POST | /ai/tutor/hint | question、level(1–3)、可选历史；一级思考方向、二级课程证据、三级完整解析；无证据时安全响应 |
| POST | /ai/feynman/evaluate | knowledgePoint(非空、<=100字)、studentExplanation(10–2000字)、可选 courseId；**严格仅限 STUDENT 角色**（ADMIN 返回 403、未登录 401）；只读检索图谱并对比返回 coveredPoints、missingTriples（仅真实证据子集）、misconceptions、followUpQuestion 与 evidenceTriples；图谱离线返回 503 KNOWLEDGE_UNAVAILABLE，绝不泄露后台系统提示词 |
| POST | /ai/learning-guidance | 仅 STUDENT 角色（ADMIN 返回 403、未登录 401）；接收学情画像与最简先修路径步骤，结合真实平台资源名称与可选图谱三元组输出 JSON 结构化自然语言导学建议（含 `<think>` 清洗与外链过滤；模型不可用时调用方降级为确定性 `RULE_FALLBACK`） |
| POST | /ai/ask/stream | 相同输入，SSE状态、证据、文本片段与完成结果 |
| POST | /ai/compare | question、includeAblations；共享检索证据，保持生成配置一致 |
| GET | /ai/dependencies | 默认模型与Python依赖状态，以及 RANKED 专用模型的开关、配置状态和模型ID；不返回 Key、地址或凭据。`rankedModelStatus=CONFIGURED` 仅表示配置完整，不代表远端推理服务健康 |
| GET | /experiments | 本人最近100次实验（ADMIN-only） |
| POST | /experiments/run | question（或任务指派 taskId）；includeAblations、referenceAnswer、expectedEntities可选；后端调用AI并保存实际结果；学生任务运行不返回参考答案与评分标准 |
| PUT | /experiments/{id}/ratings | ratings对象，键为本次成功返回的模式，值1–5 |
| GET | /experiments/export | 当前用户实验的服务端 CSV 导出；包含问题、实验类型、条件、证据返回顺序、耗时、模型/生成参数快照、提示词版本/hash、分项指标、人工评分和错误状态；不包含任何提示词正文 |
| GET | /experiments/export/json | 与 CSV 同口径的 JSON 导出，schemaVersion=`experiment-export-v2`；RANKED 只保留版本/hash元数据，不返回后台固定系统提示词 |
| GET | /admin/experiments/fixed-suite | 管理员固定实验案例目录（ADMIN-only）；返回 suiteVersion 与 cases 列表，字段仅含 caseId、question、sourceSection、knowledgePoint，不含答案 key，不构成参考答案语料 |
| GET | /experiment-tasks | 当前用户被分配的实验任务；包含服务端权威 taskOrder 与 assignment 状态 |
| POST | /experiment-tasks/{assignmentId}/start | 开始当前用户的实验分配；任务必须处于 OPEN，运行问答不提前结单 |
| GET / POST | /admin/experiment-tasks | 管理员查询 / 创建实验任务 |
| POST | /admin/experiment-tasks/{id}/groups | 新增实验组；name、conditionKey、sortOrder、taskOrder（A→B 或 B→A，V16 持久化字段，不代表随机化） |
| POST | /admin/experiment-tasks/{id}/assign | 将用户ID列表分配到指定实验组，原子派发且仅允许 STUDENT 账号 |
| PUT | /admin/experiment-tasks/{id}/status | DRAFT、OPEN、CLOSED |
| GET | /admin/experiment-tasks/export?taskId=... | 导出任务、实验组、参与者、状态和真实运行次数 CSV |
| GET | /evaluations/sessions | 当前用户评估会话；包含条件、任务顺序、已完成阶段列表（completedPhases）、用时和 Paas 评分状态 |
| POST | /evaluations/sessions | conditionKey、taskKey、taskOrder、assignmentId、consentVersion、consentAccepted；创建带知情同意的评估会话，startedAt 由服务端生成 |
| POST | /evaluations/sessions/{id}/measurements | phase=PRE、POST、DELAYED 或 EQUIVALENT，score(0–100)；延后测验独立保存，向导严格按阶段流转 |
| POST | /evaluations/sessions/{id}/complete | elapsedSeconds、psychologicalEffort(1–9)、feedback；结束单任务计时（用时由服务端时间差权威计算），提交评估后才闭环完成 assignment 并保存 Paas/反馈 |
| GET | /admin/evaluations/summary | 按条件返回 n、均值、中位数、标准差、四分位距、增益、用时和反馈数；仅管理员 |
| GET | /admin/evaluations/export | 去标识化 CSV；参与者真实 userId 转为稳定匿名编号，保留分组、任务顺序、条件、用时、Paas、前/后/延后测验，不导出身份字段 |

问答实验导出中的 `promptVersion`、`promptSha256`、`systemPromptSha256` 只用于复现和版本核对；服务端不会导出提示词正文，尤其不会导出 RANKED 后台固定证据约束系统提示词。自动指标与人工评分分栏保存；失败条件保留错误状态但不进入成功答案统计。

### 学习助手多会话对话

`/tutor` 仅允许 `STUDENT` 角色访问，并在顶栏支持“自由答疑”、“费曼自检”（`/tutor?activity=feynman&entity=...`）与“教师答疑”（`/tutor?activity=teacher&questionId=...`）三分段活动切换。自由答疑继续复用 `/tutor/sessions` 会话列表和 `/tutor/sessions/{id}/messages` 历史消息，通过 `PATCH /tutor/sessions/{id}` 重命名；当图谱服务在线正常返回但命中 **0 条三元组证据**（`triples: []`, `knowledgeMatched: false`）时，交互式问答（含 `RANKED_MODEL_ENABLED=true` 专有模型模式）短路返回统一提示“当前内容在课程知识图谱中暂未查询到相关资料...”而不生成无依据文本或抛出 `KNOWLEDGE_INSUFFICIENT`，并由前端调用 `POST /tutor/unresolved-questions/triage` 先过滤无效寒暄再匹配教师既往答疑库，未命中则自动转交教师工单；实验对比接口 `/api/ai/compare*` 仍保持严格证据筛选基线不变。当知识图谱/模型服务离线返回 `503` 时保持诚实报错且**绝不**自动转交。费曼自检调用 `POST /ai/feynman/evaluate` 仅展示真实图谱对照辅助建议与合规免责小字，绝不将对照诊断结果写入正式考核分数。所有读写、重命名、删除及转交查询操作都按 JWT 当前用户校验归属。

`POST /ai/ask/stream`、`POST /ai/ask` 与 `POST /ai/tutor/hint` 保持向后兼容，新增可选 `entities` 字符串列表（最多 10 个，供学习助教带入当前焦点实体，配合别名补全、基于 BEKO `EF-IDF` 逆频度特异性的有界 2 跳桥接扩展与相关性重排提升召回准确性；实验对照与消融路径保持原基线不变）。| 在 `spaceId=2` 与 `spaceId=3` 且 `topK>0` 时，返回的 `triples` 项可携带只读课件溯源 `provenance`（`sourceDocument`、`section`、`slideNumbers`、`evidenceQuote`、`qualifiers`；`spaceId=3` 额外返回 `subjectId` 与中文 `subjectName`），`spaceId=1` 与 `topK=0` 原始消融模式保持省略该字段。SSE 事件保持兼容：`status` 表示生成阶段，`knowledge` 返回真实实体/三元组证据，`delta` 返回增量回答，`done` 返回完成结果，`error` 返回结构化失败。学习助手支持停止生成和失败重试；中断或失败的回答不会被当作有效成功答案。课程/图谱页面可通过 `courseId`、`sectionId`、`knowledgePointId`、`entity` 查询参数进入助教，参数只用于显示学习上下文、注入可选 `entities` 和构造有限历史，不会把隐藏系统提示词发送到浏览器或保存到消息 metadata。
| GET / POST | /admin/courses | 查询全部课程 / 创建课程 |
| PUT | /admin/courses/{id} | code、name、term、description、graphSpaceId；允许 `1` 或 `3`（默认 3），禁止绑定至课件只读扩展空间 `2`（返回 400） |
| PUT | /admin/courses/{id}/enabled | enabled |
| GET | /admin/knowledge-points?courseId=... | 同课程知识点映射 |
| GET | /admin/courses/{courseId}/prerequisite-quality | 只读先修关系质量报告；检查无效 JSON、坏 ID、重复/缺失/跨课程/自引用与循环；仅管理员 |
| GET / POST | /admin/questions | 查询（可选courseId） / 创建题目 |
| PUT | /admin/questions/{id} | 更新题型、内容、选项、答案、解析、难度及知识点 |
| PUT | /admin/questions/{id}/enabled | enabled |
| GET | /admin/question-bank/versions?courseId=... | 查询管理员可见的题库版本及题目数量 |
| POST | /admin/question-bank/versions | 创建 DRAFT 版本；courseId、versionName、sourceFilename |
| POST | /admin/question-bank/versions/{id}/import | 导入 questions 数组；逐行返回 totalRows、successCount、errorCount 和错误行，不合格题目不会写入 |
| PUT | /admin/question-bank/versions/{id}/publish | 发布非空草稿；启用当前版本题目并归档同课程旧版本 |
| GET | /admin/micro-lessons?courseId=... | 查询管理员可见的微课草稿、发布状态和证据摘要 |
| POST | /admin/micro-lessons/generate | courseId、sectionId；从真实课程小节、图谱三元组、聚合错题、自测题和先修知识生成独立草稿 |
| PUT | /admin/micro-lessons/{id}/publish | 发布微课草稿；同一小节旧发布版本归档 |
| GET | /courses/{courseId}/study/sections/{sectionId}/micro-lesson | 学生读取已发布微课；未发布返回404，不返回草稿 |
| GET | /admin/questions/{id}/diagnostics | 查询该题已配置的干扰项错因关联；仅管理员 |
| PUT | /admin/questions/{id}/diagnostics | entries: optionKey、knowledgePointId、rationale 数组；仅允许同课程启用知识点和非正确答案干扰项 |
| GET | /admin/content/coverage-audit | 可选 courseId；基于 V18 课程/章节/知识点/题目/错因/微课/闪卡表执行只读 SQL 聚合与透明规则缺口审计（`ADMIN` 200、`STUDENT` 403、未登录 401；未知课程 404） |
| GET | /admin/unresolved-questions | 仅 ADMIN；汇总查询学生转交的未解决问题队列（`pendingCount`、`resolvedCount`、`totalCount`、`items`），支持 `status` 与 `keyword` 筛选（兼容 MySQL 8 `ONLY_FULL_GROUP_BY`） |
| POST | /admin/unresolved-questions/{id}/reply | 仅 ADMIN；提交或更新教师解答内容（`replyContent`），状态置为 `RESOLVED` 并重置 `studentRead=false`，事务提交后通过 `UnresolvedQuestionNotificationBroker` 实时推送 SSE 给目标学生 |

题目管理输入：courseId、knowledgePointId、type（SINGLE/MULTIPLE/TRUE_FALSE）、stem、options（key/text数组）、answer（key数组）、explanation、difficulty（1–5）。判断题选项键为 TRUE 与 FALSE，选择题为 A–H。知识点必须属于题目的同一启用课程。学生提交无效选项返回400，不保存错误学习事件。

错误状态含义：400输入错误，401身份无效，403无权限，404资源不存在或不属于当前用户，409冲突，503依赖暂不可用。业务错误包含 code、message 和 timestamp；AI错误详见 ai-contract.md。前端只在实际身份失效时处理登录续期，不能因503清除登录。

Wave 4 稳定性错误码：AI 普通调用返回空文本时使用 MODEL_EMPTY；AI 流式请求在没有任何文本片段时发送 error 事件并使用同一错误码；Python 知识检索不可用使用 KNOWLEDGE_UNAVAILABLE；比较总时限耗尽使用 COMPARISON_TIMEOUT。这些错误不会生成空答案、静态图谱或成功实验指标。

## 只读 Python 契约

POST /api/knowledge/retrieve 输入含 question、entities、historyEntities、historyMessages、relation、spaceId=1、topK。返回 entities、triples（subject/predicate/object/score）、prompt、hasEvidence、promptTemplate。

浏览图谱时 topK 限制1–200。消融研究使用 topK=0 保留已有Python的原始检索顺序，并额外执行响应大小与三元组数量上限；超过上限返回明确失败，不伪造顺序。不存在图谱写接口。

图谱 Java 客户端使用 PYTHON_GRAPH_CONNECT_TIMEOUT（默认3s）和 PYTHON_GRAPH_READ_TIMEOUT（默认20s）；超时、HTTP错误、空响应或非法三元组统一映射为知识图谱依赖失败。AI Python 检索客户端继续使用 python.knowledge.connect-timeout、read-timeout、响应字节上限和原始三元组数量上限。

## 评测口径

问答实验页面把 `expectedEntities` 作为逐项填写的字符串数组提交，最多 40 项；空项忽略，每个输入框整体作为一个目标字符串，不按逗号、顿号等标点拆分。它用于答案召回率计算，不是三元组主语/关系/宾语，也不会作为提示词发送给模型；多个目标应分别填写在不同输入框。本题既可只填核心词 `动宾短语`，也可把带标点的完整标准答案作为一个目标短语填写。默认参考答案保留评测者给出的完整表述（包括示例）；当前图谱证据只支持“动宾短语描述处理逻辑”，没有提供“校验权限、生成报表”示例。受证据约束的回答不会擅自补入这两个例子，因此 ROUGE-L/BLEU 可能低于包含这些例子的回答；这反映参考答案与图谱证据覆盖范围差异，不应通过改短参考答案掩盖。实验比较中的 `RANKED` 使用 `ranked-grounded-v3`：保留 Python 原始提示词作为 user 消息，先选择直接回答问题的候选证据，再要求回答逐条包含选中三元组的主体、关系和宾语，并按关系语义自然组织汉语句子；“规则、类型、方式、形式”等标签关系直接接宾语，“实质、定义、含义”等名词性判断关系使用“是/为”，不机械用冒号替代连接词。校验缺项则失败；普通 `/ai/ask` 与 `/ai/ask/stream` 的 `RANKED` 行为不变。`result.prompt` 与 `promptSha256` 对应原始 user 提示词，隐藏的服务端系统提示词正文不返回客户端；`provenance` 记录 `promptSource=PYTHON_ORIGINAL_PLUS_SYSTEM_PROMPT`、版本与 `systemPromptSha256`，`grounding` 记录候选、选择、原始输出、校验结果、耗时和 token。多事实证据不足、证据编号无效或回答未覆盖选中事实任一三元组要素时返回失败，不进入答案指标或人工评分。新旧 RANKED 结果不能混合解读；旧结果没有系统提示词版本标记。

results 为后端 AI 服务的实际响应；evaluation.source=SERVER_AI_SERVICE。V2遗留浏览器导入记录标注 LEGACY_BROWSER_IMPORT。evaluation.metricsByMode 仅包含成功生成结果。参考答案为空时 ROUGE-L/BLEU 为 null，期望实体为空时实体召回率为 null；失败模式不允许人工评分。

问答实验页面另外提供客户端 CSV 展平导出和原始 JSON 导出；导出字段包含运行时间、实验类型、策略、模型变体、成功/失败、耗时、分项指标、人工评分、回答和错误信息。失败运行保留在报告中但不进入成功答案指标或人工评分。

ROUGE-L 使用小写 Unicode 字母/数字字符序列的最长公共子序列F1；BLEU 使用同一分词，最大4阶并对短文本采用有效阶数，不做平滑；实体召回率按去重的期望实体是否出现在回答中计算。它们不等同于完整事实正确性。个人跨次统计包含不同问题与配置，正式论文分析应导出后按评测集和配置分组。

### 固定案例与批次实验边界

- `GET /admin/experiments/fixed-suite` 为管理员提供只读的固定实验套件 manifest，包含 8 个由系统预置的典型案例（仅含 `caseId`、`question`、`sourceSection` 与 `knowledgePoint`），不含答案 key，也不构成教师审核过的参考答案 corpus。
- 批次实验队列仅驻留浏览器内存（browser-only batch queue），逐项调用真实 `POST /experiments/run` 并独立保存，失败继续推进；队列与进度不声称服务端持久队列或刷新恢复；现有 compare endpoint 超时时间最长支持 600s。
- 数据库 Flyway 迁移已应用至 **V25**（在 V20 `V20__cognitive_diagnosis_closed_loop.sql` 基础上包含 `V21__wrong_question_closed_loop.sql`、`V22__wrong_question_indexes.sql`、`V23__batch2_reliability_indexes.sql`、`V24__multi_subject_space3_switch.sql` 与 `V25__user_checkin_and_badges.sql` 共 25 个不可变迁移脚本）。

## 最终合规守卫

- `backend/ai-service` 的守卫测试确认证据不足时返回结构化失败且不调用答案生成；grounding 轨迹只保留策略版本和提示词 hash，不返回固定系统提示词正文。
- `AiExperimentController` 在保存和返回实验结果前清洗 RANKED 的 `prompt`、`systemPrompt*` 正文，只保留 `systemPromptVersion`、`systemPromptSha256` 等可复现元数据；DIRECT/TRIPLES 的原始提示兼容保留。
- `backend/learning-service` 的守卫测试确认实验导出不含 `prompt` 正文，`/knowledge/graph` 的依赖失败直接返回 503/结构化故障，不生成静态节点；学生题目投影在提交前不含 `answer`、`answerJson` 或 `correctAnswer`。
- 前端守卫测试扫描助教、实验、总览、推荐、评价和登录视图，禁止 RANKED 后台提示词标识及“机器学习知识追踪”“采集生理信号”“已证明降低认知负荷”等越界表述；图谱离线分支必须显示真实错误/等待连接状态。
- 前端 `/api` 仍只代理到 Gateway；SSE 仍由 Gateway/Nginx 关闭缓冲并使用 300 秒超时。最终 Vite 供应商分包和 28 项 Playwright 路由级巡检记录见验收报告。

## 封版模块与环境对齐

- `frontend/src/api/client.ts` 是兼容重导出入口；认证、课程、知识图谱、练习复习、评估、实验、管理、推荐、系统状态和助教请求分别位于 `frontend/src/api/` 对应域模块，既有调用方无需更改 import。
- `deploy/compose.server.yml` 与 `deploy/.env.server.example` 的变量插值一一对应；`RABBITMQ_VHOST`、`PYTHON_GRAPH_CONNECT_TIMEOUT`、`PYTHON_GRAPH_READ_TIMEOUT`、`AI_MODEL_HTTP_TIMEOUT`、`AI_STREAM_TIMEOUT` 和 RANKED/Qwen 可选参数均有明确默认值或占位符。
- 本轮没有修改 Mecha-QA、Python Bridge、NebulaGraph 图空间、模型权重或 Java REST/SSE 契约。

## 角色边界

- 学生个人学习接口（课程阅读进度、题库作答、错题/间隔复习、学习计划、推荐、笔记、评估会话、实验任务领取、个人图谱和报告）由 learning-service 使用 `@PreAuthorize("hasRole('STUDENT')")` 保护。
- 管理接口继续使用 `hasRole('ADMIN')`；实验对照接口按业务同时服务学生任务和管理员工作台，但学生分配只接受 `STUDENT` 账号。
- 教学看板与评估汇总 SQL 显式连接 `sys_user.role='STUDENT'`，管理员账号不会进入班级学情、薄弱点、评价统计或实验分组样本。


## 错题闭环与教研干预扩展接口（V21）

- `POST /api/ai/wrong-question/analyze`（`ai-service`，STUDENT）：基于题目、错选选项、静态诊断与知识图谱三元组输出结构化归因（支持 `LLM` 与 `RULE_FALLBACK` 降级）。
- `POST /api/quiz/wrong-questions/{questionId}/analyze?forceRefresh=false`（`learning-service`，STUDENT）：编排图谱三元组检索、调用 `ai-service` 并按 `(user_id, question_id, last_wrong_option)` 缓存。
- `GET /api/quiz/wrong-questions/{questionId}/remediation-context`（`learning-service`，STUDENT）：返回缓存剖析、消错验证进度（`verifiedCount / targetVerifyCount`）与凭证日志。
- `GET /api/quiz/wrong-questions/{questionId}/similar-questions?limit=4`（`learning-service`，STUDENT）：四维加权召回同源相似题（`SAME_KP` / `TRIPLE_NEIGHBOR` / `PREREQUISITE` / `SIMILAR_MISCONCEPTION`）。
- `POST /api/quiz/wrong-questions/{sourceQuestionId}/verify-attempt`（`learning-service`，STUDENT）：原地作答判题、发布 Outbox 事件、达标自动消错（`VERIFIED`）并联动 `StudyPlanService`。
- `POST /api/quiz/wrong-questions/{questionId}/to-flashcard` & `to-note`（`learning-service`，STUDENT）：幂等生成防错闪卡/错题笔记（返回 `alreadyExists`）。
- `GET /api/admin/teaching-dashboard`：向后兼容扩展 `commonMistakes` 字段（高频错题、最高频误选选项、共性错因与卡壳三元组）。

## 跨模块闭环扩展接口（V22）

- `POST /api/tutor/unresolved-questions/{id}/to-note`（`learning-service`，STUDENT）：仅限 `RESOLVED` 工单，按 `[教师答疑#{id}]` 幂等保存学习笔记并返回 `{ noteId, knowledgePointId, alreadyExists, message }`。
- `POST /api/tutor/unresolved-questions/{id}/to-flashcard`（`learning-service`，STUDENT）：仅限 `RESOLVED` 工单，幂等生成复习闪卡并返回 `{ knowledgePointId, knowledgePointName, alreadyExists, message }`。
- `GET /api/reports/learning` & `/export`：向后兼容新增 `wrongRemediation`（`{ unmasteredCount, masteredTotal, verifiedCount, periodRemediatedCount, remediationRate, errorTypeDistribution: [{ errorType, count }] }`）与对应 CSV 汇总行。
- `POST /api/ai/learning-guidance`（`ai-service`，STUDENT）：请求模型新增可选兼容字段 `recentErrorTypes: string[]`，用于将近期未消错高频错因融入导学建议与规则兜底。

## V23 安全治理、可靠性闭环与复习讲义接口对齐（第 1–3 批）

- **跨服务鉴权与撤销闭环**：`learning-service`、`ai-service`（`AiJwtFilter`）与 `learning-gateway`（`TraceAndSecurityGlobalFilter` / `TtsJwtAuthGlobalFilter`）统一通过 Redis 校验证书撤销（密码修改/强退/登出）及用户启用状态（`enabled=false`）；`/api/ai/micro-lesson` 与 `/api/ai/compare*` 严格收紧为 `ADMIN` 角色；`TokenRevocationService` 与网关限流均采用有界 LRU/过期清理并消除 X-Forwarded-For 首值伪造漏洞。
- **防泄漏、长事务与链路追踪闭环**：`/api/quiz/wrong-questions/{questionId}/analyze` 与 `to-note` 严格校验 `(userId, questionId)` 必须已属于当前学生错题本或历史作答记录；`WrongQuestionAnalyzeService` 对模型返回的 `relatedTriples` 执行检索结果白名单过滤；`python-knowledge-bridge` 对 NebulaGraph 异常透出 503 而不返回空 200；`MicroLessonService`、`CognitiveDiagnosisService` 将远程 HTTP/LLM IO 移出数据库事务；`UnresolvedQuestionNotificationBroker` 增设 25s SSE 心跳与下线断流；全链路透传 `X-Trace-Id` 与 MDC 日志跟踪。
- **学生个人考前复习讲义聚合接口（`GET /api/reports/portfolio`）**：继承 `LearningReportController` 类级 `@PreAuthorize("hasRole('STUDENT')")`；仅以 `auth.getName()` 为 `userId` 查询个人启用课程数据；`wrongQuestions` 返回已入错题本的题干、归因、概念辨析与至多 3 条真实关联三元组，严禁查询或透出 `answer_json`/`explanation` 与任何后台约束文本。

## V24 图空间 3 九门中文学科切换与多学科溯源接口对齐（2026-12-15）

- **图空间 3 与多空间缓存隔离**：`PythonKnowledgeClient`、`PythonGraphClient` 与 `application.yml` 默认绑定 `spaceId=3`（`multi_subject_kg`）；`RedisKeys.graphEntity(spaceId, normalizedEntity)` 为 `spaceId>=2` 生成独立缓存键 `slp:graph:entity:s{spaceId}:{hash}`（`spaceId<=1` 保持既有键格式向后兼容）。
- **课程图空间校验**：`AdminPayloads.CourseRequest` 允许 `graphSpaceId` 为 `1` 或 `3`（默认 3），`AdminService.copyCourse` 明确拒绝绑入专用只读空间 `2`（返回 400）。
- **多学科课程与题库激活状态**：`V24__multi_subject_space3_switch.sql` 零删除保留并下线 `SE-2026-FALL`（`enabled=FALSE`），激活 9 门图空间 3 中文课程（`SUBJ-01-TESTING`..`SUBJ-09-DSA`，`graph_space_id=3`），配套 18 个章节、36 个知识点与正文、43 道 `MULTI_SUBJECT_SEED` 题目与干扰项诊断；`courseId` 缺省查询统一过滤 `c.enabled = TRUE`。
- **只读 `provenance` 学科字段**：`TripleProvenance`（Python/Java/TypeScript）向后兼容扩展可选字段 `subjectId` 与中文 `subjectName`，在 `spaceId=3` 且 `topK>0` 时按三元组自动附带，`spaceId=1/2` 缺省或为 `null` 时通过 Jackson `@JsonInclude(NON_NULL)` 与 FastAPI `response_model_exclude_none=True` 完全省略。

## V24 + AgentScope Java 2.0.5 平台级多智能体闭环接口契约（M1–M4，2026-12-15）

> 数据库迁移严格维持 **Flyway V24（24 个迁移脚本，0 新增迁移）**；`/api/ai/compare*` 固定 8 案例三档位实验链路与 `AgentScope` 运行时保持 100% 物理隔离；所有后台约束正文、未作答标准答案与密钥均禁止出现在 SSE、会话存储、提案视图及观测台响应中。

### 1. 智能助教多智能体与增量 SSE 事件（M1–M3）

- **请求扩展（`POST /api/ai/ask`、`POST /api/ai/ask/stream`）**：`AnswerRequest` 向后兼容追加可选字段 `sessionId`（最长 64 字符）与 `socraticMode`（`Boolean`，开启苏格拉底渐进引导）；`agentscope.enabled=true`（可热切为 `false` 瞬时回退）时由 `TutorAgentOrchestrator`（`engine="agentscope-v3"`）驱动 `TutorCoordinator` 协调两位只读专员：
  - `LearnerContextAnalyst`（`call_learner_context_analyst`）：只读调用 `get_student_mastery_map`、`get_cognitive_learning_pathway`、`get_wrong_book_summary`、`get_due_spaced_reviews`、`get_today_study_plan`、`get_learning_recommendations`（通过 `LearningContextClient` 透传当前学生 JWT 与 `X-Trace-Id` 调用 `learning-service`）。
  - `GraphEvidenceCoach`（`call_graph_evidence_coach`）：只读调用 `retrieve_course_knowledge_graph`、`get_prerequisite_path`、`get_published_micro_lesson`（确保真实图谱三元组白名单核验；离线返回 `503`，在线 0 三元组维持 V19 自动转交教师闭环）。
- **响应与流式增量协议**：
  - `POST /api/ai/ask/stream` 在既有 `status`、`knowledge`、`delta`、`done`、`error` 基础上，按需增量下发结构化事件：`agent_step`、`tool_call`、`tool_result` 与 `hitl_proposal`；
  - `AnswerResponse`（含流式 `done`）向后兼容追加 `@JsonInclude(NON_NULL)` 可选字段：`engine`、`socraticMode`、`agentTrace`（`List<AgentTraceStep>`）与 `hitlProposals`（`List<HitlProposalView>`）。

### 2. ACL 安全分布式会话与多轮费曼收敛接口（M2）

- **Redis ACL 安全状态存储与上下文压缩**：`AclSafeRedisAgentStateStore` 与 `BoundedInMemoryAgentStateStore` 按 `slp:as:state:{userId}:{agentType}:{sessionId}`（配置项 `agentscope.session.store=redis|memory`、`ttl=24h`、`max-entry-bytes=131072`）严格绑定 `userId` 隔离持久化会话记忆，全量仅调用线上 Redis ACL 白名单命令 **`GET`、`SET`（含 `EX`/`NX`）、`DEL`、`PING`**（绝不使用 `SCAN`/`KEYS`/`RPUSH`/`LRANGE`/`EVAL`），并由 `ContextCompactionMiddleware` 在超轮次/字符阈值时确定性摘要压缩历史轮次；`AgentStateSanitizer` 清洗敏感字段，确保绝不落库任何后台约束正文或原始附件大载荷。
- **多轮费曼接口升级（`@PreAuthorize("hasRole('STUDENT')")`）**：
  - `POST /api/ai/feynman/evaluate`：`FeynmanEvaluateRequest` 向后兼容追加可选 `sessionId`（正则 `^[A-Za-z0-9._-]{1,64}$`）与 `resetSession`；`FeynmanEvaluateResponse` 向后兼容追加可选多轮字段：`sessionId`、`round`、`newlyCoveredPoints`、`cumulativeCoveredPoints`、`remainingMissingCount`、`sessionCompleted`（`missingTriples` 继续严格基于真实检索证据白名单过滤，保留 `4096` 配额与离线 `503` 降级）。
  - `DELETE /api/ai/feynman/sessions/{sessionId}`：清空当前登录学生对应 `sessionId` 的费曼多轮状态记忆，返回 `{ "sessionId": "...", "reset": true }`（严禁跨账号越权清理）。

### 3. 三态权限引擎、HITL 写提案闭环与学习端写接口（M3）

- **三态权限治理（`ThreeStateToolPermissionMiddleware`）**：`ALLOW`（9 个只读查证工具） / `ASK`（4 个写提案工具：`propose_create_learning_note`、`propose_create_flashcard`、`propose_add_study_plan_item`、`propose_schedule_wrong_review`，触发时仅生成待确认提案，绝不自动落库） / `DENY`（未注册工具、越权修改掌握度/直接查答案/管理员写操作/写图库一律拒绝）。
- **学生端 HITL 提案审批接口（`HitlProposalController`，`/api/ai/hitl`，类级 `@PreAuthorize("hasRole('STUDENT')")`）**：
  - `GET /api/ai/hitl/proposals?sessionId=...`：仅返回当前登录学生本人提案（`HitlProposalView`，含 `proposalId`、`actionType`、`actionLabel`、`title`、`summary`、`payload`、`editableFields`、`status`、`remainingSeconds`、`targetPath`、`resultSummary`、`resultResourceId`、`errorMessage`、`rejectionReason`）。
  - `POST /api/ai/hitl/proposals/{proposalId}/approve`：允许在 `editableFields` 白名单内微调字段，通过 Redis `SET NX EX` 原子执行锁抢占状态流转（`PENDING` → 透传当前学生 JWT + `Idempotency-Key` + `X-Trace-Id` 调用 `learning-service` 真实落库 → `APPROVED` / `FAILED`），并将执行结果回写进 `AgentStateStore` 会话记忆；过期返回 `410`，跨学生审批返回 `403`，匿名返回 `401`。
  - `POST /api/ai/hitl/proposals/{proposalId}/reject`：标记提案为 `REJECTED`（支持可选拒绝理由）并将拒绝决定回写 `AgentStateStore` 会话记忆。
- **`learning-service` 对接的最小学生写端点（均为 `@PreAuthorize("hasRole('STUDENT')")`）**：
  - `POST /api/notes`（既有笔记创建）；
  - `POST /api/flashcards/{knowledgePointId}/queue`（加入主动回忆概念闪卡队列）；
  - `POST /api/study-plans/today/items`（向今日学习计划追加专项任务，遵循既有跨表写锁序与缓存失效）；
  - `POST /api/spaced-reviews/{wrongQuestionId}/prioritize`（仅限当前学生本人未消错错题，严禁绕过归属校验查看标准答案）。

### 4. 管理端原生智能体观测台与可选异步脱敏 Studio 桥接（M4）

- **管理端观测概览（`GET /api/ai/admin/agent-observability/overview?limit=30`）**：`AdminAgentObservabilityController` 强制 `@PreAuthorize("hasRole('ADMIN')")` 且 `AiSecurityConfig` 配置 URL 级 `.requestMatchers("/api/ai/admin/**").hasRole("ADMIN")`（匿名 `401`，学生 `403`）；返回 `RuntimeHealth`（`agentscopeEnabled`、`sessionStoreMode`、`studioEnabled`、`studioStatus`、`droppedStudioReports` 等）、`SummaryMetrics`（总调用量、成功/失败/降级、平均/P95 耗时、总估算 Token、苏格拉底占比、费曼收敛次数）、`SubAgentStat`、`ToolStat`、`HitlMetrics` 及去标识化 `RecentTraceItem`（使用 SHA-256 脱敏会话标签 `STU-xxxxxx`，严禁任何对话原文、附件载荷或后台系统约束）。
- **AgentScope Studio 可选异步桥接**：默认 `agentscope.studio.enabled=false`；开启时经 `SanitizedStudioBridge` 仅以显式完整 `resolvedTracingUrl()`（`http(s)://host[:port]/v1/traces`）配 `queueCapacity` 有界队列异步发送脱敏摘要，绝不挂载未脱敏全局消息 Hook，目标不可达时静默转为 `DEGRADED` 并计入 `droppedStudioReports`。

### 5. 会话沙箱工作区、并行扇出与管理端 PPT 智能建课接口（2026-12-15）

- **复杂请求并行子智能体编排（`AgentFanoutExecutor` + `ComplexLearningQueryClassifier`）**：在 `/api/ai/ask` 与 `/api/ai/ask/stream` 中，当请求同时命中个人学情诊断维度与课程图谱/先修知识维度时，通过 `ToolkitConfig.parallel(true)` + `Mono.zip` 并行驱动 `LearnerContextAnalyst` 与 `GraphEvidenceCoach` 查证（`agentscope.fanout.branch-timeout=15s`、`max-parallel-threads=4`），将并行阶段标识与墙钟耗时实时下发至 SSE `agent_step` 与管理端观测台；图谱离线仍诚实返回 `503`，在线 0 三元组仍保留 `triples: []` 保障 V19 转交教师。
- **学生会话隔离沙箱工作区（`WorkspaceController`，`/api/ai/workspace`，类级 `@PreAuthorize("hasRole('STUDENT')")`）**：
  - `WorkspaceFileTools` 注册 `workspace_write_file`、`workspace_patch_file`、`workspace_read_file`、`workspace_list_files` 至 `TutorCoordinator`：全部文件路径经 `normalize().startsWith(sessionRoot)` 校验且拒绝符号链接，锁定隔离目录 `{baseDir}/{userId}/{sessionId}/`；扩展名白名单限 `.md` / `.mmd` / `.csv` / `.txt`，默认限额单文件 `<= 256 KB`（`262144 B`）、单会话 `<= 10` 文件 / `<= 1 MB`（`1048576 B`）、全局总容量 `<= 128 MB`（`134217728 B`）、`TTL = 24h`；支持唯一精确片段匹配替换与 Unified Diff 版本对比，Redis 键（`slp:as:ws:owner:{sessionId}`、`slp:as:ws:meta:{userId}:{sessionId}`）严守线上 6 命令 ACL 并支持内存降级；严格拦截后台系统提示词或测验标准答案写入；`/api/ai/ask/stream` 增量推送 `workspace_file_updated` SSE 事件。
  - `GET /api/ai/workspace/{sessionId}/files`：列出当前学生本人指定会话的工作区文件列表、元数据及修订差异摘要（跨学生 `403`，管理员 `403`，匿名 `401`）。
  - `GET /api/ai/workspace/{sessionId}/files/{filename}/download`：下载当前学生工作区文件，固定返回 `Content-Type: text/plain; charset=utf-8`、`Content-Disposition: attachment` 与 `X-Content-Type-Options: nosniff`。
  - `POST /api/ai/workspace/{sessionId}/files/{filename}/save-note`：接收必填 `courseId`、`knowledgePointId`（可选 `title`、`tags`），正文安全限长至 `10000` 字符并透传学生 JWT + `X-Trace-Id` 调用 `learning-service` `POST /api/notes` 真实落库。
- **Python Bridge 内部受控接口（`app.py`，强制校验 `X-Internal-Token`，严禁经 `learning-gateway` 对外网暴露）**：
  - `POST /internal/files/parse-pptx-slides`：执行 `.pptx` 魔数/Zip Bomb 校验、单文件 `<= 15MB` 流式分块限长读取与最大 `120` 页上限保护，输出结构化 `ParsePptxSlidesResponse`（含逐页 `slideNo`/`title`/`bodyText`/`notesText`/`charCount`）。
  - `POST /internal/knowledge/triples/upsert`：强制校验 `spaceId in WRITABLE_GRAPH_SPACES`（硬编码 `{3}`，`spaceId=1/2` 一律返回 `403`）；对合法三元组在写入 NebulaGraph Space 3 前按 `(h_vid, t_vid)` 查询最大 `@rank` 自增防覆盖既有边，同时过滤空实体与自环，返回 `insertedVertices`、`insertedEdges`、`skippedDuplicates`、`failedItems` 与 `affectedEntities`。
- **管理端 PPT 智能建课与可视化审校闭环（均双重限制 `ADMIN` 角色，匿名 `401`、学生 `403`）**：
  - `POST /api/ai/admin/ppt-pipeline/jobs`（`ai-service`，`multipart/form-data`）：校验 `.pptx`（`<= 15MB`）与 `targetSpaceId`（限定 `3`），支持 `CREATE_NEW` 与 `ATTACH_EXISTING`，经 `AgentSequentialPipeline` 顺序执行 PPT 解析 → `iter2` 分块（`chunk=6, overlap=1`）三元组抽取与归并 → 课程章节/知识点/精读小节与 `DRAFT` 自测题库规划；任务状态 `slp:as:ppt:job:{jobId}` 遵循线上 Redis 6 命令 ACL。
  - `GET /api/ai/admin/ppt-pipeline/jobs` / `GET /api/ai/admin/ppt-pipeline/jobs/{jobId}` / `GET /api/ai/admin/ppt-pipeline/jobs/{jobId}/stream`（SSE `X-Accel-Buffering: no` 实时分阶段进度）/ `DELETE /api/ai/admin/ppt-pipeline/jobs/{jobId}`。
  - `POST /api/ai/admin/ppt-pipeline/jobs/{jobId}/commit`（`ai-service`）：接收管理员在 HITL 审校台修订后的课程结构、选定三元组与草案题目，透传管理员 JWT + `X-Request-Id` + `X-Idempotency-Key` 调用 `learning-service` `POST /api/admin/ppt-pipeline/import-course`：先在 `@Transactional` 短事务内校验 `QuestionPayloadValidator` 并落库 V24 `course` / `teaching_dashboard_config` / `course_chapter` / `knowledge_point` / `course_study_section` / `question_bank_version(DRAFT)` / `quiz_question(enabled=false)`，在 `afterCommit` 失效目录缓存；随后于事务外调用受控图谱写入 Space 3，图谱不可用时诚实返回 `graphSyncStatus=DEGRADED_EXPORT_PENDING` 与 `pendingExportTriples`。
  - `GET /api/ai/admin/ppt-pipeline/jobs/{jobId}/pending-triples/export?format=json|csv`：下载 `DEGRADED_EXPORT_PENDING` 场景下的待补录三元组 JSON 或 UTF-8 BOM CSV 导出包。

### 6. 混合意图路由、Plan-and-Execute 与本机目录上下文隔离契约（2026-12-17）

- **混合意图路由与动态工具裁剪（`POST /api/ai/ask`、`POST /api/ai/ask/stream`）**：
  - `AnswerRequest`（向后兼容保留全部既有构造与字段）增量支持可选字段 `intentHint`（仅接收 `/qa`/`/doc`/`/diff`/`/diag`/`/plan`/`/action`/`/socratic`/`/feynman` 或别名，严禁接收实验模式词）与 `localFiles: List<LocalFileContextInput>`（前端最多附带 3 份且与 `attachments` 合计 `<= 5`，单份正文限长 `<= 15000` 字符、白名单扩展名 `.md`/`.mmd`/`.csv`/`.txt`、`sha256` 校验与安全文件名）。
  - `HybridTutorIntentRouter` 执行 3 层路由（`EXPLICIT` `'/'` 指令 → `RULE` 确定性规则及 `l1ConfidenceThreshold` → `LLM` 超时 `4s`/`512 tokens` 轻量分类 → `FALLBACK` 保底），产出 6 类教学意图（`CONCEPT_QA`、`DOC_AUTHORING`、`LOCAL_FILE_INSPECT`、`DIAGNOSIS_AND_PLAN`、`STUDY_ACTION_HITL`、`SOCRATIC_OR_FEYNMAN`），按请求动态构建精简 `Toolkit`（裁剪其余无关工具并通过运行期 `DENY` 屏障二次校验，对 `localFiles` 非空请求保障 `WORKSPACE_FILE` 工具就绪）。
- **Plan-and-Execute 多步规划器与 SSE 增量事件**：
  - 对 `DIAGNOSIS_AND_PLAN`、显式 `/plan` 及复合意图请求激活 `TutorPlanAndExecuteService`（可配置 `AGENTSCOPE_PLANNER_MAX_STEPS=4`、`AGENTSCOPE_PLANNER_TIMEOUT=5s`、`AGENTSCOPE_PLANNER_MAX_TOKENS=1024`，模型超时自动回退确定性分步模板），通过 `/api/ai/ask/stream` 增量推送 `intent_routed`、`plan_created` 与 `plan_step_updated` SSE 事件，并在 `done` 与 `AnswerResponse`（`@JsonInclude(NON_NULL)`）附带 `intentRoute`（含 `prunedToolCount`/`totalToolCount`）与终态收敛后的 `executionPlan`（隐藏内部 `objective`）。
- **本机文件上下文防注入与零落盘红线**：
  - Java 后端**绝不访问学生本机目录**；所有本地磁盘扫描、读取及 HITL Unified Diff 确认写入均在前端 Chromium `File System Access API` 内存句柄中完成（`session:changed` 即时清零，不支持浏览器静默降级）。
  - 发往后端的 `localFiles[]` 独立于 `attachments[]`（保留 V19 在线 0-三元组转交与 `503` 降级语义不变），注入提示时沿用 `AttachmentPromptSupport` 随机 `nonce` 不可信数据定界符包装，同时 `AgentStateSanitizer` 显式剥离完整本机文件正文、禁止写入 Redis。
- **管理端观测台扩展（`GET /api/ai/admin/agent-observability/overview`）**：
  - 在严守 `@PreAuthorize("hasRole('ADMIN')")`、`STU-xxxxxx` 脱敏与零后台提示词正文前提下，向后兼容追加 `summary.routedRuns`、`summary.prunedToolCallsTotal`、`summary.planRuns`、`intents: List<IntentStat>` 及最近追踪行 `routedIntent`/`routeSource`/`prunedToolCount`/`planStatus`（兼容反序列化既有 Redis `slp:as:obs:overview` 快照）。

### 7. 显式 Agent Loop 运行时治理、中途改指令、断点续跑与四域舱壁契约（2026-12-18）

- **显式状态机、工具三重守卫与冷外存卸载**：
  - `AgentLoopStateMachine` 建模 12 个显式状态与 3 类停止条件（`NORMAL_CONVERGED` / `SAFETY_OR_BUDGET_LIMIT` / `EXTERNAL_OR_HUMAN_INTERRUPT` / `SYSTEM_ERROR`），`ToolGuardAndRetryMiddleware` 执行工具参数预校验、`TRANSIENT` 瞬时重试 / `VALIDATION` 纠偏 / `FATAL` 断路分类错误处理及补写 `ToolResultMessage(ERROR)` 保证 `tool_call_id` 严格配对。
  - `ToolOutputBoundMiddleware` 与 `OffloadedContextStore` 在工具单次输出超过 `2,400` 字符（`AGENTSCOPE_RUNTIME_OFFLOAD_THRESHOLD_CHARS`）时将完整原始文本卸载至受 `userId` 隔离的冷外存并注入预览句柄，供只读内置工具 `read_offloaded_context`（独立于 10 项业务工具动态裁剪基数之外）分段按需回读（跨学生回读一律拒绝）。
- **中途干预、步级快照与断点续跑接口（`AgentRunController`，类级 `@PreAuthorize("hasRole('STUDENT')")`）**：
  - `POST /api/ai/runs/{runId}/steer`：接收 `{ action: "APPEND" | "REDIRECT" | "ABORT", instruction? }`，校验 `run.studentId == currentUserId`（跨学生与 `ADMIN` 返回 `403`，匿名 `401`），写入单键 `slp:as:steer:{runId}` 并在下一步前消费（触发 `run_steered` 或 `PAUSED_FOR_STEER` + `USER_STEER_ABORT` 收敛保存快照）。
  - `GET /api/ai/runs/{runId}/checkpoints`：返回 `{ runId, resumable, finalLoopState, stopReason, checkpointCount, checkpoints[] }`；入库前经 `AgentStateSanitizer` 脱敏，仅暴露步骤、状态、摘要、Token 估算与耗时，严禁包含任何后台约束原文或未作答标准答案。
  - `POST /api/ai/runs/{runId}/resume`：接收可选 `{ fromStepIndex?, extraInstruction? }`，通过原子租约锁（`slp:as:lease:{runId}`，并发冲突返回 `409 Conflict`）恢复快照并流式推送 `status(resumingRunId)` → `loop_state` → `delta` → `done`/`error`。
- **流式增量扩展与四域虚拟线程舱壁（`429 Retry-After`）**：
  - `AnswerResponse`（`@JsonInclude(NON_NULL)`）与 `done` 载荷向后兼容追加 `runId`、`finalLoopState`、`stopReason`、`checkpointCount`、`resumable`；`/api/ai/ask/stream` 增发 `loop_state`、`run_steered`、`checkpoint_saved` SSE 事件。
  - JDK 21 虚拟线程四域舱壁（`TUTOR_QA` `16`、`FANOUT_SUBAGENT` `24`、`PPT_PIPELINE` `2`、`COMPARE_EXPERIMENT` `2`，其中 `/api/ai/compare*` 仅挂独立隔离槽位）与单用户定长槽位配额（`slp:as:quota:user:{userId}:slot:{0..N-1}`，仅使用 `SET NX EX`/`GET`/`DEL`）在过载拒绝时返回 **`429 Too Many Requests`** 与 `Retry-After` 秒级响应头。
  - `GET /api/ai/admin/agent-observability/overview` 向后兼容扩展 `runtimeResilience`（`bulkheads` 四域实时统计、`stopReasons` 分布、`toolGovernance`、`contextOffload`、`checkpointAndSteer`）与 `recentTraces[].runId` / `stopReason`。

### 8. 四篇顶刊文献方法全量融合接口与扩展契约（2026-12-19）

- **检索重排、双源融合与独立文献四臂消融（`ai-service` & `learning-service`）**：
  - `KnowledgeRetrievalEnhancer`、`TripleContentOrderingPlanner`（于 `reqCtx.recordKnowledge` 之前完成去重、免训练主题分组与五槽位拓扑排序，确保 `[1]..[N]` 引文编号稳定零漂移）与 `KnowledgePromptLinearizer`（Top-6、单条 `<= 110` 字、总长 `<= 660` 字教材原文双源融合）无侵入增强日常问答与微课/费曼/错题链路。
  - `POST /api/ai/compare/literature`（`ai-service`，独立物理隔离于日常助教与原 3/7 臂 `compare`）：固定并发执行 `DIRECT`、`ABLATION_FLAT_TRIPLES`、`ABLATION_KGCDP_GROUPED`、`HYBRID_KG_PASSAGE` 四臂。
  - `GET /api/admin/experiments/fixed-suite?experimentType=KG_LITERATURE`（`learning-service`，`@PreAuthorize("hasRole('ADMIN')")`）：缺省仍返回 `2026.1`（8 案例）；传入 `KG_LITERATURE` 返回 `suiteVersion: "2026.2"` 及多事实案例（含可选 `factCountTier`）。
  - `POST /api/experiments/run` 与 `POST /api/admin/experiment-tasks`：支持 `experimentType = "KG_LITERATURE"`，严格拒绝 `KG_LITERATURE + includeAblations=true` 并返回 `400`；`ExperimentMetrics` 与 CSV 导出向后兼容追加 `km`、`eKm`、`rKm`、`entityOrderScore`（保留 5 参构造重载，不含后台约束正文或评分标准）。
- **自适应元认知脚手架与管理端观测扩展（`ai-service`）**：
  - `AdaptiveMetacognitiveScaffoldPolicy` + `AclSafeRedisScaffoldStateStore`（键前缀 `slp:as:scaf:*`，严格限定单键 Redis ACL `GET`/`SET EX`/`DEL`/`PING` 并提供有界内存降级）：在 `Planning → Monitoring → Adjusting → Fading` 间自适应流转并启用防盲从确认保护，显式豁免文档生成/修订、本机文件审阅、`/action`、`/plan` 与多步规划轮次。
  - `/api/ai/ask/stream` 增量推送 `scaffold_state` SSE 事件（含 `stage`、`stageLabel`、`automationBiasGuarded`、`fadedThisTurn`、`stallCount`、`completedCycles`、`summary`），`AnswerResponse`（`@JsonInclude(NON_NULL)`）向后兼容追加 `metacognitiveScaffold`。
  - `GET /api/ai/admin/agent-observability/overview` 向后兼容追加 `scaffolding`（`planningTurns`、`monitoringTurns`、`adjustingTurns`、`fadedTurns`、`automationBiasInterceptions`、`completedPmaLoops`），保留历史 8/9/10 参构造重载兼容旧版 Redis `slp:as:obs:overview` 快照。
- **Guided Autonomy 推荐闭环与章节裁剪指标（`learning-service`）**：
  - `GET /api/recommendations`：保留原 6/10 参重载兼容，向后兼容追加 `autonomyLevel`（`RED`/`YELLOW`/`GREEN`）、`autonomyLabel`、`primaryActionType`、`primaryActionLabel`、`primaryRoute`、`sectionId`、`srlQuadrant` 等确定性防盲刷路由字段（与既有 `POST /api/study-plans/today/items` 闭环衔接）；`StudyPlanService` 对先修就绪任务优先排序并保留 `CUSTOM_REASON_PREFIX`。
  - `GET /api/diagnosis/learning-pathway`：保留原 3 参 `PlannedPathway` 与 10 参 `LearningPathwayResponse` 重载，向后兼容追加逆向 BFS 裁剪统计 `prunedMasteredCount`、`estimatedSavedMinutes` 与按 `sortOrder` 排序的 `chapterSummaries[]`（`chapterId`、`chapterName`、`sortOrder`、`masteredCount`、`totalCount`、`averageMasteryPercent`）。
- **零迁移三维主观认知负荷采集与匿名数值导出（`learning-service`）**：
  - `POST /api/evaluations/sessions/{id}/complete`：保留 3 参 `CompleteRequest` 重载，增量支持可选整数 `iclScore`、`eclScore`、`gclScore`（1–7）；由 `CognitiveLoadCodec` 编码为 `[CL3D:ICL=x,ECL=y,GCL=z]` 写入既有 `feedback` 字段（剥离伪造前缀、严格维持 Flyway V24 零新增迁移）。
  - `EvaluationMapper` 使用聚合表达式 `MAX(s.feedback) AS rawFeedback` 兼容 MySQL 8 `ONLY_FULL_GROUP_BY` 与 H2；`GET /api/admin/evaluations/summary`（保留 24 参 `SummaryView`）追加 `meanIcl`、`meanEcl`、`meanGcl`；`GET /api/admin/evaluations/export` 匿名 CSV 仅导出数值列 `iclScore,eclScore,gclScore`，严禁导出自由文本 `feedback`。

### 9. 文献创新闭环扩展契约（`KG-FVA` + `LAS-SRL` + `IE-STAT`，2026-12-24）

- **声明级知识图谱忠实度核验与无参考评测（`KG-FVA`）**：
  - `learning-common` 新增零外部依赖纯 JDK 21 `KnowledgeFaithfulnessAuditor` 与 `FaithfulnessModels`（`SUPPORTED` / `PARTIAL` / `UNSUPPORTED` / `CONTRADICTED` 声明判定与 `DIRECTION_INVERSION`、`NEGATION_CONFLICT`、`QUALIFIER_OMITTED`、`UNSUPPORTED_NUMBER`、`CITATION_MISMATCH` 五类标签）；
  - `/api/ai/ask/stream` 在 `done` 之前推送 `faithfulness_audited` SSE 事件（仅对有证据且非终态暂停轮次触发；V19 零三元组与豁免轮次自动省略），`AnswerResponse`（`@JsonInclude(NON_NULL)`）向后兼容追加 `faithfulnessAudit`；
  - `ExperimentMetrics.Scores` 与 `ExperimentExport` 追加 6 个无参考指标字段：`symbolicEntailment`、`contradictionRate`、`netFidelity`、`tripleCoverage`、`qualifierPreservation`、`faithfulnessRiskLevel`（`DIRECT` 等零三元组条件诚实返回 `null` / 空字符串，绝不伪造 `0%`）；
  - `GET /api/ai/admin/agent-observability/overview` 向后兼容追加 `faithfulness`（`auditedRuns`、`verifiedRuns`、`cautionRuns`、`contradictionAlertRuns`、各项均值及四类矛盾计数），保留旧 Redis 快照反序列化兼容。
- **学情感知双通道自适应元认知支架（`LAS-SRL`）**：
  - `GET /api/diagnosis/learner-scaffold-signal`（`learning-service`，`@PreAuthorize("hasRole('STUDENT')")`，仅绑定当前 JWT `userId`）：复用 V24 既有表输出学情画像、红/黄/绿自主权、概念掌握度、先修阻塞、高频错因标签 Top-2 与近期主观高负荷预警（零题目标准答案/解析）；缓存键 `slp:diag:scaffold:{userId}` 严格仅用单键 `GET`/`SET EX`/`DEL`，并在测验提交、诊断更新及认知负荷提交后主动失效；
  - `ai-service` 通过 `400ms` 短超时非阻塞读取（超时/失败静默回退规则策略，写/改/Plan/HITL 意图继续 100% 豁免）；`MetacognitiveScaffoldView` 与 `scaffold_state` SSE 追加可选 `adaptationMode`（`LOAD_REDUCED_CHUNKED` / `MISCONCEPTION_TARGETED` / `EXPERTISE_FAST_FADE`）与 `learnerSignalBasis`；
  - `AgentObservabilityOverview.scaffolding` 向后兼容追加 `stageTransitions`（`P→M→A→F` 有向转移计数）、`loadReducedTurns`、`misconceptionTargetedTurns`、`expertiseFastFadeTurns` 与 `stallRecoveryRate`。
- **Paas 相对教学效率与双条件非参数统计检验（`IE-STAT`）**：
  - `GET /api/admin/evaluations/summary` 向后兼容追加 8 个字段：`meanInstructionalEfficiency`、`medianInstructionalEfficiency`、`meanZPerformance`、`meanZEffort`、`meanGermaneLoadRatio`、`orderABCount`、`orderBACount`、`orderBalanceStatus`（`BALANCED` / `IMBALANCED` / `UNASSIGNED`）；
  - **新增 `GET /api/admin/evaluations/compare?conditionA=...&conditionB=...`**（`EvaluationAdminController`，严格 `@PreAuthorize("hasRole('ADMIN')")`）：基于纯 JDK 21 `EvaluationInferenceEngine` 输出 7 个观测维度的 `ComparisonReport`（Mann-Whitney `U`/`Z`/`p` 含并列秩与连续性修正、Cliff's `δ` 与等级、Hedges' `g`、同参与者配对 Wilcoxon `W`/`p`、双条件顺序平衡审计与中性非因果声明；小样本 `n < 3` 诚实标注 `INSUFFICIENT_SAMPLE`，严禁输出 `NaN`/`Infinity` 或 `userId`）；
  - `GET /api/admin/evaluations/export` 匿名 CSV 末尾追加 4 个数值列：`zPerformance,zEffort,instructionalEfficiency,germaneLoadRatio`（零 `userId`、零自由文本）。

### 10. 证据自适应追问—解释对话策略与三臂对照接口契约（`EAPD`，2026-12-24）

- **纯 JDK 21 理解证据评估与 5 动作教学对话状态机（`learning-common` & `ai-service`）**：
  - `learning-common` 新增零外部依赖 `UnderstandingEvidenceAssessor` 与 `PedagogicalModels`（`PedagogicalMove`：`DIRECT_EXPLAIN` / `FOUNDATION_EXPLAIN_THEN_CHECK` / `TARGETED_LINK_PROBE` / `CONTRASTIVE_CHOICE_HINT` / `BUDGET_BAILOUT_EXPLAIN`；`TargetMissingLink`：`tripleIndex` / `tripleKey` / `subject` / `predicate` / `object` / `nonSpoilerHint` / `selectionReason`），按主宾共现、关系语义命中、限定词提及与局部否定极性实时计算理解证据分 $U_t \in [0,1]$ 与交互负荷分 $L_t \in [0,1]$，并遴选单条最关键缺口三元组。
  - `POST /api/ai/ask` 与 `POST /api/ai/ask/stream`：`AnswerRequest` 向后兼容新增可选字段 `pedagogicalOverride`（仅接收 `"AUTO"`、`"DIRECT_EXPLAIN"` 一键跳过追问或 `"TARGETED_PROBE"` 主动考考关键联系，外部传入非法或实验内部值自动置 `null`；保留全部历史构造重载）；`MetacognitiveScaffoldView` 与 `scaffold_state` SSE 事件向后兼容追加 `pedagogicalMove`、`pedagogicalMoveLabel`、`understandingScore`、`interactionLoadScore`、`probeTurnCount`、`maxProbeTurns`（默认 `2`）、`targetLinkHint`、`quickReplyChips`、`canBailoutToExplain`、`selfBridgedThisTurn`（绝不向前端透出后台约束正文或隐藏宾语答案）。
  - **2 轮硬上限退路与防套答兼容**：同一知识点连续追问达到 `maxProbeTurns=2`（`AGENTSCOPE_SCAFFOLDING_MAX_PROBE_TURNS`）或收到 `pedagogicalOverride="DIRECT_EXPLAIN"` 时，若未触发客观题 `A./B./C./D.` 防套答守卫（`!automationBiasGuarded`），自动切换至 `BUDGET_BAILOUT_EXPLAIN` 直接给清缺失联系并收敛至 `FADED`；多概念选择题跨选项追问维持 `automationBiasGuarded` 保护，真正切换全新知识点时自动清零 `probeTurnCount`。
  - **费曼自检 / 课后微反思缺失三元组单键 Redis 回灌**：`POST /api/ai/feynman/evaluate` 将未覆盖三元组键（最多 4 条）写入单键 `slp:as:ams:feynman-gap:{userId}`（仅调用 Redis ACL 白名单命令 `GET`/`SET EX`/`DEL` 并支持有界 LRU 内存降级，`FEYNMAN_GAP_TTL = 2h`），供后续 `EAPD` 优先瞄准当前话题匹配的断链，并在后续费曼评估全部补齐（`missingTriples` 为空）时主动 `DEL`。
- **物理隔离的三臂教学对话策略对照实验（`ai-service` & `learning-service`）**：
  - **新增 `POST /api/ai/compare/pedagogical-strategy`**（`ai-service`，严格限制 `ROLE_ADMIN` 或内部实验鉴权调用，挂载于 `BulkheadDomain.COMPARE_EXPERIMENT` 独立隔离槽位，不读写任何 `slp:as:ams:*` 会话状态）：接收 `CompareMatrixRequest`（`{ question }`），对同一批排序后三元组并发执行三臂对照：`STRATEGY_ALWAYS_DIRECT`（全程直接解释）、`STRATEGY_FIXED_PROBING`（固定连续追问）、`STRATEGY_EVIDENCE_ADAPTIVE`（理解证据自适应）。
  - **`GET /api/admin/experiments/fixed-suite?experimentType=PEDAGOGICAL_STRATEGY`**（`learning-service`，`ROLE_ADMIN`）：返回 `suiteVersion: "2026.3"` 6 案例多状态套件（覆盖 `PARTIAL_MISSING_LINK`、`REPEATED_STALL_HIGH_LOAD`、`VERIFIED_MASTERY` 三类典型学习情境各 2 例，附带 `learnerScenarioState` 与 `expectedPedagogicalMove`）。
  - **`POST /api/experiments/run` 与 `POST /api/admin/experiment-tasks`**：支持 `experimentType = "PEDAGOGICAL_STRATEGY"`（强制拒绝 `includeAblations = true` 返回 `400`）；通过零 DDL 编解码器 `ExperimentTaskTypeCodec` 在保持 Flyway `V24`（24 脚本）及 `V14` `ck_experiment_task_type` 检查约束原封不动的前提下持久化任务类型；`POST /api/admin/experiment-tasks/{id}/groups` 强制校验 `PEDAGOGICAL_STRATEGY` 任务的 `conditionKey` 必须属于三臂合法标识（否则 `400`），学生受试模式下按 `experiment_group.condition_key` 执行 **Fail-Closed 单臂盲法过滤**（未绑定有效策略臂时返回 `409 Conflict`，严禁回退暴露全部三臂结果）；`ExperimentMetrics.Scores` 与 CSV/JSON 导出向后兼容追加 4 个字段：`detectedPedagogicalMove`、`strategyFitScore`、`linkGuidancePrecision`、`estimatedInteractionTurns`。
- **管理端观测台追问—解释收敛统计（`GET /api/ai/admin/agent-observability/overview`）**：
  - `ScaffoldingMetrics` 向后兼容追加 `pedagogicalMoves`（`Map<String, Long>` 五动作计数）、`selfBridgedLoops`、`budgetBailoutLoops`、`userDirectSkipLoops`、`selfBridgedRate`、`avgTurnsToConvergence`（保留全部历史构造重载兼容旧版 Redis 快照）。


## 2026-12-27 补充接口与运维契约说明（零新增后端接口 / V24）

- 历史批（`53d8758..542eb10`）及本轮安全/并发加固分支（`feat/swarm-p0-p1-hardening`，严格维持 **0 新增后端业务接口与 0 新增 Flyway 迁移 / V24**）全部复用既有 REST/SSE 契约。
- **鉴权与防泄露加固（`P0-01`、`P1-03`、`P1-06`、`P1-07`）**：
  - `POST /api/quiz-diagnosis`（`QuizDiagnosisController` / `QuizDiagnosisService`）：强制提取 `Authentication` 的学生 `userId` 并校验存在真实 `quiz_attempt` 记录，未作答直接返回 **`403 Forbidden`**（阻断标准答案与错因预言机），同时将传入选项与本人实际错选集合求交集；
  - 网关 `TtsJwtAuthGlobalFilter` 将 `/api/auth/logout` 纳入公开透传路径并归入 `GatewayRateLimitGlobalFilter.RouteGroup.AUTH` 限流组，确保 Access Token 过期后仍可撤销 `refreshToken`；`TraceAndSecurityGlobalFilter` 同步剥离外部注入的 `X-Internal-Token`；
  - 全部 CSV 导出端点（含 `EvaluationService.csvSafe`、`PptPipelineOrchestrator.csvCell` 与前端工具）统一收口至 `CsvSanitizer`（跳过 ASCII/不间断 `\u00A0`/全角 `\u3000` 前导空白并拦截 `\n` 公式前缀）；
  - `deploy/compose.intranet.yml` 将 `NEBULA_PASSWORD` 改为必填 `:?`；`deploy/compose.server.yml` 与 `.env.server.example` 将 `AI_SERVICE_READ_TIMEOUT` 默认由 `60s` 提升至 `75s`；两套编排均移除 `learning-service` 多余的 `ai_workspace_data` 卷挂载（仅保留在 `ai-service`）。
- **契约脱敏变更**：Python Bridge `GET /health`（内部 `8999`）移除宿主机绝对路径 `project_root`、`scoring_model_path` 与内部 `nebula` 连接串，改为：
  ```json
  { "status": "UP", "nebulaConfigured": true, "scoringModelConfigured": true }
  ```
  所有健康探测方仅依赖 HTTP `200` 与 `status == "UP"`；NebulaGraph 不可达时 `/api/knowledge/retrieve` 保持返回 HTTP `503`。

## 2026-12-27 CRAG 门控与流式 `faithfulness_patch` 增量契约（`feat/swarm-p2-crag-and-paas-visual`，0 新增后端接口 / V24）

- **CRAG 检索证据门控（纯 JDK 21，物理隔离 `/api/ai/compare*`）**：`learning-common` `CragEvidenceGate` 计算 `S_ev = 0.40*top1 + 0.35*entityCoverage + 0.25*meanTop3`（默认阈值 `CORRECT >= 0.62` / `AMBIGUOUS >= 0.35` / `INCORRECT < 0.35`）；`ai-service` `CragRetrievalGateSupport` 在 `TutorAgentOrchestrator.executeSync` / `startStream` 与 `GraphEvidenceTools` 检索后执行裁剪重排或最多 1 次查询改写重检，保留 `KnowledgeServiceUnavailableException`（HTTP `503`）与 V19 在线 0 三元组转交教师语义不变。
- **流式 SSE 增量事件 `faithfulness_patch` 与响应字段**：当 `KG-FVA` 在流式生成结束后检出 `CONTRADICTED` 或低支撑声明且剩余预算充足时，`ai-service` 通过 `AgentJsonHelper.invokeSingleTurnText`（`DeepSeekFormatter` + `.nativeStructuredOutputWithTools(false)`）触发最多 1 次有界核校建议，经 `EvidenceAndAntiCheatMiddleware` 清洗后推送 SSE `faithfulness_patch` 并在 `AnswerResponse`（`@JsonInclude(NON_NULL)`）向后兼容返回可选 `faithfulnessPatch`（`FaithfulnessPatchView`；失败或超时诚实回退 `RULE_FALLBACK`）。
- **观测台向后兼容扩展（`GET /api/ai/admin/agent-observability/overview`）**：`AgentFaithfulnessMetrics` 向后兼容新增 6 项 CRAG/patch 计数（`cragDirectCount`/`cragPrunedCount`/`cragRewrittenCount`/`cragFallbackEmptyCount`/`streamPatchTriggeredCount`/`streamPatchEmittedCount`），`RecentTraceItem` 新增可选 `scaffoldTransition`（供客户端热力矩阵交叉筛选），旧版 Redis `slp:as:obs:overview` 快照反序列化默认 `0L`。
- **新增 6 项环境变量（对齐 `application.yml` 与双环境 `compose.*.yml`）**：`AGENTSCOPE_CRAG_ENABLED`（`true`）、`AGENTSCOPE_CRAG_CORRECT_THRESHOLD`（`0.62`）、`AGENTSCOPE_CRAG_AMBIGUOUS_THRESHOLD`（`0.35`）、`AGENTSCOPE_FAITHFULNESS_STREAM_PATCH_ENABLED`（`true`）、`AGENTSCOPE_FAITHFULNESS_STREAM_PATCH_MIN_REMAINING_MS`（`4000`）、`AGENTSCOPE_FAITHFULNESS_STREAM_PATCH_TIMEOUT_MS`（`6000`）。

## 2026-12-27 六篇顶会顶刊文献驱动四大创新接口契约（`feat/six-papers-four-innovations`，0 新增 Flyway 迁移 / V24）

- **F1 学习判断（JOL）把握度自评与 10 秒脱辅微测校准（`POST /api/ai/tutor/jol-calibration`，严格 `ROLE_STUDENT`）**：
  - 请求体 `JolCalibrationRequest`：`{ sessionId?, knowledgePoint, confidencePercent (0..100), correct (boolean), testedTriple?: { subject, predicate, object } }`；
  - 响应体 `JolCalibrationResponse`：`{ quadrant, quadrantLabel, confidence, signedBias, absoluteError, brierScore, feedbackMessage, gapQueuedForFollowUp }`（四象限：`CALIBRATED_MASTERY`、`UNDERCONFIDENT_MASTERY`、`ILLUSION_OF_COMPETENCE`、`CALIBRATED_GAP`）；
  - 联动：当 `correct == false` 且 `testedTriple` 非空时，将漏记三元组键写入单键 Redis `slp:as:ams:feynman-gap:{userId}`（`SET EX 2h`），并更新 `GET /api/ai/admin/agent-observability/overview` 的可选 `calibration` 聚合统计（`totalChecks`、`correctCount`、`illusionOfCompetenceCount`、`underconfidentCount`、`meanAbsoluteCalibrationError`、`meanBrierScore`、`overconfidenceRate`，兼容旧版 Redis 快照）。
- **F2 逆向费曼“给迷糊学伴挑错”可教智能体（`POST /api/ai/feynman/tutee/challenge` & `POST /api/ai/feynman/tutee/verify`，严格 `ROLE_STUDENT`）**：
  - `POST /api/ai/feynman/tutee/challenge`：输入 `{ knowledgePoint, sessionId?, nextRound? }`；基于真实 `Space 3` 图谱三元组由 `KgMisconceptionInjector` 受控构造单点破绽（方向颠倒、邻接张冠李戴、适用前提/极性误判，严格排除与真实子图重合的候选），按 `(userId, "feynman_tutee:" + sessionId)` 单键存入 `AgentStateStore`；返回 `{ available, sessionId, round, knowledgePoint, tuteeNote, tuteeQuestion, hintPrompt }`（**严禁在响应中包含 `groundTruthTriple`、`corruptedTriple` 或 `flawType`**；图谱离线透出 `503 KNOWLEDGE_UNAVAILABLE`，0 三元组返回 `available=false`）；
  - `POST /api/ai/feynman/tutee/verify`：输入 `{ sessionId, knowledgePoint, studentCritique }`（跨学生或过期会话返回 `404`）；输出 `{ sessionId, round, knowledgePoint, errorDetected, conceptRepaired, coveredCount, missingCount, misconceptionCount, comprehensionScore, flawTypeLabel, groundTruthTriple, tuteeReply, diagnosticFeedback, canTryAnotherFlaw }`，其中 `(coveredCount, missingCount, misconceptionCount)` 与 V20 `POST /api/diagnosis/feynman-records` 服务端算分公式 100% 同构（`learning-service` 零代码修改）。
- **F3 Python Bridge 混合多跳检索与向量缓存（内部检索升级，零外部破坏）**：
  - `POST /api/knowledge/retrieve` 在 `BRIDGE_HYBRID_PPR_ENABLED=true` 且 `spaceId >= 2` 且 `topK > 0` 时启用 Hub 抑制型 `PPR + BM25 + RRF` 多跳候选补全与融合重排，同时 `SemanticScorer` 启用线程安全 `OrderedDict` L2 归一化向量 LRU 缓存（`BRIDGE_SCORING_CACHE_SIZE=2048`，`upsert_triples` 按 `spaceId` 自动失效）；`spaceId == 1` 与 `topK == 0` 100% 走原始检索路径。
- **F4 PPT 建课 `Space 3` 内部只读拓扑快照与跨图谱环路/消歧审计**：
  - **Python Bridge 新增内部端点 `GET /internal/knowledge/graph-snapshot?spaceId=3`**：强制校验 `X-Internal-Token`（缺失 `401`、错误 `403`），非可写空间（`spaceId=1` 或 `2`）一律返回 `403 Forbidden`，严禁经 `learning-gateway` 暴露；返回 `{ spaceId, entityCount, tripleCount, entities, triples }`；
  - `PptPipelineModels.ExtractedTripleDraft` 向后兼容新增可选字段 `conflictDetail`、`canonicalSubjectSuggestion`、`canonicalObjectSuggestion`（保留原 12 参与 15 参构造重载），`guardFlags` 新增 `CROSS_GRAPH_PREREQ_CYCLE`、`CROSS_GRAPH_ASYMMETRIC_CONFLICT`、`CROSS_GRAPH_OPPOSITE_CONFLICT`（命中自动 `selected=false`）与非阻断性 `ENTITY_CANONICAL_SUGGESTION`；新增环境变量 `AGENTSCOPE_PPT_CROSS_GRAPH_AUDIT_ENABLED=true`。

## 2026-12-28 跨会话易混记忆、54 例黄金基准与错题忠实度守卫接口契约（`feat/four-closure-enhancements`，0 新增 Flyway 迁移 / V24）

- **F1 跨会话易混概念情景记忆与透明遗忘台账（`LearnerEpisodicMemoryController`，严格 `ROLE_STUDENT` 双层守卫，跨用户严格按 JWT `userId` 物理隔离）**：
  - 存储契约：单键 Redis `slp:as:mem:{userId}`（仅调用 ACL 白名单 `GET` / `SET EX 7d` / `DEL` 并配备 `ReentrantLock` 有界内存降级），每个学生最多保留 `6` 条结构化三元组易混项（严禁存储对话原文、个人信息或题目选项字母答案），满 `2` 次跨轮/跨会话自主验证答对自动毕业移出活跃列表并累加 `graduatedTotal`；
  - `GET /api/ai/memory`：返回 `EpisodicMemorySnapshot`（`{ activeCount, maxActiveCapacity: 6, graduatedTotal, entries: [{ entryId, tripleKey, subject, predicate, object, confusionSource, confusionSourceLabel, failCount, verifiedSuccessCount, graduationTarget: 2, updatedAt }] }`）；
  - `POST /api/ai/memory/interaction`：请求 `{ subject, predicate, object, source?, verified (boolean) }`（供错题工作台三元组微检与微课脱辅校准回写）；返回 `{ graduatedThisTurn, activeCount, graduatedTotal }`；
  - `DELETE /api/ai/memory/{entryId}`（单条移除）与 `DELETE /api/ai/memory`（一键全部遗忘，`DEL` 单键清空）；同时 `POST /api/ai/tutor/jol-calibration`、`POST /api/ai/feynman/evaluate`、`POST /api/ai/feynman/tutee/verify` 自动双向联动写入迷思与验证毕业进度，`AdaptiveMetacognitiveScaffoldPolicy` 在新会话命中活跃易混实体时生成非剧透 `<= 80` Token 辨析提示（写/改/Plan/HITL 意图 100% 豁免）。
- **F2 确定性内核 54 例离线黄金基准回归（`AdminAgentObservabilityController`，严格 `ROLE_ADMIN` 双层守卫，0 Token / 0 外部 LLM 或 Nebula 调用）**：
  - `GET /api/ai/admin/agent-observability/golden-eval/latest`：读取单键 Redis `slp:as:eval:latest`（`SET EX 24h` + 内存兜底）最新缓存报告，未执行过时返回 `204 No Content`；
  - `POST /api/ai/admin/agent-observability/golden-eval/run`：通过 `ReentrantLock` 串行执行 `54` 例确定性黄金用例（覆盖 `INTENT_ROUTING` 12 例、`CRAG_EVIDENCE_GATE` 9 例、`KG_FVA_COUNTERFACTUAL` 12 例、`RUNTIME_LOOP_GUARD` 6 例、`EAPD_SCAFFOLD_POLICY` 9 例、`CROSS_GRAPH_TOPOLOGY` 6 例），返回 `GoldenEvalReport`（`benchmarkVersion: "2026.4-Golden-54"`、总体通过率、宏平均 F1、毫秒耗时、6 套子表指标与失败样例摘要）。
- **F3 错题 AI 剖析 `KG-FVA` 事实矛盾守卫（`POST /api/ai/wrong-question/analyze`，零新增接口、`learning-service` 零代码修改）**：
  - 在 `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED=true` 且检索三元组非空时，`WrongQuestionAnalyzeService` 自动剥离学生错因归因子句后调用 `KnowledgeFaithfulnessAuditor.audit(...)` 审计 `explanation` 与 `distractorReasons`；一旦检出 `contradictedClaims > 0`，立即拦截矛盾文本并安全回退至确定性规则剖析，将既有响应字段 `source` 标记为 `"RULE_FAITHFULNESS_GUARD"`（长度 `23 <= 32`，无缝透传存入 `wrong_question_analysis.source`）；新增双环境部署变量 `AGENTSCOPE_WRONG_ANALYSIS_FAITHFULNESS_GUARD_ENABLED=true` 与 `AGENTSCOPE_EPISODIC_MEMORY_ENABLED=true`。

## 2026-12-29 五项文献创新接口与扩展契约（`feat/literature-five-innovations`，0 新增 Flyway 迁移 / V24）

- **① BEKO 教师答疑三元组抽取与 `Space 3` 受控反哺**：
  - `POST /api/ai/admin/teacher-qa-graph/extract`（`ai-service`，`@PreAuthorize("hasRole('ADMIN')")`）：接收 `{ questionId?, questionText, teacherReply, knowledgePointHint?, subjectName? }`，执行闭合定界符中和、拉取 `Space 3` 只读快照（离线优雅降级 `graphSnapshotAvailable=false`）、受控 `maxTokens <= 768` 的 LLM 抽取（超时/非 JSON 回退 `RULE_FALLBACK`）与 `CrossGraphTopologyAuditor` 跨图先修环路/冲突/规范实体建议审计，返回 `{ questionId, targetSpaceId: 3, sourceMode, graphSnapshotAvailable, candidates[] }`。
  - `POST /api/admin/unresolved-questions/{id}/graph-upsert`（`learning-service`，`@PreAuthorize("hasRole('ADMIN')")`）：接收 `{ subjectName?, triples: [{ subject, predicate, object, evidenceQuote? }] }`；校验工单 `RESOLVED`（否则 `409`）、控制字符与自环（`400`）、图谱客户端可用性（`503`），**在无 DB 事务状态下**调用 `graphClient.upsertTriples(3, ...)`（`sourceDocument = "教师答疑#" + id`）并逐一单键删除 `slp:graph:entity:3:*` 缓存；返回 `{ questionId, spaceId: 3, sourceDocument, insertedVertices, insertedEdges, skippedDuplicates, failedItems, affectedEntities }`。
- **② 二阶可教智能体 AlgoBo（CHI 2024）**：
  - `POST /api/ai/feynman/tutee/challenge` 与 `POST /api/ai/feynman/tutee/verify`（`ROLE_STUDENT`，100% 向后兼容保留旧构造重载）：追加 `beliefGraph`（槽位键 `belief-edge-{i}` 零泄密、`UNTESTED` 宾语脱敏为 `"？(待你讲解点亮)"`）、`masteredEdgeCount`、`totalEdgeCount`；`verify` 追加 `teachingHelper`（`COMMANDING` / `UNDER_TEACHING` / `CONSTRUCTIVE`）与 `followUpThoughtQuestion`。
  - **新增 `POST /api/ai/feynman/tutee/quiz`**（`ROLE_STUDENT`）：接收 `{ sessionId, knowledgePoint }`（跨学生访问返回 `404 TUTEE_CHALLENGE_NOT_FOUND`）；零访问正式 `quiz_question` 表，基于会话图谱子图确定性合成最多 3 道四选一辨析题（选项顺序轮转），严格受限于 `LEARNED / MISCONCEIVED / UNTESTED` 信念状态作答，未答对提示零剧透选项字母。
- **③ HippoRAG 2（ICML 2025）双部图协同 PPR 与识别记忆（`python-knowledge-bridge`）**：
  - 维持 `/api/knowledge/retrieve` JSON 契约 100% 向后兼容；`Settings` 新增 `HYBRID_PPR_PASSAGE_WEIGHT`（默认 `0.05`）与 `HYBRID_PPR_RECOGNITION_FILTER`（默认 `true`）；仅在 `space_id >= 2` 且 `top_k > 0` 时启用 `__passage__:` 聚合段落节点、`Passage ↔ Phrase` 逆度惩罚双部图转移与确定性识别记忆种子门控（`space_id == 1` 与 `top_k == 0` 物理隔离）；`upsert_triples` 先 `register_entries` 再清 `_ppr_index_cache` 保障教师答疑增量即时生效。
- **④ 一阶马尔可夫 SRL 学习过程挖掘（Fan & Gašević, BJET 2025）**：
  - `GET /api/reports/learning`（保留旧构造重载）末尾追加 `srlProcess`：`totalActions, episodeCount, patternCode, patternLabel, aiOffloadingLoopRatio, deepRegulationRatio, diagnosisSummary, recommendedActionLabel, recommendedRoute`（卸载倾向推荐跳转统一为 `/tutor?activity=feynman`）、`stageCounts[]`（6 阶段：`PLANNING/MC.P`、`READING/LC.FR`、`AI_SCAFFOLD/AI.S`、`MONITORING/MC.M`、`EVALUATION/MC.E`、`ELABORATION/HC.EO`）、`topTransitions[]`。
  - `GET /api/admin/teaching-dashboard`（保留旧构造重载）末尾追加匿名班级汇总 `srlSummary`：`analyzedLearners, strategicCount, offloadingRiskCount, trialErrorCount, accumulatingCount, meanDeepRegulationRatio, meanAiOffloadingRatio`（旧缓存无该字段时自动重算刷新）。
- **⑤ 无侵入行为效率 × 三维主观负荷交叉校准（刘娟, 2025）**：
  - **新增 `GET /api/admin/evaluations/load-calibration`**（可选 `conditionKey`，严格 `@PreAuthorize("hasRole('ADMIN')")`）：零 DDL 复用 `completedRows` 与 `CognitiveLoadCodec.parse`，返回 `{ totalCompletedSessions, calibratedThreeDimSessions, spearmanEclVsGain, spearmanGclVsGain, spearmanElapsedVsEffort, extraneousFrictionAlertCount, illusionOfCompetenceCount, academicBoundaryNote, quadrants[], byCondition[] }`（`N < 3` 或零方差返回 `null`，绝无 `NaN`/`Infinity`）。

## 2026-12-29 八项前沿论文与开源机制新增接口契约（`feat/eight-literature-innovations`，0 新增 Flyway 迁移 / V24）

- **教师答疑人机协同分层草稿副驾驶（`#5`，`ROLE_ADMIN`）**：`POST /api/ai/admin/teacher-qa-graph/draft-reply`（`SOCRATIC_PROBE` / `MISCONCEPTION_CONTRAST` / `STEPWISE_SCAFFOLD`，经 `KnowledgeFaithfulnessAuditor` 守卫，异常或矛盾自动回退 `RULE_FALLBACK`）。
- **图谱约束变式题与迷思干扰项草稿工厂（`#6`，`ROLE_ADMIN`）**：`POST /api/ai/admin/question-bank/generate-drafts`（输入 `courseId`, `knowledgePointId`, `knowledgePointName`, `bloomLevel`, `count 1..5`；输出直接兼容 V12 `DRAFT` 导入 JSON 的草稿、`difficultySignals` 与 `distractorRationales`，不自动入库发布）。
- **LightRAG 双层社区检索（`#7`，内部 Bridge `space_id >= 2 && top_k > 0`）**：`RetrieveResponse` 末尾向后兼容新增可选字段 `communitySummaries[]` 与 `retrievalLevel`（`LOW_LEVEL` | `DUAL_LEVEL`）；`space_id=1` 与 `top_k=0` 物理隔离；新增环境变量 `BRIDGE_DUAL_LEVEL_COMMUNITY_ENABLED=true`、`BRIDGE_DUAL_LEVEL_MAX_COMMUNITIES=3`。
- **Dialogue-KT 对话理解证据轨迹 & Classroom Simulacra 压测（`#8`）**：
  - 学生端（`ROLE_STUDENT`，单键 Redis `slp:as:dkt:{userId}` `SET EX 7d`）：`GET /api/ai/memory/dialogue-trajectory`、`DELETE /api/ai/memory/dialogue-trajectory`；
  - 管理端（`ROLE_ADMIN`，单键 Redis `slp:as:eval:simulacra:latest`）：`GET /api/ai/admin/agent-observability/simulacra/latest`、`POST /api/ai/admin/agent-observability/simulacra/run`（4 画像 × 3 策略 × 4 轮确定性仿真与 LaTeX 三线表）。
- **学生自建概念图双对齐诊断（`#1`，`ROLE_STUDENT`）**：`GET /api/ai/concept-map/challenge?topic=...&maxNodes=6`（零标准边泄露，单键 `slp:as:cmap:{userId}:{challengeId}`）与 `POST /api/ai/concept-map/evaluate`（拓扑分型 `ISOLATED`/`CHAIN`/`SPOKE`/`NETWORK` 与边级对齐）。
- **GenMentor 目标导向技能缺口冲刺路径（`#2`，`ROLE_STUDENT`）**：`POST /api/diagnosis/goal-pathway`（`learning-service`，无写事务/无阻塞 LLM，输出已跳过已掌握先修数、节省分钟、预算内 `sprintSteps` 与 `overflowSteps`）。
- **开放案例 KG-Rubric 透明采分诊断（`#3`，`ROLE_STUDENT`）**：`POST /api/ai/case-rubric/generate`（单键 `slp:as:rubric:{userId}:{promptId}`）与 `POST /api/ai/case-rubric/evaluate`（符号确定性采分不可被 LLM 评语推翻，支持相邻中文分句主语省略识别）。
- **OpenMAIC 双视角工程架构微研讨沙盒（`#4`，`ROLE_STUDENT`）**：`GET /api/ai/debate/topics`、`POST /api/ai/debate/start`（单键 `slp:as:debate:{userId}:{debateId}`）、`POST /api/ai/debate/verdict`（权衡思维双视角覆盖度与图谱证据引用评分）。

## 2026-12-29 第十一阶段：软件工程专业特色创新与工程优化接口契约（`feat/se-clinic-modeling-faded-opt`，0 新增 Flyway 迁移 / V24）

- **工作区 `.mmd` 建模语义双诊断（`F-New-1`，`ROLE_STUDENT`）**：`POST /api/ai/workspace/mmd-diagnose`（受 `/api/ai/workspace/**` 保护；输入 `mermaidCode`, `topic?`, `filename?`；对照只读 `Space 3` 图谱检测语法、概念覆盖、关系方向倒置与分层反向依赖，离线优雅降级为纯结构诊断，零标准图泄露）。
- **静态代码坏味道与设计原则走查诊所（`F-New-2`，`ROLE_STUDENT`）**：`GET /api/ai/code-clinic/cases`（6 道静态案例，严禁提前泄露缺陷行号与重构 Diff）与 `POST /api/ai/code-clinic/evaluate`（确定性核算行定位 F1、原则判断与重构要点，提交后返回反事实最小重构 Diff 与课程图谱依据；全程零代码执行）。
- **渐隐式样例减负实训（`F-New-3`，`ROLE_STUDENT`）**：`POST /api/ai/faded-example/generate`（单键 Redis `slp:as:faded:{sessionId}` `SET EX 30m` 按 `userId` 隔离，生成响应绝不泄露 Stage 2/3 标准答案）与 `POST /api/ai/faded-example/verify`（跨生返回 `404`）。
- **教师端班级共性迷思热力叠加（`F-New-4`，`ROLE_ADMIN`）**：`GET /api/admin/teaching-dashboard/misconception-overlay?days=7&courseId=...`（零 DDL 匿名聚合，返回综合风险热度 `heatScore`、高频卡壳三元组、共现薄弱连边及推荐干预动作，零个体身份明细）。
- **AI 助教反事实边界追问（`F-New-5`，`ROLE_STUDENT`）**：`POST /api/ai/tutor/counterfactual/generate` 与 `POST /api/ai/tutor/counterfactual/verify`（受 `/api/ai/tutor/**` 保护，基于 `>= 2` 条三元组构造工程约束反转假设并按锚点/风险/缓解三维度确定性核验，跨生返回 `404`）。
- **黄金基准与运行时配置**：`GoldenEvalHarnessService` 升级为 `2026.5-Golden-78`（10 大套件共 `78` 例，0 Token）；`AgentScopeProperties.Observability` 新增 `persistDebounceMs`（默认 `1500`）；Python Bridge 新增 `BRIDGE_NEBULA_SESSION_POOL_SIZE`（默认 `4`，范围 `1..8`）。


## 2026-12-30 第十二阶段：V 模型全周期实训工坊、闭环加固与限流契约（`feat/stage12-hardening-closure-vmodel`，0 新增 Flyway 迁移 / V24）

- **黑盒等价类划分（EP）与边界值分析（BVA）实验台（`ROLE_STUDENT`）**：`GET /api/ai/blackbox-lab/cases`（6 套经典规格，零隐藏测试点泄露）与 `POST /api/ai/blackbox-lab/evaluate`（确定性核算有效/无效等价类、上点/离点/内点覆盖与冗余用例数）。
- **SRS / User Story 需求歧义诊所（`ROLE_STUDENT`）**：`GET /api/ai/srs-clinic/cases`（6 套 IEEE 830 / INVEST 病例）与 `POST /api/ai/srs-clinic/evaluate`（评测缺陷标签 F1、量化指标阈值、可测试条件句与残留模糊词，提交后返回参考改写对照）。
- **图谱驱动分层 Parsons 流程/拓扑拼装题（`ROLE_STUDENT`）**：`POST /api/ai/parsons/generate`（`GUIDED`/`STANDARD`/`CHALLENGE` 三档，单键 Redis `slp:as:parsons:` + 有界 LRU 兜底，图谱稀疏/离线平滑降级 4 套生命周期模板）与 `POST /api/ai/parsons/verify`（按 `userId` 归属隔离，跨生返回 `404`；评测 Kendall 一致率与干扰项排除率）。
- **观测单键收口、黄金基准与网关限流**：`AgentObservabilityStore` 将 `pedagogyLabs` 合入单键 `slp:as:obs:overview` 兼容快照（POJO 默认 `persistDebounceMs=0`，`application.yml` 默认 `1500`）；`GoldenEvalHarnessService` 升级为 **`2026.6-Golden-96`（13 套件 96 例，0 Token）**；网关 `GatewayRateLimitGlobalFilter` 优先按已鉴权 `userId` 分桶并对零成本只读配置列表豁免 AI 写桶；`GET /api/ai/dependencies` 对学生隐藏模型与调试配置细节。

## 2026-12-31 V25 每日双轨签到与学习徽章接口契约（`feat/v25-daily-checkin`，Flyway V25 / 25 脚本）

- **数据库与权限边界**：新增 [V25__user_checkin_and_badges.sql](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/resources/db/migration/V25__user_checkin_and_badges.sql)（`user_checkin_profile`、`user_checkin_log`、`user_checkin_badge` 三张专表，兼容 MySQL 8 与 H2 MySQL 模式，以 `UNIQUE KEY uk_user_checkin_date (user_id, checkin_date)` 兜底并发防双签）；全部 `/api/checkin/**` 端点仅限 `@PreAuthorize("hasRole('STUDENT')")` 且严格绑定 `authentication.getName()`（管理员返回 `403`，未登录返回 `401`）；**不提供补签接口、不做历史数据回填**。
- **`GET /api/checkin/summary?month=YYYY-MM`**（`learning-service`）：`month` 可选（默认 `Asia/Shanghai` 当月，格式非法返回 `400`）。返回 `today`、`month`、`checkedInToday`、`qualifiedToday`、`qualifiedReason`、`todayPointsEarned`、`totalPoints`、`totalCheckinDays`、`totalQualifiedDays`、`currentStreak`、`longestStreak`、`streakAtRisk`、`dailyTip`（30 条原创内联微贴士）、`days[]`、`weekDays[]`、`badges[]`（6 枚里程碑徽章与进度）与 `nextBadge`。
- **`POST /api/checkin/today`**（`learning-service`，无请求体）：幂等执行当日主动基础签到（`source=MANUAL`，首次 `+5` 分；重复点击返回 `alreadyCheckedIn=true` 且不双加分），响应 `{ alreadyCheckedIn, pointsAwarded, newlyUnlockedBadges, summary }`。
- **实质学习金星升级钩子与缓存策略**：经 `TransactionSynchronizationManager.afterCommit` 独立短事务触发（异常兜底不回滚主学习事务，避开 Hikari 连接池嵌套占用）：课程精读「未读 → 已读」（`READING`）、当日累计启用课程/题目作答满 3 题（`QUIZ`）、到期复习 1 次（`REVIEW`）、概念闪卡复习 1 次（`FLASHCARD`）。已手动签者补 `+10` 奖励分；未签者自动记为 `AUTO_STUDY`（`+15` 分）。Redis `db2` 采用版本化单键 `slp:ver:checkin:{userId}` 与 `slp:checkin:summary:{userId}:{ver}:{YYYY-MM}`（TTL 10 分钟），严格仅用 `+get / +set / +del`。

## 2026-12-31 第十三阶段与 2027-01-01 第十四阶段增量接口与能力契约（V25 零新增迁移）

### 第十三阶段（Stage 13，严格维持 V25 / 25 脚本）
- **间隔重复与先修隐式巩固（FSRS-DSR + FIRe）**：`SpacedReviewPolicy` 与 `MasteryRetentionPolicy` 引入 `DSR` 可提取度曲线 `R(S,S)=0.90`（复习间隔上限 180 天），`FlashcardService` 支持一跳先修隐式巩固系数 `0.35`。
- **启发式 2PL-IRT 自适应选题（EduCAT）**：`GET /api/adaptive-practice` 结合 Fisher 信息量、ZPD 黄金正确率窗 `[0.55, 0.78]`、先修阻塞降权 `-18` 与知识点曝光惩罚 `-14`。
- **PCST 剪枝与 ES/MySQL 并发召回**：`python-knowledge-bridge/pcst_pruner.py` 仅作用于 `Space 2/3`；`TutorTurnPrefetchService` 在虚拟线程并行拉取长文本佐证。
- **MRBench / LearnLM 与 A-MEM / Zep 情景记忆**：`PedagogicalRubricAuditor` 8 维确定性评估与 5 档 `pedagogicalOverride`；情景记忆扩展关联边、解决历史、失效时间与 `RELAPSED` 复发计数。
- **白盒交互式断点调试实训（`ROLE_STUDENT`）**：`GET /api/ai/debug-lab/cases`、`POST /api/ai/debug-lab/inspect`、`POST /api/ai/debug-lab/verify`（6 套零沙箱病例）；黄金基准扩至 `2026.7-Golden-114`（15 套件 114 例）。
- **MeanCache 语义缓存**：`SemanticTutorCache` 仅缓存无个性化单轮客观 `CONCEPT_QA`（Redis `db2` `GET / SET EX 15m` + 本地 256 条有界 LRU）。

### 第十四阶段（Stage 14：方案 I + 方案 II 综合落地，零新增迁移）
- **SSE 语义缓存快路径与观测台指标（`ai-service`）**：
  - `AnswerStreamSession` 在 `run()` 顶部接通 `SemanticTutorCache` 快路径（命中直发 `status(generating) → knowledge → delta → done` 且 `semanticCacheHit=true`），在成功终结路径回填缓存；苏格拉底、多轮历史、个性化问句与附件请求严格绕过；
  - `GET /api/ai/admin/agent-observability/overview` 向后兼容追加可选 `semanticCache`（`hits`、`misses`、`hitRate`）与 `pedagogicalRubric`（`auditedRuns`、`passedRuns`、`avgScore`、`passRate`、`dimensionAverages`）。
- **MRBench 在线审计与 ES 佐证透出（`ai-service`）**：
  - `AnswerResponse` 向后兼容末尾追加 `@JsonInclude(NON_NULL)` 字段 `semanticCacheHit`、`pedagogicalRubric`（8 维得分与建议）、`fullTextEvidence`（ES/MySQL 召回佐证列表），并同步渲染于 `TutorAnswerCard.vue` 与 `AdminAgentObservabilityView.vue`。
- **EduCAT 题库实证标定（`learning-service`，`@PreAuthorize("hasRole('ADMIN')")`）**：
  - `GET /api/admin/question-bank/calibration?courseId=`：计算每题 `sampleSize`、`empiricalPassRate`（经验通过率 `p`）、留一法 `pointBiserial`（区分度 `r_pb`，无 `NaN`/低样本保护）、`calibratedDifficulty`（1–5）、`estimatedDiscrimination` 与状态分级（`LOW_SAMPLE | REVIEW_REQUIRED | TOO_EASY | TOO_HARD | DRIFTED | HEALTHY`）；
  - `POST /api/admin/question-bank/calibration/{questionId}/apply`：作答样本 `>= 5` 时回写 `quiz_question.difficulty`（不足返回 `409`）并反哺 `AdaptivePracticeService`。
- **FSRS-DSR 未来 7 天负荷预测与交叉穿插计划（`learning-service`，`ROLE_STUDENT`）**：
  - `GET /api/study-plans/forecast?days=7`（范围 `1..14`）：汇总活跃错题到期与闪卡到期（逾期统一归并至今日），返回每日 `reviewDueCount`、`flashcardDueCount`、`totalCount`、`estimatedMinutes`、`overloaded` 及 `peakDate`；
  - `POST /api/study-plans` 请求体可选追加 `scheduleMode`（`BLOCKED | INTERLEAVED`，默认 `BLOCKED`），响应 `PlanView` 追加 `scheduleMode`。
- **防支架崩塌与抗盲从护栏 + 黄金基准升级（`learning-common` / `ai-service`）**：
  - `ScaffoldingCollapseGuard` 对催答案/迎合诱导前置注入强化约束并在苏格拉底模式后置检出泄密/盲从时追加温和纠偏尾注；
  - `GoldenEvalHarnessService` 升级至 **`2026.8-Golden-126`（16 套件 126 例，0 Token）**。
- **TransKT 跨课程迁移先验（`learning-service`）**：
  - `GET /api/recommendations` 每条 `Recommendation` 末尾可选追加只读 `transferPrior`（`sourceKnowledgePointId`、`sourceKnowledgePointName`、`sourceCourseId`、`sourceEffectiveMastery`、`estimatedPriorPercent`、`sharedTerms`、`notice`），仅对冷启动低掌握概念提示“不替代本课测验”，不修改正式掌握度。
- **笔记图谱覆盖度体检闭环（`learning-service`，`ROLE_STUDENT`）**：
  - `POST /api/learning/notes/{id}/coverage-audit`：严格校验笔记归属权（跨生返回 `404`），支持小节笔记自动反查 `knowledge_point_id`，返回 `graphAvailable`、`coveragePercent`、`coveredCount`、`totalCount`、`coveredPoints`、`missingPoints`、`summary`；前端联动一键加入闪卡队列（`POST /api/flashcards/{knowledgePointId}/queue`）与跳转 `/tutor` 补漏。
