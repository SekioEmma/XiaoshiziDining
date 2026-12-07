package com.upcpocket.xiaoshizi.identity;

import com.upcpocket.xiaoshizi.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthService implements DiningIdentity, SchoolSessionIssuer {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9_]{3,24}");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern SCHOOL_SUBJECT_HASH = Pattern.compile("[a-f0-9]{64}");
    private static final Duration ACCESS_LIFETIME = Duration.ofMinutes(20);
    private static final Duration REFRESH_LIFETIME = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final RowMapper<Account> ACCOUNT_ROW = (row, index) ->
            new Account(row.getString("id"), row.getString("username"), row.getString("nickname"),
                    row.getString("password_hash"), row.getLong("created_at_ms"));

    private final JdbcTemplate database;
    private final boolean localRegistration;
    private final Pbkdf2PasswordEncoder passwords = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String dummyPasswordHash = passwords.encode(randomToken());

    AuthService(JdbcTemplate database, @Value("${xiaoshizi.local-registration:true}") boolean localRegistration) {
        this.database = database;
        this.localRegistration = localRegistration;
    }

    @Transactional
    public Map<String, Object> register(String usernameValue, String password, String nicknameValue) {
        if (!localRegistration) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTRATION_DISABLED", "当前未开放社区注册");
        }
        String username = username(usernameValue);
        if (!USERNAME.matcher(username).matches()) {
            throw ApiException.invalid("用户名需为 3–24 位字母、数字或下划线");
        }
        if (!validPassword(password)) {
            throw ApiException.invalid("密码需为 6–64 位且不能全为空白");
        }
        String nickname = nicknameValue == null || nicknameValue.isBlank() ? username : nickname(nicknameValue);
        if (nickname.length() > 20) {
            throw ApiException.invalid("请设置不超过 20 字的昵称");
        }
        Account account = new Account(UUID.randomUUID().toString(), username, nickname,
                passwords.encode(password), System.currentTimeMillis());
        try {
            database.update("""
                    INSERT INTO xsz_users (id, username, nickname, password_hash, created_at_ms)
                    VALUES (?, ?, ?, ?, ?)
                    """, account.id(), account.username(), account.nickname(), account.passwordHash(), account.createdAtMillis());
        } catch (DuplicateKeyException duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_TAKEN", "该用户名已被使用");
        }
        return issue(account);
    }

    @Transactional
    public Map<String, Object> login(String usernameValue, String password) {
        String username = username(usernameValue);
        if (!USERNAME.matcher(username).matches() || !validPassword(password)) {
            throw invalidCredentials();
        }
        Account account = first(database.query("""
                SELECT * FROM xsz_users WHERE username = ? AND password_hash IS NOT NULL
                """, ACCOUNT_ROW, username));
        boolean passwordMatches = passwords.matches(password, account == null ? dummyPasswordHash : account.passwordHash());
        if (account == null || !passwordMatches) {
            throw invalidCredentials();
        }
        return issue(account);
    }

    /** Only the verified CAS exchange calls this method with an already keyed subject hash. */
    @Override
    @Transactional
    public Map<String, Object> issueForVerifiedCas(String verifiedSchoolSubject) {
        if (!SCHOOL_SUBJECT_HASH.matcher(verifiedSchoolSubject).matches()) {
            throw new IllegalArgumentException("Invalid internal school subject");
        }
        Account account = first(database.query("""
                SELECT * FROM xsz_users WHERE school_subject_hash = ?
                """, ACCOUNT_ROW, verifiedSchoolSubject));
        if (account == null) {
            String username = "upc-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            account = new Account(UUID.randomUUID().toString(), username, "校园用户", null, System.currentTimeMillis());
            try {
                database.update("""
                        INSERT INTO xsz_users (id, username, nickname, school_subject_hash, created_at_ms)
                        VALUES (?, ?, ?, ?, ?)
                        """, account.id(), account.username(), account.nickname(), verifiedSchoolSubject, account.createdAtMillis());
            } catch (DuplicateKeyException duplicate) {
                throw new ApiException(HttpStatus.CONFLICT, "IDENTITY_BUSY", "账号正在建立，请重新登录");
            }
        }
        return issue(account);
    }

    @Transactional
    public Map<String, Object> refresh(String refreshToken) {
        if (refreshToken == null || !TOKEN.matcher(refreshToken).matches()) {
            throw ApiException.unauthorized();
        }
        String oldHash = hash(refreshToken);
        long now = System.currentTimeMillis();
        Account account = first(database.query("""
                SELECT u.* FROM xsz_users u JOIN xsz_sessions s ON u.id = s.user_id
                WHERE s.refresh_hash = ? AND s.refresh_expiry_ms > ?
                """, ACCOUNT_ROW, oldHash, now));
        if (account == null) {
            throw ApiException.unauthorized();
        }
        Tokens tokens = newTokens(now);
        int updated = database.update("""
                UPDATE xsz_sessions SET access_hash = ?, refresh_hash = ?, access_expiry_ms = ?, refresh_expiry_ms = ?
                WHERE refresh_hash = ? AND refresh_expiry_ms > ?
                """, hash(tokens.access()), hash(tokens.refresh()), tokens.accessExpiry(), tokens.refreshExpiry(), oldHash, now);
        if (updated != 1) {
            throw ApiException.unauthorized();
        }
        return sessionResult(account, tokens);
    }

    public Map<String, Object> user(String authorization) {
        Session session = require(authorization);
        return Map.of("id", session.userId(), "username", session.username(), "nickname", session.nickname(),
                "createdAtMillis", session.userCreatedAt());
    }

    @Transactional
    public Map<String, Object> updateNickname(String authorization, String value) {
        Session session = require(authorization);
        String nickname = nickname(value);
        database.update("UPDATE xsz_users SET nickname = ? WHERE id = ?", nickname, session.userId());
        return Map.of("id", session.userId(), "username", session.username(), "nickname", nickname,
                "createdAtMillis", session.userCreatedAt());
    }

    @Transactional
    public void logout(String authorization, String refreshToken) {
        if (refreshToken == null) {
            Session session = require(authorization);
            database.update("DELETE FROM xsz_sessions WHERE id = ?", session.sessionId());
            return;
        }
        if (!TOKEN.matcher(refreshToken).matches()) {
            throw ApiException.unauthorized();
        }
        Session session = findSession(authorization);
        // A refresh credential can revoke itself even after the paired access token expires.
        if (session == null) {
            database.update("DELETE FROM xsz_sessions WHERE refresh_hash = ?", hash(refreshToken));
        } else {
            database.update("DELETE FROM xsz_sessions WHERE refresh_hash = ? AND id = ?",
                    hash(refreshToken), session.sessionId());
        }
    }

    @Override
    public Actor requireActor(String authorization) {
        Session session = require(authorization);
        return new Actor(session.userId(), session.nickname());
    }

    Session require(String authorization) {
        Session session = findSession(authorization);
        if (session == null) {
            throw ApiException.unauthorized();
        }
        return session;
    }

    private Session findSession(String authorization) {
        if (authorization == null || authorization.length() != 50
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = authorization.substring(7);
        if (!TOKEN.matcher(token).matches()) {
            return null;
        }
        return first(database.query("""
                SELECT s.id AS session_id, u.id, u.username, u.nickname, u.created_at_ms
                FROM xsz_sessions s JOIN xsz_users u ON s.user_id = u.id
                WHERE s.access_hash = ? AND s.access_expiry_ms > ?
                """, (row, index) -> new Session(row.getString("session_id"), row.getString("id"),
                row.getString("username"), row.getString("nickname"), row.getLong("created_at_ms")),
                hash(token), System.currentTimeMillis()));
    }

    private Map<String, Object> issue(Account account) {
        long now = System.currentTimeMillis();
        Tokens tokens = newTokens(now);
        database.update("DELETE FROM xsz_sessions WHERE refresh_expiry_ms <= ?", now);
        database.update("""
                INSERT INTO xsz_sessions (id, user_id, access_hash, refresh_hash, access_expiry_ms, refresh_expiry_ms)
                VALUES (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID().toString(), account.id(), hash(tokens.access()), hash(tokens.refresh()),
                tokens.accessExpiry(), tokens.refreshExpiry());
        return sessionResult(account, tokens);
    }

    private static Map<String, Object> sessionResult(Account account, Tokens tokens) {
        return Map.of("user", Map.of("id", account.id(), "username", account.username(), "nickname", account.nickname(),
                        "createdAtMillis", account.createdAtMillis()),
                "accessToken", tokens.access(), "refreshToken", tokens.refresh(),
                "expiresInSec", ACCESS_LIFETIME.toSeconds());
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static Tokens newTokens(long now) {
        return new Tokens(randomToken(), randomToken(), now + ACCESS_LIFETIME.toMillis(),
                now + REFRESH_LIFETIME.toMillis());
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException missingAlgorithm) {
            throw new IllegalStateException(missingAlgorithm);
        }
    }

    private static <T> T first(List<T> values) {
        return values.isEmpty() ? null : values.getFirst();
    }

    private static String username(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean validPassword(String value) {
        return value != null && !value.isBlank() && value.length() >= 6 && value.length() <= 64;
    }

    private static String nickname(String value) {
        if (value == null || value.isBlank() || value.strip().length() > 20) {
            throw ApiException.invalid("昵称需为 1–20 字");
        }
        return value.strip();
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码错误");
    }

    record Session(String sessionId, String userId, String username, String nickname, long userCreatedAt) {}
    private record Account(String id, String username, String nickname, String passwordHash, long createdAtMillis) {}
    private record Tokens(String access, String refresh, long accessExpiry, long refreshExpiry) {}
}
