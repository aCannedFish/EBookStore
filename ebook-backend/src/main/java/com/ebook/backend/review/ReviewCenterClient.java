package com.ebook.backend.review;

import com.ebook.backend.exception.ResourceNotFoundException;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** 书城后端与评价中心（ebook-reviews）之间的内部 HTTP RPC 客户端。 */
@Component
@Profile("!test")
public class ReviewCenterClient {
    private final RestClient http;
    private final String baseUrl;

    public ReviewCenterClient(
            @Value("${app.reviews.url:http://127.0.0.1:8082}") String url,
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

    public List<Review> list(long bookId) {
        return http.get()
                .uri(builder -> builder.path("/internal/reviews").queryParam("bookId", bookId).build())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    public Map<String, Object> statistics(long bookId) {
        return http.get()
                .uri(builder -> builder.path("/internal/reviews/statistics").queryParam("bookId", bookId).build())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    public Review add(long bookId, String author, int rating, String text) {
        return http.post()
                .uri("/internal/reviews")
                .body(Map.of(
                        "bookId", bookId,
                        "author", author,
                        "rating", rating,
                        "text", text))
                .retrieve()
                .body(Review.class);
    }

    public void reply(long bookId, String id, String author, String text) {
        try {
            http.post()
                    .uri("/internal/reviews/{id}/replies", id)
                    .body(Map.of(
                            "bookId", bookId,
                            "author", author,
                            "text", text))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResourceNotFoundException("该书下没有这条评价");
        }
    }

    public void renameAuthor(String oldUsername, String newUsername) {
        http.post()
                .uri("/internal/reviews/rename-author")
                .body(Map.of(
                        "oldUsername", oldUsername,
                        "newUsername", newUsername))
                .retrieve()
                .toBodilessEntity();
    }

    public Map<String, Object> seed(Map<String, Long> isbnToBookId) {
        return http.post()
                .uri("/internal/reviews/seed")
                .body(isbnToBookId)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }
}
