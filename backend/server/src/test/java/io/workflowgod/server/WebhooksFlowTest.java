package io.workflowgod.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.workflowgod.server.notify.Webhooks;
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

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.assertj.core.api.Assertions.assertThat;

/** Webhooks: signed messages to another system when cases and tasks change, with no form answers in them. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class WebhooksFlowTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        registry.add("workflow-god.file-dir", () -> tmp());
        registry.add("workflow-god.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("workflow-god.webhooks.allow-private", () -> "true");
        registry.add("workflow-god.webhooks.allow-http", () -> "true");
        registry.add("workflow-god.webhooks.delay-ms", () -> "86400000");
    }

    private static String tmp() {
        try {
            return Files.createTempDirectory("wg-hooks").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired Webhooks webhooks;
    @Autowired JdbcTemplate jdbc;

    record Received(Map<String, String> headers, String body) {
    }

    @Test
    void otherSystemsHearAboutChangesAndCanCheckTheyCameFromUs() throws Exception {
        jdbc.update("delete from webhooks where name like 'Test hook%'");
        List<Received> got = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", ex -> {
            Map<String, String> h = new HashMap<>();
            ex.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(), v.get(0)));
            got.add(new Received(h, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
            JsonNode made = ok(call("meera", HttpMethod.POST, "/api/admin/webhooks",
                    Map.of("name", "Test hook ERP", "url", url, "events", List.of("case.started", "task.opened"), "app", "proposal_review_app")));
            String secret = made.path("secret").asText();
            long id = made.path("hook").path("id").asLong();
            assertThat(secret).startsWith("whsec_");
            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/webhooks", null)).toString()).contains("Test hook ERP").doesNotContain(secret);

            // A case in another app doesn't count; one in the proposal app sends two messages.
            ok(call("requesters", HttpMethod.POST, "/api/cases", Map.of("app", "vendor_onboarding_app")));
            JsonNode c = ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
            webhooks.sendDue(50);
            List<Received> mine = got.stream().filter(r -> r.body().contains(c.path("id").asText())).toList();
            assertThat(mine).extracting(r -> r.headers().get("x-wg-event")).containsExactlyInAnyOrder("case.started", "task.opened");

            Received r = mine.get(0);
            String expected = "sha256=" + hmac(secret, r.headers().get("x-wg-timestamp") + "." + r.body());
            assertThat(r.headers().get("x-wg-signature")).isEqualTo(expected);
            JsonNode body = new ObjectMapper().readTree(r.body());
            assertThat(body.path("id").asText()).isEqualTo(r.headers().get("x-wg-delivery"));
            assertThat(body.path("case").path("number").asLong()).isEqualTo(c.path("number").asLong());
            assertThat(body.has("answers")).isFalse();

            // A test message, and the deliveries list shows both as sent.
            ok(call("meera", HttpMethod.POST, "/api/admin/webhooks/" + id + "/test", null));
            webhooks.sendDue(50);
            assertThat(got).anyMatch(x -> "ping".equals(x.headers().get("x-wg-event")));
            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/webhooks/" + id + "/deliveries", null)).toString()).contains("SENT").doesNotContain("FAILED");

            // Switched off: nothing more is queued.
            ok(call("meera", HttpMethod.PUT, "/api/admin/webhooks/" + id + "/active", Map.of("active", false)));
            int before = got.size();
            ok(call("asha", HttpMethod.POST, "/api/cases", Map.of("app", "proposal_review_app")));
            webhooks.sendDue(50);
            assertThat(got).hasSize(before);

            // Admins only, and plain refusals.
            assertThat(call("asha", HttpMethod.GET, "/api/admin/webhooks", null).getStatusCode().value()).isEqualTo(403);
            assertThat(call("meera", HttpMethod.POST, "/api/admin/webhooks", Map.of("name", "x", "url", url, "events", List.of("everything")))
                    .getStatusCode().value()).isEqualTo(422);
            assertThat(call("meera", HttpMethod.POST, "/api/admin/webhooks", Map.of("name", "x", "url", "ftp://x", "events", List.of("case.started")))
                    .getStatusCode().value()).isEqualTo(422);

            ok(call("meera", HttpMethod.DELETE, "/api/admin/webhooks/" + id, null));
            assertThat(ok(call("meera", HttpMethod.GET, "/api/admin/history?group=security", null)).toString()).contains("Added a webhook", "Removed a webhook");
        } finally {
            server.stop(0);
            jdbc.update("delete from webhooks where name like 'Test hook%'");
        }
    }

    private static String hmac(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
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
