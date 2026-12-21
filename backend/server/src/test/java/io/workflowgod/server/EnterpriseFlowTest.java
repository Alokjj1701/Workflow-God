package io.workflowgod.server;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.load.UserFile;
import io.workflowgod.core.replay.Autopilot;
import io.workflowgod.server.notify.OutboxWorker;
import io.workflowgod.server.notify.SlaWatcher;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The enterprise pieces through the real server and Postgres: sign-in and roles, user provisioning
 * and CSV import, a vendor onboarding case driven through all 50 tasks over HTTP (child cases,
 * uploads into file fields and grids, claiming), notifications, the email outbox and overdue reminders.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class EnterpriseFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final Path VENDOR = Path.of("../../apps/vendor-onboarding").toAbsolutePath().normalize();

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        Path files = Files.createTempDirectory("wg-files");
        registry.add("workflow-god.file-dir", files::toString);
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.outbox-delay-ms", () -> "3600000");
        registry.add("workflow-god.sla-delay-ms", () -> "3600000");
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxWorker outbox;
    @Autowired SlaWatcher sla;

    @Test
    void reportsShowWhereWorkWaitsForAdminsOnly() {
        assertThat(call("asha", HttpMethod.GET, "/api/admin/reports?app=vendor_onboarding_app", null).getStatusCode().value()).isEqualTo(403);
        ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", "vendor_onboarding_app")));
        JsonNode r = ok(call("meera", HttpMethod.GET, "/api/admin/reports?app=vendor_onboarding_app", null));
        assertThat(r.path("appName").asText()).isEqualTo("Vendor onboarding");
        assertThat(r.path("weeks").size()).isEqualTo(8);
        assertThat(r.path("weeks").get(7).path("started").asInt()).isPositive();
        assertThat(r.path("totals").path("running").asInt()).isPositive();
        assertThat(r.path("tasks").toString()).contains("Request a new vendor");
        assertThat(r.path("teams").size()).isPositive();
    }

    // ---------------------------------------------------------------- sign-in and roles

    @Test
    void signInRolesAndForgedRequests() {
        assertThat(call(null, HttpMethod.GET, "/api/inbox", null).getStatusCode().value()).isEqualTo(401);
        ResponseEntity<JsonNode> wrong = http.postForEntity("/api/auth/login", Map.of("login", "asha", "password", "nope-nope-nope"), JsonNode.class);
        assertThat(wrong.getStatusCode().value()).isEqualTo(403);
        assertThat(wrong.getBody().path("message").asText()).isEqualTo("That user id or password isn't right");

        // A worker can't reach admin or designer screens.
        assertThat(call("asha", HttpMethod.GET, "/api/admin/users", null).getStatusCode().value()).isEqualTo(403);
        assertThat(call("asha", HttpMethod.GET, "/api/design", null).getStatusCode().value()).isEqualTo(403);
        assertThat(call("asha", HttpMethod.GET, "/api/connect", null).getStatusCode().value()).isEqualTo(403);
        assertThat(call("meera", HttpMethod.GET, "/api/admin/users?limit=5", null).getStatusCode().value()).isEqualTo(200);

        // A browser cookie alone can't change anything: the screens' own header is needed.
        String token = TestLogin.token(http, "asha");
        HttpHeaders cookieOnly = new HttpHeaders();
        cookieOnly.add(HttpHeaders.COOKIE, "wg_session=" + token);
        cookieOnly.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> forged = http.exchange("/api/cases", HttpMethod.POST, new HttpEntity<>(Map.of("app", "proposal_review_app"), cookieOnly), JsonNode.class);
        assertThat(forged.getStatusCode().value()).isEqualTo(403);
        assertThat(forged.getBody().path("code").asText()).isEqualTo("CSRF");
        cookieOnly.add("X-WG-Request", "1");
        ResponseEntity<JsonNode> me = http.exchange("/api/me", HttpMethod.GET, new HttpEntity<>(cookieOnly), JsonNode.class);
        assertThat(me.getStatusCode().value()).isEqualTo(200);

        // Browsers are told to be strict with every answer.
        assertThat(me.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(me.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(me.getHeaders().getFirst("Content-Security-Policy")).contains("default-src 'none'").contains("sandbox");
        assertThat(me.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        assertThat(me.getHeaders().getFirst("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void adminProvisionsPeopleAndTheyMustChooseAPassword() {
        String id = "temp." + UUID.randomUUID().toString().substring(0, 8);
        JsonNode created = ok(call("meera", HttpMethod.POST, "/api/admin/users",
                Map.of("id", id, "name", "Temp Person", "email", id + "@example.test", "groups", List.of("Procurement_India"))));
        String temp = created.path("temporaryPassword").asText();
        assertThat(temp).isNotBlank();
        assertThat(created.path("person").path("mustChangePassword").asBoolean()).isTrue();

        // Unknown groups are refused.
        assertThat(call("meera", HttpMethod.POST, "/api/admin/users", Map.of("id", id + "x", "name", "X", "groups", List.of("NoSuchGroup")))
                .getStatusCode().value()).isEqualTo(422);

        JsonNode login = ok(http.postForEntity("/api/auth/login", Map.of("login", id, "password", temp), JsonNode.class));
        String t = login.path("token").asText();
        assertThat(bearer(t, HttpMethod.GET, "/api/inbox", null).getBody().path("code").asText()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
        assertThat(bearer(t, HttpMethod.POST, "/api/auth/password", Map.of("current", temp, "password", "short")).getStatusCode().value()).isEqualTo(422);
        ok(bearer(t, HttpMethod.POST, "/api/auth/password", Map.of("current", temp, "password", "A-much-better-one-9")));
        assertThat(bearer(t, HttpMethod.GET, "/api/inbox", null).getStatusCode().value()).isEqualTo(200);

        // Switching someone off ends their sessions at once.
        ok(call("meera", HttpMethod.PUT, "/api/admin/users/" + id + "/active", Map.of("active", false)));
        assertThat(bearer(t, HttpMethod.GET, "/api/inbox", null).getStatusCode().value()).isEqualTo(401);
        // An admin can't switch themselves off.
        assertThat(call("meera", HttpMethod.PUT, "/api/admin/users/meera/active", Map.of("active", false)).getStatusCode().value()).isEqualTo(409);

        // Every change is in the admin history, which only admins can read and which shows tampering.
        assertThat(call("asha", HttpMethod.GET, "/api/admin/history", null).getStatusCode().value()).isEqualTo(403);
        JsonNode hist = ok(call("meera", HttpMethod.GET, "/api/admin/history?group=people&q=" + id, null));
        assertThat(hist.path("intact").asBoolean()).isTrue();
        assertThat(hist.path("entries").toString()).contains("Added a person").contains("Switched a person off").contains("Meera");
        Long last = jdbc.queryForObject("select max(id) from directory_events where hash is not null", Long.class);
        String detail = jdbc.queryForObject("select detail from directory_events where id = ?", String.class, last);
        jdbc.update("update directory_events set detail = ? where id = ?", "changed quietly", last);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history", null)).path("intact").asBoolean()).isFalse();
        jdbc.update("update directory_events set detail = ? where id = ?", detail, last);
        assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history", null)).path("intact").asBoolean()).isTrue();
    }

    @Test
    void csvImportIsAllOrNothingAndMarksTestUsers() {
        String a = "csv." + UUID.randomUUID().toString().substring(0, 6);
        String bad = "id,name,email,role,groups\n" + a + "1,One,,worker,Requesters\n" + a + "2,Two,,worker,NotAGroup\n";
        JsonNode r = ok(call("meera", HttpMethod.POST, "/api/admin/users/import", Map.of("csv", bad, "test", true, "defaultPassword", "Test-User-2027")));
        assertThat(r.path("problems").toString()).contains("NotAGroup");
        assertThat(r.path("created").asInt()).isZero();

        String good = "id,name,email,role,groups\n" + a + "1,One,,worker,Requesters\n\"" + a + "2\",\"Two, Jr\",,worker,KYC_India;Compliance\n";
        r = ok(call("meera", HttpMethod.POST, "/api/admin/users/import", Map.of("csv", good, "test", true, "defaultPassword", "Test-User-2027")));
        assertThat(r.path("created").asInt()).isEqualTo(2);
        JsonNode two = ok(call("meera", HttpMethod.GET, "/api/admin/users/" + a + "2", null));
        assertThat(two.path("name").asText()).isEqualTo("Two, Jr");
        assertThat(two.path("test").asBoolean()).isTrue();
        assertThat(two.path("groups").toString()).contains("KYC_India", "Compliance");
        ok(http.postForEntity("/api/auth/login", Map.of("login", a + "1", "password", "Test-User-2027"), JsonNode.class));
        r = ok(call("meera", HttpMethod.POST, "/api/admin/users/import", Map.of("csv", good, "test", true)));
        assertThat(r.path("unchanged").asInt()).isEqualTo(2);
    }

    @Test
    void theFullTestUserFileLoads() throws Exception {
        String csv = Files.readString(Path.of("../../test-data/test-users.csv"));
        JsonNode r = ok(call("meera", HttpMethod.POST, "/api/admin/users/import", Map.of("csv", csv, "test", true, "defaultPassword", "Test-User-2027")));
        assertThat(r.path("problems").size()).isZero();
        assertThat(r.path("created").asInt() + r.path("updated").asInt() + r.path("unchanged").asInt()).isEqualTo(500);
        JsonNode page = ok(call("meera", HttpMethod.GET, "/api/admin/users?q=workflowgod.test&limit=1", null));
        assertThat(page.path("total").asInt()).isGreaterThanOrEqualTo(500);
    }

    // ---------------------------------------------------------------- the 50-task flow over HTTP

    @Test
    void aVendorCaseRunsThroughAllFiftyTasksOverHttp() throws Exception {
        Map<String, User> people = UserFile.load(VENDOR.resolve("sample-users.yaml"));
        // Someone with an email, to see the outbox at work.
        ok(call("meera", HttpMethod.PUT, "/api/admin/users/procurement.india", Map.of("email", "procurement.india@example.test")));

        Map<String, Object> overrides = new HashMap<>(Map.of(
                "region", "India", "data_access", "Customer data", "system_access", true, "estimated_annual_spend", 30_000_000,
                "country_risk", "High", "security_risk", "High", "overall_risk_rating", "High", "dpa_required", true));
        overrides.put("line_items", List.of(
                Map.of("item_description", "Laptops", "item_category", "Hardware", "item_quantity", 40, "item_unit_price", 85000),
                Map.of("item_description", "Support", "item_category", "Services", "item_quantity", 1, "item_unit_price", 90000)));

        JsonNode c = ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", "vendor_onboarding_app")));
        String rootId = c.path("id").asText();
        Set<String> worked = new HashSet<>();
        Random random = new Random(3);
        boolean claimedOnce = false;
        for (int guard = 0; guard < 400; guard++) {
            List<JsonNode[]> open = openRuns(rootId, "meera");
            if (open.isEmpty()) {
                break;
            }
            JsonNode run = open.get(0)[1];
            String who = workerFor(run, people);
            assertThat(who).as("someone for " + run.path("taskTitle").asText()).isNotNull();
            String runId = run.path("id").asText();
            if (!claimedOnce && run.path("group").asText().startsWith("Procurement_")) {
                // Take it from the queue first: then it's only theirs.
                JsonNode form = ok(call(who, HttpMethod.POST, "/api/runs/" + runId + "/claim", null));
                assertThat(form.path("claimedBy").asText()).isNotBlank();
                claimedOnce = true;
            }
            Map<String, Object> answers = fill(who, runId, overrides, random);
            ok(call(who, HttpMethod.POST, "/api/runs/" + runId + "/submit", Map.of("answers", answers)));
            worked.add(run.path("stepKey").asText());
        }
        JsonNode root = ok(call("meera", HttpMethod.GET, "/api/cases/" + rootId, null));
        assertThat(root.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(worked).hasSize(50);
        assertThat(root.path("children").size()).isGreaterThanOrEqualTo(4);
        // Results of each line item came back into the grid.
        JsonNode items = null;
        for (JsonNode a : root.path("answers")) {
            if (a.path("key").asText().equals("line_items")) {
                items = a.path("value");
            }
        }
        assertThat(items).isNotNull();
        assertThat(items.get(0).path("item_decision").asText()).isNotBlank();

        // The requester heard when it finished, and the regional team when the request arrived.
        assertThat(kinds("requesters")).contains("completed");
        assertThat(kinds("procurement.india")).contains("assigned");
        Integer queued = jdbc.queryForObject("select count(*) from notification_outbox where recipient = 'procurement.india@example.test'", Integer.class);
        assertThat(queued).isPositive();
        outbox.runOnce(500);
        Integer pending = jdbc.queryForObject("select count(*) from notification_outbox where recipient = 'procurement.india@example.test' and status <> 'SENT'", Integer.class);
        assertThat(pending).isZero();

        // A worker sees their own cases, and nobody else's.
        assertThat(call("requesters", HttpMethod.GET, "/api/cases/" + rootId, null).getStatusCode().value()).isEqualTo(200);
        assertThat(call("lena", HttpMethod.GET, "/api/cases/" + rootId, null).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void claimingKeepsOthersOutAndAdminsCanReassignAndOverdueTasksAreFlagged() {
        String second = "proc2." + UUID.randomUUID().toString().substring(0, 6);
        ok(call("meera", HttpMethod.POST, "/api/admin/users",
                Map.of("id", second, "name", "Second Buyer", "groups", List.of("Procurement_India"), "password", "Blue-Lantern-2027")));
        jdbc.update("update users set must_change_password = false where id = ?", second);
        String t2 = ok(http.postForEntity("/api/auth/login", Map.of("login", second, "password", "Blue-Lantern-2027"), JsonNode.class)).path("token").asText();

        JsonNode c = ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", "vendor_onboarding_app")));
        String request = c.path("runs").get(0).path("id").asText();
        Map<String, Object> answers = fill("requesters", request, Map.of("region", "India"), new Random(1));
        c = ok(call("requesters", HttpMethod.POST, "/api/runs/" + request + "/submit", Map.of("answers", answers)));
        String triage = null;
        for (JsonNode r : c.path("runs")) {
            if (r.path("stepKey").asText().equals("request_triage")) {
                triage = r.path("id").asText();
            }
        }
        assertThat(triage).isNotNull();
        ok(call("procurement.india", HttpMethod.POST, "/api/runs/" + triage + "/claim", null));
        assertThat(bearer(t2, HttpMethod.POST, "/api/runs/" + triage + "/claim", null).getStatusCode().value()).isEqualTo(409);
        assertThat(bearer(t2, HttpMethod.POST, "/api/runs/" + triage + "/submit", Map.of("answers", Map.of())).getStatusCode().value()).isEqualTo(403);
        // The second buyer's queue no longer lists it; their "taken by others" view does.
        assertThat(bearer(t2, HttpMethod.GET, "/api/inbox?app=vendor_onboarding_app", null).getBody().toString()).doesNotContain(triage);
        assertThat(bearer(t2, HttpMethod.GET, "/api/inbox?includeTaken=true&app=vendor_onboarding_app", null).getBody().toString()).contains(triage);
        // An admin hands it over.
        ok(call("meera", HttpMethod.POST, "/api/runs/" + triage + "/assign", Map.of("to", second, "note", "Covering this week")));
        assertThat(kindsFor(second)).contains("assigned");
        assertThat(bearer(t2, HttpMethod.GET, "/api/inbox?app=vendor_onboarding_app", null).getBody().toString()).contains(triage);

        // Past its due time, the person who has it is told once.
        jdbc.update("update task_runs set due_at = now() - interval '1 hour' where id = ?", triage);
        sla.runOnce();
        sla.runOnce();
        Integer overdue = jdbc.queryForObject("select count(*) from notifications where user_id = ? and kind = 'overdue' and run_id = ?", Integer.class, second, triage);
        assertThat(overdue).isEqualTo(1);
        assertThat(bearer(t2, HttpMethod.GET, "/api/counts", null).getBody().path("overdue").asInt()).isPositive();
    }

    // ---------------------------------------------------------------- helpers

    /** Open runs in a case and all its child cases, as [case, run]. */
    private List<JsonNode[]> openRuns(String caseId, String as) {
        List<JsonNode[]> out = new ArrayList<>();
        JsonNode c = ok(call(as, HttpMethod.GET, "/api/cases/" + caseId, null));
        for (JsonNode r : c.path("runs")) {
            if (r.path("status").asText().equals("OPEN")) {
                out.add(new JsonNode[]{c, r});
            }
        }
        for (JsonNode child : c.path("children")) {
            out.addAll(openRuns(child.path("id").asText(), as));
        }
        return out;
    }

    private static String workerFor(JsonNode run, Map<String, User> people) {
        String group = run.path("group").asText(null);
        if (group == null || group.isEmpty() || run.path("group").isNull()) {
            return "requesters"; // tasks for the person who started the case
        }
        return people.values().stream().filter(u -> u.groups().contains(group)).map(User::id).findFirst().orElse(null);
    }

    /** Fills a form the way a person would, uploading real files for file questions and grid cells. */
    private Map<String, Object> fill(String who, String runId, Map<String, Object> overrides, Random random) {
        Map<String, Object> answers = new LinkedHashMap<>();
        for (int pass = 0; pass < 3; pass++) {
            JsonNode form = ok(call(who, HttpMethod.POST, "/api/runs/" + runId + "/form", Map.of("answers", answers)));
            List<ResolvedForm.Section> sections = JSON.convertValue(form.path("sections"), new TypeReference<>() {
            });
            for (ResolvedForm.Section s : sections) {
                for (ResolvedForm.Field f : s.fields()) {
                    if (!f.editable() || answers.containsKey(f.key())) {
                        continue;
                    }
                    Object v = Autopilot.sample(f, overrides, random);
                    answers.put(f.key(), withRealFiles(who, runId, f, v));
                }
            }
        }
        return answers;
    }

    @SuppressWarnings("unchecked")
    private Object withRealFiles(String who, String runId, ResolvedForm.Field f, Object v) {
        if ("file".equals(f.type())) {
            return List.of(upload(who, runId, f.key()));
        }
        if ("table".equals(f.type()) && v instanceof List<?> rows) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object r : rows) {
                Map<String, Object> row = new HashMap<>((Map<String, Object>) r);
                for (ResolvedForm.Field c : f.columns()) {
                    if ("file".equals(c.type()) && c.editable()) {
                        row.put(c.key(), List.of(upload(who, runId, f.key())));
                    }
                }
                out.add(row);
            }
            return out;
        }
        return v;
    }

    private Map<String, Object> upload(String who, String runId, String field) {
        HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), who);
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource("%PDF-1.4 test".getBytes()) {
            @Override
            public String getFilename() {
                return "evidence.pdf";
            }
        });
        ResponseEntity<JsonNode> r = http.exchange("/api/runs/" + runId + "/files?field=" + field, HttpMethod.POST, new HttpEntity<>(parts, h), JsonNode.class);
        JsonNode body = ok(r);
        return Map.of("id", body.path("id").asText(), "name", body.path("name").asText());
    }

    private List<String> kinds(String user) {
        List<String> out = new ArrayList<>();
        ok(call(user, HttpMethod.GET, "/api/notifications?limit=200", null)).forEach(n -> out.add(n.path("kind").asText()));
        return out;
    }

    private List<String> kindsFor(String userId) {
        return jdbc.queryForList("select kind from notifications where user_id = ?", String.class, userId);
    }

    private ResponseEntity<JsonNode> call(String user, HttpMethod method, String path, Object body) {
        HttpHeaders h = user == null ? new HttpHeaders() : TestLogin.sign(http, new HttpHeaders(), user);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), JsonNode.class);
    }

    private ResponseEntity<JsonNode> bearer(String token, HttpMethod method, String path, Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, h), JsonNode.class);
    }

    private static JsonNode ok(ResponseEntity<JsonNode> r) {
        assertThat(r.getStatusCode().is2xxSuccessful()).as(r.getStatusCode() + " " + r.getBody()).isTrue();
        return r.getBody();
    }
}
