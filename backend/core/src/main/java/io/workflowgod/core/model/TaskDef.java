package io.workflowgod.core.model;

import java.util.List;

/**
 * One task: who does it, its form and its buttons.
 *
 * @param assignedGroup the group from {@code assigned_to}, possibly with {field} placeholders
 *                      (Procurement_{region}); null when the task goes to the case starter
 * @param assignTo      {@code assigned_to} exactly as written; see {@link Assignment}
 * @param fallbackGroup the group used when a placeholder field is empty
 * @param dueIn         how long the task may stay open, such as 2d or 8h; null for no due date
 */
public record TaskDef(
        String key,
        Integer number,
        String title,
        String description,
        String assignedGroup,
        List<FormSection> form,
        Buttons buttons,
        Attachments attachments,
        String file,
        String assignTo,
        String fallbackGroup,
        String dueIn) {

    public record Buttons(String submitLabel, ReturnButton returnButton, RejectButton rejectButton) {
    }

    public record ReturnButton(String label, List<String> to, boolean commentRequired) {
    }

    public record RejectButton(String label, boolean reasonRequired) {
    }

    public record Attachments(boolean allowed, int maxFiles) {
        public static final Attachments NONE = new Attachments(false, 0);
    }

    public String displayName() {
        return number == null ? title : "Task " + number + ": " + title;
    }

    public Assignment assignment() {
        return Assignment.parse(assignTo != null ? assignTo : "group:" + assignedGroup);
    }

    /** Who the task goes to, in words, for screens and summaries. */
    public String assigneeLabel() {
        return assignedGroup == null ? "the person who started the case" : assignedGroup;
    }
}
