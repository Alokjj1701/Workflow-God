package io.workflowgod.server.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Claude Desktop and Claude Code reach the design over MCP with a personal token: the token is
 * shown once and stored hashed, only admins can use one, edits land in the draft marked "mcp",
 * and there is no way to publish. Needs WG_TEST_DB_URL, like ServerFlowTest.
 */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("databaseAvailable")
class McpFlowTest {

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

    @Autowired TestRestTemplate http;
    @Autowired DesignService design;
    @Autowired CaseService cases;
    @Autowired JdbcTemplate jdbc;

    String token;

    @BeforeEach
    void setUp() {
        design.selectApp(cases.user("meera"), "proposal_review_app");
        design.discardDraft(cases.user("meera"));
        jdbc.update("delete from mcp_tokens where user_id in ('meera', 'asha')");
        token = makeToken("meera", "Claude Code").path("token").asText();
    }

    @AfterEach
    void tearDown() {
        design.discardDraft(cases.user("meera"));
        jdbc.update("delete from mcp_tokens where user_id in ('meera', 'asha')");
    }

    private JsonNode makeToken(String user, String name) {
        HttpHeaders h = new HttpHeaders();
        TestLogin.sign(http, h, user);
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> r = http.exchange("/api/connect/tokens", HttpMethod.POST, new HttpEntity<>(Map.of("name", name), h), JsonNode.class);
        return r.getBody();
    }

    private ResponseEntity<JsonNode> mcp(String bearer, Object body, String origin) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM));
        if (bearer != null) {
            h.setBearerAuth(bearer);
        }
        if (origin != null) {
            h.setOrigin(origin);
        }
        return http.exchange("/mcp", HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
    }

    private JsonNode call(String method, Map<String, Object> params) {
        Map<String, Object> msg = new LinkedHashMap<>(Map.of("jsonrpc", "2.0", "id", 7, "method", method));
        if (params != null) {
            msg.put("params", params);
        }
        ResponseEntity<JsonNode> r = mcp(token, msg, null);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody().path("id").asInt()).isEqualTo(7);
        return r.getBody();
    }

    private JsonNode tool(String name, Map<String, Object> args) {
        return call("tools/call", Map.of("name", name, "arguments", args)).path("result");
    }

    @Test
    void handshakeAndToolList() {
        JsonNode init = call("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "test", "version", "1"))).path("result");
        assertThat(init.path("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(init.path("serverInfo").path("name").asText()).isEqualTo("workflow-god");
        assertThat(init.path("capabilities").has("tools")).isTrue();
        assertThat(init.path("instructions").asText()).contains("cannot publish", "/#/design");

        JsonNode unknownVersion = call("initialize", Map.of("protocolVersion", "1999-01-01")).path("result");
        assertThat(unknownVersion.path("protocolVersion").asText()).isEqualTo(McpServer.PROTOCOL_VERSIONS.get(0));

        // A notification gets no body.
        ResponseEntity<JsonNode> note = mcp(token, Map.of("jsonrpc", "2.0", "method", "notifications/initialized"), null);
        assertThat(note.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        List<String> names = new ArrayList<>();
        call("tools/list", null).path("result").path("tools").forEach(t -> {
            names.add(t.path("name").asText());
            assertThat(t.path("inputSchema").path("type").asText()).isEqualTo("object");
        });
        assertThat(names).contains("describe_app", "edit_file", "check_draft", "who_can_see", "format_guide").doesNotContain("publish");
        assertThat(call("ping", null).path("result").isObject()).isTrue();
        assertThat(call("resources/list", null).path("error").path("code").asInt()).isEqualTo(-32601);
    }

    @Test
    void editsLandInTheDraftMarkedMcpAndCannotPublish() {
        int liveBefore = design.liveVersion(cases.user("meera"));
        JsonNode edit = tool("edit_file", Map.of("path", "tasks/legal-review.yaml", "old_text", "title: Legal review", "new_text", "title: Legal sign-off"));
        assertThat(edit.path("isError").asBoolean()).isFalse();
        DesignService.DraftView d = design.draft(cases.user("meera"));
        assertThat(d.updatedVia()).isEqualTo("mcp");

        JsonNode check = tool("check_draft", Map.of());
        assertThat(check.path("content").get(0).path("text").asText()).contains("Legal sign-off");

        JsonNode publish = tool("publish", Map.of());
        assertThat(publish.path("isError").asBoolean()).isTrue();
        assertThat(design.liveVersion(cases.user("meera"))).isEqualTo(liveBefore);

        assertThat(tool("format_guide", Map.of()).path("content").get(0).path("text").asText()).contains("## The format", "workflows/*.yaml");
    }

    @Test
    void refusesMissingBadOrRevokedTokensAndOtherSites() {
        assertThat(mcp(null, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<JsonNode> bad = mcp("wgp_not-a-real-token", Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), null);
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(bad.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).startsWith("Bearer");

        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), "https://evil.example").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), "http://localhost:5173").getStatusCode()).isEqualTo(HttpStatus.OK);

        HttpHeaders h = new HttpHeaders();
        TestLogin.sign(http, h, "meera");
        JsonNode info = http.exchange("/api/connect", HttpMethod.GET, new HttpEntity<>(h), JsonNode.class).getBody();
        long id = info.path("tokens").get(0).path("id").asLong();
        assertThat(info.toString()).doesNotContain(token);
        http.exchange("/api/connect/tokens/" + id, HttpMethod.DELETE, new HttpEntity<>(h), Void.class);
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void tokensAreHashedAndOnlyForAdmins() {
        assertThat(token).startsWith(McpTokens.PREFIX);
        byte[] stored = jdbc.queryForObject("select token_hash from mcp_tokens where user_id = 'meera'", byte[].class);
        assertThat(stored).isEqualTo(McpTokens.hash(token));
        assertThat(jdbc.queryForObject("select count(*) from mcp_tokens where user_id = 'meera' and last4 = ?", Integer.class,
                token.substring(token.length() - 4))).isEqualTo(1);

        JsonNode refused = makeToken("asha", "nope");
        assertThat(refused.path("message").asText()).contains("Only admins");

        // A token that outlives its owner's admin rights stops working.
        jdbc.update("insert into mcp_tokens (user_id, name, token_hash, last4) values ('asha', 'old', ?, 'xxxx')", McpTokens.hash("wgp_asha-old-token"));
        assertThat(mcp("wgp_asha-old-token", Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void badBodiesGetJsonRpcErrors() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.setBearerAuth(token);
        ResponseEntity<JsonNode> r = http.exchange("/mcp", HttpMethod.POST, new HttpEntity<>("{not json", h), JsonNode.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(r.getBody().path("error").path("code").asInt()).isEqualTo(-32700);

        JsonNode noName = call("tools/call", Map.of("arguments", Map.of()));
        assertThat(noName.path("error").path("code").asInt()).isEqualTo(-32602);

        ResponseEntity<JsonNode> batch = mcp(token, List.of(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"),
                Map.of("jsonrpc", "2.0", "method", "notifications/initialized"),
                Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/list")), null);
        assertThat(batch.getBody().isArray()).isTrue();
        assertThat(batch.getBody()).hasSize(2);

        ResponseEntity<String> get = http.exchange("/mcp", HttpMethod.GET, HttpEntity.EMPTY, String.class);
        assertThat(get.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
    }
}
