package com.upcpocket.xiaoshizi;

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
    private final FoodService food;
    private final AuthService auth;
    private final AuthRateLimiter rateLimiter;

    FoodController(FoodService food, AuthService auth, AuthRateLimiter rateLimiter) {
        this.food = food;
        this.auth = auth;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/catalog")
    Map<String, Object> catalog() {
        return ApiResponse.ok(food.catalog());
    }

    @GetMapping("/stalls")
    Map<String, Object> stalls(@RequestParam(required = false) String campus,
                               @RequestParam(required = false) String canteenId,
                               @RequestParam(required = false) Integer floor,
                               @RequestParam(required = false) Integer windowNumber,
                               @RequestParam(required = false) String q,
                               @RequestParam(required = false) String cursor,
                               @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(food.stalls(campus, canteenId, floor, windowNumber, q, cursor, limit));
    }

    @GetMapping("/stalls/{stallId}/reviews")
    Map<String, Object> reviews(@PathVariable String stallId,
                                @RequestParam(defaultValue = "LATEST") String sort,
                                @RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var viewer = auth.optional(authorization);
        return ApiResponse.ok(food.reviews(stallId, sort, cursor, limit, viewer == null ? "" : viewer.userId()));
    }

    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/stalls/{stallId}/reviews")
    Map<String, Object> submit(@PathVariable String stallId, @RequestBody FoodService.ReviewInput input,
                               @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var author = auth.require(authorization);
        rateLimiter.requirePermit(author.userId(), "submit-review", 10);
        return ApiResponse.ok(food.submit(stallId, input, author));
    }

    @PutMapping("/reviews/{reviewId}/like")
    Map<String, Object> like(@PathVariable String reviewId,
                             @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return ApiResponse.ok(food.like(reviewId, auth.require(authorization).userId(), true));
    }

    @DeleteMapping("/reviews/{reviewId}/like")
    Map<String, Object> unlike(@PathVariable String reviewId,
                               @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return ApiResponse.ok(food.like(reviewId, auth.require(authorization).userId(), false));
    }

    @DeleteMapping("/reviews/{reviewId}")
    Map<String, Object> delete(@PathVariable String reviewId,
                               @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        food.delete(reviewId, auth.require(authorization).userId());
        return ApiResponse.ok(Map.of("deleted", true));
    }
}
