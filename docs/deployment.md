# 部署与运维指南

## 1. 两种部署模式

### 1.1 本地混合开发模式（日常推荐）

中间件运行于 Docker 容器（[infrastructure/compose.yaml](../infrastructure/compose.yaml)），6 个应用服务运行在宿主机，便于热更新与调试。

```bash
# 一键启动全部中间件与 6 个应用服务
./run-all.sh

# 检查状态
./status-all.sh

# 停止应用与中间件（保留所有持久化数据卷）
./stop-all.sh
```

按需单独管理某个服务：

```bash
./run-all.sh --frontend | --backend | --orders | --reviews | --recommend | --agent
./stop-all.sh --frontend | --backend | --orders | --reviews | --recommend | --agent
```

- 启动器：`scripts/services.py`（按 `orders → reviews → recommend → backend → agent → frontend` 依赖顺序启动，含进程组管理、端口清理与 HTTP 健康检查）与 `scripts/infrastructure.py`（MySQL 建库建表、索引检查、Compose 拉起与 Neo4j `init.cypher` 幂等导入）。
- 运行日志：根目录 `.logs/` 下 `orders-server.log`、`reviews-server.log`、`recommend-server.log`、`bookstore-server.log`、`ai-server.log`、`frontend-server.log`。
- 会话数据：`.local-data/assistant/sessions.sqlite3`。
- 向量模型缓存：`.tools/huggingface/`（首次启动自动下载 `BAAI/bge-small-zh-v1.5`）。

### 1.2 全栈 Docker Compose 一键部署

根目录 [docker-compose.yml](../docker-compose.yml) 编排了全部 7 个基础设施组件与 6 个微服务（均接入自定义桥接网络 `ebook-net`，通过服务名互访并使用命名卷持久化）：

```bash
# 若先前启动了本地模式，先释放端口
./stop-all.sh

# 构建并启动全栈容器
docker compose -f docker-compose.yml up -d --build

# 查看容器状态
docker compose -f docker-compose.yml ps

# 停止并清理容器（保留数据卷；如需清空数据请追加 -v）
docker compose -f docker-compose.yml down
```

#### 构建优化说明
- `ebook-backend/Dockerfile`、`ebook-orders/Dockerfile`、`ebook-reviews/Dockerfile`、`ebook-recommend/Dockerfile`：均采用两阶段构建（`maven:3.9.9-eclipse-temurin-21-alpine` 编译缓存依赖 → `eclipse-temurin:21-jre-alpine` 仅拷贝可执行 JAR），并以非 root 用户 `ebook` 运行。
- `ebook-frontend/Dockerfile`：两阶段构建（`node:20-alpine` 构建 `dist/` → `nginx:1.27-alpine` 托管静态资源并反向代理 `/api`、`/internal`、`/v3/api-docs`、`/swagger-ui`、`/assistant-api`）。
- `ebook-agent/Dockerfile`：基于 `python:3.11-slim` 非 root 运行，挂载 `agent-data` 与 `hf-cache` 命名卷持久化会话与模型权重。

## 2. 关键环境变量

| 变量名 | 默认值（本地 / 容器） | 所属服务 | 说明 |
|---|---|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3307/ebook_backend` / `mysql:3306` | `ebook-backend` | 业务库 JDBC 连接 |
| `ORDERS_DB_URL` | `jdbc:mysql://127.0.0.1:3307/ebook_orders` / `mysql:3306` | `ebook-orders` | 订单库 JDBC 连接 |
| `DB_USERNAME` / `DB_PASSWORD` | `root` / `root` | 后端与订单中心 | 数据库账号密码 |
| `REDIS_HOST` / `REDIS_PORT` | `127.0.0.1:6379` / `redis:6379` | `ebook-backend` | Redis 连接地址 |
| `KAFKA_BOOTSTRAP_SERVERS` | `127.0.0.1:9092` / `kafka:9092` | `ebook-backend` | Kafka 地址 |
| `REVIEW_MONGO_URI` | `mongodb://127.0.0.1:27017/ebook_reviews` / `mongo:27017` | `ebook-reviews` | MongoDB 评价库 URI |
| `NEO4J_URI` | `bolt://127.0.0.1:7687` / `bolt://neo4j:7687` | `ebook-recommend` | Neo4j Bolt 地址 |
| `NEO4J_USERNAME` / `NEO4J_PASSWORD` | `neo4j` / `ebook123456` | `ebook-recommend` / `ebook-backend`（控制台预填）/ Neo4j | Neo4j 登录凭证 |
| `MILVUS_URL` | `http://127.0.0.1:19530` / `http://milvus:19530` | `ebook-backend` | Milvus RESTful v2 地址 |
| `EMBEDDING_API_URL` | `http://127.0.0.1:8000/v1/embeddings` / `http://ebook-agent:8000/v1/embeddings` | `ebook-backend` | 实时向量化地址 |
| `ORDER_CENTER_URL` | `http://127.0.0.1:8081` / `http://ebook-orders:8081` | `ebook-backend` | 订单中心 RPC 地址 |
| `REVIEWS_SERVICE_URL` | `http://127.0.0.1:8082` / `http://ebook-reviews:8082` | `ebook-backend` | 评价中心 RPC 地址 |
| `RECOMMEND_SERVICE_URL` | `http://127.0.0.1:8083` / `http://ebook-recommend:8083` | `ebook-backend` | 推荐中心 RPC 地址 |
| `INVENTORY_URL` | `http://127.0.0.1:8080` / `http://ebook-backend:8080` | `ebook-orders` | 库存中心 RPC 地址 |
| `EBOOK_INTERNAL_KEY` | `ebook-local-service-key` | 全部 Java 微服务 | 服务间内部调用凭证 |
| `APP_JWT_SECRET` | 内置开发默认密钥 | `ebook-backend` | 生产环境应通过环境变量覆盖 |
| `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY` | 见 `ebook-agent/.env.example` | `ebook-agent` | 大模型接口（可在运维台热更新） |

## 3. 控制台入口与日志排查

管理员登录后可在 **“系统运维 → 服务总览”** 直接使用快捷入口卡片：
- **Swagger UI**：自动携带当前会话 JWT 完成 Authorize 授权（经 `swagger-auth.html` 写入浏览器 `localStorage.authorized` 后跳转）。
- **Neo4j Browser**：`http://127.0.0.1:7474`，入口自动预填 Bolt 地址与用户名 `neo4j` 并将密码复制至剪贴板。
- **Milvus · Attu**：`http://127.0.0.1:3000`，默认预填 `milvus:19530`，免密点击 **Connect**。

### 查看中间件与服务日志

```bash
# 本地混合模式（宿主机微服务日志）
tail -f .logs/orders-server.log .logs/reviews-server.log .logs/recommend-server.log .logs/bookstore-server.log

# 本地混合模式（中间件容器日志）
docker logs -f --tail 200 ebook-milvus-integrated
docker logs -f --tail 200 ebook-mongo-integrated
docker logs -f --tail 200 ebook-neo4j-integrated
docker compose -f infrastructure/compose.yaml logs -f --tail 100 mongo neo4j milvus

# 查看 Neo4j 容器内详细调试日志
docker exec ebook-neo4j-integrated tail -n 100 /logs/debug.log

# 全栈容器模式（docker-compose.yml）
docker compose -f docker-compose.yml logs -f --tail 100 ebook-backend ebook-orders ebook-reviews ebook-recommend ebook-agent
```

## 4. 数据初始化与一致性维护

- **MySQL**：首次空库按顺序加载 `schema.sql` → `data.sql` → `infrastructure/sql/business.sql`（含 `用户A`～`用户F` 与图谱演示订单）。
- **Neo4j / `ebook-recommend`**：`infrastructure/neo4j/init.cypher` 创建唯一性约束并幂等写入好友关系；`ebook-backend` 启动时 `SocialGraphBackfillRunner` 将 MySQL 真实账号与非取消订单推送至 `ebook-recommend` `/internal/recommend/sync/backfill`。
- **MongoDB / `ebook-reviews`**：`ebook-reviews` 启动时创建 `bookId` 索引并迁移历史作者名；`ebook-backend` 启动时推送 `ISBN -> bookId` 映射调用 `/internal/reviews/seed` 幂等写入样例评价。
- **Milvus**：`infrastructure/milvus/init_book_vectors.py --if-empty` 在集合为空时调用 Agent `/v1/embeddings` 批量导入全量图书 512 维向量。
