package io.workflowgod.core.model;

import java.util.List;

public record FormSection(
        String title,
        String include,
        List<FieldPlacement> fields,
        boolean readOnly,
        List<String> visibleTo,
        String visibleWhen) {
}
