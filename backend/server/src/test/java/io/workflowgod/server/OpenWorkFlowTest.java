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
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Admins see all open work, give many tasks to one person, or put them back in team queues. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class OpenWorkFlowTest {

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
            return Files.createTempDirectory("wg-work").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void adminsReassignManyTasksAtOnce() {
        String r1 = startedRun("asha", "proposal_review_app");
        String r2 = startedRun("asha", "proposal_review_app");
        ok(call("asha", HttpMethod.POST, "/api/runs/" + r1 + "/claim", null));
        ok(call("asha", HttpMethod.POST, "/api/runs/" + r2 + "/claim", null));

        JsonNode page = ok(call("meera", HttpMethod.GET, "/api/admin/work?app=proposal_review_app&holder=asha&limit=500", null));
        assertThat(page.path("total").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(page.path("items").toString()).contains(r1, r2, "Asha Rao");

        // Workers can't see or move other people's work.
        assertThat(call("asha", HttpMethod.GET, "/api/admin/work", null).getStatusCode().value()).isEqualTo(403);
        assertThat(call("asha", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(r1), "to", "asha"))
                .getStatusCode().value()).isEqualTo(403);

        // Give both to Priya; an unknown task is skipped with a reason, the others still move.
        JsonNode res = ok(call("meera", HttpMethod.POST, "/api/admin/work/reassign",
                Map.of("runIds", List.of(r1, r2, "no-such-run"), "to", "priya", "note", "Asha is on a training course")));
        assertThat(res.path("done").asInt()).isEqualTo(2);
        assertThat(res.path("skipped").toString()).contains("no-such-run", "There is no such task");
        assertThat(inbox("priya")).contains(r1, r2);
        assertThat(inbox("asha")).doesNotContain(r1);
        assertThat(ok(call("priya", HttpMethod.GET, "/api/notifications", null)).toString()).contains("A task was given to you");

        // Doing it twice changes nothing.
        res = ok(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(r1), "to", "priya")));
        assertThat(res.path("done").asInt()).isZero();
        assertThat(res.path("skipped").toString()).contains("already with Priya Shah");

        // Back to the team queue.
        res = ok(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(r1))));
        assertThat(res.path("done").asInt()).isEqualTo(1);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/work?app=proposal_review_app&unheld=true&limit=500", null)).toString()).contains(r1);
        res = ok(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(r1))));
        assertThat(res.path("skipped").toString()).contains("Nobody has taken the task");

        // A task meant for the person who started the case moves to the new person completely.
        String own = startedRun("requesters", "vendor_onboarding_app");
        res = ok(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(own), "to", "requester2")));
        assertThat(res.path("done").asInt()).isEqualTo(1);
        assertThat(inbox("requesters")).doesNotContain(own);
        assertThat(inbox("requester2")).contains(own);
        res = ok(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(own))));
        assertThat(res.path("skipped").toString()).contains("no team queue");

        // Limits and plain refusals.
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            many.add("run-" + i);
        }
        assertThat(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", many, "to", "priya")).getStatusCode().value()).isEqualTo(422);
        assertThat(call("meera", HttpMethod.POST, "/api/admin/work/reassign", Map.of("runIds", List.of(r2), "to", "nobody-here"))
                .getStatusCode().value()).isEqualTo(422);

        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=cases", null)).toString())
                .contains("Gave many tasks to someone", "Put tasks back in team queues");
    }

    private String startedRun(String user, String app) {
        JsonNode c = ok(call(user, HttpMethod.POST, "/api/cases", Map.of("app", app)));
        for (JsonNode r : c.path("runs")) {
            if (r.path("status").asText().equals("OPEN")) {
                return r.path("id").asText();
            }
        }
        throw new AssertionError("No open task");
    }

    private String inbox(String user) {
        return ok(call(user, HttpMethod.GET, "/api/inbox", null)).toString();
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
