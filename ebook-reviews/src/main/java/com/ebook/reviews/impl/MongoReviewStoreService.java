package com.ebook.reviews.impl;

import com.ebook.reviews.Review;
import com.ebook.reviews.ReviewStoreService;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 基于 MongoDB 文档模型与 $facet 聚合管道的评价服务实现。 */
@Service
public class MongoReviewStoreService implements ReviewStoreService, ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(MongoReviewStoreService.class);
    private static final Map<String, String> LEGACY_AUTHOR_MAP = new LinkedHashMap<>();

    static {
        LEGACY_AUTHOR_MAP.put("小林", "用户A");
        LEGACY_AUTHOR_MAP.put("阿宁", "用户B");
        LEGACY_AUTHOR_MAP.put("小周", "用户C");
        LEGACY_AUTHOR_MAP.put("小吴", "用户D");
        LEGACY_AUTHOR_MAP.put("小许", "用户E");
        LEGACY_AUTHOR_MAP.put("小陈", "用户F");
        LEGACY_AUTHOR_MAP.put("DefaultUser", "用户A");
    }

    private final MongoTemplate mongo;

    public MongoReviewStoreService(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            var collection = mongo.getCollection("reviews");
            collection.createIndex(Indexes.ascending("bookId"));
            for (var entry : LEGACY_AUTHOR_MAP.entrySet()) {
                renameAuthorInternal(entry.getKey(), entry.getValue());
            }
            LOG.info("MongoDB 评价索引与历史作者名迁移完成");
        } catch (Exception error) {
            LOG.warn("启动初始化 MongoDB 评价索引失败: {}", error.getMessage());
        }
    }

    @Override
    public Map<String, Object> healthStats() {
        var col = mongo.getCollection("reviews");
        long reviewCount = col.countDocuments();
        Document replyAgg = col.aggregate(List.of(
                        new Document("$project", new Document("n", new Document("$size",
                                new Document("$ifNull", List.of("$replies", List.of()))))),
                        new Document("$group", new Document("_id", null)
                                .append("total", new Document("$sum", "$n")))))
                .first();
        long replyCount = replyAgg != null && replyAgg.get("total") instanceof Number n
                ? n.longValue()
                : 0L;
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("status", "ok");
        stats.put("database", "ebook_reviews");
        stats.put("collection", "reviews");
        stats.put("reviewCount", reviewCount);
        stats.put("replyCount", replyCount);
        return stats;
    }

    @Override
    public int seed(Map<String, Long> isbnToBookId) throws IOException {
        if (isbnToBookId == null || isbnToBookId.isEmpty()) {
            return 0;
        }
        var collection = mongo.getCollection("reviews");
        collection.createIndex(Indexes.ascending("bookId"));
        for (var entry : LEGACY_AUTHOR_MAP.entrySet()) {
            renameAuthorInternal(entry.getKey(), entry.getValue());
        }
        int seeded = 0;
        for (Document sample : readArray("samples.json")) {
            String isbn = (String) sample.remove("isbn");
            String key = (String) sample.remove("sample");
            Long bookId = isbnToBookId.get(isbn);
            if (bookId == null) {
                continue;
            }
            sample.put("bookId", bookId);
            String id = "sample-" + bookId + "-" + key;
            var result = collection.updateOne(
                    new Document("_id", id),
                    new Document("$setOnInsert", sample),
                    new UpdateOptions().upsert(true));
            if (result.getUpsertedId() != null) {
                seeded++;
            }
        }
        return seeded;
    }

    @Override
    public List<Review> list(long bookId) {
        var query = Query.query(Criteria.where("bookId").is(bookId)).with(Sort.by("_id"));
        return mongo.find(query, Review.class);
    }

    @Override
    public Map<String, Object> statistics(long bookId) throws IOException {
        var pipeline = readArray("statistics.json");
        pipeline.getFirst().get("$match", Document.class).put("bookId", bookId);
        Document doc = mongo.getCollection("reviews").aggregate(pipeline).first();
        Map<String, Object> result = new LinkedHashMap<>();
        if (doc == null) {
            result.put("reviewCount", 0);
            result.put("averageRating", null);
            result.put("replyCount", 0);
        } else {
            result.put("reviewCount", doc.get("reviewCount"));
            result.put("averageRating", doc.get("averageRating"));
            result.put("replyCount", doc.get("replyCount"));
        }
        return result;
    }

    @Override
    public Review add(long bookId, String author, int rating, String text) {
        return mongo.insert(new Review(
                UUID.randomUUID().toString(),
                bookId,
                author,
                rating,
                text.strip(),
                List.of()));
    }

    @Override
    public void reply(long bookId, String id, String author, String text) {
        var query = Query.query(Criteria.where("_id").is(id).and("bookId").is(bookId));
        var result = mongo.updateFirst(
                query,
                new Update().push("replies", new Review.Reply(author, text.strip())),
                Review.class);
        if (result.getMatchedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该书下没有这条评价");
        }
    }

    @Override
    public void renameAuthor(String oldUsername, String newUsername) {
        if (oldUsername == null || newUsername == null || oldUsername.equals(newUsername)) {
            return;
        }
        renameAuthorInternal(oldUsername, newUsername);
    }

    private void renameAuthorInternal(String oldUsername, String newUsername) {
        var collection = mongo.getCollection("reviews");
        collection.updateMany(
                new Document("author", oldUsername),
                new Document("$set", new Document("author", newUsername)));
        collection.updateMany(
                new Document("replies.author", oldUsername),
                new Document("$set", new Document("replies.$[elem].author", newUsername)),
                new UpdateOptions().arrayFilters(List.of(new Document("elem.author", oldUsername))));
    }

    private List<Document> readArray(String filename) throws IOException {
        var resource = new ClassPathResource("reviews/" + filename);
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return Document.parse("{\"items\":" + json + "}").getList("items", Document.class);
    }
}
