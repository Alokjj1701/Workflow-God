package io.workflowgod.core.model;

import java.util.ArrayList;
import java.util.List;

/**
 * One question, defined once. The key never changes; the label can.
 *
 * <p>Most types hold one value. Three hold more: {@code multi_choice} holds a list of options,
 * {@code file} holds a list of uploaded files, and {@code table} (an editable grid) holds a list
 * of rows whose cells are the fields named in {@code columns}.
 */
public record FieldDef(
        String key,
        String label,
        String type,
        String help,
        List<String> options,
        FieldRules rules,
        boolean retired,
        String file,
        List<String> columns,
        Object example,
        List<String> resultColumns) {

    public static final List<String> TYPES = List.of("text", "long_text", "number", "money", "date", "choice", "multi_choice",
            "yes_no", "file", "table");

    public FieldDef {
        options = options == null ? List.of() : options;
        columns = columns == null ? List.of() : columns;
        resultColumns = resultColumns == null ? List.of() : resultColumns;
    }

    /** Every column of a table: the ones people fill in, then the ones child cases fill in. */
    public List<String> allColumns() {
        List<String> all = new ArrayList<>(columns);
        all.addAll(resultColumns);
        return all;
    }

    public boolean requiredByRule() {
        return rules != null && Boolean.TRUE.equals(rules.required());
    }

    public boolean isTable() {
        return "table".equals(type);
    }

    /** Types whose answer is a list (of options, files or rows). */
    public boolean isList() {
        return "table".equals(type) || "file".equals(type) || "multi_choice".equals(type);
    }
}
