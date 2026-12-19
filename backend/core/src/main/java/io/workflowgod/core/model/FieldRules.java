package io.workflowgod.core.model;

import java.math.BigDecimal;

/**
 * Rules on an answer. {@code minRows}/{@code maxRows} apply to tables, {@code maxFiles} to file fields;
 * for multi_choice, {@code minRows}/{@code maxRows} count the options picked.
 */
public record FieldRules(
        Boolean required,
        BigDecimal min,
        BigDecimal max,
        Integer minLength,
        Integer maxLength,
        String pattern,
        Integer minRows,
        Integer maxRows,
        Integer maxFiles) {

    public static final FieldRules NONE = new FieldRules(null, null, null, null, null, null, null, null, null);
}
