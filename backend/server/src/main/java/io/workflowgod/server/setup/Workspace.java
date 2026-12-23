package io.workflowgod.server.setup;

import io.workflowgod.core.engine.EngineException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Currency;
import java.util.Locale;
import java.util.Map;

/** Workspace-wide settings: its name, the money it counts in, and whether admins have put the set-up checklist away. */
@Repository
public class Workspace {

    static final String NAME = "name";
    static final String SETUP_HIDDEN = "setup.hidden";
    static final String CURRENCY = "currency";

    /** What money fields count in until an admin picks another currency. */
    public static final String DEFAULT_CURRENCY = "INR";

    private final JdbcTemplate jdbc;

    public Workspace(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The workspace's name, or null before anyone has named it. */
    public String name() {
        return get(NAME);
    }

    public void setName(String name, String by) {
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (n.length() < 2 || n.length() > 60) {
            throw new EngineException(EngineException.Kind.INVALID, "Give the workspace a name of 2 to 60 characters", Map.of("name", "2 to 60 characters"));
        }
        if (n.chars().anyMatch(Character::isISOControl)) {
            throw new EngineException(EngineException.Kind.INVALID, "Use letters, numbers and spaces in the name", Map.of("name", "Plain text only"));
        }
        put(NAME, n, by);
    }

    /** The three-letter code (ISO 4217) of the currency money fields count in, such as INR or USD. */
    public String currency() {
        String c = get(CURRENCY);
        return c == null ? DEFAULT_CURRENCY : c;
    }

    public void setCurrency(String code, String by) {
        String c = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
        try {
            if (!c.matches("[A-Z]{3}")) {
                throw new IllegalArgumentException(c);
            }
            Currency.getInstance(c);
        } catch (IllegalArgumentException e) {
            throw new EngineException(EngineException.Kind.INVALID, "Pick a currency by its three-letter code, such as INR, USD or EUR",
                    Map.of("currency", "A three-letter code"));
        }
        put(CURRENCY, c, by);
    }

    public boolean setupHidden() {
        return "true".equals(get(SETUP_HIDDEN));
    }

    public void setSetupHidden(boolean hidden, String by) {
        put(SETUP_HIDDEN, Boolean.toString(hidden), by);
    }

    private String get(String key) {
        return jdbc.query("select value from workspace_settings where key = ?", rs -> rs.next() ? rs.getString(1) : null, key);
    }

    private void put(String key, String value, String by) {
        jdbc.update("""
                insert into workspace_settings (key, value, updated_by, updated_at) values (?, ?, ?, now())
                on conflict (key) do update set value = excluded.value, updated_by = excluded.updated_by, updated_at = now()""", key, value, by);
    }
}
