package com.ebook.recommend;

import java.util.List;

/** Neo4j 多跳好友购书推荐 Cypher 投影结果。 */
public record BookRecommendationProjection(
        Long bookId,
        String title,
        long friendPurchaseCount,
        List<String> friendUsernames,
        int minDegree) {
}
