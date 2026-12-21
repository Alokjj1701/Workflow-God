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
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Out of office: tasks someone has, and tasks that open for them while away, go to the person covering. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class AwayFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final String APP = "vendor_onboarding_app";

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        registry.add("workflow-god.file-dir", () -> tmp());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.away-delay-ms", () -> "3600000");
    }

    private static String tmp() {
        try {
            return Files.createTempDirectory("wg-away").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;

    @Test
    void tasksGoToWhoeverCoversWhileSomeoneIsAway() {
        call("requesters", HttpMethod.DELETE, "/api/me/away", null);
        LocalDate today = LocalDate.now();

        // A task Asha already has.
        String before = startedRun();
        assertThat(inbox("requesters")).contains(before);

        // Plain refusals for mistakes.
        assertThat(call("requesters", HttpMethod.PUT, "/api/me/away", Map.of("startsOn", today.toString(), "endsOn", today.plusDays(2).toString(),
                "delegate", "requesters")).getStatusCode().value()).isEqualTo(422);
        assertThat(call("requesters", HttpMethod.PUT, "/api/me/away", Map.of("startsOn", today.toString(), "endsOn", today.minusDays(1).toString(),
                "delegate", "requester2")).getStatusCode().value()).isEqualTo(422);
        assertThat(call("requesters", HttpMethod.PUT, "/api/admin/users/requester2/away", Map.of()).getStatusCode().value()).isEqualTo(403);
        assertThat(ok(call("requesters", HttpMethod.GET, "/api/people?q=requester", null)).toString()).contains("requester2");

        // Asha is away from today: what she has moves to her cover at once, with a notice.
        JsonNode me = ok(call("requesters", HttpMethod.PUT, "/api/me/away", Map.of("startsOn", today.toString(), "endsOn", today.plusDays(3).toString(),
                "delegate", "requester2", "note", "Annual leave")));
        assertThat(me.path("away").path("now").asBoolean()).isTrue();
        assertThat(me.path("away").path("delegateId").asText()).isEqualTo("requester2");
        assertThat(inbox("requesters")).doesNotContain(before);
        assertThat(inbox("requester2")).contains(before);
        assertThat(ok(call("requester2", HttpMethod.GET, "/api/notifications", null)).toString()).contains("A task was given to you");

        // A task that opens for her while she is away goes straight to her cover.
        String during = startedRun();
        assertThat(inbox("requester2")).contains(during);
        assertThat(inbox("requesters")).doesNotContain(during);

        // Back early: new tasks come to her again.
        assertThat(ok(call("requesters", HttpMethod.DELETE, "/api/me/away", null)).path("away").isNull()).isTrue();
        String after = startedRun();
        assertThat(inbox("requesters")).contains(after);

        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?q=requesters", null)).toString()).contains("Set out of office");
    }

    @Test
    void adminsSetOutOfOfficeForSomeoneElse() {
        LocalDate today = LocalDate.now();
        call("meera", HttpMethod.DELETE, "/api/admin/users/budgetowners/away", null);
        assertThat(ok(call("meera", HttpMethod.PUT, "/api/admin/users/budgetowners/away", Map.of("startsOn", today.plusDays(5).toString(),
                "endsOn", today.plusDays(9).toString(), "delegate", "procurement.india", "note", "Conference"))).path("delegateId").asText())
                .isEqualTo("procurement.india");
        JsonNode got = ok(call("meera", HttpMethod.GET, "/api/admin/users/budgetowners/away", null));
        assertThat(got.path("now").asBoolean()).isFalse();
        assertThat(got.path("note").asText()).isEqualTo("Conference");
        assertThat(call("requesters", HttpMethod.GET, "/api/admin/users/budgetowners/away", null).getStatusCode().value()).isEqualTo(403);
        assertThat(call("meera", HttpMethod.GET, "/api/admin/users/nobody-at-all/away", null).getStatusCode().value()).isEqualTo(404);
        ok(call("meera", HttpMethod.DELETE, "/api/admin/users/budgetowners/away", null));
        assertThat(call("meera", HttpMethod.GET, "/api/admin/users/budgetowners/away", null).getBody()).isNull();
    }

    private String startedRun() {
        JsonNode c = ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", APP)));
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
