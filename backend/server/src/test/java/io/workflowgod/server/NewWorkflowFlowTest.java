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

/** Admins make new workflows from scratch or as a copy, and people can start them straight away. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class NewWorkflowFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static Path root;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        root = Files.createTempDirectory("wg-new-apps");
        copy(Path.of("../../apps/proposal-review").toAbsolutePath().normalize(), root.resolve("proposal-review"));
        registry.add("workflow-god.apps-dir", root::toString);
        registry.add("workflow-god.file-dir", () -> root.resolve("files").toString());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired TestRestTemplate http;

    @Test
    void adminsMakeNewWorkflows() {
        String suffix = UUID.randomUUID().toString().replaceAll("[^a-f]", "").substring(0, 5);
        JsonNode templates = ok(call("meera", HttpMethod.GET, "/api/design/templates", null));
        assertThat(templates.toString()).contains("\"blank\"", "copy:proposal_review_app");

        // From scratch: a working two-step workflow, selected in the designer.
        JsonNode apps = ok(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Laptop requests " + suffix, "description", "New laptops", "template", "blank")));
        String key = "laptop_requests_" + suffix;
        assertThat(apps.toString()).contains(key);
        assertThat(selected(apps)).isEqualTo(key);
        assertThat(Files.isRegularFile(root.resolve(key.replace('_', '-')).resolve("app.yaml"))).isTrue();

        // Anyone can start it, and the first task goes to whoever started it.
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", key)));
        JsonNode run = c.path("runs").get(0);
        assertThat(run.path("stepKey").asText()).isEqualTo("request");
        assertThat(run.path("canWork").asBoolean()).isTrue();

        // A ready-made starter for a common job.
        assertThat(templates.toString()).contains("starter:purchase-request", "Time off request");
        apps = ok(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Purchases " + suffix, "template", "starter:purchase-request")));
        JsonNode pc = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "purchases_" + suffix)));
        assertThat(pc.path("runs").get(0).path("stepKey").asText()).isEqualTo("request");
        assertThat(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Nope here", "template", "starter:nope")).getStatusCode().value()).isEqualTo(404);

        // A copy of an existing app, under its own name and key.
        apps = ok(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Proposal review EU " + suffix, "template", "copy:proposal_review_app")));
        assertThat(apps.toString()).contains("proposal_review_eu_" + suffix, "Proposal review EU " + suffix);

        // The same name again gets its own key.
        apps = ok(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Laptop requests " + suffix, "template", "blank")));
        assertThat(apps.toString()).contains(key + "_2");

        // Admins only, with a sensible name.
        assertThat(call("asha", HttpMethod.POST, "/api/design/apps", Map.of("name", "Mine", "template", "blank")).getStatusCode().value()).isEqualTo(403);
        assertThat(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "x", "template", "blank")).getStatusCode().value()).isEqualTo(422);
        assertThat(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Valid name", "template", "copy:nope")).getStatusCode().value()).isEqualTo(404);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=designs", null)).toString()).contains("Made a new workflow");

        // Preview a step's form from the draft, as its team will see it.
        JsonNode files = ok(call("meera", HttpMethod.GET, "/api/design", null)).path("files");
        JsonNode p = ok(call("meera", HttpMethod.POST, "/api/design/preview", Map.of("files", files, "task", "approval")));
        assertThat(p.path("title").asText()).isEqualTo("Approve the request");
        assertThat(p.path("assignee").asText()).isEqualTo("Approvers");
        assertThat(p.path("sections").toString()).contains("Your decision", "request_title");
        assertThat(p.path("returnLabel").isNull()).isFalse();
        assertThat(call("meera", HttpMethod.POST, "/api/design/preview", Map.of("files", files, "task", "nope")).getStatusCode().value()).isEqualTo(404);
        assertThat(call("asha", HttpMethod.POST, "/api/design/preview", Map.of("files", files, "task", "approval")).getStatusCode().value()).isEqualTo(403);
        List<Map<String, String>> broken = new ArrayList<>();
        files.forEach(f -> broken.add(Map.of("path", f.path("path").asText(),
                "content", f.path("path").asText().equals("tasks/approval.yaml") ? "key: [unclosed" : f.path("content").asText())));
        ResponseEntity<JsonNode> bad = call("meera", HttpMethod.POST, "/api/design/preview", Map.of("files", broken, "task", "approval"));
        assertThat(bad.getStatusCode().value()).isEqualTo(422);
        assertThat(bad.getBody().toString()).contains("Fix the design");

        // Move a workflow between servers: download it as one file, bring it in as a new workflow.
        JsonNode file = ok(call("meera", HttpMethod.GET, "/api/admin/workflows/proposal_review_app/export", null));
        assertThat(file.path("format").asText()).isEqualTo("workflow-god/workflow-1");
        assertThat(file.path("files").toString()).contains("app.yaml", "workflows/");
        assertThat(call("asha", HttpMethod.GET, "/api/admin/workflows/proposal_review_app/export", null).getStatusCode().value()).isEqualTo(403);
        apps = ok(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Imported review " + suffix, "template", "import", "files", file.path("files"))));
        String imported = "imported_review_" + suffix;
        assertThat(selected(apps)).isEqualTo(imported);
        assertThat(ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", imported))).path("runs").get(0).path("stepKey").asText()).isEqualTo("proposal_intake");
        assertThat(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "Sneaky one", "template", "import",
                "files", List.of(Map.of("path", "../etc/passwd", "content", "x")))).getStatusCode().value()).isEqualTo(422);
        assertThat(call("meera", HttpMethod.POST, "/api/design/apps", Map.of("name", "No app file", "template", "import",
                "files", List.of(Map.of("path", "groups.yaml", "content", "A: {}")))).getBody().path("message").asText()).contains("no app.yaml");
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=designs", null)).toString()).contains("Downloaded a workflow", "brought in from a file");
    }

    private static String selected(JsonNode apps) {
        for (JsonNode a : apps) {
            if (a.path("selected").asBoolean()) {
                return a.path("key").asText();
            }
        }
        return null;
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
