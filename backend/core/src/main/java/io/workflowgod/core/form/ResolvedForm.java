package io.workflowgod.core.form;

import java.math.BigDecimal;
import java.util.List;

/**
 * A task's form as one person sees it right now: hidden sections and fields are left out,
 * and conditions are already worked out. The browser only draws what is here.
 */
public record ResolvedForm(List<Section> sections) {

    /** {@code description} is a paragraph of guidance; {@code columns} is 1 or 2 fields side by side. */
    public record Section(String title, String description, int columns, List<Field> fields) {
    }

    /**
     * One field. For a table, {@code columns} describes each column (their {@code value} is unused)
     * and {@code value} is a list of rows. {@code limits} carries the rules a screen can show as hints.
     */
    public record Field(
            String key,
            String label,
            String type,
            String help,
            List<String> options,
            boolean required,
            boolean editable,
            Object value,
            List<Field> columns,
            Limits limits,
            Object example) {
    }

    public record Limits(Integer minLength, Integer maxLength, Integer minRows, Integer maxRows, Integer maxFiles,
                         BigDecimal min, BigDecimal max) {
    }

    public List<Field> allFields() {
        return sections.stream().flatMap(s -> s.fields().stream()).toList();
    }
}
