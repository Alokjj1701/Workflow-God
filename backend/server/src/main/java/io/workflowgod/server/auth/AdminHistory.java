package io.workflowgod.server.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Who did what outside of cases: people added, changed or switched off, passwords reset, accounts
 * locked, designs published, cases moved to a new version, Claude keys and tokens. Each entry is
 * chained to the one before it with a hash, so the history can be checked for changes.
 */
@Repository
public class AdminHistory {

    /** Plain words for each kind of entry, and the group it is filed under on the History screen. */
    public static final Map<String, String[]> ACTIONS = Map.ofEntries(
            Map.entry("admin.bootstrapped", new String[]{"security", "The first admin was made"}),
            Map.entry("password.changed", new String[]{"security", "Changed their password"}),
            Map.entry("password.reset", new String[]{"security", "Gave a new temporary password"}),
            Map.entry("sessions.ended", new String[]{"security", "Signed out everywhere"}),
            Map.entry("user.locked", new String[]{"security", "Account locked after wrong passwords"}),
            Map.entry("user.created", new String[]{"people", "Added a person"}),
            Map.entry("user.updated", new String[]{"people", "Changed a person"}),
            Map.entry("user.activated", new String[]{"people", "Switched a person on"}),
            Map.entry("user.deactivated", new String[]{"people", "Switched a person off"}),
            Map.entry("users.imported", new String[]{"people", "Loaded people from a CSV file"}),
            Map.entry("users.test_deleted", new String[]{"people", "Removed test people"}),
            Map.entry("user.away", new String[]{"people", "Set out of office"}),
            Map.entry("user.back", new String[]{"people", "Ended out of office"}),
            Map.entry("design.published", new String[]{"designs", "Published a design"}),
            Map.entry("app.created", new String[]{"designs", "Made a new workflow"}),
            Map.entry("workspace.named", new String[]{"security", "Named the workspace"}),
            Map.entry("workspace.currency", new String[]{"security", "Changed the currency"}),
            Map.entry("app.exported", new String[]{"designs", "Downloaded a workflow"}),
            Map.entry("app.settings", new String[]{"designs", "Changed how a workflow is looked after"}),
            Map.entry("cases.moved", new String[]{"cases", "Moved running cases to a new version"}),
            Map.entry("case.reopened", new String[]{"cases", "Reopened a case"}),
            Map.entry("case.exported", new String[]{"cases", "Exported a case"}),
            Map.entry("cases.exported", new String[]{"cases", "Exported cases as CSV"}),
            Map.entry("cases.purged", new String[]{"cases", "Removed old finished cases"}),
            Map.entry("case.held", new String[]{"cases", "Put a case on hold"}),
            Map.entry("case.unheld", new String[]{"cases", "Took a case off hold"}),
            Map.entry("task.assigned", new String[]{"cases", "Gave a task to someone"}),
            Map.entry("tasks.reassigned", new String[]{"cases", "Gave many tasks to someone"}),
            Map.entry("tasks.released", new String[]{"cases", "Put tasks back in team queues"}),
            Map.entry("apikey.saved", new String[]{"security", "Saved a Claude API key"}),
            Map.entry("apikey.removed", new String[]{"security", "Removed a Claude API key"}),
            Map.entry("token.created", new String[]{"security", "Made a Claude Desktop or Code token"}),
            Map.entry("token.revoked", new String[]{"security", "Revoked a Claude Desktop or Code token"}),
            Map.entry("apitoken.created", new String[]{"security", "Made an access token for another system"}),
            Map.entry("apitoken.revoked", new String[]{"security", "Revoked an access token"}),
            Map.entry("webhook.created", new String[]{"security", "Added a webhook"}),
            Map.entry("webhook.changed", new String[]{"security", "Switched a webhook on or off"}),
            Map.entry("webhook.removed", new String[]{"security", "Removed a webhook"}));

    public record Entry(long id, Instant at, String actorId, String action, String targetId, String detail) {
        public String group() {
            String[] a = ACTIONS.get(action);
            return a == null ? "other" : a[0];
        }

        public String label() {
            String[] a = ACTIONS.get(action);
            return a == null ? action : a[1];
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public AdminHistory(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public void log(String actor, String action, String target, String detail) {
        tx.executeWithoutResult(t -> {
            // One writer at a time, so two entries can't both follow the same line.
            jdbc.queryForObject("select pg_advisory_xact_lock(732114)", Object.class);
            String prev = jdbc.query("select hash from directory_events where hash is not null order by id desc limit 1",
                    rs -> rs.next() ? rs.getString(1) : null);
            Instant at = Instant.now().truncatedTo(ChronoUnit.MICROS);
            String hash = hash(prev, at, actor, action, target, detail);
            jdbc.update("insert into directory_events (at, actor_id, action, target_id, detail, prev_hash, hash) values (?, ?, ?, ?, ?, ?, ?)",
                    Timestamp.from(at), actor, action, target, detail, prev, hash);
        });
    }

    /** Newest first. {@code group} is people, designs, cases or security; {@code q} searches who, what and details. */
    public List<Entry> list(String group, String q, int offset, int limit) {
        StringBuilder sql = new StringBuilder("select id, at, actor_id, action, target_id, detail from directory_events where true");
        List<Object> args = new ArrayList<>();
        if (group != null && !group.isBlank()) {
            List<String> actions = ACTIONS.entrySet().stream().filter(e -> e.getValue()[0].equals(group)).map(Map.Entry::getKey).toList();
            if (actions.isEmpty()) {
                return List.of();
            }
            sql.append(" and action in (").append(String.join(",", actions.stream().map(a -> "?").toList())).append(")");
            args.addAll(actions);
        }
        if (q != null && !q.isBlank()) {
            sql.append(" and (actor_id ilike ? or target_id ilike ? or detail ilike ? or action ilike ?)");
            String like = "%" + q.strip().replace("%", "\\%").replace("_", "\\_") + "%";
            args.addAll(List.of(like, like, like, like));
        }
        sql.append(" order by id desc offset ? limit ?");
        args.add(Math.max(0, offset));
        args.add(Math.min(Math.max(1, limit), 200));
        return jdbc.query(sql.toString(), (rs, i) -> new Entry(rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6)), args.toArray());
    }

    /** True when no chained entry has been changed or removed. */
    public boolean intact() {
        Boolean ok = jdbc.query("select at, actor_id, action, target_id, detail, prev_hash, hash from directory_events where hash is not null order by id", rs -> {
            String prev = null;
            while (rs.next()) {
                String expected = hash(prev, rs.getTimestamp(1).toInstant(), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5));
                if (!Objects.equals(prev, rs.getString(6)) || !expected.equals(rs.getString(7))) {
                    return false;
                }
                prev = rs.getString(7);
            }
            return true;
        });
        return Boolean.TRUE.equals(ok);
    }

    static String hash(String prev, Instant at, String actor, String action, String target, String detail) {
        String line = String.join("|", String.valueOf(prev), at.truncatedTo(ChronoUnit.MICROS).toString(), String.valueOf(actor), action,
                String.valueOf(target), String.valueOf(detail));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(line.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
