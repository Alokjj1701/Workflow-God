package io.workflowgod.server;

import com.fasterxml.jackson.databind.JsonNode;
import io.workflowgod.server.app.AppRegistry;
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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Publishing a new version and moving running cases to it: the plan an admin sees, moving one case,
 * moving all that can move, and keeping a case that has already reached the changed task.
 * Runs on its own copy of the proposal review app, under its own key, so nothing else is touched.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class UpgradeFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final String KEY = "upgrade_test_" + UUID.randomUUID().toString().replaceAll("[^a-f]", "").substring(0, 6);
    private static Path appDir;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        appDir = copy(Path.of("../../apps/proposal-review").toAbsolutePath().normalize(), Files.createTempDirectory("wg-upgrade"));
        replace(appDir.resolve("app.yaml"), "key: proposal_review_app", "key: " + KEY);
        registry.add("workflow-god.app-dir", appDir::toString);
        registry.add("workflow-god.file-dir", () -> appDir.resolve("files").toString());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired TestRestTemplate http;
    @Autowired AppRegistry apps;

    @Test
    void runningCasesMoveToANewVersionWhenItIsSafe() throws Exception {
        // Case A is at technical review; case B is still at the first task.
        String a = start();
        String runA = openRun(a, "proposal_intake");
        ok(call("asha", HttpMethod.POST, "/api/runs/" + runA + "/submit", Map.of("answers", Map.of(
                "project_name", "Upgrade A", "department", "Engineering", "budget_amount", 1000, "summary", "Test"))));
        String b = start();
        int v1 = apps.slot(KEY).version();

        // Publish a version where technical review gets a new required question.
        replace(appDir.resolve("tasks/technical-review.yaml"), "      - risk_notes\n", "      - risk_notes\n      - field: legal_notes\n        required: true\n");
        int v2 = apps.reload(KEY);
        assertThat(v2).isGreaterThan(v1);

        // A worker can't see or start moves.
        assertThat(call("asha", HttpMethod.GET, "/api/apps/" + KEY + "/upgrade", null).getStatusCode().value()).isEqualTo(403);
        assertThat(call("asha", HttpMethod.POST, "/api/cases/" + b + "/move-to-newest", null).getStatusCode().value()).isEqualTo(403);

        JsonNode plan = ok(call("meera", HttpMethod.GET, "/api/apps/" + KEY + "/upgrade", null));
        assertThat(plan.path("currentVersion").asInt()).isEqualTo(v2);
        JsonNode onV1 = plan.path("versions").get(0);
        assertThat(onV1.path("version").asInt()).isEqualTo(v1);
        assertThat(onV1.path("overall").asText()).isEqualTo("NEEDS_CARE");
        assertThat(onV1.path("cases").asInt()).isEqualTo(2);
        assertThat(onV1.path("movable").asInt()).isEqualTo(1);
        assertThat(onV1.path("blocked").get(0).path("id").asText()).isEqualTo(a);
        assertThat(onV1.path("blocked").get(0).path("reason").asText()).contains("already reached \"Technical review\"");

        // Each case says whether it can move.
        JsonNode caseA = ok(call("meera", HttpMethod.GET, "/api/cases/" + a, null));
        assertThat(caseA.path("upgrade").path("canMove").asBoolean()).isFalse();
        assertThat(ok(call("asha", HttpMethod.GET, "/api/cases/" + b, null)).path("upgrade").isNull()).as("only admins see it").isTrue();
        assertThat(call("meera", HttpMethod.POST, "/api/cases/" + a + "/move-to-newest", null).getStatusCode().value()).isEqualTo(409);

        JsonNode movedB = ok(call("meera", HttpMethod.POST, "/api/cases/" + b + "/move-to-newest", null));
        assertThat(movedB.path("appVersion").asInt()).isEqualTo(v2);
        assertThat(movedB.path("upgrade").isNull()).isTrue();
        assertThat(movedB.path("events").toString()).contains("from design version " + v1 + " to version " + v2);
        assertThat(movedB.path("auditTrailIntact").asBoolean()).isTrue();

        // Moving everything that can move leaves case A where it is.
        JsonNode result = ok(call("meera", HttpMethod.POST, "/api/apps/" + KEY + "/upgrade", Map.of("fromVersion", v1)));
        assertThat(result.path("moved").asInt()).isZero();
        assertThat(result.path("kept").asInt()).isEqualTo(1);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/cases/" + a, null)).path("appVersion").asInt()).isEqualTo(v1);

        // Case B now asks the new question on technical review.
        String runB = openRun(b, "proposal_intake");
        ok(call("asha", HttpMethod.POST, "/api/runs/" + runB + "/submit", Map.of("answers", Map.of(
                "project_name", "Upgrade B", "department", "Engineering", "budget_amount", 1000, "summary", "Test"))));
        String tech = openRun(b, "technical_review");
        JsonNode form = ok(call("priya", HttpMethod.GET, "/api/runs/" + tech + "/form", null));
        assertThat(form.toString()).contains("\"key\":\"legal_notes\"");
    }

    private String start() {
        return ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", KEY))).path("id").asText();
    }

    private String openRun(String caseId, String step) {
        for (JsonNode r : ok(call("meera", HttpMethod.GET, "/api/cases/" + caseId, null)).path("runs")) {
            if (r.path("stepKey").asText().equals(step) && r.path("status").asText().equals("OPEN")) {
                return r.path("id").asText();
            }
        }
        throw new AssertionError("No open " + step + " on " + caseId);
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

    private static void replace(Path file, String from, String to) throws IOException {
        String s = Files.readString(file);
        assertThat(s).contains(from);
        Files.writeString(file, s.replace(from, to));
    }

    private static Path copy(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.sorted(Comparator.naturalOrder()).toList()) {
                Path dest = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(p, dest);
                }
            }
        }
        return to;
    }
}
