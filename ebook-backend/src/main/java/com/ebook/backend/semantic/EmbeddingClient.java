package com.ebook.backend.semantic;

import java.util.List;

/** 文本向量化客户端契约。 */
public interface EmbeddingClient {

    /** 将单条自然语言查询编码为浮点向量。 */
    List<Double> embed(String text);
}
