package com.upcpocket.xiaoshizi.api;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public final class RequestRateLimiter {
    private static final long WINDOW_MILLIS = Duration.ofMinutes(1).toMillis();
    private static final int MAX_KEYS = 10_000;
    private final Map<Key, Quota> quotas = new HashMap<>();
    private long currentWindow;

    public synchronized void requirePermit(String identity, String action, int limit) {
        long window = System.currentTimeMillis() / WINDOW_MILLIS;
        if (window != currentWindow) {
            currentWindow = window;
            quotas.clear();
        }
        Key key = new Key(identity, action);
        Quota quota = quotas.get(key);
        if (quota == null && quotas.size() < MAX_KEYS) {
            quota = new Quota();
            quotas.put(key, quota);
        }
        if (quota == null || quota.used >= limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "操作太频繁，请稍后再试");
        }
        quota.used++;
    }

    private record Key(String identity, String action) {}
    private static final class Quota {
        private int used;
    }
}
