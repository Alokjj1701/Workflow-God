package io.workflowgod.server.cases;

import com.fasterxml.jackson.core.type.TypeReference;
import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.engine.Submission;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.load.Yaml;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Stores cases. Plain SQL, so it stays easy to read and to move to another database later. */
@Repository
public class CaseRepository {

    private final JdbcTemplate jdbc;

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
                insert into cases (id, number, app_key, app_version, title, status, started_by, state, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)""",
                UUID.fromString(s.id), s.number, s.appKey, s.appVersion, s.title, s.status.name(), s.startedBy, json(s),
                Timestamp.from(s.startedAt), Timestamp.from(s.updatedAt));
        afterChange(s, out);
    }

    /** Saves a changed case. Fails if someone else saved it first, so two people can't overwrite each other. */
    public void update(CaseState s, int expectedLockVersion, Outcome out) {
        int n = jdbc.update("""
                update cases set title = ?, status = ?, state = ?::jsonb, lock_version = lock_version + 1, updated_at = ?
                where id = ? and lock_version = ?""",
                s.title, s.status.name(), json(s), Timestamp.from(s.updatedAt), UUID.fromString(s.id), expectedLockVersion);
        if (n == 0) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Someone else changed this case at the same moment. Please reload and try again");
        }
        afterChange(s, out);
    }

    private void afterChange(CaseState s, Outcome out) {
        UUID caseId = UUID.fromString(s.id);
        for (TaskRun r : s.runs) {
            jdbc.update("""
                    insert into task_runs (id, case_id, step_key, task_key, assigned_group, status, opened_at, closed_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?)
                    on conflict (id) do update set status = excluded.status, closed_at = excluded.closed_at""",
                    r.id, caseId, r.stepKey, r.taskKey, r.assignedGroup, r.status.name(), Timestamp.from(r.openedAt),
                    r.closedAt == null ? null : Timestamp.from(r.closedAt));
        }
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
            if (seq != expectedSeq++ || !expected.equals(r.get("hash")) || !java.util.Objects.equals(prev, r.get("prev_hash"))) {
                return false;
            }
            prev = (String) r.get("hash");
        }
        return true;
    }

    public record Summary(UUID id, long number, String title, String status, String startedBy, java.time.Instant startedAt, java.time.Instant updatedAt) {
    }

    /** Cases this person may see: ones they started, ones with a task for their groups, or every case for admins. */
    public List<Summary> visibleCases(String userId, Set<String> groups, boolean admin) {
        String[] g = groups.toArray(String[]::new);
        return jdbc.query("""
                select c.id, c.number, c.title, c.status, c.started_by, c.created_at, c.updated_at from cases c
                where ? or c.started_by = ? or exists (select 1 from task_runs r where r.case_id = c.id and r.assigned_group = any (?))
                order by c.updated_at desc limit 200""",
                (rs, i) -> new Summary(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getTimestamp(6).toInstant(), rs.getTimestamp(7).toInstant()),
                admin, userId, g);
    }

    public record InboxItem(String runId, UUID caseId, long caseNumber, String caseTitle, String taskKey, String assignedGroup, java.time.Instant openedAt) {
    }

    public List<InboxItem> inbox(Set<String> groups) {
        String[] g = groups.toArray(String[]::new);
        return jdbc.query("""
                select r.id, c.id, c.number, c.title, r.task_key, r.assigned_group, r.opened_at
                from task_runs r join cases c on c.id = r.case_id
                where r.status = 'OPEN' and r.assigned_group = any (?)
                order by r.opened_at""",
                (rs, i) -> new InboxItem(rs.getString(1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getTimestamp(7).toInstant()),
                (Object) g);
    }

    public boolean canSee(UUID caseId, String userId, Set<String> groups, boolean admin) {
        if (admin) {
            return true;
        }
        Boolean ok = jdbc.queryForObject("""
                select exists (select 1 from cases c where c.id = ? and (c.started_by = ?
                  or exists (select 1 from task_runs r where r.case_id = c.id and r.assigned_group = any (?))))""",
                Boolean.class, caseId, userId, groups.toArray(String[]::new));
        return Boolean.TRUE.equals(ok);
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
