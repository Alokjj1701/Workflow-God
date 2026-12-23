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
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Forms follow the version a case runs on. After a version that renames, removes and adds questions
 * (including a table), cases on the old version still show and work as they did, and new cases get
 * the new form, with no screen changes. Runs on its own copy of the proposal review app.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class VersionedFormsFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final String KEY = "versioned_forms_" + UUID.randomUUID().toString().replaceAll("[^a-f]", "").substring(0, 6);
    private static Path appDir;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        appDir = copy(Path.of("../../apps/proposal-review").toAbsolutePath().normalize(), Files.createTempDirectory("wg-versioned"));
        replace(appDir.resolve("app.yaml"), "key: proposal_review_app", "key: " + KEY);
        registry.add("workflow-god.app-dir", appDir::toString);
        registry.add("workflow-god.file-dir", () -> appDir.resolve("files").toString());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired TestRestTemplate http;
    @Autowired AppRegistry apps;

    @Test
    void oldCasesKeepTheirFormAndNewCasesGetTheNewOne() throws Exception {
        // Case A on version 1: intake done, now at the reviews.
        String a = start();
        ok(call("asha", HttpMethod.POST, "/api/runs/" + openRun(a, "proposal_intake") + "/submit", Map.of("answers", Map.of(
                "project_name", "Old style", "department", "Sales", "budget_amount", 5000, "start_date", "2027-02-01", "summary", "Written on v1"))));
        // Case C on version 1, still at intake.
        String c = start();
        int v1 = apps.slot(KEY).version();

        // Version 2: a renamed question, a choice option gone, a question removed, and a new table.
        replace(appDir.resolve("fields/proposal.yaml"), "label: Project name", "label: Project title");
        replace(appDir.resolve("fields/proposal.yaml"), "options: [Engineering, Finance, Operations, Sales]", "options: [Engineering, Finance, Operations, Legal]");
        replace(appDir.resolve("fields/proposal.yaml"), "start_date:\n  label: Planned start date\n  type: date\n", "");
        replace(appDir.resolve("question-sets/proposal-questions.yaml"), "    - start_date\n", "    - cost_lines\n");
        Files.writeString(appDir.resolve("fields/costs.yaml"), """
                cost_lines:
                  label: Cost breakdown
                  type: table
                  columns: [cost_item, cost_amount, cost_paid]
                  rules: { required: true, min_rows: 1, max_rows: 500 }
                cost_item:
                  label: Item
                  type: text
                  rules: { required: true, max_length: 80 }
                cost_amount:
                  label: Amount
                  type: money
                  rules: { required: true, min: 0 }
                cost_paid:
                  label: Already paid
                  type: yes_no
                """);
        int v2 = apps.reload(KEY);
        assertThat(v2).isGreaterThan(v1);

        // Case A still shows its version-1 answers, with version-1 labels.
        JsonNode caseA = ok(call("meera", HttpMethod.GET, "/api/cases/" + a, null));
        assertThat(caseA.path("appVersion").asInt()).isEqualTo(v1);
        assertThat(answer(caseA, "project_name").path("label").asText()).isEqualTo("Project name");
        assertThat(answer(caseA, "department").path("display").asText()).isEqualTo("Sales");
        assertThat(answer(caseA, "start_date").path("display").asText()).isNotBlank();
        // It can't be moved to version 2, since a step it has done changed: its answers stay as given.
        assertThat(call("meera", HttpMethod.POST, "/api/cases/" + a + "/move-to-newest", null).getStatusCode().value()).isEqualTo(409);
        // Its review form still shows the version-1 questions read-only.
        JsonNode reviewA = ok(call("priya", HttpMethod.GET, "/api/runs/" + openRun(a, "technical_review") + "/form", null));
        assertThat(reviewA.toString()).contains("Project name", "start_date").doesNotContain("cost_lines", "Project title");

        // Case C, still on version 1, asks the version-1 questions and takes a version-1 answer.
        String runC = openRun(c, "proposal_intake");
        JsonNode formC = ok(call("asha", HttpMethod.GET, "/api/runs/" + runC + "/form", null));
        assertThat(formC.toString()).contains("start_date", "Sales").doesNotContain("cost_lines");
        ok(call("asha", HttpMethod.POST, "/api/runs/" + runC + "/submit", Map.of("answers", Map.of(
                "project_name", "Still v1", "department", "Sales", "budget_amount", 10, "summary", "ok"))));

        // A new case gets version 2: new label, new table with its columns, no removed question.
        String b = start();
        String runB = openRun(b, "proposal_intake");
        JsonNode formB = ok(call("asha", HttpMethod.GET, "/api/runs/" + runB + "/form", null));
        assertThat(formB.toString()).contains("Project title", "\"key\":\"cost_lines\"", "\"key\":\"cost_paid\"", "Legal").doesNotContain("start_date");
        // The old option is refused on the new version, in plain words.
        ResponseEntity<JsonNode> refused = call("asha", HttpMethod.POST, "/api/runs/" + runB + "/submit", Map.of("answers", Map.of(
                "project_name", "New style", "department", "Sales", "budget_amount", 10, "summary", "v2", "cost_lines", List.of(Map.of("cost_item", "A", "cost_amount", 1)))));
        assertThat(refused.getStatusCode().value()).isEqualTo(422);
        // A table cell problem names the row.
        ResponseEntity<JsonNode> badRow = call("asha", HttpMethod.POST, "/api/runs/" + runB + "/submit", Map.of("answers", Map.of(
                "project_name", "New style", "department", "Legal", "budget_amount", 10, "summary", "v2",
                "cost_lines", List.of(Map.of("cost_item", "A", "cost_amount", 1), Map.of("cost_amount", 2)))));
        assertThat(badRow.getStatusCode().value()).isEqualTo(422);
        assertThat(badRow.getBody().path("fieldErrors").path("cost_lines").asText()).contains("row 2");

        // A big table goes through whole: 300 rows.
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 300; i++) {
            rows.add(Map.of("cost_item", "Line " + i, "cost_amount", i, "cost_paid", i % 2 == 0));
        }
        ok(call("asha", HttpMethod.POST, "/api/runs/" + runB + "/submit", Map.of("answers", Map.of(
                "project_name", "New style", "department", "Legal", "budget_amount", 10, "summary", "v2", "cost_lines", rows))));
        JsonNode caseB = ok(call("meera", HttpMethod.GET, "/api/cases/" + b, null));
        JsonNode table = answer(caseB, "cost_lines");
        assertThat(table.path("value").size()).isEqualTo(300);
        assertThat(table.path("columns").toString()).contains("Already paid");
        assertThat(answer(caseB, "project_name").path("label").asText()).isEqualTo("Project title");

        // And the next reviewer on version 2 sees the table read-only, all 300 rows.
        JsonNode reviewB = ok(call("priya", HttpMethod.GET, "/api/runs/" + openRun(b, "technical_review") + "/form", null));
        for (JsonNode s : reviewB.path("sections")) {
            for (JsonNode f : s.path("fields")) {
                if (f.path("key").asText().equals("cost_lines")) {
                    assertThat(f.path("editable").asBoolean()).isFalse();
                    assertThat(f.path("value").size()).isEqualTo(300);
                }
            }
        }
    }

    private static JsonNode answer(JsonNode caseView, String key) {
        for (JsonNode a : caseView.path("answers")) {
            if (a.path("key").asText().equals(key)) {
                return a;
            }
        }
        throw new AssertionError("No answer " + key + " in " + caseView.path("answers"));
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
