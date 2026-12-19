package io.workflowgod.core.replay;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.ValidationMessage;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.Values;
import io.workflowgod.core.load.AppLoader;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.core.model.AppDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Replays the saved test cases in an app's tests/ folder against the engine, with no database.
 * After any change, every saved case must still play through the same way.
 */
public final class ReplayRunner {

    public record Result(String file, String name, boolean passed, String message) {
    }

    private final AppDefinition app;
    private final Map<String, User> users;

    public ReplayRunner(AppDefinition app, Map<String, User> users) {
        this.app = app;
        this.users = users;
    }

    public List<Result> runAll(Path appDir) throws IOException {
        Path dir = appDir.resolve("tests");
        List<Result> results = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return results;
        }
        try (Stream<Path> s = Files.list(dir)) {
            for (Path f : s.filter(p -> p.toString().endsWith(".yaml")).sorted().toList()) {
                results.add(run(f));
            }
        }
        return results;
    }

    public Result run(Path file) throws IOException {
        String fileName = file.getFileName().toString();
        JsonNode root = Yaml.YAML.readTree(file.toFile());
        Set<ValidationMessage> problems = AppLoader.schema("test.schema.json").validate(root);
        if (!problems.isEmpty()) {
            return new Result(fileName, fileName, false, "The test file doesn't follow its rules: " + problems.iterator().next().getMessage());
        }
        String name = root.path("name").asText(fileName);
        Engine engine = new Engine(app, Clock.systemUTC());
        MemoryCases cases = new MemoryCases(engine);
        CaseState first = null;
        int i = 0;
        for (JsonNode step : root.get("steps")) {
            i++;
            String action = step.fieldNames().next();
            JsonNode a = step.get(action);
            String expectedError = a.path("expect_error").asText(null);
            try {
                if (action.equals("start")) {
                    User u = user(a);
                    first = cases.start(u);
                } else {
                    CaseState state = cases.find(need(first), a.path("in").asText(null));
                    User u = action.equals("expect") ? null : user(a);
                    switch (action) {
                        case "submit" -> cases.act(state, out -> engine.submit(state, openRun(state, a), answers(a), u, out));
                        case "return" -> cases.act(state, out -> engine.sendBack(state, openRun(state, a), a.path("to").asText(), a.path("comment").asText(null), u, out));
                        case "reject" -> cases.act(state, out -> engine.reject(state, openRun(state, a), a.path("reason").asText(null), u, out));
                        case "claim" -> cases.act(state, out -> engine.claim(state, openRun(state, a), u, out));
                        case "release" -> cases.act(state, out -> engine.release(state, openRun(state, a), u, out));
                        case "reopen" -> cases.act(state, out -> engine.reopen(state, a.path("task").asText(),
                                "only_this".equals(a.path("mode").asText("from_here")) ? Engine.ReopenMode.ONLY_THIS : Engine.ReopenMode.FROM_HERE,
                                a.path("keep_answers").asBoolean(true), a.path("reason").asText(null), u, out));
                        case "edit" -> cases.act(state, out -> engine.edit(state, submittedRun(state, a), answers(a), a.path("reason").asText(null), u, out));
                        case "expect" -> {
                            String failure = check(state, a);
                            if (failure != null) {
                                return new Result(fileName, name, false, "Step " + i + ": " + failure);
                            }
                        }
                        default -> throw new IllegalStateException(action);
                    }
                }
                if (expectedError != null) {
                    return new Result(fileName, name, false, "Step " + i + " (" + action + ") should have failed with \"" + expectedError + "\" but worked");
                }
            } catch (EngineException e) {
                if (expectedError == null) {
                    return new Result(fileName, name, false, "Step " + i + " (" + action + ") failed: " + e.getMessage());
                }
                if (!e.getMessage().contains(expectedError)) {
                    return new Result(fileName, name, false, "Step " + i + " (" + action + ") failed with \"" + e.getMessage() + "\" instead of \"" + expectedError + "\"");
                }
            } catch (ReplayException e) {
                return new Result(fileName, name, false, "Step " + i + " (" + action + "): " + e.getMessage());
            }
        }
        return new Result(fileName, name, true, "Passed");
    }

    private String check(CaseState s, JsonNode expect) {
        if (expect.has("status") && !s.status.name().equalsIgnoreCase(expect.get("status").asText())) {
            return "expected the case to be " + expect.get("status").asText() + " but it is " + s.status;
        }
        if (expect.has("open")) {
            Set<String> want = strings(expect.get("open"));
            Set<String> got = new TreeSet<>();
            s.openRuns().forEach(r -> got.add(r.stepKey));
            if (!want.equals(got)) {
                return "expected open tasks " + want + " but found " + got;
            }
        }
        if (expect.has("children")) {
            Iterator<Map.Entry<String, JsonNode>> it = expect.get("children").fields();
            while (it.hasNext()) {
                var e = it.next();
                int got = s.currentChildren(e.getKey()).size();
                if (got != e.getValue().asInt()) {
                    return "expected " + e.getValue().asInt() + " child case(s) for " + e.getKey() + " but found " + got;
                }
            }
        }
        if (expect.has("assigned")) {
            Iterator<Map.Entry<String, JsonNode>> it = expect.get("assigned").fields();
            while (it.hasNext()) {
                var e = it.next();
                var run = s.openRunFor(e.getKey()).orElse(null);
                String got = run == null ? null : run.assignedGroup != null ? run.assignedGroup : run.assignedUser;
                if (!e.getValue().asText().equals(got)) {
                    return "expected " + e.getKey() + " to be waiting for " + e.getValue().asText() + " but it is waiting for " + got;
                }
            }
        }
        for (String status : List.of("pending", "done", "skipped")) {
            if (expect.has(status)) {
                for (String step : strings(expect.get(status))) {
                    CaseState.StepStatus st = s.steps.get(step);
                    if (st == null || !st.name().equalsIgnoreCase(status)) {
                        return "expected " + step + " to be " + status + " but it is " + st;
                    }
                }
            }
        }
        if (expect.has("answers")) {
            Iterator<Map.Entry<String, JsonNode>> it = expect.get("answers").fields();
            while (it.hasNext()) {
                var e = it.next();
                Object want = Yaml.JSON.convertValue(e.getValue(), Object.class);
                Object got = s.answers.get(e.getKey());
                if (!Values.same(want, got)) {
                    return "expected " + e.getKey() + " to be " + want + " but it is " + got;
                }
            }
        }
        return null;
    }

    private static Set<String> strings(JsonNode n) {
        Set<String> out = new TreeSet<>();
        n.forEach(x -> out.add(x.asText()));
        return out;
    }

    private User user(JsonNode a) {
        String id = a.path("as").asText();
        User u = users.get(id);
        if (u == null) {
            throw new ReplayException("There is no person '" + id + "' in sample-users.yaml");
        }
        return u;
    }

    private static CaseState need(CaseState s) {
        if (s == null) {
            throw new ReplayException("The test must start with a start step");
        }
        return s;
    }

    private static String openRun(CaseState s, JsonNode a) {
        String task = a.path("task").asText();
        return need(s).openRunFor(task).map(r -> r.id)
                .orElseThrow(() -> new ReplayException(task + " is not open"));
    }

    private static String submittedRun(CaseState s, JsonNode a) {
        String task = a.path("task").asText();
        return need(s).lastSubmittedRunFor(task).map(r -> r.id)
                .orElseThrow(() -> new ReplayException(task + " has not been submitted"));
    }

    private static Map<String, Object> answers(JsonNode a) {
        if (!a.has("answers")) {
            return Map.of();
        }
        return Yaml.JSON.convertValue(a.get("answers"), new TypeReference<>() {
        });
    }

    private static final class ReplayException extends RuntimeException {
        ReplayException(String message) {
            super(message);
        }
    }

}
