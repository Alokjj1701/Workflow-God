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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole first-time path through the same calls the screens make: an admin names the workspace,
 * makes a workflow from a ready-made one, adds people and teams; a new person signs in with a
 * temporary password, chooses their own, sees the welcome, starts a case, and the case goes through
 * every step to the end. The set-up checklist ticks off as it goes.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class FirstRunSmokeTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static Path root;

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        root = Files.createTempDirectory("wg-first-run");
        copy(Path.of("../../apps/proposal-review").toAbsolutePath().normalize(), root.resolve("proposal-review"));
        registry.add("workflow-god.apps-dir", root::toString);
        registry.add("workflow-god.file-dir", () -> root.resolve("files").toString());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void anAdminSetsUpAndANewTeamRunsItsFirstCase() {
        String s = UUID.randomUUID().toString().replaceAll("[^a-f]", "").substring(0, 5);
        String admin = TestLogin.token(http, "meera");
        try {
            // 1. Name the workspace.
            JsonNode setup = ok(call(admin, HttpMethod.PUT, "/api/admin/setup", Map.of("workspace", "Smoke " + s)));
            assertThat(step(setup, "name").path("done").asBoolean()).isTrue();

            // 2. Make a workflow from a ready-made one.
            ok(call(admin, HttpMethod.POST, "/api/design/apps", Map.of("name", "Time off " + s, "template", "starter:time-off")));
            String app = "time_off_" + s;
            JsonNode wf = null;
            for (JsonNode w : ok(call(admin, HttpMethod.GET, "/api/admin/workflows", null)).path("workflows")) {
                if (w.path("key").asText().equals(app)) {
                    wf = w;
                }
            }
            assertThat(wf).as("the new workflow is listed").isNotNull();
            assertThat(wf.path("steps").asInt()).isEqualTo(3);
            assertThat(step(ok(call(admin, HttpMethod.GET, "/api/admin/setup", null)), "workflow").path("done").asBoolean()).isTrue();

            // 3. Add the people who'll do the work, in teams.
            String sam = "sam" + s, maria = "maria" + s, hana = "hana" + s;
            String samPw = created(call(admin, HttpMethod.POST, "/api/admin/users", Map.of("id", sam, "name", "Sam " + s, "role", "worker", "groups", List.of("Staff"))));
            String mariaPw = created(call(admin, HttpMethod.POST, "/api/admin/users", Map.of("id", maria, "name", "Maria " + s, "role", "worker", "groups", List.of("Managers"))));
            String hanaPw = created(call(admin, HttpMethod.POST, "/api/admin/users", Map.of("id", hana, "name", "Hana " + s, "role", "worker", "groups", List.of("HR"))));
            setup = ok(call(admin, HttpMethod.GET, "/api/admin/setup", null));
            assertThat(step(setup, "people").path("done").asBoolean()).isTrue();
            assertThat(step(setup, "teams").path("done").asBoolean()).isTrue();

            // 4. Sam signs in with the temporary password, has to choose one, then sees the welcome and the start tile.
            String samT = login(sam, samPw);
            JsonNode me = ok(call(samT, HttpMethod.GET, "/api/me", null));
            assertThat(me.path("mustChangePassword").asBoolean()).isTrue();
            assertThat(call(samT, HttpMethod.POST, "/api/cases", Map.of("app", app)).getStatusCode().is2xxSuccessful()).isFalse();
            me = ok(call(samT, HttpMethod.POST, "/api/auth/password", Map.of("current", samPw, "password", "Smoke-Lantern-Quiet-82")));
            assertThat(me.path("mustChangePassword").asBoolean()).isFalse();
            assertThat(me.path("welcomed").asBoolean()).isFalse();
            assertThat(me.path("workspace").asText()).isEqualTo("Smoke " + s);
            assertThat(me.path("apps").toString()).contains(app);
            assertThat(step(ok(call(admin, HttpMethod.GET, "/api/admin/setup", null)), "invite").path("done").asBoolean()).isTrue();
            ok(call(samT, HttpMethod.PUT, "/api/me/welcome", Map.of("seen", true)));

            // 5. Sam asks for time off.
            JsonNode c = ok(call(samT, HttpMethod.POST, "/api/cases", Map.of("app", app)));
            String caseId = c.path("id").asText();
            String run = c.path("runs").get(0).path("id").asText();
            JsonNode form = ok(call(samT, HttpMethod.GET, "/api/runs/" + run + "/form", null));
            assertThat(form.path("canWork").asBoolean()).isTrue();
            assertThat(form.toString()).contains("Kind of time off", "First day off");
            ResponseEntity<JsonNode> missing = call(samT, HttpMethod.POST, "/api/runs/" + run + "/submit", Map.of("answers", Map.of("leave_type", "Holiday")));
            assertThat(missing.getStatusCode().value()).isEqualTo(422);
            assertThat(missing.getBody().path("fieldErrors").has("first_day")).isTrue();
            ok(call(samT, HttpMethod.POST, "/api/runs/" + run + "/submit", Map.of("answers",
                    Map.of("leave_type", "Holiday", "first_day", "2027-03-01", "last_day", "2027-03-05"))));

            // 6. Maria takes it from the Managers queue and approves; Hana records it.
            String mariaT = firstSignIn(maria, mariaPw);
            String approval = queued(mariaT, caseId);
            ok(call(mariaT, HttpMethod.POST, "/api/runs/" + approval + "/claim", null));
            ok(call(mariaT, HttpMethod.POST, "/api/runs/" + approval + "/submit", Map.of("answers", Map.of("manager_comment", "Enjoy"))));
            String hanaT = firstSignIn(hana, hanaPw);
            String record = queued(hanaT, caseId);
            ok(call(hanaT, HttpMethod.POST, "/api/runs/" + record + "/claim", null));
            ok(call(hanaT, HttpMethod.POST, "/api/runs/" + record + "/submit", Map.of("answers", Map.of("recorded", true))));

            // 7. The case is finished, every step done, the history chained, and Sam can see it all.
            JsonNode done = ok(call(samT, HttpMethod.GET, "/api/cases/" + caseId, null));
            assertThat(done.path("status").asText()).isEqualTo("COMPLETED");
            for (JsonNode st : done.path("steps")) {
                assertThat(st.path("status").asText()).isEqualTo("DONE");
            }
            assertThat(done.path("auditTrailIntact").asBoolean()).isTrue();
            assertThat(done.path("answers").toString()).contains("Holiday", "Enjoy");
            assertThat(step(ok(call(admin, HttpMethod.GET, "/api/admin/setup", null)), "try").path("done").asBoolean()).isTrue();
        } finally {
            jdbc.update("delete from workspace_settings");
        }
    }

    private String firstSignIn(String id, String temp) {
        String t = login(id, temp);
        ok(call(t, HttpMethod.POST, "/api/auth/password", Map.of("current", temp, "password", "Smoke-Harbor-Quiet-Gate-55")));
        return t;
    }

    private String queued(String token, String caseId) {
        for (JsonNode i : ok(call(token, HttpMethod.GET, "/api/inbox", null))) {
            if (i.path("caseId").asText().equals(caseId) && i.path("canClaim").asBoolean()) {
                return i.path("runId").asText();
            }
        }
        throw new AssertionError("Nothing to take for case " + caseId);
    }

    @SuppressWarnings("rawtypes")
    private String login(String id, String password) {
        ResponseEntity<Map> r = http.postForEntity("/api/auth/login", Map.of("login", id, "password", password), Map.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).as("sign in " + id + ": " + r.getBody()).isTrue();
        return (String) r.getBody().get("token");
    }

    private static String created(ResponseEntity<JsonNode> r) {
        String pw = ok(r).path("temporaryPassword").asText();
        assertThat(pw).isNotBlank();
        return pw;
    }

    private static JsonNode step(JsonNode setup, String key) {
        for (JsonNode n : setup.path("steps")) {
            if (key.equals(n.path("key").asText())) {
                return n;
            }
        }
        throw new AssertionError("No step " + key);
    }

    private ResponseEntity<JsonNode> call(String token, HttpMethod method, String path, Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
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
