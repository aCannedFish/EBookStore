package com.ebook.reviews;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 评价中心内部 RPC 接口与公开健康检查端点。 */
@RestController
public class ReviewInternalController {
    private final ReviewStoreService store;

    public ReviewInternalController(ReviewStoreService store) {
        this.store = store;
    }

    public record CreateReviewRequest(
            long bookId,
            @NotBlank String author,
            @Min(1) @Max(5) int rating,
            @NotBlank @Size(max = 2000) String text) {}

    public record CreateReplyRequest(
            long bookId,
            @NotBlank String author,
            @NotBlank @Size(max = 2000) String text) {}

    public record RenameAuthorRequest(
            @NotBlank String oldUsername,
            @NotBlank String newUsername) {}

    @GetMapping("/health")
    public Map<String, Object> health() {
        return store.healthStats();
    }

    @GetMapping("/internal/reviews")
    public List<Review> list(@RequestParam long bookId) {
        return store.list(bookId);
    }

    @GetMapping("/internal/reviews/statistics")
    public Map<String, Object> statistics(@RequestParam long bookId) throws IOException {
        return store.statistics(bookId);
    }

    @PostMapping("/internal/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public Review add(@Valid @RequestBody CreateReviewRequest body) {
        return store.add(body.bookId(), body.author(), body.rating(), body.text());
    }

    @PostMapping("/internal/reviews/{id}/replies")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reply(@PathVariable String id, @Valid @RequestBody CreateReplyRequest body) {
        store.reply(body.bookId(), id, body.author(), body.text());
    }

    @PostMapping("/internal/reviews/rename-author")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void renameAuthor(@Valid @RequestBody RenameAuthorRequest body) {
        store.renameAuthor(body.oldUsername(), body.newUsername());
    }

    @PostMapping("/internal/reviews/seed")
    public Map<String, Object> seed(@RequestBody Map<String, Long> isbnToBookId) throws IOException {
        return Map.of("seeded", store.seed(isbnToBookId));
    }
}
