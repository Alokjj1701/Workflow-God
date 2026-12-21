package io.workflowgod.core.diff;

import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.FormSection;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Compares two versions of an app and describes each difference in a plain sentence,
 * sorted into three kinds that say what to do with running cases:
 * small (move them all), needs care (move cases that haven't reached the change),
 * big (new cases only).
 */
public final class AppDiff {

    public enum Kind {
        SMALL("Small: running cases can move to the new version straight away"),
        NEEDS_CARE("Needs care: move cases that haven't reached the changed part; leave the rest"),
        BIG("Big: new cases only; running cases finish on the old version");

        public final String advice;

        Kind(String advice) {
            this.advice = advice;
        }
    }

    /**
     * One difference. {@code steps} names the steps (task keys, or sub-workflow keys) a case must not
     * have reached yet for this change to be safe for it; it only matters for {@link Kind#NEEDS_CARE}.
     */
    public record Change(Kind kind, String sentence, Set<String> steps) {
        public Change(Kind kind, String sentence) {
            this(kind, sentence, Set.of());
        }
    }

    public record Result(List<Change> changes) {
        public Kind overall() {
            return changes.stream().map(Change::kind).max(Comparator.naturalOrder()).orElse(Kind.SMALL);
        }

        public boolean isEmpty() {
            return changes.isEmpty();
        }
    }

    private final AppDefinition before;
    private final AppDefinition after;
    private final List<Change> changes = new ArrayList<>();

    private AppDiff(AppDefinition before, AppDefinition after) {
        this.before = before;
        this.after = after;
    }

    public static Result compare(AppDefinition before, AppDefinition after) {
        AppDiff d = new AppDiff(before, after);
        d.app();
        d.groups();
        d.fields();
        d.tasks();
        d.workflows();
        return new Result(d.changes);
    }

    private void app() {
        if (!Objects.equals(before.app().name(), after.app().name())) {
            add(Kind.SMALL, "The app is renamed from \"" + before.app().name() + "\" to \"" + after.app().name() + "\".");
        }
        if (!Objects.equals(before.app().whoCanStart(), after.app().whoCanStart())) {
            add(Kind.SMALL, "Who can start a case changes to " + String.join(", ", after.app().whoCanStart()) + ".");
        }
        if (!Objects.equals(before.app().workingHours(), after.app().workingHours())) {
            add(Kind.SMALL, after.app().workingHours() == null ? "Due times count calendar time again."
                    : "Due times count working time: " + after.app().workingHours().words() + ". Tasks already open keep their due time.");
        }
        if (!Objects.equals(before.app().admins(), after.app().admins())) {
            add(Kind.SMALL, "Admin groups change to " + String.join(", ", after.app().admins()) + ".");
        }
    }

    private void groups() {
        for (String g : after.groups().keySet()) {
            if (!before.groups().containsKey(g)) {
                add(Kind.SMALL, "New group " + g + ".");
            }
        }
        for (String g : before.groups().keySet()) {
            if (!after.groups().containsKey(g)) {
                add(Kind.NEEDS_CARE, "Group " + g + " is removed.", tasksOfGroup(before, g));
            }
        }
    }

    private void fields() {
        for (FieldDef f : after.fields().values()) {
            FieldDef old = before.field(f.key());
            if (old == null) {
                add(Kind.SMALL, "New question \"" + f.label() + "\" (" + f.type().replace('_', ' ') + ").");
                continue;
            }
            String name = "\"" + old.label() + "\"";
            if (!old.label().equals(f.label())) {
                add(Kind.SMALL, "Question " + name + " is renamed to \"" + f.label() + "\". Existing answers stay linked.");
            }
            if (!old.type().equals(f.type())) {
                add(Kind.BIG, "Question " + name + " changes type from " + old.type() + " to " + f.type() + ". Old answers may not convert.");
            }
            if (!Objects.equals(old.help(), f.help())) {
                add(Kind.SMALL, "Help text changes on " + name + ".");
            }
            if (!old.retired() && f.retired()) {
                add(Kind.SMALL, "Question " + name + " is retired. It's hidden from new work and old answers stay readable.");
            }
            if (old.retired() && !f.retired()) {
                add(Kind.SMALL, "Question " + name + " is brought back.");
            }
            Set<String> removedOptions = new LinkedHashSet<>(old.options());
            removedOptions.removeAll(f.options());
            if (!removedOptions.isEmpty()) {
                add(Kind.NEEDS_CARE, "Question " + name + " loses the options " + String.join(", ", removedOptions) + ".", tasksAsking(f.key()));
            }
            Set<String> addedOptions = new LinkedHashSet<>(f.options());
            addedOptions.removeAll(old.options());
            if (!addedOptions.isEmpty()) {
                add(Kind.SMALL, "Question " + name + " gets new options " + String.join(", ", addedOptions) + ".");
            }
            if (!old.requiredByRule() && f.requiredByRule()) {
                add(Kind.NEEDS_CARE, "Question " + name + " becomes required.", tasksAsking(f.key()));
            } else if (old.requiredByRule() && !f.requiredByRule()) {
                add(Kind.SMALL, "Question " + name + " becomes optional.");
            }
            if (!sameRulesApartFromRequired(old, f)) {
                add(Kind.NEEDS_CARE, "The checks on " + name + " change.", tasksAsking(f.key()));
            }
        }
        for (FieldDef f : before.fields().values()) {
            if (!after.fields().containsKey(f.key())) {
                add(Kind.BIG, "Question \"" + f.label() + "\" is deleted. Retiring it instead keeps old answers readable.");
            }
        }
    }

    private static boolean sameRulesApartFromRequired(FieldDef a, FieldDef b) {
        var x = a.rules();
        var y = b.rules();
        return Objects.equals(x.min(), y.min()) && Objects.equals(x.max(), y.max())
                && Objects.equals(x.minLength(), y.minLength()) && Objects.equals(x.maxLength(), y.maxLength())
                && Objects.equals(x.pattern(), y.pattern()) && Objects.equals(x.minRows(), y.minRows())
                && Objects.equals(x.maxRows(), y.maxRows()) && Objects.equals(x.maxFiles(), y.maxFiles());
    }

    private void tasks() {
        for (TaskDef t : after.tasks().values()) {
            TaskDef old = before.task(t.key());
            if (old == null) {
                add(Kind.NEEDS_CARE, "New task \"" + t.title() + "\", worked by " + t.assigneeLabel() + ".");
                continue;
            }
            String name = "\"" + old.title() + "\"";
            if (!old.title().equals(t.title())) {
                add(Kind.SMALL, "Task " + name + " is renamed to \"" + t.title() + "\".");
            }
            if (!Objects.equals(old.assignment(), t.assignment())) {
                add(Kind.NEEDS_CARE, "Task " + name + " moves from " + old.assigneeLabel() + " to " + t.assigneeLabel() + ".", Set.of(t.key()));
            }
            if (!Objects.equals(old.dueIn(), t.dueIn())) {
                add(Kind.SMALL, "Task " + name + (t.dueIn() == null ? " no longer has a due time." : " is now due within " + t.dueIn() + "."));
            }
            if (!Objects.equals(old.escalate(), t.escalate())) {
                add(Kind.SMALL, "Task " + name + (t.escalate() == null ? " no longer escalates when overdue."
                        : " now tells " + t.escalate().label() + " when it is " + t.escalate().after() + " past due (for tasks opened from now on)."));
            }
            formChanges(name, old, t);
            if (!Objects.equals(old.buttons(), t.buttons())) {
                add(Kind.SMALL, "The buttons on " + name + " change.");
            }
            if (!Objects.equals(old.attachments(), t.attachments())) {
                add(Kind.SMALL, "Attachment settings on " + name + " change.");
            }
        }
        for (TaskDef t : before.tasks().values()) {
            if (!after.tasks().containsKey(t.key())) {
                add(Kind.BIG, "Task \"" + t.title() + "\" is removed.");
            }
        }
    }

    private void formChanges(String name, TaskDef old, TaskDef t) {
        Map<String, AppDefinition.PlacedField> a = placed(before, old);
        Map<String, AppDefinition.PlacedField> b = placed(after, t);
        Set<String> here = Set.of(t.key());
        List<String> addedOptional = new ArrayList<>();
        for (var e : b.entrySet()) {
            AppDefinition.PlacedField was = a.get(e.getKey());
            AppDefinition.PlacedField now = e.getValue();
            String label = label(e.getKey());
            if (was == null) {
                boolean required = !now.readOnly() && (Boolean.TRUE.equals(now.placement().required())
                        || (now.placement().required() == null && now.placement().requiredWhen() == null && after.field(e.getKey()).requiredByRule()));
                if (required) {
                    add(Kind.NEEDS_CARE, name + " gets a new required question \"" + label + "\" in " + now.section().title() + ".", here);
                } else {
                    addedOptional.add(label);
                }
                continue;
            }
            if (!Objects.equals(was.section().visibleTo(), now.section().visibleTo()) || !Objects.equals(was.placement().visibleTo(), now.placement().visibleTo())
                    || !Objects.equals(was.section().visibleWhen(), now.section().visibleWhen()) || !Objects.equals(was.placement().visibleWhen(), now.placement().visibleWhen())) {
                add(Kind.SMALL, "Who sees \"" + label + "\" on " + name + " changes" + describeVisibility(now) + ".");
            }
            if (!Objects.equals(was.placement().required(), now.placement().required()) || !Objects.equals(was.placement().requiredWhen(), now.placement().requiredWhen())) {
                add(Kind.NEEDS_CARE, "When \"" + label + "\" is required on " + name + " changes.", here);
            }
            if (was.readOnly() != now.readOnly()) {
                add(Kind.SMALL, "\"" + label + "\" becomes " + (now.readOnly() ? "read only" : "editable") + " on " + name + ".");
            }
        }
        if (!addedOptional.isEmpty()) {
            add(Kind.SMALL, name + " gets " + count(addedOptional.size(), "new question") + ": " + String.join(", ", addedOptional) + ".");
        }
        for (String key : a.keySet()) {
            if (!b.containsKey(key)) {
                add(Kind.NEEDS_CARE, "\"" + label(key) + "\" is taken off " + name + ". Earlier answers stay in history.", here);
            }
        }
    }

    private static String describeVisibility(AppDefinition.PlacedField pf) {
        List<String> who = new ArrayList<>();
        who.addAll(pf.section().visibleTo());
        who.addAll(pf.placement().visibleTo());
        return who.isEmpty() ? "; everyone on the task sees it" : "; only " + String.join(", ", new LinkedHashSet<>(who)) + " see it";
    }

    private static Map<String, AppDefinition.PlacedField> placed(AppDefinition app, TaskDef t) {
        Map<String, AppDefinition.PlacedField> m = new LinkedHashMap<>();
        for (var pf : app.placedFields(t)) {
            m.put(pf.placement().field(), pf);
        }
        return m;
    }

    private void workflows() {
        for (WorkflowDef w : after.workflows().values()) {
            WorkflowDef old = before.workflows().get(w.key());
            if (old == null) {
                add(Kind.SMALL, "New workflow \"" + (w.title() == null ? w.key() : w.title()) + "\".");
                continue;
            }
            for (WorkflowDef.StepDef s : w.steps()) {
                WorkflowDef.StepDef was = old.step(s.key());
                String title = stepTitle(after, s);
                if (was == null) {
                    // A case that has reached the steps it comes after has gone past where it would start.
                    Set<String> before = s.after().isEmpty() ? firstSteps(w) : new LinkedHashSet<>(s.after());
                    add(Kind.NEEDS_CARE, "\"" + title + "\" is added to the flow" + (s.after().isEmpty() ? "" : ", after " + s.after()) + ".", before);
                    continue;
                }
                if (!Objects.equals(new LinkedHashSet<>(was.after()), new LinkedHashSet<>(s.after()))) {
                    add(Kind.BIG, "The order changes: \"" + title + "\" now comes after " + s.after() + " instead of " + was.after() + ".");
                }
                if (!Objects.equals(was.forEach(), s.forEach()) || !Objects.equals(was.onChildReject(), s.onChildReject())) {
                    add(Kind.NEEDS_CARE, "\"" + title + "\" changes how it starts child cases.", Set.of(s.key()));
                }
                if (!Objects.equals(was.when(), s.when())) {
                    add(Kind.NEEDS_CARE, "\"" + title + "\" now runs " + (s.when() == null ? "always" : "only when " + s.when()) + ".", Set.of(s.key()));
                }
            }
            for (WorkflowDef.StepDef s : old.steps()) {
                if (w.step(s.key()) == null) {
                    add(Kind.BIG, "\"" + stepTitle(before, s) + "\" is taken out of the flow.");
                }
            }
        }
    }

    private static String stepTitle(AppDefinition app, WorkflowDef.StepDef s) {
        if (s.isSubflow()) {
            WorkflowDef w = app.workflow(s.subflow());
            return w == null || w.title() == null ? s.key() : w.title();
        }
        return app.task(s.task()) == null ? s.task() : app.task(s.task()).title();
    }

    private String label(String fieldKey) {
        FieldDef f = after.field(fieldKey) != null ? after.field(fieldKey) : before.field(fieldKey);
        return f == null ? fieldKey : f.label();
    }

    private static String count(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    private void add(Kind kind, String sentence) {
        changes.add(new Change(kind, sentence));
    }

    private void add(Kind kind, String sentence, Set<String> steps) {
        changes.add(new Change(kind, sentence, Set.copyOf(steps)));
    }

    /** Tasks that ask a question, directly or as a column of a table, in either version. */
    private Set<String> tasksAsking(String fieldKey) {
        Set<String> out = new LinkedHashSet<>();
        for (AppDefinition app : List.of(before, after)) {
            for (TaskDef t : app.tasks().values()) {
                for (AppDefinition.PlacedField pf : app.placedFields(t)) {
                    FieldDef f = app.field(pf.placement().field());
                    if (pf.placement().field().equals(fieldKey) || (f != null && f.allColumns().contains(fieldKey))) {
                        out.add(t.key());
                    }
                }
            }
        }
        return out;
    }

    /** Tasks a group works on: named directly, as the fallback, or picked by an answer ("Procurement_{region}"). */
    private static Set<String> tasksOfGroup(AppDefinition app, String group) {
        Set<String> out = new LinkedHashSet<>();
        for (TaskDef t : app.tasks().values()) {
            String template = t.assignment().groupTemplate();
            boolean picked = template != null && template.contains("{") && group.startsWith(template.substring(0, template.indexOf('{')));
            if (group.equals(template) || picked || group.equals(t.fallbackGroup())) {
                out.add(t.key());
            }
        }
        return out;
    }

    private static Set<String> firstSteps(WorkflowDef w) {
        Set<String> out = new LinkedHashSet<>();
        w.steps().stream().filter(st -> st.after().isEmpty()).forEach(st -> out.add(st.key()));
        return out;
    }
}
