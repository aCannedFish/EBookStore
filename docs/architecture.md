# 系统架构设计

## 1. 整体拓扑

EBookStore 采用前后端分离与 **6 微服务协作架构**，针对不同业务数据模型选择专用存储引擎（Polyglot Persistence），并在本地混合开发模式与全栈 Docker Compose 模式下保持完全一致的服务边界。

```mermaid
flowchart TB
  subgraph Client["客户端层"]
    Web["浏览器 (EBookStore SPA)"]
  end

  subgraph Edge["接入与前端服务"]
    FE["ebook-frontend<br/>React 18 + Vite / Nginx (:5173)"]
  end

  subgraph Services["核心微服务层（6 服务）"]
    BE["ebook-backend (:8080)<br/>Spring Boot 3 · 核心交易与 API 网关"]
    ORD["ebook-orders (:8081)<br/>Spring Boot 3 · Apache Camel Saga"]
    REV["ebook-reviews (:8082)<br/>Spring Boot 3 · 评价与聚合服务"]
    REC["ebook-recommend (:8083)<br/>Spring Boot 3 · 图谱与推荐服务"]
    AG["ebook-agent (:8000)<br/>FastAPI · Agent & BGE Embedding"]
  end

  subgraph Data["多模数据与消息层"]
    MYSQL[("MySQL 8.0 (:3307)<br/>ebook_backend")]
    MYSQL_O[("MySQL 8.0 (:3307)<br/>ebook_orders")]
    REDIS[("Redis 7.4 (:6379)<br/>Cache-Aside & 空值缓存")]
    KAFKA[("Kafka 3.9 (:9092)<br/>Topic: order-events")]
    MONGO[("MongoDB 8.0 (:27017)<br/>ebook_reviews")]
    NEO4J[("Neo4j 5 (:7474 / :7687)<br/>社交购书图谱")]
    MILVUS[("Milvus 2.4 (:19530)<br/>HNSW + COSINE 向量库")]
  end

  Web --> FE
  FE -->|/api, /internal, /v3/api-docs, /swagger-ui| BE
  FE -->|/assistant-api| AG
  BE <-->|内部 RPC + X-EBook-Service-Key| ORD
  BE -->|内部 RPC + X-EBook-Service-Key| REV
  BE -->|内部 RPC + X-EBook-Service-Key| REC
  BE <-->|生产/消费| KAFKA
  BE --> MYSQL
  ORD --> MYSQL_O
  BE --> REDIS
  REV --> MONGO
  REC --> NEO4J
  BE --> MILVUS
  BE -->|/v1/embeddings| AG
  AG -->|JWT 校验与实时书目| BE
```

## 2. 微服务边界与拆分原则

拆分遵循 **“按独立数据存储与业务域边界拆分，不做无意义打碎”** 的原则：

| 服务 | 技术栈 | 独占数据源 | 核心职责 | 对外 / 内部边界 |
|---|---|---|---|---|
| `ebook-frontend` | React 18, Ant Design 6, Vite, Nginx | 无 | 书城界面、个人书友圈、客服对话、运维台（总览/图谱/测试/OpenAPI 调试） | 静态资源托管与反向代理网关 |
| `ebook-backend` | Spring Boot 3, Java 21, Security/JWT, Sentinel | `ebook_backend` (MySQL), Redis, Kafka | 统一公开 API 网关、鉴权、书目/库存主数据、购物车、语义检索编排、异步订单入口与 SSE、运维监控 | `/api/**`, `/internal/inventory/**`, `/v3/api-docs`, `/swagger-ui/**` |
| `ebook-orders` | Spring Boot 3, JDBC, Apache Camel Saga | `ebook_orders` (MySQL) | 独立订单库事务、跨服务 Saga 编排与幂等库存补偿 | `/health`, `/internal/orders/**` |
| `ebook-reviews` | Spring Boot 3, Spring Data MongoDB | `ebook_reviews` (MongoDB) | 图书评价与嵌套回复存储、`$facet` 聚合统计、作者改名同步、幂等样例导入 | `/health`, `/internal/reviews/**` |
| `ebook-recommend` | Spring Boot 3, Spring Data Neo4j | Neo4j Bolt | 社交好友图谱、1～2 度好友购书 Cypher 推荐、全图导出与业务数据回填 | `/health`, `/internal/recommend/**` |
| `ebook-agent` | FastAPI, Python 3.11, Sentence-Transformers | SQLite 会话存储 / 本地向量模型 | Function Calling + RAG/ReAct 客服助手、运行时 LLM 热配置、512 维文本向量化 | `/api/assistant/**`, `/v1/embeddings/**` |

### 为什么这样拆分（以及哪些没有拆）

- **已拆分**：
  - `ebook-orders`（MySQL 独立库 `ebook_orders` + Camel Saga）：将长链路的订单成交与分布式补偿事务隔离出去。
  - `ebook-reviews`（MongoDB `ebook_reviews`）：评价是典型文档型读写域，无 MySQL 联表强依赖；拆出后 `ebook-backend` 彻底移除 MongoDB 驱动与 `org.bson` 依赖。
  - `ebook-recommend`（Neo4j）：社交推荐是独立图计算域；拆出后 `ebook-backend` 彻底移除 Spring Data Neo4j 驱动与 `Neo4jConfig` 双 `TransactionManager` 复杂度。
  - `ebook-agent`（Python / FastAPI）：模型推理与 RAG 生态天然与 JVM 解耦。
- **保留在 `ebook-backend`**：
  - **用户 / 书目 / 购物车 / 库存预留 / 订单任务**：共享 `ebook_backend` MySQL ACID 事务与本地锁，强行拆开只会引入分布式事务和多余网络往返。
  - **语义检索编排（`semantic/`）**：仅 3 个轻量 HTTP 客户端类（无嵌入式数据库驱动），向量化推理已独立在 `ebook-agent`，命中后立即需要回查 MySQL 图书元数据，避免为单个搜索接口强行建立独立服务。
- **零破坏性变更**：前端与外部客户端继续统一访问 `ebook-backend:8080/api/**`（及 `ebook-agent:8000`），由 `ebook-backend` 负责 JWT 鉴权、参数校验、元数据补全，再经 `X-EBook-Service-Key` 内部 RPC 调用各领域微服务。

## 3. 多模持久化分工

| 存储引擎 | 所属微服务 | 数据库 / 集合 | 存储内容 | 设计原因 |
|---|---|---|---|---|
| **MySQL (`ebook_backend`)** | `ebook-backend` | `users`, `books`, `cart_items`, `order_jobs`, `stock_reservations` | 核心账号、书目主数据、实时库存、异步任务与预留记录 | 强一致性 ACID 事务、条件更新防超卖、复合索引查询 |
| **MySQL (`ebook_orders`)** | `ebook-orders` | `orders`, `order_items` | 订单主表、明细行及成交快照（书名/ISBN/单价） | 与书目库解耦，订单历史不受后续改价/改名影响 |
| **Redis** | `ebook-backend` | `ebook:book:{id}` | 图书详情 JSON 缓存（5 分钟）与空值标记（30 秒） | 降低详情页热点读压力并防止缓存穿透，写后事务提交删缓存 |
| **Kafka** | `ebook-backend` | `order-events` | 下单命令消息（按 `requestId` 分区） | 请求削峰填谷，解耦 HTTP 受理与后台扣库建单 |
| **MongoDB** | `ebook-reviews` | `ebook_reviews.reviews` | 图书评价文档及嵌套 `replies` 数组 | 一次读取整条讨论，`$push` 原子追加回复，`$facet` 并行聚合评分与回复数 |
| **Neo4j** | `ebook-recommend` | `User`, `Book`, `FRIEND_OF`, `PURCHASED` | 社交好友关系与购书历史图谱 | 免索引邻接高效支持 1～2 度无向多跳遍历与去重统计 |
| **Milvus** | `ebook-backend` (HTTP) | `book_vectors` | 512 维归一化向量 + `title`/`category`/`price` 标量字段 | `HNSW` + `COSINE` 近似最近邻检索，原生支持标量过滤 |

## 4. 异步下单与 Saga 事务时序

```mermaid
sequenceDiagram
  autonumber
  actor U as 用户 / 浏览器
  participant BE as ebook-backend
  participant K as Kafka (order-events)
  participant ORD as ebook-orders (Camel Saga)
  participant DB_I as MySQL (ebook_backend)
  participant DB_O as MySQL (ebook_orders)
  participant REC as ebook-recommend (Neo4j)

  U->>BE: POST /api/orders (Bearer JWT)
  BE->>DB_I: 插入 order_jobs (QUEUED)
  BE->>K: 发送 OrderCommand (acks=all)
  BE-->>U: HTTP 202 Accepted (id, streamUrl)
  U->>BE: GET /api/orders/{id}/stream (SSE)
  K-->>BE: 消费消息 -> PROCESSING
  BE-->>U: SSE event: status (PROCESSING)
  BE->>ORD: POST /internal/orders (X-EBook-Service-Key)
  ORD->>BE: POST /internal/inventory/reserve
  BE->>DB_I: 锁定预留与图书并条件扣减库存
  ORD->>DB_O: 本地事务写入 orders & order_items
  alt 写入成功
    ORD->>BE: POST /internal/inventory/{id}/confirm
    BE->>REC: POST /internal/recommend/sync/purchases
    BE->>DB_I: 更新 order_jobs (SUCCEEDED)
    BE-->>U: SSE event: result (SUCCEEDED)
  else 写入失败
    DB_O-->>ORD: 本地事务回滚
    ORD->>BE: POST /internal/inventory/{id}/release (Saga 补偿)
    BE->>DB_I: 补回库存并标记 RELEASED
    BE->>DB_I: 更新 order_jobs (FAILED)
    BE-->>U: SSE event: result (FAILED)
  end
```

## 5. 数据一致性与同步策略

- **单向主数据源**：MySQL 是用户、图书、实时库存与订单的唯一事实源；`ebook-recommend`（Neo4j）与 Milvus 仅保留检索/推荐所需投影字段，查询命中后由 `ebook-backend` 按主键回表补全实时信息。
- **图谱实时同步与对账**：用户注册/改名经 `RecommendCenterClient` 同步 `User` 节点，下单成功同步 `PURCHASED` 边；`SocialGraphBackfillRunner` 在 `ebook-backend` 启动时从 MySQL 读取真实账号与非取消订单并推送至 `ebook-recommend` `/internal/recommend/sync/backfill`（保留 `FRIEND_OF` 社交边），管理员也可在运维台手动触发。
- **评价作者同步与初始化**：`ebook-backend` 在启动时推送 `ISBN -> bookId` 映射调用 `ebook-reviews` `/internal/reviews/seed` 幂等写入样例评价；发表评价/回复时校验 MySQL 真实用户存在性；用户改名时经内部 RPC 同步更新 MongoDB 主评与嵌套回复中的 `author`。

## 6. 安全与保护机制

- **无状态 JWT 鉴权**：`JwtAuthenticationFilter` + `SessionCreationPolicy.STATELESS`，业务接口与 Agent 接口共用同一 Bearer Token；密码错误与越权请求分别返回 `401` / `403`。
- **内部服务凭证**：`ebook-orders`、`ebook-reviews`、`ebook-recommend` 及 `ebook-backend` 的 `/internal/**` 接口统一通过 `InternalAuthFilter` 校验 `X-EBook-Service-Key` 请求头；`/health` 保持公开供启停脚本与运维面板探测。
- **限流保护**：Sentinel 对 `GET /api/v1/books/{id}` 配置 QPS 限流，超限返回 HTTP `429` 与 `Retry-After: 1`。
- **脱敏配置管理**：Agent LLM API 密钥仅保存在服务端与 `.env`，管理接口永不回显明文；Swagger UI 自动鉴权页通过 URL `#token=` fragment 传递凭证，不落入服务端访问日志。
