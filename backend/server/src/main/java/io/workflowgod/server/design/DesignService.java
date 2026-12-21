package io.workflowgod.server.design;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.diff.AppDiff;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.FormResolver;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.Problem;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.replay.ReplayRunner;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.auth.AdminHistory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The designer's side of the server. It hands out the app's files, checks a draft of them the
 * same way {@code ./wg check} does (in a scratch folder, so the running app is never touched),
 * and publishes a draft: the old files are backed up, the new ones written, and the app reloaded
 * so new cases use the new design at once. Running cases keep the version they started on.
 */
@Service
public class DesignService {

    private static final Logger log = LoggerFactory.getLogger(DesignService.class);

    /** Top-level files and folders the designer may write, people included. Anything else in the app folder is left alone. */
    static final Set<String> TOP_FILES = Set.of("app.yaml", "groups.yaml", People.FILE);
    static final Set<String> FOLDERS = Set.of("fields", "question-sets", "tasks", "workflows", "tests");
    static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,60}\\.yaml");
    static final int MAX_BYTES = 2 * 1024 * 1024;

    public record DesignFile(String path, String content) {
    }

    public record DesignView(String appName, int version, List<DesignFile> files) {
    }

    public record ProblemView(String severity, String file, String where, String message) {
    }

    public record TestView(String file, String name, boolean passed, String message) {
    }

    public record ChangeView(String kind, String sentence) {
    }

    public record CheckView(boolean valid, boolean testsPass, List<ProblemView> problems, List<TestView> tests,
                            List<ChangeView> changes, String overall, String advice) {
    }

    public record PublishView(int version, boolean changed, CheckView check) {
    }

    private record Evaluation(LoadResult loaded, CheckView view) {
    }

    private final AppRegistry registry;
    private final DraftStore drafts;
    private final Path historyDir;
    private final JdbcTemplate jdbc;

    private final AdminHistory history;

    public DesignService(AppRegistry registry, DraftStore drafts, WgProperties props, JdbcTemplate jdbc,
                         AdminHistory history) {
        this.history = history;
        this.registry = registry;
        this.drafts = drafts;
        this.jdbc = jdbc;
        this.historyDir = props.filePath().getParent().resolve("design-history");
    }

    /** Designing is for people with the admin role. */
    public void requireAdmin(User user) {
        if (!user.admin()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can change the design");
        }
    }

    // ---------------------------------------------------------- which app

    /**
     * The app an admin is designing. The designer, the chat and Claude over MCP all work on this
     * one; it is remembered per admin and starts as the first app.
     */
    public AppRegistry.Slot app(User user) {
        String key = jdbc.query("select app_key from designer_selection where user_id = ?", rs -> rs.next() ? rs.getString(1) : null, user.id());
        return key != null && registry.has(key) ? registry.slot(key) : registry.first();
    }

    public AppRegistry.Slot selectApp(User user, String key) {
        requireAdmin(user);
        AppRegistry.Slot slot = registry.slot(key);
        jdbc.update("insert into designer_selection (user_id, app_key) values (?, ?) on conflict (user_id) do update set app_key = excluded.app_key",
                user.id(), slot.key());
        return slot;
    }

    /** Drafts are kept per admin and per app. */
    private String draftKey(User user) {
        return user.id() + "@" + app(user).key();
    }

    // ------------------------------------------------------------- new apps

    public record Template(String key, String name, String description) {
    }

    /** What a new workflow can start from: a short blank one, or a copy of an app already running. */
    public List<Template> templates(User user) {
        requireAdmin(user);
        List<Template> out = new ArrayList<>();
        out.add(new Template("blank", "Start from scratch", "Two steps to build on: someone makes a request, then a team approves or rejects it."));
        for (AppTemplates.Starter st : AppTemplates.STARTERS) {
            out.add(new Template("starter:" + st.id(), st.name(), st.description()));
        }
        for (AppRegistry.Slot s : registry.slots()) {
            out.add(new Template("copy:" + s.key(), "Copy of " + s.current().app().name(), s.current().app().description()));
        }
        return out;
    }

    /**
     * Makes a new app (a workflow people can start) in the apps folder, from a template, checks it and
     * starts running it. The admin's designer switches to it. Returns its key.
     */
    public synchronized String createApp(User user, String name, String description, String template) {
        return createApp(user, name, description, template, null);
    }

    /** A workflow as one file, to bring into another Workflow God (say, from a test server to the live one). */
    public record WorkflowFile(String format, String key, String name, String description, int version, Instant exportedAt, List<DesignFile> files) {
        public static final String FORMAT = "workflow-god/workflow-1";
    }

    public WorkflowFile export(User user, String key) {
        requireAdmin(user);
        AppRegistry.Slot slot = registry.slot(key);
        var app = slot.current().app();
        return new WorkflowFile(WorkflowFile.FORMAT, slot.key(), app.name(), app.description(), slot.version(), Instant.now(), files(slot.path()));
    }

    /** {@code imported} holds the files when {@code template} is "import" (a workflow file from another server). */
    public synchronized String createApp(User user, String name, String description, String template, List<DesignFile> imported) {
        requireAdmin(user);
        Path root = registry.appsRoot();
        if (root == null) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This server runs a single app (WG_APP_DIR). Set WG_APPS_DIR to a folder of apps to add more");
        }
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (n.length() < 3 || n.length() > 60) {
            throw new EngineException(EngineException.Kind.INVALID, "Give the workflow a name of 3 to 60 characters", Map.of("name", "3 to 60 characters"));
        }
        String base = n.toLowerCase().replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = "workflow_" + base;
        }
        base = base.length() > 40 ? base.substring(0, 40).replaceAll("_+$", "") : base;
        String key = base;
        for (int i = 2; registry.has(key) || Files.exists(root.resolve(key.replace('_', '-'))); i++) {
            key = base + "_" + i;
        }
        String desc = description == null ? "" : description.strip();
        if (desc.length() > 300) {
            throw new EngineException(EngineException.Kind.INVALID, "Keep the description under 300 characters", Map.of("description", "Too long"));
        }
        List<DesignFile> files;
        String t = template == null || template.isBlank() ? "blank" : template;
        if (t.equals("blank")) {
            files = AppTemplates.blank(key, n, desc);
        } else if (t.equals("import")) {
            if (imported == null || imported.isEmpty()) {
                throw new EngineException(EngineException.Kind.INVALID, "Pick a workflow file to bring in");
            }
            validate(imported);
            if (imported.stream().noneMatch(f -> f.path().equals("app.yaml"))) {
                throw new EngineException(EngineException.Kind.INVALID, "That file has no app.yaml, so it isn't a Workflow God workflow");
            }
            files = AppTemplates.renamed(imported, key, n, desc);
        } else if (t.startsWith("starter:")) {
            files = AppTemplates.renamed(AppTemplates.starter(t.substring("starter:".length())), key, n, desc);
        } else if (t.startsWith("copy:")) {
            AppRegistry.Slot from = registry.slot(t.substring("copy:".length()));
            files = AppTemplates.renamed(files(from.path()), key, n, desc);
        } else {
            throw new EngineException(EngineException.Kind.INVALID, "Pick a template");
        }
        Path dir = root.resolve(key.replace('_', '-'));
        try {
            Files.createDirectories(dir);
            write(dir, files);
            LoadResult r = Checker.check(dir);
            if (!r.ok()) {
                throw new EngineException(EngineException.Kind.INVALID, "The new workflow didn't pass its checks: "
                        + r.errors().stream().map(Object::toString).findFirst().orElse(""));
            }
            registry.add(dir);
        } catch (IOException e) {
            deleteTree(dir);
            throw new EngineException(EngineException.Kind.CONFLICT, "Could not make the workflow's folder: " + e.getMessage());
        } catch (RuntimeException e) {
            deleteTree(dir);
            throw e;
        }
        selectApp(user, key);
        history.log(user.id(), "app.created", key, n + (t.equals("blank") ? " (from scratch)"
                : t.equals("import") ? " (brought in from a file)"
                : t.startsWith("starter:") ? " (ready-made " + t.substring(8) + ")" : " (copy of " + t.substring(5) + ")"));
        return key;
    }

    // ------------------------------------------------------------------ read

    public DesignView read(User user) {
        AppRegistry.Slot slot = app(user);
        return new DesignView(slot.current().app().name(), slot.version(), files(slot.path()));
    }

    private static List<DesignFile> files(Path dir) {
        List<DesignFile> out = new ArrayList<>();
        try {
            for (String f : List.of("app.yaml", "groups.yaml", People.FILE)) {
                Path p = dir.resolve(f);
                if (Files.isRegularFile(p)) {
                    out.add(new DesignFile(f, Files.readString(p, StandardCharsets.UTF_8)));
                }
            }
            for (String folder : FOLDERS.stream().sorted().toList()) {
                Path d = dir.resolve(folder);
                if (!Files.isDirectory(d)) {
                    continue;
                }
                try (Stream<Path> s = Files.list(d)) {
                    for (Path p : s.filter(x -> NAME.matcher(x.getFileName().toString()).matches()).sorted().toList()) {
                        out.add(new DesignFile(folder + "/" + p.getFileName(), Files.readString(p, StandardCharsets.UTF_8)));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    // ---------------------------------------------------------------- drafts

    public record DraftView(int baseVersion, int liveVersion, int revision, List<DesignFile> files, String updatedVia, Instant updatedAt) {
    }

    /** The admin's saved draft, or null when they have none. */
    public DraftView draft(User user) {
        int live = app(user).version();
        return drafts.find(draftKey(user)).map(d -> new DraftView(d.baseVersion(), live, d.revision(), d.files(), d.updatedVia(), d.updatedAt()))
                .orElse(null);
    }

    /** Saves a whole draft. {@code via} says where it came from: designer, chat or mcp. */
    public DraftView saveDraft(User user, int baseVersion, int expectedRevision, List<DesignFile> draft, String via) {
        List<DesignFile> files = complete(user, draft);
        drafts.save(draftKey(user), baseVersion, expectedRevision, files, via);
        return draft(user);
    }

    public void discardDraft(User user) {
        drafts.delete(draftKey(user));
    }

    // ------------------------------------------------- for the assistant tools

    /** The live design files of the app this admin is designing, people included. */
    public List<DesignFile> liveFiles(User user) {
        return files(app(user).path());
    }

    public int liveVersion(User user) {
        return app(user).version();
    }

    /** Reads a draft the way the server would, without running walk-throughs or comparing. */
    public LoadResult load(User user, List<DesignFile> draft) {
        return withDraft(user, draft, Checker::check);
    }

    /** A task's form as the person doing it will see it, from an unpublished draft. */
    public record PreviewView(String taskKey, Integer number, String title, String description, String assignee,
                              List<ResolvedForm.Section> sections, int hiddenSections,
                              String submitLabel, String returnLabel, String rejectLabel, boolean attachments, int maxFiles) {
    }

    /**
     * Shows a step's form from the draft, empty, as someone in the step's team would see it. Sections
     * that only show after certain answers are counted in {@code hiddenSections}, not shown.
     */
    public PreviewView preview(User user, List<DesignFile> draft, String taskKey) {
        LoadResult r = load(user, draft);
        if (!r.ok()) {
            String first = r.problems().stream().filter(Problem::isError).findFirst()
                    .map(Problem::message).orElse("the design can't be read");
            throw new EngineException(EngineException.Kind.INVALID, "Fix the design's problems first, then preview. First problem: " + first);
        }
        TaskDef task = r.app().task(taskKey);
        if (task == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no step '" + taskKey + "' in this design");
        }
        Set<String> groups = task.assignedGroup() == null ? Set.of() : Set.of(task.assignedGroup());
        var form = new FormResolver(r.app()).resolve(task, new HashMap<>(), groups, true);
        int hidden = Math.max(0, task.form().size() - form.sections().size());
        TaskDef.Buttons b = task.buttons();
        return new PreviewView(task.key(), task.number(), task.title(), task.description(), task.assigneeLabel(), form.sections(), hidden,
                b.submitLabel(), b.returnButton() == null ? null : b.returnButton().label(), b.rejectButton() == null ? null : b.rejectButton().label(),
                task.attachments().allowed(), task.attachments().maxFiles());
    }

    /** Throws unless {@code path} is a file the design may contain. */
    public static void checkPath(String path) {
        validate(List.of(new DesignFile(path, "")));
    }

    // ----------------------------------------------------------------- check

    /** {@code by} is the admin who would publish it: the lock-out rule keeps them an admin. */
    public CheckView check(List<DesignFile> draft, User by) {
        return withDraft(by, draft, dir -> evaluate(dir, by)).view();
    }

    private static final String PEOPLE_ADVICE = "The sample people are for trying the app and its saved walk-throughs; who can sign in is managed under People.";

    private Evaluation evaluate(Path dir, User by) {
        AppRegistry.Slot slot = app(by);
        LoadResult r = Checker.check(dir);
        List<ProblemView> problems = new ArrayList<>(r.problems().stream()
                .map(p -> new ProblemView(p.severity().name(), p.file(), p.where(), p.message())).toList());
        String peopleText;
        try {
            peopleText = Files.readString(dir.resolve(People.FILE), StandardCharsets.UTF_8);
        } catch (IOException e) {
            peopleText = "";
        }
        People.Parsed people = People.parse(peopleText, r.ok() ? r.app().groups().keySet() : null);
        problems.addAll(people.problems());

        boolean valid = r.ok() && problems.stream().noneMatch(p -> p.severity().equals("ERROR"));
        if (!valid) {
            return new Evaluation(r, new CheckView(false, false, problems, List.of(), List.of(), null, null));
        }
        List<TestView> tests;
        try {
            tests = new ReplayRunner(r.app(), people.people()).runAll(dir).stream()
                    .map(t -> new TestView(t.file(), t.name(), t.passed(), t.message())).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AppDiff.Result diff = AppDiff.compare(slot.current(), r.app());
        List<ChangeView> changes = new ArrayList<>(diff.changes().stream().map(c -> new ChangeView(c.kind().name(), c.sentence())).toList());
        List<ChangeView> peopleChanges = People.diff(slot.sampleUsers(), people.people(), slot.current().app().admins(), r.app().app().admins());
        changes.addAll(peopleChanges);
        boolean testsPass = tests.stream().allMatch(TestView::passed);
        String overall = null, advice = null;
        if (!diff.isEmpty()) {
            overall = diff.overall().name();
            advice = diff.overall().advice + (peopleChanges.isEmpty() ? "" : ". " + PEOPLE_ADVICE);
        } else if (!peopleChanges.isEmpty()) {
            overall = peopleChanges.stream().anyMatch(c -> c.kind().equals("NEEDS_CARE")) ? "NEEDS_CARE" : "SMALL";
            advice = PEOPLE_ADVICE;
        }
        return new Evaluation(r, new CheckView(true, testsPass, problems, tests, changes, overall, advice));
    }

    /** Writes the draft into a scratch copy of the app folder, runs {@code work} on it, then removes it. */
    private <T> T withDraft(User user, List<DesignFile> draft, Function<Path, T> work) {
        List<DesignFile> files = complete(user, draft);
        Path tmp = null;
        try {
            tmp = Files.createTempDirectory("wg-design-");
            write(tmp, files);
            return work.apply(tmp);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (tmp != null) {
                deleteTree(tmp);
            }
        }
    }

    // --------------------------------------------------------------- publish

    public synchronized PublishView publish(List<DesignFile> draft, boolean acceptFailingTests, String note, User by) {
        AppRegistry.Slot slot = app(by);
        List<DesignFile> files = complete(by, draft);
        Evaluation ev = withDraft(by, files, dir -> evaluate(dir, by));
        CheckView check = ev.view();
        if (!check.valid()) {
            throw new EngineException(EngineException.Kind.INVALID, "The design has problems. Fix them before publishing: "
                    + check.problems().stream().filter(p -> p.severity().equals("ERROR")).map(ProblemView::message).findFirst().orElse(""));
        }
        if (!ev.loaded().app().app().key().equals(slot.key())) {
            throw new EngineException(EngineException.Kind.INVALID, "The app's key can't change: running cases are filed under it");
        }
        if (!check.testsPass() && !acceptFailingTests) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Some saved walk-throughs no longer pass. Fix them, or publish anyway");
        }
        Path app = slot.path();
        if (new HashSet<>(files(app)).equals(new HashSet<>(files))) {
            drafts.delete(draftKey(by));
            return new PublishView(slot.version(), false, check);
        }

        int before = slot.version();
        Path backup = historyDir.resolve(slot.key()).resolve("v" + before + "-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC).format(Instant.now()));
        try {
            Files.createDirectories(backup);
            write(backup, files(app));
            Files.writeString(backup.resolve("PUBLISHED.txt"),
                    "Replaced by " + by.name() + " (" + by.id() + ") at " + Instant.now() + "\n" + (note == null ? "" : note.strip() + "\n"));
        } catch (IOException e) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Could not back up the current design, so nothing changed: " + e.getMessage());
        }
        try {
            replaceDesignFiles(app, files);
            int version = registry.reload(slot.key());
            drafts.delete(draftKey(by));
            log.info("{} published the design: version {} (was {}). Old files kept in {}", by.id(), version, before, backup);
            history.log(by.id(), "design.published", slot.key(), slot.current().app().name() + " version " + version + " (was " + before + ")"
                    + (note == null || note.isBlank() ? "" : ": " + note.strip()));
            return new PublishView(version, true, check);
        } catch (RuntimeException | IOException e) {
            log.error("Publishing failed; putting the previous files back from {}", backup, e);
            try {
                replaceDesignFiles(app, files(backup));
                registry.reload(slot.key());
            } catch (Exception restore) {
                log.error("Could not restore the previous design from {}", backup, restore);
            }
            throw new EngineException(EngineException.Kind.CONFLICT, "Publishing failed, so nothing changed: " + e.getMessage());
        }
    }

    private static void replaceDesignFiles(Path app, List<DesignFile> files) throws IOException {
        for (DesignFile old : files(app)) {
            Files.deleteIfExists(app.resolve(old.path()));
        }
        write(app, files);
    }

    // ----------------------------------------------------------------- files

    /** Fills in the live people file for a draft made before people were part of the design. */
    List<DesignFile> complete(User user, List<DesignFile> draft) {
        validate(draft);
        if (draft.stream().anyMatch(f -> People.FILE.equals(f.path()))) {
            return draft;
        }
        List<DesignFile> out = new ArrayList<>(draft);
        files(app(user).path()).stream().filter(f -> People.FILE.equals(f.path())).forEach(out::add);
        return out;
    }

    /** Only known places, plain names, no duplicates, sensible size. */
    static List<DesignFile> validate(List<DesignFile> draft) {
        if (draft == null || draft.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "The design has no files");
        }
        Set<String> seen = new HashSet<>();
        long bytes = 0;
        for (DesignFile f : draft) {
            String p = f.path() == null ? "" : f.path();
            String[] parts = p.split("/", -1);
            boolean ok = (parts.length == 1 && TOP_FILES.contains(p))
                    || (parts.length == 2 && FOLDERS.contains(parts[0]) && NAME.matcher(parts[1]).matches());
            if (!ok) {
                throw new EngineException(EngineException.Kind.INVALID, "A design file can't be called '" + p + "'");
            }
            if (!seen.add(p)) {
                throw new EngineException(EngineException.Kind.INVALID, "The file '" + p + "' is in the design twice");
            }
            bytes += f.content() == null ? 0 : f.content().length();
        }
        if (bytes > MAX_BYTES) {
            throw new EngineException(EngineException.Kind.INVALID, "The design is too big to save");
        }
        return draft;
    }

    private static void write(Path dir, List<DesignFile> files) throws IOException {
        for (DesignFile f : files) {
            Path target = dir.resolve(f.path()).normalize();
            if (!target.startsWith(dir)) {
                throw new EngineException(EngineException.Kind.INVALID, "A design file can't be called '" + f.path() + "'");
            }
            Files.createDirectories(target.getParent());
            Files.writeString(target, f.content() == null ? "" : f.content(), StandardCharsets.UTF_8);
        }
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // a scratch folder left behind in the temp directory is harmless
        }
    }
}
