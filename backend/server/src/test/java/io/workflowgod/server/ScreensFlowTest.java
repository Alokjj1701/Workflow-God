package io.workflowgod.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** With WG_CLIENT_DIR set, the server serves the built screens itself, with sensible caching and a page policy. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class ScreensFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final String THEME_SCRIPT = "\n      document.documentElement.dataset.theme = 'dark'\n    ";
    private static Path dist;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        dist = Files.createTempDirectory("wg-dist");
        Files.createDirectories(dist.resolve("assets"));
        Files.writeString(dist.resolve("index.html"), "<!doctype html><html><head><script>" + THEME_SCRIPT
                + "</script><script type=\"module\" src=\"/assets/index-abc123.js\"></script></head><body><div id=\"root\"></div></body></html>");
        Files.writeString(dist.resolve("assets/index-abc123.js"), "console.log('hi')");
        Files.writeString(dist.resolve("favicon.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        registry.add("spring.datasource.url", () -> TEST_DB);
        registry.add("workflow-god.client-dir", () -> dist.toString());
        Path files = Files.createTempDirectory("wg-screens-files");
        registry.add("workflow-god.file-dir", files::toString);
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired TestRestTemplate http;

    @Test
    void theScreensComeFromTheSameAddressAsTheServer() throws Exception {
        // The app itself: never cached, with a policy that allows only this server and the theme script by its hash.
        ResponseEntity<String> page = http.getForEntity("/", String.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody()).contains("<div id=\"root\">");
        assertThat(page.getHeaders().getCacheControl()).contains("no-cache");
        String csp = page.getHeaders().getFirst("Content-Security-Policy");
        String hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(THEME_SCRIPT.getBytes(StandardCharsets.UTF_8)));
        assertThat(csp).contains("default-src 'self'", "script-src 'self' 'sha256-" + hash + "'", "frame-ancestors 'none'", "object-src 'none'");
        assertThat(csp).doesNotContain("unsafe-eval");

        // Built files are kept by browsers, since their names change with their content.
        ResponseEntity<String> js = http.getForEntity("/assets/index-abc123.js", String.class);
        assertThat(js.getStatusCode().value()).isEqualTo(200);
        assertThat(js.getHeaders().getCacheControl()).contains("max-age=31536000", "immutable");
        assertThat(http.getForEntity("/assets/index-old999.js", String.class).getStatusCode().value()).isEqualTo(404);

        // Other files are served as they are; any other address gets the app.
        assertThat(http.getForEntity("/favicon.svg", String.class).getBody()).contains("<svg");
        assertThat(http.getForEntity("/some/old/link", String.class).getBody()).contains("<div id=\"root\">");
        assertThat(http.getForEntity("/favicon.ico", String.class).getStatusCode().value()).isEqualTo(404);

        // Server addresses are untouched: the API still needs a sign-in and keeps its own policy.
        ResponseEntity<String> api = http.getForEntity("/api/me", String.class);
        assertThat(api.getStatusCode().value()).isEqualTo(401);
        assertThat(api.getHeaders().getFirst("Content-Security-Policy")).contains("default-src 'none'");
        assertThat(http.getForEntity("/api/health", String.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.getForEntity("/../../etc/passwd", String.class).getBody()).doesNotContain("root:");
    }
}
