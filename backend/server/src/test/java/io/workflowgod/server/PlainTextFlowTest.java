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

import java.net.URI;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A NUL character pasted into an answer, a comment or a draft is dropped instead of failing; in a web address it is refused. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class PlainTextFlowTest {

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
            return Files.createTempDirectory("wg-plain").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void aStrayNulCharacterIsDroppedNotAnError() {
        JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
        String caseId = c.path("id").asText();
        String run = c.path("runs").get(0).path("id").asText();

        JsonNode kept = ok(call("asha", HttpMethod.PUT, "/api/runs/" + run + "/draft", Map.of("answers", Map.of("project_name", "Data\u0000 centre"))));
        assertThat(kept.path("answers").path("project_name").asText()).isEqualTo("Data centre");

        JsonNode comment = ok(call("asha", HttpMethod.POST, "/api/cases/" + caseId + "/comments", Map.of("body", "Budget\u0000 sheet attached")));
        assertThat(comment.path("comment").path("body").asText()).isEqualTo("Budget sheet attached");

        Map<String, Object> proposal = Map.of("project_name", "Nul\u0000 test", "department", "Engineering",
                "budget_amount", 1000, "start_date", "2027-02-01", "summary", "Line one\u0000\nline two");
        JsonNode sent = ok(call("asha", HttpMethod.POST, "/api/runs/" + run + "/submit", Map.of("answers", proposal)));
        assertThat(sent.path("title").asText()).isEqualTo("Proposal: Nul test");

        HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), "asha");
        ResponseEntity<JsonNode> address = http.exchange(URI.create(http.getRootUri() + "/api/cases?q=a%00b"), HttpMethod.GET, new HttpEntity<>(h), JsonNode.class);
        assertThat(address.getStatusCode().value()).isEqualTo(400);
        assertThat(address.getBody().path("message").asText()).contains("isn't allowed");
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
