package io.workflowgod.server.app;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.server.auth.Directory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The admins' overview of every workflow: what it is, who owns it, how busy it is and what's changing. */
@Service
public class Workflows {

    public record Summary(String key, String name, String description, String category, String ownerId, String owner, boolean paused, boolean retired,
                          int version, Instant publishedAt, String publishedBy, int steps, List<String> whoCanStart,
                          int running, int openTasks, int overdue, int finishedLast30, List<String> draftsBy) {
    }

    private final AppRegistry apps;
    private final AppSettings settings;
    private final Directory directory;
    private final JdbcTemplate jdbc;

    public Workflows(AppRegistry apps, AppSettings settings, Directory directory, JdbcTemplate jdbc) {
        this.apps = apps;
        this.settings = settings;
        this.directory = directory;
        this.jdbc = jdbc;
    }

    public List<Summary> list() {
        Map<String, AppSettings.Settings> all = settings.all();
        Map<String, int[]> counts = new HashMap<>();
        jdbc.query("""
                select c.app_key,
                       count(distinct c.id) filter (where c.status = 'ACTIVE' and c.parent_id is null),
                       count(r.id) filter (where r.status = 'OPEN' and c.status = 'ACTIVE'),
                       count(r.id) filter (where r.status = 'OPEN' and c.status = 'ACTIVE' and r.due_at < now()),
                       count(distinct c.id) filter (where c.status = 'COMPLETED' and c.parent_id is null and c.updated_at > now() - interval '30 days')
                from cases c left join task_runs r on r.case_id = c.id
                group by c.app_key""", rs -> {
            counts.put(rs.getString(1), new int[]{rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)});
        });
        Map<String, Object[]> published = new HashMap<>();
        jdbc.query("""
                select distinct on (target_id) target_id, at, actor_id from directory_events
                where action = 'design.published' order by target_id, id desc""", rs -> {
            published.put(rs.getString(1), new Object[]{rs.getTimestamp(2).toInstant(), rs.getString(3)});
        });
        Map<String, List<String>> drafts = new HashMap<>();
        jdbc.query("select user_id from design_drafts", rs -> {
            String k = rs.getString(1);
            int at = k.lastIndexOf('@');
            if (at > 0) {
                drafts.computeIfAbsent(k.substring(at + 1), x -> new ArrayList<>()).add(directory.name(k.substring(0, at)));
            }
        });
        List<Summary> out = new ArrayList<>();
        for (AppRegistry.Slot s : apps.slots()) {
            AppDefinition a = s.current();
            AppSettings.Settings st = all.getOrDefault(s.key(), AppSettings.Settings.NONE);
            int[] c = counts.getOrDefault(s.key(), new int[4]);
            Object[] pub = published.get(s.key());
            Instant at = pub != null ? (Instant) pub[0] : jdbc.query("select created_at from app_versions where app_key = ? and version = ?",
                    rs -> rs.next() ? rs.getTimestamp(1).toInstant() : null, s.key(), s.version());
            out.add(new Summary(s.key(), a.app().name(), a.app().description(), st.category(), st.ownerId(), directory.name(st.ownerId()), st.paused(), st.retired(),
                    s.version(), at, pub == null ? null : directory.name((String) pub[1]), a.tasks().size(), a.app().whoCanStart(),
                    c[0], c[1], c[2], c[3], drafts.getOrDefault(s.key(), List.of())));
        }
        out.sort(Comparator.comparing((Summary x) -> x.category() == null ? "\uffff" : x.category().toLowerCase()).thenComparing(x -> x.name().toLowerCase()));
        return out;
    }

    /** Changes a workflow's category, owner or pause. Returns a line for the history. */
    public String update(String key, String category, String ownerId, Boolean paused, Boolean retired, String by) {
        AppRegistry.Slot slot = apps.slot(key);
        AppSettings.Settings old = settings.get(key);
        String owner = ownerId == null ? old.ownerId() : ownerId.strip();
        if (owner != null && !owner.isEmpty() && directory.find(owner).filter(Directory.Person::active).isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "There is no active person '" + owner + "'", Map.of("owner", "Unknown person"));
        }
        boolean p = paused == null ? old.paused() : paused;
        boolean r = retired == null ? old.retired() : retired;
        String cat = category == null ? old.category() : category;
        settings.save(key, cat, owner, p, r, by);
        List<String> what = new ArrayList<>();
        if (r != old.retired()) {
            what.add(r ? "retired" : "brought back from retirement");
        }
        if (p != old.paused()) {
            what.add(p ? "new cases paused" : "new cases allowed again");
        }
        if (!Objects.equals(emptyToNull(cat), old.category())) {
            what.add("category " + (emptyToNull(cat) == null ? "removed" : cat.strip()));
        }
        if (!Objects.equals(emptyToNull(owner), old.ownerId())) {
            what.add("owner " + (emptyToNull(owner) == null ? "removed" : directory.name(owner)));
        }
        return slot.current().app().name() + ": " + (what.isEmpty() ? "no change" : String.join(", ", what));
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
