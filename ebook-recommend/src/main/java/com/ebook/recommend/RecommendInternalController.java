package com.ebook.recommend;

import com.ebook.recommend.GraphRecommendService.BookRef;
import com.ebook.recommend.GraphRecommendService.PurchaseRef;
import com.ebook.recommend.GraphRecommendService.UserRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 推荐中心内部 RPC 接口与公开健康检查端点。 */
@RestController
@Validated
public class RecommendInternalController {
    private final GraphRecommendService service;

    public RecommendInternalController(GraphRecommendService service) {
        this.service = service;
    }

    public record FriendRequest(@NotBlank String username, @NotBlank String targetUsername) {}

    public record SyncUserRequest(@NotBlank String username, String displayName) {}

    public record RenameUserRequest(@NotBlank String oldUsername, @NotBlank String newUsername) {}

    public record SyncPurchasesRequest(@NotBlank String username, List<BookRef> books) {}

    public record BackfillRequest(List<UserRef> users, List<PurchaseRef> purchases) {}

    @GetMapping("/health")
    public Map<String, Object> health() {
        return service.healthStats();
    }

    @GetMapping("/internal/recommend/books")
    public List<BookRecommendationProjection> recommendBooks(
            @RequestParam @NotBlank String username,
            @RequestParam(defaultValue = "8") @Min(1) @Max(20) int limit) {
        return service.recommendBooks(username, limit);
    }

    @GetMapping("/internal/recommend/social")
    public Map<String, Object> socialCircle(@RequestParam @NotBlank String username) {
        return service.getSocialCircleRaw(username);
    }

    @PostMapping("/internal/recommend/friends")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addFriend(@Valid @RequestBody FriendRequest body) {
        service.addFriend(body.username(), body.targetUsername());
    }

    @DeleteMapping("/internal/recommend/friends")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFriend(
            @RequestParam @NotBlank String username,
            @RequestParam @NotBlank String targetUsername) {
        service.removeFriend(username, targetUsername);
    }

    @GetMapping("/internal/recommend/graph")
    public Map<String, Object> fullGraph() {
        return service.getFullGraphRaw();
    }

    @PostMapping("/internal/recommend/sync/user")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void syncUser(@Valid @RequestBody SyncUserRequest body) {
        service.syncUser(body.username(), body.displayName());
    }

    @PostMapping("/internal/recommend/sync/rename")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void renameUser(@Valid @RequestBody RenameUserRequest body) {
        service.renameUser(body.oldUsername(), body.newUsername());
    }

    @PostMapping("/internal/recommend/sync/purchases")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void syncPurchases(@Valid @RequestBody SyncPurchasesRequest body) {
        service.syncPurchases(body.username(), body.books());
    }

    @PostMapping("/internal/recommend/sync/backfill")
    public Map<String, Object> backfill(@RequestBody BackfillRequest body) {
        return service.backfill(body.users(), body.purchases());
    }
}
