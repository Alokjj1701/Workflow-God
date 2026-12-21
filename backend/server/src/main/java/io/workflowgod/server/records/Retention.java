package io.workflowgod.server.records;

import io.workflowgod.server.WgProperties;
import io.workflowgod.server.auth.Directory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Removes finished cases once they are older than the organisation keeps them
 * ({@code workflow-god.retention.finished-case-days}). A case goes only with its whole family: the
 * top case and every sub-case must be finished, and the newest change in the family must be older
 * than the limit, and no case in the family may be on hold. Everything about it goes: tasks, answers, history, comments, notifications and files.
 * Off unless the setting is above 0. Each removal run is recorded in admin History.
 */
@Service
public class Retention {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);
    private static final int BATCH = 200;

    public record Status(int days, boolean on, int dueNow, Instant oldestFinished, int onHold) {
    }

    public record Hold(boolean onHold, String reason, String by, Instant at) {
    }

    /** Puts a case on hold, or takes it off. Returns its number and title for the history line. */
    public String setHold(java.util.UUID caseId, boolean hold, String reason, String by) {
        String r = reason == null ? "" : reason.strip();
        if (hold && r.isEmpty()) {
            throw new io.workflowgod.core.engine.EngineException(io.workflowgod.core.engine.EngineException.Kind.INVALID,
                    "Say why the case is on hold", java.util.Map.of("reason", "Required"));
        }
        if (r.length() > 500) {
            throw new io.workflowgod.core.engine.EngineException(io.workflowgod.core.engine.EngineException.Kind.INVALID, "Keep the reason under 500 characters");
        }
        String label = jdbc.query("update cases set on_hold = ?, hold_reason = ?, hold_by = ?, hold_at = case when ? then now() else null end "
                        + "where id = ? returning '#' || number || ' ' || title",
                rs -> rs.next() ? rs.getString(1) : null, hold, hold ? r : null, hold ? by : null, hold, caseId);
        if (label == null) {
            throw new io.workflowgod.core.engine.EngineException(io.workflowgod.core.engine.EngineException.Kind.NOT_FOUND, "There is no such case");
        }
        return label;
    }

    public Hold hold(java.util.UUID caseId) {
        return jdbc.query("select on_hold, hold_reason, hold_by, hold_at from cases where id = ?",
                rs -> rs.next() ? new Hold(rs.getBoolean(1), rs.getString(2), rs.getString(3) == null ? null : directory.name(rs.getString(3)),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant()) : null, caseId);
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final RetentionProperties settings;
    private final WgProperties props;
    private final Directory directory;

    public Retention(JdbcTemplate jdbc, TransactionTemplate tx, RetentionProperties settings, WgProperties props, Directory directory) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.settings = settings;
        this.props = props;
        this.directory = directory;
    }

    // Families (a top case and all its sub-cases) where every case is finished and nothing changed recently.
    private static final String DUE = """
            with recursive fam (root, id) as (
                select id, id from cases where parent_id is null
                union all
                select f.root, c.id from cases c join fam f on c.parent_id = f.id
            )
            select f.root from fam f join cases c on c.id = f.id
            group by f.root
            having bool_and(c.status in ('COMPLETED', 'REJECTED', 'CANCELLED')) and not bool_or(c.on_hold)
               and max(c.updated_at) < now() - make_interval(days => ?)
            order by max(c.updated_at)
            """;

    public Status status() {
        Instant oldest = jdbc.query("select min(updated_at) from cases where parent_id is null and status in ('COMPLETED', 'REJECTED', 'CANCELLED')",
                rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : null);
        int due = settings.on() ? jdbc.queryForList(DUE, UUID.class, settings.days()).size() : 0;
        Integer held = jdbc.queryForObject("select count(*) from cases where on_hold", Integer.class);
        return new Status(settings.days(), settings.on(), due, oldest, held == null ? 0 : held);
    }

    /** Removes due families, a batch at a time, each in its own transaction. Returns how many top cases went. */
    public int run(String actorId) {
        if (!settings.on()) {
            return 0;
        }
        int removed = 0;
        List<UUID> roots;
        do {
            roots = jdbc.queryForList(DUE + " limit " + BATCH, UUID.class, settings.days());
            for (UUID root : roots) {
                List<UUID> family = tx.execute(t -> removeFamily(root));
                if (family != null) {
                    family.forEach(this::deleteFiles);
                    removed++;
                }
            }
        } while (roots.size() == BATCH);
        if (removed > 0) {
            directory.log(actorId, "cases.purged", null, removed + (removed == 1 ? " finished case" : " finished cases")
                    + " older than " + settings.days() + " days removed, with sub-cases, history and files");
            log.info("Retention: removed {} finished case(s) older than {} days", removed, settings.days());
        }
        return removed;
    }

    private List<UUID> removeFamily(UUID root) {
        List<UUID> family = jdbc.queryForList("""
                with recursive fam (id, depth) as (
                    select id, 0 from cases where id = ?
                    union all
                    select c.id, f.depth + 1 from cases c join fam f on c.parent_id = f.id
                )
                select id from fam order by depth desc""", UUID.class, root);
        // Check again inside the transaction: a case may have been reopened since the list was read.
        Integer open = jdbc.queryForObject("select count(*) from cases where id = any (?) and (on_hold or status not in ('COMPLETED', 'REJECTED', 'CANCELLED'))",
                Integer.class, (Object) family.toArray(UUID[]::new));
        if (open != null && open > 0) {
            return null;
        }
        UUID[] ids = family.toArray(UUID[]::new);
        jdbc.update("delete from notification_outbox where notification_id in (select id from notifications where case_id = any (?))", (Object) ids);
        jdbc.update("delete from notifications where case_id = any (?)", (Object) ids);
        jdbc.update("delete from case_comments where case_id = any (?)", (Object) ids);
        jdbc.update("delete from files where case_id = any (?)", (Object) ids);
        jdbc.update("delete from submissions where case_id = any (?)", (Object) ids);
        jdbc.update("delete from audit_events where case_id = any (?)", (Object) ids);
        jdbc.update("delete from task_runs where case_id = any (?)", (Object) ids);
        for (UUID id : family) {
            jdbc.update("delete from cases where id = ?", id);
        }
        return family;
    }

    private void deleteFiles(UUID caseId) {
        Path dir = props.filePath().resolve(caseId.toString()).normalize();
        if (!dir.startsWith(props.filePath()) || !Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Retention: could not delete {}", p);
                }
            });
        } catch (IOException e) {
            log.warn("Retention: could not read {}", dir);
        }
    }
}
