package io.workflowgod.server;

import com.fasterxml.jackson.databind.JsonNode;
import io.workflowgod.server.cases.CaseService;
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
import org.springframework.jdbc.core.JdbcTemplate;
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

/** A task that stays overdue past its escalation time tells the escalation group, once, and the case history says so. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class EscalationFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final String KEY = "escalate_test_" + UUID.randomUUID().toString().replaceAll("[^a-f]", "").substring(0, 6);

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        Path dir = copy(Path.of("../../apps/proposal-review").toAbsolutePath().normalize(), Files.createTempDirectory("wg-escalate"));
        replace(dir.resolve("app.yaml"), "key: proposal_review_app", "key: " + KEY);
        replace(dir.resolve("tasks/proposal-intake.yaml"), "assigned_to: group:Requesters",
                "assigned_to: group:Requesters\ndue_in: 1h\nescalate:\n  after: 1h\n  to: group:Approvers");
        registry.add("workflow-god.app-dir", dir::toString);
        registry.add("workflow-god.file-dir", () -> dir.resolve("files").toString());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.sla-delay-ms", () -> "86400000");
    }

    @Autowired TestRestTemplate http;
    @Autowired CaseService cases;
    @Autowired JdbcTemplate jdbc;

    @Test
    void aTaskThatStaysOverdueIsEscalatedOnce() {
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", KEY)));
        String run = c.path("runs").get(0).path("id").asText();
        assertThat(jdbc.queryForObject("select escalate_at is not null from task_runs where id = ?", Boolean.class, run)).isTrue();

        jdbc.update("update task_runs set escalate_at = now() - interval '1 minute' where id = ?", run);
        assertThat(cases.escalateDue()).isGreaterThanOrEqualTo(1);
        assertThat(ok(call("vikram", HttpMethod.GET, "/api/notifications", null)).toString()).contains("Overdue and escalated");
        assertThat(ok(call("asha", HttpMethod.GET, "/api/cases/" + c.path("id").asText(), null)).toString()).contains("Approvers was told");
        assertThat(jdbc.queryForObject("select escalate_at is null from task_runs where id = ?", Boolean.class, run)).isTrue();
        assertThat(cases.escalateDue()).as("only once").isZero();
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
