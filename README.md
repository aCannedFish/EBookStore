# EBookStore

基于微服务与多模持久化架构的全栈电子书城应用，集成了图书检索、AI 语义搜书、社交图谱推荐、文档型嵌套书评、异步订单流水线、Apache Camel Saga 分布式事务、Redis 缓存与限流、统一 AI 客服助手，以及一体化系统运维工作台。

## 架构概览

```mermaid
flowchart LR
  User["浏览器 / 客户端"] --> FE["ebook-frontend<br/>React 18 + Vite / Nginx (:5173)"]
  FE -->|/api, /v3/api-docs, /swagger-ui| BE["ebook-backend<br/>Spring Boot 3 + Java 21 (:8080)"]
  FE -->|/assistant-api| AG["ebook-agent<br/>FastAPI + Python (:8000)"]
  BE -->|内部 RPC /internal/orders| ORD["ebook-orders<br/>Camel Saga 订单中心 (:8081)"]
  ORD -->|库存预留/释放/确认| BE
  BE -->|内部 RPC /internal/reviews| REV["ebook-reviews<br/>评价中心 (:8082)"]
  BE -->|内部 RPC /internal/recommend| REC["ebook-recommend<br/>推荐中心 (:8083)"]
  BE -->|order-events| KAFKA["Kafka (:9092)"]
  KAFKA -->|消费建单| BE
  BE --> MYSQL["MySQL ebook_backend (:3307)"]
  ORD --> MYSQL_O["MySQL ebook_orders (:3307)"]
  BE --> REDIS["Redis (:6379)"]
  REV --> MONGO["MongoDB ebook_reviews (:27017)"]
  REC --> NEO4J["Neo4j (:7474 / :7687)"]
  BE --> MILVUS["Milvus book_vectors (:19530)"]
  BE -->|/v1/embeddings| AG
  AG -->|JWT 校验与实时书目| BE
```

## 核心功能

- **图书浏览与管理**：分类/关键词/拼音/价格区间筛选、服务端分页与多维排序、管理员上下架与库存维护。
- **AI 语义搜书**：基于 `BAAI/bge-small-zh-v1.5`（512 维 L2 归一化向量）与 Milvus（`HNSW` + `COSINE`）实现自然语言找书与分类/价格标量过滤。
- **社交图谱推荐（`ebook-recommend`）**：独立图谱微服务基于 Neo4j（`FRIEND_OF` / `PURCHASED`）实现 1～2 度好友在读推荐（路径去重、已购过滤、按人数降序与最小度数升序）；用户可在个人中心维护书友圈，新注册账号与订单自动实时同步至图谱。
- **读者评价与聚合（`ebook-reviews`）**：独立评价微服务基于 MongoDB 嵌套文档存储评价与回复，使用 `$match` + `$facet`（`$group` + `$unwind`）并行聚合平均分与回复总数；作者校验与改名同步由 `ebook-backend` 协调。
- **异步下单与分布式事务（`ebook-orders`）**：提交订单写入 Kafka `order-events` 并立即返回 HTTP `202` + SSE 实时进度；`ebook-orders` 通过 Apache Camel Saga 协调库存预留与订单写入，失败时自动触发库存幂等补偿。
- **缓存与限流**：图书详情采用 Redis Cache-Aside（正常缓存 5 分钟、空值防穿透 30 秒，更新后删缓存）；Sentinel 对详情接口施加 QPS 限流保护。
- **统一 AI 客服助手（`ebook-agent`）**：单个 `/assistant` 对话入口同时融合 Function Calling（实时库存与竞品比价）与 RAG + ReAct（政策检索与推演），会话按用户持久化；支持管理员运行期热更新 LLM API 配置。
- **管理员系统运维台**：整合 9 项服务实时健康矩阵（含 `ebook-orders`、`ebook-reviews`、`ebook-recommend` 探测）、控制台快捷跳转（Swagger UI 自动携带 Token 授权、Neo4j Browser 预填地址与复制密码、Attu）、交互式 SVG 图谱画布与一键对账同步、Agent LLM 在线配置与 Embedding 探测、链路/缓存/限流/索引测试，以及内置 OpenAPI 3.0 调试工作台。

## 快速启动

### 方式一：本地混合开发模式（推荐日常开发）

依赖：JDK 21、Maven 3.8+、Node.js 18+、Python 3.10+、Docker Desktop、`lsof`。

```bash
./run-all.sh      # 启动中间件容器及 6 个本地应用服务
./status-all.sh   # 查看服务与容器状态
./stop-all.sh     # 停止应用与中间件（保留数据卷）
```

支持按组件单独启停：

```bash
./run-all.sh --frontend | --backend | --orders | --reviews | --recommend | --agent
./stop-all.sh --frontend | --backend | --orders | --reviews | --recommend | --agent
```

### 方式二：全栈 Docker Compose 部署

```bash
./stop-all.sh
docker compose -f docker-compose.yml up -d --build
```

详情与环境变量见 [docs/deployment.md](docs/deployment.md)。

## 服务与端口

| 服务 | 地址 | 端口 |
|---|---|---|
| React 前端 / Nginx 网关（`ebook-frontend`） | http://127.0.0.1:5173 | 5173 |
| 书城核心后端（`ebook-backend`） | http://127.0.0.1:8080 | 8080 |
| 订单中心（`ebook-orders`） | http://127.0.0.1:8081 | 8081 |
| 评价中心（`ebook-reviews`） | http://127.0.0.1:8082 | 8082 |
| 推荐中心（`ebook-recommend`） | http://127.0.0.1:8083 | 8083 |
| AI 与向量化服务（`ebook-agent`） | http://127.0.0.1:8000 | 8000 |
| Swagger UI | http://127.0.0.1:8080/swagger-ui/index.html | 8080 |
| MySQL（`ebook_backend` / `ebook_orders`） | `127.0.0.1:3307` | 3307 |
| Redis | `127.0.0.1:6379` | 6379 |
| Kafka | `127.0.0.1:9092` | 9092 |
| MongoDB（`ebook_reviews`） | `127.0.0.1:27017` | 27017 |
| Neo4j Browser / Bolt | http://127.0.0.1:7474 / `bolt://127.0.0.1:7687` | 7474 / 7687 |
| Milvus / Attu 控制台 | `127.0.0.1:19530` / http://127.0.0.1:3000 | 19530 / 3000 |

## 默认账号

| 用户名 | 密码 | 角色 | 说明 |
|---|---|---|---|
| `admin` | `admin123` | 管理员 | 书目/用户/订单管理、系统运维台 |
| `用户A` | `A123456` | 普通用户 | 1 度好友：`用户B`、`用户C` |
| `用户B` | `B123456` | 普通用户 | 好友：`用户A`、`用户D`、`admin` |
| `用户C` | `C123456` | 普通用户 | 好友：`用户A`、`用户D`、`用户E` |
| `用户D` | `D123456` | 普通用户 | `用户B` 与 `用户C` 共同好友 |
| `用户E` | `E123456` | 普通用户 | 好友：`用户C`、`用户F` |
| `用户F` | `F123456` | 普通用户 | `用户A` 的 3 度边界对照用户 |

## 目录结构

```text
EBook/
├── ebook-frontend/     React 18 + Ant Design 6 前端与 Nginx 容器配置
├── ebook-backend/      Spring Boot 3 核心业务网关、安全、缓存/限流、异步订单与运维后端
├── ebook-orders/       独立的 Camel Saga 订单微服务（独占 ebook_orders）
├── ebook-reviews/      独立的 MongoDB 评价与聚合微服务（独占 ebook_reviews）
├── ebook-recommend/    独立的 Neo4j 社交图谱与推荐微服务（独占 Neo4j）
├── ebook-agent/        FastAPI 统一客服助手、热更新配置与 BGE 向量化服务
├── infrastructure/     本地开发中间件 Compose、SQL 迁移、Neo4j/Milvus 初始化脚本
├── scripts/            跨服务启停管理与书目导入工具
├── docs/               架构、模块实现与部署运维文档
├── docker-compose.yml  全栈微服务一键编排文件
└── run-all.sh / status-all.sh / stop-all.sh
```

## 文档索引

- [系统架构说明](docs/architecture.md)
- [模块实现与接口/服务分层](docs/modules.md)
- [部署与运维指南](docs/deployment.md)
- [Agent 子服务说明](ebook-agent/README.md)

## 验证命令

```bash
# 书城后端单元测试
cd ebook-backend && mvn test -Dtest=UserServiceImplTest

# 各独立微服务编译/打包校验
cd ../ebook-orders && mvn -DskipTests compile
cd ../ebook-reviews && mvn -DskipTests package
cd ../ebook-recommend && mvn -DskipTests package

# Agent 单元测试
cd ../ebook-agent && .venv/bin/python -m pytest backend/tests -q

# 前端生产构建
cd ../ebook-frontend && npm run build
```
