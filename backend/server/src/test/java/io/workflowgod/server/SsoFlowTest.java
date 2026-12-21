package io.workflowgod.server;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Company sign-in through a trusted sign-in proxy (here the test itself, on 127.0.0.1). */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class SsoFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        String files = Files.createTempDirectory("wg-sso").toString();
        registry.add("workflow-god.file-dir", () -> files);
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.sso.header", () -> "X-Forwarded-Email");
        registry.add("workflow-god.sso.name-header", () -> "X-Forwarded-User");
        registry.add("workflow-god.sso.trusted-proxies", () -> "127.0.0.1, ::1");
        registry.add("workflow-god.sso.auto-create", () -> "true");
        registry.add("workflow-god.sso.password-login", () -> "false");
        registry.add("workflow-god.client-url", () -> "/");
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void theProxySignsPeopleInAndNewPeopleAreAddedAsWorkers() throws Exception {
        JsonNode options = http.getForObject("/api/auth/options", JsonNode.class);
        assertThat(options.path("sso").asBoolean()).isTrue();
        assertThat(options.path("passwordLogin").asBoolean()).isFalse();
        assertThat(http.postForEntity("/api/auth/login", Map.of("login", "asha", "password", "Workflow-God-1"), JsonNode.class)
                .getStatusCode().value()).isEqualTo(403);

        String email = "new." + UUID.randomUUID().toString().substring(0, 6) + "@example.test";
        HttpHeaders h = new HttpHeaders();
        h.add("X-Forwarded-Email", email);
        h.add("X-Forwarded-User", "New Starter");
        var raw = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        var r = raw.send(HttpRequest.newBuilder(URI.create(http.getRootUri() + "/api/auth/sso"))
                .header("X-Forwarded-Email", email).header("X-Forwarded-User", "New Starter").GET().build(),
                HttpResponse.BodyHandlers.discarding());
        assertThat(r.statusCode()).isEqualTo(302);
        assertThat(r.headers().firstValue("Location")).contains("/");
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).contains("wg_session=").contains("HttpOnly");

        HttpHeaders signedIn = new HttpHeaders();
        signedIn.add(HttpHeaders.COOKIE, cookie.split(";")[0]);
        JsonNode me = http.exchange("/api/me", HttpMethod.GET, new HttpEntity<>(signedIn), JsonNode.class).getBody();
        assertThat(me.path("name").asText()).isEqualTo("New Starter");
        assertThat(me.path("role").asText()).isEqualTo("worker");
        assertThat(me.path("groups").size()).isZero();
        assertThat(me.path("mustChangePassword").asBoolean()).isFalse();

        // Without the header there is nobody to sign in.
        assertThat(http.getForEntity("/api/auth/sso", JsonNode.class).getStatusCode().value()).isEqualTo(403);
        // A switched-off person can't come back through the proxy.
        String id = me.path("id").asText();
        jdbc.update("update users set active = false where id = ?", id);
        assertThat(http.exchange("/api/auth/sso", HttpMethod.GET, new HttpEntity<>(h), JsonNode.class).getStatusCode().value()).isEqualTo(403);
    }
}
