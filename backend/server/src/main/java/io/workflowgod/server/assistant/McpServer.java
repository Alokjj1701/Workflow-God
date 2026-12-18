package io.workflowgod.server.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * A small MCP server (JSON-RPC 2.0) over the same tools the in-app chat uses, so Claude Desktop or
 * Claude Code can work on an admin's draft with their own Claude plan and no API key. It is
 * stateless: each request carries the admin's token and gets a plain JSON reply. There is no
 * publish tool; changes land in the draft and a person publishes them in the designer.
 */
@Component
public class McpServer {

    /** Newest first. A client asking for one of these gets it back; anything else gets the newest. */
    static final List<String> PROTOCOL_VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
    static final String FORMAT_GUIDE = "format_guide";

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, String> TITLES = Map.of(
            "describe_app", "Describe the app",
            "list_files", "List design files",
            "read_file", "Read a design file",
            "edit_file", "Edit a design file",
            "write_file", "Write a design file",
            "delete_file", "Delete a design file",
            "check_draft", "Check the draft",
            "who_can_see", "Who can see a question",
            FORMAT_GUIDE, "App format guide");

    private final DesignTools tools;
    private final String instructions;
    private final String formatGuide;

    public McpServer(DesignTools tools, @Value("${workflow-god.client-url:http://localhost:5173}") String clientUrl) {
        this.tools = tools;
        this.instructions = resource("assistant/mcp-instructions.md").replace("{designer_url}", clientUrl.replaceAll("/+$", "") + "/#/design").strip();
        String prompt = resource("assistant/system-prompt.md");
        int at = prompt.indexOf("## The format");
        this.formatGuide = (at < 0 ? prompt : prompt.substring(at)).strip();
    }

    private static String resource(String path) {
        try {
            return new String(new ClassPathResource(path).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Handles one HTTP body: a single message or a batch. Returns the reply to send, or null when
     * there is nothing to answer (only notifications or responses), which the caller sends as 202.
     */
    public JsonNode handle(User user, JsonNode body) {
        if (body.isArray()) {
            if (body.isEmpty()) {
                return error(null, -32600, "Empty batch");
            }
            ArrayNode out = F.arrayNode();
            body.forEach(m -> {
                JsonNode r = one(user, m);
                if (r != null) {
                    out.add(r);
                }
            });
            return out.isEmpty() ? null : out;
        }
        return one(user, body);
    }

    private JsonNode one(User user, JsonNode msg) {
        if (!msg.isObject() || !"2.0".equals(msg.path("jsonrpc").asText())) {
            return error(msg.isObject() ? msg.get("id") : null, -32600, "Not a JSON-RPC 2.0 message");
        }
        JsonNode id = msg.get("id");
        String method = msg.path("method").asText(null);
        if (method == null) {
            return null; // a response to something we never asked; nothing to do
        }
        if (id == null || id.isNull()) {
            return null; // a notification, such as notifications/initialized
        }
        JsonNode params = msg.path("params");
        try {
            return switch (method) {
                case "initialize" -> result(id, initialize(params));
                case "ping" -> result(id, F.objectNode());
                case "tools/list" -> result(id, listTools());
                case "tools/call" -> result(id, call(user, params));
                default -> error(id, -32601, "Method not found: " + method);
            };
        } catch (IllegalArgumentException e) {
            return error(id, -32602, e.getMessage());
        }
    }

    private JsonNode initialize(JsonNode params) {
        String asked = params.path("protocolVersion").asText("");
        ObjectNode r = F.objectNode();
        r.put("protocolVersion", PROTOCOL_VERSIONS.contains(asked) ? asked : PROTOCOL_VERSIONS.get(0));
        r.putObject("capabilities").putObject("tools").put("listChanged", false);
        ObjectNode info = r.putObject("serverInfo");
        info.put("name", "workflow-god");
        info.put("title", "Workflow God");
        info.put("version", "0.1.0");
        r.put("instructions", instructions);
        return r;
    }

    JsonNode listTools() {
        ArrayNode list = F.arrayNode();
        for (DesignTools.Spec s : DesignTools.SPECS) {
            list.add(tool(s.name(), s.description(), JSON.valueToTree(s.schema()), !s.changesDraft(), "delete_file".equals(s.name())));
        }
        list.add(tool(FORMAT_GUIDE, "The reference for the app's YAML files: what goes in app.yaml, groups, people, questions, tasks, "
                + "forms, workflows, conditions and saved walk-throughs. Read it once before your first edit.",
                JSON.valueToTree(Map.of("type", "object", "properties", Map.of(), "additionalProperties", false)), true, false));
        ObjectNode r = F.objectNode();
        r.set("tools", list);
        return r;
    }

    private static ObjectNode tool(String name, String description, JsonNode schema, boolean readOnly, boolean destructive) {
        ObjectNode t = F.objectNode();
        t.put("name", name);
        t.put("title", TITLES.getOrDefault(name, name));
        t.put("description", description);
        t.set("inputSchema", schema);
        ObjectNode a = t.putObject("annotations");
        a.put("title", TITLES.getOrDefault(name, name));
        a.put("readOnlyHint", readOnly);
        if (!readOnly) {
            a.put("destructiveHint", destructive);
            a.put("idempotentHint", false);
        }
        a.put("openWorldHint", false);
        return t;
    }

    private JsonNode call(User user, JsonNode params) {
        String name = params.path("name").asText("");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("tools/call needs a tool name");
        }
        JsonNode args = params.path("arguments");
        if (args.isMissingNode() || args.isNull()) {
            args = F.objectNode();
        }
        if (!args.isObject()) {
            throw new IllegalArgumentException("Tool arguments must be an object");
        }
        String text;
        boolean isError;
        if (FORMAT_GUIDE.equals(name)) {
            text = formatGuide;
            isError = false;
        } else {
            DesignTools.Result r;
            try {
                r = tools.run(user, name, args, "mcp");
            } catch (EngineException e) {
                r = new DesignTools.Result(e.getMessage(), true, e.getMessage(), false);
            }
            text = r.text();
            isError = r.error();
        }
        ObjectNode out = F.objectNode();
        ObjectNode c = out.putArray("content").addObject();
        c.put("type", "text");
        c.put("text", text);
        out.put("isError", isError);
        return out;
    }

    private static ObjectNode result(JsonNode id, JsonNode result) {
        ObjectNode r = F.objectNode();
        r.put("jsonrpc", "2.0");
        r.set("id", id);
        r.set("result", result);
        return r;
    }

    public static ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode r = F.objectNode();
        r.put("jsonrpc", "2.0");
        r.set("id", id == null ? F.nullNode() : id);
        ObjectNode e = r.putObject("error");
        e.put("code", code);
        e.put("message", message);
        return r;
    }
}
