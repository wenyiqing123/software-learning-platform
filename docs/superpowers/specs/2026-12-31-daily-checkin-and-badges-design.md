# 每日双轨签到与学习徽章设计规范（V25 专表版 · 定稿）

- **日期**：2026-12-31
- **状态**：待用户最终审批（已完成 Builder Check 并按用户 6 项拍板定稿）
- **基线**：`master` @ `108bd01`（Flyway `V24` → 本功能获批后升级至 **`V25`**，共 25 个 `.sql` 脚本）

---

## 1. 背景与目标（Intent & Why）

平台目前已具备按 `Asia/Shanghai` 计算的连续学习天数（[studyStreak.ts](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/domain/studyStreak.ts#L50-L120)），并在学习概览页与学习报告页展示了连续学习指标与考试倒计时，但仍缺少**主动每日签到仪式感、月度打卡日历可视化以及长期正向激励（积分与里程碑徽章）**。

用户已选定 **方案 1（V25 专表标准版）**，并在需求澄清中明确了全部业务口径：**不设置补签卡、不允许补签、双指标并存、从零起算、实验计时页完全隐藏签到入口**。

### 核心目标（Goals）
1. **双轨签到（低阻力启动 + 真实学习激励）**：
   - **基础签到（`MANUAL`）**：学生每日可一键主动签到，获得基础积分（**+5**）与 1 条原创软件工程/计算机课程小贴士；
   - **金星升级（真实学习驱动）**：当日完成任意 **1 项实质学习动作**即可自动点亮 **金星完成态（`study_qualified = TRUE`）**：
     - 课程精读：小节状态**从「未读 → 已读」真实变更**（`READING`）；
     - 练习答题：当日累计提交满 **3 题**（含经由间隔复习/错题闭环写入的 `quiz_attempt`，且沿用启用课程/启用题目过滤，`QUIZ`）；
     - 到期复习：完成 **1 次**错题间隔复习（`REVIEW`）；
     - 概念闪卡：完成 **1 次**闪卡复习（`FLASHCARD`）。
   - 若学生当日已手动签到，首次达标实质学习自动升级为金星态并补发 **+10** 奖励分；若当日尚未手动签到，首次达标实质学习直接自动补记一条 `AUTO_STUDY` 金星签到记录（**+5 基础 + 10 奖励 = +15 分**）。
2. **里程碑徽章墙与月度日历可视化**：
   - 顶栏右侧为学生端提供低调的「签到」入口胶囊（未签带圆点提示，点击弹出月度打卡日历弹窗，不跳离当前页）；
   - [DashboardView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/DashboardView.vue) 新增简洁的「每日签到 · 近 7 天打卡格」卡片（明确标注「连续签到」，与既有「连续学习/答题」胶囊并存）；
   - [LearningReportView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/LearningReportView.vue) 在既有「学习节奏条」下方新增「月度签到日历与徽章墙」。

### 非目标（Non-Goals）
- **不设置补签卡、不支持任何补签或历史日期修复**（用户明确决定）；
- **不做历史数据回填**（`V25` 上线后从零起算，仅新产生的签到与学习行为计入签到、积分与徽章，用户明确决定）；
- 不做全站积分排行榜、社交比拼、积分兑换商城、消息推送/短信提醒或管理员规则配置后台。

### 反目标（Anti-Goals）
- **对照实验零干扰**：在 `/experiment-run` 等实验计时页面中**完全隐藏顶栏「签到」胶囊与提示圆点**，且全站绝不自动弹出签到弹窗或 Toast（用户明确决定）；签到积分与连续签到天数**绝不混入知识掌握度计算、推荐排序权重或实验评估统计指标**；
- **严守 Redis ACL**：严禁使用 `SETBIT` / `BITCOUNT` / `BITOP` 等 Bitmap 指令，仅使用项目允许的 `+get / +set / +del` 单键操作（Redis `db2`，`~slp:*`）；
- **严守越权边界**：所有 `/api/checkin/**` 接口仅限 `@PreAuthorize("hasRole('STUDENT')")` 且严格绑定 `authentication.getName()`；管理员账号不显示签到入口，访问签到接口返回 `403`。

---

## 2. 既有约束与影响面

| 约束项 | 现状与处理方式 |
| --- | --- |
| Flyway 迁移数量 | 当前 V1~V24 共 24 个 `.sql` 脚本；获批后新增 **`V25__user_checkin_and_badges.sql`**（共 25 个脚本），双向兼容 **MySQL 8** 与 **H2 MySQL 模式** |
| 合规护栏测试 | [ComplianceGuardTest.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/test/java/edu/wfust/learning/ai/ComplianceGuardTest.java#L190-L255) 是后端唯一硬编码断言 `count == 24L` 的测试；实施时同步更新为 **`V25` / `25L`**，其余全部安全与合规断言（Redis ACL、零 `synchronized`、`/api/ai/compare*` 物理隔离）原样保留 |
| 连接池与事务安全 | `hikari.maximum-pool-size: 8`；实质学习金星钩子**禁止在主事务内嵌套 `REQUIRES_NEW`**（防连接池耗尽/死锁），统一在 `TransactionSynchronizationManager.afterCommit` 回调内开启独立短事务执行并兜底捕获异常（绝不回滚学生已完成的答题/阅读/复习主事务） |
| 已有连续学习口径 | [DashboardView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/DashboardView.vue#L321) 现有 `dash-streak-pill`（近 7 天答题连学）与 [LearningReportView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/LearningReportView.vue#L336-L360) 现有 `report-streak-strip`（阅读+答题连续与周目标/考试倒计时）**全部保留不动**，新模块文案统一使用「连续签到」，双指标清晰区隔 |
| 时区基准 | 复用项目已有注入的 `Asia/Shanghai` `Clock`（MySQL JDBC URL 亦已强制 `+08:00`），与前端 `toShanghaiDateKey` 严格一致 |
| 前端样式与合规 | 仅用语义 CSS 变量，零 `!important`、Vue `<style>` 零 `#hex`、零 `transition: all`、离散字号 `>= 12px`、`scan-vue-classes` `0 missing`、学术术语 `SM-2` 零命中 |

---

## 3. 备选方案对比（Approaches）

| 方案 | 说明 | 权衡 | 结论 |
| --- | --- | --- | --- |
| **方案 1：V25 专表标准版** | 新增 `user_checkin_profile` / `user_checkin_log` / `user_checkin_badge` 三张精简专表（`UNIQUE (user_id, checkin_date)` 天然防并发双签），Redis `db2` 版本化单键缓存 | 需将 Flyway 上限由 V24 升至 V25 并同步 `ComplianceGuardTest` 与文档口径；模型最干净、并发绝对安全 | **用户已选定** |
| 方案 2：零迁移复用 `learning_event` | 签到写入 Outbox 表并直接标记已投递 | 零迁移；但无数据库唯一键兜底，语义与 MQ Outbox 混杂 | 未采用 |
| 方案 3：纯学习驱动日历 | 不加主动签到按钮，仅强化现有 `studyStreak.ts` 展示 | 改动最小；但缺乏主动打卡仪式感 | 未采用 |

---

## 4. 数据库设计（`V25__user_checkin_and_badges.sql`）

严格遵循 [V18__flashcard_review_state.sql](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/resources/db/migration/V18__flashcard_review_state.sql) 与 [V21__wrong_question_closed_loop.sql](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/resources/db/migration/V21__wrong_question_closed_loop.sql) 的双向兼容 DDL 规范。移除补签卡后表结构极度精简：

```sql
-- V25: 每日双轨签到账户、签到日志与学习徽章（兼容 MySQL 8 与 H2 MySQL 模式）
CREATE TABLE user_checkin_profile (
    user_id BIGINT NOT NULL,
    total_points INT NOT NULL DEFAULT 0,
    total_checkin_days INT NOT NULL DEFAULT 0,
    total_qualified_days INT NOT NULL DEFAULT 0,
    current_streak INT NOT NULL DEFAULT 0,
    longest_streak INT NOT NULL DEFAULT 0,
    last_checkin_date DATE NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id),
    CONSTRAINT fk_checkin_profile_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE user_checkin_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    checkin_date DATE NOT NULL,
    source VARCHAR(16) NOT NULL,
    study_qualified BOOLEAN NOT NULL DEFAULT FALSE,
    qualified_reason VARCHAR(32) NULL,
    points_earned INT NOT NULL DEFAULT 0,
    bonus_points INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_checkin_date (user_id, checkin_date),
    KEY idx_user_checkin_user_date (user_id, checkin_date),
    CONSTRAINT fk_checkin_log_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE user_checkin_badge (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    badge_code VARCHAR(32) NOT NULL,
    unlocked_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_checkin_badge (user_id, badge_code),
    CONSTRAINT fk_checkin_badge_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
```

### 字段与常量说明
- `user_checkin_log.source`：仅两种枚举值：
  - `MANUAL`：主动点击签到（`points_earned = 5`, `bonus_points = 0`；后续当日达标学习后补 `bonus_points = 10`, `study_qualified = TRUE`）；
  - `AUTO_STUDY`：当日未手动签到但首次达成实质学习动作自动记签（`points_earned = 5`, `bonus_points = 10`, `study_qualified = TRUE`）。
- `user_checkin_log.qualified_reason`：`READING` / `QUIZ` / `REVIEW` / `FLASHCARD`（未点亮金星时为 `NULL`）。
- **徽章定义**（后端枚举 `CheckinBadgeCatalog`）：

| `badge_code` | 名称 | 解锁条件 |
| --- | --- | --- |
| `FIRST_CHECKIN` | 初启知序 | 累计签到达到 **1 天** |
| `STREAK_3` | 三日成习 | 最长连续签到达到 **3 天** |
| `STREAK_7` | 七日坚守 | 最长连续签到达到 **7 天** |
| `STREAK_21` | 廿一养成 | 最长连续签到达到 **21 天** |
| `GOLDEN_5` | 星光求知 | 累计金星学习日达到 **5 天** |
| `POINTS_100` | 百学积微 | 累计签到积分达到 **100 分** |

---

## 5. 业务规则、并发安全与缓存策略

### 5.1 自然日与保签展示口径
- 统一以 `LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai")))` 获取“今天”（`today`）。
- 查询汇总时计算**有效展示连签**：
  - 若 `last_checkin_date == today`：`effectiveCurrentStreak = profile.current_streak`，`streakAtRisk = false`；
  - 若 `last_checkin_date == today.minusDays(1)`：`effectiveCurrentStreak = profile.current_streak`，`streakAtRisk = true`（UI 温和提示“今日签到即可延续连续签到”）；
  - 其他情况：`effectiveCurrentStreak = 0`，`streakAtRisk = false`。

### 5.2 幂等与并发安全（零双发、零死锁）
1. **主动签到**（`POST /api/checkin/today`）：
   - 先通过 `INSERT` 当日 `user_checkin_log`（`uk_user_checkin_date` 兜底防并发双签）；
   - 若捕获 `DuplicateKeyException`，视为幂等成功返回 `alreadyCheckedIn = true` + 最新汇总（不重复加分、不报 500）；
   - 首次插入成功后，锁定或初始化 `user_checkin_profile`（`FOR UPDATE`；并发首次建档捕获 `DuplicateKeyException` 后重读 `FOR UPDATE`）：
     - 若 `last_checkin_date == today.minusDays(1)` → `newStreak = current_streak + 1`；否则 `newStreak = 1`；
     - `longest_streak = Math.max(longest_streak, newStreak)`；
     - `total_checkin_days += 1`、`total_points += 5`、`last_checkin_date = today`；
     - 评估并幂等插入新解锁的 `user_checkin_badge`（`uk_user_checkin_badge` 兜底忽略重复）。
2. **实质学习金星升级**（`recordStudyQualificationAfterCommit(long userId, String reason)`）：
   - 统一经由 `TransactionSynchronizationManager.afterCommit` 触发（若当前无活动事务如单测直接调用则立即执行），内部使用独立 `TransactionTemplate` 短事务并 `try/catch` 记录告警日志，**彻底避免占用外层连接（适配 `hikari.maximum-pool-size: 8`）且绝不回滚主学习事务**；
   - **4 个精确触发点**：
     1. [CourseStudyService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/course/content/CourseStudyService.java#L119-L144)：在 `content.saveProgress(...)` 之前读取该 `(userId, sectionId)` 原 `completed` 状态；**仅当 `completed == true` 且原记录不存在或原 `completed == false`**（真实「未读 → 已读」跃迁）时才注册 `afterCommit` 触发 `READING`；
     2. [QuizService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/QuizService.java#L156-L169)：在共用私有 `submit(...)`（含普通练习、间隔复习与错题闭环提交）中，提交成功后注册 `afterCommit`；回调内查询当日 `[todayStart, tomorrowStart)` 期间**启用课程与启用题目**的 `quiz_attempt` 计数，若 **`>= 3`** 才触发 `QUIZ`；
     3. [SpacedReviewService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/quiz/SpacedReviewService.java#L148-L150)：完成 1 次到期复习时注册 `afterCommit` 触发 `REVIEW`；
     4. [FlashcardService.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/flashcard/FlashcardService.java#L90-L100)：完成 1 次闪卡复习时注册 `afterCommit` 触发 `FLASHCARD`。
   - **金星升级原子规则**（在独立短事务内）：
     - 若当日无日志：尝试插入 `AUTO_STUDY`（`points_earned = 5`, `bonus_points = 10`, `study_qualified = TRUE`, `qualified_reason = reason`）；插入成功则更新 profile（`total_checkin_days + 1`, `total_qualified_days + 1`, `total_points + 15`, 连签 +1 / 重置 1）并判定徽章；若插入抛出 `DuplicateKeyException`（并发瞬间用户刚点了手动签到），转入下一步条件更新；
     - 若当日已有日志且 `study_qualified == FALSE`：执行原子条件 `UPDATE user_checkin_log SET study_qualified = TRUE, qualified_reason = #{reason}, bonus_points = 10, updated_at = #{now} WHERE user_id = #{userId} AND checkin_date = #{today} AND study_qualified = FALSE`；**仅当受影响行数 `== 1`** 时累加 profile（`total_qualified_days + 1`, `total_points + 10`）并判定徽章；
     - 若当日已 `study_qualified == TRUE`：直接早退。

### 5.3 Redis `db2` 版本化单键缓存（设计默认决定）
为防止用户翻看历史月份（如 `month=2026-11`）时读到旧的累计积分/连签天数/徽章：
- 在 [RedisKeys.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/learning-service/src/main/java/edu/wfust/learning/platform/cache/RedisKeys.java) 新增：
  - `userCheckinVersion(long userId)` → `slp:ver:checkin:{userId}`
  - `checkinSummary(long userId, String userCheckinVer, String yearMonth)` → `slp:checkin:summary:{userId}:{userCheckinVer}:{yyyyMM}`（TTL 10 分钟，JSON 序列化）
- 每次签到或金星升级事务提交后，在 `runAfterCommit` 调用 `cache.bumpVersion(RedisKeys.userCheckinVersion(userId))`，O(1) 让该用户所有月份摘要缓存同时失效，严格仅依赖 `+get / +set / +del`。

### 5.4 每日小贴士池
- 后端 `CheckinDailyTipCatalog` 内置 30 条原创软件工程、数据库、计算机网络、数据结构、Spring/测试学习微贴士；按 `Math.floorMod(today.toEpochDay() + userId, tips.size())` 确定性选取。

---

## 6. REST API 契约（`/api/checkin/**`，全部要求 `hasRole('STUDENT')`）

网关 `/api/**` 已自动透传至 `learning-service`（零网关改动）：

1. **`GET /api/checkin/summary?month=YYYY-MM`**（`month` 可选，默认当月；格式非法返回 `400`）
   - 响应 `CheckinSummaryResponse`：
     ```json
     {
       "today": "2026-12-31",
       "month": "2026-12",
       "checkedInToday": true,
       "qualifiedToday": false,
       "qualifiedReason": null,
       "todayPointsEarned": 5,
       "totalPoints": 65,
       "totalCheckinDays": 9,
       "totalQualifiedDays": 3,
       "currentStreak": 4,
       "longestStreak": 6,
       "streakAtRisk": false,
       "dailyTip": "软件测试小贴士：等价类划分配合边界值分析，能以最少用例覆盖最易出错的临界点。",
       "days": [
         {
           "date": "2026-12-28",
           "source": "AUTO_STUDY",
           "studyQualified": true,
           "qualifiedReason": "QUIZ",
           "pointsEarned": 15
         }
       ],
       "weekDays": [
         { "date": "2026-12-25", "label": "五", "checkedIn": false, "studyQualified": false, "isToday": false }
       ],
       "badges": [
         {
           "code": "FIRST_CHECKIN",
           "name": "初启知序",
           "description": "完成首次每日签到",
           "unlocked": true,
           "unlockedAt": "2026-12-20T09:12:00",
           "progressCurrent": 1,
           "progressTarget": 1
         }
       ],
       "nextBadge": { "code": "STREAK_7", "name": "七日坚守", "progressCurrent": 4, "progressTarget": 7 }
     }
     ```
2. **`POST /api/checkin/today`**（无请求体）
   - 执行今日主动签到（幂等）；
   - 响应 `CheckinActionResponse`：`{ alreadyCheckedIn, pointsAwarded, newlyUnlockedBadges, summary }`。

---

## 7. 前端交互与界面草图

### 7.1 新增与复用模块
- API：`frontend/src/api/checkin.ts`，接入 [client.ts](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/api/client.ts) 的 `learningApi`；
- Composable：`frontend/src/composables/useCheckinState.ts`（单例缓存当月状态、`refresh(month?)` / `checkInToday()`、监听 `session:changed` 立即清空并按当前学生重拉、监听 `learning:changed` 防抖 1.5s 刷新金星态；非学生角色或 `/experiment-run` 路由不主动拉取触发干扰）；
- 顺手补齐：[CourseView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/CourseView.vue#L120-L145) 的 `persistCompleted` 在标为已读成功后补发 `window.dispatchEvent(new Event('learning:changed'))`，确保阅读达标后前端签到金星态即时刷新；
- 组件：
  1. `frontend/src/components/CheckinCalendarModal.vue`（月度翻页、一键签到按钮、金星/已签/未签三态格、`role="dialog"`、`aria-modal="true"`、`Escape` 关闭并恢复焦点、新解锁徽章温和内联提示）；
  2. `frontend/src/components/CheckinBadgeGrid.vue`（复用在弹窗与学习报告页的 6 枚徽章墙，带进度条与图标区分状态）。

### 7.2 界面线框草图

**① 顶栏胶囊（[App.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/App.vue#L743-L760)，条件：`isStudent && activePath !== '/experiment-run'`）**
```text
桌面端 (>900px):  [使用文档]  [📅 签到 ●]  [快速检索 Ctrl K] ...
已基础签到态:     [使用文档]  [✓ 4天]      [快速检索 Ctrl K] ...
已点亮金星态:     [使用文档]  [★ 4天]      [快速检索 Ctrl K] ...
<=900px / <=620px: 折叠为 34×34 纯图标按钮（未签带右上角提示小圆点），保证 1280/900/620/390 零溢出
```

**② 学习概览页（[DashboardView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/DashboardView.vue)）签到卡片**
```text
┌────────────────────────────────────────────────────────────────────────┐
│  每日签到 · 连续签到 4 天                累计 65 积分    [立即签到 +5] │
│  完成 1 节阅读 / 3 题练习 / 1 次复习即可点亮金星再 +10 分               │
│                                                                        │
│   五      六      日      一      二      三      四(今)                │
│  [★]     [✓]     [·]     [★]     [✓]     [·]     [○]   距「七日坚守」3天│
│  小贴士：等价类划分配合边界值分析，能以最少用例覆盖最易出错的临界点。     │
└────────────────────────────────────────────────────────────────────────┘
```
- 既有底部 `dash-streak-pill` 保持原样并继续显示基于近 7 天答题计算的「连续学习 X 天」（双指标并存）。

**③ 学习报告页（[LearningReportView.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/views/LearningReportView.vue)）**
- 既有 `report-streak-strip`（阅读+答题连续天数、周目标与考试倒计时）保持原样；在其下方新增可打印的「月度签到日历与徽章墙」卡片，清晰区分 `金星学习日`、`基础签到日`、`未签到`。

---

## 8. 测试与验收计划

### 后端（`learning-service` + `ai-service`）
1. **`UserCheckinMigrationTest`**：H2 MySQL 模式下验证 `V25` 脚本可从 V24 平滑升级，三张表唯一键与外键约束生效；
2. **`CheckinServiceTest`**：
   - 主动签到 +5 分、重复点击幂等不双加分；
   - `MANUAL` → 达标学习动作升级金星补 +10 分（并发/重复触发仅加一次）；
   - 未手动签到直接达标 → `AUTO_STUDY` 一次 +15 分；
   - 课程阅读「已读 → 已读」不触发金星，「未读 → 已读」触发 `READING`；
   - 当日满 3 题含间隔复习/错题闭环提交触发 `QUIZ`（仅启用课程/题目），2 题不触发；
   - 全部 6 枚徽章解锁边界、`Asia/Shanghai` 跨午夜日界线、保签 `streakAtRisk`；
   - 主业务异常隔离（签到钩子抛异常不影响答题/阅读/复习主提交）；
   - 版本化 Redis 缓存读写与提交后 `bumpVersion` 生效。
3. **`CheckinControllerTest`**：学生 `200`、管理员 `403`、未登录 `401`、非法 `month` 返回 `400`。
4. **更新 [ComplianceGuardTest.java](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/backend/ai-service/src/test/java/edu/wfust/learning/ai/ComplianceGuardTest.java#L190-L255)**：迁移计数断言由 `24L` 更新为 `25L`（V25），其余安全/ACL/零 `synchronized` 断言不变。

### 前端（Vitest + UI 冒烟）
1. `useCheckinState.test.ts`：状态拉取、签到更新、`session:changed` 清空、`learning:changed` 防抖刷新；
2. `CheckinCalendarModal.test.ts`：月度翻页、一键签到、`Escape` 关闭、无补签入口；
3. 更新 `DashboardView.test.ts`、`LearningReportView.test.ts`、`AppRoleNavigation.test.ts`（验证学生显示胶囊、管理员不显示、`/experiment-run` 隐藏胶囊）；
4. 全量门禁：后端 4 模块全绿、前端 Vitest 全绿、`scan-vue-classes` `0 missing`、`!important` `0`、`npm run build` `0 error`、Playwright 双视口双主题抽检顶栏/概览签到卡/日历弹窗/报告徽章墙零溢出。

---

## 9. 工程默认决定与收官同步项
- **缓存版本化（本设计默认决定）**：采用 `slp:ver:checkin:{userId}` 版本键而非仅删当月键，确保历史月翻页不读到旧累计积分/连签/徽章。
- **独立短事务（本设计默认决定）**：实质学习金星钩子统一通过 `afterCommit` + `TransactionTemplate` 执行，避开 `hikari.maximum-pool-size: 8` 嵌套连接池风险。
- **纯内联 30 条原创贴士（本设计默认决定）**：不调用 LLM，确保签到接口毫秒级响应。
- **文档基线同步**：实施收官前统一把 `README.md` 与 `docs/` 中原“24 个 Flyway 脚本 / V24”刷新为“25 个 Flyway 脚本 / V25”。
