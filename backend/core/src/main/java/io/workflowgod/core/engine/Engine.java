package io.workflowgod.core.engine;

import io.workflowgod.core.expr.Condition;
import io.workflowgod.core.form.FormResolver;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.form.Values;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.Assignment;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.workflowgod.core.engine.CaseState.StepStatus.ACTIVE;
import static io.workflowgod.core.engine.CaseState.StepStatus.DONE;
import static io.workflowgod.core.engine.CaseState.StepStatus.PENDING;
import static io.workflowgod.core.engine.CaseState.StepStatus.SKIPPED;

/**
 * The workflow engine. Plain Java with no database, so the same code runs in the server,
 * in saved test cases and in the command line tool.
 *
 * <p>The rules are short: a step opens when every step it comes after is done or skipped.
 * A step with a {@code when} condition that is false is skipped. The case is complete when
 * every step is done or skipped. Going back (send back, reopen) puts steps back to waiting
 * and opens a new run, so earlier runs and answers always stay in history.
 *
 * <p>Every method changes the given case and returns the audit events and submissions to store.
 */
public final class Engine {

    public enum ReopenMode { FROM_HERE, ONLY_THIS }

    private final AppDefinition app;
    private final FormResolver forms;
    private final Clock clock;

    public Engine(AppDefinition app, Clock clock) {
        this.app = app;
        this.forms = new FormResolver(app);
        this.clock = clock;
    }

    /** The workflow a case follows: the app's start workflow, or a sub-workflow for a child case. */
    public WorkflowDef workflow(CaseState s) {
        WorkflowDef w = s.workflow == null ? null : app.workflow(s.workflow);
        return w == null ? app.startWorkflow() : w;
    }

    public AppDefinition app() {
        return app;
    }

    // ---------------------------------------------------------------- moving to a new version

    /**
     * Moves a running case to this engine's version of the app. Check first with
     * {@link io.workflowgod.core.diff.Migration#check}; this only does the move: steps the new version
     * adds start out waiting, and the history says who moved it and from which version.
     */
    public void moveTo(CaseState s, int version, User admin, Outcome out) {
        requireAdmin(admin);
        if (s.appVersion == version) {
            return;
        }
        WorkflowDef w = s.workflow == null ? app.startWorkflow() : app.workflow(s.workflow);
        if (w == null) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Version " + version + " has no workflow called " + s.workflow);
        }
        for (WorkflowDef.StepDef step : w.steps()) {
            s.steps.putIfAbsent(step.key(), PENDING);
        }
        int from = s.appVersion;
        s.appVersion = version;
        event(out, "case.moved", admin, admin.name() + " moved " + s.title + " from design version " + from + " to version " + version + ".",
                List.of(), null, null);
        if (s.status == CaseState.Status.ACTIVE) {
            advance(s, out);
        }
    }

    // ---------------------------------------------------------------- start

    public CaseState start(String caseId, long number, int appVersion, User user, Outcome out) {
        if (!app.app().whoCanStart().isEmpty() && !user.inAny(app.app().whoCanStart())) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED,
                    user.name() + " can't start a case. Only " + String.join(", ", app.app().whoCanStart()) + " can");
        }
        WorkflowDef workflow = app.startWorkflow();
        CaseState s = new CaseState();
        s.id = caseId;
        s.number = number;
        s.appKey = app.app().key();
        s.appVersion = appVersion;
        s.workflow = workflow.key();
        s.title = app.app().name() + " " + number;
        s.startedBy = user.id();
        s.startedAt = now();
        s.updatedAt = s.startedAt;
        for (WorkflowDef.StepDef step : workflow.steps()) {
            s.steps.put(step.key(), PENDING);
        }
        event(out, "case.started", user, user.name() + " started " + s.title + ".", List.of(), null, null);
        advance(s, out);
        return s;
    }

    /**
     * Starts a child case for a sub-workflow step of {@code parent}. Called by {@link CaseFlow}
     * for each {@link ChildRequest}; the child follows the same app version as its parent.
     */
    public CaseState startChild(String caseId, long number, CaseState parent, ChildRequest req, Outcome out) {
        WorkflowDef workflow = app.workflow(req.workflow());
        CaseState s = new CaseState();
        s.id = caseId;
        s.number = number;
        s.appKey = parent.appKey;
        s.appVersion = parent.appVersion;
        s.workflow = workflow.key();
        s.parentId = parent.id;
        s.parentStep = req.stepKey();
        s.item = req.item();
        s.title = childTitle(workflow, req, parent);
        s.startedBy = parent.startedBy;
        s.startedAt = now();
        s.updatedAt = s.startedAt;
        s.answers.putAll(req.answers());
        for (WorkflowDef.StepDef step : workflow.steps()) {
            s.steps.put(step.key(), PENDING);
        }
        system(out, "case.started", s.title + " was started as part of " + parent.title + ".", null);
        advance(s, out);
        return s;
    }

    private String childTitle(WorkflowDef workflow, ChildRequest req, CaseState parent) {
        String name = workflow.title() == null ? workflow.key() : workflow.title();
        return name + (req.item() == null ? "" : " " + (req.item() + 1)) + " · " + parent.title;
    }

    /** Records a child case that CaseFlow started for one of this case's sub-workflow steps. */
    public void linkChild(CaseState parent, ChildRequest req, CaseState child) {
        ChildLink link = new ChildLink();
        link.caseId = child.id;
        link.number = child.number;
        link.stepKey = req.stepKey();
        link.item = req.item();
        link.round = req.round();
        link.title = child.title;
        link.status = child.status;
        parent.children.add(link);
    }

    /**
     * A child case finished. Its answers to the table's columns are copied back into its row, and
     * when every child of the step has finished the step is done and the flow moves on. A rejected
     * child rejects this case when the step says {@code on_child_reject: reject_case}.
     */
    public void childFinished(CaseState parent, CaseState child, Outcome out) {
        ChildLink link = parent.child(child.id).orElse(null);
        if (link == null || link.status != CaseState.Status.ACTIVE) {
            return;
        }
        link.status = child.status;
        link.title = child.title;
        parent.updatedAt = now();
        WorkflowDef.StepDef step = workflow(parent).step(link.stepKey);
        boolean current = link.round == parent.rounds.getOrDefault(link.stepKey, 0);
        if (step == null || !current || parent.finished() || parent.steps.get(link.stepKey) != ACTIVE) {
            return;
        }
        String verb = switch (child.status) {
            case COMPLETED -> "was completed";
            case REJECTED -> "was rejected";
            default -> "was cancelled";
        };
        if (child.status == CaseState.Status.COMPLETED && step.forEach() != null && link.item != null) {
            copyBack(parent, step, link.item, child, out);
        }
        system(out, "child.finished", child.title + " " + verb + ".", null);
        if (child.status == CaseState.Status.REJECTED && step.rejectsCase()) {
            for (TaskRun r : parent.openRuns()) {
                close(r, TaskRun.Status.CANCELLED, null, "Case rejected");
            }
            cancelChildren(parent, parent.children, out);
            parent.status = CaseState.Status.REJECTED;
            out.finished(CaseState.Status.REJECTED);
            system(out, "case.rejected", parent.title + " was rejected because " + child.title + " was rejected.", null);
            return;
        }
        boolean allDone = parent.currentChildren(link.stepKey).stream().allMatch(c -> c.status != CaseState.Status.ACTIVE);
        if (allDone) {
            parent.steps.put(link.stepKey, DONE);
            system(out, "step.done", stepTitle(parent, link.stepKey) + " is finished: every child case is done.", null);
            advance(parent, out);
        }
    }

    /** A finished child case was reopened: its parent waits for it again. */
    public void childReopened(CaseState parent, CaseState child) {
        parent.child(child.id).ifPresent(l -> l.status = CaseState.Status.ACTIVE);
    }

    private void copyBack(CaseState parent, WorkflowDef.StepDef step, int item, CaseState child, Outcome out) {
        FieldDef table = app.field(step.forEach());
        Object raw = parent.answers.get(step.forEach());
        if (table == null || !(raw instanceof List<?> rows) || item >= rows.size()) {
            return;
        }
        List<Object> copy = new ArrayList<>();
        for (Object r : rows) {
            copy.add(r instanceof Map<?, ?> m ? new LinkedHashMap<>(m) : r);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> row = (Map<String, Object>) copy.get(item);
        boolean changed = false;
        for (String col : table.allColumns()) {
            if (child.answers.containsKey(col) && !Values.same(row.get(col), child.answers.get(col))) {
                row.put(col, child.answers.get(col));
                changed = true;
            }
        }
        if (changed) {
            parent.answers.put(step.forEach(), copy);
        }
    }

    /** Cancels a case and its unfinished children, for example when its parent was sent back or rejected. */
    public void cancel(CaseState s, String reason, Outcome out) {
        if (s.finished()) {
            return;
        }
        for (TaskRun r : s.openRuns()) {
            close(r, TaskRun.Status.CANCELLED, null, reason);
        }
        cancelChildren(s, s.children, out);
        s.status = CaseState.Status.CANCELLED;
        s.updatedAt = now();
        out.finished(CaseState.Status.CANCELLED);
        system(out, "case.cancelled", s.title + " was cancelled: " + reason + ".", null);
    }

    private void cancelChildren(CaseState s, List<ChildLink> links, Outcome out) {
        for (ChildLink c : links) {
            if (c.status == CaseState.Status.ACTIVE) {
                c.status = CaseState.Status.CANCELLED;
                out.cancels().add(c.caseId);
            }
        }
    }

    // ---------------------------------------------------------------- working a task

    /** The form for an open or finished run, as this person sees it, optionally with unsaved answers applied. */
    public ResolvedForm form(CaseState s, TaskRun run, User user, Map<String, Object> draft) {
        TaskDef task = app.task(run.taskKey);
        Map<String, Object> values = startingValues(s, run);
        if (draft != null && run.status == TaskRun.Status.OPEN) {
            FormResolver.Checked typed = forms.check(task, values, draft, groupsFor(user, run), true);
            values.putAll(typed.answers());
        }
        boolean canEdit = run.status == TaskRun.Status.OPEN && canWork(user, run);
        return forms.resolve(task, values, user.groups(), canEdit);
    }

    /** The form of a submitted run, editable, for an admin changing answers without reopening. */
    public ResolvedForm editForm(CaseState s, TaskRun run, User user) {
        requireAdmin(user);
        return forms.resolve(app.task(run.taskKey), new HashMap<>(s.answers), groupsFor(user, run), run.status == TaskRun.Status.SUBMITTED);
    }

    private Map<String, Object> startingValues(CaseState s, TaskRun run) {
        Map<String, Object> values = new HashMap<>(s.answers);
        if (run.fresh && run.status == TaskRun.Status.OPEN) {
            app.fieldsFilledBy(app.task(run.taskKey)).forEach(values::remove);
        }
        return values;
    }

    /** Whether this person may work an open run: it is theirs, or it is in their group's queue and nobody else took it. */
    public boolean canWork(User user, TaskRun run) {
        if (user.id().equals(run.claimedBy)) {
            return true;
        }
        if (run.assignedUser != null) {
            return run.assignedUser.equals(user.id());
        }
        return run.claimedBy == null && inQueue(user, run);
    }

    /** Whether the run sits in a queue this person can see, whoever took it. */
    public boolean inQueue(User user, TaskRun run) {
        return run.assignedGroup != null ? user.groups().contains(run.assignedGroup) : user.id().equals(run.assignedUser);
    }

    public boolean isAdmin(User user) {
        return user.admin() || user.inAny(app.app().admins());
    }

    // ---------------------------------------------------------------- claiming

    /** Takes a run from the group's queue, so nobody else in the group works on it at the same time. */
    public void claim(CaseState s, String runId, User user, Outcome out) {
        TaskRun run = s.run(runId).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no task run " + runId));
        if (run.status != TaskRun.Status.OPEN) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This task is no longer open");
        }
        if (user.id().equals(run.claimedBy)) {
            return;
        }
        if (run.assignedGroup == null || !user.groups().contains(run.assignedGroup)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, user.name() + " isn't in the group this task is for");
        }
        if (run.claimedBy != null) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Someone else took this task first");
        }
        run.claimedBy = user.id();
        s.updatedAt = now();
        event(out, "task.claimed", user, user.name() + " took " + app.task(run.taskKey).title() + ".", List.of(), null, run.id);
    }

    /** Puts a taken run back in the group's queue. The person who took it, or an admin, can do this. */
    public void release(CaseState s, String runId, User user, Outcome out) {
        TaskRun run = s.run(runId).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no task run " + runId));
        if (run.status != TaskRun.Status.OPEN || run.claimedBy == null) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This task isn't taken by anyone");
        }
        if (!user.id().equals(run.claimedBy) && !isAdmin(user)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only the person who took this task, or an admin, can put it back");
        }
        run.claimedBy = null;
        s.updatedAt = now();
        event(out, "task.released", user, user.name() + " put " + app.task(run.taskKey).title() + " back in the queue for " + run.assignedGroup + ".",
                List.of(), null, run.id);
    }

    /** An admin gives an open run to one person, who may be outside the group (cover for absence). */
    public void assign(CaseState s, String runId, User to, User admin, String note, Outcome out) {
        requireAdmin(admin);
        TaskRun run = s.run(runId).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no task run " + runId));
        if (run.status != TaskRun.Status.OPEN) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This task is no longer open");
        }
        if (run.assignedUser != null) {
            run.assignedUser = to.id();
        }
        run.claimedBy = to.id();
        s.updatedAt = now();
        event(out, "task.assigned", admin, admin.name() + " gave " + app.task(run.taskKey).title() + " to " + to.name() + ".", List.of(), note, run.id);
    }

    /**
     * Records that an open run stayed overdue and its escalation group was told. Not a person's action:
     * the server calls it when {@code escalateAt} passes. Does nothing for a closed or already escalated run.
     */
    public boolean escalate(CaseState s, String runId, Outcome out) {
        TaskRun run = s.run(runId).orElse(null);
        if (run == null || run.status != TaskRun.Status.OPEN || run.escalateAt == null) {
            return false;
        }
        TaskDef task = app.task(run.taskKey);
        run.escalateAt = null;
        s.updatedAt = now();
        String who = task.escalate() == null ? "an admin" : task.escalate().label();
        system(out, "task.escalated", task.title() + " is still open after its due time, so " + who + " was told.", run.id);
        return true;
    }

    /**
     * Gives an open task to someone else because the person it was with is away. Not an admin action:
     * the server calls it for out-of-office periods people set themselves. {@code justOpened} tasks are
     * re-addressed quietly (the "task opened" notice then goes to the new person); others are recorded as
     * given to them, which sends them a notice.
     */
    public void handOver(CaseState s, String runId, String toId, String toName, String why, boolean justOpened, Outcome out) {
        TaskRun run = s.run(runId).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no task run " + runId));
        if (run.status != TaskRun.Status.OPEN) {
            return;
        }
        if (run.assignedUser != null) {
            run.assignedUser = toId;
        }
        if (justOpened) {
            if (run.assignedUser == null) {
                run.claimedBy = toId;
            }
        } else {
            run.claimedBy = toId;
        }
        s.updatedAt = now();
        out.events().add(new AuditEvent(justOpened ? "task.handed_over" : "task.assigned", null, "System",
                app.task(run.taskKey).title() + " went to " + toName + " because " + why + ".", List.of(), null, run.id, now()));
    }

    public void submit(CaseState s, String runId, Map<String, Object> answers, User user, Outcome out) {
        TaskRun run = openRun(s, runId, user);
        TaskDef task = app.task(run.taskKey);
        Map<String, Object> base = startingValues(s, run);
        FormResolver.Checked checked = forms.check(task, base, answers == null ? Map.of() : answers, groupsFor(user, run));
        if (!checked.ok()) {
            throw new EngineException(EngineException.Kind.INVALID,
                    "Some answers need fixing: " + String.join("; ", checked.errors().values()), checked.errors());
        }
        List<AuditEvent.Change> changes = applyAnswers(s, checked.answers());
        close(run, TaskRun.Status.SUBMITTED, user, null);
        s.steps.put(run.stepKey, DONE);
        out.submissions().add(new Submission(run.id, run.stepKey, Submission.Kind.SUBMIT, user.id(), checked.answers(), null, now()));
        event(out, "task.submitted", user, user.name() + " submitted " + task.title() + ".", changes, null, run.id);
        refreshTitle(s);
        advance(s, out);
    }

    public void sendBack(CaseState s, String runId, String targetStep, String comment, User user, Outcome out) {
        TaskRun run = openRun(s, runId, user);
        TaskDef task = app.task(run.taskKey);
        TaskDef.ReturnButton button = task.buttons().returnButton();
        if (button == null) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, task.title() + " can't be sent back");
        }
        if (!button.to().contains(targetStep)) {
            throw new EngineException(EngineException.Kind.INVALID,
                    task.title() + " can only be sent back to: " + titles(s, button.to()));
        }
        if (button.commentRequired() && blank(comment)) {
            throw new EngineException(EngineException.Kind.INVALID, "Please say why you're sending it back", Map.of("comment", "Required"));
        }
        close(run, TaskRun.Status.RETURNED, user, comment);
        String target = app.task(targetStep).title();
        resetFrom(s, targetStep, user, out);
        open(s, targetStep, "Sent back by " + user.name() + (blank(comment) ? "" : ": " + comment), TaskRun.Reason.RETURNED, out);
        event(out, "task.returned", user, user.name() + " sent the case back from " + task.title() + " to " + target + ".", List.of(), comment, run.id);
    }

    public void reject(CaseState s, String runId, String reason, User user, Outcome out) {
        TaskRun run = openRun(s, runId, user);
        TaskDef task = app.task(run.taskKey);
        TaskDef.RejectButton button = task.buttons().rejectButton();
        if (button == null) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, task.title() + " can't reject the case");
        }
        if (button.reasonRequired() && blank(reason)) {
            throw new EngineException(EngineException.Kind.INVALID, "Please give a reason", Map.of("reason", "Required"));
        }
        close(run, TaskRun.Status.REJECTED, user, reason);
        s.steps.put(run.stepKey, PENDING);
        for (TaskRun r : s.openRuns()) {
            close(r, TaskRun.Status.CANCELLED, user, "Case rejected");
            s.steps.put(r.stepKey, PENDING);
        }
        cancelChildren(s, s.children, out);
        s.status = CaseState.Status.REJECTED;
        s.updatedAt = now();
        out.finished(CaseState.Status.REJECTED);
        event(out, "case.rejected", user, user.name() + " rejected the case at " + task.title() + ".", List.of(), reason, run.id);
    }

    // ---------------------------------------------------------------- admin actions

    /** Which steps a reopen would open, so the screen can list them before an admin confirms. */
    public List<String> reopenPreview(CaseState s, String stepKey, ReopenMode mode) {
        List<String> list = new ArrayList<>();
        list.add(stepKey);
        if (mode == ReopenMode.FROM_HERE) {
            list.addAll(workflow(s).downstreamOf(stepKey));
        }
        return list;
    }

    public void reopen(CaseState s, String stepKey, ReopenMode mode, boolean keepAnswers, String reason, User user, Outcome out) {
        requireAdmin(user);
        if (blank(reason)) {
            throw new EngineException(EngineException.Kind.INVALID, "Please give a reason for reopening", Map.of("reason", "Required"));
        }
        WorkflowDef.StepDef stepDef = workflow(s).step(stepKey);
        if (stepDef == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no step '" + stepKey + "'");
        }
        if (s.status == CaseState.Status.CANCELLED) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This case was cancelled, so it can't be reopened");
        }
        if (stepDef.isSubflow()) {
            mode = ReopenMode.FROM_HERE;
        }
        CaseState.StepStatus current = s.steps.get(stepKey);
        if (current == ACTIVE) {
            throw new EngineException(EngineException.Kind.CONFLICT, stepTitle(s, stepKey) + " is already open");
        }
        if (mode == ReopenMode.ONLY_THIS && current != DONE) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Only a finished task can be reopened on its own");
        }
        if (mode == ReopenMode.FROM_HERE && current == PENDING && s.status == CaseState.Status.ACTIVE) {
            throw new EngineException(EngineException.Kind.CONFLICT, stepTitle(s, stepKey) + " hasn't been reached yet");
        }
        List<String> reopened = reopenPreview(s, stepKey, mode);
        if (s.finished()) {
            out.reopenedAfterFinish(true);
        }
        s.status = CaseState.Status.ACTIVE;
        if (mode == ReopenMode.FROM_HERE) {
            resetFrom(s, stepKey, user, out);
            if (!keepAnswers) {
                s.freshSteps.addAll(reopened);
            }
        } else if (!keepAnswers) {
            s.freshSteps.add(stepKey);
        }
        open(s, stepKey, "Reopened by " + user.name() + ": " + reason, TaskRun.Reason.REOPENED, out);
        String which = mode == ReopenMode.ONLY_THIS ? stepTitle(s, stepKey) + " only"
                : titles(s, reopened);
        event(out, "case.reopened", user, user.name() + " reopened " + which + ", " + (keepAnswers ? "keeping earlier answers" : "starting fresh") + ".",
                List.of(), reason, null);
    }

    /** Changes answers on a finished task without moving the flow. */
    public void edit(CaseState s, String runId, Map<String, Object> answers, String reason, User user, Outcome out) {
        TaskRun run = s.run(runId).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no task run " + runId));
        requireAdmin(user);
        if (run.status != TaskRun.Status.SUBMITTED) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Only a submitted task can be edited. Open tasks are changed by submitting them");
        }
        if (blank(reason)) {
            throw new EngineException(EngineException.Kind.INVALID, "Please give a reason for the edit", Map.of("reason", "Required"));
        }
        TaskDef task = app.task(run.taskKey);
        FormResolver.Checked checked = forms.check(task, s.answers, answers == null ? Map.of() : answers, groupsFor(user, run), true);
        if (!checked.ok()) {
            throw new EngineException(EngineException.Kind.INVALID,
                    "Some answers need fixing: " + String.join("; ", checked.errors().values()), checked.errors());
        }
        List<AuditEvent.Change> changes = applyAnswers(s, checked.answers());
        if (changes.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "Nothing changed");
        }
        s.updatedAt = now();
        out.submissions().add(new Submission(run.id, run.stepKey, Submission.Kind.EDIT, user.id(), checked.answers(), reason, now()));
        event(out, "answers.edited", user, user.name() + " edited answers on " + task.title() + " without reopening it.", changes, reason, run.id);
        refreshTitle(s);
    }

    /** Records a file attached to an open run. The file itself is stored by the caller. */
    public void attach(CaseState s, String runId, String fileId, String fileName, User user, Outcome out) {
        TaskRun run = openRun(s, runId, user);
        TaskDef task = app.task(run.taskKey);
        if (!task.attachments().allowed()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, task.title() + " doesn't take attachments");
        }
        if (run.fileIds.size() >= task.attachments().maxFiles()) {
            throw new EngineException(EngineException.Kind.INVALID, task.title() + " takes at most " + task.attachments().maxFiles() + " files");
        }
        run.fileIds.add(fileId);
        s.updatedAt = now();
        event(out, "file.attached", user, user.name() + " attached " + fileName + " to " + task.title() + ".", List.of(), null, run.id);
    }

    // ---------------------------------------------------------------- the flow itself

    /** Opens every step whose earlier steps are finished, skips steps whose condition is false, and completes the case. */
    void advance(CaseState s, Outcome out) {
        WorkflowDef workflow = workflow(s);
        boolean changed = true;
        while (changed && s.status == CaseState.Status.ACTIVE) {
            changed = false;
            for (WorkflowDef.StepDef step : workflow.steps()) {
                if (s.steps.get(step.key()) != PENDING || !ready(s, step)) {
                    continue;
                }
                if (step.when() != null && !Condition.parse(step.when()).test(s.answers)) {
                    s.steps.put(step.key(), SKIPPED);
                    system(out, "step.skipped", stepTitle(s, step.key()) + " was skipped because its condition (" + step.when() + ") is not met.", null);
                } else {
                    open(s, step.key(), null, TaskRun.Reason.FLOW, out);
                }
                changed = true;
            }
        }
        boolean allFinished = s.steps.values().stream().allMatch(v -> v == DONE || v == SKIPPED);
        if (allFinished && s.status == CaseState.Status.ACTIVE) {
            s.status = CaseState.Status.COMPLETED;
            out.finished(CaseState.Status.COMPLETED);
            system(out, "case.completed", s.title + " is complete.", null);
        }
        s.updatedAt = now();
    }

    private boolean ready(CaseState s, WorkflowDef.StepDef step) {
        for (String a : step.after()) {
            CaseState.StepStatus st = s.steps.get(a);
            if (st != DONE && st != SKIPPED) {
                return false;
            }
        }
        return true;
    }

    /** Puts a step and everything after it back to waiting, cancelling open runs and unfinished child cases among them. */
    private void resetFrom(CaseState s, String stepKey, User user, Outcome out) {
        Set<String> reset = new LinkedHashSet<>();
        reset.add(stepKey);
        reset.addAll(workflow(s).downstreamOf(stepKey));
        for (String key : reset) {
            s.openRunFor(key).ifPresent(r -> close(r, TaskRun.Status.CANCELLED, user, "Earlier task reopened"));
            cancelChildren(s, s.currentChildren(key), out);
            s.steps.put(key, PENDING);
        }
    }

    private void open(CaseState s, String stepKey, String note, TaskRun.Reason reason, Outcome out) {
        WorkflowDef.StepDef step = workflow(s).step(stepKey);
        if (step.isSubflow()) {
            openSubflow(s, step, out);
            return;
        }
        TaskDef task = app.task(step.task());
        TaskRun run = new TaskRun();
        run.id = s.number + "-" + (++s.runCounter);
        run.stepKey = stepKey;
        run.taskKey = task.key();
        run.reason = reason;
        run.openedAt = now();
        run.openedNote = note;
        run.fresh = s.freshSteps.remove(stepKey);
        if (task.dueIn() != null) {
            var wh = app.app().workingHours();
            run.dueAt = wh == null ? run.openedAt.plus(Durations.parse(task.dueIn()))
                    : wh.add(run.openedAt, Durations.working(task.dueIn(), wh));
            if (task.escalate() != null && task.escalate().after() != null) {
                run.escalateAt = wh == null ? run.dueAt.plus(Durations.parse(task.escalate().after()))
                        : wh.add(run.dueAt, Durations.working(task.escalate().after(), wh));
            }
        }
        String waitingFor;
        Assignment a = task.assignment();
        if (a.kind() == Assignment.Kind.STARTER) {
            run.assignedUser = s.startedBy;
            waitingFor = "the person who started the case";
        } else {
            String group = a.resolve(s.answers);
            if (group == null || !app.groups().containsKey(group)) {
                String fallback = task.fallbackGroup() != null ? task.fallbackGroup()
                        : app.app().admins().isEmpty() ? a.groupTemplate() : app.app().admins().get(0);
                run.openedNote = (note == null ? "" : note + ". ") + "Sent to " + fallback + " because "
                        + (group == null ? "the answer that picks the group is empty" : "there is no group " + group);
                group = fallback;
            }
            run.assignedGroup = group;
            waitingFor = group;
        }
        s.runs.add(run);
        s.steps.put(stepKey, ACTIVE);
        s.updatedAt = now();
        system(out, "task.opened", task.title() + " is waiting for " + waitingFor + ".", run.id);
    }

    /** Starts the children of a sub-workflow step: one per table row, or one. A table with no rows finishes the step at once. */
    private void openSubflow(CaseState s, WorkflowDef.StepDef step, Outcome out) {
        int round = s.rounds.merge(step.key(), 1, Integer::sum);
        WorkflowDef sub = app.workflow(step.subflow());
        String name = sub.title() == null ? sub.key() : sub.title();
        Map<String, Object> base = new LinkedHashMap<>(s.answers);
        if (step.forEach() == null) {
            s.steps.put(step.key(), ACTIVE);
            out.children().add(new ChildRequest(s.id, step.key(), sub.key(), null, round, base));
            system(out, "subflow.started", name + " started.", null);
            return;
        }
        base.remove(step.forEach());
        Object raw = s.answers.get(step.forEach());
        List<?> rows = raw instanceof List<?> l ? l : List.of();
        FieldDef table = app.field(step.forEach());
        String tableLabel = table == null ? step.forEach() : table.label();
        if (rows.isEmpty()) {
            s.steps.put(step.key(), DONE);
            system(out, "step.done", name + " had nothing to do because " + tableLabel + " has no rows.", null);
            return;
        }
        s.steps.put(step.key(), ACTIVE);
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> answers = new LinkedHashMap<>(base);
            if (rows.get(i) instanceof Map<?, ?> row) {
                row.forEach((k, v) -> answers.put(String.valueOf(k), v));
            }
            out.children().add(new ChildRequest(s.id, step.key(), sub.key(), i, round, answers));
        }
        system(out, "subflow.started", name + " started for each of the " + rows.size() + " rows of " + tableLabel + ".", null);
    }

    private void close(TaskRun run, TaskRun.Status status, User user, String note) {
        run.status = status;
        run.closedAt = now();
        run.closedBy = user == null ? null : user.id();
        run.closedNote = note;
    }

    private List<AuditEvent.Change> applyAnswers(CaseState s, Map<String, Object> answers) {
        List<AuditEvent.Change> changes = new ArrayList<>();
        for (Map.Entry<String, Object> e : answers.entrySet()) {
            Object before = s.answers.get(e.getKey());
            if (!Values.same(before, e.getValue())) {
                FieldDef f = app.field(e.getKey());
                changes.add(new AuditEvent.Change(e.getKey(), f.label(), Values.display(f, before), Values.display(f, e.getValue())));
            }
            s.answers.put(e.getKey(), e.getValue());
        }
        return changes;
    }

    private void refreshTitle(CaseState s) {
        String template = app.app().caseTitle();
        if (template == null) {
            return;
        }
        Matcher m = Pattern.compile("\\{([a-z][a-z0-9_]*)}").matcher(template);
        StringBuilder sb = new StringBuilder();
        boolean missing = false;
        while (m.find()) {
            Object v = s.answers.get(m.group(1));
            missing |= v == null;
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : v.toString()));
        }
        m.appendTail(sb);
        if (!missing) {
            s.title = sb.toString();
        }
    }

    private TaskRun openRun(CaseState s, String runId, User user) {
        TaskRun run = s.run(runId).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no task run " + runId));
        if (run.status != TaskRun.Status.OPEN) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This task is no longer open");
        }
        if (!canWork(user, run)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, run.claimedBy != null && !run.claimedBy.equals(user.id())
                    ? "Someone else has taken this task"
                    : user.name() + " isn't in " + (run.assignedGroup == null ? "the right group" : run.assignedGroup) + ", so can't work this task");
        }
        return run;
    }

    private void requireAdmin(User user) {
        if (!isAdmin(user)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only " + String.join(", ", app.app().admins()) + " can do this");
        }
    }

    /** An admin editing a task sees its form as the task's own group would. */
    private Set<String> groupsFor(User user, TaskRun run) {
        Set<String> g = new LinkedHashSet<>(user.groups());
        if (run.assignedGroup != null) {
            g.add(run.assignedGroup);
        }
        return g;
    }

    private void event(Outcome out, String type, User user, String summary, List<AuditEvent.Change> changes, String note, String runId) {
        out.events().add(new AuditEvent(type, user.id(), user.name(), summary, changes, blank(note) ? null : note, runId, now()));
    }

    private void system(Outcome out, String type, String summary, String runId) {
        out.events().add(new AuditEvent(type, null, "System", summary, List.of(), null, runId, now()));
    }

    /** A step's name: its task's title, or the sub-workflow's title. */
    public String stepTitle(CaseState s, String stepKey) {
        WorkflowDef.StepDef st = workflow(s).step(stepKey);
        if (st != null && st.isSubflow()) {
            WorkflowDef w = app.workflow(st.subflow());
            return w == null || w.title() == null ? stepKey : w.title();
        }
        TaskDef t = app.task(stepKey);
        return t == null ? stepKey : t.title();
    }

    private String titles(CaseState s, List<String> stepKeys) {
        List<String> names = stepKeys.stream().map(k -> stepTitle(s, k)).toList();
        if (names.size() <= 1) {
            return String.join("", names);
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private Instant now() {
        return clock.instant();
    }
}
