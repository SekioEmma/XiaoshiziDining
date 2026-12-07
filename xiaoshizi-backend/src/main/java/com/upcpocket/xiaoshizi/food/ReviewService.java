package com.upcpocket.xiaoshizi.food;

import com.upcpocket.xiaoshizi.api.ApiException;
import com.upcpocket.xiaoshizi.catalog.CatalogMode;
import com.upcpocket.xiaoshizi.food.FoodPaging.Page;
import com.upcpocket.xiaoshizi.food.FoodPaging.Window;
import com.upcpocket.xiaoshizi.identity.DiningIdentity.Actor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReviewService {
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};
    private static final String LOCK_REVIEW_SQL = """
            SELECT r.author_id FROM xsz_reviews r
            WHERE r.id = ? AND EXISTS (SELECT 1 FROM xsz_stalls s JOIN xsz_canteens c ON c.id = s.canteen_id
                                      WHERE s.id = r.stall_id AND c.is_demo = ?)
            FOR UPDATE
            """;
    private final JdbcTemplate database;
    private final ObjectMapper json;
    private final CatalogMode mode;
    private final FoodCatalog catalog;

    ReviewService(JdbcTemplate database, ObjectMapper json, CatalogMode mode, FoodCatalog catalog) {
        this.database = database;
        this.json = json;
        this.mode = mode;
        this.catalog = catalog;
    }

    Page<Review> reviews(String stallId, String sort, String cursor, int limit, String viewerId) {
        catalog.requireStall(stallId);
        Window window = FoodPaging.window(cursor, limit);
        String order = switch (sort) {
            case "LATEST" -> "r.created_at_ms DESC, r.id DESC";
            case "HIGHEST_RATING" -> "r.rating DESC, r.created_at_ms DESC, r.id DESC";
            case "MOST_LIKED" -> "like_count DESC, r.created_at_ms DESC, r.id DESC";
            default -> throw ApiException.invalid("未知评价排序");
        };
        List<Review> rows = database.query("""
                SELECT r.*, u.nickname AS author_nickname,
                       (SELECT COUNT(*) FROM xsz_review_likes l WHERE l.review_id = r.id) AS like_count,
                       EXISTS(SELECT 1 FROM xsz_review_likes l WHERE l.review_id = r.id AND l.user_id = ?) AS liked
                FROM xsz_reviews r JOIN xsz_users u ON u.id = r.author_id
                WHERE r.stall_id = ? ORDER BY %s LIMIT ? OFFSET ?
                """.formatted(order), (row, index) -> new Review(row.getString("id"), row.getString("stall_id"),
                row.getInt("rating"), row.getString("content"), row.getString("recommended_dish"),
                decodeTags(row.getString("tags_json")), row.getString("author_id"), row.getString("author_nickname"),
                row.getInt("like_count"), row.getBoolean("liked"), row.getLong("created_at_ms")),
                viewerId, stallId, window.limit() + 1, window.offset());
        return FoodPaging.page(rows, window);
    }

    @Transactional
    public Review submit(String stallId, ReviewInput input, Actor author) {
        catalog.requireStall(stallId);
        if (input.rating() == null || input.rating() < 1 || input.rating() > 5) {
            throw ApiException.invalid("评分需为 1–5 的整数");
        }
        String content = strip(input.content());
        String dish = strip(input.recommendedDish());
        if (content.isBlank() || content.length() > 500 || dish.length() > 30) {
            throw ApiException.invalid("评价需为 1–500 字，推荐菜品最多 30 字");
        }
        List<String> tags = validateTags(input.tags());
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        try {
            database.update("""
                    INSERT INTO xsz_reviews (id, stall_id, author_id, rating, content, recommended_dish, tags_json, created_at_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, stallId, author.userId(), input.rating(), content, dish, encodeTags(tags), now);
        } catch (DuplicateKeyException duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_REVIEWED", "你已评价过此窗口");
        }
        database.batchUpdate("INSERT INTO xsz_review_tags (review_id, tag) VALUES (?, ?)",
                tags.stream().map(tag -> new Object[] {id, tag}).toList());
        return new Review(id, stallId, input.rating(), content, dish, tags, author.userId(), author.nickname(), 0, false, now);
    }

    @Transactional
    public Map<String, Object> like(String reviewId, String userId, boolean liked) {
        lockReview(reviewId);
        if (liked) {
            database.update("""
                    INSERT INTO xsz_review_likes (review_id, user_id)
                    SELECT ?, ? WHERE NOT EXISTS (
                        SELECT 1 FROM xsz_review_likes WHERE review_id = ? AND user_id = ?
                    )
                    """, reviewId, userId, reviewId, userId);
        } else {
            database.update("DELETE FROM xsz_review_likes WHERE review_id = ? AND user_id = ?", reviewId, userId);
        }
        var count = database.queryForObject("SELECT COUNT(*) FROM xsz_review_likes WHERE review_id = ?", Long.class, reviewId);
        return Map.of("isLiked", liked, "likeCount", count);
    }

    @Transactional
    public void delete(String reviewId, String userId) {
        if (!lockReview(reviewId).equals(userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "仅评价发布者可删除");
        }
        database.update("DELETE FROM xsz_reviews WHERE id = ?", reviewId);
    }

    private String lockReview(String reviewId) {
        List<String> authors = database.queryForList(LOCK_REVIEW_SQL, String.class, reviewId, mode.demo());
        if (authors.isEmpty()) {
            throw ApiException.missing("评价不存在");
        }
        return authors.getFirst();
    }

    private static List<String> validateTags(List<String> values) {
        if (values == null) {
            return List.of();
        }
        if (values.size() > 4) {
            throw ApiException.invalid("最多选 4 个评价标签");
        }
        var tags = new LinkedHashSet<String>();
        for (String value : values) {
            String tag = strip(value);
            if (tag.isBlank() || tag.length() > 10 || tag.chars().anyMatch(Character::isISOControl)) {
                throw ApiException.invalid("标签长度需为 1–10 字");
            }
            tags.add(tag);
        }
        return List.copyOf(tags);
    }

    private String encodeTags(List<String> tags) {
        try {
            return json.writeValueAsString(tags);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot encode review tags");
        }
    }

    private List<String> decodeTags(String raw) {
        try {
            return json.readValue(raw, STRINGS);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot decode review tags");
        }
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    record ReviewInput(Integer rating, String content, String recommendedDish, List<String> tags) {}
    record Review(String id, String stallId, int rating, String content, String recommendedDish, List<String> tags,
                  String authorUserId, String authorNickname, int likeCount, boolean isLiked, long createdAtMillis) {}
}
