package com.upcpocket.xiaoshizi;

import java.util.Map;
import java.util.UUID;

public final class ApiResponse {
    private ApiResponse() {}

    public static Map<String, Object> ok(Object data) {
        return Map.of("ok", true, "data", data, "requestId", requestId());
    }

    static Map<String, Object> error(String code, String message) {
        return Map.of("ok", false, "error", Map.of("code", code, "message", message),
                "requestId", requestId());
    }

    private static String requestId() {
        return UUID.randomUUID().toString();
    }
}
