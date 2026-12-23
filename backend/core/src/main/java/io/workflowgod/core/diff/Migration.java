package io.workflowgod.core.diff;

import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.WorkflowDef;

import java.util.List;

/**
 * Decides whether a running case can move to a newer version of its app, using the differences
 * {@link AppDiff} found between the version it follows and the new one:
 * <ul>
 *   <li>small changes: every case can move;</li>
 *   <li>a big change: no case moves; they finish on the version they started with;</li>
 *   <li>changes that need care: a case moves only if it hasn't reached any step the change touches.</li>
 * </ul>
 * A case and its sub-cases move together, so the whole family is checked.
 */
public final class Migration {

    private Migration() {
    }

    /** Whether the case can move, and in plain words why not. */
    public record Verdict(boolean canMove, String reason) {
        static Verdict yes() {
            return new Verdict(true, null);
        }

        static Verdict no(String reason) {
            return new Verdict(false, reason);
        }
    }

    public static Verdict check(AppDiff.Result diff, AppDefinition to, List<CaseState> family) {
        for (AppDiff.Change c : diff.changes()) {
            if (c.kind() == AppDiff.Kind.BIG) {
                return Verdict.no("The new version has a big change, so this case finishes on its own version: " + c.sentence());
            }
        }
        for (CaseState s : family) {
            WorkflowDef w = to.workflow(s.workflow);
            if (w == null) {
                return Verdict.no("The new version has no workflow called " + s.workflow + ".");
            }
            for (AppDiff.Change c : diff.changes()) {
                if (c.kind() != AppDiff.Kind.NEEDS_CARE) {
                    continue;
                }
                for (String step : c.steps()) {
                    CaseState.StepStatus st = s.steps.get(step);
                    if (st != null && st != CaseState.StepStatus.PENDING) {
                        String where = s.parentId == null ? "This case" : "Its sub-case #" + s.number;
                        return Verdict.no(where + " has already reached \"" + title(to, step) + "\", which this change touches: " + c.sentence());
                    }
                }
            }
        }
        return Verdict.yes();
    }

    private static String title(AppDefinition app, String step) {
        if (app.task(step) != null) {
            return app.task(step).title();
        }
        WorkflowDef w = app.workflow(step);
        return w != null && w.title() != null ? w.title() : step;
    }
}
