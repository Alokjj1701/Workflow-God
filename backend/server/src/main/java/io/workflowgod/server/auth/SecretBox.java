package io.workflowgod.server.auth;

import io.workflowgod.server.WgProperties;
import io.workflowgod.server.assistant.ApiKeyStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

/**
 * Encrypts small secrets the server must read back later (such as webhook signing secrets) with
 * AES-GCM and the server's own key (WG_SECRET_KEY, or the key file next to the data folder).
 * {@code purpose} is bound in, so a secret copied to another kind of row won't decrypt.
 */
@Component
public class SecretBox {

    public record Sealed(byte[] nonce, byte[] data) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public SecretBox(WgProperties props, @Value("${workflow-god.secret-key:}") String configured) {
        this.key = new SecretKeySpec(ApiKeyStore.loadSecret(configured, props.filePath().getParent().resolve("secret.key")), "AES");
    }

    public Sealed seal(String plain, String purpose) {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        return new Sealed(nonce, crypt(Cipher.ENCRYPT_MODE, nonce, plain.getBytes(StandardCharsets.UTF_8), purpose));
    }

    public String open(byte[] nonce, byte[] data, String purpose) {
        return new String(crypt(Cipher.DECRYPT_MODE, nonce, data, purpose), StandardCharsets.UTF_8);
    }

    private byte[] crypt(int mode, byte[] nonce, byte[] data, String purpose) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, key, new GCMParameterSpec(128, nonce));
            c.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A stored secret can't be read with this server's key", e);
        }
    }
}
