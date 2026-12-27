package com.ebook.backend.review;

import java.io.IOException;
import java.util.List;
import org.bson.Document;

/** 图书评价与嵌套回复服务契约。 */
public interface ReviewService {

    /** 返回指定图书的评价列表及其嵌套回复。 */
    List<Review> list(long bookId);

    /** 通过聚合管道计算指定图书的评价数、平均分与回复总数。 */
    Document statistics(long bookId) throws IOException;

    /** 新增一条图书评价。 */
    Review add(long bookId, String author, int rating, String text);

    /** 向指定评价追加一条嵌套回复。 */
    void reply(long bookId, String id, String author, String text);

    /** 账号改名时同步更新历史评价与回复中的作者名。 */
    void renameAuthor(String oldUsername, String newUsername);
}
