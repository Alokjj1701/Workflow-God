package io.workflowgod.core.engine;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Everything about one running case, in one document. The engine changes it;
 * the server saves it as JSON. Submissions and audit events are also written to
 * their own append-only tables, so history never depends on this document.
 */
public class CaseState {

    public enum Status { ACTIVE, COMPLETED, REJECTED }

    public enum StepStatus { PENDING, ACTIVE, DONE, SKIPPED }

    public String id;
    public long number;
    public String appKey;
    public int appVersion;
    public String workflow;
    public String title;
    public Status status = Status.ACTIVE;
    public String startedBy;
    public Instant startedAt;
    public Instant updatedAt;
    public Map<String, StepStatus> steps = new LinkedHashMap<>();
    public List<TaskRun> runs = new ArrayList<>();
    /** The latest answer to every field in the case. */
    public Map<String, Object> answers = new LinkedHashMap<>();
    /** Steps that should start with an empty form the next time they open (reopen without keeping answers). */
    public Set<String> freshSteps = new LinkedHashSet<>();
    public int runCounter;

    public Optional<TaskRun> run(String runId) {
        return runs.stream().filter(r -> r.id.equals(runId)).findFirst();
    }

    public List<TaskRun> openRuns() {
        return runs.stream().filter(r -> r.status == TaskRun.Status.OPEN).toList();
    }

    public Optional<TaskRun> openRunFor(String stepKey) {
        return runs.stream().filter(r -> r.status == TaskRun.Status.OPEN && r.stepKey.equals(stepKey)).findFirst();
    }

    public Optional<TaskRun> lastSubmittedRunFor(String stepKey) {
        TaskRun last = null;
        for (TaskRun r : runs) {
            if (r.stepKey.equals(stepKey) && r.status == TaskRun.Status.SUBMITTED) {
                last = r;
            }
        }
        return Optional.ofNullable(last);
    }
}
