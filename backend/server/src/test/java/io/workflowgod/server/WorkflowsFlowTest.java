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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The admins' Workflows list: categories, owners, and pausing new cases. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class WorkflowsFlowTest {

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
            return Files.createTempDirectory("wg-workflows").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void adminsSeeEveryWorkflowAndCanPauseNewCases() {
        try {
            JsonNode list = ok(call("meera", HttpMethod.GET, "/api/admin/workflows", null)).path("workflows");
            assertThat(list.size()).isGreaterThanOrEqualTo(3);
            JsonNode vendor = find(list, APP);
            assertThat(vendor.path("name").asText()).isNotBlank();
            assertThat(vendor.path("version").asInt()).isPositive();
            assertThat(vendor.path("steps").asInt()).isGreaterThanOrEqualTo(50);
            assertThat(vendor.has("running")).isTrue();
            assertThat(vendor.has("publishedAt")).isTrue();

            // Workers can't see or change it.
            assertThat(call("requesters", HttpMethod.GET, "/api/admin/workflows", null).getStatusCode().value()).isEqualTo(403);
            assertThat(call("requesters", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("paused", true)).getStatusCode().value()).isEqualTo(403);

            // Plain refusals.
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("owner", "nobody-at-all")).getStatusCode().value()).isEqualTo(422);
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("category", "x".repeat(41))).getStatusCode().value()).isEqualTo(422);
            assertThat(call("meera", HttpMethod.PUT, "/api/admin/workflows/no_such_app", Map.of("paused", true)).getStatusCode().value()).isEqualTo(404);

            // Category and owner.
            JsonNode after = find(ok(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("category", "  Purchasing ", "owner", "meera")))
                    .path("workflows"), APP);
            assertThat(after.path("category").asText()).isEqualTo("Purchasing");
            assertThat(after.path("ownerId").asText()).isEqualTo("meera");
            assertThat(after.path("owner").asText()).isNotBlank();

            // Paused: no new cases, start tiles say so, running work carries on.
            find(ok(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("paused", true))).path("workflows"), APP);
            ResponseEntity<JsonNode> refused = call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", APP));
            assertThat(refused.getStatusCode().value()).isEqualTo(409);
            assertThat(refused.getBody().toString()).contains("paused");
            JsonNode tile = find(ok(call("requesters", HttpMethod.GET, "/api/apps", null)), APP);
            assertThat(tile.path("paused").asBoolean()).isTrue();
            assertThat(tile.path("canStart").asBoolean()).isFalse();
            assertThat(tile.path("category").asText()).isEqualTo("Purchasing");

            // Category and owner stay when only the pause changes.
            JsonNode resumed = find(ok(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("paused", false))).path("workflows"), APP);
            assertThat(resumed.path("paused").asBoolean()).isFalse();
            assertThat(resumed.path("category").asText()).isEqualTo("Purchasing");
            ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", APP)));

            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?q=paused", null)).toString()).contains("new cases paused");

            // Retired: can't be started, says so plainly, and comes back on request.
            JsonNode retired = find(ok(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("retired", true))).path("workflows"), APP);
            assertThat(retired.path("retired").asBoolean()).isTrue();
            assertThat(retired.path("paused").asBoolean()).isFalse();
            ResponseEntity<JsonNode> gone = call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", APP));
            assertThat(gone.getStatusCode().value()).isEqualTo(409);
            assertThat(gone.getBody().toString()).contains("retired");
            JsonNode retiredTile = find(ok(call("requesters", HttpMethod.GET, "/api/apps", null)), APP);
            assertThat(retiredTile.path("retired").asBoolean()).isTrue();
            assertThat(retiredTile.path("canStart").asBoolean()).isFalse();
            ok(call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("retired", false)));
            ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", APP)));
            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?q=retire", null)).toString()).contains("brought back from retirement");
        } finally {
            call("meera", HttpMethod.PUT, "/api/admin/workflows/" + APP, Map.of("paused", false, "retired", false, "category", "", "owner", ""));
        }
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
