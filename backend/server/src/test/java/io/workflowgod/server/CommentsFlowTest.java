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

/** Comments on a case, with @mentions that tell people who can see it. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class CommentsFlowTest {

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
            return Files.createTempDirectory("wg-comments").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void peopleDiscussACaseAndMentionEachOther() {
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
        String caseId = c.path("id").asText();
        String run = c.path("runs").get(0).path("id").asText();
        String path = "/api/cases/" + caseId + "/comments";

        // Meera (admin) can see every case, so she is told; Priya can't see this case yet, so she isn't.
        JsonNode posted = ok(call("asha", HttpMethod.POST, path, Map.of("body", "@meera @priya the budget sheet is attached, can you look? @nobody-here", "runId", run)));
        assertThat(posted.path("comment").path("mentions").toString()).contains("meera").doesNotContain("priya");
        assertThat(posted.path("comment").path("taskTitle").asText()).isNotBlank();
        assertThat(posted.path("notTold").toString()).contains("priya", "Priya Shah");
        assertThat(ok(call("meera", HttpMethod.GET, "/api/notifications", null)).toString()).contains("Asha Rao mentioned you", "budget sheet");
        assertThat(ok(call("priya", HttpMethod.GET, "/api/notifications", null)).toString()).doesNotContain("budget sheet");

        // Meera replies; both comments show in order, text kept exactly as written.
        ok(call("meera", HttpMethod.POST, path, Map.of("body", "Looks fine <b>to me</b>, @asha")));
        JsonNode list = ok(call("asha", HttpMethod.GET, path, null));
        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(1).path("body").asText()).isEqualTo("Looks fine <b>to me</b>, @asha");
        assertThat(list.get(1).path("author").asText()).isEqualTo("Meera Iyer");

        // People who can't see the case can't read or add comments.
        assertThat(call("priya", HttpMethod.GET, path, null).getStatusCode().value()).isEqualTo(404);
        assertThat(call("priya", HttpMethod.POST, path, Map.of("body", "hello")).getStatusCode().value()).isEqualTo(404);

        // Plain refusals.
        assertThat(call("asha", HttpMethod.POST, path, Map.of("body", "  ")).getStatusCode().value()).isEqualTo(422);
        assertThat(call("asha", HttpMethod.POST, path, Map.of("body", "x".repeat(4001))).getStatusCode().value()).isEqualTo(422);
        assertThat(call("asha", HttpMethod.POST, path, Map.of("body", "hi", "runId", "not-a-run")).getStatusCode().value()).isEqualTo(422);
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
