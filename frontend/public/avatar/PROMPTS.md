# 数字人多姿态生图与图生视频（I2V）提示词手册

本手册用于保持 AI 助教“小序”在扩展新动作、换装皮肤或制作循环动画视频时，与现有原生立绘保持高度一致的角色外观、服装结构与画风。

---

## 一、 角色基准锚点词（Identity Lock Anchor）

在任何生图（Img2Img / Character Reference）或图生视频任务中，建议始终以 [default.png](./skins/default.png)（星光原版）作为基准参考图，并携带以下角色固定特征描述：

### 英文通用锚点词（推荐用于 Flux / Midjourney / 可灵 / Runway）
> `chibi anime girl, 2-head-tall super deformed proportions, soft thick colored lineart (#4A356B), cel-shaded cute illustration, purple-to-lavender wavy long hair with twin side odango hair buns and top curved ahoge hair strand, fluffy cat ears with soft pink inner fluff, four-pointed iridescent purple-white diamond star hairpin on her left ear (viewer's right side), detached white puffy short sleeves with dark purple cuffs, dark navy-purple starry halter top with diamond chest cutout ornament, dark purple pleated mini skirt with white ruffles and dangling white star charms, fluffy purple-blue cat tail extending on the viewer's right, white ruffled ankle socks, purple Mary Jane bow shoes, clean full-body centered composition, solid flat pure white background (#FFFFFF), no shadow, no text, no watermark`

### 换肤配色替换段（生成其余 3 套皮肤时替换色彩关键词）
- **月光银白 (`moonlight`)**：`cool silver-white hair with faint icy lavender sheen, pale icy gray eyes, slate-silver starry halter dress and cat tail, clean white sleeves and socks`
- **樱花粉恋 (`sakura`)**：`pastel sakura rose-pink to peach gradient wavy hair, warm ruby-pink eyes, deep berry-rose starry dress and cat tail, clean white sleeves and socks`
- **赛博冰蓝 (`cyber`)**：`icy sky-blue to aqua cyan gradient wavy hair, bright cyan-blue eyes, deep ocean-teal starry dress and cat tail, clean white sleeves and socks`

### 通用负向提示词（Negative Prompt）
> `three arms, extra hands, extra fingers, distorted hand, mutated fingers, raised arms above head (unless cheer pose), wide open black mouth, background clutter, cast shadow, gray background, sparkles in background, text, watermark, realistic proportions, 3D render`

---

## 二、 各姿态透明立绘生图提示词（已生成资产对应配方）

> 生图提示：若用于叠加前端实时动嘴和自然眨眼，务必在提示词中声明 **`tiny closed smile lip line (NO wide open mouth)`** 与 **`flat #FFFFFF background`**。

### 1. 自然垂手待机态（`*-idle.png`）
- **适用状态**：日常静止呼吸、轻微摇摆、歪头观察、随机眨眼底层。
- **中文 Prompt**：保持参考图中 Q 版紫发猫耳少女的发型、发卡、服饰与比例完全不变。调整姿势为：双臂自然垂放在身体两侧（左手轻搭裙摆、右手自然垂下），绝不高举手臂；睁开水灵透亮的大号紫水晶色圆眼睛直视前方，带有温柔的高光与浅浅腮红；小嘴轻柔微闭成一条精致浅笑弧线（不要大张嘴）。全身居中留白，纯平纯白背景（`#FFFFFF`），无投影、无文字、无背景星星。
- **English Prompt**：`Re-pose [Identity Anchor]. Both arms lowered naturally and relaxed beside her skirt (no raised arms above head). Large open sparkling lavender-purple anime eyes with glossy highlights looking straight forward, soft rosy blush, tiny gentle closed-mouth smile curve (NO open mouth). Solid #FFFFFF background.`

### 2. 俏皮 Wink 招手态（`*-cozy.png`）
- **适用状态**：页面问候（`greeting`）、休闲招手轮换（`wave` / `sway`）、点击角色互动。
- **中文 Prompt**：保持角色全部服装发饰不变。头部向右轻歪约 8 度，左臂（画面左侧）抬起至脸颊高度做可爱张手掌招手打招呼手势，右臂自然垂于裙边；右眼保持水灵大眼，左眼俏皮闭合 Wink，嘴型为微闭的小巧猫咪 `ω` 微笑，纯平 `#FFFFFF` 背景。
- **English Prompt**：`Re-pose [Identity Anchor]. Head playfully tilted 8 degrees, left-side arm raised near cheek in an open-palm waving hello gesture, other arm lowered beside her skirt. One large sparkling purple eye open and the other eye doing a cute playful wink, rosy cheeks, tiny closed cat-smile 'w' mouth. Solid #FFFFFF background.`

### 3. 静谧合手小憩态（`*-rest.png`）
- **适用状态**：休闲闭眼打盹摇晃（`rest`），营造有生命感的学习陪伴氛围。
- **中文 Prompt**：保持角色全部外观不变。头部舒适地轻歪约 10 度，双臂在身前腰胸位置温柔轻叠交握，双眼柔顺地闭合呈现出弯弯的安详休憩睫毛（非大笑眯眼），柔和腮红与微闭淡笑唇线。纯平 `#FFFFFF` 背景，无 `Zzz` 文字。
- **English Prompt**：`Re-pose [Identity Anchor]. Head comfortably tilted ~10 degrees, both hands softly folded together in front of her waist, eyes peacefully closed in calm curving resting eyelashes, soft blush, tiny calm closed smile. Solid #FFFFFF background, no text or Zzz icons.`

### 4. 托腮思考态（`*-think.png`）
- **适用状态**：检索图谱思考（`thinking`）、等待首句语音合成（`isWaitingForFirstAudio`）、休闲思索轮换（`ponder`）。
- **中文 Prompt**：保持角色全部外观不变。头部微歪思考，一只食指轻点在下巴/下脸颊旁做出认真思索姿势，另一只手自然垂放身侧；睁开大眼微微看向斜上方，嘴型为小巧微嘟的闭合小圆唇。纯平 `#FFFFFF` 背景，不要问号贴纸。
- **English Prompt**：`Re-pose [Identity Anchor]. Head tilted thoughtfully, one index finger gently resting against her chin/cheek in a thinking pose, other arm lowered calmly at her side. Large sparkling purple eyes gazing slightly upward thoughtfully, tiny closed pout mouth. Solid #FFFFFF background, no question mark icons.`

### 5. 朗读向左指读态（`*-read-left.png`）与向右指读态（`*-read-right.png`）
- **适用状态**：语音正式起播后，人物面向正在讲解的消息卡片方向，伸出食指真手指向文字（彻底解决“三只手”穿帮）。
- **中文 Prompt（向左指读）**：保持角色全部外观与发卡位置不变。人物身体微微面向画面左侧，**仅画面左侧手臂优雅平伸向左上/正左方并明确伸出食指指向左侧文字**，另一侧手臂自然垂落身侧；**绝不要将双臂举在头顶**，总共只有两只手臂；睁大温柔专注的双眼看向左侧前方，小嘴轻闭微笑（预留动嘴空间）。纯平 `#FFFFFF` 背景。
- **English Prompt (Point Left / Swap Left↔Right for Right)**: `Re-pose [Identity Anchor]. Character slightly angled toward viewer's LEFT. Left-side arm extended gracefully outward and slightly upward with her index finger clearly pointing LEFT toward screen text; right-side arm lowered naturally beside her skirt (ONLY TWO ARMS TOTAL, never raised above head). Large bright purple eyes open looking attentively toward viewer's left, tiny closed-mouth neutral smile curve. Solid #FFFFFF background.`

### 6. 双帧动态招手第 2 帧（`*-wave-alt.png`）
- **适用状态**：与 `*-cozy.png` 按 `340ms` 节拍交替切换，形成手臂向外大幅度舒展摆动的动态招手效果（`wave` / `greeting`）。
- **中文 Prompt**：保持与 [default-cozy.png](./skins/default-cozy.png) 完全一致的发型、服饰、右侧手臂垂落与左眼 Wink 微笑。仅调整画面左侧招手手臂：手臂向外侧舒展抬高一些，张开的小手略微向外摆动形成招手摆臂的第二帧；嘴角保持轻闭的猫咪 `ω` 微笑，纯平 `#FFFFFF` 背景。
- **English Prompt**：`Re-pose [Identity Anchor], matching [default-cozy.png] as frame 2 of a 2-frame waving animation. Keep right arm lowered, playful left-eye wink, and tiny closed cat-smile 'w' mouth identical. Swing only her raised left waving arm slightly further outward and upward with open fingers tilted outward playfully. Solid #FFFFFF background.`

### 7. 娱乐听歌玩掌机态（`*-play.png`）
- **适用状态**：休闲娱乐状态（`play`），搭配前端飘动的音乐符号（`♪ ♫ ♩`）与掌机屏幕微光律动。
- **中文 Prompt**：保持参考图中 Q 版紫发猫耳少女的发型、裙装与比例完全不变。头戴贴合头部的可爱猫耳无线头戴耳机（紫色搭配柔粉点缀），双手在胸前拿着一台发出微光的星光掌上游戏机开心游玩；睁着闪亮愉悦的紫水晶大眼盯着手里的游戏机，脸颊带有愉悦红晕，嘴型为轻闭的开心小猫笑（预留叠加动嘴层空间）。全身居中，纯平 `#FFFFFF` 背景，无外溢音符贴纸。
- **English Prompt**：`Re-pose [Identity Anchor]. Wearing cute pastel purple-and-pink wireless cat-ear over-ear headphones resting comfortably over her head, holding a cute starry glowing handheld game console in both hands near chest height while playing happily. Sparkling lavender eyes looking joyfully at the console screen, cheerful blush, tiny closed happy mouth (NO external floating music notes). Solid #FFFFFF background.`

### 8. 抱云朵枕安睡态（`*-sleep.png`）
- **适用状态**：在待机连续无操作达到 `44s` 后自动切入熟睡陪伴状态（`sleep`），前端叠加飘浮的 `Zzz` 气泡；鼠标靠近、点击、拖拽或切回学习对话时立刻唤醒。
- **中文 Prompt**：保持角色全部发型、猫耳、星星发卡与服饰完全不变。站姿微微慵懒倾斜，双臂在胸前抱着一个柔软蓬松的纯白小云朵抱枕（带淡淡的柔和薰衣草蓝阴影与轻闭笑眼小脸），头轻轻靠向抱枕侧边；人物双眼安详温柔地闭合呈现出弯弯的熟睡睫毛，粉嫩红晕，嘴唇微闭安睡浅笑。全身居中，纯平 `#FFFFFF` 背景，不要画 `Zzz` 文字。
- **English Prompt**：`Re-pose [Identity Anchor]. Standing slightly leaning drowsily while cuddling a soft fluffy pastel white cloud plush pillow with both arms against her chest, head resting peacefully against the pillow top. Eyes gently and calmly closed in serene curving sleeping eyelashes, soft rosy cheeks, tiny peaceful closed mouth. Solid #FFFFFF background, NO drawn Zzz text.`

### 9. 美味吃甜品 / 下午茶态（`*-eat.png` — 独立立绘扩展配方）
> **说明**：当前前端版本通过「清亮大眼 `idle` 底图 + 动漫赛璐璐风格草莓奶油蛋糕 SVG 道具层（`[data-testid="avatar-eat-dessert"]`） + 220ms 真实张闭嘴咀嚼频谱循环（`CHEW_LIP_CYCLE`） + 飘动爱心」实时驱动进食动作；若后续希望替换为独立立绘 PNG，可使用以下提示词生成后按 `288x320` 透明抠图并覆盖清单中的 `poses.eat`。
- **中文 Prompt**：保持参考图中 Q 版紫发猫耳少女的发型、服饰、猫耳与星光发卡完全不变。一只手在胸前托着精致瓷盘，盘上是一块点缀鲜红草莓的奶油海绵小蛋糕；另一只手拿着小银叉举到嘴边开心享用甜点；嘴里轻嚼着一小口蛋糕（唇边微鼓小巧咀嚼笑意，不要黑色大张嘴），水灵紫眸幸福得微微弯起发光，双颊红扑扑透着满足感。纯平 `#FFFFFF` 背景，不要画爱心贴纸。
- **English Prompt**：`Re-pose [Identity Anchor]. Holding a dainty porcelain dessert plate with a fluffy strawberry shortcake slice in one hand near waist height, and raising a tiny silver dessert fork with a bite of cake toward her mouth with the other hand. Happy bright lavender eyes shining with delight, extra rosy satisfied blush, cute tiny chewing closed-mouth nibbling expression (NO wide open dark mouth). Solid #FFFFFF background, NO heart icons.`

---

## 三、 图生视频（I2V）动作循环提示词（供可灵 / 即梦 / Runway / Wan2.2 使用）

如果您希望将静态立绘进一步做成无缝循环短动画视频（建议生成 `3s~5s`、`24fps`、纯绿幕 `#00FF00` 或纯白背景后转带 Alpha 通道的 `.webm`），可使用以下提示词（以对应姿态 PNG 作为首帧 / 首尾相同帧）：

### 视频 1：休闲待机呼吸 + 眨眼摇尾巴循环（首帧用 `default-idle.png`）
> **Prompt**：`Static locked camera, zero camera movement. Subtle cute 2D anime idle breathing loop of the chibi cat-girl on a clean flat background: her chest and hair rise and fall gently with soft breathing, her large lavender eyes naturally blink once smoothly, cat ears twitch slightly, and her fluffy purple tail sways rhythmically side to side in a seamless loop. Keep character position, clothing, and background completely stationary.`

### 视频 2：动态招手打招呼循环（首帧用 `default-cozy.png`，尾帧可用 `default-wave-alt.png`）
> **Prompt**：`Static camera. Cute seamless 2D animation loop: the chibi cat-girl tilts her head happily and swings her raised left hand smoothly back and forth in an energetic greeting wave, cat tail wagging joyfully and twin hair buns bouncing lightly, maintaining a playful wink expression. Clean solid background, smooth cel-shaded anime motion.`

### 视频 3：娱乐听歌打掌机循环（首帧用 `default-play.png`）
> **Prompt**：`Static locked camera. Seamless 2D anime idle rhythm loop: wearing cat-ear headphones and holding her handheld console, the chibi cat-girl bobs her head gently to an upbeat music rhythm, thumbs tapping lightly on the console buttons with subtle colorful glow from the tiny screen, eyes sparkling and tail swaying cheerfully. Keep background clean and stationary.`

### 视频 4：抱云朵枕熟睡打盹循环（首帧用 `default-sleep.png`）
> **Prompt**：`Static locked camera. Slow cozy 2D anime sleeping loop: cuddling her soft white cloud pillow with eyes peacefully closed, the chibi cat-girl sways gently like slow calm breathing, shoulders rising and falling softly, cat ears drooping slightly in comfort, and tail curling slowly. Smooth dreamy motion on a solid clean background.`

### 视频 5：品尝草莓蛋糕下午茶循环（搭配吃甜品 `eat` 姿态）
> **Prompt**：`Static locked camera. Cute 2D anime dessert eating loop: holding a strawberry shortcake plate and small fork, the chibi cat-girl happily lifts a tiny bite toward her mouth and chews adorably with rosy cheeks, squinting eyes in sweet bliss, and joyful wiggling cat ears and tail. Solid flat background.`

### 视频 6：托腮思索动效（首帧用 `default-think.png`）
> **Prompt**：`Static camera. Cute 2D anime loop: the chibi cat-girl stays in her chin-touching thinking pose, blinking gently once while tilting her head curiously and swaying her tail slowly as if pondering an answer. Keep background solid and motionless.`

### 视频 7：朗读指字 + 说话神态（首帧用 `default-read-left.png` / `default-read-right.png`）
> **Prompt**：`Static camera. Seamless 2D anime talking and explaining loop: the chibi cat-girl keeps pointing her extended index finger gently up and down with small rhythmic explaining hand gestures toward the side text, blinking naturally, subtle cheerful head nods, and rhythmic animated anime mouth movements as if speaking clearly to a student. Solid clean background, no camera zoom.`

### 视频转透明通道 WebM 命令行参考（FFmpeg 去绿幕）
```bash
ffmpeg -i input_green.mp4 -vf "chromakey=0x00FF00:0.12:0.08,scale=288:320" -c:v libvpx-vp9 -pix_fmt yuva420p -b:v 450k output_alpha.webm
```
