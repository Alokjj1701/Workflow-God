package io.workflowgod.core.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * What an action produced, for the caller to store next to the updated case: audit events and
 * answer snapshots, plus work for {@link CaseFlow}: child cases to start, child cases to cancel,
 * and whether this case just finished (so its parent can move on).
 */
public final class Outcome {

    private final List<AuditEvent> events = new ArrayList<>();
    private final List<Submission> submissions = new ArrayList<>();
    private final List<ChildRequest> children = new ArrayList<>();
    private final List<String> cancels = new ArrayList<>();
    private CaseState.Status finished;
    private boolean reopenedAfterFinish;

    public static Outcome empty() {
        return new Outcome();
    }

    public List<AuditEvent> events() {
        return events;
    }

    public List<Submission> submissions() {
        return submissions;
    }

    /** Child cases the engine asked for. CaseFlow starts them and empties this list. */
    public List<ChildRequest> children() {
        return children;
    }

    /** Ids of child cases to cancel. CaseFlow cancels them and empties this list. */
    public List<String> cancels() {
        return cancels;
    }

    /** Set when the case became completed, rejected or cancelled during this action. */
    public CaseState.Status finished() {
        return finished;
    }

    void finished(CaseState.Status status) {
        this.finished = status;
    }

    public void clearFinished() {
        this.finished = null;
    }

    /** True when a finished case was reopened during this action. */
    public boolean reopenedAfterFinish() {
        return reopenedAfterFinish;
    }

    void reopenedAfterFinish(boolean v) {
        this.reopenedAfterFinish = v;
    }

    public void clearReopened() {
        this.reopenedAfterFinish = false;
    }
}
