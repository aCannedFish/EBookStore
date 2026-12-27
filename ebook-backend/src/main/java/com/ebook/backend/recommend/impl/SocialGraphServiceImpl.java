package com.ebook.backend.recommend.impl;

import com.ebook.backend.entity.Book;
import com.ebook.backend.entity.User;
import com.ebook.backend.exception.ResourceNotFoundException;
import com.ebook.backend.recommend.RecommendCenterClient;
import com.ebook.backend.recommend.RecommendCenterClient.BookRef;
import com.ebook.backend.recommend.RecommendCenterClient.PurchaseRef;
import com.ebook.backend.recommend.RecommendCenterClient.UserRef;
import com.ebook.backend.recommend.SocialGraphService;
import com.ebook.backend.repository.BookRepository;
import com.ebook.backend.repository.UserRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 通过内部 HTTP RPC 委托独立推荐中心（ebook-recommend），并用 MySQL 仓储补全业务元数据。 */
@Service
public class SocialGraphServiceImpl implements SocialGraphService {

    private static final Logger LOG = LoggerFactory.getLogger(SocialGraphServiceImpl.class);

    private final RecommendCenterClient recommendClient;
    private final UserRepository userRepository;
    private final BookRepository bookRepository;
    private final JdbcTemplate jdbc;

    public SocialGraphServiceImpl(
            RecommendCenterClient recommendClient,
            UserRepository userRepository,
            BookRepository bookRepository,
            JdbcTemplate jdbc) {
        this.recommendClient = recommendClient;
        this.userRepository = userRepository;
        this.bookRepository = bookRepository;
        this.jdbc = jdbc;
    }

    @Override
    public synchronized Map<String, Object> backfillFromBusinessData() {
        List<UserRef> userRefs = userRepository.findAll().stream()
                .map(user -> new UserRef(
                        user.getUsername(),
                        "admin".equals(user.getUsername()) ? "系统管理员" : user.getUsername()))
                .toList();

        List<PurchaseRef> purchaseRefs = jdbc.queryForList("""
                SELECT DISTINCT u.username AS username, oi.book_id AS bookId, b.title AS title
                FROM ebook_orders.orders o
                JOIN ebook_orders.order_items oi ON oi.order_id = o.id
                JOIN ebook_backend.users u ON u.id = o.user_id
                JOIN ebook_backend.books b ON b.id = oi.book_id
                WHERE o.status <> 'cancelled'
                ORDER BY u.username, oi.book_id
                """).stream()
                .map(row -> new PurchaseRef(
                        String.valueOf(row.get("username")),
                        toLong(row.get("bookId")),
                        String.valueOf(row.get("title"))))
                .toList();

        Map<String, Object> summary = recommendClient.backfill(userRefs, purchaseRefs);
        LOG.info("推荐中心业务数据回填完成：{}", summary);
        return summary;
    }

    @Override
    public void syncUser(String username, String displayName) {
        if (username == null || username.isBlank()) {
            return;
        }
        String label = (displayName == null || displayName.isBlank()) ? username : displayName;
        try {
            recommendClient.syncUser(username, label);
        } catch (Exception error) {
            LOG.warn("同步用户节点到推荐中心失败（username={}）: {}", username, error.getMessage());
        }
    }

    @Override
    public void renameUser(String oldUsername, String newUsername) {
        if (oldUsername == null || newUsername == null || oldUsername.equals(newUsername)) {
            return;
        }
        try {
            recommendClient.renameUser(oldUsername, newUsername);
        } catch (Exception error) {
            LOG.warn("更新推荐中心用户名失败（{} -> {}）: {}", oldUsername, newUsername, error.getMessage());
        }
    }

    @Override
    public void syncPurchases(String username, List<Long> bookIds) {
        if (username == null || username.isBlank() || bookIds == null || bookIds.isEmpty()) {
            return;
        }
        try {
            List<BookRef> refs = bookRepository.findAllById(bookIds).stream()
                    .map(book -> new BookRef(book.getId(), book.getTitle()))
                    .toList();
            if (!refs.isEmpty()) {
                recommendClient.syncPurchases(username, refs);
            }
        } catch (Exception error) {
            LOG.warn("同步购书关系到推荐中心失败（username={}）: {}", username, error.getMessage());
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> getSocialCircle(String username) {
        Map<String, User> usersByName = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getUsername, Function.identity(), (a, b) -> a));
        Map<String, Object> raw = recommendClient.socialCircleRaw(username);

        List<Map<String, Object>> rawFriends =
                (List<Map<String, Object>>) raw.getOrDefault("friends", List.of());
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

        List<Map<String, Object>> rawSecond =
                (List<Map<String, Object>>) raw.getOrDefault("secondDegree", List.of());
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
        result.put("purchasedCount", toLong(raw.get("purchasedCount")));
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
        recommendClient.addFriend(username, target);
        return getSocialCircle(username);
    }

    @Override
    public Map<String, Object> removeFriend(String username, String targetUsername) {
        String target = targetUsername == null ? "" : targetUsername.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("好友用户名不能为空");
        }
        recommendClient.removeFriend(username, target);
        return getSocialCircle(username);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> getFullGraph() {
        Map<String, User> usersByName = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getUsername, Function.identity(), (a, b) -> a));
        Map<Long, Book> booksById = bookRepository.findAll().stream()
                .collect(Collectors.toMap(Book::getId, Function.identity(), (a, b) -> a));

        Map<String, Object> raw = recommendClient.fullGraphRaw();

        List<Map<String, Object>> rawUsers =
                (List<Map<String, Object>>) raw.getOrDefault("users", List.of());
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

        List<Map<String, Object>> rawBooks =
                (List<Map<String, Object>>) raw.getOrDefault("books", List.of());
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

        List<Map<String, Object>> friendships =
                (List<Map<String, Object>>) raw.getOrDefault("friendships", List.of());

        List<Map<String, Object>> rawPurchases =
                (List<Map<String, Object>>) raw.getOrDefault("purchases", List.of());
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
