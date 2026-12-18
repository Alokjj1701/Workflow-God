package io.workflowgod.core.engine;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One time a task was worked. A task can have several runs after a send-back or reopen. */
public class TaskRun {

    public enum Status { OPEN, SUBMITTED, RETURNED, REJECTED, CANCELLED }

    public String id;
    public String stepKey;
    public String taskKey;
    public String assignedGroup;
    public Status status = Status.OPEN;
    /** True when this run starts with an empty form instead of the current answers. */
    public boolean fresh;
    /** Why the run was opened, when it wasn't the normal flow (sent back, reopened). */
    public String openedNote;
    public Instant openedAt;
    public Instant closedAt;
    public String closedBy;
    public String closedNote;
    public List<String> fileIds = new ArrayList<>();
}
