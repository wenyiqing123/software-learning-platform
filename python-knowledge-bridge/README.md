# Software Learning Knowledge & TTS Bridge

独立内置于 `software-learning-platform/python-knowledge-bridge/` 的课程知识检索与专属音色 TTS 服务，与原 `Mecha-QA` 仓库完全隔离。

## 目录结构

- `nebula/`：NebulaGraph 课程图空间只读查询模块（`spaceId = 1` / `air_ticket`）
- `models/scoring-model/`：微调后的 `SentenceTransformer` 语义打分模型
- `openvoice_lite/` 与 `assets/voice_clone/`：OpenVoice V2 声纹克隆推理模块与专属参考音色资产
- `.venv/`：本服务独立 Python 3.11 虚拟环境

## 启动

```powershell
cd D:\develop\PythonProject\pythonallwork\毕设\software-learning-platform\python-knowledge-bridge
.\run.ps1
```

默认自动读取本目录下的 `nebula/` 与 `models/scoring-model/`，监听 `http://127.0.0.1:8999`。

## 主要接口

- `GET /health`：返回服务状态、内置模型/图模块路径及 Nebula 连接配置
- `POST /api/knowledge/retrieve`：检索知识图谱三元组并按相关性评分排序组装证据 Prompt
- `POST /api/tts/synthesize`：合成并输出锁定为 `custom-audio-clone` 专属克隆音色的 `audio/mpeg` 音频流
