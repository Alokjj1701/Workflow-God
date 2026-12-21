package io.workflowgod.server;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the sample proposal app through the real server and a real Postgres:
 * start, attach, validate, send back, approve, reopen, edit, and check the history.
 *
 * Uses the database in WG_TEST_DB_URL if set (user/password workflowgod), otherwise starts
 * Postgres with Docker. With neither, the test is skipped.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class ServerFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static PostgreSQLContainer<?> postgres;

    static boolean databaseAvailable() {
        if (TEST_DB != null && !TEST_DB.isBlank()) return true;
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable e) {
            return false;
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        if (TEST_DB != null && !TEST_DB.isBlank()) {
            registry.add("spring.datasource.url", () -> TEST_DB);
        } else {
            postgres = new PostgreSQLContainer<>("postgres:16-alpine");
            postgres.start();
            registry.add("spring.datasource.url", postgres::getJdbcUrl);
            registry.add("spring.datasource.username", postgres::getUsername);
            registry.add("spring.datasource.password", postgres::getPassword);
        }
        Path files = Files.createTempDirectory("wg-files");
        registry.add("workflow-god.file-dir", files::toString);
        registry.add("workflow-god.secret-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }

    @AfterAll
    static void stop() {
        if (postgres != null) postgres.stop();
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @SuppressWarnings("unchecked")
    void proposalGoesEndToEnd() {
        Map<String, Object> c = post("asha", "/api/cases", Map.of("app", "proposal_review_app"));
        String caseId = (String) c.get("id");
        String intake = openRun(c, "proposal_intake");

        // Attach a file to the first task.
        HttpHeaders fileHeaders = headers("asha");
        fileHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource("numbers".getBytes()) {
            @Override
            public String getFilename() {
                return "budget.txt";
            }
        });
        ResponseEntity<Map> uploaded = http.exchange("/api/runs/" + intake + "/files", HttpMethod.POST, new HttpEntity<>(parts, fileHeaders), Map.class);
        assertThat(uploaded.getStatusCode().value()).isEqualTo(200);
        ResponseEntity<byte[]> back = http.exchange("/api/files/" + uploaded.getBody().get("id"), HttpMethod.GET, new HttpEntity<>(headers("asha")), byte[].class);
        assertThat(back.getHeaders().getContentType().toString()).startsWith("text/plain");
        assertThat(back.getHeaders().getContentDisposition().isAttachment()).isTrue();

        // A program renamed to look like a PDF is refused.
        LinkedMultiValueMap<String, Object> fake = new LinkedMultiValueMap<>();
        fake.add("file", new ByteArrayResource(new byte[]{'M', 'Z', (byte) 0x90, 0, 3}) {
            @Override
            public String getFilename() {
                return "invoice.pdf";
            }
        });
        ResponseEntity<Map> refused = http.exchange("/api/runs/" + intake + "/files", HttpMethod.POST, new HttpEntity<>(fake, fileHeaders), Map.class);
        assertThat(refused.getStatusCode().value()).isEqualTo(422);
        assertThat((String) refused.getBody().get("message")).contains("isn't really a .pdf");

        // Missing answers are refused in plain words.
        ResponseEntity<Map> bad = exchange("asha", HttpMethod.POST, "/api/runs/" + intake + "/submit", Map.of("answers", Map.of("project_name", "X")));
        assertThat(bad.getStatusCode().value()).isEqualTo(422);
        assertThat((Map<String, String>) bad.getBody().get("fieldErrors")).containsKey("budget_amount");

        Map<String, Object> proposal = Map.of("project_name", "Data centre", "department", "Engineering",
                "budget_amount", 2_500_000, "start_date", "2027-02-01", "summary", "Move servers");
        c = post("asha", "/api/runs/" + intake + "/submit", Map.of("answers", proposal));
        assertThat(c.get("title")).isEqualTo("Proposal: Data centre");

        // Over 1,000,000 the security sign-off becomes required.
        String tech = openRun(c, "technical_review");
        ResponseEntity<Map> noSignoff = exchange("priya", HttpMethod.POST, "/api/runs/" + tech + "/submit", Map.of("answers", Map.of("technical_verdict", "Looks good")));
        assertThat(noSignoff.getStatusCode().value()).isEqualTo(422);
        c = post("priya", "/api/runs/" + tech + "/submit", Map.of("answers", Map.of("technical_verdict", "Looks good", "security_signoff", true)));

        // Legal sends it back; the requester fixes it and everything runs again.
        c = post("lena", "/api/runs/" + openRun(c, "legal_review") + "/return", Map.of("to", "proposal_intake", "comment", "Add detail"));
        c = post("asha", "/api/runs/" + openRun(c, "proposal_intake") + "/submit", Map.of("answers", proposal));
        c = post("priya", "/api/runs/" + openRun(c, "technical_review") + "/submit", Map.of("answers", Map.of("technical_verdict", "Looks good", "security_signoff", true)));
        c = post("lena", "/api/runs/" + openRun(c, "legal_review") + "/submit", Map.of("answers", Map.of("contract_reviewed", true, "legal_notes", "Private")));
        c = post("vikram", "/api/runs/" + openRun(c, "final_approval") + "/submit", Map.of("answers", Map.of("approval_notes", "Go")));
        assertThat(c.get("status")).isEqualTo("COMPLETED");

        // The requester can't see legal notes, in answers or in the history.
        Map<String, Object> asSeenByAsha = get("asha", "/api/cases/" + caseId);
        List<Map<String, Object>> answers = (List<Map<String, Object>>) asSeenByAsha.get("answers");
        assertThat(answers).extracting(a -> a.get("key")).doesNotContain("legal_notes");
        assertThat(asSeenByAsha.toString()).doesNotContain("Private");

        // Someone outside the case can't open it.
        assertThat(exchange("lena", HttpMethod.GET, "/api/cases/" + caseId, null).getStatusCode().value()).isEqualTo(200);
        assertThat(exchange("nobody", HttpMethod.GET, "/api/cases/" + caseId, null).getStatusCode().value()).isEqualTo(401);

        // Admin reopens from technical review, starting fresh; final approval opens again later.
        List<Map<String, Object>> preview = (List<Map<String, Object>>) (Object) postList("meera", "/api/cases/" + caseId + "/reopen/preview", Map.of("step", "technical_review", "mode", "from_here"));
        assertThat(preview).extracting(s -> s.get("key")).containsExactly("technical_review", "final_approval");
        c = post("meera", "/api/cases/" + caseId + "/reopen", Map.of("step", "technical_review", "mode", "from_here", "keepAnswers", false, "reason", "New finding"));
        assertThat(c.get("status")).isEqualTo("ACTIVE");

        // Admin fixes an answer without reopening anything.
        c = post("meera", "/api/runs/" + intake + "/edit", Map.of("answers", Map.of("budget_amount", 2_600_000), "reason", "Typo"));
        assertThat(c.get("auditTrailIntact")).isEqualTo(true);
        assertThat(c.toString()).contains("Total budget changed from 2,500,000 to 2,600,000");
    }

    @SuppressWarnings("unchecked")
    private static String openRun(Map<String, Object> c, String step) {
        return ((List<Map<String, Object>>) c.get("runs")).stream()
                .filter(r -> step.equals(r.get("stepKey")) && "OPEN".equals(r.get("status")))
                .map(r -> (String) r.get("id")).findFirst()
                .orElseThrow(() -> new AssertionError("No open run for " + step));
    }

    private HttpHeaders headers(String user) {
        HttpHeaders h = new HttpHeaders();
        io.workflowgod.server.TestLogin.sign(http, h, user);
        return h;
    }

    private ResponseEntity<Map> exchange(String user, HttpMethod method, String path, Object body) {
        HttpHeaders h = headers(user);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), Map.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String user, String path, Object body) {
        ResponseEntity<Map> r = exchange(user, HttpMethod.POST, path, body);
        assertThat(r.getStatusCode().value()).as(path + " " + r.getBody()).isEqualTo(200);
        return r.getBody();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String user, String path) {
        ResponseEntity<Map> r = exchange(user, HttpMethod.GET, path, null);
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        return r.getBody();
    }

    private List<?> postList(String user, String path, Object body) {
        HttpHeaders h = headers(user);
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<List> r = http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, h), List.class);
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        return r.getBody();
    }
}
