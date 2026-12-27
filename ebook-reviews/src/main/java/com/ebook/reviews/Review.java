package com.ebook.reviews;

import java.util.List;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.MongoId;

/** 一条评价对应一个 MongoDB 文档，bookId 对应书城的图书主键，回复内嵌保存在评价中。 */
@Document("reviews")
public record Review(
        @MongoId String id,
        long bookId,
        String author,
        int rating,
        String text,
        List<Reply> replies) {

    /** 一条回复保存回复人与正文，评分仅属于顶层评价。 */
    public record Reply(String author, String text) {}
}
