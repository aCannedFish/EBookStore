package com.ebook.backend.recommend.impl;

import com.ebook.backend.entity.Book;
import com.ebook.backend.entity.User;
import com.ebook.backend.exception.ResourceNotFoundException;
import com.ebook.backend.recommend.SocialGraphService;
import com.ebook.backend.repository.BookRepository;
import com.ebook.backend.repository.UserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 基于 Neo4jClient 与 MySQL 仓储的社交购书图谱同步服务实现。 */
@Service
public class SocialGraphServiceImpl implements SocialGraphService {

    private static final Logger LOG = LoggerFactory.getLogger(SocialGraphServiceImpl.class);

    private final Neo4jClient neo4j;
    private final UserRepository userRepository;
    private final BookRepository bookRepository;
    private final JdbcTemplate jdbc;

    public SocialGraphServiceImpl(
            Neo4jClient neo4j,
            UserRepository userRepository,
            BookRepository bookRepository,
            JdbcTemplate jdbc) {
        this.neo4j = neo4j;
        this.userRepository = userRepository;
        this.bookRepository = bookRepository;
        this.jdbc = jdbc;
    }

    @Override
    public synchronized Map<String, Object> backfillFromBusinessData() {
        List<User> allUsers = userRepository.findAll();
        List<String> realUsernames = allUsers.stream()
                .map(User::getUsername)
                .toList();

        for (User user : allUsers) {
            String displayName = "admin".equals(user.getUsername()) ? "系统管理员" : user.getUsername();
            neo4j.query("""
                    MERGE (u:User {username: $username})
                    SET u.displayName = $displayName
                    """)
                    .bindAll(Map.of("username", user.getUsername(), "displayName", displayName))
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

        List<Map<String, Object>> realPurchases = jdbc.queryForList("""
                SELECT DISTINCT u.username AS username, oi.book_id AS bookId, b.title AS title
                FROM ebook_orders.orders o
                JOIN ebook_orders.order_items oi ON oi.order_id = o.id
                JOIN ebook_backend.users u ON u.id = o.user_id
                JOIN ebook_backend.books b ON b.id = oi.book_id
                WHERE o.status <> 'cancelled'
                ORDER BY u.username, oi.book_id
                """);

        neo4j.query("MATCH ()-[r:PURCHASED]->() DELETE r").run();
        for (Map<String, Object> row : realPurchases) {
            String username = String.valueOf(row.get("username"));
            long bookId = toLong(row.get("bookId"));
            String title = String.valueOf(row.get("title"));
            neo4j.query("""
                    MERGE (u:User {username: $username})
                    MERGE (b:Book {bookId: $bookId})
                    SET b.title = $title
                    MERGE (u)-[:PURCHASED]->(b)
                    """)
                    .bindAll(Map.of("username", username, "bookId", bookId, "title", title))
                    .run();
        }
        neo4j.query("MATCH (b:Book) WHERE NOT ()-[:PURCHASED]->(b) DETACH DELETE b").run();

        long userCount = neo4j.query("MATCH (u:User) RETURN count(u) AS c").fetchAs(Long.class).one().orElse(0L);
        long bookCount = neo4j.query("MATCH (b:Book) RETURN count(b) AS c").fetchAs(Long.class).one().orElse(0L);
        long friendshipCount = neo4j.query("MATCH ()-[r:FRIEND_OF]->() RETURN count(r) AS c")
                .fetchAs(Long.class).one().orElse(0L);
        long purchaseCount = neo4j.query("MATCH ()-[r:PURCHASED]->() RETURN count(r) AS c")
                .fetchAs(Long.class).one().orElse(0L);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("userCount", userCount);
        summary.put("bookCount", bookCount);
        summary.put("friendshipCount", friendshipCount);
        summary.put("purchaseCount", purchaseCount);
        LOG.info("Neo4j 业务数据回填完成：users={}, books={}, friendships={}, purchases={}",
                userCount, bookCount, friendshipCount, purchaseCount);
        return summary;
    }

    @Override
    public void syncUser(String username, String displayName) {
        if (username == null || username.isBlank()) {
            return;
        }
        String label = (displayName == null || displayName.isBlank()) ? username : displayName;
        try {
            neo4j.query("""
                    MERGE (u:User {username: $username})
                    SET u.displayName = $displayName
                    """)
                    .bindAll(Map.of("username", username, "displayName", label))
                    .run();
        } catch (Exception error) {
            LOG.warn("同步用户节点到 Neo4j 失败（username={}）: {}", username, error.getMessage());
        }
    }

    @Override
    public void renameUser(String oldUsername, String newUsername) {
        if (oldUsername == null || newUsername == null || oldUsername.equals(newUsername)) {
            return;
        }
        try {
            neo4j.query("""
                    MATCH (u:User {username: $oldUsername})
                    SET u.username = $newUsername, u.displayName = $newUsername
                    """)
                    .bindAll(Map.of("oldUsername", oldUsername, "newUsername", newUsername))
                    .run();
        } catch (Exception error) {
            LOG.warn("更新 Neo4j 用户名失败（{} -> {}）: {}", oldUsername, newUsername, error.getMessage());
        }
    }

    @Override
    public void syncPurchases(String username, List<Long> bookIds) {
        if (username == null || username.isBlank() || bookIds == null || bookIds.isEmpty()) {
            return;
        }
        try {
            List<Book> books = bookRepository.findAllById(bookIds);
            for (Book book : books) {
                neo4j.query("""
                        MERGE (u:User {username: $username})
                        ON CREATE SET u.displayName = $username
                        MERGE (b:Book {bookId: $bookId})
                        SET b.title = $title
                        MERGE (u)-[:PURCHASED]->(b)
                        """)
                        .bindAll(Map.of(
                                "username", username,
                                "bookId", book.getId(),
                                "title", book.getTitle()))
                        .run();
            }
        } catch (Exception error) {
            LOG.warn("同步购书关系到 Neo4j 失败（username={}）: {}", username, error.getMessage());
        }
    }

    @Override
    public Map<String, Object> getSocialCircle(String username) {
        syncUser(username, username);
        Map<String, User> usersByName = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getUsername, Function.identity(), (a, b) -> a));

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

        Set<String> directNames = new LinkedHashSet<>();
        List<Map<String, Object>> friends = new ArrayList<>();
        for (Map<String, Object> row : rawFriends) {
            String friendName = String.valueOf(row.get("username"));
            directNames.add(friendName);
            User entity = usersByName.get(friendName);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("username", friendName);
            item.put("displayName", row.get("displayName"));
            item.put("level", entity != null ? entity.getLevel() : "普通用户");
            item.put("signature", entity != null && entity.getSignature() != null ? entity.getSignature() : "");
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
            String name = String.valueOf(row.get("username"));
            User entity = usersByName.get(name);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("username", name);
            item.put("displayName", row.get("displayName"));
            item.put("level", entity != null ? entity.getLevel() : "普通用户");
            item.put("signature", entity != null && entity.getSignature() != null ? entity.getSignature() : "");
            item.put("mutualFriends", row.getOrDefault("mutualFriends", List.of()));
            item.put("purchasedCount", toLong(row.get("purchasedCount")));
            secondDegree.add(item);
        }

        List<Map<String, Object>> candidates = usersByName.values().stream()
                .filter(user -> Boolean.TRUE.equals(user.getEnabled()))
                .filter(user -> !user.getUsername().equals(username))
                .filter(user -> !directNames.contains(user.getUsername()))
                .sorted((a, b) -> a.getUsername().compareTo(b.getUsername()))
                .map(user -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("username", user.getUsername());
                    item.put("level", user.getLevel());
                    item.put("signature", user.getSignature() == null ? "" : user.getSignature());
                    return item;
                })
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("username", username);
        result.put("purchasedCount", purchasedCount);
        result.put("friends", friends);
        result.put("secondDegree", secondDegree);
        result.put("candidates", candidates);
        return result;
    }

    @Override
    public Map<String, Object> addFriend(String username, String targetUsername) {
        String target = targetUsername == null ? "" : targetUsername.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("请选择要添加的书友");
        }
        if (username.equals(target)) {
            throw new IllegalArgumentException("不能将自己添加为好友");
        }
        User targetUser = userRepository.findByUsername(target)
                .orElseThrow(() -> new ResourceNotFoundException("用户不存在：" + target));
        if (Boolean.FALSE.equals(targetUser.getEnabled())) {
            throw new IllegalArgumentException("该账号已被禁用，无法添加为好友");
        }
        syncUser(username, username);
        syncUser(target, target);
        neo4j.query("""
                MATCH (u:User {username: $username}), (t:User {username: $target})
                WHERE NOT (u)-[:FRIEND_OF]-(t)
                CREATE (u)-[:FRIEND_OF]->(t)
                """)
                .bindAll(Map.of("username", username, "target", target))
                .run();
        return getSocialCircle(username);
    }

    @Override
    public Map<String, Object> removeFriend(String username, String targetUsername) {
        String target = targetUsername == null ? "" : targetUsername.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("好友用户名不能为空");
        }
        neo4j.query("""
                MATCH (u:User {username: $username})-[r:FRIEND_OF]-(t:User {username: $target})
                DELETE r
                """)
                .bindAll(Map.of("username", username, "target", target))
                .run();
        return getSocialCircle(username);
    }

    @Override
    public Map<String, Object> getFullGraph() {
        Map<String, User> usersByName = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getUsername, Function.identity(), (a, b) -> a));
        Map<Long, Book> booksById = bookRepository.findAll().stream()
                .collect(Collectors.toMap(Book::getId, Function.identity(), (a, b) -> a));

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
            String username = String.valueOf(row.get("username"));
            User entity = usersByName.get(username);
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("username", username);
            node.put("displayName", row.get("displayName"));
            node.put("level", entity != null ? entity.getLevel() : "未同步账号");
            node.put("email", entity != null ? entity.getEmail() : "");
            node.put("signature", entity != null && entity.getSignature() != null ? entity.getSignature() : "");
            node.put("inMysql", entity != null);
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
            long bookId = toLong(row.get("bookId"));
            Book entity = booksById.get(bookId);
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("bookId", bookId);
            node.put("title", entity != null ? entity.getTitle() : String.valueOf(row.get("title")));
            node.put("author", entity != null ? entity.getAuthor() : "");
            node.put("category", entity != null ? entity.getCategory() : "");
            node.put("price", entity != null ? entity.getPrice() : 0);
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
                    long bookId = toLong(row.get("bookId"));
                    Book entity = booksById.get(bookId);
                    Map<String, Object> edge = new LinkedHashMap<>();
                    edge.put("username", String.valueOf(row.get("username")));
                    edge.put("bookId", bookId);
                    edge.put("title", entity != null ? entity.getTitle() : String.valueOf(row.get("title")));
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

    private static long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
