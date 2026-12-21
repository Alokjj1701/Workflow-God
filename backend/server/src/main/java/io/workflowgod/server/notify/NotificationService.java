package io.workflowgod.server.notify;

import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.engine.CaseFlow;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.auth.Directory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Turns what happened to cases into notifications: a row in each person's in-app inbox, and an
 * outbox message for every channel they get (email today). Called inside the same transaction as
 * the change, so a notification exists exactly when the change was saved; the
 * {@link OutboxWorker} sends the outbox afterwards, retrying on failure.
 *
 * <p>Who hears about what:
 * <ul>
 *   <li>a task opens: its person, or everyone in its group's queue (task, sent back, reopened);</li>
 *   <li>an admin gives a task to someone: that person;</li>
 *   <li>a case is completed or rejected: the person who started it;</li>
 *   <li>a task passes its due time: whoever has it, or its group ({@link SlaWatcher}).</li>
 * </ul>
 * Nobody is told about their own action.
 */
@Service
public class NotificationService {

    public record Notice(long id, String kind, String title, String body, UUID caseId, String runId, Instant createdAt, Instant readAt) {
    }

    private final JdbcTemplate jdbc;
    private final Directory directory;
    private final AppRegistry apps;
    private final WgProperties props;
    private final String clientUrl;

    public NotificationService(JdbcTemplate jdbc, Directory directory, AppRegistry apps, WgProperties props,
                               @Value("${workflow-god.client-url:http://localhost:5173}") String clientUrl) {
        this.jdbc = jdbc;
        this.directory = directory;
        this.apps = apps;
        this.props = props;
        this.clientUrl = clientUrl.replaceAll("/+$", "");
    }

    public void afterChange(List<CaseFlow.Touched> touched, User actor) {
        for (CaseFlow.Touched t : touched) {
            CaseState s = t.state();
            for (AuditEvent e : t.outcome().events()) {
                switch (e.type()) {
                    case "task.opened" -> s.run(e.runId()).ifPresent(r -> taskOpened(s, r, actor));
                    case "task.assigned" -> s.run(e.runId()).ifPresent(r -> {
                        if (r.claimedBy != null && !r.claimedBy.equals(actor.id())) {
                            send(List.of(r.claimedBy), "assigned", "A task was given to you: " + taskTitle(s, r),
                                    s.title + "\n" + e.summary() + (e.note() == null ? "" : "\nNote: " + e.note()), s, r, true);
                        }
                    });
                    case "task.escalated" -> s.run(e.runId()).ifPresent(r -> escalated(s, r));
                    case "case.completed" -> {
                        if (s.parentId == null && !s.startedBy.equals(actor.id())) {
                            send(List.of(s.startedBy), "completed", s.title + " is complete", "Everything is done.", s, null, true);
                        }
                    }
                    case "case.rejected" -> {
                        if (s.parentId == null && !s.startedBy.equals(actor.id())) {
                            send(List.of(s.startedBy), "rejected", s.title + " was rejected",
                                    e.summary() + (e.note() == null ? "" : "\nReason: " + e.note()), s, null, true);
                        }
                    }
                    default -> {
                    }
                }
            }
        }
    }

    private void taskOpened(CaseState s, TaskRun r, User actor) {
        String task = taskTitle(s, r);
        String kind;
        String title;
        switch (r.reason == null ? TaskRun.Reason.FLOW : r.reason) {
            case RETURNED -> {
                kind = "returned";
                title = "Sent back: " + task;
            }
            case REOPENED -> {
                kind = "reopened";
                title = "Reopened: " + task;
            }
            default -> {
                kind = "assigned";
                title = "New task: " + task;
            }
        }
        StringBuilder body = new StringBuilder(s.title);
        if (r.openedNote != null) {
            body.append("\n").append(r.openedNote);
        }
        if (r.dueAt != null) {
            body.append("\nDue ").append(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z").withZone(props.zone()).format(r.dueAt));
        }
        List<String> to = new ArrayList<>();
        boolean group = false;
        if (r.assignedUser != null) {
            to.add(r.assignedUser);
        } else if (r.assignedGroup != null) {
            directory.members(r.assignedGroup).forEach(p -> to.add(p.id()));
            group = true;
            body.append("\nIt is in the queue for ").append(r.assignedGroup).append(". Take it so others know you are on it.");
        }
        to.remove(actor.id());
        send(to, kind, title, body.toString(), s, r, !group || props.emailGroups());
    }

    private void escalated(CaseState s, TaskRun r) {
        TaskDef t = apps.engine(s.appKey, s.appVersion).app().task(r.taskKey);
        if (t == null || t.escalate() == null) {
            return;
        }
        List<String> to = new ArrayList<>();
        if (t.escalate().group() != null) {
            directory.members(t.escalate().group()).forEach(p -> to.add(p.id()));
        } else {
            to.add(s.startedBy);
        }
        String holder = r.claimedBy != null ? directory.name(r.claimedBy) : r.assignedUser != null ? directory.name(r.assignedUser)
                : "the " + r.assignedGroup + " queue (nobody has taken it)";
        String due = r.dueAt == null ? "" : "\nIt was due " + DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z").withZone(props.zone()).format(r.dueAt) + ".";
        send(to, "escalated", "Overdue and escalated: " + t.title(), s.title + "\nIt is with " + holder + "." + due, s, r, true);
    }

    /** Overdue reminder, from the SLA watcher. */
    public void overdue(String runId, UUID caseId, String caseTitle, String taskTitle, String assignedGroup, String assignedUser, String claimedBy) {
        List<String> to = new ArrayList<>();
        if (claimedBy != null) {
            to.add(claimedBy);
        } else if (assignedUser != null) {
            to.add(assignedUser);
        } else if (assignedGroup != null) {
            directory.members(assignedGroup).forEach(p -> to.add(p.id()));
        }
        insert(to, "overdue", "Overdue: " + taskTitle, caseTitle + "\nThis task is past its due time.", caseId, runId, true);
    }

    /** Tells people someone mentioned them in a comment, in the app and by email if they want email. */
    public void mentioned(List<String> userIds, String authorName, String caseLabel, String excerpt, UUID caseId, String runId) {
        insert(userIds, "mentioned", authorName + " mentioned you", caseLabel + "\n\n" + excerpt, caseId, runId, true);
    }

    private void send(List<String> userIds, String kind, String title, String body, CaseState s, TaskRun r, boolean email) {
        insert(userIds, kind, title, body, UUID.fromString(s.id), r == null ? null : r.id, email);
    }

    private void insert(List<String> userIds, String kind, String title, String body, UUID caseId, String runId, boolean email) {
        Map<String, Boolean> unique = new LinkedHashMap<>();
        userIds.forEach(u -> unique.put(u, true));
        String link = clientUrl + (runId != null ? "/#/task/" + runId : "/#/case/" + caseId);
        for (String userId : unique.keySet()) {
            Directory.Person p = directory.find(userId).orElse(null);
            if (p == null || !p.active()) {
                continue;
            }
            GeneratedKeyHolder key = new GeneratedKeyHolder();
            jdbc.update(c -> {
                PreparedStatement ps = c.prepareStatement("insert into notifications (user_id, kind, title, body, case_id, run_id) values (?, ?, ?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, userId);
                ps.setString(2, kind);
                ps.setString(3, title);
                ps.setString(4, body);
                ps.setObject(5, caseId);
                ps.setString(6, runId);
                return ps;
            }, key);
            long id = ((Number) key.getKeys().get("id")).longValue();
            if (email && p.emailNotifications() && p.email() != null) {
                jdbc.update("insert into notification_outbox (notification_id, channel, recipient, subject, body) values (?, 'email', ?, ?, ?)",
                        id, p.email(), title, "Hello " + p.name() + ",\n\n" + body + "\n\nOpen it: " + link + "\n\nWorkflow God");
            }
        }
    }

    private String taskTitle(CaseState s, TaskRun r) {
        TaskDef t = apps.engine(s.appKey, s.appVersion).app().task(r.taskKey);
        return t == null ? r.taskKey : t.title();
    }

    // ---------------------------------------------------------------- the inbox

    public List<Notice> list(String userId, boolean unreadOnly, int limit) {
        return jdbc.query("select id, kind, title, body, case_id, run_id, created_at, read_at from notifications where user_id = ?"
                        + (unreadOnly ? " and read_at is null" : "") + " order by created_at desc, id desc limit ?",
                (rs, i) -> new Notice(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, UUID.class), rs.getString(6),
                        rs.getTimestamp(7).toInstant(), rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant()),
                userId, Math.max(1, Math.min(limit, 200)));
    }

    public int unreadCount(String userId) {
        Integer n = jdbc.queryForObject("select count(*) from notifications where user_id = ? and read_at is null", Integer.class, userId);
        return n == null ? 0 : n;
    }

    public void markRead(String userId, long id) {
        jdbc.update("update notifications set read_at = now() where id = ? and user_id = ? and read_at is null", id, userId);
    }

    public void markAllRead(String userId) {
        jdbc.update("update notifications set read_at = now() where user_id = ? and read_at is null", userId);
    }
}
