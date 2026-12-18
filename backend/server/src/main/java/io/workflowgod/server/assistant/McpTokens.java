package io.workflowgod.server.assistant;

import io.workflowgod.core.engine.EngineException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * Personal tokens that let Claude Desktop or Claude Code act as one admin over MCP. A token is
 * shown once when it is made; only its SHA-256 hash is stored, so a database copy can't be used
 * to connect. Revoking deletes the row.
 */
@Repository
public class McpTokens {

    public static final String PREFIX = "wgp_";
    private static final int MAX_PER_USER = 10;

    public record TokenInfo(long id, String name, String last4, Instant createdAt, Instant lastUsedAt) {
    }

    public record Created(TokenInfo info, String token) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;

    public McpTokens(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Created create(String userId, String name) {
        Integer count = jdbc.queryForObject("select count(*) from mcp_tokens where user_id = ?", Integer.class, userId);
        if (count != null && count >= MAX_PER_USER) {
            throw new EngineException(EngineException.Kind.INVALID, "You already have " + MAX_PER_USER + " tokens. Revoke one you no longer use first.");
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String last4 = token.substring(token.length() - 4);
        Long id = jdbc.queryForObject("insert into mcp_tokens (user_id, name, token_hash, last4) values (?, ?, ?, ?) returning id",
                Long.class, userId, name, hash(token), last4);
        return new Created(new TokenInfo(id, name, last4, Instant.now(), null), token);
    }

    public List<TokenInfo> list(String userId) {
        return jdbc.query("select id, name, last4, created_at, last_used_at from mcp_tokens where user_id = ? order by created_at desc",
                (rs, i) -> new TokenInfo(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(), instant(rs.getTimestamp(5))),
                userId);
    }

    /** Revokes one of the user's own tokens. Returns false if they have no such token. */
    public boolean revoke(String userId, long id) {
        return jdbc.update("delete from mcp_tokens where id = ? and user_id = ?", id, userId) > 0;
    }

    /** The user a token belongs to, or empty if it isn't a live token. Notes when it was last used (at most once a minute). */
    public Optional<String> userFor(String token) {
        if (token == null || !token.startsWith(PREFIX) || token.length() > 100) {
            return Optional.empty();
        }
        byte[] h = hash(token);
        Optional<String> user = jdbc.query("select user_id from mcp_tokens where token_hash = ?",
                rs -> rs.next() ? Optional.of(rs.getString(1)) : Optional.<String>empty(), h);
        user.ifPresent(u -> jdbc.update("""
                update mcp_tokens set last_used_at = now()
                where token_hash = ? and (last_used_at is null or last_used_at < now() - interval '1 minute')""", h));
        return user;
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
