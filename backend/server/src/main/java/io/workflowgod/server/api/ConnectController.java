package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.assistant.McpTokens;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.design.DesignService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The Connect Claude screen: where to point Claude Desktop or Claude Code, and the admin's personal tokens. Admins only. */
@RestController
@RequestMapping("/api/connect")
public class ConnectController {


    public record Info(String mcpUrl, String bridgePath, boolean bridgeFound, List<McpTokens.TokenInfo> tokens) {
    }

    public record NewToken(String name) {
    }

    private final CaseService cases;
    private final DesignService design;
    private final McpTokens tokens;
    private final String mcpUrl;
    private final Path bridge;

    private final io.workflowgod.server.auth.AdminHistory history;

    public ConnectController(CaseService cases, DesignService design, McpTokens tokens,
                             @Value("${workflow-god.public-url:http://localhost:${server.port:8080}}") String publicUrl,
                             @Value("${workflow-god.bridge-path:../../tools/claude-desktop-bridge.mjs}") String bridgePath,
                             io.workflowgod.server.auth.AdminHistory history) {
        this.history = history;
        this.cases = cases;
        this.design = design;
        this.tokens = tokens;
        this.mcpUrl = publicUrl.replaceAll("/+$", "") + "/mcp";
        this.bridge = Path.of(bridgePath).toAbsolutePath().normalize();
    }

    private User admin(User u) {
        design.requireAdmin(u);
        return u;
    }

    @GetMapping
    public Info info(User me) {
        User u = admin(me);
        return new Info(mcpUrl, bridge.toString(), Files.isRegularFile(bridge), tokens.list(u.id()));
    }

    /** Makes a token. This is the only time the token itself is returned. */
    @PostMapping("/tokens")
    public McpTokens.Created create(User me, @RequestBody NewToken body) {
        User u = admin(me);
        String name = body.name() == null ? "" : body.name().strip();
        if (name.isEmpty()) {
            name = "Claude";
        }
        if (name.length() > 60) {
            throw new EngineException(EngineException.Kind.INVALID, "Keep the name under 60 characters");
        }
        McpTokens.Created created = tokens.create(u.id(), name);
        history.log(u.id(), "token.created", u.id(), name);
        return created;
    }

    @DeleteMapping("/tokens/{id}")
    public ResponseEntity<Void> revoke(User me, @PathVariable long id) {
        if (!tokens.revoke(admin(me).id(), id)) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "That token doesn't exist or was already revoked");
        }
        history.log(me.id(), "token.revoked", me.id(), "token " + id);
        return ResponseEntity.noContent().build();
    }
}
