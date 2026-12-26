# NebulaGraph 原生卷秒开改造、一键启停脚本适配与新学生破冰沙箱设计规范

**日期**：2026-12-27  
**范围**：阶段一（方向四前半：NebulaGraph Docker 原生 Linux 命名卷无损秒开改造 + `一键启动学习平台.bat` / `一键停止学习平台.bat` 双栈适配 + 卷快照备份恢复脚本）与阶段二（方向五：`DashboardView` 新学生 30 秒选课首测破冰引导卡 + `seed-demo-persona.ps1` 幂等立体学情沙箱工具）。严格维持 0 新增 Flyway 迁移（24 个脚本 / V24）。

## 1. 背景与目标

1. **NebulaGraph Windows 绑定挂载冷启动过慢（224s~284s）**：
   - 原启动链路直接复用 `%APPDATA%\nebulagraph-desktop\.nebulagraph-desktop\docker-compose.yml`，将 `meta`（113 个文件 / 29.15 MB）与 `storage`（278 个文件 / 84.18 MB，含 `air_ticket`、`textbook_ch3_pptx`、`multi_subject_kg` 共 30 个 Raft 分片）通过 WSL2 9P 协议挂载在 Windows NTFS 目录上，导致 `storaged` 每次冷启动分片预热耗时长达 4~5 分钟，且健康检查间隔 `30s` 进一步拉长等待。
   - 迁入 Docker 原生 Linux `ext4` 命名卷后，保持服务名（`metad`、`storaged`、`graphd`、`studio`）与端口（`9559`、`9779`、`9669`、`7001`）完全不变，实现零业务代码改动、3 个图空间 100% 无损保留、冷启动降至 **10 秒级**。
2. **新学生账号首屏 `0%` 冷清感与复杂学情联调成本高**：
   - 全新注册学生首次进入 `/dashboard` 时，累计答题、掌握保持轮巡、近七天柱状图与能力雷达图全为空/零态，缺少明确的破冰第一步；
   - 开发联调或答辩演示需要快速构造或清理包含“跨学科掌握梯度 + 14 天半衰期遗忘预警 + 待变式消错错题 + 今日计划 + 教师答疑”的立体真实学情账号。

## 2. 红线与安全约束

- **图空间绝对无损与原目录只读保护**：迁移克隆时必须先优雅 `stop` 旧容器确保 RocksDB WAL/SST 落盘一致，再以只读（`:ro`）挂载原 `%APPDATA%\nebulagraph-desktop\.nebulagraph-desktop` 目录复制数据到 Linux 命名卷 `slp_nebula_meta` / `slp_nebula_storage`；严禁修改原桌面端配置文件或删除原目录数据；全程复用本机已有镜像 `vesoft/nebula-storaged:v3.8.0` 执行卷拷贝，零外网镜像拉取依赖。
- **双栈平滑切换与安全停机**：`一键启动学习平台.bat` 默认使用原生卷编排 `deploy/compose.nebula.local.yml`（项目名 `slp-nebula`），支持 `-UseLegacyNebula` 一键切回旧桌面端绑定卷（自动先停对侧容器防端口冲突）；`一键停止学习平台.bat` 自动检测并按 `studio -> graphd -> storaged -> metad` 逆序安全停止两套栈中任意运行态容器。
- **零数据库结构变更与样式红线**：维持 `db/migration` 24 个脚本不变；前端新增组件 `.vue <style>` 严格 `0 #hex`、`0 !important`、`0 transition: all`，字号严格遵循离散像素阶梯。

## 3. 阶段一详细设计（NebulaGraph 原生卷 + 启停脚本）

### 3.1 `deploy/compose.nebula.local.yml`
- 定义 `metad`（`vesoft/nebula-metad:v3.8.0`）、`storaged`（`vesoft/nebula-storaged:v3.8.0`）、`graphd`（`vesoft/nebula-graphd:v3.8.0`）、`studio`（`vesoft/nebula-graph-studio:v3.10.0`）及按需激活器 `storage-activator`（`profiles: ["init"]`）；
- 保持内部主机名 `metad:9559` 与 `storaged:9779` 与原 Raft 元数据 100% 一致，无需重注册 Storage Host；
- 声明固定外部/命名卷 `slp_nebula_meta`（`name: slp_nebula_meta`）与 `slp_nebula_storage`（`name: slp_nebula_storage`）；
- 将健康检查参数优化为 `interval: 5s`、`timeout: 5s`、`retries: 12`、`start_period: 5s`。

### 3.2 `scripts/sync-nebula-volume-backup.ps1`
- 支持 4 种操作模式（`-Action SeedFromDesktop | ExportSnapshot | ImportSnapshot | Status`）：
  - `SeedFromDesktop`：校验 `slp_nebula_meta` / `slp_nebula_storage` 是否已含 `nebula` 数据目录；若未初始化（或传 `-Force`），先确认容器已停止，再用本机 `vesoft/nebula-storaged:v3.8.0`（`--entrypoint sh`）从只读挂载的原目录完整 `cp -a` 克隆全部 3 个图空间数据；
  - `ExportSnapshot` / `ImportSnapshot`：支持将命名卷打包导出为 `logs/nebula-backups/nebula-volumes-<timestamp>.tar.gz` 或从快照包一键恢复，规避 Docker Desktop 重置丢失增量图谱的风险。

### 3.3 `一键启动学习平台.bat` 与 `一键停止学习平台.bat` 升级
- `一键启动学习平台.bat`：
  - 新增可选开关 `-UseLegacyNebula`；
  - 默认高速模式下：若检测到旧 `nebulagraph-desktop` 容器正在运行，先按逆序优雅 `stop` 释放端口并刷盘 → 调用 `sync-nebula-volume-backup.ps1 -Action SeedFromDesktop` 确保命名卷已就绪 → 执行 `docker compose -p slp-nebula -f deploy/compose.nebula.local.yml up -d metad storaged graphd studio` 并轮询 `running healthy`（打印精确就绪耗时） → 继续执行 `Check-Bridge` 真实三元组检索校验。
- `一键停止学习平台.bat`：
  - `Stop-NebulaGraph` 依次检查 `slp-nebula`（`deploy/compose.nebula.local.yml`）与旧 `nebulagraph-desktop` 两套 Compose 栈，对运行中的容器按 `storage-activator -> studio -> graphd -> storaged -> metad` 逆序 `stop`，保留全部命名卷与原磁盘目录。

## 4. 阶段二详细设计（新学生破冰引导卡 + 立体学情沙箱）

### 4.1 `DashboardOnboardingCard.vue` 与 `DashboardView.vue`
- **展示条件**：仅当 `!loading && !error && overview && overview.completed === 0 && !onboardingDismissed` 时在 `DashboardView.vue` 统计区下方渲染 `data-testid="dashboard-onboarding-card"`（已有答题记录的学生不显示，零视觉干扰）。
- **三步轻量闭环**：
  1. **选定首门主力课程**：调用 `learningApi.courses()`（缺失时从 `points` 聚合回退）渲染课程胶囊，点击即写入 `rememberLearningContext` 并拉取该课程前 3 道定级真题（`learningApi.questions(undefined, courseId)`）；
  2. **3 道真题即时破冰定级**：页内直接作答并调用 `learningApi.submitAnswer(questionId, answer)` 服务端真实判分；每答完一题即触发 `learning:changed` 让概览统计、保持度与雷达图实时点亮（为了避免答完第 1 题 `overview.completed > 0` 导致引导卡半途闪退，只要当次破冰流程处于进行中 `inProgressSession = true`，保持卡片驻留直到 3 题完成或用户点击“完成破冰 / 进入课程阅读”）；
  3. **一键生成 15 分钟今日计划**：破冰完成后支持点击 `data-testid="onboarding-generate-plan"` 调用 `learningApi.generateStudyPlan(15)` 并跳转 `/study-plan` 或 `/courses`。
- **按账号收起隔离**：点击 `data-testid="onboarding-dismiss"` 将收起状态写入 `localStorage['slp:onboarding-dismissed:' + userId]`，监听 `session:changed` 重新计算当前账号收起态。

### 4.2 `scripts/seed-demo-persona.ps1`
- 支持 `-Action Seed`（默认幂等创建/重置）与 `-Action Clean`（彻底删除沙箱账号全部关联记录），默认账号 `demo_learner`（密码 `Demo123456!`，显示名 `林知序（演示学情）`）；
- 通过网关真实业务接口完成注册/登录、多课程真题正误提交、今日学习计划生成、学习笔记与收藏创建，并仅针对 `demo_learner` 的 `user_id` 回拨部分 `knowledge_mastery.last_practiced_at`（构造 14 天半衰期 `DUE` 与 8 天 `FADING` 真实衰减梯度）及插入一条教师已答复与一条待答复工单，使概览页、掌握图谱、薄弱知识边、错题本、每日计划与学习报告开箱呈现完整立体数据。
