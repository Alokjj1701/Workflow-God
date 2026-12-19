package io.workflowgod.core.model;

import java.util.List;

/**
 * A titled part of a form. {@code description} is a paragraph of guidance shown above the fields;
 * {@code columns} is 1 or 2, how many fields sit side by side on a wide screen.
 */
public record FormSection(
        String title,
        String include,
        List<FieldPlacement> fields,
        boolean readOnly,
        List<String> visibleTo,
        String visibleWhen,
        String description,
        Integer columns) {
}
