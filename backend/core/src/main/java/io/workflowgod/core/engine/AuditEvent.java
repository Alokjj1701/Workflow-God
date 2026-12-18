package io.workflowgod.core.engine;

import java.time.Instant;
import java.util.List;

/**
 * One line of the audit trail. {@code summary} is a plain sentence; {@code changes} lists answers
 * that changed. When the trail is shown, changes to fields the reader can't see are left out.
 */
public record AuditEvent(
        String type,
        String actorId,
        String actorName,
        String summary,
        List<Change> changes,
        String note,
        String runId,
        Instant at) {

    public record Change(String field, String label, String from, String to) {
        public String sentence() {
            return "empty".equals(from) ? label + " set to " + to : label + " changed from " + from + " to " + to;
        }
    }
}
