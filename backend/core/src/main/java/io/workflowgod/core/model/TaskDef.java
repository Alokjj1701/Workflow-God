package io.workflowgod.core.model;

import java.util.List;

public record TaskDef(
        String key,
        Integer number,
        String title,
        String description,
        String assignedGroup,
        List<FormSection> form,
        Buttons buttons,
        Attachments attachments,
        String file) {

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
}
