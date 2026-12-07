package com.upcpocket.xiaoshizi.food;

import com.upcpocket.xiaoshizi.api.ApiResponse;
import com.upcpocket.xiaoshizi.api.RequestRateLimiter;
import com.upcpocket.xiaoshizi.identity.DiningIdentity;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/xiaoshizi/v1/food")
final class FoodController {
    private final FoodCatalog catalog;
    private final ReviewService reviews;
    private final DiningIdentity identity;
    private final RequestRateLimiter rateLimiter;

    FoodController(FoodCatalog catalog, ReviewService reviews, DiningIdentity identity, RequestRateLimiter rateLimiter) {
        this.catalog = catalog;
        this.reviews = reviews;
        this.identity = identity;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/catalog")
    Map<String, Object> catalog() {
        return ApiResponse.ok(catalog.catalog());
    }

    @GetMapping("/stalls")
    Map<String, Object> stalls(@RequestParam(required = false) String campus,
                               @RequestParam(required = false) String canteenId,
                               @RequestParam(required = false) Integer floor,
                               @RequestParam(required = false) Integer windowNumber,
                               @RequestParam(required = false) String q,
                               @RequestParam(required = false) String cursor,
                               @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(catalog.stalls(campus, canteenId, floor, windowNumber, q, cursor, limit));
    }

    @GetMapping("/stalls/{stallId}/reviews")
    Map<String, Object> reviews(@PathVariable String stallId,
                                @RequestParam(defaultValue = "LATEST") String sort,
                                @RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var viewer = identity.optionalActor(authorization);
        return ApiResponse.ok(reviews.reviews(stallId, sort, cursor, limit, viewer == null ? "" : viewer.userId()));
    }

    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/stalls/{stallId}/reviews")
    Map<String, Object> submit(@PathVariable String stallId, @RequestBody ReviewService.ReviewInput input,
                               @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var author = identity.requireActor(authorization);
        rateLimiter.requirePermit(author.userId(), "submit-review", 10);
        return ApiResponse.ok(reviews.submit(stallId, input, author));
    }

    @PutMapping("/reviews/{reviewId}/like")
    Map<String, Object> like(@PathVariable String reviewId,
                             @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return ApiResponse.ok(reviews.like(reviewId, identity.requireActor(authorization).userId(), true));
    }

    @DeleteMapping("/reviews/{reviewId}/like")
    Map<String, Object> unlike(@PathVariable String reviewId,
                               @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return ApiResponse.ok(reviews.like(reviewId, identity.requireActor(authorization).userId(), false));
    }

    @DeleteMapping("/reviews/{reviewId}")
    Map<String, Object> delete(@PathVariable String reviewId,
                               @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        reviews.delete(reviewId, identity.requireActor(authorization).userId());
        return ApiResponse.ok(Map.of("deleted", true));
    }
}
