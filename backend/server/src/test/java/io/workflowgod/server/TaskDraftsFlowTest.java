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

/** Answers typed into a task but not sent yet are kept for the person typing, and cleared once the task is sent. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class TaskDraftsFlowTest {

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
            return Files.createTempDirectory("wg-drafts").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void unsentAnswersComeBackUntilTheTaskIsSent() {
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
        String run = c.path("runs").get(0).path("id").asText();
        String path = "/api/runs/" + run + "/draft";

        // Nothing kept yet.
        assertThat(call("asha", HttpMethod.GET, path, null).getBody()).isNull();

        // Asha types part of the form; only fields she can fill in are kept.
        JsonNode saved = ok(call("asha", HttpMethod.PUT, path, Map.of("answers", Map.of("project_name", "Data centre", "summary", "Move servers\nin two waves",
                "not_a_field", "sneaky"))));
        assertThat(saved.path("answers").path("project_name").asText()).isEqualTo("Data centre");
        assertThat(saved.path("answers").has("not_a_field")).isFalse();
        assertThat(saved.path("savedAt").asText()).isNotBlank();

        // Back later (another tab, another device): the answers are there, exactly as typed.
        JsonNode back = ok(call("asha", HttpMethod.GET, path, null));
        assertThat(back.path("answers").path("summary").asText()).isEqualTo("Move servers\nin two waves");

        // Typing again replaces the draft rather than adding to it.
        ok(call("asha", HttpMethod.PUT, path, Map.of("answers", Map.of("project_name", "Data centre move"))));
        back = ok(call("asha", HttpMethod.GET, path, null));
        assertThat(back.path("answers").path("project_name").asText()).isEqualTo("Data centre move");
        assertThat(back.path("answers").has("summary")).isFalse();

        // Someone who can't see the case can't read or write it; an admin who can see it has no draft of their own.
        assertThat(call("priya", HttpMethod.GET, path, null).getStatusCode().value()).isEqualTo(404);
        assertThat(call("priya", HttpMethod.PUT, path, Map.of("answers", Map.of("project_name", "x"))).getStatusCode().value()).isEqualTo(404);
        assertThat(call("meera", HttpMethod.GET, path, null).getBody()).isNull();

        // Far too much is refused in plain words.
        ResponseEntity<JsonNode> huge = call("asha", HttpMethod.PUT, path, Map.of("answers", Map.of("summary", "x".repeat(600_000))));
        assertThat(huge.getStatusCode().value()).isEqualTo(422);

        // Discarding, then keeping again.
        ok(call("asha", HttpMethod.DELETE, path, null));
        assertThat(call("asha", HttpMethod.GET, path, null).getBody()).isNull();
        ok(call("asha", HttpMethod.PUT, path, Map.of("answers", Map.of("project_name", "Data centre"))));

        // Sending the task clears it, and the task can't take a draft any more.
        Map<String, Object> proposal = Map.of("project_name", "Data centre", "department", "Engineering",
                "budget_amount", 2_500_000, "start_date", "2027-02-01", "summary", "Move servers");
        ok(call("asha", HttpMethod.POST, "/api/runs/" + run + "/submit", Map.of("answers", proposal)));
        assertThat(call("asha", HttpMethod.GET, path, null).getBody()).isNull();
        assertThat(call("asha", HttpMethod.PUT, path, Map.of("answers", Map.of("project_name", "late"))).getStatusCode().value()).isEqualTo(409);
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
