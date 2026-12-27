package com.ebook.backend.recommend.impl;

import com.ebook.backend.entity.Book;
import com.ebook.backend.recommend.BookRecommendationProjection;
import com.ebook.backend.recommend.RecommendCenterClient;
import com.ebook.backend.recommend.RecommendService;
import com.ebook.backend.recommend.RecommendedBookResponse;
import com.ebook.backend.repository.BookRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 调用独立推荐中心（ebook-recommend）获取 1~2 度好友购书投影，并补全 MySQL 书目信息。 */
@Service
public class RecommendServiceImpl implements RecommendService {

    private final RecommendCenterClient recommendClient;
    private final BookRepository bookRepository;

    public RecommendServiceImpl(
            RecommendCenterClient recommendClient,
            BookRepository bookRepository) {
        this.recommendClient = recommendClient;
        this.bookRepository = bookRepository;
    }

    @Override
    public List<RecommendedBookResponse> recommendForUser(String username, int limit) {
        List<BookRecommendationProjection> projections =
                recommendClient.recommendBooks(username, limit);
        if (projections == null || projections.isEmpty()) {
            return List.of();
        }
        List<Long> bookIds = projections.stream()
                .map(BookRecommendationProjection::bookId)
                .toList();
        Map<Long, Book> booksById = bookRepository.findAllById(bookIds).stream()
                .collect(Collectors.toMap(Book::getId, Function.identity()));
        return projections.stream()
                .map(item -> toResponse(item, booksById.get(item.bookId())))
                .toList();
    }

    private RecommendedBookResponse toResponse(BookRecommendationProjection projection, Book book) {
        if (book == null) {
            return new RecommendedBookResponse(
                    projection.bookId(),
                    projection.title(),
                    "",
                    "",
                    0,
                    "",
                    "/assets/logo.svg",
                    "ok",
                    "有货",
                    0,
                    projection.friendPurchaseCount(),
                    projection.friendUsernames(),
                    projection.minDegree());
        }
        return new RecommendedBookResponse(
                book.getId(),
                book.getTitle(),
                book.getAuthor(),
                book.getCategory(),
                book.getPrice(),
                book.getIsbn(),
                book.getCoverUrl(),
                book.getStockType(),
                book.getStockText(),
                book.getStockQty(),
                projection.friendPurchaseCount(),
                projection.friendUsernames(),
                projection.minDegree());
    }
}
