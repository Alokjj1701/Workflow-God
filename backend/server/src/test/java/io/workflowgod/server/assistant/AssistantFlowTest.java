package io.workflowgod.server.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.TestLogin;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.design.DesignService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The assistant's tools edit only the admin's draft, keep to the design's rules, and never publish;
 * API keys are stored encrypted and never handed back. Makes no calls to the Claude API.
 * Needs WG_TEST_DB_URL, like ServerFlowTest.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class AssistantFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final ObjectMapper JSON = new ObjectMapper();

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        Path files = Files.createTempDirectory("wg-files");
        registry.add("workflow-god.file-dir", files::toString);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(key));
    }

    @Autowired DesignTools tools;
    @Autowired DesignService design;
    @Autowired CaseService cases;
    @Autowired ApiKeyStore keys;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestRestTemplate http;

    User meera;
    User asha;

    @BeforeEach
    void setUp() {
        meera = cases.user("meera");
        asha = cases.user("asha");
        design.selectApp(meera, "proposal_review_app");
        design.discardDraft(meera);
        keys.delete("meera");
    }

    @AfterEach
    void tearDown() {
        design.discardDraft(meera);
        keys.delete("meera");
        keys.delete("test-other");
    }

    private DesignTools.Result run(String tool, Map<String, Object> input) {
        return tools.run(meera, tool, JSON.valueToTree(input), "chat");
    }

    @Test
    void describesTheAppFromLiveWhenThereIsNoDraft() {
        DesignTools.Result r = run("describe_app", Map.of());
        assertThat(r.error()).isFalse();
        assertThat(r.text()).contains("The draft matches the live design", "legal_review", "Legal review", "budget_amount > 500000", "meera");
        assertThat(design.draft(meera)).isNull();
    }

    @Test
    void editsGoIntoTheDraftAndAreChecked() {
        DesignTools.Result edit = run("edit_file", Map.of("path", "tasks/legal-review.yaml",
                "old_text", "title: Legal review", "new_text", "title: Contract review"));
        assertThat(edit.error()).isFalse();
        assertThat(edit.changedDraft()).isTrue();

        DesignService.DraftView d = design.draft(meera);
        assertThat(d.updatedVia()).isEqualTo("chat");
        assertThat(d.revision()).isEqualTo(1);
        assertThat(d.files().stream().filter(f -> f.path().equals("tasks/legal-review.yaml")).findFirst().orElseThrow().content())
                .contains("title: Contract review");
        // The live app is untouched.
        assertThat(design.liveFiles(meera).stream().filter(f -> f.path().equals("tasks/legal-review.yaml")).findFirst().orElseThrow().content())
                .contains("title: Legal review");

        DesignTools.Result check = run("check_draft", Map.of());
        assertThat(check.text()).startsWith("Valid").contains("What would change", "Contract review");

        // A second edit builds on the first.
        run("edit_file", Map.of("path", "tasks/legal-review.yaml", "old_text", "max_files: 5", "new_text", "max_files: 3"));
        assertThat(design.draft(meera).revision()).isEqualTo(2);
    }

    @Test
    void reportsProblemsInsteadOfThrowing() {
        assertThat(run("edit_file", Map.of("path", "tasks/legal-review.yaml", "old_text", "nope", "new_text", "x")).text()).contains("not found");
        assertThat(run("edit_file", Map.of("path", "tasks/legal-review.yaml", "old_text", "label", "new_text", "x")).text()).contains("more than once");
        assertThat(run("read_file", Map.of("path", "tasks/missing.yaml")).error()).isTrue();
        assertThat(run("write_file", Map.of("path", "../evil.yaml", "content", "x: 1")).error()).isTrue();
        assertThat(run("delete_file", Map.of("path", "app.yaml")).error()).isTrue();
        assertThat(run("delete_file", Map.of("path", "sample-users.yaml")).error()).isTrue();
        assertThat(run("read_file", Map.of()).text()).startsWith("Invalid input");
        assertThat(run("publish", Map.of()).error()).isTrue();
        assertThat(design.draft(meera)).isNull();
    }

    @Test
    void aBrokenDraftIsReportedNotPublished() {
        run("write_file", Map.of("path", "tasks/finance-review.yaml", "content",
                "key: finance_review\nnumber: 9\ntitle: Finance review\nassigned_to: group:Finance\nform: []\n"));
        DesignTools.Result check = run("check_draft", Map.of());
        assertThat(check.text()).startsWith("NOT valid").contains("tasks/finance-review.yaml");
        assertThat(check.summary()).startsWith("Checked:").contains("problem");
    }

    @Test
    void peopleChangesAreCheckedByTheWalkThroughs() {
        String people = run("read_file", Map.of("path", "sample-users.yaml")).text();
        assertThat(people).contains("meera");
        // The sample people only drive the saved walk-throughs (who can sign in and design is the user
        // directory's job), so taking meera out of Admins shows up as a walk-through that no longer passes.
        String noAdmin = people.replaceAll("(?s)(meera:.*?groups: \\[)[^\\]]*\\]", "$1Requesters]");
        run("write_file", Map.of("path", "sample-users.yaml", "content", noAdmin));
        assertThat(run("check_draft", Map.of()).text()).contains("FAILS").contains("Only Admins can do this");
    }

    @Test
    void whoCanSeeFollowsSectionVisibility() {
        String text = run("who_can_see", Map.of("field", "legal_notes")).text();
        assertThat(text).contains("Legal", "lena").doesNotContain("asha");
        assertThat(run("who_can_see", Map.of("field", "budget_amount")).text()).contains("asha");
        assertThat(run("who_can_see", Map.of("field", "no_such")).error()).isTrue();
    }

    @Test
    void onlyAdminsCanUseTheTools() {
        assertThatThrownBy(() -> tools.run(asha, "describe_app", JSON.createObjectNode(), "chat")).isInstanceOf(EngineException.class);
    }

    @Test
    void keysAreEncryptedAndBoundToTheirOwner() {
        String key = "sk-ant-test-" + "x".repeat(40) + "WXYZ";
        keys.save("meera", key);
        assertThat(keys.reveal("meera")).contains(key);
        assertThat(keys.info("meera").orElseThrow().last4()).isEqualTo("WXYZ");
        byte[] stored = jdbc.queryForObject("select ciphertext from admin_api_keys where user_id = 'meera'", byte[].class);
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("sk-ant");

        // Copying the row to someone else doesn't give them a working key.
        jdbc.update("insert into admin_api_keys (user_id, ciphertext, nonce, last4) select 'test-other', ciphertext, nonce, last4 from admin_api_keys where user_id = 'meera'");
        assertThatThrownBy(() -> keys.reveal("test-other")).isInstanceOf(IllegalStateException.class);

        keys.delete("meera");
        assertThat(keys.reveal("meera")).isEmpty();
    }

    @Test
    void theApiNeverReturnsTheKeyAndIsAdminOnly() throws Exception {
        keys.save("meera", "sk-ant-test-" + "y".repeat(40) + "ABCD");
        ResponseEntity<String> status = exchange("meera", HttpMethod.GET, "/api/assistant/status", null);
        assertThat(status.getStatusCode().value()).isEqualTo(200);
        JsonNode s = JSON.readTree(status.getBody());
        assertThat(s.get("hasKey").asBoolean()).isTrue();
        assertThat(s.get("last4").asText()).isEqualTo("ABCD");
        assertThat(status.getBody()).doesNotContain("sk-ant");

        assertThat(exchange("asha", HttpMethod.GET, "/api/assistant/status", null).getStatusCode().value()).isEqualTo(403);
        assertThat(exchange("asha", HttpMethod.POST, "/api/assistant/chat", Map.of("text", "hi")).getStatusCode().value()).isEqualTo(403);
        // Obviously wrong keys are refused before anything is sent to the Claude API.
        assertThat(exchange("meera", HttpMethod.PUT, "/api/assistant/key", Map.of("apiKey", "short")).getStatusCode().value()).isEqualTo(422);
        assertThat(exchange("meera", HttpMethod.GET, "/api/assistant/chat", null).getStatusCode().value()).isEqualTo(200);
    }

    private ResponseEntity<String> exchange(String user, HttpMethod method, String path, Object body) {
        HttpHeaders h = new HttpHeaders();
        TestLogin.sign(http, h, user);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), String.class);
    }
}
