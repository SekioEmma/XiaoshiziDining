package com.upcpocket.xiaoshizi;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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
import javax.net.ssl.HttpsURLConnection;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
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
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

@RestController
@RequestMapping("/api/xiaoshizi/v1/auth/cas")
public class CasController {
    private static final String CAS_NAMESPACE = "http://www.yale.edu/tp/cas";
    private static final Pattern NONCE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");
    private static final Pattern SERVICE_TICKET = Pattern.compile("ST-[!-~]{1,253}");
    private static final Duration FLOW_TTL = Duration.ofMinutes(5);
    private static final int MAX_PENDING_FLOWS = 1024;
    private static final int MAX_ASSERTION_BYTES = 16 * 1024;
    private static final int VALIDATION_TIMEOUT_MS = 5000;
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final AuthService auth;
    private final AuthRateLimiter rateLimiter;
    private final boolean enabled;
    private final URI loginUri;
    private final URI validatorUri;
    private final URI serviceUri;
    private final SecretKeySpec subjectKey;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Flow> flows = new HashMap<>();

    public CasController(
            AuthService auth,
            AuthRateLimiter rateLimiter,
            @Value("${xiaoshizi.cas.enabled:false}") boolean enabled,
            @Value("${xiaoshizi.cas.login-url:}") String loginUrl,
            @Value("${xiaoshizi.cas.validator-url:}") String validatorUrl,
            @Value("${xiaoshizi.cas.service-url:}") String serviceUrl,
            @Value("${xiaoshizi.cas.subject-key-base64:}") String keyBase64) {
        this.auth = auth;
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
            subjectRef = pseudonymize(validatedSubject(serviceFor(state), ticket));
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
        return ApiResponse.ok(Map.of("status", "COMPLETE", "session", auth.loginStudent(subjectRef)));
    }

    private String validatedSubject(String service, String ticket)
            throws IOException, ParserConfigurationException, SAXException {
        var validation = URI.create(validatorUri.toASCIIString() + "?service=" + encode(service) + "&ticket=" + encode(ticket));
        var connection = (HttpsURLConnection) validation.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(VALIDATION_TIMEOUT_MS);
        connection.setReadTimeout(VALIDATION_TIMEOUT_MS);
        connection.setRequestProperty("Accept", "application/xml");
        try {
            if (connection.getResponseCode() != HttpStatus.OK.value()) {
                throw new IOException("CAS validator unavailable");
            }
            long deadline = System.nanoTime() + Duration.ofMillis(VALIDATION_TIMEOUT_MS).toNanos();
            try (var response = connection.getInputStream(); var assertion = new ByteArrayOutputStream()) {
                var chunk = new byte[4096];
                int count;
                while ((count = response.read(chunk)) != -1) {
                    if (System.nanoTime() >= deadline || assertion.size() + count > MAX_ASSERTION_BYTES) {
                        throw new IOException("CAS validator response exceeded bounds");
                    }
                    assertion.write(chunk, 0, count);
                }
                return parseSubject(assertion.toByteArray());
            }
        } finally {
            connection.disconnect();
        }
    }

    static String parseSubject(byte[] xml) throws IOException, ParserConfigurationException, SAXException {
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());

        var root = builder.parse(new ByteArrayInputStream(xml)).getDocumentElement();
        if (!isCasElement(root, "serviceResponse")) {
            throw new IOException("Invalid CAS assertion");
        }
        var success = singleCasChild(root, "authenticationSuccess");
        if (success == null || singleCasChild(root, "authenticationFailure") != null) {
            throw new IOException("CAS authentication failed");
        }
        var user = singleCasChild(success, "user");
        String subject = user == null ? "" : user.getTextContent();
        if (user == null || user.getElementsByTagName("*").getLength() != 0
                || subject.isBlank() || !subject.equals(subject.strip()) || subject.length() > 256
                || subject.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Missing or invalid CAS subject");
        }
        return subject;
    }

    private static Element singleCasChild(Element parent, String name) throws IOException {
        Element result = null;
        for (var child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && isCasElement(element, name)) {
                if (result != null) {
                    throw new IOException("Duplicate CAS assertion element");
                }
                result = element;
            }
        }
        return result;
    }

    private static boolean isCasElement(Element element, String name) {
        return CAS_NAMESPACE.equals(element.getNamespaceURI()) && name.equals(element.getLocalName());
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
