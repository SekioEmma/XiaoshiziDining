package com.upcpocket.xiaoshizi.food;

import com.upcpocket.xiaoshizi.api.ApiException;
import com.upcpocket.xiaoshizi.catalog.CatalogMode;
import com.upcpocket.xiaoshizi.food.FoodPaging.Page;
import com.upcpocket.xiaoshizi.food.FoodPaging.Window;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FoodCatalog {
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
    private final JdbcTemplate database;
    private final CatalogMode mode;

    FoodCatalog(JdbcTemplate database, CatalogMode mode) {
        this.database = database;
        this.mode = mode;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Catalog catalog() {
        List<Canteen> canteens = database.query("""
                SELECT id, campus, name, COALESCE(real_short_code, short_code) AS short_code, floor_count, aliases
                FROM xsz_canteens WHERE is_demo = ? AND (is_demo OR real_short_code IS NOT NULL)
                ORDER BY sort_order, id
                """, (row, index) -> new Canteen(row.getString("id"), row.getString("campus"), row.getString("name"),
                row.getString("short_code"), row.getInt("floor_count"), aliases(row.getString("aliases"))), mode.demo());
        List<Stall> stalls = queryStalls(null, null, null, null, null, null);
        return new Catalog(canteens, stalls, mode.demo(), mode.demo() ? "demo-v1" : "official-v1");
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
        Window page = FoodPaging.window(cursor, limit);
        List<Stall> stalls = queryStalls(campus, canteenId, floor, windowNumber, query, page);
        return FoodPaging.page(stalls, page);
    }

    private List<Stall> queryStalls(String campus, String canteenId, Integer floor, Integer windowNumber,
                                    String query, Window page) {
        var sql = new StringBuilder(STALLS_SQL);
        var args = new ArrayList<>();
        args.add(mode.demo());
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
        var summaries = new HashMap<String, List<String>>();
        var ids = stalls.stream().filter(stall -> stall.reviewCount() > 0).map(Stall::id).toList();
        // Use batches so the directory can grow without generating an unbounded SQL parameter list.
        for (int start = 0; start < ids.size(); start += 100) {
            List<String> batch = ids.subList(start, Math.min(start + 100, ids.size()));
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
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

    void requireStall(String stallId) {
        Boolean exists = database.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM xsz_stalls s JOIN xsz_canteens c ON c.id = s.canteen_id
                              WHERE s.id = ? AND c.is_demo = ?)
                """, Boolean.class, stallId, mode.demo());
        if (!Boolean.TRUE.equals(exists)) {
            throw ApiException.missing("窗口不存在");
        }
    }

    private static List<String> aliases(String value) {
        return value.isEmpty() ? List.of() : List.of(value.split(","));
    }

    private static void filter(StringBuilder sql, List<Object> args, String column, Object value) {
        if (value != null) {
            sql.append(" AND ").append(column).append(" = ?");
            args.add(value);
        }
    }

    private static final RowMapper<Stall> STALL_ROW = (row, index) -> new Stall(row.getString("id"),
            row.getString("campus"), row.getString("canteen_id"), row.getString("name"), row.getString("short_code"),
            row.getInt("floor"), row.getInt("window_number"), row.getString("index_code"), row.getString("custom_name"),
            row.getInt("review_count"), row.getObject("average_rating", Double.class), List.of(),
            row.getString("latest_review_preview"));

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
}
