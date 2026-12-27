# EBook Agent 服务

`ebook-agent` 是 EBookStore 的 Python FastAPI 服务，默认监听 `http://127.0.0.1:8000`（容器内监听 `0.0.0.0:8000`），同时承担两项职责：

1. **统一客服助手**：在同一对话中融合 Function Calling（实时库存、模拟竞品比价）与 RAG + ReAct（门店政策检索与推演），会话按用户保存在本地 SQLite。
2. **文本实时向量化服务**：提供 OpenAI 兼容的 `POST /v1/embeddings` 与 `GET /v1/embeddings/health`，使用本地 `BAAI/bge-small-zh-v1.5` 输出 512 维归一化稠密向量，供书城 Milvus 语义搜书与政策 RAG 共用。

## 启停

```bash
# 项目根目录
./run-all.sh --agent
./stop-all.sh --agent
```

日志输出至根目录 `.logs/ai-server.log`。

## 配置

复制 `.env.example` 为 `.env` 后配置 `LLM_BASE_URL`、`LLM_API_KEY`、`LLM_MODEL`（未配置密钥时自动使用内置离线规则替身模型）。管理员也可在书城 **“系统运维 → 服务总览”** 中直接测试并热更新配置，更新会实时生效并写回 `.env`。

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `HOST` / `PORT` | `127.0.0.1` / `8000` | 监听地址与端口 |
| `BOOKSTORE_API_BASE` | `http://127.0.0.1:8080` | 书城后端地址（用于校验 JWT 和读取实时书目） |
| `LLM_BASE_URL` | `https://api.openai.com/v1` | OpenAI 兼容接口根路径 |
| `LLM_MODEL` | `gpt-4o-mini` | 模型名称 |
| `LLM_API_KEY` | 空 | 模型 API 密钥（为空时切换离线规则模式） |
| `EMBEDDING_MODE` | `local` | 向量化模式 |
| `EMBEDDING_LOCAL_MODEL` | `BAAI/bge-small-zh-v1.5` | 本地 512 维中文语义模型 |
| `ASSISTANT_SESSION_DB` | `.local-data/assistant/sessions.sqlite3` | 会话持久化 SQLite 路径 |

## 模块结构

| 路径 | 职责 |
|---|---|
| `backend/server.py` | FastAPI 入口、JWT 校验、会话 SSE、管理配置与向量化接口 |
| `backend/config.py` | 配置加载、脱敏、运行期热更新与 `.env` 持久化 |
| `backend/llm.py` | OpenAI 兼容客户端（含标准库回退）与离线替身模型 |
| `backend/catalog.py` | 转发用户 JWT 读取书城实时书目与库存 |
| `backend/tools.py` | `check_inventory` 与模拟 `get_competitor_price` 工具 |
| `backend/assistant/` | 统一 Agent 循环、工具注册、提示词与 SQLite 会话存储 |
| `backend/guide/` | 政策语料切分、BGE Embedding、向量索引与 RAG 检索 |

## 主要接口

| 方法与路径 | 鉴权 | 说明 |
|---|---|---|
| `GET /api/assistant/health` | 匿名 | Agent 模式、工具列表与 Embedding 状态摘要 |
| `GET /api/assistant/tools` | 匿名 | 四个 Function Calling Schema |
| `POST /api/assistant/chat` | Bearer JWT | 一次性同步问答接口 |
| `GET / POST /api/assistant/sessions` | Bearer JWT | 会话列表与新建 |
| `GET /api/assistant/sessions/{id}` | Bearer JWT | 会话历史与执行步骤 |
| `POST /api/assistant/sessions/{id}/messages` | Bearer JWT | 提交问题并启动后台任务（HTTP `202`） |
| `GET /api/assistant/sessions/{id}/events` | Bearer JWT | SSE 实时进度事件流 |
| `GET / PUT /api/assistant/admin/llm-config` | 管理员 JWT | 读取脱敏 LLM 配置 / 热更新并写回 `.env` |
| `POST /api/assistant/admin/llm-config/test` | 管理员 JWT | 测试 LLM API 连通性 |
| `GET /v1/embeddings/health` | 匿名 | 向量模型状态（`?probe=true` 执行真实推理测延迟） |
| `POST /v1/embeddings` | 匿名（内网） | 生成 512 维归一化稠密向量 |

## 测试

```bash
.venv/bin/python -m pytest backend/tests -q
```
