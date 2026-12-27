package com.ebook.backend.semantic;

/** 向量检索命中的图书候选记录。 */
public record VectorHit(long bookId, String title, String category, int price, double score) {
}
