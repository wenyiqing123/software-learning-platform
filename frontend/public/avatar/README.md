# AI 助教 2D 动效数字人资源说明

本目录托管 AI 助教（`/tutor`）页的无框 2D 多姿态交互数字人立绘、实时口型与眼部锚点配置以及生图/图生视频提示词手册。

## 目录结构

```text
frontend/public/avatar/
├── manifest.json             # 核心清单：声明 4 套皮肤的多姿态立绘路径、五官与指尖坐标
├── PROMPTS.md                # 多姿态生图与图生视频（I2V）完整提示词手册
├── reference-sheet.jpg       # 4 套换装皮肤全览图
├── poses-preview-sheet.jpg   # 10 大交互姿态（含休闲/招手2帧/娱乐/睡觉/思考/左右指读）展示全览图
└── skins/                    # 4 套皮肤 × 10 姿态共 40 张 288x320 透明背景 PNG
    ├── default.png / default-{idle,cozy,wave-alt,rest,play,sleep,think,read-left,read-right}.png
    ├── moonlight.png / moonlight-{idle,cozy,wave-alt,rest,play,sleep,think,read-left,read-right}.png
    ├── sakura.png / sakura-{idle,cozy,wave-alt,rest,play,sleep,think,read-left,read-right}.png
    └── cyber.png / cyber-{idle,cozy,wave-alt,rest,play,sleep,think,read-left,read-right}.png
```

## 交互与动画机制

- **多姿态休闲动作循环（10 段生活化动作编排 + 无操作自动入睡）**：待机每 `3.8s` 自动轮换 `breathe`（垂手呼吸）、`wave`（`cozy` ↔ `waveAlt` 每 `340ms` 双帧交替挥手）、`play`（戴耳机玩星光掌机 + 屏幕微光与飘动音符 `♪ ♫ ♩`）、`tilt`（歪头观察）、`eat`（草莓奶油蛋糕甜品图层 + `220ms` 真实张闭嘴咀嚼循环 `CHEW_LIP_CYCLE` + 飘动爱心）、`rest`（合手闭眼静谧小憩）、`ponder`（托腮思索）、`stretch`（伸懒腰）、`hop`（开心雀跃）与 `sway`（摇摆哼歌），并在睁眼姿态下按随机自然节律自动眨眼（含双连眨）。当连续 `44s` 无操作时自动切换到 `sleep`（抱云朵枕甜美安睡 + 飘起 `Zzz` 气泡），一旦指针靠近（接近度 `> 0.25`）、点击、拖拽或切入思考/说话/问候/开心状态即刻唤醒。
- **无穿帮朗读指字**：语音正式起播时，根据当前讲解卡片或实时流式光标 `[data-speaking-active="true"]` 相对数字人的方向自动切换 `readLeft` 或 `readRight` 专用立绘（闲置手臂自然垂放，零“第三只手”穿帮），人物微倾注视字块，并在真手食指尖位置发射跟随角度旋转的星芒指引指示。
- **有表情的多音素嘴巴动读**：依据音频频谱实时分析权重（`aa / ih / ou / ee / oh / volume`）动态切换闭口微笑弧、露齿开口、圆润嘟嘴、横展笑口与猫咪 `ω` 嘴型，并随语调重音触发轻挑眉、眼眸高光、腮红呼吸与句末微点头。
- **向后兼容**：旧版仅含单张 `imageUrl` 的第三方 `manifest.json` 会自动回退为安全基础展示与 SVG 兜底指读手势。
