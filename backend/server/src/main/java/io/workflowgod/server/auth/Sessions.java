package io.workflowgod.server.auth;

import io.workflowgod.server.WgProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Sign-in sessions. A session token is 32 random bytes, given to the browser in an HttpOnly cookie
 * (or to a script in the login reply); only its SHA-256 hash is stored. A session lasts
 * {@code session-hours} after it was last used, and at most 30 days.
 *
 * <p>Single sign-on plugs in here: after an identity provider (OIDC, SAML) confirms who someone is,
 * call {@link #create} for the matching directory person, exactly as the password sign-in does.
 */
@Component
public class Sessions {

    public static final String COOKIE = "wg_session";
    private static final Duration MAX_AGE = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final Duration idle;

    public Sessions(JdbcTemplate jdbc, WgProperties props) {
        this.jdbc = jdbc;
        this.idle = Duration.ofHours(props.sessionHoursOrDefault());
    }

    public Duration idle() {
        return idle;
    }

    /** Makes a session and returns its token. This is the only time the token exists in readable form. */
    public String create(String userId, String userAgent) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = "wgs_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        jdbc.update("insert into sessions (token_hash, user_id, expires_at, user_agent) values (?, ?, ?, ?)",
                hash(token), userId, Timestamp.from(Instant.now().plus(MAX_AGE)), userAgent == null ? null : userAgent.substring(0, Math.min(200, userAgent.length())));
        return token;
    }

    /** The person a token belongs to, if it is still valid. Touches the session so it stays alive while used. */
    public Optional<String> userFor(String token) {
        if (token == null || !token.startsWith("wgs_")) {
            return Optional.empty();
        }
        byte[] h = hash(token);
        Instant now = Instant.now();
        return jdbc.query("select user_id, last_seen_at, expires_at from sessions where token_hash = ?", rs -> {
            if (!rs.next()) {
                return Optional.<String>empty();
            }
            Instant seen = rs.getTimestamp(2).toInstant();
            Instant expires = rs.getTimestamp(3).toInstant();
            if (expires.isBefore(now) || seen.plus(idle).isBefore(now)) {
                jdbc.update("delete from sessions where token_hash = ?", h);
                return Optional.<String>empty();
            }
            if (seen.plus(Duration.ofMinutes(1)).isBefore(now)) {
                jdbc.update("update sessions set last_seen_at = now() where token_hash = ?", h);
            }
            return Optional.of(rs.getString(1));
        }, h);
    }

    public void end(String token) {
        if (token != null) {
            jdbc.update("delete from sessions where token_hash = ?", hash(token));
        }
    }

    /** Signs a person out everywhere, for example after a password change. Keeps {@code exceptToken} when given. */
    public void endAll(String userId, String exceptToken) {
        if (exceptToken == null) {
            jdbc.update("delete from sessions where user_id = ?", userId);
        } else {
            jdbc.update("delete from sessions where user_id = ? and token_hash <> ?", userId, hash(exceptToken));
        }
    }

    public void purgeExpired() {
        jdbc.update("delete from sessions where expires_at < now() or last_seen_at < ?", Timestamp.from(Instant.now().minus(idle)));
    }

    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
