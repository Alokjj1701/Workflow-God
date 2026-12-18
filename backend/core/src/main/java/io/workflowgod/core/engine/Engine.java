package io.workflowgod.core.engine;

import io.workflowgod.core.expr.Condition;
import io.workflowgod.core.form.FormResolver;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.form.Values;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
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
    private final WorkflowDef workflow;
    private final FormResolver forms;
    private final Clock clock;

    public Engine(AppDefinition app, Clock clock) {
        this.app = app;
        this.workflow = app.startWorkflow();
        this.forms = new FormResolver(app);
        this.clock = clock;
    }

    public AppDefinition app() {
        return app;
    }

    // ---------------------------------------------------------------- start

    public CaseState start(String caseId, long number, int appVersion, User user, Outcome out) {
        if (!app.app().whoCanStart().isEmpty() && !user.inAny(app.app().whoCanStart())) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED,
                    user.name() + " can't start a case. Only " + String.join(", ", app.app().whoCanStart()) + " can");
        }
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

    public boolean canWork(User user, TaskRun run) {
        return user.groups().contains(run.assignedGroup);
    }

    public boolean isAdmin(User user) {
        return user.inAny(app.app().admins());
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
                    task.title() + " can only be sent back to: " + titles(button.to()));
        }
        if (button.commentRequired() && blank(comment)) {
            throw new EngineException(EngineException.Kind.INVALID, "Please say why you're sending it back", Map.of("comment", "Required"));
        }
        close(run, TaskRun.Status.RETURNED, user, comment);
        String target = app.task(targetStep).title();
        resetFrom(s, targetStep, user, out);
        open(s, targetStep, "Sent back by " + user.name() + (blank(comment) ? "" : ": " + comment), out);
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
        s.status = CaseState.Status.REJECTED;
        s.updatedAt = now();
        event(out, "case.rejected", user, user.name() + " rejected the case at " + task.title() + ".", List.of(), reason, run.id);
    }

    // ---------------------------------------------------------------- admin actions

    /** Which steps a reopen would open, so the screen can list them before an admin confirms. */
    public List<String> reopenPreview(String stepKey, ReopenMode mode) {
        List<String> list = new ArrayList<>();
        list.add(stepKey);
        if (mode == ReopenMode.FROM_HERE) {
            list.addAll(workflow.downstreamOf(stepKey));
        }
        return list;
    }

    public void reopen(CaseState s, String stepKey, ReopenMode mode, boolean keepAnswers, String reason, User user, Outcome out) {
        requireAdmin(user);
        if (blank(reason)) {
            throw new EngineException(EngineException.Kind.INVALID, "Please give a reason for reopening", Map.of("reason", "Required"));
        }
        if (workflow.step(stepKey) == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no step '" + stepKey + "'");
        }
        CaseState.StepStatus current = s.steps.get(stepKey);
        if (current == ACTIVE) {
            throw new EngineException(EngineException.Kind.CONFLICT, app.task(stepKey).title() + " is already open");
        }
        if (mode == ReopenMode.ONLY_THIS && current != DONE) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Only a finished task can be reopened on its own");
        }
        if (mode == ReopenMode.FROM_HERE && current == PENDING && s.status == CaseState.Status.ACTIVE) {
            throw new EngineException(EngineException.Kind.CONFLICT, app.task(stepKey).title() + " hasn't been reached yet");
        }
        List<String> reopened = reopenPreview(stepKey, mode);
        s.status = CaseState.Status.ACTIVE;
        if (mode == ReopenMode.FROM_HERE) {
            resetFrom(s, stepKey, user, out);
            if (!keepAnswers) {
                s.freshSteps.addAll(reopened);
            }
        } else if (!keepAnswers) {
            s.freshSteps.add(stepKey);
        }
        open(s, stepKey, "Reopened by " + user.name() + ": " + reason, out);
        String which = mode == ReopenMode.ONLY_THIS ? app.task(stepKey).title() + " only"
                : titles(reopened);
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
        boolean changed = true;
        while (changed) {
            changed = false;
            for (WorkflowDef.StepDef step : workflow.steps()) {
                if (s.steps.get(step.key()) != PENDING || !ready(s, step)) {
                    continue;
                }
                if (step.when() != null && !Condition.parse(step.when()).test(s.answers)) {
                    s.steps.put(step.key(), SKIPPED);
                    out.events().add(new AuditEvent("step.skipped", null, "System", app.task(step.task()).title() + " was skipped because its condition (" + step.when() + ") is not met.",
                            List.of(), null, null, now()));
                } else {
                    open(s, step.key(), null, out);
                }
                changed = true;
            }
        }
        boolean allFinished = s.steps.values().stream().allMatch(v -> v == DONE || v == SKIPPED);
        if (allFinished && s.status == CaseState.Status.ACTIVE) {
            s.status = CaseState.Status.COMPLETED;
            out.events().add(new AuditEvent("case.completed", null, "System", s.title + " is complete.", List.of(), null, null, now()));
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

    /** Puts a step and everything after it back to waiting, cancelling open runs among them. */
    private void resetFrom(CaseState s, String stepKey, User user, Outcome out) {
        Set<String> reset = new LinkedHashSet<>();
        reset.add(stepKey);
        reset.addAll(workflow.downstreamOf(stepKey));
        for (String key : reset) {
            s.openRunFor(key).ifPresent(r -> close(r, TaskRun.Status.CANCELLED, user, "Earlier task reopened"));
            s.steps.put(key, PENDING);
        }
    }

    private void open(CaseState s, String stepKey, String note, Outcome out) {
        WorkflowDef.StepDef step = workflow.step(stepKey);
        TaskDef task = app.task(step.task());
        TaskRun run = new TaskRun();
        run.id = s.number + "-" + (++s.runCounter);
        run.stepKey = stepKey;
        run.taskKey = task.key();
        run.assignedGroup = task.assignedGroup();
        run.openedAt = now();
        run.openedNote = note;
        run.fresh = s.freshSteps.remove(stepKey);
        s.runs.add(run);
        s.steps.put(stepKey, ACTIVE);
        s.updatedAt = now();
        out.events().add(new AuditEvent("task.opened", null, "System", task.title() + " is waiting for " + task.assignedGroup() + ".", List.of(), null, run.id, now()));
    }

    private void close(TaskRun run, TaskRun.Status status, User user, String note) {
        run.status = status;
        run.closedAt = now();
        run.closedBy = user.id();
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
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, user.name() + " isn't in " + run.assignedGroup + ", so can't work this task");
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
        g.add(run.assignedGroup);
        return g;
    }

    private void event(Outcome out, String type, User user, String summary, List<AuditEvent.Change> changes, String note, String runId) {
        out.events().add(new AuditEvent(type, user.id(), user.name(), summary, changes, blank(note) ? null : note, runId, now()));
    }

    private String titles(List<String> taskKeys) {
        List<String> names = taskKeys.stream().map(k -> app.task(k) == null ? k : app.task(k).title()).toList();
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
