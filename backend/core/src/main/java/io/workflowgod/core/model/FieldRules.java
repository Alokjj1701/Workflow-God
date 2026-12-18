package io.workflowgod.core.model;

import java.math.BigDecimal;

public record FieldRules(
        Boolean required,
        BigDecimal min,
        BigDecimal max,
        Integer minLength,
        Integer maxLength,
        String pattern) {

    public static final FieldRules NONE = new FieldRules(null, null, null, null, null, null);
}
