package com.upcpocket.xiaoshizi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FoodService {
    private static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_OFFSET = 1_000_000;
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};
    private static final String STALL_CODE = """
            COALESCE(s.index_code, c.real_short_code || '-' || CAST(s.floor AS VARCHAR) || '-' ||
                CASE WHEN s.window_number < 10 THEN '0' ELSE '' END || CAST(s.window_number AS VARCHAR))
            """.strip();
    private static final String STALLS_SQL = """
            SELECT s.id, s.canteen_id, s.floor, s.window_number, %s AS index_code, s.custom_name,
                   c.campus, c.name, COALESCE(c.real_short_code, c.short_code) AS short_code,
                   COALESCE(summary.review_count, 0) AS review_count, summary.average_rating,
                   (SELECT r.content FROM xsz_reviews r WHERE r.stall_id = s.id
                       ORDER BY r.created_at_ms DESC, r.id DESC LIMIT 1) AS latest_review_preview
            FROM xsz_stalls s JOIN xsz_canteens c ON c.id = s.canteen_id
            LEFT JOIN (SELECT stall_id, COUNT(*) AS review_count, AVG(CAST(rating AS DECIMAL(8, 4))) AS average_rating
                       FROM xsz_reviews GROUP BY stall_id) summary ON summary.stall_id = s.id
            WHERE c.is_demo = ? AND (c.is_demo OR s.floor_id IS NOT NULL)
            """.formatted(STALL_CODE);
    private static final String LOCK_REVIEW_SQL = """
            SELECT r.author_id FROM xsz_reviews r
            WHERE r.id = ? AND EXISTS (SELECT 1 FROM xsz_stalls s JOIN xsz_canteens c ON c.id = s.canteen_id
                                      WHERE s.id = r.stall_id AND c.is_demo = ?)
            FOR UPDATE
            """;
    private final JdbcTemplate database;
    private final ObjectMapper json;
    private final boolean demo;

    FoodService(JdbcTemplate database, ObjectMapper json, @Value("${xiaoshizi.demo-catalog:true}") boolean demo) {
        this.database = database;
        this.json = json;
        this.demo = demo;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Catalog catalog() {
        List<Canteen> canteens = database.query("""
                SELECT id, campus, name, COALESCE(real_short_code, short_code) AS short_code, floor_count, aliases
                FROM xsz_canteens WHERE is_demo = ? AND (is_demo OR real_short_code IS NOT NULL)
                ORDER BY sort_order, id
                """, (row, index) -> new Canteen(row.getString("id"), row.getString("campus"), row.getString("name"),
                row.getString("short_code"), row.getInt("floor_count"), aliases(row.getString("aliases"))), demo);
        List<Stall> stalls = queryStalls(null, null, null, null, null, null);
        return new Catalog(canteens, stalls, demo, demo ? "demo-v1" : "official-v1");
    }

    Page<Stall> stalls(String campus, String canteenId, Integer floor, Integer windowNumber,
                       String query, String cursor, int limit) {
        if (campus != null && !List.of("TANGDAOWAN", "GUZHENKOU").contains(campus)) {
            throw ApiException.invalid("未知校区");
        }
        if ((floor != null && floor < 1) || (windowNumber != null && windowNumber < 1)
                || (canteenId != null && canteenId.length() > 24) || (query != null && query.length() > 80)) {
            throw ApiException.invalid("窗口筛选参数无效");
        }
        Window page = window(cursor, limit);
        List<Stall> stalls = queryStalls(campus, canteenId, floor, windowNumber, query, page);
        return page(stalls, page);
    }

    private List<Stall> queryStalls(String campus, String canteenId, Integer floor, Integer windowNumber,
                                    String query, Window page) {
        var sql = new StringBuilder(STALLS_SQL);
        var args = new ArrayList<>();
        args.add(demo);
        filter(sql, args, "c.campus", campus);
        filter(sql, args, "s.canteen_id", canteenId);
        filter(sql, args, "s.floor", floor);
        filter(sql, args, "s.window_number", windowNumber);
        if (query != null && !query.isBlank()) {
            String term = query.strip().toLowerCase(Locale.ROOT);
            sql.append("""
                    AND (POSITION(? IN LOWER(%s)) > 0
                        OR POSITION(? IN LOWER(COALESCE(s.custom_name, ''))) > 0
                        OR POSITION(? IN LOWER(c.name)) > 0
                        OR POSITION(? IN LOWER(c.aliases)) > 0
                        OR EXISTS (SELECT 1 FROM xsz_reviews r WHERE r.stall_id = s.id
                                   AND (POSITION(? IN LOWER(r.content)) > 0
                                       OR POSITION(? IN LOWER(r.recommended_dish)) > 0
                                       OR POSITION(? IN LOWER(r.tags_json)) > 0)))
                    """.formatted(STALL_CODE));
            args.addAll(List.of(term, term, term, term, term, term, term));
        }
        sql.append(" ORDER BY c.sort_order, c.id, s.floor, s.window_number");
        if (page != null) {
            sql.append(" LIMIT ? OFFSET ?");
            args.add(page.limit() + 1);
            args.add(page.offset());
        }
        List<Stall> stalls = database.query(sql.toString(), STALL_ROW, args.toArray());
        if (stalls.stream().noneMatch(stall -> stall.reviewCount() > 0)) {
            return stalls;
        }
        return withTopTags(stalls);
    }

    private List<Stall> withTopTags(List<Stall> stalls) {
        var summaries = new java.util.HashMap<String, List<String>>();
        var ids = stalls.stream().filter(stall -> stall.reviewCount() > 0).map(Stall::id).toList();
        // Use batches so the directory can grow without generating an unbounded SQL parameter list.
        for (int start = 0; start < ids.size(); start += 100) {
            List<String> batch = ids.subList(start, Math.min(start + 100, ids.size()));
            String placeholders = String.join(",", java.util.Collections.nCopies(batch.size(), "?"));
            String sql = """
                    SELECT stall_id, tag FROM (
                        SELECT r.stall_id, t.tag, ROW_NUMBER() OVER (
                            PARTITION BY r.stall_id ORDER BY COUNT(*) DESC, t.tag
                        ) AS priority
                        FROM xsz_reviews r JOIN xsz_review_tags t ON t.review_id = r.id
                        WHERE r.stall_id IN (%s)
                        GROUP BY r.stall_id, t.tag
                    ) scored WHERE priority <= 4 ORDER BY stall_id, priority
                    """.formatted(placeholders);
            database.query(sql, row -> {
                summaries.computeIfAbsent(row.getString("stall_id"), ignored -> new ArrayList<>())
                        .add(row.getString("tag"));
            }, batch.toArray());
        }
        return stalls.stream().map(stall -> stall.withTags(summaries.getOrDefault(stall.id(), List.of()))).toList();
    }

    Page<Review> reviews(String stallId, String sort, String cursor, int limit, String viewerId) {
        requireStall(stallId);
        Window window = window(cursor, limit);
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
        return page(rows, window);
    }

    @Transactional
    public Review submit(String stallId, ReviewInput input, AuthService.Session author) {
        requireStall(stallId);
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
        List<String> authors = database.queryForList(LOCK_REVIEW_SQL, String.class, reviewId, demo);
        if (authors.isEmpty()) {
            throw ApiException.missing("评价不存在");
        }
        return authors.getFirst();
    }

    private void requireStall(String stallId) {
        Boolean exists = database.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM xsz_stalls s JOIN xsz_canteens c ON c.id = s.canteen_id
                              WHERE s.id = ? AND c.is_demo = ?)
                """, Boolean.class, stallId, demo);
        if (!Boolean.TRUE.equals(exists)) {
            throw ApiException.missing("窗口不存在");
        }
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

    private static List<String> aliases(String value) {
        return value.isEmpty() ? List.of() : List.of(value.split(","));
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    private static void filter(StringBuilder sql, List<Object> args, String column, Object value) {
        if (value != null) {
            sql.append(" AND ").append(column).append(" = ?");
            args.add(value);
        }
    }

    private static Window window(String cursor, int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ApiException.invalid("分页数量需为 1–50");
        }
        if (cursor == null) {
            return new Window(0, limit);
        }
        if (!cursor.matches("[0-9]{1,7}")) {
            throw ApiException.invalid("分页游标无效");
        }
        int offset = Integer.parseInt(cursor);
        if (offset > MAX_OFFSET) {
            throw ApiException.invalid("分页游标无效");
        }
        return new Window(offset, limit);
    }

    private static <T> Page<T> page(List<T> rows, Window request) {
        if (rows.size() <= request.limit()) {
            return new Page<>(rows, null);
        }
        int next = request.offset() + request.limit();
        return new Page<>(rows.subList(0, request.limit()), next <= MAX_OFFSET ? Integer.toString(next) : null);
    }

    private static final RowMapper<Stall> STALL_ROW = (row, index) -> new Stall(row.getString("id"),
            row.getString("campus"), row.getString("canteen_id"), row.getString("name"), row.getString("short_code"),
            row.getInt("floor"), row.getInt("window_number"), row.getString("index_code"), row.getString("custom_name"),
            row.getInt("review_count"), row.getObject("average_rating", Double.class), List.of(),
            row.getString("latest_review_preview"));

    record ReviewInput(Integer rating, String content, String recommendedDish, List<String> tags) {}
    record Review(String id, String stallId, int rating, String content, String recommendedDish, List<String> tags,
                  String authorUserId, String authorNickname, int likeCount, boolean isLiked, long createdAtMillis) {}
    record Canteen(String id, String campus, String name, String shortCode, int floorCount, List<String> aliases) {}
    record Stall(String id, String campus, String canteenId, String canteenName, String canteenShortCode,
                 int floor, int windowNumber, String indexCode, String customName, int reviewCount,
                 Double averageRating, List<String> topTags, String latestReviewPreview) {
        Stall withTags(List<String> tags) {
            return new Stall(id, campus, canteenId, canteenName, canteenShortCode, floor, windowNumber, indexCode,
                    customName, reviewCount, averageRating, tags, latestReviewPreview);
        }
    }
    record Catalog(List<Canteen> canteens, List<Stall> stalls, boolean demo, String catalogVersion) {}
    record Page<T>(List<T> items, String nextCursor) {}
    private record Window(int offset, int limit) {}
}
