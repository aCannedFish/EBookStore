package com.ebook.reviews;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** MongoDB 评价存储与聚合统计服务契约。 */
public interface ReviewStoreService {

    /** 返回 MongoDB reviews 集合健康状态与文档统计。 */
    Map<String, Object> healthStats();

    /** 根据书城传入的 ISBN -> bookId 映射幂等写入样例评价。 */
    int seed(Map<String, Long> isbnToBookId) throws IOException;

    /** 返回指定图书的评价列表及其嵌套回复。 */
    List<Review> list(long bookId);

    /** 通过聚合管道计算指定图书的评价数、平均分与回复总数。 */
    Map<String, Object> statistics(long bookId) throws IOException;

    /** 新增一条图书评价。 */
    Review add(long bookId, String author, int rating, String text);

    /** 向指定评价追加一条嵌套回复。 */
    void reply(long bookId, String id, String author, String text);

    /** 账号改名时同步更新历史评价与回复中的作者名。 */
    void renameAuthor(String oldUsername, String newUsername);
}
