package com.ebook.recommend;

import java.util.List;
import java.util.Map;

/** Neo4j 社交购书图谱与多跳推荐服务契约。 */
public interface GraphRecommendService {

    record BookRef(long bookId, String title) {}

    record UserRef(String username, String displayName) {}

    record PurchaseRef(String username, long bookId, String title) {}

    /** 返回图谱节点与关系统计，供健康检查与运维探测使用。 */
    Map<String, Object> healthStats();

    /** 基于 1~2 度无向 FRIEND_OF 遍历计算好友购书推荐投影。 */
    List<BookRecommendationProjection> recommendBooks(String username, int limit);

    /** 查询指定用户的原始社交圈数据（1 度好友、2 度推荐好友与已购书数）。 */
    Map<String, Object> getSocialCircleRaw(String username);

    /** 建立双向无向等价的 1 度 FRIEND_OF 关系（幂等）。 */
    void addFriend(String username, String targetUsername);

    /** 解除 1 度 FRIEND_OF 关系。 */
    void removeFriend(String username, String targetUsername);

    /** 导出图库全量用户、图书、好友边和购书边。 */
    Map<String, Object> getFullGraphRaw();

    /** 幂等创建或更新用户节点。 */
    void syncUser(String username, String displayName);

    /** 账号改名时更新用户节点标识。 */
    void renameUser(String oldUsername, String newUsername);

    /** 幂等追加用户购书关系。 */
    void syncPurchases(String username, List<BookRef> books);

    /** 以业务库全量用户与有效购买记录回填 Neo4j（保留 FRIEND_OF 边，清理孤儿节点）。 */
    Map<String, Object> backfill(List<UserRef> users, List<PurchaseRef> purchases);
}
