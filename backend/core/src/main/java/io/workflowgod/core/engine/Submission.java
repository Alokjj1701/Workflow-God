package io.workflowgod.core.engine;

import java.time.Instant;
import java.util.Map;

/** A saved snapshot of the answers from one task run. Never changed after it's written. */
public record Submission(
        String runId,
        String stepKey,
        Kind kind,
        String actorId,
        Map<String, Object> answers,
        String note,
        Instant at) {

    public enum Kind { SUBMIT, EDIT }
}
