package io.workflowgod.core.load;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.AppInfo;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.FieldPlacement;
import io.workflowgod.core.model.FieldRules;
import io.workflowgod.core.model.FormSection;
import io.workflowgod.core.model.GroupDef;
import io.workflowgod.core.model.QuestionSet;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads an app folder. Each file is first checked against its schema in /schemas,
 * then turned into the model. Problems are collected, never thrown, so an agent gets
 * the whole list in one go.
 */
public final class AppLoader {

    /** Folders and files that make up the design. Everything else (tests, sample people) is not part of a version. */
    public static final List<String> DESIGN_PARTS = List.of("app.yaml", "groups.yaml", "fields", "question-sets", "tasks", "workflows");

    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012,
            b -> b.schemaMappers(m -> m.mapPrefix("https://workflow-god.dev/schemas/", "classpath:schemas/")));

    private final Path dir;
    private final List<Problem> problems = new ArrayList<>();

    private AppLoader(Path dir) {
        this.dir = dir;
    }

    public static LoadResult load(Path dir) {
        return new AppLoader(dir).run();
    }

    public static JsonSchema schema(String name) {
        return FACTORY.getSchema(SchemaLocation.of("https://workflow-god.dev/schemas/" + name));
    }

    private LoadResult run() {
        if (!Files.isDirectory(dir)) {
            problems.add(Problem.error(dir.toString(), null, "This folder does not exist"));
            return new LoadResult(null, problems);
        }

        JsonNode appNode = read("app.yaml", "app.schema.json", true);
        JsonNode groupsNode = read("groups.yaml", "groups.schema.json", true);

        Map<String, FieldDef> fields = new LinkedHashMap<>();
        for (Path f : yamlFiles("fields")) {
            JsonNode n = read(rel(f), "fields.schema.json", true);
            if (n == null) {
                continue;
            }
            n.fields().forEachRemaining(e -> {
                if (fields.containsKey(e.getKey())) {
                    problems.add(Problem.error(rel(f), e.getKey(), "Field '" + e.getKey() + "' is defined twice (also in " + fields.get(e.getKey()).file() + ")"));
                } else {
                    fields.put(e.getKey(), field(e.getKey(), e.getValue(), rel(f)));
                }
            });
        }

        Map<String, QuestionSet> sets = new LinkedHashMap<>();
        for (Path f : yamlFiles("question-sets")) {
            JsonNode n = read(rel(f), "question-sets.schema.json", true);
            if (n == null) {
                continue;
            }
            n.fields().forEachRemaining(e -> {
                if (sets.containsKey(e.getKey())) {
                    problems.add(Problem.error(rel(f), e.getKey(), "Question set '" + e.getKey() + "' is defined twice"));
                } else {
                    sets.put(e.getKey(), new QuestionSet(e.getKey(), text(e.getValue(), "label"), placements(e.getValue().get("fields"))));
                }
            });
        }

        Map<String, TaskDef> tasks = new LinkedHashMap<>();
        for (Path f : yamlFiles("tasks")) {
            JsonNode n = read(rel(f), "task.schema.json", true);
            if (n == null) {
                continue;
            }
            TaskDef t = task(n, rel(f));
            if (tasks.containsKey(t.key())) {
                problems.add(Problem.error(rel(f), "key", "Task '" + t.key() + "' is defined twice (also in " + tasks.get(t.key()).file() + ")"));
            } else {
                tasks.put(t.key(), t);
            }
        }

        Map<String, WorkflowDef> workflows = new LinkedHashMap<>();
        for (Path f : yamlFiles("workflows")) {
            JsonNode n = read(rel(f), "workflow.schema.json", true);
            if (n == null) {
                continue;
            }
            WorkflowDef w = workflow(n, rel(f));
            if (workflows.containsKey(w.key())) {
                problems.add(Problem.error(rel(f), "key", "Workflow '" + w.key() + "' is defined twice"));
            } else {
                workflows.put(w.key(), w);
            }
        }

        if (appNode == null || groupsNode == null || problems.stream().anyMatch(Problem::isError)) {
            return new LoadResult(null, problems);
        }

        AppInfo info = new AppInfo(
                text(appNode, "key"), text(appNode, "name"), text(appNode, "description"), text(appNode, "start"),
                text(appNode, "case_title"), strings(appNode.get("who_can_start")), strings(appNode.get("admins")), workingHours(appNode.get("working_hours")));
        if (problems.stream().anyMatch(Problem::isError)) {
            return new LoadResult(null, problems);
        }
        Map<String, GroupDef> groups = new LinkedHashMap<>();
        groupsNode.fields().forEachRemaining(e -> groups.put(e.getKey(), new GroupDef(e.getKey(), text(e.getValue(), "description"))));

        return new LoadResult(new AppDefinition(info, groups, fields, sets, tasks, workflows, contentHash(dir)), problems);
    }

    private io.workflowgod.core.model.WorkingHours workingHours(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        var wh = new io.workflowgod.core.model.WorkingHours(text(n, "time_zone"), strings(n.get("days")), text(n, "from"), text(n, "to"),
                strings(n.get("holidays")));
        String problem = wh.problem();
        if (problem != null) {
            problems.add(Problem.error("app.yaml", "working_hours", problem));
        }
        return wh;
    }

    // ---------------------------------------------------------------- reading and schema checks

    private JsonNode read(String relPath, String schemaName, boolean required) {
        Path p = dir.resolve(relPath);
        if (!Files.exists(p)) {
            if (required) {
                problems.add(Problem.error(relPath, null, "This file is missing"));
            }
            return null;
        }
        JsonNode node;
        try {
            node = Yaml.YAML.readTree(p.toFile());
        } catch (IOException e) {
            problems.add(Problem.error(relPath, null, "This is not valid YAML: " + firstLine(e.getMessage())));
            return null;
        }
        if (node == null || node.isMissingNode() || node.isNull()) {
            problems.add(Problem.error(relPath, null, "This file is empty"));
            return null;
        }
        Set<ValidationMessage> messages = schema(schemaName).validate(node);
        if (!messages.isEmpty()) {
            for (ValidationMessage m : messages) {
                String where = m.getInstanceLocation() == null ? "" : m.getInstanceLocation().toString().replaceFirst("^\\$\\.?", "");
                problems.add(Problem.error(relPath, where, m.getMessage().replaceFirst("^\\$[^:]*: ", "")));
            }
            return null;
        }
        return node;
    }

    private List<Path> yamlFiles(String folder) {
        Path d = dir.resolve(folder);
        if (!Files.isDirectory(d)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(d)) {
            return s.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String rel(Path p) {
        return dir.relativize(p).toString().replace('\\', '/');
    }

    private static String firstLine(String s) {
        return s == null ? "" : s.split("\n")[0];
    }

    /** A fingerprint of the design files, so the platform knows when the design has changed. */
    public static String contentHash(Path dir) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<Path> files = new ArrayList<>();
            for (String part : DESIGN_PARTS) {
                Path p = dir.resolve(part);
                if (Files.isRegularFile(p)) {
                    files.add(p);
                } else if (Files.isDirectory(p)) {
                    try (Stream<Path> s = Files.walk(p)) {
                        s.filter(Files::isRegularFile).forEach(files::add);
                    }
                }
            }
            files.sort(null);
            for (Path f : files) {
                md.update(dir.relativize(f).toString().replace('\\', '/').getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
                md.update(Files.readAllBytes(f));
                md.update((byte) 0);
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 16);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- turning nodes into the model

    private static FieldDef field(String key, JsonNode n, String file) {
        JsonNode r = n.get("rules");
        FieldRules rules = r == null ? FieldRules.NONE : new FieldRules(
                r.has("required") ? r.get("required").asBoolean() : null,
                r.has("min") ? r.get("min").decimalValue() : null,
                r.has("max") ? r.get("max").decimalValue() : null,
                r.has("min_length") ? r.get("min_length").asInt() : null,
                r.has("max_length") ? r.get("max_length").asInt() : null,
                text(r, "pattern"),
                r.has("min_rows") ? r.get("min_rows").asInt() : null,
                r.has("max_rows") ? r.get("max_rows").asInt() : null,
                r.has("max_files") ? r.get("max_files").asInt() : null);
        return new FieldDef(key, text(n, "label"), text(n, "type"), text(n, "help"), strings(n.get("options")), rules,
                n.path("retired").asBoolean(false), file, strings(n.get("columns")),
                n.has("example") ? Yaml.JSON.convertValue(n.get("example"), Object.class) : null, strings(n.get("result_columns")));
    }

    private static List<FieldPlacement> placements(JsonNode list) {
        List<FieldPlacement> out = new ArrayList<>();
        if (list == null) {
            return out;
        }
        for (JsonNode item : list) {
            if (item.isTextual()) {
                out.add(FieldPlacement.of(item.asText()));
            } else {
                out.add(new FieldPlacement(
                        text(item, "field"),
                        item.has("required") ? item.get("required").asBoolean() : null,
                        text(item, "required_when"),
                        text(item, "visible_when"),
                        item.has("read_only") ? item.get("read_only").asBoolean() : null,
                        strings(item.get("visible_to"))));
            }
        }
        return out;
    }

    private static TaskDef task(JsonNode n, String file) {
        List<FormSection> form = new ArrayList<>();
        for (JsonNode s : n.get("form")) {
            form.add(new FormSection(text(s, "section"), text(s, "include"), placements(s.get("fields")),
                    s.path("read_only").asBoolean(false), strings(s.get("visible_to")), text(s, "visible_when"),
                    text(s, "description"), s.has("columns") ? s.get("columns").asInt() : null));
        }
        JsonNode b = n.path("buttons");
        TaskDef.ReturnButton ret = null;
        if (b.has("return")) {
            JsonNode r = b.get("return");
            ret = new TaskDef.ReturnButton(textOr(r, "label", "Send back"), strings(r.get("to")),
                    !"optional".equals(text(r, "comment")));
        }
        TaskDef.RejectButton rej = null;
        if (b.has("reject")) {
            JsonNode r = b.get("reject");
            rej = new TaskDef.RejectButton(textOr(r, "label", "Reject"), !"optional".equals(text(r, "reason")));
        }
        TaskDef.Buttons buttons = new TaskDef.Buttons(textOr(b.path("submit"), "label", "Submit"), ret, rej);
        JsonNode a = n.get("attachments");
        TaskDef.Attachments att = a == null ? TaskDef.Attachments.NONE
                : new TaskDef.Attachments(a.path("allowed").asBoolean(false), a.path("max_files").asInt(10));
        String assignTo = text(n, "assigned_to");
        String group = assignTo.startsWith("group:") ? assignTo.substring("group:".length()) : null;
        String fallback = text(n, "fallback");
        return new TaskDef(text(n, "key"), n.has("number") ? n.get("number").asInt() : null, text(n, "title"),
                text(n, "description"), group, form, buttons, att, file, assignTo,
                fallback == null ? null : fallback.substring("group:".length()), text(n, "due_in"),
                n.has("escalate") ? new TaskDef.Escalation(text(n.get("escalate"), "after"), text(n.get("escalate"), "to")) : null);
    }

    private static WorkflowDef workflow(JsonNode n, String file) {
        List<WorkflowDef.StepDef> steps = new ArrayList<>();
        for (JsonNode s : n.get("steps")) {
            JsonNode after = s.get("after");
            List<String> afterList = after == null ? List.of() : after.isTextual() ? List.of(after.asText()) : strings(after);
            String task = text(s, "task");
            String subflow = text(s, "subflow");
            steps.add(new WorkflowDef.StepDef(task != null ? task : subflow, task, afterList, text(s, "when"),
                    subflow, text(s, "for_each"), text(s, "on_child_reject")));
        }
        return new WorkflowDef(text(n, "key"), text(n, "title"), steps, file);
    }

    private static String text(JsonNode n, String name) {
        JsonNode v = n == null ? null : n.get(name);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String textOr(JsonNode n, String name, String fallback) {
        String v = text(n, name);
        return v == null ? fallback : v;
    }

    private static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n != null) {
            Iterator<JsonNode> it = n.elements();
            while (it.hasNext()) {
                out.add(it.next().asText());
            }
        }
        return out;
    }
}
