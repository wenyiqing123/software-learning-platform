# AI 助教数字人多姿态休闲与朗读指字动画 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 4 套数字人皮肤（`default`、`moonlight`、`sakura`、`cyber`）生成多姿态透明立绘资产与同画风指读手臂组件，重构 `TutorAvatarStage.vue` 实现丰富的多姿态休闲动画、无穿帮动态指字朗读及有表情的实时音素动嘴，并交付完整生图/图生视频提示词文档。

**Architecture:** `manifest.json` 扩展每位皮肤的 `poses`（`cheer`、`idle`、`cozy`、`think`、`read`）、`pointerArmUrl` 以及各姿态对应的面部五官锚点（`mouth`、`eyes`、`mouthMaskTone`、`armPivot`）；`TutorAvatarStage.vue` 基于当前 `avatarState`、7 段休闲动作状态机与自动眨眼/表情计时器切换对应立绘帧，在 `isActivelySpeaking` 时使用无多余举手干扰的 `read` 底图 + 独立手绘手臂 PNG 围绕肩轴动态指向 `[data-speaking-active="true"]` 正在讲解的文本位置，并通过高表现力 SVG 面部层同步驱动眨眼、弯眼笑、腮红与多音素口型。

**Tech Stack:** Vue 3 (`<script setup lang="ts">`), CSS Keyframes/Transforms, SVG Facial Rig, Vitest + `@vue/test-utils`, Python + Pillow/NumPy (alpha matting & skin palette harmonization), `image-generator` subagent.

**Spec:** `docs/superpowers/specs/2026-12-04-avatar-animations-and-prompts-design.md`

## Global Constraints

- 所有姿态立绘严格为 `288x320` 透明背景 PNG（RGBA），保持角色身份、服装、比例、头脚锚线与 `default.png` 高度一致。
- 保留 `TutorAvatarStage.vue` 现有公共 Props / Emits（向后兼容 `AvatarSkinEntry` 无 `poses` 字段的旧版 `manifest.json` 回退）。
- 保留 `data-testid` 契约：`tutor-avatar-stage`、`avatar-orb-handle`、`avatar-status-badge`、`avatar-sprite-stage`、`avatar-face-overlay`、`avatar-animated-mouth`、`avatar-pointing-arm`、`isWaitingForFirstAudio` 不提前展示指读手臂、拖拽距离 `> 5px` 与点击 `<= 5px` 判定逻辑，以及 `prefers-reduced-motion` 无障碍支持。
- 全部 4 套皮肤（`default`、`moonlight`、`sakura`、`cyber`）必须在视觉审查无穿帮与色差后写入 `frontend/public/avatar/manifest.json` 及 `TutorAvatarStage.vue` 的 `DEFAULT_MANIFEST` 回退配置。

## Review Focus

- **旧版 manifest / 缺省姿态回退**：当 `manifest.json` 缺少 `poses` 字段或某张姿态图片加载失败时，不得崩溃或显示破损图标，应无缝回退到 `fallbackImageUrl` 与 SVG 兜底手臂。
- **跨姿态五官坐标对齐**：不同姿态图头位略有差异时，嘴巴遮罩与眨眼层必须读取当前激活姿态对应的精确 `[mx, my]` 与 `[ex, ey]`，不可沿用固定硬编码点导致遮罩飘到脸颊或眼睛上。
- **朗读指字方向边界**：当数字人在聊天框左上方、右下方或页面边缘被拖拽后，指读手臂应始终面向正在朗读的 `[data-speaking-active="true"]`（优先取 `.streaming-cursor` 或可见段落中心），且角度控制在合理肩关节生理范围，不把手臂插进头部。
- **高频音素更新性能与闪烁控制**：语音驱动的嘴巴开合、眼眉动态与指字抖动仅更新轻量化 CSS 变量 / SVG 几何属性，不可在每次 rAF 触发昂贵重排；自动眨眼定时器在组件卸载和 `prefers-reduced-motion` 下安全清理。
- **皮肤切换同步**：切换皮肤时 `skinId` 对应全部姿态与指读手臂立即切换且不残留旧姿态的失败状态标志。

---

### Task 1: 生成核心多姿态立绘资产并制作四皮肤对齐透明素材

**Files:**
- Reference: `frontend/public/avatar/skins/default.png`
- Create (staging in scratch -> final assets):
  - `frontend/public/avatar/skins/{default,moonlight,sakura,cyber}-{idle,cozy,think,read}.png`
  - `frontend/public/avatar/arms/{default,moonlight,sakura,cyber}-point.png`
- Update: `frontend/public/avatar/manifest.json`

- [ ] **Step 1: 调用 `image-generator` 生成 `default` 皮肤的核心多姿态原画及独立指读手臂**
  基于 `default.png` 角色设定生成纯白/纯绿高对比均匀纯色背景的四张规范姿态图 + 一张手臂零件图：
  1. `idle`（自然放松双臂下垂轻扶裙摆、睁眼温柔微闭嘴待机）
  2. `cozy`（俏皮偏头单手轻轻招手打招呼、另一手垂下、甜美微笑）
  3. `think`（食指轻点脸颊/托腮思考、微歪头看向斜上方）
  4. `read`（朗读专用底图：双臂自然收放或一手轻捧小书于胸前，左/右侧肩位保持干净利落绝不高举双手，水灵睁眼专注看前方）
  5. `arm`（同画风Q版白灯笼袖+紫边装饰+伸出食指的Q版指读手臂细节图）
- [ ] **Step 2: 视觉核查与不合格重绘**
  用 `read_file` 逐张检视生成的原图，验证画风、服装星光元素、呆毛、猫耳、尾饰、面部结构是否与 `default.png` 一致；不达标则调整 Prompt 重新生成直到满意。
- [ ] **Step 3: 编写离线抠图、尺寸归一化与四皮肤同步脚本处理图片并测量锚点**
  在临时 scratch 脚本中用 Pillow/NumPy 实现：
  - 边界连通域去底 + 颜色去溢边（defringe）得到干净平滑透明边缘；
  - 将主体居中对齐并统一缩放填充至 `288x320` RGBA，保证与原 `default.png` 的头肩脚尺寸比例一致；
  - 提取 `moonlight`、`sakura`、`cyber` 与 `default` 在原图中的发色/服饰 HSV 色域差，对新姿态与手臂分别生成协调的高品质 4 皮肤变体并逐张抽检 `read_file` 看图确认效果极佳、肤色纯净不变暗/不变紫；
  - 使用图像查看 + 坐标探针记录每套姿态精确的 `mouth` `[mx, my]`、`eyes` `{ left: [x,y], right: [x,y] }`、`armPivot` 与 `mouthMaskTone` 采样均值。
- [ ] **Step 4: 更新 `frontend/public/avatar/manifest.json`**
  为 4 套皮肤注册 `poses`、`pointerArmUrl`、姿态坐标锚点与 `armPivot`。

### Task 2: 先行补全自动化测试（TDD）覆盖多姿态、眨眼微表情与精准指字

**Files:**
- Modify: `frontend/src/components/TutorAvatarStage.test.ts`

- [ ] **Step 1: 新增单元测试用例覆盖以下新行为**
  - 当 `avatarState === 'idle'` 时应渲染 `poses.idle` 立绘（而不是一直使用双手高举图），并在休闲轮换进入 `wave`/`ponder`/`stretch` 等不同休闲动作时切换对应姿态与姿态标记；
  - 当 `avatarState === 'thinking'` 或 `isWaitingForFirstAudio` 时应优先展示 `poses.think` 托腮思考立绘并伴随思考微表情；
  - 当 `isSpeaking && !isWaitingForFirstAudio` 时应切换至无高举双手穿帮的 `poses.read` 朗读底图，同时加载对应皮肤手绘指读手臂贴图（或测试环境回退兼容）并包含表情眨眼/挑眉响应层 `[data-testid="avatar-eye-overlay"]`；
  - 不同 `lipSyncWeights`（静音闭合、开口 `aa`、圆唇 `ou`）应驱动 `[data-testid="avatar-mouth-shape"]` 的表现态切换；
  - 旧版不含 `poses` 的精简 `manifest.json`（及已有用例）继续 100% 兼容通过。
- [ ] **Step 2: 运行测试确认新断言失败（红灯）**
  Run: `npx vitest run src/components/TutorAvatarStage.test.ts`（在 `frontend/` 目录）

### Task 3: 重构 `TutorAvatarStage.vue`（与同步 `styles-design-system.css` 如需）与 `TutorView.vue`

**Files:**
- Modify: `frontend/src/components/TutorAvatarStage.vue`
- Modify: `frontend/src/styles-design-system.css`（仅在需要新增皮肤嘴罩/眼部默认 token 时添加）
- Modify: `frontend/src/views/TutorView.vue:280-335`（若需传递/更新 `DEFAULT_MANIFEST` 或默认表情提示状态）

- [ ] **Step 1: 扩展类型与配置解析**
  在 `TutorAvatarStage.vue` 中定义 `AvatarPoseKey = 'cheer' | 'idle' | 'cozy' | 'think' | 'read'`、扩展 `AvatarSkinEntry` 支持 `poses`、`pointerArmUrl`、`poseAnchors`，同步更新 `DEFAULT_MANIFEST` 与已观测像素校准点。
- [ ] **Step 2: 构建丰富休闲动作编排与自然眨眼系统**
  扩充休闲动作序列 `IDLE_MOTION_SEQUENCE` 为 7 个有明确性格的段落（`breathe`、`blink`、`wave`、`tilt`、`sway`、`ponder`、`stretch`、`hop` 等组合），映射各自最匹配的底图姿态；添加随机自然眨眼计时器与靠近星光/弯眼切换，且在 `prefers-reduced-motion` 和组件卸载时完全清理。
- [ ] **Step 3: 实现无穿帮真实指读手臂与身体朝向跟随**
  `isActivelySpeaking` 时底图切换至 `poses.read`，手绘 Q 版手臂图 `<img class="avatar-arm-sprite">`（带 SVG 兜底）绕实际肩关节 `armPivot` 定位并随 `pointSide` 与 `pointAngleDeg` 平滑旋转指读；`updateReadingPointDirection()` 优先瞄准 `[data-speaking-active="true"]` 内 `.streaming-cursor` 或可见文本焦点块，同时给予人物轻微自然朝向斜视感。
- [ ] **Step 4: 升级“有表情的嘴巴动读”面部复合层**
  - 按当前实际显示的姿态图获取对应 `mouth` 与 `eyes` 锚点及皮肤遮罩色；
  - 添加眼部/眉部动态叠加层：自然眨眼上眼睑弧线、讲到重点/高音量时的微挑眉与开心弯眼笑弧线、思考看斜上方神态；
  - 升级实时多音素口腔 SVG：柔和自然渐变底罩 + 静音微笑弧 / 开心露白齿+粉舌 `A` 口型 / 圆润 `O/U` 嘟嘴 / 横展微笑 `I/E` 口型 / 互动猫嘴 `ω`。
- [ ] **Step 5: 运行单元测试验证全部用例通过（绿灯）**
  Run: `npx vitest run src/components/TutorAvatarStage.test.ts`

### Task 4: 撰写提示词手册、升级全量验证与打包校验

**Files:**
- Create: `frontend/public/avatar/PROMPTS.md`
- Update: `frontend/public/avatar/README.md`

- [ ] **Step 1: 编写 `frontend/public/avatar/PROMPTS.md`**
  整理角色锁定提示词（中英文正反向）、4 套皮肤换色说明、各姿态生图提示词、以及面向可灵 / 即梦 / Runway / Wan2.2 的图生视频（I2V）提示词模板（含休闲眨眼呼吸、招手摇尾巴、托腮思考、专注指字讲解说话循环）。
- [ ] **Step 2: 同步更新 `frontend/public/avatar/README.md`** 反映新的 `poses` 与 `arms` 目录结构和多姿态交互说明。
- [ ] **Step 3: 运行前端全套测试与 TypeScript + Vite 构建验收**
  Run: `npm test` 与 `npm run build`（在 `frontend/` 目录下），确保零 TypeScript 错误、全部测试通过且 `frontend/dist/avatar/` 包含全部新生成图片资产！
- [ ] **Step 4:（可选询问或确认）提示用户新产物已生成并询问是否需要同步更新部署至学校服务器 Docker 容器**。
