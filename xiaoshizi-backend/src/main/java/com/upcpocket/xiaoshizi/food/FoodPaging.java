package com.upcpocket.xiaoshizi.food;

import com.upcpocket.xiaoshizi.api.ApiException;
import java.util.List;

final class FoodPaging {
    private static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_OFFSET = 1_000_000;
    private FoodPaging() {}

    static Window window(String cursor, int limit) {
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

    static <T> Page<T> page(List<T> rows, Window request) {
        if (rows.size() <= request.limit()) {
            return new Page<>(rows, null);
        }
        int next = request.offset() + request.limit();
        return new Page<>(rows.subList(0, request.limit()), next <= MAX_OFFSET ? Integer.toString(next) : null);
    }

    record Page<T>(List<T> items, String nextCursor) {}
    record Window(int offset, int limit) {}
}
