package com.upcpocket.xiaoshizi.identity;

import com.upcpocket.xiaoshizi.api.ApiResponse;
import com.upcpocket.xiaoshizi.api.RequestRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/xiaoshizi/v1")
final class AuthController {
    private final AuthService auth;
    private final RequestRateLimiter rateLimiter;

    AuthController(AuthService auth, RequestRateLimiter rateLimiter) {
        this.auth = auth;
        this.rateLimiter = rateLimiter;
    }

    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/auth/register")
    Map<String, Object> register(@RequestBody Register body, HttpServletRequest request) {
        rateLimiter.requirePermit(request.getRemoteAddr(), "register", 15);
        return ApiResponse.ok(auth.register(body.username(), body.password(), body.nickname()));
    }

    @PostMapping("/auth/login")
    Map<String, Object> login(@RequestBody Login body, HttpServletRequest request) {
        rateLimiter.requirePermit(request.getRemoteAddr(), "login", 30);
        return ApiResponse.ok(auth.login(body.username(), body.password()));
    }

    @PostMapping("/auth/refresh")
    Map<String, Object> refresh(@RequestBody Refresh body, HttpServletRequest request) {
        rateLimiter.requirePermit(request.getRemoteAddr(), "refresh", 60);
        return ApiResponse.ok(auth.refresh(body.refreshToken()));
    }

    @PostMapping("/auth/logout")
    Map<String, Object> logout(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                               @RequestBody(required = false) Refresh body) {
        auth.logout(authorization, body == null ? null : body.refreshToken());
        return ApiResponse.ok(Map.of("loggedOut", true));
    }

    @GetMapping("/users/me")
    Map<String, Object> profile(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return ApiResponse.ok(auth.user(authorization));
    }

    @PatchMapping("/users/me")
    Map<String, Object> updateNickname(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                       @RequestBody Nickname body) {
        return ApiResponse.ok(auth.updateNickname(authorization, body.nickname()));
    }

    record Register(String username, String password, String nickname) {}
    record Login(String username, String password) {}
    record Refresh(String refreshToken) {}
    record Nickname(String nickname) {}
}
