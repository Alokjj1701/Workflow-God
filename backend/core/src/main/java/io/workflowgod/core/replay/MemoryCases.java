package io.workflowgod.core.replay;

import io.workflowgod.core.engine.CaseFlow;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.ChildLink;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.engine.User;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Cases kept in memory, with parents and children tied together by {@link CaseFlow}. Used by
 * saved test cases, the simulator and engine tests: the same rules as the server, no database.
 */
public final class MemoryCases implements CaseFlow.Store {

    private final Engine engine;
    private final Map<String, CaseState> cases = new LinkedHashMap<>();
    private final List<CaseFlow.Touched> log = new ArrayList<>();
    private long numbers = 0;

    public MemoryCases(Engine engine) {
        this.engine = engine;
    }

    @Override
    public Engine engine(CaseState s) {
        return engine;
    }

    @Override
    public CaseState load(String caseId) {
        return cases.get(caseId);
    }

    @Override
    public String newId() {
        return "case-" + (numbers + 1);
    }

    @Override
    public long nextNumber() {
        return ++numbers;
    }

    public Engine engine() {
        return engine;
    }

    public CaseState start(User user) {
        Outcome out = Outcome.empty();
        CaseState s = engine.start(newId(), nextNumber(), 1, user, out);
        settle(s, out, true);
        return s;
    }

    /** Runs an engine action on a case and settles parents and children. */
    public void act(CaseState s, Consumer<Outcome> action) {
        Outcome out = Outcome.empty();
        action.accept(out);
        settle(s, out, false);
    }

    private void settle(CaseState s, Outcome out, boolean created) {
        for (CaseFlow.Touched t : CaseFlow.settle(this, s, out, created)) {
            cases.put(t.state().id, t.state());
            log.add(t);
        }
    }

    public List<CaseState> all() {
        return new ArrayList<>(cases.values());
    }

    /** Everything stored so far, case by case, in the order it happened. */
    public List<CaseFlow.Touched> log() {
        return log;
    }

    /** Open task runs in every case, oldest case first. */
    public List<Open> openRuns() {
        List<Open> out = new ArrayList<>();
        cases.values().stream().sorted(Comparator.comparingLong(c -> c.number)).forEach(c ->
                c.openRuns().forEach(r -> out.add(new Open(c, r))));
        return out;
    }

    public record Open(CaseState state, TaskRun run) {
    }

    /**
     * Finds a child case by a path from {@code root}: "line-item-review#2" is the second child of
     * that step (latest round), "security-assessment" its only child, and "a#1/b" goes two levels down.
     */
    public CaseState find(CaseState root, String path) {
        if (path == null || path.isBlank()) {
            return root;
        }
        CaseState current = root;
        for (String part : path.split("/")) {
            String step = part;
            int index = 1;
            int hash = part.indexOf('#');
            if (hash >= 0) {
                step = part.substring(0, hash);
                index = Integer.parseInt(part.substring(hash + 1));
            }
            List<ChildLink> kids = current.currentChildren(step);
            if (kids.isEmpty()) {
                throw new EngineException(EngineException.Kind.NOT_FOUND, "Step " + step + " has no child cases");
            }
            if (index < 1 || index > kids.size()) {
                throw new EngineException(EngineException.Kind.NOT_FOUND, "Step " + step + " has " + kids.size() + " child case(s), not " + index);
            }
            current = cases.get(kids.get(index - 1).caseId);
        }
        return current;
    }
}
