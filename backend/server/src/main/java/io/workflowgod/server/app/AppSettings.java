package io.workflowgod.server.app;

import io.workflowgod.core.engine.EngineException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.Map;

/** Each workflow's category, owner and whether new cases are paused. Not part of the design. */
@Repository
public class AppSettings {

    public record Settings(String category, String ownerId, boolean paused) {
        public static final Settings NONE = new Settings(null, null, false);
    }

    private final JdbcTemplate jdbc;

    public AppSettings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Settings get(String key) {
        return jdbc.query("select category, owner_id, paused from app_settings where app_key = ?",
                rs -> rs.next() ? new Settings(rs.getString(1), rs.getString(2), rs.getBoolean(3)) : Settings.NONE, key);
    }

    public Map<String, Settings> all() {
        Map<String, Settings> m = new HashMap<>();
        jdbc.query("select app_key, category, owner_id, paused from app_settings",
                rs -> { m.put(rs.getString(1), new Settings(rs.getString(2), rs.getString(3), rs.getBoolean(4))); });
        return m;
    }

    public void save(String key, String category, String ownerId, boolean paused, String by) {
        String c = category == null ? null : category.strip().replaceAll("\\s+", " ");
        if (c != null && c.length() > 40) {
            throw new EngineException(EngineException.Kind.INVALID, "Keep the category under 40 characters", Map.of("category", "Too long"));
        }
        jdbc.update("""
                insert into app_settings (app_key, category, owner_id, paused, updated_by, updated_at) values (?, ?, ?, ?, ?, now())
                on conflict (app_key) do update set category = excluded.category, owner_id = excluded.owner_id, paused = excluded.paused,
                    updated_by = excluded.updated_by, updated_at = now()""",
                key, c == null || c.isEmpty() ? null : c, ownerId == null || ownerId.isBlank() ? null : ownerId, paused, by);
    }
}
