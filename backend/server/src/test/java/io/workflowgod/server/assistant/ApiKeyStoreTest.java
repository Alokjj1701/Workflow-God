package io.workflowgod.server.assistant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Where the server's encryption key comes from. */
class ApiKeyStoreTest {

    @Test
    void makesAKeyOnceAndReusesIt(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("secret.key");
        byte[] first = ApiKeyStore.loadSecret("", file);
        assertThat(first).hasSize(32);
        assertThat(Files.getPosixFilePermissions(file)).containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
        assertThat(ApiKeyStore.loadSecret(null, file)).isEqualTo(first);
    }

    @Test
    void prefersTheConfiguredKey(@TempDir Path dir) {
        String configured = Base64.getEncoder().encodeToString(new byte[32]);
        assertThat(ApiKeyStore.loadSecret(configured, dir.resolve("secret.key"))).isEqualTo(new byte[32]);
        assertThat(dir.resolve("secret.key")).doesNotExist();
    }

    @Test
    void refusesAKeyOfTheWrongSize(@TempDir Path dir) {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> ApiKeyStore.loadSecret(shortKey, dir.resolve("secret.key"))).isInstanceOf(IllegalStateException.class);
    }
}
