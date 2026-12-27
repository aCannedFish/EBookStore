package com.ebook.backend.recommend;

import java.util.List;
import java.util.Map;

/** 维护 MySQL 业务库与 Neo4j 社交购书图谱同步及查询的服务契约。 */
public interface SocialGraphService {

    /** 从 MySQL 业务库全量对账并回填 Neo4j（保留 FRIEND_OF 社交关系）。 */
    Map<String, Object> backfillFromBusinessData();

    /** 注册或初始化账号时同步 User 节点。 */
    void syncUser(String username, String displayName);

    /** 修改用户名时迁移图谱节点标识。 */
    void renameUser(String oldUsername, String newUsername);

    /** 下单成功后同步用户与所购图书的 PURCHASED 关系。 */
    void syncPurchases(String username, List<Long> bookIds);

    /** 读取指定用户的 1 度好友、2 度推荐好友与可添加用户列表。 */
    Map<String, Object> getSocialCircle(String username);

    /** 为当前用户添加一条真实的 FRIEND_OF 关系。 */
    Map<String, Object> addFriend(String username, String targetUsername);

    /** 删除当前用户与指定书友之间的 FRIEND_OF 关系。 */
    Map<String, Object> removeFriend(String username, String targetUsername);

    /** 查询 Neo4j 中的完整用户-图书图谱并补齐 MySQL 元数据。 */
    Map<String, Object> getFullGraph();
}
