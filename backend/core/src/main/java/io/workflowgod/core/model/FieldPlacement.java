package io.workflowgod.core.model;

import java.util.List;

/** A field as it appears on one form, with the rules that apply there. */
public record FieldPlacement(
        String field,
        Boolean required,
        String requiredWhen,
        String visibleWhen,
        Boolean readOnly,
        List<String> visibleTo) {

    public static FieldPlacement of(String field) {
        return new FieldPlacement(field, null, null, null, null, List.of());
    }
}
