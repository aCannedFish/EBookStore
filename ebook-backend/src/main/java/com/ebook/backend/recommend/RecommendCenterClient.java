package com.ebook.backend.recommend;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 书城后端与推荐中心（ebook-recommend）之间的内部 HTTP RPC 客户端。 */
@Component
public class RecommendCenterClient {
    private final RestClient http;
    private final String baseUrl;

    public record BookRef(long bookId, String title) {}

    public record UserRef(String username, String displayName) {}

    public record PurchaseRef(String username, long bookId, String title) {}

    public RecommendCenterClient(
            @Value("${app.recommend.url:http://127.0.0.1:8083}") String url,
            @Value("${app.internal.key}") String key) {
        this.baseUrl = url.replaceAll("/+$", "");
        HttpClient jdkClient = HttpClient.newBuilder()
                .proxy(ProxySelector.of(null))
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        this.http = RestClient.builder()
                .requestFactory(new JdkClientHttpRequestFactory(jdkClient))
                .baseUrl(this.baseUrl)
                .defaultHeader("X-EBook-Service-Key", key)
                .build();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Map<String, Object> health() {
        return http.get()
                .uri("/health")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    public List<BookRecommendationProjection> recommendBooks(String username, int limit) {
        return http.get()
                .uri(builder -> builder.path("/internal/recommend/books")
                        .queryParam("username", username)
                        .queryParam("limit", limit)
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    public Map<String, Object> socialCircleRaw(String username) {
        return http.get()
                .uri(builder -> builder.path("/internal/recommend/social")
                        .queryParam("username", username)
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    public void addFriend(String username, String targetUsername) {
        http.post()
                .uri("/internal/recommend/friends")
                .body(Map.of(
                        "username", username,
                        "targetUsername", targetUsername))
                .retrieve()
                .toBodilessEntity();
    }

    public void removeFriend(String username, String targetUsername) {
        http.delete()
                .uri(builder -> builder.path("/internal/recommend/friends")
                        .queryParam("username", username)
                        .queryParam("targetUsername", targetUsername)
                        .build())
                .retrieve()
                .toBodilessEntity();
    }

    public Map<String, Object> fullGraphRaw() {
        return http.get()
                .uri("/internal/recommend/graph")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    public void syncUser(String username, String displayName) {
        http.post()
                .uri("/internal/recommend/sync/user")
                .body(Map.of(
                        "username", username,
                        "displayName", displayName))
                .retrieve()
                .toBodilessEntity();
    }

    public void renameUser(String oldUsername, String newUsername) {
        http.post()
                .uri("/internal/recommend/sync/rename")
                .body(Map.of(
                        "oldUsername", oldUsername,
                        "newUsername", newUsername))
                .retrieve()
                .toBodilessEntity();
    }

    public void syncPurchases(String username, List<BookRef> books) {
        http.post()
                .uri("/internal/recommend/sync/purchases")
                .body(Map.of(
                        "username", username,
                        "books", books))
                .retrieve()
                .toBodilessEntity();
    }

    public Map<String, Object> backfill(List<UserRef> users, List<PurchaseRef> purchases) {
        return http.post()
                .uri("/internal/recommend/sync/backfill")
                .body(Map.of(
                        "users", users,
                        "purchases", purchases))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }
}
