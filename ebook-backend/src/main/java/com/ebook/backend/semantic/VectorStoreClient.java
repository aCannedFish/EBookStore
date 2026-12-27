package com.ebook.backend.semantic;

import java.util.List;

/** 向量数据库检索客户端契约。 */
public interface VectorStoreClient {

    /** 执行 Top-K 近似最近邻检索，支持分类与最高价格标量过滤。 */
    List<VectorHit> search(List<Double> vector, int topK, String category, Integer maxPrice);
}
