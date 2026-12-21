package io.workflowgod.server;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every address the server answers, checked the same way: signed-out callers are turned away, workers
 * can't reach admin addresses, and odd input never makes the server fail. A new address is covered as
 * soon as it exists.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class EndpointAccessTest {

    private static final String TEST_DB = System.getenv("WG_TEST_DB_URL");
    private static final Set<String> PUBLIC = Set.of("/api/auth/login", "/api/auth/options", "/api/auth/sso", "/api/auth/oidc/start",
            "/api/auth/oidc/callback", "/api/health");
    private static final List<String> ADMIN = List.of("/api/admin/", "/api/design", "/api/connect/", "/api/assistant/");
    private static final Set<String> SKIP_FOR_WORKER = Set.of("/api/auth/logout", "/api/auth/logout-all", "/api/auth/password");

    static boolean databaseAvailable() {
        return TEST_DB != null && !TEST_DB.isBlank();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws Exception {
        registry.add("spring.datasource.url", () -> TEST_DB);
        registry.add("workflow-god.file-dir", () -> tmp());
        registry.add("workflow-god.secret-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }

    private static String tmp() {
        try {
            return Files.createTempDirectory("wg-endpoints").toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void theGuessingPauseHoldsAcrossServers() {
        io.workflowgod.server.auth.LoginLimiter serverA = new io.workflowgod.server.auth.LoginLimiter(5, jdbc);
        io.workflowgod.server.auth.LoginLimiter serverB = new io.workflowgod.server.auth.LoginLimiter(5, jdbc);
        String address = "203.0.113." + (int) (Math.random() * 200);
        jdbc.update("delete from login_failures where address = ?", address);
        for (int i = 0; i < 5; i++) {
            serverA.failed(address);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> serverB.check(address))
                .hasMessageContaining("Too many wrong passwords");
        jdbc.update("delete from login_failures where address = ?", address);
        serverB.check(address);
    }

    record Call(HttpMethod method, String path) {
    }

    private List<Call> calls() {
        List<Call> out = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mappings.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = e.getKey();
            if (info.getPathPatternsCondition() == null) {
                continue;
            }
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (!pattern.startsWith("/api/")) {
                    continue;
                }
                String path = pattern.replaceAll("\\{[^}]+}", "00000000-0000-0000-0000-000000000000");
                var methods = info.getMethodsCondition().getMethods();
                if (methods.isEmpty()) {
                    out.add(new Call(HttpMethod.GET, path));
                }
                methods.forEach(m -> out.add(new Call(HttpMethod.valueOf(m.name()), path)));
            }
        }
        assertThat(out).hasSizeGreaterThan(60);
        return out;
    }

    @Test
    void signedOutCallersAreTurnedAwayEverywhereButSignIn() {
        List<String> open = new ArrayList<>();
        for (Call c : calls()) {
            if (PUBLIC.contains(c.path())) {
                continue;
            }
            HttpHeaders h = new HttpHeaders();
            h.setContentType(MediaType.APPLICATION_JSON);
            h.add("X-WG-Request", "1");
            int code = http.exchange(c.path(), c.method(), new HttpEntity<>("{}", h), String.class).getStatusCode().value();
            if (code != 401) {
                open.add(c + " -> " + code);
            }
        }
        assertThat(open).isEmpty();
    }

    @Test
    void workersCantReachAdminAddressesAndNothingFails() {
        List<String> problems = new ArrayList<>();
        for (Call c : calls()) {
            if (SKIP_FOR_WORKER.contains(c.path()) || PUBLIC.contains(c.path())) {
                continue;
            }
            HttpHeaders h = TestLogin.sign(http, new HttpHeaders(), "asha");
            h.setContentType(MediaType.APPLICATION_JSON);
            int code = http.exchange(c.path(), c.method(), new HttpEntity<>("{}", h), String.class).getStatusCode().value();
            boolean admin = ADMIN.stream().anyMatch(c.path()::startsWith);
            if (admin && code != 403) {
                problems.add(c + " -> " + code + " (admin address)");
            }
            if (code >= 500) {
                problems.add(c + " -> " + code);
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void changesFromAnotherSiteAreRefused() {
        HttpHeaders h = browser(freshLogin("asha"));
        h.set("Origin", "https://evil.example");
        assertThat(http.exchange("/api/cases", HttpMethod.POST, new HttpEntity<>(Map.of("app", "proposal_review_app"), h), String.class)
                .getStatusCode().value()).isEqualTo(403);
        h.set("Origin", "null");
        assertThat(http.exchange("/api/cases", HttpMethod.POST, new HttpEntity<>(Map.of("app", "proposal_review_app"), h), String.class)
                .getStatusCode().value()).isEqualTo(403);
        h.set("Origin", "http://localhost:5173");
        assertThat(http.exchange("/api/cases", HttpMethod.POST, new HttpEntity<>(Map.of("app", "proposal_review_app"), h), String.class)
                .getStatusCode().value()).isEqualTo(200);
        h.remove("X-WG-Request");
        assertThat(http.exchange("/api/cases", HttpMethod.POST, new HttpEntity<>(Map.of("app", "proposal_review_app"), h), String.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void signingOutEverywhereEndsEverySession() {
        HttpHeaders one = browser(freshLogin("lena"));
        HttpHeaders two = browser(freshLogin("lena"));
        assertThat(http.exchange("/api/me", HttpMethod.GET, new HttpEntity<>(two), String.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.exchange("/api/auth/logout-all", HttpMethod.POST, new HttpEntity<>(one), String.class).getStatusCode().value()).isEqualTo(204);
        assertThat(http.exchange("/api/me", HttpMethod.GET, new HttpEntity<>(two), String.class).getStatusCode().value()).isEqualTo(401);
        assertThat(http.exchange("/api/me", HttpMethod.GET, new HttpEntity<>(one), String.class).getStatusCode().value()).isEqualTo(401);
    }

    @SuppressWarnings("rawtypes")
    private String freshLogin(String user) {
        ResponseEntity<Map> r = http.postForEntity("/api/auth/login", Map.of("login", user, "password", TestLogin.PASSWORD), Map.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).isTrue();
        return (String) r.getBody().get("token");
    }

    /** A browser's request: the sign-in cookie and the screens' header, no Authorization. */
    private static HttpHeaders browser(String token) {
        HttpHeaders h = new HttpHeaders();
        h.add(HttpHeaders.COOKIE, "wg_session=" + token);
        h.add("X-WG-Request", "1");
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }
}
