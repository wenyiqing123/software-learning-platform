# AI 助教数字人多姿态休闲与朗读指字动画设计

## 1. 设计目标与解决的核心问题
当前数字人（[TutorAvatarStage.vue](file:///d:/develop/PythonProject/pythonallwork/毕设/software-learning-platform/frontend/src/components/TutorAvatarStage.vue)）在所有状态下仅复用同一张“双手高举+眯眼笑”的静态透明立绘，导致：
1. 休闲动作仅是整图缩放或旋转晃动，缺乏垂手放松、眨眼、挥手、托腮等真正换动作的姿态表现；
2. 朗读指字时在原画举起的双手之外又叠了一段独立 SVG 机械臂，造成“长出第三只手”的视觉穿帮；
3. 面部始终眯眼大笑，缺少朗读时的专注眼神、自然眨眼与富有情绪变化的多音素嘴巴动读。

本次升级采纳 **多姿态透明立绘帧 + 前端表情口型与实时指字联动** 方案，在保持现有 `4` 套换装皮肤（`default`、`moonlight`、`sakura`、`cyber`）及轻量级 `288x320` 透明立绘规范前提下，实现：
- **7 种差异化休闲动画序列**：结合姿态切图、自然眨眼、耳朵/身体微动、猫嘴微笑与轻量气泡变化；
- **无穿帮朗读指字动画**：采用“闲置手自然放下+睁眼看字”的朗读专用底图，搭配同画风手绘 Q 版指读手臂贴图绕肩轴旋转，实时指向正在朗读的消息卡片与正文进度位置；
- **有表情的多音素嘴巴动读**：依据 `lipSyncWeights`（`aa / ih / ou / ee / oh / volume`）与句末脉冲 `sentenceEndedTick`，结合自然眨眼、挑眉/弯眼微表情、动态腮红与多态卡通口腔（闭合笑弧、露齿 `A`、圆嘟 `O/U`、横展 `I/E`、猫嘴 `ω`）同步发声。
- **完整生图与图生视频提示词**：整理沉淀至 `frontend/public/avatar/PROMPTS.md`。

## 2. 约束与不变量
- **画布尺寸与定位兼容**：全部人物立绘输出保持 `288x320 RGBA` 透明背景，统一头部重心与脚底对齐基线；保留 `TutorAvatarStage.vue` 无框悬浮、拖拽阈值（`<=5px` 点击 / `>5px` 拖拽）、边界钳制与 `prefers-reduced-motion` 支持。
- **对外接口与测试契约兼容**：保留 `AvatarState` 类型、`data-testid="tutor-avatar-stage"`、`data-testid="avatar-sprite-stage"`、`data-testid="avatar-pointing-arm"`（仅在 `isSpeaking && !isWaitingForFirstAudio` 显示）、`data-testid="avatar-animated-mouth"` 与 `manifest-loaded` 事件负载结构。
- **4 套皮肤同步支持**：`default`（星光紫）、`moonlight`（月光银白）、`sakura`（樱花粉恋）、`cyber`（赛博冰蓝）全部配置多姿态 `poses` 与对应皮肤调色的 `pointerArm` 资源；若个别外部自定义皮肤缺少扩展姿态，自动优雅回退至基础 `imageUrl`。
- **资产后处理流水线**：由 `image-generator` 基于现有 `default.png` 风格参考生成多姿态高清图片，并经 Python 脚本自动去纯色背景（Flood-fill + 软边缘去溢色）、居中等比归一化至 `288x320` RGBA、提取准确五官坐标 `[mx, my]` 与 `[ex, ey]`，再生成与原皮肤色系精准对齐的 `moonlight`、`sakura`、`cyber` 四色变体。

## 3. 备选方案对比
- **方案 A（已选）：多姿态透明立绘帧 + 前端表情口型与实时指字联动** — 体积小、60fps 无卡顿、指字角度可随页面滚动或拖拽位置动态旋转指向文本、四套皮肤统一同步。
- **方案 B：图生视频 `.webm` 透明通道片段** — 体积大、切换易卡顿/闪烁，且手臂角度固定无法实时对准动态移动的文字框。
- **方案 C：仅前端 SVG 强化** — 无法解决原画双手高举与指读手臂冲突的穿帮问题。
