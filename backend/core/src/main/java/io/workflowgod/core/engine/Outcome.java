package io.workflowgod.core.engine;

import java.util.ArrayList;
import java.util.List;

/** What an action produced, for the server to store next to the updated case. */
public record Outcome(List<AuditEvent> events, List<Submission> submissions) {
    public static Outcome empty() {
        return new Outcome(new ArrayList<>(), new ArrayList<>());
    }
}
