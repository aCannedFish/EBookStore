package com.ebook.backend.semantic;

import java.util.List;

/** AI 语义搜书服务契约。 */
public interface SemanticSearchService {

    /** 对自然语言查询执行向量召回、标量过滤并补全 MySQL 图书元数据。 */
    List<SemanticBookResponse> search(String query, String category, Integer maxPrice, int topK);
}
