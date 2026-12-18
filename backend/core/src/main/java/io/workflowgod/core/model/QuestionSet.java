package io.workflowgod.core.model;

import java.util.List;

public record QuestionSet(String key, String label, List<FieldPlacement> fields) {
}
