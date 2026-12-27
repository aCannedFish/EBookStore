package com.ebook.backend.architecture.impl;

import com.ebook.backend.architecture.BookCache;
import com.ebook.backend.architecture.BookLimiter;
import com.ebook.backend.architecture.InventoryService;
import com.ebook.backend.architecture.OpsMonitorService;
import com.ebook.backend.architecture.OrderCenterClient;
import com.ebook.backend.architecture.OrderEvents;
import com.ebook.backend.semantic.SemanticProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 管理员系统运维与多库健康探测服务实现。 */
@Service
@Profile("!test")
public class OpsMonitorServiceImpl implements OpsMonitorService {
    private final BookCache cache;
    private final BookLimiter limiter;
    private final JdbcTemplate db;
    private final InventoryService inventory;
    private final OrderCenterClient orders;
    private final OrderEvents events;
    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final ObjectProvider<SemanticProperties> semanticProvider;
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final String ordersUrl;
    private final String reviewsUrl;
    private final String recommendUrl;
    private final String neo4jUsername;
    private final String neo4jPassword;

    public OpsMonitorServiceImpl(
            BookCache cache,
            BookLimiter limiter,
            JdbcTemplate db,
            InventoryService inventory,
            OrderCenterClient orders,
            OrderEvents events,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectProvider<SemanticProperties> semanticProvider,
            ObjectMapper mapper,
            @Value("${app.orders.url:http://127.0.0.1:8081}") String ordersUrl,
            @Value("${app.reviews.url:http://127.0.0.1:8082}") String reviewsUrl,
            @Value("${app.recommend.url:http://127.0.0.1:8083}") String recommendUrl,
            @Value("${app.neo4j.browser-username:neo4j}") String neo4jUsername,
            @Value("${app.neo4j.browser-password:}") String neo4jPassword) {
        this.cache = cache;
        this.limiter = limiter;
        this.db = db;
        this.inventory = inventory;
        this.orders = orders;
        this.events = events;
        this.redisProvider = redisProvider;
        this.semanticProvider = semanticProvider;
        this.mapper = mapper;
        this.ordersUrl = ordersUrl.replaceAll("/+$", "");
        this.reviewsUrl = reviewsUrl.replaceAll("/+$", "");
        this.recommendUrl = recommendUrl.replaceAll("/+$", "");
        this.neo4jUsername = neo4jUsername;
        this.neo4jPassword = neo4jPassword;
        this.http = HttpClient.newBuilder()
                .proxy(ProxySelector.of(null))
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @Override
    public Map<String, Object> state() {
        return Map.of(
                "cache", cache.metrics(),
                "limiter", limiter.rule(),
                "topic", "order-events",
                "inventoryDatabase", "ebook_backend",
                "orderDatabase", "ebook_orders");
    }

    @Override
    public Map<String, Object> overview() {
        List<Map<String, Object>> services = new ArrayList<>();
        services.add(probeMysql());
        services.add(probeOrdersDb());
        services.add(probeRedis());
        services.add(probeKafkaJobs());
        services.add(probeMongo());
        services.add(probeNeo4j());
        services.add(probeMilvus());
        services.add(probeAgent());
        services.add(probeEmbedding());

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
        result.put("consoles", consoles());
        result.put("cache", cacheInfo);
        result.put("limiter", limiter.rule());
        result.put("bookCategories", bookCategories);
        result.put("orderJobStats", orderJobStats);
        result.put("recentOrderJobs", recentOrderJobs);
        return result;
    }

    @Override
    public List<Map<String, Object>> consoles() {
        String encodedUser = URLEncoder.encode(neo4jUsername, StandardCharsets.UTF_8);
        Map<String, Object> swagger = new LinkedHashMap<>();
        swagger.put("key", "swagger");
        swagger.put("name", "Swagger UI");
        swagger.put("subtitle", "OpenAPI 3.0 独立文档");
        swagger.put("url", "http://127.0.0.1:8080/swagger-auth.html");
        swagger.put("autoAuth", "token");
        swagger.put("hint", "自动携带当前 Token 完成 Authorize");

        Map<String, Object> neo4j = new LinkedHashMap<>();
        neo4j.put("key", "neo4j");
        neo4j.put("name", "Neo4j Browser");
        neo4j.put("subtitle", "图数据库控制台");
        neo4j.put("url", "http://127.0.0.1:7474/browser/?connectURL=neo4j%3A%2F%2F" + encodedUser + "%40127.0.0.1%3A7687");
        neo4j.put("autoAuth", "clipboard");
        neo4j.put("username", neo4jUsername);
        neo4j.put("password", neo4jPassword);
        neo4j.put("hint", "已预填地址与用户名，打开时自动复制密码");

        Map<String, Object> milvus = new LinkedHashMap<>();
        milvus.put("key", "milvus");
        milvus.put("name", "Milvus · Attu");
        milvus.put("subtitle", "向量数据库控制台");
        milvus.put("url", "http://127.0.0.1:3000/");
        milvus.put("autoAuth", "prefilled");
        milvus.put("address", "milvus:19530");
        milvus.put("hint", "已预填 milvus:19530，免密点击 Connect");

        return List.of(swagger, neo4j, milvus);
    }

    @Override
    public Map<String, Object> invalidateAllCache() {
        return Map.of("cleared", cache.invalidateAll());
    }

    @Override
    public void invalidateCache(Long bookId) {
        cache.invalidate(bookId);
    }

    @Override
    public Map<String, Object> traceOrder(String requestId) {
        return Map.of(
                "job", events.job(requestId),
                "inventory", inventory.describe(requestId),
                "orderDatabase", "ebook_orders",
                "orders", orders.byRequest(requestId));
    }

    @Override
    public synchronized Map<String, Object> runBenchmark() throws Exception {
        for (String name : new String[] {"benchmark-schema.sql", "benchmark-data.sql"}) {
            String sql = new ClassPathResource(name).getContentAsString(StandardCharsets.UTF_8);
            sql = sql.replaceAll("(?m)^--.*$", "");
            for (String statement : sql.split(";")) {
                if (!statement.isBlank()) {
                    db.execute(statement);
                }
            }
        }
        db.queryForList("ANALYZE TABLE ebook_benchmark.books");
        String query =
                "SELECT id, category, price FROM ebook_benchmark.books WHERE category='计算机' AND"
                        + " price BETWEEN 50 AND 100 ORDER BY price, id LIMIT 20";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("database", "ebook_benchmark");
        result.put("bookCount", db.queryForObject("SELECT COUNT(*) FROM ebook_benchmark.books", Long.class));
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
            return serviceCard("mysql", "MySQL 业务库", "UP", elapsedMs(start), "ebook_backend",
                    Map.of("图书数", bookCount, "账号数", userCount));
        } catch (Exception error) {
            return serviceCard("mysql", "MySQL 业务库", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeOrdersDb() {
        long start = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(ordersUrl + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("订单中心 HTTP " + resp.statusCode());
            }
            long orderCount = scalarLong("SELECT COUNT(*) FROM ebook_orders.orders");
            long itemCount = scalarLong("SELECT COUNT(*) FROM ebook_orders.order_items");
            return serviceCard("ordersDb", "订单中心 · MySQL", "UP", elapsedMs(start),
                    "ebook-orders:8081 · ebook_orders",
                    Map.of("订单数", orderCount, "明细数", itemCount));
        } catch (Exception error) {
            return serviceCard("ordersDb", "订单中心 · MySQL", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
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
            return serviceCard("redis", "Redis 缓存", "UP", elapsedMs(start), "Cache-Aside · ebook:book:*",
                    Map.of("缓存键", cache.cachedKeyCount()));
        } catch (Exception error) {
            return serviceCard("redis", "Redis 缓存", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeKafkaJobs() {
        long start = System.nanoTime();
        try {
            long totalJobs = scalarLong("SELECT COUNT(*) FROM ebook_backend.order_jobs");
            long succeeded = scalarLong("SELECT COUNT(*) FROM ebook_backend.order_jobs WHERE status='SUCCEEDED'");
            return serviceCard("kafka", "Kafka 异步队列", "UP", elapsedMs(start), "Topic: order-events",
                    Map.of("总任务", totalJobs, "成功", succeeded));
        } catch (Exception error) {
            return serviceCard("kafka", "Kafka 异步队列", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeMongo() {
        long start = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(reviewsUrl + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("评价中心 HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            long reviewCount = root.path("reviewCount").asLong(0L);
            long replyCount = root.path("replyCount").asLong(0L);
            return serviceCard("mongodb", "评价中心 · MongoDB", "UP", elapsedMs(start),
                    "ebook-reviews:8082 · ebook_reviews",
                    Map.of("评价数", reviewCount, "回复数", replyCount));
        } catch (Exception error) {
            return serviceCard("mongodb", "评价中心 · MongoDB", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeNeo4j() {
        long start = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(recommendUrl + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("推荐中心 HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            long users = root.path("userCount").asLong(0L);
            long books = root.path("bookCount").asLong(0L);
            long friends = root.path("friendshipCount").asLong(0L);
            long purchases = root.path("purchaseCount").asLong(0L);
            return serviceCard("neo4j", "推荐中心 · Neo4j", "UP", elapsedMs(start),
                    "ebook-recommend:8083 · Bolt 7687",
                    Map.of("用户", users, "图书", books, "好友边", friends, "购书边", purchases));
        } catch (Exception error) {
            return serviceCard("neo4j", "推荐中心 · Neo4j", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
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
            return serviceCard("milvus", "Milvus 向量库", "UP", elapsedMs(start),
                    props.getCollection() + " · HNSW/COSINE", Map.of("向量数", rowCount));
        } catch (Exception error) {
            return serviceCard("milvus", "Milvus 向量库", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private String agentBaseUrl() {
        SemanticProperties props = semanticProvider.getIfAvailable();
        if (props == null || props.getEmbeddingUrl() == null || props.getEmbeddingUrl().isBlank()) {
            return "http://127.0.0.1:8000";
        }
        return props.getEmbeddingUrl().trim().replaceAll("/v1/embeddings/?$", "").replaceAll("/+$", "");
    }

    private Map<String, Object> probeAgent() {
        long start = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(agentBaseUrl() + "/api/assistant/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            String modelMode = root.path("modelMode").asText("unknown");
            boolean configured = root.path("configured").asBoolean(modelMode.startsWith("remote:"));
            int toolCount = root.path("tools").isArray() ? root.path("tools").size() : 0;
            Map<String, Object> metrics = new LinkedHashMap<>();
            metrics.put("模式", configured ? "远程模型" : "离线规则");
            metrics.put("工具数", toolCount);
            return serviceCard("agent", "Agent 客服助手", "UP", elapsedMs(start), modelMode, metrics);
        } catch (Exception error) {
            return serviceCard("agent", "Agent 客服助手", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
        }
    }

    private Map<String, Object> probeEmbedding() {
        long start = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(agentBaseUrl() + "/v1/embeddings/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            String model = root.path("model").asText("unknown");
            String mode = root.path("mode").asText("local");
            int dimensions = root.path("dimensions").asInt(0);
            boolean loaded = root.path("loaded").asBoolean(false);
            Map<String, Object> metrics = new LinkedHashMap<>();
            metrics.put("维度", dimensions);
            metrics.put("权重", loaded ? "已加载" : "待加载");
            return serviceCard("embedding", "文本实时向量化", "UP", elapsedMs(start),
                    model + " · " + mode, metrics);
        } catch (Exception error) {
            return serviceCard("embedding", "文本实时向量化", "DOWN", elapsedMs(start), error.getMessage(), Map.of());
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
