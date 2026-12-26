# Space 3 九门课程证据微课与同源变式题厚度补齐设计规范

**日期**：2026-12-26  
**范围**：`backend/learning-service` 启动期幂等教学资产补齐（0 新增 Flyway 迁移）

## 1. 背景与目标

当前系统在 `V24__multi_subject_space3_switch.sql` 中已预置 9 门启用中文课程、18 个章节、36 个课程小节（一一对应 36 个图空间 3 知识点）与 43 道基础练习题（`source = 'MULTI_SUBJECT_SEED'`），但存在两处影响开箱体验与闭环验证的数据厚度缺口：

1. **已发布证据微课为 `0` 篇**：`micro_lesson_draft` 初始无 `status = 'PUBLISHED'` 记录，学生打开 `/micro-lessons` 全部显示“本小节暂未发布证据微课”空态，管理端 `/admin/content?tab=coverage` 覆盖体检报告 `36` 个知识点存在 `NO_MICRO_LESSON` 缺口。
2. **同源变式题储备偏薄**：36 个知识点中 29 个仅有 `1` 道题、7 个有 `2` 道题（平均 `1.19` 题/知识点）。当学生答错某题并在 `/wrong-book` 打开「错题闭环攻克工作台 → Step 2 同源相似题验证消错」（`TARGET_VERIFY_COUNT = 2`）时，缺少足够的同知识点（`SAME_KP`）变式题支撑完整的二次同源验证消错。

**目标**：
- 为全部 **9 门启用课程 / 36 个课程小节** 幂等补齐 **36 篇已审核发布（`PUBLISHED`）的证据微课**，其中每条 `triples_json` 100% 取自 `Space 3`（`python-knowledge-bridge/nebula/space3_triples.csv` 实测检索结果）真实三元组，绝不编造任何伪图谱三元组；
- 为全部 **36 个知识点** 幂等补齐梯度同源变式题（`source = 'SPACE3_VARIANT_SEED'`），使**每个知识点至少拥有 `3` 道启用练习题**（新增 `65` 道变式题，9 门课程启用题库由 `43` 题扩充至 `108` 题，覆盖 `SINGLE` / `MULTIPLE` / `TRUE_FALSE` 与难度 `1~3`），并为每道新题配套至少 `1` 条 `quiz_option_diagnosis` 干扰项错因诊断；
- 使管理端「覆盖体检」达到 **`36 / 36` 四维全覆盖（0 缺口）**，学生端 `/micro-lessons` 36 节即开即看且自测题/图谱三元组一键精确跳转，`/wrong-book` 任意题目答错均可拉出至少 2 道同源变式题完成 `VERIFIED` 闭环。

## 2. 关键约束与红线

1. **零新增 Flyway 迁移**：`backend/ai-service` 的 `ComplianceGuardTest` 明确断言 `learning-service/src/main/resources/db/migration` 下 `.sql` 脚本数严格等于 `24`，且 `V1..V24` 已在本地 MySQL 8 应用，严禁修改既有迁移脚本或新增 `V25`。
2. **兼容既有迁移单测**：`MultiSubjectSpace3MigrationTest` 断言 `source = 'MULTI_SUBJECT_SEED'` 的题目数为 `43`，因此新增变式题统一使用独立来源标识 `SPACE3_VARIANT_SEED`，全部通过 `QuestionPayloadValidator.validate(...)` 校验。
3. **外键安全与零幽灵账号**：`micro_lesson_draft.created_by` 外键引用 `sys_user(id)`。引导器在 `ApplicationReadyEvent`（晚于 `LocalAdminBootstrap`）执行，自动查找库中首个 `role = 'ADMIN'` 账号归属微课；若空库尚无管理员账号，仅先落库无用户外键依赖的变式题与错因诊断，不向 `sys_user` 插入任何额外账号，并在管理员首次调用微课/覆盖体检服务时自动补齐微课幂等挂载。
4. **学术合规**：严禁出现 `SM-2`、黑盒神经网络知识追踪或未经实证的认知负荷因果表述；`common_errors_json` 的初始 `wrongCount` 诚实设为 `0`，不伪造学生历史作答计数。

## 3. 方案对比与选型

| 方案 | 说明 | 取舍结论 |
| --- | --- | --- |
| 方案 A：新增 `V25` Flyway SQL 脚本 | 在 SQL 迁移期静态插入题目与微课 | **否决**：破坏 `ComplianceGuardTest` 的 `24` 脚本硬门禁，且空库 Flyway 执行期 `sys_user` 尚无管理员记录会导致 `fk_micro_lesson_creator` 外键失败 |
| 方案 B：原地修改 `V24__multi_subject_space3_switch.sql` | 直接改写已执行迁移脚本 | **否决**：导致本机 MySQL 8 Flyway Checksum 校验失败，且破坏 `MultiSubjectSpace3MigrationTest` 的 `43` 题断言 |
| **方案 C（选定）：`Space3TeachingAssetBootstrap` 启动期幂等引导 + 类路径结构化 JSON 资产包** | 在 `learning-service` 通过 `seed/space3-teaching-assets.json` + `ApplicationReadyEvent` 动态解析真实主键幂等补齐 | **采用**：0 新增迁移、动态绑定真实 `questionId`/`sectionId`/`prerequisites`、H2 与 MySQL 8 双兼容、重复重启零副作用且不覆盖教师已发布微课 |

## 4. 核心组件与数据契约

1. **资源文件**：`backend/learning-service/src/main/resources/seed/space3-teaching-assets.json`
   - 包含 36 个知识点条目（按 `courseCode` + `term` + `graphEntity` 定位）：
     - `microLesson`：`summary`、`generatedText`（3 段式结构化 Markdown 证据讲义）、`triples`（2~5 条真实 Space 3 三元组 `{subject, predicate, object, score}`）；
     - `variantQuestions`：1~2 道补齐至每知识点 3 题的梯度变式题（含 `type`、`stem`、`options`、`answer`、`explanation`、`difficulty`、`diagnoses`）。
2. **引导服务**：`edu.wfust.learning.platform.seed.Space3TeachingAssetBootstrap`
   - `@Component` + `@ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "true", matchIfMissing = true)`；
   - `@EventListener(ApplicationReadyEvent.class)` 触发 `seedIfNeeded()`；
   - 先幂等插入 `SPACE3_VARIANT_SEED` 变式题与 `quiz_option_diagnosis`（按 `course_id + stem` 与 `question_id + option_key` 去重）；
   - 再在存在 `ADMIN` 用户时，为尚无 `PUBLISHED` 微课的 `course_study_section` 幂等插入 `PUBLISHED` 微课，动态装配该知识点的真实 `objectives_json`、`prerequisites_json`（解析为 `{id, name, graphEntity}`）、`self_test_json`（关联该知识点真实 3 道启用题 ID）、`common_errors_json`（提取该知识点真实干扰项错因辨析，`wrongCount = 0`）与 `evidence_json`；
   - 若本次有新增落库且 `RedisCacheClient` 可用，自动递增 `catalogVersion` 与 `teachingDashboardVersion`。
