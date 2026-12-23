package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Access tokens for other systems. A token acts as one person and can only do what its scopes say:
 * <ul>
 *   <li>{@code read}: look at cases, tasks, forms, files and notifications (anything with GET)</li>
 *   <li>{@code start}: start cases</li>
 *   <li>{@code work}: take, fill in, submit, send back and comment on tasks</li>
 *   <li>{@code admin}: the admin addresses, reopening and moving cases (only for an admin's token)</li>
 * </ul>
 * A token can never sign in, change a password, make or revoke tokens, change design drafts, or set
 * Claude keys, whatever its scopes. Admins make tokens on the Access tokens screen; each one has an
 * end date, at most a year away. Only a SHA-256 hash is stored.
 */
@Repository
public class ApiTokens {

    public static final String PREFIX = "wgt_";
    public static final Set<String> SCOPES = Set.of("read", "start", "work", "admin");
    public static final int MAX_DAYS = 365;
    private static final int MAX_PER_USER = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record TokenInfo(long id, String userId, String name, String last4, List<String> scopes, String createdBy, Instant createdAt,
                            Instant expiresAt, Instant lastUsedAt, boolean live) {
    }

    public record Created(TokenInfo info, String token) {
    }

    /** Who a live token acts as, and what it may do. */
    public record Grant(long id, String userId, Set<String> scopes) {
    }

    private final JdbcTemplate jdbc;

    public ApiTokens(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Created create(Directory.Person owner, String name, List<String> scopes, int days, String createdBy) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 80) {
            throw new EngineException(EngineException.Kind.INVALID, "Name the token after the system that will use it (up to 80 characters)", Map.of("name", "Required"));
        }
        Set<String> s = new LinkedHashSet<>();
        for (String x : scopes == null ? List.<String>of() : scopes) {
            if (!SCOPES.contains(x)) {
                throw new EngineException(EngineException.Kind.INVALID, "Scopes are read, start, work and admin", Map.of("scopes", "Unknown: " + x));
            }
            s.add(x);
        }
        if (s.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "Pick at least one thing the token may do", Map.of("scopes", "Required"));
        }
        if (s.contains("admin") && owner.role() != Directory.Role.admin) {
            throw new EngineException(EngineException.Kind.INVALID, "Only a token for an admin can have the admin scope", Map.of("scopes", "Not for this person"));
        }
        if (days < 1 || days > MAX_DAYS) {
            throw new EngineException(EngineException.Kind.INVALID, "A token can last from 1 to " + MAX_DAYS + " days", Map.of("days", "1 to " + MAX_DAYS));
        }
        Integer count = jdbc.queryForObject("select count(*) from api_tokens where user_id = ? and revoked_at is null and expires_at > now()",
                Integer.class, owner.id());
        if (count != null && count >= MAX_PER_USER) {
            throw new EngineException(EngineException.Kind.INVALID, owner.name() + " already has " + MAX_PER_USER + " live tokens. Revoke one first.");
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String last4 = token.substring(token.length() - 4);
        Instant expires = Instant.now().plus(Duration.ofDays(days));
        Long id = jdbc.queryForObject("""
                insert into api_tokens (user_id, name, token_hash, last4, scopes, created_by, expires_at)
                values (?, ?, ?, ?, ?, ?, ?) returning id""",
                Long.class, owner.id(), n, hash(token), last4, s.toArray(String[]::new), createdBy, Timestamp.from(expires));
        return new Created(new TokenInfo(id == null ? 0 : id, owner.id(), n, last4, List.copyOf(s), createdBy, Instant.now(), expires, null, true), token);
    }

    public List<TokenInfo> list() {
        return jdbc.query("""
                select id, user_id, name, last4, scopes, created_by, created_at, expires_at, last_used_at,
                       revoked_at is null and expires_at > now()
                from api_tokens where revoked_at is null order by created_at desc""",
                (rs, i) -> new TokenInfo(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        List.of((String[]) rs.getArray(5).getArray()), rs.getString(6), rs.getTimestamp(7).toInstant(),
                        rs.getTimestamp(8).toInstant(), instant(rs.getTimestamp(9)), rs.getBoolean(10)));
    }

    /** Stops a token working. Returns who it was for, or empty if there is no such token. */
    public Optional<String> revoke(long id) {
        return Optional.ofNullable(jdbc.query("update api_tokens set revoked_at = now() where id = ? and revoked_at is null returning user_id",
                rs -> rs.next() ? rs.getString(1) : null, id));
    }

    /** A live token's grant, noting when it was last used (at most once a minute). */
    public Optional<Grant> grantFor(String token) {
        if (token == null || !token.startsWith(PREFIX) || token.length() > 100) {
            return Optional.empty();
        }
        byte[] h = hash(token);
        Optional<Grant> g = jdbc.query("select id, user_id, scopes from api_tokens where token_hash = ? and revoked_at is null and expires_at > now()",
                rs -> rs.next() ? Optional.of(new Grant(rs.getLong(1), rs.getString(2), Set.of((String[]) rs.getArray(3).getArray())))
                        : Optional.<Grant>empty(), h);
        g.ifPresent(x -> jdbc.update("update api_tokens set last_used_at = now() where id = ? and (last_used_at is null or last_used_at < now() - interval '1 minute')",
                x.id()));
        return g;
    }

    private static final Pattern RUN_CHANGE = Pattern.compile("/api/runs/[^/]+/(form|submit|edit|return|reject|claim|release|files)");
    private static final Pattern COMMENT = Pattern.compile("/api/cases/[0-9a-fA-F-]{36}/comments");
    private static final Pattern CASE_ADMIN = Pattern.compile("/api/(cases/[0-9a-fA-F-]{36}/(reopen(/preview)?|move-to-newest)|runs/[^/]+/assign|apps/[^/]+/upgrade)");
    private static final List<String> NEVER = List.of("/api/auth/", "/api/connect/", "/api/assistant/", "/api/design/", "/api/admin/tokens", "/api/me/");

    /**
     * Whether a token with these scopes may make this call. Anything not listed here is refused, so a
     * new address stays closed to tokens until someone decides which scope it belongs to.
     */
    public static boolean allows(Set<String> scopes, String method, String path, boolean ownerIsAdmin) {
        boolean read = method.equals("GET") || method.equals("HEAD");
        for (String p : NEVER) {
            if (path.startsWith(p)) {
                return false;
            }
        }
        if (path.startsWith("/api/admin/") || CASE_ADMIN.matcher(path).matches()) {
            return ownerIsAdmin && scopes.contains("admin");
        }
        if (read) {
            return scopes.contains("read");
        }
        if (method.equals("POST") && path.equals("/api/cases")) {
            return scopes.contains("start");
        }
        if (method.equals("POST") && (RUN_CHANGE.matcher(path).matches() || COMMENT.matcher(path).matches()
                || path.startsWith("/api/notifications/"))) {
            return scopes.contains("work");
        }
        return false;
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
