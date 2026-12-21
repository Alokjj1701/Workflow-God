package io.workflowgod.core.engine;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One time a task was worked. A task can have several runs after a send-back or reopen. */
public class TaskRun {

    public enum Status { OPEN, SUBMITTED, RETURNED, REJECTED, CANCELLED }

    /** Why a run was opened. */
    public enum Reason { FLOW, RETURNED, REOPENED }

    public String id;
    public String stepKey;
    public String taskKey;
    /** The group whose queue the run is in, or null when it is assigned to one person. */
    public String assignedGroup;
    /** The one person the run is assigned to (tasks for the case starter), or null. */
    public String assignedUser;
    /** Someone from the group who took the run, so only they work it. Null while it sits in the queue. */
    public String claimedBy;
    public Status status = Status.OPEN;
    public Reason reason = Reason.FLOW;
    /** True when this run starts with an empty form instead of the current answers. */
    public boolean fresh;
    /** Why the run was opened, when it wasn't the normal flow (sent back, reopened). */
    public String openedNote;
    public Instant openedAt;
    /** When the run becomes overdue, from the task's due_in; null for no due date. */
    public Instant dueAt;
    /** When to tell the escalation group that the run is still overdue; null when there is no one to tell or it was done. */
    public Instant escalateAt;
    public Instant closedAt;
    public String closedBy;
    public String closedNote;
    public List<String> fileIds = new ArrayList<>();
}
