package io.workflowgod.server.cases;

import com.fasterxml.jackson.core.type.TypeReference;
import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.engine.Submission;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.server.Like;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Stores cases. Plain SQL, so it stays easy to read and to move to another database later. */
@Repository
public class CaseRepository {

    private final JdbcTemplate jdbc;

    /** Open team tasks this person has taken, and open tasks given to them by name, for when they are switched off. */
    public List<String> openTakenBy(String userId, Set<String> teams) {
        if (teams == null) {
            return jdbc.queryForList("select id from task_runs where status = 'OPEN' and claimed_by = ? and assigned_group is not null order by opened_at",
                    String.class, userId);
        }
        return jdbc.queryForList("select id from task_runs where status = 'OPEN' and claimed_by = ? and assigned_group = any (?) order by opened_at",
                String.class, userId, teams.toArray(String[]::new));
    }

    public int openAssignedTo(String userId) {
        Integer n = jdbc.queryForObject("select count(*) from task_runs r join cases c on c.id = r.case_id where r.status = 'OPEN' and c.status = 'ACTIVE'"
                + " and r.assigned_user = ? and (r.claimed_by is null or r.claimed_by = ?)", Integer.class, userId, userId);
        return n == null ? 0 : n;
    }

    public CaseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long nextCaseNumber() {
        return jdbc.queryForObject("select nextval('case_number_seq')", Long.class);
    }

    public record Loaded(CaseState state, int lockVersion) {
    }

    public Optional<Loaded> find(UUID id) {
        return jdbc.query("select state::text, lock_version from cases where id = ?",
                rs -> rs.next() ? Optional.of(new Loaded(fromJson(rs.getString(1)), rs.getInt(2))) : Optional.empty(), id);
    }

    public Optional<UUID> caseIdForRun(String runId) {
        return jdbc.query("select case_id from task_runs where id = ?",
                rs -> rs.next() ? Optional.of(rs.getObject(1, UUID.class)) : Optional.empty(), runId);
    }

    public void insert(CaseState s, Outcome out) {
        jdbc.update("""
                insert into cases (id, number, app_key, app_version, title, status, started_by, state, created_at, updated_at,
                                   workflow, parent_id, parent_step, item)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)""",
                UUID.fromString(s.id), s.number, s.appKey, s.appVersion, s.title, s.status.name(), s.startedBy, json(s),
                Timestamp.from(s.startedAt), Timestamp.from(s.updatedAt), s.workflow,
                s.parentId == null ? null : UUID.fromString(s.parentId), s.parentStep, s.item);
        afterChange(s, out);
    }

    /** Saves a changed case. Fails if someone else saved it first, so two people can't overwrite each other. */
    public void update(CaseState s, int expectedLockVersion, Outcome out) {
        int n = jdbc.update("""
                update cases set title = ?, status = ?, app_version = ?, state = ?::jsonb, lock_version = lock_version + 1, updated_at = ?
                where id = ? and lock_version = ?""",
                s.title, s.status.name(), s.appVersion, json(s), Timestamp.from(s.updatedAt), UUID.fromString(s.id), expectedLockVersion);
        if (n == 0) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Someone else changed this case at the same moment. Please reload and try again");
        }
        afterChange(s, out);
    }

    private void afterChange(CaseState s, Outcome out) {
        UUID caseId = UUID.fromString(s.id);
        List<Object[]> rows = new ArrayList<>();
        for (TaskRun r : s.runs) {
            rows.add(new Object[]{r.id, caseId, r.stepKey, r.taskKey, r.assignedGroup, r.assignedUser, r.claimedBy, r.status.name(),
                    Timestamp.from(r.openedAt), r.closedAt == null ? null : Timestamp.from(r.closedAt),
                    r.dueAt == null ? null : Timestamp.from(r.dueAt), r.reason == null ? "FLOW" : r.reason.name(),
                    r.escalateAt == null ? null : Timestamp.from(r.escalateAt)});
        }
        jdbc.batchUpdate("""
                insert into task_runs (id, case_id, step_key, task_key, assigned_group, assigned_user, claimed_by, status, opened_at, closed_at, due_at, reason,
                                       escalate_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (id) do update set status = excluded.status, closed_at = excluded.closed_at, claimed_by = excluded.claimed_by,
                    assigned_user = excluded.assigned_user, escalate_at = excluded.escalate_at""", rows);
        for (Submission sub : out.submissions()) {
            jdbc.update("""
                    insert into submissions (case_id, run_id, step_key, kind, actor_id, answers, note, created_at)
                    values (?, ?, ?, ?, ?, ?::jsonb, ?, ?)""",
                    caseId, sub.runId(), sub.stepKey(), sub.kind().name(), sub.actorId(), json(sub.answers()), sub.note(), Timestamp.from(sub.at()));
        }
        appendEvents(caseId, out.events());
    }

    private void appendEvents(UUID caseId, List<AuditEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        // Lock the case's last line so two saves can't both claim the same place in the chain.
        Map<String, Object> last = jdbc.query("select seq, hash from audit_events where case_id = ? order by seq desc limit 1 for update",
                rs -> rs.next() ? Map.of("seq", rs.getInt(1), "hash", rs.getString(2)) : Map.of(), caseId);
        int seq = last.isEmpty() ? 0 : (Integer) last.get("seq");
        String prev = last.isEmpty() ? null : (String) last.get("hash");
        for (AuditEvent e : events) {
            seq++;
            String changes = json(e.changes());
            String hash = sha256(String.join("|", String.valueOf(prev), caseId.toString(), String.valueOf(seq), e.type(),
                    String.valueOf(e.actorId()), e.summary(), changes, String.valueOf(e.note()), e.at().toString()));
            jdbc.update("""
                    insert into audit_events (case_id, seq, type, actor_id, actor_name, summary, changes, note, run_id, created_at, prev_hash, hash)
                    values (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)""",
                    caseId, seq, e.type(), e.actorId(), e.actorName(), e.summary(), changes, e.note(), e.runId(), Timestamp.from(e.at()), prev, hash);
            prev = hash;
        }
    }

    public List<AuditEvent> events(UUID caseId) {
        return jdbc.query("select type, actor_id, actor_name, summary, changes::text, note, run_id, created_at from audit_events where case_id = ? order by seq",
                (rs, i) -> new AuditEvent(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        fromJson(rs.getString(5), new TypeReference<List<AuditEvent.Change>>() {
                        }), rs.getString(6), rs.getString(7), rs.getTimestamp(8).toInstant()),
                caseId);
    }

    /** Recomputes every fingerprint in the case's trail. True when no line was changed or removed. */
    public boolean auditTrailIntact(UUID caseId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select seq, type, actor_id, summary, changes::text as changes, note, created_at, prev_hash, hash from audit_events where case_id = ? order by seq", caseId);
        String prev = null;
        int expectedSeq = 1;
        for (Map<String, Object> r : rows) {
            int seq = ((Number) r.get("seq")).intValue();
            String changes = json(fromJson((String) r.get("changes"), new TypeReference<List<AuditEvent.Change>>() {
            }));
            String at = ((Timestamp) r.get("created_at")).toInstant().toString();
            String expected = sha256(String.join("|", String.valueOf(prev), caseId.toString(), String.valueOf(seq), (String) r.get("type"),
                    String.valueOf(r.get("actor_id")), (String) r.get("summary"), changes, String.valueOf(r.get("note")), at));
            if (seq != expectedSeq++ || !expected.equals(r.get("hash")) || !Objects.equals(prev, r.get("prev_hash"))) {
                return false;
            }
            prev = (String) r.get("hash");
        }
        return true;
    }

    public record Summary(UUID id, long number, String appKey, String title, String status, String startedBy, Instant startedAt,
                          Instant updatedAt, UUID parentId, Long parentNumber, int openTasks) {
    }

    /** Who may see a case: admins every case; others the ones they started or have (had) a task in. */
    private static final String VISIBLE = """
            (? or c.started_by = ? or exists (select 1 from task_runs r where r.case_id = c.id
               and (r.assigned_group = any (?) or r.assigned_user = ? or r.claimed_by = ?)))""";

    /** Cases this person may see, newest change first, with optional filters. */
    public List<Summary> visibleCases(String userId, Set<String> groups, boolean admin, String app, String status, String q,
                                      boolean includeChildren, int offset, int limit) {
        StringBuilder sql = new StringBuilder("""
                select c.id, c.number, c.app_key, c.title, c.status, c.started_by, c.created_at, c.updated_at, c.parent_id, p.number,
                       (select count(*) from task_runs r where r.case_id = c.id and r.status = 'OPEN')
                from cases c left join cases p on p.id = c.parent_id where """).append(VISIBLE);
        List<Object> args = new ArrayList<>(List.of(admin, userId, groups.toArray(String[]::new), userId, userId));
        if (app != null && !app.isBlank()) {
            sql.append(" and c.app_key = ?");
            args.add(app);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" and c.status = ?");
            args.add(status.toUpperCase());
        }
        if (!includeChildren) {
            sql.append(" and c.parent_id is null");
        }
        if (q != null && !q.isBlank()) {
            String t = q.strip();
            if (t.matches("[0-9]{1,18}")) {
                sql.append(" and c.number = ?");
                args.add(Long.parseLong(t));
            } else {
                sql.append(" and c.title ilike ?");
                args.add(Like.anywhere(t));
            }
        }
        sql.append(" order by c.updated_at desc limit ? offset ?");
        args.add(Math.max(1, Math.min(limit, 500)));
        args.add(Math.max(0, offset));
        return jdbc.query(sql.toString(), (rs, i) -> new Summary(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8).toInstant(), rs.getObject(9, UUID.class),
                (Long) rs.getObject(10), rs.getInt(11)), args.toArray());
    }

    public record InboxItem(String runId, UUID caseId, long caseNumber, String caseTitle, String appKey, int appVersion, String taskKey,
                            String assignedGroup, String assignedUser, String claimedBy, Instant openedAt, Instant dueAt,
                            String reason, UUID parentId) {
    }

    /**
     * Open runs for this person: taken by them, assigned to them, or waiting in one of their groups'
     * queues (taken by someone else too, when {@code includeTaken}).
     */
    public List<InboxItem> inbox(String userId, Set<String> groups, boolean includeTaken, String app, int limit) {
        String sql = """
                select r.id, c.id, c.number, c.title, c.app_key, c.app_version, r.task_key, r.assigned_group, r.assigned_user, r.claimed_by,
                       r.opened_at, r.due_at, r.reason, c.parent_id
                from task_runs r join cases c on c.id = r.case_id
                where r.status = 'OPEN'
                  and (r.claimed_by = ? or r.assigned_user = ? or (r.assigned_group = any (?) and (? or r.claimed_by is null)))
                  and (? or c.app_key = ?)
                order by (r.claimed_by = ? or r.assigned_user = ?) desc nulls last, r.due_at nulls last, r.opened_at
                limit ?""";
        boolean anyApp = app == null || app.isBlank();
        return jdbc.query(sql, (rs, i) -> new InboxItem(rs.getString(1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getInt(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getTimestamp(11).toInstant(),
                        rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant(), rs.getString(13), rs.getObject(14, UUID.class)),
                userId, userId, groups.toArray(String[]::new), includeTaken, anyApp, anyApp ? "" : app, userId, userId, Math.max(1, Math.min(limit, 1000)));
    }

    /** Filters for the admins' Open work screen. Blank fields match everything. */
    public record WorkFilter(String app, String task, String holder, String group, boolean overdueOnly, boolean unheldOnly, String q) {
    }

    private static final String WORK_WHERE = """
            from task_runs r join cases c on c.id = r.case_id
            where r.status = 'OPEN' and c.status = 'ACTIVE'
              and (? or c.app_key = ?)
              and (? or r.task_key = ?)
              and (? or r.claimed_by = ? or (r.claimed_by is null and r.assigned_user = ?))
              and (? or r.assigned_group = ?)
              and (not ? or r.due_at < now())
              and (not ? or (r.claimed_by is null and r.assigned_user is null))
              and (? or c.title ilike ? escape '\\' or cast(c.number as text) = ?)""";

    private static Object[] workArgs(WorkFilter f) {
        boolean anyApp = blank(f.app()), anyTask = blank(f.task()), anyHolder = blank(f.holder()), anyGroup = blank(f.group()), anyQ = blank(f.q());
        String q = anyQ ? "" : f.q().strip();
        String like = Like.anywhere(q);
        return new Object[]{anyApp, anyApp ? "" : f.app(), anyTask, anyTask ? "" : f.task(), anyHolder, anyHolder ? "" : f.holder(),
                anyHolder ? "" : f.holder(), anyGroup, anyGroup ? "" : f.group(), f.overdueOnly(), f.unheldOnly(), anyQ, like, q.replaceFirst("^#", "")};
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    /** Every open task in running cases that matches, oldest due first. For admins only. */
    public List<InboxItem> openWork(WorkFilter f, int offset, int limit) {
        String sql = """
                select r.id, c.id, c.number, c.title, c.app_key, c.app_version, r.task_key, r.assigned_group, r.assigned_user, r.claimed_by,
                       r.opened_at, r.due_at, r.reason, c.parent_id
                """ + WORK_WHERE + """

                order by r.due_at nulls last, r.opened_at, r.id
                offset ? limit ?""";
        Object[] base = workArgs(f);
        Object[] args = Arrays.copyOf(base, base.length + 2);
        args[base.length] = Math.max(0, offset);
        args[base.length + 1] = Math.max(1, Math.min(limit, 500));
        return jdbc.query(sql, (rs, i) -> new InboxItem(rs.getString(1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4), rs.getString(5),
                rs.getInt(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getTimestamp(11).toInstant(),
                rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant(), rs.getString(13), rs.getObject(14, UUID.class)), args);
    }

    public int countOpenWork(WorkFilter f) {
        Integer n = jdbc.queryForObject("select count(*) " + WORK_WHERE, Integer.class, workArgs(f));
        return n == null ? 0 : n;
    }

    public record Counts(int mine, int queue, int overdue) {
    }

    public Counts counts(String userId, Set<String> groups) {
        return jdbc.queryForObject("""
                select count(*) filter (where r.claimed_by = ? or r.assigned_user = ?),
                       count(*) filter (where r.claimed_by is null and r.assigned_group = any (?)),
                       count(*) filter (where r.due_at < now())
                from task_runs r
                where r.status = 'OPEN' and (r.claimed_by = ? or r.assigned_user = ? or (r.assigned_group = any (?) and r.claimed_by is null))""",
                (rs, i) -> new Counts(rs.getInt(1), rs.getInt(2), rs.getInt(3)),
                userId, userId, groups.toArray(String[]::new), userId, userId, groups.toArray(String[]::new));
    }

    public boolean canSee(UUID caseId, String userId, Set<String> groups, boolean admin) {
        if (admin) {
            return true;
        }
        Boolean ok = jdbc.queryForObject("select exists (select 1 from cases c where c.id = ? and " + VISIBLE + ")",
                Boolean.class, caseId, false, userId, groups.toArray(String[]::new), userId, userId);
        return Boolean.TRUE.equals(ok);
    }

    public record OnVersion(UUID id, int version) {
    }

    /** Running top-level cases of an app that follow an older version than the current one. */
    public List<OnVersion> runningOnOlderVersions(String appKey, int currentVersion) {
        return jdbc.query("""
                select id, app_version from cases
                where app_key = ? and parent_id is null and status = 'ACTIVE' and app_version < ?
                order by app_version, number""",
                (rs, i) -> new OnVersion(rs.getObject(1, UUID.class), rs.getInt(2)), appKey, currentVersion);
    }

    public record ChildRow(UUID id, long number, String title, String status, String parentStep, Integer item, int openTasks) {
    }

    public List<ChildRow> children(UUID parentId) {
        return jdbc.query("""
                select c.id, c.number, c.title, c.status, c.parent_step, c.item,
                       (select count(*) from task_runs r where r.case_id = c.id and r.status = 'OPEN')
                from cases c where c.parent_id = ? order by c.number""",
                (rs, i) -> new ChildRow(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        (Integer) rs.getObject(6), rs.getInt(7)), parentId);
    }

    public record CaseRef(UUID id, long number, String title) {
    }

    public Optional<CaseRef> ref(UUID id) {
        return jdbc.query("select id, number, title from cases where id = ?",
                rs -> rs.next() ? Optional.of(new CaseRef(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3))) : Optional.empty(), id);
    }

    /** Open runs whose escalation time has passed. */
    public List<String> escalationsDue(int limit) {
        return jdbc.queryForList("select id from task_runs where status = 'OPEN' and escalate_at < now() order by escalate_at limit ?",
                String.class, limit);
    }

    /** Tries a failed escalation again later, so it doesn't hold up the others. */
    public void postponeEscalation(String runId) {
        jdbc.update("update task_runs set escalate_at = now() + interval '1 hour' where id = ?", runId);
    }

    /** Open runs past their due time that nobody has been told about yet. */
    public record Overdue(String runId, UUID caseId, String appKey, int appVersion, String caseTitle, String taskKey, String assignedGroup,
                          String assignedUser, String claimedBy, Instant dueAt) {
    }

    public List<Overdue> overdueToNotify(int limit) {
        return jdbc.query("""
                select r.id, c.id, c.app_key, c.app_version, c.title, r.task_key, r.assigned_group, r.assigned_user, r.claimed_by, r.due_at
                from task_runs r join cases c on c.id = r.case_id
                where r.status = 'OPEN' and r.due_at < now() and r.overdue_notified_at is null
                order by r.due_at limit ? for update of r skip locked""",
                (rs, i) -> new Overdue(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getString(8), rs.getString(9), rs.getTimestamp(10).toInstant()), limit);
    }

    public void markOverdueNotified(String runId) {
        jdbc.update("update task_runs set overdue_notified_at = now() where id = ?", runId);
    }

    /** File ids that really belong to a case, so answers can only point at the case's own uploads. */
    public Set<UUID> fileIdsOfCase(UUID caseId) {
        return new HashSet<>(jdbc.queryForList("select id from files where case_id = ?", UUID.class, caseId));
    }

    // ---------------------------------------------------------------- files

    public record StoredFile(UUID id, UUID caseId, String runId, String name, String contentType, long size, String storagePath, String uploadedBy) {
    }

    public void insertFile(StoredFile f) {
        jdbc.update("insert into files (id, case_id, run_id, name, content_type, size_bytes, storage_path, uploaded_by) values (?, ?, ?, ?, ?, ?, ?, ?)",
                f.id(), f.caseId(), f.runId(), f.name(), f.contentType(), f.size(), f.storagePath(), f.uploadedBy());
    }

    public Optional<StoredFile> file(UUID id) {
        return jdbc.query("select id, case_id, run_id, name, content_type, size_bytes, storage_path, uploaded_by from files where id = ?",
                rs -> rs.next() ? Optional.of(new StoredFile(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getLong(6), rs.getString(7), rs.getString(8))) : Optional.empty(), id);
    }

    public List<StoredFile> files(UUID caseId) {
        return jdbc.query("select id, case_id, run_id, name, content_type, size_bytes, storage_path, uploaded_by from files where case_id = ? order by created_at",
                (rs, i) -> new StoredFile(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getLong(6), rs.getString(7), rs.getString(8)), caseId);
    }

    // ---------------------------------------------------------------- json

    private static String json(Object o) {
        try {
            return Yaml.JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static CaseState fromJson(String s) {
        try {
            return Yaml.JSON.readValue(s, CaseState.class);
        } catch (Exception e) {
            throw new IllegalStateException("Could not read a saved case", e);
        }
    }

    private static <T> T fromJson(String s, TypeReference<T> type) {
        try {
            return Yaml.JSON.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
