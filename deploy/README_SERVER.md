# 服务器探测结论与 Docker 校园网内网部署说明

## 1. 目标服务器 `172.20.50.229` 实测诊断结论

在不修改服务器系统配置的前提下，对 `172.20.50.229`（主机名 `WIN-CH867TQ6NOC`）执行了环境与端口探测：

- **操作系统**：`Microsoft Windows Server 2016 Standard`（Version `10.0.14393`，64 位）
- **内存与磁盘**：总内存 `127.66 GB`（空闲约 `33.55 GB`）；工作区所在 `D:\SXJ` 剩余约 `30.3 GB`
- **GPU 与现有推理/微调环境**：
  - `NVIDIA Tesla T4`（15360 MiB，Driver `529.19`，CUDA `12.0`）
  - 工作区已存在免系统改动的微调与推理目录：`D:\SXJ\qwen35-finetune`（含独立 Python 3.11 + `torch==2.10.0+cu128` 虚拟环境 `envs\qwen35-finetune`、基础模型 `package\base-model` 与微调工具 `package\tools\train.py`）
- **容器与虚拟化检查（Docker 部署受阻原因）**：
  - 服务器未安装 Docker Engine 或 Docker Desktop（`C:\Program Files\Docker` 不存在，TCP `2375` 返回 EOF）
  - Windows Server 2016 不支持 WSL2，且主机上没有已创建的 Hyper-V / VirtualBox Linux 虚拟机
  - 本项目的 Docker 编排基于 Linux 容器镜像（`python:3.11-slim`、`eclipse-temurin:21-jre-jammy`、`nginx:stable-alpine`、`vesoft/nebula-*:v3.8.0`）
  - 在**严禁修改系统配置**的约束下，无法在 Windows Server 2016 上安装 Docker / Windows Containers 功能或新建虚拟网卡与 Linux 虚拟机，因此当前服务器节点**不能运行本项目 Linux Docker 容器栈**
- **校园网内网端口可达性检查**：
  - SMB (`445`) 与 WinRM (`5985`) 可从客户端正常连接
  - 客户端直连 `172.20.50.229:8998` 超时（服务器端防火墙/网络策略限制了外部主动访问 `8998` 端口，若需让校园网内网 Docker 主机调用该端口，需要有管理员权限的网络策略放行入站 TCP `8998`）

## 2. 本次在 `D:\SXJ` 的工作区落地内容

严格遵守“全部放在工作区且不修改系统配置”的要求，目标服务器上形成两块清晰目录：

1. `D:\SXJ\software-learning-platform`：完整同步最新代码、已构建的三个 Spring Boot JAR、前端构建产物 `frontend/dist`、更新后的 `deploy/` Docker 编排模板，以及第 3 章与软件工程三元组数据 `data/textbook_ch3_pptx/triples.csv`。
2. `D:\SXJ\qwen35-finetune`：保留独立隔离 Python 环境，新增边界约束增强训练集 `package/dataset-boundary-v1` 及服务器 Tesla T4 微调验证产物。

## 3. 在校园网内网 Linux Docker 主机上的部署步骤

如有一台已安装 Docker Engine 与 Docker Compose v2 的校园网内网 Linux 主机（无需公网 IP），可直接使用同步过去的 `deploy/compose.intranet.yml` 部署：

1. 复制环境模板并填写真实强口令与模型地址：
   ```bash
   cd deploy
   cp .env.intranet.example .env.intranet
   ```
   - `FRONTEND_BIND_IP=0.0.0.0`、`FRONTEND_PORT=18083`：直接向校园网内网暴露前端入口 `http://<Linux主机内网IP>:18083`。
   - `OPENAI_BASE_URL` / `OPENAI_MODEL=qwen35-base`、`RANKED_MODEL_ENABLED=false`：启用优化后的交互式图谱证据流式回答与边界提示词。
   - `NEBULA_SPACE_ID=2`、`PYTHON_KNOWLEDGE_SPACE_ID=2`：对接已导入软件工程与第 3 章三元组的图空间。

2. 先验证预打包的三个后端 JAR 已在对应 `backend/*/target/*-SNAPSHOT.jar` 路径就绪（已随本次发布同步打包），再构建并启动：
   ```bash
   docker compose --env-file .env.intranet -f compose.intranet.yml up -d --build
   ```

3. 首次启动内置 `nebula-metad` / `nebula-storaged` / `nebula-graphd` 时，需要在图数据库注册存储节点并建立 `space_id=2` 的图空间，随后导入 `data/textbook_ch3_pptx/triples.csv`：
   - 在 NebulaGraph 中执行 `ADD HOSTS "nebula-storaged":9779;`
   - 使用校园网已有的 Nebula Studio 或 Nebula Python 客户端创建 Schema（`entity(name string)`、`relation(name string, ...)`）并写入三元组。
   - 若直接复用已有外部 NebulaGraph 实例，只需将 `.env.intranet` 中的 `NEBULA_HOST`、`NEBULA_PORT`、`NEBULA_PASSWORD`、`NEBULA_SPACE_ID` 指向该实例即可。

## 4. `172.20.50.229` Tesla T4 边界约束微调与验证结果（2026-12-03）

- **数据集**：`model-training/qwen35-transfer-v1/dataset-boundary-v1`（训练集 `1416` 条、验证集 `142` 条；与 `evaluation/test-cases.jsonl` `72` 条冻结测试集重合度为 `0`；最大样本 Token 数 `978 <= 1024`）。
- **微调产出目录**：`D:\SXJ\qwen35-finetune\output\qwen35-ranked-boundary-v1\best-adapter`（基于 `qwen35-ranked-unreviewed/best-adapter` 续训 `1 epoch`，`lr=1e-4`，`gradientCheckpointing=true`，峰值显存 `4586.3 MiB`，`validationAssistantLoss=0.034263`）。
- **微调前后实测对比（`Tesla T4`）**：
  - 边界验证集精确匹配率（`7` 条）：`42.86%` (`3/7`) -> **`85.71%` (`6/7`)**
  - `INSUFFICIENT` 拒答识别率（`4` 条）：`0.0%` (`0/4`) -> **`100.0%` (`4/4`)**
  - 机票预订 `Q1–Q5` 端到端通过率：`20.0%` (`1/5`) -> **`100.0%` (`5/5`)**
  - 未见过改写 `U1–U4` 端到端通过率：`0.0%` (`0/4`) -> **`100.0%` (`4/4`)**
  - `72` 条冻结测试集回归：证据选择准确率 **`100.0%` (`72/72`)**，端到端格式与忠实度通过率 **`98.61%` (`71/72`)**，`ROUGE-L` **`0.959316`**，`BLEU-4` **`0.967335`**，`EntityRecall` **`1.0`**。
- **常驻服务恢复状态**：`172.20.50.229:8998` 已切换为 `qwen35-ranked-boundary-v1\best-adapter` 并重启恢复，`GET http://127.0.0.1:8998/health` 返回 HTTP `200`（`{"status":"UP","model":"qwen35-ranked-lora","device":"cuda:0","gpu":"Tesla T4"}`）。
