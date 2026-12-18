package io.workflowgod.core.model;

import java.util.List;

/** One question, defined once. The key never changes; the label can. */
public record FieldDef(
        String key,
        String label,
        String type,
        String help,
        List<String> options,
        FieldRules rules,
        boolean retired,
        String file) {

    public static final List<String> TYPES = List.of("text", "long_text", "number", "money", "date", "choice", "yes_no");

    public boolean requiredByRule() {
        return rules != null && Boolean.TRUE.equals(rules.required());
    }
}
