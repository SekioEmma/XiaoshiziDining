package com.upcpocket.xiaoshizi.api;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

public final class ApiResponse {
    static final String REQUEST_ID_ATTRIBUTE = ApiResponse.class.getName() + ".requestId";

    private ApiResponse() {}

    public static Map<String, Object> ok(Object data) {
        return Map.of("ok", true, "data", data, "requestId", requestId());
    }

    static Map<String, Object> error(String code, String message) {
        return Map.of("ok", false, "error", Map.of("code", code, "message", message),
                "requestId", requestId());
    }

    private static String requestId() {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null && attributes.getAttribute(REQUEST_ID_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)
                instanceof String id) {
            return id;
        }
        return UUID.randomUUID().toString();
    }
}
