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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Switching someone off puts the team tasks they had taken back in their team's queue. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class SwitchOffFlowTest {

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
            return Files.createTempDirectory("wg-switchoff").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void tasksDoNotWaitOnSomeoneWhoCantSignIn() {
        String id = "leaver." + UUID.randomUUID().toString().substring(0, 8);
        String temp = ok(call("meera", HttpMethod.POST, "/api/admin/users",
                Map.of("id", id, "name", "Leaving Reviewer", "groups", List.of("Reviewers")))).path("temporaryPassword").asText();
        String token = ok(http.postForEntity("/api/auth/login", Map.of("login", id, "password", temp), JsonNode.class)).path("token").asText();
        ok(bearer(token, HttpMethod.POST, "/api/auth/password", Map.of("current", temp, "password", "Quiet-harbour-river-7")));

        // A proposal reaches technical review, and the leaver takes it.
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
        String intake = c.path("runs").get(0).path("id").asText();
        c = ok(call("asha", HttpMethod.POST, "/api/runs/" + intake + "/submit", Map.of("answers", Map.of("project_name", "Switch-off check",
                "department", "Engineering", "budget_amount", 1000, "start_date", "2027-02-01", "summary", "Small"))));
        String review = null;
        for (JsonNode r : c.path("runs")) {
            if ("OPEN".equals(r.path("status").asText())) {
                review = r.path("id").asText();
            }
        }
        ok(bearer(token, HttpMethod.POST, "/api/runs/" + review + "/claim", null));

        // Switching them off hands the task back to the Reviewers queue, and says so.
        JsonNode off = ok(call("meera", HttpMethod.PUT, "/api/admin/users/" + id + "/active", Map.of("active", false)));
        assertThat(off.path("person").path("active").asBoolean()).isFalse();
        assertThat(off.path("backInQueue").asInt()).isEqualTo(1);
        String run = review;
        JsonNode inbox = ok(call("priya", HttpMethod.GET, "/api/inbox", null));
        boolean claimable = false;
        for (JsonNode i : inbox) {
            if (run.equals(i.path("runId").asText())) {
                claimable = i.path("canClaim").asBoolean();
            }
        }
        assertThat(claimable).as("the review is back in the queue for Priya to take").isTrue();

        // Switching back on changes nothing else.
        JsonNode on = ok(call("meera", HttpMethod.PUT, "/api/admin/users/" + id + "/active", Map.of("active", true)));
        assertThat(on.path("person").path("active").asBoolean()).isTrue();
        assertThat(on.path("backInQueue").asInt()).isZero();

        // Taking someone out of a team does the same for that team's tasks.
        ok(bearer(token2(id), HttpMethod.POST, "/api/runs/" + run + "/claim", null));
        ok(call("meera", HttpMethod.PUT, "/api/admin/users/" + id, Map.of("groups", List.of("Requesters"))));
        boolean back = false;
        for (JsonNode i : ok(call("priya", HttpMethod.GET, "/api/inbox", null))) {
            if (run.equals(i.path("runId").asText())) {
                back = i.path("canClaim").asBoolean();
            }
        }
        assertThat(back).as("the review went back to the Reviewers queue").isTrue();

    }

    private String token2(String id) {
        return ok(http.postForEntity("/api/auth/login", Map.of("login", id, "password", "Quiet-harbour-river-7"), JsonNode.class)).path("token").asText();
    }

    private ResponseEntity<JsonNode> bearer(String token, HttpMethod method, String path, Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        h.add("X-WG-Request", "1");
        return http.exchange(path, method, new HttpEntity<>(body, h), JsonNode.class);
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
