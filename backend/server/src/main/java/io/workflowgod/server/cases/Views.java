package io.workflowgod.server.cases;

import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.form.ResolvedForm;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** What the API sends to the browser. Hidden answers are never put in these. */
public final class Views {

    private Views() {
    }

    public record AppRef(String key, String name, String description, boolean canStart, String category, boolean paused, boolean retired) {
    }

    public record Me(String id, String name, String email, List<String> groups, boolean admin, boolean canStart, String role,
                     boolean mustChangePassword, boolean emailNotifications, boolean test, List<AppRef> apps, AwayView away, String workspace, boolean welcomed,
                     String currency) {
    }

    /** An out-of-office period: from and to which day, and who covers. */
    public record AwayView(LocalDate startsOn, LocalDate endsOn, String delegateId, String delegateName, String note, boolean now) {
    }

    public record PersonRef(String id, String name) {
    }

    public record AppInfoView(String key, String name, String description, int version, String fingerprint, List<TaskInfo> tasks) {
    }

    public record TaskInfo(String key, Integer number, String title, String group) {
    }

    public record CaseSummaryView(UUID id, long number, String appKey, String appName, String title, String status, String startedBy,
                                  Instant startedAt, Instant updatedAt, UUID parentId, Long parentNumber, int openTasks) {
    }

    public record InboxView(String runId, UUID caseId, long caseNumber, String caseTitle, String appKey, String appName, String taskTitle,
                            Integer taskNumber, String group, String assignee, String claimedBy, boolean mine, boolean canClaim,
                            Instant openedAt, Instant dueAt, boolean overdue, String reason, boolean subCase) {
    }

    public record Counts(int mine, int queue, int overdue, int unreadNotifications) {
    }

    public record StepView(String key, Integer number, String title, String group, String status, String kind) {
    }

    public record FileView(UUID id, String name, long size, String runId) {
    }

    public record RunView(String id, String stepKey, Integer taskNumber, String taskTitle, String group, String assignee, String status,
                          String reason, Instant openedAt, String openedNote, Instant dueAt, boolean overdue, String claimedBy,
                          Instant closedAt, String closedBy, String closedNote,
                          boolean canWork, boolean canEdit, boolean canClaim, boolean canRelease, boolean canAssign, List<FileView> files) {
    }

    public record AnswerView(String key, String label, String display, Object value, String type, List<ColumnView> columns) {
    }

    public record ColumnView(String key, String label, String type) {
    }

    public record EventView(Instant at, String actor, String summary, List<String> changes, String note, int hiddenChanges) {
    }

    public record CaseRefView(UUID id, long number, String title) {
    }

    public record ChildView(UUID id, long number, String title, String status, String stepKey, String stepTitle, Integer item, int openTasks) {
    }

    public record CaseView(UUID id, long number, String appKey, String appName, String title, String status, int appVersion, int currentAppVersion,
                           String startedBy, Instant startedAt, List<StepView> steps, List<RunView> runs,
                           List<AnswerView> answers, List<EventView> events, boolean auditTrailIntact, boolean canReopen,
                           CaseRefView parent, List<ChildView> children, UpgradeView upgrade) {
    }

    /** For admins, on a case that follows an older version: whether it can move to the newest one. */
    public record UpgradeView(int toVersion, boolean canMove, String reason) {
    }

    public record ChangeView(String kind, String sentence) {
    }

    public record BlockedView(UUID id, long number, String title, String reason) {
    }

    /** Running cases on one older version, what changed since, and how many can move. */
    public record VersionPlanView(int version, String overall, String advice, List<ChangeView> changes, int cases, int movable, List<BlockedView> blocked) {
    }

    public record UpgradePlanView(String appKey, String appName, int currentVersion, List<VersionPlanView> versions) {
    }

    public record UpgradeResultView(int moved, int kept) {
    }

    public record ButtonsView(String submit, ReturnView sendBack, RejectView reject) {
    }

    public record ReturnView(String label, List<StepView> to, boolean commentRequired) {
    }

    public record RejectView(String label, boolean reasonRequired) {
    }

    public record AttachmentsView(boolean allowed, int maxFiles, List<FileView> files, int maxMb) {
    }

    public record FormView(String runId, UUID caseId, long caseNumber, String caseTitle, String appName, String status, Integer taskNumber,
                           String taskTitle, String taskDescription, String openedNote, boolean canWork, boolean editMode,
                           String assignee, String claimedBy, boolean canClaim, boolean canRelease, Instant dueAt, boolean overdue,
                           List<ResolvedForm.Section> sections, ButtonsView buttons, AttachmentsView attachments, CaseRefView parent) {
    }

    public static EventView event(AuditEvent e, Set<String> visibleFields) {
        List<String> shown = e.changes().stream().filter(c -> visibleFields.contains(c.field())).map(AuditEvent.Change::sentence).toList();
        return new EventView(e.at(), e.actorName(), e.summary(), shown, e.note(), e.changes().size() - shown.size());
    }

    /** One open task on the admins' Open work screen. */
    public record WorkItemView(String runId, UUID caseId, long caseNumber, String caseTitle, String appKey, String appName, String taskKey,
                               String taskTitle, Integer taskNumber, String group, String holderId, String holder, Instant openedAt,
                               Instant dueAt, boolean overdue, boolean subCase) {
    }

    public record WorkPageView(List<WorkItemView> items, int total) {
    }

    public record SkippedView(String runId, String reason) {
    }

    /** What a bulk action did: how many tasks changed and why the others didn't. */
    public record BulkResultView(int done, List<SkippedView> skipped) {
    }

    /** A comment on a case; {@code runId} and {@code taskTitle} when it is about one task. */
    public record CommentView(long id, String authorId, String author, String runId, String taskTitle, String body,
                              List<PersonRef> mentions, Instant at) {
    }

    /** A comment just added, and anyone it named who can't see the case (so wasn't told). */
    public record CommentPostView(CommentView comment, List<PersonRef> notTold) {
    }
}
