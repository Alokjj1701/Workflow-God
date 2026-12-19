package io.workflowgod.core.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ties parent and child cases together. The {@link Engine} changes one case at a time; after an
 * action, CaseFlow starts the child cases it asked for, cancels the ones it gave up on, and tells
 * a parent when a child finished, until nothing is left to do. It knows nothing about storage:
 * the server gives it a database-backed {@link Store}, saved test cases an in-memory one, so both
 * behave exactly the same.
 */
public final class CaseFlow {

    /** Where cases come from. */
    public interface Store {
        /** The engine for the app version a case follows. */
        Engine engine(CaseState s);

        /** Another case, to change in the same action (a parent or a child). */
        CaseState load(String caseId);

        String newId();

        long nextNumber();
    }

    /** A case the action changed or created, with what to store next to it. */
    public record Touched(CaseState state, Outcome outcome, boolean created) {
    }

    private final Store store;
    private final Map<String, Touched> touched = new LinkedHashMap<>();
    private final Deque<String> work = new ArrayDeque<>();
    private final Set<String> finishHandled = new HashSet<>();

    private CaseFlow(Store store) {
        this.store = store;
    }

    /**
     * Call after any engine action on {@code s}. Returns every case touched, the given one first,
     * in an order that is safe to save (a parent before its new children).
     */
    public static List<Touched> settle(Store store, CaseState s, Outcome out, boolean created) {
        CaseFlow flow = new CaseFlow(store);
        flow.touched.put(s.id, new Touched(s, out, created));
        flow.work.add(s.id);
        flow.run();
        return new ArrayList<>(flow.touched.values());
    }

    private void run() {
        while (!work.isEmpty()) {
            Touched t = touched.get(work.poll());
            CaseState s = t.state();
            Outcome o = t.outcome();
            Engine engine = store.engine(s);

            if (o.reopenedAfterFinish() && s.parentId != null) {
                o.clearReopened();
                Touched p = get(s.parentId);
                ChildLink link = p.state().child(s.id).orElse(null);
                if (p.state().finished() || link == null || p.state().steps.get(link.stepKey) != CaseState.StepStatus.ACTIVE) {
                    throw new EngineException(EngineException.Kind.CONFLICT,
                            "This case is part of " + p.state().title + ", which has already moved on. Reopen the step there instead");
                }
                store.engine(p.state()).childReopened(p.state(), s);
                work.add(p.state().id);
            }

            while (!o.children().isEmpty()) {
                ChildRequest req = o.children().remove(0);
                Outcome childOut = Outcome.empty();
                CaseState child = engine.startChild(store.newId(), store.nextNumber(), s, req, childOut);
                engine.linkChild(s, req, child);
                touched.put(child.id, new Touched(child, childOut, true));
                work.add(child.id);
            }

            while (!o.cancels().isEmpty()) {
                Touched c = get(o.cancels().remove(0));
                store.engine(c.state()).cancel(c.state(), "the case it belongs to moved on", c.outcome());
                work.add(c.state().id);
            }

            if (o.finished() != null && s.parentId != null && finishHandled.add(s.id)) {
                Touched p = get(s.parentId);
                store.engine(p.state()).childFinished(p.state(), s, p.outcome());
                work.add(p.state().id);
            }
        }
    }

    private Touched get(String caseId) {
        Touched t = touched.get(caseId);
        if (t == null) {
            CaseState s = store.load(caseId);
            if (s == null) {
                throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no case " + caseId);
            }
            t = new Touched(s, Outcome.empty(), false);
            touched.put(caseId, t);
        }
        return t;
    }
}
