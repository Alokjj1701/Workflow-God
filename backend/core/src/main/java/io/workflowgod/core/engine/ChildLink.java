package io.workflowgod.core.engine;

/** A parent's record of one child case started by a sub-workflow step. */
public class ChildLink {
    public String caseId;
    public long number;
    public String stepKey;
    /** The table row the child is for (0-based), or null. */
    public Integer item;
    /** Which time the step ran: a step that is sent back or reopened starts a new round of children. */
    public int round;
    public CaseState.Status status = CaseState.Status.ACTIVE;
    public String title;
}
