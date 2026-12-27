package com.ebook.backend.review;

import java.util.List;

/** 图书评价数据传输对象，持久化与聚合统计由独立评价中心（ebook-reviews）托管。 */
public record Review(String id, long bookId, String author, int rating, String text,
                     List<Reply> replies) {

    /** 一条回复保存回复人和文字，评分只属于顶层评价。 */
    public record Reply(String author, String text) {}
}
