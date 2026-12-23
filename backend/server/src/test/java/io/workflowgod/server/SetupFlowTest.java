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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The first-time set-up checklist, the workspace's name and its currency. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class SetupFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final String APP = "vendor_onboarding_app";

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
            return Files.createTempDirectory("wg-setup").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void adminsSeeTheChecklistAndNameTheWorkspace() {
        try {
            JsonNode s = ok(call("meera", HttpMethod.GET, "/api/admin/setup", null));
            assertThat(s.path("total").asInt()).isEqualTo(7);
            assertThat(s.path("steps").size()).isEqualTo(7);
            assertThat(find(s.path("steps"), "you").path("link").asText()).isEqualTo("#/admin/users/edit/meera");
            assertThat(s.path("steps").get(0).path("key").asText()).isEqualTo("name");
            assertThat(s.path("steps").get(0).path("why").asText()).isNotBlank();

            // Workers can't see or change it.
            assertThat(call("requesters", HttpMethod.GET, "/api/admin/setup", null).getStatusCode().value()).isEqualTo(403);
            assertThat(call("requesters", HttpMethod.PUT, "/api/admin/setup", Map.of("workspace", "Nope")).getStatusCode().value()).isEqualTo(403);

            // Plain refusals.
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("workspace", "x")).getStatusCode().value()).isEqualTo(422);
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("workspace", "y".repeat(61))).getStatusCode().value()).isEqualTo(422);

            // Naming it ticks the first step and shows on the sign-in page and for everyone.
            JsonNode named = ok(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("workspace", "  Acme   Operations ")));
            assertThat(named.path("workspace").asText()).isEqualTo("Acme Operations");
            assertThat(find(named.path("steps"), "name").path("done").asBoolean()).isTrue();
            assertThat(http.getForObject("/api/auth/options", JsonNode.class).path("workspace").asText()).isEqualTo("Acme Operations");
            assertThat(ok(call("requesters", HttpMethod.GET, "/api/me", null)).path("workspace").asText()).isEqualTo("Acme Operations");

            // Trying it ticks itself off once a case has been started.
            ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", APP)));
            assertThat(find(ok(call("meera", HttpMethod.GET, "/api/admin/setup", null)).path("steps"), "try").path("done").asBoolean()).isTrue();

            // Putting it away, and bringing it back.
            assertThat(ok(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("hidden", true))).path("hidden").asBoolean()).isTrue();
            assertThat(ok(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("hidden", false))).path("hidden").asBoolean()).isFalse();

            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?q=Acme", null)).toString()).contains("Named the workspace");

            // Money counts in rupees until an admin picks another currency, which everyone then sees.
            assertThat(ok(call("requesters", HttpMethod.GET, "/api/me", null)).path("currency").asText()).isEqualTo("INR");
            assertThat(call("requesters", HttpMethod.PUT, "/api/admin/setup", Map.of("currency", "USD")).getStatusCode().value()).isEqualTo(403);
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("currency", "XYZ")).getStatusCode().value()).isEqualTo(422);
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("currency", "dollars")).getStatusCode().value()).isEqualTo(422);
            assertThat(ok(call("meera", HttpMethod.PUT, "/api/admin/setup", Map.of("currency", " eur "))).path("currency").asText()).isEqualTo("EUR");
            assertThat(ok(call("requesters", HttpMethod.GET, "/api/me", null)).path("currency").asText()).isEqualTo("EUR");
            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?q=EUR", null)).toString()).contains("Changed the currency");
        } finally {
            jdbc.update("delete from workspace_settings");
        }
    }

    @Test
    void theWelcomeShowsOnceAndCanBeShownAgain() {
        ok(call("requester2", HttpMethod.PUT, "/api/me/welcome", Map.of("seen", false)));
        assertThat(ok(call("requester2", HttpMethod.GET, "/api/me", null)).path("welcomed").asBoolean()).isFalse();
        assertThat(ok(call("requester2", HttpMethod.PUT, "/api/me/welcome", Map.of("seen", true))).path("welcomed").asBoolean()).isTrue();
        assertThat(ok(call("requester2", HttpMethod.GET, "/api/me", null)).path("welcomed").asBoolean()).isTrue();
        // Someone else's stays as it was.
        ok(call("budgetowners", HttpMethod.PUT, "/api/me/welcome", Map.of("seen", false)));
        assertThat(ok(call("requester2", HttpMethod.GET, "/api/me", null)).path("welcomed").asBoolean()).isTrue();
    }

    @Test
    void errorsComeBackInPlainWords() {
        HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), "requesters");
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-WG-Request", "1");
        ResponseEntity<JsonNode> garbled = http.exchange("/api/cases", HttpMethod.POST, new HttpEntity<>("{not json", h), JsonNode.class);
        assertThat(garbled.getStatusCode().value()).isEqualTo(400);
        assertThat(garbled.getBody().path("message").asText()).isEqualTo("That request couldn't be read. Reload the page and try again");
        ResponseEntity<JsonNode> nowhere = call("requesters", HttpMethod.GET, "/api/no-such-thing", null);
        assertThat(nowhere.getStatusCode().value()).isEqualTo(404);
        assertThat(nowhere.getBody().path("message").asText()).isEqualTo("There's nothing at that address");
        ResponseEntity<JsonNode> wrongMethod = call("requesters", HttpMethod.DELETE, "/api/inbox", null);
        assertThat(wrongMethod.getStatusCode().value()).isEqualTo(405);
        assertThat(wrongMethod.getBody().toString()).doesNotContain("Exception", "trace", "springframework");
    }

    private static JsonNode find(JsonNode list, String key) {
        for (JsonNode n : list) {
            if (key.equals(n.path("key").asText())) {
                return n;
            }
        }
        throw new AssertionError("No " + key + " in " + list);
    }

    private ResponseEntity<JsonNode> call(String user, HttpMethod method, String path, Object body) {
        HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), user);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), JsonNode.class);
    }

    private static JsonNode ok(ResponseEntity<JsonNode> r) {
        assertThat(r.getStatusCode().is2xxSuccessful()).as(r.getStatusCode() + " " + r.getBody()).isTrue();
        return r.getBody();
    }
}
