package io.workflowgod.server.assistant;

import io.workflowgod.server.WgProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Admins' Claude API keys, encrypted at rest with AES-GCM. The encryption key comes from
 * WG_SECRET_KEY (32 bytes, base64) or, when that isn't set, a file made once next to the data
 * folder and readable only by the server's user. The plain key is only ever held in memory while
 * a request to Claude is made.
 */
@Repository
public class ApiKeyStore {

    public record KeyInfo(String last4, Instant addedAt) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final SecretKeySpec secret;

    public ApiKeyStore(JdbcTemplate jdbc, WgProperties props, @Value("${workflow-god.secret-key:}") String configured) {
        this.jdbc = jdbc;
        this.secret = new SecretKeySpec(loadSecret(configured, props.filePath().getParent().resolve("secret.key")), "AES");
    }

    public static byte[] loadSecret(String configured, Path file) {
        try {
            if (configured != null && !configured.isBlank()) {
                return check(Base64.getDecoder().decode(configured.strip()));
            }
            if (Files.exists(file)) {
                return check(Base64.getDecoder().decode(Files.readString(file).strip()));
            }
            byte[] key = new byte[32];
            RANDOM.nextBytes(key);
            Files.createDirectories(file.getParent());
            Files.writeString(file, Base64.getEncoder().encodeToString(key) + "\n");
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // not a POSIX file system
            }
            return key;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read or create the server's secret key at " + file, e);
        }
    }

    private static byte[] check(byte[] key) {
        if (key.length != 32) {
            throw new IllegalStateException("The server's secret key must be 32 bytes (base64)");
        }
        return key;
    }

    public void save(String userId, String apiKey) {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        byte[] ct = crypt(Cipher.ENCRYPT_MODE, nonce, apiKey.getBytes(StandardCharsets.UTF_8), userId);
        String last4 = apiKey.length() <= 4 ? apiKey : apiKey.substring(apiKey.length() - 4);
        jdbc.update("""
                insert into admin_api_keys (user_id, ciphertext, nonce, last4, created_at) values (?, ?, ?, ?, now())
                on conflict (user_id) do update set ciphertext = excluded.ciphertext, nonce = excluded.nonce, last4 = excluded.last4, created_at = now()""",
                userId, ct, nonce, last4);
    }

    public Optional<KeyInfo> info(String userId) {
        return jdbc.query("select last4, created_at from admin_api_keys where user_id = ?",
                rs -> rs.next() ? Optional.of(new KeyInfo(rs.getString(1), rs.getTimestamp(2).toInstant())) : Optional.empty(), userId);
    }

    /** The plain key, for one request to Claude. */
    public Optional<String> reveal(String userId) {
        return jdbc.query("select ciphertext, nonce from admin_api_keys where user_id = ?",
                rs -> rs.next() ? Optional.of(new String(crypt(Cipher.DECRYPT_MODE, rs.getBytes(2), rs.getBytes(1), userId), StandardCharsets.UTF_8)) : Optional.empty(),
                userId);
    }

    public void delete(String userId) {
        jdbc.update("delete from admin_api_keys where user_id = ?", userId);
    }

    /** The user id is bound in as associated data, so a key copied to another person's row won't decrypt. */
    private byte[] crypt(int mode, byte[] nonce, byte[] data, String userId) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, secret, new GCMParameterSpec(128, nonce));
            c.updateAAD(userId.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The stored API key can't be read; save it again", e);
        }
    }
}
