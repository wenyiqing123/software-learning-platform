# NebulaGraph 原生卷秒开改造与新学生破冰沙箱 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将本地 NebulaGraph 无损切换至 Docker 原生 Linux 命名卷实现 10 秒级秒开（同步适配一键启动/关闭脚本与快照备份），并为 `0` 记录新学生补齐概览页 30 秒选课定级破冰引导卡与幂等立体学情沙箱脚本。

**Architecture:** 阶段一采用独立 `deploy/compose.nebula.local.yml`（项目名 `slp-nebula`）挂载 `slp_nebula_meta` / `slp_nebula_storage` Linux 命名卷，利用本机已有 `vesoft/nebula-storaged:v3.8.0` 镜像从只读挂载的原桌面端目录无损克隆全部 3 个图空间分片，升级一键启动/关闭脚本实现双栈兼容。阶段二在前端 `DashboardView.vue` 按 `overview.completed === 0` 条件挂载 `DashboardOnboardingCard.vue`，并编写 `scripts/seed-demo-persona.ps1` 提供幂等演示学情构造与一键无痕清理。

**Tech Stack:** Docker Compose v2, PowerShell 5.1 / Windows Batch, Vue 3 + TypeScript, Vitest, Playwright, MySQL 8.

**Spec:** `docs/superpowers/specs/2026-12-27-nebula-fast-volume-and-onboarding-design.md`

## Global Constraints

- 严禁修改或删除 `%APPDATA%\nebulagraph-desktop\.nebulagraph-desktop` 原配置文件与原数据目录（克隆时强制 `:ro` 只读挂载）；严禁损坏 `Space 1 (air_ticket)`、`Space 2 (textbook_ch3_pptx)` 与 `Space 3 (multi_subject_kg)`。
- 严格保持 `0` 新增 Flyway 迁移（`db/migration` 维持 `24` 个 `.sql` 文件）；零后端 Java 代码侵入。
- `.vue <style>` 严格 `0` 个 `#hex`、`0` 个 `!important`、`0` 个 `transition: all`；字号严格使用离散像素阶梯。
- 卷初始化与备份脚本仅使用本机已缓存镜像 `vesoft/nebula-storaged:v3.8.0`（`--entrypoint sh`），零外网镜像拉取依赖。

## Review Focus

1. 新学生在 `DashboardOnboardingCard` 答对第 1 道破冰题触发 `learning:changed` 后，`overview.completed` 从 `0` 变为 `1`，此时破冰卡必须因 `hasStartedSession === true` 保持展开直至完成 3 题或主动关闭，绝不能答完第 1 题就瞬间消失打断第 2、3 题作答。
2. 已有学习记录的老学生（`overview.completed > 0`）进入 `/dashboard` 时，破冰卡不得渲染且不得额外发起 `/api/courses` 或 `/api/quizzes` 请求，保持既有单测与首屏零额外请求。
3. 账号 A 点击“稍后再测”收起破冰卡后，触发 `session:changed` 切换到全新账号 B（`completed === 0`）时，账号 B 必须正常看到破冰引导卡（按 `userId` 分键存储收起状态）。
4. 从旧版 `nebulagraph-desktop` 切换到 `slp-nebula` 原生卷前，若旧容器仍在运行，必须先完整 `stop` 旧栈再执行卷拷贝与新栈启动，防止 RocksDB `LOCK` 文件不一致或 `9669/9779/9559/7001` 端口占用冲突。
5. `一键停止学习平台.bat` 执行后，`slp-nebula` 与 `nebulagraph-desktop` 两套栈均无残留运行态容器，且再次运行 `一键启动学习平台.bat` 可在 15 秒级恢复 NebulaGraph 健康并通过 `check-knowledge-ready.ps1` 真实三元组检索。

---

### Task 1: NebulaGraph 原生卷编排与快照同步脚本（`deploy/compose.nebula.local.yml` + `scripts/sync-nebula-volume-backup.ps1`）

**Files:**
- Create: `deploy/compose.nebula.local.yml`
- Create: `scripts/sync-nebula-volume-backup.ps1`

**Interfaces:**
- Produces:
  - Compose stack `deploy/compose.nebula.local.yml` (project `slp-nebula`, volumes `slp_nebula_meta` & `slp_nebula_storage`, services `metad`, `storaged`, `graphd`, `studio`)
  - `scripts/sync-nebula-volume-backup.ps1 -Action SeedFromDesktop | ExportSnapshot | ImportSnapshot | Status`

- [ ] **Step 1: Create `deploy/compose.nebula.local.yml` and validate with `docker compose config --quiet`**
- [ ] **Step 2: Create `scripts/sync-nebula-volume-backup.ps1` using locally cached `vesoft/nebula-storaged:v3.8.0` (`--entrypoint sh`) and `:ro` source mounts**
- [ ] **Step 3: Verify `scripts/sync-nebula-volume-backup.ps1 -Action Status` runs cleanly**

---

### Task 2: 一键启动/一键关闭脚本双栈适配与真实冷停秒开实测

**Files:**
- Modify: `../本地项目脚本/一键启动学习平台.bat`
- Modify: `../本地项目脚本/一键停止学习平台.bat`
- Modify: `../本地项目脚本/一键启动说明.md`

**Interfaces:**
- Consumes: `deploy/compose.nebula.local.yml` and `scripts/sync-nebula-volume-backup.ps1` from Task 1.
- Produces:
  - `一键启动学习平台.bat` supporting default fast Linux named volumes (`slp-nebula`) + `-UseLegacyNebula` fallback + elapsed startup timing output
  - `一键停止学习平台.bat` stopping both `slp-nebula` and legacy `nebulagraph-desktop` containers safely in reverse dependency order.

- [ ] **Step 1: Upgrade `一键启动学习平台.bat`, `一键停止学习平台.bat`, and `一键启动说明.md`**
- [ ] **Step 2: Execute live migration (graceful stop of legacy Nebula -> read-only seed into `slp_nebula_*` -> start `slp-nebula`), then test a full cold stop + cold start cycle of `slp-nebula` and record exact elapsed seconds**
- [ ] **Step 3: Verify `SHOW SPACES; SHOW HOSTS;` shows all 30 partitions (`air_ticket`, `textbook_ch3_pptx`, `multi_subject_kg`) `ONLINE` and `scripts/check-knowledge-ready.ps1` passes real Space 3 retrieval**

---

### Task 3: 新学生冷启动 30 秒选课首测破冰引导卡（`DashboardOnboardingCard.vue` + `DashboardView.vue`）

**Files:**
- Create: `frontend/src/components/DashboardOnboardingCard.vue`
- Modify: `frontend/src/views/DashboardView.vue`
- Modify: `frontend/src/views/DashboardView.test.ts`

**Interfaces:**
- Consumes: `learningApi.courses`, `learningApi.questions`, `learningApi.submitAnswer`, `learningApi.generateStudyPlan`, `rememberLearningContext`
- Produces: `<DashboardOnboardingCard>` rendered in `DashboardView.vue` when `overview.completed === 0` (or while an onboarding quiz session is actively in progress).

- [ ] **Step 1: Write RED unit tests in `DashboardView.test.ts` covering `completed === 0` onboarding course selection + 3-question grading + mid-session persistence after first answer + per-user dismissal + `completed > 0` zero-fetch suppression**
- [ ] **Step 2: Run `npx vitest run src/views/DashboardView.test.ts --maxWorkers=1` to confirm RED failure**
- [ ] **Step 3: Implement `DashboardOnboardingCard.vue` and integrate into `DashboardView.vue` (`0 #hex`, `0 !important`, `0 transition: all`)**
- [ ] **Step 4: Re-run `npx vitest run src/views/DashboardView.test.ts --maxWorkers=1` to verify GREEN**

---

### Task 4: 多角色“立体学情沙箱”幂等脚本与全栈终检门禁

**Files:**
- Create: `scripts/seed-demo-persona.ps1`

**Interfaces:**
- Produces: `scripts/seed-demo-persona.ps1 -Action Seed | Clean` for dedicated `demo_learner` persona.

- [ ] **Step 1: Create `scripts/seed-demo-persona.ps1` supporting idempotent `-Action Seed` and zero-residue `-Action Clean`**
- [ ] **Step 2: Run `-Action Seed` twice against live local stack to verify idempotency and rich persona metrics, then run `-Action Clean` and verify `0` residue in MySQL**
- [ ] **Step 3: Run full-stack verification gates (`scan-vue-classes --check`, `npx vitest run --maxWorkers=2`, `npm run build`, dual-viewport Playwright E2E check of cold-start onboarding card, `docker compose config --quiet` on all 3 compose files, and `git diff --check`)**
