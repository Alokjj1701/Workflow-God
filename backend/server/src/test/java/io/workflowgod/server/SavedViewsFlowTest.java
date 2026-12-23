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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Saved searches and filters: each person's own, plain values only, a few per screen. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class SavedViewsFlowTest {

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
            return Files.createTempDirectory("wg-views").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void peopleSaveAndReuseTheirOwnFilters() {
        for (JsonNode v : ok(call("asha", HttpMethod.GET, "/api/me/views?screen=home", null))) {
            ok(call("asha", HttpMethod.DELETE, "/api/me/views/" + v.path("id").asText(), null));
        }
        JsonNode saved = ok(call("asha", HttpMethod.PUT, "/api/me/views",
                Map.of("screen", "home", "name", "  Overdue   proposals ", "filters", Map.of("app", "proposal_review_app", "overdue", true))));
        assertThat(saved.path("name").asText()).isEqualTo("Overdue proposals");

        // Saving again under the same name (any case) replaces it.
        ok(call("asha", HttpMethod.PUT, "/api/me/views", Map.of("screen", "home", "name", "overdue PROPOSALS", "filters", Map.of("tab", "queue"))));
        JsonNode list = ok(call("asha", HttpMethod.GET, "/api/me/views?screen=home", null));
        assertThat(list.size()).isEqualTo(1);
        assertThat(list.get(0).path("filters").path("tab").asText()).isEqualTo("queue");
        assertThat(list.get(0).path("filters").has("app")).isFalse();

        // Plain values only, a few of them, on known screens.
        assertThat(call("asha", HttpMethod.PUT, "/api/me/views", Map.of("screen", "home", "name", "x", "filters", Map.of("a", Map.of("b", 1))))
                .getStatusCode().value()).isEqualTo(422);
        Map<String, Object> many = new HashMap<>();
        for (int i = 0; i < 13; i++) {
            many.put("f" + i, true);
        }
        assertThat(call("asha", HttpMethod.PUT, "/api/me/views", Map.of("screen", "home", "name", "x", "filters", many)).getStatusCode().value()).isEqualTo(422);
        assertThat(call("asha", HttpMethod.PUT, "/api/me/views", Map.of("screen", "home", "name", "", "filters", Map.of())).getStatusCode().value()).isEqualTo(422);
        assertThat(call("asha", HttpMethod.PUT, "/api/me/views", Map.of("screen", "secret", "name", "x", "filters", Map.of())).getStatusCode().value()).isEqualTo(422);

        // The Open work screen is for admins.
        assertThat(call("asha", HttpMethod.GET, "/api/me/views?screen=work", null).getStatusCode().value()).isEqualTo(403);
        JsonNode adminView = ok(call("meera", HttpMethod.PUT, "/api/me/views", Map.of("screen", "work", "name", "Legal backlog", "filters", Map.of("group", "Legal"))));

        // Each person sees and removes only their own.
        assertThat(ok(call("meera", HttpMethod.GET, "/api/me/views?screen=home", null)).toString()).doesNotContain("proposals");
        assertThat(call("asha", HttpMethod.DELETE, "/api/me/views/" + adminView.path("id").asText(), null).getStatusCode().value()).isEqualTo(404);
        ok(call("meera", HttpMethod.DELETE, "/api/me/views/" + adminView.path("id").asText(), null));
        ok(call("asha", HttpMethod.DELETE, "/api/me/views/" + list.get(0).path("id").asText(), null));
        assertThat(ok(call("asha", HttpMethod.GET, "/api/me/views?screen=home", null)).size()).isZero();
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
