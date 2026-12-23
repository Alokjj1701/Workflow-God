package io.workflowgod.server.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.FieldPlacement;
import io.workflowgod.core.model.FormSection;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.design.DesignService.CheckView;
import io.workflowgod.server.design.DesignService.DesignFile;
import io.workflowgod.server.design.DesignService.DraftView;
import io.workflowgod.server.design.DesignService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The tools Claude uses to change the design, shared by the in-app chat and the MCP endpoint.
 * Every change goes into the admin's draft (the same one the visual designer shows); nothing here
 * can publish. Publishing stays a click by a person in the designer.
 */
@Component
public class DesignTools {

    /** A tool as both the chat and MCP describe it: name, what it does, and a JSON schema for its input. */
    public record Spec(String name, String description, Map<String, Object> schema, boolean changesDraft) {
    }

    /** What a tool call produced: text for Claude, whether it failed, and a short line for the person watching. */
    public record Result(String text, boolean error, String summary, boolean changedDraft) {
        static Result ok(String text, String summary) {
            return new Result(text, false, summary, false);
        }

        static Result changed(String text, String summary) {
            return new Result(text, false, summary, true);
        }

        static Result fail(String text, String summary) {
            return new Result(text, true, summary, false);
        }
    }

    private static Map<String, Object> obj(Map<String, Object> props, String... required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "object");
        m.put("properties", props);
        m.put("required", List.of(required));
        m.put("additionalProperties", false);
        return m;
    }

    private static Map<String, Object> str(String description) {
        return Map.of("type", "string", "description", description);
    }

    public static final List<Spec> SPECS = List.of(
            new Spec("describe_app",
                    "Summarise the app as it stands in the admin's draft: workflow steps (order, who does each, conditions), each task's form "
                            + "(sections, questions, who sees them, read-only), every question's key/label/type/rules, groups, people and their groups, "
                            + "admins, and which files differ from the live design. Call this first in a conversation and whenever you need the big picture.",
                    obj(Map.of()), false),
            new Spec("list_files", "List the design's files with their size, marking ones that differ from the live design.", obj(Map.of()), false),
            new Spec("read_file", "Read one design file from the draft, exactly as written (YAML).",
                    obj(Map.of("path", str("File path such as tasks/legal-review.yaml or sample-users.yaml")), "path"), false),
            new Spec("edit_file",
                    "Replace text in one draft file. old_text must appear exactly once in the file (include surrounding lines to make it unique). "
                            + "Prefer this to write_file for changes inside an existing file: it keeps the file's comments and layout.",
                    obj(Map.of(
                            "path", str("File to change"),
                            "old_text", str("Exact text to replace; must occur once"),
                            "new_text", str("Replacement text; empty to delete old_text")), "path", "old_text", "new_text"), true),
            new Spec("write_file",
                    "Create a new draft file, or replace a whole file. Allowed places: app.yaml, groups.yaml, sample-users.yaml, and lower-case "
                            + "*.yaml files in fields/, question-sets/, tasks/, workflows/, tests/.",
                    obj(Map.of("path", str("File path"), "content", str("Complete file content (YAML)")), "path", "content"), true),
            new Spec("delete_file", "Delete a file from the draft. app.yaml, groups.yaml and sample-users.yaml can't be deleted.",
                    obj(Map.of("path", str("File to delete")), "path"), true),
            new Spec("check_draft",
                    "Check the whole draft the way publishing will: problems that block publishing, warnings, saved walk-through results, and a "
                            + "plain-language list of what would change. Run it after every set of edits and fix anything it reports.",
                    obj(Map.of()), false),
            new Spec("who_can_see",
                    "Explain who can see and who fills in one question across every task's form, and which people that means. "
                            + "Use it to answer visibility questions and to verify visibility changes.",
                    obj(Map.of("field", str("The question's key, e.g. budget_amount")), "field"), false));

    private final DesignService design;
    private final AppRegistry registry;

    public DesignTools(DesignService design, AppRegistry registry) {
        this.design = design;
        this.registry = registry;
    }

    /** Runs a tool for {@code user}. {@code via} (chat or mcp) is recorded on the draft when it changes. */
    public Result run(User user, String name, JsonNode input, String via) {
        design.requireAdmin(user);
        try {
            return switch (name) {
                case "describe_app" -> describe(user);
                case "list_files" -> listFiles(user);
                case "read_file" -> read(user, text(input, "path"));
                case "edit_file" -> edit(user, text(input, "path"), text(input, "old_text"), textOrEmpty(input, "new_text"), via);
                case "write_file" -> write(user, text(input, "path"), textOrEmpty(input, "content"), via);
                case "delete_file" -> delete(user, text(input, "path"), via);
                case "check_draft" -> check(user);
                case "who_can_see" -> whoCanSee(user, text(input, "field"));
                default -> Result.fail("There is no tool called " + name, "Unknown tool " + name);
            };
        } catch (BadInput e) {
            return Result.fail("Invalid input: " + e.getMessage(), "Invalid input for " + name);
        } catch (EngineException e) {
            return Result.fail(e.getMessage(), e.getMessage());
        }
    }

    // ------------------------------------------------------------- the draft

    private record Working(List<DesignFile> files, int baseVersion, int revision) {
        Map<String, String> byPath() {
            Map<String, String> m = new LinkedHashMap<>();
            files.forEach(f -> m.put(f.path(), f.content()));
            return m;
        }
    }

    private Working working(User user) {
        DraftView d = design.draft(user);
        return d == null ? new Working(design.liveFiles(user), design.liveVersion(user), 0) : new Working(d.files(), d.baseVersion(), d.revision());
    }

    private void save(User user, Working w, Map<String, String> files, String via) {
        List<DesignFile> list = files.entrySet().stream().map(e -> new DesignFile(e.getKey(), e.getValue())).toList();
        design.saveDraft(user, w.baseVersion(), w.revision(), list, via);
    }

    // ----------------------------------------------------------------- tools

    private Result listFiles(User user) {
        Map<String, String> live = byPath(design.liveFiles(user));
        Working w = working(user);
        StringBuilder sb = new StringBuilder();
        for (DesignFile f : w.files()) {
            String mark = !live.containsKey(f.path()) ? "  (new)" : Objects.equals(live.get(f.path()), f.content()) ? "" : "  (changed)";
            sb.append(f.path()).append("  ").append(f.content() == null ? 0 : f.content().length()).append(" chars").append(mark).append('\n');
        }
        live.keySet().stream().filter(p -> !w.byPath().containsKey(p)).forEach(p -> sb.append(p).append("  (deleted in draft)\n"));
        return Result.ok(sb.toString(), "Listed the files");
    }

    private Result read(User user, String path) {
        String content = working(user).byPath().get(path);
        if (content == null) {
            return Result.fail("There is no file " + path + " in the draft. Use list_files to see them.", "No file " + path);
        }
        return Result.ok(content, "Read " + path);
    }

    private Result edit(User user, String path, String oldText, String newText, String via) {
        if (oldText.isEmpty()) {
            throw new BadInput("old_text can't be empty; use write_file to create a file");
        }
        Working w = working(user);
        Map<String, String> files = w.byPath();
        String content = files.get(path);
        if (content == null) {
            return Result.fail("There is no file " + path + " in the draft.", "No file " + path);
        }
        int at = content.indexOf(oldText);
        if (at < 0) {
            return Result.fail("old_text was not found in " + path + ". Read the file again and copy the text exactly.", "Text not found in " + path);
        }
        if (content.indexOf(oldText, at + 1) >= 0) {
            return Result.fail("old_text appears more than once in " + path + ". Include more surrounding text.", "Text not unique in " + path);
        }
        files.put(path, content.substring(0, at) + newText + content.substring(at + oldText.length()));
        save(user, w, files, via);
        return Result.changed("Saved the change to " + path + " in the draft.", "Edited " + path);
    }

    private Result write(User user, String path, String content, String via) {
        DesignService.checkPath(path);
        Working w = working(user);
        Map<String, String> files = w.byPath();
        boolean existed = files.containsKey(path);
        files.put(path, content);
        save(user, w, files, via);
        return Result.changed((existed ? "Replaced " : "Created ") + path + " in the draft.", (existed ? "Rewrote " : "Created ") + path);
    }

    private Result delete(User user, String path, String via) {
        if (Set.of("app.yaml", "groups.yaml", "sample-users.yaml").contains(path)) {
            return Result.fail(path + " can't be deleted.", "Can't delete " + path);
        }
        Working w = working(user);
        Map<String, String> files = w.byPath();
        if (files.remove(path) == null) {
            return Result.fail("There is no file " + path + " in the draft.", "No file " + path);
        }
        save(user, w, files, via);
        return Result.changed("Deleted " + path + " from the draft.", "Deleted " + path);
    }

    private Result check(User user) {
        CheckView c = design.check(working(user).files(), user);
        StringBuilder sb = new StringBuilder();
        long errors = c.problems().stream().filter(p -> p.severity().equals("ERROR")).count();
        sb.append(c.valid() ? "Valid: it could be published." : "NOT valid: " + errors + " problem(s) must be fixed before publishing.").append('\n');
        for (DesignService.ProblemView p : c.problems()) {
            sb.append("- ").append(p.severity()).append(p.file() == null ? "" : " in " + p.file() + (p.where() == null ? "" : " at " + p.where()))
                    .append(": ").append(p.message()).append('\n');
        }
        if (!c.tests().isEmpty()) {
            sb.append("Saved walk-throughs: ").append(c.tests().stream().filter(DesignService.TestView::passed).count()).append('/').append(c.tests().size()).append(" pass\n");
            c.tests().stream().filter(t -> !t.passed()).forEach(t -> sb.append("- FAILS ").append(t.file()).append(": ").append(t.message()).append('\n'));
        }
        if (c.changes().isEmpty() && c.valid()) {
            sb.append("No differences from the live design.\n");
        } else if (!c.changes().isEmpty()) {
            sb.append("What would change:\n");
            c.changes().forEach(ch -> sb.append("- [").append(ch.kind()).append("] ").append(ch.sentence()).append('\n'));
            if (c.advice() != null) {
                sb.append("Overall: ").append(c.advice()).append('\n');
            }
        }
        String summary = !c.valid() ? "Checked: " + errors + " problem" + (errors == 1 ? "" : "s")
                : "Checked: valid" + (c.tests().isEmpty() ? "" : ", " + c.tests().stream().filter(DesignService.TestView::passed).count() + "/" + c.tests().size() + " walk-throughs pass");
        return new Result(sb.toString(), false, summary, false);
    }

    private Result describe(User user) {
        Working w = working(user);
        LoadResult r = design.load(user, w.files());
        StringBuilder sb = new StringBuilder();
        Map<String, String> live = byPath(design.liveFiles(user));
        List<String> changed = w.files().stream().filter(f -> !Objects.equals(live.get(f.path()), f.content())).map(DesignFile::path).toList();
        sb.append("Live version: ").append(design.liveVersion(user)).append(". ")
                .append(changed.isEmpty() ? "The draft matches the live design." : "Draft differs from live in: " + String.join(", ", changed)).append("\n\n");
        if (!r.ok()) {
            sb.append("The draft can't be read as a whole yet. Problems:\n");
            r.problems().stream().filter(p -> p.isError()).forEach(p -> sb.append("- ").append(p).append('\n'));
            sb.append("Files: ").append(w.files().stream().map(DesignFile::path).collect(Collectors.joining(", ")));
            return Result.ok(sb.toString(), "Read the app (it has problems)");
        }
        AppDefinition a = r.app();
        sb.append("App: ").append(a.app().name()).append(" (key ").append(a.app().key()).append(")\n");
        sb.append("Who can start cases: ").append(listOrEveryone(a.app().whoCanStart())).append(". Admin groups: ").append(String.join(", ", a.app().admins())).append("\n\n");
        sb.append("Groups:\n");
        a.groups().values().forEach(g -> sb.append("- ").append(g.key()).append(g.description() == null ? "" : ": " + g.description()).append('\n'));
        sb.append("\nPeople (sample-users.yaml):\n");
        registryPeople(user, w).forEach((id, groups) -> sb.append("- ").append(id).append(": ").append(groups).append('\n'));
        for (WorkflowDef wf : a.workflows().values()) {
            sb.append("\nWorkflow ").append(wf.key()).append(wf.title() == null ? "" : " \"" + wf.title() + "\"").append(" (").append(wf.file()).append(")")
                    .append(wf.key().equals(a.app().start()) ? ", the one cases follow" : ", a sub-workflow").append(":\n");
            for (WorkflowDef.StepDef s : wf.steps()) {
                TaskDef t = s.isSubflow() ? null : a.task(s.task());
                sb.append("- step ").append(s.key()).append(s.isSubflow() ? " -> sub-workflow " + s.subflow()
                                + (s.forEach() == null ? "" : ", one child case per row of " + s.forEach())
                                + (s.rejectsCase() ? ", a rejected child rejects the case" : "") : " -> task " + s.task())
                        .append(t == null ? "" : " \"" + t.title() + "\" by " + t.assigneeLabel() + (t.dueIn() == null ? "" : ", due in " + t.dueIn()))
                        .append(s.after().isEmpty() ? ", first" : ", after " + String.join(" and ", s.after()))
                        .append(s.when() == null ? "" : ", only when " + s.when()).append('\n');
            }
        }
        sb.append("\nTasks:\n");
        for (TaskDef t : a.tasksInOrder().values()) {
            sb.append("- ").append(t.key()).append(" #").append(t.number()).append(" \"").append(t.title()).append("\" (").append(t.file()).append("), done by ").append(t.assigneeLabel()).append('\n');
            for (FormSection sec : t.form()) {
                sb.append("    section \"").append(sec.title()).append("\"").append(sec.include() == null ? "" : " includes question set " + sec.include())
                        .append(sec.readOnly() ? ", read only" : "").append(sec.visibleTo().isEmpty() ? "" : ", visible to " + sec.visibleTo())
                        .append(sec.visibleWhen() == null ? "" : ", shown when " + sec.visibleWhen()).append(": ");
                sb.append(a.sectionPlacements(sec).stream().map(DesignTools::placement).collect(Collectors.joining(", "))).append('\n');
            }
            if (t.buttons() != null) {
                if (t.buttons().returnButton() != null) {
                    sb.append("    can send back to ").append(t.buttons().returnButton().to()).append('\n');
                }
                if (t.buttons().rejectButton() != null) {
                    sb.append("    can reject\n");
                }
            }
        }
        sb.append("\nQuestions:\n");
        for (FieldDef f : a.fields().values()) {
            sb.append("- ").append(f.key()).append(" \"").append(f.label()).append("\" ").append(f.type())
                    .append(f.options() == null || f.options().isEmpty() ? "" : " options " + f.options())
                    .append(f.rules() != null && Boolean.TRUE.equals(f.rules().required()) ? ", required" : "")
                    .append(f.retired() ? ", retired" : "").append(" (").append(f.file()).append(")\n");
        }
        return Result.ok(sb.toString(), "Read the app");
    }

    private Result whoCanSee(User user, String field) {
        Working w = working(user);
        LoadResult r = design.load(user, w.files());
        if (!r.ok()) {
            return Result.fail("The draft has problems, so visibility can't be worked out. Run check_draft.", "Draft has problems");
        }
        AppDefinition a = r.app();
        FieldDef f = a.field(field);
        if (f == null) {
            return Result.fail("There is no question with key " + field + ".", "No question " + field);
        }
        Map<String, Set<String>> people = registryPeople(user, w);
        StringBuilder sb = new StringBuilder("\"" + f.label() + "\" (" + field + "):\n");
        boolean anywhere = false;
        for (TaskDef t : a.tasksInOrder().values()) {
            for (AppDefinition.PlacedField pf : a.placedFields(t)) {
                if (!pf.placement().field().equals(field)) {
                    continue;
                }
                anywhere = true;
                List<String> who = new ArrayList<>(pf.section().visibleTo());
                if (!pf.placement().visibleTo().isEmpty()) {
                    who = who.isEmpty() ? new ArrayList<>(pf.placement().visibleTo()) : who.stream().filter(pf.placement().visibleTo()::contains).toList();
                }
                sb.append("- on \"").append(t.title()).append("\" (done by ").append(t.assigneeLabel()).append("), section \"").append(pf.section().title()).append("\": ")
                        .append(pf.readOnly() ? "shown read only" : "filled in by " + t.assigneeLabel())
                        .append(", visible to ").append(who.isEmpty() ? "everyone on the case" : String.join(", ", who));
                if (pf.section().visibleWhen() != null || pf.placement().visibleWhen() != null) {
                    sb.append(", only when ").append(Objects.requireNonNullElse(pf.placement().visibleWhen(), pf.section().visibleWhen()));
                }
                sb.append('\n');
            }
        }
        if (!anywhere) {
            sb.append("It isn't on any task's form, so nobody sees it.\n");
        } else {
            sb.append("People who can see it somewhere: ");
            List<String> names = people.entrySet().stream().filter(e -> a.fieldsVisibleTo(e.getValue()).contains(field)).map(Map.Entry::getKey).toList();
            sb.append(names.isEmpty() ? "nobody" : String.join(", ", names)).append('\n');
        }
        return Result.ok(sb.toString(), "Checked who sees " + field);
    }

    // --------------------------------------------------------------- helpers

    private Map<String, Set<String>> registryPeople(User user, Working w) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        String text = w.byPath().get("sample-users.yaml");
        try {
            JsonNode root = text == null ? null : Yaml.YAML.readTree(text);
            if (root != null && root.isObject()) {
                root.fields().forEachRemaining(e -> {
                    Set<String> gs = new LinkedHashSet<>();
                    e.getValue().path("groups").forEach(g -> gs.add(g.asText()));
                    out.put(e.getKey() + " (" + e.getValue().path("name").asText(e.getKey()) + ")", gs);
                });
                return out;
            }
        } catch (Exception ignored) {
            // fall back to the live people
        }
        design.app(user).sampleUsers().values().forEach(u -> out.put(u.id() + " (" + u.name() + ")", u.groups()));
        return out;
    }

    private static String placement(FieldPlacement p) {
        StringBuilder sb = new StringBuilder(p.field());
        List<String> notes = new ArrayList<>();
        if (Boolean.TRUE.equals(p.required())) notes.add("required");
        if (Boolean.FALSE.equals(p.required())) notes.add("optional");
        if (p.requiredWhen() != null) notes.add("required when " + p.requiredWhen());
        if (p.visibleWhen() != null) notes.add("shown when " + p.visibleWhen());
        if (Boolean.TRUE.equals(p.readOnly())) notes.add("read only");
        if (!p.visibleTo().isEmpty()) notes.add("visible to " + p.visibleTo());
        if (!notes.isEmpty()) sb.append(" [").append(String.join("; ", notes)).append("]");
        return sb.toString();
    }

    private static String listOrEveryone(List<String> l) {
        return l == null || l.isEmpty() ? "everyone" : String.join(", ", l);
    }

    private static Map<String, String> byPath(List<DesignFile> files) {
        Map<String, String> m = new LinkedHashMap<>();
        files.forEach(f -> m.put(f.path(), f.content()));
        return m;
    }

    static final class BadInput extends RuntimeException {
        BadInput(String m) {
            super(m);
        }
    }

    private static String text(JsonNode in, String key) {
        JsonNode v = in == null ? null : in.get(key);
        if (v == null || !v.isTextual() || v.asText().isEmpty()) {
            throw new BadInput("'" + key + "' is required and must be text");
        }
        return v.asText();
    }

    private static String textOrEmpty(JsonNode in, String key) {
        JsonNode v = in == null ? null : in.get(key);
        if (v == null || !v.isTextual()) {
            throw new BadInput("'" + key + "' is required and must be text");
        }
        return v.asText();
    }
}
