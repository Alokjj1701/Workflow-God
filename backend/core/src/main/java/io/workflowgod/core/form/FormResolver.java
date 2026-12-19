package io.workflowgod.core.form;

import io.workflowgod.core.expr.Condition;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.FieldPlacement;
import io.workflowgod.core.model.FieldRules;
import io.workflowgod.core.model.FormSection;
import io.workflowgod.core.model.TaskDef;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Works out what a form shows, and checks what someone submits. One place for both, so screen and server always agree. */
public final class FormResolver {

    private final AppDefinition app;

    public FormResolver(AppDefinition app) {
        this.app = app;
    }

    /**
     * @param values  the answers to show and to evaluate conditions with
     * @param groups  the groups of the person looking
     * @param canEdit false to show everything read only (for example a finished task)
     */
    public ResolvedForm resolve(TaskDef task, Map<String, Object> values, Set<String> groups, boolean canEdit) {
        List<ResolvedForm.Section> sections = new ArrayList<>();
        for (FormSection s : task.form()) {
            if (!AppDefinition.allowed(s.visibleTo(), groups) || !conditionHolds(s.visibleWhen(), values, true)) {
                continue;
            }
            List<ResolvedForm.Field> fields = new ArrayList<>();
            for (FieldPlacement p : app.sectionPlacements(s)) {
                FieldDef f = app.field(p.field());
                if (f == null || !AppDefinition.allowed(p.visibleTo(), groups) || !conditionHolds(p.visibleWhen(), values, true)) {
                    continue;
                }
                boolean editable = canEdit && !s.readOnly() && !Boolean.TRUE.equals(p.readOnly()) && !f.retired();
                if (f.retired() && values.get(f.key()) == null) {
                    continue;
                }
                boolean required = editable && isRequired(f, p, values);
                fields.add(field(f, required, editable, values.get(f.key())));
            }
            if (!fields.isEmpty()) {
                sections.add(new ResolvedForm.Section(s.title(), s.description(), s.columns() == null ? 1 : s.columns(), fields));
            }
        }
        return new ResolvedForm(sections);
    }

    private ResolvedForm.Field field(FieldDef f, boolean required, boolean editable, Object value) {
        List<ResolvedForm.Field> columns = List.of();
        if (f.isTable()) {
            columns = new ArrayList<>();
            for (String c : f.allColumns()) {
                FieldDef col = app.field(c);
                if (col != null) {
                    boolean result = f.resultColumns().contains(c);
                    columns.add(field(col, !result && col.requiredByRule(), editable && !result, null));
                }
            }
        }
        FieldRules r = f.rules() == null ? FieldRules.NONE : f.rules();
        ResolvedForm.Limits limits = new ResolvedForm.Limits(r.minLength(), r.maxLength(), r.minRows(), r.maxRows(), r.maxFiles(), r.min(), r.max());
        return new ResolvedForm.Field(f.key(), f.label(), f.type(), f.help(), f.options(), required, editable, value, columns, limits, f.example());
    }

    private boolean isRequired(FieldDef f, FieldPlacement p, Map<String, Object> values) {
        if (p.required() != null) {
            return p.required();
        }
        if (p.requiredWhen() != null) {
            return conditionHolds(p.requiredWhen(), values, false);
        }
        return f.requiredByRule();
    }

    private static boolean conditionHolds(String source, Map<String, Object> values, boolean whenMissing) {
        return source == null ? whenMissing : Condition.parse(source).test(values);
    }

    /**
     * Takes what someone typed, keeps only the fields they may edit, converts each to its type,
     * and checks the rules.
     *
     * @param current the case's answers before this submission (used for conditions on fields not on this form)
     */
    public Checked check(TaskDef task, Map<String, Object> current, Map<String, Object> submitted, Set<String> groups) {
        return check(task, current, submitted, groups, false);
    }

    /**
     * @param partial true for an edit: fields left out of {@code submitted} keep their current value.
     *                false for a submit: every editable field is taken, and a missing one counts as empty.
     */
    public Checked check(TaskDef task, Map<String, Object> current, Map<String, Object> submitted, Set<String> groups, boolean partial) {
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, Object> typed = new HashMap<>();
        // First convert everything editable on the full form, so conditions see the new values.
        for (AppDefinition.PlacedField pf : app.placedFields(task)) {
            String key = pf.placement().field();
            FieldDef f = app.field(key);
            if (f == null || pf.readOnly() || f.retired() || !submitted.containsKey(key)) {
                continue;
            }
            try {
                if (f.isTable()) {
                    List<Values.CellProblem> cells = new ArrayList<>();
                    typed.put(key, Values.coerceTable(f, app.fields(), submitted.get(key), current.get(key), cells));
                    if (!cells.isEmpty()) {
                        errors.put(key, cellMessage(f, cells.get(0)));
                    }
                } else {
                    typed.put(key, Values.coerce(f, submitted.get(key)));
                }
            } catch (IllegalArgumentException e) {
                errors.put(key, e.getMessage());
            }
        }
        Map<String, Object> merged = new HashMap<>(current);
        merged.putAll(typed);

        Map<String, Object> accepted = new LinkedHashMap<>();
        ResolvedForm form = resolve(task, merged, groups, true);
        for (ResolvedForm.Field rf : form.allFields()) {
            if (!rf.editable()) {
                continue;
            }
            if (partial && !submitted.containsKey(rf.key())) {
                continue;
            }
            FieldDef f = app.field(rf.key());
            Object v = typed.get(rf.key());
            accepted.put(rf.key(), v);
            if (errors.containsKey(rf.key())) {
                continue;
            }
            String problem = f.isTable() ? validateTable(f, v, rf.required()) : validate(f, v, rf.required());
            if (problem != null) {
                errors.put(rf.key(), problem);
            }
        }
        errors.keySet().retainAll(accepted.keySet());
        return new Checked(accepted, errors);
    }

    private String cellMessage(FieldDef table, Values.CellProblem p) {
        return table.label() + ", row " + p.row() + ": " + p.message();
    }

    /** A table: at least one row when required, the row limits, and every cell by its column's rules. */
    String validateTable(FieldDef f, Object v, boolean required) {
        List<?> rows = v instanceof List<?> l ? l : List.of();
        FieldRules r = f.rules() == null ? FieldRules.NONE : f.rules();
        if (rows.isEmpty()) {
            return required || (r.minRows() != null && r.minRows() > 0) ? f.label() + " needs at least " + Math.max(1, r.minRows() == null ? 1 : r.minRows()) + " row" + ((r.minRows() != null && r.minRows() > 1) ? "s" : "") : null;
        }
        if (r.minRows() != null && rows.size() < r.minRows()) {
            return f.label() + " needs at least " + r.minRows() + " rows";
        }
        if (r.maxRows() != null && rows.size() > r.maxRows()) {
            return f.label() + " can have at most " + r.maxRows() + " rows";
        }
        for (int i = 0; i < rows.size(); i++) {
            Map<?, ?> row = (Map<?, ?>) rows.get(i);
            for (String c : f.columns()) {
                FieldDef col = app.field(c);
                if (col == null) {
                    continue;
                }
                String problem = validate(col, row.get(c), col.requiredByRule());
                if (problem != null) {
                    return f.label() + ", row " + (i + 1) + ": " + problem;
                }
            }
        }
        return null;
    }

    static String validate(FieldDef f, Object v, boolean required) {
        if (v == null) {
            return required ? f.label() + " is required" : null;
        }
        FieldRules r = f.rules() == null ? FieldRules.NONE : f.rules();
        if (v instanceof List<?> list) {
            if ("multi_choice".equals(f.type())) {
                if (r.minRows() != null && list.size() < r.minRows()) {
                    return "Pick at least " + r.minRows() + " for " + f.label();
                }
                if (r.maxRows() != null && list.size() > r.maxRows()) {
                    return "Pick at most " + r.maxRows() + " for " + f.label();
                }
            }
            if ("file".equals(f.type()) && r.maxFiles() != null && list.size() > r.maxFiles()) {
                return f.label() + " takes at most " + r.maxFiles() + " file" + (r.maxFiles() == 1 ? "" : "s");
            }
            return null;
        }
        if (v instanceof BigDecimal d) {
            if (r.min() != null && d.compareTo(r.min()) < 0) {
                return f.label() + " must be at least " + Values.display(f, r.min());
            }
            if (r.max() != null && d.compareTo(r.max()) > 0) {
                return f.label() + " must be at most " + Values.display(f, r.max());
            }
        }
        if (v instanceof String s) {
            if (r.minLength() != null && s.length() < r.minLength()) {
                return f.label() + " must have at least " + r.minLength() + " characters";
            }
            if (r.maxLength() != null && s.length() > r.maxLength()) {
                return f.label() + " must have at most " + r.maxLength() + " characters";
            }
            if (r.pattern() != null && !Pattern.compile(r.pattern()).matcher(s).matches()) {
                return f.label() + " is not in the expected format";
            }
        }
        return null;
    }

    /** The answers that were accepted (every editable visible field, empty ones as null) and any problems, by field key. */
    public record Checked(Map<String, Object> answers, Map<String, String> errors) {
        public boolean ok() {
            return errors.isEmpty();
        }
    }
}
