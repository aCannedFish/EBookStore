# 模块实现与分层设计

本项目严格遵循**模块内接口与实现分离（Interface / `impl`）**规范，控制器仅负责参数校验、身份核验与协议转换，业务逻辑收敛于 Service 接口及对应实现类中。

## 1. `ebook-backend`（核心业务后端）

根包名：`com.ebook.backend`

| 包路径 | 职责 | 接口 / 契约 | 实现类 / 关键组件 |
|---|---|---|---|
| `config/` | 安全链、CORS、虚拟线程、JPA/Neo4j 双事务隔离 | `SecurityConfig`, `Neo4jConfig`, `CorsConfig`, `VirtualThreadConfig` | — |
| `security/` | 无状态 JWT 签发、解析与当前身份上下文 | `JwtTokenService`, `JwtAuthenticationFilter`, `CurrentUser`, `BookstorePrincipal` | — |
| `controller/` | 图书、购物车、订单、统计、用户、运行时 REST 接口 | `BookController`, `CartController`, `OrderController`, `StatsController`, `UserController`, `RuntimeController` | — |
| `service/` | 核心业务服务层（已全部接口与实现分离） | `BookService`, `CartService`, `OrderService`, `StatsService`, `UserService` | `service/impl/*ServiceImpl.java` |
| `review/` | MongoDB 图书评价与嵌套回复 | `ReviewService`, `Review` | `review/impl/ReviewServiceImpl.java`, `ReviewController` |
| `recommend/` | Neo4j 1～2 度好友推荐、社交圈管理与图谱回填 | `RecommendService`, `SocialGraphService`, `UserGraphRepository`, `BookGraphRepository` | `recommend/impl/RecommendServiceImpl.java`, `recommend/impl/SocialGraphServiceImpl.java`, `SocialGraphBackfillRunner`, `RecommendController` |
| `semantic/` | Milvus 语义搜书与 OpenAI 兼容向量客户端 | `SemanticSearchService`, `EmbeddingClient`, `VectorStoreClient`, `VectorHit` | `semantic/impl/SemanticSearchServiceImpl.java`, `semantic/impl/OpenAiEmbeddingClient.java`, `semantic/impl/MilvusVectorStoreClient.java`, `SemanticSearchController` |
| `architecture/` | 异步订单队列、库存参与方、缓存/限流与系统运维监控 | `InventoryService`, `OpsMonitorService` | `architecture/impl/InventoryServiceImpl.java`, `architecture/impl/OpsMonitorServiceImpl.java`, `BookCache`, `BookLimiter`, `OrderEvents`, `OrderCenterClient`, `QueueOrdersController`, `InventoryController`, `ArchitectureController` |
| `entity/` & `repository/` & `dto/` | JPA 实体、仓储与请求/响应 DTO | — | — |
| `exception/` | 全局异常处理与标准错误响应 | `ApiExceptionHandler`, `ResourceNotFoundException` | — |

### 关键设计说明

- **JPA 与 Neo4j 双事务隔离**：`Neo4jConfig` 将 `JpaTransactionManager` 标记为 `@Primary`，另行声明 `neo4jTransactionManager` 并绑定至 `@EnableNeo4jRepositories`，避免双数据源共存冲突。
- **MongoDB 聚合管道**：`resources/reviews/statistics.json` 使用 `$match` 筛选书号后通过 `$facet` 并行计算评分（`$group`）与回复数（`$unwind` + `$count`），避免多回复评价重复计分。
- **Cypher 推荐查询**：`UserGraphRepository.findFriendRecommendations` 沿 `FRIEND_OF*1..2` 无向遍历，使用 `WHERE friend <> u AND NOT (u)-[:PURCHASED]->(b)` 过滤自身及已购书，`count(DISTINCT friend)` 消除多路径重复计数。
- **向量化与检索解耦**：`SemanticSearchServiceImpl` 仅依赖 `EmbeddingClient` 与 `VectorStoreClient` 两个接口，可无缝替换底层 Embedding 服务或向量数据库实现。
- **运维监控解耦**：`ArchitectureController` 仅负责管理员权限校验与路由映射，所有 9 项基础设施健康探测、缓存清理、控制台凭证组装、跨库订单追踪与索引 `EXPLAIN` 分析均封装于 `OpsMonitorServiceImpl`。

## 2. `ebook-orders`（订单中心微服务）

根包名：`com.ebook.orders`

| 组件 | 职责 |
|---|---|
| `OrderCenterApplication` | Spring Boot 启动入口 |
| `InternalAuthFilter` | 校验内部 RPC 请求头 `X-EBook-Service-Key` |
| `OrderSagaCommand` | 下单命令不可变 Record 模型 |
| `OrderSagaService` / `impl/CamelOrderSagaService` | Apache Camel Saga 路由编排（`reserve` → `create` → `confirm` / 补偿 `release`） |
| `OrderStoreService` / `impl/JdbcOrderStoreService` | 订单库 `ebook_orders` 本地事务读写（保存成交快照） |
| `OrderCenterController` | 暴露 `/health` 与 `/internal/orders/**` |

## 3. `ebook-agent`（AI 与向量化微服务）

| 文件 / 目录 | 职责 |
|---|---|
| `backend/server.py` | FastAPI 应用、JWT 校验、会话 SSE、LLM 管理与 `/v1/embeddings` 接口 |
| `backend/config.py` | 配置加载、API Key 脱敏、线程安全热更新与 `.env` 持久化 |
| `backend/llm.py` | OpenAI 兼容客户端（支持 SDK 与标准库回退）与离线规则模型 |
| `backend/catalog.py` / `backend/tools.py` | 实时书目拉取、库存查询与竞品比价工具 |
| `backend/assistant/` | 统一 Agent 循环（Function Calling + ReAct）、工具注册表、提示词与 SQLite 会话存储 |
| `backend/guide/` | 政策文档切分、本地 BGE-small-zh-v1.5 向量化（512 维）与余弦相似度检索 |

## 4. `ebook-frontend`（前端应用）

| 目录 / 关键文件 | 职责 |
|---|---|
| `src/theme/ThemeProvider.jsx` | Minimalist Flat 主题与深/浅色模式状态管理（`localStorage` 持久化） |
| `src/api/` | `auth.js`、`backendApi.js`、`orderApi.js`、`assistantApi.js` 接口封装 |
| `src/routes/` | 布局路由（`Root.jsx`）、鉴权守卫（`authRouteHandlers.js`）与错误边界 |
| `src/components/DashboardLayout.jsx` | 固定侧栏与顶栏框架、滚动位置精确恢复、左下角用户入口卡片 |
| `src/components/SemanticBookSearch.jsx` | AI 语义搜书栏（自然语言输入、分类/最高价格筛选、相似度卡片） |
| `src/components/FriendRecommendations.jsx` | 首页“好友在读”推荐栏（带用户级内存缓存与刷新机制） |
| `src/components/BookReviews.jsx` | 书籍详情读者评价、嵌套回复与聚合统计展示 |
| `src/components/OpsOverviewPanel.jsx` | 控制台快捷入口、9 服务健康矩阵、Agent LLM 热配置、向量探测、分类/缓存/队列概览 |
| `src/components/OpsGraphPanel.jsx` | 交互式 SVG Neo4j 关系画布（聚焦跳数高亮、拖拽、推荐预览、业务数据同步） |
| `src/components/ApiSpecPanel.jsx` | 内置 OpenAPI 3.0 / Swagger 调试工作台（隔离调试 Token、快捷 Authorize、cURL 导出） |
| `src/pages/` | 登录/注册、书城、详情、购物车、异步结算进度、订单、统计、个人中心（含书友圈）、客服助手、管理端与系统运维 |
| `nginx.conf` | 容器化生产环境的 SPA 托管与多后端反向代理配置 |
