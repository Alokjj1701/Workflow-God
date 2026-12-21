package io.workflowgod.server.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.assistant.McpServer;
import io.workflowgod.server.assistant.McpTokens;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.design.DesignService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Optional;

/**
 * The MCP endpoint Claude Desktop (through the bridge script) and Claude Code connect to. Who is
 * calling comes from a personal token ("Authorization: Bearer wgp_..."), made on the Connect
 * Claude screen; the token's owner must still be an admin. Replies are plain JSON; the server
 * never pushes messages, so GET (an event stream) isn't offered.
 */
@RestController
public class McpController {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final McpServer server;
    private final McpTokens tokens;
    private final CaseService cases;
    private final DesignService design;

    public McpController(McpServer server, McpTokens tokens, CaseService cases, DesignService design) {
        this.server = server;
        this.tokens = tokens;
        this.cases = cases;
        this.design = design;
    }

    @PostMapping("/mcp")
    public ResponseEntity<?> post(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                                  @RequestBody(required = false) String body) {
        if (origin != null && !localOrigin(origin)) {
            return reply(HttpStatus.FORBIDDEN, McpServer.error(null, -32000, "Requests from web pages on other sites are not accepted"));
        }
        String token = auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7) ? auth.substring(7).strip() : null;
        Optional<String> userId = tokens.userFor(token);
        if (userId.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"Workflow God\"")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(McpServer.error(null, -32001, token == null
                            ? "Workflow God needs a personal token. Make one on the Connect Claude screen in the designer."
                            : "Workflow God didn't accept this token; it may have been revoked. Make a new one on the Connect Claude screen."));
        }
        User user;
        try {
            user = cases.user(userId.get());
            design.requireAdmin(user);
        } catch (EngineException e) {
            return reply(HttpStatus.FORBIDDEN, McpServer.error(null, -32002,
                    "The person this token belongs to is no longer an admin, so it can't change the design."));
        }
        JsonNode msg;
        try {
            // The database can't hold U+0000, so it is dropped here as it is from every other request body (see PlainText).
            msg = JSON.readTree(body == null ? "" : body.replaceAll("(?<!\\\\)\\\\u0000", ""));
        } catch (JsonProcessingException e) {
            msg = null;
        }
        if (msg == null || msg.isMissingNode()) {
            return reply(HttpStatus.BAD_REQUEST, McpServer.error(null, -32700, "The request body isn't valid JSON"));
        }
        JsonNode out = server.handle(user, msg);
        return out == null ? ResponseEntity.accepted().build() : reply(HttpStatus.OK, out);
    }

    @GetMapping("/mcp")
    public ResponseEntity<Void> get() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    @DeleteMapping("/mcp")
    public ResponseEntity<Void> delete() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    private static ResponseEntity<JsonNode> reply(HttpStatus status, JsonNode body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /** Guards against DNS rebinding: a browser page may only call in from this machine. */
    static boolean localOrigin(String origin) {
        try {
            String host = URI.create(origin).getHost();
            return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
