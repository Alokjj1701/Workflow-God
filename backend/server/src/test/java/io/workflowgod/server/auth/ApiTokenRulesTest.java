package io.workflowgod.server.auth;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ApiTokenRulesTest {

    private static final String CASE = "/api/cases/1b4e28ba-2fa1-11d2-883f-0016d3cca427";

    @Test
    void readLetsATokenLookButNotChange() {
        Set<String> read = Set.of("read");
        assertThat(ApiTokens.allows(read, "GET", "/api/inbox", false)).isTrue();
        assertThat(ApiTokens.allows(read, "GET", CASE, false)).isTrue();
        assertThat(ApiTokens.allows(read, "GET", "/api/me", false)).isTrue();
        assertThat(ApiTokens.allows(read, "POST", "/api/cases", false)).isFalse();
        assertThat(ApiTokens.allows(read, "POST", "/api/runs/r1/submit", false)).isFalse();
    }

    @Test
    void startAndWorkCoverTheirOwnCalls() {
        assertThat(ApiTokens.allows(Set.of("start"), "POST", "/api/cases", false)).isTrue();
        assertThat(ApiTokens.allows(Set.of("start"), "GET", "/api/inbox", false)).isFalse();
        Set<String> work = Set.of("work");
        for (String a : new String[]{"form", "submit", "edit", "return", "reject", "claim", "release", "files"}) {
            assertThat(ApiTokens.allows(work, "POST", "/api/runs/r1/" + a, false)).as(a).isTrue();
        }
        assertThat(ApiTokens.allows(work, "POST", CASE + "/comments", false)).isTrue();
        assertThat(ApiTokens.allows(work, "POST", "/api/runs/r1/assign", false)).isFalse();
        assertThat(ApiTokens.allows(work, "POST", CASE + "/reopen", false)).isFalse();
    }

    @Test
    void adminNeedsTheScopeAndAnAdminOwner() {
        assertThat(ApiTokens.allows(Set.of("admin"), "GET", "/api/admin/users", true)).isTrue();
        assertThat(ApiTokens.allows(Set.of("admin"), "GET", "/api/admin/users", false)).isFalse();
        assertThat(ApiTokens.allows(Set.of("read", "work"), "GET", "/api/admin/users", true)).isFalse();
        assertThat(ApiTokens.allows(Set.of("admin"), "POST", CASE + "/reopen", true)).isTrue();
        assertThat(ApiTokens.allows(Set.of("admin"), "POST", "/api/runs/r1/assign", true)).isTrue();
    }

    @Test
    void someCallsAreNeverForTokens() {
        Set<String> all = Set.of("read", "start", "work", "admin");
        for (String p : new String[]{"/api/auth/password", "/api/auth/logout", "/api/admin/tokens", "/api/connect/tokens", "/api/design/draft",
                "/api/assistant/key", "/api/me/views", "/api/me/away"}) {
            assertThat(ApiTokens.allows(all, "POST", p, true)).as(p).isFalse();
            assertThat(ApiTokens.allows(all, "GET", p, true)).as(p).isFalse();
        }
        assertThat(ApiTokens.allows(all, "PUT", "/api/something-new", true)).isFalse();
        assertThat(ApiTokens.allows(all, "DELETE", CASE, true)).isFalse();
    }
}
