# 夜间自主迭代优化台账（2026-12-27）

> 本文件记录 `/goal` 无人值守多轮自主迭代优化的每轮发现、改动点、本地 commit hash、实测门禁数据与晨间汇总报告。全程**严禁推送远程**、**0 新增 Flyway 迁移（维持 V24 / 24 脚本）**、**不修改外部 Mecha-QA 与 NebulaGraph Space 1/2**。

## 晨间汇总报告

- **执行分支与推送状态**：`master` 分支本地领先 `origin/master` **10** 个原子提交（`fd8070c`..本次台账提交），**全程未执行 `git push`**，工作区收官干净；
- **环境收尾状态**：`slp-nebula` Docker 容器已全部 `stop`（未删卷、`docker ps` 为空），`5173/8080/8081/8082/8999/8997/9669/9559/9779/7001` 共 10 个项目端口全部 `CLOSED`，临时测试账号 `163/164` 与 `frontend/` 临时截图均已清理（`RESIDUE_COUNT=0`）；Windows 系统服务（MySQL / Redis / RabbitMQ）保持原状未动。

### 本地待审提交清单（按时间顺序，未推送远程）

| # | Commit | 说明 |
|---|---|---|
| 1 | `fd8070c` | `feat(tutor)`: 助教会话搜索、Markdown 导出、默认引导提问芯片（并修复导出读取三元组/忠实度真实字段） |
| 2 | `f0e3036` | `feat(study)`: 错题本限时错题专测与掌握图谱 PNG 导出 |
| 3 | `e881dcd` | `feat(goals)`: 分账号每周连学目标、考前倒计时与近 14 天专注时长桶 |
| 4 | `5ffa351` | `feat(research)`: 管理端匿名论文实证数据包导出（MD / JSON） |
| 5 | `07163d9` | `fix(ui)`: 修复平板 `768px` 顶栏/子菜单重叠裁剪与手机 `390px` 面包屑遮挡，并静音部分视图测试告警 |
| 6 | `85e3d26` | `chore(scripts)`: 新增安全 MySQL 备份/还原脚本（`--no-tablespaces`、`.sha256` 校验、`-DryRun`、`-ConfirmRestore`） |
| 7 | `8157ac4` | `test(frontend)`: 补齐 4 个视图单测缺失路由 stub，消除高频 `VUE_ROUTER_R0004` 告警 |
| 8 | `542eb10` | `fix(security,runtime)`: 脱敏 Bridge `/health` 宿主机路径与内网地址、迁移 FastAPI `lifespan`、`ResumeSseSession` 阻塞 IO 锁由 `synchronized` 改为 `ReentrantLock` |
| 9 | `8692b4a` | `docs`: 同步 `README.md` 与 6 份核心文档到 V24 最新功能、加固与真机实测基线 |
| 10 | 本提交 | `docs(log)`: 归档本台账与晨间汇总报告 |

### 最终干净 HEAD 实测门禁汇总

| 门禁项 | 实测结果 | 状态 |
|---|---|---|
| **后端四模块（Temurin JDK `21.0.13+9`）** | **`665 / 665`**（`learning-common` `18`、`learning-service` `336`、`ai-service` `298`、`learning-gateway` `13`；`0` failures / `0` errors / `0` skipped；耗时 `1m23s`） | ✅ 通过 |
| **Python Knowledge Bridge** | **`41 / 41`**（`3.557s`，`OK`，含 `/health` 路径脱敏新断言） | ✅ 通过 |
| **前端全量 Vitest** | **`139` 文件 / `660` passed**（`167.89s`） | ✅ 通过 |
| **样式类扫描（`scan-vue-classes --check`）** | **`102` Vue 文件 / `5391` 用法 / `429` 全局类 / `0 missing classes`** | ✅ 通过 |
| **前端生产构建（`vue-tsc -b && vite build`）** | **`0 error / 0 chunk warning`**（`3.31s`） | ✅ 通过 |
| **静态与学术合规红线** | `frontend/src/` `!important` **`0` 命中**；全站 102 个 `.vue` 零 `v-html` / `<style>` 零 `#hex` / 零 `transition: all`；Flyway **`24`** 脚本（V24）；7 份核心文档与本台账违规调度算法禁词 **`0` 命中** | ✅ 通过 |
| **部署编排与仓库卫生** | `compose.server.yml` 与 `compose.intranet.yml` `config --quiet` 均退出码 **`0`**；`git diff --check` 退出码 **`0`** | ✅ 通过 |
| **多视口双主题 Playwright 巡检** | `light-1280`、`dark-768`、`light-390` × 24 条核心路由 **`72 / 72 ISSUES=0`** | ✅ 通过 |
| **真机全栈 E2E 与离线降级** | `slp-nebula` 4 容器冷启动 **`24.15s`**；`Space 3`（黑盒测试）冷检索 **`7.56s`** / 热检索 **`280ms`**；停服后诚实 HTTP **`503`**；`smoke-test.ps1` **`18 / 18 PASS`**（`2.57s`） | ✅ 通过 |

### 留待用户晨间确认 / 可选后续项

1. **审核并决定是否推送**：审阅 `git log origin/master..HEAD --oneline` 后，如需同步远端再显式执行 `git push origin master`。
2. **历史遗留测试账号（未擅自删除）**：`sys_user` 表中存在 9 条较早历史遗留的 `isolation_*` 账号（2026-11 至 2026-12 初，非本轮创建）；本轮新建的 `163/164` 已精确清理至 `0` 残留。如需清理历史行请确认后再处理。
3. **可选测试告警清理（低收益，已跳过）**：`AppRoleNavigation.test.ts` 与 `ExperimentTaskAdminView.test.ts` 仍有若干非致命路由 stub 告警，本轮为避免扰动稳定大测试文件未做修改。
4. **本地 MySQL 快照位置**：`logs/mysql-backups/software_learning-20261227-025022.sql`（`1,586,656` 字节 / `1.51 MB`，附 `.sha256` 校验文件，已在 `.gitignore` 忽略目录中）。
5. **合规提醒**：`docs/development/` 与 `docs/superpowers/` 历史规格草稿内含禁止词说明引用（非业务表述），7 份核心交付文档与业务源码均已确认为 `0` 命中。

---

## 迭代轮次记录

### 第 0 轮：落袋已验证的 B+C 改动
- 密钥扫描：`SECRET_SCAN_HITS=0`；`git diff --check` 退出码 `0`；
- 本地原子提交（未推送远程）：
  - `fd8070c` `feat(tutor): add session search, markdown conversation export, and default starter prompts`
  - `f0e3036` `feat(study): add wrong-book timed mock exam drill and mastery map PNG export`
  - `e881dcd` `feat(goals): add per-user weekly streak goal, exam countdown, and focus minutes tracker`
  - `5ffa351` `feat(research): add anonymous evidence pack export (MD/JSON) to evaluation admin`
  - `07163d9` `fix(ui): resolve tablet/mobile topbar overlap and collapsed sublist clipping, silence test router warnings`
- 基线数据：后端 `665/665`（沿用 `bd250e5` 基线，待第 4/收官轮重跑确认）、前端 Vitest `139` 文件 / `660` passed、`scan-vue-classes` `102` 文件 / `5391` 用法 / `0 missing classes`、`npm run build` `0 error / 0 chunk warning`、`dark-1280/tablet-768/mobile-390` `18/18 OVERFLOW_OK`。

### 第 1 轮：新增安全 MySQL 备份与还原脚本（commit `85e3d26`）
- 新增 `scripts/backup-mysql.ps1` 与 `scripts/restore-mysql.ps1`（对称于 NebulaGraph 的 `sync-nebula-volume-backup.ps1`）；
- 安全设计：进程级 `MYSQL_PWD` 传密码（命令行零明文）、支持 `-DryRun` 预检、`.sql` 与同名 `.sha256` 双校验、未传 `-ConfirmRestore` 拒绝覆盖写库、保留最近 `N` 份快照自动轮转（默认目录 `logs/mysql-backups/` 已在 `.gitignore`）；
- 实测发现并修复：普通应用账号下 `mysqldump` 触发 `PROCESS privilege` tablespace 警告，补齐 `--no-tablespaces` 后零报错导出（实测 `1.51 MB` / `1.04s` / SHA256 `7e4854056b69...`），`-DryRun`、拒绝无确认与篡改 hash 拦截全部通过。

### 第 2 轮：全站 72 场景多视口双主题巡检与静态卫生审计
- Playwright 巡检覆盖学生端 15 条 + 管理端 9 条核心路由 × 3 组主题/视口（`light-1280`、`dark-768`、`light-390`），实测 **`FULL_SITE_AUDIT_CHECKED=72 ISSUES=0`**（零横向溢出、零 `pageerror`）；
- 全站 102 个 `.vue` 文件静态审计：**`v-html` 0 命中**、`<style>` 硬编码 **`#hex` 0 命中**、**`transition: all` 0 命中**、**`!important` 0 命中**；
- 临时截图已清理。

### 第 3 轮：清理前端高频 `VUE_ROUTER_R0004` / `Symbol(router)` 测试告警
- 修复 `MasteryMapView.test.ts`、`StudyPlanAndReviewView.test.ts`、`AdminCourseViews.test.ts`、`MicroLessonView.test.ts` 中缺失的 `/tutor`、`/knowledge`、`/practice`、`/courses` 路由 stub 与裸 `mount`，消除原先控制台高频路由告警，定向 `4` 文件 / `30` 项单测全绿。

### 第 4 轮：后端四模块基线复核、Bridge `/health` 脱敏与 JDK 21 锁加固
- 后端四模块全量单测（Temurin JDK 21.0.13）：合计 **`665 / 665`**（`learning-common` `18`、`learning-service` `336`、`ai-service` `298`、`learning-gateway` `13`，0 failures / 0 errors / 0 skipped）；
- Redis ACL 静态审计：生产代码禁用命令 **0 命中**；Flyway 严格 **`24`** 脚本（V24）；
- 发现并修复 2 处真实安全/运行时隐患：
  1. `python-knowledge-bridge/app.py`：`GET /health` 移除宿主机绝对路径 `project_root`、`scoring_model_path` 与内部 `nebula` 地址端口，改为布尔字段 `nebulaConfigured` / `scoringModelConfigured`（核验全仓调用方仅校验 `status == 'UP'`），同时将废弃 `@app.on_event` 升级为 FastAPI `lifespan`，在 `test_app_observability.py` 新增防泄露断言（Bridge 单测 `41/41` passed）；
  2. `AgentRunController.java`：`ResumeSseSession` 全部 `synchronized` 方法内含 `emitter.send` 阻塞 IO，替换为 `ReentrantLock` 消除 JDK 21 虚拟线程 Pinning 风险（`AgentBulkheadConcurrencyTest` `qa=120/120 fanout=80/80 fastWallMs=132 heavyRejected=24/24`，`AgentRunCheckpointAndSteerTest` `4/4` passed）。

### 第 5 轮：真机全栈端到端联调、延迟采样、`503` 降级与零残留清理
- 打包新版 `ai-service-0.1.0-SNAPSHOT.jar` 并按需拉起 `slp-nebula` Docker 栈（4 容器全健康冷启动 **`24.15s`**）、新版 Bridge（`8999`）、`learning-service`（`8081`）、`ai-service`（`8082`）与 `learning-gateway`（`8080`）；
- 实测结果：
  - Bridge `GET /health` 返回 `{"status":"UP","nebulaConfigured":true,"scoringModelConfigured":true}`；
  - `Space 3`（黑盒测试）冷检索 **`7.56s`** / 热检索 **`280ms`**（返回 `6` 条三元组）；
  - 经 `gateway:8080` 运行 `scripts/smoke-test.ps1`：**`18/18 PASS`**（`2.57s`）；
  - 停止 `slp-nebula` 后 Bridge `/api/knowledge/retrieve` 诚实返回 HTTP **`503`**；
  - `GET /api/ai/dependencies` 返回配置就绪（模型 `Qwen/Qwen3.5-2B`）；
- 清理与停机：精确删除本轮创建的测试账号 `163/164`（`ROUND5_SMOKE_REMAINING=0`；9 条更早历史 `isolation_*` 账号保留供用户决定）；停止全部 4 个后台服务与 Docker 容器（不删卷），10 个项目端口全部 `CLOSED`。

### 第 6 轮：同步 7 份核心文档与最终干净 HEAD 全量门禁（commit `8692b4a`）
- 同步更新 `README.md`、`docs/api.md`、`docs/ui-design.md`、`docs/test-report.md`、`docs/功能扩展清单.md`、`docs/毕业设计工程验收报告.md`、`docs/答辩现场演示剧本与故障应急清单.md`（修正合规说明表述，确保 7 份核心文档违规调度算法禁词 **`0` 命中**）；
- 最终干净 HEAD（`8692b4a`）重跑全部硬门禁：后端 `665/665`（`1m23s`）、Python Bridge `41/41`（`3.557s`）、前端 Vitest `139` 文件 / `660` passed（`167.89s`）、`scan-vue-classes` `102` 文件 / `5391` 用法 / `0 missing classes`、`npm run build` `0 error / 0 chunk warning`（`3.31s`）、双环境 `compose ... config --quiet` 均退出码 `0`、Flyway **`24`** 脚本、截图残留 `0`。
