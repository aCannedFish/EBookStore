package com.ebook.recommend.impl;

import com.ebook.recommend.BookRecommendationProjection;
import com.ebook.recommend.GraphRecommendService;
import com.ebook.recommend.UserGraphRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

/** 基于 Spring Data Neo4j 与 Neo4jClient 的社交购书图谱服务实现。 */
@Service
public class Neo4jGraphRecommendService implements GraphRecommendService {

    private static final Logger LOG = LoggerFactory.getLogger(Neo4jGraphRecommendService.class);

    private final UserGraphRepository userGraphRepository;
    private final Neo4jClient neo4j;

    public Neo4jGraphRecommendService(UserGraphRepository userGraphRepository, Neo4jClient neo4j) {
        this.userGraphRepository = userGraphRepository;
        this.neo4j = neo4j;
    }

    @Override
    public Map<String, Object> healthStats() {
        long userCount = neo4j.query("MATCH (u:User) RETURN count(u) AS c").fetchAs(Long.class).one().orElse(0L);
        long bookCount = neo4j.query("MATCH (b:Book) RETURN count(b) AS c").fetchAs(Long.class).one().orElse(0L);
        long friendshipCount = neo4j.query("MATCH ()-[r:FRIEND_OF]->() RETURN count(r) AS c")
                .fetchAs(Long.class).one().orElse(0L);
        long purchaseCount = neo4j.query("MATCH ()-[r:PURCHASED]->() RETURN count(r) AS c")
                .fetchAs(Long.class).one().orElse(0L);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("status", "ok");
        stats.put("database", "neo4j");
        stats.put("userCount", userCount);
        stats.put("bookCount", bookCount);
        stats.put("friendshipCount", friendshipCount);
        stats.put("purchaseCount", purchaseCount);
        return stats;
    }

    @Override
    public List<BookRecommendationProjection> recommendBooks(String username, int limit) {
        return userGraphRepository.findFriendRecommendations(username, limit);
    }

    @Override
    public Map<String, Object> getSocialCircleRaw(String username) {
        syncUser(username, username);
        Long purchasedCount = neo4j.query("""
                MATCH (u:User {username: $username})-[:PURCHASED]->(b:Book)
                RETURN count(DISTINCT b) AS count
                """)
                .bind(username).to("username")
                .fetchAs(Long.class)
                .one()
                .orElse(0L);

        Collection<Map<String, Object>> rawFriends = neo4j.query("""
                MATCH (u:User {username: $username})-[:FRIEND_OF]-(f:User)
                WHERE f <> u
                OPTIONAL MATCH (f)-[:PURCHASED]->(b:Book)
                RETURN DISTINCT f.username AS username,
                       coalesce(f.displayName, f.username) AS displayName,
                       count(DISTINCT b) AS purchasedCount
                ORDER BY f.username ASC
                """)
                .bind(username).to("username")
                .fetch()
                .all();

        List<Map<String, Object>> friends = new ArrayList<>();
        for (Map<String, Object> row : rawFriends) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("username", String.valueOf(row.get("username")));
            item.put("displayName", row.get("displayName"));
            item.put("purchasedCount", toLong(row.get("purchasedCount")));
            friends.add(item);
        }

        Collection<Map<String, Object>> rawSecond = neo4j.query("""
                MATCH (u:User {username: $username})-[:FRIEND_OF]-(m:User)-[:FRIEND_OF]-(f:User)
                WHERE f <> u AND NOT (u)-[:FRIEND_OF]-(f)
                OPTIONAL MATCH (f)-[:PURCHASED]->(b:Book)
                RETURN f.username AS username,
                       coalesce(f.displayName, f.username) AS displayName,
                       collect(DISTINCT m.username) AS mutualFriends,
                       count(DISTINCT b) AS purchasedCount
                ORDER BY size(mutualFriends) DESC, f.username ASC
                """)
                .bind(username).to("username")
                .fetch()
                .all();

        List<Map<String, Object>> secondDegree = new ArrayList<>();
        for (Map<String, Object> row : rawSecond) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("username", String.valueOf(row.get("username")));
            item.put("displayName", row.get("displayName"));
            item.put("mutualFriends", row.getOrDefault("mutualFriends", List.of()));
            item.put("purchasedCount", toLong(row.get("purchasedCount")));
            secondDegree.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("username", username);
        result.put("purchasedCount", purchasedCount);
        result.put("friends", friends);
        result.put("secondDegree", secondDegree);
        return result;
    }

    @Override
    public void addFriend(String username, String targetUsername) {
        syncUser(username, username);
        syncUser(targetUsername, targetUsername);
        neo4j.query("""
                MATCH (u:User {username: $username}), (t:User {username: $target})
                WHERE NOT (u)-[:FRIEND_OF]-(t)
                CREATE (u)-[:FRIEND_OF]->(t)
                """)
                .bindAll(Map.of("username", username, "target", targetUsername))
                .run();
    }

    @Override
    public void removeFriend(String username, String targetUsername) {
        neo4j.query("""
                MATCH (u:User {username: $username})-[r:FRIEND_OF]-(t:User {username: $target})
                DELETE r
                """)
                .bindAll(Map.of("username", username, "target", targetUsername))
                .run();
    }

    @Override
    public Map<String, Object> getFullGraphRaw() {
        Collection<Map<String, Object>> rawUsers = neo4j.query("""
                MATCH (u:User)
                OPTIONAL MATCH (u)-[:FRIEND_OF]-(f:User)
                WITH u, count(DISTINCT f) AS friendCount
                OPTIONAL MATCH (u)-[:PURCHASED]->(b:Book)
                RETURN u.username AS username,
                       coalesce(u.displayName, u.username) AS displayName,
                       friendCount,
                       count(DISTINCT b) AS purchaseCount
                ORDER BY u.username ASC
                """)
                .fetch()
                .all();

        List<Map<String, Object>> users = new ArrayList<>();
        for (Map<String, Object> row : rawUsers) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("username", String.valueOf(row.get("username")));
            node.put("displayName", row.get("displayName"));
            node.put("friendCount", toLong(row.get("friendCount")));
            node.put("purchaseCount", toLong(row.get("purchaseCount")));
            users.add(node);
        }

        Collection<Map<String, Object>> rawBooks = neo4j.query("""
                MATCH (b:Book)
                OPTIONAL MATCH (u:User)-[:PURCHASED]->(b)
                RETURN b.bookId AS bookId,
                       b.title AS title,
                       count(DISTINCT u) AS buyerCount
                ORDER BY b.bookId ASC
                """)
                .fetch()
                .all();

        List<Map<String, Object>> books = new ArrayList<>();
        for (Map<String, Object> row : rawBooks) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("bookId", toLong(row.get("bookId")));
            node.put("title", String.valueOf(row.get("title")));
            node.put("buyerCount", toLong(row.get("buyerCount")));
            books.add(node);
        }

        Collection<Map<String, Object>> rawFriendships = neo4j.query("""
                MATCH (a:User)-[:FRIEND_OF]-(b:User)
                WHERE a.username < b.username
                RETURN DISTINCT a.username AS source, b.username AS target
                ORDER BY source ASC, target ASC
                """)
                .fetch()
                .all();

        List<Map<String, Object>> friendships = rawFriendships.stream()
                .map(row -> {
                    Map<String, Object> edge = new LinkedHashMap<>();
                    edge.put("source", String.valueOf(row.get("source")));
                    edge.put("target", String.valueOf(row.get("target")));
                    return edge;
                })
                .toList();

        Collection<Map<String, Object>> rawPurchases = neo4j.query("""
                MATCH (u:User)-[:PURCHASED]->(b:Book)
                RETURN DISTINCT u.username AS username, b.bookId AS bookId, b.title AS title
                ORDER BY username ASC, bookId ASC
                """)
                .fetch()
                .all();

        List<Map<String, Object>> purchases = rawPurchases.stream()
                .map(row -> {
                    Map<String, Object> edge = new LinkedHashMap<>();
                    edge.put("username", String.valueOf(row.get("username")));
                    edge.put("bookId", toLong(row.get("bookId")));
                    edge.put("title", String.valueOf(row.get("title")));
                    return edge;
                })
                .toList();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("userCount", users.size());
        summary.put("bookCount", books.size());
        summary.put("friendshipCount", friendships.size());
        summary.put("purchaseCount", purchases.size());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", summary);
        payload.put("users", users);
        payload.put("books", books);
        payload.put("friendships", friendships);
        payload.put("purchases", purchases);
        return payload;
    }

    @Override
    public void syncUser(String username, String displayName) {
        if (username == null || username.isBlank()) {
            return;
        }
        String label = (displayName == null || displayName.isBlank()) ? username : displayName;
        neo4j.query("""
                MERGE (u:User {username: $username})
                SET u.displayName = $displayName
                """)
                .bindAll(Map.of("username", username, "displayName", label))
                .run();
    }

    @Override
    public void renameUser(String oldUsername, String newUsername) {
        if (oldUsername == null || newUsername == null || oldUsername.equals(newUsername)) {
            return;
        }
        neo4j.query("""
                MATCH (u:User {username: $oldUsername})
                SET u.username = $newUsername, u.displayName = $newUsername
                """)
                .bindAll(Map.of("oldUsername", oldUsername, "newUsername", newUsername))
                .run();
    }

    @Override
    public void syncPurchases(String username, List<BookRef> books) {
        if (username == null || username.isBlank() || books == null || books.isEmpty()) {
            return;
        }
        for (BookRef book : books) {
            neo4j.query("""
                    MERGE (u:User {username: $username})
                    ON CREATE SET u.displayName = $username
                    MERGE (b:Book {bookId: $bookId})
                    SET b.title = $title
                    MERGE (u)-[:PURCHASED]->(b)
                    """)
                    .bindAll(Map.of(
                            "username", username,
                            "bookId", book.bookId(),
                            "title", book.title()))
                    .run();
        }
    }

    @Override
    public synchronized Map<String, Object> backfill(List<UserRef> users, List<PurchaseRef> purchases) {
        List<UserRef> safeUsers = users == null ? List.of() : users;
        List<PurchaseRef> safePurchases = purchases == null ? List.of() : purchases;
        List<String> realUsernames = safeUsers.stream().map(UserRef::username).toList();

        for (UserRef user : safeUsers) {
            String displayName = (user.displayName() == null || user.displayName().isBlank())
                    ? user.username()
                    : user.displayName();
            neo4j.query("""
                    MERGE (u:User {username: $username})
                    SET u.displayName = $displayName
                    """)
                    .bindAll(Map.of("username", user.username(), "displayName", displayName))
                    .run();
        }
        if (!realUsernames.isEmpty()) {
            neo4j.query("""
                    MATCH (u:User)
                    WHERE NOT u.username IN $usernames
                    DETACH DELETE u
                    """)
                    .bind(realUsernames).to("usernames")
                    .run();
        }

        neo4j.query("MATCH ()-[r:PURCHASED]->() DELETE r").run();
        for (PurchaseRef row : safePurchases) {
            neo4j.query("""
                    MERGE (u:User {username: $username})
                    MERGE (b:Book {bookId: $bookId})
                    SET b.title = $title
                    MERGE (u)-[:PURCHASED]->(b)
                    """)
                    .bindAll(Map.of(
                            "username", row.username(),
                            "bookId", row.bookId(),
                            "title", row.title()))
                    .run();
        }
        neo4j.query("MATCH (b:Book) WHERE NOT ()-[:PURCHASED]->(b) DETACH DELETE b").run();

        Map<String, Object> summary = healthStats();
        summary.remove("status");
        summary.remove("database");
        LOG.info("Neo4j 业务数据回填完成：users={}, books={}, friendships={}, purchases={}",
                summary.get("userCount"), summary.get("bookCount"),
                summary.get("friendshipCount"), summary.get("purchaseCount"));
        return summary;
    }

    private static long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
