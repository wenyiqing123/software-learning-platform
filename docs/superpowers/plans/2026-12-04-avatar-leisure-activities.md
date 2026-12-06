# 数字人动态生活化休闲动作 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 为 4 套皮肤补齐 `waveAlt`、`play`、`eat`、`sleep` 四组生活化休闲立绘，在 `avatarRig.ts` 与 `TutorAvatarStage.vue` 实现双帧动态招手、音符娱乐、咀嚼动嘴吃点心与长闲置自动睡觉（含 `Zzz` 气泡与一键唤醒），并更新提示词手册与完整单测构建验证。

**Architecture:** `AvatarPoseKey` 扩展 `waveAlt | play | eat | sleep`；`IdleMotionKind` 扩展 `play | eat | sleep`；`TutorAvatarStage.vue` 维护闲置持续计时器（约 `44s` 无互动自动转入 `sleep`）、招手双帧摆臂节拍（每 `340ms` 在 `cozy`/`waveAlt` 切换）以及吃饭咀嚼唇动包络，配合纯 CSS 令牌化微光粒子（`♪`/`♥`/`Zzz`）呈现。

**Tech Stack:** Vue 3, TypeScript, CSS Token Animations, Vitest + `@vue/test-utils`, Python (Pillow/NumPy/SciPy), `image-generator` subagent.

**Spec:** `docs/superpowers/specs/2026-12-04-avatar-leisure-activities-design.md`

## Global Constraints
- 全部新立绘严格对齐 `288x320 RGBA` 无白边、头脚统一尺度，并在深浅背景下均无杂白空洞。
- 严格遵循 `design-system-contract.test.ts`：`TutorAvatarStage.vue <style>` 内禁止 hex 字面量、所有模板类必须对应实际 CSS 规则。
- 保留原有全部对外 Props/Emits、旧版 `manifest.json` 兜底及所有已有测试用例。

## Review Focus
- **双帧招手稳定性**：非 `wave` 状态或 `prefers-reduced-motion` 时，双帧计时器不运行且不残留在半摆动状态。
- **长闲置睡眠唤醒即时性**：在 `sleep` 态下收到鼠标靠近（`cursorProximity > 0.25`）、点击/拖拽、发送问题 (`thinking`) 或开始朗读 (`speaking`) 时，必须立即清除睡意并唤醒回到活跃态，无滞后延迟。
- **咀嚼嘴型与原画协调**：在 `eat` 态激活咀嚼时，嘴巴遮罩与开合半径不能溢出下巴或盖到捧着的甜点。
- **四皮肤调色保真**：`eat` 中的草莓红/奶油白、`play` 中的掌机屏幕光点与 `sleep` 中的星月抱枕需注意保留温暖点缀色彩，避免被粗暴转色破坏。

---

### Task 1: 生成 4 组生活化新姿态原画并完成抠图与四皮肤适配
- [ ] **Step 1**: 并行调用 `image-generator` 生成 `default` 的 `wave-alt`、`play`、`eat`、`sleep` 高清纯白底原图。
- [ ] **Step 2**: 视觉查看并复审画风一致性、手部道具与嘴眼位置；若出现手部多指、背景杂物或风格漂移则立即重绘。
- [ ] **Step 3**: 经 Python Floodfill + 去白缝 + 288x320 归一化 + 四皮肤色域迁移（保护草莓甜点与暖肤）生成 16 张透明 PNG，通过黑暗底图+网格标尺视觉校准 `mouth`/`leftEye`/`rightEye` 锚点，并更新 `frontend/public/avatar/manifest.json`。

### Task 2: TDD 先行补写动态休闲与睡眠唤醒测试用例
- [ ] **Step 1**: 在 `TutorAvatarStage.test.ts` 添加测试：
  - 验证 `wave` 休闲态会驱动双帧交替（`default-cozy.png` <-> `default-wave-alt.png`）；
  - 验证 `eat` 与 `play` 状态展示专属立绘及对应咀嚼唇动（`data-mouth-viseme` 随节拍变化）与道具气泡特效层（`[data-testid="avatar-leisure-fx"]`）；
  - 验证持续闲置达阈值（`~44s`）自动切入 `sleep` 姿态与 `Zzz` 气泡，并在鼠标移近互动或转为 `thinking`/`speaking` 时立即唤醒退出 `sleep`。
- [ ] **Step 2**: 运行测试确认红灯（FAIL）。

### Task 3: 实现动态休闲状态机、双帧招手、咀嚼唇动、娱乐与睡眠特效
- [ ] **Step 1**: 更新 `frontend/src/domain/avatarRig.ts` 支持新姿态清单、动作池、咀嚼包络曲线函数及配套锚点。
- [ ] **Step 2**: 更新 `frontend/src/styles-design-system.css` 补充生活化粒子配色 tokens（`--avatar-fx-music` / `--avatar-fx-heart` / `--avatar-fx-sleep`）。
- [ ] **Step 3**: 更新 `frontend/src/components/TutorAvatarStage.vue` 加入闲置长眠定时器与瞬时唤醒、双帧招手节拍器、咀嚼唇动引擎与可爱粒子层（`♪ ♫`、`♥`、`Zzz`），更新休闲冒泡提示（可选轻量温情气泡）。
- [ ] **Step 4**: 运行 `TutorAvatarStage.test.ts` 与 `design-system-contract.test.ts` 验证全部绿灯（PASS）。

### Task 4: 更新预览图、提示词手册与全量构建回归测试
- [ ] **Step 1**: 更新 `frontend/public/avatar/poses-preview-sheet.jpg`、`PROMPTS.md`、`README.md` 纳入新增 4 大生活化姿态及对应生图/生视频配方。
- [ ] **Step 2**: 运行完整前端单元测试 `npx vitest run --maxWorkers=4` 与 `npm run build` 验证 0 错误及 `dist/avatar/skins/` 产出全部 44 张图。
