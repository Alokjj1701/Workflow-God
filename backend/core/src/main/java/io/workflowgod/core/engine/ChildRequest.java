package io.workflowgod.core.engine;

import java.util.Map;

/**
 * A child case the engine wants started for a sub-workflow step.
 *
 * @param item    the table row this child is for (0-based), or null when the step has no for_each
 * @param answers what the child starts with: the parent's answers plus the row's cells
 */
public record ChildRequest(String parentId, String stepKey, String workflow, Integer item, int round, Map<String, Object> answers) {
}
