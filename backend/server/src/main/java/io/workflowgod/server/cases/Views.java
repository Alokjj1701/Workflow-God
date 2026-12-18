package io.workflowgod.server.cases;

import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.form.ResolvedForm;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the API sends to the browser. Hidden answers are never put in these. */
public final class Views {

    private Views() {
    }

    public record Me(String id, String name, List<String> groups, boolean admin, boolean canStart) {
    }

    public record AppInfoView(String name, String description, int version, String fingerprint, List<TaskInfo> tasks) {
    }

    public record TaskInfo(String key, Integer number, String title, String group) {
    }

    public record CaseSummaryView(UUID id, long number, String title, String status, String startedBy, Instant startedAt, Instant updatedAt) {
    }

    public record InboxView(String runId, UUID caseId, long caseNumber, String caseTitle, String taskTitle, Integer taskNumber, String group, Instant openedAt) {
    }

    public record StepView(String key, Integer number, String title, String group, String status) {
    }

    public record FileView(UUID id, String name, long size, String runId) {
    }

    public record RunView(String id, String stepKey, Integer taskNumber, String taskTitle, String group, String status,
                          Instant openedAt, String openedNote, Instant closedAt, String closedBy, String closedNote,
                          boolean canWork, boolean canEdit, List<FileView> files) {
    }

    public record AnswerView(String key, String label, String display, Object value) {
    }

    public record EventView(Instant at, String actor, String summary, List<String> changes, String note, int hiddenChanges) {
    }

    public record CaseView(UUID id, long number, String title, String status, int appVersion, int currentAppVersion,
                           String startedBy, Instant startedAt, List<StepView> steps, List<RunView> runs,
                           List<AnswerView> answers, List<EventView> events, boolean auditTrailIntact, boolean canReopen) {
    }

    public record ButtonsView(String submit, ReturnView sendBack, RejectView reject) {
    }

    public record ReturnView(String label, List<StepView> to, boolean commentRequired) {
    }

    public record RejectView(String label, boolean reasonRequired) {
    }

    public record AttachmentsView(boolean allowed, int maxFiles, List<FileView> files) {
    }

    public record FormView(String runId, UUID caseId, long caseNumber, String caseTitle, String status, Integer taskNumber,
                           String taskTitle, String taskDescription, String openedNote, boolean canWork, boolean editMode,
                           List<ResolvedForm.Section> sections, ButtonsView buttons, AttachmentsView attachments) {
    }

    public static EventView event(AuditEvent e, java.util.Set<String> visibleFields) {
        List<String> shown = e.changes().stream().filter(c -> visibleFields.contains(c.field())).map(AuditEvent.Change::sentence).toList();
        return new EventView(e.at(), e.actorName(), e.summary(), shown, e.note(), e.changes().size() - shown.size());
    }
}
