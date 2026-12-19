package io.workflowgod.server;

import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Signs sample people in for tests (they are seeded with the default sample password) and caches their session tokens. */
public final class TestLogin {

    public static final String PASSWORD = "Workflow-God-1";
    private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();

    private TestLogin() {
    }

    /** The session token for this person, or null when they can't sign in. */
    @SuppressWarnings("rawtypes")
    public static String token(TestRestTemplate http, String user) {
        return TOKENS.computeIfAbsent(http.getRootUri() + "|" + user, k -> {
            ResponseEntity<Map> r = http.postForEntity("/api/auth/login", Map.of("login", user, "password", PASSWORD), Map.class);
            return r.getStatusCode().is2xxSuccessful() ? (String) r.getBody().get("token") : "none";
        });
    }

    /** Adds the person's sign-in to request headers (nothing for someone who can't sign in). */
    public static HttpHeaders sign(TestRestTemplate http, HttpHeaders h, String user) {
        String t = token(http, user);
        if (!"none".equals(t)) {
            h.setBearerAuth(t);
        }
        return h;
    }
}
