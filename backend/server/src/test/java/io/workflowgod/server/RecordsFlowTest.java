package io.workflowgod.server;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Exporting cases, and removing finished cases once they are older than the organisation keeps them. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class RecordsFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static String fileDir;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        fileDir = Files.createTempDirectory("wg-records").toString();
        registry.add("spring.datasource.url", () -> TEST_DB);
        registry.add("workflow-god.file-dir", () -> fileDir);
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.retention.finished-case-days", () -> "30");
        registry.add("workflow-god.retention.check-delay-ms", () -> "86400000");
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void adminsExportCases() {
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
        String id = c.path("id").asText();
        ok(call("asha", HttpMethod.POST, "/api/cases/" + id + "/comments", Map.of("body", "=cmd|' /C calc'!A0")));

        ResponseEntity<JsonNode> one = call("meera", HttpMethod.GET, "/api/admin/cases/" + id + "/export", null);
        assertThat(one.getHeaders().getContentDisposition().isAttachment()).isTrue();
        assertThat(ok(one).path("case").path("id").asText()).isEqualTo(id);
        assertThat(one.getBody().path("comments").get(0).path("body").asText()).startsWith("=cmd");

        HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), "meera");
        ResponseEntity<String> csv = http.exchange("/api/admin/export/cases.csv?app=proposal_review_app&status=active", HttpMethod.GET, new HttpEntity<>(h), String.class);
        assertThat(csv.getStatusCode().value()).isEqualTo(200);
        assertThat(csv.getBody()).contains("Case number,App,Version,Title", "\n" + c.path("number").asText() + ",proposal_review_app,");
        assertThat(csv.getHeaders().getContentDisposition().getFilename()).isEqualTo("cases-proposal_review_app.csv");

        assertThat(call("asha", HttpMethod.GET, "/api/admin/cases/" + id + "/export", null).getStatusCode().value()).isEqualTo(403);
        assertThat(http.exchange("/api/admin/export/cases.csv", HttpMethod.GET, new HttpEntity<>(TestLogin.sign(http, new HttpHeaders(), "asha")), String.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=cases", null)).toString()).contains("Exported a case", "Exported cases as CSV");
    }

    @Test
    void oldFinishedCasesAreRemovedWithTheirFilesButNothingElse() throws Exception {
        String oldDone = started();
        String recentDone = started();
        String oldActive = started();
        String oldParent = started();
        String activeChild = started();
        String heldDone = started();

        // A file on the old finished case.
        JsonNode c = ok(call("asha", HttpMethod.GET, "/api/cases/" + oldDone, null));
        HttpHeaders fh = TestLogin.sign(http, new HttpHeaders(), "asha");
        fh.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource("numbers".getBytes()) {
            @Override
            public String getFilename() {
                return "budget.txt";
            }
        });
        ok(http.exchange("/api/runs/" + c.path("runs").get(0).path("id").asText() + "/files", HttpMethod.POST, new HttpEntity<>(parts, fh), JsonNode.class));
        assertThat(Files.isDirectory(Path.of(fileDir, oldDone))).isTrue();

        finish(oldDone, 40);
        finish(recentDone, 5);
        finish(heldDone, 40);
        assertThat(call("meera", HttpMethod.PUT, "/api/admin/cases/" + heldDone + "/hold", Map.of("hold", true, "reason", " ")).getStatusCode().value()).isEqualTo(422);
        assertThat(call("asha", HttpMethod.PUT, "/api/admin/cases/" + heldDone + "/hold", Map.of("hold", true, "reason", "Audit")).getStatusCode().value()).isEqualTo(403);
        JsonNode held = ok(call("meera", HttpMethod.PUT, "/api/admin/cases/" + heldDone + "/hold", Map.of("hold", true, "reason", "Internal audit 2027")));
        assertThat(held.path("onHold").asBoolean()).isTrue();
        assertThat(held.path("by").asText()).isEqualTo("Meera Iyer");
        jdbc.update("update cases set updated_at = now() - interval '40 days' where id = ?", UUID.fromString(oldActive));
        finish(oldParent, 40);
        jdbc.update("update cases set parent_id = ?, updated_at = now() - interval '40 days' where id = ?", UUID.fromString(oldParent), UUID.fromString(activeChild));

        JsonNode status = ok(call("meera", HttpMethod.GET, "/api/admin/retention", null));
        assertThat(status.path("days").asInt()).isEqualTo(30);
        assertThat(status.path("dueNow").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(call("asha", HttpMethod.POST, "/api/admin/retention/run", null).getStatusCode().value()).isEqualTo(403);

        assertThat(ok(call("meera", HttpMethod.POST, "/api/admin/retention/run", null)).path("removed").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(exists(oldDone)).isFalse();
        assertThat(Files.exists(Path.of(fileDir, oldDone))).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from case_comments where case_id = ?", Integer.class, UUID.fromString(oldDone))).isZero();
        assertThat(exists(recentDone)).isTrue();
        assertThat(exists(heldDone)).as("a case on hold stays").isTrue();
        ok(call("meera", HttpMethod.PUT, "/api/admin/cases/" + heldDone + "/hold", Map.of("hold", false)));
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/cases/" + heldDone + "/hold", null)).path("onHold").asBoolean()).isFalse();
        assertThat(exists(oldActive)).isTrue();
        assertThat(exists(oldParent)).as("a finished case with a running sub-case stays").isTrue();
        assertThat(exists(activeChild)).isTrue();
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=cases", null)).toString()).contains("Removed old finished cases", "Put a case on hold", "Took a case off hold");
    }

    private String started() {
        String id = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app"))).path("id").asText();
        ok(call("asha", HttpMethod.POST, "/api/cases/" + id + "/comments", Map.of("body", "note")));
        return id;
    }

    private void finish(String id, int daysAgo) {
        jdbc.update("update task_runs set status = 'CANCELLED' where case_id = ? and status = 'OPEN'", UUID.fromString(id));
        jdbc.update("update cases set status = 'COMPLETED', updated_at = now() - make_interval(days => ?) where id = ?", daysAgo, UUID.fromString(id));
    }

    private boolean exists(String id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from cases where id = ?)", Boolean.class, UUID.fromString(id)));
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
