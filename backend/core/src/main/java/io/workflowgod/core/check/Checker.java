package io.workflowgod.core.check;

import io.workflowgod.core.expr.Condition;
import io.workflowgod.core.load.AppLoader;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.Problem;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.Assignment;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.FieldPlacement;
import io.workflowgod.core.model.FormSection;
import io.workflowgod.core.model.QuestionSet;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Checks an app folder before anyone sees a preview: every file follows its rules,
 * and everything a file mentions (fields, groups, tasks, steps) exists.
 */
public final class Checker {

    private final AppDefinition app;
    private final List<Problem> problems;

    private Checker(AppDefinition app, List<Problem> problems) {
        this.app = app;
        this.problems = problems;
    }

    public static LoadResult check(Path dir) {
        LoadResult loaded = AppLoader.load(dir);
        if (loaded.app() == null) {
            return loaded;
        }
        List<Problem> problems = new ArrayList<>(loaded.problems());
        new Checker(loaded.app(), problems).run();
        boolean ok = problems.stream().noneMatch(Problem::isError);
        return new LoadResult(ok ? loaded.app() : null, problems);
    }

    private void run() {
        checkApp();
        checkFields();
        app.questionSets().values().forEach(this::checkQuestionSet);
        app.tasks().values().forEach(this::checkTask);
        app.workflows().values().forEach(this::checkWorkflow);
        checkSubflowLoops();
        checkTaskNumbers();
        checkUnused();
    }

    private void checkApp() {
        if (app.startWorkflow() == null) {
            error("app.yaml", "start", "There is no workflow called '" + app.app().start() + "'");
        }
        for (String g : app.app().whoCanStart()) {
            group("app.yaml", "who_can_start", g);
        }
        for (String g : app.app().admins()) {
            group("app.yaml", "admins", g);
        }
        String title = app.app().caseTitle();
        if (title != null) {
            var m = Pattern.compile("\\{([a-z][a-z0-9_]*)}").matcher(title);
            while (m.find()) {
                if (!app.fields().containsKey(m.group(1))) {
                    error("app.yaml", "case_title", "There is no field called '" + m.group(1) + "'");
                }
            }
        }
    }

    private void checkFields() {
        for (FieldDef f : app.fields().values()) {
            String where = f.key();
            boolean choice = "choice".equals(f.type()) || "multi_choice".equals(f.type());
            if (choice && f.options().isEmpty()) {
                error(f.file(), where, "A " + f.type().replace('_', ' ') + " field needs a list of options");
            }
            if (!choice && !f.options().isEmpty()) {
                warning(f.file(), where, "Options are only used by choice and multi_choice fields");
            }
            if (f.isTable()) {
                if (f.columns().isEmpty()) {
                    error(f.file(), where, "A table needs columns: the keys of the fields in each row");
                }
                for (String c : f.allColumns()) {
                    FieldDef col = app.field(c);
                    if (col == null) {
                        error(f.file(), where + ".columns", "There is no field called '" + c + "'");
                    } else if (col.isTable()) {
                        error(f.file(), where + ".columns", "'" + c + "' is a table; a table can't hold another table");
                    }
                }
            } else if (!f.columns().isEmpty() || !f.resultColumns().isEmpty()) {
                warning(f.file(), where, "Columns are only used by table fields");
            }
            if (f.rules() != null) {
                boolean rows = f.isTable() || "multi_choice".equals(f.type());
                if (!rows && (f.rules().minRows() != null || f.rules().maxRows() != null)) {
                    error(f.file(), where, "min_rows and max_rows only work on table and multi_choice fields");
                }
                if (!"file".equals(f.type()) && f.rules().maxFiles() != null) {
                    error(f.file(), where, "max_files only works on file fields");
                }
            }
            boolean numeric = "number".equals(f.type()) || "money".equals(f.type());
            if (!numeric && f.rules() != null && (f.rules().min() != null || f.rules().max() != null)) {
                error(f.file(), where, "min and max only work on number and money fields");
            }
            if (f.rules() != null && f.rules().pattern() != null) {
                try {
                    Pattern.compile(f.rules().pattern());
                } catch (PatternSyntaxException e) {
                    error(f.file(), where, "The pattern is not a valid regular expression");
                }
            }
        }
    }

    private void checkQuestionSet(QuestionSet qs) {
        String file = "question-sets";
        for (FieldPlacement p : qs.fields()) {
            placement(file, qs.key(), p, null);
        }
    }

    private void checkTask(TaskDef t) {
        checkAssignment(t);
        Map<String, String> seen = new HashMap<>();
        for (int i = 0; i < t.form().size(); i++) {
            FormSection s = t.form().get(i);
            String where = "form[" + i + "] (" + s.title() + ")";
            if (s.include() != null && !app.questionSets().containsKey(s.include())) {
                error(t.file(), where, "There is no question set called '" + s.include() + "'");
            }
            for (String g : s.visibleTo()) {
                group(t.file(), where + ".visible_to", g);
            }
            condition(t.file(), where + ".visible_when", s.visibleWhen());
            for (FieldPlacement p : app.sectionPlacements(s)) {
                if (seen.put(p.field(), s.title()) != null) {
                    error(t.file(), where, "Field '" + p.field() + "' appears twice on this form");
                }
            }
            for (FieldPlacement p : s.fields()) {
                placement(t.file(), where, p, s);
            }
        }
        boolean fillsSomething = !app.fieldsFilledBy(t).isEmpty();
        if (!fillsSomething) {
            warning(t.file(), "form", "Every field on this form is read only, so the task only approves or rejects");
        }
        if (t.buttons().returnButton() != null) {
            for (String target : t.buttons().returnButton().to()) {
                if (!app.tasks().containsKey(target)) {
                    error(t.file(), "buttons.return.to", "There is no task called '" + target + "'");
                }
            }
        }
    }

    /** A fixed group must exist. A group picked from an answer is checked for every option of the field. */
    private void checkAssignment(TaskDef t) {
        if (t.escalate() != null) {
            if (t.dueIn() == null) {
                error(t.file(), "escalate", "Escalation counts from the due time, so the task needs due_in too");
            }
            if (t.escalate().group() != null) {
                group(t.file(), "escalate.to", t.escalate().group());
            } else if (!"starter".equals(t.escalate().to())) {
                error(t.file(), "escalate.to", "Escalate to group:Name or starter");
            }
        }
        Assignment a = t.assignment();
        if (t.fallbackGroup() != null) {
            group(t.file(), "fallback", t.fallbackGroup());
        }
        if (a.kind() == Assignment.Kind.STARTER) {
            return;
        }
        if (!a.dynamic()) {
            group(t.file(), "assigned_to", a.groupTemplate());
            return;
        }
        for (String key : a.fieldKeys()) {
            FieldDef f = app.field(key);
            if (f == null) {
                error(t.file(), "assigned_to", "The group is picked from '" + key + "', which is not a field");
                continue;
            }
            if (!"choice".equals(f.type())) {
                warning(t.file(), "assigned_to", "The group is picked from '" + key + "', which is not a choice field, so it can't be checked in advance"
                        + (t.fallbackGroup() == null ? ". Add a fallback group" : ""));
                continue;
            }
            if (a.fieldKeys().size() == 1) {
                List<String> missing = new ArrayList<>();
                for (String option : f.options()) {
                    String g = a.withValue(key, option);
                    if (!app.groups().containsKey(g)) {
                        missing.add(g);
                    }
                }
                if (!missing.isEmpty()) {
                    error(t.file(), "assigned_to", "These groups are missing from groups.yaml: " + String.join(", ", missing)
                            + " (one for each option of '" + key + "')");
                }
            }
        }
    }

    private void placement(String file, String where, FieldPlacement p, FormSection section) {
        FieldDef f = app.field(p.field());
        if (f == null) {
            error(file, where, "There is no field called '" + p.field() + "'");
            return;
        }
        if (f.retired()) {
            warning(file, where, "Field '" + p.field() + "' is retired but still on a form");
        }
        for (String g : p.visibleTo()) {
            group(file, where + "." + p.field() + ".visible_to", g);
        }
        condition(file, where + "." + p.field() + ".visible_when", p.visibleWhen());
        condition(file, where + "." + p.field() + ".required_when", p.requiredWhen());
        boolean readOnly = (section != null && section.readOnly()) || Boolean.TRUE.equals(p.readOnly());
        if (readOnly && (Boolean.TRUE.equals(p.required()) || p.requiredWhen() != null)) {
            warning(file, where, "Field '" + p.field() + "' is read only here, so 'required' has no effect");
        }
    }

    private void checkWorkflow(WorkflowDef w) {
        Set<String> keys = new HashSet<>();
        for (WorkflowDef.StepDef s : w.steps()) {
            String where = "steps." + s.key();
            if (!keys.add(s.key())) {
                error(w.file(), where, "'" + s.key() + "' is used twice in this workflow. For now each task or sub-workflow is used once per workflow");
            }
            if (s.isSubflow()) {
                WorkflowDef sub = app.workflow(s.subflow());
                if (sub == null) {
                    error(w.file(), where, "There is no workflow called '" + s.subflow() + "'");
                } else if (sub.key().equals(w.key())) {
                    error(w.file(), where, "A workflow can't run itself as a sub-workflow");
                }
                if (app.tasks().containsKey(s.key())) {
                    error(w.file(), where, "'" + s.key() + "' is both a task and a sub-workflow; rename the workflow so steps can be told apart");
                }
                if (s.forEach() != null) {
                    FieldDef table = app.field(s.forEach());
                    if (table == null) {
                        error(w.file(), where + ".for_each", "There is no field called '" + s.forEach() + "'");
                    } else if (!table.isTable()) {
                        error(w.file(), where + ".for_each", "'" + s.forEach() + "' is not a table, so there are no rows to start child cases for");
                    }
                }
            } else if (!app.tasks().containsKey(s.task())) {
                error(w.file(), where, "There is no task called '" + s.task() + "'");
            }
            condition(w.file(), where + ".when", s.when());
        }
        for (WorkflowDef.StepDef s : w.steps()) {
            for (String a : s.after()) {
                if (!keys.contains(a)) {
                    error(w.file(), "steps." + s.key() + ".after", "There is no step '" + a + "' in this workflow");
                }
            }
        }
        if (w.steps().stream().noneMatch(s -> s.after().isEmpty())) {
            error(w.file(), "steps", "Every step waits for another one, so nothing can start");
        }
        for (WorkflowDef.StepDef s : w.steps()) {
            if (w.upstreamOf(s.key()).contains(s.key())) {
                error(w.file(), "steps." + s.key(), "This step waits for itself through a loop of 'after' rules");
                return;
            }
        }
        // Send-back targets must be earlier task steps of the same workflow.
        for (WorkflowDef.StepDef s : w.steps()) {
            TaskDef t = s.isSubflow() ? null : app.task(s.task());
            if (t == null || t.buttons().returnButton() == null) {
                continue;
            }
            Set<String> upstream = w.upstreamOf(s.key());
            for (String target : t.buttons().returnButton().to()) {
                WorkflowDef.StepDef ts = w.step(target);
                if (ts != null && ts.isSubflow()) {
                    error(t.file(), "buttons.return.to", "'" + target + "' is a sub-workflow; a case can only be sent back to a task");
                } else if (ts != null && !upstream.contains(target)) {
                    error(t.file(), "buttons.return.to", "'" + target + "' does not come before '" + s.key() + "' in workflow '" + w.key() + "', so a case can't be sent back to it");
                } else if (ts == null) {
                    error(t.file(), "buttons.return.to", "'" + target + "' is not a step of workflow '" + w.key() + "'");
                }
            }
        }
    }

    /** Sub-workflows must not run each other in a circle. */
    private void checkSubflowLoops() {
        for (WorkflowDef w : app.workflows().values()) {
            Set<String> seen = new HashSet<>();
            List<String> queue = new ArrayList<>(List.of(w.key()));
            while (!queue.isEmpty()) {
                WorkflowDef cur = app.workflow(queue.remove(0));
                if (cur == null) {
                    continue;
                }
                for (WorkflowDef.StepDef s : cur.steps()) {
                    if (!s.isSubflow()) {
                        continue;
                    }
                    if (s.subflow().equals(w.key()) && !cur.key().equals(w.key())) {
                        error(w.file(), "steps", "Workflow '" + w.key() + "' ends up running itself through sub-workflow '" + cur.key() + "'");
                        return;
                    }
                    if (seen.add(s.subflow())) {
                        queue.add(s.subflow());
                    }
                }
            }
        }
    }

    private void checkTaskNumbers() {
        Map<Integer, String> numbers = new LinkedHashMap<>();
        for (TaskDef t : app.tasks().values()) {
            if (t.number() != null && numbers.put(t.number(), t.key()) != null) {
                error(t.file(), "number", "Task number " + t.number() + " is also used by '" + numbers.get(t.number()) + "'");
            }
        }
    }

    private void checkUnused() {
        Set<String> used = new HashSet<>();
        app.tasks().values().forEach(t -> app.placedFields(t).forEach(pf -> {
            used.add(pf.placement().field());
            FieldDef f = app.field(pf.placement().field());
            if (f != null) {
                used.addAll(f.allColumns());
            }
        }));
        for (FieldDef f : app.fields().values()) {
            if (!used.contains(f.key()) && !f.retired()) {
                warning(f.file(), f.key(), "Field '" + f.key() + "' is not on any form");
            }
        }
        Set<String> tasksUsed = new HashSet<>();
        app.workflows().values().forEach(w -> w.steps().forEach(s -> tasksUsed.add(s.task())));
        for (TaskDef t : app.tasks().values()) {
            if (!tasksUsed.contains(t.key())) {
                warning(t.file(), "key", "Task '" + t.key() + "' is not used by any workflow");
            }
        }
        Set<String> runs = new HashSet<>();
        runs.add(app.app().start());
        app.workflows().values().forEach(w -> w.steps().stream().filter(WorkflowDef.StepDef::isSubflow).forEach(s -> runs.add(s.subflow())));
        for (WorkflowDef w : app.workflows().values()) {
            if (!runs.contains(w.key())) {
                warning(w.file(), "key", "Workflow '" + w.key() + "' is never started: it isn't the app's start workflow or anyone's sub-workflow");
            }
        }
    }

    private void condition(String file, String where, String source) {
        if (source == null) {
            return;
        }
        try {
            Condition c = Condition.parse(source);
            for (String key : c.fieldKeys()) {
                if (!app.fields().containsKey(key)) {
                    error(file, where, "The condition mentions '" + key + "', which is not a field");
                }
            }
        } catch (Condition.ConditionException e) {
            error(file, where, e.getMessage());
        }
    }

    private void group(String file, String where, String g) {
        if (!app.groups().containsKey(g)) {
            error(file, where, "There is no group called '" + g + "' in groups.yaml");
        }
    }

    private void error(String file, String where, String message) {
        problems.add(Problem.error(file, where, message));
    }

    private void warning(String file, String where, String message) {
        problems.add(Problem.warning(file, where, message));
    }
}
