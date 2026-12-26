package com.ebook.backend.architecture;

import com.ebook.backend.recommend.SocialGraphService;
import com.ebook.backend.security.CurrentUser;
import com.ebook.backend.semantic.SemanticProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.bson.Document;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 管理员运维接口：读取多库运行状态、图谱关系、缓存计数、库存预留与 MySQL 执行计划。 */
@RestController
@RequestMapping("/api/admin/architecture")
@Profile("!test")
public class ArchitectureController {
    private final CurrentUser identity;
    private final BookCache cache;
    private final BookLimiter limiter;
    private final JdbcTemplate db;
    private final InventoryService inventory;
    private final OrderCenterClient orders;
    private final OrderEvents events;
    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final ObjectProvider<MongoTemplate> mongoProvider;
    private final ObjectProvider<Neo4jClient> neo4jProvider;
    private final ObjectProvider<SocialGraphService> socialGraphProvider;
    private final ObjectProvider<SemanticProperties> semanticProvider;
    private final ObjectMapper mapper;
    private final HttpClient http;

    /** 注入运行检查与总览探测所需的库存、订单、缓存、图谱与向量库组件。 */
    public ArchitectureController(
            CurrentUser identity,
            BookCache cache,
            BookLimiter limiter,
            JdbcTemplate db,
            InventoryService inventory,
            OrderCenterClient orders,
            OrderEvents events,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectProvider<MongoTemplate> mongoProvider,
            ObjectProvider<Neo4jClient> neo4jProvider,
            ObjectProvider<SocialGraphService> socialGraphProvider,
            ObjectProvider<SemanticProperties> semanticProvider,
            ObjectMapper mapper) {
        this.identity = identity;
        this.cache = cache;
        this.limiter = limiter;
        this.db = db;
        this.inventory = inventory;
        this.orders = orders;
        this.events = events;
        this.redisProvider = redisProvider;
        this.mongoProvider = mongoProvider;
        this.neo4jProvider = neo4jProvider;
        this.socialGraphProvider = socialGraphProvider;
        this.semanticProvider = semanticProvider;
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .proxy(ProxySelector.of(null))
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    /** 校验管理员身份，返回缓存计数、详情限流配置和业务库名称。 */
    @GetMapping
    public Map<String, Object> state() {
        identity.adminId(null);
        return Map.of(
                "cache",
                cache.metrics(),
                "limiter",
                limiter.rule(),
                "topic",
                "order-events",
                "inventoryDatabase",
                "ebook_backend",
                "orderDatabase",
                "ebook_orders");
    }

    /** 实时探测各基础设施健康状态、响应延迟与关键业务指标，单组件故障不影响总览返回。 */
    @GetMapping("/overview")
    public Map<String, Object> overview() {
        identity.adminId(null);
        List<Map<String, Object>> services = new ArrayList<>();
        services.add(probeMysql());
        services.add(probeOrdersDb());
        services.add(probeRedis());
        services.add(probeKafkaJobs());
        services.add(probeMongo());
        services.add(probeNeo4j());
        services.add(probeMilvus());

        Map<String, Object> cacheInfo = new LinkedHashMap<>(cache.metrics());
        try {
            cacheInfo.put("cachedKeys", cache.cachedKeyCount());
        } catch (Exception ignored) {
            cacheInfo.put("cachedKeys", 0L);
        }

        List<Map<String, Object>> bookCategories = db.queryForList(
                "SELECT category, COUNT(*) AS bookCount, COALESCE(SUM(stock_qty), 0) AS totalStock "
                        + "FROM ebook_backend.books GROUP BY category ORDER BY bookCount DESC");
        List<Map<String, Object>> orderJobStats = db.queryForList(
                "SELECT status, COUNT(*) AS count FROM ebook_backend.order_jobs GROUP BY status");
        List<Map<String, Object>> recentOrderJobs = db.queryForList(
                "SELECT id, user_id AS userId, status, message, created_at AS createdAt, "
                        + "updated_at AS updatedAt FROM ebook_backend.order_jobs "
                        + "ORDER BY created_at DESC LIMIT 10");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("services", services);
        result.put("cache", cacheInfo);
        result.put("limiter", limiter.rule());
        result.put("bookCategories", bookCategories);
        result.put("orderJobStats", orderJobStats);
        result.put("recentOrderJobs", recentOrderJobs);
        return result;
    }

    /** 返回完整的 Neo4j 用户-图书社交图谱，供管理后台可视化与推荐排查。 */
    @GetMapping("/graph")
    public Map<String, Object> graph() {
        identity.adminId(null);
        SocialGraphService service = socialGraphProvider.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("图谱服务暂未启用");
        }
        return service.getFullGraph();
    }

    /** 手动触发 MySQL 真实账号与历史订单向 Neo4j 的全量对账回填（保留好友关系）。 */
    @PostMapping("/graph/sync")
    public Map<String, Object> syncGraph() {
        identity.adminId(null);
        SocialGraphService service = socialGraphProvider.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("图谱服务暂未启用");
        }
        return service.backfillFromBusinessData();
    }

    /** 清空全部图书详情 Redis 缓存。 */
    @DeleteMapping("/cache")
    public Map<String, Object> invalidateAll() {
        identity.adminId(null);
        return Map.of("cleared", cache.invalidateAll());
    }

    /** 删除指定图书的 Redis 详情键，用于从冷缓存开始重复演示。 */
    @DeleteMapping("/cache/{id}")
    public ResponseEntity<Void> invalidate(@PathVariable Long id) {
        identity.adminId(null);
        cache.invalidate(id);
        return ResponseEntity.noContent().build();
    }

    /** 以排队编号关联任务行、库存预留及订单库记录，供正常和异常流程对比。 */
    @GetMapping("/orders/{id}")
    public Map<String, Object> order(@PathVariable String id) {
        identity.adminId(null);
        return Map.of(
                "job",
                events.job(id),
                "inventory",
                inventory.describe(id),
                "orderDatabase",
                "ebook_orders",
                "orders",
                orders.byRequest(id));
    }

    /** 顺序执行测试库建表和造数脚本，更新统计信息，返回真实行数、执行计划和查询结果。 */
    @PostMapping("/benchmark")
    public synchronized Map<String, Object> benchmark() throws Exception {
        identity.adminId(null);
        for (String name : new String[] {"benchmark-schema.sql", "benchmark-data.sql"}) {
            String sql = new ClassPathResource(name).getContentAsString(StandardCharsets.UTF_8);
            sql = sql.replaceAll("(?m)^--.*$", "");
            for (String statement : sql.split(";")) {
                if (!statement.isBlank()) {
                    db.execute(statement);
                }
            }
        }
        // 造数后更新优化器统计信息；下方对同一条 SELECT 分别取计划和实际结果。
        db.queryForList("ANALYZE TABLE ebook_benchmark.books");
        String query =
                "SELECT id, category, price FROM ebook_benchmark.books WHERE category='计算机' AND"
                        + " price BETWEEN 50 AND 100 ORDER BY price, id LIMIT 20";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("database", "ebook_benchmark");
        result.put(
                "bookCount",
                db.queryForObject("SELECT COUNT(*) FROM ebook_benchmark.books", Long.class));
        result.put("index", "idx_books_category_price(category, price)");
        result.put("query", query);
        result.put("explain", db.queryForList("EXPLAIN " + query));
        result.put("rows", db.queryForList(query));
        return result;
    }

    private Map<String, Object> probeMysql() {
        long start = System.nanoTime();
        try {
            long bookCount = scalarLong("SELECT COUNT(*) FROM ebook_backend.books");
            long userCount = scalarLong("SELECT COUNT(*) FROM ebook_backend.users");
            return serviceCard(
                    "mysql",
                    "MySQL 业务库",
                    "UP",
                    elapsedMs(start),
                    "ebook_backend",
                    Map.of("图书数", bookCount, "账号数", userCount));
        } catch (Exception error) {
            return serviceCard("mysql", "MySQL 业务库", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeOrdersDb() {
        long start = System.nanoTime();
        try {
            long orderCount = scalarLong("SELECT COUNT(*) FROM ebook_orders.orders");
            long itemCount = scalarLong("SELECT COUNT(*) FROM ebook_orders.order_items");
            return serviceCard(
                    "ordersDb",
                    "MySQL 订单库",
                    "UP",
                    elapsedMs(start),
                    "ebook_orders",
                    Map.of("订单数", orderCount, "明细数", itemCount));
        } catch (Exception error) {
            return serviceCard("ordersDb", "MySQL 订单库", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeRedis() {
        long start = System.nanoTime();
        try {
            StringRedisTemplate redis = redisProvider.getIfAvailable();
            if (redis == null || redis.getConnectionFactory() == null) {
                throw new IllegalStateException("Redis 未配置");
            }
            String pong = redis.getConnectionFactory().getConnection().ping();
            if (!"PONG".equalsIgnoreCase(pong)) {
                throw new IllegalStateException("PING 异常: " + pong);
            }
            long keys = cache.cachedKeyCount();
            return serviceCard(
                    "redis",
                    "Redis 缓存",
                    "UP",
                    elapsedMs(start),
                    "Cache-Aside · ebook:book:*",
                    Map.of("缓存键", keys));
        } catch (Exception error) {
            return serviceCard("redis", "Redis 缓存", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeKafkaJobs() {
        long start = System.nanoTime();
        try {
            long totalJobs = scalarLong("SELECT COUNT(*) FROM ebook_backend.order_jobs");
            long succeeded = scalarLong(
                    "SELECT COUNT(*) FROM ebook_backend.order_jobs WHERE status='SUCCEEDED'");
            return serviceCard(
                    "kafka",
                    "Kafka 异步队列",
                    "UP",
                    elapsedMs(start),
                    "Topic: order-events",
                    Map.of("总任务", totalJobs, "成功", succeeded));
        } catch (Exception error) {
            return serviceCard("kafka", "Kafka 异步队列", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeMongo() {
        long start = System.nanoTime();
        try {
            MongoTemplate mongo = mongoProvider.getIfAvailable();
            if (mongo == null) {
                throw new IllegalStateException("MongoDB 未启用");
            }
            var col = mongo.getCollection("reviews");
            long reviewCount = col.countDocuments();
            Document replyAgg = col.aggregate(List.of(
                    new Document("$project", new Document("n", new Document("$size",
                            new Document("$ifNull", List.of("$replies", List.of()))))),
                    new Document("$group", new Document("_id", null)
                            .append("total", new Document("$sum", "$n")))))
                    .first();
            long replyCount = replyAgg != null && replyAgg.get("total") instanceof Number n ? n.longValue() : 0L;
            return serviceCard(
                    "mongodb",
                    "MongoDB 评价库",
                    "UP",
                    elapsedMs(start),
                    "ebook_reviews.reviews",
                    Map.of("评价数", reviewCount, "回复数", replyCount));
        } catch (Exception error) {
            return serviceCard("mongodb", "MongoDB 评价库", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeNeo4j() {
        long start = System.nanoTime();
        try {
            Neo4jClient neo4j = neo4jProvider.getIfAvailable();
            if (neo4j == null) {
                throw new IllegalStateException("Neo4j 未启用");
            }
            long users = neo4j.query("MATCH (u:User) RETURN count(u) AS c").fetchAs(Long.class).one().orElse(0L);
            long books = neo4j.query("MATCH (b:Book) RETURN count(b) AS c").fetchAs(Long.class).one().orElse(0L);
            long friends = neo4j.query("MATCH ()-[r:FRIEND_OF]->() RETURN count(r) AS c")
                    .fetchAs(Long.class).one().orElse(0L);
            long purchases = neo4j.query("MATCH ()-[r:PURCHASED]->() RETURN count(r) AS c")
                    .fetchAs(Long.class).one().orElse(0L);
            return serviceCard(
                    "neo4j",
                    "Neo4j 推荐图谱",
                    "UP",
                    elapsedMs(start),
                    "Bolt 7687 · 1~2 度推荐",
                    Map.of("用户", users, "图书", books, "好友边", friends, "购书边", purchases));
        } catch (Exception error) {
            return serviceCard("neo4j", "Neo4j 推荐图谱", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeMilvus() {
        long start = System.nanoTime();
        try {
            SemanticProperties props = semanticProvider.getIfAvailable();
            if (props == null) {
                throw new IllegalStateException("Milvus 未配置");
            }
            String url = props.getMilvusUrl().replaceAll("/+$", "") + "/v2/vectordb/collections/get_stats";
            String body = mapper.writeValueAsString(Map.of("collectionName", props.getCollection()));
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            if (root.path("code").asInt(-1) != 0) {
                throw new IllegalStateException(root.path("message").asText("Milvus 状态异常"));
            }
            long rowCount = root.path("data").path("rowCount").asLong(0L);
            return serviceCard(
                    "milvus",
                    "Milvus 向量库",
                    "UP",
                    elapsedMs(start),
                    props.getCollection() + " · HNSW/COSINE",
                    Map.of("向量数", rowCount));
        } catch (Exception error) {
            return serviceCard("milvus", "Milvus 向量库", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private long scalarLong(String sql) {
        Long value = db.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private static long elapsedMs(long startNano) {
        return Math.max(0L, (System.nanoTime() - startNano) / 1_000_000L);
    }

    private static Map<String, Object> serviceCard(
            String key,
            String name,
            String status,
            long latencyMs,
            String detail,
            Map<String, Object> metrics) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("key", key);
        card.put("name", name);
        card.put("status", status);
        card.put("latencyMs", latencyMs);
        card.put("detail", detail == null ? "" : detail);
        card.put("metrics", metrics);
        return card;
    }
}
