package com.ebook.backend.review.impl;

import com.ebook.backend.entity.Book;
import com.ebook.backend.exception.ResourceNotFoundException;
import com.ebook.backend.repository.BookRepository;
import com.ebook.backend.repository.UserRepository;
import com.ebook.backend.review.Review;
import com.ebook.backend.review.ReviewCenterClient;
import com.ebook.backend.review.ReviewService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 通过内部 HTTP RPC 委托独立评价中心（ebook-reviews）的评价服务实现。 */
@Service
@Profile("!test")
@ConditionalOnProperty(name = "app.reviews.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewServiceImpl implements ReviewService, ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(ReviewServiceImpl.class);

    private final ReviewCenterClient reviewClient;
    private final BookRepository books;
    private final UserRepository users;

    /** 图书与用户存在性校验由书城 MySQL 完成，评价持久化与聚合统计由 ebook-reviews 负责。 */
    public ReviewServiceImpl(
            ReviewCenterClient reviewClient,
            BookRepository books,
            UserRepository users) {
        this.reviewClient = reviewClient;
        this.books = books;
        this.users = users;
    }

    /** 启动时将本机 MySQL 的 ISBN -> bookId 映射推送到评价中心，幂等初始化样例书评。 */
    @Override
    public void run(ApplicationArguments args) {
        try {
            Map<String, Long> isbnToBookId = new LinkedHashMap<>();
            for (Book book : books.findAll()) {
                if (book.getIsbn() != null && !book.getIsbn().isBlank()) {
                    isbnToBookId.put(book.getIsbn(), book.getId());
                }
            }
            if (!isbnToBookId.isEmpty()) {
                Map<String, Object> result = reviewClient.seed(isbnToBookId);
                LOG.info("评价中心样例数据校验完成：{}", result);
            }
        } catch (Exception error) {
            LOG.warn("启动时同步评价中心样例数据失败: {}", error.getMessage());
        }
    }

    @Override
    public void renameAuthor(String oldUsername, String newUsername) {
        if (oldUsername == null || newUsername == null || oldUsername.equals(newUsername)) {
            return;
        }
        try {
            reviewClient.renameAuthor(oldUsername, newUsername);
        } catch (Exception error) {
            LOG.warn("同步更新评价中心作者名失败（{} -> {}）: {}",
                    oldUsername, newUsername, error.getMessage());
        }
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
    public Map<String, Object> statistics(long bookId) {
        requireBook(bookId);
        return reviewClient.statistics(bookId);
    }

    @Override
    public List<Review> list(long bookId) {
        requireBook(bookId);
        return reviewClient.list(bookId);
    }

    @Override
    public Review add(long bookId, String author, int rating, String text) {
        requireBook(bookId);
        requireUser(author);
        return reviewClient.add(bookId, author, rating, text.strip());
    }

    @Override
    public void reply(long bookId, String id, String author, String text) {
        requireBook(bookId);
        requireUser(author);
        reviewClient.reply(bookId, id, author, text.strip());
    }
}
