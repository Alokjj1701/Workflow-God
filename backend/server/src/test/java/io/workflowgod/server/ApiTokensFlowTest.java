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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Access tokens: act as one person, only within their scopes, until revoked or ended. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class ApiTokensFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        registry.add("workflow-god.file-dir", () -> tmp());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    private static String tmp() {
        try {
            return Files.createTempDirectory("wg-tokens").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void tokensActAsOnePersonWithinTheirScopes() {
        JsonNode made = ok(call("meera", HttpMethod.POST, "/api/admin/tokens",
                Map.of("person", "asha", "name", "ERP intake", "scopes", List.of("read", "start"), "days", 30)));
        String token = made.path("token").asText();
        assertThat(token).startsWith("wgt_");
        assertThat(made.path("info").path("person").asText()).isEqualTo("Asha Rao");

        // It works as Asha, for what it may do, with no browser header needed.
        assertThat(ok(withToken(token, HttpMethod.GET, "/api/me", null)).path("id").asText()).isEqualTo("asha");
        JsonNode c = ok(withToken(token, HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
        String run = c.path("runs").get(0).path("id").asText();

        // Not for anything else.
        assertThat(code(withToken(token, HttpMethod.POST, "/api/runs/" + run + "/claim", null))).isEqualTo(403);
        assertThat(code(withToken(token, HttpMethod.GET, "/api/admin/users", null))).isEqualTo(403);
        assertThat(code(withToken(token, HttpMethod.PUT, "/api/me/views", Map.of("screen", "home", "name", "x", "filters", Map.of())))).isEqualTo(403);
        assertThat(code(withToken(token, HttpMethod.POST, "/api/auth/password", Map.of("current", "x", "password", "y")))).isEqualTo(403);
        assertThat(code(withToken(token, HttpMethod.POST, "/api/admin/tokens", Map.of("person", "asha", "name", "more", "scopes", List.of("read"))))).isEqualTo(403);

        // The list never shows the token itself.
        String list = ok(call("meera", HttpMethod.GET, "/api/admin/tokens", null)).toString();
        assertThat(list).contains("ERP intake").doesNotContain(token);

        // Only admins make tokens, admin scope only for admins, and every token ends within a year.
        assertThat(code(call("asha", HttpMethod.POST, "/api/admin/tokens", Map.of("person", "asha", "name", "mine", "scopes", List.of("read"))))).isEqualTo(403);
        assertThat(code(call("meera", HttpMethod.POST, "/api/admin/tokens", Map.of("person", "asha", "name", "x", "scopes", List.of("admin"))))).isEqualTo(422);
        assertThat(code(call("meera", HttpMethod.POST, "/api/admin/tokens", Map.of("person", "asha", "name", "x", "scopes", List.of("read"), "days", 400)))).isEqualTo(422);
        assertThat(code(call("meera", HttpMethod.POST, "/api/admin/tokens", Map.of("person", "asha", "name", "x", "scopes", List.of("everything"))))).isEqualTo(422);

        // An ended token stops working.
        JsonNode other = ok(call("meera", HttpMethod.POST, "/api/admin/tokens", Map.of("person", "asha", "name", "Short-lived", "scopes", List.of("read"), "days", 1)));
        jdbc.update("update api_tokens set expires_at = now() - interval '1 minute' where id = ?", other.path("info").path("id").asLong());
        assertThat(code(withToken(other.path("token").asText(), HttpMethod.GET, "/api/me", null))).isEqualTo(401);

        // Revoked: stops at once.
        ok(call("meera", HttpMethod.DELETE, "/api/admin/tokens/" + made.path("info").path("id").asText(), null));
        assertThat(code(withToken(token, HttpMethod.GET, "/api/me", null))).isEqualTo(401);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=security", null)).toString())
                .contains("Made an access token for another system", "Revoked an access token");
    }

    private ResponseEntity<JsonNode> withToken(String token, HttpMethod method, String path, Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), JsonNode.class);
    }

    private ResponseEntity<JsonNode> call(String user, HttpMethod method, String path, Object body) {
        HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), user);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), JsonNode.class);
    }

    private static int code(ResponseEntity<JsonNode> r) {
        return r.getStatusCode().value();
    }

    private static JsonNode ok(ResponseEntity<JsonNode> r) {
        assertThat(r.getStatusCode().is2xxSuccessful()).as(r.getStatusCode() + " " + r.getBody()).isTrue();
        return r.getBody();
    }
}
