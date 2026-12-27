package com.ebook.backend.review.impl;

import com.ebook.backend.exception.ResourceNotFoundException;
import com.ebook.backend.repository.BookRepository;
import com.ebook.backend.repository.UserRepository;
import com.ebook.backend.review.Review;
import com.ebook.backend.review.ReviewService;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/** 基于 MongoDB 文档模型与聚合管道的评价服务实现。 */
@Service
@Profile("!test")
@ConditionalOnProperty(name = "app.reviews.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewServiceImpl implements ReviewService, ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(ReviewServiceImpl.class);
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
    private final BookRepository books;
    private final UserRepository users;

    /** 图书与用户身份均取自书城 MySQL，评论正文与统计由 MongoDB 提供。 */
    public ReviewServiceImpl(MongoTemplate mongo, BookRepository books, UserRepository users) {
        this.mongo = mongo;
        this.books = books;
        this.users = users;
    }

    /** 迁移旧版虚构昵称并按 ISBN 绑定本机实际书号，保留用户后续追加的回复。 */
    @Override
    public void run(ApplicationArguments args) throws IOException {
        var collection = mongo.getCollection("reviews");
        collection.createIndex(Indexes.ascending("bookId"));
        for (var entry : LEGACY_AUTHOR_MAP.entrySet()) {
            renameAuthorInternal(entry.getKey(), entry.getValue());
        }
        for (Document sample : readArray("samples.json")) {
            String isbn = (String) sample.remove("isbn");
            String key = (String) sample.remove("sample");
            books.findByIsbn(isbn).ifPresent(book -> {
                sample.put("bookId", book.getId());
                String id = "sample-" + book.getId() + "-" + key;
                collection.updateOne(new Document("_id", id), new Document("$setOnInsert", sample),
                        new UpdateOptions().upsert(true));
            });
        }
    }

    @Override
    public void renameAuthor(String oldUsername, String newUsername) {
        if (oldUsername == null || newUsername == null || oldUsername.equals(newUsername)) {
            return;
        }
        try {
            renameAuthorInternal(oldUsername, newUsername);
        } catch (Exception error) {
            LOG.warn("同步更新 MongoDB 评论作者名失败（{} -> {}）: {}",
                    oldUsername, newUsername, error.getMessage());
        }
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

    private void requireBook(long bookId) {
        if (!books.existsById(bookId)) {
            throw new ResourceNotFoundException("图书不存在");
        }
    }

    private void requireUser(String username) {
        if (username == null || username.isBlank() || users.findByUsername(username).isEmpty()) {
            throw new ResourceNotFoundException("用户不存在：" + username);
        }
    }

    @Override
    public Document statistics(long bookId) throws IOException {
        requireBook(bookId);
        var pipeline = readArray("statistics.json");
        pipeline.getFirst().get("$match", Document.class).put("bookId", bookId);
        return mongo.getCollection("reviews").aggregate(pipeline).first();
    }

    @Override
    public List<Review> list(long bookId) {
        requireBook(bookId);
        var query = Query.query(Criteria.where("bookId").is(bookId)).with(Sort.by("_id"));
        return mongo.find(query, Review.class);
    }

    @Override
    public Review add(long bookId, String author, int rating, String text) {
        requireBook(bookId);
        requireUser(author);
        return mongo.insert(new Review(UUID.randomUUID().toString(), bookId, author, rating,
                text.strip(), List.of()));
    }

    @Override
    public void reply(long bookId, String id, String author, String text) {
        requireBook(bookId);
        requireUser(author);
        var query = Query.query(Criteria.where("_id").is(id).and("bookId").is(bookId));
        var result = mongo.updateFirst(query, new Update().push("replies", new Review.Reply(author, text.strip())),
                Review.class);
        if (result.getMatchedCount() == 0) {
            throw new ResourceNotFoundException("该书下没有这条评价");
        }
    }
}
