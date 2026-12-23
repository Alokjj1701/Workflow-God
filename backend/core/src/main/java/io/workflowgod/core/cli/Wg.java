package io.workflowgod.core.cli;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.diff.AppDiff;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.FormResolver;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.UserFile;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.replay.Autopilot;
import io.workflowgod.core.replay.MemoryCases;
import io.workflowgod.core.replay.ReplayRunner;

import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The wg command. Any person or AI agent runs it to check a change before it goes anywhere.
 * Every command can print JSON with --json, for agents that want to read the result.
 */
public final class Wg {

    private static final String HELP = """
            wg: check and preview Workflow God apps

              wg validate <app-folder>                 check every file and every reference
              wg test <app-folder>                     replay the saved test cases in <app-folder>/tests
              wg check <app-folder>                    validate, then test (use this before proposing a change)
              wg diff <old-app-folder> <new-app-folder> describe the change in plain words, and what it means for running cases
              wg preview <app-folder> <task> --as <person>   show a task's form as that person sees it
              wg simulate <app-folder> [--cases 50]    run cases start to finish with made-up answers, to prove every path can finish

            Add --json to any command for machine-readable output.
            Exit code is 0 when everything passes, 1 when something needs fixing, 2 for a usage mistake.
            """;

    private final PrintStream out;
    private final boolean json;

    private Wg(PrintStream out, boolean json) {
        this.out = out;
        this.json = json;
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out));
    }

    public static int run(String[] args, PrintStream out) {
        List<String> rest = new ArrayList<>();
        boolean json = false;
        String as = null;
        int count = 50;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--json")) {
                json = true;
            } else if (args[i].equals("--cases") && i + 1 < args.length) {
                count = Integer.parseInt(args[++i]);
            } else if (args[i].equals("--as") && i + 1 < args.length) {
                as = args[++i];
            } else {
                rest.add(args[i]);
            }
        }
        if (rest.isEmpty() || rest.get(0).equals("help") || rest.get(0).equals("--help")) {
            out.print(HELP);
            return rest.isEmpty() ? 2 : 0;
        }
        Wg wg = new Wg(out, json);
        try {
            return switch (rest.get(0)) {
                case "validate" -> wg.validate(path(rest, 1), true);
                case "test" -> wg.test(path(rest, 1));
                case "check" -> {
                    int v = wg.validate(path(rest, 1), !json);
                    yield v != 0 ? v : wg.test(path(rest, 1));
                }
                case "diff" -> wg.diff(path(rest, 1), path(rest, 2));
                case "preview" -> wg.preview(path(rest, 1), arg(rest, 2), as);
                case "simulate" -> wg.simulate(path(rest, 1), count);
                default -> {
                    out.println("Unknown command '" + rest.get(0) + "'.");
                    out.print(HELP);
                    yield 2;
                }
            };
        } catch (UsageException e) {
            out.println(e.getMessage());
            return 2;
        } catch (Exception e) {
            out.println("Something went wrong: " + e.getMessage());
            return 1;
        }
    }

    private int validate(Path dir, boolean print) throws Exception {
        LoadResult r = Checker.check(dir);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("ok", r.ok());
            o.put("problems", r.problems());
            if (r.app() != null) {
                o.put("app", r.app().app().name());
                o.put("fingerprint", r.app().contentHash());
            }
            if (print) {
                out.println(Yaml.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(o));
            }
            return r.ok() ? 0 : 1;
        }
        r.problems().forEach(p -> out.println(p));
        if (r.ok()) {
            AppDefinition a = r.app();
            long warnings = r.problems().stream().filter(p -> !p.isError()).count();
            out.println("OK: " + a.app().name() + " has " + a.fields().size() + " fields, " + a.tasks().size() + " tasks and "
                    + a.workflows().size() + " workflow" + (a.workflows().size() == 1 ? "" : "s") + (warnings > 0 ? ", with " + warnings + " warning(s)." : "."));
            return 0;
        }
        out.println("Not OK: " + r.errors().size() + " problem(s) to fix.");
        return 1;
    }

    private int test(Path dir) throws Exception {
        LoadResult r = Checker.check(dir);
        if (!r.ok()) {
            return validate(dir, true);
        }
        Map<String, User> users = UserFile.load(dir.resolve("sample-users.yaml"));
        List<ReplayRunner.Result> results = new ReplayRunner(r.app(), users).runAll(dir);
        boolean ok = results.stream().allMatch(ReplayRunner.Result::passed);
        if (json) {
            out.println(Yaml.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("ok", ok, "tests", results)));
            return ok ? 0 : 1;
        }
        if (results.isEmpty()) {
            out.println("No saved test cases in " + dir.resolve("tests"));
            return 0;
        }
        for (ReplayRunner.Result t : results) {
            out.println((t.passed() ? "PASS  " : "FAIL  ") + t.name() + (t.passed() ? "" : "\n      " + t.message()));
        }
        long passed = results.stream().filter(ReplayRunner.Result::passed).count();
        out.println(passed + " of " + results.size() + " test case(s) passed.");
        return ok ? 0 : 1;
    }

    private int diff(Path oldDir, Path newDir) throws Exception {
        LoadResult a = Checker.check(oldDir);
        LoadResult b = Checker.check(newDir);
        if (!a.ok() || !b.ok()) {
            out.println("Both versions must pass validate first.");
            (a.ok() ? b : a).errors().forEach(out::println);
            return 1;
        }
        AppDiff.Result d = AppDiff.compare(a.app(), b.app());
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("kind", d.overall());
            o.put("advice", d.overall().advice);
            o.put("changes", d.changes());
            out.println(Yaml.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(o));
            return 0;
        }
        if (d.isEmpty()) {
            out.println("No differences in the design.");
            return 0;
        }
        for (AppDiff.Change c : d.changes()) {
            out.println("- " + c.sentence() + "  [" + c.kind().name().toLowerCase().replace('_', ' ') + "]");
        }
        out.println();
        out.println(d.overall().advice + ".");
        return 0;
    }

    private int preview(Path dir, String taskKey, String as) throws Exception {
        LoadResult r = Checker.check(dir);
        if (!r.ok()) {
            return validate(dir, true);
        }
        TaskDef task = r.app().task(taskKey);
        if (task == null) {
            throw new UsageException("There is no task '" + taskKey + "'. Tasks: " + String.join(", ", r.app().tasks().keySet()));
        }
        Set<String> groups;
        String who;
        if (as == null) {
            groups = task.assignedGroup() == null ? Set.of() : Set.of(task.assignedGroup());
            who = task.assignedGroup() == null ? task.assigneeLabel() : "someone in " + task.assignedGroup();
        } else {
            User u = UserFile.load(dir.resolve("sample-users.yaml")).get(as);
            if (u == null) {
                throw new UsageException("There is no person '" + as + "' in sample-users.yaml");
            }
            groups = u.groups();
            who = u.name() + " (" + String.join(", ", groups) + ")";
        }
        ResolvedForm form = new FormResolver(r.app()).resolve(task, Map.of(), groups, true);
        if (json) {
            out.println(Yaml.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(form));
            return 0;
        }
        out.println(task.displayName() + ", as " + who);
        if (form.sections().isEmpty()) {
            out.println("  (nothing on this form is visible to them)");
        }
        for (ResolvedForm.Section s : form.sections()) {
            out.println("  " + s.title());
            for (ResolvedForm.Field f : s.fields()) {
                out.println("    - " + f.label() + " (" + f.type().replace('_', ' ') + ")"
                        + (f.required() ? ", required" : "") + (f.editable() ? "" : ", read only"));
            }
        }
        return 0;
    }

    private int simulate(Path dir, int count) throws Exception {
        LoadResult r = Checker.check(dir);
        if (!r.ok()) {
            return validate(dir, true);
        }
        Map<String, User> users = UserFile.load(dir.resolve("sample-users.yaml"));
        User starter = users.values().stream()
                .filter(u -> r.app().app().whoCanStart().isEmpty() || u.inAny(r.app().app().whoCanStart())).findFirst()
                .orElseThrow(() -> new UsageException("Nobody in sample-users.yaml can start a case"));
        MemoryCases cases = new MemoryCases(
                new Engine(r.app(), Clock.systemUTC()));
        long t0 = System.nanoTime();
        for (int i = 0; i < count; i++) {
            cases.start(starter);
        }
        Autopilot pilot = new Autopilot(cases, users, Map.of(), 1);
        String stuck = pilot.run(count * 500);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        long finished = cases.all().stream().filter(c -> c.parentId == null && c.finished()).count();
        long children = cases.all().stream().filter(c -> c.parentId != null).count();
        Set<String> touched = new HashSet<>(pilot.worked());
        if (json) {
            out.println(Yaml.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("ok", stuck == null, "cases", count, "finished", finished,
                    "childCases", children, "submissions", pilot.worked().size(), "tasksUsed", touched.size(), "tasks", r.app().tasks().size(), "problem", stuck == null ? "" : stuck)));
            return stuck == null ? 0 : 1;
        }
        out.println("Ran " + count + " cases (" + children + " child cases, " + pilot.worked().size() + " tasks submitted) in " + ms + " ms.");
        out.println(finished + " of " + count + " finished. " + touched.size() + " of " + r.app().tasks().size() + " tasks were used.");
        if (stuck != null) {
            out.println("Stuck: " + stuck);
            return 1;
        }
        List<String> unused = r.app().tasks().keySet().stream().filter(k -> !touched.contains(k)).toList();
        if (!unused.isEmpty()) {
            out.println("Never reached with made-up answers (their conditions need specific answers): " + String.join(", ", unused));
        }
        return 0;
    }

    private static Path path(List<String> args, int i) {
        return Path.of(arg(args, i));
    }

    private static String arg(List<String> args, int i) {
        if (args.size() <= i) {
            throw new UsageException("Missing argument. Run 'wg help' to see how to use each command.");
        }
        return args.get(i);
    }

    private static final class UsageException extends RuntimeException {
        UsageException(String m) {
            super(m);
        }
    }
}
