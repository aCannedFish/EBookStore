# 模块实现与分层设计

本项目严格遵循**模块内接口与实现分离（Interface / `impl`）**规范，控制器仅负责参数校验、身份核验与协议转换，业务逻辑收敛于 Service 接口及对应实现类中。

## 1. `ebook-backend`（核心业务与 API 网关，`:8080`）

根包名：`com.ebook.backend`

| 包路径 | 职责 | 接口 / 契约 | 实现类 / 关键组件 |
|---|---|---|---|
| `config/` | 安全链、CORS、虚拟线程 | `SecurityConfig`, `CorsConfig`, `VirtualThreadConfig` | — |
| `security/` | 无状态 JWT 签发、解析与当前身份上下文 | `JwtTokenService`, `JwtAuthenticationFilter`, `CurrentUser`, `BookstorePrincipal` | — |
| `controller/` | 图书、购物车、订单、统计、用户、运行时 REST 接口 | `BookController`, `CartController`, `OrderController`, `StatsController`, `UserController`, `RuntimeController` | — |
| `service/` | 核心业务服务层（已全部接口与实现分离） | `BookService`, `CartService`, `OrderService`, `StatsService`, `UserService` | `service/impl/*ServiceImpl.java` |
| `review/` | 评价模块网关（校验 MySQL 实体并 RPC 委托 `ebook-reviews`） | `ReviewService`, `Review` | `review/impl/ReviewServiceImpl.java`, `ReviewCenterClient`, `ReviewController` |
| `recommend/` | 推荐与社交图谱网关（补全 MySQL 元数据并 RPC 委托 `ebook-recommend`） | `RecommendService`, `SocialGraphService`, `BookRecommendationProjection` | `recommend/impl/RecommendServiceImpl.java`, `recommend/impl/SocialGraphServiceImpl.java`, `RecommendCenterClient`, `SocialGraphBackfillRunner`, `RecommendController` |
| `semantic/` | Milvus 语义搜书与 OpenAI 兼容向量客户端 | `SemanticSearchService`, `EmbeddingClient`, `VectorStoreClient`, `VectorHit` | `semantic/impl/SemanticSearchServiceImpl.java`, `semantic/impl/OpenAiEmbeddingClient.java`, `semantic/impl/MilvusVectorStoreClient.java`, `SemanticSearchController` |
| `architecture/` | 异步订单队列、库存参与方、缓存/限流与系统运维监控 | `InventoryService`, `OpsMonitorService` | `architecture/impl/InventoryServiceImpl.java`, `architecture/impl/OpsMonitorServiceImpl.java`, `BookCache`, `BookLimiter`, `OrderEvents`, `OrderCenterClient`, `QueueOrdersController`, `InventoryController`, `ArchitectureController` |
| `entity/` & `repository/` & `dto/` | JPA 实体、仓储与请求/响应 DTO | — | — |
| `exception/` | 全局异常处理与标准错误响应 | `ApiExceptionHandler`, `ResourceNotFoundException` | — |

### 关键设计说明

- **彻底解耦非关系型驱动**：`ebook-backend` 的 `pom.xml` 已移除 `spring-boot-starter-data-mongodb` 与 `spring-boot-starter-data-neo4j`，无需再维护 `Neo4jConfig` 双 `TransactionManager`。
- **向量化与检索解耦**：`SemanticSearchServiceImpl` 仅依赖 `EmbeddingClient` 与 `VectorStoreClient` 两个接口，可无缝替换底层 Embedding 服务或向量数据库实现。
- **跨微服务运维探测**：`OpsMonitorServiceImpl` 对 `ebook-orders:8081/health`、`ebook-reviews:8082/health`、`ebook-recommend:8083/health`、`ebook-agent:8000` 及 MySQL/Redis/Kafka/Milvus 发起探测，汇总 9 张健康卡片供运维台展示。

## 2. `ebook-orders`（订单中心微服务，`:8081`）

根包名：`com.ebook.orders`

| 组件 | 职责 |
|---|---|
| `OrderCenterApplication` | Spring Boot 启动入口 |
| `InternalAuthFilter` | 校验内部 RPC 请求头 `X-EBook-Service-Key` |
| `OrderSagaCommand` | 下单命令不可变 Record 模型 |
| `OrderSagaService` / `impl/CamelOrderSagaService` | Apache Camel Saga 路由编排（`reserve` → `create` → `confirm` / 补偿 `release`） |
| `OrderStoreService` / `impl/JdbcOrderStoreService` | 订单库 `ebook_orders` 本地事务读写（保存成交快照） |
| `OrderCenterController` | 暴露 `/health` 与 `/internal/orders/**` |

## 3. `ebook-reviews`（评价中心微服务，`:8082`）

根包名：`com.ebook.reviews` · 独占 MongoDB `ebook_reviews`（零 MySQL 依赖）

| 组件 | 职责 |
|---|---|
| `ReviewServiceApplication` | Spring Boot 启动入口 |
| `InternalAuthFilter` | 放行 `/health`，对 `/internal/**` 校验 `X-EBook-Service-Key` |
| `Review` | MongoDB `@Document("reviews")` 模型，含内嵌 `Reply` 记录 |
| `ReviewStoreService` / `impl/MongoReviewStoreService` | 创建 `bookId` 索引、历史作者名迁移、`samples.json` 幂等写入、`statistics.json` `$facet` 聚合查询、新增/回复/作者改名 |
| `ReviewInternalController` | 暴露 `/health`、`/internal/reviews`、`/internal/reviews/statistics`、`/internal/reviews/{id}/replies`、`/internal/reviews/rename-author`、`/internal/reviews/seed` |

## 4. `ebook-recommend`（推荐中心微服务，`:8083`）

根包名：`com.ebook.recommend` · 独占 Neo4j Bolt（零 MySQL 依赖）

| 组件 | 职责 |
|---|---|
| `RecommendServiceApplication` | Spring Boot 启动入口 |
| `InternalAuthFilter` | 放行 `/health`，对 `/internal/**` 校验 `X-EBook-Service-Key` |
| `UserNode` / `BookNode` / `BookRecommendationProjection` | 图谱节点实体与推荐投影 Record |
| `UserGraphRepository` / `BookGraphRepository` | Spring Data Neo4j 仓储；`findFriendRecommendations` 沿 `FRIEND_OF*1..2` 无向遍历并按购买人数降序、最小度数升序返回 |
| `GraphRecommendService` / `impl/Neo4jGraphRecommendService` | 健康统计、好友推荐、社交圈原始查询、增删好友边、全图导出、用户/改名/购书同步与全量回填 |
| `RecommendInternalController` | 暴露 `/health`、`/internal/recommend/books`、`/internal/recommend/social`、`/internal/recommend/friends`、`/internal/recommend/graph`、`/internal/recommend/sync/**` |

## 5. `ebook-agent`（AI 与向量化微服务，`:8000`）

| 文件 / 目录 | 职责 |
|---|---|
| `backend/server.py` | FastAPI 应用、JWT 校验、会话 SSE、LLM 管理与 `/v1/embeddings` 接口 |
| `backend/config.py` | 配置加载、API Key 脱敏、线程安全热更新与 `.env` 持久化 |
| `backend/llm.py` | OpenAI 兼容客户端（支持 SDK 与标准库回退）与离线规则模型 |
| `backend/catalog.py` / `backend/tools.py` | 实时书目拉取、库存查询与竞品比价工具 |
| `backend/assistant/` | 统一 Agent 循环（Function Calling + ReAct）、工具注册表、提示词与 SQLite 会话存储 |
| `backend/guide/` | 政策文档切分、本地 BGE-small-zh-v1.5 向量化（512 维）与余弦相似度检索 |

## 6. `ebook-frontend`（前端应用，`:5173`）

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
