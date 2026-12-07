package com.upcpocket.xiaoshizi.identity;

import com.upcpocket.xiaoshizi.api.ApiException;
import com.upcpocket.xiaoshizi.api.ApiResponse;
import com.upcpocket.xiaoshizi.api.RequestRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.parsers.ParserConfigurationException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.xml.sax.SAXException;

@RestController
@RequestMapping("/api/xiaoshizi/v1/auth/cas")
public class CasController {
    private static final Pattern NONCE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");
    private static final Pattern SERVICE_TICKET = Pattern.compile("ST-[!-~]{1,253}");
    private static final Duration FLOW_TTL = Duration.ofMinutes(5);
    private static final int MAX_PENDING_FLOWS = 1024;
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final SchoolSessionIssuer sessions;
    private final CasTicketValidator tickets;
    private final RequestRateLimiter rateLimiter;
    private final boolean enabled;
    private final URI loginUri;
    private final URI validatorUri;
    private final URI serviceUri;
    private final SecretKeySpec subjectKey;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Flow> flows = new HashMap<>();

    public CasController(
            SchoolSessionIssuer sessions,
            CasTicketValidator tickets,
            RequestRateLimiter rateLimiter,
            @Value("${xiaoshizi.cas.enabled:false}") boolean enabled,
            @Value("${xiaoshizi.cas.login-url:}") String loginUrl,
            @Value("${xiaoshizi.cas.validator-url:}") String validatorUrl,
            @Value("${xiaoshizi.cas.service-url:}") String serviceUrl,
            @Value("${xiaoshizi.cas.subject-key-base64:}") String keyBase64) {
        this.sessions = sessions;
        this.tickets = tickets;
        this.rateLimiter = rateLimiter;
        this.enabled = enabled;
        this.loginUri = enabled ? requireHttpsEndpoint(loginUrl, "login-url") : null;
        this.validatorUri = enabled ? requireHttpsEndpoint(validatorUrl, "validator-url") : null;
        this.serviceUri = enabled ? requireHttpsEndpoint(serviceUrl, "service-url") : null;
        this.subjectKey = enabled ? requireSubjectKey(keyBase64) : null;
    }

    @PostMapping("/start")
    public Map<String, Object> start(@RequestBody StartRequest input, HttpServletRequest request) {
        requireEnabled();
        rateLimiter.requirePermit(request.getRemoteAddr(), "cas-start", 30);
        if (input.challenge() == null || !NONCE.matcher(input.challenge()).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CAS_CHALLENGE_INVALID", "学校登录请求无效");
        }

        var flowId = newNonce();
        var flow = new Flow(input.challenge(), Instant.now().plus(FLOW_TTL));
        synchronized (flows) {
            flows.values().removeIf(existing -> existing.expired());
            if (flows.size() >= MAX_PENDING_FLOWS) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "CAS_BUSY", "学校登录繁忙，请稍后重试");
            }
            flows.put(flowId, flow);
        }

        String loginUrl = loginUri.toASCIIString() + "?service=" + encode(serviceFor(flowId));
        return ApiResponse.ok(Map.of("flowId", flowId, "loginUrl", loginUrl, "expiresInSec", FLOW_TTL.toSeconds()));
    }

    @GetMapping(path = "/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> callback(HttpServletRequest request) {
        requireEnabled();
        String state = singleParameter(request, "state");
        String ticket = singleParameter(request, "ticket");
        if (state == null || !NONCE.matcher(state).matches()
                || ticket == null || !SERVICE_TICKET.matcher(ticket).matches()) {
            return browserResult(HttpStatus.BAD_REQUEST, "学校登录未完成，请返回应用重新发起。");
        }

        Flow flow;
        synchronized (flows) {
            flow = flows.get(state);
            if (flow == null || flow.expired() || flow.validationStarted) {
                return browserResult(HttpStatus.BAD_REQUEST, "学校登录请求已失效或已使用，请返回应用。");
            }
            flow.validationStarted = true;
        }

        String subjectRef;
        try {
            subjectRef = pseudonymize(tickets.validatedSubject(validatorUri, serviceFor(state), ticket));
        } catch (IOException | GeneralSecurityException | ParserConfigurationException | SAXException exception) {
            synchronized (flows) {
                flow.failed = true;
            }
            return browserResult(HttpStatus.BAD_GATEWAY, "学校身份验证失败，请返回应用重新发起。");
        }

        synchronized (flows) {
            if (flow.expired()) {
                flows.remove(state);
                return browserResult(HttpStatus.BAD_REQUEST, "学校登录请求已过期，请返回应用重新发起。");
            }
            flow.subjectRef = subjectRef;
        }

        return browserResult(HttpStatus.OK, "学校身份已验证，请返回小石子应用完成登录。");
    }

    @PostMapping("/exchange")
    public Map<String, Object> exchange(@RequestBody ExchangeRequest input) {
        requireEnabled();
        if (input.flowId() == null || input.verifier() == null
                || !NONCE.matcher(input.flowId()).matches()
                || !VERIFIER.matcher(input.verifier()).matches()) {
            throw invalidFlow();
        }

        String subjectRef;
        synchronized (flows) {
            var flow = flows.get(input.flowId());
            if (flow == null || flow.expired() || !flow.matchesVerifier(input.verifier())) {
                throw invalidFlow();
            }
            if (flow.failed) {
                flows.remove(input.flowId());
                throw new ApiException(HttpStatus.UNAUTHORIZED, "CAS_VALIDATION_FAILED", "学校身份验证失败，请重新登录");
            }
            if (flow.subjectRef == null) {
                return ApiResponse.ok(Map.of("status", "PENDING"));
            }
            subjectRef = flow.subjectRef;
            flows.remove(input.flowId());
        }
        return ApiResponse.ok(Map.of("status", "COMPLETE", "session", sessions.issueForVerifiedCas(subjectRef)));
    }

    private String pseudonymize(String subject) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(subjectKey);
        mac.update("xiaoshizi:upc:cas:subject:v1\0".getBytes(StandardCharsets.US_ASCII));
        return HexFormat.of().formatHex(mac.doFinal(subject.getBytes(StandardCharsets.UTF_8)));
    }

    private static URI requireHttpsEndpoint(String value, String name) {
        try {
            var uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawPath() != null && !uri.getRawPath().isBlank()
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getRawUserInfo() == null) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Report the property name without echoing configuration.
        }
        throw new IllegalArgumentException("xiaoshizi.cas." + name + " must be an HTTPS endpoint without query, fragment or user info");
    }

    private static SecretKeySpec requireSubjectKey(String value) {
        try {
            var decoded = Base64.getDecoder().decode(value);
            if (decoded.length >= 32) {
                return new SecretKeySpec(decoded, "HmacSHA256");
            }
        } catch (IllegalArgumentException ignored) {
            // Report the property name without echoing the secret.
        }
        throw new IllegalArgumentException("xiaoshizi.cas.subject-key-base64 must encode at least 32 bytes");
    }

    private static ResponseEntity<String> browserResult(HttpStatus status, String message) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/plain;charset=UTF-8"))
                .header("Referrer-Policy", "no-referrer")
                .body(message);
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CAS_DISABLED", "学校登录未启用");
        }
    }

    private static ApiException invalidFlow() {
        return new ApiException(HttpStatus.BAD_REQUEST, "CAS_FLOW_INVALID", "学校登录请求无效或已过期，请重新登录");
    }

    private String serviceFor(String flowId) {
        return serviceUri.toASCIIString() + "?state=" + flowId;
    }

    private String newNonce() {
        var bytes = new byte[32];
        random.nextBytes(bytes);
        return BASE64_URL.encodeToString(bytes);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String singleParameter(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        return values == null || values.length != 1 ? null : values[0];
    }

    public record StartRequest(String challenge) {}
    public record ExchangeRequest(String flowId, String verifier) {}

    private static final class Flow {
        private final byte[] challenge;
        private final Instant expiresAt;
        private boolean validationStarted;
        private boolean failed;
        private String subjectRef;

        private Flow(String challenge, Instant expiresAt) {
            this.challenge = Base64.getUrlDecoder().decode(challenge);
            this.expiresAt = expiresAt;
        }

        private boolean expired() {
            return !Instant.now().isBefore(expiresAt);
        }

        private boolean matchesVerifier(String verifier) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
                return MessageDigest.isEqual(challenge, digest);
            } catch (GeneralSecurityException exception) {
                throw new IllegalStateException("SHA-256 is unavailable");
            }
        }
    }
}
