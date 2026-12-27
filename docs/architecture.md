# 系统架构设计

## 1. 整体拓扑

EBookStore 采用前后端分离与多微服务协作架构，针对不同业务数据模型选择专用存储引擎（Polyglot Persistence），并在本地混合开发模式与全栈 Docker Compose 模式下保持一致的服务边界。

```mermaid
flowchart TB
  subgraph Client["客户端层"]
    Web["浏览器 (EBookStore SPA)"]
  end

  subgraph Edge["接入与前端服务"]
    FE["ebook-frontend<br/>React 18 + Vite / Nginx (:5173)"]
  end

  subgraph Services["核心微服务层"]
    BE["ebook-backend (:8080)<br/>Spring Boot 3 · Java 21 虚拟线程"]
    ORD["ebook-orders (:8081)<br/>Spring Boot 3 · Apache Camel Saga"]
    AG["ebook-agent (:8000)<br/>FastAPI · Agent & BGE Embedding"]
  end

  subgraph Data["多模数据与消息层"]
    MYSQL[("MySQL 8.0 (:3307)<br/>ebook_backend / ebook_orders")]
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
  BE <-->|生产/消费| KAFKA
  BE --> MYSQL
  ORD --> MYSQL
  BE --> REDIS
  BE --> MONGO
  BE --> NEO4J
  BE --> MILVUS
  BE -->|/v1/embeddings| AG
  AG -->|JWT 校验与实时书目| BE
```

## 2. 微服务边界

| 服务 | 技术栈 | 核心职责 | 对外边界 |
|---|---|---|---|
| `ebook-frontend` | React 18, Ant Design 6, Vite, Nginx | 书城界面、个人书友圈、客服对话、运维台（总览/图谱/测试/OpenAPI 调试） | 静态资源托管与统一反向代理网关 |
| `ebook-backend` | Spring Boot 3, Java 21, Security/JWT, Sentinel | 用户鉴权、图书与库存主数据、购物车、评价、图谱推荐、语义检索、异步订单入口与 SSE、运维监控 | `/api/**`, `/internal/inventory/**`, `/v3/api-docs`, `/swagger-ui/**` |
| `ebook-orders` | Spring Boot 3, JDBC, Apache Camel Saga | 独立订单库事务、跨服务 Saga 编排与幂等库存补偿 | `/health`, `/internal/orders/**` |
| `ebook-agent` | FastAPI, Python 3.11, Sentence-Transformers | Function Calling + RAG/ReAct 客服助手、运行时 LLM 配置管理、512 维文本向量化 | `/api/assistant/**`, `/v1/embeddings/**` |

## 3. 多模持久化分工

| 存储引擎 | 数据库 / 集合 | 存储内容 | 设计原因 |
|---|---|---|---|
| **MySQL (`ebook_backend`)** | `users`, `books`, `cart_items`, `order_jobs`, `stock_reservations` | 核心账号、书目主数据、实时库存、异步任务与预留记录 | 强一致性 ACID 事务、条件更新防超卖、复合索引查询 |
| **MySQL (`ebook_orders`)** | `orders`, `order_items` | 订单主表、明细行及成交快照（书名/ISBN/单价） | 与书目库解耦，订单历史不受后续改价/改名影响 |
| **Redis** | `ebook:book:{id}` | 图书详情 JSON 缓存（5 分钟）与空值标记（30 秒） | 降低详情页热点读压力并防止缓存穿透，写后事务提交删缓存 |
| **Kafka** | `order-events` | 下单命令消息（按 `requestId` 分区） | 请求削峰填谷，解耦 HTTP 受理与后台扣库建单 |
| **MongoDB** | `ebook_reviews.reviews` | 图书评价文档及嵌套 `replies` 数组 | 一次读取整条讨论，`$push` 原子追加回复，`$facet` 并行聚合评分与回复数 |
| **Neo4j** | `User`, `Book`, `FRIEND_OF`, `PURCHASED` | 社交好友关系与购书历史图谱 | 免索引邻接高效支持 1～2 度无向多跳遍历与去重统计 |
| **Milvus** | `book_vectors` | 512 维归一化向量 + `title`/`category`/`price` 标量字段 | `HNSW` + `COSINE` 近似最近邻检索，原生支持标量过滤 |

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
  participant G as Neo4j 图谱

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
    BE->>G: 异步同步 PURCHASED 边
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

- **单向主数据源**：MySQL 是用户、图书、实时库存与订单的唯一事实源；Neo4j 与 Milvus 仅保留检索/推荐所需投影字段，查询命中后按主键回表补全 MySQL 实时信息。
- **图谱实时同步与对账**：用户注册/改名同步 Neo4j `User` 节点，下单成功同步 `PURCHASED` 边；`SocialGraphBackfillRunner` 在服务启动时自动从 MySQL 全量对账回填非取消订单（保留 `FRIEND_OF` 社交边），管理员也可在运维台手动触发。
- **评价作者同步**：发表评价/回复时校验 MySQL 真实用户存在性；用户修改用户名时同步更新 MongoDB 主评与嵌套回复中的 `author`。

## 6. 安全与保护机制

- **无状态 JWT 鉴权**：`JwtAuthenticationFilter` + `SessionCreationPolicy.STATELESS`，业务接口与 Agent 接口共用同一 Bearer Token；密码错误与越权请求分别返回 `401` / `403`。
- **内部服务凭证**：`ebook-backend` 与 `ebook-orders` 之间的 `/internal/**` 接口通过 `X-EBook-Service-Key` 请求头相互鉴权。
- **限流保护**：Sentinel 对 `GET /api/v1/books/{id}` 配置 QPS 限流，超限返回 HTTP `429` 与 `Retry-After: 1`。
- **脱敏配置管理**：Agent LLM API 密钥仅保存在服务端与 `.env`，管理接口永不回显明文；Swagger UI 自动鉴权页通过 URL `#token=` fragment 传递凭证，不落入服务端访问日志。
